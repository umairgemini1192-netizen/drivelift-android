package com.drivelift.app.feature.edgelight

import android.content.Context
import android.graphics.Bitmap
import android.os.Looper
import android.os.PowerManager
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.editor.ActiveEditorExport
import java.util.Locale
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Which picture of the smoke loop is shown when, and what becomes of its bitmaps (owner request,
 * 25 December 2026). How the pictures are drawn is in [EdgeSmokeDrawTest].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class EdgeSmokeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Holds work until the test lets it run, like a busy background thread. */
    private class Held : Executor {
        val waiting = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) {
            waiting.addLast(command)
        }
        fun runAll() {
            while (waiting.isNotEmpty()) waiting.removeFirst().run()
        }
    }

    /** Stands in for the files: remembers what was read and every bitmap it made. */
    private class Pictures {
        val read = mutableListOf<Int>()
        val made = mutableListOf<Bitmap>()
        fun next(frame: Int, reuse: Bitmap?): Bitmap {
            read += frame
            return reuse ?: Bitmap.createBitmap(4, 8, Bitmap.Config.ARGB_8888).also { made += it }
        }
        fun allFreed() = made.isNotEmpty() && made.all { it.isRecycled }
    }

    private fun light(elapsedMs: Long, still: Boolean = false) =
        EdgeLightState(active = true, phase = EdgeLightPhase.SMOKY_DRIFT, elapsedMs = elapsedMs, stillMode = still)

    @Test
    fun theLoopRunsAtThirtyPicturesASecondAndStartsAgainAfterEightSeconds() {
        assertEquals(0, edgeSmokeFrame(light(0L)))
        assertEquals(0, edgeSmokeFrame(light(33L)))
        assertEquals(1, edgeSmokeFrame(light(34L)))
        assertEquals(30, edgeSmokeFrame(light(1_000L)))
        assertEquals(239, edgeSmokeFrame(light(7_999L)))
        assertEquals(0, edgeSmokeFrame(light(8_000L)))
        assertEquals(1, edgeSmokeFrame(light(8_034L)))
        assertEquals("a day in", 45, edgeSmokeFrame(light(86_400_000L + 1_500L)))
        assertEquals("a clock that went back", 0, edgeSmokeFrame(light(-50L)))
        assertEquals((0 until 240).toList(), (0 until 240).map { edgeSmokeFrame(light(it * 1000L / 30L + 1L)) })
    }

    @Test
    fun aStillLightAlwaysShowsPicture120() {
        for (elapsedMs in listOf(0L, 33L, 5_000L, 3_600_000L)) {
            assertEquals(120, edgeSmokeFrame(light(elapsedMs, still = true)))
        }
    }

    @Test
    fun everyPictureIsInTheAppWhateverThePhonesLanguage() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"))
            val wanted = (0 until EDGE_SMOKE_FRAMES).map { edgeSmokeAsset(it).substringAfter('/') }
            assertEquals("smoke_007.webp", wanted[7])
            assertEquals(wanted, context.assets.list("edge_smoke")!!.sorted())
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun theLoopHasNoSeam() {
        fun pixels(frame: Int): IntArray {
            val loop = EdgeSmokeLoop.atOnce(context)
            val picture = loop.frame(frame)!!
            assertEquals(448, picture.width)
            assertEquals(1994, picture.height)
            return IntArray(448 * 1994).also {
                picture.getPixels(it, 0, 448, 0, 0, 448, 1994)
                loop.free()
            }
        }
        fun step(from: Int, to: Int): Double {
            val a = pixels(from)
            val b = pixels(to)
            return a.indices.sumOf { abs((a[it] and 0xFF) - (b[it] and 0xFF)).toDouble() } / a.size
        }
        val within = step(119, 120)
        val across = step(239, 0)
        assertTrue("the smoke stands still", within > 0.0)
        assertTrue("the loop jumps where it starts again: $across, elsewhere $within", across < within * 2)
    }

    @Test
    fun aLatePictureLeavesTheLastOneUp() {
        val reader = Held()
        val pictures = Pictures()
        val loop = EdgeSmokeLoop(reader, Runnable::run, pictures::next)
        assertNull("nothing is read yet", loop.frame(0))
        reader.runAll()
        val first = loop.frame(1)
        assertSame(pictures.made.single(), first)

        // Picture 1 is still being read. The ones that pass meanwhile are skipped, not queued up.
        for (wanted in 2..6) assertSame(first, loop.frame(wanted))
        assertEquals(1, reader.waiting.size)
        reader.runAll()
        assertNotSame(first, loop.frame(7))
        reader.runAll()
        assertEquals(listOf(0, 1, 7), pictures.read)
    }

    @Test
    fun threeBitmapsServeTheWholeLoopAndNoneIsWrittenWhileItIsOnScreen() {
        val reader = Held()
        val made = mutableSetOf<Bitmap>()
        val onScreen = ArrayDeque<Bitmap>()
        val loop = EdgeSmokeLoop(reader, Runnable::run, read = { _, reuse ->
            assertFalse("overwrites a picture that may still be on screen", reuse != null && reuse in onScreen)
            (reuse ?: Bitmap.createBitmap(4, 8, Bitmap.Config.ARGB_8888)).also { made += it }
        })
        for (wanted in 0 until 2 * EDGE_SMOKE_FRAMES) {
            loop.frame(wanted % EDGE_SMOKE_FRAMES)?.let { onScreen.addLast(it) }
            while (onScreen.size > 2) onScreen.removeFirst()
            reader.runAll()
        }
        assertEquals(3, EdgeSmokeLoop.MAX_BITMAPS)
        assertEquals(EdgeSmokeLoop.MAX_BITMAPS, made.size)
        assertEquals(EdgeSmokeLoop.MAX_BITMAPS, loop.bitmapCount)
        loop.free()
        assertEquals(0, loop.bitmapCount)
        assertTrue("a bitmap was kept", made.all { it.isRecycled })
    }

    @Test
    fun aPictureStillBeingReadIsFreedWhenItArrives() {
        val reader = Held()
        val pictures = Pictures()
        var ready = 0
        val loop = EdgeSmokeLoop(reader, Runnable::run, pictures::next, onReady = { ready++ })
        for (wanted in 0..3) {
            loop.frame(wanted)
            reader.runAll()
        }
        loop.frame(4)
        val readyBefore = ready
        loop.free()
        reader.runAll()
        assertTrue("a bitmap was kept", pictures.allFreed())
        assertEquals("a light that is off was asked to draw", readyBefore, ready)

        // The same loop works again for the next light.
        loop.frame(5)
        reader.runAll()
        assertFalse(loop.frame(5)!!.isRecycled)
        loop.free()
        assertTrue(pictures.allFreed())
    }

    @Test
    fun aPictureThatCannotBeReadKeepsTheLastOneAndDoesNotStopTheLoop() {
        val pictures = Pictures()
        val loop = EdgeSmokeLoop(Runnable::run, Runnable::run, read = { frame, reuse ->
            if (frame == 1) error("broken file") else pictures.next(frame, reuse)
        })
        val first = loop.frame(0)
        assertSame(first, loop.frame(1))
        assertNotSame(first, loop.frame(2))
        loop.free()
        assertTrue(pictures.allFreed())
    }

    /** The overlay as the services run it, with a loop the test can watch. */
    @Test
    fun theWindowReadsOneStillPictureAndFreesEverythingWhenTheLightOrScreenGoesOff() {
        val power = shadowOf(context.getSystemService(PowerManager::class.java))
        val main = shadowOf(Looper.getMainLooper())
        val pictures = Pictures()
        val controller = EdgeLightController(
            context = context,
            prefs = EdgeLightPrefs(context),
            batteryDetailsFlow = MutableStateFlow(BatteryDetails.Unknown),
            editorExportFlow = MutableStateFlow<ActiveEditorExport?>(null),
        )
        val loops = mutableListOf<EdgeSmokeLoop>()
        val window = EdgeLightWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, controller)
        window.smokeLoop = { _, onReady ->
            EdgeSmokeLoop(Runnable::run, Runnable::run, pictures::next, onReady).also { loops += it }
        }

        for (turnOff in listOf<() -> Unit>(
            { window.update(EdgeLightState()) },
            { power.setIsInteractive(false); window.update(light(0L)) },
        )) {
            power.setIsInteractive(true)
            window.update(light(0L, still = true))
            assertTrue(window.isShown)
            val loop = loops.last()
            loop.frame(edgeSmokeFrame(light(0L, still = true)))
            assertEquals(1, loop.bitmapCount)
            turnOff()
            main.idle()
            assertFalse(window.isShown)
            assertEquals(0, loop.bitmapCount)
            assertTrue("a bitmap outlived the light", pictures.allFreed())
        }
        assertEquals("each light has its own loop", 2, loops.size)
    }

    @Test
    fun aStillLightReadsItsPictureOnce() {
        val pictures = Pictures()
        val renderer = EdgeLightRenderer(1f, EdgeSmokeLoop(Runnable::run, Runnable::run, pictures::next))
        val metrics = EdgeLightMetrics(
            widthPx = 90f,
            heightPx = 200f,
            topLeftRadiusPx = 8f,
            topRightRadiusPx = 8f,
            bottomRightRadiusPx = 8f,
            bottomLeftRadiusPx = 8f,
        )
        val canvas = android.graphics.Canvas(Bitmap.createBitmap(90, 200, Bitmap.Config.ARGB_8888))
        for (elapsedMs in listOf(0L, 100L, 5_000L, 60_000L)) renderer.draw(canvas, light(elapsedMs, still = true), metrics)
        assertEquals(listOf(120), pictures.read)
        renderer.free()
        assertTrue(pictures.allFreed())
    }
}
