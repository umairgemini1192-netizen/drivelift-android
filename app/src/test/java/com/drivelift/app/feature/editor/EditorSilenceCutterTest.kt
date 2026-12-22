package com.drivelift.app.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for audio-level silence detection and single-Undo removal. */
class EditorSilenceCutterTest {
    private val s = EditorTime.SECOND_US

    private fun project(durationSec: Long = 10L): EditorProject {
        val media = EditorMedia("m1", "content://media/1", "class.mp4", durationSec * s, 10_000L, 1L)
        return EditorProject.startingWith("p1", "class.mp4", media)
    }

    @Test
    fun detectsSilenceWithPaddingAndMinDuration() {
        val step = EditorSilenceCutter.WINDOW_US
        val windows = (0 until 200).map { i ->
            val t = i * step
            // Speech 0..3s, silence 3..5s (2s), speech 5..7s, brief pause 7..7.3s (ignored), speech 7.3..10s
            val db = when {
                t in (3 * s) until (5 * s) -> -50.0
                t in (7 * s) until (7 * s + 300_000L) -> -50.0
                else -> -12.0
            }
            t to db
        }
        val ranges = EditorSilenceCutter.computeSilentRanges(windows, 10 * s)
        assertEquals(1, ranges.size)
        assertEquals(3 * s + EditorSilenceCutter.DEFAULT_PADDING_US, ranges[0].startUs)
        assertEquals(5 * s - EditorSilenceCutter.DEFAULT_PADDING_US, ranges[0].endUs)
    }

    @Test
    fun removeSilentRangesIsSingleUndoStepRestoringOriginal() {
        val initial = project(10L)
        var session = EditorSession.open(initial)
        val outcome = EditorSilenceCutter.removeSilentRanges(
            session.history.current,
            listOf(TimeRange(2 * s, 4 * s), TimeRange(6 * s, 7 * s)),
        )
        assertTrue(outcome is EditOutcome.Applied)
        session = session.applyOutcome(outcome)
        assertEquals(7 * s, session.project.durationUs)

        session = session.undo()
        assertEquals(initial.durationUs, session.project.durationUs)
        assertEquals(initial.mainTrack.clips, session.project.mainTrack.clips)
    }

    @Test
    fun refusesDeletingEntireClipWhenAllSilent() {
        val initial = project(5L)
        val outcome = EditorSilenceCutter.removeSilentRanges(initial, listOf(TimeRange(0L, 5 * s)))
        assertTrue(outcome is EditOutcome.Refused)
    }
}
