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
import com.drivelift.app.feature.cockpit.widget.BatteryHudMetric
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidget
import com.drivelift.app.feature.cockpit.widget.CockpitHudBitmapRenderer
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetModel
import com.drivelift.app.feature.cockpit.widget.RamHudMetric
import com.drivelift.app.feature.cockpit.widget.WidgetSignalState
import com.drivelift.app.ui.Tokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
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
    val alarmFormattedTime: String? = null,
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
 * - Leaves the widget alone while another app covers Home ([setHomeCovered]): nobody can see it there, and
 *   every new RAM percent draws it again in full, in four sizes. The readings themselves go on, because
 *   the island and the Cockpit screen show them too, and the widget is up to date the moment Home is back.
 */
class CockpitTelemetryMonitor(
    private val context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val isScreenInteractive: () -> Boolean = {
        context.getSystemService(PowerManager::class.java)?.isInteractive == true
    },
    private val snapshotReader: ((Intent?) -> TelemetryHudSnapshot)? = null,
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

    private data class PendingWidgetRequest(
        val snapshot: TelemetryHudSnapshot,
        val network: IdleNetworkSnapshot,
        val wifiSsid: String?,
        val forcePush: Boolean,
        val fullRefresh: Boolean,
    )

    private data class QueuedWidgetDispatch(
        val request: PendingWidgetRequest,
        val netLabel: String,
        val telemetryChanged: Boolean,
        val batteryCurrentOnly: Boolean,
        val networkOnly: Boolean,
        val includeBatteryGauge: Boolean,
        val includeRamGauge: Boolean,
    )

    private var activeClients = 0
    private var widgetBound = false
    private var idleConsumers = 0
    private var screenPaused = false
    private var homeCovered = false
    private var missedFullRefresh = false
    private var receiver: BroadcastReceiver? = null
    private var tickerJob: Job? = null
    private var speedJob: Job? = null
    private var widgetPushJob: Job? = null
    private var widgetPushGeneration = 0L
    private val retiringWidgetPushJobs = ArrayDeque<Job>()
    private var discreteDebounceJob: Job? = null
    private var pendingDiscreteIntent: Intent? = null
    private var pendingFullRefresh = false
    private var pendingWakeFullRefresh = false
    private var queuedWidgetPush: PendingWidgetRequest? = null
    private var inFlightWidgetPush: PendingWidgetRequest? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val batteryRest = ScreenOffRest()
    private val networkRest = ScreenOffNetwork<Network>()
    private var lastDeliveredSnapshot: TelemetryHudSnapshot? = null
    private var lastDeliveredNetworkLabel: String? = null
    private var deliveryUncertain = false
    private var lastWidgetPushElapsedMs: Long = Long.MIN_VALUE
    internal val isWidgetBound: Boolean
        get() = widgetBound
    internal val isDeliveryUncertainForTest: Boolean
        get() = deliveryUncertain
    internal var lastPushWasBatteryCurrentOnly: Boolean = false
        private set
    internal var lastPushIncludedBatteryGauge: Boolean = false
        private set
    internal var lastPushIncludedRamGauge: Boolean = false
        private set
    internal var lastPushWasFullRefresh: Boolean = false
        private set
    internal var lastPushUsedFullUpdate: Boolean = false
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

    /** True while another app is known to be in front of the Home screen, and with it of the widget. */
    val isHomeCovered: Boolean
        @Synchronized get() = homeCovered

    /**
     * Another app came in front of Home ([covered]), or Home is back. While it is covered the widget is
     * refreshed only every [COVERED_WIDGET_INTERVAL_MS], in case Android did not report the way back. When
     * Home returns, the widget gets the newest figures at once.
     */
    @Synchronized
    fun setHomeCovered(covered: Boolean) {
        if (covered == homeCovered) return
        homeCovered = covered
        if (covered || activeClients <= 0 || screenPaused || !isScreenInteractive()) return
        evaluateNow(batteryIntent = null, pushWidget = true, bypassDebounce = true, fullRefresh = missedFullRefresh)
    }

    /**
     * True when nobody sees the widget, because another app covers Home or the screen is off: whatever
     * changed is drawn with the next widget, at the latest the moment Home is seen again, so the caller draws
     * nothing now.
     */
    @Synchronized
    fun waitsForHome(): Boolean {
        val dark = screenPaused || !isScreenInteractive()
        if (homeCovered) missedFullRefresh = true
        if (dark) pendingWakeFullRefresh = true
        return homeCovered || dark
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
        // Keep the throughput baseline briefly: an idle pill that leaves and comes straight back
        // (a recomposition or a quick expand) then resumes with a real rate, not a blank second.
        stopSpeedTicker(keepBaseline = true)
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
                val hadPendingFullRefresh = pendingFullRefresh
                val hadPendingDiscrete = discreteDebounceJob?.isActive == true
                cancelDiscreteDebounce()
                if (hadPendingFullRefresh) {
                    pendingWakeFullRefresh = true
                }
                if (
                    hadPendingDiscrete ||
                    queuedWidgetPush != null ||
                    inFlightWidgetPush != null ||
                    widgetPushJob?.isActive == true
                ) {
                    deliveryUncertain = true
                }
                if (queuedWidgetPush?.fullRefresh == true || inFlightWidgetPush?.fullRefresh == true) {
                    pendingWakeFullRefresh = true
                }
                val cancellingJob = widgetPushJob
                widgetPushGeneration++
                queuedWidgetPush = null
                inFlightWidgetPush = null
                widgetPushJob = null
                if (cancellingJob != null) {
                    retiringWidgetPushJobs.removeAll { it.isCompleted }
                    retiringWidgetPushJobs.addLast(cancellingJob)
                    cancellingJob.cancel()
                }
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
                    val resumeFullRefresh = pendingWakeFullRefresh || pendingFullRefresh
                    pendingWakeFullRefresh = false
                    cancelDiscreteDebounce()
                    evaluateNow(
                        batteryIntent = null,
                        pushWidget = true,
                        bypassDebounce = true,
                        forcePush = true,
                        fullRefresh = resumeFullRefresh,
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
     * the final state. While the screen is off nothing is drawn, and a battery broadcast is read only when
     * [ScreenOffRest] says so; the screen coming on reads everything afresh.
     */
    @Synchronized
    fun notifyDiscreteEvent(
        reason: String,
        batteryIntent: Intent? = null,
        fullRefresh: Boolean = false,
    ) {
        val resting = screenPaused || !isScreenInteractive()
        if (batteryIntent != null && batteryRest.worthReading(batteryIntent, screenOn = !resting)) {
            _snapshot.value = readSnapshot(batteryIntent)
        }
        if (resting) {
            if (fullRefresh) {
                pendingWakeFullRefresh = true
            }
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

    private fun readSnapshot(batteryIntent: Intent?): TelemetryHudSnapshot {
        val customReader = snapshotReader
        if (customReader != null) {
            return customReader(batteryIntent).copy(isLoadingInitial = false)
        }
        val previousCharging = _snapshot.value.takeIf { !it.isLoadingInitial }?.battery?.isCharging
        val alarm = NextAlarmFormatter.readFromSystem(context)
        return TelemetryHudSnapshot(
            battery = CockpitGlanceWidget.readBatteryMetric(
                context = context,
                batteryIntent = batteryIntent,
                lastKnownCharging = previousCharging,
            ),
            ram = CockpitGlanceWidget.readRamMetric(context),
            isLoadingInitial = false,
            signal = CockpitSignalReader.read(context),
            alarmCountdownText = alarm.takeIf { it.hasAlarm }?.countdownText,
            alarmFormattedTime = alarm.takeIf { it.hasAlarm }?.formattedTime,
        )
    }

    /** With [readAgain] false it takes the last readings, for when only the network speed is new. */
    @Synchronized
    fun evaluateNow(
        batteryIntent: Intent? = null,
        pushWidget: Boolean = true,
        bypassDebounce: Boolean = false,
        forcePush: Boolean = false,
        fullRefresh: Boolean = false,
        readAgain: Boolean = true,
    ): Boolean {
        val known = _snapshot.value
        val current = if (readAgain || known.isLoadingInitial) readSnapshot(batteryIntent) else known
        _snapshot.value = current
        val currentNet = _network.value
        val wifiSsid = wifiSsidReader()
        val currentNetLabel = CockpitGlanceWidget.formatWidgetNetworkSpeed(currentNet, wifiSsid = wifiSsid)
        val pendingOrInFlight = queuedWidgetPush ?: inFlightWidgetPush
        val baselineSnapshot = if (deliveryUncertain) {
            lastDeliveredSnapshot
        } else {
            pendingOrInFlight?.snapshot ?: lastDeliveredSnapshot
        }
        val baselineNetLabel = if (deliveryUncertain) {
            lastDeliveredNetworkLabel
        } else {
            pendingOrInFlight?.let {
                CockpitGlanceWidget.formatWidgetNetworkSpeed(it.network, wifiSsid = it.wifiSsid)
            } ?: lastDeliveredNetworkLabel
        }
        val telemetryChanged = shouldPushWidgetUpdate(baselineSnapshot, current)
        val networkChanged = baselineSnapshot != null &&
            baselineNetLabel != null &&
            currentNetLabel != baselineNetLabel
        val changed = telemetryChanged || networkChanged || forcePush || deliveryUncertain ||
            missedFullRefresh
        if (changed && pushWidget) {
            if (screenPaused || !isScreenInteractive()) {
                if (fullRefresh) {
                    pendingWakeFullRefresh = true
                }
                return false
            }
            val nowMs = elapsedClock()
            if (homeCovered && lastWidgetPushElapsedMs != Long.MIN_VALUE &&
                (nowMs - lastWidgetPushElapsedMs) in 0L until COVERED_WIDGET_INTERVAL_MS
            ) {
                missedFullRefresh = missedFullRefresh || fullRefresh
                return false
            }
            val urgent = telemetryChanged && isUrgentWidgetChange(baselineSnapshot, current)
            val withinDebounce = lastWidgetPushElapsedMs != Long.MIN_VALUE &&
                (nowMs - lastWidgetPushElapsedMs) in 0L until Tokens.Cockpit.WIDGET_PUSH_DEBOUNCE_MS
            if (!forcePush && !urgent && !bypassDebounce && !deliveryUncertain && withinDebounce) {
                return false
            }
            val prior = queuedWidgetPush
            queuedWidgetPush = PendingWidgetRequest(
                snapshot = current,
                network = currentNet,
                wifiSsid = wifiSsid,
                forcePush = (prior?.forcePush == true) || forcePush,
                fullRefresh = (prior?.fullRefresh == true) || fullRefresh || missedFullRefresh,
            )
            missedFullRefresh = false
            launchWidgetPushWorkerLocked()
        }
        return changed
    }

    private fun launchWidgetPushWorkerLocked() {
        if (widgetPushJob?.isActive == true) return
        val generation = ++widgetPushGeneration
        var launchedJob: Job? = null
        launchedJob = scope.launch(start = CoroutineStart.LAZY) {
            drainWidgetPushQueue(generation)
        }
        widgetPushJob = launchedJob
        launchedJob.start()
    }

    private suspend fun drainWidgetPushQueue(generation: Long) {
        try {
            while (true) {
                while (true) {
                    val retiring = synchronized(this) {
                        if (widgetPushGeneration != generation) return
                        retiringWidgetPushJobs.removeAll { it.isCompleted }
                        retiringWidgetPushJobs.firstOrNull()
                    } ?: break
                    retiring.join()
                }

                val dispatch = synchronized(this) {
                    if (widgetPushGeneration != generation) return
                    if (screenPaused || !isScreenInteractive()) {
                        if (queuedWidgetPush?.fullRefresh == true) {
                            pendingWakeFullRefresh = true
                        }
                        if (queuedWidgetPush != null) {
                            deliveryUncertain = true
                        }
                        queuedWidgetPush = null
                        return
                    }
                    val next = queuedWidgetPush
                    queuedWidgetPush = null
                    if (next == null) {
                        return
                    }
                    val previous = lastDeliveredSnapshot
                    val prevNetLabel = lastDeliveredNetworkLabel
                    val nextNetLabel = CockpitGlanceWidget.formatWidgetNetworkSpeed(
                        next.network,
                        wifiSsid = next.wifiSsid,
                    )
                    val telemetryChanged = shouldPushWidgetUpdate(previous, next.snapshot)
                    val networkChanged = previous != null &&
                        prevNetLabel != null &&
                        nextNetLabel != prevNetLabel
                    val reseedGauges = deliveryUncertain || next.fullRefresh
                    if (!telemetryChanged && !networkChanged && !next.forcePush && !reseedGauges) {
                        inFlightWidgetPush = null
                        return@synchronized null
                    }
                    val batteryCurrentOnly = !next.forcePush &&
                        !reseedGauges &&
                        telemetryChanged &&
                        isBatteryCurrentOnlyChange(previous, next.snapshot)
                    val networkOnly = !next.forcePush &&
                        !reseedGauges &&
                        !telemetryChanged
                    val includeBatteryGauge = reseedGauges ||
                        shouldRedrawBatteryGauge(previous, next.snapshot)
                    val includeRamGauge = reseedGauges ||
                        shouldRedrawRamGauge(previous, next.snapshot)
                    val requiresFullWidgetUpdate = next.fullRefresh ||
                        (!batteryCurrentOnly && !networkOnly && (includeBatteryGauge || includeRamGauge))
                    inFlightWidgetPush = next
                    lastWidgetPushElapsedMs = elapsedClock()
                    lastPushWasBatteryCurrentOnly = batteryCurrentOnly
                    lastPushIncludedBatteryGauge =
                        !batteryCurrentOnly && !networkOnly && includeBatteryGauge
                    lastPushIncludedRamGauge =
                        !batteryCurrentOnly && !networkOnly && includeRamGauge
                    lastPushWasFullRefresh = next.fullRefresh
                    lastPushUsedFullUpdate = requiresFullWidgetUpdate
                    QueuedWidgetDispatch(
                        request = next,
                        netLabel = nextNetLabel,
                        telemetryChanged = telemetryChanged,
                        batteryCurrentOnly = batteryCurrentOnly,
                        networkOnly = networkOnly,
                        includeBatteryGauge = includeBatteryGauge,
                        includeRamGauge = includeRamGauge,
                    )
                }
                if (dispatch == null) continue

                val requiresFullWidgetUpdate = dispatch.request.fullRefresh ||
                    (!dispatch.batteryCurrentOnly && !dispatch.networkOnly &&
                        (dispatch.includeBatteryGauge || dispatch.includeRamGauge))
                try {
                    val customFullPusher = if (requiresFullWidgetUpdate) fullWidgetPusher else null
                    val customPusher = widgetPusher
                    when {
                        customFullPusher != null -> customFullPusher()
                        customPusher != null -> customPusher()
                        requiresFullWidgetUpdate -> CockpitGlanceWidget.updateAllWidgetsOrThrow(
                            context = context,
                            snapshot = dispatch.request.snapshot,
                            network = dispatch.request.network,
                            wifiSsid = dispatch.request.wifiSsid,
                        )
                        else -> CockpitGlanceWidget.pushTelemetryUpdate(
                            context = context,
                            snapshot = dispatch.request.snapshot,
                            batteryCurrentOnly = dispatch.batteryCurrentOnly,
                            network = dispatch.request.network,
                            networkOnly = dispatch.networkOnly,
                            wifiSsid = dispatch.request.wifiSsid,
                            includeBatteryGauge = false,
                            includeRamGauge = false,
                            applyAlarmUpdate = true,
                        )
                    }
                    synchronized(this) {
                        if (widgetPushGeneration != generation) return
                        inFlightWidgetPush = null
                        if (dispatch.telemetryChanged || dispatch.request.forcePush || dispatch.request.fullRefresh) {
                            lastDeliveredSnapshot = nextPushedSnapshotBaseline(
                                previous = lastDeliveredSnapshot,
                                current = dispatch.request.snapshot,
                                batteryCurrentOnly = dispatch.batteryCurrentOnly,
                            )
                        } else if (lastDeliveredSnapshot == null) {
                            lastDeliveredSnapshot = dispatch.request.snapshot
                        }
                        lastDeliveredNetworkLabel = dispatch.netLabel
                        deliveryUncertain = false
                    }
                } catch (cancelled: CancellationException) {
                    synchronized(this) {
                        if (widgetPushGeneration == generation) {
                            inFlightWidgetPush = null
                            deliveryUncertain = true
                            if (dispatch.request.fullRefresh) {
                                pendingWakeFullRefresh = true
                            }
                            widgetPushJob = null
                        }
                    }
                    throw cancelled
                } catch (_: Throwable) {
                    synchronized(this) {
                        if (widgetPushGeneration != generation) return
                        inFlightWidgetPush = null
                        deliveryUncertain = true
                        if (dispatch.request.fullRefresh) {
                            pendingWakeFullRefresh = true
                        }
                        if (queuedWidgetPush == null) {
                            return
                        }
                    }
                }
            }
        } finally {
            synchronized(this) {
                if (widgetPushGeneration == generation) {
                    inFlightWidgetPush = null
                    widgetPushJob = null
                    if (queuedWidgetPush != null && !screenPaused && isScreenInteractive()) {
                        launchWidgetPushWorkerLocked()
                    }
                }
            }
        }
    }

    private fun startSpeedTicker() {
        if (idleConsumers <= 0 || screenPaused || !isScreenInteractive() || speedJob?.isActive == true) return
        if (!baselineStillFresh()) resetSpeedBaseline()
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

    /**
     * Stops the 1 Hz sampler. Screen off and other full stops drop the baseline so traffic while
     * stopped never shows as a burst; a release of the idle pill may keep it for
     * [Tokens.Cockpit.SPEED_SAMPLER_RELEASE_GRACE_MS] so a quick return resumes smoothly.
     */
    private fun stopSpeedTicker(keepBaseline: Boolean = false) {
        speedJob?.cancel()
        speedJob = null
        if (!keepBaseline) resetSpeedBaseline()
    }

    /** True when the last sample is recent enough to measure the next rate against. */
    private fun baselineStillFresh(): Boolean = synchronized(speedLock) {
        lastSampleMs > 0L && lastTxBytes >= 0L && lastRxBytes >= 0L &&
            elapsedClock() - lastSampleMs in 0L..Tokens.Cockpit.SPEED_SAMPLER_RELEASE_GRACE_MS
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
        var speedChanged = false
        _network.update { current ->
            if (current.uploadBytesPerSec == up && current.downloadBytesPerSec == down) {
                current
            } else {
                speedChanged = true
                current.copy(uploadBytesPerSec = up, downloadBytesPerSec = down)
            }
        }
        if (speedChanged && widgetBound && !isHomeCovered && !screenPaused && isScreenInteractive()) {
            // Only the speed is new. The battery, the RAM and the signal are read by the 3 s ticker.
            evaluateNow(batteryIntent = null, pushWidget = true, readAgain = false)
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
                networkRest.lost()
                val active = runCatching { cm.activeNetwork }.getOrNull()
                val caps = if (active != null && active != network) {
                    runCatching { cm.getNetworkCapabilities(active) }.getOrNull()
                } else {
                    null
                }
                onDefaultNetworkCapabilitiesChanged(caps)
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                if (!networkRest.worthReading(network, screenOn = !screenPaused)) return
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

        /** How old the widget may get while another app covers Home. */
        const val COVERED_WIDGET_INTERVAL_MS = 60_000L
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
            val prevBatt = previous.battery
            val currBatt = current.battery
            if (prevBatt.percent != currBatt.percent) return true
            if (prevBatt.isCharging != currBatt.isCharging) return true
            if (CockpitHudBitmapRenderer.batteryThresholdBand(
                    percent = prevBatt.percent,
                    isCharging = prevBatt.isCharging,
                    currentMilliAmps = prevBatt.current.milliAmps,
                    temperatureTenthsC = prevBatt.temperatureTenthsC,
                    alerts = prevBatt.alerts,
                ) != CockpitHudBitmapRenderer.batteryThresholdBand(
                    percent = currBatt.percent,
                    isCharging = currBatt.isCharging,
                    currentMilliAmps = currBatt.current.milliAmps,
                    temperatureTenthsC = currBatt.temperatureTenthsC,
                    alerts = currBatt.alerts,
                )
            ) {
                return true
            }
            return CockpitHudBitmapRenderer.batterySubLabel(
                percent = prevBatt.percent,
                isCharging = prevBatt.isCharging,
                temperatureTenthsC = prevBatt.temperatureTenthsC,
                alerts = prevBatt.alerts,
            ) != CockpitHudBitmapRenderer.batterySubLabel(
                percent = currBatt.percent,
                isCharging = currBatt.isCharging,
                temperatureTenthsC = currBatt.temperatureTenthsC,
                alerts = currBatt.alerts,
            )
        }

        fun shouldRedrawRamGauge(
            previous: TelemetryHudSnapshot?,
            current: TelemetryHudSnapshot,
        ): Boolean {
            if (previous == null) return true
            if (previous.ram.usedPercentText != current.ram.usedPercentText) return true
            val prevBand = CockpitHudBitmapRenderer.ramThresholdBand(previous.ram)
            val currBand = CockpitHudBitmapRenderer.ramThresholdBand(current.ram)
            return prevBand != currBand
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
            if (shouldRedrawBatteryGauge(previous, current)) return true
            if (shouldRedrawRamGauge(previous, current)) return true
            if (signalChangedEnough(previous.signal, current.signal)) return true
            if (previous.alarmCountdownText != current.alarmCountdownText) return true
            if (previous.alarmFormattedTime != current.alarmFormattedTime) return true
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
            if (shouldRedrawBatteryGauge(previous, current)) return true
            if (shouldRedrawRamGauge(previous, current)) return true
            if (previous.alarmCountdownText != current.alarmCountdownText) return true
            if (previous.alarmFormattedTime != current.alarmFormattedTime) return true
            return false
        }

        internal fun isBatteryCurrentOnlyChange(
            previous: TelemetryHudSnapshot?,
            current: TelemetryHudSnapshot,
        ): Boolean {
            if (previous == null) return false
            if (shouldRedrawBatteryGauge(previous, current)) return false
            if (shouldRedrawRamGauge(previous, current)) return false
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
            if (status == -1 || status == BatteryManager.BATTERY_STATUS_UNKNOWN) return null
            return status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        }
    }
}
