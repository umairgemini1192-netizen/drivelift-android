package com.drivelift.app.feature.edgelight

import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.os.Build
import android.view.RoundedCorner
import android.view.WindowInsets

/** Screen corner radii and optional top camera cutout rect used to trace the real display edge. */
data class EdgeLightMetrics(
    val widthPx: Float,
    val heightPx: Float,
    val topLeftRadiusPx: Float,
    val topRightRadiusPx: Float,
    val bottomRightRadiusPx: Float,
    val bottomLeftRadiusPx: Float,
    val topCutoutRect: RectF? = null,
) {
    companion object {
        fun fromWindowInsets(
            widthPx: Float,
            heightPx: Float,
            insets: WindowInsets?,
            fallbackCornerPx: Float,
        ): EdgeLightMetrics {
            val tl = readCorner(insets, RoundedCorner.POSITION_TOP_LEFT, fallbackCornerPx)
            val tr = readCorner(insets, RoundedCorner.POSITION_TOP_RIGHT, fallbackCornerPx)
            val br = readCorner(insets, RoundedCorner.POSITION_BOTTOM_RIGHT, fallbackCornerPx)
            val bl = readCorner(insets, RoundedCorner.POSITION_BOTTOM_LEFT, fallbackCornerPx)
            val cutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val dc = insets?.displayCutout
                // On API 31+, prefer the real cutout path bounds over boundingRectTop, which
                // expands up to top=0 even for a punch-hole sitting below the screen edge.
                val pathBounds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    dc?.cutoutPath?.let { path ->
                        RectF().also { path.computeBounds(it, true) }
                    }?.takeIf { !it.isEmpty }
                } else {
                    null
                }
                pathBounds
                    ?: dc?.boundingRectTop?.takeIf { !it.isEmpty }?.let { RectF(it) }
                    ?: dc?.boundingRects?.firstOrNull { !it.isEmpty && it.top <= heightPx * 0.12f }?.let { RectF(it) }
            } else {
                null
            }
            return EdgeLightMetrics(
                widthPx = widthPx.coerceAtLeast(1f),
                heightPx = heightPx.coerceAtLeast(1f),
                topLeftRadiusPx = tl,
                topRightRadiusPx = tr,
                bottomRightRadiusPx = br,
                bottomLeftRadiusPx = bl,
                topCutoutRect = cutout,
            )
        }

        private fun readCorner(insets: WindowInsets?, position: Int, fallback: Float): Float {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && insets != null) {
                val corner = insets.getRoundedCorner(position)
                if (corner != null && corner.radius > 0) return corner.radius.toFloat()
            }
            return fallback
        }
    }
}

/**
 * True only when the top cutout actually touches the screen's top edge (within
 * [edgeTouchThresholdPx], as on a teardrop notch) and overlaps the straight span between corners.
 * A punch-hole camera sitting below the top edge returns false so the line stays straight.
 */
fun shouldDipForTopCutout(
    metrics: EdgeLightMetrics,
    insetPx: Float,
    cutoutClearancePx: Float,
    edgeTouchThresholdPx: Float = 0f,
): Boolean {
    val left = insetPx.coerceAtLeast(0f)
    val top = insetPx.coerceAtLeast(0f)
    val right = (metrics.widthPx - insetPx).coerceAtLeast(left + 2f)
    val bottom = (metrics.heightPx - insetPx).coerceAtLeast(top + 2f)
    val maxR = minOf(right - left, bottom - top) * 0.45f
    val tl = metrics.topLeftRadiusPx.coerceIn(0f, maxR)
    val tr = metrics.topRightRadiusPx.coerceIn(0f, maxR)
    val cutout = metrics.topCutoutRect?.takeIf {
        it.width() > 0f && it.bottom > top && it.left < right && it.right > left
    } ?: return false
    if (cutout.top > top + edgeTouchThresholdPx.coerceAtLeast(0f)) return false
    val topSpanStart = left + tl
    val topSpanEnd = right - tr
    return cutout.right + cutoutClearancePx > topSpanStart + 4f &&
        cutout.left - cutoutClearancePx < topSpanEnd - 4f
}

/**
 * Builds a closed clockwise perimeter [Path] following the screen's real rounded corners.
 * The top line runs straight unless the camera cutout touches the top edge (within
 * [edgeTouchThresholdPx], e.g. a teardrop notch), in which case it dips smoothly underneath.
 */
fun buildEdgeLightPath(
    metrics: EdgeLightMetrics,
    insetPx: Float,
    cutoutClearancePx: Float,
    edgeTouchThresholdPx: Float = 0f,
): Path {
    val left = insetPx.coerceAtLeast(0f)
    val top = insetPx.coerceAtLeast(0f)
    val right = (metrics.widthPx - insetPx).coerceAtLeast(left + 2f)
    val bottom = (metrics.heightPx - insetPx).coerceAtLeast(top + 2f)
    val w = right - left
    val h = bottom - top
    val maxR = minOf(w, h) * 0.45f
    val tl = metrics.topLeftRadiusPx.coerceIn(0f, maxR)
    val tr = metrics.topRightRadiusPx.coerceIn(0f, maxR)
    val br = metrics.bottomRightRadiusPx.coerceIn(0f, maxR)
    val bl = metrics.bottomLeftRadiusPx.coerceIn(0f, maxR)

    val cutout = metrics.topCutoutRect
    val topSpanStart = left + tl
    val topSpanEnd = right - tr
    val hasTopCutout = shouldDipForTopCutout(metrics, insetPx, cutoutClearancePx, edgeTouchThresholdPx)

    return Path().apply {
        if (hasTopCutout && cutout != null) {
            val cLeft = (cutout.left - cutoutClearancePx).coerceIn(topSpanStart, topSpanEnd)
            val cRight = (cutout.right + cutoutClearancePx).coerceIn(cLeft, topSpanEnd)
            val cBottom = (cutout.bottom + cutoutClearancePx).coerceIn(top, bottom - maxOf(bl, br) - 2f)
            val cMid = (cLeft + cRight) / 2f
            val ramp = (cutoutClearancePx * 1.4f).coerceAtLeast(8f)
            val leadLeft = (cLeft - ramp).coerceAtLeast(topSpanStart)
            val leadRight = (cRight + ramp).coerceAtMost(topSpanEnd)
            // Start at the center underneath the camera cutout, moving clockwise.
            moveTo(cMid, cBottom)
            lineTo(cRight, cBottom)
            quadTo(cRight + (leadRight - cRight) * 0.5f, cBottom, leadRight, top)
            lineTo(right - tr, top)
            if (tr > 0f) arcTo(RectF(right - tr * 2f, top, right, top + tr * 2f), -90f, 90f, false)
            lineTo(right, bottom - br)
            if (br > 0f) arcTo(RectF(right - br * 2f, bottom - br * 2f, right, bottom), 0f, 90f, false)
            lineTo(left + bl, bottom)
            if (bl > 0f) arcTo(RectF(left, bottom - bl * 2f, left + bl * 2f, bottom), 90f, 90f, false)
            lineTo(left, top + tl)
            if (tl > 0f) arcTo(RectF(left, top, left + tl * 2f, top + tl * 2f), 180f, 90f, false)
            lineTo(leadLeft, top)
            quadTo(leadLeft + (cLeft - leadLeft) * 0.5f, cBottom, cLeft, cBottom)
            close()
        } else {
            val midX = (left + right) / 2f
            moveTo(midX, top)
            lineTo(right - tr, top)
            if (tr > 0f) arcTo(RectF(right - tr * 2f, top, right, top + tr * 2f), -90f, 90f, false)
            lineTo(right, bottom - br)
            if (br > 0f) arcTo(RectF(right - br * 2f, bottom - br * 2f, right, bottom), 0f, 90f, false)
            lineTo(left + bl, bottom)
            if (bl > 0f) arcTo(RectF(left, bottom - bl * 2f, left + bl * 2f, bottom), 90f, 90f, false)
            lineTo(left, top + tl)
            if (tl > 0f) arcTo(RectF(left, top, left + tl * 2f, top + tl * 2f), 180f, 90f, false)
            close()
        }
    }
}

/** True if the cutout rectangle bottom cleared by [cutoutClearancePx] stays below the camera. */
fun edgeLightClearsCutout(metrics: EdgeLightMetrics, cutoutClearancePx: Float): Float {
    val cutout = metrics.topCutoutRect ?: return 0f
    return (cutout.bottom + cutoutClearancePx).coerceAtLeast(0f)
}

/**
 * Builds the opening spark circle starting at 12 o'clock and tracing clockwise so its
 * normalized point order matches [buildEdgeLightPath] during the morph stretch.
 */
fun buildSparkCirclePath(
    metrics: EdgeLightMetrics,
    cutoutClearancePx: Float,
    sparkRadiusPx: Float,
): Path {
    val cx = metrics.widthPx / 2f
    val cy = (metrics.topCutoutRect?.bottom ?: (sparkRadiusPx * 1.4f)) + cutoutClearancePx + sparkRadiusPx * 1.15f
    val r = sparkRadiusPx.coerceAtLeast(4f)
    return Path().apply {
        addArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f, 359.9f)
        close()
    }
}

/**
 * Morphs [startPath] into [endPath] by interpolating [samples] evenly spaced matched points
 * along both paths, so the spark circle itself stretches out into the screen's rounded edge.
 * Enough points that the rounded corners stay round until the real edge takes over.
 */
fun buildMorphedEdgePath(
    startPath: Path,
    endPath: Path,
    fraction: Float,
    samples: Int = 288,
): Path {
    val t = fraction.coerceIn(0f, 1f)
    val count = samples.coerceAtLeast(16)
    val pmStart = PathMeasure(startPath, false)
    val pmEnd = PathMeasure(endPath, false)
    val startLen = pmStart.length
    val endLen = pmEnd.length
    val out = Path()
    if (startLen <= 0.01f || endLen <= 0.01f) {
        out.set(if (t < 0.5f) startPath else endPath)
        return out
    }
    val p0 = FloatArray(2)
    val p1 = FloatArray(2)
    for (i in 0 until count) {
        val u = i.toFloat() / count.toFloat()
        pmStart.getPosTan(u * startLen, p0, null)
        pmEnd.getPosTan(u * endLen, p1, null)
        val x = p0[0] + (p1[0] - p0[0]) * t
        val y = p0[1] + (p1[1] - p0[1]) * t
        if (i == 0) out.moveTo(x, y) else out.lineTo(x, y)
    }
    out.close()
    return out
}
