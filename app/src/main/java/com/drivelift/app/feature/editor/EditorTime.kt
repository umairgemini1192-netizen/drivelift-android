package com.drivelift.app.feature.editor

/**
 * Times for the trimmer: steps that keep fractions, frame steps, and timecode read and written
 * without rounding through milliseconds.
 */
object EditorTime {
    const val SECOND_US = 1_000_000L

    /** Longest typed time: 100 hours, far past any video and far from overflowing microseconds. */
    const val MAX_TYPED_SECONDS = 360_000L

    /** Moves [timeUs] by whole seconds, keeping its fraction, within [minUs]..[maxUs]. */
    fun stepSeconds(timeUs: Long, seconds: Int, minUs: Long, maxUs: Long): Long =
        (timeUs + seconds * SECOND_US).coerceIn(minUs, maxUs)

    /**
     * Moves [timeUs] by [frames] frames. [frameTimes] holds the source's real frame times in
     * order when known (irregular timing included); otherwise the step is [frameUs] long.
     */
    fun stepFrames(
        timeUs: Long,
        frames: Int,
        frameUs: Long,
        minUs: Long,
        maxUs: Long,
        frameTimes: LongArray? = null,
    ): Long {
        if (frames == 0) return timeUs.coerceIn(minUs, maxUs)
        if (frameTimes != null && frameTimes.isNotEmpty()) {
            var index = frameTimes.binarySearch(timeUs).let { if (it >= 0) it else -it - 1 }
            index = if (frames > 0) {
                // Past this frame: the next start after timeUs, then onwards.
                val first = if (index < frameTimes.size && frameTimes[index] == timeUs) index + 1 else index
                first + frames - 1
            } else {
                // Before: the last start before timeUs, then back.
                index - 1 + frames + 1
            }
            val target = frameTimes[index.coerceIn(0, frameTimes.size - 1)]
            return target.coerceIn(minUs, maxUs)
        }
        return (timeUs + frames * frameUs).coerceIn(minUs, maxUs)
    }

    /** "00:05" on a whole second, "00:05.25" otherwise; hours only when needed. */
    fun format(us: Long): String {
        // To the millisecond (owner report, 23 December 2026 PKT: "00:01.337991" was unreadable).
        val negative = us < 0
        val ms = (kotlin.math.abs(us) + 500L) / 1_000L
        val totalSeconds = ms / 1_000L
        val fraction = ms % 1_000L
        val h = totalSeconds / 3600
        val m = (totalSeconds / 60) % 60
        val s = totalSeconds % 60
        val base = if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
        val frac = if (fraction == 0L) "" else "." + "%03d".format(fraction).trimEnd('0')
        return (if (negative) "-" else "") + base + frac
    }

    /** A length in words-free short form: "7s", "7.5s", "1m 05s". */
    fun formatDuration(us: Long): String {
        val ms = (us + 500L) / 1_000L
        val totalSeconds = ms / 1_000L
        val fraction = ms % 1_000L
        val frac = if (fraction == 0L) "" else "." + "%03d".format(fraction).trimEnd('0')
        return if (totalSeconds >= 60) {
            "%dm %02d%ss".format(totalSeconds / 60, totalSeconds % 60, frac)
        } else {
            "$totalSeconds${frac}s"
        }
    }

    /**
     * Reads a typed time: "5", "5.25", "0:05", "00:05.5", "1:02:03.25". Returns null when it is
     * not a time. Digits after the point beyond microseconds are refused, not rounded.
     */
    fun parse(text: String): Long? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val parts = t.split(':')
        if (parts.size > 3 || parts.any { it.isEmpty() }) return null
        val secondsPart = parts.last()
        val whole = secondsPart.substringBefore('.')
        val frac = if ('.' in secondsPart) secondsPart.substringAfter('.') else ""
        if (whole.isEmpty() || !whole.all { it.isDigit() } || !frac.all { it.isDigit() } || frac.length > 6) return null
        if (parts.dropLast(1).any { p -> !p.all { it.isDigit() } }) return null
        // Too many digits for a time is not a time, not an error.
        var seconds = whole.toLongOrNull() ?: return null
        val units = parts.dropLast(1).map { it.toLongOrNull() ?: return null }
        if (units.isNotEmpty() && seconds >= 60) return null
        if (units.size == 2 && units[1] >= 60) return null
        when (units.size) {
            1 -> seconds += units[0] * 60
            2 -> seconds += units[0] * 3600 + units[1] * 60
        }
        if (seconds > MAX_TYPED_SECONDS) return null
        return seconds * SECOND_US + (frac.padEnd(6, '0').ifEmpty { "0" }).toLong()
    }
}
