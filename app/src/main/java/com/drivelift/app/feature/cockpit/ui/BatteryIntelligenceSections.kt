package com.drivelift.app.feature.cockpit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import com.drivelift.app.feature.cockpit.hardware.AppBatteryModel
import com.drivelift.app.feature.cockpit.hardware.AppUsageSnapshot
import com.drivelift.app.feature.cockpit.hardware.BatteryTimelineModel
import com.drivelift.app.feature.cockpit.hardware.ChargerCheck
import com.drivelift.app.feature.cockpit.hardware.ChargerCheckModel
import com.drivelift.app.feature.cockpit.hardware.ChargerSpeed
import com.drivelift.app.feature.cockpit.hardware.DayBucket
import com.drivelift.app.feature.cockpit.hardware.HourBucket
import com.drivelift.app.feature.cockpit.hardware.LevelSample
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

/**
 * The last 24 hours (owner report, 18 December 2026: bars alone "lack basic information"). The top
 * of the chart is the battery level, 0 to 100%, with a % scale on the right; it turns green while
 * charging. Under it, one bar per hour shows how much was used, split by screen on and off, on its
 * own % scale. Hour labels every 6 hours and a Now marker run along the bottom, the stretch before
 * DriveLift's first reading is marked "No data", and a tap or drag on any hour reads it out below.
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
    val grid = muted.copy(alpha = GRID_ALPHA)
    val axis = muted.copy(alpha = AXIS_ALPHA)
    val level = GlassPalette.HudElectricCyan
    val charged = GlassPalette.SuccessGreen
    val screenOn = GlassPalette.HudAmber
    val screenOff = GlassPalette.HudVioletBlue
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = muted)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val gutterPx = with(density) { measurer.measure("100%", labelStyle).size.width + Tokens.Tiny.toPx() }
    var selectedStart by remember { mutableStateOf<Long?>(null) }
    val selected = hours.firstOrNull { it.startMs == selectedStart }
    val windowStart = hours.firstOrNull()?.startMs ?: nowMs
    val firstReading = BatteryTimelineModel.firstReadingMs(levels)
    fun pick(x: Float, width: Int) {
        if (hours.isEmpty()) return
        val plot = (width - gutterPx).coerceAtLeast(1f)
        val i = (x / plot * hours.size).toInt().coerceIn(0, hours.size - 1)
        selectedStart = hours[i].startMs
    }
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
                .testTag("battery-day-canvas")
                .pointerInput(hours, gutterPx) {
                    detectTapGestures { pick(it.x, size.width) }
                }
                .pointerInput(hours, gutterPx) {
                    detectHorizontalDragGestures(onDragStart = { pick(it.x, size.width) }) { change, _ ->
                        pick(change.position.x, size.width)
                    }
                }
                .clearAndSetSemantics { contentDescription = BatteryIntelligenceText.chartDescription(hours, zone) },
        ) {
            if (hours.isEmpty()) return@Canvas
            val spanMs = hours.size * BatteryTimelineModel.HOUR_MS
            val plotW = size.width - gutterPx
            fun x(t: Long) = ((t - windowStart).toFloat() / spanMs * plotW).coerceIn(0f, plotW)
            val gap = Tokens.Small.toPx()
            val labelH = measurer.measure("0%", labelStyle).size.height.toFloat()
            val levelTop = labelH / 2f
            val levelBottom = size.height * LEVEL_SHARE
            val barsTop = levelBottom + gap + labelH / 2f
            val barsBottom = size.height - labelH - gap
            fun levelY(p: Int) = levelBottom - (levelBottom - levelTop) * p / 100f
            fun rightLabel(text: String, y: Float) {
                val m = measurer.measure(text, labelStyle)
                drawText(m, topLeft = Offset(size.width - m.size.width, y - m.size.height / 2f))
            }

            // Before DriveLift's first reading: shaded and labelled, never a guessed level.
            val noDataEnd = when {
                firstReading == null -> nowMs
                firstReading > windowStart -> minOf(firstReading, nowMs)
                else -> null
            }
            if (noDataEnd != null && x(noDataEnd) > 0f) {
                drawRect(grid, Offset(0f, levelTop), Size(x(noDataEnd), barsBottom - levelTop))
                val m = measurer.measure("No data", labelStyle)
                if (m.size.width + gap < x(noDataEnd)) {
                    drawText(m, topLeft = Offset((x(noDataEnd) - m.size.width) / 2f, (levelTop + levelBottom - m.size.height) / 2f))
                }
            }

            // Selected hour, behind everything else.
            selected?.let { h ->
                drawRect(
                    ink.copy(alpha = SELECT_ALPHA),
                    Offset(x(h.startMs), levelTop),
                    Size(x(h.startMs + BatteryTimelineModel.HOUR_MS) - x(h.startMs), barsBottom - levelTop),
                )
            }

            // Level scale: 0, 50 and 100%.
            listOf(100, 50, 0).forEach { p ->
                drawLine(grid, Offset(0f, levelY(p)), Offset(plotW, levelY(p)), strokeWidth = GRID_STROKE_PX)
                rightLabel("$p%", levelY(p))
            }

            // The level line, green while on the charger, with a soft fill under it.
            val line = BatteryTimelineModel.levelLine(levels, windowStart, nowMs)
            if (line.isNotEmpty()) {
                val fill = Path().apply {
                    moveTo(x(line.first().timeMs), levelBottom)
                    line.forEach { lineTo(x(it.timeMs), levelY(it.percent)) }
                    lineTo(x(line.last().timeMs), levelBottom)
                    close()
                }
                drawPath(fill, Brush.verticalGradient(listOf(level.copy(alpha = FILL_TOP_ALPHA), level.copy(alpha = 0f)), levelTop, levelBottom))
                val stroke = Tokens.Cockpit.BatteryLevelStroke.toPx()
                for (i in 1 until line.size) {
                    val a = line[i - 1]
                    val b = line[i]
                    drawLine(
                        if (a.charging) charged else level,
                        Offset(x(a.timeMs), levelY(a.percent)),
                        Offset(x(b.timeMs), levelY(b.percent)),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                }
                val end = line.last()
                drawCircle(if (end.charging) charged else level, radius = stroke * 2f, center = Offset(x(end.timeMs), levelY(end.percent)))
            }

            // Use per hour, on its own scale.
            val scale = hours.maxOf { it.drainedPercent }.coerceAtLeast(MIN_SCALE)
            val perPoint = (barsBottom - barsTop) / scale
            val slot = plotW / hours.size
            val barWidth = slot * BAR_SHARE
            val radius = CornerRadius(barWidth / 3f, barWidth / 3f)
            hours.forEachIndexed { i, hour ->
                val bx = i * slot + (slot - barWidth) / 2f
                val onH = hour.drainedScreenOn * perPoint
                val offH = hour.drainedScreenOff * perPoint
                if (onH > 0f) drawRoundRect(screenOn, Offset(bx, barsBottom - onH), Size(barWidth, onH), radius)
                if (offH > 0f) drawRoundRect(screenOff, Offset(bx, barsBottom - onH - offH), Size(barWidth, offH), radius)
            }
            drawLine(grid, Offset(0f, barsTop), Offset(plotW, barsTop), strokeWidth = GRID_STROKE_PX)
            drawLine(axis, Offset(0f, barsBottom), Offset(plotW, barsBottom), strokeWidth = AXIS_STROKE_PX)
            rightLabel("$scale%", barsTop)
            rightLabel("0%", barsBottom)

            // Now marker and hour labels every 6 hours.
            val nowX = x(nowMs)
            drawLine(axis, Offset(nowX, levelTop), Offset(nowX, barsBottom), strokeWidth = GRID_STROKE_PX,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(gap / 2f, gap / 2f)))
            val nowLabel = measurer.measure("Now", labelStyle.copy(color = ink, fontWeight = FontWeight.SemiBold))
            val nowLeft = (nowX - nowLabel.size.width / 2f).coerceIn(0f, size.width - nowLabel.size.width)
            val labelY = barsBottom + gap / 2f
            drawText(nowLabel, topLeft = Offset(nowLeft, labelY))
            hours.forEach { hour ->
                val hourOfDay = Instant.ofEpochMilli(hour.startMs).atZone(zone).hour
                if (hourOfDay % LABEL_EVERY_HOURS != 0) return@forEach
                val m = measurer.measure(BatteryIntelligenceText.hourLabel(hour.startMs, zone, is24Hour), labelStyle)
                val left = (x(hour.startMs) - m.size.width / 2f).coerceAtLeast(0f)
                if (left + m.size.width + gap < nowLeft) drawText(m, topLeft = Offset(left, labelY))
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Tokens.Medium),
            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            LegendDot(level, "Battery level")
            LegendDot(charged, "Charging")
            LegendDot(screenOn, "Used, screen on")
            LegendDot(screenOff, "Used, screen off")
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
private const val GRID_ALPHA = 0.16f
private const val SELECT_ALPHA = 0.08f
private const val FILL_TOP_ALPHA = 0.28f
private const val GRID_STROKE_PX = 1f
private const val LEVEL_SHARE = 0.58f
private const val LABEL_EVERY_HOURS = 6
private const val AXIS_STROKE_PX = 2f
private const val BAR_SHARE = 0.62f
private const val MIN_SCALE = 5
