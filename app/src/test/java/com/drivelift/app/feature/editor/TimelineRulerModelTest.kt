package com.drivelift.app.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for the dynamic timeline ruler, Fit zoom, clip badges, and snapping math. */
class TimelineRulerModelTest {
    private val s = EditorTime.SECOND_US

    @Test
    fun zoomedOutShowsSecondsAndZoomedInShowsFramesWithoutOverlap() {
        val outTicks = TimelineRulerModel.ticks(0L, 20 * s, pxPerSecond = 24f, fontScale = 1f, fps = 30f)
        val outLabels = outTicks.mapNotNull { it.label }
        assertTrue("Expected second labels when zoomed out, got $outLabels", outLabels.any { it.contains(":") })
        assertTrue("Should not show frame labels when zoomed out", outLabels.none { it.endsWith("f") })

        val inTicks = TimelineRulerModel.ticks(0L, 3 * s, pxPerSecond = 260f, fontScale = 1f, fps = 30f)
        val inLabels = inTicks.mapNotNull { it.label }
        assertTrue("Expected frame labels when zoomed in, got $inLabels", inLabels.any { it.endsWith("f") })
        assertTrue("Should include 10f or 20f when zoomed in", inLabels.any { it == "10f" || it == "20f" })

        // Verify labels never overlap at 1.5x font scale.
        val largeTicks = TimelineRulerModel.ticks(0L, 30 * s, pxPerSecond = 48f, fontScale = 1.5f, fps = 30f, minLabelSpacingPx = 64f)
        val labeledTimes = largeTicks.filter { it.label != null }.map { it.timeUs }
        for (i in 0 until labeledTimes.size - 1) {
            val gapPx = (labeledTimes[i + 1] - labeledTimes[i]) / 1_000_000f * 48f
            assertTrue("Labels overlapped: gapPx=$gapPx", gapPx >= 64f * 1.5f - 1f)
        }
    }

    /** Owner report, 23 December 2026 PKT: the ruler read 20f, 15f, 9f, 4f. */
    @Test
    fun frameLabelsCountUpInsideEachSecondAtOddFrameRates() {
        for (fps in listOf(24.6f, 29.97f, 30f, 59.94f, 25f, 24f)) {
            for (px in listOf(150f, 260f, 400f, 600f)) {
                val ticks = TimelineRulerModel.ticks(0L, 4 * s, pxPerSecond = px, fps = fps)
                var lastFrame = -1
                for (t in ticks) {
                    val label = t.label ?: continue
                    if (label.contains(":")) {
                        lastFrame = 0
                    } else {
                        val f = label.removeSuffix("f").toInt()
                        assertTrue("fps=$fps px=$px went backwards at $label after ${lastFrame}f", f > lastFrame)
                        lastFrame = f
                    }
                }
                val times = ticks.map { it.timeUs }
                assertEquals("fps=$fps px=$px ticks out of order", times.sorted(), times)
            }
        }
    }

    @Test
    fun fitZoomAndClipBadgesFormatCorrectly() {
        val fit = TimelineRulerModel.fitPxPerSecond(durationUs = 30 * s, viewportWidthPx = 1000f)
        assertEquals(29.33f, fit, 0.1f)
        assertEquals("0.2s", TimelineRulerModel.formatClipBadgeLength(200_000L))
        assertEquals("4.5s", TimelineRulerModel.formatClipBadgeLength(4_500_000L))
        assertEquals("1:05", TimelineRulerModel.formatClipBadgeLength(65 * s))
        assertNull(TimelineRulerModel.formatClipBadgeSpeed(100))
        assertEquals("0.1x", TimelineRulerModel.formatClipBadgeSpeed(10))
        assertEquals("1.5x", TimelineRulerModel.formatClipBadgeSpeed(150))
        assertEquals("0.75x", TimelineRulerModel.formatClipBadgeSpeed(75))
    }

    @Test
    fun findSnapPointPicksClosestWithinThreshold() {
        val targets = listOf(0L, 5 * s, 10 * s, 12_500_000L)
        assertEquals(5 * s, TimelineRulerModel.findSnapPoint(5_120_000L, targets, 200_000L))
        assertNotNull(TimelineRulerModel.findSnapPoint(9_850_000L, targets, 200_000L))
        assertNull(TimelineRulerModel.findSnapPoint(7 * s, targets, 200_000L))
    }

    @Test
    fun scrubDragFromZeroOnFortyOneSecondVideoMovesSmoothlyAndStays() {
        val durationUs = 41 * s
        val targets = listOf(0L, durationUs)
        for (pxPerSec in listOf(48f, 28f)) {
            val controller = TimelineScrubController()
            controller.start(0L)
            var last = 0L
            repeat(25) { step ->
                val (pos, _) = controller.dragBy(
                    dxPx = -10f,
                    pxPerSecond = pxPerSec,
                    durationUs = durationUs,
                    snapping = true,
                    snapTargetsUs = targets,
                    snapThresholdPx = 36f,
                )
                assertTrue("pxPerSec=$pxPerSec step=$step went backwards from $last to $pos", pos >= last)
                assertTrue("pxPerSec=$pxPerSec step=$step snapped back to 0", pos > 0L)
                last = pos
            }
            val expectedUs = (250f / pxPerSec * 1_000_000f).toLong()
            assertEquals(expectedUs.toDouble(), last.toDouble(), 50_000.0)
            assertEquals(last, controller.end())
        }
        // Very small drags (2 px/frame) at default zoom also escape 0:00 without snapping back.
        val fine = TimelineScrubController()
        fine.start(0L)
        var prev = 0L
        repeat(15) {
            val (pos, _) = fine.dragBy(-2f, 48f, durationUs, snapping = true, targets, snapThresholdPx = 36f)
            assertTrue("fine drag went backwards from $prev to $pos", pos >= prev)
            assertTrue("fine drag snapped back to 0", pos > 0L)
            prev = pos
        }
        assertEquals(prev, fine.end())
    }

    @Test
    fun scrubDragCrossesInteriorCutWithoutGettingTrapped() {
        val durationUs = 41 * s
        val targets = listOf(0L, 10 * s, durationUs)
        val controller = TimelineScrubController()
        controller.start(8 * s)
        var sawSnap = false
        var last = 8 * s
        repeat(24) {
            val (pos, snap) = controller.dragBy(
                dxPx = -8f,
                pxPerSecond = 48f,
                durationUs = durationUs,
                snapping = true,
                snapTargetsUs = targets,
                snapThresholdPx = 36f,
            )
            if (snap == 10 * s) sawSnap = true
            assertTrue("drag jumped backwards from $last to $pos", pos >= last)
            last = pos
        }
        assertTrue("expected drag to pass cleanly past the 10 s cut, stopped at $last", last >= 11_800_000L)
        assertTrue("expected brief magnetic snap at the 10 s cut", sawSnap)
        assertEquals(last, controller.end())
    }
}
