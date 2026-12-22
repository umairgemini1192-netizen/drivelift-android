package com.drivelift.app.feature.editor

import java.util.Locale
import kotlin.math.roundToLong

/** Export resolution presets; 4K is offered only when the source video is 4K. */
enum class ExportResolution(
    val label: String,
    val shortSidePx: Int,
    val estimatedMbps30: Double,
) {
    P720("720p", 720, 6.0),
    P1080("1080p", 1080, 12.0),
    P4K("4K", 2160, 42.0),
}

/** User-selected export settings passed from the Export sheet to the background exporter. */
data class ExportOptions(
    val resolution: ExportResolution = ExportResolution.P1080,
    val fps: Int = 30,
)

/**
 * Pure rules for the CapCut-style Export sheet: allowed resolutions/fps based on source metadata,
 * plus estimated output size before export starts.
 */
object EditorExportSpec {
    private const val AUDIO_MBPS = 0.192
    private const val FPS_60_MULTIPLIER = 1.55
    private const val HIGH_FPS_THRESHOLD = 55f
    private const val FOUR_K_LONG_SIDE = 3840
    private const val FOUR_K_SHORT_SIDE = 2160

    fun isFourKSource(width: Int, height: Int): Boolean =
        maxOf(width, height) >= FOUR_K_LONG_SIDE || minOf(width, height) >= FOUR_K_SHORT_SIDE

    fun availableResolutions(sourceWidth: Int, sourceHeight: Int): List<ExportResolution> =
        if (isFourKSource(sourceWidth, sourceHeight)) {
            listOf(ExportResolution.P720, ExportResolution.P1080, ExportResolution.P4K)
        } else {
            listOf(ExportResolution.P720, ExportResolution.P1080)
        }

    fun availableFrameRates(sourceFps: Float): List<Int> =
        if (sourceFps.isFinite() && sourceFps >= HIGH_FPS_THRESHOLD) {
            listOf(30, 60)
        } else {
            listOf(30)
        }

    fun estimatedSizeBytes(durationUs: Long, resolution: ExportResolution, fps: Int): Long {
        if (durationUs <= 0L) return 0L
        val seconds = durationUs.toDouble() / 1_000_000.0
        val videoMbps = resolution.estimatedMbps30 * if (fps >= 60) FPS_60_MULTIPLIER else 1.0
        val totalBitsPerSec = (videoMbps + AUDIO_MBPS) * 1_000_000.0
        return ((totalBitsPerSec / 8.0) * seconds).roundToLong().coerceAtLeast(1L)
    }

    fun formatEstimatedSize(bytes: Long): String {
        if (bytes <= 0L) return "Unknown size"
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.US, "~%.1f GB est.", mb / 1024.0)
        } else if (mb >= 10.0) {
            String.format(Locale.US, "~%.0f MB est.", mb)
        } else {
            String.format(Locale.US, "~%.1f MB est.", mb)
        }
    }

    /**
     * Scales `(sourceWidth, sourceHeight)` preserving aspect ratio so the shorter side is at most
     * [targetShortSide] (never upscaling), rounded to even pixel dimensions (>= 2).
     */
    fun scaledOutputSize(sourceWidth: Int, sourceHeight: Int, targetShortSide: Int): Pair<Int, Int> {
        val srcW = sourceWidth.coerceAtLeast(2)
        val srcH = sourceHeight.coerceAtLeast(2)
        val shortSide = minOf(srcW, srcH)
        val desiredShort = minOf(shortSide, targetShortSide.coerceAtLeast(2))
        val scale = desiredShort.toDouble() / shortSide.toDouble()
        val outW = (srcW * scale).roundToLong().toInt().coerceAtLeast(2) and 1.inv()
        val outH = (srcH * scale).roundToLong().toInt().coerceAtLeast(2) and 1.inv()
        return outW.coerceAtLeast(2) to outH.coerceAtLeast(2)
    }
}
