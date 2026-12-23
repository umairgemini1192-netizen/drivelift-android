package com.drivelift.app.feature.editor

import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** One tick mark (and optional non-overlapping label) on the editor timeline ruler. */
data class TimelineRulerTick(
    val timeUs: Long,
    val label: String?,
    val major: Boolean,
)

/**
 * Pure math for the CapCut-style dynamic timeline ruler, Fit zoom, clip length/speed badges,
 * and magnetic snapping. Keeps labels readable and non-overlapping at every zoom and font scale.
 */
object TimelineRulerModel {
    private const val US_PER_SEC = 1_000_000L
    const val FRAME_MODE_MIN_PX_PER_SECOND = 140f
    private val SECOND_STEPS = intArrayOf(1, 2, 5, 10, 15, 30, 60)

    /** Computes the pixels-per-second zoom that fits [durationUs] across ~88% of [viewportWidthPx]. */
    fun fitPxPerSecond(
        durationUs: Long,
        viewportWidthPx: Float,
        minPx: Float = 4f,
        maxPx: Float = 600f,
    ): Float {
        if (durationUs <= 0L || viewportWidthPx <= 0f) return 48f.coerceIn(minPx, maxPx)
        val usable = (viewportWidthPx * 0.88f).coerceAtLeast(1f)
        val sec = durationUs.toFloat() / US_PER_SEC.toFloat()
        return (usable / sec).coerceIn(minPx, maxPx)
    }

    /**
     * Generates ruler ticks covering [[visibleStartUs], [visibleEndUs]]:
     * - Zoomed out (< 140 px/s): seconds (`0:00`, `0:05`, `1:00`).
     * - Zoomed in (>= 140 px/s): frames (`10f`, `20f`, `0:01`).
     * Labels enforce [minLabelSpacingPx] scaled by [fontScale] so they never overlap.
     */
    fun ticks(
        visibleStartUs: Long,
        visibleEndUs: Long,
        pxPerSecond: Float,
        fontScale: Float = 1f,
        fps: Float = 30f,
        minLabelSpacingPx: Float = 64f,
    ): List<TimelineRulerTick> {
        if (pxPerSecond <= 0f || visibleEndUs < visibleStartUs) return emptyList()
        val safeFps = fps.takeIf { it.isFinite() && it > 0f } ?: 30f
        val safeMinLabelPx = max(minLabelSpacingPx * max(fontScale, 1f), 40f)
        val startUs = max(0L, visibleStartUs)

        if (pxPerSecond >= FRAME_MODE_MIN_PX_PER_SECOND) {
            // Frames count up from 0 inside each second and start again at the next one, and the
            // step always divides the second, so labels read 0:01, 5f, 10f ... never backwards
            // (owner report, 23 December 2026 PKT: the ruler read 20f, 15f, 9f, 4f).
            val wholeFps = safeFps.roundToInt().coerceAtLeast(1)
            val frameUs = US_PER_SEC.toDouble() / safeFps.toDouble()
            val frameStep = (1..wholeFps).firstOrNull { step ->
                wholeFps % step == 0 && (step / safeFps) * pxPerSecond >= safeMinLabelPx
            } ?: wholeFps
            val out = ArrayList<TimelineRulerTick>()
            var lastLabelX = Float.NEGATIVE_INFINITY
            var sec = startUs / US_PER_SEC
            val lastSec = visibleEndUs / US_PER_SEC
            while (sec <= lastSec) {
                var k = 0
                while (k < wholeFps) {
                    val timeUs = sec * US_PER_SEC + (k * frameUs).roundToLong()
                    if (timeUs >= startUs && timeUs <= visibleEndUs + (frameStep * frameUs).roundToLong()) {
                        val x = (timeUs - startUs) / 1_000_000f * pxPerSecond
                        val major = k == 0
                        val text = if (major) formatShortSecond(sec) else "${k}f"
                        val showLabel = x - lastLabelX >= safeMinLabelPx
                        if (showLabel) lastLabelX = x
                        out += TimelineRulerTick(timeUs = timeUs, label = if (showLabel) text else null, major = major)
                    }
                    k += frameStep
                }
                sec++
            }
            return out
        }

        val labelStepSec = SECOND_STEPS.firstOrNull { it * pxPerSecond >= safeMinLabelPx } ?: 60
        val minorStepSec = when {
            labelStepSec == 1 -> 1
            pxPerSecond >= 24f -> 1
            else -> max(1, labelStepSec / 5)
        }
        val firstSec = (startUs / US_PER_SEC).let { it - (it % minorStepSec) }.coerceAtLeast(0L)
        val lastSec = visibleEndUs / US_PER_SEC + minorStepSec
        val out = ArrayList<TimelineRulerTick>()
        var lastLabelX = Float.NEGATIVE_INFINITY
        var sec = firstSec
        while (sec <= lastSec) {
            val timeUs = sec * US_PER_SEC
            val x = (timeUs - startUs) / 1_000_000f * pxPerSecond
            val major = sec % labelStepSec == 0L
            val showLabel = major && (x - lastLabelX >= safeMinLabelPx)
            if (showLabel) lastLabelX = x
            out += TimelineRulerTick(
                timeUs = timeUs,
                label = if (showLabel) formatShortSecond(sec) else null,
                major = major,
            )
            sec += minorStepSec
        }
        return out
    }

    private fun formatShortSecond(sec: Long): String {
        val m = sec / 60L
        val s = sec % 60L
        return String.format(Locale.US, "%d:%02d", m, s)
    }

    /** Compact clip length badge, e.g. `"0.2s"`, `"4.5s"`, `"1:05"`. */
    fun formatClipBadgeLength(durationUs: Long): String {
        val safeUs = durationUs.coerceAtLeast(0L)
        val tenths = (safeUs + 50_000L) / 100_000L
        if (tenths >= 600L) {
            val totalSec = safeUs / US_PER_SEC
            return formatShortSecond(totalSec)
        }
        val whole = tenths / 10L
        val frac = tenths % 10L
        return if (frac == 0L) "${whole}s" else "${whole}.${frac}s"
    }

    /** Compact clip speed badge (e.g. `"0.1x"`, `"1.5x"`), or null when speed is normal `1.00x`. */
    fun formatClipBadgeSpeed(speedHundredths: Int): String? {
        if (speedHundredths == 100) return null
        val x = speedHundredths / 100f
        return if (speedHundredths % 10 == 0) {
            String.format(Locale.US, "%.1fx", x)
        } else {
            String.format(Locale.US, "%.2fx", x)
        }
    }

    /** Nearest target within [thresholdUs], or null when nothing is within snap reach. */
    fun findSnapPoint(candidateUs: Long, targetsUs: List<Long>, thresholdUs: Long): Long? {
        if (thresholdUs <= 0L || targetsUs.isEmpty()) return null
        var best: Long? = null
        var bestDist = thresholdUs + 1L
        for (target in targetsUs) {
            val dist = kotlin.math.abs(target - candidateUs)
            if (dist <= thresholdUs && dist < bestDist) {
                bestDist = dist
                best = target
            }
        }
        return best
    }
}

/**
 * Stateful controller for scrubbing the editor timeline.
 *
 * Accumulates finger movement from the gesture-start anchor rather than re-adding each frame's
 * delta to a post-snap playhead, so snapping never pulls the playhead back to 0:00 or traps it
 * on a cut or marker. Caps magnetic snap reach at [MAX_SCRUB_SNAP_US] so zoomed-out scrubbing
 * stays smooth.
 */
class TimelineScrubController {
    var anchorPlayheadUs: Long = 0L
        private set
    var cumulativeDxPx: Float = 0f
        private set
    var lastOutputUs: Long = 0L
        private set
    var escapedAnchor: Boolean = false
        private set

    fun start(playheadUs: Long) {
        anchorPlayheadUs = playheadUs
        cumulativeDxPx = 0f
        lastOutputUs = playheadUs
        escapedAnchor = false
    }

    fun dragBy(
        dxPx: Float,
        pxPerSecond: Float,
        durationUs: Long,
        snapping: Boolean,
        snapTargetsUs: List<Long>,
        snapThresholdPx: Float,
    ): Pair<Long, Long?> {
        if (pxPerSecond <= 0f || durationUs <= 0L) return lastOutputUs to null
        cumulativeDxPx += dxPx
        val rawUs = (anchorPlayheadUs + (-cumulativeDxPx / pxPerSecond * 1_000_000.0).roundToLong())
            .coerceIn(0L, durationUs)
        val pxThresholdUs = (snapThresholdPx / pxPerSecond * 1_000_000.0).roundToLong().coerceAtLeast(0L)
        val thresholdUs = minOf(pxThresholdUs, MAX_SCRUB_SNAP_US)
        if (!escapedAnchor && kotlin.math.abs(rawUs - anchorPlayheadUs) > maxOf(thresholdUs * 2L, 1L)) {
            escapedAnchor = true
        }
        val snapUs = if (snapping && thresholdUs > 0L) {
            val eligible = if (escapedAnchor) {
                snapTargetsUs
            } else {
                snapTargetsUs.filter { it != anchorPlayheadUs }
            }
            TimelineRulerModel.findSnapPoint(rawUs, eligible, thresholdUs)
        } else {
            null
        }
        val output = snapUs ?: rawUs
        lastOutputUs = output
        return output to snapUs
    }

    fun end(): Long = lastOutputUs

    companion object {
        const val MAX_SCRUB_SNAP_US = 150_000L
    }
}
