package com.drivelift.app.feature.cockpit.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AirplanemodeActive
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.BatteryFull
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Headset
import androidx.compose.material.icons.outlined.LaptopMac
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.isUnspecified
import com.drivelift.app.feature.cockpit.alerts.CockpitAlertAccent
import com.drivelift.app.feature.cockpit.alerts.CockpitBiometricStage
import com.drivelift.app.feature.cockpit.alerts.CockpitRingerMode
import com.drivelift.app.feature.cockpit.alerts.CockpitSystemAlert
import com.drivelift.app.feature.cockpit.overlay.toWideGamutP3
import com.drivelift.app.ui.CockpitLivePalette
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.Tokens

/** What a transient system alert says on the collapsed island: an icon, a short title and one detail. */
internal data class SystemAlertPresentation(
    val icon: ImageVector,
    val title: String,
    val detail: String,
    /** Spoken description for accessibility, with the longer facts the pill has no room for. */
    val description: String,
)

/** Copy and icon for every [CockpitSystemAlert]. Pure, so tests can check each alert without rendering. */
internal fun CockpitSystemAlert.presentation(): SystemAlertPresentation = when (this) {
    is CockpitSystemAlert.BatteryCharging -> {
        val title = if (isFastCharging) "Fast charging" else "Charging"
        val remaining = estimatedFullMinutes?.let { ", full in $it minutes" }.orEmpty()
        SystemAlertPresentation(
            icon = Icons.Outlined.BatteryChargingFull,
            title = title,
            detail = "$percent%",
            description = "$title, battery $percent percent$remaining",
        )
    }
    is CockpitSystemAlert.BatteryFull -> SystemAlertPresentation(
        icon = Icons.Outlined.BatteryFull,
        title = "Battery full",
        detail = "$percent%",
        description = "Battery full, $percent percent",
    )
    is CockpitSystemAlert.BatteryLow -> {
        val title = if (isCritical) "Battery critical" else "Battery low"
        SystemAlertPresentation(
            icon = Icons.Outlined.BatteryAlert,
            title = title,
            detail = "$percent%",
            description = "$title, $percent percent left",
        )
    }
    is CockpitSystemAlert.EarbudsConnected -> {
        val name = deviceName.ifBlank { "Earbuds" }
        SystemAlertPresentation(
            icon = Icons.Outlined.Headset,
            title = name,
            detail = batteryPercent?.let { "$it%" } ?: "Connected",
            description = "$name connected" + batteryPercent?.let { ", battery $it percent" }.orEmpty(),
        )
    }
    is CockpitSystemAlert.EarbudsLowBattery -> {
        val name = deviceName.ifBlank { "Earbuds" }
        SystemAlertPresentation(
            icon = Icons.Outlined.Headset,
            title = name,
            detail = "$batteryPercent% low",
            description = "$name battery low, $batteryPercent percent",
        )
    }
    is CockpitSystemAlert.RingerModeChanged -> when (mode) {
        CockpitRingerMode.SILENT -> SystemAlertPresentation(
            icon = Icons.Outlined.NotificationsOff,
            title = "Silent",
            detail = "",
            description = "Ringer silent",
        )
        CockpitRingerMode.VIBRATE -> SystemAlertPresentation(
            icon = Icons.Outlined.Vibration,
            title = "Vibrate",
            detail = "",
            description = "Ringer vibrate",
        )
        CockpitRingerMode.NORMAL -> SystemAlertPresentation(
            icon = Icons.Outlined.NotificationsActive,
            title = "Ringer on",
            detail = "",
            description = "Ringer on",
        )
    }
    is CockpitSystemAlert.AirplaneModeChanged -> SystemAlertPresentation(
        icon = Icons.Outlined.AirplanemodeActive,
        title = "Airplane mode",
        detail = if (enabled) "On" else "Off",
        description = if (enabled) "Airplane mode on" else "Airplane mode off",
    )
    is CockpitSystemAlert.BiometricFeedback -> when (stage) {
        CockpitBiometricStage.SCANNING -> SystemAlertPresentation(
            icon = Icons.Outlined.Fingerprint,
            title = "Approve laptop",
            detail = "Scanning",
            description = "Approve the laptop connection with your fingerprint or screen lock",
        )
        CockpitBiometricStage.SUCCESS -> SystemAlertPresentation(
            icon = Icons.Outlined.Fingerprint,
            title = "Approved",
            detail = "Verified",
            description = "Laptop connection approved",
        )
        CockpitBiometricStage.ERROR -> SystemAlertPresentation(
            icon = Icons.Outlined.Fingerprint,
            title = "Not approved",
            detail = "Try again",
            description = "Laptop connection was not approved",
        )
        CockpitBiometricStage.DEVICE_UNLOCKED -> SystemAlertPresentation(
            icon = Icons.Outlined.LockOpen,
            title = "Unlocked",
            detail = "",
            description = "Phone unlocked",
        )
    }
    is CockpitSystemAlert.DriveLiftTransfer -> {
        val name = fileName.ifBlank { "Transfer" }
        SystemAlertPresentation(
            icon = Icons.Outlined.CloudDone,
            title = name,
            detail = if (isCompleted) "Done" else "$progressPercent%",
            description = if (isCompleted) {
                "$name transferred"
            } else {
                "$name transferring, $progressPercent percent"
            },
        )
    }
    is CockpitSystemAlert.DriveLiftRadarConnected -> {
        val name = peerName.ifBlank { "Laptop" }
        SystemAlertPresentation(
            icon = Icons.Outlined.LaptopMac,
            title = name,
            detail = "Connected",
            description = "$name connected to Desktop Drop",
        )
    }
}

/** Rim colours for an alert: the accent role resolved against the one theme and the Cockpit palette. */
@Composable
internal fun systemAlertAccentPair(accent: CockpitAlertAccent): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    return when (accent) {
        CockpitAlertAccent.PRIMARY -> scheme.primary.toWideGamutP3() to scheme.tertiary.toWideGamutP3()
        CockpitAlertAccent.INFO -> scheme.secondary.toWideGamutP3() to scheme.tertiary.toWideGamutP3()
        CockpitAlertAccent.POSITIVE ->
            CockpitLivePalette.Emerald.toWideGamutP3() to CockpitLivePalette.Cyan.toWideGamutP3()
        CockpitAlertAccent.WARNING ->
            GlassPalette.HudAmber.toWideGamutP3() to scheme.primary.toWideGamutP3()
        CockpitAlertAccent.ERROR -> scheme.error.toWideGamutP3() to scheme.primary.toWideGamutP3()
    }
}

/** How the collapsed alert body is arranged, chosen so the title is shown in full whenever it can be. */
internal enum class CollapsedAlertArrangement { ONE_LINE, STACKED, STACKED_NO_ICON }

/**
 * Picks the arrangement for a collapsed alert. One line (icon, title, detail) when it fits; when a
 * satellite bubble narrows the pill, the detail moves under the title, like the stacked speeds in the
 * idle pill; the icon is left out only when the stacked title still would not fit beside it.
 * Stacking needs both lines to fit the pill height; when they do not (very large text), the one-line
 * layout stays and the title ends in an ellipsis as before.
 */
internal fun collapsedAlertArrangement(
    maxWidthPx: Int,
    iconPx: Int,
    iconGapPx: Int,
    detailGapPx: Int,
    titlePx: Int,
    detailPx: Int,
    stackedHeightPx: Int = 0,
    maxHeightPx: Int = Int.MAX_VALUE,
): CollapsedAlertArrangement {
    val detailPart = if (detailPx > 0) detailGapPx + detailPx else 0
    return when {
        iconPx + iconGapPx + titlePx + detailPart <= maxWidthPx -> CollapsedAlertArrangement.ONE_LINE
        stackedHeightPx > maxHeightPx -> CollapsedAlertArrangement.ONE_LINE
        iconPx + iconGapPx + maxOf(titlePx, detailPx) <= maxWidthPx -> CollapsedAlertArrangement.STACKED
        else -> CollapsedAlertArrangement.STACKED_NO_ICON
    }
}

/**
 * True when the alert shows in full in [maxWidthPx]: on one line, or stacked (title over detail,
 * icon left out if needed) within the pill height. When false, the title would end in an ellipsis.
 */
internal fun collapsedAlertFits(
    maxWidthPx: Int,
    iconPx: Int,
    iconGapPx: Int,
    detailGapPx: Int,
    titlePx: Int,
    detailPx: Int,
    stackedHeightPx: Int,
    maxHeightPx: Int,
): Boolean {
    val detailPart = if (detailPx > 0) detailGapPx + detailPx else 0
    if (iconPx + iconGapPx + titlePx + detailPart <= maxWidthPx) return true
    return stackedHeightPx <= maxHeightPx && maxOf(titlePx, detailPx) <= maxWidthPx
}

/** Text sizes of an alert's title and detail in the current theme, density and font scale. */
private data class AlertTextSizes(val titlePx: Int, val detailPx: Int, val stackedHeightPx: Int)

@Composable
private fun rememberAlertTextSizes(alert: CockpitSystemAlert): AlertTextSizes {
    val presentation = alert.presentation()
    val titleStyle = MaterialTheme.typography.labelMedium
    val detailStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
    val measurer = rememberTextMeasurer()
    val title = measurer.measure(presentation.title, titleStyle, maxLines = 1).size
    val detail = if (presentation.detail.isEmpty()) {
        null
    } else {
        measurer.measure(presentation.detail, detailStyle, maxLines = 1).size
    }
    return AlertTextSizes(title.width, detail?.width ?: 0, title.height + (detail?.height ?: 0))
}

/**
 * Whether [alert] shows in full in a collapsed pill whose content is at most [maxContentWidth] wide.
 * The island uses it to step the satellite bubble aside while an alert would otherwise be cut short
 * (owner decision on PR #85, option 1); the bubble returns when the alert ends.
 */
@Composable
internal fun collapsedAlertFitsIn(alert: CockpitSystemAlert, maxContentWidth: Dp): Boolean {
    val sizes = rememberAlertTextSizes(alert)
    return with(LocalDensity.current) {
        collapsedAlertFits(
            maxWidthPx = maxContentWidth.roundToPx(),
            iconPx = Tokens.IconSmall.roundToPx(),
            iconGapPx = Tokens.Snug.roundToPx(),
            detailGapPx = Tokens.Small.roundToPx(),
            titlePx = sizes.titlePx,
            detailPx = sizes.detailPx,
            stackedHeightPx = sizes.stackedHeightPx,
            maxHeightPx = Tokens.Cockpit.PillHeight.roundToPx(),
        )
    }
}

/**
 * Body of the collapsed pill while a transient alert shows: icon and title on the left, one detail
 * (a percentage or a state) on the right. When that does not fit, for example beside a call in the
 * satellite bubble, the detail moves under the title so neither is cut short. If a title is longer
 * than the whole pill, it still ends in an ellipsis and the detail is kept.
 */
@Composable
internal fun RowScope.CollapsedSystemAlertContent(
    alert: CockpitSystemAlert,
    accent: Color,
    maxContentWidth: Dp = Dp.Unspecified,
) {
    val presentation = alert.presentation()
    val titleStyle = MaterialTheme.typography.labelMedium
    val detailStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val arrangement = if (maxContentWidth.isUnspecified) {
        CollapsedAlertArrangement.ONE_LINE
    } else {
        with(density) {
            val titleSize = measurer.measure(presentation.title, titleStyle, maxLines = 1).size
            val detailSize = if (presentation.detail.isEmpty()) {
                null
            } else {
                measurer.measure(presentation.detail, detailStyle, maxLines = 1).size
            }
            collapsedAlertArrangement(
                maxWidthPx = maxContentWidth.roundToPx(),
                iconPx = Tokens.IconSmall.roundToPx(),
                iconGapPx = Tokens.Snug.roundToPx(),
                detailGapPx = Tokens.Small.roundToPx(),
                titlePx = titleSize.width,
                detailPx = detailSize?.width ?: 0,
                stackedHeightPx = titleSize.height + (detailSize?.height ?: 0),
                maxHeightPx = Tokens.Cockpit.PillHeight.roundToPx(),
            )
        }
    }
    val title: @Composable (Modifier) -> Unit = { modifier ->
        Text(
            text = presentation.title,
            style = titleStyle,
            color = CockpitLivePalette.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier.testTag("cockpit-system-alert-title"),
        )
    }
    val detail: @Composable () -> Unit = {
        Text(
            text = presentation.detail,
            style = detailStyle,
            color = accent,
            maxLines = 1,
            modifier = Modifier.testTag("cockpit-system-alert-detail"),
        )
    }
    Row(
        modifier = Modifier
            .weight(1f, fill = false)
            .semantics(mergeDescendants = true) { contentDescription = presentation.description }
            .testTag("cockpit-system-alert"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
    ) {
        if (arrangement != CollapsedAlertArrangement.STACKED_NO_ICON) {
            Icon(
                imageVector = presentation.icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(Tokens.IconSmall),
            )
        }
        if (arrangement == CollapsedAlertArrangement.ONE_LINE) {
            title(Modifier.weight(1f, fill = false))
        } else {
            Column(modifier = Modifier.weight(1f, fill = false)) {
                title(Modifier)
                if (presentation.detail.isNotEmpty()) detail()
            }
        }
    }
    if (arrangement == CollapsedAlertArrangement.ONE_LINE && presentation.detail.isNotEmpty()) {
        Spacer(Modifier.width(Tokens.Small))
        detail()
    }
}
