package com.drivelift.app.feature.volumebubble

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Region
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Choreographer
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.core.content.ContextCompat
import com.drivelift.app.feature.sidepanel.SidePanelActivity
import com.drivelift.app.feature.sidepanel.SidePanelAppCache
import com.drivelift.app.ui.LiveShader
import com.drivelift.app.ui.MotionKit
import com.drivelift.app.ui.MotionLevel
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.motionLevelOf
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The two-part floating edge pill window.
 *
 * Upper half: today's volume bubble (one tap after 260 ms opens [VolumePanelActivity], two mute
 * or unmute media, three switch vibrate and ring). Lower half: one immediate tap opens
 * [SidePanelActivity]. Drag either half anywhere and it snaps to the nearest edge.
 *
 * Hosted by whichever DriveLift service already runs (accessibility first, then island overlay,
 * then [VolumeBubbleService]).
 */
class VolumeBubbleWindow(
    private val context: Context,
    private val windowType: Int,
    private val readBarsHidden: (Context) -> Boolean = ::statusBarIsHidden,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var pillView: PillOverlayView? = null
    private var params: WindowManager.LayoutParams? = null
    private val taps = BubbleTaps()
    private val quiet = Runnable { taps.onQuiet()?.let(::perform) }
    private val tuck = Runnable {
        // Under an open panel the pill keeps its shape, so the panel closes into it; the line follows after that.
        // Under a finger it waits as well: lifting it starts the wait again.
        if (fullScreenWoken && !fingerDown && !panelOpen()) {
            fullScreenWoken = false
            applyVisibilityAndState()
        }
        slideTo(out = false)
    }
    private val refresh = Runnable { refreshSoundState() }
    private var soundReceiver: BroadcastReceiver? = null
    private var screenReceiver: BroadcastReceiver? = null
    private var prefsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var writingOwnPosition = false
    private var lastForegroundPkg: String? = null
    private var systemBarsHidden = false
    private var fullScreenWoken = false
    private var wasPanelOpen = false
    private var fingerDown = false
    private var suppressedForTool = false
    private val clearToolSuppression = Runnable {
        suppressedForTool = false
        applyVisibilityAndState()
    }

    /**
     * Android tells a window only about the bars that stand above it. The accessibility overlay stands above the
     * status bar, so its own insets never hold that bar, and it would take every screen for a full-screen app.
     * It asks for the state of the display instead: on every change of the window in front, and once a second
     * for an app that hides the bars without one.
     */
    private val asksDisplayForBars = windowType == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
    private var barsHiddenForTest: Boolean? = null
    private val watchBars = object : Runnable {
        override fun run() {
            handler.removeCallbacks(this)
            if (pillView == null) return
            onBarsHidden(barsHiddenForTest ?: readBarsHidden(context))
            handler.postDelayed(this, Tokens.SidePill.BARS_CHECK_MS)
        }
    }

    private fun onBarsHidden(hidden: Boolean) {
        if (hidden == systemBarsHidden) return
        systemBarsHidden = hidden
        if (!hidden && !VolumeBubblePrefs(context).restsAsLine) fullScreenWoken = false
        applyVisibilityAndState()
    }

    private fun panelOpen(): Boolean = VolumePanelActivity.isOpen || SidePanelActivity.isOpen

    val isShown: Boolean get() = pillView != null

    internal fun pillViewForTest(): View? = pillView
    internal fun isFullScreenWokenForTest(): Boolean = fullScreenWoken
    internal fun setSystemBarsHiddenForTest(hidden: Boolean) {
        barsHiddenForTest = hidden
        onBarsHidden(hidden)
        applyVisibilityAndState()
    }
    internal fun isThinTargetForTest(): Boolean = pillView?.isThinNow() == true
    internal fun isClockRunningForTest(): Boolean = pillView?.isClockRunning() == true
    internal fun isSlideRunningForTest(): Boolean = pillView?.isSlideRunning() == true
    internal fun shownMutedForTest(): Float = pillView?.shownMutedForTest() ?: 0f
    internal fun shownVolumeForTest(): Float = pillView?.shownVolumeForTest() ?: 0f
    internal fun shownUpperForTest(): Float = pillView?.shownUpperForTest() ?: 0f
    internal fun shownThinForTest(): Float = pillView?.shownThinForTest() ?: 0f
    internal fun shownPanelAlphaForTest(): Float = pillView?.shownPanelAlphaForTest() ?: 0f
    internal fun refreshSoundForTest() { refreshSoundState() }
    internal fun refreshPowerSaveForTest() { pillView?.refreshPowerSave() }
    internal fun lastTouchRectForTest(): Rect? = pillView?.lastTouchRectForTest
    internal var onFrameForTest: ((frameTimeNanos: Long, windowX: Int, sliding: Boolean) -> Unit)?
        get() = pillView?.onFrameForTest
        set(value) { pillView?.onFrameForTest = value }
    internal var onVisualFrameForTest: ((frameTimeNanos: Long, volume: Float, upper: Float, panelAlpha: Float) -> Unit)?
        get() = pillView?.onVisualFrameForTest
        set(value) { pillView?.onVisualFrameForTest = value }

    /** Puts the pill on screen if it is not there yet. */
    fun show() {
        SidePanelAppCache.warmAsync(context)
        if (pillView == null) addPill(VolumeBubblePrefs(context))
    }

    /** Hides the pill when the foreground app is on the owner's excluded list. */
    fun onForegroundPackageChanged(packageName: String?) {
        lastForegroundPkg = packageName
        applyVisibilityAndState()
        if (asksDisplayForBars) watchBars.run()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addPill(prefs: VolumeBubblePrefs) {
        val wm = context.getSystemService(WindowManager::class.java) ?: return
        val density = context.resources.displayMetrics.density
        val size = prefs.pillSize
        val pillW = (size.widthDp * density).roundToInt()
        val pillH = (size.heightDp * density).roundToInt()
        val (winW, winH) = windowSizeFor(size, density)

        val screenW = context.resources.displayMetrics.widthPixels
        val screenH = context.resources.displayMetrics.heightPixels

        // Migrate a stored top-y from the old 48 dp round bubble once, preserving its vertical centre.
        val startPillY = if (prefs.y >= 0 && !prefs.yMigrated) {
            val migrated = BubblePlacement.migrateOldBubbleY(
                storedY = prefs.y,
                oldBubbleHeightPx = (Tokens.SidePill.OLD_BUBBLE_DP * density).roundToInt(),
                newPillHeightPx = pillH,
                screenHeightPx = screenH,
            )
            writePositionAtomically(prefs, prefs.onRight, migrated)
            migrated
        } else {
            val rawY = if (prefs.y >= 0) prefs.y else screenH / 3
            BubblePlacement.clampPillY(rawY, size, density, screenH)
        }

        val restPillX = BubblePlacement.pillRestX(
            onRight = prefs.onRight,
            pillWidthPx = pillW,
            restShownPx = (size.restShownDp * density).roundToInt(),
            screenWidthPx = screenW,
        )
        val lp = WindowManager.LayoutParams(
            winW,
            winH,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            alpha = 1f
            x = restPillX - (winW - pillW) / 2
            y = startPillY - (winH - pillH) / 2
        }

        val view = PillOverlayView(context, density, prefs, onAccessibilityAction = ::perform).apply {
            freesThePageBeside = asksDisplayForBars && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            contentDescription = PILL_DESCRIPTION
        }

        view.setOnApplyWindowInsetsListener { _, insets ->
            if (!asksDisplayForBars) onBarsHidden(!insets.isVisible(WindowInsets.Type.statusBars()))
            insets
        }

        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startWinX = 0
        var startWinY = 0
        var dragging = false
        var wokeFromThinOnThisTouch = false
        var touchedHalf = PillHalf.UPPER

        view.setOnTouchListener { v, event ->
            val curPrefs = VolumeBubblePrefs(context)
            val curSize = curPrefs.pillSize
            val curPillH = (curSize.heightDp * density).roundToInt()
            val curPillW = (curSize.widthDp * density).roundToInt()
            val curWinW = lp.width
            val curWinH = lp.height
            val pillTop = (curWinH - curPillH) / 2f

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (view.isHiddenOrCovered()) return@setOnTouchListener false
                    val sW = context.resources.displayMetrics.widthPixels
                    val (tLeft, tRight) = BubblePlacement.pillTouchRectInWindow(
                        onRight = curPrefs.onRight,
                        size = curSize,
                        density = density,
                        windowLeftPx = lp.x,
                        windowWidthPx = curWinW,
                        windowHeightPx = curWinH,
                        pillTopInWindowPx = pillTop.roundToInt(),
                        screenWidthPx = sW,
                        foldedToLine = view.takesOnlyTheLine(),
                    )
                    val insideX = event.x in tLeft.toFloat()..tRight.toFloat()
                    val insideY = event.y in (pillTop - 4f * density)..(pillTop + curPillH + 4f * density)
                    if (!insideX || !insideY) return@setOnTouchListener false

                    downRawX = event.rawX
                    downRawY = event.rawY
                    startWinX = lp.x
                    startWinY = lp.y
                    dragging = false
                    wokeFromThinOnThisTouch = false
                    fingerDown = true
                    handler.removeCallbacks(tuck)

                    // A touch unfolds the line, and fullScreenWoken holds the pill until tuck fires 2.5 s later.
                    // The same touch already taps or drags. Only over a full-screen app, where a hand on a film
                    // or a game lands there by chance, does the first touch just bring the pill back.
                    if (view.isThinNow()) {
                        fullScreenWoken = true
                        view.setThinTarget(false)
                        if (systemBarsHidden) {
                            wokeFromThinOnThisTouch = true
                            if (curPrefs.vibrateOnTouch) v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            slideTo(out = true)
                            return@setOnTouchListener true
                        }
                    }

                    touchedHalf = BubblePlacement.pillHitHalf(event.y, pillTop, curSize, density)
                    view.setTouchTarget(
                        upper = if (touchedHalf == PillHalf.UPPER) 1f else 0f,
                        lower = if (touchedHalf == PillHalf.LOWER) 1f else 0f,
                    )
                    slideTo(out = true)
                    refreshSoundState()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (wokeFromThinOnThisTouch) return@setOnTouchListener true
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        view.cancelSlide()
                        taps.cancel()
                        handler.removeCallbacks(quiet)
                    }
                    if (dragging) {
                        val sH = context.resources.displayMetrics.heightPixels
                        val targetPillY = BubblePlacement.clampPillY(
                            (startWinY + (curWinH - curPillH) / 2f + dy).roundToInt(),
                            curSize,
                            density,
                            sH,
                        )
                        lp.x = (startWinX + dx).roundToInt()
                        lp.y = targetPillY - (curWinH - curPillH) / 2
                        runCatching { wm.updateViewLayout(v, lp) }
                        view.updateRegions(curSize, curPrefs.onRight, lp.x, context.resources.displayMetrics.widthPixels)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    fingerDown = false
                    view.setTouchTarget(upper = 0f, lower = 0f)
                    if (dragging) {
                        val sW = context.resources.displayMetrics.widthPixels
                        val sH = context.resources.displayMetrics.heightPixels
                        val pillX = lp.x + (curWinW - curPillW) / 2
                        val newOnRight = BubblePlacement.isOnRight(pillX, curPillW, sW)
                        val newPillY = BubblePlacement.clampPillY(
                            lp.y + (curWinH - curPillH) / 2,
                            curSize,
                            density,
                            sH,
                        )
                        writePositionAtomically(curPrefs, newOnRight, newPillY)
                        view.syncPrefs(curPrefs)
                        slideTo(out = true)
                    }
                    handler.removeCallbacks(tuck)
                    handler.postDelayed(tuck, BubblePlacement.TUCK_DELAY_MS)

                    if (!dragging && event.actionMasked == MotionEvent.ACTION_UP && !wokeFromThinOnThisTouch) {
                        handler.removeCallbacks(quiet)
                        val outcome = taps.onTap(touchedHalf)
                        outcome.flushed?.let(::perform)
                        if (outcome.immediate != null) {
                            perform(outcome.immediate)
                        } else {
                            handler.postDelayed(quiet, taps.windowMs)
                        }
                    }
                    wokeFromThinOnThisTouch = false
                    true
                }
                else -> false
            }
        }

        if (runCatching { wm.addView(view, lp) }.isSuccess) {
            pillView = view
            params = lp
            activeWindows.add(this)
            view.setWindowPosition(lp.x, screenW)
            view.updateRegions(size, prefs.onRight, lp.x, screenW)
            listenForChanges()
            refreshSoundState()
            applyVisibilityAndState()
            if (asksDisplayForBars) watchBars.run()
        }
    }

    private fun writePositionAtomically(prefs: VolumeBubblePrefs, onRight: Boolean, y: Int) {
        writingOwnPosition = true
        try {
            prefs.setPosition(onRight = onRight, y = y, yMigrated = true)
        } finally {
            writingOwnPosition = false
        }
    }

    private fun windowSizeFor(size: PillSize, density: Float): Pair<Int, Int> {
        // Untrusted TYPE_APPLICATION_OVERLAY cannot safely hold a glow margin (Android 12+ drops
        // pass-through touches while window alpha is high). Only the accessibility overlay keeps it.
        val trustedOverlay = windowType == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        val includeGlow = trustedOverlay && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        val (baseW, baseH) = BubblePlacement.pillWindowSizePx(size, density, includeGlowMargin = includeGlow)
        if (!includeGlow) return baseW to baseH
        // Ensure at rest the window itself reaches at least 48 dp inward from the screen edge.
        val pillW = (size.widthDp * density).roundToInt()
        val restShown = (size.restShownDp * density).roundToInt()
        val minTouchW = (BubblePlacement.pillTouchWidthDp(size) * density).roundToInt()
        val neededInward = max(0, minTouchW - restShown)
        val glowPad = (Tokens.SidePill.GLOW_PAD_DP * density).roundToInt()
        val extraEachSide = max(glowPad, neededInward)
        return max(baseW, pillW + extraEachSide * 2) to baseH
    }

    private fun slideTo(out: Boolean) {
        val view = pillView ?: return
        val lp = params ?: return
        val wm = context.getSystemService(WindowManager::class.java) ?: return
        val prefs = VolumeBubblePrefs(context)
        val density = context.resources.displayMetrics.density
        val size = prefs.pillSize
        val pillW = (size.widthDp * density).roundToInt()
        val sW = context.resources.displayMetrics.widthPixels
        val targetPillX = if (out) {
            BubblePlacement.pillShownX(
                onRight = prefs.onRight,
                pillWidthPx = pillW,
                marginPx = (Tokens.SidePill.SHOWN_MARGIN_DP * density).roundToInt(),
                screenWidthPx = sW,
            )
        } else {
            BubblePlacement.pillRestX(
                onRight = prefs.onRight,
                pillWidthPx = pillW,
                restShownPx = (size.restShownDp * density).roundToInt(),
                screenWidthPx = sW,
            )
        }
        val targetWinX = targetPillX - (lp.width - pillW) / 2
        val duration = if (out) Tokens.SidePill.SLIDE_OUT_MS else Tokens.SidePill.SLIDE_IN_MS
        view.animateWindowX(lp, targetWinX, duration, wm, sW)
    }

    private fun applyVisibilityAndState() {
        val view = pillView ?: return
        val lp = params ?: return
        val wm = context.getSystemService(WindowManager::class.java)
        val prefs = VolumeBubblePrefs(context)
        val excluded = lastForegroundPkg != null && lastForegroundPkg in prefs.excludedPackages
        val hideForFullScreen = systemBarsHidden && prefs.fullScreenMode == FullScreenMode.HIDE
        val hidden = !prefs.enabled || excluded || hideForFullScreen || suppressedForTool
        val panelCovered = panelOpen()
        if (wasPanelOpen && !panelCovered && fullScreenWoken) {
            handler.removeCallbacks(tuck)
            handler.postDelayed(tuck, BubblePlacement.TUCK_DELAY_MS)
        }
        wasPanelOpen = panelCovered
        val untouchable = hidden || panelCovered

        val flags = if (untouchable) {
            lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        // On Android 12+ an untrusted overlay blocks touches beneath it while LayoutParams.alpha is
        // high even if View.alpha is 0. Drop window alpha to 0 when hidden while keeping it attached.
        val wantedAlpha = if (hidden) 0f else 1f
        if (flags != lp.flags || lp.alpha != wantedAlpha) {
            lp.flags = flags
            lp.alpha = wantedAlpha
            runCatching { wm?.updateViewLayout(view, lp) }
        }

        // Keep the window attached and VISIBLE even when hidden, so WindowInsets still arrive when bars return.
        view.visibility = View.VISIBLE
        view.setHiddenForMode(hidden)
        view.setPanelCovered(panelCovered)
        // Each row of the settings speaks for its own screens; Stay keeps what normal screens have.
        val lineHere = prefs.restsAsLine || (systemBarsHidden && prefs.fullScreenMode == FullScreenMode.THIN_LINE)
        val thin = lineHere && !fullScreenWoken
        view.setThinTarget(thin)
        view.syncPrefs(prefs)
        view.updateRegions(prefs.pillSize, prefs.onRight, lp.x, context.resources.displayMetrics.widthPixels)
        view.syncClock()
    }

    private fun applySizeAndPosition() {
        val view = pillView ?: return
        val lp = params ?: return
        val wm = context.getSystemService(WindowManager::class.java) ?: return
        val prefs = VolumeBubblePrefs(context)
        val density = context.resources.displayMetrics.density
        val size = prefs.pillSize
        val pillW = (size.widthDp * density).roundToInt()
        val pillH = (size.heightDp * density).roundToInt()
        val (winW, winH) = windowSizeFor(size, density)
        val screenW = context.resources.displayMetrics.widthPixels
        val screenH = context.resources.displayMetrics.heightPixels

        val rawY = if (prefs.y >= 0) prefs.y else screenH / 3
        val pillY = BubblePlacement.clampPillY(rawY, size, density, screenH)
        val pillX = BubblePlacement.pillRestX(prefs.onRight, pillW, (size.restShownDp * density).roundToInt(), screenW)
        lp.width = winW
        lp.height = winH
        lp.x = pillX - (winW - pillW) / 2
        lp.y = pillY - (winH - pillH) / 2
        // Sync size/side before updateViewLayout so any synchronous onSizeChanged uses the new PillSize.
        view.setWindowPosition(lp.x, screenW)
        view.syncPrefs(prefs)
        runCatching { wm.updateViewLayout(view, lp) }
        view.updateRegions(size, prefs.onRight, lp.x, screenW)
    }

    private fun refreshSoundState() {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        val view = pillView ?: return
        val maxVol = max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        val vol = audio.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
        val muted = runCatching { audio.isStreamMute(AudioManager.STREAM_MUSIC) || vol == 0 }.getOrDefault(false)
        val ringer = audio.ringerMode
        val ring = bubbleRing(muted, ringer)
        view.updateSound(
            fraction = if (muted) 0f else vol.toFloat() / maxVol.toFloat(),
            muted = muted,
            silent = ringer == AudioManager.RINGER_MODE_SILENT,
            vibrate = ringer == AudioManager.RINGER_MODE_VIBRATE,
        )
        view.contentDescription = PILL_DESCRIPTION + bubbleRingDescription(ring)
    }

    private fun listenForChanges() {
        if (soundReceiver == null) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    handler.removeCallbacks(refresh)
                    handler.postDelayed(refresh, 40)
                }
            }
            val filter = IntentFilter().apply {
                addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
                addAction(VOLUME_CHANGED_ACTION)
                addAction(STREAM_MUTE_CHANGED_ACTION)
            }
            if (runCatching { ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED) }.isSuccess) {
                soundReceiver = receiver
            }
        }
        if (screenReceiver == null) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    when (intent?.action) {
                        Intent.ACTION_SCREEN_OFF -> {
                            handler.removeCallbacks(watchBars)
                            pillView?.setScreenOn(false)
                        }
                        Intent.ACTION_SCREEN_ON -> {
                            pillView?.setScreenOn(true)
                            if (asksDisplayForBars) watchBars.run()
                        }
                        PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> pillView?.refreshPowerSave()
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            if (runCatching { ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED) }.isSuccess) {
                screenReceiver = receiver
            }
        }
        if (prefsListener == null) {
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (writingOwnPosition) return@OnSharedPreferenceChangeListener
                when (key) {
                    VolumeBubblePrefs.KEY_SIZE,
                    VolumeBubblePrefs.KEY_RIGHT,
                    -> applySizeAndPosition()
                    VolumeBubblePrefs.KEY_FULL_SCREEN,
                    VolumeBubblePrefs.KEY_RESTS_AS_LINE,
                    VolumeBubblePrefs.KEY_SEE_THROUGH,
                    VolumeBubblePrefs.KEY_EXCLUDED_PACKAGES,
                    VolumeBubblePrefs.KEY_VIBRATE_ON_TOUCH,
                    -> applyVisibilityAndState()
                }
            }
            context.applicationContext
                .getSharedPreferences(VolumeBubblePrefs.PREFS, Context.MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(listener)
            prefsListener = listener
        }
    }

    /** Screen dimensions changed (rotation): cancel any slide, reset wake, clamp and re-evaluate thin line. */
    fun onConfigurationChanged() {
        handler.removeCallbacks(tuck)
        handler.post {
            pillView?.cancelSlide()
            fullScreenWoken = false
            applySizeAndPosition()
            applyVisibilityAndState()
        }
    }

    /** Removes the pill from the screen and stops all listeners and clocks. */
    fun remove() {
        activeWindows.remove(this)
        handler.removeCallbacksAndMessages(null)
        soundReceiver?.let { runCatching { context.unregisterReceiver(it) } }
        soundReceiver = null
        screenReceiver?.let { runCatching { context.unregisterReceiver(it) } }
        screenReceiver = null
        prefsListener?.let {
            runCatching {
                context.applicationContext
                    .getSharedPreferences(VolumeBubblePrefs.PREFS, Context.MODE_PRIVATE)
                    .unregisterOnSharedPreferenceChangeListener(it)
            }
        }
        prefsListener = null
        fingerDown = false
        val view = pillView ?: return
        view.stop()
        runCatching { context.getSystemService(WindowManager::class.java)?.removeView(view) }
        pillView = null
        params = null
    }

    private fun perform(gesture: BubbleGesture) {
        val prefs = VolumeBubblePrefs(context)
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        handler.postDelayed(refresh, 150)
        if (prefs.vibrateOnTouch) {
            pillView?.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        }
        val start = pillScreenStart(prefs)
        when (gesture) {
            BubbleGesture.OPEN_PANEL -> runCatching {
                val panel = Intent(context, VolumePanelActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                start?.writeTo(panel)
                context.startActivity(panel)
            }
            BubbleGesture.OPEN_SIDE_PANEL -> runCatching {
                val panel = Intent(context, SidePanelActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                start?.writeTo(panel)
                context.startActivity(panel)
            }
            BubbleGesture.TOGGLE_MEDIA_MUTE -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0)
                toast(gestureToast(gesture, audio.isStreamMute(AudioManager.STREAM_MUSIC), audio.ringerMode))
            }
            BubbleGesture.TOGGLE_VIBRATE -> {
                val changed = runCatching { audio.ringerMode = nextRingerMode(audio.ringerMode) }.isSuccess
                if (changed) {
                    if (audio.ringerMode == AudioManager.RINGER_MODE_VIBRATE) {
                        pillView?.triggerVibrateShake()
                    }
                    toast(gestureToast(gesture, audio.isStreamMute(AudioManager.STREAM_MUSIC), audio.ringerMode))
                } else {
                    toast("Android did not let DriveLift change the ringer while Do Not Disturb is on.")
                }
            }
        }
    }

    private fun pillScreenStart(prefs: VolumeBubblePrefs): PanelStart? {
        val view = pillView ?: return null
        val density = context.resources.displayMetrics.density
        val size = prefs.pillSize
        val pillW = size.widthDp * density
        val pillH = size.heightDp * density
        val at = IntArray(2).also(view::getLocationOnScreen)
        val left = at[0] + (view.width - pillW) / 2f
        val top = at[1] + (view.height - pillH) / 2f
        return PanelStart(ComposeRect(left, top, left + pillW, top + pillH), size.rDp * density)
    }

    private fun toast(text: String) {
        if (text.isNotBlank()) Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private val activeWindows = CopyOnWriteArraySet<VolumeBubbleWindow>()

        /** Fades the pill out/in and pauses/resumes its clock when either panel opens or closes. */
        fun notifyPanelChanged() {
            for (window in activeWindows) {
                window.handler.post { window.applyVisibilityAndState() }
            }
        }

        /** Temporarily hides the pill (for example during a Screenshot global action). */
        fun suppressForGlobalAction(durationMs: Long = Tokens.SidePill.TOOL_SUPPRESS_MS) {
            for (window in activeWindows) {
                window.handler.post {
                    window.suppressedForTool = true
                    window.applyVisibilityAndState()
                    window.handler.removeCallbacks(window.clearToolSuppression)
                    window.handler.postDelayed(window.clearToolSuppression, durationMs)
                }
            }
        }

        const val ACTION_OPEN_VOLUME = 1001
        const val ACTION_OPEN_SIDE_PANEL = 1002
        const val ACTION_TOGGLE_MUTE = 1003
        const val ACTION_TOGGLE_VIBRATE = 1004

        private const val PILL_DESCRIPTION =
            "DriveLift pill. Upper half: tap for volume, double tap to mute media, triple tap for vibrate. Lower half: tap for side panel."
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        private const val STREAM_MUTE_CHANGED_ACTION = "android.media.STREAM_MUTE_CHANGED_ACTION"
    }
}

/**
 * Whether the app in front hides the status bar. Android still gives the bar's own size while it is hidden; when
 * there is none at all, nothing is known, and the pill stays a pill.
 */
internal fun statusBarIsHidden(context: Context): Boolean = runCatching {
    val bars = WindowInsets.Type.statusBars()
    val insets = context.getSystemService(WindowManager::class.java).currentWindowMetrics.windowInsets
    !insets.isVisible(bars) && insets.getInsetsIgnoringVisibility(bars).top > 0
}.getOrDefault(false)

/**
 * Custom overlay view owning the single [Choreographer] clock (scheduled at target interval),
 * cached motion state, [LiveShader] instance, TalkBack actions, gesture exclusion, and touchable region.
 */
private class PillOverlayView(
    context: Context,
    private val density: Float,
    prefs: VolumeBubblePrefs,
    private val onAccessibilityAction: (BubbleGesture) -> Unit,
) : View(context), Choreographer.FrameCallback {
    private val choreographer = Choreographer.getInstance()
    private val shader: LiveShader? = createPillShader()
    private val lineShader: LiveShader? = createEdgeLineShader()
    private val power = context.getSystemService(PowerManager::class.java)

    private var running = false
    private var pendingDelayed = false
    private var lastFrameNs = 0L
    internal var lastTouchRectForTest: Rect? = null
        private set
    internal var onFrameForTest: ((frameTimeNanos: Long, windowX: Int, sliding: Boolean) -> Unit)? = null
    internal var onVisualFrameForTest: ((frameTimeNanos: Long, volume: Float, upper: Float, panelAlpha: Float) -> Unit)? = null
    private var timeSec = 0f
    private var sparkPhase = 0f
    private var fastSparkPhase = 0f
    private var screenOn = power?.isInteractive != false
    private var hiddenForMode = false
    private var panelCovered = false

    /** Only the accessibility overlay on Android 14 and later can hand touches inside its window to the page below. */
    var freesThePageBeside = false

    // Cached motion settings updated only by listeners, never polled per frame.
    private var cachedReducedMotion = readReducedMotion()
    private var cachedBatterySaver = power?.isPowerSaveMode == true
    private var cachedThermal = runCatching { power?.currentThermalStatus }.getOrNull() ?: 0
    private val animatorObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            cachedReducedMotion = readReducedMotion()
            syncClock()
        }
    }
    private val thermalListener = PowerManager.OnThermalStatusChangedListener { status ->
        cachedThermal = status
        syncClock()
    }

    private var size: PillSize = prefs.pillSize
    private var onRight: Boolean = prefs.onRight
    private var see: Float = 1f - prefs.seeThroughPercent / 100f
    private var windowLeftPx = 0
    private var screenWidthPx = context.resources.displayMetrics.widthPixels

    private var targetVolume = 0.5f
    private var shownVolume = 0.5f
    private var volAnimFrom = 0.5f
    private var volAnimElapsed = 1f
    private var sloshElapsed = 10f

    private var targetMuted = 0f
    private var shownMuted = 0f
    private var targetSilent = 0f
    private var shownSilent = 0f
    private var vibrate = false
    private var shakeElapsed = 10f

    private var targetUpper = 0f
    private var shownUpper = 0f
    private var targetLower = 0f
    private var shownLower = 0f

    private var targetThin = 0f
    private var shownThin = 0f

    private var targetPanelAlpha = 1f
    private var shownPanelAlpha = 1f

    private var slideFromX = 0
    private var slideToX = 0
    private var slideStartNs = -1L
    private var slideDurationMs = 0L
    private var slideLp: WindowManager.LayoutParams? = null
    private var slideWm: WindowManager? = null
    private var slideScreenW = screenWidthPx

    init {
        runCatching {
            context.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                false,
                animatorObserver,
            )
        }
        runCatching {
            power?.addThermalStatusListener(context.mainExecutor, thermalListener)
        }
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(VolumeBubbleWindow.ACTION_OPEN_VOLUME, "Open volume"))
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(VolumeBubbleWindow.ACTION_OPEN_SIDE_PANEL, "Open side panel"))
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(VolumeBubbleWindow.ACTION_TOGGLE_MUTE, "Mute or unmute media"))
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(VolumeBubbleWindow.ACTION_TOGGLE_VIBRATE, "Vibrate or ring"))
            }

            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                val gesture = when (action) {
                    VolumeBubbleWindow.ACTION_OPEN_VOLUME -> BubbleGesture.OPEN_PANEL
                    VolumeBubbleWindow.ACTION_OPEN_SIDE_PANEL -> BubbleGesture.OPEN_SIDE_PANEL
                    VolumeBubbleWindow.ACTION_TOGGLE_MUTE -> BubbleGesture.TOGGLE_MEDIA_MUTE
                    VolumeBubbleWindow.ACTION_TOGGLE_VIBRATE -> BubbleGesture.TOGGLE_VIBRATE
                    else -> return super.performAccessibilityAction(host, action, args)
                }
                onAccessibilityAction(gesture)
                return true
            }
        }
    }

    private fun readReducedMotion(): Boolean = Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    ) == 0f

    private fun motionLevel(): MotionLevel = motionLevelOf(
        reducedMotion = cachedReducedMotion,
        batterySaver = cachedBatterySaver,
        thermalStatus = cachedThermal,
    )

    private fun animationsOff(): Boolean = motionLevel() == MotionLevel.STILL || !MotionKit.playEntrances

    fun isClockRunning(): Boolean = running
    fun isSlideRunning(): Boolean = slideLp != null
    fun shownMutedForTest(): Float = shownMuted
    fun shownVolumeForTest(): Float = shownVolume
    fun shownUpperForTest(): Float = shownUpper
    fun shownThinForTest(): Float = shownThin
    fun shownPanelAlphaForTest(): Float = shownPanelAlpha

    fun refreshPowerSave() {
        cachedBatterySaver = power?.isPowerSaveMode == true
        syncClock()
    }

    fun isHiddenOrCovered(): Boolean = hiddenForMode || panelCovered

    fun setHiddenForMode(hidden: Boolean) {
        if (hiddenForMode == hidden) return
        hiddenForMode = hidden
        alpha = if (hidden) 0f else 1f
        if (hidden) {
            shownPanelAlpha = 0f
        } else if (animationsOff()) {
            shownPanelAlpha = targetPanelAlpha
        }
        invalidate()
        syncClock()
    }

    fun setPanelCovered(covered: Boolean) {
        if (panelCovered == covered) return
        panelCovered = covered
        targetPanelAlpha = if (covered) 0f else 1f
        if (animationsOff()) {
            shownPanelAlpha = targetPanelAlpha
        }
        invalidate()
        syncClock()
    }

    fun setWindowPosition(leftPx: Int, screenW: Int) {
        windowLeftPx = leftPx
        screenWidthPx = screenW
    }

    fun syncPrefs(prefs: VolumeBubblePrefs) {
        size = prefs.pillSize
        onRight = prefs.onRight
        see = (1f - prefs.seeThroughPercent / 100f).coerceIn(0.4f, 1f)
        invalidate()
    }

    fun setScreenOn(on: Boolean) {
        screenOn = on
        syncClock()
    }

    fun isThinNow(): Boolean = targetThin > 0.5f

    /** Whether touches beside the line are left to the page. Elsewhere they would be lost, so the line keeps the pill's reach. */
    fun takesOnlyTheLine(): Boolean = freesThePageBeside && isThinNow()

    fun setThinTarget(thin: Boolean) {
        targetThin = if (thin) 1f else 0f
        if (animationsOff()) {
            shownThin = targetThin
        }
        invalidate()
        syncClock()
    }

    fun setTouchTarget(upper: Float, lower: Float) {
        targetUpper = upper
        targetLower = lower
        if (animationsOff()) {
            shownUpper = upper
            shownLower = lower
        }
        syncClock()
    }

    fun triggerVibrateShake() {
        shakeElapsed = 0f
        syncClock()
    }

    fun updateSound(fraction: Float, muted: Boolean, silent: Boolean, vibrate: Boolean) {
        val nextVol = fraction.coerceIn(0f, 1f)
        if (abs(nextVol - targetVolume) > 0.005f) {
            volAnimFrom = shownVolume
            volAnimElapsed = 0f
            if (!muted) sloshElapsed = 0f
        }
        targetVolume = nextVol
        targetMuted = if (muted) 1f else 0f
        targetSilent = if (silent) 1f else 0f
        this.vibrate = vibrate
        if (animationsOff()) {
            shownVolume = targetVolume
            shownMuted = targetMuted
            shownSilent = targetSilent
            volAnimElapsed = 1f
        }
        invalidate()
        syncClock()
    }

    fun cancelSlide() {
        slideStartNs = -1L
        slideLp = null
        slideWm = null
    }

    fun animateWindowX(lp: WindowManager.LayoutParams, toX: Int, durationMs: Long, wm: WindowManager, screenW: Int) {
        if (animationsOff() || durationMs <= 0L) {
            lp.x = toX
            setWindowPosition(toX, screenW)
            slideLp = null
            slideWm = null
            runCatching { wm.updateViewLayout(this, lp) }
            updateRegions(size, onRight, toX, screenW)
            return
        }
        slideFromX = lp.x
        slideToX = toX
        slideStartNs = -1L
        slideDurationMs = durationMs
        slideLp = lp
        slideWm = wm
        slideScreenW = screenW
        syncClock()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            updateRegions(size, onRight, windowLeftPx, screenWidthPx)
        }
    }

    fun updateRegions(pillSize: PillSize, onRight: Boolean, windowLeft: Int, screenW: Int) {
        windowLeftPx = windowLeft
        screenWidthPx = screenW
        val w = width
        val h = height
        if (w <= 0 || h <= 0) {
            // Do not post a stale pillSize snapshot; onSizeChanged will call updateRegions with current prefs.
            return
        }
        val maxH = (Tokens.SidePill.MAX_EXCLUSION_DP * density).roundToInt()
        val pillH = min(maxH, (pillSize.heightDp * density).roundToInt())
        val top = ((h - pillH) / 2).coerceAtLeast(0)
        val bottom = (top + pillH).coerceAtMost(h)
        val (tLeft, tRight) = BubblePlacement.pillTouchRectInWindow(
            onRight = onRight,
            size = pillSize,
            density = density,
            windowLeftPx = windowLeft,
            windowWidthPx = w,
            windowHeightPx = h,
            pillTopInWindowPx = top,
            screenWidthPx = screenW,
            foldedToLine = takesOnlyTheLine(),
        )
        val touchRect = Rect(tLeft, top, tRight, bottom)
        lastTouchRectForTest = Rect(touchRect)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            systemGestureExclusionRects = if (hiddenForMode || panelCovered) emptyList() else listOf(touchRect)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val region = if (hiddenForMode || panelCovered) Region() else Region(touchRect)
            runCatching { rootSurfaceControl?.setTouchableRegion(region) }
        }
    }

    private fun hasActiveMotion(): Boolean = slideLp != null ||
        abs(shownUpper - targetUpper) > 0.01f ||
        abs(shownLower - targetLower) > 0.01f ||
        abs(shownVolume - targetVolume) > 0.005f ||
        volAnimElapsed < Tokens.SidePill.VOLUME_STEP_MS / 1000f ||
        abs(shownMuted - targetMuted) > 0.01f ||
        abs(shownSilent - targetSilent) > 0.01f ||
        abs(shownThin - targetThin) > 0.01f ||
        abs(shownPanelAlpha - targetPanelAlpha) > 0.01f ||
        shakeElapsed < Tokens.SidePill.VIBRATE_SHAKE_MS / 1000f

    private fun isLiquidSettling(): Boolean = sloshElapsed < 2.2f

    /** The line keeps its slow light in Battery Saver and on a warm phone; a spark at six pictures a second would jump. */
    private fun lineSpark(): Float =
        if (animationsOff() || motionLevel() == MotionLevel.CALM || cachedBatterySaver) NO_LINE_SPARK else lineSparkAt(sparkPhase)

    private fun isLineSparkRunning(): Boolean = shownThin >= 0.99f && lineSpark() > NO_LINE_SPARK

    private fun isTouchHeld(): Boolean = targetUpper > 0f || targetLower > 0f

    private fun snapAllToTargets() {
        shownVolume = targetVolume
        volAnimFrom = targetVolume
        volAnimElapsed = 1f
        shownMuted = targetMuted
        shownSilent = targetSilent
        shownUpper = targetUpper
        shownLower = targetLower
        shownThin = targetThin
        shownPanelAlpha = if (hiddenForMode) 0f else targetPanelAlpha
        shakeElapsed = 10f
        sloshElapsed = 10f
        slideLp?.let { lp ->
            lp.x = slideToX
            setWindowPosition(slideToX, slideScreenW)
            slideWm?.let { wm -> runCatching { wm.updateViewLayout(this, lp) } }
            updateRegions(size, onRight, slideToX, slideScreenW)
            slideStartNs = -1L
            slideLp = null
            slideWm = null
        }
    }

    private fun shouldClockRun(): Boolean {
        if (!screenOn || animationsOff() || hiddenForMode) return false
        val pending = hasActiveMotion()
        if (panelCovered && !pending) return false
        return true
    }

    private enum class FrameRateTier { HIGH, NORMAL, LOW }

    private fun applyFrameRateHint(tier: FrameRateTier) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            requestedFrameRate = when (tier) {
                FrameRateTier.HIGH -> View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
                FrameRateTier.NORMAL -> View.REQUESTED_FRAME_RATE_CATEGORY_NORMAL
                FrameRateTier.LOW -> View.REQUESTED_FRAME_RATE_CATEGORY_LOW
            }
        }
    }

    fun syncClock() {
        if (animationsOff()) {
            snapAllToTargets()
            if (running) {
                running = false
                pendingDelayed = false
                choreographer.removeFrameCallback(this)
                applyFrameRateHint(FrameRateTier.LOW)
            }
            invalidate()
            return
        }
        val want = shouldClockRun()
        if (want && !running) {
            running = true
            pendingDelayed = false
            lastFrameNs = 0L
            choreographer.postFrameCallback(this)
        } else if (want && running && pendingDelayed && hasActiveMotion()) {
            // Promote immediately from a delayed rest callback to the very next display frame.
            // Reset lastFrameNs so the first moving frame uses one 16 ms step instead of a rest gap.
            pendingDelayed = false
            lastFrameNs = 0L
            choreographer.removeFrameCallback(this)
            choreographer.postFrameCallback(this)
        } else if (!want && running) {
            running = false
            pendingDelayed = false
            choreographer.removeFrameCallback(this)
            applyFrameRateHint(FrameRateTier.LOW)
        }
    }

    fun stop() {
        running = false
        pendingDelayed = false
        choreographer.removeFrameCallback(this)
        runCatching { context.contentResolver.unregisterContentObserver(animatorObserver) }
        runCatching { power?.removeThermalStatusListener(thermalListener) }
    }

    override fun doFrame(frameTimeNanos: Long) {
        val workStartNs = System.nanoTime()
        if (!running) return
        pendingDelayed = false
        val dt = if (lastFrameNs == 0L) 0.016f else ((frameTimeNanos - lastFrameNs) / 1e9f).coerceIn(0f, 0.25f)
        lastFrameNs = frameTimeNanos

        // Advance shader time and independent spark phases (no jump when shader time wraps).
        timeSec = wrapPillTime(timeSec + dt)
        sparkPhase = (sparkPhase + dt / 4.5f) % 1f
        fastSparkPhase = (fastSparkPhase + dt / 1.6f) % 1f
        sloshElapsed += dt
        shakeElapsed += dt

        // Ease each volume step over the full 90 ms regardless of step size.
        val stepDurS = Tokens.SidePill.VOLUME_STEP_MS / 1000f
        if (volAnimElapsed < stepDurS) {
            volAnimElapsed = min(stepDurS, volAnimElapsed + dt)
            val u = (volAnimElapsed / stepDurS).coerceIn(0f, 1f)
            val smooth = u * u * (3f - 2f * u)
            shownVolume = volAnimFrom + (targetVolume - volAnimFrom) * smooth
        } else {
            shownVolume = targetVolume
        }

        val muteStep = dt / ((if (targetMuted > shownMuted) Tokens.SidePill.MUTE_IN_MS else Tokens.SidePill.MUTE_OUT_MS) / 1000f)
        shownMuted = approach(shownMuted, targetMuted, muteStep)
        val silentStep = dt / ((if (targetSilent > shownSilent) Tokens.SidePill.MUTE_IN_MS else Tokens.SidePill.MUTE_OUT_MS) / 1000f)
        shownSilent = approach(shownSilent, targetSilent, silentStep)
        shownUpper = approach(
            shownUpper,
            targetUpper,
            dt / ((if (targetUpper > shownUpper) Tokens.SidePill.TOUCH_IN_MS else Tokens.SidePill.TOUCH_OUT_MS) / 1000f),
        )
        shownLower = approach(
            shownLower,
            targetLower,
            dt / ((if (targetLower > shownLower) Tokens.SidePill.TOUCH_IN_MS else Tokens.SidePill.TOUCH_OUT_MS) / 1000f),
        )
        val thinMs = if (targetThin > shownThin) Tokens.SidePill.THIN_MS else Tokens.SidePill.THIN_OPEN_MS
        shownThin = approach(shownThin, targetThin, dt / (thinMs / 1000f))
        val panelFadeDur = if (targetPanelAlpha < shownPanelAlpha) 0.13f else 0.12f
        shownPanelAlpha = approach(shownPanelAlpha, targetPanelAlpha, dt / panelFadeDur)

        var currentX = windowLeftPx
        slideLp?.let { lp ->
            if (slideStartNs < 0L) slideStartNs = frameTimeNanos
            val elapsedMs = ((frameTimeNanos - slideStartNs) / 1_000_000f).coerceAtLeast(0f)
            val u = (elapsedMs / slideDurationMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
            val eased = u * u * (3f - 2f * u)
            lp.x = if (u >= 1f) slideToX else (slideFromX + (slideToX - slideFromX) * eased).roundToInt()
            currentX = lp.x
            setWindowPosition(lp.x, slideScreenW)
            slideWm?.let { wm -> runCatching { wm.updateViewLayout(this, lp) } }
            updateRegions(size, onRight, lp.x, slideScreenW)
            if (u >= 1f) {
                slideStartNs = -1L
                slideLp = null
                slideWm = null
            }
        }

        invalidate()
        onFrameForTest?.invoke(frameTimeNanos, currentX, slideLp != null)
        onVisualFrameForTest?.invoke(frameTimeNanos, shownVolume, shownUpper, shownPanelAlpha)

        // Decide in ONE place whether the clock keeps running, then schedule only if still running.
        syncClock()
        if (!running) return

        val moving = hasActiveMotion()
        val settling = isLiquidSettling()
        val held = isTouchHeld() || isLineSparkRunning()
        val tier = when {
            moving -> FrameRateTier.HIGH
            held || settling -> FrameRateTier.NORMAL
            else -> FrameRateTier.LOW
        }
        applyFrameRateHint(tier)

        if (moving) {
            // Every display frame while moving or fading, even in battery saver or on a warm phone.
            pendingDelayed = false
            choreographer.postFrameCallback(this)
        } else {
            val level = motionLevel()
            val fps = when {
                level == MotionLevel.CALM || cachedBatterySaver -> Tokens.SidePill.SAVER_FPS
                held || settling -> Tokens.SidePill.ACTIVE_FPS
                else -> Tokens.SidePill.REST_FPS
            }
            val realNowNs = System.nanoTime()
            val nowNs = if (abs(realNowNs - frameTimeNanos) < 2_000_000_000L) {
                realNowNs
            } else {
                frameTimeNanos + (realNowNs - workStartNs).coerceAtLeast(0L)
            }
            val refreshHz = (display?.refreshRate ?: 60f).coerceIn(30f, 240f)
            val delayMs = nextFrameDelayMs(frameTimeNanos, nowNs, fps, refreshHz)
            if (delayMs <= 0L) {
                pendingDelayed = false
                choreographer.postFrameCallback(this)
            } else {
                pendingDelayed = true
                choreographer.postFrameCallbackDelayed(this, delayMs)
            }
        }
    }

    private fun approach(current: Float, target: Float, step: Float): Float {
        if (current < target) return min(target, current + step)
        if (current > target) return max(target, current - step)
        return current
    }

    override fun onDraw(canvas: Canvas) {
        if (hiddenForMode || shownPanelAlpha <= 0.005f) return
        val shakeDp = if (shakeElapsed < Tokens.SidePill.VIBRATE_SHAKE_MS / 1000f) {
            sin(shakeElapsed * 2f * Math.PI.toFloat() * 14f) * (1f - shakeElapsed / (Tokens.SidePill.VIBRATE_SHAKE_MS / 1000f))
        } else {
            0f
        }
        val edgeX = BubblePlacement.thinLineLeftPx(
            onRight = onRight,
            windowLeftPx = windowLeftPx,
            windowWidthPx = width,
            screenWidthPx = screenWidthPx,
            lineWidthPx = 0f,
        )
        val state = PillVisualState(
            size = size,
            onRight = onRight,
            volumeFraction = shownVolume,
            muted = shownMuted,
            silent = shownSilent,
            vibrate = vibrate,
            vibrateShakeDp = shakeDp,
            upperTouched = shownUpper,
            lowerTouched = shownLower,
            slosh = pillSlosh(sloshElapsed),
            see = see,
            thin = shownThin,
            timeSec = timeSec,
            screenEdgeLocalX = edgeX,
            sparkPhase = sparkPhase,
            fastSparkPhase = fastSparkPhase,
            panelAlpha = shownPanelAlpha,
            lineSpark = lineSpark(),
        )
        drawPill(canvas, width.toFloat(), height.toFloat(), density, state, shader, lineShader = lineShader)
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }
}

/**
 * Computes the postFrameCallbackDelayed wait so the next frame lands on the display vsync where
 * the picture is due: count from [frameTimeNanos] and subtract half a display frame.
 */
internal fun nextFrameDelayMs(
    frameTimeNanos: Long,
    nowNanos: Long,
    fps: Int,
    refreshHz: Float,
): Long {
    val safeHz = refreshHz.coerceIn(30f, 240f)
    val displayFrameNs = (1_000_000_000.0 / safeHz).toLong()
    val targetIntervalNs = 1_000_000_000L / fps.coerceAtLeast(1)
    val dueAtNs = frameTimeNanos + targetIntervalNs - displayFrameNs / 2L
    return ((dueAtNs - nowNanos) / 1_000_000L).coerceAtLeast(0L)
}
