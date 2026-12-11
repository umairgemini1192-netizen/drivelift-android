package com.drivelift.app.feature.cockpit

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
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
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetActionReceiver
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetActions
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetModel
import com.drivelift.app.feature.cockpit.widget.MobileSignal
import com.drivelift.app.feature.cockpit.widget.MobileSignalState
import com.drivelift.app.feature.cockpit.widget.WidgetSignalState
import com.drivelift.app.feature.cockpit.widget.WidgetSizeVariant
import com.drivelift.app.feature.cockpit.widget.WifiSignal
import com.drivelift.app.feature.cockpit.widget.WifiSignalState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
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

        try {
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
        } finally {
            monitor.release()
            scope.cancel()
        }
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

        // Verify CockpitOverlayService returns START_STICKY, acquires telemetry once across restarts
        // (including intent = null after LMK process recreation with a bound widget), and releases
        // cleanly on destroy without leaking clients.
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

        // Simulate OS START_STICKY recreation (intent = null) with a bound home widget.
        assertFalse(cockpit.telemetryMonitor.isWidgetBound)
        ShadowSettings.setCanDrawOverlays(true)
        cockpit.prefsRepo.setMasterEnabledAsync(true)
        val appWidgetManager = AppWidgetManager.getInstance(app)
        shadowOf(appWidgetManager).createWidget(CockpitGlanceWidgetReceiver::class.java, R.layout.cockpit_widget_master)
        val recreatedController = Robolectric.buildService(CockpitOverlayService::class.java).create()
        try {
            val recreatedService = recreatedController.get()
            val stickyNull1 = recreatedService.onStartCommand(null, 0, 1)
            val stickyNull2 = recreatedService.onStartCommand(null, 0, 2)
            assertEquals(Service.START_STICKY, stickyNull1)
            assertEquals(Service.START_STICKY, stickyNull2)
            val serviceShadow = shadowOf(recreatedService)
            assertNotNull(serviceShadow.lastForegroundNotification)
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, recreatedService.foregroundServiceType)
            assertFalse(serviceShadow.isForegroundStopped)
            assertEquals(clientsBefore + 2, cockpit.telemetryMonitor.activeClientCount)
            assertTrue(cockpit.telemetryMonitor.isWidgetBound)
            assertTrue(cockpit.telemetryMonitor.hasRegisteredScreenReceiver)
            assertTrue(cockpit.telemetryMonitor.hasRegisteredNetworkCallback)
        } finally {
            recreatedController.destroy()
            cockpit.telemetryMonitor.setWidgetBound(false)
            ShadowSettings.setCanDrawOverlays(false)
            cockpit.prefsRepo.setMasterEnabledAsync(previousMaster)
        }
        assertEquals(clientsBefore, cockpit.telemetryMonitor.activeClientCount)
        assertFalse(cockpit.telemetryMonitor.isWidgetBound)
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
        val receiver = CockpitWidgetActionReceiver()
        try {
            receiver.onReceive(
                app,
                Intent(CockpitWidgetActions.ACTION_REFRESH_TELEMETRY)
                    .putExtra(CockpitWidgetActions.EXTRA_APP_WIDGET_ID, 7),
            )
            assertNotNull(app.graph.cockpit.telemetryMonitor.snapshot.value)
        } finally {
            app.graph.cockpit.telemetryMonitor.setWidgetBound(false)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun queuedGaugeRedrawAndFullRefreshAreNotLostWhenLaterUpdateOverwritesQueue() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var nowMs = 1_000L
        var pct = 80
        var ramUsedGb = 8.0
        var partialPushCount = 0
        var fullPushCount = 0
        val pushZeroStarted = CompletableDeferred<Unit>()
        val releasePushZero = CompletableDeferred<Unit>()
        val phaseTwoStarted = CompletableDeferred<Unit>()
        val releasePhaseTwo = CompletableDeferred<Unit>()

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
                        label = CockpitHudBitmapRenderer.batterySubLabel(pct, isCharging = false),
                        isCharging = false,
                    ),
                    ram = CockpitHudBitmapRenderer.formatRamHudMetric(
                        availBytes = ((12.0 - ramUsedGb) * 1024 * 1024 * 1024).toLong(),
                        totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
                    ),
                    isLoadingInitial = false,
                )
            },
            widgetPusher = {
                partialPushCount++
            },
            fullWidgetPusher = {
                fullPushCount++
                when (fullPushCount) {
                    1 -> {
                        pushZeroStarted.complete(Unit)
                        releasePushZero.await()
                    }
                    3 -> {
                        phaseTwoStarted.complete(Unit)
                        releasePhaseTwo.await()
                    }
                }
            },
            elapsedClock = { nowMs },
        )

        try {
            monitor.acquire()
            scope.runCurrent()
            assertTrue(pushZeroStarted.isCompleted)

            // Phase A (gauge redraw without fullRefresh): Queue update 1 while Push 0 is still in-flight (80% -> 79%).
            nowMs += 3_000L
            pct = 79
            assertTrue(monitor.evaluateNow(pushWidget = true, bypassDebounce = true, fullRefresh = false))

            // Overwrite queued update before Push 0 completes with RAM change (8.0 -> 8.1 GB) and fullRefresh=false.
            ramUsedGb = 8.1
            assertTrue(monitor.evaluateNow(pushWidget = true, bypassDebounce = true, fullRefresh = false))

            // Release Push 0; queued coalesced dispatch compares against delivered baseline (80%, 8.0 GB)
            // and routes through fullWidgetPusher because gauge bitmaps are included.
            releasePushZero.complete(Unit)
            scope.runCurrent()

            assertEquals(0, partialPushCount)
            assertEquals(2, fullPushCount)
            assertTrue("Superseded battery gauge redraw must still be included", monitor.lastPushIncludedBatteryGauge)
            assertTrue("Overwriting RAM gauge redraw must also be included", monitor.lastPushIncludedRamGauge)
            assertFalse(monitor.lastPushWasFullRefresh)
            assertTrue(monitor.lastPushUsedFullUpdate)

            // Phase B (fullRefresh preservation): Block Push 3, then overwrite a queued fullRefresh=true
            // with fullRefresh=false before Push 3 finishes.
            nowMs += 3_000L
            pct = 78
            assertTrue(monitor.evaluateNow(pushWidget = true, bypassDebounce = true, fullRefresh = false))
            scope.runCurrent()
            assertTrue(phaseTwoStarted.isCompleted)

            nowMs += 3_000L
            pct = 77
            assertTrue(monitor.evaluateNow(pushWidget = true, bypassDebounce = true, fullRefresh = true))
            ramUsedGb = 8.4
            assertTrue(monitor.evaluateNow(pushWidget = true, bypassDebounce = true, fullRefresh = false))

            releasePhaseTwo.complete(Unit)
            scope.runCurrent()

            assertEquals(0, partialPushCount)
            assertEquals(4, fullPushCount)
            assertTrue(monitor.lastPushIncludedBatteryGauge)
            assertTrue(monitor.lastPushIncludedRamGauge)
            assertTrue("Overwritten fullRefresh flag must be preserved", monitor.lastPushWasFullRefresh)
            assertTrue(monitor.lastPushUsedFullUpdate)
        } finally {
            if (!releasePushZero.isCompleted) releasePushZero.complete(Unit)
            if (!releasePhaseTwo.isCompleted) releasePhaseTwo.complete(Unit)
            monitor.release()
            scope.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun failedWidgetPushPreservesDeliveredBaselineAndReseedsBothGaugesOnRetry() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var nowMs = 1_000L
        var pct = 80
        var ramUsedGb = 8.0
        var failNextPush = false
        var successCount = 0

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
                        label = CockpitHudBitmapRenderer.batterySubLabel(pct, isCharging = false),
                        isCharging = false,
                    ),
                    ram = CockpitHudBitmapRenderer.formatRamHudMetric(
                        availBytes = ((12.0 - ramUsedGb) * 1024 * 1024 * 1024).toLong(),
                        totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
                    ),
                    isLoadingInitial = false,
                )
            },
            widgetPusher = {
                if (failNextPush) throw IllegalStateException("Simulated AppWidgetManager IPC failure")
                successCount++
            },
            elapsedClock = { nowMs },
        )

        try {
            monitor.acquire()
            scope.runCurrent()
            assertEquals(1, successCount)
            assertFalse(monitor.isDeliveryUncertainForTest)

            // Fail battery % push; delivered baseline stays at 80% / 8.0 GB and deliveryUncertain becomes true.
            failNextPush = true
            nowMs += 3_000L
            pct = 79
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(1, successCount)
            assertTrue(monitor.isDeliveryUncertainForTest)

            // Even if telemetry stays unchanged (or reverts), the next tick retries and reseeds BOTH gauges.
            failNextPush = false
            pct = 80
            nowMs += 3_000L
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(2, successCount)
            assertFalse(monitor.isDeliveryUncertainForTest)
            assertTrue(monitor.lastPushIncludedBatteryGauge)
            assertTrue(monitor.lastPushIncludedRamGauge)
        } finally {
            monitor.release()
            scope.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun screenOffCancellingInFlightGaugePushReseedsBothGaugesOnWake() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var screenOn = true
        var nowMs = 1_000L
        var pct = 80
        var blockSecondPush = false
        val secondPushStarted = CompletableDeferred<Unit>()
        val neverCompletes = CompletableDeferred<Unit>()
        var completedPushes = 0

        val monitor = CockpitTelemetryMonitor(
            context = context,
            scope = scope,
            isScreenInteractive = { screenOn },
            snapshotReader = {
                TelemetryHudSnapshot(
                    battery = BatteryHudMetric(
                        percent = pct,
                        fraction = pct / 100f,
                        valueText = "$pct%",
                        label = CockpitHudBitmapRenderer.batterySubLabel(pct, isCharging = false),
                        isCharging = false,
                    ),
                    ram = CockpitHudBitmapRenderer.formatRamHudMetric(
                        availBytes = 4L * 1024L * 1024L * 1024L,
                        totalBytes = 12L * 1024L * 1024L * 1024L,
                    ),
                    isLoadingInitial = false,
                )
            },
            widgetPusher = {
                if (blockSecondPush) {
                    blockSecondPush = false
                    secondPushStarted.complete(Unit)
                    neverCompletes.await()
                }
                completedPushes++
            },
            elapsedClock = { nowMs },
        )

        try {
            monitor.acquire()
            scope.runCurrent()
            assertEquals(1, completedPushes)

            // Start an 80% -> 79% gauge push, then turn screen off before it completes.
            blockSecondPush = true
            nowMs += 3_000L
            pct = 79
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertTrue(secondPushStarted.isCompleted)

            screenOn = false
            monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_OFF))
            scope.runCurrent()
            assertTrue(monitor.isDeliveryUncertainForTest)
            assertEquals(1, completedPushes)

            // Wake back up (even back at 80%); uncertain delivery reseeds both gauges.
            screenOn = true
            pct = 80
            monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_ON))
            scope.runCurrent()
            assertEquals(2, completedPushes)
            assertFalse(monitor.isDeliveryUncertainForTest)
            assertTrue(monitor.lastPushIncludedBatteryGauge)
            assertTrue(monitor.lastPushIncludedRamGauge)
        } finally {
            if (!neverCompletes.isCompleted) neverCompletes.cancel()
            monitor.release()
            scope.cancel()
        }
    }

    @Test
    fun batteryStatusUnknownAndMissingExtraPreservePriorChargingStateAcrossParserAndSnapshot() {
        val unknownIntent = Intent(Intent.ACTION_BATTERY_CHANGED)
            .putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
            .putExtra(BatteryManager.EXTRA_LEVEL, 80)
            .putExtra(BatteryManager.EXTRA_SCALE, 100)
        val missingStatusIntent = Intent(Intent.ACTION_BATTERY_CHANGED)
            .putExtra(BatteryManager.EXTRA_LEVEL, 80)
            .putExtra(BatteryManager.EXTRA_SCALE, 100)
        val chargingIntent = Intent(Intent.ACTION_BATTERY_CHANGED)
            .putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_CHARGING)
            .putExtra(BatteryManager.EXTRA_LEVEL, 80)
            .putExtra(BatteryManager.EXTRA_SCALE, 100)
        val dischargingIntent = Intent(Intent.ACTION_BATTERY_CHANGED)
            .putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_DISCHARGING)
            .putExtra(BatteryManager.EXTRA_LEVEL, 79)
            .putExtra(BatteryManager.EXTRA_SCALE, 100)

        assertEquals(null, CockpitTelemetryMonitor.extractBatteryChargingFromIntent(unknownIntent))
        assertEquals(null, CockpitTelemetryMonitor.extractBatteryChargingFromIntent(missingStatusIntent))
        assertTrue(CockpitGlanceWidget.readBatteryMetric(context, unknownIntent, lastKnownCharging = true).isCharging)
        assertFalse(CockpitGlanceWidget.readBatteryMetric(context, dischargingIntent, lastKnownCharging = true).isCharging)

        val scope = TestScope(StandardTestDispatcher())
        val monitor = CockpitTelemetryMonitor(
            context = context,
            scope = scope,
            isScreenInteractive = { true },
            widgetPusher = {},
        )
        try {
            monitor.onBatteryOrScreenEvent(chargingIntent)
            assertTrue(monitor.snapshot.value.battery.isCharging)

            // Transient BATTERY_STATUS_UNKNOWN must preserve active charging state in production snapshotReader.
            monitor.onBatteryOrScreenEvent(unknownIntent)
            assertTrue(monitor.snapshot.value.battery.isCharging)

            // Authoritative BATTERY_STATUS_DISCHARGING flips charging back to false.
            monitor.onBatteryOrScreenEvent(dischargingIntent)
            assertFalse(monitor.snapshot.value.battery.isCharging)
        } finally {
            monitor.release()
            scope.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun gaugeBitmapRedrawsRouteThroughFullWidgetUpdateAndTextOnlyUpdatesStayPartial() = runTest {
        val app = context.applicationContext as DriveLiftApp
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        val appWidgetManager = AppWidgetManager.getInstance(app)
        shadowOf(appWidgetManager).createWidget(CockpitGlanceWidgetReceiver::class.java, R.layout.cockpit_widget_master)

        val baseSnap = TelemetryHudSnapshot(
            battery = BatteryHudMetric(
                percent = 80,
                fraction = 0.80f,
                valueText = "80%",
                label = CockpitHudBitmapRenderer.batterySubLabel(80, isCharging = false),
                isCharging = false,
                current = CockpitWidgetModel.formatBatteryCurrentMilliAmps(500L, isCharging = false),
                charge = CockpitWidgetModel.formatBatteryCharge(4_000_000L),
            ),
            ram = CockpitHudBitmapRenderer.formatRamHudMetric(
                availBytes = 4L * 1024L * 1024L * 1024L,
                totalBytes = 12L * 1024L * 1024L * 1024L,
            ),
            isLoadingInitial = false,
        )

        // Direct CockpitGlanceWidget.pushTelemetryUpdate routing verification across all combinations:
        var directPartialCalls = 0
        var directFullCalls = 0
        val recordPartial: (AppWidgetManager, IntArray, android.widget.RemoteViews) -> Unit = { _, _, _ ->
            directPartialCalls++
        }
        val recordFull: (Context, TelemetryHudSnapshot?, com.drivelift.app.feature.cockpit.hardware.IdleNetworkSnapshot?, String?) -> Unit =
            { _, _, _, _ ->
                directFullCalls++
            }

        // Battery gauge only -> full update (zero partiallyUpdateAppWidget calls).
        CockpitGlanceWidget.pushTelemetryUpdate(
            context = app,
            snapshot = baseSnap,
            includeBatteryGauge = true,
            includeRamGauge = false,
            partialUpdater = recordPartial,
            fullUpdater = recordFull,
        )
        assertEquals(0, directPartialCalls)
        assertEquals(1, directFullCalls)

        // RAM gauge only -> full update.
        CockpitGlanceWidget.pushTelemetryUpdate(
            context = app,
            snapshot = baseSnap,
            includeBatteryGauge = false,
            includeRamGauge = true,
            partialUpdater = recordPartial,
            fullUpdater = recordFull,
        )
        assertEquals(0, directPartialCalls)
        assertEquals(2, directFullCalls)

        // Both gauges -> full update.
        CockpitGlanceWidget.pushTelemetryUpdate(
            context = app,
            snapshot = baseSnap,
            includeBatteryGauge = true,
            includeRamGauge = true,
            partialUpdater = recordPartial,
            fullUpdater = recordFull,
        )
        assertEquals(0, directPartialCalls)
        assertEquals(3, directFullCalls)

        // Text-only telemetry update (both gauges false) -> partial update.
        CockpitGlanceWidget.pushTelemetryUpdate(
            context = app,
            snapshot = baseSnap,
            includeBatteryGauge = false,
            includeRamGauge = false,
            partialUpdater = recordPartial,
            fullUpdater = recordFull,
        )
        assertEquals(1, directPartialCalls)
        assertEquals(3, directFullCalls)

        // mA-only update -> partial update.
        CockpitGlanceWidget.pushTelemetryUpdate(
            context = app,
            snapshot = baseSnap,
            batteryCurrentOnly = true,
            includeBatteryGauge = true,
            includeRamGauge = true,
            partialUpdater = recordPartial,
            fullUpdater = recordFull,
        )
        assertEquals(2, directPartialCalls)
        assertEquals(3, directFullCalls)

        // Verify monitor routing: gauge changes call fullWidgetPusher; text-only ticks call partial widgetPusher.
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var nowMs = 1_000L
        var pct = 80
        var ramUsedGb = 8.0
        var currentMa = 500L
        var tempTenthsC = 320
        var partialCount = 0
        var fullCount = 0

        val monitor = CockpitTelemetryMonitor(
            context = app,
            scope = scope,
            isScreenInteractive = { true },
            snapshotReader = {
                TelemetryHudSnapshot(
                    battery = BatteryHudMetric(
                        percent = pct,
                        fraction = pct / 100f,
                        valueText = "$pct%",
                        label = CockpitHudBitmapRenderer.batterySubLabel(pct, isCharging = false),
                        isCharging = false,
                        temperatureTenthsC = tempTenthsC,
                        current = CockpitWidgetModel.formatBatteryCurrentMilliAmps(currentMa, isCharging = false),
                    ),
                    ram = CockpitHudBitmapRenderer.formatRamHudMetric(
                        availBytes = ((12.0 - ramUsedGb) * 1024 * 1024 * 1024).toLong(),
                        totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
                    ),
                    isLoadingInitial = false,
                )
            },
            widgetPusher = { partialCount++ },
            fullWidgetPusher = { fullCount++ },
            elapsedClock = { nowMs },
        )

        try {
            // Initial push draws both gauges -> full update.
            monitor.acquire()
            scope.runCurrent()
            assertEquals(0, partialCount)
            assertEquals(1, fullCount)
            assertTrue(monitor.lastPushUsedFullUpdate)

            // Current-only tick -> partial update only.
            nowMs += 3_000L
            currentMa = 650L
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(1, partialCount)
            assertEquals(1, fullCount)
            assertFalse(monitor.lastPushUsedFullUpdate)

            // Temp-only tick -> partial update only (gauges unchanged).
            nowMs += 3_000L
            tempTenthsC = 330
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(2, partialCount)
            assertEquals(1, fullCount)
            assertFalse(monitor.lastPushUsedFullUpdate)

            // Battery % change alone -> full update.
            nowMs += 3_000L
            pct = 79
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(2, partialCount)
            assertEquals(2, fullCount)
            assertTrue(monitor.lastPushIncludedBatteryGauge)
            assertFalse(monitor.lastPushIncludedRamGauge)
            assertTrue(monitor.lastPushUsedFullUpdate)

            // RAM change alone -> full update.
            nowMs += 3_000L
            ramUsedGb = 8.4
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(2, partialCount)
            assertEquals(3, fullCount)
            assertFalse(monitor.lastPushIncludedBatteryGauge)
            assertTrue(monitor.lastPushIncludedRamGauge)
            assertTrue(monitor.lastPushUsedFullUpdate)
        } finally {
            monitor.release()
            scope.cancel()
        }
    }

    @Test
    fun overlayServiceHandlesForegroundStartNotAllowedOnStickyNullIntentRestartWithoutCrashOrLeak() {
        val app = context.applicationContext as DriveLiftApp
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        val cockpit = app.graph.cockpit
        val previousMaster = cockpit.prefsRepo.isMasterEnabledMirrored()
        ShadowSettings.setCanDrawOverlays(true)
        cockpit.prefsRepo.setMasterEnabledAsync(true)
        val appWidgetManager = AppWidgetManager.getInstance(app)
        shadowOf(appWidgetManager).createWidget(CockpitGlanceWidgetReceiver::class.java, R.layout.cockpit_widget_master)
        cockpit.telemetryMonitor.setWidgetBound(false)
        val clientsBefore = cockpit.telemetryMonitor.activeClientCount

        // Case A: Background sticky null-intent restart denied with ForegroundServiceStartNotAllowedException.
        val deniedController = Robolectric.buildService(CockpitOverlayService::class.java).create()
        try {
            val deniedService = deniedController.get()
            deniedService.startForegroundOverrideForTest = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    throw ForegroundServiceStartNotAllowedException("Simulated Android 14+ FGS denial")
                } else {
                    throw SecurityException("Simulated FGS denial")
                }
            }
            val result = deniedService.onStartCommand(null, 0, 1)
            assertEquals(Service.START_NOT_STICKY, result)
            assertTrue(shadowOf(deniedService).isStoppedBySelf)
            assertEquals(clientsBefore, cockpit.telemetryMonitor.activeClientCount)
            assertFalse(cockpit.telemetryMonitor.isWidgetBound)
        } finally {
            deniedController.destroy()
            cockpit.telemetryMonitor.setWidgetBound(false)
        }
        assertEquals(clientsBefore, cockpit.telemetryMonitor.activeClientCount)

        // Case B: Running service encounters SecurityException on subsequent null-intent restart:
        // releases service acquisition once without underflowing on destroy.
        val fallbackController = Robolectric.buildService(CockpitOverlayService::class.java).create()
        try {
            val service = fallbackController.get()
            assertEquals(Service.START_STICKY, service.onStartCommand(Intent(CockpitOverlayService.ACTION_START), 0, 1))
            assertEquals(clientsBefore + 2, cockpit.telemetryMonitor.activeClientCount)
            assertTrue(cockpit.telemetryMonitor.isWidgetBound)

            service.startForegroundOverrideForTest = {
                throw SecurityException("Simulated foreground promotion denial on sticky restart")
            }
            val deniedResult = service.onStartCommand(null, 0, 2)
            assertEquals(Service.START_NOT_STICKY, deniedResult)
            assertTrue(shadowOf(service).isStoppedBySelf)
            // Service acquisition (-1) released on denial; widget binding (+1) stays clean until unbound.
            assertEquals(clientsBefore + 1, cockpit.telemetryMonitor.activeClientCount)
        } finally {
            fallbackController.destroy()
            cockpit.telemetryMonitor.setWidgetBound(false)
            ShadowSettings.setCanDrawOverlays(false)
            cockpit.prefsRepo.setMasterEnabledAsync(previousMaster)
        }
        assertEquals(clientsBefore, cockpit.telemetryMonitor.activeClientCount)
        assertFalse(cockpit.telemetryMonitor.isWidgetBound)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun screenOffDelayedCancellationAndRapidTogglesDoNotCorruptReplacementWorkerOrOverlapIpc() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var screenOn = true
        var nowMs = 1_000L
        var pct = 80
        var ramUsedGb = 8.0
        var callSeq = 0
        val activeIpc = AtomicInteger(0)
        var maxConcurrent = 0
        val deliveredPcts = mutableListOf<Int>()

        val pushOneEntered = CompletableDeferred<Unit>()
        val releasePushOne = CompletableDeferred<Unit>()
        val pushTwoEntered = CompletableDeferred<Unit>()
        val neverCompletes = CompletableDeferred<Unit>()
        val oldCleanupStarted = CompletableDeferred<Unit>()
        val releaseOldCleanup = CompletableDeferred<Unit>()

        lateinit var monitor: CockpitTelemetryMonitor
        monitor = CockpitTelemetryMonitor(
            context = context,
            scope = scope,
            isScreenInteractive = { screenOn },
            snapshotReader = {
                TelemetryHudSnapshot(
                    battery = BatteryHudMetric(
                        percent = pct,
                        fraction = pct / 100f,
                        valueText = "$pct%",
                        label = CockpitHudBitmapRenderer.batterySubLabel(pct, isCharging = false),
                        isCharging = false,
                    ),
                    ram = CockpitHudBitmapRenderer.formatRamHudMetric(
                        availBytes = ((12.0 - ramUsedGb) * 1024 * 1024 * 1024).toLong(),
                        totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
                    ),
                    isLoadingInitial = false,
                )
            },
            widgetPusher = {
                val seq = ++callSeq
                val concurrent = activeIpc.incrementAndGet()
                if (concurrent > maxConcurrent) {
                    maxConcurrent = concurrent
                }
                try {
                    val snap = monitor.snapshot.value
                    when (seq) {
                        1 -> {
                            pushOneEntered.complete(Unit)
                            releasePushOne.await()
                        }
                        2 -> {
                            pushTwoEntered.complete(Unit)
                            try {
                                neverCompletes.await()
                            } finally {
                                withContext(NonCancellable) {
                                    oldCleanupStarted.complete(Unit)
                                    releaseOldCleanup.await()
                                }
                            }
                        }
                    }
                    deliveredPcts += snap.battery.percent
                } finally {
                    activeIpc.decrementAndGet()
                }
            },
            elapsedClock = { nowMs },
        )

        try {
            monitor.acquire()
            scope.runCurrent()
            assertTrue(pushOneEntered.isCompleted)
            releasePushOne.complete(Unit)
            scope.runCurrent()
            assertEquals(listOf(80), deliveredPcts)

            // Start Push 2 (81%) which will hold a NonCancellable cleanup lock across cancellation.
            nowMs += 3_000L
            pct = 81
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertTrue(pushTwoEntered.isCompleted)

            // Screen turns off while Push 2 is mid-IPC; Push 2 enters delayed NonCancellable cleanup.
            screenOn = false
            monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_OFF))
            scope.runCurrent()
            assertTrue(oldCleanupStarted.isCompleted)

            // Before Push 2's cancellation cleanup finishes, fire wake + rapid OFF->ON->OFF->ON toggles + 83% update.
            screenOn = true
            pct = 82
            monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_ON))
            scope.runCurrent()

            screenOn = false
            monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_OFF))
            screenOn = true
            pct = 83
            ramUsedGb = 8.4
            monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_USER_PRESENT))
            scope.runCurrent()

            // Replacement worker must wait behind retiring worker so concurrent IPC never exceeds 1.
            assertEquals(1, maxConcurrent)
            assertEquals(listOf(80), deliveredPcts)

            // Release Push 2's delayed cancellation cleanup. Old handler must not corrupt or overwrite
            // the replacement worker, which must finish the wake push cleanly.
            releaseOldCleanup.complete(Unit)
            scope.runCurrent()

            assertEquals(1, maxConcurrent)
            assertEquals(listOf(80, 83), deliveredPcts)
            assertFalse(monitor.isDeliveryUncertainForTest)
            assertTrue(monitor.lastPushIncludedBatteryGauge)
            assertTrue(monitor.lastPushIncludedRamGauge)

            // Prove worker bookkeeping remains healthy for subsequent ticks.
            nowMs += 3_000L
            pct = 84
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(listOf(80, 83, 84), deliveredPcts)
            assertEquals(1, maxConcurrent)
        } finally {
            if (!releasePushOne.isCompleted) releasePushOne.complete(Unit)
            if (!neverCompletes.isCompleted) neverCompletes.cancel()
            if (!releaseOldCleanup.isCompleted) releaseOldCleanup.complete(Unit)
            monitor.release()
            scope.cancel()
        }
    }
}
