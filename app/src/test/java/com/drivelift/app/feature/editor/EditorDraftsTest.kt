package com.drivelift.app.feature.editor

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Editor drafts: saved after each edit, reopened exactly, the last good one kept beside it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EditorDraftsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val s = EditorTime.SECOND_US
    private val media = EditorMedia("m1", "content://media/external/video/media/7", "drive.mp4", 30 * s, 1_000L, 5L, 33_366L)

    private fun edited(): EditorProject {
        var p = EditorProject.startingWith(EditorDraftStore.projectIdFor(media.uri), "drive.mp4", media)
        val clipboard = EditorEdits.copyRange(p, EditorProject.MAIN_TRACK_ID, TimeRange(5 * s, 12_500_000L)).getOrThrow()
        p = (EditorEdits.pasteInsert(p, clipboard, EditorProject.MAIN_TRACK_ID, 20 * s) as EditOutcome.Applied).project
        return p.copy(mark = TimeRange(1 * s, 3_250_000L))
    }

    @Test
    fun aDraftReopensExactlyAsItWasSaved() {
        val p = edited()
        assertEquals(p, EditorDraftCodec.decode(EditorDraftCodec.encode(p)))
        val store = EditorDraftStore(context)
        assertTrue(store.save(p))
        assertEquals(p, store.load(p.id))
        assertTrue(store.has(p.id))
    }

    @Test
    fun anUnreadableLatestDraftFallsBackToTheOneBefore() {
        val store = EditorDraftStore(context)
        val first = edited()
        store.save(first)
        val second = first.copy(playheadUs = 7 * s)
        store.save(second)
        assertEquals(second, store.load(first.id))
        File(context.filesDir, "editor-drafts/${first.id}.json").writeText("{ not a draft")
        assertEquals(first, store.load(first.id))
    }

    @Test
    fun anOlderSnapshotNeverWritesOverANewerOne() {
        val store = EditorDraftStore(context)
        val older = edited()
        val olderStamp = EditorDraftStore.nextStamp()
        val newer = older.copy(playheadUs = 9 * s)
        val newerStamp = EditorDraftStore.nextStamp()
        assertTrue(store.save(newer, newerStamp))
        // A slow autosave of the older snapshot finishing late, even from another store.
        assertTrue(EditorDraftStore(context).save(older, olderStamp))
        assertEquals(newer, store.load(older.id))
    }

    @Test
    fun deletingADraftLeavesNothingOfIt() {
        val store = EditorDraftStore(context)
        val p = edited()
        store.save(p)
        store.save(p.copy(playheadUs = 2 * s))
        store.delete(p.id)
        assertNull(store.load(p.id))
        assertFalse(store.has(p.id))
    }

    @Test
    fun groupsMarkersAndTheTargetTrackSurviveADraft() {
        val p = edited()
        val grouped = (EditorFineEdits.addMarker(p, 3 * s) as EditOutcome.Applied).project
        val clipIds = grouped.mainTrack.clips.map { it.id }.take(2).toSet()
        val withGroup = if (clipIds.size == 2) (EditorFineEdits.group(grouped, clipIds) as EditOutcome.Applied).project else grouped
        val targeted = withGroup.copy(targetTrackId = EditorProject.MAIN_TRACK_ID)
        assertEquals(targeted, EditorDraftCodec.decode(EditorDraftCodec.encode(targeted)))
    }

    @Test
    fun layersTransformsAndKeyframesSurviveADraft() {
        var p = (EditorLayers.addOverlayTrack(edited()) as EditOutcome.Applied).project
        val clip = p.mainTrack.clips.first()
        p = (EditorLayers.addKeyframe(p, clip.id, clip.startUs) as EditOutcome.Applied).project
        p = (EditorLayers.setTransform(p, clip.id, ClipTransform(scale = 1.8f, x = -0.25f, rotationDeg = 0.1f, opacity = 0.5f), clip.startUs + s) as EditOutcome.Applied).project
        val second = p.mainTrack.clips.last()
        // The main video always fills the frame now, so a zoom with a move stands in for the old
        // picture-in-picture size on this main-strip clip.
        p = (EditorLayers.setTransform(p, second.id, ClipTransform(scale = 1.4f, x = 0.1f, y = -0.15f), second.startUs) as EditOutcome.Applied).project
        assertEquals(p, EditorDraftCodec.decode(EditorDraftCodec.encode(p)))
    }

    @Test
    fun speedColorTitlesAndDissolvesSurviveADraft() {
        var p = edited()
        val first = p.mainTrack.clips.first()
        p = (EditorLooks.setSpeed(p, first.id, 37) as EditOutcome.Applied).project
        p = (EditorLooks.setColor(p, first.id, ClipColor(0.1f, -0.2f, 0.3f)) as EditOutcome.Applied).project
        p = (EditorLooks.addTitle(p, s, "Karachi", "کراچی") as EditOutcome.Applied).project
        val cut = p.mainTrack.clips[1].startUs
        p = (EditorLooks.addTransition(p, cut, s / 2) as EditOutcome.Applied).project
        assertEquals(p, EditorDraftCodec.decode(EditorDraftCodec.encode(p)))
    }

    @Test
    fun aDraftThatPointsOutsideItsVideoIsRefused() {
        val p = edited()
        val broken = p.withTrack(p.mainTrack.copy(clips = p.mainTrack.clips.map { it.copy(sourceOutUs = 40 * s) }))
        assertNull(EditorDraftCodec.decode(EditorDraftCodec.encode(broken)))
        assertNull(EditorDraftCodec.decode("""{"version":99}"""))
    }

    @Test
    fun eachVideoHasItsOwnDraftAndAChangedFileIsNoticed() {
        assertEquals(EditorDraftStore.projectIdFor("content://a"), EditorDraftStore.projectIdFor("content://a"))
        assertNotEquals(EditorDraftStore.projectIdFor("content://a"), EditorDraftStore.projectIdFor("content://b"))
        assertTrue(media.sameRevisionAs(media.copy(name = "renamed.mp4")))
        assertFalse(media.sameRevisionAs(media.copy(sizeBytes = 2_000L)))
        assertFalse(media.sameRevisionAs(media.copy(modifiedMs = 6L)))
    }

    @Test
    fun aDraftKeepsASpeedRamp() {
        // Stage 5c: the ramp is saved with the clip and gives the same length when read back.
        val m = EditorMedia("m1", "content://media/1", "clip.mp4", 10 * EditorTime.SECOND_US, 1_000L, 5L)
        val slowed = (EditorLooks.setSpeed(EditorProject.startingWith("p9", "clip.mp4", m), "c1", 25) as EditOutcome.Applied).project
        val p = (EditorRamps.setRamp(slowed, "c1", SpeedRamp.EASE_OUT) as EditOutcome.Applied).project
        val back = EditorDraftCodec.decode(EditorDraftCodec.encode(p))!!
        assertEquals(SpeedRamp.EASE_OUT, back.clip("c1")!!.ramp)
        assertEquals(p.durationUs, back.durationUs)
    }

    @Test
    fun listAllReturnsNewestDraftsIgnoringBackups() {
        val store = EditorDraftStore(context)
        val a = edited().copy(id = "list_a", name = "First.mp4")
        val b = edited().copy(id = "list_b", name = "Second.mp4")
        assertTrue(store.save(a))
        Thread.sleep(20)
        assertTrue(store.save(b))
        store.save(b.copy(playheadUs = 5 * s)) // creates .prev.json which must be ignored
        val summaries = store.listAll().filter { it.id == "list_a" || it.id == "list_b" }
        assertEquals(listOf("list_b", "list_a"), summaries.map { it.id })
        assertEquals("Second.mp4", summaries.first().name)
        assertTrue(summaries.first().clipCount >= 1)
    }

    @Test
    fun legacyAllInOneKeyframesDecodeAsPerPropertyKeyframes() {
        val legacyJson = """
            {"version":1,"id":"leg1","name":"legacy.mp4","playheadUs":0,"nextSerial":2,
             "selected":[],"markers":[],"titles":[],"transitions":[],
             "media":[{"id":"m1","uri":"content://media/1","name":"legacy.mp4","durationUs":20000000,"sizeBytes":1000,"modifiedMs":5,"frameUs":33333}],
             "tracks":[{"id":"V1","kind":"MAIN","locked":false,"clips":[
               {"id":"c1","mediaId":"m1","in":0,"out":20000000,"start":0,"speed":100,
                "keys":[
                  {"at":0,"scale":1.0,"x":0.0,"y":0.0,"rotation":0.0,"opacity":1.0},
                  {"at":10000000,"scale":2.0,"x":0.1,"y":0.0,"rotation":0.0,"opacity":0.5}
                ]}
             ]}]}
        """.trimIndent()
        val decoded = EditorDraftCodec.decode(legacyJson)!!
        val clip = decoded.mainTrack.clips.single()
        assertTrue(clip.keyframes.isEmpty())
        assertEquals(8, clip.propertyKeys.size)
        assertEquals(1.5f, EditorLayers.transformAt(clip, 5 * s).scale, 1e-4f)
        assertEquals(0.75f, EditorLayers.transformAt(clip, 5 * s).opacity, 1e-4f)

        // Hold and Ease survive round-trip encoding/decoding.
        val withHold = (EditorLayers.setPropertyKeyframeEase(decoded, "c1", KeyframeProperty.SCALE, 0L, KeyframeEase.HOLD) as EditOutcome.Applied).project
        val back = EditorDraftCodec.decode(EditorDraftCodec.encode(withHold))!!
        assertEquals(1.0f, EditorLayers.transformAt(back.mainTrack.clips.single(), 9 * s).scale, 1e-4f)
        assertEquals(2.0f, EditorLayers.transformAt(back.mainTrack.clips.single(), 10 * s).scale, 1e-4f)
    }
}
