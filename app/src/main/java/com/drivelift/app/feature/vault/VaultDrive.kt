package com.drivelift.app.feature.vault

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.drivelift.app.Graph
import com.drivelift.app.drive.AccountChangedException
import com.drivelift.app.drive.AuthRequiredException
import com.drivelift.app.drive.DriveClient
import com.drivelift.app.drive.DriveFile
import com.drivelift.app.drive.DriveHttpException
import com.drivelift.app.drive.SessionExpiredException
import com.drivelift.app.drive.SessionState
import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.feature.vault.engine.VaultStore
import com.drivelift.app.transfer.Notifications
import com.drivelift.app.transfer.Destination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** The Drive calls that sending vault files needs. An interface so the rules can be tested without Drive. */
interface VaultDriveTarget {
    /** The Drive folder vault files go to, made when it is missing. */
    suspend fun folderId(): String

    /** The Drive file with [fileId], or null when it is gone. */
    suspend fun existing(fileId: String): DriveFile?

    /** Moves a Drive file to Drive's trash (recoverable there for 30 days). A file already gone counts as done. */
    suspend fun trash(fileId: String)

    /** Opens a resumable upload session for one file. */
    suspend fun startSession(name: String, mime: String, parentId: String, size: Long, createdMs: Long): String

    /** What Drive already holds of [session]: an offset, the finished file, or an expired session. */
    suspend fun query(session: String, size: Long): SessionState

    /** Sends bytes [offset, size) from [open] (a stream already at [offset]) and returns what Drive kept. */
    suspend fun uploadFrom(
        session: String,
        offset: Long,
        size: Long,
        mime: String,
        open: () -> InputStream,
        onProgress: (Long) -> Unit,
    ): DriveFile
}

/**
 * [DriveClient] as a [VaultDriveTarget] for exactly [account] (the account that confirmed the
 * send): My Drive, "DriveLift Backup", "Vault". Every call refuses with [AccountChangedException]
 * once the connected account is another one, so a vault file never lands in another account's Drive.
 */
class DriveClientVaultTarget(
    private val drive: DriveClient,
    private val account: String,
    private val connected: () -> String?,
) : VaultDriveTarget {
    private fun requireAccount() {
        if (!account.equals(connected(), ignoreCase = true)) throw AccountChangedException()
    }

    override suspend fun folderId(): String {
        requireAccount()
        val root = drive.findOrCreateFolder(Destination.AUTO_ROOT, DriveClient.ROOT)
        val folder = drive.findOrCreateFolder(VaultDrive.FOLDER, root)
        requireAccount()
        return folder
    }

    override suspend fun existing(fileId: String): DriveFile? = drive.fileInfo(fileId, account)

    override suspend fun trash(fileId: String) = drive.trashFile(fileId, account)

    override suspend fun startSession(name: String, mime: String, parentId: String, size: Long, createdMs: Long): String =
        drive.startUpload(name, mime, parentId, size, createdMs, createdMs, account = account)

    override suspend fun query(session: String, size: Long): SessionState = drive.querySession(session, size, account)

    override suspend fun uploadFrom(
        session: String,
        offset: Long,
        size: Long,
        mime: String,
        open: () -> InputStream,
        onProgress: (Long) -> Unit,
    ): DriveFile = drive.uploadStream(session, offset, size, mime, open, onProgress, cancelled = { false }, account = account)
}

/** What happened to one vault file sent to Drive. */
sealed interface VaultDriveOutcome {
    /** Uploaded, and Drive's size and MD5 match the vault file, whose bytes match its SHA-256. */
    data class Sent(val driveFileId: String) : VaultDriveOutcome

    /** It was already on Drive from an earlier send, with the same size and MD5, so it was not sent again. */
    data object AlreadyThere : VaultDriveOutcome

    /** It cannot be sent for a reason that trying again will not fix. It no longer waits. */
    data class Failed(val reason: String) : VaultDriveOutcome

    /** The connection or Drive failed for now. The file keeps waiting and is tried again later. */
    data class TryLater(val reason: String) : VaultDriveOutcome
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

    fun md5Hex(): String = (md5.clone() as MessageDigest).digest().toHex()
    fun sha256Hex(): String = (sha256.clone() as MessageDigest).digest().toHex()

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}

/**
 * Sends vault files to Drive one at a time. Before a file is marked as on Drive, its vault copy is
 * read in full and must match the size and SHA-256 recorded when it entered the vault, and
 * Drive's copy must have the same size and MD5. An interrupted upload keeps its Drive session in
 * the encrypted vault list and resumes from what Drive already holds; a session Drive finished
 * (when only the answer was lost) is checked and accepted, so no second copy is made. The vault
 * copy is never changed or removed. Copies on Drive are normal files, not encrypted.
 */
class VaultDrive(
    private val store: VaultStore,
    private val target: VaultDriveTarget,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var folder: String? = null

    /** The vault copy's size, SHA-256 and MD5, read in full. */
    private class Local(val count: Long, val sha256: String, val md5: String)

    private fun readLocal(entry: VaultEntry): Local {
        val stream = CheckedStream(store.openStream(entry))
        stream.use { input ->
            val buffer = ByteArray(BUFFER)
            while (input.read(buffer) >= 0) Unit
        }
        return Local(stream.count, stream.sha256Hex(), stream.md5Hex())
    }

    suspend fun send(entry: VaultEntry, onProgress: (Long) -> Unit = {}): VaultDriveOutcome {
        val local = try {
            readLocal(entry)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A read that fails now (a busy disk, the key store not ready) is tried again later;
            // only a copy that reads back different from what went in ends the wait.
            return VaultDriveOutcome.TryLater("its vault copy could not be read just now")
        }
        if (local.count != entry.size || local.sha256 != entry.sha256) {
            return VaultDriveOutcome.Failed("its vault copy did not read back as it went in")
        }
        entry.driveFileId?.let { id ->
            val there = try {
                target.existing(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthRequiredException) {
                throw e
            } catch (e: AccountChangedException) {
                return accountChanged()
            } catch (e: Exception) {
                return VaultDriveOutcome.TryLater(e.message ?: "Drive could not be reached")
            }
            if (there != null && !there.trashed && matches(there, entry, local)) {
                val recorded = try {
                    store.markSentToDrive(entry.id, there.id, entry.sentToDriveAtMs.takeIf { it > 0 } ?: clock())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
                // The vault list could not be written just now: the file keeps waiting.
                return if (recorded) VaultDriveOutcome.AlreadyThere else VaultDriveOutcome.TryLater("the vault list could not be updated just now")
            }
        }
        // A mismatched copy from an earlier try goes to Drive's trash before anything new is sent,
        // so a lasting mismatch can never pile up visible copies.
        val bad = entry.driveBadFileId
        if (bad != null) {
            try {
                target.trash(bad)
                store.setDriveBadFile(entry.id, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthRequiredException) {
                throw e
            } catch (e: AccountChangedException) {
                return accountChanged()
            } catch (e: Exception) {
                return VaultDriveOutcome.TryLater("an earlier copy on Drive that did not match could not be moved to Drive's trash yet")
            }
        }
        var session = entry.driveSession
        var lastError: Exception? = null
        repeat(ATTEMPTS) {
            try {
                val file = upload(entry, session, onProgress) { session = it }
                if (!matches(file, entry, local)) {
                    // Drive kept something else. Its file is recorded first, then moved to Drive's
                    // trash; only once it is gone may another upload start.
                    // One write records the bad copy and drops its session; if it fails, the
                    // session stays, and the next try finds the same finished copy again.
                    if (!store.recordDriveMismatch(entry.id, file.id)) {
                        return VaultDriveOutcome.Failed("it is no longer in the vault")
                    }
                    session = null
                    try {
                        target.trash(file.id)
                        store.setDriveBadFile(entry.id, null)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: AuthRequiredException) {
                        throw e
                    } catch (e: AccountChangedException) {
                        return accountChanged()
                    } catch (e: Exception) {
                        return VaultDriveOutcome.TryLater("Drive's copy did not match, and it could not be moved to Drive's trash yet")
                    }
                    throw IOException("Drive's copy did not match the vault file")
                }
                if (!store.markSentToDrive(entry.id, file.id, clock())) {
                    return VaultDriveOutcome.Failed("it was uploaded, but the vault list could not record it")
                }
                return VaultDriveOutcome.Sent(file.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthRequiredException) {
                throw e
            } catch (e: AccountChangedException) {
                return accountChanged()
            } catch (e: DriveHttpException) {
                if (!isTemporary(e)) return VaultDriveOutcome.Failed(e.message?.takeIf { it.isNotBlank() } ?: "Drive refused it")
                lastError = e
            } catch (e: SessionExpiredException) {
                session = null
                store.setDriveSession(entry.id, null)
                lastError = e
            } catch (e: Exception) {
                lastError = e
            }
        }
        return VaultDriveOutcome.TryLater(lastError?.message?.takeIf { it.isNotBlank() } ?: "the upload did not finish")
    }

    /** Uploads [entry], resuming [known] when Drive still has it, and returns Drive's finished file. */
    private suspend fun upload(
        entry: VaultEntry,
        known: String?,
        onProgress: (Long) -> Unit,
        remember: (String?) -> Unit,
    ): DriveFile {
        var offset = 0L
        var session = known
        if (session != null) {
            when (val state = target.query(session, entry.size)) {
                is SessionState.Done -> return state.file
                // Drive answers a finished upload with the file, so holding every byte without it
                // means the session is in a state a resume cannot finish: start a new one.
                is SessionState.Offset -> if (state.next in 0 until entry.size || entry.size == 0L) {
                    offset = state.next.coerceAtLeast(0L)
                } else {
                    session = null
                    store.setDriveSession(entry.id, null)
                }
                SessionState.Expired -> {
                    session = null
                    store.setDriveSession(entry.id, null)
                }
            }
        }
        if (session == null) {
            val parent = folder ?: target.folderId().also { folder = it }
            session = target.startSession(entry.name, entry.mime, parent, entry.size, entry.addedAtMs)
            store.setDriveSession(entry.id, session)
            offset = 0L
        }
        remember(session)
        val from = offset
        return target.uploadFrom(
            session = session,
            offset = from,
            size = entry.size,
            mime = entry.mime,
            open = { store.openStream(entry).also { skipFully(it, from) } },
            onProgress = onProgress,
        )
    }

    private fun accountChanged() =
        VaultDriveOutcome.Failed("the Google account connected to DriveLift changed after you sent it, so nothing went to the other account")

    private fun skipFully(input: InputStream, bytes: Long) {
        var left = bytes
        val buffer = ByteArray(BUFFER)
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
            if (n < 0) throw IOException("the vault file is shorter than expected")
            left -= n
        }
    }

    private fun matches(file: DriveFile, entry: VaultEntry, local: Local): Boolean =
        file.size == entry.size && file.md5 != null && file.md5.equals(local.md5, ignoreCase = true)

    /** Rate limits, server errors and a lost folder are worth another try; other refusals are not. */
    private fun isTemporary(e: DriveHttpException): Boolean = when {
        e.code == 429 || e.code >= 500 -> true
        e.code == 403 && e.reason in TEMPORARY_REASONS -> true
        e.code == 404 -> {
            folder = null
            true
        }
        else -> false
    }

    companion object {
        /** The Drive folder, inside "DriveLift Backup" in My Drive. */
        const val FOLDER = "Vault"
        private const val ATTEMPTS = 3
        private const val BUFFER = 64 * 1024
        private val TEMPORARY_REASONS = setOf("rateLimitExceeded", "userRateLimitExceeded", "backendError")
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
        /** Files still waiting because the connection or Drive failed for now; DriveLift tries again by itself. */
        val waiting: Int,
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

/**
 * Sends every vault file waiting for Drive ([VaultEntry.waitingForDrive]), oldest first, in the
 * background. The waiting list lives in the encrypted vault list, not in the work request, so any
 * number of files can wait and a restart loses none. When the connection or Drive fails for now,
 * the files keep waiting and the work is retried with WorkManager's growing backoff.
 */
class VaultDriveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo =
        Notifications.vaultDriveForeground(applicationContext, "Starting", -1)

    override suspend fun doWork(): Result {
        runCatching { setForeground(getForegroundInfo()) }
        val store = VaultModule.store(applicationContext)
        // One sender per account, so each file goes only to the account that confirmed its send.
        val senders = HashMap<String, VaultDrive>()
        fun senderFor(account: String) = senders.getOrPut(account.lowercase()) { VaultDrive(store, targetFor(applicationContext, account)) }
        var sent = 0
        var already = 0
        var signIn = false
        var stoppedForNow = false
        val failed = mutableListOf<String>()
        val tried = HashSet<String>()
        var done = 0
        try {
            while (true) {
                // A list that cannot be read now is not an empty one: the files keep waiting and
                // the work is tried again later.
                val listed = runCatching { store.list() }.getOrNull()
                if (listed == null) {
                    stoppedForNow = true
                    break
                }
                val waiting = listed
                    .filter { it.waitingForDrive && it.id !in tried }
                    .sortedBy { it.driveQueuedAtMs }
                val entry = waiting.firstOrNull() ?: break
                tried += entry.id
                val total = done + waiting.size
                VaultDriveProgress.set(VaultDriveProgress.State(true, done, total, 0, entry.size, VaultDriveProgress.state.value.last))
                Notifications.updateVaultDrive(applicationContext, "${done + 1} of $total", (done * 100) / total.coerceAtLeast(1))
                var shownAt = 0L
                val account = entry.driveAccount
                if (account == null) {
                    runCatching { store.unqueueDrive(entry.id) }
                    failed += "${entry.name} (no Google account was connected when it was sent)"
                    done++
                    continue
                }
                val outcome = try {
                    senderFor(account).send(entry) { bytes ->
                        val now = System.currentTimeMillis()
                        if (now - shownAt >= 300) {
                            shownAt = now
                            VaultDriveProgress.set(VaultDriveProgress.state.value.copy(bytes = bytes))
                        }
                    }
                } catch (e: AuthRequiredException) {
                    signIn = true
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Anything unexpected (a vault list that cannot be written just now, say) keeps
                    // the files waiting for the next try instead of failing the whole send.
                    VaultDriveOutcome.TryLater(e.message ?: "the send stopped")
                }
                done++
                when (outcome) {
                    is VaultDriveOutcome.Sent -> sent++
                    VaultDriveOutcome.AlreadyThere -> already++
                    is VaultDriveOutcome.Failed -> {
                        runCatching { store.unqueueDrive(entry.id) }
                        failed += "${entry.name} (${outcome.reason})"
                    }
                    is VaultDriveOutcome.TryLater -> {
                        stoppedForNow = true
                        break
                    }
                }
            }
        } finally {
            val waitingNow = runCatching { store.list().count { it.waitingForDrive } }.getOrDefault(0)
            VaultDriveProgress.set(
                VaultDriveProgress.State(
                    last = VaultDriveProgress.Summary(
                        sent = sent,
                        alreadyThere = already,
                        failed = failed,
                        signInNeeded = signIn,
                        waiting = if (stoppedForNow) waitingNow.coerceAtLeast(1) else 0,
                        finishedAtMs = System.currentTimeMillis(),
                    ),
                ),
            )
        }
        // A sign-in only the owner can give: the files keep waiting for the next Send to Drive.
        return if (stoppedForNow) Result.retry() else Result.success()
    }

    companion object {
        private const val WORK_NAME = "vault-send-to-drive"

        /** The Drive calls for one account. Replaced in tests. */
        @Volatile
        var targetFor: (Context, String) -> VaultDriveTarget = { context, account ->
            val graph = Graph.get(context)
            DriveClientVaultTarget(graph.drive, account) { graph.prefs.accountEmail }
        }

        /**
         * Starts sending the files waiting in the vault list. A send already running picks up
         * newly waiting files itself; a run is appended so none is missed at its end.
         */
        fun enqueue(context: Context) {
            VaultDriveProgress.set(VaultDriveProgress.state.value.copy(running = true, done = 0, bytes = 0))
            val request = OneTimeWorkRequestBuilder<VaultDriveWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, RETRY_AFTER_SECONDS, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }

        /** Starts a send for files already waiting, unless one is queued or running. */
        fun resume(context: Context) {
            val request = OneTimeWorkRequestBuilder<VaultDriveWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, RETRY_AFTER_SECONDS, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
        }

        private const val RETRY_AFTER_SECONDS = 30L
    }
}
