package com.drivelift.app.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stage 3 (ED-05 and the rest of the stage): roll, slip, slide, lift and ripple delete on
 * numbered clips, comparing source and sequence positions before and after; groups, markers,
 * snapping, track targeting and locking.
 */
class EditorFineEditsTest {
    private val s = EditorTime.SECOND_US
    private val media = EditorMedia("m1", "content://media/1", "drive.mp4", 60 * s, 1_000L, 5L)

    /** Clip 1 shows 0-10 s at 0, clip 2 shows 20-30 s at 10, clip 3 shows 40-50 s at 20. */
    private val project = EditorProject(
        id = "p1",
        name = "drive.mp4",
        media = listOf(media),
        tracks = listOf(
            EditorTrack(
                EditorProject.MAIN_TRACK_ID,
                TrackKind.MAIN,
                listOf(
                    EditorClip("c1", "m1", 0L, 10 * s, 0L),
                    EditorClip("c2", "m1", 20 * s, 30 * s, 10 * s),
                    EditorClip("c3", "m1", 40 * s, 50 * s, 20 * s),
                ),
            ),
        ),
        nextSerial = 4L,
    )

    private fun EditOutcome.project(): EditorProject = (this as EditOutcome.Applied).project
    private fun EditorProject.c(id: String): EditorClip = clip(id)!!
    private fun refused(o: EditOutcome) = assertTrue("expected a refusal, got $o", o is EditOutcome.Refused)

    @Test
    fun rollMovesOnlyTheCutAndKeepsTheLength() {
        val p = EditorFineEdits.roll(project, "V1", 10 * s, 2 * s).project()
        assertEquals(12 * s, p.c("c1").sourceOutUs)
        assertEquals(22 * s, p.c("c2").sourceInUs)
        assertEquals(12 * s, p.c("c2").startUs)
        assertEquals(20 * s, p.c("c2").endUs)
        assertEquals(project.c("c3"), p.c("c3"))
        assertEquals(30 * s, p.durationUs)
        // Rolling back the other way, and too far.
        val back = EditorFineEdits.roll(project, "V1", 10 * s, -3 * s).project()
        assertEquals(7 * s, back.c("c1").sourceOutUs)
        assertEquals(17 * s, back.c("c2").sourceInUs)
        refused(EditorFineEdits.roll(project, "V1", 10 * s, -10 * s))
        refused(EditorFineEdits.roll(project, "V1", 10 * s, 10 * s))
        refused(EditorFineEdits.roll(project, "V1", 5 * s, s))
        assertEquals(EditOutcome.NoChange, EditorFineEdits.roll(project, "V1", 10 * s, 0L))
    }

    @Test
    fun slipChangesWhatAClipShowsNotWhereItIs() {
        val p = EditorFineEdits.slip(project, "c2", 5 * s).project()
        assertEquals(25 * s, p.c("c2").sourceInUs)
        assertEquals(35 * s, p.c("c2").sourceOutUs)
        assertEquals(10 * s, p.c("c2").startUs)
        assertEquals(30 * s, p.durationUs)
        assertEquals(project.c("c1"), p.c("c1"))
        assertEquals(project.c("c3"), p.c("c3"))
        refused(EditorFineEdits.slip(project, "c2", -21 * s))
        refused(EditorFineEdits.slip(project, "c3", 11 * s))
    }

    @Test
    fun slideMovesAClipBetweenItsNeighbours() {
        val p = EditorFineEdits.slide(project, "c2", 3 * s).project()
        assertEquals(13 * s, p.c("c1").sourceOutUs)
        assertEquals(13 * s, p.c("c2").startUs)
        assertEquals(20 * s, p.c("c2").sourceInUs)
        assertEquals(30 * s, p.c("c2").sourceOutUs)
        assertEquals(43 * s, p.c("c3").sourceInUs)
        assertEquals(23 * s, p.c("c3").startUs)
        assertEquals(30 * s, p.c("c3").endUs)
        assertEquals(30 * s, p.durationUs)
        refused(EditorFineEdits.slide(project, "c2", -10 * s))
        refused(EditorFineEdits.slide(project, "c2", 10 * s))
    }

    @Test
    fun liftLeavesAGapThatSlideCanUseAndRippleDeleteCloses() {
        val lifted = EditorEdits.deleteClips(project, setOf("c2"), ripple = false).project()
        assertEquals(30 * s, lifted.durationUs)
        assertNull(lifted.mainAt(15 * s))
        val slid = EditorFineEdits.slide(lifted, "c3", -5 * s).project()
        assertEquals(15 * s, slid.c("c3").startUs)
        assertEquals(40 * s, slid.c("c3").sourceInUs)
        refused(EditorFineEdits.slide(lifted, "c3", -15 * s))
        val closed = EditorEdits.deleteRange(lifted, "V1", TimeRange(10 * s, 20 * s), ripple = true).project()
        assertEquals(20 * s, closed.durationUs)
        assertEquals(10 * s, closed.c("c3").startUs)
        val rippled = EditorEdits.deleteClips(project, setOf("c2"), ripple = true).project()
        assertEquals(20 * s, rippled.durationUs)
        assertEquals(40 * s, rippled.mainAt(10 * s)!!.second)
    }

    @Test
    fun groupsSelectTogetherAndComeApart() {
        val grouped = EditorFineEdits.group(project, setOf("c1", "c3")).project()
        assertEquals(setOf("c1", "c3"), EditorFineEdits.withGroups(grouped, setOf("c1")))
        assertEquals(setOf("c2"), EditorFineEdits.withGroups(grouped, setOf("c2")))
        refused(EditorFineEdits.group(project, setOf("c1")))
        val apart = EditorFineEdits.ungroup(grouped, setOf("c3")).project()
        assertEquals(setOf("c1"), EditorFineEdits.withGroups(apart, setOf("c1")))
        assertEquals(EditOutcome.NoChange, EditorFineEdits.ungroup(apart, setOf("c1")))
        // A grouped delete removes the whole group.
        val deleted = EditorEdits.deleteClips(grouped, EditorFineEdits.withGroups(grouped, setOf("c3")), ripple = true).project()
        assertEquals(listOf("c2"), deleted.mainTrack.clips.map { it.id })
        assertEquals(0L, deleted.c("c2").startUs)
    }

    @Test
    fun markersAreNumberedOrderedAndFoundAgain() {
        var p = EditorFineEdits.addMarker(project, 12 * s).project()
        p = EditorFineEdits.addMarker(p, 4 * s).project()
        assertEquals(listOf(4 * s, 12 * s), p.markers.map { it.timeUs })
        assertEquals("Marker 2", p.markers.first().label)
        assertEquals(EditOutcome.NoChange, EditorFineEdits.addMarker(p, 4 * s))
        assertEquals(12 * s, EditorFineEdits.markerFrom(p, 4 * s, forward = true)!!.timeUs)
        assertEquals(4 * s, EditorFineEdits.markerFrom(p, 12 * s, forward = false)!!.timeUs)
        assertNull(EditorFineEdits.markerFrom(p, 12 * s, forward = true))
        val removed = EditorFineEdits.removeMarker(p, p.markers.first().id).project()
        assertEquals(listOf(12 * s), removed.markers.map { it.timeUs })
    }

    @Test
    fun snappingFindsTheNearestEdgeWithinReach() {
        val p = EditorFineEdits.addMarker(project.copy(playheadUs = 27 * s), 15 * s).project()
        val half = s / 2
        assertEquals(10 * s, EditorFineEdits.snap(p, 10 * s + 200_000L, half))
        assertEquals(15 * s, EditorFineEdits.snap(p, 15 * s - 300_000L, half))
        assertEquals(27 * s, EditorFineEdits.snap(p, 27 * s + 100_000L, half))
        assertEquals(12 * s, EditorFineEdits.snap(p, 12 * s, half))
        // The dragged clip's own edges don't pull it.
        assertEquals(20 * s + 100_000L, EditorFineEdits.snap(p, 20 * s + 100_000L, half, excludeClipIds = setOf("c2", "c3")))
    }

    @Test
    fun aTargetTrackAndALockedTrackAreRespected() {
        assertEquals(EditOutcome.NoChange, EditorFineEdits.target(project, "V1"))
        refused(EditorFineEdits.target(project, "V9"))
        val locked = EditorFineEdits.setLocked(project, "V1", true).project()
        refused(EditorFineEdits.roll(locked, "V1", 10 * s, s))
        refused(EditorFineEdits.slip(locked, "c2", s))
        refused(EditorFineEdits.slide(locked, "c2", s))
        refused(EditorFineEdits.group(locked, setOf("c1", "c2")))
        assertEquals(EditOutcome.NoChange, EditorFineEdits.setLocked(locked, "V1", true))
        val open = EditorFineEdits.setLocked(locked, "V1", false).project()
        assertTrue(EditorFineEdits.roll(open, "V1", 10 * s, s) is EditOutcome.Applied)
    }
}
