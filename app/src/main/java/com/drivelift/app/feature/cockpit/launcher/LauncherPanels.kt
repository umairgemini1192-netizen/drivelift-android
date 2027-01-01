package com.drivelift.app.feature.cockpit.launcher

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import com.drivelift.app.Graph
import com.drivelift.app.data.StorageBreakdown
import com.drivelift.app.data.storageBreakdown
import com.drivelift.app.feature.cockpit.hardware.AppBatteryEstimate
import com.drivelift.app.feature.cockpit.hardware.AppForegroundSpan
import com.drivelift.app.feature.cockpit.hardware.AppUsageReader
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsModel
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsReader
import com.drivelift.app.feature.cockpit.hardware.BatteryHeatModel
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryModel
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryState
import com.drivelift.app.feature.cockpit.hardware.BatteryTimelineModel
import com.drivelift.app.feature.cockpit.hardware.ChargerCheckModel
import com.drivelift.app.feature.cockpit.hardware.HeatEstimateInputs
import com.drivelift.app.feature.cockpit.hardware.HeatRiseLogState
import com.drivelift.app.feature.cockpit.hardware.LevelSample
import com.drivelift.app.feature.storageintelligence.data.LastScanFigures
import com.drivelift.app.feature.volumebubble.BrightnessCurve
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * What a small ball of the launcher opens to, asked for when it is opened and never before, so nothing runs while the
 * panels are closed. It goes the same way as [LauncherBallContract]: only to the caller with the owner's certificate.
 *
 * Every figure is one that DriveLift's own Battery and Storage screens show. What is not known is left out. Of an app
 * only the package goes along, and of a file nothing at all.
 */
object LauncherPanelContract {
    const val MSG_ASK = 8
    const val MSG_DETAILS = 9

    const val KEY_PANEL = "panel"
    const val PANEL_BATTERY = "battery"
    const val PANEL_HEAT = "heat"
    const val PANEL_STORAGE = "storage"
    const val PANEL_DAY = "day"

    // 24-hour Shelf timeline ("day" panel)
    const val KEY_NOW_MS = "now_ms"
    const val KEY_HOUR_START_MS = "hour_start_ms"
    const val KEY_DAY_DRAIN = "day_drain"
    const val KEY_DAY_CHARGE = "day_charge"
    /** Total mobile + Wi-Fi bytes per clock hour bucket, -1 where unknown. Omitted without Usage access. */
    const val KEY_DAY_BYTES = "day_bytes"
    /** 1 or 2, determined from Android's returned NetworkStats bucket spans. Omitted without Usage access. */
    const val KEY_DAY_BLOCK_HOURS = "day_block_hours"
    /** 49 battery levels, half an hour apart, the newest last. -1 where unknown. */
    const val KEY_DAY_LEVELS = "day_levels"
    const val KEY_DAY_APPS = "day_apps"
    const val KEY_DAY_APP_FROM_MS = "day_app_from_ms"
    const val KEY_DAY_APP_TO_MS = "day_app_to_ms"
    const val KEY_CHARGED_FROM_MS = "charged_from_ms"
    const val KEY_CHARGED_TO_MS = "charged_to_ms"
    const val KEY_PEAK_TENTHS = "peak_tenths"
    const val KEY_PEAK_AT_MS = "peak_at_ms"
    const val KEY_BRIGHTNESS_PERCENT = "brightness_percent"
    const val KEY_CAN_DIM = "can_dim"
    const val KEY_HAS_USAGE_ACCESS = "has_usage_access"

    /** 25 levels, one for each full hour back from now, the newest last. -1 where nothing is known. */
    const val KEY_HOUR_LEVELS = "hour_levels"
    /** What the battery lost and gained in each of the 24 hours between them, in percent. */
    const val KEY_HOUR_DRAIN = "hour_drain"
    const val KEY_HOUR_CHARGE = "hour_charge"
    /** Tenths of a percent an hour, on battery. */
    const val KEY_SCREEN_ON_TENTHS = "screen_on_tenths"
    const val KEY_STANDBY_TENTHS = "standby_tenths"
    const val KEY_APPS = "apps"
    const val KEY_APP_MINUTES = "app_minutes"
    const val KEY_APP_PERCENT = "app_percent"
    /** The last finished charges, the newest first. */
    const val KEY_CHARGE_BEGAN_MS = "charge_began_ms"
    const val KEY_CHARGE_ENDED_MS = "charge_ended_ms"
    const val KEY_CHARGE_FROM = "charge_from"
    const val KEY_CHARGE_TO = "charge_to"
    /** -1 where the phone did not say. */
    const val KEY_CHARGE_TENTH_WATTS = "charge_tenth_watts"
    const val KEY_HEALTH_PERCENT = "health_percent"
    const val KEY_CYCLES = "cycles"

    /** Only on the charger. */
    const val KEY_CHARGER_SPEED = "charger_speed"
    const val KEY_PEAK_TENTH_WATTS = "peak_tenth_watts"
    const val KEY_CHARGER_TENTH_WATTS = "charger_tenth_watts"
    const val KEY_PLUGGED_SINCE_MS = "plugged_since_ms"
    /** The level from then until now, evenly spread. */
    const val KEY_PLUGGED_LEVELS = "plugged_levels"

    /** 49 temperatures in tenths of a degree, half an hour apart, the newest last. [UNKNOWN] where there is none. */
    const val KEY_HEAT_DAY = "heat_day"
    /** The same number of entries in each: what warms the phone, how much (0 low, 1 medium, 2 high), and with what. */
    const val KEY_CAUSES = "causes"
    const val KEY_CAUSE_LEVELS = "cause_levels"
    const val KEY_CAUSE_WITH = "cause_with"
    const val CAUSE_APP = "app"
    const val CAUSE_CHARGING = "charging"
    const val CAUSE_BRIGHTNESS = "brightness"
    const val CAUSE_SIGNAL = "signal"
    const val CAUSE_JOBS = "jobs"
    const val KEY_RISES = "rises"
    const val KEY_RISE_AT_MS = "rise_at_ms"
    const val KEY_RISE_PEAK_TENTHS = "rise_peak_tenths"
    /** What was open at the time. That does not make it the cause. */
    const val KEY_RISE_APP = "rise_app"
    /** Any of the `CAUSE_` words besides the app. */
    const val KEY_RISE_CAUSES = "rise_causes"
    const val KEY_OFTEN_APP = "often_app"
    const val KEY_OFTEN_COUNT = "often_count"

    const val KEY_PHOTO_BYTES = "photo_bytes"
    const val KEY_VIDEO_BYTES = "video_bytes"
    /** Of the last scan. Opening the panel never starts one. */
    const val KEY_DUPLICATE_BYTES = "duplicate_bytes"
    const val KEY_LARGE_BYTES = "large_bytes"
    const val KEY_LEFTOVER_BYTES = "leftover_bytes"
    const val KEY_SCANNED_AT_MS = "scanned_at_ms"
    const val KEY_IS_SCANNING = "is_scanning"

    const val UNKNOWN = Int.MIN_VALUE
}

/** Reads one panel. The rules are the ones of the Battery and Storage screens. */
internal class LauncherPanels(private val context: Context) {
    private val graph get() = Graph.get(context)

    /** Null for a panel that does not exist. */
    suspend fun read(panel: String?, nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Bundle? {
        val into = Bundle()
        when (panel) {
            LauncherPanelContract.PANEL_BATTERY -> {
                val history = graph.cockpit.batteryHistory.state.value
                val details = BatteryDetailsReader.read(context)
                into.putBattery(history, details, nowMs, zone, BatteryDetailsModel.designCapacityMilliAmpHours(Build.MODEL))
                if (AppUsageReader.hasUsageAccess(context)) {
                    runCatching { into.putApps(AppUsageReader.estimates(context, history, nowMs, zone).estimates) }
                }
            }
            LauncherPanelContract.PANEL_HEAT -> {
                into.putHeatDay(graph.cockpit.batteryHistory.state.value.levels, nowMs)
                runCatching { into.putCauses(graph.cockpit.currentHeatEstimateInputs(BatteryDetailsReader.read(context), nowMs)) }
                into.putRises(graph.cockpit.heatLog.state.value)
            }
            LauncherPanelContract.PANEL_STORAGE -> {
                if (!graph.media.loaded.value) runCatching { graph.media.refresh() }
                if (graph.media.loaded.value) into.putMedia(storageBreakdown(graph.media.items.value))
                val scans = graph.storageIntelligence.repository
                into.putBoolean(LauncherPanelContract.KEY_IS_SCANNING, scans.scanProgress.value.isRunning)
                runCatching { scans.lastScan() }.getOrNull()?.let { into.putScan(it) }
            }
            LauncherPanelContract.PANEL_DAY -> {
                val history = graph.cockpit.batteryHistory.state.value
                val hasUsage = AppUsageReader.hasUsageAccess(context)
                val canDim = Settings.System.canWrite(context)
                val brightnessPercent = runCatching {
                    BrightnessCurve.percentFor(
                        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS),
                    )
                }.getOrNull()
                into.putDay(
                    history = history,
                    nowMs = nowMs,
                    zone = zone,
                    hasUsageAccess = hasUsage,
                    canDim = canDim,
                    brightnessPercent = brightnessPercent,
                    appSpans = if (hasUsage) runCatching { AppUsageReader.spans(context, nowMs - BatteryTimelineModel.DAY_MS, nowMs) }.getOrNull().orEmpty() else emptyList(),
                    hourBytesProvider = if (hasUsage) {
                        { startMs, endMs -> queryDeviceHourBytes(context, startMs, endMs) }
                    } else null,
                    heatLog = graph.cockpit.heatLog.state.value,
                )
            }
            else -> return null
        }
        into.putString(LauncherPanelContract.KEY_PANEL, panel)
        return into
    }

    companion object {
        private const val HOURS = 24
        private const val APPS = 3
        private const val CHARGES = 3
        private const val OFTEN = 3
        private const val PLUGGED_POINTS = 13
        private const val HALF_HOURS = 48
        private const val HALF_HOUR_MS = BatteryTimelineModel.HOUR_MS / 2

        /** An older temperature says nothing about now. */
        private const val HEAT_HOLDS_MS = 2L * BatteryTimelineModel.HOUR_MS

        private fun tenths(value: Double): Int = (value * 10.0).roundToInt()

        internal fun Bundle.putBattery(history: BatteryHistoryState, details: BatteryDetails, nowMs: Long, zone: ZoneId, designMah: Int?) {
            val levels = history.levels
            putIntArray(LauncherPanelContract.KEY_HOUR_LEVELS, IntArray(HOURS + 1) { i ->
                BatteryTimelineModel.levelAt(levels, nowMs - (HOURS - i) * BatteryTimelineModel.HOUR_MS) ?: -1
            })
            val hours = BatteryTimelineModel.hourly(levels, nowMs, zone, HOURS)
            putIntArray(LauncherPanelContract.KEY_HOUR_DRAIN, IntArray(hours.size) { hours[it].drainedPercent })
            putIntArray(LauncherPanelContract.KEY_HOUR_CHARGE, IntArray(hours.size) { hours[it].chargedPercent })
            val drain = BatteryTimelineModel.screenDrain(levels, nowMs)
            drain.screenOnPerHour?.let { putInt(LauncherPanelContract.KEY_SCREEN_ON_TENTHS, tenths(it)) }
            drain.screenOffPerHour?.let { putInt(LauncherPanelContract.KEY_STANDBY_TENTHS, tenths(it)) }

            val charges = BatteryHistoryModel.recent(history, CHARGES)
            if (charges.isNotEmpty()) {
                putLongArray(LauncherPanelContract.KEY_CHARGE_BEGAN_MS, LongArray(charges.size) { charges[it].startMs })
                putLongArray(LauncherPanelContract.KEY_CHARGE_ENDED_MS, LongArray(charges.size) { charges[it].endMs })
                putIntArray(LauncherPanelContract.KEY_CHARGE_FROM, IntArray(charges.size) { charges[it].startPercent })
                putIntArray(LauncherPanelContract.KEY_CHARGE_TO, IntArray(charges.size) { charges[it].endPercent })
                putIntArray(LauncherPanelContract.KEY_CHARGE_TENTH_WATTS, IntArray(charges.size) { i ->
                    BatteryHistoryModel.averageWatts(charges[i])?.let(::tenths) ?: -1
                })
            }
            BatteryDetailsModel.healthEstimatePercent(details, designMah)?.let { putInt(LauncherPanelContract.KEY_HEALTH_PERCENT, it) }
            details.cycleCount?.let { putInt(LauncherPanelContract.KEY_CYCLES, it) }

            val open = history.open
            val check = ChargerCheckModel.check(details, open?.peakWatts) ?: return
            putString(LauncherPanelContract.KEY_CHARGER_SPEED, check.speed.name.lowercase())
            check.peakWatts?.let { putInt(LauncherPanelContract.KEY_PEAK_TENTH_WATTS, tenths(it)) }
            check.ratingWatts?.let { putInt(LauncherPanelContract.KEY_CHARGER_TENTH_WATTS, tenths(it)) }
            if (open == null || open.startMs >= nowMs) return
            putLong(LauncherPanelContract.KEY_PLUGGED_SINCE_MS, open.startMs)
            putIntArray(LauncherPanelContract.KEY_PLUGGED_LEVELS, IntArray(PLUGGED_POINTS) { i ->
                when (i) {
                    0 -> open.startPercent
                    PLUGGED_POINTS - 1 -> details.percent ?: open.lastPercent
                    else -> BatteryTimelineModel.levelAt(levels, open.startMs + (nowMs - open.startMs) * i / (PLUGGED_POINTS - 1))
                } ?: -1
            })
        }

        internal fun Bundle.putApps(estimates: List<AppBatteryEstimate>) {
            val most = estimates.filter { it.foregroundMs >= 60_000L }.take(APPS)
            if (most.isEmpty()) return
            putStringArray(LauncherPanelContract.KEY_APPS, Array(most.size) { most[it].packageName })
            putIntArray(LauncherPanelContract.KEY_APP_MINUTES, IntArray(most.size) { (most[it].foregroundMs / 60_000L).toInt() })
            putIntArray(LauncherPanelContract.KEY_APP_PERCENT, IntArray(most.size) { most[it].estimatedPercent.roundToInt() })
        }

        /** The warmest moment of each half hour, or the last temperature before it as long as that still holds. */
        internal fun Bundle.putHeatDay(levels: List<LevelSample>, nowMs: Long) {
            val known = levels.filter { it.temperatureTenthsC != null }
            val day = IntArray(HALF_HOURS + 1) { i ->
                val end = nowMs - (HALF_HOURS - i) * HALF_HOUR_MS
                val within = known.filter { it.timeMs > end - HALF_HOUR_MS && it.timeMs <= end }.mapNotNull { it.temperatureTenthsC }.maxOrNull()
                val before = known.lastOrNull { it.timeMs <= end && end - it.timeMs <= HEAT_HOLDS_MS }?.temperatureTenthsC
                within ?: before ?: LauncherPanelContract.UNKNOWN
            }
            if (day.any { it != LauncherPanelContract.UNKNOWN }) putIntArray(LauncherPanelContract.KEY_HEAT_DAY, day)
        }

        internal fun Bundle.putCauses(inputs: HeatEstimateInputs) {
            val causes = BatteryHeatModel.causes(inputs)
            if (causes.isEmpty()) return
            putStringArray(LauncherPanelContract.KEY_CAUSES, Array(causes.size) { causes[it].kind?.word.orEmpty() })
            putIntArray(LauncherPanelContract.KEY_CAUSE_LEVELS, IntArray(causes.size) { 2 - causes[it].severity.ordinal })
            putStringArray(LauncherPanelContract.KEY_CAUSE_WITH, Array(causes.size) { causes[it].with })
        }

        internal fun Bundle.putRises(log: HeatRiseLogState) {
            val all = log.episodes + listOfNotNull(log.active)
            val last = all.lastOrNull() ?: return
            putInt(LauncherPanelContract.KEY_RISES, all.size)
            putLong(LauncherPanelContract.KEY_RISE_AT_MS, last.startedAtMs)
            putInt(LauncherPanelContract.KEY_RISE_PEAK_TENTHS, last.peakTenthsC)
            last.openAppPackage?.let { putString(LauncherPanelContract.KEY_RISE_APP, it) }
            val causes = listOfNotNull(
                LauncherPanelContract.CAUSE_CHARGING.takeIf { last.charging },
                LauncherPanelContract.CAUSE_BRIGHTNESS.takeIf { last.highBrightness },
                LauncherPanelContract.CAUSE_SIGNAL.takeIf { last.weakSignal },
                LauncherPanelContract.CAUSE_JOBS.takeIf { last.driveLiftJobs.isNotEmpty() },
            )
            if (causes.isNotEmpty()) putStringArray(LauncherPanelContract.KEY_RISE_CAUSES, causes.toTypedArray())
            val often = all.mapNotNull { it.openAppPackage }.groupingBy { it }.eachCount().maxByOrNull { it.value }
            // Open during two of many rises is chance. Only a clear pattern is told.
            if (often != null && often.value >= OFTEN && often.value * 2 > all.size) {
                putString(LauncherPanelContract.KEY_OFTEN_APP, often.key)
                putInt(LauncherPanelContract.KEY_OFTEN_COUNT, often.value)
            }
        }

        internal fun Bundle.putMedia(media: StorageBreakdown) {
            putLong(LauncherPanelContract.KEY_PHOTO_BYTES, media.photoBytes)
            putLong(LauncherPanelContract.KEY_VIDEO_BYTES, media.videoBytes)
        }

        private const val DAY_HOURS = 25
        private const val APP_JOIN_GAP_MS = 60_000L
        private const val APP_MIN_SPAN_MS = 30_000L
        private const val MAX_DAY_APPS = 200

        /** Joins same-app spans separated by < 60 s, drops spans < 30 s, keeps at most 200. */
        internal fun mergeAppSpans(raw: List<AppForegroundSpan>): List<AppForegroundSpan> {
            if (raw.isEmpty()) return emptyList()
            val sorted = raw.filter { it.endMs > it.startMs }.sortedBy { it.startMs }
            val merged = ArrayList<AppForegroundSpan>(sorted.size)
            for (span in sorted) {
                val last = merged.lastOrNull()
                if (last != null && last.packageName == span.packageName && span.startMs - last.endMs < APP_JOIN_GAP_MS) {
                    merged[merged.lastIndex] = last.copy(endMs = maxOf(last.endMs, span.endMs))
                } else {
                    merged.add(span)
                }
            }
            return merged.filter { it.endMs - it.startMs >= APP_MIN_SPAN_MS }.takeLast(MAX_DAY_APPS)
        }

        /**
         * Queries Wi-Fi + mobile totals for each of the 25 clock hours using
         * `NetworkStatsManager.querySummaryForDevice` (last hour ends at [nowMs]).
         * A failed hour is `-1L`, never `0L`.
         * Android spreads a 2-hour block evenly across the hours asked: if every pair of
         * hours with traffic has equal halves, reports `day_block_hours = 2`, else `1`.
         */
        internal fun queryDayBytes(
            hourStarts: LongArray,
            nowMs: Long,
            queryHour: (startMs: Long, endMs: Long) -> Long?,
        ): Pair<LongArray, Int> {
            val out = LongArray(hourStarts.size) { -1L }
            if (hourStarts.isEmpty()) return out to 1
            for (i in hourStarts.indices) {
                val start = hourStarts[i]
                val end = if (i < hourStarts.lastIndex) hourStarts[i + 1] else nowMs
                if (end <= start) {
                    out[i] = -1L
                    continue
                }
                val bytes = runCatching { queryHour(start, end) }.getOrNull()
                out[i] = if (bytes != null && bytes >= 0L) bytes else -1L
            }
            return out to inferBlockHours(out)
        }

        private const val BLOCK_ROUNDING_BYTES = 16L

        /**
         * Infers 1-hour or 2-hour NetworkStats buckets from the 25 clock-hour series.
         * Excludes the final (in-progress) hour and any pair containing `-1L` (unknown).
         * Tests BOTH possible alignments (starting at index 0 and starting at index 1);
         * returns `2` if either alignment has equal halves (within rounding) for every pair
         * that carries traffic, else `1`.
         */
        internal fun inferBlockHours(hourBytes: LongArray): Int {
            val completeEnd = (hourBytes.size - 1).coerceAtLeast(0)
            if (matchesTwoHourAlignment(hourBytes, completeEnd, startOffset = 0) ||
                matchesTwoHourAlignment(hourBytes, completeEnd, startOffset = 1)
            ) {
                return 2
            }
            return 1
        }

        private fun matchesTwoHourAlignment(hourBytes: LongArray, endExclusive: Int, startOffset: Int): Boolean {
            var sawTrafficPair = false
            var i = startOffset
            while (i + 1 < endExclusive) {
                val a = hourBytes[i]
                val b = hourBytes[i + 1]
                if (a >= 0L && b >= 0L && (a > 0L || b > 0L)) {
                    sawTrafficPair = true
                    if (kotlin.math.abs(a - b) > BLOCK_ROUNDING_BYTES) return false
                }
                i += 2
            }
            return sawTrafficPair
        }

        @Suppress("DEPRECATION")
        private fun queryDeviceHourBytes(context: Context, startMs: Long, endMs: Long): Long? {
            val manager = context.getSystemService(NetworkStatsManager::class.java) ?: return null
            var total = 0L
            for (networkType in listOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE)) {
                val bucket = runCatching {
                    manager.querySummaryForDevice(networkType, null, startMs, endMs)
                }.getOrNull() ?: return null
                val bytes = bucket.rxBytes + bucket.txBytes
                if (bytes < 0L) return null
                total += bytes
            }
            return total
        }

        internal fun Bundle.putDay(
            history: BatteryHistoryState,
            nowMs: Long,
            zone: ZoneId,
            hasUsageAccess: Boolean,
            canDim: Boolean,
            brightnessPercent: Int?,
            appSpans: List<AppForegroundSpan>,
            hourBytesProvider: ((startMs: Long, endMs: Long) -> Long?)? = null,
            heatLog: HeatRiseLogState = HeatRiseLogState(),
        ) {
            putLong(LauncherPanelContract.KEY_NOW_MS, nowMs)
            putBoolean(LauncherPanelContract.KEY_HAS_USAGE_ACCESS, hasUsageAccess)
            putBoolean(LauncherPanelContract.KEY_CAN_DIM, canDim)
            brightnessPercent?.let { putInt(LauncherPanelContract.KEY_BRIGHTNESS_PERCENT, it) }

            val levels = history.levels
            val hours = BatteryTimelineModel.hourly(levels, nowMs, zone, DAY_HOURS)
            val hourStarts = LongArray(hours.size) { hours[it].startMs }
            putLongArray(LauncherPanelContract.KEY_HOUR_START_MS, hourStarts)
            putIntArray(LauncherPanelContract.KEY_DAY_DRAIN, IntArray(hours.size) { hours[it].drainedPercent })
            putIntArray(LauncherPanelContract.KEY_DAY_CHARGE, IntArray(hours.size) { hours[it].chargedPercent })

            putHeatDay(levels, nowMs)
            putIntArray(
                LauncherPanelContract.KEY_DAY_LEVELS,
                IntArray(HALF_HOURS + 1) { i ->
                    BatteryTimelineModel.levelAt(levels, nowMs - (HALF_HOURS - i) * HALF_HOUR_MS) ?: -1
                },
            )

            val windowStart = nowMs - BatteryTimelineModel.DAY_MS
            val measured = levels
                .filter { it.timeMs in windowStart..nowMs && it.temperatureTenthsC != null }
                .maxByOrNull { it.temperatureTenthsC!! }
                ?.let { it.temperatureTenthsC!! to it.timeMs }
            // The levels are written down when something changes, so a short rise can be missing there. The heat log has its peak.
            val logged = (heatLog.episodes + listOfNotNull(heatLog.active))
                .filter { it.startedAtMs in windowStart..nowMs }
                .maxByOrNull { it.peakTenthsC }
                ?.let { it.peakTenthsC to it.startedAtMs }
            val peak = listOfNotNull(measured, logged).maxByOrNull { it.first }
            if (peak != null) {
                putInt(LauncherPanelContract.KEY_PEAK_TENTHS, peak.first)
                putLong(LauncherPanelContract.KEY_PEAK_AT_MS, peak.second)
            }

            val chargedFrom = ArrayList<Long>()
            val chargedTo = ArrayList<Long>()
            history.sessions
                .filter { it.endMs >= windowStart && it.startMs <= nowMs }
                .sortedBy { it.startMs }
                .forEach { session ->
                    chargedFrom.add(maxOf(session.startMs, windowStart))
                    chargedTo.add(minOf(session.endMs, nowMs))
                }
            history.open?.let { open ->
                if (open.startMs <= nowMs) {
                    chargedFrom.add(maxOf(open.startMs, windowStart))
                    chargedTo.add(nowMs)
                }
            }
            if (chargedFrom.isNotEmpty()) {
                putLongArray(LauncherPanelContract.KEY_CHARGED_FROM_MS, chargedFrom.toLongArray())
                putLongArray(LauncherPanelContract.KEY_CHARGED_TO_MS, chargedTo.toLongArray())
            }

            if (hasUsageAccess) {
                val (dayBytes, blockHours) = if (hourBytesProvider != null) {
                    queryDayBytes(hourStarts, nowMs, hourBytesProvider)
                } else {
                    LongArray(hourStarts.size) { -1L } to 1
                }
                putLongArray(LauncherPanelContract.KEY_DAY_BYTES, dayBytes)
                putInt(LauncherPanelContract.KEY_DAY_BLOCK_HOURS, blockHours)

                val merged = mergeAppSpans(appSpans)
                if (merged.isNotEmpty()) {
                    putStringArray(LauncherPanelContract.KEY_DAY_APPS, Array(merged.size) { merged[it].packageName })
                    putLongArray(LauncherPanelContract.KEY_DAY_APP_FROM_MS, LongArray(merged.size) { merged[it].startMs })
                    putLongArray(LauncherPanelContract.KEY_DAY_APP_TO_MS, LongArray(merged.size) { merged[it].endMs })
                }
            }
        }

        internal fun Bundle.putScan(scan: LastScanFigures) {
            putLong(LauncherPanelContract.KEY_DUPLICATE_BYTES, scan.duplicateBytes)
            putLong(LauncherPanelContract.KEY_LARGE_BYTES, scan.largeBytes)
            putLong(LauncherPanelContract.KEY_LEFTOVER_BYTES, scan.leftoverBytes)
            putLong(LauncherPanelContract.KEY_SCANNED_AT_MS, scan.atMs)
        }
    }
}
