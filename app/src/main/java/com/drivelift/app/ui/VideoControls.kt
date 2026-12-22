package com.drivelift.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.VerticalAlignBottom
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.zIndex
import java.util.Locale

/**
 * The Speed group shows two buttons, 0.5x and 1x (owner, issue #14, PR #62: "0.5x ==> 1x, two
 * options only" and "when I tap 1x it should increase to 1.5x eventually 2x"). 0.5x is its own
 * button. The second button steps through [STEPPED_SPEEDS], one step per tap.
 */
internal const val SLOW_SPEED = 0.5f

/** The speeds the second Speed button steps through, in order. */
internal val STEPPED_SPEEDS = listOf(1f, 1.5f, 2f)

/**
 * The slow speeds behind the 0.5x button (owner, 20 December 2026: "0.5x should have more options
 * from very least"). A tap on 0.5x still sets 0.5x at once; a tap while already slow lists these.
 */
internal val SLOW_SPEEDS = listOf(0.1f, 0.2f, 0.25f, 0.5f, 0.75f)

/** Every speed the Playback speed list offers, slowest first (Media3 plays 0.1x to 8x). */
internal val ALL_SPEEDS = SLOW_SPEEDS + listOf(1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)

/** What the 0.5x button shows: the slow speed playing now, else 0.5x. */
internal fun slowSpeedShown(current: Float): Float = if (current < 1f) current else SLOW_SPEED

/** Spoken description of the 0.5x button: what a tap does now. */
internal fun slowSpeedDescription(current: Float): String =
    if (current < 1f) "Speed ${speedLabel(current)}, tap for slower speeds" else "Speed ${speedLabel(SLOW_SPEED)}"

/** What the second Speed button shows: the speed playing now when it is 1x or faster, else 1x. */
internal fun steppedSpeedShown(current: Float): Float = if (current >= 1f) current else STEPPED_SPEEDS.first()

/**
 * Where a tap on the second Speed button goes: 1x to 1.5x to 2x. The owner did not say what comes
 * after 2x, so it goes back to 1x (flagged in PR #62). From 0.5x the first tap goes to 1x.
 */
internal fun nextSteppedSpeed(current: Float): Float {
    val i = STEPPED_SPEEDS.indexOf(current)
    return if (i < 0) STEPPED_SPEEDS.first() else STEPPED_SPEEDS[(i + 1) % STEPPED_SPEEDS.size]
}

/** Spoken description of the second Speed button: its speed and where the next tap goes. */
internal fun steppedSpeedDescription(current: Float): String =
    "Speed ${speedLabel(steppedSpeedShown(current))}, tap for ${speedLabel(nextSteppedSpeed(current))}"

/** The Skip time setting runs from 1 to 60 seconds and starts at 10. */
internal const val MIN_SKIP_SECONDS = 1
internal const val MAX_SKIP_SECONDS = 60
internal const val DEFAULT_SKIP_SECONDS = 10

internal fun clampSkipSeconds(seconds: Int): Int = seconds.coerceIn(MIN_SKIP_SECONDS, MAX_SKIP_SECONDS)

/** The default skip, in milliseconds. */
internal const val SKIP_MS = DEFAULT_SKIP_SECONDS * 1000L

/** How far a skip button jumps, in milliseconds, for the chosen Skip time. */
internal fun skipMs(seconds: Int): Long = clampSkipSeconds(seconds) * 1000L

/** Spoken description of a skip button: "Back 10 seconds", "Forward 1 second". */
internal fun skipDescription(forward: Boolean, seconds: Int): String {
    val s = clampSkipSeconds(seconds)
    return (if (forward) "Forward " else "Back ") + s + if (s == 1) " second" else " seconds"
}

/** Speed while the forward frame-step button is held, and the feel of holding the back one. */
internal const val HOLD_SPEED = 0.2f

/**
 * The pause between steps while the back frame-step button is held: one frame's length at
 * [HOLD_SPEED], kept inside the Motion limits. True reverse playback is not possible on most
 * phones, so holding back repeats single-frame steps.
 */
internal fun holdStepIntervalMs(frameRate: Float): Long {
    val fps = if (frameRate > 0f) frameRate else DEFAULT_FRAME_RATE
    return Math.round(1000.0 / (fps * HOLD_SPEED)).coerceIn(
        Tokens.Motion.VIDEO_HOLD_STEP_MIN.toLong(),
        Tokens.Motion.VIDEO_HOLD_STEP_MAX.toLong(),
    )
}

/**
 * The orientation Rotate asks for: landscape from portrait, portrait from landscape. The sensor
 * variants let the phone still flip within that orientation (either landscape side).
 */
internal fun rotatedOrientation(landscapeNow: Boolean): Int =
    if (landscapeNow) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

internal fun speedLabel(speed: Float): String =
    if (speed % 1f == 0f) "${speed.toInt()}x" else String.format(Locale.US, "%sx", speed.toString().trimEnd('0'))

/** 0:07, 4:05, 1:02:09. */
internal fun formatPlaybackTime(ms: Long): String {
    val total = (ms.coerceAtLeast(0) / 1000)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
}

/** The file always plays as the untouched original; this says what that is. */
internal fun qualityLabel(width: Int, height: Int, frameRate: Float): String {
    if (width <= 0 || height <= 0) return "Original quality"
    val fps = if (frameRate > 0f) "  ·  ${Math.round(frameRate)}\u00A0fps" else ""
    return "Original  ·  ${width}x$height$fps"
}

/** Frames per second assumed when the video does not say. */
internal const val DEFAULT_FRAME_RATE = 30f

/**
 * Where one frame forward or back lands, clamped to the video. The frame on screen is worked out
 * from the position (see [frameIndexAt]), the neighbouring frame number is taken, and the seek
 * goes to that frame's timestamp rounded down. Media3 skips frames earlier than the seek
 * position, so seeking at or just before the timestamp shows exactly that frame; working from
 * frame numbers means repeated steps never drift.
 *
 * [afterSeek] says whether the position is a seek target the player just went to (scrub, skip or
 * an earlier step) rather than where ordinary playback was paused.
 */
internal fun frameStepTarget(
    position: Long,
    duration: Long,
    frameRate: Float,
    forward: Boolean,
    afterSeek: Boolean = true,
): Long {
    val fps = (if (frameRate > 0f) frameRate else DEFAULT_FRAME_RATE).toDouble()
    // Frames exist only before the end: a 2000 ms clip at 2 fps has frames 0 to 3 (0 to 1500 ms).
    val lastFrame = if (duration > 0) (Math.ceil(duration * fps / 1000.0 - FRAME_EPSILON).toLong() - 1).coerceAtLeast(0) else Long.MAX_VALUE
    val frame = frameIndexAt(position, fps, afterSeek).coerceAtMost(lastFrame)
    val next = (if (forward) frame + 1 else frame - 1).coerceIn(0, lastFrame)
    val target = Math.floor(next * 1000.0 / fps).toLong()
    return if (duration > 0) target.coerceAtMost(duration) else target
}

/**
 * The frame on screen at [position] ms.
 * - After a seek, Media3 shows the first frame whose timestamp is at or after the seek position,
 *   so this rounds up: 1001 ms at 60 fps shows frame 61, and an earlier step target (a frame
 *   timestamp rounded down by under 1 ms) maps back to its own frame at any rate below 1000 fps.
 * - After ordinary playback is paused, Media3 keeps showing the last frame it released, the one
 *   at or before the position, so this rounds down: 1250 ms at 2 fps shows the 1000 ms frame.
 */
internal fun frameIndexAt(position: Long, fps: Double, afterSeek: Boolean = true): Long {
    val exact = position.coerceAtLeast(0) * fps / 1000.0
    return if (afterSeek) Math.ceil(exact - FRAME_EPSILON).toLong() else Math.floor(exact + FRAME_EPSILON).toLong()
}

private const val FRAME_EPSILON = 1e-9

/**
 * Keeps frame steps bounded, in order and honestly measured.
 *
 * - At most one step seek runs at a time. Taps made while it runs only move the pending target,
 *   counted from the newest target, so rapid taps add up to the right frame and no tap starts its
 *   own network or decode job.
 * - A step is complete only when a frame whose own presentation time belongs to that step's
 *   target is rendered ([rendered] with the frame's timestamp, see [matches]). A late frame from
 *   an older seek carries the older timestamp, does not match and is ignored, so it can never
 *   release a newer request.
 * - When that frame also satisfies the waiting request (taps that came back to the same frame),
 *   the waiting request is complete too and no redundant seek is made: a seek to the position
 *   already shown would draw no new frame and only wait for the timeout.
 * - [timedOut] is separate recovery for a seek that never shows a frame. It acts only for the
 *   generation it was started for; any later request, [clear] or completion makes it a no-op.
 * - Each request keeps the time of its first and last tap, so the log reports how long that
 *   request's own taps waited for its frame, and says when a request was superseded or timed out.
 */
internal class StepController(
    private val now: () -> Long,
    /** Starts the seek for [target]; [generation] identifies the request for its timeout. */
    private val issue: (target: Long, generation: Int) -> Unit,
    /** The nominal duration of one frame, in milliseconds. */
    private val frameDurationMs: () -> Double,
    private val log: (String) -> Unit = {},
) {
    private class Request(val target: Long, val firstTapAt: Long, val lastTapAt: Long, val taps: Int) {
        var generation = 0
        var issuedAt = 0L
    }

    private var generation = 0
    private var inFlight: Request? = null
    private var pending: Request? = null

    /** The newest step target asked for, or null when no step is running or waiting. */
    val latest: Long? get() = (pending ?: inFlight)?.target

    /** The target still waiting behind the running seek, if any. */
    val pendingTarget: Long? get() = pending?.target

    /** The generation of the running seek, or null. */
    val inFlightGeneration: Int? get() = inFlight?.generation

    /** A tap asked for [target]. Seeks now if nothing runs, otherwise replaces the pending target. */
    fun tap(target: Long) {
        val t = now()
        val waiting = pending
        if (inFlight == null) {
            start(Request(target, t, t, 1))
        } else {
            // Coalesced: the request keeps the time of its first tap, since that tap waits longest.
            pending = Request(target, waiting?.firstTapAt ?: t, t, (waiting?.taps ?: 0) + 1)
        }
    }

    /**
     * Whether a frame presented at [frameMs] is the frame a seek to [target] shows. The player
     * shows the first frame at or after the target; a variable-rate file can place it a little
     * late, so up to three quarters of a nominal frame is accepted. The neighbouring frame is a
     * whole frame away and never matches, which is what keeps a stale frame from passing.
     */
    fun matches(frameMs: Long, target: Long): Boolean =
        frameMs >= target - 1 && frameMs <= target + (frameDurationMs() * 0.75).toLong()

    /** The player rendered a frame whose presentation time is [frameMs]. */
    fun rendered(frameMs: Long) {
        val running = inFlight ?: return
        if (!matches(frameMs, running.target)) return
        val t = now()
        logShown(running, t)
        inFlight = null
        val waiting = pending
        if (waiting != null && matches(frameMs, waiting.target)) {
            // The taps came back to the frame on screen: done, without seeking to it again.
            pending = null
            waiting.generation = ++generation
            waiting.issuedAt = t
            logShown(waiting, t)
            return
        }
        startPending()
    }

    private fun logShown(request: Request, t: Long) = log(
        "step to ${request.target} ms (gen ${request.generation}, ${request.taps} taps): frame shown " +
            "${t - request.firstTapAt} ms after its first tap, ${t - request.lastTapAt} ms after its last, " +
            "${t - request.issuedAt} ms after the seek started",
    )

    /** The seek for [forGeneration] has shown no frame in time; stop it holding back the next step. */
    fun timedOut(forGeneration: Int) {
        val running = inFlight ?: return
        if (running.generation != forGeneration) return
        log("step to ${running.target} ms (gen ${running.generation}) timed out after ${now() - running.issuedAt} ms without a frame")
        inFlight = null
        startPending()
    }

    /** Another seek (scrub, skip, play) replaces any step still running or waiting. */
    fun clear() {
        inFlight?.let { log("step to ${it.target} ms (gen ${it.generation}) superseded before its frame was shown") }
        pending?.let { log("waiting step to ${it.target} ms superseded before it started") }
        inFlight = null
        pending = null
        generation++
    }

    private fun startPending() {
        val next = pending ?: return
        pending = null
        start(next)
    }

    private fun start(request: Request) {
        request.generation = ++generation
        request.issuedAt = now()
        inFlight = request
        issue(request.target, request.generation)
    }
}

internal fun skipTarget(position: Long, duration: Long, deltaMs: Long): Long {
    val target = (position + deltaMs).coerceAtLeast(0)
    return if (duration > 0) target.coerceAtMost(duration) else target
}

/**
 * How far the buffered (downloaded) part of the video reaches, as a fraction of the whole video,
 * for the seek bar. Null when the duration is unknown, so no buffered bar is drawn. The result is
 * never behind [position] (what is playing is by definition loaded) and never past the end.
 */
internal fun bufferedFraction(buffered: Long, position: Long, duration: Long): Float? {
    if (duration <= 0) return null
    val played = position.coerceIn(0L, duration)
    return buffered.coerceIn(played, duration).toFloat() / duration
}

/** The buffered amount as a whole percent of the video, for the screen reader. */
internal fun bufferedPercent(fraction: Float): Int = Math.round(fraction * 100f).coerceIn(0, 100)

internal fun bufferedDescription(fraction: Float): String = "Buffered ${bufferedPercent(fraction)} percent"

/** What the controls show. Positions are in milliseconds. */
internal data class VideoUiState(
    val playing: Boolean,
    val position: Long,
    val duration: Long,
    val speed: Float,
    val quality: String,
    val capturing: Boolean = false,
    /** The picture is zoomed in; tapping Fit brings it back to the whole frame. */
    val zoomed: Boolean = false,
    /** True when the video fills the viewport edge-to-edge (center crop), false when fitted. */
    val fillMode: Boolean = false,
    /** How far the player has loaded ahead, in milliseconds. Drawn on the seek bar. */
    val buffered: Long = 0L,
)

/**
 * DriveLift's custom player controls on a unified glass panel: original quality metadata, a clean
 * icon-only utility transport bar (no 'Speed', 'Step', or 'Picture' text labels) including a
 * Fit/Fill aspect-ratio toggle, an [isSeeking]-locked scrubber that never fights playback ticks,
 * and centered -10s / Play-Pause / +10s playback controls. Every button enforces a 48 dp minimum
 * touch target with ripple and haptic feedback, isolated above the tap-to-hide overlay.
 */
@OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)
@Composable
internal fun VideoControls(
    state: VideoUiState,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    /** The speed the user picked from the speed toggle pills. */
    onSpeed: (Float) -> Unit,
    onCapture: () -> Unit,
    modifier: Modifier = Modifier,
    /** Direct relative skip (e.g. -10s / +10s); falls back to [onSeek] when null. */
    onSkip: ((Long) -> Unit)? = null,
    /** True while the video is full screen (system bars hidden). The corners button shows the change. */
    fullScreen: Boolean = true,
    /** Switches the video between full screen and normal view. */
    onToggleFullScreen: () -> Unit = {},
    /** Turns the screen between portrait and landscape. */
    onRotate: () -> Unit = {},
    /** The video picture's quarter turns clockwise so far (0 to 3), for the Turn control. */
    turns: Int = 0,
    /** Turns the video picture 90 degrees clockwise. */
    onTurn: () -> Unit = {},
    /** True while a finger is dragging/tapping the scrubber, false when it lifts. */
    onScrubbingChange: (Boolean) -> Unit = {},
    /** Target position while dragging the scrubber, for throttled live preview seeks. */
    onPreview: (Long) -> Unit = {},
    /** Called when a scrubber drag is cancelled before lifting. */
    onSeekCancel: () -> Unit = {},
    /** About one frame back (false) or forward (true). The player pauses first if it is playing. */
    onStepFrame: (Boolean) -> Unit = {},
    /** File name and size, shown before the quality on the info line. Empty shows quality only. */
    infoLine: String = "",
    /** Actions behind the More (three dots) button. An empty list hides the button. */
    menuItems: List<VideoMenuItem> = emptyList(),
    /** True while the More menu is open, so the controls stay up until it closes. */
    onMenuOpenChange: (Boolean) -> Unit = {},
    /** Fit / Fill, first in the More menu. Null leaves it out of the menu. */
    onToggleFitFill: (() -> Unit)? = null,
    /**
     * A frame-step button was pressed and held (true) or let go (false). Forward plays at
     * [HOLD_SPEED] while held; back repeats single-frame steps. A single tap still calls
     * [onStepFrame] only.
     */
    onStepHold: (forward: Boolean, holding: Boolean) -> Unit = { _, _ -> },
    /** Seconds the skip back and forward buttons jump. */
    skipSeconds: Int = DEFAULT_SKIP_SECONDS,
    /** Changes the Skip time setting. Null leaves Skip time out of the More menu. */
    onSkipSecondsChange: ((Int) -> Unit)? = null,
    /** Pro (all controls) instead of Quick; see [ProTab]. */
    expanded: Boolean = false,
    onExpandedChange: (Boolean) -> Unit = {},
    proTab: ProTab = ProTab.PLAYBACK,
    onProTab: (ProTab) -> Unit = {},
    /**
     * The host's own Pro tools (Repeat, Reset zoom, gesture settings...). With none, there is no
     * Expand: a host that has not wired the levels keeps the compact panel only.
     */
    proActions: List<ProAction> = emptyList(),
    /** Bookmarks and the running loop, shown on the seek bar. */
    marks: List<Long> = emptyList(),
    loop: LoopRange? = null,
    /** Quick's shortcuts after the speed buttons, as Pro action tags; see VideoPins.kt. */
    pins: List<String> = DEFAULT_PINS,
    /** Saves a new choice of shortcuts. Null leaves Quick shortcuts out of Pro. */
    onPinsChange: ((List<String>) -> Unit)? = null,
    /** The compact floating strip instead of the full panel. */
    floating: Boolean = false,
    /** Switches between floating and docked. Null leaves Floating controls out of Pro. */
    onFloatingChange: ((Boolean) -> Unit)? = null,
    /** The floating strip's grip moved by this many pixels, and then was let go. */
    onGripDrag: (Offset) -> Unit = {},
    onGripRelease: () -> Unit = {},
    /** Puts shortcuts and the panel's place back as they first were. Null leaves it out of Pro. */
    onResetLayout: (() -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    // Which frame-step button is held right now: true forward, false back, null none.
    var holding by remember { mutableStateOf<Boolean?>(null) }
    var skipDialogOpen by remember { mutableStateOf(false) }
    // The speeds listed in the speed chooser while it is open, or null.
    var speedList by remember { mutableStateOf<List<Float>?>(null) }
    val skipChanged = onSkipSecondsChange
    val skipBy = skipMs(skipSeconds)
    // Explicit isSeeking lock prevents incoming position ticks from fighting finger drag/tap.
    var isSeeking by remember { mutableStateOf(false) }
    var seekPositionMs by remember { mutableLongStateOf(0L) }
    val shown = if (isSeeking) seekPositionMs else state.position
    val duration = state.duration.coerceAtLeast(0)
    // Never behind the finger or the playhead, so a seek past the loaded part still shows a bar.
    val bufferedShare = bufferedFraction(state.buffered, shown, duration)

    val fitFill = onToggleFitFill
    val openSkipTime: () -> Unit = {
        skipDialogOpen = true
        onMenuOpenChange(true)
    }
    val openAllSpeeds: () -> Unit = {
        speedList = ALL_SPEEDS
        onMenuOpenChange(true)
    }
    var goToTimeOpen by remember { mutableStateOf(false) }
    var pinsOpen by remember { mutableStateOf(false) }
    val fileInfo = listOf(infoLine, state.quality).filter { it.isNotBlank() }.joinToString("  ·  ")
    // Every action's permanent home in Pro; the host's own (Repeat, Reset zoom...) come first.
    val builtInPro = proActions + buildList {
        ALL_SPEEDS.forEach { s ->
            add(ProAction(ProTab.PLAYBACK, speedLabel(s), "video-pro-speed-${speedLabel(s)}", selected = s == state.speed) { onSpeed(s) })
        }
        if (skipChanged != null) add(ProAction(ProTab.PLAYBACK, "Skip time (${clampSkipSeconds(skipSeconds)} s)", "video-pro-skip-time", Icons.Outlined.Timer, onClick = openSkipTime))
        add(ProAction(ProTab.PRECISION, "Step back a frame", "video-pro-step-back", Icons.AutoMirrored.Outlined.KeyboardArrowLeft) { onStepFrame(false) })
        add(ProAction(ProTab.PRECISION, "Step forward a frame", "video-pro-step-forward", Icons.AutoMirrored.Outlined.KeyboardArrowRight) { onStepFrame(true) })
        add(ProAction(ProTab.PRECISION, "Go to time", "video-pro-go-to-time", Icons.Outlined.Timer, enabled = duration > 0) {
            goToTimeOpen = true
            onMenuOpenChange(true)
        })
        add(ProAction(ProTab.EDITING, "Save this frame", "video-pro-capture", Icons.Outlined.PhotoCamera, enabled = !state.capturing, onClick = onCapture))
        if (fitFill != null) add(ProAction(ProTab.DISPLAY, if (state.fillMode) "Fit the picture" else "Fill the screen", "video-pro-fit", Icons.Outlined.AspectRatio, onClick = fitFill))
        add(ProAction(ProTab.DISPLAY, if (fullScreen) "Exit full screen" else "Full screen", "video-pro-fullscreen", if (fullScreen) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen, onClick = onToggleFullScreen))
        add(ProAction(ProTab.DISPLAY, "Rotate the screen", "video-pro-rotate", Icons.Outlined.ScreenRotation, onClick = onRotate))
        add(ProAction(ProTab.DISPLAY, "Turn the picture", "video-pro-turn", Icons.Outlined.RotateRight, onClick = onTurn))
        menuItems.forEach { item -> add(ProAction(ProTab.FILE, item.label, "video-pro-${item.tag.removePrefix("video-menu-")}", item.icon, onClick = item.onClick)) }
        // Layout (stage 5): Quick shortcuts, the floating strip and Reset layout.
        if (onPinsChange != null) {
            add(ProAction(ProTab.UTILITIES, "Quick shortcuts", "video-pro-pins", Icons.Outlined.PushPin) {
                pinsOpen = true
                onMenuOpenChange(true)
            })
        }
        if (onFloatingChange != null) {
            add(ProAction(ProTab.UTILITIES, "Floating controls", "video-pro-float", Icons.Outlined.OpenWith) {
                onExpandedChange(false)
                onFloatingChange(true)
            })
        }
        if (onResetLayout != null) {
            add(ProAction(ProTab.UTILITIES, "Reset layout", "video-pro-reset-layout", Icons.Outlined.RestartAlt, onClick = onResetLayout))
        }
    }

    GlassPanel(
        modifier
            .then(if (floating) Modifier.widthIn(max = Tokens.VideoFloatMax) else Modifier.fillMaxWidth())
            .zIndex(2f)
            .pointerInput(Unit) {
                detectTapGestures { /* Isolate control bar surface from tap-to-hide overlay. */ }
            }
            .testTag("video-controls"),
    ) {
        Column(Modifier.padding(horizontal = Tokens.Gutter, vertical = Tokens.Small)) {
            if (floating) {
                FloatGripRow(onDrag = onGripDrag, onRelease = onGripRelease, onDock = { onFloatingChange?.invoke(false) })
            }
            if (!floating && (proActions.isNotEmpty() || expanded)) {
                VideoPanelHandle(expanded = expanded, onExpandedChange = onExpandedChange)
            }
            if (!expanded && !floating) {
                // Never cut short: it wraps instead (owner decision #32).
                Text(
                    fileInfo,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = Tokens.Tiny, bottom = Tokens.Small)
                        .testTag("video-quality"),
                )
                HorizontalDivider(thickness = Tokens.Hairline, color = GlassPalette.WellEdge)
                Spacer(Modifier.height(Tokens.Small))
            }
            // Elapsed, the I playhead on a track marked every five seconds, and remaining, on one row.
            if (!floating) Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                Text(
                    formatPlaybackTime(shown),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.testTag("video-elapsed"),
                )
                VideoSeekBar(
                    position = state.position,
                    duration = duration,
                    bufferedShare = bufferedShare,
                    onScrubbingChange = { active ->
                        if (active && !isSeeking) seekPositionMs = state.position
                        isSeeking = active
                        onScrubbingChange(active)
                    },
                    onPreview = { target ->
                        seekPositionMs = target
                        onPreview(target)
                    },
                    onSeek = { target -> onSeek(target) },
                    onSeekCancel = onSeekCancel,
                    modifier = Modifier.weight(1f),
                    marks = marks,
                    loop = loop,
                )
                Text(
                    "-" + formatPlaybackTime((duration - shown).coerceAtLeast(0L)),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Transport: frame back, skip back, Play/Pause, skip forward, frame forward.
            Row(
                Modifier.fillMaxWidth().padding(vertical = Tokens.Tiny).testTag("video-playback"),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StepWell(
                    forward = false,
                    icon = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                    description = "Step back about one frame",
                    tag = "video-step-back",
                    onStep = { onStepFrame(false) },
                    onHoldChange = { held ->
                        holding = if (held) false else null
                        onStepHold(false, held)
                    },
                )
                PlayerWell(
                    onClick = {
                        if (onSkip != null) onSkip(-skipBy)
                        else onSeek(skipTarget(shown, duration, -skipBy))
                    },
                    icon = if (skipSeconds == DEFAULT_SKIP_SECONDS) Icons.Outlined.Replay10 else Icons.Outlined.Replay,
                    description = skipDescription(false, skipSeconds),
                    tag = "video-skip-back",
                    badge = if (skipSeconds == DEFAULT_SKIP_SECONDS) null else clampSkipSeconds(skipSeconds).toString(),
                )
                // The one lead element on the player (rule 6): solid electric cyan disc.
                IconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onPlayPause()
                    },
                    modifier = Modifier.sizeIn(minWidth = Tokens.PlayerLead, minHeight = Tokens.PlayerLead),
                ) {
                    Box(
                        Modifier
                            .size(Tokens.PlayerLead)
                            .background(MaterialTheme.colorScheme.primary, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (state.playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            contentDescription = if (state.playing) "Pause" else "Play",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(Tokens.Header),
                        )
                    }
                }
                PlayerWell(
                    onClick = {
                        if (onSkip != null) onSkip(skipBy)
                        else onSeek(skipTarget(shown, duration, skipBy))
                    },
                    icon = if (skipSeconds == DEFAULT_SKIP_SECONDS) Icons.Outlined.Forward10 else Icons.Outlined.Replay,
                    description = skipDescription(true, skipSeconds),
                    tag = "video-skip-forward",
                    badge = if (skipSeconds == DEFAULT_SKIP_SECONDS) null else clampSkipSeconds(skipSeconds).toString(),
                    // The Replay arrow turned to point forward; the number stays upright.
                    iconMirrored = skipSeconds != DEFAULT_SKIP_SECONDS,
                )
                StepWell(
                    forward = true,
                    icon = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    description = "Step forward about one frame",
                    tag = "video-step-forward",
                    onStep = { onStepFrame(true) },
                    onHoldChange = { held ->
                        holding = if (held) true else null
                        onStepHold(true, held)
                    },
                )
            }
            // Shown only while a frame-step button is held.
            holding?.let { forward -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { HoldBadge(forward) } }
            if (floating) {
                // The strip carries the transport only; Dock brings back everything else.
            } else if (expanded) {
                VideoProPages(
                    tab = proTab,
                    onTab = onProTab,
                    actions = builtInPro,
                    fileInfo = fileInfo,
                    onCollapse = { onExpandedChange(false) },
                )
            } else {
                // Quick's shortcuts: both speed buttons, then picture and screen tools, More and Expand.
                FlowRow(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = Tokens.Tiny)
                        .testTag("video-toolbar"),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Small, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                ) {
                    // One tap sets 0.5x; a tap while already slow lists 0.1x to 0.75x.
                    SpeedChoice(
                        label = speedLabel(slowSpeedShown(state.speed)),
                        description = slowSpeedDescription(state.speed),
                        selected = state.speed < 1f,
                        tag = "video-speed-slow",
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (state.speed < 1f) {
                                speedList = SLOW_SPEEDS
                                onMenuOpenChange(true)
                            } else {
                                onSpeed(SLOW_SPEED)
                            }
                        },
                    )
                    SpeedChoice(
                        label = speedLabel(steppedSpeedShown(state.speed)),
                        description = steppedSpeedDescription(state.speed),
                        selected = state.speed >= 1f,
                        tag = "video-speed-step",
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSpeed(nextSteppedSpeed(state.speed))
                        },
                    )
                    // The four shortcut places (Quick shortcuts in Pro changes them).
                    pins.forEach { pin ->
                        when (pin) {
                            "video-pro-capture" -> PlayerWell(
                                onClick = onCapture,
                                icon = Icons.Outlined.PhotoCamera,
                                description = "Save this frame as a photo",
                                enabled = !state.capturing,
                            )
                            // The corners button: full screen on or off. Its icon shows what a tap does.
                            "video-pro-fullscreen" -> PlayerWell(
                                onClick = onToggleFullScreen,
                                icon = if (fullScreen) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                                description = if (fullScreen) "Exit full screen" else "Enter full screen",
                                tag = "video-fullscreen-toggle",
                            )
                            "video-pro-rotate" -> PlayerWell(
                                onClick = onRotate,
                                icon = Icons.Outlined.ScreenRotation,
                                description = "Rotate the screen",
                            )
                            "video-pro-turn" -> PlayerWell(
                                onClick = onTurn,
                                icon = Icons.Outlined.RotateRight,
                                description = turnDescription(turns),
                                iconRotation = quarterTurnDegrees(turns).toFloat(),
                            )
                            else -> builtInPro.firstOrNull { it.tag == pin }?.let { action ->
                                action.icon?.let { icon ->
                                    PlayerWell(
                                        onClick = action.onClick,
                                        icon = icon,
                                        description = action.label,
                                        enabled = action.enabled,
                                        active = action.selected,
                                        tag = "video-pin-${pin.removePrefix("video-pro-")}",
                                    )
                                }
                            }
                        }
                    }
                    val skipItem = if (skipChanged != null) {
                        listOf(VideoMenuItem("Skip time (${clampSkipSeconds(skipSeconds)} s)", "video-menu-skip", Icons.Outlined.Timer, openSkipTime))
                    } else {
                        emptyList()
                    }
                    val speedItem = VideoMenuItem("Playback speed (${speedLabel(state.speed)})", "video-menu-speed", Icons.Outlined.Speed, openAllSpeeds)
                    val allMenuItems = (if (fitFill != null) listOf(VideoMenuItem("Fit / Fill", "video-menu-fit", Icons.Outlined.AspectRatio, fitFill)) else emptyList()) + skipItem + speedItem + menuItems
                    VideoMoreMenu(items = allMenuItems, onOpenChange = onMenuOpenChange)
                    if (proActions.isNotEmpty()) {
                        PlayerWell(
                            onClick = { onExpandedChange(true) },
                            icon = Icons.Outlined.ExpandLess,
                            description = "All controls",
                            tag = "video-expand",
                        )
                    }
                }
            }
        }
    }
    if (pinsOpen && onPinsChange != null) {
        PinsDialog(
            choices = builtInPro.filter { it.icon != null },
            pins = pins,
            onChange = onPinsChange,
            onDismiss = {
                pinsOpen = false
                onMenuOpenChange(false)
            },
        )
    }
    if (goToTimeOpen) {
        GoToTimeDialog(
            duration = duration,
            onGo = { target ->
                onSeek(target)
                goToTimeOpen = false
                onMenuOpenChange(false)
            },
            onDismiss = {
                goToTimeOpen = false
                onMenuOpenChange(false)
            },
        )
    }
    speedList?.let { speeds ->
        SpeedListDialog(
            current = state.speed,
            speeds = speeds,
            onPick = { picked ->
                onSpeed(picked)
                speedList = null
                onMenuOpenChange(false)
            },
            onDismiss = {
                speedList = null
                onMenuOpenChange(false)
            },
        )
    }
    if (skipDialogOpen && skipChanged != null) {
        SkipTimeDialog(
            seconds = skipSeconds,
            onChange = skipChanged,
            onDismiss = {
                skipDialogOpen = false
                onMenuOpenChange(false)
            },
        )
    }
}

/**
 * The speed chooser: the slow speeds (from the 0.5x button) or every speed (from the More menu).
 * A dialog stays solid (design system rule 3); each speed is a 48 dp chip, the playing one marked.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SpeedListDialog(current: Float, speeds: List<Float>, onPick: (Float) -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (speeds.all { it < 1f }) "Slow speed" else "Playback speed") },
        text = {
            FlowRow(
                Modifier.testTag("video-speed-list"),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                verticalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                speeds.forEach { speed ->
                    SpeedChoice(
                        label = speedLabel(speed),
                        description = "Speed ${speedLabel(speed)}",
                        selected = speed == current,
                        tag = "video-speed-option-${speedLabel(speed)}",
                        onClick = { onPick(speed) },
                    )
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss, modifier = Modifier.testTag("video-speed-close")) { Text("Close") }
        },
    )
}

/** Go to time: type a time such as 1:15 or 75.5; it seeks there when it is inside the video. */
@Composable
private fun GoToTimeDialog(duration: Long, onGo: (Long) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val parsed = parsePlaybackTime(text)
    val valid = parsed != null && (duration <= 0 || parsed <= duration)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Go to time") },
        text = {
            Column(Modifier.testTag("video-go-to-time")) {
                Text(
                    "Minutes and seconds, such as 1:15 or 1:15.5. The video is ${formatPlaybackTime(duration)} long.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                androidx.compose.material3.OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    isError = text.isNotBlank() && !valid,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Ascii),
                    modifier = Modifier.fillMaxWidth().padding(top = Tokens.Small).testTag("video-go-to-time-field"),
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(
                onClick = { parsed?.let(onGo) },
                enabled = valid,
                modifier = Modifier.testTag("video-go-to-time-go"),
            ) { Text("Go") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The small "0.2x" pill shown while a frame-step button is held. */
@Composable
private fun HoldBadge(forward: Boolean) {
    val label = speedLabel(HOLD_SPEED)
    Box(
        Modifier
            .background(GlassPalette.Well, Tokens.PillShape)
            .border(Tokens.Hairline, MaterialTheme.colorScheme.primary, Tokens.PillShape)
            .padding(horizontal = Tokens.Small, vertical = Tokens.Tiny)
            .testTag("video-hold-badge")
            .semantics {
                contentDescription = if (forward) "Playing forward at $label" else "Stepping back, about $label"
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * Skip time: how many seconds the skip back and forward buttons (and a double tap) jump, 1 to 60.
 * A dialog stays solid (design system rule 3). The slider saves each step as it settles.
 */
@Composable
private fun SkipTimeDialog(seconds: Int, onChange: (Int) -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf(clampSkipSeconds(seconds).toFloat()) }
    val shownSeconds = Math.round(value)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Skip time") },
        text = {
            Column(Modifier.testTag("video-skip-dialog")) {
                Text(
                    "The skip back and forward buttons, and a double tap on the video, jump this far.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    if (shownSeconds == 1) "1 second" else "$shownSeconds seconds",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = Tokens.Medium).testTag("video-skip-value"),
                )
                Slider(
                    value = value,
                    onValueChange = { value = it },
                    onValueChangeFinished = { onChange(clampSkipSeconds(Math.round(value))) },
                    valueRange = MIN_SKIP_SECONDS.toFloat()..MAX_SKIP_SECONDS.toFloat(),
                    steps = MAX_SKIP_SECONDS - MIN_SKIP_SECONDS - 1,
                    modifier = Modifier
                        .testTag("video-skip-slider")
                        .semantics { contentDescription = "Skip time in seconds, 1 to 60" },
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(
                onClick = {
                    onChange(clampSkipSeconds(Math.round(value)))
                    onDismiss()
                },
                modifier = Modifier.testTag("video-skip-done"),
            ) { Text("Done") }
        },
    )
}

/**
 * A frame-step button. A tap steps one frame ([onStep]). Pressing and holding calls
 * [onHoldChange] with true, and with false when the finger lifts or the touch is cancelled, so
 * the player can play slowly (forward) or repeat steps (back) for exactly as long as the press.
 * Same look and 48 dp touch target as [PlayerWell].
 */
@Composable
private fun StepWell(
    forward: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    tag: String,
    onStep: () -> Unit,
    onHoldChange: (Boolean) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var held by remember { mutableStateOf(false) }
    val currentOnStep by androidx.compose.runtime.rememberUpdatedState(onStep)
    val currentOnHold by androidx.compose.runtime.rememberUpdatedState(onHoldChange)
    // The button leaving the screen mid-hold (controls hidden, player swapped) ends the hold at
    // once, even before the cancelled gesture gets to run its own cleanup (issue #29).
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            if (held) {
                held = false
                currentOnHold(false)
            }
        }
    }
    // A long press starts the hold; the press ending (lift or cancel) ends it. After a long
    // press detectTapGestures does not call onTap, so a hold never also counts as a step.
    Box(
        Modifier
            .sizeIn(minWidth = Tokens.TouchTarget, minHeight = Tokens.TouchTarget)
            .pointerInput(forward) {
                detectTapGestures(
                    onPress = {
                        // finally: the gesture is cancelled when the controls hide or the button leaves the
                        // screen mid-hold, and the hold must still end (speed, volume, reverse steps).
                        try {
                            tryAwaitRelease()
                        } finally {
                            if (held) {
                                held = false
                                currentOnHold(false)
                            }
                        }
                    },
                    onLongPress = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        held = true
                        currentOnHold(true)
                    },
                    onTap = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        currentOnStep()
                    },
                )
            }
            .testTag(tag)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                role = androidx.compose.ui.semantics.Role.Button
                onClick(label = description) { currentOnStep(); true }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(Tokens.PlayerWell)
                .background(GlassPalette.Well, CircleShape)
                .border(Tokens.Hairline, if (held) MaterialTheme.colorScheme.primary else GlassPalette.WellEdge, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = if (held) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
        }
    }
}

/**
 * The one control left over the video picture: a small close (X) button in the top corner, under
 * the status bar. The caller hides it together with the controls.
 *
 * [framed] is true while the video is out of full screen: the picture then sits in a rounded
 * frame ([videoStageFrame]), and the button is moved inside that frame, one [Tokens.Small] in from
 * its corner. Its whole 48 dp target is then past the frame's corner arc ([Tokens.PanelRadius]), so
 * it never overlaps the rounded corner, in portrait, landscape and at large font.
 */
@Composable
internal fun VideoFloatingClose(onClose: () -> Unit, modifier: Modifier = Modifier, framed: Boolean = false) {
    val insets = if (framed) {
        // Exactly the inset the frame uses, so the button follows the frame in every orientation.
        Modifier.windowInsetsPadding(WindowInsets.systemBars).padding(Tokens.Edge)
    } else {
        Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
    }
    Box(
        modifier
            .then(insets)
            .padding(Tokens.Small)
            .testTag("video-close"),
    ) {
        PlayerWell(onClick = onClose, icon = Icons.Outlined.Close, description = "Close viewer")
    }
}

/** One action in the video's More menu. [tag] is the test tag of its row. */
internal class VideoMenuItem(
    val label: String,
    val tag: String,
    /** Leading icon of the row. Its test tag is "[tag]-icon". */
    val icon: ImageVector,
    val onClick: () -> Unit,
)

/** The icon of the Favorites row: filled when the video is a favorite, outlined when it is not. */
internal fun favoriteMenuIcon(favorite: Boolean): ImageVector =
    if (favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder

/**
 * The More (three dots) button and its menu: Share, Favourite, Delete and Open in another app,
 * as supplied by the caller. Opening or closing the menu reports through [onOpenChange].
 */
@Composable
private fun VideoMoreMenu(items: List<VideoMenuItem>, onOpenChange: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    fun setOpen(value: Boolean) {
        open = value
        onOpenChange(value)
    }
    Box {
        PlayerWell(
            onClick = { setOpen(true) },
            icon = Icons.Outlined.MoreVert,
            description = "More video actions",
            tag = "video-more",
        )
        DropdownMenu(expanded = open, onDismissRequest = { setOpen(false) }) {
            items.forEach { item ->
                DropdownMenuItem(
                    text = { Text(item.label) },
                    leadingIcon = {
                        // Decorative: the row's own text names the action.
                        Icon(item.icon, contentDescription = null, modifier = Modifier.testTag(item.tag + "-icon"))
                    },
                    onClick = {
                        setOpen(false)
                        item.onClick()
                    },
                    modifier = Modifier.testTag(item.tag),
                )
            }
        }
    }
}

/**
 * One compact Speed toggle pill with full 48 dp touch target. Active speed uses primary cyan
 * outline and text so current speed is legible at a glance without competing with Play/Pause.
 */
@Composable
private fun SpeedChoice(label: String, description: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = Tokens.PillShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = GlassPalette.Well,
            contentColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(Tokens.Hairline, if (selected) MaterialTheme.colorScheme.primary else GlassPalette.WellEdge),
        contentPadding = PaddingValues(horizontal = Tokens.Small),
        modifier = Modifier
            .heightIn(min = Tokens.TouchTarget)
            .widthIn(min = Tokens.TouchTarget)
            .testTag(tag)
            .semantics {
                contentDescription = description
                this.selected = selected
                stateDescription = if (selected) "Selected" else "Not selected"
            },
    ) {
        Text(label, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

/**
 * A secondary icon-only transport action: a 44 dp flat well centered inside a 48 dp touch target
 * with Material ripple and immediate haptic feedback (rule 7).
 */
@Composable
private fun PlayerWell(
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    enabled: Boolean = true,
    active: Boolean = false,
    tag: String? = null,
    /** Degrees the icon is turned clockwise, for a well that shows a state (the Turn control). */
    iconRotation: Float = 0f,
    /** A short number drawn in the middle of the icon (the skip seconds). Null shows none. */
    badge: String? = null,
    /** Flips the icon left to right, so Replay points forward; a [badge] is not flipped. */
    iconMirrored: Boolean = false,
) {
    val haptics = LocalHapticFeedback.current
    val edgeColor = if (active) MaterialTheme.colorScheme.primary else GlassPalette.WellEdge
    val iconTint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    IconButton(
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        enabled = enabled,
        modifier = Modifier
            .sizeIn(minWidth = Tokens.TouchTarget, minHeight = Tokens.TouchTarget)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
    ) {
        Box(
            Modifier
                .size(Tokens.PlayerWell)
                .background(GlassPalette.Well, CircleShape)
                .border(Tokens.Hairline, edgeColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = description,
                tint = iconTint,
                modifier = Modifier.graphicsLayer(rotationZ = iconRotation, scaleX = if (iconMirrored) -1f else 1f),
            )
            if (badge != null) {
                Text(
                    badge,
                    // Decorative number inside the icon (the description carries it for speech), so
                    // it keeps one size when text is enlarged instead of spilling over the arrow.
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { Tokens.PlayerBadgeText.toSp() },
                    fontWeight = FontWeight.Bold,
                    color = iconTint,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
        }
    }
}

/** The floating strip's top row: the grip that alone moves it, and Dock. */
@Composable
private fun FloatGripRow(onDrag: (Offset) -> Unit, onRelease: () -> Unit, onDock: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .weight(1f)
                .sizeIn(minHeight = Tokens.TouchTarget)
                .testTag("video-float-grip")
                .semantics { contentDescription = "Move the controls. Drag to place them." }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragEnd = onRelease,
                        onDragCancel = onRelease,
                    ) { change, amount ->
                        change.consume()
                        onDrag(amount)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.DragHandle, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        PlayerWell(
            onClick = onDock,
            icon = Icons.Outlined.VerticalAlignBottom,
            description = "Dock the controls",
            tag = "video-float-dock",
        )
    }
}
