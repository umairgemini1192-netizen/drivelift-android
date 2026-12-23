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
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.ui.CockpitLivePalette
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.TABULAR_DIGITS
import com.drivelift.app.ui.Tokens

private const val INDETERMINATE_SWEEP = 90f
private const val RING_STROKE_FRACTION = 0.12f

/**
 * Thin LightFill capsule badge for the Dynamic Island: fills with a soft glowing sheet of light
 * from bottom to top, showing the percentage or state icon (arrow, pause bars, exclamation, tick)
 * so colour is never the only sign. Same 22 dp footprint as before so nothing clips on Pixel 8 Pro.
 */
@Composable
internal fun LightFillIslandStrip(
    fraction: Float?,
    tint: Color,
    modifier: Modifier = Modifier,
    tone: DownloadIslandModel.Tone = DownloadIslandModel.Tone.NORMAL,
    direction: CockpitLiveActivity.TransferDirection = CockpitLiveActivity.TransferDirection.DOWN,
) {
    val active = tone == DownloadIslandModel.Tone.NORMAL || tone == DownloadIslandModel.Tone.FAST || tone == DownloadIslandModel.Tone.SLOW
    val time by rememberIslandTicker(active = active && com.drivelift.app.ui.LocalMotionLevel.current == com.drivelift.app.ui.MotionLevel.FULL)
    val measurer = rememberTextMeasurer()
    val percentStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = Tokens.Cockpit.DownloadRingPercentSize,
        fontWeight = FontWeight.Bold,
        fontFeatureSettings = TABULAR_DIGITS,
        color = MaterialTheme.colorScheme.onSurface,
    )
    val percent = fraction?.let { (it.coerceIn(0f, 1f) * 100f).toInt().coerceAtMost(99) }
    val up = direction == CockpitLiveActivity.TransferDirection.UP
    val state = transferStateLabel(tone, up)
    val corner = Tokens.Cockpit.DownloadRingSize.value * 0.28f
    Canvas(
        modifier = modifier
            .size(Tokens.Cockpit.DownloadRingSize)
            .testTag("cockpit-download-ring")
            .semantics { stateDescription = state },
    ) {
        val strokeWidth = size.minDimension * RING_STROKE_FRACTION
        val rad = androidx.compose.ui.geometry.CornerRadius(corner * density, corner * density)
        drawRoundRect(GlassPalette.TrackMuted, cornerRadius = rad)
        val fillFrac = when (tone) {
            DownloadIslandModel.Tone.FINISHED -> 1f
            DownloadIslandModel.Tone.FAILED -> 1f
            else -> fraction?.coerceIn(0f, 1f)
        }
        val phase = islandLoopPhase(time, Tokens.Cockpit.DOWNLOAD_SPIN_MS)
        if (fillFrac != null) {
            val topY = size.height * (1f - fillFrac)
            val wave = if (active && fillFrac in 0.02f..0.98f) {
                kotlin.math.sin(phase * 2f * kotlin.math.PI).toFloat() * strokeWidth * 0.65f
            } else {
                0f
            }
            val path = Path().apply {
                moveTo(0f, size.height)
                lineTo(0f, (topY + wave).coerceIn(0f, size.height))
                quadraticTo(size.width / 2f, (topY - wave).coerceIn(0f, size.height), size.width, (topY + wave).coerceIn(0f, size.height))
                lineTo(size.width, size.height)
                close()
            }
            drawPath(path, tint.copy(alpha = Tokens.LightFill.FILL_MAX_ALPHA))
            if (fillFrac in 0.02f..0.98f) {
                drawLine(
                    tint.copy(alpha = Tokens.LightFill.EDGE_CORE_ALPHA),
                    Offset(0f, topY),
                    Offset(size.width, topY),
                    strokeWidth = strokeWidth * 0.7f,
                )
            }
        } else {
            val bandY = size.height * (0.2f + 0.6f * (0.5f + 0.5f * kotlin.math.sin(phase * 2f * kotlin.math.PI).toFloat()))
            drawRect(tint.copy(alpha = Tokens.LightFill.FILL_MAX_ALPHA), Offset(0f, bandY - size.height * 0.2f), androidx.compose.ui.geometry.Size(size.width, size.height * 0.4f))
        }
        drawRoundRect(tint.copy(alpha = 0.7f), cornerRadius = rad, style = Stroke(strokeWidth * 0.7f))
        val cx = size.width / 2f
        val cy = size.height / 2f
        when (tone) {
            DownloadIslandModel.Tone.FINISHED -> {
                val tick = Path().apply {
                    moveTo(size.width * 0.28f, cy)
                    lineTo(size.width * 0.44f, size.height * 0.65f)
                    lineTo(size.width * 0.72f, size.height * 0.35f)
                }
                drawPath(tick, tint, style = Stroke(strokeWidth, cap = StrokeCap.Round))
            }
            DownloadIslandModel.Tone.FAILED -> {
                drawLine(tint, Offset(cx, size.height * 0.26f), Offset(cx, size.height * 0.58f), strokeWidth, StrokeCap.Round)
                drawCircle(tint, radius = strokeWidth * 0.72f, center = Offset(cx, size.height * 0.72f))
            }
            DownloadIslandModel.Tone.PAUSED -> {
                val barTop = size.height * 0.32f
                val barBottom = size.height * 0.68f
                drawLine(tint, Offset(size.width * 0.40f, barTop), Offset(size.width * 0.40f, barBottom), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(size.width * 0.60f, barTop), Offset(size.width * 0.60f, barBottom), strokeWidth, StrokeCap.Round)
            }
            else -> if (fraction != null && percent != null) {
                val text = measurer.measure("$percent", percentStyle)
                drawText(
                    text,
                    topLeft = Offset((size.width - text.size.width) / 2f, (size.height - text.size.height) / 2f),
                )
                val badgeRadius = size.width * 0.19f
                val badge = Offset(size.width - badgeRadius * 0.7f, badgeRadius * 0.7f)
                drawCircle(CockpitLivePalette.Oled, radius = badgeRadius, center = badge)
                drawArrow(badge, badgeRadius * 0.6f, up, tint, strokeWidth * 0.8f)
            } else {
                drawArrow(Offset(cx, cy), size.height * 0.19f, up, tint, strokeWidth)
            }
        }
    }
}

/** An arrow centred on [center], [half] long each way, pointing up or down. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawArrow(
    center: Offset,
    half: Float,
    up: Boolean,
    tint: Color,
    strokeWidth: Float,
) {
    val tail = if (up) center.y + half else center.y - half
    val tip = if (up) center.y - half else center.y + half
    val head = half * 0.85f
    val back = if (up) head else -head
    drawLine(tint, Offset(center.x, tail), Offset(center.x, tip), strokeWidth, StrokeCap.Round)
    val path = Path().apply {
        moveTo(center.x - head, tip + back)
        lineTo(center.x, tip)
        lineTo(center.x + head, tip + back)
    }
    drawPath(path, tint, style = Stroke(strokeWidth, cap = StrokeCap.Round))
}

/** What the ring says to TalkBack and to tests, for example "uploading fast". */
internal fun transferStateLabel(tone: DownloadIslandModel.Tone, up: Boolean): String {
    val verb = if (up) "uploading" else "downloading"
    return when (tone) {
        DownloadIslandModel.Tone.NORMAL -> verb
        DownloadIslandModel.Tone.FAST -> "$verb fast"
        DownloadIslandModel.Tone.SLOW -> "$verb slowly"
        DownloadIslandModel.Tone.PAUSED -> "paused"
        DownloadIslandModel.Tone.FAILED -> "a file failed"
        DownloadIslandModel.Tone.FINISHED -> "finished"
    }
}

/**
 * The pill's colour for a transfer (owner request, 19 December 2026): cyan at a normal speed,
 * green when fast or finished, amber when slow, grey while paused and red when a file failed.
 */
internal fun transferToneColor(tone: DownloadIslandModel.Tone): Color = when (tone) {
    DownloadIslandModel.Tone.NORMAL -> com.drivelift.app.ui.LightFillStatus.RUNNING.color()
    DownloadIslandModel.Tone.FAST -> com.drivelift.app.ui.LightFillStatus.DONE.color()
    DownloadIslandModel.Tone.SLOW -> com.drivelift.app.ui.LightFillStatus.WAITING.color()
    DownloadIslandModel.Tone.PAUSED -> com.drivelift.app.ui.LightFillStatus.PAUSED.color()
    DownloadIslandModel.Tone.FAILED -> com.drivelift.app.ui.LightFillStatus.FAILED.color()
    DownloadIslandModel.Tone.FINISHED -> com.drivelift.app.ui.LightFillStatus.DONE.color()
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
        // One line only: the time left keeps its place and never blanks out.
        val one: Pair<String, TextStyle>? = if (bothFit || lines.isEmpty()) {
            null
        } else {
            // With a time left, it is the one line shown (Codex review): its own styles first, then
            // shrunk to fit. The speed shows alone only while there is no time left yet.
            val line = lines.first()
            listOf(single, stacked).firstOrNull { style ->
                fixedPx + measurer.measure(line, style).size.width <= roomPx + 0.5f
            }?.let { line to it } ?: run {
                // Nothing fits as set (very large text beside the heat sign): shrink the line just
                // enough to show it whole, rather than cut it off.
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
            LightFillIslandStrip(
                fraction = figures.fraction,
                tint = tint,
                tone = DownloadIslandModel.tone(figures),
                direction = figures.direction,
            )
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
