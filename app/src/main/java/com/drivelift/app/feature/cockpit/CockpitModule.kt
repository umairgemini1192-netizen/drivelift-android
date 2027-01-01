package com.drivelift.app.feature.cockpit

import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsReader
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryStore
import com.drivelift.app.ui.Tokens
import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.drivelift.app.Graph
import com.drivelift.app.feature.cockpit.activities.CallState
import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.feature.cockpit.activities.CockpitStateCoordinator
import com.drivelift.app.feature.cockpit.alerts.AndroidTorchHardwareAdapter
import com.drivelift.app.feature.cockpit.alerts.CockpitDriveLiftAlertBridge
import com.drivelift.app.feature.cockpit.alerts.CockpitFlashPattern
import com.drivelift.app.feature.cockpit.alerts.CockpitLedFlashAlertController
import com.drivelift.app.feature.cockpit.alerts.CockpitSystemAlert
import com.drivelift.app.feature.cockpit.alerts.CockpitSystemAlertsMonitor
import com.drivelift.app.feature.cockpit.data.CockpitPreferencesRepository
import com.drivelift.app.feature.cockpit.data.PinnedAppsRepository
import com.drivelift.app.feature.cockpit.hardware.AndroidTorchHardwareBackend
import com.drivelift.app.feature.cockpit.hardware.CockpitQuickControlsController
import com.drivelift.app.feature.cockpit.hardware.CockpitTelemetryMonitor
import com.drivelift.app.feature.cockpit.hardware.CockpitTorchController
import com.drivelift.app.feature.cockpit.notifications.CockpitMediaIsland
import com.drivelift.app.feature.cockpit.notifications.CockpitCallActionsController
import com.drivelift.app.feature.cockpit.notifications.CockpitNotificationListener
import com.drivelift.app.feature.cockpit.notifications.DriveLiftTelemetryAdapter
import com.drivelift.app.feature.cockpit.overlay.CockpitAccessibilityService
import com.drivelift.app.feature.cockpit.overlay.CockpitOverlayService
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Self-contained Cockpit module wiring preferences, pinned launcher apps, 2-slot live activity
 * coordinator, read-only DriveLift telemetry, hardware flashlight, overlay services, and widget sync.
 */
class CockpitModule(
    private val app: Application,
    private val graph: Graph,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val prefsRepo: CockpitPreferencesRepository by lazy {
        CockpitPreferencesRepository(app)
    }

    val pinnedAppsRepo: PinnedAppsRepository by lazy {
        PinnedAppsRepository(app)
    }

    val coordinator: CockpitStateCoordinator by lazy {
        CockpitStateCoordinator(scope = scope).also { coord ->
            scope.launch {
                prefsRepo.state.collect { prefs ->
                    coord.applyPrefs(prefs)
                }
            }
        }
    }

    val callActionsController: CockpitCallActionsController by lazy {
        CockpitCallActionsController(app)
    }

    val torchController: CockpitTorchController by lazy {
        CockpitTorchController(AndroidTorchHardwareBackend(app))
    }

    private val quickControlsLazy = lazy {
        CockpitQuickControlsController(
            context = app,
            clock = graph.clock,
            onDefaultNetworkChanged = { caps ->
                telemetryMonitor.onDefaultNetworkCapabilitiesChanged(caps)
            },
        )
    }
    val quickControlsController: CockpitQuickControlsController by quickControlsLazy

    /** The name of the Wi-Fi if the island has looked it up. It is never looked up for this. */
    internal fun wifiNameIfKnown(): String? =
        if (quickControlsLazy.isInitialized()) quickControlsController.state.value.wifi.ssid.takeIf { it.isNotBlank() } else null

    private val telemetryMonitorLazy = lazy {
        CockpitTelemetryMonitor(
            context = app,
            wifiSsidReader = ::wifiNameIfKnown,
        ).also { monitor ->
            startWidgetStateObservers(monitor)
        }
    }
    val telemetryMonitor: CockpitTelemetryMonitor by telemetryMonitorLazy

    private fun startWidgetStateObservers(monitor: CockpitTelemetryMonitor) {
        scope.launch {
            torchController.state
                .map { (it.isOn && it.available) to it.available }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    if (CockpitGlanceWidget.hasBoundWidgets(app)) {
                        monitor.notifyDiscreteEvent(reason = "torch", fullRefresh = true)
                    }
                }
        }
        scope.launch {
            prefsRepo.state
                .map { it.masterEnabled to it.pinnedPackages }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    if (CockpitGlanceWidget.hasBoundWidgets(app)) {
                        monitor.notifyDiscreteEvent(reason = "prefs", fullRefresh = true)
                    }
                }
        }
        scope.launch {
            graph.desktopDrop.controller.snapshot
                .map { Triple(it.status, it.mode, it.bindIp) }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    if (CockpitGlanceWidget.hasBoundWidgets(app)) {
                        monitor.notifyDiscreteEvent(reason = "drop", fullRefresh = true)
                    }
                }
        }
        scope.launch {
            monitor.network
                .map { it.kind }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    refreshLiveBattery(force = true)
                    if (CockpitGlanceWidget.hasBoundWidgets(app)) {
                        monitor.notifyDiscreteEvent(reason = "network_kind_full", fullRefresh = true)
                    }
                }
        }
        scope.launch {
            quickControlsController.state
                .map { it.wifi.ssid }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    if (CockpitGlanceWidget.hasBoundWidgets(app)) {
                        monitor.notifyDiscreteEvent(reason = "wifi_ssid", fullRefresh = false)
                    }
                }
        }
    }

    /** Immediately pauses all Cockpit background polling loops when the screen turns off. */
    fun onScreenOff() {
        recordScreenChange(screenOn = false)
        if (telemetryMonitorLazy.isInitialized() && !telemetryMonitor.hasRegisteredScreenReceiver) {
            telemetryMonitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_OFF))
        }
        if (quickControlsLazy.isInitialized()) {
            quickControlsController.onScreenOff()
        }
        CockpitMediaIsland.onScreenOff()
    }

    /** Cleanly resumes active Cockpit polling loops when the screen wakes. */
    fun onScreenOn() {
        recordScreenChange(screenOn = true)
        if (telemetryMonitorLazy.isInitialized() && !telemetryMonitor.hasRegisteredScreenReceiver) {
            telemetryMonitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_ON))
        }
        if (quickControlsLazy.isInitialized()) {
            quickControlsController.onScreenOn()
        }
        CockpitMediaIsland.onScreenOn(app)
    }

    val transferBroadcaster: com.drivelift.app.feature.cockpit.notifications.LauncherTransferBroadcaster by lazy {
        com.drivelift.app.feature.cockpit.notifications.LauncherTransferBroadcaster(app)
    }

    val coolingHold: com.drivelift.app.feature.cockpit.launcher.CoolingHoldController by lazy {
        com.drivelift.app.feature.cockpit.launcher.CoolingHoldController(
            prefs = graph.prefs,
            brightness = com.drivelift.app.feature.cockpit.launcher.AndroidCoolingBrightnessPort(app),
            scheduler = com.drivelift.app.feature.cockpit.launcher.WorkManagerCoolingScheduler(app),
            setHeatHold = { active -> graph.transfers.setHeatHold(active) },
            hasUploadRunningOrWaiting = {
                telemetryAdapter.summary.value.queuedCount > 0 ||
                    telemetryAdapter.summary.value.uploadPhase != com.drivelift.app.transfer.LiveProgress.Phase.IDLE
            },
        )
    }

    val telemetryAdapter: DriveLiftTelemetryAdapter by lazy {
        graph.transfers.onResumeCooling = { coolingHold.restoreBrightnessIfUntouched() }
        DriveLiftTelemetryAdapter(
            desktopDropController = graph.desktopDrop.controller,
            transferDao = graph.db.transfers(),
            coordinator = coordinator,
            clock = graph.clock,
            onTransferProgress = transferBroadcaster::publish,
            paused = graph.prefs.paused,
            isWifiOnly = { graph.prefs.wifiOnly.value },
            heatHold = graph.prefs.heatHold,
            onQueueEmpty = { graph.transfers.clearMobileOnce() },
        )
    }

    /** Rear LED flash for a ringing call, an urgent alert and a finished transfer. Off until the user opts in. */
    val ledFlashController: CockpitLedFlashAlertController by lazy {
        CockpitLedFlashAlertController(
            adapter = AndroidTorchHardwareAdapter(app),
            isScreenOn = { app.getSystemService(PowerManager::class.java)?.isInteractive ?: true },
        )
    }

    val systemAlertsMonitor: CockpitSystemAlertsMonitor by lazy {
        CockpitSystemAlertsMonitor(
            context = app,
            scope = scope,
            flashController = ledFlashController,
            onBatteryBroadcast = { battery ->
                if (batteryRest.worthReading(battery, telemetryMonitor.isScreenOn.value)) refreshLiveBattery(force = true)
            },
        )
    }

    /**
     * Battery intelligence: a screen change starts a new stretch of the week's level record, so
     * drain with the screen on and off can be told apart.
     */
    private fun recordScreenChange(screenOn: Boolean) {
        scope.launch(Dispatchers.Default) {
            runCatching { refreshLiveBattery(force = true, screenOn = screenOn) }
        }
    }

    private val batteryRest = com.drivelift.app.feature.cockpit.hardware.ScreenOffRest()
    private val batteryReadLock = Any()
    @Volatile
    private var lastBatteryReadMs: Long = 0L
    private val _liveBatteryDetails = MutableStateFlow(BatteryDetails.Unknown)
    private val drainSmoother = com.drivelift.app.feature.cockpit.hardware.BatteryDrainSmoother()

    /** One shared battery reading consumed by Battery screen, Phone tile, Charger check, and island. */
    val liveBatteryDetails: StateFlow<BatteryDetails> = _liveBatteryDetails.asStateFlow()

    fun refreshLiveBattery(
        minIntervalMs: Long = Tokens.Cockpit.BATTERY_SHARED_MIN_INTERVAL_MS,
        force: Boolean = false,
        screenOn: Boolean? = null,
    ): BatteryDetails = synchronized(batteryReadLock) {
        val now = System.currentTimeMillis()
        if (!force && lastBatteryReadMs > 0L && now - lastBatteryReadMs < minIntervalMs) {
            return@synchronized _liveBatteryDetails.value
        }
        val read = runCatching { drainSmoother.apply(now, BatteryDetailsReader.read(app, includeHabitsContext = true)) }
            .getOrDefault(_liveBatteryDetails.value)
        lastBatteryReadMs = now
        com.drivelift.app.feature.cockpit.hardware.BatteryDetailsModel.estimatedCapacityMilliAmpHours(read)?.let {
            com.drivelift.app.feature.cockpit.hardware.BatteryHistoryModel.capacityHintMah = it
        }
        _liveBatteryDetails.value = read
        if (screenOn != null) {
            runCatching { batteryHistory.record(now, read, screenOn) }
        } else {
            runCatching { batteryHistory.record(now, read) }
        }
        runCatching {
            heatLog.record(now, read.temperatureTenthsC) { currentHeatEstimateInputs(read, now) }
        }
        runCatching { coolingHold.onTemperature(read.temperatureTenthsC) }
        read
    }

    /** Charges and recent drain kept on the phone for the island and the Battery screen. */
    val batteryHistory: BatteryHistoryStore by lazy { BatteryHistoryStore(app) }

    /** Recorded rises above 40.0 C, fed by existing island battery readings (no extra polling loop). */
    val heatLog: com.drivelift.app.feature.cockpit.hardware.BatteryHeatLogStore by lazy {
        com.drivelift.app.feature.cockpit.hardware.BatteryHeatLogStore(app)
    }

    /** Reads current non-ADB signals for the clearly labelled heat estimate and >40 C log. */
    fun currentHeatEstimateInputs(
        details: BatteryDetails,
        nowMs: Long = System.currentTimeMillis(),
    ): com.drivelift.app.feature.cockpit.hardware.HeatEstimateInputs {
        val openPkg = CockpitAccessibilityService.lastForegroundPackage
            ?: if (com.drivelift.app.feature.cockpit.hardware.AppUsageReader.hasUsageAccess(app)) {
                runCatching {
                    com.drivelift.app.feature.cockpit.hardware.AppUsageReader
                        .spans(app, nowMs - 15 * 60_000L, nowMs)
                        .lastOrNull { it.packageName != app.packageName }
                        ?.packageName
                }.getOrNull()
            } else {
                null
            }
        val openLabel = openPkg?.let {
            runCatching { com.drivelift.app.feature.cockpit.hardware.AppUsageReader.label(app, it) }.getOrNull()
                ?: com.drivelift.app.feature.cockpit.hardware.AppBatteryModel.fallbackLabel(it)
        }
        val brightnessPercent = runCatching {
            android.provider.Settings.System.getInt(
                app.contentResolver,
                android.provider.Settings.System.SCREEN_BRIGHTNESS,
            )
        }.getOrNull()?.let { (it * 100 / 255).coerceIn(0, 100) }
        val signal = runCatching {
            com.drivelift.app.feature.cockpit.hardware.CockpitSignalReader.read(app)
        }.getOrNull()
        val weakSignal = signal?.let { s ->
            when {
                s.mobile.state == com.drivelift.app.feature.cockpit.widget.MobileSignalState.NO_SERVICE ->
                    "No mobile signal"
                com.drivelift.app.feature.cockpit.widget.CockpitSignalModel.mobileQuality(s.mobile) ==
                    com.drivelift.app.feature.cockpit.widget.SignalQuality.WEAK ->
                    "Weak ${s.mobile.networkType ?: "mobile"} signal"
                com.drivelift.app.feature.cockpit.widget.CockpitSignalModel.wifiQuality(s.wifi) ==
                    com.drivelift.app.feature.cockpit.widget.SignalQuality.WEAK ->
                    "Weak Wi-Fi signal"
                else -> null
            }
        }
        val jobs = buildList {
            if (com.drivelift.app.transfer.LiveProgress.state.value.phase != com.drivelift.app.transfer.LiveProgress.Phase.IDLE) {
                add("Drive upload")
            }
            if (com.drivelift.app.feature.savelink.SaveProgress.state.value.id >= 0L) {
                add("Link download")
            }
            if (graph.desktopDrop.controller.isServerRunning.value) {
                add("Desktop Drop")
            }
            if (graph.editorExportManager.active.value != null) {
                add("Video export")
            }
            if (graph.cleanerAndSleep.sleepState.value.isSleepingBatch) {
                add("Sleep Mode")
            }
        }
        return com.drivelift.app.feature.cockpit.hardware.HeatEstimateInputs(
            battery = details,
            openAppPackage = openPkg,
            openAppLabel = openLabel,
            brightnessPercent = brightnessPercent,
            weakSignalDetail = weakSignal,
            activeDriveLiftJobs = jobs,
        )
    }

    /** The island's heat warning state, shared by the collapsed chip and the expanded banner. */
    val heatWarningTracker: com.drivelift.app.feature.cockpit.ui.HeatWarningTracker by lazy {
        com.drivelift.app.feature.cockpit.ui.HeatWarningTracker()
    }

    /** Edge Light settings and live state coordinator (reuses existing island battery and transfer flows). */
    val edgeLightPrefs: com.drivelift.app.feature.edgelight.EdgeLightPrefs by lazy {
        com.drivelift.app.feature.edgelight.EdgeLightPrefs(app)
    }

    val edgeLightController: com.drivelift.app.feature.edgelight.EdgeLightController by lazy {
        com.drivelift.app.feature.edgelight.EdgeLightController(
            context = app,
            prefs = edgeLightPrefs,
            batteryDetailsFlow = liveBatteryDetails,
            editorExportFlow = graph.editorExportManager.active,
        ).also { it.start() }
    }

    /** The system alert the island is showing, after the user's switch and call priority are applied. */
    val activeSystemAlert: StateFlow<CockpitSystemAlert?>
        get() = coordinator.activeSystemAlert

    private val alertsLock = Any()
    private val alertsHolders = LinkedHashSet<Any>()
    private val alertJobs = mutableListOf<Job>()

    /**
     * Starts the system alerts monitor with the first [holder], next to the telemetry monitor, and
     * stops it with the last. Acquiring twice with the same holder counts once. Alerts are mirrored
     * into the coordinator, the LED flash follows the user's switches, and Desktop Drop and transfer
     * events are forwarded as read-only hooks.
     */
    fun acquireSystemAlerts(holder: Any) {
        synchronized(alertsLock) {
            val wasIdle = alertsHolders.isEmpty()
            if (!alertsHolders.add(holder) || !wasIdle) return
            val monitor = systemAlertsMonitor
            val flash = ledFlashController
            val bridge = CockpitDriveLiftAlertBridge(monitor)
            monitor.start()
            alertJobs += scope.launch {
                monitor.activeAlert.collect { alert -> coordinator.setSystemAlert(alert) }
            }
            alertJobs += scope.launch {
                prefsRepo.state.collect { prefs ->
                    flash.enabled = prefs.ledFlashEnabled
                    flash.suppressWhenScreenOn = prefs.ledFlashSuppressWhenScreenOn
                    if (!prefs.ledFlashEnabled) flash.cancel()
                }
            }
            alertJobs += scope.launch {
                coordinator.slotState
                    .map { slot ->
                        slot.visibleQueue.any { it is CockpitLiveActivity.CallActivity && it.state == CallState.INCOMING }
                    }
                    .distinctUntilChanged()
                    .collect { ringing ->
                        if (ringing) flash.trigger(CockpitFlashPattern.INCOMING_CALL) else flash.cancel()
                    }
            }
            alertJobs += scope.launch {
                monitor.events
                    .filterIsInstance<CockpitSystemAlert.BatteryLow>()
                    .collect { low -> if (low.isCritical) flash.trigger(CockpitFlashPattern.URGENT_ALERT) }
            }
            alertJobs += scope.launch {
                graph.desktopDrop.controller.snapshot.collect { bridge.onDropSnapshot(it) }
            }
            alertJobs += scope.launch {
                telemetryAdapter.summary.collect { bridge.onTelemetry(it) }
            }
        }
    }

    fun releaseSystemAlerts(holder: Any) {
        synchronized(alertsLock) {
            if (!alertsHolders.remove(holder) || alertsHolders.isNotEmpty()) return
            alertJobs.forEach { it.cancel() }
            alertJobs.clear()
            systemAlertsMonitor.stop()
            ledFlashController.cancel()
            coordinator.setSystemAlert(null)
        }
    }

    private val _openHubPending = MutableStateFlow(false)
    val openHubPending: StateFlow<Boolean> = _openHubPending.asStateFlow()

    fun requestOpenHub() {
        _openHubPending.value = true
    }

    fun consumeOpenHubRequest() {
        _openHubPending.value = false
    }

    private val _openBatteryPending = MutableStateFlow(false)

    /** The island's charging card asked for the Battery screen; Cockpit Hub opens it on arrival. */
    val openBatteryPending: StateFlow<Boolean> = _openBatteryPending.asStateFlow()

    fun requestOpenBattery() {
        _openBatteryPending.value = true
    }

    fun consumeOpenBatteryRequest() {
        _openBatteryPending.value = false
    }

    private val _openAutoModePending = MutableStateFlow(false)

    /** The island's Private DNS tile needs Auto Mode's one-time setup; DriveLift opens Auto Mode. */
    val openAutoModePending: StateFlow<Boolean> = _openAutoModePending.asStateFlow()

    fun requestOpenAutoMode() {
        _openAutoModePending.value = true
    }

    fun consumeOpenAutoModeRequest() {
        _openAutoModePending.value = false
    }

    fun setDynamicIslandEnabled(enabled: Boolean): Boolean {
        if (enabled && !hasAnyOverlayPermission()) {
            prefsRepo.setMasterEnabledAsync(false)
            coordinator.setExpanded(false)
            syncOverlayService(false)
            refreshWidgetsAsync()
            return false
        }
        prefsRepo.setMasterEnabledAsync(enabled)
        if (!enabled) coordinator.setExpanded(false)
        syncOverlayService(enabled)
        refreshWidgetsAsync()
        return true
    }

    suspend fun setDynamicIslandEnabledAndSync(enabled: Boolean): Boolean {
        if (enabled && !hasAnyOverlayPermission()) {
            prefsRepo.setMasterEnabled(false)
            coordinator.setExpanded(false)
            syncOverlayService(false)
            runCatching { CockpitGlanceWidget.updateAllWidgets(app) }
            return false
        }
        prefsRepo.setMasterEnabled(enabled)
        if (!enabled) coordinator.setExpanded(false)
        syncOverlayService(enabled)
        runCatching { CockpitGlanceWidget.updateAllWidgets(app) }
        return true
    }

    fun syncOverlayService(enabled: Boolean = prefsRepo.isMasterEnabledMirrored()) {
        val effectiveEnabled = enabled && prefsRepo.isMasterEnabledMirrored()
        CockpitAccessibilityService.syncActiveOverlay(effectiveEnabled)

        val shouldFallback = CockpitOverlayService.shouldMountFallbackOverlay(
            masterEnabled = effectiveEnabled,
            hasOverlayPermission = hasOverlayPermission(),
            accessibilityOverlayActive = CockpitAccessibilityService.isConnected,
            edgeLightEnabled = edgeLightPrefs.state.value.masterEnabled,
        )
        val intent = Intent(app, CockpitOverlayService::class.java)
        if (shouldFallback) {
            intent.action = CockpitOverlayService.ACTION_START
            if (Build.VERSION.SDK_INT >= 26) {
                runCatching { app.startForegroundService(intent) }
            } else {
                runCatching { app.startService(intent) }
            }
        } else {
            intent.action = CockpitOverlayService.ACTION_STOP
            runCatching { app.stopService(intent) }
        }
    }

    private fun refreshWidgetsAsync() {
        scope.launch(Dispatchers.Default) {
            runCatching { CockpitGlanceWidget.updateAllWidgets(app) }
        }
    }

    fun hasAccessibilityOverlay(): Boolean = CockpitAccessibilityService.isServiceEnabled(app)

    fun hasOverlayPermission(): Boolean = runCatching {
        Settings.canDrawOverlays(app)
    }.getOrDefault(false)

    fun hasAnyOverlayPermission(): Boolean = hasAccessibilityOverlay() || hasOverlayPermission()

    fun hasNotificationAccess(): Boolean =
        CockpitNotificationListener.isPermissionGranted(app)

    fun isIgnoringBatteryOptimizations(): Boolean = runCatching {
        app.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(app.packageName) == true
    }.getOrDefault(false)
}
