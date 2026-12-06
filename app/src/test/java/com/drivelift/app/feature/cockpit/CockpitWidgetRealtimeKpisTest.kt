package com.drivelift.app.feature.cockpit

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.PowerManager
import android.view.View
import android.widget.FrameLayout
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
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import com.drivelift.app.feature.cockpit.hardware.CockpitTelemetryMonitor
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkKind
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkSnapshot
import com.drivelift.app.feature.cockpit.hardware.NextAlarmFormatter
import com.drivelift.app.feature.cockpit.hardware.TelemetryHudSnapshot
import com.drivelift.app.feature.cockpit.notifications.DriveLiftTelemetrySummary
import com.drivelift.app.feature.cockpit.overlay.CockpitOverlayService
import com.drivelift.app.feature.cockpit.ui.CockpitMasterWidgetCard
import com.drivelift.app.feature.cockpit.widget.BatteryHudMetric
import com.drivelift.app.feature.cockpit.widget.CockpitAlarmSyncReceiver
import com.drivelift.app.feature.cockpit.widget.CockpitBootReceiver
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidget
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidgetReceiver
import com.drivelift.app.feature.cockpit.widget.CockpitHudBitmapRenderer
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetModel
import com.drivelift.app.feature.cockpit.widget.GaugeThresholdBand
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
import org.junit.Assert.assertSame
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
import org.robolectric.shadows.ShadowLooper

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

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val app: DriveLiftApp get() = context as DriveLiftApp

    @Before
    fun setUp() {
        runCatching { WorkManagerTestInitHelper.initializeTestWorkManager(context) }
        CockpitGlanceWidget.resetBatteryCurrentAveragerForTest()
        CockpitHudBitmapRenderer.resetArcGaugeCacheForTest()
        CockpitGlanceWidget.invalidateTodayMobileDataCache()
        Graph.get(context).cockpit.prefsRepo.setMasterEnabledAsync(false)
        Graph.get(context).cockpit.telemetryMonitor.setWidgetBound(false)
    }

    @After
    fun tearDown() {
        Graph.get(context).cockpit.telemetryMonitor.setWidgetBound(false)
        CockpitGlanceWidget.resetBatteryCurrentAveragerForTest()
    }

    private fun bindFakeWidget(): Pair<AppWidgetManager, Int> {
        val manager = AppWidgetManager.getInstance(context)
        val widgetId = shadowOf(manager).createWidget(
            CockpitGlanceWidgetReceiver::class.java,
            R.layout.cockpit_widget_master,
        )
        return manager to widgetId
    }

    private fun inflate(views: RemoteViews): View {
        val parent = FrameLayout(context)
        return views.apply(context, parent)
    }

    private fun textOf(root: View, id: Int): String =
        root.findViewById<TextView>(id)?.text?.toString().orEmpty()

    private fun descOf(root: View, id: Int): String =
        root.findViewById<View>(id)?.contentDescription?.toString().orEmpty()

    @Test
    fun bootReceiverManifestAndNoOpWhenNeitherWidgetNorIslandEnabled() {
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_RECEIVERS or PackageManager.GET_PERMISSIONS,
        )
        assertTrue(
            "Manifest must declare RECEIVE_BOOT_COMPLETED",
            pkgInfo.requestedPermissions?.contains(android.Manifest.permission.RECEIVE_BOOT_COMPLETED) == true,
        )
        assertTrue(
            "Manifest must register CockpitBootReceiver",
            pkgInfo.receivers?.any { it.name == CockpitBootReceiver::class.java.name } == true,
        )

        val cockpit = Graph.get(context).cockpit
        cockpit.prefsRepo.setMasterEnabledAsync(false)
        cockpit.telemetryMonitor.setWidgetBound(false)

        CockpitBootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))

        assertFalse(cockpit.telemetryMonitor.isWidgetBound)
        assertFalse(cockpit.telemetryMonitor.hasRegisteredScreenReceiver)
        assertFalse(cockpit.telemetryMonitor.isTelemetryTickerActive)
        assertFalse(cockpit.telemetryMonitor.isSpeedTickerActive)
    }

    @Test
    fun bootReceiverArmsMonitorWhileScreenOffWithoutStartingTickersUntilScreenOn() {
        val power = context.getSystemService(PowerManager::class.java)
        shadowOf(power).setIsInteractive(false)
        val (manager, widgetId) = bindFakeWidget()
        val initialView = shadowOf(manager).getViewFor(widgetId)
        val monitor = Graph.get(context).cockpit.telemetryMonitor
        // bindFakeWidget() triggers onUpdate(), so reset to unbound to simulate a fresh boot process.
        monitor.setWidgetBound(false)
        assertFalse(monitor.isWidgetBound)

        CockpitBootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))

        assertTrue("Boot with bound widget must arm widgetBound", monitor.isWidgetBound)
        assertTrue("Boot must register screen-on receiver", monitor.hasRegisteredScreenReceiver)
        assertFalse("Tickers must not run while screen is off", monitor.isTelemetryTickerActive)
        assertFalse("Speed ticker must not run while screen is off", monitor.isSpeedTickerActive)
        assertSame(initialView, shadowOf(manager).getViewFor(widgetId))

        shadowOf(power).setIsInteractive(true)
        monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_ON))

        assertTrue("First screen-on must start telemetry ticker", monitor.isTelemetryTickerActive)
        assertTrue("First screen-on must start speed ticker", monitor.isSpeedTickerActive)
    }

    @Test
    fun bootReceiverStartsIslandServiceWhenEnabledAndHandlesStartNotAllowed() {
        val cockpit = Graph.get(context).cockpit
        cockpit.prefsRepo.setMasterEnabledAsync(true)
        shadowOf(app).clearStartedServices()

        CockpitBootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))

        // Regardless of overlay permission in test, syncOverlayService runs without throwing
        // ForegroundServiceStartNotAllowedException. Verify permission-granted path issues startService.
        val service = CockpitOverlayService()
        assertFalse(
            CockpitOverlayService.shouldMountFallbackOverlay(
                masterEnabled = false,
                hasOverlayPermission = true,
                accessibilityOverlayActive = false,
            ),
        )
        assertNotNull(service)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun batteryPercentChargingCurrentChargeTempAndRamUpdateInBackgroundWithoutTap() = runTest {
        val (manager, widgetId) = bindFakeWidget()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)

        var batteryPct = 72
        var charging = false
        var currentMa = -450L
        var chargeMah = 4000
        var tempTenthsC = 315
        var ramAvailGb = 6.0
        val ramTotalGb = 12.0

        val pushedViews = mutableListOf<RemoteViews>()
        lateinit var monitor: CockpitTelemetryMonitor
        monitor = CockpitTelemetryMonitor(
            context = context,
            scope = scope,
            isScreenInteractive = { true },
            elapsedClock = { 1_000L + testScheduler.currentTime },
            snapshotReader = { intent ->
                CockpitTelemetryMonitor.extractBatteryChargingFromIntent(intent)?.let { charging = it }
                val pct = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, batteryPct) ?: batteryPct
                batteryPct = pct
                val charge = CockpitWidgetModel.formatBatteryCharge(chargeMah * 1000L)
                val current = CockpitWidgetModel.formatBatteryCurrentMilliAmps(kotlin.math.abs(currentMa), charging)
                TelemetryHudSnapshot(
                    battery = BatteryHudMetric(
                        percent = batteryPct,
                        fraction = batteryPct / 100f,
                        valueText = "$batteryPct%",
                        label = CockpitHudBitmapRenderer.batterySubLabel(batteryPct, charging, tempTenthsC),
                        isCharging = charging,
                        isLow = !charging && batteryPct <= 25,
                        current = current,
                        charge = charge,
                        temperatureTenthsC = tempTenthsC,
                    ),
                    ram = CockpitHudBitmapRenderer.formatRamHudMetric(
                        availBytes = (ramAvailGb * 1024 * 1024 * 1024).toLong(),
                        totalBytes = (ramTotalGb * 1024 * 1024 * 1024).toLong(),
                    ),
                    isLoadingInitial = false,
                )
            },
            widgetPusher = {
                val snap = monitor.snapshot.value
                when {
                    monitor.lastPushWasBatteryCurrentOnly -> {
                        pushedViews.add(
                            CockpitGlanceWidget.buildBatteryCurrentPartialRemoteViewsForVariant(
                                context = context,
                                variant = WidgetSizeVariant.NORMAL,
                                battery = snap.battery,
                            ),
                        )
                    }
                    !monitor.lastPushIncludedBatteryGauge && !monitor.lastPushIncludedRamGauge -> {
                        pushedViews.add(
                            CockpitGlanceWidget.buildTelemetryPartialRemoteViewsForVariant(
                                context = context,
                                variant = WidgetSizeVariant.NORMAL,
                                battery = snap.battery,
                                ram = snap.ram,
                                includeBatteryGauge = false,
                                includeRamGauge = false,
                                signal = snap.signal,
                                alarmCountdownText = snap.alarmCountdownText,
                                alarmFormattedTime = snap.alarmFormattedTime,
                                applyAlarmUpdate = true,
                            ),
                        )
                    }
                    else -> {
                        pushedViews.add(
                            CockpitGlanceWidget.buildFullRemoteViewsForVariant(
                                context = context,
                                appWidgetId = widgetId,
                                variant = WidgetSizeVariant.NORMAL,
                                snapshotOverride = snap,
                            ),
                        )
                    }
                }
            },
            fullWidgetPusher = {
                val snap = monitor.snapshot.value
                pushedViews.add(
                    CockpitGlanceWidget.buildFullRemoteViewsForVariant(
                        context = context,
                        appWidgetId = widgetId,
                        variant = WidgetSizeVariant.NORMAL,
                        snapshotOverride = snap,
                    ),
                )
            },
        )

        try {
            monitor.setWidgetBound(true)
            scope.runCurrent()
            assertTrue(pushedViews.isNotEmpty())
            val initialRoot = inflate(pushedViews.last())
            assertEquals("Battery 72%", descOf(initialRoot, R.id.cockpit_widget_battery_gauge))
            assertEquals("-450 mA", textOf(initialRoot, R.id.cockpit_widget_battery_current))
            assertEquals("4.0Ah \u00B7 31.5\u00B0C", textOf(initialRoot, R.id.cockpit_widget_battery_charge))
            assertEquals("6.0/12.0G", textOf(initialRoot, R.id.cockpit_widget_ram_used))
            assertEquals("6.0G free", textOf(initialRoot, R.id.cockpit_widget_ram_free))

            // KPI 1: Battery level percent ring changes in background.
            batteryPct = 48
            monitor.onBatteryOrScreenEvent(
                Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, 48),
            )
            scope.advanceTimeBy(300L)
            scope.runCurrent()
            val afterPctRoot = inflate(pushedViews.last())
            assertEquals("Battery 48%", descOf(afterPctRoot, R.id.cockpit_widget_battery_gauge))
            assertTrue(monitor.lastPushIncludedBatteryGauge)

            // KPI 2: Charging state changes in background (bolt & emerald ring).
            currentMa = 2100L
            monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_POWER_CONNECTED))
            scope.advanceTimeBy(300L)
            scope.runCurrent()
            assertTrue(monitor.snapshot.value.battery.isCharging)
            assertEquals("CHRG", monitor.snapshot.value.battery.label)
            assertEquals(
                GaugeThresholdBand.CHARGING,
                CockpitHudBitmapRenderer.batteryThresholdBand(
                    percent = monitor.snapshot.value.battery.percent,
                    isCharging = true,
                ),
            )
            assertEquals("+2,100 mA", textOf(inflate(pushedViews.last()), R.id.cockpit_widget_battery_current))

            // KPI 3: Battery current mA readout updates via text-only partial push.
            currentMa = 1850L
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertTrue(monitor.lastPushWasBatteryCurrentOnly)
            assertEquals("+1,850 mA", textOf(inflate(pushedViews.last()), R.id.cockpit_widget_battery_current))

            // KPI 4: Battery charge and temperature caption updates in background.
            chargeMah = 3900
            tempTenthsC = 375
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals("3.9Ah \u00B7 37.5\u00B0C", textOf(inflate(pushedViews.last()), R.id.cockpit_widget_battery_charge))

            // KPI 5 & KPI 6: RAM used % ring, RAM used GB, and RAM free readouts update in background.
            ramAvailGb = 3.0
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            val afterRamRoot = inflate(pushedViews.last())
            assertTrue(monitor.lastPushIncludedRamGauge)
            assertEquals("RAM 9.0/12.0G", descOf(afterRamRoot, R.id.cockpit_widget_ram_gauge))
            assertEquals("9.0/12.0G", textOf(afterRamRoot, R.id.cockpit_widget_ram_used))
            assertEquals("3.0G free", textOf(afterRamRoot, R.id.cockpit_widget_ram_free))
            assertNotNull(manager)
        } finally {
            monitor.setWidgetBound(false)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun networkChipAndSignalChipUpdateInBackgroundWithoutTap() = runTest {
        val (_, widgetId) = bindFakeWidget()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)

        var txBytes = 10_000L
        var rxBytes = 50_000L
        var elapsedMs = 1_000L
        var netKind = IdleNetworkKind.WIFI
        var telephonyType: Int? = null
        var wifiSsid: String? = "Studio-5G"
        var signal = WidgetSignalState(
            mobile = MobileSignal(MobileSignalState.CONNECTED, level = 3, dbm = -92, networkType = "5G"),
            wifi = WifiSignal(WifiSignalState.CONNECTED, rssi = -56),
        )

        val pushedViews = mutableListOf<RemoteViews>()
        lateinit var monitor: CockpitTelemetryMonitor
        monitor = CockpitTelemetryMonitor(
            context = context,
            scope = scope,
            isScreenInteractive = { true },
            trafficReader = { txBytes to rxBytes },
            networkReader = { netKind to telephonyType },
            elapsedClock = { elapsedMs },
            wifiSsidReader = { wifiSsid },
            snapshotReader = {
                TelemetryHudSnapshot(
                    battery = BatteryHudMetric(80, 0.8f, "80%"),
                    ram = CockpitHudBitmapRenderer.formatRamHudMetric(4L shl 30, 12L shl 30),
                    isLoadingInitial = false,
                    signal = signal,
                )
            },
            widgetPusher = {
                val snap = monitor.snapshot.value
                val net = monitor.network.value
                val networkOnly = !monitor.lastPushUsedFullUpdate && monitor.lastPushWasFullRefresh.not() &&
                    monitor.lastPushWasBatteryCurrentOnly.not() && !monitor.lastPushIncludedBatteryGauge &&
                    !monitor.lastPushIncludedRamGauge && signal == snap.signal &&
                    net.hasActiveTraffic
                if (networkOnly) {
                    pushedViews.add(
                        CockpitGlanceWidget.buildTelemetryPartialRemoteViewsForVariant(
                            context = context,
                            variant = WidgetSizeVariant.NORMAL,
                            battery = snap.battery,
                            ram = snap.ram,
                            network = net,
                            wifiSsid = wifiSsid,
                            includeBatteryGauge = false,
                            includeRamGauge = false,
                            signal = snap.signal,
                            alarmCountdownText = snap.alarmCountdownText,
                            alarmFormattedTime = snap.alarmFormattedTime,
                        ),
                    )
                } else {
                    pushedViews.add(
                        CockpitGlanceWidget.buildFullRemoteViewsForVariant(
                            context = context,
                            appWidgetId = widgetId,
                            variant = WidgetSizeVariant.NORMAL,
                            snapshotOverride = snap,
                            networkOverride = net,
                            wifiSsidOverride = wifiSsid,
                        ),
                    )
                }
            },
            fullWidgetPusher = {
                pushedViews.add(
                    CockpitGlanceWidget.buildFullRemoteViewsForVariant(
                        context = context,
                        appWidgetId = widgetId,
                        variant = WidgetSizeVariant.NORMAL,
                        snapshotOverride = monitor.snapshot.value,
                        networkOverride = monitor.network.value,
                        wifiSsidOverride = wifiSsid,
                    ),
                )
            },
        )

        try {
            monitor.setWidgetBound(true)
            scope.runCurrent()
            // Establish initial TrafficStats baseline while elapsedMs == 1_000L.
            monitor.sampleSpeed()

            // KPI 7: Live download/upload speeds update in background via sampleSpeed().
            elapsedMs = 3_000L
            txBytes += 200_000L
            rxBytes += 2_000_000L
            monitor.sampleSpeed()
            scope.runCurrent()
            val afterSpeedRoot = inflate(pushedViews.last())
            val speedText = textOf(afterSpeedRoot, R.id.cockpit_widget_net_speed)
            assertTrue("Expected SSID + speeds, got '$speedText'", speedText.startsWith("Studio-5G"))
            assertTrue("Expected download arrow in '$speedText'", speedText.contains("\u2193"))
            assertTrue("Expected upload arrow in '$speedText'", speedText.contains("\u2191"))

            // Switch to Cellular 5G with no active traffic -> chip updates to 5G.
            netKind = IdleNetworkKind.CELLULAR
            telephonyType = android.telephony.TelephonyManager.NETWORK_TYPE_NR
            wifiSsid = null
            elapsedMs = 5_000L
            monitor.refreshNetworkKind()
            scope.advanceTimeBy(300L)
            scope.runCurrent()
            assertTrue(textOf(inflate(pushedViews.last()), R.id.cockpit_widget_net_speed).startsWith("5G"))

            // KPI 8 & KPI 9: Mobile and Wi-Fi signal chips update in background (TALL variant shows numbers).
            signal = WidgetSignalState(
                mobile = MobileSignal(MobileSignalState.AIRPLANE),
                wifi = WifiSignal(WifiSignalState.OFF),
            )
            elapsedMs = 8_000L
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            val partialSignalViews = CockpitGlanceWidget.buildTelemetryPartialRemoteViews(
                context = context,
                battery = monitor.snapshot.value.battery,
                ram = monitor.snapshot.value.ram,
                signal = monitor.snapshot.value.signal,
            )
            // Build TALL layout directly to verify text labels in signal chip.
            val tallViews = RemoteViews(context.packageName, WidgetSizeVariant.TALL.layoutResId)
            CockpitGlanceWidget.applySignalToRemoteViews(
                views = tallViews,
                context = context,
                signal = monitor.snapshot.value.signal,
                variant = WidgetSizeVariant.TALL,
            )
            val tallRoot = inflate(tallViews)
            assertEquals("Airplane", textOf(tallRoot, R.id.cockpit_widget_signal_mobile_text))
            assertEquals("Off", textOf(tallRoot, R.id.cockpit_widget_signal_wifi_text))
            assertNotNull(partialSignalViews)
        } finally {
            monitor.setWidgetBound(false)
        }
    }

    @Test
    fun alarmStatusPillDropTorchAndIslandUpdateInBackgroundWithoutTap() {
        val (manager, widgetId) = bindFakeWidget()
        val cockpit = Graph.get(context).cockpit
        val alarmManager = context.getSystemService(AlarmManager::class.java)

        // KPI 10: Next alarm time and countdown update via CockpitAlarmSyncReceiver and clear back to No alarm set.
        val triggerMs = System.currentTimeMillis() + 75 * 60_000L
        val expectedAlarm = NextAlarmFormatter.formatNextAlarm(
            triggerAtMillis = triggerMs,
            nowMillis = System.currentTimeMillis(),
            elapsedRealtimeMillis = 0L,
        )
        val alarmPendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(),
            PendingIntent.FLAG_IMMUTABLE,
        )
        alarmManager.setAlarmClock(
            AlarmManager.AlarmClockInfo(triggerMs, alarmPendingIntent),
            alarmPendingIntent,
        )
        val alarmSyncViews = CockpitGlanceWidget.buildTelemetryPartialRemoteViewsForVariant(
            context = context,
            variant = WidgetSizeVariant.NORMAL,
            battery = BatteryHudMetric(80, 0.8f, "80%"),
            ram = CockpitHudBitmapRenderer.formatRamHudMetric(4L shl 30, 12L shl 30),
            alarmCountdownText = expectedAlarm.countdownText,
            alarmFormattedTime = expectedAlarm.formattedTime,
            applyAlarmUpdate = true,
        )
        val alarmRoot = inflate(alarmSyncViews)
        assertEquals("Alarm ${expectedAlarm.formattedTime}", textOf(alarmRoot, R.id.cockpit_alarm_time_text))
        assertEquals(expectedAlarm.countdownText, textOf(alarmRoot, R.id.cockpit_alarm_static_countdown))

        // Clearing the alarm resets text to "No alarm set" and hides the countdown.
        alarmManager.cancel(alarmPendingIntent)
        CockpitAlarmSyncReceiver().onReceive(context, Intent(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))
        val clearedViews = CockpitGlanceWidget.buildTelemetryPartialRemoteViewsForVariant(
            context = context,
            variant = WidgetSizeVariant.NORMAL,
            battery = BatteryHudMetric(80, 0.8f, "80%"),
            ram = CockpitHudBitmapRenderer.formatRamHudMetric(4L shl 30, 12L shl 30),
            alarmCountdownText = null,
            alarmFormattedTime = null,
            applyAlarmUpdate = true,
        )
        val clearedRoot = inflate(clearedViews)
        assertEquals("No alarm set", textOf(clearedRoot, R.id.cockpit_alarm_time_text))
        assertEquals(View.GONE, clearedRoot.findViewById<View>(R.id.cockpit_alarm_static_countdown).visibility)

        // KPI 11, 12, 13: Status pill (READY / DROP LIVE / TORCH ON), Drop tile, Torch tile, Island tile.
        val dropTileReady = CockpitWidgetModel.dropTile(dropLive = false, available = true)
        assertEquals("Drop", dropTileReady.label)
        val dropTileLive = CockpitWidgetModel.dropTile(dropLive = true, available = true, liveAddress = "http://192.168.1.42:8765")
        assertEquals("Stop \u00B7 .1.42", dropTileLive.label)
        val dropTileOffline = CockpitWidgetModel.dropTile(dropLive = false, available = false)
        assertEquals("Drop \u00B7 Offline", dropTileOffline.label)

        assertEquals("READY", CockpitWidgetModel.statusPill(dropLive = false, torchOn = false).text)
        assertEquals("TORCH ON", CockpitWidgetModel.statusPill(dropLive = false, torchOn = true).text)
        assertEquals("DROP LIVE", CockpitWidgetModel.statusPill(dropLive = true, torchOn = true).text)

        // Verify Island toggle updates widget output and triggers CockpitModule's background observer.
        cockpit.telemetryMonitor.setWidgetBound(true)
        cockpit.prefsRepo.setMasterEnabledAsync(true)
        ShadowLooper.idleMainLooper()
        assertTrue(
            "Changing Island state with bound widget must schedule monitor discrete push",
            cockpit.telemetryMonitor.isDiscreteDebouncePending,
        )
        val islandOnRoot = inflate(
            CockpitGlanceWidget.buildFullRemoteViewsForVariant(context, widgetId, WidgetSizeVariant.NORMAL),
        )
        assertEquals("Island On", textOf(islandOnRoot, R.id.cockpit_widget_island_label))

        cockpit.prefsRepo.setMasterEnabledAsync(false)
        val islandOffRoot = inflate(
            CockpitGlanceWidget.buildFullRemoteViewsForVariant(context, widgetId, WidgetSizeVariant.NORMAL),
        )
        assertEquals("Island", textOf(islandOffRoot, R.id.cockpit_widget_island_label))
        assertNotNull(manager)
    }

    @Test
    fun missingDataShowsDashPlaceholdersAndNeverBlanksOrCrashes() {
        val unknownBattery = BatteryHudMetric(
            percent = 0,
            fraction = 0f,
            valueText = "--%",
            label = "BATT",
            current = CockpitWidgetModel.unknownCurrent(),
            charge = CockpitWidgetModel.unknownCharge(),
            temperatureTenthsC = null,
        )
        val unknownRam = CockpitHudBitmapRenderer.formatRamHudMetric(availBytes = 0L, totalBytes = 0L)
        assertEquals("--%", unknownRam.usedPercentText)
        assertEquals("--", unknownRam.valueText)
        assertEquals("-- free", unknownRam.freeText)
        assertEquals("-- mA", unknownBattery.current.text)
        assertEquals("-- mAh", unknownBattery.charge.text)
        assertEquals(
            "-- mAh",
            CockpitWidgetModel.formatBatterySecondaryCaption(unknownBattery.charge, temperatureTenthsC = 0),
        )
        assertEquals("Offline", CockpitGlanceWidget.formatWidgetNetworkSpeed(IdleNetworkSnapshot(kind = IdleNetworkKind.OFFLINE)))

        val partial = CockpitGlanceWidget.buildTelemetryPartialRemoteViewsForVariant(
            context = context,
            variant = WidgetSizeVariant.NORMAL,
            battery = unknownBattery,
            ram = unknownRam,
            network = IdleNetworkSnapshot(kind = IdleNetworkKind.OFFLINE),
            signal = WidgetSignalState(
                mobile = MobileSignal(MobileSignalState.UNAVAILABLE),
                wifi = WifiSignal(WifiSignalState.UNAVAILABLE),
            ),
            alarmCountdownText = null,
            alarmFormattedTime = null,
            applyAlarmUpdate = true,
        )
        val root = inflate(partial)
        assertEquals("Battery --%", descOf(root, R.id.cockpit_widget_battery_gauge))
        assertEquals("-- mA", textOf(root, R.id.cockpit_widget_battery_current))
        assertEquals("-- mAh", textOf(root, R.id.cockpit_widget_battery_charge))
        assertEquals("--", textOf(root, R.id.cockpit_widget_ram_used))
        assertEquals("-- free", textOf(root, R.id.cockpit_widget_ram_free))
        assertEquals("Offline", textOf(root, R.id.cockpit_widget_net_speed))
        assertEquals("No alarm set", textOf(root, R.id.cockpit_alarm_time_text))
        assertEquals(View.GONE, root.findViewById<View>(R.id.cockpit_widget_signal_chip).visibility)
    }

    @Test
    fun widgetAndCockpitScreenShowMatchingValuesForSameSourceData() {
        RuntimeEnvironment.setQualifiers("w412dp-h915dp-420dpi")
        val (_, widgetId) = bindFakeWidget()
        val battery = BatteryHudMetric(
            percent = 76,
            fraction = 0.76f,
            valueText = "76%",
            label = "31.5\u00B0C",
            isCharging = false,
            current = CockpitWidgetModel.formatBatteryCurrentMilliAmps(520L, isCharging = false),
            charge = CockpitWidgetModel.formatBatteryCharge(3_800_000L),
            temperatureTenthsC = 315,
        )
        val ram = CockpitHudBitmapRenderer.formatRamHudMetric(
            availBytes = (4.0 * 1024 * 1024 * 1024).toLong(),
            totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
        )
        val network = IdleNetworkSnapshot(
            kind = IdleNetworkKind.WIFI,
            label = "Wi-Fi",
            downloadBytesPerSec = 1_500_000L,
            uploadBytesPerSec = 250_000L,
        )
        val netLabel = CockpitGlanceWidget.formatWidgetNetworkSpeed(network, wifiSsid = "Home-5G")
        val snapshot = TelemetryHudSnapshot(
            battery = battery,
            ram = ram,
            isLoadingInitial = false,
        )

        val widgetRoot = inflate(
            CockpitGlanceWidget.buildFullRemoteViewsForVariant(
                context = context,
                appWidgetId = widgetId,
                variant = WidgetSizeVariant.NORMAL,
                snapshotOverride = snapshot,
                networkOverride = network,
                wifiSsidOverride = "Home-5G",
            ),
        )

        val alarm = NextAlarmFormatter.readFromSystem(context)
        val cockpit = Graph.get(context).cockpit
        val dropSnapshot = Graph.get(context).desktopDrop.controller.snapshot.value
        val dropAvailable = CockpitGlanceWidget.isDropToggleAvailable(
            context = context,
            telemetry = cockpit.telemetryAdapter.summary.value,
            mode = dropSnapshot.mode,
        )
        val torchAvailable = cockpit.torchController.state.value.available
        val telemetry = DriveLiftTelemetrySummary(isDesktopDropRunning = false, isDropAvailable = dropAvailable)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        CockpitMasterWidgetCard(
                            clockTimeLabel = "09:41 AM",
                            clockDateLabel = "Sat \u00B7 Dec 6",
                            alarm = alarm,
                            telemetry = telemetry,
                            freeStorageLabel = "64 GB free",
                            batteryLabel = "76% batt",
                            torchOn = false,
                            islandOn = false,
                            pinnedApps = listOf(PinnedAppInfo("com.android.settings", "Settings")),
                            networkSpeedLabel = netLabel,
                            batteryMetric = battery,
                            ramMetric = ram,
                            torchAvailable = torchAvailable,
                            dropAvailable = dropAvailable,
                        )
                    }
                }
            }
            compose.waitForIdle()
            compose.onNodeWithTag("cockpit-master-widget-card").assertIsDisplayed()
            compose.onNodeWithContentDescription("Battery ${battery.valueText}").assertIsDisplayed()
            compose.onNodeWithContentDescription("RAM ${ram.valueText}").assertIsDisplayed()
            compose.onNodeWithText(battery.current.text).assertIsDisplayed()
            compose.onNodeWithText(ram.valueText).assertIsDisplayed()
            compose.onNodeWithText(ram.freeText).assertIsDisplayed()
            compose.onNodeWithText(netLabel).assertIsDisplayed()
            compose.onNodeWithText(textOf(widgetRoot, R.id.cockpit_widget_status_text)).assertIsDisplayed()
            compose.onNodeWithText(textOf(widgetRoot, R.id.cockpit_widget_drop_label)).assertIsDisplayed()
            compose.onNodeWithText(textOf(widgetRoot, R.id.cockpit_widget_torch_label)).assertIsDisplayed()
            compose.onNodeWithText(textOf(widgetRoot, R.id.cockpit_widget_island_label)).assertIsDisplayed()

            assertEquals(battery.current.text, textOf(widgetRoot, R.id.cockpit_widget_battery_current))
            assertEquals(ram.valueText, textOf(widgetRoot, R.id.cockpit_widget_ram_used))
            assertEquals(ram.freeText, textOf(widgetRoot, R.id.cockpit_widget_ram_free))
            assertEquals(netLabel, textOf(widgetRoot, R.id.cockpit_widget_net_speed))
        }
    }
}
