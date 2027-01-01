package com.drivelift.app.feature.sidepanel

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.drivelift.app.feature.cockpit.hardware.CockpitQuickControlsState
import com.drivelift.app.feature.cockpit.hardware.TorchUiState
import com.drivelift.app.feature.cockpit.overlay.CockpitAccessibilityService
import com.drivelift.app.feature.cockpit.ui.SwitchDeck
import com.drivelift.app.feature.volumebubble.VolumeBubbleWindow
import com.drivelift.app.ui.CockpitLivePalette
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LivingFitText
import com.drivelift.app.ui.LivingPalette
import com.drivelift.app.ui.LivingRuler
import com.drivelift.app.ui.PillPalette
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.livingRamp
import com.drivelift.app.ui.rememberAppHaptics

/** Three subtle ring tints matching the approved Tools page grouping. */
enum class ToolRingTint { CYAN, VIOLET, EMERALD }

/** Stroked safe icon for Vault so Vault and Lock screen never share the same padlock glyph. */
internal val VaultSafeIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "VaultSafe",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(CockpitLivePalette.White),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            // Safe outer rounded square (4..20, radius 3).
            moveTo(7f, 4f)
            lineTo(17f, 4f)
            quadTo(20f, 4f, 20f, 7f)
            lineTo(20f, 17f)
            quadTo(20f, 20f, 17f, 20f)
            lineTo(7f, 20f)
            quadTo(4f, 20f, 4f, 17f)
            lineTo(4f, 7f)
            quadTo(4f, 4f, 7f, 4f)
            close()
            // Center dial ring (radius 3.4 at 12,12).
            moveTo(15.4f, 12f)
            arcTo(3.4f, 3.4f, 0f, isMoreThanHalf = true, isPositiveArc = false, 8.6f, 12f)
            arcTo(3.4f, 3.4f, 0f, isMoreThanHalf = true, isPositiveArc = false, 15.4f, 12f)
            // Dial spoke.
            moveTo(12f, 12f)
            lineTo(14.3f, 12f)
            // Left door hinges.
            moveTo(4f, 8.5f)
            lineTo(5.8f, 8.5f)
            moveTo(4f, 15.5f)
            lineTo(5.8f, 15.5f)
        }
    }.build()
}

/** The 12 tool buttons shown below the 4 shared Cockpit LivingSwitches on the side panel. */
enum class SidePanelTool(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val requiresAccessibility: Boolean,
    val globalAction: Int?,
    val ringTint: ToolRingTint,
) {
    SCREENSHOT(
        id = "screenshot",
        label = "Screenshot",
        icon = Icons.Outlined.Screenshot,
        requiresAccessibility = true,
        globalAction = AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT,
        ringTint = ToolRingTint.CYAN,
    ),
    SPLIT_SCREEN(
        id = "split_screen",
        label = "Split screen",
        icon = Icons.Outlined.Splitscreen,
        requiresAccessibility = true,
        globalAction = AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN,
        ringTint = ToolRingTint.CYAN,
    ),
    LOCK_SCREEN(
        id = "lock_screen",
        label = "Lock screen",
        icon = Icons.Outlined.Lock,
        requiresAccessibility = true,
        globalAction = AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN,
        ringTint = ToolRingTint.CYAN,
    ),
    NOTIFICATIONS(
        id = "notifications",
        label = "Notifications",
        icon = Icons.Outlined.Notifications,
        requiresAccessibility = true,
        globalAction = AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS,
        ringTint = ToolRingTint.CYAN,
    ),
    DESKTOP_DROP(
        id = "desktop_drop",
        label = "Desktop Drop",
        icon = Icons.Outlined.Devices,
        requiresAccessibility = false,
        globalAction = null,
        ringTint = ToolRingTint.VIOLET,
    ),
    VAULT(
        id = "vault",
        label = "Vault",
        icon = VaultSafeIcon,
        requiresAccessibility = false,
        globalAction = null,
        ringTint = ToolRingTint.VIOLET,
    ),
    CLEAN_UP(
        id = "clean_up",
        label = "Clean up",
        icon = Icons.Outlined.CleaningServices,
        requiresAccessibility = false,
        globalAction = null,
        ringTint = ToolRingTint.VIOLET,
    ),
    TRANSFERS(
        id = "transfers",
        label = "Transfers",
        icon = Icons.Outlined.SwapVert,
        requiresAccessibility = false,
        globalAction = null,
        ringTint = ToolRingTint.VIOLET,
    ),
    QUICK_SETTINGS(
        id = "quick_settings",
        label = "Quick settings",
        icon = Icons.Outlined.Tune,
        requiresAccessibility = true,
        globalAction = AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS,
        ringTint = ToolRingTint.EMERALD,
    ),
    WIFI(
        id = "wifi",
        label = "Wi-Fi",
        icon = Icons.Outlined.Wifi,
        requiresAccessibility = false,
        globalAction = null,
        ringTint = ToolRingTint.EMERALD,
    ),
    BATTERY(
        id = "battery",
        label = "Battery",
        icon = Icons.Outlined.BatteryChargingFull,
        requiresAccessibility = false,
        globalAction = null,
        ringTint = ToolRingTint.EMERALD,
    ),
    ALL_SETTINGS(
        id = "all_settings",
        label = "All settings",
        icon = Icons.Outlined.Settings,
        requiresAccessibility = false,
        globalAction = null,
        ringTint = ToolRingTint.EMERALD,
    ),
}

object SidePanelTools {
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Ranks tools matching [query], best match first (exact -> prefix -> word start -> substring). */
    fun searchTools(query: String): List<SidePanelTool> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        return SidePanelTool.entries.mapNotNull { tool ->
            val label = tool.label.lowercase()
            val score = when {
                label == q -> 0
                label.startsWith(q) -> 1
                label.split(' ', '-', '_').any { it.startsWith(q) } -> 2
                label.contains(q) -> 3
                else -> return@mapNotNull null
            }
            score to tool
        }.sortedWith(compareBy({ it.first }, { it.second.ordinal })).map { it.second }
    }

    /**
     * Suppresses the pill immediately and waits until the panel is off screen before invoking
     * [CockpitAccessibilityService.performGlobalToolAction] so neither panel nor pill appears in screenshots.
     */
    fun scheduleGlobalActionAfterClose(
        action: Int,
        delayMs: Long = Tokens.SidePill.TOOL_ACTION_DELAY_MS,
        suppressPillMs: Long = Tokens.SidePill.TOOL_SUPPRESS_MS,
        onComplete: ((Boolean) -> Unit)? = null,
    ) {
        VolumeBubbleWindow.suppressForGlobalAction(suppressPillMs)
        var retries = 0
        val runnable = object : Runnable {
            override fun run() {
                if (SidePanelActivity.isOpen && retries < 12) {
                    retries++
                    mainHandler.postDelayed(this, 60L)
                    return
                }
                val ok = CockpitAccessibilityService.performGlobalToolAction(action)
                onComplete?.invoke(ok)
            }
        }
        mainHandler.postDelayed(runnable, delayMs)
    }
}

/** Callback bundle for the 4 shared Cockpit LivingSwitches reused directly in the side panel. */
data class SidePanelSwitchActions(
    val onTapBluetooth: () -> Unit = {},
    val onCycleRingerMode: () -> Unit = {},
    val onToggleTorch: () -> Unit = {},
    val onTapAndroidAuto: () -> Unit = {},
    val onLongPressAndroidAuto: () -> Unit = {},
)

/** How many items [sidePanelTools] puts on the page: the apps start right after them. */
internal const val SIDE_PANEL_TOOL_ITEMS = 2

/**
 * The top of the side panel's page: Cockpit's four switches, then the twelve tools. The switches are an item of
 * their own, so they stop moving as soon as they are scrolled out of sight.
 */
internal fun LazyListScope.sidePanelTools(
    quickControls: CockpitQuickControlsState,
    torchState: TorchUiState,
    clock: State<Long>,
    opened: () -> Float,
    cols: Int,
    accessibilityRunning: Boolean,
    switchActions: SidePanelSwitchActions,
    onTapTool: (SidePanelTool) -> Unit,
    noticeText: String?,
    onOpenAccessibilitySettings: () -> Unit,
    onDismissNotice: () -> Unit,
    fade: () -> Float,
    iconAlpha: (Int) -> Float,
    onSlotPosition: (Int, Offset) -> Unit,
) {
    item(key = "switches") {
        Column(Modifier.fillMaxWidth().graphicsLayer { alpha = fade() }) {
            SwitchDeck(
                quickControls = quickControls,
                torchState = torchState,
                clock = clock,
                opened = opened,
                onTapBluetooth = switchActions.onTapBluetooth,
                onCycleRingerMode = switchActions.onCycleRingerMode,
                onToggleTorch = switchActions.onToggleTorch,
                onTapAndroidAuto = switchActions.onTapAndroidAuto,
                onLongPressAndroidAuto = switchActions.onLongPressAndroidAuto,
                modifier = Modifier.fillMaxWidth().testTag("side-panel-switch-deck"),
            )
            LivingRuler(
                Modifier.padding(vertical = Tokens.Small),
                shown = { livingRamp(opened(), 0.2f, 0.5f) },
            )
        }
    }
    item(key = "tools") {
        Column(Modifier.fillMaxWidth().graphicsLayer { alpha = fade() }) {
            if (noticeText != null) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = Tokens.Small)
                        .clip(Tokens.SidePill.PopupShape)
                        .background(PillPalette.MenuSurface, Tokens.SidePill.PopupShape)
                        .border(Tokens.Hairline, PillPalette.HighlightEdge.copy(alpha = 0.55f), Tokens.SidePill.PopupShape)
                        .padding(Tokens.Small)
                        .testTag("side-panel-tool-notice"),
                ) {
                    Text(
                        text = noticeText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(top = Tokens.Tiny),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Box(
                            Modifier
                                .heightIn(min = Tokens.TouchTarget)
                                .clip(Tokens.PillShape)
                                .clickable(role = Role.Button, onClick = onDismissNotice)
                                .padding(horizontal = Tokens.Small),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("Close", style = MaterialTheme.typography.labelMedium, color = LivingPalette.Quiet)
                        }
                        Box(
                            Modifier
                                .heightIn(min = Tokens.TouchTarget)
                                .clip(Tokens.PillShape)
                                .clickable(role = Role.Button, onClick = onOpenAccessibilitySettings)
                                .padding(horizontal = Tokens.Small)
                                .testTag("side-panel-tool-open-a11y"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "Open settings",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = GlassPalette.PrimaryCyan,
                            )
                        }
                    }
                }
            }
            ToolGrid(
                tools = SidePanelTool.entries,
                cols = cols.coerceIn(3, 4),
                accessibilityRunning = accessibilityRunning,
                onTapTool = onTapTool,
                iconAlpha = iconAlpha,
                onSlotPosition = onSlotPosition,
            )
        }
    }
}

@Composable
internal fun ToolGrid(
    tools: List<SidePanelTool>,
    cols: Int,
    accessibilityRunning: Boolean,
    onTapTool: (SidePanelTool) -> Unit,
    modifier: Modifier = Modifier,
    iconAlpha: (Int) -> Float = { 1f },
    onSlotPosition: (Int, Offset) -> Unit = { _, _ -> },
) {
    val rows = (tools.size + cols - 1) / cols
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
        for (r in 0 until rows) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                for (c in 0 until cols) {
                    val idx = r * cols + c
                    if (idx < tools.size) {
                        val tool = tools[idx]
                        ToolCell(
                            tool = tool,
                            enabled = !tool.requiresAccessibility || accessibilityRunning,
                            onClick = { onTapTool(tool) },
                            iconAlpha = { iconAlpha(idx) },
                            onCircleCenter = { onSlotPosition(idx, it) },
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
internal fun ToolCell(
    tool: SidePanelTool,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconAlpha: () -> Float = { 1f },
    onCircleCenter: (Offset) -> Unit = {},
) {
    val haptics = rememberAppHaptics()
    Column(
        modifier
            .heightIn(min = Tokens.SidePill.GridCellHeight)
            .clip(Tokens.PanelShape)
            .clickable(role = Role.Button, onClickLabel = tool.label) {
                haptics.tick()
                onClick()
            }
            .graphicsLayer { alpha = (if (enabled) 1f else 0.42f) * iconAlpha() }
            .semantics(mergeDescendants = true) {
                contentDescription = if (enabled) tool.label else "${tool.label}, needs DriveLift Cockpit accessibility service"
            }
            .padding(vertical = Tokens.Tiny, horizontal = Tokens.GridGap)
            .testTag("side-panel-tool-${tool.id}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val ringColor = when (tool.ringTint) {
            ToolRingTint.CYAN -> GlassPalette.PrimaryCyan
            ToolRingTint.VIOLET -> GlassPalette.SecondaryViolet
            ToolRingTint.EMERALD -> GlassPalette.SuccessGreen
        }
        Box(
            Modifier
                .size(Tokens.SidePill.ToolCircle)
                .onGloballyPositioned {
                    onCircleCenter(it.positionInRoot() + Offset(it.size.width / 2f, it.size.height / 2f))
                }
                .clip(CircleShape)
                .background(PillPalette.ChoiceTrack, CircleShape)
                .background(ringColor.copy(alpha = if (enabled) 0.11f else 0.04f), CircleShape)
                .border(
                    Tokens.Hairline,
                    ringColor.copy(alpha = if (enabled) 0.52f else 0.22f),
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = tool.icon,
                contentDescription = null,
                tint = if (enabled) MaterialTheme.colorScheme.onSurface else LivingPalette.Quiet,
                modifier = Modifier.size(Tokens.IconSmall),
            )
        }
        Spacer(Modifier.height(Tokens.Tiny))
        LivingFitText(
            text = tool.label,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else LivingPalette.Quiet,
            modifier = Modifier.fillMaxWidth(),
            align = TextAlign.Center,
        )
    }
}
