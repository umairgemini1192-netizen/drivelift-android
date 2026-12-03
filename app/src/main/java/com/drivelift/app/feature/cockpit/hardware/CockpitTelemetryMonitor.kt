package com.drivelift.app.feature.cockpit.hardware

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.drivelift.app.ui.Tokens
import com.drivelift.app.feature.cockpit.widget.BatteryHudMetric
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidget
import com.drivelift.app.feature.cockpit.widget.CockpitHudBitmapRenderer
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetModel
import com.drivelift.app.feature.cockpit.widget.RamHudMetric
import com.drivelift.app.feature.cockpit.widget.WidgetSignalState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

data class TelemetryHudSnapshot(
    val battery: BatteryHudMetric = BatteryHudMetric(percent = 0, fraction = 0f, valueText = "--%"),
    val ram: RamHudMetric = RamHudMetric(freeGb = 0.0, usedGb = 0.0, totalGb = 0.0, fraction = 0f, valueText = "--"),
    val isLoadingInitial: Boolean = true,
    val signal: WidgetSignalState? = null,
    val alarmCountdownText: String? = null,
)

/**
 * Real-Time Battery, RAM, Signal & Alarm telemetry monitor wired into Cockpit background services:
 * - Dynamically registers `ACTION_BATTERY_CHANGED`, `ACTION_POWER_CONNECTED`,
 *   `ACTION_POWER_DISCONNECTED`, `ACTION_SCREEN_ON`, `ACTION_SCREEN_OFF`, and `ACTION_USER_PRESENT`
 *   for instant battery %, charging, and wake updates with zero polling.
 * - Runs a screen-on-only coroutine ticker every 3 seconds (`PowerManager.isInteractive == true`)
 *   that updates `CockpitGlanceWidget` via lightweight `partiallyUpdateAppWidget()` ONLY when
 *   battery %, charging state, battery current (`>= 10 mA` change over a 3-sample rolling window),
 *   charge counter (`>= 1 mAh`), battery temperature (`>= 0.5 C`), RAM (`>= 0.1 GB`),
 *   cellular/Wi-Fi signal (`>= 2 dBm` or state/type), or alarm countdown text changed. Stops
 *   sampling completely while the screen is off.
 * - Coalesces bursts of discrete events (network, battery %, charging, torch, island, alarm) over a
 *   250 ms trailing debounce without dropping the final state.
 * - Feeds the idle Dynamic Island pill: the active connection (event driven, no polling) and a 1 Hz
 *   `TrafficStats` upload and download rate. The rate ticker runs only while at least one idle pill
 *   is on screen AND the screen is on; `ACTION_SCREEN_OFF` stops it at once, so standby costs nothing.
 */
class CockpitTelemetryMonitor(
    private val context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val isScreenInteractive: () -> Boolean = {
        context.getSystemService(PowerManager::class.java)?.isInteractive == true
    },
    private val snapshotReader: (Intent?) -> TelemetryHudSnapshot = { batteryIntent ->
        TelemetryHudSnapshot(
            battery = CockpitGlanceWidget.readBatteryMetric(context, batteryIntent),
            ram = CockpitGlanceWidget.readRamMetric(context),
            isLoadingInitial = false,
            signal = CockpitSignalReader.read(context),
            alarmCountdownText = NextAlarmFormatter.readFromSystem(context)
                .takeIf { it.hasAlarm }
                ?.countdownText,
        )
    },
    private val widgetPusher: (suspend () -> Unit)? = null,
    private val trafficReader: () -> Pair<Long, Long> = {
        TrafficStats.getTotalTxBytes() to TrafficStats.getTotalRxBytes()
    },
    private val networkReader: () -> Pair<IdleNetworkKind, Int?> = { readNetworkKind(context) },
    private val elapsedClock: () -> Long = SystemClock::elapsedRealtime,
    private val volatileTickIntervalMs: Long = DEFAULT_VOLATILE_TICK_INTERVAL_MS,
    private val discreteDebounceMs: Long = DEFAULT_DISCRETE_DEBOUNCE_MS,
    private val wifiSsidReader: () -> String? = { null },
    private val fullWidgetPusher: (suspend () -> Unit)? = null,
) {
    private val appContext = context.applicationContext
    private val _snapshot = MutableStateFlow(TelemetryHudSnapshot())
    val snapshot: StateFlow<TelemetryHudSnapshot> = _snapshot.asStateFlow()

    private val _network = MutableStateFlow(IdleNetworkSnapshot())

    /** Connection and live throughput for the idle pill. Moves only while [acquireIdleNetwork] is held. */
    val network: StateFlow<IdleNetworkSnapshot> = _network.asStateFlow()

    private val _isScreenOn = MutableStateFlow(runCatching { isScreenInteractive() }.getOrDefault(true))

    /** Live interactive screen state driven by ACTION_SCREEN_OFF / ACTION_SCREEN_ON broadcasts. */
    val isScreenOn: StateFlow<Boolean> = _isScreenOn.asStateFlow()

    private val _screenWakeCount = MutableStateFlow(0L)

    /** Monotonic counter incremented on every ACTION_SCREEN_ON / ACTION_USER_PRESENT wake event. */
    val screenWakeCount: StateFlow<Long> = _screenWakeCount.asStateFlow()

    private data class PendingWidgetPush(
        val snapshot: TelemetryHudSnapshot,
        val batteryCurrentOnly: Boolean,
        val network: IdleNetworkSnapshot,
        val networkOnly: Boolean,
        val wifiSsid: String?,
        val includeBatteryGauge: Boolean,
        val includeRamGauge: Boolean,
        val fullRefresh: Boolean,
    )

    private var activeClients = 0
    private var widgetBound = false
    private var idleConsumers = 0
    private var screenPaused = false
    private var receiver: BroadcastReceiver? = null
    private var tickerJob: Job? = null
    private var speedJob: Job? = null
    private var widgetPushJob: Job? = null
    private var discreteDebounceJob: Job? = null
    private var pendingDiscreteIntent: Intent? = null
    private var pendingFullRefresh = false
    private var queuedWidgetPush: PendingWidgetPush? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastPushedSnapshot: TelemetryHudSnapshot? = null
    private var lastPushedNetworkLabel: String? = null
    private var lastWidgetPushElapsedMs: Long = Long.MIN_VALUE
    internal var lastPushWasBatteryCurrentOnly: Boolean = false
        private set
    internal var lastPushIncludedBatteryGauge: Boolean = false
        private set
    internal var lastPushIncludedRamGauge: Boolean = false
        private set
    private val speedLock = Any()
    private var lastTxBytes = -1L
    private var lastRxBytes = -1L
    private var lastSampleMs = 0L

    internal val hasRegisteredScreenReceiver: Boolean
        get() = receiver != null

    internal val hasRegisteredNetworkCallback: Boolean
        get() = networkCallback != null

    internal val activeClientCount: Int
        get() = activeClients

    internal val isDiscreteDebouncePending: Boolean
        get() = discreteDebounceJob?.isActive == true

    /** True while the widget battery/RAM telemetry polling loop is actively running. */
    val isTelemetryTickerActive: Boolean
        get() = tickerJob?.isActive == true

    /** True while the 1 Hz network speed polling loop is actively running. */
    val isSpeedTickerActive: Boolean
        get() = speedJob?.isActive == true

    /** Tracks whether at least one Home Screen Master Widget instance is currently bound. */
    @Synchronized
    fun setWidgetBound(bound: Boolean) {
        if (bound == widgetBound) return
        widgetBound = bound
        if (bound) {
            // Acquire idle network BEFORE acquire() so the initial widget push already has live
            // connection state for the Tall widget's network row even when the Island is off.
            acquireIdleNetwork()
            acquire()
        } else {
            releaseIdleNetwork()
            release()
        }
    }

    @Synchronized
    fun acquire() {
        activeClients++
        if (activeClients > 1) return
        registerReceivers()
        val interactive = !screenPaused && isScreenInteractive()
        _isScreenOn.value = interactive
        evaluateNow(batteryIntent = null, pushWidget = interactive)
        if (interactive) {
            startScreenOnTicker()
        }
    }

    @Synchronized
    fun release() {
        if (activeClients <= 0) return
        activeClients--
        if (activeClients > 0) return
        stopScreenOnTicker()
        unregisterReceiversIfUnused()
    }

    /** The idle pill calls this when it appears on screen and [releaseIdleNetwork] when it leaves. */
    @Synchronized
    fun acquireIdleNetwork() {
        idleConsumers++
        if (idleConsumers > 1) return
        registerReceivers()
        registerNetworkCallback()
        refreshNetworkKind()
        val interactive = !screenPaused && isScreenInteractive()
        _isScreenOn.value = interactive
        if (interactive) startSpeedTicker()
    }

    @Synchronized
    fun releaseIdleNetwork() {
        if (idleConsumers <= 0) return
        idleConsumers--
        if (idleConsumers > 0) return
        stopSpeedTicker()
        unregisterNetworkCallback()
        _network.update { it.copy(uploadBytesPerSec = 0L, downloadBytesPerSec = 0L) }
        unregisterReceiversIfUnused()
    }

    private fun unregisterReceiversIfUnused() {
        if (activeClients > 0 || idleConsumers > 0) return
        receiver?.let { r ->
            runCatching { appContext.unregisterReceiver(r) }
        }
        receiver = null
    }

    @Synchronized
    fun onBatteryOrScreenEvent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_SCREEN_OFF -> {
                screenPaused = true
                _isScreenOn.value = false
                stopScreenOnTicker()
                stopSpeedTicker()
                cancelDiscreteDebounce()
                queuedWidgetPush = null
                widgetPushJob?.cancel()
                widgetPushJob = null
                _network.update { it.copy(uploadBytesPerSec = 0L, downloadBytesPerSec = 0L) }
            }
            Intent.ACTION_SCREEN_ON,
            Intent.ACTION_USER_PRESENT,
            -> {
                screenPaused = false
                _isScreenOn.value = true
                _screenWakeCount.value = _screenWakeCount.value + 1L
                CockpitGlanceWidget.invalidateTodayMobileDataCache()
                if (idleConsumers > 0) {
                    refreshNetworkKind()
                    startSpeedTicker()
                }
                if (activeClients > 0) {
                    cancelDiscreteDebounce()
                    evaluateNow(
                        batteryIntent = null,
                        pushWidget = true,
                        bypassDebounce = true,
                        forcePush = true,
                    )
                    startScreenOnTicker()
                }
            }
            Intent.ACTION_BATTERY_CHANGED,
            Intent.ACTION_POWER_CONNECTED,
            Intent.ACTION_POWER_DISCONNECTED,
            -> notifyDiscreteEvent(
                reason = intent.action ?: "battery",
                batteryIntent = intent,
                fullRefresh = false,
            )
        }
    }

    /**
     * Coalesces rapid discrete state changes (Wi-Fi, Data, Torch, Island, Alarm, charging state,
     * battery %) over [discreteDebounceMs] (~250 ms) so only a single trailing push executes with
     * the final state. While the screen is off, updates in-memory state only with zero widget IPC.
     */
    @Synchronized
    fun notifyDiscreteEvent(
        reason: String,
        batteryIntent: Intent? = null,
        fullRefresh: Boolean = false,
    ) {
        if (batteryIntent != null) {
            _snapshot.value = snapshotReader(batteryIntent).copy(isLoadingInitial = false)
        }
        if (screenPaused || !isScreenInteractive()) {
            cancelDiscreteDebounce()
            return
        }
        if (activeClients <= 0 && !widgetBound) {
            return
        }
        if (batteryIntent != null) {
            pendingDiscreteIntent = batteryIntent
        }
        pendingFullRefresh = pendingFullRefresh || fullRefresh
        discreteDebounceJob?.cancel()
        discreteDebounceJob = scope.launch {
            delay(discreteDebounceMs)
            flushCoalescedDiscreteEvent()
        }
    }

    @Synchronized
    private fun flushCoalescedDiscreteEvent() {
        val intent = pendingDiscreteIntent
        val needsFull = pendingFullRefresh
        pendingDiscreteIntent = null
        pendingFullRefresh = false
        discreteDebounceJob = null
        if (screenPaused || !isScreenInteractive()) return
        evaluateNow(
            batteryIntent = intent,
            pushWidget = true,
            bypassDebounce = true,
            forcePush = needsFull,
            fullRefresh = needsFull,
        )
    }

    @Synchronized
    private fun cancelDiscreteDebounce() {
        discreteDebounceJob?.cancel()
        discreteDebounceJob = null
        pendingDiscreteIntent = null
        pendingFullRefresh = false
    }

    @Synchronized
    fun evaluateNow(
        batteryIntent: Intent? = null,
        pushWidget: Boolean = true,
        bypassDebounce: Boolean = false,
        forcePush: Boolean = false,
        fullRefresh: Boolean = false,
    ): Boolean {
        val current = snapshotReader(batteryIntent).copy(isLoadingInitial = false)
        _snapshot.value = current
        val currentNet = _network.value
        val wifiSsid = wifiSsidReader()
        val currentNetLabel = CockpitGlanceWidget.formatWidgetNetworkSpeed(currentNet, wifiSsid = wifiSsid)
        val previous = lastPushedSnapshot
        val telemetryChanged = shouldPushWidgetUpdate(previous, current)
        val networkChanged = previous != null &&
            lastPushedNetworkLabel != null &&
            currentNetLabel != lastPushedNetworkLabel
        val changed = telemetryChanged || networkChanged || forcePush
        if (changed && pushWidget) {
            if (screenPaused || !isScreenInteractive()) return false
            val nowMs = elapsedClock()
            val urgent = telemetryChanged && isUrgentWidgetChange(previous, current)
            val batteryCurrentOnly = !forcePush && !fullRefresh && telemetryChanged && isBatteryCurrentOnlyChange(previous, current)
            val networkOnly = !forcePush && !fullRefresh && !telemetryChanged
            val withinDebounce = lastWidgetPushElapsedMs != Long.MIN_VALUE &&
                (nowMs - lastWidgetPushElapsedMs) in 0L until Tokens.Cockpit.WIDGET_PUSH_DEBOUNCE_MS
            if (!forcePush && !urgent && !bypassDebounce && withinDebounce) {
                return false
            }
            val includeBatteryGauge = shouldRedrawBatteryGauge(previous, current)
            val includeRamGauge = shouldRedrawRamGauge(previous, current)
            if (telemetryChanged || forcePush) {
                lastPushedSnapshot = nextPushedSnapshotBaseline(
                    previous = previous,
                    current = current,
                    batteryCurrentOnly = batteryCurrentOnly,
                )
            }
            lastPushedNetworkLabel = currentNetLabel
            lastPushWasBatteryCurrentOnly = batteryCurrentOnly
            lastPushIncludedBatteryGauge = !batteryCurrentOnly && !networkOnly && includeBatteryGauge
            lastPushIncludedRamGauge = !batteryCurrentOnly && !networkOnly && includeRamGauge
            lastWidgetPushElapsedMs = nowMs

            queuedWidgetPush = PendingWidgetPush(
                snapshot = current,
                batteryCurrentOnly = batteryCurrentOnly,
                network = currentNet,
                networkOnly = networkOnly,
                wifiSsid = wifiSsid,
                includeBatteryGauge = includeBatteryGauge,
                includeRamGauge = includeRamGauge,
                fullRefresh = fullRefresh,
            )
            if (widgetPushJob?.isActive != true) {
                widgetPushJob = scope.launch {
                    drainWidgetPushQueue()
                }
            }
        }
        return changed
    }

    private suspend fun drainWidgetPushQueue() {
        while (true) {
            val next = synchronized(this) {
                if (screenPaused || !isScreenInteractive()) {
                    queuedWidgetPush = null
                    widgetPushJob = null
                    return
                }
                val taken = queuedWidgetPush
                queuedWidgetPush = null
                if (taken == null) {
                    widgetPushJob = null
                    return
                }
                taken
            }
            val customFullPusher = if (next.fullRefresh) fullWidgetPusher else null
            val customPusher = widgetPusher
            when {
                customFullPusher != null -> customFullPusher()
                customPusher != null -> customPusher()
                else -> CockpitGlanceWidget.pushTelemetryUpdate(
                    context = context,
                    snapshot = next.snapshot,
                    batteryCurrentOnly = next.batteryCurrentOnly,
                    network = next.network,
                    networkOnly = next.networkOnly,
                    wifiSsid = next.wifiSsid,
                    includeBatteryGauge = next.includeBatteryGauge,
                    includeRamGauge = next.includeRamGauge,
                )
            }
        }
    }

    private fun startSpeedTicker() {
        if (idleConsumers <= 0 || screenPaused || !isScreenInteractive() || speedJob?.isActive == true) return
        resetSpeedBaseline()
        speedJob = scope.launch {
            while (isActive) {
                delay(SPEED_TICK_INTERVAL_MS)
                if (screenPaused || !isScreenInteractive()) {
                    stopSpeedTicker()
                    break
                }
                sampleSpeed()
            }
        }
    }

    private fun stopSpeedTicker() {
        speedJob?.cancel()
        speedJob = null
        resetSpeedBaseline()
    }

    private fun resetSpeedBaseline() {
        synchronized(speedLock) {
            lastTxBytes = -1L
            lastRxBytes = -1L
            lastSampleMs = 0L
        }
    }

    /**
     * One throughput sample. The first sample after a start only sets the baseline, so traffic that
     * happened while the screen was off never shows up as a burst.
     */
    internal fun sampleSpeed() {
        val (tx, rx) = runCatching { trafficReader() }.getOrDefault(-1L to -1L)
        val now = elapsedClock()
        val up: Long
        val down: Long
        synchronized(speedLock) {
            val elapsed = if (lastSampleMs > 0L) now - lastSampleMs else 0L
            up = CockpitNetworkFormat.rate(lastTxBytes, tx, elapsed)
            down = CockpitNetworkFormat.rate(lastRxBytes, rx, elapsed)
            lastTxBytes = tx
            lastRxBytes = rx
            lastSampleMs = now
        }
        _network.update { current ->
            if (current.uploadBytesPerSec == up && current.downloadBytesPerSec == down) {
                current
            } else {
                current.copy(uploadBytesPerSec = up, downloadBytesPerSec = down)
            }
        }
    }

    internal fun refreshNetworkKind() {
        val (kind, telephonyType) = runCatching { networkReader() }
            .getOrDefault(IdleNetworkKind.OFFLINE to null)
        applyNetworkKind(kind, telephonyType)
    }

    /**
     * Updates the idle Dynamic Island pill directly from a `registerDefaultNetworkCallback`
     * [NetworkCapabilities] event so switching off Wi-Fi or losing `TRANSPORT_WIFI` immediately
     * flips the pill to Mobile Data (or Offline) with zero stale cache lag.
     */
    fun onDefaultNetworkCapabilitiesChanged(capabilities: NetworkCapabilities?) {
        val (kind, telephonyType) = readNetworkKindFromCapabilities(appContext, capabilities)
        applyNetworkKind(kind, telephonyType)
    }

    private fun applyNetworkKind(kind: IdleNetworkKind, telephonyType: Int?) {
        val label = CockpitNetworkFormat.label(kind, telephonyType)
        var changed = false
        _network.update { current ->
            if (current.kind == kind && current.label == label) {
                current
            } else {
                changed = true
                current.copy(kind = kind, label = label)
            }
        }
        if (changed && (activeClients > 0 || widgetBound) && !screenPaused && isScreenInteractive()) {
            notifyDiscreteEvent(reason = "network")
        }
    }

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull()
                onDefaultNetworkCapabilitiesChanged(caps)
            }

            override fun onLost(network: Network) {
                val active = runCatching { cm.activeNetwork }.getOrNull()
                val caps = if (active != null && active != network) {
                    runCatching { cm.getNetworkCapabilities(active) }.getOrNull()
                } else {
                    null
                }
                onDefaultNetworkCapabilitiesChanged(caps)
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                onDefaultNetworkCapabilitiesChanged(networkCapabilities)
            }
        }
        if (runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess) {
            networkCallback = callback
        }
    }

    private fun unregisterNetworkCallback() {
        val callback = networkCallback ?: return
        networkCallback = null
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching { cm.unregisterNetworkCallback(callback) }
    }

    private fun registerReceivers() {
        if (receiver != null) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        val monitorReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                onBatteryOrScreenEvent(intent)
            }
        }
        receiver = monitorReceiver
        ContextCompat.registerReceiver(
            appContext,
            monitorReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    private fun startScreenOnTicker() {
        if (activeClients <= 0 || screenPaused || !isScreenInteractive() || tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive) {
                delay(volatileTickIntervalMs)
                if (screenPaused || !isScreenInteractive()) {
                    stopScreenOnTicker()
                    break
                }
                evaluateNow(batteryIntent = null, pushWidget = true, bypassDebounce = true)
            }
        }
    }

    private fun stopScreenOnTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    companion object {
        private const val SPEED_TICK_INTERVAL_MS = 1_000L
        const val DEFAULT_VOLATILE_TICK_INTERVAL_MS = 3_000L
        const val DEFAULT_DISCRETE_DEBOUNCE_MS = 250L
        const val TEMPERATURE_DELTA_THRESHOLD_TENTHS_C = 5
        const val SIGNAL_DBM_DELTA_THRESHOLD = 2

        /**
         * The active connection. `Data` is shown when the radio technology cannot be read: the
         * 5G and 4G names need READ_PHONE_STATE, which Cockpit deliberately does not request.
         */
        fun readNetworkKind(context: Context): Pair<IdleNetworkKind, Int?> {
            val cm = context.getSystemService(ConnectivityManager::class.java)
                ?: return IdleNetworkKind.OFFLINE to null
            val caps = runCatching { cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } }.getOrNull()
            return readNetworkKindFromCapabilities(context, caps)
        }

        fun readNetworkKindFromCapabilities(
            context: Context,
            caps: NetworkCapabilities?,
        ): Pair<IdleNetworkKind, Int?> {
            if (caps == null) return IdleNetworkKind.OFFLINE to null
            val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val hasWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            val hasEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            val hasCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
            val telephonyType = if (hasCellular && !hasWifi && !hasEthernet) {
                runCatching {
                    context.getSystemService(TelephonyManager::class.java)?.dataNetworkType
                }.getOrNull()
            } else {
                null
            }
            return classifyNetworkCapabilities(
                hasInternet = hasInternet,
                hasWifi = hasWifi,
                hasEthernet = hasEthernet,
                hasCellular = hasCellular,
                telephonyType = telephonyType,
            )
        }

        fun classifyNetworkCapabilities(
            hasInternet: Boolean,
            hasWifi: Boolean,
            hasEthernet: Boolean,
            hasCellular: Boolean,
            telephonyType: Int? = null,
        ): Pair<IdleNetworkKind, Int?> {
            if (!hasInternet) return IdleNetworkKind.OFFLINE to null
            return when {
                hasWifi || hasEthernet -> IdleNetworkKind.WIFI to null
                hasCellular -> IdleNetworkKind.CELLULAR to telephonyType
                else -> IdleNetworkKind.OFFLINE to null
            }
        }

        fun shouldRedrawBatteryGauge(
            previous: TelemetryHudSnapshot?,
            current: TelemetryHudSnapshot,
        ): Boolean {
            if (previous == null) return true
            if (previous.battery.percent != current.battery.percent) return true
            if (previous.battery.isCharging != current.battery.isCharging) return true
            return CockpitHudBitmapRenderer.batteryThresholdBand(previous.battery.percent, previous.battery.isCharging) !=
                CockpitHudBitmapRenderer.batteryThresholdBand(current.battery.percent, current.battery.isCharging)
        }

        fun shouldRedrawRamGauge(
            previous: TelemetryHudSnapshot?,
            current: TelemetryHudSnapshot,
        ): Boolean {
            if (previous == null) return true
            return previous.ram.usedPercentText != current.ram.usedPercentText
        }

        private fun temperatureChangedEnough(prevTenthsC: Int?, currTenthsC: Int?): Boolean {
            if (prevTenthsC == null && currTenthsC == null) return false
            if (prevTenthsC == null || currTenthsC == null) return true
            return abs(prevTenthsC - currTenthsC) >= TEMPERATURE_DELTA_THRESHOLD_TENTHS_C
        }

        private fun signalChangedEnough(previous: WidgetSignalState?, current: WidgetSignalState?): Boolean {
            if (previous == null && current == null) return false
            if (previous == null || current == null) return true
            val prevMob = previous.mobile
            val currMob = current.mobile
            if (prevMob.state != currMob.state ||
                prevMob.networkType != currMob.networkType ||
                prevMob.level != currMob.level
            ) {
                return true
            }
            val prevDbm = prevMob.dbm
            val currDbm = currMob.dbm
            if ((prevDbm == null) != (currDbm == null)) return true
            if (prevDbm != null && currDbm != null && abs(prevDbm - currDbm) >= SIGNAL_DBM_DELTA_THRESHOLD) {
                return true
            }
            val prevWifi = previous.wifi
            val currWifi = current.wifi
            if (prevWifi.state != currWifi.state) return true
            val prevRssi = prevWifi.rssi
            val currRssi = currWifi.rssi
            if ((prevRssi == null) != (currRssi == null)) return true
            if (prevRssi != null && currRssi != null && abs(prevRssi - currRssi) >= SIGNAL_DBM_DELTA_THRESHOLD) {
                return true
            }
            return false
        }

        fun shouldPushWidgetUpdate(
            previous: TelemetryHudSnapshot?,
            current: TelemetryHudSnapshot,
        ): Boolean {
            if (previous == null) return true
            if (previous.battery.percent != current.battery.percent) return true
            if (previous.battery.isCharging != current.battery.isCharging) return true
            if (temperatureChangedEnough(previous.battery.temperatureTenthsC, current.battery.temperatureTenthsC)) {
                return true
            }
            if (CockpitWidgetModel.currentChangedEnough(
                    previous.battery.current.milliAmps,
                    current.battery.current.milliAmps,
                )
            ) {
                return true
            }
            if (CockpitWidgetModel.chargeChangedEnough(
                    previous.battery.charge.milliAmpHours,
                    current.battery.charge.milliAmpHours,
                )
            ) {
                return true
            }
            if (abs(previous.ram.usedGb - current.ram.usedGb) >= Tokens.Cockpit.RAM_DELTA_THRESHOLD_GB) return true
            if (signalChangedEnough(previous.signal, current.signal)) return true
            if (previous.alarmCountdownText != current.alarmCountdownText) return true
            return false
        }

        private fun isUrgentWidgetChange(
            previous: TelemetryHudSnapshot?,
            current: TelemetryHudSnapshot,
        ): Boolean {
            if (previous == null) return true
            if (previous.battery.percent != current.battery.percent) return true
            if (previous.battery.isCharging != current.battery.isCharging) return true
            if (abs(previous.ram.usedGb - current.ram.usedGb) >= Tokens.Cockpit.RAM_DELTA_THRESHOLD_GB) return true
            if (previous.alarmCountdownText != current.alarmCountdownText) return true
            return false
        }

        internal fun isBatteryCurrentOnlyChange(
            previous: TelemetryHudSnapshot?,
            current: TelemetryHudSnapshot,
        ): Boolean {
            if (previous == null) return false
            if (isUrgentWidgetChange(previous, current)) return false
            if (temperatureChangedEnough(previous.battery.temperatureTenthsC, current.battery.temperatureTenthsC)) {
                return false
            }
            if (signalChangedEnough(previous.signal, current.signal)) return false
            return CockpitWidgetModel.currentChangedEnough(
                previous.battery.current.milliAmps,
                current.battery.current.milliAmps,
            ) || CockpitWidgetModel.chargeChangedEnough(
                previous.battery.charge.milliAmpHours,
                current.battery.charge.milliAmpHours,
            )
        }

        internal fun nextPushedSnapshotBaseline(
            previous: TelemetryHudSnapshot?,
            current: TelemetryHudSnapshot,
            batteryCurrentOnly: Boolean,
        ): TelemetryHudSnapshot = if (batteryCurrentOnly && previous != null) {
            previous.copy(
                battery = previous.battery.copy(
                    current = current.battery.current,
                    charge = current.battery.charge,
                ),
            )
        } else {
            current
        }

        fun extractBatteryChargingFromIntent(intent: Intent?): Boolean? {
            if (intent == null) return null
            if (intent.action == Intent.ACTION_POWER_CONNECTED) return true
            if (intent.action == Intent.ACTION_POWER_DISCONNECTED) return false
            if (intent.action != Intent.ACTION_BATTERY_CHANGED) return null
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            if (status == -1) return null
            return status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        }
    }
}
