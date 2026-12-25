package com.drivelift.app.feature.edgelight

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import androidx.compose.ui.graphics.toArgb
import com.drivelift.app.ui.Tokens

/**
 * Shared Canvas renderer used identically by both the full-screen overlay [EdgeLightWindow] and
 * the Settings preview / Roborazzi screenshot tests. Draws [EdgeSmoke] first and the rim over it.
 */
internal class EdgeLightRenderer(
    private val density: Float,
    smokeLoop: EdgeSmokeLoop,
) {
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val corePx = Tokens.LightFill.EdgeCoreWidth.value * density
    private val smoke = EdgeSmoke(smokeLoop)
    private val segmentPath = Path()
    private val position = FloatArray(2)
    private var outline: Outline? = null

    /** The paths for one screen shape. Kept between frames, because the shape rarely changes. */
    private inner class Outline(val metrics: EdgeLightMetrics) {
        private val clearance = Tokens.EdgeLight.CutoutClearance.value * density
        val perimeter: Path =
            buildEdgeLightPath(metrics, corePx * 0.5f, clearance, Tokens.EdgeLight.NotchTouchThreshold.value * density)
        val measure = PathMeasure(perimeter, false)
        val length: Float = measure.length.coerceAtLeast(1f)
        val circle: Path = buildSparkCirclePath(metrics, clearance, Tokens.EdgeLight.SparkRadius.value * density)
        val shape = EdgeSmokeShape(
            width = metrics.widthPx,
            height = metrics.heightPx,
            topLeft = metrics.topLeftRadiusPx,
            topRight = metrics.topRightRadiusPx,
            bottomRight = metrics.bottomRightRadiusPx,
            bottomLeft = metrics.bottomLeftRadiusPx,
        )
    }

    fun draw(canvas: Canvas, state: EdgeLightState, metrics: EdgeLightMetrics) {
        if (!state.active || state.phase == EdgeLightPhase.IDLE) return
        if (metrics.widthPx <= 0f || metrics.heightPx <= 0f) return
        val edge = outline?.takeIf { it.metrics == metrics } ?: Outline(metrics).also { outline = it }
        val color = state.color.toArgb() or (0xFF shl 24)

        drawSmoke(canvas, state, edge, color)
        when (state.phase) {
            EdgeLightPhase.IDLE -> Unit
            EdgeLightPhase.SPARK_CIRCLE -> {
                val p = (state.phaseElapsedMs.toFloat() / Tokens.EdgeLight.SPARK_CIRCLE_MS).coerceIn(0f, 1f)
                val circle = PathMeasure(edge.circle, false)
                segmentPath.reset()
                circle.getSegment(0f, circle.length * p, segmentPath, true)
                strokeGlowing(canvas, segmentPath, color, 1f, widen = 1.2f)
                if (circle.getPosTan(circle.length * p, position, null)) {
                    sparkPaint.color = withAlpha(lerpToWhite(color, 0.7f), 0.95f)
                    sparkPaint.maskFilter = BlurMaskFilter(corePx * 3f, BlurMaskFilter.Blur.NORMAL)
                    canvas.drawCircle(position[0], position[1], corePx * 3.6f, sparkPaint)
                    sparkPaint.maskFilter = null
                }
            }
            EdgeLightPhase.BLOOM_STRETCH -> {
                val p = (state.phaseElapsedMs.toFloat() / Tokens.EdgeLight.BLOOM_STRETCH_MS).coerceIn(0f, 1f)
                val eased = 1f - (1f - p) * (1f - p)
                val morphed = buildMorphedEdgePath(edge.circle, edge.perimeter, eased)
                strokeGlowing(canvas, morphed, color, 0.85f + 0.15f * eased, widen = 1.8f - 0.8f * eased)
            }
            EdgeLightPhase.SMOKY_DRIFT -> drawProgressRim(canvas, edge, state.progress, color)
            EdgeLightPhase.CLOSE_AND_FADE -> {
                val p = (state.phaseElapsedMs.toFloat() / Tokens.EdgeLight.CLOSE_FADE_MS).coerceIn(0f, 1f)
                strokeRim(canvas, edge.perimeter, color, 1f - p, widen = 1.4f - 0.4f * p)
            }
            EdgeLightPhase.CALL_PULSE -> {
                val pulse = edgeCallPulse(state)
                strokeRim(canvas, edge.perimeter, color, 0.55f + 0.45f * pulse, widen = 1f + 0.5f * pulse)
            }
            EdgeLightPhase.MESSAGE_SWEEP -> {
                val fade = edgeSweepFade(state)
                if (state.stillMode) {
                    strokeRim(canvas, edge.perimeter, color, 1f)
                } else {
                    val head = edge.length * sweepProgress(state)
                    strokeGlowing(canvas, perimeterPart(edge, head - edge.length * 0.28f, head), color, fade, widen = 1.6f)
                }
            }
        }
    }

    /** Frees the smoke's bitmaps. The next [draw] starts reading them again. */
    fun free() = smoke.free()

    private fun drawSmoke(canvas: Canvas, state: EdgeLightState, edge: Outline, color: Int) {
        val strength = edgeSmokeStrength(state)
        if (strength <= 0f) return
        val sweep = if (state.phase == EdgeLightPhase.MESSAGE_SWEEP && !state.stillMode) {
            // The smoke follows the light round the screen and thins out behind it.
            val head = turnAt(edge, edge.length * sweepProgress(state))
            val tail = turnAt(edge, edge.length * (sweepProgress(state) - 0.42f))
            EdgeSmokeSweep(head = head, trail = if (tail <= head) head - tail else head - tail + 1f)
        } else {
            EdgeSmokeSweep.ALL_ROUND
        }
        smoke.draw(canvas, edge.shape, color, edgeSmokeFrame(state), strength, sweep)
    }

    private fun sweepProgress(state: EdgeLightState): Float =
        (state.phaseElapsedMs.toFloat() / Tokens.EdgeLight.MESSAGE_SWEEP_MS).coerceIn(0f, 1f)

    /** Where [distance] along the perimeter lies round the screen, in turns from 12 o'clock. */
    private fun turnAt(edge: Outline, distance: Float): Float {
        edge.measure.getPosTan(wrap(distance, edge.length), position, null)
        return EdgeSmokeSweep.turnOf(position[0] - edge.metrics.widthPx / 2f, position[1] - edge.metrics.heightPx / 2f)
    }

    /** The whole rim is lit; the part that shows progress, out from the top on both sides, is brightest. */
    private fun drawProgressRim(canvas: Canvas, edge: Outline, progress: Float, color: Int) {
        strokePaint.color = withAlpha(lerpToWhite(color, 0.30f), Tokens.EdgeLight.RIM_REST_ALPHA)
        strokePaint.strokeWidth = corePx
        canvas.drawPath(edge.perimeter, strokePaint)
        val half = edge.length / 2f * progress.coerceIn(0.02f, 1f)
        strokeRim(canvas, perimeterPart(edge, -half, half), color, 1f, widen = 1.25f)
    }

    /** The perimeter between [from] and [to], measured from the top centre; [from] may lie before it. */
    private fun perimeterPart(edge: Outline, from: Float, to: Float): Path {
        segmentPath.reset()
        if (from < 0f) edge.measure.getSegment(edge.length + from, edge.length, segmentPath, true)
        // Joined to the part before the top centre, so the two halves never overlap in a bright dot.
        if (to > 0f) edge.measure.getSegment(from.coerceAtLeast(0f), to, segmentPath, from >= 0f)
        return segmentPath
    }

    /** The fine bright line on the screen's edge. Its glow comes with the smoke, so it needs no blur. */
    private fun strokeRim(canvas: Canvas, path: Path, color: Int, alpha: Float, widen: Float = 1f) {
        if (alpha <= 0.01f) return
        strokePaint.color = withAlpha(lerpToWhite(color, 0.45f), 0.92f * alpha)
        strokePaint.strokeWidth = corePx * widen
        canvas.drawPath(path, strokePaint)
    }

    /** A line with its own blurred glow, for the opening ring and a message's sweep: a second or two. */
    private fun strokeGlowing(canvas: Canvas, path: Path, color: Int, alpha: Float, widen: Float) {
        if (alpha <= 0.01f) return
        val glowPx = Tokens.LightFill.EdgeGlowWidth.value * density * widen
        strokePaint.color = withAlpha(color, 0.30f * alpha)
        strokePaint.strokeWidth = glowPx
        strokePaint.maskFilter = BlurMaskFilter(glowPx * 0.45f, BlurMaskFilter.Blur.NORMAL)
        canvas.drawPath(path, strokePaint)
        strokePaint.maskFilter = null
        strokeRim(canvas, path, color, alpha, widen)
    }

    private fun wrap(distance: Float, length: Float): Float = if (distance < 0f) distance + length else distance

    private fun withAlpha(argb: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f).toInt()
        return (argb and 0x00FFFFFF) or (a shl 24)
    }

    private fun lerpToWhite(argb: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        val r = ((argb shr 16) and 0xFF)
        val g = ((argb shr 8) and 0xFF)
        val b = (argb and 0xFF)
        val nr = (r + (255 - r) * k).toInt()
        val ng = (g + (255 - g) * k).toInt()
        val nb = (b + (255 - b) * k).toInt()
        return (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
    }
}
