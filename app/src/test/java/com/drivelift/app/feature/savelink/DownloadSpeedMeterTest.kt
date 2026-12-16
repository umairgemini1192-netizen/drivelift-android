package com.drivelift.app.feature.savelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Owner report, 16 December 2026: the collapsed island read 52m and the expanded one 25m seven
 * seconds apart. The speed now comes from the last few seconds, not one 0.4 s sample.
 */
class DownloadSpeedMeterTest {

    @Test
    fun aShortPauseDoesNotHalveTheSpeed() {
        val meter = DownloadSpeedMeter()
        meter.start(0L)
        var written = 0L
        var t = 0L
        // 10 s at 1.3 MB/s, reported every 0.4 s.
        repeat(25) {
            t += 400L
            written += 520_000L
            meter.update(t, written)
        }
        // One 0.4 s report with nothing new, as a weak Wi-Fi signal gives.
        t += 400L
        val speed = meter.update(t, written)
        // A one-sample reading would be 0 here; the window keeps it close to the real rate.
        assertTrue("speed $speed", speed in 1_150_000L..1_300_000L)
    }

    @Test
    fun theSpeedFollowsANewRateWithinTheWindow() {
        val meter = DownloadSpeedMeter(windowMs = 8_000L)
        meter.start(0L)
        var written = 0L
        var t = 0L
        repeat(50) {
            t += 400L
            written += 520_000L
            meter.update(t, written)
        }
        // The connection slows to 0.65 MB/s for longer than the window.
        var speed = 0L
        repeat(25) {
            t += 400L
            written += 260_000L
            speed = meter.update(t, written)
        }
        assertTrue("speed $speed", speed in 640_000L..680_000L)
    }

    @Test
    fun theFirstReportUsesTheTimeSoFar() {
        val meter = DownloadSpeedMeter()
        meter.start(1_000L)
        assertEquals(1_000_000L, meter.update(1_400L, 400_000L))
        assertEquals(0L, DownloadSpeedMeter().update(5L, 0L))
    }

    @Test
    fun timeLeftRoundsUpAndIsUnknownWithoutASpeedOrTotal() {
        assertEquals(1_539L, DownloadSpeedMeter.secondsLeft(2_800_000_000L, 800_000_000L, 1_300_000L))
        assertEquals(1L, DownloadSpeedMeter.secondsLeft(100L, 99L, 1_000L))
        assertEquals(0L, DownloadSpeedMeter.secondsLeft(100L, 100L, 1_000L))
        assertEquals(-1L, DownloadSpeedMeter.secondsLeft(100L, 10L, 0L))
        assertEquals(-1L, DownloadSpeedMeter.secondsLeft(-1L, 10L, 1_000L))
    }
}
