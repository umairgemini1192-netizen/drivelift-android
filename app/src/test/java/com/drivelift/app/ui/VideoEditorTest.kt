package com.drivelift.app.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.test.performTouchInput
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

    private fun openTab(tag: String) = tap(tag)
    private fun backLevel() = tap("video-editor-bar-back")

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
            openTab("video-editor-tab-advanced")
            tap("video-editor-mode-roll")
            tap("video-editor-handle-out")
            tap("video-editor-plus-second")
            assertEquals(21 * s, session.selectedClip!!.endUs)
            assertEquals(30 * s, session.project.durationUs)
            tap("video-editor-panel-apply")
            // Lift the middle clip: the gap stays and the length is kept.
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
            openTab("video-editor-tab-layers")
            compose.onNodeWithTag("video-editor-paste-picture").assertIsNotEnabled()
            backLevel()
            openTab("video-editor-tab-advanced")
            tap("video-editor-copy")
            session = session.seek(10 * s)
            pump()
            backLevel()
            openTab("video-editor-tab-layers")
            tap("video-editor-paste-picture")
            assertEquals(listOf("V1", "V2"), session.project.tracks.map { it.id })
            assertEquals(30 * s, session.project.mainTrack.endUs)
            session = session.seek(15 * s)
            pump()
            // Level 3 Scale slider + Tick commit.
            tap("video-editor-sub-scale")
            compose.onNodeWithTag("video-editor-picture-scale-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(0.6f) }
            pump()
            tap("video-editor-panel-apply")
            assertEquals(0.6f, session.activeClip!!.transform.scale, 0.05f)
            // Level 3 Rotate + Turn 90 + X cancel discards uncommitted preview.
            tap("video-editor-sub-rotate")
            tap("video-editor-picture-turn-90")
            tap("video-editor-panel-apply")
            assertEquals(90f, session.activeClip!!.transform.rotationDeg, 1f)
            tap("video-editor-sub-opacity")
            compose.onNodeWithTag("video-editor-picture-opacity-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
            pump()
            tap("video-editor-panel-cancel")
            assertEquals(1.0f, session.activeClip!!.transform.opacity, 0.01f)
            // Track picker buttons use plain labels ("Main video", "Layer 1").
            compose.onNodeWithText("Main video").assertExists()
            compose.onNodeWithText("Layer 1").assertExists()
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
            openTab("video-editor-tab-speed")
            tap("video-editor-sub-speed")
            tap("video-editor-speed-50")
            tap("video-editor-panel-apply")
            assertEquals(50, session.activeClip!!.speedHundredths)
            assertEquals(60 * s, session.project.durationUs)
            tap("video-editor-sub-speed")
            compose.onNodeWithTag("video-editor-speed-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(75f) }
            pump()
            tap("video-editor-panel-apply")
            assertEquals(75, session.activeClip!!.speedHundredths)
            tap("video-editor-sub-speed")
            tap("video-editor-speed-100")
            tap("video-editor-panel-apply")
            assertEquals(30 * s, session.project.durationUs)
            backLevel()
            openTab("video-editor-tab-color")
            tap("video-editor-sub-brightness")
            compose.onNodeWithTag("video-editor-color-brightness-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(0.1f) }
            pump()
            tap("video-editor-panel-apply")
            assertEquals(0.1f, session.activeClip!!.color.brightness, 1e-4f)
            tap("video-editor-color-reset")
            assertEquals(com.drivelift.app.feature.editor.ClipColor.NONE, session.activeClip!!.color)
            backLevel()
            openTab("video-editor-tab-text")
            session = session.on(EditorAction.SaveTitle(null, "Lahore", "لاہور", 0.35f, 0.06f))
            pump()
            assertEquals(1, session.project.titles.size)
            assertEquals("لاہور", session.project.titles.single().secondText)
            tap("video-editor-title-remove")
            assertEquals(0, session.project.titles.size)
            backLevel()
            session = session.seek(15 * s)
            pump()
            tap("video-editor-split")
            openTab("video-editor-tab-transitions")
            tap("video-editor-sub-dissolve")
            compose.onNodeWithTag("video-editor-dissolve-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(1.0f) }
            pump()
            tap("video-editor-panel-apply")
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
            openTab("video-editor-tab-advanced")
            // Set range 00:05 to 00:12 using Start and End.
            session = session.seek(5 * s)
            pump()
            tap("video-editor-start-here")
            session = session.seek(12 * s)
            pump()
            tap("video-editor-end-here")
            compose.onNodeWithText("Range 00:05 to 00:12 · 7s").assertExists()
            compose.onNodeWithTag("video-editor-paste-insert").assertIsNotEnabled()
            tap("video-editor-copy")
            compose.onNodeWithTag("video-editor-message").assertTextEquals("Copied 7s")
            // Scrub to 00:20 and paste insert.
            session = session.seek(20 * s)
            pump()
            tap("video-editor-paste-insert")
            compose.onNodeWithText("00:27 / 00:37").assertExists()
            tap("video-editor-undo")
            compose.onNodeWithText("00:20 / 00:30").assertExists()
            tap("video-editor-paste-overwrite")
            compose.onNodeWithText("00:27 / 00:30").assertExists()
            compose.onNodeWithTag("video-editor-redo").assertIsNotEnabled()
            assertEquals(30 * s, session.project.durationUs)
            tap("video-editor-mode-trim")
            tap("video-editor-handle-out")
            tap("video-editor-minus-second")
            tap("video-editor-panel-apply")
            assertEquals(29 * s, session.project.durationUs)
        }
    }

    @Test
    fun mainScreenStaysSimpleWithTransportAboveTimelineAndLevelOneBar() {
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
            compose.onNodeWithTag("video-editor-redo").assertExists()
            compose.onNodeWithTag("video-editor-export").assertExists()
            compose.onNodeWithTag("video-editor-bottom-bar").assertExists()
            compose.onNodeWithTag("video-editor-level-1").assertExists()
            compose.onNodeWithTag("video-editor-more").assertDoesNotExist()
            compose.onNodeWithTag("video-editor-more-sheet").assertDoesNotExist()

            // Split sits right beside Play on the same row.
            val playBounds = compose.onNodeWithTag("video-editor-play").getUnclippedBoundsInRoot()
            val splitBounds = compose.onNodeWithTag("video-editor-split").getUnclippedBoundsInRoot()
            assertTrue("Split should sit to the right of Play", splitBounds.left >= playBounds.right)
            assertEquals(playBounds.top.value, splitBounds.top.value, 4f)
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
            openTab("video-editor-tab-advanced")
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
    fun bottomBarSlidesBetweenLevelsAndHidesCompareInVaultMode() {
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
            val tabTags = listOf(
                "video-editor-tab-advanced",
                "video-editor-tab-speed",
                "video-editor-tab-color",
                "video-editor-tab-text",
                "video-editor-tab-transitions",
                "video-editor-tab-layers",
            )
            tabTags.forEach { compose.onNodeWithTag(it).assertExists() }
            val bounds = tabTags.map { compose.onNodeWithTag(it).getUnclippedBoundsInRoot() }
            for (i in 0 until bounds.size - 1) {
                assertTrue("Tab $i should precede tab ${i + 1}", bounds[i + 1].left > bounds[i].left)
            }
            openTab("video-editor-tab-advanced")
            compose.onNodeWithTag("video-editor-bar-back").assertExists()
            compose.onNodeWithTag("video-editor-compare").assertExists()
            backLevel()
            compose.onNodeWithTag("video-editor-level-1").assertExists()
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
            openTab("video-editor-tab-advanced")
            compose.onNodeWithTag("video-editor-compare").assertDoesNotExist()
        }
    }

    @Test
    fun bottomBarAndSlidersFitAtLargeText() {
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
                compose.onNodeWithTag("video-editor-tab-advanced").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("video-editor-tab-speed").assertHeightIsAtLeast(Tokens.TouchTarget)
                openTab("video-editor-tab-color")
                tap("video-editor-sub-brightness")
                compose.onNodeWithTag("video-editor-level-3").assertExists()
                compose.onNodeWithTag("video-editor-color-brightness-slider").assertExists()
                compose.onNodeWithTag("video-editor-panel-apply").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("video-editor-panel-cancel").assertHeightIsAtLeast(Tokens.TouchTarget)
            }
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun aiToolsOpenFromTheBottomBarNotASheet() {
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
            // AI tools is the last Level 1 item; its tools open in the Level 3 panel under the
            // timeline, and no More sheet exists.
            compose.onNodeWithTag("video-editor-more").assertDoesNotExist()
            openTab("video-editor-tab-ai")
            tap("video-editor-sub-ai")
            compose.onNodeWithTag("video-editor-level-3").assertExists()
            compose.onNodeWithTag("video-editor-panel-ai", useUnmergedTree = true).assertExists()
            // Person only sits beside it in the same AI tools group.
            tap("video-editor-panel-cancel")
            tap("video-editor-sub-person")
            compose.onNodeWithTag("video-editor-person-scan", useUnmergedTree = true).assertExists()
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
                    "video-editor-export",
                    "video-editor-play",
                    "video-editor-split",
                    "video-editor-delete",
                    "video-editor-undo",
                    "video-editor-redo",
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

    /**
     * Every button on every editor tab is tapped once (owner report, 23 December 2026 PKT: Crop and
     * Keyframe opened nothing). Each tap must keep the editor on screen, and Crop, Keyframe, the
     * frame and second steps and the zoom buttons must each do something.
     */
    @Test
    fun everyEditorButtonCanBeTapped() {
        val base = EditorSession.open(EditorProject.startingWith("p1", "drive.mp4", media))
            .seek(10 * s).split().seek(5 * s).selectAt(5 * s)
        var session by mutableStateOf(base)
        var nav by mutableStateOf(com.drivelift.app.feature.editor.EditorUiNavState())
        val seen = mutableListOf<EditorAction>()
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
                            onAction = { a ->
                                seen += a
                                session = session.on(a)
                            },
                            navState = nav,
                            onNavStateChange = { n -> nav = n },
                            stepSeconds = 5,
                            onStepSecondsChange = {},
                        )
                    }
                }
            }
            pump()
            var tapped = 0
            for (cat in com.drivelift.app.feature.editor.EditorBarCategory.entries) {
                session = base
                nav = com.drivelift.app.feature.editor.EditorUiNavState().enterCategory(cat)
                pump()
                val row = "video-editor-level-2-${cat.name.lowercase()}"
                val tags = compose.onAllNodes(androidx.compose.ui.test.hasParent(androidx.compose.ui.test.hasTestTag(row)), useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .mapNotNull { n -> n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { null } }
                    .filter { it != "video-editor-bar-back" }
                assertTrue("No buttons on $cat", tags.isNotEmpty())
                for (tag in tags) {
                    session = base
                    nav = com.drivelift.app.feature.editor.EditorUiNavState().enterCategory(cat)
                    pump()
                    val node = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
                    if (node.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)) continue
                    compose.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
                    pump()
                    compose.onNodeWithTag("video-editor").assertExists()
                    tapped++
                }
            }
            assertTrue("Only $tapped buttons were tapped", tapped >= 30)
            assertTrue(seen.any { it == EditorAction.OpenCrop })
            assertTrue(seen.any { it == EditorAction.AddKeyframe })
            // Keyframe says what it did.
            session = base
            nav = com.drivelift.app.feature.editor.EditorUiNavState().enterCategory(com.drivelift.app.feature.editor.EditorBarCategory.LAYERS)
            pump()
            tap("video-editor-keyframe-add")
            compose.onNodeWithTag("video-editor-message").assertExists()
            // Frame and second steps beside the time, and the timeline's zoom buttons.
            session = base
            nav = com.drivelift.app.feature.editor.EditorUiNavState()
            pump()
            seen.clear()
            tap("video-editor-step-back-frame")
            tap("video-editor-step-forward-frame")
            tap("video-editor-step-forward-seconds")
            assertEquals(10 * s, session.project.playheadUs)
            tap("video-editor-step-back-seconds")
            assertEquals(5 * s, session.project.playheadUs)
            assertTrue(seen.contains(EditorAction.Frame(forward = false)))
            assertTrue(seen.contains(EditorAction.Frame(forward = true)))
            tap("video-editor-timeline-zoom-in")
            tap("video-editor-timeline-zoom-out")
            compose.onNodeWithTag("video-editor-timeline").assertExists()
        }
    }

    @Test
    fun timelineDragFromZeroOnFortyOneSecondVideoMovesAndStaysOnRelease() {
        val longMedia = EditorMedia("m41", "content://media/41", "clip41.mp4", 41 * s, 1_000L, 5L)
        var session by mutableStateOf(EditorSession.open(EditorProject.startingWith("p41", "clip41.mp4", longMedia)))
        val seenPlayheads = mutableListOf<Long>()
        var ended = false
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        EditorTimeline(
                            session = session,
                            thumbs = emptyMap(),
                            onAction = { action ->
                                session = session.on(action)
                                when (action) {
                                    is EditorAction.Seek -> seenPlayheads += action.us
                                    is EditorAction.EndScrub -> ended = true
                                    else -> Unit
                                }
                            },
                            modifier = androidx.compose.ui.Modifier
                                .fillMaxWidth()
                                .height(Tokens.EditorTimelineHeight),
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-editor-timeline").performTouchInput {
                down(Offset(width * 0.75f, height * 0.55f))
                repeat(20) {
                    moveBy(Offset(-12f, 0f))
                }
                up()
            }
            pump()
            assertTrue("Expected EndScrub on release", ended)
            assertTrue("Expected seek updates during drag, got $seenPlayheads", seenPlayheads.size >= 5)
            assertTrue("Drag snapped back to 0:00: $seenPlayheads", seenPlayheads.none { it == 0L })
            assertTrue("Expected playhead past 2 s after drag, got ${session.project.playheadUs}", session.project.playheadUs >= 2 * s)
        }
    }

    @Test
    fun doubleTapResetDialogOffersKeepOrClearAndUndoRestores() {
        var keepTapped = false
        var clearTapped = false
        var dismissed = false
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        EditorDoubleTapResetDialog(
                            keyframeCount = 3,
                            onKeepKeyframes = { keepTapped = true },
                            onClearKeyframes = { clearTapped = true },
                            onDismiss = { dismissed = true },
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-editor-double-tap-reset-dialog").assertExists()
            tap("video-editor-reset-keep-keys")
            assertTrue(keepTapped)
            tap("video-editor-reset-clear-keys")
            assertTrue(clearTapped)
            tap("video-editor-reset-cancel")
            assertTrue(dismissed)
        }
        val session = EditorSession.open(EditorProject.startingWith("pk", "clip.mp4", media))
            .seek(0L).addKeyframeHere()
            .seek(5 * s).setClipTransform(com.drivelift.app.feature.editor.ClipTransform(scale = 2f))
        val kept = session.on(EditorAction.ResetPictureKeepKeyframes)
        assertEquals(2, kept.project.mainTrack.clips.single().keyframes.size)
        val cleared = kept.on(EditorAction.ResetPicture)
        assertTrue(cleared.project.mainTrack.clips.single().keyframes.isEmpty())
        assertEquals(2, cleared.undo().project.mainTrack.clips.single().keyframes.size)
    }

    @Test
    fun rotationWheelTypesExactAngleStraightensAndSharesWithCrop() {
        var angle by mutableStateOf(0f)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        EditorRotationWheel(
                            degrees = angle,
                            onDegreesChange = { angle = it },
                            minDeg = -180f,
                            maxDeg = 360f,
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-editor-rotation-input")
                .performSemanticsAction(SemanticsActions.SetText) { it(androidx.compose.ui.text.AnnotatedString("1.4")) }
            pump()
            assertEquals(1.4f, angle, 0.001f)
            compose.onNodeWithTag("video-editor-rotation-angle").assertTextEquals("1.4°")
            tap("video-editor-rotation-straighten")
            assertEquals(0f, angle, 0.001f)
        }
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        EditorCropScreen(
                            initialCrop = com.drivelift.app.feature.editor.ClipCrop.NONE,
                            sourceAspect = 16f / 9f,
                            previewContent = { m -> Box(m.background(GlassPalette.OledBlack)) },
                            onConfirm = {},
                            onCancel = {},
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-editor-crop-straighten").assertExists()
            compose.onNodeWithTag("video-editor-crop-angle-input").assertExists()
        }
    }

    @Test
    fun perPropertyKeyframeBarAddsJumpsSetsHoldAndDeletes() {
        var session by mutableStateOf(EditorSession.open(EditorProject.startingWith("kf1", "clip.mp4", media)))
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        EditorPropertyKeyframeBar(
                            session = session,
                            property = com.drivelift.app.feature.editor.KeyframeProperty.SCALE,
                            onAction = { a -> session = session.on(a) },
                        )
                    }
                }
            }
            pump()
            tap("video-editor-kf-diamond-scale")
            assertEquals(1, session.activeClip!!.propertyKeys.size)
            tap("video-editor-kf-ease-hold")
            assertEquals(com.drivelift.app.feature.editor.KeyframeEase.HOLD, session.activeClip!!.propertyKeys.single().ease)
            session = session.seek(10 * s)
            pump()
            tap("video-editor-kf-diamond-scale")
            assertEquals(2, session.activeClip!!.propertyKeys.size)
            tap("video-editor-kf-prev")
            assertEquals(0L, session.project.playheadUs)
            tap("video-editor-kf-next")
            assertEquals(10 * s, session.project.playheadUs)
            session = session.seek(20 * s)
            pump()
            // Still deletes the selected 10 s keyframe without landing exactly on it.
            tap("video-editor-kf-delete")
            assertEquals(1, session.activeClip!!.propertyKeys.size)
            assertEquals(0L, session.activeClip!!.propertyKeys.single().sourceUs)
        }
    }

    @Test
    fun trimRollSlipSlideShowHintsAndDualInOutFrames() {
        val base = EditorSession.open(EditorProject.startingWith("eh1", "clip.mp4", media))
            .seek(10 * s).split().seek(5 * s).selectAt(5 * s)
        var session by mutableStateOf(base)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoEditorWorkspace(
                            session = session,
                            title = "clip.mp4",
                            saved = true,
                            playing = false,
                            landscape = false,
                            thumbs = emptyMap(),
                            monitor = { m ->
                                Box(m.background(GlassPalette.OledBlack)) {
                                    EditorDualEdgeFrames(
                                        leftLabel = "In",
                                        leftTimeUs = 2 * s,
                                        leftFrame = null,
                                        rightLabel = "Out",
                                        rightTimeUs = 8 * s,
                                        rightFrame = null,
                                    )
                                }
                            },
                            onAction = { a -> session = session.on(a) },
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-editor-edge-frame").assertExists()
            compose.onNodeWithTag("video-editor-edge-frame-in").assertExists()
            compose.onNodeWithTag("video-editor-edge-frame-out").assertExists()
            openTab("video-editor-tab-advanced")
            for ((tag, mode) in listOf(
                "video-editor-mode-trim" to com.drivelift.app.feature.editor.TrimMode.TRIM,
                "video-editor-mode-roll" to com.drivelift.app.feature.editor.TrimMode.ROLL,
                "video-editor-mode-slip" to com.drivelift.app.feature.editor.TrimMode.SLIP,
                "video-editor-mode-slide" to com.drivelift.app.feature.editor.TrimMode.SLIDE,
            )) {
                tap(tag)
                compose.onNodeWithTag("video-editor-trim-hint").assertTextEquals(mode.hint())
                tap("video-editor-panel-cancel")
            }
        }
    }
}
