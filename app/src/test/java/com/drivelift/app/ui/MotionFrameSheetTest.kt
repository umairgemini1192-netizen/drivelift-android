package com.drivelift.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import android.graphics.BitmapFactory
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import android.os.Looper
import org.robolectric.Shadows.shadowOf

/**
 * Frame sheets for the shared motion kit (owner request, 23 December 2026 PKT): each effect is
 * captured at a few moments on the test clock and laid side by side in one image, labelled with
 * the time, so the motion can be judged before an APK. Written only with -PrecordScreenshots,
 * into the screenshot folder, so they show on the evidence sheets.
 *
 * The liquid waves are drawn with the still drawing at several times: on a phone with Android 13
 * or later the same waves move through the AGSL shader, which this JVM test does not run.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class MotionFrameSheetTest {

    @get:Rule
    val compose = createComposeRule()

    private val record = System.getProperty("roborazzi.test.record") == "true"
    private var entrancesBefore = true

    @Before
    fun playEntrances() {
        entrancesBefore = MotionKit.playEntrances
        MotionKit.playEntrances = true
    }

    @After
    fun restore() {
        MotionKit.playEntrances = entrancesBefore
    }

    @Test
    fun dashboardEntrance() = frames("dashboard-entrance", listOf(0, 120, 240, 420, 800)) {
        Column(Modifier.padding(Tokens.Small), verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
            LightFillCard(fraction = 0.62f, label = "62%", compact = true)
            DashboardVerticalPillBars(
                columns = listOf(0.3f, 0.8f, 0.5f, 0.95f, 0.4f).mapIndexed { i, f -> PillBarColumn("${i + 1}", f) },
                compact = true,
            )
            DashboardStatTile(value = "1.4 GB", label = "Freed")
        }
    }

    @Test
    fun loader() = frames("loader", listOf(100, 320, 450, 700, 950)) {
        Box(Modifier.padding(Tokens.Gutter)) { DriveLiftLoader() }
    }

    @Test
    fun successTick() = frames("success-tick", listOf(0, 100, 250, 450, 900), width = 220.dp) {
        val state = androidx.compose.runtime.remember { SuccessTickState().apply { show("Moved to Drive") } }
        Box(Modifier.size(220.dp, 200.dp)) { SuccessTickHost(state) { } }
    }

    /** Junk found (a square) flows into cleaning (a diamond) and its light starts to go round. */
    @Test
    fun stateShape() {
        val state = androidx.compose.runtime.mutableStateOf(ShapeState.YOUR_TURN)
        frames("state-shape", listOf(0, 100, 200, 420, 1000), width = 320.dp, before = { state.value = ShapeState.WORKING }) {
            Box(Modifier.size(320.dp), contentAlignment = Alignment.Center) {
                StateShape(state.value, description = state.value.name, contentKey = state.value) { Text(it.name, color = Color.White) }
            }
        }
    }

    @Test
    fun segmentedBars() = frames("segmented-bars", listOf(0, 250, 500, 750, 1000)) {
        Column(Modifier.width(220.dp).padding(Tokens.Small), verticalArrangement = Arrangement.spacedBy(Tokens.Medium)) {
            LightFillBar(fraction = 0.62f)
            LightFillBar(fraction = null)
        }
    }

    @Test
    fun shimmer() = frames("shimmer", listOf(0, 280, 560, 840, 1120)) {
        Box(Modifier.size(120.dp).padding(Tokens.Small).background(GlassPalette.Thumb).shimmer(active = true))
    }

    @Test
    fun navLight() {
        val tab = mutableIntStateOf(0)
        frames("nav-light", listOf(0, 80, 160, 280, 600), width = 360.dp, before = { tab.intValue = 2 }) {
            NavigationBar(modifier = Modifier.glassBar().navLight(tab.intValue, 4), containerColor = Color.Transparent) {
                listOf(Icons.Outlined.PhoneAndroid, Icons.Outlined.Cloud, Icons.Outlined.Devices, Icons.Outlined.SwapVert).forEachIndexed { i, icon ->
                    NavigationBarItem(selected = tab.intValue == i, onClick = {}, icon = { Icon(icon, contentDescription = null) })
                }
            }
        }
    }

    @Test
    fun liquidWaves() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            DriveLiftTheme {
                Column(Modifier.background(GlassPalette.ChartBacking).padding(Tokens.Small), verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                    listOf(0f, 0.6f, 1.2f, 1.8f, 2.4f).forEach { t ->
                        Text("${(t * 1000).toInt()} ms", color = Color.White)
                        Canvas(Modifier.fillMaxWidth().height(84.dp)) { drawLiquidWavesStill(t) }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(64)
        if (record) compose.onRoot().captureRoboImage("build/outputs/screenshots/motion-liquid-waves-standard.png")
    }

    /** Shows [content], captures it at each time in [times] (ms on the test clock) and saves one strip. */
    private fun frames(
        name: String,
        times: List<Int>,
        width: androidx.compose.ui.unit.Dp = 160.dp,
        before: () -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            DriveLiftTheme {
                Box(Modifier.width(width).background(GlassPalette.ChartBacking)) { content() }
            }
        }
        before()
        val shots = mutableListOf<Bitmap>()
        var now = 0L
        for (t in times) {
            val step = (t - now).coerceAtLeast(16L)
            // The test clock drives animations; the main looper's clock drives delays (the loader's).
            compose.mainClock.advanceTimeBy(step)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
            now += step
            if (record) {
                // Roborazzi draws the frozen frame, as the screenshot tests do; the frames are then laid side by side.
                val frame = File("build/tmp/motion-frames/$name-$t.png")
                compose.onRoot().captureRoboImage(frame.path)
                BitmapFactory.decodeFile(frame.path)?.let { shots += it }
                frame.delete()
            }
        }
        if (record && shots.isNotEmpty()) save(name, shots, times.map { "$it ms" })
    }

    private fun save(name: String, shots: List<Bitmap>, labels: List<String>) {
        val label = 40
        val gap = 12
        val w = shots.sumOf { it.width } + gap * (shots.size + 1)
        val h = shots.maxOf { it.height } + label + gap
        val strip = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(strip)
        canvas.drawColor(android.graphics.Color.rgb(8, 10, 22))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 26f
        }
        var x = gap
        shots.forEachIndexed { i, bmp ->
            canvas.drawText(labels.getOrElse(i) { "" }, x.toFloat(), 30f, paint)
            canvas.drawBitmap(bmp, x.toFloat(), label.toFloat(), null)
            x += bmp.width + gap
        }
        val file = File("build/outputs/screenshots/motion-$name-standard.png")
        file.parentFile?.mkdirs()
        file.outputStream().use { strip.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
