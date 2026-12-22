package com.drivelift.app.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import com.drivelift.app.feature.editor.EditorMedia
import com.drivelift.app.feature.editor.EditorProject
import com.drivelift.app.feature.editor.EditorSession
import com.drivelift.app.feature.editor.EditorTime
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The editor screen driven by its buttons (owner request, 20 December 2026): mark 00:05 to 00:12
 * with the step buttons, copy, paste insert at 00:20 (37 s), undo (30 s), paste overwrite (30 s).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class VideoEditorTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val s = EditorTime.SECOND_US
    private val media = EditorMedia("m1", "content://media/1", "drive.mp4", 30 * s, 1_000L, 5L)

    // A state write from the test's own thread (a click's callback, a seek) reaches the screen
    // only once its snapshot is applied, so each pump applies it before running frames.
    private fun pump() = repeat(6) {
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }

    /** A tap through the button's own click action, so a button scrolled out of view still works. */
    private fun tap(tag: String, times: Int = 1) = repeat(times) {
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        pump()
    }

    @Test
    fun stageThreeControlsRollLiftMarkAndLock() {
        var session by mutableStateOf(EditorSession.open(EditorProject.startingWith("p1", "drive.mp4", media)))
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoEditorWorkspace(
                            session = session,
                            title = "drive.mp4",
                            saved = true,
                            playing = false,
                            landscape = false,
                            thumbs = emptyMap(),
                            monitor = { m -> Box(m.background(GlassPalette.OledBlack)) },
                            onAction = { a -> session = session.on(a) },
                        )
                    }
                }
            }
            pump()
            // Two cuts make three clips; select the middle one and roll its Out cut by a second.
            session = session.seek(10 * s).split().seek(20 * s).split().seek(15 * s).selectAt(15 * s)
            pump()
            tap("video-editor-trim")
            tap("video-editor-mode-roll")
            tap("video-editor-handle-out")
            tap("video-editor-plus-second")
            assertEquals(21 * s, session.selectedClip!!.endUs)
            assertEquals(30 * s, session.project.durationUs)
            // Lift the middle clip: the gap stays and the length is kept.
            tap("video-editor-trim")
            tap("video-editor-lift")
            assertEquals(30 * s, session.project.durationUs)
            assertEquals(2, session.project.mainTrack.clips.size)
            // A marker at the playhead, then lock the strip: a split is refused with the reason.
            tap("video-editor-marker-add")
            assertEquals(1, session.project.markers.size)
            tap("video-editor-lock")
            session = session.seek(5 * s)
            pump()
            tap("video-editor-split")
            compose.onNodeWithText("Track V1 is locked. Unlock it to change it.").assertExists()
        }
    }

    @Test
    fun stageFourPictureInPictureWithTheButtons() {
        var session by mutableStateOf(EditorSession.open(EditorProject.startingWith("p1", "drive.mp4", media)))
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoEditorWorkspace(
                            session = session,
                            title = "drive.mp4",
                            saved = true,
                            playing = false,
                            landscape = false,
                            thumbs = emptyMap(),
                            monitor = { m -> Box(m.background(GlassPalette.OledBlack)) },
                            onAction = { a -> session = session.on(a) },
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-editor-paste-picture").assertIsNotEnabled()
            tap("video-editor-copy")
            session = session.seek(10 * s)
            pump()
            tap("video-editor-paste-picture")
            assertEquals(listOf("V1", "V2"), session.project.tracks.map { it.id })
            assertEquals(30 * s, session.project.mainTrack.endUs)
            session = session.seek(15 * s)
            pump()
            tap("video-editor-picture-tool")
            compose.onNodeWithText("Scale 50% · Move 22%, 22% · Turn 0° · Opacity 100%").assertExists()
            tap("video-editor-picture-bigger")
            tap("video-editor-picture-turn-90")
            tap("video-editor-picture-fainter")
            compose.onNodeWithText("Scale 60% · Move 22%, 22% · Turn 90° · Opacity 90%").assertExists()
            tap("video-editor-picture-reset")
            compose.onNodeWithText("Scale 100% · Move 0%, 0% · Turn 0° · Opacity 100%").assertExists()
            // Full-size buttons pick a track's clip at the playhead, a picture layer included.
            val layerClip = session.selectedClip!!.id
            compose.onNodeWithTag("video-editor-pick-V2").assertHeightIsAtLeast(com.drivelift.app.ui.Tokens.TouchTarget)
            tap("video-editor-pick-V1")
            assertEquals("V1", session.project.trackOf(session.selectedClip!!.id)!!.id)
            tap("video-editor-pick-V2")
            assertEquals(layerClip, session.selectedClip!!.id)
        }
    }

    @Test
    fun stageFiveSpeedColorTitlesAndDissolvesWithTheButtons() {
        var session by mutableStateOf(EditorSession.open(EditorProject.startingWith("p1", "drive.mp4", media)))
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoEditorWorkspace(
                            session = session,
                            title = "drive.mp4",
                            saved = true,
                            playing = false,
                            landscape = false,
                            thumbs = emptyMap(),
                            monitor = { m -> Box(m.background(GlassPalette.OledBlack)) },
                            onAction = { a -> session = session.on(a) },
                        )
                    }
                }
            }
            pump()
            // Speed: 0.50x doubles the 30 s clip to 60 s; +0.01x moves to 0.51x.
            tap("video-editor-speed-tool")
            tap("video-editor-speed-50")
            assertEquals(50, session.selectedClip!!.speedHundredths)
            assertEquals(60 * s, session.project.durationUs)
            tap("video-editor-speed-plus-1")
            assertEquals(51, session.selectedClip!!.speedHundredths)
            // Back to 1.00x and split at 15 s for a dissolve.
            tap("video-editor-speed-100")
            assertEquals(30 * s, session.project.durationUs)
            // Color: brighter, more contrast, reset.
            tap("video-editor-color-tool")
            tap("video-editor-color-brighter")
            tap("video-editor-color-contrast-up")
            assertEquals(0.1f, session.selectedClip!!.color.brightness, 1e-4f)
            assertEquals(0.1f, session.selectedClip!!.color.contrast, 1e-4f)
            tap("video-editor-color-reset")
            assertEquals(com.drivelift.app.feature.editor.ClipColor.NONE, session.selectedClip!!.color)
            // Bilingual title (English + Urdu RTL), saved with default y/size.
            session = session.on(EditorAction.SaveTitle(null, "Lahore", "لاہور", 0.35f, 0.06f))
            pump()
            assertEquals(1, session.project.titles.size)
            assertEquals("لاہور", session.project.titles.single().secondText)
            tap("video-editor-title-tool")
            tap("video-editor-title-remove")
            assertEquals(0, session.project.titles.size)
            // Split and add/remove a 1.0 s dissolve.
            session = session.seek(15 * s)
            pump()
            tap("video-editor-split")
            tap("video-editor-dissolve-tool")
            tap("video-editor-dissolve-1000")
            assertEquals(1, session.project.transitions.size)
            assertEquals(1 * s, session.project.transitions.single().durationUs)
            tap("video-editor-dissolve-remove")
            assertEquals(0, session.project.transitions.size)
        }
    }

    @Test
    fun theFirstWorkflowWithTheButtons() {
        var session by mutableStateOf(EditorSession.open(EditorProject.startingWith("p1", "drive.mp4", media)))
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoEditorWorkspace(
                            session = session,
                            title = "drive.mp4",
                            saved = true,
                            playing = false,
                            landscape = false,
                            thumbs = emptyMap(),
                            monitor = { m -> Box(m.background(GlassPalette.OledBlack)) },
                            onAction = { a -> session = session.on(a) },
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-editor-paste-insert").assertIsNotEnabled()
            compose.onNodeWithTag("video-editor-undo").assertIsNotEnabled()
            // Mark the whole video, then move In to 00:05 and Out to 00:12 with the step buttons.
            tap("video-editor-mark")
            compose.onNodeWithText("In 00:00 · Out 00:30 · Duration 30s").assertExists()
            tap("video-editor-plus-second", 5)
            tap("video-editor-handle-out")
            tap("video-editor-minus-second", 18)
            compose.onNodeWithText("In 00:05 · Out 00:12 · Duration 7s").assertExists()
            tap("video-editor-copy")
            compose.onNodeWithText("Copied 7s").assertExists()
            // Scrub to 00:20 and paste insert.
            session = session.seek(20 * s)
            pump()
            tap("video-editor-paste-insert")
            compose.onNodeWithText("00:27 / 00:37").assertExists()
            tap("video-editor-undo")
            compose.onNodeWithText("00:20 / 00:30").assertExists()
            tap("video-editor-paste-overwrite")
            compose.onNodeWithText("00:27 / 00:30").assertExists()
            // A new edit clears redo.
            compose.onNodeWithTag("video-editor-redo").assertIsNotEnabled()
            assertEquals(30 * s, session.project.durationUs)
            // Trim the pasted clip's Out back by a second: the timeline is 29 s.
            tap("video-editor-trim")
            tap("video-editor-handle-out")
            tap("video-editor-minus-second")
            compose.onNodeWithText("In 00:05 · Out 00:11 · Duration 6s").assertExists()
            assertEquals(29 * s, session.project.durationUs)
        }
    }

    @Test
    fun theTimelineMathAndTheExportNames() {
        // The fixed playhead sits at the centre: 2 s later is 96 px right at 48 px per second.
        assertEquals(276f, timelineX(12 * s, 10 * s, 180f, 48f), 0.01f)
        assertEquals(12 * s, timelineTime(276f, 10 * s, 180f, 48f))
        assertEquals(1, rulerStepSeconds(48f, 16f))
        assertEquals(5, rulerStepSeconds(4f, 16f))
        // Where the player goes for a sequence time: the clip and the millisecond inside it.
        val p = EditorProject.startingWith("p1", "drive.mp4", media)
        assertEquals(0 to 12_000L, editorLocate(p, 12 * s))
        assertEquals(0 to 29_999L, editorLocate(p, 30 * s))
        // Names use the phone's own clock; the shape is checked here.
        org.junit.Assert.assertTrue(Regex("drive_edit_\\d{8}_\\d{6}\\.mp4").matches(editorExportName("drive.mp4", selection = false, nowMs = 0L)))
        org.junit.Assert.assertTrue(Regex("my_clip_part_\\d{8}_\\d{6}\\.mp4").matches(editorExportName("my clip.mov", selection = true, nowMs = 0L)))
    }
}
