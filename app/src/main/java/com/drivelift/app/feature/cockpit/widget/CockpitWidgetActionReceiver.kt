package com.drivelift.app.feature.cockpit.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.drivelift.app.Graph
import com.drivelift.app.feature.cockpit.hardware.CockpitHaptics
import com.drivelift.app.feature.cockpit.overlay.CockpitOverlayService
import com.drivelift.app.feature.desktopdrop.model.ServerStatus
import com.drivelift.app.ui.MainActivity
import com.drivelift.app.ui.Tokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Handles the Cockpit widget's buttons (torch, Drop, island, dock paging, app launch, refresh,
 * and play, pause and skip for what is playing).
 * It is declared non-exported, so only DriveLift's own explicit, immutable `PendingIntent`s reach
 * it. Each tap runs under `goAsync()` with an [Tokens.Cockpit.WIDGET_ACTION_TIMEOUT_MS] limit and
 * always finishes the broadcast; a failing action is caught and never crashes the app.
 */
class CockpitWidgetActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (!CockpitWidgetActions.isButtonAction(intent.action)) return
        val pendingResult = goAsync()
        if (pendingResult == null) {
            // Called directly (not by the system): handle in place.
            handleSafely(context, intent)
            return
        }
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
            try {
                withTimeoutOrNull(Tokens.Cockpit.WIDGET_ACTION_TIMEOUT_MS) { handleSafely(context, intent) }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun handleSafely(context: Context, intent: Intent) {
        runCatching { handle(context, intent) }
    }

    private fun handle(context: Context, intent: Intent) {
        val action = intent.action
        val appWidgetId = intent.getIntExtra(
            CockpitWidgetActions.EXTRA_APP_WIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        )
        // Only a widget in sight can be tapped, so Home is in front whatever Android's window events said.
        runCatching { Graph.get(context).cockpit.telemetryMonitor.setHomeCovered(false) }
        when (action) {
            CockpitWidgetActions.ACTION_OPEN_CLOCK,
            CockpitWidgetActions.ACTION_OPEN_ALARM,
            -> {
                CockpitHaptics.performClick(context)
                CockpitGlanceWidget.launchGoogleClockAlarms(context)
            }

            CockpitWidgetActions.ACTION_MEDIA_PREVIOUS,
            CockpitWidgetActions.ACTION_MEDIA_PLAY_PAUSE,
            CockpitWidgetActions.ACTION_MEDIA_NEXT,
            -> {
                CockpitHaptics.performClick(context)
                val command = when (action) {
                    CockpitWidgetActions.ACTION_MEDIA_PREVIOUS -> CockpitWidgetExtras.MediaCommand.PREVIOUS
                    CockpitWidgetActions.ACTION_MEDIA_NEXT -> CockpitWidgetExtras.MediaCommand.NEXT
                    else -> CockpitWidgetExtras.MediaCommand.PLAY_PAUSE
                }
                CockpitWidgetExtras.sendMedia(context, command)
                CockpitWidgetExtras.onMediaNotificationChanged(context)
            }

            CockpitWidgetActions.ACTION_OPEN_DRIVELIFT -> {
                CockpitHaptics.performClick(context)
                openCockpitHub(context)
            }

            CockpitWidgetActions.ACTION_TOGGLE_DROP -> {
                CockpitHaptics.performClick(context)
                handleToggleDrop(context)
                refreshTarget(context, appWidgetId)
            }

            CockpitWidgetActions.ACTION_TOGGLE_TORCH -> {
                CockpitHaptics.performClick(context)
                handleToggleTorch(context)
                refreshTarget(context, appWidgetId)
            }

            CockpitWidgetActions.ACTION_TOGGLE_ISLAND -> {
                CockpitHaptics.performClick(context)
                handleToggleIsland(context)
                refreshTarget(context, appWidgetId)
            }

            CockpitWidgetActions.ACTION_PINNED_PREV -> {
                CockpitHaptics.performClick(context)
                handlePageStep(context, appWidgetId, delta = -1)
            }

            CockpitWidgetActions.ACTION_PINNED_NEXT -> {
                CockpitHaptics.performClick(context)
                handlePageStep(context, appWidgetId, delta = +1)
            }

            CockpitWidgetActions.ACTION_LAUNCH_APP -> {
                CockpitHaptics.performClick(context)
                val pkg = intent.getStringExtra(CockpitWidgetActions.EXTRA_PACKAGE_NAME)
                if (!pkg.isNullOrBlank()) {
                    Graph.get(context).cockpit.pinnedAppsRepo.launchApp(pkg)
                }
            }

            CockpitWidgetActions.ACTION_REFRESH_TELEMETRY -> {
                CockpitHaptics.performClick(context)
                val cockpit = Graph.get(context).cockpit
                cockpit.telemetryMonitor.setWidgetBound(true)
                cockpit.syncOverlayService()
                CockpitGlanceWidget.invalidateTodayMobileDataCache()
                cockpit.telemetryMonitor.evaluateNow(batteryIntent = null, pushWidget = false)
                refreshTarget(context, appWidgetId)
            }

            else -> Unit
        }
    }

    private fun handleToggleDrop(context: Context) {
        val graph = Graph.get(context)
        val controller = graph.desktopDrop.controller
        val snap = controller.snapshot.value
        val status = snap.status
        if (status == ServerStatus.RUNNING || status == ServerStatus.STARTING) {
            controller.stopServer("Stopped from Cockpit widget")
            CockpitGlanceWidget.showBriefWidgetToast(context, "Desktop Drop stopped")
        } else if (!CockpitGlanceWidget.isDropToggleAvailable(
                context = context,
                telemetry = graph.cockpit.telemetryAdapter.summary.value,
                mode = snap.mode,
            )
        ) {
            CockpitGlanceWidget.showBriefWidgetToast(context, "Connect to Wi-Fi or use Hotspot in Drop")
        } else {
            controller.startServer()
            CockpitGlanceWidget.showBriefWidgetToast(context, "Desktop Drop starting")
        }
    }

    private fun handleToggleTorch(context: Context) {
        val torchController = Graph.get(context).cockpit.torchController
        val torchState = torchController.state.value
        if (!torchState.available) {
            CockpitGlanceWidget.showBriefWidgetToast(
                context,
                if (torchState.cameraInUse) "Torch unavailable while camera is in use" else "No flashlight detected",
            )
        } else {
            torchController.toggleTorch()
            val nextOn = torchController.state.value.isOn
            CockpitGlanceWidget.showBriefWidgetToast(context, if (nextOn) "Torch on" else "Torch off")
        }
    }

    private fun handleToggleIsland(context: Context) {
        val cockpit = Graph.get(context).cockpit
        val current = cockpit.prefsRepo.isMasterEnabledMirrored()
        if (!cockpit.setDynamicIslandEnabled(!current)) {
            CockpitGlanceWidget.showBriefWidgetToast(context, "Grant overlay permission in Cockpit Hub")
            openCockpitHub(context)
        } else {
            CockpitGlanceWidget.showBriefWidgetToast(
                context,
                if (!current) "Dynamic Island on" else "Dynamic Island off",
            )
        }
    }

    private fun handlePageStep(context: Context, appWidgetId: Int, delta: Int) {
        val total = CockpitGlanceWidget.resolveDockApps(context).size
        val count = CockpitWidgetModel.pageCount(total)
        val current = CockpitGlanceWidget.readSavedPage(context, appWidgetId)
        val nextPage = CockpitWidgetModel.wrapPage(current + delta, count)
        CockpitGlanceWidget.savePage(context, appWidgetId, nextPage)
        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            CockpitGlanceWidget.updateWidget(
                context = context,
                appWidgetId = appWidgetId,
                overridePageIndex = nextPage,
            )
        } else {
            CockpitGlanceWidget.updateAllWidgets(context)
        }
    }

    private fun refreshTarget(context: Context, appWidgetId: Int) {
        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            CockpitGlanceWidget.updateWidget(context = context, appWidgetId = appWidgetId)
        }
        CockpitGlanceWidget.updateAllWidgets(context)
    }

    private fun openCockpitHub(context: Context) {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(CockpitOverlayService.EXTRA_OPEN_COCKPIT, true)
        runCatching { context.startActivity(intent) }
    }
}
