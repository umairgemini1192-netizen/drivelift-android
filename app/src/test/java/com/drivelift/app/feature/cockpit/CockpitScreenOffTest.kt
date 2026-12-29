package com.drivelift.app.feature.cockpit

import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.Graph
import com.drivelift.app.feature.cockpit.activities.CallState
import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.feature.cockpit.alerts.CockpitSystemAlert
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.CockpitTelemetryMonitor
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkKind
import com.drivelift.app.feature.cockpit.hardware.ScreenOffNetwork
import com.drivelift.app.feature.cockpit.hardware.ScreenOffRest
import com.drivelift.app.feature.cockpit.hardware.TelemetryHudSnapshot
import com.drivelift.app.feature.cockpit.notifications.CockpitMediaIsland
import com.drivelift.app.feature.cockpit.overlay.CockpitOverlayService
import com.drivelift.app.feature.cockpit.overlay.CockpitOverlayWindowController
import com.drivelift.app.feature.cockpit.overlay.IslandRest
import com.drivelift.app.feature.edgelight.EdgeLightController
import com.drivelift.app.feature.edgelight.EdgeLightPrefs
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer

/**
 * DriveLift with the screen off (the owner's battery screen, 29 December 2026: 24 minutes of screen in 109, and
 * DriveLift the top app). What nobody can see rests; what has to reach the owner does not.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CockpitScreenOffTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    /** Frames come with the clock. Otherwise Robolectric moves the clock for each frame, and a loop never ends. */
    @Before
    fun framesComeWithTheClock() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    private fun battery(
        percent: Int = 64,
        tenths: Int = 290,
        millivolts: Int = 3_900,
        status: Int = BatteryManager.BATTERY_STATUS_DISCHARGING,
        plugged: Int = 0,
    ) = Intent(Intent.ACTION_BATTERY_CHANGED)
        .putExtra(BatteryManager.EXTRA_LEVEL, percent)
        .putExtra(BatteryManager.EXTRA_SCALE, 100)
        .putExtra(BatteryManager.EXTRA_STATUS, status)
        .putExtra(BatteryManager.EXTRA_PLUGGED, plugged)
        .putExtra(BatteryManager.EXTRA_TEMPERATURE, tenths)
        .putExtra(BatteryManager.EXTRA_VOLTAGE, millivolts)

    // What rests

    @Test
    fun aVoltageThatFlickersIsNotReadOnADarkScreen() {
        val rest = ScreenOffRest()
        assertTrue("the first one", rest.worthReading(battery(), screenOn = false))
        repeat(200) { assertFalse(rest.worthReading(battery(millivolts = 3_900 - it, tenths = 290 + it % 10), screenOn = false)) }
        assertTrue("on a lit screen each one counts", rest.worthReading(battery(), screenOn = true))
    }

    @Test
    fun whatTheRecordAndTheAlertsAreAboutIsAlwaysRead() {
        fun afterQuiet(next: Intent) = ScreenOffRest().run {
            worthReading(battery(), screenOn = false)
            worthReading(next, screenOn = false)
        }
        assertTrue("a percent", afterQuiet(battery(percent = 63)))
        assertTrue("a degree", afterQuiet(battery(tenths = 300)))
        assertTrue("the status", afterQuiet(battery(status = BatteryManager.BATTERY_STATUS_NOT_CHARGING)))
        assertTrue("the charger in", afterQuiet(Intent(Intent.ACTION_POWER_CONNECTED)))
        assertTrue("the charger out", afterQuiet(Intent(Intent.ACTION_POWER_DISCONNECTED)))
        val charging = battery(status = BatteryManager.BATTERY_STATUS_CHARGING, plugged = BatteryManager.BATTERY_PLUGGED_AC)
        val hot = battery(tenths = ScreenOffRest.HOT_TENTHS_C)
        for (always in listOf(charging, hot)) {
            val rest = ScreenOffRest()
            repeat(5) { assertTrue(rest.worthReading(always, screenOn = false)) }
        }
    }

    @Test
    fun aNetworkIsHeardOnceOnADarkScreenAndASecondOneToo() {
        val rest = ScreenOffNetwork<String>()
        assertTrue(rest.worthReading("wifi", screenOn = true))
        repeat(50) { assertFalse(rest.worthReading("wifi", screenOn = false)) }
        assertTrue("mobile data took over", rest.worthReading("mobile", screenOn = false))
        rest.lost()
        assertTrue("and came back", rest.worthReading("mobile", screenOn = false))
        assertTrue(rest.worthReading("mobile", screenOn = true))
    }

    @Test
    fun batteryNewsAndNewSongsWaitForTheScreenAndAreDrawnOnce() {
        val scope = TestScope(StandardTestDispatcher())
        var screenOn = true
        var readings = 0
        var full = 0
        val monitor = CockpitTelemetryMonitor(
            context = app,
            scope = scope,
            isScreenInteractive = { screenOn },
            snapshotReader = { readings++; TelemetryHudSnapshot(isLoadingInitial = false) },
            widgetPusher = {},
            fullWidgetPusher = { full++ },
            trafficReader = { 1L to 1L },
            networkReader = { IdleNetworkKind.WIFI to null },
            elapsedClock = { scope.testScheduler.currentTime + 1_000L },
        )
        monitor.setWidgetBound(true)
        try {
            scope.runCurrent()
            assertFalse("on a lit Home a song is drawn at once", monitor.waitsForHome())
            screenOn = false
            monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_OFF))
            monitor.onBatteryOrScreenEvent(battery())
            val before = readings
            val drawn = full
            repeat(100) {
                monitor.onBatteryOrScreenEvent(battery(millivolts = 3_900 - it))
                assertTrue("a song nobody sees", monitor.waitsForHome())
            }
            scope.runCurrent()
            assertEquals("no reading", before, readings)
            assertEquals("no drawing", drawn, full)
            screenOn = true
            monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_ON))
            scope.runCurrent()
            assertTrue("everything is read again", readings > before)
            assertEquals("a hundred songs, one drawing", drawn + 1, full)
        } finally {
            monitor.setWidgetBound(false)
        }
    }

    @Test
    fun theHiddenIslandGetsNoFramesAndGoesOnWhenItIsSeen() {
        val rest = IslandRest().apply { follow(screenOn = true) }
        var frames = 0
        var started = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContentView(
                    ComposeView(activity).apply {
                        setViewTreeLifecycleOwner(rest)
                        setContent {
                            LaunchedEffect(Unit) { while (true) withFrameNanos { frames++ } }
                            LifecycleStartEffect(Unit) {
                                started++
                                onStopOrDispose { started-- }
                            }
                            Box {}
                        }
                    },
                )
            }
            fun framesInASecond(): Int {
                val before = frames
                repeat(60) { shadowOf(Looper.getMainLooper()).idleFor(ShadowChoreographer.getFrameDelay()) }
                return frames - before
            }
            assertTrue("a loop runs while the screen is on", framesInASecond() > 10)
            assertEquals(1, started)
            rest.follow(screenOn = false)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("and rests in the dark", 0, framesInASecond())
            assertEquals("so does the speed from the map", 0, started)
            rest.follow(screenOn = true)
            assertTrue("and goes on", framesInASecond() > 10)
            assertEquals(1, started)
        }
    }

    @Test
    fun theIslandsWindowFollowsTheScreen() {
        val cockpit = Graph.get(app).cockpit
        val master = cockpit.prefsRepo.isMasterEnabledMirrored()
        cockpit.prefsRepo.setMasterEnabledAsync(true)
        val service = Robolectric.buildService(CockpitOverlayService::class.java).create().get()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val window = CockpitOverlayWindowController(service, service, service, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        fun screen(action: String): Lifecycle.State? {
            cockpit.telemetryMonitor.onBatteryOrScreenEvent(Intent(action))
            shadowOf(Looper.getMainLooper()).idle()
            return window.islandState
        }
        try {
            screen(Intent.ACTION_SCREEN_ON)
            window.attachIfNeeded(scope)
            assertEquals(Lifecycle.State.RESUMED, screen(Intent.ACTION_SCREEN_ON))
            assertEquals(Lifecycle.State.CREATED, screen(Intent.ACTION_SCREEN_OFF))
            assertTrue("it is only resting", window.isAttached)
            assertEquals(Lifecycle.State.RESUMED, screen(Intent.ACTION_USER_PRESENT))
        } finally {
            window.detach()
            scope.cancel()
            cockpit.telemetryMonitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_ON))
            cockpit.prefsRepo.setMasterEnabledAsync(master)
        }
        assertEquals("nothing is left of it", null, window.islandState)
    }

    // What still reaches the owner

    /** Android's own broadcasts, through the real receiver, to the alert the island and the LED act on. */
    @Test
    fun chargerFullLowAndTransferAlertsComeWithTheScreenOff() {
        val cockpit = Graph.get(app).cockpit
        val alerts = cockpit.systemAlertsMonitor
        cockpit.telemetryMonitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_OFF))
        alerts.start()
        fun alertAfter(intent: Intent): CockpitSystemAlert? {
            while (alerts.activeAlert.value != null) alerts.dismissCurrent()
            app.sendBroadcast(intent)
            shadowOf(Looper.getMainLooper()).idle()
            return alerts.activeAlert.value
        }
        val ac = BatteryManager.BATTERY_PLUGGED_AC
        try {
            assertEquals("an ordinary reading is no alert", null, alertAfter(battery(percent = 64)))
            assertTrue("charger in", alertAfter(Intent(Intent.ACTION_POWER_CONNECTED)) is CockpitSystemAlert.BatteryCharging)
            assertTrue(
                "full",
                alertAfter(battery(100, status = BatteryManager.BATTERY_STATUS_FULL, plugged = ac)) is CockpitSystemAlert.BatteryFull,
            )
            assertTrue("charger out", alertAfter(battery(percent = 99)) is CockpitSystemAlert.BatteryUnplugged)
            assertTrue("low", alertAfter(battery(percent = 10)) is CockpitSystemAlert.BatteryLow)
            while (alerts.activeAlert.value != null) alerts.dismissCurrent()
            alerts.emitTransfer("holiday.mp4", 100, isCompleted = true)
            assertTrue("a finished transfer", alerts.activeAlert.value is CockpitSystemAlert.DriveLiftTransfer)
        } finally {
            alerts.stop()
            cockpit.telemetryMonitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_ON))
        }
    }

    /** A ringing call lights the phone up if the owner asked for that, and is on the island the moment it is lit. */
    @Test
    fun aCallComesThroughWithTheScreenOff() {
        app.getSharedPreferences(EdgeLightPrefs.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val prefs = EdgeLightPrefs(app).apply {
            setMasterEnabled(true)
            setForCalls(true)
            setWakeForAlerts(true)
        }
        var woken = 0
        val light = EdgeLightController(
            context = app,
            prefs = prefs,
            batteryDetailsFlow = MutableStateFlow(BatteryDetails.Unknown),
            editorExportFlow = MutableStateFlow(null),
            clockMs = { 9_000L },
            wakeScreen = { woken++; true },
        )
        light.onScreenInteractiveChanged(false, 9_000L)
        light.onIncomingCall("ring", "Sara", dndQuiet = false, nowMs = 9_000L)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, woken)

        val cockpit = Graph.get(app).cockpit
        cockpit.telemetryMonitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_OFF))
        val call = CockpitLiveActivity.CallActivity("ring", "Sara", "Phone", false, CallState.INCOMING, 9_000L, "com.example.phone")
        try {
            cockpit.coordinator.upsertActivity(call)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(cockpit.coordinator.slotState.value.visibleQueue.any { it.id == "ring" })
        } finally {
            cockpit.coordinator.removeActivity("ring")
            cockpit.telemetryMonitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_ON))
        }
    }

    @Test
    fun aSongThatStopsInTheDarkIsGoneWhenTheScreenComesOn() {
        val coordinator = Graph.get(app).cockpit.coordinator
        val audio = shadowOf(app.getSystemService(AudioManager::class.java))
        fun song() = coordinator.slotState.value.visibleQueue.any { it.id == CockpitLiveActivity.ID_MEDIA }
        fun settle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        try {
            CockpitMediaIsland.onScreenOff()
            coordinator.upsertActivity(
                CockpitLiveActivity.MediaActivity(
                    id = CockpitLiveActivity.ID_MEDIA,
                    title = "Song",
                    artist = "",
                    packageName = "com.example.music",
                    art = null,
                    isPlaying = true,
                    updatedAtMs = 1L,
                ),
            )
            audio.setIsMusicActive(true)
            CockpitMediaIsland.refresh(app)
            settle()
            assertTrue("it plays on, and nothing is read", song())
            audio.setIsMusicActive(false)
            CockpitMediaIsland.refresh(app)
            settle()
            assertFalse("it stopped", song())
        } finally {
            CockpitMediaIsland.onScreenOn(app)
        }
    }
}
