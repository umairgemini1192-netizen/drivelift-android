package com.drivelift.app.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Share
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The player brief's stage 1 (20 December 2026): Cinema, Quick and Pro, with every action kept and
 * reachable from a named Pro page.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class VideoLevelsTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private fun pump() = repeat(6) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }

    private var repeats = 0
    private var shared = 0
    private var rotations = 0

    /** The controls with Pro open on [page]; each page is shown in its own window. */
    private fun onPage(page: ProTab, expandedAtStart: Boolean = true, body: (expanded: () -> Boolean) -> Unit) {
        var expanded by mutableStateOf(expandedAtStart)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoControls(
                            state = VideoUiState(playing = true, position = 12_000, duration = 88_000, speed = 1f, quality = qualityLabel(1920, 1080, 24f)),
                            onPlayPause = {}, onSeek = {}, onSpeed = {}, onCapture = {},
                            onRotate = { rotations++ },
                            onToggleFitFill = {},
                            infoLine = "A_very_long_holiday_video_name.mp4  ·  120 MB",
                            menuItems = listOf(VideoMenuItem("Share", "video-menu-share", Icons.Outlined.Share) { shared++ }),
                            expanded = expanded,
                            onExpandedChange = { e -> expanded = e },
                            proTab = page,
                            proActions = listOf(ProAction(ProTab.PLAYBACK, "Repeat video", "video-pro-repeat", Icons.Outlined.Repeat) { repeats++ }),
                        )
                    }
                }
            }
            pump()
            body { expanded }
        }
    }

    @Test
    fun expandOpensSixNamedPagesWithEveryActionAndCollapseGoesBack() {
        // Quick: the five transport buttons and Expand; no tool pages. Expand opens Pro, Collapse goes back.
        onPage(ProTab.PLAYBACK, expandedAtStart = false) { expanded ->
            for (tag in listOf("video-step-back", "video-skip-back", "video-skip-forward", "video-step-forward", "video-expand", "video-handle")) {
                compose.onNodeWithTag(tag).assertExists()
            }
            assertTrue(compose.onAllNodesWithTag("video-pro").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag("video-expand").performClick()
            pump()
            assertTrue(expanded())
            for (t in ProTab.entries) compose.onNodeWithTag("video-pro-tab-${t.name.lowercase()}").assertHeightIsAtLeast(Tokens.TouchTarget)
            // Playback: every speed and the host's Repeat.
            compose.onNodeWithTag("video-pro-speed-0.1x").assertExists()
            compose.onNodeWithTag("video-pro-speed-3x").assertExists()
            compose.onNodeWithTag("video-pro-repeat").performClick()
            pump()
            assertEquals(1, repeats)
            compose.onNodeWithTag("video-collapse").performClick()
            pump()
            assertTrue(!expanded())
            assertTrue(compose.onAllNodesWithTag("video-pro").fetchSemanticsNodes().isEmpty())
        }
        // Display: Rotate the screen and Turn the picture are separate actions.
        onPage(ProTab.DISPLAY) {
            compose.onNodeWithTag("video-pro-turn").assertExists()
            compose.onNodeWithTag("video-pro-fullscreen").assertExists()
            compose.onNodeWithTag("video-pro-fit").assertExists()
            compose.onNodeWithTag("video-pro-rotate").performClick()
            pump()
            assertEquals(1, rotations)
        }
        // File: the whole name and the host's own actions.
        onPage(ProTab.FILE) {
            compose.onNodeWithText("A_very_long_holiday_video_name.mp4", substring = true).assertExists()
            compose.onNodeWithTag("video-pro-share").performClick()
            pump()
            assertEquals(1, shared)
        }
        // Precision: Go to time opens its dialog. Typed times are checked in theHandleAndTypedTimes;
        // typing into a dialog's field keeps Robolectric from reaching idle.
        onPage(ProTab.PRECISION) {
            compose.onNodeWithTag("video-pro-go-to-time").performClick()
            pump()
            compose.onNodeWithTag("video-go-to-time-field").assertExists()
            compose.onNodeWithTag("video-go-to-time-go").assertIsNotEnabled()
        }
    }

    @Test
    fun aHostWithoutProToolsKeepsTheCompactPanelOnly() {
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoControls(
                            state = VideoUiState(playing = false, position = 0, duration = 60_000, speed = 1f, quality = "Original quality"),
                            onPlayPause = {}, onSeek = {}, onSpeed = {}, onCapture = {},
                        )
                    }
                }
            }
            pump()
            assertTrue(compose.onAllNodesWithTag("video-expand").fetchSemanticsNodes().isEmpty())
            assertTrue(compose.onAllNodesWithTag("video-handle").fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun theHandleAndTypedTimes() {
        assertEquals(true, handleDragResult(-40f, 30f))
        assertEquals(false, handleDragResult(40f, 30f))
        assertNull(handleDragResult(10f, 30f))
        assertEquals(75_000L, parsePlaybackTime("75"))
        assertEquals(75_000L, parsePlaybackTime("1:15"))
        assertEquals(75_500L, parsePlaybackTime("1:15.5"))
        assertEquals(3_723_000L, parsePlaybackTime("1:02:03"))
        assertNull(parsePlaybackTime(""))
        assertNull(parsePlaybackTime("1:75"))
        assertNull(parsePlaybackTime("a:10"))
        assertNull(parsePlaybackTime("-5"))
        assertNull(parsePlaybackTime("1::2"))
    }
}
