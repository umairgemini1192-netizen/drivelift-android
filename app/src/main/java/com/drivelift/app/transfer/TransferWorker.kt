package com.drivelift.app.transfer

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.drivelift.app.Graph
import com.drivelift.app.data.MediaAccess
import com.drivelift.app.data.SourceMissingException
import com.drivelift.app.data.TransferEntity
import com.drivelift.app.data.TransferStatus
import com.drivelift.app.drive.AuthRequiredException
import com.drivelift.app.drive.DriveClient
import com.drivelift.app.drive.DriveFile
import com.drivelift.app.drive.SessionExpiredException
import com.drivelift.app.drive.SessionState
import com.drivelift.app.feature.vault.VaultModule
import com.drivelift.app.feature.vault.VaultMoves
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Uploads every queued file to Drive, one at a time, with resumable sessions.
 *
 * Failure handling has two layers:
 *  - Inside the loop, any error is retried with backoff, forever.
 *  - WorkManager's network constraint stops the worker when the connection
 *    drops and starts it again when it returns, even after a reboot.
 * Either way an interrupted file continues from the byte Drive last confirmed.
 */
class TransferWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val graph = Graph.get(applicationContext)
    private val dao = graph.db.transfers()
    private val drive = graph.drive
    private val autoFolders = HashMap<String, String>()
    private var batchMeter = BatchRateMeter()
    private val still = StandstillWatch()
    private var runBytes = 0L

    override suspend fun getForegroundInfo(): ForegroundInfo =
        Notifications.foreground(applicationContext, "Preparing upload", "", -1)

    override suspend fun doWork(): Result {
        // Promotion can be refused when started from the background; the job
        // still runs, just under the normal background time limit.
        runCatching { setForeground(getForegroundInfo()) }
        val backoff = Backoff()
        batchMeter = BatchRateMeter()
        runBytes = 0L
        try {
            while (true) {
                // This run may use any network, but the permission for it has ended: what waits goes on over Wi-Fi.
                if (mayUseAnyNetwork && graph.prefs.isWifiNeeded) break
                val item = (if (isForUploadsOnly()) dao.nextPendingWithoutPrefix(DriveSaveToPhone.PREFIX) else dao.nextPending()) ?: break
                try {
                    if (DriveSaveToPhone.isSave(item.mediaUri)) {
                        downloadToPhone(item)
                    } else {
                        upload(item)
                    }
                    backoff.reset()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SourceMissingException) {
                    dao.setStatus(item.id, TransferStatus.FAILED.name, e.message)
                } catch (e: Exception) {
                    if (dao.get(item.id)?.status == TransferStatus.CANCELLED.name) {
                        LiveProgress.cancelItemId = -1
                        continue
                    }
                    val message = describeError(e)
                    dao.noteError(item.id, message)
                    if (e is AuthRequiredException) Notifications.authNeeded(applicationContext)
                    val wait = backoff.next()
                    LiveProgress.state.value = LiveProgress.State(
                        phase = LiveProgress.Phase.RETRY_WAIT, itemId = item.id, name = item.name,
                        total = item.size, message = message,
                        retryAtMs = System.currentTimeMillis() + wait,
                    )
                    Notifications.updateProgress(applicationContext, "Retrying shortly", message, -1)
                    delay(wait)
                }
            }
        } finally {
            still.stop()
            LiveProgress.state.value = LiveProgress.State()
        }
        graph.transfers.kickVerify()
        if (!graph.transfers.hasPendingOrUploaded()) graph.transfers.clearMobileOnce()
        if (mayUseAnyNetwork && graph.prefs.wifiOnly.value && dao.nextPending() != null) {
            graph.transfers.kickUpload(ExistingWorkPolicy.APPEND_OR_REPLACE, needsWifi = true)
        }
        return Result.success()
    }

    private val mayUseAnyNetwork: Boolean get() = inputData.getBoolean(KEY_ANY_NETWORK, false)

    /** "Use mobile data for this upload" is about uploads. A file that Drive sends to the phone waits for Wi-Fi. */
    private fun isForUploadsOnly(): Boolean = mayUseAnyNetwork && graph.prefs.wifiOnly.value

    private suspend fun destinationFor(item: TransferEntity): String {
        item.destFolderId?.let { return it }
        val folderName = item.bucketName.ifBlank { "Other" }
        val id = autoFolders.getOrPut(folderName) {
            val root = autoFolders.getOrPut("") {
                drive.findOrCreateFolder(Destination.AUTO_ROOT, DriveClient.ROOT)
            }
            drive.findOrCreateFolder(folderName, root)
        }
        dao.setDest(item.id, id)
        return id
    }

    /**
     * One file to upload: a phone file (read through its content address) or a vault file (read
     * from the encrypted vault as it is sent; see [VaultMoves]). Both go through the same session,
     * resume and progress code below.
     */
    private interface Source : java.io.Closeable {
        val total: Long
        val name: String
        val mime: String
        val modifiedMs: Long
        val createdMs: Long

        suspend fun send(session: String, offset: Long, onProgress: (Long) -> Unit, cancelled: () -> Boolean): DriveFile
    }

    private fun sourceFor(item: TransferEntity): Source {
        val context = applicationContext
        if (VaultMoves.isVault(item.mediaUri)) {
            val store = VaultModule.store(context)
            val entry = VaultMoves.entryFor(store, item.mediaUri)
            return object : Source {
                override val total = entry.size
                // The real name is read from the vault here and goes only to Drive.
                override val name = entry.name
                override val mime = entry.mime
                override val modifiedMs = entry.addedAtMs
                override val createdMs = entry.addedAtMs

                override suspend fun send(session: String, offset: Long, onProgress: (Long) -> Unit, cancelled: () -> Boolean) =
                    drive.uploadStream(session, offset, total, mime, { VaultMoves.openAt(store, entry, offset) }, onProgress, cancelled)

                override fun close() = Unit
            }
        }
        val pfd = MediaAccess.open(context, Uri.parse(item.mediaUri))
        return object : Source {
            override val total = pfd.statSize.coerceAtLeast(0)
            override val name = item.name
            override val mime = item.mime
            override val modifiedMs = item.dateModifiedMs
            override val createdMs = item.dateTakenMs

            override suspend fun send(session: String, offset: Long, onProgress: (Long) -> Unit, cancelled: () -> Boolean) =
                drive.uploadFrom(session, pfd, offset, total, mime, onProgress, cancelled)

            override fun close() = pfd.close()
        }
    }

    private suspend fun upload(item: TransferEntity) {
        val context = applicationContext
        val parent = destinationFor(item)
        sourceFor(item).use { source ->
            val total = source.total
            if (total != item.size) dao.setSize(item.id, total)

            var offset = 0L
            var session = item.sessionUri
            if (session != null && total > 0) {
                when (val state = drive.querySession(session, total)) {
                    is SessionState.Done -> {
                        dao.markUploaded(item.id, state.file.id)
                        return
                    }
                    is SessionState.Offset -> offset = state.next
                    SessionState.Expired -> session = null
                }
            } else {
                session = null
            }
            if (session == null) {
                session = drive.startUpload(
                    source.name, source.mime, parent, total, source.modifiedMs, source.createdMs,
                )
                dao.setSession(item.id, session)
                offset = 0
            }
            dao.markUploading(item.id)

            val done = dao.count(DONE)
            val all = done + dao.count(TransferRepository.PENDING)
            val title = "Uploading ${done + 1} of $all"
            val meter = SpeedMeter()
            var fileLast = offset
            var lastUi = 0L
            var lastNotification = 0L
            fun publish(sent: Long, force: Boolean = false) {
                val now = SystemClock.elapsedRealtime()
                // Every byte sent in this run counts once, across files and retries.
                runBytes += (sent - fileLast).coerceAtLeast(0L)
                fileLast = sent
                if (!force && now - lastUi < 250) return
                lastUi = now
                val state = LiveProgress.State(
                    phase = LiveProgress.Phase.UPLOADING, itemId = item.id, name = item.name,
                    sent = sent, total = total, bytesPerSec = meter.record(now, sent),
                    batchBytesPerSec = batchMeter.record(now, runBytes),
                )
                LiveProgress.state.value = state
                still.moved { LiveProgress.tellStill(state) }
                if (now - lastNotification > 1000) {
                    lastNotification = now
                    val percent = if (total > 0) (sent * 100 / total).toInt() else 0
                    Notifications.updateProgress(context, title, item.name, percent)
                }
            }
            publish(offset, force = true)

            val file = try {
                source.send(
                    session, offset,
                    onProgress = { publish(it) },
                    cancelled = { LiveProgress.cancelItemId == item.id },
                )
            } catch (e: SessionExpiredException) {
                dao.setSession(item.id, null)
                throw e
            }
            dao.markUploaded(item.id, file.id)
        }
    }

    /**
     * Copy-only Drive-to-Phone save inside the shared Transfers worker. Checks free space first,
     * streams to app cache with `LiveProgress.Phase.DOWNLOADING`, writes into MediaStore with
     * `IS_PENDING = 1`, reads back and verifies size + MD5 (size only for Google Docs PDF export),
     * and marks `SAVED` only after verification passes. The Drive file is never moved or deleted.
     */
    private suspend fun downloadToPhone(item: TransferEntity) {
        val context = applicationContext
        val fileId = item.driveFileId?.takeIf { it.isNotBlank() }
        if (fileId == null) {
            dao.setStatus(item.id, TransferStatus.FAILED.name, "Missing Google Drive file ID")
            return
        }
        dao.markUploading(item.id)
        val remote = drive.getFile(fileId)
        if (remote == null || remote.trashed) {
            dao.setStatus(item.id, TransferStatus.FAILED.name, "This Drive file is no longer available")
            return
        }
        val workspacePdf = DriveSaveToPhone.isWorkspacePdf(remote)
        val expectedBytes = remote.size.takeIf { it > 0L } ?: item.size
        if (expectedBytes > 0L && expectedBytes != item.size) {
            dao.setSize(item.id, expectedBytes)
        }
        val freeBytes = DriveSaveToPhone.availablePhoneBytes()
        if (!DriveSaveToPhone.hasEnoughFreeSpace(freeBytes, expectedBytes)) {
            dao.setStatus(item.id, TransferStatus.FAILED.name, "Not enough free space on phone")
            return
        }

        val done = dao.count(DONE)
        val all = done + dao.count(TransferRepository.PENDING)
        val title = "Saving ${done + 1} of $all"
        val meter = SpeedMeter()
        var lastUi = 0L
        var lastNotification = 0L
        var fileLast = 0L
        fun publishDownload(received: Long, totalHint: Long, force: Boolean = false) {
            val now = SystemClock.elapsedRealtime()
            runBytes += (received - fileLast).coerceAtLeast(0L)
            fileLast = received
            if (!force && now - lastUi < 250) return
            lastUi = now
            val total = totalHint.takeIf { it > 0L } ?: expectedBytes
            val state = LiveProgress.State(
                phase = LiveProgress.Phase.DOWNLOADING,
                itemId = item.id,
                name = item.name,
                sent = received,
                total = total,
                bytesPerSec = meter.record(now, received),
                batchBytesPerSec = batchMeter.record(now, runBytes),
            )
            LiveProgress.state.value = state
            still.moved { LiveProgress.tellStill(state) }
            if (now - lastNotification > 1000) {
                lastNotification = now
                val percent = if (total > 0L) (received * 100 / total).toInt().coerceIn(0, 100) else -1
                Notifications.updateProgress(context, title, item.name, percent)
            }
        }
        publishDownload(0L, expectedBytes, force = true)

        val tempDir = java.io.File(context.cacheDir, "drive_save_to_phone").apply { mkdirs() }
        val safeName = item.name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "file" }
        val tempFile = java.io.File(tempDir, "${item.id}_$safeName")
        try {
            drive.downloadToFile(remote, tempFile) { received, total ->
                if (LiveProgress.cancelItemId == item.id) {
                    throw CancellationException("Save cancelled")
                }
                publishDownload(received, total)
            }
            val downloadedBytes = tempFile.length()
            if (downloadedBytes > 0L && downloadedBytes != item.size) {
                dao.setSize(item.id, downloadedBytes)
            }
            val target = DriveSaveToPhone.mediaStoreTarget(
                mimeType = item.mime,
                displayName = item.name,
                requestedRelativePath = item.destFolderId ?: DriveSaveToPhone.DOWNLOAD_DEFAULT_PATH,
            )
            val result = DriveSaveToPhone.commitVerifiedCopy(
                context = context,
                tempFile = tempFile,
                target = target,
                isWorkspacePdf = workspacePdf,
                remoteSize = remote.size,
                remoteMd5 = remote.md5,
                downloadedBytes = downloadedBytes,
            )
            when (result) {
                is DriveSaveToPhone.VerifyResult.Ok -> {
                    dao.setStatus(item.id, TransferStatus.SAVED.name, null)
                    publishDownload(downloadedBytes, downloadedBytes, force = true)
                }
                is DriveSaveToPhone.VerifyResult.Mismatch -> {
                    dao.setStatus(item.id, TransferStatus.FAILED.name, result.reason)
                }
            }
        } catch (e: CancellationException) {
            if (dao.get(item.id)?.status == TransferStatus.CANCELLED.name || LiveProgress.cancelItemId == item.id) {
                LiveProgress.cancelItemId = -1
                dao.setStatus(item.id, TransferStatus.CANCELLED.name, null)
                return
            }
            throw e
        } finally {
            tempFile.delete()
            java.io.File(tempFile.parentFile, "${tempFile.name}.part").delete()
        }
    }

    companion object {
        /** The request was made for any network, so the run asks whether that still holds. */
        const val KEY_ANY_NETWORK = "any_network"

        private val DONE = listOf(
            TransferStatus.UPLOADED.name, TransferStatus.VERIFIED.name,
            TransferStatus.REMOVED.name, TransferStatus.SAVED.name,
        )
    }
}
