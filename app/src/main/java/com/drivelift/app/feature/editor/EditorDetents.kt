package com.drivelift.app.feature.editor

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure magnetic haptic detent helpers for editor sliders/dials and aspect-ratio crop math.
 * Returns `(snappedValue, enteredDetent)` so UI vibrates once when landing on a key value.
 */
object EditorDetents {
    fun speed(value: Int, previous: Int, threshold: Int = 4): Pair<Int, Boolean> {
        val snapped = if (abs(value - 100) <= threshold) 100 else value
        val entered = snapped == 100 && previous != 100
        return snapped to entered
    }

    private val ROTATION_DETENTS = floatArrayOf(-270f, -180f, -90f, 0f, 90f, 180f, 270f)

    fun rotation(deg: Float, previousDeg: Float, threshold: Float = 2f): Pair<Float, Boolean> {
        val target = ROTATION_DETENTS.firstOrNull { abs(deg - it) <= threshold }
        if (target != null) {
            val entered = abs(previousDeg - target) > 0.01f
            return target to entered
        }
        return deg to false
    }

    /** Rounds an angle to 0.1 degree steps and normalizes -0.0f to 0f. */
    fun roundTenth(deg: Float): Float =
        ((deg * 10f).roundToInt() / 10f).let { if (it == 0f) 0f else it }

    /** Formats an angle with one decimal place, e.g. "0.0°" or "90.5°". */
    fun formatDegrees(deg: Float): String = String.format(Locale.US, "%.1f°", roundTenth(deg))

    /** True when [deg] sits on a cardinal rotation detent (0, +/-90, +/-180, +/-270). */
    fun isRotationDetent(deg: Float): Boolean = ROTATION_DETENTS.any { abs(deg - it) < 0.05f }

    /** Parses a typed exact angle without snapping to detents, clamped to [minDeg]..[maxDeg]. */
    fun parseExactAngle(text: String, minDeg: Float, maxDeg: Float): Float? {
        val cleaned = text.trim().removeSuffix("°").trim()
        if (cleaned.isEmpty()) return null
        val parsed = cleaned.toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
        return roundTenth(parsed).coerceIn(minDeg, maxDeg)
    }

    fun color(value: Float, previous: Float, threshold: Float = 0.04f): Pair<Float, Boolean> {
        val snapped = if (abs(value) <= threshold) 0f else value
        val entered = snapped == 0f && abs(previous) > 0.001f
        return snapped to entered
    }

    /** Computes a centered [ClipCrop] inside `[0..1]` for [aspect] relative to [sourceAspect] (w/h). */
    fun cropForAspect(
        aspect: CropAspect,
        sourceAspect: Float,
        currentRotationDeg: Float = 0f,
    ): ClipCrop {
        val ratio = aspect.ratio ?: return ClipCrop(rotationDeg = currentRotationDeg, aspect = CropAspect.CUSTOM)
        val safeSrc = sourceAspect.takeIf { it.isFinite() && it > 0.05f } ?: (16f / 9f)
        return if (ratio > safeSrc) {
            val h = (safeSrc / ratio).coerceIn(0.1f, 1f)
            val top = (1f - h) / 2f
            ClipCrop(left = 0f, top = top, right = 1f, bottom = top + h, rotationDeg = currentRotationDeg, aspect = aspect)
        } else {
            val w = (ratio / safeSrc).coerceIn(0.1f, 1f)
            val left = (1f - w) / 2f
            ClipCrop(left = left, top = 0f, right = left + w, bottom = 1f, rotationDeg = currentRotationDeg, aspect = aspect)
        }
    }
}
