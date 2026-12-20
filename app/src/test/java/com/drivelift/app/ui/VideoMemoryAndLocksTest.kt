package com.drivelift.app.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Playback memory and the two locks (player brief stage 5, rows ST-01 and OS-02 as rules). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class VideoMemoryAndLocksTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun pump() = repeat(6) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }

    // ST-01: a replaced file, another account or another source never shares a video's memory.
    @Test
    fun aVideoIsKnownBySourceAccountIdAndRevision() {
        val key = videoMemoryKey("drive", "acct1", "file9", "100/2026-12-01")
        assertNotEquals(key, videoMemoryKey("drive", "acct2", "file9", "100/2026-12-01"))
        assertNotEquals(key, videoMemoryKey("drive", "acct1", "file9", "200/2026-12-20"))
        assertNotEquals(videoMemoryKey("local", null, "5", "1/2"), videoMemoryKey("file", null, "5", "1/2"))
    }

    @Test
    fun placesAreKeptForgottenAtTheEndAndClearedOnRequest() {
        val key = videoMemoryKey("local", null, "42", "1000/5")
        VideoMemory.save(context, key, positionMs = 61_000L, durationMs = 88_000L, speed = 1.5f, quarterTurns = 1, nowMs = 10L)
        assertEquals(VideoMemoryRecord(61_000L, 1.5f, 1, 10L), VideoMemory.load(context, key))
        // Played to the end: forgotten, so it opens at the start.
        VideoMemory.save(context, key, positionMs = 87_000L, durationMs = 88_000L, speed = 1f, quarterTurns = 0, nowMs = 11L)
        assertNull(VideoMemory.load(context, key))
        // At the very start with nothing changed: nothing kept.
        VideoMemory.save(context, key, positionMs = 1_000L, durationMs = 88_000L, speed = 1f, quarterTurns = 0, nowMs = 12L)
        assertNull(VideoMemory.load(context, key))
        VideoMemory.save(context, key, positionMs = 20_000L, durationMs = 88_000L, speed = 1f, quarterTurns = 0, nowMs = 13L)
        VideoMemory.forget(context, key)
        assertNull(VideoMemory.load(context, key))
        VideoMemory.save(context, key, positionMs = 20_000L, durationMs = 0L, speed = 1f, quarterTurns = 0, nowMs = 14L)
        VideoMemory.clear(context)
        assertNull(VideoMemory.load(context, key))
        assertTrue(VideoMemory.enabled(context))
    }

    @Test
    fun memoryOffClearsAndKeepsNothingUntilTurnedOn() {
        val key = videoMemoryKey("file", null, "/sdcard/a.mp4", "1/1")
        VideoMemory.save(context, key, 30_000L, 90_000L, 1f, 0, 1L)
        VideoMemory.setEnabled(context, false)
        assertFalse(VideoMemory.enabled(context))
        assertNull(VideoMemory.load(context, key))
        VideoMemory.save(context, key, 30_000L, 90_000L, 1f, 0, 2L)
        VideoMemory.setEnabled(context, true)
        assertNull(VideoMemory.load(context, key))
        VideoMemory.clear(context)
    }

    @Test
    fun theLeastRecentlyPlayedAreForgottenFirstAndBadRecordsAreIgnored() {
        assertEquals(emptyList<String>(), VideoMemory.evicted(mapOf("a" to 1L), 2))
        assertEquals(listOf("old"), VideoMemory.evicted(mapOf("new" to 9L, "old" to 1L, "mid" to 5L), 2))
        assertNull(VideoMemory.decode("x|1|0|0"))
        assertNull(VideoMemory.decode("5|0|0|0"))
        assertNull(VideoMemory.decode("5|1"))
        assertEquals(VideoMemoryRecord(5L, 0.25f, 3, 7L), VideoMemory.decode(VideoMemory.encode(VideoMemoryRecord(5L, 0.25f, 3, 7L))))
    }

    // ST-01: a rotation keeps playing; a screen restored after the process ended opens paused.
    @Test
    fun onlyAScreenRestoredAfterTheProcessEndedOpensPaused() {
        assertFalse(opensPaused(restoredScreen = false, firstOpenInProcess = true))
        assertFalse(opensPaused(restoredScreen = true, firstOpenInProcess = false))
        assertTrue(opensPaused(restoredScreen = true, firstOpenInProcess = true))
        assertTrue(LivePlayback.firstOpen("test:video"))
        assertFalse(LivePlayback.firstOpen("test:video"))
    }

    // OS-02: no background audio or picture-in-picture through a lock or for a private source.
    @Test
    fun locksAndPrivateSourcesKeepPlaybackInThePlayer() {
        assertTrue(mayLeaveThePlayer(touchLocked = false, privacyLocked = false, restricted = false))
        assertFalse(mayLeaveThePlayer(touchLocked = true, privacyLocked = false, restricted = false))
        assertFalse(mayLeaveThePlayer(touchLocked = false, privacyLocked = true, restricted = false))
        assertFalse(mayLeaveThePlayer(touchLocked = false, privacyLocked = false, restricted = true))
        assertEquals("Still locked. Tap Unlock to try again.", privacyUnlockProblem(BiometricPrompt.ERROR_USER_CANCELED, "x"))
        assertTrue(privacyUnlockProblem(BiometricPrompt.ERROR_LOCKOUT, "x").startsWith("Too many tries"))
    }

    // OS-02: touch lock swallows every touch on the player; only Unlock touch takes it off.
    @Test
    fun touchLockBlocksThePlayerUntilUnlock() {
        var locked by mutableStateOf(true)
        var under = 0
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        Box(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxSize().testTag("under").clickable { under++ })
                            if (locked) TouchLockLayer(hintShown = false, onTouched = {}, onUnlock = { locked = false })
                        }
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-touch-lock").performTouchInput { click(center) }
            pump()
            assertEquals(0, under)
            compose.onNodeWithTag("video-unlock").performClick()
            pump()
            assertFalse(locked)
            compose.onNodeWithTag("under").performTouchInput { click(center) }
            pump()
            assertEquals(1, under)
        }
    }

    // OS-02: the privacy cover hides the player and says why it is still locked.
    @Test
    fun privacyCoverHidesThePlayerAndShowsWhyItIsStillLocked() {
        var tries = 0
        var under = 0
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        Box(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxSize().testTag("under").clickable { under++ })
                            PrivacyLockCover(problem = "Still locked. Tap Unlock to try again.", onUnlock = { tries++ })
                        }
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-privacy-cover").performTouchInput { click(center) }
            pump()
            assertEquals(0, under)
            compose.onNodeWithText("Still locked. Tap Unlock to try again.").assertExists()
            compose.onNodeWithTag("video-privacy-unlock").performClick()
            pump()
            assertEquals(1, tries)
        }
    }

    @Test
    fun theResumeNoteOffersRestart() {
        var restarts = 0
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent { DriveLiftTheme { ResumeChip(positionMs = 83_000L, onRestart = { restarts++ }) } }
            }
            pump()
            compose.onNodeWithText("Resumed at 1:23").assertExists()
            compose.onNodeWithTag("video-resume-restart").performClick()
            pump()
            assertEquals(1, restarts)
        }
    }

    // Codex on PR #218: bookmarks kept under the source's own key move to the memory key.
    @Test
    fun bookmarksUnderTheOlderKeyMoveAcrossAndMerge() {
        VideoBookmarks.save(context, "old-key", listOf(5_000L, 9_000L))
        VideoBookmarks.save(context, "memory-key", listOf(9_100L, 20_000L))
        assertEquals(listOf(5_000L, 9_100L, 20_000L), VideoBookmarks.loadMoving(context, "memory-key", "old-key"))
        assertEquals(emptyList<Long>(), VideoBookmarks.load(context, "old-key"))
        assertEquals(listOf(5_000L, 9_100L, 20_000L), VideoBookmarks.load(context, "memory-key"))
        assertEquals(listOf(5_000L, 9_100L, 20_000L), VideoBookmarks.loadMoving(context, "memory-key", "memory-key"))
    }
}
