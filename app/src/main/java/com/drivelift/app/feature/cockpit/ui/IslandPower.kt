package com.drivelift.app.feature.cockpit.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsModel
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryModel
import com.drivelift.app.ui.CockpitLivePalette
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LocalReducedMotion
import com.drivelift.app.ui.TABULAR_DIGITS
import com.drivelift.app.ui.Tokens
import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/** How fast the charger is filling the battery, which colours the liquid battery. */
enum class ChargeSpeed { SLOW, NORMAL, FAST }

/** What the island's power side is showing. Alerts come first, then charging. */
enum class IslandPowerMode { ON_BATTERY, CHARGING, FULL, LOW, HEAT, DRAIN }

/** One figure of the island's middle readout: a value over its unit, for example 1800 over mA. */
data class IslandReadout(val value: String, val unit: String, val spoken: String, val kind: Kind) {
    enum class Kind { CURRENT, POWER, TEMPERATURE, TIME, PRAYER, ALERT }
}

/**
 * The battery side of the collapsed island (owner request, 18 December 2026: signal on the left,
 * charge on the right, a live readout cycling mA, W and °C in the middle).
 */
data class IslandPowerDisplay(
    val mode: IslandPowerMode,
    /** 0 to 100, or null when the phone did not say. */
    val percent: Int?,
    /** 0 to 1, for the liquid fill. */
    val level: Float,
    val isCharging: Boolean,
    val speed: ChargeSpeed?,
    /** Every figure the readout steps through, in order. */
    val readouts: List<IslandReadout>,
    /** The figure on show now. */
    val readout: IslandReadout?,
    val spokenDescription: String,
) {
    val percentText: String get() = percent?.let { "$it%" } ?: "--"
}

/** Pure rules for [IslandPowerDisplay]; nothing here touches Android. */
object IslandPowerModel {
    /** Below this many watts the charger counts as slow. */
    const val SLOW_BELOW_WATTS = 7.5

    /** At or above this many watts the charger counts as fast. */
    const val FAST_FROM_WATTS = 18.0

    /** On the charger the readout steps to its next figure this often. */
    const val CHARGING_STEP_MS = Tokens.Cockpit.READOUT_CHARGING_STEP_MS

    /** On battery the readout steps with each reading, every 5 s. */
    const val BATTERY_STEP_MS = Tokens.Cockpit.READOUT_BATTERY_STEP_MS

    /** The prayer countdown takes the readout in the last [PRAYER_LEAD_MS] before a prayer. */
    const val PRAYER_LEAD_MS = 10L * 60_000L

    fun chargeSpeed(watts: Double?): ChargeSpeed? = when {
        watts == null || watts <= 0.05 -> null
        watts < SLOW_BELOW_WATTS -> ChargeSpeed.SLOW
        watts < FAST_FROM_WATTS -> ChargeSpeed.NORMAL
        else -> ChargeSpeed.FAST
    }

    /** "37°" from tenths of a degree. */
    fun degreesText(tenthsC: Int): String = "${(tenthsC / 10.0).roundToInt().coerceIn(-9, 99)}\u00B0"

    /** "12.4" or "120": watts without the unit, at most four characters. */
    fun wattsValue(watts: Double): String = when {
        watts < 9.95 -> String.format(Locale.US, "%.1f", watts)
        watts < 99.95 -> String.format(Locale.US, "%.1f", watts).let { if (it.length > 4) watts.roundToInt().toString() else it }
        else -> watts.roundToInt().coerceAtMost(999).toString()
    }

    /** Which of [count] figures shows at [nowMs], stepping every [stepMs]. */
    fun readoutIndex(nowMs: Long, count: Int, stepMs: Long): Int =
        if (count <= 0 || stepMs <= 0L) 0 else Math.floorMod(nowMs / stepMs, count.toLong()).toInt()

    /** The prayer readout when [prayerAtMs] is within [PRAYER_LEAD_MS] of [nowMs], else null. */
    fun prayerReadout(nowMs: Long, prayerLabel: String?, prayerAtMs: Long?): IslandReadout? {
        if (prayerLabel == null || prayerAtMs == null) return null
        val left = prayerAtMs - nowMs
        if (left <= 0L || left > PRAYER_LEAD_MS) return null
        val minutes = ((left + 59_999L) / 60_000L).coerceIn(1L, 10L)
        return IslandReadout(
            value = "${minutes}m",
            unit = prayerLabel.take(4),
            spoken = "$prayerLabel in $minutes minutes",
            kind = IslandReadout.Kind.PRAYER,
        )
    }

    fun display(
        details: BatteryDetails,
        nowMs: Long,
        minutesLeftOnBattery: Long?,
        drainWarning: Boolean = false,
        heatWarning: Boolean = false,
        lowBattery: Boolean = false,
        prayerLabel: String? = null,
        prayerAtMs: Long? = null,
    ): IslandPowerDisplay? {
        val percent = details.percent ?: return null
        val level = (percent / 100f).coerceIn(0f, 1f)
        val onCharger = BatteryHistoryModel.isOnCharger(details)
        val full = onCharger && (details.status == BatteryChargeStatus.FULL || percent >= 100)
        val charging = onCharger && details.isCharging && !full
        val watts = if (charging) BatteryDetailsModel.powerWatts(details)?.takeIf { it > 0.05 } else null
        val speed = if (charging) chargeSpeed(watts) ?: ChargeSpeed.NORMAL else null
        val temperature = details.temperatureTenthsC
        val current = details.currentMilliAmps

        val readouts = buildList {
            if (charging) {
                current?.takeIf { it > 0 }?.let {
                    add(IslandReadout(IslandBatteryChipModel.milliAmpsText(it), "mA", "$it milliamps in", IslandReadout.Kind.CURRENT))
                }
                watts?.let {
                    add(IslandReadout(wattsValue(it), "W", String.format(Locale.US, "%.1f watts", it), IslandReadout.Kind.POWER))
                }
            } else if (full) {
                // Full on the charger the battery may still top up or may run the phone (owner
                // report, 19 December 2026: the middle stayed empty at 100% on the charger).
                current?.takeIf { it != 0 }?.let {
                    val amount = kotlin.math.abs(it)
                    val inward = it > 0
                    add(
                        IslandReadout(
                            IslandBatteryChipModel.milliAmpsText(amount),
                            "mA",
                            if (inward) "$amount milliamps in, topping up" else "drawing $amount milliamps",
                            IslandReadout.Kind.CURRENT,
                        ),
                    )
                }
                BatteryDetailsModel.powerWatts(details)?.takeIf { it > 0.05 }?.let {
                    add(IslandReadout(wattsValue(it), "W", String.format(Locale.US, "%.1f watts", it), IslandReadout.Kind.POWER))
                }
            } else if (!onCharger) {
                current?.takeIf { it < 0 }?.let {
                    val drain = -it
                    add(IslandReadout(IslandBatteryChipModel.milliAmpsText(drain), "mA", "drawing $drain milliamps", IslandReadout.Kind.CURRENT))
                }
            }
            temperature?.let {
                add(IslandReadout(degreesText(it), "C", "battery ${IslandBatteryChipModel.celsiusText(it)}", IslandReadout.Kind.TEMPERATURE))
            }
            val minutes = when {
                full -> null
                onCharger -> BatteryDetailsModel.minutesUntilFull(details)
                else -> minutesLeftOnBattery
            }
            if (minutes != null && minutes > 0) {
                add(
                    IslandReadout(
                        value = IslandBatteryChipModel.compactDuration(minutes),
                        unit = if (onCharger) "full" else "left",
                        spoken = if (onCharger) {
                            "${BatteryDetailsModel.durationText(minutes)} until full"
                        } else {
                            "about ${BatteryDetailsModel.durationText(minutes)} left"
                        },
                        kind = IslandReadout.Kind.TIME,
                    ),
                )
            }
        }

        val mode = when {
            heatWarning && temperature != null -> IslandPowerMode.HEAT
            drainWarning && !onCharger -> IslandPowerMode.DRAIN
            lowBattery && !onCharger -> IslandPowerMode.LOW
            full -> IslandPowerMode.FULL
            onCharger -> IslandPowerMode.CHARGING
            else -> IslandPowerMode.ON_BATTERY
        }
        // Alerts hold the readout: the heat or drain figure stays on show while it lasts.
        val alertReadout = when (mode) {
            IslandPowerMode.HEAT -> IslandReadout(
                degreesText(temperature ?: 0),
                "hot",
                "warning, battery is hot, ${IslandBatteryChipModel.celsiusText(temperature ?: 0)}",
                IslandReadout.Kind.ALERT,
            )
            IslandPowerMode.DRAIN -> readouts.firstOrNull { it.kind == IslandReadout.Kind.CURRENT }
                ?.copy(kind = IslandReadout.Kind.ALERT, spoken = "high drain, ${readouts.first().spoken}")
            else -> null
        }
        val prayer = prayerReadout(nowMs, prayerLabel, prayerAtMs)
        val step = if (onCharger) CHARGING_STEP_MS else BATTERY_STEP_MS
        val shown = alertReadout ?: prayer ?: readouts.getOrNull(readoutIndex(nowMs, readouts.size, step))

        val spoken = buildString {
            append(
                when (mode) {
                    IslandPowerMode.HEAT -> "Warning, phone battery is hot"
                    IslandPowerMode.DRAIN -> "High battery drain"
                    IslandPowerMode.LOW -> "Battery low"
                    IslandPowerMode.FULL -> "Battery full"
                    IslandPowerMode.CHARGING -> if (details.isCharging) {
                        when (speed) {
                            ChargeSpeed.SLOW -> "Charging slowly"
                            ChargeSpeed.FAST -> "Fast charging"
                            else -> "Charging"
                        }
                    } else {
                        "Plugged in, not charging"
                    }
                    IslandPowerMode.ON_BATTERY -> "On battery"
                },
            )
            append(", battery $percent percent")
            shown?.let { append(", ${it.spoken}") }
        }
        return IslandPowerDisplay(
            mode = mode,
            percent = percent,
            level = if (full) 1f else level,
            isCharging = charging,
            speed = speed,
            readouts = readouts,
            readout = shown,
            spokenDescription = spoken,
        )
    }

    /** The same display from a fixed battery chip, for previews and tests that set one. */
    fun fromChip(chip: IslandBatteryChipState): IslandPowerDisplay {
        val percent = (chip.level * 100f).roundToInt().coerceIn(0, 100)
        val mode = when (chip.mode) {
            IslandBatteryChipMode.CHARGING -> IslandPowerMode.CHARGING
            IslandBatteryChipMode.FULL -> IslandPowerMode.FULL
            IslandBatteryChipMode.TIME_LEFT -> if (chip.isCharging) IslandPowerMode.CHARGING else IslandPowerMode.ON_BATTERY
            IslandBatteryChipMode.DRAIN_WARNING -> IslandPowerMode.DRAIN
            IslandBatteryChipMode.HEAT_WARNING -> IslandPowerMode.HEAT
        }
        val kind = when {
            chip.mode == IslandBatteryChipMode.HEAT_WARNING || chip.mode == IslandBatteryChipMode.DRAIN_WARNING -> IslandReadout.Kind.ALERT
            chip.bottomText == "mA" -> IslandReadout.Kind.CURRENT
            chip.bottomText.endsWith("W") -> IslandReadout.Kind.POWER
            else -> IslandReadout.Kind.TIME
        }
        val readout = if (chip.mode == IslandBatteryChipMode.FULL) {
            null
        } else if (chip.bottomText.endsWith("W") && chip.topText.endsWith("%")) {
            IslandReadout(chip.bottomText.removeSuffix("W"), "W", chip.spokenDescription, IslandReadout.Kind.POWER)
        } else {
            IslandReadout(chip.topText, chip.bottomText, chip.spokenDescription, kind)
        }
        return IslandPowerDisplay(
            mode = mode,
            percent = percent,
            level = chip.level,
            isCharging = chip.isCharging && mode == IslandPowerMode.CHARGING,
            speed = if (chip.isCharging && mode == IslandPowerMode.CHARGING) ChargeSpeed.NORMAL else null,
            readouts = listOfNotNull(readout),
            readout = readout,
            spokenDescription = chip.spokenDescription,
        )
    }

    /** Width in dp of the liquid battery and its percent ("100%"). */
    fun batteryWidthDp(fontScale: Float = 1f, withPercent: Boolean = true): Float {
        val glyph = Tokens.Cockpit.IslandLiquidBatteryWidth.value
        if (!withPercent) return glyph
        return glyph + Tokens.Tiny.value + (4 * Tokens.Cockpit.IdleRateCharWidth.value * fontScale.coerceAtLeast(0.5f))
    }

    /** Width in dp of the two-line readout (four characters at most per line). */
    fun readoutWidthDp(fontScale: Float = 1f): Float =
        IslandBatteryChipModel.MAX_CHARS * Tokens.Cockpit.IdleStackedRateCharWidth.value * fontScale.coerceAtLeast(0.5f)
}

/**
 * Low battery for the island: on at 20% or less off the charger, off again at 23% or more or on
 * the charger, so a level near the line does not make the amber glow flicker.
 */
class LowBatteryTracker {
    var isLow: Boolean = false
        private set

    fun update(details: BatteryDetails): Boolean {
        val percent = details.percent
        isLow = when {
            percent == null || BatteryHistoryModel.isOnCharger(details) -> false
            isLow -> percent < Tokens.Cockpit.BATTERY_LOW_CLEAR_PERCENT
            else -> percent <= Tokens.Cockpit.BATTERY_LOW_ENTER_PERCENT
        }
        return isLow
    }
}

/** Colour of the liquid: amber slow, green normal, cyan fast; green full; alerts their own. */
internal fun islandPowerTint(display: IslandPowerDisplay): Color = when (display.mode) {
    IslandPowerMode.HEAT -> GlassPalette.DestructiveRed
    IslandPowerMode.DRAIN, IslandPowerMode.LOW -> GlassPalette.HudAmber
    IslandPowerMode.FULL -> GlassPalette.SuccessGreen
    IslandPowerMode.CHARGING -> when (display.speed) {
        ChargeSpeed.SLOW -> GlassPalette.HudAmber
        ChargeSpeed.FAST -> GlassPalette.PrimaryCyan
        else -> GlassPalette.SuccessGreen
    }
    IslandPowerMode.ON_BATTERY -> CockpitLivePalette.White
}

/** Colour of a readout figure. */
internal fun islandReadoutTint(readout: IslandReadout, display: IslandPowerDisplay): Color = when (readout.kind) {
    IslandReadout.Kind.ALERT -> islandPowerTint(display)
    IslandReadout.Kind.PRAYER -> CockpitLivePalette.Emerald
    IslandReadout.Kind.TEMPERATURE -> GlassPalette.HudAmber
    IslandReadout.Kind.POWER -> GlassPalette.PrimaryCyan
    IslandReadout.Kind.CURRENT -> if (display.isCharging) GlassPalette.SuccessGreen else CockpitLivePalette.White
    IslandReadout.Kind.TIME -> CockpitLivePalette.White
}

/**
 * The right end of the island: a sideways battery filled with liquid whose surface moves in a
 * wave while charging, coloured by how fast it charges, with the percent beside it. Tapping it
 * opens the battery card.
 */
@Composable
internal fun IslandPowerBattery(
    display: IslandPowerDisplay,
    showPercent: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = islandPowerTint(display)
    // The wave runs only while energy goes in: on the charger the battery cost does not matter.
    // The clock is handed on unread, so only the drawing reads it and nothing recomposes per frame.
    val clock = rememberIslandTicker(active = display.isCharging)
    Row(
        modifier = modifier
            .testTag("cockpit-island-power-${display.mode.name.lowercase(Locale.US)}")
            .clickable(onClickLabel = "Open the battery card", role = Role.Button, onClick = onTap)
            .clearAndSetSemantics {
                contentDescription = display.spokenDescription
                role = Role.Button
                onClick(label = "Open the battery card") {
                    onTap()
                    true
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
    ) {
        if (showPercent) {
            Text(
                text = display.percentText,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = TABULAR_DIGITS,
                ),
                color = if (display.mode == IslandPowerMode.ON_BATTERY) CockpitLivePalette.White else tint,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                modifier = Modifier.testTag("cockpit-island-power-percent"),
            )
        }
        IslandLiquidBattery(
            level = display.level,
            tint = tint,
            bolt = display.isCharging,
            clock = if (display.isCharging) clock else null,
        )
    }
}


/** A sideways battery with a liquid fill, a moving surface and rising bubbles while charging. */
@Composable
internal fun IslandLiquidBattery(
    level: Float,
    tint: Color,
    bolt: Boolean,
    clock: State<Long>?,
    modifier: Modifier = Modifier,
) {
    val outline = CockpitLivePalette.White.copy(alpha = 0.8f)
    Canvas(
        modifier = modifier
            .size(Tokens.Cockpit.IslandLiquidBatteryWidth, Tokens.Cockpit.IslandLiquidBatteryHeight)
            .testTag("cockpit-island-liquid-battery"),
    ) {
        // Read here, in the drawing, so each tick redraws without recomposing.
        val time = clock?.value
        val wavePhase = time?.let { islandLoopPhase(it, Tokens.Cockpit.CHARGE_WAVE_PERIOD_MS) }
        val bubblePhase = time?.let { islandLoopPhase(it, Tokens.Cockpit.CHARGE_BUBBLE_PERIOD_MS) }
        val stroke = 1.2f * density
        val nub = 2f * density
        val bodyWidth = size.width - nub - stroke
        val radius = CornerRadius(3f * density)
        val inset = stroke * 1.6f
        val innerLeft = inset
        val innerTop = inset
        val innerWidth = bodyWidth - inset * 2f
        val innerHeight = size.height - inset * 2f
        // The liquid fills from the left; its right edge is the moving surface.
        val fillRight = innerLeft + innerWidth * level.coerceIn(0.05f, 1f)
        val inner = Path().apply {
            addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                    left = innerLeft,
                    top = innerTop,
                    right = innerLeft + innerWidth,
                    bottom = innerTop + innerHeight,
                    cornerRadius = CornerRadius(1.6f * density),
                ),
            )
        }
        clipPath(inner) {
            // Faint track so an empty battery still reads as a battery.
            drawRect(color = tint.copy(alpha = 0.14f), topLeft = Offset(innerLeft, innerTop), size = Size(innerWidth, innerHeight))
            val liquid = Path().apply {
                moveTo(innerLeft, innerTop)
                if (wavePhase != null && level < 0.98f) {
                    val amp = 1.3f * density
                    val steps = 8
                    for (i in 0..steps) {
                        val y = innerTop + innerHeight * i / steps
                        val x = fillRight + amp * sin(((i.toFloat() / steps) * 1.5f + wavePhase) * 2f * PI).toFloat()
                        lineTo(x, y)
                    }
                } else {
                    lineTo(fillRight, innerTop)
                    lineTo(fillRight, innerTop + innerHeight)
                }
                lineTo(innerLeft, innerTop + innerHeight)
                close()
            }
            drawPath(liquid, color = tint.copy(alpha = 0.92f))
            // A lighter band near the surface gives the liquid depth.
            drawPath(liquid, color = Color.White.copy(alpha = 0.10f), style = Stroke(width = 1f * density))
            if (bubblePhase != null && level > 0.15f) {
                listOf(0.18f, 0.52f, 0.84f).forEachIndexed { index, offset ->
                    val p = (bubblePhase + offset) % 1f
                    val x = innerLeft + (fillRight - innerLeft) * (0.2f + 0.25f * index)
                    val y = innerTop + innerHeight * (1f - p)
                    drawCircle(color = Color.White.copy(alpha = 0.45f * (1f - p)), radius = (0.8f + 0.4f * index) * density, center = Offset(x, y))
                }
            }
        }
        drawRoundRect(
            color = outline,
            topLeft = Offset(stroke / 2f, stroke / 2f),
            size = Size(bodyWidth, size.height - stroke),
            cornerRadius = radius,
            style = Stroke(width = stroke),
        )
        drawRoundRect(
            color = outline,
            topLeft = Offset(bodyWidth + stroke / 2f, size.height * 0.32f),
            size = Size(nub, size.height * 0.36f),
            cornerRadius = CornerRadius(nub / 2f),
        )
        if (bolt) {
            val cx = bodyWidth / 2f
            val cy = size.height / 2f
            val h = size.height * 0.36f
            val w = h * 0.55f
            val boltPath = Path().apply {
                moveTo(cx + w * 0.2f, cy - h)
                lineTo(cx - w, cy + 0.15f * h)
                lineTo(cx - 0.05f * w, cy + 0.15f * h)
                lineTo(cx - w * 0.2f, cy + h)
                lineTo(cx + w, cy - 0.15f * h)
                lineTo(cx + 0.05f * w, cy - 0.15f * h)
                close()
            }
            drawPath(boltPath, color = CockpitLivePalette.Oled)
            drawPath(boltPath, color = Color.White.copy(alpha = 0.9f), style = Stroke(width = 0.6f * density))
        }
    }
}

/**
 * The island's middle readout: one figure over its unit (1800 over mA, 12.4 over W, 37° over C,
 * 32m over full), stepping to the next with a short slide. With Reduce motion on it changes in
 * place.
 */
@Composable
internal fun IslandMiddleReadout(display: IslandPowerDisplay, modifier: Modifier = Modifier) {
    val readout = display.readout ?: return
    val reducedMotion = LocalReducedMotion.current
    AnimatedContent(
        targetState = readout,
        transitionSpec = {
            if (reducedMotion) {
                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            } else {
                val slide = Tokens.Cockpit.READOUT_SLIDE_MS
                (slideInVertically(tween(slide)) { it / 2 } + fadeIn(tween(slide))) togetherWith
                    (slideOutVertically(tween(slide)) { -it / 2 } + fadeOut(tween(slide)))
            }
        },
        contentKey = { it.kind to it.unit },
        label = "island-readout",
        modifier = modifier.testTag("cockpit-island-readout"),
    ) { shown ->
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(Tokens.GridGap, Alignment.CenterVertically),
            modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = shown.spoken },
        ) {
            Text(
                text = shown.value,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = Tokens.Cockpit.IdleStackedRateTextSize,
                    lineHeight = Tokens.Cockpit.IdleStackedRateLineHeight,
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = TABULAR_DIGITS,
                ),
                color = islandReadoutTint(shown, display),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                modifier = Modifier.testTag("cockpit-island-readout-value"),
            )
            Text(
                text = shown.unit,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = Tokens.Cockpit.IdleStackedRateTextSize,
                    lineHeight = Tokens.Cockpit.IdleStackedRateLineHeight,
                    fontWeight = FontWeight.Medium,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
        }
    }
}

