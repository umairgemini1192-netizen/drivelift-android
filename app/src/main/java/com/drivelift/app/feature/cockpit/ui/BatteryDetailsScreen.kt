package com.drivelift.app.feature.cockpit.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.BatteryFull
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsModel
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsReader
import com.drivelift.app.feature.cockpit.hardware.BatteryHeatModel
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryModel
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryState
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryStore
import com.drivelift.app.feature.cockpit.hardware.HeatDiagnosis
import com.drivelift.app.feature.cockpit.hardware.HeatEstimateInputs
import com.drivelift.app.feature.cockpit.hardware.HeatFactorSeverity
import com.drivelift.app.feature.cockpit.hardware.HeatRiseLogState
import com.drivelift.app.feature.cockpit.hardware.HeatSourceKind
import com.drivelift.app.ui.DriveLiftLoader
import androidx.compose.ui.draw.clip
import com.drivelift.app.Graph
import com.drivelift.app.feature.cockpit.hardware.AppBatteryModel
import com.drivelift.app.feature.cockpit.hardware.AppUsageReader
import com.drivelift.app.feature.cockpit.hardware.BatteryHabitsModel
import com.drivelift.app.feature.cockpit.hardware.BatterySettingsTarget
import com.drivelift.app.feature.cockpit.hardware.BatteryTimelineModel
import com.drivelift.app.feature.cockpit.hardware.ChargerCheckModel
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.util.Locale
import androidx.compose.runtime.collectAsState
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import com.drivelift.app.feature.cockpit.hardware.BatteryLiquidTone
import com.drivelift.app.ui.AppMotion
import com.drivelift.app.ui.DashboardAccent
import com.drivelift.app.ui.DashboardCard
import com.drivelift.app.ui.DashboardPartState
import com.drivelift.app.ui.DashboardRingGauge
import com.drivelift.app.ui.DashboardStatTile
import com.drivelift.app.ui.GlassLevel
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.GlassSurface
import com.drivelift.app.ui.LabelValueRow
import com.drivelift.app.ui.LocalReducedMotion
import com.drivelift.app.ui.Tokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin

/**
 * Battery screen, opened from Cockpit Hub (owner request, 10 December 2026): every battery figure
 * Android reports, under a charging card whose liquid shows the level and moves while the phone
 * charges. It reads the battery only while the screen is open and in front.
 */
@Composable
fun BatteryDetailsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    handleBack: Boolean = true,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cockpit = remember(context) { runCatching { Graph.get(context).cockpit }.getOrNull() }
    val sharedDetails by (cockpit?.liveBatteryDetails ?: remember { MutableStateFlow(BatteryDetails.Unknown) }).collectAsState()
    var fallbackDetails by remember(context) {
        mutableStateOf(if (cockpit == null) BatteryDetailsReader.read(context) else BatteryDetails.Unknown)
    }
    val details = if (cockpit != null && sharedDetails != BatteryDetails.Unknown) sharedDetails else fallbackDetails

    LaunchedEffect(lifecycleOwner, context, cockpit) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                if (cockpit != null) {
                    withContext(Dispatchers.Default) { cockpit.refreshLiveBattery() }
                } else {
                    fallbackDetails = withContext(Dispatchers.Default) { BatteryDetailsReader.read(context) }
                }
                delay(Tokens.Cockpit.BATTERY_REFRESH_MS)
            }
        }
    }
    val store = remember(context) { runCatching { Graph.get(context).cockpit.batteryHistory }.getOrNull() }
    val history = store?.state?.collectAsState()?.value
    val heatLog = cockpit?.heatLog?.state?.collectAsState()?.value
    val drainWarning = store?.drainWarningMilliAmps?.collectAsState()?.value
        ?: BatteryHistoryStore.DEFAULT_DRAIN_WARNING_MA
    var heatSheetOpen by remember { mutableStateOf(false) }
    var heatLoading by remember { mutableStateOf(false) }
    var heatDiagnosis by remember { mutableStateOf<HeatDiagnosis?>(null) }

    // Battery intelligence: app screen time is read when the screen opens and once a minute after.
    var apps by remember(context) { mutableStateOf(AppsSectionState(hasUsageAccess = AppUsageReader.hasUsageAccess(context))) }
    LaunchedEffect(lifecycleOwner, context) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val access = AppUsageReader.hasUsageAccess(context)
                val snapshot = if (access) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            AppUsageReader.estimates(context, store?.state?.value ?: BatteryHistoryState(), System.currentTimeMillis())
                        }.getOrNull()
                    }
                } else {
                    null
                }
                apps = apps.copy(hasUsageAccess = access, snapshot = snapshot ?: apps.snapshot?.takeIf { access })
                delay(Tokens.Cockpit.BATTERY_APPS_REFRESH_MS)
            }
        }
    }
    val scope = rememberCoroutineScope()
    fun triggerHeatCheck() {
        if (heatLoading) return
        heatLoading = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { loadHeatDiagnosis(context, details) }
                    .getOrElse { err ->
                        val inputs = cockpit?.currentHeatEstimateInputs(details)
                            ?: HeatEstimateInputs(details, null, null, null, null, emptyList())
                        BatteryHeatModel.buildEstimateDiagnosis(
                            inputs = inputs,
                            nowMs = System.currentTimeMillis(),
                            fallbackNote = err.message ?: "Could not read live sensors; showing estimate instead.",
                        )
                    }
            }
            heatDiagnosis = result
            heatLoading = false
        }
    }
    if (handleBack) BackHandler(onBack = onBack)
    BatteryDetailsContent(
        details = details,
        onBack = onBack,
        modifier = modifier,
        history = history,
        drainWarningMilliAmps = drainWarning,
        onChangeDrainWarning = { store?.setDrainWarningMilliAmps(it) },
        apps = apps,
        is24Hour = android.text.format.DateFormat.is24HourFormat(context),
        onAllowUsageAccess = { runCatching { context.startActivity(AppUsageReader.usageAccessIntent(context)) } },
        onOpenSettings = { target -> openBatterySystemSettings(context, target) },
        onWhyHot = {
            heatSheetOpen = true
            triggerHeatCheck()
        },
        heatSheetOpen = heatSheetOpen,
        heatDiagnosis = heatDiagnosis,
        heatLoading = heatLoading,
        heatLog = heatLog,
        onDismissHeatSheet = { heatSheetOpen = false },
        onRefreshHeat = { triggerHeatCheck() },
        onReadAndroidFigures = {
            if (apps.androidFigures != AndroidFiguresState.Loading) {
                apps = apps.copy(androidFigures = AndroidFiguresState.Loading)
                scope.launch {
                    val result = withContext(Dispatchers.IO) { readAndroidFigures(context) }
                    apps = apps.copy(androidFigures = result)
                }
            }
        },
    )
}

/** Reads Android's per-app battery figures through Auto Mode and names each app. Never throws. */
private suspend fun readAndroidFigures(context: android.content.Context): AndroidFiguresState {
    val executor = runCatching { Graph.get(context).cleanerAndSleep.adbSilentExecutor }.getOrNull()
        ?: return AndroidFiguresState.Failed("Auto Mode is not available on this phone.")
    val status = runCatching { executor.inspectStatus() }.getOrNull()
    if (status == null || !status.isConfigured) {
        return AndroidFiguresState.Failed("Set up Auto Mode once from the Phone tab, then try again. Until then, the screen-time estimate above is what DriveLift can show.")
    }
    val text = executor.readBatteryUsageStats().getOrElse { error ->
        return AndroidFiguresState.Failed(
            "DriveLift could not read Android's figures this time" + (error.message?.let { ": $it" } ?: "."),
        )
    }
    val stats = AppBatteryModel.parseCheckin(text)
    if (stats.apps.isEmpty()) {
        return AndroidFiguresState.Failed("Android gave no per-app figures. They fill in once the phone has been on battery for a while after a full charge.")
    }
    return AndroidFiguresState.Loaded(androidFigureRows(stats, labelFor = { AppUsageReader.labelForUid(context, it) }))
}

/** Reads measured CPU and thermal sensors via Wireless debugging, or returns an honest estimate. */
private suspend fun loadHeatDiagnosis(context: Context, details: BatteryDetails): HeatDiagnosis {
    val nowMs = System.currentTimeMillis()
    val cockpit = runCatching { Graph.get(context).cockpit }.getOrNull()
    val inputs = cockpit?.currentHeatEstimateInputs(details, nowMs)
        ?: HeatEstimateInputs(details, null, null, null, null, emptyList())
    val executor = runCatching { Graph.get(context).cleanerAndSleep.adbSilentExecutor }.getOrNull()
    val status = executor?.let { runCatching { it.inspectStatus() }.getOrNull() }
    if (executor == null || status == null || !status.isConfigured) {
        return BatteryHeatModel.buildEstimateDiagnosis(
            inputs = inputs,
            nowMs = nowMs,
            fallbackNote = "Link Wireless debugging in Auto Mode to see live processor users and heat sensors.",
        )
    }
    val snap = executor.readHeatDiagnostics().getOrElse { error ->
        return BatteryHeatModel.buildEstimateDiagnosis(
            inputs = inputs,
            nowMs = nowMs,
            fallbackNote = "Wireless debugging was unavailable (${error.message ?: "no reply"}). Showing estimate instead.",
        )
    }
    return BatteryHeatModel.buildMeasuredDiagnosis(
        cpuOutput = snap.cpuOutput,
        thermalOutput = snap.thermalOutput,
        nowMs = nowMs,
        labelFor = { proc ->
            if ('.' in proc) {
                runCatching { AppUsageReader.label(context, proc) }.getOrDefault(proc)
            } else {
                proc
            }
        },
    )
}

/** Opens Android's own Settings screen for a habit tip. Never changes any setting directly. */
private fun openBatterySystemSettings(context: Context, target: BatterySettingsTarget) {
    val actions = when (target) {
        BatterySettingsTarget.DISPLAY_BRIGHTNESS -> listOf(
            Settings.ACTION_DISPLAY_SETTINGS,
            Settings.ACTION_SETTINGS,
        )
        BatterySettingsTarget.BATTERY_SETTINGS -> listOf(
            Intent.ACTION_POWER_USAGE_SUMMARY,
            Settings.ACTION_BATTERY_SAVER_SETTINGS,
            Settings.ACTION_SETTINGS,
        )
        BatterySettingsTarget.NETWORK_SETTINGS -> listOf(
            Settings.ACTION_WIRELESS_SETTINGS,
            Settings.ACTION_SETTINGS,
        )
    }
    for (action in actions) {
        val launched = runCatching {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        if (launched) return
    }
}

/** The Battery screen for given figures, without reading the phone (screenshots and tests). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatteryDetailsContent(
    details: BatteryDetails,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    history: BatteryHistoryState? = null,
    drainWarningMilliAmps: Int = BatteryHistoryStore.DEFAULT_DRAIN_WARNING_MA,
    onChangeDrainWarning: (Int) -> Unit = {},
    nowMs: Long = System.currentTimeMillis(),
    apps: AppsSectionState? = null,
    onAllowUsageAccess: () -> Unit = {},
    onReadAndroidFigures: () -> Unit = {},
    onOpenSettings: (BatterySettingsTarget) -> Unit = {},
    onWhyHot: (() -> Unit)? = null,
    heatSheetOpen: Boolean = false,
    heatDiagnosis: HeatDiagnosis? = null,
    heatLoading: Boolean = false,
    heatLog: HeatRiseLogState? = null,
    onDismissHeatSheet: () -> Unit = {},
    onRefreshHeat: () -> Unit = {},
    zone: ZoneId = ZoneId.systemDefault(),
    is24Hour: Boolean = false,
    designCapacityMilliAmpHours: Int? = BatteryDetailsModel.designCapacityMilliAmpHours(android.os.Build.MODEL),
) {
    val habits = remember(history, nowMs, zone) {
        history?.let { BatteryHabitsModel.summarize(it, nowMs, zone) }
    }
    Column(modifier = modifier.fillMaxSize().testTag("battery-screen")) {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent,
                scrolledContainerColor = Color.Transparent,
            ),
            title = { Text("Battery") },
            navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.testTag("battery-back")) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                }
            },
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = Tokens.ReadableWidth)
                .testTag("battery-list"),
            contentPadding = PaddingValues(start = Tokens.Edge, end = Tokens.Edge, bottom = Tokens.Section),
            verticalArrangement = Arrangement.spacedBy(Tokens.Medium),
        ) {
            item(key = "hero") { ChargingRingHeroCard(details, onWhyHot = onWhyHot) }
            // Battery intelligence (owner request, 17 December 2026).
            ChargerCheckModel.check(details, history?.open?.peakWatts)?.let { check ->
                item(key = "charger-check") { BatterySection("Charger check") { ChargerCheckPanel(check) } }
            }
            if (history != null) {
                item(key = "day") {
                    val hours = BatteryTimelineModel.hourly(history.levels, nowMs, zone)
                    BatterySection("Last 24 hours") {
                        DayChartPanel(
                            hours = hours,
                            levels = history.levels,
                            nowMs = nowMs,
                            drain = BatteryTimelineModel.screenDrain(history.levels, nowMs),
                            busyHourApps = apps?.snapshot?.busiestHourApps.orEmpty(),
                            zone = zone,
                            is24Hour = is24Hour,
                        )
                    }
                }
            }
            if (apps != null) {
                item(key = "apps") {
                    BatterySection("Apps using the battery") {
                        AppsPanel(apps, zone, is24Hour, onAllowUsageAccess, onReadAndroidFigures)
                    }
                }
            }
            if (history != null) {
                item(key = "week") {
                    BatterySection("Last 7 days") {
                        WeekPanel(
                            days = BatteryTimelineModel.daily(history.levels, nowMs, zone),
                            today = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate(),
                        )
                    }
                }
            }
            if (habits != null) {
                item(key = "brightness") {
                    BatterySection("Brightness") {
                        BrightnessPanel(habits)
                    }
                }
                item(key = "habits") {
                    BatterySection("Weekly habits") {
                        WeeklyHabitsPanel(habits, onOpenSettings = onOpenSettings)
                    }
                }
            }
            item(key = "power") {
                BatterySection("Power") {
                    LabelValueRow(
                        title = "Current",
                        detail = "Into the battery while charging, out of it on battery",
                        value = BatteryDetailsModel.noBreakUnits(BatteryDetailsModel.currentText(details.currentMilliAmps)),
                    )
                    LabelValueRow("Voltage", null, BatteryDetailsModel.noBreakUnits(BatteryDetailsModel.voltageText(details.voltageMilliVolts)))
                    LabelValueRow("Power", BatteryDetailsModel.powerNote(details.currentMilliAmps), BatteryDetailsModel.noBreakUnits(BatteryDetailsModel.powerText(details)))
                }
            }
            item(key = "charging") {
                BatterySection("Charging") {
                    LabelValueRow("Status", null, BatteryDetailsModel.statusLabel(details))
                    LabelValueRow("Power source", null, BatteryDetailsModel.plugLabel(details.plug))
                    BatteryDetailsModel.chargerRatingText(details, history?.open?.peakWatts)?.let { rating ->
                        LabelValueRow("Charger rating", "As reported by the phone", rating)
                    }
                    val untilFull = BatteryDetailsModel.minutesUntilFull(details)
                    val leftOnBattery = BatteryDetailsModel.minutesLeftOnBattery(details)
                    when {
                        untilFull != null -> LabelValueRow(
                            "Time until full",
                            if (details.systemChargeTimeRemainingMs != null) "Android's estimate" else "At the current charging rate",
                            BatteryDetailsModel.noBreakUnits("${BatteryDetailsModel.durationText(untilFull)} est."),
                        )
                        leftOnBattery != null -> LabelValueRow(
                            "Time left",
                            "At the current drain, so it changes with use",
                            BatteryDetailsModel.noBreakUnits("${BatteryDetailsModel.durationText(leftOnBattery)} est."),
                        )
                    }
                }
            }
            item(key = "battery") {
                BatterySection("Battery") {
                    LabelValueRow("Charge now", null, BatteryDetailsModel.noBreakUnits(BatteryDetailsModel.chargeText(details.chargeMilliAmpHours)))
                    LabelValueRow(
                        "Capacity now",
                        "Worked out from the charge now and the percentage",
                        BatteryDetailsModel.capacityText(details).let {
                            if (it == BatteryDetailsModel.NOT_REPORTED) it else BatteryDetailsModel.noBreakUnits("$it est.")
                        },
                    )
                    BatteryDetailsModel.healthEstimatePercent(details, designCapacityMilliAmpHours)?.let { percent ->
                        LabelValueRow(
                            "Health estimate",
                            String.format(
                                Locale.US,
                                "Capacity now against the %,d\u00A0mAh it had new. A rough guide that moves a little with each reading.",
                                designCapacityMilliAmpHours,
                            ),
                            "About $percent% est.",
                        )
                    }
                    LabelValueRow("Temperature", null, BatteryDetailsModel.noBreakUnits(BatteryDetailsModel.temperatureText(details.temperatureTenthsC)))
                    LabelValueRow("Health", null, BatteryDetailsModel.healthLabel(details.health))
                    LabelValueRow(
                        "Charge cycles",
                        if (details.cycleCount == null) "Android 14 and later, on phones that report it" else null,
                        BatteryDetailsModel.cycleText(details.cycleCount),
                    )
                    LabelValueRow("Type", null, BatteryDetailsModel.technologyText(details.technology))
                }
            }
            item(key = "drain-warning") {
                val stackWarn = LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE
                BatterySection("Island warning") {
                    if (stackWarn) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Tokens.Gutter, vertical = Tokens.Tiny)
                                .testTag("battery-drain-warning"),
                            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                        ) {
                            Text("Warn above", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "The island pulses amber when the phone draws more than this for 10 seconds on battery",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.End,
                            ) {
                                IconButton(
                                    onClick = { onChangeDrainWarning(drainWarningMilliAmps - BatteryHistoryStore.DRAIN_WARNING_STEP_MA) },
                                    enabled = drainWarningMilliAmps > BatteryHistoryStore.MIN_DRAIN_WARNING_MA,
                                    modifier = Modifier.testTag("battery-drain-warning-down"),
                                ) {
                                    Icon(Icons.Outlined.Remove, contentDescription = "Lower the warning by 100 milliamps")
                                }
                                Text(
                                    "$drainWarningMilliAmps\u00A0mA",
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.testTag("battery-drain-warning-value"),
                                )
                                IconButton(
                                    onClick = { onChangeDrainWarning(drainWarningMilliAmps + BatteryHistoryStore.DRAIN_WARNING_STEP_MA) },
                                    enabled = drainWarningMilliAmps < BatteryHistoryStore.MAX_DRAIN_WARNING_MA,
                                    modifier = Modifier.testTag("battery-drain-warning-up"),
                                ) {
                                    Icon(Icons.Outlined.Add, contentDescription = "Raise the warning by 100 milliamps")
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Tokens.Gutter, vertical = Tokens.Tiny)
                                .testTag("battery-drain-warning"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Warn above", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "The island pulses amber when the phone draws more than this for 10 seconds on battery",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = { onChangeDrainWarning(drainWarningMilliAmps - BatteryHistoryStore.DRAIN_WARNING_STEP_MA) },
                                enabled = drainWarningMilliAmps > BatteryHistoryStore.MIN_DRAIN_WARNING_MA,
                                modifier = Modifier.testTag("battery-drain-warning-down"),
                            ) {
                                Icon(Icons.Outlined.Remove, contentDescription = "Lower the warning by 100 milliamps")
                            }
                            Text(
                                "$drainWarningMilliAmps\u00A0mA",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.testTag("battery-drain-warning-value"),
                            )
                            IconButton(
                                onClick = { onChangeDrainWarning(drainWarningMilliAmps + BatteryHistoryStore.DRAIN_WARNING_STEP_MA) },
                                enabled = drainWarningMilliAmps < BatteryHistoryStore.MAX_DRAIN_WARNING_MA,
                                modifier = Modifier.testTag("battery-drain-warning-up"),
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = "Raise the warning by 100 milliamps")
                            }
                        }
                    }
                }
            }
            if (history != null) {
                item(key = "history") {
                    BatterySection("Charge history") {
                        ChargeHistorySection(history.sessions, nowMs, zone = zone)
                    }
                }
            }
            item(key = "footnote") {
                Text(
                    text = "DriveLift reads these figures from Android every 2 seconds while this screen is open. " +
                        "A figure your phone does not report shows as Not reported.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Tokens.Small),
                )
            }
        }
    }
    if (heatSheetOpen) {
        WhyHotSheet(
            details = details,
            diagnosis = heatDiagnosis,
            loading = heatLoading,
            heatLog = heatLog,
            onRefresh = onRefreshHeat,
            onDismiss = onDismissHeatSheet,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WhyHotSheet(
    details: BatteryDetails,
    diagnosis: HeatDiagnosis?,
    loading: Boolean,
    heatLog: HeatRiseLogState?,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outline) },
    ) {
        WhyHotSheetContent(
            details = details,
            diagnosis = diagnosis,
            loading = loading,
            heatLog = heatLog,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Tokens.Edge)
                .padding(bottom = Tokens.Edge),
        )
    }
}

@Composable
internal fun WhyHotSheetContent(
    details: BatteryDetails,
    diagnosis: HeatDiagnosis?,
    loading: Boolean,
    heatLog: HeatRiseLogState?,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(Tokens.Dashboard.InnerCorner)
    val tempText = BatteryDetailsModel.noBreakUnits(BatteryDetailsModel.temperatureText(details.temperatureTenthsC))
    val offenders = remember(heatLog) { heatLog?.let(BatteryHeatModel::repeatOffenders).orEmpty() }
    Column(
        modifier = modifier.testTag("why-hot-sheet"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Medium),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            Text(
                "Why is it hot?",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            Text(
                tempText,
                style = MaterialTheme.typography.titleMedium,
                color = if ((details.temperatureTenthsC ?: 0) >= ChargerCheckModel.WARM_TENTHS_C) {
                    GlassPalette.HudAmber
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        if (loading && diagnosis == null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = Tokens.Edge),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Medium),
            ) {
                DriveLiftLoader(modifier = Modifier.size(Tokens.Icon), strokeWidth = Tokens.Stroke)
                Text("Checking heat causes...", style = MaterialTheme.typography.bodyMedium)
            }
        } else if (diagnosis != null) {
            val isMeasured = diagnosis.source == HeatSourceKind.MEASURED
            val badgeAccent = if (isMeasured) GlassPalette.PrimaryCyan else GlassPalette.HudAmber
            val badgeFill = if (isMeasured) GlassPalette.HighlightWash else GlassPalette.AmberBannerFill
            val badgeText = if (isMeasured) "Measured via Wireless debugging" else "Estimate (not measured)"
            Box(
                modifier = Modifier
                    .clip(shape)
                    .background(badgeFill, shape)
                    .border(Tokens.Hairline, badgeAccent, shape)
                    .padding(horizontal = Tokens.Medium, vertical = Tokens.Small)
                    .testTag("why-hot-source-badge"),
            ) {
                Text(
                    badgeText,
                    style = MaterialTheme.typography.labelLarge,
                    color = badgeAccent,
                )
            }
            Text(
                diagnosis.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            diagnosis.fallbackNote?.let { note ->
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (isMeasured) {
                Column(
                    modifier = Modifier.fillMaxWidth().testTag("why-hot-cpu-section"),
                    verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                ) {
                    Text("Using the processor now", style = MaterialTheme.typography.titleSmall)
                    if (diagnosis.measuredCpuUsers.isEmpty()) {
                        Text(
                            "No heavy CPU process reported right now.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        GlassPanel(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(vertical = Tokens.Tiny)) {
                                diagnosis.measuredCpuUsers.forEach { user ->
                                    LabelValueRow(
                                        title = user.label,
                                        detail = user.processName.takeIf { it != user.label },
                                        value = String.format(Locale.US, "%.1f%% CPU", user.cpuPercent),
                                    )
                                }
                            }
                        }
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth().testTag("why-hot-sensors-section"),
                    verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                ) {
                    Text("Phone heat sensors", style = MaterialTheme.typography.titleSmall)
                    if (diagnosis.thermalSensors.isEmpty()) {
                        Text(
                            "Android did not return thermal sensor readings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        GlassPanel(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(vertical = Tokens.Tiny)) {
                                diagnosis.thermalSensors.forEach { sensor ->
                                    LabelValueRow(
                                        title = sensor.type,
                                        detail = listOfNotNull(sensor.name, sensor.status).joinToString(" · "),
                                        value = BatteryDetailsModel.noBreakUnits(String.format(Locale.US, "%.1f °C", sensor.celsius)),
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().testTag("why-hot-estimate-section"),
                    verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                ) {
                    Text("Likely causes (estimate)", style = MaterialTheme.typography.titleSmall)
                    GlassPanel(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(vertical = Tokens.Tiny)) {
                            diagnosis.estimateFactors.forEach { factor ->
                                val tag = when (factor.severity) {
                                    HeatFactorSeverity.HIGH -> "High"
                                    HeatFactorSeverity.MEDIUM -> "Medium"
                                    HeatFactorSeverity.LOW -> "Low"
                                }
                                LabelValueRow(
                                    title = factor.title,
                                    detail = factor.detail,
                                    value = tag,
                                )
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(
            modifier = Modifier.fillMaxWidth().testTag("why-hot-rises-section"),
            verticalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            Text("Rises above 40 °C", style = MaterialTheme.typography.titleSmall)
            heatLog?.active?.let { active ->
                Text(
                    BatteryHeatModel.run {
                        BatteryDetailsModel.noBreakUnits(
                            String.format(Locale.US, "Hot now: peak %.1f °C", active.peakTenthsC / 10.0),
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = GlassPalette.HudAmber,
                )
            }
            Column(
                modifier = Modifier.fillMaxWidth().testTag("why-hot-repeat-offenders"),
                verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            ) {
                if (offenders.isEmpty()) {
                    Text(
                        "No rises above 40 °C recorded yet. DriveLift logs them from the battery readings the island already takes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    GlassPanel(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(vertical = Tokens.Tiny)) {
                            offenders.take(6).forEach { offender ->
                                val countLabel = if (offender.count == 1) "1 rise" else "${offender.count} rises"
                                LabelValueRow(
                                    title = offender.name,
                                    detail = countLabel,
                                    value = BatteryDetailsModel.noBreakUnits(
                                        String.format(Locale.US, "Peak %.1f °C", offender.maxPeakTenthsC / 10.0),
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
        OutlinedButton(
            onClick = onRefresh,
            enabled = !loading,
            border = BorderStroke(Tokens.Hairline, MaterialTheme.colorScheme.outline),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = Tokens.TouchTarget)
                .testTag("why-hot-refresh"),
        ) {
            Text(if (loading) "Checking..." else "Check again", color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun BatterySection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = Tokens.Small).semantics { heading() },
        )
        GlassPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(vertical = Tokens.Small)) { content() }
        }
    }
}

/** Mock 03a & 11a hero: shared ring gauge beside headline + 3 live stat tiles below. */
@Composable
internal fun ChargingRingHeroCard(
    details: BatteryDetails,
    modifier: Modifier = Modifier,
    onWhyHot: (() -> Unit)? = null,
) {
    val spoken = BatteryDetailsModel.spokenSummary(details)
    val stacked = LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE
    val percent = details.percent
    val ringAccent = when (BatteryDetailsModel.liquidTone(details)) {
        BatteryLiquidTone.HOT -> DashboardAccent.AMBER
        BatteryLiquidTone.CHARGING -> DashboardAccent.GREEN
        BatteryLiquidTone.LOW -> DashboardAccent.AMBER
        BatteryLiquidTone.NORMAL -> DashboardAccent.CYAN
    }
    val headline = when {
        BatteryDetailsModel.minutesUntilFull(details) != null ->
            BatteryDetailsModel.noBreakUnits("${BatteryDetailsModel.durationText(BatteryDetailsModel.minutesUntilFull(details)!!)} until full est.")
        BatteryDetailsModel.minutesLeftOnBattery(details) != null ->
            BatteryDetailsModel.noBreakUnits("${BatteryDetailsModel.durationText(BatteryDetailsModel.minutesLeftOnBattery(details)!!)} left est.")
        else -> BatteryDetailsModel.headlineDetail(details)
    }
    val currentVal = details.currentMilliAmps?.let { BatteryDetailsModel.noBreakUnits(BatteryDetailsModel.currentText(it)) }
    val powerVal = BatteryDetailsModel.powerWatts(details)?.let { BatteryDetailsModel.noBreakUnits(BatteryDetailsModel.powerText(details)) }
    val tempVal = details.temperatureTenthsC?.let {
        BatteryDetailsModel.temperatureText(it).takeIf { s -> s != BatteryDetailsModel.NOT_REPORTED }?.let(BatteryDetailsModel::noBreakUnits)
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
        DashboardCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("battery-hero")
                .clearAndSetSemantics { contentDescription = spoken },
        ) {
            if (stacked) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                ) {
                    DashboardRingGauge(
                        centerLabel = BatteryDetailsModel.percentText(details),
                        fraction = percent?.let { (it / 100f).coerceIn(0f, 1f) },
                        accent = ringAccent,
                        state = if (percent != null) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                        size = Tokens.Dashboard.RingHero,
                        strokeWidth = Tokens.Dashboard.RingStroke,
                        centerTextModifier = Modifier.testTag("battery-percent"),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (details.isCharging) Icons.Outlined.BatteryChargingFull else Icons.Outlined.BatteryFull,
                            contentDescription = null,
                            tint = if (details.isCharging) GlassPalette.SuccessGreen else GlassPalette.PrimaryCyan,
                            modifier = Modifier.size(Tokens.Cockpit.BatteryStatusIcon),
                        )
                        Spacer(Modifier.width(Tokens.Snug))
                        Text(BatteryDetailsModel.statusLabel(details), style = MaterialTheme.typography.titleSmall)
                    }
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("battery-headline"),
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Gutter),
                ) {
                    DashboardRingGauge(
                        centerLabel = BatteryDetailsModel.percentText(details),
                        fraction = percent?.let { (it / 100f).coerceIn(0f, 1f) },
                        accent = ringAccent,
                        state = if (percent != null) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                        size = Tokens.Dashboard.RingHero,
                        strokeWidth = Tokens.Dashboard.RingStroke,
                        centerTextModifier = Modifier.testTag("battery-percent"),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (details.isCharging) Icons.Outlined.BatteryChargingFull else Icons.Outlined.BatteryFull,
                                contentDescription = null,
                                tint = if (details.isCharging) GlassPalette.SuccessGreen else GlassPalette.PrimaryCyan,
                                modifier = Modifier.size(Tokens.Cockpit.BatteryStatusIcon),
                            )
                            Spacer(Modifier.width(Tokens.Snug))
                            Text(BatteryDetailsModel.statusLabel(details), style = MaterialTheme.typography.titleSmall)
                        }
                        Text(
                            text = headline,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("battery-headline"),
                        )
                        Text(
                            text = BatteryDetailsModel.plugLabel(details.plug),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        val tempColor = if ((details.temperatureTenthsC ?: 0) >= ChargerCheckModel.WARM_TENTHS_C) {
            GlassPalette.HudAmber
        } else {
            MaterialTheme.colorScheme.onSurface
        }
        if (stacked) {
            DashboardStatTile(
                value = currentVal ?: "No data",
                label = "Current",
                state = if (currentVal != null) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                modifier = Modifier.fillMaxWidth(),
            )
            DashboardStatTile(
                value = powerVal ?: "No data",
                label = "Power",
                valueColor = GlassPalette.PrimaryCyan,
                state = if (powerVal != null) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                modifier = Modifier.fillMaxWidth(),
            )
            DashboardStatTile(
                value = tempVal ?: "No data",
                label = "Temperature",
                valueColor = tempColor,
                state = if (tempVal != null) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                DashboardStatTile(
                    value = currentVal ?: "--",
                    label = "Current",
                    vertical = true,
                    state = if (currentVal != null) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                DashboardStatTile(
                    value = powerVal ?: "--",
                    label = "Power",
                    valueColor = GlassPalette.PrimaryCyan,
                    vertical = true,
                    state = if (powerVal != null) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                DashboardStatTile(
                    value = tempVal ?: "--",
                    label = "Temp",
                    valueColor = tempColor,
                    vertical = true,
                    state = if (tempVal != null) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
        if (onWhyHot != null) {
            OutlinedButton(
                onClick = onWhyHot,
                border = BorderStroke(Tokens.Hairline, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Tokens.TouchTarget)
                    .testTag("battery-why-hot-button"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Thermostat,
                    contentDescription = null,
                    tint = GlassPalette.HudAmber,
                    modifier = Modifier.size(Tokens.IconSmall),
                )
                Spacer(Modifier.width(Tokens.Small))
                Text("Why is it hot?", color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/** The lead element: the battery as a liquid that fills to the percentage and moves while charging. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChargingLiquidCard(details: BatteryDetails, modifier: Modifier = Modifier) {
    val spoken = BatteryDetailsModel.spokenSummary(details)
    val onLiquid = TextStyle(shadow = Shadow(color = GlassPalette.ChargeTextShadow, blurRadius = 8f))
    GlassSurface(
        level = GlassLevel.Hero,
        modifier = modifier
            .fillMaxWidth()
            .testTag("battery-hero")
            .clearAndSetSemantics { contentDescription = spoken },
    ) {
        Box(Modifier.fillMaxWidth().defaultMinSize(minHeight = Tokens.Cockpit.BatteryHeroMinHeight)) {
            ChargingLiquid(details = details, modifier = Modifier.matchParentSize().testTag("battery-liquid"))
            Column(
                modifier = Modifier.fillMaxWidth().padding(Tokens.Gutter),
                verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (details.isCharging) Icons.Outlined.BatteryChargingFull else Icons.Outlined.BatteryFull,
                        contentDescription = null,
                        tint = if (details.isCharging) GlassPalette.SuccessGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(Tokens.Cockpit.BatteryStatusIcon),
                    )
                    Spacer(Modifier.width(Tokens.Snug))
                    Text(
                        text = BatteryDetailsModel.statusLabel(details),
                        style = MaterialTheme.typography.titleSmall.merge(onLiquid),
                    )
                }
                Text(
                    text = BatteryDetailsModel.percentText(details),
                    style = MaterialTheme.typography.displayMedium.merge(onLiquid),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("battery-percent"),
                )
                Text(
                    text = BatteryDetailsModel.headlineDetail(details),
                    style = MaterialTheme.typography.bodyMedium.merge(onLiquid),
                    modifier = Modifier.testTag("battery-headline"),
                )
                Spacer(Modifier.size(Tokens.Small))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Section),
                    verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                ) {
                    HeroFigure("Voltage", BatteryDetailsModel.voltageText(details.voltageMilliVolts), onLiquid)
                    HeroFigure("Power", BatteryDetailsModel.powerText(details), onLiquid)
                    HeroFigure("Temperature", BatteryDetailsModel.temperatureText(details.temperatureTenthsC), onLiquid)
                }
            }
        }
    }
}

@Composable
private fun HeroFigure(label: String, value: String, onLiquid: TextStyle) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall.merge(onLiquid))
        Text(value, style = MaterialTheme.typography.titleMedium.merge(onLiquid))
    }
}

private data class BubbleSeed(val x: Float, val offset: Float, val radius: Float, val speed: Int)

/**
 * The liquid itself. While the phone charges (and animations are on) one looping value moves the
 * two waves and lifts the bubbles; it is read only while drawing, so nothing recomposes per frame.
 * Otherwise the liquid rests: same level, still surface, no bubbles.
 */
@Composable
internal fun ChargingLiquid(details: BatteryDetails, modifier: Modifier = Modifier) {
    val reducedMotion = LocalReducedMotion.current
    val moving = BatteryDetailsModel.liquidMoves(details, reducedMotion)
    val level by animateFloatAsState(
        targetValue = BatteryDetailsModel.liquidLevel(details),
        animationSpec = AppMotion.spec(Tokens.Motion.PROGRESS),
        label = "battery_liquid_level",
    )
    val phase: State<Float> = if (moving) {
        rememberInfiniteTransition(label = "battery_liquid").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = Tokens.Cockpit.BATTERY_WAVE_PERIOD_MS, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "battery_liquid_phase",
        )
    } else {
        remember { mutableFloatStateOf(RESTING_PHASE) }
    }
    val (top, deep) = liquidColors(BatteryDetailsModel.liquidTone(details))
    val bubbleCount = if (moving) BatteryDetailsModel.bubbleCount(details) else 0
    val seeds = remember(bubbleCount) { bubbleSeeds(bubbleCount) }
    val density = LocalDensity.current
    val amplitude = with(density) { Tokens.Cockpit.BatteryWaveAmplitude.toPx() }
    val minRadius = with(density) { Tokens.Cockpit.BatteryBubbleMinRadius.toPx() }
    val maxRadius = with(density) { Tokens.Cockpit.BatteryBubbleMaxRadius.toPx() }

    Canvas(modifier) {
        if (level <= 0f) return@Canvas
        val p = phase.value
        val surfaceY = size.height * (1f - level)
        val turn = 2f * PI.toFloat() * p
        drawPath(
            path = wavePath(size, surfaceY - amplitude * 0.4f, amplitude * 0.8f, waves = 1.4f, shift = -turn + PI.toFloat() / 2f),
            color = top.copy(alpha = top.alpha * BACK_WAVE_ALPHA),
        )
        drawPath(
            path = wavePath(size, surfaceY, amplitude, waves = 1f, shift = turn),
            brush = Brush.verticalGradient(
                colors = listOf(top, deep),
                startY = (surfaceY - amplitude).coerceAtLeast(0f),
                endY = size.height,
            ),
        )
        val rise = (size.height - surfaceY).coerceAtLeast(0f)
        for (seed in seeds) {
            val t = (p * seed.speed + seed.offset) % 1f
            val y = size.height - t * rise
            val x = seed.x * size.width + sin(turn * 2f + seed.offset * 6f) * amplitude * 0.6f
            // Bubbles fade out as they reach the surface.
            val fade = (1f - t).coerceIn(0f, 1f)
            drawCircle(
                color = GlassPalette.ChargeBubble.copy(alpha = GlassPalette.ChargeBubble.alpha * fade),
                radius = minRadius + (maxRadius - minRadius) * seed.radius,
                center = Offset(x, y),
            )
        }
    }
}

private fun wavePath(size: Size, surfaceY: Float, amplitude: Float, waves: Float, shift: Float): Path {
    val path = Path()
    path.moveTo(0f, size.height)
    val steps = WAVE_STEPS
    for (i in 0..steps) {
        val x = size.width * i / steps
        val angle = 2f * PI.toFloat() * waves * (x / size.width.coerceAtLeast(1f)) + shift
        path.lineTo(x, surfaceY + sin(angle) * amplitude)
    }
    path.lineTo(size.width, size.height)
    path.close()
    return path
}

private fun liquidColors(tone: BatteryLiquidTone): Pair<Color, Color> = when (tone) {
    BatteryLiquidTone.CHARGING -> GlassPalette.ChargeLiquidChargingTop to GlassPalette.ChargeLiquidChargingDeep
    BatteryLiquidTone.NORMAL -> GlassPalette.ChargeLiquidNormalTop to GlassPalette.ChargeLiquidNormalDeep
    BatteryLiquidTone.LOW -> GlassPalette.ChargeLiquidLowTop to GlassPalette.ChargeLiquidLowDeep
    BatteryLiquidTone.HOT -> GlassPalette.ChargeLiquidHotTop to GlassPalette.ChargeLiquidHotDeep
}

/** Fixed, evenly spread bubble positions (golden-ratio steps), so the picture is the same every time. */
private fun bubbleSeeds(count: Int): List<BubbleSeed> = List(count) { i ->
    BubbleSeed(
        x = (0.12f + i * GOLDEN_STEP) % 1f * 0.84f + 0.08f,
        offset = (i * 0.37f) % 1f,
        radius = (i * 0.53f) % 1f,
        speed = 1 + i % 2,
    )
}

private const val RESTING_PHASE = 0.15f
private const val BACK_WAVE_ALPHA = 0.45f
private const val WAVE_STEPS = 48
private const val GOLDEN_STEP = 0.618f
