package com.drivelift.app.feature.cockpit.ui

import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import com.drivelift.app.Graph
import com.drivelift.app.ui.LocalReducedMotion
import com.drivelift.app.ui.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive

/**
 * Frame limits for the island's moving graphics (owner request, 18 December 2026: more
 * animation, but robust). The display runs at up to 120 Hz; these never redraw faster than this.
 */
internal object IslandMotion {
    /** The charging wave, the media bars and the download comet. */
    const val SMOOTH_FPS = Tokens.Cockpit.ISLAND_SMOOTH_FPS

    /** Slow glows and pulses (heat, low battery, prayer). */
    const val GLOW_FPS = Tokens.Cockpit.ISLAND_GLOW_FPS

    /** Milliseconds between frames at [fps], at least one frame at 60 Hz. */
    fun frameIntervalMs(fps: Int): Long = (1_000L / fps.coerceIn(1, 60)).coerceAtLeast(16L)
}

/** True while the phone's screen is on. In previews and tests it is always on. */
@Composable
internal fun rememberIslandScreenOn(): State<Boolean> = rememberIslandScreenFlow().collectAsState()

@Composable
private fun rememberIslandScreenFlow(): StateFlow<Boolean> {
    val context = LocalContext.current
    return remember(context) {
        runCatching { Graph.get(context).cockpit.telemetryMonitor.isScreenOn }.getOrNull() ?: MutableStateFlow(true)
    }
}

/**
 * Waits until the screen is on; at once when it is. For the island's once-a-second loops, which run on
 * a timer and not on display frames, so hiding the island does not stop them.
 */
@Composable
internal fun rememberIslandAwake(): suspend () -> Unit {
    val screenOn = rememberIslandScreenFlow()
    return remember(screenOn) {
        suspend {
            screenOn.first { it }
            Unit
        }
    }
}

/**
 * Milliseconds of running time for the island's moving graphics, advanced at most [fps] times a
 * second, and only while [active], the screen is on and Reduce motion is off. Otherwise it holds
 * still, so nothing is redrawn while the island is hidden.
 *
 * Each step waits for a real display frame through the infinite-animation clock first, so tests
 * (which pause infinite animations) are never kept busy by it.
 */
@Composable
internal fun rememberIslandTicker(active: Boolean, fps: Int = IslandMotion.SMOOTH_FPS): State<Long> {
    val reducedMotion = LocalReducedMotion.current
    val inspection = LocalInspectionMode.current
    val screenOn by rememberIslandScreenOn()
    val running = active && !reducedMotion && !inspection && screenOn
    val time = remember { mutableLongStateOf(0L) }
    LaunchedEffect(running, fps) {
        if (!running) return@LaunchedEffect
        val step = IslandMotion.frameIntervalMs(fps)
        var start = -1L
        while (isActive) {
            val frame = withInfiniteAnimationFrameMillis { it }
            if (start < 0L) start = frame - time.longValue
            time.longValue = frame - start
            delay(step)
        }
    }
    return time
}

/** Where a loop of [periodMs] stands at [timeMs], from 0 up to 1. */
internal fun islandLoopPhase(timeMs: Long, periodMs: Long): Float =
    if (periodMs <= 0L) 0f else (Math.floorMod(timeMs, periodMs).toFloat() / periodMs.toFloat())
