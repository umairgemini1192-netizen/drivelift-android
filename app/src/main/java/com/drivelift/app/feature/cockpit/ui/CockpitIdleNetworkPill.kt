package com.drivelift.app.feature.cockpit.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.drivelift.app.Graph
import com.drivelift.app.R
import com.drivelift.app.feature.cockpit.hardware.CockpitNetworkFormat
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkKind
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkSnapshot
import com.drivelift.app.feature.cockpit.widget.CockpitSignalModel
import com.drivelift.app.feature.cockpit.widget.SignalQuality
import com.drivelift.app.feature.cockpit.widget.WifiSignal
import com.drivelift.app.feature.cockpit.widget.WifiSignalState
import com.drivelift.app.ui.CockpitLivePalette
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.TABULAR_DIGITS
import com.drivelift.app.ui.Tokens
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** Which speed figures the right zone of the collapsed idle pill displays. */
internal enum class IdleSpeedDisplayMode {
    NONE,
    BOTH,
    UPLOAD_ONLY,
    DOWNLOAD_ONLY,
}

/**
 * Pure zone geometry for the collapsed idle (and active) pill:
 * - [leftZoneWidthDp] holds the connection/activity icon and label (start-aligned, ellipsized).
 * - [centerGapDp] stays completely empty over the camera punch-hole cutout plus [Tokens.Small]
 *   padding on each side.
 * - [rightZoneWidthDp] holds the speed figures (stacked vertically when both upload and download
 *   are active, or a single centred figure) and never crosses into [centerGapDp].
 * - Priority when space is short: (1) speeds always visible whenever traffic >= 1K (never NONE),
 *   (2) connection icon, (3) connection text label dropped first.
 */
internal data class IdlePillZoneLayout(
    val centerGapDp: Float,
    val leftZoneWidthDp: Float,
    val rightZoneWidthDp: Float,
    val totalContentWidthDp: Float,
    val speedDisplayMode: IdleSpeedDisplayMode,
    val showConnectionIcon: Boolean = true,
    val showConnectionLabel: Boolean = true,
    val isStacked: Boolean = false,
    val useCompactSpeedStyle: Boolean = false,
    /**
     * Width in dp kept for the torch glyph while the torch is on; zero when it is off. The glyph
     * sits at the end of the right zone, or at the start of the left zone when [torchAtStart].
     */
    val torchSlotDp: Float = 0f,
    /**
     * True when the right zone has no room for the speeds and the torch together (a very wide
     * cutout calibration), so the torch moves to the outer edge of the left zone instead and the
     * connection icon or label gives way first.
     */
    val torchAtStart: Boolean = false,
) {
    /** Room in the left zone for the connection or activity, after the torch glyph if it is there. */
    val leftContentWidthDp: Float
        get() = if (torchAtStart) (leftZoneWidthDp - torchSlotDp).coerceAtLeast(0f) else leftZoneWidthDp
}

/**
 * Pure layout-math helper keeping the pill's left cluster and live network speeds clear of the
 * camera punch-hole cutout while always keeping speeds visible when traffic >= 1K.
 * Nothing here touches Android views.
 */
internal object IdlePillLayoutMath {
    /** Compact rate formatting (`0K`, `999K`, `1.4M`, `999M`) never exceeds 4 characters. */
    const val MAX_RATE_CHARS = 4

    /** The same rate with its byte unit (`999KB`, `1.4MB`) never exceeds 5 characters. */
    const val MAX_RATE_WITH_UNIT_CHARS = 5

    /**
     * True when a speed figure with its byte unit (`12KB`) fits in [roomDp]. The zone widths are
     * still planned for the 4-character figure, so the unit is shown only where the zone already
     * has the extra character's room and never pushes the label or the cutout gap.
     */
    fun rateUnitFits(roomDp: Float, fontScale: Float = 1f, compact: Boolean = true): Boolean {
        val safeScale = fontScale.coerceAtLeast(0.5f)
        val charWidth = if (compact) Tokens.Cockpit.IdleStackedRateCharWidth.value else Tokens.Cockpit.IdleRateCharWidth.value
        val arrow = if (compact) Tokens.Cockpit.IdleStackedSpeedArrow.value else Tokens.Cockpit.IdleSpeedArrow.value
        return roomDp + 0.01f >= (MAX_RATE_WITH_UNIT_CHARS * charWidth * safeScale) + Tokens.GridGap.value + arrow
    }

    /** Computes the centre cutout gap: `max(0, measuredCutoutWidthDp + cutoutWidthDeltaDp) + 2 * sidePaddingDp`. */
    fun computeCenterGapDp(
        measuredCutoutWidthDp: Float,
        cutoutWidthDeltaDp: Float = 0f,
        sidePaddingDp: Float = Tokens.Small.value,
    ): Float {
        val effectiveCutout = (measuredCutoutWidthDp + cutoutWidthDeltaDp).coerceAtLeast(0f)
        val safePadding = sidePaddingDp.coerceAtLeast(0f)
        return effectiveCutout + (safePadding * 2f)
    }

    /** Estimated width in dp of one 4-char standard single-line speed figure (`999K` + gap + triangle). */
    fun singleSpeedFigureWidthDp(
        fontScale: Float = 1f,
        rateChars: Int = MAX_RATE_CHARS,
    ): Float {
        val safeScale = fontScale.coerceAtLeast(0.5f)
        val chars = rateChars.coerceIn(1, MAX_RATE_CHARS)
        val textWidth = chars * Tokens.Cockpit.IdleRateCharWidth.value * safeScale
        return textWidth + Tokens.GridGap.value + Tokens.Cockpit.IdleSpeedArrow.value
    }

    /**
     * Estimated width in dp of one compact stacked-line speed figure (`999K` + gap + small triangle).
     * Because upload and download stack vertically, two speeds require only a single figure's width.
     */
    fun stackedSpeedFigureWidthDp(
        fontScale: Float = 1f,
        rateChars: Int = MAX_RATE_CHARS,
    ): Float {
        val safeScale = fontScale.coerceAtLeast(0.5f)
        val chars = rateChars.coerceIn(1, MAX_RATE_CHARS)
        val textWidth = chars * Tokens.Cockpit.IdleStackedRateCharWidth.value * safeScale
        return textWidth + Tokens.GridGap.value + Tokens.Cockpit.IdleStackedSpeedArrow.value
    }

    /** True when two stacked speed lines fit vertically inside [Tokens.Cockpit.PillHeight]. */
    fun stackedFitsVertically(
        fontScale: Float = 1f,
        pillHeightDp: Float = Tokens.Cockpit.PillHeight.value,
    ): Boolean {
        val safeScale = fontScale.coerceAtLeast(0.5f)
        val twoLineHeight = (Tokens.Cockpit.IdleStackedRateLineHeight.value * safeScale * 2f) +
            Tokens.GridGap.value
        return twoLineHeight <= pillHeightDp
    }

    /**
     * Width in dp at font scale 1.0 of the Wi-Fi signal figure beside the arcs, for example `-65`.
     * It uses the compact speed-figure text style, so it is measured with the same per-character
     * width as the stacked speeds.
     */
    fun signalFigureWidthDp(text: String): Float =
        text.length * Tokens.Cockpit.IdleStackedRateCharWidth.value

    /**
     * Width in dp kept for the torch glyph at the end of the right zone: the glyph itself plus the
     * small gap before it. It does not grow with font scale, because the glyph does not.
     */
    val torchControlWidthDp: Float get() = Tokens.IconSmall.value + Tokens.Tiny.value

    /**
     * True when the Wi-Fi signal figure alone, for example `-65`, fits in a zone of [zoneWidthDp]
     * at [fontScale]. When a zone is too narrow for the arcs and the figure together, the island
     * keeps the figure (coloured like the arcs) and drops the arcs, so the number stays readable.
     */
    fun signalFigureAloneFits(zoneWidthDp: Float, figureText: String, fontScale: Float = 1f): Boolean =
        zoneWidthDp >= signalFigureWidthDp(figureText) * fontScale.coerceAtLeast(0.5f)

    /**
     * True when the Wi-Fi arcs and the signal figure fit together in a zone of [zoneWidthDp] with
     * only [Tokens.GridGap] between them, the tight spacing the island uses when the zone is too
     * narrow for the usual [Tokens.Snug] gap. The arcs give way only when even this does not fit.
     */
    fun arcsBesideFigureFits(zoneWidthDp: Float, figureText: String, fontScale: Float = 1f): Boolean =
        zoneWidthDp + 0.01f >= Tokens.IconSmall.value + Tokens.GridGap.value +
            (signalFigureWidthDp(figureText) * fontScale.coerceAtLeast(0.5f))

    /** Estimated width in dp of two 4-char max speed figures side by side (retained for reference). */
    /**
     * Width in dp of the Wi-Fi arcs, the usual gap and the signal figure, for example `-65`: the
     * room the left zone needs to show the connection with its strength.
     */
    fun wifiClusterWidthDp(figureText: String, fontScale: Float = 1f): Float =
        Tokens.IconSmall.value + Tokens.Snug.value +
            (signalFigureWidthDp(figureText) * fontScale.coerceAtLeast(0.5f))

    /**
     * Grows the left zone of [layout] until its content has [needDp], so the Wi-Fi arcs and figure
     * stay beside the live speeds (owner request, 12 December 2026). The pill takes the room it
     * needs up to [maxContentWidthDp]; on a cutout ([symmetric]) both zones grow so the gap stays
     * over the camera, and the gap then gives back its side padding down to [minCenterGapDp]. The
     * speeds keep at least their own zone. Returns [layout] unchanged when it already fits.
     */
    fun ensureLeftRoom(
        layout: IdlePillZoneLayout,
        needDp: Float,
        maxContentWidthDp: Float,
        symmetric: Boolean,
        minCenterGapDp: Float = layout.centerGapDp,
    ): IdlePillZoneLayout {
        var short = needDp - layout.leftContentWidthDp
        if (short <= 0.01f) return layout
        var gap = layout.centerGapDp
        var left = layout.leftZoneWidthDp
        var right = layout.rightZoneWidthDp
        val spare = (maxContentWidthDp - (left + gap + right)).coerceAtLeast(0f)
        val grow = if (symmetric) minOf(short, spare / 2f) else minOf(short, spare)
        left += grow
        if (symmetric) right += grow
        short -= grow
        val floorGap = minCenterGapDp.coerceIn(0f, gap)
        if (short > 0.01f && gap > floorGap) {
            val give = minOf(if (symmetric) short * 2f else short, gap - floorGap)
            gap -= give
            if (symmetric) {
                left += give / 2f
                right += give / 2f
            } else {
                left += give
            }
        }
        val leftContent = if (layout.torchAtStart) (left - layout.torchSlotDp).coerceAtLeast(0f) else left
        return layout.copy(
            centerGapDp = gap,
            leftZoneWidthDp = left,
            rightZoneWidthDp = right,
            totalContentWidthDp = left + gap + right,
            showConnectionIcon = leftContent >= Tokens.IconSmall.value,
            showConnectionLabel = leftContent + 0.01f >= needDp,
        )
    }

    /**
     * The right-zone twin of [ensureLeftRoom]: grows the right zone until it has [needDp] (the live
     * speeds and the battery at the end of the balanced idle pill). On a cutout ([symmetric]) both
     * zones grow so the gap stays over the camera.
     */
    fun ensureRightRoom(
        layout: IdlePillZoneLayout,
        needDp: Float,
        maxContentWidthDp: Float,
        symmetric: Boolean,
    ): IdlePillZoneLayout {
        val room = if (layout.torchSlotDp > 0f && !layout.torchAtStart) {
            layout.rightZoneWidthDp - layout.torchSlotDp
        } else {
            layout.rightZoneWidthDp
        }
        val short = needDp - room
        if (short <= 0.01f) return layout
        val spare = (maxContentWidthDp - layout.totalContentWidthDp).coerceAtLeast(0f)
        val grow = if (symmetric) minOf(short, spare / 2f) else minOf(short, spare)
        if (grow <= 0f) return layout
        val left = layout.leftZoneWidthDp + if (symmetric) grow else 0f
        val right = layout.rightZoneWidthDp + grow
        return layout.copy(
            leftZoneWidthDp = left,
            rightZoneWidthDp = right,
            totalContentWidthDp = left + layout.centerGapDp + right,
        )
    }

    fun twoSpeedFiguresWidthDp(
        fontScale: Float = 1f,
        figureGapDp: Float = Tokens.Tiny.value,
    ): Float = (singleSpeedFigureWidthDp(fontScale) * 2f) + figureGapDp.coerceAtLeast(0f)

    /**
     * Splits [maxContentWidthDp] into a left zone, a fixed centre cutout gap, and a right zone.
     *
     * Rules:
     * 1. When both upload and download have traffic (`>= 1K`), stack them vertically (upload top,
     *    download bottom) inside [Tokens.Cockpit.PillHeight]. Stacked width equals one compact
     *    figure, so both directions fit beside the Pixel 8 Pro cutout at font scales 1.0 and 1.3
     *    (and 1.5). At extreme font scales where two lines would clip vertically or horizontally,
     *    degrade cleanly to the larger single direction rather than overlapping.
     * 2. Priority when space is short: (1) speeds ALWAYS visible while traffic exists (never
     *    returns [IdleSpeedDisplayMode.NONE] while traffic >= 1K), (2) connection icon, (3) text
     *    label dropped first.
     * 3. Symmetric widening: both zones grow equally up to [maxContentWidthDp] (the status-bar
     *    safe cap) before dropping the text label, keeping [centerGapDp] centred over the cutout.
     *
     * [minLabelWidthDp] is the narrowest the text beside the icon may be drawn at font scale 1.0.
     * It defaults to the shortened connection name; the Wi-Fi signal figure (for example `-65`)
     * passes its own, narrower width from [signalFigureWidthDp], so it stays visible in zones
     * where the word "Wi-Fi" would be dropped. The preferred zone width does not change, so the
     * pill keeps the same size.
     *
     * [torchSlotDp] keeps room for the torch glyph while the torch is on. Both zones grow by that
     * width, so the centre gap stays over the camera, and the glyph ends the right zone with the
     * speeds laid out in what is left (degrading from stacked to single to compact as usual). The
     * left zone's extra room can keep the connection label or signal figure visible. When even a
     * compact speed figure would no longer fit beside the glyph, the speeds keep the whole right
     * zone and the glyph opens the left zone instead ([IdlePillZoneLayout.torchAtStart]), ahead of
     * the connection icon and label, which give way first.
     */
    fun compute(
        maxContentWidthDp: Float,
        minContentWidthDp: Float = 0f,
        measuredCutoutWidthDp: Float = 0f,
        cutoutWidthDeltaDp: Float = 0f,
        hasUploadTraffic: Boolean = false,
        hasDownloadTraffic: Boolean = false,
        uploadBytesPerSec: Long = 0L,
        downloadBytesPerSec: Long = 0L,
        fontScale: Float = 1f,
        sidePaddingDp: Float = Tokens.Small.value,
        minLabelWidthDp: Float = Tokens.Cockpit.IdleCompactLabelWidth.value,
        torchSlotDp: Float = 0f,
    ): IdlePillZoneLayout {
        val reserve = torchSlotDp.coerceAtLeast(0f)
        if (reserve <= 0f) {
            return computeZones(
                maxContentWidthDp, minContentWidthDp, measuredCutoutWidthDp, cutoutWidthDeltaDp,
                hasUploadTraffic, hasDownloadTraffic, uploadBytesPerSec, downloadBytesPerSec,
                fontScale, sidePaddingDp, minLabelWidthDp,
            )
        }
        val inner = computeZones(
            maxContentWidthDp = (maxContentWidthDp - (reserve * 2f)).coerceAtLeast(0f),
            minContentWidthDp = (minContentWidthDp - (reserve * 2f)).coerceAtLeast(0f),
            measuredCutoutWidthDp = measuredCutoutWidthDp,
            cutoutWidthDeltaDp = cutoutWidthDeltaDp,
            hasUploadTraffic = hasUploadTraffic,
            hasDownloadTraffic = hasDownloadTraffic,
            uploadBytesPerSec = uploadBytesPerSec,
            downloadBytesPerSec = downloadBytesPerSec,
            fontScale = fontScale,
            sidePaddingDp = sidePaddingDp,
            minLabelWidthDp = minLabelWidthDp,
        )
        val safeScale = fontScale.coerceAtLeast(0.5f)
        val minLabelZone = Tokens.IconSmall.value + Tokens.Snug.value +
            (minLabelWidthDp.coerceAtLeast(0f) * safeScale)
        val speedsNeed = when {
            inner.speedDisplayMode == IdleSpeedDisplayMode.NONE -> 0f
            inner.isStacked || inner.useCompactSpeedStyle -> stackedSpeedFigureWidthDp(safeScale)
            else -> singleSpeedFigureWidthDp(safeScale)
        }
        if (inner.rightZoneWidthDp + 0.01f >= speedsNeed) {
            val left = inner.leftZoneWidthDp + reserve
            return inner.copy(
                leftZoneWidthDp = left,
                rightZoneWidthDp = inner.rightZoneWidthDp + reserve,
                totalContentWidthDp = inner.totalContentWidthDp + (reserve * 2f),
                showConnectionIcon = left >= Tokens.IconSmall.value,
                showConnectionLabel = left >= minLabelZone,
                torchSlotDp = reserve,
                torchAtStart = false,
            )
        }
        // Speeds come first: give them the whole right zone and open the left zone with the torch.
        val full = computeZones(
            maxContentWidthDp, minContentWidthDp, measuredCutoutWidthDp, cutoutWidthDeltaDp,
            hasUploadTraffic, hasDownloadTraffic, uploadBytesPerSec, downloadBytesPerSec,
            fontScale, sidePaddingDp, minLabelWidthDp,
        )
        val leftAfterTorch = (full.leftZoneWidthDp - reserve).coerceAtLeast(0f)
        return full.copy(
            showConnectionIcon = leftAfterTorch >= Tokens.IconSmall.value,
            showConnectionLabel = leftAfterTorch >= minLabelZone,
            torchSlotDp = reserve,
            torchAtStart = true,
        )
    }

    private fun computeZones(
        maxContentWidthDp: Float,
        minContentWidthDp: Float,
        measuredCutoutWidthDp: Float,
        cutoutWidthDeltaDp: Float,
        hasUploadTraffic: Boolean,
        hasDownloadTraffic: Boolean,
        uploadBytesPerSec: Long,
        downloadBytesPerSec: Long,
        fontScale: Float,
        sidePaddingDp: Float,
        minLabelWidthDp: Float,
    ): IdlePillZoneLayout {
        val safeMax = maxContentWidthDp.coerceAtLeast(0f)
        val safeMin = minContentWidthDp.coerceIn(0f, safeMax)
        val safeScale = fontScale.coerceAtLeast(0.5f)
        val effectiveCutout = (measuredCutoutWidthDp + cutoutWidthDeltaDp).coerceAtLeast(0f)
        val centerGap = computeCenterGapDp(
            measuredCutoutWidthDp = measuredCutoutWidthDp,
            cutoutWidthDeltaDp = cutoutWidthDeltaDp,
            sidePaddingDp = sidePaddingDp,
        ).coerceAtMost(safeMax)

        val remaining = (safeMax - centerGap).coerceAtLeast(0f)
        val maxSymmetricZone = remaining / 2f
        val minSymmetricZone = ((safeMin - centerGap) / 2f).coerceAtLeast(0f)

        val iconOnlyWidth = Tokens.IconSmall.value
        val minLabelZone = iconOnlyWidth + Tokens.Snug.value + (minLabelWidthDp.coerceAtLeast(0f) * safeScale)
        val idleLabelZone = iconOnlyWidth + Tokens.Snug.value + (Tokens.Cockpit.IdleLabelWidth.value * safeScale)
        val stackedFigureWidth = stackedSpeedFigureWidthDp(safeScale)
        val singleFigureWidth = singleSpeedFigureWidthDp(safeScale)
        val canStackVertically = stackedFitsVertically(safeScale)

        val activeCount = (if (hasUploadTraffic) 1 else 0) + (if (hasDownloadTraffic) 1 else 0)
        val largerSingleMode = when {
            hasUploadTraffic && !hasDownloadTraffic -> IdleSpeedDisplayMode.UPLOAD_ONLY
            !hasUploadTraffic && hasDownloadTraffic -> IdleSpeedDisplayMode.DOWNLOAD_ONLY
            hasUploadTraffic && hasDownloadTraffic ->
                if (uploadBytesPerSec > downloadBytesPerSec) {
                    IdleSpeedDisplayMode.UPLOAD_ONLY
                } else {
                    IdleSpeedDisplayMode.DOWNLOAD_ONLY
                }
            else -> IdleSpeedDisplayMode.NONE
        }

        if (activeCount == 0) {
            // The pill cannot grow past its status-bar cap, so a wide cutout (or a positive width
            // calibration) narrows both zones. When that would drop the connection label (on Wi-Fi,
            // the arcs beside the dBm figure), reclaim the side padding of the centre gap down to
            // Tokens.Tiny per side first, never entering the cutout itself.
            var idleGap = centerGap
            var idleMaxZone = maxSymmetricZone
            var idleMinZone = minSymmetricZone
            if (effectiveCutout > 0f && minOf(idleLabelZone, maxSymmetricZone) < minLabelZone) {
                val minSafeGap = (effectiveCutout + (Tokens.Tiny.value * 2f)).coerceAtMost(safeMax)
                val deficitPerZone = minLabelZone - maxSymmetricZone + 0.01f
                idleGap = (centerGap - (deficitPerZone * 2f)).coerceAtLeast(minSafeGap).coerceAtMost(centerGap)
                idleMaxZone = ((safeMax - idleGap).coerceAtLeast(0f)) / 2f
                idleMinZone = ((safeMin - idleGap) / 2f).coerceAtLeast(0f)
            }
            val zone = maxOf(idleMinZone, idleLabelZone).coerceAtMost(idleMaxZone)
            return IdlePillZoneLayout(
                centerGapDp = idleGap,
                leftZoneWidthDp = zone,
                rightZoneWidthDp = zone,
                totalContentWidthDp = zone + idleGap + zone,
                speedDisplayMode = IdleSpeedDisplayMode.NONE,
                showConnectionIcon = zone >= iconOnlyWidth,
                showConnectionLabel = zone >= minLabelZone,
                isStacked = false,
                useCompactSpeedStyle = false,
            )
        }

        // Traffic exists: speeds are Priority 1 and must NEVER return NONE.
        val bothFitSymmetric = activeCount == 2 && canStackVertically && stackedFigureWidth <= maxSymmetricZone
        val bothFitAsymmetric = effectiveCutout <= 0f &&
            activeCount == 2 &&
            canStackVertically &&
            stackedFigureWidth <= (remaining - iconOnlyWidth).coerceAtLeast(0f)

        if (effectiveCutout > 0f) {
            // Physical punch-hole present: keep left & right zones strictly symmetric so the
            // centre cutout gap stays dead-centre over the camera. Widen symmetrically up to
            // maxSymmetricZone (status-bar safe cap) so full labels like "Wi-Fi" fit before
            // truncating or dropping the text label.
            // If a tight width budget beside the cutout would starve a compact speed figure,
            // symmetrically reclaim excess side safety padding down to Tokens.Tiny (4dp per side)
            // while never entering the physical cutout itself.
            val minSafeGap = (effectiveCutout + (Tokens.Tiny.value * 2f)).coerceAtMost(safeMax)
            val effectiveGap = if (stackedFigureWidth > maxSymmetricZone && centerGap > minSafeGap) {
                val deficitPerZone = stackedFigureWidth - maxSymmetricZone
                (centerGap - (deficitPerZone * 2f)).coerceAtLeast(minSafeGap)
            } else {
                centerGap
            }
            val effectiveMaxZone = ((safeMax - effectiveGap).coerceAtLeast(0f)) / 2f
            val effectiveMinZone = ((safeMin - effectiveGap) / 2f).coerceAtLeast(0f)
            val bothFitEffective = activeCount == 2 && canStackVertically && stackedFigureWidth <= effectiveMaxZone

            val (mode, stacked, compact, neededRight) = when {
                bothFitEffective -> Quad(IdleSpeedDisplayMode.BOTH, true, true, stackedFigureWidth)
                singleFigureWidth <= effectiveMaxZone -> Quad(largerSingleMode, false, false, singleFigureWidth)
                else -> Quad(largerSingleMode, false, true, minOf(stackedFigureWidth, effectiveMaxZone))
            }
            val desiredLeft = when {
                idleLabelZone <= effectiveMaxZone -> idleLabelZone
                minLabelZone <= effectiveMaxZone -> minLabelZone
                else -> iconOnlyWidth
            }
            val zone = maxOf(effectiveMinZone, desiredLeft, neededRight).coerceAtMost(effectiveMaxZone)
            return IdlePillZoneLayout(
                centerGapDp = effectiveGap,
                leftZoneWidthDp = zone,
                rightZoneWidthDp = zone,
                totalContentWidthDp = zone + effectiveGap + zone,
                speedDisplayMode = mode,
                showConnectionIcon = zone >= iconOnlyWidth,
                showConnectionLabel = zone >= minLabelZone,
                isStacked = stacked,
                useCompactSpeedStyle = compact,
            )
        }

        // No physical cutout: prefer symmetric zones, widening up to maxSymmetricZone first,
        // and only borrowing from the left zone if extreme font/compact width requires it
        // (dropping the connection text label before the icon, and never dropping speeds).
        if (bothFitSymmetric) {
            val desiredLeft = when {
                idleLabelZone <= maxSymmetricZone -> idleLabelZone
                minLabelZone <= maxSymmetricZone -> minLabelZone
                else -> iconOnlyWidth
            }
            val zone = maxOf(minSymmetricZone, desiredLeft, stackedFigureWidth).coerceAtMost(maxSymmetricZone)
            return IdlePillZoneLayout(
                centerGapDp = centerGap,
                leftZoneWidthDp = zone,
                rightZoneWidthDp = zone,
                totalContentWidthDp = zone + centerGap + zone,
                speedDisplayMode = IdleSpeedDisplayMode.BOTH,
                showConnectionIcon = zone >= iconOnlyWidth,
                showConnectionLabel = zone >= minLabelZone,
                isStacked = true,
                useCompactSpeedStyle = true,
            )
        }

        if (bothFitAsymmetric) {
            val rightZone = stackedFigureWidth.coerceAtMost(remaining)
            val leftZone = (remaining - rightZone).coerceAtLeast(0f)
            return IdlePillZoneLayout(
                centerGapDp = centerGap,
                leftZoneWidthDp = leftZone,
                rightZoneWidthDp = rightZone,
                totalContentWidthDp = leftZone + centerGap + rightZone,
                speedDisplayMode = IdleSpeedDisplayMode.BOTH,
                showConnectionIcon = leftZone >= iconOnlyWidth,
                showConnectionLabel = leftZone >= minLabelZone,
                isStacked = true,
                useCompactSpeedStyle = true,
            )
        }

        // Single direction (either only 1 active direction, or degraded from BOTH at extreme scale).
        if (singleFigureWidth <= maxSymmetricZone) {
            val desiredLeft = if (minLabelZone <= maxSymmetricZone) minLabelZone else iconOnlyWidth
            val zone = maxOf(minSymmetricZone, desiredLeft, singleFigureWidth).coerceAtMost(maxSymmetricZone)
            return IdlePillZoneLayout(
                centerGapDp = centerGap,
                leftZoneWidthDp = zone,
                rightZoneWidthDp = zone,
                totalContentWidthDp = zone + centerGap + zone,
                speedDisplayMode = largerSingleMode,
                showConnectionIcon = zone >= iconOnlyWidth,
                showConnectionLabel = zone >= minLabelZone,
                isStacked = false,
                useCompactSpeedStyle = false,
            )
        }

        val compactNeeded = stackedFigureWidth.coerceAtMost(remaining)
        val rightZone = if (singleFigureWidth <= (remaining - iconOnlyWidth).coerceAtLeast(0f)) {
            singleFigureWidth
        } else {
            compactNeeded
        }
        val compact = rightZone < singleFigureWidth
        val leftZone = (remaining - rightZone).coerceAtLeast(0f)
        return IdlePillZoneLayout(
            centerGapDp = centerGap,
            leftZoneWidthDp = leftZone,
            rightZoneWidthDp = rightZone,
            totalContentWidthDp = leftZone + centerGap + rightZone,
            speedDisplayMode = largerSingleMode,
            showConnectionIcon = leftZone >= iconOnlyWidth,
            showConnectionLabel = leftZone >= minLabelZone,
            isStacked = false,
            useCompactSpeedStyle = compact,
        )
    }

    private data class Quad(
        val mode: IdleSpeedDisplayMode,
        val stacked: Boolean,
        val compact: Boolean,
        val neededRight: Float,
    )
}

/**
 * Previews and tests provide a fixed [IdleNetworkSnapshot] here, so the idle pill needs neither the
 * monitor nor a real connection. In the app this stays null and the pill reads the live monitor.
 */
val LocalIdleNetworkOverride = compositionLocalOf<IdleNetworkSnapshot?> { null }

/**
 * The live snapshot for the collapsed pill and expanded info strip. While this is composed the
 * monitor samples throughput once a second and only with the screen on; when it leaves the screen
 * the sampling stops.
 */
@Composable
internal fun rememberIdleNetworkSnapshot(): IdleNetworkSnapshot {
    val override = LocalIdleNetworkOverride.current
    val context = LocalContext.current
    val monitor = remember(context) { runCatching { Graph.get(context).cockpit.telemetryMonitor }.getOrNull() }
    DisposableEffect(monitor, override) {
        val live = override == null && monitor != null
        if (live) monitor?.acquireIdleNetwork()
        onDispose { if (live) monitor?.releaseIdleNetwork() }
    }
    val fallback = remember { MutableStateFlow(IdleNetworkSnapshot()) }
    val flow: StateFlow<IdleNetworkSnapshot> = monitor?.network ?: fallback
    val live by flow.collectAsState()
    return override ?: live
}

/**
 * What the island draws for a Wi-Fi connection with a signal reading: how many of the three arcs
 * are lit, the quality bucket that colours them, and the received strength in dBm. It uses the
 * home-screen widget signal chip's own thresholds ([CockpitSignalModel]), so the island and the
 * widget always agree.
 */
internal data class IdleWifiIndicator(
    val arcs: Int,
    val quality: SignalQuality,
    val rssiDbm: Int,
) {
    /** Figure beside the arcs in the collapsed pill, for example `-65` (no unit, to save room). */
    val figureText: String get() = rssiDbm.toString()

    /** Figure in the expanded info strip, for example `-65 dBm`. */
    val dbmText: String get() = "$rssiDbm dBm"

    /** Spoken form, for example `Wi-Fi signal fair, -65 dBm`, using the same quality as the arcs. */
    val contentDescription: String
        get() = "Wi-Fi signal ${quality.name.lowercase()}, $rssiDbm dBm"
}

/** Pure mapping from the island's connection and the latest Wi-Fi reading to [IdleWifiIndicator]. */
internal object IdleWifiIndicatorModel {
    /**
     * The indicator while the island shows Wi-Fi and a valid signal reading exists, otherwise null.
     * With null the island draws the plain Wi-Fi glyph and the word "Wi-Fi" as before, for
     * example in the few seconds after joining a network and before the next reading.
     */
    fun from(kind: IdleNetworkKind, signal: WifiSignal?): IdleWifiIndicator? {
        if (kind != IdleNetworkKind.WIFI || signal == null) return null
        if (signal.state != WifiSignalState.CONNECTED) return null
        val rssi = signal.rssi?.let { CockpitSignalModel.validWifiRssi(it) } ?: return null
        // Keep Android's level from the reading so the island's arcs match the widget and status bar.
        val reading = signal.copy(rssi = rssi)
        return IdleWifiIndicator(
            arcs = CockpitSignalModel.wifiArcs(reading),
            quality = CockpitSignalModel.wifiQuality(reading),
            rssiDbm = rssi,
        )
    }

    /** Expanded info strip label: `Wi-Fi \u00B7 -65 dBm`, or the connection name alone. */
    fun expandedLabel(label: String, indicator: IdleWifiIndicator?): String =
        if (indicator == null) label else "$label \u00B7 ${indicator.dbmText}"

    /** The widget's Wi-Fi arcs drawable with [arcs] of three lit; unlit arcs stay dim in the drawable. */
    @DrawableRes
    fun arcsDrawable(arcs: Int): Int = when (arcs.coerceIn(0, CockpitSignalModel.MAX_WIFI_ARCS)) {
        0 -> R.drawable.ic_cockpit_wifi_arcs_0
        1 -> R.drawable.ic_cockpit_wifi_arcs_1
        2 -> R.drawable.ic_cockpit_wifi_arcs_2
        else -> R.drawable.ic_cockpit_wifi_arcs_3
    }

    /** Same colours as the widget signal chip: good, fair and weak; [fallback] when there is no reading. */
    fun arcsColor(quality: SignalQuality, fallback: Color): Color = when (quality) {
        SignalQuality.GOOD -> GlassPalette.HudEmerald
        SignalQuality.FAIR -> GlassPalette.HudAmber
        SignalQuality.WEAK -> GlassPalette.HudSignalWeak
        SignalQuality.NONE -> fallback
    }
}

/**
 * Previews and tests provide a fixed Wi-Fi reading here. While [LocalIdleNetworkOverride] is set,
 * only this override is used (null means no reading), so a fixed preview never mixes with the
 * live phone signal.
 */
val LocalIslandWifiSignalOverride = compositionLocalOf<WifiSignal?> { null }

/**
 * The latest Wi-Fi reading for the island. It adds no sampling of its own: the telemetry monitor
 * already reads the Wi-Fi signal on its screen-on tick (every few seconds while the island service
 * holds it, and never with the screen off) for the home-screen widget, and the island draws that
 * same reading. Only a change of the Wi-Fi reading recomposes the caller.
 */
@Composable
internal fun rememberIslandWifiSignal(): WifiSignal? {
    val networkOverride = LocalIdleNetworkOverride.current
    val signalOverride = LocalIslandWifiSignalOverride.current
    val context = LocalContext.current
    val monitor = remember(context) { runCatching { Graph.get(context).cockpit.telemetryMonitor }.getOrNull() }
    val flow = remember(monitor) {
        monitor?.snapshot?.map { it.signal?.wifi }?.distinctUntilChanged() ?: flowOf<WifiSignal?>(null)
    }
    val live by flow.collectAsState(initial = monitor?.snapshot?.value?.signal?.wifi)
    return if (networkOverride != null || signalOverride != null) signalOverride else live
}

/**
 * The connection icon shared by the collapsed pill and the expanded info strip. On Wi-Fi with a
 * reading it is the widget's arcs icon, lit and coloured by signal strength; otherwise the plain
 * Wi-Fi, mobile or offline glyph as before.
 */
@Composable
internal fun IdleConnectionIcon(
    kind: IdleNetworkKind,
    wifi: IdleWifiIndicator?,
    modifier: Modifier = Modifier,
) {
    if (wifi != null) {
        Icon(
            painter = painterResource(IdleWifiIndicatorModel.arcsDrawable(wifi.arcs)),
            contentDescription = null,
            tint = IdleWifiIndicatorModel.arcsColor(wifi.quality, MaterialTheme.colorScheme.primary),
            modifier = modifier
                .size(Tokens.IconSmall)
                .testTag("cockpit-idle-wifi-arcs-${wifi.arcs}"),
        )
        return
    }
    val icon = when (kind) {
        IdleNetworkKind.WIFI -> Icons.Outlined.Wifi
        IdleNetworkKind.CELLULAR -> Icons.Outlined.SignalCellularAlt
        IdleNetworkKind.OFFLINE -> Icons.Outlined.WifiOff
    }
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = if (kind == IdleNetworkKind.OFFLINE) {
            MaterialTheme.colorScheme.onSurfaceVariant
        } else {
            MaterialTheme.colorScheme.primary
        },
        modifier = modifier.size(Tokens.IconSmall),
    )
}

/**
 * The collapsed pill when no live activity is on screen. Splits the pill into a left zone
 * (connection icon and optional label, start-aligned with end ellipsis), a fixed empty centre gap
 * sized to the measured camera cutout + calibration delta + [Tokens.Small] padding on each side,
 * and a right zone (stacked up+down tabular speeds when both directions have traffic, or a single
 * centred-vertical figure when only one direction is active or at extreme font scales).
 */
@Composable
internal fun RowScope.CollapsedIdleNetworkContent(
    cutoutWidthDp: Int = 0,
    widthDeltaDp: Int = 0,
    minContentWidth: Dp = Tokens.Cockpit.PillMinWidth - (Tokens.Medium * 2),
    maxContentWidth: Dp = Tokens.Cockpit.PillMaxWidth - (Tokens.Medium * 2),
    stretchMaxContentWidth: Dp = maxContentWidth,
    networkSnapshot: IdleNetworkSnapshot? = null,
    torchOn: Boolean = false,
    onTorchSideChanged: (atStart: Boolean) -> Unit = {},
    batteryChip: IslandBatteryChipState? = null,
    onBatteryChipTap: () -> Unit = {},
    power: IslandPowerDisplay? = null,
) {
    val net = networkSnapshot ?: rememberIdleNetworkSnapshot()
    val wifiSignal = rememberIslandWifiSignal()
    val wifi = remember(net.kind, wifiSignal) { IdleWifiIndicatorModel.from(net.kind, wifiSignal) }
    val fontScale = LocalDensity.current.fontScale
    if (power != null) {
        BalancedIdleContent(
            net = net,
            wifi = wifi,
            power = power,
            cutoutWidthDp = cutoutWidthDp,
            widthDeltaDp = widthDeltaDp,
            minContentWidth = minContentWidth,
            maxContentWidth = maxContentWidth,
            stretchMaxContentWidth = stretchMaxContentWidth,
            torchOn = torchOn,
            onTorchSideChanged = onTorchSideChanged,
            onBatteryTap = onBatteryChipTap,
        )
        return
    }
    val layout = remember(
        cutoutWidthDp,
        widthDeltaDp,
        minContentWidth,
        maxContentWidth,
        net.hasUploadTraffic,
        net.hasDownloadTraffic,
        net.uploadBytesPerSec,
        net.downloadBytesPerSec,
        fontScale,
        wifi?.figureText,
        torchOn,
        stretchMaxContentWidth,
        batteryChip != null,
    ) {
        val base = IdlePillLayoutMath.compute(
            maxContentWidthDp = maxContentWidth.value,
            minContentWidthDp = minContentWidth.value,
            measuredCutoutWidthDp = cutoutWidthDp.toFloat(),
            cutoutWidthDeltaDp = widthDeltaDp.toFloat(),
            hasUploadTraffic = net.hasUploadTraffic,
            hasDownloadTraffic = net.hasDownloadTraffic,
            uploadBytesPerSec = net.uploadBytesPerSec,
            downloadBytesPerSec = net.downloadBytesPerSec,
            fontScale = fontScale,
            minLabelWidthDp = wifi?.let { IdlePillLayoutMath.signalFigureWidthDp(it.figureText) }
                ?: Tokens.Cockpit.IdleCompactLabelWidth.value,
            torchSlotDp = if (torchOn) IdlePillLayoutMath.torchControlWidthDp else 0f,
        )
        if (wifi == null && batteryChip == null) {
            base
        } else {
            // Arcs and signal stay on show beside the speeds: the pill grows to fit them.
            val effectiveCutout = (cutoutWidthDp + widthDeltaDp).coerceAtLeast(0).toFloat()
            IdlePillLayoutMath.ensureLeftRoom(
                layout = base,
                needDp = if (batteryChip == null && wifi != null) {
                    IdlePillLayoutMath.wifiClusterWidthDp(wifi.figureText, fontScale)
                } else {
                    IslandLeftClusterMath.fullWidthDp(false, wifi?.figureText, batteryChip != null, fontScale)
                },
                maxContentWidthDp = maxOf(stretchMaxContentWidth.value, maxContentWidth.value),
                symmetric = effectiveCutout > 0f,
                minCenterGapDp = if (effectiveCutout > 0f) {
                    effectiveCutout + (Tokens.Tiny.value * 2f)
                } else {
                    base.centerGapDp
                },
            )
        }
    }
    SideEffect { onTorchSideChanged(layout.torchAtStart) }
    // When the zone is too narrow for the arcs and the figure together, keep the figure: its
    // colour already tells the signal band, and the number is what the pill is for.
    val showWifiFigure = wifi != null && (
        layout.showConnectionLabel ||
            IdlePillLayoutMath.signalFigureAloneFits(layout.leftContentWidthDp, wifi.figureText, fontScale)
        )
    // The arcs stay beside the figure whenever both fit with the tight gap, so a narrow zone (a
    // wide cutout or width calibration) no longer leaves the dBm number on its own.
    val arcsBesideFigure = wifi != null && !layout.showConnectionLabel &&
        IdlePillLayoutMath.arcsBesideFigureFits(layout.leftContentWidthDp, wifi.figureText, fontScale)
    val showIcon = layout.showConnectionIcon &&
        (wifi == null || layout.showConnectionLabel || arcsBesideFigure || !showWifiFigure)

    if (batteryChip != null) {
        CollapsedLeftZone(layout = layout) {
            IslandLeftCluster(
                roomDp = layout.leftContentWidthDp,
                net = net,
                wifi = wifi,
                chip = batteryChip,
                onChipTap = onBatteryChipTap,
            )
        }
    } else CollapsedLeftZone(layout = layout) {
        Row(
            modifier = Modifier
                .testTag("cockpit-idle-network")
                .semantics(mergeDescendants = true) {
                    contentDescription = wifi?.contentDescription ?: net.label
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (arcsBesideFigure) Tokens.GridGap else Tokens.Snug),
        ) {
            if (showIcon) {
                IdleConnectionIcon(kind = net.kind, wifi = wifi)
            }
            if (showWifiFigure && wifi != null) {
                // Same compact tabular style as the stacked speed figures, so the digits do not
                // shift as the reading changes. Clipped rather than ellipsized: the layout drops
                // the figure whole when it does not fit, and a cut-off number would mislead.
                Text(
                    text = wifi.figureText,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = Tokens.Cockpit.IdleStackedRateTextSize,
                        lineHeight = Tokens.Cockpit.IdleStackedRateLineHeight,
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = TABULAR_DIGITS,
                    ),
                    // Same colour band as the arcs: green good, amber fair, orange weak.
                    color = IdleWifiIndicatorModel.arcsColor(wifi.quality, MaterialTheme.colorScheme.onSurface),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier.testTag("cockpit-idle-wifi-dbm"),
                )
            } else if (layout.showConnectionLabel) {
                Text(
                    text = net.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Start,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    Spacer(
        modifier = Modifier
            .width(layout.centerGapDp.dp)
            .height(Tokens.IconSmall)
            .testTag("cockpit-idle-cutout-gap"),
    )

    CollapsedRightZone(layout = layout) {
        CollapsedLiveSpeedCluster(net = net, layout = layout)
    }
}

/**
 * The balanced idle pill: connection and middle readout left of the camera, live speeds and the
 * liquid battery right of it. Both zones grow together so the camera stays centred.
 */
@Composable
private fun RowScope.BalancedIdleContent(
    net: IdleNetworkSnapshot,
    wifi: IdleWifiIndicator?,
    power: IslandPowerDisplay,
    cutoutWidthDp: Int,
    widthDeltaDp: Int,
    minContentWidth: Dp,
    maxContentWidth: Dp,
    stretchMaxContentWidth: Dp,
    torchOn: Boolean,
    onTorchSideChanged: (atStart: Boolean) -> Unit,
    onBatteryTap: () -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale
    val hasReadout = power.readout != null
    val layout = remember(
        cutoutWidthDp,
        widthDeltaDp,
        minContentWidth,
        maxContentWidth,
        stretchMaxContentWidth,
        net.hasUploadTraffic,
        net.hasDownloadTraffic,
        net.uploadBytesPerSec,
        net.downloadBytesPerSec,
        fontScale,
        wifi?.figureText,
        torchOn,
        hasReadout,
    ) {
        val base = IdlePillLayoutMath.compute(
            maxContentWidthDp = maxContentWidth.value,
            minContentWidthDp = minContentWidth.value,
            measuredCutoutWidthDp = cutoutWidthDp.toFloat(),
            cutoutWidthDeltaDp = widthDeltaDp.toFloat(),
            hasUploadTraffic = net.hasUploadTraffic,
            hasDownloadTraffic = net.hasDownloadTraffic,
            uploadBytesPerSec = net.uploadBytesPerSec,
            downloadBytesPerSec = net.downloadBytesPerSec,
            fontScale = fontScale,
            minLabelWidthDp = wifi?.let { IdlePillLayoutMath.signalFigureWidthDp(it.figureText) }
                ?: Tokens.Cockpit.IdleCompactLabelWidth.value,
            torchSlotDp = if (torchOn) IdlePillLayoutMath.torchControlWidthDp else 0f,
        )
        val effectiveCutout = (cutoutWidthDp + widthDeltaDp).coerceAtLeast(0).toFloat()
        val symmetric = effectiveCutout > 0f
        val maxWidth = maxOf(stretchMaxContentWidth.value, maxContentWidth.value)
        val speeds = BalancedIslandMath.speedsWidthDp(base, fontScale)
        val leftNeed = BalancedIslandMath.leftNeedDp(wifi?.figureText, hasReadout, fontScale)
        val rightNeed = BalancedIslandMath.rightNeedDp(speeds, fontScale)
        val grown = IdlePillLayoutMath.ensureLeftRoom(
            layout = base,
            needDp = if (symmetric) maxOf(leftNeed, rightNeed) else leftNeed,
            maxContentWidthDp = maxWidth,
            symmetric = symmetric,
            minCenterGapDp = if (symmetric) effectiveCutout + (Tokens.Tiny.value * 2f) else base.centerGapDp,
        )
        IdlePillLayoutMath.ensureRightRoom(grown, rightNeed, maxWidth, symmetric)
    }
    SideEffect { onTorchSideChanged(layout.torchAtStart) }
    val speeds = BalancedIslandMath.speedsWidthDp(layout, fontScale)
    val rightRoom = if (layout.torchSlotDp > 0f && !layout.torchAtStart) {
        (layout.rightZoneWidthDp - layout.torchSlotDp).coerceAtLeast(0f)
    } else {
        layout.rightZoneWidthDp
    }
    val plan = BalancedIslandMath.plan(
        leftRoomDp = layout.leftContentWidthDp,
        rightRoomDp = rightRoom,
        figureText = wifi?.figureText,
        hasReadout = hasReadout,
        speedsDp = speeds,
        fontScale = fontScale,
    )
    val readoutDp = if (plan.showReadout) Tokens.Snug.value + IslandPowerModel.readoutWidthDp(fontScale) else 0f
    val connectionRoom = (layout.leftContentWidthDp - readoutDp).coerceAtLeast(0f)
    val showWifiFigure = wifi != null && IdlePillLayoutMath.signalFigureAloneFits(connectionRoom, wifi.figureText, fontScale)
    val showArcsWithFigure = wifi != null && IdlePillLayoutMath.arcsBesideFigureFits(connectionRoom, wifi.figureText, fontScale)
    val showIcon = connectionRoom >= Tokens.IconSmall.value && (wifi == null || showArcsWithFigure || !showWifiFigure)
    val showLabel = wifi == null && connectionRoom + 0.01f >= BalancedIslandMath.connectionWidthDp(null, fontScale)

    CollapsedLeftZone(layout = layout) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier
                    .testTag("cockpit-idle-network")
                    .semantics(mergeDescendants = true) {
                        contentDescription = wifi?.contentDescription ?: net.label
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(
                    if (wifi != null && connectionRoom < IdlePillLayoutMath.wifiClusterWidthDp(wifi.figureText, fontScale)) {
                        Tokens.GridGap
                    } else {
                        Tokens.Snug
                    },
                ),
            ) {
                if (showIcon) IdleConnectionIcon(kind = net.kind, wifi = wifi)
                if (showWifiFigure && wifi != null) {
                    Text(
                        text = wifi.figureText,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = Tokens.Cockpit.IdleStackedRateTextSize,
                            lineHeight = Tokens.Cockpit.IdleStackedRateLineHeight,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = TABULAR_DIGITS,
                        ),
                        color = IdleWifiIndicatorModel.arcsColor(wifi.quality, MaterialTheme.colorScheme.onSurface),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier.testTag("cockpit-idle-wifi-dbm"),
                    )
                } else if (showLabel) {
                    Text(
                        text = net.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (plan.showReadout) IslandMiddleReadout(display = power)
        }
    }

    Spacer(
        modifier = Modifier
            .width(layout.centerGapDp.dp)
            .height(Tokens.IconSmall)
            .testTag("cockpit-idle-cutout-gap"),
    )

    CollapsedRightZone(layout = layout) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (speeds > 0f) {
                val batteryDp = when {
                    plan.showPercent -> Tokens.Snug.value + IslandPowerModel.batteryWidthDp(fontScale, true)
                    plan.showBattery -> Tokens.Snug.value + IslandPowerModel.batteryWidthDp(fontScale, false)
                    else -> 0f
                }
                CollapsedLiveSpeedCluster(
                    net = net,
                    layout = layout.copy(rightZoneWidthDp = (layout.rightZoneWidthDp - batteryDp).coerceAtLeast(0f)),
                )
            } else {
                Spacer(Modifier.width(Tokens.NoInset))
            }
            if (plan.showBattery) {
                IslandPowerBattery(display = power, showPercent = plan.showPercent, onTap = onBatteryTap)
            }
        }
    }
}

/**
 * The right zone of a collapsed pill. With no trailing control it is a plain end-aligned box.
 * While the torch is on, the zone ends with the torch glyph and [content] (speeds or the
 * activity's right cluster) is laid out in the room before it.
 */
@Composable
internal fun CollapsedRightZone(
    layout: IdlePillZoneLayout,
    content: @Composable BoxScope.() -> Unit,
) {
    if (layout.torchSlotDp <= 0f || layout.torchAtStart) {
        Box(
            modifier = Modifier
                .width(layout.rightZoneWidthDp.dp)
                .clipToBounds(),
            contentAlignment = Alignment.CenterEnd,
            content = content,
        )
        return
    }
    Row(
        modifier = Modifier.width(layout.rightZoneWidthDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width((layout.rightZoneWidthDp - layout.torchSlotDp).coerceAtLeast(0f).dp)
                .clipToBounds(),
            contentAlignment = Alignment.CenterEnd,
            content = content,
        )
        Spacer(Modifier.width(Tokens.Tiny))
        CollapsedTorchGlyph()
    }
}

/**
 * The left zone of a collapsed pill. Normally a plain start-aligned box; when the torch has moved
 * to the left zone ([IdlePillZoneLayout.torchAtStart]) the zone opens with the torch glyph and
 * [content] (connection or activity) is laid out in the room after it.
 */
@Composable
internal fun CollapsedLeftZone(
    layout: IdlePillZoneLayout,
    content: @Composable BoxScope.() -> Unit,
) {
    if (layout.torchSlotDp <= 0f || !layout.torchAtStart) {
        Box(
            modifier = Modifier
                .width(layout.leftZoneWidthDp.dp)
                .clipToBounds(),
            contentAlignment = Alignment.CenterStart,
            content = content,
        )
        return
    }
    Row(
        modifier = Modifier.width(layout.leftZoneWidthDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CollapsedTorchGlyph()
        Spacer(Modifier.width(Tokens.Tiny))
        Box(
            modifier = Modifier
                .width(layout.leftContentWidthDp.dp)
                .clipToBounds(),
            contentAlignment = Alignment.CenterStart,
            content = content,
        )
    }
}

/**
 * The lit torch shown at the end of the collapsed pill while the torch is on. It draws only; the
 * tap that turns the torch off is a full-size target laid over the pill's end by the island row,
 * which also carries the spoken label.
 */
@Composable
internal fun CollapsedTorchGlyph(modifier: Modifier = Modifier) {
    Icon(
        imageVector = Icons.Outlined.FlashlightOn,
        contentDescription = null,
        tint = GlassPalette.PrimaryCyan,
        modifier = modifier
            .size(Tokens.IconSmall)
            .testTag("cockpit-collapsed-torch"),
    )
}

/**
 * Renders live upload/download speeds in the right zone of any collapsed pill:
 * - Both active & fits: stacked vertically (upload top in cyan, download bottom in emerald).
 * - Single active or extreme font scale: single centred-vertical figure.
 * - Idle: draws nothing.
 * Spoken contentDescription always lists every active direction.
 */
@Composable
internal fun CollapsedLiveSpeedCluster(
    net: IdleNetworkSnapshot,
    layout: IdlePillZoneLayout,
    modifier: Modifier = Modifier,
) {
    val showUpload = layout.speedDisplayMode == IdleSpeedDisplayMode.BOTH ||
        layout.speedDisplayMode == IdleSpeedDisplayMode.UPLOAD_ONLY
    val showDownload = layout.speedDisplayMode == IdleSpeedDisplayMode.BOTH ||
        layout.speedDisplayMode == IdleSpeedDisplayMode.DOWNLOAD_ONLY

    if (!showUpload && !showDownload) return

    val fontScale = LocalDensity.current.fontScale
    val speedRoom = if (layout.torchSlotDp > 0f && !layout.torchAtStart) {
        (layout.rightZoneWidthDp - layout.torchSlotDp).coerceAtLeast(0f)
    } else {
        layout.rightZoneWidthDp
    }
    val showUnit = IdlePillLayoutMath.rateUnitFits(
        roomDp = speedRoom,
        fontScale = fontScale,
        compact = layout.isStacked || layout.useCompactSpeedStyle,
    )
    val uploadFigure = if (showUnit) CockpitNetworkFormat.formatRateBytes(net.uploadBytesPerSec) else net.uploadText
    val downloadFigure = if (showUnit) CockpitNetworkFormat.formatRateBytes(net.downloadBytesPerSec) else net.downloadText

    val spokenDescription = remember(
        net.hasUploadTraffic,
        net.hasDownloadTraffic,
        net.uploadBytesPerSec,
        net.downloadBytesPerSec,
    ) {
        val parts = buildList {
            if (net.hasUploadTraffic) {
                add("Uploading ${CockpitNetworkFormat.spokenRate(net.uploadBytesPerSec)}")
            }
            if (net.hasDownloadTraffic) {
                add("downloading ${CockpitNetworkFormat.spokenRate(net.downloadBytesPerSec)}")
            }
        }
        parts.joinToString(", ")
    }

    if (layout.isStacked && showUpload && showDownload) {
        Column(
            modifier = modifier
                .testTag("cockpit-idle-speed")
                .semantics(mergeDescendants = true) { contentDescription = spokenDescription },
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(Tokens.GridGap, Alignment.CenterVertically),
        ) {
            SpeedFigure(
                text = uploadFigure,
                up = true,
                tint = CockpitLivePalette.Cyan,
                compact = true,
            )
            SpeedFigure(
                text = downloadFigure,
                up = false,
                tint = CockpitLivePalette.Emerald,
                compact = true,
            )
        }
    } else {
        Row(
            modifier = modifier
                .testTag("cockpit-idle-speed")
                .semantics(mergeDescendants = true) { contentDescription = spokenDescription },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            if (showUpload) {
                SpeedFigure(
                    text = uploadFigure,
                    up = true,
                    tint = CockpitLivePalette.Cyan,
                    compact = layout.useCompactSpeedStyle,
                )
            }
            if (showDownload) {
                SpeedFigure(
                    text = downloadFigure,
                    up = false,
                    tint = CockpitLivePalette.Emerald,
                    compact = layout.useCompactSpeedStyle,
                )
            }
        }
    }
}

@Composable
internal fun SpeedFigure(
    text: String,
    up: Boolean,
    tint: Color,
    compact: Boolean = false,
) {
    val textStyle = if (compact) {
        MaterialTheme.typography.labelSmall.copy(
            fontSize = Tokens.Cockpit.IdleStackedRateTextSize,
            lineHeight = Tokens.Cockpit.IdleStackedRateLineHeight,
            fontWeight = FontWeight.SemiBold,
            fontFeatureSettings = TABULAR_DIGITS,
        )
    } else {
        MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.SemiBold,
            fontFeatureSettings = TABULAR_DIGITS,
        )
    }
    val arrowSize = if (compact) Tokens.Cockpit.IdleStackedSpeedArrow else Tokens.Cockpit.IdleSpeedArrow
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.GridGap),
    ) {
        Text(
            text = text,
            style = textStyle,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
        )
        SpeedTriangle(up = up, tint = tint, size = arrowSize)
    }
}

/** A small filled triangle. Drawn rather than typed so it renders the same on every font. */
@Composable
private fun SpeedTriangle(up: Boolean, tint: Color, size: Dp = Tokens.Cockpit.IdleSpeedArrow) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val inset = w * 0.12f
        val path = Path().apply {
            if (up) {
                moveTo(w / 2f, inset)
                lineTo(w - inset, h - inset)
                lineTo(inset, h - inset)
            } else {
                moveTo(inset, inset)
                lineTo(w - inset, inset)
                lineTo(w / 2f, h - inset)
            }
            close()
        }
        drawPath(path = path, color = tint)
    }
}

/**
 * What the balanced idle pill draws (owner request, 18 December 2026: signal on the left, charge
 * on the right, a live readout in the middle):
 * left zone = connection (arcs and dBm) at the outer edge, the middle readout beside the camera;
 * right zone = live speeds beside the camera, the liquid battery and percent at the outer edge.
 */
internal data class BalancedIslandPlan(
    val showReadout: Boolean,
    val showPercent: Boolean,
    val showBattery: Boolean,
)

internal object BalancedIslandMath {
    private val gap: Float get() = Tokens.Snug.value

    /** Room the speeds take in the right zone, from the zone layout's own choice of style. */
    fun speedsWidthDp(layout: IdlePillZoneLayout, fontScale: Float): Float = when {
        layout.speedDisplayMode == IdleSpeedDisplayMode.NONE -> 0f
        layout.isStacked || layout.useCompactSpeedStyle -> IdlePillLayoutMath.stackedSpeedFigureWidthDp(fontScale)
        layout.speedDisplayMode == IdleSpeedDisplayMode.BOTH -> IdlePillLayoutMath.twoSpeedFiguresWidthDp(fontScale)
        else -> IdlePillLayoutMath.singleSpeedFigureWidthDp(fontScale)
    }

    /** Room the connection needs: arcs and figure on Wi-Fi, otherwise the icon and short label. */
    fun connectionWidthDp(figureText: String?, fontScale: Float): Float =
        if (figureText != null) {
            IdlePillLayoutMath.wifiClusterWidthDp(figureText, fontScale)
        } else {
            Tokens.IconSmall.value + Tokens.Snug.value + (Tokens.Cockpit.IdleCompactLabelWidth.value * fontScale.coerceAtLeast(0.5f))
        }

    fun leftNeedDp(figureText: String?, hasReadout: Boolean, fontScale: Float): Float =
        connectionWidthDp(figureText, fontScale) + if (hasReadout) gap + IslandPowerModel.readoutWidthDp(fontScale) else 0f

    fun rightNeedDp(speedsDp: Float, fontScale: Float): Float =
        (if (speedsDp > 0f) speedsDp + gap else 0f) + IslandPowerModel.batteryWidthDp(fontScale)

    /**
     * What fits. Short of room the readout gives way first, then the percent (the battery stays),
     * and the speeds and the signal keep their place as before.
     */
    fun plan(
        leftRoomDp: Float,
        rightRoomDp: Float,
        figureText: String?,
        hasReadout: Boolean,
        speedsDp: Float,
        fontScale: Float,
    ): BalancedIslandPlan {
        // The readout keeps its place over the Wi-Fi arcs: with the signal figure alone beside it
        // (the figure keeps the arcs' colour) it still shows at large text sizes.
        val minConnection = if (figureText != null) {
            IdlePillLayoutMath.signalFigureWidthDp(figureText) * fontScale.coerceAtLeast(0.5f)
        } else {
            Tokens.IconSmall.value
        }
        val showReadout = hasReadout &&
            leftRoomDp + 0.01f >= minConnection + gap + IslandPowerModel.readoutWidthDp(fontScale)
        val speedsPart = if (speedsDp > 0f) speedsDp + gap else 0f
        val showPercent = rightRoomDp + 0.01f >= speedsPart + IslandPowerModel.batteryWidthDp(fontScale, withPercent = true)
        val showBattery = showPercent ||
            rightRoomDp + 0.01f >= speedsPart + IslandPowerModel.batteryWidthDp(fontScale, withPercent = false)
        return BalancedIslandPlan(showReadout = showReadout, showPercent = showPercent, showBattery = showBattery)
    }
}

/** How much of the battery chip the left zone shows. */
internal enum class IslandChipFit { FULL, GLYPH, NONE }

/**
 * What the left zone of a collapsed pill draws, from most to least wanted: the Wi-Fi arcs and
 * signal figure always come first (owner request, 12 December 2026), then the battery chip, then
 * the activity's own icon (for example the upload cloud of pending transfers).
 */
internal data class IslandLeftClusterPlan(
    val showActivityIcon: Boolean,
    val showArcs: Boolean,
    val tightArcs: Boolean,
    val showFigure: Boolean,
    val chip: IslandChipFit,
)

internal object IslandLeftClusterMath {
    private val gap: Float get() = Tokens.Snug.value

    /** Width the plan needs, with [gap] between drawn parts. */
    fun widthDp(plan: IslandLeftClusterPlan, figureText: String?, fontScale: Float): Float {
        val parts = mutableListOf<Float>()
        if (plan.showActivityIcon) parts += Tokens.IconSmall.value
        if (figureText != null) {
            val figure = IdlePillLayoutMath.signalFigureWidthDp(figureText) * fontScale.coerceAtLeast(0.5f)
            when {
                plan.showArcs && plan.showFigure -> parts += Tokens.IconSmall.value +
                    (if (plan.tightArcs) Tokens.GridGap.value else gap) + figure
                plan.showFigure -> parts += figure
                plan.showArcs -> parts += Tokens.IconSmall.value
            }
        } else if (plan.showArcs) {
            parts += Tokens.IconSmall.value
        }
        when (plan.chip) {
            IslandChipFit.FULL -> parts += IslandBatteryChipModel.chipWidthDp(fontScale)
            IslandChipFit.GLYPH -> parts += IslandBatteryChipModel.glyphOnlyWidthDp
            IslandChipFit.NONE -> Unit
        }
        if (parts.isEmpty()) return 0f
        return parts.sum() + gap * (parts.size - 1)
    }

    /** Room the left zone asks for so everything shows in full. */
    fun fullWidthDp(
        hasActivityIcon: Boolean,
        figureText: String?,
        hasChip: Boolean,
        fontScale: Float,
        hasConnection: Boolean = true,
    ): Float =
        widthDp(
            IslandLeftClusterPlan(
                showActivityIcon = hasActivityIcon,
                showArcs = hasConnection,
                tightArcs = false,
                showFigure = figureText != null,
                chip = if (hasChip) IslandChipFit.FULL else IslandChipFit.NONE,
            ),
            figureText,
            fontScale,
        )

    /**
     * The fullest plan that fits [roomDp]. Parts give way in this order: the wide gap beside the
     * arcs, then the arcs themselves (the figure keeps their colour), so the chip keeps its figures;
     * only then the chip's text, the activity icon, the chip's battery, and last the figure.
     *
     * Pixel 8 Pro report, 17 December 2026: with the dBm figure and a charging chip the pill was a
     * few dp short, so the chip dropped its watts and milliamps and showed only the battery. The
     * charging figures now win over the Wi-Fi arcs when room runs short.
     */
    fun plan(
        roomDp: Float,
        hasActivityIcon: Boolean,
        figureText: String?,
        hasChip: Boolean,
        fontScale: Float = 1f,
        hasConnection: Boolean = true,
    ): IslandLeftClusterPlan {
        val hasFigure = figureText != null && hasConnection
        val arcs = hasConnection
        val chipFull = if (hasChip) IslandChipFit.FULL else IslandChipFit.NONE
        val chipGlyph = if (hasChip) IslandChipFit.GLYPH else IslandChipFit.NONE
        // The chip's text outranks the arcs: the figure alone, without the arcs, comes before the
        // chip falls back to the bare battery (Pixel 8 Pro report, 17 December 2026).
        val candidates = listOf(
            IslandLeftClusterPlan(hasActivityIcon, arcs, false, hasFigure, chipFull),
            IslandLeftClusterPlan(hasActivityIcon, arcs, hasFigure, hasFigure, chipFull),
            IslandLeftClusterPlan(hasActivityIcon, arcs && !hasFigure, false, hasFigure, chipFull),
            IslandLeftClusterPlan(hasActivityIcon, arcs, false, hasFigure, chipGlyph),
            IslandLeftClusterPlan(false, arcs, false, hasFigure, chipFull),
            IslandLeftClusterPlan(false, arcs, hasFigure, hasFigure, chipFull),
            IslandLeftClusterPlan(false, arcs && !hasFigure, false, hasFigure, chipFull),
            IslandLeftClusterPlan(false, arcs, false, hasFigure, chipGlyph),
            IslandLeftClusterPlan(false, arcs, hasFigure, hasFigure, chipGlyph),
            IslandLeftClusterPlan(false, arcs, hasFigure, hasFigure, IslandChipFit.NONE),
            IslandLeftClusterPlan(false, false, false, hasFigure, IslandChipFit.NONE),
            IslandLeftClusterPlan(false, arcs, false, false, IslandChipFit.NONE),
        ).distinct()
        return candidates.firstOrNull { widthDp(it, figureText, fontScale) <= roomDp + 0.01f }
            ?: IslandLeftClusterPlan(false, false, false, false, IslandChipFit.NONE)
    }
}

/**
 * The left zone's content when the island has a Wi-Fi reading or a battery chip: an optional
 * activity icon, the Wi-Fi arcs and dBm figure, and the battery chip, laid out by
 * [IslandLeftClusterMath.plan] for the room the zone has.
 */
@Composable
internal fun IslandLeftCluster(
    roomDp: Float,
    net: IdleNetworkSnapshot,
    wifi: IdleWifiIndicator?,
    chip: IslandBatteryChipState?,
    onChipTap: () -> Unit,
    activityIcon: (@Composable () -> Unit)? = null,
    showConnection: Boolean = true,
) {
    val fontScale = LocalDensity.current.fontScale
    val plan = remember(roomDp, wifi?.figureText, chip != null, activityIcon != null, fontScale, showConnection) {
        IslandLeftClusterMath.plan(
            roomDp = roomDp,
            hasActivityIcon = activityIcon != null,
            figureText = wifi?.figureText,
            hasChip = chip != null,
            fontScale = fontScale,
            hasConnection = showConnection,
        )
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
    ) {
        if (plan.showActivityIcon && activityIcon != null) activityIcon()
        if (plan.showArcs || plan.showFigure) {
            Row(
                modifier = Modifier
                    .testTag("cockpit-idle-network")
                    .semantics(mergeDescendants = true) {
                        contentDescription = wifi?.contentDescription ?: net.label
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (plan.tightArcs) Tokens.GridGap else Tokens.Snug),
            ) {
                if (plan.showArcs) IdleConnectionIcon(kind = net.kind, wifi = wifi)
                if (plan.showFigure && wifi != null) {
                    Text(
                        text = wifi.figureText,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = Tokens.Cockpit.IdleStackedRateTextSize,
                            lineHeight = Tokens.Cockpit.IdleStackedRateLineHeight,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = TABULAR_DIGITS,
                        ),
                        color = IdleWifiIndicatorModel.arcsColor(wifi.quality, MaterialTheme.colorScheme.onSurface),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier.testTag("cockpit-idle-wifi-dbm"),
                    )
                }
            }
        }
        if (chip != null && plan.chip != IslandChipFit.NONE) {
            IslandBatteryChip(state = chip, showText = plan.chip == IslandChipFit.FULL, onTap = onChipTap)
        }
    }
}
