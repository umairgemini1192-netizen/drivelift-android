package com.drivelift.app.feature.cockpit.ui

import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.feature.cockpit.hardware.CockpitUnits
import com.drivelift.app.ui.Tokens
import java.util.Locale

/**
 * Text the Dynamic Island shows for a file being saved through the Downloader (owner request,
 * 14 December 2026: "island pill should show dynamic working animations & eta total size & left").
 *
 * Collapsed pill: an animated progress ring with the time left over the speed on the left of the
 * camera, for example "1m 12s" over "2.1 MB/s" (owner report, 16 December 2026: "While downloading
 * speed is not visible"); the size left over the total size on the right, for example "36 MB left"
 * over "of 48 MB". Expanded island: one line with all four figures. Sizes use decimal units, as
 * Android's own file-size text does, so they match the Downloader screen.
 */
internal object DownloadIslandModel {

    data class Pill(
        /** Short time left, for example "1m 12s", or empty while the time is unknown. */
        val leftText: String,
        /**
         * The speed under the time left, for example "2.1 MB/s", or empty while the speed is unknown
         * or the total is unknown (the speed then sits on the right, under the size so far).
         */
        val leftBottomText: String,
        /** Upper right line, for example "36 MB left", or "12 MB" while the total is unknown. */
        val rightTopText: String,
        /** Lower right line, for example "of 48 MB", the speed while the total is unknown, or "so far". */
        val rightBottomText: String,
        val spoken: String,
    )

    fun pill(name: String, figures: CockpitLiveActivity.DownloadFigures): Pill {
        if (figures.reading) {
            // Before the first byte: the turning ring on the left and "Reading link" on the right,
            // so the island shows the save while an Instagram or Facebook post is still being read.
            return Pill("", "", READING_TOP, READING_BOTTOM, spoken(name, figures))
        }
        val state = stateWord(figures)
        val left = state ?: if (figures.secondsLeft >= 0L) etaText(figures.secondsLeft) else ""
        val top: String
        val bottom: String
        val rate = if (figures.bytesPerSecond > 0L) rateText(figures.bytesPerSecond) else ""
        val leftBottom: String
        if (figures.status == CockpitLiveActivity.TransferState.FINISHED && figures.hasTotal) {
            // A finished batch shows what moved, not "0 B left".
            top = sizeText(figures.bytesTotal)
            bottom = if (figures.direction == CockpitLiveActivity.TransferDirection.UP) "uploaded" else "saved"
            leftBottom = ""
        } else if (figures.status == CockpitLiveActivity.TransferState.PAUSED && !figures.hasTotal) {
            // A wait with no size to show, such as the copy check backing off.
            top = "Will retry"
            bottom = "shortly"
            leftBottom = ""
        } else if (figures.status == CockpitLiveActivity.TransferState.FAILED && !figures.hasTotal) {
            // A file failed before any upload ran (for example it was missing): point to the reason.
            top = "Tap to"
            bottom = "see why"
            leftBottom = ""
        } else if (figures.hasTotal) {
            top = "${sizeText(figures.bytesLeft)} left"
            bottom = "of ${sizeText(figures.bytesTotal)}"
            leftBottom = if (state == null) rate else ""
        } else {
            top = sizeText(figures.bytesDone)
            bottom = rate.ifEmpty { "so far" }
            leftBottom = ""
        }
        return Pill(left, leftBottom, top, bottom, spoken(name, figures))
    }

    /** The lines beside the ring on the left of the camera, top first; empty lines are left out. */
    fun leftLines(pill: Pill): List<String> = listOf(pill.leftText, pill.leftBottomText).filter { it.isNotEmpty() }

    /**
     * Room in dp the left of the camera needs: the heat sign when [hot], the ring, a gap and the
     * longer of its lines. Two lines use the small stacked font, as the right side does.
     */
    fun leftNeedDp(pill: Pill, fontScale: Float = 1f, hot: Boolean = false): Float {
        val scale = fontScale.coerceAtLeast(0.5f)
        val heat = if (hot) Tokens.Cockpit.IslandBatteryGlyphWidth.value + Tokens.Snug.value else 0f
        val lines = leftLines(pill)
        val text = when (lines.size) {
            0 -> return heat + Tokens.Cockpit.DownloadRingSize.value
            1 -> lines[0].length * Tokens.Cockpit.IdleRateCharWidth.value * scale
            else -> lines.maxOf { it.length } * Tokens.Cockpit.IdleStackedRateCharWidth.value * scale
        }
        return heat + Tokens.Cockpit.DownloadRingSize.value + Tokens.Snug.value + text
    }

    /** How much of the left side fits: everything, the time left alone, or the ring alone. */
    enum class LeftFit { ALL, TOP_ONLY, RING_ONLY }

    /** What fits in [roomDp] on the left of the camera, dropping the speed first, then the time left. */
    fun leftFit(pill: Pill, roomDp: Float, fontScale: Float = 1f, hot: Boolean = false): LeftFit = when {
        roomDp + FIT_SLACK_DP >= leftNeedDp(pill, fontScale, hot) -> LeftFit.ALL
        pill.leftText.isNotEmpty() &&
            roomDp + FIT_SLACK_DP >= leftNeedDp(pill.copy(leftBottomText = ""), fontScale, hot) -> LeftFit.TOP_ONLY
        else -> LeftFit.RING_ONLY
    }

    /** Where the speed of a running transfer stands. */
    enum class SpeedSpot { LEFT, RIGHT, NONE }

    /**
     * Owner report, 30 December 2026: "No where speed of downloading & uploading mentioned". The speed
     * stood only under the time left and gave way when that side was short of room, which is always so on
     * a phone whose camera takes a wide place in the pill. It now moves to the other side of the camera,
     * in place of the total size: the ring already says how far the transfer is, and the card has the total.
     *
     * All widths are as drawn, in one unit. [beside] is the ring, its gap and the heat sign. [speedRight] is the
     * speed as it would stand on the right, where lines get smaller to fit.
     */
    fun speedSpot(
        eta: Float,
        speed: Float,
        beside: Float,
        leftRoom: Float,
        rightRoom: Float,
        speedRight: Float = speed,
    ): SpeedSpot = when {
        speed <= 0f -> SpeedSpot.NONE
        beside + maxOf(eta, speed) <= leftRoom + FIT_SLACK_DP -> SpeedSpot.LEFT
        speedRight <= rightRoom + FIT_SLACK_DP -> SpeedSpot.RIGHT
        else -> SpeedSpot.NONE
    }

    private const val FIT_SLACK_DP = 0.01f

    const val READING_TOP = "Reading"
    const val READING_BOTTOM = "link"
    const val READING_DETAIL = "Reading the link. The download starts next."

    /** Room in dp the right of the camera needs for the longer of its two lines. */
    fun rightNeedDp(pill: Pill, fontScale: Float = 1f): Float =
        maxOf(pill.rightTopText.length, pill.rightBottomText.length) *
            Tokens.Cockpit.IdleStackedRateCharWidth.value * fontScale.coerceAtLeast(0.5f)

    /** One line for the expanded island, for example "36 MB left of 48 MB · 1m 12s left · 2.1 MB/s". */
    fun detailLine(figures: CockpitLiveActivity.DownloadFigures): String {
        if (figures.reading) return READING_DETAIL
        val parts = mutableListOf<String>()
        stateWord(figures)?.let { parts += it }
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
        if (figures.reading) return "Reading the link for $what. The download starts next"
        val verb = if (figures.direction == CockpitLiveActivity.TransferDirection.UP) "Uploading" else "Downloading"
        val parts = when (figures.status) {
            CockpitLiveActivity.TransferState.FINISHED -> mutableListOf("$verb finished")
            CockpitLiveActivity.TransferState.FAILED -> mutableListOf("$verb stopped: a file failed and needs you")
            CockpitLiveActivity.TransferState.PAUSED -> mutableListOf("$verb paused, waiting to retry")
            CockpitLiveActivity.TransferState.CHECKING -> mutableListOf("Checking $what against its Drive copy")
            // The ring says fast or slow; the speed itself follows below.
            CockpitLiveActivity.TransferState.ACTIVE -> mutableListOf("$verb $what")
        }
        figures.fraction?.let { parts += "${(it * 100).toInt()} percent" }
        if (figures.hasTotal) {
            parts += "${sizeText(figures.bytesLeft)} left of ${sizeText(figures.bytesTotal)}"
        } else {
            parts += "${sizeText(figures.bytesDone)} so far"
        }
        if (figures.secondsLeft >= 0L) parts += "about ${spokenDuration(figures.secondsLeft)} left"
        if (figures.bytesPerSecond > 0L) parts += "at ${rateText(figures.bytesPerSecond)}"
        return parts.joinToString(", ")
    }

    /**
     * How the pill looks for a transfer (owner request, 19 December 2026): cyan at a normal speed,
     * green and quicker when fast, amber and slow when crawling, grey and still while paused, red
     * when a file failed, and green when the batch finished. Each has its own icon too.
     */
    enum class Tone { NORMAL, FAST, SLOW, PAUSED, FAILED, FINISHED }

    fun tone(figures: CockpitLiveActivity.DownloadFigures): Tone = when (figures.status) {
        CockpitLiveActivity.TransferState.FINISHED -> Tone.FINISHED
        CockpitLiveActivity.TransferState.FAILED -> Tone.FAILED
        CockpitLiveActivity.TransferState.PAUSED -> Tone.PAUSED
        CockpitLiveActivity.TransferState.CHECKING -> Tone.NORMAL
        CockpitLiveActivity.TransferState.ACTIVE -> when {
            figures.reading || figures.bytesPerSecond <= 0L -> Tone.NORMAL
            figures.bytesPerSecond >= Tokens.Cockpit.TRANSFER_FAST_BYTES_PER_SEC -> Tone.FAST
            figures.bytesPerSecond < Tokens.Cockpit.TRANSFER_SLOW_BYTES_PER_SEC -> Tone.SLOW
            else -> Tone.NORMAL
        }
    }

    /** The word that takes the time left's place when the transfer is not running, else null. */
    fun stateWord(figures: CockpitLiveActivity.DownloadFigures): String? = when (figures.status) {
        CockpitLiveActivity.TransferState.FINISHED -> "Done"
        CockpitLiveActivity.TransferState.FAILED -> "Failed"
        CockpitLiveActivity.TransferState.PAUSED -> "Paused"
        CockpitLiveActivity.TransferState.CHECKING -> "Checking"
        CockpitLiveActivity.TransferState.ACTIVE -> null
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
