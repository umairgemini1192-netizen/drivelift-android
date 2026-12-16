package com.drivelift.app.feature.cockpit

import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.feature.cockpit.hardware.CockpitQuickControlsController
import com.drivelift.app.feature.cockpit.hardware.CockpitSignalReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

/**
 * Android shows "Location: In use by DriveLift" whenever DriveLift reads something it guards with
 * location access (the Wi-Fi name, the cell list). These checks keep those reads rare: the Wi-Fi name
 * is read once per network and never while the screen is off, and the Wi-Fi signal comes from the
 * network's capabilities, which is not a location access.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CockpitLocationUseTest {

    private val app: DriveLiftApp get() = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun caps(vararg transports: Int, strength: Int? = null): NetworkCapabilities =
        ShadowNetworkCapabilities.newInstance().also { caps ->
            val shadow = shadowOf(caps)
            shadow.addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            transports.forEach { shadow.addTransportType(it) }
            if (strength != null) {
                NetworkCapabilities::class.java
                    .getMethod("setSignalStrength", Int::class.javaPrimitiveType)
                    .invoke(caps, strength)
            }
        }

    @Test
    fun wifiNameIsReadOncePerNetworkAndNeverWithTheScreenOff() {
        var screenOn = true
        var nameReads = 0
        var name = "\"Home-Fiber-5G\""
        val controller = CockpitQuickControlsController(
            context = app,
            scope = scope,
            isScreenInteractive = { screenOn },
            activeCapabilitiesProvider = { caps(NetworkCapabilities.TRANSPORT_WIFI) },
            wifiEnabledProvider = { true },
            wifiManagerSsidProvider = { nameReads++; name },
            locationAccessProvider = { true to true },
            // What a callback without location access sees: the name is redacted.
            transportSsidExtractor = { "<unknown ssid>" },
        )
        controller.start()
        val home = ShadowNetwork.newInstance(101)
        controller.handleDefaultNetworkCapabilities(caps(NetworkCapabilities.TRANSPORT_WIFI), network = home)
        val readsOnHome = nameReads
        assertEquals("Home-Fiber-5G", controller.state.value.wifi.label)

        // Signal strength changes arrive as capability changes on the same network: no new reads.
        repeat(20) {
            controller.handleDefaultNetworkCapabilities(caps(NetworkCapabilities.TRANSPORT_WIFI), network = home)
            controller.refreshWifiState()
        }
        assertEquals(readsOnHome, nameReads)
        assertEquals("Home-Fiber-5G", controller.state.value.wifi.label)

        // A new network is looked up once.
        name = "\"Office-Mesh-6E\""
        val office = ShadowNetwork.newInstance(102)
        repeat(5) {
            controller.handleDefaultNetworkCapabilities(caps(NetworkCapabilities.TRANSPORT_WIFI), network = office)
        }
        assertEquals(readsOnHome + 1, nameReads)
        assertEquals("Office-Mesh-6E", controller.state.value.wifi.label)

        // With the screen off, a new network is not looked up at all.
        screenOn = false
        controller.onScreenOff()
        name = "\"Cafe-Guest\""
        controller.handleDefaultNetworkCapabilities(
            caps(NetworkCapabilities.TRANSPORT_WIFI),
            network = ShadowNetwork.newInstance(103),
        )
        assertEquals(readsOnHome + 1, nameReads)
        controller.stop()
    }

    @Test
    fun wifiSignalComesFromNetworkCapabilitiesNotALocationGuardedRead() {
        assertEquals(-55, CockpitSignalReader.wifiRssiFrom(caps(NetworkCapabilities.TRANSPORT_WIFI, strength = -55)))
        assertNull(CockpitSignalReader.wifiRssiFrom(caps(NetworkCapabilities.TRANSPORT_WIFI)))
        assertNull(CockpitSignalReader.wifiRssiFrom(caps(NetworkCapabilities.TRANSPORT_CELLULAR, strength = -80)))
        assertNull(
            CockpitSignalReader.wifiRssiFrom(
                caps(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_VPN, strength = -60),
            ),
        )
        assertNull(CockpitSignalReader.wifiRssiFrom(null))
    }
}
