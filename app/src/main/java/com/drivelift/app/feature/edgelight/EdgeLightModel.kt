package com.drivelift.app.feature.edgelight

import androidx.compose.ui.graphics.Color
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LightFillStatus
import com.drivelift.app.ui.MotionLevel
import com.drivelift.app.ui.Tokens
import kotlin.math.PI
import kotlin.math.sin

/**
 * Stages of the Edge Light animation:
 * spark draws a circle (~1 s) -> the circle stretches into the screen's rounded edge (~0.6 s) ->
 * smoke rolls in from every edge and stays, drifting slowly, for as long as the light is on ->
 * closes once and fades out when finished.
 */
enum class EdgeLightPhase {
    IDLE,
    SPARK_CIRCLE,
    BLOOM_STRETCH,
    SMOKY_DRIFT,
    CLOSE_AND_FADE,
    CALL_PULSE,
    MESSAGE_SWEEP,
}

/** Which live source drives the Edge Light right now. */
enum class EdgeLightSource {
    NONE,
    UPLOAD,
    DOWNLOAD,
    EXPORT,
    HEAT,
    CALL,
    MESSAGE,
    PREVIEW,
}

/** Snapshot drawn by both the system overlay window and the Settings preview canvas. */
data class EdgeLightState(
    val active: Boolean = false,
    val phase: EdgeLightPhase = EdgeLightPhase.IDLE,
    val source: EdgeLightSource = EdgeLightSource.NONE,
    val progress: Float = 0f,
    val status: LightFillStatus = LightFillStatus.RUNNING,
    val color: Color = GlassPalette.PrimaryCyan,
    val startedAtMs: Long = 0L,
    /** Time since [phase] began. */
    val phaseElapsedMs: Long = 0L,
    /** Time since the light came on. The smoke drifts by this, so it never jumps between phases. */
    val elapsedMs: Long = 0L,
    /** The same smoke as a still picture: nothing moves and no frames are drawn. */
    val stillMode: Boolean = false,
)

/**
 * Whether the light holds still. Battery Saver, a warm phone (both [MotionLevel.CALM]) and Android's
 * "Remove animations" ([MotionLevel.STILL]) stop every endless loop in the app, this one included.
 * The "Phone getting warm" light is always still: it must not add to the heat it warns about.
 */
fun edgeLightHoldsStill(level: MotionLevel, source: EdgeLightSource): Boolean =
    level != MotionLevel.FULL || source == EdgeLightSource.HEAT

/**
 * Pure phase transition helper so timeline staging stays deterministic and unit-testable. The smoke
 * phase has no end of its own: it lasts until the light finishes. When [stillMode] is true the light
 * skips the opening and the closing and shows the smoke at once.
 */
fun computeEdgeLightPhase(
    elapsedMs: Long,
    finishing: Boolean,
    finishElapsedMs: Long,
    stillMode: Boolean,
): EdgeLightPhase {
    if (finishing) {
        return if (finishElapsedMs >= Tokens.EdgeLight.CLOSE_FADE_MS || stillMode) {
            EdgeLightPhase.IDLE
        } else {
            EdgeLightPhase.CLOSE_AND_FADE
        }
    }
    return when {
        stillMode -> EdgeLightPhase.SMOKY_DRIFT
        elapsedMs < Tokens.EdgeLight.SPARK_CIRCLE_MS -> EdgeLightPhase.SPARK_CIRCLE
        elapsedMs < Tokens.EdgeLight.SPARK_CIRCLE_MS + Tokens.EdgeLight.BLOOM_STRETCH_MS -> EdgeLightPhase.BLOOM_STRETCH
        else -> EdgeLightPhase.SMOKY_DRIFT
    }
}

/** How long [phase] has been running, given the time since the light came on. */
fun edgeLightPhaseElapsedMs(phase: EdgeLightPhase, elapsedMs: Long, stillMode: Boolean): Long {
    val startsAt = when {
        stillMode -> 0L
        phase == EdgeLightPhase.BLOOM_STRETCH -> Tokens.EdgeLight.SPARK_CIRCLE_MS
        phase == EdgeLightPhase.SMOKY_DRIFT -> Tokens.EdgeLight.SPARK_CIRCLE_MS + Tokens.EdgeLight.BLOOM_STRETCH_MS
        else -> 0L
    }
    return (elapsedMs - startsAt).coerceAtLeast(0L)
}

/** Brightness of the incoming call pulse, 0.45 to 1, shared by the rim and the smoke. */
fun edgeCallPulse(state: EdgeLightState): Float {
    if (state.stillMode) return 0.85f
    val turn = (state.phaseElapsedMs % Tokens.EdgeLight.CALL_PULSE_PERIOD_MS).toFloat() / Tokens.EdgeLight.CALL_PULSE_PERIOD_MS
    return 0.45f + 0.55f * (0.5f + 0.5f * sin(turn * 2f * PI.toFloat()))
}

/**
 * How strong the smoke is right now, 0 to 1. It rises as the ring lands on the screen edge and then
 * stays at 1 until the light ends; only the closing, a call's pulse and a message's single sweep
 * bring it down again.
 */
fun edgeSmokeStrength(state: EdgeLightState): Float {
    if (!state.active || state.phase == EdgeLightPhase.IDLE) return 0f
    if (state.stillMode) return 1f
    val t = state.phaseElapsedMs.toFloat()
    return when (state.phase) {
        EdgeLightPhase.IDLE, EdgeLightPhase.SPARK_CIRCLE -> 0f
        EdgeLightPhase.BLOOM_STRETCH -> smokeRise(t - Tokens.EdgeLight.BLOOM_STRETCH_MS)
        EdgeLightPhase.SMOKY_DRIFT -> smokeRise(t)
        EdgeLightPhase.CLOSE_AND_FADE -> (1f - t / Tokens.EdgeLight.CLOSE_FADE_MS).coerceIn(0f, 1f)
        EdgeLightPhase.CALL_PULSE -> smokeRise(t - Tokens.EdgeLight.SMOKE_LEAD_MS) * (0.55f + 0.45f * edgeCallPulse(state))
        EdgeLightPhase.MESSAGE_SWEEP -> edgeSweepFade(state)
    }
}

/** A message sweep's own fade: in over the first moments, out over the last fifth. */
fun edgeSweepFade(state: EdgeLightState): Float {
    if (state.stillMode) return 1f
    val p = (state.phaseElapsedMs.toFloat() / Tokens.EdgeLight.MESSAGE_SWEEP_MS).coerceIn(0f, 1f)
    return minOf(p / 0.08f, (1f - p) / 0.22f, 1f)
}

/** 0 to 1 as the smoke rolls in; [sinceEdgeMs] counts from the ring landing on the screen edge. */
private fun smokeRise(sinceEdgeMs: Float): Float {
    val p = ((sinceEdgeMs + Tokens.EdgeLight.SMOKE_LEAD_MS) / Tokens.EdgeLight.SMOKE_RISE_MS).coerceIn(0f, 1f)
    return p * p * (3f - 2f * p)
}

/** Normalizes any progress figure into 0f..1f for the perimeter fill. */
fun normalizeEdgeProgress(fraction: Float?): Float =
    fraction?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f

/**
 * Colour for each Edge Light source. Picked colours apply while running; done stays green and
 * failed stays red so their meaning is never lost.
 */
fun edgeLightColorFor(
    source: EdgeLightSource,
    status: LightFillStatus,
    settings: EdgeLightSettings = EdgeLightSettings(),
): Color = when (source) {
    EdgeLightSource.HEAT -> settings.heatColor.color
    EdgeLightSource.CALL -> settings.callColor.color
    EdgeLightSource.MESSAGE -> settings.messageColor?.color ?: GlassPalette.PrimaryCyan
    EdgeLightSource.NONE -> GlassPalette.PrimaryCyan
    EdgeLightSource.UPLOAD, EdgeLightSource.DOWNLOAD, EdgeLightSource.EXPORT, EdgeLightSource.PREVIEW -> when (status) {
        LightFillStatus.DONE -> GlassPalette.SuccessGreen
        LightFillStatus.FAILED -> GlassPalette.DestructiveRed
        LightFillStatus.WAITING -> GlassPalette.HudAmber
        LightFillStatus.PAUSED -> GlassPalette.PausedGrey
        LightFillStatus.RUNNING -> when (source) {
            EdgeLightSource.UPLOAD -> settings.uploadColor.color
            EdgeLightSource.DOWNLOAD -> settings.downloadColor.color
            EdgeLightSource.EXPORT -> settings.exportColor.color
            else -> settings.uploadColor.color
        }
    }
}
