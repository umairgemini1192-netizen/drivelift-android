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

    /** Where each edge is measured, in px from it: close by for how much smoke, further in for its shape. */
    private enum class Edge(val closePx: Float, val furtherPx: Float) {
        LEFT(67f, 120f),
        RIGHT(67f, 120f),
        TOP(27f, 60f),
        BOTTOM(47f, 100f),
    }

    private fun close(edge: Edge) = along(edge, edge.closePx)
    private fun further(edge: Edge) = along(edge, edge.furtherPx)

    /** Opacity along one edge, [px] in from it, leaving out the corners. */
    private fun along(edge: Edge, px: Float): FloatArray {
        val k = (px / cellPx).toInt()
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
                val where = "$edge at ${elapsedMs / 1000} s"
                val shape = further(edge)
                assertTrue("$where is almost bare: ${close(edge).average()}", close(edge).average() > MIN_COVER)
                assertTrue("$where is even, like a glow: ${shape.unevenness()}", shape.unevenness() > MIN_UNEVEN)
                assertTrue("$where has no folds: ${shape.folds()}", shape.folds() > MIN_FOLDS)
            }
        }
    }

    @Test
    fun theMiddleOfTheScreenStaysClear() {
        for (elapsedMs in (0..60).map { it * 10_000L } + listOf(2_000L, 3_600_000L)) {
            field.update(edgeSmokeSeconds(light(elapsedMs)), strength = 1f)
            for (row in 0 until field.rows) {
                for (column in 0 until field.columns) {
                    val x = (column + 0.5f) * cellPx
                    val y = (row + 0.5f) * cellPx
                    val fromEdge = min(min(x, screen.width - x), min(y, screen.height - y)) / screen.width
                    val smoke = at(column, row)
                    // The clouds end about a fifth of the width in; only a faint haze goes on, to a quarter.
                    if (fromEdge > 0.20f) assertTrue("$smoke at $fromEdge of the width, $elapsedMs ms", smoke < 0.15f)
                    if (fromEdge > 0.25f) assertEquals("haze at $fromEdge of the width, $elapsedMs ms", 0f, smoke, 0f)
                }
            }
            assertTrue("no thick smoke at $elapsedMs ms", field.alpha.max() > 0.5f)
            assertTrue("solid colour at $elapsedMs ms", field.alpha.max() < 0.95f)
        }
    }

    @Test
    fun theSmokeDriftsSlowlyAndNeverJumps() {
        // Each layer runs round the noise picture and starts again. No one may see that happen, so
        // these include every frame of ten minutes in which one of them does.
        val wraps = (0L..600_000L step 33L).filter { elapsedMs ->
            val here = edgeSmokeDrift(edgeSmokeSeconds(light(elapsedMs)))
            val next = edgeSmokeDrift(edgeSmokeSeconds(light(elapsedMs + 33L)))
            here.indices.any { abs(next[it] - here[it]) > 1f }
        }
        assertTrue("no layer went round in ten minutes", wraps.isNotEmpty())
        for (elapsedMs in wraps + listOf(2_000L, 10_000L, 3_600_000L)) {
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
            val shape = further(edge)
            assertTrue("$edge is almost bare: ${close(edge).average()}", close(edge).average() > 0.25)
            assertTrue("$edge is a flat glow: ${shape.unevenness()}", shape.unevenness() > 0.15f)
            assertTrue("$edge has no folds: ${shape.folds()}", shape.folds() > 0.04f)
        }
        for (elapsedMs in listOf(33L, 5_000L, 3_600_000L)) {
            field.update(edgeSmokeSeconds(light(elapsedMs, still = true)), strength = 1f)
            assertTrue("the still picture changed after $elapsedMs ms", first.contentEquals(field.alpha))
        }
        // It is one moment of the drifting smoke, not a picture of its own.
        field.update(edgeSmokeSeconds(light((EdgeSmokeRecipe.STILL_AFTER_SECONDS * 1000f).toLong())), strength = 1f)
        assertTrue(first.contentEquals(field.alpha))
    }

    @Test
    fun aMessageLightsOnlyTheSidesItIsPassing() {
        // The light is halfway down the right side with a short trail behind it.
        field.update(10f, strength = 1f, sweep = EdgeSmokeSweep(head = 0.25f, trail = 0.15f))
        val left = close(Edge.LEFT).max()
        val bottom = close(Edge.BOTTOM).max()
        assertTrue("no smoke behind the light", close(Edge.RIGHT).max() > 0.3f)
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

    private companion object {
        /** What the thinnest edge of the thinnest moment must still have. */
        const val MIN_COVER = 0.12
        const val MIN_UNEVEN = 0.05f
        const val MIN_FOLDS = 0.02f
    }
}
