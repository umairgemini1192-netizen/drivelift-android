package com.drivelift.app.feature.cockpit.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LauncherBridgeTest {
    @Before
    fun setUp() {
        LauncherBridgeState.resetForTest()
    }

    @Test
    fun forecastAndAirQualityUrlsSendOnlyCoordinates() {
        val forecast = OpenMeteoClient.buildForecastUrl(24.8607, 67.0011)
        val aqi = OpenMeteoClient.buildAirQualityUrl(24.8607, 67.0011)
        assertTrue(forecast.contains("latitude=24.8607"))
        assertTrue(forecast.contains("longitude=67.0011"))
        assertFalse(forecast.contains("Karachi"))
        assertTrue(aqi.contains("latitude=24.8607"))
        assertTrue(aqi.contains("longitude=67.0011"))
        assertFalse(aqi.contains("Karachi"))
    }

    @Test
    fun openMeteoParsesAndThrottlesAtThirtyMinutes() {
        var calls = 0
        var now = 1_000_000L
        val forecastRaw = """{"current":{"temperature_2m":24.3,"apparent_temperature":25.1,"weather_code":45,"wind_speed_10m":11.2,"precipitation_probability":5},"hourly":{"temperature_2m":[24,22,20],"precipitation_probability":[5,10,20]}}"""
        val aqiRaw = """{"current":{"us_aqi":168,"uv_index":4.1}}"""
        val client = OpenMeteoClient(
            httpGet = { url ->
                calls++
                if (url.contains("air-quality")) aqiRaw else forecastRaw
            },
            clockMs = { now },
        )
        val coords = CityCoordinates("Karachi", 24.8607, 67.0011)
        val first = client.fetchIfStale(coords)
        assertNotNull(first)
        assertEquals(24, first!!.tempC)
        assertEquals(168, first.aqi)
        assertEquals("Haze", first.condition)
        assertEquals(2, calls)

        // Within 30 minutes: returns cache with zero network calls.
        now += OpenMeteoClient.WEATHER_REFRESH_MS - 1_000L
        client.fetchIfStale(coords)
        assertEquals(2, calls)

        // After 30 minutes: refreshes again.
        now += 2_000L
        client.fetchIfStale(coords)
        assertEquals(4, calls)
    }

    @Test
    fun rimAutoRestoresAfterWatchdogIfLauncherStops() {
        LauncherBridgeState.setRimVisible(visible = false, restoreAfterMs = 80L)
        assertFalse(LauncherBridgeState.snapshot().rimVisible)
        Thread.sleep(200L)
        assertTrue(LauncherBridgeState.snapshot().rimVisible)
    }

    @Test
    fun eventKindIsStrictlySanitizedAndContainsNoNamesOrNumbers() {
        assertEquals(LauncherBridgeContract.EVENT_NONE, LauncherBridgeSnapshot.sanitizeEventKind("Alice +923001234567"))
        LauncherBridgeState.setEvent("Alice +923001234567", 0xFFFFFFFF.toInt())
        val bundle = LauncherBridgeState.snapshot().toBundle()
        assertEquals(LauncherBridgeContract.EVENT_NONE, bundle.getString(LauncherBridgeContract.KEY_EVENT_KIND))
        LauncherBridgeState.setEvent(LauncherBridgeContract.EVENT_CALL, 0xFFA88FFF.toInt())
        assertEquals(LauncherBridgeContract.EVENT_CALL, LauncherBridgeState.snapshot().toBundle().getString(LauncherBridgeContract.KEY_EVENT_KIND))
    }

    @Test
    fun untrustedCallerIsRejectedByVerifier() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        assertFalse(LauncherCallerVerifier.isTrustedLauncher(context, callingUid = 99999))
    }

    @Test
    fun smokeOwnershipAndStaleWatchdogGenerationAreSafe() {
        LauncherBridgeState.setDriveLiftSmokeActive(true)
        assertTrue(LauncherBridgeState.snapshot().driveLiftSmokeActive)
        // New dedicated key prevents inverted semantics.
        assertFalse(LauncherBridgeContract.KEY_LAUNCHER_SMOKE_ACTIVE == LauncherBridgeContract.KEY_DRIVELIFT_SMOKE_ACTIVE)
        // Cancel first watchdog by setting rim visible before it fires.
        LauncherBridgeState.setRimVisible(visible = false, restoreAfterMs = 150L)
        LauncherBridgeState.setRimVisible(visible = false, restoreAfterMs = 300L)
        Thread.sleep(200L)
        assertFalse("superseded watchdog must not restore early", LauncherBridgeState.snapshot().rimVisible)
        Thread.sleep(200L)
        assertTrue("latest watchdog restores rim", LauncherBridgeState.snapshot().rimVisible)
    }

    @Test
    fun badAirQualityJsonDoesNotDiscardValidForecastAndCityChangeRefreshes() {
        val forecastRaw = """{"current":{"temperature_2m":26.0,"weather_code":0,"wind_speed_10m":8.0,"precipitation_probability":0},"hourly":{"temperature_2m":[26,25],"precipitation_probability":[0,0]}}"""
        var calls = 0
        val now = 2_000_000L
        val client = OpenMeteoClient(
            httpGet = { url ->
                calls++
                if (url.contains("air-quality")) "{broken-json" else forecastRaw
            },
            clockMs = { now },
        )
        val a = CityCoordinates("Karachi", 24.8607, 67.0011)
        val b = CityCoordinates("Lahore", 31.5204, 74.3587)
        val snapA = client.fetchIfStale(a)
        assertNotNull(snapA)
        assertEquals(26, snapA!!.tempC)
        assertEquals(null, snapA.aqi)
        assertEquals(2, calls)
        // Switching cities within 30 minutes bypasses old city cache.
        client.fetchIfStale(b)
        assertEquals(4, calls)
    }
}
