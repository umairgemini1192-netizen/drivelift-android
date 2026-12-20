package com.drivelift.app.ui

import android.graphics.Bitmap
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import java.util.Locale

/**
 * Side-by-side compare (player brief stage 8, 20 December 2026): the open video (A) beside a
 * second video picked from the phone (B), side by side in landscape and one above the other in
 * portrait.
 *
 * - Play, pause, seek and frame steps move both, B kept at A's time plus an offset that can be
 *   nudged in tenths of a second. B is pulled back in line when it drifts while playing.
 * - One sound at a time (A at first); Sound switches it. Swap changes which side each is on.
 * - When the phone cannot run two players, B shows the still frame at the matching time instead,
 *   and says so. Exit releases B's player and gives A back its own picture and sound.
 * - Never for the vault.
 */
internal const val MAX_COMPARE_OFFSET_MS = 60_000L
internal const val COMPARE_OFFSET_STEP_MS = 100L
internal const val COMPARE_DRIFT_MS = 120L

/** Where B should be for A at [aMs]: A plus the offset, or null when that is outside B. */
internal fun companionTarget(aMs: Long, offsetMs: Long, bDurationMs: Long): Long? {
    val t = aMs + offsetMs
    if (t < 0L) return null
    if (bDurationMs > 0L && t > bDurationMs) return null
    return t
}

/** The offset after a nudge, kept within a minute either way. */
internal fun nudgedOffset(offsetMs: Long, deltaMs: Long): Long =
    (offsetMs + deltaMs).coerceIn(-MAX_COMPARE_OFFSET_MS, MAX_COMPARE_OFFSET_MS)

/** "B +0.3 s", "B -1.2 s" or "B in step". */
internal fun offsetLabel(offsetMs: Long): String =
    if (offsetMs == 0L) "B in step" else String.format(Locale.US, "B %+.1f s", offsetMs / 1000.0)

/** True when B should be pulled back to A's time. */
internal fun drifted(bMs: Long, target: Long?): Boolean = target != null && kotlin.math.abs(bMs - target) > COMPARE_DRIFT_MS

/** The compare screen: both pictures and the linked controls. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VideoCompareView(
    landscape: Boolean,
    swapped: Boolean,
    aAspect: Float,
    bAspect: Float,
    aQuarterTurns: Int,
    onATexture: (TextureView) -> Unit,
    onBTexture: (TextureView) -> Unit,
    bStill: Bitmap?,
    bNote: String?,
    playing: Boolean,
    offsetMs: Long,
    soundOnB: Boolean,
    seekBar: @Composable () -> Unit,
    onPlayPause: () -> Unit,
    onStep: (Boolean) -> Unit,
    onNudge: (Long) -> Unit,
    onSound: () -> Unit,
    onSwap: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxSize()
            .background(GlassPalette.OledBlack)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("video-compare"),
    ) {
        val a: @Composable (Modifier) -> Unit = { m ->
            ComparePane("A", aAspect, m) {
                // A keeps the turn it has in the player, laid out unturned and turned as a whole,
                // so the picture is never stretched.
                TurnedSurface(aQuarterTurns) { surface ->
                    AndroidView(factory = { TextureView(it).also(onATexture) }, modifier = surface.testTag("video-compare-a"))
                }
            }
        }
        val b: @Composable (Modifier) -> Unit = { m ->
            ComparePane("B", bAspect, m) {
                if (bStill != null) {
                    Image(bStill.asImageBitmap(), contentDescription = "B, still frame", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().testTag("video-compare-b-still"))
                } else {
                    AndroidView(factory = { TextureView(it).also(onBTexture) }, modifier = Modifier.fillMaxSize().testTag("video-compare-b"))
                }
            }
        }
        val first = if (swapped) b else a
        val second = if (swapped) a else b
        if (landscape) {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
                first(Modifier.weight(1f))
                second(Modifier.weight(1f))
            }
        } else {
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
                first(Modifier.weight(1f))
                second(Modifier.weight(1f))
            }
        }
        if (bNote != null) {
            Text(bNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = Tokens.Small).testTag("video-compare-note"))
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = Tokens.Small)) { seekBar() }
        FlowRow(
            Modifier.fillMaxWidth().padding(Tokens.Small),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Small, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            CompareButton("Back a frame", "video-compare-step-back") { onStep(false) }
            FilledTonalButton(onClick = onPlayPause, modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-compare-play")) {
                Text(if (playing) "Pause both" else "Play both")
            }
            CompareButton("Forward a frame", "video-compare-step-forward") { onStep(true) }
            CompareButton("B earlier", "video-compare-offset-down") { onNudge(-COMPARE_OFFSET_STEP_MS) }
            Text(offsetLabel(offsetMs), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.align(Alignment.CenterVertically).testTag("video-compare-offset"))
            CompareButton("B later", "video-compare-offset-up") { onNudge(COMPARE_OFFSET_STEP_MS) }
            CompareButton(if (soundOnB) "Sound: B" else "Sound: A", "video-compare-sound", onSound)
            CompareButton("Swap sides", "video-compare-swap", onSwap)
            CompareButton("Exit compare", "video-compare-exit", onExit)
        }
    }
}

/** Lays [content] out in the unturned shape of its box and turns it by [turns] quarter turns. */
@Composable
private fun TurnedSurface(turns: Int, content: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val sideways = isSideways(turns)
        content(
            Modifier
                .requiredSize(if (sideways) maxHeight else maxWidth, if (sideways) maxWidth else maxHeight)
                .graphicsLayer(rotationZ = quarterTurnDegrees(turns).toFloat()),
        )
    }
}

@Composable
private fun ComparePane(label: String, aspect: Float, modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.aspectRatio(aspect.takeIf { it > 0f } ?: (16f / 9f)), contentAlignment = Alignment.Center) { content() }
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.align(Alignment.TopStart).background(GlassPalette.Well, Tokens.PillShape).padding(horizontal = Tokens.Small),
        )
    }
}

@Composable
private fun CompareButton(label: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag(tag)) { Text(label) }
}
