package com.drivelift.app.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntSize
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * The seek bar, speeds and picture gestures from the owner's player asks of 20 December 2026:
 * "Video seeker should have 5 sec marks, instead of ball type marker use I vertical easy to move",
 * "0.5x should have more options from very least", and the brief's gesture table.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class VideoSeekAndGesturesTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private fun pump() = repeat(6) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }

    // Brief SK-01: an 88-second clip has marks at 5 through 85 seconds, exactly 17, ends apart.
    @Test
    fun anEightyEightSecondClipHasSeventeenMarks() {
        val ticks = fiveSecondTicks(0L, 88_000L)
        assertEquals(17, ticks.size)
        assertEquals(5_000L, ticks.first())
        assertEquals(85_000L, ticks.last())
    }

    // Brief SK-02: short, exact, unknown and long videos.
    @Test
    fun marksNeverInventATailOrRepeatTheEnds() {
        assertTrue(fiveSecondTicks(0L, 3_000L).isEmpty())
        assertTrue(fiveSecondTicks(0L, 5_000L).isEmpty())
        assertEquals(listOf(5_000L, 10_000L), fiveSecondTicks(0L, 15_000L))
        assertEquals(12, fiveSecondTicks(0L, 61_000L).size)
        assertTrue(fiveSecondTicks(0L, 0L).isEmpty())
        assertTrue(fiveSecondTicks(0L, -1L).isEmpty())
        // Two hours: 1,441 five-second positions including both ends, so 1,439 inside.
        assertEquals(1_439, fiveSecondTicks(0L, 7_200_000L).size)
        // A window starting between marks begins at the next mark.
        assertEquals(listOf(15_000L, 20_000L), fiveSecondTicks(12_000L, 24_000L))
    }

    @Test
    fun aLongVideoShowsACoarserTrackAndAMagnifiedRulerWithEveryFiveSecondMark() {
        // 300 px of track, marks at least 10 px apart.
        assertEquals(SEEK_TICK_MS, overviewTickStepMs(88_000L, 300f, 10f))
        assertNull(localRulerWindow(40_000L, 88_000L, 300f, 10f))
        val step = overviewTickStepMs(7_200_000L, 300f, 10f)
        assertTrue(step > SEEK_TICK_MS)
        val window = localRulerWindow(3_600_000L, 7_200_000L, 300f, 10f)!!
        assertTrue(3_600_000L in window)
        // The ruler's marks are five seconds apart and fit the width.
        val inRuler = fiveSecondTicks(window.first, window.last)
        assertTrue(inRuler.size >= 4)
        assertTrue((window.last - window.first) / SEEK_TICK_MS * 20f <= 300f + 20f)
        // Kept inside the video at both ends.
        assertEquals(0L, localRulerWindow(0L, 7_200_000L, 300f, 10f)!!.first)
        assertEquals(7_200_000L, localRulerWindow(7_200_000L, 7_200_000L, 300f, 10f)!!.last)
    }

    @Test
    fun fineScrubbingSlowsByHowHighTheFingerIs() {
        assertEquals(1f, fineScrubFactor(0f, 100f))
        assertEquals(1f, fineScrubFactor(-40f, 100f))
        assertEquals(0.25f, fineScrubFactor(150f, 100f))
        assertEquals(0.1f, fineScrubFactor(250f, 100f))
        assertEquals("Fine x1/4", fineScrubLabel(0.25f))
        assertEquals("", fineScrubLabel(1f))
        assertEquals("0:12.480", formatPreciseTime(12_480L))
        assertEquals("+0:04", signedDelta(4_000L))
        assertEquals("-1:10", signedDelta(-70_000L))
    }

    @Test
    fun aPressBesideTheStemGrabsItWithoutAJump() {
        assertTrue(grabsHandle(110f, 100f, 48f))
        assertFalse(grabsHandle(130f, 100f, 48f))
        assertEquals(44_000L, timeAt(150f, 50f, 200f, 0L, 88_000L))
        assertEquals(150f, xAt(44_000L, 50f, 200f, 0L, 88_000L))
        assertEquals(0L, timeAt(0f, 50f, 200f, 0L, 88_000L))
        assertEquals(0L, timeAt(10f, 0f, 0f, 0L, 88_000L))
    }

    @Test
    fun theSeekBarHasAnIPlayheadInAFullTouchAreaAndSeeksWithoutADrag() {
        var seekedTo = -1L
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoSeekBar(
                            position = 12_000L, duration = 88_000L, bufferedShare = 0.5f,
                            onScrubbingChange = {}, onPreview = {}, onSeek = { t -> seekedTo = t },
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-scrubber").assertHeightIsAtLeast(Tokens.TouchTarget)
            // Screen reader Set progress: no drag needed.
            compose.onNodeWithTag("video-scrubber").performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
            pump()
            assertEquals(44_000L, seekedTo)
            // A tap on the track away from the playhead seeks there once.
            compose.onNodeWithTag("video-scrubber").performTouchInput { click(Offset(width * 0.9f, centerY)) }
            pump()
            assertTrue("A tap far right lands late in the clip, got $seekedTo", seekedTo > 70_000L)
        }
    }

    @Test
    fun grabbingThePlayheadAndLettingGoWithoutMovingLeavesTheTime() {
        var seekedTo = -1L
        val scrubbing = mutableListOf<Boolean>()
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoSeekBar(
                            position = 44_000L, duration = 88_000L, bufferedShare = null,
                            onScrubbingChange = { a -> scrubbing += a }, onPreview = {}, onSeek = { t -> seekedTo = t },
                        )
                    }
                }
            }
            pump()
            // Press a few pixels beside the stem, which sits in the middle of the track.
            compose.onNodeWithTag("video-scrubber").performTouchInput {
                down(Offset(centerX + 6f, centerY))
                up()
            }
            pump()
            assertEquals(listOf(true, false), scrubbing)
            assertEquals(44_000L, seekedTo)
        }
    }

    @Test
    fun zeroPointFiveIsOneTapAndASecondTapListsTheSlowerSpeeds() {
        var speed by mutableFloatStateOf(1f)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoControls(
                            state = VideoUiState(playing = true, position = 1_000, duration = 60_000, speed = speed, quality = "Original quality"),
                            onPlayPause = {}, onSeek = {}, onSpeed = { speed = it }, onCapture = {},
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-speed-slow").performClick()
            pump()
            assertEquals(0.5f, speed)
            assertTrue(compose.onAllNodesWithTag("video-speed-list").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag("video-speed-slow").performClick()
            pump()
            for (label in listOf("0.1x", "0.2x", "0.25x", "0.5x", "0.75x")) {
                compose.onNodeWithTag("video-speed-option-$label").assertHeightIsAtLeast(Tokens.TouchTarget)
            }
            compose.onNodeWithTag("video-speed-option-0.5x").assert(isSelected())
            compose.onNodeWithTag("video-speed-option-0.1x").performClick()
            pump()
            assertEquals(0.1f, speed)
            // The 0.5x button now shows the slow speed playing; the second button still offers 1x.
            compose.onNodeWithTag("video-speed-slow").assert(hasText("0.1x"))
            compose.onNodeWithTag("video-speed-step").assert(hasText("1x"))
            compose.onNodeWithTag("video-speed-step").performClick()
            pump()
            assertEquals(1f, speed)
        }
    }

    @Test
    fun theMoreMenuListsEverySpeedUpToThreeTimes() {
        var speed by mutableFloatStateOf(1f)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoControls(
                            state = VideoUiState(playing = true, position = 1_000, duration = 60_000, speed = speed, quality = "Original quality"),
                            onPlayPause = {}, onSeek = {}, onSpeed = { speed = it }, onCapture = {},
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-more").performClick()
            pump()
            compose.onNodeWithTag("video-menu-speed").performClick()
            pump()
            compose.onNodeWithTag("video-speed-option-3x").performClick()
            pump()
            assertEquals(3f, speed)
            // A custom speed shows on the stepped button as it is.
            compose.onNodeWithTag("video-speed-step").assert(hasText("3x"))
            assertEquals(1f, nextSteppedSpeed(3f))
        }
    }

    @Test
    fun theSpeedHelpersShowWhatIsPlaying() {
        assertEquals(0.5f, slowSpeedShown(1f))
        assertEquals(0.25f, slowSpeedShown(0.25f))
        assertEquals(1f, steppedSpeedShown(0.25f))
        assertEquals(2.5f, steppedSpeedShown(2.5f))
        assertEquals("Speed 0.5x", slowSpeedDescription(2f))
        assertEquals("Speed 0.25x, tap for slower speeds", slowSpeedDescription(0.25f))
        assertEquals(listOf(0.1f, 0.2f, 0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f), ALL_SPEEDS)
    }

    // Brief GE-01 and GE-02, as rules: thirds, guards, the swipe scale and the quick zoom.
    @Test
    fun theGestureRules() {
        assertEquals(TapZone.LEFT, tapZone(10f, 300f))
        assertEquals(TapZone.CENTER, tapZone(150f, 300f))
        assertEquals(TapZone.RIGHT, tapZone(290f, 300f))
        assertTrue(inEdgeGuard(5f, 300f, 32f))
        assertTrue(inEdgeGuard(290f, 300f, 32f))
        assertFalse(inEdgeGuard(150f, 300f, 32f))
        // One full width is 60 s, in whole seconds, clamped to the video.
        assertEquals(42_000L, swipeSeekTarget(12_000L, 150f, 300f, 600_000L))
        assertEquals(0L, swipeSeekTarget(12_000L, -300f, 300f, 600_000L))
        // A 20-second clip: the full width is the whole clip.
        assertEquals(20_000L, swipeSeekTarget(10_000L, 300f, 300f, 20_000L))
        assertEquals(12_000L, swipeSeekTarget(12_000L, 150f, 300f, 0L))
        // Up raises, down lowers, a full height is 100 percent.
        assertEquals(75f, levelAfterSwipe(50f, -100f, 400f))
        assertEquals(0f, levelAfterSwipe(10f, 400f, 400f))
        assertEquals(8, volumeStep(50f, 15))
        // The middle double tap centres the tapped point at 2x.
        assertEquals(Offset(-100f, 0f), quickZoomOffset(Offset(200f, 100f), IntSize(300, 200), 2f))
        assertEquals("+20 s", skipTotalLabel(20_000L))
        assertEquals("-4 s", skipTotalLabel(-4_000L))
        assertEquals("1:24  +0:12", swipeSeekLabel(84_000L, 72_000L))
        assertEquals("Volume muted", levelLabel("Volume", 0))
        assertEquals("Brightness 60%", levelLabel("Brightness", 60))
    }

    @Test
    fun liveSeekThrottlesPreviewsAndRestoresOnlyIfPreviewed() {
        var now = 1_000L
        val controller = LiveSeekController(throttleMs = 120L, now = { now })

        // Nothing runs before a drag begins.
        assertFalse(controller.shouldPreview(10_000L))

        // Starting on the origin without moving emits no keyframe preview and cancels cleanly.
        controller.begin(20_000L)
        assertFalse(controller.shouldPreview(20_000L))
        assertNull(controller.cancel())

        // Dragging previews immediately on the first new target, then throttles for 120 ms.
        controller.begin(20_000L)
        assertTrue(controller.shouldPreview(24_000L))
        assertFalse(controller.shouldPreview(24_000L))
        now += 100L
        assertFalse(controller.shouldPreview(28_000L))
        now += 20L
        assertTrue(controller.shouldPreview(28_000L))
        // Duplicate targets are skipped even after the throttle window passes.
        now += 200L
        assertFalse(controller.shouldPreview(28_000L))
        // Lifting finishes with the final target and resets state.
        assertEquals(29_500L, controller.finish(29_500L))
        assertFalse(controller.active)
        assertFalse(controller.shouldPreview(30_000L))

        // Cancelling after a preview returns the starting position so playback rolls back.
        controller.begin(15_000L)
        assertTrue(controller.shouldPreview(30_000L))
        assertEquals(15_000L, controller.cancel())
        assertFalse(controller.active)
    }

    @Test
    fun aSeekBarLiftCommitsBeforeUnlockingAndCancelRollsBackWithoutSeeking() {
        val events = mutableListOf<String>()
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoSeekBar(
                            position = 44_000L, duration = 88_000L, bufferedShare = null,
                            onScrubbingChange = { active -> events += if (active) "scrub-on" else "scrub-off" },
                            onPreview = { t -> events += "preview-$t" },
                            onSeek = { t -> events += "seek-$t" },
                            onSeekCancel = { events += "cancel" },
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-scrubber").performTouchInput {
                down(Offset(centerX + 6f, centerY))
                up()
            }
            pump()
            assertEquals(listOf("scrub-on", "preview-44000", "seek-44000", "scrub-off"), events)

            events.clear()
            compose.onNodeWithTag("video-scrubber").performTouchInput {
                down(Offset(width * 0.25f, centerY))
                moveTo(Offset(width * 0.75f, centerY))
                cancel()
            }
            pump()
            assertEquals("scrub-on", events.first())
            assertTrue(events.any { it.startsWith("preview-") })
            assertFalse(events.any { it.startsWith("seek-") })
            assertEquals(listOf("cancel", "scrub-off"), events.takeLast(2))
        }
    }
}
