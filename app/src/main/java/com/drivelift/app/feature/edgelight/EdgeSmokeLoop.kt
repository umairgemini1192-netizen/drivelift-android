package com.drivelift.app.feature.edgelight

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.concurrent.Executor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

/*
 * The owner's smoke loop (assets/edge_smoke): 240 pictures that repeat without a seam every 8
 * seconds. Each is 448 x 1994, two pictures stacked: how opaque the smoke is above, how light it is
 * below. EdgeSmoke.kt turns one into smoke in the light's colour.
 */

internal const val EDGE_SMOKE_FRAMES = 240
internal const val EDGE_SMOKE_FPS = 30

/** The one picture shown while nothing may move. */
internal const val EDGE_SMOKE_STILL_FRAME = 120

/** Which picture of the loop belongs to this moment. A still light always shows the same one. */
internal fun edgeSmokeFrame(state: EdgeLightState): Int =
    if (state.stillMode) {
        EDGE_SMOKE_STILL_FRAME
    } else {
        (state.elapsedMs.coerceAtLeast(0L) * EDGE_SMOKE_FPS / 1000L % EDGE_SMOKE_FRAMES).toInt()
    }

/** Not String.format: that writes the number in the phone's own digits, which no file name has. */
internal fun edgeSmokeAsset(frame: Int): String = "edge_smoke/smoke_${frame.toString().padStart(3, '0')}.webp"

/**
 * Reads the loop one picture at a time into at most [MAX_BITMAPS] bitmaps, which it uses again and
 * again. Call it from the thread that draws. The pictures are read on [reader], and [frame] never
 * waits for one: until the picture asked for is ready, the last one stays.
 */
internal class EdgeSmokeLoop(
    private val reader: Executor,
    private val main: Executor,
    /** Reads a picture, into the given bitmap when there is one. Null when it cannot be read. */
    private val read: (frame: Int, reuse: Bitmap?) -> Bitmap?,
    /** A new picture is ready to draw. */
    private val onReady: () -> Unit = {},
) {
    private class Slot(var bitmap: Bitmap? = null, var frame: Int = -1)

    private val slots = ArrayList<Slot>(MAX_BITMAPS)
    private var newest: Slot? = null

    /** Handed out by the last two draws. The graphics thread may still be reading either one. */
    private var drawn: Slot? = null
    private var drawnBefore: Slot? = null
    private var reading: Slot? = null

    val bitmapCount: Int get() = slots.count { it.bitmap != null }

    /** The newest picture there is, or null before the first. Starts reading [wanted] if it is another. */
    fun frame(wanted: Int): Bitmap? {
        takeNewest()
        if (reading == null && newest?.frame != wanted) startReading(wanted)
        takeNewest()
        return drawn?.bitmap
    }

    private fun takeNewest() {
        val next = newest ?: return
        if (next === drawn) return
        drawnBefore = drawn
        drawn = next
    }

    private fun startReading(wanted: Int) {
        val slot = slots.firstOrNull { it !== drawn && it !== drawnBefore } ?: Slot().also { slots += it }
        reading = slot
        val reuse = slot.bitmap
        reader.execute {
            val picture = runCatching { read(wanted, reuse) }
                .onFailure { Log.w(TAG, "Picture $wanted not read: ${it.javaClass.simpleName}") }
                .getOrNull()
            main.execute { finishReading(slot, wanted, picture) }
        }
    }

    private fun finishReading(slot: Slot, frame: Int, picture: Bitmap?) {
        if (reading !== slot) {
            // The light went off meanwhile, so this bitmap was left for here to free.
            slot.bitmap?.recycle()
            picture?.recycle()
            return
        }
        reading = null
        if (picture == null) return
        if (slot.bitmap !== picture) slot.bitmap?.recycle()
        slot.bitmap = picture
        slot.frame = frame
        newest = slot
        onReady()
    }

    /** Lets go of every bitmap. One that is being read into right now is freed as soon as that ends. */
    fun free() {
        for (slot in slots) if (slot !== reading) slot.bitmap?.recycle()
        slots.clear()
        newest = null
        drawn = null
        drawnBefore = null
        reading = null
    }

    companion object {
        /** One being read into, one being drawn, and the one before it. */
        const val MAX_BITMAPS = 3
        private const val TAG = "EdgeSmoke"

        /** For the light itself: reads off the main thread. */
        fun inBackground(context: Context, onReady: () -> Unit): EdgeSmokeLoop = EdgeSmokeLoop(
            reader = Dispatchers.Default.asExecutor(),
            main = ContextCompat.getMainExecutor(context),
            read = EdgeSmokeReader(context.assets)::read,
            onReady = onReady,
        )

        /** For a single picture, such as a preview or a screenshot: reads it on the spot. */
        fun atOnce(context: Context): EdgeSmokeLoop = EdgeSmokeLoop(
            reader = Runnable::run,
            main = Runnable::run,
            read = EdgeSmokeReader(context.assets)::read,
        )
    }
}

private class EdgeSmokeReader(private val assets: AssetManager) {
    fun read(frame: Int, reuse: Bitmap?): Bitmap? {
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
            inBitmap = reuse
        }
        return assets.open(edgeSmokeAsset(frame)).use { BitmapFactory.decodeStream(it, null, options) }
    }
}
