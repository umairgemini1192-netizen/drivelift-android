package com.drivelift.app.feature.cockpit.ui

import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.feature.cockpit.hardware.CockpitUnits
import com.drivelift.app.ui.Tokens
import java.util.Locale

/**
 * Text the Dynamic Island shows for a file being saved through the Downloader (owner request,
 * 14 December 2026: "island pill should show dynamic working animations & eta total size & left").
 *
 * Collapsed pill: an animated progress ring and the time left on the left of the camera; the size
 * left over the total size on the right, for example "36 MB left" over "of 48 MB". Expanded island:
 * one line with all four figures. Sizes use decimal units, as Android's own file-size text does,
 * so they match the Downloader screen.
 */
internal object DownloadIslandModel {

    data class Pill(
        /**
         * Short time left, for example "1m 12s", or empty while the time is unknown: the left of the
         * camera then shows the ring alone, because a speed such as "2.1 MB/s" does not fit there.
         */
        val leftText: String,
        /** Upper right line, for example "36 MB left", or "12 MB" while the total is unknown. */
        val rightTopText: String,
        /** Lower right line, for example "of 48 MB", the speed while the total is unknown, or "so far". */
        val rightBottomText: String,
        val spoken: String,
    )

    fun pill(name: String, figures: CockpitLiveActivity.DownloadFigures): Pill {
        val left = if (figures.secondsLeft >= 0L) etaText(figures.secondsLeft) else ""
        val top: String
        val bottom: String
        if (figures.hasTotal) {
            top = "${sizeText(figures.bytesLeft)} left"
            bottom = "of ${sizeText(figures.bytesTotal)}"
        } else {
            top = sizeText(figures.bytesDone)
            bottom = if (figures.bytesPerSecond > 0L) rateText(figures.bytesPerSecond) else "so far"
        }
        return Pill(left, top, bottom, spoken(name, figures))
    }

    /** Room in dp the left of the camera needs: the ring, a gap and the time left. */
    fun leftNeedDp(pill: Pill, fontScale: Float = 1f): Float =
        if (pill.leftText.isEmpty()) Tokens.IconSmall.value else Tokens.IconSmall.value + Tokens.Snug.value +
            (pill.leftText.length * Tokens.Cockpit.IdleRateCharWidth.value * fontScale.coerceAtLeast(0.5f))

    /** Room in dp the right of the camera needs for the longer of its two lines. */
    fun rightNeedDp(pill: Pill, fontScale: Float = 1f): Float =
        maxOf(pill.rightTopText.length, pill.rightBottomText.length) *
            Tokens.Cockpit.IdleStackedRateCharWidth.value * fontScale.coerceAtLeast(0.5f)

    /** One line for the expanded island, for example "36 MB left of 48 MB · 1m 12s left · 2.1 MB/s". */
    fun detailLine(figures: CockpitLiveActivity.DownloadFigures): String {
        val parts = mutableListOf<String>()
        parts += if (figures.hasTotal) {
            "${sizeText(figures.bytesLeft)} left of ${sizeText(figures.bytesTotal)}"
        } else {
            "${sizeText(figures.bytesDone)} so far"
        }
        if (figures.secondsLeft >= 0L) parts += "${etaText(figures.secondsLeft)} left"
        if (figures.bytesPerSecond > 0L) parts += rateText(figures.bytesPerSecond)
        return parts.joinToString(CockpitLiveActivity.HEADLINE_SEPARATOR)
    }

    fun spoken(name: String, figures: CockpitLiveActivity.DownloadFigures): String {
        val what = name.ifBlank { "a file" }
        val parts = mutableListOf("Downloading $what")
        figures.fraction?.let { parts += "${(it * 100).toInt()} percent" }
        if (figures.hasTotal) {
            parts += "${sizeText(figures.bytesLeft)} left of ${sizeText(figures.bytesTotal)}"
        } else {
            parts += "${sizeText(figures.bytesDone)} so far"
        }
        if (figures.secondsLeft >= 0L) parts += "about ${spokenDuration(figures.secondsLeft)} left"
        return parts.joinToString(", ")
    }

    /** "42s", "1m 12s", "12m", "1h 05m". */
    fun etaText(seconds: Long): String {
        val s = seconds.coerceAtLeast(0L)
        return when {
            s < 60L -> "${s}s"
            s < 600L -> "${s / 60}m ${s % 60}s"
            s < 3_600L -> "${s / 60}m"
            else -> String.format(Locale.US, "%dh %02dm", s / 3_600, (s % 3_600) / 60)
        }
    }

    /** "820 KB", "4.2 MB", "48 MB", "1.3 GB". */
    fun sizeText(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b < CockpitUnits.BYTES_PER_KB -> "$b B"
            b < CockpitUnits.BYTES_PER_MB -> "${b / CockpitUnits.BYTES_PER_KB} KB"
            b < CockpitUnits.BYTES_PER_GB -> oneDecimalBelowTen(b.toDouble() / CockpitUnits.BYTES_PER_MB) + " MB"
            else -> oneDecimalBelowTen(b.toDouble() / CockpitUnits.BYTES_PER_GB) + " GB"
        }
    }

    fun rateText(bytesPerSecond: Long): String = "${sizeText(bytesPerSecond)}/s"

    private fun oneDecimalBelowTen(value: Double): String =
        if (value < 10.0) String.format(Locale.US, "%.1f", value) else value.toLong().toString()

    private fun spokenDuration(seconds: Long): String {
        val s = seconds.coerceAtLeast(0L)
        val h = s / 3_600
        val m = (s % 3_600) / 60
        val sec = s % 60
        val parts = mutableListOf<String>()
        if (h > 0) parts += "$h ${if (h == 1L) "hour" else "hours"}"
        if (m > 0) parts += "$m ${if (m == 1L) "minute" else "minutes"}"
        if (h == 0L && (sec > 0 || m == 0L)) parts += "$sec ${if (sec == 1L) "second" else "seconds"}"
        return parts.joinToString(" ")
    }
}
