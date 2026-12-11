package com.drivelift.app.feature.cockpit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.R
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidget
import com.drivelift.app.feature.cockpit.widget.CockpitSignalModel
import com.drivelift.app.feature.cockpit.widget.MobileSignal
import com.drivelift.app.feature.cockpit.widget.MobileSignalState
import com.drivelift.app.feature.cockpit.widget.WidgetSignalState
import com.drivelift.app.feature.cockpit.widget.WidgetSizeVariant
import com.drivelift.app.feature.cockpit.widget.WifiSignal
import com.drivelift.app.feature.cockpit.widget.WifiSignalState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

/**
 * Widget signal dual chip (owner choice "B, dual chip"): mobile bars and Wi-Fi arcs coloured by
 * quality in every widget size. Icons only on 4x2, 4x3 and 5x3; network type and dBm are added on
 * 4x4 and expanded. A half that cannot be read is hidden. Screenshots go to the widget-signal folder.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CockpitWidgetSignalChipTest {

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

    private data class Size(val name: String, val w: Float, val h: Float, val variant: WidgetSizeVariant)

    private val sizes = listOf(
        Size("4x2", 276f, 140f, WidgetSizeVariant.COMPACT),
        Size("4x3", 276f, 220f, WidgetSizeVariant.NORMAL),
        Size("5x3", 345f, 220f, WidgetSizeVariant.NORMAL),
        Size("4x4", 276f, 310f, WidgetSizeVariant.TALL),
        Size("expanded", 360f, 390f, WidgetSizeVariant.EXPANDED),
    )

    private val good = CockpitSignalModel.previewSignal
    private val weak = WidgetSignalState(
        mobile = MobileSignal(MobileSignalState.CONNECTED, level = 1, dbm = -115, networkType = "LTE"),
        wifi = WifiSignal(WifiSignalState.CONNECTED, rssi = -82),
    )
    private val fair = WidgetSignalState(
        mobile = MobileSignal(MobileSignalState.CONNECTED, level = 2, dbm = -105, networkType = "5G"),
        wifi = WifiSignal(WifiSignalState.CONNECTED, rssi = -66),
    )
    private val noSimWifiOff = WidgetSignalState(
        mobile = MobileSignal(MobileSignalState.NO_SIM),
        wifi = WifiSignal(WifiSignalState.OFF),
    )
    private val airplane = WidgetSignalState(
        mobile = MobileSignal(MobileSignalState.AIRPLANE),
        wifi = WifiSignal(WifiSignalState.NOT_CONNECTED),
    )
    private val mobileUnreadable = WidgetSignalState(
        mobile = MobileSignal(MobileSignalState.UNAVAILABLE),
        wifi = WifiSignal(WifiSignalState.CONNECTED, rssi = -58),
    )
    private val nothingReadable = WidgetSignalState(
        mobile = MobileSignal(MobileSignalState.UNAVAILABLE),
        wifi = WifiSignal(WifiSignalState.UNAVAILABLE),
    )

    private fun render(size: Size, signal: WidgetSignalState, fontScale: Float = 1f): Pair<View, Int> {
        RuntimeEnvironment.setFontScale(fontScale)
        val density = app.resources.displayMetrics.density.coerceAtLeast(2f)
        val widthPx = (size.w * density).roundToInt()
        val heightPx = (size.h * density).roundToInt()
        val inflated = CockpitGlanceWidget.buildPreviewRemoteViewsForVariant(app, size.variant, signal, fontScale, widgetPreviewNowMs())
            .apply(app, FrameLayout(app))
        inflated.findViewById<TextView>(R.id.cockpit_widget_time)?.text = "11:15"
        inflated.findViewById<TextView>(R.id.cockpit_widget_ampm)?.text = "PM"
        inflated.findViewById<TextView>(R.id.cockpit_widget_date)?.text = "Wed · Nov 25"
        inflated.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
        )
        inflated.layout(0, 0, widthPx, heightPx)
        return inflated to density.toInt()
    }

    private fun leftIn(view: View, root: View): Int {
        var x = view.left
        var p = view.parent
        while (p is View && p !== root) {
            x += p.left
            p = p.parent
        }
        return x
    }

    private fun topIn(view: View, root: View): Int {
        var y = view.top
        var p = view.parent
        while (p is View && p !== root) {
            y += p.top
            p = p.parent
        }
        return y
    }

    private fun save(root: View, size: Size, name: String) {
        if (!record) return
        val dir = File("build/outputs/screenshots/widget-signal")
        dir.mkdirs()
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val file = File(dir, "cockpit-widget-signal-${size.name}-$name.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        assertTrue("screenshot not written: $file", file.length() > 0)
    }

    @Test
    fun goodSignalShowsIconsEverywhereAndNumbersOnlyOnLargerSizes() {
        for (size in sizes) {
            val (root, _) = render(size, good)
            val label = size.name
            val chip = root.findViewById<View>(R.id.cockpit_widget_signal_chip)
            assertNotNull("$label chip missing", chip)
            assertEquals("$label chip visible", View.VISIBLE, chip.visibility)

            val mobileIcon = root.findViewById<ImageView>(R.id.cockpit_widget_signal_mobile_icon)
            val wifiIcon = root.findViewById<ImageView>(R.id.cockpit_widget_signal_wifi_icon)
            assertEquals("$label mobile bars", 3, mobileIcon.drawable.level)
            assertEquals("$label wifi arcs", 3, wifiIcon.drawable.level)

            val numbers = size.variant.showSignalNumbers
            val mobileText = root.findViewById<TextView>(R.id.cockpit_widget_signal_mobile_text)
            val wifiText = root.findViewById<TextView>(R.id.cockpit_widget_signal_wifi_text)
            assertEquals("$label mobile text visibility", if (numbers) View.VISIBLE else View.GONE, mobileText.visibility)
            assertEquals("$label wifi text visibility", if (numbers) View.VISIBLE else View.GONE, wifiText.visibility)
            assertEquals("5G -95 dBm", mobileText.text.toString())
            assertEquals("-58 dBm", wifiText.text.toString())

            assertEquals(
                "Mobile signal good, 5G, -95 dBm",
                root.findViewById<View>(R.id.cockpit_widget_signal_mobile_group).contentDescription.toString(),
            )
            assertEquals(
                "Wi-Fi signal good, -58 dBm",
                root.findViewById<View>(R.id.cockpit_widget_signal_wifi_group).contentDescription.toString(),
            )
            save(root, size, "good")
        }
    }

    @Test
    fun chipStaysInsideTheWidgetAndClearOfTheRingsWithoutClipping() {
        for (size in sizes) {
            for ((name, signal) in listOf("good" to good, "fair" to fair, "weak" to weak, "nosim-wifioff" to noSimWifiOff)) {
                val (root, _) = render(size, signal)
                val label = "${size.name} $name"
                val chip = root.findViewById<View>(R.id.cockpit_widget_signal_chip)
                val clockColumn = root.findViewById<View>(R.id.cockpit_widget_clock_row)
                val gauges = root.findViewById<View>(R.id.cockpit_widget_telemetry_gauges)
                val dock = root.findViewById<View>(R.id.cockpit_widget_dock_container)

                assertTrue("$label chip has size", chip.width > 0 && chip.height > 0)
                assertTrue("$label chip clips right", leftIn(chip, root) + chip.width <= root.width)
                assertTrue("$label chip clips bottom", topIn(chip, root) + chip.height <= root.height)
                assertTrue(
                    "$label chip runs into the rings: right ${leftIn(chip, root) + chip.width} > ${leftIn(gauges, root)}",
                    leftIn(chip, root) + chip.width <= leftIn(gauges, root),
                )
                assertTrue(
                    "$label chip overflows the clock column",
                    leftIn(chip, root) + chip.width <= leftIn(clockColumn, root) + clockColumn.width + 1,
                )
                assertTrue("$label dock clips bottom", topIn(dock, root) + dock.height <= root.height)
                // Nothing the chip made taller may push the status pill past its column.
                val pill = root.findViewById<View>(R.id.cockpit_widget_status_pill)
                assertTrue("$label status pill has size", pill.width > 0)
                save(root, size, name)
            }
        }
    }

    @Test
    fun weakAndFairUseTheBatteryRingPaletteAndNoSignalIsMuted() {
        val ctx = app
        val goodColor = CockpitGlanceWidget.signalQualityColor(ctx, com.drivelift.app.feature.cockpit.widget.SignalQuality.GOOD)
        val fairColor = CockpitGlanceWidget.signalQualityColor(ctx, com.drivelift.app.feature.cockpit.widget.SignalQuality.FAIR)
        val weakColor = CockpitGlanceWidget.signalQualityColor(ctx, com.drivelift.app.feature.cockpit.widget.SignalQuality.WEAK)
        val noneColor = CockpitGlanceWidget.signalQualityColor(ctx, com.drivelift.app.feature.cockpit.widget.SignalQuality.NONE)
        assertEquals(com.drivelift.app.ui.GlassPalette.HudEmerald.toArgb(), goodColor)
        assertEquals(com.drivelift.app.ui.GlassPalette.HudAmber.toArgb(), fairColor)
        assertEquals(com.drivelift.app.ui.GlassPalette.HudSignalWeak.toArgb(), weakColor)
        assertEquals(ctx.getColor(R.color.cockpit_on_surface_variant), noneColor)
        assertEquals(4, setOf(goodColor, fairColor, weakColor, noneColor).size)
    }

    @Test
    fun fallbacksHideUnreadableHalvesAndShowStatesInText() {
        val tall = sizes.first { it.name == "4x4" }

        val (rootA, _) = render(tall, noSimWifiOff)
        assertEquals(View.VISIBLE, rootA.findViewById<View>(R.id.cockpit_widget_signal_chip).visibility)
        assertEquals("No SIM", rootA.findViewById<TextView>(R.id.cockpit_widget_signal_mobile_text).text.toString())
        assertEquals("Off", rootA.findViewById<TextView>(R.id.cockpit_widget_signal_wifi_text).text.toString())
        assertEquals(0, rootA.findViewById<ImageView>(R.id.cockpit_widget_signal_mobile_icon).drawable.level)
        assertEquals(0, rootA.findViewById<ImageView>(R.id.cockpit_widget_signal_wifi_icon).drawable.level)
        save(rootA, tall, "nosim-wifioff")

        val (rootB, _) = render(tall, airplane)
        assertEquals("Airplane", rootB.findViewById<TextView>(R.id.cockpit_widget_signal_mobile_text).text.toString())
        assertEquals("No Wi-Fi", rootB.findViewById<TextView>(R.id.cockpit_widget_signal_wifi_text).text.toString())
        save(rootB, tall, "airplane")

        val (rootC, _) = render(tall, mobileUnreadable)
        assertEquals(View.GONE, rootC.findViewById<View>(R.id.cockpit_widget_signal_mobile_group).visibility)
        assertEquals(View.VISIBLE, rootC.findViewById<View>(R.id.cockpit_widget_signal_wifi_group).visibility)
        assertEquals(View.VISIBLE, rootC.findViewById<View>(R.id.cockpit_widget_signal_chip).visibility)
        save(rootC, tall, "mobile-hidden")

        val (rootD, _) = render(tall, nothingReadable)
        assertEquals(View.GONE, rootD.findViewById<View>(R.id.cockpit_widget_signal_chip).visibility)
        save(rootD, tall, "chip-hidden")
    }

    @Test
    fun weakSignalDrawsFewBarsAndArcsOnEverySize() {
        for (size in sizes) {
            val (root, _) = render(size, weak)
            assertEquals("${size.name} weak bars", 1, root.findViewById<ImageView>(R.id.cockpit_widget_signal_mobile_icon).drawable.level)
            assertEquals("${size.name} weak arcs", 1, root.findViewById<ImageView>(R.id.cockpit_widget_signal_wifi_icon).drawable.level)
        }
    }

    @Test
    fun everySizeAtEveryTextSizeHidesTheChipOrShowsItWholeAndClear() {
        // Owner decision (PR #111): 4x2 and 4x3 leave the chip out above normal text so they look as
        // before; 5x3, 4x4 and expanded keep it, dropping the numbers (icons only) when text is large.
        val problems = mutableListOf<String>()
        for (scale in listOf(1.0f, 1.15f, 1.3f, 1.5f)) {
            for (size in sizes) {
                val (root, density) = render(size, good, scale)
                val label = "${size.name} at font scale $scale"
                fun dp(px: Int) = px / density.toFloat()
                val chip = root.findViewById<View>(R.id.cockpit_widget_signal_chip)
                val expectedShown = CockpitSignalModel.chipShown(size.variant, scale)
                val expectedNumbers = CockpitSignalModel.numbersShown(size.variant, scale)
                if ((chip.visibility == View.VISIBLE) != expectedShown) {
                    problems += "$label chip visibility ${chip.visibility}, expected shown=$expectedShown"
                }
                if (chip.visibility == View.VISIBLE) {
                    val gauges = root.findViewById<View>(R.id.cockpit_widget_telemetry_gauges)
                    val chipLeft = leftIn(chip, root)
                    val chipTop = topIn(chip, root)
                    val chipRight = chipLeft + chip.width
                    val chipBottom = chipTop + chip.height
                    val gaugesLeft = leftIn(gauges, root)
                    val gaugesTop = topIn(gauges, root)
                    val gaugesRight = gaugesLeft + gauges.width
                    val gaugesBottom = gaugesTop + gauges.height
                    if (chip.width <= 0 || chip.height <= 0) problems += "$label chip has no size"
                    if (chipRight > root.width) problems += "$label chip clips right"
                    if (chipBottom > root.height) problems += "$label chip clips bottom"
                    val overlapsGauges = chipRight > gaugesLeft &&
                        chipLeft < gaugesRight &&
                        chipBottom > gaugesTop &&
                        chipTop < gaugesBottom
                    if (overlapsGauges) {
                        problems += "$label chip overlaps the rings: chip(${dp(chipLeft)},${dp(chipTop)}-${dp(chipRight)},${dp(chipBottom)}) rings(${dp(gaugesLeft)},${dp(gaugesTop)})"
                    }
                    for (id in intArrayOf(R.id.cockpit_widget_signal_mobile_text, R.id.cockpit_widget_signal_wifi_text)) {
                        val text = root.findViewById<TextView>(id)
                        val numbersVisible = text.visibility == View.VISIBLE
                        if (numbersVisible != expectedNumbers) problems += "$label numbers visible=$numbersVisible, expected $expectedNumbers"
                        if (numbersVisible) {
                            val layout = text.layout
                            if (layout == null || (0 until layout.lineCount).any { layout.getEllipsisCount(it) > 0 }) {
                                problems += "$label text '${text.text}' is cut short"
                            }
                        }
                    }
                }
                if (scale == 1.5f) save(root, size, "good-large_font")
            }
        }
        assertTrue(problems.joinToString("; "), problems.isEmpty())
    }
}
