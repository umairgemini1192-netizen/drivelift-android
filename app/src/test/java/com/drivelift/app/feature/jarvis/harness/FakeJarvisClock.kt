package com.drivelift.app.feature.jarvis.harness

import java.time.ZoneId
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Deterministic, thread-safe [JarvisClock] for unit and Robolectric tests.
 */
class FakeJarvisClock(
    initialEpochMillis: Long = DEFAULT_EPOCH_MILLIS,
    initialZone: ZoneId = ZoneId.of("UTC"),
) : JarvisClock {

    private val currentMillis = AtomicLong(initialEpochMillis)
    private val currentZone = AtomicReference(initialZone)

    override fun nowMillis(): Long = currentMillis.get()

    override fun zoneId(): ZoneId = currentZone.get()

    fun setNowMillis(epochMillis: Long) {
        currentMillis.set(epochMillis)
    }

    fun setZoneId(zoneId: ZoneId) {
        currentZone.set(zoneId)
    }

    fun advanceBy(millis: Long): Long {
        require(millis >= 0L) { "Cannot advance FakeJarvisClock by negative duration: $millis" }
        return currentMillis.addAndGet(millis)
    }

    fun advanceBySeconds(seconds: Long): Long {
        require(seconds >= 0L) { "Cannot advance FakeJarvisClock by negative seconds: $seconds" }
        return advanceBy(TimeUnit.SECONDS.toMillis(seconds))
    }

    fun advanceByMinutes(minutes: Long): Long {
        require(minutes >= 0L) { "Cannot advance FakeJarvisClock by negative minutes: $minutes" }
        return advanceBy(TimeUnit.MINUTES.toMillis(minutes))
    }

    fun advanceByHours(hours: Long): Long {
        require(hours >= 0L) { "Cannot advance FakeJarvisClock by negative hours: $hours" }
        return advanceBy(TimeUnit.HOURS.toMillis(hours))
    }

    fun advanceByDays(days: Long): Long {
        require(days >= 0L) { "Cannot advance FakeJarvisClock by negative days: $days" }
        return advanceBy(TimeUnit.DAYS.toMillis(days))
    }

    companion object {
        /** 2026-12-16T09:00:00Z */
        const val DEFAULT_EPOCH_MILLIS: Long = 1_797_411_600_000L
    }
}
