package com.drivelift.app.ui

import android.app.Activity
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/**
 * Every video opens full screen, whatever was done to the previous one. Turning full screen off
 * (the corners button) applies to the video that is open and nothing else.
 */
internal const val DEFAULT_VIDEO_FULL_SCREEN = true

/**
 * Full screen state of one video. Keyed by the video, so a different video starts again from
 * [DEFAULT_VIDEO_FULL_SCREEN]; it survives a rotation of the same video.
 */
@Composable
internal fun rememberVideoFullScreen(videoKey: String): MutableState<Boolean> =
    rememberSaveable(videoKey) { mutableStateOf(DEFAULT_VIDEO_FULL_SCREEN) }

/**
 * The frame the video is drawn in. Full screen is edge to edge. Windowed keeps the picture clear
 * of the system bars and inside a rounded, outlined frame, so leaving full screen is plainly
 * visible and the picture is no longer behind the bars.
 */
@Composable
internal fun Modifier.videoStageFrame(fullScreen: Boolean): Modifier =
    if (fullScreen) {
        this
    } else {
        this
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(Tokens.Edge)
            .clip(Tokens.PanelShape)
            .border(Tokens.Hairline, GlassPalette.WellEdge, Tokens.PanelShape)
    }

/** Hides or shows the system bars (status and navigation) of [activity]'s window. */
internal fun applyVideoSystemBars(activity: Activity?, fullScreen: Boolean) {
    val window = activity?.window ?: return
    val insets = WindowCompat.getInsetsController(window, window.decorView)
    insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    if (fullScreen) insets.hide(WindowInsetsCompat.Type.systemBars()) else insets.show(WindowInsetsCompat.Type.systemBars())
}

/**
 * Keeps the system bars matching [fullScreen] while this is in the composition: applied when it
 * changes and again whenever the app returns to the front (Android can bring the bars back after
 * a dialog, a share sheet or the lock screen). The bars are restored when the player is left.
 */
@Composable
internal fun VideoSystemBars(activity: Activity?, fullScreen: Boolean) {
    DisposableEffect(activity, fullScreen) {
        applyVideoSystemBars(activity, fullScreen)
        onDispose { applyVideoSystemBars(activity, fullScreen = false) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { applyVideoSystemBars(activity, fullScreen) }
}
