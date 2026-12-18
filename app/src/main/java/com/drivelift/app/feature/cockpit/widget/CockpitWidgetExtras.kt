package com.drivelift.app.feature.cockpit.widget

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.location.LocationManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import androidx.core.content.ContextCompat
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsModel
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryModel
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryState
import com.drivelift.app.feature.cockpit.hardware.BatteryTimelineModel
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkKind
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkSnapshot
import com.drivelift.app.feature.cockpit.hardware.LevelSample
import com.drivelift.app.feature.cockpit.notifications.CockpitNotificationListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The home screen widget's extra rows (owner request, 18 December 2026: bigger app icons and the
 * empty gaps filled): next prayer, the battery's last 24 hours, and controls for what is playing.
 * Text rules are pure so tests can read them; the readers touch Android and never throw.
 */
object CockpitWidgetExtras {

    /** What the prayer block shows: "Asr 4:10 PM", "in 42 min", "Maghrib 5:46 · Isha 7:08". */
    data class PrayerLine(val title: String, val countdown: String, val later: String, val spoken: String)

    fun prayerLine(
        nowMs: Long,
        zone: ZoneId,
        is24Hour: Boolean,
        latitude: Double = PrayerTimesModel.KARACHI_LATITUDE,
        longitude: Double = PrayerTimesModel.KARACHI_LONGITUDE,
    ): PrayerLine {
        val next = PrayerTimesModel.next(nowMs, latitude, longitude, zone)
        val later = PrayerTimesModel.laterSameDay(next, latitude, longitude, zone)
        val countdown = PrayerTimesModel.countdownText(nowMs, next.timeMs)
        val title = "${next.prayer.label} ${clock(next.timeMs, zone, is24Hour, withPeriod = true)}"
        return PrayerLine(
            title = title,
            countdown = countdown,
            later = later.joinToString(" · ") { "${it.prayer.label} ${clock(it.timeMs, zone, is24Hour, withPeriod = false)}" },
            spoken = "Next prayer $title, $countdown",
        )
    }

    private fun clock(timeMs: Long, zone: ZoneId, is24Hour: Boolean, withPeriod: Boolean): String {
        val pattern = when {
            is24Hour -> "HH:mm"
            withPeriod -> "h:mm a"
            else -> "h:mm"
        }
        return Instant.ofEpochMilli(timeMs).atZone(zone).format(DateTimeFormatter.ofPattern(pattern, Locale.US))
    }

    /** "Full in 35 min", "Full", "Charging", "About 9 h 10 min left", else the level now ("64% now"). */
    fun batteryTrendText(state: BatteryHistoryState?, details: BatteryDetails, nowMs: Long): String {
        if (BatteryHistoryModel.isOnCharger(details)) {
            if ((details.percent ?: 0) >= 100) return "Full"
            return BatteryDetailsModel.minutesUntilFull(details)?.let { "Full in ${BatteryDetailsModel.durationText(it)}" }
                ?: "Charging"
        }
        val minutes = state?.let { BatteryHistoryModel.minutesLeftOnBattery(it, nowMs, details) }
            ?: BatteryDetailsModel.minutesLeftOnBattery(details)
        return minutes?.let { "About ${BatteryDetailsModel.durationText(it)} left" }
            ?: details.percent?.let { "$it% now" }
            ?: TREND_UNKNOWN
    }

    const val TREND_UNKNOWN = "No reading yet"

    /**
     * The battery level over the last 24 hours as a small line in [color], with a soft fill under
     * it and a dot at now. Null when there are fewer than two readings to draw.
     */
    fun renderLevelSparkline(
        levels: List<LevelSample>,
        nowMs: Long,
        widthPx: Int,
        heightPx: Int,
        strokePx: Float,
        color: Int,
    ): Bitmap? {
        val start = nowMs - BatteryTimelineModel.DAY_MS
        val line = BatteryTimelineModel.levelLine(levels, start, nowMs)
        // A single reading is stretched to now by levelLine; that flat line says nothing, so wait for a second one.
        if (levels.count { it.timeMs <= nowMs } < 2) return null
        if (line.size < 2 || widthPx <= 0 || heightPx <= 0) return null
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val pad = strokePx * 1.6f
        fun x(t: Long) = pad + (t - start).toFloat() / BatteryTimelineModel.DAY_MS * (widthPx - 2 * pad)
        fun y(p: Int) = pad + (100 - p) / 100f * (heightPx - 2 * pad)
        val path = Path().apply {
            moveTo(x(line.first().timeMs), y(line.first().percent))
            line.drop(1).forEach { lineTo(x(it.timeMs), y(it.percent)) }
        }
        val fill = Path(path).apply {
            lineTo(x(line.last().timeMs), heightPx.toFloat())
            lineTo(x(line.first().timeMs), heightPx.toFloat())
            close()
        }
        canvas.drawPath(
            fill,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                alpha = SPARK_FILL_ALPHA
                style = Paint.Style.FILL
            },
        )
        canvas.drawPath(
            path,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.STROKE
                strokeWidth = strokePx
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            },
        )
        val end = line.last()
        canvas.drawCircle(
            x(end.timeMs),
            y(end.percent),
            strokePx * 1.5f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color },
        )
        return bitmap
    }

    /** Sparkline size in dp; the widget's bitmap budget counts it at the largest density. */
    const val SPARK_WIDTH_DP = 44f
    const val SPARK_HEIGHT_DP = 22f
    const val SPARK_STROKE_DP = 1.4f
    private const val SPARK_FILL_ALPHA = 56

    /** "↓1.4M ↑12K" beside the signal reading of the network in use; null when offline. */
    fun speedLine(network: IdleNetworkSnapshot?): String? {
        if (network == null || network.kind == IdleNetworkKind.OFFLINE) return null
        return "\u2193${network.downloadText} \u2191${network.uploadText}"
    }

    /** Spoken form of [speedLine]. */
    fun speedDescription(network: IdleNetworkSnapshot): String =
        "Download ${network.downloadRateText}, upload ${network.uploadRateText}"

    /** What is playing: title, who made it, and whether it is playing or paused. */
    data class WidgetMedia(val title: String, val subtitle: String?, val playing: Boolean)

    /** "Song · Artist" for the row; the title alone when there is no artist. */
    fun mediaLine(media: WidgetMedia): String =
        if (media.subtitle.isNullOrBlank()) media.title else "${media.title} · ${media.subtitle}"

    /**
     * The media session to show: one that is playing first, otherwise a paused one. Reading
     * sessions needs DriveLift's notification access; without it there are none and the row hides.
     */
    fun activeController(context: Context): MediaController? = runCatching {
        val manager = context.getSystemService(MediaSessionManager::class.java) ?: return null
        val sessions = manager.getActiveSessions(ComponentName(context, CockpitNotificationListener::class.java))
        sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.firstOrNull { it.playbackState?.state in SHOWN_STATES }
    }.getOrNull()

    private val SHOWN_STATES = setOf(
        PlaybackState.STATE_PAUSED,
        PlaybackState.STATE_BUFFERING,
        PlaybackState.STATE_CONNECTING,
        PlaybackState.STATE_SKIPPING_TO_NEXT,
        PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
    )

    fun readMedia(context: Context): WidgetMedia? {
        val controller = activeController(context) ?: return null
        return runCatching {
            val meta = controller.metadata
            val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
                ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.takeIf { it.isNotBlank() }
                ?: appLabel(context, controller.packageName)
            val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
                ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)?.takeIf { it.isNotBlank() }
            WidgetMedia(title, artist, controller.playbackState?.state == PlaybackState.STATE_PLAYING)
        }.getOrNull()
    }

    private fun appLabel(context: Context, packageName: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    }.getOrDefault("Playing")

    enum class MediaCommand { PREVIOUS, PLAY_PAUSE, NEXT }

    fun sendMedia(context: Context, command: MediaCommand): Boolean {
        val controller = activeController(context) ?: return false
        return runCatching {
            val controls = controller.transportControls
            when (command) {
                MediaCommand.PREVIOUS -> controls.skipToPrevious()
                MediaCommand.NEXT -> controls.skipToNext()
                MediaCommand.PLAY_PAUSE ->
                    if (controller.playbackState?.state == PlaybackState.STATE_PLAYING) controls.pause() else controls.play()
            }
            true
        }.getOrDefault(false)
    }

    private val mediaScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var mediaRefresh: Job? = null

    /**
     * A media notification was posted or removed (play, pause, next track, stop): redraw the
     * widget once the burst settles, so the media row follows what is playing without polling.
     */
    fun onMediaNotificationChanged(context: Context) {
        if (mediaRefresh?.isActive == true) return
        val appContext = context.applicationContext ?: context
        mediaRefresh = mediaScope.launch {
            delay(MEDIA_REFRESH_DELAY_MS)
            if (CockpitGlanceWidget.hasBoundWidgets(appContext)) CockpitGlanceWidget.updateAllWidgets(appContext)
        }
    }

    private const val MEDIA_REFRESH_DELAY_MS = 800L

    private const val KARACHI_ZONE = "Asia/Karachi"
    private const val PLACE_PREFS = "cockpit_widget_place"
    private const val KEY_LAT = "lat"
    private const val KEY_LON = "lon"
    private const val KEY_AT = "at"
    private const val PLACE_REFRESH_MS = 12L * 60L * 60_000L

    /**
     * Where to work out prayer times. On Pakistan time this is Karachi and location is never read.
     * Elsewhere it is the phone's last known position from what Android already has (no new
     * location request), read at most twice a day; Karachi when there is none or it is not allowed.
     */
    fun prayerPlace(context: Context, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<Double, Double> {
        if (zone.id == KARACHI_ZONE) return PrayerTimesModel.KARACHI_LATITUDE to PrayerTimesModel.KARACHI_LONGITUDE
        val prefs = context.applicationContext.getSharedPreferences(PLACE_PREFS, Context.MODE_PRIVATE)
        val at = prefs.getLong(KEY_AT, 0L)
        if (nowMs - at in 0 until PLACE_REFRESH_MS && prefs.contains(KEY_LAT)) {
            return Double.fromBits(prefs.getLong(KEY_LAT, 0L)) to Double.fromBits(prefs.getLong(KEY_LON, 0L))
        }
        val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val known = if (!allowed) {
            null
        } else {
            runCatching {
                val manager = context.getSystemService(LocationManager::class.java)
                listOf(LocationManager.PASSIVE_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
                    .mapNotNull { provider -> runCatching { manager?.getLastKnownLocation(provider) }.getOrNull() }
                    .maxByOrNull { it.time }
            }.getOrNull()
        }
        val place = known?.let { it.latitude to it.longitude }
            ?: (PrayerTimesModel.KARACHI_LATITUDE to PrayerTimesModel.KARACHI_LONGITUDE)
        prefs.edit()
            .putLong(KEY_LAT, place.first.toRawBits())
            .putLong(KEY_LON, place.second.toRawBits())
            .putLong(KEY_AT, nowMs)
            .apply()
        return place
    }
}
