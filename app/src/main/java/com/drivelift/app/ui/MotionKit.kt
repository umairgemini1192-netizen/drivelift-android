package com.drivelift.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * The shared motion kit (owner request, 23 December 2026 PKT: "i want best of the best
 * animations"). Every moving part of the app comes from here, so motion looks the same on every
 * screen and every guard below holds everywhere. Rules are in DESIGN.md.
 */

/**
 * How much the app may move right now.
 *
 * FULL: everything plays. CALM: the phone is in battery saver or warm, so the endless loops
 * (shimmer sweep, liquid waves) hold still and only short, finite motion plays. STILL: the phone's
 * "Remove animations" setting is on: nothing moves, values change at once.
 */
enum class MotionLevel { FULL, CALM, STILL }

val LocalMotionLevel = compositionLocalOf { MotionLevel.FULL }

object MotionKit {
    /**
     * Entrances (count-up, sweep-in, a viewer growing from its tile) play on a phone. The JVM
     * screenshot tests freeze the clock and capture a few frames in, which would catch them half
     * way, so there they are off unless a frame-sheet test turns them on to record them.
     */
    var playEntrances: Boolean = Build.FINGERPRINT != "robolectric"

    /** A load shorter than this shows no loader at all, so a quick load never flashes one. */
    const val LOADER_DELAY_MS = 300L

    /** One turn of the loader's arc. */
    const val LOADER_TURN_MS = 1_100

    /** One pass of the shimmer's light, and how long it may run before it rests. */
    const val SHIMMER_PASS_MS = 1_400
    const val SHIMMER_MAX_MS = 8_000L

    /** Entrances: gauges, bars and charts drawing in, and figures counting up. */
    const val ENTRANCE_MS = 700

    /** The success tick: the circle, then the check drawing in, then a pause before it leaves. */
    const val TICK_DRAW_MS = 420
    const val TICK_HOLD_MS = 900L

    /** Press response: how far a tile sinks while held. */
    const val PRESS_SCALE = 0.965f

    /** Springs: a quick press, and the bottom bar's light settling under the new tab. */
    val pressSpring = spring<Float>(dampingRatio = 0.55f, stiffness = 700f)
    val settleSpring = spring<Float>(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)

    /** Thermal status at or above this counts as warm (Android's MODERATE). */
    const val WARM_THERMAL_STATUS = PowerManager.THERMAL_STATUS_MODERATE
}

/**
 * Works out [MotionLevel] from the phone: the animator scale, battery saver and heat. Battery
 * saver and heat are watched while the app is open, so the level follows them.
 */
@Composable
fun rememberMotionLevel(reducedMotion: Boolean): MotionLevel {
    val context = LocalContext.current
    val power = remember(context) { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    var saver by remember { mutableStateOf(power?.isPowerSaveMode == true) }
    var thermal by remember { mutableIntStateOf(runCatching { power?.currentThermalStatus }.getOrNull() ?: 0) }
    DisposableEffect(power) {
        if (power == null) return@DisposableEffect onDispose { }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                saver = power.isPowerSaveMode
            }
        }
        val listener = PowerManager.OnThermalStatusChangedListener { thermal = it }
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(
                context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        runCatching { power.addThermalStatusListener(context.mainExecutor, listener) }
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
            runCatching { power.removeThermalStatusListener(listener) }
        }
    }
    return when {
        reducedMotion -> MotionLevel.STILL
        saver || thermal >= MotionKit.WARM_THERMAL_STATUS -> MotionLevel.CALM
        else -> MotionLevel.FULL
    }
}

/** Light haptics: a tick for a choice, a confirm for a finished job. Nothing when haptics are off. */
@Stable
class AppHaptics internal constructor(private val view: android.view.View?) {
    fun tick() {
        view?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    fun confirm() {
        view?.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    }
}

@Composable
fun rememberAppHaptics(): AppHaptics {
    val view = LocalView.current
    return remember(view) { AppHaptics(view) }
}

/**
 * Progress from 0 to 1 for something arriving on screen: a gauge sweeping in, bars rising, a
 * figure counting up. It plays once, the first time, and again when [key] changes; it is 1 at
 * once when motion is STILL or entrances are off.
 */
@Composable
fun rememberEntrance(key: Any? = Unit): State<Float> {
    val level = LocalMotionLevel.current
    val play = MotionKit.playEntrances && level != MotionLevel.STILL
    val progress = remember(key) { Animatable(if (play) 0f else 1f) }
    LaunchedEffect(key, play) {
        if (play) progress.animateTo(1f, tween(MotionKit.ENTRANCE_MS, easing = FastOutSlowInEasing))
        else progress.snapTo(1f)
    }
    return progress.asState()
}

private val NUMBER = Regex("""\d[\d,]*(\.\d+)?""")

/**
 * [text] with its first number counted up to [progress] of its value, keeping the same decimals
 * and thousands commas: "62%" reads "31%" half way, "1.4 GB" reads "0.7 GB". Text without a
 * number, or at full progress, comes back as it is.
 */
fun countUpText(text: String, progress: Float): String {
    if (progress >= 1f) return text
    val match = NUMBER.find(text) ?: return text
    val raw = match.value
    val value = raw.replace(",", "").toDoubleOrNull() ?: return text
    val decimals = match.groups[1]?.value?.length?.minus(1) ?: 0
    val shown = value * progress.coerceIn(0f, 1f)
    val formatted = if (decimals > 0) {
        String.format(java.util.Locale.US, "%,.${decimals}f", shown)
    } else {
        String.format(java.util.Locale.US, "%,d", shown.roundToInt())
    }.let { if (raw.contains(',')) it else it.replace(",", "") }
    return text.replaceRange(match.range, formatted)
}

/**
 * A tile or card that sinks a little under the finger and springs back, without taking the
 * touch from the clickable beneath it. Still when motion is STILL.
 */
@Composable
fun Modifier.pressSpring(): Modifier {
    if (LocalMotionLevel.current == MotionLevel.STILL) return this
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) MotionKit.PRESS_SCALE else 1f,
        animationSpec = MotionKit.pressSpring,
        label = "press",
    )
    return this
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val down = awaitPointerEvent(PointerEventPass.Initial)
                    if (down.changes.any { it.pressed }) {
                        pressed = true
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                        } while (event.changes.any { it.pressed })
                        pressed = false
                    }
                }
            }
        }
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
}

/**
 * A soft cyan light that runs across a placeholder while it loads. It runs only at FULL motion,
 * rests after [MotionKit.SHIMMER_MAX_MS] (a thumbnail that never comes ends on its fallback, not
 * an endless shimmer), and is drawn without recomposing, so a grid of them stays smooth at 120 Hz.
 */
@Composable
fun Modifier.shimmer(active: Boolean): Modifier {
    if (!active || LocalMotionLevel.current != MotionLevel.FULL) return this
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withInfiniteAnimationFrameNanos { it }
        while (true) {
            val elapsed = (withInfiniteAnimationFrameNanos { it } - start) / 1_000_000L
            if (elapsed >= MotionKit.SHIMMER_MAX_MS) {
                phase.floatValue = -1f
                break
            }
            phase.floatValue = (elapsed % MotionKit.SHIMMER_PASS_MS) / MotionKit.SHIMMER_PASS_MS.toFloat()
        }
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return drawWithContent {
        drawContent()
        val p = phase.floatValue
        if (p < 0f) return@drawWithContent
        val band = size.width * 0.6f
        val travel = size.width + band * 2f
        val x = -band + travel * (if (rtl) 1f - p else p)
        drawRect(
            brush = Brush.linearGradient(
                0f to Color.Transparent,
                0.5f to GlassPalette.ShimmerGlow,
                1f to Color.Transparent,
                start = Offset(x, 0f),
                end = Offset(x + band, size.height * 0.35f),
            ),
        )
    }
}

/**
 * The app's one loader: a cyan arc with a soft glow that turns, replacing the mixed spinners. It
 * appears only after [MotionKit.LOADER_DELAY_MS], so a short load shows nothing. With motion
 * STILL it is a still arc. Same parameters as Material's indeterminate spinner.
 */
@Composable
fun DriveLiftLoader(
    modifier: Modifier = Modifier,
    color: Color = GlassPalette.PrimaryCyan,
    strokeWidth: Dp = LOADER_STROKE,
) {
    val delayed = MotionKit.playEntrances
    var shown by remember { mutableStateOf(!delayed) }
    LaunchedEffect(Unit) {
        if (delayed) {
            delay(MotionKit.LOADER_DELAY_MS)
            shown = true
        }
    }
    val level = LocalMotionLevel.current
    val turn: State<Float> = if (level == MotionLevel.STILL) {
        remember { mutableFloatStateOf(0f) }
    } else {
        rememberInfiniteTransition(label = "loader").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(MotionKit.LOADER_TURN_MS, easing = LinearEasing), RepeatMode.Restart),
            label = "loader-turn",
        )
    }
    Box(
        modifier
            .size(LOADER_SIZE)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                contentDescription = "Loading"
            }
            .testTag("drivelift-loader"),
    ) {
        if (!shown) return@Box
        Canvas(Modifier.fillMaxSize()) {
            val t = turn.value
            val stroke = strokeWidth.toPx()
            val glow = stroke * 2.6f
            val inset = glow / 2f
            val d = (min(size.width, size.height) - inset * 2f).coerceAtLeast(1f)
            val topLeft = Offset((size.width - d) / 2f, (size.height - d) / 2f)
            val arc = Size(d, d)
            // The arc grows and shrinks as it turns, so it reads as alive, not as a stuck wheel.
            val sweep = 70f + 200f * (0.5f - 0.5f * kotlin.math.cos(2f * PI.toFloat() * t))
            val start = 360f * t * 1.5f - 90f
            drawArc(color.copy(alpha = 0.14f), 0f, 360f, false, topLeft, arc, style = Stroke(stroke))
            drawArc(color.copy(alpha = 0.22f), start, sweep, false, topLeft, arc, style = Stroke(glow, cap = StrokeCap.Round))
            drawArc(color, start, sweep, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Round))
        }
    }
}

private val LOADER_SIZE = 40.dp
private val LOADER_STROKE = 3.dp

/**
 * A progress bar of separate glowing segments: lit segments shine in [color] with a soft glow,
 * the rest are dim. Used for transfers and downloads. With [fraction] null it is a band of lit
 * segments that runs along (still at STILL motion).
 */
@Composable
fun SegmentedGlowBar(
    fraction: Float?,
    modifier: Modifier = Modifier,
    color: Color = GlassPalette.PrimaryCyan,
    segments: Int = 24,
    height: Dp = Tokens.ProgressHeight,
) {
    val shown by animateFloatAsState(
        targetValue = (fraction ?: 0f).coerceIn(0f, 1f),
        animationSpec = AppMotion.spec(Tokens.Motion.PROGRESS),
        label = "segments",
    )
    val level = LocalMotionLevel.current
    val runner: State<Float> = if (fraction == null && level != MotionLevel.STILL) {
        rememberInfiniteTransition(label = "segments-run").animateFloat(
            0f, 1f, infiniteRepeatable(tween(MotionKit.SHIMMER_PASS_MS, easing = LinearEasing)), label = "segments-phase",
        )
    } else {
        remember { mutableFloatStateOf(0.5f) }
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height * 2)
            .semantics {
                progressBarRangeInfo = if (fraction == null) ProgressBarRangeInfo.Indeterminate
                else ProgressBarRangeInfo(fraction.coerceIn(0f, 1f), 0f..1f)
            },
    ) {
        val gap = 2.dp.toPx()
        val barH = height.toPx()
        val top = (size.height - barH) / 2f
        val w = ((size.width - gap * (segments - 1)) / segments).coerceAtLeast(1f)
        val corner = androidx.compose.ui.geometry.CornerRadius(barH / 2f)
        val lit = (shown * segments)
        val run = runner.value
        for (i in 0 until segments) {
            val slot = if (rtl) segments - 1 - i else i
            val x = slot * (w + gap)
            val on: Float = if (fraction == null) {
                val center = run * (segments + 6) - 3
                (1f - kotlin.math.abs(i - center) / 3f).coerceIn(0f, 1f)
            } else {
                (lit - i).coerceIn(0f, 1f)
            }
            drawRoundRect(GlassPalette.TrackMuted, Offset(x, top), Size(w, barH), corner)
            if (on > 0f) {
                drawRoundRect(
                    color.copy(alpha = 0.28f * on),
                    Offset(x - 1.dp.toPx(), top - barH * 0.45f),
                    Size(w + 2.dp.toPx(), barH * 1.9f),
                    androidx.compose.ui.geometry.CornerRadius(barH),
                )
                drawRoundRect(color.copy(alpha = on), Offset(x, top), Size(w, barH), corner)
            }
        }
    }
}

/** Shows the success tick after a move, a clean or an export. */
@Stable
class SuccessTickState {
    internal var label by mutableStateOf<String?>(null)
    internal var serial by mutableIntStateOf(0)

    fun show(label: String) {
        this.label = label
        serial++
    }
}

val LocalSuccessTick = staticCompositionLocalOf<SuccessTickState?> { null }

/**
 * Draws the success tick over the whole app: a glass disc grows in, a green ring sweeps round and
 * the check draws itself, with a confirm haptic, then it fades away. It takes no touches. With
 * motion STILL it shows the finished tick for the same time.
 */
@Composable
fun SuccessTickHost(state: SuccessTickState, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSuccessTick provides state) {
        Box(Modifier.fillMaxSize()) {
            content()
            val serial = state.serial
            val label = state.label
            if (serial > 0 && label != null && MotionKit.playEntrances) SuccessTick(serial, label) { state.label = null }
        }
    }
}

@Composable
private fun SuccessTick(serial: Int, label: String, onDone: () -> Unit) {
    val level = LocalMotionLevel.current
    val haptics = rememberAppHaptics()
    val draw = remember(serial) { Animatable(if (level == MotionLevel.STILL) 1f else 0f) }
    val presence = remember(serial) { Animatable(if (level == MotionLevel.STILL) 1f else 0f) }
    LaunchedEffect(serial) {
        haptics.confirm()
        if (level != MotionLevel.STILL) {
            presence.animateTo(1f, MotionKit.pressSpring)
            draw.animateTo(1f, tween(MotionKit.TICK_DRAW_MS, easing = FastOutSlowInEasing))
        }
        delay(MotionKit.TICK_HOLD_MS)
        if (level != MotionLevel.STILL) presence.animateTo(0f, tween(Tokens.Motion.SELECTION))
        onDone()
    }
    val green = GlassPalette.SuccessGreen
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(TICK_DISC)
                .graphicsLayer {
                    val p = presence.value
                    alpha = p.coerceIn(0f, 1f)
                    scaleX = 0.6f + 0.4f * p
                    scaleY = 0.6f + 0.4f * p
                }
                .semantics {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = label
                }
                .testTag("success-tick"),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val d = draw.value
                val r = size.minDimension / 2f
                drawCircle(GlassPalette.ChartBacking, r)
                drawCircle(green.copy(alpha = 0.18f), r * 0.98f)
                val stroke = r * 0.09f
                drawArc(
                    green, -90f, 360f * min(1f, d * 1.6f), false,
                    Offset(stroke, stroke), Size(size.width - stroke * 2, size.height - stroke * 2),
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
                val check = Path().apply {
                    moveTo(r * 0.55f, r * 1.02f)
                    lineTo(r * 0.88f, r * 1.34f)
                    lineTo(r * 1.46f, r * 0.70f)
                }
                val measure = PathMeasure().apply { setPath(check, false) }
                val part = Path()
                val checkProgress = max(0f, (d - 0.35f) / 0.65f)
                measure.getSegment(0f, measure.length * checkProgress, part, true)
                drawPath(part, Color.White, style = Stroke(stroke * 1.25f, cap = StrokeCap.Round))
            }
        }
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .padding(top = TICK_DISC + Tokens.Section)
                .graphicsLayer { alpha = presence.value.coerceIn(0f, 1f) },
        )
    }
}

private val TICK_DISC = 96.dp

/**
 * The bottom bar's light: a soft cyan pool and a thin line of light above the selected tab that
 * glides to the next tab with a spring, plus a light haptic tick on each change. The light lands
 * at once with motion STILL.
 */
@Composable
fun Modifier.navLight(selected: Int, count: Int): Modifier {
    val level = LocalMotionLevel.current
    val haptics = rememberAppHaptics()
    val target = selected.coerceIn(0, (count - 1).coerceAtLeast(0)).toFloat()
    val position = remember { Animatable(target) }
    LaunchedEffect(target) {
        if (position.targetValue == target && position.value == target) return@LaunchedEffect
        haptics.tick()
        if (level == MotionLevel.STILL) position.snapTo(target) else position.animateTo(target, MotionKit.settleSpring)
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val cyan = GlassPalette.PrimaryCyan
    return drawWithContent {
        if (count > 0) {
            val slot = size.width / count
            val at = if (rtl) count - 1 - position.value else position.value
            val cx = slot * (at + 0.5f)
            drawRect(
                Brush.radialGradient(
                    listOf(cyan.copy(alpha = 0.20f), Color.Transparent),
                    center = Offset(cx, size.height * 0.32f),
                    radius = slot * 0.8f,
                ),
            )
            val half = slot * 0.32f
            val line = 2.dp.toPx()
            drawRoundRect(
                Brush.horizontalGradient(
                    listOf(Color.Transparent, cyan, Color.Transparent),
                    startX = cx - half,
                    endX = cx + half,
                ),
                topLeft = Offset(cx - half, 0f),
                size = Size(half * 2f, line),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(line),
            )
        }
        drawContent()
    }
}

/**
 * Where the last touch landed, as fractions of the app's window, so a viewer can grow out of the
 * tile that opened it and shrink back into it.
 */
object TapOrigin {
    @Volatile var x: Float = 0.5f
    @Volatile var y: Float = 0.5f
}

/** Records [TapOrigin] for every touch on this element, without taking the touch. */
fun Modifier.recordTapOrigin(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val down = event.changes.firstOrNull { it.pressed && !it.previousPressed } ?: continue
            if (size.width > 0 && size.height > 0) {
                TapOrigin.x = (down.position.x / size.width).coerceIn(0f, 1f)
                TapOrigin.y = (down.position.y / size.height).coerceIn(0f, 1f)
            }
        }
    }
}
