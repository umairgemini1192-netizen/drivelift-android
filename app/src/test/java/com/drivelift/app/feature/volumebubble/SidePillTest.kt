package com.drivelift.app.feature.volumebubble

import android.media.AudioManager
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.roundToInt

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

    @Test
    fun dragToOtherEdgeKeepsNewHeightUsingRealWindow() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        prefs.setPosition(onRight = true, y = 200, yMigrated = true)

        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        try {
            window.show()
            val view = window.pillViewForTest()
            assertNotNull(view)
            val density = context.resources.displayMetrics.density
            val size = prefs.pillSize
            val pillH = (size.heightDp * density).roundToInt()
            val (winW, winH) = BubblePlacement.pillWindowSizePx(size, density, includeGlowMargin = true)
            view!!.layout(0, 0, winW, winH)

            val lp = view.layoutParams as WindowManager.LayoutParams
            val downTime = SystemClock.uptimeMillis()
            val startRawX = lp.x + winW / 2f
            val startRawY = lp.y + winH / 2f
            val moveX = -260f // drag toward left edge
            val moveY = 180f  // drag lower

            val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, winW / 2f, winH / 2f, 0)
            down.setLocation(startRawX, startRawY)
            // Use raw screen coordinates by offsetting event location via offsetLocation? Robolectric keeps rawX==x unless set.
            val localDown = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, winW / 2f, winH / 2f, 0)
            assertTrue(view.dispatchTouchEvent(localDown))
            val move = MotionEvent.obtain(downTime, downTime + 40, MotionEvent.ACTION_MOVE, winW / 2f + moveX, winH / 2f + moveY, 0)
            assertTrue(view.dispatchTouchEvent(move))
            val up = MotionEvent.obtain(downTime, downTime + 80, MotionEvent.ACTION_UP, winW / 2f + moveX, winH / 2f + moveY, 0)
            assertTrue(view.dispatchTouchEvent(up))

            localDown.recycle()
            move.recycle()
            up.recycle()
            down.recycle()

            val expectedY = BubblePlacement.clampPillY(
                200 + moveY.roundToInt(),
                size,
                density,
                context.resources.displayMetrics.heightPixels,
            )
            assertFalse("Expected drag across screen to flip to left edge", prefs.onRight)
            assertEquals("Expected drag to keep new Y instead of overwriting with old Y", expectedY, prefs.y)
            assertTrue(pillH > 0)
        } finally {
            window.remove()
        }
    }

    @Test
    fun thinLineSitsAtRealScreenEdgeOnBothSidesAndAllSizes() {
        val density = 2.625f
        val screenW = 1080
        val lineW = 2.3f * density
        for (size in PillSize.entries) {
            val pillW = (size.widthDp * density).roundToInt()
            val restPx = (size.restShownDp * density).roundToInt()
            val (winW, _) = BubblePlacement.pillWindowSizePx(size, density, includeGlowMargin = true)
            val neededInward = maxOf(0, (BubblePlacement.pillTouchWidthDp(size) * density).roundToInt() - restPx)
            val glow = (12f * density).roundToInt()
            val fullW = maxOf(winW, pillW + maxOf(glow, neededInward) * 2)

            for (onRight in listOf(false, true)) {
                val restPillX = BubblePlacement.pillRestX(onRight, pillW, restPx, screenW)
                val winLeft = restPillX - (fullW - pillW) / 2
                val localX = BubblePlacement.thinLineLeftPx(onRight, winLeft, fullW, screenW, lineW)
                val screenX = winLeft + localX
                val expectedScreenX = if (onRight) screenW - lineW else 0f
                assertEquals(
                    "size=${size.name} onRight=$onRight thin line should sit on screen edge",
                    expectedScreenX,
                    screenX,
                    0.5f,
                )
            }
        }
    }

    @Test
    fun touchAreaReaches48DpInwardAndExcludesGlowMargin() {
        val density = 2.625f
        val screenW = 1080
        val minTouchPx = (48f * density).roundToInt()
        for (size in PillSize.entries) {
            val pillW = (size.widthDp * density).roundToInt()
            val restPx = (size.restShownDp * density).roundToInt()
            val glow = (12f * density).roundToInt()
            val neededInward = maxOf(0, minTouchPx - restPx)
            val extra = maxOf(glow, neededInward)
            val winW = pillW + extra * 2
            val (_, winH) = BubblePlacement.pillWindowSizePx(size, density, includeGlowMargin = true)

            for (onRight in listOf(false, true)) {
                val restPillX = BubblePlacement.pillRestX(onRight, pillW, restPx, screenW)
                val winLeft = restPillX - (winW - pillW) / 2
                val (tLeft, tRight) = BubblePlacement.pillTouchRectInWindow(
                    onRight = onRight,
                    size = size,
                    density = density,
                    windowLeftPx = winLeft,
                    windowWidthPx = winW,
                    windowHeightPx = winH,
                    pillTopInWindowPx = 0,
                    screenWidthPx = screenW,
                )
                assertTrue("${size.name} onRight=$onRight width >= 48dp", tRight - tLeft >= minTouchPx - 1)
                if (onRight) {
                    assertEquals(screenW, winLeft + tRight)
                    assertTrue("tLeft=${tLeft} should stay inside window", tLeft in 0..winW)
                } else {
                    assertEquals(0, winLeft + tLeft)
                    assertTrue("tRight=${tRight} should stay inside window", tRight in 0..winW)
                }

                // When slid out, the extra 12 dp glow margin beyond the 48 dp touch strip is excluded.
                val shownPillX = BubblePlacement.pillShownX(onRight, pillW, (2f * density).roundToInt(), screenW)
                val shownWinLeft = shownPillX - (winW - pillW) / 2
                val (sLeft, sRight) = BubblePlacement.pillTouchRectInWindow(
                    onRight = onRight,
                    size = size,
                    density = density,
                    windowLeftPx = shownWinLeft,
                    windowWidthPx = winW,
                    windowHeightPx = winH,
                    pillTopInWindowPx = 0,
                    screenWidthPx = screenW,
                )
                assertTrue("${size.name} slid-out onRight=$onRight width >= 48dp", sRight - sLeft >= minTouchPx - 1)
                if (onRight) {
                    assertTrue("${size.name} slid-out right excludes left glow margin", sLeft > 0)
                } else {
                    assertTrue("${size.name} slid-out left excludes right glow margin", sRight < winW)
                }
            }
        }
    }

    @Test
    fun firstTouchWakesThinLineAndTuckReThinsIt() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        prefs.fullScreenMode = FullScreenMode.THIN_LINE

        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        try {
            window.show()
            val view = window.pillViewForTest()!!
            val lp = view.layoutParams as WindowManager.LayoutParams
            view.layout(0, 0, lp.width, lp.height)

            window.setSystemBarsHiddenForTest(true)
            assertTrue(window.isThinTargetForTest())
            assertFalse(window.isFullScreenWokenForTest())

            val now = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, lp.width / 2f, lp.height / 2f, 0)
            val up = MotionEvent.obtain(now, now + 20, MotionEvent.ACTION_UP, lp.width / 2f, lp.height / 2f, 0)
            assertTrue(view.dispatchTouchEvent(down))
            assertTrue(view.dispatchTouchEvent(up))
            down.recycle()
            up.recycle()

            // Stays woken after ACTION_UP so second touch acts normally.
            assertTrue(window.isFullScreenWokenForTest())
            assertFalse(window.isThinTargetForTest())

            // After the tuck delay, it returns to the thin line.
            shadowOf(Looper.getMainLooper()).idleFor(BubblePlacement.TUCK_DELAY_MS + 50, TimeUnit.MILLISECONDS)
            assertFalse(window.isFullScreenWokenForTest())
            assertTrue(window.isThinTargetForTest())
        } finally {
            window.remove()
        }
    }

    @Test
    fun panelStartPillAtEdgeUsesRealPillWhenOnAndOldDefaultWhenOff() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        val density = 2.625f
        val screenW = 1080f
        val screenH = 2400f

        prefs.enabled = true
        prefs.onRight = false
        prefs.pillSize = PillSize.LARGE
        prefs.y = 500
        val onStart = PanelStart.pillAtEdge(prefs, density, screenW, screenH)
        assertEquals(PillSize.LARGE.heightDp * density, onStart.box.height, 0.5f)
        assertEquals(500f, onStart.box.top, 0.5f)
        assertEquals(PillSize.LARGE.rDp * density, onStart.corner, 0.5f)

        prefs.enabled = false
        val offStart = PanelStart.pillAtEdge(prefs, density, screenW, screenH)
        assertEquals(48f * density, offStart.box.height, 0.5f)
        assertEquals(24f * density, offStart.corner, 0.5f)
        assertTrue(offStart.box.right > screenW)
    }

    @Test
    fun nextForegroundPackageIgnoresKeyboardAndSystemOverlays() {
        assertEquals(
            "com.example.bank",
            BubblePlacement.nextForegroundPackage(
                current = "com.example.bank",
                incoming = "com.google.android.inputmethod.latin",
                selfPackage = "com.drivelift.app",
                keyboardPackage = "com.google.android.inputmethod.latin",
            ),
        )
        assertEquals(
            "com.example.bank",
            BubblePlacement.nextForegroundPackage(
                current = "com.example.bank",
                incoming = "com.android.systemui",
                selfPackage = "com.drivelift.app",
                keyboardPackage = "com.google.android.inputmethod.latin",
            ),
        )
        assertEquals(
            "com.example.bank",
            BubblePlacement.nextForegroundPackage(
                current = "com.example.bank",
                incoming = "com.drivelift.app",
                selfPackage = "com.drivelift.app",
                keyboardPackage = "com.google.android.inputmethod.latin",
            ),
        )
        assertEquals(
            "com.example.maps",
            BubblePlacement.nextForegroundPackage(
                current = "com.example.bank",
                incoming = "com.example.maps",
                selfPackage = "com.drivelift.app",
                keyboardPackage = "com.google.android.inputmethod.latin",
            ),
        )
    }

    @Test
    fun talkBackExposesFourPillActions() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        try {
            window.show()
            val view = window.pillViewForTest()!!
            val info = AccessibilityNodeInfo.obtain()
            view.onInitializeAccessibilityNodeInfo(info)
            val labels = info.actionList.mapNotNull { it.label?.toString() }.toSet()
            assertTrue("Missing Open volume: $labels", "Open volume" in labels)
            assertTrue("Missing Open side panel: $labels", "Open side panel" in labels)
            assertTrue("Missing Mute or unmute media: $labels", "Mute or unmute media" in labels)
            assertTrue("Missing Vibrate or ring: $labels", "Vibrate or ring" in labels)
            info.recycle()
        } finally {
            window.remove()
        }
    }
}
