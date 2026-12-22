package com.drivelift.app.feature.cockpit.hardware

import java.util.Locale

/** How hard the phone is charging compared with what the charger can give. */
enum class ChargerSpeed { PEAK, OPTIMAL, MODERATE, SLOW }

/**
 * The charger check on the Battery screen (owner request, 17 December 2026): is the phone charging
 * at the charger's peak, at a deliberately gentler optimal rate, or slower than it should?
 */
data class ChargerCheck(
    val speed: ChargerSpeed,
    val title: String,
    val detail: String,
    /** Power going into the battery now, in watts. */
    val nowWatts: Double?,
    /** The charger's rating as the phone reports it. */
    val ratingWatts: Double?,
    /** The most power that went into the battery during this charge. */
    val peakWatts: Double?,
)

/**
 * Pure rules for [ChargerCheck]. The watts are what goes into the battery (current times voltage),
 * so they sit a little under the charger's own output: the phone also runs on the charger and
 * loses some power as heat. Near-peak therefore starts at 60% of the rating, not 100%.
 */
object ChargerCheckModel {
    /** Into the battery at or above this share of the rating counts as charging at peak. */
    const val PEAK_SHARE = 0.6

    /** Below this share, with no reason the phone would slow on purpose, the charge is slow. */
    const val SLOW_SHARE = 0.3

    /** Pixel phones taper charging from about here to protect the battery. */
    const val TAPER_PERCENT = 80

    /** Charging is slowed on purpose from about 40 °C. */
    const val WARM_TENTHS_C = 400

    /**
     * From about 37 °C a Pixel already eases off (Pixel 8 Pro report of 17 December 2026: 5.8 W at
     * 38.4 °C after an 18.0 W peak), so a low figure there is the phone's choice, not the cable.
     */
    const val WARMING_TENTHS_C = 370

    /** Without a rating, these absolute figures sort the charge instead. */
    const val PEAK_WATTS_WITHOUT_RATING = 15.0
    const val SLOW_WATTS_WITHOUT_RATING = 7.5

    /** The charger's rating in watts, from the phone's max current and voltage, when reported. */
    fun ratingWatts(details: BatteryDetails): Double? {
        val ma = details.chargerMaxMilliAmps?.takeIf { it > 0 } ?: return null
        val mv = details.chargerMaxMilliVolts?.takeIf { it > 0 } ?: return null
        return ma.toLong() * mv / 1_000_000.0
    }

    /** Power going into the battery now, or null when nothing is going in. */
    fun nowWatts(details: BatteryDetails): Double? {
        if (!details.isCharging) return null
        if ((details.currentMilliAmps ?: 0) <= 0) return null
        return BatteryDetailsModel.powerWatts(details)
    }

    /**
     * A reported rating more than 0.5 W below measured power contradicts reality (for example
     * Pixel PPS reporting 5 V x 1 A = 5 W while delivering 27.3 W). Treat it as unreported.
     */
    fun effectiveRatingWatts(ratingWatts: Double?, measuredWatts: Double?): Double? {
        val r = ratingWatts?.takeIf { it > 0.0 } ?: return null
        if (measuredWatts != null && r < measuredWatts - RATING_TOLERANCE_WATTS) return null
        return r
    }

    private const val RATING_TOLERANCE_WATTS = 0.5

    /** Null when the phone is not plugged in. [peakWatts] is the highest this charge, if known. */
    fun check(details: BatteryDetails, peakWatts: Double?): ChargerCheck? {
        if (!details.isPluggedIn && details.status != BatteryChargeStatus.CHARGING) return null
        val now = nowWatts(details)
        val peak = listOfNotNull(peakWatts, now).maxOrNull()
        val rating = effectiveRatingWatts(ratingWatts(details), peak)
        fun make(speed: ChargerSpeed, title: String, detail: String) =
            ChargerCheck(speed, title, detail, now, rating, peak)

        val percent = details.percent ?: 0
        val warm = (details.temperatureTenthsC ?: 0) >= WARM_TENTHS_C
        if (details.status == BatteryChargeStatus.FULL || percent >= 100) {
            return make(ChargerSpeed.OPTIMAL, "Optimal: battery full", "The phone runs from the charger and tops up only when needed.")
        }
        if (!details.isCharging) {
            return make(
                ChargerSpeed.OPTIMAL,
                "Optimal: charging paused by the phone",
                "Plugged in but not charging. Adaptive Charging or charging optimisation usually holds the battery near 80% and finishes before you unplug.",
            )
        }
        if (now == null) {
            return make(ChargerSpeed.MODERATE, "Charging", "The phone does not report the power going in yet.")
        }
        if (warm) {
            return make(
                ChargerSpeed.OPTIMAL,
                "Optimal: slowed by heat",
                "The battery is ${BatteryDetailsModel.temperatureText(details.temperatureTenthsC)}, so the phone charges gently to protect it.",
            )
        }
        if (percent >= TAPER_PERCENT) {
            return make(
                ChargerSpeed.OPTIMAL,
                "Optimal: slowing near full",
                "Above $TAPER_PERCENT% the phone charges gently on purpose to protect the battery.",
            )
        }
        val warming = (details.temperatureTenthsC ?: 0) >= WARMING_TENTHS_C
        val earlier = peak?.takeIf { it > now + 0.05 }
        fun eased(title: String) = make(
            ChargerSpeed.OPTIMAL,
            title,
            buildString {
                if (warming) append("The battery is ${BatteryDetailsModel.temperatureText(details.temperatureTenthsC)}, so the phone charges more gently to keep it cool. ")
                if (earlier != null) append("This charge reached ${watts(earlier)} earlier, so the charger and cable can do more. ")
                append("${watts(now)} is going in now.")
            },
        )
        if (rating == null) {
            return when {
                now >= PEAK_WATTS_WITHOUT_RATING -> make(ChargerSpeed.PEAK, "Peak: fast charging", "The phone does not report the charger's rating, but ${watts(now)} is fast charging.")
                warming -> eased("Optimal: slowed as the battery warms")
                (peak ?: 0.0) >= PEAK_WATTS_WITHOUT_RATING -> eased("Optimal: the phone slowed charging")
                (peak ?: now) < SLOW_WATTS_WITHOUT_RATING -> make(ChargerSpeed.SLOW, "Slow charging", "This charge has stayed at ${watts(peak ?: now)} or less. A USB port, a weak charger or a worn cable can do this.")
                else -> make(ChargerSpeed.MODERATE, "Moderate charging", "${watts(now)} is going in. The phone does not report the charger's rating.")
            }
        }
        val share = now / rating
        // Cable or charger advice only when the whole charge stayed low: a high peak earlier proves
        // they can deliver, so a low figure now is the phone easing off.
        val peakShare = (peak ?: now) / rating
        return when {
            share >= PEAK_SHARE -> make(
                ChargerSpeed.PEAK,
                "Peak: near the charger's max",
                "${watts(now)} into the battery from a ${watts(rating)} charger. The charger gives a little more, as the phone also runs on it.",
            )
            warming -> eased("Optimal: slowed as the battery warms")
            peakShare >= PEAK_SHARE -> eased("Optimal: the phone slowed charging")
            share >= SLOW_SHARE -> make(
                ChargerSpeed.MODERATE,
                "Moderate: below the charger's max",
                "${watts(now)} of the charger's ${watts(rating)}. Using the phone while it charges, or a long cable, takes some of it.",
            )
            peakShare >= SLOW_SHARE -> make(
                ChargerSpeed.MODERATE,
                "Moderate: slower than earlier",
                "${watts(now)} now, after ${watts(peak ?: now)} earlier in this charge. The phone eases off as it fills and warms.",
            )
            details.plug == BatteryPlug.USB -> make(
                ChargerSpeed.SLOW,
                "Slow: USB port",
                "${watts(now)} of ${watts(rating)}. A computer's USB port gives far less than a wall charger.",
            )
            else -> make(
                ChargerSpeed.SLOW,
                "Slow: well below the charger's max",
                "This whole charge has stayed at ${watts(peak ?: now)} or less from a ${watts(rating)} charger. Try another cable, or check the charger.",
            )
        }
    }

    /** "Peak", "Optimal", "Moderate" or "Slow", for the badge. */
    fun badge(speed: ChargerSpeed): String = when (speed) {
        ChargerSpeed.PEAK -> "Peak"
        ChargerSpeed.OPTIMAL -> "Optimal"
        ChargerSpeed.MODERATE -> "Moderate"
        ChargerSpeed.SLOW -> "Slow"
    }

    /** Strips a redundant leading badge word (for example "Optimal: slowed by heat" -> "Slowed by heat"). */
    fun headlineWithoutBadge(check: ChargerCheck): String {
        val word = badge(check.speed)
        val raw = check.title.trim()
        val stripped = when {
            raw.startsWith("$word:", ignoreCase = true) -> raw.substring(word.length + 1).trim()
            raw.startsWith("$word ", ignoreCase = true) -> raw.substring(word.length + 1).trim()
            else -> raw
        }
        return if (stripped.isEmpty()) word else stripped.replaceFirstChar { it.uppercaseChar() }
    }

    fun watts(value: Double): String = String.format(Locale.US, "%.1f W", value)
}
