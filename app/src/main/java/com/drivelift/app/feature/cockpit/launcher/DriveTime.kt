package com.drivelift.app.feature.cockpit.launcher

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import androidx.core.content.edit
import com.drivelift.app.feature.savelink.KeystoreSecretBox
import com.drivelift.app.feature.savelink.SecretBox
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Which way the owner drives. [word] is what the launcher is told. */
enum class DriveWay(val word: String) { TO_OFFICE("office"), TO_HOME("home") }

enum class DriveTraffic(val word: String) { CLEAR("clear"), SLOW("slow"), HEAVY("heavy") }

/** The hours of office traffic in which the drive time is looked up. Outside them nothing is asked. */
object DriveHours {
    data class Now(val way: DriveWay, val untilMs: Long)

    private class Hours(val way: DriveWay, val from: LocalTime, val until: LocalTime)

    private val hours = listOf(
        Hours(DriveWay.TO_OFFICE, LocalTime.of(9, 0), LocalTime.of(10, 30)),
        Hours(DriveWay.TO_HOME, LocalTime.of(16, 0), LocalTime.of(18, 0)),
    )
    private val days = DayOfWeek.MONDAY..DayOfWeek.FRIDAY

    /** The way at this moment, or null outside those hours. */
    fun at(nowMs: Long, zone: ZoneId): Now? {
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        if (now.dayOfWeek !in days) return null
        val current = hours.find { now.toLocalTime() >= it.from && now.toLocalTime() < it.until } ?: return null
        return Now(current.way, now.toLocalDate().atTime(current.until).atZone(zone).toInstant().toEpochMilli())
    }

    /** When those hours begin the next time. */
    fun nextStartMs(nowMs: Long, zone: ZoneId): Long {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return (0L..7L).asSequence().map(today::plusDays).filter { it.dayOfWeek in days }
            .flatMap { day -> hours.asSequence().map { day.atTime(it.from).atZone(zone).toInstant().toEpochMilli() } }
            .first { it > nowMs }
    }

    /** From this moment on there is a clear difference between the drive and an empty road. */
    fun traffic(seconds: Int, clearSeconds: Int): DriveTraffic {
        val late = seconds - clearSeconds
        return when {
            late < 3 * 60 || late < clearSeconds * 0.15 -> DriveTraffic.CLEAR
            late < clearSeconds * 0.5 -> DriveTraffic.SLOW
            else -> DriveTraffic.HEAVY
        }
    }
}

data class DriveFigures(val way: DriveWay, val reading: DriveReading, val readAtMs: Long)

/** [home] and [office] as the owner typed them. The key itself is in no state, so that no screen or log can show it. */
data class DriveTimeState(
    val home: String = "",
    val office: String = "",
    val hasKey: Boolean = false,
    val figures: DriveFigures? = null,
    val isAsking: Boolean = false,
    val problem: DriveProblem? = null,
    val isLoaded: Boolean = false,
) {
    val isSetUp: Boolean get() = home.isNotBlank() && office.isNotBlank() && hasKey
}

/**
 * How long the drive to the office or home takes now, for the launcher's ball. Off until the owner has given both
 * places and a key of their own Google Cloud project.
 *
 * Like [CityWeather] it runs nothing by itself. Google is asked while the launcher shows Home, only in [DriveHours],
 * at most every [EVERY_MS], and never more than [MOST_A_DAY] times a day and [MOST_A_MONTH] a month, whatever happens.
 * Google's free limit was 5,000 a month on 30 December 2026. Each try counts, also one that fails.
 *
 * The places and the key are sealed with a key of Android Keystore. A figure is kept only in memory, as Google's
 * terms ask, and is gone with the process.
 */
class DriveTime(
    private val prefs: SharedPreferences,
    private val box: SecretBox,
    private val client: RoutesClient,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var key = ""
    private var triedAtMs = 0L
    private var triedWay: DriveWay? = null

    private val current = MutableStateFlow(DriveTimeState())
    val state: StateFlow<DriveTimeState> = current.asStateFlow()

    init {
        scope.launch { load() }
    }

    /** Keeps the two places, and a new key if [newKey] is not blank, and looks once whether Google finds the way. */
    fun setUp(home: String, office: String, newKey: String = "") {
        scope.launch {
            synchronized(this@DriveTime) {
                if (newKey.isNotBlank()) key = newKey.trim()
                val kept = JSONObject().put(HOME, home.trim()).put(OFFICE, office.trim()).put(KEY, key).toString()
                prefs.edit { putString(SETUP, Base64.encodeToString(box.seal(kept.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)) }
                current.value = DriveTimeState(home.trim(), office.trim(), key.isNotEmpty(), isLoaded = true)
            }
            lookOnce()
        }
    }

    /** Forgets the places, the key and the figure. The count of today's checks stays, because the limit holds all the same. */
    @Synchronized
    fun forget() {
        key = ""
        prefs.edit { remove(SETUP) }
        current.value = DriveTimeState(isLoaded = true)
    }

    /** Keeps the figure new for as long as somebody collects this. Outside the hours it only waits for the next ones. */
    suspend fun keepFresh() {
        state.map { it.isSetUp }.distinctUntilChanged().collectLatest { isSetUp ->
            while (isSetUp) {
                renew()
                delay(waitMs())
            }
        }
    }

    /** Asks when it is time, and only then. */
    fun renew() {
        val now = clockMs()
        val hours = DriveHours.at(now, zone()) ?: return
        if (triedWay == hours.way && now - triedAtMs in 0 until EVERY_MS) return
        ask(hours.way)
    }

    /** Asked for by the owner in Settings, at any hour. The limits hold here too. */
    fun lookOnce() = ask(DriveHours.at(clockMs(), zone())?.way ?: DriveWay.TO_OFFICE)

    /** What Home may show at [nowMs]: only the way of these hours, and nothing that is older than [HOLDS_MS]. */
    fun figuresForHome(nowMs: Long = clockMs()): Pair<DriveFigures, DriveHours.Now>? {
        val hours = DriveHours.at(nowMs, zone()) ?: return null
        val figures = current.value.figures?.takeIf { it.way == hours.way && nowMs - it.readAtMs in 0 until HOLDS_MS } ?: return null
        return figures to hours
    }

    /** Where the drive of these hours ends, for Google Maps. */
    fun destination(way: DriveWay): String = current.value.let { if (way == DriveWay.TO_OFFICE) it.office else it.home }

    internal fun waitMs(): Long {
        val now = clockMs()
        val hours = DriveHours.at(now, zone()) ?: return (DriveHours.nextStartMs(now, zone()) - now).coerceIn(LEAST_WAIT_MS, MOST_WAIT_MS)
        return minOf(triedAtMs + EVERY_MS - now, hours.untilMs - now).coerceIn(LEAST_WAIT_MS, EVERY_MS)
    }

    @Synchronized
    private fun ask(way: DriveWay) {
        val asked = current.value
        if (!asked.isSetUp || asked.isAsking) return
        val now = clockMs()
        triedAtMs = now
        triedWay = way
        if (!countOne(now)) {
            current.value = asked.copy(problem = DriveProblem.LIMIT)
            return
        }
        current.value = asked.copy(isAsking = true)
        val (from, to) = if (way == DriveWay.TO_OFFICE) asked.home to asked.office else asked.office to asked.home
        val with = key
        scope.launch {
            val answer = runCatching { client.ask(from, to, with) }.getOrElse { DriveAnswer.Failed(DriveProblem.OTHER) }
            synchronized(this@DriveTime) {
                val then = current.value
                // Another place or none was chosen while Google was asked, so this answer is about nothing any more.
                if (then.home != asked.home || then.office != asked.office || with != key) return@synchronized
                current.value = when (answer) {
                    is DriveAnswer.Known -> then.copy(figures = DriveFigures(way, answer.reading, clockMs()), isAsking = false, problem = null)
                    is DriveAnswer.Failed -> then.copy(isAsking = false, problem = answer.problem)
                }
            }
        }
    }

    /**
     * Counts a check before it is made, so that not even a crash makes one free. False when the day or the month is used up.
     * Each day keeps a count of its own: a clock that goes past midnight or the end of a month and back finds what was
     * counted before, and one that was wrong for a while blocks nothing once it is right again.
     */
    private fun countOne(nowMs: Long): Boolean {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone()).toLocalDate().toString()
        val counts = prefs.getString(COUNTS, null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
        val days = counts.keys().asSequence().toList()
        val ofMonth = days.filter { it.take(MONTH_LETTERS) == today.take(MONTH_LETTERS) }.sumOf { counts.optInt(it) }
        if (counts.optInt(today) >= MOST_A_DAY || ofMonth >= MOST_A_MONTH) return false
        counts.put(today, counts.optInt(today) + 1)
        // Three months of days are plenty. What is furthest from today goes first, and never a day of this month.
        val now = LocalDate.parse(today).toEpochDay()
        days.filter { it != today }.sortedByDescending { kotlin.math.abs(LocalDate.parse(it).toEpochDay() - now) }.take((days.size - DAYS_KEPT).coerceAtLeast(0)).forEach(counts::remove)
        prefs.edit(commit = true) { putString(COUNTS, counts.toString()) }
        return true
    }

    private fun load() {
        val kept = prefs.getString(SETUP, null)
            ?.let { runCatching { box.open(Base64.decode(it, Base64.NO_WRAP)) }.getOrNull() }
            ?.let { runCatching { JSONObject(String(it, Charsets.UTF_8)) }.getOrNull() }
        synchronized(this) {
            if (current.value.isLoaded) return
            key = kept?.optString(KEY).orEmpty()
            current.value = DriveTimeState(kept?.optString(HOME).orEmpty(), kept?.optString(OFFICE).orEmpty(), key.isNotEmpty(), isLoaded = true)
        }
    }

    companion object {
        internal const val PREFS = "launcher_drive_time"
        private const val KEYSTORE_ALIAS = "drivelift-drive-time"
        private const val SETUP = "setup"
        private const val HOME = "home"
        private const val OFFICE = "office"
        private const val KEY = "key"
        private const val COUNTS = "counts"
        private const val DAYS_KEPT = 92
        private const val MONTH_LETTERS = 7

        const val EVERY_MS = 5L * 60_000L

        /** The hours of one day hold 42 checks. The rest is for trying it in Settings. */
        const val MOST_A_DAY = 60
        const val MOST_A_MONTH = 1_500

        /** A figure that is older says nothing about the road now, so it is shown no more. */
        const val HOLDS_MS = 15L * 60_000L
        private const val LEAST_WAIT_MS = 1_000L
        private const val MOST_WAIT_MS = 30L * 60_000L

        fun create(context: Context): DriveTime = DriveTime(
            prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
            box = KeystoreSecretBox(KEYSTORE_ALIAS),
            client = RoutesClient(app = { callingApp(context) }),
        )

        /** What Google compares with the key: the name of this app and the SHA-1 of the certificate it is signed with. */
        internal fun callingApp(context: Context): CallingApp {
            val signer = runCatching {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            }.getOrNull()
            val sha1 = signer?.let { MessageDigest.getInstance("SHA-1").digest(it) }?.joinToString("") { "%02X".format(it) }.orEmpty()
            return CallingApp(context.packageName, sha1)
        }
    }
}

/** What the ball is told about the drive. The places never go along: a tap opens Google Maps through DriveLift's own intent. */
object DriveTimeContract {
    /** Any of [DriveWay.word]. Without it nothing else here is there. */
    const val KEY_TO = "road_to"
    const val KEY_SECONDS = "road_seconds"
    const val KEY_CLEAR_SECONDS = "road_clear_seconds"
    /** Any of [DriveTraffic.word]. */
    const val KEY_TRAFFIC = "road_traffic"
    const val KEY_READ_AT_MS = "road_read_at_ms"
    /** When these hours end. The figure is shown no longer than that. */
    const val KEY_UNTIL_MS = "road_until_ms"
    /** A [PendingIntent] that opens the way in Google Maps. */
    const val KEY_OPEN = "road_open"

    internal fun Bundle.putRoad(context: Context, drive: DriveTime, nowMs: Long) {
        val (figures, hours) = drive.figuresForHome(nowMs) ?: return
        putString(KEY_TO, figures.way.word)
        putInt(KEY_SECONDS, figures.reading.seconds)
        putInt(KEY_CLEAR_SECONDS, figures.reading.clearSeconds)
        putString(KEY_TRAFFIC, DriveHours.traffic(figures.reading.seconds, figures.reading.clearSeconds).word)
        putLong(KEY_READ_AT_MS, figures.readAtMs)
        putLong(KEY_UNTIL_MS, hours.untilMs)
        putParcelable(KEY_OPEN, openInMaps(context, drive.destination(figures.way)))
    }

    /** Google Maps with the way from where the phone is, and a browser where Google Maps is missing. */
    internal fun mapsIntent(context: Context, destination: String): Intent {
        val address = Uri.parse("https://www.google.com/maps/dir/").buildUpon()
            .appendQueryParameter("api", "1")
            .appendQueryParameter("destination", destination)
            .appendQueryParameter("travelmode", "driving")
            .build()
        val hasMaps = context.packageManager.getLaunchIntentForPackage(GOOGLE_MAPS) != null
        return Intent(Intent.ACTION_VIEW, address).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply { if (hasMaps) setPackage(GOOGLE_MAPS) }
    }

    private fun openInMaps(context: Context, destination: String): PendingIntent =
        PendingIntent.getActivity(context, 0, mapsIntent(context, destination), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private const val GOOGLE_MAPS = "com.google.android.apps.maps"
}
