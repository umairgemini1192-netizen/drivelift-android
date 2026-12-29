package com.drivelift.app.feature.cockpit.overlay

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import com.drivelift.app.Graph
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidget
import com.drivelift.app.feature.volumebubble.BubbleHost
import com.drivelift.app.feature.volumebubble.VolumeBubbleService
import com.drivelift.app.feature.volumebubble.VolumeBubbleWindow
import com.drivelift.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Fallback system-wide Foreground Service (`specialUse`) attaching a Compose Dynamic Island
 * [androidx.compose.ui.platform.ComposeView] to [WindowManager] (`TYPE_APPLICATION_OVERLAY`) when
 * [CockpitAccessibilityService] is not enabled. Respects persisted `masterEnabled` across restarts
 * so turning the Dynamic Island OFF prevents re-mounting on notifications or screen unlock.
 */
class CockpitOverlayService :
    Service(),
    LifecycleOwner,
    SavedStateRegistryOwner,
    ViewModelStoreOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    override val viewModelStore = ViewModelStore()

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controller: CockpitOverlayWindowController? = null
    private var telemetryAcquired = false
    private var volumeBubble: VolumeBubbleWindow? = null
    private var edgeLightWindow: com.drivelift.app.feature.edgelight.EdgeLightWindow? = null
    internal var startForegroundOverrideForTest: ((Notification) -> Unit)? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        ensureChannel()
        controller = CockpitOverlayWindowController(
            serviceContext = this,
            lifecycleOwner = this,
            savedStateRegistryOwner = this,
            viewModelStoreOwner = this,
            windowType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        ).also { it.updateMetrics() }

        val cockpit = Graph.get(this).cockpit
        serviceScope.launch {
            kotlinx.coroutines.flow.combine(
                cockpit.prefsRepo.state,
                cockpit.edgeLightPrefs.state,
            ) { prefs, edge -> prefs to edge }.collect { (prefs, edge) ->
                val islandOn = prefs.masterEnabled && cockpit.prefsRepo.isMasterEnabledMirrored()
                if (!shouldMountFallbackOverlay(
                        masterEnabled = islandOn,
                        hasOverlayPermission = Settings.canDrawOverlays(this@CockpitOverlayService),
                        accessibilityOverlayActive = CockpitAccessibilityService.isRunning(),
                        edgeLightEnabled = edge.masterEnabled,
                    )
                ) {
                    stopOverlayAndSelf()
                } else if (!islandOn) {
                    controller?.detach()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val cockpit = Graph.get(this).cockpit
        val islandOn = cockpit.prefsRepo.isMasterEnabledMirrored()
        if (intent?.action == ACTION_STOP ||
            !shouldMountFallbackOverlay(
                masterEnabled = islandOn,
                hasOverlayPermission = Settings.canDrawOverlays(this),
                accessibilityOverlayActive = CockpitAccessibilityService.isRunning() ||
                    CockpitAccessibilityService.isServiceEnabled(this),
                edgeLightEnabled = cockpit.edgeLightPrefs.state.value.masterEnabled,
            )
        ) {
            stopOverlayAndSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification()
        val foregroundStarted = try {
            val testOverride = startForegroundOverrideForTest
            if (testOverride != null) {
                testOverride(notification)
            } else if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (_: SecurityException) {
            false
        } catch (denied: RuntimeException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                denied is ForegroundServiceStartNotAllowedException
            ) {
                false
            } else {
                throw denied
            }
        }
        if (!foregroundStarted) {
            releaseTelemetryIfAcquired()
            stopOverlayAndSelf()
            return START_NOT_STICKY
        }

        if (!lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        if (!telemetryAcquired) {
            telemetryAcquired = true
            cockpit.quickControlsController.start()
            cockpit.telemetryMonitor.acquire()
            cockpit.acquireSystemAlerts(this)
        }
        if (CockpitGlanceWidget.hasBoundWidgets(this)) {
            cockpit.telemetryMonitor.setWidgetBound(true)
        }
        if (islandOn) {
            controller?.attachIfNeeded(serviceScope)
        } else {
            controller?.detach()
        }
        val edgeWindow = edgeLightWindow
            ?: com.drivelift.app.feature.edgelight.EdgeLightWindow(
                context = this,
                windowType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                controller = cockpit.edgeLightController,
            ).also {
                edgeLightWindow = it
                it.startScreenObserver()
                serviceScope.launch {
                    cockpit.edgeLightController.state.collect { edgeState ->
                        edgeLightWindow?.update(edgeState)
                    }
                }
            }
        edgeWindow.update(cockpit.edgeLightController.state.value)
        activeInstance = this
        applyVolumeBubble()
        // The bubble moves here from its own service, and that service's notification goes.
        VolumeBubbleService.sync(applicationContext)
        return START_STICKY
    }

    /**
     * Owner request, 19 December 2026: one DriveLift notification instead of two. While this
     * service runs and the accessibility service does not, it hosts the volume bubble, and its own
     * notification carries the bubble's "Volume panel" and "Turn off" buttons.
     */
    private fun applyVolumeBubble() {
        if (activeInstance !== this) return
        val wanted = VolumeBubbleService.hostNow(this) == BubbleHost.ISLAND_OVERLAY
        val wasShown = volumeBubble?.isShown == true
        if (wanted) {
            val window = volumeBubble
                ?: VolumeBubbleWindow(this, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY).also { volumeBubble = it }
            window.show()
        } else {
            volumeBubble?.remove()
            volumeBubble = null
        }
        if ((volumeBubble?.isShown == true) != wasShown) {
            runCatching { getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification()) }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        controller?.updateMetrics()
        volumeBubble?.onConfigurationChanged()
    }

    private fun releaseTelemetryIfAcquired() {
        if (!telemetryAcquired) return
        telemetryAcquired = false
        runCatching {
            val cockpit = Graph.get(this).cockpit
            cockpit.telemetryMonitor.release()
            cockpit.releaseSystemAlerts(this)
            cockpit.quickControlsController.stop()
        }
    }

    override fun onDestroy() {
        releaseVolumeBubble()
        releaseTelemetryIfAcquired()
        controller?.detach()
        serviceScope.cancel()
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        viewModelStore.clear()
        super.onDestroy()
    }

    /** Takes the bubble away; its own service or the accessibility service hosts it from now on. */
    private fun releaseVolumeBubble() {
        val wasActive = activeInstance === this
        if (wasActive) activeInstance = null
        volumeBubble?.remove()
        volumeBubble = null
        edgeLightWindow?.stopScreenObserver()
        edgeLightWindow?.remove()
        edgeLightWindow = null
        if (wasActive) runCatching { VolumeBubbleService.sync(applicationContext) }
    }

    private fun stopOverlayAndSelf() {
        releaseVolumeBubble()
        runCatching { Graph.get(this).cockpit.coordinator.setExpanded(false) }
        controller?.detach()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "DriveLift Cockpit Overlay",
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = "Keeps the system-wide Dynamic Island overlay active."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            31,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(EXTRA_OPEN_COCKPIT, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(com.drivelift.app.R.drawable.ic_cockpit_tile)
            .setContentTitle("DriveLift Cockpit active")
            .setContentText("Tap to configure Dynamic Island and pinned apps")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openIntent)
        if (volumeBubble?.isShown == true) {
            builder.setContentText("Island and volume bubble are on")
                .addAction(0, "Volume panel", VolumeBubbleService.panelIntent(this))
                .addAction(0, "Turn off bubble", VolumeBubbleService.stopIntent(this))
        }
        return builder.build()
    }

    companion object {
        private const val CHANNEL_ID = "cockpit_overlay"
        private const val NOTIFICATION_ID = 3001
        const val EXTRA_OPEN_COCKPIT = "open_cockpit"

        /** With [EXTRA_OPEN_COCKPIT]: open the Battery screen inside Cockpit Hub. */
        const val EXTRA_OPEN_BATTERY = "open_battery"

        /** Opens DriveLift on the Battery screen, from the island's charging card. */
        fun batteryDetailsIntent(context: android.content.Context): android.content.Intent =
            android.content.Intent(context, com.drivelift.app.ui.MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_OPEN_COCKPIT, true)
                .putExtra(EXTRA_OPEN_BATTERY, true)

        /** Opens DriveLift's Auto Mode screen, whose one-time setup lets the island switch Private DNS. */
        const val EXTRA_OPEN_AUTO_MODE = "open_auto_mode"

        fun autoModeIntent(context: android.content.Context): android.content.Intent =
            android.content.Intent(context, com.drivelift.app.ui.MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_OPEN_AUTO_MODE, true)
        @Volatile
        private var activeInstance: CockpitOverlayService? = null

        /** True while this service runs in the foreground with the island attached. */
        fun isRunning(): Boolean = activeInstance != null

        /** Shows or takes away the volume bubble in the running service, after a settings change. */
        fun syncVolumeBubble() {
            activeInstance?.let { instance ->
                instance.serviceScope.launch { instance.applyVolumeBubble() }
            }
        }

        const val ACTION_START = "com.drivelift.app.action.COCKPIT_START"
        const val ACTION_STOP = "com.drivelift.app.action.COCKPIT_STOP"

        /**
         * Returns true only when `masterEnabled` is on, standard overlay permission is granted,
         * and the preferred `TYPE_ACCESSIBILITY_OVERLAY` service does not already own the overlay.
         */
        fun shouldMountFallbackOverlay(
            masterEnabled: Boolean,
            hasOverlayPermission: Boolean,
            accessibilityOverlayActive: Boolean,
            edgeLightEnabled: Boolean = false,
        ): Boolean = (masterEnabled || edgeLightEnabled) && hasOverlayPermission && !accessibilityOverlayActive
    }
}
