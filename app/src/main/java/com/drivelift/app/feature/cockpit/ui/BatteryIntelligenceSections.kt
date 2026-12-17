package com.drivelift.app.feature.cockpit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import com.drivelift.app.feature.cockpit.hardware.AppBatteryModel
import com.drivelift.app.feature.cockpit.hardware.AppUsageSnapshot
import com.drivelift.app.feature.cockpit.hardware.BatteryTimelineModel
import com.drivelift.app.feature.cockpit.hardware.ChargerCheck
import com.drivelift.app.feature.cockpit.hardware.ChargerCheckModel
import com.drivelift.app.feature.cockpit.hardware.ChargerSpeed
import com.drivelift.app.feature.cockpit.hardware.DayBucket
import com.drivelift.app.feature.cockpit.hardware.HourBucket
import com.drivelift.app.feature.cockpit.hardware.ScreenDrain
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LabelValueRow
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

    /** "On battery: 6.1% an hour with the screen on, 0.8% with it off." Null until either is known. */
    fun screenRates(drain: ScreenDrain): String? {
        val on = drain.screenOnPerHour
        val off = drain.screenOffPerHour
        return when {
            on != null && off != null -> "On battery: ${rate(on)} an hour with the screen on, ${rate(off)} with it off."
            on != null -> "On battery: ${rate(on)} an hour with the screen on."
            off != null -> "On battery: ${rate(off)} an hour with the screen off."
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
            Text(check.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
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

/** Bars for each hour: charging above the line, use below it, split by screen on and off. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DayChartPanel(
    hours: List<HourBucket>,
    drain: ScreenDrain,
    busyHourApps: Map<Long, String?>,
    zone: ZoneId,
    is24Hour: Boolean,
) {
    val axis = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = AXIS_ALPHA)
    val charged = GlassPalette.SuccessGreen
    val screenOn = GlassPalette.HudAmber
    val screenOff = GlassPalette.HudVioletBlue
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Tokens.Gutter, vertical = Tokens.Tiny)
            .testTag("battery-day-chart"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(Tokens.Cockpit.BatteryChartHeight)
                .clearAndSetSemantics { contentDescription = BatteryIntelligenceText.chartDescription(hours, zone) },
        ) {
            if (hours.isEmpty()) return@Canvas
            val top = (hours.maxOf { it.chargedPercent }).coerceAtLeast(MIN_SCALE)
            val bottom = (hours.maxOf { it.drainedPercent }).coerceAtLeast(MIN_SCALE)
            val zeroY = size.height * top / (top + bottom).toFloat()
            val perPoint = size.height / (top + bottom).toFloat()
            val slot = size.width / hours.size
            val barWidth = slot * BAR_SHARE
            val radius = CornerRadius(barWidth / 3f, barWidth / 3f)
            hours.forEachIndexed { i, hour ->
                val x = i * slot + (slot - barWidth) / 2f
                if (hour.chargedPercent > 0) {
                    val h = hour.chargedPercent * perPoint
                    drawRoundRect(charged, Offset(x, zeroY - h), Size(barWidth, h), radius)
                }
                val onH = hour.drainedScreenOn * perPoint
                val offH = hour.drainedScreenOff * perPoint
                if (onH > 0f) drawRoundRect(screenOn, Offset(x, zeroY), Size(barWidth, onH), radius)
                if (offH > 0f) drawRoundRect(screenOff, Offset(x, zeroY + onH), Size(barWidth, offH), radius)
            }
            drawLine(axis, Offset(0f, zeroY), Offset(size.width, zeroY), strokeWidth = AXIS_STROKE_PX)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val labelStyle = MaterialTheme.typography.labelSmall
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            hours.firstOrNull()?.let { Text(BatteryIntelligenceText.hourLabel(it.startMs, zone, is24Hour), style = labelStyle, color = muted) }
            hours.getOrNull(hours.size / 2)?.let { Text(BatteryIntelligenceText.hourLabel(it.startMs, zone, is24Hour), style = labelStyle, color = muted) }
            Text("Now", style = labelStyle, color = muted)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Tokens.Medium),
            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            LegendDot(charged, "Charged")
            LegendDot(screenOn, "Used, screen on")
            LegendDot(screenOff, "Used, screen off")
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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

/** One row per day: how much was used and how much charged. */
@Composable
internal fun WeekPanel(days: List<DayBucket>, today: LocalDate) {
    Column(Modifier.testTag("battery-week")) {
        days.asReversed().forEach { day ->
            LabelValueRow(
                title = BatteryIntelligenceText.dayTitle(day.date, today),
                detail = if (day.hasData) "Charged ${day.chargedPercent}%" else "Before DriveLift was watching",
                value = if (day.hasData) "Used ${day.drainedPercent}%" else "No data",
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
                state.snapshot.estimates.forEach { app ->
                    val detail = buildString {
                        append(AppBatteryModel.screenTimeText(app.foregroundMs))
                        app.busiestHourStartMs?.let { append(", most ${BatteryIntelligenceText.hourRange(it, zone, is24Hour)}") }
                    }
                    LabelValueRow(
                        title = state.snapshot.labels[app.packageName] ?: app.packageName,
                        detail = detail,
                        value = AppBatteryModel.estimateText(app.estimatedPercent),
                    )
                }
                Text(
                    "Estimate: the battery used with the screen on in each hour, shared by how long each app was on screen. Use with the screen off is not split by app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                    modifier = pad,
                )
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
                Text("Since the last full charge", style = MaterialTheme.typography.bodySmall, color = muted, modifier = pad)
                state.rows.forEach { (name, figure) -> LabelValueRow(name, null, figure) }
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
private const val AXIS_ALPHA = 0.5f
private const val AXIS_STROKE_PX = 2f
private const val BAR_SHARE = 0.62f
private const val MIN_SCALE = 5
