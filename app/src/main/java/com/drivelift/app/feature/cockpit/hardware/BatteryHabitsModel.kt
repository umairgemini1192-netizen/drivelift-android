package com.drivelift.app.feature.cockpit.hardware

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

/** Android Settings destinations opened by Battery habit tips (read-only navigation, never modifies settings). */
enum class BatterySettingsTarget {
    DISPLAY_BRIGHTNESS,
    BATTERY_SETTINGS,
    NETWORK_SETTINGS,
}

/** One actionable Battery habit tip linking to Android's own Settings screen. */
data class BatteryHabitTip(
    val id: String,
    val title: String,
    val subtitle: String,
    val target: BatterySettingsTarget,
)

/** Weekly Battery habit KPIs computed strictly from DriveLift's own recorded samples. */
data class BatteryHabitsSummary(
    val manualBrightnessMs: Long,
    val autoBrightnessMs: Long,
    val hasBrightnessData: Boolean,
    val extraDrainVsAutoPercentEst: Int?,
    val screenOnDrainPerHour: Double?,
    val standbyDrainPerHour: Double?,
    val screenOnWindowLabel: String = "this week",
    val standbyWindowLabel: String = "this week",
    val above40CMs: Long,
    val hasTemperatureData: Boolean,
    val nightsChargedTo100: Int,
    val observedDays: Int,
    val mobileDrainPerHourEst: Double?,
    val wifiDrainPerHourEst: Double?,
    /** Behavior score from 0 to 100 (not battery hardware health). Null until enough samples exist. */
    val habitScore: Int?,
    val tips: List<BatteryHabitTip>,
)

/** Pure KPI rules for mocks 03b/03c. Nothing here touches Android UI or system settings. */
object BatteryHabitsModel {
    private const val WEEK_MS = 7L * BatteryTimelineModel.DAY_MS
    private const val MIN_OBSERVED_SCORE_MS = 2L * BatteryTimelineModel.HOUR_MS
    private const val MIN_FALLBACK_MANUAL_MS = 30L * 60_000L
    private const val FALLBACK_MANUAL_EXTRA_SHARE = 0.15
    private const val NIGHT_START_HOUR = 22
    private const val NIGHT_END_HOUR = 7

    fun summarize(
        history: BatteryHistoryState,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): BatteryHabitsSummary {
        val from = nowMs - WEEK_MS
        val levels = history.levels
        val weekDrain = BatteryTimelineModel.screenDrain(levels, nowMs, windowMs = WEEK_MS)
        val dayDrain = BatteryTimelineModel.screenDrain(levels, nowMs, windowMs = BatteryTimelineModel.DAY_MS)
        val screenOnRate = weekDrain.screenOnPerHour ?: dayDrain.screenOnPerHour
        val standbyRate = weekDrain.screenOffPerHour ?: dayDrain.screenOffPerHour
        val screenOnWindow = if (weekDrain.screenOnPerHour != null) "this week" else if (dayDrain.screenOnPerHour != null) "last 24 h" else "this week"
        val standbyWindow = if (weekDrain.screenOffPerHour != null) "this week" else if (dayDrain.screenOffPerHour != null) "last 24 h" else "this week"

        var manualMs = 0L
        var autoMs = 0L
        var manualScreenOnMs = 0L
        var autoScreenOnMs = 0L
        var manualScreenOnDrop = 0
        var autoScreenOnDrop = 0
        var above40Ms = 0L
        var hasTemp = false
        var hasBrightness = false
        var mobileMs = 0L
        var wifiMs = 0L
        var mobileDrop = 0
        var wifiDrop = 0
        var observedSpanMs = 0L

        for (i in 1 until levels.size) {
            val a = levels[i - 1]
            val b = levels[i]
            if (b.timeMs <= from) continue
            val rawSpan = b.timeMs - a.timeMs
            if (rawSpan <= 0L || rawSpan > BatteryTimelineModel.MAX_RATE_GAP_MS) continue
            val span = b.timeMs - maxOf(a.timeMs, from)
            if (span <= 0L) continue
            observedSpanMs += span
            val drop = (a.percent - b.percent).coerceAtLeast(0)

            if (a.temperatureTenthsC != null) {
                hasTemp = true
                if (a.temperatureTenthsC >= BatteryTimelineModel.HOT_SAMPLE_TENTHS_C) {
                    above40Ms += span
                }
            }
            if (a.manualBrightness != null && a.screenOn) {
                hasBrightness = true
                if (a.manualBrightness) {
                    manualMs += span
                    if (!a.charging) {
                        manualScreenOnMs += span
                        manualScreenOnDrop += drop
                    }
                } else {
                    autoMs += span
                    if (!a.charging) {
                        autoScreenOnMs += span
                        autoScreenOnDrop += drop
                    }
                }
            }
            if (!a.charging) {
                when (a.network) {
                    BatteryNetworkTransport.MOBILE -> {
                        mobileMs += span
                        mobileDrop += drop
                    }
                    BatteryNetworkTransport.WIFI -> {
                        wifiMs += span
                        wifiDrop += drop
                    }
                    null -> Unit
                }
            }
        }

        // Include active trailing interval since last sample so current state counts.
        levels.lastOrNull()?.let { last ->
            val rawSpan = nowMs - last.timeMs
            if (rawSpan in 1L..BatteryTimelineModel.MAX_RATE_GAP_MS) {
                val span = nowMs - maxOf(last.timeMs, from)
                if (span > 0L) {
                    observedSpanMs += span
                    if (last.temperatureTenthsC != null) {
                        hasTemp = true
                        if (last.temperatureTenthsC >= BatteryTimelineModel.HOT_SAMPLE_TENTHS_C) {
                            above40Ms += span
                        }
                    }
                    if (last.manualBrightness != null && last.screenOn) {
                        hasBrightness = true
                        if (last.manualBrightness) {
                            manualMs += span
                            if (!last.charging) manualScreenOnMs += span
                        } else {
                            autoMs += span
                            if (!last.charging) autoScreenOnMs += span
                        }
                    }
                    if (!last.charging) {
                        when (last.network) {
                            BatteryNetworkTransport.MOBILE -> mobileMs += span
                            BatteryNetworkTransport.WIFI -> wifiMs += span
                            null -> Unit
                        }
                    }
                }
            }
        }

        val manualRate = rate(manualScreenOnDrop, manualScreenOnMs)
        val autoRate = rate(autoScreenOnDrop, autoScreenOnMs)
        val extraDrainEst: Int? = when {
            manualRate != null && autoRate != null -> {
                val extra = ((manualRate - autoRate) * (manualScreenOnMs.toDouble() / BatteryTimelineModel.HOUR_MS)).roundToInt()
                extra.coerceAtLeast(0)
            }
            manualScreenOnMs >= MIN_FALLBACK_MANUAL_MS && manualScreenOnDrop > 0 -> {
                (manualScreenOnDrop * FALLBACK_MANUAL_EXTRA_SHARE).roundToInt().coerceAtLeast(1)
            }
            else -> null
        }

        val nightsAt100 = countNightsChargedTo100(history.sessions, from, nowMs, zone)
        val observedDays = countObservedDays(levels, history.sessions, nowMs, zone)
        val mobileRate = rate(mobileDrop, mobileMs)
        val wifiRate = rate(wifiDrop, wifiMs)

        val score = computeHabitScore(
            observedSpanMs = observedSpanMs,
            observedDays = observedDays,
            nightsAt100 = nightsAt100,
            above40CMs = above40Ms,
            manualMs = manualMs,
            autoMs = autoMs,
            standbyDrainPerHour = standbyRate,
        )

        val tips = buildTips(
            manualMs = manualMs,
            autoMs = autoMs,
            nightsAt100 = nightsAt100,
            above40CMs = above40Ms,
            mobileRate = mobileRate,
            wifiRate = wifiRate,
        )

        return BatteryHabitsSummary(
            manualBrightnessMs = manualMs,
            autoBrightnessMs = autoMs,
            hasBrightnessData = hasBrightness,
            extraDrainVsAutoPercentEst = extraDrainEst,
            screenOnDrainPerHour = screenOnRate,
            standbyDrainPerHour = standbyRate,
            screenOnWindowLabel = screenOnWindow,
            standbyWindowLabel = standbyWindow,
            above40CMs = above40Ms,
            hasTemperatureData = hasTemp,
            nightsChargedTo100 = nightsAt100,
            observedDays = observedDays,
            mobileDrainPerHourEst = mobileRate,
            wifiDrainPerHourEst = wifiRate,
            habitScore = score,
            tips = tips,
        )
    }

    private fun rate(drop: Int, spanMs: Long): Double? =
        if (spanMs < BatteryTimelineModel.MIN_RATE_SPAN_MS) null
        else drop / (spanMs.toDouble() / BatteryTimelineModel.HOUR_MS)

    private fun countNightsChargedTo100(
        sessions: List<ChargeSession>,
        fromMs: Long,
        nowMs: Long,
        zone: ZoneId,
    ): Int {
        val nights = HashSet<LocalDate>()
        for (s in sessions) {
            if (s.endMs < fromMs || s.startMs > nowMs) continue
            if (s.endPercent < 100) continue
            val startLocal = Instant.ofEpochMilli(s.startMs).atZone(zone)
            val endLocal = Instant.ofEpochMilli(s.endMs).atZone(zone)
            val overnight = startLocal.hour >= NIGHT_START_HOUR ||
                startLocal.hour < NIGHT_END_HOUR ||
                endLocal.hour < NIGHT_END_HOUR ||
                endLocal.toLocalDate().isAfter(startLocal.toLocalDate())
            if (overnight) {
                nights += endLocal.toLocalDate()
            }
        }
        return nights.size.coerceAtMost(7)
    }

    private fun countObservedDays(
        levels: List<LevelSample>,
        sessions: List<ChargeSession>,
        nowMs: Long,
        zone: ZoneId,
    ): Int {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val firstSampleDate = levels.minOfOrNull { it.timeMs }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val firstSessionDate = sessions.minOfOrNull { it.startMs }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val earliest = listOfNotNull(firstSampleDate, firstSessionDate).minOrNull() ?: return 0
        var count = 0
        for (d in 0L..6L) {
            if (!today.minusDays(d).isBefore(earliest)) count++
        }
        return count
    }

    private fun computeHabitScore(
        observedSpanMs: Long,
        observedDays: Int,
        nightsAt100: Int,
        above40CMs: Long,
        manualMs: Long,
        autoMs: Long,
        standbyDrainPerHour: Double?,
    ): Int? {
        if (observedSpanMs < MIN_OBSERVED_SCORE_MS || observedDays == 0) return null
        var score = 100
        score -= (nightsAt100 * 6).coerceAtMost(30)
        val hotMinutes = above40CMs / 60_000L
        score -= (hotMinutes / 5L).toInt().coerceAtMost(25)
        val brightnessTotal = manualMs + autoMs
        if (brightnessTotal > 0L) {
            val manualShare = manualMs.toDouble() / brightnessTotal.toDouble()
            if (manualShare > 0.5) score -= ((manualShare - 0.5) * 30.0).roundToInt().coerceIn(0, 15)
        }
        if (standbyDrainPerHour != null && standbyDrainPerHour > 1.5) {
            score -= ((standbyDrainPerHour - 1.5) * 6.0).roundToInt().coerceIn(0, 20)
        }
        return score.coerceIn(0, 100)
    }

    private fun buildTips(
        manualMs: Long,
        autoMs: Long,
        nightsAt100: Int,
        above40CMs: Long,
        mobileRate: Double?,
        wifiRate: Double?,
    ): List<BatteryHabitTip> {
        val candidates = ArrayList<Pair<Int, BatteryHabitTip>>()
        val brightnessTip = BatteryHabitTip(
            id = "auto-brightness",
            title = "Try Auto brightness",
            subtitle = "Opens Android Display settings",
            target = BatterySettingsTarget.DISPLAY_BRIGHTNESS,
        )
        val limitTip = BatteryHabitTip(
            id = "charge-limit",
            title = "Set an 80% limit",
            subtitle = "Opens Android Battery settings",
            target = BatterySettingsTarget.BATTERY_SETTINGS,
        )
        // Manual brightness for at least as long as Auto puts the brightness tip first.
        val brightnessPriority = if (manualMs >= autoMs && manualMs > 0L) 100 else 60
        val limitPriority = if (nightsAt100 > 0) 95 else 55
        candidates += brightnessPriority to brightnessTip
        candidates += limitPriority to limitTip
        if (above40CMs >= 10L * 60_000L) {
            candidates += 90 to BatteryHabitTip(
                id = "keep-cool",
                title = "Avoid charging when warm",
                subtitle = "Charge out of a case and away from blankets; opens Battery settings",
                target = BatterySettingsTarget.BATTERY_SETTINGS,
            )
        }
        if (mobileRate != null && wifiRate != null && mobileRate > wifiRate + 2.0) {
            candidates += 85 to BatteryHabitTip(
                id = "prefer-wifi",
                title = "Use Wi-Fi when available",
                subtitle = "Opens Android Network settings",
                target = BatterySettingsTarget.NETWORK_SETTINGS,
            )
        }
        return candidates.sortedByDescending { it.first }.map { it.second }.take(2)
    }

    fun brightnessDurationText(ms: Long, hasData: Boolean): String =
        if (!hasData) "No data" else BatteryDetailsModel.noBreakUnits(BatteryDetailsModel.durationText(ms / 60_000L))

    fun extraDrainText(extraPercentEst: Int?): String =
        extraPercentEst?.let { "+$it% est." } ?: "Collecting data"

    fun rateText(ratePerHour: Double?): String =
        ratePerHour?.let { String.format(Locale.US, "%.1f\u00A0%%/h", it) } ?: "No data"

    fun rateEstText(ratePerHour: Double?): String =
        ratePerHour?.let { String.format(Locale.US, "%.1f\u00A0%%/h est.", it) } ?: "Collecting data"

    fun above40CText(ms: Long, hasTempData: Boolean): String =
        if (!hasTempData) "No data" else BatteryDetailsModel.noBreakUnits(BatteryDetailsModel.durationText(ms / 60_000L))

    fun nightsText(nights: Int, observedDays: Int): String =
        if (observedDays == 0) "No data" else "$nights of $observedDays"
}
