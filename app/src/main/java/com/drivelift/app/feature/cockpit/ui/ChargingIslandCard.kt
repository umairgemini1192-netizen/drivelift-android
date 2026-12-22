package com.drivelift.app.feature.cockpit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.drivelift.app.feature.cockpit.alerts.CockpitSystemAlert
import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsModel
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsReader
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryModel
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryState
import com.drivelift.app.feature.cockpit.hardware.BatteryTimelineModel
import com.drivelift.app.Graph
import androidx.compose.runtime.collectAsState
import com.drivelift.app.ui.CockpitLivePalette
import com.drivelift.app.ui.DashboardAccent
import com.drivelift.app.ui.DashboardGlowChart
import com.drivelift.app.ui.DashboardPartState
import com.drivelift.app.ui.DashboardRingGauge
import com.drivelift.app.ui.DashboardVerticalPillBars
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.GlowSeries
import com.drivelift.app.ui.PillBarColumn
import com.drivelift.app.ui.Tokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.util.Locale

/** What the island's charging card says, worked out without Android so every rule is unit tested. */
data class ChargingIslandFigures(
    val title: String,
    val percentText: String,
    /** "45 min until full", or null when neither Android nor the charge rate gives an estimate. */
    val untilFullText: String?,
    /** "+2,583 mA" going into the battery, or null when the phone does not report it. */
    val currentText: String?,
    val voltageText: String?,
    val powerText: String?,
    val temperatureText: String?,
    val spokenSummary: String,
)

/**
 * Rules for the island's charging card (owner request, 12 December 2026). The card reads the same
 * battery figures as the Battery screen; until the first reading arrives it uses the charging
 * alert's own level. A figure the phone does not report is left off the card, not shown as a dash.
 */
/** The card's lines about past charges and time left, ready to show. */
data class ChargingIslandHistoryLines(
    val timeLeft: String?,
    val lastCharge: String?,
    val recent: List<String>,
)

object ChargingIslandCardModel {
    /** Below this many milliamps either way, a full battery counts as resting. */
    private const val FULL_FLOW_MIN_MA = 50


    /**
     * Time left on battery (only while off the charger), the last charge, and up to seven recent
     * charges, from the history kept on the phone since this build.
     */
    fun historyLines(history: BatteryHistoryState, card: BatteryDetails, nowMs: Long): ChargingIslandHistoryLines {
        val timeLeft = if (BatteryHistoryModel.isOnCharger(card)) {
            null
        } else {
            BatteryHistoryModel.minutesLeftOnBattery(history, nowMs, card)?.let(BatteryHistoryModel::timeLeftText)
        }
        val last = BatteryHistoryModel.lastCharge(history)?.let {
            "${BatteryHistoryModel.whenText(it.startMs, nowMs)}, ${BatteryHistoryModel.sessionSummary(it)}"
        }
        val recent = BatteryHistoryModel.recent(history).drop(1).map { BatteryHistoryModel.sessionLine(it, nowMs) }
        return ChargingIslandHistoryLines(timeLeft = timeLeft, lastCharge = last, recent = recent)
    }

    /** The battery the card draws: the live reading, with the alert filling in what it lacks. */
    fun cardDetails(alert: CockpitSystemAlert.BatteryCharging, details: BatteryDetails?): BatteryDetails {
        val base = details ?: BatteryDetails.Unknown
        return base.copy(
            percent = base.percent ?: alert.percent.coerceIn(0, 100),
            status = if (base.status == BatteryChargeStatus.UNKNOWN) BatteryChargeStatus.CHARGING else base.status,
        )
    }

    fun figures(alert: CockpitSystemAlert.BatteryCharging, details: BatteryDetails?): ChargingIslandFigures {
        val card = cardDetails(alert, details)
        val title = when {
            // Owner report, 19 December 2026: "Battery full" beside -4,687 mA and 20.4 W read as a
            // contradiction. Full on the charger, the title now says which way the current flows.
            card.status == BatteryChargeStatus.FULL -> when {
                (card.currentMilliAmps ?: 0) > FULL_FLOW_MIN_MA -> "Full, still topping up"
                (card.currentMilliAmps ?: 0) < -FULL_FLOW_MIN_MA -> "Full, phone using battery"
                else -> "Battery full"
            }
            !card.isCharging -> BatteryDetailsModel.statusLabel(card)
            alert.isFastCharging -> "Fast charging"
            else -> "Charging"
        }
        val untilFullMinutes = BatteryDetailsModel.minutesUntilFull(card)
            ?: alert.estimatedFullMinutes?.takeIf { it > 0 && card.isCharging && (card.percent ?: 0) < 100 }
        val untilFull = untilFullMinutes?.let { "${BatteryDetailsModel.durationText(it)} until full" }
        val current = card.currentMilliAmps?.let(BatteryDetailsModel::currentText)
        val voltage = card.voltageMilliVolts?.let(BatteryDetailsModel::voltageText)
        val power = BatteryDetailsModel.powerWatts(card)?.let { BatteryDetailsModel.powerText(card) }
        val temperature = card.temperatureTenthsC
            ?.let(BatteryDetailsModel::temperatureText)
            ?.takeIf { it != BatteryDetailsModel.NOT_REPORTED }
        val spoken = buildString {
            append("Battery ")
            append(BatteryDetailsModel.percentText(card).removeSuffix("%"))
            append(" percent, ")
            append(title.lowercase(Locale.US))
            untilFull?.let { append(", ").append(it) }
            card.currentMilliAmps?.takeIf { it != 0 }?.let { append(", ").append(it).append(" milliamps") }
            BatteryDetailsModel.powerWatts(card)?.let { append(String.format(Locale.US, ", %.1f watts", it)) }
        }
        return ChargingIslandFigures(
            title = title,
            percentText = BatteryDetailsModel.percentText(card),
            untilFullText = untilFull,
            currentText = current,
            voltageText = voltage,
            powerText = power,
            temperatureText = temperature,
            spokenSummary = spoken,
        )
    }
}

/**
 * The charging card on the island, reading the battery about once a second while it shows. It
 * leaves the screen with the charging alert (a few seconds), or sooner when the owner taps it.
 */
@Composable
fun LiveChargingIslandCard(
    alert: CockpitSystemAlert.BatteryCharging,
    onCollapse: () -> Unit,
    onOpenDetails: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val cockpit = remember(context) { runCatching { Graph.get(context).cockpit }.getOrNull() }
    val sharedDetails by (cockpit?.liveBatteryDetails ?: remember { MutableStateFlow(BatteryDetails.Unknown) }).collectAsState()
    var fallbackDetails by remember(context) {
        mutableStateOf(if (cockpit == null) runCatching { BatteryDetailsReader.read(context) }.getOrNull() else null)
    }
    val details = if (cockpit != null && sharedDetails != BatteryDetails.Unknown) sharedDetails else fallbackDetails
    val historyFlow = remember(cockpit) { cockpit?.batteryHistory?.state }
    val history = historyFlow?.collectAsState()?.value
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    // The island is only hidden with the screen off, so stop reading the battery there by hand.
    val screenOnFlow = remember(cockpit) { cockpit?.telemetryMonitor?.isScreenOn }
    val screenOn by (screenOnFlow ?: remember { MutableStateFlow(true) }).collectAsState()
    LaunchedEffect(context, screenOn, cockpit) {
        if (!screenOn) return@LaunchedEffect
        while (true) {
            if (cockpit != null) {
                withContext(Dispatchers.Default) { runCatching { cockpit.refreshLiveBattery() } }
            } else {
                fallbackDetails = withContext(Dispatchers.Default) {
                    runCatching { BatteryDetailsReader.read(context) }.getOrNull()
                } ?: fallbackDetails
            }
            nowMs = System.currentTimeMillis()
            delay(Tokens.Cockpit.CHARGING_ISLAND_REFRESH_MS)
        }
    }
    ChargingIslandCard(
        alert = alert,
        details = details,
        onCollapse = onCollapse,
        onOpenDetails = onOpenDetails,
        modifier = modifier,
        history = history,
        nowMs = nowMs,
    )
}

/** The charging card for given figures, without reading the phone (screenshots and tests). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChargingIslandCard(
    alert: CockpitSystemAlert.BatteryCharging,
    details: BatteryDetails?,
    onCollapse: () -> Unit,
    onOpenDetails: () -> Unit,
    modifier: Modifier = Modifier,
    history: BatteryHistoryState? = null,
    nowMs: Long = System.currentTimeMillis(),
) {
    val card = ChargingIslandCardModel.cardDetails(alert, details)
    val historyLines = history?.let { ChargingIslandCardModel.historyLines(it, card, nowMs) }
    val figures = ChargingIslandCardModel.figures(alert, details)
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val width = minOf(
        Tokens.Cockpit.ExpandedMaxWidth,
        (screenWidth - Tokens.Cockpit.MorphBackdropHorizontalPad * 2).coerceAtLeast(Tokens.Cockpit.PillMinWidth),
    )
    val shape = RoundedCornerShape(Tokens.Cockpit.MorphExpandedCornerRadius)
    val onLiquid = TextStyle(
        color = CockpitLivePalette.White,
        shadow = Shadow(color = GlassPalette.ChargeTextShadow, blurRadius = 8f),
    )
    Box(
        modifier = modifier
            .width(width)
            .defaultMinSize(minHeight = Tokens.Cockpit.ChargingIslandMinHeight)
            .clip(shape)
            .background(CockpitLivePalette.Oled)
            .clickable(onClickLabel = "Close the battery card", onClick = onCollapse)
            .testTag("cockpit-charging-card"),
    ) {
        // Same liquid as the Battery screen: level and colour from the charge, still with reduced motion.
        ChargingLiquid(details = card, modifier = Modifier.matchParentSize().testTag("cockpit-charging-card-liquid"))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Tokens.Gutter, end = Tokens.Tiny, top = Tokens.Medium, bottom = Tokens.Medium),
            verticalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clearAndSetSemantics { contentDescription = figures.spokenSummary },
                    verticalArrangement = Arrangement.spacedBy(Tokens.Hairline),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.BatteryChargingFull,
                            contentDescription = null,
                            tint = GlassPalette.SuccessGreen,
                            modifier = Modifier.size(Tokens.Cockpit.BatteryStatusIcon),
                        )
                        Spacer(Modifier.width(Tokens.Snug))
                        Text(
                            text = figures.title,
                            style = MaterialTheme.typography.titleSmall.merge(onLiquid),
                            modifier = Modifier.testTag("cockpit-charging-card-title"),
                        )
                    }
                    figures.untilFullText?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall.merge(onLiquid),
                            modifier = Modifier.testTag("cockpit-charging-card-until-full"),
                        )
                    }
                }
                IconButton(
                    onClick = onOpenDetails,
                    modifier = Modifier.size(Tokens.TouchTarget).testTag("cockpit-charging-card-open"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = "Open battery details",
                        tint = CockpitLivePalette.White,
                    )
                }
            }
            // Mock 04 top 2-col row: compact ring gauge beside 6-hour glow chart.
            val sixHourLevels = remember(history, nowMs) {
                val start = nowMs - 6L * BatteryTimelineModel.HOUR_MS
                val line = history?.let { BatteryTimelineModel.levelLine(it.levels, start, nowMs) }.orEmpty()
                if (line.isEmpty()) emptyList()
                else (0..6).map { offset ->
                    val t = start + offset * BatteryTimelineModel.HOUR_MS
                    BatteryTimelineModel.levelAt(line, t)?.let { (it / 100f).coerceIn(0f, 1f) }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(end = Tokens.Medium),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                DashboardRingGauge(
                    centerLabel = figures.percentText,
                    fraction = BatteryDetailsModel.liquidLevel(card),
                    accent = if (card.isCharging) DashboardAccent.GREEN else DashboardAccent.CYAN,
                    size = Tokens.Dashboard.RingCompact,
                    strokeWidth = Tokens.Dashboard.RingCompactStroke,
                    centerTextModifier = Modifier.testTag("cockpit-charging-card-percent"),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.Hairline)) {
                    Text("Last 6 h", style = MaterialTheme.typography.labelSmall.merge(onLiquid))
                    DashboardGlowChart(
                        series = listOf(GlowSeries("Level", DashboardAccent.CYAN, sixHourLevels)),
                        xLabels = emptyList(),
                        yLabels = emptyList(),
                        compact = true,
                        onSelectIndex = null,
                        state = if (sixHourLevels.any { it != null }) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                    )
                }
            }
            val shown = listOfNotNull(
                figures.currentText?.let { "Current" to it },
                figures.voltageText?.let { "Voltage" to it },
                figures.powerText?.let { "Power" to it },
                figures.temperatureText?.let { "Temp" to it },
            )
            if (shown.isNotEmpty()) {
                val tileShape = RoundedCornerShape(Tokens.Dashboard.InnerCorner)
                FlowRow(
                    modifier = Modifier.padding(end = Tokens.Medium).testTag("cockpit-charging-card-figures"),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                    verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                ) {
                    shown.forEach { (label, value) ->
                        Column(
                            modifier = Modifier
                                .clip(tileShape)
                                .background(GlassPalette.ChartBacking, tileShape)
                                .border(Tokens.Hairline, GlassPalette.WellEdge, tileShape)
                                .padding(horizontal = Tokens.Small, vertical = Tokens.Tiny),
                        ) {
                            Text(label, style = MaterialTheme.typography.labelSmall.merge(onLiquid), maxLines = 1)
                            // Keep value and unit on one line so a unit never wraps alone.
                            Text(
                                text = value,
                                style = MaterialTheme.typography.titleSmall.merge(onLiquid),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
            if (history != null && historyLines != null) {
                Column(
                    modifier = Modifier.padding(end = Tokens.Medium).testTag("cockpit-charging-card-history"),
                    verticalArrangement = Arrangement.spacedBy(Tokens.GridGap),
                ) {
                    historyLines.timeLeft?.let { line ->
                        val estLine = if (line.contains(" at your current use")) {
                            line.replace(" at your current use", " est. at your current use")
                        } else {
                            "$line est."
                        }
                        Text(
                            text = BatteryDetailsModel.noBreakUnits(estLine),
                            style = MaterialTheme.typography.bodyMedium.merge(onLiquid),
                            modifier = Modifier.testTag("cockpit-charging-card-time-left"),
                        )
                    }
                    if (history.sessions.isNotEmpty()) {
                        val stripColumns = remember(history.sessions) {
                            history.sessions.take(BatteryHistoryModel.RECENT_COUNT).asReversed().mapIndexed { idx, s ->
                                PillBarColumn(
                                    label = "${idx + 1}",
                                    primaryFraction = ((s.endPercent - s.startPercent).coerceIn(0, 100) / 100f).coerceAtLeast(0.08f),
                                    contentDescription = BatteryHistoryModel.sessionSummary(s),
                                )
                            }
                        }
                        Text("Recent charges", style = MaterialTheme.typography.labelSmall.merge(onLiquid))
                        DashboardVerticalPillBars(
                            columns = stripColumns,
                            primaryAccent = DashboardAccent.GREEN,
                            compact = true,
                        )
                    }
                    historyLines.lastCharge?.let {
                        Text("Last charge", style = MaterialTheme.typography.labelSmall.merge(onLiquid))
                        Text(
                            text = BatteryDetailsModel.noBreakUnits(it),
                            style = MaterialTheme.typography.bodyMedium.merge(onLiquid),
                            modifier = Modifier.testTag("cockpit-charging-card-last-charge"),
                        )
                    }
                    if (historyLines.recent.isNotEmpty()) {
                        historyLines.recent.forEach { line ->
                            Text(
                                text = BatteryDetailsModel.noBreakUnits(line),
                                style = MaterialTheme.typography.bodySmall.merge(onLiquid),
                                modifier = Modifier.testTag("cockpit-charging-card-recent"),
                            )
                        }
                    }
                    Text(
                        text = "See every charge on the Battery screen",
                        style = MaterialTheme.typography.labelLarge.merge(onLiquid),
                        modifier = Modifier
                            .defaultMinSize(minHeight = Tokens.TouchTarget)
                            .clickable(onClickLabel = "Open the Battery screen", onClick = onOpenDetails)
                            .padding(vertical = Tokens.Small)
                            .testTag("cockpit-charging-card-see-all"),
                    )
                }
            }
        }
    }
}
