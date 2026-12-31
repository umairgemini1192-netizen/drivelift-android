package com.drivelift.app.feature.volumebubble

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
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
import android.widget.Toast
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.core.content.ContextCompat
import com.drivelift.app.feature.sidepanel.SidePanelActivity
import com.drivelift.app.ui.LiveShader
import com.drivelift.app.ui.MotionKit
import com.drivelift.app.ui.MotionLevel
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.motionLevelOf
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
class VolumeBubbleWindow(private val context: Context, private val windowType: Int) {
    private val handler = Handler(Looper.getMainLooper())
    private var pillView: PillOverlayView? = null
    private var params: WindowManager.LayoutParams? = null
    private val taps = BubbleTaps()
    private val quiet = Runnable { taps.onQuiet()?.let(::perform) }
    private val tuck = Runnable {
        if (fullScreenWoken) {
            fullScreenWoken = false
            applyVisibilityAndState()
        }
        slideTo(out = false)
    }
    private val refresh = Runnable { refreshSoundState() }
    private var soundReceiver: BroadcastReceiver? = null
    private var screenReceiver: BroadcastReceiver? = null
    private var prefsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var lastForegroundPkg: String? = null
    private var systemBarsHidden = false
    private var fullScreenWoken = false

    val isShown: Boolean get() = pillView != null

    /** Puts the pill on screen if it is not there yet. */
    fun show() {
        if (pillView == null) addPill(VolumeBubblePrefs(context))
    }

    /** Hides the pill when the foreground app is on the owner's excluded list. */
    fun onForegroundPackageChanged(packageName: String?) {
        lastForegroundPkg = packageName
        applyVisibilityAndState()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addPill(prefs: VolumeBubblePrefs) {
        val wm = context.getSystemService(WindowManager::class.java) ?: return
        val density = context.resources.displayMetrics.density
        val size = prefs.pillSize
        val pillW = (size.widthDp * density).roundToInt()
        val pillH = (size.heightDp * density).roundToInt()
        val glowPad = (Tokens.SidePill.GLOW_PAD_DP * density).roundToInt()
        val minTouchW = (BubblePlacement.pillTouchWidthDp(size) * density).roundToInt()
        val winW = max(minTouchW, pillW + glowPad * 2)
        val winH = min((Tokens.SidePill.MAX_EXCLUSION_DP * density).roundToInt(), pillH + glowPad * 2)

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
            prefs.y = migrated
            prefs.yMigrated = true
            migrated
        } else {
            val rawY = if (prefs.y >= 0) prefs.y else screenH / 3
            BubblePlacement.clampY(rawY, pillH, screenH)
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
            x = restPillX - (winW - pillW) / 2
            y = startPillY - (winH - pillH) / 2
            preferredRefreshRate = lowestRefreshRateAtLeast(wm, Tokens.SidePill.REST_FPS.toFloat())
        }

        val view = PillOverlayView(context, density, prefs).apply {
            contentDescription = PILL_DESCRIPTION
        }

        view.setOnApplyWindowInsetsListener { _, insets ->
            val hidden = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                !insets.isVisible(WindowInsets.Type.statusBars())
            } else {
                false
            }
            if (hidden != systemBarsHidden) {
                systemBarsHidden = hidden
                if (!hidden) fullScreenWoken = false
                applyVisibilityAndState()
            }
            insets
        }

        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startWinX = 0
        var startWinY = 0
        var dragging = false
        var touchedHalf = PillHalf.UPPER

        view.setOnTouchListener { v, event ->
            val curPrefs = VolumeBubblePrefs(context)
            val curSize = curPrefs.pillSize
            val curPillH = (curSize.heightDp * density).roundToInt()
            val curPillW = (curSize.widthDp * density).roundToInt()
            val curWinW = lp.width
            val curWinH = lp.height
            val pillLeft = (curWinW - curPillW) / 2f
            val pillTop = (curWinH - curPillH) / 2f

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Reject touches in the extra glow/shadow margin so they reach the app below.
                    val touchHalfW = max(curPillW.toFloat(), BubblePlacement.pillTouchWidthDp(curSize) * density) / 2f
                    val centerX = curWinW / 2f
                    val insideX = event.x in (centerX - touchHalfW)..(centerX + touchHalfW)
                    val insideY = event.y in (pillTop - 4f * density)..(pillTop + curPillH + 4f * density)
                    if (!insideX || !insideY) return@setOnTouchListener false

                    downRawX = event.rawX
                    downRawY = event.rawY
                    startWinX = lp.x
                    startWinY = lp.y
                    dragging = false
                    handler.removeCallbacks(tuck)

                    // First touch on the full-screen thin line only brings the pill back.
                    if (view.isThinNow()) {
                        fullScreenWoken = true
                        view.setThinTarget(false)
                        slideTo(out = true)
                        handler.postDelayed(tuck, BubblePlacement.TUCK_DELAY_MS)
                        return@setOnTouchListener true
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
                    if (fullScreenWoken) return@setOnTouchListener true
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        taps.cancel()
                        handler.removeCallbacks(quiet)
                    }
                    if (dragging) {
                        val sH = context.resources.displayMetrics.heightPixels
                        val targetPillY = BubblePlacement.clampY(
                            (startWinY + (curWinH - curPillH) / 2f + dy).roundToInt(),
                            curPillH,
                            sH,
                        )
                        lp.x = (startWinX + dx).roundToInt()
                        lp.y = targetPillY - (curWinH - curPillH) / 2
                        runCatching { wm.updateViewLayout(v, lp) }
                        view.updateExclusion(curSize, curPrefs.onRight)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.setTouchTarget(upper = 0f, lower = 0f)
                    if (dragging) {
                        val sW = context.resources.displayMetrics.widthPixels
                        val pillX = lp.x + (curWinW - curPillW) / 2
                        val onRight = BubblePlacement.isOnRight(pillX, curPillW, sW)
                        curPrefs.onRight = onRight
                        curPrefs.y = lp.y + (curWinH - curPillH) / 2
                        curPrefs.yMigrated = true
                        slideTo(out = true)
                    }
                    handler.removeCallbacks(tuck)
                    handler.postDelayed(tuck, BubblePlacement.TUCK_DELAY_MS)

                    if (!dragging && event.actionMasked == MotionEvent.ACTION_UP && !fullScreenWoken) {
                        handler.removeCallbacks(quiet)
                        val outcome = taps.onTap(touchedHalf)
                        outcome.flushed?.let(::perform)
                        if (outcome.immediate != null) {
                            perform(outcome.immediate)
                        } else {
                            handler.postDelayed(quiet, taps.windowMs)
                        }
                    }
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        fullScreenWoken = false
                    }
                    true
                }
                else -> false
            }
        }

        if (runCatching { wm.addView(view, lp) }.isSuccess) {
            pillView = view
            params = lp
            activeViews.add(view)
            view.updateExclusion(size, prefs.onRight)
            listenForChanges()
            refreshSoundState()
            applyVisibilityAndState()
        }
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
        view.animateWindowX(lp, targetWinX, duration, wm)
        view.updateExclusion(size, prefs.onRight)
    }

    private fun applyVisibilityAndState() {
        val view = pillView ?: return
        val prefs = VolumeBubblePrefs(context)
        val excluded = lastForegroundPkg != null && lastForegroundPkg in prefs.excludedPackages
        val hideForFullScreen = systemBarsHidden && prefs.fullScreenMode == FullScreenMode.HIDE && !fullScreenWoken
        val visible = prefs.enabled && !excluded && !hideForFullScreen
        view.visibility = if (visible) View.VISIBLE else View.GONE
        val thin = systemBarsHidden && prefs.fullScreenMode == FullScreenMode.THIN_LINE && !fullScreenWoken
        view.setThinTarget(thin)
        view.syncPrefs(prefs)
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
        val glowPad = (Tokens.SidePill.GLOW_PAD_DP * density).roundToInt()
        val minTouchW = (BubblePlacement.pillTouchWidthDp(size) * density).roundToInt()
        val winW = max(minTouchW, pillW + glowPad * 2)
        val winH = min((Tokens.SidePill.MAX_EXCLUSION_DP * density).roundToInt(), pillH + glowPad * 2)
        val screenW = context.resources.displayMetrics.widthPixels
        val screenH = context.resources.displayMetrics.heightPixels

        val pillY = BubblePlacement.clampY(if (prefs.y >= 0) prefs.y else screenH / 3, pillH, screenH)
        val pillX = BubblePlacement.pillRestX(prefs.onRight, pillW, (size.restShownDp * density).roundToInt(), screenW)
        lp.width = winW
        lp.height = winH
        lp.x = pillX - (winW - pillW) / 2
        lp.y = pillY - (winH - pillH) / 2
        runCatching { wm.updateViewLayout(view, lp) }
        view.syncPrefs(prefs)
        view.updateExclusion(size, prefs.onRight)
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
                    pillView?.setScreenOn(intent?.action != Intent.ACTION_SCREEN_OFF)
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
                when (key) {
                    VolumeBubblePrefs.KEY_SIZE,
                    VolumeBubblePrefs.KEY_RIGHT,
                    -> applySizeAndPosition()
                    VolumeBubblePrefs.KEY_FULL_SCREEN,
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

    /** Screen dimensions changed (rotation): keep the pill clamped and tucked at its edge. */
    fun onConfigurationChanged() {
        handler.removeCallbacks(tuck)
        handler.post { applySizeAndPosition() }
    }

    /** Removes the pill from the screen and stops all listeners and clocks. */
    fun remove() {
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
        val view = pillView ?: return
        activeViews.remove(view)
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

    private fun lowestRefreshRateAtLeast(wm: WindowManager, minHz: Float): Float {
        val display = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) wm.currentWindowMetrics else null
        }.getOrNull()
        @Suppress("DEPRECATION")
        val modes = runCatching { wm.defaultDisplay?.supportedModes }.getOrNull().orEmpty()
        val chosen = modes.map { it.refreshRate }.filter { it >= minHz }.minOrNull()
        return if (display != null && chosen != null) min(chosen, 60f) else 60f
    }

    companion object {
        private val activeViews = java.util.concurrent.CopyOnWriteArraySet<PillOverlayView>()

        /** Resumes or pauses the pill clock when the side panel opens or closes. */
        fun notifyPanelChanged() {
            for (v in activeViews) v.post { v.syncClock() }
        }

        private const val PILL_DESCRIPTION =
            "DriveLift pill. Upper half: tap for volume, double tap to mute media, triple tap for vibrate. Lower half: tap for side panel."
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        private const val STREAM_MUTE_CHANGED_ACTION = "android.media.STREAM_MUTE_CHANGED_ACTION"
    }
}

/**
 * Custom overlay view owning the single [Choreographer] clock, animated pill properties,
 * [LiveShader] instance, and system gesture exclusion rect.
 */
private class PillOverlayView(
    context: Context,
    private val density: Float,
    prefs: VolumeBubblePrefs,
) : View(context), Choreographer.FrameCallback {
    private val choreographer = Choreographer.getInstance()
    private val shader: LiveShader? = createPillShader()
    private val power = context.getSystemService(PowerManager::class.java)

    private var running = false
    private var lastFrameNs = 0L
    private var lastDrawNs = 0L
    private var timeSec = 0f
    private var screenOn = power?.isInteractive != false

    private var size: PillSize = prefs.pillSize
    private var onRight: Boolean = prefs.onRight
    private var see: Float = 1f - prefs.seeThroughPercent / 100f

    private var targetVolume = 0.5f
    private var shownVolume = 0.5f
    private var sloshElapsed = 10f

    private var targetMuted = 0f
    private var shownMuted = 0f
    private var silent = 0f
    private var vibrate = false
    private var shakeElapsed = 10f

    private var targetUpper = 0f
    private var shownUpper = 0f
    private var targetLower = 0f
    private var shownLower = 0f

    private var targetThin = 0f
    private var shownThin = 0f

    private var slideFromX = 0
    private var slideToX = 0
    private var slideStartMs = 0L
    private var slideDurationMs = 0L
    private var slideLp: WindowManager.LayoutParams? = null
    private var slideWm: WindowManager? = null

    private fun motionLevel(): MotionLevel {
        val reduced = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
        val saver = power?.isPowerSaveMode == true
        val thermal = runCatching { power?.currentThermalStatus }.getOrNull() ?: 0
        return motionLevelOf(reduced, saver, thermal)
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

    fun isThinNow(): Boolean = targetThin > 0.5f || shownThin > 0.5f

    fun setThinTarget(thin: Boolean) {
        targetThin = if (thin) 1f else 0f
        if (motionLevel() == MotionLevel.STILL || !MotionKit.playEntrances) {
            shownThin = targetThin
        }
        invalidate()
        syncClock()
    }

    fun setTouchTarget(upper: Float, lower: Float) {
        targetUpper = upper
        targetLower = lower
        if (motionLevel() == MotionLevel.STILL || !MotionKit.playEntrances) {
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
        if (abs(nextVol - targetVolume) > 0.01f && !muted) {
            sloshElapsed = 0f
        }
        targetVolume = nextVol
        targetMuted = if (muted) 1f else 0f
        this.silent = if (silent) 1f else 0f
        this.vibrate = vibrate
        if (motionLevel() == MotionLevel.STILL || !MotionKit.playEntrances) {
            shownVolume = targetVolume
            shownMuted = targetMuted
        }
        invalidate()
        syncClock()
    }

    fun animateWindowX(lp: WindowManager.LayoutParams, toX: Int, durationMs: Long, wm: WindowManager) {
        if (motionLevel() == MotionLevel.STILL || !MotionKit.playEntrances || durationMs <= 0L) {
            lp.x = toX
            slideLp = null
            runCatching { wm.updateViewLayout(this, lp) }
            return
        }
        slideFromX = lp.x
        slideToX = toX
        slideStartMs = SystemClock.uptimeMillis()
        slideDurationMs = durationMs
        slideLp = lp
        slideWm = wm
        syncClock()
    }

    fun updateExclusion(pillSize: PillSize, onRight: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val w = width
        val h = height
        if (w <= 0 || h <= 0) {
            post { updateExclusion(pillSize, onRight) }
            return
        }
        val maxH = (Tokens.SidePill.MAX_EXCLUSION_DP * density).roundToInt()
        val pillH = min(maxH, (pillSize.heightDp * density).roundToInt())
        val top = ((h - pillH) / 2).coerceAtLeast(0)
        val bottom = (top + pillH).coerceAtMost(h)
        systemGestureExclusionRects = listOf(Rect(0, top, w, bottom))
    }

    fun syncClock() {
        val level = motionLevel()
        val covered = VolumePanelActivity.isOpen || SidePanelActivity.isOpen
        val settledThin = targetThin >= 0.99f && shownThin >= 0.99f
        val shouldRun = screenOn && visibility == VISIBLE && !covered && !settledThin &&
            level != MotionLevel.STILL && MotionKit.playEntrances
        if (shouldRun && !running) {
            running = true
            lastFrameNs = 0L
            lastDrawNs = 0L
            choreographer.postFrameCallback(this)
        } else if (!shouldRun && running) {
            running = false
            choreographer.removeFrameCallback(this)
        }
    }

    fun stop() {
        running = false
        choreographer.removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        val dt = if (lastFrameNs == 0L) 0.016f else ((frameTimeNanos - lastFrameNs) / 1e9f).coerceIn(0f, 0.1f)
        lastFrameNs = frameTimeNanos

        val active = slideLp != null ||
            targetUpper > 0f || targetLower > 0f ||
            abs(shownUpper - targetUpper) > 0.01f ||
            abs(shownLower - targetLower) > 0.01f ||
            abs(shownVolume - targetVolume) > 0.005f ||
            abs(shownMuted - targetMuted) > 0.01f ||
            abs(shownThin - targetThin) > 0.01f ||
            sloshElapsed < 2.2f || shakeElapsed < Tokens.SidePill.VIBRATE_SHAKE_MS / 1000f

        val level = motionLevel()
        val fps = when {
            level == MotionLevel.CALM || power?.isPowerSaveMode == true -> Tokens.SidePill.SAVER_FPS
            active -> Tokens.SidePill.ACTIVE_FPS
            else -> Tokens.SidePill.REST_FPS
        }

        // Advance continuous time & damped animations smoothly.
        timeSec = wrapPillTime(timeSec + dt)
        sloshElapsed += dt
        shakeElapsed += dt
        shownVolume = approach(shownVolume, targetVolume, dt / (Tokens.SidePill.VOLUME_STEP_MS / 1000f))
        shownMuted = approach(
            shownMuted,
            targetMuted,
            dt / ((if (targetMuted > shownMuted) Tokens.SidePill.MUTE_IN_MS else Tokens.SidePill.MUTE_OUT_MS) / 1000f),
        )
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
        shownThin = approach(shownThin, targetThin, dt / (Tokens.SidePill.THIN_MS / 1000f))

        slideLp?.let { lp ->
            val u = ((SystemClock.uptimeMillis() - slideStartMs).toFloat() / slideDurationMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
            val eased = u * u * (3f - 2f * u)
            lp.x = (slideFromX + (slideToX - slideFromX) * eased).roundToInt()
            slideWm?.let { wm -> runCatching { wm.updateViewLayout(this, lp) } }
            if (u >= 1f) {
                slideLp = null
                slideWm = null
            }
        }

        val minIntervalNs = (1_000_000_000L / fps.coerceAtLeast(1))
        if (lastDrawNs == 0L || frameTimeNanos - lastDrawNs >= minIntervalNs) {
            lastDrawNs = frameTimeNanos
            invalidate()
        }

        if (targetThin >= 0.99f && shownThin >= 0.99f) {
            syncClock()
        } else {
            choreographer.postFrameCallback(this)
        }
    }

    private fun approach(current: Float, target: Float, step: Float): Float {
        if (current < target) return min(target, current + step)
        if (current > target) return max(target, current - step)
        return current
    }

    override fun onDraw(canvas: Canvas) {
        val shakeDp = if (shakeElapsed < Tokens.SidePill.VIBRATE_SHAKE_MS / 1000f) {
            sin(shakeElapsed * 2f * Math.PI.toFloat() * 14f) * (1f - shakeElapsed / (Tokens.SidePill.VIBRATE_SHAKE_MS / 1000f))
        } else {
            0f
        }
        val state = PillVisualState(
            size = size,
            onRight = onRight,
            volumeFraction = shownVolume,
            muted = shownMuted,
            silent = silent,
            vibrate = vibrate,
            vibrateShakeDp = shakeDp,
            upperTouched = shownUpper,
            lowerTouched = shownLower,
            slosh = pillSlosh(sloshElapsed),
            see = see,
            thin = shownThin,
            timeSec = timeSec,
        )
        drawPill(canvas, width.toFloat(), height.toFloat(), density, state, shader)
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }
}
