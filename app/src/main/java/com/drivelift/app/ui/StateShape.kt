package com.drivelift.app.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * The state shape (owner's go, 30 December 2026, after the look test of a glowing shape in four
 * places). One glass shape whose outline says whose turn it is and whose colour says how it is
 * going. A word and a sign always stand inside it, so neither shape nor colour is needed alone.
 *
 * Every outline is one rounded square with three numbers, so any state flows into any other with
 * no cut. It is a shared part: the Storage Cleaner uses it first.
 */

/** What a [StateShape] says. Only [WORKING] moves without end; every other state comes to rest. */
enum class ShapeState {
    /** Nothing to do. A quiet circle. */
    CALM,

    /** The app is working. A diamond with one light going round. */
    WORKING,

    /** The person's turn: a question, a PIN, a choice. A square that asks twice, then stands still. */
    YOUR_TURN,

    /** Held by the person. An amber square. */
    ON_HOLD,

    /** Waiting for something that comes by itself. It needs nobody, so it stays round. */
    WAITING,

    /** Went wrong and needs the person. A red square. */
    FAILED,

    /** Finished. A green circle with one flash. */
    DONE,
}

/** The person has to act, so the outline is a square. */
val ShapeState.asks: Boolean
    get() = this == ShapeState.YOUR_TURN || this == ShapeState.ON_HOLD || this == ShapeState.FAILED

/** The colour of a [ShapeState]; the same meanings as [LightFillStatus]. */
fun ShapeState.color(): Color = when (this) {
    ShapeState.CALM -> GlassPalette.CalmCyan
    ShapeState.WORKING, ShapeState.YOUR_TURN -> LightFillStatus.RUNNING.color()
    ShapeState.ON_HOLD, ShapeState.WAITING -> LightFillStatus.WAITING.color()
    ShapeState.FAILED -> LightFillStatus.FAILED.color()
    ShapeState.DONE -> LightFillStatus.DONE.color()
}

/**
 * One outline: half the width, the corner radius (both as parts of the circle's radius) and the
 * angle in degrees.
 */
data class ShapeOutline(val half: Float, val corner: Float, val angle: Float) {
    /** A circle looks the same at every angle, so it takes the angle of the shape it meets. */
    val isRound: Boolean get() = corner >= half - 0.001f

    companion object {
        val Circle = ShapeOutline(half = 1f, corner = 1f, angle = 0f)
        val Diamond = ShapeOutline(half = 0.80f, corner = 0.27f, angle = 45f)
        val Square = ShapeOutline(half = 0.885f, corner = 0.30f, angle = 0f)
    }
}

fun ShapeState.outline(): ShapeOutline = when {
    this == ShapeState.WORKING -> ShapeOutline.Diamond
    asks -> ShapeOutline.Square
    else -> ShapeOutline.Circle
}

/**
 * The outline on the way from [from] to [to]. [u] is 0 at the start and 1 at the end, and may pass
 * 1 a little (the spring). Between two shapes with corners the corners soften on the way.
 */
fun flowOutline(from: ShapeOutline, to: ShapeOutline, u: Float): ShapeOutline {
    val fromAngle = if (from.isRound) to.angle else from.angle
    val toAngle = if (to.isRound) from.angle else to.angle
    val soften = if (from.isRound || to.isRound) 0f else 0.16f * sin(PI.toFloat() * u.coerceIn(0f, 1f))
    val half = mix(from.half, to.half, u) + soften * 0.4f
    return ShapeOutline(
        half = half,
        corner = min(half, mix(from.corner, to.corner, u) + soften).coerceAtLeast(0f),
        angle = mix(fromAngle, toAngle, u),
    )
}

/** The one curve of every change: there after [Tokens.StateShape.CHANGE_S], two percent past the end, then at rest. */
fun shapeSpring(seconds: Float): Float {
    if (seconds <= 0f) return 0f
    val x = seconds / Tokens.StateShape.CHANGE_S
    if (x >= SPRING_REST) return 1f
    return 1f - exp(-4.6f * x) * (cos(3.5f * x) + 1.31f * sin(3.5f * x))
}

/** How strongly a square asks, [seconds] after it appeared: two soft beats, then nothing. */
fun shapeBeat(seconds: Float): Float =
    Tokens.StateShape.BEATS_S.fold(0f) { sum, at -> sum + bump(seconds, at) }

/**
 * True while the shape has to be drawn again: a change is still settling, or it is [ShapeState.WORKING].
 * With Battery Saver, heat or "Remove animations" nothing runs without end.
 */
fun shapeNeedsFrames(state: ShapeState, sinceChange: Float, level: MotionLevel): Boolean = when (level) {
    MotionLevel.STILL -> false
    MotionLevel.CALM -> sinceChange < Tokens.StateShape.CALM_CHANGE_S
    MotionLevel.FULL -> state == ShapeState.WORKING || sinceChange < Tokens.StateShape.SETTLED_S
}

/**
 * The shape with [content] inside it.
 *
 * @param description what the state means in words, read out when it changes. Leave out figures
 *   that count up, or they would be read out at every step.
 * @param progress lights the ticks round the edge clockwise from the top. Pass a value only when
 *   the real total is known; null shows no progress at all.
 * @param contentKey the content fades to the new one when this changes. A figure that only counts
 *   on keeps its key.
 * @param content gets the key it was made for, so the old content keeps its words while it fades.
 */
@Composable
fun <T> StateShape(
    state: ShapeState,
    description: String,
    contentKey: T,
    modifier: Modifier = Modifier,
    radius: Dp = Tokens.StateShape.Radius,
    progress: Float? = null,
    content: @Composable (T) -> Unit,
) {
    val level = if (MotionKit.playEntrances) LocalMotionLevel.current else MotionLevel.STILL
    val motion = rememberShapeMotion(state, level)
    val known = normalizeLightFillFraction(progress)
    val shaders = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { StateShapeShaders() }.getOrNull()
        } else {
            null
        }
    }
    val reach = radius * (2f * Tokens.StateShape.REACH)

    Box(
        modifier = modifier
            .size(radius * 2f)
            .clearAndSetSemantics {
                contentDescription = description
                liveRegion = LiveRegionMode.Polite
                if (state == ShapeState.WORKING) {
                    progressBarRangeInfo = known?.let { ProgressBarRangeInfo(it, 0f..1f) }
                        ?: ProgressBarRangeInfo.Indeterminate
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // The glass, its glow and the mist: drawn at half size on its own layer, 30 times a second at most.
        Box(
            Modifier
                .requiredSize(reach / 2f)
                .graphicsLayer {
                    scaleX = 2f
                    scaleY = 2f
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                .drawBehind {
                    motion.eachLook { look, alpha ->
                        drawShapeBody(shaders, look, motion.mistTime.floatValue, radius.toPx() / 2f, alpha)
                    }
                },
        )
        // The edge, its ticks and the light, sharp.
        Canvas(Modifier.requiredSize(reach)) {
            motion.eachLook { look, alpha ->
                drawShapeEdge(shaders, look, motion.time.floatValue, radius.toPx(), known, alpha)
            }
        }
        val density = LocalDensity.current
        CompositionLocalProvider(
            // The outline does not grow with the text, so the words inside stop at 1.2 times.
            LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(Tokens.StateShape.MAX_FONT_SCALE)),
        ) {
            if (level == MotionLevel.STILL) {
                content(contentKey)
            } else {
                AnimatedContent(
                    targetState = contentKey,
                    transitionSpec = {
                        // The words are never cut while their box changes size.
                        fadeIn(tween(Tokens.StateShape.WORDS_IN_MS, delayMillis = Tokens.StateShape.WORDS_OUT_MS)) togetherWith
                            fadeOut(tween(Tokens.StateShape.WORDS_OUT_MS)) using SizeTransform(clip = false) { _, _ -> snap() }
                    },
                    contentAlignment = Alignment.Center,
                    label = "state-shape-words",
                ) { key -> content(key) }
            }
        }
    }
}

/** Shrinks its content to [maxWidth] when it is wider, so a long figure never touches the outline. */
fun Modifier.shrinkToWidth(maxWidth: Dp): Modifier = layout { measurable, _ ->
    val placeable = measurable.measure(Constraints())
    val limit = maxWidth.roundToPx()
    val scale = if (placeable.width > limit) limit.toFloat() / placeable.width else 1f
    val width = (placeable.width * scale).roundToInt()
    val height = (placeable.height * scale).roundToInt()
    layout(width, height) {
        placeable.placeWithLayer((width - placeable.width) / 2, (height - placeable.height) / 2) {
            scaleX = scale
            scaleY = scale
        }
    }
}

/** A tick that draws itself once when it appears, a moment after the green circle closes. */
@Composable
fun ShapeTick(color: Color, modifier: Modifier = Modifier) {
    val level = LocalMotionLevel.current
    val play = MotionKit.playEntrances && level == MotionLevel.FULL
    val drawn = remember { mutableFloatStateOf(if (play) 0f else 1f) }
    LaunchedEffect(play) {
        if (!play) {
            drawn.floatValue = 1f
            return@LaunchedEffect
        }
        val start = withFrameNanos { it }
        while (drawn.floatValue < 1f) {
            val t = (withFrameNanos { it } - start) / NANOS - Tokens.StateShape.TICK_DELAY_S
            drawn.floatValue = easeInOut((t / Tokens.StateShape.TICK_DRAW_S).coerceIn(0f, 1f))
        }
    }
    Canvas(modifier.size(Tokens.StateShape.Sign)) {
        val e = drawn.floatValue
        if (e <= 0f) return@Canvas
        val s = size.minDimension
        val a = Offset(center.x - s * 0.42f, center.y + s * 0.02f)
        val b = Offset(center.x - s * 0.12f, center.y + s * 0.32f)
        val c = Offset(center.x + s * 0.44f, center.y - s * 0.30f)
        val first = (e * 2.6f).coerceIn(0f, 1f)
        val second = ((e - 0.385f) / 0.615f).coerceIn(0f, 1f)
        val path = Path().apply {
            moveTo(a.x, a.y)
            lineTo(mix(a.x, b.x, first), mix(a.y, b.y, first))
            if (second > 0f) lineTo(mix(b.x, c.x, second), mix(b.y, c.y, second))
        }
        drawPath(path, color, style = Stroke(s * 0.13f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

// ---------------------------------------------------------------------------------------------
// Motion
// ---------------------------------------------------------------------------------------------

/** Everything the drawing needs to know about one moment. */
internal data class ShapeLook(
    val outline: ShapeOutline,
    val color: Color,
    /** How much of the working look (light, mist) shows, 0 to 1. */
    val working: Float,
    /** How much the glass lives inside: strong while working, faint at rest. */
    val live: Float,
    /** The glow round the glass. */
    val glow: Float,
    /** The brightness of the outline. */
    val lit: Float,
    /** The white flash of a change, 0 to 1. */
    val flash: Float,
    /** The two lights that run from the top to the bottom at a change: how far, and how bright. */
    val race: Float,
    val raceLight: Float,
    val moving: Boolean,
)

private fun ShapeState.live(): Float = when {
    this == ShapeState.WORKING -> 1f
    this == ShapeState.YOUR_TURN || this == ShapeState.ON_HOLD -> 0.30f
    else -> 0.12f
}

/**
 * How the shape looks [since] seconds after it began to change from [from]. At [MotionLevel.CALM]
 * and [MotionLevel.STILL] the finished look comes back, with no light, beats or flash.
 */
internal fun shapeLook(
    from: ShapeLook,
    to: ShapeState,
    since: Float,
    level: MotionLevel,
    first: Boolean,
): ShapeLook {
    val moving = level == MotionLevel.FULL
    val done = if (to == ShapeState.DONE) 1f else 0f
    val u = if (moving && !first) shapeSpring(since) else 1f
    val c = if (moving && !first) smooth((since / Tokens.StateShape.COLOR_S).coerceIn(0f, 1f)) else 1f
    val flash = if (moving && !first) exp(-5.5f * since) * (since * 22f).coerceIn(0f, 1f) else 0f
    val beat = if (moving && to.asks) shapeBeat(since) else 0f
    val working = mix(from.working, if (to == ShapeState.WORKING) 1f else 0f, c)
    val restGlow = 0.34f + (if (to.asks) 0.16f else 0f) + 0.30f * working + 0.34f * done
    val raceTime = (since / 0.55f).coerceIn(0f, 1f)
    val racing = moving && !first && since < Tokens.StateShape.RACE_S
    return ShapeLook(
        outline = flowOutline(from.outline, to.outline(), u),
        color = lerp(from.color, to.color(), c),
        working = working,
        live = mix(from.live, to.live(), c),
        glow = restGlow + 0.45f * flash + 0.26f * beat,
        lit = max(if (to.asks || to == ShapeState.DONE) 1f else 0f, max(flash, beat)).coerceAtMost(1f),
        flash = flash,
        race = easeInOut(raceTime),
        raceLight = if (racing) (since * 18f).coerceIn(0f, 1f) * (1f - smooth(((since - 0.40f) / 0.32f).coerceIn(0f, 1f))) else 0f,
        moving = moving,
    )
}

private fun restingLook(state: ShapeState, level: MotionLevel): ShapeLook {
    val seed = ShapeLook(
        state.outline(), state.color(), if (state == ShapeState.WORKING) 1f else 0f, state.live(),
        0f, 0f, 0f, 0f, 0f, moving = false,
    )
    return shapeLook(seed, state, Tokens.StateShape.SETTLED_S, level, first = true)
}

@Stable
internal class ShapeMotion(initial: ShapeState, private val initialLevel: MotionLevel) {
    var state = initial
        private set
    private var from by mutableStateOf(restingLook(initial, initialLevel))
    private var to by mutableStateOf(initial)
    private var level by mutableStateOf(initialLevel)
    private var first by mutableStateOf(true)
    val since = mutableFloatStateOf(Tokens.StateShape.SETTLED_S)

    /** Seconds of work shown so far; drives the light. */
    val time = mutableFloatStateOf(0f)

    /** The same clock for the mist, which needs fewer steps. */
    val mistTime = mutableFloatStateOf(0f)

    fun look(): ShapeLook = shapeLook(from, to, since.floatValue, level, first)

    fun change(next: ShapeState, nextLevel: MotionLevel) {
        if (next != state) {
            // From wherever the shape is now, so a quick second change never jumps.
            from = look()
            to = next
            state = next
            first = false
            since.floatValue = if (nextLevel == MotionLevel.STILL) Tokens.StateShape.SETTLED_S else 0f
        }
        level = nextLevel
    }

    fun advance(seconds: Float) {
        since.floatValue = min(since.floatValue + seconds, Tokens.StateShape.SETTLED_S)
        time.floatValue += seconds
        if (time.floatValue - mistTime.floatValue >= Tokens.StateShape.MIST_STEP_S || since.floatValue < Tokens.StateShape.RACE_S) {
            mistTime.floatValue = time.floatValue
        }
    }

    /** The looks to draw now: one, or two that cross-fade when the phone asks for calm. */
    inline fun eachLook(draw: (ShapeLook, Float) -> Unit) {
        val fade = if (level == MotionLevel.CALM && !first) (since.floatValue / Tokens.StateShape.CALM_CHANGE_S).coerceIn(0f, 1f) else 1f
        if (fade < 1f) draw(from, 1f - fade)
        draw(look(), fade)
    }
}

/**
 * Frames are asked for only while something moves and the screen is in front: a change until it
 * settles, and [ShapeState.WORKING] at [MotionLevel.FULL]. The values are read only while
 * drawing, so nothing recomposes for a frame.
 */
@Composable
private fun rememberShapeMotion(state: ShapeState, level: MotionLevel): ShapeMotion {
    val motion = remember { ShapeMotion(state, level) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(state, level, lifecycleOwner) {
        motion.change(state, level)
        if (!shapeNeedsFrames(state, motion.since.floatValue, level)) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = withFrameNanos { it }
            while (shapeNeedsFrames(state, motion.since.floatValue, level)) {
                val settled = motion.since.floatValue >= Tokens.StateShape.SETTLED_S
                val now = if (settled) withInfiniteAnimationFrameNanos { it } else withFrameNanos { it }
                val step = (now - last) / NANOS
                // Steady work is drawn 60 times a second at most, also on a 120 Hz screen.
                if (settled && step < Tokens.StateShape.STEADY_STEP_S) continue
                last = now
                motion.advance(step.coerceIn(0f, 0.1f))
            }
        }
    }
    return motion
}

// ---------------------------------------------------------------------------------------------
// Drawing
// ---------------------------------------------------------------------------------------------

private const val SHAPE_NOISE_AGSL = """
float sq(float x) { return x * x; }
float h21(float2 p) { p = fract(p * float2(123.34, 345.45)); p += dot(p, p + 34.345); return fract(p.x * p.y); }
float vn(float2 p) {
    float2 i = floor(p); float2 f = fract(p); f = f * f * (3.0 - 2.0 * f);
    return mix(mix(h21(i), h21(i + float2(1.0, 0.0)), f.x), mix(h21(i + float2(0.0, 1.0)), h21(i + float2(1.0, 1.0)), f.x), f.y);
}
float fb3(float2 p) {
    float a = 0.55; float s = 0.0;
    for (int i = 0; i < 3; i++) { s += a * vn(p); p = float2(1.6 * p.x + 1.2 * p.y, -1.2 * p.x + 1.6 * p.y) + 7.1; a *= 0.5; }
    return s;
}
"""

/** The glass, the mist inside it and the glow round it. */
private const val SHAPE_BODY_AGSL = SHAPE_NOISE_AGSL + """
uniform float2 ctr;
uniform float R;
uniform float3 shape;
uniform float2 rot;
uniform float time;
uniform float live;
uniform float flash;
uniform float glow;
uniform float alpha;
layout(color) uniform half4 tone;

half4 main(float2 xy) {
    float2 p = (xy - ctr) / R;
    float2 l = float2(p.x * rot.x + p.y * rot.y, -p.x * rot.y + p.y * rot.x);
    float2 u = abs(l) - shape.x + shape.y;
    float d = length(max(u, 0.0)) + min(max(u.x, u.y), 0.0) - shape.y;
    float3 col = float3(tone.rgb);
    float body = 1.0 - smoothstep(-0.006, 0.006, d);
    float o = max(d, 0.0);
    float halo = glow * (0.185 * exp(-0.5 * sq(o / 0.09)) + 0.13 * exp(-0.5 * sq(o / 0.24))) * (1.0 - smoothstep(0.34, 0.50, o));
    float3 c = float3(0.0);
    if (body > 0.0) {
        float inn = clamp(-d, 0.0, 1.0);
        float w = fb3(p * 1.5 + float2(time * 0.16, -time * 0.11));
        float n = fb3(p * 2.3 + w * 2.2 + float2(-time * 0.13, time * 0.10));
        float th = pow(clamp(1.0 - abs(n - 0.48) * 3.2, 0.0, 1.0), 5.0);
        float rim = exp(-inn * 5.5);
        float mid = exp(-dot(p, p) * 3.0);
        c = float3(0.004, 0.014, 0.021) + float3(0.010, 0.026, 0.034) * clamp(0.5 - p.y * 0.6, 0.0, 1.0);
        c += col * rim * (0.10 + 0.30 * n * (0.35 + 0.65 * live));
        c += col * (th * 0.26 + 0.10 * n) * live * (1.0 - 0.75 * mid) * smoothstep(0.0, 0.16, inn);
        float an = dot(normalize(p + 0.0001), normalize(float2(-0.55, -0.83)));
        c += float3(0.55, 0.90, 1.0) * exp(-sq((inn - 0.045) / 0.030)) * (0.34 * pow(max(an, 0.0), 3.0) + 0.12 * pow(max(-an, 0.0), 5.0));
        c += mix(col, float3(1.0), 0.35) * flash * (0.20 + 0.55 * rim);
        c = clamp(c, 0.0, 1.0);
    }
    float a = body + (1.0 - body) * halo;
    float3 rgb = c * body + col * halo * (1.0 - body);
    return half4(half3(rgb * alpha), half(a * alpha));
}
"""

/** The light on the edge: one head going round, or two that race down at a change. */
private const val SHAPE_LIGHT_AGSL = SHAPE_NOISE_AGSL + """
uniform float2 ctr;
uniform float2 rot;
uniform float half_;
uniform float rad;
uniform float2 heads;
uniform float tail;
uniform float power;
uniform float wide;
uniform float unit;
uniform float time;
uniform float smoke;
layout(color) uniform half4 tone;

float comet(float d, float P, float off) {
    d = mod(d - off * 0.8, P);
    return exp(-d / tail) + exp(-(P - d) / (9.0 * unit + off * 1.1));
}

half4 main(float2 xy) {
    float2 q0 = xy - ctr;
    float2 p = float2(q0.x * rot.x + q0.y * rot.y, -q0.x * rot.y + q0.y * rot.x);
    float k = half_ - rad;
    float2 u = abs(p) - k;
    float g = length(max(u, 0.0)) + min(max(u.x, u.y), 0.0) - rad;
    float ad = abs(g);
    float puff = g > 0.0 ? smoke : 0.0;
    float reach = (36.0 + 90.0 * puff) * wide;
    if (ad > reach) { return half4(0.0); }
    float a = 2.0 * k;
    float q = 1.5707963 * rad;
    float P = 4.0 * (a + q);
    float s;
    if (u.x > 0.0 && u.y > 0.0) {
        if (p.x > 0.0 && p.y < 0.0) { s = a + rad * atan(u.x, u.y); }
        else if (p.x > 0.0) { s = 2.0 * a + q + rad * atan(u.y, u.x); }
        else if (p.y > 0.0) { s = 3.0 * a + 2.0 * q + rad * atan(u.x, u.y); }
        else { s = 4.0 * a + 3.0 * q + rad * atan(u.y, u.x); }
    } else if (u.y > u.x) {
        s = p.y < 0.0 ? p.x + k : 2.0 * a + 2.0 * q + k - p.x;
    } else {
        s = p.x > 0.0 ? a + q + p.y + k : 3.0 * a + 3.0 * q + k - p.y;
    }
    float off = puff > 0.0 ? ad : 0.0;
    float m = comet(heads.x * P - s, P, off);
    if (heads.y > -1.0) { m += comet(s - heads.y * P, P, off); }
    float w = 1.0;
    if (puff > 0.0) {
        float n = fb3(float2(s / (90.0 * unit), ad / (46.0 * unit) - time * 1.1));
        float n2 = fb3(p / (70.0 * unit) + float2(n * 1.7, -time * 0.7));
        w = mix(1.0, 0.25 + 4.2 * n2 * n2, puff);
    }
    float line = exp(-sq(ad / (1.7 * wide)));
    float gl = 0.42 * exp(-ad / (9.0 * wide)) + w * (0.16 + 0.30 * puff) * exp(-ad / ((26.0 + 34.0 * puff) * wide));
    gl *= 1.0 - smoothstep((16.0 + 60.0 * puff) * wide, reach, ad);
    float i = clamp(m, 0.0, 1.25) * power;
    float core = line * i;
    float al = clamp(core + gl * i, 0.0, 1.0);
    float3 c = mix(float3(tone.rgb), float3(1.0), clamp(core * (m - 0.45), 0.0, 0.75));
    return half4(half3(c * al), half(al));
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class StateShapeShaders {
    private val body = RuntimeShader(SHAPE_BODY_AGSL)
    private val light = RuntimeShader(SHAPE_LIGHT_AGSL)
    private val bodyBrush = ShaderBrush(body)
    private val lightBrush = ShaderBrush(light)

    fun DrawScope.body(look: ShapeLook, time: Float, r: Float, alpha: Float) {
        val turn = look.outline.angle * RADIANS
        body.setFloatUniform("ctr", center.x, center.y)
        body.setFloatUniform("R", r)
        body.setFloatUniform("shape", look.outline.half, look.outline.corner, 0f)
        body.setFloatUniform("rot", cos(turn), sin(turn))
        body.setFloatUniform("time", if (look.moving) time else 0f)
        body.setFloatUniform("live", look.live)
        body.setFloatUniform("flash", look.flash * 0.8f)
        body.setFloatUniform("glow", look.glow)
        body.setFloatUniform("alpha", alpha)
        body.setColorUniform("tone", look.color.opaque())
        drawRect(bodyBrush)
    }

    /** [head] and [second] are parts of the way round, clockwise from the top; [second] below -1 is off. */
    fun DrawScope.light(
        outline: ShapeOutline, color: Color, r: Float, head: Float, second: Float,
        tail: Float, power: Float, wide: Float, smoke: Float, time: Float,
    ) {
        val turn = outline.angle * RADIANS
        val half = outline.half * r
        val rad = min(half - 0.5f, outline.corner * r).coerceAtLeast(1f)
        val start = topOf(half, rad, outline.angle)
        light.setFloatUniform("ctr", center.x, center.y)
        light.setFloatUniform("rot", cos(turn), sin(turn))
        light.setFloatUniform("half_", half)
        light.setFloatUniform("rad", rad)
        light.setFloatUniform("heads", start + head, if (second < -1f) -9f else start + second)
        light.setFloatUniform("tail", tail * around(half, rad))
        light.setFloatUniform("power", power)
        light.setFloatUniform("wide", wide)
        light.setFloatUniform("unit", r / LOOK_RADIUS)
        light.setFloatUniform("time", time)
        light.setFloatUniform("smoke", smoke)
        light.setColorUniform("tone", color.opaque())
        drawRect(lightBrush)
    }
}

private fun Color.opaque(): Long = android.graphics.Color.valueOf(red, green, blue, 1f).pack()

/** A shader needs the phone's own graphics; a picture drawn in software gets the plain drawing. */
private fun DrawScope.shadersWork(): Boolean = drawContext.canvas.nativeCanvas.isHardwareAccelerated

private fun DrawScope.drawShapeBody(shaders: StateShapeShaders?, look: ShapeLook, time: Float, r: Float, alpha: Float) {
    if (alpha <= 0f || r <= 0f) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shaders != null && shadersWork()) {
        with(shaders) { body(look, time, r, alpha) }
        return
    }
    // Android 11 and 12, and pictures drawn in software: the same glass from plain gradients.
    val tone = look.color
    repeat(GLOW_RINGS) { i ->
        val out = r * 0.34f * (i + 1) / GLOW_RINGS
        drawOutline(look.outline, r, out / 2f, tone.copy(alpha = (0.033f * look.glow * alpha).coerceIn(0f, 1f)), Stroke(out))
    }
    drawOutline(look.outline, r, 0f, CockpitLivePalette.Oled.copy(alpha = alpha), null)
    drawOutline(
        look.outline, r, 0f, null, null,
        Brush.radialGradient(
            0f to tone.copy(alpha = (0.03f + 0.05f * look.live) * alpha),
            0.62f to tone.copy(alpha = (0.05f + 0.07f * look.live) * alpha),
            1f to tone.copy(alpha = (0.20f + 0.10f * look.live + 0.3f * look.flash).coerceAtMost(1f) * alpha),
            center = center, radius = r,
        ),
    )
}

private fun DrawScope.drawShapeEdge(shaders: StateShapeShaders?, look: ShapeLook, time: Float, r: Float, progress: Float?, alpha: Float) {
    if (alpha <= 0f || r <= 0f) return
    val outline = look.outline
    val lap = (time / Tokens.StateShape.LAP_S) % 1f
    val quiet = GlassPalette.CalmCyan

    val step = 1f / Tokens.StateShape.TICKS
    val inner = -r * 0.075f
    val half = outline.half * r + inner
    val corner = min(half - 0.01f, outline.corner * r + inner).coerceAtLeast(1f)
    val top = topOf(half, corner, outline.angle)
    val tickWidth = max(1.6f, r * 0.0095f)
    val turn = outline.angle * RADIANS
    val cosTurn = cos(turn)
    val sinTurn = sin(turn)
    for (i in 0 until Tokens.StateShape.TICKS) {
        val f = i * step
        onOutline(half, corner, top + f) { x, y, nx, ny ->
            val long = i % 12 == 0
            val on = progress != null && f < progress - 1e-6f
            val behind = ((lap - f) % 1f + 1f) % 1f
            val near = if (look.moving) look.working * sq(max(0f, 1f - behind / 0.20f)) else 0f
            val length = r * 0.052f * if (long) 1.35f else 1f
            val color = lerp(quiet, look.color, max(if (on) 1f else 0.25f, near))
            val strength = if (on) 0.95f else (0.30f + (if (long) 0.12f else 0f) + 0.55f * near).coerceAtMost(1f)
            val px = center.x + x * cosTurn - y * sinTurn
            val py = center.y + x * sinTurn + y * cosTurn
            val dx = (nx * cosTurn - ny * sinTurn) * length
            val dy = (nx * sinTurn + ny * cosTurn) * length
            drawLine(color.copy(alpha = strength * alpha), Offset(px, py), Offset(px - dx, py - dy), tickWidth, StrokeCap.Round)
        }
    }

    drawOutline(
        outline, r, 0f, lerp(look.color, CockpitLivePalette.White, 0.18f).copy(alpha = (0.66f + 0.34f * look.lit) * alpha),
        Stroke(max(1.2.dp.toPx(), r * (0.013f + 0.006f * look.lit))),
    )

    if (!look.moving) return
    val wide = (r / 200f).coerceIn(0.55f, 2.6f)
    if (look.working > 0.02f) {
        drawLight(shaders, outline, look.color, r, lap, OFF, 0.13f, 1.15f * look.working * alpha, wide * 1.15f, 0.55f * look.working, time)
    }
    if (look.raceLight > 0.01f) {
        val tone = lerp(look.color, CockpitLivePalette.White, 0.15f)
        drawLight(shaders, outline, tone, r, look.race * 0.5f, -look.race * 0.5f, 0.09f, 1.1f * look.raceLight * alpha, wide, 0f, time)
    }
}

private fun DrawScope.drawLight(
    shaders: StateShapeShaders?, outline: ShapeOutline, color: Color, r: Float, head: Float, second: Float,
    tail: Float, power: Float, wide: Float, smoke: Float, time: Float,
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shaders != null && shadersWork()) {
        with(shaders) { light(outline, color, r, head, second, tail, power, wide, smoke, time) }
        return
    }
    val half = outline.half * r
    val corner = min(half - 0.5f, outline.corner * r).coerceAtLeast(1f)
    val top = topOf(half, corner, outline.angle)
    val white = lerp(color, CockpitLivePalette.White, 0.6f)
    rotate(outline.angle) {
        listOf(head to 1f, second to -1f).forEach { (at, way) ->
            if (at < -1f) return@forEach
            var before: Offset? = null
            for (i in 0..LIGHT_PIECES) {
                val back = i / LIGHT_PIECES.toFloat()
                onOutline(half, corner, top + at - way * back * tail * 2.4f) { x, y, _, _ ->
                    val here = Offset(center.x + x, center.y + y)
                    before?.let { last ->
                        val a = (sq(1f - back) * power).coerceIn(0f, 1f)
                        drawLine(color.copy(alpha = 0.18f * a), here, last, 11f * wide, StrokeCap.Round)
                        drawLine(lerp(color, white, 1f - back).copy(alpha = a), here, last, 3.2f * wide, StrokeCap.Round)
                    }
                    before = here
                }
            }
        }
    }
}

/** The outline of radius [r], made larger by [out], filled or as a line. */
private fun DrawScope.drawOutline(outline: ShapeOutline, r: Float, out: Float, color: Color?, stroke: Stroke?, brush: Brush? = null) {
    val half = outline.half * r + out
    val corner = CornerRadius((outline.corner * r + out).coerceIn(0f, half))
    val topLeft = Offset(center.x - half, center.y - half)
    val box = Size(half * 2f, half * 2f)
    val style = stroke ?: Fill
    rotate(outline.angle) {
        if (brush != null) drawRoundRect(brush, topLeft, box, corner, style = style)
        else if (color != null) drawRoundRect(color, topLeft, box, corner, style = style)
    }
}

/** The length of the outline of a rounded square. */
private fun around(half: Float, corner: Float): Float = 4f * (2f * (half - corner) + QUARTER * corner)

/** Where the top of the turned shape lies on its outline, as a part of the way round. */
private fun topOf(half: Float, corner: Float, angle: Float): Float {
    val k = half - corner
    return (k - angle / 45f * (k + QUARTER * corner / 2f)) / around(half, corner)
}

/**
 * The point at [part] of the way round a rounded square, clockwise from its top left corner's end,
 * with the direction that points away from it. The shape's own angle is not applied.
 */
internal inline fun onOutline(half: Float, corner: Float, part: Float, use: (x: Float, y: Float, nx: Float, ny: Float) -> Unit) {
    val k = half - corner
    val side = 2f * k + QUARTER * corner
    val s = ((part % 1f + 1f) % 1f) * 4f * side
    val edge = (s / side).toInt().coerceAtMost(3)
    val along = s - edge * side
    val x: Float
    val y: Float
    val nx: Float
    val ny: Float
    if (along <= 2f * k) {
        x = along - k; y = -half; nx = 0f; ny = -1f
    } else {
        val t = (along - 2f * k) / corner
        nx = sin(t); ny = -cos(t); x = k + corner * nx; y = -k + corner * ny
    }
    when (edge) {
        0 -> use(x, y, nx, ny)
        1 -> use(-y, x, -ny, nx)
        2 -> use(-x, -y, -nx, -ny)
        else -> use(y, -x, ny, -nx)
    }
}

private fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private fun sq(x: Float): Float = x * x

/** For colour and for things that leave. */
private val Smooth = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

/** For things that travel. */
private val Travel = CubicBezierEasing(0.2f, 0f, 0f, 1f)

private fun smooth(t: Float): Float = Smooth.transform(t)

private fun easeInOut(t: Float): Float = Travel.transform(t)

/** One soft beat that starts at [at]: up in 0.22 s, away in 0.55 s. */
private fun bump(seconds: Float, at: Float): Float {
    val t = seconds - at
    return when {
        t <= 0f || t >= 0.77f -> 0f
        t < 0.22f -> smooth(t / 0.22f)
        else -> 1f - smooth((t - 0.22f) / 0.55f)
    }
}

private const val NANOS = 1_000_000_000f
private const val RADIANS = (PI / 180.0).toFloat()
internal const val QUARTER = (PI / 2.0).toFloat()
private const val SPRING_REST = 1.9f
private const val GLOW_RINGS = 14
private const val LIGHT_PIECES = 28

/** A second light that is not there. */
private const val OFF = -9f

/** The radius in pixels the look was tuned at; the shader's fine sizes scale from it. */
private const val LOOK_RADIUS = 330f
