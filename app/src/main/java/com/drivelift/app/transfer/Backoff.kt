package com.drivelift.app.transfer

/**
 * Exponential backoff with jitter: 2s, 4s, 8s ... capped at one minute.
 * There is no attempt limit on purpose. A transfer keeps retrying until the
 * underlying problem (usually the network) is gone.
 */
class Backoff(
    private val baseMs: Long = 2_000,
    private val maxMs: Long = 60_000,
    private val random: () -> Double = Math::random,
) {
    private var attempt = 0

    fun next(): Long {
        val ceiling = minOf(maxMs, baseMs shl minOf(attempt, 20))
        attempt++
        return ceiling / 2 + (random() * (ceiling / 2)).toLong()
    }

    fun reset() {
        attempt = 0
    }
}

/** Rolling upload speed over the last few seconds. */
class SpeedMeter(private val windowMs: Long = 5_000) {
    private val samples = ArrayDeque<Pair<Long, Long>>()

    fun record(nowMs: Long, totalBytes: Long): Long {
        samples.addLast(nowMs to totalBytes)
        while (samples.size > 2 && nowMs - samples.first().first > windowMs) samples.removeFirst()
        val (t0, b0) = samples.first()
        val elapsed = nowMs - t0
        return if (elapsed <= 0) 0 else (totalBytes - b0) * 1000 / elapsed
    }
}

/**
 * Upload speed for the time left (owner report, 19 December 2026: the time left read 3, 19, 44,
 * 20 and then 2 minutes inside a minute as the speed moved between 222 kB/s and 4.4 MB/s). It
 * counts the bytes of the whole run, across files, over a longer window, then eases the result, so
 * a short stall or burst moves the time left a little instead of throwing it about.
 */
class BatchRateMeter(
    private val windowMs: Long = 20_000,
    private val easeMs: Long = 8_000,
) {
    private val samples = ArrayDeque<Pair<Long, Long>>()
    private var eased = -1.0
    private var lastMs = -1L

    /** Records [runBytes], all bytes sent in this run so far, at [nowMs]; returns bytes a second. */
    fun record(nowMs: Long, runBytes: Long): Long {
        samples.addLast(nowMs to runBytes)
        while (samples.size > 2 && nowMs - samples.first().first > windowMs) samples.removeFirst()
        val (t0, b0) = samples.first()
        val elapsed = nowMs - t0
        if (elapsed <= 0L) return eased.coerceAtLeast(0.0).toLong()
        val raw = (runBytes - b0).coerceAtLeast(0L) * 1000.0 / elapsed
        eased = if (eased < 0.0 || lastMs < 0L) {
            raw
        } else {
            val step = (nowMs - lastMs).coerceAtLeast(0L).toDouble()
            val weight = 1.0 - kotlin.math.exp(-step / easeMs.toDouble())
            eased + (raw - eased) * weight
        }
        lastMs = nowMs
        return eased.toLong()
    }
}
