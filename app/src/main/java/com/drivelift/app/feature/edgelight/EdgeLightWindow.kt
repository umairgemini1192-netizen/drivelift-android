package com.drivelift.app.feature.edgelight

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.os.Build
import android.os.PowerManager
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import com.drivelift.app.ui.Tokens

/**
 * Full-screen, non-touchable overlay window that draws the Edge Light perimeter above other apps.
 * Reuses the host service's existing window type (`TYPE_ACCESSIBILITY_OVERLAY` preferred,
 * `TYPE_APPLICATION_OVERLAY` fallback) with zero new permissions.
 */
class EdgeLightWindow(
    private val context: Context,
    private val windowType: Int,
    private val controller: EdgeLightController,
) {
    private val wm: WindowManager? = context.getSystemService(WindowManager::class.java)
    private var view: EdgeLightOverlayView? = null
    private var currentState = EdgeLightState()
    private var screenReceiver: BroadcastReceiver? = null

    val isShown: Boolean get() = view != null

    /** Observes screen on/off broadcasts so Edge Light stops when off and catches lock-screen wakes. */
    fun startScreenObserver() {
        if (screenReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        controller.onScreenInteractiveChanged(false)
                        remove()
                    }
                    Intent.ACTION_SCREEN_ON -> controller.onScreenInteractiveChanged(true)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (runCatching { context.registerReceiver(receiver, filter) }.isSuccess) {
            screenReceiver = receiver
        }
    }

    fun stopScreenObserver() {
        screenReceiver?.let { runCatching { context.unregisterReceiver(it) } }
        screenReceiver = null
    }

    fun createLayoutParams(): WindowManager.LayoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        windowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
    }

    fun update(state: EdgeLightState) {
        currentState = state
        val interactive = runCatching {
            context.getSystemService(PowerManager::class.java)?.isInteractive ?: true
        }.getOrDefault(true)
        if (!state.active || state.phase == EdgeLightPhase.IDLE || !interactive) {
            remove()
            return
        }
        val existing = view
        if (existing == null) {
            attach(state)
        } else {
            existing.setState(state)
        }
    }

    private fun attach(initialState: EdgeLightState) {
        val manager = wm ?: return
        val overlayView = EdgeLightOverlayView(context, controller).apply {
            setState(initialState)
        }
        if (runCatching { manager.addView(overlayView, createLayoutParams()) }.isSuccess) {
            view = overlayView
        }
    }

    fun remove() {
        val existing = view ?: return
        view = null
        existing.stop()
        runCatching { wm?.removeViewImmediate(existing) }
    }

    @SuppressLint("ViewConstructor")
    private class EdgeLightOverlayView(
        context: Context,
        private val controller: EdgeLightController,
    ) : View(context) {
        private val renderer = EdgeLightRenderer(context.resources.displayMetrics.density)
        private val fallbackCornerPx = Tokens.EdgeLight.FallbackCornerRadius.value * context.resources.displayMetrics.density
        private var state = EdgeLightState()
        private var running = false
        private val tick = object : Runnable {
            override fun run() {
                if (!running) return
                val updated = controller.refreshPhase()
                state = updated
                invalidate()
                if (updated.active && !updated.stillMode && updated.phase != EdgeLightPhase.IDLE) {
                    postDelayed(this, Tokens.EdgeLight.FRAME_MS)
                } else {
                    running = false
                }
            }
        }

        fun setState(next: EdgeLightState) {
            state = next
            invalidate()
            if (next.active && !next.stillMode && next.phase != EdgeLightPhase.IDLE) {
                if (!running) {
                    running = true
                    postOnAnimation(tick)
                }
            } else {
                stop()
            }
        }

        fun stop() {
            running = false
            removeCallbacks(tick)
        }

        override fun onDetachedFromWindow() {
            stop()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            if (!state.active || state.phase == EdgeLightPhase.IDLE) return
            val metrics = EdgeLightMetrics.fromWindowInsets(
                widthPx = width.toFloat(),
                heightPx = height.toFloat(),
                insets = rootWindowInsets,
                fallbackCornerPx = fallbackCornerPx,
            )
            renderer.draw(canvas, state, metrics)
        }
    }
}

/** Shared Compose preview canvas invoking the exact same [EdgeLightRenderer] as the overlay window. */
@Composable
fun EdgeLightPreviewCanvas(
    state: EdgeLightState,
    metrics: EdgeLightMetrics? = null,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current.density
    val renderer = remember(density) { EdgeLightRenderer(density) }
    val fallbackCornerPx = Tokens.EdgeLight.FallbackCornerRadius.value * density
    Canvas(modifier = modifier) {
        val resolved = metrics ?: EdgeLightMetrics(
            widthPx = size.width,
            heightPx = size.height,
            topLeftRadiusPx = fallbackCornerPx,
            topRightRadiusPx = fallbackCornerPx,
            bottomRightRadiusPx = fallbackCornerPx,
            bottomLeftRadiusPx = fallbackCornerPx,
        )
        drawIntoCanvas { canvas ->
            renderer.draw(canvas.nativeCanvas, state, resolved)
        }
    }
}
