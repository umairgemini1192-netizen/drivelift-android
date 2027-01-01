package com.drivelift.app.feature.cockpit.launcher

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.MediaMetadata
import android.os.Bundle
import android.os.SystemClock
import androidx.core.content.edit
import com.drivelift.app.Graph
import com.drivelift.app.drive.DriveAbout
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsModel
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsReader
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryModel
import com.drivelift.app.feature.cockpit.hardware.BatteryTimelineModel
import com.drivelift.app.feature.cockpit.hardware.CockpitSignalReader
import com.drivelift.app.feature.cockpit.hardware.LevelSample
import com.drivelift.app.feature.cockpit.launcher.DriveTimeContract.putRoad
import com.drivelift.app.feature.cockpit.notifications.CockpitMediaIsland
import com.drivelift.app.feature.cockpit.widget.CockpitSignalModel
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetActionReceiver
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetActions
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetExtras
import com.drivelift.app.feature.cockpit.widget.MobileSignalState
import com.drivelift.app.feature.cockpit.widget.WidgetSignalState
import com.drivelift.app.feature.cockpit.widget.WifiSignalState
import com.drivelift.app.feature.desktopdrop.model.ServerStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The second pair of messages of [LauncherBridgeContract], for the launcher's ball. It goes only over the bound
 * service, which looks at the caller's signing certificate first, and never as a broadcast.
 *
 * Two things here are more than the numbers of the first pair: what is playing (title and artist) and the name of the
 * Wi-Fi. The owner asked for both on 30 December 2026, because the ball takes the place of the Cockpit widget, which
 * shows them today. They are read when they are asked for, sent to the owner's own launcher on the same phone, and kept
 * nowhere. No caller, no number, no file name and no account address is ever in it.
 */
object LauncherBallContract {
    /** Keeps the asker told until the service is let go. */
    const val MSG_WATCH = 5
    const val MSG_FIGURES = 6
    const val MSG_PRESS = 7

    const val KEY_BUTTON = "button"
    const val BUTTON_TORCH = "torch"
    const val BUTTON_DROP = "drop"
    const val BUTTON_ISLAND = "island"
    const val BUTTON_PREVIOUS = "previous"
    const val BUTTON_PLAY_PAUSE = "play_pause"
    const val BUTTON_NEXT = "next"
    /** The same as Resume and Retry on DriveLift's own Transfers screen. */
    const val BUTTON_RESUME = "resume"
    const val BUTTON_COOL_DOWN = "cool_down"
    const val BUTTON_MOBILE_ONCE = "mobile_once"
    const val BUTTON_TRY_AGAIN = "try_again"
    /** The same as Scan on DriveLift's own Storage intelligence screen. */
    const val BUTTON_SCAN_AGAIN = "scan_again"

    const val KEY_SHELF_VERSION = "shelf_version"
    const val SHELF_VERSION = 1
    const val KEY_COOLING = "cooling"
    const val KEY_COOLING_DIMMED = "cooling_dimmed"
    const val KEY_COOLING_PAUSED = "cooling_paused"

    const val KEY_TORCH_ON = "torch_on"
    const val KEY_TORCH_AVAILABLE = "torch_available"
    const val KEY_DROP_ON = "drop_on"
    const val KEY_ISLAND_ON = "island_on"

    const val KEY_WIFI_NAME = "wifi_name"
    /** 0 to [CockpitSignalModel.MAX_WIFI_ARCS]; not there without Wi-Fi. */
    const val KEY_WIFI_ARCS = "wifi_arcs"
    /** 0 to [CockpitSignalModel.MAX_LEVEL]; not there without service. */
    const val KEY_MOBILE_BARS = "mobile_bars"
    const val KEY_MOBILE_KIND = "mobile_kind"

    const val KEY_SONG = "song"
    const val KEY_ARTIST = "artist"
    const val KEY_IS_PLAYING = "is_playing"
    /** Where the song stood at [KEY_SONG_AT_MS] of the clock that runs since the phone started. */
    const val KEY_SONG_POSITION_MS = "song_position_ms"
    const val KEY_SONG_AT_MS = "song_at_ms"
    const val KEY_SONG_LENGTH_MS = "song_length_ms"
    /** The package of the app that plays, so that the launcher can show its icon. */
    const val KEY_SONG_APP = "song_app"

    /** 48 levels of the battery, half an hour apart, the newest last. -1 where nothing is known. */
    const val KEY_BATTERY_DAY = "battery_day"
    /** On battery until empty, on the charger until full. */
    const val KEY_BATTERY_MINUTES_LEFT = "battery_minutes_left"

    const val KEY_DRIVE_USED_BYTES = "drive_used_bytes"
    /** Not there for an account without a limit. */
    const val KEY_DRIVE_TOTAL_BYTES = "drive_total_bytes"

    /** The widget's own actions, so a press on the ball does exactly what the same press on the widget does. */
    internal val ACTIONS = mapOf(
        BUTTON_TORCH to CockpitWidgetActions.ACTION_TOGGLE_TORCH,
        BUTTON_DROP to CockpitWidgetActions.ACTION_TOGGLE_DROP,
        BUTTON_ISLAND to CockpitWidgetActions.ACTION_TOGGLE_ISLAND,
        BUTTON_PREVIOUS to CockpitWidgetActions.ACTION_MEDIA_PREVIOUS,
        BUTTON_PLAY_PAUSE to CockpitWidgetActions.ACTION_MEDIA_PLAY_PAUSE,
        BUTTON_NEXT to CockpitWidgetActions.ACTION_MEDIA_NEXT,
    )
}

/** Reads what the ball shows, with the readers that the widget and the island use already. */
internal class LauncherBall(private val context: Context) {
    private val graph get() = Graph.get(context)

    /** Something that can change by itself while Home is in view. The rest is read along with it. */
    fun changes(): Flow<Any> = combine<Any?, List<Any?>>(
        graph.cockpit.torchController.state.map { it.isOn to it.available }.distinctUntilChanged(),
        graph.desktopDrop.controller.snapshot.map { it.status }.distinctUntilChanged(),
        graph.cockpit.prefsRepo.state.map { it.masterEnabled }.distinctUntilChanged(),
        CockpitMediaIsland.reads,
        graph.driveSpace.state,
        graph.driveTime.state.map { it.figures }.distinctUntilChanged(),
        graph.cockpit.coolingHold.observeState(),
    ) { it.toList() }

    fun read(nowMs: Long = System.currentTimeMillis()): Bundle = Bundle().apply {
        val cockpit = graph.cockpit
        val torch = cockpit.torchController.state.value
        putBoolean(LauncherBallContract.KEY_TORCH_ON, torch.isOn)
        putBoolean(LauncherBallContract.KEY_TORCH_AVAILABLE, torch.available)
        val drop = graph.desktopDrop.controller.snapshot.value.status
        putBoolean(LauncherBallContract.KEY_DROP_ON, drop == ServerStatus.RUNNING || drop == ServerStatus.STARTING)
        putBoolean(LauncherBallContract.KEY_ISLAND_ON, cockpit.prefsRepo.isMasterEnabledMirrored())
        val cooling = cockpit.coolingHold.currentState()
        putInt(LauncherBallContract.KEY_SHELF_VERSION, LauncherBallContract.SHELF_VERSION)
        putBoolean(LauncherBallContract.KEY_COOLING, cooling.cooling)
        putBoolean(LauncherBallContract.KEY_COOLING_DIMMED, cooling.dimmed)
        putBoolean(LauncherBallContract.KEY_COOLING_PAUSED, cooling.paused)
        runCatching { putSignal(CockpitSignalReader.read(context), cockpit.wifiNameIfKnown().orEmpty()) }
        runCatching { putMusic() }
        runCatching {
            val history = cockpit.batteryHistory.state.value
            putIntArray(LauncherBallContract.KEY_BATTERY_DAY, batteryDay(history.levels, nowMs))
            val details = BatteryDetailsReader.read(context)
            val left = if (BatteryHistoryModel.isOnCharger(details)) {
                BatteryDetailsModel.minutesUntilFull(details)
            } else {
                BatteryHistoryModel.minutesLeftOnBattery(history, nowMs, details)
            }
            left?.let { putLong(LauncherBallContract.KEY_BATTERY_MINUTES_LEFT, it) }
        }
        graph.driveSpace.state.value?.let { space ->
            putLong(LauncherBallContract.KEY_DRIVE_USED_BYTES, space.usedBytes)
            if (space.totalBytes > 0L) putLong(LauncherBallContract.KEY_DRIVE_TOTAL_BYTES, space.totalBytes)
        }
        runCatching { putRoad(context, graph.driveTime, nowMs) }
    }

    private fun Bundle.putMusic() {
        val controller = CockpitWidgetExtras.activeController(context) ?: return
        val media = CockpitWidgetExtras.mediaOf(context, controller) ?: return
        putString(LauncherBallContract.KEY_SONG, media.title.take(MAX_TEXT))
        putString(LauncherBallContract.KEY_SONG_APP, controller.packageName)
        media.subtitle?.let { putString(LauncherBallContract.KEY_ARTIST, it.take(MAX_TEXT)) }
        putBoolean(LauncherBallContract.KEY_IS_PLAYING, media.playing)
        controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0L }
            ?.let { putLong(LauncherBallContract.KEY_SONG_LENGTH_MS, it) }
        val state = controller.playbackState ?: return
        if (state.position < 0L) return
        putLong(LauncherBallContract.KEY_SONG_POSITION_MS, state.position)
        val at = state.lastPositionUpdateTime.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
        putLong(LauncherBallContract.KEY_SONG_AT_MS, at)
    }

    fun press(button: String?) {
        when (button) {
            LauncherBallContract.BUTTON_RESUME -> return graph.transfers.resume()
            LauncherBallContract.BUTTON_COOL_DOWN -> {
                presses.launch { graph.cockpit.coolingHold.pressCoolDown() }
                return
            }
            LauncherBallContract.BUTTON_MOBILE_ONCE -> {
                graph.transfers.allowMobileOnce()
                return
            }
            LauncherBallContract.BUTTON_TRY_AGAIN -> {
                presses.launch { graph.transfers.retryFailed() }
                return
            }
            LauncherBallContract.BUTTON_SCAN_AGAIN -> {
                presses.launch { graph.storageIntelligence.repository.scanAgain() }
                return
            }
        }
        val action = LauncherBallContract.ACTIONS[button] ?: return
        context.sendBroadcast(Intent(context, CockpitWidgetActionReceiver::class.java).setAction(action))
    }

    companion object {
        private val presses = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private const val MAX_TEXT = 80
        private const val HALF_HOURS = 48
        private const val HALF_HOUR_MS = 30L * 60_000L

        internal fun Bundle.putSignal(signal: WidgetSignalState, wifiName: String) {
            if (signal.wifi.state == WifiSignalState.CONNECTED) {
                putInt(LauncherBallContract.KEY_WIFI_ARCS, CockpitSignalModel.wifiArcs(signal.wifi))
                if (wifiName.isNotBlank()) putString(LauncherBallContract.KEY_WIFI_NAME, wifiName.take(MAX_TEXT))
            }
            if (signal.mobile.state == MobileSignalState.CONNECTED) {
                putInt(LauncherBallContract.KEY_MOBILE_BARS, CockpitSignalModel.mobileBars(signal.mobile))
                signal.mobile.networkType?.let { putString(LauncherBallContract.KEY_MOBILE_KIND, it) }
            }
        }

        internal fun batteryDay(levels: List<LevelSample>, nowMs: Long): IntArray = IntArray(HALF_HOURS) { i ->
            BatteryTimelineModel.levelAt(levels, nowMs - (HALF_HOURS - 1 - i) * HALF_HOUR_MS) ?: -1
        }
    }
}

/** Two figures of the connected Google Drive account, and nothing about whose it is. */
data class DriveSpaceFigures(val usedBytes: Long, val totalBytes: Long, val readAtMs: Long)

/**
 * How full Google Drive is, for the launcher. Like [CityWeather] it asks nobody by itself: Drive is asked while the
 * launcher shows Home, at most every [EVERY_MS], and the app's own readings are taken over for free. The last figures
 * stay when there is no network, and go when another account is connected or none is.
 */
class DriveSpace(
    private val prefs: SharedPreferences,
    private val accountEmail: () -> String?,
    private val about: suspend () -> DriveAbout,
    private val clockMs: () -> Long = System::currentTimeMillis,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var isAsking = false
    private var triedAtMs = 0L

    private val current = MutableStateFlow(load())
    val state: StateFlow<DriveSpaceFigures?> = current.asStateFlow()

    /** [news] was just read from Drive for the account that this app is connected to. */
    @Synchronized
    fun keep(news: DriveAbout) {
        val account = accountEmail()
        if (account.isNullOrBlank() || !account.equals(news.email, ignoreCase = true)) return
        val figures = DriveSpaceFigures(news.usedBytes, news.limitBytes, clockMs())
        prefs.edit {
            putLong(USED, figures.usedBytes)
            putLong(TOTAL, figures.totalBytes)
            putLong(READ_AT, figures.readAtMs)
            // Only to notice another account. It is the same private place the app keeps the address itself in.
            putInt(WHOSE, account.lowercase().hashCode())
        }
        current.value = figures
    }

    @Synchronized
    fun renew() {
        val account = accountEmail()
        if (account.isNullOrBlank() || prefs.getInt(WHOSE, 0) != account.lowercase().hashCode()) {
            if (current.value != null) {
                prefs.edit { clear() }
                current.value = null
            }
            if (account.isNullOrBlank()) return
        }
        val now = clockMs()
        if (current.value?.let { now - it.readAtMs in 0 until EVERY_MS } == true) return
        if (isAsking || now - triedAtMs in 0 until TRY_AGAIN_MS) return
        isAsking = true
        triedAtMs = now
        scope.launch {
            val news = runCatching { about() }.getOrNull()
            synchronized(this@DriveSpace) { isAsking = false }
            if (news != null) keep(news)
        }
    }

    private fun load(): DriveSpaceFigures? {
        val used = prefs.getLong(USED, -1L)
        return if (used < 0L) null else DriveSpaceFigures(used, prefs.getLong(TOTAL, 0L), prefs.getLong(READ_AT, 0L))
    }

    companion object {
        internal const val PREFS = "launcher_drive_space"
        private const val USED = "used"
        private const val TOTAL = "total"
        private const val READ_AT = "read_at"
        private const val WHOSE = "whose"
        const val EVERY_MS = 60L * 60_000L
        const val TRY_AGAIN_MS = 5L * 60_000L
    }
}
