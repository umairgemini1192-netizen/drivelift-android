package com.drivelift.app.ui

import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.delay

/**
 * The app's one audio player: play and pause, a position slider, and 10-second skips. It plays a
 * file on this phone ([uri] alone) or anything a [dataSourceFactory] can read, such as a vault
 * file decrypted as it plays. [key] names what is playing, so a new one starts afresh. Video has
 * its own shared player ([VideoPlayer]); nothing else in the app builds a player.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun AudioPlayerView(
    key: Any,
    uri: Uri,
    displayName: String,
    secondaryLabel: String,
    onSecondary: () -> Unit,
    dataSourceFactory: DataSource.Factory? = null,
) {
    val context = LocalContext.current
    var reload by remember(key) { mutableIntStateOf(0) }
    val player = remember(key, reload) {
        ExoPlayer.Builder(context)
            .apply { if (dataSourceFactory != null) setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory)) }
            // Takes audio focus like any media app, so a call or another player pauses this one,
            // and unplugging headphones pauses instead of switching to the speaker.
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                setMediaItem(androidx.media3.common.MediaItem.fromUri(uri))
                prepare()
            }
    }
    var playing by remember(player) { mutableStateOf(false) }
    var position by remember(player) { mutableLongStateOf(0L) }
    var duration by remember(player) { mutableLongStateOf(0L) }
    var error by remember(player) { mutableStateOf<String?>(null) }
    var seeking by remember(player) { mutableStateOf<Float?>(null) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onPlayerError(e: PlaybackException) {
                error = "This audio file could not be played on this phone."
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    player.pause()
                    player.seekTo(0)
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition.coerceAtLeast(0L)
            val d = player.duration
            duration = if (d > 0) d else 0L
            delay(250)
        }
    }

    Box(
        Modifier.fillMaxSize().padding(top = Tokens.ViewerTopClearance, start = Tokens.Edge, end = Tokens.Edge, bottom = Tokens.Edge),
        contentAlignment = Alignment.Center,
    ) {
        val e = error
        if (e != null) {
            ViewerNoticeCard(
                title = "Could not play audio",
                body = e,
                primaryLabel = "Try again",
                onPrimary = { reload++ },
                secondaryLabel = secondaryLabel,
                onSecondary = onSecondary,
            )
        } else GlassPanel(modifier = Modifier.fillMaxWidth().widthIn(max = Tokens.ReadableWidth).testTag("audio-player")) {
            Column(Modifier.padding(Tokens.Edge), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Outlined.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(Tokens.EmptyState),
                )
                Spacer(Modifier.height(Tokens.Medium))
                Text(
                    displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(Tokens.Gutter))
                val shown = seeking ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
                Slider(
                    value = shown,
                    onValueChange = { seeking = it },
                    onValueChangeFinished = {
                        seeking?.let { if (duration > 0) player.seekTo((it * duration).toLong()) }
                        seeking = null
                    },
                    enabled = duration > 0,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = "Playback position" },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    val shownPosition = seeking?.let { (it * duration).toLong() } ?: position
                    Text(
                        formatDuration(shownPosition),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        if (duration > 0) formatDuration(duration) else "--:--",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(Tokens.Small))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Gutter)) {
                    IconButton(
                        onClick = { player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L)) },
                        modifier = Modifier.size(Tokens.TouchTarget),
                    ) {
                        Icon(Icons.Outlined.Replay10, contentDescription = "Back 10 seconds")
                    }
                    FilledIconButton(
                        onClick = { if (player.isPlaying) player.pause() else player.play() },
                        modifier = Modifier.size(Tokens.PlayerLead).testTag("audio-play-pause"),
                    ) {
                        Icon(
                            if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            contentDescription = if (playing) "Pause" else "Play",
                        )
                    }
                    IconButton(
                        onClick = {
                            val end = if (duration > 0) duration else Long.MAX_VALUE
                            player.seekTo((player.currentPosition + 10_000L).coerceAtMost(end))
                        },
                        modifier = Modifier.size(Tokens.TouchTarget),
                    ) {
                        Icon(Icons.Outlined.Forward10, contentDescription = "Forward 10 seconds")
                    }
                }
            }
        }
    }
}
