package com.drivelift.app.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for 9:16 face-following Auto Reframe keyframes and single-Undo application. */
class EditorAutoReframeTest {
    private val s = EditorTime.SECOND_US

    private fun project(): EditorProject {
        val media = EditorMedia("m1", "content://media/1", "lecture.mp4", 10 * s, 10_000L, 1L)
        return EditorProject.startingWith("p1", "lecture.mp4", media)
    }

    @Test
    fun wideVideoGeneratesSmoothedNineSixteenKeyframesAndHoldsThroughGap() {
        val samples = listOf(
            FaceCenterSample(0L, 0.25f, 0.5f),
            FaceCenterSample(1 * s, null, null),
            FaceCenterSample(2 * s, 0.75f, 0.5f),
        )
        val keys = EditorAutoReframe.computeReframeKeyframes(samples, 1920, 1080)
        assertTrue(keys.isNotEmpty())
        assertTrue(keys.first().transform.scale > 3f)
        // Face on left (0.25) pans video right (+x); face on right (0.75) pans left (-x)
        assertTrue(keys.first().transform.x > 0f)
        assertTrue(keys.last().transform.x < keys.first().transform.x)
    }

    @Test
    fun portraitSourceAlreadyFitsAndReturnsNoKeyframes() {
        val samples = listOf(FaceCenterSample(0L, 0.5f, 0.5f))
        assertTrue(EditorAutoReframe.computeReframeKeyframes(samples, 1080, 1920).isEmpty())
    }

    @Test
    fun applyReframeIsSingleUndoStep() {
        val initial = project()
        val clipId = initial.mainTrack.clips.first().id
        val keys = EditorAutoReframe.computeReframeKeyframes(
            listOf(FaceCenterSample(0L, 0.2f, 0.5f), FaceCenterSample(2 * s, 0.8f, 0.5f)),
            1920,
            1080,
        )
        var session = EditorSession.open(initial)
        session = session.applyOutcome(EditorAutoReframe.applyReframe(session.history.current, clipId, keys))
        assertEquals(keys.size, session.project.clip(clipId)!!.keyframes.size)

        session = session.undo()
        assertEquals(emptyList<TransformKey>(), session.project.clip(clipId)!!.keyframes)
        assertEquals(ClipTransform.NONE, session.project.clip(clipId)!!.transform)
    }
}
