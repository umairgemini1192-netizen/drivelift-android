package com.drivelift.app.feature.jarvis.harness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class FakeJarvisClockTest {

    @get:Rule
    val tripwire = NetworkCallTripwireRule()

    @Test
    fun advancesDeterministicallyAcrossAllUnits() {
        val clock = FakeJarvisClock()
        val start = FakeJarvisClock.DEFAULT_EPOCH_MILLIS
        assertEquals(start, clock.nowMillis())
        assertEquals(LocalDate.of(2026, 12, 16), clock.localDate())
        assertEquals(LocalTime.of(9, 0, 0), clock.localTime())

        clock.advanceBy(500L)
        assertEquals(start + 500L, clock.nowMillis())

        clock.advanceBySeconds(10L)
        assertEquals(start + 10_500L, clock.nowMillis())

        clock.advanceByMinutes(5L)
        assertEquals(start + 310_500L, clock.nowMillis())

        clock.advanceByHours(2L)
        assertEquals(start + 7_510_500L, clock.nowMillis())

        clock.advanceByDays(1L)
        assertEquals(start + 93_910_500L, clock.nowMillis())
        assertEquals(LocalDate.of(2026, 12, 17), clock.localDate())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeAdvance() {
        val clock = FakeJarvisClock()
        clock.advanceBy(-1L)
    }

    @Test
    fun setNowMillisAndZoneIdUpdateDerivedFields() {
        val clock = FakeJarvisClock()
        val targetMillis = 1_797_465_600_000L // 2026-12-17T00:00:00Z
        clock.setNowMillis(targetMillis)
        assertEquals(targetMillis, clock.nowMillis())
        assertEquals(LocalDate.of(2026, 12, 17), clock.localDate())

        clock.setZoneId(ZoneId.of("Asia/Karachi")) // UTC+5
        assertEquals(LocalTime.of(5, 0, 0), clock.localTime())
    }

    @Test
    fun systemClockReturnsReasonableEpoch() {
        assertTrue(SystemJarvisClock.nowMillis() > 1_700_000_000_000L)
    }
}
