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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.IntSize
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.data.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Player fixes for preview.55 (owner's phone test): Fit/Fill is remembered, the corners button
 * really changes the layout (not only its icon), every More row has an icon, and a second video
 * opens full screen again.
 *
 * Not covered here, only checkable on a phone: that Android actually hides and shows the status
 * and navigation bars (Robolectric does not model system bar visibility).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
class VideoViewerFixesTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private fun pump() = repeat(6) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }

    private fun size(tag: String): IntSize = compose.onNodeWithTag(tag).fetchSemanticsNode().size

    /** The real controls and the real stage frame, driven by the same full screen state the player uses. */
    private fun androidx.activity.ComponentActivity.showStage(videoKey: androidx.compose.runtime.State<String>) {
        setContent {
            DriveLiftTheme {
                val fullScreen = rememberVideoFullScreen(videoKey.value)
                Box(Modifier.fillMaxSize().testTag("root")) {
                    Box(Modifier.fillMaxSize().videoStageFrame(fullScreen.value).testTag("stage"))
                    VideoControls(
                        state = VideoUiState(
                            playing = false, position = 0, duration = 60_000,
                            speed = 1f, quality = qualityLabel(1920, 1080, 30f),
                        ),
                        onPlayPause = {}, onSeek = {}, onSpeed = {}, onCapture = {},
                        fullScreen = fullScreen.value,
                        onToggleFullScreen = { fullScreen.value = !fullScreen.value },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
    }

    @Test
    fun cornersButtonReallyLeavesAndReentersFullScreenLayout() {
        compose.mainClock.autoAdvance = false
        val key = mutableStateOf("video-a")
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.showStage(key) }
            pump()
            val root = size("root")
            assertEquals("Opens full screen: the stage is the whole window", root, size("stage"))
            compose.onNodeWithContentDescription("Exit full screen").assertExists()

            compose.onNodeWithTag("video-fullscreen-toggle").performClick()
            pump()
            val windowed = size("stage")
            assertTrue("Windowed stage is narrower than the window", windowed.width < root.width)
            assertTrue("Windowed stage is shorter than the window", windowed.height < root.height)
            compose.onNodeWithContentDescription("Enter full screen").assertExists()

            compose.onNodeWithTag("video-fullscreen-toggle").performClick()
            pump()
            assertEquals("Entering full screen again fills the window", root, size("stage"))
            compose.onNodeWithContentDescription("Exit full screen").assertExists()
        }
    }

    /** The X in the windowed state: inside the rounded frame, clear of its corner, a 48 dp target. */
    @Test
    fun windowedCloseButtonSitsInsideTheFrameCorner() {
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        Box(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxSize().videoStageFrame(false).testTag("stage"))
                            VideoFloatingClose(onClose = {}, framed = true, modifier = Modifier.align(Alignment.TopStart))
                        }
                    }
                }
            }
            pump()
            val density = ApplicationProvider.getApplicationContext<android.content.Context>().resources.displayMetrics.density
            val stage = compose.onNodeWithTag("stage").fetchSemanticsNodes().single().boundsInRoot
            val close = compose.onNodeWithTag("video-close").fetchSemanticsNodes().single().boundsInRoot
            val inset = close.left - stage.left
            val cornerRadius = 20f * density
            assertTrue("48 dp wide target", close.width >= 48f * density - 1f)
            assertTrue("48 dp tall target", close.height >= 48f * density - 1f)
            // Past the corner arc on both axes, so the whole button is in the straight part of the frame.
            assertTrue("Left of the button is inside the frame", inset > 0f)
            assertTrue("Top of the button is inside the frame", close.top - stage.top > 0f)
            // The circle's centre is past the corner arc's centre and a full circle radius (22 dp) from
            // both edges, so the whole circle is in the straight part of the frame and the rounded
            // corner never cuts it.
            val centre = inset + 24f * density
            assertTrue("Circle is clear of the corner arc", centre >= cornerRadius && centre >= 22f * density)
            assertTrue("Same inset on both axes", kotlin.math.abs(inset - (close.top - stage.top)) < 1f)
        }
    }

    @Test
    fun aSecondVideoOpensFullScreenEvenAfterTheFirstWasWindowed() {
        compose.mainClock.autoAdvance = false
        val key = mutableStateOf("video-a")
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.showStage(key) }
            pump()
            val root = size("root")
            compose.onNodeWithTag("video-fullscreen-toggle").performClick()
            pump()
            assertNotEquals("First video is windowed", root, size("stage"))

            compose.runOnUiThread {
                key.value = "video-b"
                // A write made outside the input pipeline is only seen by the Recomposer once
                // apply notifications are sent.
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            }
            pump()
            assertEquals("Second video opens full screen", root, size("stage"))
            compose.onNodeWithContentDescription("Exit full screen").assertExists()
            assertTrue(DEFAULT_VIDEO_FULL_SCREEN)
        }
    }

    @Test
    fun everyMoreRowHasItsIconAndFavoriteIsStateCorrect() {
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
                            onToggleFitFill = {},
                            menuItems = listOf(
                                VideoMenuItem("Share", "video-menu-share", Icons.Outlined.Share) {},
                                VideoMenuItem("Add to favorites", "video-menu-favorite", favoriteMenuIcon(false)) {},
                                VideoMenuItem("Move to trash", "video-menu-delete", Icons.Outlined.DeleteOutline) {},
                                VideoMenuItem("Open in another app", "video-menu-open", Icons.AutoMirrored.Outlined.OpenInNew) {},
                            ),
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-more").performClick()
            pump()
            for (tag in listOf("video-menu-fit", "video-menu-share", "video-menu-favorite", "video-menu-delete", "video-menu-open")) {
                compose.onNodeWithTag("$tag-icon", useUnmergedTree = true).assertExists()
            }
        }
        assertNotEquals("Favorite icon differs by state", favoriteMenuIcon(true), favoriteMenuIcon(false))
        assertEquals(Icons.Filled.Favorite, favoriteMenuIcon(true))
        assertEquals(Icons.Outlined.FavoriteBorder, favoriteMenuIcon(false))
    }

    @Test
    fun fitFillChoiceIsRememberedAndFreshInstallIsFill() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        context.getSharedPreferences("drivelift", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        assertTrue("Fresh install opens videos in Fill", Prefs(context).videoFill.value)
        assertTrue(Prefs.DEFAULT_VIDEO_FILL)

        Prefs(context).setVideoFill(false)
        assertEquals("Fit is remembered by a new Prefs (a restart)", false, Prefs(context).videoFill.value)
        Prefs(context).setVideoFill(true)
        assertEquals(true, Prefs(context).videoFill.value)
    }
}
