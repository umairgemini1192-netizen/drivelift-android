package com.drivelift.app.feature.vault

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.drivelift.app.Graph
import com.drivelift.app.drive.AuthRequiredException
import com.drivelift.app.drive.DriveClient
import com.drivelift.app.drive.DriveFile
import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.feature.vault.engine.VaultStore
import com.drivelift.app.transfer.Notifications
import com.drivelift.app.transfer.TransferRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** The Drive calls that sending vault files needs. An interface so the rules can be tested without Drive. */
interface VaultDriveTarget {
    /** The Drive folder vault files go to, made when it is missing. */
    suspend fun folderId(): String

    /** The Drive file with [fileId], or null when it is gone. */
    suspend fun existing(fileId: String): DriveFile?

    /** Uploads [size] bytes from [open] as [name] into [parentId] and returns what Drive kept. */
    suspend fun upload(
        name: String,
        mime: String,
        parentId: String,
        size: Long,
        createdMs: Long,
        open: () -> InputStream,
        onProgress: (Long) -> Unit,
    ): DriveFile
}

/** [DriveClient] as a [VaultDriveTarget]: My Drive, "DriveLift Backup", "Vault". */
class DriveClientVaultTarget(private val drive: DriveClient) : VaultDriveTarget {
    override suspend fun folderId(): String {
        val root = drive.findOrCreateFolder(TransferRepository.AUTO_ROOT, DriveClient.ROOT)
        return drive.findOrCreateFolder(VaultDrive.FOLDER, root)
    }

    override suspend fun existing(fileId: String): DriveFile? = drive.getFile(fileId)

    override suspend fun upload(
        name: String,
        mime: String,
        parentId: String,
        size: Long,
        createdMs: Long,
        open: () -> InputStream,
        onProgress: (Long) -> Unit,
    ): DriveFile {
        val session = drive.startUpload(name, mime, parentId, size, createdMs, createdMs)
        return drive.uploadStream(session, size, mime, open, onProgress, cancelled = { false })
    }
}

/** What happened to one vault file sent to Drive. */
sealed interface VaultDriveOutcome {
    /** Uploaded, and Drive's size and MD5 matched the bytes sent, which matched the vault's SHA-256. */
    data class Sent(val driveFileId: String) : VaultDriveOutcome

    /** It was already on Drive from an earlier send, unchanged, so it was not sent again. */
    data object AlreadyThere : VaultDriveOutcome

    data class Failed(val reason: String) : VaultDriveOutcome
}

/** A stream that counts what passes through it and takes its MD5 and SHA-256 on the way. */
class CheckedStream(input: InputStream) : FilterInputStream(input) {
    private val md5 = MessageDigest.getInstance("MD5")
    private val sha256 = MessageDigest.getInstance("SHA-256")
    var count = 0L
        private set

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) {
            md5.update(b.toByte())
            sha256.update(b.toByte())
            count++
        }
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) {
            md5.update(b, off, n)
            sha256.update(b, off, n)
            count += n
        }
        return n
    }

    fun md5Hex(): String = md5.clone().let { (it as MessageDigest).digest() }.toHex()
    fun sha256Hex(): String = sha256.clone().let { (it as MessageDigest).digest() }.toHex()

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}

/**
 * Sends vault files to Drive one at a time. A file counts as sent only when Drive's copy has the
 * vault file's size and the MD5 of the bytes sent, and those bytes have the SHA-256 recorded when
 * the file entered the vault. Only then is the file marked as on Drive. The vault copy is never
 * changed or removed. Copies on Drive are normal files, not encrypted.
 */
class VaultDrive(
    private val store: VaultStore,
    private val target: VaultDriveTarget,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var folder: String? = null

    suspend fun send(entry: VaultEntry, onProgress: (Long) -> Unit = {}): VaultDriveOutcome {
        entry.driveFileId?.let { id ->
            val there = runCatching { target.existing(id) }.getOrNull()
            if (there != null && !there.trashed && there.size == entry.size) return VaultDriveOutcome.AlreadyThere
        }
        var lastError: Exception? = null
        repeat(ATTEMPTS) {
            try {
                return sendOnce(entry, onProgress)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthRequiredException) {
                throw e
            } catch (e: CheckFailedException) {
                return VaultDriveOutcome.Failed(e.message.orEmpty())
            } catch (e: Exception) {
                lastError = e
            }
        }
        return VaultDriveOutcome.Failed(lastError?.message?.takeIf { it.isNotBlank() } ?: "the upload did not finish")
    }

    private suspend fun sendOnce(entry: VaultEntry, onProgress: (Long) -> Unit): VaultDriveOutcome {
        val parent = folder ?: target.folderId().also { folder = it }
        var last: CheckedStream? = null
        val file = target.upload(
            name = entry.name,
            mime = entry.mime,
            parentId = parent,
            size = entry.size,
            createdMs = entry.addedAtMs,
            open = { CheckedStream(store.openStream(entry)).also { last = it } },
            onProgress = onProgress,
        )
        val sent = last ?: throw IOException("nothing was sent")
        if (sent.count != entry.size || sent.sha256Hex() != entry.sha256) {
            throw CheckFailedException("the vault copy did not read back as it went in, so it was not marked as sent")
        }
        if (file.size != entry.size || (file.md5 != null && !file.md5.equals(sent.md5Hex(), ignoreCase = true))) {
            throw IOException("Drive's copy did not match the file sent")
        }
        if (!store.markSentToDrive(entry.id, file.id, clock())) {
            throw CheckFailedException("it was uploaded, but the vault list could not record it")
        }
        return VaultDriveOutcome.Sent(file.id)
    }

    private class CheckFailedException(message: String) : IOException(message)

    companion object {
        /** The Drive folder, inside "DriveLift Backup" in My Drive. */
        const val FOLDER = "Vault"
        private const val ATTEMPTS = 3
    }
}

/** Live state of a send to Drive, shared by the worker and the vault screen. */
object VaultDriveProgress {
    data class Summary(
        val sent: Int,
        val alreadyThere: Int,
        /** File names with the reason, shown only while the vault is unlocked. */
        val failed: List<String>,
        val signInNeeded: Boolean,
        val finishedAtMs: Long,
    )

    data class State(
        val running: Boolean = false,
        /** Files finished in this run. */
        val done: Int = 0,
        val total: Int = 0,
        val bytes: Long = 0,
        val fileSize: Long = 0,
        val last: Summary? = null,
    )

    private val mutable = MutableStateFlow(State())
    val state: StateFlow<State> = mutable.asStateFlow()

    internal fun set(value: State) {
        mutable.value = value
    }
}

/** Sends the vault files named in its input to Drive, in the background. */
class VaultDriveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo =
        Notifications.vaultDriveForeground(applicationContext, "Starting", -1)

    override suspend fun doWork(): Result {
        runCatching { setForeground(getForegroundInfo()) }
        val ids = inputData.getStringArray(KEY_IDS)?.toList().orEmpty()
        val store = VaultModule.store(applicationContext)
        val drive = VaultDrive(store, targetFor(applicationContext))
        val entries = runCatching { store.list() }.getOrDefault(emptyList()).filter { it.id in ids }
        var sent = 0
        var already = 0
        var signIn = false
        val failed = mutableListOf<String>()
        val missing = ids.size - entries.size
        if (missing > 0) failed += if (missing == 1) "1 file (it is no longer in the vault)" else "$missing files (no longer in the vault)"
        try {
            for ((i, entry) in entries.withIndex()) {
                val text = "${i + 1} of ${entries.size}"
                VaultDriveProgress.set(VaultDriveProgress.State(true, i, entries.size, 0, entry.size, VaultDriveProgress.state.value.last))
                Notifications.updateVaultDrive(applicationContext, text, (i * 100) / entries.size.coerceAtLeast(1))
                var shownAt = 0L
                val outcome = try {
                    drive.send(entry) { bytes ->
                        val now = System.currentTimeMillis()
                        if (now - shownAt >= 300) {
                            shownAt = now
                            VaultDriveProgress.set(VaultDriveProgress.state.value.copy(bytes = bytes))
                        }
                    }
                } catch (e: AuthRequiredException) {
                    signIn = true
                    break
                }
                when (outcome) {
                    is VaultDriveOutcome.Sent -> sent++
                    VaultDriveOutcome.AlreadyThere -> already++
                    is VaultDriveOutcome.Failed -> failed += "${entry.name} (${outcome.reason})"
                }
            }
        } finally {
            VaultDriveProgress.set(
                VaultDriveProgress.State(
                    last = VaultDriveProgress.Summary(sent, already, failed, signIn, System.currentTimeMillis()),
                ),
            )
        }
        return Result.success()
    }

    companion object {
        const val KEY_IDS = "vault_ids"
        private const val WORK_NAME = "vault-send-to-drive"

        /** Replaced in tests. */
        @Volatile
        var targetFor: (Context) -> VaultDriveTarget = { DriveClientVaultTarget(Graph.get(it).drive) }

        /** Queues [ids] after any send already running. */
        fun enqueue(context: Context, ids: List<String>) {
            if (ids.isEmpty()) return
            VaultDriveProgress.set(VaultDriveProgress.state.value.copy(running = true, done = 0, total = ids.size, bytes = 0))
            val request = OneTimeWorkRequestBuilder<VaultDriveWorker>()
                .setInputData(workDataOf(KEY_IDS to ids.toTypedArray()))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
