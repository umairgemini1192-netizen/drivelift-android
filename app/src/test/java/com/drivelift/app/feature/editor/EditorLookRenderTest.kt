package com.drivelift.app.feature.editor

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class EditorLookRenderTest {
    private val s = EditorTime.SECOND_US
    private val media = EditorMedia("m1", "content://media/1", "drive.mp4", 20 * s, 1_000L, 5L)

    @Test
    fun colorAdjustmentsRunInLinearRgbMatchingOpenGlRgbMatrix() {
        val neutral = ClipColor.NONE
        val gNeutral = EditorLookRender.openGlRgbMatrix(neutral)
        assertEquals(1f, gNeutral[0], 1e-5f)
        assertEquals(0f, gNeutral[12], 1e-5f)

        val neutralPixels = intArrayOf(Color.argb(180, 32, 128, 220))
        EditorLookRender.applyLinearColorToArgb(neutralPixels, neutral)
        assertEquals(Color.argb(180, 32, 128, 220), neutralPixels[0])

        // Lifting black by +0.25 in linear RGB encodes to sRGB ~137, not display-encoded 64.
        val lifted = intArrayOf(Color.argb(200, 0, 0, 0))
        EditorLookRender.applyLinearColorToArgb(lifted, ClipColor(brightness = 0.25f))
        assertEquals(200, Color.alpha(lifted[0]))
        assertTrue("expected linear sRGB lift near 137, got ${Color.red(lifted[0])}", kotlin.math.abs(Color.red(lifted[0]) - 137) <= 1)
        assertEquals(Color.red(lifted[0]), Color.green(lifted[0]))
        assertEquals(Color.red(lifted[0]), Color.blue(lifted[0]))

        val edited = ClipColor(brightness = 0.2f, contrast = 0.5f, saturation = -0.5f)
        val g = EditorLookRender.openGlRgbMatrix(edited)
        val sample = intArrayOf(Color.argb(255, 102, 153, 51))
        EditorLookRender.applyLinearColorToArgb(sample, edited)

        fun toLinear(v: Int): Float {
            val c = v / 255f
            return if (c <= 0.04045f) c / 12.92f else Math.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
        }
        fun toSrgbByte(v: Float): Int {
            val c = v.coerceIn(0f, 1f)
            val s = if (c <= 0.0031308f) c * 12.92f else 1.055f * Math.pow(c.toDouble(), 1.0 / 2.4).toFloat() - 0.055f
            return (s.coerceIn(0f, 1f) * 255f).toInt()
        }
        val r = toLinear(102)
        val gr = toLinear(153)
        val b = toLinear(51)
        val expR = toSrgbByte(g[0] * r + g[4] * gr + g[8] * b + g[12])
        val expG = toSrgbByte(g[1] * r + g[5] * gr + g[9] * b + g[13])
        val expB = toSrgbByte(g[2] * r + g[6] * gr + g[10] * b + g[14])
        assertTrue(kotlin.math.abs(Color.red(sample[0]) - expR) <= 1)
        assertTrue(kotlin.math.abs(Color.green(sample[0]) - expG) <= 1)
        assertTrue(kotlin.math.abs(Color.blue(sample[0]) - expB) <= 1)
    }

    @Test
    fun playbackSlotLocateAndSequenceTimeHonorClipSpeed() {
        var p = EditorProject.startingWith("p1", "drive.mp4", media)
        p = (EditorLooks.setSpeed(p, "c1", 50) as EditOutcome.Applied).project
        val slots = EditorPlayback.slots(p)
        assertEquals(40 * s, slots.single().durationUs)
        assertEquals(50, slots.single().speedHundredths)
        val (idx, ms) = EditorPlayback.locate(slots, 10 * s)
        assertEquals(0, idx)
        assertEquals(5_000L, ms)
        assertEquals(10 * s, EditorPlayback.sequenceTime(slots, slots.single().itemId, 5_000L))
    }

    @Test
    fun bilingualTitleRendersVisiblePixelsAndExportPlanTriggersForStageFive() {
        val title = EditorTitle("t1", 0L, 4 * s, "Hello", "کراچی")
        assertEquals(listOf("Hello", "کراچی"), EditorLookRender.titleLines(title))
        val bmp = EditorLookRender.renderTitleBitmap(listOf(title), 320, 180, Color.WHITE, Color.argb(184, 0, 0, 0))
        assertEquals(320, bmp.width)
        assertEquals(180, bmp.height)
        var nonTransparent = 0
        for (y in 0 until bmp.height step 4) {
            for (x in 0 until bmp.width step 4) {
                if (Color.alpha(bmp.getPixel(x, y)) > 0) nonTransparent++
            }
        }
        assertTrue("expected title bitmap pixels to be drawn", nonTransparent > 10)
        bmp.recycle()

        var p = EditorProject.startingWith("p1", "drive.mp4", media)
        assertNull(ExportLayerPlan.of(p))
        p = (EditorLooks.addTitle(p, 0L, "Hello", "مرحبا") as EditOutcome.Applied).project
        assertNotNull(ExportLayerPlan.of(p))
    }

    @Test
    fun titleMetricsScaleProportionallyBetweenCompactPreviewAndFullExport() {
        val small = EditorTitle("t1", 0L, 4 * s, "Small", size = 0.02f)
        val preview = EditorLookRender.titleMetrics(small, 356, 200)
        val export = EditorLookRender.titleMetrics(small, 1920, 1080)
        assertEquals(preview.primaryTextPx / 200f, export.primaryTextPx / 1080f, 1e-5f)
        assertEquals(preview.secondaryTextPx / 200f, export.secondaryTextPx / 1080f, 1e-5f)
        assertEquals(preview.padXPx / 356f, export.padXPx / 1920f, 1e-5f)
        assertEquals(preview.padYPx / 200f, export.padYPx / 1080f, 1e-5f)
        assertEquals(preview.cornerRadiusPx / 200f, export.cornerRadiusPx / 1080f, 1e-5f)
        assertEquals(preview.lineGapPx / 200f, export.lineGapPx / 1080f, 1e-5f)
    }

    @Test
    fun nearestCutFindsClosestTouchingBoundary() {
        var p = EditorProject.startingWith("p1", "drive.mp4", media)
        p = (EditorEdits.split(p, "V1", 5 * s) as EditOutcome.Applied).project
        p = (EditorEdits.split(p, "V1", 15 * s) as EditOutcome.Applied).project
        assertEquals(5 * s, EditorLookRender.nearestCutUs(p, 6 * s))
        assertEquals(15 * s, EditorLookRender.nearestCutUs(p, 12 * s))
        assertNull(EditorLookRender.nearestCutUs(EditorProject.startingWith("p2", "drive.mp4", media), 5 * s))
    }
}
