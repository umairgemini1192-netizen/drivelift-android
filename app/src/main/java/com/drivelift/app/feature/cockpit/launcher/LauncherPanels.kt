package com.drivelift.app.feature.cockpit.launcher

import android.content.Context
import android.os.Build
import android.os.Bundle
import com.drivelift.app.Graph
import com.drivelift.app.data.StorageBreakdown
import com.drivelift.app.data.storageBreakdown
import com.drivelift.app.feature.cockpit.hardware.AppBatteryEstimate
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

        internal fun Bundle.putScan(scan: LastScanFigures) {
            putLong(LauncherPanelContract.KEY_DUPLICATE_BYTES, scan.duplicateBytes)
            putLong(LauncherPanelContract.KEY_LARGE_BYTES, scan.largeBytes)
            putLong(LauncherPanelContract.KEY_LEFTOVER_BYTES, scan.leftoverBytes)
            putLong(LauncherPanelContract.KEY_SCANNED_AT_MS, scan.atMs)
        }
    }
}
