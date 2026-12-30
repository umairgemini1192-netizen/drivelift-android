package com.drivelift.app.feature.cockpit.activities

import android.graphics.Bitmap
import com.drivelift.app.feature.cockpit.alerts.CockpitSystemAlert
import com.drivelift.app.feature.cockpit.data.CockpitActivityCategory

enum class MapsTurnDirection {
    STRAIGHT,
    LEFT,
    RIGHT,
    UTURN,
    ARRIVE,
}

/** Whether a call is still ringing or already connected. Call screening is treated as ringing. */
enum class CallState {
    INCOMING,
    ONGOING,
}

/**
 * Typed live activities surfaced inside the Dynamic Island pill and detached secondary bubble.
 * Priority ordering (lower number wins the primary slot):
 * 0. Call (cellular and VoIP)
 * 1. Screen recording
 * 2. Turn-by-turn navigation
 * 3. DriveLift active transfer / Desktop Drop
 * 4. Timer / stopwatch / voice recording
 * 5. Media
 * 6. WhatsApp message alert
 * 7. Idle / personal quick dock
 */
sealed interface CockpitLiveActivity {
    val id: String
    val priority: Int
    val updatedAtMs: Long
    val category: CockpitActivityCategory?

    data class CallActivity(
        override val id: String,
        val callerName: String,
        val sourceLabel: String,
        val isVideo: Boolean,
        val state: CallState,
        /** Wall-clock start of the connected call, used for the live MM:SS duration. */
        val startedAtMs: Long,
        val packageName: String,
        val notificationKey: String? = null,
        val avatar: Bitmap? = null,
        override val updatedAtMs: Long = 0L,
    ) : CockpitLiveActivity {
        override val priority: Int = PRIORITY_CALL
        override val category: CockpitActivityCategory? = null
    }

    data class ScreenRecordingActivity(
        override val id: String,
        /** Wall-clock start of the recording, used for the live MM:SS duration. */
        val startedAtMs: Long,
        val notificationKey: String? = null,
        val packageName: String = PKG_SYSTEM_UI,
        override val updatedAtMs: Long = 0L,
    ) : CockpitLiveActivity {
        override val priority: Int = PRIORITY_SCREEN_RECORDING
        override val category: CockpitActivityCategory = CockpitActivityCategory.TIMERS_AND_RECORDING
    }

    data class TransferActivity(
        override val id: String = ID_TRANSFER,
        val title: String,
        val subtitle: String,
        val speedText: String,
        val progressFraction: Float?,
        val isDesktopDrop: Boolean,
        val canStop: Boolean,
        val activeCount: Int = 1,
        override val updatedAtMs: Long = 0L,
        /** Set only for a file being saved through the Downloader; the island then shows its figures. */
        val download: DownloadFigures? = null,
    ) : CockpitLiveActivity {
        override val priority: Int = PRIORITY_TRANSFER
        override val category: CockpitActivityCategory = CockpitActivityCategory.TRANSFERS_AND_DROP
    }

    /**
     * Live figures of one download. [bytesTotal] and [secondsLeft] are -1 while unknown, for
     * example when a server sends no length.
     */
    data class DownloadFigures(
        val bytesDone: Long,
        val bytesTotal: Long = -1L,
        val bytesPerSecond: Long = 0L,
        val secondsLeft: Long = -1L,
        /** True while the link is still being read, before the file itself starts. */
        val reading: Boolean = false,
        /** Uploads to Drive and downloads share the pill; an arrow tells them apart. */
        val direction: TransferDirection = TransferDirection.DOWN,
        /** What the transfer is doing, for the pill's colour and state icon. */
        val status: TransferState = TransferState.ACTIVE,
        /** It runs, but nothing has moved for a while: no speed and no time left can be told. */
        val isStill: Boolean = false,
    ) {
        val hasTotal: Boolean get() = bytesTotal > 0L
        val bytesLeft: Long get() = if (hasTotal) (bytesTotal - bytesDone).coerceAtLeast(0L) else -1L
        val fraction: Float? get() = if (hasTotal) {
            (bytesDone.toFloat() / bytesTotal.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
    }

    enum class TransferDirection { UP, DOWN }

    /**
     * Owner request, 19 December 2026: the pill's colour follows the transfer's state, and each
     * state has its own icon, so colour is never the only sign.
     */
    enum class TransferState { ACTIVE, CHECKING, PAUSED, FAILED, FINISHED }

    data class TimerRecordingActivity(
        override val id: String,
        val label: String,
        val timeText: String,
        val isRecording: Boolean,
        val packageName: String,
        val chronometerBaseMs: Long? = null,
        val isCountDown: Boolean = false,
        val notificationKey: String? = null,
        override val updatedAtMs: Long = 0L,
    ) : CockpitLiveActivity {
        override val priority: Int = PRIORITY_TIMER
        override val category: CockpitActivityCategory = CockpitActivityCategory.TIMERS_AND_RECORDING
    }

    /**
     * Music or video playing in any app, from its media session (owner request, 18 December 2026:
     * album art and a moving sound wave in the island while music plays).
     */
    data class MediaActivity(
        override val id: String,
        val title: String,
        val artist: String,
        val packageName: String,
        val notificationKey: String? = null,
        override val updatedAtMs: Long = 0L,
        /** The album art, already scaled down small for the island; null when the app gives none. */
        val art: android.graphics.Bitmap? = null,
        val isPlaying: Boolean = true,
    ) : CockpitLiveActivity {
        override val priority: Int = PRIORITY_MEDIA
        override val category: CockpitActivityCategory? = null
    }

    data class MapsNavActivity(
        override val id: String = ID_MAPS,
        val maneuverText: String,
        val distanceText: String,
        val etaText: String,
        val turnDirection: MapsTurnDirection = MapsTurnDirection.STRAIGHT,
        val packageName: String = MAPS_PACKAGE,
        val notificationKey: String? = null,
        /** Primary road or compass direction shown under the distance, for example "North". */
        val roadText: String = "",
        /** Muted destination line, for example a city or street name. */
        val destinationText: String = "",
        /** Maneuver picture taken from the navigation notification, when it provides one. */
        val maneuverIcon: Bitmap? = null,
        /** Distance left on the whole trip, in kilometres, when the notification names one. */
        val remainingTripKm: Double? = null,
        /** Distance already driven on this trip, in kilometres. Filled in by the coordinator. */
        val droveTripKm: Double? = null,
        /** Live driving speed in km/h from passive GPS or notification telemetry, when available. */
        val speedKmh: Int? = null,
        /** True when the source app shows miles, so the footer uses the same unit. */
        val tripUsesMiles: Boolean = false,
        /** The trip distance exactly as the source app wrote it, for example "20 km". Empty when it names none. */
        val tripDistanceText: String = "",
        override val updatedAtMs: Long = 0L,
    ) : CockpitLiveActivity {
        override val priority: Int = PRIORITY_NAVIGATION
        override val category: CockpitActivityCategory = CockpitActivityCategory.MAPS_NAVIGATION

        /**
         * The lead figure for the pill and the card: the distance to the next turn when the
         * notification gives one, otherwise the time and distance left on the trip ("38 min · 20 km").
         * Empty only when the notification carries none of them.
         */
        val headlineText: String
            get() = distanceText.ifEmpty {
                listOf(etaText, tripDistanceText).filter { it.isNotBlank() }.joinToString(HEADLINE_SEPARATOR)
            }
    }

    data class WhatsAppAlertActivity(
        override val id: String,
        val senderName: String,
        val messageSnippet: String,
        val notificationKey: String,
        val canInlineReply: Boolean,
        val isBusiness: Boolean = false,
        override val updatedAtMs: Long = 0L,
    ) : CockpitLiveActivity {
        override val priority: Int = PRIORITY_WHATSAPP
        override val category: CockpitActivityCategory = CockpitActivityCategory.WHATSAPP_ALERTS
    }

    data class IdleQuickDockActivity(
        override val id: String = ID_IDLE,
        val subtitle: String = "Quick Dock",
        override val updatedAtMs: Long = 0L,
    ) : CockpitLiveActivity {
        override val priority: Int = PRIORITY_IDLE
        override val category: CockpitActivityCategory? = null
    }

    companion object {
        const val PRIORITY_CALL = 0
        const val PRIORITY_SCREEN_RECORDING = 1
        const val PRIORITY_NAVIGATION = 2
        const val PRIORITY_TRANSFER = 3
        const val PRIORITY_TIMER = 4
        const val PRIORITY_MEDIA = 5
        const val PRIORITY_WHATSAPP = 6
        const val PRIORITY_IDLE = 7

        /** Middle dot between two facts on one line, for example "38 min · 20 km". */
        const val HEADLINE_SEPARATOR = " \u00B7 "

        const val ID_TRANSFER = "drivelift_transfer"
        const val ID_DESKTOP_DROP = "drivelift_desktop_drop"
        const val ID_DOWNLOAD = "drivelift_download"
        const val ID_EDITOR_EXPORT = "drivelift_editor_export"
        const val ID_MAPS = "google_maps_nav"
        const val ID_MEDIA = "media_session"
        const val ID_IDLE = "idle_quick_dock"
        const val MAPS_PACKAGE = "com.google.android.apps.maps"
        const val PKG_SYSTEM_UI = "com.android.systemui"
    }
}

/**
 * Output of the Dynamic Island coordinator:
 * - [visibleQueue] is every visible activity sorted by priority; [activeIndex] is the focused one.
 * - [primary] renders in the main pill around the cutout;
 * - [secondary] renders in the satellite circular bubble when >= 2 live activities are active.
 * - [swapDirection] is +1 after a swipe left or a satellite tap (next), -1 after a swipe right
 *   (previous) and 0 for every other change, so the UI can slide the right way.
 */
data class CockpitSlotState(
    val primary: CockpitLiveActivity = CockpitLiveActivity.IdleQuickDockActivity(),
    val secondary: CockpitLiveActivity? = null,
    val visibleQueue: List<CockpitLiveActivity> = emptyList(),
    val dismissedCount: Int = 0,
    val isExpanded: Boolean = false,
    val inlineReplyOpen: Boolean = false,
    val activeIndex: Int = 0,
    val swapDirection: Int = 0,
    /**
     * A transient system alert (battery, earbuds, ringer, biometric and so on) shown over the
     * collapsed island. It never replaces [primary]: when it ends the island returns to it.
     */
    val transientAlert: CockpitSystemAlert? = null,
    /**
     * How many pages a sideways swipe steps through: every visible activity, plus the island's
     * default view (signal, readout and speeds) when one is not already on offer. Owner report,
     * 19 December 2026: while the phone recorded its screen, a swipe no longer brought the
     * default view back. When the default view is the focused page, [primary] is the idle
     * activity and [activeIndex] is the last page.
     */
    val pageCount: Int = visibleQueue.size,
)
