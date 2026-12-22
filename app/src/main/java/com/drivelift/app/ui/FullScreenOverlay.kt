package com.drivelift.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/**
 * A slot at the root of the app, outside the Scaffold's system-bar padding, where a screen can
 * show full-screen content such as the photo and video viewers. Content drawn here reaches the
 * screen edges behind the status and navigation bars, so hiding the bars for a video leaves no
 * empty bands. Content that must stay clear of the bars pads itself with the window insets.
 */
@Stable
class FullScreenOverlayState {
    var content: (@Composable () -> Unit)? by mutableStateOf(null)
        internal set
}

val LocalFullScreenOverlay = staticCompositionLocalOf<FullScreenOverlayState?> { null }

/**
 * Draws whatever a screen placed in [state], filling the whole window. A viewer grows out of the
 * spot that was touched to open it (the tile) and shrinks back into it when it closes (shared
 * motion kit, owner request 23 December 2026 PKT). With animations removed, and in the JVM
 * screenshot tests, it just shows and goes.
 */
@Composable
fun FullScreenOverlayHost(state: FullScreenOverlayState) {
    val animate = MotionKit.playEntrances && LocalMotionLevel.current != MotionLevel.STILL
    if (!animate) {
        state.content?.let { content -> Box(Modifier.fillMaxSize()) { content() } }
        return
    }
    AnimatedContent(
        targetState = state.content,
        modifier = Modifier.fillMaxSize(),
        contentKey = { it?.let(System::identityHashCode) },
        transitionSpec = {
            val origin = TransformOrigin(TapOrigin.x, TapOrigin.y)
            val enter = if (targetState != null) {
                scaleIn(spring(dampingRatio = 0.82f, stiffness = 420f), initialScale = VIEWER_START_SCALE, transformOrigin = origin) +
                    fadeIn(tween(VIEWER_FADE_MS))
            } else {
                EnterTransition.None
            }
            val exit = if (initialState != null && targetState == null) {
                scaleOut(tween(VIEWER_CLOSE_MS), targetScale = VIEWER_START_SCALE, transformOrigin = origin) +
                    fadeOut(tween(VIEWER_CLOSE_MS))
            } else {
                fadeOut(tween(VIEWER_FADE_MS))
            }
            (enter togetherWith exit).using(SizeTransform(clip = false))
        },
        label = "viewer",
    ) { content ->
        if (content != null) Box(Modifier.fillMaxSize()) { content() } else Box(Modifier)
    }
}

private const val VIEWER_START_SCALE = 0.35f
private const val VIEWER_FADE_MS = 160
private const val VIEWER_CLOSE_MS = 200

/**
 * Shows [content] full screen through the root slot while this call is in the composition. The
 * calling screen keeps its own state, which the content reads as usual. Without a root slot (a
 * screen composed on its own, as in some tests) the content is drawn in place instead.
 */
@Composable
fun FullScreenOverlay(content: @Composable () -> Unit) {
    val host = LocalFullScreenOverlay.current
    if (host == null) {
        Box(Modifier.fillMaxSize()) { content() }
        return
    }
    val current by rememberUpdatedState(content)
    DisposableEffect(host) {
        val shown: @Composable () -> Unit = { current() }
        host.content = shown
        onDispose { if (host.content === shown) host.content = null }
    }
}
