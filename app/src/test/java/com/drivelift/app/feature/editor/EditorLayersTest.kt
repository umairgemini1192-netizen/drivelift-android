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
