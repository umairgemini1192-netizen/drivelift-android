package com.drivelift.app.feature.cockpit

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.hardware.PrivateDnsController
import com.drivelift.app.feature.cockpit.hardware.PrivateDnsMode
import com.drivelift.app.feature.cockpit.hardware.PrivateDnsModel
import com.drivelift.app.feature.cockpit.hardware.PrivateDnsToggleResult
import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryHealth
import com.drivelift.app.feature.cockpit.hardware.BatteryPlug
import com.drivelift.app.feature.cockpit.overlay.rememberBoundedLoopPhase
import com.drivelift.app.feature.cockpit.ui.HeatWarningTracker
import com.drivelift.app.feature.cockpit.ui.IslandBatteryChip
import com.drivelift.app.feature.cockpit.ui.IslandBatteryChipMode
import com.drivelift.app.feature.cockpit.ui.IslandBatteryChipModel
import com.drivelift.app.feature.cockpit.ui.IslandHeatWarningBanner
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.Tokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The island's Private DNS switch and the battery and heat fixes (owner's report, 16 December
 * 2026: Pixel said DriveLift used a lot of battery in the background and the phone ran hot).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class IslandDnsAndBatteryCostTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val host = "p2.freedns.controld.com"

    @Test
    fun parsesTheThreeAndroidModesAndTreatsUnsetAsAutomatic() {
        assertEquals(PrivateDnsMode.OFF, PrivateDnsModel.parseMode("off"))
        assertEquals(PrivateDnsMode.HOSTNAME, PrivateDnsModel.parseMode("hostname"))
        assertEquals(PrivateDnsMode.AUTOMATIC, PrivateDnsModel.parseMode("opportunistic"))
        assertEquals(PrivateDnsMode.AUTOMATIC, PrivateDnsModel.parseMode(null))
    }

    @Test
    fun acceptsOnlyRealProviderHostnames() {
        assertEquals(host, PrivateDnsModel.cleanHostname(" P2.FreeDNS.controld.com. "))
        assertNull(PrivateDnsModel.cleanHostname(""))
        assertNull(PrivateDnsModel.cleanHostname("localhost"))
        assertNull(PrivateDnsModel.cleanHostname("https://dns.example.com"))
        assertNull(PrivateDnsModel.cleanHostname("bad host.example.com"))
    }

    @Test
    fun onGoesOffAndOffGoesBackToTheLastHostname() {
        assertEquals(PrivateDnsModel.Target("off", null), PrivateDnsModel.toggleTarget(PrivateDnsMode.HOSTNAME, host))
        assertEquals(PrivateDnsModel.Target("off", null), PrivateDnsModel.toggleTarget(PrivateDnsMode.AUTOMATIC, host))
        assertEquals(PrivateDnsModel.Target("hostname", host), PrivateDnsModel.toggleTarget(PrivateDnsMode.OFF, host))
        assertEquals(PrivateDnsModel.Target("opportunistic", null), PrivateDnsModel.toggleTarget(PrivateDnsMode.OFF, null))
    }

    @Test
    fun tileShowsTheHostnameAutomaticOrOff() {
        assertEquals(host, PrivateDnsModel.state("hostname", host, null, canSwitch = true).label)
        assertEquals("Automatic", PrivateDnsModel.state("opportunistic", null, null, canSwitch = true).label)
        val off = PrivateDnsModel.state("off", host, null, canSwitch = false)
        assertEquals("Off", off.label)
        assertFalse(off.isOn)
        assertEquals(host, off.hostname)
        assertEquals("Private DNS on: $host", PrivateDnsModel.confirmation(PrivateDnsModel.state("hostname", host, null, true)))
        assertEquals("Private DNS off", PrivateDnsModel.confirmation(off))
    }

    private class FakeSettings(var mode: String?, var specifier: String?, var granted: Boolean) {
        var saved: String? = null
        val writes = mutableListOf<Pair<String, String>>()
        fun controller() = PrivateDnsController(
            context = ApplicationProvider.getApplicationContext(),
            readSetting = { key -> if (key == PrivateDnsModel.SETTING_MODE) mode else specifier },
            writeSetting = { key, value ->
                writes += key to value
                if (key == PrivateDnsModel.SETTING_MODE) mode = value else specifier = value
                true
            },
            hasPermission = { granted },
            loadSavedHostname = { saved },
            saveHostname = { saved = it },
        )
    }

    @Test
    fun switchesOffThenBackOnToTheRememberedHostname() {
        val settings = FakeSettings(mode = "hostname", specifier = host, granted = true)
        val controller = settings.controller()

        assertEquals(PrivateDnsToggleResult.SWITCHED, controller.toggle())
        assertEquals("off", settings.mode)
        assertEquals(host, settings.saved)

        // Something else clears the hostname while it is off; DriveLift still remembers it.
        settings.specifier = null
        assertEquals(PrivateDnsToggleResult.SWITCHED, controller.toggle())
        assertEquals("hostname", settings.mode)
        assertEquals(host, settings.specifier)
        assertEquals(PrivateDnsModel.SETTING_SPECIFIER to host, settings.writes[1])
        assertEquals(PrivateDnsModel.SETTING_MODE to "hostname", settings.writes[2])
        assertTrue(controller.read().isOn)
    }

    @Test
    fun withoutAutoModeSetupItChangesNothingAndAsksForSetup() {
        val settings = FakeSettings(mode = "hostname", specifier = host, granted = false)
        val controller = settings.controller()
        assertEquals(PrivateDnsToggleResult.NEEDS_SETUP, controller.toggle())
        assertTrue(settings.writes.isEmpty())
        assertFalse(controller.read().canSwitch)
    }

    @Test
    fun batteryChipReadsEverySecondOnTheChargerAndOnFiveSecondMarksOnBattery() {
        assertEquals(Tokens.Cockpit.ISLAND_BATTERY_TICK_MS, IslandBatteryChipModel.nextReadDelayMs(12_345L, onCharger = true))
        assertEquals(5_000L, IslandBatteryChipModel.nextReadDelayMs(10_000L, onCharger = false))
        assertEquals(2_655L, IslandBatteryChipModel.nextReadDelayMs(12_345L, onCharger = false))
    }

    @Test
    fun edgeGlowRunsAFewTimesThenHoldsStill() {
        var seen by mutableFloatStateOf(-1f)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    val phase = rememberBoundedLoopPhase(
                        active = true,
                        periodMs = 1_000,
                        cycles = 2,
                        restAt = 0.25f,
                    )
                    // Read in composition so every animation frame recomposes and is recorded.
                    val value = phase.value
                    SideEffect { seen = value }
                }
            }
            pump(frames = 32) // about half a second
            val moving = seen
            // Two sweeps of one second and the short settle, then nothing more to animate.
            pump(frames = 200)
            assertTrue("glow should have moved, was $moving", moving > 0f && moving < 1f)
            assertEquals(0.25f, seen, 0.001f)
        }
    }

    private val hotOnBattery = BatteryDetails(
        percent = 72,
        status = BatteryChargeStatus.DISCHARGING,
        plug = BatteryPlug.NONE,
        currentMilliAmps = -3_530,
        voltageMilliVolts = 3_980,
        temperatureTenthsC = 426,
        health = BatteryHealth.GOOD,
        technology = "Li-ion",
        chargeMilliAmpHours = 3_600,
        cycleCount = 300,
        systemChargeTimeRemainingMs = null,
    )

    @Test
    fun heatWarningComesOnAtFortyAndClearsOnlyBelowThirtyNine() {
        val tracker = HeatWarningTracker()
        assertFalse(tracker.update(399))
        assertTrue(tracker.update(400))
        assertTrue(tracker.update(395))
        assertTrue(tracker.update(390))
        assertFalse(tracker.update(389))
        assertFalse(tracker.update(395))
        assertTrue(tracker.update(426))
        assertFalse(tracker.update(null))
    }

    @Test
    fun collapsedChipAndExpandedBannerShareOneHeatState() {
        val module = com.drivelift.app.Graph.get(ApplicationProvider.getApplicationContext()).cockpit
        val shared = module.heatWarningTracker
        assertTrue(shared === module.heatWarningTracker)
        assertTrue(shared.update(401))
        // Opening the island reads 39.5 °C: the warning stays on until it falls below 39 °C.
        assertTrue(module.heatWarningTracker.update(395))
        assertFalse(module.heatWarningTracker.update(385))
    }

    @Test
    fun hotBatteryShowsTheRedSignAheadOfTheDrainWarning() {
        val chip = IslandBatteryChipModel.state(
            details = hotOnBattery,
            nowMs = 30_000L,
            minutesLeftOnBattery = 90L,
            drainWarning = true,
            heatWarning = true,
        )
        assertNotNull(chip)
        assertEquals(IslandBatteryChipMode.HEAT_WARNING, chip!!.mode)
        assertEquals("43\u00B0", chip.topText)
        assertEquals("hot", chip.bottomText)
        assertEquals(426, chip.temperatureTenthsC)
        assertTrue(chip.topText.length <= IslandBatteryChipModel.MAX_CHARS)
        assertTrue(chip.spokenDescription.startsWith("Warning, phone battery is hot, 42.6 \u00B0C"))
        val cool = IslandBatteryChipModel.state(hotOnBattery, 30_000L, 90L, drainWarning = true, heatWarning = false)
        assertEquals(IslandBatteryChipMode.DRAIN_WARNING, cool?.mode)
    }

    @Test
    fun collapsedChipAndExpandedBannerShowTheWarningSign() {
        val chip = IslandBatteryChipModel.state(hotOnBattery, 30_000L, null, drainWarning = false, heatWarning = true)!!
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        androidx.compose.foundation.layout.Column {
                            IslandBatteryChip(state = chip, showText = true, onTap = {})
                            IslandHeatWarningBanner(state = chip)
                        }
                    }
                }
            }
            pump(frames = 16)
            compose.onNodeWithTag("cockpit-island-battery-heat_warning")
                .assertExists()
                .assertContentDescriptionContains("Warning, phone battery is hot", substring = true)
            compose.onNodeWithTag("cockpit-heat-warning").assertExists()
            compose.onNodeWithText("Phone is hot: 42.6 \u00B0C").assertExists()
        }
    }

    /** Steps Robolectric's looper and the compose clock one frame at a time. */
    private fun pump(frames: Int) = repeat(frames) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(16)
    }
}
