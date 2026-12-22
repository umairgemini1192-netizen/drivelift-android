package com.drivelift.app.ui

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Rational
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken

/**
 * Background audio and picture-in-picture (player brief stage 6, 20 December 2026).
 *
 * - Background audio is off until it is turned on in Pro > Playback. Off, leaving DriveLift
 *   pauses the video as before. On, the sound plays on with Android's media notification, the
 *   headset and Bluetooth buttons, until it is paused, stopped from the notification, or the video
 *   is closed. Calls and other apps' audio pause it (audio focus); unplugging headphones or a
 *   Bluetooth device going away pauses it.
 * - Picture-in-picture is opened from Pro > Display. Its window shows Android's own play and
 *   pause from the same session. Closing the small window pauses unless background audio is on.
 *   Opening it reloads the video once at the same moment, as a rotation does.
 * - There is one player: the session wraps the player the screen already has, and is made only
 *   while background audio is on or the small window is open. Closing the video ends both.
 * - Never for a vault video or while either lock is on (see [mayLeaveThePlayer]).
 */
internal fun keepsPlayingWhenLeaving(backgroundAudio: Boolean, touchLocked: Boolean, privacyLocked: Boolean, restricted: Boolean): Boolean =
    backgroundAudio && mayLeaveThePlayer(touchLocked, privacyLocked, restricted)

/** A media session is made only while it is needed and allowed. */
internal fun wantsMediaSession(backgroundAudio: Boolean, inPictureInPicture: Boolean, allowed: Boolean): Boolean =
    allowed && (backgroundAudio || inPictureInPicture)

/** The small window's shape: the video's own, kept inside what Android accepts (2.39:1 either way). */
internal fun pipAspect(width: Int, height: Int): Rational {
    if (width <= 0 || height <= 0) return Rational(16, 9)
    val ratio = width.toDouble() / height
    return when {
        ratio > MAX_PIP_RATIO -> Rational(239, 100)
        ratio < 1 / MAX_PIP_RATIO -> Rational(100, 239)
        else -> Rational(width, height)
    }
}

private const val MAX_PIP_RATIO = 2.39

internal fun pictureInPictureSupported(context: Context): Boolean =
    context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

/** The session the service hands out: the open video's, or none. */
internal object VideoSessionHolder {
    @Volatile
    var session: MediaSession? = null
}

/**
 * Wraps [player] in a media session while [enabled], so the notification, the headset and the
 * small window can control it, and lets the playback service keep the app alive for its sound.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun VideoMediaSession(player: Player, enabled: Boolean) {
    val context = LocalContext.current
    DisposableEffect(player, enabled) {
        if (!enabled) return@DisposableEffect onDispose {}
        val app = context.applicationContext
        val open = app.packageManager.getLaunchIntentForPackage(app.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        val builder = MediaSession.Builder(app, player).setId("drivelift-video-${System.identityHashCode(player)}")
        if (open != null) {
            builder.setSessionActivity(PendingIntent.getActivity(app, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        val session = builder.build()
        VideoSessionHolder.session = session
        // Connecting starts the service, which shows Android's media notification while playing.
        val controller = MediaController.Builder(app, SessionToken(app, ComponentName(app, VideoPlaybackService::class.java))).buildAsync()
        onDispose {
            MediaController.releaseFuture(controller)
            if (VideoSessionHolder.session === session) VideoSessionHolder.session = null
            session.release()
            app.stopService(Intent(app, VideoPlaybackService::class.java))
        }
    }
}

/** Keeps a video's sound going with Android's media notification; see [VideoMediaSession]. */
@OptIn(UnstableApi::class)
class VideoPlaybackService : MediaSessionService() {
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = VideoSessionHolder.session

    // Swiped away from Recents while paused: nothing is left to play, so the service ends.
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = VideoSessionHolder.session?.player
        if (player == null || !player.playWhenReady) stopSelf()
    }
}
