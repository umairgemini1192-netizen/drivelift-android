package com.drivelift.app.feature.savelink

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.drivelift.app.data.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** A file another app shared, already copied into DriveLift's cache. */
data class SharedFile(val file: File, val name: String, val mime: String)

/** What happened to the links handed to [SaveLinkRepository.enqueueLinks]. */
data class EnqueueResult(val added: Int, val alreadyQueued: Int, val unsupported: Int) {
    val skipped: Int get() = alreadyQueued + unsupported
}

/** Live byte progress of the file being saved, in memory only; the database holds the real state. */
object SaveProgress {
    data class State(val id: Long = -1, val name: String = "", val bytes: Long = 0, val total: Long = -1)

    val state = MutableStateFlow(State())
}

/** The queue behind "Save to DriveLift": add, cancel, retry, clear, and start the worker. */
class SaveLinkRepository(context: Context, private val db: AppDatabase) {
    private val appContext = context.applicationContext
    private val dao get() = db.downloads()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val work get() = WorkManager.getInstance(appContext)

    fun observe(limit: Int = 200): Flow<List<DownloadEntity>> = dao.observeRecent(limit)

    suspend fun enqueueLinks(urls: List<String>): EnqueueResult {
        var unsupported = 0
        val rows = ArrayList<DownloadEntity>()
        for (url in urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()) {
            when (SaveLinkModel.classify(url)) {
                LinkKind.UNSUPPORTED -> unsupported++
                LinkKind.X_POST -> rows += DownloadEntity(
                    source = url,
                    name = "X post " + (XModel.postId(url) ?: ""),
                )
                LinkKind.IMAGE, LinkKind.VIDEO, LinkKind.UNKNOWN_MEDIA -> rows += DownloadEntity(
                    source = url,
                    name = SaveLinkModel.fileNameFor(SaveLinkModel.bestQualityUrl(url), null),
                )
            }
        }
        val inserted = if (rows.isEmpty()) 0 else dao.insertAll(rows).count { it != -1L }
        // A link saved before and finished or failed is queued again when the user adds it again.
        var requeued = 0
        for (row in rows) {
            val existing = dao.bySource(row.source) ?: continue
            if (existing.status != DownloadStatus.QUEUED.name && existing.status != DownloadStatus.DOWNLOADING.name &&
                existing.status != DownloadStatus.SAVED.name
            ) {
                dao.retry(existing.id)
                requeued++
            }
        }
        if (inserted + requeued > 0) kick(ExistingWorkPolicy.APPEND_OR_REPLACE)
        return EnqueueResult(
            added = inserted + requeued,
            alreadyQueued = rows.size - inserted - requeued,
            unsupported = unsupported,
        )
    }

    suspend fun enqueueFiles(files: List<SharedFile>): Int {
        val rows = files.map {
            DownloadEntity(source = it.file.toURI().toString(), name = it.name, mime = it.mime, total = it.file.length())
        }
        val inserted = if (rows.isEmpty()) 0 else dao.insertAll(rows).count { it != -1L }
        if (inserted > 0) kick(ExistingWorkPolicy.APPEND_OR_REPLACE)
        return inserted
    }

    suspend fun cancel(id: Long) = dao.cancel(id)

    suspend fun cancelAll() = dao.cancelAllPending()

    suspend fun retry(id: Long) {
        dao.retry(id)
        kick(ExistingWorkPolicy.APPEND_OR_REPLACE)
    }

    suspend fun retryFailed() {
        dao.retryFailed()
        kick(ExistingWorkPolicy.APPEND_OR_REPLACE)
    }

    suspend fun remove(id: Long) = dao.remove(id)

    suspend fun clearFinished() = dao.clearFinished()

    fun kick(policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
        work.enqueueUniqueWork(WORK_SAVE, policy, OneTimeWorkRequestBuilder<SaveLinkWorker>().build())
    }

    /** Restarts unfinished saves after a reboot, crash or app update. */
    fun recover() {
        scope.launch {
            dao.requeueInterrupted()
            if (dao.pendingCount() > 0) kick()
        }
    }

    companion object {
        const val WORK_SAVE = "drivelift-save"
    }
}
