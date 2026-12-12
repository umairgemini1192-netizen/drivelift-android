package com.drivelift.app.feature.volumebubble

import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VolumeBubbleTest {
    @Test
    fun oneTapOpensThePanelAfterTheWindow() {
        val taps = BubbleTaps()
        assertNull(taps.onTap())
        assertEquals(BubbleGesture.OPEN_PANEL, taps.onQuiet())
    }

    @Test
    fun twoTapsMuteMedia() {
        val taps = BubbleTaps()
        assertNull(taps.onTap())
        assertNull(taps.onTap())
        assertEquals(BubbleGesture.TOGGLE_MEDIA_MUTE, taps.onQuiet())
    }

    @Test
    fun threeTapsSwitchVibrateAtOnceAndReset() {
        val taps = BubbleTaps()
        taps.onTap()
        taps.onTap()
        assertEquals(BubbleGesture.TOGGLE_VIBRATE, taps.onTap())
        assertNull(taps.onQuiet())
    }

    @Test
    fun aDragCancelsTheTapsBeforeIt() {
        val taps = BubbleTaps()
        taps.onTap()
        taps.cancel()
        assertNull(taps.onQuiet())
    }

    @Test
    fun singleTapWindowStaysShort() {
        assertTrue(BubbleTaps.TAP_WINDOW_MS in 200L..320L)
    }

    @Test
    fun bubbleSnapsToTheNearestEdgeAndStaysOnScreen() {
        assertEquals(0, BubblePlacement.snapX(100, 120, 1000))
        assertEquals(880, BubblePlacement.snapX(600, 120, 1000))
        assertEquals(0, BubblePlacement.clampY(-50, 120, 2000))
        assertEquals(1880, BubblePlacement.clampY(5000, 120, 2000))
    }

    @Test
    fun tripleTapFlipsBetweenVibrateAndRing() {
        assertEquals(AudioManager.RINGER_MODE_VIBRATE, nextRingerMode(AudioManager.RINGER_MODE_NORMAL))
        assertEquals(AudioManager.RINGER_MODE_NORMAL, nextRingerMode(AudioManager.RINGER_MODE_VIBRATE))
        assertEquals(AudioManager.RINGER_MODE_VIBRATE, nextRingerMode(AudioManager.RINGER_MODE_SILENT))
    }

    @Test
    fun toastsSayWhatChanged() {
        assertEquals("Media muted", gestureToast(BubbleGesture.TOGGLE_MEDIA_MUTE, true, AudioManager.RINGER_MODE_NORMAL))
        assertEquals("Media unmuted", gestureToast(BubbleGesture.TOGGLE_MEDIA_MUTE, false, AudioManager.RINGER_MODE_NORMAL))
        assertEquals("Vibrate on", gestureToast(BubbleGesture.TOGGLE_VIBRATE, false, AudioManager.RINGER_MODE_VIBRATE))
        assertEquals("Ringer on", gestureToast(BubbleGesture.TOGGLE_VIBRATE, false, AudioManager.RINGER_MODE_NORMAL))
    }

    @Test
    fun panelListsTheFiveStreams() {
        assertEquals(listOf("Call", "Media", "Ring", "Notifications", "Alarm"), PanelStream.entries.map { it.label })
    }

    @Test
    fun bubbleIsOffByDefaultAndRemembersItsPlace() {
        val prefs = VolumeBubblePrefs(ApplicationProvider.getApplicationContext())
        assertFalse(prefs.enabled)
        prefs.enabled = true
        prefs.onRight = false
        prefs.y = 420
        val again = VolumeBubblePrefs(ApplicationProvider.getApplicationContext())
        assertTrue(again.enabled)
        assertFalse(again.onRight)
        assertEquals(420, again.y)
    }

    @Test
    fun settingsTextExplainsTheOverlayAccess() {
        assertTrue(OVERLAY_EXPLANATION.contains("Display over other apps"))
        assertTrue(bubbleDescription(true, false).contains("Display over other apps"))
        assertTrue(bubbleDescription(true, true).contains("double tap to mute media"))
    }
}
