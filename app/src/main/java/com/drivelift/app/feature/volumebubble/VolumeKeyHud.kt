package com.drivelift.app.feature.volumebubble

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.compose.ui.graphics.toArgb
import com.drivelift.app.ui.CockpitLivePalette
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.Tokens
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * When the phone's volume keys should open DriveLift's own volume slider instead of Android's
 * (owner request, 18 December 2026: "when I press volume keys it opens standard or custom sliders,
 * I want mine"). Pure rules, so they can be tested without a phone.
 */
object VolumeKeyRules {
    /**
     * True when DriveLift takes the key: the setting is on, it is a volume key, the screen is on,
     * and no call is ringing or under way (Android keeps those, so the keys still silence a ring
     * and set the call volume).
     */
    fun takesKey(enabled: Boolean, keyCode: Int, audioMode: Int, screenOn: Boolean): Boolean =
        verdict(enabled, keyCode, audioMode, screenOn) == VolumeKeyVerdict.SHOWN

    /** What happens to a key: DriveLift's slider shows, or why Android keeps it. */
    fun verdict(enabled: Boolean, keyCode: Int, audioMode: Int, screenOn: Boolean): VolumeKeyVerdict = when {
        !enabled -> VolumeKeyVerdict.SETTING_OFF
        !isVolumeKey(keyCode) -> VolumeKeyVerdict.NOT_VOLUME_KEY
        !screenOn -> VolumeKeyVerdict.SCREEN_OFF
        audioMode != AudioManager.MODE_NORMAL -> VolumeKeyVerdict.CALL_OR_RING
        else -> VolumeKeyVerdict.SHOWN
    }

    fun isVolumeKey(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN

    /** Sent by Android when a stream's volume changes; not in the public SDK constants. */
    const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"

    /** The stream a [VOLUME_CHANGED_ACTION] is about. */
    const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"

    /** Media, as Android's own keys default to on a Pixel. */
    const val STREAM = AudioManager.STREAM_MUSIC

    fun direction(keyCode: Int): Int =
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER

    /** The slider's fill, 0 to 1, from Android's level. */
    fun fraction(level: Int, min: Int, max: Int): Float =
        if (max <= min) 0f else ((level - min).toFloat() / (max - min)).coerceIn(0f, 1f)

    /** The level for a touch at [fraction] up the slider. */
    fun levelAt(fraction: Float, min: Int, max: Int): Int =
        (min + (max - min) * fraction.coerceIn(0f, 1f)).roundToInt().coerceIn(min, max)

    /** How long the slider stays after the last key press or touch. */
    const val HIDE_AFTER_MS = Tokens.VolumeKeyHud.HIDE_AFTER_MS
}

/** What became of one volume key press. */
enum class VolumeKeyVerdict { SHOWN, SETTING_OFF, NOT_VOLUME_KEY, SCREEN_OFF, CALL_OR_RING }

/**
 * DriveLift's volume slider shown on the volume keys: a tall glass pill at the right edge with the
 * media level, which can be dragged. A tap without dragging opens the full volume panel. It is an
 * accessibility overlay, so it never takes focus from the app in front (a playing video keeps
 * playing).
 */
class VolumeKeyHud(private val context: Context) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val hide = Runnable { remove() }
    private var view: HudView? = null

    /** True once a volume key has reached DriveLift, so Android passes keys to it on this phone. */
    var keysArrive: Boolean = false
        private set

    /** True while the slider is on screen. */
    val isShowing: Boolean get() = view != null

    /** Handles one volume key event. Returns true when DriveLift took it. */
    fun onKeyEvent(event: KeyEvent, enabled: Boolean): Boolean {
        val verdict = VolumeKeyRules.verdict(
            enabled = enabled,
            keyCode = event.keyCode,
            audioMode = audio?.mode ?: AudioManager.MODE_NORMAL,
            screenOn = screenOn(),
        )
        if (VolumeKeyRules.isVolumeKey(event.keyCode)) {
            keysArrive = true
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                runCatching { VolumeBubblePrefs(context).recordKey(System.currentTimeMillis(), verdict) }
            }
        }
        if (verdict != VolumeKeyVerdict.SHOWN || audio == null) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            // Flag 0: no system slider; ours shows instead. Holding the key repeats.
            runCatching { audio.adjustStreamVolume(VolumeKeyRules.STREAM, VolumeKeyRules.direction(event.keyCode), 0) }
            show()
        }
        return true
    }

    /**
     * Media volume changed. Owner report, 19 December 2026 on preview.90: the volume keys did not
     * open DriveLift's slider. When Android does not pass the keys to DriveLift on this phone, the
     * slider still shows on the change the keys make (beside Android's own, which DriveLift then
     * cannot hold back). Once keys arrive, changes are left to the key path, so other volume
     * changes never pop the slider; the volume panel never pops it either.
     */
    fun onMediaVolumeChanged(enabled: Boolean) {
        if (keysArrive || VolumePanelActivity.isOpen) return
        val verdict = VolumeKeyRules.verdict(
            enabled = enabled,
            keyCode = KeyEvent.KEYCODE_VOLUME_UP,
            audioMode = audio?.mode ?: AudioManager.MODE_NORMAL,
            screenOn = screenOn(),
        )
        if (verdict == VolumeKeyVerdict.SHOWN) show()
    }

    private fun screenOn(): Boolean = context.getSystemService(PowerManager::class.java)?.isInteractive != false

    private fun show() {
        val current = view ?: runCatching { add() }.getOrNull() ?: return
        current.level = runCatching { levelFraction() }.getOrDefault(current.level)
        current.invalidate()
        handler.removeCallbacks(hide)
        handler.postDelayed(hide, VolumeKeyRules.HIDE_AFTER_MS)
    }

    private fun levelFraction(): Float {
        val am = audio ?: return 0f
        return VolumeKeyRules.fraction(
            am.getStreamVolume(VolumeKeyRules.STREAM),
            am.getStreamMinVolume(VolumeKeyRules.STREAM),
            am.getStreamMaxVolume(VolumeKeyRules.STREAM),
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun add(): HudView {
        val density = context.resources.displayMetrics.density
        val hud = HudView(context)
        hud.contentDescription = "Media volume"
        val params = WindowManager.LayoutParams(
            (Tokens.VolumeKeyHud.Width.value * density).roundToInt(),
            (Tokens.VolumeKeyHud.Height.value * density).roundToInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            x = (Tokens.VolumeKeyHud.EdgeInset.value * density).roundToInt()
            title = "DriveLift volume"
        }
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downY = 0f
        var dragged = false
        hud.setOnTouchListener { v, motion ->
            handler.removeCallbacks(hide)
            when (motion.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = motion.y
                    dragged = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(motion.y - downY) > slop) dragged = true
                    if (dragged) setFromTouch(hud, motion.y, v.height)
                }
                MotionEvent.ACTION_UP -> {
                    if (dragged) setFromTouch(hud, motion.y, v.height) else openPanel()
                    handler.postDelayed(hide, VolumeKeyRules.HIDE_AFTER_MS)
                }
                MotionEvent.ACTION_CANCEL -> handler.postDelayed(hide, VolumeKeyRules.HIDE_AFTER_MS)
            }
            true
        }
        windowManager?.addView(hud, params)
        view = hud
        return hud
    }

    private fun setFromTouch(hud: HudView, y: Float, height: Int) {
        val am = audio ?: return
        // The same track bounds the slider draws (Codex review), so the visible top is full volume.
        val top = hud.trackTop()
        val bottom = hud.trackBottom(height)
        val usable = (bottom - top).coerceAtLeast(1f)
        val fraction = (1f - ((y - top) / usable)).coerceIn(0f, 1f)
        val min = am.getStreamMinVolume(VolumeKeyRules.STREAM)
        val max = am.getStreamMaxVolume(VolumeKeyRules.STREAM)
        runCatching { am.setStreamVolume(VolumeKeyRules.STREAM, VolumeKeyRules.levelAt(fraction, min, max), 0) }
        hud.level = levelFraction()
        hud.invalidate()
    }

    private fun openPanel() {
        remove()
        runCatching {
            context.startActivity(
                Intent(context, VolumePanelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** Takes the slider off screen; safe to call when it is not shown. */
    fun remove() {
        handler.removeCallbacks(hide)
        val current = view ?: return
        view = null
        runCatching { windowManager?.removeView(current) }
    }

    /** The drawn slider. */
    private class HudView(context: Context) : View(context) {
        var level: Float = 0f
        private val density = context.resources.displayMetrics.density
        val trackInset: Float = Tokens.VolumeKeyHud.TrackInset.value * density
        val labelSpace: Float = Tokens.VolumeKeyHud.LabelSpace.value * density

        /** Top of the drawn track, below the percent label. */
        fun trackTop(): Float = trackInset + labelSpace

        /** Bottom of the drawn track for a view [viewHeight] pixels tall. */
        fun trackBottom(viewHeight: Int): Float = viewHeight - trackInset

        // Colours come from the app's shared palette, so the slider follows the theme.
        private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GlassPalette.SkyTop.copy(alpha = 0.92f).toArgb() }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = Tokens.VolumeKeyHud.RimWidth.value * density
            color = GlassPalette.PrimaryCyan.copy(alpha = 0.4f).toArgb()
        }
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GlassPalette.Dim.toArgb() }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fillTopColor = GlassPalette.PrimaryCyan.toArgb()
        private val fillBottomColor = GlassPalette.SuccessGreen.toArgb()
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CockpitLivePalette.White.toArgb()
            textAlign = Paint.Align.CENTER
            textSize = Tokens.VolumeKeyHud.LabelTextSize.value * density
            typeface = Typeface.DEFAULT_BOLD
        }
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, w / 2f, w / 2f, body)
            canvas.drawRoundRect(rect, w / 2f, w / 2f, edge)
            val left = w * Tokens.VolumeKeyHud.TRACK_START_FRACTION
            val right = w * Tokens.VolumeKeyHud.TRACK_END_FRACTION
            val top = trackTop()
            val bottom = trackBottom(height)
            rect.set(left, top, right, bottom)
            val radius = (right - left) / 2f
            canvas.drawRoundRect(rect, radius, radius, track)
            val fillTop = bottom - (bottom - top) * level.coerceIn(0f, 1f)
            fill.shader = LinearGradient(0f, top, 0f, bottom, fillTopColor, fillBottomColor, Shader.TileMode.CLAMP)
            rect.set(left, fillTop, right, bottom)
            if (bottom - fillTop > 0.5f) canvas.drawRoundRect(rect, radius, radius, fill)
            val baseline = trackInset + labelSpace * Tokens.VolumeKeyHud.LABEL_BASELINE_FRACTION
            canvas.drawText("${(level * 100f).roundToInt()}", w / 2f, baseline, text)
        }
    }
}
