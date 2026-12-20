package com.drivelift.app.feature.volumebubble

import android.content.Context
import android.media.AudioManager

/** What a burst of taps on the bubble means. */
enum class BubbleGesture { OPEN_PANEL, TOGGLE_MEDIA_MUTE, TOGGLE_VIBRATE }

/**
 * Counts taps on the floating volume bubble (owner request, 12 December 2026): one tap opens the
 * panel, two mute or unmute media, three switch the ringer to vibrate and back. A third tap acts at
 * once; one or two taps act when no further tap comes within [windowMs]. The window is short so a
 * single tap still feels quick.
 */
class BubbleTaps(val windowMs: Long = TAP_WINDOW_MS) {
    private var count = 0

    /** A tap. Returns the gesture to run now (only for the third tap), or null to wait [windowMs]. */
    fun onTap(): BubbleGesture? {
        count++
        if (count >= 3) {
            count = 0
            return BubbleGesture.TOGGLE_VIBRATE
        }
        return null
    }

    /** No tap came within [windowMs] of the last one. Returns the gesture for the taps so far, if any. */
    fun onQuiet(): BubbleGesture? {
        val taps = count
        count = 0
        return when (taps) {
            1 -> BubbleGesture.OPEN_PANEL
            2 -> BubbleGesture.TOGGLE_MEDIA_MUTE
            else -> null
        }
    }

    /** A drag started: the taps before it do not count. */
    fun cancel() {
        count = 0
    }

    companion object {
        const val TAP_WINDOW_MS = 260L
    }
}

/** Pure placement rules for the bubble. */
object BubblePlacement {
    /** The x of the nearest screen edge for a bubble released with its left side at [x]. */
    fun snapX(x: Int, bubbleWidth: Int, screenWidth: Int): Int {
        val centre = x + bubbleWidth / 2
        return if (centre < screenWidth / 2) 0 else (screenWidth - bubbleWidth).coerceAtLeast(0)
    }

    /** Keeps the bubble on screen vertically. */
    fun clampY(y: Int, bubbleHeight: Int, screenHeight: Int): Int =
        y.coerceIn(0, (screenHeight - bubbleHeight).coerceAtLeast(0))

    /**
     * Where the bubble rests: half of it tucked behind the screen edge it sits on (owner request,
     * 13 December 2026). It slides fully out while touched and tucks back after [TUCK_DELAY_MS].
     */
    fun dockedX(onRight: Boolean, bubbleWidth: Int, screenWidth: Int): Int =
        if (onRight) screenWidth - bubbleWidth / 2 else -(bubbleWidth / 2)

    /** Where the bubble sits while touched: fully on screen at its edge. */
    fun shownX(onRight: Boolean, bubbleWidth: Int, screenWidth: Int): Int =
        if (onRight) (screenWidth - bubbleWidth).coerceAtLeast(0) else 0

    /** Whether a bubble released with its left side at [x] belongs on the right edge. */
    fun isOnRight(x: Int, bubbleWidth: Int, screenWidth: Int): Boolean = x + bubbleWidth / 2 >= screenWidth / 2

    /** How long the bubble stays fully out after the last touch, longer than a triple tap. */
    const val TUCK_DELAY_MS = 2_500L
}

/**
 * What the bubble's outline ring shows (owner request, 13 December 2026): the usual soft edge, red
 * while media is muted, and half cyan, half red when the ringer is silent and media is muted too.
 * The halves split top and bottom, so both still show while the bubble is half tucked at an edge.
 */
enum class BubbleRing { NORMAL, MEDIA_MUTED, SILENT_AND_MUTED }

/** The ring for the current sound state. Media counts as muted when muted or at volume 0. */
fun bubbleRing(mediaMuted: Boolean, ringerMode: Int): BubbleRing = when {
    !mediaMuted -> BubbleRing.NORMAL
    ringerMode == AudioManager.RINGER_MODE_SILENT -> BubbleRing.SILENT_AND_MUTED
    else -> BubbleRing.MEDIA_MUTED
}

/** A short spoken note of the ring's state, added to the bubble's description. */
fun bubbleRingDescription(ring: BubbleRing): String = when (ring) {
    BubbleRing.NORMAL -> ""
    BubbleRing.MEDIA_MUTED -> " Media is muted."
    BubbleRing.SILENT_AND_MUTED -> " Ringer is silent and media is muted."
}

/** The ringer mode after a triple tap: vibrate, or back to ringing from vibrate. */
fun nextRingerMode(current: Int): Int =
    if (current == AudioManager.RINGER_MODE_VIBRATE) AudioManager.RINGER_MODE_NORMAL else AudioManager.RINGER_MODE_VIBRATE

/**
 * The Silent button: silent (no sound and no vibration) from any other mode, and back to normal
 * ring when silent is already on (owner request, 20 December 2026: "There's no silent mode, i
 * want a mode where even vibration is off").
 */
fun silentTap(current: Int): Int =
    if (current == AudioManager.RINGER_MODE_SILENT) AudioManager.RINGER_MODE_NORMAL else AudioManager.RINGER_MODE_SILENT

/** What the panel says after the ringer changed to [now]. */
fun ringerNotice(now: Int): String = when (now) {
    AudioManager.RINGER_MODE_SILENT -> "Silent: no sound and no vibration"
    AudioManager.RINGER_MODE_VIBRATE -> "Vibrate on"
    else -> "Ringer on"
}

/** Shown when Silent is tapped before DriveLift has Do Not Disturb access, as Android's screen for it opens. */
const val SILENT_NEEDS_ACCESS =
    "Allow DriveLift under Do Not Disturb access. Android needs it before an app can turn off sound and vibration."

/** The short message shown after a double or triple tap. */
fun gestureToast(gesture: BubbleGesture, mutedNow: Boolean, ringerNow: Int): String = when (gesture) {
    BubbleGesture.TOGGLE_MEDIA_MUTE -> if (mutedNow) "Media muted" else "Media unmuted"
    BubbleGesture.TOGGLE_VIBRATE -> if (ringerNow == AudioManager.RINGER_MODE_VIBRATE) "Vibrate on" else "Ringer on"
    BubbleGesture.OPEN_PANEL -> ""
}

/** The streams on the panel, top to bottom, with the label the owner sees. */
enum class PanelStream(val stream: Int, val label: String) {
    CALL(AudioManager.STREAM_VOICE_CALL, "Call"),
    MEDIA(AudioManager.STREAM_MUSIC, "Media"),
    RING(AudioManager.STREAM_RING, "Ring"),
    NOTIFICATION(AudioManager.STREAM_NOTIFICATION, "Notifications"),
    ALARM(AudioManager.STREAM_ALARM, "Alarm"),
}

/** Whether the bubble is on, and where it was left. Kept on this phone only. */
class VolumeBubblePrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    /** True when the bubble sits on the right edge. */
    var onRight: Boolean
        get() = prefs.getBoolean(KEY_RIGHT, true)
        set(value) = prefs.edit().putBoolean(KEY_RIGHT, value).apply()

    /**
     * True when the phone's volume keys open DriveLift's own slider instead of Android's (owner
     * request, 18 December 2026). Works through DriveLift Cockpit's accessibility service.
     */
    var volumeKeys: Boolean
        get() = prefs.getBoolean(KEY_VOLUME_KEYS, false)
        set(value) = prefs.edit().putBoolean(KEY_VOLUME_KEYS, value).apply()

    /**
     * The last volume key that reached DriveLift and what became of it (a [VolumeKeyVerdict] name),
     * so the volume keys row can say whether the keys arrive at all (owner report, 19 December
     * 2026: "tapping volume key did not opening my DriveLift volume sliders").
     */
    val lastKeyAtMs: Long get() = prefs.getLong(KEY_LAST_KEY_AT, 0L)
    val lastKeyVerdict: String? get() = prefs.getString(KEY_LAST_KEY_VERDICT, null)

    fun recordKey(atMs: Long, verdict: VolumeKeyVerdict) {
        prefs.edit().putLong(KEY_LAST_KEY_AT, atMs).putString(KEY_LAST_KEY_VERDICT, verdict.name).apply()
    }

    /** The bubble's top, in pixels; -1 before it has been moved. */
    var y: Int
        get() = prefs.getInt(KEY_Y, -1)
        set(value) = prefs.edit().putInt(KEY_Y, value).apply()

    companion object {
        const val PREFS = "drivelift-volume-bubble"
        const val KEY_ENABLED = "enabled"
        const val KEY_RIGHT = "on_right"
        const val KEY_Y = "y"
        const val KEY_VOLUME_KEYS = "volume_keys"
        const val KEY_LAST_KEY_AT = "last_volume_key_at"
        const val KEY_LAST_KEY_VERDICT = "last_volume_key_verdict"
    }
}

/**
 * Screen brightness as the percentage Android's own brightness slider shows (owner request,
 * 14 December 2026: "Add screen brightness level in volume picker, along with auto, 50% 80% 90%").
 * Android stores brightness as 1 to 255 on a straight line but draws its slider on a curve, so 50%
 * on its slider is about 22, not 128. These are the curve Android's settings use
 * (`BrightnessUtils`), so a preset here lands where the same number sits on Android's slider.
 */
object BrightnessCurve {
    const val MIN_SETTING = 1
    const val MAX_SETTING = 255
    private const val R = 0.5
    private const val A = 0.17883277
    private const val B = 0.28466892
    private const val C = 0.55991073

    /** The presets beside Auto, as slider percentages. */
    val PRESETS = listOf(50, 80, 90)

    /** The 1 to 255 setting for a slider [percent] (0 to 100). */
    fun settingFor(percent: Int): Int {
        val ratio = percent.coerceIn(0, 100) / 100.0
        val ret = if (ratio <= R) (ratio / R) * (ratio / R) else kotlin.math.exp((ratio - C) / A) + B
        val fraction = (ret / 12.0).coerceIn(0.0, 1.0)
        return (MIN_SETTING + fraction * (MAX_SETTING - MIN_SETTING)).roundToIntSafe().coerceIn(MIN_SETTING, MAX_SETTING)
    }

    /** The slider percentage (0 to 100) a 1 to 255 [setting] shows on Android's own slider. */
    fun percentFor(setting: Int): Int {
        val normalized = (setting.coerceIn(MIN_SETTING, MAX_SETTING) - MIN_SETTING).toDouble() /
            (MAX_SETTING - MIN_SETTING) * 12.0
        val ret = if (normalized <= 1.0) kotlin.math.sqrt(normalized) * R else A * kotlin.math.ln(normalized - B) + C
        return (ret * 100.0).roundToIntSafe().coerceIn(0, 100)
    }

    /** "Auto", or the percentage, as the panel shows it. */
    fun label(auto: Boolean, percent: Int): String = if (auto) "Auto" else "$percent%"

    private fun Double.roundToIntSafe(): Int = kotlin.math.round(this).toInt()
}

/** Which DriveLift service puts the volume bubble on screen. */
enum class BubbleHost { ACCESSIBILITY, ISLAND_OVERLAY, OWN_SERVICE, NONE }

/**
 * Owner request, 19 December 2026: one DriveLift notification instead of two. The bubble lives in
 * Cockpit's accessibility service when it runs (no notification, no "displaying over other apps"
 * notice), then in the island's overlay service (inside its notification), and in its own service
 * only when neither runs. The two overlay hosts need Android's "Display over other apps" access.
 */
fun bubbleHost(
    enabled: Boolean,
    canDrawOverlays: Boolean,
    accessibilityRunning: Boolean,
    islandOverlayRunning: Boolean,
): BubbleHost = when {
    !enabled -> BubbleHost.NONE
    accessibilityRunning -> BubbleHost.ACCESSIBILITY
    !canDrawOverlays -> BubbleHost.NONE
    islandOverlayRunning -> BubbleHost.ISLAND_OVERLAY
    else -> BubbleHost.OWN_SERVICE
}
