package com.drivelift.app.feature.cockpit.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Directions
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.TurnLeft
import androidx.compose.material.icons.outlined.TurnRight
import androidx.compose.material.icons.outlined.UTurnLeft
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.drivelift.app.feature.cockpit.activities.CallState
import com.drivelift.app.feature.cockpit.activities.CockpitDurationFormat
import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.feature.cockpit.activities.CockpitSlotState
import com.drivelift.app.feature.cockpit.activities.MapsTurnDirection
import com.drivelift.app.feature.cockpit.activities.TripDistanceFormat
import com.drivelift.app.feature.cockpit.alerts.CockpitSystemAlert
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import com.drivelift.app.feature.cockpit.hardware.CockpitHaptics
import com.drivelift.app.feature.cockpit.hardware.CockpitNetworkFormat
import com.drivelift.app.feature.cockpit.hardware.CockpitQuickControlsState
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkSnapshot
import com.drivelift.app.feature.cockpit.hardware.TorchUiState
import com.drivelift.app.feature.cockpit.notifications.CallAudioOutput
import com.drivelift.app.feature.cockpit.notifications.CallAudioUiState
import com.drivelift.app.feature.cockpit.notifications.DriveLiftTelemetrySummary
import com.drivelift.app.feature.cockpit.overlay.cockpitSpecularRim
import com.drivelift.app.feature.cockpit.overlay.toWideGamutP3
import com.drivelift.app.ui.CockpitLivePalette
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LightFillCard
import com.drivelift.app.ui.LightFillStatus
import com.drivelift.app.ui.LiquidShape
import com.drivelift.app.ui.LivingFitText
import com.drivelift.app.ui.LivingLiquid
import com.drivelift.app.ui.LivingPalette
import com.drivelift.app.ui.LivingRuler
import com.drivelift.app.ui.LivingValue
import com.drivelift.app.ui.LocalMotionLevel
import com.drivelift.app.ui.LocalReducedMotion
import com.drivelift.app.ui.MotionKit
import com.drivelift.app.ui.MotionLevel
import com.drivelift.app.ui.TABULAR_DIGITS
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.arrives
import com.drivelift.app.ui.destructiveGlowBorder
import com.drivelift.app.ui.glass
import com.drivelift.app.ui.liquidRuns
import com.drivelift.app.ui.livingBody
import com.drivelift.app.ui.livingBorderLight
import com.drivelift.app.ui.livingSlab
import com.drivelift.app.ui.pressSpring
import kotlin.math.pow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Computes the maximum width (in dp) for the collapsed Dynamic Island primary pill so it never
 * collides with system status-bar icons (left clock/notifications or right signal/Wi-Fi/battery),
 * even with positive calibration deltas or a simultaneous satellite bubble.
 */
internal fun computeSafePillMaxWidthDp(
    screenWidthDp: Int,
    widthDeltaDp: Int,
    hasSatelliteBubble: Boolean,
    stretchDp: Int = 0,
): Int {
    val sideMargin = if (screenWidthDp < Tokens.COMPACT_WIDTH_DP) {
        Tokens.Cockpit.StatusBarCompactSideMargin.value.toInt()
    } else {
        Tokens.Cockpit.StatusBarSafeSideMargin.value.toInt()
    }
    val satelliteReserve = if (hasSatelliteBubble) {
        // Reserve both the end satellite touch container + gap AND the symmetric start
        // counterweight + gap so the centred split row stays within safe status-bar margins.
        ((Tokens.TouchTarget + Tokens.Cockpit.SplitGap).value.toInt()) * 2
    } else {
        0
    }
    val minFloor = if (hasSatelliteBubble) {
        (Tokens.Cockpit.PillMinWidth - Tokens.Header - Tokens.Small).value.toInt()
    } else {
        (Tokens.Cockpit.PillMinWidth - Tokens.Header).value.toInt()
    }
    val maxForScreen = (screenWidthDp - (sideMargin * 2) - satelliteReserve).coerceAtLeast(minFloor)
    val stretch = stretchDp.coerceAtLeast(0)
    val hardCap = (Tokens.Cockpit.PillHardMaxWidth.value.toInt() + stretch - satelliteReserve).coerceAtLeast(minFloor)
    val desired = (Tokens.Cockpit.PillMaxWidth.value.toInt() + widthDeltaDp + stretch).coerceAtLeast(minFloor)
    return minOf(desired, maxForScreen, hardCap)
}

/**
 * Returns true when a secondary satellite bubble can be rendered beside the primary pill without
 * squeezing a cutout-split pill below the width required for compact live speeds (preventing
 * right-zone clipping). On devices with a physical cutout where the split budget is too tight,
 * the satellite is suppressed and secondary activities remain accessible via swipe or expansion.
 */
internal fun canShowSatelliteBubble(
    screenWidthDp: Int,
    widthDeltaDp: Int,
    cutoutWidthDp: Int,
    fontScale: Float,
): Boolean {
    val effectiveCutoutDp = (cutoutWidthDp + widthDeltaDp).coerceAtLeast(0)
    if (effectiveCutoutDp <= 0) return true
    val splitPrimaryMaxDp = computeSafePillMaxWidthDp(
        screenWidthDp = screenWidthDp,
        widthDeltaDp = widthDeltaDp,
        hasSatelliteBubble = true,
    ).toFloat()
    val horizontalPaddingDp = (Tokens.Medium * 2).value
    val centerGapDp = IdlePillLayoutMath.computeCenterGapDp(
        measuredCutoutWidthDp = cutoutWidthDp.toFloat(),
        cutoutWidthDeltaDp = widthDeltaDp.toFloat(),
    )
    val minPerZoneDp = IdlePillLayoutMath.stackedSpeedFigureWidthDp(fontScale)
    val minRequiredPrimaryDp = horizontalPaddingDp + centerGapDp + (minPerZoneDp * 2f)
    return splitPrimaryMaxDp >= minRequiredPrimaryDp
}

/**
 * What the collapsed island shows in place of [CockpitSlotState.primary]. Owner request, 19 December
 * 2026 (preview.87): album art and a sound wave hid the signal, battery, speed and transfer figures,
 * so playing media never takes the collapsed island; the analytics stay and media controls open
 * only in the expanded panel, which still shows the media card when it is the focused activity.
 */
internal fun collapsedIslandPrimary(slotState: CockpitSlotState): CockpitLiveActivity =
    if (slotState.primary is CockpitLiveActivity.MediaActivity) {
        CockpitLiveActivity.IdleQuickDockActivity()
    } else {
        slotState.primary
    }

/**
 * The satellite bubble beside the collapsed island. Playing media gets no bubble either, so it never
 * narrows the pill that carries the figures; it stays reachable by swiping or expanding.
 */
internal fun collapsedIslandSecondary(slotState: CockpitSlotState): CockpitLiveActivity? =
    slotState.secondary?.takeUnless { it is CockpitLiveActivity.MediaActivity }

/**
 * Formats a TransferActivity subtitle without duplicating identical status text (prevents
 * `"Ready (Ready)"`).
 */
internal fun formatTransferActivitySubtitle(subtitle: String, speedText: String): String {
    val cleanSub = subtitle.trim()
    val cleanSpeed = speedText.trim()
    return when {
        cleanSub.isEmpty() -> cleanSpeed
        cleanSpeed.isEmpty() -> cleanSub
        cleanSub.equals(cleanSpeed, ignoreCase = true) -> cleanSub
        else -> "$cleanSub ($cleanSpeed)"
    }
}

/**
 * System-wide HDR+ Tactile Glass Dynamic Island UI:
 * - Collapsed Single Pill or Simultaneous 2-Activity Split Pill (Primary Pill + Detached Bubble)
 * - Single-surface Material 3 Expressive spatial spring morph (`Animatable(0f..1f)`) with
 *   width-locked expanded content and continuous swipe-up collapse interpolation
 * - Expanded 5-Control Tactile Glass Quick Deck (Wi-Fi marquee SSID, Monthly Mobile Data,
 *   Bluetooth device count, 3-state Ringer Mode, icon-only Flash -> Liquid-Glass slider + SOS)
 * - Real cached app icons in the quick dock and live activity actions
 */
/** Battery/heat/prayer alerts on the island always keep priority over mirrored Edge Light glow. */
internal fun resolveIslandBorderGlow(
    islandAlertGlow: Color?,
    edgeLightGlow: Color?,
): Color? = islandAlertGlow ?: edgeLightGlow

@Composable
fun DynamicIslandOverlay(
    slotState: CockpitSlotState,
    telemetry: DriveLiftTelemetrySummary,
    torchState: TorchUiState,
    pinnedApps: List<PinnedAppInfo>,
    widthDeltaDp: Int = 0,
    cutoutWidthDp: Int = 0,
    onTapPrimary: (CockpitLiveActivity) -> Unit,
    onTapSecondary: (CockpitLiveActivity) -> Unit,
    onExpand: () -> Unit,
    onCollapse: () -> Unit,
    onCycleNext: () -> Unit,
    onCyclePrevious: () -> Unit,
    onSoftDismiss: (String) -> Unit,
    onRestoreDismissed: () -> Unit,
    onStopDesktopDrop: () -> Unit,
    onOpenDriveLiftCockpit: () -> Unit,
    onToggleInlineReply: (Boolean) -> Unit,
    onSendWhatsAppReply: (notificationKey: String, replyText: String) -> Unit,
    onToggleTorch: () -> Unit,
    onTorchBrightnessChange: (Int) -> Unit,
    onToggleTorchSos: () -> Unit,
    onLaunchPinnedApp: (String) -> Unit,
    modifier: Modifier = Modifier,
    quickControls: CockpitQuickControlsState = CockpitQuickControlsState(),
    onCollapseAnimationFinished: () -> Unit = {},
    onTapWifi: () -> Unit = {},
    onLongPressWifi: () -> Unit = {},
    onTapWifiLocationHint: () -> Unit = {},
    onTapMobileData: () -> Unit = {},
    onLongPressMobileData: () -> Unit = {},
    onTapBluetooth: () -> Unit = {},
    onCycleRingerMode: () -> Unit = {},
    onTapDns: () -> Unit = {},
    onLongPressDns: () -> Unit = {},
    onTapAndroidAuto: () -> Unit = {},
    onLongPressAndroidAuto: () -> Unit = {},
    callAudio: CallAudioUiState = CallAudioUiState(),
    activityActions: CockpitActivityActions = CockpitActivityActions(),
    onTurnOffTorch: () -> Unit = {},
    onOpenBatteryDetails: () -> Unit = {},
    /** False in Cockpit Hub's preview, whose charging alert is simulated: the card shows the alert's figures. */
    chargingCardReadsBattery: Boolean = true,
    /** How far the panel is open, 0 to 1, for the blur and the dark behind it. */
    onMorph: (Float) -> Unit = {},
    /** False when Android can't blur the screen behind the panel right now: its glass is then denser. */
    blursBehind: Boolean = true,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val motionLevel = LocalMotionLevel.current
    // The liquid, the arrivals and the bloom are for a phone that may move as it likes.
    val flows = motionLevel == MotionLevel.FULL && MotionKit.playEntrances
    val openSpec: AnimationSpec<Float> = when (motionLevel) {
        MotionLevel.STILL -> snap()
        MotionLevel.CALM -> tween(Tokens.Living.CALM_MS)
        MotionLevel.FULL -> spring(dampingRatio = Tokens.Living.OPEN_DAMPING, stiffness = Tokens.Living.OPEN_STIFFNESS)
    }
    val closeSpec: AnimationSpec<Float> = when (motionLevel) {
        MotionLevel.STILL -> snap()
        MotionLevel.CALM -> tween(Tokens.Living.CALM_MS)
        MotionLevel.FULL -> tween(Tokens.Living.CLOSE_MS, easing = CubicBezierEasing(0.45f, 0f, 0.25f, 1f))
    }

    // Pre-resolve cached app icon ImageBitmaps so expanding the Island never flickers.
    val cachedAppIcons = remember(pinnedApps) {
        pinnedApps.associate { app ->
            app.packageName to app.iconBitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
        }
    }

    val morphProgress = remember { Animatable(if (slotState.isExpanded) 1f else 0f) }
    var isDraggingCollapse by remember { mutableStateOf(false) }

    // Seconds since the panel began to open. Past the end every part has arrived.
    val opened = remember { Animatable(Tokens.Living.OPEN_SECONDS) }
    // The island's answer when the panel has flowed back into it, and an app growing from its icon.
    val ring = remember { Animatable(1f) }
    val bloom = remember { Animatable(1f) }
    var bloomFrom by remember { mutableStateOf<Pair<ImageBitmap?, Rect>?>(null) }
    val reportMorph by rememberUpdatedState(onMorph)

    LaunchedEffect(slotState.isExpanded) {
        val target = if (slotState.isExpanded) 1f else 0f
        val moves = morphProgress.value != target
        if (moves) {
            if (slotState.isExpanded && flows) {
                opened.snapTo(0f)
                launch { opened.animateTo(Tokens.Living.OPEN_SECONDS, tween(Tokens.Living.OPEN_MS, easing = LinearEasing)) }
            } else {
                opened.snapTo(Tokens.Living.OPEN_SECONDS)
            }
            morphProgress.animateTo(target, animationSpec = if (slotState.isExpanded) openSpec else closeSpec)
        }
        isDraggingCollapse = false
        if (!slotState.isExpanded) {
            onCollapseAnimationFinished()
            if (moves && flows) {
                ring.snapTo(0f)
                ring.animateTo(1f, tween(Tokens.Living.RING_MS))
            }
        }
    }
    LaunchedEffect(Unit) { snapshotFlow { morphProgress.value.coerceIn(0f, 1f) }.collect { reportMorph(it) } }

    // Only the moments between open and closed are read here; every frame between them is read
    // while the panel is measured and drawn, so a frame recomposes nothing.
    val settledCollapsed by remember(slotState.isExpanded) {
        derivedStateOf { !slotState.isExpanded && morphProgress.value <= 0.001f && !isDraggingCollapse }
    }
    val settledExpanded by remember(slotState.isExpanded) {
        derivedStateOf { slotState.isExpanded && morphProgress.value >= 0.999f && !morphProgress.isRunning && !isDraggingCollapse }
    }
    val showsPillFace by remember { derivedStateOf { morphProgress.value < 0.4f } }

    // Plugging in a charger opens the collapsed island into a battery card (owner request,
    // 12 December 2026). It closes with the charging alert, or at once when tapped; the small
    // charging pill then shows for whatever is left of the alert.
    val chargingAlert = slotState.transientAlert as? CockpitSystemAlert.BatteryCharging
    var closedChargingCard by remember { mutableStateOf<CockpitSystemAlert.BatteryCharging?>(null) }

    if (settledCollapsed && chargingAlert != null && chargingAlert != closedChargingCard) {
        val closeCard = { closedChargingCard = chargingAlert }
        val openDetails = {
            closedChargingCard = chargingAlert
            onOpenBatteryDetails()
        }
        if (chargingCardReadsBattery) {
            LiveChargingIslandCard(
                alert = chargingAlert,
                onCollapse = closeCard,
                onOpenDetails = openDetails,
                modifier = modifier,
            )
        } else {
            ChargingIslandCard(
                alert = chargingAlert,
                details = null,
                onCollapse = closeCard,
                onOpenDetails = openDetails,
                modifier = modifier,
            )
        }
        return
    }

    // Tapping the battery chip on the pill opens the same card on demand; a second tap or
    // MANUAL_CHARGING_CARD_MS closes it.
    var batteryCardOpenedAtMs by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(batteryCardOpenedAtMs) {
        if (batteryCardOpenedAtMs != null) {
            delay(Tokens.Cockpit.MANUAL_CHARGING_CARD_MS)
            batteryCardOpenedAtMs = null
        }
    }
    if (settledCollapsed && batteryCardOpenedAtMs != null) {
        val manualAlert = remember { CockpitSystemAlert.BatteryCharging(percent = 0, isFastCharging = false, estimatedFullMinutes = null) }
        val closeCard = { batteryCardOpenedAtMs = null }
        val openDetails = {
            batteryCardOpenedAtMs = null
            onOpenBatteryDetails()
        }
        if (chargingCardReadsBattery) {
            LiveChargingIslandCard(
                alert = manualAlert,
                onCollapse = closeCard,
                onOpenDetails = openDetails,
                modifier = modifier,
            )
        } else {
            ChargingIslandCard(
                alert = manualAlert,
                details = null,
                onCollapse = closeCard,
                onOpenDetails = openDetails,
                modifier = modifier,
            )
        }
        return
    }

    if (settledCollapsed) {
        CollapsedSplitIslandRow(
            slotState = slotState,
            widthDeltaDp = widthDeltaDp,
            cutoutWidthDp = cutoutWidthDp,
            onTapPrimary = { onExpand() },
            onTapSecondary = onTapSecondary,
            onLongPressExpand = onExpand,
            onCycleNext = onCycleNext,
            onCyclePrevious = onCyclePrevious,
            onSwipeUpDismiss = onSoftDismiss,
            modifier = modifier.drawWithContent {
                drawContent()
                val u = ring.value
                if (u < 1f) {
                    val fade = (1f - u) * (1f - u)
                    val outline = islandPillOutline(size, Tokens.Stroke.toPx())
                    drawPath(outline, GlassPalette.PrimaryCyan, 0.30f * fade, Stroke(Tokens.Tiny.toPx() * (2f - u)))
                    drawPath(outline, GlassPalette.PrimaryCyan, fade, Stroke(Tokens.Stroke.toPx()))
                }
            },
            torchOn = torchState.isOn && torchState.available,
            onTurnOffTorch = onTurnOffTorch,
            onOpenBatteryCard = { batteryCardOpenedAtMs = System.currentTimeMillis() },
        )
        return
    }

    val primary = slotState.primary
    val accent = activityAccentPair(primary).first
    val minPillWidth = (Tokens.Cockpit.PillMinWidth + widthDeltaDp.dp)
        .coerceAtLeast(Tokens.Cockpit.PillMinWidth - Tokens.Header)
    // The collapsed face fading out during the morph matches the settled collapsed island, which
    // never shows playing media (owner request, 19 December 2026).
    val collapsedPrimary = collapsedIslandPrimary(slotState)
    val collapsedAccent = if (collapsedPrimary === primary) accent else activityAccentPair(collapsedPrimary).first
    val hasBubble = collapsedIslandSecondary(slotState) != null ||
        (slotState.transientAlert != null && collapsedPrimary !is CockpitLiveActivity.IdleQuickDockActivity)
    val collapsedSurfaceWidth = if (hasBubble) {
        minPillWidth + Tokens.Cockpit.SplitGap + Tokens.Cockpit.BubbleSize
    } else {
        minPillWidth
    }
    val screenWidthDp = LocalConfiguration.current.screenWidthDp.dp
    val maxAvailableWidth = (screenWidthDp - (Tokens.Cockpit.MorphBackdropHorizontalPad * 2))
        .coerceAtLeast(minPillWidth)
    val expandedCardWidth = minOf(Tokens.Living.PanelWidth, maxAvailableWidth)

    var measuredExpandedHeight by remember { mutableStateOf(Tokens.Cockpit.ExpandedDefaultHeight) }
    val slideOffsetPx = with(density) { Tokens.Medium.toPx() }
    val collapseDragRangePx = with(density) { (measuredExpandedHeight * 0.65f).toPx().coerceAtLeast(160f) }
    val clock = rememberIslandTicker(active = flows && !settledExpanded, fps = 60)
    val lamp = if (usesDedicatedCard(primary)) accent else GlassPalette.PrimaryCyan

    // The width leads and the height follows, as liquid does. Past 1 is the spring's own swing.
    fun bodySize(p: Float): DpSize {
        val wide = if (p >= 1f) p else 1f - (1f - p.coerceAtLeast(0f)).pow(1.7f)
        return DpSize(
            lerp(collapsedSurfaceWidth, expandedCardWidth, wide),
            lerp(Tokens.Cockpit.PillHeight, measuredExpandedHeight, p.coerceAtLeast(0f)),
        )
    }

    // Opening follows the clock and everything else follows the panel: 1 is clear glass, 0 liquid.
    fun opening() = opened.value < Tokens.Living.OPEN_SECONDS
    fun clearAt(p: Float): Float = when {
        !flows || !liquidRuns() -> 1f
        opening() -> smooth((opened.value - 0.34f) / 0.36f)
        else -> smooth((p - 0.78f) / 0.20f)
    }
    fun roughAt(p: Float): Float =
        if (opening()) (1f - smooth((opened.value - 0.30f) / 0.42f)) * (opened.value / 0.08f).coerceIn(0f, 1f)
        else smooth((1f - p) / 0.15f) * smooth(p / 0.30f)

    val sizeModifier = if (settledExpanded) {
        Modifier.width(expandedCardWidth)
    } else {
        Modifier.layout { measurable, _ ->
            val size = bodySize(morphProgress.value)
            val placeable = measurable.measure(Constraints.fixed(size.width.roundToPx(), size.height.roundToPx()))
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
    }

    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier = modifier
            .then(sizeModifier)
            .onGloballyPositioned { origin = it.positionInWindow() }
            .livingBorderLight({ if (opening()) (opened.value - 0.12f) / Tokens.Living.BORDER_LIGHT_S else 1f }, Tokens.Living.PanelRadius) {
                Offset(it.width / 2f, 0f)
            }
            .bloomOver(bloomFrom, { bloom.value }, { origin }),
        contentAlignment = Alignment.TopCenter,
    ) {
        if (flows && !settledExpanded) {
            // The island and the panel are one body of liquid while it opens, closes or follows the finger.
            val margin = Tokens.Section
            LivingLiquid(
                Modifier
                    .wrapContentSize(Alignment.TopCenter, unbounded = true)
                    .offset(y = -margin)
                    .size(expandedCardWidth + margin * 2, measuredExpandedHeight * 1.05f + margin * 2),
                clock,
            ) {
                val p = morphProgress.value
                val glass = clearAt(p)
                val m = with(density) { margin.toPx() }
                val size = with(density) { bodySize(p).toSize() }
                val middle = with(density) { expandedCardWidth.toPx() } / 2f + m
                val pill = with(density) { collapsedSurfaceWidth.toPx() to Tokens.Cockpit.PillHeight.toPx() }
                LiquidShape(
                    body = Rect(middle - size.width / 2f, m, middle + size.width / 2f, m + size.height),
                    corner = with(density) { Tokens.Living.PanelRadius.toPx() },
                    island = Rect(middle - pill.first / 2f, m, middle + pill.first / 2f, m + pill.second),
                    rough = roughAt(p),
                    alpha = 1f - glass * glass,
                )
            }
        }
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = clearAt(morphProgress.value) }
                .livingBody(Tokens.Living.PanelShape, if (blursBehind) Tokens.Living.COVER else Tokens.Living.COVER_NO_BLUR, lamp),
        )
        Box(
            modifier = (if (settledExpanded) Modifier.fillMaxWidth() else Modifier.matchParentSize())
                .clip(Tokens.Living.PanelShape)
                .pointerInput(Unit) {
                    detectTapGestures { /* Consume non-button taps so they do not dismiss the backdrop scrim. */ }
                }
                .then(if (settledExpanded && motionLevel != MotionLevel.STILL) Modifier.animateContentSize(tween(Tokens.Living.SWITCH_MS)) else Modifier),
            contentAlignment = Alignment.TopCenter,
        ) {
            if (showsPillFace) {
                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            alpha = (1f - (morphProgress.value / 0.4f)).coerceIn(0f, 1f)
                        },
                ) {
                    CollapsedPillSurfaceContent(
                        primary = collapsedPrimary,
                        primaryAccent = collapsedAccent,
                        cutoutWidthDp = cutoutWidthDp,
                        widthDeltaDp = widthDeltaDp,
                        minContentWidth = (minPillWidth - Tokens.Medium * 2).coerceAtLeast(Tokens.NoInset),
                        maxContentWidth = (collapsedSurfaceWidth - Tokens.Medium * 2).coerceAtLeast(Tokens.NoInset),
                        torchOn = torchState.isOn && torchState.available && slotState.transientAlert == null,
                    )
                }
            }

            Box(
                modifier = Modifier
                    // Always measured at its full size, so the panel knows how tall it is going to be.
                    .wrapContentHeight(Alignment.Top, unbounded = true)
                    .requiredWidth(expandedCardWidth)
                    .onSizeChanged { size ->
                        val measuredDp = with(density) { size.height.toDp() }
                        if (measuredDp > Tokens.Cockpit.PillHeight) {
                            measuredExpandedHeight = measuredDp
                        }
                    }
                    .graphicsLayer {
                        val p = morphProgress.value.coerceIn(0f, 1f)
                        alpha = when {
                            opening() -> 1f
                            flows -> smooth((p - 0.62f) / 0.34f)
                            else -> ((p - 0.14f) / 0.86f).coerceIn(0f, 1f)
                        }
                        translationY = if (opening()) 0f else (1f - p) * -slideOffsetPx
                    },
            ) {
                SwapTransition(
                    key = slotState.primary.id,
                    direction = slotState.swapDirection,
                ) {
                    ExpandedCockpitCardContent(
                        slotState = slotState,
                        telemetry = telemetry,
                        torchState = torchState,
                        quickControls = quickControls,
                        pinnedApps = pinnedApps,
                        cachedAppIcons = cachedAppIcons,
                        callAudio = callAudio,
                        activityActions = activityActions,
                        onCollapse = onCollapse,
                        onCycleNext = onCycleNext,
                        onCyclePrevious = onCyclePrevious,
                        onSoftDismiss = onSoftDismiss,
                        onRestoreDismissed = onRestoreDismissed,
                        onTapActivity = onTapPrimary,
                        onStopDesktopDrop = onStopDesktopDrop,
                        onOpenDriveLiftCockpit = onOpenDriveLiftCockpit,
                        onToggleInlineReply = onToggleInlineReply,
                        onSendWhatsAppReply = onSendWhatsAppReply,
                        onTapWifi = onTapWifi,
                        onLongPressWifi = onLongPressWifi,
                        onTapWifiLocationHint = onTapWifiLocationHint,
                        onTapMobileData = onTapMobileData,
                        onLongPressMobileData = onLongPressMobileData,
                        onTapBluetooth = onTapBluetooth,
                        onCycleRingerMode = onCycleRingerMode,
                        onTapDns = onTapDns,
                        onLongPressDns = onLongPressDns,
                        onTapAndroidAuto = onTapAndroidAuto,
                        onLongPressAndroidAuto = onLongPressAndroidAuto,
                        onToggleTorch = onToggleTorch,
                        onTorchBrightnessChange = onTorchBrightnessChange,
                        onToggleTorchSos = onToggleTorchSos,
                        onLaunchPinnedApp = onLaunchPinnedApp,
                        opened = { opened.value },
                        cutoutWidthDp = cutoutWidthDp,
                        onLaunchPinnedFrom = { app, place ->
                            // The icon grows into the app's first screen while the panel flows back.
                            if (flows) {
                                bloomFrom = cachedAppIcons[app.packageName] to place
                                scope.launch {
                                    bloom.snapTo(0f)
                                    bloom.animateTo(1f, tween(Tokens.Living.BLOOM_MS, easing = LinearEasing))
                                    bloomFrom = null
                                }
                            }
                            onLaunchPinnedApp(app.packageName)
                        },
                        onVerticalDragStart = {
                            isDraggingCollapse = true
                            scope.launch { opened.snapTo(Tokens.Living.OPEN_SECONDS) }
                        },
                        onVerticalDragDelta = { totalDragPx ->
                            val draggedProgress = (1f + (totalDragPx / collapseDragRangePx)).coerceIn(0.18f, 1f)
                            scope.launch { morphProgress.snapTo(draggedProgress) }
                        },
                        onVerticalDragFinish = { shouldCollapse ->
                            isDraggingCollapse = false
                            if (shouldCollapse) {
                                onCollapse()
                            } else {
                                scope.launch { morphProgress.animateTo(1f, animationSpec = openSpec) }
                            }
                        },
                    )
                }
            }
        }
    }
}

private fun smooth(x: Float): Float = x.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

/**
 * An app opening from its icon: a sheet of dark glass that grows from [from] over the whole window
 * and fades out over the app that Android starts beneath it. [progress] runs from 0 to 1.
 */
@Composable
private fun Modifier.bloomOver(from: Pair<ImageBitmap?, Rect>?, progress: () -> Float, origin: () -> Offset): Modifier {
    if (from == null) return this
    val root = LocalView.current.rootView
    return drawWithContent {
        drawContent()
        val u = progress()
        if (u >= 1f) return@drawWithContent
        val (icon, place) = from
        val grown = 1f - (1f - (u / 0.72f).coerceAtMost(1f)).pow(3)
        val fade = 1f - smooth((u - 0.62f) / 0.38f)
        val whole = Rect(0f, 0f, root.width.toFloat(), root.height.toFloat())
        val now = androidx.compose.ui.geometry.lerp(place, whole, grown).translate(-origin())
        val corner = CornerRadius(place.width / 2f + (Tokens.Living.PanelRadius.toPx() - place.width / 2f) * grown)
        drawRoundRect(LivingPalette.Obsidian, now.topLeft, now.size, corner, alpha = fade)
        drawRoundRect(GlassPalette.PrimaryCyan, now.topLeft, now.size, corner, Stroke(Tokens.Stroke.toPx()), 0.6f * fade * (1f - grown * 0.7f))
        val side = place.width * (1f + 0.9f * grown)
        val at = IntOffset((now.center.x - side / 2f).toInt(), (now.center.y - side / 2f).toInt())
        if (icon != null) {
            clipPath(Path().apply { addOval(Rect(Offset(at.x.toFloat(), at.y.toFloat()), Size(side, side))) }) {
                drawImage(icon, dstOffset = at, dstSize = IntSize(side.toInt(), side.toInt()), alpha = fade)
            }
        }
    }
}

@Composable
private fun CollapsedPillSurfaceContent(
    primary: CockpitLiveActivity,
    primaryAccent: Color,
    cutoutWidthDp: Int = 0,
    widthDeltaDp: Int = 0,
    minContentWidth: Dp = Tokens.Cockpit.PillMinWidth - (Tokens.Medium * 2),
    maxContentWidth: Dp = Tokens.Cockpit.PillMaxWidth - (Tokens.Medium * 2),
    torchOn: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(Tokens.Cockpit.PillHeight)
            .padding(horizontal = Tokens.Medium),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        CollapsedPillBody(
            primary = primary,
            accent = primaryAccent,
            cutoutWidthDp = cutoutWidthDp,
            widthDeltaDp = widthDeltaDp,
            minContentWidth = minContentWidth,
            maxContentWidth = maxContentWidth,
            torchOn = torchOn,
        )
    }
}

/**
 * Collapsed pill body for every activity state:
 * - Idle delegates directly to [CollapsedIdleNetworkContent].
 * - Active activities obey the exact same status-pill width cap and symmetric cutout centring as
 *   the idle pill when a physical cutout is present or live traffic is flowing.
 * - Whenever an activity is live AND network traffic >= 1K exists, live speeds take priority in
 *   the right zone over static text such as "LAN ready".
 * - While the torch is on ([torchOn]) the right zone ends with the torch glyph, so every state
 *   uses the zoned layout then.
 */
@Composable
private fun RowScope.CollapsedPillBody(
    primary: CockpitLiveActivity,
    accent: Color,
    cutoutWidthDp: Int = 0,
    widthDeltaDp: Int = 0,
    minContentWidth: Dp = Tokens.Cockpit.PillMinWidth - (Tokens.Medium * 2),
    maxContentWidth: Dp = Tokens.Cockpit.PillMaxWidth - (Tokens.Medium * 2),
    stretchMaxContentWidth: Dp = maxContentWidth,
    torchOn: Boolean = false,
    onTorchSideChanged: (atStart: Boolean) -> Unit = {},
    onOpenBatteryCard: () -> Unit = {},
    batteryNow: IslandBatteryNow? = null,
) {
    val net = rememberIdleNetworkSnapshot()
    // Owner request, 14 December 2026: a download keeps the whole pill for its moving ring, time
    // left, size left and total size, as navigation does, so live speeds never replace them.
    val download = (primary as? CockpitLiveActivity.TransferActivity)?.download
    val preservesActivityRightCluster = primary is CockpitLiveActivity.CallActivity ||
        primary is CockpitLiveActivity.ScreenRecordingActivity ||
        primary is CockpitLiveActivity.MapsNavActivity ||
        primary is CockpitLiveActivity.MediaActivity ||
        download != null
    // The battery chip shows on the idle pill and beside other activities, but never beside a
    // call, screen recording or navigation, which keep the whole pill for themselves. A download
    // keeps the pill too, but still reads the battery so the heat warning shows beside its ring
    // (owner report, 16 December 2026: "No heating warning either").
    val now = if (preservesActivityRightCluster && download == null) null else batteryNow ?: rememberIslandBatteryNow()
    val chipState = now?.chip
    // Owner report, 19 December 2026 on preview.90: the status bar already shows the battery, so
    // beside another activity the collapsed pill shows the battery only as a heat warning.
    val batteryChip = when {
        preservesActivityRightCluster -> null
        primary is CockpitLiveActivity.IdleQuickDockActivity -> chipState
        else -> chipState?.takeIf { it.mode == IslandBatteryChipMode.HEAT_WARNING }
    }
    val downloadHeat = chipState?.takeIf { download != null && it.mode == IslandBatteryChipMode.HEAT_WARNING }
    if (primary is CockpitLiveActivity.IdleQuickDockActivity) {
        CollapsedIdleNetworkContent(
            cutoutWidthDp = cutoutWidthDp,
            widthDeltaDp = widthDeltaDp,
            minContentWidth = minContentWidth,
            maxContentWidth = maxContentWidth,
            stretchMaxContentWidth = stretchMaxContentWidth,
            networkSnapshot = net,
            torchOn = torchOn,
            onTorchSideChanged = onTorchSideChanged,
            batteryChip = batteryChip,
            onBatteryChipTap = onOpenBatteryCard,
            power = now?.power,
        )
        return
    }

    val fontScale = LocalDensity.current.fontScale
    // Live network speeds replace only static text such as "LAN ready". Live call status
    // ("Incoming" / waveform), screen-recording stop box, and navigation ETA/distance always keep
    // their activity right cluster even while VoIP/nav traffic is active.
    val showLiveSpeeds = net.hasActiveTraffic && !preservesActivityRightCluster
    // Pixel 8 Pro report, 12 December 2026: with uploads pending the island shows the transfer pill,
    // which drew only the cloud and the speeds. Wi-Fi arcs and dBm now stay beside the speeds here too.
    val wifiSignal = rememberIslandWifiSignal()
    val wifi = if (preservesActivityRightCluster) {
        null
    } else {
        remember(net.kind, wifiSignal) { IdleWifiIndicatorModel.from(net.kind, wifiSignal) }
    }
    val drawsConnection = showLiveSpeeds && wifi != null
    val useCluster = drawsConnection || batteryChip != null
    val useCutoutZones = cutoutWidthDp > 0 || showLiveSpeeds || torchOn || batteryChip != null ||
        download != null
    val downloadPill = download?.let { DownloadIslandModel.pill(activityCollapsedLabel(primary), it) }

    if (useCutoutZones) {
        val layout = remember(
            cutoutWidthDp,
            widthDeltaDp,
            minContentWidth,
            maxContentWidth,
            showLiveSpeeds,
            net.hasUploadTraffic,
            net.hasDownloadTraffic,
            net.uploadBytesPerSec,
            net.downloadBytesPerSec,
            fontScale,
            torchOn,
            wifi?.figureText,
            drawsConnection,
            batteryChip != null,
            stretchMaxContentWidth,
            downloadPill?.leftText,
            downloadPill?.leftBottomText,
            downloadHeat != null,
            downloadPill?.rightTopText,
            downloadPill?.rightBottomText,
            primary::class,
        ) {
            val base = IdlePillLayoutMath.compute(
                maxContentWidthDp = maxContentWidth.value,
                minContentWidthDp = minContentWidth.value,
                measuredCutoutWidthDp = cutoutWidthDp.toFloat(),
                cutoutWidthDeltaDp = widthDeltaDp.toFloat(),
                hasUploadTraffic = showLiveSpeeds && net.hasUploadTraffic,
                hasDownloadTraffic = showLiveSpeeds && net.hasDownloadTraffic,
                uploadBytesPerSec = if (showLiveSpeeds) net.uploadBytesPerSec else 0L,
                downloadBytesPerSec = if (showLiveSpeeds) net.downloadBytesPerSec else 0L,
                fontScale = fontScale,
                torchSlotDp = if (torchOn) IdlePillLayoutMath.torchControlWidthDp else 0f,
            )
            if (downloadPill != null) {
                // Both sides grow together, so the camera stays centred between them.
                val effectiveCutout = (cutoutWidthDp + widthDeltaDp).coerceAtLeast(0).toFloat()
                IdlePillLayoutMath.ensureLeftRoom(
                    layout = base,
                    needDp = maxOf(
                        DownloadIslandModel.leftNeedDp(downloadPill, fontScale, hot = downloadHeat != null),
                        DownloadIslandModel.rightNeedDp(downloadPill, fontScale),
                    ),
                    maxContentWidthDp = maxOf(stretchMaxContentWidth.value, maxContentWidth.value),
                    symmetric = true,
                    minCenterGapDp = if (effectiveCutout > 0f) {
                        effectiveCutout + (Tokens.Tiny.value * 2f)
                    } else {
                        base.centerGapDp
                    },
                )
            } else if (primary is CockpitLiveActivity.MediaActivity) {
                // Room for the album art and a few words of the title; the sound wave keeps the
                // matching room on the other side of the camera.
                val effectiveCutout = (cutoutWidthDp + widthDeltaDp).coerceAtLeast(0).toFloat()
                IdlePillLayoutMath.ensureLeftRoom(
                    layout = base,
                    needDp = Tokens.Cockpit.IslandMediaArt.value + Tokens.Snug.value +
                        (Tokens.Cockpit.IslandMediaTitleWidth.value * fontScale.coerceAtLeast(0.5f)),
                    maxContentWidthDp = maxOf(stretchMaxContentWidth.value, maxContentWidth.value),
                    symmetric = effectiveCutout > 0f,
                    minCenterGapDp = if (effectiveCutout > 0f) effectiveCutout + (Tokens.Tiny.value * 2f) else base.centerGapDp,
                )
            } else if (!useCluster) {
                base
            } else {
                val effectiveCutout = (cutoutWidthDp + widthDeltaDp).coerceAtLeast(0).toFloat()
                IdlePillLayoutMath.ensureLeftRoom(
                    layout = base,
                    needDp = IslandLeftClusterMath.fullWidthDp(
                        hasActivityIcon = true,
                        figureText = if (drawsConnection) wifi?.figureText else null,
                        hasChip = batteryChip != null,
                        fontScale = fontScale,
                        hasConnection = drawsConnection,
                    ),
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
        val transferLines = if (download != null && downloadPill != null) {
            rememberTransferLines(
                figures = download,
                pill = downloadPill,
                leftRoomDp = layout.leftContentWidthDp,
                rightRoomDp = layout.rightZoneWidthDp - if (layout.torchAtStart) 0f else layout.torchSlotDp,
                isHot = downloadHeat != null,
            )
        } else {
            null
        }
        CollapsedLeftZone(layout = layout) {
            if (download != null && downloadPill != null && transferLines != null) {
                CollapsedDownloadLeft(
                    figures = download,
                    pill = downloadPill,
                    tint = accent,
                    lines = transferLines,
                    heat = downloadHeat,
                )
            } else if (useCluster) {
                IslandLeftCluster(
                    roomDp = layout.leftContentWidthDp,
                    net = net,
                    wifi = if (drawsConnection) wifi else null,
                    chip = batteryChip,
                    onChipTap = onOpenBatteryCard,
                    activityIcon = {
                        Icon(
                            imageVector = activityIcon(primary),
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier
                                .size(Tokens.IconSmall)
                                .testTag("cockpit-pill-activity-icon"),
                        )
                    },
                    showConnection = drawsConnection,
                )
            } else {
                CollapsedActivityLeftCluster(
                    primary = primary,
                    accent = accent,
                    showLabel = layout.showConnectionLabel,
                )
            }
        }

        Spacer(
            modifier = Modifier
                .width(layout.centerGapDp.dp)
                .height(Tokens.IconSmall)
                .testTag("cockpit-pill-cutout-gap"),
        )

        CollapsedRightZone(layout = layout) {
            if (download != null && downloadPill != null && transferLines != null) {
                CollapsedDownloadRight(figures = download, pill = downloadPill, tint = accent, lines = transferLines)
            } else if (showLiveSpeeds) {
                CollapsedLiveSpeedCluster(net = net, layout = layout)
            } else {
                CollapsedActivityRightCluster(primary = primary, accent = accent)
            }
        }
        return
    }

    when (primary) {
        is CockpitLiveActivity.CallActivity -> CollapsedCallContent(primary)
        is CockpitLiveActivity.ScreenRecordingActivity -> CollapsedRecordingContent(primary)
        is CockpitLiveActivity.MapsNavActivity -> CollapsedNavigationContent(primary, accent)
        is CockpitLiveActivity.MediaActivity -> {
            Row(
                modifier = Modifier.weight(1f, fill = false),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
            ) {
                IslandMediaArt(media = primary, size = Tokens.Cockpit.IslandMediaArt, accent = accent)
                Text(
                    text = primary.title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(Tokens.Small))
            IslandSoundBars(playing = primary.isPlaying)
        }
        else -> {
            Row(
                modifier = Modifier.weight(1f, fill = false),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
            ) {
                Icon(
                    imageVector = activityIcon(primary),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(Tokens.IconSmall),
                )
                Text(
                    text = activityCollapsedLabel(primary),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(Tokens.Small))
            Text(
                text = activityCollapsedMetric(primary),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CollapsedActivityLeftCluster(
    primary: CockpitLiveActivity,
    accent: Color,
    showLabel: Boolean,
) {
    when (primary) {
        is CockpitLiveActivity.CallActivity -> {
            val ringing = primary.state == CallState.INCOMING
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Call,
                    contentDescription = null,
                    tint = if (ringing) CockpitLivePalette.Answer else CockpitLivePalette.Emerald,
                    modifier = Modifier.size(Tokens.IconSmall),
                )
                if (showLabel) {
                    if (ringing) {
                        Text(
                            text = primary.callerName,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        val now by rememberTickingNowMs()
                        Text(
                            text = CockpitDurationFormat.clock(now - primary.startedAtMs),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            modifier = Modifier.testTag("cockpit-call-timer"),
                        )
                    }
                }
            }
        }
        is CockpitLiveActivity.ScreenRecordingActivity -> {
            val now by rememberTickingNowMs()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
            ) {
                PulsingDot(color = CockpitLivePalette.Recording)
                if (showLabel) {
                    Text(
                        text = CockpitDurationFormat.clock(now - primary.startedAtMs),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = CockpitLivePalette.Recording,
                        maxLines = 1,
                        modifier = Modifier.testTag("cockpit-recording-timer"),
                    )
                }
            }
        }
        is CockpitLiveActivity.MapsNavActivity -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
            ) {
                Icon(
                    imageVector = navManeuverIcon(primary.turnDirection),
                    contentDescription = "Next maneuver",
                    tint = accent,
                    modifier = Modifier.size(Tokens.IconSmall),
                )
                if (showLabel) {
                    Text(
                        text = primary.distanceText.ifEmpty { primary.etaText },
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = CockpitLivePalette.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("cockpit-nav-distance"),
                    )
                }
            }
        }
        is CockpitLiveActivity.MediaActivity -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
                modifier = Modifier.semantics(mergeDescendants = true) {
                    contentDescription = listOf(primary.title, primary.artist).filter { it.isNotBlank() }.joinToString(", ")
                },
            ) {
                IslandMediaArt(media = primary, size = Tokens.Cockpit.IslandMediaArt, accent = accent)
                if (showLabel) {
                    Text(
                        text = primary.title,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("cockpit-media-title"),
                    )
                }
            }
        }
        else -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
            ) {
                Icon(
                    imageVector = activityIcon(primary),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(Tokens.IconSmall),
                )
                if (showLabel) {
                    Text(
                        text = activityCollapsedLabel(primary),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun CollapsedActivityRightCluster(
    primary: CockpitLiveActivity,
    accent: Color,
) {
    when (primary) {
        is CockpitLiveActivity.CallActivity -> {
            if (primary.state == CallState.INCOMING) {
                Text(
                    text = "Incoming",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = CockpitLivePalette.Answer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                VoiceWaveform(modifier = Modifier.testTag("cockpit-call-waveform"))
            }
        }
        is CockpitLiveActivity.ScreenRecordingActivity -> {
            Box(
                modifier = Modifier
                    .size(Tokens.Cockpit.RecordingStopBox)
                    .clip(RoundedCornerShape(Tokens.Tiny))
                    .background(CockpitLivePalette.Recording)
                    .semantics { contentDescription = "Screen recording in progress" },
            )
        }
        is CockpitLiveActivity.MediaActivity -> IslandSoundBars(playing = primary.isPlaying)
        is CockpitLiveActivity.MapsNavActivity -> {
            Text(
                text = primary.etaText.ifEmpty { primary.distanceText },
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = CockpitLivePalette.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        else -> {
            Text(
                text = activityCollapsedMetric(primary),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CollapsedSplitIslandRow(
    slotState: CockpitSlotState,
    widthDeltaDp: Int,
    onTapPrimary: (CockpitLiveActivity) -> Unit,
    onTapSecondary: (CockpitLiveActivity) -> Unit,
    onLongPressExpand: () -> Unit,
    onCycleNext: () -> Unit,
    onCyclePrevious: () -> Unit,
    modifier: Modifier = Modifier,
    onSwipeUpDismiss: (String) -> Unit = {},
    cutoutWidthDp: Int = 0,
    torchOn: Boolean = false,
    onTurnOffTorch: () -> Unit = {},
    onOpenBatteryCard: () -> Unit = {},
) {
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Playing media keeps out of the collapsed island (owner request, 19 December 2026).
    val primary = collapsedIslandPrimary(slotState)
    val secondary = collapsedIslandSecondary(slotState)
    // A transient system alert takes the pill for a few seconds. The activity underneath keeps its
    // place in the queue and returns, or shows as the satellite bubble while the alert is up.
    val alert = slotState.transientAlert
    val (activityAccent, secondaryAccent) = if (alert != null) {
        systemAlertAccentPair(alert.accent)
    } else {
        activityAccentPair(primary)
    }
    // A transfer's colour follows its state (owner request, 19 December 2026).
    val transferTone = (primary as? CockpitLiveActivity.TransferActivity)?.download
        ?.takeIf { alert == null }
        ?.let(DownloadIslandModel::tone)
    val primaryAccent = transferTone?.let(::transferToneColor) ?: activityAccent
    val bubbleActivity = if (alert != null && primary !is CockpitLiveActivity.IdleQuickDockActivity) {
        primary
    } else {
        secondary
    }
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val fontScale = LocalDensity.current.fontScale
    // While an alert shows, the satellite bubble steps aside if the alert would otherwise be cut
    // short beside it (large text); the activity returns to the bubble when the alert ends.
    val alertFitsBesideSatellite = alert == null || collapsedAlertFitsIn(
        alert = alert,
        maxContentWidth = computeSafePillMaxWidthDp(
            screenWidthDp = screenWidthDp,
            widthDeltaDp = widthDeltaDp,
            hasSatelliteBubble = true,
        ).dp - Tokens.Row * 2,
    )
    val showSatellite = bubbleActivity != null && alertFitsBesideSatellite && canShowSatelliteBubble(
        screenWidthDp = screenWidthDp,
        widthDeltaDp = widthDeltaDp,
        cutoutWidthDp = cutoutWidthDp,
        fontScale = fontScale,
    )
    val maxPillWidth = computeSafePillMaxWidthDp(
        screenWidthDp = screenWidthDp,
        widthDeltaDp = widthDeltaDp,
        hasSatelliteBubble = showSatellite,
    ).dp
    // The idle pill may grow past its usual cap, still clear of the status-bar icons, so the Wi-Fi
    // arcs and dBm figure stay beside the live speeds. It only takes that room when it needs it.
    // Other activities with live speeds (for example pending transfers) stretch the same way, so
    // their Wi-Fi arcs and battery chip keep their place; calls, recording and navigation do not.
    // Owner report, 19 December 2026: while the phone records its screen, the stretched pill covered
    // the recorder's timer in the status bar, so no pill stretches while a recording runs.
    val recording = slotState.visibleQueue.any { it is CockpitLiveActivity.ScreenRecordingActivity }
    val idleStretches = alert == null &&
        !recording &&
        primary !is CockpitLiveActivity.CallActivity &&
        primary !is CockpitLiveActivity.ScreenRecordingActivity &&
        primary !is CockpitLiveActivity.MapsNavActivity
    val stretchedPillWidth = if (idleStretches) {
        computeSafePillMaxWidthDp(
            screenWidthDp = screenWidthDp,
            widthDeltaDp = widthDeltaDp,
            hasSatelliteBubble = showSatellite,
            stretchDp = Tokens.Cockpit.IdleWifiStretch.value.toInt(),
        ).dp
    } else {
        maxPillWidth
    }
    val minFloorWidth = minOf(Tokens.Cockpit.PillMinWidth - Tokens.Header, maxPillWidth)
    val minPillWidth = (Tokens.Cockpit.PillMinWidth + widthDeltaDp.dp)
        .coerceIn(minFloorWidth, maxPillWidth)
    // Navigation and alert pills use a slightly tighter side padding so their text fits the safe width.
    val clearsStatusIcons = alert != null || primary is CockpitLiveActivity.MapsNavActivity
    val pillPadding = if (clearsStatusIcons) Tokens.Row else Tokens.Medium
    val canSwap = slotState.pageCount > 1 && alert == null
    // A transient alert takes the whole pill, so the torch glyph and its tap target step aside
    // until it ends.
    val showTorch = torchOn && alert == null
    // The torch glyph normally ends the pill; on a very wide cutout calibration it opens it
    // instead (see IdlePillZoneLayout.torchAtStart), and the tap target follows it.
    var torchAtStart by remember { mutableStateOf(false) }
    val canSwipeUpDismiss = primary is CockpitLiveActivity.WhatsAppAlertActivity && alert == null
    val dragOffset = remember { Animatable(0f) }
    val reducedMotion = LocalReducedMotion.current
    val density = LocalDensity.current

    // One battery reading for the pill, shared by its battery side and its alert glow.
    val readsBattery = alert == null &&
        primary !is CockpitLiveActivity.CallActivity &&
        primary !is CockpitLiveActivity.ScreenRecordingActivity &&
        primary !is CockpitLiveActivity.MapsNavActivity &&
        primary !is CockpitLiveActivity.MediaActivity
    val batteryNow = if (readsBattery) rememberIslandBatteryNow() else null
    val power = batteryNow?.power
    // Alerts (owner request, 18 December 2026): red for heat over 40 °C, amber for low battery,
    // green in the last 10 minutes before a prayer. When no island alert is active, mirror the
    // live Edge Light colour onto the island border using the same islandAlertGlow modifier.
    val alertGlow = when {
        power == null -> null
        power.mode == IslandPowerMode.HEAT -> GlassPalette.DestructiveRed
        power.mode == IslandPowerMode.LOW -> GlassPalette.HudAmber
        power.readout?.kind == IslandReadout.Kind.PRAYER -> CockpitLivePalette.Emerald
        else -> null
    }
    // Only the lit colour is collected (not every animation frame), so the island recomposes once
    // when the edge light starts, changes colour or stops.
    val edgeLightGlow = remember(context) {
        runCatching {
            com.drivelift.app.Graph.get(context).cockpit.edgeLightController.state
                .map { s -> s.color.takeIf { s.active && s.phase != com.drivelift.app.feature.edgelight.EdgeLightPhase.IDLE } }
                .distinctUntilChanged()
        }.getOrNull()
    }?.collectAsState(initial = null)?.value
    val effectiveAlertGlow = resolveIslandBorderGlow(
        islandAlertGlow = alertGlow,
        edgeLightGlow = edgeLightGlow,
    )
    // The download's progress traces the pill's edge.
    val downloadFigures = (primary as? CockpitLiveActivity.TransferActivity)?.download?.takeIf { alert == null }
    val ringFraction = downloadFigures?.fraction ?: (primary as? CockpitLiveActivity.TransferActivity)
        ?.takeIf { alert == null && !it.isDesktopDrop }?.progressFraction
    val ringRunning = downloadFigures != null
    // The pill pops with a spring when what it shows changes kind: plugging in, a download or
    // a call starting, an alert arriving.
    val popKey = listOf(
        alert?.let { it::class },
        primary::class,
        (primary as? CockpitLiveActivity.CallActivity)?.state,
        power?.isCharging,
        power?.mode == IslandPowerMode.HEAT,
    )

    Row(
        modifier = modifier
            .testTag("cockpit-collapsed-row")
            .cockpitAxisLockedSwipe(
                key = primary.id,
                enableHorizontal = canSwap,
                enableVertical = canSwipeUpDismiss,
                verticalThresholdPx = Tokens.Cockpit.COLLAPSED_SWIPE_DISMISS_PX,
                onSwipeNext = {
                    if (canSwap) {
                        CockpitHaptics.performTick(context)
                        onCycleNext()
                    }
                },
                onSwipePrevious = {
                    if (canSwap) {
                        CockpitHaptics.performTick(context)
                        onCyclePrevious()
                    }
                },
                onHorizontalDrag = { total ->
                    if (canSwap) scope.launch { dragOffset.snapTo(total * Tokens.Cockpit.SWAP_DRAG_DAMPING) }
                },
                onHorizontalEnd = { scope.launch { dragOffset.animateTo(0f, spring()) } },
                onVerticalEnd = { shouldDismiss ->
                    if (shouldDismiss && canSwipeUpDismiss) {
                        CockpitHaptics.performTick(context)
                        onSwipeUpDismiss(primary.id)
                    }
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Cockpit.SplitGap),
    ) {
        // Symmetric counterweight when a satellite bubble is visible so the primary pill remains
        // strictly centred on the camera punch-hole cutout rather than shifting left.
        if (showSatellite) {
            Spacer(
                modifier = Modifier
                    .width(Tokens.TouchTarget)
                    .height(Tokens.Cockpit.PillHeight),
            )
        }

        // Primary Pill centered strictly on WindowInsets.displayCutout with zero hardcoded top offset.
        // Outer hit box meets >= 52 dp height below the cutout to clear Pixel status-bar dead zones.
        val minContentWidth = (minPillWidth - pillPadding * 2).coerceAtLeast(Tokens.NoInset)
        val maxContentWidth = (maxPillWidth - pillPadding * 2).coerceAtLeast(Tokens.NoInset)
        val stretchedContentWidth = (stretchedPillWidth - pillPadding * 2).coerceAtLeast(maxContentWidth)
        // While the torch is on, the end of the pill is a separate tap target that turns it off;
        // the rest of the pill still expands the island as before.
        Box {
            Box(
                modifier = Modifier
                    .defaultMinSize(minHeight = Tokens.Cockpit.PillTouchTargetHeight)
                    .combinedClickable(
                        // A tap opens the focused activity, so playing media's controls are one
                        // tap away even though the collapsed island shows the figures.
                        onClickLabel = "Expand ${activityTitle(slotState.primary)}",
                        onLongClickLabel = "Expand DriveLift Cockpit",
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onTapPrimary(slotState.primary)
                        },
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongPressExpand()
                        },
                    )
                    .padding(bottom = Tokens.Small)
                    .testTag("cockpit-primary-pill"),
                contentAlignment = Alignment.TopCenter,
            ) {
                Row(
                    modifier = Modifier
                        .islandMorphPop(popKey)
                        .widthIn(min = minPillWidth, max = stretchedPillWidth)
                        .height(Tokens.Cockpit.PillHeight)
                        .clip(Tokens.PillShape)
                        .background(CockpitLivePalette.Oled)
                        .cockpitSpecularRim(
                            shape = Tokens.PillShape,
                            primaryAccent = primaryAccent,
                            secondaryAccent = secondaryAccent,
                            intensity = if (primary is CockpitLiveActivity.IdleQuickDockActivity) 0.55f else 1.0f,
                            animateOnActive = primary !is CockpitLiveActivity.IdleQuickDockActivity,
                            restartKey = primary::class,
                        )
                        .islandAlertGlow(color = effectiveAlertGlow, strokeWidthPx = with(density) { Tokens.Cockpit.AlertGlowStroke.toPx() })
                        .lightFillIslandEdge(
                            fraction = ringFraction,
                            running = ringRunning,
                            color = primaryAccent,
                            strokeWidthPx = with(density) { Tokens.Cockpit.ProgressRingStroke.toPx() },
                            tone = transferTone,
                        )
                        // Placed inside the shape and fill, so the pill itself springs wider or
                        // narrower when its content changes, not only what is in it.
                        .then(
                            if (reducedMotion) {
                                Modifier
                            } else {
                                Modifier.animateContentSize(
                                    animationSpec = spring(
                                        dampingRatio = Tokens.Cockpit.PILL_MORPH_DAMPING,
                                        stiffness = Tokens.Cockpit.PILL_MORPH_STIFFNESS,
                                    ),
                                )
                            },
                        )
                        .padding(horizontal = pillPadding),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SwapTransition(
                        key = alert?.id ?: primary.id,
                        direction = slotState.swapDirection,
                        modifier = Modifier.graphicsLayer { translationX = dragOffset.value },
                    ) {
                        Row(
                            modifier = Modifier.widthIn(min = minContentWidth, max = stretchedContentWidth),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            if (alert != null) {
                                CollapsedSystemAlertContent(
                                    alert = alert,
                                    accent = primaryAccent,
                                    maxContentWidth = maxContentWidth,
                                )
                            } else {
                                CollapsedPillBody(
                                    primary = primary,
                                    accent = primaryAccent,
                                    cutoutWidthDp = cutoutWidthDp,
                                    widthDeltaDp = widthDeltaDp,
                                    minContentWidth = minContentWidth,
                                    maxContentWidth = maxContentWidth,
                                    stretchMaxContentWidth = stretchedContentWidth,
                                    torchOn = showTorch,
                                    onTorchSideChanged = { torchAtStart = it },
                                    onOpenBatteryCard = onOpenBatteryCard,
                                    batteryNow = batteryNow,
                                )
                            }
                        }
                    }
                }
            }
            if (showTorch) {
                Box(
                    modifier = Modifier
                        .align(if (torchAtStart) Alignment.TopStart else Alignment.TopEnd)
                        .size(width = Tokens.TouchTarget, height = Tokens.Cockpit.PillTouchTargetHeight)
                        .clickable(
                            onClickLabel = "Turn torch off",
                            role = Role.Button,
                            onClick = onTurnOffTorch,
                        )
                        .semantics { contentDescription = "Torch is on. Turn torch off" }
                        .testTag("cockpit-collapsed-torch-off"),
                )
            }
        }

        // Satellite bubble for simultaneous activities: tap swaps it into the primary slot.
        if (showSatellite && bubbleActivity != null) {
            val (bubblePrimary, bubbleSecondary) = activityAccentPair(bubbleActivity)
            Box(
                modifier = Modifier
                    .defaultMinSize(
                        minWidth = Tokens.TouchTarget,
                        minHeight = Tokens.Cockpit.PillTouchTargetHeight,
                    )
                    .combinedClickable(
                        onClickLabel = if (alert != null) {
                            "Expand ${activityTitle(bubbleActivity)}"
                        } else {
                            "Switch to ${activityTitle(bubbleActivity)}"
                        },
                        onLongClickLabel = "Expand DriveLift Cockpit",
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (alert != null) onTapPrimary(primary) else onTapSecondary(bubbleActivity)
                        },
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongPressExpand()
                        },
                    )
                    .padding(bottom = Tokens.Small)
                    .testTag("cockpit-secondary-bubble"),
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(
                    modifier = Modifier
                        .size(Tokens.Cockpit.BubbleSize)
                        .clip(CircleShape)
                        .background(CockpitLivePalette.Oled)
                        .cockpitSpecularRim(
                            shape = CircleShape,
                            primaryAccent = bubblePrimary,
                            secondaryAccent = bubbleSecondary,
                            intensity = 0.95f,
                            animateOnActive = true,
                            restartKey = bubbleActivity::class,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = activityIcon(bubbleActivity),
                        contentDescription = activityTitle(bubbleActivity),
                        tint = bubblePrimary,
                        modifier = Modifier.size(Tokens.IconSmall),
                    )
                }
            }
        }
    }
}

/**
 * Standalone Expanded Cockpit Card composable kept for direct Roborazzi snapshot verification and
 * shared internal layout with [DynamicIslandOverlay].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExpandedCockpitCard(
    slotState: CockpitSlotState,
    telemetry: DriveLiftTelemetrySummary,
    torchState: TorchUiState,
    pinnedApps: List<PinnedAppInfo>,
    onCollapse: () -> Unit,
    onCycleNext: () -> Unit,
    onCyclePrevious: () -> Unit,
    onSoftDismiss: (String) -> Unit,
    onRestoreDismissed: () -> Unit,
    onTapActivity: (CockpitLiveActivity) -> Unit,
    onStopDesktopDrop: () -> Unit,
    onOpenDriveLiftCockpit: () -> Unit,
    onToggleInlineReply: (Boolean) -> Unit,
    onSendWhatsAppReply: (notificationKey: String, replyText: String) -> Unit,
    onToggleTorch: () -> Unit,
    onTorchBrightnessChange: (Int) -> Unit,
    onToggleTorchSos: () -> Unit,
    onLaunchPinnedApp: (String) -> Unit,
    modifier: Modifier = Modifier,
    quickControls: CockpitQuickControlsState = CockpitQuickControlsState(),
    onTapWifi: () -> Unit = {},
    onLongPressWifi: () -> Unit = {},
    onTapWifiLocationHint: () -> Unit = {},
    onTapMobileData: () -> Unit = {},
    onLongPressMobileData: () -> Unit = {},
    onTapBluetooth: () -> Unit = {},
    onCycleRingerMode: () -> Unit = {},
    onTapDns: () -> Unit = {},
    onLongPressDns: () -> Unit = {},
    onTapAndroidAuto: () -> Unit = {},
    onLongPressAndroidAuto: () -> Unit = {},
    callAudio: CallAudioUiState = CallAudioUiState(),
    activityActions: CockpitActivityActions = CockpitActivityActions(),
) {
    val primary = slotState.primary
    val cachedAppIcons = remember(pinnedApps) {
        pinnedApps.associate { app ->
            app.packageName to app.iconBitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
        }
    }

    Box(
        modifier = modifier
            .widthIn(max = Tokens.Living.PanelWidth)
            .fillMaxWidth()
            .clip(Tokens.Living.PanelShape)
            .livingBody(
                Tokens.Living.PanelShape,
                Tokens.Living.COVER,
                if (usesDedicatedCard(primary)) activityAccentPair(primary).first else GlassPalette.PrimaryCyan,
            ),
    ) {
        ExpandedCockpitCardContent(
            slotState = slotState,
            telemetry = telemetry,
            torchState = torchState,
            quickControls = quickControls,
            pinnedApps = pinnedApps,
            cachedAppIcons = cachedAppIcons,
            callAudio = callAudio,
            activityActions = activityActions,
            onCollapse = onCollapse,
            onCycleNext = onCycleNext,
            onCyclePrevious = onCyclePrevious,
            onSoftDismiss = onSoftDismiss,
            onRestoreDismissed = onRestoreDismissed,
            onTapActivity = onTapActivity,
            onStopDesktopDrop = onStopDesktopDrop,
            onOpenDriveLiftCockpit = onOpenDriveLiftCockpit,
            onToggleInlineReply = onToggleInlineReply,
            onSendWhatsAppReply = onSendWhatsAppReply,
            onTapWifi = onTapWifi,
            onLongPressWifi = onLongPressWifi,
            onTapWifiLocationHint = onTapWifiLocationHint,
            onTapMobileData = onTapMobileData,
            onLongPressMobileData = onLongPressMobileData,
            onTapBluetooth = onTapBluetooth,
            onCycleRingerMode = onCycleRingerMode,
            onTapDns = onTapDns,
            onLongPressDns = onLongPressDns,
            onTapAndroidAuto = onTapAndroidAuto,
            onLongPressAndroidAuto = onLongPressAndroidAuto,
            onToggleTorch = onToggleTorch,
            onTorchBrightnessChange = onTorchBrightnessChange,
            onToggleTorchSos = onToggleTorchSos,
            onLaunchPinnedApp = onLaunchPinnedApp,
            onVerticalDragStart = {},
            onVerticalDragDelta = {},
            onVerticalDragFinish = { shouldCollapse -> if (shouldCollapse) onCollapse() },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun ExpandedCockpitCardContent(
    slotState: CockpitSlotState,
    telemetry: DriveLiftTelemetrySummary,
    torchState: TorchUiState,
    quickControls: CockpitQuickControlsState,
    pinnedApps: List<PinnedAppInfo>,
    cachedAppIcons: Map<String, ImageBitmap?>,
    callAudio: CallAudioUiState,
    activityActions: CockpitActivityActions,
    onCollapse: () -> Unit,
    onCycleNext: () -> Unit,
    onCyclePrevious: () -> Unit,
    onSoftDismiss: (String) -> Unit,
    onRestoreDismissed: () -> Unit,
    onTapActivity: (CockpitLiveActivity) -> Unit,
    onStopDesktopDrop: () -> Unit,
    onOpenDriveLiftCockpit: () -> Unit,
    onToggleInlineReply: (Boolean) -> Unit,
    onSendWhatsAppReply: (notificationKey: String, replyText: String) -> Unit,
    onTapWifi: () -> Unit,
    onLongPressWifi: () -> Unit,
    onTapWifiLocationHint: () -> Unit,
    onTapMobileData: () -> Unit,
    onLongPressMobileData: () -> Unit,
    onTapBluetooth: () -> Unit,
    onCycleRingerMode: () -> Unit,
    onTapDns: () -> Unit,
    onLongPressDns: () -> Unit,
    onTapAndroidAuto: () -> Unit = {},
    onLongPressAndroidAuto: () -> Unit = {},
    onToggleTorch: () -> Unit,
    onTorchBrightnessChange: (Int) -> Unit,
    onToggleTorchSos: () -> Unit,
    onLaunchPinnedApp: (String) -> Unit,
    onVerticalDragStart: () -> Unit,
    onVerticalDragDelta: (Float) -> Unit,
    onVerticalDragFinish: (Boolean) -> Unit,
    /** Seconds since the panel began to open; past the last arrival it stands still. */
    opened: () -> Float = { Tokens.Living.OPEN_SECONDS },
    cutoutWidthDp: Int = 0,
    onLaunchPinnedFrom: (PinnedAppInfo, Rect) -> Unit = { app, _ -> onLaunchPinnedApp(app.packageName) },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val largeFontStack = LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE
    val maxCardHeight = (LocalConfiguration.current.screenHeightDp.dp - Tokens.Section)
        .coerceAtLeast(Tokens.Cockpit.ExpandedDefaultHeight)
    val primary = slotState.primary
    val accent = if (primary is CockpitLiveActivity.IdleQuickDockActivity) GlassPalette.PrimaryCyan else activityAccentPair(primary).first
    var replyDraft by rememberSaveable(primary.id) { mutableStateOf("") }
    val canSwap = slotState.pageCount > 1
    val dragOffset = remember { Animatable(0f) }

    // One axis-locked detector on Initial pass: sideways swaps before child clickables, upward collapses
    // (and dismisses transient chat alerts), never both.
    val swipeModifier = Modifier.cockpitAxisLockedSwipe(
        key = primary.id,
        enableHorizontal = canSwap,
        enableVertical = true,
        onSwipeNext = {
            if (canSwap) {
                CockpitHaptics.performTick(context)
                onCycleNext()
            }
        },
        onSwipePrevious = {
            if (canSwap) {
                CockpitHaptics.performTick(context)
                onCyclePrevious()
            }
        },
        onHorizontalDrag = { total ->
            if (canSwap) scope.launch { dragOffset.snapTo(total * Tokens.Cockpit.SWAP_DRAG_DAMPING) }
        },
        onHorizontalEnd = { scope.launch { dragOffset.animateTo(0f, spring()) } },
        onVerticalStart = onVerticalDragStart,
        onVerticalDrag = onVerticalDragDelta,
        onVerticalEnd = { shouldCollapse ->
            if (shouldCollapse) {
                CockpitHaptics.performTick(context)
                if (primary is CockpitLiveActivity.WhatsAppAlertActivity) {
                    onSoftDismiss(primary.id)
                }
            }
            onVerticalDragFinish(shouldCollapse)
        },
    )
    val dragLayerModifier = Modifier.graphicsLayer { translationX = dragOffset.value }

    if (usesDedicatedCard(primary)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxCardHeight)
                .then(swipeModifier)
                .then(dragLayerModifier)
                .padding(horizontal = Tokens.Gutter, vertical = Tokens.RowLoose)
                // Nothing stands under the camera.
                .padding(top = if (cutoutWidthDp > 0) Tokens.Edge else Tokens.NoInset)
                .testTag("cockpit-expanded-card"),
        ) {
            // A call, screen recording or navigation keeps its whole collapsed pill, so the heat
            // warning has to show here when the island opens (same shared tracker as the chip).
            rememberIslandBatteryChip()
                ?.takeIf { it.mode == IslandBatteryChipMode.HEAT_WARNING }
                ?.let {
                    IslandHeatWarningBanner(state = it)
                    Spacer(Modifier.height(Tokens.Medium))
                }
            DedicatedActivityCard(
                slotState = slotState,
                callAudio = callAudio,
                actions = activityActions,
                onCycleNext = onCycleNext,
            )
        }
        return
    }

    val primaryOpenDescription = when (primary) {
        is CockpitLiveActivity.TransferActivity -> when {
            primary.isDesktopDrop -> "Open Drop"
            primary.id == CockpitLiveActivity.ID_DOWNLOAD -> "Open Downloader"
            else -> "Open Transfers"
        }
        is CockpitLiveActivity.WhatsAppAlertActivity -> "Open Chat"
        is CockpitLiveActivity.MapsNavActivity -> "Open Maps"
        is CockpitLiveActivity.MediaActivity -> "Open what's playing"
        is CockpitLiveActivity.IdleQuickDockActivity -> "Open Cockpit Hub"
        else -> "Open App"
    }
    val onPrimaryOpenClick: () -> Unit = {
        if (primary is CockpitLiveActivity.IdleQuickDockActivity) {
            onOpenDriveLiftCockpit()
        } else {
            onTapActivity(primary)
        }
    }
    val hasActiveDismiss = primary !is CockpitLiveActivity.IdleQuickDockActivity
    val hasRestore = slotState.dismissedCount > 0
    val liveNet = rememberIdleNetworkSnapshot()
    val showsStopDrop = (primary is CockpitLiveActivity.TransferActivity && primary.canStop) ||
        (primary is CockpitLiveActivity.IdleQuickDockActivity && telemetry.isDesktopDropRunning)
    val showsReply = primary is CockpitLiveActivity.WhatsAppAlertActivity && primary.canInlineReply
    val headerActionCount = 2 + listOf(canSwap, hasRestore, showsStopDrop, showsReply, hasActiveDismiss).count { it }
    val inlineHeaderActions = headerActionCount <= 2 && !largeFontStack
    val headerActions: @Composable () -> Unit = {
        if (canSwap) {
            CompactHeaderIconButton(
                icon = Icons.Outlined.SwapHoriz,
                contentDescription = "Swap activity (${slotState.activeIndex + 1} of ${slotState.pageCount})",
                tint = MaterialTheme.colorScheme.primary,
                tag = "cockpit-cycle-next",
                onClick = onCycleNext,
            )
        }
        if (hasRestore) {
            CompactHeaderIconButton(
                icon = Icons.Outlined.Restore,
                contentDescription = "Restore hidden (${slotState.dismissedCount})",
                tint = MaterialTheme.colorScheme.secondary,
                tag = "cockpit-restore-hidden",
                onClick = onRestoreDismissed,
            )
        }
        CompactHeaderIconButton(
            icon = Icons.AutoMirrored.Outlined.OpenInNew,
            contentDescription = primaryOpenDescription,
            tint = accent,
            tag = "cockpit-expanded-open-app",
            onClick = onPrimaryOpenClick,
        )
        if (showsStopDrop) {
            CompactHeaderIconButton(
                icon = Icons.Outlined.Stop,
                contentDescription = "Stop Desktop Drop",
                tint = MaterialTheme.colorScheme.error,
                destructive = true,
                tag = "cockpit-stop-drop",
                onClick = onStopDesktopDrop,
            )
        }
        if (showsReply) {
            CompactHeaderIconButton(
                icon = Icons.AutoMirrored.Outlined.Reply,
                contentDescription = if (slotState.inlineReplyOpen) "Hide Reply" else "Reply",
                tint = if (slotState.inlineReplyOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                highlighted = slotState.inlineReplyOpen,
                tag = "cockpit-reply-toggle",
                onClick = { onToggleInlineReply(!slotState.inlineReplyOpen) },
            )
        }
        if (hasActiveDismiss) {
            CompactHeaderIconButton(
                icon = Icons.Outlined.Close,
                contentDescription = "Dismiss activity",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                tag = "cockpit-soft-dismiss",
                onClick = { onSoftDismiss(primary.id) },
            )
        }
        CompactHeaderIconButton(
            icon = Icons.Outlined.KeyboardArrowUp,
            contentDescription = "Collapse Dynamic Island",
            tint = MaterialTheme.colorScheme.onSurface,
            tag = "cockpit-collapse",
            onClick = onCollapse,
        )
    }

    var touches by remember { mutableIntStateOf(0) }
    val clock = rememberLivingClock(touches)
    val hot = rememberIslandBatteryChip()?.takeIf { it.mode == IslandBatteryChipMode.HEAT_WARNING }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxCardHeight)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) touches++
                }
            }
            .then(swipeModifier)
            .verticalScroll(rememberScrollState())
            .then(dragLayerModifier)
            // The header's buttons bring their own room, so the camera and the title share one line.
            .padding(start = Tokens.Gutter, end = Tokens.Gutter, top = Tokens.Tiny, bottom = Tokens.Gutter)
            .testTag("cockpit-expanded-card"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Medium),
    ) {
        val message = quickControls.statusConfirmation?.takeIf { it.isNotBlank() }
        var longMessage by remember(message) { mutableStateOf<String?>(null) }
        CockpitHeader(
            icon = activityIcon(primary),
            accent = accent,
            status = if (hot != null) GlassPalette.DestructiveRed else GlassPalette.SuccessGreen,
            title = activityTitle(primary),
            subtitle = if (primary is CockpitLiveActivity.WhatsAppAlertActivity) "WhatsApp message" else activitySubtitle(primary, telemetry),
            message = message,
            cutoutWidthDp = cutoutWidthDp,
            inlineActions = inlineHeaderActions,
            clock = clock,
            onMessageTooLong = { longMessage = it },
            modifier = Modifier.arrives(0f, opened),
            actions = headerActions,
        )

        // Heat warning (owner request, 16 December 2026): a red sign with the temperature while the
        // battery is at 40 °C or more. It shares the collapsed chip's reading, so it adds none, and
        // it keeps pulsing (owner, 29 December 2026).
        if (hot != null) IslandHeatWarningBanner(state = hot, modifier = Modifier.arrives(1f, opened))

        ActivitySlab(
            primary = primary,
            slotState = slotState,
            telemetry = telemetry,
            callAudio = callAudio,
            liveNet = liveNet,
            accent = accent,
            replyDraft = replyDraft,
            onReplyDraft = { replyDraft = it },
            onToggleInlineReply = onToggleInlineReply,
            onSendWhatsAppReply = onSendWhatsAppReply,
            onTapActivity = onTapActivity,
            modifier = Modifier.arrives(1.5f, opened),
        )

        val showsSlab = primary !is CockpitLiveActivity.IdleQuickDockActivity || telemetry.isDesktopDropRunning
        NetworkStage(
            quickControls = quickControls,
            net = liveNet,
            clock = clock,
            opened = opened,
            onTapWifi = onTapWifi,
            onLongPressWifi = onLongPressWifi,
            onTapMobileData = onTapMobileData,
            onLongPressMobileData = onLongPressMobileData,
            readout = if (showsSlab) Modifier else Modifier.testTag("cockpit-expanded-info-strip"),
        )

        val locationHint = quickControls.wifi.locationHint
        if (quickControls.wifi.needsLocationHint && !locationHint.isNullOrBlank()) {
            WifiNameHint(locationHint, onTapWifiLocationHint, Modifier.arrives(4f, opened))
        }

        LivingRuler(Modifier.arrives(4f, opened), shown = { (opened() - 0.30f) / 0.7f })

        Column(Modifier.testTag("cockpit-quick-deck")) {
            SwitchDeck(
                quickControls = quickControls,
                torchState = torchState,
                clock = clock,
                opened = opened,
                onTapBluetooth = onTapBluetooth,
                onCycleRingerMode = onCycleRingerMode,
                onToggleTorch = onToggleTorch,
                onTapAndroidAuto = onTapAndroidAuto,
                onLongPressAndroidAuto = onLongPressAndroidAuto,
            )
            TorchBar(torchState, clock, onTorchBrightnessChange, onToggleTorchSos)
            // Tap turns Private DNS off, or back on to the provider used last; long press opens
            // network settings (owner request, 16 December 2026).
            ShieldStrip(
                label = quickControls.privateDns.label,
                isOn = quickControls.privateDns.isOn,
                canSwitch = quickControls.privateDns.canSwitch,
                clock = clock,
                onClick = onTapDns,
                onLongClick = onLongPressDns,
                modifier = Modifier.padding(top = Tokens.Medium).arrives(9f, opened),
            )
        }

        PinnedAppsDeck(
            apps = pinnedApps,
            icons = cachedAppIcons,
            opened = opened,
            onLaunch = onLaunchPinnedFrom,
        )
        longMessage?.let { LongConfirmation(it) }
    }
}

/**
 * The header stands on both sides of the camera, never under it. With two buttons and normal text
 * the title is left of it; otherwise the buttons take the camera's row and the title the next one.
 * A short [message] rolls in where the status line stands, so nothing jumps; one that does not fit
 * goes to [onMessageTooLong], for the foot of the panel.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CockpitHeader(
    icon: ImageVector,
    accent: Color,
    status: Color,
    title: String,
    subtitle: String,
    message: String?,
    cutoutWidthDp: Int,
    inlineActions: Boolean,
    clock: State<Long>,
    onMessageTooLong: (String) -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit,
) {
    val sign: @Composable () -> Unit = {
        Box(Modifier.size(Tokens.Cockpit.HeaderActionWell)) {
            Box(
                Modifier.matchParentSize().clip(CircleShape).background(LivingPalette.Obsidian)
                    .background(accent.copy(alpha = 0.16f)).border(Tokens.Hairline, accent.copy(alpha = 0.6f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(Tokens.IconSmall)) }
            Canvas(Modifier.align(Alignment.BottomEnd).size(Tokens.StatusDot)) {
                val breath = 0.5f + 0.5f * kotlin.math.sin(clock.value / 1_000f * 2.2f)
                drawCircle(status, size.minDimension * (0.62f + 0.22f * breath), alpha = 0.30f)
                drawCircle(LivingPalette.Obsidian, size.minDimension * 0.5f)
                drawCircle(status, size.minDimension * 0.38f)
            }
        }
    }
    val small = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val words: @Composable (Modifier) -> Unit = { place -> BoxWithConstraints(place) {
        val roomPx = constraints.maxWidth
        val fits = message == null || remember(message, roomPx, small) {
            measurer.measure(message, small.copy(fontWeight = FontWeight.Bold), softWrap = false, maxLines = 1).size.width * 0.8f <= roomPx
        }
        SideEffect { if (!fits && message != null) onMessageTooLong(message) }
        val rolled = message != null && fits
        Column(Modifier.fillMaxWidth()) {
            LivingFitText(title, MaterialTheme.typography.titleMedium, MaterialTheme.colorScheme.onSurface, Modifier.fillMaxWidth())
            LivingValue(
                text = if (rolled) message.orEmpty() else subtitle,
                style = if (rolled) small.copy(fontWeight = FontWeight.Bold) else small,
                color = if (rolled) GlassPalette.HudElectricCyan else LivingPalette.Quiet,
                align = TextAlign.Start,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { if (rolled) liveRegion = LiveRegionMode.Polite }
                    .testTag(if (rolled) "cockpit-quick-status" else "cockpit-expanded-subtitle"),
            )
        }
    } }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // What the camera leaves on each side of the middle.
        val room = maxWidth
        val side = if (cutoutWidthDp > 0) room / 2 - cutoutWidthDp.dp / 2 - Tokens.Snug else null
        if (inlineActions && room >= Tokens.Living.OneLineHeader) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                sign()
                Spacer(Modifier.width(Tokens.Small))
                val free = room - Tokens.Cockpit.HeaderActionWell - Tokens.Small - Tokens.TouchTarget * 2 - Tokens.Tiny * 2
                words(Modifier.width(side?.minus(Tokens.Cockpit.HeaderActionWell + Tokens.Small)?.coerceAtMost(free) ?: free))
                Spacer(Modifier.weight(1f))
                Row(Modifier.testTag("cockpit-header-actions"), horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny)) { actions() }
            }
        } else {
            // When the buttons need a second row, the title stands beside that row and not under it.
            Layout(
                content = {
                    Box(Modifier.height(Tokens.TouchTarget), contentAlignment = Alignment.Center) { sign() }
                    // FlowRow, so narrow phones wrap instead of fighting the sideways swipe.
                    FlowRow(Modifier.testTag("cockpit-header-actions"), horizontalArrangement = Arrangement.End) { actions() }
                    words(Modifier)
                },
                modifier = Modifier.fillMaxWidth(),
            ) { parts, limits ->
                val row = Tokens.TouchTarget.roundToPx()
                val loose = limits.copy(minWidth = 0, minHeight = 0)
                val mark = parts[0].measure(loose)
                val buttons = parts[1].measure(loose.copy(maxWidth = (side ?: (room - Tokens.TouchTarget)).roundToPx()))
                val beside = if (buttons.height > row) buttons.width + Tokens.Small.roundToPx() else 0
                val text = parts[2].measure(loose.copy(maxWidth = (limits.maxWidth - beside).coerceAtLeast(limits.maxWidth / 2)))
                val below = beside > limits.maxWidth / 2
                val top = if (below) buttons.height else row
                layout(limits.maxWidth, maxOf(buttons.height, top + text.height)) {
                    mark.place(0, 0)
                    buttons.place(limits.maxWidth - buttons.width, 0)
                    text.place(0, top)
                }
            }
        }
    }
}

/** What is going on now, above everything else: a transfer, music, a message, Desktop Drop, a timer. */
@Composable
private fun ActivitySlab(
    primary: CockpitLiveActivity,
    slotState: CockpitSlotState,
    telemetry: DriveLiftTelemetrySummary,
    callAudio: CallAudioUiState,
    liveNet: IdleNetworkSnapshot,
    accent: Color,
    replyDraft: String,
    onReplyDraft: (String) -> Unit,
    onToggleInlineReply: (Boolean) -> Unit,
    onSendWhatsAppReply: (notificationKey: String, replyText: String) -> Unit,
    onTapActivity: (CockpitLiveActivity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val slab = modifier
        .fillMaxWidth()
        .livingSlab(accent)
        .testTag("cockpit-expanded-info-strip")
        .padding(horizontal = Tokens.RowLoose, vertical = Tokens.Row)
    when (primary) {
        is CockpitLiveActivity.IdleQuickDockActivity ->
            if (telemetry.isDesktopDropRunning) ExpandedActivityInfoStrip(primary, telemetry, callAudio, liveNet, accent, slab)

        is CockpitLiveActivity.TransferActivity -> {
            if (primary.isDesktopDrop) ExpandedActivityInfoStrip(primary, telemetry, callAudio, liveNet, accent, slab)
            val figures = primary.download
            if (primary.progressFraction != null || figures != null) {
                val status = when (figures?.let { DownloadIslandModel.tone(it) }) {
                    DownloadIslandModel.Tone.FAILED -> LightFillStatus.FAILED
                    DownloadIslandModel.Tone.PAUSED -> LightFillStatus.PAUSED
                    DownloadIslandModel.Tone.SLOW -> LightFillStatus.WAITING
                    DownloadIslandModel.Tone.FINISHED -> LightFillStatus.DONE
                    else -> LightFillStatus.RUNNING
                }
                // The shared sheet of light, filled to the percentage.
                LightFillCard(
                    fraction = primary.progressFraction,
                    label = primary.progressFraction?.let { "${(it * 100).toInt()}%" } ?: primary.speedText.ifBlank { "Working" },
                    status = status,
                    compact = true,
                    modifier = if (primary.isDesktopDrop) modifier else modifier.testTag("cockpit-expanded-info-strip"),
                    trailingContent = {
                        if (primary.progressFraction != null && primary.speedText.isNotBlank()) {
                            Text(primary.speedText, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                        }
                    },
                    bottomContent = figures?.let {
                        {
                            Text(
                                text = DownloadIslandModel.detailLine(it),
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TABULAR_DIGITS),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("cockpit-download-detail"),
                            )
                        }
                    },
                )
            }
        }

        is CockpitLiveActivity.WhatsAppAlertActivity -> Column(slab, verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
            Text(
                text = primary.messageSnippet,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            AnimatedVisibility(visible = slotState.inlineReplyOpen && primary.canInlineReply) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = Tokens.Tiny),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                ) {
                    OutlinedTextField(
                        value = replyDraft,
                        onValueChange = onReplyDraft,
                        placeholder = { Text("Quick reply") },
                        singleLine = true,
                        shape = Tokens.PillShape,
                        modifier = Modifier.weight(1f).testTag("cockpit-reply-input"),
                    )
                    IconButton(
                        onClick = {
                            if (replyDraft.isNotBlank()) {
                                onSendWhatsAppReply(primary.notificationKey, replyDraft)
                                onReplyDraft("")
                                onToggleInlineReply(false)
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = Tokens.TouchTarget, minHeight = Tokens.TouchTarget)
                            .testTag("cockpit-reply-send"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Send,
                            contentDescription = "Send WhatsApp reply",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }

        is CockpitLiveActivity.MediaActivity -> Column(slab) {
            // A tap on the art opens what is playing in its own app (owner report, 19 December
            // 2026), as the header's open button does.
            Row(
                modifier = Modifier
                    .clip(Tokens.PillShape)
                    .clickable(onClickLabel = "Open what's playing", role = Role.Button, onClick = { onTapActivity(primary) })
                    .testTag("cockpit-media-open"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Medium),
            ) {
                IslandMediaArt(media = primary, size = Tokens.Cockpit.ExpandedMediaArt, accent = accent)
                IslandSoundBars(playing = primary.isPlaying)
            }
            IslandMediaControls(media = primary)
        }

        is CockpitLiveActivity.MapsNavActivity,
        is CockpitLiveActivity.TimerRecordingActivity,
        is CockpitLiveActivity.CallActivity,
        is CockpitLiveActivity.ScreenRecordingActivity -> ExpandedActivityInfoStrip(primary, telemetry, callAudio, liveNet, accent, slab)
    }
}

@Composable
private fun ExpandedActivityInfoStrip(
    primary: CockpitLiveActivity,
    telemetry: DriveLiftTelemetrySummary,
    callAudio: CallAudioUiState,
    liveNet: IdleNetworkSnapshot,
    accent: Color,
    modifier: Modifier,
) {
    val context = LocalContext.current
    var copiedUrl by remember(telemetry.desktopDropUrl) { mutableStateOf(false) }
    val showDesktopDropStrip = (primary is CockpitLiveActivity.TransferActivity && primary.isDesktopDrop) ||
        (primary is CockpitLiveActivity.IdleQuickDockActivity && telemetry.isDesktopDropRunning)

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
        when {
            showDesktopDropStrip -> {
                val url = telemetry.desktopDropUrl
                if (!url.isNullOrBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
                    ) {
                        Text(
                            text = url,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = TABULAR_DIGITS,
                            ),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("cockpit-drop-url"),
                        )
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = Tokens.TouchTarget, minHeight = Tokens.TouchTarget)
                                .clip(Tokens.PillShape)
                                .clickable(role = Role.Button, onClickLabel = "Copy Desktop Drop address") {
                                    runCatching {
                                        val cm = context.getSystemService(ClipboardManager::class.java)
                                        cm?.setPrimaryClip(ClipData.newPlainText("Desktop Drop URL", url))
                                        copiedUrl = true
                                    }
                                }
                                .padding(horizontal = Tokens.Small)
                                .testTag("cockpit-drop-copy-url"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = if (copiedUrl) "Address copied" else "Copy address",
                                    tint = if (copiedUrl) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(Tokens.IconSmall),
                                )
                                Text(
                                    text = if (copiedUrl) "Copied" else "Copy",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (copiedUrl) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                val upRate = if (telemetry.desktopDropUploadBytesPerSec > 0L) {
                    telemetry.desktopDropUploadBytesPerSec
                } else {
                    liveNet.uploadBytesPerSec
                }
                val downRate = if (telemetry.desktopDropDownloadBytesPerSec > 0L) {
                    telemetry.desktopDropDownloadBytesPerSec
                } else {
                    liveNet.downloadBytesPerSec
                }
                val stackMetrics = LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE
                val countsAndPinRow: @Composable () -> Unit = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                    ) {
                        if (!telemetry.desktopDropPairingCode.isNullOrBlank()) {
                            Text(
                                text = "PIN ${telemetry.desktopDropPairingCode}",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontFeatureSettings = TABULAR_DIGITS,
                                ),
                                color = accent,
                                maxLines = 1,
                                modifier = Modifier.testTag("cockpit-drop-pin"),
                            )
                        }
                        Text(
                            text = "Sent ${telemetry.desktopDropSentCount} · Recv ${telemetry.desktopDropReceivedCount}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TABULAR_DIGITS),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("cockpit-drop-counts"),
                        )
                    }
                }
                val speedsRow: @Composable () -> Unit = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
                    ) {
                        SpeedFigure(
                            text = CockpitNetworkFormat.formatRatePerSecond(upRate),
                            up = true,
                            tint = CockpitLivePalette.Cyan,
                            compact = true,
                        )
                        SpeedFigure(
                            text = CockpitNetworkFormat.formatRatePerSecond(downRate),
                            up = false,
                            tint = CockpitLivePalette.Emerald,
                            compact = true,
                        )
                    }
                }
                if (stackMetrics) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                    ) {
                        countsAndPinRow()
                        speedsRow()
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Box(Modifier.weight(1f)) { countsAndPinRow() }
                        Spacer(Modifier.width(Tokens.Snug))
                        speedsRow()
                    }
                }
            }
            primary is CockpitLiveActivity.MapsNavActivity -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    InfoStripMetric(label = "ETA", value = primary.etaText.ifBlank { "--" }, tint = accent)
                    InfoStripMetric(
                        label = "Left",
                        value = TripDistanceFormat.hudValue(primary.remainingTripKm, primary.tripUsesMiles),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                    InfoStripMetric(
                        label = "Speed",
                        value = "${TripDistanceFormat.speedValue(primary.speedKmh)} km/h",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            primary is CockpitLiveActivity.CallActivity -> {
                val now by rememberTickingNowMs()
                val routeLabel = when (callAudio.output) {
                    CallAudioOutput.BLUETOOTH -> "Bluetooth"
                    CallAudioOutput.WIRED -> "Headset"
                    CallAudioOutput.SPEAKER -> "Speaker"
                    CallAudioOutput.EARPIECE -> "Earpiece"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    InfoStripMetric(
                        label = "Duration",
                        value = CockpitDurationFormat.clock(now - primary.startedAtMs),
                        tint = accent,
                    )
                    InfoStripMetric(
                        label = "Audio",
                        value = routeLabel,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            primary is CockpitLiveActivity.TimerRecordingActivity -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = primary.timeText.ifBlank { "--:--" },
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = TABULAR_DIGITS),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                    InfoStripMetric(
                        label = if (primary.isRecording) "Recording" else "Timer",
                        value = if (primary.isRecording) "Active" else "Running",
                        tint = accent,
                    )
                }
            }
            else -> Unit
        }
    }
}

@Composable
private fun InfoStripMetric(label: String, value: String, tint: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = TABULAR_DIGITS,
            ),
            color = tint,
            maxLines = 1,
        )
    }
}

@Composable
private fun CompactHeaderIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    tag: String,
    onClick: () -> Unit,
    destructive: Boolean = false,
    highlighted: Boolean = false,
) {
    val wellModifier = when {
        destructive -> Modifier.destructiveGlowBorder(CircleShape)
        highlighted -> Modifier
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f), CircleShape)
            .border(Tokens.Hairline, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), CircleShape)
        else -> Modifier
            .background(LivingPalette.Obsidian.copy(alpha = 0.7f), CircleShape)
            .border(Tokens.Hairline, LivingPalette.Edge.copy(alpha = 0.55f), CircleShape)
    }
    Box(
        modifier = Modifier
            .pressSpring()
            .size(Tokens.TouchTarget)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = contentDescription, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(Tokens.Cockpit.HeaderActionWell)
                .clip(CircleShape)
                .then(wellModifier),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(Tokens.IconSmall),
            )
        }
    }
}

@Composable
private fun activityAccentPair(activity: CockpitLiveActivity): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    return when (activity) {
        is CockpitLiveActivity.CallActivity ->
            if (activity.state == CallState.INCOMING) {
                CockpitLivePalette.Answer.toWideGamutP3() to CockpitLivePalette.Emerald.toWideGamutP3()
            } else {
                CockpitLivePalette.Emerald.toWideGamutP3() to CockpitLivePalette.Cyan.toWideGamutP3()
            }
        is CockpitLiveActivity.ScreenRecordingActivity ->
            CockpitLivePalette.Recording.toWideGamutP3() to CockpitLivePalette.Decline.toWideGamutP3()
        is CockpitLiveActivity.TransferActivity ->
            if (activity.isDesktopDrop) {
                scheme.tertiary.toWideGamutP3() to scheme.secondary.toWideGamutP3()
            } else {
                scheme.primary.toWideGamutP3() to scheme.tertiary.toWideGamutP3()
            }
        is CockpitLiveActivity.TimerRecordingActivity ->
            if (activity.isRecording) {
                scheme.error.toWideGamutP3() to scheme.primary.toWideGamutP3()
            } else {
                scheme.secondary.toWideGamutP3() to scheme.tertiary.toWideGamutP3()
            }
        is CockpitLiveActivity.MediaActivity ->
            scheme.secondary.toWideGamutP3() to scheme.tertiary.toWideGamutP3()
        is CockpitLiveActivity.MapsNavActivity ->
            scheme.tertiary.toWideGamutP3() to scheme.secondary.toWideGamutP3()
        is CockpitLiveActivity.WhatsAppAlertActivity ->
            scheme.primary.toWideGamutP3() to scheme.secondary.toWideGamutP3()
        is CockpitLiveActivity.IdleQuickDockActivity ->
            scheme.secondary.toWideGamutP3() to scheme.tertiary.toWideGamutP3()
    }
}

private fun activityIcon(activity: CockpitLiveActivity): ImageVector = when (activity) {
    is CockpitLiveActivity.CallActivity ->
        if (activity.isVideo) Icons.Outlined.Videocam else Icons.Outlined.Call
    is CockpitLiveActivity.ScreenRecordingActivity -> Icons.Outlined.FiberManualRecord
    is CockpitLiveActivity.TransferActivity -> when {
        activity.isDesktopDrop -> Icons.Outlined.Devices
        activity.download != null -> Icons.Outlined.Download
        else -> Icons.Outlined.CloudUpload
    }
    is CockpitLiveActivity.TimerRecordingActivity ->
        if (activity.isRecording) Icons.Outlined.Mic else Icons.Outlined.Timer
    is CockpitLiveActivity.MediaActivity -> Icons.Outlined.MusicNote
    is CockpitLiveActivity.MapsNavActivity -> when (activity.turnDirection) {
        MapsTurnDirection.LEFT -> Icons.Outlined.TurnLeft
        MapsTurnDirection.RIGHT -> Icons.Outlined.TurnRight
        MapsTurnDirection.UTURN -> Icons.Outlined.UTurnLeft
        MapsTurnDirection.ARRIVE -> Icons.Outlined.Navigation
        MapsTurnDirection.STRAIGHT -> Icons.Outlined.Directions
    }
    is CockpitLiveActivity.WhatsAppAlertActivity -> Icons.Outlined.Sms
    is CockpitLiveActivity.IdleQuickDockActivity -> Icons.Outlined.Apps
}

private fun activityTitle(activity: CockpitLiveActivity): String = when (activity) {
    is CockpitLiveActivity.CallActivity -> activity.callerName
    is CockpitLiveActivity.ScreenRecordingActivity -> "Screen Recording"
    is CockpitLiveActivity.TransferActivity -> activity.title
    is CockpitLiveActivity.TimerRecordingActivity -> activity.label
    is CockpitLiveActivity.MediaActivity -> activity.title
    is CockpitLiveActivity.MapsNavActivity -> activity.maneuverText
    is CockpitLiveActivity.WhatsAppAlertActivity -> activity.senderName
    is CockpitLiveActivity.IdleQuickDockActivity -> "DriveLift Cockpit"
}

private fun activitySubtitle(
    activity: CockpitLiveActivity,
    telemetry: DriveLiftTelemetrySummary,
): String = when (activity) {
    is CockpitLiveActivity.CallActivity -> activity.sourceLabel
    is CockpitLiveActivity.ScreenRecordingActivity -> "Recording active"
    is CockpitLiveActivity.TransferActivity -> formatTransferActivitySubtitle(activity.subtitle, activity.speedText)
    is CockpitLiveActivity.TimerRecordingActivity ->
        if (activity.isRecording) "Recording active" else "Timer running"
    is CockpitLiveActivity.MediaActivity -> activity.artist
    is CockpitLiveActivity.MapsNavActivity ->
        activity.headlineText.ifEmpty { "Navigation active" }
    is CockpitLiveActivity.WhatsAppAlertActivity -> activity.messageSnippet
    is CockpitLiveActivity.IdleQuickDockActivity -> "DriveLift: ${telemetry.statusHeadline}"
}

private fun activityCollapsedLabel(activity: CockpitLiveActivity): String = when (activity) {
    is CockpitLiveActivity.CallActivity -> activity.callerName
    is CockpitLiveActivity.ScreenRecordingActivity -> "Recording"
    is CockpitLiveActivity.TransferActivity -> activity.title
    is CockpitLiveActivity.TimerRecordingActivity -> activity.label
    is CockpitLiveActivity.MediaActivity -> activity.title
    is CockpitLiveActivity.MapsNavActivity -> activity.maneuverText
    is CockpitLiveActivity.WhatsAppAlertActivity -> activity.senderName
    is CockpitLiveActivity.IdleQuickDockActivity -> "Cockpit"
}

private fun activityCollapsedMetric(activity: CockpitLiveActivity): String = when (activity) {
    is CockpitLiveActivity.CallActivity -> if (activity.state == CallState.INCOMING) "Incoming" else "Call"
    is CockpitLiveActivity.ScreenRecordingActivity -> "Rec"
    is CockpitLiveActivity.TransferActivity ->
        activity.download?.let { DownloadIslandModel.pill(activity.title, it).leftText.ifEmpty { null } } ?: activity.speedText
    is CockpitLiveActivity.TimerRecordingActivity -> activity.timeText
    is CockpitLiveActivity.MediaActivity -> "Playing"
    is CockpitLiveActivity.MapsNavActivity -> activity.headlineText
    is CockpitLiveActivity.WhatsAppAlertActivity -> if (activity.canInlineReply) "Reply" else "Msg"
    is CockpitLiveActivity.IdleQuickDockActivity -> "Ready"
}
