package com.drivelift.app.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stage 2: the brief's first workflow (§2) through the editor screen's own state, as the buttons
 * drive it, plus the clip exporter's pieces (owner, 20 December 2026: "there should be a clip
 * exporter as well").
 */
class EditorSessionTest {
    private val s = EditorTime.SECOND_US
    private val media = EditorMedia("m1", "content://media/1", "drive.mp4", 30 * s, 1_000L, 5L)
    private val project = EditorProject.startingWith("p1", "drive.mp4", media)

    private fun EditorSession.sourceAt(seconds: Double): Long? = project.mainAt((seconds * s).toLong())?.second

    /** Steps 1 to 3: mark 00:05 to 00:12 with the handles and copy it. */
    private fun markedAndCopied(): EditorSession {
        var e = EditorSession.open(project)
        e = e.chooseTool(EditorTool.MARK)
        assertEquals(TimeRange(0L, 30 * s), e.project.mark)
        e = e.setMarkEdge(EditorHandle.IN, 5 * s).setMarkEdge(EditorHandle.OUT, 12 * s)
        assertEquals("In 00:05 · Out 00:12 · Duration 7s", e.rangeSummary())
        e = e.copyNow()
        assertEquals("Copied 7s", e.message)
        assertEquals(30 * s, e.project.durationUs)
        return e
    }

    @Test
    fun theFirstWorkflowInsertsUndoesOverwritesAndTrimsOnlyThePaste() {
        var e = markedAndCopied()
        // Step 3-4: scrub to 00:20 and paste insert: 37 s, the copy selected, the playhead at its end.
        e = e.seek(20 * s).pasteInsert()
        assertEquals(37 * s, e.project.durationUs)
        assertEquals(5 * s, e.sourceAt(20.0))
        assertEquals(20 * s, e.sourceAt(27.0))
        assertEquals(27 * s, e.project.playheadUs)
        // Step 5: undo once, the exact 30 s arrangement; then overwrite at 00:20 keeps 30 s.
        e = e.undo()
        assertEquals(30 * s, e.project.durationUs)
        assertEquals(1, e.project.mainTrack.clips.size)
        e = e.seek(20 * s).pasteOverwrite()
        assertEquals(30 * s, e.project.durationUs)
        assertEquals(27 * s, e.sourceAt(27.0))
        // Step 6: trim the pasted clip by one second at its Out.
        val pasted = e.selectedClip!!
        e = e.chooseTool(EditorTool.TRIM).chooseHandle(EditorHandle.OUT).step(seconds = -1)
        assertEquals(11 * s, e.project.clip(pasted.id)!!.sourceOutUs)
        assertEquals(29 * s, e.project.durationUs)
        // The earlier occurrence, the clipboard and the source are unchanged.
        assertEquals(5 * s, e.sourceAt(5.0))
        assertEquals(12 * s, e.sourceAt(12.0))
        assertEquals(7 * s, e.clipboard!!.durationUs)
        assertEquals(media, e.project.mediaById("m1"))
        // Undo and redo the trim.
        e = e.undo()
        assertEquals(30 * s, e.project.durationUs)
        e = e.redo()
        assertEquals(29 * s, e.project.durationUs)
    }

    @Test
    fun aTrimDragShowsLiveAndBecomesOneUndoStepOnRelease() {
        var e = EditorSession.open(project).chooseTool(EditorTool.TRIM).chooseHandle(EditorHandle.IN)
        val before = e.history
        e = e.dragTrim(EditorHandle.IN, 2 * s).dragTrim(EditorHandle.IN, 4 * s)
        assertEquals(26 * s, e.project.durationUs)
        assertEquals(before, e.history)
        e = e.releaseTrim()
        assertNull(e.pending)
        assertEquals(26 * s, e.project.durationUs)
        e = e.undo()
        assertEquals(30 * s, e.project.durationUs)
        // A cancelled drag leaves everything as it was.
        val cancelled = EditorSession.open(project).chooseTool(EditorTool.TRIM).dragTrim(EditorHandle.OUT, 20 * s).cancelTrim()
        assertEquals(30 * s, cancelled.project.durationUs)
        assertFalse(cancelled.history.canUndo)
    }

    @Test
    fun stepsMoveTheActiveHandleKeepingTheFraction() {
        var e = EditorSession.open(project).chooseTool(EditorTool.MARK).setMarkEdge(EditorHandle.IN, 5_250_000L)
        e = e.chooseHandle(EditorHandle.IN).step(seconds = 1)
        assertEquals(6_250_000L, e.project.mark!!.startUs)
        e = e.step(frames = 1)
        assertEquals(6_283_333L, e.project.mark!!.startUs)
        // A handle never passes the other end.
        e = e.setMarkEdge(EditorHandle.IN, 40 * s)
        assertTrue(e.project.mark!!.startUs < e.project.mark!!.endUs)
        // Marking changes nothing in the timeline and adds no undo step.
        assertFalse(e.history.canUndo)
    }

    @Test
    fun aReviewOrABRangeOpensAsTheMarkWithTheWholeVideoKept() {
        val e = EditorSession.open(project, TimeRange(5 * s, 12 * s))
        assertEquals(EditorTool.MARK, e.tool)
        assertEquals(TimeRange(5 * s, 12 * s), e.project.mark)
        assertEquals(30 * s, e.project.durationUs)
    }

    @Test
    fun cutMovesTheRangeToTheClipboardAndARefusedCopyKeepsTheOldOne() {
        var e = markedAndCopied()
        val old = e.clipboard
        e = e.cut()
        assertEquals("Cut 7s", e.message)
        assertEquals(23 * s, e.project.durationUs)
        assertEquals(12 * s, e.sourceAt(5.0))
        assertEquals(old, e.clipboard)
        // Nothing selected and no mark: the copy is refused and the clipboard stays.
        val empty = EditorSession(EditorHistory(project.copy(playheadUs = 30 * s)), clipboard = old)
        val refused = empty.copyNow()
        assertEquals(old, refused.clipboard)
        assertEquals("Select a clip or mark a range first.", refused.message)
    }

    @Test
    fun trimRollSlipSlideHaveHintsAndInOutPreviewTargets() {
        val hints = TrimMode.entries.map { it.hint() }
        assertTrue(hints.all { it.isNotBlank() && !it.contains("\u2014") })
        assertEquals(4, hints.distinct().size)

        var session = EditorSession.open(project).seek(10 * s).split().seek(20 * s).split().seek(15 * s).selectAt(15 * s)
        val middle = session.selectedClip!!
        // Trim drag previews In & Out on the middle clip.
        val trimmed = session.chooseTrimMode(TrimMode.TRIM).dragFineEdit(middle.id, EditorHandle.IN, s)
        assertEquals("In", trimmed.fineEditPreviewFrames()!!.leftLabel)
        assertEquals("Out", trimmed.fineEditPreviewFrames()!!.rightLabel)
        assertEquals(11 * s, trimmed.fineEditPreviewFrames()!!.leftSourceUs)
        assertEquals(middle.startUs, trimmed.releaseTrim().undo().selectedClip!!.startUs)

        // Roll drag previews outgoing left Out and incoming right In.
        val rolled = session.chooseTrimMode(TrimMode.ROLL).dragFineEdit(middle.id, EditorHandle.OUT, s)
        assertEquals("Out", rolled.fineEditPreviewFrames()!!.leftLabel)
        assertEquals("In", rolled.fineEditPreviewFrames()!!.rightLabel)
        assertEquals(21 * s, rolled.fineEditPreviewFrames()!!.rightSourceUs)

        // Slip drag shifts source In & Out without moving timeline start.
        val slipped = session.chooseTrimMode(TrimMode.SLIP).dragFineEdit(middle.id, EditorHandle.IN, s)
        assertEquals(11 * s, slipped.fineEditPreviewFrames()!!.leftSourceUs)
        assertEquals(10 * s, slipped.selectedClip!!.startUs)

        // Slide drag previews previous clip Out and next clip In.
        val slid = session.chooseTrimMode(TrimMode.SLIDE).dragFineEdit(middle.id, EditorHandle.IN, s)
        assertEquals("Prev Out", slid.fineEditPreviewFrames()!!.leftLabel)
        assertEquals("Next In", slid.fineEditPreviewFrames()!!.rightLabel)
    }

    @Test
    fun aMarkKeptFromBeforeAShorterTimelineStaysInsideIt() {
        // Codex P1 on 62b4b87: mark 25-30, trim the clip to 20 s, then move Out: no crash.
        var e = EditorSession.open(project).chooseTool(EditorTool.MARK)
            .setMarkEdge(EditorHandle.IN, 25 * s)
        e = e.chooseTool(EditorTool.TRIM).chooseHandle(EditorHandle.OUT).setTrim(EditorHandle.OUT, 20 * s)
        assertEquals(20 * s, e.project.durationUs)
        // The mark lay wholly past the new end, so it is gone; marking starts afresh.
        assertNull(e.project.mark)
        e = e.chooseTool(EditorTool.MARK).setMarkEdge(EditorHandle.OUT, 15 * s)
        assertEquals(TimeRange(0L, 15 * s), e.project.mark)
        // A mark that runs past a new end is cut back to it.
        var f = EditorSession.open(project).chooseTool(EditorTool.MARK).setMarkEdge(EditorHandle.IN, 10 * s)
        f = f.chooseTool(EditorTool.TRIM).setTrim(EditorHandle.OUT, 20 * s)
        assertEquals(TimeRange(10 * s, 20 * s), f.project.mark)
        assertEquals(TimeRange(10 * s, 20 * s), fitMark(TimeRange(10 * s, 30 * s), 20 * s))
        assertNull(fitMark(TimeRange(25 * s, 30 * s), 20 * s))
    }

    @Test
    fun theTimelineNeverEndsEmpty() {
        val e = EditorSession.open(project).selectAt(s).delete()
        assertEquals("The timeline needs at least one clip.", e.message)
        assertEquals(30 * s, e.project.durationUs)
        assertFalse(e.history.canUndo)
    }

    @Test
    fun splitAtTheSameCutTwiceSaysSo() {
        var e = EditorSession.open(project).seek(10 * s).split()
        assertEquals(2, e.project.mainTrack.clips.size)
        e = e.split()
        assertEquals("The playhead is on a cut already.", e.message)
        assertEquals(2, e.project.mainTrack.clips.size)
    }

    @Test
    fun theClipExporterRendersOnlyTheSelectionAndTheWholeExportEverything() {
        var e = markedAndCopied().seek(20 * s).pasteInsert()
        val whole = e.exportPieces(selectionOnly = false)!!
        assertEquals(37 * s, whole.sumOf { it.durationUs })
        assertEquals(listOf(0L to 20 * s, 5 * s to 12 * s, 20 * s to 30 * s), whole.map { it.startUs to it.endUs })
        // The pasted clip is selected: exporting the selection is just that clip.
        val part = e.exportPieces(selectionOnly = true)!!
        assertEquals(listOf(ExportPiece("content://media/1", 5 * s, 12 * s)), part)
        // A marked range across a cut: both parts, in order.
        e = e.chooseTool(EditorTool.MARK).setMarkEdge(EditorHandle.OUT, 22 * s).setMarkEdge(EditorHandle.IN, 18 * s)
        val across = e.exportPieces(selectionOnly = true)!!
        assertEquals(listOf(18 * s to 20 * s, 5 * s to 7 * s), across.map { it.startUs to it.endUs })
    }

    @Test
    fun duplicatePlacesTheCopyAfterTheClipUnderThePlayhead() {
        val e = EditorSession.open(project).seek(10 * s).split().selectAt(5 * s).duplicate()
        assertEquals(40 * s, e.project.durationUs)
        assertEquals(0L, e.sourceAt(10.0))
        assertEquals(10 * s, e.sourceAt(20.0))
    }

    @Test
    fun thePlayheadStaysInsideATimelineThatAnEditShortened() {
        var e = EditorSession.open(project).seek(25 * s)
        e = e.selectAt(5 * s).chooseTool(EditorTool.TRIM).setTrim(EditorHandle.OUT, 10 * s)
        assertEquals(10 * s, e.project.durationUs)
        assertTrue(e.project.playheadUs <= e.project.durationUs)
    }

    @Test
    fun markFrameStepsFollowTheSourcesRealFrameTimes() {
        // An irregular source: frames at 0, 40 ms, 100 ms, 110 ms and every 33 ms from 200 ms.
        val times = (longArrayOf(0L, 40_000L, 100_000L, 110_000L) + LongArray(800) { 200_000L + it * 33_333L })
        var e = EditorSession.open(project).chooseTool(EditorTool.MARK).chooseHandle(EditorHandle.IN)
        e = e.setMarkEdge(EditorHandle.IN, 40_000L)
        e = e.step(frames = 1, frameIndex = mapOf("m1" to times))
        assertEquals(100_000L, e.project.mark!!.startUs)
        e = e.step(frames = 1, frameIndex = mapOf("m1" to times))
        assertEquals(110_000L, e.project.mark!!.startUs)
        e = e.step(frames = -1, frameIndex = mapOf("m1" to times))
        assertEquals(100_000L, e.project.mark!!.startUs)
        // Without frame times it falls back to the nominal frame length.
        e = e.step(frames = 1)
        assertEquals(100_000L + media.frameUs, e.project.mark!!.startUs)
    }

    /** Three clips cut from the 30 s source: 0-10, 10-20, 20-30 s, the middle one selected. */
    private fun threeClips(): EditorSession {
        var e = EditorSession.open(project).seek(10 * s).split().seek(20 * s).split()
        e = e.selectAt(15 * s)
        assertEquals(3, e.project.mainTrack.clips.size)
        return e.chooseTool(EditorTool.TRIM)
    }

    @Test
    fun rollSlipAndSlideKeepTheTimelineLength() {
        var e = threeClips().chooseTrimMode(TrimMode.ROLL).chooseHandle(EditorHandle.OUT)
        assertEquals(20 * s, e.handleTime())
        e = e.step(seconds = 1)
        assertEquals(30 * s, e.project.durationUs)
        assertEquals(21 * s, e.selectedClip!!.endUs)
        assertTrue(e.rangeSummary()!!.startsWith("Roll · cut at 00:21"))
        e = e.undo().chooseTrimMode(TrimMode.SLIDE).step(seconds = -2)
        assertEquals(8 * s, e.selectedClip!!.startUs)
        assertEquals(10 * s, e.selectedClip!!.sourceInUs)
        assertEquals(30 * s, e.project.durationUs)
        // Slip needs room in the source: this clip already shows its own 10-20 s, so it moves.
        e = e.undo().chooseTrimMode(TrimMode.SLIP).step(seconds = 2)
        assertEquals(12 * s, e.selectedClip!!.sourceInUs)
        assertEquals(10 * s, e.selectedClip!!.startUs)
        // A typed time works the same way: Slide to start at 11 s.
        e = e.undo().chooseTrimMode(TrimMode.SLIDE).setHandleTime(11 * s)
        assertEquals(11 * s, e.selectedClip!!.startUs)
    }

    @Test
    fun liftLeavesAGapThatExportsAsBlack() {
        var e = threeClips().chooseTool(EditorTool.NONE).lift()
        assertEquals(30 * s, e.project.durationUs)
        assertEquals(null, e.project.mainAt(15 * s))
        val pieces = e.exportPieces(selectionOnly = false)!!
        assertEquals(3, pieces.size)
        assertTrue(pieces[1].isGap)
        assertEquals(10 * s, pieces[1].durationUs)
        assertEquals(20 * s, pieces[2].startUs)
    }

    @Test
    fun groupsMarkersLockAndSnapping() {
        var e = threeClips().chooseTool(EditorTool.NONE).selectAt(5 * s).selectAt(25 * s, add = true)
        assertEquals(2, e.project.selectedClipIds.size)
        e = e.group().selectAt(5 * s)
        assertEquals(2, e.project.selectedClipIds.size)
        e = e.ungroup().selectAt(5 * s)
        assertEquals(1, e.project.selectedClipIds.size)
        e = e.seek(12 * s).addMarker().seek(3 * s).addMarker()
        assertEquals("There is a marker here already.", e.addMarker().message)
        e = e.seek(0L).jumpMarker(forward = true)
        assertEquals(3 * s, e.project.playheadUs)
        e = e.jumpMarker(forward = true)
        assertEquals(12 * s, e.project.playheadUs)
        e = e.removeMarkerHere()
        assertEquals(listOf(3 * s), e.project.markers.map { it.timeUs })
        // A dragged mark edge snaps to the cut at 10 s, unless snapping is off.
        e = e.chooseTool(EditorTool.MARK).dragMarkEdge(EditorHandle.OUT, 10 * s + 150_000L, s / 2)
        assertEquals(10 * s, e.project.mark!!.endUs)
        // A slow drag away from every target follows the finger: the edge doesn't snap to itself.
        val slow = e.dragMarkEdge(EditorHandle.OUT, 13 * s, s / 2).dragMarkEdge(EditorHandle.OUT, 13 * s + 200_000L, s / 2)
        assertEquals(13 * s + 200_000L, slow.project.mark!!.endUs)
        e = e.toggleSnapping().dragMarkEdge(EditorHandle.OUT, 10 * s + 150_000L, s / 2)
        assertEquals(10 * s + 150_000L, e.project.mark!!.endUs)
        e = e.toggleLock().chooseTool(EditorTool.NONE).seek(5 * s).split()
        assertEquals("Track V1 is locked. Unlock it to change it.", e.message)
    }

    @Test
    fun thePreviewPlaysAGapAsAMutedStandInOfTheRightLength() {
        val e = threeClips().chooseTool(EditorTool.NONE).lift()
        val slots = EditorPlayback.slots(e.project)
        assertEquals(listOf(false, true, false), slots.map { it.isGap })
        assertEquals(10 * s, slots[1].durationUs)
        assertEquals(1 to 2_000L, EditorPlayback.locate(slots, 12 * s))
        assertEquals(12 * s, EditorPlayback.sequenceTime(slots, slots[1].itemId, 2_000L))
        assertEquals(25 * s, EditorPlayback.sequenceTime(slots, slots[2].itemId, 5_000L))
        // A gap longer than the filler video is split into stand-ins no longer than it.
        val short = e.project.copy(media = e.project.media.map { it.copy(durationUs = 4 * s) })
        val clipped = short.withTrack(short.mainTrack.copy(clips = short.mainTrack.clips.map { it.copy(sourceInUs = 0L, sourceOutUs = minOf(it.sourceOutUs - it.sourceInUs, 4 * s)) }))
        assertTrue(EditorPlayback.slots(clipped).filter { it.isGap }.all { it.durationUs <= 4 * s })
    }

    @Test
    fun rollAndSlideFrameStepsUseRealFrameTimes() {
        // Frames 40 ms apart around the 20 s cut, where the nominal frame is 33 ms.
        val times = LongArray(1500) { it * 40_000L }
        val index = mapOf("m1" to times)
        var e = threeClips().chooseTrimMode(TrimMode.ROLL).chooseHandle(EditorHandle.OUT)
        e = e.step(frames = 1, frameIndex = index)
        assertEquals(20 * s + 40_000L, e.selectedClip!!.endUs)
        e = e.undo().chooseTrimMode(TrimMode.SLIDE).step(frames = -1, frameIndex = index)
        assertEquals(10 * s - 40_000L, e.selectedClip!!.startUs)
        // Without frame times the nominal frame is used.
        e = e.undo().chooseTrimMode(TrimMode.ROLL).chooseHandle(EditorHandle.OUT).step(frames = 1)
        assertEquals(20 * s + media.frameUs, e.selectedClip!!.endUs)
    }

    @Test
    fun pictureInPictureAndAKeyframedZoomFromTheButtons() {
        var e = EditorSession.open(project).chooseTool(EditorTool.MARK)
            .setMarkEdge(EditorHandle.IN, 5 * s).setMarkEdge(EditorHandle.OUT, 12 * s).copyNow()
        e = e.seek(20 * s).pastePicture()
        assertEquals(listOf("V1", "V2"), e.project.tracks.map { it.id })
        assertEquals(30 * s, e.project.mainTrack.endUs)
        val pip = e.project.track("V2")!!.clips.single()
        assertEquals(setOf(pip.id), e.project.selectedClipIds)
        // One undo takes the whole paste (layer and clip) back.
        assertEquals(listOf("V1"), e.undo().project.tracks.map { it.id })
        e = e.chooseTool(EditorTool.PICTURE)
        assertEquals("Scale 50% · Move 22%, 22% · Turn 0° · Opacity 100%", e.rangeSummary())
        e = e.nudge(PictureNudge.SCALE, 1).nudge(PictureNudge.TURN, -90).nudge(PictureNudge.OPACITY, -2)
        assertEquals("Scale 60% · Move 22%, 22% · Turn -90° · Opacity 80%", e.rangeSummary())
        // Animate: a keyframe at 20 s, then a bigger picture at 25 s.
        e = e.seek(20 * s).addKeyframeHere().seek(25 * s).nudge(PictureNudge.SCALE, 4)
        assertEquals(2, e.selectedClip!!.keyframes.size)
        assertEquals("Scale 80% · Move 22%, 22% · Turn -90° · Opacity 80% · 2 keyframes", e.seek(22_500_000L).rangeSummary())
        e = e.resetPicture()
        assertEquals("Scale 100% · Move 0%, 0% · Turn 0° · Opacity 100%", e.rangeSummary())
        assertEquals("There is no empty picture layer.", e.removeEmptyLayer().message)
    }

    @Test
    fun aWholeExportWithLayersLinesThemUpInTime() {
        var e = EditorSession.open(project)
        assertEquals(null, ExportLayerPlan.of(e.project))
        e = e.chooseTool(EditorTool.MARK).setMarkEdge(EditorHandle.IN, 5 * s).setMarkEdge(EditorHandle.OUT, 12 * s).copyNow()
        e = e.seek(20 * s).pastePicture()
        val plan = ExportLayerPlan.of(e.project)!!
        // The layer runs the whole timeline: a gap, the 7 s clip, then a gap to 30 s.
        assertEquals(listOf(listOf(true, false, true)), plan.layers.map { l -> l.map { it.isGap } })
        assertEquals(20 * s, plan.layers.single().first().durationUs)
        assertEquals(3 * s, plan.layers.single().last().durationUs)
        assertEquals(1, plan.main.size)
        // Input 0 is the layer, input 1 the main strip; the layer is hidden where it has no clip.
        assertEquals(EditorLayers.PIP, plan.pictureAt(0, 21 * s))
        assertEquals(ExportLayerPlan.HIDDEN, plan.pictureAt(0, 5 * s))
        assertEquals(ExportLayerPlan.HIDDEN, plan.pictureAt(0, 28 * s))
        assertEquals(ClipTransform.NONE, plan.pictureAt(1, 21 * s))
    }

    @Test
    fun aPictureStaysOnTheFrameAndALongLayerPlaysToTheEnd() {
        var e = EditorSession.open(project).chooseTool(EditorTool.MARK)
            .setMarkEdge(EditorHandle.IN, 0L).setMarkEdge(EditorHandle.OUT, 30 * s).copyNow()
        e = e.seek(10 * s).pastePicture().chooseTool(EditorTool.PICTURE)
        // The centre stops at the frame's edge however far it is nudged (Media3 takes no more).
        e = e.nudge(PictureNudge.MOVE_X, 40).nudge(PictureNudge.MOVE_Y, -40)
        assertEquals("Scale 50% · Move 50%, -50% · Turn 0° · Opacity 100%", e.rangeSummary())
        // The pasted 30 s layer ends at 40 s; the preview plays black under it after the main strip.
        assertEquals(40 * s, e.project.durationUs)
        val slots = EditorPlayback.slots(e.project)
        assertEquals(40 * s, slots.last().endUs)
        assertEquals(true, slots.last().isGap)
        assertEquals(30 * s, slots.last().startUs)
    }

    @Test
    fun pictureInPicturePastesOntoTheSelectedClipsLayer() {
        var e = EditorSession.open(project).chooseTool(EditorTool.MARK)
            .setMarkEdge(EditorHandle.IN, 5 * s).setMarkEdge(EditorHandle.OUT, 8 * s).copyNow()
        e = e.seek(2 * s).pastePicture()
        val onV2 = e.project.track("V2")!!.clips.single()
        e = e.addLayer()
        assertEquals("V3", e.project.targetTrackId)
        // Selecting the V2 clip sends the next paste to V2, not to the newer V3.
        e = e.selectAt(3 * s, add = false, trackId = "V2")
        assertEquals(setOf(onV2.id), e.project.selectedClipIds)
        e = e.seek(20 * s).pastePicture()
        assertEquals(2, e.project.track("V2")!!.clips.size)
        assertEquals(0, e.project.track("V3")!!.clips.size)
    }

    @Test
    fun splitCutsTheSelectedPictureLayer() {
        var e = EditorSession.open(project).chooseTool(EditorTool.MARK)
            .setMarkEdge(EditorHandle.IN, 5 * s).setMarkEdge(EditorHandle.OUT, 12 * s).copyNow()
        e = e.seek(20 * s).pastePicture().chooseTool(EditorTool.NONE)
        e = e.selectAt(22 * s, add = false, trackId = "V2").seek(23 * s).split()
        assertEquals(2, e.project.track("V2")!!.clips.size)
        assertEquals(1, e.project.mainTrack.clips.size)
        // With nothing selected, Split cuts the main strip as before.
        e = e.selectAt(1 * s, add = false, trackId = "V2").seek(10 * s).split()
        assertEquals(2, e.project.mainTrack.clips.size)
    }

    @Test
    fun onlyPictureLayersLeftStillExportAndPlay() {
        var e = EditorSession.open(project).chooseTool(EditorTool.MARK)
            .setMarkEdge(EditorHandle.IN, 5 * s).setMarkEdge(EditorHandle.OUT, 12 * s).copyNow()
        e = e.seek(20 * s).pastePicture()
        // The screen keeps one clip on the main strip, so lifting the last one is refused ...
        assertEquals("The timeline needs at least one clip.", e.chooseTool(EditorTool.NONE).selectAt(1 * s).lift().message)
        // ... but a project with only picture layers left (an older draft, say) still exports and plays.
        val layersOnly = e.project.withTrack(e.project.mainTrack.copy(clips = emptyList()))
        e = EditorSession(EditorHistory(layersOnly))
        assertEquals(listOf(ExportPiece(null, 0L, 27 * s)), e.exportPieces(selectionOnly = false))
        val plan = ExportLayerPlan.of(e.project)!!
        assertEquals(listOf(ExportPiece(null, 0L, 27 * s)), plan.main)
        // The preview plays black, as long as the timeline.
        val slots = EditorPlayback.slots(e.project)
        assertEquals(true, slots.all { it.isGap })
        assertEquals(27 * s, slots.last().endUs)
    }

    @Test
    fun startHereEndHereDeleteAndUndo() {
        var e = EditorSession.open(project)
        // Refused at invalid boundaries.
        assertEquals(
            "Move the playhead before the end before tapping Start here.",
            e.seek(30 * s).setRangeStartHere().message,
        )
        assertEquals(
            "Move the playhead past the start before tapping End here.",
            e.seek(0L).setRangeEndHere().message,
        )
        // Set range 00:05 to 00:12, delete closes gap, undo restores.
        e = e.seek(5 * s).setRangeStartHere().seek(12 * s).setRangeEndHere()
        assertTrue(e.hasActiveRange)
        assertEquals(TimeRange(5 * s, 12 * s), e.project.mark)
        assertEquals("Range 00:05 to 00:12 · 7s", e.activeRangeLabel())
        e = e.delete()
        assertEquals(23 * s, e.project.durationUs)
        assertFalse(e.hasActiveRange)
        e = e.undo()
        assertEquals(30 * s, e.project.durationUs)
        // After undo, tool is NONE so the restored mark is not shown as an active range.
        assertFalse(e.hasActiveRange)
        // Clearing an active range removes it cleanly.
        e = e.seek(4 * s).setRangeStartHere().clearMark()
        assertFalse(e.hasActiveRange)
        assertNull(e.project.mark)
        // Delete with nothing selected and no range gives the plain Start here / End here hint.
        assertEquals(
            "Tap a clip or set a range with Start here and End here first.",
            EditorSession.open(project).delete().message,
        )
    }

    @Test
    fun directClipTrimDragCommitsOneUndoStep() {
        var e = EditorSession.open(project)
        assertEquals("c1", e.activeClip?.id)
        e = e.dragClipTrim("c1", EditorHandle.IN, 3 * s)
        assertEquals(27 * s, e.project.durationUs)
        assertFalse(e.history.canUndo)
        assertEquals("Start 00:03 · End 00:30 · Duration 27s", e.activeTrimPreviewLabel())
        // Each drag on the phone ends with a release; the release makes the drag one undo step.
        e = e.releaseTrim()
        assertTrue(e.history.canUndo)
        assertNull(e.pending)
        e = e.dragClipTrim("c1", EditorHandle.OUT, 20 * s)
        assertEquals(17 * s, e.project.durationUs)
        e = e.releaseTrim()
        assertNull(e.pending)
        assertEquals(17 * s, e.project.durationUs)
        e = e.undo()
        assertEquals(27 * s, e.project.durationUs)
        e = e.undo()
        assertEquals(30 * s, e.project.durationUs)
    }

    @Test
    fun sliderPreviewsCommitAsSingleUndoSteps() {
        var e = EditorSession.open(project)
        e = e.previewSpeed(50)
        assertEquals(60 * s, e.project.durationUs)
        assertFalse(e.history.canUndo)
        e = e.commitPreview("Speed")
        assertTrue(e.history.canUndo)
        assertNull(e.pending)
        assertEquals(60 * s, e.project.durationUs)
        e = e.undo()
        assertEquals(30 * s, e.project.durationUs)

        e = e.previewColor(ClipColor(brightness = 0.2f, contrast = 0.1f, saturation = -0.1f))
        assertEquals(0.2f, e.activeClip!!.color.brightness, 1e-4f)
        assertFalse(e.history.canUndo)
        e = e.commitPreview("Color")
        assertTrue(e.history.canUndo)
        assertEquals(0f, e.undo().activeClip!!.color.brightness, 1e-4f)
        e = e.undo()

        e = e.previewTransform(ClipTransform(scale = 1.5f, rotationDeg = 45f)).commitPreview("Transform")
        assertEquals(1.5f, e.activeClip!!.transform.scale, 1e-4f)
        assertEquals(45f, e.activeClip!!.transform.rotationDeg, 1e-4f)
        e = e.undo()
        assertEquals(ClipTransform.NONE, e.activeClip!!.transform)

        e = e.seek(15 * s).split()
        assertEquals(2_000_000L, e.maxDissolveDurationUs())
        assertEquals(0L, e.activeDissolveDurationUs())
        e = e.previewDissolve(1_000_000L).commitPreview("Dissolve")
        assertEquals(1_000_000L, e.activeDissolveDurationUs())
        e = e.previewDissolve(0L).commitPreview("Dissolve")
        assertEquals(0L, e.activeDissolveDurationUs())
    }

    @Test
    fun cancelPreviewAndThreeLevelNavStateTransitions() {
        var e = EditorSession.open(project)
        e = e.previewColor(ClipColor(brightness = 0.4f))
        assertEquals(0.4f, e.activeClip!!.color.brightness, 1e-4f)
        assertFalse(e.history.canUndo)
        e = e.cancelPreview()
        assertNull(e.pending)
        assertEquals(0f, e.activeClip!!.color.brightness, 1e-4f)
        assertFalse(e.history.canUndo)

        // Exact Level 1 category order matching CapCut brief, with the on-device AI tools last.
        assertEquals(
            listOf("Advanced", "Speed", "Color", "Text", "Transitions", "Layers", "AI tools"),
            EditorBarCategory.entries.map { it.label },
        )

        var nav = EditorUiNavState()
        assertEquals(1, nav.level)
        nav = nav.onClipSelected(true)
        assertEquals(2, nav.level)
        assertEquals(EditorBarCategory.LAYERS, nav.category)
        nav = nav.enterSubTool(EditorBarCategory.COLOR, "brightness")
        assertEquals(3, nav.level)
        assertEquals("brightness", nav.subToolId)
        nav = nav.back()
        assertEquals(2, nav.level)
        assertEquals(EditorBarCategory.COLOR, nav.category)
        nav = nav.back()
        assertEquals(1, nav.level)
        assertNull(nav.category)
    }
}
