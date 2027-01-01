package com.drivelift.app.feature.cockpit.overlay

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.SharedPreferences
import android.view.KeyEvent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.provider.Settings
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import com.drivelift.app.Graph
import com.drivelift.app.feature.cockpit.hardware.HomeCover
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidget
import com.drivelift.app.feature.volumebubble.VolumeBubblePrefs
import com.drivelift.app.feature.volumebubble.VolumeBubbleService
import com.drivelift.app.feature.volumebubble.VolumeBubbleWindow
import com.drivelift.app.feature.volumebubble.VolumeKeyHud
import com.drivelift.app.feature.volumebubble.VolumeKeyRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Whether the overlay service is really working. Android keeps listing a service as enabled in
 * Settings after it was suspended, for example following a crash, so the list alone is not proof.
 */
enum class AccessibilityHealth {
    /** Not enabled in Accessibility settings. */
    NOT_GRANTED,

    /** Enabled and connected: the overlay can be mounted. */
    CONNECTED,

    /** Enabled in Settings but not connected: it has to be switched off and on again. */
    NEEDS_REENABLE,
}

/**
 * Privacy-strict AccessibilityService whose sole purpose is mounting the Dynamic Island overlay
 * via `WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY` so touches clear Pixel SystemUI's
 * top status-bar touch dead zone. Subscribes to zero accessibility events. It reads window content only while Storage Cleaner's
 * one-tap clean runs, and only Android Settings' App info pages ([settingsScreen]).
 * When the owner turns on "Volume keys open DriveLift's sliders" it also asks for key events, and
 * acts only on the two volume keys; every other key passes straight through.
 */
class CockpitAccessibilityService :
    AccessibilityService(),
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
    private var volumeKeyHud: VolumeKeyHud? = null
    private var volumeKeysOn = false
    private var volumeBubble: VolumeBubbleWindow? = null
    private var edgeLightWindow: com.drivelift.app.feature.edgelight.EdgeLightWindow? = null
    private var volumeChangeReceiver: BroadcastReceiver? = null
    private val volumePrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == VolumeBubblePrefs.KEY_VOLUME_KEYS) applyVolumeKeys()
        if (key == VolumeBubblePrefs.KEY_ENABLED) applyVolumeBubble()
    }

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        controller = CockpitOverlayWindowController(
            serviceContext = this,
            lifecycleOwner = this,
            savedStateRegistryOwner = this,
            viewModelStoreOwner = this,
            windowType = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        )
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        connectedAtMs = System.currentTimeMillis()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        val cockpit = Graph.get(this).cockpit
        if (!telemetryAcquired) {
            telemetryAcquired = true
            cockpit.quickControlsController.start()
            cockpit.telemetryMonitor.acquire()
            cockpit.acquireSystemAlerts(this)
        }
        if (CockpitGlanceWidget.hasBoundWidgets(this)) {
            cockpit.telemetryMonitor.setWidgetBound(true)
        }
        cockpit.syncOverlayService()
        Graph.get(applicationContext).appLock.syncMonitoringMode()
        getSharedPreferences(VolumeBubblePrefs.PREFS, MODE_PRIVATE).registerOnSharedPreferenceChangeListener(volumePrefsListener)
        applyVolumeKeys()
        applyVolumeBubble()
        // The bubble moves here from its own service, and that service's notification goes.
        VolumeBubbleService.sync(applicationContext)
        serviceScope.launch {
            cockpit.prefsRepo.state.collect { prefs ->
                applyEnabledState(prefs.masterEnabled)
            }
        }
        val edgeWindow = edgeLightWindow
            ?: com.drivelift.app.feature.edgelight.EdgeLightWindow(
                context = this,
                windowType = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                controller = cockpit.edgeLightController,
            ).also {
                edgeLightWindow = it
                it.startScreenObserver()
            }
        serviceScope.launch {
            cockpit.edgeLightController.state.collect { edgeState ->
                edgeWindow.update(edgeState)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Observes foreground package transitions only; window content is read only by the cache clean.
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString()
            val keyboardPkg = HomeCover.keyboardPackage(
                Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD),
            )
            val realPkg = com.drivelift.app.feature.volumebubble.BubblePlacement.foregroundPackageOrNull(
                incoming = pkg,
                selfPackage = applicationContext.packageName,
                keyboardPackage = keyboardPkg,
            )
            if (realPkg != null) {
                lastForegroundPackage = realPkg
                volumeBubble?.onForegroundPackageChanged(realPkg)
            }
            val graph = Graph.get(applicationContext)
            graph.appLock.onForegroundWindowChanged(
                packageName = pkg,
                className = event.className?.toString(),
            )
            val monitor = graph.cockpit.telemetryMonitor
            monitor.setHomeCovered(
                HomeCover.after(
                    before = monitor.isHomeCovered,
                    packageName = pkg,
                    className = event.className?.toString(),
                    keyboardPackage = keyboardPkg,
                    isLauncher = graph.appLock::isLauncher,
                    // The window of a screen carries the name of its activity, and that of a floating bubble a view's.
                    isScreen = { app, name ->
                        runCatching { packageManager.getActivityInfo(ComponentName(app, name), 0) }.isSuccess
                    },
                ),
            )
        }
    }

    /**
     * Volume keys (owner request, 18 December 2026): with the setting on, the keys change media
     * volume and open DriveLift's volume panel. Calls, a ringing phone and the screen being off stay
     * Android's. Keys are only seen at all while the setting is on (see [applyVolumeKeys]).
     */
    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null || !volumeKeysOn) return false
        val hud = volumeKeyHud ?: VolumeKeyHud(this).also { volumeKeyHud = it }
        return runCatching { hud.onKeyEvent(event, enabled = true) }.getOrDefault(false)
    }

    /** Asks Android for key events only while the volume keys setting is on. */
    private fun applyVolumeKeys() {
        val on = VolumeBubblePrefs(this).volumeKeys
        volumeKeysOn = on
        if (!on) volumeKeyHud?.remove()
        runCatching {
            val info = serviceInfo ?: return@runCatching
            val wanted = if (on) {
                info.flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            } else {
                info.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS.inv()
            }
            if (wanted != info.flags) {
                info.flags = wanted
                serviceInfo = info
            }
        }
        // Owner report, 19 December 2026 on preview.90: the keys did not open DriveLift's slider.
        // Read back what Android granted, so the setting can say when the keys cannot arrive.
        keyFilterGranted = if (on) {
            runCatching {
                val info = serviceInfo
                info != null &&
                    (info.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS) != 0 &&
                    (info.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS) != 0
            }.getOrNull()
        } else {
            null
        }
        applyVolumeChangeFallback(on)
    }

    /**
     * While the setting is on, a media volume change opens DriveLift's volume panel too, for phones where
     * Android does not pass the keys on (see [VolumeKeyHud.onMediaVolumeChanged]).
     */
    private fun applyVolumeChangeFallback(on: Boolean) {
        if (!on) {
            volumeChangeReceiver?.let { runCatching { unregisterReceiver(it) } }
            volumeChangeReceiver = null
            return
        }
        if (volumeChangeReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val stream = intent?.getIntExtra(VolumeKeyRules.EXTRA_VOLUME_STREAM_TYPE, -1) ?: -1
                if (stream != VolumeKeyRules.STREAM || !volumeKeysOn) return
                val hud = volumeKeyHud ?: VolumeKeyHud(this@CockpitAccessibilityService).also { volumeKeyHud = it }
                runCatching { hud.onMediaVolumeChanged(enabled = true) }
            }
        }
        val filter = IntentFilter(VolumeKeyRules.VOLUME_CHANGED_ACTION)
        if (runCatching { ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_EXPORTED) }.isSuccess) {
            volumeChangeReceiver = receiver
        }
    }

    internal fun setVolumeBubbleForTest(window: VolumeBubbleWindow?) {
        volumeBubble = window
    }

    /**
     * Owner request, 19 December 2026: one DriveLift notification instead of two. While this
     * service runs it hosts the volume bubble as an accessibility overlay, which needs no
     * notification and does not bring Android's "displaying over other apps" notice.
     */
    private fun applyVolumeBubble() {
        if (activeInstance !== this) return
        if (VolumeBubblePrefs(this).enabled) {
            val window = volumeBubble
                ?: VolumeBubbleWindow(this, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY).also { volumeBubble = it }
            window.show()
        } else {
            volumeBubble?.remove()
            volumeBubble = null
        }
    }

    override fun onInterrupt() {
        // No speech or feedback stream owned by this overlay service.
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        controller?.updateMetrics()
        volumeBubble?.onConfigurationChanged()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardownActiveOverlay()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardownActiveOverlay()
        serviceScope.cancel()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        viewModelStore.clear()
        super.onDestroy()
    }

    private fun applyEnabledState(enabled: Boolean) {
        val windowController = controller ?: return
        val cockpit = Graph.get(this).cockpit
        if (enabled && cockpit.prefsRepo.isMasterEnabledMirrored()) {
            stopService(Intent(this, CockpitOverlayService::class.java))
            windowController.attachIfNeeded(serviceScope)
        } else {
            cockpit.coordinator.setExpanded(false)
            windowController.detach()
        }
    }

    private fun teardownActiveOverlay() {
        val wasActive = activeInstance === this
        if (wasActive) activeInstance = null
        volumeKeyHud?.remove()
        applyVolumeChangeFallback(false)
        keyFilterGranted = null
        volumeBubble?.remove()
        volumeBubble = null
        edgeLightWindow?.stopScreenObserver()
        edgeLightWindow?.remove()
        edgeLightWindow = null
        // The bubble goes back to the island's overlay service or its own service.
        if (wasActive) runCatching { VolumeBubbleService.sync(applicationContext) }
        runCatching {
            getSharedPreferences(VolumeBubblePrefs.PREFS, MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(volumePrefsListener)
        }
        controller?.detach()
        Graph.get(applicationContext).cockpit.let { cockpit ->
            if (telemetryAcquired) {
                telemetryAcquired = false
                // Without this service nobody tells when Home is back, so the widget goes on as before.
                cockpit.telemetryMonitor.setHomeCovered(false)
                cockpit.telemetryMonitor.release()
                cockpit.releaseSystemAlerts(this)
                cockpit.quickControlsController.stop()
            }
            if ((cockpit.prefsRepo.isMasterEnabledMirrored() || cockpit.edgeLightPrefs.state.value.masterEnabled) && cockpit.hasOverlayPermission()) {
                cockpit.syncOverlayService(cockpit.prefsRepo.isMasterEnabledMirrored())
            }
        }
        Graph.get(applicationContext).appLock.syncMonitoringMode()
    }

    companion object {
        @Volatile
        private var activeInstance: CockpitAccessibilityService? = null

        @Volatile
        internal var isRunningOverrideForTest: Boolean? = null

        @Volatile
        internal var globalActionRunnerForTest: ((Int) -> Boolean)? = null

        fun isRunning(): Boolean = isRunningOverrideForTest ?: (activeInstance != null)

        /** Performs an Android global action on the user's explicit side-panel Tools tap. */
        fun performGlobalToolAction(action: Int): Boolean {
            globalActionRunnerForTest?.let { return it(action) }
            val service = activeInstance ?: return false
            return runCatching { service.performGlobalAction(action) }.getOrDefault(false)
        }

        /**
         * Whether Android lets the running service see key events with the volume keys setting on:
         * null when the service is not running or the setting is off.
         */
        @Volatile
        var keyFilterGranted: Boolean? = null
            private set

        /** Last non-system foreground app package seen by accessibility events. */
        @Volatile
        var lastForegroundPackage: String? = null
            private set

        /** When Android last connected the service; 0 before it has. */
        @Volatile
        var connectedAtMs: Long = 0L
            private set

        /** True only while Android has bound the service (`onServiceConnected` ran, `onUnbind` did not). */
        val isConnected: Boolean get() = activeInstance != null

        fun health(grantedInSettings: Boolean, connected: Boolean): AccessibilityHealth = when {
            connected -> AccessibilityHealth.CONNECTED
            grantedInSettings -> AccessibilityHealth.NEEDS_REENABLE
            else -> AccessibilityHealth.NOT_GRANTED
        }

        fun health(context: Context): AccessibilityHealth =
            health(grantedInSettings = isServiceEnabled(context), connected = isConnected)

        fun isServiceEnabled(context: Context): Boolean {
            if (activeInstance != null) return true
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty()
            val expected = ComponentName(context, CockpitAccessibilityService::class.java).flattenToString()
            val shortName = ComponentName(context, CockpitAccessibilityService::class.java).flattenToShortString()
            return enabled.split(':').any { entry ->
                entry.equals(expected, ignoreCase = true) || entry.equals(shortName, ignoreCase = true)
            }
        }

        /**
         * Screen access for one-tap cache clearing (Storage Cleaner): reads Android Settings and
         * taps Storage & cache, then Clear cache. Null when the service is not running.
         */
        internal fun settingsScreen(context: Context): com.drivelift.app.feature.cleaner.cache.SettingsScreen? =
            activeInstance?.let { service ->
                com.drivelift.app.feature.cleaner.cache.AccessibilitySettingsScreen(
                    context = context.applicationContext,
                    root = { service.rootInActiveWindow },
                    startActivity = { service.startActivity(it) },
                )
            }

        /** Shows or takes away the volume bubble in the running service, after a settings change. */
        fun syncVolumeBubble() {
            activeInstance?.let { instance ->
                instance.serviceScope.launch { instance.applyVolumeBubble() }
            }
        }

        fun syncActiveOverlay(enabled: Boolean) {
            activeInstance?.let { instance ->
                instance.serviceScope.launch {
                    instance.applyEnabledState(enabled)
                }
            }
        }
    }
}
