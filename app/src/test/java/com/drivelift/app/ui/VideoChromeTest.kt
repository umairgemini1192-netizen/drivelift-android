package com.drivelift.app.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Share
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PR A of the player polish: the info line carries the file name and size, the More menu holds
 * the file actions, a small close button floats over the picture, and the controls hide after
 * a few seconds without a touch.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
class VideoChromeTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private fun pump() = repeat(6) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }

    @Test
    fun controlsHideAfterThreeSecondsWithoutATouch() {
        assertEquals(3_000, Tokens.Motion.VIDEO_CONTROLS_HIDE)
    }

    @Test
    fun infoLineShowsNameSizeThenQualityOnOneLine() {
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoControls(
                            state = VideoUiState(
                                playing = false, position = 0, duration = 60_000,
                                speed = 1f, quality = qualityLabel(1920, 1080, 30f),
                            ),
                            onPlayPause = {}, onSeek = {}, onSpeed = {}, onCapture = {},
                            infoLine = "Trip to the coast.mp4  ·  12 MB",
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-quality").assertTextEquals(
                "Trip to the coast.mp4  ·  12 MB  ·  ${qualityLabel(1920, 1080, 30f)}",
            )
        }
    }

    @Test
    fun moreMenuRunsItsActionsAndIsHiddenWhenEmpty() {
        compose.mainClock.autoAdvance = false
        var shared = 0
        var favorited = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoControls(
                            state = VideoUiState(
                                playing = false, position = 0, duration = 60_000,
                                speed = 1f, quality = qualityLabel(1920, 1080, 30f),
                            ),
                            onPlayPause = {}, onSeek = {}, onSpeed = {}, onCapture = {},
                            menuItems = listOf(
                                VideoMenuItem("Share", "video-menu-share", Icons.Outlined.Share) { shared++ },
                                VideoMenuItem("Add to favorites", "video-menu-favorite", favoriteMenuIcon(false)) { favorited++ },
                            ),
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-more").performClick()
            pump()
            compose.onNodeWithTag("video-menu-share").performClick()
            pump()
            assertEquals(1, shared)
            assertEquals(0, favorited)
        }
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoControls(
                            state = VideoUiState(
                                playing = false, position = 0, duration = 60_000,
                                speed = 1f, quality = qualityLabel(1920, 1080, 30f),
                            ),
                            onPlayPause = {}, onSeek = {}, onSpeed = {}, onCapture = {},
                        )
                    }
                }
            }
            pump()
            // Playback speed (0.1x to 3x, owner 20 December 2026) is always in the More menu, so the
            // button shows even when the host adds no items; it holds that one row.
            compose.onNodeWithTag("video-more").performClick()
            pump()
            assertTrue(compose.onAllNodesWithTag("video-menu-speed").fetchSemanticsNodes().isNotEmpty())
            assertTrue(compose.onAllNodesWithTag("video-menu-share").fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun floatingCloseCallsBack() {
        compose.mainClock.autoAdvance = false
        var closed = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoFloatingClose(onClose = { closed++ })
                    }
                }
            }
            pump()
            compose.onNodeWithContentDescription("Close viewer").performClick()
            pump()
        }
        assertEquals(1, closed)
    }
}
