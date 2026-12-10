package com.drivelift.app.feature.cockpit

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.feature.cockpit.activities.CockpitSlotState
import com.drivelift.app.feature.cockpit.alerts.CockpitSystemAlert
import com.drivelift.app.feature.cockpit.data.CockpitPrefsState
import com.drivelift.app.feature.cockpit.hardware.AlarmCountdownMode
import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryHealth
import com.drivelift.app.feature.cockpit.hardware.BatteryPlug
import com.drivelift.app.feature.cockpit.hardware.NextAlarmUiModel
import com.drivelift.app.feature.cockpit.notifications.DriveLiftTelemetrySummary
import com.drivelift.app.feature.cockpit.ui.BatteryDetailsContent
import com.drivelift.app.feature.cockpit.ui.CockpitSetupContent
import com.drivelift.app.feature.cockpit.ui.CollapsedSplitIslandRow
import com.drivelift.app.feature.cockpit.widget.BatteryHudMetric
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.GlassBackdrop
import com.drivelift.app.ui.Tokens
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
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
 * The Battery screen (owner request, 10 December 2026): records it charging and on battery at
 * STANDARD, LARGE_FONT (1.5x) and COMPACT (320dp), and checks that the Cockpit Hub row opens it.
 * Also records the island's charging alert with its small filling battery (cockpit-island-charging).
 * Whether the liquid moves is covered by BatteryDetailsModelTest.liquidMovesOnlyWhileChargingWithAnimationsOn.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class BatteryDetailsUiScreenshotTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: DriveLiftApp get() = ApplicationProvider.getApplicationContext()
    private val record = System.getProperty("roborazzi.test.record") == "true"

    private enum class Variant(val qualifiers: String, val fontScale: Float) {
        STANDARD("w360dp-h780dp-xhdpi", 1f),
        LARGE_FONT("w360dp-h780dp-xhdpi", 1.5f),
        COMPACT("w320dp-h640dp-xhdpi", 1f),
    }

    private val charging = BatteryDetails(
        percent = 76,
        status = BatteryChargeStatus.CHARGING,
        plug = BatteryPlug.AC,
        currentMilliAmps = 2_400,
        voltageMilliVolts = 4_120,
        temperatureTenthsC = 315,
        health = BatteryHealth.GOOD,
        technology = "Li-ion",
        chargeMilliAmpHours = 3_800,
        cycleCount = 212,
        systemChargeTimeRemainingMs = 45L * 60_000L,
        chargerMaxMilliAmps = 2_770,
        chargerMaxMilliVolts = 9_000,
    )

    private val onBattery = BatteryDetails(
        percent = 41,
        status = BatteryChargeStatus.DISCHARGING,
        plug = BatteryPlug.NONE,
        currentMilliAmps = -480,
        voltageMilliVolts = 3_830,
        temperatureTenthsC = 296,
        health = BatteryHealth.GOOD,
        technology = "Li-ion",
        chargeMilliAmpHours = 2_050,
        cycleCount = null,
        systemChargeTimeRemainingMs = null,
    )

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
        pump(8)
    }

    private fun pump(times: Int = 8) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
        Thread.sleep(10)
    }

    private fun show(content: @Composable () -> Unit, block: () -> Unit) {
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
            block()
        }
    }

    private fun launchAndAssert(name: String, content: @Composable () -> Unit, verify: (Variant) -> Unit) {
        for (variant in Variant.entries) {
            RuntimeEnvironment.setQualifiers(variant.qualifiers)
            RuntimeEnvironment.setFontScale(variant.fontScale)
            show(content) {
                verify(variant)
                if (record) {
                    compose.onRoot().captureRoboImage(
                        "build/outputs/screenshots/$name-${variant.name.lowercase()}.png",
                    )
                }
            }
        }
    }

    /** Jumps the list to an item without an animated scroll, which never ends on a paused clock. */
    private fun scrollTo(key: String) {
        compose.onNodeWithTag("battery-list").performScrollToKey(key)
        pump(4)
    }

    private fun hasDescription(text: String) = SemanticsMatcher("content description contains $text") { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.contains(text) }
    }

    @Test
    fun batteryScreenWhileCharging() {
        launchAndAssert(
            name = "cockpit-battery-charging",
            content = { BatteryDetailsContent(details = charging, onBack = {}) },
            verify = {
                compose.onNodeWithTag("battery-hero").assertIsDisplayed()
                compose.onNodeWithTag("battery-hero")
                    .assert(hasDescription("Battery 76 percent, charging, 45 min until full, 9.9 watts"))
                // Material's IconButton draws 40dp and adds its own 48dp touch area, as on every other screen.
                compose.onNodeWithTag("battery-back").assertIsDisplayed().assertHasClickAction()
                scrollTo("charging")
                compose.onNodeWithText("25 W (9.0 V, 2.8 A)").assertExists()
                scrollTo("battery")
                compose.onNodeWithText("212").assertExists()
                scrollTo("hero")
            },
        )
    }

    @Test
    fun batteryScreenOnBattery() {
        launchAndAssert(
            name = "cockpit-battery-discharging",
            content = { BatteryDetailsContent(details = onBattery, onBack = {}) },
            verify = {
                compose.onNodeWithTag("battery-hero").assertIsDisplayed()
                compose.onNodeWithTag("battery-hero").assert(hasDescription("Battery 41 percent, on battery"))
                scrollTo("charging")
                compose.onNodeWithText("Time left").assertExists()
                scrollTo("battery")
                compose.onNodeWithText("Android 14 and later, on phones that report it").assertExists()
                scrollTo("hero")
            },
        )
    }

    @Test
    fun hubBatteryRowOpensTheBatteryScreen() {
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
        var opened = false
        show(
            content = {
                CockpitSetupContent(
                    prefs = CockpitPrefsState(masterEnabled = true),
                    telemetry = DriveLiftTelemetrySummary(),
                    alarm = NextAlarmUiModel(
                        hasAlarm = false,
                        formattedTime = "",
                        countdownMode = AlarmCountdownMode.CHRONOMETER_UNDER_24H,
                        chronometerBaseElapsedMs = 0L,
                        countdownText = "",
                        triggerAtMillis = 0L,
                    ),
                    clockTimeLabel = "11:15 PM",
                    clockDateLabel = "Thu, Dec 10",
                    freeStorageLabel = "118 GB free",
                    batteryLabel = "76% batt",
                    torchOn = false,
                    hasOverlay = true,
                    hasNotifications = true,
                    hasBatteryExemption = true,
                    launchableApps = emptyList(),
                    pinnedApps = emptyList(),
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
                    batteryMetric = BatteryHudMetric(76, 0.76f, "76%", isCharging = true),
                    onOpenBattery = { opened = true },
                )
            },
        ) {
            compose.onNodeWithTag("cockpit-setup-list").performScrollToKey("battery-entry")
            pump(4)
            compose.onNodeWithTag("cockpit-battery-entry")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(Tokens.TouchTarget)
                .performClick()
            pump(2)
            assertTrue("Tapping the Battery row should open the Battery screen", opened)
        }
    }

    @Test
    fun islandChargingAlertShowsTheFillingBatteryInPlaceOfTheIcon() {
        val alerts = listOf(
            CockpitSystemAlert.BatteryCharging(82, isFastCharging = true, estimatedFullMinutes = 40L),
            CockpitSystemAlert.BatteryCharging(12, isFastCharging = false, estimatedFullMinutes = null),
            CockpitSystemAlert.BatteryLow(15, isCritical = false),
        )
        launchAndAssert(
            name = "cockpit-island-charging",
            content = {
                Column(
                    modifier = Modifier.fillMaxSize().padding(Tokens.Edge),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Section),
                ) {
                    alerts.forEach { alert ->
                        CollapsedSplitIslandRow(
                            slotState = CockpitSlotState(transientAlert = alert),
                            widthDeltaDp = 0,
                            onTapPrimary = {},
                            onTapSecondary = {},
                            onLongPressExpand = {},
                            onCycleNext = {},
                            onCyclePrevious = {},
                        )
                    }
                }
            },
            verify = {
                val glyphs = compose.onAllNodesWithTag("cockpit-charging-glyph", useUnmergedTree = true)
                // Only the two charging alerts get the filling battery; Battery low keeps its icon.
                assertEquals(2, glyphs.fetchSemanticsNodes().size)
                for (index in 0..1) {
                    val bounds = glyphs[index].assertIsDisplayed().getBoundsInRoot()
                    assertEquals(Tokens.IconSmall.value, (bounds.right - bounds.left).value, 0.5f)
                    assertEquals(Tokens.IconSmall.value, (bounds.bottom - bounds.top).value, 0.5f)
                }
                val titles = compose.onAllNodesWithTag("cockpit-system-alert-title", useUnmergedTree = true)
                titles[0].assert(androidx.compose.ui.test.hasText("Fast charging")).assertIsDisplayed()
                titles[1].assert(androidx.compose.ui.test.hasText("Charging")).assertIsDisplayed()
                val details = compose.onAllNodesWithTag("cockpit-system-alert-detail", useUnmergedTree = true)
                details[0].assert(androidx.compose.ui.test.hasText("82%")).assertIsDisplayed()
                details[1].assert(androidx.compose.ui.test.hasText("12%")).assertIsDisplayed()
            },
        )
    }
}
