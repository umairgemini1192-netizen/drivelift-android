package com.drivelift.app.feature.volumebubble

import android.content.Context
import android.media.AudioManager
import android.os.PowerManager
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.overlay.AccessibilityHealth
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Owner report, 19 December 2026 on preview.90: "tapping volume key did not opening my DriveLift
 * volume sliders". With "Volume keys open DriveLift's slider" on, a volume key press shows
 * DriveLift's slider; when Android does not pass the keys on, the media volume change shows it;
 * and the setting says what is wrong instead of saying all is well.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VolumeKeyHudTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var hud: VolumeKeyHud

    @Before
    fun setUp() {
        shadowOf(context.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        context.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_NORMAL
        hud = VolumeKeyHud(context)
    }

    @After
    fun tearDown() {
        hud.remove()
    }

    private fun down(code: Int) = KeyEvent(KeyEvent.ACTION_DOWN, code)

    @Test
    fun aVolumeKeyPressOpensDriveLiftsSliderWhenTheSettingIsOn() {
        assertTrue(hud.onKeyEvent(down(KeyEvent.KEYCODE_VOLUME_UP), enabled = true))
        assertTrue("DriveLift's slider is on screen", hud.isShowing)
        assertTrue(hud.keysArrive)
        // The key up is taken too, so Android never shows its own slider for it.
        assertTrue(hud.onKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_UP), enabled = true))

        val prefs = VolumeBubblePrefs(context)
        assertTrue(prefs.lastKeyAtMs > 0L)
        assertEquals(VolumeKeyVerdict.SHOWN.name, prefs.lastKeyVerdict)
    }

    @Test
    fun keysStayAndroidsWithTheSettingOffOrDuringACall() {
        assertFalse(hud.onKeyEvent(down(KeyEvent.KEYCODE_VOLUME_DOWN), enabled = false))
        assertFalse(hud.isShowing)

        context.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_IN_CALL
        assertFalse(hud.onKeyEvent(down(KeyEvent.KEYCODE_VOLUME_DOWN), enabled = true))
        assertFalse(hud.isShowing)
        assertEquals(VolumeKeyVerdict.CALL_OR_RING.name, VolumeBubblePrefs(context).lastKeyVerdict)
    }

    @Test
    fun whenKeysNeverArriveAMediaVolumeChangeStillShowsTheSlider() {
        hud.onMediaVolumeChanged(enabled = true)
        assertTrue(hud.isShowing)
    }

    @Test
    fun onceKeysArriveOtherVolumeChangesDoNotPopTheSlider() {
        hud.onKeyEvent(down(KeyEvent.KEYCODE_VOLUME_UP), enabled = true)
        hud.remove()
        hud.onMediaVolumeChanged(enabled = true)
        assertFalse(hud.isShowing)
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
                .endsWith("Last key at 2:05 PM: DriveLift's slider showed."),
        )
        // A key that arrived outweighs a flag Android reported as off.
        assertTrue(
            volumeKeysDescription(true, AccessibilityHealth.CONNECTED, false, VolumeKeyLog("2:05 PM", VolumeKeyVerdict.CALL_OR_RING))
                .endsWith("left to Android during a call or ringing."),
        )
    }
}
