package com.drivelift.app.transfer

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.drivelift.app.Graph
import com.drivelift.app.data.MediaAccess
import com.drivelift.app.data.TransferEntity
import com.drivelift.app.data.TransferStatus
import com.drivelift.app.drive.AuthRequiredException
import com.drivelift.app.feature.vault.VaultModule
import com.drivelift.app.feature.vault.VaultMoves
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/**
 * Runs after the uploads. For every uploaded file it re-reads the copy on the
 * phone, computes its MD5, and compares checksum and size with what Drive
 * reports for the stored file. Only a match marks the file VERIFIED, and only
 * VERIFIED files can ever be offered for removal from the phone. A mismatch
 * trashes the bad Drive copy and sends the file back through the upload queue.
 */
class VerifyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val graph = Graph.get(applicationContext)
    private val dao = graph.db.transfers()
    private val drive = graph.drive

    override suspend fun getForegroundInfo(): ForegroundInfo =
        Notifications.foreground(applicationContext, "Verifying uploads", "", -1)

    override suspend fun doWork(): Result {
        runCatching { setForeground(getForegroundInfo()) }
        val backoff = Backoff()
        var requeued = false
        // Vault files checked in an earlier run that are still in the vault (the run stopped, or
        // the vault list could not be written): checked again and finished now.
        vaultLater = false
        finishEarlierVaultMoves()
        try {
            while (true) {
                val item = dao.byStatus(TransferStatus.UPLOADED.name, 1).firstOrNull() ?: break
                if (DriveSaveToPhone.isSave(item.mediaUri)) {
                    // Drive-to-Phone saves are verified inline before marking SAVED; never treat as uploads.
                    dao.setStatus(item.id, TransferStatus.FAILED.name, "Unexpected download state; retry to save again")
                    continue
                }
                try {
                    if (verify(item)) requeued = true
                    else if (VaultMoves.isVault(item.mediaUri)) finishVaultMove(item.id)
                    backoff.reset()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val message = describeError(e)
                    dao.noteError(item.id, message)
                    if (e is AuthRequiredException) Notifications.authNeeded(applicationContext)
                    val wait = backoff.next()
                    LiveProgress.state.value = LiveProgress.State(
                        phase = LiveProgress.Phase.RETRY_WAIT, itemId = item.id, name = item.name,
                        message = message, retryAtMs = System.currentTimeMillis() + wait,
                    )
                    delay(wait)
                }
            }
        } finally {
            LiveProgress.state.value = LiveProgress.State()
        }
        if (requeued) {
            graph.transfers.kickUpload(ExistingWorkPolicy.APPEND_OR_REPLACE)
        }
        // A vault file checked but not yet out of the vault (Drive out of reach, the vault list not
        // writable): the work is retried with WorkManager's backoff until it is finished.
        // The uploads themselves are over by then, so "use mobile data for this upload" ends here too.
        if (!graph.transfers.hasPendingOrUploaded()) graph.transfers.clearMobileOnce()
        if (vaultLater) return Result.retry()
        if (!requeued) {
            val verified = dao.count(listOf(TransferStatus.VERIFIED.name))
            if (verified > 0) Notifications.verified(applicationContext, verified)
        }
        return Result.success()
    }

    private val verifier = Verifier(
        ledger = object : VerifyLedger {
            override suspend fun setStatus(id: Long, status: TransferStatus, error: String?) =
                dao.setStatus(id, status.name, error)

            override suspend fun requeue(id: Long, error: String) = dao.requeue(id, error)
        },
        remote = object : RemoteCopies {
            override suspend fun getFile(fileId: String) = drive.getFile(fileId)
            override suspend fun trashFile(fileId: String) = drive.trashFile(fileId)
        },
        readLocal = { item ->
            if (VaultMoves.isVault(item.mediaUri)) {
                readVaultCopy(item).also { vaultChecked[item.id] = it }
            } else {
                MediaAccess.open(applicationContext, Uri.parse(item.mediaUri)).use { pfd ->
                    LocalCopy(size = pfd.statSize, md5 = md5(pfd, item))
                }
            }
        },
        fence = graph.driveCopyFence,
    )

    /** The vault copy each vault row was just checked against, so its move can finish without a second read. */
    private val vaultChecked = HashMap<Long, LocalCopy>()

    private val vaultStore by lazy { VaultModule.store(applicationContext) }

    private suspend fun readVaultCopy(item: TransferEntity): LocalCopy = withContext(Dispatchers.IO) {
        val entry = VaultMoves.entryFor(vaultStore, item.mediaUri)
        var lastUi = 0L
        VaultMoves.readCopy(vaultStore, entry) { read ->
            val now = SystemClock.elapsedRealtime()
            if (now - lastUi > 250) {
                lastUi = now
                LiveProgress.state.value = LiveProgress.State(
                    phase = LiveProgress.Phase.VERIFYING, itemId = item.id, name = item.name,
                    sent = read, total = entry.size,
                )
            }
        }
    }

    /**
     * A vault file whose Drive copy was just checked (VERIFIED) leaves the vault now. That is what
     * Move to Drive in the vault asked for; nothing leaves the vault before this check.
     */
    /** Set when a checked vault file could not leave the vault yet; the work then retries. */
    private var vaultLater = false

    private suspend fun finishVaultMove(id: Long) {
        val checked = vaultChecked.remove(id)
        val row = dao.get(id) ?: return
        if (row.status != TransferStatus.VERIFIED.name) return
        val result = try {
            VaultMoves.finish(row, vaultStore, dao, graph.driveCopyFence, { drive.getFile(it) }, checked)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            VaultMoves.Finish.LATER
        }
        if (result == VaultMoves.Finish.LATER) vaultLater = true
    }

    private suspend fun finishEarlierVaultMoves() {
        // Mismatched Drive copies left by the former vault-only sender go to Drive's trash first,
        // each as the account that made it; their vault files wait until then.
        val legacyLeft = VaultMoves.cleanLegacyBadCopies(vaultStore) { fileId, account -> drive.trashFile(fileId, account) }
        if (legacyLeft > 0) vaultLater = true
        val rows = try {
            VaultMoves.verifiedRows(dao)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            vaultLater = true
            return
        }
        for (row in rows) {
            val result = try {
                VaultMoves.finish(row, vaultStore, dao, graph.driveCopyFence, { drive.getFile(it) })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                VaultMoves.Finish.LATER
            }
            if (result == VaultMoves.Finish.LATER) vaultLater = true
        }
    }

    /** Returns true when the file had to be sent back to the upload queue. */
    private suspend fun verify(item: TransferEntity): Boolean = verifier.verify(item)

    private suspend fun md5(pfd: ParcelFileDescriptor, item: TransferEntity): String =
        withContext(Dispatchers.IO) {
            val digest = MessageDigest.getInstance("MD5")
            val channel = FileInputStream(pfd.fileDescriptor).channel
            channel.position(0)
            val total = pfd.statSize
            val buffer = ByteBuffer.allocate(512 * 1024)
            var read = 0L
            var lastUi = 0L
            while (true) {
                coroutineContext.ensureActive()
                buffer.clear()
                val n = channel.read(buffer)
                if (n < 0) break
                digest.update(buffer.array(), 0, n)
                read += n
                val now = SystemClock.elapsedRealtime()
                if (now - lastUi > 250) {
                    lastUi = now
                    LiveProgress.state.value = LiveProgress.State(
                        phase = LiveProgress.Phase.VERIFYING, itemId = item.id, name = item.name,
                        sent = read, total = total,
                    )
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
}
