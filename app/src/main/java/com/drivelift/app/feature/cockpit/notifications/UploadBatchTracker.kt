package com.drivelift.app.feature.cockpit.notifications

import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.transfer.LiveProgress
import com.drivelift.app.ui.Tokens

/**
 * The island's figures for uploads to Drive (owner report, 19 December 2026: while files uploaded
 * the island showed only the signal, "Full 100%" and the network speed, never the percent, time
 * left or MB done). It follows one batch, from the first file to the queue running empty: the
 * total is what was settled since the batch began plus what is still queued, so it holds steady
 * as files finish. A finished batch shows briefly in green; a batch with a failed file ends in red.
 */
class UploadBatchTracker {
    private var startSettled = -1L
    private var startFailed = 0
    private var failedUntilMs = 0L
    private var lingerUntilMs = 0L
    private var lingerFigures: CockpitLiveActivity.DownloadFigures? = null

    /** When the figures shown now should be looked at again, or null when nothing is timed. */
    var nextCheckAtMs: Long? = null
        private set

    /**
     * The figures for [live] and the queue's byte counts, or null when the island should show
     * nothing for uploads. [settledBytes] counts uploaded, verified and removed files,
     * [pendingBytes] queued and uploading ones, [failedCount] every failed file.
     */
    fun update(
        live: LiveProgress.State,
        settledBytes: Long,
        pendingBytes: Long,
        failedCount: Int,
        nowMs: Long,
    ): CockpitLiveActivity.DownloadFigures? {
        nextCheckAtMs = null
        if (live.phase == LiveProgress.Phase.VERIFYING) {
            // Checking copies is not uploading (Codex review): it never starts a batch, and shows
            // the file being checked with its own progress. An open batch stays open and ends,
            // finished, once the checks are done and nothing is queued.
            return CockpitLiveActivity.DownloadFigures(
                bytesDone = live.sent.coerceIn(0L, live.total.coerceAtLeast(0L)),
                bytesTotal = if (live.total > 0L) live.total else -1L,
                direction = CockpitLiveActivity.TransferDirection.UP,
                status = CockpitLiveActivity.TransferState.CHECKING,
            )
        }
        val active = live.phase != LiveProgress.Phase.IDLE
        if (active && startSettled < 0L) {
            startSettled = settledBytes
            startFailed = failedCount
            lingerFigures = null
            lingerUntilMs = 0L
        }
        if (startSettled < 0L) {
            // No batch: only a finished or failed batch may still be on show.
            val held = lingerFigures?.takeIf { nowMs < lingerUntilMs }
            if (held != null) nextCheckAtMs = lingerUntilMs else lingerFigures = null
            return held
        }
        val doneSettled = (settledBytes - startSettled).coerceAtLeast(0L)
        // The live bytes count only until their file settles (Codex review): the worker marks a file
        // uploaded before the next one publishes, so for that moment the file would count twice.
        if (live.itemId != liveItemId) {
            liveItemId = live.itemId
            settledAtItemStart = settledBytes
        }
        val partial = if (live.phase == LiveProgress.Phase.UPLOADING && settledBytes == settledAtItemStart) {
            live.sent.coerceIn(0L, live.total.coerceAtLeast(0L))
        } else {
            0L
        }
        val total = doneSettled + pendingBytes.coerceAtLeast(0L)
        val done = (doneSettled + partial).coerceAtMost(total)
        val failedInBatch = failedCount > startFailed
        if (failedCount > startFailed + failuresShown) {
            failuresShown = failedCount - startFailed
            failedUntilMs = nowMs + FAILED_BLINK_MS
        }

        if (!active && pendingBytes <= 0L) {
            // The queue ran empty: the batch is over.
            startSettled = -1L
            failuresShown = 0
            if (total <= 0L && !failedInBatch) return null
            lingerFigures = CockpitLiveActivity.DownloadFigures(
                bytesDone = total,
                bytesTotal = total,
                direction = CockpitLiveActivity.TransferDirection.UP,
                status = if (failedInBatch) {
                    CockpitLiveActivity.TransferState.FAILED
                } else {
                    CockpitLiveActivity.TransferState.FINISHED
                },
            )
            lingerUntilMs = nowMs + if (failedInBatch) FAILED_HOLD_MS else FINISHED_HOLD_MS
            nextCheckAtMs = lingerUntilMs
            return lingerFigures
        }
        if (!active) {
            // Files wait in the queue but nothing runs (for example no network): hide, keep the batch.
            return null
        }
        val rate = live.batchBytesPerSec.takeIf { it > 0L } ?: live.bytesPerSec.coerceAtLeast(0L)
        val left = (total - done).coerceAtLeast(0L)
        val status = when {
            nowMs < failedUntilMs -> CockpitLiveActivity.TransferState.FAILED
            live.phase == LiveProgress.Phase.RETRY_WAIT -> CockpitLiveActivity.TransferState.PAUSED
            else -> CockpitLiveActivity.TransferState.ACTIVE
        }
        if (nowMs < failedUntilMs) nextCheckAtMs = failedUntilMs
        return CockpitLiveActivity.DownloadFigures(
            bytesDone = done,
            bytesTotal = if (total > 0L) total else -1L,
            bytesPerSecond = if (status == CockpitLiveActivity.TransferState.ACTIVE) rate else 0L,
            secondsLeft = if (status == CockpitLiveActivity.TransferState.ACTIVE && rate > 0L && total > 0L) {
                (left + rate - 1) / rate
            } else {
                -1L
            },
            direction = CockpitLiveActivity.TransferDirection.UP,
            status = status,
        )
    }

    private var failuresShown = 0
    private var liveItemId = Long.MIN_VALUE
    private var settledAtItemStart = 0L

    companion object {
        /** A failed file turns the pill red with one blink, for this long. */
        const val FAILED_BLINK_MS = Tokens.Cockpit.TRANSFER_FAILED_SHOW_MS

        /** A batch that ended with a failed file stays on show this long. */
        const val FAILED_HOLD_MS = Tokens.Cockpit.TRANSFER_FAILED_HOLD_MS

        /** A finished batch fills green, then fades, within this long. */
        const val FINISHED_HOLD_MS = Tokens.Cockpit.TRANSFER_FINISHED_HOLD_MS
    }
}
