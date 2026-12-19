package com.drivelift.app.ui

import com.drivelift.app.transfer.LiveProgress
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Owner report, 16 December 2026: "The original transfer progress has a bug: it keeps changing as files
 * are transferred." The gauge added the live bytes on top of the settled bytes, so a file that had just
 * been marked uploaded counted twice until the next one started, and a verify in between dropped the
 * file in flight. These pin the steady sum.
 */
class TransferGaugeTest {

    private fun upload(id: Long, sent: Long, total: Long) =
        LiveProgress.State(phase = LiveProgress.Phase.UPLOADING, itemId = id, name = "f$id", sent = sent, total = total)

    @Test
    fun aFileInFlightAddsItsSentBytes() {
        assertEquals(1_300L, transferDoneBytes(1_000, 4_000, upload(2, 300, 1_000), uploadStillRunning = true))
    }

    @Test
    fun aFinishedFileIsNotCountedTwiceBeforeTheNextOneStarts() {
        // File 2 (1000 bytes) is now in the settled bytes, and the last upload seen is still its 1000 of 1000.
        val settledAfter = 2_000L
        assertEquals(2_000L, transferDoneBytes(settledAfter, 4_000, upload(2, 1_000, 1_000), uploadStillRunning = false))
    }

    @Test
    fun aVerifyInBetweenKeepsTheFileInFlight() {
        // Verify publishes its own state, but the last upload seen is kept while that file still uploads.
        assertEquals(1_300L, transferDoneBytes(1_000, 4_000, upload(2, 300, 1_000), uploadStillRunning = true))
    }

    @Test
    fun theSumNeverGoesPastTheTotalOrBelowZero() {
        assertEquals(4_000L, transferDoneBytes(3_900, 4_000, upload(9, 5_000, 1_000), uploadStillRunning = true))
        assertEquals(0L, transferDoneBytes(0, 4_000, null, uploadStillRunning = false))
        assertEquals(1_000L, transferDoneBytes(1_000, 4_000, upload(9, -5, 1_000), uploadStillRunning = true))
    }
}
