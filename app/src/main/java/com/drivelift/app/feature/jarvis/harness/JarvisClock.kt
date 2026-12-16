package com.drivelift.app.feature.jarvis.harness

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Injectable clock for JARVIS components so time-dependent scheduling, quotas, and logs
 * can be tested deterministically without wall-clock sleeps.
 */
interface JarvisClock {
    fun nowMillis(): Long

    fun instant(): Instant = Instant.ofEpochMilli(nowMillis())

    fun zoneId(): ZoneId = ZoneId.systemDefault()

    fun localDateTime(): LocalDateTime = LocalDateTime.ofInstant(instant(), zoneId())

    fun localDate(): LocalDate = localDateTime().toLocalDate()

    fun localTime(): LocalTime = localDateTime().toLocalTime()
}

/**
 * Production clock backed by the Android/JVM wall clock.
 */
object SystemJarvisClock : JarvisClock {
    override fun nowMillis(): Long = System.currentTimeMillis()
}
