package com.drivelift.app.feature.cockpit

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.widget.RemoteViews
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.Graph
import com.drivelift.app.R
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import com.drivelift.app.feature.cockpit.hardware.TelemetryHudSnapshot
import com.drivelift.app.feature.cockpit.widget.BatteryHudMetric
import com.drivelift.app.feature.cockpit.widget.CockpitBootReceiver
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidget
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidgetReceiver
import com.drivelift.app.feature.cockpit.widget.CockpitHudBitmapRenderer
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetActionReceiver
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetActions
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetModel
import com.drivelift.app.ui.Tokens
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Widget buttons reach only a non-exported receiver through explicit, immutable intents; the
 * exported provider ignores spoofed button broadcasts; an app update redraws the widget; and a full
 * responsive update stays inside the bitmap budget.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CockpitWidgetHardeningTest {

    private val app: DriveLiftApp get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun tearDown() {
        Graph.get(app).cockpit.pinnedAppsRepo.seedForTest(null)
        Graph.get(app).cockpit.telemetryMonitor.setWidgetBound(false)
    }

    @Test
    fun buttonReceiverIsNotExportedAndBootReceiverAlsoHandlesAppUpdates() {
        val pm = app.packageManager
        val actionInfo = pm.getReceiverInfo(ComponentName(app, CockpitWidgetActionReceiver::class.java), 0)
        assertFalse("Widget button receiver must not be exported", actionInfo.exported)

        val updateReceivers = pm.queryBroadcastReceivers(
            Intent(Intent.ACTION_MY_PACKAGE_REPLACED).setPackage(app.packageName),
            PackageManager.MATCH_ALL,
        )
        assertTrue(
            "CockpitBootReceiver must refresh the widget after an app update",
            updateReceivers.any { it.activityInfo.name == CockpitBootReceiver::class.java.name },
        )
    }

    @Test
    fun buttonPendingIntentsAreExplicitImmutableAndTargetTheButtonReceiver() {
        val pi = CockpitWidgetActions.createBroadcastPendingIntent(
            context = app,
            appWidgetId = 5,
            slot = CockpitWidgetActions.SLOT_TORCH,
            action = CockpitWidgetActions.ACTION_TOGGLE_TORCH,
        )
        val shadow = shadowOf(pi)
        assertTrue(shadow.isBroadcastIntent)
        assertTrue("PendingIntent must be immutable", (shadow.flags and PendingIntent.FLAG_IMMUTABLE) != 0)
        val saved = shadow.savedIntent
        assertEquals(CockpitWidgetActionReceiver::class.java.name, saved.component?.className)
        assertEquals(app.packageName, saved.`package`)
        assertEquals(CockpitWidgetActions.ACTION_TOGGLE_TORCH, saved.action)
    }

    @Test
    fun exportedProviderIgnoresSpoofedButtonBroadcasts() {
        val cockpit = Graph.get(app).cockpit
        val icon = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val apps = (0 until CockpitWidgetModel.PINNED_PER_PAGE * 2).map { i ->
            PinnedAppInfo(packageName = "com.example.app$i", label = "App $i", iconBitmap = icon)
        }
        cockpit.pinnedAppsRepo.seedForTest(apps)
        val originalPrefs = cockpit.prefsRepo.state.value
        cockpit.prefsRepo.seedForTest(originalPrefs.copy(pinnedPackages = apps.map { it.packageName }))
        try {
            val manager = AppWidgetManager.getInstance(app)
            val widgetId = shadowOf(manager).createWidget(CockpitGlanceWidgetReceiver::class.java, R.layout.cockpit_widget_master)
            CockpitGlanceWidget.savePage(app, widgetId, 0)
            fun next(target: Class<*>?) = (if (target == null) Intent() else Intent(app, target))
                .setAction(CockpitWidgetActions.ACTION_PINNED_NEXT)
                .putExtra(CockpitWidgetActions.EXTRA_APP_WIDGET_ID, widgetId)

            // Another app broadcasting a button action at the exported provider changes nothing.
            CockpitGlanceWidgetReceiver().onReceive(app, next(CockpitGlanceWidgetReceiver::class.java))
            assertEquals(0, CockpitGlanceWidget.readSavedPage(app, widgetId))

            // The real button path, through the non-exported receiver, still pages the dock.
            CockpitWidgetActionReceiver().onReceive(app, next(CockpitWidgetActionReceiver::class.java))
            assertEquals(1, CockpitGlanceWidget.readSavedPage(app, widgetId))

            // Unknown actions are ignored without throwing.
            CockpitWidgetActionReceiver().onReceive(app, Intent("com.example.UNKNOWN"))
            assertEquals(1, CockpitGlanceWidget.readSavedPage(app, widgetId))
            CockpitGlanceWidget.clearWidgetState(app, widgetId)
        } finally {
            cockpit.prefsRepo.seedForTest(originalPrefs)
        }
    }

    @Test
    fun worstCaseResponsiveUpdateStaysInsideTheBitmapBudget() {
        assertEquals(65_536, CockpitHudBitmapRenderer.MAX_GAUGE_BITMAP_BYTES)
        val worst = CockpitGlanceWidget.worstCaseUpdateBitmapBytes()
        assertTrue(
            "Worst-case widget update carries $worst bitmap bytes, over ${Tokens.Cockpit.WIDGET_UPDATE_MAX_BYTES}",
            worst <= Tokens.Cockpit.WIDGET_UPDATE_MAX_BYTES,
        )
    }

    @Test
    fun measuredFullUpdateWithAFullDockStaysInsideTheBitmapBudget() {
        val cockpit = Graph.get(app).cockpit
        val icon = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        cockpit.pinnedAppsRepo.seedForTest(
            (0 until CockpitWidgetModel.PINNED_PER_PAGE).map { i ->
                PinnedAppInfo(packageName = "com.example.app$i", label = "App $i", iconBitmap = icon)
            },
        )
        val manager = AppWidgetManager.getInstance(app)
        val widgetId = shadowOf(manager).createWidget(CockpitGlanceWidgetReceiver::class.java, R.layout.cockpit_widget_master)
        val snapshot = TelemetryHudSnapshot(
            battery = BatteryHudMetric(percent = 64, fraction = 0.64f, valueText = "64%"),
            ram = CockpitHudBitmapRenderer.formatRamHudMetric(
                availBytes = 4L * 1024L * 1024L * 1024L,
                totalBytes = 12L * 1024L * 1024L * 1024L,
            ),
            isLoadingInitial = false,
        )

        val views = CockpitGlanceWidget.buildFullRemoteViews(app, widgetId, snapshotOverride = snapshot)
        assertNotNull(views)
        val used = estimateMemoryUsage(views)
        assertTrue(
            "Full update carries $used bitmap bytes, over ${Tokens.Cockpit.WIDGET_UPDATE_MAX_BYTES}",
            used <= Tokens.Cockpit.WIDGET_UPDATE_MAX_BYTES,
        )
        assertTrue("Worst-case bound must cover the measured update", used <= CockpitGlanceWidget.worstCaseUpdateBitmapBytes())
        CockpitGlanceWidget.clearWidgetState(app, widgetId)
    }

    /** RemoteViews' own count of the bitmap memory it carries, as the system checks it on update. */
    private fun estimateMemoryUsage(views: RemoteViews): Long {
        val method = RemoteViews::class.java.getDeclaredMethod("estimateMemoryUsage")
        method.isAccessible = true
        return (method.invoke(views) as Number).toLong()
    }
}
