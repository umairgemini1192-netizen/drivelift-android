package com.drivelift.app.feature.volumebubble

import android.media.AudioManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.drivelift.app.feature.cockpit.ui.livingScale
import com.drivelift.app.feature.cockpit.ui.rememberLivingClock
import com.drivelift.app.ui.AppMotion
import com.drivelift.app.ui.CockpitLivePalette
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LIVE_LIQUID
import com.drivelift.app.ui.LIVE_SOUND
import com.drivelift.app.ui.LiquidFace
import com.drivelift.app.ui.LiquidShape
import com.drivelift.app.ui.LivingFitText
import com.drivelift.app.ui.LivingLightBar
import com.drivelift.app.ui.LivingLiquid
import com.drivelift.app.ui.LivingPalette
import com.drivelift.app.ui.LivingRuler
import com.drivelift.app.ui.LivingSign
import com.drivelift.app.ui.LivingSwitch
import com.drivelift.app.ui.LivingValue
import com.drivelift.app.ui.LocalMotionLevel
import com.drivelift.app.ui.MotionKit
import com.drivelift.app.ui.MotionLevel
import com.drivelift.app.ui.SoundFace
import com.drivelift.app.ui.TABULAR_DIGITS
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.arrives
import com.drivelift.app.ui.drawnAtHalfSize
import com.drivelift.app.ui.liquidRuns
import com.drivelift.app.ui.livingBody
import com.drivelift.app.ui.livingBorderLight
import com.drivelift.app.ui.livingFace
import com.drivelift.app.ui.livingSign
import com.drivelift.app.ui.livingSlab
import com.drivelift.app.ui.rememberAppHaptics
import com.drivelift.app.ui.rememberLiveShader
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Volume and brightness, of one family with the open Cockpit (owner request, 31 December 2026:
 * "This also needs to be changed completely"). The level in use is a big ball of liquid with a
 * mark for each of its steps; touch another and the two trade places. Slide up or down on a ball,
 * or round its ring. Brightness is a bar of light.
 *
 * The panel grows out of [start] and flows back into it. [leave] sends it back from outside, and
 * [onClose] is called once it has gone.
 */
@Composable
fun VolumePanel(
    reader: VolumeReader,
    onClose: () -> Unit,
    onNotice: (String) -> Unit = {},
    brightness: BrightnessControl? = null,
    onAllowBrightness: () -> Unit = {},
    changes: Int = 0,
    /** Opens Android's Do Not Disturb access screen, which Silent needs. */
    onAllowSilent: () -> Unit = {},
    start: PanelStart? = null,
    leave: Boolean = false,
    blursBehind: Boolean = true,
    /** How much of the panel is there, 0 to 1, for the blur of the window behind it. */
    onMorph: (Float) -> Unit = {},
) {
    val level = LocalMotionLevel.current
    val flows = MotionKit.playEntrances && level != MotionLevel.STILL
    // In Battery Saver or on a warm phone the plain glass grows instead, in a fraction of the time.
    val liquid = flows && level == MotionLevel.FULL && liquidRuns()
    val openMs = if (level == MotionLevel.CALM) Tokens.Living.CALM_MS * 2 else Tokens.Living.OPEN_MS
    val gatherMs = if (level == MotionLevel.CALM) Tokens.Living.CALM_MS else Tokens.Living.GATHER_MS
    var leaving by remember { mutableStateOf(false) }
    val goes = leaving || leave
    val time = remember { Animatable(if (flows) 0f else Tokens.Living.OPEN_SECONDS) }
    var closing by remember { mutableStateOf(false) }
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(goes) {
        if (goes) {
            if (flows) {
                closing = true
                time.snapTo(0f)
                time.animateTo(Tokens.Living.GATHER_MS / 1_000f, tween(gatherMs, easing = LinearEasing))
            }
            close()
        } else {
            if (closing) {
                closing = false
                time.snapTo(0f)
            }
            if (time.value < Tokens.Living.OPEN_SECONDS) time.animateTo(Tokens.Living.OPEN_SECONDS, tween(openMs, easing = LinearEasing))
        }
    }
    val settled by remember { derivedStateOf { !closing && time.value >= Tokens.Living.OPEN_SECONDS } }
    val report by rememberUpdatedState(onMorph)
    LaunchedEffect(Unit) {
        snapshotFlow { if (closing) 1f - ramp(time.value, 0.10f, 0.42f) else if (flows) ramp(time.value, 0.02f, 0.42f) else 1f }.collect { report(it) }
    }

    val density = LocalDensity.current
    val view = LocalView.current
    var touches by remember { mutableIntStateOf(0) }
    val clock = rememberLivingClock(touches)
    var room by remember { mutableStateOf(Rect.Zero) }
    // The panel's own place, and how far down in it the big ball stands.
    var rest by remember { mutableStateOf(Rect.Zero) }
    var ballAt by remember { mutableFloatStateOf(0f) }
    val from = remember(start, room) {
        val at = IntArray(2).also(view::getLocationOnScreen)
        start?.movedBy(Offset(-at[0].toFloat(), -at[1].toFloat()))
            ?: with(density) {
                val r = Tokens.TouchTarget.toPx() / 2f
                PanelStart(Rect(Offset(room.width - r, room.height / 3f), r), r)
            }
    }
    val radius = with(density) { Tokens.Living.PanelRadius.toPx() }

    /** Where the glass is now, between [from] and [rest]. */
    fun body(): Rect {
        if (settled) return rest
        val t = time.value
        val wide: Float
        val tall: Float
        if (closing) {
            wide = 1f - ramp(t, 0.06f, 0.50f)
            tall = 1f - ramp(t, 0f, 0.46f)
        } else {
            wide = springAt(t - 0.01f, Tokens.Living.SPREAD_WIDE_HZ, Tokens.Living.SPREAD_WIDE_DAMPING)
            tall = springAt(t - 0.07f, Tokens.Living.SPREAD_TALL_HZ, Tokens.Living.SPREAD_TALL_DAMPING)
        }
        fun mix(a: Float, b: Float, k: Float) = a + (b - a) * k
        val box = from.box
        // The edge it comes from stays where it is; only the far side swings past its place.
        val rightSide = box.center.x > rest.center.x
        return Rect(
            mix(box.left, rest.left, if (rightSide) wide else min(wide, 1f)), mix(box.top, rest.top, tall),
            mix(box.right, rest.right, if (rightSide) min(wide, 1f) else wide), mix(box.bottom, rest.bottom, tall),
        )
    }
    fun corner(): Float = if (settled) radius else {
        val k = ((body().width - from.box.width) / (rest.width - from.box.width).coerceAtLeast(1f)).coerceIn(0f, 1f)
        from.corner + (radius - from.corner) * k
    }
    fun clearAt(): Float = when {
        !flows || settled -> 1f
        !liquid -> if (closing) 1f - ramp(time.value, 0.44f, 0.18f) else ramp(time.value, 0f, 0.08f)
        closing -> 1f - ramp(time.value, 0f, 0.16f)
        else -> ramp(time.value, 0.34f, 0.36f)
    }

    val outside = remember { MutableInteractionSource() }
    val dim = if (blursBehind) Tokens.Living.DIM_BLUR else Tokens.Living.DIM_NO_BLUR
    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { room = Rect(Offset.Zero, Size(it.size.width.toFloat(), it.size.height.toFloat())) }
            .drawWithContent {
                val shown = if (closing) 1f - ramp(time.value, 0.10f, 0.42f) else if (flows) ramp(time.value, 0.02f, 0.42f) else 1f
                drawRect(CockpitLivePalette.Oled, alpha = dim * shown)
                drawContent()
            }
            .clickable(interactionSource = outside, indication = null) { leaving = true }
            .testTag("volume-panel-scrim"),
    ) {
        if (liquid && !settled) {
            LivingLiquid(Modifier.fillMaxSize(), clock) {
                val t = time.value
                val glass = clearAt()
                val gone = if (closing) 1f - ramp(t, 0.50f, 0.14f) else 1f
                val rough = if (closing) ramp(t, 0.02f, 0.14f) * (1f - ramp(t, 0.42f, 0.20f)) else (1f - ramp(t, 0.30f, 0.42f)) * ramp(t, 0f, 0.08f)
                val left = if (closing) 0f else 1f - ramp(t, 0.12f, 0.30f)
                if (rest == Rect.Zero) null else LiquidShape(
                    body = body(), corner = corner(), rough = rough, alpha = (1f - glass * glass) * gone,
                    drop = from.box.takeIf { left > 0.01f }?.let { Rect(it.center, min(it.width, it.height) / 2f * left) },
                )
            }
        }
        val lamp = remember { mutableStateOf(GlassPalette.PrimaryCyan) }
        // The glass, sized and placed by hand while it moves.
        Box(
            Modifier
                .layout { measurable, _ ->
                    val b = if (rest == Rect.Zero) Rect.Zero else body()
                    val placed = measurable.measure(Constraints.fixed(b.width.roundToInt().coerceAtLeast(0), b.height.roundToInt().coerceAtLeast(0)))
                    layout(placed.width, placed.height) { placed.place(b.left.roundToInt(), b.top.roundToInt()) }
                }
                .graphicsLayer { alpha = clearAt() }
                .livingBorderLight({ if (closing || !flows) 1f else (time.value - 0.12f) / Tokens.Living.BORDER_LIGHT_S }, Tokens.Living.PanelRadius) {
                    Offset(if (from.box.center.x > rest.center.x) it.width else 0f, (from.box.center.y - rest.top).coerceIn(0f, it.height))
                }
                .livingBody(
                    Tokens.Living.PanelShape, if (blursBehind) Tokens.Living.VOLUME_COVER else Tokens.Living.VOLUME_COVER_NO_BLUR,
                    lamp.value, Offset(0.5f, 0.32f),
                ),
        )
        Box(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = Tokens.Gutter, vertical = Tokens.Small),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    // The big ball stands level with what was touched, pushed back where the screen ends.
                    .layout { measurable, limits ->
                        val placed = measurable.measure(limits.copy(minHeight = 0, maxWidth = min(limits.maxWidth, Tokens.Living.PanelWidth.roundToPx())))
                        val free = (limits.maxHeight - placed.height).coerceAtLeast(0)
                        layout(placed.width, limits.maxHeight) {
                            val above = coordinates?.positionInRoot()?.y ?: 0f
                            placed.place(0, (from.box.center.y - above - ballAt).roundToInt().coerceIn(0, free))
                        }
                    }
                    .onGloballyPositioned {
                        val at = it.positionInRoot()
                        rest = Rect(at, Size(it.size.width.toFloat(), it.size.height.toFloat()))
                    }
                    .fillMaxWidth()
                    .drawWithContent {
                        if (settled) drawContent() else {
                            val b = body().translate(-rest.topLeft)
                            clipPath(Path().apply { addRoundRect(RoundRect(b, CornerRadius(corner()))) }) { this@drawWithContent.drawContent() }
                        }
                    }
                    .graphicsLayer { alpha = if (closing) 1f - ramp(time.value, 0f, 0.17f) else 1f }
                    .clip(Tokens.Living.PanelShape)
                    // Swallow taps on the sheet itself so they do not close the panel.
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            touches++
                        }
                    }
                    .testTag("volume-panel"),
            ) {
                val opened = { if (closing) Tokens.Living.OPEN_SECONDS else time.value }
                VolumePanelContent(
                    reader, brightness, changes, clock, opened, onNotice, onAllowSilent, onAllowBrightness,
                    onDone = { leaving = true }, onLamp = { lamp.value = it }, onBallAt = { ballAt = it },
                )
            }
        }
    }
}

/** 0 to 1 while [t] goes from [begin] on for [length] seconds, soft at both ends. */
private fun ramp(t: Float, begin: Float, length: Float): Float {
    val u = ((t - begin) / length).coerceIn(0f, 1f)
    return u * u * (3f - 2f * u)
}

/** Where a spring of [hz] and [damping] stands [t] seconds after it was let go, on its way from 0 to 1. */
private fun springAt(t: Float, hz: Float, damping: Float): Float {
    if (t <= 0f) return 0f
    val w = 2f * PI.toFloat() * hz
    val turn = w * sqrt(1f - damping * damping)
    return 1f - exp(-damping * w * t) * (cos(turn * t) + damping * w / turn * sin(turn * t))
}

private val PanelStream.tone: Color
    get() = when (this) {
        PanelStream.CALL -> GlassPalette.SuccessGreen
        PanelStream.MEDIA -> GlassPalette.PrimaryCyan
        PanelStream.RING -> GlassPalette.SecondaryViolet
        PanelStream.NOTIFICATION -> LivingPalette.Sky
        PanelStream.ALARM -> LivingPalette.Alarm
    }

private val PanelStream.sign: LivingSign
    get() = when (this) {
        PanelStream.CALL -> LivingSign.PHONE
        PanelStream.MEDIA -> LivingSign.SPEAKER
        PanelStream.RING -> LivingSign.BELL
        PanelStream.NOTIFICATION -> LivingSign.MESSAGE
        PanelStream.ALARM -> LivingSign.ALARM
    }

/** Longer notices lead somewhere or explain a refusal, so they stay a toast; the rest roll in here. */
internal const val SHORT_NOTICE = 36

@Composable
private fun VolumePanelContent(
    reader: VolumeReader,
    brightness: BrightnessControl?,
    changes: Int,
    clock: State<Long>,
    opened: () -> Float,
    onNotice: (String) -> Unit,
    onAllowSilent: () -> Unit,
    onAllowBrightness: () -> Unit,
    onDone: () -> Unit,
    onLamp: (Color) -> Unit,
    onBallAt: (Float) -> Unit,
) {
    var muted by remember { mutableStateOf(reader.mediaMuted()) }
    var ringer by remember { mutableIntStateOf(reader.ringerMode()) }
    val levels = remember { mutableStateMapOf<PanelStream, Int>().apply { PanelStream.entries.forEach { put(it, reader.level(it)) } } }
    fun read() {
        muted = reader.mediaMuted()
        ringer = reader.ringerMode()
        PanelStream.entries.forEach { levels[it] = reader.level(it) }
    }
    // The volume keys and other apps change volumes while the panel shows.
    LaunchedEffect(changes) { read() }

    var notice by remember { mutableStateOf<String?>(null) }
    var notices by remember { mutableIntStateOf(0) }
    LaunchedEffect(notices) {
        if (notice == null) return@LaunchedEffect
        delay(Tokens.Living.NOTICE_MS)
        notice = null
    }
    val say = { text: String ->
        if (text.length <= SHORT_NOTICE) {
            notice = text
            notices++
        }
        onNotice(text)
    }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = Tokens.Gutter, end = Tokens.Gutter, top = Tokens.Tiny, bottom = Tokens.Gutter),
    ) {
        PanelHeader(notice, statusLine(ringer, muted), onDone, Modifier.arrives(0f, opened))
        LevelStage(reader, levels, muted, clock, opened, onLamp, Modifier.onGloballyPositioned { stage ->
            // Up to the panel's own top, whatever the header's words needed.
            onBallAt((stage.parentLayoutCoordinates?.positionInRoot()?.y ?: 0f).let { stage.positionInRoot().y - it } + stage.size.height / 2f)
        })
        LivingRuler(Modifier.padding(top = Tokens.Small).arrives(4f, opened)) { ((opened() - 0.45f) / 0.7f).coerceIn(0f, 1f) }

        Row(Modifier.fillMaxWidth().padding(top = Tokens.Medium)) {
            SoundSwitches(
                reader, ringer, muted, level = fraction(reader, PanelStream.MEDIA, levels[PanelStream.MEDIA] ?: 0), clock, opened,
                onRead = { read() }, say = say, onAllowSilent = onAllowSilent,
            )
        }
        if (brightness != null) {
            LivingRuler(Modifier.padding(top = Tokens.Tiny).arrives(9f, opened)) { ((opened() - 0.55f) / 0.7f).coerceIn(0f, 1f) }
            BrightnessPart(brightness, clock, opened, onAllowBrightness, say)
        }
    }
}

private fun statusLine(ringer: Int, muted: Boolean): String {
    val sound = when (ringer) {
        AudioManager.RINGER_MODE_SILENT -> "Silent"
        AudioManager.RINGER_MODE_VIBRATE -> "Vibrate on"
        else -> "Ringer on"
    }
    return if (muted) "$sound, media muted" else sound
}

private fun fraction(reader: VolumeReader, stream: PanelStream, value: Int): Float {
    val low = reader.min(stream)
    return ((value - low).toFloat() / (reader.max(stream) - low).coerceAtLeast(1)).coerceIn(0f, 1f)
}

@Composable
private fun PanelHeader(notice: String?, status: String, onDone: () -> Unit, modifier: Modifier) {
    val haptics = rememberAppHaptics()
    val tone = GlassPalette.PrimaryCyan
    Row(
        modifier.fillMaxWidth().heightIn(min = Tokens.TouchTarget + Tokens.Small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        Canvas(Modifier.size(Tokens.Cockpit.HeaderActionWell)) {
            drawCircle(LivingPalette.Obsidian)
            drawCircle(tone, alpha = 0.12f)
            drawCircle(tone, size.minDimension / 2f - Tokens.Hairline.toPx() / 2f, alpha = 0.6f, style = Stroke(Tokens.Hairline.toPx()))
            livingSign(LivingSign.SPEAKER, center, size.minDimension * 0.52f, tone)
        }
        Column(Modifier.weight(1f)) {
            LivingFitText("Volume", MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), MaterialTheme.colorScheme.onSurface)
            val small = MaterialTheme.typography.labelMedium
            LivingValue(
                notice ?: status, if (notice != null) small.copy(fontWeight = FontWeight.Bold) else small,
                if (notice != null) GlassPalette.HudElectricCyan else LivingPalette.Quiet,
                Modifier.fillMaxWidth().semantics { if (notice != null) liveRegion = LiveRegionMode.Polite }.testTag("volume-panel-status"), TextAlign.Start,
            )
        }
        PillButton("Done", tone, lit = 0f, Modifier.testTag("volume-panel-close"), wide = false) {
            haptics.tick()
            onDone()
        }
    }
}

/** A pill of the same glass, at least as tall as a finger, with [lit] from 0 to 1 of its light on. */
@Composable
private fun PillButton(text: String, tone: Color, lit: Float, modifier: Modifier, wide: Boolean = true, rim: Color = tone, onClick: () -> Unit) {
    Box(
        modifier
            .heightIn(min = Tokens.TouchTarget)
            .clip(Tokens.PillShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .then(if (wide) Modifier.fillMaxWidth() else Modifier)
                .heightIn(min = Tokens.Cockpit.PillHeight)
                .clip(Tokens.PillShape)
                .background(LivingPalette.Obsidian.copy(alpha = 0.7f))
                .background(Brush.verticalGradient(listOf(tone.copy(alpha = 0.10f * lit), tone.copy(alpha = 0.34f * lit))))
                .border(Tokens.Living.Rim, lerp(rim, tone, lit).copy(alpha = 0.6f + 0.35f * lit), Tokens.PillShape)
                .padding(horizontal = if (wide) Tokens.Small else Tokens.Gutter, vertical = Tokens.Snug),
            contentAlignment = Alignment.Center,
        ) {
            LivingFitText(
                text, MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = TABULAR_DIGITS),
                MaterialTheme.colorScheme.onSurface, if (wide) Modifier.fillMaxWidth() else Modifier, TextAlign.Center,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// The five levels
// ---------------------------------------------------------------------------------------------

/** The four waiting places round the big ball, by corner: 0 top left, 1 bottom left, 2 top right, 3 bottom right. */
private val FirstSeats = mapOf(PanelStream.CALL to 0, PanelStream.RING to 1, PanelStream.NOTIFICATION to 2, PanelStream.ALARM to 3)

@Composable
private fun LevelStage(
    reader: VolumeReader,
    levels: MutableMap<PanelStream, Int>,
    muted: Boolean,
    clock: State<Long>,
    opened: () -> Float,
    onLamp: (Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberAppHaptics()
    val moving = LocalMotionLevel.current == MotionLevel.FULL
    val still = LocalMotionLevel.current == MotionLevel.STILL || !MotionKit.playEntrances
    var big by remember { mutableStateOf(PanelStream.MEDIA) }
    var before by remember { mutableStateOf<PanelStream?>(null) }
    val seats = remember { mutableStateMapOf<PanelStream, Int>().apply { putAll(FirstSeats) } }
    val swap = remember { Animatable(1f) }
    var swaps by remember { mutableIntStateOf(0) }
    LaunchedEffect(swaps) {
        if (swaps == 0 || still) return@LaunchedEffect
        swap.snapTo(0f)
        swap.animateTo(1f, tween(Tokens.Living.SWAP_MS))
    }
    LaunchedEffect(big) { onLamp(big.tone) }
    fun bring(stream: PanelStream) {
        if (stream == big) return
        seats[big] = seats.remove(stream) ?: return
        before = big
        big = stream
        swaps++
    }
    // Letting go leaves the liquid swinging for about a second.
    var let by remember { mutableLongStateOf(-10_000L) }
    var push by remember { mutableFloatStateOf(0f) }
    fun set(stream: PanelStream, value: Int) {
        val next = value.coerceIn(reader.min(stream), reader.max(stream))
        val old = levels[stream] ?: return
        if (next == old || !reader.set(stream, next)) return
        val now = reader.level(stream)
        levels[stream] = now
        if (now != old) haptics.tick()
        let = clock.value
        push = if (now > old) 1f else -1f
    }
    val fills = PanelStream.entries.map { stream ->
        val silent = stream == PanelStream.MEDIA && muted
        animateFloatAsState(
            if (silent) 0f else fraction(reader, stream, levels[stream] ?: 0),
            AppMotion.spec(if (silent) Tokens.Living.BAR_MS else Tokens.Living.STEP_MS), label = "level-${stream.name}",
        )
    }
    val mute by animateFloatAsState(if (muted) 1f else 0f, AppMotion.spec(Tokens.Living.BAR_MS), label = "mute")
    val shader = rememberLiveShader(LIVE_LIQUID)

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val fontScale = LocalDensity.current.fontScale
        val scale = livingScale(maxWidth)
        val large = Tokens.Living.LevelBall * scale
        val small = (Tokens.Living.LevelBallSmall * scale).coerceAtLeast(Tokens.TouchTarget)
        val words = 36.dp * fontScale
        val cellHeight = small + Tokens.Tiny + words
        val height = maxOf(large + Tokens.Living.LevelRing * 2, cellHeight * 2 + Tokens.Small)
        val side = (maxWidth - large - Tokens.Living.LevelRing * 2) / 2
        val width = maxWidth

        fun DrawScope.corner(seat: Int) = Offset(
            if (seat < 2) side.toPx() / 2f else width.toPx() - side.toPx() / 2f,
            if (seat % 2 == 0) small.toPx() / 2f else height.toPx() - cellHeight.toPx() + small.toPx() / 2f,
        )

        /** Where [stream]'s ball is now, its radius, and how much of it is the big one. */
        fun DrawScope.ball(stream: PanelStream): Triple<Offset, Float, Float> {
            val middle = Offset(width.toPx() / 2f, height.toPx() / 2f)
            val p = swap.value
            val k = if (stream == big) (if (before == null) 1f else p) else if (stream == before) 1f - p else 0f
            val waits = if (stream == big) before?.let { seats[it] } ?: 0 else seats[stream] ?: 0
            val away = corner(waits)
            val arc = sin(PI.toFloat() * k) * large.toPx() * 0.24f * if (stream == big) -1f else 1f
            return Triple(away + (middle - away) * k + Offset(0f, arc), (small.toPx() + (large.toPx() - small.toPx()) * k) / 2f, k)
        }
        val order = PanelStream.entries.sortedBy { if (it == big) 2 else if (it == before) 1 else 0 }

        Canvas(Modifier.fillMaxWidth().height(height).arrives(1f, opened)) {
            for (stream in order) {
                val (at, r, k) = ball(stream)
                val fill = fills[stream.ordinal].value
                drawCircle(Brush.radialGradient(0.80f to CockpitLivePalette.Oled.copy(alpha = 0.5f), 1f to CockpitLivePalette.Oled.copy(alpha = 0f), center = at + Offset(0f, r * 0.10f), radius = r * 1.18f), r * 1.18f, at + Offset(0f, r * 0.10f))
                if (k > 0f && fill > 0f) drawCircle(
                    Brush.radialGradient(0.70f to stream.tone.copy(alpha = (0.16f + 0.20f * fill) * k), 1f to stream.tone.copy(alpha = 0f), center = at, radius = r * 1.36f), r * 1.36f, at,
                )
            }
        }
        Canvas(Modifier.fillMaxWidth().height(height).arrives(1f, opened).drawnAtHalfSize()) {
            val t = clock.value / 1_000f
            val since = (clock.value - let) / 1_000f
            for (stream in order) {
                val (at, r, k) = ball(stream)
                val fill = fills[stream.ordinal].value
                val swing = if (moving && since < 3f) push * 0.30f * exp(-2.2f * since) * sin(since * 8f + 0.6f) * k else 0f
                val breath = if (moving) 0.035f * sin(t * 1.3f + stream.ordinal * 1.7f) else 0f
                livingFace(
                    shader,
                    LiquidFace(
                        fill, lerp(LivingPalette.Edge, stream.tone, 0.1f + 0.9f * (fill * 30f).coerceAtMost(1f)), slosh = swing + breath, waves = 0.75f + 0.40f * k,
                        wordsWide = if (k > 0.5f) 0.62f else 0.40f, wordsHigh = if (k > 0.5f) 0.50f else 0.42f,
                    ),
                    at / 2f, r / 2f, t,
                )
            }
        }
        Canvas(Modifier.fillMaxWidth().height(height).arrives(1f, opened)) {
            for (stream in order) {
                val (at, r, k) = ball(stream)
                val fill = fills[stream.ordinal].value
                val red = if (stream == PanelStream.MEDIA) mute else 0f
                val alive = (fill * 30f).coerceAtMost(1f)
                val rim = Tokens.Living.Rim.toPx()
                drawCircle(lerp(lerp(LivingPalette.Edge, stream.tone, alive), GlassPalette.DestructiveRed, red), r - rim / 2f, at, 0.95f, Stroke(rim))
                val cut = when {
                    stream == PanelStream.MEDIA -> red
                    stream == PanelStream.RING || stream == PanelStream.NOTIFICATION -> 1f - alive
                    else -> 0f
                }
                val lift = Offset(0f, r * 0.52f * k)
                livingSign(stream.sign, at - lift, r * (0.76f - 0.46f * k), CockpitLivePalette.White, cut = cut, level = 0.4f + fill)
                if (k > 0.66f) drawSteps(at, r, stream.tone, (reader.max(stream) - reader.min(stream)).coerceAtLeast(1), fill, (k * 3f - 2f).coerceIn(0f, 1f))
            }
        }

        // One finger does it all: touch a ball and it is the big one, keep going and it follows.
        val stage = Modifier.pointerInput(width, height, reader) {
            val middle = Offset(size.width / 2f, size.height / 2f)
            val r = large.toPx() / 2f
            awaitEachGesture {
                val down = awaitFirstDown()
                val at = down.position - middle
                val far = hypot(at.x, at.y)
                val ring = far > r * 0.92f && far < r + (Tokens.Living.LevelRing + Tokens.Snug).toPx()
                val touched = when {
                    far < r + (Tokens.Living.LevelRing + Tokens.Snug).toPx() -> big
                    abs(at.x) > size.width / 2f - side.toPx() -> {
                        val corner = (if (at.x < 0f) 0 else 2) + (if (at.y < 0f) 0 else 1)
                        seats.entries.firstOrNull { it.value == corner }?.key ?: return@awaitEachGesture
                    }
                    else -> return@awaitEachGesture
                }
                val low = reader.min(touched)
                val steps = (reader.max(touched) - low).coerceAtLeast(1)
                val began = levels[touched] ?: low
                var slides = false
                var tapped = true
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        if (change.isConsumed) tapped = false else change.consume()
                        break
                    }
                    if (change.isConsumed) {
                        tapped = false
                        break
                    }
                    val moved = change.position - down.position
                    if (!slides && hypot(moved.x, moved.y) > viewConfiguration.touchSlop) {
                        // Sideways on a waiting ball is nothing; on the ring every way counts.
                        if (!ring && abs(moved.x) > abs(moved.y)) {
                            tapped = false
                            break
                        }
                        slides = true
                        bring(touched)
                    }
                    if (slides && change.positionChange() != Offset.Zero) {
                        change.consume()
                        if (ring) ringPart(change.position - middle)?.let { set(touched, low + (it * steps).roundToInt()) }
                        else set(touched, began + (-(moved.y) / (r * SLIDE_REACH) * steps).roundToInt())
                    }
                }
                if (tapped && !slides) {
                    haptics.tick()
                    if (touched != big) bring(touched)
                    else if (ring) ringPart(at)?.let { set(touched, low + (it * steps).roundToInt()) }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(height).then(stage)) {
            for (stream in PanelStream.entries) {
                val value = levels[stream] ?: 0
                val low = reader.min(stream)
                val most = (reader.max(stream) - low).coerceAtLeast(1)
                val silent = stream == PanelStream.MEDIA && muted
                val spoken = Modifier
                    .testTag("volume-row-${stream.name.lowercase()}")
                    .semantics(mergeDescendants = true) {
                        contentDescription = "${stream.label} volume"
                        progressBarRangeInfo = ProgressBarRangeInfo((value - low).toFloat(), 0f..most.toFloat(), (most - 1).coerceAtLeast(0))
                        setProgress { goal ->
                            val next = low + goal.roundToInt().coerceIn(0, most)
                            if (next == value) false else {
                                set(stream, next)
                                true
                            }
                        }
                        onClick(label = "Show ${stream.label} large") {
                            bring(stream)
                            true
                        }
                        traversalIndex = stream.ordinal.toFloat()
                    }
                val shown = Modifier.graphicsLayer {
                    val k = if (stream == big || stream == before) swap.value else 1f
                    alpha = ((k - 0.70f) / 0.30f).coerceIn(0f, 1f)
                }.arrives(2f, opened)
                if (stream == big) {
                    Box(Modifier.align(Alignment.Center).size(large).zIndex(1f).then(spoken), contentAlignment = Alignment.Center) {
                        // The words live in a ball: they grow with the text size only as far as it has room.
                        val density = LocalDensity.current
                        CompositionLocalProvider(LocalDensity provides Density(density.density, min(density.fontScale, 1.2f) * scale)) {
                            Column(Modifier.width(large * 0.80f).offset(y = large * 0.09f).then(shown), horizontalAlignment = Alignment.CenterHorizontally) {
                                LivingFitText(
                                    stream.label, MaterialTheme.typography.titleSmall, lerp(stream.tone, CockpitLivePalette.White, 0.45f),
                                    Modifier.fillMaxWidth(), TextAlign.Center,
                                )
                                val figure = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = TABULAR_DIGITS)
                                if (silent) {
                                    LivingFitText(
                                        "Muted", MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold), CockpitLivePalette.White,
                                        Modifier.fillMaxWidth(), TextAlign.Center, smallest = 0.5f,
                                    )
                                } else {
                                    LivingFitText(levelText(value - low, most, figure.fontSize * 0.42f), figure, CockpitLivePalette.White, Modifier.fillMaxWidth(), TextAlign.Center, smallest = 0.5f)
                                }
                            }
                        }
                    }
                } else {
                    val seat = seats[stream] ?: 0
                    Column(
                        Modifier
                            .align(if (seat == 0) Alignment.TopStart else if (seat == 1) Alignment.BottomStart else if (seat == 2) Alignment.TopEnd else Alignment.BottomEnd)
                            .width(side)
                            .height(cellHeight)
                            .then(spoken),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Spacer(Modifier.height(small + Tokens.Tiny))
                        Column(shown) {
                            LivingFitText(stream.label, MaterialTheme.typography.labelSmall, LivingPalette.Quiet, Modifier.fillMaxWidth(), TextAlign.Center, smallest = 0.55f)
                            LivingFitText(
                                if (silent) "Muted" else "${value - low} of $most",
                                MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = TABULAR_DIGITS),
                                MaterialTheme.colorScheme.onSurface, Modifier.fillMaxWidth(), TextAlign.Center, smallest = 0.6f,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** How far a finger goes from empty to full, in radii of the big ball. */
private const val SLIDE_REACH = 1.9f

/** The ring is open at the foot: it runs from half past seven round to half past four. */
private const val RING_FROM = 135f
private const val RING_TURN = 270f

/** The part of the ring at [at], a point round its middle; null in the open foot. */
private fun ringPart(at: Offset): Float? {
    val angle = (Math.toDegrees(atan2(at.y, at.x).toDouble()).toFloat() - RING_FROM + 720f) % 360f
    return when {
        angle <= RING_TURN -> angle / RING_TURN
        angle < RING_TURN + 30f -> 1f
        angle > 330f -> 0f
        else -> null
    }
}

/** "12 of 25" with the figure large. */
private fun levelText(value: Int, most: Int, unit: TextUnit): AnnotatedString = buildAnnotatedString {
    append("$value")
    withStyle(SpanStyle(fontSize = unit, fontWeight = FontWeight.Medium)) { append(" of $most") }
}

/** One mark for each step of the level, lit to where it stands, and a light on the last one. */
private fun DrawScope.drawSteps(at: Offset, r: Float, tone: Color, steps: Int, fill: Float, shown: Float) {
    val inner = r + Tokens.Snug.toPx()
    for (i in 0..steps) {
        val angle = Math.toRadians((RING_FROM + RING_TURN * i / steps).toDouble())
        val on = if (i == 0) (if (fill > 0f) 1f else 0f) else (fill * steps - i + 1f).coerceIn(0f, 1f)
        val way = Offset(cos(angle).toFloat(), sin(angle).toFloat())
        val length = (Tokens.Snug.toPx()) * (1f + 0.45f * on)
        drawLine(
            lerp(LivingPalette.Edge, tone, on), at + way * inner, at + way * (inner + length),
            (if (steps < 10) 2.3f else 1.8f).dp.toPx(), StrokeCap.Round, alpha = (0.5f + 0.5f * on) * shown,
        )
    }
    val angle = Math.toRadians((RING_FROM + RING_TURN * fill).toDouble())
    val head = at + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (inner + Tokens.Tiny.toPx())
    val glow = Tokens.Row.toPx()
    val light = if (fill > 0f) tone else LivingPalette.Quiet
    drawCircle(Brush.radialGradient(0f to light.copy(alpha = 0.7f * shown), 1f to light.copy(alpha = 0f), center = head, radius = glow), glow, head)
    drawCircle(CockpitLivePalette.White, 3.4.dp.toPx(), head, shown)
}

// ---------------------------------------------------------------------------------------------
// Switches and brightness
// ---------------------------------------------------------------------------------------------

@Composable
private fun SoundSwitches(
    reader: VolumeReader,
    ringer: Int,
    muted: Boolean,
    level: Float,
    clock: State<Long>,
    opened: () -> Float,
    onRead: () -> Unit,
    say: (String) -> Unit,
    onAllowSilent: () -> Unit,
) {
    @Composable
    fun on(value: Boolean, label: String): State<Float> = animateFloatAsState(if (value) 1f else 0f, AppMotion.spec(Tokens.Living.SWITCH_MS), label = label)
    val mute by on(muted, "mute-switch")
    val vibrate by on(ringer == AudioManager.RINGER_MODE_VIBRATE, "vibrate-switch")
    val silent by on(ringer == AudioManager.RINGER_MODE_SILENT, "silent-switch")
    val held by animateFloatAsState(level, AppMotion.spec(Tokens.Living.STEP_MS), label = "mute-level")
    val moving = LocalMotionLevel.current == MotionLevel.FULL
    val bright = MaterialTheme.colorScheme.onSurface
    val quiet = LivingPalette.Quiet
    BoxWithConstraints {
        val ball = Tokens.Living.SwitchBall * livingScale(maxWidth) * 0.88f
        val cell = Modifier.width(maxWidth / 3)
        Row {
            LivingSwitch(
                name = "Mute media", value = if (muted) "On" else "Off", source = LIVE_LIQUID, ball = ball, time = clock,
                rim = { lerp(LivingPalette.Edge, GlassPalette.DestructiveRed, mute) },
                face = { LiquidFace(held * (1f - mute), GlassPalette.PrimaryCyan, waves = 0.7f) },
                over = { at, r -> livingSign(LivingSign.SPEAKER, at, r * 0.86f, lerp(quiet, CockpitLivePalette.White, mute), cut = mute) },
                clickLabel = if (muted) "Unmute media" else "Mute media",
                onClick = {
                    reader.toggleMediaMute()
                    onRead()
                    say(if (reader.mediaMuted()) "Media muted" else "Media unmuted")
                },
                valueColor = if (muted) bright else quiet,
                modifier = cell.arrives(5f, opened).semantics { selected = muted }.testTag("volume-panel-mute"),
            )
            LivingSwitch(
                name = "Vibrate", value = if (ringer == AudioManager.RINGER_MODE_VIBRATE) "On" else "Off", source = LIVE_SOUND, ball = ball, time = clock,
                rim = { lerp(LivingPalette.Edge, GlassPalette.PrimaryCyan, vibrate) },
                face = { SoundFace(0f, vibrate, 0f) },
                over = { at, r ->
                    val shake = if (moving) sin(clock.value / 1_000f * 70f) * r * 0.034f * vibrate else 0f
                    livingSign(LivingSign.VIBRATE, at + Offset(shake, 0f), r * 0.90f, lerp(quiet, CockpitLivePalette.White, vibrate))
                },
                clickLabel = if (ringer == AudioManager.RINGER_MODE_VIBRATE) "Turn vibrate off" else "Turn vibrate on",
                onClick = {
                    if (reader.setRingerMode(nextRingerMode(ringer))) {
                        onRead()
                        say(ringerNotice(reader.ringerMode()))
                    } else {
                        say("Android did not let DriveLift change the ringer while Do Not Disturb is on.")
                    }
                },
                valueColor = if (ringer == AudioManager.RINGER_MODE_VIBRATE) bright else quiet,
                modifier = cell.arrives(6f, opened).semantics { selected = ringer == AudioManager.RINGER_MODE_VIBRATE }.testTag("volume-panel-vibrate"),
            )
            LivingSwitch(
                name = "Silent", value = if (ringer == AudioManager.RINGER_MODE_SILENT) "On" else "Off", source = LIVE_SOUND, ball = ball, time = clock,
                rim = { lerp(LivingPalette.Edge, GlassPalette.SecondaryViolet, silent) },
                face = { SoundFace(0f, 0f, silent) },
                over = { at, r -> livingSign(LivingSign.BELL, at, r * 0.86f, lerp(quiet, CockpitLivePalette.White, silent), cut = silent) },
                clickLabel = if (ringer == AudioManager.RINGER_MODE_SILENT) "Turn silent off" else "Turn silent on",
                onClick = {
                    if (!reader.canSilence()) {
                        // Android only lets an app with Do Not Disturb access turn sound and vibration off.
                        say(SILENT_NEEDS_ACCESS)
                        onAllowSilent()
                    } else if (reader.setRingerMode(silentTap(ringer))) {
                        onRead()
                        say(ringerNotice(reader.ringerMode()))
                    } else {
                        onRead()
                        say("Android did not let DriveLift turn on silent mode.")
                    }
                },
                valueColor = if (ringer == AudioManager.RINGER_MODE_SILENT) bright else quiet,
                modifier = cell.arrives(7f, opened).semantics { selected = ringer == AudioManager.RINGER_MODE_SILENT }.testTag("volume-panel-silent"),
            )
        }
    }
}

/**
 * Brightness: the level, a bar of light, and Auto, 50%, 80% and 90%. Until the owner allows
 * DriveLift to change system settings, a tap on any of them opens Android's screen for that, and a
 * line says why. The setting is read again whenever the panel comes back to the front.
 */
@Composable
private fun BrightnessPart(control: BrightnessControl, clock: State<Long>, opened: () -> Float, onAllow: () -> Unit, onNotice: (String) -> Unit) {
    var canWrite by remember { mutableStateOf(control.canWrite()) }
    var auto by remember { mutableStateOf(control.isAuto()) }
    var percent by remember { mutableIntStateOf(control.percent()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canWrite = control.canWrite()
        auto = control.isAuto()
        percent = control.percent()
    }
    val haptics = rememberAppHaptics()
    fun setBrightness(change: () -> Boolean) {
        if (!BrightnessTap.run(control, onAllow, onNotice, change)) return
        auto = control.isAuto()
        percent = control.percent()
    }
    fun slideTo(next: Int) {
        if (next != percent || auto) setBrightness { control.setPercent(next) }
    }
    val gold = LivingPalette.Screen
    val lit by animateFloatAsState(percent / 100f, AppMotion.spec(Tokens.Living.SWITCH_MS), label = "brightness")
    Column(Modifier.fillMaxWidth().padding(top = Tokens.Medium).testTag("volume-row-brightness"), verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
        Row(Modifier.fillMaxWidth().arrives(10f, opened), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Small)) {
            Canvas(Modifier.size(Tokens.IconSmall)) { livingSign(LivingSign.SUN, center, size.minDimension, gold, level = 0.3f + 0.9f * lit) }
            LivingFitText("Brightness", MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
            Text(
                BrightnessCurve.label(auto, percent),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = TABULAR_DIGITS),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                modifier = Modifier.testTag("volume-brightness-level"),
            )
        }
        LivingLightBar(
            level = percent / 100f, tone = gold, time = clock, sign = LivingSign.SUN,
            modifier = Modifier
                .fillMaxWidth()
                .arrives(10f, opened)
                // Its own stop for TalkBack: the panel takes taps, so it would otherwise swallow the bar.
                .semantics(mergeDescendants = true) {
                    contentDescription = "Screen brightness"
                    progressBarRangeInfo = ProgressBarRangeInfo(percent.toFloat(), 1f..100f)
                    setProgress { goal ->
                        slideTo(goal.roundToInt().coerceIn(1, 100))
                        true
                    }
                }
                .testTag("volume-brightness-slider"),
            onLevel = { slideTo((it * 100f).roundToInt().coerceIn(1, 100)) },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Snug)) {
            val pills = listOf<Triple<String, Boolean, () -> Boolean>>(Triple("Auto", auto, { control.setAuto() })) +
                BrightnessCurve.PRESETS.map { preset -> Triple("$preset%", !auto && percent == preset, { control.setPercent(preset) }) }
            pills.forEachIndexed { i, (name, chosen, change) ->
                val light by animateFloatAsState(if (chosen) 1f else 0f, AppMotion.spec(Tokens.Living.SWITCH_MS), label = "preset-$name")
                PillButton(
                    name, gold, light, rim = LivingPalette.Edge,
                    modifier = Modifier
                        .weight(1f)
                        .arrives(11f + i * 0.6f, opened)
                        .semantics { selected = chosen }
                        .testTag("volume-brightness-${name.lowercase().removeSuffix("%")}"),
                ) {
                    haptics.tick()
                    setBrightness(change)
                }
            }
        }
        if (!canWrite) {
            Row(
                Modifier.fillMaxWidth().livingSlab(gold).padding(start = Tokens.RowLoose, end = Tokens.Tiny, top = Tokens.Tiny, bottom = Tokens.Tiny),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                Text(
                    "Allow DriveLift to modify system settings to change brightness.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LivingPalette.Quiet,
                    modifier = Modifier.weight(1f),
                )
                PillButton("Allow", gold, lit = 0.5f, Modifier.testTag("volume-brightness-allow"), wide = false, onClick = onAllow)
            }
        }
    }
}
