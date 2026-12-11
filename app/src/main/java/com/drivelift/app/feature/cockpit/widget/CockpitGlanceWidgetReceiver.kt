package com.drivelift.app.feature.cockpit.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.drivelift.app.Graph

/**
 * Direct `AppWidgetProvider` for the DriveLift Cockpit Master Widget (retaining the manifest
 * receiver class name so existing home-screen widgets upgrade cleanly without re-pinning).
 *
 * Button taps go to the non-exported [CockpitWidgetActionReceiver] through explicit, immutable
 * `PendingIntent`s; this provider handles only the launcher's widget lifecycle broadcasts.
 */
class CockpitGlanceWidgetReceiver : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        runCatching { Graph.get(context).cockpit.telemetryMonitor.setWidgetBound(true) }
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        runCatching { Graph.get(context).cockpit.telemetryMonitor.setWidgetBound(false) }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        if (appWidgetIds.isNotEmpty()) {
            runCatching { Graph.get(context).cockpit.telemetryMonitor.setWidgetBound(true) }
        }
        for (appWidgetId in appWidgetIds) {
            CockpitGlanceWidget.updateWidget(
                context = context,
                appWidgetId = appWidgetId,
                manager = appWidgetManager,
            )
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle?,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        CockpitGlanceWidget.updateWidget(
            context = context,
            appWidgetId = appWidgetId,
            manager = appWidgetManager,
        )
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        for (appWidgetId in appWidgetIds) {
            CockpitGlanceWidget.clearWidgetState(context, appWidgetId)
        }
        if (!CockpitGlanceWidget.hasBoundWidgets(context)) {
            runCatching { Graph.get(context).cockpit.telemetryMonitor.setWidgetBound(false) }
        }
    }

    /**
     * The provider is exported so the launcher can send it widget updates. It ignores DriveLift's
     * own button actions, which only the non-exported [CockpitWidgetActionReceiver] accepts, so
     * another app cannot toggle the torch, Drop or the island by broadcasting to it.
     */
    override fun onReceive(context: Context, intent: Intent) {
        if (CockpitWidgetActions.isButtonAction(intent.action)) return
        super.onReceive(context, intent)
    }
}
