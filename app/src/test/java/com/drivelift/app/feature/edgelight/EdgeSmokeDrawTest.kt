package com.drivelift.app.feature.edgelight

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RenderNode
import androidx.compose.ui.graphics.toArgb
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The edge light's smoke drawn with Android's own graphics code: into a picture, the way Android 11
 * to 12L and the screenshots draw it, and through the Android 13 shader.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class EdgeSmokeDrawTest {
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

    private fun picture(argb: Int, seconds: Float = 10f): IntArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        EdgeSmoke(density = 1f).draw(Canvas(bitmap), shape, argb, seconds, strength = 1f)
        return IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
    }

    @Test
    fun everyPickedColourGetsTheSameClouds() {
        val first = picture(EdgeLightColorChoice.entries.first().color.toArgb())
        assertTrue("no thick smoke", first.maxOf { Color.alpha(it) } > 160)
        assertEquals("the middle is not clear", 0, Color.alpha(first[height / 2 * width + width / 2]))
        // On the corner's diagonal the 40 px arc passes 11.7 px in: nothing outside it, smoke inside.
        assertEquals("smoke sticks out of the rounded corner", 0, Color.alpha(first[8 * width + 8]))
        assertTrue("no smoke inside the rounded corner", Color.alpha(first[16 * width + 16]) > 60)
        for (choice in EdgeLightColorChoice.entries) {
            val wanted = choice.color.toArgb()
            val drawn = picture(wanted)
            val opacityDiffers = drawn.indices.maxOf { abs(Color.alpha(drawn[it]) - Color.alpha(first[it])) }
            assertTrue("${choice.label} has other clouds, by $opacityDiffers", opacityDiffers <= 2)
            // Where the smoke is thick enough to read its colour back, it is the picked one.
            val thickest = drawn.maxBy { Color.alpha(it) }
            assertEquals("${choice.label} red", Color.red(wanted).toFloat(), Color.red(thickest).toFloat(), 4f)
            assertEquals("${choice.label} green", Color.green(wanted).toFloat(), Color.green(thickest).toFloat(), 4f)
            assertEquals("${choice.label} blue", Color.blue(wanted).toFloat(), Color.blue(thickest).toFloat(), 4f)
        }
    }

    /** Records what [draw] draws on a hardware canvas, the kind a phone's screen has. */
    private fun onHardware(draw: (Canvas) -> Unit): RenderNode {
        val node = RenderNode("edge smoke").apply { setPosition(0, 0, width, height) }
        val canvas = node.beginRecording()
        try {
            assertTrue("not a hardware canvas, so the shader would not be used", canvas.isHardwareAccelerated)
            draw(canvas)
        } finally {
            node.endRecording()
        }
        return node
    }

    /**
     * The test engine carries Android 12's shader compiler, one version older than the shader needs.
     * It spells two things differently, so those two are translated here and nothing else is.
     */
    @Test
    fun theAndroid13ShaderCompilesAndTakesEverySetting() {
        // Android 13 takes a colour only where the shader marks one. The test engine cannot tell.
        assertTrue("the colour is not marked", "layout(color) uniform half4 accent;" in EDGE_SMOKE_AGSL)
        val olderSpelling = EDGE_SMOKE_AGSL
            .replace("layout(color) uniform", "uniform")
            .replace("clouds.eval(", "sample(clouds, ")

        // Throws with the compiler's own message when the shader text is wrong. The app would
        // quietly use the grid instead, so nothing else would notice.
        val shader = EdgeSmokeShader(olderSpelling)
        // A setting the shader does not know, or one of the wrong size, throws here.
        val node = onHardware { canvas ->
            shader.draw(
                canvas = canvas,
                shape = shape,
                color = EdgeLightColorChoice.CORAL.color.toArgb(),
                seconds = 10f,
                strength = 1f,
                sweep = EdgeSmokeSweep(head = 0.25f, trail = 0.4f),
            )
        }
        assertTrue(node.hasDisplayList())
    }

    /** The test engine refuses the app's own spelling, so here it stands for a phone that does. */
    @Test
    fun aPhoneThatRefusesTheShaderStillShowsTheSmoke() {
        val smoke = EdgeSmoke(density = 1f)
        repeat(2) { frame ->
            val node = onHardware { canvas ->
                smoke.draw(canvas, shape, EdgeLightColorChoice.CORAL.color.toArgb(), seconds = 10f + frame, strength = 1f)
            }
            assertTrue("nothing was drawn", node.hasDisplayList())
        }
    }
}
