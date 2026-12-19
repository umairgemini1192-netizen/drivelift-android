package com.drivelift.app.feature.volumebubble

import android.media.AudioManager
import android.view.KeyEvent
import com.drivelift.app.feature.cockpit.overlay.AccessibilityHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Owner request, 18 December 2026: "when I press volume keys it opens standard or custom sliders,
 * I want mine". DriveLift takes the volume keys only when he turned the setting on, the screen is
 * on and no call is ringing or under way.
 */
class VolumeKeyRulesTest {
    private val up = KeyEvent.KEYCODE_VOLUME_UP
    private val down = KeyEvent.KEYCODE_VOLUME_DOWN

    @Test
    fun volumeKeysAreTakenOnlyWithTheSettingOnAndNoCall() {
        assertTrue(VolumeKeyRules.takesKey(true, up, AudioManager.MODE_NORMAL, screenOn = true))
        assertTrue(VolumeKeyRules.takesKey(true, down, AudioManager.MODE_NORMAL, screenOn = true))
        assertFalse("setting off", VolumeKeyRules.takesKey(false, up, AudioManager.MODE_NORMAL, screenOn = true))
        assertFalse("ringing", VolumeKeyRules.takesKey(true, up, AudioManager.MODE_RINGTONE, screenOn = true))
        assertFalse("in a call", VolumeKeyRules.takesKey(true, down, AudioManager.MODE_IN_CALL, screenOn = true))
        assertFalse("VoIP call", VolumeKeyRules.takesKey(true, down, AudioManager.MODE_IN_COMMUNICATION, screenOn = true))
        assertFalse("screen off", VolumeKeyRules.takesKey(true, up, AudioManager.MODE_NORMAL, screenOn = false))
        assertFalse("other keys pass", VolumeKeyRules.takesKey(true, KeyEvent.KEYCODE_POWER, AudioManager.MODE_NORMAL, screenOn = true))
    }

    @Test
    fun keysRaiseAndLowerMediaAndTheSliderMapsLevels() {
        assertEquals(AudioManager.STREAM_MUSIC, VolumeKeyRules.STREAM)
        assertEquals(AudioManager.ADJUST_RAISE, VolumeKeyRules.direction(up))
        assertEquals(AudioManager.ADJUST_LOWER, VolumeKeyRules.direction(down))
        assertEquals(0.5f, VolumeKeyRules.fraction(level = 12, min = 0, max = 24), 0.001f)
        assertEquals(0f, VolumeKeyRules.fraction(level = 3, min = 3, max = 3), 0.001f)
        assertEquals(24, VolumeKeyRules.levelAt(1.4f, 0, 24))
        assertEquals(0, VolumeKeyRules.levelAt(-0.2f, 0, 24))
        assertEquals(12, VolumeKeyRules.levelAt(0.5f, 0, 24))
    }

    @Test
    fun theSettingSaysWhatItNeeds() {
        val off = AccessibilityHealth.NOT_GRANTED
        val connected = AccessibilityHealth.CONNECTED
        assertTrue(volumeKeysDescription(on = true, health = off, keyFilterGranted = null, lastKey = null).contains("accessibility"))
        assertTrue(volumeKeysDescription(on = true, health = connected, keyFilterGranted = true, lastKey = null).contains("DriveLift's slider"))
        assertTrue(volumeKeysDescription(on = false, health = connected, keyFilterGranted = null, lastKey = null).contains("Android's own slider"))
    }
}
