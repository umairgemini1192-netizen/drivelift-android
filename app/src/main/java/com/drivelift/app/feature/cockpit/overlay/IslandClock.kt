package com.drivelift.app.feature.cockpit.overlay

import android.content.Context
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The island's frames: every one of them while the screen is on, and four a second while it is off (owner
 * report, 29 December 2026: DriveLift was the top battery user with the screen on for 24 minutes of 109).
 *
 * The services that host the island are "resumed" for as long as they run, so Compose drew the hidden island
 * 60 times a second in the dark during a call, a timer, a charger alert or a transfer. The owner's rule is
 * that motion is never cut where it can be seen, so nothing is stopped or left out here: the island goes on
 * following everything, only in fewer steps. The moment the screen is on, the next frame is let through at once,
 * so the island is first seen exactly where it would have been.
 */
internal class IslandClock(
    private val screenOn: StateFlow<Boolean>,
    private val frames: MonotonicFrameClock,
) : MonotonicFrameClock {
    override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
        if (!screenOn.value) {
            // On the main thread's own timer. Compose's dispatcher has none, and another thread would wake up for each wait.
            withContext(Dispatchers.Main.immediate) { withTimeoutOrNull(DARK_FRAME_MS) { screenOn.first { it } } }
        }
        return frames.withFrameNanos(onFrame)
    }

    companion object {
        const val DARK_FRAME_MS = 250L
    }
}

/** The view that the island's window shows, with [IslandClock] for its frames. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun islandView(context: Context, owner: LifecycleOwner, screenOn: StateFlow<Boolean>): ComposeView =
    ComposeView(context).apply {
        setViewTreeLifecycleOwner(owner)
        val clock = IslandClock(screenOn, checkNotNull(AndroidUiDispatcher.Main[MonotonicFrameClock]))
        setParentCompositionContext(createLifecycleAwareWindowRecomposer(clock, owner.lifecycle))
    }
