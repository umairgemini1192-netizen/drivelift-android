package com.drivelift.app.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stage 5 model (brief sections 6, 7 and 7A; fixture ED-13 and the model half of ED-07 and ED-16):
 * speed in hundredths from 0.05x to 2.00x, color, titles in two languages and dissolves.
 */
class EditorLooksTest {
    private val s = EditorTime.SECOND_US
    private val two = EditorMedia("m2", "content://media/2", "two.mp4", 2 * s, 1_000L, 5L)
    private val media = EditorMedia("m1", "content://media/1", "drive.mp4", 30 * s, 1_000L, 5L)
    private val base = EditorProject.startingWith("p1", "drive.mp4", media)

    private fun EditOutcome.project(): EditorProject = (this as EditOutcome.Applied).project
    private fun refused(o: EditOutcome) = assertTrue("expected a refusal, got $o", o is EditOutcome.Refused)

    @Test
    fun everyHundredthFrom005To200GivesTheExactLength() {
        // ED-13: a two-second source.
        val p = EditorProject.startingWith("p2", "two.mp4", two)
        val expected = mapOf(5 to 40 * s, 50 to 4 * s, 100 to 2 * s, 200 to 1 * s)
        for ((h, length) in expected) assertEquals(length, EditorLooks.setSpeed(p, "c1", h).let { if (h == 100) p else it.project() }.durationUs)
        var count = 0
        for (h in EditorLooks.MIN_SPEED..EditorLooks.MAX_SPEED) {
            count++
            val q = if (h == 100) p else EditorLooks.setSpeed(p, "c1", h).project()
            assertEquals(2 * s * 100 / h, q.durationUs)
            assertEquals(String.format(java.util.Locale.ROOT, "%.2fx", h / 100.0), EditorLooks.label(h))
        }
        assertEquals(196, count)
        assertEquals(5_405_405L, EditorLooks.setSpeed(p, "c1", 37).project().durationUs)
        assertEquals(1_036_269L, EditorLooks.setSpeed(p, "c1", 193).project().durationUs)
        refused(EditorLooks.setSpeed(p, "c1", 4))
        refused(EditorLooks.setSpeed(p, "c1", 201))
    }

    @Test
    fun slowingAClipMovesTheClipsAfterItAndKeepsItsContent() {
        var p = (EditorEdits.split(base, "V1", 10 * s) as EditOutcome.Applied).project
        val first = p.mainTrack.clips.first()
        p = EditorLooks.setSpeed(p, first.id, 50).project()
        assertEquals(20 * s, p.mainTrack.clips.first().durationUs)
        assertEquals(20 * s, p.mainTrack.clips.last().startUs)
        assertEquals(40 * s, p.durationUs)
        assertEquals(5 * s, p.mainAt(10 * s)!!.second)
        // A copy keeps the speed; changing the copy leaves the original alone (ED-16).
        val copied = EditorEdits.copyClips(p, setOf(first.id)).getOrThrow()
        p = (EditorEdits.pasteInsert(p, copied, "V1", p.durationUs) as EditOutcome.Applied).project
        val copy = p.mainTrack.clips.last()
        assertEquals(50, copy.speedHundredths)
        p = EditorLooks.setSpeed(p, copy.id, 100).project()
        assertEquals(50, p.clip(first.id)!!.speedHundredths)
    }

    @Test
    fun colorTitlesAndDissolves() {
        var p = EditorLooks.setColor(base, "c1", ClipColor(brightness = 0.2f, saturation = 3f)).project()
        assertEquals(ClipColor(0.2f, 0f, 1f), p.mainTrack.clips.single().color)
        // A title in English with an Urdu line under it, three seconds from 5 s.
        p = EditorLooks.addTitle(p, 5 * s, "Karachi", "کراچی").project()
        val title = p.titles.single()
        assertEquals(8 * s, title.endUs)
        assertEquals("کراچی", title.secondText)
        assertEquals(listOf(title), EditorLooks.titlesAt(p, 6 * s))
        refused(EditorLooks.addTitle(p, 5 * s, " "))
        p = EditorLooks.updateTitle(p, title.copy(endUs = 9 * s, size = 1f)).project()
        assertEquals(0.3f, p.titles.single().size, 0f)
        // A dissolve on a cut: half the shorter clip at most; the timeline keeps its length.
        p = (EditorEdits.split(p, "V1", 10 * s) as EditOutcome.Applied).project
        refused(EditorLooks.addTransition(p, 10 * s, 6 * s))
        refused(EditorLooks.addTransition(p, 5 * s, s))
        p = EditorLooks.addTransition(p, 10 * s, s).project()
        assertEquals(30 * s, p.durationUs)
        assertNull(EditorLooks.dissolveAt(p, 9 * s))
        assertEquals(0.5f, EditorLooks.dissolveAt(p, 10 * s)!!.second, 1e-4f)
        // Making the left clip too short for it drops the dissolve.
        val left = p.mainTrack.clips.first()
        val short = (EditorEdits.trim(p, left.id, null, 1 * s, ripple = true) as EditOutcome.Applied).project
        assertTrue(EditorLooks.fitTransitions(short).isEmpty())
        assertEquals(EditOutcome.NoChange, EditorLooks.removeTransition(base, 10 * s))
        val locked = (EditorFineEdits.setLocked(p, "V1", true) as EditOutcome.Applied).project
        refused(EditorLooks.removeTransition(locked, 10 * s))
        assertTrue(EditorLooks.removeTransition(p, 10 * s).project().transitions.isEmpty())
    }
}
