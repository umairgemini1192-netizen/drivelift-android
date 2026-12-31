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

    /** Owner request, 13 December 2026: the bubble rests half hidden behind its edge. */
    @Test
    fun bubbleRestsHalfTuckedAndSlidesFullyOutWhenTouched() {
        // 120 px bubble on a 1000 px screen.
        assertEquals(-60, BubblePlacement.dockedX(onRight = false, bubbleWidth = 120, screenWidth = 1000))
        assertEquals(940, BubblePlacement.dockedX(onRight = true, bubbleWidth = 120, screenWidth = 1000))
        assertEquals(0, BubblePlacement.shownX(onRight = false, bubbleWidth = 120, screenWidth = 1000))
        assertEquals(880, BubblePlacement.shownX(onRight = true, bubbleWidth = 120, screenWidth = 1000))
        // Exactly half of the docked bubble is on screen on either edge.
        assertEquals(60, 120 + BubblePlacement.dockedX(false, 120, 1000))
        assertEquals(60, 1000 - BubblePlacement.dockedX(true, 120, 1000))
        // A drag ends on the side of the screen its centre is on.
        assertFalse(BubblePlacement.isOnRight(100, 120, 1000))
        assertTrue(BubblePlacement.isOnRight(600, 120, 1000))
        // It stays out long enough for a triple tap before tucking back.
        assertTrue(BubblePlacement.TUCK_DELAY_MS > 3 * BubbleTaps.TAP_WINDOW_MS)
    }

    /** Owner request, 13 December 2026: red ring when media is muted, half cyan half red when silent too. */
    @Test
    fun ringShowsMediaMuteAndSilentRinger() {
        assertEquals(BubbleRing.NORMAL, bubbleRing(mediaMuted = false, ringerMode = AudioManager.RINGER_MODE_NORMAL))
        assertEquals(BubbleRing.NORMAL, bubbleRing(mediaMuted = false, ringerMode = AudioManager.RINGER_MODE_SILENT))
        assertEquals(BubbleRing.MEDIA_MUTED, bubbleRing(mediaMuted = true, ringerMode = AudioManager.RINGER_MODE_NORMAL))
        assertEquals(BubbleRing.MEDIA_MUTED, bubbleRing(mediaMuted = true, ringerMode = AudioManager.RINGER_MODE_VIBRATE))
        assertEquals(BubbleRing.SILENT_AND_MUTED, bubbleRing(mediaMuted = true, ringerMode = AudioManager.RINGER_MODE_SILENT))
        assertEquals("", bubbleRingDescription(BubbleRing.NORMAL))
        assertTrue(bubbleRingDescription(BubbleRing.MEDIA_MUTED).contains("Media is muted"))
        assertTrue(bubbleRingDescription(BubbleRing.SILENT_AND_MUTED).contains("silent"))
    }

    @Test
    fun pillDrawsEverySoundStateWithoutCrashing() {
        val states = listOf(
            PillVisualState(volumeFraction = 0.55f),
            PillVisualState(volumeFraction = 0f, muted = 1f),
            PillVisualState(volumeFraction = 0f, muted = 1f, silent = 1f),
            PillVisualState(volumeFraction = 0.55f, vibrate = true, vibrateShakeDp = 1f),
            PillVisualState(volumeFraction = 1f, onRight = true, size = PillSize.LARGE),
            PillVisualState(volumeFraction = 0.1f, size = PillSize.SMALL, see = 0.4f),
            PillVisualState(volumeFraction = 0.5f, thin = 1f),
        )
        val bitmap = android.graphics.Bitmap.createBitmap(200, 560, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        for (state in states) {
            drawPill(canvas, 200f, 560f, density = 2.625f, state = state, shader = null, useHardwareShader = false)
        }
        assertTrue(bitmap.width == 200 && bitmap.height == 560)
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
    fun brightnessPresetsLandWhereAndroidsOwnSliderShowsThem() {
        // Android's slider is a curve: its 50% is a setting of about 22, not 128.
        assertEquals(22, BrightnessCurve.settingFor(50))
        assertEquals(88, BrightnessCurve.settingFor(80))
        assertEquals(149, BrightnessCurve.settingFor(90))
        assertEquals(255, BrightnessCurve.settingFor(100))
        assertEquals(1, BrightnessCurve.settingFor(0))
        // Below 20% several percentages share the same few settings.
        for (percent in 20..100) assertNear(percent, BrightnessCurve.percentFor(BrightnessCurve.settingFor(percent)), 1)
        assertEquals(listOf(50, 80, 90), BrightnessCurve.PRESETS)
        assertEquals("Auto", BrightnessCurve.label(auto = true, percent = 80))
        assertEquals("80%", BrightnessCurve.label(auto = false, percent = 80))
    }

    private fun assertNear(expected: Int, actual: Int, tolerance: Int) =
        assertTrue("expected $expected, was $actual", kotlin.math.abs(expected - actual) <= tolerance)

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
        assertTrue(bubbleDescription(true, true).contains("half hidden at the screen edge"))
        assertTrue(bubbleDescription(true, true).contains("ring turns red while media is muted"))
    }

    /**
     * Owner request, 19 December 2026: one DriveLift notification instead of two. The bubble lives
     * in the accessibility service first, then the island's overlay service, and in its own service
     * (with its own notification) only when neither runs.
     */
    @Test
    fun theBubbleLivesInTheServiceThatAlreadyRuns() {
        assertEquals(BubbleHost.ACCESSIBILITY, bubbleHost(true, true, accessibilityRunning = true, islandOverlayRunning = false))
        assertEquals(BubbleHost.ACCESSIBILITY, bubbleHost(true, false, accessibilityRunning = true, islandOverlayRunning = false))
        assertEquals(BubbleHost.ISLAND_OVERLAY, bubbleHost(true, true, accessibilityRunning = false, islandOverlayRunning = true))
        assertEquals(BubbleHost.OWN_SERVICE, bubbleHost(true, true, accessibilityRunning = false, islandOverlayRunning = false))
        assertEquals(BubbleHost.NONE, bubbleHost(true, false, accessibilityRunning = false, islandOverlayRunning = false))
        assertEquals(BubbleHost.NONE, bubbleHost(false, true, accessibilityRunning = true, islandOverlayRunning = true))
    }
}
