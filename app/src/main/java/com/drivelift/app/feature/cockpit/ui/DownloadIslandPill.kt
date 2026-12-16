package com.drivelift.app.feature.cockpit.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LocalReducedMotion
import com.drivelift.app.ui.TABULAR_DIGITS
import com.drivelift.app.ui.Tokens

private const val DOWNLOAD_SPIN_MS = 1_200
private const val DOWNLOAD_BOB_MS = 900
private const val INDETERMINATE_SWEEP = 90f
private const val RING_STROKE_FRACTION = 0.12f
private const val ARROW_BOB_FRACTION = 0.10f

/**
 * Animated download glyph for the island: a ring that fills with the download's progress and an
 * arrow inside it that moves gently up and down while bytes arrive. When the total size is
 * unknown, a short arc turns around the ring instead. With reduced motion everything stands still.
 */
@Composable
internal fun DownloadProgressRing(
    fraction: Float?,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val animate = !LocalReducedMotion.current
    val transition = rememberInfiniteTransition(label = "island-download")
    val spin: State<Float> = if (animate && fraction == null) {
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(DOWNLOAD_SPIN_MS, easing = LinearEasing), RepeatMode.Restart),
            label = "island-download-spin",
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }
    val bob: State<Float> = if (animate) {
        transition.animateFloat(
            initialValue = -1f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(DOWNLOAD_BOB_MS, easing = LinearEasing), RepeatMode.Reverse),
            label = "island-download-bob",
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }
    val spinDegrees by spin
    val bobPhase by bob
    val track = GlassPalette.Dim
    Canvas(modifier = modifier.size(Tokens.IconSmall).testTag("cockpit-download-ring")) {
        val strokeWidth = size.minDimension * RING_STROKE_FRACTION
        val inset = strokeWidth / 2f
        val arcSize = androidx.compose.ui.geometry.Size(size.width - strokeWidth, size.height - strokeWidth)
        val topLeft = Offset(inset, inset)
        drawArc(track, 0f, 360f, false, topLeft, arcSize, style = Stroke(strokeWidth))
        if (fraction != null) {
            drawArc(
                tint, -90f, 360f * fraction.coerceIn(0f, 1f), false, topLeft, arcSize,
                style = Stroke(strokeWidth, cap = StrokeCap.Round),
            )
        } else {
            drawArc(
                tint, spinDegrees - 90f, INDETERMINATE_SWEEP, false, topLeft, arcSize,
                style = Stroke(strokeWidth, cap = StrokeCap.Round),
            )
        }
        // The arrow: a short shaft and a head, nudged up and down by [bobPhase].
        val cx = size.width / 2f
        val dy = size.height * ARROW_BOB_FRACTION * bobPhase
        val top = size.height * 0.30f + dy
        val tip = size.height * 0.68f + dy
        val head = size.width * 0.16f
        val arrowStroke = Stroke(strokeWidth, cap = StrokeCap.Round)
        drawLine(tint, Offset(cx, top), Offset(cx, tip), strokeWidth, StrokeCap.Round)
        val path = Path().apply {
            moveTo(cx - head, tip - head)
            lineTo(cx, tip)
            lineTo(cx + head, tip - head)
        }
        drawPath(path, tint, style = arrowStroke)
    }
}

/**
 * Left of the camera: the heat sign while the phone is hot ([heat], owner report, 16 December 2026:
 * "No heating warning either"), the animated ring, and the time left over the speed. [fit] says how
 * much of the text has room; the speed goes first, then the time left.
 */
@Composable
internal fun CollapsedDownloadLeft(
    figures: CockpitLiveActivity.DownloadFigures,
    pill: DownloadIslandModel.Pill,
    tint: Color,
    fit: DownloadIslandModel.LeftFit,
    heat: IslandBatteryChipState? = null,
) {
    val spoken = if (heat != null) "${heat.spokenDescription}. ${pill.spoken}" else pill.spoken
    Row(
        modifier = Modifier.semantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
    ) {
        if (heat != null) {
            IslandHeatWarningGlyph(tint = GlassPalette.DestructiveRed, wide = false)
        }
        DownloadProgressRing(fraction = figures.fraction, tint = tint)
        val lines = when (fit) {
            DownloadIslandModel.LeftFit.ALL -> DownloadIslandModel.leftLines(pill)
            DownloadIslandModel.LeftFit.TOP_ONLY -> listOf(pill.leftText).filter { it.isNotEmpty() }
            DownloadIslandModel.LeftFit.RING_ONLY -> emptyList()
        }
        if (lines.size == 1) {
            Text(
                text = lines[0],
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = TABULAR_DIGITS,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                modifier = Modifier.testTag(
                    if (lines[0] == pill.leftText) "cockpit-download-eta" else "cockpit-download-speed",
                ),
            )
        } else if (lines.size == 2) {
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.GridGap, Alignment.CenterVertically)) {
                lines.forEachIndexed { index, line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = Tokens.Cockpit.IdleStackedRateTextSize,
                            lineHeight = Tokens.Cockpit.IdleStackedRateLineHeight,
                            fontWeight = if (index == 0) FontWeight.SemiBold else FontWeight.Medium,
                            fontFeatureSettings = TABULAR_DIGITS,
                        ),
                        color = if (index == 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier.testTag(if (index == 0) "cockpit-download-eta" else "cockpit-download-speed"),
                    )
                }
            }
        }
    }
}

/** Right of the camera: the size left over the total size, two short lines. */
@Composable
internal fun CollapsedDownloadRight(pill: DownloadIslandModel.Pill, tint: Color) {
    Column(
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(Tokens.GridGap, Alignment.CenterVertically),
    ) {
        listOf(pill.rightTopText, pill.rightBottomText).forEachIndexed { index, line ->
            Text(
                text = line,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = Tokens.Cockpit.IdleStackedRateTextSize,
                    lineHeight = Tokens.Cockpit.IdleStackedRateLineHeight,
                    fontWeight = if (index == 0) FontWeight.SemiBold else FontWeight.Medium,
                    fontFeatureSettings = TABULAR_DIGITS,
                ),
                color = if (index == 0) tint else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                modifier = Modifier.testTag(if (index == 0) "cockpit-download-left" else "cockpit-download-total"),
            )
        }
    }
}
