package com.drivelift.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.drawText
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** Display state shared across all dashboard components from mock 01. */
enum class DashboardPartState { NORMAL, HIGHLIGHTED, EMPTY, LOADING }

/** Semantic accent tokens used by dashboard charts, bars, arcs, and treemaps. */
enum class DashboardAccent { CYAN, GREEN, VIOLET, AMBER, RED, MUTED }

fun DashboardAccent.color(): Color = when (this) {
    DashboardAccent.CYAN -> GlassPalette.PrimaryCyan
    DashboardAccent.GREEN -> GlassPalette.SuccessGreen
    DashboardAccent.VIOLET -> GlassPalette.SecondaryViolet
    DashboardAccent.AMBER -> GlassPalette.HudAmber
    DashboardAccent.RED -> GlassPalette.DestructiveRed
    DashboardAccent.MUTED -> GlassPalette.HudGaugeLabelMuted
}

@Composable
private fun DashboardAccent.onAccentColor(): Color = when (this) {
    DashboardAccent.CYAN -> MaterialTheme.colorScheme.onPrimary
    DashboardAccent.GREEN -> MaterialTheme.colorScheme.onTertiary
    DashboardAccent.VIOLET -> MaterialTheme.colorScheme.onSecondary
    DashboardAccent.AMBER -> MaterialTheme.colorScheme.onPrimary
    DashboardAccent.RED -> MaterialTheme.colorScheme.onSurface
    DashboardAccent.MUTED -> MaterialTheme.colorScheme.onSurface
}

fun dashboardHighlightBorder(highlighted: Boolean): Brush? =
    if (highlighted) SolidColor(GlassPalette.PrimaryCyan) else null

/** Shared container wrapping [GlassSurface] with optional cyan highlight halo and consistent padding. */
@Composable
fun DashboardCard(
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Cards sink a little under the finger and resize smoothly when their content changes
    // (shared motion kit, owner request 23 December 2026 PKT).
    val calm = LocalMotionLevel.current == MotionLevel.STILL
    GlassSurface(
        level = GlassLevel.Panel,
        modifier = if (onClick != null) modifier.pressSpring() else modifier,
        borderBrush = dashboardHighlightBorder(highlighted),
        onClick = onClick,
        onClickLabel = onClickLabel,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (highlighted) Modifier.background(GlassPalette.HighlightWash) else Modifier)
                .then(if (calm) Modifier else Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)))
                .padding(Tokens.Dashboard.CardPadding),
            verticalArrangement = Arrangement.spacedBy(Tokens.Small),
            content = content,
        )
    }
}

/** One proportional segment of a [DashboardRingGauge]. */
data class RingSegment(
    val fraction: Float,
    val accent: DashboardAccent,
    val label: String,
)

/**
 * Circular ring gauge supporting single-value progress and multi-segment breakdowns.
 * Renders a dark backing circle behind the center figure so text stays legible over glass.
 */
@Composable
fun DashboardRingGauge(
    centerLabel: String,
    modifier: Modifier = Modifier,
    subLabel: String? = null,
    fraction: Float? = null,
    accent: DashboardAccent = DashboardAccent.CYAN,
    segments: List<RingSegment> = emptyList(),
    state: DashboardPartState = DashboardPartState.NORMAL,
    size: Dp = Tokens.Dashboard.RingHero,
    strokeWidth: Dp = Tokens.Dashboard.RingStroke,
    centerTextModifier: Modifier = Modifier,
) {
    val spoken = when (state) {
        DashboardPartState.EMPTY -> "No data"
        DashboardPartState.LOADING -> "Loading"
        else -> listOfNotNull(centerLabel, subLabel).joinToString(", ")
    }
    // The ring sweeps in and its figure counts up the first time it shows, then follows changes.
    val entrance by rememberEntrance()
    val ringFraction by animateFloatAsState(
        targetValue = (fraction ?: 0f).coerceIn(0f, 1f),
        animationSpec = AppMotion.spec(Tokens.Motion.PROGRESS),
        label = "ring",
    )
    Box(
        modifier = modifier
            .size(size)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val strokePx = with(density) { strokeWidth.toPx() }
        val glowPx = strokePx * 1.65f
        val highlighted = state == DashboardPartState.HIGHLIGHTED
        val trackColor = GlassPalette.TrackMuted
        val backingColor = GlassPalette.ChartBacking
        val skeletonColor = GlassPalette.SkeletonFill
        val activeColor = accent.color()
        Canvas(Modifier.fillMaxSize()) {
            val inset = (if (highlighted) glowPx else strokePx) / 2f
            val diameter = (minOf(this.size.width, this.size.height) - inset * 2f).coerceAtLeast(1f)
            val topLeft = Offset((this.size.width - diameter) / 2f, (this.size.height - diameter) / 2f)
            val arcSize = Size(diameter, diameter)
            val innerRadius = (diameter - strokePx) / 2f
            if (innerRadius > 0f) {
                drawCircle(color = backingColor, radius = innerRadius, center = Offset(this.size.width / 2f, this.size.height / 2f))
            }
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
            when (state) {
                DashboardPartState.EMPTY -> Unit
                DashboardPartState.LOADING -> {
                    drawArc(
                        color = skeletonColor,
                        startAngle = -90f,
                        sweepAngle = 110f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                }
                DashboardPartState.NORMAL, DashboardPartState.HIGHLIGHTED -> {
                    if (segments.isNotEmpty()) {
                        val total = segments.sumOf { it.fraction.coerceAtLeast(0f).toDouble() }.toFloat().coerceAtLeast(0.001f)
                        val gap = if (segments.size > 1) 4f else 0f
                        var angle = -90f
                        segments.forEach { seg ->
                            val sweep = (seg.fraction.coerceAtLeast(0f) / total * 360f - gap).coerceAtLeast(0f) * entrance
                            if (sweep > 0f) {
                                val c = seg.accent.color()
                                if (highlighted) {
                                    drawArc(
                                        color = c.copy(alpha = 0.28f),
                                        startAngle = angle,
                                        sweepAngle = sweep,
                                        useCenter = false,
                                        topLeft = topLeft,
                                        size = arcSize,
                                        style = Stroke(width = glowPx, cap = StrokeCap.Round),
                                    )
                                }
                                drawArc(
                                    color = c,
                                    startAngle = angle,
                                    sweepAngle = sweep,
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                                )
                            }
                            angle += (seg.fraction.coerceAtLeast(0f) / total * 360f)
                        }
                    } else {
                        val sweep = ringFraction * entrance * 360f
                        if (sweep > 0f) {
                            if (highlighted) {
                                drawArc(
                                    color = activeColor.copy(alpha = 0.30f),
                                    startAngle = -90f,
                                    sweepAngle = sweep,
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = Stroke(width = glowPx, cap = StrokeCap.Round),
                                )
                            }
                            drawArc(
                                color = activeColor,
                                startAngle = -90f,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round),
                            )
                        }
                    }
                }
            }
        }
        if (state != DashboardPartState.LOADING) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (state == DashboardPartState.EMPTY) "No data" else countUpText(centerLabel, entrance),
                    style = if (state == DashboardPartState.EMPTY) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (state == DashboardPartState.EMPTY) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = centerTextModifier,
                )
                if (subLabel != null && state != DashboardPartState.EMPTY) {
                    Text(
                        text = subLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** One series in a [DashboardGlowChart]. Null samples break the line without interpolating across gaps. */
data class GlowSeries(
    val label: String,
    val accent: DashboardAccent,
    val points: List<Float?>,
)

private fun compactAxisLabel(raw: String, compact: Boolean): String {
    if (!compact) return raw
    return if (raw.endsWith(":00") && raw.length >= 5) raw.substringBefore(":") else raw
}

/**
 * Multi-series glowing line chart with dark inner backing, tap/drag marker, and clamped value bubble.
 * Gaps (`null`) break the path honestly with no interpolation across missing readings.
 */
@Composable
fun DashboardGlowChart(
    series: List<GlowSeries>,
    xLabels: List<String>,
    yLabels: List<String>,
    modifier: Modifier = Modifier,
    selectedIndex: Int? = null,
    onSelectIndex: ((Int) -> Unit)? = null,
    bubbleText: ((Int) -> String)? = null,
    state: DashboardPartState = DashboardPartState.NORMAL,
    compact: Boolean = false,
    plotModifier: Modifier = Modifier,
    yAxisTitle: String? = null,
) {
    val fontScale = LocalDensity.current.fontScale
    val compactX = fontScale >= Tokens.STACK_AT_FONT_SCALE && xLabels.size > 4
    val pointCount = max(series.maxOfOrNull { it.points.size } ?: 0, xLabels.size)
    val currentOnSelect by rememberUpdatedState(onSelectIndex)
    val chartHeight = if (compact) Tokens.Dashboard.ChartCompactHeight else Tokens.Dashboard.ChartHeight
    val backingShape = RoundedCornerShape(Tokens.Dashboard.InnerCorner)
    val gridColor = GlassPalette.TrackMuted
    val skeletonColor = GlassPalette.SkeletonFill
    val highlightColor = GlassPalette.PrimaryCyan
    val density = LocalDensity.current
    val lineStrokePx = with(density) { Tokens.Dashboard.ChartStroke.toPx() }
    val glowStrokePx = with(density) { Tokens.Dashboard.ChartGlowStroke.toPx() }
    val dotPx = with(density) { Tokens.Dashboard.ChartDotRadius.toPx() }
    val dashOn = with(density) { Tokens.Dashboard.DashLength.toPx() }
    val dashOff = with(density) { Tokens.Dashboard.DashGap.toPx() }
    // The lines draw in from the left the first time the chart shows.
    val chartEntrance by rememberEntrance()

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
        if (yAxisTitle != null && yLabels.isNotEmpty() && state != DashboardPartState.LOADING) {
            Text(
                text = yAxisTitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = Tokens.Tiny),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().height(chartHeight),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            if (yLabels.isNotEmpty() && state != DashboardPartState.LOADING) {
                Column(
                    modifier = Modifier.fillMaxHeight().padding(vertical = Tokens.Tiny),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End,
                ) {
                    yLabels.forEach { label ->
                        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            BoxWithConstraints(
                modifier = plotModifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(backingShape)
                    .background(GlassPalette.ChartBacking, backingShape)
                    .border(
                        width = if (state == DashboardPartState.HIGHLIGHTED) Tokens.Dashboard.HighlightBorder else Tokens.Hairline,
                        color = if (state == DashboardPartState.HIGHLIGHTED) GlassPalette.PrimaryCyan else GlassPalette.WellEdge,
                        shape = backingShape,
                    )
                    .pointerInput(pointCount, onSelectIndex != null) {
                        if (pointCount <= 0 || currentOnSelect == null) return@pointerInput
                        detectTapGestures { offset ->
                            val frac = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            val idx = (frac * (pointCount - 1).coerceAtLeast(0)).roundToInt().coerceIn(0, pointCount - 1)
                            currentOnSelect?.invoke(idx)
                        }
                    }
                    .pointerInput(pointCount, onSelectIndex != null) {
                        if (pointCount <= 0 || currentOnSelect == null) return@pointerInput
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                val frac = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                val idx = (frac * (pointCount - 1).coerceAtLeast(0)).roundToInt().coerceIn(0, pointCount - 1)
                                currentOnSelect?.invoke(idx)
                            },
                        ) { change, _ ->
                            change.consume()
                            val frac = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            val idx = (frac * (pointCount - 1).coerceAtLeast(0)).roundToInt().coerceIn(0, pointCount - 1)
                            currentOnSelect?.invoke(idx)
                        }
                    },
            ) {
                val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                val heightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
                Canvas(Modifier.fillMaxSize()) {
                    val pad = dotPx * 2f
                    val plotW = (size.width - pad * 2f).coerceAtLeast(1f)
                    val plotH = (size.height - pad * 2f).coerceAtLeast(1f)
                    val gridSteps = (yLabels.size - 1).coerceAtLeast(2)
                    for (i in 0..gridSteps) {
                        val y = pad + plotH * i / gridSteps
                        drawLine(
                            color = gridColor,
                            start = Offset(pad, y),
                            end = Offset(size.width - pad, y),
                            strokeWidth = 1f,
                        )
                    }
                    when (state) {
                        DashboardPartState.EMPTY -> Unit
                        DashboardPartState.LOADING -> {
                            for (waveIdx in 0..1) {
                                val path = Path()
                                val baseFrac = if (waveIdx == 0) 0.35f else 0.65f
                                val steps = 20
                                for (i in 0..steps) {
                                    val x = pad + plotW * i / steps
                                    val y = pad + plotH * (baseFrac + 0.08f * sin(i * 0.55f + waveIdx).toFloat())
                                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                                }
                                drawPath(path, color = skeletonColor, style = Stroke(width = lineStrokePx, cap = StrokeCap.Round))
                            }
                        }
                        DashboardPartState.NORMAL, DashboardPartState.HIGHLIGHTED -> clipRect(right = pad + plotW * chartEntrance + dotPx * 2f) {
                            series.forEach { s ->
                                val c = s.accent.color()
                                val count = s.points.size.coerceAtLeast(1)
                                fun xOf(i: Int) = if (count <= 1) pad + plotW / 2f else pad + plotW * i / (count - 1)
                                fun yOf(v: Float) = pad + plotH * (1f - v.coerceIn(0f, 1f))
                                var path: Path? = null
                                var lastPt: Offset? = null
                                s.points.forEachIndexed { i, raw ->
                                    if (raw == null) {
                                        path?.let {
                                            drawPath(it, color = c.copy(alpha = 0.28f), style = Stroke(width = glowStrokePx, cap = StrokeCap.Round))
                                            drawPath(it, color = c, style = Stroke(width = lineStrokePx, cap = StrokeCap.Round))
                                        }
                                        path = null
                                    } else {
                                        val pt = Offset(xOf(i), yOf(raw))
                                        val p = path
                                        if (p == null) {
                                            path = Path().apply { moveTo(pt.x, pt.y) }
                                        } else {
                                            val prev = lastPt ?: pt
                                            val midX = (prev.x + pt.x) / 2f
                                            p.cubicTo(midX, prev.y, midX, pt.y, pt.x, pt.y)
                                        }
                                        lastPt = pt
                                    }
                                }
                                path?.let {
                                    drawPath(it, color = c.copy(alpha = 0.28f), style = Stroke(width = glowStrokePx, cap = StrokeCap.Round))
                                    drawPath(it, color = c, style = Stroke(width = lineStrokePx, cap = StrokeCap.Round))
                                }
                                lastPt?.let { end ->
                                    drawCircle(color = c.copy(alpha = 0.35f), radius = dotPx * 1.9f, center = end)
                                    drawCircle(color = c, radius = dotPx, center = end)
                                }
                            }
                            if (selectedIndex != null && pointCount > 0) {
                                val idx = selectedIndex.coerceIn(0, pointCount - 1)
                                val sx = if (pointCount <= 1) pad + plotW / 2f else pad + plotW * idx / (pointCount - 1)
                                drawLine(
                                    color = highlightColor.copy(alpha = 0.75f),
                                    start = Offset(sx, pad),
                                    end = Offset(sx, size.height - pad),
                                    strokeWidth = lineStrokePx * 0.7f,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashOn, dashOff)),
                                )
                                val primary = series.firstOrNull()
                                val primaryVal = primary?.points?.getOrNull(idx)
                                if (primaryVal != null) {
                                    val sy = pad + plotH * (1f - primaryVal.coerceIn(0f, 1f))
                                    val dotColor = primary.accent.color()
                                    drawCircle(color = dotColor.copy(alpha = 0.38f), radius = dotPx * 2.2f, center = Offset(sx, sy))
                                    drawCircle(color = dotColor, radius = dotPx * 1.15f, center = Offset(sx, sy))
                                }
                            }
                        }
                    }
                }
                if (state == DashboardPartState.EMPTY) {
                    Text(
                        "No data",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                if (selectedIndex != null && state != DashboardPartState.EMPTY && state != DashboardPartState.LOADING && pointCount > 0) {
                    val idx = selectedIndex.coerceIn(0, pointCount - 1)
                    val bubble = bubbleText?.invoke(idx)
                    if (!bubble.isNullOrBlank()) {
                        val frac = if (pointCount <= 1) 0.5f else idx.toFloat() / (pointCount - 1)
                        val primaryVal = series.firstOrNull()?.points?.getOrNull(idx) ?: 0.5f
                        val bubbleY = ((1f - primaryVal) * heightPx - heightPx * 0.28f).coerceIn(6f, (heightPx - heightPx * 0.30f).coerceAtLeast(6f))
                        Box(
                            modifier = Modifier
                                // Centered on the tapped hour, then kept wholly inside the chart by
                                // its measured width, so a long readout at large text is never cut.
                                .layout { measurable, constraints ->
                                    val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = widthPx.roundToInt().coerceAtLeast(0)))
                                    val x = (frac * widthPx - placeable.width / 2f)
                                        .coerceIn(0f, (widthPx - placeable.width).coerceAtLeast(0f))
                                    layout(placeable.width, placeable.height) {
                                        placeable.place(x.roundToInt(), bubbleY.roundToInt())
                                    }
                                }
                                .clip(RoundedCornerShape(Tokens.SelectedCorner))
                                .background(GlassPalette.ChartBacking, RoundedCornerShape(Tokens.SelectedCorner))
                                .border(Tokens.Hairline, GlassPalette.PrimaryCyan, RoundedCornerShape(Tokens.SelectedCorner))
                                .padding(horizontal = Tokens.Small, vertical = Tokens.Tiny),
                        ) {
                            Text(bubble, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                        }
                    }
                }
            }
        }
        if (xLabels.isNotEmpty() && state != DashboardPartState.EMPTY) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = if (yLabels.isNotEmpty() && state != DashboardPartState.LOADING) Tokens.Section else Tokens.Tiny),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                xLabels.forEach { raw ->
                    Text(
                        text = compactAxisLabel(raw, compactX),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** One column of a [DashboardVerticalPillBars] chart (single bar or paired bars). */
data class PillBarColumn(
    val label: String,
    val primaryFraction: Float,
    val secondaryFraction: Float? = null,
    val contentDescription: String = label,
    val hasData: Boolean = true,
)

/** Vertical single or paired pill bars, plus compact charge-strip mode. */
@Composable
fun DashboardVerticalPillBars(
    columns: List<PillBarColumn>,
    modifier: Modifier = Modifier,
    selectedIndex: Int? = null,
    onSelectIndex: ((Int) -> Unit)? = null,
    primaryAccent: DashboardAccent = DashboardAccent.CYAN,
    secondaryAccent: DashboardAccent = DashboardAccent.GREEN,
    yLabels: List<String> = emptyList(),
    compact: Boolean = false,
    state: DashboardPartState = DashboardPartState.NORMAL,
) {
    val fontScale = LocalDensity.current.fontScale
    val hideCompactLabels = compact && fontScale >= Tokens.STACK_AT_FONT_SCALE
    val barHeight = if (compact) Tokens.Dashboard.PillBarCompactHeight else Tokens.Dashboard.PillBarHeight
    val backingShape = RoundedCornerShape(Tokens.Dashboard.InnerCorner)
    val showColumns = if (columns.isNotEmpty()) columns else listOf("M", "T", "W", "T", "F", "S", "S").map { PillBarColumn(it, 0f) }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Small)) {
            if (yLabels.isNotEmpty() && !compact && state != DashboardPartState.LOADING) {
                Column(
                    modifier = Modifier.padding(top = Tokens.Small + Tokens.Tiny).height(barHeight),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End,
                ) {
                    yLabels.forEach { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(backingShape)
                    .background(GlassPalette.ChartBacking, backingShape)
                    .border(Tokens.Hairline, GlassPalette.WellEdge, backingShape)
                    .padding(horizontal = Tokens.Small, vertical = Tokens.Small),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    showColumns.forEachIndexed { idx, col ->
                        val isSelected = selectedIndex == idx && state != DashboardPartState.EMPTY && state != DashboardPartState.LOADING
                        val clickMod = if (onSelectIndex != null && state != DashboardPartState.EMPTY && state != DashboardPartState.LOADING) {
                            Modifier.clickable { onSelectIndex(idx) }
                        } else {
                            Modifier
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                            modifier = Modifier
                                .clip(RoundedCornerShape(Tokens.SelectedCorner))
                                .then(
                                    if (isSelected) {
                                        Modifier
                                            .background(GlassPalette.HighlightWash, RoundedCornerShape(Tokens.SelectedCorner))
                                            .border(Tokens.Dashboard.HighlightBorder, GlassPalette.PrimaryCyan, RoundedCornerShape(Tokens.SelectedCorner))
                                    } else {
                                        Modifier
                                    },
                                )
                                .then(clickMod)
                                .padding(horizontal = Tokens.Tiny, vertical = Tokens.Tiny)
                                .semantics { contentDescription = col.contentDescription },
                        ) {
                            if (!col.hasData && state != DashboardPartState.LOADING) {
                                Box(
                                    modifier = Modifier.height(barHeight),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "No\ndata",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier.height(barHeight),
                                    horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                                    verticalAlignment = Alignment.Bottom,
                                ) {
                                    PillBarTrackVertical(
                                        fraction = col.primaryFraction,
                                        accent = primaryAccent,
                                        width = if (col.secondaryFraction != null) Tokens.Dashboard.PillBarPairWidth else Tokens.Dashboard.PillBarWidth,
                                        state = state,
                                    )
                                    if (col.secondaryFraction != null) {
                                        PillBarTrackVertical(
                                            fraction = col.secondaryFraction,
                                            accent = secondaryAccent,
                                            width = Tokens.Dashboard.PillBarPairWidth,
                                            state = state,
                                        )
                                    }
                                }
                            }
                            if (!hideCompactLabels && col.label.isNotEmpty()) {
                                val labelBg = if (isSelected) GlassPalette.PrimaryCyan else Color.Transparent
                                val labelFg = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                Box(
                                    modifier = Modifier
                                        .clip(Tokens.PillShape)
                                        .background(labelBg, Tokens.PillShape)
                                        .padding(horizontal = Tokens.Snug, vertical = Tokens.Tiny),
                                ) {
                                    Text(col.label, style = MaterialTheme.typography.labelSmall, color = labelFg, maxLines = 1)
                                }
                            }
                        }
                    }
                }
                if (state == DashboardPartState.EMPTY) {
                    Text(
                        "No data",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }
        }
    }
}

@Composable
private fun PillBarTrackVertical(
    fraction: Float,
    accent: DashboardAccent,
    width: Dp,
    state: DashboardPartState,
) {
    val entrance by rememberEntrance()
    val fillFrac = when (state) {
        DashboardPartState.EMPTY -> 0f
        DashboardPartState.LOADING -> 0.55f
        DashboardPartState.NORMAL, DashboardPartState.HIGHLIGHTED -> fraction.coerceIn(0f, 1f) * entrance
    }
    Box(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .clip(Tokens.PillShape)
            .then(
                if (state == DashboardPartState.EMPTY) {
                    Modifier.border(Tokens.Hairline, GlassPalette.TrackMuted, Tokens.PillShape)
                } else {
                    Modifier.background(GlassPalette.TrackMuted, Tokens.PillShape)
                },
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        if (fillFrac > 0f) {
            val fillColor = if (state == DashboardPartState.LOADING) GlassPalette.SkeletonFill else accent.color()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(fillFrac.coerceAtLeast(0.06f))
                    .clip(Tokens.PillShape)
                    .background(fillColor, Tokens.PillShape),
            )
        }
    }
}

/**
 * Horizontal ranked or comparative pill progress bar.
 * At font scale >= 1.3x, expands into a bordered well card with a thicker track (mocks 11c, 11e).
 */
@Composable
fun DashboardHorizontalPillBar(
    label: String,
    valueText: String,
    fraction: Float,
    modifier: Modifier = Modifier,
    accent: DashboardAccent = DashboardAccent.CYAN,
    icon: ImageVector? = null,
    state: DashboardPartState = DashboardPartState.NORMAL,
    onClick: (() -> Unit)? = null,
) {
    val large = LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE
    val barEntrance by rememberEntrance()
    val trackHeight = if (large) Tokens.Dashboard.PillRowTrackLargeHeight else Tokens.Dashboard.PillRowTrackHeight
    val shape = RoundedCornerShape(Tokens.Dashboard.InnerCorner)
    val clickMod = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    val containerMod = if (large) {
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(GlassPalette.Well, shape)
            .border(
                Tokens.Hairline,
                if (state == DashboardPartState.HIGHLIGHTED) GlassPalette.PrimaryCyan else GlassPalette.WellEdge,
                shape,
            )
            .then(clickMod)
            .padding(Tokens.Medium)
    } else {
        modifier
            .fillMaxWidth()
            .clip(shape)
            .then(clickMod)
            .padding(vertical = Tokens.Tiny)
    }

    Column(modifier = containerMod, verticalArrangement = Arrangement.spacedBy(Tokens.Snug)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            if (icon != null) {
                if (state == DashboardPartState.LOADING) {
                    Box(Modifier.size(Tokens.Dashboard.SkeletonIconSize).clip(Tokens.TagShape).background(GlassPalette.SkeletonFill))
                } else {
                    Icon(icon, contentDescription = null, tint = if (state == DashboardPartState.EMPTY) MaterialTheme.colorScheme.outline else accent.color(), modifier = Modifier.size(Tokens.IconSmall))
                }
            }
            if (state == DashboardPartState.LOADING) {
                Box(Modifier.weight(1f).height(Tokens.Dashboard.SkeletonLineHeight).clip(Tokens.PillShape).background(GlassPalette.SkeletonFill))
                Box(Modifier.width(Tokens.EmptyState).height(Tokens.Dashboard.SkeletonLineHeight).clip(Tokens.PillShape).background(GlassPalette.SkeletonFill))
            } else {
                Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                Text(
                    if (state == DashboardPartState.EMPTY) valueText.ifBlank { "No data" } else valueText,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (state == DashboardPartState.EMPTY) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(Tokens.PillShape)
                .background(GlassPalette.TrackMuted, Tokens.PillShape),
        ) {
            val fillFrac = when (state) {
                DashboardPartState.EMPTY -> 0f
                DashboardPartState.LOADING -> 0.45f
                DashboardPartState.NORMAL, DashboardPartState.HIGHLIGHTED -> fraction.coerceIn(0f, 1f) * barEntrance
            }
            if (fillFrac > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fillFrac)
                        .fillMaxHeight()
                        .clip(Tokens.PillShape)
                        .background(if (state == DashboardPartState.LOADING) GlassPalette.SkeletonFill else accent.color(), Tokens.PillShape),
                )
            }
        }
    }
}

/** One proportional slice of a [DashboardSegmentedArc]. */
data class ArcSegment(
    val fraction: Float,
    val accent: DashboardAccent,
    val label: String,
)

/**
 * 180-degree segmented arc supporting both proportional 3-segment summaries (Cleaner, mock 06)
 * and discrete block horseshoe meters (Weekly habit score, mock 03c). Moves [subLabel] above
 * the arc at font scale >= 1.3x so the central figure stays unclipped.
 */
@Composable
fun DashboardSegmentedArc(
    centerLabel: String,
    modifier: Modifier = Modifier,
    subLabel: String? = null,
    segments: List<ArcSegment> = emptyList(),
    filledBlocks: Int? = null,
    totalBlocks: Int = 12,
    blockAccent: DashboardAccent = DashboardAccent.GREEN,
    state: DashboardPartState = DashboardPartState.NORMAL,
) {
    val large = LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE
    val density = LocalDensity.current
    val strokePx = with(density) { Tokens.Dashboard.ArcStroke.toPx() }
    val glowPx = strokePx * 1.45f
    val arcEntrance by rememberEntrance()
    val highlighted = state == DashboardPartState.HIGHLIGHTED
    val spoken = when (state) {
        DashboardPartState.EMPTY -> "No data"
        DashboardPartState.LOADING -> "Loading"
        else -> listOfNotNull(subLabel, centerLabel).joinToString(", ")
    }

    Column(
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = spoken },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
    ) {
        if (large && subLabel != null && state != DashboardPartState.LOADING) {
            Text(subLabel, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        Box(
            modifier = Modifier.width(Tokens.Dashboard.ArcWidth).height(Tokens.Dashboard.ArcHeight),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val inset = strokePx
                val diameter = minOf(size.width - inset * 2f, (size.height - inset) * 2f).coerceAtLeast(1f)
                val topLeft = Offset((size.width - diameter) / 2f, size.height - diameter / 2f - strokePx / 2f)
                val arcSize = Size(diameter, diameter)
                if (state == DashboardPartState.EMPTY) {
                    drawArc(
                        color = GlassPalette.TrackMuted,
                        startAngle = 180f,
                        sweepAngle = 180f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                } else if (filledBlocks != null && totalBlocks > 0) {
                    val gap = 4f
                    val step = 180f / totalBlocks
                    for (i in 0 until totalBlocks) {
                        val color = when {
                            state == DashboardPartState.LOADING -> GlassPalette.SkeletonFill
                            i < filledBlocks * arcEntrance -> blockAccent.color()
                            else -> GlassPalette.TrackMuted
                        }
                        if (highlighted && i < filledBlocks * arcEntrance) {
                            drawArc(
                                color = color.copy(alpha = 0.26f),
                                startAngle = 180f + i * step + gap / 2f,
                                sweepAngle = (step - gap).coerceAtLeast(2f),
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = glowPx, cap = StrokeCap.Butt),
                            )
                        }
                        drawArc(
                            color = color,
                            startAngle = 180f + i * step + gap / 2f,
                            sweepAngle = (step - gap).coerceAtLeast(2f),
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Butt),
                        )
                    }
                } else {
                    val active = if (segments.isNotEmpty()) segments else listOf(ArcSegment(1f, DashboardAccent.CYAN, ""))
                    val total = active.sumOf { it.fraction.coerceAtLeast(0f).toDouble() }.toFloat().coerceAtLeast(0.001f)
                    val gap = if (active.size > 1) 4f else 0f
                    var angle = 180f
                    active.forEach { seg ->
                        val rawSweep = seg.fraction.coerceAtLeast(0f) / total * 180f
                        val sweep = (rawSweep - gap).coerceAtLeast(0f) * arcEntrance
                        if (sweep > 0f) {
                            val color = if (state == DashboardPartState.LOADING) GlassPalette.SkeletonFill else seg.accent.color()
                            if (highlighted) {
                                drawArc(
                                    color = color.copy(alpha = 0.28f),
                                    startAngle = angle,
                                    sweepAngle = sweep,
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = Stroke(width = glowPx, cap = StrokeCap.Round),
                                )
                            }
                            drawArc(
                                color = color,
                                startAngle = angle,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round),
                            )
                        }
                        angle += rawSweep
                    }
                }
            }
            if (state != DashboardPartState.LOADING) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(Tokens.SelectedCorner))
                        .background(GlassPalette.ChartBacking, RoundedCornerShape(Tokens.SelectedCorner))
                        .padding(horizontal = Tokens.Small, vertical = Tokens.Tiny),
                ) {
                    Text(
                        text = if (state == DashboardPartState.EMPTY) "No data" else centerLabel,
                        style = if (state == DashboardPartState.EMPTY) MaterialTheme.typography.labelLarge else MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (state == DashboardPartState.EMPTY) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        // The caption sits under the arc, so its box never covers the arc's end blocks (owner
        // report, 23 December 2026 PKT: the habit score box covered the gauge).
        if (!large && subLabel != null && state != DashboardPartState.EMPTY && state != DashboardPartState.LOADING) {
            Text(subLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

/** One block of a [DashboardTreemap]. */
data class TreemapItem(
    val id: String,
    val label: String,
    val valueLabel: String,
    val bytes: Long,
    val accent: DashboardAccent,
    val icon: ImageVector? = null,
)

/**
 * Proportional treemap showing top 2 (horizontal split) or top 3+ (tall left + 2 stacked right)
 * blocks, plus a full accessible [listMode] alternative using [DashboardHorizontalPillBar].
 */
@Composable
fun DashboardTreemap(
    items: List<TreemapItem>,
    onItemClick: (TreemapItem) -> Unit,
    modifier: Modifier = Modifier,
    state: DashboardPartState = DashboardPartState.NORMAL,
    listMode: Boolean = false,
) {
    if (listMode && state != DashboardPartState.EMPTY && state != DashboardPartState.LOADING) {
        val total = items.sumOf { it.bytes.coerceAtLeast(0L) }.toFloat().coerceAtLeast(1f)
        Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
            items.forEach { item ->
                DashboardHorizontalPillBar(
                    label = item.label,
                    valueText = item.valueLabel,
                    fraction = item.bytes.coerceAtLeast(0L) / total,
                    accent = item.accent,
                    icon = item.icon,
                    onClick = { onItemClick(item) },
                )
            }
        }
        return
    }
    val shape = RoundedCornerShape(Tokens.Dashboard.InnerCorner)
    val sorted = items.filter { it.bytes > 0L }.sortedByDescending { it.bytes }
    val highlighted = state == DashboardPartState.HIGHLIGHTED
    val treemapHeight = if (LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE) {
        Tokens.Dashboard.TreemapHeightLarge
    } else {
        Tokens.Dashboard.TreemapHeight
    }
    when {
        state == DashboardPartState.EMPTY || sorted.isEmpty() -> {
            Box(modifier = modifier.fillMaxWidth().height(treemapHeight)) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Tokens.Dashboard.TreemapGap)) {
                    Box(Modifier.weight(0.6f).fillMaxHeight().border(Tokens.Hairline, GlassPalette.TrackMuted, shape))
                    Box(Modifier.weight(0.4f).fillMaxHeight().border(Tokens.Hairline, GlassPalette.TrackMuted, shape))
                }
                Text(
                    "No data",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
        state == DashboardPartState.LOADING -> {
            Row(
                modifier = modifier.fillMaxWidth().height(treemapHeight),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Dashboard.TreemapGap),
            ) {
                Box(Modifier.weight(0.6f).fillMaxHeight().clip(shape).background(GlassPalette.SkeletonFill, shape))
                Column(Modifier.weight(0.4f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(Tokens.Dashboard.TreemapGap)) {
                    Box(Modifier.weight(1f).fillMaxWidth().clip(shape).background(GlassPalette.SkeletonFill, shape))
                    Box(Modifier.weight(1f).fillMaxWidth().clip(shape).background(GlassPalette.SkeletonFill, shape))
                }
            }
        }
        sorted.size == 1 -> {
            TreemapBlock(sorted[0], onItemClick, highlighted, Modifier.fillMaxWidth().height(treemapHeight))
        }
        sorted.size == 2 -> {
            val total = (sorted[0].bytes + sorted[1].bytes).toFloat().coerceAtLeast(1f)
            val leftW by animateFloatAsState((sorted[0].bytes / total).coerceIn(0.38f, 0.68f), AppMotion.spec(Tokens.Motion.PROGRESS), label = "treemap-left")
            Row(
                modifier = modifier.fillMaxWidth().height(treemapHeight),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Dashboard.TreemapGap),
            ) {
                TreemapBlock(sorted[0], onItemClick, highlighted, Modifier.weight(leftW).fillMaxHeight())
                TreemapBlock(sorted[1], onItemClick, false, Modifier.weight(1f - leftW).fillMaxHeight())
            }
        }
        else -> {
            val first = sorted[0]
            val second = sorted[1]
            val third = sorted[2]
            val total = (first.bytes + second.bytes + third.bytes).toFloat().coerceAtLeast(1f)
            // The blocks resize smoothly when the sizes change, for example after a scan.
            val leftW by animateFloatAsState((first.bytes / total).coerceIn(0.38f, 0.62f), AppMotion.spec(Tokens.Motion.PROGRESS), label = "treemap-left")
            val rightTotal = (second.bytes + third.bytes).toFloat().coerceAtLeast(1f)
            val topRightW by animateFloatAsState((second.bytes / rightTotal).coerceIn(0.42f, 0.58f), AppMotion.spec(Tokens.Motion.PROGRESS), label = "treemap-right")
            Row(
                modifier = modifier.fillMaxWidth().height(treemapHeight),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Dashboard.TreemapGap),
            ) {
                TreemapBlock(first, onItemClick, highlighted, Modifier.weight(leftW).fillMaxHeight())
                Column(Modifier.weight(1f - leftW).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(Tokens.Dashboard.TreemapGap)) {
                    TreemapBlock(second, onItemClick, false, Modifier.weight(topRightW).fillMaxWidth())
                    TreemapBlock(third, onItemClick, false, Modifier.weight(1f - topRightW).fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun TreemapBlock(
    item: TreemapItem,
    onItemClick: (TreemapItem) -> Unit,
    highlighted: Boolean,
    modifier: Modifier,
) {
    val shape = RoundedCornerShape(Tokens.Dashboard.InnerCorner)
    val bg = item.accent.color()
    val fg = item.accent.onAccentColor()
    // Each block grows in the first time the treemap shows.
    val entrance by rememberEntrance()
    BoxWithConstraints(
        modifier = modifier
            .graphicsLayer {
                alpha = entrance
                val scale = 0.9f + 0.1f * entrance
                scaleX = scale
                scaleY = scale
            }
            .pressSpring()
            .heightIn(min = Tokens.TouchTarget)
            .clip(shape)
            .background(bg, shape)
            .border(
                if (highlighted) Tokens.Dashboard.HighlightBorder else Tokens.Hairline,
                if (highlighted) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                shape,
            )
            .clickable(onClickLabel = "Open ${item.label}") { onItemClick(item) },
    ) {
        val compact = maxHeight < Tokens.Dashboard.RingHero
        val pad = if (compact) Tokens.Small else Tokens.Medium
        Column(
            modifier = Modifier.fillMaxSize().padding(pad),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            if (compact) {
                Row(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                ) {
                    if (item.icon != null) {
                        Icon(
                            item.icon,
                            contentDescription = null,
                            tint = fg,
                            modifier = Modifier.size(Tokens.IconSmall),
                        )
                    }
                    Text(
                        item.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = fg,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                ) {
                    if (item.icon != null) {
                        Icon(
                            item.icon,
                            contentDescription = null,
                            tint = fg,
                            modifier = Modifier.size(Tokens.IconSmall),
                        )
                    }
                    Text(
                        item.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = fg,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                item.valueLabel,
                style = MaterialTheme.typography.labelLarge,
                color = fg,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Compact stat tile supporting horizontal (`icon | divider | label + value`) and vertical
 * centered layouts across normal, highlighted, empty, and loading states.
 */
@Composable
fun DashboardStatTile(
    value: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    icon: ImageVector? = null,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    iconTint: Color = MaterialTheme.colorScheme.onSurface,
    vertical: Boolean = false,
    trailingIcon: ImageVector? = null,
    state: DashboardPartState = DashboardPartState.NORMAL,
    onClick: (() -> Unit)? = null,
) {
    val hideTrailing = LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE
    // A figure counts up the first time the tile shows.
    val valueEntrance by rememberEntrance()
    DashboardCard(
        modifier = modifier.heightIn(min = Tokens.TouchTarget),
        highlighted = state == DashboardPartState.HIGHLIGHTED,
        onClick = onClick,
    ) {
        if (vertical) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            ) {
                if (state == DashboardPartState.LOADING) {
                    Box(Modifier.size(Tokens.Dashboard.SkeletonIconSize).clip(Tokens.TagShape).background(GlassPalette.SkeletonFill))
                    Box(Modifier.width(Tokens.EmptyState).height(Tokens.Dashboard.SkeletonLineHeight).clip(Tokens.PillShape).background(GlassPalette.SkeletonFill))
                } else {
                    if (icon != null) {
                        Icon(icon, contentDescription = null, tint = if (state == DashboardPartState.EMPTY) MaterialTheme.colorScheme.outline else iconTint, modifier = Modifier.size(Tokens.Icon))
                    }
                    if (label != null) {
                        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    }
                    // A narrow tile shrinks its value to fit on one line, so a unit never wraps
                    // away from its number ("+2,400 mA" on a 360 dp phone at large text).
                    DashboardFitText(
                        text = if (state == DashboardPartState.EMPTY) value.ifBlank { "--" } else countUpText(value, valueEntrance),
                        style = MaterialTheme.typography.titleMedium,
                        smallest = MaterialTheme.typography.labelMedium,
                        color = if (state == DashboardPartState.EMPTY) MaterialTheme.colorScheme.onSurfaceVariant else valueColor,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                if (icon != null) {
                    if (state == DashboardPartState.LOADING) {
                        Box(Modifier.size(Tokens.Dashboard.SkeletonIconSize).clip(Tokens.TagShape).background(GlassPalette.SkeletonFill))
                    } else {
                        Icon(icon, contentDescription = null, tint = if (state == DashboardPartState.EMPTY) MaterialTheme.colorScheme.outline else iconTint, modifier = Modifier.size(Tokens.Icon))
                    }
                    Box(
                        Modifier
                            .width(Tokens.Dashboard.DividerThickness)
                            .height(Tokens.Section)
                            .background(MaterialTheme.colorScheme.outlineVariant),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
                    if (state == DashboardPartState.LOADING) {
                        Box(Modifier.fillMaxWidth(0.75f).height(Tokens.Dashboard.SkeletonLineHeight).clip(Tokens.PillShape).background(GlassPalette.SkeletonFill))
                    } else {
                        if (label != null) {
                            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            if (state == DashboardPartState.EMPTY) value.ifBlank { "--" } else countUpText(value, valueEntrance),
                            style = MaterialTheme.typography.titleMedium,
                            color = if (state == DashboardPartState.EMPTY) MaterialTheme.colorScheme.onSurfaceVariant else valueColor,
                        )
                    }
                }
                if (trailingIcon != null && !hideTrailing && state != DashboardPartState.LOADING) {
                    Icon(trailingIcon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(Tokens.IconSmall))
                }
            }
        }
    }
}

/** Filter chip model shared across Vault and dashboard filters. */
data class DashboardFilterOption(
    val id: String,
    val label: String,
    val icon: ImageVector? = null,
    val selected: Boolean = false,
    val hasDropdown: Boolean = false,
)

/** Filter chips supporting wrapping FlowRow or fixed 2-column rows (Vault mock 08a). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardFilterChips(
    options: List<DashboardFilterOption>,
    onToggle: (String) -> Unit,
    modifier: Modifier = Modifier,
    state: DashboardPartState = DashboardPartState.NORMAL,
    columns: Int? = null,
) {
    if (columns != null && columns > 0) {
        Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
            options.chunked(columns).forEach { rowItems ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                    rowItems.forEach { opt ->
                        DashboardSingleFilterChip(opt, state, onToggle, Modifier.weight(1f))
                    }
                    repeat(columns - rowItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    } else {
        FlowRow(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            verticalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            options.forEach { opt ->
                DashboardSingleFilterChip(opt, state, onToggle)
            }
        }
    }
}

@Composable
private fun DashboardSingleFilterChip(
    option: DashboardFilterOption,
    state: DashboardPartState,
    onToggle: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = option.selected && state != DashboardPartState.EMPTY && state != DashboardPartState.LOADING
    val bg = when {
        state == DashboardPartState.LOADING -> GlassPalette.SkeletonFill
        active -> GlassPalette.PrimaryCyan
        else -> GlassPalette.Well
    }
    val border = when {
        active -> GlassPalette.PrimaryCyan
        state == DashboardPartState.EMPTY -> MaterialTheme.colorScheme.outlineVariant
        else -> MaterialTheme.colorScheme.outline
    }
    val fg = when {
        active -> MaterialTheme.colorScheme.onPrimary
        state == DashboardPartState.EMPTY -> MaterialTheme.colorScheme.outline
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = modifier
            .heightIn(min = Tokens.TouchTarget)
            .clip(Tokens.PillShape)
            .background(bg, Tokens.PillShape)
            .border(Tokens.Hairline, border, Tokens.PillShape)
            .clickable(enabled = state != DashboardPartState.EMPTY && state != DashboardPartState.LOADING) {
                onToggle(option.id)
            }
            .padding(horizontal = Tokens.Medium, vertical = Tokens.Small)
            .semantics { selected = active },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Snug, Alignment.CenterHorizontally),
    ) {
        if (state == DashboardPartState.LOADING) {
            Box(Modifier.width(Tokens.EmptyState).height(Tokens.Dashboard.SkeletonLineHeight).clip(Tokens.PillShape).background(GlassPalette.TrackMuted))
        } else {
            if (option.icon != null) {
                Icon(option.icon, contentDescription = null, tint = fg, modifier = Modifier.size(Tokens.IconSmall))
            }
            Text(option.label, style = MaterialTheme.typography.labelLarge, color = fg)
            if (option.hasDropdown) {
                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = fg, modifier = Modifier.size(Tokens.IconSmall))
            }
        }
    }
}

/** Sort menu option used by [DashboardSortControl]. */
data class DashboardSortOption(val id: String, val label: String)

/** Shared dropdown sort trigger with highlighted active pill inside its menu (mocks 01, 08b). */
@Composable
fun DashboardSortControl(
    options: List<DashboardSortOption>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    state: DashboardPartState = DashboardPartState.NORMAL,
    initialExpanded: Boolean = false,
) {
    var expanded by remember { mutableStateOf(initialExpanded) }
    val selectedOption = options.firstOrNull { it.id == selectedId } ?: options.firstOrNull()
    val enabled = state != DashboardPartState.EMPTY && state != DashboardPartState.LOADING && options.isNotEmpty()
    val border = when {
        expanded || state == DashboardPartState.HIGHLIGHTED -> GlassPalette.PrimaryCyan
        state == DashboardPartState.EMPTY -> MaterialTheme.colorScheme.outlineVariant
        else -> MaterialTheme.colorScheme.outline
    }
    val fg = if (state == DashboardPartState.EMPTY) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface

    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .heightIn(min = Tokens.TouchTarget)
                .clip(Tokens.PillShape)
                .background(GlassPalette.Well, Tokens.PillShape)
                .border(Tokens.Hairline, border, Tokens.PillShape)
                .clickable(enabled = enabled) { expanded = true }
                .padding(horizontal = Tokens.Medium, vertical = Tokens.Small),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
        ) {
            if (state == DashboardPartState.LOADING) {
                Box(Modifier.width(Tokens.EmptyState).height(Tokens.Dashboard.SkeletonLineHeight).clip(Tokens.PillShape).background(GlassPalette.SkeletonFill))
            } else {
                Icon(Icons.Outlined.SwapVert, contentDescription = null, tint = fg, modifier = Modifier.size(Tokens.IconSmall))
                Text(selectedOption?.label ?: "Sort", style = MaterialTheme.typography.labelLarge, color = fg)
            }
            Icon(
                if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(Tokens.IconSmall),
            )
        }
        DropdownMenu(
            expanded = expanded && enabled,
            onDismissRequest = { expanded = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            options.forEach { option ->
                val isCurrent = option.id == selectedId
                DropdownMenuItem(
                    text = {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(Tokens.PillShape)
                                .then(if (isCurrent) Modifier.background(GlassPalette.PrimaryCyan, Tokens.PillShape) else Modifier)
                                .padding(horizontal = Tokens.Small, vertical = Tokens.Tiny),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                        ) {
                            Text(
                                option.label,
                                color = if (isCurrent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.weight(1f),
                            )
                            if (isCurrent) {
                                Icon(Icons.Outlined.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(Tokens.IconSmall))
                            }
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelect(option.id)
                    },
                )
            }
        }
    }
}


/**
 * One line of centered text at [style], or at a smaller size down to [smallest] when it does not
 * fit the width it is given. Below [smallest] it wraps as usual rather than clipping.
 */
@Composable
internal fun DashboardFitText(
    text: String,
    style: androidx.compose.ui.text.TextStyle,
    smallest: androidx.compose.ui.text.TextStyle,
    color: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    // A plain Layout (not BoxWithConstraints) so tiles in rows that ask for intrinsic heights
    // can still measure this text. Keying the fit cache on (measurer, text, big, small) ensures
    // drawBehind always invalidates when same-width text ("6.3 W" -> "3.1 W") or color changes,
    // without recreating the Compose node or TextMeasurer.
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val big = style.copy(color = color, textAlign = TextAlign.Center)
    val small = smallest.copy(color = color, textAlign = TextAlign.Center)
    val fit = remember(measurer, text, big, small) {
        DashboardFitMeasureCache(measurer, text, big, small)
    }
    val policy = remember(fit) {
        object : androidx.compose.ui.layout.MeasurePolicy {
            override fun androidx.compose.ui.layout.MeasureScope.measure(
                measurables: List<androidx.compose.ui.layout.Measurable>,
                constraints: androidx.compose.ui.unit.Constraints,
            ): androidx.compose.ui.layout.MeasureResult {
                val r = fit.pick(constraints.maxWidth)
                return layout(
                    r.size.width.coerceIn(constraints.minWidth, constraints.maxWidth),
                    r.size.height.coerceIn(constraints.minHeight, constraints.maxHeight),
                ) {}
            }

            override fun androidx.compose.ui.layout.IntrinsicMeasureScope.minIntrinsicHeight(
                measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>,
                width: Int,
            ) = fit.pick(width).size.height

            override fun androidx.compose.ui.layout.IntrinsicMeasureScope.maxIntrinsicHeight(
                measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>,
                width: Int,
            ) = fit.pick(width).size.height

            override fun androidx.compose.ui.layout.IntrinsicMeasureScope.minIntrinsicWidth(
                measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>,
                height: Int,
            ) = fit.oneLine(small).size.width

            override fun androidx.compose.ui.layout.IntrinsicMeasureScope.maxIntrinsicWidth(
                measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>,
                height: Int,
            ) = fit.oneLine(big).size.width
        }
    }
    androidx.compose.ui.layout.Layout(
        content = {},
        modifier = modifier
            .semantics { this.text = androidx.compose.ui.text.AnnotatedString(text) }
            .drawBehind {
                val r = fit.pick(size.width.roundToInt().coerceAtLeast(1))
                drawText(
                    r,
                    topLeft = Offset(
                        (size.width - r.size.width) / 2f,
                        (size.height - r.size.height) / 2f,
                    ),
                )
            },
        measurePolicy = policy,
    )
}

private class DashboardFitMeasureCache(
    private val measurer: androidx.compose.ui.text.TextMeasurer,
    private val text: String,
    private val big: androidx.compose.ui.text.TextStyle,
    private val small: androidx.compose.ui.text.TextStyle,
) {
    private var lastMaxPx: Int = -1
    private var lastResult: androidx.compose.ui.text.TextLayoutResult? = null

    fun oneLine(s: androidx.compose.ui.text.TextStyle): androidx.compose.ui.text.TextLayoutResult =
        measurer.measure(text, s, maxLines = 1, softWrap = false)

    fun pick(maxPx: Int): androidx.compose.ui.text.TextLayoutResult {
        val cached = lastResult
        if (cached != null && lastMaxPx == maxPx) return cached
        val computed = if (maxPx == androidx.compose.ui.unit.Constraints.Infinity) {
            oneLine(big)
        } else {
            val steps = 4
            var chosen: androidx.compose.ui.text.TextLayoutResult? = null
            for (i in 0..steps) {
                val f = i / steps.toFloat()
                val candidate = oneLine(big.copy(fontSize = androidx.compose.ui.unit.lerp(big.fontSize, small.fontSize, f)))
                if (candidate.size.width <= maxPx) {
                    chosen = candidate
                    break
                }
            }
            // Even the smallest size does not fit on one line: wrap rather than clip.
            chosen ?: measurer.measure(text, small, constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxPx))
        }
        lastMaxPx = maxPx
        lastResult = computed
        return computed
    }
}
