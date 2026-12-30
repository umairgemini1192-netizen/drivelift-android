package com.drivelift.app.feature.cockpit.ui

import com.drivelift.app.ui.LightFillStatus
import com.drivelift.app.ui.color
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
import androidx.compose.ui.unit.dp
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
    DownloadIslandModel.Tone.NORMAL -> LightFillStatus.RUNNING.color()
    DownloadIslandModel.Tone.FAST -> LightFillStatus.DONE.color()
    DownloadIslandModel.Tone.SLOW -> LightFillStatus.WAITING.color()
    DownloadIslandModel.Tone.PAUSED -> LightFillStatus.PAUSED.color()
    DownloadIslandModel.Tone.FAILED -> LightFillStatus.FAILED.color()
    DownloadIslandModel.Tone.FINISHED -> LightFillStatus.DONE.color()
}

/** What the pill shows of a transfer besides its ring and its sizes, and where the speed stands. */
internal class TransferLines(
    val eta: String,
    val speed: String,
    val spot: DownloadIslandModel.SpeedSpot,
    /** The arrow beside the speed gives way first; the ring has one as well. */
    val hasArrow: Boolean,
    /** How much smaller the two lines on the right are drawn, so that they fit beside the camera whole. */
    val rightScale: Float,
)

/** The sizes a line may take, from as set down to the smallest. */
private val lineScales = generateSequence(1f) { it - SHRINK_STEP }.takeWhile { it >= MIN_SHRINK }.toList()

private fun TextStyle.smaller(scale: Float): TextStyle = copy(
    fontSize = fontSize * scale,
    lineHeight = lineHeight * scale,
    letterSpacing = if (letterSpacing.isSp) letterSpacing * scale else letterSpacing,
)

/**
 * The style of one of two lines in the pill. At large text two lines are taller than the pill, and the lower one was
 * cut at the bottom. Both then get just small enough to stand in it whole.
 */
@Composable
private fun transferLineStyle(): TextStyle {
    val style = MaterialTheme.typography.labelSmall.copy(
        fontSize = Tokens.Cockpit.IdleStackedRateTextSize,
        lineHeight = Tokens.Cockpit.IdleStackedRateLineHeight,
        fontWeight = FontWeight.SemiBold,
        fontFeatureSettings = TABULAR_DIGITS,
    )
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(style, density, measurer) {
        val room = with(density) { Tokens.Cockpit.PillHeight.roundToPx() - Tokens.GridGap.roundToPx() }
        val sizes = lineScales.map(style::smaller)
        sizes.firstOrNull { measurer.measure("0", it, maxLines = 1).size.height * 2 <= room } ?: sizes.last()
    }
}

/**
 * The time left and the speed of [figures], measured as drawn, and the side of the camera that has room for the
 * speed. The last ones stay on show until new ones arrive (owner report, 18 December 2026: the time left blanked out
 * between estimates). A transfer that does not run has no speed.
 */
@Composable
internal fun rememberTransferLines(
    figures: CockpitLiveActivity.DownloadFigures,
    pill: DownloadIslandModel.Pill,
    leftRoomDp: Float,
    rightRoomDp: Float,
    isHot: Boolean,
): TransferLines {
    // A plain holder, not state: it only carries the last figures into the next composition.
    val last = remember { arrayOf("", "") }
    val stood = remember { arrayOf(DownloadIslandModel.SpeedSpot.NONE) }
    if (figures.reading || figures.isStill) {
        last[0] = ""
        last[1] = ""
    }
    if (figures.reading) stood[0] = DownloadIslandModel.SpeedSpot.NONE
    // "Waiting" is not a time left, so it goes as soon as something moves again.
    if (pill.leftText.isNotEmpty() && !figures.isStill) last[0] = pill.leftText
    if (pill.leftBottomText.isNotEmpty()) last[1] = pill.leftBottomText
    val eta = pill.leftText.ifEmpty { last[0] }
    val isRunning = figures.status == CockpitLiveActivity.TransferState.ACTIVE
    val speed = if (figures.hasTotal && isRunning) pill.leftBottomText.ifEmpty { last[1] } else ""
    val style = transferLineStyle()
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(eta, speed, pill.rightTopText, pill.rightBottomText, style, density, leftRoomDp, rightRoomDp, isHot) {
        with(density) {
            fun wide(line: String, scale: Float = 1f) =
                if (line.isEmpty()) 0f else measurer.measure(line, style.smaller(scale), maxLines = 1, softWrap = false).size.width.toFloat()
            val beside = (
                Tokens.Cockpit.DownloadRingSize + Tokens.Snug +
                    (if (isHot) Tokens.Cockpit.IslandBatteryGlyphWidth + Tokens.Snug else Tokens.NoInset)
                ).toPx()
            val arrow = (Tokens.Cockpit.IdleStackedSpeedArrow + Tokens.GridGap).toPx()
            val left = leftRoomDp.dp.toPx()
            val right = rightRoomDp.dp.toPx()
            // At large text beside a wide camera "1.4 GB left" lost its last word. Both lines on the right get smaller
            // together until the longer one fits.
            fun scaleFor(below: String) =
                lineScales.firstOrNull { wide(pill.rightTopText, it) <= right && wide(below, it) <= right } ?: lineScales.last()
            val speedScale = scaleFor(speed)
            val speedWide = wide(speed)
            val speedWideRight = wide(speed, speedScale)
            val spot = DownloadIslandModel.speedSpot(wide(eta), speedWide, beside, left, right, speedWideRight, stood[0])
            if (spot != DownloadIslandModel.SpeedSpot.NONE) stood[0] = spot
            val hasArrow = when (spot) {
                DownloadIslandModel.SpeedSpot.LEFT -> beside + speedWide + arrow <= left
                DownloadIslandModel.SpeedSpot.RIGHT -> speedWideRight + arrow <= right
                DownloadIslandModel.SpeedSpot.NONE -> false
            }
            val rightScale = if (spot == DownloadIslandModel.SpeedSpot.RIGHT) speedScale else scaleFor(pill.rightBottomText)
            TransferLines(eta, speed, spot, hasArrow, rightScale)
        }
    }
}

/** A speed with the arrow of its way: up for an upload, down for a download. The same arrow as beside the idle speeds. */
@Composable
private fun TransferSpeed(text: String, style: TextStyle, up: Boolean, hasArrow: Boolean, tint: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.GridGap)) {
        if (hasArrow) SpeedTriangle(up = up, tint = tint, size = Tokens.Cockpit.IdleStackedSpeedArrow)
        Text(
            text = text,
            style = style.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
            modifier = Modifier.testTag("cockpit-download-speed"),
        )
    }
}

/**
 * Left of the camera: the heat sign while the phone is hot ([heat], owner report, 16 December 2026:
 * "No heating warning either"), the ring with the percent done, and the time left over the speed.
 *
 * Owner report, 18 December 2026: the speed was dropped though the pill had room, and the time left
 * blanked out between estimates. The text is measured as drawn, so both lines show whenever they fit.
 * When only one line fits, the time left stays and the speed stands on the right ([TransferLines.spot]).
 */
@Composable
internal fun CollapsedDownloadLeft(
    figures: CockpitLiveActivity.DownloadFigures,
    pill: DownloadIslandModel.Pill,
    tint: Color,
    lines: TransferLines,
    heat: IslandBatteryChipState? = null,
) {
    val spoken = if (heat != null) "${heat.spokenDescription}. ${pill.spoken}" else pill.spoken
    val stacked = transferLineStyle()
    val single = MaterialTheme.typography.labelSmall.copy(
        fontWeight = FontWeight.SemiBold,
        fontFeatureSettings = TABULAR_DIGITS,
    )
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val isSpeedHere = lines.spot == DownloadIslandModel.SpeedSpot.LEFT
    BoxWithConstraints(modifier = Modifier.semantics { contentDescription = spoken }) {
        val roomPx = with(density) { maxWidth.toPx() }
        val fixedPx = with(density) {
            (
                Tokens.Cockpit.DownloadRingSize + Tokens.Snug +
                    (if (heat != null) Tokens.Cockpit.IslandBatteryGlyphWidth + Tokens.Snug else Tokens.NoInset)
                ).toPx()
        }
        val eta = lines.eta
        // Without the speed below it the time left has its own size first, then a smaller one.
        val etaStyle: TextStyle = when {
            isSpeedHere || eta.isEmpty() -> stacked
            else -> listOf(single, stacked).firstOrNull { style ->
                fixedPx + measurer.measure(eta, style).size.width <= roomPx + 0.5f
            } ?: run {
                // Nothing fits as set (very large text beside the heat sign): shrink the line just
                // enough to show it whole, rather than cut it off.
                val natural = measurer.measure(eta, stacked).size.width.toFloat()
                val ratio = ((roomPx - fixedPx - 1f) / natural).coerceIn(MIN_SHRINK, 1f)
                stacked.smaller(ratio)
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
            if (eta.isNotEmpty() || isSpeedHere) {
                Column(verticalArrangement = Arrangement.spacedBy(Tokens.GridGap, Alignment.CenterVertically)) {
                    if (eta.isNotEmpty()) {
                        Text(
                            text = eta,
                            style = etaStyle,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip,
                            modifier = Modifier.testTag("cockpit-download-eta"),
                        )
                    }
                    if (isSpeedHere) {
                        TransferSpeed(
                            text = lines.speed,
                            style = stacked,
                            up = figures.direction == CockpitLiveActivity.TransferDirection.UP,
                            hasArrow = lines.hasArrow,
                            tint = tint,
                        )
                    }
                }
            }
        }
    }
}

private const val MIN_SHRINK = 0.7f
private const val SHRINK_STEP = 0.02f

/** Right of the camera: the size left over the total size, or over the speed when the left has no room for it. */
@Composable
internal fun CollapsedDownloadRight(
    figures: CockpitLiveActivity.DownloadFigures,
    pill: DownloadIslandModel.Pill,
    tint: Color,
    lines: TransferLines,
) {
    val style = transferLineStyle().smaller(lines.rightScale)
    Column(
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(Tokens.GridGap, Alignment.CenterVertically),
    ) {
        Text(
            text = pill.rightTopText,
            style = style,
            color = tint,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
            modifier = Modifier.testTag("cockpit-download-left"),
        )
        if (lines.spot == DownloadIslandModel.SpeedSpot.RIGHT) {
            TransferSpeed(
                text = lines.speed,
                style = style,
                up = figures.direction == CockpitLiveActivity.TransferDirection.UP,
                hasArrow = lines.hasArrow,
                tint = tint,
            )
        } else {
            Text(
                text = pill.rightBottomText,
                style = style.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                modifier = Modifier.testTag("cockpit-download-total"),
            )
        }
    }
}
