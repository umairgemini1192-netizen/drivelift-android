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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EditorLookRenderTest {
    private val s = EditorTime.SECOND_US
    private val media = EditorMedia("m1", "content://media/1", "drive.mp4", 20 * s, 1_000L, 5L)

    @Test
    fun colorMatricesMatchBetweenAndroidPreviewAndOpenGlExport() {
        val neutral = ClipColor.NONE
        val aNeutral = EditorLookRender.androidColorMatrix(neutral)
        val gNeutral = EditorLookRender.openGlRgbMatrix(neutral)
        assertEquals(1f, aNeutral[0], 1e-5f)
        assertEquals(0f, aNeutral[4], 1e-5f)
        assertEquals(1f, gNeutral[0], 1e-5f)
        assertEquals(0f, gNeutral[12], 1e-5f)

        val edited = ClipColor(brightness = 0.2f, contrast = 0.5f, saturation = -0.5f)
        val a = EditorLookRender.androidColorMatrix(edited)
        val g = EditorLookRender.openGlRgbMatrix(edited)
        // Verify identical RGB output for sample color (0.4, 0.6, 0.2).
        val r = 0.4f
        val gr = 0.6f
        val b = 0.2f
        val aOutR = a[0] * r + a[1] * gr + a[2] * b + a[4] / 255f
        val aOutG = a[5] * r + a[6] * gr + a[7] * b + a[9] / 255f
        val aOutB = a[10] * r + a[11] * gr + a[12] * b + a[14] / 255f
        val gOutR = g[0] * r + g[4] * gr + g[8] * b + g[12]
        val gOutG = g[1] * r + g[5] * gr + g[9] * b + g[13]
        val gOutB = g[2] * r + g[6] * gr + g[10] * b + g[14]
        assertEquals(aOutR, gOutR, 1e-5f)
        assertEquals(aOutG, gOutG, 1e-5f)
        assertEquals(aOutB, gOutB, 1e-5f)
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
    fun nearestCutFindsClosestTouchingBoundary() {
        var p = EditorProject.startingWith("p1", "drive.mp4", media)
        p = (EditorEdits.split(p, "V1", 5 * s) as EditOutcome.Applied).project
        p = (EditorEdits.split(p, "V1", 15 * s) as EditOutcome.Applied).project
        assertEquals(5 * s, EditorLookRender.nearestCutUs(p, 6 * s))
        assertEquals(15 * s, EditorLookRender.nearestCutUs(p, 12 * s))
        assertNull(EditorLookRender.nearestCutUs(EditorProject.startingWith("p2", "drive.mp4", media), 5 * s))
    }
}
