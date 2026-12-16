package com.drivelift.app.feature.savelink

/**
 * The speed of the file being saved, measured over the last [windowMs] rather than between two
 * reports 0.4 s apart (owner report, 16 December 2026: the collapsed island read 52m and the
 * expanded one 25m seven seconds later, because each figure came from one short, jumpy sample on a
 * weak Wi-Fi signal). The island, its expanded view, the notification and the Downloader all read
 * the one figure the worker reports from here, so they show the same speed and time left.
 */
class DownloadSpeedMeter(private val windowMs: Long = WINDOW_MS) {
    private val times = ArrayDeque<Long>()
    private val sizes = ArrayDeque<Long>()

    /** Starts a new file: [written] bytes at [nowMs]. */
    fun start(nowMs: Long, written: Long = 0L) {
        times.clear()
        sizes.clear()
        times.addLast(nowMs)
        sizes.addLast(written)
    }

    /**
     * Records [written] bytes at [nowMs] and gives bytes a second over the last [windowMs], or over
     * the time so far while the file is younger than that. 0 until any time has passed.
     */
    fun update(nowMs: Long, written: Long): Long {
        if (times.isEmpty()) start(nowMs, written)
        times.addLast(nowMs)
        sizes.addLast(written)
        // Keep the newest sample that is at least a window old, so the span covers the whole window.
        while (times.size > 2 && nowMs - times[1] >= windowMs) {
            times.removeFirst()
            sizes.removeFirst()
        }
        val span = nowMs - times.first()
        if (span <= 0L) return 0L
        return ((written - sizes.first()).coerceAtLeast(0L) * 1000L) / span
    }

    companion object {
        const val WINDOW_MS = 8_000L

        /** Whole seconds left at [bytesPerSecond], rounded up, or -1 while the speed or the total is unknown. */
        fun secondsLeft(total: Long, written: Long, bytesPerSecond: Long): Long {
            if (bytesPerSecond <= 0L || total <= 0L) return -1L
            val left = (total - written).coerceAtLeast(0L)
            return (left + bytesPerSecond - 1L) / bytesPerSecond
        }
    }
}
