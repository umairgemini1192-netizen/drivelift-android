package com.drivelift.app.feature.edgelight

import android.graphics.Path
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
                val topRect = dc?.boundingRectTop?.takeIf { !it.isEmpty }
                    ?: dc?.boundingRects?.firstOrNull { !it.isEmpty && it.top <= heightPx * 0.12f }
                topRect?.let { RectF(it) }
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
 * Builds a closed clockwise perimeter [Path] following the screen's real rounded corners.
 * When a top camera cutout intersects the top edge, the path dips smoothly underneath the cutout
 * expanded by [cutoutClearancePx] so the glowing line keeps clear of the punch-hole or notch.
 */
fun buildEdgeLightPath(
    metrics: EdgeLightMetrics,
    insetPx: Float,
    cutoutClearancePx: Float,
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

    val cutout = metrics.topCutoutRect?.takeIf {
        it.width() > 0f && it.bottom > top && it.left < right && it.right > left
    }
    val topSpanStart = left + tl
    val topSpanEnd = right - tr
    val hasTopCutout = cutout != null &&
        cutout.right + cutoutClearancePx > topSpanStart + 4f &&
        cutout.left - cutoutClearancePx < topSpanEnd - 4f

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
