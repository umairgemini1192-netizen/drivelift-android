package com.drivelift.app.feature.cockpit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.Graph
import com.drivelift.app.feature.cockpit.activities.CallState
import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.feature.cockpit.activities.CockpitSlotState
import com.drivelift.app.feature.cockpit.activities.MapsTurnDirection
import com.drivelift.app.feature.cockpit.alerts.CockpitBiometricStage
import com.drivelift.app.feature.cockpit.alerts.CockpitSystemAlert
import com.drivelift.app.feature.cockpit.data.CockpitPrefsState
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import com.drivelift.app.feature.cockpit.hardware.AlarmCountdownMode
import com.drivelift.app.feature.cockpit.hardware.BluetoothTileState
import com.drivelift.app.feature.cockpit.hardware.CockpitQuickControlsState
import com.drivelift.app.feature.cockpit.hardware.CockpitRingerMode
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkKind
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkSnapshot
import com.drivelift.app.feature.cockpit.hardware.MobileDataTileState
import com.drivelift.app.feature.cockpit.hardware.NextAlarmUiModel
import com.drivelift.app.feature.cockpit.hardware.RingerTileState
import com.drivelift.app.feature.cockpit.hardware.TorchUiState
import com.drivelift.app.feature.cockpit.hardware.WifiTileState
import com.drivelift.app.feature.cockpit.notifications.CallAudioOutput
import com.drivelift.app.feature.cockpit.notifications.CallAudioUiState
import com.drivelift.app.feature.cockpit.notifications.DriveLiftTelemetrySummary
import com.drivelift.app.feature.cockpit.notifications.LiveNotificationParser
import com.drivelift.app.feature.cockpit.notifications.NotificationSnapshot
import com.drivelift.app.feature.cockpit.overlay.CockpitOverlayService
import com.drivelift.app.feature.cockpit.ui.CockpitMasterWidgetCard
import com.drivelift.app.feature.cockpit.ui.CockpitSetupContent
import com.drivelift.app.feature.cockpit.ui.CollapsedSplitIslandRow
import com.drivelift.app.feature.cockpit.ui.ChargeSpeed
import com.drivelift.app.feature.cockpit.ui.IslandPowerDisplay
import com.drivelift.app.feature.cockpit.ui.IslandPowerMode
import com.drivelift.app.feature.cockpit.ui.IslandReadout
import com.drivelift.app.feature.cockpit.ui.computeSafePillMaxWidthDp
import com.drivelift.app.feature.cockpit.ui.DynamicIslandOverlay
import com.drivelift.app.feature.cockpit.ui.LocalCockpitNowMs
import com.drivelift.app.feature.cockpit.ui.LocalIdleNetworkOverride
import com.drivelift.app.feature.cockpit.ui.IslandBatteryChipMode
import com.drivelift.app.feature.cockpit.ui.IslandBatteryChipOverride
import com.drivelift.app.feature.cockpit.ui.IslandBatteryChipState
import com.drivelift.app.feature.cockpit.ui.LocalIslandBatteryChipOverride
import com.drivelift.app.feature.cockpit.ui.LocalIslandWifiSignalOverride
import com.drivelift.app.feature.cockpit.ui.ManeuverIconContrast
import com.drivelift.app.feature.cockpit.ui.ManeuverIconStyle
import com.drivelift.app.feature.cockpit.ui.PermissionRow
import com.drivelift.app.feature.cockpit.ui.ExpandedCockpitCard
import com.drivelift.app.feature.cockpit.widget.BatteryHudMetric
import com.drivelift.app.feature.cockpit.widget.CockpitHudBitmapRenderer
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetModel
import com.drivelift.app.feature.cockpit.widget.WifiSignal
import com.drivelift.app.feature.cockpit.widget.WifiSignalState
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.GlassBackdrop
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.appVersionLabel
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import com.drivelift.app.feature.cockpit.hardware.AndroidAutoTileState
import com.drivelift.app.feature.cockpit.hardware.PrivateDnsMode
import com.drivelift.app.feature.cockpit.hardware.PrivateDnsTileState
import com.drivelift.app.feature.cockpit.ui.LocalIslandMobileSignalOverride
import com.drivelift.app.feature.cockpit.ui.LocalRateHistory
import com.drivelift.app.feature.cockpit.ui.RateHistory
import com.drivelift.app.feature.cockpit.widget.MobileSignal
import com.drivelift.app.feature.cockpit.widget.MobileSignalState
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.After
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import kotlin.math.ceil
import org.junit.Assert.assertFalse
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
 * Renders the four DriveLift Cockpit UI surfaces across STANDARD, LARGE_FONT (1.5x), and
 * COMPACT (320dp) configurations, recording 12 screenshots under `build/outputs/screenshots/` and the
 * Cockpit v3 live activity screenshots under `build/outputs/screenshots/v3/`, plus
 * interactive tests covering the 5-control quick deck, Torch OFF->ON scrubber reveal, disabled camera
 * state, and Charging/Low-Battery/Light-Dark widget contrast.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CockpitUiScreenshotTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: DriveLiftApp get() = ApplicationProvider.getApplicationContext()
    private val record = System.getProperty("roborazzi.test.record") == "true"

    private enum class Variant(val qualifiers: String, val fontScale: Float) {
        STANDARD("w360dp-h780dp-xhdpi", 1f),
        LARGE_FONT("w360dp-h780dp-xhdpi", 1.5f),
        COMPACT("w320dp-h640dp-xhdpi", 1f),
    }

    private val syntheticPinned by lazy {
        listOf(
            PinnedAppInfo("com.alfalah.mobile", "Alfa", iconBitmap = syntheticIconBitmap(0xFF34D399.toInt())),
            PinnedAppInfo("com.android.chrome", "Chrome", iconBitmap = syntheticIconBitmap(0xFF38BDF8.toInt())),
            PinnedAppInfo("com.google.android.apps.maps", "Maps", iconBitmap = syntheticIconBitmap(0xFFA596FF.toInt())),
        )
    }

    private val syntheticQuickControls = CockpitQuickControlsState(
        wifi = WifiTileState(
            isEnabled = true,
            isConnected = true,
            ssid = "StormFiber-46B6-5G",
            hasLocationPermission = true,
            label = "StormFiber-46B6-5G",
        ),
        mobileData = MobileDataTileState(
            isEnabled = true,
            hasUsageAccess = true,
            isLoadingInitial = false,
            monthlyBytes = (14.2 * 1024 * 1024 * 1024).toLong(),
            label = "14.2 GB / mo",
        ),
        bluetooth = BluetoothTileState(
            isEnabled = true,
            hasPermission = true,
            connectedCount = 2,
            label = "2 connected",
        ),
        ringer = RingerTileState(
            mode = CockpitRingerMode.NORMAL,
            hasDndAccess = true,
            label = "Ringer",
        ),
    )

    private val syntheticTelemetry = DriveLiftTelemetrySummary(
        isDesktopDropRunning = true,
        isDropAvailable = true,
        connectedPeerName = "Workstation",
        desktopDropSpeedBytesPerSec = 58_000_000L,
        desktopDropActiveCount = 2,
        queuedCount = 4,
        statusHeadline = "Drop 55.3 MB/s",
    )

    private val syntheticAlarm = NextAlarmUiModel(
        hasAlarm = true,
        formattedTime = "06:30 AM",
        countdownMode = AlarmCountdownMode.CHRONOMETER_UNDER_24H,
        chronometerBaseElapsedMs = 500_000L,
        countdownText = "Rings in 07:14:22",
        triggerAtMillis = FIXED_TIME_MS + 26_062_000L,
    )

    @Before
    fun setUp() {
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
        RuntimeEnvironment.setFontScale(1f)
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        Graph.get(app).clock = { FIXED_TIME_MS }
    }

    @After
    fun tearDown() {
        Graph.get(app).clock = System::currentTimeMillis
        RuntimeEnvironment.setFontScale(1f)
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
        pump(8)
    }

    private fun pump(times: Int = 8) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
        Thread.sleep(10)
    }

    private fun launchAndAssert(
        name: String,
        content: @androidx.compose.runtime.Composable () -> Unit,
        verify: (Variant) -> Unit,
        directory: String = "",
    ) {
        val folder = if (directory.isEmpty()) "" else "$directory/"
        if (record && folder.isNotEmpty()) java.io.File("build/outputs/screenshots/$folder").mkdirs()
        for (variant in Variant.entries) {
            RuntimeEnvironment.setQualifiers(variant.qualifiers)
            RuntimeEnvironment.setFontScale(variant.fontScale)
            compose.mainClock.autoAdvance = false
            pump(6)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                    activity.setContent {
                        DriveLiftTheme {
                            GlassBackdrop {
                                content()
                            }
                        }
                    }
                }
                pump(8)
                verify(variant)
                if (record) {
                    compose.onRoot().captureRoboImage(
                        "build/outputs/screenshots/$folder$name-${variant.name.lowercase()}.png",
                    )
                }
            }
        }
    }

    @Test
    fun collapsedSingleAndSimultaneousSplitPills() {
        val singleSlot = CockpitSlotState(
            primary = CockpitLiveActivity.TransferActivity(
                id = CockpitLiveActivity.ID_DESKTOP_DROP,
                title = "Workstation",
                subtitle = "2 active",
                speedText = "55.3 MB/s",
                progressFraction = 0.65f,
                isDesktopDrop = true,
                canStop = true,
            ),
            secondary = null,
        )
        val splitSlot = CockpitSlotState(
            primary = CockpitLiveActivity.MapsNavActivity(
                maneuverText = "Turn right",
                distanceText = "350 m",
                etaText = "12 min",
                turnDirection = MapsTurnDirection.RIGHT,
            ),
            secondary = CockpitLiveActivity.WhatsAppAlertActivity(
                id = "wa_1",
                senderName = "Amina",
                messageSnippet = "On my way",
                notificationKey = "k_1",
                canInlineReply = true,
            ),
            visibleQueue = emptyList(),
        )
        launchAndAssert(
            name = "cockpit-pill-split",
            content = {
                Column(
                    modifier = Modifier.fillMaxSize().padding(Tokens.Edge),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Section),
                ) {
                    CollapsedSplitIslandRow(
                        slotState = singleSlot,
                        widthDeltaDp = 0,
                        onTapPrimary = {},
                        onTapSecondary = {},
                        onLongPressExpand = {},
                        onCycleNext = {},
                        onCyclePrevious = {},
                    )
                    CollapsedSplitIslandRow(
                        slotState = splitSlot,
                        widthDeltaDp = 0,
                        onTapPrimary = {},
                        onTapSecondary = {},
                        onLongPressExpand = {},
                        onCycleNext = {},
                        onCyclePrevious = {},
                    )
                }
            },
            verify = {
                compose.onNodeWithText("Workstation").assertIsDisplayed()
                compose.onNodeWithTag("cockpit-nav-distance", useUnmergedTree = true).assertIsDisplayed()
                compose.onNodeWithText("350 m").assertIsDisplayed()
                compose.onNodeWithTag("cockpit-secondary-bubble").assertIsDisplayed()
            },
        )
    }

    @Test
    fun expandedHdrGlassCardWithTorchAndPinnedDock() {
        val slotState = CockpitSlotState(
            primary = CockpitLiveActivity.WhatsAppAlertActivity(
                id = "wa_1",
                senderName = "Amina",
                messageSnippet = "Did the Drive backup finish before we leave?",
                notificationKey = "notif_wa_1",
                canInlineReply = true,
            ),
            secondary = CockpitLiveActivity.TimerRecordingActivity(
                id = "timer_1",
                label = "Timer",
                timeText = "04:12",
                isRecording = false,
                packageName = "com.google.android.deskclock",
            ),
            visibleQueue = listOf(
                CockpitLiveActivity.WhatsAppAlertActivity(
                    id = "wa_1",
                    senderName = "Amina",
                    messageSnippet = "Did the Drive backup finish before we leave?",
                    notificationKey = "notif_wa_1",
                    canInlineReply = true,
                ),
                CockpitLiveActivity.TimerRecordingActivity(
                    id = "timer_1",
                    label = "Timer",
                    timeText = "04:12",
                    isRecording = false,
                    packageName = "com.google.android.deskclock",
                ),
            ),
            isExpanded = true,
            inlineReplyOpen = true,
        )
        launchAndAssert(
            name = "cockpit-expanded-card",
            content = {
                Column(
                    modifier = Modifier.fillMaxSize().padding(Tokens.Edge),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ExpandedCockpitCard(
                        slotState = slotState,
                        telemetry = syntheticTelemetry,
                        torchState = TorchUiState(
                            available = true,
                            isOn = true,
                            brightnessLevel = 4,
                            maxLevel = 5,
                            supportsBrightnessSlider = true,
                            sosActive = false,
                        ),
                        quickControls = syntheticQuickControls,
                        pinnedApps = syntheticPinned,
                        onCollapse = {},
                        onCycleNext = {},
                        onCyclePrevious = {},
                        onSoftDismiss = {},
                        onRestoreDismissed = {},
                        onTapActivity = {},
                        onStopDesktopDrop = {},
                        onOpenDriveLiftCockpit = {},
                        onToggleInlineReply = {},
                        onSendWhatsAppReply = { _, _ -> },
                        onToggleTorch = {},
                        onTorchBrightnessChange = {},
                        onToggleTorchSos = {},
                        onLaunchPinnedApp = {},
                    )
                }
            },
            verify = {
                compose.onNodeWithTag("cockpit-expanded-card").assertIsDisplayed()
                compose.onNodeWithTag("cockpit-quick-deck").assertIsDisplayed()
                compose.onNodeWithTag("cockpit-tile-wifi").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("cockpit-tile-data").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("cockpit-tile-bluetooth").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("cockpit-tile-ringer").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("cockpit-reply-input").assertExists()
                compose.onNodeWithTag("cockpit-torch-slider").assertExists()
                compose.onNodeWithText("80%").assertExists()
                compose.onNodeWithTag("cockpit-torch-sos").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("cockpit-torch-toggle").assertHeightIsAtLeast(Tokens.TouchTarget)
            },
        )
    }

    @Test
    fun homeScreenMasterWidgetPreview() {
        val chargingBattery = BatteryHudMetric(
            percent = 84,
            fraction = 0.84f,
            valueText = "84%",
            label = "CHRG",
            isCharging = true,
            isLow = false,
        )
        val ramContext = CockpitHudBitmapRenderer.formatRamHudMetric(
            availBytes = (1.5 * 1024 * 1024 * 1024).toLong(),
            totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
        )
        launchAndAssert(
            name = "cockpit-master-widget",
            content = {
                Column(
                    modifier = Modifier.fillMaxSize().padding(Tokens.Edge),
                    verticalArrangement = Arrangement.Center,
                ) {
                    CockpitMasterWidgetCard(
                        clockTimeLabel = "11:15 PM",
                        clockDateLabel = "Sat, Nov 21",
                        alarm = syntheticAlarm,
                        telemetry = syntheticTelemetry,
                        freeStorageLabel = "118 GB free",
                        batteryLabel = "84% batt",
                        torchOn = false,
                        islandOn = true,
                        pinnedApps = syntheticPinned,
                        batteryMetric = chargingBattery,
                        ramMetric = ramContext,
                    )
                }
            },
            verify = {
                compose.onNodeWithTag("cockpit-master-widget-card").assertIsDisplayed()
                compose.onNodeWithText("11:15 PM").assertIsDisplayed()
                compose.onNodeWithText("Alarm 06:30 AM").assertExists()
                compose.onNodeWithText("Rings in 07:14:22").assertExists()
                compose.onNodeWithText("DROP LIVE").assertExists()
                compose.onNodeWithText("Stop").assertExists()
                compose.onNodeWithTag("cockpit-widget-battery-gauge").assertExists()
                compose.onNodeWithTag("cockpit-widget-ram-gauge").assertExists()
                compose.onNodeWithTag("cockpit-widget-toggle-drop").assertHeightIsAtLeast(Tokens.Cockpit.HudControlHeight)
                compose.onNodeWithTag("cockpit-widget-toggle-torch").assertHeightIsAtLeast(Tokens.Cockpit.HudControlHeight)
                compose.onNodeWithTag("cockpit-widget-toggle-island").assertHeightIsAtLeast(Tokens.Cockpit.HudControlHeight)
                compose.onNodeWithTag("cockpit-widget-pinned-row").assertIsDisplayed()
            },
        )
    }

    @Test
    fun cockpitSetupAndCalibrationHub() {
        launchAndAssert(
            name = "cockpit-setup-hub",
            content = {
                CockpitSetupContent(
                    prefs = CockpitPrefsState(
                        masterEnabled = true,
                        cutoutOffsetX = 4,
                        cutoutOffsetY = 2,
                        cutoutWidthDelta = 12,
                        pinnedPackages = syntheticPinned.map { it.packageName },
                    ),
                    telemetry = syntheticTelemetry,
                    alarm = syntheticAlarm,
                    clockTimeLabel = "11:15 PM",
                    clockDateLabel = "Sat, Nov 21",
                    freeStorageLabel = "118 GB free",
                    batteryLabel = "84% batt",
                    torchOn = false,
                    hasOverlay = true,
                    hasNotifications = false,
                    hasBatteryExemption = true,
                    hasAccessibilityOverlay = false,
                    hasLocationPermission = false,
                    hasUsageAccess = false,
                    hasBluetoothPermission = true,
                    hasDndAccess = false,
                    onGrantAccessibilityOverlay = {},
                    quickControls = syntheticQuickControls,
                    launchableApps = syntheticPinned,
                    pinnedApps = syntheticPinned,
                    onBack = {},
                    onToggleMaster = {},
                    onToggleCategory = { _, _ -> },
                    onCalibrationChange = { _, _, _ -> },
                    onResetCalibration = {},
                    onTogglePinnedApp = {},
                    onGrantOverlay = {},
                    onGrantNotifications = {},
                    onGrantBattery = {},
                    onToggleTorch = {},
                    onToggleDrop = {},
                )
            },
            verify = {
                compose.onNodeWithTag("cockpit-setup-screen").assertIsDisplayed()
                compose.onNodeWithText("Cockpit Hub").assertIsDisplayed()
                compose.onNodeWithTag("cockpit-master-toggle").assertHeightIsAtLeast(Tokens.TouchTarget)
                if (compose.onAllNodesWithTag("cockpit-perm-accessibility").fetchSemanticsNodes().isNotEmpty()) {
                    compose.onNodeWithTag("cockpit-perm-accessibility").assertHeightIsAtLeast(Tokens.TouchTarget)
                }
                if (compose.onAllNodesWithTag("cockpit-perm-notifications").fetchSemanticsNodes().isNotEmpty()) {
                    compose.onNodeWithTag("cockpit-perm-notifications").assertHeightIsAtLeast(Tokens.TouchTarget)
                }
            },
        )
    }

    @Test
    fun expandedIslandTorchOffShowsIconOnlyAndRevealsLiquidSliderOnTap() {
        var torchOn by mutableStateOf(false)
        val slotState = CockpitSlotState(
            primary = CockpitLiveActivity.IdleQuickDockActivity(),
            isExpanded = true,
        )
        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(Variant.STANDARD.fontScale)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            ExpandedCockpitCard(
                                slotState = slotState,
                                telemetry = syntheticTelemetry,
                                torchState = TorchUiState(
                                    available = true,
                                    isOn = torchOn,
                                    brightnessLevel = 4,
                                    maxLevel = 5,
                                    supportsBrightnessSlider = true,
                                    sosActive = false,
                                ),
                                quickControls = syntheticQuickControls,
                                pinnedApps = syntheticPinned,
                                onCollapse = {},
                                onCycleNext = {},
                                onCyclePrevious = {},
                                onSoftDismiss = {},
                                onRestoreDismissed = {},
                                onTapActivity = {},
                                onStopDesktopDrop = {},
                                onOpenDriveLiftCockpit = {},
                                onToggleInlineReply = {},
                                onSendWhatsAppReply = { _, _ -> },
                                onToggleTorch = { torchOn = !torchOn },
                                onTorchBrightnessChange = {},
                                onToggleTorchSos = {},
                                onLaunchPinnedApp = {},
                            )
                        }
                    }
                }
            }
            pump(8)

            // 5-Control Quick Deck readouts visible.
            compose.onNodeWithText("StormFiber-46B6-5G").assertIsDisplayed()
            compose.onNodeWithText("14.2 GB / mo").assertIsDisplayed()
            compose.onNodeWithText("2 connected").assertIsDisplayed()
            compose.onNodeWithText("Ringer").assertIsDisplayed()

            // Torch OFF shows ONLY icon-only Flash button (zero text labels, zero slider, zero SOS).
            compose.onNodeWithTag("cockpit-torch-toggle").assertHeightIsAtLeast(Tokens.TouchTarget)
            assertTrue(compose.onAllNodesWithText("Flashlight off", substring = true).fetchSemanticsNodes().isEmpty())
            assertTrue(compose.onAllNodesWithText("Level ", substring = true).fetchSemanticsNodes().isEmpty())
            assertTrue(compose.onAllNodesWithTag("cockpit-torch-slider").fetchSemanticsNodes().isEmpty())
            assertTrue(compose.onAllNodesWithTag("cockpit-torch-sos").fetchSemanticsNodes().isEmpty())

            // Tap icon-only Flash -> Torch ON smoothly reveals liquid-glass slider + % + SOS chip.
            compose.onNodeWithTag("cockpit-torch-toggle").performClick()
            pump(12)
            compose.onNodeWithTag("cockpit-torch-slider").assertIsDisplayed()
            compose.onNodeWithText("80%").assertIsDisplayed()
            compose.onNodeWithTag("cockpit-torch-sos").assertIsDisplayed()

            // Tap Flash again -> Torch OFF collapses slider & SOS cleanly.
            compose.onNodeWithTag("cockpit-torch-toggle").performClick()
            pump(12)
            assertTrue(compose.onAllNodesWithTag("cockpit-torch-slider").fetchSemanticsNodes().isEmpty())
            assertTrue(compose.onAllNodesWithTag("cockpit-torch-sos").fetchSemanticsNodes().isEmpty())
        }
    }

    /** The redesigned panel as it opens on a normal day: networks, last minute, switches, DNS, apps. */
    @Test
    fun livingCockpitPanelShowsBothNetworksTheLastMinuteAndEverySwitch() {
        val history = RateHistory { 100_000L }.apply {
            for (second in 0..60) {
                push(
                    up = 90_000L + 70_000L * (second * 7 % 11) / 10,
                    down = 400_000L + 900_000L * (second * 5 % 13) / 12,
                    at = 40_000L + second * 1_000L,
                )
            }
        }
        val controls = syntheticQuickControls.copy(
            privateDns = PrivateDnsTileState(PrivateDnsMode.HOSTNAME, "dns.example.net", canSwitch = true, label = "dns.example.net"),
            androidAuto = AndroidAutoTileState(installed = true, enabled = true),
        )
        launchAndAssert(
            name = "cockpit-living-panel",
            content = {
                CompositionLocalProvider(
                    LocalIdleNetworkOverride provides IdleNetworkSnapshot(IdleNetworkKind.WIFI, "Wi-Fi", 212_000L, 1_400_000L),
                    LocalIslandWifiSignalOverride provides WifiSignal(WifiSignalState.CONNECTED, -65),
                    LocalIslandMobileSignalOverride provides MobileSignal(MobileSignalState.CONNECTED, level = 3, dbm = -101, networkType = "4G"),
                    LocalRateHistory provides history,
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(Tokens.Medium),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        ExpandedCockpitCard(
                            slotState = CockpitSlotState(isExpanded = true),
                            telemetry = DriveLiftTelemetrySummary(isDesktopDropRunning = false, isDropAvailable = true),
                            torchState = TorchUiState(available = true, isOn = true, brightnessLevel = 4, maxLevel = 5, supportsBrightnessSlider = true),
                            quickControls = controls,
                            pinnedApps = syntheticPinned,
                            onCollapse = {},
                            onCycleNext = {},
                            onCyclePrevious = {},
                            onSoftDismiss = {},
                            onRestoreDismissed = {},
                            onTapActivity = {},
                            onStopDesktopDrop = {},
                            onOpenDriveLiftCockpit = {},
                            onToggleInlineReply = {},
                            onSendWhatsAppReply = { _, _ -> },
                            onToggleTorch = {},
                            onTorchBrightnessChange = {},
                            onToggleTorchSos = {},
                            onLaunchPinnedApp = {},
                        )
                    }
                }
            },
            verify = {
                val card = compose.onNodeWithTag("cockpit-expanded-card").getBoundsInRoot()
                val tags = listOf(
                    "cockpit-tile-wifi", "cockpit-tile-data", "cockpit-tile-bluetooth", "cockpit-tile-ringer",
                    "cockpit-torch-toggle", "cockpit-tile-android-auto", "cockpit-tile-dns",
                )
                tags.forEach { tag ->
                    val box = compose.onNodeWithTag(tag)
                        .assertHeightIsAtLeast(Tokens.TouchTarget)
                        .assertWidthIsAtLeast(Tokens.TouchTarget)
                        .getUnclippedBoundsInRoot()
                    assertTrue("$tag starts inside the panel", box.left >= card.left)
                    assertTrue("$tag ends inside the panel", box.right <= card.right)
                }
                compose.onAllNodesWithText("-65 dBm", useUnmergedTree = true)[0].assertExists()
                compose.onNodeWithText("dns.example.net").assertExists()
                compose.onNodeWithTag("cockpit-torch-slider").assertExists()
                // The two networks never lie over each other.
                val wifi = compose.onNodeWithTag("cockpit-tile-wifi").getUnclippedBoundsInRoot()
                val data = compose.onNodeWithTag("cockpit-tile-data").getUnclippedBoundsInRoot()
                assertTrue("mobile data ends before the big Wi-Fi ball", data.right <= wifi.left)
            },
        )
    }

    @Test
    fun expandedIslandDisablesTorchWhenCameraBusy() {
        val slotState = CockpitSlotState(
            primary = CockpitLiveActivity.IdleQuickDockActivity(),
            isExpanded = true,
        )
        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(Variant.STANDARD.fontScale)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            ExpandedCockpitCard(
                                slotState = slotState,
                                telemetry = syntheticTelemetry,
                                torchState = TorchUiState(
                                    available = false,
                                    isOn = false,
                                    cameraInUse = true,
                                ),
                                quickControls = syntheticQuickControls,
                                pinnedApps = syntheticPinned,
                                onCollapse = {},
                                onCycleNext = {},
                                onCyclePrevious = {},
                                onSoftDismiss = {},
                                onRestoreDismissed = {},
                                onTapActivity = {},
                                onStopDesktopDrop = {},
                                onOpenDriveLiftCockpit = {},
                                onToggleInlineReply = {},
                                onSendWhatsAppReply = { _, _ -> },
                                onToggleTorch = {},
                                onTorchBrightnessChange = {},
                                onToggleTorchSos = {},
                                onLaunchPinnedApp = {},
                            )
                        }
                    }
                }
            }
            pump(8)

            compose.onNodeWithTag("cockpit-torch-toggle").assertIsNotEnabled()
            assertTrue(compose.onAllNodesWithTag("cockpit-torch-slider").fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun collapsedPillTapAndLongPressExpandAndCollapse() {
        var expanded by mutableStateOf(false)
        var collapseFinishedCount = 0
        val slot = CockpitSlotState(
            primary = CockpitLiveActivity.TimerRecordingActivity(
                id = "sysrec_1",
                label = "Screen recording",
                timeText = "Active",
                isRecording = true,
                packageName = "com.android.systemui",
            ),
            secondary = null,
            isExpanded = false,
        )

        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(Variant.STANDARD.fontScale)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            DynamicIslandOverlay(
                                slotState = slot.copy(isExpanded = expanded),
                                telemetry = syntheticTelemetry,
                                torchState = TorchUiState(available = true),
                                quickControls = syntheticQuickControls,
                                pinnedApps = syntheticPinned,
                                onTapPrimary = {},
                                onTapSecondary = { expanded = true },
                                onExpand = { expanded = true },
                                onCollapse = { expanded = false },
                                onCollapseAnimationFinished = { collapseFinishedCount++ },
                                onCycleNext = {},
                                onCyclePrevious = {},
                                onSoftDismiss = {},
                                onRestoreDismissed = {},
                                onStopDesktopDrop = {},
                                onOpenDriveLiftCockpit = {},
                                onToggleInlineReply = {},
                                onSendWhatsAppReply = { _, _ -> },
                                onToggleTorch = {},
                                onTorchBrightnessChange = {},
                                onToggleTorchSos = {},
                                onLaunchPinnedApp = {},
                            )
                        }
                    }
                }
            }
            pump(8)

            // Collapsed pill has >= 52dp hit target and expands on single tap.
            compose.onNodeWithTag("cockpit-primary-pill")
                .assertHeightIsAtLeast(Tokens.Cockpit.PillTouchTargetHeight)
                .performClick()
            pump(18)
            compose.onNodeWithTag("cockpit-expanded-card").assertIsDisplayed()
            compose.onNodeWithText("Screen recording").assertIsDisplayed()
            compose.onNodeWithTag("cockpit-expanded-open-app").assertIsDisplayed()

            // Collapse completes spring morph and invokes onCollapseAnimationFinished callback.
            compose.onNodeWithTag("cockpit-collapse").performClick()
            pump(18)
            compose.onNodeWithTag("cockpit-primary-pill").assertIsDisplayed()
            assertTrue(collapseFinishedCount >= 1)

            // Long-press also expands the card cleanly.
            compose.onNodeWithTag("cockpit-primary-pill").performTouchInput { longClick() }
            pump(18)
            compose.onNodeWithTag("cockpit-expanded-card").assertIsDisplayed()
        }
    }

    @Test
    fun masterWidgetKeepsControlsAndPinnedAppsRowsSeparateOnIslandToggle() {
        var islandOn by mutableStateOf(true)
        val apps = listOf(
            PinnedAppInfo("com.alfalah.mobile", "Alfa", iconBitmap = syntheticIconBitmap(0xFF34D399.toInt())),
            PinnedAppInfo("com.android.chrome", "Chrome", iconBitmap = syntheticIconBitmap(0xFF38BDF8.toInt())),
        )
        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(Variant.STANDARD.fontScale)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            CockpitMasterWidgetCard(
                                clockTimeLabel = "11:15 PM",
                                clockDateLabel = "Sat, Nov 21",
                                alarm = syntheticAlarm,
                                telemetry = syntheticTelemetry,
                                freeStorageLabel = "118 GB free",
                                batteryLabel = "84% batt",
                                torchOn = false,
                                islandOn = islandOn,
                                pinnedApps = apps,
                                onToggleIsland = { islandOn = !islandOn },
                            )
                        }
                    }
                }
            }
            pump(8)

            // Verify pinned apps live in cockpit-widget-pinned-row, never cockpit-widget-controls-row.
            compose.onNodeWithTag("cockpit-widget-controls-row").assertIsDisplayed()
            compose.onNodeWithTag("cockpit-widget-pinned-row").assertIsDisplayed()
            compose.onNode(
                hasText("Alfa") and hasAnyAncestor(hasTestTag("cockpit-widget-pinned-row")),
                useUnmergedTree = true,
            ).assertIsDisplayed()
            assertTrue(
                compose.onAllNodes(
                    hasText("Alfa") and hasAnyAncestor(hasTestTag("cockpit-widget-controls-row")),
                    useUnmergedTree = true,
                ).fetchSemanticsNodes().isEmpty(),
            )

            // Toggle Island On -> Island and confirm Alfa stays strictly in cockpit-widget-pinned-row.
            compose.onNodeWithTag("cockpit-widget-toggle-island").performClick()
            pump(8)
            compose.onNodeWithTag("cockpit-widget-toggle-island").assert(hasText("Island"))
            compose.onNode(
                hasText("Alfa") and hasAnyAncestor(hasTestTag("cockpit-widget-pinned-row")),
                useUnmergedTree = true,
            ).assertIsDisplayed()
            assertTrue(
                compose.onAllNodes(
                    hasText("Alfa") and hasAnyAncestor(hasTestTag("cockpit-widget-controls-row")),
                    useUnmergedTree = true,
                ).fetchSemanticsNodes().isEmpty(),
            )
        }
    }

    @Test
    fun persistedIslandDisabledBlocksNotificationRemountAndStampsBuildVersion() {
        val cockpit = Graph.get(app).cockpit
        runBlocking {
            cockpit.prefsRepo.setMasterEnabled(true)
            cockpit.prefsRepo.setMasterEnabled(false)
        }

        assertFalse(cockpit.prefsRepo.state.value.masterEnabled)
        assertFalse(cockpit.prefsRepo.isMasterEnabledMirrored())
        assertFalse(
            app.getSharedPreferences("cockpit_prefs_sync", Context.MODE_PRIVATE)
                .getBoolean("master_enabled", true),
        )
        runBlocking {
            assertFalse(cockpit.prefsRepo.readCurrentMasterEnabled())
        }

        cockpit.coordinator.upsertActivity(
            CockpitLiveActivity.WhatsAppAlertActivity(
                id = "wa_blocked",
                senderName = "Amina",
                messageSnippet = "Arrived",
                notificationKey = "k_blocked",
                canInlineReply = true,
            ),
        )
        assertFalse(
            CockpitOverlayService.shouldMountFallbackOverlay(
                masterEnabled = cockpit.prefsRepo.isMasterEnabledMirrored(),
                hasOverlayPermission = true,
                accessibilityOverlayActive = false,
            ),
        )

        assertEquals(
            "DriveLift 1.0.0-preview.125 (build 117)",
            appVersionLabel(app, buildStamp = ""),
        )
        assertEquals(
            "DriveLift 1.0.0-preview.125 (build 117 \u00B7 PR #78 @ a1d8b31)",
            appVersionLabel(app, buildStamp = "PR #78 @ a1d8b31"),
        )
    }

    @Test
    fun bentoHudRendersLowBatteryDisabledTilesAndLightContrastCleanly() {
        var dropOn by mutableStateOf(false)
        var torchOn by mutableStateOf(false)
        var islandOn by mutableStateOf(false)
        val noAlarm = NextAlarmUiModel(
            hasAlarm = false,
            formattedTime = "No alarm set",
            countdownMode = AlarmCountdownMode.NONE,
            chronometerBaseElapsedMs = null,
            countdownText = "No alarm set",
            triggerAtMillis = null,
        )
        val lowBattery = BatteryHudMetric(
            percent = 18,
            fraction = 0.18f,
            valueText = "18%",
            label = "LOW",
            isCharging = false,
            isLow = true,
        )
        val ramMetric = CockpitHudBitmapRenderer.formatRamHudMetric(
            availBytes = (1.5 * 1024 * 1024 * 1024).toLong(),
            totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
        )
        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(Variant.STANDARD.fontScale)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Medium)) {
                                // Light wallpaper contrast + disabled Torch/Drop state.
                                CockpitMasterWidgetCard(
                                    clockTimeLabel = "08:00 AM",
                                    clockDateLabel = "Sun, Nov 22",
                                    alarm = noAlarm,
                                    telemetry = DriveLiftTelemetrySummary(
                                        isDesktopDropRunning = false,
                                        isDropAvailable = false,
                                        statusHeadline = "Ready",
                                    ),
                                    freeStorageLabel = "118 GB free",
                                    batteryLabel = "18% batt",
                                    torchOn = false,
                                    islandOn = false,
                                    pinnedApps = syntheticPinned,
                                    torchAvailable = false,
                                    dropAvailable = false,
                                    batteryMetric = lowBattery,
                                    ramMetric = ramMetric,
                                    wallpaperGradientColors = listOf(Color(0xFFE8EAF0), Color(0xFFD0D6E4)),
                                )
                                // Dark wallpaper contrast + interactive active toggles.
                                CockpitMasterWidgetCard(
                                    clockTimeLabel = "08:00 AM",
                                    clockDateLabel = "Sun, Nov 22",
                                    alarm = syntheticAlarm,
                                    telemetry = DriveLiftTelemetrySummary(
                                        isDesktopDropRunning = dropOn,
                                        statusHeadline = if (dropOn) "Drop 42.0 MB/s" else "Ready",
                                    ),
                                    freeStorageLabel = "118 GB free",
                                    batteryLabel = "84% batt",
                                    torchOn = torchOn,
                                    islandOn = islandOn,
                                    pinnedApps = syntheticPinned,
                                    batteryMetric = BatteryHudMetric(84, 0.84f, "84%", "CHRG", isCharging = true),
                                    ramMetric = ramMetric,
                                    onToggleDrop = { dropOn = !dropOn },
                                    onToggleTorch = { torchOn = !torchOn },
                                    onToggleIsland = { islandOn = !islandOn },
                                )
                            }
                        }
                    }
                }
            }
            pump(8)

            compose.onNodeWithText("No alarm set").assertIsDisplayed()
            compose.onNodeWithText("Cam Busy").assertIsDisplayed()
            compose.onNodeWithText("Drop \u00B7 Offline").assertIsDisplayed()
            compose.onAllNodesWithText("READY")[0].assertIsDisplayed()
            compose.onAllNodesWithTag("cockpit-widget-toggle-drop")[0].assertIsNotEnabled()
            compose.onAllNodesWithTag("cockpit-widget-toggle-torch")[0].assertIsNotEnabled()

            compose.onAllNodesWithTag("cockpit-widget-toggle-drop")[1]
                .assertHeightIsAtLeast(Tokens.Cockpit.HudControlHeight)
                .assert(hasText("Drop"))
                .performClick()
            compose.onAllNodesWithTag("cockpit-widget-toggle-torch")[1]
                .assertHeightIsAtLeast(Tokens.Cockpit.HudControlHeight)
                .assert(hasText("Torch"))
                .performClick()
            compose.onAllNodesWithTag("cockpit-widget-toggle-island")[1]
                .assertHeightIsAtLeast(Tokens.Cockpit.HudControlHeight)
                .assert(hasText("Island"))
                .performClick()
            pump(8)

            compose.onNodeWithText("DROP LIVE").assertIsDisplayed()
            compose.onAllNodesWithTag("cockpit-widget-toggle-drop")[1].assert(hasText("Stop"))
            compose.onAllNodesWithTag("cockpit-widget-toggle-torch")[1].assert(hasText("Torch On"))
            compose.onAllNodesWithTag("cockpit-widget-toggle-island")[1].assert(hasText("Island On"))
        }
    }

    // ------------------------------------------------------------------------------------------
    // Cockpit v3 live activities: call, screen recording, navigation and activity swapping.
    // Images go to build/outputs/screenshots/v3/ so the flat screenshot count CI checks is unchanged.
    // ------------------------------------------------------------------------------------------

    private val v3Directory = "v3"
    private val v3FixedNow: () -> Long = { FIXED_TIME_MS }

    private fun v3Call(state: CallState, isVideo: Boolean = false) = CockpitLiveActivity.CallActivity(
        id = "call_v3",
        callerName = "Amina Khan",
        sourceLabel = if (isVideo) "WhatsApp Video" else "WhatsApp Audio",
        isVideo = isVideo,
        state = state,
        startedAtMs = FIXED_TIME_MS - 134_000L,
        packageName = "com.whatsapp",
        notificationKey = "notif_call_v3",
    )

    private fun v3Recording() = CockpitLiveActivity.ScreenRecordingActivity(
        id = "screenrec_v3",
        startedAtMs = FIXED_TIME_MS - 6_000L,
        notificationKey = "notif_rec_v3",
    )

    private fun v3Navigation() = CockpitLiveActivity.MapsNavActivity(
        maneuverText = "North",
        distanceText = "90 ft",
        etaText = "12 min",
        turnDirection = MapsTurnDirection.STRAIGHT,
        roadText = "North",
        destinationText = "San Francisco",
        notificationKey = "notif_nav_v3",
        remainingTripKm = 8.4,
        droveTripKm = 3.2,
        speedKmh = 64,
    )

    private fun v3Slot(queue: List<CockpitLiveActivity>, index: Int = 0) = CockpitSlotState(
        primary = queue[index],
        secondary = if (queue.size > 1) queue[(index + 1) % queue.size] else null,
        visibleQueue = queue,
        isExpanded = false,
        activeIndex = index,
    )

    @androidx.compose.runtime.Composable
    private fun V3Section(caption: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.Snug),
        ) {
            Text(
                text = caption,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            content()
        }
    }

    @androidx.compose.runtime.Composable
    private fun V3Pill(slot: CockpitSlotState, cutoutWidthDp: Int = 0) {
        CollapsedSplitIslandRow(
            slotState = slot,
            widthDeltaDp = 0,
            cutoutWidthDp = cutoutWidthDp,
            onTapPrimary = {},
            onTapSecondary = {},
            onLongPressExpand = {},
            onCycleNext = {},
            onCyclePrevious = {},
        )
    }

    @androidx.compose.runtime.Composable
    private fun V3Card(
        slot: CockpitSlotState,
        audio: CallAudioUiState = CallAudioUiState(),
        onCollapse: () -> Unit = {},
        onCycleNext: () -> Unit = {},
        onCyclePrevious: () -> Unit = {},
        onTapActivity: (CockpitLiveActivity) -> Unit = {},
    ) {
        ExpandedCockpitCard(
            slotState = slot.copy(isExpanded = true),
            telemetry = syntheticTelemetry,
            torchState = TorchUiState(available = true),
            pinnedApps = syntheticPinned,
            onCollapse = onCollapse,
            onCycleNext = onCycleNext,
            onCyclePrevious = onCyclePrevious,
            onSoftDismiss = {},
            onRestoreDismissed = {},
            onTapActivity = onTapActivity,
            onStopDesktopDrop = {},
            onOpenDriveLiftCockpit = {},
            onToggleInlineReply = {},
            onSendWhatsAppReply = { _, _ -> },
            onToggleTorch = {},
            onTorchBrightnessChange = {},
            onToggleTorchSos = {},
            onLaunchPinnedApp = {},
            callAudio = audio,
        )
    }

    @androidx.compose.runtime.Composable
    private fun V3Frame(content: @androidx.compose.runtime.Composable () -> Unit) {
        CompositionLocalProvider(LocalCockpitNowMs provides v3FixedNow) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = Tokens.Medium, vertical = Tokens.Edge),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Section),
            ) {
                content()
            }
        }
    }

    private fun v3Download(total: Long = 48_000_000L, secondsLeft: Long = 72L) =
        CockpitLiveActivity.TransferActivity(
            id = CockpitLiveActivity.ID_DOWNLOAD,
            title = "clip_2026.mp4",
            subtitle = "25% to DriveLift",
            speedText = "2.1 MB/s",
            progressFraction = if (total > 0) 0.25f else null,
            isDesktopDrop = false,
            canStop = false,
            download = CockpitLiveActivity.DownloadFigures(
                bytesDone = 12_000_000L,
                bytesTotal = total,
                bytesPerSecond = 2_100_000L,
                secondsLeft = if (total > 0) secondsLeft else -1L,
            ),
        )

    /**
     * Owner request, 14 December 2026: a download shows a moving ring, time left, size left and total
     * size. Owner report, 16 December 2026: the speed shows under the time left, and the heat warning
     * still shows beside the ring while the phone is hot.
     */
    @Test
    fun v3DownloadPillShowsRingTimeLeftSizeLeftAndTotal() {
        val known = v3Slot(listOf(v3Download()))
        val unknown = v3Slot(listOf(v3Download(total = -1L)))
        val reading = v3Slot(
            listOf(
                v3Download(total = -1L).let { activity ->
                    activity.copy(
                        title = "instagram.com",
                        subtitle = "Reading the link",
                        speedText = "",
                        download = CockpitLiveActivity.DownloadFigures(bytesDone = 0L, reading = true),
                    )
                },
            ),
        )
        val hot = IslandBatteryChipState(
            mode = IslandBatteryChipMode.HEAT_WARNING,
            topText = "43\u00B0",
            bottomText = "hot",
            level = 0.6f,
            isCharging = false,
            spokenDescription = "Warning, phone battery is hot, 42.6 \u00B0C, battery 60 percent",
            temperatureTenthsC = 426,
        )
        launchAndAssert(
            name = "cockpit-v3-download",
            directory = v3Directory,
            content = {
                CompositionLocalProvider(LocalIslandBatteryChipOverride provides IslandBatteryChipOverride(null)) {
                    V3Frame {
                        V3Section("Collapsed pill: ring, time left over speed, size left of total") { V3Pill(known) }
                        V3Section("Collapsed pill: the server sent no size") { V3Pill(unknown) }
                        V3Section("Collapsed pill: phone is hot") {
                            CompositionLocalProvider(
                                LocalIslandBatteryChipOverride provides IslandBatteryChipOverride(hot),
                            ) { V3Pill(known) }
                        }
                        // Owner report, 18 December 2026: the pill shows while the post is still read.
                        V3Section("Collapsed pill: reading the link, before the first byte") { V3Pill(reading) }
                        V3Section("Expanded card") { V3Card(known) }
                    }
                }
            },
            verify = { variant ->
                compose.onAllNodesWithText("Reading", useUnmergedTree = true)[0].assertIsDisplayed()
                // At 1.5x text the left side has no room for a second line: the speed then takes the place of the
                // total size, and on the hot pill the heat sign keeps its place before the time left does.
                val large = variant.fontScale >= 1.5f
                compose.onAllNodesWithTag("cockpit-download-ring", useUnmergedTree = true)[0].assertIsDisplayed()
                if (!large) {
                    compose.onAllNodesWithTag("cockpit-download-speed", useUnmergedTree = true)[0].assert(hasText("2.1 MB/s"))
                    assertAlertTitleInFull(
                        compose.onAllNodesWithTag("cockpit-download-speed", useUnmergedTree = true)[0], "2.1 MB/s",
                    )
                }
                // Only the hot pill carries the warning sign, and it sits before the ring.
                compose.onAllNodesWithTag("cockpit-island-heat-glyph", useUnmergedTree = true).assertCountEquals(1)
                val sign = compose.onAllNodesWithTag("cockpit-island-heat-glyph", useUnmergedTree = true)[0].getBoundsInRoot()
                val hotRing = compose.onAllNodesWithTag("cockpit-download-ring", useUnmergedTree = true)[2].getBoundsInRoot()
                assertTrue("the heat sign must end before the ring", sign.right <= hotRing.left)
                if (!large) {
                    compose.onAllNodesWithTag("cockpit-download-speed", useUnmergedTree = true)[1].assert(hasText("2.1 MB/s"))
                }
                compose.onAllNodesWithTag("cockpit-download-eta", useUnmergedTree = true)[0].assert(hasText("1m 12s"))
                assertAlertTitleInFull(
                    compose.onAllNodesWithTag("cockpit-download-eta", useUnmergedTree = true)[0], "1m 12s",
                )
                compose.onAllNodesWithTag("cockpit-download-left", useUnmergedTree = true)[0].assert(hasText("36 MB left"))
                assertAlertTitleInFull(
                    compose.onAllNodesWithTag("cockpit-download-left", useUnmergedTree = true)[0], "36 MB left",
                )
                // Owner report, 30 December 2026: the speed is on both pills that know it, at every text size.
                val speeds = compose.onAllNodesWithTag("cockpit-download-speed", useUnmergedTree = true)
                speeds.assertCountEquals(2)
                for (at in 0..1) {
                    speeds[at].assert(hasText("2.1 MB/s"))
                    assertAlertTitleInFull(speeds[at], "2.1 MB/s")
                }
                val totals = compose.onAllNodesWithTag("cockpit-download-total", useUnmergedTree = true)
                val etaEnds = compose.onAllNodesWithTag("cockpit-download-eta", useUnmergedTree = true)[0].getBoundsInRoot().right
                // Where the first pill has the speed on the right, its total size is on the card alone.
                val firstTotal = if (speeds[0].getBoundsInRoot().left >= etaEnds) -1 else 0
                if (firstTotal == 0) totals[0].assert(hasText("of 48 MB"))
                // With no size, the time is unknown: the ring stands alone and the speed goes right.
                if (large) {
                    // At 1.5x the text is measured as drawn: the time left shows on the plain pill,
                    // and on the hot pill too when it has room beside the heat sign.
                    val etas = compose.onAllNodesWithTag("cockpit-download-eta", useUnmergedTree = true).fetchSemanticsNodes().size
                    assertTrue("time left shows at large text", etas in 1..2)
                } else {
                    compose.onAllNodesWithTag("cockpit-download-eta", useUnmergedTree = true).assertCountEquals(2)
                }
                compose.onAllNodesWithTag("cockpit-download-left", useUnmergedTree = true)[1].assert(hasText("12 MB"))
                totals[firstTotal + 1].assert(hasText("2.1 MB/s"))
                compose.onNodeWithTag("cockpit-download-detail", useUnmergedTree = true)
                    .assert(hasText("36 MB left of 48 MB · 1m 12s left · 2.1 MB/s"))
                // Codex review: the open button on a download goes to the Downloader, and says so.
                compose.onNodeWithTag("cockpit-expanded-open-app")
                    .assert(hasContentDescription("Open Downloader"))
                val eta = compose.onAllNodesWithTag("cockpit-download-eta", useUnmergedTree = true)[0].getBoundsInRoot()
                val left = compose.onAllNodesWithTag("cockpit-download-left", useUnmergedTree = true)[0].getBoundsInRoot()
                assertTrue("time left must end before the size left", eta.right <= left.left)
                if (!large) {
                    val speed = compose.onAllNodesWithTag("cockpit-download-speed", useUnmergedTree = true)[0].getBoundsInRoot()
                    assertTrue("the speed must end before the size left", speed.right <= left.left)
                    assertTrue("the speed sits under the time left", speed.top >= eta.bottom)
                }
            },
        )
    }

    /**
     * Owner report, 30 December 2026: "No where speed of downloading & uploading mentioned". His pill was as wide as it
     * may get and the camera's place took the rest, so the speed gave way. It now stands across the camera instead.
     */
    @Test
    fun v3TransferPillKeepsItsSpeedBesideAWideCamera() {
        fun moving(direction: CockpitLiveActivity.TransferDirection) = v3Slot(
            listOf(
                v3Download().copy(
                    title = "clip_2026.mp4",
                    download = CockpitLiveActivity.DownloadFigures(
                        bytesDone = 100_000_000L,
                        bytesTotal = 1_500_000_000L,
                        bytesPerSecond = 2_300_000L,
                        secondsLeft = 610L,
                        direction = direction,
                    ),
                ),
            ),
        )
        val up = moving(CockpitLiveActivity.TransferDirection.UP)
        val down = moving(CockpitLiveActivity.TransferDirection.DOWN)
        launchAndAssert(
            name = "cockpit-v3-transfer-speed",
            directory = v3Directory,
            content = {
                CompositionLocalProvider(LocalIslandBatteryChipOverride provides IslandBatteryChipOverride(null)) {
                    V3Frame {
                        V3Section("Upload, narrow camera") { V3Pill(up, cutoutWidthDp = 32) }
                        V3Section("Upload, wide camera") { V3Pill(up, cutoutWidthDp = 76) }
                        V3Section("Download, wide camera") { V3Pill(down, cutoutWidthDp = 76) }
                    }
                }
            },
            verify = { variant ->
                val etas = compose.onAllNodesWithTag("cockpit-download-eta", useUnmergedTree = true)
                etas.assertCountEquals(3)
                for (at in 0..2) etas[at].assert(hasText("10m"))
                compose.onAllNodesWithTag("cockpit-download-left", useUnmergedTree = true)[1].assert(hasText("1.4 GB left"))
                // At every text size the amount left and the speed can be read whole, beside any camera.
                val speeds = compose.onAllNodesWithTag("cockpit-download-speed", useUnmergedTree = true)
                speeds.assertCountEquals(3)
                for (at in 0..2) {
                    assertAlertTitleInFull(speeds[at], "2.3 MB/s")
                    assertAlertTitleInFull(
                        compose.onAllNodesWithTag("cockpit-download-left", useUnmergedTree = true)[at], "1.4 GB left",
                    )
                }
                if (variant.fontScale < 1.5f) {
                    assertTrue("under the time left", speeds[0].getBoundsInRoot().top >= etas[0].getBoundsInRoot().bottom)
                    for (at in 1..2) {
                        assertTrue("across the camera", speeds[at].getBoundsInRoot().left > etas[at].getBoundsInRoot().right + 76.dp)
                    }
                    // Where the speed is, the total is not.
                    compose.onAllNodesWithTag("cockpit-download-total", useUnmergedTree = true).assertCountEquals(1)
                }
            },
        )
    }

    @Test
    fun v3IncomingCallBannerKeepsDeclineAndAnswerClearOfTheCallerName() {
        val slot = v3Slot(listOf(v3Call(CallState.INCOMING)))
        launchAndAssert(
            name = "cockpit-v3-call-incoming",
            directory = v3Directory,
            content = {
                V3Frame {
                    V3Section("Collapsed ringing pill") { V3Pill(slot) }
                    V3Section("Auto-expanded incoming banner") { V3Card(slot) }
                }
            },
            verify = {
                compose.onNodeWithTag("cockpit-call-incoming").assertIsDisplayed()
                val decline = compose.onNodeWithTag("cockpit-call-decline")
                    .assertHeightIsAtLeast(Tokens.TouchTarget)
                    .assertWidthIsAtLeast(Tokens.TouchTarget)
                    .getBoundsInRoot()
                val answer = compose.onNodeWithTag("cockpit-call-answer")
                    .assertHeightIsAtLeast(Tokens.TouchTarget)
                    .assertWidthIsAtLeast(Tokens.TouchTarget)
                    .getBoundsInRoot()
                val caller = compose.onNodeWithTag("cockpit-call-caller").assertIsDisplayed().getBoundsInRoot()
                assertTrue("name must end before Decline", caller.right <= decline.left)
                assertTrue("Decline must end before Answer", decline.right <= answer.left)
                compose.onNodeWithText("WhatsApp Audio").assertIsDisplayed()
            },
        )
    }

    @Test
    fun v3OngoingCallShowsTimerWaveformAndFourEvenlySpacedCircularControls() {
        val slot = v3Slot(listOf(v3Call(CallState.ONGOING)))
        launchAndAssert(
            name = "cockpit-v3-call-ongoing",
            directory = v3Directory,
            content = {
                V3Frame {
                    V3Section("Collapsed pill: timer and waveform") { V3Pill(slot) }
                    V3Section("Expanded card: speaker on, microphone live") {
                        V3Card(slot, audio = CallAudioUiState(isMuted = false, output = CallAudioOutput.SPEAKER))
                    }
                    V3Section("Expanded card: earpiece, microphone muted") {
                        V3Card(slot, audio = CallAudioUiState(isMuted = true, output = CallAudioOutput.EARPIECE))
                    }
                }
            },
            verify = {
                compose.onNodeWithTag("cockpit-call-timer", useUnmergedTree = true).assert(hasText("02:14"))
                assertAlertTitleInFull(compose.onNodeWithTag("cockpit-call-timer", useUnmergedTree = true), "02:14")
                val timer = compose.onNodeWithTag("cockpit-call-timer", useUnmergedTree = true).getBoundsInRoot()
                val waveform = compose.onNodeWithTag("cockpit-call-waveform", useUnmergedTree = true).assertIsDisplayed().getBoundsInRoot()
                assertTrue("timer must end before the waveform", timer.right <= waveform.left)

                compose.onAllNodesWithTag("cockpit-call-subtitle", useUnmergedTree = true)[0].assert(hasText("WhatsApp Audio · 02:14"))
                compose.onAllNodesWithTag("cockpit-call-info")[0].assertHeightIsAtLeast(Tokens.TouchTarget)

                for (cardIndex in 0..1) {
                    val tags = listOf("cockpit-call-audio", "cockpit-call-mute", "cockpit-call-open", "cockpit-call-hangup")
                    val card = compose.onAllNodesWithTag("cockpit-expanded-card")[cardIndex].getBoundsInRoot()
                    val buttons = tags.map { tag ->
                        compose.onAllNodesWithTag(tag)[cardIndex]
                            .assertHeightIsAtLeast(Tokens.TouchTarget)
                            .assertWidthIsAtLeast(Tokens.TouchTarget)
                            .getBoundsInRoot()
                    }
                    buttons.zipWithNext().forEach { (left, right) ->
                        assertTrue("controls must not overlap", left.right <= right.left)
                    }
                    buttons.forEach { bounds ->
                        assertTrue("control clipped on the left", bounds.left >= card.left)
                        assertTrue("control clipped on the right", bounds.right <= card.right)
                    }
                    val gaps = buttons.zipWithNext().map { (left, right) -> (right.left - left.right).value }
                    assertTrue("gaps must be balanced: $gaps", gaps.max() - gaps.min() < 1f)
                }
            },
        )
    }

    @Test
    fun v3DualActivityPillShowsASatelliteBubbleBesideThePrimaryPill() {
        val callAndRecording = v3Slot(listOf(v3Call(CallState.ONGOING), v3Recording()))
        val swiped = v3Slot(listOf(v3Call(CallState.ONGOING), v3Recording(), v3Navigation()), index = 1)
        launchAndAssert(
            name = "cockpit-v3-dual-activity",
            directory = v3Directory,
            content = {
                V3Frame {
                    V3Section("Call with screen recording in the satellite") { V3Pill(callAndRecording) }
                    V3Section("Swiped once: recording leads, navigation follows") { V3Pill(swiped) }
                }
            },
            verify = {
                val pills = compose.onAllNodesWithTag("cockpit-primary-pill")
                val bubbles = compose.onAllNodesWithTag("cockpit-secondary-bubble")
                val root = compose.onRoot().getBoundsInRoot()
                for (index in 0..1) {
                    val pill = pills[index].assertIsDisplayed().getBoundsInRoot()
                    val bubble = bubbles[index].assertIsDisplayed().getBoundsInRoot()
                    assertTrue("satellite must sit beside the pill", pill.right <= bubble.left)
                    assertTrue("satellite must stay on screen", bubble.right <= root.right)
                    assertTrue("pill must stay on screen", pill.left >= root.left)
                }
            },
        )
    }

    @Test
    fun v3ScreenRecordingPillShowsTimerAndAWhiteRingedStopButton() {
        val slot = v3Slot(listOf(v3Recording()))
        launchAndAssert(
            name = "cockpit-v3-screen-recording",
            directory = v3Directory,
            content = {
                V3Frame {
                    V3Section("Collapsed pill: pulsing dot and timer") { V3Pill(slot) }
                    V3Section("Expanded banner with Stop") { V3Card(slot) }
                }
            },
            verify = {
                compose.onNodeWithTag("cockpit-recording-timer", useUnmergedTree = true).assert(hasText("00:06"))
                compose.onNodeWithTag("cockpit-recording-clock", useUnmergedTree = true).assert(hasText("00:06"))
                compose.onNodeWithText("Screen Recording").assertIsDisplayed()
                val clock = compose.onNodeWithTag("cockpit-recording-clock", useUnmergedTree = true).getBoundsInRoot()
                val stop = compose.onNodeWithTag("cockpit-recording-stop")
                    .assertHeightIsAtLeast(Tokens.TouchTarget)
                    .assertWidthIsAtLeast(Tokens.TouchTarget)
                    .getBoundsInRoot()
                assertTrue("Stop must sit right of the timer", clock.right <= stop.left)
            },
        )
    }

    @Test
    fun v3NavigationCardShowsDistanceRoadAndDestinationWithoutTruncation() {
        val slot = v3Slot(listOf(v3Navigation()))
        launchAndAssert(
            name = "cockpit-v3-navigation",
            directory = v3Directory,
            content = {
                V3Frame {
                    V3Section("Collapsed pill: maneuver arrow and distance") { V3Pill(slot) }
                    V3Section("Expanded navigation card") { V3Card(slot) }
                }
            },
            verify = {
                compose.onNodeWithTag("cockpit-nav-distance", useUnmergedTree = true).assert(hasText("90 ft"))
                compose.onNodeWithTag("cockpit-nav-card-distance", useUnmergedTree = true).assert(hasText("90 ft")).assertIsDisplayed()
                compose.onNodeWithText("North").assertIsDisplayed()
                compose.onNodeWithText("San Francisco").assertIsDisplayed()
                compose.onNodeWithTag("cockpit-nav-card").assertIsDisplayed()

                // Bogus always-visible 4-arrow row is removed; single clean active turn icon leads.
                assertEquals(0, compose.onAllNodesWithTag("cockpit-nav-lanes", useUnmergedTree = true).fetchSemanticsNodes().size)
                compose.onNodeWithTag("cockpit-nav-turn-icon", useUnmergedTree = true).assertIsDisplayed()

                // Structured 4-metric Driving Navigation HUD: ETA, KM Left, Live Speed (km/h), KM Driven.
                val hudRow = compose.onNodeWithTag("cockpit-nav-hud-row", useUnmergedTree = true).assertIsDisplayed().getBoundsInRoot()
                compose.onNodeWithTag("cockpit-nav-hud-eta", useUnmergedTree = true).assertExists()
                compose.onNodeWithTag("cockpit-nav-hud-left", useUnmergedTree = true).assertExists()
                compose.onNodeWithTag("cockpit-nav-hud-speed", useUnmergedTree = true).assertExists()
                compose.onNodeWithTag("cockpit-nav-hud-driven", useUnmergedTree = true).assertExists()
                compose.onNodeWithText("12 min", useUnmergedTree = true).assertExists()
                compose.onNodeWithText("8.4 km", useUnmergedTree = true).assertExists()
                compose.onNodeWithText("64", useUnmergedTree = true).assertExists()
                compose.onNodeWithText("3.2 km", useUnmergedTree = true).assertExists()

                val header = compose.onNodeWithTag("cockpit-nav-card-distance", useUnmergedTree = true).getBoundsInRoot()
                val hairline = compose.onNodeWithTag("cockpit-nav-progress", useUnmergedTree = true).assertExists().getBoundsInRoot()
                assertTrue("HUD row sits below the turn header", hudRow.top >= header.bottom)
                assertTrue("hairline is the last line of the card", hairline.top >= hudRow.bottom)
                assertEquals("hairline is 2dp", 2f, (hairline.bottom - hairline.top).value, 0.6f)
            },
        )
    }

    @Test
    fun v3HorizontalSwipeSwapsAndVerticalSwipeCollapsesNeverBoth() {
        var nextCount = 0
        var previousCount = 0
        var collapseCount = 0
        val slot = v3Slot(listOf(v3Call(CallState.ONGOING), v3Recording()))

        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(Variant.STANDARD.fontScale)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            V3Frame {
                                V3Card(
                                    slot = slot,
                                    onCollapse = { collapseCount++ },
                                    onCycleNext = { nextCount++ },
                                    onCyclePrevious = { previousCount++ },
                                )
                            }
                        }
                    }
                }
            }
            pump(8)

            // Swipe left cycles forward; nothing collapses.
            compose.onNodeWithTag("cockpit-expanded-card").performTouchInput { swipeLeft() }
            pump(4)
            assertEquals(1, nextCount)
            assertEquals(0, previousCount)
            assertEquals(0, collapseCount)

            // Swipe right cycles back.
            compose.onNodeWithTag("cockpit-expanded-card").performTouchInput { swipeRight() }
            pump(4)
            assertEquals(1, nextCount)
            assertEquals(1, previousCount)
            assertEquals(0, collapseCount)

            // Swipe up collapses; nothing is swapped.
            compose.onNodeWithTag("cockpit-expanded-card").performTouchInput { swipeUp() }
            pump(4)
            assertEquals(1, nextCount)
            assertEquals(1, previousCount)
            assertEquals(1, collapseCount)

            // A mostly horizontal diagonal swaps and does not collapse.
            compose.onNodeWithTag("cockpit-expanded-card").performTouchInput {
                swipe(
                    start = Offset(centerX, centerY),
                    end = Offset(centerX - 320f, centerY - 90f),
                    durationMillis = 240,
                )
            }
            pump(4)
            assertEquals(2, nextCount)
            assertEquals(1, collapseCount)

            // A mostly vertical diagonal collapses and does not swap.
            compose.onNodeWithTag("cockpit-expanded-card").performTouchInput {
                swipe(
                    start = Offset(centerX, centerY),
                    end = Offset(centerX - 70f, centerY - 320f),
                    durationMillis = 240,
                )
            }
            pump(4)
            assertEquals(2, nextCount)
            assertEquals(1, previousCount)
            assertEquals(2, collapseCount)
        }
    }

    @Test
    fun v3CollapsedPillSwipesBetweenActivitiesAndIgnoresVerticalDrags() {
        var nextCount = 0
        var previousCount = 0
        var satelliteTaps = 0
        val slot = v3Slot(listOf(v3Call(CallState.ONGOING), v3Recording()))

        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(Variant.STANDARD.fontScale)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            V3Frame {
                                CollapsedSplitIslandRow(
                                    slotState = slot,
                                    widthDeltaDp = 0,
                                    onTapPrimary = {},
                                    onTapSecondary = { satelliteTaps++ },
                                    onLongPressExpand = {},
                                    onCycleNext = { nextCount++ },
                                    onCyclePrevious = { previousCount++ },
                                )
                            }
                        }
                    }
                }
            }
            pump(8)

            compose.onNodeWithTag("cockpit-collapsed-row").performTouchInput { swipeLeft() }
            pump(4)
            assertEquals(1, nextCount)
            compose.onNodeWithTag("cockpit-collapsed-row").performTouchInput { swipeRight() }
            pump(4)
            assertEquals(1, previousCount)

            // A vertical drag on the pill swaps nothing.
            compose.onNodeWithTag("cockpit-collapsed-row").performTouchInput { swipeUp() }
            pump(4)
            assertEquals(1, nextCount)
            assertEquals(1, previousCount)

            // Tapping the satellite bubble asks to swap it into the primary slot.
            compose.onNodeWithTag("cockpit-secondary-bubble").performClick()
            pump(4)
            assertEquals(1, satelliteTaps)
        }
    }

    /**
     * Owner report, 19 December 2026 on preview.90: while the phone recorded its screen the island
     * showed only the recorder's dot and stop box, and a swipe no longer brought back the default
     * view. A swipe on the recording pill now shows the signal, readout and speeds, and the next
     * swipe brings the recorder back.
     */
    @Test
    fun v3RecordingPillSwipesToTheDefaultViewAndBack() {
        val coordinator = com.drivelift.app.feature.cockpit.activities.CockpitStateCoordinator()
        coordinator.upsertActivity(v3Recording())

        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(Variant.STANDARD.fontScale)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                activity.setContent {
                    val slot by coordinator.slotState.collectAsState()
                    DriveLiftTheme {
                        GlassBackdrop {
                            V3Frame {
                                CollapsedSplitIslandRow(
                                    slotState = slot,
                                    widthDeltaDp = 0,
                                    cutoutWidthDp = 34,
                                    onTapPrimary = {},
                                    onTapSecondary = {},
                                    onLongPressExpand = {},
                                    onCycleNext = coordinator::cycleNext,
                                    onCyclePrevious = coordinator::cyclePrevious,
                                )
                            }
                        }
                    }
                }
            }
            pump(8)
            compose.onAllNodesWithContentDescription("Screen recording in progress", useUnmergedTree = true)
                .assertCountEquals(1)
            compose.onAllNodesWithTag("cockpit-idle-cutout-gap", useUnmergedTree = true).assertCountEquals(0)

            compose.onNodeWithTag("cockpit-collapsed-row").performTouchInput { swipeLeft() }
            pump(12)
            assertTrue(coordinator.slotState.value.primary is CockpitLiveActivity.IdleQuickDockActivity)
            compose.onAllNodesWithContentDescription("Screen recording in progress", useUnmergedTree = true)
                .assertCountEquals(0)
            compose.onAllNodesWithTag("cockpit-idle-cutout-gap", useUnmergedTree = true).assertCountEquals(1)
            // No battery percent on the default view (owner report, 19 December 2026).
            compose.onAllNodesWithTag("cockpit-island-power-percent", useUnmergedTree = true).assertCountEquals(0)

            compose.onNodeWithTag("cockpit-collapsed-row").performTouchInput { swipeLeft() }
            pump(12)
            assertEquals("screenrec_v3", coordinator.slotState.value.primary.id)
            compose.onAllNodesWithContentDescription("Screen recording in progress", useUnmergedTree = true)
                .assertCountEquals(1)

            compose.onNodeWithTag("cockpit-collapsed-row").performTouchInput { swipeRight() }
            pump(12)
            assertTrue(coordinator.slotState.value.primary is CockpitLiveActivity.IdleQuickDockActivity)
        }
    }

    @Test
    fun v3HubChipsSimulateEveryLiveActivityInThePreview() {
        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(Variant.STANDARD.fontScale)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            CockpitSetupContent(
                                prefs = CockpitPrefsState(masterEnabled = true),
                                telemetry = syntheticTelemetry,
                                alarm = syntheticAlarm,
                                clockTimeLabel = "11:15 PM",
                                clockDateLabel = "Sat, Nov 21",
                                freeStorageLabel = "118 GB free",
                                batteryLabel = "84% batt",
                                torchOn = false,
                                hasOverlay = true,
                                hasNotifications = true,
                                hasBatteryExemption = true,
                                hasAccessibilityOverlay = true,
                                hasLocationPermission = true,
                                hasUsageAccess = true,
                                hasBluetoothPermission = true,
                                hasDndAccess = true,
                                onGrantAccessibilityOverlay = {},
                                quickControls = syntheticQuickControls,
                                launchableApps = syntheticPinned,
                                pinnedApps = syntheticPinned,
                                onBack = {},
                                onToggleMaster = {},
                                onToggleCategory = { _, _ -> },
                                onCalibrationChange = { _, _, _ -> },
                                onResetCalibration = {},
                                onTogglePinnedApp = {},
                                onGrantOverlay = {},
                                onGrantNotifications = {},
                                onGrantBattery = {},
                                onToggleTorch = {},
                                onToggleDrop = {},
                            )
                        }
                    }
                }
            }
            pump(8)

            compose.onNodeWithTag("cockpit-preview-chips").assertIsDisplayed()

            compose.onNodeWithTag("cockpit-preview-ongoing-call").performClick()
            pump(18)
            compose.onNodeWithTag("cockpit-call-timer", useUnmergedTree = true).assertIsDisplayed()

            // A ringing call opens the island on its own; Answer turns it into an ongoing pill.
            compose.onNodeWithTag("cockpit-preview-incoming-call").performClick()
            pump(24)
            // The expanded preview panel is clickable, so its children only exist in the unmerged tree.
            compose.onNodeWithTag("cockpit-call-incoming", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag("cockpit-call-answer", useUnmergedTree = true).performClick()
            pump(24)
            compose.onNodeWithTag("cockpit-call-timer", useUnmergedTree = true).assertIsDisplayed()

            compose.onNodeWithTag("cockpit-preview-screen-recording").performClick()
            pump(18)
            compose.onNodeWithTag("cockpit-recording-timer", useUnmergedTree = true).assertIsDisplayed()

            compose.onNodeWithTag("cockpit-preview-navigation").performClick()
            pump(18)
            compose.onNodeWithTag("cockpit-nav-distance", useUnmergedTree = true).assertIsDisplayed()

            // Multi-activity: the satellite bubble appears and a tap swaps it into the primary slot.
            compose.onNodeWithTag("cockpit-preview-multi-swap").performClick()
            pump(18)
            compose.onNodeWithTag("cockpit-call-timer", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag("cockpit-secondary-bubble").assertIsDisplayed().performClick()
            pump(18)
            compose.onNodeWithTag("cockpit-recording-timer", useUnmergedTree = true).assertIsDisplayed()

            // Tapping the selected chip returns the preview to its default pair.
            compose.onNodeWithTag("cockpit-preview-multi-swap").performClick()
            pump(18)
            assertEquals(0, compose.onAllNodesWithTag("cockpit-call-timer", useUnmergedTree = true).fetchSemanticsNodes().size)
        }
    }


    // ------------------------------------------------------------------------------------------
    // Cockpit v3.2: transient system alerts on the island, the Hub controls and chips for them,
    // and the Google Maps fixes seen on a Pixel 8 Pro. Images go to build/outputs/screenshots/v3/.
    // ------------------------------------------------------------------------------------------

    private fun v3AlertSlot(
        alert: CockpitSystemAlert,
        queue: List<CockpitLiveActivity> = emptyList(),
    ): CockpitSlotState =
        if (queue.isEmpty()) CockpitSlotState(transientAlert = alert) else v3Slot(queue).copy(transientAlert = alert)

    /** Every pill stays on screen and never grows past the width that clears the status bar icons. */
    private fun assertPillsClearTheStatusIcons(count: Int) {
        val root = compose.onRoot().getBoundsInRoot()
        val pills = compose.onAllNodesWithTag("cockpit-primary-pill")
        val safeMaxWidth = computeSafePillMaxWidthDp(
            screenWidthDp = (root.right - root.left).value.toInt(),
            widthDeltaDp = 0,
            hasSatelliteBubble = false,
        )
        for (index in 0 until count) {
            val bounds = pills[index].assertIsDisplayed().getBoundsInRoot()
            assertTrue("pill $index stays on screen", bounds.left >= root.left && bounds.right <= root.right)
            assertTrue(
                "pill $index is at most ${safeMaxWidth}dp",
                (bounds.right - bounds.left).value <= safeMaxWidth + 0.5f,
            )
        }
    }

    private fun assertAlertTitle(index: Int, title: String) {
        compose.onAllNodesWithTag("cockpit-system-alert-title", useUnmergedTree = true)[index]
            .assert(hasText(title))
            .assertIsDisplayed()
    }

    /** The alert title is shown in full: no ellipsis and no overflow. */
    private fun assertAlertTitleInFull(node: SemanticsNodeInteraction, title: String) {
        node.assert(hasText(title)).assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        val detailText = "size ${layout.size}, natural width ${layout.multiParagraph.intrinsics.maxIntrinsicWidth}, " +
            "constraints ${layout.layoutInput.constraints}, lines ${layout.lineCount}"
        assertFalse("$title is cut short with an ellipsis: $detailText", layout.isLineEllipsized(0))
        assertEquals("$title must sit on one line: $detailText", 1, layout.lineCount)
        // hasVisualOverflow is not used: Compose reports width overflow whenever the laid-out text is
        // narrower than its maximum width (CircleCI job 43: "Battery low" 134 px wide in a 136 px
        // space). The text's natural width fitting its laid-out width is the real test.
        assertTrue(
            "$title is wider than the space it was given: $detailText",
            ceil(layout.multiParagraph.intrinsics.maxIntrinsicWidth) <= layout.size.width,
        )
        assertFalse("$title is cut off vertically: $detailText", layout.didOverflowHeight)
    }

    /**
     * A speed figure is shown on at least [atLeast] pills. The collapsed island adds its byte unit
     * ("12KB") only where the zone has room, so the figure is matched with or without it.
     */
    private fun assertSpeedDisplayed(figure: String, atLeast: Int = 1) {
        val nodes = compose.onAllNodesWithText(figure, substring = true)
        val shown = nodes.fetchSemanticsNodes().indices.count { nodes[it].isDisplayed() }
        assertTrue("$figure is shown on at least $atLeast pill(s), found $shown", shown >= atLeast)
    }

    private fun assertAlertDetail(index: Int, detail: String) {
        compose.onAllNodesWithTag("cockpit-system-alert-detail", useUnmergedTree = true)[index]
            .assert(hasText(detail))
            .assertIsDisplayed()
    }

    @Test
    fun v3BatteryAndEarbudsAlertsShowAsCrispPillsThatClearTheStatusIcons() {
        val alerts = listOf(
            "Charging, fast" to CockpitSystemAlert.BatteryCharging(82, isFastCharging = true, estimatedFullMinutes = 40L),
            "Battery full" to CockpitSystemAlert.BatteryFull(100),
            "Battery low" to CockpitSystemAlert.BatteryLow(15, isCritical = false),
            "Earbuds connected" to CockpitSystemAlert.EarbudsConnected("Pixel Buds Pro", batteryPercent = 76),
            "Earbuds low battery" to CockpitSystemAlert.EarbudsLowBattery("Pixel Buds Pro", batteryPercent = 12),
        )
        launchAndAssert(
            name = "cockpit-v3-alerts-battery-earbuds",
            directory = v3Directory,
            content = {
                V3Frame {
                    alerts.forEach { (caption, alert) -> V3Section(caption) { V3Pill(v3AlertSlot(alert)) } }
                }
            },
            verify = {
                assertAlertTitle(0, "Fast charging")
                assertAlertDetail(0, "82%")
                assertAlertTitle(1, "Battery full")
                assertAlertDetail(1, "100%")
                assertAlertTitle(2, "Battery low")
                assertAlertDetail(2, "15%")
                assertAlertTitle(3, "Pixel Buds Pro")
                assertAlertDetail(3, "76%")
                assertAlertTitle(4, "Pixel Buds Pro")
                assertAlertDetail(4, "12% low")
                assertPillsClearTheStatusIcons(alerts.size)
            },
        )
    }

    @Test
    fun v3AirplaneBiometricTransferRadarAndRingerAlertsShowTitleAndDetailWithoutClipping() {
        val longName = "IMG_20261123_083412_burst_042_original_edit.jpg"
        val alerts = listOf(
            "Airplane mode on" to CockpitSystemAlert.AirplaneModeChanged(enabled = true),
            "Biometric knock" to CockpitSystemAlert.BiometricFeedback(CockpitBiometricStage.SCANNING),
            "Transfer done, long file name" to CockpitSystemAlert.DriveLiftTransfer(longName, 100, isCompleted = true),
            "Desktop Drop radar" to CockpitSystemAlert.DriveLiftRadarConnected("Work laptop"),
            "Ringer silent" to CockpitSystemAlert.RingerModeChanged(
                com.drivelift.app.feature.cockpit.alerts.CockpitRingerMode.SILENT,
            ),
        )
        launchAndAssert(
            name = "cockpit-v3-alerts-airplane-biometric-drivelift-ringer",
            directory = v3Directory,
            content = {
                V3Frame {
                    alerts.forEach { (caption, alert) -> V3Section(caption) { V3Pill(v3AlertSlot(alert)) } }
                }
            },
            verify = {
                assertAlertTitle(0, "Airplane mode")
                assertAlertDetail(0, "On")
                assertAlertTitle(1, "Approve laptop")
                assertAlertDetail(1, "Scanning")
                // The long file name shrinks with an ellipsis; "Done" stays inside the pill.
                assertAlertDetail(2, "Done")
                assertAlertTitle(3, "Work laptop")
                assertAlertDetail(3, "Connected")
                assertAlertTitle(4, "Silent")
                assertEquals(
                    "Silent has no detail",
                    4,
                    compose.onAllNodesWithTag("cockpit-system-alert-detail", useUnmergedTree = true)
                        .fetchSemanticsNodes().size,
                )
                assertPillsClearTheStatusIcons(alerts.size)
                val pills = compose.onAllNodesWithTag("cockpit-primary-pill")
                val details = compose.onAllNodesWithTag("cockpit-system-alert-detail", useUnmergedTree = true)
                for (index in 0..3) {
                    val pill = pills[index].getBoundsInRoot()
                    val detail = details[index].getBoundsInRoot()
                    assertTrue("detail $index stays inside its pill", detail.right.value <= pill.right.value + 0.5f)
                }
            },
        )
    }

    @Test
    fun v3AlertOverACallKeepsTheCallAsTheSatelliteAndTheIslandReturnsToItAfterwards() {
        val queue = listOf(v3Call(CallState.ONGOING), v3Navigation())
        launchAndAssert(
            name = "cockpit-v3-alert-over-activity",
            directory = v3Directory,
            content = {
                V3Frame {
                    V3Section("Battery low over an ongoing call") {
                        V3Pill(v3AlertSlot(CockpitSystemAlert.BatteryLow(15, isCritical = false), queue))
                    }
                    V3Section("The same island once the alert has ended") { V3Pill(v3Slot(queue)) }
                    V3Section("Charging over the idle island") {
                        V3Pill(v3AlertSlot(CockpitSystemAlert.BatteryCharging(82, true, 40L)))
                    }
                }
            },
            verify = {
                assertAlertTitle(0, "Battery low")
                assertAlertTitle(1, "Fast charging")
                // Beside the call bubble the pill is narrow; both titles still show in full.
                val titles = compose.onAllNodesWithTag("cockpit-system-alert-title", useUnmergedTree = true)
                assertAlertTitleInFull(titles[0], "Battery low")
                assertAlertTitleInFull(titles[1], "Fast charging")
                assertAlertDetail(0, "15%")
                assertAlertDetail(1, "82%")
                // The call timer shows only in the second island: the alert took the first one's pill.
                assertEquals(
                    1,
                    compose.onAllNodesWithTag("cockpit-call-timer", useUnmergedTree = true)
                        .fetchSemanticsNodes().size,
                )
                // Beside the navigation satellite, at every text size, the timer shows whole (issue #110).
                assertAlertTitleInFull(compose.onNodeWithTag("cockpit-call-timer", useUnmergedTree = true), "02:14")
                // Over the call the satellite shows the call; afterwards it shows navigation; idle has none.
                // At large text "Battery low" cannot fit beside a satellite, so the call bubble steps
                // aside while the alert shows (owner decision on PR #85, option 1) and the title is in full.
                val bubbles = compose.onAllNodesWithTag("cockpit-secondary-bubble")
                val pills = compose.onAllNodesWithTag("cockpit-primary-pill")
                val islandsWithSatellite = if (it == Variant.LARGE_FONT) listOf(1) else listOf(0, 1)
                assertEquals(islandsWithSatellite.size, bubbles.fetchSemanticsNodes().size)
                islandsWithSatellite.forEachIndexed { bubbleIndex, island ->
                    val pill = pills[island].getBoundsInRoot()
                    val bubble = bubbles[bubbleIndex].assertIsDisplayed().getBoundsInRoot()
                    assertTrue("satellite of island $island sits beside its pill", pill.right <= bubble.left)
                }
            },
        )
    }

    /** A dark grey arrow on a transparent background, like the one Google Maps sends as its large icon. */
    private fun googleMapsDarkArrow(): Bitmap =
        Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply {
            val arrow = android.graphics.Path().apply {
                moveTo(64f, 16f)
                lineTo(100f, 64f)
                lineTo(78f, 64f)
                lineTo(78f, 112f)
                lineTo(50f, 112f)
                lineTo(50f, 64f)
                lineTo(28f, 64f)
                close()
            }
            Canvas(this).drawPath(arrow, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3C4043.toInt() })
        }

    @Test
    fun v3GoogleMapsTowardsHeadlineShowsTimeAndDistanceWithAVisibleManeuverArrow() {
        val arrow = googleMapsDarkArrow()
        assertEquals(ManeuverIconStyle.WHITE_TINT, ManeuverIconContrast.classify(arrow))
        val nav = LiveNotificationParser.parse(
            NotificationSnapshot(
                key = "0|com.google.android.apps.maps|7|null|1020",
                packageName = LiveNotificationParser.PKG_MAPS,
                title = "towards Main University Rd",
                text = "38 min",
                subText = "20 km • 12:20 am",
                category = android.app.Notification.CATEGORY_NAVIGATION,
                isOngoing = true,
                updatedAtMs = FIXED_TIME_MS,
                maneuverIcon = arrow,
            ),
        ) as CockpitLiveActivity.MapsNavActivity
        val slot = v3Slot(listOf(nav))
        launchAndAssert(
            name = "cockpit-v3-maps-towards-headline",
            directory = v3Directory,
            content = {
                V3Frame {
                    V3Section("Collapsed pill: time and distance, nothing dropped") { V3Pill(slot) }
                    V3Section("Expanded card: dark Maps arrow drawn white") { V3Card(slot) }
                }
            },
            verify = {
                val headline = "38 min · 20 km"
                compose.onNodeWithTag("cockpit-nav-distance", useUnmergedTree = true).assert(hasText(headline))
                compose.onNodeWithTag("cockpit-nav-card-distance", useUnmergedTree = true)
                    .assert(hasText(headline))
                    .assertIsDisplayed()
                assertEquals(
                    "the generic fallback must not appear",
                    0,
                    compose.onAllNodesWithText("Navigating", useUnmergedTree = true).fetchSemanticsNodes().size,
                )
                compose.onNodeWithText("Main University Rd").assertIsDisplayed()
                assertPillsClearTheStatusIcons(1)

                // The arrow's visibility is decided by the classification above (WHITE_TINT repaints it
                // white). Capturing the tile to pixels needs a redraw that never completes while the
                // test clock is paused, so the tile is only checked to be on screen.
                compose.onNodeWithTag("cockpit-nav-turn-icon", useUnmergedTree = true).assertIsDisplayed()
            },
        )
    }

    @androidx.compose.runtime.Composable
    private fun V3SetupHub(prefs: CockpitPrefsState) {
        CockpitSetupContent(
            prefs = prefs,
            telemetry = syntheticTelemetry,
            alarm = syntheticAlarm,
            clockTimeLabel = "11:15 PM",
            clockDateLabel = "Sat, Nov 21",
            freeStorageLabel = "118 GB free",
            batteryLabel = "84% batt",
            torchOn = false,
            hasOverlay = true,
            hasNotifications = true,
            hasBatteryExemption = true,
            hasAccessibilityOverlay = true,
            hasLocationPermission = true,
            hasUsageAccess = true,
            hasBluetoothPermission = true,
            hasDndAccess = true,
            onGrantAccessibilityOverlay = {},
            quickControls = syntheticQuickControls,
            launchableApps = syntheticPinned,
            pinnedApps = syntheticPinned,
            onBack = {},
            onToggleMaster = {},
            onToggleCategory = { _, _ -> },
            onCalibrationChange = { _, _, _ -> },
            onResetCalibration = {},
            onTogglePinnedApp = {},
            onGrantOverlay = {},
            onGrantNotifications = {},
            onGrantBattery = {},
            onToggleTorch = {},
            onToggleDrop = {},
        )
    }

    @Test
    fun v3HubSystemAlertsSectionOffersThreeSwitchesWithLedFlashOffByDefault() {
        launchAndAssert(
            name = "cockpit-v3-hub-system-alerts-section",
            directory = v3Directory,
            content = { V3SetupHub(CockpitPrefsState(masterEnabled = true)) },
            verify = {
                // Swipe the list up until the last switch is on screen. performScrollToNode waits for
                // idle, which never returns while the test clock is paused, so the list is swiped by hand.
                var swipes = 0
                while (swipes < 16 && runCatching {
                        compose.onNodeWithTag("cockpit-toggle-led-suppress").assertIsDisplayed()
                    }.isFailure
                ) {
                    compose.onNodeWithTag("cockpit-setup-list").performTouchInput {
                        swipe(
                            start = Offset(centerX, height * 0.8f),
                            end = Offset(centerX, height * 0.3f),
                            durationMillis = 200,
                        )
                    }
                    pump(8)
                    swipes += 1
                }
                compose.onNodeWithTag("cockpit-toggle-system-alerts").assertIsOn()
                compose.onNodeWithTag("cockpit-toggle-led-flash").assertIsOff()
                compose.onNodeWithTag("cockpit-toggle-led-suppress").assertIsOn()
                for (tag in listOf("cockpit-toggle-system-alerts", "cockpit-toggle-led-flash", "cockpit-toggle-led-suppress")) {
                    compose.onNodeWithTag(tag).assertHeightIsAtLeast(Tokens.TouchTarget)
                }
            },
        )
    }

    @Test
    fun v3HubChipsSimulateSystemAlertsOverThePreviewIsland() {
        // A taller phone keeps the island preview and both chip rows on screen together.
        RuntimeEnvironment.setQualifiers("w360dp-h1000dp-xhdpi")
        RuntimeEnvironment.setFontScale(1f)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            V3SetupHub(CockpitPrefsState(masterEnabled = true))
                        }
                    }
                }
            }
            pump(8)

            compose.onNodeWithTag("cockpit-preview-alert-chips").assertIsDisplayed()
            for (preview in com.drivelift.app.feature.cockpit.ui.CockpitPreviewAlert.entries) {
                compose.onNodeWithTag(preview.tag).assertExists()
            }

            compose.onNodeWithTag("cockpit-preview-alert-charging").performClick()
            pump(18)
            // Plugging in opens the island into the battery card (owner request, 12 December 2026).
            compose.onNodeWithTag("cockpit-charging-card").assertIsDisplayed()
            compose.onNodeWithTag("cockpit-charging-card-title", useUnmergedTree = true).assert(hasText("Fast charging"))
            compose.onNodeWithTag("cockpit-charging-card-percent", useUnmergedTree = true).assert(hasText("82%"))
            compose.onNodeWithTag("cockpit-charging-card-until-full", useUnmergedTree = true)
                .assert(hasText("40 min until full"))
            compose.onNodeWithTag("cockpit-charging-card-open").assertHeightIsAtLeast(Tokens.TouchTarget)
            if (record) {
                java.io.File("build/outputs/screenshots/$v3Directory/").mkdirs()
                compose.onRoot().captureRoboImage(
                    "build/outputs/screenshots/$v3Directory/cockpit-v3-hub-charging-card-preview-standard.png",
                )
            }

            // Tapping the card closes it to the small charging pill for the rest of the alert.
            compose.onNodeWithTag("cockpit-charging-card").performClick()
            pump(18)
            assertEquals(0, compose.onAllNodesWithTag("cockpit-charging-card").fetchSemanticsNodes().size)
            compose.onNodeWithTag("cockpit-system-alert-title", useUnmergedTree = true).assert(hasText("Fast charging"))
            compose.onNodeWithTag("cockpit-system-alert-detail", useUnmergedTree = true).assert(hasText("82%"))
            assertAlertTitleInFull(
                compose.onNodeWithTag("cockpit-system-alert-title", useUnmergedTree = true),
                "Fast charging",
            )
            if (record) {
                compose.onRoot().captureRoboImage(
                    "build/outputs/screenshots/$v3Directory/cockpit-v3-hub-system-alert-preview-standard.png",
                )
            }

            // A second chip replaces the first.
            compose.onNodeWithTag("cockpit-preview-alert-earbuds").performClick()
            pump(18)
            compose.onNodeWithTag("cockpit-system-alert-title", useUnmergedTree = true).assert(hasText("Pixel Buds Pro"))
            compose.onNodeWithTag("cockpit-system-alert-detail", useUnmergedTree = true).assert(hasText("76%"))

            compose.onNodeWithTag("cockpit-preview-alert-ringer").performClick()
            pump(18)
            compose.onNodeWithTag("cockpit-system-alert-title", useUnmergedTree = true).assert(hasText("Silent"))

            // The alert sits over a simulated activity, which moves to the satellite bubble.
            compose.onNodeWithTag("cockpit-preview-navigation").performClick()
            pump(18)
            compose.onNodeWithTag("cockpit-system-alert-title", useUnmergedTree = true).assert(hasText("Silent"))
            compose.onNodeWithTag("cockpit-secondary-bubble").assertIsDisplayed()

            // A ringing call takes the whole island, so the alert steps aside and returns afterwards.
            compose.onNodeWithTag("cockpit-preview-incoming-call").performClick()
            pump(24)
            assertEquals(
                0,
                compose.onAllNodesWithTag("cockpit-system-alert", useUnmergedTree = true).fetchSemanticsNodes().size,
            )
            compose.onNodeWithTag("cockpit-preview-incoming-call").performClick()
            pump(24)
            compose.onNodeWithTag("cockpit-system-alert-title", useUnmergedTree = true).assert(hasText("Silent"))

            // Tapping the selected chip clears the alert.
            compose.onNodeWithTag("cockpit-preview-alert-ringer").performClick()
            pump(18)
            assertEquals(
                0,
                compose.onAllNodesWithTag("cockpit-system-alert", useUnmergedTree = true).fetchSemanticsNodes().size,
            )
        }
    }

    private val manyPinned by lazy {
        listOf(
            PinnedAppInfo("com.alfalah.mobile", "Alfa", iconBitmap = syntheticIconBitmap(0xFF34D399.toInt())),
            PinnedAppInfo("com.android.chrome", "Chrome", iconBitmap = syntheticIconBitmap(0xFF38BDF8.toInt())),
            PinnedAppInfo("com.google.android.apps.maps", "Maps", iconBitmap = syntheticIconBitmap(0xFFA596FF.toInt())),
            PinnedAppInfo("com.whatsapp", "WhatsApp", iconBitmap = syntheticIconBitmap(0xFF22D3EE.toInt())),
            PinnedAppInfo("com.google.android.apps.photos", "Photos", iconBitmap = syntheticIconBitmap(0xFFFBBF24.toInt())),
            PinnedAppInfo("com.google.android.deskclock", "Clock", iconBitmap = syntheticIconBitmap(0xFFFF6482.toInt())),
        )
    }

    @Test
    fun v3MasterWidgetShowsLargeClockLivePillStopTileCurrentAndPagedDock() {
        val draining = BatteryHudMetric(
            percent = 62,
            fraction = 0.62f,
            valueText = "62%",
            label = "BATT",
            isCharging = false,
            current = CockpitWidgetModel.formatBatteryCurrent(microAmps = -510_000L, isCharging = false),
            charge = CockpitWidgetModel.formatBatteryCharge(microAmpHours = 3_120_000L),
        )
        val charging = BatteryHudMetric(
            percent = 84,
            fraction = 0.84f,
            valueText = "84%",
            label = "CHRG",
            isCharging = true,
            current = CockpitWidgetModel.formatBatteryCurrent(microAmps = 2_450_000L, isCharging = true),
            charge = CockpitWidgetModel.formatBatteryCharge(microAmpHours = 4_210_000L),
        )
        val ram = CockpitHudBitmapRenderer.formatRamHudMetric(
            availBytes = (1.8 * 1024 * 1024 * 1024).toLong(),
            totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
        )
        launchAndAssert(
            name = "cockpit-v3-master-widget",
            directory = v3Directory,
            content = {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = Tokens.Medium, vertical = Tokens.Edge),
                    verticalArrangement = Arrangement.spacedBy(Tokens.Medium),
                ) {
                    // Idle: READY pill, Drop tile, battery draining.
                    CockpitMasterWidgetCard(
                        clockTimeLabel = "05:34 PM",
                        clockDateLabel = "Sun \u00B7 Nov 22",
                        alarm = syntheticAlarm,
                        telemetry = DriveLiftTelemetrySummary(isDesktopDropRunning = false, isDropAvailable = true),
                        freeStorageLabel = "118 GB free",
                        batteryLabel = "62% batt",
                        torchOn = false,
                        islandOn = true,
                        pinnedApps = manyPinned,
                        batteryMetric = draining,
                        ramMetric = ram,
                    )
                    // Drop live: DROP LIVE pill, Stop tile, battery charging.
                    CockpitMasterWidgetCard(
                        clockTimeLabel = "05:34 PM",
                        clockDateLabel = "Sun \u00B7 Nov 22",
                        alarm = syntheticAlarm,
                        telemetry = syntheticTelemetry,
                        freeStorageLabel = "118 GB free",
                        batteryLabel = "84% batt",
                        torchOn = false,
                        islandOn = true,
                        pinnedApps = manyPinned,
                        batteryMetric = charging,
                        ramMetric = ram,
                    )
                }
            },
            verify = {
                compose.onAllNodesWithText("READY")[0].assertIsDisplayed()
                compose.onAllNodesWithText("DROP LIVE")[0].assertExists()
                compose.onAllNodesWithTag("cockpit-widget-toggle-drop")[0].assert(hasText("Drop"))
                compose.onAllNodesWithTag("cockpit-widget-toggle-drop")[1].assert(hasText("Stop"))
                compose.onAllNodesWithTag("cockpit-widget-battery-current")[0].assert(hasText("-510 mA"))
                compose.onAllNodesWithTag("cockpit-widget-battery-current")[1].assert(hasText("+2,450 mA"))

                // Nothing on the first card may leave it.
                val card = compose.onAllNodesWithTag("cockpit-master-widget-card")[0].getBoundsInRoot()
                for (tag in listOf(
                    "cockpit-widget-status-badge",
                    "cockpit-widget-battery-gauge",
                    "cockpit-widget-battery-current",
                    "cockpit-widget-ram-gauge",
                    "cockpit-widget-ram-used",
                    "cockpit-widget-ram-free",
                    "cockpit-widget-alarm-pill",
                    "cockpit-widget-pinned-row",
                )) {
                    val bounds = compose.onAllNodesWithTag(tag)[0].assertExists().getBoundsInRoot()
                    assertTrue("$tag clipped on the left", bounds.left >= card.left)
                    assertTrue("$tag clipped on the right", bounds.right <= card.right)
                    assertTrue("$tag clipped at the bottom", bounds.bottom <= card.bottom)
                }

                // Six pinned apps make two pages of four; the arrows are real 48dp targets.
                compose.onAllNodesWithTag("cockpit-widget-pinned-prev")[0]
                    .assertHeightIsAtLeast(Tokens.TouchTarget)
                    .assertExists()
                compose.onAllNodesWithTag("cockpit-widget-pinned-next")[0]
                    .assertHeightIsAtLeast(Tokens.TouchTarget)
                    .assertExists()
                compose.onAllNodesWithTag("cockpit-widget-pinned-dots")[0].assertExists()
                compose.onAllNodesWithText("Alfa")[0].assertExists()
                // Tapping needs the dock on screen, which only the standard layout guarantees.
                if (it == Variant.STANDARD) {
                    compose.onAllNodesWithTag("cockpit-widget-pinned-next")[0].performClick()
                    pump(6)
                    compose.onAllNodesWithText("Photos")[0].assertExists()
                    compose.onAllNodesWithTag("cockpit-widget-pinned-prev")[0].performClick()
                    pump(6)
                    compose.onAllNodesWithText("Alfa")[0].assertExists()
                }
            },
        )
    }

    @Test
    fun v3AccessibilityRowShowsNeedsReenableWhenTheServiceIsListedButNotConnected() {
        launchAndAssert(
            name = "cockpit-v3-accessibility-health",
            directory = v3Directory,
            content = {
                V3Frame {
                    GlassPanel(Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(horizontal = Tokens.Gutter, vertical = Tokens.Small),
                            verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                        ) {
                            PermissionRow(
                                title = "Accessibility overlay: connected",
                                body = "Enabled in Settings and bound by Android.",
                                granted = true,
                                onGrant = {},
                                tag = "perm-connected",
                            )
                            PermissionRow(
                                title = "Accessibility overlay: suspended",
                                body = "Enabled in Settings but Android is not running it.",
                                granted = false,
                                onGrant = {},
                                tag = "perm-suspended",
                                needsReenable = true,
                            )
                            PermissionRow(
                                title = "Accessibility overlay: off",
                                body = "Not enabled in Settings.",
                                granted = false,
                                onGrant = {},
                                tag = "perm-off",
                            )
                        }
                    }
                }
            },
            verify = {
                compose.onNodeWithText("Granted").assertIsDisplayed()
                compose.onNodeWithText("Needs Re-enable").assertIsDisplayed()
                compose.onNodeWithTag("perm-suspended-needs-reenable").assertIsDisplayed()
                compose.onNodeWithTag("perm-suspended").assertHeightIsAtLeast(Tokens.TouchTarget).assertIsDisplayed()
                compose.onNodeWithTag("perm-off").assertHeightIsAtLeast(Tokens.TouchTarget)
                assertEquals(1, compose.onAllNodesWithText("Open Accessibility settings").fetchSemanticsNodes().size)
            },
        )
    }

    @Test
    fun v3IdlePillShowsNetworkOnTheLeftAndLiveSpeedOnTheRight() {
        val idle = CockpitSlotState()
        val wifi = IdleNetworkSnapshot(
            kind = IdleNetworkKind.WIFI,
            label = "Wi-Fi",
            uploadBytesPerSec = 12_000L,
            downloadBytesPerSec = 1_400_000L,
        )
        val cellular = IdleNetworkSnapshot(
            kind = IdleNetworkKind.CELLULAR,
            label = "5G",
            uploadBytesPerSec = 640_000L,
            downloadBytesPerSec = 18_000_000L,
        )
        val offline = IdleNetworkSnapshot(kind = IdleNetworkKind.OFFLINE, label = "Offline")
        launchAndAssert(
            name = "cockpit-v3-idle-pill",
            directory = v3Directory,
            content = {
                V3Frame {
                    V3Section("Wi-Fi, 12K up, 1.4M down") {
                        CompositionLocalProvider(LocalIdleNetworkOverride provides wifi) { V3Pill(idle) }
                    }
                    V3Section("Mobile data, 5G") {
                        CompositionLocalProvider(LocalIdleNetworkOverride provides cellular) { V3Pill(idle) }
                    }
                    V3Section("Offline") {
                        CompositionLocalProvider(LocalIdleNetworkOverride provides offline) { V3Pill(idle) }
                    }
                }
            },
            verify = {
                compose.onAllNodesWithText("Wi-Fi")[0].assertIsDisplayed()
                compose.onAllNodesWithText("5G")[0].assertIsDisplayed()
                compose.onAllNodesWithText("Offline")[0].assertIsDisplayed()
                assertSpeedDisplayed("12K")
                assertSpeedDisplayed("1.4M")
                assertSpeedDisplayed("640K")
                assertSpeedDisplayed("18M")
                assertEquals(0, compose.onAllNodesWithText("Cockpit").fetchSemanticsNodes().size)
                assertEquals(0, compose.onAllNodesWithText("Ready").fetchSemanticsNodes().size)

                // The connection stays left of the speeds, and both stay inside the pill.
                val pills = compose.onAllNodesWithTag("cockpit-primary-pill")
                for (index in 0..1) {
                    val pill = pills[index].assertIsDisplayed().getBoundsInRoot()
                    val net = compose.onAllNodesWithTag("cockpit-idle-network")[index].assertIsDisplayed().getBoundsInRoot()
                    val speed = compose.onAllNodesWithTag("cockpit-idle-speed")[index].assertIsDisplayed().getBoundsInRoot()
                    assertTrue("connection ends before the speeds start", net.right <= speed.left)
                    assertTrue("connection stays inside the pill", net.left >= pill.left)
                    assertTrue("speeds stay inside the pill", speed.right <= pill.right)
                }
            },
        )
    }

    @Test
    fun islandWifiArcsColoursAndDbmMatchTheWidget() {
        val idle = CockpitSlotState()
        val wifi = IdleNetworkSnapshot(
            kind = IdleNetworkKind.WIFI,
            label = "Wi-Fi",
            uploadBytesPerSec = 12_000L,
            downloadBytesPerSec = 1_400_000L,
        )
        val good = WifiSignal(WifiSignalState.CONNECTED, -55)
        val fair = WifiSignal(WifiSignalState.CONNECTED, -65)
        val weak = WifiSignal(WifiSignalState.CONNECTED, -78)
        launchAndAssert(
            name = "cockpit-island-wifi-signal",
            content = {
                V3Frame {
                    CompositionLocalProvider(LocalIdleNetworkOverride provides wifi) {
                        V3Section("Good signal, -55 dBm") {
                            CompositionLocalProvider(LocalIslandWifiSignalOverride provides good) { V3Pill(idle) }
                        }
                        V3Section("Fair signal, -65 dBm") {
                            CompositionLocalProvider(LocalIslandWifiSignalOverride provides fair) { V3Pill(idle) }
                        }
                        V3Section("Weak signal, -78 dBm") {
                            CompositionLocalProvider(LocalIslandWifiSignalOverride provides weak) { V3Pill(idle) }
                        }
                        V3Section("Expanded, fair signal") {
                            CompositionLocalProvider(LocalIslandWifiSignalOverride provides fair) {
                                ExpandedCockpitCard(
                                    slotState = idle.copy(isExpanded = true),
                                    telemetry = DriveLiftTelemetrySummary(isDesktopDropRunning = false, isDropAvailable = true),
                                    torchState = TorchUiState(available = true),
                                    pinnedApps = syntheticPinned,
                                    onCollapse = {},
                                    onCycleNext = {},
                                    onCyclePrevious = {},
                                    onSoftDismiss = {},
                                    onRestoreDismissed = {},
                                    onTapActivity = {},
                                    onStopDesktopDrop = {},
                                    onOpenDriveLiftCockpit = {},
                                    onToggleInlineReply = {},
                                    onSendWhatsAppReply = { _, _ -> },
                                    onToggleTorch = {},
                                    onTorchBrightnessChange = {},
                                    onToggleTorchSos = {},
                                    onLaunchPinnedApp = {},
                                )
                            }
                        }
                    }
                }
            },
            verify = {
                // Each collapsed pill lights the widget's arcs for its reading and shows the figure.
                compose.onAllNodesWithText("-55")[0].assertIsDisplayed()
                compose.onAllNodesWithText("-65")[0].assertIsDisplayed()
                compose.onAllNodesWithText("-78")[0].assertIsDisplayed()
                compose.onAllNodesWithTag("cockpit-idle-wifi-arcs-3", useUnmergedTree = true)[0].assertIsDisplayed()
                compose.onAllNodesWithTag("cockpit-idle-wifi-arcs-2", useUnmergedTree = true)[0].assertIsDisplayed()
                compose.onAllNodesWithTag("cockpit-idle-wifi-arcs-1", useUnmergedTree = true)[0].assertIsDisplayed()
                assertEquals(
                    3,
                    compose.onAllNodesWithTag("cockpit-idle-wifi-dbm", useUnmergedTree = true).fetchSemanticsNodes().size,
                )
                // The live speeds stay in every pill beside the figure.
                for (index in 0..2) {
                    assertSpeedDisplayed("12K", atLeast = 3)
                    assertSpeedDisplayed("1.4M", atLeast = 3)
                }

                // The open panel shows the strength in dBm inside the big network ball.
                compose.onAllNodesWithText("-65 dBm", useUnmergedTree = true)[0].assertExists()
                compose.onNodeWithTag("cockpit-expanded-net-connection", useUnmergedTree = true).assertExists()
                assertTrue(
                    "live Wi-Fi reading must not show Wi-Fi Off",
                    compose.onAllNodesWithText("Wi-Fi Off", substring = true, useUnmergedTree = true)
                        .fetchSemanticsNodes()
                        .isEmpty(),
                )
                assertTrue(
                    "live Wi-Fi reading must not announce Wi-Fi Off",
                    compose.onAllNodesWithContentDescription("Wi-Fi Off", substring = true)
                        .fetchSemanticsNodes()
                        .isEmpty(),
                )
                compose.onAllNodesWithText("Connected", useUnmergedTree = true)[0].assertExists()

                val pills = compose.onAllNodesWithTag("cockpit-primary-pill")
                for (index in 0..2) {
                    val pill = pills[index].assertIsDisplayed().getBoundsInRoot()
                    val net = compose.onAllNodesWithTag("cockpit-idle-network")[index].assertIsDisplayed().getBoundsInRoot()
                    val speed = compose.onAllNodesWithTag("cockpit-idle-speed")[index].assertIsDisplayed().getBoundsInRoot()
                    assertTrue("signal ends before the speeds start", net.right <= speed.left)
                    assertTrue("signal stays inside the pill", net.left >= pill.left)
                    assertTrue("speeds stay inside the pill", speed.right <= pill.right)
                }
            },
        )
    }

    @Test
    fun islandWifiArcsStayBesideTheSpeedsOnAWideCalibration() {
        // preview.66 phone test: once speeds showed, the pill kept only the dBm number. The arcs
        // and the figure now stay beside the speeds and the pill takes the room it needs.
        val wifi = IdleNetworkSnapshot(
            kind = IdleNetworkKind.WIFI,
            label = "Wi-Fi",
            uploadBytesPerSec = 12_000L,
            downloadBytesPerSec = 1_400_000L,
        )
        val fair = WifiSignal(WifiSignalState.CONNECTED, -65)
        launchAndAssert(
            name = "cockpit-island-wifi-arcs-wide-calibration",
            content = {
                V3Frame {
                    CompositionLocalProvider(
                        LocalIdleNetworkOverride provides wifi,
                        LocalIslandWifiSignalOverride provides fair,
                    ) {
                        V3Section("Speeds on a wide calibration, -65 dBm") {
                            CollapsedSplitIslandRow(
                                slotState = CockpitSlotState(),
                                widthDeltaDp = 60,
                                cutoutWidthDp = 34,
                                onTapPrimary = {},
                                onTapSecondary = {},
                                onLongPressExpand = {},
                                onCycleNext = {},
                                onCyclePrevious = {},
                            )
                        }
                    }
                }
            },
            verify = {
                compose.onAllNodesWithTag("cockpit-idle-wifi-arcs-2", useUnmergedTree = true)[0].assertIsDisplayed()
                compose.onAllNodesWithTag("cockpit-idle-wifi-dbm", useUnmergedTree = true)[0].assertIsDisplayed()
                assertSpeedDisplayed("12K")
                assertSpeedDisplayed("1.4M")
                val pill = compose.onNodeWithTag("cockpit-primary-pill").assertIsDisplayed().getBoundsInRoot()
                val arcs = compose.onAllNodesWithTag("cockpit-idle-wifi-arcs-2", useUnmergedTree = true)[0].getBoundsInRoot()
                val dbm = compose.onAllNodesWithTag("cockpit-idle-wifi-dbm", useUnmergedTree = true)[0].getBoundsInRoot()
                val gap = compose.onNodeWithTag("cockpit-idle-cutout-gap", useUnmergedTree = true).getBoundsInRoot()
                val speed = compose.onNodeWithTag("cockpit-idle-speed").assertIsDisplayed().getBoundsInRoot()
                assertTrue("arcs come before the figure", arcs.right <= dbm.left)
                assertTrue("figure ends before the camera gap", dbm.right <= gap.left)
                assertTrue("speeds start after the camera gap", speed.left >= gap.right)
                assertTrue("signal stays inside the pill", arcs.left >= pill.left)
                assertTrue("speeds stay inside the pill", speed.right <= pill.right)
            },
        )
    }

    private fun islandPower(
        mode: IslandPowerMode,
        percent: Int,
        speed: ChargeSpeed? = null,
        readout: IslandReadout? = null,
    ) = IslandPowerDisplay(
        mode = mode,
        percent = percent,
        level = percent / 100f,
        isCharging = mode == IslandPowerMode.CHARGING,
        speed = speed,
        readouts = listOfNotNull(readout),
        readout = readout,
        spokenDescription = "Battery $percent percent",
    )

    /**
     * Owner request, 18 December 2026: a balanced island (signal left, charge right, a live readout
     * by the camera), a liquid battery coloured by charge speed, alert glows, media mode and a
     * download line along the pill's edge.
     */
    @Test
    fun islandBalancedLayoutAlertsMediaAndDownloadRing() {
        val quiet = IdleNetworkSnapshot(kind = IdleNetworkKind.WIFI, label = "Wi-Fi", uploadBytesPerSec = 0L, downloadBytesPerSec = 0L)
        val busy = IdleNetworkSnapshot(kind = IdleNetworkKind.WIFI, label = "Wi-Fi", uploadBytesPerSec = 24_000L, downloadBytesPerSec = 1_400_000L)
        val signal = WifiSignal(WifiSignalState.CONNECTED, -68)
        val onBattery = islandPower(
            IslandPowerMode.ON_BATTERY, 64,
            readout = IslandReadout("450", "mA", "drawing 450 milliamps", IslandReadout.Kind.CURRENT),
        )
        val fast = islandPower(
            IslandPowerMode.CHARGING, 87, ChargeSpeed.FAST,
            IslandReadout("1807", "mA", "1807 milliamps in", IslandReadout.Kind.CURRENT),
        )
        val slow = islandPower(
            IslandPowerMode.CHARGING, 41, ChargeSpeed.SLOW,
            IslandReadout("4.6", "W", "4.6 watts", IslandReadout.Kind.POWER),
        )
        val hot = islandPower(
            IslandPowerMode.HEAT, 58,
            readout = IslandReadout("41\u00B0", "hot", "battery is hot", IslandReadout.Kind.ALERT),
        )
        val low = islandPower(
            IslandPowerMode.LOW, 14,
            readout = IslandReadout("2h10", "left", "about 2 hours left", IslandReadout.Kind.TIME),
        )
        val prayer = islandPower(
            IslandPowerMode.ON_BATTERY, 72,
            readout = IslandReadout("8m", "Asr", "Asr in 8 minutes", IslandReadout.Kind.PRAYER),
        )
        val media = v3Slot(
            listOf(
                CockpitLiveActivity.MediaActivity(
                    id = CockpitLiveActivity.ID_MEDIA,
                    title = "Night Drive",
                    artist = "Sample Artist",
                    packageName = "com.example.music",
                ),
            ),
        )
        val download = v3Slot(listOf(v3Download().copy(download = v3Download().download?.copy(bytesDone = 30_000_000L))))
        @androidx.compose.runtime.Composable
        fun Pill(power: IslandPowerDisplay?, net: IdleNetworkSnapshot = quiet, slot: CockpitSlotState = CockpitSlotState()) {
            CompositionLocalProvider(
                LocalIdleNetworkOverride provides net,
                LocalIslandWifiSignalOverride provides signal,
                LocalIslandBatteryChipOverride provides IslandBatteryChipOverride(null, power),
            ) {
                CollapsedSplitIslandRow(
                    slotState = slot,
                    widthDeltaDp = 0,
                    cutoutWidthDp = 34,
                    onTapPrimary = {},
                    onTapSecondary = {},
                    onLongPressExpand = {},
                    onCycleNext = {},
                    onCyclePrevious = {},
                )
            }
        }
        launchAndAssert(
            name = "cockpit-island-balanced",
            content = {
                V3Frame {
                    V3Section("On battery: signal left, readout by the camera, no battery") { Pill(onBattery) }
                    V3Section("Fast charging: mA readout") { Pill(fast) }
                    V3Section("Slow charging with live speeds: W readout") { Pill(slow, busy) }
                    V3Section("Heat over 40 \u00B0C: red glow") { Pill(hot) }
                    V3Section("Low battery: amber glow") { Pill(low) }
                    V3Section("Last 10 minutes before a prayer") { Pill(prayer) }
                    V3Section("Music playing: the figures stay, controls open on tap") { Pill(onBattery, busy, slot = media) }
                    V3Section("Download: line along the edge") { Pill(null, slot = download) }
                }
            },
            verify = { variant ->
                // Owner reports, 19 December 2026: no battery icon (preview.89) and no battery
                // percent (preview.90) on the collapsed island; the status bar shows both.
                compose.onAllNodesWithTag("cockpit-island-liquid-battery", useUnmergedTree = true).assertCountEquals(0)
                compose.onAllNodesWithTag("cockpit-island-power-percent", useUnmergedTree = true).assertCountEquals(0)
                compose.onAllNodes(
                    SemanticsMatcher("island battery side") { node ->
                        val tag = node.config.getOrNull(SemanticsProperties.TestTag)
                        tag != null && tag.startsWith("cockpit-island-power-")
                    },
                    useUnmergedTree = true,
                ).assertCountEquals(0)
                for (percent in listOf("64%", "87%", "41%", "58%", "14%", "72%")) {
                    compose.onAllNodesWithText(percent, useUnmergedTree = true).assertCountEquals(0)
                }
                if (variant.fontScale <= 1f) {
                    compose.onAllNodesWithText("1807", useUnmergedTree = true)[0].assertExists()
                    compose.onAllNodesWithText("Asr", useUnmergedTree = true)[0].assertExists()
                }
                compose.onAllNodesWithTag("cockpit-island-prayer-icon", useUnmergedTree = true)[0].assertExists()
                compose.onAllNodesWithTag("cockpit-media-art", useUnmergedTree = true).assertCountEquals(0)
                compose.onAllNodesWithTag("cockpit-media-bars", useUnmergedTree = true).assertCountEquals(0)
            },
        )
    }

    /**
     * Owner report of 19 December 2026 on preview.87: the media panel's buttons did nothing and a
     * tap should open what is playing. The card shows previous, pause and next, and the art opens
     * the playing app.
     */
    @Test
    fun expandedMediaCardShowsItsControlsAndOpensWhatIsPlaying() {
        val playing = CockpitLiveActivity.MediaActivity(
            id = CockpitLiveActivity.ID_MEDIA,
            title = "Night Drive",
            artist = "Sample Artist",
            packageName = "com.example.music",
        )
        val tapped = mutableListOf<String>()
        launchAndAssert(
            name = "cockpit-island-media-card",
            directory = v3Directory,
            content = {
                V3Frame {
                    V3Section("Playing: previous, pause and next; the art opens the app") {
                        V3Card(v3Slot(listOf(playing)), onTapActivity = { tapped += it.id })
                    }
                }
            },
            verify = {
                compose.onNodeWithTag("cockpit-media-controls", useUnmergedTree = true).assertExists()
                compose.onAllNodes(hasContentDescription("Pause"), useUnmergedTree = true)[0].assertExists()
                compose.onAllNodes(hasContentDescription("Next track"), useUnmergedTree = true)[0].assertExists()
                compose.onAllNodes(hasContentDescription("Open what's playing"), useUnmergedTree = true)[0].assertExists()
                compose.onNodeWithTag("cockpit-media-open").performClick()
                pump(2)
                assertTrue("a tap on the art opens what is playing", tapped.isNotEmpty())
                assertEquals(CockpitLiveActivity.ID_MEDIA, tapped.last())
                tapped.clear()
            },
        )
    }

    /**
     * Owner report of 19 December 2026 on preview.86: while files uploaded to Drive the island showed
     * only the signal, "Full 100%" and the network speed. Uploads now get the download pill, and the
     * pill's colour, line and icon follow the transfer's state (owner request the same day).
     */
    @Test
    fun islandUploadPillColoursAndIconsFollowTheTransferState() {
        fun upload(
            rate: Long,
            status: CockpitLiveActivity.TransferState = CockpitLiveActivity.TransferState.ACTIVE,
        ) = v3Slot(
            listOf(
                v3Download().copy(
                    id = CockpitLiveActivity.ID_TRANSFER,
                    title = "PXL_20261219.mp4",
                    download = CockpitLiveActivity.DownloadFigures(
                        bytesDone = if (status == CockpitLiveActivity.TransferState.FINISHED) 96_000_000L else 40_000_000L,
                        bytesTotal = 96_000_000L,
                        bytesPerSecond = rate,
                        secondsLeft = if (rate > 0L) 56_000_000L / rate else -1L,
                        direction = CockpitLiveActivity.TransferDirection.UP,
                        status = status,
                    ),
                ),
            ),
        )
        val uploadStates = listOf(
            "Upload, fast: green" to upload(4_400_000L),
            "Upload, normal speed: cyan" to upload(900_000L),
            "Upload, slow: amber" to upload(150_000L),
            "Upload paused: grey, two bars" to upload(0L, CockpitLiveActivity.TransferState.PAUSED),
            "A file failed: red, exclamation mark" to upload(0L, CockpitLiveActivity.TransferState.FAILED),
            "Batch finished: green tick" to upload(0L, CockpitLiveActivity.TransferState.FINISHED),
        )
        launchAndAssert(
            name = "cockpit-island-transfer-states",
            directory = v3Directory,
            content = {
                CompositionLocalProvider(LocalIslandBatteryChipOverride provides IslandBatteryChipOverride(null)) {
                    V3Frame {
                        uploadStates.forEach { (label, slot) -> V3Section(label) { V3Pill(slot) } }
                    }
                }
            },
            verify = { variant ->
                // Each upload state carries its own icon and words, not colour alone.
                val rings = compose.onAllNodesWithTag("cockpit-download-ring", useUnmergedTree = true)
                assertEquals(6, rings.fetchSemanticsNodes().size)
                listOf(
                    "uploading fast", "uploading", "uploading slowly",
                    "paused", "a file failed", "finished",
                ).forEachIndexed { index, state ->
                    rings[index].assert(
                        androidx.compose.ui.test.SemanticsMatcher.expectValue(
                            androidx.compose.ui.semantics.SemanticsProperties.StateDescription,
                            state,
                        ),
                    )
                }
                if (variant.fontScale <= 1f) {
                    compose.onAllNodesWithText("Paused", useUnmergedTree = true)[0].assertExists()
                    compose.onAllNodesWithText("Failed", useUnmergedTree = true)[0].assertExists()
                    compose.onAllNodesWithText("Done", useUnmergedTree = true)[0].assertExists()
                }
            },
        )
    }

    /**
     * Pixel 8 Pro report of 17 December 2026 on preview.82: charging at 3,469 mA on Wi-Fi at -68 dBm,
     * the island showed the arcs, -68 and a bare battery with no mA or W. Short of room, the arcs now
     * give way before the battery's figures.
     */
    @Test
    fun islandKeepsTheChargingFiguresBesideTheWifiSignal() {
        val quiet = IdleNetworkSnapshot(
            kind = IdleNetworkKind.WIFI,
            label = "Wi-Fi",
            uploadBytesPerSec = 0L,
            downloadBytesPerSec = 0L,
        )
        val signal = WifiSignal(WifiSignalState.CONNECTED, -68)
        val charging = IslandBatteryChipState(
            mode = IslandBatteryChipMode.CHARGING,
            topText = "3469",
            bottomText = "mA",
            level = 0.44f,
            isCharging = true,
            spokenDescription = "Charging, battery 44 percent, 3469 milliamps, 14.2 watts",
        )
        launchAndAssert(
            name = "cockpit-island-charging-chip-with-wifi",
            content = {
                V3Frame {
                    CompositionLocalProvider(
                        LocalIdleNetworkOverride provides quiet,
                        LocalIslandWifiSignalOverride provides signal,
                        LocalIslandBatteryChipOverride provides IslandBatteryChipOverride(charging),
                    ) {
                        V3Section("Charging on Wi-Fi at -68 dBm") {
                            CollapsedSplitIslandRow(
                                slotState = CockpitSlotState(),
                                widthDeltaDp = 0,
                                cutoutWidthDp = 34,
                                onTapPrimary = {},
                                onTapSecondary = {},
                                onLongPressExpand = {},
                                onCycleNext = {},
                                onCyclePrevious = {},
                            )
                        }
                    }
                }
            },
            verify = { variant ->
                // Balanced island (owner request, 18 December 2026): the mA readout sits beside the
                // Wi-Fi signal, left of the camera. No battery icon or percent since 19 December
                // 2026 (the status bar shows them).
                val gap = compose.onAllNodesWithTag("cockpit-idle-cutout-gap", useUnmergedTree = true)[0].getBoundsInRoot()
                val signal = compose.onAllNodesWithTag("cockpit-idle-wifi-dbm", useUnmergedTree = true)[0].getBoundsInRoot()
                compose.onAllNodesWithTag("cockpit-island-power-charging", useUnmergedTree = true).assertCountEquals(0)
                compose.onAllNodesWithTag("cockpit-island-power-percent", useUnmergedTree = true).assertCountEquals(0)
                assertTrue("the signal is left of the camera", signal.right <= gap.left + 0.5.dp)
                if (variant.fontScale <= 1f) {
                    val readout = compose.onAllNodesWithTag("cockpit-island-readout-value", useUnmergedTree = true)[0]
                        .assertIsDisplayed()
                        .getBoundsInRoot()
                    assertTrue("the readout sits left of the camera", readout.right <= gap.left + 0.5.dp)
                    compose.onAllNodesWithText("3469", useUnmergedTree = true)[0].assertIsDisplayed()
                }
            },
        )
    }

    @androidx.compose.runtime.Composable
    private fun TorchPill(slot: CockpitSlotState, widthDeltaDp: Int = 0, onTurnOffTorch: () -> Unit = {}) {
        CollapsedSplitIslandRow(
            slotState = slot,
            widthDeltaDp = widthDeltaDp,
            cutoutWidthDp = 34,
            onTapPrimary = {},
            onTapSecondary = {},
            onLongPressExpand = {},
            onCycleNext = {},
            onCyclePrevious = {},
            torchOn = true,
            onTurnOffTorch = onTurnOffTorch,
        )
    }

    @Test
    fun islandTorchPillTurnsTheTorchOffAndKeepsSpeedsAndSignal() {
        val idle = CockpitSlotState()
        val call = v3Slot(listOf(v3Call(CallState.ONGOING)))
        val wifi = IdleNetworkSnapshot(
            kind = IdleNetworkKind.WIFI,
            label = "Wi-Fi",
            uploadBytesPerSec = 12_000L,
            downloadBytesPerSec = 1_400_000L,
        )
        val fair = WifiSignal(WifiSignalState.CONNECTED, -65)
        val turnOffTaps = intArrayOf(0)
        launchAndAssert(
            name = "cockpit-island-torch-pill",
            content = {
                V3Frame {
                    CompositionLocalProvider(
                        LocalIdleNetworkOverride provides wifi,
                        LocalIslandWifiSignalOverride provides fair,
                    ) {
                        V3Section("Torch on, Wi-Fi -65 dBm with speeds") {
                            TorchPill(idle, onTurnOffTorch = { turnOffTaps[0]++ })
                        }
                        V3Section("Torch on during a call") { TorchPill(call) }
                        V3Section("Torch on, widest cutout calibration") { TorchPill(idle, widthDeltaDp = 60) }
                        V3Section("Expanded, Torch tile while lit") {
                            ExpandedCockpitCard(
                                slotState = idle.copy(isExpanded = true),
                                telemetry = DriveLiftTelemetrySummary(isDesktopDropRunning = false, isDropAvailable = true),
                                torchState = TorchUiState(available = true, isOn = true),
                                pinnedApps = syntheticPinned,
                                onCollapse = {},
                                onCycleNext = {},
                                onCyclePrevious = {},
                                onSoftDismiss = {},
                                onRestoreDismissed = {},
                                onTapActivity = {},
                                onStopDesktopDrop = {},
                                onOpenDriveLiftCockpit = {},
                                onToggleInlineReply = {},
                                onSendWhatsAppReply = { _, _ -> },
                                onToggleTorch = {},
                                onTorchBrightnessChange = {},
                                onToggleTorchSos = {},
                                onLaunchPinnedApp = {},
                            )
                        }
                    }
                }
            },
            verify = { variant ->
                // Every collapsed pill shows the lit torch and a full-size target that turns it off.
                assertEquals(
                    3,
                    compose.onAllNodesWithTag("cockpit-collapsed-torch", useUnmergedTree = true).fetchSemanticsNodes().size,
                )
                val targets = compose.onAllNodesWithTag("cockpit-collapsed-torch-off")
                for (index in 0..2) {
                    targets[index]
                        .assertExists()
                        .assertWidthIsAtLeast(Tokens.TouchTarget)
                        .assertHeightIsAtLeast(Tokens.TouchTarget)
                }
                turnOffTaps[0] = 0
                targets[0].performClick()
                pump(2)
                assertEquals("tapping the torch turns it off", 1, turnOffTaps[0])

                // The Wi-Fi figure and both speeds stay in the pill beside the torch.
                compose.onAllNodesWithText("-65")[0].assertIsDisplayed()
                assertSpeedDisplayed("12K")
                assertSpeedDisplayed("1.4M")

                val pills = compose.onAllNodesWithTag("cockpit-primary-pill")
                val glyphs = compose.onAllNodesWithTag("cockpit-collapsed-torch", useUnmergedTree = true)
                val first = pills[0].assertIsDisplayed().getBoundsInRoot()
                val firstGlyph = glyphs[0].getBoundsInRoot()
                val firstSpeed = compose.onAllNodesWithTag("cockpit-idle-speed")[0].getBoundsInRoot()
                assertTrue("speeds end before the torch", firstSpeed.right <= firstGlyph.left)
                assertTrue("torch stays inside the pill", firstGlyph.right <= first.right)
                for (index in 0..2) {
                    val pill = pills[index].getBoundsInRoot()
                    val glyph = glyphs[index].getBoundsInRoot()
                    assertTrue("torch $index inside the pill", glyph.left >= pill.left && glyph.right <= pill.right)
                }

                if (variant != Variant.COMPACT) {
                    // On the widest calibration the speeds keep the right zone and the torch opens the pill.
                    val wideGlyph = glyphs[2].getBoundsInRoot()
                    val wideSpeed = compose.onAllNodesWithTag("cockpit-idle-speed")[1].getBoundsInRoot()
                    assertTrue("torch opens the wide pill", wideGlyph.right <= wideSpeed.left)
                }

                // The expanded Torch tile says On while the torch is lit.
                compose.onNodeWithTag("cockpit-torch-toggle").assertExists().assert(hasText("On"))
            },
        )
    }

    @Test
    fun pr99IdlePillStackedSpeedsAndExpandedDesktopDropCard() {
        val idle = CockpitSlotState()
        val dropSlot = CockpitSlotState(
            primary = CockpitLiveActivity.TransferActivity(
                id = CockpitLiveActivity.ID_DESKTOP_DROP,
                title = "Desktop Drop",
                subtitle = "Waiting for transfer",
                speedText = "LAN ready",
                progressFraction = null,
                isDesktopDrop = true,
                canStop = true,
            ),
            isExpanded = false,
        )
        val wifiTraffic = IdleNetworkSnapshot(
            kind = IdleNetworkKind.WIFI,
            label = "Wi-Fi",
            uploadBytesPerSec = 12_000L,
            downloadBytesPerSec = 1_400_000L,
        )
        val dropTelemetry = syntheticTelemetry.copy(
            desktopDropUrl = "http://192.168.1.42:8080",
            desktopDropPairingCode = "74-29",
            desktopDropUploadBytesPerSec = 24_000_000L,
            desktopDropDownloadBytesPerSec = 12_000_000L,
            desktopDropSentCount = 3,
            desktopDropReceivedCount = 2,
        )
        launchAndAssert(
            name = "cockpit-idle-stacked-speeds",
            content = {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = Tokens.Medium, vertical = Tokens.Edge),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Medium),
                ) {
                    CompositionLocalProvider(LocalIdleNetworkOverride provides wifiTraffic) {
                        CollapsedSplitIslandRow(
                            slotState = idle,
                            widthDeltaDp = 0,
                            cutoutWidthDp = 34,
                            onTapPrimary = {},
                            onTapSecondary = {},
                            onLongPressExpand = {},
                            onCycleNext = {},
                            onCyclePrevious = {},
                        )
                        CollapsedSplitIslandRow(
                            slotState = dropSlot,
                            widthDeltaDp = 0,
                            cutoutWidthDp = 34,
                            onTapPrimary = {},
                            onTapSecondary = {},
                            onLongPressExpand = {},
                            onCycleNext = {},
                            onCyclePrevious = {},
                        )
                        ExpandedCockpitCard(
                            slotState = dropSlot.copy(isExpanded = true),
                            telemetry = dropTelemetry,
                            torchState = TorchUiState(available = true, isOn = false),
                            quickControls = syntheticQuickControls,
                            pinnedApps = manyPinned,
                            onCollapse = {},
                            onCycleNext = {},
                            onCyclePrevious = {},
                            onSoftDismiss = {},
                            onRestoreDismissed = {},
                            onTapActivity = {},
                            onStopDesktopDrop = {},
                            onOpenDriveLiftCockpit = {},
                            onToggleInlineReply = {},
                            onSendWhatsAppReply = { _, _ -> },
                            onToggleTorch = {},
                            onTorchBrightnessChange = {},
                            onToggleTorchSos = {},
                            onLaunchPinnedApp = {},
                        )
                    }
                }
            },
            verify = {
                assertSpeedDisplayed("12K")
                assertSpeedDisplayed("1.4M")
                compose.onNodeWithTag("cockpit-expanded-info-strip").assertExists()
                compose.onNodeWithText("http://192.168.1.42:8080").assertExists()
                compose.onNodeWithText("PIN 74-29").assertExists()
                compose.onNodeWithText("Torch").assertExists()
            },
        )
    }

    private fun syntheticIconBitmap(argb: Int): Bitmap =
        Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply {
            val canvas = Canvas(this)
            canvas.drawCircle(24f, 24f, 20f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb })
        }

    @Test
    fun islandTimeReadoutUnclippedOnPixel8Pro() {
        val pixel8ProQualifier = "w448dp-h997dp-normal-long-notround-any-480dpi-keyshidden-nonav"
        val quiet = IdleNetworkSnapshot(kind = IdleNetworkKind.WIFI, label = "Wi-Fi", uploadBytesPerSec = 0L, downloadBytesPerSec = 0L)
        val signal = WifiSignal(WifiSignalState.CONNECTED, -64)
        val untilFull = islandPower(
            IslandPowerMode.CHARGING,
            78,
            ChargeSpeed.FAST,
            readout = IslandReadout("18m", "full", "18 minutes until full", IslandReadout.Kind.TIME),
        )
        if (record) java.io.File("build/outputs/screenshots/$v3Directory/").mkdirs()
        for ((suffix, scale) in listOf("standard" to 1f, "large_font" to 1.5f)) {
            RuntimeEnvironment.setQualifiers(pixel8ProQualifier)
            RuntimeEnvironment.setFontScale(scale)
            compose.mainClock.autoAdvance = false
            pump(6)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                    activity.setContent {
                        DriveLiftTheme {
                            GlassBackdrop {
                                V3Frame {
                                    V3Section("18m full readout fits unclipped") {
                                        CompositionLocalProvider(
                                            LocalIdleNetworkOverride provides quiet,
                                            LocalIslandWifiSignalOverride provides signal,
                                            LocalIslandBatteryChipOverride provides IslandBatteryChipOverride(null, untilFull),
                                        ) {
                                            CollapsedSplitIslandRow(
                                                slotState = CockpitSlotState(),
                                                widthDeltaDp = 0,
                                                cutoutWidthDp = 34,
                                                onTapPrimary = {},
                                                onTapSecondary = {},
                                                onLongPressExpand = {},
                                                onCycleNext = {},
                                                onCyclePrevious = {},
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                pump(8)
                val pillBounds = compose.onNodeWithTag("cockpit-primary-pill").assertIsDisplayed().getBoundsInRoot()
                val valueBounds = compose.onNodeWithTag("cockpit-island-readout-value", useUnmergedTree = true).getBoundsInRoot()
                val unitBounds = compose.onNodeWithText("full", useUnmergedTree = true).getBoundsInRoot()
                assertTrue("18m top unclipped", valueBounds.top >= pillBounds.top)
                assertTrue("full bottom unclipped", unitBounds.bottom <= pillBounds.bottom)
                if (record) {
                    compose.onRoot().captureRoboImage(
                        "build/outputs/screenshots/$v3Directory/cockpit-island-18m-full-pixel8pro-$suffix.png",
                    )
                }
            }
        }
    }

    companion object {
        private const val FIXED_TIME_MS = 1_795_284_900_000L
    }
}
