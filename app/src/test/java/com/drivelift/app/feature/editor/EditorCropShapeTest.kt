package com.drivelift.app.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class EditorCropShapeTest {

    private val s = EditorTime.SECOND_US

    @Test
    fun nineSixteenCropOf1920x1080ExportsAt916WithZeroExtraZoom() {
        val srcAspect = 16f / 9f
        val crop = EditorDetents.cropForAspect(CropAspect.RATIO_9_16, sourceAspect = srcAspect)

        val (rawW, rawH) = EditorCropMath.outputSize(1920, 1080, crop, targetShortSidePx = null)
        assertEquals(608, rawW)
        assertEquals(1080, rawH)
        assertEquals(0, rawW % 2)
        assertEquals(0, rawH % 2)
        assertEquals(9f / 16f, rawW.toFloat() / rawH.toFloat(), 0.002f)

        // Scaling by short side never upscales (608 <= 720 and 608 <= 1080).
        assertEquals(608 to 1080, EditorCropMath.outputSize(1920, 1080, crop, targetShortSidePx = 1080))
        assertEquals(608 to 1080, EditorCropMath.outputSize(1920, 1080, crop, targetShortSidePx = 720))

        // Higher-res source scales down by short side keeping even dimensions and 9:16 shape.
        val (scaledW, scaledH) = EditorCropMath.outputSize(3840, 2160, crop, targetShortSidePx = 1080)
        assertEquals(1080, scaledW)
        assertEquals(0, scaledH % 2)
        assertEquals(9f / 16f, scaledW.toFloat() / scaledH.toFloat(), 0.005f)

        // Output aspect matches the cropped shape, and direct Media3 Crop applies with zero zoom.
        val outAspect = EditorCropMath.outputAspect(srcAspect, crop)
        assertEquals(9f / 16f, outAspect, 0.001f)
        assertTrue(EditorCropMath.canUseDirectMedia3Crop(crop, ClipTransform.NONE, hasKeyframes = false))

        val ndc = EditorCropMath.media3CropBounds(crop)
        assertEquals(-1f + 2f * crop.left, ndc[0], 1e-5f)
        assertEquals(-1f + 2f * crop.right, ndc[1], 1e-5f)
        assertEquals(-1f, ndc[2], 1e-5f) // full height top..bottom
        assertEquals(1f, ndc[3], 1e-5f)

        // Both edges of the crop map to exact output frame boundaries (-1..1), with zero extra zoom.
        val (fitX, fitY) = EditorCropMath.fitScale(srcAspect, crop, outAspect)
        assertEquals(1f, (crop.right - crop.left) * fitX, 1e-4f)
        assertEquals(1f, (crop.bottom - crop.top) * fitY, 1e-4f)
        val (leftX, topY) = EditorCropMath.mapSourceToOutputNdc(
            srcU = crop.left - 0.5f,
            srcV = crop.top - 0.5f,
            srcAspect = srcAspect,
            crop = crop,
            outAspect = outAspect,
            transform = ClipTransform.NONE,
        )
        val (rightX, bottomY) = EditorCropMath.mapSourceToOutputNdc(
            srcU = crop.right - 0.5f,
            srcV = crop.bottom - 0.5f,
            srcAspect = srcAspect,
            crop = crop,
            outAspect = outAspect,
            transform = ClipTransform.NONE,
        )
        assertEquals(-1f, leftX, 1e-4f)
        assertEquals(1f, topY, 1e-4f)
        assertEquals(1f, rightX, 1e-4f)
        assertEquals(-1f, bottomY, 1e-4f)
    }

    @Test
    fun cropWithScaleAndMoveMatchesBetweenPreviewAndExport() {
        val srcAspect = 16f / 9f
        val crop = EditorDetents.cropForAspect(CropAspect.RATIO_9_16, sourceAspect = srcAspect, currentRotationDeg = 3f)
        val outAspect = EditorCropMath.outputAspect(srcAspect, crop)
        val transform = EditorLayers.coverFrame(
            t = ClipTransform(scale = 1.6f, x = 0.12f, y = -0.08f, rotationDeg = 5f),
            crop = crop,
            aspect = outAspect,
            sourceAspect = srcAspect,
        )
        // Rotated crop uses matrix path rather than direct axis-aligned Media3 Crop.
        assertFalse(EditorCropMath.canUseDirectMedia3Crop(crop, transform, hasKeyframes = false))

        val outW = 360f
        val outH = outW / outAspect
        val placement = EditorCropMath.previewPlacement(
            outWidthPx = outW,
            outHeightPx = outH,
            srcAspect = srcAspect,
            crop = crop,
            transform = transform,
        )

        val testPoints = listOf(
            0f to 0f,
            (crop.left - 0.5f) to (crop.top - 0.5f),
            (crop.right - 0.5f) to (crop.bottom - 0.5f),
            -0.1f to 0.25f,
            0.05f to -0.3f,
        )
        for ((u, v) in testPoints) {
            val (px, py) = EditorCropMath.mapSourceToPreviewPx(u, v, srcAspect, outW, outH, placement)
            val previewNdcX = (px / outW) * 2f - 1f
            val previewNdcY = 1f - (py / outH) * 2f
            val (exportNdcX, exportNdcY) = EditorCropMath.mapSourceToOutputNdc(u, v, srcAspect, crop, outAspect, transform)
            assertEquals("NDC X mismatch for ($u,$v)", exportNdcX, previewNdcX, 1e-3f)
            assertEquals("NDC Y mismatch for ($u,$v)", exportNdcY, previewNdcY, 1e-3f)
        }
    }

    @Test
    fun firstMainClipSetsOutputShapeAndOthersCoverIt() {
        val media = EditorMedia("m1", "content://media/1", "clip.mp4", 20 * s, 1000L, 1L, aspect = 16f / 9f)
        val firstCrop = EditorDetents.cropForAspect(CropAspect.RATIO_9_16, sourceAspect = 16f / 9f)
        val secondCrop = EditorDetents.cropForAspect(CropAspect.RATIO_1_1, sourceAspect = 16f / 9f)
        val base = EditorProject.startingWith("p1", "clip.mp4", media)
        val c1 = EditorClip("c1", "m1", 0L, 10 * s, 0L, crop = firstCrop)
        val c2 = EditorClip("c2", "m1", 10 * s, 20 * s, 10 * s, crop = secondCrop)
        val project = base.copy(
            tracks = listOf(base.mainTrack.copy(clips = listOf(c2, c1))),
            mark = TimeRange(0L, 10 * s),
        )

        assertEquals(firstCrop, project.outputCrop())
        assertEquals(9f / 16f, project.outputAspect(16f / 9f), 0.001f)

        // Second clip (1:1) inside 9:16 output fills vertically with extra width to pan.
        val (fitX, fitY) = EditorCropMath.fitScale(16f / 9f, secondCrop, outAspect = 9f / 16f)
        assertTrue((secondCrop.right - secondCrop.left) * fitX > 1.7f)
        assertEquals(1f, (secondCrop.bottom - secondCrop.top) * fitY, 1e-4f)

        // Both Whole and Part plans carry outputCrop and per-piece crop/clipId.
        val session = EditorSession(EditorHistory(project), tool = EditorTool.MARK)
        val wholePlan = session.exportLayerPlan(selectionOnly = false)
        assertNotNull(wholePlan)
        assertEquals(firstCrop, wholePlan!!.outputCrop)
        assertTrue(wholePlan.hasOutputCrop)
        assertEquals(listOf(firstCrop, secondCrop), wholePlan.main.map { it.crop })
        assertEquals(listOf("c1", "c2"), wholePlan.main.map { it.clipId })

        val partPlan = session.exportLayerPlan(selectionOnly = true)
        assertNotNull(partPlan)
        assertEquals(firstCrop, partPlan!!.outputCrop)
        assertEquals(listOf(firstCrop), partPlan.main.map { it.crop })
    }

    @Test
    fun resetCropOnlyClearsCropAndCropRotation() {
        val media = EditorMedia("m1", "content://media/1", "clip.mp4", 10 * s, 1000L, 1L, aspect = 16f / 9f)
        val base = EditorProject.startingWith("p1", "clip.mp4", media)
        val crop = EditorDetents.cropForAspect(CropAspect.RATIO_9_16, sourceAspect = 16f / 9f, currentRotationDeg = 7f)
        val transform = ClipTransform(scale = 1.8f, x = 0.1f, y = -0.05f, rotationDeg = 12f, opacity = 0.9f)
        val color = ClipColor(brightness = 0.2f, contrast = 0.1f, saturation = -0.1f)
        val project = base.copy(
            tracks = listOf(base.mainTrack.copy(clips = listOf(base.mainTrack.clips.single().copy(crop = crop, transform = transform, color = color)))),
        )

        val outcome = EditorLooks.setCrop(project, "c1", ClipCrop.NONE)
        assertTrue(outcome is EditOutcome.Applied)
        val after = (outcome as EditOutcome.Applied).project.clip("c1")!!
        assertEquals(ClipCrop.NONE, after.crop)
        assertEquals(0f, after.crop.rotationDeg, 1e-5f)
        assertEquals(transform.scale, after.transform.scale, 1e-5f)
        assertEquals(transform.x, after.transform.x, 1e-5f)
        assertEquals(transform.y, after.transform.y, 1e-5f)
        assertEquals(transform.rotationDeg, after.transform.rotationDeg, 1e-5f)
        assertEquals(color, after.color)
    }

    @Test
    fun cropDragRectStaysInsideFittedVideoAndRespectsFixedAndCustomAspects() {
        val srcAspect = 16f / 9f
        val videoRect = EditorCropDrag.fittedVideoRect(containerW = 400f, containerH = 600f, sourceAspect = srcAspect)
        assertEquals(400f, videoRect.width, 0.1f)
        assertEquals(225f, videoRect.height, 0.1f)
        assertTrue(videoRect.height < 600f)

        // Move inside box clamps to [0..1] and preserves width/height.
        val nineSixteen = EditorDetents.cropForAspect(CropAspect.RATIO_9_16, sourceAspect = srcAspect)
        val movedFarLeft = EditorCropDrag.drag(
            crop = nineSixteen,
            handle = CropDragHandle.MOVE,
            dxNorm = -2f,
            dyNorm = 0f,
            sourceAspect = srcAspect,
        )
        assertEquals(0f, movedFarLeft.left, 1e-5f)
        assertEquals(nineSixteen.right - nineSixteen.left, movedFarLeft.right - movedFarLeft.left, 1e-5f)
        assertEquals(0f, movedFarLeft.top, 1e-5f)
        assertEquals(1f, movedFarLeft.bottom, 1e-5f)

        // Fixed aspect drag preserves aspect ratio and never leaves the video.
        val resizedFixed = EditorCropDrag.drag(
            crop = nineSixteen,
            handle = CropDragHandle.BOTTOM_RIGHT,
            dxNorm = -0.1f,
            dyNorm = -0.25f,
            sourceAspect = srcAspect,
        )
        val actualAspect = ((resizedFixed.right - resizedFixed.left) * srcAspect) / (resizedFixed.bottom - resizedFixed.top)
        assertEquals(9f / 16f, actualAspect, 0.01f)
        assertTrue(resizedFixed.left >= 0f && resizedFixed.right <= 1f && resizedFixed.top >= 0f && resizedFixed.bottom <= 1f)

        // Custom drag moves one edge freely without touching the opposite edge.
        val customStart = ClipCrop(left = 0.2f, top = 0.2f, right = 0.8f, bottom = 0.8f, aspect = CropAspect.CUSTOM)
        val resizedCustom = EditorCropDrag.drag(
            crop = customStart,
            handle = CropDragHandle.RIGHT,
            dxNorm = 0.5f,
            dyNorm = -0.1f,
            sourceAspect = srcAspect,
        )
        assertEquals(0.2f, resizedCustom.left, 1e-5f)
        assertEquals(1f, resizedCustom.right, 1e-5f)
        assertEquals(0.2f, resizedCustom.top, 1e-5f)
        assertEquals(0.8f, resizedCustom.bottom, 1e-5f)
    }

    @Test
    fun coverFrameAllowsPanningClipWithDifferentCropInsideOutputFrame() {
        val srcAspect = 16f / 9f
        val clipCrop = EditorDetents.cropForAspect(CropAspect.RATIO_16_9, sourceAspect = srcAspect)
        val outAspect = 9f / 16f
        val bounds = EditorLayers.moveBounds(
            t = ClipTransform.NONE,
            crop = clipCrop,
            aspect = outAspect,
            isMain = true,
            sourceAspect = srcAspect,
        )
        assertTrue("Wider 16:9 clip inside 9:16 output must pan horizontally", abs(bounds.maxX) > 0.5f)
        assertEquals(0f, bounds.maxY, 1e-4f)
    }
}
