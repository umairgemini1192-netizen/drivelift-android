package com.drivelift.app.feature.cockpit

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.feature.cockpit.activities.CockpitSlotState
import com.drivelift.app.feature.cockpit.alerts.CockpitSystemAlert
import com.drivelift.app.feature.cockpit.data.CockpitPrefsState
import com.drivelift.app.feature.cockpit.hardware.AlarmCountdownMode
import com.drivelift.app.feature.cockpit.hardware.AppBatteryEstimate
import com.drivelift.app.feature.cockpit.hardware.AppUsageSnapshot
import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryHealth
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryState
import com.drivelift.app.feature.cockpit.hardware.BatteryPlug
import com.drivelift.app.feature.cockpit.hardware.BatteryTimelineModel
import com.drivelift.app.feature.cockpit.hardware.ChargeSession
import com.drivelift.app.feature.cockpit.hardware.LevelSample
import com.drivelift.app.feature.cockpit.hardware.NextAlarmUiModel
import com.drivelift.app.feature.cockpit.hardware.OpenCharge
import com.drivelift.app.feature.cockpit.notifications.DriveLiftTelemetrySummary
import com.drivelift.app.feature.cockpit.ui.AndroidFiguresState
import com.drivelift.app.feature.cockpit.ui.AppsSectionState
import com.drivelift.app.feature.cockpit.ui.BatteryDetailsContent
import com.drivelift.app.feature.cockpit.ui.BatteryIntelligenceText
import com.drivelift.app.feature.cockpit.ui.ChargingIslandCard
import com.drivelift.app.feature.cockpit.ui.CockpitSetupContent
import com.drivelift.app.feature.cockpit.ui.CollapsedSplitIslandRow
import com.drivelift.app.feature.cockpit.widget.BatteryHudMetric
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.GlassBackdrop
import com.drivelift.app.ui.Tokens
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.ZoneOffset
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
            content = { BatteryDetailsContent(details = charging, onBack = {}, designCapacityMilliAmpHours = 5_050) },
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
                // 3,800 mAh at 76% is about 5,000 mAh, 99% of a Pixel 8 Pro's 5,050 mAh.
                compose.onNodeWithText("Health estimate").assertExists()
                compose.onNodeWithText("About 99% est.").assertExists()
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

    @Test
    fun islandChargingCardShowsLiquidFiguresAndOpensBatteryDetails() {
        var opened = 0
        var closed = 0
        val alert = CockpitSystemAlert.BatteryCharging(74, isFastCharging = true, estimatedFullMinutes = 50L)
        launchAndAssert(
            name = "cockpit-island-charging-card",
            content = {
                Column(
                    modifier = Modifier.fillMaxSize().padding(top = Tokens.Edge),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Section),
                ) {
                    ChargingIslandCard(
                        alert = alert,
                        details = charging,
                        onCollapse = { closed++ },
                        onOpenDetails = { opened++ },
                    )
                    // Before the first reading: the alert's own level, and no figures it cannot know.
                    ChargingIslandCard(
                        alert = CockpitSystemAlert.BatteryCharging(12, isFastCharging = false, estimatedFullMinutes = null),
                        details = null,
                        onCollapse = {},
                        onOpenDetails = {},
                    )
                }
            },
            verify = {
                val root = compose.onRoot().getBoundsInRoot()
                val cards = compose.onAllNodesWithTag("cockpit-charging-card")
                assertEquals(2, cards.fetchSemanticsNodes().size)
                for (index in 0..1) {
                    val bounds = cards[index].assertIsDisplayed().getBoundsInRoot()
                    assertTrue("card $index stays on screen", bounds.left >= root.left && bounds.right <= root.right)
                    assertTrue(
                        "card $index is at least the card height",
                        (bounds.bottom - bounds.top).value >= Tokens.Cockpit.ChargingIslandMinHeight.value - 0.5f,
                    )
                }
                val titles = compose.onAllNodesWithTag("cockpit-charging-card-title", useUnmergedTree = true)
                titles[0].assert(androidx.compose.ui.test.hasText("Fast charging"))
                titles[1].assert(androidx.compose.ui.test.hasText("Charging"))
                val percents = compose.onAllNodesWithTag("cockpit-charging-card-percent", useUnmergedTree = true)
                percents[0].assert(androidx.compose.ui.test.hasText("76%"))
                percents[1].assert(androidx.compose.ui.test.hasText("12%"))
                // Android's own estimate wins over the alert's; with neither, the line is left out.
                val untilFull = compose.onAllNodesWithTag("cockpit-charging-card-until-full", useUnmergedTree = true)
                assertEquals(1, untilFull.fetchSemanticsNodes().size)
                untilFull[0].assert(androidx.compose.ui.test.hasText("45 min until full"))
                assertEquals(
                    1,
                    compose.onAllNodesWithTag("cockpit-charging-card-figures", useUnmergedTree = true).fetchSemanticsNodes().size,
                )
                compose.onNodeWithText("4.12 V", useUnmergedTree = true).assertExists()
                compose.onNodeWithText("9.9 W", useUnmergedTree = true).assertExists()

                val opens = compose.onAllNodesWithTag("cockpit-charging-card-open")
                opens[0].assertIsDisplayed().assertHasClickAction()
                    .assertHeightIsAtLeast(Tokens.TouchTarget)
                    .assert(hasDescription("Open battery details"))
                val openedBefore = opened
                opens[0].performClick()
                pump(2)
                assertEquals("The chevron opens the Battery screen", openedBefore + 1, opened)
                val closedBefore = closed
                cards[0].performClick()
                pump(2)
                assertEquals("Tapping the card closes it", closedBefore + 1, closed)
            },
        )
    }

    private val nowMs = 1_765_560_000_000L
    private val hour = 3_600_000L

    /** Three charges kept on the phone, newest first (owner request, 12 December 2026). */
    private val history = BatteryHistoryState(
        sessions = listOf(
            ChargeSession(nowMs - 5 * hour, nowMs - 3 * hour - 25 * 60_000L, 23, 100, 14.2),
            ChargeSession(nowMs - 30 * hour, nowMs - 29 * hour, 41, 88, 9.6),
            ChargeSession(nowMs - 52 * hour, nowMs - 51 * hour - 20 * 60_000L, 18, 64, null),
        ),
    )

    @Test
    fun batteryScreenShowsChargeHistoryAndTheIslandWarning() {
        var threshold = 1_800
        launchAndAssert(
            name = "cockpit-battery-history",
            content = {
                BatteryDetailsContent(
                    details = onBattery,
                    onBack = {},
                    history = history,
                    drainWarningMilliAmps = threshold,
                    onChangeDrainWarning = { threshold = it },
                    nowMs = nowMs,
                )
            },
            verify = {
                scrollTo("drain-warning")
                compose.onNodeWithTag("battery-drain-warning").assertExists()
                compose.onNodeWithTag("battery-drain-warning-value", useUnmergedTree = true)
                    .assert(androidx.compose.ui.test.hasText("1800\u00A0mA", substring = true))
                compose.onNodeWithTag("battery-drain-warning-up").assertHasClickAction().performClick()
                pump(2)
                assertEquals(1_900, threshold)
                scrollTo("history")
                compose.onNodeWithTag("battery-charge-history").assertExists()
                compose.onNodeWithText("23% to 100%", substring = true, useUnmergedTree = true).assertExists()
                compose.onNodeWithText("18% to 64%", substring = true, useUnmergedTree = true).assertExists()
                threshold = 1_800
            },
        )
    }

    @Test
    fun islandChargingCardShowsTheLastChargeAndTimeLeft() {
        launchAndAssert(
            name = "cockpit-island-charging-card-history",
            content = {
                Column(
                    modifier = Modifier.fillMaxSize().padding(top = Tokens.Edge),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ChargingIslandCard(
                        alert = CockpitSystemAlert.BatteryCharging(41, isFastCharging = false, estimatedFullMinutes = null),
                        details = onBattery,
                        onCollapse = {},
                        onOpenDetails = {},
                        history = history,
                        nowMs = nowMs,
                    )
                }
            },
            verify = {
                compose.onNodeWithTag("cockpit-charging-card-history", useUnmergedTree = true).assertExists()
                compose.onNodeWithTag("cockpit-charging-card-time-left", useUnmergedTree = true)
                    .assert(androidx.compose.ui.test.hasText("at your current use", substring = true))
                compose.onNodeWithTag("cockpit-charging-card-last-charge", useUnmergedTree = true)
                    .assert(androidx.compose.ui.test.hasText("23% to 100%", substring = true))
                compose.onNodeWithTag("cockpit-charging-card-see-all", useUnmergedTree = true).assertExists()
            },
        )
    }
    /** A day of levels for the battery intelligence sections (owner request, 17 December 2026). */
    private val intelligenceLevels = listOf(
        LevelSample(nowMs - 20 * hour, 90, charging = false, screenOn = false),
        LevelSample(nowMs - 14 * hour, 84, charging = false, screenOn = true),
        LevelSample(nowMs - 12 * hour, 67, charging = false, screenOn = false),
        LevelSample(nowMs - 9 * hour, 62, charging = true, screenOn = false),
        LevelSample(nowMs - 8 * hour, 92, charging = false, screenOn = true),
        LevelSample(nowMs - 6 * hour, 80, charging = false, screenOn = true),
        LevelSample(nowMs - 5 * hour, 71, charging = false, screenOn = false),
        LevelSample(nowMs - 2 * hour, 66, charging = true, screenOn = false),
        LevelSample(nowMs - 10 * 60_000L, 76, charging = true, screenOn = false),
    )

    private val intelligenceHistory = history.copy(
        open = OpenCharge(
            startMs = nowMs - 2 * hour,
            startPercent = 66,
            lastPercent = 76,
            lastMs = nowMs - 60_000L,
            wattSum = 30.0,
            wattCount = 2,
            peakWatts = 18.4,
            chargerWatts = 24.9,
        ),
        levels = intelligenceLevels,
    )

    private val intelligenceApps = AppsSectionState(
        hasUsageAccess = true,
        snapshot = AppUsageSnapshot(
            estimates = listOf(
                AppBatteryEstimate("com.google.android.youtube", 95 * 60_000L, 9.4, nowMs - 6 * hour),
                AppBatteryEstimate("com.whatsapp", 40 * 60_000L, 3.2, nowMs - 12 * hour),
                AppBatteryEstimate("com.android.chrome", 20 * 60_000L, 0.6, null),
            ),
            labels = mapOf(
                "com.google.android.youtube" to "YouTube",
                "com.whatsapp" to "WhatsApp",
                "com.android.chrome" to "Chrome",
            ),
            busiestHourApps = BatteryTimelineModel.busiestHours(
                BatteryTimelineModel.hourly(intelligenceLevels, nowMs, ZoneOffset.UTC),
            ).associate { it.startMs to "YouTube" },
        ),
        androidFigures = AndroidFiguresState.Loaded(
            listOf("YouTube" to "322 mAh, 41%", "Android system" to "120 mAh, 15%", "WhatsApp" to "58 mAh, 7%"),
        ),
    )

    @Test
    fun batteryScreenShowsChargerCheckDayWeekAndApps() {
        var reads = 0
        launchAndAssert(
            name = "cockpit-battery-intelligence",
            content = {
                BatteryDetailsContent(
                    details = charging,
                    onBack = {},
                    history = intelligenceHistory,
                    nowMs = nowMs,
                    apps = intelligenceApps,
                    onReadAndroidFigures = { reads++ },
                    zone = ZoneOffset.UTC,
                )
            },
            verify = {
                scrollTo("charger-check")
                compose.onNodeWithTag("battery-charger-check").assertExists()
                // 9.9 W now from a 24.9 W charger, but this charge reached 18.4 W earlier: the phone
                // slowed it, so the check credits the charger and cable (Pixel 8 Pro report, 17 Dec).
                compose.onNodeWithTag("battery-charger-badge", useUnmergedTree = true)
                    .assert(androidx.compose.ui.test.hasText("Optimal"))
                compose.onNodeWithText("18.4 W", useUnmergedTree = true).assertExists()
                compose.onNodeWithText("24.9 W", useUnmergedTree = true).assertExists()
                scrollTo("day")
                compose.onNodeWithTag("battery-day-chart").assertExists()
                // Until an hour is tapped, the readout says how to use the chart (owner report, 18 Dec).
                compose.onNodeWithText(BatteryIntelligenceText.READOUT_HINT, useUnmergedTree = true).assertExists()
                compose.onNodeWithTag("battery-day-totals", useUnmergedTree = true)
                    .assert(androidx.compose.ui.test.hasText("Used 54% and charged 40% in the last 24 hours."))
                compose.onNodeWithTag("battery-screen-rates", useUnmergedTree = true).assertExists()
                // The three busiest hours, each with the app most on screen in it.
                assertEquals(
                    3,
                    compose.onAllNodesWithText("mostly YouTube", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size,
                )
                scrollTo("apps")
                // YouTube is in the estimate and in Android's own figures.
                assertEquals(2, compose.onAllNodesWithText("YouTube", useUnmergedTree = true).fetchSemanticsNodes().size)
                compose.onNodeWithText("9% est.", useUnmergedTree = true).assertExists()
                compose.onNodeWithText("Under 1% est.", useUnmergedTree = true).assertExists()
                compose.onNodeWithText("Android system", useUnmergedTree = true).assertExists()
                val before = reads
                compose.onNodeWithTag("battery-android-figures-read")
                    .assertHasClickAction()
                    .assertHeightIsAtLeast(Tokens.TouchTarget)
                    .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
                pump(2)
                assertEquals(before + 1, reads)
                scrollTo("week")
                compose.onNodeWithTag("battery-week").assertExists()
                compose.onNodeWithText("Today", useUnmergedTree = true).assertExists()
                scrollTo("brightness")
                compose.onNodeWithTag("battery-brightness").assertExists()
                scrollTo("habits")
                compose.onNodeWithTag("battery-habits").assertExists()
                compose.onNodeWithTag("battery-habit-score").assertExists()
                scrollTo("charger-check")
            },
        )
    }

    /**
     * Owner report, 18 December 2026 ("Chart is not cool, lack basic information, what should I do
     * with these bars only"): the chart now has the battery level line with a % scale, hour labels,
     * a Now marker, "No data" before the first reading, and a readout for the hour he taps or drags to.
     */
    @Test
    fun dayChartShowsTheLevelLineAndReadsOutTheTappedHour() {
        launchAndAssert(
            name = "cockpit-battery-day-chart",
            content = {
                BatteryDetailsContent(
                    details = charging,
                    onBack = {},
                    history = intelligenceHistory,
                    nowMs = nowMs,
                    apps = intelligenceApps,
                    zone = ZoneOffset.UTC,
                )
            },
            verify = {
                scrollTo("day")
                val canvas = compose.onNodeWithTag("battery-day-canvas")
                canvas.assertIsDisplayed()
                compose.onNodeWithText(BatteryIntelligenceText.READOUT_HINT, useUnmergedTree = true).assertExists()
                // The first three hours are before DriveLift's first reading in this record.
                canvas.performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.01f, height * 0.3f)) }
                pump(4)
                compose.onNodeWithTag("battery-hour-readout-detail", useUnmergedTree = true)
                    .assert(androidx.compose.ui.test.hasText("No readings for this hour", substring = true))
                // Dragging moves the readout to the hour under the finger.
                canvas.performTouchInput {
                    swipe(
                        androidx.compose.ui.geometry.Offset(width * 0.2f, height * 0.3f),
                        androidx.compose.ui.geometry.Offset(width * 0.62f, height * 0.3f),
                    )
                }
                pump(4)
                compose.onNodeWithTag("battery-hour-readout-title", useUnmergedTree = true).assertIsDisplayed()
                compose.onNodeWithTag("battery-hour-readout-detail", useUnmergedTree = true)
                    .assert(androidx.compose.ui.test.hasText("Battery ", substring = true))
                compose.onNodeWithText(BatteryIntelligenceText.READOUT_HINT, useUnmergedTree = true).assertDoesNotExist()
                compose.onNodeWithText("Battery level", useUnmergedTree = true).assertExists()
            },
        )
    }

    @Test
    fun batteryAppsSectionAsksForUsageAccessFirst() {
        var asked = 0
        show(
            content = {
                BatteryDetailsContent(
                    details = onBattery,
                    onBack = {},
                    history = intelligenceHistory.copy(open = null),
                    nowMs = nowMs,
                    apps = AppsSectionState(hasUsageAccess = false),
                    onAllowUsageAccess = { asked++ },
                    zone = ZoneOffset.UTC,
                )
            },
        ) {
            // On battery, nothing is plugged in, so there is no charger check.
            compose.onNodeWithTag("battery-charger-check").assertDoesNotExist()
            scrollTo("apps")
            compose.onNodeWithTag("battery-apps-allow")
                .assertHasClickAction()
                .assertHeightIsAtLeast(Tokens.TouchTarget)
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            pump(2)
            assertEquals(1, asked)
        }
    }

    @Test
    fun batteryFiguresAgreeAndReflowOnPixel8Pro() {
        val pixel8ProQualifier = "w448dp-h997dp-normal-long-notround-any-480dpi-keyshidden-nonav"
        val pixelVariants = listOf(
            "standard" to 1f,
            "large_font" to 1.5f,
        )
        val synced = BatteryDetails(
            percent = 54,
            status = BatteryChargeStatus.CHARGING,
            plug = BatteryPlug.AC,
            currentMilliAmps = 1_121,
            voltageMilliVolts = 4_360,
            temperatureTenthsC = 342,
            health = BatteryHealth.GOOD,
            technology = "Li-ion",
            chargeMilliAmpHours = 2_720,
            cycleCount = 128,
            systemChargeTimeRemainingMs = 18L * 60_000L,
            chargerMaxMilliAmps = 3_000,
            chargerMaxMilliVolts = 8_000,
        )
        val emptyHistory = history.copy(open = intelligenceHistory.open, levels = intelligenceLevels)
        for ((suffix, scale) in pixelVariants) {
            RuntimeEnvironment.setQualifiers(pixel8ProQualifier)
            RuntimeEnvironment.setFontScale(scale)
            show(
                content = {
                    BatteryDetailsContent(
                        details = synced,
                        onBack = {},
                        history = emptyHistory,
                        nowMs = nowMs,
                        apps = intelligenceApps,
                        onWhyHot = {},
                        zone = ZoneOffset.UTC,
                        designCapacityMilliAmpHours = 5_050,
                    )
                },
            ) {
                // Hero + Charger check agree on 4.9 W (1,121 mA x 4.36 V), badge "Optimal" appears once.
                compose.onNodeWithTag("battery-hero").assertIsDisplayed()
                compose.onNodeWithTag("battery-why-hot-button").assertIsDisplayed().assertHeightIsAtLeast(Tokens.TouchTarget)
                assertTrue(
                    "Hero shows 4.9 W",
                    compose.onAllNodesWithText("4.9\u00A0W", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(),
                )
                if (record) {
                    compose.onRoot().captureRoboImage(
                        "build/outputs/screenshots/cockpit-battery-hero-pixel8pro-$suffix.png",
                    )
                }
                scrollTo("charger-check")
                compose.onNodeWithTag("battery-charger-badge", useUnmergedTree = true)
                    .assert(androidx.compose.ui.test.hasText("Optimal"))
                compose.onNodeWithText("The phone slowed charging", useUnmergedTree = true).assertExists()
                assertTrue(
                    "Charger check shows 4.9 W",
                    compose.onAllNodesWithText("4.9 W", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(),
                )
                scrollTo("day")
                compose.onNodeWithText("Battery % & hourly %", useUnmergedTree = true).assertExists()
                compose.onNodeWithText("Battery level", useUnmergedTree = true).assertExists()
                if (record) {
                    compose.onRoot().captureRoboImage(
                        "build/outputs/screenshots/cockpit-battery-charts-pixel8pro-$suffix.png",
                    )
                }
                scrollTo("habits")
                compose.onAllNodesWithText("Collecting data", useUnmergedTree = true)
                    .fetchSemanticsNodes().let { assertTrue("Network drain shows Collecting data", it.isNotEmpty()) }
                compose.onNodeWithText("Screen-on (this week)", useUnmergedTree = true).assertExists()
                if (record) {
                    compose.onRoot().captureRoboImage(
                        "build/outputs/screenshots/cockpit-battery-habits-pixel8pro-$suffix.png",
                    )
                }
                scrollTo("drain-warning")
                compose.onNodeWithTag("battery-drain-warning").assertExists()
            }
        }
    }

    @Test
    fun whyHotMeasuredAndEstimatePixel8Pro() {
        val pixel8ProQualifier = "w448dp-h997dp-normal-long-notround-any-480dpi-keyshidden-nonav"
        val pixelVariants = listOf("standard" to 1f, "large_font" to 1.5f)
        val hotBattery = BatteryDetails(
            percent = 68,
            status = BatteryChargeStatus.CHARGING,
            plug = BatteryPlug.WIRELESS,
            currentMilliAmps = 2_400,
            voltageMilliVolts = 4_350,
            temperatureTenthsC = 418,
            health = BatteryHealth.GOOD,
            technology = "Li-ion",
            chargeMilliAmpHours = 3_400,
            cycleCount = 92,
            systemChargeTimeRemainingMs = 24L * 60_000L,
        )
        val heatLog = com.drivelift.app.feature.cockpit.hardware.HeatRiseLogState(
            episodes = listOf(
                com.drivelift.app.feature.cockpit.hardware.HeatRiseEpisode(
                    startedAtMs = nowMs - 7_200_000L,
                    endedAtMs = nowMs - 6_600_000L,
                    peakTenthsC = 421,
                    openAppLabel = "Maps",
                    openAppPackage = "com.example.maps",
                    charging = true,
                    highBrightness = true,
                    weakSignal = false,
                    driveLiftJobs = listOf("Video export"),
                    culprits = listOf("Maps", "Wireless charging", "DriveLift: Video export"),
                ),
                com.drivelift.app.feature.cockpit.hardware.HeatRiseEpisode(
                    startedAtMs = nowMs - 3_600_000L,
                    endedAtMs = nowMs - 3_000_000L,
                    peakTenthsC = 414,
                    openAppLabel = "Maps",
                    openAppPackage = "com.example.maps",
                    charging = true,
                    highBrightness = false,
                    weakSignal = true,
                    driveLiftJobs = emptyList(),
                    culprits = listOf("Maps", "Weak signal"),
                ),
            ),
        )
        val measured = com.drivelift.app.feature.cockpit.hardware.HeatDiagnosis(
            source = com.drivelift.app.feature.cockpit.hardware.HeatSourceKind.MEASURED,
            badgeLabel = "Measured via Wireless debugging",
            summary = "Top CPU: Maps (58.2%). Hottest sensor: CPU 54.6 °C.",
            measuredCpuUsers = listOf(
                com.drivelift.app.feature.cockpit.hardware.MeasuredCpuUser("com.example.maps", "Maps", 58.2f),
                com.drivelift.app.feature.cockpit.hardware.MeasuredCpuUser("com.drivelift.app", "DriveLift", 14.5f),
            ),
            thermalSensors = listOf(
                com.drivelift.app.feature.cockpit.hardware.MeasuredThermalSensor("cpu-big", "CPU", 54.6f, "Severe"),
                com.drivelift.app.feature.cockpit.hardware.MeasuredThermalSensor("skin", "Skin", 42.1f, "Moderate"),
                com.drivelift.app.feature.cockpit.hardware.MeasuredThermalSensor("battery", "Battery", 41.8f, "Moderate"),
            ),
            capturedAtMs = nowMs,
        )
        val estimate = com.drivelift.app.feature.cockpit.hardware.BatteryHeatModel.buildEstimateDiagnosis(
            inputs = com.drivelift.app.feature.cockpit.hardware.HeatEstimateInputs(
                battery = hotBattery,
                openAppPackage = "com.example.maps",
                openAppLabel = "Maps",
                brightnessPercent = 86,
                weakSignalDetail = "Weak 5G signal",
                activeDriveLiftJobs = listOf("Drive upload"),
            ),
            nowMs = nowMs,
            fallbackNote = "Link Wireless debugging in Auto Mode to see live processor users and heat sensors.",
        )
        for ((suffix, scale) in pixelVariants) {
            RuntimeEnvironment.setQualifiers(pixel8ProQualifier)
            RuntimeEnvironment.setFontScale(scale)
            show(
                content = {
                    com.drivelift.app.feature.cockpit.ui.WhyHotSheetContent(
                        details = hotBattery,
                        diagnosis = measured,
                        loading = false,
                        heatLog = heatLog,
                        onRefresh = {},
                        // Scrolls like the real sheet, which puts it in a verticalScroll.
                        modifier = androidx.compose.ui.Modifier
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())
                            .padding(Tokens.Edge),
                    )
                },
            ) {
                compose.onNodeWithTag("why-hot-sheet").assertIsDisplayed()
                compose.onNodeWithText("Measured via Wireless debugging").assertIsDisplayed()
                compose.onNodeWithTag("why-hot-cpu-section").assertIsDisplayed()
                compose.onNodeWithTag("why-hot-sensors-section").assertIsDisplayed()
                compose.onNodeWithTag("why-hot-repeat-offenders").performScrollTo()
                pump(2)
                compose.onNodeWithTag("why-hot-repeat-offenders").assertIsDisplayed()
                if (record) {
                    compose.onRoot().captureRoboImage(
                        "build/outputs/screenshots/cockpit-why-hot-measured-pixel8pro-$suffix.png",
                    )
                }
            }
            show(
                content = {
                    com.drivelift.app.feature.cockpit.ui.WhyHotSheetContent(
                        details = hotBattery,
                        diagnosis = estimate,
                        loading = false,
                        heatLog = heatLog,
                        onRefresh = {},
                        // Scrolls like the real sheet, which puts it in a verticalScroll.
                        modifier = androidx.compose.ui.Modifier
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())
                            .padding(Tokens.Edge),
                    )
                },
            ) {
                compose.onNodeWithTag("why-hot-sheet").assertIsDisplayed()
                compose.onNodeWithText("Estimate (not measured)").assertIsDisplayed()
                compose.onNodeWithTag("why-hot-estimate-section").assertIsDisplayed()
                compose.onNodeWithTag("why-hot-repeat-offenders").performScrollTo()
                pump(2)
                compose.onNodeWithTag("why-hot-repeat-offenders").assertIsDisplayed()
                if (record) {
                    compose.onRoot().captureRoboImage(
                        "build/outputs/screenshots/cockpit-why-hot-estimate-pixel8pro-$suffix.png",
                    )
                }
            }
        }
    }

    @Test
    fun powerTileRedrawsWhenSameWidthReadingOrColorChanges() {
        var reading by mutableStateOf(
            BatteryDetails(
                percent = 80,
                status = BatteryChargeStatus.DISCHARGING,
                plug = BatteryPlug.NONE,
                currentMilliAmps = -1_500,
                voltageMilliVolts = 4_210,
                temperatureTenthsC = 390,
                health = BatteryHealth.GOOD,
                technology = "Li-ion",
                chargeMilliAmpHours = 4_000,
                cycleCount = 40,
                systemChargeTimeRemainingMs = null,
            ),
        )
        // Draws the window straight into a bitmap. captureToImage() waits for a frame, which
        // never comes while the test clock is paused.
        fun rootPixels(): IntArray {
            val activity = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).first()
            val view = activity.window.decorView
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            val out = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(out, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return out
        }
        show(
            content = {
                com.drivelift.app.feature.cockpit.ui.ChargingRingHeroCard(reading)
            },
        ) {
            compose.onAllNodesWithText("6.3\u00A0W", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes().let { assertTrue("Initial Power shows 6.3 W", it.isNotEmpty()) }
            val before = rootPixels()

            reading = reading.copy(currentMilliAmps = -733)
            pump(6)
            compose.onAllNodesWithText("3.1\u00A0W", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes().let { assertTrue("Updated Power shows 3.1 W", it.isNotEmpty()) }
            assertTrue(
                "Old 6.3 W must be gone",
                compose.onAllNodesWithText("6.3\u00A0W", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
            )
            val afterPower = rootPixels()
            assertTrue("Power tile must redraw pixels for same-width 6.3 W -> 3.1 W", !before.contentEquals(afterPower))

            reading = reading.copy(temperatureTenthsC = 400)
            pump(6)
            val afterColor = rootPixels()
            assertTrue("Temp tile must redraw pixels when color switches to amber at 40.0 C", !afterPower.contentEquals(afterColor))
        }
    }
}
