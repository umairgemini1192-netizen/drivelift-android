package com.drivelift.app.feature.cockpit

import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.R
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidget
import com.drivelift.app.feature.cockpit.widget.WidgetSizeVariant
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Owner follow-up after PR #107 (issue #14, 27 November 2026):
 * 1. The widget clock digits are enlarged to fill the left block above the date and status pill
 *    in every size (4x2, 4x3, 5x3, 4x4, expanded) with zero clipping.
 * 2. The 4x3 widget keeps even, slightly tighter gaps between the clock row, chips row, action
 *    buttons and app dock: spare height is shared by two edge spacers and the three row gaps.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CockpitWidgetClockAndSpacingTest {

    private val app: DriveLiftApp get() = ApplicationProvider.getApplicationContext()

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

    private fun inflateAndLayout(variant: WidgetSizeVariant, widthDp: Float, heightDp: Float): Pair<View, Float> {
        val density = app.resources.displayMetrics.density.coerceAtLeast(2f)
        val widthPx = (widthDp * density).roundToInt()
        val heightPx = (heightDp * density).roundToInt()
        val container = FrameLayout(app)
        val inflated = CockpitGlanceWidget.buildPreviewRemoteViewsForVariant(app, variant, nowMs = widgetPreviewNowMs()).apply(app, container)
        inflated.findViewById<TextView>(R.id.cockpit_widget_time)?.text = "12:14"
        inflated.findViewById<TextView>(R.id.cockpit_widget_ampm)?.text = "AM"
        inflated.findViewById<TextView>(R.id.cockpit_widget_date)?.text = "Thu · Nov 26"
        inflated.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
        )
        inflated.layout(0, 0, widthPx, heightPx)
        return inflated to density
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

    @Test
    fun clockDigitsAreEnlargedAndFillTheLeftBlockWithoutClipping() {
        // variant, widget size in dp, minimum clock size in sp, minimum share of the left column width.
        data class Case(val variant: WidgetSizeVariant, val w: Float, val h: Float, val minSp: Float, val minFill: Float)
        for (case in listOf(
            Case(WidgetSizeVariant.COMPACT, 276f, 140f, 21f, 0.25f),
            Case(WidgetSizeVariant.NORMAL, 276f, 220f, 34f, 0.45f),
            Case(WidgetSizeVariant.NORMAL, 276f, 270f, 34f, 0.45f),
            Case(WidgetSizeVariant.NORMAL, 345f, 220f, 34f, 0.35f),
            Case(WidgetSizeVariant.TALL, 276f, 310f, 34f, 0.45f),
            Case(WidgetSizeVariant.EXPANDED, 360f, 390f, 42f, 0.45f),
        )) {
            val label = "${case.variant} ${case.w.toInt()}x${case.h.toInt()}dp"
            val (root, density) = inflateAndLayout(case.variant, case.w, case.h)
            val time = root.findViewById<TextView>(R.id.cockpit_widget_time)
            val ampm = root.findViewById<TextView>(R.id.cockpit_widget_ampm)
            val clockColumn = root.findViewById<View>(R.id.cockpit_widget_clock_row)
            val topRow = root.findViewById<View>(R.id.cockpit_widget_top_row)

            val sp = time.textSize / density
            assertTrue("$label clock is ${sp}sp, expected at least ${case.minSp}sp", sp >= case.minSp - 0.1f)

            // Zero clipping: the full digit string fits in the clock view, horizontally and vertically.
            val textWidth = time.paint.measureText(time.text.toString())
            val innerWidth = time.width - time.paddingLeft - time.paddingRight
            assertTrue("$label digits clipped: text ${textWidth}px in ${innerWidth}px", innerWidth + 1 >= textWidth)
            val fm = time.paint.fontMetrics
            val innerHeight = time.height - time.paddingTop - time.paddingBottom
            assertTrue(
                "$label digits clipped vertically: ${fm.bottom - fm.top}px in ${innerHeight}px",
                innerHeight + 1 >= (fm.descent - fm.ascent),
            )

            // The AM/PM pill stays inside the left column, so it never runs into the rings.
            val columnRight = leftInRoot(clockColumn, root) + clockColumn.width
            assertTrue(
                "$label AM/PM pill overflows the clock column",
                leftInRoot(ampm, root) + ampm.width <= columnRight,
            )
            // The clock column stays inside Row 1.
            assertTrue(
                "$label clock column overflows Row 1",
                topInRoot(clockColumn, root) + clockColumn.height <= topInRoot(topRow, root) + topRow.height + 1,
            )

            val fill = time.width.toFloat() / clockColumn.width.toFloat()
            assertTrue("$label clock fills only ${(fill * 100).toInt()}% of the left block", fill >= case.minFill)
        }
    }

    @Test
    fun normalWidgetRowGapsAreEvenAndTighterWithEdgeSpacers() {
        for (heightDp in listOf(220f, 245f, 270f)) {
            val (root, density) = inflateAndLayout(WidgetSizeVariant.NORMAL, 276f, heightDp)
            val content = root.findViewById<View>(R.id.cockpit_widget_content)
            val topSpacer = root.findViewById<View>(R.id.cockpit_widget_edge_spacer_top)
            val bottomSpacer = root.findViewById<View>(R.id.cockpit_widget_edge_spacer_bottom)
            val topRow = root.findViewById<View>(R.id.cockpit_widget_top_row)
            val chips = root.findViewById<View>(R.id.cockpit_widget_chips_row)
            val controls = root.findViewById<View>(R.id.cockpit_widget_controls_row)
            val dock = root.findViewById<View>(R.id.cockpit_widget_dock_container)
            // All of these are direct children of the content column.
            for (v in listOf(topSpacer, bottomSpacer, topRow, chips, controls, dock)) {
                assertTrue("${heightDp}dp: rows must be direct children of the content column", v.parent === content)
            }

            val gaps = listOf(
                topSpacer.height,
                chips.top - topRow.bottom,
                controls.top - chips.bottom,
                dock.top - controls.bottom,
                bottomSpacer.height,
            )
            val label = "${heightDp}dp gaps ${gaps.map { it / density }}dp"
            assertTrue("$label must not be negative", gaps.all { it >= 0 })
            assertTrue("$label must be even (within 2px)", gaps.max() - gaps.min() <= 2)
            // Before this change the three row gaps took all spare height (about 19dp each at 270dp).
            assertTrue("$label row gaps must stay at or below 15dp", gaps.max() <= (15f * density).roundToInt())

            // Zero clipping: the dock ends inside the content column.
            assertTrue(
                "${heightDp}dp dock clips the bottom",
                dock.bottom <= content.height - content.paddingBottom,
            )
            assertTrue("${heightDp}dp first row starts below the padding", abs(topRow.top - content.paddingTop - gaps[0]) <= 1)
        }
    }
}
