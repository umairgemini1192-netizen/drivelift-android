package com.drivelift.app.feature.cockpit.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import com.drivelift.app.ui.LocalReducedMotion
import com.drivelift.app.ui.Tokens
import kotlin.math.PI
import kotlin.math.sin

/**
 * The island's outline as one path that starts at the top centre and runs clockwise, so a
 * progress line drawn along it grows from the middle of the top edge, under the camera.
 */
internal fun islandPillOutline(size: Size, inset: Float): Path {
    val left = inset
    val top = inset
    val right = size.width - inset
    val bottom = size.height - inset
    val radius = ((bottom - top) / 2f).coerceAtLeast(0f)
    val midX = size.width / 2f
    return Path().apply {
        moveTo(midX, top)
        lineTo(right - radius, top)
        arcTo(Rect(right - 2f * radius, top, right, bottom), -90f, 180f, false)
        lineTo(left + radius, bottom)
        arcTo(Rect(left, top, left + 2f * radius, bottom), 90f, 180f, false)
        lineTo(midX, top)
    }
}

/** Draws [fromFraction]..[toFraction] of [measure]'s path as a glowing line. */
private fun DrawScope.drawGlowSegment(
    measure: PathMeasure,
    fromFraction: Float,
    toFraction: Float,
    color: Color,
    strokePx: Float,
) {
    val length = measure.length
    if (length <= 0f || toFraction <= fromFraction) return
    val segment = Path()
    measure.getSegment(fromFraction * length, toFraction * length, segment, true)
    // A wide faint line under a thin bright one reads as a glow without a blur pass.
    drawPath(segment, color.copy(alpha = 0.22f * color.alpha), style = Stroke(width = strokePx * 2.2f, cap = StrokeCap.Round))
    drawPath(segment, color.copy(alpha = 0.45f * color.alpha), style = Stroke(width = strokePx * 1.5f, cap = StrokeCap.Round))
    drawPath(segment, color, style = Stroke(width = strokePx, cap = StrokeCap.Round))
}

/**
 * A glowing line that traces the pill's edge while a download runs (owner request, 18 December
 * 2026). With a known size it grows clockwise from the top centre to the share done; without one a
 * short comet runs round the edge. [fraction] null and [running] false draws nothing.
 */
internal fun Modifier.islandProgressRing(
    fraction: Float?,
    running: Boolean,
    color: Color,
    strokeWidthPx: Float,
    tone: DownloadIslandModel.Tone? = null,
): Modifier = composed {
    val reducedMotion = LocalReducedMotion.current
    val target = fraction?.coerceIn(0f, 1f) ?: 0f
    // Owner request, 19 December 2026: the line's motion follows the transfer's state. Fast pulses
    // quickly and brightly, slow pulses slowly, paused stands still, a failed file blinks once and
    // a finished batch fills, then fades.
    val pulseMs = when (tone) {
        DownloadIslandModel.Tone.FAST -> Tokens.Cockpit.TRANSFER_FAST_PULSE_MS
        DownloadIslandModel.Tone.SLOW -> Tokens.Cockpit.TRANSFER_SLOW_PULSE_MS
        else -> null
    }
    val pulseClock = rememberIslandTicker(active = running && pulseMs != null, fps = IslandMotion.GLOW_FPS)
    val oneShot = remember { Animatable(1f) }
    LaunchedEffect(tone, reducedMotion) {
        oneShot.snapTo(1f)
        if (reducedMotion) return@LaunchedEffect
        when (tone) {
            DownloadIslandModel.Tone.FAILED -> {
                val half = Tokens.Cockpit.TRANSFER_FAIL_BLINK_MS / 2
                oneShot.animateTo(0.15f, tween(half))
                oneShot.animateTo(1f, tween(half))
            }
            DownloadIslandModel.Tone.FINISHED -> {
                kotlinx.coroutines.delay(Tokens.Cockpit.TRANSFER_FINISH_FILL_MS.toLong())
                oneShot.animateTo(0f, tween(Tokens.Cockpit.TRANSFER_FINISH_FADE_MS))
            }
            else -> Unit
        }
    }
    val shown by animateFloatAsState(
        targetValue = target,
        animationSpec = if (reducedMotion) tween(0) else tween(Tokens.Cockpit.PROGRESS_RING_MS),
        label = "island-progress",
    )
    val comet = running && fraction == null
    val time by rememberIslandTicker(active = comet)
    this
        .then(
            if (fraction != null) {
                Modifier.semantics {
                    progressBarRangeInfo = ProgressBarRangeInfo(target, 0f..1f)
                }
            } else {
                Modifier
            },
        )
        .drawWithContent {
            // The line is drawn under the pill's text, so it never covers the figures.
            if (!running && fraction == null) {
                drawContent()
                return@drawWithContent
            }
            val measure = PathMeasure().apply { setPath(islandPillOutline(size, strokeWidthPx), false) }
            // The clock is read here, while drawing, so a pulse never recomposes the pill.
            val pulse = pulseMs?.let { period ->
                val wave = 0.5f + 0.5f * sin(islandLoopPhase(pulseClock.value, period) * 2f * PI).toFloat()
                if (tone == DownloadIslandModel.Tone.FAST) 0.65f + 0.35f * wave else 0.4f + 0.6f * wave
            } ?: 1f
            val fade = pulse * oneShot.value
            val lineColor = color.copy(alpha = color.alpha * fade)
            // Faint track round the whole edge, so the share done reads against the rest.
            drawGlowSegment(measure, 0f, 1f, lineColor.copy(alpha = 0.18f * lineColor.alpha), strokeWidthPx * 0.6f)
            if (fraction != null) {
                drawGlowSegment(measure, 0f, shown.coerceAtLeast(0.004f), lineColor, strokeWidthPx)
                // A bright head shows where the line is moving.
                val head = measure.getPosition(shown.coerceIn(0f, 1f) * measure.length)
                drawCircle(Color.White.copy(alpha = 0.85f * fade), radius = strokeWidthPx * 0.9f, center = head)
            } else {
                val start = islandLoopPhase(time, Tokens.Cockpit.COMET_PERIOD_MS)
                val end = start + COMET_LENGTH
                if (end <= 1f) {
                    drawGlowSegment(measure, start, end, lineColor, strokeWidthPx)
                } else {
                    drawGlowSegment(measure, start, 1f, lineColor, strokeWidthPx)
                    drawGlowSegment(measure, 0f, end - 1f, lineColor, strokeWidthPx)
                }
            }
            drawContent()
        }
}

private const val COMET_LENGTH = 0.18f

/**
 * A coloured glow round the pill for alerts: red for heat, amber for low battery, green before a
 * prayer. It breathes at a gentle pace (at most [IslandMotion.GLOW_FPS] frames a second) and
 * holds steady with Reduce motion on or the screen off.
 */
internal fun Modifier.islandAlertGlow(color: Color?, strokeWidthPx: Float, periodMs: Long = Tokens.Cockpit.ALERT_GLOW_PERIOD_MS): Modifier = composed {
    val time by rememberIslandTicker(active = color != null, fps = IslandMotion.GLOW_FPS)
    if (color == null) return@composed this
    this.drawWithContent {
        drawContent()
        val breath = 0.5f + 0.5f * sin(islandLoopPhase(time, periodMs) * 2f * PI).toFloat()
        val alpha = 0.45f + 0.55f * breath
        val outline = islandPillOutline(size, strokeWidthPx)
        drawPath(outline, color.copy(alpha = 0.25f * alpha), style = Stroke(width = strokeWidthPx * 3f))
        drawPath(outline, color.copy(alpha = alpha), style = Stroke(width = strokeWidthPx))
    }
}

/**
 * The spring "pop" when the island changes what it shows: plugging in, a download starting or a
 * call coming in. The pill swells a little and settles back with a bounce, the way the island on
 * other phones does. Nothing moves with Reduce motion on.
 */
@Composable
internal fun Modifier.islandMorphPop(key: Any?): Modifier {
    val reducedMotion = LocalReducedMotion.current
    val scale = remember { Animatable(1f) }
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(key) {
        if (first[0]) {
            first[0] = false
            return@LaunchedEffect
        }
        if (reducedMotion) return@LaunchedEffect
        scale.snapTo(1f)
        scale.animateTo(MORPH_POP_SCALE, tween(Tokens.Cockpit.MORPH_POP_IN_MS))
        scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
    }
    return this.graphicsLayer {
        scaleX = scale.value
        scaleY = 1f + (scale.value - 1f) * 0.6f
    }
}

private const val MORPH_POP_SCALE = 1.07f
