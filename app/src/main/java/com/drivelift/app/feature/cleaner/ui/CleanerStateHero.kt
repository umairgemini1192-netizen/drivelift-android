package com.drivelift.app.feature.cleaner.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.PriorityHigh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import com.drivelift.app.feature.cleaner.engine.StorageCapacityBreakdown
import com.drivelift.app.ui.AppMotion
import com.drivelift.app.ui.CockpitLivePalette
import com.drivelift.app.ui.GlassLevel
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.GlassSurface
import com.drivelift.app.ui.LocalReducedMotion
import com.drivelift.app.ui.ShapeState
import com.drivelift.app.ui.ShapeTick
import com.drivelift.app.ui.StateShape
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.color
import com.drivelift.app.ui.formatBytes
import com.drivelift.app.ui.shrinkToWidth
import kotlin.math.roundToLong

/**
 * What the Storage Cleaner is doing, in the order the person meets it. It is worked out from the
 * screen's state alone, so the shape can never say something the rest of the screen does not.
 */
enum class CleanerPhase(val shape: ShapeState) {
    /** Opened, and the first scan has not started yet. */
    READY(ShapeState.CALM),
    SCANNING(ShapeState.WORKING),

    /** Junk found: the person picks and taps Clean now. */
    FOUND(ShapeState.YOUR_TURN),
    CLEANING(ShapeState.WORKING),

    /** The apps DriveLift could not clear by itself wait for the person's taps. */
    GUIDED(ShapeState.YOUR_TURN),

    /** The clean ended and freed something. */
    FREED(ShapeState.DONE),

    /** The clean ended with nothing freed, for example stopped at the first app. */
    ENDED(ShapeState.CALM),
    FAILED(ShapeState.FAILED),

    /** Scanned, and there is nothing to clean. */
    CLEAN(ShapeState.CALM),
}

val CleanerDashboardUiState.phase: CleanerPhase
    get() = when {
        isLoading -> CleanerPhase.SCANNING
        cleaningCount != null || autoClear != null || autoProgressMessage != null -> CleanerPhase.CLEANING
        guidedPill?.isActive == true -> CleanerPhase.GUIDED
        isCelebration ->
            if ((celebrationReclaimedBytes ?: 0L) > 0L || celebrationDeletedCount > 0) CleanerPhase.FREED else CleanerPhase.ENDED
        errorMessage != null -> CleanerPhase.FAILED
        breakdown.totalReclaimableBytes > 0L -> CleanerPhase.FOUND
        // The phone's size is known only after a scan, so without it nothing was measured yet.
        breakdown.totalDeviceBytes <= 0L -> CleanerPhase.READY
        else -> CleanerPhase.CLEAN
    }

/** The heading over the shape. */
internal fun cleanerHeadline(phase: CleanerPhase): String = when (phase) {
    CleanerPhase.READY -> "Ready to scan"
    CleanerPhase.SCANNING -> "Scanning"
    // Found, not promised: apps refill caches, so only the measured result counts.
    CleanerPhase.FOUND -> "Junk found"
    CleanerPhase.CLEANING -> "Cleaning"
    CleanerPhase.GUIDED -> "Your taps finish it"
    CleanerPhase.FREED -> "Space freed"
    CleanerPhase.ENDED -> "Clean ended"
    CleanerPhase.FAILED -> "Scan stopped"
    CleanerPhase.CLEAN -> "Storage is clean"
}

/** The line under the shape. */
internal fun cleanerSubtitle(state: CleanerDashboardUiState, size: (Long) -> String): String = when (state.phase) {
    CleanerPhase.READY -> "The scan starts by itself."
    CleanerPhase.SCANNING -> when (state.scanStep) {
        CleanerScanStep.FILES -> "Checking files and folders"
        CleanerScanStep.APPS -> "Measuring app caches"
        CleanerScanStep.DUPLICATES -> "Comparing duplicates"
    }
    CleanerPhase.FOUND ->
        "${state.selectedCount} items selected (${size(state.selectedBytes)}) across ${state.groups.size} categories."
    CleanerPhase.CLEANING ->
        state.cleaningCount?.let { if (it == 1) "Clearing 1 item" else "Clearing $it items" } ?: "Clearing what you selected"
    CleanerPhase.GUIDED -> "Android needs a tap from you for each of these apps."
    CleanerPhase.FREED, CleanerPhase.ENDED ->
        state.autoClearSummary
            ?: if (state.phase == CleanerPhase.ENDED) "Nothing was removed."
            else "Cleaned ${state.celebrationDeletedCount} items. Safe unneeded categories are clear."
    CleanerPhase.FAILED -> "Tap Retry scan to start again."
    CleanerPhase.CLEAN -> "No junk files or app caches need attention right now."
}

/**
 * The Cleaner's hero: one shape that carries every state of a scan and a clean, from the first
 * file to the space freed, and the storage bar under it. The hero stays on screen the whole time,
 * so each state flows into the next.
 */
@Composable
fun CleanerStateHero(
    state: CleanerDashboardUiState,
    modifier: Modifier = Modifier,
    badgeContent: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val phase = state.phase
    val headline = cleanerHeadline(phase)
    val tone by animateColorAsState(
        targetValue = phase.shape.color(),
        animationSpec = AppMotion.spec((Tokens.StateShape.COLOR_S * 1000).toInt()),
        label = "cleaner-hero-tone",
    )
    // The last state in which this phase was on: its words keep their figures while they fade out.
    val seen = remember { mutableMapOf<CleanerPhase, CleanerDashboardUiState>() }
    seen[phase] = state

    GlassSurface(
        level = GlassLevel.Hero,
        shape = Tokens.Cleaner.HeroShape,
        borderBrush = Brush.linearGradient(
            listOf(
                tone.copy(alpha = 0.65f),
                GlassPalette.BorderMid,
                GlassPalette.BorderBottomRight,
            ),
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("cleaner-state-hero"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(CockpitLivePalette.Oled)
                .padding(Tokens.Edge),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.Medium),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.labelLarge,
                    color = tone,
                    modifier = Modifier.weight(1f, fill = false),
                )
                badgeContent?.invoke()
            }

            StateShape(
                state = phase.shape,
                description = spokenState(state, headline) { formatBytes(context, it) },
                contentKey = phase,
                progress = state.autoClear?.takeIf { phase == CleanerPhase.CLEANING && it.total > 0 }?.fraction,
                modifier = Modifier
                    .padding(vertical = Tokens.Small)
                    .testTag("cleaner-state-shape"),
            ) { shown ->
                ShapeWords(shown, seen[shown] ?: state)
            }

            Text(
                text = cleanerSubtitle(state) { formatBytes(context, it) },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                minLines = 2,
            )

            SegmentedCapacityBar(
                breakdown = state.breakdown,
                measuring = phase == CleanerPhase.SCANNING || phase == CleanerPhase.READY,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** What TalkBack says when the state changes. Figures that count up are left out. */
private fun spokenState(state: CleanerDashboardUiState, headline: String, size: (Long) -> String): String = when (state.phase) {
    CleanerPhase.FOUND -> "$headline, ${size(state.breakdown.totalReclaimableBytes)}, your turn"
    CleanerPhase.FREED -> "$headline, ${size(state.celebrationReclaimedBytes ?: 0L)}"
    CleanerPhase.GUIDED -> "$headline, app ${guidedStep(state)}"
    else -> headline
}

private fun guidedStep(state: CleanerDashboardUiState): String {
    val pill = state.guidedPill ?: return ""
    return "${(pill.currentIndex + 1).coerceAtMost(pill.totalCount)} of ${pill.totalCount}"
}

@Composable
private fun ShapeWords(phase: CleanerPhase, state: CleanerDashboardUiState) {
    val tint = lerp(phase.shape.color(), CockpitLivePalette.White, 0.25f)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        when (phase) {
            CleanerPhase.FREED -> {
                ShapeTick(tint, Modifier.padding(bottom = Tokens.Small))
                ShapeBytes(state.celebrationReclaimedBytes ?: 0L)
                ShapeWord("freed")
            }
            CleanerPhase.FOUND -> {
                ShapeSign(Icons.Outlined.TouchApp, tint)
                ShapeBytes(state.breakdown.totalReclaimableBytes)
                ShapeWord("found, your turn")
            }
            CleanerPhase.CLEANING -> {
                ShapeSign(Icons.Outlined.CleaningServices, tint)
                val clearing = state.autoClear
                if (clearing != null) {
                    ShapeBytes(clearing.freedBytes)
                    ShapeWord("cleared so far", Tokens.StateShape.DiamondWordWidth)
                } else {
                    ShapeFigure("Cleaning")
                    ShapeWord("in progress", Tokens.StateShape.DiamondWordWidth)
                }
            }
            CleanerPhase.SCANNING -> {
                ShapeSign(Icons.Outlined.Search, tint)
                if (state.scannedFileCount > 0) {
                    ShapeFigure("%,d".format(state.scannedFileCount))
                    ShapeWord("files checked", Tokens.StateShape.DiamondWordWidth)
                } else {
                    ShapeFigure("Scanning")
                }
            }
            CleanerPhase.GUIDED -> {
                ShapeSign(Icons.Outlined.TouchApp, tint)
                ShapeFigure(guidedStep(state))
                ShapeWord("your turn")
            }
            CleanerPhase.FAILED -> {
                ShapeSign(Icons.Outlined.PriorityHigh, tint)
                ShapeFigure("Stopped")
                ShapeWord("your turn")
            }
            CleanerPhase.READY -> {
                ShapeSign(Icons.Outlined.CleaningServices, tint)
                ShapeFigure("Ready")
            }
            CleanerPhase.ENDED -> {
                ShapeSign(Icons.Outlined.CleaningServices, tint)
                ShapeBytes(0L)
                ShapeWord("freed")
            }
            CleanerPhase.CLEAN -> {
                ShapeSign(Icons.Outlined.Check, tint)
                ShapeFigure("Clean")
                ShapeWord("nothing to do")
            }
        }
    }
}

@Composable
private fun ShapeSign(icon: ImageVector, tint: Color) {
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.padding(bottom = Tokens.Tiny).size(Tokens.StateShape.Sign))
}

@Composable
private fun ShapeFigure(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.displaySmall,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.shrinkToWidth(Tokens.StateShape.FigureWidth),
    )
}

@Composable
private fun ShapeBytes(bytes: Long) {
    RollingOdometerBytesCounter(
        bytes = bytes,
        modifier = Modifier.shrinkToWidth(Tokens.StateShape.FigureWidth),
    )
}

@Composable
private fun ShapeWord(text: String, maxWidth: Dp = Tokens.StateShape.WordWidth) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.shrinkToWidth(maxWidth),
    )
}

/**
 * Spring-physics rolling byte counter using tabular digits so numerals never jitter horizontally.
 */
@Composable
fun RollingOdometerBytesCounter(
    bytes: Long,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val reducedMotion = LocalReducedMotion.current
    val safeTarget = bytes.coerceAtLeast(0L).toFloat()
    val animatedBytes by animateFloatAsState(
        targetValue = safeTarget,
        animationSpec = if (reducedMotion) {
            snap()
        } else {
            spring(
                dampingRatio = Tokens.Cleaner.ODOMETER_SPRING_DAMPING,
                stiffness = Tokens.Cleaner.ODOMETER_SPRING_STIFFNESS,
                visibilityThreshold = Spring.DefaultDisplacementThreshold,
            )
        },
        label = "odometer-bytes",
    )

    val displayedBytes = animatedBytes.roundToLong().coerceAtLeast(0L)
    Text(
        text = formatBytes(context, displayedBytes),
        style = MaterialTheme.typography.displaySmall,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        softWrap = false,
        modifier = modifier,
    )
}

/**
 * Three-segment storage capacity bar showing Safe Unneeded (Emerald), Hidden Caches (Cyan),
 * and Files to Review (Amber) proportions with a responsive tabular legend.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SegmentedCapacityBar(
    breakdown: StorageCapacityBreakdown,
    modifier: Modifier = Modifier,
    /** A scan is running: the names stay and the sizes wait for the new measurement. */
    measuring: Boolean = false,
) {
    val context = LocalContext.current
    val safeBytes = breakdown.safeUnneededBytes.coerceAtLeast(0L)
    val cacheBytes = breakdown.hiddenCacheBytes.coerceAtLeast(0L)
    val reviewBytes = breakdown.filesToReviewBytes.coerceAtLeast(0L)
    val totalReclaimable = if (measuring) 0L else (safeBytes + cacheBytes + reviewBytes).coerceAtLeast(0L)
    fun legend(name: String, bytes: Long) = if (measuring) name else "$name ${formatBytes(context, bytes)}"

    val safeFraction = if (totalReclaimable > 0L) safeBytes.toFloat() / totalReclaimable.toFloat() else 0f
    val cacheFraction = if (totalReclaimable > 0L) cacheBytes.toFloat() / totalReclaimable.toFloat() else 0f
    val reviewFraction = if (totalReclaimable > 0L) reviewBytes.toFloat() / totalReclaimable.toFloat() else 0f

    val lightSegments = buildList {
        if (safeFraction > 0f) add(com.drivelift.app.ui.LightFillSegment(safeFraction, GlassPalette.SuccessGreen, "Safe"))
        if (cacheFraction > 0f) add(com.drivelift.app.ui.LightFillSegment(cacheFraction, GlassPalette.PrimaryCyan, "Caches"))
        if (reviewFraction > 0f) add(com.drivelift.app.ui.LightFillSegment(reviewFraction, GlassPalette.HudAmber, "Review"))
    }
    Column(
        modifier = modifier.testTag("cleaner-segmented-capacity-bar"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        com.drivelift.app.ui.LightFillCard(
            fraction = if (totalReclaimable > 0L) breakdown.healthSeverity.coerceIn(0f, 1f) else 0f,
            label = if (totalReclaimable > 0L) formatBytes(context, totalReclaimable) else if (measuring) "Measuring" else "No data",
            subtitle = "Reclaimable",
            status = com.drivelift.app.ui.LightFillStatus.DONE,
            segments = lightSegments,
            active = false,
            compact = true,
            empty = totalReclaimable <= 0L,
            modifier = Modifier.semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = if (measuring) 0f else breakdown.healthSeverity.coerceIn(0f, 1f),
                    range = 0f..1f,
                )
            },
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Medium),
            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            CapacityLegendItem(
                dotColor = GlassPalette.HudEmerald,
                label = legend("Safe", safeBytes),
            )
            CapacityLegendItem(
                dotColor = GlassPalette.HudElectricCyan,
                label = legend("Caches", cacheBytes),
            )
            CapacityLegendItem(
                dotColor = GlassPalette.HudAmber,
                label = legend("Review", reviewBytes),
            )
        }

        if (breakdown.totalDeviceBytes > 0L) {
            Text(
                text = "${formatBytes(context, breakdown.freeDeviceBytes)} free of ${formatBytes(context, breakdown.totalDeviceBytes)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CapacityLegendItem(
    dotColor: Color,
    label: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
    ) {
        Spacer(
            modifier = Modifier
                .size(Tokens.Cleaner.LegendDotSize)
                .clip(CircleShape)
                .background(dotColor),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
