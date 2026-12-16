package com.drivelift.app.feature.savelink

import com.drivelift.app.feature.cockpit.ui.DownloadIslandModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The Downloader's progress panel, worked out from the download rows so it can be tested without a
 * screen (owner request, 16 December 2026: "Same kind of progress in downloader with complete
 * details", pointing at the Transfers screen's gauge, totals, counts and file list).
 *
 * The batch is everything added since the oldest file still waiting or saving, cancelled rows
 * left out, so finished files of this batch count toward the gauge and older ones do not. Sizes
 * use the island's decimal units, so the panel, the island and the tiles show the same figures.
 */
object SaveBatchModel {

    /** One file in the panel's list. */
    data class Row(
        val id: Long,
        val name: String,
        val kind: TileKind,
        /** For example "Saving · 1.2 GB of 2.8 GB · 1.3 MB/s · Movies/DriveLift". */
        val line: String,
        /** 0..1 while saving with a known size, else null. */
        val progress: Float?,
        /** The reason a file is retrying or failed, in the worker's words. */
        val problem: String?,
    )

    data class Summary(
        /** 0..1 for the gauge: by bytes when every size is known, else by files. */
        val fraction: Float,
        val status: String,
        /** For example "1.3 GB of 2.8 GB · 1.3 MB/s · 25m left". */
        val detail: String,
        /** For example "10 sizes not known until those files start", or null. */
        val unknownNote: String?,
        val waiting: Int,
        val saving: Int,
        val done: Int,
        val failed: Int,
        /** Waiting, saving and failed files first, the saving one at the top. */
        val rows: List<Row>,
        /** 0..1 for the gauge's inner arc: the file saving now, or null when none has a size yet. */
        val fileFraction: Float? = null,
        /** True while bytes are arriving, so the gauge may animate. */
        val moving: Boolean = false,
    )

    /** At most this many rows; the rest are counted in one line. */
    const val MAX_ROWS = 20

    /** Rows shown before "Show more", so the tiles below stay close to the top. */
    const val FOLDED_ROWS = 3

    private val active = setOf(DownloadStatus.QUEUED.name, DownloadStatus.DOWNLOADING.name)

    /**
     * Where the batch on screen starts: the oldest waiting or saving file's time, kept from [previous]
     * while anything is still pending, so a file that finishes stays in the batch (and in Done and the
     * totals) until the whole batch is over. Null once nothing waits or saves.
     */
    fun batchStart(items: List<DownloadEntity>, previous: Long?): Long? {
        val oldest = items.filter { it.status in active }.minOfOrNull { it.createdAt } ?: return null
        return keepStart(previous, oldest)
    }

    /**
     * The batch's start from one moment to the next: the oldest pending time, kept from [previous] while
     * anything waits or saves, null once nothing does. Same rule as [batchStart], fed by the database.
     */
    fun keepStart(previous: Long?, oldestPending: Long?): Long? = when {
        oldestPending == null -> null
        previous == null -> oldestPending
        else -> minOf(previous, oldestPending)
    }

    /**
     * Keeps [start] up to date from the database for as long as it runs: the oldest pending time, held while
     * files finish, cleared once nothing waits or saves. It runs beside the queue rather than inside the
     * screen's subscription, so leaving the app mid-batch does not reset the batch (Codex review).
     */
    suspend fun trackStart(oldestPending: Flow<Long?>, start: MutableStateFlow<Long?>) {
        oldestPending.collect { oldest -> start.value = keepStart(start.value, oldest) }
    }

    /**
     * Every row of the batch from [start] on, read without the list's row limit, so a batch of more than 200
     * files still counts its finished files in Done and the totals (Codex review). Empty when nothing
     * waits or saves.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun batchRows(
        start: Flow<Long?>,
        rowsSince: (Long) -> Flow<List<DownloadEntity>>,
    ): Flow<List<DownloadEntity>> =
        start
            .distinctUntilChanged()
            .flatMapLatest { from -> if (from == null) flowOf(emptyList()) else rowsSince(from) }

    /**
     * The panel for [items], or null when nothing is waiting or saving. [since] is the start kept by
     * the screen ([batchStart]); without it the batch starts at the oldest pending file.
     */
    fun summary(items: List<DownloadEntity>, progress: SaveProgress.State, since: Long? = null): Summary? {
        val pending = items.filter { it.status in active }
        if (pending.isEmpty()) return null
        val since = batchStart(items, since) ?: return null
        val batch = items.filter { it.createdAt >= since && it.status != DownloadStatus.CANCELLED.name }
        val waiting = batch.count { it.status == DownloadStatus.QUEUED.name }
        val saving = batch.filter { it.status == DownloadStatus.DOWNLOADING.name }
        val done = batch.count { it.status == DownloadStatus.SAVED.name }
        val failed = batch.count { it.status == DownloadStatus.FAILED.name }

        var doneBytes = 0L
        var knownTotal = 0L
        var unknown = 0
        var partialFiles = 0f
        for (item in batch) {
            when (item.status) {
                DownloadStatus.SAVED.name -> {
                    doneBytes += item.bytes
                    knownTotal += item.bytes
                }
                DownloadStatus.DOWNLOADING.name -> {
                    val (bytes, total) = liveBytes(item, progress)
                    doneBytes += bytes
                    if (total > 0) {
                        knownTotal += total
                        partialFiles += (bytes.toFloat() / total).coerceIn(0f, 1f)
                    } else {
                        unknown++
                    }
                }
                DownloadStatus.QUEUED.name -> if (item.total > 0) knownTotal += item.total else unknown++
            }
        }
        val counted = waiting + saving.size + done
        val fraction = when {
            unknown == 0 && knownTotal > 0 -> doneBytes.toFloat() / knownTotal
            counted > 0 -> (done + partialFiles) / counted
            else -> 0f
        }.coerceIn(0f, 1f)

        val current = saving.firstOrNull()
        val speed = if (current != null && progress.id == current.id) progress.bytesPerSecond else 0L
        val status = when {
            current != null -> "Saving ${current.name}"
            pending.any { it.lastError != null } -> "Waiting to try again. This resumes on its own."
            else -> "Starting"
        }
        val detail = buildList {
            add(
                if (knownTotal > 0) {
                    "${DownloadIslandModel.sizeText(doneBytes)} of ${DownloadIslandModel.sizeText(knownTotal)}"
                } else {
                    "${DownloadIslandModel.sizeText(doneBytes)} so far"
                },
            )
            if (speed > 0L) {
                add(DownloadIslandModel.rateText(speed))
                val left = DownloadSpeedMeter.secondsLeft(knownTotal, doneBytes, speed)
                if (left >= 0L && knownTotal > 0) add("${DownloadIslandModel.etaText(left)} left")
            }
        }.joinToString("  ·  ")
        val unknownNote = when (unknown) {
            0 -> null
            1 -> "1 size not known until that file starts"
            else -> "$unknown sizes not known until those files start"
        }
        val rows = batch
            .filter { it.status != DownloadStatus.SAVED.name }
            .sortedWith(compareBy<DownloadEntity> { order(it.status) }.thenBy { it.createdAt }.thenBy { it.id })
            .map { row(it, progress) }
        val fileFraction = rows.firstOrNull { it.kind == TileKind.SAVING }?.progress
        return Summary(
            fraction, status, detail, unknownNote, waiting, saving.size, done, failed, rows,
            fileFraction = fileFraction,
            moving = speed > 0,
        )
    }

    private fun order(status: String): Int = when (status) {
        DownloadStatus.DOWNLOADING.name -> 0
        DownloadStatus.QUEUED.name -> 1
        else -> 2
    }

    private fun liveBytes(item: DownloadEntity, progress: SaveProgress.State): Pair<Long, Long> {
        val live = progress.id == item.id
        val bytes = if (live) progress.bytes else item.bytes
        val total = if (live && progress.total > 0) progress.total else item.total
        return bytes to total
    }

    fun row(item: DownloadEntity, progress: SaveProgress.State): Row {
        val kind = SaveTiles.kindOf(item.status)
        val parts = mutableListOf<String>()
        var fraction: Float? = null
        var problem: String? = null
        when (kind) {
            TileKind.SAVING -> {
                val (bytes, total) = liveBytes(item, progress)
                parts += "Saving"
                parts += if (total > 0) {
                    fraction = (bytes.toFloat() / total).coerceIn(0f, 1f)
                    "${DownloadIslandModel.sizeText(bytes)} of ${DownloadIslandModel.sizeText(total)}"
                } else {
                    "${DownloadIslandModel.sizeText(bytes)} so far"
                }
                if (progress.id == item.id && progress.bytesPerSecond > 0) {
                    parts += DownloadIslandModel.rateText(progress.bytesPerSecond)
                    if (progress.secondsLeft >= 0) parts += "${DownloadIslandModel.etaText(progress.secondsLeft)} left"
                }
            }
            TileKind.WAITING -> {
                parts += if (item.lastError != null) "Trying again soon" else "Waiting"
                parts += if (item.total > 0) DownloadIslandModel.sizeText(item.total) else "size not known yet"
                problem = item.lastError
            }
            TileKind.FAILED -> {
                parts += "Could not save"
                problem = item.lastError
            }
            else -> parts += "Cancelled"
        }
        // The folder is known once the server says what kind of file it is.
        if (item.mime.isNotBlank()) parts += folderOf(item)
        return Row(item.id, item.name, kind, parts.joinToString("  ·  "), fraction, problem)
    }
}
