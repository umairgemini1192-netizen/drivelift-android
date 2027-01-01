package com.drivelift.app.feature.volumebubble

import android.content.Context
import android.media.AudioManager
import com.drivelift.app.ui.Tokens
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Which half of the two-part edge pill a touch landed on. */
enum class PillHalf { UPPER, LOWER }

/** Drawn pill sizes in dp. R is half the pill's width; medium is the default. */
enum class PillSize(
    val widthDp: Float,
    val heightDp: Float,
    val rDp: Float,
    val upperDp: Float,
    val lowerDp: Float,
    val restShownDp: Float,
    val label: String,
) {
    SMALL(
        widthDp = Tokens.SidePill.SMALL_WIDTH_DP,
        heightDp = Tokens.SidePill.SMALL_HEIGHT_DP,
        rDp = Tokens.SidePill.SMALL_R_DP,
        upperDp = Tokens.SidePill.SMALL_UPPER_DP,
        lowerDp = Tokens.SidePill.SMALL_LOWER_DP,
        restShownDp = Tokens.SidePill.SMALL_REST_SHOWN_DP,
        label = "Small",
    ),
    MEDIUM(
        widthDp = Tokens.SidePill.MEDIUM_WIDTH_DP,
        heightDp = Tokens.SidePill.MEDIUM_HEIGHT_DP,
        rDp = Tokens.SidePill.MEDIUM_R_DP,
        upperDp = Tokens.SidePill.MEDIUM_UPPER_DP,
        lowerDp = Tokens.SidePill.MEDIUM_LOWER_DP,
        restShownDp = Tokens.SidePill.MEDIUM_REST_SHOWN_DP,
        label = "Medium",
    ),
    LARGE(
        widthDp = Tokens.SidePill.LARGE_WIDTH_DP,
        heightDp = Tokens.SidePill.LARGE_HEIGHT_DP,
        rDp = Tokens.SidePill.LARGE_R_DP,
        upperDp = Tokens.SidePill.LARGE_UPPER_DP,
        lowerDp = Tokens.SidePill.LARGE_LOWER_DP,
        restShownDp = Tokens.SidePill.LARGE_REST_SHOWN_DP,
        label = "Large",
    );

    companion object {
        fun fromStored(name: String?): PillSize = entries.firstOrNull { it.name == name } ?: MEDIUM
    }
}

/** What the pill does when another app hides the system bars (full screen). [STAY] keeps its look from normal screens. */
enum class FullScreenMode(val label: String) {
    HIDE("Hide"),
    THIN_LINE("Thin line"),
    STAY("Stay");

    companion object {
        fun fromStored(name: String?): FullScreenMode = entries.firstOrNull { it.name == name } ?: THIN_LINE
    }
}

/** What a burst of taps on the pill means. */
enum class BubbleGesture { OPEN_PANEL, TOGGLE_MEDIA_MUTE, TOGGLE_VIBRATE, OPEN_SIDE_PANEL }

/**
 * Counts taps on the two-part edge pill.
 *
 * Upper half: one tap opens the volume panel, two mute or unmute media, three switch the ringer to
 * vibrate and back. A third tap acts at once; one or two taps act when no further tap comes within
 * [windowMs]. Lower half: one tap opens the side panel at once with no wait, flushing any pending
 * upper tap so two quick taps on different halves are two single taps, never a mute.
 */
class BubbleTaps(val windowMs: Long = TAP_WINDOW_MS) {
    private var count = 0

    data class TapOutcome(val immediate: BubbleGesture?, val flushed: BubbleGesture? = null)

    /** A tap on [half]. Returns what should run now and any pending upper gesture flushed first. */
    fun onTap(half: PillHalf): TapOutcome = when (half) {
        PillHalf.LOWER -> {
            val flushed = onQuiet()
            TapOutcome(immediate = BubbleGesture.OPEN_SIDE_PANEL, flushed = flushed)
        }
        PillHalf.UPPER -> {
            count++
            if (count >= 3) {
                count = 0
                TapOutcome(immediate = BubbleGesture.TOGGLE_VIBRATE)
            } else {
                TapOutcome(immediate = null)
            }
        }
    }

    /** Convenience overload for upper-half taps. Returns the gesture to run now (third tap only). */
    fun onTap(): BubbleGesture? = onTap(PillHalf.UPPER).immediate

    /** No tap came within [windowMs] of the last upper tap. Returns the gesture for the taps so far, if any. */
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

    /** Whether a bubble released with its left side at [x] belongs on the right edge. */
    fun isOnRight(x: Int, bubbleWidth: Int, screenWidth: Int): Boolean = x + bubbleWidth / 2 >= screenWidth / 2

    /** How long the bubble stays fully out after the last touch, longer than a triple tap. */
    const val TUCK_DELAY_MS = 2_500L

    /** The seam offset below the pill's vertical centre, in pixels. */
    fun pillSeamOffsetPx(size: PillSize, density: Float): Float =
        Tokens.SidePill.SEAM_R * size.rDp * density

    /** Which half of the pill owns a touch whose centre is at [touchY] (in the same coordinates as [pillTopY]). */
    fun pillHitHalf(touchY: Float, pillTopY: Float, size: PillSize, density: Float): PillHalf {
        val pillHeightPx = size.heightDp * density
        val seamY = pillTopY + pillHeightPx / 2f + pillSeamOffsetPx(size, density)
        return if (touchY < seamY) PillHalf.UPPER else PillHalf.LOWER
    }

    /** Width of the touch target in dp: never under [Tokens.TouchTarget] (48 dp), even at Small or at rest. */
    fun pillTouchWidthDp(size: PillSize): Float = maxOf(Tokens.TouchTarget.value, size.widthDp)

    /** Left x of the drawn pill at rest: [restShownPx] visible on its edge. */
    fun pillRestX(onRight: Boolean, pillWidthPx: Int, restShownPx: Int, screenWidthPx: Int): Int =
        if (onRight) screenWidthPx - restShownPx else restShownPx - pillWidthPx

    /** Left x of the drawn pill while slid out on touch: [marginPx] from its edge. */
    fun pillShownX(onRight: Boolean, pillWidthPx: Int, marginPx: Int, screenWidthPx: Int): Int =
        if (onRight) (screenWidthPx - pillWidthPx - marginPx).coerceAtLeast(0) else marginPx

    /** Moves a stored top-y from the old 48 dp round bubble so the new pill keeps the same centre, then clamps. */
    fun migrateOldBubbleY(storedY: Int, oldBubbleHeightPx: Int, newPillHeightPx: Int, screenHeightPx: Int): Int {
        val centre = storedY + oldBubbleHeightPx / 2
        return clampY(centre - newPillHeightPx / 2, newPillHeightPx, screenHeightPx)
    }

    /** Clamps the pill top-y after screen rotation or size change. */
    fun clampPillY(y: Int, size: PillSize, density: Float, screenHeightPx: Int): Int =
        clampY(y, (size.heightDp * density).roundToInt(), screenHeightPx)

    /** Left x inside the window for a line of [lineWidthPx] so it sits on the real screen edge. */
    fun thinLineLeftPx(
        onRight: Boolean,
        windowLeftPx: Int,
        windowWidthPx: Int,
        screenWidthPx: Int,
        lineWidthPx: Float,
    ): Float {
        val screenEdgeX = if (onRight) screenWidthPx - lineWidthPx else 0f
        return (screenEdgeX - windowLeftPx).coerceIn(0f, (windowWidthPx - lineWidthPx).coerceAtLeast(0f))
    }

    /**
     * Exact touchable rectangle in window-local coordinates. Reaches at least 48 dp inward from the
     * screen edge at every size and excludes the extra glow/shadow margin so touches there pass through.
     * The pill folded to its line takes only [Tokens.SidePill.THIN_TOUCH_DP], as it rests on every screen.
     */
    fun pillTouchRectInWindow(
        onRight: Boolean,
        size: PillSize,
        density: Float,
        windowLeftPx: Int,
        windowWidthPx: Int,
        windowHeightPx: Int,
        pillTopInWindowPx: Int,
        screenWidthPx: Int,
        foldedToLine: Boolean = false,
    ): Pair<Int, Int> {
        if (foldedToLine) {
            val reach = (Tokens.SidePill.THIN_TOUCH_DP * density).roundToInt()
            val edge = (if (onRight) screenWidthPx - reach else 0) - windowLeftPx
            val from = edge.coerceIn(0, windowWidthPx)
            return from to (edge + reach).coerceIn(from, windowWidthPx)
        }
        val minTouchW = (pillTouchWidthDp(size) * density).roundToInt()
        val rawLeft = if (onRight) {
            min(screenWidthPx - minTouchW, screenWidthPx - (size.restShownDp * density).roundToInt()) - windowLeftPx
        } else {
            0 - windowLeftPx
        }
        val rawRight = if (onRight) {
            screenWidthPx - windowLeftPx
        } else {
            max(minTouchW, (size.restShownDp * density).roundToInt()) - windowLeftPx
        }
        val left = rawLeft.coerceIn(0, windowWidthPx)
        val right = rawRight.coerceIn(left, windowWidthPx)
        // Store vertical bounds via helper below; this returns horizontal [left, right] in window coords.
        return left to right
    }

    /** Computes the pill window horizontal bounds in screen coords so it reaches 48 dp inward and holds the glow margin. */
    fun pillWindowSizePx(size: PillSize, density: Float, includeGlowMargin: Boolean): Pair<Int, Int> {
        val pillW = (size.widthDp * density).roundToInt()
        val pillH = (size.heightDp * density).roundToInt()
        val touchW = (pillTouchWidthDp(size) * density).roundToInt()
        val glow = if (includeGlowMargin) (Tokens.SidePill.GLOW_PAD_DP * density).roundToInt() else 0
        val width = if (includeGlowMargin) maxOf(touchW + glow, pillW + glow * 2) else touchW
        val height = if (includeGlowMargin) minOf((Tokens.SidePill.MAX_EXCLUSION_DP * density).roundToInt(), pillH + glow * 2) else pillH
        return width to height
    }

    /**
     * Returns [incoming] if it is a real foreground app for excluded-app hiding, or null when it
     * should be ignored (blank, DriveLift itself, system overlays, permission dialog, or keyboard).
     */
    fun foregroundPackageOrNull(
        incoming: String?,
        selfPackage: String,
        keyboardPackage: String?,
    ): String? = when {
        incoming.isNullOrBlank() -> null
        incoming == selfPackage -> null
        incoming == "com.android.systemui" || incoming == "android" -> null
        incoming == "com.android.permissioncontroller" || incoming == "com.google.android.permissioncontroller" -> null
        !keyboardPackage.isNullOrBlank() && incoming == keyboardPackage -> null
        else -> incoming
    }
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
    BubbleGesture.OPEN_PANEL, BubbleGesture.OPEN_SIDE_PANEL -> ""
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

    /** Writes edge side, vertical position, and migration flag together in one atomic edit. */
    fun setPosition(onRight: Boolean, y: Int, yMigrated: Boolean = true) {
        prefs.edit()
            .putBoolean(KEY_RIGHT, onRight)
            .putInt(KEY_Y, y)
            .putBoolean(KEY_Y_MIGRATED, yMigrated)
            .apply()
    }

    /** True once a stored top-y from the old 48 dp bubble has been moved to keep its centre. */
    var yMigrated: Boolean
        get() = prefs.getBoolean(KEY_Y_MIGRATED, false)
        set(value) = prefs.edit().putBoolean(KEY_Y_MIGRATED, value).apply()

    /** Drawn pill size; medium is the default. */
    var pillSize: PillSize
        get() = PillSize.fromStored(prefs.getString(KEY_SIZE, null))
        set(value) = prefs.edit().putString(KEY_SIZE, value.name).apply()

    /** Behaviour when another app hides the system bars. */
    var fullScreenMode: FullScreenMode
        get() = FullScreenMode.fromStored(prefs.getString(KEY_FULL_SCREEN, null))
        set(value) = prefs.edit().putString(KEY_FULL_SCREEN, value.name).apply()

    /**
     * Whether the pill rests as the thin line on normal screens too (owner, 2 January 2027: "Thin line means thin line
     * everywhere", "behavior should follow the settings"). Until this choice is made, a [fullScreenMode] of Thin line
     * stands for both.
     */
    var restsAsLine: Boolean
        get() = prefs.getBoolean(KEY_RESTS_AS_LINE, fullScreenMode == FullScreenMode.THIN_LINE)
        set(value) = prefs.edit().putBoolean(KEY_RESTS_AS_LINE, value).apply()

    /** Sets what full-screen apps do and leaves the look on normal screens as it is. */
    fun chooseFullScreenMode(mode: FullScreenMode) {
        prefs.edit().putBoolean(KEY_RESTS_AS_LINE, restsAsLine).putString(KEY_FULL_SCREEN, mode.name).apply()
    }

    /** 0 (solid) to 60 (60% see-through). */
    var seeThroughPercent: Int
        get() = prefs.getInt(KEY_SEE_THROUGH, 0).coerceIn(0, 60)
        set(value) = prefs.edit().putInt(KEY_SEE_THROUGH, value.coerceIn(0, 60)).apply()

    var vibrateOnTouch: Boolean
        get() = prefs.getBoolean(KEY_VIBRATE_ON_TOUCH, true)
        set(value) = prefs.edit().putBoolean(KEY_VIBRATE_ON_TOUCH, value).apply()

    var showRecentApps: Boolean
        get() = prefs.getBoolean(KEY_SHOW_RECENT, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_RECENT, value).apply()

    /** Package names over which the pill hides. Empty by default. */
    var excludedPackages: Set<String>
        get() = prefs.getStringSet(KEY_EXCLUDED_PACKAGES, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_EXCLUDED_PACKAGES, value.toSet()).apply()

    /** Number of columns in the side panel app grid (3..5). */
    var panelColumns: Int
        get() = prefs.getInt(KEY_PANEL_COLUMNS, 4).coerceIn(3, 5)
        set(value) = prefs.edit().putInt(KEY_PANEL_COLUMNS, value.coerceIn(3, 5)).apply()

    /** Whether app and folder labels show under icons in the side panel. */
    var showAppNames: Boolean
        get() = prefs.getBoolean(KEY_SHOW_APP_NAMES, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_APP_NAMES, value).apply()

    companion object {
        const val PREFS = "drivelift-volume-bubble"
        const val KEY_ENABLED = "enabled"
        const val KEY_RIGHT = "on_right"
        const val KEY_Y = "y"
        const val KEY_Y_MIGRATED = "y_migrated_to_pill"
        const val KEY_VOLUME_KEYS = "volume_keys"
        const val KEY_LAST_KEY_AT = "last_volume_key_at"
        const val KEY_LAST_KEY_VERDICT = "last_volume_key_verdict"
        const val KEY_SIZE = "pill_size"
        const val KEY_FULL_SCREEN = "full_screen_mode"
        const val KEY_RESTS_AS_LINE = "rests_as_line"
        const val KEY_SEE_THROUGH = "see_through_percent"
        const val KEY_VIBRATE_ON_TOUCH = "vibrate_on_touch"
        const val KEY_SHOW_RECENT = "show_recent_apps"
        const val KEY_EXCLUDED_PACKAGES = "excluded_packages"
        const val KEY_PANEL_COLUMNS = "panel_columns"
        const val KEY_SHOW_APP_NAMES = "show_app_names"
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
