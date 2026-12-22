package com.drivelift.app.feature.cockpit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.drivelift.app.Graph
import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsModel
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsReader
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryModel
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryStore
import com.drivelift.app.feature.cockpit.overlay.rememberBoundedLoopPhase
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetExtras
import com.drivelift.app.feature.cockpit.widget.PrayerTime
import com.drivelift.app.feature.cockpit.widget.PrayerTimesModel
import com.drivelift.app.ui.CockpitLivePalette
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LocalReducedMotion
import com.drivelift.app.ui.TABULAR_DIGITS
import com.drivelift.app.ui.Tokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

/** What the island's battery chip is showing. */
enum class IslandBatteryChipMode {
    /** On the charger: level and the power going in. */
    CHARGING,

    /** On the charger at 100%: green, reads Full. */
    FULL,

    /** The 5 s each minute that shows how long is left (to full, or on battery). */
    TIME_LEFT,

    /** Drawing more than the owner's threshold for over 10 s: amber, pulsing, with the mA figure. */
    DRAIN_WARNING,

    /** Battery at 40 °C or more: red warning sign with the temperature, ahead of everything else. */
    HEAT_WARNING,
}

/** The battery chip at one moment: two short lines beside a small battery. */
data class IslandBatteryChipState(
    val mode: IslandBatteryChipMode,
    val topText: String,
    val bottomText: String,
    /** Battery level, 0 to 1, for the fill of the small battery. */
    val level: Float,
    val isCharging: Boolean,
    val spokenDescription: String,
    /** The battery temperature in tenths of a degree, set while [mode] is HEAT_WARNING. */
    val temperatureTenthsC: Int? = null,
)

/**
 * Pure rules for the battery chip in the collapsed island (owner request, 12 December 2026):
 * - While charging it stays on, with the level and the watts; every other 5 s it shows the current
 *   going in, in mA (owner request, 15 December 2026). At 100% it turns green and reads Full.
 * - Once a minute, for 5 s, it shows the time remaining: to full on the charger, or how long the
 *   battery should last off it.
 * - Drawing more than the threshold (1800 mA unless changed on the Battery screen) for over 10 s on
 *   battery makes it pulse amber with the mA figure, until the draw drops back.
 * On battery with nothing to report it is not shown, so the pill stays as it was.
 */
object IslandBatteryChipModel {
    const val TIME_MOMENT_PERIOD_MS = 60_000L
    const val TIME_MOMENT_SHOW_MS = 5_000L

    /** While charging, the chip swaps between watts and milliamps every [CURRENT_SWAP_MS]. */
    const val CURRENT_SWAP_MS = 5_000L

    /** The 5 s stretches (5 to 10 s, 15 to 20 s, …) that show the charging current. */
    fun isCurrentMoment(nowMs: Long): Boolean = Math.floorMod(nowMs, CURRENT_SWAP_MS * 2) >= CURRENT_SWAP_MS

    /**
     * How long the chip waits before it reads the battery again. On the charger it reads every
     * second, since the W and mA figures swap every 5 s. On battery it reads on each 5 s mark, which
     * still lands on the start of every minute for the time left and catches a high drain within
     * 15 s.
     */
    fun nextReadDelayMs(nowMs: Long, onCharger: Boolean): Long {
        if (onCharger) return Tokens.Cockpit.ISLAND_BATTERY_TICK_MS
        val step = Tokens.Cockpit.ISLAND_BATTERY_IDLE_TICK_MS
        return step - Math.floorMod(nowMs, step)
    }

    /** "43°": the temperature in whole degrees, at most four characters. */
    fun heatText(tenthsC: Int): String = "${(tenthsC / 10.0).roundToInt().coerceIn(-9, 99)}\u00B0"

    /** "42.6 °C" for the expanded warning and for TalkBack. */
    fun celsiusText(tenthsC: Int): String = String.format(Locale.US, "%.1f \u00B0C", tenthsC / 10.0)

    /** At most four characters per line, the same as the speed figures. */
    const val MAX_CHARS = 4

    /** The 5 s at the start of every minute. */
    fun isTimeMoment(nowMs: Long): Boolean = Math.floorMod(nowMs, TIME_MOMENT_PERIOD_MS) < TIME_MOMENT_SHOW_MS

    /** "45m", "1h05", "9h59", "12h" or "99h": always four characters or fewer. */
    fun compactDuration(minutes: Long): String {
        val safe = minutes.coerceIn(1L, 99L * 60L)
        val hours = safe / 60L
        val mins = safe % 60L
        return when {
            hours == 0L -> "${mins}m"
            hours < 10L -> String.format(Locale.US, "%dh%02d", hours, mins)
            else -> "${hours}h"
        }
    }

    /** "7.5W", "15W" or "120W". */
    fun wattsText(watts: Double): String = when {
        watts < 9.95 -> String.format(Locale.US, "%.1fW", watts)
        else -> "${watts.roundToInt().coerceAtMost(999)}W"
    }

    /** "1800" up to "9999"; above that "10A" and so on, so it stays four characters. */
    fun milliAmpsText(milliAmps: Int): String = if (milliAmps < 10_000) milliAmps.toString() else "${milliAmps / 1000}A"

    fun state(
        details: BatteryDetails,
        nowMs: Long,
        minutesLeftOnBattery: Long?,
        drainWarning: Boolean,
        heatWarning: Boolean = false,
    ): IslandBatteryChipState? {
        val percent = details.percent ?: return null
        val level = (percent / 100f).coerceIn(0f, 1f)
        val onCharger = BatteryHistoryModel.isOnCharger(details)
        val full = onCharger && (details.status == BatteryChargeStatus.FULL || percent >= 100)
        val temperature = details.temperatureTenthsC
        if (heatWarning && temperature != null) {
            return IslandBatteryChipState(
                mode = IslandBatteryChipMode.HEAT_WARNING,
                topText = heatText(temperature),
                bottomText = "hot",
                level = level,
                isCharging = onCharger && details.isCharging,
                spokenDescription = "Warning, phone battery is hot, ${celsiusText(temperature)}, battery $percent percent",
                temperatureTenthsC = temperature,
            )
        }
        if (drainWarning && !onCharger) {
            val drain = -(details.currentMilliAmps ?: 0)
            return IslandBatteryChipState(
                mode = IslandBatteryChipMode.DRAIN_WARNING,
                topText = milliAmpsText(drain),
                bottomText = "mA",
                level = level,
                isCharging = false,
                spokenDescription = "High battery drain, $drain milliamps, battery $percent percent",
            )
        }
        if (isTimeMoment(nowMs) && !full) {
            val minutes = if (onCharger) BatteryDetailsModel.minutesUntilFull(details) else minutesLeftOnBattery
            if (minutes != null && minutes > 0) {
                val spoken = if (onCharger) {
                    "${BatteryDetailsModel.durationText(minutes)} until full"
                } else {
                    "About ${BatteryDetailsModel.durationText(minutes)} of battery left"
                }
                return IslandBatteryChipState(
                    mode = IslandBatteryChipMode.TIME_LEFT,
                    topText = compactDuration(minutes),
                    bottomText = if (onCharger) "full" else "left",
                    level = level,
                    isCharging = onCharger,
                    spokenDescription = "$spoken, battery $percent percent",
                )
            }
        }
        if (!onCharger) return null
        if (full) {
            return IslandBatteryChipState(
                mode = IslandBatteryChipMode.FULL,
                topText = "Full",
                bottomText = "$percent%",
                level = 1f,
                isCharging = true,
                spokenDescription = "Battery full",
            )
        }
        val watts = if (details.isCharging) BatteryDetailsModel.powerWatts(details)?.takeIf { it > 0.05 } else null
        val inMilliAmps = details.currentMilliAmps?.takeIf { details.isCharging && it > 0 }
        if (inMilliAmps != null && isCurrentMoment(nowMs)) {
            return IslandBatteryChipState(
                mode = IslandBatteryChipMode.CHARGING,
                topText = milliAmpsText(inMilliAmps),
                bottomText = "mA",
                level = level,
                isCharging = true,
                spokenDescription = buildString {
                    append("Charging, battery $percent percent, $inMilliAmps milliamps")
                    watts?.let { append(String.format(Locale.US, ", %.1f watts", it)) }
                },
            )
        }
        return IslandBatteryChipState(
            mode = IslandBatteryChipMode.CHARGING,
            topText = "$percent%",
            bottomText = watts?.let(::wattsText) ?: if (details.isCharging) "chg" else "plug",
            level = level,
            isCharging = details.isCharging,
            spokenDescription = buildString {
                append(if (details.isCharging) "Charging" else "Plugged in, not charging")
                append(", battery $percent percent")
                inMilliAmps?.let { append(", $it milliamps") }
                watts?.let { append(String.format(Locale.US, ", %.1f watts", it)) }
            },
        )
    }

    /** Width in dp of the whole chip: the battery, a small gap and four characters. */
    fun chipWidthDp(fontScale: Float = 1f): Float =
        Tokens.Cockpit.IslandBatteryGlyphWidth.value + Tokens.Tiny.value +
            (MAX_CHARS * Tokens.Cockpit.IdleStackedRateCharWidth.value * fontScale.coerceAtLeast(0.5f))

    /** Width in dp when only the battery fits (the text gives way first). */
    val glyphOnlyWidthDp: Float get() = Tokens.Cockpit.IslandBatteryGlyphWidth.value
}

/**
 * Watches the battery current and reports a high drain once it has stayed above the threshold
 * for [holdMs]. It clears as soon as the draw drops back, and never warns on the charger, where a
 * fast charger normally moves far more than the threshold.
 */
class DrainWarningTracker(private val holdMs: Long = DEFAULT_HOLD_MS) {
    private var overSinceMs: Long? = null

    fun update(nowMs: Long, details: BatteryDetails, thresholdMilliAmps: Int): Boolean {
        val drain = details.currentMilliAmps?.takeIf { it < 0 }?.let { -it }
        if (BatteryHistoryModel.isOnCharger(details) || drain == null || drain <= thresholdMilliAmps) {
            overSinceMs = null
            return false
        }
        val since = overSinceMs ?: nowMs.also { overSinceMs = it }
        return nowMs - since >= holdMs
    }

    companion object {
        const val DEFAULT_HOLD_MS = 10_000L
    }
}

/**
 * Turns the heat warning on once the battery reaches [onTenthsC] (40 °C, owner request,
 * 16 December 2026) and off only once it falls below [offTenthsC], so a battery sitting at about
 * 40 °C does not make the sign flicker on and off. It uses the temperature from the battery reading
 * the chip already takes, so it adds no reading of its own.
 */
class HeatWarningTracker(
    private val onTenthsC: Int = HEAT_ON_TENTHS_C,
    private val offTenthsC: Int = HEAT_OFF_TENTHS_C,
) {
    var isHot: Boolean = false
        private set

    fun update(temperatureTenthsC: Int?): Boolean {
        isHot = when {
            temperatureTenthsC == null -> false
            isHot -> temperatureTenthsC >= offTenthsC
            else -> temperatureTenthsC >= onTenthsC
        }
        return isHot
    }

    companion object {
        const val HEAT_ON_TENTHS_C = 400
        const val HEAT_OFF_TENTHS_C = 390
    }
}

/**
 * Previews and tests fix the battery chip here. While set, its [state] is used as is (null means
 * no chip), and the phone's battery is not read.
 */
data class IslandBatteryChipOverride(
    val state: IslandBatteryChipState?,
    /** The idle pill's power side; made from [state] when not given. */
    val power: IslandPowerDisplay? = null,
)

val LocalIslandBatteryChipOverride = compositionLocalOf<IslandBatteryChipOverride?> { null }

/** The battery chip and the power side of the island, from one battery reading. */
internal data class IslandBatteryNow(
    val chip: IslandBatteryChipState?,
    val power: IslandPowerDisplay?,
)

/**
 * The battery chip for the island right now, read every second on the charger and every 5 s on
 * battery, and not at all while the screen is off. It also records the reading in the charge history, so drain is tracked whenever the island is on.
 */
@Composable
internal fun rememberIslandBatteryChip(): IslandBatteryChipState? = rememberIslandBatteryNow().chip

/**
 * One battery reading for the whole collapsed island: the chip (kept for the activity pills and
 * the expanded heat warning) and the power side of the idle pill (liquid battery, middle readout,
 * low battery and the prayer countdown). Previews and tests that fix the chip get the same chip
 * and a power side made from it.
 */
@Composable
internal fun rememberIslandBatteryNow(): IslandBatteryNow {
    val override = LocalIslandBatteryChipOverride.current
    if (override != null) {
        return IslandBatteryNow(override.state, override.power ?: override.state?.let(IslandPowerModel::fromChip))
    }
    // Fixed previews and screenshot tests never read the phone's battery.
    if (LocalInspectionMode.current || LocalIdleNetworkOverride.current != null) return IslandBatteryNow(null, null)
    val context = LocalContext.current
    val store: BatteryHistoryStore? = remember(context) {
        runCatching { Graph.get(context).cockpit.batteryHistory }.getOrNull()
    }
    val history by (store?.state ?: remember { MutableStateFlow(com.drivelift.app.feature.cockpit.hardware.BatteryHistoryState()) })
        .collectAsState()
    val threshold by (store?.drainWarningMilliAmps ?: remember { MutableStateFlow(BatteryHistoryStore.DEFAULT_DRAIN_WARNING_MA) })
        .collectAsState()
    val tracker = remember { DrainWarningTracker() }
    val lowTracker = remember { LowBatteryTracker() }
    // One heat tracker for the whole island, so the collapsed chip and the expanded banner keep the
    // same on and off state and opening the island never clears the warning early.
    val heatTracker = remember(context) {
        runCatching { Graph.get(context).cockpit.heatWarningTracker }.getOrNull() ?: HeatWarningTracker()
    }
    val cockpit = remember(context) { runCatching { Graph.get(context).cockpit }.getOrNull() }
    val sharedDetails by (cockpit?.liveBatteryDetails ?: remember { MutableStateFlow(BatteryDetails.Unknown) }).collectAsState()
    var details by remember { mutableStateOf<BatteryDetails?>(null) }
    val activeDetails = if (cockpit != null && sharedDetails != BatteryDetails.Unknown) sharedDetails else details
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var warning by remember { mutableStateOf(false) }
    var hot by remember { mutableStateOf(false) }
    var low by remember { mutableStateOf(false) }
    var prayer by remember { mutableStateOf<PrayerTime?>(null) }
    // The island stays composed while the screen is off (it is only hidden), so the reading stops
    // there by hand: reading the battery every second all night was the island's main background cost.
    val screenOnFlow = remember(context) {
        runCatching { Graph.get(context).cockpit.telemetryMonitor.isScreenOn }.getOrNull()
    }
    val screenOn by (screenOnFlow ?: remember { MutableStateFlow(true) }).collectAsState()
    LaunchedEffect(context, threshold, screenOn) {
        if (!screenOn) return@LaunchedEffect
        while (true) {
            val read = withContext(Dispatchers.Default) {
                if (cockpit != null) {
                    runCatching { cockpit.refreshLiveBattery() }.getOrNull()
                } else {
                    runCatching { BatteryDetailsReader.read(context) }.getOrNull()
                }
            }
            val now = System.currentTimeMillis()
            if (read != null && read != BatteryDetails.Unknown) {
                details = read
                warning = tracker.update(now, read, threshold)
                hot = heatTracker.update(read.temperatureTenthsC)
                low = lowTracker.update(read)
                if (cockpit == null) {
                    withContext(Dispatchers.Default) { runCatching { store?.record(now, read) } }
                }
            }
            // The next prayer, for the countdown in its last 10 minutes. Worked out from the clock
            // and the place the widget already uses (no location request).
            if (prayer.let { it == null || it.timeMs <= now }) {
                prayer = withContext(Dispatchers.Default) {
                    runCatching {
                        val (lat, lon) = CockpitWidgetExtras.prayerPlace(context, now)
                        PrayerTimesModel.next(now, lat, lon)
                    }.getOrNull()
                }
            }
            nowMs = now
            val onCharger = read?.let { BatteryHistoryModel.isOnCharger(it) } ?: false
            delay(IslandBatteryChipModel.nextReadDelayMs(System.currentTimeMillis(), onCharger))
        }
    }
    val current = activeDetails ?: return IslandBatteryNow(null, null)
    val minutesLeft = BatteryHistoryModel.minutesLeftOnBattery(history, nowMs, current)
    val chip = IslandBatteryChipModel.state(
        details = current,
        nowMs = nowMs,
        minutesLeftOnBattery = minutesLeft,
        drainWarning = warning,
        heatWarning = hot,
    )
    val power = IslandPowerModel.display(
        details = current,
        nowMs = nowMs,
        minutesLeftOnBattery = minutesLeft,
        drainWarning = warning,
        heatWarning = hot,
        lowBattery = low,
        prayerLabel = prayer?.prayer?.label,
        prayerAtMs = prayer?.timeMs,
    )
    return IslandBatteryNow(chip, power)
}

/** Where the wave and the pulse rest: the pulse is at full brightness there. */
private const val CHIP_MOTION_REST_PHASE = 0.25f

/** Colour of the chip: green full, amber warning, cyan charging, white otherwise. */
internal fun islandBatteryChipTint(state: IslandBatteryChipState): Color = when (state.mode) {
    IslandBatteryChipMode.FULL -> GlassPalette.SuccessGreen
    IslandBatteryChipMode.DRAIN_WARNING -> GlassPalette.HudAmber
    IslandBatteryChipMode.HEAT_WARNING -> GlassPalette.DestructiveRed
    IslandBatteryChipMode.TIME_LEFT -> CockpitLivePalette.White
    IslandBatteryChipMode.CHARGING -> GlassPalette.SuccessGreen
}

/**
 * The battery chip drawn in the collapsed island: an upright battery that fills to the level, with
 * a bolt while charging, and two short lines of text. [showText] false keeps only the battery
 * when the pill has no room. Tapping it calls [onTap] (opens the battery card).
 */
@Composable
internal fun IslandBatteryChip(
    state: IslandBatteryChipState,
    showText: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = LocalReducedMotion.current
    val tint = islandBatteryChipTint(state)
    val warns = state.mode == IslandBatteryChipMode.DRAIN_WARNING || state.mode == IslandBatteryChipMode.HEAT_WARNING
    val animate = !reducedMotion && (warns || state.isCharging)
    // The wave and the amber pulse run a few times when the chip starts charging or warns, then hold
    // still, so the island is not redrawn nonstop while you charge or draw a lot of power.
    val phase by rememberBoundedLoopPhase(
        active = animate,
        periodMs = Tokens.Cockpit.ISLAND_DRAIN_PULSE_MS * 2,
        cycles = Tokens.Cockpit.ISLAND_CHIP_MOTION_CYCLES,
        restAt = CHIP_MOTION_REST_PHASE,
        restartKey = state.mode,
    )
    val pulseAlpha = if (warns && animate) {
        0.55f + 0.45f * ((sin(phase * 2f * PI) + 1.0) / 2.0).toFloat()
    } else {
        1f
    }
    Row(
        modifier = modifier
            // The tag goes ahead of clearAndSetSemantics, which would otherwise clear it.
            .testTag("cockpit-island-battery-${state.mode.name.lowercase(Locale.US)}")
            .graphicsLayer { alpha = pulseAlpha }
            .clickable(onClickLabel = "Open the battery card", role = Role.Button, onClick = onTap)
            .clearAndSetSemantics {
                contentDescription = state.spokenDescription
                role = Role.Button
                onClick(label = "Open the battery card") {
                    onTap()
                    true
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
    ) {
        if (state.mode == IslandBatteryChipMode.HEAT_WARNING) {
            IslandHeatWarningGlyph(tint = tint, wide = showText)
        } else {
            IslandBatteryGlyph(
                level = state.level,
                tint = tint,
                bolt = state.isCharging && !warns,
                wavePhase = if (animate && !warns) phase else null,
            )
        }
        if (showText) {
            Column(
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(Tokens.GridGap, Alignment.CenterVertically),
            ) {
                listOf(state.topText, state.bottomText).forEachIndexed { index, line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = Tokens.Cockpit.IdleStackedRateTextSize,
                            lineHeight = Tokens.Cockpit.IdleStackedRateLineHeight,
                            fontWeight = if (index == 0) FontWeight.SemiBold else FontWeight.Medium,
                            fontFeatureSettings = TABULAR_DIGITS,
                        ),
                        color = if (index == 0) tint else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier.testTag(if (index == 0) "cockpit-island-battery-top" else "cockpit-island-battery-bottom"),
                    )
                }
            }
        }
    }
}

/**
 * The heat warning sign: a filled red triangle with a dark exclamation mark. With text beside it,
 * it takes the battery's width plus one character, since "43°" is one character shorter than the
 * chip's four, so the pill keeps its width; alone it fits the battery's own space.
 */
@Composable
internal fun IslandHeatWarningGlyph(tint: Color, wide: Boolean, modifier: Modifier = Modifier) {
    val mark = CockpitLivePalette.Oled
    val width = if (wide) {
        Tokens.Cockpit.IslandBatteryGlyphWidth + Tokens.Cockpit.IdleStackedRateCharWidth
    } else {
        Tokens.Cockpit.IslandBatteryGlyphWidth
    }
    Canvas(
        modifier = modifier
            .size(width, Tokens.Cockpit.IslandBatteryGlyphHeight)
            .testTag("cockpit-island-heat-glyph"),
    ) {
        val w = size.width
        val h = size.height
        val triangle = Path().apply {
            moveTo(w / 2f, h * 0.06f)
            lineTo(w * 0.98f, h * 0.94f)
            lineTo(w * 0.02f, h * 0.94f)
            close()
        }
        drawPath(triangle, color = tint)
        val barWidth = w * 0.12f
        drawRoundRect(
            color = mark,
            topLeft = Offset(w / 2f - barWidth / 2f, h * 0.36f),
            size = Size(barWidth, h * 0.32f),
            cornerRadius = CornerRadius(barWidth / 2f),
        )
        drawCircle(color = mark, radius = barWidth * 0.62f, center = Offset(w / 2f, h * 0.80f))
    }
}

/**
 * The expanded island's heat warning: the red sign, the temperature and a plain line on what to do,
 * across the full width so it cannot be missed.
 */
@Composable
internal fun IslandHeatWarningBanner(state: IslandBatteryChipState, modifier: Modifier = Modifier) {
    val temperature = state.temperatureTenthsC ?: return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(Tokens.Cockpit.QuickDeckShape)
            .background(GlassPalette.DestructiveGlow)
            .border(Tokens.Hairline, GlassPalette.DestructiveRed, Tokens.Cockpit.QuickDeckShape)
            .padding(horizontal = Tokens.Medium, vertical = Tokens.Small)
            .semantics(mergeDescendants = true) {}
            .testTag("cockpit-heat-warning"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        IslandHeatWarningGlyph(tint = GlassPalette.DestructiveRed, wide = true)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Phone is hot: ${IslandBatteryChipModel.celsiusText(temperature)}",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = GlassPalette.DestructiveRed,
            )
            Text(
                text = "The battery is above 40 \u00B0C. Let the phone cool before fast charging or heavy use.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * A small upright battery. The fill rises to [level]; while charging its top edge moves in a slow
 * wave ([wavePhase]), which stays still with Reduce motion on (null phase).
 */
@Composable
private fun IslandBatteryGlyph(level: Float, tint: Color, bolt: Boolean, wavePhase: Float?) {
    val outline = CockpitLivePalette.White.copy(alpha = 0.85f)
    Canvas(
        modifier = Modifier
            .size(Tokens.Cockpit.IslandBatteryGlyphWidth, Tokens.Cockpit.IslandBatteryGlyphHeight)
            .testTag("cockpit-island-battery-glyph"),
    ) {
        val cap = Tokens.Cockpit.IslandBatteryGlyphCap.toPx()
        val stroke = 1.2f * density
        val bodyTop = cap
        val bodyHeight = size.height - cap
        // Cap
        drawRoundRect(
            color = outline,
            topLeft = Offset(size.width * 0.3f, 0f),
            size = Size(size.width * 0.4f, cap),
            cornerRadius = CornerRadius(cap / 2f),
        )
        // Fill
        val inset = stroke * 1.5f
        val innerHeight = bodyHeight - inset * 2
        val fillHeight = innerHeight * level.coerceIn(0.06f, 1f)
        val fillTop = bodyTop + inset + (innerHeight - fillHeight)
        val path = Path().apply {
            val left = inset
            val right = size.width - inset
            val bottom = bodyTop + bodyHeight - inset
            moveTo(left, bottom)
            lineTo(left, fillTop)
            if (wavePhase != null && level < 0.98f) {
                val amp = 0.9f * density
                val steps = 6
                for (i in 1..steps) {
                    val x = left + (right - left) * i / steps
                    val y = fillTop + amp * sin((i.toFloat() / steps + wavePhase) * 2f * PI).toFloat()
                    lineTo(x, y)
                }
            } else {
                lineTo(right, fillTop)
            }
            lineTo(right, bottom)
            close()
        }
        drawPath(path, color = tint.copy(alpha = 0.9f))
        // Body outline
        drawRoundRect(
            color = outline,
            topLeft = Offset(stroke / 2f, bodyTop + stroke / 2f),
            size = Size(size.width - stroke, bodyHeight - stroke),
            cornerRadius = CornerRadius(2f * density),
            style = Stroke(width = stroke),
        )
        if (bolt) {
            val cx = size.width / 2f
            val top = bodyTop + bodyHeight * 0.2f
            val bottom = bodyTop + bodyHeight * 0.85f
            val mid = (top + bottom) / 2f
            val w = size.width * 0.28f
            val boltPath = Path().apply {
                moveTo(cx + w * 0.4f, top)
                lineTo(cx - w, mid + 0.5f * density)
                lineTo(cx, mid + 0.5f * density)
                lineTo(cx - w * 0.4f, bottom)
                lineTo(cx + w, mid - 0.5f * density)
                lineTo(cx, mid - 0.5f * density)
                close()
            }
            drawPath(boltPath, color = CockpitLivePalette.Oled)
        }
    }
}

@Suppress("unused")
private fun Double.roundTo(): Long = roundToLong()
