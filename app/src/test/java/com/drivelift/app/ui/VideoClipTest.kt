package com.drivelift.app.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.drivelift.app.data.clipFileName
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

/** Clip rules and the clip dialog (player brief stage 7, row EX-01 as rules). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class VideoClipTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private fun pump() = repeat(6) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }

    @Test
    fun theClipComesFromABThenReviewThenTheLastTenSeconds() {
        assertEquals(ClipRange(8_000L, 12_000L), suggestedClip(8_000L, 12_000L, LoopRange(1_000L, 5_000L), 40_000L, 88_000L))
        assertEquals(ClipRange(1_000L, 5_000L), suggestedClip(8_000L, null, LoopRange(1_000L, 5_000L), 40_000L, 88_000L))
        assertEquals(ClipRange(30_000L, 40_000L), suggestedClip(null, null, null, 40_000L, 88_000L))
        assertEquals(ClipRange(0L, 4_000L), suggestedClip(null, null, null, 4_000L, 88_000L))
        assertNull(suggestedClip(null, null, null, 0L, 88_000L))
        assertNull(suggestedClip(null, null, null, 4_000L, 0L))
    }

    @Test
    fun typedEndsMustBeInOrderAndInsideTheVideo() {
        assertEquals(ClipRange(8_000L, 12_500L), parseClip("0:08", "0:12.5", 88_000L))
        assertNull(parseClip("0:12", "0:08", 88_000L))
        assertNull(parseClip("0:08", "2:00", 88_000L))
        assertNull(parseClip("x", "0:12", 88_000L))
        assertNull(validClip(1_000L, 1_050L, 88_000L))
    }

    @Test
    fun spaceLengthAndNamesAreChecked() {
        val clip = ClipRange(0L, 10_000L)
        assertTrue(clipFits(500L * 1024 * 1024, 100L * 1024 * 1024, 100_000L, clip))
        assertFalse(clipFits(60L * 1024 * 1024, 1_000L * 1024 * 1024, 100_000L, clip))
        assertNull(clipLengthNote(4_000L, 4_200L))
        assertEquals("It is 0:05.000 long instead of 0:04.000.", clipLengthNote(4_000L, 5_000L))
        assertEquals("Its length could not be read back.", clipLengthNote(4_000L, null))
        assertEquals("Trip_to_the_coast_clip_00-08_00-12.mp4", clipFileName("Trip to the coast.mp4", 8_000L, 12_000L))
    }

    // Typing into a dialog's field keeps Robolectric from reaching idle, so the dialog is shown
    // with a part already filled in; typed parts are checked in typedEndsMustBeInOrderAndInsideTheVideo.
    private fun showDialog(suggested: ClipRange, onSave: (ClipRange) -> Unit) {
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        ClipDialog(
                            sourceName = "Trip.mp4",
                            suggested = suggested,
                            durationMs = 88_000L,
                            progress = null,
                            exporting = false,
                            onSave = onSave,
                            onCancel = {},
                        )
                    }
                }
            }
            pump()
            if (suggested.endMs > suggested.startMs) {
                compose.onNodeWithTag("video-clip-save").performClick()
                pump()
            } else {
                compose.onNodeWithTag("video-clip-save").assertIsNotEnabled()
            }
        }
    }

    @Test
    fun theDialogSavesTheShownPart() {
        var saved: ClipRange? = null
        showDialog(ClipRange(8_000L, 20_000L)) { r -> saved = r }
        assertEquals(ClipRange(8_000L, 20_000L), saved)
    }

    @Test
    fun theDialogRefusesAnEndBeforeTheStart() {
        var saved: ClipRange? = null
        showDialog(ClipRange(8_000L, 5_000L)) { r -> saved = r }
        assertNull(saved)
    }
}
