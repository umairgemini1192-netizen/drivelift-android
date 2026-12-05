package com.drivelift.app.feature.cockpit

import android.app.AlarmManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.Graph
import com.drivelift.app.R
import com.drivelift.app.feature.cockpit.hardware.CockpitTelemetryMonitor
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkKind
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkSnapshot
import com.drivelift.app.feature.cockpit.hardware.NextAlarmFormatter
import com.drivelift.app.feature.cockpit.hardware.TelemetryHudSnapshot
import com.drivelift.app.feature.cockpit.notifications.DriveLiftTelemetrySummary
import com.drivelift.app.feature.cockpit.ui.CockpitMasterWidgetCard
import com.drivelift.app.feature.cockpit.widget.BatteryHudMetric
import com.drivelift.app.feature.cockpit.widget.CockpitAlarmSyncReceiver
import com.drivelift.app.feature.cockpit.widget.CockpitBootReceiver
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidget
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidgetReceiver
import com.drivelift.app.feature.cockpit.widget.CockpitHudBitmapRenderer
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetModel
import com.drivelift.app.feature.cockpit.widget.MobileSignal
import com.drivelift.app.feature.cockpit.widget.MobileSignalState
import com.drivelift.app.feature.cockpit.widget.RamHudMetric
import com.drivelift.app.feature.cockpit.widget.WidgetSignalState
import com.drivelift.app.feature.cockpit.widget.WidgetSizeVariant
import com.drivelift.app.feature.cockpit.widget.WifiSignal
import com.drivelift.app.feature.cockpit.widget.WifiSignalState
import com.drivelift.app.ui.DriveLiftTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Verifies real-time background widget KPI updates (no activity, no tap), post-boot arming,
 * missing-data dash placeholders, and 1:1 parity between the Home Screen widget and Cockpit screen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CockpitWidgetRealtimeKpisTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: DriveLiftApp get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
        RuntimeEnvironment.setFontScale(1f)
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun tearDown() {
        RuntimeEnvironment.setFontScale(1f)
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
        runCatching { Graph.get(app).cockpit.telemetryMonitor.setWidgetBound(false) }
        runCatching { Graph.get(app).cockpit.prefsRepo.setMasterEnabledAsync(false) }
    }

    private fun bindFakeWidget(): Pair<AppWidgetManager, Int> {
        val manager = AppWidgetManager.getInstance(app)
        val shadowManager = shadowOf(manager)
        val widgetId = shadowManager.createWidget(
            CockpitGlanceWidgetReceiver::class.java,
            R.layout.cockpit_widget_tall,
        )
        return manager to widgetId
    }

    private fun inflate(views: RemoteViews): View {
        val parent = FrameLayout(app)
        return views.apply(app, parent)
    }

    private fun textOf(root: View, id: Int): String =
        root.findViewById<TextView>(id).text?.toString().orEmpty()

    private fun descOf(root: View, id: Int): String =
        root.findViewById<View>(id).contentDescription?.toString().orEmpty()

    // ------------------------------------------------------------------ GAP 1: Boot arming

    @Test
    fun bootReceiverManifestAndNoOpWhenNeitherWidgetNorIslandEnabled() {
        val manifestPerms = app.packageManager.getPackageInfo(
            app.packageName,
            android.content.pm.PackageManager.GET_PERMISSIONS,
        ).requestedPermissions?.toList().orEmpty()
        assertTrue(manifestPerms.contains(android.Manifest.permission.RECEIVE_BOOT_COMPLETED))

        val receiverInfo = app.packageManager.queryBroadcastReceivers(
            Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(app.packageName),
            0,
        )
        assertTrue(
            receiverInfo.any {
                it.activityInfo.name == CockpitBootReceiver::class.java.name
            },
        )

        val cockpit = Graph.get(app).cockpit
        cockpit.prefsRepo.setMasterEnabledAsync(false)
        CockpitBootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertFalse(cockpit.telemetryMonitor.isTelemetryTickerActive)
        assertFalse(cockpit.telemetryMonitor.isSpeedTickerActive)
    }

    @Test
    fun bootReceiverArmsMonitorWhileScreenOffWithoutStartingTickersUntilScreenOn() {
        val powerManager = app.getSystemService(android.os.PowerManager::class.java)
        shadowOf(powerManager).setIsInteractive(false)
        bindFakeWidget()

        CockpitBootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))

        val cockpit = Graph.get(app).cockpit
        // Screen is off: monitor must be armed without running tickers.
        assertFalse(cockpit.telemetryMonitor.isTelemetryTickerActive)
        assertFalse(cockpit.telemetryMonitor.isSpeedTickerActive)

        // First screen-on wakes tickers and pushes telemetry.
        shadowOf(powerManager).setIsInteractive(true)
        cockpit.telemetryMonitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_ON))
        assertTrue(cockpit.telemetryMonitor.isTelemetryTickerActive)
        assertTrue(cockpit.telemetryMonitor.isSpeedTickerActive)
    }

    // ------------------------------------------------------------------ GAP 2: Background KPIs

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun batteryPercentChargingCurrentChargeAndRamUpdateInBackgroundWithoutTap() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var batteryPct = 80
        var charging = false
        var currentMicroAmps = -510_000L
        var chargeMicroAmpHours = 4_000_000L
        var ramUsedGb = 8.0
        var pushedViews: RemoteViews? = null
        var lastBatteryCurrentOnly = false

        val monitor = CockpitTelemetryMonitor(
            context = app,
            scope = scope,
            isScreenInteractive = { true },
            snapshotReader = { intent ->
                CockpitTelemetryMonitor.extractBatteryChargingFromIntent(intent)?.let { charging = it }
                TelemetryHudSnapshot(
                    battery = BatteryHudMetric(
                        percent = batteryPct,
                        fraction = batteryPct / 100f,
                        valueText = "$batteryPct%",
                        label = CockpitHudBitmapRenderer.batterySubLabel(batteryPct, charging),
                        isCharging = charging,
                        current = CockpitWidgetModel.formatBatteryCurrent(currentMicroAmps, charging),
                        charge = CockpitWidgetModel.formatBatteryCharge(chargeMicroAmpHours),
                    ),
                    ram = CockpitHudBitmapRenderer.formatRamHudMetric(
                        availBytes = ((12.0 - ramUsedGb) * 1024 * 1024 * 1024).toLong(),
                        totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
                    ),
                    isLoadingInitial = false,
                )
            },
            signalReader = { CockpitSignalModelSample.connected },
            widgetPusher = {
                lastBatteryCurrentOnly = monitorBatteryCurrentOnlyPlaceholder()
                pushedViews = CockpitGlanceWidget.buildTelemetryPartialRemoteViews(
                    context = app,
                    battery = BatteryHudMetric(
                        percent = batteryPct,
                        fraction = batteryPct / 100f,
                        valueText = "$batteryPct%",
                        label = CockpitHudBitmapRenderer.batterySubLabel(batteryPct, charging),
                        isCharging = charging,
                        current = CockpitWidgetModel.formatBatteryCurrent(currentMicroAmps, charging),
                        charge = CockpitWidgetModel.formatBatteryCharge(chargeMicroAmpHours),
                    ),
                    ram = CockpitHudBitmapRenderer.formatRamHudMetric(
                        availBytes = ((12.0 - ramUsedGb) * 1024 * 1024 * 1024).toLong(),
                        totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
                    ),
                    signal = CockpitSignalModelSample.connected,
                )
            },
        )

        monitor.acquire()
        scope.runCurrent()
        val initialRoot = inflate(pushedViews!!)
        assertEquals("Battery 80%", descOf(initialRoot, R.id.cockpit_widget_battery_gauge))
        assertEquals("-510 mA", textOf(initialRoot, R.id.cockpit_widget_battery_current))
        assertEquals("4,000 mAh", textOf(initialRoot, R.id.cockpit_widget_battery_charge))
        assertEquals("8.0/12G", textOf(initialRoot, R.id.cockpit_widget_ram_used))
        assertEquals("4.0G free", textOf(initialRoot, R.id.cockpit_widget_ram_free))

        // KPI 1: Battery % changes in background.
        batteryPct = 78
        scope.advanceTimeBy(2_000L)
        scope.runCurrent()
        assertEquals("Battery 78%", descOf(inflate(pushedViews!!), R.id.cockpit_widget_battery_gauge))

        // KPI 2: Charging state flips in background.
        currentMicroAmps = 2_450_000L
        monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_POWER_CONNECTED))
        scope.runCurrent()
        val chrgRoot = inflate(pushedViews!!)
        assertEquals("+2,450 mA", textOf(chrgRoot, R.id.cockpit_widget_battery_current))
        assertTrue(monitor.snapshot.value.battery.isCharging)
        assertEquals("CHRG", monitor.snapshot.value.battery.label)

        // KPI 3: Battery current mA changes >= 10 mA in background (partial current-only push).
        currentMicroAmps = 1_800_000L
        scope.advanceTimeBy(2_000L)
        scope.runCurrent()
        assertTrue(monitor.lastPushWasBatteryCurrentOnly)
        assertEquals("+1,800 mA", textOf(inflate(pushedViews!!), R.id.cockpit_widget_battery_current))

        // KPI 4: Battery charge mAh changes >= 1 mAh in background.
        chargeMicroAmpHours = 4_012_000L
        scope.advanceTimeBy(2_000L)
        scope.runCurrent()
        assertEquals("4,012 mAh", textOf(inflate(pushedViews!!), R.id.cockpit_widget_battery_charge))

        // KPI 5 & 6: RAM used %, used GB, and free GB change in background.
        ramUsedGb = 9.0
        scope.advanceTimeBy(2_000L)
        scope.runCurrent()
        val ramRoot = inflate(pushedViews!!)
        assertFalse(monitor.lastPushWasBatteryCurrentOnly)
        assertEquals("9.0/12G", textOf(ramRoot, R.id.cockpit_widget_ram_used))
        assertEquals("3.0G free", textOf(ramRoot, R.id.cockpit_widget_ram_free))
        assertEquals("75%", monitor.snapshot.value.ram.usedPercentText)

        assertFalse(lastBatteryCurrentOnly)
        monitor.release()
    }

    private fun monitorBatteryCurrentOnlyPlaceholder(): Boolean = false

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun networkChipAndSignalChipUpdateInBackgroundWithoutTap() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var clockMs = 1_000L
        var txBytes = 0L
        var rxBytes = 0L
        var netKind = IdleNetworkKind.WIFI
        var telephonyType: Int? = null
        var wifiSsid: String? = "HomeFiber"
        var currentSignal = CockpitSignalModelSample.connected
        var pushCount = 0

        val monitor = CockpitTelemetryMonitor(
            context = app,
            scope = scope,
            isScreenInteractive = { true },
            snapshotReader = {
                TelemetryHudSnapshot(
                    battery = BatteryHudMetric(80, 0.8f, "80%"),
                    ram = CockpitHudBitmapRenderer.formatRamHudMetric(4L shl 30, 12L shl 30),
                    isLoadingInitial = false,
                )
            },
            trafficReader = { txBytes to rxBytes },
            networkReader = { netKind to telephonyType },
            elapsedClock = { clockMs },
            signalReader = { currentSignal },
            wifiSsidProvider = { wifiSsid },
            widgetPusher = { pushCount++ },
        )

        monitor.setWidgetBound(true)
        scope.runCurrent()
        val initialPushes = pushCount

        // KPI 7: Traffic arrives -> speed ticker updates _network and pushes widget.
        clockMs = 2_000L
        scope.advanceTimeBy(1_000L)
        scope.runCurrent() // baseline sample

        clockMs = 3_000L
        txBytes = 64L * 1024L
        rxBytes = 512L * 1024L
        scope.advanceTimeBy(1_000L)
        scope.runCurrent()
        assertTrue(pushCount > initialPushes)
        val netLabel = CockpitGlanceWidget.formatWidgetNetworkSpeed(monitor.network.value, wifiSsid = wifiSsid)
        assertTrue(netLabel.startsWith("HomeFiber"))
        assertTrue(netLabel.contains("\u2193"))
        assertTrue(netLabel.contains("\u2191"))

        val netViews = CockpitGlanceWidget.buildNetworkPartialRemoteViews(
            context = app,
            network = monitor.network.value,
            wifiSsid = wifiSsid,
        )
        assertEquals(netLabel, textOf(inflate(netViews), R.id.cockpit_widget_net_speed))

        // Network kind switches Wi-Fi -> Offline in background.
        val beforeOfflinePushes = pushCount
        clockMs = 6_000L
        netKind = IdleNetworkKind.OFFLINE
        wifiSsid = null
        monitor.refreshNetworkKind()
        scope.runCurrent()
        assertTrue(pushCount > beforeOfflinePushes)
        assertEquals(
            "Offline",
            CockpitGlanceWidget.formatWidgetNetworkSpeed(monitor.network.value, wifiSsid = wifiSsid),
        )

        // KPI 8 & 9: Mobile & Wi-Fi signal changes in background trigger push and update RemoteViews.
        val beforeSignalPushes = pushCount
        currentSignal = WidgetSignalState(
            mobile = MobileSignal(MobileSignalState.NO_SIM),
            wifi = WifiSignal(WifiSignalState.OFF),
        )
        clockMs = 9_000L
        monitor.evaluateNow(pushWidget = true, bypassDebounce = true)
        scope.runCurrent()
        assertTrue(pushCount > beforeSignalPushes)

        val signalViews = CockpitGlanceWidget.buildTelemetryPartialRemoteViews(
            context = app,
            battery = monitor.snapshot.value.battery,
            ram = monitor.snapshot.value.ram,
            signal = currentSignal,
        )
        val signalRoot = inflate(signalViews)
        assertEquals("No SIM", textOf(signalRoot, R.id.cockpit_widget_signal_mobile_text))
        assertEquals("Off", textOf(signalRoot, R.id.cockpit_widget_signal_wifi_text))

        monitor.setWidgetBound(false)
    }

    @Test
    fun alarmStatusPillDropTorchAndIslandUpdateInBackgroundWithoutTap() {
        val (_, widgetId) = bindFakeWidget()
        val cockpit = Graph.get(app).cockpit

        // KPI 10: Alarm changes via CockpitAlarmSyncReceiver.
        val alarmManager = app.getSystemService(AlarmManager::class.java)
        val pending = android.app.PendingIntent.getActivity(
            app,
            1,
            Intent(app, ComponentActivity::class.java),
            android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val triggerMs = System.currentTimeMillis() + 3_600_000L
        alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(triggerMs, pending), pending)
        CockpitAlarmSyncReceiver().onReceive(app, Intent(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))
        val withAlarmRoot = inflate(CockpitGlanceWidget.buildFullRemoteViews(app, widgetId))
        assertTrue(textOf(withAlarmRoot, R.id.cockpit_alarm_time_text).startsWith("Alarm "))

        alarmManager.cancel(pending)
        CockpitAlarmSyncReceiver().onReceive(app, Intent(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))
        val noAlarmRoot = inflate(CockpitGlanceWidget.buildFullRemoteViews(app, widgetId))
        assertEquals("No alarm set", textOf(noAlarmRoot, R.id.cockpit_alarm_time_text))

        // KPI 11, 12, 13: Status pill, Drop tile, Torch tile, Island tile.
        val readyRoot = inflate(CockpitGlanceWidget.buildFullRemoteViews(app, widgetId))
        assertEquals("READY", textOf(readyRoot, R.id.cockpit_widget_status_text))
        assertEquals("Island", textOf(readyRoot, R.id.cockpit_widget_island_label))

        // Island enabled in background.
        cockpit.prefsRepo.setMasterEnabledAsync(true)
        val islandOnRoot = inflate(CockpitGlanceWidget.buildFullRemoteViews(app, widgetId))
        assertEquals("Island On", textOf(islandOnRoot, R.id.cockpit_widget_island_label))

        // Drop tile states: Drop, Stop, No Wi-Fi.
        assertEquals(
            "Drop",
            CockpitWidgetModel.dropTile(dropLive = false, available = true).label,
        )
        assertEquals(
            "Stop",
            CockpitWidgetModel.dropTile(dropLive = true, available = true).label,
        )
        assertEquals(
            "No Wi-Fi",
            CockpitWidgetModel.dropTile(dropLive = false, available = false).label,
        )

        // Status pill states: READY, TORCH ON, DROP LIVE.
        assertEquals("READY", CockpitWidgetModel.statusPill(dropLive = false, torchOn = false).text)
        assertEquals("TORCH ON", CockpitWidgetModel.statusPill(dropLive = false, torchOn = true).text)
        assertEquals("DROP LIVE", CockpitWidgetModel.statusPill(dropLive = true, torchOn = true).text)
    }

    // ------------------------------------------------------------------ GAP 3: Placeholders & Parity

    @Test
    fun missingDataShowsDashPlaceholdersAndNeverBlanksOrCrashes() {
        val unknownBattery = BatteryHudMetric(
            percent = 0,
            fraction = 0f,
            valueText = "--%",
            label = "BATT",
            isCharging = false,
            current = CockpitWidgetModel.unknownCurrent(),
            charge = CockpitWidgetModel.unknownCharge(),
        )
        val unknownRam = CockpitHudBitmapRenderer.formatRamHudMetric(availBytes = 0L, totalBytes = 0L)
        val offlineNet = IdleNetworkSnapshot(kind = IdleNetworkKind.OFFLINE, label = "Offline")
        val missingSignal = WidgetSignalState(
            mobile = MobileSignal(MobileSignalState.NO_SERVICE),
            wifi = WifiSignal(WifiSignalState.NOT_CONNECTED),
        )

        val partialViews = CockpitGlanceWidget.buildTelemetryPartialRemoteViews(
            context = app,
            battery = unknownBattery,
            ram = unknownRam,
            network = offlineNet,
            signal = missingSignal,
        )
        val root = inflate(partialViews)
        assertEquals("Battery --%", descOf(root, R.id.cockpit_widget_battery_gauge))
        assertEquals("-- mA", textOf(root, R.id.cockpit_widget_battery_current))
        assertEquals("-- mAh", textOf(root, R.id.cockpit_widget_battery_charge))
        assertEquals("--", textOf(root, R.id.cockpit_widget_ram_used))
        assertEquals("-- free", textOf(root, R.id.cockpit_widget_ram_free))
        assertEquals("Offline", textOf(root, R.id.cockpit_widget_net_speed))
        assertEquals("No service", textOf(root, R.id.cockpit_widget_signal_mobile_text))
        assertEquals("No Wi-Fi", textOf(root, R.id.cockpit_widget_signal_wifi_text))

        // Unavailable signal hides the chip cleanly without crashing.
        val unavailableSignal = WidgetSignalState(
            mobile = MobileSignal(MobileSignalState.UNAVAILABLE),
            wifi = WifiSignal(WifiSignalState.UNAVAILABLE),
        )
        val unavailRoot = inflate(
            CockpitGlanceWidget.buildTelemetryPartialRemoteViews(
                context = app,
                battery = unknownBattery,
                ram = unknownRam,
                network = offlineNet,
                signal = unavailableSignal,
            ),
        )
        assertEquals(View.GONE, unavailRoot.findViewById<View>(R.id.cockpit_widget_signal_chip).visibility)
    }

    @Test
    fun widgetAndCockpitScreenShowMatchingValuesForSameSourceData() {
        val battery = BatteryHudMetric(
            percent = 67,
            fraction = 0.67f,
            valueText = "67%",
            label = "BATT",
            isCharging = false,
            current = CockpitWidgetModel.formatBatteryCurrent(-420_000L, isCharging = false),
            charge = CockpitWidgetModel.formatBatteryCharge(3_150_000L),
        )
        val ram = CockpitHudBitmapRenderer.formatRamHudMetric(
            availBytes = (4.5 * 1024 * 1024 * 1024).toLong(),
            totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
        )
        val network = IdleNetworkSnapshot(
            kind = IdleNetworkKind.WIFI,
            label = "Wi-Fi",
            uploadBytesPerSec = 18L * 1024L,
            downloadBytesPerSec = 256L * 1024L,
        )
        val netLabel = CockpitGlanceWidget.formatWidgetNetworkSpeed(network, wifiSsid = "Office-5G")
        val alarm = NextAlarmFormatter.formatNextAlarm(
            triggerAtMillis = null,
            nowMillis = 1_700_000_000_000L,
            elapsedRealtimeMillis = 1_000L,
            is24Hour = false,
        )

        // Check RemoteViews values.
        val widgetRoot = inflate(
            CockpitGlanceWidget.buildTelemetryPartialRemoteViews(
                context = app,
                battery = battery,
                ram = ram,
                network = network,
                wifiSsid = "Office-5G",
                signal = CockpitSignalModelSample.connected,
            ),
        )
        assertEquals("Battery ${battery.valueText}", descOf(widgetRoot, R.id.cockpit_widget_battery_gauge))
        assertEquals(battery.current.text, textOf(widgetRoot, R.id.cockpit_widget_battery_current))
        assertEquals(battery.charge.text, textOf(widgetRoot, R.id.cockpit_widget_battery_charge))
        assertEquals(ram.valueText, textOf(widgetRoot, R.id.cockpit_widget_ram_used))
        assertEquals(ram.freeText, textOf(widgetRoot, R.id.cockpit_widget_ram_free))
        assertEquals(netLabel, textOf(widgetRoot, R.id.cockpit_widget_net_speed))

        // Check CockpitMasterWidgetCard Compose values match 1:1.
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        CockpitMasterWidgetCard(
                            clockTimeLabel = "10:15 AM",
                            clockDateLabel = "Tue · Dec 5",
                            alarm = alarm,
                            telemetry = DriveLiftTelemetrySummary(isDesktopDropRunning = false),
                            freeStorageLabel = "42 GB free",
                            batteryLabel = "67% batt",
                            torchOn = false,
                            islandOn = false,
                            pinnedApps = emptyList(),
                            networkSpeedLabel = netLabel,
                            batteryMetric = battery,
                            ramMetric = ram,
                        )
                    }
                }
            }
            compose.onNodeWithContentDescription("Battery ${battery.valueText}").assertIsDisplayed()
            compose.onNodeWithText(battery.current.text).assertIsDisplayed()
            compose.onNodeWithText(battery.charge.text).assertIsDisplayed()
            compose.onNodeWithText(ram.valueText).assertIsDisplayed()
            compose.onNodeWithText(ram.freeText).assertIsDisplayed()
            compose.onNodeWithText(netLabel).assertIsDisplayed()
            compose.onNodeWithText("No alarm set").assertIsDisplayed()
            compose.onNodeWithText("READY").assertIsDisplayed()
            compose.onNodeWithText("Drop").assertIsDisplayed()
            compose.onNodeWithText("Torch").assertIsDisplayed()
            compose.onNodeWithText("Island").assertIsDisplayed()
        } finally {
            scenario.close()
        }
    }

    private object CockpitSignalModelSample {
        val connected = WidgetSignalState(
            mobile = MobileSignal(MobileSignalState.CONNECTED, level = 3, dbm = -95, networkType = "5G"),
            wifi = WifiSignal(WifiSignalState.CONNECTED, rssi = -58),
        )
    }
}
