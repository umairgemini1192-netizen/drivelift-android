package com.drivelift.app.feature.cockpit.notifications

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.PlaybackState
import com.drivelift.app.Graph
import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetExtras
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Puts what is playing into the island (owner request, 18 December 2026: album art and a moving
 * sound wave while music plays). It reads the media session DriveLift can already see through its
 * notification access, each time a media notification changes, and nothing in between.
 */
object CockpitMediaIsland {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var pending: Job? = null

    /** Size in pixels the album art is scaled down to before it is kept. */
    const val ART_PX = 96

    /** Called when a media notification is posted or removed; reads the session a moment later. */
    fun onMediaNotificationChanged(context: Context) {
        val app = context.applicationContext ?: context
        pending?.cancel()
        pending = scope.launch {
            // The session's state can arrive just after its notification.
            delay(SETTLE_MS)
            refresh(app)
        }
    }

    /** Shows the playing or paused session in the island, or takes it out when none is left. */
    fun refresh(context: Context) {
        val coordinator = runCatching { Graph.get(context).cockpit.coordinator }.getOrNull() ?: return
        val activity = runCatching { read(context) }.getOrNull()
        if (activity == null) {
            coordinator.removeActivity(CockpitLiveActivity.ID_MEDIA)
        } else {
            coordinator.upsertActivity(activity)
        }
    }

    private fun read(context: Context): CockpitLiveActivity.MediaActivity? {
        val controller = CockpitWidgetExtras.activeController(context) ?: return null
        // A paused session stays, so the expanded panel can play it again (owner report,
        // 19 December 2026: pause seemed to do nothing because the panel vanished with the music).
        // It no longer takes the collapsed island, so a paused song hides nothing there.
        val state = controller.playbackState?.state
        val playing = state == PlaybackState.STATE_PLAYING
        if (!playing && state !in CockpitWidgetExtras.SHOWN_STATES) return null
        val media = CockpitWidgetExtras.readMedia(context) ?: return null
        val meta = controller.metadata
        val art = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        return CockpitLiveActivity.MediaActivity(
            id = CockpitLiveActivity.ID_MEDIA,
            title = media.title,
            artist = media.subtitle.orEmpty(),
            packageName = controller.packageName,
            art = art?.let(::smallArt),
            isPlaying = playing,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    /** A small square copy, so the island never holds a full-size cover in memory. */
    fun smallArt(source: Bitmap): Bitmap? = runCatching {
        if (source.isRecycled) return null
        val side = minOf(source.width, source.height)
        if (side <= 0) return null
        val square = Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side)
        if (side <= ART_PX) square else Bitmap.createScaledBitmap(square, ART_PX, ART_PX, true)
    }.getOrNull()

    private const val SETTLE_MS = 400L
}
