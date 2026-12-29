package com.drivelift.app.feature.cockpit

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.hardware.CockpitTelemetryMonitor
import com.drivelift.app.feature.cockpit.hardware.HomeCover
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkKind
import com.drivelift.app.feature.cockpit.hardware.TelemetryHudSnapshot
import com.drivelift.app.feature.cockpit.widget.CockpitHudBitmapRenderer
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import org.robolectric.annotation.Config

/**
 * "My mobile is getting hot." (The owner, 29 December 2026; Android showed 19% of the battery for DriveLift, of
 * which 3 minutes were on screen.) The widget was drawn again in full every few seconds behind other apps.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CockpitWidgetRestsTest {
    /** A phone whose RAM figure and network speed never stand still, as on the owner's Pixel. */
    private inner class Phone {
        val scope = TestScope(StandardTestDispatcher())
        var screenOn = true
        var readings = 0
        var widgets = 0
        val monitor = CockpitTelemetryMonitor(
            context = ApplicationProvider.getApplicationContext<Context>(),
            scope = scope,
            isScreenInteractive = { screenOn },
            snapshotReader = {
                readings++
                TelemetryHudSnapshot(
                    ram = CockpitHudBitmapRenderer.formatRamHudMetric((readings % 64 + 1L) shl 27, 12L shl 30),
                    isLoadingInitial = false,
                )
            },
            widgetPusher = { widgets++ },
            fullWidgetPusher = { widgets++ },
            trafficReader = { scope.testScheduler.currentTime.let { it * it to it * it * 2L } },
            networkReader = { IdleNetworkKind.WIFI to null },
            elapsedClock = { scope.testScheduler.currentTime + 1_000L },
        )

        init {
            monitor.setWidgetBound(true)
            scope.runCurrent()
        }

        fun widgetsIn(ms: Long): Int {
            val before = widgets
            scope.advanceTimeBy(ms)
            scope.runCurrent()
            return widgets - before
        }

        fun end() = monitor.setWidgetBound(false)
    }

    private fun onPhone(test: Phone.() -> Unit) = Phone().run { try { test() } finally { end() } }

    @Test
    fun whileHomeIsSeenTheWidgetFollowsTheFigures() = onPhone {
        assertTrue("a figure every 3 seconds", widgetsIn(60_000L) >= 19)
    }

    @Test
    fun behindAnotherAppTheWidgetRests() = onPhone {
        monitor.setHomeCovered(true)
        val drawn = widgetsIn(10L * 60_000L)
        assertTrue("$drawn in ten minutes, and one a minute is the most", drawn in 9..10)
    }

    @Test
    fun theReadingsForTheIslandAndTheCockpitScreenGoOnBehindAnotherApp() = onPhone {
        monitor.setHomeCovered(true)
        val before = readings
        widgetsIn(60_000L)
        assertTrue(readings - before in 19..21)
    }

    @Test
    fun theWidgetIsFreshTheMomentHomeIsBack() = onPhone {
        monitor.setHomeCovered(true)
        widgetsIn(30_000L)
        monitor.setHomeCovered(false)
        assertEquals("nothing is waited for", 1, widgetsIn(0L))
        assertTrue("and it goes on from there", widgetsIn(60_000L) >= 19)
    }

    @Test
    fun whatWasSwitchedBehindAnotherAppIsDrawnInFullWhenHomeIsBack() = onPhone {
        monitor.setHomeCovered(true)
        monitor.notifyDiscreteEvent(reason = "torch", fullRefresh = true)
        assertEquals(0, widgetsIn(1_000L))
        monitor.setHomeCovered(false)
        assertEquals(1, widgetsIn(0L))
        assertTrue(monitor.lastPushWasFullRefresh)
    }

    @Test
    fun aNewSpeedAloneReadsNothingElseAgain() = onPhone {
        val before = readings
        widgetsIn(60_000L)
        assertTrue("${readings - before} readings in a minute", readings - before <= 21)
    }

    @Test
    fun withTheScreenOffNothingIsReadOrDrawn() = onPhone {
        screenOn = false
        monitor.onBatteryOrScreenEvent(Intent(Intent.ACTION_SCREEN_OFF))
        val before = readings
        assertEquals(0, widgetsIn(60L * 60_000L))
        assertEquals(before, readings)
        monitor.setHomeCovered(true)
        monitor.setHomeCovered(false)
        assertEquals("Home coming back on a dark screen draws nothing either", 0, widgetsIn(60_000L))
    }

    @Test
    fun onlyAnotherAppCoversHome() {
        fun after(before: Boolean, packageName: String?) =
            HomeCover.after(before, packageName, "com.drivelift.app", "com.example.keyboard") { it == "com.drivelift.launcher" }
        assertTrue(after(false, "com.whatsapp"))
        assertFalse(after(true, "com.drivelift.launcher"))
        for (nothingNew in listOf(null, "", "android", "com.android.systemui", "com.example.keyboard", "com.drivelift.app")) {
            assertFalse("$nothingNew", after(false, nothingNew))
            assertTrue("$nothingNew", after(true, nothingNew))
        }
        assertEquals("com.example.keyboard", HomeCover.keyboardPackage("com.example.keyboard/.Latin"))
        assertEquals(null, HomeCover.keyboardPackage(""))
        assertEquals(null, HomeCover.keyboardPackage(null))
    }
}
