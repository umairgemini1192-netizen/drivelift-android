package com.drivelift.app.feature.cockpit.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.drivelift.app.Graph
import com.drivelift.app.feature.volumebubble.VolumeBubbleService

/**
 * Arms the Cockpit widget telemetry monitor and Dynamic Island overlay after a device reboot or an
 * app update (MY_PACKAGE_REPLACED) when at least one Cockpit widget is placed or the Dynamic
 * Island is enabled. An app update also redraws placed widgets so they show the new build.
 *
 * When the screen is off at boot, `setWidgetBound(true)` only registers the `ACTION_SCREEN_ON` /
 * `ACTION_USER_PRESENT` receivers and network callback without starting any ticker or pushing
 * updates; the first screen-on wakes telemetry. `syncOverlayService(true)` handles
 * `ForegroundServiceStartNotAllowedException` via `runCatching`, matching `CockpitOverlayService`.
 */
class CockpitBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val appContext = context.applicationContext ?: context
        // Owner report, 19 December 2026: after installing a new build the volume bubble stayed
        // gone until DriveLift was opened. An update or a restart stops its service, so it is put
        // back here (in Cockpit's accessibility service when that runs, else in its own service).
        runCatching { VolumeBubbleService.sync(appContext) }
        val hasWidgets = CockpitGlanceWidget.hasBoundWidgets(appContext)
        val cockpit = runCatching { Graph.get(appContext).cockpit }.getOrNull() ?: return
        val islandEnabled = cockpit.prefsRepo.isMasterEnabledMirrored()
        if (!hasWidgets && !islandEnabled) return

        if (hasWidgets) {
            cockpit.telemetryMonitor.setWidgetBound(true)
            val interactive = runCatching {
                appContext.getSystemService(PowerManager::class.java)?.isInteractive == true
            }.getOrDefault(false)
            // After an app update the widget keeps the old build's views until something redraws
            // it, so an update always redraws; after a boot only an awake screen does.
            if (interactive || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                runCockpitReceiverWork { CockpitGlanceWidget.updateAllWidgets(appContext) }
            }
        }

        if (islandEnabled) {
            cockpit.syncOverlayService(true)
        }
    }
}
