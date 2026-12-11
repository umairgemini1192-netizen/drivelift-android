package com.drivelift.app.feature.cockpit

import com.drivelift.app.feature.cockpit.ui.IdlePillLayoutMath
import com.drivelift.app.feature.cockpit.ui.IdlePillZoneLayout
import com.drivelift.app.feature.cockpit.ui.IdleSpeedDisplayMode
import com.drivelift.app.ui.Tokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Collapsed island while the torch is on: the torch glyph gets its own room, the centre gap stays
 * over the camera, the live speeds are never pushed out, and the Wi-Fi signal figure stays
 * readable where it fits.
 */
class CockpitIslandTorchPillTest {

    private val torch = IdlePillLayoutMath.torchControlWidthDp
    private val figure = IdlePillLayoutMath.signalFigureWidthDp("-65")

    // Pixel 8 Pro style budget: 200dp of content and a 34dp punch-hole.
    private fun pill(delta: Float, fontScale: Float, withSpeeds: Boolean, torchOn: Boolean) =
        IdlePillLayoutMath.compute(
            maxContentWidthDp = 200f,
            minContentWidthDp = 124f,
            measuredCutoutWidthDp = 34f,
            cutoutWidthDeltaDp = delta,
            hasUploadTraffic = withSpeeds,
            hasDownloadTraffic = withSpeeds,
            uploadBytesPerSec = if (withSpeeds) 12_000L else 0L,
            downloadBytesPerSec = if (withSpeeds) 1_400_000L else 0L,
            fontScale = fontScale,
            minLabelWidthDp = figure,
            torchSlotDp = if (torchOn) torch else 0f,
        )

    private fun speedsRoom(layout: IdlePillZoneLayout): Float =
        if (layout.torchAtStart) layout.rightZoneWidthDp else layout.rightZoneWidthDp - layout.torchSlotDp

    @Test
    fun torchSlotIsTheGlyphAndItsGap() {
        assertEquals(Tokens.IconSmall.value + Tokens.Tiny.value, torch, 0.01f)
    }

    @Test
    fun torchOffLeavesTheLayoutExactlyAsBefore() {
        for (scale in listOf(1.0f, 1.3f, 1.5f)) {
            for (withSpeeds in listOf(false, true)) {
                val withoutParam = IdlePillLayoutMath.compute(
                    maxContentWidthDp = 200f,
                    minContentWidthDp = 124f,
                    measuredCutoutWidthDp = 34f,
                    hasUploadTraffic = withSpeeds,
                    hasDownloadTraffic = withSpeeds,
                    uploadBytesPerSec = if (withSpeeds) 12_000L else 0L,
                    downloadBytesPerSec = if (withSpeeds) 1_400_000L else 0L,
                    fontScale = scale,
                    minLabelWidthDp = figure,
                )
                val off = pill(delta = 0f, fontScale = scale, withSpeeds = withSpeeds, torchOn = false)
                assertEquals(withoutParam, off)
                assertEquals(0f, off.torchSlotDp, 0.01f)
                assertFalse(off.torchAtStart)
            }
        }
    }

    @Test
    fun torchEndsThePillWithBothSpeedsAndTheFigureAtEveryFontScale() {
        for (scale in listOf(1.0f, 1.3f, 1.5f)) {
            val layout = pill(delta = 0f, fontScale = scale, withSpeeds = true, torchOn = true)
            assertEquals(torch, layout.torchSlotDp, 0.01f)
            assertFalse("torch ends the pill at $scale", layout.torchAtStart)
            assertEquals(IdleSpeedDisplayMode.BOTH, layout.speedDisplayMode)
            assertTrue(
                "stacked speeds fit beside the torch at $scale",
                speedsRoom(layout) + 0.01f >= IdlePillLayoutMath.stackedSpeedFigureWidthDp(scale),
            )
            assertTrue("arcs at $scale", layout.showConnectionIcon)
            assertTrue("figure at $scale", layout.showConnectionLabel)
            assertTrue(layout.totalContentWidthDp <= 200.01f)
            assertEquals("centre gap stays centred", layout.leftZoneWidthDp, layout.rightZoneWidthDp, 0.01f)
        }
    }

    @Test
    fun idleTorchWithoutTrafficAlwaysEndsThePill() {
        for (delta in listOf(0f, 30f, 60f)) {
            for (scale in listOf(1.0f, 1.5f)) {
                val layout = pill(delta = delta, fontScale = scale, withSpeeds = false, torchOn = true)
                assertFalse("delta $delta scale $scale", layout.torchAtStart)
                assertEquals(IdleSpeedDisplayMode.NONE, layout.speedDisplayMode)
                assertTrue(layout.rightZoneWidthDp + 0.01f >= torch)
                assertTrue(layout.totalContentWidthDp <= 200.01f)
            }
        }
    }

    @Test
    fun onAVeryWideCutoutTheTorchOpensThePillAndBothSpeedsStay() {
        for (scale in listOf(1.0f, 1.3f, 1.5f)) {
            val layout = pill(delta = 60f, fontScale = scale, withSpeeds = true, torchOn = true)
            assertTrue("torch moves to the start at $scale", layout.torchAtStart)
            assertEquals(IdleSpeedDisplayMode.BOTH, layout.speedDisplayMode)
            assertTrue(
                "speeds keep the whole right zone at $scale",
                layout.rightZoneWidthDp + 0.01f >= IdlePillLayoutMath.stackedSpeedFigureWidthDp(scale),
            )
            assertEquals(layout.leftZoneWidthDp - torch, layout.leftContentWidthDp, 0.01f)
            assertTrue(layout.totalContentWidthDp <= 200.01f)
            assertEquals("centre gap stays centred", layout.leftZoneWidthDp, layout.rightZoneWidthDp, 0.01f)
        }
    }

    @Test
    fun withTheTorchAtTheStartTheFigureStaysWhereItFitsAlone() {
        val standard = pill(delta = 60f, fontScale = 1.0f, withSpeeds = true, torchOn = true)
        assertTrue(standard.torchAtStart)
        assertFalse(standard.showConnectionLabel)
        assertTrue(IdlePillLayoutMath.signalFigureAloneFits(standard.leftContentWidthDp, "-65", 1.0f))
    }

    @Test
    fun figureAloneNeedsItsOwnWidthAtTheFontScale() {
        assertTrue(IdlePillLayoutMath.signalFigureAloneFits(18f, "-65", 1.0f))
        assertFalse(IdlePillLayoutMath.signalFigureAloneFits(17f, "-65", 1.0f))
        assertFalse(IdlePillLayoutMath.signalFigureAloneFits(23f, "-65", 1.3f))
        assertTrue(IdlePillLayoutMath.signalFigureAloneFits(24f, "-65", 1.3f))
        assertTrue(IdlePillLayoutMath.signalFigureAloneFits(24f, "-100", 1.0f))
    }

    @Test
    fun torchFitsBesideTheCallTimerZoneWithoutTraffic() {
        // An ongoing call keeps its own right cluster (no speeds), so the layout is the idle one
        // and the torch ends the pill with the left zone wider than without the torch.
        for (scale in listOf(1.0f, 1.5f)) {
            val off = IdlePillLayoutMath.compute(
                maxContentWidthDp = 200f,
                minContentWidthDp = 124f,
                measuredCutoutWidthDp = 34f,
                fontScale = scale,
            )
            val on = IdlePillLayoutMath.compute(
                maxContentWidthDp = 200f,
                minContentWidthDp = 124f,
                measuredCutoutWidthDp = 34f,
                fontScale = scale,
                torchSlotDp = torch,
            )
            assertFalse(on.torchAtStart)
            assertTrue(on.leftContentWidthDp + 0.01f >= off.leftZoneWidthDp)
            assertTrue(on.totalContentWidthDp <= 200.01f)
        }
    }
}
