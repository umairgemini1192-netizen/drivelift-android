package com.drivelift.app.feature.cockpit.hardware

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetModel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Where the power comes from, from `BatteryManager.EXTRA_PLUGGED`. */
enum class BatteryPlug { AC, USB, WIRELESS, DOCK, NONE }

/** What the battery is doing, from `BatteryManager.EXTRA_STATUS`. */
enum class BatteryChargeStatus { CHARGING, DISCHARGING, FULL, NOT_CHARGING, UNKNOWN }

/** Battery condition, from `BatteryManager.EXTRA_HEALTH`. */
enum class BatteryHealth { GOOD, OVERHEAT, COLD, OVER_VOLTAGE, DEAD, FAILURE, UNKNOWN }

/** How the charging liquid on the Battery screen is coloured. */
enum class BatteryLiquidTone { CHARGING, NORMAL, LOW, HOT }

/** Active network transport sampled alongside battery readings (no new service or permission). */
enum class BatteryNetworkTransport { WIFI, MOBILE }

/**
 * Everything Android tells an app about the battery at one moment. A null field means the phone
 * did not report it; the screen then says "Not reported" instead of a made-up figure.
 */
data class BatteryDetails(
    val percent: Int?,
    val status: BatteryChargeStatus,
    val plug: BatteryPlug,
    /** Signed milliamps: positive while charging, negative while the battery drains. */
    val currentMilliAmps: Int?,
    val voltageMilliVolts: Int?,
    val temperatureTenthsC: Int?,
    val health: BatteryHealth,
    val technology: String?,
    /** Charge left in the battery now, from the charge counter. */
    val chargeMilliAmpHours: Int?,
    /** Charge cycles, reported by Android 14 and later on phones that support it. */
    val cycleCount: Int?,
    /** Android's own estimate of the time to a full battery, in milliseconds. */
    val systemChargeTimeRemainingMs: Long?,
    /** The charger's own rating, when the phone reports it (not every phone does). */
    val chargerMaxMilliAmps: Int? = null,
    val chargerMaxMilliVolts: Int? = null,
    /** True when Android is set to manual brightness, false for Auto, null when unavailable. */
    val manualBrightness: Boolean? = null,
    /** Active network transport (Wi-Fi or mobile data), null when offline or unavailable. */
    val networkTransport: BatteryNetworkTransport? = null,
    /** True when [manualBrightness] and [networkTransport] were sampled on this read (event-driven sampler only). */
    val habitsContextSampled: Boolean = false,
    /**
     * The drain averaged over the last few minutes on battery (negative milliamps), so "time left"
     * moves smoothly instead of jumping with each reading (owner report, 23 December 2026 PKT:
     * 14 h 53, 7 h 03, 7 h 20 and 4 h 11 within two minutes). Null until there is one reading.
     */
    val averageDrainMilliAmps: Int? = null,
) {
    val isPluggedIn: Boolean get() = plug != BatteryPlug.NONE

    /** True while energy is actually going into the battery. This is what animates the liquid. */
    val isCharging: Boolean get() = status == BatteryChargeStatus.CHARGING

    companion object {
        /** Before the first reading arrives. */
        val Unknown = BatteryDetails(
            percent = null,
            status = BatteryChargeStatus.UNKNOWN,
            plug = BatteryPlug.NONE,
            currentMilliAmps = null,
            voltageMilliVolts = null,
            temperatureTenthsC = null,
            health = BatteryHealth.UNKNOWN,
            technology = null,
            chargeMilliAmpHours = null,
            cycleCount = null,
            systemChargeTimeRemainingMs = null,
        )
    }
}

/**
 * Pure rules for the Battery screen: how each figure is worked out and written. Nothing here
 * touches Android, so every rule is unit tested.
 */
object BatteryDetailsModel {
    const val NOT_REPORTED = "Not reported"

    /** A battery hotter than this is shown in amber, as Android itself starts to slow charging near it. */
    const val HOT_TENTHS_C = 450
    const val LOW_PERCENT = 15

    private const val MIN_VALID_MILLIVOLTS = 1_000
    private const val MAX_VALID_MILLIVOLTS = 20_000
    private const val MIN_PERCENT_FOR_CAPACITY = 5
    private const val MAX_ESTIMATE_MINUTES = 7L * 24L * 60L
    private const val MIN_CURRENT_FOR_ESTIMATE_MA = 20

    /**
     * Android documents `EXTRA_VOLTAGE` in millivolts, but some phones report volts or microvolts.
     * Each is brought to millivolts; anything outside a battery's range is treated as unknown.
     */
    fun normalizeVoltageMilliVolts(raw: Int): Int? {
        if (raw <= 0) return null
        val mv = when {
            raw < 100 -> raw * 1_000
            raw > 100_000 -> raw / 1_000
            else -> raw
        }
        return mv.takeIf { it in MIN_VALID_MILLIVOLTS..MAX_VALID_MILLIVOLTS }
    }

    fun plugFrom(extraPlugged: Int): BatteryPlug = when {
        extraPlugged and BatteryManager.BATTERY_PLUGGED_WIRELESS != 0 -> BatteryPlug.WIRELESS
        extraPlugged and BatteryManager.BATTERY_PLUGGED_AC != 0 -> BatteryPlug.AC
        extraPlugged and BatteryManager.BATTERY_PLUGGED_USB != 0 -> BatteryPlug.USB
        extraPlugged and PLUGGED_DOCK != 0 -> BatteryPlug.DOCK
        else -> BatteryPlug.NONE
    }

    fun statusFrom(extraStatus: Int): BatteryChargeStatus = when (extraStatus) {
        BatteryManager.BATTERY_STATUS_CHARGING -> BatteryChargeStatus.CHARGING
        BatteryManager.BATTERY_STATUS_DISCHARGING -> BatteryChargeStatus.DISCHARGING
        BatteryManager.BATTERY_STATUS_FULL -> BatteryChargeStatus.FULL
        BatteryManager.BATTERY_STATUS_NOT_CHARGING -> BatteryChargeStatus.NOT_CHARGING
        else -> BatteryChargeStatus.UNKNOWN
    }

    fun healthFrom(extraHealth: Int): BatteryHealth = when (extraHealth) {
        BatteryManager.BATTERY_HEALTH_GOOD -> BatteryHealth.GOOD
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> BatteryHealth.OVERHEAT
        BatteryManager.BATTERY_HEALTH_COLD -> BatteryHealth.COLD
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> BatteryHealth.OVER_VOLTAGE
        BatteryManager.BATTERY_HEALTH_DEAD -> BatteryHealth.DEAD
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> BatteryHealth.FAILURE
        else -> BatteryHealth.UNKNOWN
    }

    fun statusLabel(details: BatteryDetails): String = when (details.status) {
        BatteryChargeStatus.CHARGING -> "Charging"
        BatteryChargeStatus.FULL -> if (details.isPluggedIn) "Full, still plugged in" else "Full"
        BatteryChargeStatus.NOT_CHARGING -> if (details.isPluggedIn) "Plugged in, not charging" else "Not charging"
        BatteryChargeStatus.DISCHARGING -> "On battery"
        BatteryChargeStatus.UNKNOWN -> if (details.isPluggedIn) "Plugged in" else "On battery"
    }

    fun plugLabel(plug: BatteryPlug): String = when (plug) {
        BatteryPlug.AC -> "Wall charger"
        BatteryPlug.USB -> "USB port"
        BatteryPlug.WIRELESS -> "Wireless charger"
        BatteryPlug.DOCK -> "Dock"
        BatteryPlug.NONE -> "Not plugged in"
    }

    fun healthLabel(health: BatteryHealth): String = when (health) {
        BatteryHealth.GOOD -> "Good"
        BatteryHealth.OVERHEAT -> "Too hot"
        BatteryHealth.COLD -> "Too cold"
        BatteryHealth.OVER_VOLTAGE -> "Voltage too high"
        BatteryHealth.DEAD -> "Battery has failed"
        BatteryHealth.FAILURE -> "Fault reported"
        BatteryHealth.UNKNOWN -> NOT_REPORTED
    }

    fun percentText(details: BatteryDetails): String = details.percent?.let { "$it%" } ?: "--%"

    /** Fill height of the liquid, from 0 to 1. */
    fun liquidLevel(details: BatteryDetails): Float = ((details.percent ?: 0) / 100f).coerceIn(0f, 1f)

    fun liquidTone(details: BatteryDetails): BatteryLiquidTone {
        val temp = details.temperatureTenthsC
        return when {
            temp != null && temp >= HOT_TENTHS_C -> BatteryLiquidTone.HOT
            details.isCharging || (details.status == BatteryChargeStatus.FULL && details.isPluggedIn) ->
                BatteryLiquidTone.CHARGING
            (details.percent ?: 100) <= LOW_PERCENT -> BatteryLiquidTone.LOW
            else -> BatteryLiquidTone.NORMAL
        }
    }

    fun currentText(milliAmps: Int?): String {
        milliAmps ?: return NOT_REPORTED
        val digits = String.format(Locale.US, "%,d", abs(milliAmps))
        return when {
            milliAmps > 0 -> "+$digits mA"
            milliAmps < 0 -> "-$digits mA"
            else -> "0 mA"
        }
    }

    fun voltageText(milliVolts: Int?): String =
        milliVolts?.let { String.format(Locale.US, "%.2f V", it / 1_000.0) } ?: NOT_REPORTED

    /** Power flowing into (or out of) the battery: current times voltage. Null without both. */
    fun powerWatts(details: BatteryDetails): Double? {
        val ma = details.currentMilliAmps ?: return null
        val mv = details.voltageMilliVolts ?: return null
        return abs(ma.toLong()) * mv / 1_000_000.0
    }

    /**
     * What the Power figure is, by the current's direction: into the battery on the charger (where
     * the charger gives more, since the phone runs on it too), out of it on battery.
     */
    fun powerNote(milliAmps: Int?): String = when {
        milliAmps == null || milliAmps == 0 -> "Current times voltage"
        milliAmps > 0 -> "Into the battery, current times voltage. The charger gives more, as the phone runs on it too"
        else -> "Out of the battery, current times voltage"
    }

    fun powerText(details: BatteryDetails): String =
        powerWatts(details)?.let { String.format(Locale.US, "%.1f W", it) } ?: NOT_REPORTED

    fun temperatureText(tenthsC: Int?): String =
        CockpitWidgetModel.formatBatteryTemperature(tenthsC) ?: NOT_REPORTED

    fun chargeText(milliAmpHours: Int?): String =
        milliAmpHours?.let { String.format(Locale.US, "%,d mAh", it) } ?: NOT_REPORTED

    /**
     * What the battery would hold at 100% today, worked out from the charge left and the
     * percentage. Below 5% the division is too rough to show.
     */
    fun estimatedCapacityMilliAmpHours(details: BatteryDetails): Int? {
        val charge = details.chargeMilliAmpHours ?: return null
        val pct = details.percent ?: return null
        if (pct < MIN_PERCENT_FOR_CAPACITY) return null
        return (charge * 100.0 / pct).roundToInt()
    }

    fun capacityText(details: BatteryDetails): String =
        estimatedCapacityMilliAmpHours(details)?.let { String.format(Locale.US, "About %,d mAh", it) }
            ?: NOT_REPORTED

    /**
     * Battery size when new, in mAh, for phones whose maker publishes it. Android does not report
     * it, so this is keyed by Build.MODEL (owner request, Pixel 8 Pro, 17 December 2026).
     */
    private val DESIGN_CAPACITY_MAH = mapOf(
        "Pixel 9 Pro XL" to 5_060,
        "Pixel 9 Pro" to 4_700,
        "Pixel 9" to 4_700,
        "Pixel 8 Pro" to 5_050,
        "Pixel 8" to 4_575,
        "Pixel 7 Pro" to 5_000,
        "Pixel 7" to 4_355,
    )

    fun designCapacityMilliAmpHours(model: String?): Int? = model?.trim()?.let { DESIGN_CAPACITY_MAH[it] }

    /** Capacity now as a share of the design size, rounded. Null when either is unknown. */
    fun healthEstimatePercent(details: BatteryDetails, designMilliAmpHours: Int?): Int? {
        val design = designMilliAmpHours?.takeIf { it > 0 } ?: return null
        val capacity = estimatedCapacityMilliAmpHours(details) ?: return null
        return (capacity * 100.0 / design).roundToInt().coerceIn(1, 100)
    }

    fun cycleText(cycles: Int?): String = cycles?.let { String.format(Locale.US, "%,d", it) } ?: NOT_REPORTED

    fun technologyText(technology: String?): String = technology?.takeIf { it.isNotBlank() } ?: NOT_REPORTED

    /**
     * The charger's rating, such as "25 W (9.0 V, 2.8 A)", when the phone reports it and it does
     * not contradict the measured power (for example Pixel PPS reporting 5 W while pulling 27 W).
     */
    fun chargerRatingText(details: BatteryDetails, peakWatts: Double? = null): String? {
        val ma = details.chargerMaxMilliAmps?.takeIf { it > 0 } ?: return null
        val mv = details.chargerMaxMilliVolts?.takeIf { it > 0 } ?: return null
        val watts = ma.toLong() * mv / 1_000_000.0
        val measured = listOfNotNull(peakWatts, ChargerCheckModel.nowWatts(details)).maxOrNull()
        if (ChargerCheckModel.effectiveRatingWatts(watts, measured) == null) return null
        return String.format(Locale.US, "%.0f W (%.1f V, %.1f A)", watts, mv / 1_000.0, ma / 1_000.0)
    }

    /** Replaces spaces before measurement units with non-breaking spaces so units never wrap alone. */
    fun noBreakUnits(text: String): String = UNIT_AFTER_NUMBER.replace(text) { m -> "${m.groupValues[1]}\u00A0${m.groupValues[2]}" }

    /** A number, one space, then a unit as a whole word, so "Wi-Fi" or "Very" are left alone. */
    private val UNIT_AFTER_NUMBER = Regex("(\\d) (mAh|mA|V|W|\u00B0C|min|%/h|h)(?![\\p{L}\\d])")

    /**
     * Minutes until the battery is full: Android's own estimate first, otherwise the charge still
     * missing divided by the current going in. Null when not charging or when it cannot be known.
     */
    fun minutesUntilFull(details: BatteryDetails): Long? {
        if (!details.isCharging) return null
        if ((details.percent ?: 0) >= 100) return null
        details.systemChargeTimeRemainingMs?.takeIf { it > 0 }?.let { ms ->
            return ((ms + 59_999L) / 60_000L).coerceIn(1L, MAX_ESTIMATE_MINUTES)
        }
        val current = details.currentMilliAmps?.takeIf { it >= MIN_CURRENT_FOR_ESTIMATE_MA } ?: return null
        val capacity = estimatedCapacityMilliAmpHours(details) ?: return null
        val charge = details.chargeMilliAmpHours ?: return null
        val missing = (capacity - charge).coerceAtLeast(0)
        if (missing == 0) return null
        return (missing * 60.0 / current).roundToLong().coerceIn(1L, MAX_ESTIMATE_MINUTES)
    }

    /** Minutes the charge left would last at today's drain. Null while plugged in or unknown. */
    fun minutesLeftOnBattery(details: BatteryDetails): Long? {
        if (details.isPluggedIn || details.isCharging) return null
        val drain = (details.averageDrainMilliAmps ?: details.currentMilliAmps)
            ?.takeIf { it <= -MIN_CURRENT_FOR_ESTIMATE_MA }?.let { -it } ?: return null
        val charge = details.chargeMilliAmpHours ?: return null
        return (charge * 60.0 / drain).roundToLong().coerceIn(1L, MAX_ESTIMATE_MINUTES)
    }

    /** "45 min", "1 h 5 min", "3 h". */
    fun durationText(minutes: Long): String {
        val safe = minutes.coerceAtLeast(0L)
        val hours = safe / 60L
        val mins = safe % 60L
        return when {
            hours == 0L -> "$mins min"
            mins == 0L -> "$hours h"
            else -> "$hours h $mins min"
        }
    }

    /** The line under the big percentage on the charging card. */
    fun headlineDetail(details: BatteryDetails): String {
        minutesUntilFull(details)?.let { return "${durationText(it)} until full" }
        minutesLeftOnBattery(details)?.let { return "About ${durationText(it)} left at this rate" }
        return when {
            details.isCharging -> "Working out time to full"
            details.status == BatteryChargeStatus.FULL -> "Battery is full"
            details.isPluggedIn -> "Plugged in, not charging"
            else -> "On battery"
        }
    }

    /** Spoken summary of the charging card for screen readers. */
    fun spokenSummary(details: BatteryDetails): String = buildString {
        append("Battery ")
        append(details.percent?.let { "$it percent" } ?: "level not reported")
        append(", ")
        append(statusLabel(details).lowercase(Locale.US))
        append(", ")
        append(headlineDetail(details).lowercase(Locale.US))
        powerWatts(details)?.let { append(String.format(Locale.US, ", %.1f watts", it)) }
    }

    /** The liquid's waves and bubbles move only while the phone charges and animations are on. */
    fun liquidMoves(details: BatteryDetails, reducedMotion: Boolean): Boolean = details.isCharging && !reducedMotion

    /** How many bubbles rise in the liquid: more with more power going in, none when not charging. */
    fun bubbleCount(details: BatteryDetails): Int {
        if (!details.isCharging) return 0
        val watts = powerWatts(details) ?: return MIN_BUBBLES
        return (MIN_BUBBLES + (watts / WATTS_PER_EXTRA_BUBBLE).toInt()).coerceIn(MIN_BUBBLES, MAX_BUBBLES)
    }

    const val MIN_BUBBLES = 3
    const val MAX_BUBBLES = 10
    private const val WATTS_PER_EXTRA_BUBBLE = 5.0

    /** `BatteryManager.BATTERY_PLUGGED_DOCK` (API 33), written out so it reads on API 30 too. */
    private const val PLUGGED_DOCK = 8
}

/**
 * Which way the battery current flows (owner report, 19 December 2026: the card said "Battery
 * full" beside -4,687 mA and 20.4 W). Phones disagree about the sign of the raw reading, so while
 * charging the current always counts as going in, and off the charger as going out. Full on the
 * charger the battery may still top up or may run the phone, so there the phone's own sign
 * decides, read the way this phone reported it while charging (learned once and kept). Android's
 * documented convention, positive going in, is used until it has been seen charging.
 */
internal object BatteryCurrentSign {
    const val PREFS = "battery_current_sign"
    const val KEY_IN_SIGN = "in_sign"

    /** Readings below this many microamps are too small to tell the direction from. */
    private const val LEARN_MIN_MICROAMPS = 50_000L

    /** The raw sign meaning "going in", when this reading shows it, else null. */
    fun learn(rawMicroAmps: Long, status: BatteryChargeStatus): Int? =
        if (status == BatteryChargeStatus.CHARGING && kotlin.math.abs(rawMicroAmps) >= LEARN_MIN_MICROAMPS &&
            rawMicroAmps != Long.MIN_VALUE && rawMicroAmps != Int.MIN_VALUE.toLong()
        ) {
            if (rawMicroAmps > 0L) 1 else -1
        } else {
            null
        }

    /** Signed milliamps: positive going into the battery, negative coming out. */
    fun signedMilliAmps(
        rawMicroAmps: Long,
        magnitudeMa: Long,
        status: BatteryChargeStatus,
        pluggedIn: Boolean,
        inSign: Int?,
    ): Long = when {
        status == BatteryChargeStatus.CHARGING -> magnitudeMa
        !pluggedIn -> -magnitudeMa
        rawMicroAmps == 0L -> 0L
        (if (rawMicroAmps > 0L) 1 else -1) == (inSign ?: 1) -> magnitudeMa
        else -> -magnitudeMa
    }
}

/** Reads [BatteryDetails] from the battery broadcast and [BatteryManager]. Cheap: no polling of its own. */
object BatteryDetailsReader {
    /** `BatteryManager.EXTRA_CYCLE_COUNT` (API 34). */
    private const val EXTRA_CYCLE_COUNT = "android.os.extra.CYCLE_COUNT"

    /** Not public API, but sent by most phones; read only when present. Microamps and microvolts. */
    private const val EXTRA_MAX_CHARGING_CURRENT = "max_charging_current"
    private const val EXTRA_MAX_CHARGING_VOLTAGE = "max_charging_voltage"

    fun read(context: Context, includeHabitsContext: Boolean = false): BatteryDetails {
        val appContext = context.applicationContext ?: context
        val intent = runCatching {
            ContextCompat.registerReceiver(
                appContext,
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.getOrNull()
        val manager = runCatching { appContext.getSystemService(BatteryManager::class.java) }.getOrNull()
        val prefs = runCatching {
            appContext.getSharedPreferences(BatteryCurrentSign.PREFS, Context.MODE_PRIVATE)
        }.getOrNull()
        val learned = prefs?.getInt(BatteryCurrentSign.KEY_IN_SIGN, 0)?.takeIf { it != 0 }
        val manualBrightness = if (includeHabitsContext) {
            runCatching {
                when (Settings.System.getInt(appContext.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, -1)) {
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL -> true
                    Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC -> false
                    else -> null
                }
            }.getOrNull()
        } else {
            null
        }
        val networkTransport = if (includeHabitsContext) {
            runCatching {
                val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return@runCatching null
                val activeCaps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
                val activeResult = when {
                    activeCaps == null -> null
                    activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> null
                    activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> BatteryNetworkTransport.WIFI
                    activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> BatteryNetworkTransport.MOBILE
                    else -> null
                }
                if (activeResult != null) return@runCatching activeResult
                // Active network is null or VPN-only: inspect non-VPN internet networks (prefer Wi-Fi).
                @Suppress("DEPRECATION")
                val networks = cm.allNetworks
                var sawMobile = false
                for (network in networks) {
                    val caps = cm.getNetworkCapabilities(network) ?: continue
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                    if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return@runCatching BatteryNetworkTransport.WIFI
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) sawMobile = true
                }
                if (sawMobile) BatteryNetworkTransport.MOBILE else null
            }.getOrNull()
        } else {
            null
        }
        return fromSources(
            intent = intent,
            manager = manager,
            learnedInSign = learned,
            onLearnInSign = { sign ->
                prefs?.edit()?.putInt(BatteryCurrentSign.KEY_IN_SIGN, sign)?.apply()
            },
            manualBrightness = manualBrightness,
            networkTransport = networkTransport,
            habitsContextSampled = includeHabitsContext,
        )
    }

    internal fun fromSources(
        intent: Intent?,
        manager: BatteryManager?,
        learnedInSign: Int? = null,
        onLearnInSign: (Int) -> Unit = {},
        manualBrightness: Boolean? = null,
        networkTransport: BatteryNetworkTransport? = null,
        habitsContextSampled: Boolean = false,
    ): BatteryDetails {
        val status = BatteryDetailsModel.statusFrom(
            intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1,
        )
        val plug = BatteryDetailsModel.plugFrom(intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0)
        val capacity = runCatching { manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1 }
            .getOrDefault(-1)
        val percent = if (capacity in 0..100) {
            capacity
        } else {
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) ((level * 100f) / scale).roundToInt().coerceIn(0, 100) else null
        }
        val charging = status == BatteryChargeStatus.CHARGING
        val currentNow = runCatching {
            manager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: Long.MIN_VALUE
        }.getOrDefault(Long.MIN_VALUE)
        val currentAvg = runCatching {
            manager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE) ?: Long.MIN_VALUE
        }.getOrDefault(Long.MIN_VALUE)
        // The sign of the raw current differs between phone makers, so it follows the charging state,
        // as on the widget. Full on the charger, the phone's own sign decides (see BatteryCurrentSign).
        val raw = CockpitWidgetModel.selectPreferredCurrentMicroAmps(currentNow, currentAvg)
        val inSign = BatteryCurrentSign.learn(raw, status)?.also { if (it != learnedInSign) onLearnInSign(it) }
            ?: learnedInSign
        val currentMa = CockpitWidgetModel.normalizeMicroAmpsToMilliAmps(raw)?.let { magnitude ->
            BatteryCurrentSign.signedMilliAmps(raw, magnitude, status, plug != BatteryPlug.NONE, inSign)
                .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
        }
        val chargeUah = runCatching {
            val asInt = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) ?: Int.MIN_VALUE
            if (asInt != Int.MIN_VALUE && asInt > 0) {
                asInt.toLong()
            } else {
                manager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) ?: Long.MIN_VALUE
            }
        }.getOrDefault(Long.MIN_VALUE)
        val temperature = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?.takeIf {
                it in CockpitWidgetModel.MIN_VALID_TEMP_TENTHS_C..CockpitWidgetModel.MAX_VALID_TEMP_TENTHS_C
            }
        val chargeTime = if (charging) {
            runCatching { manager?.computeChargeTimeRemaining() ?: -1L }.getOrDefault(-1L).takeIf { it > 0 }
        } else {
            null
        }
        val cycles = if (Build.VERSION.SDK_INT >= 34) {
            intent?.getIntExtra(EXTRA_CYCLE_COUNT, -1)?.takeIf { it >= 0 }
        } else {
            null
        }
        return BatteryDetails(
            percent = percent,
            status = status,
            plug = plug,
            currentMilliAmps = currentMa,
            voltageMilliVolts = BatteryDetailsModel.normalizeVoltageMilliVolts(
                intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1,
            ),
            temperatureTenthsC = temperature,
            health = BatteryDetailsModel.healthFrom(
                intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) ?: -1,
            ),
            technology = intent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY),
            chargeMilliAmpHours = CockpitWidgetModel.formatBatteryCharge(chargeUah).milliAmpHours,
            cycleCount = cycles,
            systemChargeTimeRemainingMs = chargeTime,
            chargerMaxMilliAmps = intent?.getIntExtra(EXTRA_MAX_CHARGING_CURRENT, -1)
                ?.takeIf { it > 0 && plug != BatteryPlug.NONE }?.let { it / 1_000 },
            chargerMaxMilliVolts = intent?.getIntExtra(EXTRA_MAX_CHARGING_VOLTAGE, -1)
                ?.takeIf { it > 0 && plug != BatteryPlug.NONE }?.let { it / 1_000 },
            manualBrightness = manualBrightness,
            networkTransport = networkTransport,
            habitsContextSampled = habitsContextSampled,
        )
    }
}
