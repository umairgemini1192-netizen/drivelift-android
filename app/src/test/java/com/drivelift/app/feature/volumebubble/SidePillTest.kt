package com.drivelift.app.feature.volumebubble

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.AudioManager
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.overlay.CockpitAccessibilityService
import com.drivelift.app.feature.sidepanel.SidePanelActivity
import com.drivelift.app.feature.sidepanel.SidePanelAppCache
import com.drivelift.app.feature.sidepanel.SidePanelTools
import com.drivelift.app.ui.MotionKit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.roundToInt

/** Unit tests for the two-part edge pill geometry, gestures, migration, prefs, and shader contract. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SidePillTest {
    /**
     * Showing the pill reads the installed apps on a background thread. In a test that thread can
     * outlive its test and load an Android class (AppOpsManager) while Robolectric clears up. The
     * class then stays broken for this whole test process and every test after it fails. No test
     * here looks at that list, so the warm-up counts as already under way.
     */
    @Before
    fun noAppListWarmUp() {
        ReflectionHelpers.setField(SidePanelAppCache, "warming", true)
    }

    @After
    fun appListWarmUpAgain() {
        ReflectionHelpers.setField(SidePanelAppCache, "warming", false)
    }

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

    /** Before preview.128 there was one choice; a saved Thin line stands for every screen, the other two leave the pill. */
    @Test
    fun theSavedFullScreenChoiceDecidesNormalScreensUntilThatRowIsUsed() {
        val prefs = VolumeBubblePrefs(ApplicationProvider.getApplicationContext())
        assertTrue("A new install rests as the line", prefs.restsAsLine)
        prefs.fullScreenMode = FullScreenMode.HIDE
        assertFalse(prefs.restsAsLine)
        prefs.fullScreenMode = FullScreenMode.STAY
        assertFalse(prefs.restsAsLine)
        prefs.fullScreenMode = FullScreenMode.THIN_LINE
        assertTrue(prefs.restsAsLine)

        // From here each row changes only itself.
        prefs.chooseFullScreenMode(FullScreenMode.HIDE)
        assertEquals(FullScreenMode.HIDE, prefs.fullScreenMode)
        assertTrue("Normal screens keep the line", prefs.restsAsLine)
        prefs.restsAsLine = false
        assertEquals(FullScreenMode.HIDE, prefs.fullScreenMode)
        prefs.chooseFullScreenMode(FullScreenMode.THIN_LINE)
        assertFalse("Normal screens keep the pill", prefs.restsAsLine)
    }

    /** Owner, 2 January 2027: "behavior should follow the settings". Both rows, every choice, on the real window. */
    @Test
    fun everyPairOfChoicesDoesWhatTheSettingsSay() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        try {
            window.show()
            val lp = window.pillViewForTest()!!.layoutParams as WindowManager.LayoutParams
            fun look() = when {
                lp.alpha < 0.5f -> "hidden"
                window.isThinTargetForTest() -> "line"
                else -> "pill"
            }
            for (normalLine in listOf(false, true)) {
                for (mode in FullScreenMode.entries) {
                    prefs.restsAsLine = normalLine
                    prefs.chooseFullScreenMode(mode)
                    shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS)
                    val normal = if (normalLine) "line" else "pill"
                    val full = when (mode) {
                        FullScreenMode.HIDE -> "hidden"
                        FullScreenMode.THIN_LINE -> "line"
                        FullScreenMode.STAY -> normal
                    }
                    window.setSystemBarsHiddenForTest(false)
                    assertEquals("normal screens, line=$normalLine $mode", normal, look())
                    window.setSystemBarsHiddenForTest(true)
                    assertEquals("full-screen app, line=$normalLine $mode", full, look())
                    window.setSystemBarsHiddenForTest(false)
                    assertEquals("back again, line=$normalLine $mode", normal, look())
                }
            }
        } finally {
            window.remove()
        }
    }

    /** On Home the line is no extra step: the touch that unfolds it also opens, and it folds again when left alone. */
    @Test
    fun oneTapOnTheRestingLineOpensThePanelAndTheLineComesBack() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        prefs.restsAsLine = true
        prefs.setPosition(onRight = false, y = 200, yMigrated = true)
        val density = context.resources.displayMetrics.density
        val app = shadowOf(context as android.app.Application)
        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        try {
            window.show()
            window.setSystemBarsHiddenForTest(false)
            val view = window.pillViewForTest()!!
            val lp = view.layoutParams as WindowManager.LayoutParams
            fun tap(screenXDp: Float, lower: Boolean): Boolean {
                shadowOf(Looper.getMainLooper()).idleFor(BubblePlacement.TUCK_DELAY_MS + 600, TimeUnit.MILLISECONDS)
                view.layout(0, 0, lp.width, lp.height)
                assertTrue("The line rests here", window.isThinTargetForTest())
                while (app.nextStartedActivity != null) Unit
                val x = screenXDp * density - lp.x
                val y = lp.height / 2f + (if (lower) 50f else -30f) * density
                val now = SystemClock.uptimeMillis()
                val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
                val up = MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_UP, x, y, 0)
                val taken = view.dispatchTouchEvent(down)
                if (taken) {
                    assertFalse("The touch unfolds the pill", window.isThinTargetForTest())
                    view.dispatchTouchEvent(up)
                }
                down.recycle()
                up.recycle()
                shadowOf(Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS)
                return taken
            }
            assertTrue(tap(6f, lower = true))
            assertEquals(SidePanelActivity::class.java.name, app.nextStartedActivity.component!!.className)
            assertTrue(tap(6f, lower = false))
            assertEquals(VolumePanelActivity::class.java.name, app.nextStartedActivity.component!!.className)
            assertFalse("The page beside the line keeps its touches", tap(34f, lower = true))
            assertNull(app.nextStartedActivity)
        } finally {
            window.remove()
        }
    }

    /** A pill just unfolded on Home doesn't stay over a game that opens next, and it isn't cut short by bars that come back. */
    @Test
    fun barsThatChangeWhileThePillIsUnfoldedFollowTheSettings() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        prefs.restsAsLine = true
        prefs.chooseFullScreenMode(FullScreenMode.HIDE)
        prefs.setPosition(onRight = false, y = 200, yMigrated = true)
        val density = context.resources.displayMetrics.density
        val later = { ms: Long -> shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS) }
        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        try {
            window.show()
            window.setSystemBarsHiddenForTest(false)
            val view = window.pillViewForTest()!!
            val lp = view.layoutParams as WindowManager.LayoutParams
            fun touch() {
                view.layout(0, 0, lp.width, lp.height)
                val now = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL)) {
                    val event = MotionEvent.obtain(now, now, action, 6f * density - lp.x, lp.height / 2f, 0)
                    assertTrue(view.dispatchTouchEvent(event))
                    event.recycle()
                }
                assertFalse("Unfolded", window.isThinTargetForTest())
            }
            touch()
            window.setSystemBarsHiddenForTest(true)
            assertTrue("Hide hides at once", lp.alpha < 0.5f)
            later(BubblePlacement.TUCK_DELAY_MS + 100)
            window.setSystemBarsHiddenForTest(false)
            assertTrue("Back on a normal screen as the line", lp.alpha > 0.5f && window.isThinTargetForTest())

            prefs.chooseFullScreenMode(FullScreenMode.THIN_LINE)
            window.setSystemBarsHiddenForTest(true)
            touch()
            window.setSystemBarsHiddenForTest(false)
            assertFalse("The bars coming back don't fold it", window.isThinTargetForTest())
            later(BubblePlacement.TUCK_DELAY_MS + 100)
            assertTrue("Left alone it folds", window.isThinTargetForTest())
        } finally {
            window.remove()
        }
    }

    /** The panel closes into the pill it came from, and only then the line returns. */
    @Test
    fun thePillWaitsUnderAnOpenPanelAndFoldsAfterIt() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        prefs.restsAsLine = true
        prefs.setPosition(onRight = false, y = 200, yMigrated = true)
        val density = context.resources.displayMetrics.density
        val later = { ms: Long -> shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS) }
        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        try {
            window.show()
            window.setSystemBarsHiddenForTest(false)
            val view = window.pillViewForTest()!!
            val lp = view.layoutParams as WindowManager.LayoutParams
            view.layout(0, 0, lp.width, lp.height)
            val now = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 6f * density - lp.x, lp.height / 2f, 0)
            val cancel = MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_CANCEL, 6f * density - lp.x, lp.height / 2f, 0)
            assertTrue(view.dispatchTouchEvent(down))
            view.dispatchTouchEvent(cancel)
            down.recycle()
            cancel.recycle()

            VolumePanelActivity.setOpenForTest(true)
            VolumeBubbleWindow.notifyPanelChanged()
            later(BubblePlacement.TUCK_DELAY_MS * 2)
            assertFalse("The pill waits under the panel", window.isThinTargetForTest())
            VolumePanelActivity.setOpenForTest(false)
            VolumeBubbleWindow.notifyPanelChanged()
            later(100)
            assertFalse("The panel closes into the pill", window.isThinTargetForTest())
            later(BubblePlacement.TUCK_DELAY_MS + 100)
            assertTrue("The line comes back", window.isThinTargetForTest())
        } finally {
            VolumePanelActivity.setOpenForTest(false)
            window.remove()
        }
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
            val lp = view!!.layoutParams as WindowManager.LayoutParams
            val winW = lp.width
            val winH = lp.height
            view.layout(0, 0, winW, winH)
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
        val lineW = com.drivelift.app.ui.Tokens.SidePill.THIN_LINE_DP * density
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
            val app = shadowOf(context as android.app.Application)
            while (app.nextStartedActivity != null) Unit
            assertTrue(view.dispatchTouchEvent(down))
            shadowOf(Looper.getMainLooper()).idleFor(BubblePlacement.TUCK_DELAY_MS + 50, TimeUnit.MILLISECONDS)
            assertFalse("It doesn't fold under a held finger", window.isThinTargetForTest())
            assertTrue(view.dispatchTouchEvent(up))
            down.recycle()
            up.recycle()
            shadowOf(Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS)
            assertNull("The first touch over a full-screen app opens nothing", app.nextStartedActivity)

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
    fun foregroundPackageOrNullIgnoresKeyboardAndSystemOverlays() {
        assertNull(
            BubblePlacement.foregroundPackageOrNull(
                incoming = "com.google.android.inputmethod.latin",
                selfPackage = "com.drivelift.app",
                keyboardPackage = "com.google.android.inputmethod.latin",
            ),
        )
        assertNull(
            BubblePlacement.foregroundPackageOrNull(
                incoming = "com.android.systemui",
                selfPackage = "com.drivelift.app",
                keyboardPackage = "com.google.android.inputmethod.latin",
            ),
        )
        assertNull(
            BubblePlacement.foregroundPackageOrNull(
                incoming = "com.drivelift.app",
                selfPackage = "com.drivelift.app",
                keyboardPackage = "com.google.android.inputmethod.latin",
            ),
        )
        assertEquals(
            "com.example.maps",
            BubblePlacement.foregroundPackageOrNull(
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

    private fun withEntrancesEnabled(block: () -> Unit) {
        val before = MotionKit.playEntrances
        MotionKit.playEntrances = true
        try {
            block()
        } finally {
            MotionKit.playEntrances = before
        }
    }

    private fun stepFrames(steps: Int, stepMs: Long = 16L) {
        val looper = shadowOf(Looper.getMainLooper())
        repeat(steps) { looper.idleFor(stepMs, TimeUnit.MILLISECONDS) }
    }

    @Test
    fun nextFrameDelayAlignsToDisplayVsync() {
        val ms60At12 = nextFrameDelayMs(frameTimeNanos = 0L, nowNanos = 0L, fps = 12, refreshHz = 60f)
        // 83.3 ms target - 8.3 ms half frame = 75 ms
        assertEquals(75L, ms60At12)
        val ms120At30 = nextFrameDelayMs(frameTimeNanos = 0L, nowNanos = 0L, fps = 30, refreshHz = 120f)
        // 33.3 ms target - 4.16 ms half frame = 29 ms
        assertEquals(29L, ms120At30)
        val ms120At6 = nextFrameDelayMs(frameTimeNanos = 0L, nowNanos = 2_000_000L, fps = 6, refreshHz = 120f)
        // 166.6 ms - 4.16 ms - 2 ms work = 160 ms
        assertEquals(160L, ms120At6)
    }

    @Test
    fun slideMovesOnEveryDisplayFrameIncludingBatterySaverAndLandsExactly() = withEntrancesEnabled {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        prefs.setPosition(onRight = false, y = 240, yMigrated = true)
        val power = context.getSystemService(PowerManager::class.java)
        shadowOf(power).setIsPowerSaveMode(true)

        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        try {
            window.show()
            window.refreshPowerSaveForTest()
            val view = window.pillViewForTest()!!
            val lp = view.layoutParams as WindowManager.LayoutParams
            view.layout(0, 0, lp.width, lp.height)
            // Warm up Choreographer/clock so the first slide frame isn't skewed by test init latency.
            stepFrames(2, 16L)

            val density = context.resources.displayMetrics.density
            val pillW = (prefs.pillSize.widthDp * density).roundToInt()
            val sW = context.resources.displayMetrics.widthPixels
            val expectedTargetWinX = BubblePlacement.pillShownX(
                onRight = false,
                pillWidthPx = pillW,
                marginPx = (com.drivelift.app.ui.Tokens.SidePill.SHOWN_MARGIN_DP * density).roundToInt(),
                screenWidthPx = sW,
            ) - (lp.width - pillW) / 2

            val frames = mutableListOf<Pair<Long, Int>>()
            var slideActive = false
            window.onFrameForTest = { frameNs, x, sliding ->
                if (sliding || slideActive) {
                    frames.add(frameNs to x)
                    slideActive = sliding
                }
            }

            val downX = lp.width / 2f
            val downY = lp.height / 2f - 10f
            val now = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, downX, downY, 0)
            assertTrue(view.dispatchTouchEvent(down))
            down.recycle()

            assertTrue("Expected slide to start", window.isSlideRunningForTest())
            stepFrames(24, 16L)
            val up = MotionEvent.obtain(now, now + 300, MotionEvent.ACTION_UP, downX, downY, 0)
            view.dispatchTouchEvent(up)
            up.recycle()
            window.onFrameForTest = null

            val distinctX = frames.map { it.second }.toSet()
            assertTrue(
                "Expected >= 6 distinct slide positions in battery saver, got distinctX=$distinctX frames=${frames.size}",
                distinctX.size >= 6,
            )
            val maxGapMs = frames.zipWithNext { a, b -> (b.first - a.first) / 1_000_000.0 }.maxOrNull() ?: 999.0
            assertTrue(
                "Expected display-frame spacing (<= 25 ms) during slide in battery saver, got maxGapMs=$maxGapMs",
                maxGapMs <= 25.0,
            )
            assertEquals("Slide should land exactly at target", expectedTargetWinX, lp.x)
            assertFalse("Slide should stop once arrived", window.isSlideRunningForTest())
        } finally {
            shadowOf(power).setIsPowerSaveMode(false)
            window.remove()
        }
    }

    @Test
    fun theSettledThinLineKeepsMovingAndShowsMuteAtOnce() = withEntrancesEnabled {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        prefs.fullScreenMode = FullScreenMode.THIN_LINE
        val audio = context.getSystemService(AudioManager::class.java)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 8, 0)
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)

        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        try {
            window.show()
            val view = window.pillViewForTest()!!
            val lp = view.layoutParams as WindowManager.LayoutParams
            view.layout(0, 0, lp.width, lp.height)

            window.setSystemBarsHiddenForTest(true)
            stepFrames(60, 16L)
            assertTrue("Thin line should settle at 1f", window.shownThinForTest() >= 0.99f)
            assertTrue("The light in the line keeps moving", window.isClockRunningForTest())

            // Mute media while the thin line is settled.
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            window.refreshSoundForTest()
            stepFrames(40, 16L)
            assertTrue("Expected shownMuted to reach 1f, was ${window.shownMutedForTest()}", window.shownMutedForTest() >= 0.99f)
            assertTrue("The red glow breathes", window.isClockRunningForTest())

            // Nobody sees it with the screen off.
            context.sendBroadcast(android.content.Intent(android.content.Intent.ACTION_SCREEN_OFF))
            stepFrames(5, 16L)
            assertFalse("No picture is drawn with the screen off", window.isClockRunningForTest())
        } finally {
            window.remove()
        }
    }

    /** Calm at rest, quicker only while the spark runs, and slow without any spark in Battery Saver. */
    @Test
    fun theThinLineDrawsFewPicturesAtRestAndMoreOnlyForItsSpark() = withEntrancesEnabled {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        prefs.fullScreenMode = FullScreenMode.THIN_LINE
        val power = shadowOf(context.getSystemService(PowerManager::class.java))
        power.setIsPowerSaveMode(false)
        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        fun gapsMs(steps: Int): List<Double> {
            val at = mutableListOf<Long>()
            window.onVisualFrameForTest = { frameNs, _, _, _ -> at.add(frameNs) }
            stepFrames(steps, 16L)
            window.onVisualFrameForTest = null
            return at.zipWithNext { a, b -> (b - a) / 1_000_000.0 }
        }
        try {
            window.show()
            val view = window.pillViewForTest()!!
            val lp = view.layoutParams as WindowManager.LayoutParams
            view.layout(0, 0, lp.width, lp.height)
            window.setSystemBarsHiddenForTest(true)
            stepFrames(200, 16L)
            assertTrue(window.shownThinForTest() >= 0.99f)

            // A little more than two rounds of the spark.
            val gaps = gapsMs(600)
            val quick = gaps.count { it < 60.0 }
            val calm = gaps.count { it >= 60.0 }
            assertTrue("The spark runs near 30 pictures a second, got $quick quick ones", quick >= 60)
            assertTrue("The rest stays near 12, got $calm calm ones", calm >= 40)
            assertTrue("Far fewer than the display's own 600, got ${gaps.size}", gaps.size <= 300)

            power.setIsPowerSaveMode(true)
            window.refreshPowerSaveForTest()
            stepFrames(20, 16L)
            val saver = gapsMs(400)
            assertTrue("Battery Saver draws 6 a second without the spark, got ${saver.min()} ms", saver.min() >= 110.0)
        } finally {
            window.onVisualFrameForTest = null
            power.setIsPowerSaveMode(false)
            window.remove()
        }
    }

    @Test
    fun theSparkRunsOnceARoundFromTheSeamToTheEnd() {
        assertEquals(-0.05f, lineSparkAt(0f), 0.001f)
        assertEquals(1.2f, lineSparkAt(1f / 3f), 0.01f)
        assertTrue("It runs on past the end, so its tail leaves too", lineSparkAt(0.416f) > 1.4f)
        assertEquals(NO_LINE_SPARK, lineSparkAt(0.42f), 0.001f)
        assertEquals(NO_LINE_SPARK, lineSparkAt(0.99f), 0.001f)
    }

    @Test
    fun edgeLineShaderDeclaresEveryUniformItIsGiven() {
        val given = listOf("edge", "side", "mid", "unit", "R", "w0", "time", "lvl", "slosh", "mute", "sil", "spark", "open", "a")
        val declared = Regex("""uniform\s+float\s+(\w+)\s*;""").findAll(EDGE_LINE_AGSL).map { it.groupValues[1] }.toList()
        assertEquals(given, declared)
        assertEquals(EDGE_LINE_AGSL.count { it == '(' }, EDGE_LINE_AGSL.count { it == ')' })
        assertEquals(EDGE_LINE_AGSL.count { it == '{' }, EDGE_LINE_AGSL.count { it == '}' })
    }

    /** Drawn in software, so this is the plain drawing: volume as height, red when muted, violet below, on both edges. */
    @Test
    fun theThinLineShowsTheVolumeMuteAndItsPanelHalfOnBothEdges() {
        val w = 120
        val h = 300
        fun draw(volume: Float, muted: Float, onRight: Boolean): Bitmap {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val state = PillVisualState(
                volumeFraction = volume, muted = muted, onRight = onRight, thin = 1f, lineSpark = NO_LINE_SPARK,
            )
            drawPill(Canvas(bmp), w.toFloat(), h.toFloat(), density = 2f, state = state)
            return bmp
        }
        for (onRight in listOf(false, true)) {
            fun Bitmap.at(y: Int) = getPixel(if (onRight) w - 2 else 1, y)
            fun isTeal(c: Int) = android.graphics.Color.green(c) > 90 && android.graphics.Color.red(c) < 60
            val half = draw(0.5f, 0f, onRight)
            val full = draw(1f, 0f, onRight)
            // Medium pill at density 2: the line is 291 px tall, its seam stands at 180.
            assertTrue("Teal below the surface", isTeal(half.at(165)))
            assertFalse("Dark glass above half volume", isTeal(half.at(60)))
            assertTrue("Full volume reaches up", isTeal(full.at(60)))
            val muted = draw(0f, 1f, onRight).at(95)
            assertTrue("Red when muted", android.graphics.Color.red(muted) > 120 && android.graphics.Color.green(muted) < 90)
            val lower = half.at(250)
            assertTrue("Violet below", android.graphics.Color.blue(lower) > 120 && android.graphics.Color.green(lower) < android.graphics.Color.blue(lower))
            val page = half.getPixel(w / 2, h / 2)
            assertEquals("Nothing is drawn over the page", 0, android.graphics.Color.alpha(page))
        }
    }

    /** Owner's Home and Battery page on preview.126: the thin line stood there although the status bar was on show. */
    @Test
    fun theAccessibilityPillKeepsItsShapeUntilAnAppReallyHidesTheStatusBar() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        prefs.fullScreenMode = FullScreenMode.THIN_LINE
        prefs.restsAsLine = false
        var hidden = false
        var asked = 0
        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY) {
            asked++
            hidden
        }
        val later = { ms: Long -> shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms)) }
        try {
            window.show()
            // What Android sends a window that stands above the status bar: no word of that bar.
            window.pillViewForTest()!!.dispatchApplyWindowInsets(
                WindowInsets.Builder().setVisible(WindowInsets.Type.statusBars(), false).build(),
            )
            later(50)
            assertFalse("No word of the status bar is not a full-screen app", window.isThinTargetForTest())

            // A video goes full screen inside its own app, so no new window tells of it.
            hidden = true
            later(1_100)
            assertTrue("The line belongs to a full-screen app", window.isThinTargetForTest())

            // Home comes back: the pill is there at once.
            hidden = false
            window.onForegroundPackageChanged("com.example.home")
            assertFalse("The pill returns with the status bar", window.isThinTargetForTest())
        } finally {
            window.remove()
        }
        val before = asked
        later(5_000)
        assertEquals("A removed pill asks no more", before, asked)
    }

    @Test
    fun leavingExcludedAppStraightIntoFullScreenDrawsThinLine() = withEntrancesEnabled {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        prefs.fullScreenMode = FullScreenMode.THIN_LINE
        prefs.excludedPackages = setOf("com.example.bank")

        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        try {
            window.show()
            val view = window.pillViewForTest()!!
            val lp = view.layoutParams as WindowManager.LayoutParams
            view.layout(0, 0, lp.width, lp.height)

            // Settle thin line in a full-screen video app.
            window.onForegroundPackageChanged("com.example.video")
            window.setSystemBarsHiddenForTest(true)
            stepFrames(60, 16L)
            assertTrue(window.shownThinForTest() >= 0.99f)
            assertTrue(window.isClockRunningForTest())

            // Enter excluded bank app while still full screen.
            window.onForegroundPackageChanged("com.example.bank")
            assertEquals(0f, lp.alpha, 0.001f)
            assertEquals(0f, window.shownPanelAlphaForTest(), 0.001f)
            assertFalse(window.isClockRunningForTest())

            // Return straight to the full-screen video app.
            window.onForegroundPackageChanged("com.example.video")
            assertEquals(1f, lp.alpha, 0.001f)
            assertTrue("Clock must wake to fade thin line back in", window.isClockRunningForTest())
            stepFrames(25, 16L)
            assertTrue("Expected shownPanelAlpha >= 0.99f, was ${window.shownPanelAlphaForTest()}", window.shownPanelAlphaForTest() >= 0.99f)
            assertTrue(window.shownThinForTest() >= 0.99f)
            assertTrue("The line lives again once faded back in", window.isClockRunningForTest())

            val bmp = Bitmap.createBitmap(lp.width, lp.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bmp))
            var visiblePixels = 0
            for (y in 0 until bmp.height step 4) {
                for (x in 0 until bmp.width) {
                    if (android.graphics.Color.alpha(bmp.getPixel(x, y)) > 0) visiblePixels++
                }
            }
            assertTrue("Thin line must draw visible pixels after leaving excluded app", visiblePixels > 0)
        } finally {
            window.remove()
        }
    }

    @Test
    fun rotationWhileWokenCancelsSlideAndRestoresThinLine() = withEntrancesEnabled {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        prefs.fullScreenMode = FullScreenMode.THIN_LINE

        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        try {
            window.show()
            val view = window.pillViewForTest()!!
            val lp = view.layoutParams as WindowManager.LayoutParams
            view.layout(0, 0, lp.width, lp.height)

            window.setSystemBarsHiddenForTest(true)
            stepFrames(60, 16L)
            assertTrue(window.shownThinForTest() >= 0.99f)

            val now = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, lp.width / 2f, lp.height / 2f, 0)
            val up = MotionEvent.obtain(now, now + 20, MotionEvent.ACTION_UP, lp.width / 2f, lp.height / 2f, 0)
            assertTrue(view.dispatchTouchEvent(down))
            assertTrue(view.dispatchTouchEvent(up))
            down.recycle()
            up.recycle()
            assertTrue(window.isFullScreenWokenForTest())
            assertTrue(window.isSlideRunningForTest())

            window.onConfigurationChanged()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse("Rotation must cancel in-flight slide", window.isSlideRunningForTest())
            assertFalse("Rotation must reset fullScreenWoken", window.isFullScreenWokenForTest())
            assertTrue("Rotation must restore thin line target", window.isThinTargetForTest())

            stepFrames(60, 16L)
            assertTrue("Expected thin line to settle after rotation, was ${window.shownThinForTest()}", window.shownThinForTest() >= 0.99f)
            assertTrue(window.isClockRunningForTest())
        } finally {
            window.remove()
        }
    }

    @Test
    fun sizeChangeSmallToLargeUpdatesTouchRegionToFitNewWindow() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        prefs.pillSize = PillSize.SMALL
        prefs.restsAsLine = false
        val density = context.resources.displayMetrics.density

        // Untrusted TYPE_APPLICATION_OVERLAY omits glow margin at every Android version.
        val untrusted = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        try {
            untrusted.show()
            val ulp = untrusted.pillViewForTest()!!.layoutParams as WindowManager.LayoutParams
            val (tightW, tightH) = BubblePlacement.pillWindowSizePx(PillSize.SMALL, density, includeGlowMargin = false)
            assertEquals("Untrusted overlay must omit glow margin width", tightW, ulp.width)
            assertEquals("Untrusted overlay must omit glow margin height", tightH, ulp.height)
        } finally {
            untrusted.remove()
        }

        // Trusted TYPE_ACCESSIBILITY_OVERLAY updates touchable region on size change via onSizeChanged.
        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        try {
            window.show()
            val view = window.pillViewForTest()!!
            val lp = view.layoutParams as WindowManager.LayoutParams
            view.layout(0, 0, lp.width, lp.height)
            val smallRect = window.lastTouchRectForTest()
            assertNotNull(smallRect)

            prefs.pillSize = PillSize.LARGE
            shadowOf(Looper.getMainLooper()).idle()
            val updatedLp = view.layoutParams as WindowManager.LayoutParams
            view.layout(0, 0, updatedLp.width, updatedLp.height)
            val largeRect = window.lastTouchRectForTest()
            assertNotNull(largeRect)

            assertTrue(
                "Large touch rect must be taller than Small (small=$smallRect, large=$largeRect, lp=${updatedLp.width}x${updatedLp.height}, view=${view.width}x${view.height})",
                largeRect!!.height() > smallRect!!.height(),
            )
            assertTrue("Touch rect must stay inside new window width", largeRect.left >= 0 && largeRect.right <= updatedLp.width)
            assertTrue("Touch rect must stay inside new window height", largeRect.top >= 0 && largeRect.bottom <= updatedLp.height)
            assertTrue("Touch rect width >= 48 dp", largeRect.width() >= (48f * density).roundToInt() - 1)
        } finally {
            window.remove()
        }
    }

    @Test
    fun hiddenWindowSetsLayoutParamsAlphaZeroAndStaysAttached() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        prefs.excludedPackages = setOf("com.example.bank")
        prefs.fullScreenMode = FullScreenMode.HIDE

        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        try {
            window.show()
            val view = window.pillViewForTest()!!
            val lp = view.layoutParams as WindowManager.LayoutParams
            assertEquals(1f, lp.alpha, 0.001f)

            window.onForegroundPackageChanged("com.example.bank")
            assertEquals(0f, lp.alpha, 0.001f)
            assertTrue((lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)
            assertEquals(View.VISIBLE, view.visibility)
            assertTrue(window.isShown)

            window.onForegroundPackageChanged("com.example.home")
            assertEquals(1f, lp.alpha, 0.001f)
            assertTrue((lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0)

            window.setSystemBarsHiddenForTest(true)
            assertEquals(0f, lp.alpha, 0.001f)
            assertEquals(View.VISIBLE, view.visibility)
            assertTrue(window.isShown)
        } finally {
            window.remove()
        }
    }

    @Test
    fun samePackageEventReachesNewWindowInAccessibilityService() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        prefs.excludedPackages = setOf("com.example.bank")
        Settings.Secure.putString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, "com.example.keyboard/.Latin")
        shadowOf(context.packageManager).addActivityIfNotPresent(ComponentName("com.example.bank", "com.example.bank.Main"))

        val service = Robolectric.buildService(CockpitAccessibilityService::class.java).get()
        val window1 = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        val window2 = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        try {
            window1.show()
            service.setVolumeBubbleForTest(window1)
            service.onAccessibilityEvent(
                AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
                    packageName = "com.example.bank"
                    className = "com.example.bank.Main"
                },
            )
            assertEquals(0f, (window1.pillViewForTest()!!.layoutParams as WindowManager.LayoutParams).alpha, 0.001f)

            // Replace with a brand-new window (simulating pill toggled off then on while bank app is foreground).
            window1.remove()
            window2.show()
            assertEquals(1f, (window2.pillViewForTest()!!.layoutParams as WindowManager.LayoutParams).alpha, 0.001f)
            service.setVolumeBubbleForTest(window2)

            service.onAccessibilityEvent(
                AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
                    packageName = "com.example.bank"
                    className = "com.example.bank.Main"
                },
            )
            assertEquals(
                "Same foreground package must still reach the new window",
                0f,
                (window2.pillViewForTest()!!.layoutParams as WindowManager.LayoutParams).alpha,
                0.001f,
            )

            // Keyboard event must not unhide the pill over the excluded bank app.
            service.onAccessibilityEvent(
                AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
                    packageName = "com.example.keyboard"
                    className = "android.inputmethodservice.SoftInputWindow"
                },
            )
            assertEquals(0f, (window2.pillViewForTest()!!.layoutParams as WindowManager.LayoutParams).alpha, 0.001f)
        } finally {
            service.setVolumeBubbleForTest(null)
            window1.remove()
            window2.remove()
        }
    }

    @Test
    fun shortMovementsFromRestShowMultipleIntermediateFrames() = withEntrancesEnabled {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        prefs.fullScreenMode = FullScreenMode.STAY
        val power = context.getSystemService(PowerManager::class.java)
        val audio = context.getSystemService(AudioManager::class.java)

        for (batterySaver in listOf(false, true)) {
            shadowOf(power).setIsPowerSaveMode(batterySaver)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, 2, 0)
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            VolumePanelActivity.setOpenForTest(false)

            val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
            try {
                window.show()
                window.refreshPowerSaveForTest()
                val view = window.pillViewForTest()!!
                val lp = view.layoutParams as WindowManager.LayoutParams
                view.layout(0, 0, lp.width, lp.height)

                // Let initial animations settle so a delayed rest callback is queued.
                stepFrames(200, 16L)

                val volValues = mutableListOf<Float>()
                val touchValues = mutableListOf<Float>()
                val alphaValues = mutableListOf<Float>()
                window.onVisualFrameForTest = { _, vol, upper, panelAlpha ->
                    volValues.add(vol)
                    touchValues.add(upper)
                    alphaValues.add(panelAlpha)
                }

                // (a) Volume step from rest.
                val startVol = window.shownVolumeForTest()
                val maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, maxVol, 0)
                window.refreshSoundForTest()
                volValues.clear()
                stepFrames(15, 16L)
                val midVol = volValues.filter { it > startVol + 0.01f && it < 0.99f }.toSet()
                assertTrue("batterySaver=$batterySaver volume step needs >=3 intermediate values, got $midVol (all=$volValues)", midVol.size >= 3)

                // Settle back at rest before touch light test.
                stepFrames(200, 16L)
                touchValues.clear()

                // (b) Touch light from rest.
                val now = SystemClock.uptimeMillis()
                val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, lp.width / 2f, lp.height / 2f - 10f, 0)
                assertTrue(view.dispatchTouchEvent(down))
                down.recycle()
                stepFrames(15, 16L)
                val midTouch = touchValues.filter { it > 0.01f && it < 0.99f }.toSet()
                assertTrue("batterySaver=$batterySaver touch light needs >=3 intermediate values, got $midTouch n=${touchValues.size}", midTouch.size >= 3)
                val up = MotionEvent.obtain(now, now + 200, MotionEvent.ACTION_UP, lp.width / 2f, lp.height / 2f - 10f, 0)
                view.dispatchTouchEvent(up)
                up.recycle()

                // Settle back at rest before panel fade test.
                stepFrames(200, 16L)
                alphaValues.clear()

                // (c) Panel fade from rest.
                VolumePanelActivity.setOpenForTest(true)
                VolumeBubbleWindow.notifyPanelChanged()
                stepFrames(20, 16L)
                val midAlpha = alphaValues.filter { it > 0.01f && it < 0.99f }.toSet()
                assertTrue("batterySaver=$batterySaver panel fade needs >=3 intermediate values, got $midAlpha (all=$alphaValues)", midAlpha.size >= 3)
            } finally {
                VolumePanelActivity.setOpenForTest(false)
                window.onVisualFrameForTest = null
                window.remove()
            }
        }
        shadowOf(power).setIsPowerSaveMode(false)
    }

    @Test
    fun heldTouchRunsAtActiveFps() = withEntrancesEnabled {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        prefs.fullScreenMode = FullScreenMode.STAY
        val power = context.getSystemService(PowerManager::class.java)
        shadowOf(power).setIsPowerSaveMode(false)

        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        try {
            window.show()
            val view = window.pillViewForTest()!!
            val lp = view.layoutParams as WindowManager.LayoutParams
            view.layout(0, 0, lp.width, lp.height)
            stepFrames(200, 16L)

            val now = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, lp.width / 2f, lp.height / 2f - 10f, 0)
            assertTrue(view.dispatchTouchEvent(down))
            down.recycle()

            // Let slide and touch glow settle while finger stays held down.
            stepFrames(160, 16L)
            assertTrue("Touch should remain held at 1f, was ${window.shownUpperForTest()}", window.shownUpperForTest() >= 0.99f)

            val timestampsNs = mutableListOf<Long>()
            window.onVisualFrameForTest = { frameNs, _, _, _ -> timestampsNs.add(frameNs) }
            stepFrames(35, 16L) // ~560 ms
            window.onVisualFrameForTest = null

            val gapsMs = timestampsNs.zipWithNext { a, b -> (b - a) / 1_000_000.0 }
            assertTrue("Expected multiple frames while touch held, got ${timestampsNs.size}", gapsMs.size >= 8)
            val avgGapMs = gapsMs.average()
            assertTrue("Expected held touch near 30 fps (avg <= 45 ms), got $avgGapMs ms", avgGapMs <= 45.0)
        } finally {
            window.onVisualFrameForTest = null
            window.remove()
        }
    }

    @Test
    fun everyNewSettingSurvivesRestartAndReachesPillWindow() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true

        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        try {
            window.show()
            prefs.onRight = false
            prefs.pillSize = PillSize.LARGE
            prefs.chooseFullScreenMode(FullScreenMode.HIDE)
            prefs.restsAsLine = false
            prefs.seeThroughPercent = 40
            prefs.vibrateOnTouch = false
            prefs.showRecentApps = false
            prefs.panelColumns = 5
            prefs.showAppNames = false
            prefs.excludedPackages = setOf("com.example.bank")
            shadowOf(Looper.getMainLooper()).idle()

            // Fresh instance simulates app restart.
            val reloaded = VolumeBubblePrefs(context)
            assertFalse(reloaded.onRight)
            assertEquals(PillSize.LARGE, reloaded.pillSize)
            assertEquals(FullScreenMode.HIDE, reloaded.fullScreenMode)
            assertFalse(reloaded.restsAsLine)
            assertEquals(40, reloaded.seeThroughPercent)
            assertFalse(reloaded.vibrateOnTouch)
            assertFalse(reloaded.showRecentApps)
            assertEquals(5, reloaded.panelColumns)
            assertFalse(reloaded.showAppNames)
            assertEquals(setOf("com.example.bank"), reloaded.excludedPackages)

            // Reaches live window: excluded app hides pill, size updates lp.
            val lp = window.pillViewForTest()!!.layoutParams as WindowManager.LayoutParams
            val density = context.resources.displayMetrics.density
            assertEquals((PillSize.LARGE.heightDp * density).roundToInt() + (12f * density).roundToInt() * 2, lp.height)
            window.onForegroundPackageChanged("com.example.bank")
            assertEquals(0f, lp.alpha, 0.001f)
        } finally {
            window.remove()
        }
    }

    @Test
    fun toolGlobalActionRequiresServiceAndWaitsForPanelClose() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = VolumeBubblePrefs(context)
        prefs.enabled = true
        val window = VolumeBubbleWindow(context, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        try {
            window.show()
            // Without service running, performGlobalToolAction returns false.
            CockpitAccessibilityService.isRunningOverrideForTest = false
            CockpitAccessibilityService.globalActionRunnerForTest = null
            assertFalse(CockpitAccessibilityService.performGlobalToolAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT))

            // With service running, waits until SidePanelActivity.isOpen is false and hides pill immediately.
            var calledWith: Int? = null
            CockpitAccessibilityService.isRunningOverrideForTest = true
            CockpitAccessibilityService.globalActionRunnerForTest = { action ->
                assertFalse("Panel must be closed before global action fires", SidePanelActivity.isOpen)
                calledWith = action
                true
            }
            SidePanelActivity.setOpenForTest(true)
            SidePanelTools.scheduleGlobalActionAfterClose(
                action = android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT,
                delayMs = 50L,
            )
            shadowOf(Looper.getMainLooper()).idleFor(80L, TimeUnit.MILLISECONDS)
            assertNull("Action must not fire while panel is still open", calledWith)
            val lp = window.pillViewForTest()!!.layoutParams as WindowManager.LayoutParams
            assertEquals("Pill must be hidden before global action", 0f, lp.alpha, 0.001f)

            SidePanelActivity.setOpenForTest(false)
            shadowOf(Looper.getMainLooper()).idleFor(100L, TimeUnit.MILLISECONDS)
            assertEquals(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT, calledWith)
        } finally {
            SidePanelActivity.setOpenForTest(false)
            CockpitAccessibilityService.isRunningOverrideForTest = null
            CockpitAccessibilityService.globalActionRunnerForTest = null
            window.remove()
        }
    }
}
