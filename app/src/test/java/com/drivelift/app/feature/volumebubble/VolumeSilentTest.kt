package com.drivelift.app.feature.volumebubble

import android.media.AudioManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.Tokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The volume panel's Silent button (owner request, 20 December 2026: "There's no silent mode, i
 * want a mode where even vibration is off").
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class VolumeSilentTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private class FakeRinger(var mode: Int = AudioManager.RINGER_MODE_NORMAL, var allowed: Boolean = true) : VolumeReader {
        val asked = ArrayList<Int>()
        override fun level(stream: PanelStream) = 3
        override fun max(stream: PanelStream) = 7
        override fun min(stream: PanelStream) = 0
        override fun set(stream: PanelStream, value: Int) = true
        override fun mediaMuted() = false
        override fun toggleMediaMute() = Unit
        override fun ringerMode() = mode
        override fun setRingerMode(mode: Int): Boolean {
            asked += mode
            this.mode = mode
            return true
        }
        override fun canSilence() = allowed
    }

    private fun show(reader: VolumeReader, notices: MutableList<String>, onAllow: () -> Unit = {}, check: () -> Unit) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        VolumePanel(reader = reader, onClose = {}, onNotice = { notices += it }, onAllowSilent = onAllow)
                    }
                }
            }
            compose.waitForIdle()
            check()
        }
    }

    @Test
    fun silentTurnsOffSoundAndVibrationAndASecondTapRingsAgain() {
        val ringer = FakeRinger()
        val notices = ArrayList<String>()
        show(ringer, notices) {
            compose.onNodeWithTag("volume-panel-silent").assertHeightIsAtLeast(Tokens.TouchTarget).assertIsNotSelected()
            compose.onNodeWithTag("volume-panel-silent").performClick()
            compose.waitForIdle()
            assertEquals(AudioManager.RINGER_MODE_SILENT, ringer.mode)
            compose.onNodeWithTag("volume-panel-silent").assertIsSelected()
            compose.onNodeWithTag("volume-panel-vibrate").assertIsNotSelected()
            assertEquals("Silent: no sound and no vibration", notices.last())

            compose.onNodeWithTag("volume-panel-silent").performClick()
            compose.waitForIdle()
            assertEquals(AudioManager.RINGER_MODE_NORMAL, ringer.mode)
            assertEquals("Ringer on", notices.last())
        }
    }

    @Test
    fun withoutDoNotDisturbAccessSilentOpensAndroidsScreenAndChangesNothing() {
        val ringer = FakeRinger(allowed = false)
        val notices = ArrayList<String>()
        var opened = 0
        show(ringer, notices, onAllow = { opened++ }) {
            compose.onNodeWithTag("volume-panel-silent").performClick()
            compose.waitForIdle()
            assertEquals(1, opened)
            assertTrue(ringer.asked.isEmpty())
            assertEquals(SILENT_NEEDS_ACCESS, notices.last())
            compose.onNodeWithTag("volume-panel-silent").assertIsNotSelected()
        }
    }

    @Test
    fun silentFromVibrateGoesStraightToSilent() {
        assertEquals(AudioManager.RINGER_MODE_SILENT, silentTap(AudioManager.RINGER_MODE_VIBRATE))
        assertEquals(AudioManager.RINGER_MODE_SILENT, silentTap(AudioManager.RINGER_MODE_NORMAL))
        assertEquals(AudioManager.RINGER_MODE_NORMAL, silentTap(AudioManager.RINGER_MODE_SILENT))
        assertEquals("Vibrate on", ringerNotice(AudioManager.RINGER_MODE_VIBRATE))
    }
}
