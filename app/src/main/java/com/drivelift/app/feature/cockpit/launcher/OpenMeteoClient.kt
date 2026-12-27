package com.drivelift.app.feature.cockpit.launcher

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import org.json.JSONObject

data class CityCoordinates(
    val name: String,
    val latitude: Double,
    val longitude: Double,
)

data class OpenMeteoSnapshot(
    val tempC: Int,
    val feelsLikeC: Int,
    val windKmh: Int,
    val rainPct: Int,
    val aqi: Int?,
    val uv: Int?,
    val condition: String,
    val hourlyTempC: IntArray,
    val hourlyRain: FloatArray,
    val fetchedAtMs: Long,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OpenMeteoSnapshot) return false
        return tempC == other.tempC &&
            feelsLikeC == other.feelsLikeC &&
            windKmh == other.windKmh &&
            rainPct == other.rainPct &&
            aqi == other.aqi &&
            uv == other.uv &&
            condition == other.condition &&
            hourlyTempC.contentEquals(other.hourlyTempC) &&
            hourlyRain.contentEquals(other.hourlyRain) &&
            fetchedAtMs == other.fetchedAtMs
    }

    override fun hashCode(): Int {
        var result = tempC
        result = 31 * result + feelsLikeC
        result = 31 * result + windKmh
        result = 31 * result + rainPct
        result = 31 * result + (aqi ?: 0)
        result = 31 * result + (uv ?: 0)
        result = 31 * result + condition.hashCode()
        result = 31 * result + hourlyTempC.contentHashCode()
        result = 31 * result + hourlyRain.contentHashCode()
        result = 31 * result + fetchedAtMs.hashCode()
        return result
    }
}

/**
 * Fetches weather and air quality from Open-Meteo (free non-commercial tier, no API key, CC BY 4.0).
 * Privacy rule: only the city's coordinates are sent to the forecast and air-quality endpoints.
 * No location permission is used or requested. Refreshes at most every 30 minutes.
 */
class OpenMeteoClient(
    private val httpGet: (String) -> String = ::defaultHttpGet,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private data class CacheEntry(
        val coords: CityCoordinates,
        val snapshot: OpenMeteoSnapshot,
        val fetchedAtMs: Long,
    )

    @Volatile
    private var cache: CacheEntry? = null

    fun geocodeCity(city: String): CityCoordinates? {
        val clean = city.trim()
        if (clean.isEmpty()) return null
        val url = buildGeocodeUrl(clean)
        return runCatching { parseGeocode(httpGet(url)) }.getOrNull()
    }

    fun fetchIfStale(coords: CityCoordinates, force: Boolean = false): OpenMeteoSnapshot? {
        val now = clockMs()
        val prev = cache
        val sameCity = prev != null &&
            prev.coords.latitude == coords.latitude &&
            prev.coords.longitude == coords.longitude
        if (!force && sameCity && now - prev!!.fetchedAtMs < WEATHER_REFRESH_MS) {
            return prev.snapshot
        }
        val fallback = if (sameCity) prev!!.snapshot else null
        val forecastJson = runCatching { httpGet(buildForecastUrl(coords.latitude, coords.longitude)) }.getOrNull()
            ?: return fallback
        val aqiJson = runCatching { httpGet(buildAirQualityUrl(coords.latitude, coords.longitude)) }.getOrNull()
        val parsed = runCatching { parseWeatherAndAqi(forecastJson, aqiJson, now) }.getOrNull()
            ?: return fallback
        cache = CacheEntry(coords = coords, snapshot = parsed, fetchedAtMs = now)
        return parsed
    }

    companion object {
        const val WEATHER_REFRESH_MS = 30L * 60_000L

        fun buildGeocodeUrl(city: String): String {
            val encoded = URLEncoder.encode(city.trim(), StandardCharsets.UTF_8.name())
            return "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&format=json"
        }

        /** Sends strictly latitude and longitude (no city name, no device identifiers). */
        fun buildForecastUrl(latitude: Double, longitude: Double): String =
            "https://api.open-meteo.com/v1/forecast?latitude=$latitude&longitude=$longitude" +
                "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m,precipitation_probability" +
                "&hourly=temperature_2m,precipitation_probability&forecast_hours=12"

        /** Sends strictly latitude and longitude (no city name, no device identifiers). */
        fun buildAirQualityUrl(latitude: Double, longitude: Double): String =
            "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$latitude&longitude=$longitude&current=us_aqi,uv_index"

        fun parseGeocode(raw: String): CityCoordinates? {
            val results = JSONObject(raw).optJSONArray("results") ?: return null
            val first = results.optJSONObject(0) ?: return null
            val name = first.optString("name").takeIf { it.isNotBlank() } ?: return null
            return CityCoordinates(name, first.getDouble("latitude"), first.getDouble("longitude"))
        }

        fun parseWeatherAndAqi(forecastRaw: String, aqiRaw: String?, nowMs: Long): OpenMeteoSnapshot {
            val root = JSONObject(forecastRaw)
            val current = root.getJSONObject("current")
            val tempC = current.getDouble("temperature_2m").toInt()
            val feelsLike = current.optDouble("apparent_temperature", tempC.toDouble()).toInt()
            val wind = current.optDouble("wind_speed_10m", 0.0).toInt()
            val rain = current.optInt("precipitation_probability", 0).coerceIn(0, 100)
            val code = current.optInt("weather_code", 0)

            val hourly = root.optJSONObject("hourly")
            val tempsArr = hourly?.optJSONArray("temperature_2m")
            val rainArr = hourly?.optJSONArray("precipitation_probability")
            val limit = minOf(12, tempsArr?.length() ?: 0)
            val hourlyTempList = ArrayList<Int>(limit)
            val hourlyRainList = ArrayList<Float>(limit)
            for (i in 0 until limit) {
                val t = tempsArr?.opt(i) as? Number ?: continue
                hourlyTempList += t.toInt()
                val r = (rainArr?.opt(i) as? Number)?.toDouble() ?: 0.0
                hourlyRainList += (r / 100.0).toFloat().coerceIn(0f, 1f)
            }
            val hourlyTemp = hourlyTempList.toIntArray()
            val hourlyRain = hourlyRainList.toFloatArray()

            var aqi: Int? = null
            var uv: Int? = null
            if (!aqiRaw.isNullOrBlank()) {
                val aqCurrent = runCatching { JSONObject(aqiRaw).optJSONObject("current") }.getOrNull()
                if (aqCurrent != null) {
                    aqi = (aqCurrent.opt("us_aqi") as? Number)?.toInt()
                    uv = (aqCurrent.opt("uv_index") as? Number)?.toInt()
                }
            }

            return OpenMeteoSnapshot(
                tempC = tempC,
                feelsLikeC = feelsLike,
                windKmh = wind,
                rainPct = rain,
                aqi = aqi,
                uv = uv,
                condition = conditionFromWmo(code),
                hourlyTempC = hourlyTemp,
                hourlyRain = hourlyRain,
                fetchedAtMs = nowMs,
            )
        }

        private fun conditionFromWmo(code: Int): String = when (code) {
            0 -> "Clear"
            1, 2, 3 -> "Cloudy"
            45, 48 -> "Haze"
            in 51..67, in 80..82 -> "Rain"
            in 71..77, in 85..86 -> "Snow"
            in 95..99 -> "Storm"
            else -> "Clear"
        }

        fun loadCity(context: Context): String? =
            context.getSharedPreferences("launcher_weather_prefs", Context.MODE_PRIVATE).getString("city", null)

        fun saveCity(context: Context, city: String) {
            context.getSharedPreferences("launcher_weather_prefs", Context.MODE_PRIVATE).edit().putString("city", city.trim()).apply()
        }

        private fun defaultHttpGet(urlString: String): String {
            val conn = URL(urlString).openConnection() as HttpURLConnection
            conn.connectTimeout = 8_000
            conn.readTimeout = 8_000
            conn.requestMethod = "GET"
            return try {
                conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }
    }
}
