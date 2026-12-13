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

    /** The bubble's top, in pixels; -1 before it has been moved. */
    var y: Int
        get() = prefs.getInt(KEY_Y, -1)
        set(value) = prefs.edit().putInt(KEY_Y, value).apply()

    companion object {
        const val PREFS = "drivelift-volume-bubble"
        const val KEY_ENABLED = "enabled"
        const val KEY_RIGHT = "on_right"
        const val KEY_Y = "y"
    }
}
