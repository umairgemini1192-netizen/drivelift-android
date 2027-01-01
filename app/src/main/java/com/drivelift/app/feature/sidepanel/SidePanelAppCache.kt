package com.drivelift.app.feature.sidepanel

import android.content.Context
import com.drivelift.app.Graph
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * In-memory cache of installed and recent apps for the side panel so opening never blocks the
 * main thread on PackageManager or UsageStatsManager queries.
 */
object SidePanelAppCache {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var allApps: List<PinnedAppInfo> = emptyList()
        private set

    @Volatile
    var recentApps: List<PinnedAppInfo> = emptyList()
        private set

    @Volatile
    private var warming = false

    fun warmAsync(context: Context) {
        if (warming) return
        val app = context.applicationContext
        warming = true
        scope.launch {
            try {
                refresh(app)
            } finally {
                warming = false
            }
        }
    }

    fun refresh(context: Context): Pair<List<PinnedAppInfo>, List<PinnedAppInfo>> {
        val app = context.applicationContext
        val repo = Graph.get(app).cockpit.pinnedAppsRepo
        val loadedAll = repo.listLaunchableApps(excludeSelf = false)
        val loadedRecent = SidePanelRecentApps.load(app, loadedAll)
        allApps = loadedAll
        recentApps = loadedRecent
        return loadedAll to loadedRecent
    }
}
