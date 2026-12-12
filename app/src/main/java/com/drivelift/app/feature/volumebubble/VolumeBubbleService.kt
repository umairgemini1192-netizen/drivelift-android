package com.drivelift.app.feature.volumebubble

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.drivelift.app.R
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The floating volume bubble (owner request, 12 December 2026). A small speaker circle that stays
 * on screen over other apps, drags anywhere and snaps to the nearest edge. One tap opens the
 * volume panel, two taps mute or unmute media, three switch the ringer between vibrate and ring.
 * Needs Android's "Display over other apps" access, which Settings asks for with an explanation.
 */
class VolumeBubbleService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var bubble: View? = null
    private var params: WindowManager.LayoutParams? = null
    private val taps = BubbleTaps()
    private val quiet = Runnable { taps.onQuiet()?.let(::perform) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = VolumeBubblePrefs(this)
        if (intent?.action == ACTION_STOP) prefs.enabled = false
        if (!prefs.enabled || !Settings.canDrawOverlays(this)) {
            removeBubble()
            stopSelf()
            return START_NOT_STICKY
        }
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification())
            }
        }.isSuccess
        if (!started) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (bubble == null) addBubble(prefs)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        removeBubble()
        super.onDestroy()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addBubble(prefs: VolumeBubblePrefs) {
        val wm = getSystemService(WindowManager::class.java) ?: return
        val density = resources.displayMetrics.density
        val size = (BUBBLE_DP * density).roundToInt()
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (prefs.onRight) screenW - size else 0
            y = BubblePlacement.clampY(if (prefs.y >= 0) prefs.y else screenH / 3, size, screenH)
        }
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_volume_bubble)
            val pad = (size * 0.26f).roundToInt()
            setPadding(pad, pad, pad, pad)
        }
        val view = FrameLayout(this).apply {
            setBackgroundResource(R.drawable.volume_bubble_bg)
            addView(icon, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            contentDescription = "DriveLift volume. Tap for the volume panel, double tap to mute media, triple tap for vibrate."
            alpha = IDLE_ALPHA
        }
        val slop = ViewConfiguration.get(this).scaledTouchSlop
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
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    v.alpha = 1f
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
                        lp.y = BubblePlacement.clampY((startY + dy).roundToInt(), size, resources.displayMetrics.heightPixels)
                        runCatching { wm.updateViewLayout(v, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.alpha = IDLE_ALPHA
                    if (dragging) {
                        val width = resources.displayMetrics.widthPixels
                        lp.x = BubblePlacement.snapX(lp.x, size, width)
                        runCatching { wm.updateViewLayout(v, lp) }
                        prefs.onRight = lp.x > 0
                        prefs.y = lp.y
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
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
        }
    }

    private fun removeBubble() {
        val view = bubble ?: return
        runCatching { getSystemService(WindowManager::class.java)?.removeView(view) }
        bubble = null
        params = null
    }

    private fun perform(gesture: BubbleGesture) {
        val audio = getSystemService(AudioManager::class.java) ?: return
        bubble?.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        when (gesture) {
            BubbleGesture.OPEN_PANEL -> runCatching {
                startActivity(Intent(this, VolumePanelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
        if (text.isNotBlank()) Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager?.getNotificationChannel(CHANNEL) == null) {
            manager?.createNotificationChannel(
                NotificationChannel(CHANNEL, "Volume bubble", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Keeps the floating volume bubble on screen."
                    setShowBadge(false)
                },
            )
        }
        val stop = PendingIntent.getService(
            this, 0, Intent(this, VolumeBubbleService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val panel = PendingIntent.getActivity(
            this, 1, Intent(this, VolumePanelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_volume_bubble)
            .setContentTitle("Volume bubble is on")
            .setContentText("Tap for the volume panel.")
            .setContentIntent(panel)
            .addAction(0, "Turn off", stop)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.drivelift.app.volumebubble.STOP"
        private const val CHANNEL = "volume_bubble"
        private const val NOTIFICATION_ID = 7311
        private const val BUBBLE_DP = 48
        private const val IDLE_ALPHA = 0.85f

        /** Starts the bubble when it is on and the overlay access is granted; stops it otherwise. */
        fun sync(context: Context) {
            val prefs = VolumeBubblePrefs(context)
            val intent = Intent(context, VolumeBubbleService::class.java)
            if (prefs.enabled && Settings.canDrawOverlays(context)) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
                }
            } else {
                runCatching { context.stopService(intent) }
            }
        }
    }
}
