package com.drivelift.app.feature.cockpit

import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity.TransferDirection
import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity.TransferState
import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryCurrentSign
import com.drivelift.app.feature.cockpit.notifications.DriveLiftTelemetryAdapter
import com.drivelift.app.feature.cockpit.notifications.UploadBatchTracker
import com.drivelift.app.feature.cockpit.ui.DownloadIslandModel
import com.drivelift.app.transfer.BatchRateMeter
import com.drivelift.app.transfer.LiveProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner report and request of 19 December 2026 on preview.86. */
class TransferIslandTest {

    @Test
    fun theTimeLeftSpeedStaysSteadyThroughBurstsAndStalls() {
        // The recording's swings: 4.4 MB/s, then 222 kB/s, then 4.4 MB/s again, a few seconds each.
        val meter = BatchRateMeter()
        var bytes = 0L
        var lastRate = 0L
        val rates = mutableListOf<Long>()
        for (second in 0 until 60) {
            val speed = if ((second / 5) % 2 == 0) 4_400_000L else 222_000L
            for (tick in 0 until 4) {
                bytes += speed / 4
                lastRate = meter.record(second * 1_000L + tick * 250L, bytes)
            }
            if (second >= 20) rates += lastRate
        }
        val low = rates.min()
        val high = rates.max()
        // The raw speed moves by 20 times; the eased one stays within a third either way.
        assertTrue("eased rate swings too much: $low to $high", high.toDouble() / low.toDouble() < 1.6)
        val average = (4_400_000L + 222_000L) / 2
        assertTrue("eased rate near the average: $lastRate", lastRate in (average * 2 / 3)..(average * 3 / 2))
    }

    private fun live(
        phase: LiveProgress.Phase,
        sent: Long = 0L,
        total: Long = 0L,
        rate: Long = 1_000_000L,
    ) = LiveProgress.State(phase = phase, itemId = 1, name = "PXL.mp4", sent = sent, total = total, bytesPerSec = rate, batchBytesPerSec = rate)

    @Test
    fun anUploadBatchShowsOnTheIslandWithASteadyTotal() {
        val tracker = UploadBatchTracker()
        // Batch of three 10 MB files; 50 MB already settled from earlier batches.
        val first = tracker.update(live(LiveProgress.Phase.UPLOADING, 4_000_000L, 10_000_000L), 50_000_000L, 30_000_000L, 0, 0L, 1L)
        assertNotNull(first)
        first!!
        assertEquals(TransferDirection.UP, first.direction)
        assertEquals(TransferState.ACTIVE, first.status)
        assertEquals(30_000_000L, first.bytesTotal)
        assertEquals(4_000_000L, first.bytesDone)
        assertEquals(26L, first.secondsLeft)
        // The first file finishes: its bytes move to settled, the total stays the same.
        val second = tracker.update(
            live(LiveProgress.Phase.UPLOADING, 1_000_000L, 10_000_000L).copy(itemId = 2),
            60_000_000L, 20_000_000L, 0, 10_000L, 2L,
        )!!
        assertEquals(30_000_000L, second.bytesTotal)
        assertEquals(11_000_000L, second.bytesDone)
        val activity = DriveLiftTelemetryAdapter.uploadActivityFor(live(LiveProgress.Phase.UPLOADING), second, 10_000L)!!
        assertEquals(CockpitLiveActivity.ID_TRANSFER, activity.id)
        assertEquals(second, activity.download)
    }

    @Test
    fun retryPausesFailureBlinksRedAndTheEndShowsFinishedThenGoes() {
        val tracker = UploadBatchTracker()
        tracker.update(live(LiveProgress.Phase.UPLOADING, 0L, 10_000_000L), 0L, 20_000_000L, 2, 0L, 1L)
        val paused = tracker.update(live(LiveProgress.Phase.RETRY_WAIT, total = 10_000_000L), 0L, 20_000_000L, 2, 1_000L, 1L)!!
        assertEquals(TransferState.PAUSED, paused.status)
        assertEquals(-1L, paused.secondsLeft)
        val failed = tracker.update(live(LiveProgress.Phase.UPLOADING, 0L, 10_000_000L), 0L, 10_000_000L, 3, 2_000L, 1L)!!
        assertEquals(TransferState.FAILED, failed.status)
        assertNotNull(tracker.nextCheckAtMs)
        val later = tracker.update(live(LiveProgress.Phase.UPLOADING, 5_000_000L, 10_000_000L), 0L, 10_000_000L, 3, 2_000L + UploadBatchTracker.FAILED_BLINK_MS + 1L, 1L)!!
        assertEquals(TransferState.ACTIVE, later.status)
        // The queue runs empty after a failure: the batch ends in red, then the pill goes.
        val end = tracker.update(LiveProgress.State(), 10_000_000L, 0L, 3, 30_000L, null)!!
        assertEquals(TransferState.FAILED, end.status)
        assertNull(tracker.update(LiveProgress.State(), 10_000_000L, 0L, 3, 30_000L + UploadBatchTracker.FAILED_HOLD_MS + 1L, null))

        val clean = UploadBatchTracker()
        clean.update(live(LiveProgress.Phase.UPLOADING, 0L, 10_000_000L), 0L, 10_000_000L, 0, 0L, 1L)
        val done = clean.update(LiveProgress.State(), 10_000_000L, 0L, 0, 5_000L, null)!!
        assertEquals(TransferState.FINISHED, done.status)
        assertEquals(done.bytesTotal, done.bytesDone)
        assertNull(clean.update(LiveProgress.State(), 10_000_000L, 0L, 0, 5_000L + UploadBatchTracker.FINISHED_HOLD_MS + 1L, null))
    }

    @Test
    fun liveBytesCountOnlyWhileTheLedgerMarksTheirFileUploading() {
        // The ledger catches up first: the finished file's last live bytes are not counted again.
        val tracker = UploadBatchTracker()
        tracker.update(live(LiveProgress.Phase.UPLOADING, 9_000_000L, 10_000_000L), 0L, 20_000_000L, 0, 0L, 1L)
        val between = tracker.update(live(LiveProgress.Phase.UPLOADING, 10_000_000L, 10_000_000L), 10_000_000L, 10_000_000L, 0, 1_000L, null)!!
        assertEquals(20_000_000L, between.bytesTotal)
        assertEquals(10_000_000L, between.bytesDone)

        // The live state moves on first: the next file is not counted before the ledger marks it.
        val other = UploadBatchTracker()
        other.update(live(LiveProgress.Phase.UPLOADING, 9_000_000L, 10_000_000L), 0L, 20_000_000L, 0, 0L, 1L)
        val early = other.update(
            live(LiveProgress.Phase.UPLOADING, 2_000_000L, 10_000_000L).copy(itemId = 2),
            0L, 20_000_000L, 0, 1_000L, 1L,
        )!!
        assertEquals(0L, early.bytesDone)
        // It counts as soon as the ledger reading marks it uploading.
        val next = other.update(
            live(LiveProgress.Phase.UPLOADING, 2_000_000L, 10_000_000L).copy(itemId = 2),
            10_000_000L, 10_000_000L, 0, 2_000L, 2L,
        )!!
        assertEquals(20_000_000L, next.bytesTotal)
        assertEquals(12_000_000L, next.bytesDone)
    }

    @Test
    fun checkingCopiesShowsItsOwnProgressAndThenTheBatchFinishes() {
        val tracker = UploadBatchTracker()
        // Checking alone opens no upload batch.
        val alone = tracker.update(live(LiveProgress.Phase.VERIFYING, 3_000_000L, 12_000_000L), 50_000_000L, 0L, 0, 0L, null)!!
        assertEquals(TransferState.CHECKING, alone.status)
        assertEquals(3_000_000L, alone.bytesDone)
        assertEquals(12_000_000L, alone.bytesTotal)
        assertEquals("Checking", DownloadIslandModel.pill("PXL.mp4", alone).leftText)
        assertNull(tracker.update(LiveProgress.State(), 50_000_000L, 0L, 0, 1_000L, null))
        // After an upload batch, checking keeps the batch open until it ends, finished.
        tracker.update(live(LiveProgress.Phase.UPLOADING, 0L, 10_000_000L), 50_000_000L, 10_000_000L, 0, 2_000L, 1L)
        assertEquals(
            TransferState.CHECKING,
            tracker.update(live(LiveProgress.Phase.VERIFYING, 1L, 10_000_000L), 60_000_000L, 0L, 0, 3_000L, null)!!.status,
        )
        assertEquals(TransferState.FINISHED, tracker.update(LiveProgress.State(), 60_000_000L, 0L, 0, 4_000L, null)!!.status)
    }

    @Test
    fun clearingFinishedHistoryMidBatchKeepsTheBatchsProgress() {
        val tracker = UploadBatchTracker()
        // 50 MB of finished history; two 10 MB files to upload.
        tracker.update(live(LiveProgress.Phase.UPLOADING, 0L, 10_000_000L), 50_000_000L, 20_000_000L, 1, 0L, 1L)
        tracker.update(live(LiveProgress.Phase.UPLOADING, 0L, 10_000_000L).copy(itemId = 2), 60_000_000L, 10_000_000L, 1, 1_000L, 2L)
        // "Clear finished" removes the history, the first file's 10 MB included, and the old failure.
        val cleared = tracker.update(
            live(LiveProgress.Phase.UPLOADING, 4_000_000L, 10_000_000L).copy(itemId = 2),
            0L, 10_000_000L, 0, 2_000L, 2L,
        )!!
        assertEquals(20_000_000L, cleared.bytesTotal)
        assertEquals(14_000_000L, cleared.bytesDone)
        // A failure after the clear still shows.
        val failed = tracker.update(
            live(LiveProgress.Phase.UPLOADING, 5_000_000L, 10_000_000L).copy(itemId = 2),
            0L, 10_000_000L, 1, 3_000L, 2L,
        )!!
        assertEquals(TransferState.FAILED, failed.status)
        // The batch still ends, and in red, after the second file settles.
        assertEquals(TransferState.FAILED, tracker.update(LiveProgress.State(), 10_000_000L, 0L, 1, 20_000L, null)!!.status)
    }

    @Test
    fun aFileThatFailsBeforeAnyUploadRunsStillShows() {
        val tracker = UploadBatchTracker()
        // Old failures from before are not news.
        assertNull(tracker.update(LiveProgress.State(), 0L, 10_000_000L, 4, 0L, null))
        // The queued file turns out to be missing: it fails without any live progress.
        val failed = tracker.update(LiveProgress.State(), 0L, 0L, 5, 1_000L, null)!!
        assertEquals(TransferState.FAILED, failed.status)
        val pill = DownloadIslandModel.pill("PXL.mp4", failed)
        assertEquals("Failed", pill.leftText)
        assertEquals("see why", pill.rightBottomText)
        assertNull(tracker.update(LiveProgress.State(), 0L, 0L, 5, 1_000L + UploadBatchTracker.FAILED_HOLD_MS + 1L, null))
    }

    @Test
    fun aMissingFirstFileStillTurnsTheRunsEndRed() {
        val tracker = UploadBatchTracker()
        tracker.update(LiveProgress.State(), 0L, 20_000_000L, 0, 0L, null)
        // The first file is missing and fails; the second one is still queued.
        assertEquals(TransferState.FAILED, tracker.update(LiveProgress.State(), 0L, 10_000_000L, 1, 1_000L, null)!!.status)
        // The second file uploads well after the red blink has passed.
        val running = tracker.update(live(LiveProgress.Phase.UPLOADING, 5_000_000L, 10_000_000L), 0L, 10_000_000L, 1, 20_000L, 1L)!!
        assertEquals(TransferState.ACTIVE, running.status)
        // The run ends: red, since a file failed in it.
        assertEquals(TransferState.FAILED, tracker.update(LiveProgress.State(), 10_000_000L, 0L, 1, 30_000L, null)!!.status)
    }

    @Test
    fun aCopyCheckBackingOffWithNothingQueuedOpensNoBatch() {
        val tracker = UploadBatchTracker()
        val waiting = tracker.update(LiveProgress.State(phase = LiveProgress.Phase.RETRY_WAIT, itemId = 7), 80_000_000L, 0L, 0, 0L, null)!!
        assertEquals(TransferState.PAUSED, waiting.status)
        val pill = DownloadIslandModel.pill("PXL.mp4", waiting)
        assertEquals("Will retry", pill.rightTopText)
        // The check ends: no finished upload batch appears, since none ran.
        assertNull(tracker.update(LiveProgress.State(), 80_000_000L, 0L, 0, 1_000L, null))
    }

    @Test
    fun aMissingFileDuringACheckOnlyRunStillShowsAfterTheChecks() {
        val tracker = UploadBatchTracker()
        assertEquals(
            TransferState.CHECKING,
            tracker.update(live(LiveProgress.Phase.VERIFYING, 5_000_000L, 10_000_000L), 80_000_000L, 0L, 0, 0L, null)!!.status,
        )
        // The next phone file is missing: it fails while the last check's state is still published.
        val blink = tracker.update(live(LiveProgress.Phase.VERIFYING, 10_000_000L, 10_000_000L), 80_000_000L, 0L, 1, 1_000L, null)!!
        assertEquals(TransferState.FAILED, blink.status)
        // The checks end: the failure stays on show, then goes.
        assertEquals(TransferState.FAILED, tracker.update(LiveProgress.State(), 80_000_000L, 0L, 1, 2_000L, null)!!.status)
        assertNull(tracker.update(LiveProgress.State(), 80_000_000L, 0L, 1, 1_000L + UploadBatchTracker.FAILED_HOLD_MS + 1L, null))
    }

    @Test
    fun filesWaitingWithNothingRunningHideThePill() {
        val tracker = UploadBatchTracker()
        assertNull(tracker.update(LiveProgress.State(), 0L, 50_000_000L, 0, 0L, null))
    }

    @Test
    fun theToneFollowsSpeedAndState() {
        fun figures(rate: Long, status: TransferState = TransferState.ACTIVE) =
            CockpitLiveActivity.DownloadFigures(bytesDone = 1L, bytesTotal = 10L, bytesPerSecond = rate, status = status)
        assertEquals(DownloadIslandModel.Tone.FAST, DownloadIslandModel.tone(figures(4_400_000L)))
        assertEquals(DownloadIslandModel.Tone.NORMAL, DownloadIslandModel.tone(figures(900_000L)))
        assertEquals(DownloadIslandModel.Tone.SLOW, DownloadIslandModel.tone(figures(150_000L)))
        assertEquals(DownloadIslandModel.Tone.PAUSED, DownloadIslandModel.tone(figures(0L, TransferState.PAUSED)))
        assertEquals(DownloadIslandModel.Tone.FAILED, DownloadIslandModel.tone(figures(0L, TransferState.FAILED)))
        assertEquals(DownloadIslandModel.Tone.FINISHED, DownloadIslandModel.tone(figures(0L, TransferState.FINISHED)))
        val paused = DownloadIslandModel.pill("PXL.mp4", figures(0L, TransferState.PAUSED).copy(direction = TransferDirection.UP))
        assertEquals("Paused", paused.leftText)
        assertTrue(paused.spoken.startsWith("Uploading paused"))
        val done = DownloadIslandModel.pill(
            "PXL.mp4",
            CockpitLiveActivity.DownloadFigures(
                bytesDone = 96_000_000L, bytesTotal = 96_000_000L,
                direction = TransferDirection.UP, status = TransferState.FINISHED,
            ),
        )
        assertEquals("Done", done.leftText)
        assertEquals("96 MB", done.rightTopText)
        assertEquals("uploaded", done.rightBottomText)
    }

    @Test
    fun aFullBatteryOnTheChargerTakesThePhonesOwnSign() {
        // Learned while charging: this phone reports current going in as negative.
        assertEquals(-1, BatteryCurrentSign.learn(-3_645_000L, BatteryChargeStatus.CHARGING))
        assertNull(BatteryCurrentSign.learn(-3_645_000L, BatteryChargeStatus.FULL))
        assertNull(BatteryCurrentSign.learn(-20_000L, BatteryChargeStatus.CHARGING))
        // Full on the charger, the raw -4,687 mA on that phone is going in: topping up.
        assertEquals(4_687L, BatteryCurrentSign.signedMilliAmps(-4_687_000L, 4_687L, BatteryChargeStatus.FULL, true, -1))
        // With Android's documented sign (positive in), the same raw reading is coming out.
        assertEquals(-4_687L, BatteryCurrentSign.signedMilliAmps(-4_687_000L, 4_687L, BatteryChargeStatus.FULL, true, null))
        // Charging always counts as in, off the charger always as out.
        assertEquals(1_200L, BatteryCurrentSign.signedMilliAmps(-1_200_000L, 1_200L, BatteryChargeStatus.CHARGING, true, 1))
        assertEquals(-500L, BatteryCurrentSign.signedMilliAmps(500_000L, 500L, BatteryChargeStatus.DISCHARGING, false, -1))
    }
}
