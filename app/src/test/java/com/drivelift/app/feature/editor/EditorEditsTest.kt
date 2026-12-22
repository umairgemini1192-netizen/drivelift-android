package com.drivelift.app.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stage 1 of the video editor (owner request, 20 December 2026: "an intuitive trimmer for precise,
 * second-by-second cuts and the ability to copy and paste clips directly on the timeline").
 * The brief's first workflow and fixtures ED-01 to ED-04, on the pure project model.
 */
class EditorEditsTest {

    private val s = EditorTime.SECOND_US
    private val media = EditorMedia("m1", "content://media/1", "drive.mp4", 30 * s, 1_000L, 5L)
    private val start = EditorProject.startingWith("p1", "Drive", media)
    private val v1 = EditorProject.MAIN_TRACK_ID

    private fun EditOutcome.project(): EditorProject = (this as EditOutcome.Applied).project

    /** The source time shown at each sequence time, or null in a gap. */
    private fun EditorProject.sourceAt(seconds: Double): Long? = mainAt((seconds * s).toLong())?.second

    private fun copied(project: EditorProject = start): EditorClipboard =
        EditorEdits.copyRange(project, v1, TimeRange(5 * s, 12 * s)).getOrThrow()

    // --- ED-01: the first workflow --------------------------------------------------------------

    @Test
    fun copyingARangeLeavesTheTimelineAsItWasAndHoldsSevenSeconds() {
        val clipboard = copied()
        assertEquals(7 * s, clipboard.durationUs)
        assertEquals(listOf(EditorClipboard.Entry("m1", 0L, 5 * s, 12 * s, 100)), clipboard.entries)
        assertEquals(30 * s, start.durationUs)
        assertEquals("7s", EditorTime.formatDuration(clipboard.durationUs))
    }

    @Test
    fun pasteInsertAtTwentySecondsGivesThirtySevenAndMovesTheRestLater() {
        val pasted = EditorEdits.pasteInsert(start, copied(), v1, 20 * s).project()
        assertEquals(37 * s, pasted.durationUs)
        // Just before the paste: the original at 19.999 s.
        assertEquals(19_999_000L, pasted.mainAt(19_999_000L)!!.second)
        // At 20 s: the copied 00:05; at 26.999 s: the copy's last moment, source 11.999 s.
        assertEquals(5 * s, pasted.sourceAt(20.0))
        assertEquals(11_999_000L, pasted.mainAt(26_999_000L)!!.second)
        // At 27 s: the original continues from 20 s.
        assertEquals(20 * s, pasted.sourceAt(27.0))
        assertEquals(29 * s, pasted.sourceAt(36.0))
        // The pasted part is selected and the playhead is at its end.
        val selected = pasted.selectedClipIds.single()
        assertEquals(20 * s, pasted.clip(selected)!!.startUs)
        assertEquals(27 * s, pasted.playheadUs)
    }

    @Test
    fun undoRestoresTheExactThirtySecondArrangement() {
        var history = EditorHistory(start)
        history = history.commit(EditorEdits.pasteInsert(history.current, copied(), v1, 20 * s))
        assertEquals(37 * s, history.current.durationUs)
        history = history.undo()
        assertEquals(start, history.current)
        assertTrue(history.canRedo)
    }

    @Test
    fun pasteOverwriteAtTwentySecondsKeepsThirtyAndTheTail() {
        val pasted = EditorEdits.pasteOverwrite(start, copied(), v1, 20 * s).project()
        assertEquals(30 * s, pasted.durationUs)
        assertEquals(19_999_000L, pasted.mainAt(19_999_000L)!!.second)
        assertEquals(5 * s, pasted.sourceAt(20.0))
        // The original 27-30 s tail stays where it was.
        assertEquals(27 * s, pasted.sourceAt(27.0))
        assertEquals(29_500_000L, pasted.sourceAt(29.5))
    }

    @Test
    fun overwritePastTheEndGrowsOnlyByTheOverflow() {
        val pasted = EditorEdits.pasteOverwrite(start, copied(), v1, 26 * s).project()
        assertEquals(33 * s, pasted.durationUs)
        assertEquals(25 * s, pasted.sourceAt(25.0))
        assertEquals(5 * s, pasted.sourceAt(26.0))
    }

    @Test
    fun trimmingThePastedClipLeavesTheOriginalTheClipboardAndTheFileAlone() {
        val clipboard = copied()
        val pasted = EditorEdits.pasteInsert(start, clipboard, v1, 20 * s).project()
        val copyId = pasted.selectedClipIds.single()
        val copy = pasted.clip(copyId)!!
        val trimmed = EditorEdits.trim(pasted, copyId, newInUs = null, newOutUs = copy.sourceOutUs - s, ripple = true).project()
        assertEquals(36 * s, trimmed.durationUs)
        assertEquals(11 * s, trimmed.clip(copyId)!!.sourceOutUs)
        // The earlier occurrence of 00:05-00:12 inside the first clip is unchanged.
        assertEquals(5 * s, trimmed.sourceAt(5.0))
        assertEquals(12 * s, trimmed.sourceAt(12.0))
        // The clipboard still holds 7 s, the media reference is untouched.
        assertEquals(7 * s, clipboard.durationUs)
        assertEquals(media, trimmed.mediaById("m1"))
        // Later material followed the shorter copy.
        assertEquals(20 * s, trimmed.sourceAt(26.0))
    }

    @Test
    fun repeatedPastesFollowEachOther() {
        val clipboard = copied()
        val once = EditorEdits.pasteInsert(start, clipboard, v1, 20 * s).project()
        val twice = EditorEdits.pasteInsert(once, clipboard, v1, once.playheadUs).project()
        assertEquals(44 * s, twice.durationUs)
        assertEquals(5 * s, twice.sourceAt(27.0))
        assertEquals(20 * s, twice.sourceAt(34.0))
    }

    // --- ED-02: copies across cuts are independent ---------------------------------------------

    @Test
    fun aCopyAcrossTwoCutsKeepsOrderAndOffsetsAndEachPasteIsIndependent() {
        var p = EditorEdits.split(start, v1, 8 * s).project()
        p = EditorEdits.split(p, v1, 10 * s).project()
        assertEquals(3, p.mainTrack.clips.size)
        val clipboard = EditorEdits.copyRange(p, v1, TimeRange(6 * s, 12 * s)).getOrThrow()
        assertEquals(listOf(0L, 2 * s, 4 * s), clipboard.entries.map { it.offsetUs })
        assertEquals(listOf(6 * s, 8 * s, 10 * s), clipboard.entries.map { it.sourceInUs })

        val first = EditorEdits.pasteInsert(p, clipboard, v1, 30 * s).project()
        val firstIds = first.selectedClipIds
        val second = EditorEdits.pasteInsert(first, clipboard, v1, first.playheadUs).project()
        val secondIds = second.selectedClipIds
        assertTrue(firstIds.intersect(secondIds).isEmpty())
        val allIds = second.mainTrack.clips.map { it.id }
        assertEquals(allIds.size, allIds.toSet().size)

        // Edit only the second paste's middle clip.
        val middle = secondIds.map { second.clip(it)!! }.sortedBy { it.startUs }[1]
        val edited = EditorEdits.trim(second, middle.id, middle.sourceInUs + 500_000L, null, ripple = true).project()
        for (id in firstIds) assertEquals(second.clip(id), edited.clip(id))
        assertEquals(6 * s, clipboard.entries[0].sourceInUs)
        assertEquals(3, clipboard.entries.size)
    }

    // --- ED-03: fractions and frames ----------------------------------------------------------

    @Test
    fun secondStepsKeepTheFractionAndStayInsideTheVideo() {
        val t = 5_250_000L
        assertEquals(6_250_000L, EditorTime.stepSeconds(t, 1, 0L, 30 * s))
        assertEquals(4_250_000L, EditorTime.stepSeconds(t, -1, 0L, 30 * s))
        assertEquals(0L, EditorTime.stepSeconds(500_000L, -1, 0L, 30 * s))
    }

    @Test
    fun frameStepsUseTheRealFrameTimesWhenKnown() {
        // Irregular timing: frames at 0, 33, 70, 100, 140 ms.
        val frames = longArrayOf(0L, 33_000L, 70_000L, 100_000L, 140_000L)
        assertEquals(70_000L, EditorTime.stepFrames(33_000L, 1, 33_333L, 0L, s, frames))
        assertEquals(70_000L, EditorTime.stepFrames(50_000L, 1, 33_333L, 0L, s, frames))
        assertEquals(33_000L, EditorTime.stepFrames(50_000L, -1, 33_333L, 0L, s, frames))
        assertEquals(33_000L, EditorTime.stepFrames(70_000L, -1, 33_333L, 0L, s, frames))
        assertEquals(140_000L, EditorTime.stepFrames(100_000L, 5, 33_333L, 0L, s, frames))
        // Without frame times: the average frame length.
        assertEquals(5_283_333L, EditorTime.stepFrames(5_250_000L, 1, 33_333L, 0L, s * 30))
    }

    @Test
    fun aHandleNeverCrossesTheOtherEnd() {
        val clipId = start.mainTrack.clips.single().id
        val tight = EditorEdits.trim(start, clipId, 10 * s, 11 * s, ripple = true).project()
        val refused = EditorEdits.trim(tight, clipId, 11 * s, null, ripple = true)
        assertEquals("Out must come after In.", (refused as EditOutcome.Refused).reason)
        val pastEnd = EditorEdits.trim(start, clipId, null, 31 * s, ripple = true)
        assertTrue(pastEnd is EditOutcome.Refused)
        val beforeStart = EditorEdits.trim(start, clipId, -1L, null, ripple = true)
        assertTrue(beforeStart is EditOutcome.Refused)
    }

    @Test
    fun aTrimToFractionalTimesIsKeptExactly() {
        val clipId = start.mainTrack.clips.single().id
        val trimmed = EditorEdits.trim(start, clipId, 5_250_000L, 12_750_000L, ripple = true).project()
        assertEquals(7_500_000L, trimmed.durationUs)
        assertEquals(5_250_000L, trimmed.sourceAt(0.0))
    }

    // --- ED-04: no-ops and refusals ------------------------------------------------------------

    @Test
    fun splittingOnABoundaryOrPastingNothingChangesNothingAndAddsNoHistory() {
        val split = EditorEdits.split(start, v1, 10 * s).project()
        assertEquals(EditOutcome.NoChange, EditorEdits.split(split, v1, 10 * s))
        assertEquals(EditOutcome.NoChange, EditorEdits.split(start, v1, 0L))
        val history = EditorHistory(start)
        assertEquals(history, history.commit(EditorEdits.split(start, v1, 0L)))
        val empty = EditorEdits.pasteInsert(start, null, v1, 5 * s)
        assertEquals("Nothing is copied yet.", (empty as EditOutcome.Refused).reason)
        assertEquals(history, history.commit(empty))
    }

    @Test
    fun anEmptyOrBackwardRangeIsRefusedAndTheOldClipboardStays() {
        val old = copied()
        var clipboard: EditorClipboard? = old
        val result = EditorEdits.copyRange(start, v1, TimeRange(12 * s, 12 * s))
        assertTrue(result.isFailure)
        result.onSuccess { clipboard = it }
        assertEquals(old, clipboard)
        assertTrue(EditorEdits.copyRange(start, v1, TimeRange(12 * s, 5 * s)).isFailure)
    }

    @Test
    fun aLockedTrackRefusesEveryEditWithoutChangingAnything() {
        val locked = start.withTrack(start.mainTrack.copy(locked = true))
        val clipId = locked.mainTrack.clips.single().id
        val outcomes = listOf(
            EditorEdits.pasteInsert(locked, copied(), v1, 10 * s),
            EditorEdits.pasteOverwrite(locked, copied(), v1, 10 * s),
            EditorEdits.split(locked, v1, 10 * s),
            EditorEdits.trim(locked, clipId, s, null, ripple = true),
            EditorEdits.deleteRange(locked, v1, TimeRange(s, 2 * s), ripple = true),
            EditorEdits.deleteClips(locked, setOf(clipId), ripple = true),
            EditorEdits.duplicate(locked, clipId),
        )
        for (o in outcomes) assertEquals("Track V1 is locked. Unlock it to change it.", (o as EditOutcome.Refused).reason)
    }

    // --- Cut, delete, duplicate ----------------------------------------------------------------

    @Test
    fun rippleDeleteClosesTheGapAndLiftLeavesIt() {
        val range = TimeRange(5 * s, 12 * s)
        val ripple = EditorEdits.deleteRange(start, v1, range, ripple = true).project()
        assertEquals(23 * s, ripple.durationUs)
        assertEquals(12 * s, ripple.sourceAt(5.0))
        val lift = EditorEdits.deleteRange(start, v1, range, ripple = false).project()
        assertEquals(30 * s, lift.durationUs)
        assertNull(lift.mainAt(6 * s))
        assertEquals(12 * s, lift.sourceAt(12.0))
    }

    @Test
    fun rippleDeletingALiftedGapClosesIt() {
        // Codex P2 on 6b8451e: after Lift, ripple delete of the same empty range closes the gap.
        val range = TimeRange(5 * s, 12 * s)
        val lifted = EditorEdits.deleteRange(start, v1, range, ripple = false).project()
        val closed = EditorEdits.deleteRange(lifted, v1, range, ripple = true).project()
        assertEquals(23 * s, closed.durationUs)
        assertEquals(12 * s, closed.sourceAt(5.0))
        // A gap at the very end with nothing after it is nothing to close.
        val tail = EditorEdits.deleteRange(start, v1, TimeRange(25 * s, 30 * s), ripple = false).project()
        assertEquals(EditOutcome.NoChange, EditorEdits.deleteRange(tail, v1, TimeRange(26 * s, 28 * s), ripple = true))
    }

    @Test
    fun cutThenPasteMovesARange() {
        val range = TimeRange(5 * s, 12 * s)
        val clipboard = EditorEdits.copyRange(start, v1, range).getOrThrow()
        val cut = EditorEdits.deleteRange(start, v1, range, ripple = true).project()
        val moved = EditorEdits.pasteInsert(cut, clipboard, v1, 20 * s).project()
        assertEquals(30 * s, moved.durationUs)
        assertEquals(4 * s, moved.sourceAt(4.0))
        assertEquals(12 * s, moved.sourceAt(5.0))
        assertEquals(5 * s, moved.sourceAt(20.0))
        assertEquals(27 * s, moved.sourceAt(27.0))
    }

    @Test
    fun duplicatePutsAFreshCopyRightAfter() {
        val clipId = start.mainTrack.clips.single().id
        val small = EditorEdits.trim(start, clipId, 0L, 4 * s, ripple = true).project()
        val dup = EditorEdits.duplicate(small, clipId).project()
        assertEquals(8 * s, dup.durationUs)
        val copyId = dup.selectedClipIds.single()
        assertNotEquals(clipId, copyId)
        assertEquals(0L, dup.sourceAt(4.0))
    }

    @Test
    fun aTrimWithoutRippleThatWouldCoverTheNextClipIsRefused() {
        val split = EditorEdits.split(start, v1, 10 * s).project()
        val left = split.mainTrack.clips.first()
        val shorter = EditorEdits.trim(split, left.id, null, 8 * s, ripple = false).project()
        assertNull(shorter.mainAt(9 * s))
        assertEquals(10 * s, shorter.sourceAt(10.0))
        val longer = EditorEdits.trim(shorter, left.id, null, 11 * s, ripple = false)
        assertTrue(longer is EditOutcome.Refused)
    }

    @Test
    fun undoAndRedoWalkBackAndForthAndANewEditClearsRedo() {
        var h = EditorHistory(start)
        h = h.commit(EditorEdits.split(h.current, v1, 10 * s))
        val afterSplit = h.current
        h = h.commit(EditorEdits.pasteInsert(h.current, copied(h.current), v1, 20 * s))
        val afterPaste = h.current
        h = h.undo()
        assertEquals(afterSplit, h.current)
        h = h.redo()
        assertEquals(afterPaste, h.current)
        h = h.undo().commit(EditorEdits.split(h.undo().current, v1, 3 * s))
        assertFalse(h.canRedo)
    }

    // --- Typed times ---------------------------------------------------------------------------

    @Test
    fun typedTimesAreReadExactly() {
        assertEquals(5 * s, EditorTime.parse("5"))
        assertEquals(5_250_000L, EditorTime.parse("5.25"))
        assertEquals(5 * s, EditorTime.parse("0:05"))
        assertEquals(12_500_000L, EditorTime.parse("00:12.5"))
        assertEquals(3_723_250_000L, EditorTime.parse("1:02:03.25"))
        assertNull(EditorTime.parse("0:75"))
        assertNull(EditorTime.parse("abc"))
        assertNull(EditorTime.parse("1.2345678"))
        // Codex P2 on 6b8451e: a huge number is refused, not thrown.
        assertNull(EditorTime.parse("99999999999999999999"))
        assertNull(EditorTime.parse("99999999999999999999:00"))
        assertNull(EditorTime.parse("400000"))
        assertEquals("00:05", EditorTime.format(5 * s))
        assertEquals("00:12.5", EditorTime.format(12_500_000L))
        assertEquals("1:02:03.25", EditorTime.format(3_723_250_000L))
        // To the millisecond (owner report, 23 December 2026 PKT).
        assertEquals("00:01.338", EditorTime.format(1_337_991L))
        assertEquals("00:00.104", EditorTime.format(104_166L))
        assertEquals("00:04", EditorTime.format(3_999_800L))
        assertEquals("3.859s", EditorTime.formatDuration(3_858_503L))
    }
}
