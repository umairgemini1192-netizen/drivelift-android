package com.drivelift.app.feature.sidepanel

import android.app.usage.UsageStatsManager
import android.content.Context
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import com.drivelift.app.feature.cockpit.hardware.AppUsageReader

/**
 * Reads recently used apps from Usage Access if DriveLift already holds it.
 * Never requests permission: when absent, returns an empty list so the Recent row hides.
 */
object SidePanelRecentApps {
    private const val LOOKBACK_MS = 24L * 60L * 60L * 1000L

    fun load(context: Context, launchable: List<PinnedAppInfo>, limit: Int = 4): List<PinnedAppInfo> {
        if (!AppUsageReader.hasUsageAccess(context)) return emptyList()
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return emptyList()
        val now = System.currentTimeMillis()
        val stats = runCatching {
            manager.queryUsageStats(UsageStatsManager.INTERVAL_BEST, now - LOOKBACK_MS, now)
        }.getOrNull().orEmpty()
        if (stats.isEmpty()) return emptyList()

        val byPkg = launchable.associateBy { it.packageName }
        val latest = LinkedHashMap<String, Long>()
        for (stat in stats) {
            val pkg = stat.packageName ?: continue
            if (pkg == context.packageName || pkg !in byPkg) continue
            val prev = latest[pkg] ?: 0L
            if (stat.lastTimeUsed > prev) latest[pkg] = stat.lastTimeUsed
        }
        return latest.entries
            .filter { it.value > 0L }
            .sortedByDescending { it.value }
            .take(limit)
            .mapNotNull { byPkg[it.key] }
    }
}
