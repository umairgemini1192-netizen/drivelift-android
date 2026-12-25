package com.drivelift.app.feature.edgelight

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RenderNode
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import kotlin.math.abs
import kotlin.math.min
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The smoke drawn by Android's own graphics code from the real loop, on the oldest Android and a new one.
 * It needs the app's files and nothing else, so the app itself does not start: on Android 11 its
 * start-up asks for a permission that the test engine does not grant.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30, 34], application = Application::class)
class EdgeSmokeDrawTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** The size of the loop's own pictures, so each pixel can be worked out from one of theirs. */
    private val width = 448
    private val height = 997
    private val shape = EdgeSmokeShape(
        width = width.toFloat(),
        height = height.toFloat(),
        topLeft = 40f,
        topRight = 40f,
        bottomRight = 40f,
        bottomLeft = 40f,
    )
    private val loop = EdgeSmokeLoop.atOnce(context)
    private val smoke = EdgeSmoke(loop)

    @After
    fun free() = smoke.free()

    private fun picture(
        argb: Int,
        frame: Int = 120,
        strength: Float = 1f,
        sweep: EdgeSmokeSweep = EdgeSmokeSweep.ALL_ROUND,
        on: Int = Color.TRANSPARENT,
    ): IntArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(on)
        smoke.draw(Canvas(bitmap), shape, argb, frame, strength, sweep)
        return IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
    }

    /** The picture at column [x], between its rows, the way Android smooths it: 0 to 1. */
    private fun IntArray.between(x: Int, row: Float): Float {
        val above = row.toInt()
        val share = row - above
        val below = min(above + 1, size / width - 1)
        return ((this[above * width + x] and 0xFF) * (1f - share) + (this[below * width + x] and 0xFF) * share) / 255f
    }

    private fun channels(argb: Int) = listOf(Color.red(argb), Color.green(argb), Color.blue(argb))

    @Test
    fun everyColourIsTheApprovedFormulaPixelForPixel() {
        for (frame in listOf(0, 120)) {
            val sheet = IntArray(width * height * 2)
            loop.frame(frame)!!.getPixels(sheet, 0, width, 0, 0, width, height * 2)
            for (choice in EdgeLightColorChoice.entries) {
                val color = choice.color.toArgb()
                // Over a mid grey, so both the smoke's colour and its opacity count.
                val drawn = picture(color, frame, on = Color.rgb(90, 90, 90))
                var worst = 0f
                var total = 0.0
                var count = 0
                for (y in 45 until height - 45 step 3) {
                    for (x in 0 until width step 3) {
                        // Each half is read from half a row inside the line where the two meet.
                        val down = (y + 0.5f) * (height - 0.5f) / height
                        val a = sheet.between(x, down - 0.5f)
                        val light = 0.4f + 1.1f * sheet.between(x, height + down)
                        val alpha = 0.86f * a
                        val wanted = channels(color).map { channel ->
                            val c = channel / 255f
                            val lit = c * min(light, 1f) + (1f - c) * (light - 1f).coerceIn(0f, 1f) * 0.9f
                            90f * (1f - alpha) + 255f * min(lit * 0.94f * a, alpha)
                        }
                        val got = channels(drawn[y * width + x])
                        for (i in 0..2) {
                            val off = abs(got[i] - wanted[i])
                            worst = maxOf(worst, off)
                            total += off
                            count++
                        }
                    }
                }
                val what = "${choice.label}, picture $frame"
                assertTrue("$what is off by ${total / count} on average", total / count < 1.0)
                assertTrue("$what is off by $worst at worst", worst <= 4f)
            }
        }
    }

    @Test
    fun theSmokeFillsTheScreenUpToItsRoundedCorners() {
        val drawn = picture(EdgeLightColorChoice.CORAL.color.toArgb())
        assertTrue("no thick smoke", drawn.maxOf { Color.alpha(it) } > 160)
        // On the corner's diagonal the 40 px arc passes 11.7 px in: nothing outside it, smoke inside.
        for ((x, y) in listOf(8 to 8, width - 9 to 8, 8 to height - 9, width - 9 to height - 9)) {
            assertEquals("smoke sticks out of the corner at $x, $y", 0, Color.alpha(drawn[y * width + x]))
        }
        val bottomLeft = drawn[(height - 17) * width + 16]
        assertTrue("no smoke inside the rounded corner", Color.alpha(bottomLeft) > 0)
        for (y in listOf(0, height - 1)) {
            val row = (60 until width - 60).map { Color.alpha(drawn[y * width + it]) }
            assertTrue("row $y mixes in the other half of the picture", row.max() < 0.87f * 255f)
        }
    }

    @Test
    fun theSmokeFadesWithItsStrength() {
        val full = picture(EdgeLightColorChoice.CYAN.color.toArgb())
        for (strength in listOf(0.25f, 0.5f)) {
            val part = picture(EdgeLightColorChoice.CYAN.color.toArgb(), strength = strength)
            val off = full.indices.maxOf { abs(Color.alpha(part[it]) - strength * Color.alpha(full[it])) }
            assertTrue("at $strength the opacity is off by $off", off <= 2f)
        }
        assertEquals(0, picture(EdgeLightColorChoice.CYAN.color.toArgb(), strength = 0f).maxOf { Color.alpha(it) })
    }

    @Test
    fun smokeComesUpAsTheRingLands() {
        val risen = EdgeLightState(active = true, phase = EdgeLightPhase.SMOKY_DRIFT, phaseElapsedMs = 1_000L)
        val atLanding = risen.copy(phaseElapsedMs = 0L)
        assertTrue(edgeSmokeStrength(atLanding) in 0.05f..0.95f)
        assertEquals(1f, edgeSmokeStrength(risen), 0f)

        val color = EdgeLightColorChoice.CORAL.color.toArgb()
        val full = picture(color, strength = edgeSmokeStrength(risen)).sumOf { Color.alpha(it) }
        val landing = picture(color, strength = edgeSmokeStrength(atLanding)).sumOf { Color.alpha(it) }
        assertTrue("the smoke starts at full size", landing < full * 0.6f)
    }

    @Test
    fun aMessageLightsOnlyTheSidesItIsPassing() {
        // The light is halfway down the right side with a short trail behind it.
        val sweep = EdgeSmokeSweep(head = 0.25f, trail = 0.15f)
        val color = EdgeLightColorChoice.GREEN.color.toArgb()
        val full = picture(color)
        val part = picture(color, sweep = sweep)
        var lit = 0
        for (y in 0 until height step 5) {
            for (x in 0 until width step 5) {
                val dx = x + 0.5f - width / 2f
                val dy = y + 0.5f - height / 2f
                // The very middle turns too fast from pixel to pixel to compare.
                if (dx * dx + dy * dy < 100f * 100f) continue
                val behind = (sweep.head - EdgeSmokeSweep.turnOf(dx, dy) + 1f) % 1f
                val got = Color.alpha(part[y * width + x])
                val wanted = Color.alpha(full[y * width + x]) * sweep.light(behind)
                assertEquals("at $x, $y, $behind behind the light", wanted, got.toFloat(), 8f)
                if (got > 60) lit++
                if (dx < 0f || dy > 10f) assertEquals("smoke on the wrong side at $x, $y", 0, got)
            }
        }
        assertTrue("no smoke behind the light", lit > 20)
    }

    /** The kind of canvas a phone's screen has. */
    @Test
    fun theSameDrawingIsTakenByAHardwareCanvas() {
        val node = RenderNode("edge smoke").apply { setPosition(0, 0, width, height) }
        val canvas = node.beginRecording()
        try {
            assertTrue("not a hardware canvas", canvas.isHardwareAccelerated)
            smoke.draw(
                canvas = canvas,
                shape = shape,
                color = EdgeLightColorChoice.CORAL.color.toArgb(),
                frame = 7,
                strength = 0.8f,
                sweep = EdgeSmokeSweep(head = 0.25f, trail = 0.4f),
            )
        } finally {
            node.endRecording()
        }
        assertTrue(node.hasDisplayList())
    }
}
