package com.drivelift.app.feature.volumebubble

import android.content.Context
import android.media.AudioManager
import android.os.Looper
import android.os.PowerManager
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.overlay.AccessibilityHealth
import com.drivelift.app.ui.DriveLiftTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Owner reports, 19 December 2026: on preview.90 "tapping volume key did not opening my DriveLift
 * volume sliders"; on preview.92 a key press showed only a small slider and he had to tap it to
 * get his sliders. With "Volume keys open DriveLift's sliders" on, one key press opens the whole
 * volume panel and changes media volume; when Android does not pass the keys on, the media volume
 * change opens it; and the setting says what is wrong instead of saying all is well.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class VolumeKeyHudTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private var panelOpens = 0
    private lateinit var hud: VolumeKeyHud

    @Before
    fun setUp() {
        shadowOf(context.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        context.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_NORMAL
        hud = VolumeKeyHud(context) { panelOpens++ }
    }

    private fun down(code: Int) = KeyEvent(KeyEvent.ACTION_DOWN, code)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun oneVolumeKeyPressOpensTheWholePanel() {
        assertTrue(hud.onKeyEvent(down(KeyEvent.KEYCODE_VOLUME_UP), enabled = true))
        // The key is answered before any work runs, so Android never waits on DriveLift.
        assertEquals(0, panelOpens)
        idle()
        assertEquals("one press opens the volume panel", 1, panelOpens)
        assertTrue(hud.keysArrive)
        // The key up is taken too, so Android never shows its own panel for it.
        assertTrue(hud.onKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_UP), enabled = true))

        val prefs = VolumeBubblePrefs(context)
        assertTrue(prefs.lastKeyAtMs > 0L)
        assertEquals(VolumeKeyVerdict.SHOWN.name, prefs.lastKeyVerdict)
    }

    @Test
    fun theOpenerSendsTheKeysFlagSoThePanelClosesByItself() {
        openVolumePanelFromKeys(context)
        val started = shadowOf(context as android.app.Application).nextStartedActivity
        assertEquals(VolumePanelActivity::class.java.name, started.component?.className)
        assertTrue(started.getBooleanExtra(VolumePanelActivity.EXTRA_FROM_KEYS, false))
    }

    @Test
    fun keysStayAndroidsWithTheSettingOffOrDuringACall() {
        assertFalse(hud.onKeyEvent(down(KeyEvent.KEYCODE_VOLUME_DOWN), enabled = false))
        context.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_IN_CALL
        assertFalse(hud.onKeyEvent(down(KeyEvent.KEYCODE_VOLUME_DOWN), enabled = true))
        idle()
        assertEquals(0, panelOpens)
        assertEquals(VolumeKeyVerdict.CALL_OR_RING.name, VolumeBubblePrefs(context).lastKeyVerdict)
    }

    @Test
    fun whenKeysNeverArriveAMediaVolumeChangeStillOpensThePanel() {
        hud.onMediaVolumeChanged(enabled = true)
        assertEquals(1, panelOpens)
    }

    @Test
    fun onceKeysArriveOtherVolumeChangesDoNotOpenThePanel() {
        hud.onKeyEvent(down(KeyEvent.KEYCODE_VOLUME_UP), enabled = true)
        idle()
        hud.onMediaVolumeChanged(enabled = true)
        assertEquals(1, panelOpens)
    }

    private class FakeVolumes : VolumeReader {
        var media = 5
        override fun level(stream: PanelStream) = if (stream == PanelStream.MEDIA) media else 3
        override fun max(stream: PanelStream) = 15
        override fun min(stream: PanelStream) = 0
        override fun set(stream: PanelStream, value: Int): Boolean {
            if (stream == PanelStream.MEDIA) media = value
            return true
        }
        override fun mediaMuted() = false
        override fun toggleMediaMute() = Unit
        override fun ringerMode() = AudioManager.RINGER_MODE_NORMAL
        override fun setRingerMode(mode: Int) = true
    }

    @Test
    fun thePanelFollowsVolumeKeyPressesWhileItShows() {
        val volumes = FakeVolumes()
        var changes by mutableIntStateOf(0)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme { VolumePanel(reader = volumes, onClose = {}, changes = changes) }
                }
            }
            compose.waitForIdle()
            compose.onAllNodesWithText("5 of 15", useUnmergedTree = true)[0].assertExists()
            volumes.media = 9
            changes++
            compose.waitForIdle()
            compose.onAllNodesWithText("9 of 15", useUnmergedTree = true)[0].assertExists()
        }
    }

    /**
     * Codex review: at the top or bottom of the range a press changes no volume, so no broadcast
     * comes; the press must still keep a panel the keys opened on screen.
     */
    @Test
    fun aPanelTheKeysOpenedStaysWhileKeysArePressedAndThenClosesItself() {
        val intent = android.content.Intent(context, VolumePanelActivity::class.java)
            .putExtra(VolumePanelActivity.EXTRA_FROM_KEYS, true)
        ActivityScenario.launch<VolumePanelActivity>(intent).use { scenario ->
            idle()
            assertTrue(VolumePanelActivity.isOpen)
            val looper = shadowOf(Looper.getMainLooper())
            looper.idleFor(java.time.Duration.ofMillis(3_000))
            VolumePanelActivity.onVolumeKeyPressed()
            looper.idleFor(java.time.Duration.ofMillis(3_000))
            scenario.onActivity { assertFalse("a press keeps it open", it.isFinishing) }
            looper.idleFor(java.time.Duration.ofMillis(1_500))
            scenario.onActivity { assertTrue("it closes 4 s after the last press", it.isFinishing) }
        }
    }

    /** Codex review: a panel the owner touched stays open after the phone rotates. */
    @Test
    fun aTouchedPanelStaysOpenAfterARotation() {
        val intent = android.content.Intent(context, VolumePanelActivity::class.java)
            .putExtra(VolumePanelActivity.EXTRA_FROM_KEYS, true)
        ActivityScenario.launch<VolumePanelActivity>(intent).use { scenario ->
            idle()
            scenario.onActivity { activity ->
                val now = android.os.SystemClock.uptimeMillis()
                val touch = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, 10f, 10f, 0)
                activity.dispatchTouchEvent(touch)
                touch.recycle()
            }
            scenario.recreate()
            idle()
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(6_000))
            scenario.onActivity { assertFalse("the touched panel stays open", it.isFinishing) }
        }
    }

    @Test
    fun theSettingSaysWhatIsWrongInsteadOfSayingAllIsWell() {
        assertEquals(
            "Android's own slider shows when you press the volume keys.",
            volumeKeysDescription(false, AccessibilityHealth.CONNECTED, true, null),
        )
        assertTrue(
            volumeKeysDescription(true, AccessibilityHealth.NOT_GRANTED, null, null)
                .startsWith("Turn on DriveLift Cockpit"),
        )
        assertTrue(
            volumeKeysDescription(true, AccessibilityHealth.NEEDS_REENABLE, null, null)
                .startsWith("Android has stopped DriveLift Cockpit"),
        )
        assertTrue(
            volumeKeysDescription(true, AccessibilityHealth.CONNECTED, false, null)
                .startsWith("Android isn't passing the volume keys to DriveLift"),
        )
        assertTrue(
            volumeKeysDescription(true, AccessibilityHealth.CONNECTED, true, null)
                .endsWith("No volume key has reached DriveLift yet."),
        )
        assertTrue(
            volumeKeysDescription(true, AccessibilityHealth.CONNECTED, true, VolumeKeyLog("2:05 PM", VolumeKeyVerdict.SHOWN))
                .endsWith("Last key at 2:05 PM: DriveLift's sliders opened."),
        )
        // A key that arrived outweighs a flag Android reported as off.
        assertTrue(
            volumeKeysDescription(true, AccessibilityHealth.CONNECTED, false, VolumeKeyLog("2:05 PM", VolumeKeyVerdict.CALL_OR_RING))
                .endsWith("left to Android during a call or ringing."),
        )
    }
}
