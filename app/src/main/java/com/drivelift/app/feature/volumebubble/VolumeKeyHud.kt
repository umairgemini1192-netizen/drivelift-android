package com.drivelift.app.feature.volumebubble

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.KeyEvent
import com.drivelift.app.ui.Tokens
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

    /** How long a panel the keys opened stays after the last key press, unless touched. */
    const val PANEL_CLOSE_AFTER_MS = Tokens.VolumeKeyHud.PANEL_CLOSE_AFTER_MS
}

/** What became of one volume key press. */
enum class VolumeKeyVerdict { SHOWN, SETTING_OFF, NOT_VOLUME_KEY, SCREEN_OFF, CALL_OR_RING }

/**
 * What the volume keys do when DriveLift takes them. Owner report, 19 December 2026 on
 * preview.92: a key press showed only a small media slider, and he had to tap it to get his
 * sliders ("I need to tap that green thing"). A key press now opens DriveLift's whole volume panel
 * straight away and changes media volume; further presses keep changing it while the panel shows,
 * and the panel follows.
 *
 * The key is answered at once and the work runs right after, because Android hands a key to its
 * own volume panel when DriveLift is slow to answer.
 */
class VolumeKeyHud(
    private val context: Context,
    private val openPanel: () -> Unit = { openVolumePanelFromKeys(context) },
) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    /** True once a volume key has reached DriveLift, so Android passes keys to it on this phone. */
    var keysArrive: Boolean = false
        private set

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
                val now = System.currentTimeMillis()
                handler.post { runCatching { VolumeBubblePrefs(context).recordKey(now, verdict) } }
            }
        }
        if (verdict != VolumeKeyVerdict.SHOWN || audio == null) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            val direction = VolumeKeyRules.direction(event.keyCode)
            handler.post {
                // Flag 0: no system slider; DriveLift's panel shows instead. Holding the key repeats.
                runCatching { audio.adjustStreamVolume(VolumeKeyRules.STREAM, direction, 0) }
                if (VolumePanelActivity.isOpen) {
                    VolumePanelActivity.onVolumeKeyPressed()
                } else {
                    runCatching { openPanel() }
                }
            }
        }
        return true
    }

    /**
     * Media volume changed. When Android does not pass the keys to DriveLift on this phone, the
     * panel still opens on the change a key makes (beside Android's own slider, which DriveLift
     * then cannot hold back). Once keys arrive, changes are left to the key path, so other volume
     * changes never open the panel, and an open panel is left alone.
     */
    fun onMediaVolumeChanged(enabled: Boolean) {
        if (keysArrive || VolumePanelActivity.isOpen) return
        val verdict = VolumeKeyRules.verdict(
            enabled = enabled,
            keyCode = KeyEvent.KEYCODE_VOLUME_UP,
            audioMode = audio?.mode ?: AudioManager.MODE_NORMAL,
            screenOn = screenOn(),
        )
        if (verdict == VolumeKeyVerdict.SHOWN) runCatching { openPanel() }
    }

    private fun screenOn(): Boolean = context.getSystemService(PowerManager::class.java)?.isInteractive != false

    /** Drops any key work still waiting; safe to call at any time. */
    fun remove() {
        handler.removeCallbacksAndMessages(null)
    }
}

/** Opens the volume panel as the volume keys do: it closes itself after a short while untouched. */
internal fun openVolumePanelFromKeys(context: Context) {
    context.startActivity(
        Intent(context, VolumePanelActivity::class.java)
            .putExtra(VolumePanelActivity.EXTRA_FROM_KEYS, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
    )
}
