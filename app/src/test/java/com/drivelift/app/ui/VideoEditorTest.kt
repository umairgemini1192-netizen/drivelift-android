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
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import com.drivelift.app.feature.editor.EditorMedia
import com.drivelift.app.feature.editor.EditorProject
import com.drivelift.app.feature.editor.EditorSession
import com.drivelift.app.feature.editor.EditorTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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

    private fun openMore() = tap("video-editor-more")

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
            // Two cuts make three clips; select the middle one and roll its End cut by a second.
            session = session.seek(10 * s).split().seek(20 * s).split().seek(15 * s).selectAt(15 * s)
            pump()
            openMore()
            tap("video-editor-mode-roll")
            tap("video-editor-handle-out")
            tap("video-editor-plus-second")
            assertEquals(21 * s, session.selectedClip!!.endUs)
            assertEquals(30 * s, session.project.durationUs)
            // Lift the middle clip: the gap stays and the length is kept.
            tap("video-editor-mode-trim")
            tap("video-editor-lift")
            assertEquals(30 * s, session.project.durationUs)
            assertEquals(2, session.project.mainTrack.clips.size)
            // A marker at the playhead, then lock the strip: a split is refused with the reason.
            tap("video-editor-marker-add")
            assertEquals(1, session.project.markers.size)
            tap("video-editor-lock")
            tap("video-editor-more-close")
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
            openMore()
            tap("video-editor-tab-layers")
            compose.onNodeWithTag("video-editor-paste-picture").assertIsNotEnabled()
            tap("video-editor-tab-advanced")
            tap("video-editor-copy")
            session = session.seek(10 * s)
            pump()
            tap("video-editor-tab-layers")
            tap("video-editor-paste-picture")
            assertEquals(listOf("V1", "V2"), session.project.tracks.map { it.id })
            assertEquals(30 * s, session.project.mainTrack.endUs)
            session = session.seek(15 * s)
            pump()
            compose.onNodeWithText("Scale 50% · Move 22%, 22% · Turn 0° · Opacity 100%").assertExists()
            compose.onNodeWithTag("video-editor-picture-scale-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(0.6f) }
            pump()
            tap("video-editor-picture-turn-90")
            compose.onNodeWithTag("video-editor-picture-opacity-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(0.9f) }
            pump()
            compose.onNodeWithText("Scale 60% · Move 22%, 22% · Turn 90° · Opacity 90%").assertExists()
            tap("video-editor-picture-reset")
            compose.onNodeWithText("Scale 100% · Move 0%, 0% · Turn 0° · Opacity 100%").assertExists()
            // Full-size buttons pick a track's clip at the playhead, a picture layer included.
            val layerClip = session.selectedClip!!.id
            compose.onNodeWithTag("video-editor-pick-V2").assertHeightIsAtLeast(Tokens.TouchTarget)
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
            openMore()
            tap("video-editor-tab-speed")
            // Speed: 0.50x doubles the 30 s clip to 60 s; slider moves to 0.75x.
            tap("video-editor-speed-50")
            assertEquals(50, session.activeClip!!.speedHundredths)
            assertEquals(60 * s, session.project.durationUs)
            compose.onNodeWithTag("video-editor-speed-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(75f) }
            pump()
            assertEquals(75, session.activeClip!!.speedHundredths)
            // Back to 1.00x.
            tap("video-editor-speed-100")
            assertEquals(30 * s, session.project.durationUs)
            // Color sliders: brightness, contrast, reset.
            tap("video-editor-tab-color")
            compose.onNodeWithTag("video-editor-color-brightness-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(0.1f) }
            pump()
            compose.onNodeWithTag("video-editor-color-contrast-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(0.2f) }
            pump()
            assertEquals(0.1f, session.activeClip!!.color.brightness, 1e-4f)
            assertEquals(0.2f, session.activeClip!!.color.contrast, 1e-4f)
            tap("video-editor-color-reset")
            assertEquals(com.drivelift.app.feature.editor.ClipColor.NONE, session.activeClip!!.color)
            // Bilingual title (English + Urdu RTL), saved with default y/size.
            tap("video-editor-tab-text")
            session = session.on(EditorAction.SaveTitle(null, "Lahore", "لاہور", 0.35f, 0.06f))
            pump()
            assertEquals(1, session.project.titles.size)
            assertEquals("لاہور", session.project.titles.single().secondText)
            tap("video-editor-title-remove")
            assertEquals(0, session.project.titles.size)
            // Split and add/remove a 1.0 s dissolve via the slider.
            tap("video-editor-more-close")
            session = session.seek(15 * s)
            pump()
            tap("video-editor-split")
            openMore()
            tap("video-editor-tab-transitions")
            compose.onNodeWithTag("video-editor-dissolve-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(1.0f) }
            pump()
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
            compose.onNodeWithTag("video-editor-undo").assertIsNotEnabled()
            // Set range 00:05 to 00:12 using Start here and End here.
            session = session.seek(5 * s)
            pump()
            tap("video-editor-start-here")
            session = session.seek(12 * s)
            pump()
            tap("video-editor-end-here")
            compose.onNodeWithText("Range 00:05 to 00:12 · 7s").assertExists()
            openMore()
            compose.onNodeWithTag("video-editor-paste-insert").assertIsNotEnabled()
            tap("video-editor-copy")
            // The message shows in the sheet and, behind it, under the picture.
            compose.onNodeWithTag("video-editor-more-message").assertTextEquals("Copied 7s")
            // Scrub to 00:20 and paste insert.
            session = session.seek(20 * s)
            pump()
            tap("video-editor-paste-insert")
            compose.onNodeWithText("00:27 / 00:37").assertExists()
            tap("video-editor-more-close")
            tap("video-editor-undo")
            compose.onNodeWithText("00:20 / 00:30").assertExists()
            openMore()
            tap("video-editor-paste-overwrite")
            compose.onNodeWithText("00:27 / 00:30").assertExists()
            // A new edit clears redo.
            compose.onNodeWithTag("video-editor-redo").assertIsNotEnabled()
            assertEquals(30 * s, session.project.durationUs)
            // Trim the pasted clip's End back by a second: the timeline is 29 s.
            tap("video-editor-handle-out")
            tap("video-editor-minus-second")
            compose.onNodeWithText("Start 00:05 · End 00:11 · Duration 6s").assertExists()
            assertEquals(29 * s, session.project.durationUs)
        }
    }

    @Test
    fun mainScreenStaysSimpleWithSplitBesidePlay() {
        val session = EditorSession.open(EditorProject.startingWith("p1", "drive.mp4", media))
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
                            onAction = {},
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-editor-play").assertExists()
            compose.onNodeWithTag("video-editor-split").assertExists()
            compose.onNodeWithTag("video-editor-delete").assertExists()
            compose.onNodeWithTag("video-editor-undo").assertExists()
            compose.onNodeWithTag("video-editor-export").assertExists()
            compose.onNodeWithTag("video-editor-more").assertExists()
            compose.onNodeWithTag("video-editor-start-here").assertExists()
            compose.onNodeWithTag("video-editor-end-here").assertExists()

            // Split sits right beside Play on the same row.
            val playBounds = compose.onNodeWithTag("video-editor-play").getUnclippedBoundsInRoot()
            val splitBounds = compose.onNodeWithTag("video-editor-split").getUnclippedBoundsInRoot()
            assertTrue("Split should sit to the right of Play", splitBounds.left >= playBounds.right)
            assertEquals(playBounds.top.value, splitBounds.top.value, 4f)

            // Removed Mark In / Mark Out / Mark range and moved advanced tools are absent on main screen.
            compose.onNodeWithText("Mark range").assertDoesNotExist()
            compose.onNodeWithText("Mark in").assertDoesNotExist()
            compose.onNodeWithText("Mark out").assertDoesNotExist()
            compose.onNodeWithTag("video-editor-speed").assertDoesNotExist()
            compose.onNodeWithTag("video-editor-dissolves").assertDoesNotExist()
            compose.onNodeWithTag("video-editor-compare").assertDoesNotExist()
            compose.onNodeWithTag("video-editor-redo").assertDoesNotExist()
        }
    }

    @Test
    fun startHereEndHereDeleteAndSplitDeleteUndo() {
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
            // Range delete closes the gap; Undo restores.
            session = session.seek(5 * s)
            pump()
            tap("video-editor-start-here")
            session = session.seek(12 * s)
            pump()
            tap("video-editor-end-here")
            tap("video-editor-delete")
            assertEquals(23 * s, session.project.durationUs)
            tap("video-editor-undo")
            assertEquals(30 * s, session.project.durationUs)

            // Split, then delete selected clip, then Undo restores.
            session = session.seek(10 * s)
            pump()
            tap("video-editor-split")
            assertEquals(2, session.project.mainTrack.clips.size)
            tap("video-editor-delete")
            assertEquals(1, session.project.mainTrack.clips.size)
            assertEquals(10 * s, session.project.durationUs)
            tap("video-editor-undo")
            assertEquals(2, session.project.mainTrack.clips.size)
            assertEquals(30 * s, session.project.durationUs)
        }
    }

    @Test
    fun moreSheetShowsMovedToolsAndHidesCompareInVaultMode() {
        val session = EditorSession.open(EditorProject.startingWith("p1", "drive.mp4", media))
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
                            onAction = {},
                            vaultMode = false,
                            canCompare = true,
                        )
                    }
                }
            }
            pump()
            openMore()
            compose.onNodeWithTag("video-editor-more-sheet").assertExists()
            // Exactly 6 icon tabs in order; only Advanced panel is shown initially.
            val tabTags = listOf(
                "video-editor-tab-advanced",
                "video-editor-tab-speed",
                "video-editor-tab-color",
                "video-editor-tab-text",
                "video-editor-tab-transitions",
                "video-editor-tab-layers",
            )
            tabTags.forEach { compose.onNodeWithTag(it).assertExists() }
            // The tabs read in order, row by row, and every tab sits fully on screen (none scrolls off).
            val bounds = tabTags.map { compose.onNodeWithTag(it).getUnclippedBoundsInRoot() }
            for (i in 0 until bounds.size - 1) {
                val a = bounds[i]
                val b = bounds[i + 1]
                assertTrue("Tab $i should precede tab ${i + 1}", b.top > a.top || (b.top == a.top && b.left > a.left))
            }
            val rootWidth = 360.dp // the test screen is w360dp
            bounds.forEach { assertTrue("Every tab fits on screen", it.left.value >= 0f && it.right <= rootWidth) }
            compose.onNodeWithTag("video-editor-panel-advanced").assertExists()
            compose.onNodeWithTag("video-editor-panel-speed").assertDoesNotExist()
            compose.onNodeWithTag("video-editor-panel-color").assertDoesNotExist()
            compose.onNodeWithTag("video-editor-panel-text").assertDoesNotExist()
            compose.onNodeWithTag("video-editor-panel-transitions").assertDoesNotExist()
            compose.onNodeWithTag("video-editor-panel-layers").assertDoesNotExist()
            compose.onNodeWithTag("video-editor-compare").assertExists()
            // Switching tabs shows exactly one panel at a time (no duplicates).
            tap("video-editor-tab-speed")
            compose.onNodeWithTag("video-editor-panel-speed").assertExists()
            compose.onNodeWithTag("video-editor-ramp").assertExists()
            compose.onNodeWithTag("video-editor-smooth-slowmo").assertExists()
            compose.onNodeWithTag("video-editor-panel-advanced").assertDoesNotExist()
            tap("video-editor-tab-color")
            compose.onNodeWithTag("video-editor-panel-color").assertExists()
            compose.onNodeWithTag("video-editor-panel-speed").assertDoesNotExist()
            tap("video-editor-tab-text")
            compose.onNodeWithTag("video-editor-panel-text").assertExists()
            compose.onNodeWithTag("video-editor-panel-color").assertDoesNotExist()
            tap("video-editor-tab-transitions")
            compose.onNodeWithTag("video-editor-panel-transitions").assertExists()
            compose.onNodeWithTag("video-editor-panel-text").assertDoesNotExist()
            tap("video-editor-tab-layers")
            compose.onNodeWithTag("video-editor-panel-layers").assertExists()
            compose.onNodeWithTag("video-editor-panel-transitions").assertDoesNotExist()
        }

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoEditorWorkspace(
                            session = session,
                            title = "vault.mp4",
                            saved = true,
                            playing = false,
                            landscape = false,
                            thumbs = emptyMap(),
                            monitor = { m -> Box(m.background(GlassPalette.OledBlack)) },
                            onAction = {},
                            vaultMode = true,
                            canCompare = true,
                        )
                    }
                }
            }
            pump()
            openMore()
            compose.onNodeWithTag("video-editor-more-sheet").assertExists()
            compose.onNodeWithTag("video-editor-panel-advanced").assertExists()
            compose.onNodeWithTag("video-editor-compare").assertDoesNotExist()
            tap("video-editor-tab-speed")
            compose.onNodeWithTag("video-editor-panel-speed").assertExists()
        }
    }

    @Test
    fun moreSheetTabsAndSlidersFitAtLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        try {
            val session = EditorSession.open(EditorProject.startingWith("p1", "drive.mp4", media))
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
                                onAction = {},
                            )
                        }
                    }
                }
                pump()
                openMore()
                compose.onNodeWithTag("video-editor-more-sheet").assertExists()
                compose.onNodeWithTag("video-editor-tab-advanced").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("video-editor-tab-speed").assertHeightIsAtLeast(Tokens.TouchTarget)
                tap("video-editor-tab-color")
                compose.onNodeWithTag("video-editor-color-brightness-slider").assertExists()
                compose.onNodeWithTag("video-editor-color-contrast-slider").assertExists()
                compose.onNodeWithTag("video-editor-color-saturation-slider").assertExists()
            }
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun largeTextFitsMainControlsWithinScreenBounds() {
        RuntimeEnvironment.setFontScale(1.5f)
        try {
            val session = EditorSession.open(EditorProject.startingWith("p1", "drive.mp4", media))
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
                                onAction = {},
                            )
                        }
                    }
                }
                pump()
                val rootBounds = compose.onRoot().getUnclippedBoundsInRoot()
                for (tag in listOf(
                    "video-editor-back",
                    "video-editor-undo",
                    "video-editor-export",
                    "video-editor-play",
                    "video-editor-split",
                    "video-editor-delete",
                    "video-editor-more",
                    "video-editor-start-here",
                    "video-editor-end-here",
                )) {
                    val node = compose.onNodeWithTag(tag)
                    node.assertHeightIsAtLeast(Tokens.TouchTarget)
                    val b = node.getUnclippedBoundsInRoot()
                    assertTrue("$tag right edge ${b.right} exceeds screen ${rootBounds.right}", b.right <= rootBounds.right + 1.dp)
                    assertTrue("$tag bottom edge ${b.bottom} exceeds screen ${rootBounds.bottom}", b.bottom <= rootBounds.bottom + 1.dp)
                }
            }
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun pickingARollOrSlipModeLeavesTheRange() {
        // Codex P2: after Start here and End here, a fine-trim mode from More edits the clip.
        var session = EditorSession.open(EditorProject.startingWith("p1", "drive.mp4", media))
        session = session.seek(5 * s).on(EditorAction.StartHere)
        session = session.seek(12 * s).on(EditorAction.EndHere)
        assertTrue(session.hasActiveRange)
        session = session.on(EditorAction.Mode(com.drivelift.app.feature.editor.TrimMode.ROLL))
        assertEquals(com.drivelift.app.feature.editor.EditorTool.TRIM, session.tool)
        assertEquals(com.drivelift.app.feature.editor.TrimMode.ROLL, session.trimMode)
        org.junit.Assert.assertFalse(session.hasActiveRange)
        // Start here brings the range back as it was.
        session = session.seek(5 * s).on(EditorAction.StartHere)
        assertTrue(session.hasActiveRange)
        assertEquals(12 * s, session.project.mark?.endUs)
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
