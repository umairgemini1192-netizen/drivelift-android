package com.drivelift.app.feature.edgelight

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.drivelift.app.ui.Tokens
import kotlin.math.PI
import kotlin.math.sin

private const val EDGE_SMOKE_AGSL = """
uniform float2 size;
uniform float time;
uniform float strength;
uniform float inwardFraction;
layout(color) uniform half4 accent;

half4 main(float2 p) {
    float minDim = max(min(size.x, size.y), 1.0);
    float maxBandPx = max(minDim * inwardFraction, 12.0);
    float dx = min(p.x, size.x - p.x);
    float dy = min(p.y, size.y - p.y);
    float edgePx = min(dx, dy);
    float wave = 0.14 * sin((p.y / minDim) * 10.0 + time * 1.8) +
        0.10 * sin((p.x / minDim) * 8.0 - time * 1.3);
    float bandPx = max(maxBandPx * (0.72 + 0.28 * strength + wave), 12.0);
    float t = clamp(1.0 - edgePx / bandPx, 0.0, 1.0);
    float drift = 0.78 + 0.22 * sin((edgePx / maxBandPx) * 12.0 - time * 2.4);
    float alpha = clamp(t * t * drift * strength * 0.65, 0.0, 0.65);
    half3 rgb = min(accent.rgb * half(alpha), half3(alpha));
    return half4(rgb, half(alpha));
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class EdgeLightSmokeShader {
    private val shader = RuntimeShader(EDGE_SMOKE_AGSL)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun draw(canvas: Canvas, width: Float, height: Float, timeSec: Float, strength: Float, color: Color) {
        if (strength <= 0.01f || width <= 0f || height <= 0f) return
        shader.setFloatUniform("size", width, height)
        shader.setFloatUniform("time", timeSec)
        shader.setFloatUniform("strength", strength.coerceIn(0f, 1f))
        shader.setFloatUniform("inwardFraction", Tokens.EdgeLight.SMOKE_INWARD_FRACTION)
        shader.setColorUniform("accent", android.graphics.Color.valueOf(color.red, color.green, color.blue, 1f).pack())
        paint.shader = shader
        canvas.drawRect(0f, 0f, width, height, paint)
    }
}

/**
 * Shared Canvas renderer used identically by both the full-screen overlay [EdgeLightWindow] and
 * the Settings preview / Roborazzi screenshot tests. Uses plain Canvas/Path strokes everywhere
 * with an optional AGSL smoky inward drift on API 33+ when not in still mode.
 */
internal class EdgeLightRenderer(
    private val density: Float,
) {
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val smokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val segmentPath = Path()
    private val smokeShader: EdgeLightSmokeShader? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { EdgeLightSmokeShader() }.getOrNull()
        } else {
            null
        }

    fun draw(canvas: Canvas, state: EdgeLightState, metrics: EdgeLightMetrics) {
        if (!state.active || state.phase == EdgeLightPhase.IDLE) return
        val w = metrics.widthPx
        val h = metrics.heightPx
        if (w <= 0f || h <= 0f) return

        val thinPx = Tokens.EdgeLight.ThinLineWidth.value * density
        val glowPx = Tokens.EdgeLight.GlowStrokeWidth.value * density
        val cutoutClearPx = Tokens.EdgeLight.CutoutClearance.value * density
        val notchTouchPx = Tokens.EdgeLight.NotchTouchThreshold.value * density
        val sparkRadiusPx = Tokens.EdgeLight.SparkRadius.value * density
        val insetPx = thinPx * 0.6f
        val perimeter = buildEdgeLightPath(metrics, insetPx, cutoutClearPx, notchTouchPx)
        val pm = PathMeasure(perimeter, false)
        val totalLen = pm.length.coerceAtLeast(1f)
        val colorInt = state.color.toArgb()
        val timeSec = state.phaseElapsedMs / 1000f

        when (state.phase) {
            EdgeLightPhase.IDLE -> Unit
            EdgeLightPhase.SPARK_CIRCLE -> {
                val p = (state.phaseElapsedMs.toFloat() / Tokens.EdgeLight.SPARK_CIRCLE_MS).coerceIn(0f, 1f)
                val circlePath = buildSparkCirclePath(metrics, cutoutClearPx, sparkRadiusPx)
                val cpm = PathMeasure(circlePath, false)
                segmentPath.reset()
                cpm.getSegment(0f, cpm.length * p, segmentPath, true)
                strokeGlowAndCore(canvas, segmentPath, colorInt, glowPx * 1.2f, thinPx * 1.4f, 1f)
                val pos = FloatArray(2)
                if (cpm.getPosTan(cpm.length * p, pos, null)) {
                    sparkPaint.color = withAlpha(lerpToWhite(colorInt, 0.7f), 0.95f)
                    sparkPaint.maskFilter = BlurMaskFilter(glowPx * 0.6f, BlurMaskFilter.Blur.NORMAL)
                    canvas.drawCircle(pos[0], pos[1], thinPx * 2.2f, sparkPaint)
                    sparkPaint.maskFilter = null
                }
            }
            EdgeLightPhase.BLOOM_STRETCH -> {
                val p = (state.phaseElapsedMs.toFloat() / Tokens.EdgeLight.BLOOM_STRETCH_MS).coerceIn(0f, 1f)
                val eased = 1f - (1f - p) * (1f - p)
                val circlePath = buildSparkCirclePath(metrics, cutoutClearPx, sparkRadiusPx)
                val morphedPath = buildMorphedEdgePath(circlePath, perimeter, eased, samples = 96)
                strokeGlowAndCore(canvas, morphedPath, colorInt, glowPx * (1.8f - 0.6f * eased), thinPx * 1.6f, 0.85f + 0.15f * eased)
            }
            EdgeLightPhase.SMOKY_DRIFT -> {
                val p = (state.phaseElapsedMs.toFloat() / Tokens.EdgeLight.SMOKY_DRIFT_MS).coerceIn(0f, 1f)
                val driftStrength = if (state.stillMode) 1f else sin(p * PI.toFloat()).coerceIn(0f, 1f)
                if (!state.stillMode && smokeShader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    smokeShader.draw(canvas, w, h, timeSec, driftStrength, state.color)
                } else {
                    drawBlurredSmokeFallback(canvas, perimeter, w, h, colorInt, driftStrength)
                }
                drawProgressPerimeter(canvas, perimeter, pm, totalLen, state.progress, colorInt, glowPx, thinPx, 1f)
            }
            EdgeLightPhase.THIN_LINE -> {
                val waveBreath = if (state.stillMode) 1f else (0.86f + 0.14f * sin(timeSec * 2.1f))
                drawProgressPerimeter(canvas, perimeter, pm, totalLen, state.progress, colorInt, glowPx * waveBreath, thinPx, 1f)
            }
            EdgeLightPhase.CLOSE_AND_FADE -> {
                val p = (state.phaseElapsedMs.toFloat() / Tokens.EdgeLight.CLOSE_FADE_MS).coerceIn(0f, 1f)
                val alpha = (1f - p).coerceIn(0f, 1f)
                strokeGlowAndCore(canvas, perimeter, colorInt, glowPx * (0.9f + 0.5f * (1f - p)), thinPx, alpha)
            }
            EdgeLightPhase.CALL_PULSE -> {
                val pulse = if (state.stillMode) {
                    0.85f
                } else {
                    val phase = (state.phaseElapsedMs % Tokens.EdgeLight.CALL_PULSE_PERIOD_MS).toFloat() /
                        Tokens.EdgeLight.CALL_PULSE_PERIOD_MS
                    0.45f + 0.55f * (0.5f + 0.5f * sin(phase * 2f * PI.toFloat()))
                }
                strokeGlowAndCore(canvas, perimeter, colorInt, glowPx * (1.1f + 0.7f * pulse), thinPx * (1.1f + 0.4f * pulse), 0.55f + 0.45f * pulse)
            }
            EdgeLightPhase.MESSAGE_SWEEP -> {
                val p = (state.phaseElapsedMs.toFloat() / Tokens.EdgeLight.MESSAGE_SWEEP_MS).coerceIn(0f, 1f)
                val fadeOut = if (p > 0.78f) ((1f - p) / 0.22f).coerceIn(0f, 1f) else 1f
                if (state.stillMode) {
                    strokeGlowAndCore(canvas, perimeter, colorInt, glowPx * 1.2f, thinPx * 1.3f, 0.85f)
                } else {
                    val head = totalLen * p
                    val tailLen = totalLen * 0.28f
                    val start = (head - tailLen).coerceAtLeast(0f)
                    segmentPath.reset()
                    pm.getSegment(start, head, segmentPath, true)
                    strokeGlowAndCore(canvas, segmentPath, colorInt, glowPx * 1.6f, thinPx * 1.6f, fadeOut)
                    if (head < tailLen) {
                        segmentPath.reset()
                        pm.getSegment((totalLen - (tailLen - head)).coerceAtLeast(0f), totalLen, segmentPath, true)
                        strokeGlowAndCore(canvas, segmentPath, colorInt, glowPx * 1.4f, thinPx * 1.3f, fadeOut * 0.75f)
                    }
                }
            }
        }
    }

    /** Three layered blurred inward strokes used below API 33 and in still mode. */
    private fun drawBlurredSmokeFallback(
        canvas: Canvas,
        perimeter: Path,
        width: Float,
        height: Float,
        colorInt: Int,
        strength: Float,
    ) {
        if (strength <= 0.01f) return
        val maxBandPx = (minOf(width, height) * Tokens.EdgeLight.SMOKE_INWARD_FRACTION).coerceAtLeast(12f)
        val layers = arrayOf(
            Triple(maxBandPx * 1.8f, 0.18f, maxBandPx * 0.45f),
            Triple(maxBandPx * 1.0f, 0.30f, maxBandPx * 0.28f),
            Triple(maxBandPx * 0.42f, 0.45f, maxBandPx * 0.14f),
        )
        for ((strokeW, alpha, blur) in layers) {
            smokePaint.color = withAlpha(colorInt, alpha * strength)
            smokePaint.strokeWidth = strokeW
            smokePaint.maskFilter = BlurMaskFilter(blur.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            canvas.drawPath(perimeter, smokePaint)
        }
        smokePaint.maskFilter = null
    }

    private fun drawProgressPerimeter(
        canvas: Canvas,
        perimeter: Path,
        pm: PathMeasure,
        totalLen: Float,
        progress: Float,
        colorInt: Int,
        glowPx: Float,
        thinPx: Float,
        alphaScale: Float,
    ) {
        trackPaint.color = withAlpha(colorInt, 0.14f * alphaScale)
        trackPaint.strokeWidth = thinPx * 0.7f
        canvas.drawPath(perimeter, trackPaint)

        val clamped = progress.coerceIn(0.02f, 1f)
        val halfLen = (totalLen / 2f) * clamped
        segmentPath.reset()
        // Symmetric LightFill sweep outward from top-center along both sides.
        pm.getSegment(0f, halfLen, segmentPath, true)
        strokeGlowAndCore(canvas, segmentPath, colorInt, glowPx, thinPx, alphaScale)
        segmentPath.reset()
        pm.getSegment(totalLen - halfLen, totalLen, segmentPath, true)
        strokeGlowAndCore(canvas, segmentPath, colorInt, glowPx, thinPx, alphaScale)
    }

    private fun strokeGlowAndCore(
        canvas: Canvas,
        path: Path,
        colorInt: Int,
        glowPx: Float,
        thinPx: Float,
        alphaScale: Float,
    ) {
        if (alphaScale <= 0.01f) return
        glowPaint.color = withAlpha(colorInt, 0.30f * alphaScale)
        glowPaint.strokeWidth = glowPx
        glowPaint.maskFilter = BlurMaskFilter(glowPx * 0.45f, BlurMaskFilter.Blur.NORMAL)
        canvas.drawPath(path, glowPaint)
        glowPaint.maskFilter = null

        corePaint.color = withAlpha(lerpToWhite(colorInt, 0.45f), 0.92f * alphaScale)
        corePaint.strokeWidth = thinPx
        canvas.drawPath(path, corePaint)
    }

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
