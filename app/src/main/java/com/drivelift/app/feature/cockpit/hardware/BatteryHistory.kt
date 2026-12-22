package com.drivelift.app.feature.cockpit.hardware

import android.content.Context
import android.content.SharedPreferences
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToLong

/** One finished charge: plugged in at [startMs] with [startPercent], unplugged at [endMs] with [endPercent]. */
data class ChargeSession(
    val startMs: Long,
    val endMs: Long,
    val startPercent: Int,
    val endPercent: Int,
    /** Average power going into the battery while it charged, when the phone reported it. */
    val averageWatts: Double?,
    /** The most power that went into the battery during the charge. */
    val peakWatts: Double? = null,
    /** The charger's rating as the phone reported it, in watts. */
    val chargerWatts: Double? = null,
) {
    val durationMinutes: Long get() = ((endMs - startMs).coerceAtLeast(0L) / 60_000L)
}

/** A charge still going on: the phone has been plugged in since [startMs]. */
data class OpenCharge(
    val startMs: Long,
    val startPercent: Int?,
    val lastPercent: Int?,
    val lastMs: Long,
    val wattSum: Double = 0.0,
    val wattCount: Int = 0,
    val peakWatts: Double? = null,
    val chargerWatts: Double? = null,
)

/** The battery level at a moment on battery, kept to work out how fast it drains. */
data class DrainSample(val timeMs: Long, val percent: Int)

/**
 * Everything DriveLift keeps about past charges (owner request, 12 December 2026). It lives only on
 * the phone and starts filling from the first charge after this build.
 */
data class BatteryHistoryState(
    /** Newest first. */
    val sessions: List<ChargeSession> = emptyList(),
    val open: OpenCharge? = null,
    /** Oldest first, only since the last unplug. */
    val drain: List<DrainSample> = emptyList(),
    /** Oldest first: the level, charger and screen state over the last week (battery intelligence). */
    val levels: List<LevelSample> = emptyList(),
)

/**
 * Pure rules for the charge history: when a charge starts and ends, which charges are kept, and how
 * long the battery should last from the recent drain. Nothing here touches Android.
 */
object BatteryHistoryModel {
    /** A lithium-ion cell's typical voltage across a charge, for the energy a charge added. */
    const val NOMINAL_VOLTS = 3.87

    const val MAX_SESSIONS = 50
    const val RECENT_COUNT = 7

    /** A plug-in shorter than this (a loose cable, a quick check) is not kept as a charge. */
    const val MIN_SESSION_MS = 60_000L

    /** The drain rate is worked out over the last 3 hours on battery. */
    const val DRAIN_WINDOW_MS = 3L * 60L * 60_000L

    /** At least 15 minutes and a 2% drop are needed before the history gives a rate. */
    const val MIN_DRAIN_SPAN_MS = 15L * 60_000L
    const val MIN_DRAIN_DROP = 2

    /** Reject single-reading sensor spikes (for example 40.4 W / 41.4 W on a 24 W charger). */
    const val SANE_PEAK_CEILING_WATTS = 35.0
    const val CREDIBLE_CHARGER_RATING_MIN_WATTS = 10.0
    private const val RATING_SPIKE_MARGIN_WATTS = 0.5

    /**
     * Filters single implausible charging power spikes. Uses the charger's reported rating (+0.5 W)
     * when credible (>= 10 W), otherwise [SANE_PEAK_CEILING_WATTS] (preserving Pixel PPS cases that
     * report 5 W while delivering 27.3 W).
     */
    fun credibleChargeWatts(watts: Double?, chargerRatingWatts: Double?): Double? {
        val w = watts?.takeIf { it > 0.0 && it.isFinite() } ?: return null
        val ceiling = if (chargerRatingWatts != null && chargerRatingWatts >= CREDIBLE_CHARGER_RATING_MIN_WATTS) {
            chargerRatingWatts + RATING_SPIKE_MARGIN_WATTS
        } else {
            SANE_PEAK_CEILING_WATTS
        }
        return w.takeIf { it <= ceiling }
    }

    private const val MAX_DRAIN_SAMPLES = 240
    private const val MAX_ESTIMATE_MINUTES = 7L * 24L * 60L

    fun isOnCharger(details: BatteryDetails): Boolean =
        details.isPluggedIn || details.isCharging || details.status == BatteryChargeStatus.FULL

    /**
     * Folds one battery reading taken at [nowMs] into [state]. [screenOn] feeds the week's level
     * record; null keeps the screen state of the last sample (off when there is none).
     */
    fun onReading(
        state: BatteryHistoryState,
        nowMs: Long,
        details: BatteryDetails,
        screenOn: Boolean? = null,
    ): BatteryHistoryState {
        val next = chargeAndDrain(state, nowMs, details)
        val percent = details.percent ?: return next
        val last = state.levels.lastOrNull()
        val screen = screenOn ?: last?.screenOn ?: false
        val manualBrightness = if (details.habitsContextSampled || details.manualBrightness != null) {
            details.manualBrightness
        } else {
            last?.manualBrightness
        }
        val network = if (details.habitsContextSampled || details.networkTransport != null) {
            details.networkTransport
        } else {
            last?.network
        }
        val levels = BatteryTimelineModel.onLevel(
            levels = state.levels,
            nowMs = nowMs,
            percent = percent,
            charging = isOnCharger(details),
            screenOn = screen,
            temperatureTenthsC = details.temperatureTenthsC,
            manualBrightness = manualBrightness,
            network = network,
        )
        return if (levels === next.levels) next else next.copy(levels = levels)
    }

    private fun chargeAndDrain(state: BatteryHistoryState, nowMs: Long, details: BatteryDetails): BatteryHistoryState {
        val percent = details.percent?.coerceIn(0, 100)
        if (isOnCharger(details)) {
            val rating = ChargerCheckModel.ratingWatts(details)
            val effectiveCharger = listOfNotNull(state.open?.chargerWatts, rating).maxOrNull()
            val watts = credibleChargeWatts(ChargerCheckModel.nowWatts(details), effectiveCharger)
            val open = state.open
            val next = if (open == null) {
                OpenCharge(
                    startMs = nowMs,
                    startPercent = percent,
                    lastPercent = percent,
                    lastMs = nowMs,
                    wattSum = watts ?: 0.0,
                    wattCount = if (watts != null) 1 else 0,
                    peakWatts = watts,
                    chargerWatts = rating,
                )
            } else {
                open.copy(
                    startPercent = open.startPercent ?: percent,
                    lastPercent = percent ?: open.lastPercent,
                    lastMs = nowMs,
                    wattSum = open.wattSum + (watts ?: 0.0),
                    wattCount = open.wattCount + if (watts != null) 1 else 0,
                    peakWatts = listOfNotNull(open.peakWatts, watts).maxOrNull(),
                    chargerWatts = listOfNotNull(open.chargerWatts, rating).maxOrNull(),
                )
            }
            // Charging breaks the drain record: the next estimate starts from the next unplug.
            return state.copy(open = next, drain = emptyList())
        }

        var sessions = state.sessions
        val open = state.open
        if (open != null) {
            val end = percent ?: open.lastPercent
            val start = open.startPercent
            if (start != null && end != null && nowMs - open.startMs >= MIN_SESSION_MS) {
                val session = ChargeSession(
                    startMs = open.startMs,
                    endMs = nowMs,
                    startPercent = start,
                    endPercent = end,
                    averageWatts = if (open.wattCount > 0) open.wattSum / open.wattCount else null,
                    peakWatts = open.peakWatts,
                    chargerWatts = open.chargerWatts,
                )
                sessions = (listOf(session) + sessions).take(MAX_SESSIONS)
            }
        }
        val drain = if (percent == null) {
            state.drain
        } else {
            val last = state.drain.lastOrNull()
            val kept = state.drain.filter { nowMs - it.timeMs <= DRAIN_WINDOW_MS * 2 }
            if (last == null || last.percent != percent) {
                (kept + DrainSample(nowMs, percent)).takeLast(MAX_DRAIN_SAMPLES)
            } else {
                kept
            }
        }
        return state.copy(sessions = sessions, open = null, drain = drain)
    }

    fun lastCharge(state: BatteryHistoryState): ChargeSession? = state.sessions.firstOrNull()

    fun recent(state: BatteryHistoryState, count: Int = RECENT_COUNT): List<ChargeSession> = state.sessions.take(count)

    /** Percent lost per hour over the last 3 hours on battery, or null until there is enough to go on. */
    fun drainPercentPerHour(state: BatteryHistoryState, nowMs: Long): Double? {
        val window = state.drain.filter { nowMs - it.timeMs <= DRAIN_WINDOW_MS }
        if (window.size < 2) return null
        val first = window.first()
        val last = window.last()
        val span = last.timeMs - first.timeMs
        val drop = first.percent - last.percent
        if (span < MIN_DRAIN_SPAN_MS || drop < MIN_DRAIN_DROP) return null
        return drop / (span / 3_600_000.0)
    }

    /**
     * Minutes the battery should last on battery: the recent drain rate from the history first,
     * otherwise the current the phone reports right now. Null while on the charger or unknown.
     */
    fun minutesLeftOnBattery(state: BatteryHistoryState, nowMs: Long, details: BatteryDetails): Long? {
        if (isOnCharger(details)) return null
        val percent = details.percent ?: return BatteryDetailsModel.minutesLeftOnBattery(details)
        drainPercentPerHour(state, nowMs)?.let { rate ->
            return (percent / rate * 60.0).roundToLong().coerceIn(1L, MAX_ESTIMATE_MINUTES)
        }
        return BatteryDetailsModel.minutesLeftOnBattery(details)
    }

    /** "Today 8:10 AM", "Yesterday 9:40 PM" or "10 Dec 7:05 AM". */
    fun whenText(
        timeMs: Long,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        is24Hour: Boolean = false,
    ): String {
        val time = DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else "h:mm a", Locale.US)
        val day = DateTimeFormatter.ofPattern("d MMM", Locale.US)
        val at = Instant.ofEpochMilli(timeMs).atZone(zone)
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(at.toLocalDate(), today)
        val dayText = when (days) {
            0L -> "Today"
            1L -> "Yesterday"
            else -> at.format(day)
        }
        return "$dayText ${at.format(time)}"
    }

    /**
     * The battery's size today, set from each live reading, so a charge's average can be worked out
     * from what it actually added (owner report, 23 December 2026 PKT: 25% to 93% in 1 h showed
     * 5.4 W, and 58% to 100% over 6 h showed 7.8 W, since the old figure averaged the readings).
     */
    @Volatile
    var capacityHintMah: Int? = null

    /** Average power into the battery: the energy the charge added over its whole length. */
    fun averageWatts(session: ChargeSession, capacityMah: Int? = capacityHintMah): Double? {
        val gained = session.endPercent - session.startPercent
        val hours = (session.endMs - session.startMs) / 3_600_000.0
        if (capacityMah == null || capacityMah <= 0 || gained <= 0 || hours <= 0.0) return session.averageWatts
        return gained / 100.0 * capacityMah * NOMINAL_VOLTS / 1_000.0 / hours
    }

    /** "23% to 100% in 1 h 35 min, 14.2 W average". */
    fun sessionSummary(session: ChargeSession): String = buildString {
        append("${session.startPercent}% to ${session.endPercent}% in ")
        append(BatteryDetailsModel.durationText(session.durationMinutes))
        averageWatts(session)?.let { append(String.format(Locale.US, ", %.1f W average", it)) }
    }

    /** "Peak 22.4 W from a 24 W charger", omitting a charger rating contradicted by the peak. */
    fun sessionChargerText(session: ChargeSession): String? {
        val peak = credibleChargeWatts(session.peakWatts, session.chargerWatts)
        val charger = ChargerCheckModel.effectiveRatingWatts(session.chargerWatts, peak)
        return when {
            peak != null && charger != null -> String.format(Locale.US, "Peak %.1f W from a %.0f W charger", peak, charger)
            peak != null -> String.format(Locale.US, "Peak %.1f W", peak)
            charger != null -> String.format(Locale.US, "%.0f W charger", charger)
            else -> null
        }
    }

    /** One line of the charge list: "Today 8:10 AM · 23% to 100% · 1 h 35 min · 14.2 W". */
    fun sessionLine(
        session: ChargeSession,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        is24Hour: Boolean = false,
    ): String = buildString {
        append(whenText(session.startMs, nowMs, zone, is24Hour))
        append(" · ${session.startPercent}% to ${session.endPercent}%")
        append(" · ${BatteryDetailsModel.durationText(session.durationMinutes)}")
        averageWatts(session)?.let { append(String.format(Locale.US, " · %.1f W", it)) }
    }

    /** "About 9 h at your current use", for the card while on battery. */
    fun timeLeftText(minutes: Long): String = "About ${BatteryDetailsModel.durationText(minutes)} at your current use"

    fun toJson(state: BatteryHistoryState): String {
        val root = JSONObject()
        root.put("sessions", JSONArray().apply {
            state.sessions.forEach { s ->
                put(JSONObject().apply {
                    put("s", s.startMs)
                    put("e", s.endMs)
                    put("sp", s.startPercent)
                    put("ep", s.endPercent)
                    s.averageWatts?.let { put("w", it) }
                    s.peakWatts?.let { put("pw", it) }
                    s.chargerWatts?.let { put("cw", it) }
                })
            }
        })
        state.open?.let { o ->
            root.put("open", JSONObject().apply {
                put("s", o.startMs)
                o.startPercent?.let { put("sp", it) }
                o.lastPercent?.let { put("lp", it) }
                put("l", o.lastMs)
                put("ws", o.wattSum)
                put("wc", o.wattCount)
                o.peakWatts?.let { put("pw", it) }
                o.chargerWatts?.let { put("cw", it) }
            })
        }
        root.put("drain", JSONArray().apply {
            state.drain.forEach { d -> put(JSONObject().apply { put("t", d.timeMs); put("p", d.percent) }) }
        })
        // Compact rows [time, percent, flags, optional temperatureTenthsC]:
        // bit 0 charging, bit 1 screen on, bit 2 brightness known, bit 3 manual brightness,
        // bit 4 Wi-Fi, bit 5 mobile data.
        root.put("levels", JSONArray().apply {
            state.levels.forEach { l ->
                put(JSONArray().apply {
                    put(l.timeMs)
                    put(l.percent)
                    var flags = (if (l.charging) 1 else 0) or (if (l.screenOn) 2 else 0)
                    if (l.manualBrightness != null) {
                        flags = flags or 4
                        if (l.manualBrightness) flags = flags or 8
                    }
                    when (l.network) {
                        BatteryNetworkTransport.WIFI -> flags = flags or 16
                        BatteryNetworkTransport.MOBILE -> flags = flags or 32
                        null -> Unit
                    }
                    put(flags)
                    l.temperatureTenthsC?.let { put(it) }
                })
            }
        })
        return root.toString()
    }

    /** Reads what [toJson] wrote; anything unreadable gives an empty history rather than a crash. */
    fun fromJson(text: String?): BatteryHistoryState {
        if (text.isNullOrBlank()) return BatteryHistoryState()
        return runCatching {
            val root = JSONObject(text)
            val sessions = root.optJSONArray("sessions")?.let { array ->
                (0 until array.length()).map { i ->
                    val o = array.getJSONObject(i)
                    val cw = if (o.has("cw")) o.getDouble("cw") else null
                    val rawPw = if (o.has("pw")) o.getDouble("pw") else null
                    ChargeSession(
                        startMs = o.getLong("s"),
                        endMs = o.getLong("e"),
                        startPercent = o.getInt("sp"),
                        endPercent = o.getInt("ep"),
                        averageWatts = if (o.has("w")) o.getDouble("w") else null,
                        peakWatts = credibleChargeWatts(rawPw, cw),
                        chargerWatts = cw,
                    )
                }
            }.orEmpty()
            val open = root.optJSONObject("open")?.let { o ->
                val cw = if (o.has("cw")) o.getDouble("cw") else null
                val rawPw = if (o.has("pw")) o.getDouble("pw") else null
                OpenCharge(
                    startMs = o.getLong("s"),
                    startPercent = if (o.has("sp")) o.getInt("sp") else null,
                    lastPercent = if (o.has("lp")) o.getInt("lp") else null,
                    lastMs = o.getLong("l"),
                    wattSum = o.optDouble("ws", 0.0),
                    wattCount = o.optInt("wc", 0),
                    peakWatts = credibleChargeWatts(rawPw, cw),
                    chargerWatts = cw,
                )
            }
            val drain = root.optJSONArray("drain")?.let { array ->
                (0 until array.length()).map { i ->
                    val o = array.getJSONObject(i)
                    DrainSample(o.getLong("t"), o.getInt("p"))
                }
            }.orEmpty()
            // A damaged level row is skipped on its own rather than losing the charge history.
            val levels = root.optJSONArray("levels")?.let { array ->
                (0 until array.length()).mapNotNull { i ->
                    runCatching {
                        val row = array.getJSONArray(i)
                        val flags = row.getInt(2)
                        val manualBrightness = if (flags and 4 != 0) (flags and 8 != 0) else null
                        val network = when {
                            flags and 16 != 0 -> BatteryNetworkTransport.WIFI
                            flags and 32 != 0 -> BatteryNetworkTransport.MOBILE
                            else -> null
                        }
                        val temp = if (row.length() > 3 && !row.isNull(3)) row.getInt(3) else null
                        LevelSample(
                            timeMs = row.getLong(0),
                            percent = row.getInt(1).coerceIn(0, 100),
                            charging = flags and 1 != 0,
                            screenOn = flags and 2 != 0,
                            temperatureTenthsC = temp,
                            manualBrightness = manualBrightness,
                            network = network,
                        )
                    }.getOrNull()
                }
            }.orEmpty().sortedBy { it.timeMs }.takeLast(BatteryTimelineModel.MAX_SAMPLES)
            BatteryHistoryState(sessions = sessions.take(MAX_SESSIONS), open = open, drain = drain, levels = levels)
        }.getOrDefault(BatteryHistoryState())
    }
}

/**
 * Keeps [BatteryHistoryState] on the phone in app-private storage, together with the owner's high
 * drain warning threshold. Readings come from the battery broadcast while the Cockpit runs.
 */
class BatteryHistoryStore(context: Context) {
    private val appContext: Context = context.applicationContext ?: context
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    private val _state = MutableStateFlow(BatteryHistoryModel.fromJson(prefs.getString(KEY_HISTORY, null)))
    val state: StateFlow<BatteryHistoryState> = _state.asStateFlow()

    private val _drainWarningMilliAmps = MutableStateFlow(
        prefs.getInt(KEY_DRAIN_WARNING_MA, DEFAULT_DRAIN_WARNING_MA).coerceIn(MIN_DRAIN_WARNING_MA, MAX_DRAIN_WARNING_MA),
    )
    val drainWarningMilliAmps: StateFlow<Int> = _drainWarningMilliAmps.asStateFlow()

    fun record(nowMs: Long, details: BatteryDetails, screenOn: Boolean? = isScreenOn()) {
        synchronized(lock) {
            val before = _state.value
            val after = BatteryHistoryModel.onReading(before, nowMs, details, screenOn)
            if (after == before) return
            _state.value = after
            // Write only when something lasting changed, not on every watt sample.
            val lasting = after.sessions != before.sessions ||
                (after.open == null) != (before.open == null) ||
                after.open?.lastPercent != before.open?.lastPercent ||
                after.drain.size != before.drain.size ||
                after.levels.lastOrNull() != before.levels.lastOrNull() ||
                after.levels.size != before.levels.size
            if (lasting) prefs.edit().putString(KEY_HISTORY, BatteryHistoryModel.toJson(after)).apply()
        }
    }

    private fun isScreenOn(): Boolean? =
        runCatching { appContext.getSystemService(PowerManager::class.java)?.isInteractive }.getOrNull()

    fun setDrainWarningMilliAmps(milliAmps: Int) {
        val safe = milliAmps.coerceIn(MIN_DRAIN_WARNING_MA, MAX_DRAIN_WARNING_MA)
        _drainWarningMilliAmps.value = safe
        prefs.edit().putInt(KEY_DRAIN_WARNING_MA, safe).apply()
    }

    companion object {
        private const val PREFS_NAME = "cockpit_battery_history"
        private const val KEY_HISTORY = "history_v1"
        private const val KEY_DRAIN_WARNING_MA = "drain_warning_ma"

        /** The owner's figure (12 December 2026). */
        const val DEFAULT_DRAIN_WARNING_MA = 1_800
        const val MIN_DRAIN_WARNING_MA = 300
        const val MAX_DRAIN_WARNING_MA = 6_000
        const val DRAIN_WARNING_STEP_MA = 100
    }
}
