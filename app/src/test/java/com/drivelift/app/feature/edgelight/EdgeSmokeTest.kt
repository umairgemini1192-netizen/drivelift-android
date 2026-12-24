package com.drivelift.app.feature.edgelight

import com.drivelift.app.ui.Tokens
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The edge light's smoke, measured (owner request, 24 December 2026: thick uneven clouds on all four
 * edges that stay and drift, with a clear middle). [EdgeSmokeField] is the arithmetic that is drawn,
 * so these need no phone. A smooth glow, like the one this smoke replaced, scores 0 on both texture
 * figures below.
 */
class EdgeSmokeTest {
    /** A Pixel 8 Pro at full resolution, 3 px to a dp. */
    private val screen = EdgeSmokeShape(
        width = 1344f,
        height = 2992f,
        topLeft = 120f,
        topRight = 120f,
        bottomRight = 120f,
        bottomLeft = 120f,
    )
    private val cellPx = Tokens.EdgeLight.SmokeCell.value * 3f
    private val field = EdgeSmokeField(screen, cellPx)

    private enum class Edge(val depthPx: Float) { LEFT(67f), RIGHT(67f), TOP(47f), BOTTOM(47f) }

    /** Opacity along one edge, a little way in, leaving out the corners. */
    private fun along(edge: Edge): FloatArray {
        val k = (edge.depthPx / cellPx).toInt()
        val whole = when (edge) {
            Edge.LEFT -> FloatArray(field.rows) { at(k, it) }
            Edge.RIGHT -> FloatArray(field.rows) { at(field.columns - 1 - k, it) }
            Edge.TOP -> FloatArray(field.columns) { at(it, k) }
            Edge.BOTTOM -> FloatArray(field.columns) { at(it, field.rows - 1 - k) }
        }
        return whole.copyOfRange((whole.size * 0.12f).toInt(), (whole.size * 0.88f).toInt())
    }

    private fun at(column: Int, row: Int): Float = field.alpha[row * field.columns + column]

    /** How much thicker the thick parts are than the thin ones, against the average. */
    private fun FloatArray.unevenness(): Float {
        val mean = average().toFloat()
        return sqrt(map { (it - mean) * (it - mean) }.average()).toFloat() / mean
    }

    /** The folds inside the clouds: how far each spot is from the 100 px on either side of it. */
    private fun FloatArray.folds(): Float {
        val reach = (100f / cellPx).toInt()
        val rest = indices.map { i ->
            this[i] - slice(max(0, i - reach)..min(lastIndex, i + reach)).average().toFloat()
        }
        return sqrt(rest.map { it * it }.average()).toFloat() / average().toFloat()
    }

    private fun light(elapsedMs: Long, still: Boolean = false) =
        EdgeLightState(active = true, phase = EdgeLightPhase.SMOKY_DRIFT, elapsedMs = elapsedMs, stillMode = still)

    @Test
    fun everyEdgeHasThickTexturedSmokeForAsLongAsTheLightIsOn() {
        // Every five seconds for ten minutes, then an hour in and a day in.
        val moments = (0..120).map { it * 5_000L } + listOf(2_000L, 3_600_000L, 86_400_000L)
        for (elapsedMs in moments) {
            field.update(edgeSmokeSeconds(light(elapsedMs)), strength = 1f)
            for (edge in Edge.entries) {
                val smoke = along(edge)
                val where = "$edge at ${elapsedMs / 1000} s"
                assertTrue("$where is almost bare: ${smoke.average()}", smoke.average() > 0.10)
                assertTrue("$where is even, like a glow: ${smoke.unevenness()}", smoke.unevenness() > 0.05f)
                assertTrue("$where has no folds: ${smoke.folds()}", smoke.folds() > 0.02f)
            }
        }
    }

    @Test
    fun theMiddleOfTheScreenStaysClear() {
        val fifth = 0.20f * screen.width
        for (seconds in listOf(2f, 10f, EdgeSmokeRecipe.STILL_SECONDS, 60f, 3_600f)) {
            field.update(seconds, strength = 1f)
            for (row in 0 until field.rows) {
                for (column in 0 until field.columns) {
                    val x = (column + 0.5f) * cellPx
                    val y = (row + 0.5f) * cellPx
                    val fromEdge = min(min(x, screen.width - x), min(y, screen.height - y))
                    if (fromEdge > fifth) {
                        assertEquals("smoke $fromEdge px in at $seconds s", 0f, at(column, row), 0f)
                    }
                }
            }
            assertTrue("no smoke at all at $seconds s", field.alpha.max() > 0.5f)
            assertTrue("solid colour at $seconds s", field.alpha.max() < 0.95f)
        }
    }

    @Test
    fun theSmokeDriftsSlowlyAndNeverJumps() {
        for (elapsedMs in listOf(2_000L, 10_000L, 170_600L, 284_400L, 3_600_000L)) {
            field.update(edgeSmokeSeconds(light(elapsedMs)), strength = 1f)
            val before = field.alpha.copyOf()

            field.update(edgeSmokeSeconds(light(elapsedMs + 33L)), strength = 1f)
            val oneFrame = before.indices.maxOf { abs(before[it] - field.alpha[it]) }
            assertTrue("the smoke jumped by $oneFrame in one frame at $elapsedMs ms", oneFrame < 0.03f)

            field.update(edgeSmokeSeconds(light(elapsedMs + 5_000L)), strength = 1f)
            val lit = before.indices.filter { before[it] > 0.02f || field.alpha[it] > 0.02f }
            val fiveSeconds = lit.map { abs(before[it] - field.alpha[it]) }.average()
            assertTrue("the smoke stands still at $elapsedMs ms: $fiveSeconds", fiveSeconds > 0.03)
        }
    }

    @Test
    fun theStillPictureIsTheSameSmokeAndNeverChanges() {
        field.update(edgeSmokeSeconds(light(0L, still = true)), strength = 1f)
        val first = field.alpha.copyOf()
        for (edge in Edge.entries) {
            val smoke = along(edge)
            assertTrue("$edge is almost bare: ${smoke.average()}", smoke.average() > 0.15)
            assertTrue("$edge is a flat glow: ${smoke.unevenness()}", smoke.unevenness() > 0.10f)
            assertTrue("$edge has no folds: ${smoke.folds()}", smoke.folds() > 0.05f)
        }
        for (elapsedMs in listOf(33L, 5_000L, 3_600_000L)) {
            field.update(edgeSmokeSeconds(light(elapsedMs, still = true)), strength = 1f)
            assertTrue("the still picture changed after $elapsedMs ms", first.contentEquals(field.alpha))
        }
        // It is one moment of the drifting smoke, not a picture of its own.
        field.update(edgeSmokeSeconds(light((EdgeSmokeRecipe.STILL_SECONDS * 1000f).toLong())), strength = 1f)
        assertTrue(first.contentEquals(field.alpha))
    }

    @Test
    fun aMessageLightsOnlyTheSidesItIsPassing() {
        // The light is halfway down the right side with a short trail behind it.
        field.update(10f, strength = 1f, sweep = EdgeSmokeSweep(head = 0.25f, trail = 0.15f))
        val left = along(Edge.LEFT).max()
        val bottom = along(Edge.BOTTOM).max()
        assertTrue("no smoke behind the light", along(Edge.RIGHT).max() > 0.3f)
        assertEquals("smoke on the far side", 0f, left, 0f)
        assertEquals("smoke ahead of the light", 0f, bottom, 0f)
    }

    @Test
    fun smokeRollsInFromTheEdgeAsTheRingLands() {
        val atLanding = light(0L).copy(phaseElapsedMs = 0L)
        val risen = light(0L).copy(phaseElapsedMs = 1_000L)
        assertTrue(edgeSmokeStrength(atLanding) in 0.05f..0.95f)
        assertEquals(1f, edgeSmokeStrength(risen), 0f)

        field.update(2f, edgeSmokeStrength(risen))
        val full = field.alpha.sum()
        field.update(2f, edgeSmokeStrength(atLanding))
        assertTrue("the smoke starts at full size", field.alpha.sum() < full * 0.6f)
    }
}
