package com.drivelift.app.feature.cockpit.notifications

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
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
 * notification access, each time a media notification changes, and every 15 seconds while a
 * session says it plays.
 */
object CockpitMediaIsland {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var pending: Job? = null

    @Volatile
    private var recheck: Job? = null

    /** The re-read below runs only while the screen is on, as the other island loops do. */
    @Volatile
    private var screenOn = true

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

    /** Shows the playing session in the island, or takes it out when nothing plays. */
    @Synchronized
    fun refresh(context: Context) {
        val coordinator = runCatching { Graph.get(context).cockpit.coordinator }.getOrNull() ?: return
        // Dark screen: nobody sees the song or its cover, and [onScreenOn] reads both again. Only music that
        // stopped is taken out now, so the island never wakes with a song that no longer plays.
        if (!screenOn && context.getSystemService(AudioManager::class.java)?.isMusicActive == true) return
        val reading = runCatching { read(context) }.getOrNull()
        val activity = reading?.activity
        recheck?.cancel()
        if (activity == null) {
            coordinator.removeActivity(CockpitLiveActivity.ID_MEDIA)
        } else {
            coordinator.upsertActivity(activity)
        }
        // Some apps stop or pause without posting their notification again, and sound can start a
        // moment after the notification. While a session says it plays, the island reads it again
        // now and then, so it shows once the sound starts and drops it once it stops.
        if (reading?.claimsPlaying == true && screenOn) {
            recheck = scope.launch {
                delay(RECHECK_MS)
                refresh(context)
            }
        }
    }

    /** Screen off: the re-read stops; nothing on the island can be seen. */
    @Synchronized
    fun onScreenOff() {
        screenOn = false
        recheck?.cancel()
        recheck = null
    }

    /** Screen on: the island reads the session again at once, which restarts the re-read. */
    fun onScreenOn(context: Context) {
        synchronized(this) { screenOn = true }
        onMediaNotificationChanged(context)
    }

    private class Reading(val activity: CockpitLiveActivity.MediaActivity?, val claimsPlaying: Boolean)

    /**
     * Owner report, 19 December 2026 (preview.87): the island showed a Facebook video as playing
     * while nothing played. A session counts only while it says it is playing (or buffering), its
     * app has a media notification posted, which is when Android shows its own media controls, and
     * the phone is actually playing audio; a paused, stopped or leftover session is not shown.
     */
    fun showsSession(state: Int?, hasMediaNotification: Boolean, audioPlaying: Boolean): Boolean =
        hasMediaNotification && audioPlaying && CockpitWidgetExtras.playsOrBuffers(state)

    private fun read(context: Context): Reading? {
        val manager = context.getSystemService(MediaSessionManager::class.java) ?: return null
        val sessions = manager.getActiveSessions(ComponentName(context, CockpitNotificationListener::class.java))
        val posted = CockpitNotificationListener.postedMediaSessions()
        val audioPlaying = context.getSystemService(AudioManager::class.java)?.isMusicActive == true
        val claimsPlaying = sessions.any { showsSession(it.playbackState?.state, it.sessionToken in posted, audioPlaying = true) }
        val controller = sessions.firstOrNull {
            showsSession(it.playbackState?.state, it.sessionToken in posted, audioPlaying)
        } ?: return Reading(null, claimsPlaying)
        val media = CockpitWidgetExtras.mediaOf(context, controller) ?: return Reading(null, claimsPlaying)
        val meta = controller.metadata
        val art = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        return Reading(activity = CockpitLiveActivity.MediaActivity(
            id = CockpitLiveActivity.ID_MEDIA,
            title = media.title,
            artist = media.subtitle.orEmpty(),
            packageName = controller.packageName,
            art = art?.let(::smallArt),
            isPlaying = true,
            updatedAtMs = System.currentTimeMillis(),
        ), claimsPlaying = true)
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
    private const val RECHECK_MS = 15_000L
}
