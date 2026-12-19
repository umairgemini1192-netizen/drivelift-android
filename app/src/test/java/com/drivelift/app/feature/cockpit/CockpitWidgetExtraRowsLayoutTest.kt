package com.drivelift.app.feature.cockpit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.R
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidget
import com.drivelift.app.feature.cockpit.widget.CockpitSignalModel
import com.drivelift.app.feature.cockpit.widget.WidgetSizeVariant
import org.junit.After
import org.junit.Assert.assertEquals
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
 * The tall widget's filled gaps (owner request, 18 December 2026): next prayer beside the battery's
 * last 24 hours, media controls, live speed beside the signal reading and bigger dock icons. Each
 * row must fit above the dock at the height where it starts to show, so nothing is clipped.
 * Screenshots go to the widget-extras folder, with the measured heights beside them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CockpitWidgetExtraRowsLayoutTest {

    private val app: DriveLiftApp get() = ApplicationProvider.getApplicationContext()
    private val record = System.getProperty("roborazzi.test.record") == "true"
    private val outDir = File("build/outputs/screenshots/widget-extras")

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

    /** Renders the preview at [widthDp] by [heightDp]; [rowsForHeightDp] decides which rows show. */
    private fun render(
        variant: WidgetSizeVariant,
        widthDp: Float,
        heightDp: Float,
        fontScale: Float = 1f,
        rowsForHeightDp: Float = heightDp,
    ): View {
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
            previewHeightDp = rowsForHeightDp,
            previewWidthDp = widthDp,
        ).apply(app, FrameLayout(app))
        inflated.findViewById<TextView>(R.id.cockpit_widget_time)?.text = "3:28"
        inflated.findViewById<TextView>(R.id.cockpit_widget_ampm)?.text = "PM"
        inflated.findViewById<TextView>(R.id.cockpit_widget_date)?.text = "Fri · Dec 18"
        inflated.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
        )
        inflated.layout(0, 0, widthPx, heightPx)
        return inflated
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

    private fun bottomIn(view: View, root: View) = topIn(view, root) + view.height

    /** Nothing runs past the bottom, and the rows keep their order without overlapping. */
    private fun problemsIn(root: View): List<String> {
        val problems = mutableListOf<String>()
        val dock = root.findViewById<View>(R.id.cockpit_widget_dock_container)
        if (bottomIn(dock, root) > root.height) problems += "dock clipped by ${bottomIn(dock, root) - root.height}px"
        val order = listOf(
            R.id.cockpit_widget_info_row,
            R.id.cockpit_widget_chips_row,
            R.id.cockpit_widget_media_row,
            R.id.cockpit_widget_controls_row,
            R.id.cockpit_widget_dock_container,
        ).map { root.findViewById<View>(it) }.filter { it.visibility == View.VISIBLE }
        order.zipWithNext().forEach { (upper, lower) ->
            if (bottomIn(upper, root) > topIn(lower, root)) problems += "${upper.id} overlaps ${lower.id}"
        }
        // A row given less height than its content needs (the dock's page dots cut off, say) is clipped too.
        (order + root.findViewById<View>(R.id.cockpit_widget_dock_apps_group)).forEach { row ->
            if (squeezedBy(row) > 1) problems += "${row.id} squeezed by ${squeezedBy(row)}px"
        }
        return problems
    }

    /** How many pixels taller [view] would be with all the height it asks for. */
    private fun squeezedBy(view: View): Int {
        val height = view.height
        view.measure(
            View.MeasureSpec.makeMeasureSpec(view.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        return view.measuredHeight - height
    }

    /** Smallest height, in dp, at which the rows [rowsForHeightDp] would show fit without clipping. */
    private fun neededHeightDp(variant: WidgetSizeVariant, fontScale: Float, rowsForHeightDp: Float): Int {
        var low = 200
        var high = 560
        while (low < high) {
            val mid = (low + high) / 2
            val fits = problemsIn(render(variant, 406f, mid.toFloat(), fontScale, rowsForHeightDp)).isEmpty()
            if (fits) high = mid else low = mid + 1
        }
        return low
    }

    private fun save(root: View, name: String) {
        if (!record) return
        outDir.mkdirs()
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val file = File(outDir, "cockpit-widget-extras-$name.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        assertTrue("screenshot not written: $file", file.length() > 0)
    }

    @Test
    fun eachRowFitsAboveTheDockFromTheHeightWhereItAppears() {
        val report = StringBuilder()
        val problems = mutableListOf<String>()
        for (variant in listOf(WidgetSizeVariant.TALL, WidgetSizeVariant.EXPANDED)) {
            for (scale in listOf(1f, 1.3f, 1.5f)) {
                val (infoAt, mediaAt) = variant.extraRowMinHeightsDp(scale)
                val needInfo = neededHeightDp(variant, scale, rowsForHeightDp = infoAt)
                val needBoth = neededHeightDp(variant, scale, rowsForHeightDp = mediaAt)
                report.append("$variant x$scale: info row needs $needInfo dp (shown from $infoAt), ")
                    .append("both rows need $needBoth dp (shown from $mediaAt)\n")
                if (needInfo > infoAt) problems += "$variant x$scale info row needs $needInfo dp but shows from $infoAt"
                if (needBoth > mediaAt) problems += "$variant x$scale both rows need $needBoth dp but show from $mediaAt"
            }
        }
        println(report)
        if (record) {
            outDir.mkdirs()
            File(outDir, "measured-heights.txt").writeText(report.toString())
        }
        assertTrue(problems.joinToString("; ") + "\n" + report, problems.isEmpty())
    }

    @Test
    fun ownersWidgetShowsPrayerBatteryMediaAndSpeed() {
        // About 406 by 348 dp on the owner's Pixel 8 Pro: the tall size.
        val root = render(WidgetSizeVariant.TALL, 406f, 348f)
        assertEquals(emptyList<String>(), problemsIn(root))
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.cockpit_widget_info_row).visibility)
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.cockpit_widget_media_row).visibility)

        val prayer = root.findViewById<TextView>(R.id.cockpit_widget_prayer_title)
        assertEquals("Asr 4:10 PM · in 42 min", prayer.text.toString())
        assertEquals("Maghrib 5:46 · Isha 7:08", root.findViewById<TextView>(R.id.cockpit_widget_prayer_later).text.toString())
        assertEquals("Full in 35 min", root.findViewById<TextView>(R.id.cockpit_widget_battery_trend_text).text.toString())
        val spark = root.findViewById<ImageView>(R.id.cockpit_widget_battery_spark)
        assertEquals(View.VISIBLE, spark.visibility)
        assertTrue("sparkline has no picture", spark.drawable != null)
        assertEquals(
            "Surah Ar-Rahman · Mishary Alafasy",
            root.findViewById<TextView>(R.id.cockpit_widget_media_title).text.toString(),
        )
        assertEquals("Pause", root.findViewById<View>(R.id.cockpit_widget_media_play).contentDescription.toString())

        // Live speed sits on the Wi-Fi line (the network in use), whole.
        val wifiSpeed = root.findViewById<TextView>(R.id.cockpit_widget_signal_wifi_speed)
        assertEquals(View.VISIBLE, wifiSpeed.visibility)
        assertEquals("\u21931.4M \u219112K", wifiSpeed.text.toString())
        assertEquals("", root.findViewById<TextView>(R.id.cockpit_widget_signal_mobile_speed).text.toString())
        val layout = wifiSpeed.layout
        assertTrue("speed is cut short", layout != null && layout.getEllipsisCount(0) == 0)
        assertTrue("speed has no room", wifiSpeed.width > 0)
        // The dBm readings keep their full text beside it.
        for (id in intArrayOf(R.id.cockpit_widget_signal_mobile_text, R.id.cockpit_widget_signal_wifi_text)) {
            val text = root.findViewById<TextView>(id)
            assertTrue("${text.text} is cut short", text.layout != null && text.layout.getEllipsisCount(0) == 0)
        }

        // Dock icons are about 1.5 times the old 26 dp.
        val icon = root.findViewById<View>(R.id.cockpit_widget_app_icon_0)
        val density = app.resources.displayMetrics.density.coerceAtLeast(2f)
        assertTrue("dock icon is ${icon.height / density} dp", icon.height / density >= 39f)
        save(root, "owner-406x348")
    }

    @Test
    fun speedHidesWhereItWouldBeCutShortAndRowsHideWhenShort() {
        val narrow = render(WidgetSizeVariant.TALL, 276f, 310f)
        assertEquals(View.GONE, narrow.findViewById<View>(R.id.cockpit_widget_signal_wifi_speed).visibility)
        assertEquals(View.GONE, narrow.findViewById<View>(R.id.cockpit_widget_info_row).visibility)
        assertEquals(View.GONE, narrow.findViewById<View>(R.id.cockpit_widget_media_row).visibility)
        assertEquals(emptyList<String>(), problemsIn(narrow))

        val (infoAt, _) = WidgetSizeVariant.TALL.extraRowMinHeightsDp(1f)
        val infoOnly = render(WidgetSizeVariant.TALL, 406f, infoAt)
        assertEquals(View.VISIBLE, infoOnly.findViewById<View>(R.id.cockpit_widget_info_row).visibility)
        assertEquals(View.GONE, infoOnly.findViewById<View>(R.id.cockpit_widget_media_row).visibility)
        assertEquals(emptyList<String>(), problemsIn(infoOnly))
        save(infoOnly, "tall-info-only")

        val expanded = render(WidgetSizeVariant.EXPANDED, 406f, 420f)
        assertEquals(View.VISIBLE, expanded.findViewById<View>(R.id.cockpit_widget_media_row).visibility)
        assertEquals(emptyList<String>(), problemsIn(expanded))
        val expandedSpeed = expanded.findViewById<TextView>(R.id.cockpit_widget_signal_wifi_speed)
        assertEquals(View.VISIBLE, expandedSpeed.visibility)
        assertTrue("expanded speed is cut short", expandedSpeed.layout != null && expandedSpeed.layout.getEllipsisCount(0) == 0)
        save(expanded, "expanded-406x420")
    }
}
