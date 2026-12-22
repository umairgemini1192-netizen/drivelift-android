package com.drivelift.app.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Unit tests for person-only range filtering, dual-model classification, single Undo, and zero draft persistence. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EditorPersonRangesTest {
    private val s = EditorTime.SECOND_US

    private fun project(durationSec: Long = 10L): EditorProject {
        val media = EditorMedia("m1", "content://media/1", "students.mp4", durationSec * s, 10_000L, 1L)
        return EditorProject.startingWith("p1", "students.mp4", media)
    }

    @Test
    fun unsureFramesCountAsPersonAndPaddingAndMinGapApply() {
        val samples = listOf(
            PersonSample(0L, FramePersonVerdict.PERSON),
            PersonSample(1 * s, FramePersonVerdict.EMPTY),
            PersonSample(2 * s, FramePersonVerdict.EMPTY),
            PersonSample(3 * s, FramePersonVerdict.EMPTY),
            PersonSample(4 * s, FramePersonVerdict.UNSURE_KEEP),
            PersonSample(5 * s, FramePersonVerdict.EMPTY), // 1.0s raw -> 0.4s after 0.3s pad both sides (< 1.0s min gap)
            PersonSample(6 * s, FramePersonVerdict.PERSON),
        )
        val ranges = EditorPersonRanges.computeEmptyRanges(samples, 10 * s, PersonFilterSettings())
        assertEquals(1, ranges.size)
        // [1s, 4s) padded by 0.3s on both sides -> [1.3s, 3.7s)
        assertEquals(1_300_000L, ranges[0].startUs)
        assertEquals(3_700_000L, ranges[0].endUs)

        // Changing settings recomputes immediately without re-running detection.
        val tighter = EditorPersonRanges.computeEmptyRanges(
            samples,
            10 * s,
            PersonFilterSettings(minGapUs = 500_000L, paddingUs = 0L),
        )
        assertEquals(2, tighter.size)
    }

    @Test
    fun classifierFlagsAnyBodyPartAndKeepsUnsureOrErrors() {
        assertEquals(FramePersonVerdict.PERSON, EditorPersonDetector.classifyMaskAndPose(0.4f, 0f, 0f, false))
        assertEquals(FramePersonVerdict.PERSON, EditorPersonDetector.classifyMaskAndPose(0f, 0.02f, 0.02f, false))
        assertEquals(FramePersonVerdict.UNSURE_KEEP, EditorPersonDetector.classifyMaskAndPose(0f, 0f, 0.01f, false))
        assertEquals(FramePersonVerdict.UNSURE_KEEP, EditorPersonDetector.classifyMaskAndPose(0f, 0f, 0f, true))
        assertEquals(FramePersonVerdict.EMPTY, EditorPersonDetector.classifyMaskAndPose(0.1f, 0.002f, 0.002f, false))
    }

    @Test
    fun removePartsWithoutPersonIsOneUndoStepAndNothingIsSavedInDrafts() {
        val initial = project(10L)
        val samples = listOf(
            PersonSample(0L, FramePersonVerdict.PERSON),
            PersonSample(2 * s, FramePersonVerdict.EMPTY),
            PersonSample(5 * s, FramePersonVerdict.PERSON),
        )
        var session = EditorSession.open(initial).setPersonAnalysis(samples)
        assertEquals(1, session.personEmptyRanges.size)
        val json = EditorDraftCodec.encode(session.project)
        assertFalse(json.contains("person"))
        assertFalse(json.contains("verdict"))

        val before = session.history.current
        session = session.removePartsWithoutPerson()
        assertTrue(session.project.durationUs < before.durationUs)
        assertTrue(session.personSamples.isEmpty())

        session = session.undo()
        assertEquals(before.durationUs, session.project.durationUs)
        assertEquals(before.mainTrack.clips, session.project.mainTrack.clips)
    }
}
