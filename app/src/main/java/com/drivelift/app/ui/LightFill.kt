package com.drivelift.app.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/**
 * Shared progress status palette across DriveLift. Every progress card, bar, and island strip
 * uses this single sheet-of-light look with status colours:
 * cyan running, green done, amber waiting, grey paused, red failed.
 */
enum class LightFillStatus {
    RUNNING,
    DONE,
    WAITING,
    PAUSED,
    FAILED,
}

/** Semantic colour for a [LightFillStatus]. All raw hex values stay inside `ui/Theme.kt`. */
fun LightFillStatus.color(): Color = when (this) {
    LightFillStatus.RUNNING -> GlassPalette.PrimaryCyan
    LightFillStatus.DONE -> GlassPalette.SuccessGreen
    LightFillStatus.WAITING -> GlassPalette.HudAmber
    LightFillStatus.PAUSED -> GlassPalette.PausedGrey
    LightFillStatus.FAILED -> GlassPalette.DestructiveRed
}

/** One proportional segment in a chart bar or card that keeps file-type/category colours. */
data class LightFillSegment(
    val fraction: Float,
    val color: Color,
    val label: String = "",
)

/** Clamps a finite progress value to `0f..1f`, or returns null for indeterminate progress. */
fun normalizeLightFillFraction(fraction: Float?): Float? =
    fraction?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)

/**
 * True only when the light edge may animate: job actively running, phone at [MotionLevel.FULL]
 * (not reduced motion, Battery Saver, or warm thermal status), and entrances enabled.
 */
fun shouldLightFillAnimate(
    status: LightFillStatus,
    motionLevel: MotionLevel,
    playEntrances: Boolean,
    active: Boolean = true,
): Boolean = active && status == LightFillStatus.RUNNING && motionLevel == MotionLevel.FULL && playEntrances

private const val LIGHT_FILL_AGSL = """
uniform float2 size;
uniform float progress;
uniform float time;
uniform float amplitude;
uniform float rtl;
layout(color) uniform half4 accent;

half4 main(float2 p) {
    float2 uv = p / size;
    float x = rtl > 0.5 ? (1.0 - uv.x) : uv.x;
    float y = uv.y;
    float wave = sin(y * 7.5 + time * 2.1) * amplitude
        + sin(y * 15.0 - time * 1.45 + 1.3) * (amplitude * 0.4);
    float edge = clamp(progress + wave / max(size.x, 1.0), 0.0, 1.0);
    float dist = edge - x;
    float inside = smoothstep(-0.015, 0.012, dist);
    float bodyGrad = mix(0.14, 0.30, smoothstep(0.0, max(edge, 0.02), x));
    float sheen = 0.05 * (0.5 + 0.5 * sin(x * 8.0 - time * 1.6 + y * 3.0));
    float d = dist * size.x;
    float edgeMask = (edge > 0.005 && edge < 0.999) ? 1.0 : 0.0;
    float glowWide = exp(-(d * d) / 324.0) * 0.28 * edgeMask;
    float glowMid = exp(-(d * d) / 36.0) * 0.52 * edgeMask;
    float glowCore = exp(-(d * d) / 4.84) * 0.85 * edgeMask;
    float fillAlpha = inside * (bodyGrad + sheen);
    float edgeAlpha = glowWide + glowMid + glowCore;
    float alpha = clamp(fillAlpha + edgeAlpha, 0.0, 0.78);
    half3 rgb = accent.rgb * half(fillAlpha + glowWide + glowMid)
        + mix(accent.rgb, half3(1.0), half(0.55)) * half(glowCore);
    rgb = min(rgb, half3(alpha));
    return half4(rgb, half(alpha));
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class LightFillShader {
    val shader = RuntimeShader(LIGHT_FILL_AGSL)
    val brush = ShaderBrush(shader)

    fun set(width: Float, height: Float, progress: Float, time: Float, amplitudePx: Float, rtl: Boolean, color: Color) {
        shader.setFloatUniform("size", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        shader.setFloatUniform("progress", progress.coerceIn(0f, 1f))
        shader.setFloatUniform("time", time)
        shader.setFloatUniform("amplitude", amplitudePx)
        shader.setFloatUniform("rtl", if (rtl) 1f else 0f)
        shader.setColorUniform("accent", android.graphics.Color.valueOf(color.red, color.green, color.blue, 1f).pack())
    }
}

/**
 * Ticks only while [moving] is true and the hosting lifecycle is RESUMED (stops off screen).
 * The returned state should be read only inside DrawScope to avoid per-frame recompositions.
 */
@Composable
private fun rememberLightFillPhase(moving: Boolean): State<Float> {
    val phase = remember { mutableFloatStateOf(0f) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(moving, lifecycleOwner) {
        if (!moving) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val start = withInfiniteAnimationFrameNanos { it }
            while (true) {
                delay(Tokens.LightFill.FRAME_MS)
                phase.floatValue = (withInfiniteAnimationFrameNanos { it } - start) / 1_000_000_000f
            }
        }
    }
    return phase
}

/**
 * Draws the LightFill sheet on a [DrawScope] with a soft wavy glowing edge. Used for API 30-32,
 * CALM/STILL motion, Robolectric renders, and multi-segment charts.
 */
fun DrawScope.drawLightFillSheetStill(
    fraction: Float,
    color: Color,
    timeSec: Float,
    amplitudePx: Float,
    rtl: Boolean = false,
) {
    val f = fraction.coerceIn(0f, 1f)
    if (f <= 0f || size.width <= 0f || size.height <= 0f) return
    val w = size.width
    val h = size.height
    val baseEdge = if (rtl) w * (1f - f) else w * f
    val dir = if (rtl) -1f else 1f
    val steps = 28
    val body = Path()
    val edge = Path()
    val anchorX = if (rtl) w else 0f
    body.moveTo(anchorX, 0f)
    for (i in 0..steps) {
        val y = h * i / steps
        val wave = if (f >= 0.999f) 0f else (
            sin(y / h.coerceAtLeast(1f) * 2.4f * PI.toFloat() + timeSec * 2.1f) * amplitudePx +
                sin(y / h.coerceAtLeast(1f) * 4.8f * PI.toFloat() - timeSec * 1.45f + 1.3f) * amplitudePx * 0.4f
            )
        val x = (baseEdge + wave).coerceIn(0f, w)
        body.lineTo(x, y)
        if (i == 0) edge.moveTo(x, y) else edge.lineTo(x, y)
    }
    body.lineTo(anchorX, h)
    body.close()

    val startX = if (rtl) w else 0f
    val endX = if (rtl) baseEdge else baseEdge
    val bodyBrush = Brush.horizontalGradient(
        colors = listOf(
            color.copy(alpha = Tokens.LightFill.FILL_MIN_ALPHA),
            color.copy(alpha = Tokens.LightFill.FILL_MAX_ALPHA),
        ),
        startX = startX,
        endX = if (endX == startX) startX + dir else endX,
    )
    drawPath(body, bodyBrush)
    if (f < 0.999f) {
        drawPath(edge, color.copy(alpha = Tokens.LightFill.EDGE_GLOW_ALPHA), style = Stroke(width = amplitudePx * 1.8f, cap = StrokeCap.Round))
        drawPath(edge, color.copy(alpha = Tokens.LightFill.EDGE_MID_ALPHA), style = Stroke(width = (amplitudePx * 0.7f).coerceAtLeast(2f), cap = StrokeCap.Round))
        drawPath(edge, lerpColorWhite(color, 0.55f).copy(alpha = Tokens.LightFill.EDGE_CORE_ALPHA), style = Stroke(width = (amplitudePx * 0.3f).coerceAtLeast(1.2f), cap = StrokeCap.Round))
    }
}

private fun DrawScope.drawLightFillSegments(
    segments: List<LightFillSegment>,
    progress: Float,
    timeSec: Float,
    amplitudePx: Float,
    rtl: Boolean,
) {
    val clean = segments.filter { it.fraction.isFinite() && it.fraction > 0f }
    if (clean.isEmpty() || size.width <= 0f || size.height <= 0f) return
    val totalRaw = clean.sumOf { it.fraction.toDouble() }.toFloat()
    val scale = if (totalRaw > 1f) 1f / totalRaw else 1f
    val w = size.width
    val h = size.height
    var cursor = 0f
    val steps = 20
    clean.forEachIndexed { idx, seg ->
        val segFrac = (seg.fraction * scale).coerceAtLeast(0f) * progress.coerceIn(0f, 1f)
        val next = (cursor + segFrac).coerceAtMost(1f)
        val isLast = idx == clean.lastIndex
        val x0 = if (rtl) w * (1f - cursor) else w * cursor
        val x1 = if (rtl) w * (1f - next) else w * next
        val path = Path()
        val edge = Path()
        path.moveTo(x0, 0f)
        for (i in 0..steps) {
            val y = h * i / steps
            val wave = if (isLast && next < 0.999f) {
                sin(y / h.coerceAtLeast(1f) * 2.4f * PI.toFloat() + timeSec * 2.1f) * amplitudePx
            } else {
                0f
            }
            val ex = (x1 + wave).coerceIn(0f, w)
            path.lineTo(ex, y)
            if (isLast) {
                if (i == 0) edge.moveTo(ex, y) else edge.lineTo(ex, y)
            }
        }
        path.lineTo(x0, h)
        path.close()
        drawPath(
            path,
            Brush.horizontalGradient(
                colors = listOf(
                    seg.color.copy(alpha = Tokens.LightFill.FILL_MIN_ALPHA + 0.08f),
                    seg.color.copy(alpha = Tokens.LightFill.FILL_MAX_ALPHA + 0.14f),
                ),
                startX = x0,
                endX = if (x1 == x0) x0 + (if (rtl) -1f else 1f) else x1,
            ),
        )
        if (isLast && next < 0.999f) {
            drawPath(edge, seg.color.copy(alpha = Tokens.LightFill.EDGE_GLOW_ALPHA), style = Stroke(width = amplitudePx * 1.6f, cap = StrokeCap.Round))
            drawPath(edge, seg.color.copy(alpha = Tokens.LightFill.EDGE_MID_ALPHA), style = Stroke(width = (amplitudePx * 0.65f).coerceAtLeast(1.8f), cap = StrokeCap.Round))
            drawPath(edge, lerpColorWhite(seg.color, 0.5f).copy(alpha = Tokens.LightFill.EDGE_CORE_ALPHA), style = Stroke(width = (amplitudePx * 0.28f).coerceAtLeast(1.2f), cap = StrokeCap.Round))
        }
        cursor = next
    }
}

private fun DrawScope.drawLightFillIndeterminate(
    color: Color,
    timeSec: Float,
    moving: Boolean,
    rtl: Boolean,
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val bandW = w * Tokens.LightFill.INDETERMINATE_BAND
    val rawCenter = if (moving) (0.5f + 0.42f * sin(timeSec * 2.2f)) else 0.5f
    val center = if (rtl) (1f - rawCenter) * w else rawCenter * w
    val start = (center - bandW / 2f).coerceAtLeast(0f)
    val end = (center + bandW / 2f).coerceAtMost(w)
    drawRect(
        brush = Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                color.copy(alpha = Tokens.LightFill.FILL_MAX_ALPHA + 0.08f),
                lerpColorWhite(color, 0.4f).copy(alpha = Tokens.LightFill.EDGE_MID_ALPHA),
                color.copy(alpha = Tokens.LightFill.FILL_MAX_ALPHA + 0.08f),
                Color.Transparent,
            ),
            startX = start,
            endX = if (end <= start) start + 1f else end,
        ),
        topLeft = Offset(start, 0f),
        size = Size((end - start).coerceAtLeast(1f), h),
    )
}

private fun lerpColorWhite(color: Color, fraction: Float): Color {
    val t = fraction.coerceIn(0f, 1f)
    return Color(
        red = color.red + (1f - color.red) * t,
        green = color.green + (1f - color.green) * t,
        blue = color.blue + (1f - color.blue) * t,
        alpha = color.alpha,
    )
}

private fun readableOnLightFill(style: TextStyle): TextStyle =
    style.copy(shadow = Shadow(color = GlassPalette.ChargeTextShadow, blurRadius = 6f))

/**
 * The single shared progress card across DriveLift: a glass card filled by a sheet of light with
 * a soft wavy glowing leading edge and a large tabular percentage. Supports single-status fills,
 * multi-segment category/file-type fills, and an optional inner thin bar for current-file progress.
 */
@Composable
fun LightFillCard(
    fraction: Float?,
    label: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    status: LightFillStatus = LightFillStatus.RUNNING,
    accentColor: Color = status.color(),
    segments: List<LightFillSegment> = emptyList(),
    fileFraction: Float? = null,
    active: Boolean = (status == LightFillStatus.RUNNING),
    indeterminate: Boolean = false,
    compact: Boolean = false,
    level: GlassLevel = GlassLevel.Panel,
    empty: Boolean = false,
    stateDescriptionOverride: String? = null,
    labelModifier: Modifier = Modifier,
    trailingContent: (@Composable () -> Unit)? = null,
    bottomContent: (@Composable () -> Unit)? = null,
) {
    val isIndet = indeterminate || (fraction == null && segments.isEmpty() && !empty)
    val clamped = normalizeLightFillFraction(fraction) ?: 0f
    val clampedFile = normalizeLightFillFraction(fileFraction)
    val split = clampedFile != null && !isIndet && !empty
    val entrance by rememberEntrance()
    val shown by animateFloatAsState(
        targetValue = if (empty) 0f else clamped,
        animationSpec = AppMotion.spec(Tokens.Motion.PROGRESS),
        label = "light-fill-card",
    )
    val motionLevel = LocalMotionLevel.current
    val moving = shouldLightFillAnimate(
        status = status,
        motionLevel = motionLevel,
        playEntrances = MotionKit.playEntrances,
        active = active && !empty,
    )
    val phase = rememberLightFillPhase(moving)
    val useShader = moving && Build.VERSION.SDK_INT >= 33 && segments.isEmpty() && !isIndet && !empty
    val shader = remember(useShader) {
        if (useShader && Build.VERSION.SDK_INT >= 33) runCatching { LightFillShader() }.getOrNull() else null
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    val ampPx = with(density) { (if (compact) Tokens.LightFill.BarWaveAmplitude else Tokens.LightFill.WaveAmplitude).toPx() }
    val large = density.fontScale >= Tokens.STACK_AT_FONT_SCALE
    val shape = if (level == GlassLevel.Hero) Tokens.HeroShape else Tokens.PanelShape
    val rangeInfo = when {
        empty -> ProgressBarRangeInfo(0f, 0f..1f)
        isIndet -> ProgressBarRangeInfo.Indeterminate
        else -> ProgressBarRangeInfo(clamped, 0f..1f)
    }
    val spoken = stateDescriptionOverride ?: when {
        empty -> "No data"
        isIndet -> "In progress"
        split -> "Overall ${(clamped * 100).toInt()} percent, this file ${(clampedFile!! * 100).toInt()} percent"
        else -> null
    }

    GlassSurface(
        level = level,
        shape = shape,
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                progressBarRangeInfo = rangeInfo
                if (spoken != null) stateDescription = spoken
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .defaultMinSize(minHeight = if (compact) Tokens.LightFill.CompactCardMinHeight else Tokens.LightFill.CardMinHeight)
                .drawBehind {
                    if (empty) return@drawBehind
                    val t = phase.value
                    when {
                        isIndet -> drawLightFillIndeterminate(accentColor, t, moving, rtl)
                        segments.isNotEmpty() -> drawLightFillSegments(segments, entrance, t, ampPx, rtl)
                        shader != null && Build.VERSION.SDK_INT >= 33 -> {
                            shader.set(size.width, size.height, shown * entrance, t, ampPx, rtl, accentColor)
                            drawRect(shader.brush)
                        }
                        else -> drawLightFillSheetStill(shown * entrance, accentColor, t, ampPx, rtl)
                    }
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Tokens.Gutter, vertical = if (compact) Tokens.Medium else Tokens.Gutter),
                verticalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Medium),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(Tokens.Hairline),
                    ) {
                        if (!title.isNullOrBlank()) {
                            Text(
                                text = title,
                                style = readableOnLightFill(MaterialTheme.typography.titleSmall),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val figStyle = when {
                            compact || large -> MaterialTheme.typography.headlineMedium
                            else -> MaterialTheme.typography.displaySmall
                        }
                        Text(
                            text = if (empty && label.isBlank()) "No data" else label,
                            style = readableOnLightFill(figStyle).copy(
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = TABULAR_DIGITS,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = labelModifier,
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                style = readableOnLightFill(MaterialTheme.typography.bodySmall),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (trailingContent != null) {
                        trailingContent()
                    }
                }
                if (split && clampedFile != null) {
                    LightFillBar(
                        fraction = clampedFile,
                        status = status,
                        accentColor = GlassPalette.HudAmber,
                        active = active,
                        height = Tokens.LightFill.ThinBarHeight,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (bottomContent != null) {
                    bottomContent()
                }
            }
        }
    }
}

/**
 * The single shared horizontal progress bar across DriveLift: a sleek glass track filled by the
 * same sheet of light with a soft wavy glowing edge. Supports optional [label], [valueText],
 * [icon], multi-segment category charts, and indeterminate running light.
 */
@Composable
fun LightFillBar(
    fraction: Float?,
    modifier: Modifier = Modifier,
    status: LightFillStatus = LightFillStatus.RUNNING,
    accentColor: Color = status.color(),
    segments: List<LightFillSegment> = emptyList(),
    label: String? = null,
    valueText: String? = null,
    icon: ImageVector? = null,
    height: Dp = Tokens.LightFill.BarHeight,
    active: Boolean = (status == LightFillStatus.RUNNING),
    indeterminate: Boolean = false,
    empty: Boolean = false,
    loading: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val isIndet = indeterminate || (fraction == null && segments.isEmpty() && !empty && !loading)
    val clamped = normalizeLightFillFraction(fraction) ?: 0f
    val entrance by rememberEntrance()
    val shown by animateFloatAsState(
        targetValue = if (empty) 0f else clamped,
        animationSpec = AppMotion.spec(Tokens.Motion.PROGRESS),
        label = "light-fill-bar",
    )
    val motionLevel = LocalMotionLevel.current
    val moving = shouldLightFillAnimate(
        status = status,
        motionLevel = motionLevel,
        playEntrances = MotionKit.playEntrances,
        active = active && !empty && !loading,
    )
    val phase = rememberLightFillPhase(moving)
    val useShader = moving && Build.VERSION.SDK_INT >= 33 && segments.isEmpty() && !isIndet && !empty && !loading
    val shader = remember(useShader) {
        if (useShader && Build.VERSION.SDK_INT >= 33) runCatching { LightFillShader() }.getOrNull() else null
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    val large = density.fontScale >= Tokens.STACK_AT_FONT_SCALE
    val barHeight = if (large && label != null) Tokens.LightFill.BarHeightLarge else height
    val ampPx = with(density) { Tokens.LightFill.BarWaveAmplitude.toPx() }
    val shape = RoundedCornerShape(Tokens.Dashboard.InnerCorner)
    val clickMod = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier

    val hasHeader = label != null || valueText != null
    val outerMod = if (large && hasHeader) {
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(GlassPalette.Well, shape)
            .border(Tokens.Hairline, GlassPalette.WellEdge, shape)
            .then(clickMod)
            .padding(Tokens.Medium)
    } else {
        modifier
            .fillMaxWidth()
            .clip(shape)
            .then(clickMod)
            .padding(vertical = if (hasHeader) Tokens.Tiny else Tokens.NoInset)
    }

    Column(modifier = outerMod, verticalArrangement = Arrangement.spacedBy(if (hasHeader) Tokens.Snug else Tokens.NoInset)) {
        if (hasHeader) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                if (icon != null) {
                    if (loading) {
                        Box(Modifier.size(Tokens.Dashboard.SkeletonIconSize).clip(Tokens.TagShape).background(GlassPalette.SkeletonFill))
                    } else {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = if (empty) MaterialTheme.colorScheme.outline else accentColor,
                            modifier = Modifier.size(Tokens.IconSmall),
                        )
                    }
                }
                if (loading) {
                    Box(Modifier.weight(1f).height(Tokens.Dashboard.SkeletonLineHeight).clip(Tokens.PillShape).background(GlassPalette.SkeletonFill))
                    Box(Modifier.width(Tokens.EmptyState).height(Tokens.Dashboard.SkeletonLineHeight).clip(Tokens.PillShape).background(GlassPalette.SkeletonFill))
                } else {
                    if (label != null) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    if (valueText != null) {
                        Text(
                            text = if (empty) valueText.ifBlank { "No data" } else valueText,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (empty) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        val rangeInfo = when {
            empty -> ProgressBarRangeInfo(0f, 0f..1f)
            isIndet || loading -> ProgressBarRangeInfo.Indeterminate
            else -> ProgressBarRangeInfo(clamped, 0f..1f)
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(barHeight)
                .clip(Tokens.PillShape)
                .background(GlassPalette.TrackMuted, Tokens.PillShape)
                .semantics { progressBarRangeInfo = rangeInfo },
        ) {
            if (empty) return@Canvas
            val t = phase.value
            when {
                loading -> drawLightFillIndeterminate(GlassPalette.SkeletonFill, t, false, rtl)
                isIndet -> drawLightFillIndeterminate(accentColor, t, moving, rtl)
                segments.isNotEmpty() -> drawLightFillSegments(segments, entrance, t, ampPx, rtl)
                shader != null && Build.VERSION.SDK_INT >= 33 -> {
                    shader.set(size.width, size.height, shown * entrance, t, ampPx, rtl, accentColor)
                    drawRect(shader.brush)
                }
                else -> drawLightFillSheetStill(shown * entrance, accentColor, t, ampPx, rtl)
            }
        }
    }
}
