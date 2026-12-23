package com.drivelift.app.feature.cockpit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.DeviceThermostat
import androidx.compose.material.icons.outlined.NetworkCell
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import com.drivelift.app.feature.cockpit.hardware.AppBatteryModel
import com.drivelift.app.feature.cockpit.hardware.AppUsageSnapshot
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsModel
import com.drivelift.app.feature.cockpit.hardware.BatteryHabitsModel
import com.drivelift.app.feature.cockpit.hardware.BatteryHabitsSummary
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryModel
import com.drivelift.app.feature.cockpit.hardware.BatterySettingsTarget
import com.drivelift.app.feature.cockpit.hardware.BatteryTimelineModel
import com.drivelift.app.feature.cockpit.hardware.ChargeSession
import com.drivelift.app.feature.cockpit.hardware.ChargerCheck
import com.drivelift.app.feature.cockpit.hardware.ChargerCheckModel
import com.drivelift.app.feature.cockpit.hardware.ChargerSpeed
import com.drivelift.app.feature.cockpit.hardware.DayBucket
import com.drivelift.app.feature.cockpit.hardware.HourBucket
import com.drivelift.app.feature.cockpit.hardware.LevelSample
import com.drivelift.app.feature.cockpit.hardware.ScreenDrain
import com.drivelift.app.ui.DashboardAccent
import com.drivelift.app.ui.DashboardCard
import com.drivelift.app.ui.DashboardGlowChart
import com.drivelift.app.ui.DashboardPartState
import com.drivelift.app.ui.DashboardStatTile
import com.drivelift.app.ui.DashboardVerticalPillBars
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LabelValueRow
import com.drivelift.app.ui.PillBarColumn
import com.drivelift.app.ui.GlowSeries
import com.drivelift.app.ui.Tokens
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Android's own per-app figures, as the Battery screen shows them. */
sealed interface AndroidFiguresState {
    data object Idle : AndroidFiguresState
    data object Loading : AndroidFiguresState
    data class Loaded(val rows: List<Pair<String, String>>) : AndroidFiguresState
    data class Failed(val message: String) : AndroidFiguresState
}

/** Everything the Apps section needs. Null [snapshot] with access means it is still reading. */
data class AppsSectionState(
    val hasUsageAccess: Boolean = false,
    val snapshot: AppUsageSnapshot? = null,
    val androidFigures: AndroidFiguresState = AndroidFiguresState.Idle,
)

/** Plain-language text for the 24-hour view, kept pure so tests can read it. */
object BatteryIntelligenceText {
    fun hourLabel(startMs: Long, zone: ZoneId, is24Hour: Boolean = false): String =
        Instant.ofEpochMilli(startMs).atZone(zone)
            .format(DateTimeFormatter.ofPattern(if (is24Hour) "HH:00" else "h a", Locale.US))

    /** "9 PM to 10 PM". */
    fun hourRange(startMs: Long, zone: ZoneId, is24Hour: Boolean = false): String =
        "${hourLabel(startMs, zone, is24Hour)} to ${hourLabel(startMs + BatteryTimelineModel.HOUR_MS, zone, is24Hour)}"

    /** "Used 46% and charged 30% in the last 24 hours." */
    fun dayTotals(hours: List<HourBucket>): String {
        val used = hours.sumOf { it.drainedPercent }
        val charged = hours.sumOf { it.chargedPercent }
        return "Used $used% and charged $charged% in the last 24 hours."
    }

    /** "Last 24 h on battery: 6.1%/h screen on, 0.8%/h standby." Null until either is known. */
    fun screenRates(drain: ScreenDrain): String? {
        val on = drain.screenOnPerHour
        val off = drain.screenOffPerHour
        return when {
            on != null && off != null -> "Last 24 h on battery: ${rate(on)}/h screen on, ${rate(off)}/h standby."
            on != null -> "Last 24 h on battery: ${rate(on)}/h screen on."
            off != null -> "Last 24 h on battery: ${rate(off)}/h standby."
            else -> null
        }
    }

    private fun rate(value: Double) = String.format(Locale.US, "%.1f%%", value)

    /** "9 PM to 10 PM: used 9%, mostly YouTube". */
    fun busyHourLine(hour: HourBucket, app: String?, zone: ZoneId, is24Hour: Boolean = false): String = buildString {
        append(hourRange(hour.startMs, zone, is24Hour))
        append(": used ${hour.drainedPercent}%")
        if (hour.drainedScreenOn == 0) append(", screen off") else if (app != null) append(", mostly $app")
    }

    const val READOUT_HINT = "Tap or drag across the chart to see any hour."

    /**
     * What one hour did, for the readout under the chart: "Battery 84% to 78%. Used 6%: 5% with the
     * screen on, 1% with it off. Mostly YouTube on screen."
     */
    fun hourReadout(hour: HourBucket, fromPercent: Int?, toPercent: Int?, app: String?, recorded: Boolean): String {
        if (!recorded || fromPercent == null && toPercent == null) {
            return "No readings for this hour. DriveLift had not started recording yet."
        }
        val parts = mutableListOf<String>()
        val from = fromPercent ?: toPercent
        val to = toPercent ?: fromPercent
        parts += if (from == to) "Battery stayed at $to%." else "Battery $from% to $to%."
        if (hour.chargedPercent > 0) parts += "Charged ${hour.chargedPercent}%."
        val on = hour.drainedScreenOn
        val off = hour.drainedScreenOff
        when {
            on > 0 && off > 0 -> parts += "Used ${on + off}%: $on% with the screen on, $off% with it off."
            on > 0 -> parts += "Used $on%, all with the screen on."
            off > 0 -> parts += "Used $off%, all with the screen off."
        }
        if (on > 0 && app != null) parts += "Mostly $app on screen."
        return parts.joinToString(" ")
    }

    fun dayTitle(date: LocalDate, today: LocalDate): String = when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> date.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.US))
    }

    /** Spoken summary of the chart for screen readers. */
    fun chartDescription(hours: List<HourBucket>, zone: ZoneId): String {
        val busiest = BatteryTimelineModel.busiestHours(hours, 1).firstOrNull()
        return buildString {
            append("Chart of the last 24 hours. ")
            append(dayTotals(hours))
            if (busiest != null) append(" Most used ${hourRange(busiest.startMs, zone)}, ${busiest.drainedPercent} percent.")
        }
    }
}

/** The charger verdict: a coloured badge with what it means and the figures behind it. */
@Composable
internal fun ChargerCheckPanel(check: ChargerCheck) {
    val tone = when (check.speed) {
        ChargerSpeed.PEAK -> GlassPalette.SuccessGreen
        ChargerSpeed.OPTIMAL -> GlassPalette.HudElectricCyan
        ChargerSpeed.MODERATE -> GlassPalette.HudAmber
        ChargerSpeed.SLOW -> GlassPalette.HudCoral
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Tokens.Gutter, vertical = Tokens.Tiny)
            .testTag("battery-charger-check"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = ChargerCheckModel.badge(check.speed),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = tone,
                modifier = Modifier
                    .background(tone.copy(alpha = BADGE_FILL_ALPHA), RoundedCornerShape(Tokens.Cockpit.BatteryBadgeRadius))
                    .padding(horizontal = Tokens.Snug, vertical = Tokens.Hairline)
                    .testTag("battery-charger-badge"),
            )
            Spacer(Modifier.width(Tokens.Snug))
            Text(ChargerCheckModel.headlineWithoutBadge(check), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        }
        Text(
            check.detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    check.nowWatts?.let { LabelValueRow("Going in now", "Into the battery", ChargerCheckModel.watts(it)) }
    check.peakWatts?.let { LabelValueRow("Peak this charge", "The most so far since you plugged in", ChargerCheckModel.watts(it)) }
    check.ratingWatts?.let { LabelValueRow("Charger's max", "As the phone reports it", ChargerCheckModel.watts(it)) }
}

/**
 * The last 24 hours (mocks 03a & 11b), built on the shared [DashboardGlowChart]: two glowing
 * series (Drain cyan, Charge green), honest gaps before DriveLift's first reading, dark-backed
 * readout bubble, and tap/drag inspection for any hour.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DayChartPanel(
    hours: List<HourBucket>,
    levels: List<LevelSample>,
    nowMs: Long,
    drain: ScreenDrain,
    busyHourApps: Map<Long, String?>,
    zone: ZoneId,
    is24Hour: Boolean,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val ink = MaterialTheme.colorScheme.onSurface
    val levelColor = GlassPalette.SecondaryViolet
    val drainColor = GlassPalette.PrimaryCyan
    val chargedColor = GlassPalette.SuccessGreen
    var selectedIndex by remember { mutableStateOf<Int?>(null) }
    val selected = selectedIndex?.let { hours.getOrNull(it) }
    val firstReading = BatteryTimelineModel.firstReadingMs(levels)
    val levelSeries = remember(hours, levels, firstReading, nowMs) {
        GlowSeries(
            label = "Battery level",
            accent = DashboardAccent.VIOLET,
            points = hours.map { h ->
                val recorded = firstReading != null && firstReading < h.startMs + BatteryTimelineModel.HOUR_MS
                if (!recorded) null
                else BatteryTimelineModel.levelAt(levels, minOf(h.startMs + BatteryTimelineModel.HOUR_MS, nowMs))
                    ?.let { (it / 100f).coerceIn(0f, 1f) }
            },
        )
    }
    val drainSeries = remember(hours, firstReading) {
        GlowSeries(
            label = "Drain",
            accent = DashboardAccent.CYAN,
            points = hours.map { h ->
                val recorded = firstReading != null && firstReading < h.startMs + BatteryTimelineModel.HOUR_MS
                if (!recorded) null else (h.drainedPercent.toFloat() / 100f).coerceIn(0f, 1f)
            },
        )
    }
    val chargeSeries = remember(hours, firstReading) {
        GlowSeries(
            label = "Charge",
            accent = DashboardAccent.GREEN,
            points = hours.map { h ->
                val recorded = firstReading != null && firstReading < h.startMs + BatteryTimelineModel.HOUR_MS
                if (!recorded) null else (h.chargedPercent.toFloat() / 100f).coerceIn(0f, 1f)
            },
        )
    }
    val xLabels = remember(hours, zone, is24Hour) {
        if (hours.isEmpty()) emptyList()
        else listOf(0, hours.size / 4, hours.size / 2, (hours.size * 3) / 4, hours.lastIndex)
            .distinct()
            .map { idx -> BatteryIntelligenceText.hourLabel(hours[idx].startMs, zone, is24Hour) }
    }
    val yLabels = remember { listOf("100%", "50%", "0%") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Tokens.Gutter, vertical = Tokens.Tiny)
            .testTag("battery-day-chart"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        DashboardGlowChart(
            series = listOf(levelSeries, drainSeries, chargeSeries),
            xLabels = xLabels,
            yLabels = yLabels,
            yAxisTitle = "Battery % & hourly %",
            selectedIndex = selectedIndex,
            onSelectIndex = { idx -> selectedIndex = idx },
            bubbleText = { idx ->
                val h = hours.getOrNull(idx)
                if (h == null) ""
                else if (firstReading == null || firstReading >= h.startMs + BatteryTimelineModel.HOUR_MS) "No data"
                else {
                    val lvl = BatteryTimelineModel.levelAt(levels, minOf(h.startMs + BatteryTimelineModel.HOUR_MS, nowMs))
                    val lvlText = lvl?.let { "$it% \u00B7 " } ?: ""
                    "$lvlText-${h.drainedPercent}% / +${h.chargedPercent}%"
                }
            },
            state = if (hours.isEmpty() || firstReading == null) DashboardPartState.EMPTY else DashboardPartState.NORMAL,
            plotModifier = Modifier
                .testTag("battery-day-canvas")
                .clearAndSetSemantics { contentDescription = BatteryIntelligenceText.chartDescription(hours, zone) },
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Tokens.Medium),
            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            LegendDot(levelColor, "Battery level")
            LegendDot(drainColor, "Drain")
            LegendDot(chargedColor, "Charge")
        }
        // The readout for the tapped hour, or a hint until one is tapped.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ink.copy(alpha = SELECT_ALPHA), RoundedCornerShape(Tokens.Cockpit.BatteryBadgeRadius))
                .padding(horizontal = Tokens.Snug, vertical = Tokens.Snug)
                .testTag("battery-hour-readout"),
            verticalArrangement = Arrangement.spacedBy(Tokens.Hairline),
        ) {
            if (selected == null) {
                Text(BatteryIntelligenceText.READOUT_HINT, style = MaterialTheme.typography.bodySmall, color = muted)
            } else {
                Text(
                    BatteryIntelligenceText.hourRange(selected.startMs, zone, is24Hour),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("battery-hour-readout-title"),
                )
                val endMs = minOf(selected.startMs + BatteryTimelineModel.HOUR_MS, nowMs)
                Text(
                    BatteryIntelligenceText.hourReadout(
                        hour = selected,
                        fromPercent = BatteryTimelineModel.levelAt(levels, selected.startMs),
                        toPercent = BatteryTimelineModel.levelAt(levels, endMs),
                        app = busyHourApps[selected.startMs],
                        recorded = firstReading != null && firstReading < selected.startMs + BatteryTimelineModel.HOUR_MS,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                    modifier = Modifier.testTag("battery-hour-readout-detail"),
                )
            }
        }
        Text(
            BatteryIntelligenceText.dayTotals(hours),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("battery-day-totals"),
        )
        BatteryIntelligenceText.screenRates(drain)?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("battery-screen-rates"))
        }
        val busiest = BatteryTimelineModel.busiestHours(hours)
        if (busiest.isNotEmpty()) {
            Text("Busiest hours", style = MaterialTheme.typography.labelLarge)
            busiest.forEach { hour ->
                Text(
                    BatteryIntelligenceText.busyHourLine(hour, busyHourApps[hour.startMs], zone, is24Hour),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(Tokens.Cockpit.BatteryLegendDot).background(color, CircleShape))
        Spacer(Modifier.width(Tokens.Tiny))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Paired pill bars for the last 7 days (mocks 03a & 11b), plus selectable day summary. */
@Composable
internal fun WeekPanel(days: List<DayBucket>, today: LocalDate) {
    val hasAny = days.any { it.hasData }
    val maxDay = remember(days) {
        // A round top for the axis: 100, 150, 200 ... never 190, 95 (owner report, 23 December 2026 PKT).
        val top = days.maxOfOrNull { maxOf(it.drainedPercent, it.chargedPercent) }?.coerceAtLeast(100) ?: 100
        ((top + 49) / 50) * 50
    }
    var selectedIdx by remember(days) {
        mutableStateOf(days.lastIndex.takeIf { it >= 0 })
    }
    val columns = remember(days, maxDay, today) {
        days.map { day ->
            val shortLabel = day.date.dayOfWeek.name.take(1)
            PillBarColumn(
                label = shortLabel,
                primaryFraction = if (day.hasData) (day.drainedPercent.toFloat() / maxDay.toFloat()).coerceIn(0f, 1f) else 0f,
                secondaryFraction = if (day.hasData) (day.chargedPercent.toFloat() / maxDay.toFloat()).coerceIn(0f, 1f) else 0f,
                contentDescription = if (day.hasData) {
                    "${BatteryIntelligenceText.dayTitle(day.date, today)}, used ${day.drainedPercent}%, charged ${day.chargedPercent}%"
                } else {
                    "${BatteryIntelligenceText.dayTitle(day.date, today)}, no data"
                },
                hasData = day.hasData,
            )
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Tokens.Gutter, vertical = Tokens.Tiny)
            .testTag("battery-week"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        DashboardVerticalPillBars(
            columns = columns,
            selectedIndex = selectedIdx,
            onSelectIndex = { selectedIdx = it },
            primaryAccent = DashboardAccent.CYAN,
            secondaryAccent = DashboardAccent.GREEN,
            yLabels = listOf("$maxDay%", "${maxDay / 2}%", "0%"),
            state = if (hasAny) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Medium)) {
            LegendDot(GlassPalette.PrimaryCyan, "Used")
            LegendDot(GlassPalette.SuccessGreen, "Charged")
        }
        selectedIdx?.let { idx -> days.getOrNull(idx) }?.let { day ->
            LabelValueRow(
                title = BatteryIntelligenceText.dayTitle(day.date, today),
                detail = if (day.hasData) "Charged ${day.chargedPercent}%" else "Before DriveLift was watching",
                value = if (day.hasData) "Used ${day.drainedPercent}%" else "No data",
            )
        }
    }
}

/** Charge history strip + cyan-outlined callout for selected session + recorded rows (mocks 03b & 11c). */
@Composable
internal fun ChargeHistorySection(
    sessions: List<ChargeSession>,
    nowMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    var selectedIdx by remember(sessions) { mutableStateOf(0.takeIf { sessions.isNotEmpty() }) }
    val recent = remember(sessions) { sessions.take(BatteryHistoryModel.RECENT_COUNT) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Tokens.Gutter, vertical = Tokens.Tiny)
            .testTag("battery-charge-history"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        if (sessions.isEmpty()) {
            Text(
                "No charges recorded yet. DriveLift records each charge from this version on.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            val stripCols = remember(recent, zone) {
                // The time each charge started, so bars on the same day can be told apart (owner
                // report, 23 December 2026 PKT); the day is in the summary under the strip.
                val dayFmt = DateTimeFormatter.ofPattern("h a", Locale.US)
                recent.asReversed().map { s ->
                    val gain = (s.endPercent - s.startPercent).coerceIn(0, 100)
                    val dayLabel = Instant.ofEpochMilli(s.startMs).atZone(zone).format(dayFmt)
                    PillBarColumn(
                        label = dayLabel,
                        primaryFraction = (gain / 100f).coerceAtLeast(0.08f),
                        contentDescription = "$dayLabel, ${BatteryHistoryModel.sessionSummary(s)}",
                    )
                }
            }
            DashboardVerticalPillBars(
                columns = stripCols,
                selectedIndex = selectedIdx?.let { (recent.lastIndex - it).coerceIn(0, recent.lastIndex) },
                onSelectIndex = { reversedIdx -> selectedIdx = (recent.lastIndex - reversedIdx).coerceIn(0, recent.lastIndex) },
                primaryAccent = DashboardAccent.GREEN,
                compact = true,
            )
            val chosen = selectedIdx?.let { recent.getOrNull(it) } ?: recent.first()
            DashboardCard(highlighted = true) {
                Text(
                    BatteryHistoryModel.whenText(chosen.startMs, nowMs),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    BatteryDetailsModel.noBreakUnits(BatteryHistoryModel.sessionSummary(chosen)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                BatteryHistoryModel.sessionChargerText(chosen)?.let { chargerLine ->
                    Text(
                        BatteryDetailsModel.noBreakUnits(chargerLine),
                        style = MaterialTheme.typography.bodySmall,
                        color = GlassPalette.PrimaryCyan,
                    )
                }
            }
            sessions.drop(1).forEach { session ->
                Column {
                    Text(
                        BatteryHistoryModel.whenText(session.startMs, nowMs),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        BatteryDetailsModel.noBreakUnits(BatteryHistoryModel.sessionSummary(session)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    BatteryHistoryModel.sessionChargerText(session)?.let { chargerLine ->
                        Text(
                            BatteryDetailsModel.noBreakUnits(chargerLine),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** Manual vs Auto brightness duration and estimated extra drain (mocks 03b & 11d). */
@Composable
internal fun BrightnessPanel(habits: BatteryHabitsSummary) {
    val stacked = LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE
    val manualText = BatteryHabitsModel.brightnessDurationText(habits.manualBrightnessMs, habits.hasBrightnessData)
    val extraText = BatteryHabitsModel.extraDrainText(habits.extraDrainVsAutoPercentEst)
    val manualState = if (habits.hasBrightnessData) DashboardPartState.NORMAL else DashboardPartState.EMPTY
    val extraState = if (habits.extraDrainVsAutoPercentEst != null) DashboardPartState.NORMAL else DashboardPartState.EMPTY

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Tokens.Gutter, vertical = Tokens.Tiny)
            .testTag("battery-brightness"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        if (stacked) {
            DashboardStatTile(
                value = manualText,
                label = "Manual brightness",
                icon = Icons.Outlined.BrightnessAuto,
                iconTint = GlassPalette.HudAmber,
                vertical = true,
                state = manualState,
                modifier = Modifier.fillMaxWidth(),
            )
            DashboardStatTile(
                value = extraText,
                label = "Extra vs Auto",
                valueColor = GlassPalette.HudAmber,
                vertical = true,
                state = extraState,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                DashboardStatTile(
                    value = manualText,
                    label = "Manual",
                    icon = Icons.Outlined.BrightnessAuto,
                    iconTint = GlassPalette.HudAmber,
                    state = manualState,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                DashboardStatTile(
                    value = extraText,
                    label = "Extra vs Auto",
                    valueColor = GlassPalette.HudAmber,
                    state = extraState,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
        if (habits.hasBrightnessData) {
            Text(
                "Auto brightness time: ${BatteryHabitsModel.brightnessDurationText(habits.autoBrightnessMs, true)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                "DriveLift tracks Manual vs Auto brightness automatically while sampling battery readings.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Weekly habit KPIs, network drain bars, segmented habit score arc, and Settings-only tips (mocks 03c & 11d-11f). */
@Composable
internal fun WeeklyHabitsPanel(
    habits: BatteryHabitsSummary,
    onOpenSettings: (BatterySettingsTarget) -> Unit,
) {
    val stacked = LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE
    val screenOnVal = BatteryHabitsModel.rateText(habits.screenOnDrainPerHour)
    val standbyVal = BatteryHabitsModel.rateText(habits.standbyDrainPerHour)
    val above40Val = BatteryHabitsModel.above40CText(habits.above40CMs, habits.hasTemperatureData)
    val nightsVal = BatteryHabitsModel.nightsText(habits.nightsChargedTo100, habits.observedDays)
    val netMax = maxOf(habits.mobileDrainPerHourEst ?: 0.0, habits.wifiDrainPerHourEst ?: 0.0, 1.0)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Tokens.Gutter, vertical = Tokens.Tiny)
            .testTag("battery-habits"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        if (stacked) {
            DashboardStatTile(
                value = screenOnVal,
                label = "Screen-on (${habits.screenOnWindowLabel})",
                state = if (habits.screenOnDrainPerHour != null) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                modifier = Modifier.fillMaxWidth(),
            )
            DashboardStatTile(
                value = standbyVal,
                label = "Standby (${habits.standbyWindowLabel})",
                state = if (habits.standbyDrainPerHour != null) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                modifier = Modifier.fillMaxWidth(),
            )
            DashboardStatTile(
                value = above40Val,
                label = "Above 40\u00A0\u00B0C",
                icon = Icons.Outlined.DeviceThermostat,
                iconTint = GlassPalette.HudAmber,
                valueColor = if (habits.above40CMs > 0L) GlassPalette.HudAmber else MaterialTheme.colorScheme.onSurface,
                state = if (habits.hasTemperatureData) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                modifier = Modifier.fillMaxWidth(),
            )
            DashboardStatTile(
                value = nightsVal,
                label = "Nights at 100%",
                icon = Icons.Outlined.BatteryChargingFull,
                iconTint = GlassPalette.SuccessGreen,
                state = if (habits.observedDays > 0) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                DashboardStatTile(
                    value = standbyVal,
                    label = "Standby (${habits.standbyWindowLabel})",
                    vertical = true,
                    state = if (habits.standbyDrainPerHour != null) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                DashboardStatTile(
                    value = above40Val,
                    label = "Above 40\u00A0\u00B0C",
                    valueColor = if (habits.above40CMs > 0L) GlassPalette.HudAmber else MaterialTheme.colorScheme.onSurface,
                    vertical = true,
                    state = if (habits.hasTemperatureData) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                DashboardStatTile(
                    value = nightsVal,
                    label = "Nights at 100%",
                    vertical = true,
                    state = if (habits.observedDays > 0) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
            DashboardStatTile(
                value = screenOnVal,
                label = "Screen-on (${habits.screenOnWindowLabel})",
                state = if (habits.screenOnDrainPerHour != null) DashboardPartState.NORMAL else DashboardPartState.EMPTY,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Text("Network drain", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = Tokens.Tiny))
        com.drivelift.app.ui.LightFillBar(
            fraction = ((habits.mobileDrainPerHourEst ?: 0.0) / netMax).toFloat().coerceIn(0f, 1f),
            status = com.drivelift.app.ui.LightFillStatus.DONE,
            accentColor = GlassPalette.PrimaryCyan,
            active = false,
            label = "Mobile data",
            valueText = BatteryHabitsModel.rateEstText(habits.mobileDrainPerHourEst),
            icon = Icons.Outlined.NetworkCell,
            empty = habits.mobileDrainPerHourEst == null,
        )
        com.drivelift.app.ui.LightFillBar(
            fraction = ((habits.wifiDrainPerHourEst ?: 0.0) / netMax).toFloat().coerceIn(0f, 1f),
            status = com.drivelift.app.ui.LightFillStatus.DONE,
            accentColor = GlassPalette.PrimaryCyan,
            active = false,
            label = "Wi-Fi",
            valueText = BatteryHabitsModel.rateEstText(habits.wifiDrainPerHourEst),
            icon = Icons.Outlined.Wifi,
            empty = habits.wifiDrainPerHourEst == null,
        )

        val score = habits.habitScore
        com.drivelift.app.ui.LightFillCard(
            fraction = score?.let { (it / 100f).coerceIn(0f, 1f) } ?: 0f,
            label = score?.let { "$it/100" } ?: "No data",
            subtitle = "Weekly habit score",
            status = if (score != null && score >= 60) com.drivelift.app.ui.LightFillStatus.DONE else com.drivelift.app.ui.LightFillStatus.WAITING,
            accentColor = GlassPalette.SuccessGreen,
            active = false,
            compact = true,
            empty = score == null,
            modifier = Modifier.padding(top = Tokens.Small).testTag("battery-habit-score"),
        )
        Text(
            "Describes your charging, heat, and brightness habits, not battery hardware health.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        habits.tips.take(2).forEach { tip ->
            DashboardStatTile(
                value = tip.title,
                label = tip.subtitle,
                trailingIcon = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                onClick = { onOpenSettings(tip.target) },
                modifier = Modifier.fillMaxWidth().testTag("battery-tip-${tip.id}"),
            )
        }
    }
}

/** Which apps used the battery: the screen-time estimate, and Android's own figures on request. */
@Composable
internal fun AppsPanel(
    state: AppsSectionState,
    zone: ZoneId,
    is24Hour: Boolean,
    onAllowUsageAccess: () -> Unit,
    onReadAndroidFigures: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().testTag("battery-apps")) {
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        val pad = Modifier.padding(horizontal = Tokens.Gutter, vertical = Tokens.Tiny)
        when {
            !state.hasUsageAccess -> {
                Text(
                    "Allow Usage access so DriveLift can see which apps were on screen, and when.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                    modifier = pad,
                )
                TextButton(
                    onClick = onAllowUsageAccess,
                    modifier = Modifier
                        .padding(horizontal = Tokens.Small)
                        .defaultMinSize(minHeight = Tokens.TouchTarget)
                        .testTag("battery-apps-allow"),
                ) { Text("Allow Usage access") }
            }
            state.snapshot == null -> Text("Reading screen time", style = MaterialTheme.typography.bodyMedium, color = muted, modifier = pad)
            state.snapshot.estimates.isEmpty() -> Text(
                "No app screen time in the last 24 hours yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = muted,
                modifier = pad,
            )
            else -> {
                val maxAppPct = state.snapshot.estimates.maxOfOrNull { it.estimatedPercent }?.coerceAtLeast(1.0) ?: 1.0
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Tokens.Gutter, vertical = Tokens.Tiny),
                    verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                ) {
                    state.snapshot.estimates.forEach { app ->
                        val detail = buildString {
                            append(BatteryDetailsModel.noBreakUnits(AppBatteryModel.screenTimeText(app.foregroundMs)))
                            app.busiestHourStartMs?.let { append(", most ${BatteryIntelligenceText.hourRange(it, zone, is24Hour)}") }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Hairline)) {
                            com.drivelift.app.ui.LightFillBar(
                                fraction = (app.estimatedPercent / maxAppPct).toFloat().coerceIn(0f, 1f),
                                status = com.drivelift.app.ui.LightFillStatus.DONE,
                                accentColor = GlassPalette.PrimaryCyan,
                                active = false,
                                label = state.snapshot.labels[app.packageName] ?: app.packageName,
                                valueText = AppBatteryModel.estimateText(app.estimatedPercent),
                            )
                            Text(
                                detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = muted,
                            )
                        }
                    }
                    Text(
                        "Estimate: the battery used with the screen on in each hour, shared by how long each app was on screen. Use with the screen off is not split by app.",
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                    )
                }
            }
        }
        AndroidFiguresBlock(state.androidFigures, onReadAndroidFigures)
    }
}

@Composable
private fun AndroidFiguresBlock(state: AndroidFiguresState, onRead: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val pad = Modifier.padding(horizontal = Tokens.Gutter, vertical = Tokens.Tiny)
    Column(Modifier.fillMaxWidth().testTag("battery-android-figures")) {
        Text("Android's own figures", style = MaterialTheme.typography.labelLarge, modifier = pad)
        when (state) {
            AndroidFiguresState.Idle -> Text(
                "The same per-app figures as Settings, since the last full charge. DriveLift reads them through Auto Mode, which briefly turns on Wireless debugging.",
                style = MaterialTheme.typography.bodySmall,
                color = muted,
                modifier = pad,
            )
            AndroidFiguresState.Loading -> Text("Reading Android's battery figures", style = MaterialTheme.typography.bodySmall, color = muted, modifier = pad)
            is AndroidFiguresState.Failed -> Text(state.message, style = MaterialTheme.typography.bodySmall, color = muted, modifier = pad)
            is AndroidFiguresState.Loaded -> {
                Text("Since the last full charge (share est.)", style = MaterialTheme.typography.bodySmall, color = muted, modifier = pad)
                state.rows.forEach { (name, figure) -> LabelValueRow(name, null, BatteryDetailsModel.noBreakUnits(figure)) }
            }
        }
        if (state !is AndroidFiguresState.Loading) {
            TextButton(
                onClick = onRead,
                modifier = Modifier
                    .padding(horizontal = Tokens.Small)
                    .defaultMinSize(minHeight = Tokens.TouchTarget)
                    .testTag("battery-android-figures-read"),
            ) { Text(if (state is AndroidFiguresState.Loaded) "Read again" else "Read Android's figures") }
        }
    }
}

/** Turns parsed Android figures into rows: name and "312 mAh, 21% of what apps used". */
internal fun androidFigureRows(
    stats: com.drivelift.app.feature.cockpit.hardware.AndroidBatteryStats,
    labelFor: (Int) -> String,
    count: Int = 10,
): List<Pair<String, String>> {
    val total = stats.totalMilliAmpHours
    // Several uids can share one label (Android system); merge them so each name shows once.
    val merged = LinkedHashMap<String, Double>()
    stats.apps.forEach { item ->
        val name = labelFor(item.uid)
        merged[name] = (merged[name] ?: 0.0) + item.milliAmpHours
    }
    return merged.entries.sortedByDescending { it.value }.take(count).map { (name, mah) ->
        val share = if (total > 0.0) (mah * 100.0 / total).roundToInt() else 0
        name to "${mah.roundToInt()} mAh, ${if (share < 1) "under 1" else share.toString()}%"
    }
}

private const val BADGE_FILL_ALPHA = 0.18f
private const val SELECT_ALPHA = 0.08f
