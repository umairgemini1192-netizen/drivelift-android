package com.drivelift.app.feature.volumebubble

import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI

/** Unit tests for the two-part edge pill geometry, gestures, migration, prefs, and shader contract. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SidePillTest {
    @Test
    fun hitHalfFollowsTheSeamAtAllThreeSizesAndBothEdges() {
        val density = 2.625f
        for (size in PillSize.entries) {
            val h = size.heightDp * density
            val seam = 100f + h / 2f + 0.75f * size.rDp * density
            assertEquals(PillHalf.UPPER, BubblePlacement.pillHitHalf(seam - 1f, 100f, size, density))
            assertEquals(PillHalf.LOWER, BubblePlacement.pillHitHalf(seam + 1f, 100f, size, density))
            assertEquals(PillHalf.UPPER, BubblePlacement.pillHitHalf(seam - 4f * density, 100f, size, density))
            assertEquals(PillHalf.LOWER, BubblePlacement.pillHitHalf(seam + 4f * density, 100f, size, density))
            assertEquals(PillHalf.UPPER, BubblePlacement.pillHitHalf(100f, 100f, size, density))
            assertEquals(PillHalf.LOWER, BubblePlacement.pillHitHalf(100f + h - 1f, 100f, size, density))

            // Both edges keep exact visible widths at rest and margin when slid out.
            val wPx = (size.widthDp * density).toInt()
            val restPx = (size.restShownDp * density).toInt()
            val leftRest = BubblePlacement.pillRestX(false, wPx, restPx, 1080)
            val rightRest = BubblePlacement.pillRestX(true, wPx, restPx, 1080)
            assertEquals(restPx, leftRest + wPx)
            assertEquals(restPx, 1080 - rightRest)
            val marginPx = (2f * density).toInt()
            assertEquals(marginPx, BubblePlacement.pillShownX(false, wPx, marginPx, 1080))
            assertEquals(1080 - wPx - marginPx, BubblePlacement.pillShownX(true, wPx, marginPx, 1080))
        }
    }

    @Test
    fun touchTargetsStayAtLeast48DpAtEverySize() {
        for (size in PillSize.entries) {
            assertTrue("${size.name} touch width >= 48dp", BubblePlacement.pillTouchWidthDp(size) >= 48f)
            assertTrue("${size.name} upper >= 48dp", size.upperDp >= 48f)
            assertTrue("${size.name} lower >= 48dp", size.lowerDp >= 48f)
        }
    }

    @Test
    fun lowerTapActsAtOnceAndMixedHalvesNeverMute() {
        val taps = BubbleTaps()
        val firstLower = taps.onTap(PillHalf.LOWER)
        assertEquals(BubbleGesture.OPEN_SIDE_PANEL, firstLower.immediate)
        assertNull(firstLower.flushed)
        assertNull(taps.onQuiet())

        // Upper then lower: two separate single taps, never a mute.
        assertNull(taps.onTap(PillHalf.UPPER).immediate)
        val mixed = taps.onTap(PillHalf.LOWER)
        assertEquals(BubbleGesture.OPEN_SIDE_PANEL, mixed.immediate)
        assertEquals(BubbleGesture.OPEN_PANEL, mixed.flushed)
        assertNull(taps.onQuiet())

        // Two uppers then lower: double tap flushed as mute, plus side panel.
        assertNull(taps.onTap(PillHalf.UPPER).immediate)
        assertNull(taps.onTap(PillHalf.UPPER).immediate)
        val dblMixed = taps.onTap(PillHalf.LOWER)
        assertEquals(BubbleGesture.OPEN_SIDE_PANEL, dblMixed.immediate)
        assertEquals(BubbleGesture.TOGGLE_MEDIA_MUTE, dblMixed.flushed)

        // Triple tap on upper fires vibrate immediately.
        assertNull(taps.onTap(PillHalf.UPPER).immediate)
        assertNull(taps.onTap(PillHalf.UPPER).immediate)
        assertEquals(BubbleGesture.TOGGLE_VIBRATE, taps.onTap(PillHalf.UPPER).immediate)
        assertNull(taps.onQuiet())

        // Drag cancels pending upper taps.
        assertNull(taps.onTap(PillHalf.UPPER).immediate)
        taps.cancel()
        assertNull(taps.onQuiet())
    }

    @Test
    fun oldBubbleYMigrationKeepsVerticalCentreAndClampsOnRotation() {
        // Old 48 dp bubble at y = 500 with height 126 px -> centre = 563 px.
        val migrated = BubblePlacement.migrateOldBubbleY(
            storedY = 500,
            oldBubbleHeightPx = 126,
            newPillHeightPx = 384,
            screenHeightPx = 2400,
        )
        assertEquals(563, migrated + 384 / 2)

        // Off-screen top and bottom clamp safely.
        assertEquals(0, BubblePlacement.migrateOldBubbleY(-300, 126, 384, 2400))
        assertEquals(2016, BubblePlacement.migrateOldBubbleY(2900, 126, 384, 2400))

        // Rotation to shorter landscape screen clamps pill inside height.
        assertEquals(1080 - 384, BubblePlacement.clampPillY(1500, PillSize.MEDIUM, 2.63f, 1080))
    }

    @Test
    fun ringAndSpeakerLiftMatchEverySoundState() {
        assertEquals(BubbleRing.NORMAL, bubbleRing(mediaMuted = false, AudioManager.RINGER_MODE_NORMAL))
        assertEquals(BubbleRing.MEDIA_MUTED, bubbleRing(mediaMuted = true, AudioManager.RINGER_MODE_NORMAL))
        assertEquals(BubbleRing.SILENT_AND_MUTED, bubbleRing(mediaMuted = true, AudioManager.RINGER_MODE_SILENT))
        assertEquals(BubbleRing.MEDIA_MUTED, bubbleRing(mediaMuted = true, AudioManager.RINGER_MODE_VIBRATE))
        assertEquals(0f, speakerLiftR(0f), 0.001f)
        assertEquals(0f, speakerLiftR(0.52f), 0.001f)
        assertEquals(0.52f, speakerLiftR(0.76f), 0.001f)
        assertEquals(0.52f, speakerLiftR(1f), 0.001f)
        assertTrue(speakerLiftR(0.64f) in 0.2f..0.32f)
    }

    @Test
    fun pillShaderDeclaresEveryUniformAndHelperPointsMatch() {
        val uniforms = listOf("ctr", "R", "side", "time", "lvl", "slosh", "mute", "sil", "up", "dp", "lw", "see", "thin", "teal")
        for (u in uniforms) {
            assertTrue("Missing uniform $u in PILL_BODY_AGSL", Regex("""uniform\s+float[23]?\s+$u\s*;""").containsMatchIn(PILL_BODY_AGSL))
        }
        assertEquals(PILL_BODY_AGSL.count { it == '(' }, PILL_BODY_AGSL.count { it == ')' })
        assertEquals(PILL_BODY_AGSL.count { it == '{' }, PILL_BODY_AGSL.count { it == '}' })
        assertEquals(49, PILL_CHEVRON_POINTS.size)
        assertEquals(11, PILL_CHEVRON_POINTS.count { it.group == 0 })
        assertEquals(27, PILL_CHEVRON_POINTS.count { it.group == 1 })
        assertEquals(11, PILL_CHEVRON_POINTS.count { it.group == 2 })

        assertEquals(1.45f, pillLineWidth(20f), 0.001f)
        assertTrue(pillLineWidth(40f) >= 1f)
        assertEquals(0f, pillSlosh(0f), 0.001f)
        assertTrue(pillSlosh(0.1f) > 0f)
        assertEquals(0f, wrapPillTime((200.0 * PI).toFloat()), 0.01f)
    }

    @Test
    fun prefsPersistNewPillSettingsAlongsideExistingKeys() {
        val prefs = VolumeBubblePrefs(ApplicationProvider.getApplicationContext())
        assertEquals(PillSize.MEDIUM, prefs.pillSize)
        assertEquals(FullScreenMode.THIN_LINE, prefs.fullScreenMode)
        assertEquals(0, prefs.seeThroughPercent)
        assertTrue(prefs.excludedPackages.isEmpty())

        prefs.pillSize = PillSize.LARGE
        prefs.fullScreenMode = FullScreenMode.HIDE
        prefs.seeThroughPercent = 45
        prefs.vibrateOnTouch = false
        prefs.showRecentApps = false
        prefs.excludedPackages = setOf("com.example.bank")
        prefs.yMigrated = true

        val again = VolumeBubblePrefs(ApplicationProvider.getApplicationContext())
        assertEquals(PillSize.LARGE, again.pillSize)
        assertEquals(FullScreenMode.HIDE, again.fullScreenMode)
        assertEquals(45, again.seeThroughPercent)
        assertEquals(false, again.vibrateOnTouch)
        assertEquals(false, again.showRecentApps)
        assertEquals(setOf("com.example.bank"), again.excludedPackages)
        assertTrue(again.yMigrated)
    }
}
