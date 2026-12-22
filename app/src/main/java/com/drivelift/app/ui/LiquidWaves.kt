package com.drivelift.app.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/*
 * Liquid chrome waves (owner request, 23 December 2026 PKT: "Liquid waves too"). Only behind the
 * Phone page header: never in the island, and never under text without contrast. The waves sit
 * in the lower part of the header and fade out toward the top, where the title is, and their
 * brightest light stays far below white, so white text keeps its contrast on the dark glass.
 */

/** The waves' frame rate: smooth to the eye, and a quarter of the screen's 120 Hz work. */
private const val WAVE_FRAME_MS = 33L

/** The shader fades the waves out above this height, where the title row is. */
private const val WAVE_TOP = 0.55f

/** How bright the waves may get, so text drawn over the header keeps its contrast. */
private const val WAVE_STRENGTH = 0.55f

private const val WAVES_AGSL = """
uniform float2 size;
uniform float time;
uniform float top;
uniform float strength;
layout(color) uniform half4 cyan;
layout(color) uniform half4 violet;

float crest(float x, float base, float a, float f, float speed, float phase, float t) {
    return base + a * sin(x * f + t * speed + phase) + a * 0.45 * sin(x * f * 2.3 - t * speed * 1.4 + phase * 1.7);
}

half4 main(float2 p) {
    float2 uv = p / size;
    float t = time;
    float fade = smoothstep(top, top + 0.22, uv.y);
    half3 col = half3(0.0);
    float alpha = 0.0;
    for (int i = 0; i < 3; i++) {
        float fi = float(i);
        float base = mix(0.74, 0.92, fi / 2.0);
        float y = crest(uv.x * 6.2831, base, 0.05 - fi * 0.01, 1.0 + fi * 0.6, 0.55 + fi * 0.2, fi * 2.1, t);
        float body = smoothstep(y - 0.01, y + 0.01, uv.y);
        // Chrome: a bright line on each crest and a sheen that slides along the body.
        float line = exp(-pow((uv.y - y) * 90.0, 2.0));
        float sheen = 0.5 + 0.5 * sin(uv.x * 9.0 - t * 0.8 + fi * 1.3 + uv.y * 7.0);
        half3 tone = mix(cyan.rgb, violet.rgb, half(0.35 + 0.3 * sin(fi + t * 0.2)));
        col += tone * half(body * (0.10 + 0.10 * sheen) + line * 0.55);
        alpha += body * 0.16 + line * 0.5;
    }
    alpha = clamp(alpha, 0.0, 1.0) * fade * strength;
    return half4(col * half(fade * strength), half(alpha));
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class WaveShader {
    val shader = RuntimeShader(WAVES_AGSL)
    val brush = ShaderBrush(shader)

    fun set(width: Float, height: Float, time: Float) {
        shader.setFloatUniform("size", width, height)
        shader.setFloatUniform("time", time)
        shader.setFloatUniform("top", WAVE_TOP)
        shader.setFloatUniform("strength", WAVE_STRENGTH)
        shader.setColorUniform("cyan", android.graphics.Color.valueOf(0f, 0.83f, 1f, 1f).pack())
        shader.setColorUniform("violet", android.graphics.Color.valueOf(0.65f, 0.55f, 0.98f, 1f).pack())
    }
}

/**
 * Draws liquid chrome waves behind this element. On Android 13 and later they move through an
 * AGSL shader at about 30 frames a second, only while the header is on screen and the app is in
 * front, and only at FULL motion. Below Android 13, in battery saver or when warm (CALM), and with
 * animations removed (STILL), the same waves are drawn once and hold still.
 */
@Composable
fun Modifier.liquidWaves(): Modifier {
    val level = LocalMotionLevel.current
    val moving = level == MotionLevel.FULL && MotionKit.playEntrances && Build.VERSION.SDK_INT >= 33
    val time = remember { mutableFloatStateOf(0f) }
    val shader = remember(moving) {
        if (moving && Build.VERSION.SDK_INT >= 33) runCatching { WaveShader() }.getOrNull() else null
    }
    if (shader != null) {
        LaunchedEffect(shader) {
            val start = withInfiniteAnimationFrameNanos { it }
            while (true) {
                delay(WAVE_FRAME_MS)
                time.floatValue = (withInfiniteAnimationFrameNanos { it } - start) / 1_000_000_000f
            }
        }
    }
    return drawBehind {
        if (shader != null && Build.VERSION.SDK_INT >= 33) {
            shader.set(size.width, size.height, time.floatValue)
            drawRect(shader.brush)
        } else {
            drawLiquidWavesStill(time.floatValue)
        }
    }
}

/**
 * The same waves drawn with paths, at time [t] in seconds: the still fallback, and the frames
 * the frame-sheet test records.
 */
fun DrawScope.drawLiquidWavesStill(t: Float) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val cyan = GlassPalette.PrimaryCyan
    val violet = GlassPalette.SecondaryViolet
    for (i in 0 until 3) {
        val base = 0.74f + (0.92f - 0.74f) * i / 2f
        val amp = 0.05f - i * 0.01f
        val f = 1f + i * 0.6f
        val speed = 0.55f + i * 0.2f
        val phase = i * 2.1f
        fun crest(x: Float): Float {
            val a = x / w * 2f * PI.toFloat()
            return (base + amp * sin(a * f + t * speed + phase) + amp * 0.45f * sin(a * f * 2.3f - t * speed * 1.4f + phase * 1.7f)) * h
        }
        val body = Path()
        val line = Path()
        val steps = 48
        for (s in 0..steps) {
            val x = w * s / steps
            val y = crest(x)
            if (s == 0) {
                body.moveTo(x, y)
                line.moveTo(x, y)
            } else {
                body.lineTo(x, y)
                line.lineTo(x, y)
            }
        }
        body.lineTo(w, h)
        body.lineTo(0f, h)
        body.close()
        val tone = if (i == 1) violet else cyan
        val strength = WAVE_STRENGTH
        drawPath(
            body,
            Brush.verticalGradient(
                0f to tone.copy(alpha = 0.22f * strength),
                1f to tone.copy(alpha = 0.05f * strength),
                startY = base * h - amp * h,
                endY = h,
            ),
        )
        drawPath(line, tone.copy(alpha = 0.75f * strength), style = Stroke(width = 1.5f * density))
    }
    // The crests stay in the lowest third, below the title row, so the title keeps its contrast.
}
