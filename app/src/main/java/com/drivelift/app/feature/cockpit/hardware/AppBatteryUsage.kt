package com.drivelift.app.feature.cockpit.hardware

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Process
import android.provider.Settings
import java.time.ZoneId
import kotlin.math.roundToInt

/** One stretch of time an app was on screen. */
data class AppForegroundSpan(val packageName: String, val startMs: Long, val endMs: Long)

/** An app's screen activity, in the order Android logged it. */
data class AppUsageEvent(
    val timeMs: Long,
    val packageName: String,
    val className: String?,
    val kind: Kind,
) {
    enum class Kind { RESUMED, PAUSED, SCREEN_OFF }
}

/**
 * An app's estimated share of the battery over the last day: the drain DriveLift measured while
 * the screen was on, shared out by how long each app was on screen in that hour.
 */
data class AppBatteryEstimate(
    val packageName: String,
    val foregroundMs: Long,
    /** Estimated percentage points of battery. */
    val estimatedPercent: Double,
    /** Start of the hour in which the app used the most, by the same estimate. */
    val busiestHourStartMs: Long?,
)

/** Android's own per-app figure since the last full charge, read through Auto Mode. */
data class AndroidAppPower(val uid: Int, val milliAmpHours: Double)

/** What `dumpsys batterystats --checkin` says per app, and the battery size it reports. */
data class AndroidBatteryStats(val capacityMilliAmpHours: Double?, val apps: List<AndroidAppPower>) {
    val totalMilliAmpHours: Double get() = apps.sumOf { it.milliAmpHours }
}

/**
 * Battery intelligence, part 2 (owner request, 17 December 2026): which apps use the battery and
 * when. Android gives per-app battery figures only to system apps, so DriveLift offers two views:
 * an estimate from screen time (Usage access) and, through Auto Mode, Android's own figures.
 */
object AppBatteryModel {
    /** Events before the window are read too, so an app already open at its start is counted. */
    const val LOOKBACK_MS = 3L * BatteryTimelineModel.HOUR_MS

    /** Turns Android's resume and pause events into on-screen spans, clipped to [fromMs, toMs]. */
    fun spans(events: List<AppUsageEvent>, fromMs: Long, toMs: Long): List<AppForegroundSpan> {
        val open = HashMap<String, MutableSet<String>>()
        val since = HashMap<String, Long>()
        val out = ArrayList<AppForegroundSpan>()
        fun close(pkg: String, at: Long) {
            val start = since.remove(pkg) ?: return
            open.remove(pkg)
            val s = maxOf(start, fromMs)
            val e = minOf(at, toMs)
            if (e > s) out += AppForegroundSpan(pkg, s, e)
        }
        for (event in events.sortedBy { it.timeMs }) {
            if (event.timeMs > toMs) break
            when (event.kind) {
                AppUsageEvent.Kind.RESUMED -> {
                    val activities = open.getOrPut(event.packageName) { HashSet() }
                    if (activities.isEmpty()) since[event.packageName] = event.timeMs
                    activities += event.className.orEmpty()
                }
                AppUsageEvent.Kind.PAUSED -> {
                    val activities = open[event.packageName] ?: continue
                    activities -= event.className.orEmpty()
                    if (activities.isEmpty()) close(event.packageName, event.timeMs)
                }
                // The screen going off ends every open span, even if no pause was logged.
                AppUsageEvent.Kind.SCREEN_OFF -> since.keys.toList().forEach { close(it, event.timeMs) }
            }
        }
        since.keys.toList().forEach { close(it, toMs) }
        return out
    }

    /** Milliseconds each app spent on screen in each hour bucket, keyed by bucket start. */
    fun perHour(spans: List<AppForegroundSpan>, hourStarts: List<Long>): Map<Long, Map<String, Long>> {
        val result = HashMap<Long, HashMap<String, Long>>()
        for (start in hourStarts) {
            val end = start + BatteryTimelineModel.HOUR_MS
            for (span in spans) {
                val overlap = minOf(end, span.endMs) - maxOf(start, span.startMs)
                if (overlap > 0) {
                    val apps = result.getOrPut(start) { HashMap() }
                    apps[span.packageName] = (apps[span.packageName] ?: 0L) + overlap
                }
            }
        }
        return result
    }

    /**
     * Shares each hour's screen-on drain among the apps on screen in it, by screen time. Drain
     * with the screen off is left out, as screen time cannot say which app caused it.
     */
    fun estimates(spans: List<AppForegroundSpan>, hours: List<HourBucket>): List<AppBatteryEstimate> {
        val perHour = perHour(spans, hours.map { it.startMs })
        val percent = HashMap<String, Double>()
        val busiest = HashMap<String, Pair<Long, Double>>()
        for (hour in hours) {
            val apps = perHour[hour.startMs] ?: continue
            val total = apps.values.sum()
            if (total <= 0L || hour.drainedScreenOn <= 0) continue
            for ((pkg, ms) in apps) {
                val share = hour.drainedScreenOn * ms.toDouble() / total
                percent[pkg] = (percent[pkg] ?: 0.0) + share
                val best = busiest[pkg]
                if (best == null || share > best.second) busiest[pkg] = hour.startMs to share
            }
        }
        val foreground = HashMap<String, Long>()
        val window = hours.firstOrNull()?.startMs?.let { it to (hours.last().startMs + BatteryTimelineModel.HOUR_MS) }
        for (span in spans) {
            val ms = if (window == null) span.endMs - span.startMs
            else minOf(window.second, span.endMs) - maxOf(window.first, span.startMs)
            if (ms > 0) foreground[span.packageName] = (foreground[span.packageName] ?: 0L) + ms
        }
        return foreground.keys.map { pkg ->
            AppBatteryEstimate(pkg, foreground[pkg] ?: 0L, percent[pkg] ?: 0.0, busiest[pkg]?.first)
        }.sortedWith(
            compareByDescending<AppBatteryEstimate> { it.estimatedPercent }.thenByDescending { it.foregroundMs },
        )
    }

    /** The app most on screen in [hourStartMs], for the busiest-hours list. */
    fun topAppInHour(spans: List<AppForegroundSpan>, hourStartMs: Long): String? =
        perHour(spans, listOf(hourStartMs))[hourStartMs]?.maxByOrNull { it.value }?.key

    /** "4% est.", or "Under 1% est." for a small share. */
    fun estimateText(percent: Double): String =
        if (percent < 1.0) "Under 1% est." else "${percent.roundToInt()}% est."

    /** "1 h 12 min on screen", "45 min on screen", "Under 1 min on screen". */
    fun screenTimeText(ms: Long): String {
        val minutes = ms / 60_000L
        return if (minutes < 1L) "Under 1 min on screen" else "${BatteryDetailsModel.durationText(minutes)} on screen"
    }

    /**
     * Reads the lines DriveLift asks for from `dumpsys batterystats --checkin`: `pws` (summary, with
     * the battery size) and `pwi` (one per power user). Only app rows (`uid`) are kept, summed per
     * uid. Anything it cannot read is skipped.
     */
    fun parseCheckin(text: String): AndroidBatteryStats {
        var capacity: Double? = null
        val perUid = LinkedHashMap<Int, Double>()
        for (raw in text.lineSequence()) {
            val parts = raw.trim().split(',')
            if (parts.size < 5) continue
            when (parts[3]) {
                "pws" -> capacity = parts[4].toDoubleOrNull()?.takeIf { it > 0.0 } ?: capacity
                "pwi" -> {
                    if (parts.size < 6 || parts[4] != "uid") continue
                    val uid = parts[1].toIntOrNull() ?: continue
                    val mah = parts[5].toDoubleOrNull()?.takeIf { it > 0.0 && it.isFinite() } ?: continue
                    perUid[uid] = (perUid[uid] ?: 0.0) + mah
                }
            }
        }
        val apps = perUid.map { (uid, mah) -> AndroidAppPower(uid, mah) }.sortedByDescending { it.milliAmpHours }
        return AndroidBatteryStats(capacity, apps)
    }

    /** Uids below 10000 (per user) belong to Android itself, not to an installed app. */
    fun isSystemUid(uid: Int): Boolean = uid % PER_USER_RANGE < FIRST_APPLICATION_UID

    /** Names for system apps whose label Android may not share (Pixel 8 Pro report, 17 Dec 2026). */
    private val KNOWN_NAMES = mapOf(
        "com.google.android.apps.nexuslauncher" to "Pixel Launcher",
        "com.android.launcher3" to "Launcher",
        "com.android.systemui" to "System UI",
        "com.google.android.googlequicksearchbox" to "Google",
        "com.google.android.inputmethod.latin" to "Gboard",
        "com.android.settings" to "Settings",
    )

    /**
     * A readable name when Android gives no label: a known name, or the package's last part with a
     * capital, so "com.example.notes" reads "Notes" rather than the whole package.
     */
    fun fallbackLabel(packageName: String): String {
        KNOWN_NAMES[packageName]?.let { return it }
        val last = packageName.substringAfterLast('.').takeIf { it.isNotBlank() } ?: return packageName
        return last.replaceFirstChar { it.uppercase() }
    }

    private const val PER_USER_RANGE = 100_000
    private const val FIRST_APPLICATION_UID = 10_000
}

/** Reads app screen time from Android. Needs Usage access, which DriveLift's Cleaner already asks for. */
object AppUsageReader {
    fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = runCatching {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }.getOrDefault(AppOpsManager.MODE_DEFAULT)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun usageAccessIntent(context: Context): Intent =
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /** On-screen spans for [fromMs, toMs], or empty without Usage access. */
    fun spans(context: Context, fromMs: Long, toMs: Long): List<AppForegroundSpan> {
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return emptyList()
        val events = runCatching { manager.queryEvents(fromMs - AppBatteryModel.LOOKBACK_MS, toMs) }.getOrNull()
            ?: return emptyList()
        val list = ArrayList<AppUsageEvent>()
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            if (!events.getNextEvent(event)) break
            val kind = when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> AppUsageEvent.Kind.RESUMED
                UsageEvents.Event.ACTIVITY_PAUSED -> AppUsageEvent.Kind.PAUSED
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> AppUsageEvent.Kind.SCREEN_OFF
                else -> null
            } ?: continue
            list += AppUsageEvent(event.timeStamp, event.packageName.orEmpty(), event.className, kind)
        }
        return AppBatteryModel.spans(list, fromMs, toMs)
    }

    /** The app's name as the launcher shows it, or its package name. */
    @Suppress("DEPRECATION") // The flag-object overload needs Android 13; DriveLift runs from Android 11.
    fun label(context: Context, packageName: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
            // A label equal to the package means Android had no name to give.
            .takeIf { it.isNotBlank() && it != packageName } ?: AppBatteryModel.fallbackLabel(packageName)
    }.getOrDefault(AppBatteryModel.fallbackLabel(packageName))

    /** The name for an Android battery uid: its app's label, or "Android system". */
    fun labelForUid(context: Context, uid: Int): String {
        if (AppBatteryModel.isSystemUid(uid)) return "Android system"
        val packages = runCatching { context.packageManager.getPackagesForUid(uid) }.getOrNull()
        val first = packages?.firstOrNull() ?: return "App $uid"
        return label(context, first)
    }

    /** Estimates for the last day, from the level record and screen time. */
    fun estimates(
        context: Context,
        history: BatteryHistoryState,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): AppUsageSnapshot {
        val hours = BatteryTimelineModel.hourly(history.levels, nowMs, zone)
        val from = hours.first().startMs
        val spans = spans(context, from, nowMs)
        val estimates = AppBatteryModel.estimates(spans, hours)
        val labels = estimates.take(MAX_LABELS).associate { it.packageName to label(context, it.packageName) }
        val busiestHours = BatteryTimelineModel.busiestHours(hours).associate { hour ->
            hour.startMs to AppBatteryModel.topAppInHour(spans, hour.startMs)?.let { labels[it] ?: label(context, it) }
        }
        return AppUsageSnapshot(estimates.take(MAX_LABELS), labels, busiestHours)
    }

    private const val MAX_LABELS = 8
}

/** What the Battery screen shows about apps: estimates with names, and the main app in busy hours. */
data class AppUsageSnapshot(
    val estimates: List<AppBatteryEstimate>,
    val labels: Map<String, String>,
    /** Hour start to the app most on screen in that hour. */
    val busiestHourApps: Map<Long, String?>,
)
