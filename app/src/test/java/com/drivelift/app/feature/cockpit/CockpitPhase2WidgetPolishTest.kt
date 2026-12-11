package com.drivelift.app.feature.cockpit

import android.appwidget.AppWidgetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.TypedValue
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.R
import com.drivelift.app.feature.cockpit.hardware.CockpitTelemetryMonitor
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkKind
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkSnapshot
import com.drivelift.app.feature.cockpit.hardware.NextAlarmUiModel
import com.drivelift.app.feature.cockpit.hardware.TelemetryHudSnapshot
import com.drivelift.app.feature.cockpit.widget.BatteryHudMetric
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidget
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidgetReceiver
import com.drivelift.app.feature.cockpit.widget.CockpitHudBitmapRenderer
import com.drivelift.app.feature.cockpit.widget.CockpitSignalModel
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetModel
import com.drivelift.app.feature.cockpit.widget.WidgetSizeVariant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Cockpit Home Screen widget Phase 2 visual polish tests:
 * - Zero clock, dock, telemetry, or status/alarm row clipping across 1.0x & 1.5x font scales
 *   and across 4x2, 4x3, 5x3, 4x4, and expanded layouts.
 * - Desktop Drop tile clarity ("Drop · Offline" vs active state, never repeating "No Wi-Fi")
 *   while preserving PendingIntent click dispatch.
 * - Balanced Row 2 (alarm & network chip weights across all multi-row widget sizes).
 * - Battery temperature formatting, semantic color thresholds, cache-key invalidation, and
 *   full-update routing when semantic color bands change at the same integer %.
 * - Measured WCAG relative-luminance contrast over bright and dark synthetic wallpapers.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CockpitPhase2WidgetPolishTest {

    private val app: DriveLiftApp get() = ApplicationProvider.getApplicationContext()
    private val record = System.getProperty("roborazzi.test.record") == "true"

    @Before
    fun setUp() {
        RuntimeEnvironment.setQualifiers("w412dp-h915dp-xhdpi")
        RuntimeEnvironment.setFontScale(1f)
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun tearDown() {
        RuntimeEnvironment.setFontScale(1f)
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
    }

    private fun leftInRoot(view: View, root: View): Int {
        var x = view.left
        var parent = view.parent
        while (parent is View && parent !== root) {
            x += parent.left
            parent = parent.parent
        }
        return x
    }

    private fun topInRoot(view: View, root: View): Int {
        var y = view.top
        var parent = view.parent
        while (parent is View && parent !== root) {
            y += parent.top
            parent = parent.parent
        }
        return y
    }

    private fun inflateWidgetForSize(
        variant: WidgetSizeVariant,
        widthDp: Float,
        heightDp: Float,
        fontScale: Float,
    ): Pair<View, Float> {
        RuntimeEnvironment.setFontScale(fontScale)
        val density = app.resources.displayMetrics.density.coerceAtLeast(2f)
        val widthPx = (widthDp * density).roundToInt()
        val heightPx = (heightDp * density).roundToInt()
        val inflated = CockpitGlanceWidget.buildPreviewRemoteViewsForVariant(
            context = app,
            variant = variant,
            signal = CockpitSignalModel.previewSignal,
            fontScale = fontScale,
            nowMs = widgetPreviewNowMs(),
        ).apply(app, FrameLayout(app))
        inflated.findViewById<TextView>(R.id.cockpit_widget_time)?.text = "11:15"
        inflated.findViewById<TextView>(R.id.cockpit_widget_ampm)?.text = "PM"
        inflated.findViewById<TextView>(R.id.cockpit_widget_date)?.text = "Wed \u00B7 Nov 25"
        inflated.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
        )
        inflated.layout(0, 0, widthPx, heightPx)
        return inflated to density
    }

    @Test
    fun largeFont15xAndCompactSizesRenderWithoutClockDockOrTelemetryClipping() {
        data class SizeSpec(val name: String, val variant: WidgetSizeVariant, val w: Float, val h: Float)
        val sizes = listOf(
            SizeSpec("4x2", WidgetSizeVariant.COMPACT, 276f, 140f),
            SizeSpec("4x3", WidgetSizeVariant.NORMAL, 276f, 220f),
            SizeSpec("5x3", WidgetSizeVariant.NORMAL, 345f, 220f),
            SizeSpec("4x4", WidgetSizeVariant.TALL, 276f, 310f),
            SizeSpec("expanded", WidgetSizeVariant.EXPANDED, 360f, 390f),
        )
        for (scale in listOf(1.0f, 1.5f)) {
            for (spec in sizes) {
                val label = "${spec.name} @ ${scale}x"
                val (root, density) = inflateWidgetForSize(spec.variant, spec.w, spec.h, scale)
                val minTouchPx = (48f * density).toInt()

                // Clock digits fit both horizontally and vertically without truncation.
                val time = root.findViewById<TextView>(R.id.cockpit_widget_time)
                val ampm = root.findViewById<TextView>(R.id.cockpit_widget_ampm)
                val clockRow = root.findViewById<View>(R.id.cockpit_widget_clock_row)
                val textWidth = time.paint.measureText(time.text.toString())
                val innerWidth = time.width - time.paddingLeft - time.paddingRight
                assertTrue("$label clock width clipped: $textWidth > $innerWidth", innerWidth + 1 >= textWidth)
                val fm = time.paint.fontMetrics
                val innerHeight = time.height - time.paddingTop - time.paddingBottom
                assertTrue(
                    "$label clock height clipped: ${fm.descent - fm.ascent} > $innerHeight",
                    innerHeight + 1 >= (fm.descent - fm.ascent),
                )
                assertTrue(
                    "$label AM/PM pill clipped out of clock column",
                    leftInRoot(ampm, root) + ampm.width <= leftInRoot(clockRow, root) + clockRow.width + 1,
                )

                // Telemetry values keep non-empty bounds without overflowing right edge.
                for (id in intArrayOf(R.id.cockpit_widget_battery_current, R.id.cockpit_widget_ram_used)) {
                    val tv = root.findViewById<TextView>(id)
                    assertTrue("$label telemetry $id clipped right", leftInRoot(tv, root) + tv.width <= root.width)
                    val layout = tv.layout
                    if (layout != null && layout.lineCount > 0) {
                        assertEquals("$label telemetry '${tv.text}' ellipsized", 0, layout.getEllipsisCount(0))
                    }
                }
                if (scale >= WidgetSizeVariant.LARGE_FONT_LAYOUT_THRESHOLD) {
                    for ((id, expectedPct) in listOf(
                        R.id.cockpit_widget_battery_percent_text to "84%",
                        R.id.cockpit_widget_ram_percent_text to "85%",
                    )) {
                        val tv = root.findViewById<TextView>(id)
                        assertNotNull("$label missing percentage view $id", tv)
                        assertEquals("$label percentage $id must be visible at ${scale}x", View.VISIBLE, tv.visibility)
                        assertTrue("$label expected '$expectedPct' in '${tv.text}'", tv.text.toString().contains(expectedPct))
                        assertTrue("$label percentage '${tv.text}' clipped right", leftInRoot(tv, root) + tv.width <= root.width)
                        assertTrue("$label percentage '${tv.text}' clipped bottom", topInRoot(tv, root) + tv.height <= root.height)
                        val pw = tv.paint.measureText(tv.text.toString())
                        assertTrue("$label percentage '${tv.text}' clipped width: $pw", tv.width - tv.paddingLeft - tv.paddingRight + 1 >= pw)
                        val pfm = tv.paint.fontMetrics
                        assertTrue(
                            "$label percentage '${tv.text}' clipped height",
                            tv.height - tv.paddingTop - tv.paddingBottom + 1 >= (pfm.descent - pfm.ascent),
                        )
                        val pLayout = tv.layout
                        if (pLayout != null && pLayout.lineCount > 0) {
                            assertEquals("$label percentage '${tv.text}' ellipsized", 0, pLayout.getEllipsisCount(0))
                        }
                    }
                }

                // Balanced Row 2 across all non-compact widget sizes.
                if (spec.variant != WidgetSizeVariant.COMPACT) {
                    val chipsRow = root.findViewById<View>(R.id.cockpit_widget_chips_row)
                    val alarmCard = root.findViewById<View>(R.id.cockpit_widget_alarm_container)
                    val netRow = root.findViewById<View>(R.id.cockpit_widget_net_row)
                    assertTrue(
                        "$label alarm (${alarmCard.width}px) and net (${netRow.width}px) must stay balanced",
                        alarmCard.width >= (60f * density) && netRow.width >= (60f * density),
                    )
                    assertTrue(
                        "$label net chip must not overlap alarm chip",
                        leftInRoot(netRow, root) >= leftInRoot(alarmCard, root) + alarmCard.width,
                    )
                    val combinedFill = (alarmCard.width + netRow.width).toFloat() / chipsRow.width.toFloat()
                    assertTrue(
                        "$label Row 2 leaves dead space (${(combinedFill * 100).toInt()}%)",
                        combinedFill >= 0.88f,
                    )
                }

                // Dock never clips bottom and app labels fit inside slots when shown.
                val dock = root.findViewById<View>(R.id.cockpit_widget_dock_container)
                assertTrue("$label dock clipped bottom: ${dock.bottom} > ${root.height}", dock.bottom <= root.height)
                if (spec.variant.showAppLabels) {
                    val slot0 = root.findViewById<View>(R.id.cockpit_widget_app_0)
                    val lbl0 = root.findViewById<TextView>(R.id.cockpit_widget_app_label_0)
                    val lblBottom = topInRoot(lbl0, root) + lbl0.height
                    val slotBottom = topInRoot(slot0, root) + slot0.height
                    assertTrue("$label app label clipped bottom: $lblBottom > $slotBottom", lblBottom <= slotBottom + 1)
                }

                // Controls keep >= 48dp touch targets and labels fit without ellipsis or clipping even at 1.5x.
                for ((btnId, lblId) in listOf(
                    R.id.cockpit_widget_btn_drop to R.id.cockpit_widget_drop_label,
                    R.id.cockpit_widget_btn_torch to R.id.cockpit_widget_torch_label,
                    R.id.cockpit_widget_btn_island to R.id.cockpit_widget_island_label,
                )) {
                    val btn = root.findViewById<View>(btnId)
                    assertTrue("$label control $btnId height < 48dp", btn.height >= minTouchPx)
                    val tv = root.findViewById<TextView>(lblId)
                    val tvWidth = tv.paint.measureText(tv.text.toString())
                    assertTrue("$label control label '${tv.text}' clipped width", tv.width - tv.paddingLeft - tv.paddingRight + 1 >= tvWidth)
                    val lfm = tv.paint.fontMetrics
                    assertTrue(
                        "$label control label '${tv.text}' clipped height",
                        tv.height - tv.paddingTop - tv.paddingBottom + 1 >= (lfm.descent - lfm.ascent),
                    )
                    val lblLayout = tv.layout
                    if (lblLayout != null && lblLayout.lineCount > 0) {
                        assertEquals("$label control label '${tv.text}' ellipsized", 0, lblLayout.getEllipsisCount(0))
                    }
                }
                val btnPrev = root.findViewById<View>(R.id.cockpit_widget_btn_prev)
                val btnNext = root.findViewById<View>(R.id.cockpit_widget_btn_next)
                assertTrue("$label prev chevron < 48dp", btnPrev.width >= minTouchPx && btnPrev.height >= minTouchPx)
                assertTrue("$label next chevron < 48dp", btnNext.width >= minTouchPx && btnNext.height >= minTouchPx)
            }
        }
    }

    @Test
    fun largeFont15xHonorsSystemScalingWithoutShrinkingCriticalTextAndDocumentsSmallWidgetLimits() {
        data class SizeSpec(val name: String, val variant: WidgetSizeVariant, val w: Float, val h: Float)
        val sizes = listOf(
            SizeSpec("4x2", WidgetSizeVariant.COMPACT, 276f, 140f),
            SizeSpec("4x3", WidgetSizeVariant.NORMAL, 276f, 220f),
            SizeSpec("5x3", WidgetSizeVariant.NORMAL, 345f, 220f),
            SizeSpec("4x4", WidgetSizeVariant.TALL, 276f, 310f),
            SizeSpec("expanded", WidgetSizeVariant.EXPANDED, 360f, 390f),
        )
        for (spec in sizes) {
            val (root10, density10) = inflateWidgetForSize(spec.variant, spec.w, spec.h, 1.0f)
            val (root15, _) = inflateWidgetForSize(spec.variant, spec.w, spec.h, 1.5f)
            val label = spec.name

            fun assertScales(viewId: Int, minRatio: Float, fieldName: String) {
                val tv10 = root10.findViewById<TextView>(viewId)
                val tv15 = root15.findViewById<TextView>(viewId)
                assertEquals("$label $fieldName should remain visible at 1.5x", View.VISIBLE, tv15.visibility)
                val ratio = tv15.textSize / tv10.textSize
                assertTrue(
                    "$label $fieldName ratio $ratio < $minRatio (1.0x=${tv10.textSize}, 1.5x=${tv15.textSize})",
                    ratio >= minRatio,
                )
                val baseSp = tv10.textSize / density10
                val expectedOsPx = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP,
                    baseSp,
                    app.resources.displayMetrics,
                )
                assertTrue(
                    "$label $fieldName deviates from OS sp scaling: actual=${tv15.textSize} vs expected=$expectedOsPx",
                    abs(tv15.textSize - expectedOsPx) <= 1.0f,
                )
            }

            // Android 14 (API 34) applies a non-linear FontScaleConverter at 1.5x for display headlines >= 20sp
            // (21sp -> 26.5dp = 1.26x; >= 30sp holds at 1.00x) and full 1.50x linear scaling for <= 14sp text.
            // Verify zero shrinking AND exact match to OS TypedValue.applyDimension(COMPLEX_UNIT_SP).
            val minClockRatio = if (spec.variant == WidgetSizeVariant.COMPACT) 1.20f else 1.00f
            assertScales(R.id.cockpit_widget_time, minClockRatio, "clock")
            assertScales(R.id.cockpit_widget_ampm, 1.45f, "ampm")
            assertScales(R.id.cockpit_widget_battery_current, 1.45f, "batteryCurrent")
            assertScales(R.id.cockpit_widget_ram_used, 1.45f, "ramUsed")
            assertScales(R.id.cockpit_widget_drop_label, 1.45f, "dropLabel")
            assertScales(R.id.cockpit_widget_torch_label, 1.45f, "torchLabel")
            assertScales(R.id.cockpit_widget_island_label, 1.45f, "islandLabel")

            // Battery & RAM percentage labels render as readable native-sp TextViews at >= 14.0dp at 1.5x.
            val expectedPctBaseSp = when (spec.variant) {
                WidgetSizeVariant.COMPACT -> 9.5f
                WidgetSizeVariant.NORMAL -> 11f
                WidgetSizeVariant.TALL -> 11.5f
                WidgetSizeVariant.EXPANDED -> 12f
            }
            val expectedPctOsPx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                expectedPctBaseSp,
                app.resources.displayMetrics,
            )
            for (pctId in intArrayOf(R.id.cockpit_widget_battery_percent_text, R.id.cockpit_widget_ram_percent_text)) {
                val pctTv = root15.findViewById<TextView>(pctId)
                assertEquals("$label $pctId must be visible at 1.5x", View.VISIBLE, pctTv.visibility)
                val renderedDp = pctTv.textSize / density10
                assertTrue("$label $pctId rendered ${renderedDp}dp < 14.0dp at 1.5x", renderedDp >= 14.0f)
                assertTrue(
                    "$label $pctId deviates from OS sp scaling: actual=${pctTv.textSize} vs expected=$expectedPctOsPx",
                    abs(pctTv.textSize - expectedPctOsPx) <= 1.0f,
                )
            }

            if (spec.variant == WidgetSizeVariant.COMPACT) {
                // Explicit 4x2 limitation: omits secondary rows at >= 1.15x so clock, controls, and dock honor 1.5x.
                assertEquals(View.GONE, root15.findViewById<View>(R.id.cockpit_widget_date).visibility)
                assertEquals(View.GONE, root15.findViewById<View>(R.id.cockpit_widget_status_pill).visibility)
                assertEquals(View.GONE, root15.findViewById<View>(R.id.cockpit_widget_alarm_container).visibility)
                assertEquals(View.GONE, root15.findViewById<View>(R.id.cockpit_widget_signal_chip).visibility)
            } else {
                assertScales(R.id.cockpit_widget_date, 1.45f, "date")
                assertScales(R.id.cockpit_widget_status_text, 1.45f, "statusText")
                assertScales(R.id.cockpit_alarm_time_text, 1.45f, "alarmTime")
                assertScales(R.id.cockpit_widget_net_speed, 1.45f, "netSpeed")
                assertScales(R.id.cockpit_widget_app_label_0, 1.45f, "appLabel0")
                if (spec.variant == WidgetSizeVariant.NORMAL) {
                    // Explicit 4x3/5x3 limitation: omits secondary charge/free & signal chip at >= 1.15x.
                    assertEquals(View.GONE, root15.findViewById<View>(R.id.cockpit_widget_battery_charge).visibility)
                    assertEquals(View.GONE, root15.findViewById<View>(R.id.cockpit_widget_ram_free).visibility)
                    assertEquals(View.GONE, root15.findViewById<View>(R.id.cockpit_widget_signal_chip).visibility)
                } else {
                    assertScales(R.id.cockpit_widget_battery_charge, 1.45f, "batteryCharge")
                    assertScales(R.id.cockpit_widget_ram_free, 1.45f, "ramFree")
                    assertEquals(View.VISIBLE, root15.findViewById<View>(R.id.cockpit_widget_signal_chip).visibility)
                }
            }
        }
    }

    @Test
    fun desktopDropTileCommunicatesOfflineAndActiveStatesWithoutDuplicatingNoWifiAndPreservesClickAction() {
        val offlineNormal = CockpitWidgetModel.dropTile(dropLive = false, available = false)
        assertEquals("Drop \u00B7 Offline", offlineNormal.label)
        assertFalse(offlineNormal.enabled)
        assertFalse(offlineNormal.label.contains("No Wi-Fi"))

        val offlineCompact = CockpitWidgetModel.dropTile(dropLive = false, available = false, compact = true)
        assertEquals("Drop \u00B7 Off", offlineCompact.label)
        assertFalse(offlineCompact.enabled)

        val ready = CockpitWidgetModel.dropTile(dropLive = false, available = true)
        assertEquals("Drop", ready.label)
        assertTrue(ready.enabled)

        val liveIp = CockpitWidgetModel.dropTile(dropLive = true, available = true, liveAddress = "192.168.1.42")
        assertEquals("Stop \u00B7 .1.42", liveIp.label)
        assertTrue(liveIp.active)
        assertTrue(liveIp.enabled)

        // Verify live widget render shows "Drop · Offline" when offline and keeps Drop button interactive hook.
        val appWidgetManager = AppWidgetManager.getInstance(app)
        val widgetId = shadowOf(appWidgetManager).createWidget(
            CockpitGlanceWidgetReceiver::class.java,
            R.layout.cockpit_widget_master,
        )
        val density = app.resources.displayMetrics.density.coerceAtLeast(2f)
        val wPx = (276f * density).roundToInt()
        val hPx = (220f * density).roundToInt()
        val fullViews = CockpitGlanceWidget.buildFullRemoteViews(app, widgetId)
        val inflated = fullViews.apply(app, FrameLayout(app))
        inflated.measure(
            View.MeasureSpec.makeMeasureSpec(wPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(hPx, View.MeasureSpec.EXACTLY),
        )
        inflated.layout(0, 0, wPx, hPx)

        val dropLabel = inflated.findViewById<TextView>(R.id.cockpit_widget_drop_label).text.toString()
        val dropButton = inflated.findViewById<View>(R.id.cockpit_widget_btn_drop)
        assertTrue(
            "Expected offline Drop label ('Drop · Offline' / 'Drop · Off' or 'Drop') without 'No Wi-Fi', got '$dropLabel'",
            dropLabel == "Drop \u00B7 Offline" || dropLabel == "Drop \u00B7 Off" || dropLabel == "Drop",
        )
        assertFalse(dropLabel.contains("No Wi-Fi"))
        assertTrue("Drop click listener must remain attached", dropButton.hasOnClickListeners())

        if (record) {
            val outDir = File("build/outputs/screenshots/widget-phase2")
            outDir.mkdirs()
            val bmp = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.rgb(18, 22, 34))
            inflated.draw(canvas)
            FileOutputStream(File(outDir, "cockpit-widget-drop-offline.png")).use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bmp.recycle()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun semanticBandTransitionsAtSamePercentInvalidateCacheAndRouteThroughFullWidgetUpdate() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var nowMs = 1_000L
        var pct = 60
        var currentMa = -400L
        var tempTenthsC = 320
        var ramUsedGb = 6.0 // 50% of 12.0 GB
        var partialCount = 0
        var fullCount = 0

        val monitor = CockpitTelemetryMonitor(
            context = app,
            scope = scope,
            isScreenInteractive = { true },
            snapshotReader = {
                TelemetryHudSnapshot(
                    battery = BatteryHudMetric(
                        percent = pct,
                        fraction = pct / 100f,
                        valueText = "$pct%",
                        label = CockpitHudBitmapRenderer.batterySubLabel(pct, isCharging = false, temperatureTenthsC = tempTenthsC),
                        isCharging = false,
                        current = CockpitWidgetModel.formatBatteryCurrentMilliAmps(
                            kotlin.math.abs(currentMa),
                            isCharging = false,
                        ),
                        temperatureTenthsC = tempTenthsC,
                    ),
                    ram = CockpitHudBitmapRenderer.formatRamHudMetric(
                        availBytes = ((12.0 - ramUsedGb) * 1024 * 1024 * 1024).toLong(),
                        totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
                    ),
                    isLoadingInitial = false,
                )
            },
            widgetPusher = { partialCount++ },
            fullWidgetPusher = { fullCount++ },
            elapsedClock = { nowMs },
        )

        try {
            monitor.acquire()
            scope.runCurrent()
            assertEquals(1, fullCount)
            assertEquals(0, partialCount)

            // Same band mild current + temp wobble uses text-only partial path.
            nowMs += 3_000L
            currentMa = -550L
            tempTenthsC = 330
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(1, fullCount)
            assertEquals(1, partialCount)
            assertFalse(monitor.lastPushUsedFullUpdate)

            // Crossing <= -1,000 mA heavy discharge at SAME 60% forces full update for amber battery gauge.
            nowMs += 3_000L
            currentMa = -1_050L
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(2, fullCount)
            assertEquals(1, partialCount)
            assertTrue(monitor.lastPushIncludedBatteryGauge)
            assertTrue(monitor.lastPushUsedFullUpdate)

            // Crossing >= 39.0 C thermal warning at SAME 60% forces full update for amber HOT gauge.
            nowMs += 3_000L
            currentMa = -400L
            tempTenthsC = 425
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(3, fullCount)
            assertEquals(1, partialCount)
            assertTrue(monitor.lastPushIncludedBatteryGauge)
            assertTrue(monitor.lastPushUsedFullUpdate)

            // Cooling back to <= 36.0 C recovers cleanly via full update.
            nowMs += 3_000L
            tempTenthsC = 330
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(4, fullCount)

            // RAM moving to 90% redraws the gauge arc (new percent) but stays in the cyan band.
            nowMs += 3_000L
            ramUsedGb = 10.80 // 90%
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(5, fullCount)
            assertTrue(monitor.lastPushIncludedRamGauge)

            // RAM crossing 93% forces full update for the amber RAM gauge.
            nowMs += 3_000L
            ramUsedGb = 11.28 // 94% (CYAN -> AMBER)
            scope.advanceTimeBy(3_000L)
            scope.runCurrent()
            assertEquals(6, fullCount)
            assertTrue(monitor.lastPushIncludedRamGauge)
            assertTrue(monitor.lastPushUsedFullUpdate)
        } finally {
            monitor.release()
            scope.cancel()
        }
    }

    @Test
    fun glassScrimAchievesMeasuredLegibleContrastOverBrightAndDarkSyntheticWallpapers() {
        fun relativeLuminance(argb: Int): Double {
            fun lin(channel: Int): Double {
                val c = channel / 255.0
                return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * lin(Color.red(argb)) +
                0.7152 * lin(Color.green(argb)) +
                0.0722 * lin(Color.blue(argb))
        }

        fun contrastRatio(fgArgb: Int, bgArgb: Int): Double {
            val l1 = relativeLuminance(fgArgb)
            val l2 = relativeLuminance(bgArgb)
            val hi = maxOf(l1, l2)
            val lo = minOf(l1, l2)
            return (hi + 0.05) / (lo + 0.05)
        }

        val density = app.resources.displayMetrics.density.coerceAtLeast(2f)
        val wPx = (276f * density).roundToInt()
        val hPx = (220f * density).roundToInt()
        val textArgb = ContextCompat.getColor(app, R.color.cockpit_on_surface)

        fun renderAndMeasure(wallpaperColor: Int, outputName: String): Double {
            val (root, _) = inflateWidgetForSize(WidgetSizeVariant.NORMAL, 276f, 220f, 1f)
            // Measure pure composited shell drawable pixel right behind the clock area.
            val shellBg = root.findViewById<View>(R.id.cockpit_widget_shell_bg)
            val scrimBmp = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
            val scrimCanvas = Canvas(scrimBmp)
            scrimCanvas.drawColor(wallpaperColor)
            shellBg.draw(scrimCanvas)
            val sampledBg = scrimBmp.getPixel((wPx * 0.28f).toInt(), (hPx * 0.22f).toInt())
            scrimBmp.recycle()

            if (record) {
                val outDir = File("build/outputs/screenshots/widget-phase2")
                outDir.mkdirs()
                val fullBmp = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
                val fullCanvas = Canvas(fullBmp)
                fullCanvas.drawColor(wallpaperColor)
                root.draw(fullCanvas)
                FileOutputStream(File(outDir, outputName)).use {
                    fullBmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                fullBmp.recycle()
            }
            return contrastRatio(textArgb, sampledBg)
        }

        val brightContrast = renderAndMeasure(Color.rgb(245, 247, 250), "cockpit-widget-wallpaper-bright.png")
        val darkContrast = renderAndMeasure(Color.rgb(7, 10, 30), "cockpit-widget-wallpaper-dark.png")
        println("Measured Phase 2 widget text contrast -> bright_wallpaper=${"%.2f".format(brightContrast)}:1 dark_wallpaper=${"%.2f".format(darkContrast)}:1")
        if (record) {
            val outDir = File("build/outputs/screenshots/widget-phase2")
            outDir.mkdirs()
            File(outDir, "contrast-metrics.txt").writeText(
                "bright_wallpaper=${"%.2f".format(java.util.Locale.US, brightContrast)}:1\n" +
                    "dark_wallpaper=${"%.2f".format(java.util.Locale.US, darkContrast)}:1\n",
            )
        }

        assertTrue("Bright wallpaper scrim contrast $brightContrast < 7.0", brightContrast >= 7.0)
        assertTrue("Dark wallpaper scrim contrast $darkContrast < 10.0", darkContrast >= 10.0)
    }
}
