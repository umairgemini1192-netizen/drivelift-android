package com.drivelift.app.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stage 4 model (brief sections 6 and 7C, fixtures ED-15 and ED-16 at model level): overlay
 * tracks, picture in picture, scale, position, rotation and opacity with keyframes that stay on
 * the same content through trims, splits and copies.
 */
class EditorLayersTest {
    private val s = EditorTime.SECOND_US
    private val media = EditorMedia("m1", "content://media/1", "drive.mp4", 30 * s, 1_000L, 5L)
    private val base = EditorProject.startingWith("p1", "drive.mp4", media)

    private fun EditOutcome.project(): EditorProject = (this as EditOutcome.Applied).project
    private fun refused(o: EditOutcome) = assertTrue("expected a refusal, got $o", o is EditOutcome.Refused)

    @Test
    fun anOverlayTrackTakesAPictureInPictureWithoutMovingTheMainStrip() {
        val p = EditorLayers.addOverlayTrack(base).project()
        assertEquals(listOf("V1", "V2"), p.tracks.map { it.id })
        assertEquals("V2", p.targetTrackId)
        val clip = EditorEdits.copyRange(p, "V1", TimeRange(5 * s, 12 * s)).getOrThrow()
        val pip = EditorLayers.pasteOverlay(p, clip, "V2", 20 * s).project()
        assertEquals(30 * s, pip.mainTrack.endUs)
        assertEquals(30 * s, pip.durationUs)
        assertEquals(27 * s, pip.track("V2")!!.endUs)
        val overlay = pip.track("V2")!!.clips.single()
        assertEquals(20 * s, overlay.startUs)
        assertEquals(EditorLayers.PIP, overlay.transform)
        // Only the main strip plays sound; the layer list at 22 s holds the overlay alone.
        assertEquals(listOf(overlay.id), EditorLayers.layersAt(pip, 22 * s).map { it.first.id })
        refused(EditorLayers.pasteOverlay(p, clip, "V1", 0L))
        refused(EditorLayers.removeOverlayTrack(pip, "V2"))
        refused(EditorLayers.removeOverlayTrack(pip, "V1"))
        assertEquals(listOf("V1"), EditorLayers.removeOverlayTrack(p, "V2").project().tracks.map { it.id })
    }

    @Test
    fun scaleRampsUpAndBackAndTheViewerZoomIsNotAnEdit() {
        // ED-15: 100% to 180% to 100%, with an off-centre move and a quarter turn.
        var p = EditorLayers.addKeyframe(base, "c1", 0L).project()
        p = EditorLayers.setTransform(p, "c1", ClipTransform(scale = 1.8f, x = 0.1f, rotationDeg = 90f), 10 * s).project()
        p = EditorLayers.setTransform(p, "c1", ClipTransform.NONE, 20 * s).project()
        val clip = p.mainTrack.clips.single()
        assertEquals(3, clip.keyframes.size)
        assertEquals(1f, EditorLayers.transformAt(clip, 0L).scale, 1e-4f)
        assertEquals(1.4f, EditorLayers.transformAt(clip, 5 * s).scale, 1e-4f)
        assertEquals(45f, EditorLayers.transformAt(clip, 5 * s).rotationDeg, 1e-3f)
        assertEquals(1.8f, EditorLayers.transformAt(clip, 10 * s).scale, 1e-4f)
        assertEquals(1f, EditorLayers.transformAt(clip, 25 * s).scale, 1e-4f)
        // A full spin and a 0.1 degree level are kept as given; scale is held in bounds.
        val spun = EditorLayers.setTransform(base, "c1", ClipTransform(rotationDeg = 360.1f, scale = 50f), 0L).project()
        assertEquals(360.1f, spun.mainTrack.clips.single().transform.rotationDeg, 1e-4f)
        assertEquals(ClipTransform.MAX_SCALE, spun.mainTrack.clips.single().transform.scale, 0f)
        // Removing the last keyframe keeps its transform.
        val one = EditorLayers.addKeyframe(spun, "c1", 3 * s).project()
        val none = EditorLayers.removeKeyframe(one, "c1", 3 * s).project().mainTrack.clips.single()
        assertTrue(none.keyframes.isEmpty())
        assertEquals(ClipTransform.MAX_SCALE, none.transform.scale, 0f)
        assertEquals(EditOutcome.NoChange, EditorLayers.resetTransform(base, "c1"))
    }

    /** Owner request, 23 December 2026 PKT: the frame stays fixed and the picture always fills it. */
    @Test
    fun theMainVideoAlwaysFillsTheFrame() {
        // Smaller than the frame, or moved with nothing to spare, is no change at all.
        assertEquals(EditOutcome.NoChange, EditorLayers.setTransform(base, "c1", ClipTransform(scale = 0.6f, x = 0.3f), 0L))
        val moved = EditorLayers.setTransform(base, "c1", ClipTransform(scale = 1.5f, x = 0.4f, y = -0.4f), 0L).project()
        val t = moved.mainTrack.clips.single().transform
        assertEquals(1.5f, t.scale, 1e-4f)
        assertEquals(0.25f, t.x, 1e-4f)
        assertEquals(-0.25f, t.y, 1e-4f)
    }

    @Test
    fun highZoomMainVideoReachesRealTopAndBottomEdges() {
        val zoomed = EditorLayers.setTransform(base, "c1", ClipTransform(scale = 3f, y = 1f), 0L).project()
        assertEquals(1f, zoomed.mainTrack.clips.single().transform.y, 1e-4f)
        val top = EditorLayers.setTransform(base, "c1", ClipTransform(scale = 3f, y = -1f), 0L).project()
        assertEquals(-1f, top.mainTrack.clips.single().transform.y, 1e-4f)
        val bounds = EditorLayers.moveBounds(ClipTransform(scale = 3f), ClipCrop.NONE, aspect = 1f, isMain = true)
        assertEquals(-1f, bounds.minY, 1e-4f)
        assertEquals(1f, bounds.maxY, 1e-4f)
    }

    @Test
    fun croppedMainVideoDragReachesRealVideoEdgeAndRespectsMoveBounds() {
        val crop = ClipCrop(left = 0f, top = 0f, right = 1f, bottom = 0.5f)
        val cropped = EditorLooks.setCrop(base, "c1", crop).project()
        val outAspect = cropped.outputAspect(1f)
        // At scale 1x, the output frame matches the crop shape with zero extra zoom, so no pan margin exists.
        val baseBounds = EditorLayers.moveBounds(ClipTransform.NONE, crop, aspect = outAspect, isMain = true, sourceAspect = 1f)
        assertEquals(0f, baseBounds.minY, 1e-4f)
        assertEquals(0f, baseBounds.maxY, 1e-4f)

        // Zooming to 2x opens +/-0.5 vertical pan room inside the cropped output frame and clamps outside it.
        val allowed = EditorLayers.setTransform(cropped, "c1", ClipTransform(scale = 2f, y = -0.4f), 0L).project()
        assertEquals(-0.4f, allowed.mainTrack.clips.single().transform.y, 1e-4f)
        val clamped = EditorLayers.setTransform(cropped, "c1", ClipTransform(scale = 2f, y = 0.8f), 0L).project()
        assertEquals(0.5f, clamped.mainTrack.clips.single().transform.y, 1e-4f)
        val zoomedBounds = EditorLayers.moveBounds(ClipTransform(scale = 2f), crop, aspect = outAspect, isMain = true, sourceAspect = 1f)
        assertEquals(-0.5f, zoomedBounds.minY, 1e-4f)
        assertEquals(0.5f, zoomedBounds.maxY, 1e-4f)
    }

    @Test
    fun rotatedMainVideoAutoEnlargesToCoverEmptyCorners() {
        val wide = EditorMedia("m1", "content://media/1", "wide.mp4", 30 * s, 1_000L, 5L, aspect = 16f / 9f)
        val wideProject = EditorProject.startingWith("pw", "wide.mp4", wide)
        val rotated = EditorLayers.setTransform(wideProject, "c1", ClipTransform(scale = 1f, rotationDeg = 20f), 0L).project()
        val t = rotated.mainTrack.clips.single().transform
        val expected = EditorLayers.minCoverScale(20f, 16f / 9f)
        assertEquals(expected, t.scale, 1e-3f)
        assertTrue("Expected scale > 1.5 for 16:9 rotated 20 deg, got ${t.scale}", t.scale > 1.5f)
        val rad = Math.toRadians(20.0)
        val cosT = kotlin.math.cos(rad).toFloat()
        val sinT = kotlin.math.sin(rad).toFloat()
        val a = 16f / 9f
        for (sx in listOf(-0.5f, 0.5f)) {
            for (sy in listOf(-0.5f, 0.5f)) {
                val u = (sx * cosT + (sy / a) * sinT) / t.scale
                val v = (-sx * a * sinT + sy * cosT) / t.scale
                assertTrue("Corner ($sx,$sy) exposed X: u=$u", kotlin.math.abs(u) <= 0.5005f)
                assertTrue("Corner ($sx,$sy) exposed Y: v=$v", kotlin.math.abs(v) <= 0.5005f)
            }
        }
    }

    @Test
    fun keyframedClipTransformNoticeNamesKeyframeAndResetKeepKeyframesPreservesKeys() {
        var session = EditorSession.open(base)
        session = session.seek(0L).addKeyframeHere()
        session = session.seek(10 * s).setClipTransform(ClipTransform(scale = 2f))
        assertTrue("Expected added keyframe notice, got ${session.message}", session.message?.contains("Added keyframe 2 of 2") == true)
        session = session.previewTransform(ClipTransform(scale = 2.5f))
        assertTrue("Expected editing keyframe notice, got ${session.message}", session.message?.contains("Editing keyframe 2 of 2") == true)
        session = session.commitPreview("Transform")
        assertTrue("Expected commit to keep notice, got ${session.message}", session.message?.contains("Editing keyframe 2 of 2") == true)
        val kept = session.resetPictureKeepKeyframes()
        assertEquals(2, kept.project.mainTrack.clips.single().keyframes.size)
        assertEquals(1f, EditorLayers.transformAt(kept.project.mainTrack.clips.single(), 10 * s).scale, 1e-4f)
        val cleared = kept.resetPicture()
        assertTrue(cleared.project.mainTrack.clips.single().keyframes.isEmpty())
        val undone = cleared.undo()
        assertEquals(2, undone.project.mainTrack.clips.single().keyframes.size)
    }

    @Test
    fun perPropertyKeyframesAnimateIndependentlyWithSmoothEaseAndHold() {
        var p = EditorLayers.togglePropertyKeyframe(base, "c1", KeyframeProperty.SCALE, 0L).project()
        p = EditorLayers.setPropertyValue(p, "c1", KeyframeProperty.SCALE, 2f, atSequenceUs = 0L).project()
        p = EditorLayers.setPropertyKeyframeEase(p, "c1", KeyframeProperty.SCALE, 0L, KeyframeEase.HOLD).project()
        p = EditorLayers.setPropertyValue(p, "c1", KeyframeProperty.SCALE, 4f, atSequenceUs = 10 * s).project()
        p = EditorLayers.setPropertyKeyframeEase(p, "c1", KeyframeProperty.SCALE, 10 * s, KeyframeEase.EASE).project()
        p = EditorLayers.setPropertyValue(p, "c1", KeyframeProperty.SCALE, 2f, atSequenceUs = 20 * s).project()
        // Rotation is NOT keyed and changes independently without disturbing Scale keys.
        p = EditorLayers.setPropertyValue(p, "c1", KeyframeProperty.ROTATION, 15f, atSequenceUs = 5 * s).project()
        val clip = p.mainTrack.clips.single()
        assertEquals(2f, EditorLayers.transformAt(clip, 0L).scale, 1e-4f)
        // HOLD keeps scale at 2f right up to 9.99s, then jumps to 4f at 10s.
        assertEquals(2f, EditorLayers.transformAt(clip, 9_990_000L).scale, 1e-4f)
        assertEquals(4f, EditorLayers.transformAt(clip, 10 * s).scale, 1e-4f)
        // EASE smoothstep: at f=0.25 -> 0.15625 (distinct from linear 0.25).
        assertEquals(4f + (2f - 4f) * (0.25f * 0.25f * (3f - 2f * 0.25f)), EditorLayers.transformAt(clip, 12_500_000L).scale, 1e-3f)
        assertEquals(15f, EditorLayers.transformAt(clip, 12_500_000L).rotationDeg, 1e-3f)
        // ExportLayerPlan matches EditorLayers.transformAt exactly.
        val plan = ExportLayerPlan.of(p)!!
        assertTrue(plan.mainHasPictureTransform)
        assertEquals(2f, plan.pictureAt(0, 9_990_000L).scale, 1e-4f)
        assertEquals(4f, plan.pictureAt(0, 10 * s).scale, 1e-4f)
    }

    @Test
    fun keyframeCanBeMovedAndDeletedBySelectionWithoutExactPlayhead() {
        var p = EditorLayers.togglePropertyKeyframe(base, "c1", KeyframeProperty.OPACITY, 2 * s).project()
        p = EditorLayers.setPropertyValue(p, "c1", KeyframeProperty.OPACITY, 0.2f, atSequenceUs = 8 * s).project()
        val moved = EditorLayers.movePropertyKeyframe(p, "c1", KeyframeProperty.OPACITY, 8 * s, 12 * s).project()
        val clip = moved.mainTrack.clips.single()
        assertEquals(12 * s, EditorLayers.jumpPropertyKeyframe(clip, KeyframeProperty.OPACITY, 2 * s, forward = true))
        assertEquals(2 * s, EditorLayers.jumpPropertyKeyframe(clip, KeyframeProperty.OPACITY, 12 * s, forward = false))
        // Delete via session selection while playhead is far away.
        val session = EditorSession.open(moved).seek(20 * s)
            .copy(selectedKeyframe = SelectedKeyframe("c1", KeyframeProperty.OPACITY, 12 * s))
        val afterDelete = session.deleteSelectedKeyframe(KeyframeProperty.OPACITY)
        assertEquals(1, afterDelete.project.mainTrack.clips.single().propertyKeys.size)
        assertEquals(2 * s, afterDelete.project.mainTrack.clips.single().propertyKeys.single().sourceUs)
    }

    @Test
    fun keyframesStayOnTheirContentThroughTrimSplitAndCopy() {
        // ED-16: a ramp, then trim, split and a pasted copy that is changed on its own.
        var p = EditorLayers.addKeyframe(base, "c1", 10 * s).project()
        p = EditorLayers.setTransform(p, "c1", ClipTransform(scale = 2f), 20 * s).project()
        p = (EditorEdits.trim(p, "c1", 5 * s, null, ripple = true) as EditOutcome.Applied).project
        val trimmed = p.mainTrack.clips.single()
        // The content at source 15 s now sits at 10 s on the timeline, halfway up the ramp.
        assertEquals(1.5f, EditorLayers.transformAt(trimmed, 10 * s).scale, 1e-4f)
        p = (EditorEdits.split(p, "V1", 10 * s) as EditOutcome.Applied).project
        val right = p.mainTrack.clips.last()
        assertEquals(1.5f, EditorLayers.transformAt(right, 10 * s).scale, 1e-4f)
        val copied = EditorEdits.copyClips(p, setOf(right.id)).getOrThrow()
        p = (EditorEdits.pasteInsert(p, copied, "V1", p.durationUs) as EditOutcome.Applied).project
        val copy = p.mainTrack.clips.last()
        assertEquals(right.keyframes, copy.keyframes)
        p = EditorLayers.resetTransform(p, copy.id).project()
        assertEquals(right.keyframes, p.clip(right.id)!!.keyframes)
        assertTrue(p.clip(copy.id)!!.keyframes.isEmpty())
    }

    @Test
    fun aLockedTrackRefusesPictureChanges() {
        val locked = EditorFineEdits.setLocked(base, "V1", true).project()
        refused(EditorLayers.setTransform(locked, "c1", ClipTransform(scale = 2f), 0L))
        refused(EditorLayers.addKeyframe(locked, "c1", 0L))
        refused(EditorLayers.resetTransform(EditorLayers.setTransform(base, "c1", ClipTransform(scale = 2f), 0L).project().let { EditorFineEdits.setLocked(it, "V1", true).project() }, "c1"))
    }
}
