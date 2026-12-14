package com.drivelift.app.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.down
import androidx.compose.ui.test.up
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.data.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Video player PR B: holding the frame-step buttons, and the Skip time setting. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
class VideoHoldAndSkipTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun skipTimeIsClampedFromOneToSixtySeconds() {
        assertEquals(10, DEFAULT_SKIP_SECONDS)
        assertEquals(10_000L, SKIP_MS)
        assertEquals(1, clampSkipSeconds(0))
        assertEquals(1, clampSkipSeconds(-5))
        assertEquals(1, clampSkipSeconds(1))
        assertEquals(37, clampSkipSeconds(37))
        assertEquals(60, clampSkipSeconds(60))
        assertEquals(60, clampSkipSeconds(500))
        assertEquals(1_000L, skipMs(1))
        assertEquals(30_000L, skipMs(30))
        assertEquals(60_000L, skipMs(61))
        assertEquals("Back 10 seconds", skipDescription(forward = false, seconds = 10))
        assertEquals("Forward 30 seconds", skipDescription(forward = true, seconds = 30))
        assertEquals("Back 1 second", skipDescription(forward = false, seconds = 1))
        // The skip lands where the chosen time says, and stays inside the video.
        assertEquals(35_000L, skipTarget(5_000, 120_000, skipMs(30)))
        assertEquals(0L, skipTarget(5_000, 120_000, -skipMs(30)))
    }

    @Test
    fun skipTimeIsKeptAcrossRestarts() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        context.getSharedPreferences("drivelift", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        val first = Prefs(context)
        assertEquals(DEFAULT_SKIP_SECONDS, first.skipSeconds.value)
        first.setSkipSeconds(25)
        assertEquals(25, first.skipSeconds.value)
        assertEquals("A new Prefs, as after a restart, reads the saved value", 25, Prefs(context).skipSeconds.value)
        first.setSkipSeconds(0)
        assertEquals(1, first.skipSeconds.value)
        first.setSkipSeconds(900)
        assertEquals(60, Prefs(context).skipSeconds.value)
    }

    @Test
    fun holdingBackStepsAtTheLengthOfAFrameAtPointTwoSpeed() {
        assertEquals(0.2f, HOLD_SPEED)
        // 30 fps at 0.2x: a frame lasts 167 ms.
        assertEquals(167L, holdStepIntervalMs(30f))
        // A fast clip is held to the minimum and a slow one to the maximum.
        assertEquals(Tokens.Motion.VIDEO_HOLD_STEP_MIN.toLong(), holdStepIntervalMs(240f))
        assertEquals(Tokens.Motion.VIDEO_HOLD_STEP_MAX.toLong(), holdStepIntervalMs(5f))
        // Unknown frame rate uses the default.
        assertEquals(holdStepIntervalMs(DEFAULT_FRAME_RATE), holdStepIntervalMs(-1f))
    }

    @Test
    fun aTapStepsAndAHoldPlaysSlowlyWithABadgeUntilReleased() {
        val steps = mutableListOf<Boolean>()
        val holds = mutableListOf<Pair<Boolean, Boolean>>()
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoControls(
                            state = VideoUiState(
                                playing = false, position = 1_000, duration = 10_000,
                                speed = 1f, quality = qualityLabel(1920, 1080, 30f),
                            ),
                            onPlayPause = {}, onSeek = {}, onSpeed = {}, onCapture = {},
                            onStepFrame = { forward -> steps += forward },
                            onStepHold = { forward, held -> holds += forward to held },
                        )
                    }
                }
            }
            pump()
            // The touch targets stay at the full size.
            compose.onNodeWithTag("video-step-forward").assertWidthIsAtLeast(Tokens.TouchTarget).assertHeightIsAtLeast(Tokens.TouchTarget)
            compose.onNodeWithTag("video-step-back").assertWidthIsAtLeast(Tokens.TouchTarget).assertHeightIsAtLeast(Tokens.TouchTarget)

            // A tap is a single step and no hold, and no badge.
            compose.onNodeWithTag("video-step-forward").performClick()
            pump()
            assertEquals(listOf(true), steps)
            assertTrue(holds.isEmpty())
            assertEquals(0, compose.onAllNodesWithTag("video-hold-badge").fetchSemanticsNodes().size)

            // Press and hold forward: the hold starts, the 0.2x badge shows, no extra step happens.
            compose.onNodeWithTag("video-step-forward").performTouchInput { down(center) }
            pump(); pump()
            assertEquals(listOf(true to true), holds)
            assertEquals(1, compose.onAllNodesWithTag("video-hold-badge").fetchSemanticsNodes().size)
            compose.onNodeWithContentDescription("Playing forward at 0.2x").assertExists()
            // Letting go ends the hold, hides the badge and is not also a step.
            compose.onNodeWithTag("video-step-forward").performTouchInput { up() }
            pump()
            assertEquals(listOf(true to true, true to false), holds)
            assertEquals(0, compose.onAllNodesWithTag("video-hold-badge").fetchSemanticsNodes().size)
            assertEquals(listOf(true), steps)

            // Holding back reports the same, for the player to repeat single-frame steps.
            holds.clear()
            compose.onNodeWithTag("video-step-back").performTouchInput { down(center) }
            pump(); pump()
            assertEquals(listOf(false to true), holds)
            compose.onNodeWithContentDescription("Stepping back, about 0.2x").assertExists()
            compose.onNodeWithTag("video-step-back").performTouchInput { up() }
            pump()
            assertEquals(listOf(false to true, false to false), holds)
            assertEquals(listOf(true), steps)
        }
    }

    @Test
    fun theSkipButtonsFollowTheChosenSkipTime() {
        val skips = mutableListOf<Long>()
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoControls(
                            state = VideoUiState(
                                playing = false, position = 60_000, duration = 600_000,
                                speed = 1f, quality = qualityLabel(1920, 1080, 30f),
                            ),
                            onPlayPause = {}, onSeek = {}, onSpeed = {}, onCapture = {},
                            onSkip = { skips += it },
                            skipSeconds = 30,
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithContentDescription("Back 30 seconds")
                .assertWidthIsAtLeast(Tokens.TouchTarget).assertHeightIsAtLeast(Tokens.TouchTarget).performClick()
            compose.onNodeWithContentDescription("Forward 30 seconds").performClick()
            pump()
            assertEquals(listOf(-30_000L, 30_000L), skips)
            assertEquals(0, compose.onAllNodesWithTag("video-skip-dialog").fetchSemanticsNodes().size)
        }
    }

    @Test
    fun skipTimeIsInTheMoreMenuAndOpensItsDialog() {
        val changes = mutableListOf<Int>()
        val menuOpen = mutableListOf<Boolean>()
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoControls(
                            state = VideoUiState(
                                playing = false, position = 60_000, duration = 600_000,
                                speed = 1f, quality = qualityLabel(1920, 1080, 30f),
                            ),
                            onPlayPause = {}, onSeek = {}, onSpeed = {}, onCapture = {},
                            skipSeconds = 15,
                            onSkipSecondsChange = { changes += it },
                            onMenuOpenChange = { menuOpen += it },
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-more").performClick()
            pump()
            compose.onNodeWithTag("video-menu-skip").performClick()
            pump()
            assertEquals(1, compose.onAllNodesWithTag("video-skip-dialog").fetchSemanticsNodes().size)
            // The controls stay up while the dialog is open.
            assertTrue(menuOpen.last())
            compose.onNodeWithTag("video-skip-done").performClick()
            pump()
            assertEquals(listOf(15), changes)
            assertEquals(0, compose.onAllNodesWithTag("video-skip-dialog").fetchSemanticsNodes().size)
            assertEquals(false, menuOpen.last())
        }
    }

    /**
     * Issue #29: the controls can hide, or the player swap them, while a step button is held. The
     * press is then cancelled rather than lifted, and the hold must still end, once, so the player
     * puts back its speed and volume and stops repeating back steps.
     */
    @Test
    fun aHoldEndsWhenTheControlsLeaveTheScreenMidPress() {
        compose.mainClock.autoAdvance = false
        // One screen per button: the finger left down on the first would still be down on the second.
        for (forward in listOf(false, true)) {
            val tag = if (forward) "video-step-forward" else "video-step-back"
            val holds = mutableListOf<Pair<Boolean, Boolean>>()
            val shown = androidx.compose.runtime.mutableStateOf(true)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity {
                    it.setContent {
                        DriveLiftTheme {
                            if (shown.value) {
                                VideoControls(
                                    state = VideoUiState(
                                        playing = false, position = 1_000, duration = 10_000,
                                        speed = 1f, quality = qualityLabel(1920, 1080, 30f),
                                    ),
                                    onPlayPause = {}, onSeek = {}, onSpeed = {}, onCapture = {},
                                    onStepHold = { f, held -> holds += f to held },
                                )
                            }
                        }
                    }
                }
                pump()
                compose.onNodeWithTag(tag).performTouchInput { down(center) }
                pump(); pump()
                assertEquals(listOf(forward to true), holds)
                // The controls go away with the finger still down: no lift ever arrives.
                scenario.onActivity { shown.value = false }
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                pump(); pump()
                assertEquals("$tag: the controls are gone", 0, compose.onAllNodesWithTag(tag).fetchSemanticsNodes().size)
                assertEquals("$tag: the hold must end when the controls leave", listOf(forward to true, forward to false), holds)
                pump()
                assertEquals("$tag: the hold must end only once", 2, holds.size)
            }
        }
    }

    private fun pump() = repeat(6) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }
}
