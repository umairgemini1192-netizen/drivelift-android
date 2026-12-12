package com.drivelift.app.feature.cockpit.widget

import com.drivelift.app.ui.Tokens
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

/** What the status pill at the top right of the Master Widget says and which colour it uses. */
enum class WidgetStatusTone { READY, DROP_LIVE, TORCH_ON }

data class WidgetStatusPill(val text: String, val tone: WidgetStatusTone)

/** Battery current as shown beside the battery gauge. */
enum class BatteryCurrentTone { DISCHARGING, CHARGING, UNKNOWN }

data class BatteryCurrentReading(
    /** Signed milliamps, negative while the battery drains. Null when the phone does not report it. */
    val milliAmps: Int?,
    val text: String,
    val tone: BatteryCurrentTone,
)

/** Remaining battery charge from `BATTERY_PROPERTY_CHARGE_COUNTER` (converted from uAh to mAh). */
data class BatteryChargeReading(
    /** Remaining charge in mAh, or null when the device does not report a valid counter. */
    val milliAmpHours: Int?,
    val text: String,
)

/** What the Drop control tile on the widget and its in-app preview shows. */
data class WidgetDropTile(val label: String, val active: Boolean, val enabled: Boolean)

/**
 * Pure rules shared by the Home Screen `CockpitGlanceWidget` and the in-app preview
 * (`CockpitMasterWidgetCard`), so both always say the same thing. Nothing here touches Android.
 */
object CockpitWidgetModel {
    const val PINNED_PER_PAGE = 4
    const val CURRENT_AVERAGE_WINDOW = 3
    const val CURRENT_DELTA_THRESHOLD_MA = 10
    const val CHARGE_DELTA_THRESHOLD_MAH = 1
    const val MIN_VALID_TEMP_TENTHS_C = 1
    const val MAX_VALID_TEMP_TENTHS_C = 1000
    private const val UNSUPPORTED_CURRENT = Long.MIN_VALUE
    private const val UNSUPPORTED_CURRENT_INT = Int.MIN_VALUE.toLong()

    /** `• DROP LIVE` beats `• TORCH ON` beats `• READY`. The dot is drawn beside the text, not part of it. */
    fun statusPill(dropLive: Boolean, torchOn: Boolean): WidgetStatusPill = when {
        dropLive -> WidgetStatusPill("DROP LIVE", WidgetStatusTone.DROP_LIVE)
        torchOn -> WidgetStatusPill("TORCH ON", WidgetStatusTone.TORCH_ON)
        else -> WidgetStatusPill("READY", WidgetStatusTone.READY)
    }

    /**
     * Desktop Drop control tile label and state:
     * - Active: `Stop · .c.d` when a LAN IP is active on non-compact layouts, else `Stop`.
     * - Offline: `Drop · Offline` (or `Drop · Off` on compact 4x2) without repeating `No Wi-Fi`.
     * - Ready: `Drop`.
     */
    fun dropTile(
        dropLive: Boolean,
        available: Boolean,
        liveAddress: String? = null,
        compact: Boolean = false,
    ): WidgetDropTile = when {
        dropLive -> {
            val shortAddr = if (compact) null else formatCompactDropAddress(liveAddress)
            WidgetDropTile(
                label = if (shortAddr != null) "Stop \u00B7 $shortAddr" else "Stop",
                active = true,
                enabled = true,
            )
        }
        !available -> WidgetDropTile(
            label = if (compact) "Drop \u00B7 Off" else "Drop \u00B7 Offline",
            active = false,
            enabled = false,
        )
        else -> WidgetDropTile(label = "Drop", active = false, enabled = true)
    }

    internal fun formatCompactDropAddress(rawAddress: String?): String? {
        val cleaned = rawAddress?.trim()
            ?.removePrefix("http://")
            ?.removePrefix("https://")
            ?.substringBefore('/')
            ?.substringBefore(':')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        val octets = cleaned.split('.')
        if (octets.size == 4 && octets.all { it.toIntOrNull() in 0..255 }) {
            return if (cleaned.length <= 10) cleaned else ".${octets[2]}.${octets[3]}"
        }
        return cleaned.takeIf { it.length <= 10 }
    }

    /**
     * Formats battery temperature in tenths of a degree Celsius when valid (`0.1 C .. 100.0 C`).
     * Returns `null` when missing or non-positive (`<= 0`, `null`, or `Int.MIN_VALUE`) so
     * fabricated `0 C` or `null` values are never rendered.
     */
    fun formatBatteryTemperature(temperatureTenthsC: Int?): String? {
        val valid = temperatureTenthsC?.takeIf { it in MIN_VALID_TEMP_TENTHS_C..MAX_VALID_TEMP_TENTHS_C }
            ?: return null
        val whole = valid / 10
        val tenth = valid % 10
        return if (tenth == 0) {
            "$whole\u00B0C"
        } else {
            String.format(Locale.US, "%d.%d\u00B0C", whole, tenth)
        }
    }

    /** Formats secondary battery caption combining charge counter and valid battery temperature. */
    fun formatBatterySecondaryCaption(
        charge: BatteryChargeReading,
        temperatureTenthsC: Int?,
    ): String {
        val tempText = formatBatteryTemperature(temperatureTenthsC) ?: return charge.text
        val mah = charge.milliAmpHours
        return if (mah != null) {
            String.format(Locale.US, "%.1fAh \u00B7 %s", mah / 1000.0, tempText)
        } else {
            tempText
        }
    }

    /** True when a `BatteryManager` current property value represents a valid hardware reading. */
    fun isValidCurrentSample(microAmps: Long): Boolean =
        microAmps != UNSUPPORTED_CURRENT && microAmps != UNSUPPORTED_CURRENT_INT

    /**
     * Converts a raw `BatteryManager` microamp reading to a non-negative milliamp magnitude using
     * half-up rounding to match Ampere's mA readout.
     */
    /** Below this raw magnitude the phone is taken to report milliamps (see [normalizeMicroAmpsToMilliAmps]). */
    const val MILLIAMP_REPORTING_LIMIT = 10_000L

    fun normalizeMicroAmpsToMilliAmps(microAmps: Long): Long? {
        if (!isValidCurrentSample(microAmps)) return null
        val absUa = abs(microAmps)
        if (absUa == 0L) return 0L
        // Some phones report the current in milliamps rather than the microamps Android documents.
        // A screen-on phone never draws under 10 mA, so a figure that small is already milliamps.
        if (absUa < MILLIAMP_REPORTING_LIMIT) return absUa
        return (absUa + 500L) / 1000L
    }

    /**
     * Selects the best available raw current sample in microamps: prefers `CURRENT_NOW` when valid
     * and non-zero (or when `CURRENT_AVERAGE` is also zero/invalid), and falls back to
     * `BATTERY_PROPERTY_CURRENT_AVERAGE` whenever `CURRENT_NOW` is unsupported or transiently zero.
     */
    fun selectPreferredCurrentMicroAmps(currentNowMicroAmps: Long, currentAverageMicroAmps: Long): Long {
        val nowValid = isValidCurrentSample(currentNowMicroAmps)
        val avgValid = isValidCurrentSample(currentAverageMicroAmps)
        return when {
            nowValid && currentNowMicroAmps != 0L -> currentNowMicroAmps
            avgValid && currentAverageMicroAmps != 0L -> currentAverageMicroAmps
            nowValid -> currentNowMicroAmps
            avgValid -> currentAverageMicroAmps
            else -> UNSUPPORTED_CURRENT
        }
    }

    /**
     * Formats an already-normalized milliamp magnitude with sign driven by charging state so
     * charging reads `+2,450 mA` and discharging reads `-510 mA`.
     */
    fun formatBatteryCurrentMilliAmps(magnitudeMa: Long, isCharging: Boolean): BatteryCurrentReading {
        val safeMagnitude = magnitudeMa.coerceAtLeast(0L)
        val signed = if (isCharging) safeMagnitude else -safeMagnitude
        val asInt = signed.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
        val digits = String.format(Locale.US, "%,d", safeMagnitude)
        val text = when {
            safeMagnitude == 0L -> "0 mA"
            isCharging -> "+$digits mA"
            else -> "-$digits mA"
        }
        return BatteryCurrentReading(
            milliAmps = asInt,
            text = text,
            tone = if (isCharging) BatteryCurrentTone.CHARGING else BatteryCurrentTone.DISCHARGING,
        )
    }

    /**
     * Battery current from `BATTERY_PROPERTY_CURRENT_NOW` (microamps). The sign is taken from the
     * charging state rather than the raw value, because phones disagree about which way is
     * positive: charging reads `+2,450 mA`, discharging reads `-510 mA`.
     */
    fun formatBatteryCurrent(microAmps: Long, isCharging: Boolean): BatteryCurrentReading {
        val magnitudeMa = normalizeMicroAmpsToMilliAmps(microAmps) ?: return unknownCurrent()
        return formatBatteryCurrentMilliAmps(magnitudeMa, isCharging)
    }

    fun unknownCurrent(): BatteryCurrentReading =
        BatteryCurrentReading(milliAmps = null, text = "-- mA", tone = BatteryCurrentTone.UNKNOWN)

    /**
     * Remaining battery charge from `BATTERY_PROPERTY_CHARGE_COUNTER` (microamp-hours -> mAh).
     * Values <= 0 or [Long.MIN_VALUE] / [Int.MIN_VALUE] indicate unsupported hardware.
     */
    fun formatBatteryCharge(microAmpHours: Long): BatteryChargeReading {
        if (microAmpHours == UNSUPPORTED_CURRENT ||
            microAmpHours == Int.MIN_VALUE.toLong() ||
            microAmpHours <= 0L
        ) {
            return unknownCharge()
        }
        val mah = (microAmpHours / 1000L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        if (mah <= 0) return unknownCharge()
        val digits = String.format(Locale.US, "%,d", mah)
        return BatteryChargeReading(milliAmpHours = mah, text = "$digits mAh")
    }

    fun unknownCharge(): BatteryChargeReading =
        BatteryChargeReading(milliAmpHours = null, text = "-- mAh")

    /** True when a change in charge counter (mAh) is big enough to redraw the widget. */
    fun chargeChangedEnough(
        previous: Int?,
        current: Int?,
        thresholdMah: Int = CHARGE_DELTA_THRESHOLD_MAH,
    ): Boolean {
        if (previous == null && current == null) return false
        if (previous == null || current == null) return true
        return abs(previous - current) >= thresholdMah
    }

    /** True when a change in current is big enough to redraw the widget. */
    fun currentChangedEnough(
        previous: Int?,
        current: Int?,
        thresholdMa: Int = CURRENT_DELTA_THRESHOLD_MA,
    ): Boolean {
        if (previous == null && current == null) return false
        if (previous == null || current == null) return true
        if ((previous >= 0) != (current >= 0)) return true
        return abs(previous - current) >= thresholdMa
    }

    fun pageCount(totalApps: Int, perPage: Int = PINNED_PER_PAGE): Int =
        if (totalApps <= 0) 1 else ceil(totalApps / perPage.toDouble()).toInt()

    /** Wraps around: past the last page is the first, before the first is the last. */
    fun wrapPage(page: Int, pageCount: Int): Int {
        if (pageCount <= 1) return 0
        return Math.floorMod(page, pageCount)
    }

    fun <T> pageSlice(apps: List<T>, page: Int, perPage: Int = PINNED_PER_PAGE): List<T> {
        if (apps.isEmpty()) return emptyList()
        val safePage = wrapPage(page, pageCount(apps.size, perPage))
        return apps.drop(safePage * perPage).take(perPage)
    }
}

/**
 * Rolling N-sample (default 3, about 6 s at 2 s sampling) battery current averager matching
 * Ampere's responsive mA output. Normalizes microamps to milliamps, prefers
 * `BATTERY_PROPERTY_CURRENT_NOW` with fallback to `BATTERY_PROPERTY_CURRENT_AVERAGE` when missing or
 * transiently zero, and immediately clears the window whenever the charging state flips so
 * plug/unplug transitions respond without lag. When the caller passes the sample time
 * (`SystemClock.elapsedRealtime`), samples older than [maxSampleAgeMs] are dropped first, so a
 * reading taken after a long pause (screen off) is never averaged with stale minutes-old values.
 */
class BatteryCurrentRollingAverage(
    private val windowSize: Int = CockpitWidgetModel.CURRENT_AVERAGE_WINDOW,
    private val maxSampleAgeMs: Long = Tokens.Cockpit.BATTERY_CURRENT_SAMPLE_MAX_AGE_MS,
) {
    private data class Sample(val milliAmps: Long, val atElapsedMs: Long?)

    private val lock = Any()
    private val samples = ArrayDeque<Sample>()
    private var lastCharging: Boolean? = null

    val sampleCount: Int
        get() = synchronized(lock) { samples.size }

    fun reset() {
        synchronized(lock) {
            samples.clear()
            lastCharging = null
        }
    }

    fun record(
        currentNowMicroAmps: Long,
        currentAverageMicroAmps: Long = Long.MIN_VALUE,
        isCharging: Boolean,
        nowElapsedMs: Long? = null,
    ): BatteryCurrentReading = synchronized(lock) {
        if (lastCharging != null && lastCharging != isCharging) {
            samples.clear()
        }
        lastCharging = isCharging
        if (nowElapsedMs != null) {
            samples.removeAll { sample ->
                sample.atElapsedMs != null &&
                    (nowElapsedMs - sample.atElapsedMs !in 0L..maxSampleAgeMs)
            }
        }

        val chosenMicroAmps = CockpitWidgetModel.selectPreferredCurrentMicroAmps(
            currentNowMicroAmps = currentNowMicroAmps,
            currentAverageMicroAmps = currentAverageMicroAmps,
        )
        val normalizedMa = CockpitWidgetModel.normalizeMicroAmpsToMilliAmps(chosenMicroAmps)
        if (normalizedMa != null) {
            if (samples.size >= windowSize.coerceAtLeast(1)) {
                samples.removeFirst()
            }
            samples.addLast(Sample(normalizedMa, nowElapsedMs))
        }
        if (samples.isEmpty()) {
            return@synchronized CockpitWidgetModel.unknownCurrent()
        }
        val sum = samples.sumOf { it.milliAmps }
        val count = samples.size.toLong()
        val meanMa = (sum + count / 2L) / count
        CockpitWidgetModel.formatBatteryCurrentMilliAmps(meanMa, isCharging)
    }
}

/**
 * Remembers which amber gauge alerts are on between readings, so each alert follows its enter
 * and clear values in [Tokens.Cockpit] (hysteresis) instead of flickering at one line. One
 * instance serves the whole process; the widget and the island read through it.
 */
class CockpitAlertLatch {
    private val lock = Any()
    private var battery: BatteryAlerts? = null
    private var ram: Boolean? = null

    fun battery(
        percent: Int,
        isCharging: Boolean,
        currentMilliAmps: Int?,
        temperatureTenthsC: Int?,
    ): BatteryAlerts = synchronized(lock) {
        CockpitHudBitmapRenderer.batteryAlerts(
            percent = percent,
            isCharging = isCharging,
            currentMilliAmps = currentMilliAmps,
            temperatureTenthsC = temperatureTenthsC,
            previous = battery,
        ).also { battery = it }
    }

    fun ram(usedPercent: Int, lowMemory: Boolean): Boolean = synchronized(lock) {
        CockpitHudBitmapRenderer.ramAlert(usedPercent, lowMemory, previous = ram).also { ram = it }
    }

    fun reset() {
        synchronized(lock) {
            battery = null
            ram = null
        }
    }
}
