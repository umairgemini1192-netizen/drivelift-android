package com.drivelift.app.feature.cockpit.hardware

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * One moment in the battery's week: the level, whether it was on the charger and whether the screen
 * was on. A new sample is kept only when one of the three changes, so the list stays small.
 */
data class LevelSample(
    val timeMs: Long,
    val percent: Int,
    val charging: Boolean,
    val screenOn: Boolean,
    val temperatureTenthsC: Int? = null,
    val manualBrightness: Boolean? = null,
    val network: BatteryNetworkTransport? = null,
)

/** What happened to the battery in one clock hour. All figures are percentage points. */
data class HourBucket(
    val startMs: Long,
    val chargedPercent: Int,
    /** Drop while the screen was on. */
    val drainedScreenOn: Int,
    /** Drop while the screen was off (standby and background work). */
    val drainedScreenOff: Int,
) {
    val drainedPercent: Int get() = drainedScreenOn + drainedScreenOff
}

/** What happened to the battery on one day. */
data class DayBucket(
    val date: LocalDate,
    val chargedPercent: Int,
    val drainedPercent: Int,
    /** False for a day before DriveLift's first battery reading, so the screen shows "No data". */
    val hasData: Boolean = true,
)

/** How fast the battery drained on battery, split by screen state, over a window. */
data class ScreenDrain(
    val screenOnPerHour: Double?,
    val screenOffPerHour: Double?,
    val screenOnMs: Long,
    val screenOffMs: Long,
)

/**
 * Battery intelligence, part 1 (owner request, 17 December 2026): how the battery charged and
 * drained over the last day and week. Pure rules over [LevelSample]s; nothing here touches Android.
 *
 * A change in level is counted in the hour in which DriveLift saw it, and against the screen state
 * and charger state that held just before it. Android reports the level in whole percent, so each
 * hour is accurate to about one percent.
 */
object BatteryTimelineModel {
    const val HOUR_MS = 60L * 60_000L
    const val DAY_MS = 24L * HOUR_MS

    /** Samples are kept for a week and a day, so the 7-day view always has a full first day. */
    const val KEEP_MS = 8L * DAY_MS
    const val MAX_SAMPLES = 3_000

    /** A gap longer than this (DriveLift not running, phone off) is left out of the drain rates. */
    const val MAX_RATE_GAP_MS = 6L * HOUR_MS

    /** A rate needs at least this much time in that screen state. */
    const val MIN_RATE_SPAN_MS = 15L * 60_000L

    /**
     * Readings from different places (the battery broadcast, screen changes, the island) are
     * timed before they are recorded, so one can arrive a little after a newer one. A reading
     * older than the last sample by up to this much is stale and ignored; only a bigger step back
     * means the clock itself was set back.
     */
    const val CLOCK_RESET_MS = 10L * 60_000L

    /** Adds a reading to [levels] when the level, charger, screen, brightness, network, or >= 40 C state changed. Oldest first. */
    fun onLevel(
        levels: List<LevelSample>,
        nowMs: Long,
        percent: Int,
        charging: Boolean,
        screenOn: Boolean,
        temperatureTenthsC: Int? = null,
        manualBrightness: Boolean? = null,
        network: BatteryNetworkTransport? = null,
    ): List<LevelSample> {
        val safe = percent.coerceIn(0, 100)
        val last = levels.lastOrNull()
        val sample = LevelSample(
            timeMs = nowMs,
            percent = safe,
            charging = charging,
            screenOn = screenOn,
            temperatureTenthsC = temperatureTenthsC,
            manualBrightness = manualBrightness,
            network = network,
        )
        if (last != null && nowMs < last.timeMs) {
            // A reading that arrived after a newer one: keep the record as it is.
            if (last.timeMs - nowMs <= CLOCK_RESET_MS) return levels
            // A clock set well back would make intervals negative: start the record again from here.
            return listOf(sample)
        }
        val kept = levels.filter { nowMs - it.timeMs <= KEEP_MS }
        val lastTemp = last?.temperatureTenthsC
        val lastHot = (lastTemp ?: 0) >= HOT_SAMPLE_TENTHS_C
        val hotChanged = when {
            temperatureTenthsC == null -> lastHot
            !lastHot -> temperatureTenthsC >= HOT_SAMPLE_TENTHS_C
            else -> temperatureTenthsC < HOT_CLEAR_TENTHS_C
        }
        val firstTempSample = lastTemp == null && temperatureTenthsC != null
        val unchanged = last != null &&
            last.percent == safe &&
            last.charging == charging &&
            last.screenOn == screenOn &&
            last.manualBrightness == manualBrightness &&
            last.network == network &&
            !hotChanged &&
            !firstTempSample
        if (unchanged) {
            return if (kept.size == levels.size) levels else kept
        }
        return (kept + sample).takeLast(MAX_SAMPLES)
    }

    const val HOT_SAMPLE_TENTHS_C = 400
    const val HOT_CLEAR_TENTHS_C = 390

    /** Start of the clock hour that holds [timeMs]. */
    fun hourStart(timeMs: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(timeMs).atZone(zone).truncatedTo(ChronoUnit.HOURS).toInstant().toEpochMilli()

    /** The last [hours] clock hours, oldest first, ending with the hour that holds [nowMs]. */
    fun hourly(
        levels: List<LevelSample>,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        hours: Int = 24,
    ): List<HourBucket> {
        val lastHour = Instant.ofEpochMilli(nowMs).atZone(zone).truncatedTo(ChronoUnit.HOURS)
        val starts = (hours - 1 downTo 0).map { lastHour.minusHours(it.toLong()).toInstant().toEpochMilli() }
        val index = starts.withIndex().associate { (i, start) -> start to i }
        val charged = IntArray(hours)
        val drainOn = IntArray(hours)
        val drainOff = IntArray(hours)
        forEachChange(levels) { before, after ->
            val i = index[hourStart(after.timeMs, zone)] ?: return@forEachChange
            val delta = after.percent - before.percent
            when {
                delta > 0 -> charged[i] += delta
                delta < 0 && before.screenOn -> drainOn[i] += -delta
                delta < 0 -> drainOff[i] += -delta
            }
        }
        return starts.mapIndexed { i, start -> HourBucket(start, charged[i], drainOn[i], drainOff[i]) }
    }

    /** The last [days] days, oldest first, ending with today. */
    fun daily(
        levels: List<LevelSample>,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        days: Int = 7,
    ): List<DayBucket> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val dates = (days - 1 downTo 0).map { today.minusDays(it.toLong()) }
        val index = dates.withIndex().associate { (i, d) -> d to i }
        val charged = IntArray(days)
        val drained = IntArray(days)
        forEachChange(levels) { before, after ->
            val i = index[Instant.ofEpochMilli(after.timeMs).atZone(zone).toLocalDate()] ?: return@forEachChange
            val delta = after.percent - before.percent
            if (delta > 0) charged[i] += delta else drained[i] += -delta
        }
        // Days before the first reading were never watched: 0% there would read as an idle day.
        val firstDate = levels.minOfOrNull { it.timeMs }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        return dates.mapIndexed { i, d ->
            DayBucket(d, charged[i], drained[i], hasData = firstDate != null && !d.isBefore(firstDate))
        }
    }

    /** Drain per hour with the screen on and off, on battery, over the [windowMs] before [nowMs]. */
    fun screenDrain(levels: List<LevelSample>, nowMs: Long, windowMs: Long = DAY_MS): ScreenDrain {
        val from = nowMs - windowMs
        var onMs = 0L
        var offMs = 0L
        var onDrop = 0
        var offDrop = 0
        for (i in 1 until levels.size) {
            val a = levels[i - 1]
            val b = levels[i]
            if (b.timeMs <= from || a.charging) continue
            val span = b.timeMs - maxOf(a.timeMs, from)
            if (span <= 0L || b.timeMs - a.timeMs > MAX_RATE_GAP_MS) continue
            // Only drops that DriveLift saw inside the window count, so a partly clipped interval
            // still carries its whole drop: the level changed at its end.
            val drop = (a.percent - b.percent).coerceAtLeast(0)
            if (a.screenOn) {
                onMs += span
                onDrop += drop
            } else {
                offMs += span
                offDrop += drop
            }
        }
        // The time since the last sample counts too: the state still holds now.
        levels.lastOrNull()?.let { last ->
            if (!last.charging && nowMs > last.timeMs && nowMs - last.timeMs <= MAX_RATE_GAP_MS) {
                val span = nowMs - maxOf(last.timeMs, from)
                if (span > 0L) if (last.screenOn) onMs += span else offMs += span
            }
        }
        return ScreenDrain(
            screenOnPerHour = rate(onDrop, onMs),
            screenOffPerHour = rate(offDrop, offMs),
            screenOnMs = onMs,
            screenOffMs = offMs,
        )
    }

    private fun rate(drop: Int, spanMs: Long): Double? =
        if (spanMs < MIN_RATE_SPAN_MS) null else drop / (spanMs.toDouble() / HOUR_MS)

    /** The hours with the most drain, most first, leaving out hours with none. */
    fun busiestHours(buckets: List<HourBucket>, count: Int = 3): List<HourBucket> =
        buckets.filter { it.drainedPercent > 0 }
            .sortedWith(compareByDescending<HourBucket> { it.drainedPercent }.thenByDescending { it.startMs })
            .take(count)

    /**
     * The battery level line for the chart (owner report, 18 December 2026: "bars only" told him
     * nothing). The level that held at [startMs] is carried in as the first point, then every sample
     * up to [nowMs], then the level at [nowMs]. Before DriveLift's first reading there is no point,
     * so the chart can mark that stretch as "No data" instead of guessing a level.
     */
    fun levelLine(levels: List<LevelSample>, startMs: Long, nowMs: Long): List<LevelSample> {
        if (nowMs < startMs) return emptyList()
        val before = levels.lastOrNull { it.timeMs <= startMs }
        val inside = levels.filter { it.timeMs in (startMs + 1)..nowMs }
        val head = before?.let { listOf(it.copy(timeMs = startMs)) }.orEmpty()
        val line = head + inside
        val last = line.lastOrNull() ?: return emptyList()
        return if (last.timeMs < nowMs) line + last.copy(timeMs = nowMs) else line
    }

    /** The level at [timeMs]: the last reading at or before it, or null before the first reading. */
    fun levelAt(levels: List<LevelSample>, timeMs: Long): Int? = levels.lastOrNull { it.timeMs <= timeMs }?.percent

    /** When DriveLift's first battery reading was taken, or null when it has none yet. */
    fun firstReadingMs(levels: List<LevelSample>): Long? = levels.firstOrNull()?.timeMs

    /** Calls [block] for each pair of neighbouring samples whose level differs. */
    private inline fun forEachChange(levels: List<LevelSample>, block: (LevelSample, LevelSample) -> Unit) {
        for (i in 1 until levels.size) {
            val a = levels[i - 1]
            val b = levels[i]
            if (a.percent != b.percent) block(a, b)
        }
    }
}
