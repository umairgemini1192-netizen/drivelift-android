package com.drivelift.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The gestures on the video picture (owner, 20 December 2026, with the player brief):
 *
 * | Gesture | What it does |
 * |---|---|
 * | Single tap anywhere | Shows or hides the controls (unchanged). |
 * | Double tap, left or right third | Skips back or forward by the Skip time; repeated double taps add up and show a total. |
 * | Double tap, middle third | Zooms the picture 2x on the tapped point; again restores the earlier view. Never skips. |
 * | Swipe sideways | Seeks: one screen width is 60 seconds (or the whole video if shorter); lifting seeks once. More > Sideways swipe changes it back to the next or previous file. |
 * | Swipe up or down, left half | This screen's brightness, restored when the player closes. |
 * | Swipe up or down, right half | Media volume, through the volume panel's own control. |
 * | Pinch, then drag while zoomed | Zoom and pan, as before; while zoomed a drag pans and does not seek. |
 *
 * Swipes that start in the side strips ([Tokens.VideoEdgeGuard], where Android's back gesture and
 * the volume bubble live) do nothing. The helpers below hold the rules, so they are tested
 * without a phone.
 */
internal enum class TapZone { LEFT, CENTER, RIGHT }

/** Which third of the picture's width [x] falls in. */
internal fun tapZone(x: Float, width: Float): TapZone = when {
    width <= 0f -> TapZone.CENTER
    x < width / 3f -> TapZone.LEFT
    x > width * 2f / 3f -> TapZone.RIGHT
    else -> TapZone.CENTER
}

/** True when a touch at [x] starts in a side strip, where swipes are left to Android and the bubble. */
internal fun inEdgeGuard(x: Float, width: Float, guardPx: Float): Boolean = x < guardPx || x > width - guardPx

/** Milliseconds one full screen width of sideways swipe covers: 60 seconds, or the whole video if shorter. */
internal const val SWIPE_SEEK_FULL_WIDTH_MS = 60_000L

/** Where a sideways swipe of [dxPx] over a picture [widthPx] wide lands, from [startMs], in whole seconds. */
internal fun swipeSeekTarget(startMs: Long, dxPx: Float, widthPx: Float, durationMs: Long): Long {
    if (widthPx <= 0f || durationMs <= 0L) return startMs
    val span = minOf(SWIPE_SEEK_FULL_WIDTH_MS, durationMs)
    val deltaSeconds = (dxPx / widthPx * span / 1000f).roundToInt()
    return (startMs + deltaSeconds * 1000L).coerceIn(0L, durationMs)
}

/** A swipe up of the picture's full height adds 100 percent; down takes it away. */
internal fun levelAfterSwipe(startPercent: Float, dyPx: Float, heightPx: Float): Float {
    if (heightPx <= 0f) return startPercent
    return (startPercent - dyPx / heightPx * 100f).coerceIn(0f, 100f)
}

/** A volume step from a percent, on a stream with [max] steps. */
internal fun volumeStep(percent: Float, max: Int): Int = (percent / 100f * max).roundToInt().coerceIn(0, max)

/**
 * The pan that puts [tap] (a point on the picture area, as touched) in the middle of [viewport]
 * at [scale], for the middle double tap's quick zoom.
 */
internal fun quickZoomOffset(tap: Offset, viewport: IntSize, scale: Float): Offset {
    val center = Offset(viewport.width / 2f, viewport.height / 2f)
    return (center - tap) * scale
}

/** The quick zoom the middle double tap applies. */
internal const val QUICK_ZOOM = 2f

/** "+20 s", "-4 s": the total of a run of double-tap skips. */
internal fun skipTotalLabel(totalMs: Long): String {
    val s = abs(totalMs) / 1000
    return (if (totalMs < 0) "-" else "+") + s + " s"
}

/** "1:24  +0:12": a sideways swipe's target and how far it moves. */
internal fun swipeSeekLabel(targetMs: Long, startMs: Long): String =
    formatPlaybackTime(targetMs) + "  " + signedDelta(targetMs - startMs)

/** "Brightness 60%", "Volume 40%", "Volume muted". */
internal fun levelLabel(what: String, percent: Int): String =
    if (what == "Volume" && percent <= 0) "Volume muted" else "$what $percent%"

/** The short readout a gesture shows in the middle of the picture, read out by TalkBack too. */
@Composable
internal fun VideoGestureBadge(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .background(GlassPalette.Well, Tokens.PillShape)
            .padding(horizontal = Tokens.Medium, vertical = Tokens.Small)
            .testTag("video-gesture-badge")
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}
