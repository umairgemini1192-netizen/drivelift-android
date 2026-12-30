package com.drivelift.app.feature.cockpit

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.util.SizeF
import android.view.accessibility.AccessibilityEvent
import android.widget.RemoteViews
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.Graph
import com.drivelift.app.R
import com.drivelift.app.feature.cockpit.hardware.CockpitTelemetryMonitor
import com.drivelift.app.feature.cockpit.hardware.HomeCover
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkKind
import com.drivelift.app.feature.cockpit.hardware.TelemetryHudSnapshot
import com.drivelift.app.feature.cockpit.overlay.CockpitAccessibilityService
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidget
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidgetReceiver
import com.drivelift.app.feature.cockpit.widget.CockpitHudBitmapRenderer
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetActionReceiver
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetActions
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetExtras
import com.drivelift.app.feature.cockpit.widget.WidgetSizeVariant
import com.drivelift.app.ui.MainActivity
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/**
 * "My mobile is getting hot." (The owner, 29 December 2026; Android showed 19% of the battery for DriveLift, of
 * which 3 minutes were on screen.) The widget was drawn again in full every few seconds behind other apps.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CockpitWidgetRestsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    /** A phone whose RAM figure and network speed never stand still, as on the owner's Pixel, or both do ([still]). */
    private inner class Phone(still: Boolean) {
        val scope = TestScope(StandardTestDispatcher())
        var screenOn = true
        var readings = 0
        var widgets = 0
        val monitor = CockpitTelemetryMonitor(
            context = app,
            scope = scope,
            isScreenInteractive = { screenOn },
            snapshotReader = {
                readings++
                TelemetryHudSnapshot(
                    ram = CockpitHudBitmapRenderer.formatRamHudMetric((if (still) 32L else readings % 64 + 1L) shl 27, 12L shl 30),
                    isLoadingInitial = false,
                )
            },
            widgetPusher = { widgets++ },
            fullWidgetPusher = { widgets++ },
            trafficReader = { if (still) 1L to 1L else scope.testScheduler.currentTime.let { it * it to it * it * 2L } },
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

    private fun onPhone(still: Boolean = false, test: Phone.() -> Unit) = Phone(still).run { try { test() } finally { end() } }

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

    /** No figure moves here, so the switch alone has to bring the widget up to date. */
    @Test
    fun whatWasSwitchedBehindAnotherAppIsDrawnInFullWhenHomeIsBack() = onPhone(still = true) {
        monitor.setHomeCovered(true)
        monitor.notifyDiscreteEvent(reason = "torch", fullRefresh = true)
        assertEquals(0, widgetsIn(1_000L))
        monitor.setHomeCovered(false)
        assertEquals(1, widgetsIn(0L))
        assertTrue(monitor.lastPushWasFullRefresh)
        assertEquals("once is enough", 0, widgetsIn(60_000L))
    }

    @Test
    fun aSwitchIsDrawnWithinAMinuteEvenIfAndroidNeverSaysHomeIsBack() = onPhone(still = true) {
        monitor.setHomeCovered(true)
        monitor.notifyDiscreteEvent(reason = "torch", fullRefresh = true)
        assertEquals(1, widgetsIn(63_000L))
        assertTrue(monitor.lastPushWasFullRefresh)
    }

    /** Home may come into view at any moment, so a new song is drawn before that. The same song is drawn once. */
    @Test
    fun aSongIsDrawnOnceAndAgainOnlyWhenTheRowSaysSomethingElse() {
        val row = CockpitWidgetExtras.MediaRow()
        val song = CockpitWidgetExtras.WidgetMedia("Song", "Singer", playing = true)
        assertTrue("nothing is drawn yet", row.differsFrom(null))
        row.draws(song)
        repeat(20) { assertFalse("the player said it again", row.differsFrom(song.copy())) }
        assertTrue("paused", row.differsFrom(song.copy(playing = false)))
        assertTrue("the next one", row.differsFrom(song.copy(title = "Another")))
        assertTrue("the music is over", row.differsFrom(null))
        row.draws(null)
        assertFalse(row.differsFrom(null))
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

    /** What Android tells the service, all the way to whether the widget rests. */
    @Test
    fun onlyTheScreenOfAnAppCoversHome() {
        val graph = Graph.get(app)
        val monitor = graph.cockpit.telemetryMonitor
        graph.appLock.homeAppsLoader = { setOf(LAUNCHER) }
        graph.appLock.refreshLaunchers()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(CHAT, "$CHAT.Main"))
        Settings.Secure.putString(app.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, "com.example.keyboard/.Latin")
        val service = Robolectric.buildService(CockpitAccessibilityService::class.java).get()
        fun after(packageName: String?, className: String?): Boolean {
            service.onAccessibilityEvent(
                AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
                    this.packageName = packageName
                    this.className = className
                },
            )
            return monitor.isHomeCovered
        }
        val nothingNew = listOf(
            CHAT to "android.widget.FrameLayout",
            CHAT to null,
            null to null,
            "com.android.systemui" to "$CHAT.Main",
            "com.example.keyboard" to "android.inputmethodservice.SoftInputWindow",
            app.packageName to "androidx.compose.ui.platform.ComposeView",
        )
        try {
            for ((packageName, className) in nothingNew) {
                assertFalse("$packageName $className over Home", after(packageName, className))
            }
            assertTrue("a chat", after(CHAT, "$CHAT.Main"))
            for ((packageName, className) in nothingNew) {
                assertTrue("$packageName $className over the chat", after(packageName, className))
            }
            assertFalse("Home", after(LAUNCHER, "$LAUNCHER.Home"))
            assertTrue("DriveLift itself", after(app.packageName, MainActivity::class.java.name))
            CockpitWidgetActionReceiver().onReceive(app, Intent(CockpitWidgetActions.ACTION_PINNED_NEXT))
            assertFalse("a tap on the widget says that Home is in front", monitor.isHomeCovered)
        } finally {
            monitor.setHomeCovered(false)
        }
    }

    @Test
    fun theKeyboardIsReadFromAndroidsSetting() {
        assertEquals("com.example.keyboard", HomeCover.keyboardPackage("com.example.keyboard/.Latin"))
        assertEquals(null, HomeCover.keyboardPackage(""))
        assertEquals(null, HomeCover.keyboardPackage(null))
    }

    /** The layout Android itself takes out of [views] for a widget of this size. */
    private fun layoutAt(views: RemoteViews, width: Float, height: Float): Int =
        ReflectionHelpers.callInstanceMethod<RemoteViews>(
            views,
            "getRemoteViewsToApply",
            ClassParameter.from(Context::class.java, app),
            ClassParameter.from(SizeF::class.java, SizeF(width, height)),
        ).layoutId

    @Test
    fun theSizesLeftOutAreNeverTheOneAndroidShows() {
        fun views(variants: Set<WidgetSizeVariant>) =
            CockpitGlanceWidget.forSizes(variants) { RemoteViews(app.packageName, it.layoutResId) }
        val all = views(WidgetSizeVariant.entries.toSet())
        assertEquals("no size known", WidgetSizeVariant.entries.toSet(), CockpitGlanceWidget.variantsShownAt(emptyList()))
        for (width in 100..460 step 12) for (height in 60..620 step 10) {
            val drawn = CockpitGlanceWidget.variantsShownAt(listOf(width.toFloat() to height.toFloat()))
            assertTrue("$width x $height draws $drawn", drawn.size <= 3)
            val some = views(drawn)
            for (offBy in listOf(-20f, -1f, 0f, 1f, 20f)) {
                assertEquals(
                    "$width x $height, off by $offBy",
                    layoutAt(all, width + offBy, height + offBy),
                    layoutAt(some, width + offBy, height + offBy),
                )
            }
        }
    }

    @Test
    fun aPlacedWidgetIsDrawnOnlyInTheSizesItsLauncherShows() {
        val manager = AppWidgetManager.getInstance(app)
        val id = shadowOf(manager).createWidget(CockpitGlanceWidgetReceiver::class.java, R.layout.cockpit_widget_master)
        fun small() = layoutAt(CockpitGlanceWidget.buildFullRemoteViews(app, id), 200f, 120f)
        assertEquals(WidgetSizeVariant.COMPACT.layoutResId, small())
        manager.updateAppWidgetOptions(
            id,
            Bundle().apply { putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(300f, 240f))) },
        )
        assertEquals("only the size it has", WidgetSizeVariant.NORMAL.layoutResId, small())
    }

    private companion object {
        const val LAUNCHER = "com.drivelift.launcher"
        const val CHAT = "com.example.chat"
    }
}
