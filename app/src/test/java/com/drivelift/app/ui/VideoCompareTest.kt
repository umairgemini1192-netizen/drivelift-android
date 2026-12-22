package com.drivelift.app.ui

import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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

/** Compare rules and screen (player brief stage 8, row CP-01 as rules). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class VideoCompareTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private fun pump() = repeat(6) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }

    @Test
    fun bFollowsAPlusTheOffsetAndStopsOutsideItsLength() {
        assertEquals(12_300L, companionTarget(12_000L, 300L, 60_000L))
        assertNull(companionTarget(1_000L, -2_000L, 60_000L))
        assertNull(companionTarget(59_900L, 300L, 60_000L))
        // An unknown length does not stop B.
        assertEquals(90_000L, companionTarget(90_000L, 0L, 0L))
        assertEquals(MAX_COMPARE_OFFSET_MS, nudgedOffset(MAX_COMPARE_OFFSET_MS, COMPARE_OFFSET_STEP_MS))
        assertEquals(-100L, nudgedOffset(0L, -100L))
        assertEquals("B in step", offsetLabel(0L))
        assertEquals("B +0.3 s", offsetLabel(300L))
        assertEquals("B -1.2 s", offsetLabel(-1_200L))
        assertTrue(drifted(12_400L, 12_000L))
        assertFalse(drifted(12_100L, 12_000L))
        assertFalse(drifted(12_400L, null))
    }

    @Test
    fun theControlsMoveBothAndShowTheStillFrameNote() {
        var plays = 0
        var exits = 0
        var offset by mutableLongStateOf(0L)
        var soundOnB by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoCompareView(
                            landscape = false,
                            swapped = false,
                            aAspect = 16f / 9f,
                            aQuarterTurns = 1,
                            bAspect = 16f / 9f,
                            onATexture = {},
                            onBTexture = {},
                            bStill = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888),
                            bNote = "This phone could not play both at once, so B shows the still frame at the same time.",
                            playing = false,
                            offsetMs = offset,
                            soundOnB = soundOnB,
                            seekBar = {},
                            onPlayPause = { plays++ },
                            onStep = {},
                            onNudge = { d -> offset = nudgedOffset(offset, d) },
                            onSound = { soundOnB = !soundOnB },
                            onSwap = {},
                            onExit = { exits++ },
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-compare-b-still").assertExists()
            compose.onNodeWithTag("video-compare-note").assertExists()
            compose.onNodeWithTag("video-compare-play").performClick()
            compose.onNodeWithTag("video-compare-offset-up").performClick()
            pump()
            compose.onNodeWithText("B +0.1 s").assertExists()
            compose.onNodeWithTag("video-compare-sound").performClick()
            pump()
            compose.onNodeWithText("Sound: B").assertExists()
            compose.onNodeWithTag("video-compare-exit").performClick()
            pump()
            assertEquals(1, plays)
            assertEquals(1, exits)
        }
    }
}
