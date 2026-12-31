package com.drivelift.app.feature.volumebubble

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.drivelift.app.R
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The floating volume bubble's window: a small speaker circle that drags anywhere, snaps to the
 * nearest edge and tucks half behind it. One tap opens the volume panel, two taps mute or unmute
 * media, three switch the ringer between vibrate and ring.
 *
 * Owner request, 19 December 2026: one DriveLift notification instead of two. The window is hosted
 * by whichever DriveLift service already runs: Cockpit's accessibility service first, as an
 * accessibility overlay that needs no notification of its own and no "displaying over other apps"
 * notice; the island's overlay service next, inside its notification; and [VolumeBubbleService]
 * only when neither runs.
 */
class VolumeBubbleWindow(private val context: Context, private val windowType: Int) {
    private val handler = Handler(Looper.getMainLooper())
    private var bubble: View? = null
    private var params: WindowManager.LayoutParams? = null
    private val taps = BubbleTaps()
    private val quiet = Runnable { taps.onQuiet()?.let(::perform) }
    private var ringDrawable: BubbleRingDrawable? = null
    private var bubbleSize = 0
    private val tuck = Runnable { tuckIn() }
    private val refresh = Runnable { refreshRing() }
    private var soundReceiver: BroadcastReceiver? = null

    val isShown: Boolean get() = bubble != null

    /** Puts the bubble on screen if it is not there yet. */
    fun show() {
        if (bubble == null) addBubble(VolumeBubblePrefs(context))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addBubble(prefs: VolumeBubblePrefs) {
        val wm = context.getSystemService(WindowManager::class.java) ?: return
        val density = context.resources.displayMetrics.density
        val size = (BUBBLE_DP * density).roundToInt()
        bubbleSize = size
        val screenW = context.resources.displayMetrics.widthPixels
        val screenH = context.resources.displayMetrics.heightPixels
        val lp = WindowManager.LayoutParams(
            size, size,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = BubblePlacement.dockedX(prefs.onRight, size, screenW)
            y = BubblePlacement.clampY(if (prefs.y >= 0) prefs.y else screenH / 3, size, screenH)
        }
        val icon = ImageView(context).apply {
            setImageResource(R.drawable.ic_volume_bubble)
            val pad = (size * 0.26f).roundToInt()
            setPadding(pad, pad, pad, pad)
        }
        val ringBackground = BubbleRingDrawable(
            fill = ContextCompat.getColor(context, R.color.volume_bubble_fill),
            edge = ContextCompat.getColor(context, R.color.volume_bubble_edge),
            cyan = ContextCompat.getColor(context, R.color.volume_bubble_silent),
            red = ContextCompat.getColor(context, R.color.volume_bubble_muted),
            thinPx = 1f * density,
            ringPx = RING_DP * density,
        )
        ringDrawable = ringBackground
        val view = FrameLayout(context).apply {
            background = ringBackground
            addView(icon, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            contentDescription = BUBBLE_DESCRIPTION
            alpha = IDLE_ALPHA
        }
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    handler.removeCallbacks(tuck)
                    // Slide fully out from behind the edge while touched.
                    lp.x = BubblePlacement.shownX(prefs.onRight, size, context.resources.displayMetrics.widthPixels)
                    runCatching { wm.updateViewLayout(v, lp) }
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    v.alpha = 1f
                    refreshRing()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        taps.cancel()
                        handler.removeCallbacks(quiet)
                    }
                    if (dragging) {
                        lp.x = (startX + dx).roundToInt()
                        lp.y = BubblePlacement.clampY((startY + dy).roundToInt(), size, context.resources.displayMetrics.heightPixels)
                        runCatching { wm.updateViewLayout(v, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.alpha = IDLE_ALPHA
                    if (dragging) {
                        val width = context.resources.displayMetrics.widthPixels
                        val onRight = BubblePlacement.isOnRight(lp.x, size, width)
                        lp.x = BubblePlacement.shownX(onRight, size, width)
                        runCatching { wm.updateViewLayout(v, lp) }
                        prefs.onRight = onRight
                        prefs.y = lp.y
                    }
                    handler.removeCallbacks(tuck)
                    handler.postDelayed(tuck, BubblePlacement.TUCK_DELAY_MS)
                    // A drag already cancelled the taps before it; only a plain touch counts as a tap.
                    if (!dragging && event.actionMasked == MotionEvent.ACTION_UP) {
                        handler.removeCallbacks(quiet)
                        val now = taps.onTap()
                        if (now != null) perform(now) else handler.postDelayed(quiet, taps.windowMs)
                    }
                    true
                }
                else -> false
            }
        }
        if (runCatching { wm.addView(view, lp) }.isSuccess) {
            bubble = view
            params = lp
            listenForSoundChanges()
            refreshRing()
        }
    }

    /** Puts the bubble back half behind its edge. */
    private fun tuckIn() {
        val view = bubble ?: return
        val lp = params ?: return
        val prefs = VolumeBubblePrefs(context)
        lp.x = BubblePlacement.dockedX(prefs.onRight, bubbleSize, context.resources.displayMetrics.widthPixels)
        runCatching { context.getSystemService(WindowManager::class.java)?.updateViewLayout(view, lp) }
    }

    /** Reads media mute and the ringer, and colours the ring to match. */
    private fun refreshRing() {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        val view = bubble ?: return
        val muted = runCatching {
            audio.isStreamMute(AudioManager.STREAM_MUSIC) || audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
        }.getOrDefault(false)
        val ring = bubbleRing(muted, audio.ringerMode)
        ringDrawable?.ring = ring
        view.contentDescription = BUBBLE_DESCRIPTION + bubbleRingDescription(ring)
    }

    /** Recolours the ring whenever volume, mute or the ringer changes, from the bubble or anywhere else. */
    private fun listenForSoundChanges() {
        if (soundReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                handler.removeCallbacks(refresh)
                handler.postDelayed(refresh, 50)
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

    /** The screen width changed (rotation): keep the bubble tucked at its edge. */
    fun onConfigurationChanged() {
        handler.removeCallbacks(tuck)
        handler.post(tuck)
    }

    /** Takes the bubble off the screen and stops listening for sound changes. */
    fun remove() {
        handler.removeCallbacksAndMessages(null)
        soundReceiver?.let { runCatching { context.unregisterReceiver(it) } }
        soundReceiver = null
        val view = bubble ?: return
        runCatching { context.getSystemService(WindowManager::class.java)?.removeView(view) }
        bubble = null
        params = null
    }

    private fun perform(gesture: BubbleGesture) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        handler.postDelayed(refresh, 150)
        bubble?.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        when (gesture) {
            BubbleGesture.OPEN_PANEL -> runCatching {
                val panel = Intent(context, VolumePanelActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                bubble?.let { PanelStart.of(it).writeTo(panel) }
                context.startActivity(panel)
            }
            BubbleGesture.TOGGLE_MEDIA_MUTE -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0)
                toast(gestureToast(gesture, audio.isStreamMute(AudioManager.STREAM_MUSIC), audio.ringerMode))
            }
            BubbleGesture.TOGGLE_VIBRATE -> {
                val changed = runCatching { audio.ringerMode = nextRingerMode(audio.ringerMode) }.isSuccess
                if (changed) {
                    toast(gestureToast(gesture, audio.isStreamMute(AudioManager.STREAM_MUSIC), audio.ringerMode))
                } else {
                    toast("Android did not let DriveLift change the ringer while Do Not Disturb is on.")
                }
            }
        }
    }

    private fun toast(text: String) {
        if (text.isNotBlank()) Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val BUBBLE_DP = 48
        const val IDLE_ALPHA = 0.85f
        const val RING_DP = 2.5f
        const val BUBBLE_DESCRIPTION =
            "DriveLift volume. Tap for the volume panel, double tap to mute media, triple tap for vibrate."
        // Sent by Android when a stream's volume or mute changes; not in the public SDK constants.
        const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        const val STREAM_MUTE_CHANGED_ACTION = "android.media.STREAM_MUTE_CHANGED_ACTION"
    }
}
