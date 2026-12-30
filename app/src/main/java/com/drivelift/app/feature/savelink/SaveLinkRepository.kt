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
    /**
     * [bytesPerSecond] and [secondsLeft] (-1 when unknown) are measured over the last few seconds ([DownloadSpeedMeter]).
     * [reading] is true while the link's page is still being read to find the file, before any
     * byte arrives (owner report, 18 December 2026: "No video downloading visibility in the island").
     */
    data class State(
        val id: Long = -1,
        val name: String = "",
        val bytes: Long = 0,
        val total: Long = -1,
        val bytesPerSecond: Long = 0,
        val secondsLeft: Long = -1,
        val folder: String = "",
        val reading: Boolean = false,
        /** No byte has moved for a while, though nothing has failed yet. The next one that does ends it. */
        val isStill: Boolean = false,
    )

    val state = MutableStateFlow(State())

    /** Takes the speed away from [seen], unless something has moved since. All of it being here is not a standstill. */
    internal fun tellStill(seen: State) {
        state.compareAndSet(seen, seen.copy(bytesPerSecond = 0, secondsLeft = -1, isStill = seen.total <= 0L || seen.bytes < seen.total))
    }

    /** The last file that arrived whole. It is written before [state] is cleared, so whoever sees the end knows how it ended. */
    data class Saved(val id: Long, val bytes: Long)

    @Volatile
    var lastSaved: Saved? = null
}

/** The queue behind "Save to DriveLift": add, cancel, retry, clear, and start the worker. */
class SaveLinkRepository(context: Context, private val db: AppDatabase) {
    private val appContext = context.applicationContext
    private val dao get() = db.downloads()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val work get() = WorkManager.getInstance(appContext)

    fun observe(limit: Int = 200): Flow<List<DownloadEntity>> = dao.observeRecent(limit)

    /** Where the batch now saving began; kept by [trackBatch] for the life of the app process. */
    private val batchStart = MutableStateFlow<Long?>(null)
    private var tracking = false

    /** The rows of the batch now saving, with no row limit, for the Downloader's progress panel. */
    fun observeBatch(): Flow<List<DownloadEntity>> {
        trackBatch()
        return SaveBatchModel.batchRows(batchStart) { dao.observeSince(it) }
    }

    /**
     * Starts following the batch the first time the Downloader opens and keeps at it while the app runs,
     * so the start survives the screen going to the background (Codex review). It only wakes when the
     * downloads table changes.
     */
    private fun trackBatch() {
        synchronized(this) {
            if (tracking) return
            tracking = true
        }
        scope.launch {
            runCatching { SaveBatchModel.trackStart(dao.observeOldestPending(), batchStart) }
            synchronized(this@SaveLinkRepository) { tracking = false }
        }
    }

    /** Set when a notification asks for the Save to DriveLift screen; the screen clears it once shown. */
    val openPending = MutableStateFlow(false)

    fun requestOpen() {
        openPending.value = true
    }

    fun consumeOpen() {
        openPending.value = false
    }

    suspend fun enqueueLinks(urls: List<String>): EnqueueResult {
        var unsupported = 0
        val rows = ArrayList<DownloadEntity>()
        for (url in urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()) {
            when (SaveLinkModel.classify(url)) {
                LinkKind.UNSUPPORTED -> unsupported++
                LinkKind.X_POST -> {
                    // Every link to one post is stored under one address, so x.com and twitter.com links match.
                    val id = XModel.postId(url) ?: continue
                    rows += DownloadEntity(source = XModel.canonical(id), name = "X post $id")
                }
                LinkKind.INSTAGRAM_POST -> {
                    // /p/ and /reel/ links of one post are stored under one address. A share link is
                    // kept as given and read when it is saved.
                    val code = IgModel.shortcode(url)
                    rows += if (code != null) {
                        DownloadEntity(source = IgModel.canonical(code), name = "Instagram post $code")
                    } else {
                        DownloadEntity(source = url, name = "Instagram post")
                    }
                }
                LinkKind.FACEBOOK_POST -> {
                    // Every link to one reel or video is stored under one address; a share link is
                    // kept as given and read when it is saved.
                    rows += DownloadEntity(source = FbModel.canonical(url), name = FbModel.displayName(url))
                }
                LinkKind.IMAGE, LinkKind.VIDEO, LinkKind.UNKNOWN_MEDIA -> rows += DownloadEntity(
                    source = url,
                    name = SaveLinkModel.fileNameFor(SaveLinkModel.bestQualityUrl(url), null),
                )
            }
        }
        val distinct = rows.distinctBy { it.source }
        val ids = if (distinct.isEmpty()) emptyList() else dao.insertAll(distinct)
        // A link already in the list is not added twice. One that failed or was cancelled is tried again.
        var added = 0
        var inList = 0
        for ((index, row) in distinct.withIndex()) {
            if (ids[index] != -1L) {
                added++
                continue
            }
            val existing = dao.bySource(row.source) ?: continue
            if (existing.status == DownloadStatus.FAILED.name || existing.status == DownloadStatus.CANCELLED.name) {
                dao.retry(existing.id)
                added++
            } else {
                inList++
            }
        }
        if (added > 0) kick(ExistingWorkPolicy.APPEND_OR_REPLACE)
        return EnqueueResult(added = added, alreadyQueued = inList, unsupported = unsupported)
    }

    suspend fun enqueueFiles(files: List<SharedFile>): Int {
        val rows = files.map {
            DownloadEntity(
                source = SaveVaultRule.sharedVaultSource(it.file),
                name = it.name,
                mime = it.mime,
                total = it.file.length(),
            )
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

    /** Stores a size read from the saved file, so it is read once. */
    suspend fun setSize(id: Long, width: Int, height: Int) = dao.setSize(id, width, height)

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
