package com.drivelift.app.ui

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The living glass (owner's go, 31 December 2026, on the look test of the open Cockpit and the
 * Volume panel: "Perfect"). Round glass switches that show their state by what happens inside
 * them, bars of light, and one body of liquid that a panel opens from and closes into. A shared
 * part: the Cockpit and the Volume panel use it first.
 *
 * Nothing in here keeps time. A caller hands in one clock for all the parts it shows, so a panel
 * asks for frames once, and stops asking when it is closed, still or off screen.
 */

// ---------------------------------------------------------------------------------------------
// Faces: what happens inside a ball
// ---------------------------------------------------------------------------------------------

/** What a [LivingBall] shows. Every figure is read while drawing, so a change recomposes nothing. */
internal sealed interface LiveFace {
    /** Hands the figures to the face's AGSL program. */
    fun LiveShader.figures()

    /** The same state from plain drawing: Android 11 and 12, and pictures drawn in software. */
    fun DrawScope.plain(at: Offset, r: Float, time: Float, alpha: Float)
}

/** Two lights that circle each other; [held] is how firmly they hold on to each other. */
internal class OrbitsFace(val on: Float, val held: Float, val color: Color) : LiveFace {
    override fun LiveShader.figures() {
        set("on", on)
        set("lk", held)
        set("col", color)
    }

    override fun DrawScope.plain(at: Offset, r: Float, time: Float, alpha: Float) {
        plainBall(at, r, color, 0.10f + 0.16f * on, alpha)
        val a = time * 1.5f
        val x = cos(a) * 0.74f * r
        val y = sin(a) * 0.31f * r + cos(a) * 0.38f * r
        val first = Offset(at.x + x, at.y - y)
        val second = Offset(at.x - x, at.y + y)
        drawLine(color, first, second, r * 0.05f, StrokeCap.Round, alpha = 0.55f * held * alpha)
        for (light in listOf(first, second)) {
            drawCircle(glow(color, light, r * 0.34f, 0.85f * on), r * 0.34f, light, alpha)
            drawCircle(CockpitLivePalette.White, r * 0.06f, light, on * alpha)
        }
    }
}

/** Rings that leave a bell, a tense string, or still water under a moon; [hit] is a change just made. */
internal class SoundFace(
    val ringer: Float,
    val vibrate: Float,
    val silent: Float,
    val ringerColor: Color = GlassPalette.SuccessGreen,
    val vibrateColor: Color = GlassPalette.PrimaryCyan,
    val silentColor: Color = GlassPalette.SecondaryViolet,
    val hit: Float = 0f,
) : LiveFace {
    override fun LiveShader.figures() {
        set("w", ringer, vibrate, silent)
        set("cr", ringerColor)
        set("cv", vibrateColor)
        set("cs", silentColor)
        set("hit", hit)
    }

    override fun DrawScope.plain(at: Offset, r: Float, time: Float, alpha: Float) {
        val tone = if (ringer > 0.5f) ringerColor else if (vibrate > 0.5f) vibrateColor else silentColor
        plainBall(at, r, tone, 0.10f + 0.12f * (ringer + vibrate + silent), alpha)
        for (i in 0 until 3) {
            val u = (time * 0.42f + i / 3f) % 1f
            drawCircle(ringerColor, r * (0.30f + 0.66f * u), at, 0.8f * ringer * (1f - u) * alpha, Stroke(r * 0.035f))
        }
        if (vibrate > 0f) {
            val string = Path()
            for (i in 0..24) {
                val x = i / 12f - 1f
                val y = 0.26f * sin(x * 9f) * (1f - x * x) * cos(time * 23f)
                val px = at.x + x * r * 0.92f
                val py = at.y + y * r
                if (i == 0) string.moveTo(px, py) else string.lineTo(px, py)
            }
            drawPath(string, vibrateColor, 0.75f * vibrate * alpha, Stroke(r * 0.04f, cap = StrokeCap.Round))
        }
        if (silent > 0f) {
            val water = at.y + r * 0.34f
            drawLine(silentColor, Offset(at.x - r * 0.90f, water), Offset(at.x + r * 0.90f, water), r * 0.03f, alpha = 0.6f * silent * alpha)
            val moon = Offset(at.x + r * 0.40f, at.y - r * 0.46f)
            drawCircle(CockpitLivePalette.White, r * 0.15f, moon, 0.8f * silent * alpha)
            drawCircle(LivingPalette.Obsidian, r * 0.13f, moon + Offset(r * 0.07f, -r * 0.05f), silent * alpha)
        }
    }
}

/** A lamp behind the glass, as bright as [level] from 0 to 1. */
internal class LampFace(val on: Float, level: Float, val color: Color) : LiveFace {
    val level = level.coerceIn(0f, 1f)

    override fun LiveShader.figures() {
        set("on", on)
        set("lvl", level)
        set("col", color)
    }

    override fun DrawScope.plain(at: Offset, r: Float, time: Float, alpha: Float) {
        plainBall(at, r, color, 0.10f * on, alpha)
        drawCircle(LivingPalette.Quiet, r * 0.62f, at, 0.20f * (1f - on) * alpha, Stroke(r * 0.05f))
        val light = on * (0.35f + 0.65f * level)
        drawCircle(
            Brush.radialGradient(
                0f to CockpitLivePalette.White.copy(alpha = 0.95f * light),
                0.32f to color.copy(alpha = 0.90f * light),
                1f to color.copy(alpha = 0.32f * light),
                center = at, radius = r,
            ),
            r, at, alpha,
        )
    }
}

/** A road by night. [run] is how far it has gone; [busy] sends a light round while something switches. */
internal class RoadFace(val on: Float, val run: Float, val busy: Float, val color: Color) : LiveFace {
    override fun LiveShader.figures() {
        set("on", on)
        set("run", run)
        set("busy", busy)
        set("col", color)
    }

    override fun DrawScope.plain(at: Offset, r: Float, time: Float, alpha: Float) {
        plainBall(at, r, color, 0.08f + 0.10f * on, alpha)
        val far = Offset(at.x, at.y - r * 0.10f)
        val light = (0.30f + 0.60f * on) * alpha
        drawCircle(glow(color, far, r * 0.55f, 0.45f), r * 0.55f, far, light)
        for (side in listOf(-1f, 1f)) {
            drawLine(color, far + Offset(side * r * 0.05f, 0f), Offset(at.x + side * r * 0.66f, at.y + r * 0.70f), r * 0.035f, alpha = light)
        }
        for (i in 0 until 3) {
            val u = (i / 3f + run) % 1f
            val y0 = far.y + r * 0.80f * u * u
            drawLine(CockpitLivePalette.White, Offset(at.x, y0), Offset(at.x, y0 + r * 0.16f * u), r * 0.05f * u + 1f, alpha = light * u)
        }
        if (busy > 0f) {
            drawArc(
                color, (time * 324f) % 360f, 110f, false, Offset(at.x - r * 0.8f, at.y - r * 0.8f), Size(1.6f * r, 1.6f * r),
                busy * alpha, Stroke(r * 0.05f, cap = StrokeCap.Round),
            )
        }
    }
}

/** A network as a globe. [down] and [up] are how far its traffic has travelled; [use] is 1 when the phone uses it. */
internal class GlobeFace(val down: Float, val up: Float, val use: Float) : LiveFace {
    private val air = lerp(LivingPalette.Edge, LivingPalette.Air, use)

    override fun LiveShader.figures() {
        set("dn", down)
        set("up", up)
        set("col", GlassPalette.SuccessGreen)
        set("col2", GlassPalette.PrimaryCyan)
        set("g", use)
        set("air", air)
    }

    override fun DrawScope.plain(at: Offset, r: Float, time: Float, alpha: Float) {
        plainBall(at, r, air, 0.14f + 0.30f * use, alpha)
        val line = Stroke(max(1f, r * 0.012f))
        val shade = (0.16f + 0.24f * use) * alpha
        for (i in 1..3) {
            val w = r * i / 3.4f
            drawOval(air, Offset(at.x - w, at.y - r), Size(2 * w, 2 * r), shade, line)
        }
        for (i in -2..2) {
            val y = i * 0.32f
            val half = r * kotlin.math.sqrt(1f - y * y)
            val traffic = i % 2 == 0
            val row = at.y + y * r
            drawLine(air, Offset(at.x - half, row), Offset(at.x + half, row), line.width, alpha = shade)
            val u = ((if (traffic) down else -up) * 0.9f + i * 0.37f).mod(1f)
            val x = at.x - half + 2 * half * u
            drawCircle(
                if (traffic) GlassPalette.SuccessGreen else GlassPalette.PrimaryCyan, r * 0.028f, Offset(x, row),
                use * sin(PI.toFloat() * u) * alpha,
            )
        }
    }
}

/** Liquid up to [level] from 0 to 1. Below 0 the ball is empty. [slosh] tilts its skin. */
internal class LiquidFace(
    val level: Float,
    val color: Color,
    val slosh: Float = 0f,
    val waves: Float = 1f,
    val flash: Float = 0f,
    val wordsWide: Float = 0.5f,
    val wordsHigh: Float = 0.45f,
) : LiveFace {
    override fun LiveShader.figures() {
        set("lvl", if (level <= 0f) -0.08f else 0.02f + 0.93f * level)
        set("run", 0f)
        set("dir", 1f)
        set("spd", 0.2f)
        set("col", color)
        set("slosh", slosh)
        set("amp", waves)
        set("flash", flash)
        set("on", 0f)
        set("txt", wordsWide, wordsHigh)
        set("ty", 0f)
    }

    override fun DrawScope.plain(at: Offset, r: Float, time: Float, alpha: Float) {
        plainBall(at, r, color, 0.10f, alpha)
        if (level <= 0f) return
        val top = at.y + r * (1f - 2f * (0.02f + 0.93f * level))
        val skin = Path()
        for (i in 0..24) {
            val x = i / 12f - 1f
            val y = top - r * (slosh * x * 0.34f + waves * 0.028f * sin(x * 4.3f + time * 2.3f))
            if (i == 0) skin.moveTo(at.x - r, y) else skin.lineTo(at.x + x * r, y)
        }
        val body = Path().apply {
            addPath(skin)
            lineTo(at.x + r, at.y + r)
            lineTo(at.x - r, at.y + r)
            close()
        }
        clipPath(circle(at, r * 0.985f)) {
            drawPath(
                body,
                Brush.verticalGradient(
                    0f to color.copy(alpha = 0.62f), 1f to color.copy(alpha = 0.16f), startY = top, endY = at.y + r,
                ),
                alpha,
            )
            drawPath(skin, color, 0.35f * alpha, Stroke(r * 0.07f))
            drawPath(skin, lerp(color, CockpitLivePalette.White, 0.55f), alpha, Stroke(r * 0.02f))
        }
    }
}

private fun circle(at: Offset, r: Float) = Path().apply { addOval(Rect(at, r)) }

private fun glow(color: Color, at: Offset, r: Float, strength: Float) = Brush.radialGradient(
    0f to color.copy(alpha = strength.coerceIn(0f, 1f)), 1f to color.copy(alpha = 0f), center = at, radius = max(r, 0.5f),
)

/** The dark glass every plain face stands on, with [light] of [tone] at its rim. */
private fun DrawScope.plainBall(at: Offset, r: Float, tone: Color, light: Float, alpha: Float) {
    drawCircle(LivingPalette.Obsidian, r, at, alpha)
    drawCircle(
        Brush.radialGradient(
            0f to tone.copy(alpha = light * 0.35f), 0.7f to tone.copy(alpha = light * 0.6f), 1f to tone.copy(alpha = light),
            center = at, radius = r,
        ),
        r, at, alpha,
    )
}

/** Draws [face] as a ball at [at], with its shader where shaders run and with plain drawing elsewhere. */
internal fun DrawScope.livingFace(shader: LiveShader?, face: LiveFace, at: Offset, r: Float, time: Float, alpha: Float = 1f) {
    if (alpha <= 0.003f || r < 1f) return
    if (shader != null && shadersRun()) {
        shader.set("ctr", at.x, at.y)
        shader.set("R", r)
        shader.set("time", time)
        with(face) { shader.figures() }
        drawCircle(shader.brush, r + 1f, at, alpha)
    } else {
        with(face) { plain(at, r, time, alpha) }
    }
}

/**
 * Draws what follows at half size on a layer of its own and shows it at full size: a quarter of
 * the pixels for a light that is soft anyway.
 */
internal fun Modifier.drawnAtHalfSize(): Modifier = layout { measurable, constraints ->
    val w = constraints.maxWidth
    val h = constraints.maxHeight
    val small = measurable.measure(Constraints.fixed((w + 1) / 2, (h + 1) / 2))
    layout(w, h) {
        small.placeWithLayer(0, 0) {
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = 2f
            scaleY = 2f
            compositingStrategy = CompositingStrategy.Offscreen
        }
    }
}

/** One glass ball: [face] inside, a rim of [rim] round it, and [over] (its sign) on top, sharp. */
@Composable
internal fun LivingBall(
    source: String,
    size: Dp,
    time: State<Long>,
    rim: () -> Color,
    modifier: Modifier = Modifier,
    face: () -> LiveFace,
    over: DrawScope.(Offset, Float) -> Unit = { _, _ -> },
    content: @Composable BoxScope.() -> Unit = {},
) {
    val shader = rememberLiveShader(source)
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val at = center + Offset(0f, this.size.height * 0.07f)
            drawCircle(glow(CockpitLivePalette.Oled, at, this.size.width * 0.60f, 0.75f), this.size.width * 0.60f, at)
        }
        Canvas(Modifier.fillMaxSize().drawnAtHalfSize()) {
            livingFace(shader, face(), center, this.size.minDimension / 2f, time.value / 1_000f)
        }
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2f
            drawCircle(rim(), r - Tokens.Living.Rim.toPx() / 2f, center, style = Stroke(Tokens.Living.Rim.toPx()))
            over(center, r)
        }
        content()
    }
}

// ---------------------------------------------------------------------------------------------
// Words
// ---------------------------------------------------------------------------------------------

/** One line of text that gets smaller, down to [Tokens.Living.SMALLEST_TEXT] of its size, before it is cut. */
@Composable
internal fun LivingFitText(
    text: AnnotatedString,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.Start,
    smallest: Float = Tokens.Living.SMALLEST_TEXT,
) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(
        modifier,
        contentAlignment = when (align) {
            TextAlign.Center -> Alignment.Center
            TextAlign.End -> Alignment.CenterEnd
            else -> Alignment.CenterStart
        },
    ) {
        val room = constraints.maxWidth
        val fitted = remember(text, style, room, measurer, smallest) {
            var scale = 1f
            fun at(k: Float) = style.copy(fontSize = style.fontSize * k, lineHeight = style.lineHeight * k)
            while (scale > smallest &&
                measurer.measure(text, at(scale), softWrap = false, maxLines = 1).size.width > room
            ) {
                scale -= 0.04f
            }
            at(scale)
        }
        Text(text, color = color, style = fitted, textAlign = align, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun LivingFitText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.Start,
    smallest: Float = Tokens.Living.SMALLEST_TEXT,
) = LivingFitText(AnnotatedString(text), style, color, modifier, align, smallest)

/** A value that changes: the old word leaves upwards while the new one comes from below. */
@Composable
internal fun LivingValue(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.Center,
) {
    if (LocalMotionLevel.current == MotionLevel.STILL || !MotionKit.playEntrances) {
        LivingFitText(text, style, color, modifier, align)
        return
    }
    AnimatedContent(
        targetState = text,
        transitionSpec = {
            (slideInVertically(tween(Tokens.Living.WORD_MS)) { it / 2 } + fadeIn(tween(Tokens.Living.WORD_MS))) togetherWith
                (slideOutVertically(tween(Tokens.Living.WORD_MS)) { -it / 2 } + fadeOut(tween(Tokens.Living.WORD_MS / 2)))
        },
        modifier = modifier,
        label = "living-value",
    ) { word -> LivingFitText(word, style, color, Modifier.fillMaxWidth(), align) }
}

// ---------------------------------------------------------------------------------------------
// Controls
// ---------------------------------------------------------------------------------------------

/**
 * A round switch: the living ball, its name and its state in words. The whole column is the touch
 * area. [spill] is light that falls from the ball on the panel round it (a torch that is on).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LivingSwitch(
    name: String,
    value: String,
    source: String,
    ball: Dp,
    time: State<Long>,
    rim: () -> Color,
    face: () -> LiveFace,
    over: DrawScope.(Offset, Float) -> Unit,
    clickLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    longClickLabel: String? = null,
    description: String = "$name, $value",
    spill: () -> Pair<Color, Float>? = { null },
) {
    val haptics = rememberAppHaptics()
    Column(
        modifier
            .drawBehind {
                val (tone, strength) = spill() ?: return@drawBehind
                if (strength <= 0f) return@drawBehind
                val at = Offset(size.width / 2f, ball.toPx() / 2f)
                val reach = ball.toPx() * 1.45f
                drawCircle(glow(tone, at, reach, 0.45f * strength), reach, at)
            }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClickLabel = clickLabel,
                onLongClickLabel = longClickLabel,
                onLongClick = onLongClick?.let {
                    {
                        haptics.confirm()
                        it()
                    }
                },
                onClick = {
                    haptics.tick()
                    onClick()
                },
            )
            .semantics(mergeDescendants = true) { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LivingBall(source, ball, time, rim, Modifier.pressSpring(), face, over)
        LivingFitText(
            name, MaterialTheme.typography.labelSmall, LivingPalette.Quiet,
            Modifier.fillMaxWidth().padding(top = Tokens.Snug), TextAlign.Center,
        )
        LivingValue(
            value, MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), valueColor, Modifier.fillMaxWidth(),
        )
    }
}

/**
 * A bar of light: [level] from 0 to 1 of it glows in [tone], brighter as it rises. A tap or a
 * slide anywhere on it sets the level. The caller adds the semantics (range and set action).
 */
@Composable
internal fun LivingLightBar(
    level: Float,
    tone: Color,
    time: State<Long>,
    sign: LivingSign,
    modifier: Modifier = Modifier,
    onLevel: ((Float) -> Unit)? = null,
    label: String? = null,
) {
    val shown by animateFloatAsState(level.coerceIn(0f, 1f), AppMotion.spec(Tokens.Living.BAR_MS), label = "living-bar")
    val set by rememberUpdatedState(onLevel)
    var width by remember { mutableFloatStateOf(1f) }
    // The knob's middle is under the finger, so its half width at each end belongs to the ends.
    fun levelAt(x: Float, height: Int) = ((x - height / 2f) / (width - height).coerceAtLeast(1f)).coerceIn(0f, 1f)
    Box(
        modifier
            .height(Tokens.Living.BarHeight)
            .clip(Tokens.PillShape)
            .onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }
            .then(
                if (onLevel == null) Modifier else Modifier
                    .pointerInput(Unit) { detectTapGestures { set?.invoke(levelAt(it.x, size.height)) } }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            set?.invoke(levelAt(change.position.x, size.height))
                        }
                    },
            ),
    ) {
        Canvas(Modifier.fillMaxSize()) { drawLightBar(shown, tone, time.value / 1_000f, sign) }
        if (label != null) {
            val left = shown > 0.72f
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                modifier = Modifier
                    .align(if (left) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(start = Tokens.EmptyState, end = Tokens.Medium),
            )
        }
    }
}

private fun DrawScope.drawLightBar(level: Float, tone: Color, time: Float, sign: LivingSign) {
    val h = size.height
    val x = h + (size.width - h) * level
    val strength = 0.25f + 0.75f * level
    val round = CornerRadius(h / 2f)
    drawRoundRect(LivingPalette.Obsidian, cornerRadius = round, alpha = 0.92f)
    drawRoundRect(
        Brush.horizontalGradient(
            0f to tone.copy(alpha = 0.22f), 1f to lerp(tone, CockpitLivePalette.White, 0.15f * level).copy(alpha = 0.45f + 0.5f * strength),
            startX = 0f, endX = x,
        ),
        size = Size(x, h), cornerRadius = round,
    )
    val knob = Offset(x - h / 2f, h / 2f)
    drawCircle(glow(LivingPalette.LampWhite, knob, h * 0.9f, 0.7f * strength), h * 0.9f, knob)
    for (i in 0 until 8) {
        val u = (time * (0.16f + 0.03f * (i % 3)) + i * 0.29f) % 1f
        val y = h * (0.2f + 0.6f * ((i * 0.41f) % 1f))
        drawCircle(LivingPalette.LampWhite, h * 0.028f, Offset(u * (x - h / 2f), y), 0.5f * sin(PI.toFloat() * u))
    }
    drawRoundRect(tone, cornerRadius = round, alpha = 0.45f + 0.35f * level, style = Stroke(Tokens.Living.Rim.toPx()))
    drawCircle(LivingPalette.LampWhite, h / 2f - Tokens.Tiny.toPx(), knob)
    livingSign(sign, knob, h * 0.44f, LivingPalette.LampInk, level = level)
}

/** A thin rule with marks, as on a gauge. */
@Composable
internal fun LivingRuler(modifier: Modifier = Modifier, shown: () -> Float = { 1f }) {
    Canvas(modifier.fillMaxWidth().height(Tokens.Small)) {
        val end = size.width * shown().coerceIn(0f, 1f)
        val y = size.height
        val w = Tokens.Living.Hair.toPx()
        drawLine(GlassPalette.PrimaryCyan, Offset(0f, y), Offset(end, y), w, alpha = 0.34f)
        for (i in 0..16) {
            val x = size.width * i / 16f
            if (x > end + 1f) break
            drawLine(GlassPalette.PrimaryCyan, Offset(x, y), Offset(x, y - size.height * if (i % 8 == 0) 0.55f else 0.3f), w, alpha = 0.55f)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// The panel's own glass and its liquid
// ---------------------------------------------------------------------------------------------

/**
 * The panel's glass: the shared [glass] over a dark layer of [cover], and a slow lamp of [lamp]
 * at [lampAt] (parts of the width and height). [cover] rises when Android can't blur what is
 * behind, so the words never have to be read against it.
 */
internal fun Modifier.livingBody(shape: Shape, cover: Float, lamp: Color, lampAt: Offset = Offset(0.8f, 0.3f)): Modifier = this
    .background(LivingPalette.Obsidian.copy(alpha = cover.coerceIn(0f, 1f)), shape)
    .glass(shape = shape, level = GlassLevel.Island)
    .background(
        brush = object : androidx.compose.ui.graphics.ShaderBrush() {
            override fun createShader(size: Size) = androidx.compose.ui.graphics.RadialGradientShader(
                center = Offset(size.width * lampAt.x, size.height * lampAt.y),
                radius = max(size.width * 0.5f, 1f),
                colors = listOf(lamp.copy(alpha = 0.18f), lamp.copy(alpha = 0f)),
            )
        },
        shape = shape,
    )
    .border(
        Tokens.Hairline,
        Brush.verticalGradient(listOf(GlassPalette.PrimaryCyan.copy(alpha = 0.40f), GlassPalette.PrimaryCyan.copy(alpha = 0.62f))),
        shape,
    )

/** A flat part inside the panel for what is going on now, edged in [tone]. */
internal fun Modifier.livingSlab(tone: Color, shape: Shape = Tokens.Living.SlabShape): Modifier = this
    .clip(shape)
    .background(LivingPalette.Obsidian.copy(alpha = 0.55f), shape)
    .border(Tokens.Hairline, tone.copy(alpha = 0.5f), shape)

/** Whether this phone can draw [LivingLiquid]; without it a panel's plain glass grows instead. */
internal fun liquidRuns(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

/** Where the liquid stands now, in pixels of the box that draws it. */
internal class LiquidShape(
    val body: Rect,
    val corner: Float,
    /** The island the body hangs from, or null when it comes from a [drop]. */
    val island: Rect? = null,
    val drop: Rect? = null,
    /** 1 while it moves fast, 0 when it has come to rest. */
    val rough: Float,
    val alpha: Float,
)

/**
 * One body of black liquid glass. Draws nothing, and asks for nothing, while [shape] gives null.
 * Without shaders there is no liquid: the panel's plain glass grows instead.
 */
@Composable
internal fun LivingLiquid(modifier: Modifier, time: State<Long>, shape: () -> LiquidShape?) {
    val shader = rememberLiveShader(LIVE_BODY) ?: return
    Canvas(modifier.drawnAtHalfSize()) {
        val s = shape() ?: return@Canvas
        if (s.alpha <= 0.003f || s.body.width < 2f || !shadersRun()) return@Canvas
        // The program's own unit is a third of a dp; the layer is half size.
        val unit = density / 3f
        val t = time.value / 1_000f
        fun rect(name: String, r: Rect) = shader.set(name, r.left / unit, r.top / unit, r.right / unit, r.bottom / unit)
        rect("isl", s.island ?: Rect(0f, 0f, unit, unit))
        shader.set("isr", (s.island?.height ?: 0f) / unit / 2f)
        shader.set("isw", if (s.island != null) 1f else 0f)
        shader.set("k", 26f)
        val hx = s.body.width / 2f / unit
        val hy = s.body.height / 2f / unit
        shader.set("lens", s.body.center.x / unit, s.body.center.y / unit, hx, hy)
        shader.set("lr", min(s.corner / unit, min(hx, hy)))
        shader.set("lw", 1f)
        shader.set("wob", 0.006f * s.rough * sin(t * 7f), 0.010f * s.rough, 0.005f * s.rough)
        shader.set("wph", t * 4f)
        shader.set("col", GlassPalette.PrimaryCyan)
        shader.set("bev", 52f)
        shader.set("time", t)
        shader.set("alpha", s.alpha)
        shader.set("rough", s.rough)
        shader.set("line", 1f)
        val d = s.drop
        if (d == null) shader.set("drop", 0f, 0f, 0f, 1f)
        else shader.set("drop", d.center.x / unit, d.center.y / unit, d.width / 2f / unit, 1f)
        scale(unit / 2f, Offset.Zero) {
            drawRect(shader.brush, size = Size(size.width * 2f / unit, size.height * 2f / unit))
        }
    }
}

/**
 * One light that runs round the border both ways from [from] (a point of the box) while [progress]
 * goes from 0 to 1, once, as a panel opens.
 */
internal fun Modifier.livingBorderLight(progress: () -> Float, corner: Dp, from: (Size) -> Offset): Modifier = drawWithContent {
    drawContent()
    val u = progress()
    if (u <= 0f || u >= 1f) return@drawWithContent
    val r = min(corner.toPx(), size.minDimension / 2f)
    val outline = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(r))) }
    val measure = PathMeasure().apply { setPath(outline, false) }
    val length = measure.length
    if (length <= 0f) return@drawWithContent
    val origin = from(size)
    // The nearest of a few hundred points is near enough for where a light sets off.
    var start = 0f
    var nearest = Float.MAX_VALUE
    for (i in 0 until 240) {
        val d = (measure.getPosition(length * i / 240f) - origin).getDistanceSquared()
        if (d < nearest) {
            nearest = d
            start = length * i / 240f
        }
    }
    val strength = (u * 8f).coerceAtMost(1f) * ((1f - u) * 4f).coerceAtMost(1f)
    val head = length / 2f * (u * u * (3f - 2f * u))
    val tail = length * 0.10f
    for (way in listOf(1f, -1f)) {
        for (i in 0 until 10) {
            val a = start + way * (head - tail * i / 10f).coerceAtLeast(0f)
            val b = start + way * (head - tail * (i + 1) / 10f).coerceAtLeast(0f)
            val p = measure.getPosition(a.mod(length))
            val q = measure.getPosition(b.mod(length))
            val fade = (1f - i / 10f) * strength
            drawLine(GlassPalette.PrimaryCyan, p, q, 7.dp.toPx(), StrokeCap.Round, alpha = 0.12f * fade)
            drawLine(GlassPalette.PrimaryCyan, p, q, 3.dp.toPx(), StrokeCap.Round, alpha = 0.35f * fade)
            drawLine(CockpitLivePalette.White, p, q, 1.2.dp.toPx(), StrokeCap.Round, alpha = fade)
        }
    }
}

/** How far part [index] of a panel has arrived, [seconds] after it began to open: 0 to 1. */
internal fun arrival(seconds: Float, index: Float): Float {
    val u = ((seconds - Tokens.Living.ARRIVE_AFTER_S - Tokens.Living.ARRIVE_STEP_S * index) / Tokens.Living.ARRIVE_S).coerceIn(0f, 1f)
    val left = 1f - u
    return 1f - left * left * left
}

/** Fades and lifts part [index] of a panel into place. [seconds] is read while drawing. */
internal fun Modifier.arrives(index: Float, seconds: () -> Float): Modifier = this.then(
    Modifier.composedLayer { arrival(seconds(), index) },
)

private fun Modifier.composedLayer(arrived: () -> Float): Modifier = layout { measurable, constraints ->
    val placed = measurable.measure(constraints)
    layout(placed.width, placed.height) {
        placed.placeWithLayer(0, 0) {
            val v = arrived()
            alpha = v
            translationY = 11.dp.toPx() * (1f - v)
        }
    }
}

/** 0 to 1 while [t] goes from [begin] on for [length] seconds, soft at both ends. */
internal fun livingRamp(t: Float, begin: Float, length: Float): Float {
    val u = ((t - begin) / length).coerceIn(0f, 1f)
    return u * u * (3f - 2f * u)
}

/** Where a spring of [hz] and [damping] stands [t] seconds after release, from 0 to 1. */
internal fun livingSpringAt(t: Float, hz: Float, damping: Float): Float {
    if (t <= 0f) return 0f
    val w = 2f * PI.toFloat() * hz
    val turn = w * sqrt((1f - damping * damping).coerceAtLeast(0.0001f))
    return 1f - exp(-damping * w * t) * (cos(turn * t) + damping * w / turn * sin(turn * t))
}

/**
 * A pill-shaped choice row where one drop of light slides behind the selected option.
 * Drawn at [trackHeight] inside a touch target at least [Tokens.TouchTarget] tall.
 */
@Composable
internal fun <T> LivingChoice(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    trackHeight: Dp = Tokens.SidePill.ChoiceHeight,
    optionTag: ((T) -> String)? = null,
) {
    if (options.isEmpty()) return
    val haptics = rememberAppHaptics()
    val count = options.size
    val selectedIndex = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val calm = LocalMotionLevel.current == MotionLevel.STILL || !MotionKit.playEntrances
    val position by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = if (calm) androidx.compose.animation.core.snap() else AppMotion.spec(Tokens.Living.WORD_MS),
        label = "living-choice",
    )
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(maxOf(Tokens.TouchTarget, trackHeight)),
        contentAlignment = Alignment.Center,
    ) {
        val innerWidth = maxWidth
        val slotWidth = innerWidth / count
        val pad = 2.dp
        Box(
            Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(Tokens.PillShape)
                .background(PillPalette.ChoiceTrack, Tokens.PillShape)
                .border(Tokens.Hairline, PillPalette.SearchBorder, Tokens.PillShape),
        ) {
            Box(
                Modifier
                    .padding(vertical = pad)
                    .fillMaxHeight()
                    .width((slotWidth - pad * 2).coerceAtLeast(0.dp))
                    .offset {
                        val xPx = (slotWidth * position + pad).toPx()
                        IntOffset(xPx.roundToInt(), 0)
                    }
                    .clip(Tokens.PillShape)
                    .background(
                        Brush.horizontalGradient(listOf(PillPalette.ChoiceDrop, PillPalette.ChoiceDropEnd)),
                        Tokens.PillShape,
                    )
                    .border(Tokens.Hairline, PillPalette.ChoiceDropEdge.copy(alpha = 0.55f), Tokens.PillShape),
            )
            Row(Modifier.fillMaxSize()) {
                for ((idx, entry) in options.withIndex()) {
                    val isSelected = idx == selectedIndex
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        LivingFitText(
                            text = entry.second,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (isSelected) MaterialTheme.colorScheme.onSurface else LivingPalette.Quiet,
                            modifier = Modifier.padding(horizontal = Tokens.Small),
                            align = TextAlign.Center,
                        )
                    }
                }
            }
        }
        // Full 48 dp touch layer over the 30 dp visual track.
        Row(Modifier.fillMaxSize()) {
            for ((value, label) in options) {
                val isSelected = value == selected
                val tag = optionTag?.invoke(value)
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .then(if (tag != null) Modifier.testTag(tag) else Modifier)
                        .selectable(
                            selected = isSelected,
                            role = Role.Tab,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                if (!isSelected) {
                                    haptics.tick()
                                    onSelect(value)
                                }
                            },
                        )
                        .semantics { contentDescription = label },
                )
            }
        }
    }
}
