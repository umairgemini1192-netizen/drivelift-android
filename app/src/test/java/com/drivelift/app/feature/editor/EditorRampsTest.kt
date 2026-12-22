package com.drivelift.app.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Stage 5c (owner request, 21 December 2026): speed ramps and smooth slow motion. */
class EditorRampsTest {
    private val s = EditorTime.SECOND_US
    private val media = EditorMedia("m1", "content://media/1", "clip.mp4", 10 * s, 1_000L, 5L)
    private val base = EditorProject.startingWith("p1", "clip.mp4", media)

    private fun EditOutcome.project(): EditorProject = (this as EditOutcome.Applied).project

    private fun slowed(hundredths: Int = 25): EditorProject = EditorLooks.setSpeed(base, "c1", hundredths).project()

    @Test
    fun stepsCoverTheWholeSourceInOrderAndEaseBetweenNormalAndTheClipSpeed() {
        for (ramp in SpeedRamp.entries) {
            val steps = EditorRamps.steps(0L, 10 * s, 25, ramp)
            assertEquals(0L, steps.first().sourceStartUs)
            assertEquals(10 * s, steps.last().sourceEndUs)
            steps.zipWithNext().forEach { (a, b) -> assertEquals(a.sourceEndUs, b.sourceStartUs) }
            assertTrue(steps.all { it.hundredths in 25..100 })
        }
        val inOut = EditorRamps.steps(0L, 10 * s, 25, SpeedRamp.EASE_IN_OUT)
        assertTrue(inOut.first().hundredths > 80)
        assertTrue(inOut.last().hundredths > 80)
        assertTrue(inOut.any { it.hundredths == 25 })
        // Without a ramp, or at 1.00x, there is one step.
        assertEquals(1, EditorRamps.steps(0L, 10 * s, 25, SpeedRamp.NONE).size)
        assertEquals(1, EditorRamps.steps(0L, 10 * s, 100, SpeedRamp.EASE_IN_OUT).size)
    }

    @Test
    fun aRampChangesTheLengthAndMovesLaterClips() {
        var p = (EditorEdits.split(slowed(), "V1", 20 * s) as EditOutcome.Applied).project
        val first = p.mainTrack.clips.first()
        val second = p.mainTrack.clips.last()
        assertEquals(20 * s, first.durationUs)
        p = EditorRamps.setRamp(p, first.id, SpeedRamp.EASE_IN_OUT).project()
        val ramped = p.clip(first.id)!!
        // Easing back to normal speed at both ends makes the clip shorter than the steady 0.25x.
        assertTrue(ramped.durationUs < 20 * s)
        assertEquals(ramped.durationUs, EditorRamps.steps(ramped).sumOf { it.durationUs })
        assertEquals(ramped.endUs, p.clip(second.id)!!.startUs)
        // Back to No ramp gives the steady length again.
        p = EditorRamps.setRamp(p, first.id, SpeedRamp.NONE).project()
        assertEquals(20 * s, p.clip(first.id)!!.durationUs)
    }

    @Test
    fun theSessionAddsAndRemovesARampOnTheSelectedClip() {
        // Codex P1: through the session, as the Speed tool does it, not only the model call.
        var session = EditorSession.open(slowed()).selectAt(0L)
        session = session.setClipRamp(SpeedRamp.EASE_IN_OUT)
        assertEquals(SpeedRamp.EASE_IN_OUT, session.project.clip("c1")!!.ramp)
        assertTrue(session.project.durationUs < 40 * s)
        session = session.setClipRamp(SpeedRamp.NONE)
        assertEquals(SpeedRamp.NONE, session.project.clip("c1")!!.ramp)
        assertEquals(40 * s, session.project.durationUs)
        // Changing the speed of a ramped clip keeps the ramp.
        session = session.setClipRamp(SpeedRamp.EASE_OUT).setClipSpeed(50)
        assertEquals(SpeedRamp.EASE_OUT, session.project.clip("c1")!!.ramp)
        assertEquals(50, session.project.clip("c1")!!.speedHundredths)
    }

    @Test
    fun aCutRampedClipCanBePastedBack() {
        // Codex P2: the original is gone after Cut, so the clipboard vouches for the whole clip.
        var p = (EditorEdits.split(slowed(), "V1", 20 * s) as EditOutcome.Applied).project
        val first = p.mainTrack.clips.first().id
        p = EditorRamps.setRamp(p, first, SpeedRamp.EASE_IN).project()
        val length = p.clip(first)!!.durationUs
        var session = EditorSession.open(p).selectAt(0L)
        session = session.cut()
        assertNull(session.project.clip(first))
        session = session.seek(session.project.durationUs).pasteInsert()
        val pasted = session.project.mainTrack.clips.last()
        assertEquals(SpeedRamp.EASE_IN, pasted.ramp)
        assertEquals(length, pasted.durationUs)
    }

    @Test
    fun frameStepsWalkForwardThroughARamp() {
        // Codex P2: the inverse mapping rounds up, so each step reaches a new source frame.
        val p = EditorRamps.setRamp(slowed(), "c1", SpeedRamp.EASE_IN_OUT).project()
        val clip = p.clip("c1")!!
        val frame = 33_333L
        var last = -1L
        for (k in 1..400) {
            val source = k * frame
            if (source >= clip.sourceOutUs) break
            val at = clip.sequenceAt(source)
            assertTrue("frame $k maps behind its source time", clip.sourceAt(at) >= source)
            assertTrue(at > last)
            last = at
        }
    }

    @Test
    fun exportedStepsMeetOnWholeMillisecondsAndKeepTheTimelineLength() {
        // Codex P2: a source range that does not start on a whole millisecond, at 0.05x.
        val m = media.copy(durationUs = 2 * s)
        var p = EditorProject.startingWith("p3", "odd.mp4", m)
        p = (EditorEdits.trim(p, "c1", 123_456L, 1_133_456L, ripple = true) as EditOutcome.Applied).project
        p = EditorLooks.setSpeed(p, "c1", 5).project()
        p = EditorRamps.setRamp(p, "c1", SpeedRamp.EASE_IN_OUT).project()
        val pieces = EditorSession.open(p).exportPieces(selectionOnly = false)!!
        pieces.zipWithNext().forEach { (a, b) ->
            assertEquals(a.endUs, b.startUs)
            assertEquals(0L, a.endUs % 1_000L)
        }
        assertEquals(123_456L, pieces.first().startUs)
        assertEquals(1_133_456L, pieces.last().endUs)
        // As the exporter cuts them: whole milliseconds inside, the clip's own ends outside.
        val exported = pieces.mapIndexed { i, piece ->
            val start = if (i == 0) piece.startUs else piece.startUs / 1000 * 1000
            val end = if (i == pieces.lastIndex) piece.endUs else (piece.endUs + 999) / 1000 * 1000
            EditorLooks.durationAt(end - start, piece.speedHundredths)
        }.sum()
        assertEquals(p.durationUs, exported)
    }

    @Test
    fun aRampNeedsASpeedToEaseTo() {
        assertTrue(EditorRamps.setRamp(base, "c1", SpeedRamp.EASE_IN) is EditOutcome.Refused)
        assertSame(EditOutcome.NoChange, EditorRamps.setRamp(base, "c1", SpeedRamp.NONE))
    }

    @Test
    fun sourceAndTimelineTimesMapBothWays() {
        val p = EditorRamps.setRamp(slowed(), "c1", SpeedRamp.EASE_IN_OUT).project()
        val clip = p.clip("c1")!!
        var last = -1L
        var t = 0L
        while (t < clip.durationUs) {
            val source = clip.sourceAt(t)
            assertTrue("source time must never go back", source >= last)
            last = source
            // Within one microsecond per step of rounding.
            assertTrue(kotlin.math.abs(clip.sequenceAt(source) - t) <= EditorRamps.STEPS * 2)
            t += 37_000L
        }
        assertEquals(0L, clip.sourceAt(0L))
        assertEquals(clip.sourceOutUs, clip.sourceAt(clip.endUs))
    }

    @Test
    fun thePreviewSlotPlaysEachStepAtItsSpeed() {
        val p = EditorRamps.setRamp(slowed(), "c1", SpeedRamp.EASE_IN).project()
        val slot = EditorPlayback.slots(p).single()
        assertEquals(SpeedRamp.EASE_IN, slot.ramp)
        assertEquals(p.clip("c1")!!.durationUs, slot.durationUs)
        assertTrue(slot.speedAt(0L) > 80)
        assertEquals(25, slot.speedAt(9_000L))
        // Locate and sequence time agree on the ramp.
        val (index, ms) = EditorPlayback.locate(listOf(slot), slot.durationUs / 2)
        assertEquals(0, index)
        val back = EditorPlayback.sequenceTime(listOf(slot), slot.itemId, ms)!!
        // The player reports whole milliseconds of source time, which at 0.25x is up to 4 ms of timeline.
        assertTrue(kotlin.math.abs(back - slot.durationUs / 2) <= 5_000L)
    }

    @Test
    fun theExportRendersOneConstantPiecePerStepWithTheTimelineLength() {
        val p = EditorRamps.setRamp(slowed(), "c1", SpeedRamp.EASE_IN_OUT).project()
        val pieces = EditorSession.open(p).exportPieces(selectionOnly = false)!!
        val steps = EditorRamps.steps(p.clip("c1")!!)
        assertEquals(steps.size, pieces.size)
        assertEquals(p.durationUs, pieces.sumOf { it.durationUs })
        assertEquals(steps.map { it.hundredths }, pieces.map { it.speedHundredths })
        val plan = ExportLayerPlan.of(p)!!
        assertEquals(p.durationUs, plan.main.sumOf { it.durationUs })
    }

    @Test
    fun aRampedClipIsNotCutButCanBeCopiedWhole() {
        val p = EditorRamps.setRamp(slowed(), "c1", SpeedRamp.EASE_IN_OUT).project()
        val session = EditorSession.open(p.copy(playheadUs = p.durationUs / 2))
        val after = session.split()
        assertSame(session.history, after.history)
        assertTrue(after.message!!.contains("speed ramp"))
        // A whole copy keeps the ramp and pastes at the same length.
        val copied = EditorEdits.copyClips(p, setOf("c1")).getOrThrow()
        val pasted = (EditorEdits.pasteInsert(p, copied, "V1", p.durationUs) as EditOutcome.Applied).project
        assertEquals(SpeedRamp.EASE_IN_OUT, pasted.mainTrack.clips.last().ramp)
        assertNull(EditorRamps.brokenRamp(p, pasted))
        assertEquals(2 * p.durationUs, pasted.durationUs)
        // Part of a ramp is refused.
        assertTrue(EditorEdits.copyRange(p, "V1", TimeRange(0L, p.durationUs / 2)).isFailure)
    }

    @Test
    fun smoothSlowMotionUsesTheRealFramesOfHighFrameRateFootage() {
        assertEquals(25, EditorRamps.smoothSlowMotionHundredths(1_000_000L / 120))
        assertEquals(12, EditorRamps.smoothSlowMotionHundredths(1_000_000L / 240))
        assertEquals(50, EditorRamps.smoothSlowMotionHundredths(1_000_000L / 60))
        assertNull(EditorRamps.smoothSlowMotionHundredths(1_000_000L / 30))
        val hfr = media.copy(frameUs = 1_000_000L / 120)
        val session = EditorSession.open(EditorProject.startingWith("p2", "slowmo.mp4", hfr)).selectAt(0L)
        assertEquals(25, session.setSmoothSlowMotion().project.clip("c1")!!.speedHundredths)
        val plain = EditorSession.open(base.copy(media = listOf(media.copy(frameUs = 1_000_000L / 30)))).selectAt(0L)
        assertTrue(plain.setSmoothSlowMotion().message!!.contains("60 fps"))
    }
}
