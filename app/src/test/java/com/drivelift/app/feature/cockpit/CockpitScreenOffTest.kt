package com.drivelift.app.feature.cockpit

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.drivelift.app.feature.cockpit.overlay.islandView
import com.drivelift.app.feature.cockpit.ui.whileOn
import com.drivelift.app.feature.edgelight.EdgeLightController
import com.drivelift.app.feature.edgelight.EdgeLightPrefs
import java.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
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
    fun batteryNewsWaitsForTheScreenAndIsReadAfreshThen() {
        val scope = TestScope(StandardTestDispatcher())
        var screenOn = true
        var readings = 0
        var drawn = 0
        val monitor = CockpitTelemetryMonitor(
            context = app,
            scope = scope,
            isScreenInteractive = { screenOn },
            snapshotReader = { readings++; TelemetryHudSnapshot(isLoadingInitial = false) },
            widgetPusher = { drawn++ },
            fullWidgetPusher = { drawn++ },
            trafficReader = { 1L to 1L },
            networkReader = { IdleNetworkKind.WIFI to null },
            elapsedClock = { scope.testScheduler.currentTime + 1_000L },
        )
        monitor.setWidgetBound(true)
        try {
            scope.runCurrent()
            screenOn = false
            monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_OFF))
            monitor.onBatteryOrScreenEvent(battery())
            val readBefore = readings
            val drawnBefore = drawn
            repeat(100) { monitor.onBatteryOrScreenEvent(battery(millivolts = 3_900 - it)) }
            scope.runCurrent()
            assertEquals("no reading", readBefore, readings)
            assertEquals("no drawing", drawnBefore, drawn)
            screenOn = true
            monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_ON))
            scope.runCurrent()
            assertTrue("everything is read again", readings > readBefore)
            assertTrue("and drawn", drawn > drawnBefore)
        } finally {
            monitor.setWidgetBound(false)
        }
    }

    // The hidden island: fewer frames, and nothing late

    private fun frame() = shadowOf(Looper.getMainLooper()).idleFor(ShadowChoreographer.getFrameDelay())

    /**
     * Shows [content] the way the island's window does, on a screen that [screenOn] switches. From the moment the
     * window is there, frames come with the clock. Otherwise Robolectric moves the clock for each frame, and a
     * loop never ends. The window itself only opens while frames come by themselves.
     */
    private fun onIsland(screenOn: MutableStateFlow<Boolean>, content: @Composable () -> Unit, block: () -> Unit) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            ShadowChoreographer.setPaused(true)
            ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
            scenario.onActivity { activity ->
                activity.setContentView(islandView(activity, activity, screenOn).apply { setContent(content) })
            }
            repeat(10) { frame() }
            block()
        }
    }

    @Test
    fun aHiddenIslandTakesFourFramesASecondAndEveryOneWhenItIsSeen() {
        val screenOn = MutableStateFlow(true)
        var frames = 0
        fun framesInASecond(): Int {
            val before = frames
            repeat(60) { frame() }
            return frames - before
        }
        onIsland(screenOn, { LaunchedEffect(Unit) { while (true) withFrameNanos { frames++ } } }) {
            val lit = framesInASecond()
            assertTrue("$lit frames on a lit screen", lit >= 55)
            screenOn.value = false
            val dark = framesInASecond()
            assertTrue("$dark frames in the dark", dark in 2..6)
            screenOn.value = true
            val again = framesInASecond()
            assertTrue("$again frames once it is lit again", again >= 55)
        }
    }

    /** What the owner sees first is what is true then: no frame of what was there before the screen went off. */
    @Test
    fun theFirstFrameAfterWakingShowsWhatIsTrueNow() {
        val screenOn = MutableStateFlow(true)
        val news = MutableStateFlow("song")
        var shown = ""
        var place = 0f
        onIsland(
            screenOn,
            {
                val now by news.collectAsStateWithLifecycle()
                val x by animateFloatAsState(if (now == "song") 0f else 100f, tween(400), label = "island")
                // Read here and not only below: what a side effect alone reads never draws anything again.
                val here = x
                SideEffect {
                    shown = now
                    place = here
                }
            },
        ) {
            screenOn.value = false
            frame()
            news.value = "charger"
            repeat(90) { frame() }
            assertEquals("it follows in the dark", "charger", shown)
            assertEquals("and its movement is over before it can be seen", 100f, place, 0.01f)
            news.value = "call"
            screenOn.value = true
            repeat(3) { frame() }
            assertEquals("the newest is there within 50 ms", "call", shown)
        }
    }

    @Test
    fun aClockIsRightTheMomentTheScreenComesOn() {
        val screenOn = MutableStateFlow(true)
        val scope = TestScope(StandardTestDispatcher())
        var steps = 0
        val clock = scope.launch { screenOn.whileOn(1_000L) { steps++ } }
        scope.runCurrent()
        assertEquals("the first one at once", 1, steps)
        scope.advanceTimeBy(3_001L)
        assertEquals(4, steps)
        screenOn.value = false
        scope.advanceTimeBy(60_000L)
        assertEquals("nothing in the dark", 4, steps)
        screenOn.value = true
        scope.runCurrent()
        assertEquals("and no second of waiting", 5, steps)
        clock.cancel()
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
}
