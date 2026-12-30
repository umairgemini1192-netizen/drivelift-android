package com.drivelift.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** The numbers behind the shared state shape: outlines, the way between them, and when it rests. */
class StateShapeTest {

    @Test
    fun theOutlineSaysWhoseTurnItIs() {
        assertEquals(ShapeOutline.Diamond, ShapeState.WORKING.outline())
        listOf(ShapeState.YOUR_TURN, ShapeState.ON_HOLD, ShapeState.FAILED).forEach {
            assertTrue(it.asks)
            assertEquals(ShapeOutline.Square, it.outline())
        }
        // Waiting goes on by itself, so it must not look like a question.
        listOf(ShapeState.CALM, ShapeState.WAITING, ShapeState.DONE).forEach {
            assertFalse(it.asks)
            assertEquals(ShapeOutline.Circle, it.outline())
        }
    }

    @Test
    fun everyChangeStartsAndEndsOnTheFinishedShapes() {
        for (a in ShapeState.entries) for (b in ShapeState.entries) {
            val from = a.outline()
            val to = b.outline()
            val start = flowOutline(from, to, 0f)
            val end = flowOutline(from, to, 1f)
            assertEquals(from.half, start.half, 1e-4f)
            assertEquals(from.corner, start.corner, 1e-4f)
            assertEquals(to.half, end.half, 1e-4f)
            assertEquals(to.corner, end.corner, 1e-4f)
            if (!from.isRound) assertEquals(from.angle, start.angle, 1e-4f)
            if (!to.isRound) assertEquals(to.angle, end.angle, 1e-4f)
            for (i in 0..20) flowOutline(from, to, i / 20f * 1.03f).let { assertTrue(it.corner in 0f..it.half) }
        }
    }

    @Test
    fun aCircleNeverTurns() {
        assertEquals(45f, flowOutline(ShapeOutline.Circle, ShapeOutline.Diamond, 0.3f).angle, 1e-4f)
        assertEquals(45f, flowOutline(ShapeOutline.Diamond, ShapeOutline.Circle, 0.3f).angle, 1e-4f)
    }

    @Test
    fun theSpringArrivesWithASmallPassAndRests() {
        assertEquals(0f, shapeSpring(0f), 1e-6f)
        assertTrue(shapeSpring(Tokens.StateShape.CHANGE_S) > 0.98f)
        val peak = (0..100).maxOf { shapeSpring(it / 100f) }
        assertTrue("peak $peak", peak in 1f..1.03f)
        assertEquals(1f, shapeSpring(1f), 0f)
    }

    @Test
    fun aSquareAsksTwiceThenStandsStill() {
        assertEquals(0f, shapeBeat(0.5f), 1e-4f)
        assertTrue(shapeBeat(0.97f) > 0.9f)
        assertTrue(shapeBeat(1.97f) > 0.9f)
        assertEquals(0f, shapeBeat(Tokens.StateShape.SETTLED_S), 1e-4f)
    }

    @Test
    fun onlyWorkAsksForFramesWithoutEnd() {
        val rested = Tokens.StateShape.SETTLED_S
        ShapeState.entries.forEach { state ->
            assertEquals(state == ShapeState.WORKING, shapeNeedsFrames(state, rested, MotionLevel.FULL))
            assertTrue(shapeNeedsFrames(state, 0.1f, MotionLevel.FULL))
            assertFalse(shapeNeedsFrames(state, rested, MotionLevel.CALM))
            assertFalse(shapeNeedsFrames(state, 0f, MotionLevel.STILL))
        }
    }

    @Test
    fun theOutlineIsWalkedInEvenStepsWithNoGap() {
        for (o in listOf(ShapeOutline.Circle, ShapeOutline.Diamond, ShapeOutline.Square)) {
            val half = o.half * 100f
            val corner = minOf(half - 0.01f, o.corner * 100f)
            val round = 4f * (2f * (half - corner) + QUARTER * corner)
            var px = 0f
            var py = 0f
            for (i in 0..400) {
                onOutline(half, corner, i / 400f) { x, y, nx, ny ->
                    assertEquals(1f, hypot(nx, ny), 1e-3f)
                    assertTrue(abs(x) <= half + 0.01f && abs(y) <= half + 0.01f)
                    if (i > 0) assertEquals(round / 400f, hypot(x - px, y - py), 0.02f)
                    px = x
                    py = y
                }
            }
        }
    }
}
