package com.drivelift.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Rotate90DegreesCw
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.viewModelScope
import com.drivelift.app.data.FRAME_FOLDER
import com.drivelift.app.data.saveRotatedCopy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Whether the photo viewer's top bar and tools are showing (owner request, 10 December 2026:
 * "image header should automatically hide"). They step aside after
 * [Tokens.Motion.VIEWER_CHROME_HIDE] without a touch on them, and a single tap on the picture
 * brings them back or hides them at once. [touches] restarts the wait.
 */
@Stable
internal class ImageViewerChromeState {
    var visible by mutableStateOf(true)
    var touches by mutableIntStateOf(0)
        private set

    /** A tap on the picture: hidden bars come back, showing bars step aside. */
    fun toggle() {
        visible = !visible
        touches++
    }

    /** A touch on the bars themselves, or a new page: keep them up a while longer. */
    fun poke() {
        touches++
    }
}

/**
 * Whether the bars hide on their own. Off under Robolectric: the app's UI tests look up the
 * viewer's top bar (name, share, close) long after a picture opens, on a virtual clock, so a
 * test that checks the timer turns it on for itself and puts it back afterwards.
 */
internal object ImageViewerChromeTiming {
    @Volatile
    var autoHide: Boolean = Build.FINGERPRINT != "robolectric"
}

/** True while TalkBack or another touch-exploration service is on. */
internal fun Context.touchExplorationOn(): Boolean =
    (getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)?.isTouchExplorationEnabled == true

private tailrec fun Context.hostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.hostActivity()
    else -> null
}

/**
 * Hides the photo viewer's bars after a quiet spell while [enabled] (the current page is a
 * photo that is on screen, not a video, a placeholder or a notice), and keeps the system bars in step: hidden while the viewer's bars are
 * hidden, so the picture has the whole screen, and back as soon as they show. A swipe from an
 * edge still shows the system bars briefly. The bars never hide on their own while a
 * touch-exploration service is on, because a screen reader user could not find them again.
 */
@Composable
internal fun ImageViewerChromeEffects(state: ImageViewerChromeState, enabled: Boolean) {
    val context = LocalContext.current
    val activity = remember(context) { context.hostActivity() }
    val screenReader = remember(context) { context.touchExplorationOn() }
    // A page with no picture yet, or one that could not be opened, has nothing to tap to bring
    // the bars back, so they come back by themselves there.
    LaunchedEffect(enabled) {
        if (!enabled) state.visible = true
    }
    LaunchedEffect(enabled, state.visible, state.touches, screenReader) {
        if (enabled && state.visible && !screenReader && ImageViewerChromeTiming.autoHide) {
            delay(Tokens.Motion.VIEWER_CHROME_HIDE.toLong())
            state.visible = false
        }
    }
    if (enabled) {
        VideoSystemBars(activity, fullScreen = !state.visible)
    }
}

/** Notes any touch that starts inside this element without taking it from the controls. */
internal fun Modifier.onAnyTouch(state: ImageViewerChromeState): Modifier = pointerInput(state) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        state.poke()
    }
}

/** The photo viewer's top bar, fading and sliding up out of the way while hidden. */
@Composable
internal fun ImageViewerTopChrome(
    state: ImageViewerChromeState,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = state.visible,
        modifier = modifier.testTag("image-viewer-top-chrome"),
        enter = fadeIn(AppMotion.spec(Tokens.Motion.NAVIGATE)) +
            slideInVertically(AppMotion.spec<IntOffset>(Tokens.Motion.NAVIGATE)) { -it },
        exit = fadeOut(AppMotion.spec(Tokens.Motion.SELECTION)) +
            slideOutVertically(AppMotion.spec<IntOffset>(Tokens.Motion.SELECTION)) { -it },
    ) {
        Box(Modifier.onAnyTouch(state)) { content() }
    }
}

/**
 * The photo tools at the bottom, sinking out of the way while the bars are hidden. They only show
 * once [ready] (the picture itself is on screen), so a placeholder, a progress card or a notice
 * never offers to turn or zoom.
 */
@Composable
internal fun ImageViewerBottomChrome(
    state: ImageViewerChromeState,
    ready: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = state.visible && ready,
        modifier = modifier,
        enter = fadeIn(AppMotion.spec(Tokens.Motion.NAVIGATE)) +
            slideInVertically(AppMotion.spec<IntOffset>(Tokens.Motion.NAVIGATE)) { it },
        exit = fadeOut(AppMotion.spec(Tokens.Motion.SELECTION)) +
            slideOutVertically(AppMotion.spec<IntOffset>(Tokens.Motion.SELECTION)) { it },
    ) {
        Box(Modifier.onAnyTouch(state)) { content() }
    }
}

/**
 * One-tap photo tools (owner request, 10 December 2026: "image tools like Google Photos:
 * one-click rotation & zoom"): rotate a quarter turn clockwise, zoom out and in by steps, and,
 * once the picture is turned, save a turned copy. Turning and zooming only change how the picture
 * is shown in this viewer; the original file is never changed. Touch targets are 48 dp.
 */
@Composable
internal fun ImageToolsBar(
    transform: ImageTransformState,
    viewport: () -> IntSize,
    modifier: Modifier = Modifier,
    /** Saves a turned copy; null where the picture cannot be saved. */
    onSaveRotated: (() -> Unit)? = null,
    saving: Boolean = false,
) {
    val compact = LocalConfiguration.current.screenWidthDp < Tokens.COMPACT_WIDTH_DP
    val outerHorizontalPad = if (compact) Tokens.Small else Tokens.Edge
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        GlassPalette.VideoHeaderScrimBottom,
                        GlassPalette.VideoHeaderScrimMid,
                        GlassPalette.VideoHeaderScrimTop,
                    ),
                ),
            )
            .pointerInput(Unit) {
                detectTapGestures { /* Keep taps on the tools from reaching tap-to-hide. */ }
            }
            .padding(top = Tokens.VideoHeaderScrimPadding),
    ) {
        GlassPanel(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(horizontal = outerHorizontalPad, vertical = Tokens.Medium)
                .testTag("image-tools-bar"),
            shape = Tokens.PanelShape,
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Tokens.Tiny, vertical = Tokens.Tiny),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                IconButton(
                    onClick = { transform.rotateClockwise() },
                    modifier = Modifier.size(Tokens.ViewerControl).testTag("image-rotate"),
                ) {
                    Icon(Icons.Outlined.Rotate90DegreesCw, contentDescription = "Rotate right")
                }
                IconButton(
                    onClick = { transform.zoomOut(viewport()) },
                    enabled = transform.canZoomOut,
                    modifier = Modifier.size(Tokens.ViewerControl).testTag("image-zoom-out"),
                ) {
                    Icon(Icons.Outlined.ZoomOut, contentDescription = "Zoom out")
                }
                IconButton(
                    onClick = { transform.zoomIn() },
                    enabled = transform.canZoomIn,
                    modifier = Modifier.size(Tokens.ViewerControl).testTag("image-zoom-in"),
                ) {
                    Icon(Icons.Outlined.ZoomIn, contentDescription = "Zoom in")
                }
                if (onSaveRotated != null && transform.turns != 0) {
                    IconButton(
                        onClick = onSaveRotated,
                        enabled = !saving,
                        modifier = Modifier.size(Tokens.ViewerControl).testTag("image-save-rotated"),
                    ) {
                        Icon(Icons.Outlined.SaveAlt, contentDescription = "Save a turned copy")
                    }
                }
            }
        }
    }
}

/**
 * Saves a copy of a picture turned [quarterTurns] clockwise into Pictures/DriveLift and says how
 * it went. [loadBytes] reads the original (from the phone or Google Drive); the original is never
 * changed. Runs in the view model's scope so closing the viewer does not cut a save short.
 */
internal fun saveTurnedCopy(
    vm: AppViewModel,
    context: Context,
    name: String,
    mime: String,
    quarterTurns: Int,
    loadBytes: suspend () -> ByteArray,
    onDone: () -> Unit,
) {
    val appContext = context.applicationContext
    vm.viewModelScope.launch {
        val saved = try {
            withContext(Dispatchers.IO) {
                saveRotatedCopy(appContext, loadBytes(), mime, name, quarterTurns)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        onDone()
        vm.messages.emit(
            if (saved != null) "Saved $saved to Pictures/$FRAME_FOLDER. The original is unchanged."
            else "Couldn't save the turned copy. Check that the phone has free space.",
        )
    }
}
