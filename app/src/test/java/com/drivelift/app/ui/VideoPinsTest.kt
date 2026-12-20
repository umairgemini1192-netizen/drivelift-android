package com.drivelift.app.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Quick shortcuts and the floating strip (player brief stage 5, row UI-03 as rules). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class VideoPinsTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private fun pump() = repeat(6) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }

    @Test
    fun pinsAreAddedUpToFourMovedWithoutDraggingAndRestored() {
        assertEquals(DEFAULT_PINS, togglePin(DEFAULT_PINS, "video-pro-repeat"))
        val three = togglePin(DEFAULT_PINS, "video-pro-rotate")
        assertEquals(listOf("video-pro-capture", "video-pro-fullscreen", "video-pro-turn"), three)
        val four = togglePin(three, "video-pro-repeat")
        assertEquals("video-pro-repeat", four.last())
        assertEquals(listOf("video-pro-capture", "video-pro-fullscreen", "video-pro-repeat", "video-pro-turn"), movePin(four, "video-pro-repeat", -1))
        assertEquals(four, movePin(four, "video-pro-repeat", 1))
        assertEquals(four, movePin(four, "video-pro-unknown", -1))
        assertEquals(four, decodePins(encodePins(four)))
        assertEquals(DEFAULT_PINS, decodePins(null))
        assertEquals(emptyList<String>(), decodePins(""))
        assertEquals(listOf("video-pro-capture"), decodePins("x,video-pro-capture,video-pro-capture"))
    }

    @Test
    fun theStripSettlesInsideAndSnapsToSidesOrMiddle() {
        assertEquals(FloatSpot(0f, 0.3f), settleFloat(FloatSpot(0.08f, 0.3f)))
        assertEquals(FloatSpot(0.5f, 1f), settleFloat(FloatSpot(0.55f, 1.4f)))
        assertEquals(FloatSpot(1f, 0f), settleFloat(FloatSpot(1.3f, -2f)))
        assertEquals(FloatSpot(0.3f, 0.5f), settleFloat(FloatSpot(0.3f, 0.5f)))
        assertEquals(FloatSpot(0.25f, 0.5f), floatSpotFrom(100f, 200f, 400f, 400f))
        assertEquals(FloatSpot(0.5f, 1f), floatSpotFrom(10f, 10f, 0f, 0f))
        assertEquals(FloatSpot(0.3f, 0.5f), decodeFloat(encodeFloat(FloatSpot(0.3f, 0.5f))))
        assertEquals(DEFAULT_FLOAT_SPOT, decodeFloat("nonsense"))
    }

    @Test
    fun aPinnedActionShowsInQuickAndQuickShortcutsChangesThem() {
        var pins by mutableStateOf(listOf("video-pro-repeat", "video-pro-capture"))
        var expanded by mutableStateOf(false)
        var tab by mutableStateOf(ProTab.UTILITIES)
        var repeats = 0
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoControls(
                            state = VideoUiState(playing = true, position = 12_000, duration = 88_000, speed = 1f, quality = qualityLabel(1920, 1080, 24f)),
                            onPlayPause = {}, onSeek = {}, onSpeed = {}, onCapture = {},
                            expanded = expanded,
                            onExpandedChange = { e -> expanded = e },
                            proTab = tab,
                            onProTab = { t -> tab = t },
                            proActions = listOf(ProAction(ProTab.PLAYBACK, "Repeat video", "video-pro-repeat", Icons.Outlined.Repeat) { repeats++ }),
                            pins = pins,
                            onPinsChange = { p -> pins = p },
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-pin-repeat").performClick()
            pump()
            assertEquals(1, repeats)
            // Full screen is not pinned now, and is still on its Pro page.
            compose.onNodeWithTag("video-fullscreen-toggle").assertDoesNotExist()
            compose.onNodeWithTag("video-expand").performClick()
            pump()
            compose.onNodeWithTag("video-pro-tab-display").performSemanticsAction(SemanticsActions.OnClick)
            pump()
            compose.onNodeWithTag("video-pro-fullscreen").assertExists()
            compose.onNodeWithTag("video-pro-tab-utilities").performSemanticsAction(SemanticsActions.OnClick)
            pump()
            compose.onNodeWithTag("video-pro-pins").performSemanticsAction(SemanticsActions.OnClick)
            pump()
            compose.onNodeWithTag("video-pin-option-repeat").performClick()
            pump()
            assertEquals(listOf("video-pro-capture"), pins)
            compose.onNodeWithTag("video-pins-reset").performClick()
            pump()
            assertEquals(DEFAULT_PINS, pins)
            compose.onNodeWithTag("video-pins-done").performClick()
            pump()
        }
    }

    @Test
    fun floatingShowsTheTransportWithGripAndDock() {
        var floating by mutableStateOf(true)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoControls(
                            state = VideoUiState(playing = false, position = 12_000, duration = 88_000, speed = 1f, quality = qualityLabel(1920, 1080, 24f)),
                            onPlayPause = {}, onSeek = {}, onSpeed = {}, onCapture = {},
                            floating = floating,
                            onFloatingChange = { f -> floating = f },
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-float-grip").assertExists()
            compose.onNodeWithTag("video-skip-back").assertExists()
            compose.onNodeWithTag("video-step-forward").assertExists()
            compose.onNodeWithTag("video-elapsed").assertDoesNotExist()
            compose.onNodeWithTag("video-toolbar").assertDoesNotExist()
            compose.onNodeWithTag("video-float-dock").performClick()
            pump()
            assertFalse(floating)
            compose.onNodeWithTag("video-elapsed").assertExists()
            compose.onNodeWithTag("video-float-grip").assertDoesNotExist()
        }
    }

    // Codex on PR #219: a saved shortcut this video doesn't offer can still be removed.
    @Test
    fun aSavedShortcutNotOfferedHereCanBeRemoved() {
        var pins by mutableStateOf(listOf("video-pro-repeat", "video-pro-clip", "video-pro-capture", "video-pro-compare"))
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        PinsDialog(
                            choices = listOf(
                                ProAction(ProTab.PLAYBACK, "Repeat video", "video-pro-repeat", Icons.Outlined.Repeat) {},
                                ProAction(ProTab.UTILITIES, "Capture", "video-pro-capture", Icons.Outlined.Repeat) {},
                            ),
                            pins = pins,
                            onChange = { p -> pins = p },
                            onDismiss = {},
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-pin-remove-clip").performSemanticsAction(SemanticsActions.OnClick)
            pump()
            assertEquals(listOf("video-pro-repeat", "video-pro-capture", "video-pro-compare"), pins)
            compose.onNodeWithTag("video-pin-remove-compare").performSemanticsAction(SemanticsActions.OnClick)
            pump()
            assertEquals(listOf("video-pro-repeat", "video-pro-capture"), pins)
            assertEquals("Clip", pinLabel("video-pro-clip"))
        }
    }
}
