package com.drivelift.app.feature.cockpit.launcher

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Shared contract between DriveLift and the companion DriveLift Launcher (`com.drivelift.launcher`).
 * Only numeric/status telemetry and sanitized event metadata cross this boundary:
 * NEVER caller names, phone numbers, filenames, or personal data.
 */
object LauncherBridgeContract {
    const val LAUNCHER_PACKAGE = "com.drivelift.launcher"
    const val ACTION_BIND_BRIDGE = "com.drivelift.app.action.BIND_LAUNCHER_BRIDGE"

    const val MSG_REQUEST_SNAPSHOT = 1
    const val MSG_SNAPSHOT_RESPONSE = 2
    const val MSG_SET_RIM_VISIBLE = 3
    const val MSG_SET_SMOKE_OWNER = 4

    /** Hard fallback from kit README: if launcher does not restore the rim within 3 s, DriveLift restores it itself. */
    const val RIM_AUTO_RESTORE_MS = 3_000L

    // Weather & air quality (from Open-Meteo, coordinates only, CC BY 4.0)
    const val KEY_TEMP_C = "temp_c"
    const val KEY_FEELS_LIKE_C = "feels_like_c"
    const val KEY_WIND_KMH = "wind_kmh"
    const val KEY_RAIN_PCT = "rain_pct"
    const val KEY_AQI = "aqi"
    const val KEY_UV = "uv"
    const val KEY_CONDITION = "condition"
    const val KEY_HOURLY_TEMP_C = "hourly_temp_c"
    const val KEY_HOURLY_RAIN = "hourly_rain"
    const val KEY_WEATHER_AT_MS = "weather_at_ms"
    /** Only that a city was chosen, never which one. */
    const val KEY_WEATHER_CITY_SET = "weather_city_set"
    const val KEY_WEATHER_ATTRIBUTION = "weather_attribution"
    const val WEATHER_ATTRIBUTION = "Weather and air quality by Open-Meteo (CC BY 4.0, CAMS). Non-commercial use."

    // Network & storage signals
    const val KEY_WIFI_DBM = "wifi_dbm"
    const val KEY_MOBILE_DBM = "mobile_dbm"
    const val KEY_SPEED_LABEL = "speed_label"
    const val KEY_TRANSFER_PCT = "transfer_pct"
    const val KEY_DRIVE_USED_LABEL = "drive_used_label"
    const val KEY_DRIVE_USED_FRACTION = "drive_used_fraction"
    const val KEY_LAST_BACKUP_LABEL = "last_backup_label"

    // Island geometry & mutual exclusion
    const val KEY_ISLAND_LEFT = "island_left"
    const val KEY_ISLAND_TOP = "island_top"
    const val KEY_ISLAND_RIGHT = "island_right"
    const val KEY_ISLAND_BOTTOM = "island_bottom"
    const val KEY_ISLAND_RADIUS_PX = "island_radius_px"
    const val KEY_RIM_VISIBLE = "rim_visible"
    const val KEY_START_TIME_UPTIME_NANOS = "start_time_uptime_nanos"
    const val KEY_DRIVELIFT_SMOKE_ACTIVE = "drivelift_smoke_active"
    const val KEY_LAUNCHER_SMOKE_ACTIVE = "launcher_smoke_active"

    // Urgent event (zero names or numbers)
    const val KEY_EVENT_KIND = "event_kind"
    const val KEY_EVENT_ACCENT_ARGB = "event_accent_argb"
    const val KEY_EVENT_PERCENT = "event_percent"
    const val KEY_EVENT_END_TIME_MS = "event_end_time_ms"

    const val EVENT_NONE = "none"
    const val EVENT_PRAYER = "prayer"
    const val EVENT_TRANSFER = "transfer"
    const val EVENT_CHARGING = "charging"
    const val EVENT_CALL = "call"
    const val EVENT_HEAT = "heat"
}

/** Sanitized snapshot held in memory and served over [LauncherBridgeService]. */
data class LauncherBridgeSnapshot(
    val tempC: Int? = null,
    val feelsLikeC: Int? = null,
    val windKmh: Int? = null,
    val rainPct: Int? = null,
    val aqi: Int? = null,
    val uv: Int? = null,
    val condition: String? = null,
    val hourlyTempC: IntArray = IntArray(0),
    val hourlyRain: FloatArray = FloatArray(0),
    val weatherAtMs: Long = 0L,
    val weatherCitySet: Boolean = false,
    val wifiDbm: Int? = null,
    val mobileDbm: Int? = null,
    val speedLabel: String? = null,
    val transferPct: Int? = null,
    val driveUsedLabel: String? = null,
    val driveUsedFraction: Float? = null,
    val lastBackupLabel: String? = null,
    val islandLeft: Int = 0,
    val islandTop: Int = 0,
    val islandRight: Int = 0,
    val islandBottom: Int = 0,
    val islandRadiusPx: Float = 0f,
    val rimVisible: Boolean = true,
    val startTimeUptimeNanos: Long = 0L,
    val driveLiftSmokeActive: Boolean = false,
    val eventKind: String = LauncherBridgeContract.EVENT_NONE,
    val eventAccentArgb: Int = 0xFF00D9F7.toInt(),
    val eventPercent: Int = -1,
    val eventEndTimeMs: Long = 0L,
) {
    fun toBundle(): Bundle = Bundle().apply {
        tempC?.let { putInt(LauncherBridgeContract.KEY_TEMP_C, it) }
        feelsLikeC?.let { putInt(LauncherBridgeContract.KEY_FEELS_LIKE_C, it) }
        windKmh?.let { putInt(LauncherBridgeContract.KEY_WIND_KMH, it) }
        rainPct?.let { putInt(LauncherBridgeContract.KEY_RAIN_PCT, it) }
        aqi?.let { putInt(LauncherBridgeContract.KEY_AQI, it) }
        uv?.let { putInt(LauncherBridgeContract.KEY_UV, it) }
        condition?.let { putString(LauncherBridgeContract.KEY_CONDITION, it) }
        if (hourlyTempC.isNotEmpty()) putIntArray(LauncherBridgeContract.KEY_HOURLY_TEMP_C, hourlyTempC)
        if (hourlyRain.isNotEmpty()) putFloatArray(LauncherBridgeContract.KEY_HOURLY_RAIN, hourlyRain)
        if (weatherAtMs > 0L) putLong(LauncherBridgeContract.KEY_WEATHER_AT_MS, weatherAtMs)
        putBoolean(LauncherBridgeContract.KEY_WEATHER_CITY_SET, weatherCitySet)
        putString(LauncherBridgeContract.KEY_WEATHER_ATTRIBUTION, LauncherBridgeContract.WEATHER_ATTRIBUTION)

        wifiDbm?.let { putInt(LauncherBridgeContract.KEY_WIFI_DBM, it) }
        mobileDbm?.let { putInt(LauncherBridgeContract.KEY_MOBILE_DBM, it) }
        speedLabel?.let { putString(LauncherBridgeContract.KEY_SPEED_LABEL, it) }
        transferPct?.let { putInt(LauncherBridgeContract.KEY_TRANSFER_PCT, it) }
        driveUsedLabel?.let { putString(LauncherBridgeContract.KEY_DRIVE_USED_LABEL, it) }
        driveUsedFraction?.let { putFloat(LauncherBridgeContract.KEY_DRIVE_USED_FRACTION, it) }
        lastBackupLabel?.let { putString(LauncherBridgeContract.KEY_LAST_BACKUP_LABEL, it) }

        putInt(LauncherBridgeContract.KEY_ISLAND_LEFT, islandLeft)
        putInt(LauncherBridgeContract.KEY_ISLAND_TOP, islandTop)
        putInt(LauncherBridgeContract.KEY_ISLAND_RIGHT, islandRight)
        putInt(LauncherBridgeContract.KEY_ISLAND_BOTTOM, islandBottom)
        putFloat(LauncherBridgeContract.KEY_ISLAND_RADIUS_PX, islandRadiusPx)
        putBoolean(LauncherBridgeContract.KEY_RIM_VISIBLE, rimVisible)
        putLong(LauncherBridgeContract.KEY_START_TIME_UPTIME_NANOS, startTimeUptimeNanos)
        putBoolean(LauncherBridgeContract.KEY_DRIVELIFT_SMOKE_ACTIVE, driveLiftSmokeActive)

        putString(LauncherBridgeContract.KEY_EVENT_KIND, sanitizeEventKind(eventKind))
        putInt(LauncherBridgeContract.KEY_EVENT_ACCENT_ARGB, eventAccentArgb)
        putInt(LauncherBridgeContract.KEY_EVENT_PERCENT, eventPercent)
        putLong(LauncherBridgeContract.KEY_EVENT_END_TIME_MS, eventEndTimeMs)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LauncherBridgeSnapshot) return false
        return tempC == other.tempC &&
            feelsLikeC == other.feelsLikeC &&
            windKmh == other.windKmh &&
            rainPct == other.rainPct &&
            aqi == other.aqi &&
            uv == other.uv &&
            condition == other.condition &&
            hourlyTempC.contentEquals(other.hourlyTempC) &&
            hourlyRain.contentEquals(other.hourlyRain) &&
            weatherAtMs == other.weatherAtMs &&
            weatherCitySet == other.weatherCitySet &&
            wifiDbm == other.wifiDbm &&
            mobileDbm == other.mobileDbm &&
            speedLabel == other.speedLabel &&
            transferPct == other.transferPct &&
            driveUsedLabel == other.driveUsedLabel &&
            driveUsedFraction == other.driveUsedFraction &&
            lastBackupLabel == other.lastBackupLabel &&
            islandLeft == other.islandLeft &&
            islandTop == other.islandTop &&
            islandRight == other.islandRight &&
            islandBottom == other.islandBottom &&
            islandRadiusPx == other.islandRadiusPx &&
            rimVisible == other.rimVisible &&
            startTimeUptimeNanos == other.startTimeUptimeNanos &&
            driveLiftSmokeActive == other.driveLiftSmokeActive &&
            eventKind == other.eventKind &&
            eventAccentArgb == other.eventAccentArgb &&
            eventPercent == other.eventPercent &&
            eventEndTimeMs == other.eventEndTimeMs
    }

    override fun hashCode(): Int {
        var result = tempC ?: 0
        result = 31 * result + (feelsLikeC ?: 0)
        result = 31 * result + (windKmh ?: 0)
        result = 31 * result + (rainPct ?: 0)
        result = 31 * result + (aqi ?: 0)
        result = 31 * result + (uv ?: 0)
        result = 31 * result + (condition?.hashCode() ?: 0)
        result = 31 * result + hourlyTempC.contentHashCode()
        result = 31 * result + hourlyRain.contentHashCode()
        result = 31 * result + weatherAtMs.hashCode()
        result = 31 * result + weatherCitySet.hashCode()
        result = 31 * result + (wifiDbm ?: 0)
        result = 31 * result + (mobileDbm ?: 0)
        result = 31 * result + (speedLabel?.hashCode() ?: 0)
        result = 31 * result + (transferPct ?: 0)
        result = 31 * result + (driveUsedLabel?.hashCode() ?: 0)
        result = 31 * result + (driveUsedFraction?.hashCode() ?: 0)
        result = 31 * result + (lastBackupLabel?.hashCode() ?: 0)
        result = 31 * result + islandLeft
        result = 31 * result + islandTop
        result = 31 * result + islandRight
        result = 31 * result + islandBottom
        result = 31 * result + islandRadiusPx.hashCode()
        result = 31 * result + rimVisible.hashCode()
        result = 31 * result + startTimeUptimeNanos.hashCode()
        result = 31 * result + driveLiftSmokeActive.hashCode()
        result = 31 * result + eventKind.hashCode()
        result = 31 * result + eventAccentArgb
        result = 31 * result + eventPercent
        result = 31 * result + eventEndTimeMs.hashCode()
        return result
    }

    /** The same snapshot with [weather] in it, or with none. Everything else stays as it is. */
    fun withWeather(weather: OpenMeteoSnapshot?, citySet: Boolean): LauncherBridgeSnapshot = copy(
        tempC = weather?.tempC,
        feelsLikeC = weather?.feelsLikeC,
        windKmh = weather?.windKmh,
        rainPct = weather?.rainPct,
        aqi = weather?.aqi,
        uv = weather?.uv,
        condition = weather?.condition,
        hourlyTempC = weather?.hourlyTempC ?: IntArray(0),
        hourlyRain = weather?.hourlyRain ?: FloatArray(0),
        weatherAtMs = weather?.fetchedAtMs ?: 0L,
        weatherCitySet = citySet,
    )

    companion object {
        private val ALLOWED_EVENTS = setOf(
            LauncherBridgeContract.EVENT_NONE,
            LauncherBridgeContract.EVENT_PRAYER,
            LauncherBridgeContract.EVENT_TRANSFER,
            LauncherBridgeContract.EVENT_CHARGING,
            LauncherBridgeContract.EVENT_CALL,
            LauncherBridgeContract.EVENT_HEAT,
        )

        /** Rejects anything outside the known event enum so no free-form name or number can leak. */
        fun sanitizeEventKind(raw: String): String =
            if (raw in ALLOWED_EVENTS) raw else LauncherBridgeContract.EVENT_NONE
    }
}

/**
 * Thread-safe bridge state holder with a hard 3-second watchdog that restores DriveLift's island
 * rim automatically if the launcher stops or crashes mid-transition.
 */
object LauncherBridgeState {
    private val current = AtomicReference(LauncherBridgeSnapshot())
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "launcher-rim-watchdog").apply { isDaemon = true }
    }
    @Volatile
    private var rimWatchdog: ScheduledFuture<*>? = null
    private val rimGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    fun snapshot(): LauncherBridgeSnapshot = current.get()

    fun update(transform: (LauncherBridgeSnapshot) -> LauncherBridgeSnapshot) {
        current.updateAndGet(transform)
    }

    fun setIslandGeometry(left: Int, top: Int, right: Int, bottom: Int, radiusPx: Float) {
        update { it.copy(islandLeft = left, islandTop = top, islandRight = right, islandBottom = bottom, islandRadiusPx = radiusPx) }
    }

    fun setEvent(kind: String, accentArgb: Int, percent: Int = -1, endTimeMs: Long = 0L) {
        update {
            it.copy(
                eventKind = LauncherBridgeSnapshot.sanitizeEventKind(kind),
                eventAccentArgb = accentArgb,
                eventPercent = percent,
                eventEndTimeMs = endTimeMs,
                startTimeUptimeNanos = SystemClock.uptimeNanos(),
            )
        }
    }

    @Synchronized
    fun setRimVisible(visible: Boolean, restoreAfterMs: Long = LauncherBridgeContract.RIM_AUTO_RESTORE_MS) {
        val gen = rimGeneration.incrementAndGet()
        rimWatchdog?.cancel(false)
        rimWatchdog = null
        update { it.copy(rimVisible = visible, startTimeUptimeNanos = SystemClock.uptimeNanos()) }
        if (!visible && restoreAfterMs > 0L) {
            rimWatchdog = scheduler.schedule(
                {
                    synchronized(this) {
                        if (rimGeneration.get() == gen) {
                            update { it.copy(rimVisible = true) }
                        }
                    }
                },
                restoreAfterMs,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    fun setDriveLiftSmokeActive(active: Boolean) {
        update { it.copy(driveLiftSmokeActive = active) }
    }

    @Synchronized
    fun resetForTest() {
        rimGeneration.incrementAndGet()
        rimWatchdog?.cancel(false)
        rimWatchdog = null
        current.set(LauncherBridgeSnapshot())
    }
}

/** Verifies the bound caller is genuinely DriveLift Launcher with a matching signing certificate. */
object LauncherCallerVerifier {
    /**
     * SHA-256 of the owner's own launcher certificate, as lower-case hex without colons. It is public, the
     * key is not. The owner made the key and sent this line on December 29, 2026. A launcher signed with the
     * same key as this DriveLift is answered as well. Never put the certificate of a test key here.
     */
    val LAUNCHER_CERTS_SHA256: Set<String> = setOf("cb36350def1d71322566a99efd0d58d571461d32b2adf20183e32deb2083399c")

    fun isTrustedLauncher(
        context: Context,
        callingUid: Int,
        trustedCertSha256: Set<String> = LAUNCHER_CERTS_SHA256,
    ): Boolean {
        val pm = context.packageManager
        val packages = pm.getPackagesForUid(callingUid) ?: return false
        if (LauncherBridgeContract.LAUNCHER_PACKAGE !in packages) return false
        val sameKey = runCatching {
            pm.checkSignatures(context.packageName, LauncherBridgeContract.LAUNCHER_PACKAGE) ==
                android.content.pm.PackageManager.SIGNATURE_MATCH
        }.getOrDefault(false)
        if (sameKey) return true
        val normalizedTrusted = trustedCertSha256.map { it.lowercase() }.toSet()
        if (normalizedTrusted.isEmpty()) return false
        val signingInfo = runCatching {
            val info = pm.getPackageInfo(
                LauncherBridgeContract.LAUNCHER_PACKAGE,
                android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES,
            )
            info.signingInfo
        }.getOrNull() ?: return false
        val certs: List<ByteArray> = signingInfo.apkContentsSigners?.map { it.toByteArray() }.orEmpty()
        return matchesTrustedSingleSigner(
            hasMultipleSigners = signingInfo.hasMultipleSigners(),
            signerCertBytes = certs,
            trustedCertSha256 = normalizedTrusted,
        )
    }

    internal fun matchesTrustedSingleSigner(
        hasMultipleSigners: Boolean,
        signerCertBytes: List<ByteArray>,
        trustedCertSha256: Set<String>,
    ): Boolean {
        if (hasMultipleSigners) return false
        val normalized = trustedCertSha256.map { it.lowercase() }.toSet()
        if (normalized.isEmpty()) return false
        return signerCertBytes.any { bytes ->
            val sha = java.security.MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }
            sha in normalized
        }
    }
}
