package com.drivelift.app.feature.cockpit

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.hardware.PrivateDnsController
import com.drivelift.app.feature.cockpit.hardware.PrivateDnsMode
import com.drivelift.app.feature.cockpit.hardware.PrivateDnsModel
import com.drivelift.app.feature.cockpit.hardware.PrivateDnsToggleResult
import com.drivelift.app.feature.cockpit.overlay.rememberBoundedLoopPhase
import com.drivelift.app.feature.cockpit.ui.IslandBatteryChipModel
import com.drivelift.app.ui.Tokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The island's Private DNS switch and the battery and heat fixes (owner's report, 16 December
 * 2026: Pixel said DriveLift used a lot of battery in the background and the phone ran hot).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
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
                    SideEffect { seen = phase.value }
                }
            }
            shadowOf(Looper.getMainLooper()).idle()
            compose.mainClock.advanceTimeBy(500)
            shadowOf(Looper.getMainLooper()).idle()
            val moving = seen
            // Two sweeps of one second and the short settle, then nothing more to animate.
            compose.mainClock.advanceTimeBy(3_000)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("glow should have moved, was $moving", moving > 0f && moving < 1f)
            assertEquals(0.25f, seen, 0.001f)
        }
    }
}
