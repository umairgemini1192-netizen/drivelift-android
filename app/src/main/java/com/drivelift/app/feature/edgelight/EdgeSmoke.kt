package com.drivelift.app.feature.edgelight

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import kotlin.math.PI
import kotlin.math.atan2

/*
 * The edge light's smoke (owner request, 25 December 2026): the approved loop, in the light's colour.
 * Each picture of the loop holds A, how opaque the smoke is, and l, how light it is. For a colour c:
 *
 *   L   = 0.4 + 1.1 * l
 *   C   = c * min(L, 1) + (1 - c) * clamp(L - 1, 0, 1) * 0.9
 *   rgb = C * 0.94 * A,  alpha = 0.86 * A,  with rgb never above alpha
 *
 * The graphics chip works this out with Canvas's own colour filters and blend modes, which are the
 * same on Android 11 to 17 and on the software canvas the screenshots use. So this is the one way
 * the smoke is drawn. The look belongs to the loop's files: change it there, not here.
 */

/** The screen the smoke fills: its size and its rounded corners, in px. */
internal data class EdgeSmokeShape(
    val width: Float,
    val height: Float,
    val topLeft: Float,
    val topRight: Float,
    val bottomRight: Float,
    val bottomLeft: Float,
)

/**
 * The part of a message sweep that is lit: [head] is where the light is now and [trail] how much
 * smoke it leaves behind it, both in turns round the screen, clockwise from 12 o'clock.
 * [ALL_ROUND] lights every edge.
 */
internal data class EdgeSmokeSweep(val head: Float, val trail: Float) {
    /** How much of the smoke shows [behind] turns behind the light: 0 to 1. */
    fun light(behind: Float): Float =
        smoothstep(0f, SWEEP_FRONT, behind) * (1f - smoothstep(trail * SWEEP_HOLD, trail, behind))

    companion object {
        val ALL_ROUND = EdgeSmokeSweep(0f, 0f)

        /** How soft the sweep's front is, in turns, and how much of its trail stays at full strength. */
        const val SWEEP_FRONT = 0.03f
        const val SWEEP_HOLD = 0.3f

        /** Where a point lies round the middle of the screen: 0 at the top, 0.25 at the right. */
        fun turnOf(dx: Float, dy: Float): Float {
            val turn = atan2(dx, -dy) / (2f * PI.toFloat())
            return if (turn < 0f) turn + 1f else turn
        }
    }
}

/** Draws the pictures of [loop] over the whole screen, inside its rounded corners. */
internal class EdgeSmoke(private val loop: EdgeSmokeLoop) {
    private var shape: EdgeSmokeShape? = null
    private val bounds = RectF()
    private val outline = Path()

    private val shade = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = SHADE }
    private val highlight = Paint(Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.PLUS }
    private val opacity = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = OPACITY
        blendMode = BlendMode.DST_IN
    }
    private val sweepMask = Paint().apply { blendMode = BlendMode.DST_IN }
    private val whole = Paint()
    private var highlightColor: Int? = null
    private var wholeStrength = -1f

    /** [color] must be opaque; [strength] runs from 0 (no smoke) to 1. */
    fun draw(
        canvas: Canvas,
        shape: EdgeSmokeShape,
        color: Int,
        frame: Int,
        strength: Float,
        sweep: EdgeSmokeSweep = EdgeSmokeSweep.ALL_ROUND,
    ) {
        if (strength <= 0.01f) return
        val picture = loop.frame(frame) ?: return
        fit(shape)
        tint(color, strength.coerceAtMost(1f))
        val half = picture.height / 2f
        opacity.shader = stretched(picture, 0f, half - 0.5f)
        val light = stretched(picture, half + 0.5f, picture.height.toFloat())
        shade.shader = light
        highlight.shader = light

        canvas.save()
        canvas.clipPath(outline)
        canvas.saveLayer(bounds, whole)
        canvas.drawRect(bounds, shade) // min(L, 1)
        canvas.drawColor(color, BlendMode.MODULATE) // * c
        canvas.drawRect(bounds, highlight) // + (1 - c) * clamp(L - 1, 0, 1) * 0.9
        canvas.drawRect(bounds, opacity) // * A
        if (sweep.trail > 0f) {
            sweepMask.shader = sweepShader(sweep)
            canvas.drawRect(bounds, sweepMask)
        }
        canvas.restore() // rgb * 0.94 and alpha * 0.86, both by the strength
        canvas.restore()
    }

    /** Frees the loop's bitmaps, and the shaders that still point at them. */
    fun free() {
        shade.shader = null
        highlight.shader = null
        opacity.shader = null
        sweepMask.shader = null
        loop.free()
    }

    private fun fit(next: EdgeSmokeShape) {
        if (next == shape) return
        shape = next
        bounds.set(0f, 0f, next.width, next.height)
        val corners = floatArrayOf(next.topLeft, next.topRight, next.bottomRight, next.bottomLeft)
        outline.rewind()
        outline.addRoundRect(bounds, FloatArray(8) { corners[it / 2] }, Path.Direction.CW)
    }

    private fun tint(color: Int, strength: Float) {
        if (color != highlightColor) {
            highlightColor = color
            highlight.colorFilter = highlightFilter(color)
        }
        if (strength != wholeStrength) {
            wholeStrength = strength
            // This filter sees the colour before it is multiplied by alpha and stops it at white,
            // which is exactly the "rgb never above alpha" rule.
            val gain = SMOKE_GAIN / SMOKE_ALPHA
            whole.colorFilter = ColorMatrixColorFilter(
                ColorMatrix().apply { setScale(gain, gain, gain, SMOKE_ALPHA * strength) },
            )
        }
    }

    /**
     * The rows [top] to [bottom] of [picture] over the whole screen. The two halves touch, so each is
     * read from half a row inside that line; closer, and smoothing would mix one into the other.
     */
    private fun stretched(picture: Bitmap, top: Float, bottom: Float): Shader =
        BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(
                Matrix().apply {
                    setRectToRect(RectF(0f, top, picture.width.toFloat(), bottom), bounds, Matrix.ScaleToFit.FILL)
                },
            )
        }

    /** The sweep's light as opacity round the middle of the screen. */
    private fun sweepShader(sweep: EdgeSmokeSweep): Shader {
        val hold = sweep.trail * EdgeSmokeSweep.SWEEP_HOLD
        val behind = buildSet {
            add(0f)
            add(1f)
            for (i in 0..SWEEP_STEPS) {
                add(EdgeSmokeSweep.SWEEP_FRONT * i / SWEEP_STEPS)
                add((hold + (sweep.trail - hold) * i / SWEEP_STEPS).coerceAtMost(1f))
            }
        }.sortedDescending()
        // The gradient runs clockwise from the light, so it meets what is furthest behind it first.
        val positions = FloatArray(behind.size) { 1f - behind[it] }
        val colors = IntArray(behind.size) { Color.argb((sweep.light(behind[it]) * 255f + 0.5f).toInt(), 0, 0, 0) }
        val x = bounds.centerX()
        val y = bounds.centerY()
        return SweepGradient(x, y, colors, positions).apply {
            // Android starts its circle at 3 o'clock, the sweep counts from 12.
            setLocalMatrix(Matrix().apply { setRotate(sweep.head * 360f - 90f, x, y) })
        }
    }

    private companion object {
        const val SMOKE_GAIN = 0.94f
        const val SMOKE_ALPHA = 0.86f
        const val LIGHT_BASE = 0.4f
        const val LIGHT_GAIN = 1.1f
        const val HIGHLIGHT = 0.9f
        const val SWEEP_STEPS = 8

        /** L as a grey. The filter stops at white by itself, which is the min(L, 1). */
        val SHADE = greyFilter(LIGHT_GAIN, LIGHT_BASE)

        /** A as opacity; the colour does not matter to [BlendMode.DST_IN]. */
        val OPACITY = ColorMatrixColorFilter(
            floatArrayOf(
                0f, 0f, 0f, 0f, 0f,
                0f, 0f, 0f, 0f, 0f,
                0f, 0f, 0f, 0f, 0f,
                1f, 0f, 0f, 0f, 0f,
            ),
        )

        fun highlightFilter(color: Int): ColorMatrixColorFilter {
            fun row(channel: Int): FloatArray {
                val share = (1f - channel / 255f) * HIGHLIGHT
                // Below L = 1 this is negative, and the filter stops at black by itself.
                return floatArrayOf(LIGHT_GAIN * share, 0f, 0f, 0f, (LIGHT_BASE - 1f) * share * 255f)
            }
            return ColorMatrixColorFilter(
                row(Color.red(color)) + row(Color.green(color)) + row(Color.blue(color)) + OPAQUE,
            )
        }

        fun greyFilter(gain: Float, base: Float): ColorMatrixColorFilter {
            val row = floatArrayOf(gain, 0f, 0f, 0f, base * 255f)
            return ColorMatrixColorFilter(row + row + row + OPAQUE)
        }

        private val OPAQUE get() = floatArrayOf(0f, 0f, 0f, 0f, 255f)
    }
}

private fun smoothstep(from: Float, to: Float, value: Float): Float {
    val t = ((value - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
