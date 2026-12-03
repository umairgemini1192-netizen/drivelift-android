package com.drivelift.app.feature.cockpit

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.R
import com.drivelift.app.feature.cockpit.hardware.CockpitQuickControlsController
import com.drivelift.app.feature.cockpit.hardware.CockpitRingerMode
import com.drivelift.app.feature.cockpit.hardware.CockpitTelemetryMonitor
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkKind
import com.drivelift.app.feature.cockpit.hardware.TelemetryHudSnapshot
import com.drivelift.app.feature.cockpit.overlay.CockpitOverlayService
import com.drivelift.app.feature.cockpit.overlay.CockpitWindowBoundsCoordinator
import com.drivelift.app.feature.cockpit.widget.BatteryHudMetric
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidget
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidgetReceiver
import com.drivelift.app.feature.cockpit.widget.CockpitHudBitmapRenderer
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetActions
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetModel
import com.drivelift.app.feature.cockpit.widget.MobileSignal
import com.drivelift.app.feature.cockpit.widget.MobileSignalState
import com.drivelift.app.feature.cockpit.widget.WidgetSignalState
import com.drivelift.app.feature.cockpit.widget.WidgetSizeVariant
import com.drivelift.app.feature.cockpit.widget.WifiSignal
import com.drivelift.app.feature.cockpit.widget.WifiSignalState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CockpitWindowOrderAndTelemetryTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun windowExpandsOnceAndShrinksOnlyAfterCollapseAnimationCompletes() {
        val applyLog = mutableListOf<Triple<Int, Int, Int>>()
        val coordinator = CockpitWindowBoundsCoordinator { params ->
            applyLog.add(Triple(params.width, params.height, params.blurBehindRadius))
        }
        val params = coordinator.createBaseLayoutParams(
            windowType = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            cutoutTopPx = 96,
        )

        assertEquals(WindowManager.LayoutParams.WRAP_CONTENT, params.width)
        assertEquals(WindowManager.LayoutParams.WRAP_CONTENT, params.height)
        assertEquals(CockpitWindowBoundsCoordinator.WindowSpan.COLLAPSED_WRAP, coordinator.currentSpan)

        // Expand immediately promotes window ONCE to MATCH_PARENT x MATCH_PARENT at cutoutTopPx.
        val expandedChanged = coordinator.onStateChanged(
            params = params,
            isExpanded = true,
            inlineReplyOpen = false,
            cutoutTopPx = 96,
            offsetXPx = 12,
            offsetYPx = 8,
        )
        assertTrue(expandedChanged)
        assertEquals(1, applyLog.size)
        assertEquals(WindowManager.LayoutParams.MATCH_PARENT, params.width)
        assertEquals(WindowManager.LayoutParams.MATCH_PARENT, params.height)
        assertEquals(96, params.y)
        assertEquals(CockpitWindowBoundsCoordinator.WindowSpan.FULL_SCREEN_OVERLAY, coordinator.currentSpan)

        // No redundant layout updates during animation frames.
        assertFalse(
            coordinator.onStateChanged(
                params = params,
                isExpanded = true,
                inlineReplyOpen = false,
                cutoutTopPx = 96,
                offsetXPx = 12,
                offsetYPx = 8,
            ),
        )
        assertEquals(1, applyLog.size)

        // Requesting collapse MUST NOT shrink WindowManager bounds before the spring finishes.
        coordinator.onStateChanged(
            params = params,
            isExpanded = false,
            inlineReplyOpen = false,
            cutoutTopPx = 96,
            offsetXPx = 12,
            offsetYPx = 8,
        )
        assertEquals(WindowManager.LayoutParams.MATCH_PARENT, params.width)
        assertEquals(WindowManager.LayoutParams.MATCH_PARENT, params.height)
        assertEquals(CockpitWindowBoundsCoordinator.WindowSpan.FULL_SCREEN_OVERLAY, coordinator.currentSpan)

        // Only after Compose collapse animation finishes does window shrink back to WRAP_CONTENT.
        val shrunk = coordinator.onCollapseAnimationFinished(
            params = params,
            cutoutTopPx = 96,
            offsetXPx = 12,
            offsetYPx = 8,
        )
        assertTrue(shrunk)
        assertEquals(WindowManager.LayoutParams.WRAP_CONTENT, params.width)
        assertEquals(WindowManager.LayoutParams.WRAP_CONTENT, params.height)
        assertEquals(0, params.blurBehindRadius)
        assertEquals(CockpitWindowBoundsCoordinator.WindowSpan.COLLAPSED_WRAP, coordinator.currentSpan)
    }

    @Test
    fun telemetryDeltaFilterRequiresMeaningfulBatteryChargingOrRamChange() {
        val base = TelemetryHudSnapshot(
            battery = BatteryHudMetric(percent = 72, fraction = 0.72f, valueText = "72%", isCharging = false),
            ram = CockpitHudBitmapRenderer.formatRamHudMetric(
                availBytes = (4.0 * 1024 * 1024 * 1024).toLong(),
                totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
            ),
            isLoadingInitial = false,
        )
        assertTrue(CockpitTelemetryMonitor.shouldPushWidgetUpdate(null, base))
        assertFalse(CockpitTelemetryMonitor.shouldPushWidgetUpdate(base, base.copy()))

        // Small RAM fluctuation (< 0.1 GB) does not wake widget.
        val tinyRamDrift = base.copy(
            ram = base.ram.copy(usedGb = base.ram.usedGb + 0.04),
        )
        assertFalse(CockpitTelemetryMonitor.shouldPushWidgetUpdate(base, tinyRamDrift))

        // RAM delta >= 0.1 GB triggers push.
        val realRamDelta = base.copy(
            ram = base.ram.copy(usedGb = base.ram.usedGb + 0.15),
        )
        assertTrue(CockpitTelemetryMonitor.shouldPushWidgetUpdate(base, realRamDelta))

        // Battery % or charging toggle triggers push immediately.
        assertTrue(
            CockpitTelemetryMonitor.shouldPushWidgetUpdate(
                base,
                base.copy(battery = base.battery.copy(percent = 71, valueText = "71%")),
            ),
        )
        assertTrue(
            CockpitTelemetryMonitor.shouldPushWidgetUpdate(
                base,
                base.copy(battery = base.battery.copy(isCharging = true, label = "CHRG")),
            ),
        )

        // Charge counter (mAh) delta >= 1 mAh triggers push; unchanged mAh does not.
        val withCharge = base.copy(
            battery = base.battery.copy(charge = CockpitWidgetModel.formatBatteryCharge(4_000_000L)),
        )
        assertFalse(
            CockpitTelemetryMonitor.shouldPushWidgetUpdate(
                withCharge,
                withCharge.copy(
                    battery = withCharge.battery.copy(
                        charge = CockpitWidgetModel.formatBatteryCharge(4_000_500L),
                    ),
                ),
            ),
        )
        assertTrue(
            CockpitTelemetryMonitor.shouldPushWidgetUpdate(
                withCharge,
                withCharge.copy(
                    battery = withCharge.battery.copy(
                        charge = CockpitWidgetModel.formatBatteryCharge(4_001_000L),
                    ),
                ),
            ),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun telemetryMonitorPausesTickerWhenScreenOffAndResumesOnScreenOn() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var screenOn = true
        var currentRamUsed = 8.0
        var batteryPct = 80
        var charging = false
        var pushCount = 0

        val monitor = CockpitTelemetryMonitor(
            context = context,
            scope = scope,
            isScreenInteractive = { screenOn },
            snapshotReader = { intent ->
                val chargingFlag = CockpitTelemetryMonitor.extractBatteryChargingFromIntent(intent)
                if (chargingFlag != null) charging = chargingFlag
                val pctFromIntent = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, batteryPct) ?: batteryPct
                batteryPct = pctFromIntent
                TelemetryHudSnapshot(
                    battery = BatteryHudMetric(
                        percent = batteryPct,
                        fraction = batteryPct / 100f,
                        valueText = "$batteryPct%",
                        label = CockpitHudBitmapRenderer.batterySubLabel(batteryPct, charging),
                        isCharging = charging,
                    ),
                    ram = CockpitHudBitmapRenderer.formatRamHudMetric(
                        availBytes = ((12.0 - currentRamUsed) * 1024 * 1024 * 1024).toLong(),
                        totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
                    ),
                    isLoadingInitial = false,
                )
            },
            widgetPusher = { pushCount++ },
        )

        monitor.acquire()
        scope.runCurrent()
        assertEquals(1, pushCount)

        // 20s tick with unchanged values produces zero extra widget pushes.
        scope.advanceTimeBy(20_000L)
        scope.runCurrent()
        assertEquals(1, pushCount)

        // 20s tick while screen is on and RAM changed >= 0.1 GB pushes widget update.
        currentRamUsed = 8.4
        scope.advanceTimeBy(20_000L)
        scope.runCurrent()
        assertEquals(2, pushCount)

        // Screen turns off -> ticker stops even if RAM changes while asleep.
        screenOn = false
        monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_OFF))
        currentRamUsed = 9.5
        scope.advanceTimeBy(60_000L)
        scope.runCurrent()
        assertEquals(2, pushCount)

        // Power events update the snapshot but do not push while the screen is off.
        monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_POWER_CONNECTED))
        scope.runCurrent()
        assertEquals(2, pushCount)

        // Screen on refreshes immediately & restarts ticker.
        screenOn = true
        batteryPct = 82
        monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_ON))
        scope.runCurrent()
        assertEquals(3, pushCount)

        monitor.release()
    }

    @Test
    fun ringerModeStateMachineMonthlyFormatterSsidAndBluetoothHelpersWorkCleanly() {
        assertEquals(CockpitRingerMode.VIBRATE, CockpitQuickControlsController.nextRingerMode(CockpitRingerMode.NORMAL))
        assertEquals(CockpitRingerMode.SILENT, CockpitQuickControlsController.nextRingerMode(CockpitRingerMode.VIBRATE))
        assertEquals(CockpitRingerMode.NORMAL, CockpitQuickControlsController.nextRingerMode(CockpitRingerMode.SILENT))

        assertEquals("0 MB / mo", CockpitQuickControlsController.formatMonthlyDataUsage(0L))
        assertEquals("420 MB / mo", CockpitQuickControlsController.formatMonthlyDataUsage(420L * 1024L * 1024L))
        val gbBytes = (14.2 * 1024.0 * 1024.0 * 1024.0).toLong()
        assertEquals("14.2 GB / mo", CockpitQuickControlsController.formatMonthlyDataUsage(gbBytes))

        assertEquals(
            "StormFiber-46B6-5G",
            CockpitQuickControlsController.sanitizeSsid("\"StormFiber-46B6-5G\"", true, true, true),
        )
        assertEquals(
            "Wi-Fi connected",
            CockpitQuickControlsController.sanitizeSsid("<unknown ssid>", true, true, true),
        )
        assertEquals(
            "Wi-Fi connected",
            CockpitQuickControlsController.sanitizeSsid("\"StormFiber\"", true, true, false),
        )
        assertEquals(
            "Wi-Fi Off",
            CockpitQuickControlsController.sanitizeSsid("\"StormFiber\"", false, false, true),
        )
        assertEquals(
            "Wi-Fi Off",
            CockpitQuickControlsController.sanitizeSsid("\"StormFiber\"", true, false, true),
        )

        assertEquals("2 connected", CockpitQuickControlsController.formatBluetoothStatus(true, true, 2))
        assertEquals("1 connected", CockpitQuickControlsController.formatBluetoothStatus(true, true, 1))
        assertEquals("On", CockpitQuickControlsController.formatBluetoothStatus(true, true, 0))
        assertEquals("Off", CockpitQuickControlsController.formatBluetoothStatus(false, true, 2))
        assertEquals("Grant access", CockpitQuickControlsController.formatBluetoothStatus(true, false, 1))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun discreteEventsCoalesceWithin250MsWithoutDroppingFinalStateAndCancelOnScreenOff() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var screenOn = true
        var nowMs = 1_000L
        var batteryPct = 70
        var charging = false
        val pushedStates = mutableListOf<Pair<Int, Boolean>>()

        lateinit var monitor: CockpitTelemetryMonitor
        monitor = CockpitTelemetryMonitor(
            context = context,
            scope = scope,
            isScreenInteractive = { screenOn },
            snapshotReader = { intent ->
                val chargingFlag = CockpitTelemetryMonitor.extractBatteryChargingFromIntent(intent)
                if (chargingFlag != null) charging = chargingFlag
                val pctFromIntent = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, batteryPct) ?: batteryPct
                batteryPct = pctFromIntent
                TelemetryHudSnapshot(
                    battery = BatteryHudMetric(
                        percent = batteryPct,
                        fraction = batteryPct / 100f,
                        valueText = "$batteryPct%",
                        label = CockpitHudBitmapRenderer.batterySubLabel(batteryPct, charging),
                        isCharging = charging,
                    ),
                    ram = CockpitHudBitmapRenderer.formatRamHudMetric(
                        availBytes = 4L * 1024L * 1024L * 1024L,
                        totalBytes = 12L * 1024L * 1024L * 1024L,
                    ),
                    isLoadingInitial = false,
                )
            },
            widgetPusher = {
                val snap = monitor.snapshot.value
                pushedStates += snap.battery.percent to snap.battery.isCharging
            },
            elapsedClock = { nowMs },
        )

        try {
            monitor.acquire()
            scope.runCurrent()
            assertEquals(listOf(70 to false), pushedStates)

            // Burst of discrete events inside 250ms coalesces to ONE push carrying final state (72%, charging=true).
            monitor.onBatteryOrScreenEvent(
                Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, 71),
            )
            nowMs += 80L
            scope.advanceTimeBy(80L)
            monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_POWER_CONNECTED))
            nowMs += 80L
            scope.advanceTimeBy(80L)
            monitor.onBatteryOrScreenEvent(
                Intent(Intent.ACTION_BATTERY_CHANGED)
                    .putExtra(BatteryManager.EXTRA_LEVEL, 72)
                    .putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_CHARGING),
            )
            scope.runCurrent()
            assertEquals(1, pushedStates.size)
            assertTrue(monitor.isDiscreteDebouncePending)

            // Advancing past 250ms flushes once with the exact final state.
            nowMs += 250L
            scope.advanceTimeBy(250L)
            scope.runCurrent()
            assertEquals(listOf(70 to false, 72 to true), pushedStates)
            assertFalse(monitor.isDiscreteDebouncePending)

            // A pending discrete push is cancelled immediately if the screen turns off before 250ms elapses,
            // and ACTION_USER_PRESENT triggers an immediate refresh + resumes ticker.
            monitor.onBatteryOrScreenEvent(
                Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, 73),
            )
            assertTrue(monitor.isDiscreteDebouncePending)
            screenOn = false
            monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_OFF))
            nowMs += 1_000L
            scope.advanceTimeBy(1_000L)
            scope.runCurrent()
            assertFalse(monitor.isDiscreteDebouncePending)
            assertFalse(monitor.isTelemetryTickerActive)
            assertEquals(2, pushedStates.size)

            screenOn = true
            batteryPct = 74
            monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_USER_PRESENT))
            scope.runCurrent()
            assertTrue(monitor.isTelemetryTickerActive)
            assertEquals(listOf(70 to false, 72 to true, 74 to true), pushedStates)
        } finally {
            monitor.release()
            scope.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun volatileSignalTemperatureAndGaugeSkipFlagsTrackMeaningfulDeltasOnly() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var nowMs = 1_000L
        var pct = 80
        var charging = false
        var tempTenthsC = 320
        var lteDbm = -95
        var ramUsedGb = 6.0
        var pushCount = 0

        val monitor = CockpitTelemetryMonitor(
            context = context,
            scope = scope,
            isScreenInteractive = { true },
            snapshotReader = {
                TelemetryHudSnapshot(
                    battery = BatteryHudMetric(
                        percent = pct,
                        fraction = pct / 100f,
                        valueText = "$pct%",
                        label = CockpitHudBitmapRenderer.batterySubLabel(pct, charging),
                        isCharging = charging,
                        temperatureTenthsC = tempTenthsC,
                    ),
                    ram = CockpitHudBitmapRenderer.formatRamHudMetric(
                        availBytes = ((12.0 - ramUsedGb) * 1024 * 1024 * 1024).toLong(),
                        totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
                    ),
                    isLoadingInitial = false,
                    signal = WidgetSignalState(
                        mobile = MobileSignal(MobileSignalState.CONNECTED, level = 3, dbm = lteDbm, networkType = "LTE"),
                        wifi = WifiSignal(WifiSignalState.CONNECTED, rssi = -55),
                    ),
                )
            },
            widgetPusher = { pushCount++ },
            elapsedClock = { nowMs },
        )

        try {
            monitor.acquire()
            scope.runCurrent()
            assertEquals(1, pushCount)
            assertTrue(monitor.lastPushIncludedBatteryGauge)
            assertTrue(monitor.lastPushIncludedRamGauge)

            // Sub-threshold LTE dBm (-1 dBm) and temp (+0.2 C) do not trigger a push.
            nowMs += 3_000L
            lteDbm = -96
            tempTenthsC = 322
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(1, pushCount)

            // >= 2 dBm LTE shift pushes partial update while SKIPPING unchanged battery + RAM gauge bitmaps.
            nowMs += 3_000L
            lteDbm = -99
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(2, pushCount)
            assertFalse(monitor.lastPushIncludedBatteryGauge)
            assertFalse(monitor.lastPushIncludedRamGauge)

            // >= 0.5 C battery temperature delta pushes while still skipping unchanged gauge bitmaps.
            nowMs += 3_000L
            tempTenthsC = 330
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(3, pushCount)
            assertFalse(monitor.lastPushIncludedBatteryGauge)
            assertFalse(monitor.lastPushIncludedRamGauge)

            // Battery threshold crossing (charging = true) redraws battery gauge only.
            nowMs += 3_000L
            charging = true
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(4, pushCount)
            assertTrue(monitor.lastPushIncludedBatteryGauge)
            assertFalse(monitor.lastPushIncludedRamGauge)
        } finally {
            monitor.release()
            scope.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun monitorAndOverlayServiceRestartIdempotencyPreventsDuplicateReceiversAndReturnsSticky() {
        val app = context.applicationContext as DriveLiftApp
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        val cockpit = app.graph.cockpit

        val scope = TestScope(StandardTestDispatcher())
        val isolatedMonitor = CockpitTelemetryMonitor(
            context = app,
            scope = scope,
            isScreenInteractive = { true },
            snapshotReader = { TelemetryHudSnapshot(isLoadingInitial = false) },
            widgetPusher = {},
        )
        try {
            isolatedMonitor.setWidgetBound(true)
            isolatedMonitor.setWidgetBound(true)
            isolatedMonitor.acquire()
            assertTrue(isolatedMonitor.hasRegisteredScreenReceiver)
            assertTrue(isolatedMonitor.hasRegisteredNetworkCallback)
            assertEquals(2, isolatedMonitor.activeClientCount)
            isolatedMonitor.release()
            isolatedMonitor.setWidgetBound(false)
            isolatedMonitor.setWidgetBound(false)
            assertFalse(isolatedMonitor.hasRegisteredScreenReceiver)
            assertFalse(isolatedMonitor.hasRegisteredNetworkCallback)
            assertEquals(0, isolatedMonitor.activeClientCount)
        } finally {
            isolatedMonitor.release()
            isolatedMonitor.setWidgetBound(false)
            scope.cancel()
        }

        // Verify CockpitOverlayService returns START_STICKY, acquires telemetry once across restarts,
        // and releases cleanly on destroy without leaking clients.
        val previousMaster = cockpit.prefsRepo.isMasterEnabledMirrored()
        ShadowSettings.setCanDrawOverlays(true)
        cockpit.prefsRepo.setMasterEnabledAsync(true)
        val clientsBefore = cockpit.telemetryMonitor.activeClientCount
        val controller = Robolectric.buildService(CockpitOverlayService::class.java).create()
        try {
            val service = controller.get()
            val sticky1 = service.onStartCommand(Intent(CockpitOverlayService.ACTION_START), 0, 1)
            val sticky2 = service.onStartCommand(Intent(CockpitOverlayService.ACTION_START), 0, 2)
            assertEquals(Service.START_STICKY, sticky1)
            assertEquals(Service.START_STICKY, sticky2)
            assertEquals(clientsBefore + 1, cockpit.telemetryMonitor.activeClientCount)
            assertTrue(cockpit.telemetryMonitor.hasRegisteredScreenReceiver)
        } finally {
            controller.destroy()
            ShadowSettings.setCanDrawOverlays(false)
            cockpit.prefsRepo.setMasterEnabledAsync(previousMaster)
        }
        assertEquals(clientsBefore, cockpit.telemetryMonitor.activeClientCount)
    }

    @Test
    fun widgetRendersMinuteAlarmWithoutChronometerAndExposesTapToRefreshRecoveryHook() {
        val app = context.applicationContext as DriveLiftApp
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        val nowMs = 1_795_280_000_000L
        val rv = CockpitGlanceWidget.buildPreviewRemoteViewsForVariant(
            context = app,
            variant = WidgetSizeVariant.NORMAL,
            nowMs = nowMs,
        )
        val container = FrameLayout(app)
        val inflated = rv.apply(app, container)
        val chronometer = inflated.findViewById<View>(R.id.cockpit_alarm_chronometer)
        val staticCountdown = inflated.findViewById<TextView>(R.id.cockpit_alarm_static_countdown)
        assertEquals(View.GONE, chronometer.visibility)
        assertEquals(View.VISIBLE, staticCountdown.visibility)
        assertEquals("in 6h 40m", staticCountdown.text.toString())

        // Tap-to-refresh slot has a unique request code distinct from all interactive button slots.
        val refreshCode = CockpitWidgetActions.requestCodeFor(7, CockpitWidgetActions.SLOT_GAUGES_REFRESH)
        val otherCodes = (1..13).map { CockpitWidgetActions.requestCodeFor(7, it) }.toSet()
        assertFalse(otherCodes.contains(refreshCode))

        // Receiving ACTION_REFRESH_TELEMETRY re-binds telemetry cleanly without throwing.
        val receiver = CockpitGlanceWidgetReceiver()
        receiver.onReceive(
            app,
            Intent(CockpitWidgetActions.ACTION_REFRESH_TELEMETRY)
                .putExtra(CockpitWidgetActions.EXTRA_APP_WIDGET_ID, 7),
        )
        assertNotNull(app.graph.cockpit.telemetryMonitor.snapshot.value)
        app.graph.cockpit.telemetryMonitor.setWidgetBound(false)
    }
}
