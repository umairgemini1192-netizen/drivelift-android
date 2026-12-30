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
    private var batchOpen = false
    private var lastSettled = 0L
    private var completed = 0L

    /** Failed files seen at the last reading; -1 before the first, so old failures never count. */
    private var lastFailed = -1
    private var failuresInBatch = 0

    /** Failures seen before the run's first upload started, while files were still queued. */
    private var failuresBeforeBatch = 0
    private var failedUntilMs = 0L
    private var lingerUntilMs = 0L
    private var lingerFigures: CockpitLiveActivity.DownloadFigures? = null

    /** When the figures shown now should be looked at again, or null when nothing is timed. */
    var nextCheckAtMs: Long? = null
        private set

    /**
     * The figures for [live] and the queue's byte counts, or null when the island should show
     * nothing for uploads. [settledBytes] counts uploaded, verified and removed files,
     * [pendingBytes] queued and uploading ones, [failedCount] every failed file, and
     * [uploadingId] is the file the ledger marks as uploading, read with those counts.
     */
    fun update(
        live: LiveProgress.State,
        settledBytes: Long,
        pendingBytes: Long,
        failedCount: Int,
        nowMs: Long,
        uploadingId: Long?,
    ): CockpitLiveActivity.DownloadFigures? {
        nextCheckAtMs = null
        // New failures count from the ledger itself (Codex review): a missing file fails before any
        // live progress is published, and clearing old failed files never hides a new one.
        val newFailures = if (lastFailed < 0) 0 else (failedCount - lastFailed).coerceAtLeast(0)
        lastFailed = failedCount
        if (newFailures > 0) failedUntilMs = nowMs + FAILED_BLINK_MS

        if (live.phase == LiveProgress.Phase.VERIFYING) {
            // Checking copies is not uploading (Codex review): it never starts a batch, and shows
            // the file being checked with its own progress. An open batch stays open and ends,
            // finished, once the checks are done and nothing is queued.
            if (batchOpen) {
                failuresInBatch += newFailures
            } else if (newFailures > 0) {
                // A file failed during a check-only run (Codex review): keep it on show after the
                // checks end, as a failure with no upload behind it.
                lingerFigures = noBatchFailure()
                lingerUntilMs = nowMs + FAILED_HOLD_MS
            }
            val blinking = nowMs < failedUntilMs
            if (blinking) nextCheckAtMs = failedUntilMs
            return CockpitLiveActivity.DownloadFigures(
                bytesDone = live.sent.coerceIn(0L, live.total.coerceAtLeast(0L)),
                bytesTotal = if (live.total > 0L) live.total else -1L,
                direction = CockpitLiveActivity.TransferDirection.UP,
                status = if (blinking) {
                    CockpitLiveActivity.TransferState.FAILED
                } else {
                    CockpitLiveActivity.TransferState.CHECKING
                },
            )
        }
        val active = live.phase != LiveProgress.Phase.IDLE
        if (live.phase == LiveProgress.Phase.RETRY_WAIT && !batchOpen && pendingBytes <= 0L) {
            // Nothing is queued, so this wait is the copy check backing off, not an upload (Codex
            // review): show it paused without opening a batch.
            return CockpitLiveActivity.DownloadFigures(
                bytesDone = 0L,
                direction = CockpitLiveActivity.TransferDirection.UP,
                status = CockpitLiveActivity.TransferState.PAUSED,
            )
        }
        if (active && !batchOpen) {
            batchOpen = true
            lastSettled = settledBytes
            completed = 0L
            // A file that failed before this upload started belongs to the same run (Codex review).
            failuresInBatch = failuresBeforeBatch
            failuresBeforeBatch = 0
            lingerFigures = null
            lingerUntilMs = 0L
        }
        if (!batchOpen) {
            // While files stay queued, a failure here belongs to the run that is about to upload.
            failuresBeforeBatch = if (pendingBytes > 0L) failuresBeforeBatch + newFailures else 0
            if (newFailures > 0) {
                // A file failed with no upload running, for example a missing file: say so.
                lingerFigures = noBatchFailure()
                lingerUntilMs = nowMs + FAILED_HOLD_MS
            }
            // No batch: only a finished or failed batch may still be on show.
            val held = lingerFigures?.takeIf { nowMs < lingerUntilMs }
            if (held != null) nextCheckAtMs = lingerUntilMs else lingerFigures = null
            return held
        }
        failuresInBatch += newFailures
        // Count only what settles during the batch (Codex review): clearing finished files from the
        // history lowers the settled total, which must not undo the batch's own progress.
        val grew = settledBytes - lastSettled
        if (grew > 0L) completed += grew
        lastSettled = settledBytes
        // The live bytes count only while the ledger, in the same reading as the byte counts, still
        // marks their file as active (Codex review): the worker marks a file settled before the
        // next one publishes, so the file would otherwise count twice for that moment.
        val isActiveTransfer = live.phase == LiveProgress.Phase.UPLOADING || live.phase == LiveProgress.Phase.DOWNLOADING
        val direction = if (live.phase == LiveProgress.Phase.DOWNLOADING) {
            CockpitLiveActivity.TransferDirection.DOWN
        } else {
            CockpitLiveActivity.TransferDirection.UP
        }
        val partial = if (isActiveTransfer && live.itemId == uploadingId) {
            live.sent.coerceIn(0L, live.total.coerceAtLeast(0L))
        } else {
            0L
        }
        val total = completed + pendingBytes.coerceAtLeast(0L)
        val done = (completed + partial).coerceAtMost(total)
        val failedInBatch = failuresInBatch > 0

        if (!active && pendingBytes <= 0L) {
            // The queue ran empty: the batch is over.
            batchOpen = false
            if (total <= 0L && !failedInBatch) return null
            lingerFigures = CockpitLiveActivity.DownloadFigures(
                bytesDone = total,
                bytesTotal = if (total > 0L) total else -1L,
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
            direction = direction,
            status = status,
            isStill = live.isStill,
        )
    }

    /** How many files of the batch on show, or of the one that has just ended, did not make it. */
    val failed: Int get() = failuresInBatch

    /** Whether the batch goes on, also while nothing runs. */
    val isOpen: Boolean get() = batchOpen

    private fun noBatchFailure() = CockpitLiveActivity.DownloadFigures(
        bytesDone = 0L,
        direction = CockpitLiveActivity.TransferDirection.UP,
        status = CockpitLiveActivity.TransferState.FAILED,
    )

    companion object {
        /** A failed file turns the pill red with one blink, for this long. */
        const val FAILED_BLINK_MS = Tokens.Cockpit.TRANSFER_FAILED_SHOW_MS

        /** A batch that ended with a failed file stays on show this long. */
        const val FAILED_HOLD_MS = Tokens.Cockpit.TRANSFER_FAILED_HOLD_MS

        /** A finished batch fills green, then fades, within this long. */
        const val FINISHED_HOLD_MS = Tokens.Cockpit.TRANSFER_FINISHED_HOLD_MS
    }
}
