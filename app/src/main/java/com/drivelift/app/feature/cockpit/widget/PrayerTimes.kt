package com.drivelift.app.feature.cockpit.widget

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.tan

enum class Prayer(val label: String) {
    FAJR("Fajr"),
    DHUHR("Dhuhr"),
    ASR("Asr"),
    MAGHRIB("Maghrib"),
    ISHA("Isha"),
}

data class PrayerTime(val prayer: Prayer, val timeMs: Long)

/**
 * Prayer times worked out on the phone, with no network (owner request, 18 December 2026: next
 * prayer on the home screen widget). University of Islamic Sciences, Karachi: Fajr and Isha at the
 * sun 18 degrees below the horizon; Asr by the Hanafi rule (shadow twice the object's length).
 * The sun's position follows the standard low-precision formulas, good to about a minute.
 */
object PrayerTimesModel {
    const val KARACHI_LATITUDE = 24.8607
    const val KARACHI_LONGITUDE = 67.0011
    const val FAJR_ANGLE = 18.0
    const val ISHA_ANGLE = 18.0
    const val HANAFI_SHADOW = 2.0

    /** Sunrise and sunset are taken when the sun's upper edge meets the horizon, with refraction. */
    private const val HORIZON_ANGLE = 0.833

    /** The five prayers on [date], in order. */
    fun forDay(
        date: LocalDate,
        latitude: Double = KARACHI_LATITUDE,
        longitude: Double = KARACHI_LONGITUDE,
        @Suppress("UNUSED_PARAMETER") zone: ZoneId = ZoneId.systemDefault(),
    ): List<PrayerTime> {
        val jd = julianDay(date) - longitude / (15.0 * 24.0)
        fun midDay(portion: Double) = fixHour(12.0 - sun(jd + portion).equation)
        fun angleTime(angle: Double, portion: Double, beforeNoon: Boolean): Double {
            val decl = sun(jd + portion).declination
            val t = acosDeg((-sinDeg(angle) - sinDeg(decl) * sinDeg(latitude)) / (cosDeg(decl) * cosDeg(latitude))) / 15.0
            return midDay(portion) + if (beforeNoon) -t else t
        }
        fun asrTime(portion: Double): Double {
            val decl = sun(jd + portion).declination
            val angle = -Math.toDegrees(atan(1.0 / (HANAFI_SHADOW + tanDeg(abs(latitude - decl)))))
            return angleTime(angle, portion, beforeNoon = false)
        }
        // The hours above are local solar time; take away the longitude to get hours after UTC midnight,
        // so the zone's offset (and any daylight-saving change that day) is applied only by the clock.
        val shift = -longitude / 15.0
        val hours = listOf(
            Prayer.FAJR to angleTime(FAJR_ANGLE, 5.0 / 24.0, beforeNoon = true),
            Prayer.DHUHR to midDay(12.0 / 24.0),
            Prayer.ASR to asrTime(13.0 / 24.0),
            Prayer.MAGHRIB to angleTime(HORIZON_ANGLE, 18.0 / 24.0, beforeNoon = false),
            Prayer.ISHA to angleTime(ISHA_ANGLE, 18.0 / 24.0, beforeNoon = false),
        )
        val startMs = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        return hours.map { (prayer, h) -> PrayerTime(prayer, startMs + ((h + shift) * 3_600_000.0).roundToLong()) }
    }

    /** The next prayer after [nowMs]: later today, or tomorrow's Fajr after Isha. */
    fun next(
        nowMs: Long,
        latitude: Double = KARACHI_LATITUDE,
        longitude: Double = KARACHI_LONGITUDE,
        zone: ZoneId = ZoneId.systemDefault(),
    ): PrayerTime {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return forDay(today, latitude, longitude, zone).firstOrNull { it.timeMs > nowMs }
            ?: forDay(today.plusDays(1), latitude, longitude, zone).first()
    }

    /** The prayers after [next] on the same day, for the small line under it. */
    fun laterSameDay(next: PrayerTime, latitude: Double, longitude: Double, zone: ZoneId): List<PrayerTime> {
        val day = Instant.ofEpochMilli(next.timeMs).atZone(zone).toLocalDate()
        return forDay(day, latitude, longitude, zone).filter { it.timeMs > next.timeMs }
    }

    /** "in 42 min", "in 1 h 5 min", "now". */
    fun countdownText(nowMs: Long, targetMs: Long): String {
        val minutes = ((targetMs - nowMs + 59_999L) / 60_000L).coerceAtLeast(0L)
        return when {
            minutes <= 0L -> "now"
            minutes < 60L -> "in $minutes min"
            minutes % 60L == 0L -> "in ${minutes / 60L} h"
            else -> "in ${minutes / 60L} h ${minutes % 60L} min"
        }
    }

    private class Sun(val declination: Double, val equation: Double)

    private fun sun(jd: Double): Sun {
        val d = jd - 2451545.0
        val g = fixAngle(357.529 + 0.98560028 * d)
        val q = fixAngle(280.459 + 0.98564736 * d)
        val l = fixAngle(q + 1.915 * sinDeg(g) + 0.020 * sinDeg(2.0 * g))
        val e = 23.439 - 0.00000036 * d
        val ra = Math.toDegrees(atan2(cosDeg(e) * sinDeg(l), cosDeg(l))) / 15.0
        return Sun(
            declination = Math.toDegrees(asin(sinDeg(e) * sinDeg(l))),
            equation = q / 15.0 - fixHour(ra),
        )
    }

    private fun julianDay(date: LocalDate): Double {
        var y = date.year
        var m = date.monthValue
        if (m <= 2) {
            y -= 1
            m += 12
        }
        val a = floor(y / 100.0)
        val b = 2 - a + floor(a / 4.0)
        return floor(365.25 * (y + 4716)) + floor(30.6001 * (m + 1)) + date.dayOfMonth + b - 1524.5
    }

    private fun fixAngle(a: Double) = a - 360.0 * floor(a / 360.0)
    private fun fixHour(a: Double) = a - 24.0 * floor(a / 24.0)
    private fun sinDeg(d: Double) = sin(Math.toRadians(d))
    private fun cosDeg(d: Double) = cos(Math.toRadians(d))
    private fun tanDeg(d: Double) = tan(Math.toRadians(d))
    private fun acosDeg(x: Double) = Math.toDegrees(acos(x.coerceIn(-1.0, 1.0)))
}
