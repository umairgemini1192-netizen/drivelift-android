package com.drivelift.app.feature.cockpit.hardware

import java.util.Locale

/**
 * One place for the cockpit's data-rate units. Rates are decimal, as network speeds are quoted:
 * 1 KB/s is 1,000 bytes per second and 1 MB/s is 1,000,000. Shown figures use tabular digits
 * where they are drawn, so they do not jitter as they change.
 */
object CockpitUnits {
    const val BYTES_PER_KB = 1_000L
    const val BYTES_PER_MB = 1_000_000L
    const val BYTES_PER_GB = 1_000_000_000L

    /** Whole kilobytes in [bytesPerSec], never below zero. */
    fun wholeKilobytes(bytesPerSec: Long): Long = bytesPerSec.coerceAtLeast(0L) / BYTES_PER_KB

    /** Megabytes in [bytesPerSec] with one decimal below 10, whole above, for example `1.4` or `35`. */
    fun megabytesText(bytesPerSec: Long): String {
        val mb = bytesPerSec.coerceAtLeast(0L).toDouble() / BYTES_PER_MB
        return if (mb < 10.0) String.format(Locale.US, "%.1f", mb) else "${mb.toLong()}"
    }

    /** Gigabytes in [bytesPerSec], formatted like [megabytesText]. */
    fun gigabytesText(bytesPerSec: Long): String {
        val gb = bytesPerSec.coerceAtLeast(0L).toDouble() / BYTES_PER_GB
        return if (gb < 10.0) String.format(Locale.US, "%.1f", gb) else "${gb.toLong()}"
    }

    /** Rates below this many kilobytes are shown in kilobytes; from it up, in megabytes. */
    const val KB_DISPLAY_LIMIT = 1_000L

    /** Rates at or above this many bytes per second are shown in gigabytes. */
    const val GB_DISPLAY_FROM = BYTES_PER_GB
}
