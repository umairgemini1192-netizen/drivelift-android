package com.drivelift.app.feature.cockpit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.feature.cockpit.notifications.CockpitMediaIsland
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetExtras
import com.drivelift.app.ui.CockpitLivePalette
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.Tokens
import kotlin.math.PI
import kotlin.math.sin

/** The album art in a small rounded square, or a music note when the app gives none. */
@Composable
internal fun IslandMediaArt(media: CockpitLiveActivity.MediaActivity, size: Dp, accent: Color, modifier: Modifier = Modifier) {
    val art = remember(media.art) { media.art?.takeIf { !it.isRecycled }?.asImageBitmap() }
    val shape = RoundedCornerShape(size / 4)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(accent.copy(alpha = 0.18f))
            .testTag("cockpit-media-art"),
        contentAlignment = Alignment.Center,
    ) {
        if (art != null) {
            Image(bitmap = art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(size))
        } else {
            Icon(Icons.Outlined.MusicNote, contentDescription = null, tint = accent, modifier = Modifier.size(size * 0.7f))
        }
    }
}

/**
 * A small moving sound wave beside the art while music plays: five bars rising and falling, at
 * most [IslandMotion.SMOOTH_FPS] frames a second and only with the screen on. Paused, it rests low.
 */
@Composable
internal fun IslandSoundBars(playing: Boolean, modifier: Modifier = Modifier) {
    val time by rememberIslandTicker(active = playing)
    val bars = SOUND_BAR_PHASES.size
    Canvas(
        modifier = modifier
            .size(
                width = Tokens.Cockpit.WaveformBarWidth * bars + Tokens.Cockpit.WaveformGap * (bars - 1),
                height = Tokens.Cockpit.WaveformHeight,
            )
            .testTag("cockpit-media-bars")
            .semantics { contentDescription = if (playing) "Music playing" else "Music paused" },
    ) {
        val barWidth = Tokens.Cockpit.WaveformBarWidth.toPx()
        val gap = Tokens.Cockpit.WaveformGap.toPx()
        val minHeight = size.height * 0.18f
        val phase = islandLoopPhase(time, Tokens.Cockpit.SOUND_BAR_PERIOD_MS)
        for (index in 0 until bars) {
            val wave = if (playing) {
                val turn = 2f * PI.toFloat()
                val a = sin(turn * (phase + SOUND_BAR_PHASES[index]))
                val b = sin(turn * (2f * phase + SOUND_BAR_PHASES[bars - 1 - index]) + 1.3f)
                (0.5f + 0.32f * a + 0.18f * b).coerceIn(0f, 1f)
            } else {
                0.15f
            }
            val barHeight = minHeight + (size.height - minHeight) * wave
            drawRoundRect(
                color = if (index % 2 == 0) CockpitLivePalette.Emerald else GlassPalette.PrimaryCyan,
                topLeft = Offset(index * (barWidth + gap), (size.height - barHeight) / 2f),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f),
            )
        }
    }
}

private val SOUND_BAR_PHASES = floatArrayOf(0f, 0.37f, 0.71f, 0.19f, 0.55f)

/** Previous, play or pause, and next for the playing app, in the expanded island. */
@Composable
internal fun IslandMediaControls(media: CockpitLiveActivity.MediaActivity, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // The command goes to the app the card shows. The island then reads the session again, so the
    // play and pause button follows at once even if the app does not repost its notification.
    fun send(command: CockpitWidgetExtras.MediaCommand) {
        val app = context.applicationContext
        runCatching { CockpitWidgetExtras.sendMedia(app, command, media.packageName) }
        runCatching { CockpitMediaIsland.onMediaNotificationChanged(app) }
    }
    Row(
        modifier = modifier.fillMaxWidth().testTag("cockpit-media-controls"),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = { send(CockpitWidgetExtras.MediaCommand.PREVIOUS) },
            modifier = Modifier.defaultMinSize(Tokens.TouchTarget, Tokens.TouchTarget),
        ) { Icon(Icons.Outlined.SkipPrevious, contentDescription = "Previous track", tint = MaterialTheme.colorScheme.onSurface) }
        IconButton(
            onClick = { send(CockpitWidgetExtras.MediaCommand.PLAY_PAUSE) },
            modifier = Modifier.defaultMinSize(Tokens.TouchTarget, Tokens.TouchTarget),
        ) {
            Icon(
                if (media.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                contentDescription = if (media.isPlaying) "Pause" else "Play",
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        IconButton(
            onClick = { send(CockpitWidgetExtras.MediaCommand.NEXT) },
            modifier = Modifier.defaultMinSize(Tokens.TouchTarget, Tokens.TouchTarget),
        ) { Icon(Icons.Outlined.SkipNext, contentDescription = "Next track", tint = MaterialTheme.colorScheme.onSurface) }
    }
}
