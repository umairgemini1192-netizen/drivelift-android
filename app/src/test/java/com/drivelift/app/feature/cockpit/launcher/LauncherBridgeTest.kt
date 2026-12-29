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

    @Test
    fun citySwitchFailureDoesNotLeakPreviousCityCacheAndMalformedAqReturnsNull() {
        val forecastA = """{"current":{"temperature_2m":26.0,"weather_code":0,"wind_speed_10m":8.0,"precipitation_probability":0},"hourly":{"temperature_2m":[26,null,24],"precipitation_probability":[0,10,20]}}"""
        val badAq = """{"current":{"us_aqi":"not-a-number","uv_index":"bad"}}"""
        var failNext = false
        val client = OpenMeteoClient(
            httpGet = { url ->
                if (failNext) error("offline")
                if (url.contains("air-quality")) badAq else forecastA
            },
            clockMs = { 3_000_000L },
        )
        val a = CityCoordinates("Karachi", 24.8607, 67.0011)
        val b = CityCoordinates("Lahore", 31.5204, 74.3587)
        val snapA = client.fetchIfStale(a)
        assertNotNull(snapA)
        assertEquals(26, snapA!!.tempC)
        assertEquals(null, snapA.aqi)
        assertEquals(null, snapA.uv)
        assertEquals(2, snapA.hourlyTempC.size)
        assertEquals(24, snapA.hourlyTempC[1])

        // Switching to City B while offline must NOT return City A's snapshot.
        failNext = true
        assertEquals(null, client.fetchIfStale(b))
    }

    @Test
    fun callerVerifierChecksPackageSignatureAndMultipleSigners() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val pm = org.robolectric.Shadows.shadowOf(context.packageManager)

        // Wrong package for calling UID
        pm.setPackagesForUid(4242, "com.evil.other")
        assertFalse(LauncherCallerVerifier.isTrustedLauncher(context, callingUid = 4242))

        // Right package name, mismatched signature and no trusted cert hash
        val sigA = android.content.pm.Signature("01020304")
        val sigB = android.content.pm.Signature("aabbccdd")
        val selfInfo = context.packageManager.getPackageInfo(context.packageName, 0).apply {
            @Suppress("DEPRECATION")
            signatures = arrayOf(sigA)
        }
        pm.installPackage(selfInfo)
        pm.setPackagesForUid(4243, LauncherBridgeContract.LAUNCHER_PACKAGE)
        val wrongSigPkg = android.content.pm.PackageInfo().apply {
            packageName = LauncherBridgeContract.LAUNCHER_PACKAGE
            @Suppress("DEPRECATION")
            signatures = arrayOf(sigB)
        }
        pm.installPackage(wrongSigPkg)
        assertFalse(LauncherCallerVerifier.isTrustedLauncher(context, callingUid = 4243))

        // Right package name + matching signature via checkSignatures
        val matchingSigPkg = android.content.pm.PackageInfo().apply {
            packageName = LauncherBridgeContract.LAUNCHER_PACKAGE
            @Suppress("DEPRECATION")
            signatures = arrayOf(sigA)
        }
        pm.installPackage(matchingSigPkg)
        assertTrue(LauncherCallerVerifier.isTrustedLauncher(context, callingUid = 4243))

        // Pinned SHA-256 fallback helper rejects multiple signers and accepts matching single signer
        val certBytes = byteArrayOf(1, 2, 3, 4)
        val sha = java.security.MessageDigest.getInstance("SHA-256")
            .digest(certBytes)
            .joinToString("") { "%02x".format(it) }
        assertTrue(LauncherCallerVerifier.matchesTrustedSingleSigner(false, listOf(certBytes), setOf(sha)))
        assertFalse(LauncherCallerVerifier.matchesTrustedSingleSigner(true, listOf(certBytes), setOf(sha)))
        assertFalse(LauncherCallerVerifier.matchesTrustedSingleSigner(false, listOf(byteArrayOf(9)), setOf(sha)))
    }

    /** One certificate, written so that it can match at all. A slip in it would lock the real launcher out without a word. */
    @Test
    fun theOwnersLauncherCertificateIsPinnedAndNoOtherIs() {
        val pinned = LauncherCallerVerifier.LAUNCHER_CERTS_SHA256.single()
        assertTrue(pinned, pinned.matches(Regex("[0-9a-f]{64}")))
        assertTrue(pinned.startsWith("cb36350d") && pinned.endsWith("2083399c"))
        assertFalse(
            LauncherCallerVerifier.matchesTrustedSingleSigner(false, listOf(byteArrayOf(1, 2, 3, 4)), LauncherCallerVerifier.LAUNCHER_CERTS_SHA256),
        )
    }

    @Test
    fun bridgeServiceOnBindAndIpcMessagesEnforceAuthAndState() {
        val service = org.robolectric.Robolectric.buildService(LauncherBridgeService::class.java).create().get()
        assertEquals(null, service.onBind(android.content.Intent("com.evil.ACTION")))
        assertNotNull(service.onBind(android.content.Intent(LauncherBridgeContract.ACTION_BIND_BRIDGE)))

        val received = mutableListOf<android.os.Message>()
        val replyMessenger = android.os.Messenger(object : android.os.Handler(android.os.Looper.getMainLooper()) {
            override fun handleMessage(msg: android.os.Message) {
                received += android.os.Message.obtain(msg)
            }
        })

        // Untrusted caller is rejected on all messages.
        val untrustedHandler = LauncherBridgeService.createHandler(
            context = service,
            callerVerifier = { _, _ -> false },
            signalReader = { -50 to -80 },
        )
        LauncherBridgeState.setDriveLiftSmokeActive(true)
        untrustedHandler.handleMessage(
            android.os.Message.obtain(null, LauncherBridgeContract.MSG_SET_SMOKE_OWNER).apply {
                sendingUid = 1234
                data = android.os.Bundle().apply { putBoolean(LauncherBridgeContract.KEY_LAUNCHER_SMOKE_ACTIVE, true) }
            },
        )
        assertTrue("untrusted caller must not clear smoke flag", LauncherBridgeState.snapshot().driveLiftSmokeActive)
        untrustedHandler.handleMessage(
            android.os.Message.obtain(null, LauncherBridgeContract.MSG_REQUEST_SNAPSHOT).apply {
                sendingUid = 1234
                replyTo = replyMessenger
            },
        )
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(received.isEmpty())

        // Trusted caller: clears stale Wi-Fi/mobile dBm on disconnect, sets rim, and hands off smoke ownership.
        LauncherBridgeState.update { it.copy(wifiDbm = -55, mobileDbm = -90) }
        val trustedHandler = LauncherBridgeService.createHandler(
            context = service,
            callerVerifier = { _, _ -> true },
            signalReader = { null to null },
        )
        trustedHandler.handleMessage(
            android.os.Message.obtain(null, LauncherBridgeContract.MSG_REQUEST_SNAPSHOT).apply {
                sendingUid = 5678
                replyTo = replyMessenger
            },
        )
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(1, received.size)
        assertEquals(LauncherBridgeContract.MSG_SNAPSHOT_RESPONSE, received[0].what)
        val snapBundle = received[0].data
        assertFalse(snapBundle.containsKey(LauncherBridgeContract.KEY_WIFI_DBM))
        assertFalse(snapBundle.containsKey(LauncherBridgeContract.KEY_MOBILE_DBM))

        trustedHandler.handleMessage(
            android.os.Message.obtain(null, LauncherBridgeContract.MSG_SET_RIM_VISIBLE).apply {
                sendingUid = 5678
                data = android.os.Bundle().apply { putBoolean(LauncherBridgeContract.KEY_RIM_VISIBLE, false) }
            },
        )
        assertFalse(LauncherBridgeState.snapshot().rimVisible)

        // KEY_LAUNCHER_SMOKE_ACTIVE = false keeps DriveLift smoke active; true clears it.
        trustedHandler.handleMessage(
            android.os.Message.obtain(null, LauncherBridgeContract.MSG_SET_SMOKE_OWNER).apply {
                sendingUid = 5678
                data = android.os.Bundle().apply { putBoolean(LauncherBridgeContract.KEY_LAUNCHER_SMOKE_ACTIVE, false) }
            },
        )
        assertTrue(LauncherBridgeState.snapshot().driveLiftSmokeActive)

        trustedHandler.handleMessage(
            android.os.Message.obtain(null, LauncherBridgeContract.MSG_SET_SMOKE_OWNER).apply {
                sendingUid = 5678
                data = android.os.Bundle().apply { putBoolean(LauncherBridgeContract.KEY_LAUNCHER_SMOKE_ACTIVE, true) }
            },
        )
        assertFalse(LauncherBridgeState.snapshot().driveLiftSmokeActive)
    }
}
