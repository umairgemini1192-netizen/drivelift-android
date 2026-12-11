package com.drivelift.app.feature.cockpit.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.drivelift.app.Graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Arms the Cockpit widget telemetry monitor and Dynamic Island overlay after a device reboot
 * when at least one Cockpit widget is placed or the Dynamic Island is enabled.
 *
 * When the screen is off at boot, `setWidgetBound(true)` only registers the `ACTION_SCREEN_ON` /
 * `ACTION_USER_PRESENT` receivers and network callback without starting any ticker or pushing
 * updates; the first screen-on wakes telemetry. `syncOverlayService(true)` handles
 * `ForegroundServiceStartNotAllowedException` via `runCatching`, matching `CockpitOverlayService`.
 */
class CockpitBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val appContext = context.applicationContext ?: context
        val hasWidgets = CockpitGlanceWidget.hasBoundWidgets(appContext)
        val cockpit = runCatching { Graph.get(appContext).cockpit }.getOrNull() ?: return
        val islandEnabled = cockpit.prefsRepo.isMasterEnabledMirrored()
        if (!hasWidgets && !islandEnabled) return

        if (hasWidgets) {
            cockpit.telemetryMonitor.setWidgetBound(true)
            val interactive = runCatching {
                appContext.getSystemService(PowerManager::class.java)?.isInteractive == true
            }.getOrDefault(false)
            if (interactive) {
                val pendingResult = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
                    try {
                        CockpitGlanceWidget.updateAllWidgets(appContext)
                    } finally {
                        pendingResult?.finish()
                    }
                }
            }
        }

        if (islandEnabled) {
            cockpit.syncOverlayService(true)
        }
    }
}
