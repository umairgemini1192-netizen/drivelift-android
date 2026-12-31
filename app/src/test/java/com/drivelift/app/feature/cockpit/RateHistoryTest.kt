package com.drivelift.app.feature.cockpit

import com.drivelift.app.feature.cockpit.ui.RateHistory
import com.drivelift.app.ui.Tokens
import org.junit.Assert.assertEquals
import org.junit.Test

/** The last minute under the open Cockpit's speeds. */
class RateHistoryTest {
    private var now = 100_000L
    private val history = RateHistory { now }

    @Test
    fun beforeTheFirstReadingThereIsNothing() {
        assertEquals(0f, history.rate(up = false, ago = 0L), 0f)
        history.push(up = 10L, down = 20L)
        assertEquals(20f, history.rate(up = false, ago = 0L), 0f)
        assertEquals(10f, history.rate(up = true, ago = 0L), 0f)
        assertEquals(0f, history.rate(up = false, ago = 5_000L), 0f)
    }

    @Test
    fun aRateHoldsUntilTheNextReadingAndThenRunsToIt() {
        history.push(up = 0L, down = 1_000L, at = 90_000L)
        history.push(up = 0L, down = 3_000L, at = 95_000L)
        assertEquals("unchanged for most of the gap", 1_000f, history.rate(up = false, ago = 7_000L), 1f)
        assertEquals("half way in the last second", 2_000f, history.rate(up = false, ago = 5_500L), 1f)
        assertEquals(3_000f, history.rate(up = false, ago = 1_000L), 0f)
    }

    @Test
    fun theOldestReadingsMakeRoomAndTheTopIsTheLastMinutesOwn() {
        history.push(up = 0L, down = 90_000_000L, at = 0L)
        repeat(200) { history.push(up = 0L, down = 500_000L, at = 40_000L + it * 300L) }
        assertEquals(500_000f, history.peak(up = false), 0f)
        assertEquals("a quiet line is not blown up", Tokens.Living.CHART_FLOOR, history.peak(up = true), 0f)
    }
}
