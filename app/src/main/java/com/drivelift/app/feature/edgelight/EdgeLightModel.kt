package com.drivelift.app.feature.edgelight

import androidx.compose.ui.graphics.Color
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LightFillStatus
import com.drivelift.app.ui.Tokens

/**
 * Stages of the Edge Light animation:
 * spark draws a circle (~1 s) -> ring blooms & stretches to the screen corners ->
 * soft smoky glow drifts inward for ~3 s -> thin perimeter line stays ->
 * closes once and fades out when finished.
 */
enum class EdgeLightPhase {
    IDLE,
    SPARK_CIRCLE,
    BLOOM_STRETCH,
    SMOKY_DRIFT,
    THIN_LINE,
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
    val phaseElapsedMs: Long = 0L,
    val stillMode: Boolean = false,
)

/**
 * Pure phase transition helper so timeline staging stays deterministic and unit-testable.
 * When [stillMode] is true (reduced motion or Battery Saver), intro motion is replaced by a
 * single still soft glow ([EdgeLightPhase.SMOKY_DRIFT]) for [Tokens.EdgeLight.STILL_GLOW_MS]
 * before settling to a steady thin line.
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
    val safeElapsed = elapsedMs.coerceAtLeast(0L)
    if (stillMode) {
        return if (safeElapsed < Tokens.EdgeLight.STILL_GLOW_MS) {
            EdgeLightPhase.SMOKY_DRIFT
        } else {
            EdgeLightPhase.THIN_LINE
        }
    }
    val bloomStart = Tokens.EdgeLight.SPARK_CIRCLE_MS
    val smokyStart = bloomStart + Tokens.EdgeLight.BLOOM_STRETCH_MS
    val thinStart = smokyStart + Tokens.EdgeLight.SMOKY_DRIFT_MS
    return when {
        safeElapsed < bloomStart -> EdgeLightPhase.SPARK_CIRCLE
        safeElapsed < smokyStart -> EdgeLightPhase.BLOOM_STRETCH
        safeElapsed < thinStart -> EdgeLightPhase.SMOKY_DRIFT
        else -> EdgeLightPhase.THIN_LINE
    }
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
