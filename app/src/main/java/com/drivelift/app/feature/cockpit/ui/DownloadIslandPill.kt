package com.drivelift.app.feature.cockpit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.TABULAR_DIGITS
import com.drivelift.app.ui.Tokens

private const val DOWNLOAD_SPIN_MS = 1_200
private const val INDETERMINATE_SWEEP = 90f
private const val RING_STROKE_FRACTION = 0.12f

/**
 * Animated download glyph for the island: a ring that fills with the download's progress with the
 * percent done inside it (owner report, 18 December 2026: "why I can't have all information on the
 * island"). While the size is unknown a short arc turns round the ring and an arrow sits inside.
 * It moves at most [IslandMotion.SMOOTH_FPS] frames a second, only with the screen on, and stands
 * still with Reduce motion on.
 */
@Composable
internal fun DownloadProgressRing(
    fraction: Float?,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val time by rememberIslandTicker(active = fraction == null)
    val spinDegrees = islandLoopPhase(time, DOWNLOAD_SPIN_MS.toLong()) * 360f
    val track = GlassPalette.Dim
    val measurer = rememberTextMeasurer()
    val percentStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = Tokens.Cockpit.DownloadRingPercentSize,
        fontWeight = FontWeight.Bold,
        fontFeatureSettings = TABULAR_DIGITS,
        color = MaterialTheme.colorScheme.onSurface,
    )
    val percent = fraction?.let { (it.coerceIn(0f, 1f) * 100f).toInt().coerceAtMost(99) }
    Canvas(
        modifier = modifier
            .size(Tokens.Cockpit.DownloadRingSize)
            .testTag("cockpit-download-ring"),
    ) {
        val strokeWidth = size.minDimension * RING_STROKE_FRACTION
        val inset = strokeWidth / 2f
        val arcSize = androidx.compose.ui.geometry.Size(size.width - strokeWidth, size.height - strokeWidth)
        val topLeft = Offset(inset, inset)
        drawArc(track, 0f, 360f, false, topLeft, arcSize, style = Stroke(strokeWidth))
        if (fraction != null && percent != null) {
            drawArc(
                tint, -90f, 360f * fraction.coerceIn(0f, 1f), false, topLeft, arcSize,
                style = Stroke(strokeWidth, cap = StrokeCap.Round),
            )
            val text = measurer.measure("$percent", percentStyle)
            drawText(
                text,
                topLeft = Offset(
                    (size.width - text.size.width) / 2f,
                    (size.height - text.size.height) / 2f,
                ),
            )
        } else {
            drawArc(
                tint, spinDegrees - 90f, INDETERMINATE_SWEEP, false, topLeft, arcSize,
                style = Stroke(strokeWidth, cap = StrokeCap.Round),
            )
            // The arrow: a short shaft and a head.
            val cx = size.width / 2f
            val top = size.height * 0.30f
            val tip = size.height * 0.68f
            val head = size.width * 0.16f
            drawLine(tint, Offset(cx, top), Offset(cx, tip), strokeWidth, StrokeCap.Round)
            val path = Path().apply {
                moveTo(cx - head, tip - head)
                lineTo(cx, tip)
                lineTo(cx + head, tip - head)
            }
            drawPath(path, tint, style = Stroke(strokeWidth, cap = StrokeCap.Round))
        }
    }
}

/**
 * Left of the camera: the heat sign while the phone is hot ([heat], owner report, 16 December 2026:
 * "No heating warning either"), the ring with the percent done, and the time left over the speed.
 *
 * Owner report, 18 December 2026: the speed was dropped though the pill had room, and the time left
 * blanked out between estimates. The text is now measured as drawn, so both lines show whenever
 * they fit; when only one line fits (very large text), the time left stays and the speed moves to the
 * expanded card; and the last time left and speed stay on show until new ones arrive.
 */
@Composable
internal fun CollapsedDownloadLeft(
    figures: CockpitLiveActivity.DownloadFigures,
    pill: DownloadIslandModel.Pill,
    tint: Color,
    @Suppress("UNUSED_PARAMETER") fit: DownloadIslandModel.LeftFit,
    heat: IslandBatteryChipState? = null,
) {
    val spoken = if (heat != null) "${heat.spokenDescription}. ${pill.spoken}" else pill.spoken
    // Keep the last time left and speed while the next estimate is worked out.
    // A plain holder, not state: it only carries the last figures into the next composition.
    val last = remember { arrayOf("", "") }
    if (figures.reading) {
        last[0] = ""
        last[1] = ""
    }
    if (pill.leftText.isNotEmpty()) last[0] = pill.leftText
    if (pill.leftBottomText.isNotEmpty()) last[1] = pill.leftBottomText
    val eta = pill.leftText.ifEmpty { last[0] }
    val speed = if (figures.hasTotal) pill.leftBottomText.ifEmpty { last[1] } else ""
    val stacked = MaterialTheme.typography.labelSmall.copy(
        fontSize = Tokens.Cockpit.IdleStackedRateTextSize,
        lineHeight = Tokens.Cockpit.IdleStackedRateLineHeight,
        fontWeight = FontWeight.SemiBold,
        fontFeatureSettings = TABULAR_DIGITS,
    )
    val single = MaterialTheme.typography.labelSmall.copy(
        fontWeight = FontWeight.SemiBold,
        fontFeatureSettings = TABULAR_DIGITS,
    )
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier = Modifier.semantics { contentDescription = spoken }) {
        val roomPx = with(density) { maxWidth.toPx() }
        val fixedPx = with(density) {
            (
                Tokens.Cockpit.DownloadRingSize + Tokens.Snug +
                    (if (heat != null) Tokens.Cockpit.IslandBatteryGlyphWidth + Tokens.Snug else Tokens.NoInset)
                ).toPx()
        }
        val lines = listOf(eta, speed).filter { it.isNotEmpty() }
        fun fitsStacked(line: String) = fixedPx + measurer.measure(line, stacked).size.width <= roomPx + 0.5f
        val bothFit = lines.size == 2 && lines.all(::fitsStacked)
        // One line only: the time left keeps its place and never blanks out. Each line is measured
        // on its own (Codex review), so a short time left still shows when only the longer speed
        // lacks room. The speed shows alone only when there is no time left yet.
        val one: Pair<String, TextStyle>? = if (bothFit || lines.isEmpty()) {
            null
        } else {
            lines.firstNotNullOfOrNull { line ->
                listOf(single, stacked).firstOrNull { style ->
                    fixedPx + measurer.measure(line, style).size.width <= roomPx + 0.5f
                }?.let { line to it }
            } ?: lines.first().let { line ->
                // Nothing fits as set (very large text beside the heat sign): shrink the time left
                // just enough to show it whole, rather than cut it off.
                val natural = measurer.measure(line, stacked).size.width.toFloat()
                val ratio = ((roomPx - fixedPx - 1f) / natural).coerceIn(MIN_SHRINK, 1f)
                line to stacked.copy(fontSize = stacked.fontSize * ratio, lineHeight = stacked.lineHeight * ratio)
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
        ) {
            if (heat != null) {
                IslandHeatWarningGlyph(tint = GlassPalette.DestructiveRed, wide = false)
            }
            DownloadProgressRing(fraction = figures.fraction, tint = tint)
            when {
                one != null -> {
                    val (shown, style) = one
                    Text(
                        text = shown,
                        style = style,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier.testTag(if (shown == eta) "cockpit-download-eta" else "cockpit-download-speed"),
                    )
                }
                bothFit -> {
                    Column(verticalArrangement = Arrangement.spacedBy(Tokens.GridGap, Alignment.CenterVertically)) {
                        lines.forEachIndexed { index, line ->
                            Text(
                                text = line,
                                style = stacked.copy(fontWeight = if (index == 0) FontWeight.SemiBold else FontWeight.Medium),
                                color = if (index == 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Clip,
                                modifier = Modifier.testTag(if (index == 0 && line == eta) "cockpit-download-eta" else "cockpit-download-speed"),
                            )
                        }
                    }
                }
                else -> Unit
            }
        }
    }
}


private const val MIN_SHRINK = 0.7f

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
