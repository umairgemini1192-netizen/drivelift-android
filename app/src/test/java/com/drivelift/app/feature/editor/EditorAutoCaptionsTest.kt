package com.drivelift.app.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for Auto Captions subtitle cue creation and single-Undo restoration. */
class EditorAutoCaptionsTest {
    private val s = EditorTime.SECOND_US

    private fun project(): EditorProject {
        val media = EditorMedia("m1", "content://media/1", "talk.mp4", 12 * s, 10_000L, 1L)
        return EditorProject.startingWith("p1", "talk.mp4", media)
    }

    @Test
    fun splitsLongTranscriptIntoShortTimedCues() {
        val cues = EditorAutoCaptions.splitTranscriptIntoSegments(
            "one two three four five six seven eight nine ten",
            0L,
            10 * s,
            maxWordsPerCue = 5,
        )
        assertEquals(2, cues.size)
        assertEquals(0L, cues[0].startUs)
        assertEquals(5 * s, cues[0].endUs)
        assertEquals("one two three four five", cues[0].text)
        assertEquals("six seven eight nine ten", cues[1].text)
    }

    @Test
    fun applyCaptionsCreatesEditableTitlesInOneUndoStep() {
        val initial = project()
        var session = EditorSession.open(initial)
        val outcome = EditorAutoCaptions.applyCaptions(
            session.history.current,
            listOf(
                CaptionSegment(0L, 3 * s, "Welcome to class"),
                CaptionSegment(3 * s, 6 * s, "Today we review graphs"),
                CaptionSegment(6 * s, 8 * s, "   "),
            ),
        )
        assertTrue(outcome is EditOutcome.Applied)
        session = session.applyOutcome(outcome)
        assertEquals(2, session.project.titles.size)
        assertEquals("Welcome to class", session.project.titles[0].text)

        session = session.undo()
        assertTrue(session.project.titles.isEmpty())
    }
}
