package com.drivelift.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.layout
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.IntSize
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Five seconds: the spacing of the seek bar's marks (owner: "Video seeker should have 5 sec marks"). */
internal const val SEEK_TICK_MS = 5_000L

/** Every sixth mark (every 30 seconds) is drawn taller. */
internal const val SEEK_MAJOR_TICK_MS = 30_000L

/**
 * The five-second marks strictly inside [startMs, endMs): 0 and the true end are the track's own
 * ends and are drawn by the track, never as a mark. An 88-second clip has 17 (5 s to 85 s); an
 * unknown or empty range has none.
 */
internal fun fiveSecondTicks(startMs: Long, endMs: Long, stepMs: Long = SEEK_TICK_MS): List<Long> {
    if (endMs <= startMs || stepMs <= 0L) return emptyList()
    val first = ((startMs / stepMs) + 1) * stepMs
    val ticks = ArrayList<Long>()
    var t = first
    while (t < endMs) {
        if (t > startMs) ticks += t
        t += stepMs
    }
    return ticks
}

/**
 * The spacing the full track can draw without marks running together: five seconds when they fit
 * at least [minGapPx] apart on [widthPx], else the first coarser step that does. The five-second
 * detail is then on the magnified ruler shown while dragging ([localRulerWindow]).
 */
internal fun overviewTickStepMs(durationMs: Long, widthPx: Float, minGapPx: Float): Long {
    if (durationMs <= 0L || widthPx <= 0f) return SEEK_TICK_MS
    return OVERVIEW_STEPS.firstOrNull { step -> step.toDouble() / durationMs * widthPx >= minGapPx } ?: OVERVIEW_STEPS.last()
}

private val OVERVIEW_STEPS = listOf(5_000L, 10_000L, 30_000L, 60_000L, 300_000L, 600_000L, 1_800_000L, 3_600_000L)

/**
 * The stretch of the video the magnified ruler shows while dragging on a long video: enough
 * five-second marks to fit at [minGapPx] across [widthPx], centred on [atMs] and kept inside the
 * video. Null when the full track already shows every five-second mark.
 */
internal fun localRulerWindow(atMs: Long, durationMs: Long, widthPx: Float, minGapPx: Float): LongRange? {
    if (durationMs <= 0L || widthPx <= 0f) return null
    if (overviewTickStepMs(durationMs, widthPx, minGapPx) == SEEK_TICK_MS) return null
    // Marks twice the minimum gap apart, so the ruler is easy to read.
    val span = ((widthPx / (minGapPx * 2f)).toLong().coerceAtLeast(4L)) * SEEK_TICK_MS
    val half = span / 2
    val start = (atMs - half).coerceIn(0L, (durationMs - span).coerceAtLeast(0L))
    return start..(start + span).coerceAtMost(durationMs)
}

/** How much the finger's sideways movement counts, by how far it was lifted above the bar. */
internal fun fineScrubFactor(heightAboveBarPx: Float, bandPx: Float): Float = when {
    bandPx <= 0f || heightAboveBarPx < bandPx -> 1f
    heightAboveBarPx < bandPx * 2f -> 0.25f
    else -> 0.1f
}

/** "x1/4" and the like, shown while fine scrubbing; empty at full speed. */
internal fun fineScrubLabel(factor: Float): String = when (factor) {
    0.25f -> "Fine x1/4"
    0.1f -> "Fine x1/10"
    else -> ""
}

/**
 * Whether a press at [x] grabs the playhead at [handleX]: anywhere within half of [hitWidthPx]
 * of it. A grab keeps the gap between finger and stem, so the playhead never jumps on touch.
 */
internal fun grabsHandle(x: Float, handleX: Float, hitWidthPx: Float): Boolean = abs(x - handleX) <= hitWidthPx / 2f

/** The time at [x] on a track from [trackStart] over [trackWidth], within [startMs, endMs]. */
internal fun timeAt(x: Float, trackStart: Float, trackWidth: Float, startMs: Long, endMs: Long): Long {
    if (trackWidth <= 0f || endMs <= startMs) return startMs
    val fraction = ((x - trackStart) / trackWidth).coerceIn(0f, 1f)
    return startMs + (fraction * (endMs - startMs)).toLong()
}

/** Where [timeMs] sits on a track from [trackStart] over [trackWidth], within [startMs, endMs]. */
internal fun xAt(timeMs: Long, trackStart: Float, trackWidth: Float, startMs: Long, endMs: Long): Float {
    if (endMs <= startMs) return trackStart
    return trackStart + (timeMs - startMs).toFloat() / (endMs - startMs) * trackWidth
}

/** 0:12.480: the time with milliseconds, for precise previews. */
internal fun formatPreciseTime(ms: Long): String =
    formatPlaybackTime(ms) + String.format(Locale.US, ".%03d", (ms.coerceAtLeast(0L) % 1000))

/** "+0:04" or "-1:10": how far a drag has moved from where it started. */
internal fun signedDelta(deltaMs: Long): String = (if (deltaMs < 0) "-" else "+") + formatPlaybackTime(abs(deltaMs))

/** How often a live drag (seek bar scrub or picture swipe) asks the decoder for a nearby keyframe. */
internal const val LIVE_SEEK_THROTTLE_MS = 120L

/**
 * Throttles live preview seeks while a finger drags across the seek bar or the picture so both
 * paths seek every 100 to 150 ms with nearest keyframes, then finish with one exact seek on
 * finger-up (or restore the starting position if the drag is cancelled).
 */
internal class LiveSeekController(
    private val throttleMs: Long = LIVE_SEEK_THROTTLE_MS,
    private val now: () -> Long,
) {
    var active: Boolean = false
        private set
    var originMs: Long? = null
        private set
    private var lastSeekAtMs: Long? = null
    private var lastTargetMs: Long? = null
    private var previewed: Boolean = false

    fun begin(startMs: Long) {
        active = true
        originMs = startMs
        lastSeekAtMs = null
        lastTargetMs = null
        previewed = false
    }

    /** Returns true when a throttled CLOSEST_SYNC preview seek should run for [targetMs]. */
    fun shouldPreview(targetMs: Long): Boolean {
        if (!active) return false
        val origin = originMs
        if (!previewed && origin != null && targetMs == origin) return false
        if (lastTargetMs == targetMs) return false
        val current = now()
        val last = lastSeekAtMs
        if (last != null && current - last < throttleMs) return false
        lastSeekAtMs = current
        lastTargetMs = targetMs
        previewed = true
        return true
    }

    /** Ends a drag on finger-up and returns the target for the single exact seek. */
    fun finish(targetMs: Long): Long {
        active = false
        originMs = null
        lastSeekAtMs = null
        lastTargetMs = null
        previewed = false
        return targetMs
    }

    /**
     * Ends a cancelled drag. Returns the starting position to restore exactly only if a live
     * preview seek already moved the player during the drag; otherwise null.
     */
    fun cancel(): Long? {
        val restore = if (previewed) originMs else null
        active = false
        originMs = null
        lastSeekAtMs = null
        lastTargetMs = null
        previewed = false
        return restore
    }
}

/**
 * DriveLift's video seek bar (owner, 20 December 2026): a continuous track with played, loaded and
 * unplayed parts, marks every five seconds (taller every 30), and an upright I playhead in a wide
 * touch area instead of a round thumb.
 *
 * - A press near the playhead grabs it without moving it; a press elsewhere on the track jumps
 *   there. Dragging previews nearby keyframes while showing the target time and how far it moved;
 *   lifting performs one exact seek.
 * - Lifting the finger above the bar while dragging slows the drag to a quarter, then a tenth,
 *   with the rate shown, and the target never jumps when the rate changes.
 * - On a video too long for five-second marks on the full track, the track shows a coarser step
 *   and a magnified ruler with every five-second mark appears above it while dragging.
 * - The screen reader's Set progress, increment and decrement still work, so nothing needs a drag.
 */
@Composable
internal fun VideoSeekBar(
    position: Long,
    duration: Long,
    bufferedShare: Float?,
    onScrubbingChange: (Boolean) -> Unit,
    onPreview: (Long) -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    /** Called when a drag ends without lifting (cancelled or disposed), so a live preview can roll back. */
    onSeekCancel: () -> Unit = {},
    /** Bookmarked moments, drawn as small squares above the track. */
    marks: List<Long> = emptyList(),
    /** The running loop (A-B or Review), drawn as a band with its two ends. */
    loop: LoopRange? = null,
) {
    val density = LocalDensity.current
    val loopColor = MaterialTheme.colorScheme.tertiary
    val hitWidthPx = with(density) { Tokens.TouchTarget.toPx() }
    val minGapPx = with(density) { Tokens.SeekTickMinGap.toPx() }
    val bandPx = with(density) { Tokens.SeekFineBand.toPx() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var dragging by remember { mutableStateOf(false) }
    var dragTarget by remember { mutableLongStateOf(0L) }
    var dragStart by remember { mutableLongStateOf(0L) }
    var factor by remember { mutableFloatStateOf(1f) }
    val known = duration > 0L
    val shown = if (dragging) dragTarget else position.coerceIn(0L, duration.coerceAtLeast(0L))
    val currentPosition by rememberUpdatedState(position)
    val currentDuration by rememberUpdatedState(duration)
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnSeekCancel by rememberUpdatedState(onSeekCancel)
    val currentOnScrub by rememberUpdatedState(onScrubbingChange)
    val currentOnPreview by rememberUpdatedState(onPreview)
    val played = MaterialTheme.colorScheme.primary
    val loaded = MaterialTheme.colorScheme.outline
    val empty = MaterialTheme.colorScheme.secondaryContainer
    val tickColor = MaterialTheme.colorScheme.onSurfaceVariant
    val handleColor = MaterialTheme.colorScheme.onSurface
    val ruler = if (dragging) localRulerWindow(dragTarget, duration, size.width.toFloat() - hitWidthPx, minGapPx) else null

    Column(modifier.fillMaxWidth()) {
        // While dragging: the target time, how far it moved and the fine rate, and on a long video
        // the magnified ruler, above the bar. They take room in the panel only while the finger is
        // down; the panel grows upward, so the bar stays under the finger, and nothing is clipped.
        if (dragging) {
            Column(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth()) {
                    run {
                val trackStart = hitWidthPx / 2f
                val x = xAt(dragTarget, trackStart, size.width - hitWidthPx, 0L, duration.coerceAtLeast(1L))
                val label = listOf(
                    if (factor < 1f) formatPreciseTime(dragTarget) else formatPlaybackTime(dragTarget),
                    signedDelta(dragTarget - dragStart),
                    fineScrubLabel(factor),
                ).filter { it.isNotEmpty() }.joinToString("  ")
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .offset { IntOffset((x - with(density) { Tokens.Header.toPx() } * 2f).roundToInt().coerceIn(0, (size.width - 1).coerceAtLeast(0)), 0) }
                        .background(GlassPalette.Well, Tokens.PillShape)
                        .padding(horizontal = Tokens.Small, vertical = Tokens.Tiny)
                        .testTag("video-seek-preview"),
                )
                    }
                }
                if (ruler != null) {
            // Magnified ruler: every five-second mark around the target, with the playhead on it.
            Canvas(Modifier.fillMaxWidth().height(Tokens.TouchTarget).testTag("video-seek-ruler")) {
                val trackStart = hitWidthPx / 2f
                val width = this.size.width - hitWidthPx
                drawTrack(trackStart, width, played = 0f, loaded = null, empty = empty, playedColor = played, loadedColor = loaded)
                fiveSecondTicks(ruler.first - 1, ruler.last + 1).filter { it in ruler }.forEach { t ->
                    drawTick(xAt(t, trackStart, width, ruler.first, ruler.last), major = t % SEEK_MAJOR_TICK_MS == 0L, color = tickColor)
                }
                drawHandle(xAt(dragTarget, trackStart, width, ruler.first, ruler.last), held = true, color = handleColor)
            }
        }
            }
        }
        Box(Modifier.fillMaxWidth()) {
        // The loaded amount, spoken on its own as before (the track draws it).
        if (bufferedShare != null) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .size(Tokens.Hairline)
                    .testTag("video-buffered")
                    .semantics { contentDescription = bufferedDescription(bufferedShare) },
            )
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(Tokens.TouchTarget)
                .clipToBounds()
                .onSizeChanged { size = it }
                .testTag("video-scrubber")
                .semantics {
                    contentDescription = "Seek"
                    stateDescription = "${formatPlaybackTime(shown)} of ${formatPlaybackTime(duration.coerceAtLeast(0L))}" +
                        (bufferedShare?.let { ", ${bufferedDescription(it).replaceFirstChar { c -> c.lowercase() }}" } ?: "")
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        if (known) (shown.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                        0f..1f,
                    )
                    if (known) {
                        setProgress { fraction ->
                            currentOnSeek((fraction.coerceIn(0f, 1f) * currentDuration).toLong())
                            true
                        }
                    }
                }
                .pointerInput(known) {
                    if (!known) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val trackStart = hitWidthPx / 2f
                        val width = size.width - hitWidthPx
                        val total = currentDuration.coerceAtLeast(1L)
                        val now = currentPosition.coerceIn(0L, total)
                        val handleX = xAt(now, trackStart, width, 0L, total)
                        // A press near the playhead keeps it where it is; elsewhere it jumps to the finger.
                        var anchorTime = if (grabsHandle(down.position.x, handleX, hitWidthPx)) now else timeAt(down.position.x, trackStart, width, 0L, total)
                        var anchorX = down.position.x
                        dragStart = now
                        dragTarget = anchorTime
                        factor = 1f
                        dragging = true
                        currentOnScrub(true)
                        currentOnPreview(anchorTime)
                        down.consume()
                        var cancelled = true
                        try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null) break
                            if (!change.pressed) {
                                // A lift someone else already handled (Android cancelling the touch) is
                                // not a release: the drag ends without seeking.
                                cancelled = change.isConsumed
                                break
                            }
                            // Re-anchored whenever the rate changes, so the target never jumps.
                            val nextFactor = fineScrubFactor(-change.position.y, bandPx)
                            if (nextFactor != factor) {
                                anchorTime = dragTarget
                                anchorX = change.position.x
                                factor = nextFactor
                            }
                            val movedMs = ((change.position.x - anchorX) / width.coerceAtLeast(1f) * total * factor).toLong()
                            dragTarget = (anchorTime + movedMs).coerceIn(0L, total)
                            currentOnPreview(dragTarget)
                            if (change.positionChange() != Offset.Zero) change.consume()
                        }
                        } finally {
                            dragging = false
                            // A cancelled drag (the bar left the screen, another touch took over) leaves
                            // the video where it was; a lift performs one exact seek before unlocking ticks.
                            if (!cancelled) currentOnSeek(dragTarget) else currentOnSeekCancel()
                            currentOnScrub(false)
                        }
                    }
                },
        ) {
            val trackStart = hitWidthPx / 2f
            val width = this.size.width - hitWidthPx
            val total = duration.coerceAtLeast(0L)
            val playedShare = if (known) (shown.toFloat() / total).coerceIn(0f, 1f) else 0f
            drawTrack(trackStart, width, playedShare, bufferedShare, empty, played, loaded)
            if (known && loop != null) {
                val l = xAt(loop.startMs.coerceIn(0L, total), trackStart, width, 0L, total)
                val r = xAt(loop.endMs.coerceIn(0L, total), trackStart, width, 0L, total)
                val h = Tokens.SeekTrack.toPx()
                drawRect(loopColor.copy(alpha = 0.45f), Offset(l, this.size.height / 2f - h), Size((r - l).coerceAtLeast(0f), h * 2f))
                drawTick(l, major = true, color = loopColor)
                drawTick(r, major = true, color = loopColor)
            }
            if (known) {
                val markSize = Tokens.Tiny.toPx() * 1.5f
                marks.filter { it in 0L..total }.forEach { m ->
                    val x = xAt(m, trackStart, width, 0L, total)
                    drawRect(loopColor, Offset(x - markSize / 2f, this.size.height / 2f - Tokens.SeekTickMajor.toPx() / 2f - markSize), Size(markSize, markSize))
                }
            }
            if (known) {
                val step = overviewTickStepMs(total, width, minGapPx)
                fiveSecondTicks(0L, total, step).forEach { t ->
                    drawTick(xAt(t, trackStart, width, 0L, total), major = t % SEEK_MAJOR_TICK_MS == 0L, color = tickColor)
                }
            }
            drawHandle(trackStart + playedShare * width, held = dragging, color = handleColor)
        }
        }

    }
}

private fun DrawScope.drawTrack(
    trackStart: Float,
    width: Float,
    played: Float,
    loaded: Float?,
    empty: Color,
    playedColor: Color,
    loadedColor: Color,
) {
    val h = Tokens.SeekTrack.toPx()
    val top = size.height / 2f - h / 2f
    val radius = CornerRadius(h / 2f, h / 2f)
    drawRoundRect(empty, Offset(trackStart, top), Size(width, h), radius)
    if (loaded != null) drawRoundRect(loadedColor, Offset(trackStart, top), Size(width * loaded.coerceIn(0f, 1f), h), radius)
    drawRoundRect(playedColor, Offset(trackStart, top), Size(width * played.coerceIn(0f, 1f), h), radius)
}

private fun DrawScope.drawTick(x: Float, major: Boolean, color: Color) {
    val h = (if (major) Tokens.SeekTickMajor else Tokens.SeekTick).toPx()
    val w = Tokens.SeekTickWidth.toPx()
    drawRect(color, Offset(x - w / 2f, size.height / 2f - h / 2f), Size(w, h))
}

/** The I playhead: a stem with a short flat cap at each end, a little taller while held. */
private fun DrawScope.drawHandle(x: Float, held: Boolean, color: Color) {
    val h = (if (held) Tokens.SeekHandleHeldHeight else Tokens.SeekHandleHeight).toPx()
    val stem = Tokens.SeekStem.toPx()
    val cap = Tokens.SeekCap.toPx()
    val capH = Tokens.SeekCapThickness.toPx()
    val top = size.height / 2f - h / 2f
    drawRect(color, Offset(x - stem / 2f, top), Size(stem, h))
    drawRect(color, Offset(x - cap / 2f, top), Size(cap, capH))
    drawRect(color, Offset(x - cap / 2f, top + h - capH), Size(cap, capH))
}
