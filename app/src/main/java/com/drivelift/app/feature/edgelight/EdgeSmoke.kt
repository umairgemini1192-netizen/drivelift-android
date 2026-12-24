package com.drivelift.app.feature.edgelight

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import com.drivelift.app.ui.Tokens
import kotlin.math.abs
import kotlin.math.ceil

/*
 * The edge light's smoke (owner request, 24 December 2026: match the reference picture). Thick,
 * uneven clouds roll in from all four edges, thickest at the sides, and thin out before a fifth of
 * the screen's width, so the middle stays clear.
 *
 * There is one cloud recipe. It reads a small seamless noise picture (EdgeSmokeTile) three times:
 * once slowly, to bend the other two so the clouds curl; once for where the smoke is thick or thin;
 * and once for the billows and folds inside it. The numbers live in EdgeSmokeRecipe and nowhere else:
 *
 * - Android 13 and later: EDGE_SMOKE_AGSL runs the recipe for every pixel on the graphics chip.
 * - Android 11 to 12L, and any software canvas: EdgeSmokeField runs it on a coarse grid that is
 *   stretched to the screen. Smoke is soft, so the two look the same.
 *
 * The clouds never depend on the colour, so every picked colour gets the same smoke.
 */

/** The cloud recipe for Android 13 and later. Same steps, in the same order, as [EdgeSmokeField]. */
internal const val EDGE_SMOKE_AGSL = """
uniform float2 size;
uniform float4 corners;
uniform float reach;
uniform float texels;
uniform float strength;
uniform float2 sweep;
uniform float2 massDrift;
uniform float2 foldDrift;
uniform float2 slowDrift;
layout(color) uniform half4 accent;
uniform shader clouds;

// x: how deep a point is for the smoke. y: how far in from the glass edge. Both in reaches.
float2 depthAt(float2 p) {
    float2 h = size * 0.5;
    float2 c = p - h;
    float corner = c.x < 0.0 ? (c.y < 0.0 ? corners.x : corners.w) : (c.y < 0.0 ? corners.y : corners.z);
    float2 a = abs(c) - h + corner;
    float near = (corner - length(max(a, 0.0)) - min(max(a.x, a.y), 0.0)) / reach;
    float2 e = (h - abs(c)) / reach * float2(1.0, ${EdgeSmokeRecipe.CAP_DEPTH});
    float meet = max(1.0 - abs(e.x - e.y) / ${EdgeSmokeRecipe.CORNER_ROUND}, 0.0);
    float deep = min(e.x, e.y) - meet * meet * ${EdgeSmokeRecipe.CORNER_ROUND} * 0.25;
    return float2(max(deep, near * ${EdgeSmokeRecipe.CORNER_FLOOR}), near);
}

float sweepLight(float2 c) {
    float behind = fract(sweep.x - atan(c.x, -c.y) / 6.2831853 + 1.0);
    return smoothstep(0.0, ${EdgeSmokeRecipe.SWEEP_FRONT}, behind) *
        (1.0 - smoothstep(sweep.y * ${EdgeSmokeRecipe.SWEEP_HOLD}, sweep.y, behind));
}

half4 main(float2 p) {
    float2 depth = depthAt(p);
    if (depth.y < 0.0 || depth.y >= 1.0) return half4(0.0);
    float d = min(depth.x * (1.0 + ${EdgeSmokeRecipe.ROLL_IN} * (1.0 - strength)), 1.0);
    float2 q = p * texels;
    float3 slow = float3(clouds.eval(q * ${EdgeSmokeRecipe.SLOW_SCALE} + slowDrift).rgb);
    float2 bend = (slow.rg - 0.5) * ${EdgeSmokeRecipe.BEND};
    float puff = float(clouds.eval(q * ${EdgeSmokeRecipe.MASS_SCALE} + bend + massDrift).r);
    float fold = float(clouds.eval(q.yx * ${EdgeSmokeRecipe.FOLD_SCALE} - bend + foldDrift).g);
    float mass = smoothstep(${EdgeSmokeRecipe.MASS_THIN}, ${EdgeSmokeRecipe.MASS_THICK}, mix(puff, slow.b, ${EdgeSmokeRecipe.MASS_SLOW_SHARE}));
    float billow = (0.5 - mix(fold, puff, ${EdgeSmokeRecipe.BILLOW_MASS_SHARE})) * ${EdgeSmokeRecipe.BILLOW}
        * smoothstep(0.0, ${EdgeSmokeRecipe.BILLOW_FROM}, d);
    float x = max(d * mix(${EdgeSmokeRecipe.THIN_STRETCH}, ${EdgeSmokeRecipe.THICK_STRETCH}, mass) + billow, 0.0);
    float fade = exp(-${EdgeSmokeRecipe.FALLOFF} * x) * (1.0 - smoothstep(${EdgeSmokeRecipe.TAIL_START}, 1.0, d));
    float density = fade * mix(${EdgeSmokeRecipe.THIN_DENSITY}, ${EdgeSmokeRecipe.THICK_DENSITY}, mass)
        * (${EdgeSmokeRecipe.FOLD_BASE} + ${EdgeSmokeRecipe.FOLD_GAIN} * fold);
    float smoke = ${EdgeSmokeRecipe.MAX_ALPHA} * (1.0 - exp(-${EdgeSmokeRecipe.DENSITY} * density));
    float glow = ${EdgeSmokeRecipe.RIM_GLOW} * exp(-${EdgeSmokeRecipe.RIM_FALLOFF} * depth.y);
    float alpha = (smoke + glow * (1.0 - smoke)) * strength;
    if (sweep.y > 0.0) alpha *= sweepLight(p - size * 0.5);
    return half4(accent.rgb * half(alpha), half(alpha));
}
"""

/** Runs [EDGE_SMOKE_AGSL] over the edge bands only; the clear middle costs nothing. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class EdgeSmokeShader {
    private val shader = RuntimeShader(EDGE_SMOKE_AGSL).apply {
        val size = EdgeSmokeTile.SIZE
        val tile = Bitmap.createBitmap(EdgeSmokeTile.argb, size, size, Bitmap.Config.ARGB_8888)
        val noise = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        noise.filterMode = BitmapShader.FILTER_MODE_LINEAR
        // As a buffer: the noise is numbers, not a picture, so no colour space may touch it.
        setInputBuffer("clouds", noise)
    }

    // No anti-aliasing, so the four bands meet without a seam; dithered, so dark smoke shows no steps.
    private val paint = Paint().apply { isDither = true }
    private val drift = FloatArray(6)

    fun draw(canvas: Canvas, shape: EdgeSmokeShape, color: Int, seconds: Float, strength: Float, sweep: EdgeSmokeSweep) {
        edgeSmokeDrift(seconds, drift)
        shader.setFloatUniform("size", shape.width, shape.height)
        shader.setFloatUniform("corners", shape.topLeft, shape.topRight, shape.bottomRight, shape.bottomLeft)
        shader.setFloatUniform("reach", shape.reach)
        shader.setFloatUniform("texels", shape.texels)
        shader.setFloatUniform("strength", strength)
        shader.setFloatUniform("sweep", sweep.head, sweep.trail)
        shader.setFloatUniform("massDrift", drift[0], drift[1])
        shader.setFloatUniform("foldDrift", drift[2], drift[3])
        shader.setFloatUniform("slowDrift", drift[4], drift[5])
        shader.setColorUniform("accent", color)
        paint.shader = shader
        val band = ceil(shape.reach)
        val w = shape.width
        val h = shape.height
        canvas.drawRect(0f, 0f, w, band, paint)
        canvas.drawRect(0f, h - band, w, h, paint)
        if (h > band * 2f) {
            canvas.drawRect(0f, band, band, h - band, paint)
            canvas.drawRect(w - band, band, w, h - band, paint)
        }
    }
}

/** Draws [EdgeSmokeField] stretched to the screen, for Android 11 to 12L and for software canvases. */
private class EdgeSmokeGrid(val shape: EdgeSmokeShape, cellPx: Float) {
    private val field = EdgeSmokeField(shape, cellPx)
    private val pixels = IntArray(field.columns * field.rows)
    private val bitmap = Bitmap.createBitmap(field.columns, field.rows, Bitmap.Config.ARGB_8888)
    private val target = RectF(0f, 0f, field.columns * cellPx, field.rows * cellPx)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { isDither = true }
    private var shown: Moment? = null

    private data class Moment(val color: Int, val seconds: Float, val strength: Float, val sweep: EdgeSmokeSweep)

    fun draw(canvas: Canvas, color: Int, seconds: Float, strength: Float, sweep: EdgeSmokeSweep) {
        val next = Moment(color, seconds, strength, sweep)
        // The smoke drifts so slowly that about 15 new grids a second look smooth; other frames reuse one.
        val since = shown?.let { if (it.color == color) abs(seconds - it.seconds) else 0f } ?: 0f
        if (next != shown && (since == 0f || since >= Tokens.EdgeLight.SMOKE_GRID_SECONDS)) {
            field.update(seconds, strength, sweep)
            val rgb = color and 0x00FFFFFF
            for (i in pixels.indices) {
                pixels[i] = ((field.alpha[i] * 255f + 0.5f).toInt() shl 24) or rgb
            }
            bitmap.setPixels(pixels, 0, field.columns, 0, 0, field.columns, field.rows)
            shown = next
        }
        canvas.drawBitmap(bitmap, null, target, paint)
    }
}

/** The edge light's smoke, drawn the best way this phone and this canvas allow. */
internal class EdgeSmoke(private val density: Float) {
    private var grid: EdgeSmokeGrid? = null
    private var shader: EdgeSmokeShader? = null
    private var shaderTried = false

    /** [color] must be opaque; [strength] runs from 0 (no smoke) to 1. */
    fun draw(
        canvas: Canvas,
        shape: EdgeSmokeShape,
        color: Int,
        seconds: Float,
        strength: Float,
        sweep: EdgeSmokeSweep = EdgeSmokeSweep.ALL_ROUND,
    ) {
        if (strength <= 0.01f) return
        // Android draws a RuntimeShader only on a hardware canvas; screenshots use a software one.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && canvas.isHardwareAccelerated) {
            if (!shaderTried) {
                shaderTried = true
                shader = runCatching { EdgeSmokeShader() }.getOrNull()
            }
            shader?.let {
                it.draw(canvas, shape, color, seconds, strength, sweep)
                return
            }
        }
        val current = grid?.takeIf { it.shape == shape }
            ?: EdgeSmokeGrid(shape, Tokens.EdgeLight.SmokeCell.value * density).also { grid = it }
        current.draw(canvas, color, seconds, strength, sweep)
    }
}
