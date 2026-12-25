package com.drivelift.app.feature.edgelight

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.hardware.input.InputManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.core.content.ContextCompat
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

    /** Where each new light gets its smoke. A test puts one in that it can watch. */
    internal var smokeLoop: (Context, onReady: () -> Unit) -> EdgeSmokeLoop = EdgeSmokeLoop::inBackground

    /**
     * Observes screen on/off broadcasts so Edge Light stops when off and catches lock-screen wakes,
     * and Battery Saver, so the smoke holds still or drifts again as soon as it changes.
     */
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
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> controller.onMotionSettingsChanged()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        if (runCatching { ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED) }.isSuccess) {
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
        // FLAG_NOT_TOUCHABLE alone is enough for the accessibility overlay, which Android trusts. An
        // ordinary overlay must also stay below Android's opacity limit, or since Android 12 every
        // touch under it is dropped, over the whole screen, for as long as the light is on.
        if (windowType == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        ) {
            val limit = runCatching {
                context.getSystemService(InputManager::class.java)?.maximumObscuringOpacityForTouch
            }.getOrNull()?.takeIf { it > 0f } ?: Tokens.EdgeLight.TOUCH_THROUGH_OPACITY
            alpha = limit.coerceAtMost(1f)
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
        val overlayView = EdgeLightOverlayView(context, controller, smokeLoop).apply {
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
        smokeLoop: (Context, onReady: () -> Unit) -> EdgeSmokeLoop,
    ) : View(context) {
        private val renderer = EdgeLightRenderer(
            density = context.resources.displayMetrics.density,
            smokeLoop = smokeLoop(context, ::onSmokeReady),
        )
        private val fallbackCornerPx = Tokens.EdgeLight.FallbackCornerRadius.value * context.resources.displayMetrics.density
        private var state = EdgeLightState()
        private var metrics: EdgeLightMetrics? = null
        private var metricsInsets: WindowInsets? = null
        private var framePosted = false
        private var lastFrameAtMs = 0L

        /**
         * The one place a redraw comes from, so however often progress changes there are never more
         * than 30 a second. Asks for the next frame only while something on screen moves.
         */
        private val frame = Runnable {
            framePosted = false
            lastFrameAtMs = SystemClock.uptimeMillis()
            state = controller.refreshPhase()
            invalidate()
            if (state.active && !state.stillMode) postFrame()
        }

        private fun postFrame() {
            if (framePosted) return
            framePosted = true
            val sinceLast = SystemClock.uptimeMillis() - lastFrameAtMs
            postDelayed(frame, (Tokens.EdgeLight.FRAME_MS - sinceLast).coerceIn(0L, Tokens.EdgeLight.FRAME_MS))
        }

        /** A moving light draws the new picture on its next frame. A still one has none coming. */
        private fun onSmokeReady() {
            if (state.stillMode) invalidate()
        }

        fun setState(next: EdgeLightState) {
            state = next
            if (next.active) postFrame() else stop()
        }

        fun stop() {
            framePosted = false
            removeCallbacks(frame)
            renderer.free()
        }

        override fun onDetachedFromWindow() {
            stop()
            super.onDetachedFromWindow()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            metrics = null
        }

        override fun onDraw(canvas: Canvas) {
            if (!state.active || state.phase == EdgeLightPhase.IDLE) return
            renderer.draw(canvas, state, currentMetrics())
        }

        /** The screen's corners and camera cutout, read again only when Android reports new ones. */
        private fun currentMetrics(): EdgeLightMetrics {
            val insets = rootWindowInsets
            metrics?.takeIf { insets == metricsInsets }?.let { return it }
            return EdgeLightMetrics.fromWindowInsets(
                widthPx = width.toFloat(),
                heightPx = height.toFloat(),
                insets = insets,
                fallbackCornerPx = fallbackCornerPx,
            ).also {
                metrics = it
                metricsInsets = insets
            }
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
    val context = LocalContext.current
    val renderer = remember(density, context) { EdgeLightRenderer(density, EdgeSmokeLoop.atOnce(context)) }
    DisposableEffect(renderer) { onDispose { renderer.free() } }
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
