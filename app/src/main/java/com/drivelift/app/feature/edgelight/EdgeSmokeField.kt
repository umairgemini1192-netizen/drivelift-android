package com.drivelift.app.feature.edgelight

import com.drivelift.app.ui.Tokens
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The arithmetic of the edge light's smoke, with no Android classes in it. How it is drawn, and why
 * there is one recipe for the graphics chip and the grid, is in EdgeSmoke.kt.
 */

/**
 * Every number of the cloud recipe. The shader text is built from these, so the two cannot differ.
 * Fitted to the owner's reference video (24 December 2026). A depth of 1 is where the last haze ends.
 */
internal object EdgeSmokeRecipe {
    /** The noise picture spans this many screen widths. */
    const val TILE_SPAN = 4f

    /** The smoke is this much shallower along the top and the bottom than at the sides. */
    const val TOP_DEPTH = 2.54f
    const val BOTTOM_DEPTH = 1.32f

    /** Size of each layer of noise, and how hard the slow layer bends the others (in texels). */
    const val SLOW_SCALE = 0.55f
    const val MASS_SCALE = 0.92f
    const val FOLD_SCALE = 2.3f
    const val BEND = 44f

    /** The second copy of a layer starts half a noise picture away. Together they lose contrast; this returns it. */
    const val COPY_OFFSET = 128f
    const val COPY_CONTRAST = 0.7071f

    /** Where the smoke counts as thin and as thick, and how much of that is up to the slow layer. */
    const val MASS_THIN = -0.06f
    const val MASS_THICK = 0.46f
    const val MASS_SLOW_SHARE = 0.11f

    /** How far the smoke gets: thin spots stretch the depth by the first number, thick ones by the second. */
    const val THIN_STRETCH = 5.2f
    const val THICK_STRETCH = 1.54f

    /** Billows push the smoke in or hold it back, fully from [BILLOW_FROM] of the depth on. */
    const val BILLOW = 0.55f
    const val BILLOW_FROM = 0.74f
    const val BILLOW_MASS_SHARE = 0.3f

    /**
     * Fade with depth. The end of the fade follows the billows too, or every thick cloud would stop
     * along one straight line. From [HAZE_START] on, only a faint haze is left.
     */
    const val FALLOFF = 1.85f
    const val TAIL_START = 0.24f
    const val TAIL_BILLOW = 1.6f
    const val HAZE_START = 0.54f

    /** Density in thin and thick spots, and the light and dark folds. */
    const val THIN_DENSITY = 0.95f
    const val THICK_DENSITY = 1.40f
    const val FOLD_BASE = 0.30f
    const val FOLD_GAIN = 1.12f

    /** The densest smoke still lets the screen through. */
    const val MAX_ALPHA = 0.88f
    const val DENSITY = 0.91f

    /** The soft glow that hugs the rim all the way round, also where the smoke is thin. */
    const val RIM_GLOW = 0.50f
    const val RIM_FALLOFF = 21.4f

    /** A message sweep: how soft its front is, in turns, and how much of its trail stays at full strength. */
    const val SWEEP_FRONT = 0.03f
    const val SWEEP_HOLD = 0.3f

    /** While the smoke is still weak it hugs the edge; it rolls in as it gets stronger. */
    const val ROLL_IN = 1.4f

    /** Drift of each layer in texels a second (one texel is about 1.5 percent of the width). */
    const val MASS_DRIFT_X = 2.2f
    const val MASS_DRIFT_Y = -3.0f
    const val FOLD_DRIFT_X = -6.6f
    const val FOLD_DRIFT_Y = 8.8f
    const val SLOW_DRIFT_X = 1.0f
    const val SLOW_DRIFT_Y = 1.3f

    /**
     * Where in the drift the light starts: of twenty minutes, one of the stretches closest to the
     * reference. The still picture is the best moment of the first ten seconds after it.
     */
    const val START_SECONDS = 412f
    const val STILL_AFTER_SECONDS = 5f
}

/**
 * The three layers' drift at [seconds], as x and y offsets in texels: mass, folds, slow. Wrapped to
 * the noise picture, which repeats seamlessly, so an upload that runs for hours never loses precision.
 */
internal fun edgeSmokeDrift(seconds: Float, out: FloatArray = FloatArray(6)): FloatArray {
    fun wrap(speed: Float): Float {
        val size = EdgeSmokeTile.SIZE.toDouble()
        val at = (speed.toDouble() * seconds) % size
        return (if (at < 0) at + size else at).toFloat()
    }
    out[0] = wrap(EdgeSmokeRecipe.MASS_DRIFT_X)
    out[1] = wrap(EdgeSmokeRecipe.MASS_DRIFT_Y)
    out[2] = wrap(EdgeSmokeRecipe.FOLD_DRIFT_X)
    out[3] = wrap(EdgeSmokeRecipe.FOLD_DRIFT_Y)
    out[4] = wrap(EdgeSmokeRecipe.SLOW_DRIFT_X)
    out[5] = wrap(EdgeSmokeRecipe.SLOW_DRIFT_Y)
    return out
}

/** Where in its drift the smoke is, in seconds. A still picture always shows the same moment. */
internal fun edgeSmokeSeconds(state: EdgeLightState): Float =
    EdgeSmokeRecipe.START_SECONDS + if (state.stillMode) EdgeSmokeRecipe.STILL_AFTER_SECONDS else state.elapsedMs / 1000f

/**
 * Seamless cloud noise, made once from fixed numbers (no random seed), so every phone and every test
 * shows the same clouds. Red and green are two separate cloud layers, blue is a broad, slow one.
 */
internal object EdgeSmokeTile {
    /** Texels a side. A power of two, so wrapping is a bit mask. */
    const val SIZE = 256

    val argb: IntArray by lazy {
        // Three octaves, not more: a finer one combs the clouds into fur once the layers bend them.
        val red = layer(cells = 4, octaves = 3, seed = 11, gain = 0.5f)
        val green = layer(cells = 4, octaves = 3, seed = 71, gain = 0.5f)
        val blue = layer(cells = 2, octaves = 2, seed = 131, gain = 0.5f)
        IntArray(SIZE * SIZE) { i -> (0xFF shl 24) or (red[i] shl 16) or (green[i] shl 8) or blue[i] }
    }

    /** Gradient noise summed over [octaves], each twice as fine, stretched to the full 0..255 range. */
    private fun layer(cells: Int, octaves: Int, seed: Int, gain: Float): IntArray {
        val sum = FloatArray(SIZE * SIZE)
        var amplitude = 1f
        for (octave in 0 until octaves) {
            addOctave(sum, cells shl octave, seed + octave * 17, amplitude)
            amplitude *= gain
        }
        var low = Float.MAX_VALUE
        var high = -Float.MAX_VALUE
        for (v in sum) {
            if (v < low) low = v
            if (v > high) high = v
        }
        val scale = 255f / (high - low)
        return IntArray(sum.size) { ((sum[it] - low) * scale).roundToInt().coerceIn(0, 255) }
    }

    private fun addOctave(sum: FloatArray, cells: Int, seed: Int, amplitude: Float) {
        val step = SIZE / cells
        val gx = FloatArray(cells * cells)
        val gy = FloatArray(cells * cells)
        for (y in 0 until cells) {
            for (x in 0 until cells) {
                val angle = (hash(x, y, seed) and 1023) / 1024f * 2f * PI.toFloat()
                gx[y * cells + x] = cos(angle)
                gy[y * cells + x] = sin(angle)
            }
        }
        for (y in 0 until SIZE) {
            val y0 = y / step
            val y1 = (y0 + 1) % cells
            val fy = (y % step + 0.5f) / step
            val sy = ease(fy)
            for (x in 0 until SIZE) {
                val x0 = x / step
                val x1 = (x0 + 1) % cells
                val fx = (x % step + 0.5f) / step
                val sx = ease(fx)
                val a = y0 * cells + x0
                val b = y0 * cells + x1
                val c = y1 * cells + x0
                val d = y1 * cells + x1
                val top = lerp(gx[a] * fx + gy[a] * fy, gx[b] * (fx - 1f) + gy[b] * fy, sx)
                val bottom = lerp(gx[c] * fx + gy[c] * (fy - 1f), gx[d] * (fx - 1f) + gy[d] * (fy - 1f), sx)
                sum[y * SIZE + x] += lerp(top, bottom, sy) * amplitude
            }
        }
    }

    private fun ease(t: Float): Float = t * t * t * (t * (t * 6f - 15f) + 10f)

    /** Integer mix with the usual 32-bit overflow. */
    private fun hash(x: Int, y: Int, seed: Int): Int {
        var h = x * 374761393 + y * 668265263 + seed * -2048144777
        h = (h xor (h ushr 13)) * 1274126177
        return h xor (h ushr 16)
    }
}

/**
 * The part of a message sweep that is lit: [head] is where the light is now and [trail] how much
 * smoke it leaves behind it, both in turns round the screen, clockwise from 12 o'clock.
 * [ALL_ROUND] lights every edge.
 */
internal data class EdgeSmokeSweep(val head: Float, val trail: Float) {
    companion object {
        val ALL_ROUND = EdgeSmokeSweep(0f, 0f)

        /** Where a point lies round the middle of the screen: 0 at the top, 0.25 at the right. */
        fun turnOf(dx: Float, dy: Float): Float {
            val turn = atan2(dx, -dy) / (2f * PI.toFloat())
            return if (turn < 0f) turn + 1f else turn
        }
    }
}

/**
 * The cloud recipe on a coarse grid: how opaque the smoke is in each cell, 0 to 1, whatever the
 * colour. Plain arithmetic with no Android classes, so the tests measure exactly what is drawn.
 */
internal class EdgeSmokeField(
    private val shape: EdgeSmokeShape,
    private val cellPx: Float,
) {
    val columns: Int = ceil(shape.width / cellPx).toInt().coerceAtLeast(1)
    val rows: Int = ceil(shape.height / cellPx).toInt().coerceAtLeast(1)

    /** Opacity by cell, row by row. */
    val alpha = FloatArray(columns * rows)

    /** The cells smoke can ever reach, with their middle, depth and rim glow, worked out once. */
    private val cells: IntArray
    private val xs: FloatArray
    private val ys: FloatArray
    private val depths: FloatArray
    private val glows: FloatArray
    private val drift = FloatArray(6)
    private val noise = EdgeSmokeNoise()

    init {
        val found = IntArray(columns * rows)
        val foundDepth = FloatArray(columns * rows)
        val foundGlow = FloatArray(columns * rows)
        var count = 0
        // A cell just outside a rounded corner is kept as if on the edge, so stretching the grid
        // does not blend the corner's smoke with nothing.
        val margin = -1.5f * cellPx / shape.reach
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val near = shape.nearAt(middle(column), middle(row))
                if (near > margin && near < 1f) {
                    found[count] = row * columns + column
                    foundDepth[count] = shape.depthAt(middle(column), middle(row))
                    foundGlow[count] = EdgeSmokeRecipe.RIM_GLOW * exp(-EdgeSmokeRecipe.RIM_FALLOFF * max(near, 0f))
                    count++
                }
            }
        }
        cells = found.copyOf(count)
        depths = foundDepth.copyOf(count)
        glows = foundGlow.copyOf(count)
        xs = FloatArray(count) { middle(cells[it] % columns) }
        ys = FloatArray(count) { middle(cells[it] / columns) }
    }

    private fun middle(cell: Int): Float = (cell + 0.5f) * cellPx

    fun update(seconds: Float, strength: Float, sweep: EdgeSmokeSweep = EdgeSmokeSweep.ALL_ROUND) {
        edgeSmokeDrift(seconds, drift)
        val rollIn = 1f + EdgeSmokeRecipe.ROLL_IN * (1f - strength)
        for (i in cells.indices) {
            val d = depths[i] * rollIn
            val smoke = if (d < 1f) cloud(xs[i] * shape.texels, ys[i] * shape.texels, d) else 0f
            var a = (smoke + glows[i] * (1f - smoke)) * strength
            if (sweep.trail > 0f) a *= sweepLight(xs[i] - shape.width / 2f, ys[i] - shape.height / 2f, sweep)
            alpha[cells[i]] = a
        }
    }

    /** The smoke alone, without the rim's glow. Same steps, in the same order, as [EDGE_SMOKE_AGSL]. */
    private fun cloud(qx: Float, qy: Float, d: Float): Float {
        noise.aim(qx * EdgeSmokeRecipe.SLOW_SCALE + drift[4], qy * EdgeSmokeRecipe.SLOW_SCALE + drift[5])
        val bendX = (noise.read(EdgeSmokeNoise.RED) - 0.5f) * EdgeSmokeRecipe.BEND
        val bendY = (noise.read(EdgeSmokeNoise.GREEN) - 0.5f) * EdgeSmokeRecipe.BEND
        val broad = noise.read(EdgeSmokeNoise.BLUE)
        val puff = changing(
            qx * EdgeSmokeRecipe.MASS_SCALE + bendX,
            qy * EdgeSmokeRecipe.MASS_SCALE + bendY,
            drift[0],
            drift[1],
            EdgeSmokeNoise.RED,
        )
        val fold = changing(
            qy * EdgeSmokeRecipe.FOLD_SCALE - bendX,
            qx * EdgeSmokeRecipe.FOLD_SCALE - bendY,
            drift[2],
            drift[3],
            EdgeSmokeNoise.GREEN,
        )
        val mass = smoothstep(EdgeSmokeRecipe.MASS_THIN, EdgeSmokeRecipe.MASS_THICK, lerp(puff, broad, EdgeSmokeRecipe.MASS_SLOW_SHARE))
        val billow = 0.5f - lerp(fold, puff, EdgeSmokeRecipe.BILLOW_MASS_SHARE)
        val x = max(
            d * lerp(EdgeSmokeRecipe.THIN_STRETCH, EdgeSmokeRecipe.THICK_STRETCH, mass) +
                billow * EdgeSmokeRecipe.BILLOW * smoothstep(0f, EdgeSmokeRecipe.BILLOW_FROM, d),
            0f,
        )
        val fade = exp(-EdgeSmokeRecipe.FALLOFF * x) *
            (1f - smoothstep(EdgeSmokeRecipe.TAIL_START, 1f, d + billow * EdgeSmokeRecipe.TAIL_BILLOW)) *
            (1f - smoothstep(EdgeSmokeRecipe.HAZE_START, 1f, d))
        val density = fade * lerp(EdgeSmokeRecipe.THIN_DENSITY, EdgeSmokeRecipe.THICK_DENSITY, mass) *
            (EdgeSmokeRecipe.FOLD_BASE + EdgeSmokeRecipe.FOLD_GAIN * fold)
        return EdgeSmokeRecipe.MAX_ALPHA * (1f - exp(-EdgeSmokeRecipe.DENSITY * density))
    }

    /** A layer and its copy, sliding in opposite directions, with the contrast of a single one. */
    private fun changing(u: Float, v: Float, driftU: Float, driftV: Float, layer: Int): Float {
        noise.aim(u + driftU, v + driftV)
        val one = noise.read(layer)
        noise.aim(u - driftU + EdgeSmokeRecipe.COPY_OFFSET, v - driftV + EdgeSmokeRecipe.COPY_OFFSET)
        return (one + noise.read(layer) - 1f) * EdgeSmokeRecipe.COPY_CONTRAST + 0.5f
    }

    private fun sweepLight(dx: Float, dy: Float, sweep: EdgeSmokeSweep): Float {
        val raw = sweep.head - EdgeSmokeSweep.turnOf(dx, dy) + 1f
        val behind = raw - floor(raw)
        return smoothstep(0f, EdgeSmokeRecipe.SWEEP_FRONT, behind) *
            (1f - smoothstep(sweep.trail * EdgeSmokeRecipe.SWEEP_HOLD, sweep.trail, behind))
    }
}

/**
 * Reads the noise picture between its texels, the way the graphics chip does. [aim] works out where
 * once, then any of the three layers can be read there: this runs for every cell of every grid.
 */
private class EdgeSmokeNoise {
    private val argb = EdgeSmokeTile.argb
    private var topLeft = 0
    private var topRight = 0
    private var bottomLeft = 0
    private var bottomRight = 0
    private var across = 0f
    private var down = 0f

    fun aim(u: Float, v: Float) {
        // Half a texel back to the texels' middles, and two whole pictures on, so never below zero.
        val x = u + (2 * EdgeSmokeTile.SIZE - 0.5f)
        val y = v + (2 * EdgeSmokeTile.SIZE - 0.5f)
        val left = x.toInt()
        val top = y.toInt()
        across = x - left
        down = y - top
        val rowAbove = (top and MASK) * EdgeSmokeTile.SIZE
        val rowBelow = ((top + 1) and MASK) * EdgeSmokeTile.SIZE
        topLeft = rowAbove + (left and MASK)
        topRight = rowAbove + ((left + 1) and MASK)
        bottomLeft = rowBelow + (left and MASK)
        bottomRight = rowBelow + ((left + 1) and MASK)
    }

    /** One layer at the spot [aim] found, 0 to 1. */
    fun read(layer: Int): Float {
        val above = lerp((argb[topLeft] ushr layer and 0xFF).toFloat(), (argb[topRight] ushr layer and 0xFF).toFloat(), across)
        val below = lerp((argb[bottomLeft] ushr layer and 0xFF).toFloat(), (argb[bottomRight] ushr layer and 0xFF).toFloat(), across)
        return lerp(above, below, down) / 255f
    }

    companion object {
        /** The layers, by where their eight bits sit in a texel. */
        const val RED = 16
        const val GREEN = 8
        const val BLUE = 0
        private const val MASK = EdgeSmokeTile.SIZE - 1
    }
}

/** The screen as the smoke sees it: its size, its rounded corners and how far the smoke may reach. */
internal data class EdgeSmokeShape(
    val width: Float,
    val height: Float,
    val topLeft: Float,
    val topRight: Float,
    val bottomRight: Float,
    val bottomLeft: Float,
) {
    /** The furthest the smoke gets from the nearest edge, in px. */
    val reach: Float = (min(width, height) * Tokens.EdgeLight.SMOKE_INWARD_FRACTION).coerceAtLeast(12f)

    /** Noise texels to a px. */
    val texels: Float = EdgeSmokeTile.SIZE / (EdgeSmokeRecipe.TILE_SPAN * max(min(width, height), 1f))

    /** How far in from the screen's rounded edge a point is: 0 on the edge, 1 where no smoke gets. */
    fun nearAt(x: Float, y: Float): Float {
        val cx = x - width / 2f
        val cy = y - height / 2f
        val corner = if (cx < 0f) (if (cy < 0f) topLeft else bottomLeft) else (if (cy < 0f) topRight else bottomRight)
        val ax = abs(cx) - width / 2f + corner
        val ay = abs(cy) - height / 2f + corner
        val ox = max(ax, 0f)
        val oy = max(ay, 0f)
        return (corner - sqrt(ox * ox + oy * oy) - min(max(ax, ay), 0f)) / reach
    }

    /**
     * How deep that point is for the smoke: 1 where the last of it ends. In a corner both edges count,
     * blended smoothly, so the smoke fills the corner in and shows no crease where they meet.
     */
    fun depthAt(x: Float, y: Float): Float {
        val shallower = if (y < height / 2f) EdgeSmokeRecipe.TOP_DEPTH else EdgeSmokeRecipe.BOTTOM_DEPTH
        val side = max((width / 2f - abs(x - width / 2f)) / reach, 0.0001f)
        val end = max((height / 2f - abs(y - height / 2f)) / reach * shallower, 0.0001f)
        val side2 = side * side
        val end2 = end * end
        return side * end / sqrt(sqrt(side2 * side2 + end2 * end2))
    }
}

private fun lerp(from: Float, to: Float, t: Float): Float = from + (to - from) * t

private fun smoothstep(from: Float, to: Float, value: Float): Float {
    val t = ((value - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
