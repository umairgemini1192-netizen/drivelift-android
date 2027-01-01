package com.drivelift.app.feature.cockpit.launcher

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import org.json.JSONObject

/** One answer of Google about a drive that starts now. */
data class DriveReading(
    val seconds: Int,
    /** The same way without any traffic. */
    val clearSeconds: Int,
    val meters: Int,
)

/** Why there is no figure. Each has its own words in Settings, because each has another remedy. */
enum class DriveProblem { KEY, BILLING, API_OFF, PLACE, NO_ROUTE, NOT_LIVE, LIMIT, OFFLINE, OTHER }

sealed interface DriveAnswer {
    data class Known(val reading: DriveReading) : DriveAnswer
    data class Failed(val problem: DriveProblem) : DriveAnswer
}

/** Which app asks. Google compares both with what the key is locked to. */
data class CallingApp(val packageName: String, val certificateSha1: String)

/**
 * Asks Google's Routes API how long a drive takes with the traffic of this moment.
 *
 * Google gets the two places, the key, and which app asks. It gets no account, no name and no position of the phone.
 * The key goes in a header and never in an address, so it is in no log of addresses.
 */
class RoutesClient(
    private val app: () -> CallingApp,
    private val post: (headers: Map<String, String>, body: String) -> HttpAnswer = ::defaultPost,
) {
    data class HttpAnswer(val status: Int, val body: String)

    fun ask(from: String, to: String, key: String): DriveAnswer {
        val caller = app()
        val headers = mapOf(
            "Content-Type" to "application/json",
            "User-Agent" to OpenMeteoClient.USER_AGENT,
            "X-Goog-Api-Key" to key,
            "X-Goog-FieldMask" to FIELDS,
            "X-Android-Package" to caller.packageName,
            "X-Android-Cert" to caller.certificateSha1,
        )
        val answer = try {
            post(headers, body(from, to))
        } catch (_: IOException) {
            return DriveAnswer.Failed(DriveProblem.OFFLINE)
        }
        return if (answer.status in 200..299) read(answer.body) else DriveAnswer.Failed(problemOf(answer.status, answer.body))
    }

    companion object {
        const val ENDPOINT = "https://routes.googleapis.com/directions/v2:computeRoutes"
        /** Only what is shown. Asking for less costs nothing less, but nothing else about the way comes to the phone. */
        const val FIELDS = "routes.duration,routes.staticDuration,routes.distanceMeters,fallbackInfo"

        private val COORDINATES = Regex("""\(?\s*(-?\d{1,2}(?:\.\d+)?)\s*,\s*(-?\d{1,3}(?:\.\d+)?)\s*\)?""")

        internal fun body(from: String, to: String): String = JSONObject()
            .put("origin", place(from))
            .put("destination", place(to))
            .put("travelMode", "DRIVE")
            .put("routingPreference", "TRAFFIC_AWARE_OPTIMAL")
            .put("languageCode", "en")
            .put("units", "METRIC")
            .toString()

        /** An address or a Plus code goes as it was typed. Two numbers, as Google Maps copies them, are a point on the map. */
        internal fun place(typed: String): JSONObject {
            val point = COORDINATES.matchEntire(typed.trim())?.destructured?.let { (latitude, longitude) -> latitude.toDouble() to longitude.toDouble() }
                ?.takeIf { (latitude, longitude) -> latitude in -90.0..90.0 && longitude in -180.0..180.0 }
                ?: return JSONObject().put("address", typed.trim())
            return JSONObject().put("location", JSONObject().put("latLng", JSONObject().put("latitude", point.first).put("longitude", point.second)))
        }

        internal fun read(raw: String): DriveAnswer {
            val root = runCatching { JSONObject(raw) }.getOrNull() ?: return DriveAnswer.Failed(DriveProblem.OTHER)
            // Google can answer without the traffic when its own service is slow. That is no live figure.
            if (root.optJSONObject("fallbackInfo")?.optString("routingMode") == "FALLBACK_TRAFFIC_UNAWARE") return DriveAnswer.Failed(DriveProblem.NOT_LIVE)
            val route = root.optJSONArray("routes")?.optJSONObject(0) ?: return DriveAnswer.Failed(DriveProblem.NO_ROUTE)
            val seconds = seconds(route.optString("duration"))
            val clear = seconds(route.optString("staticDuration"))
            if (seconds == null || clear == null || seconds <= 0) return DriveAnswer.Failed(DriveProblem.OTHER)
            return DriveAnswer.Known(DriveReading(seconds, clear, route.optInt("distanceMeters", 0)))
        }

        /** "1560s" */
        private fun seconds(text: String): Int? = text.removeSuffix("s").toDoubleOrNull()?.takeIf { it in 0.0..MOST_SECONDS }?.toInt()

        internal fun problemOf(status: Int, raw: String): DriveProblem {
            val error = runCatching { JSONObject(raw).optJSONObject("error") }.getOrNull()
            val details = error?.optJSONArray("details")
            val reasons = (0 until (details?.length() ?: 0)).mapNotNull { details?.optJSONObject(it)?.optString("reason")?.takeIf(String::isNotEmpty) }
            return when {
                "BILLING_DISABLED" in reasons -> DriveProblem.BILLING
                "SERVICE_DISABLED" in reasons -> DriveProblem.API_OFF
                reasons.any { it.startsWith("API_KEY") } || status == 401 || status == 403 -> DriveProblem.KEY
                status == 429 -> DriveProblem.LIMIT
                status == 400 || status == 404 -> DriveProblem.PLACE
                else -> DriveProblem.OTHER
            }
        }

        private const val MOST_SECONDS = 24.0 * 3600.0

        private fun defaultPost(headers: Map<String, String>, body: String): HttpAnswer {
            val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
            return try {
                conn.connectTimeout = 8_000
                conn.readTimeout = 8_000
                conn.requestMethod = "POST"
                conn.doOutput = true
                // The key must never follow a redirect to another address.
                conn.instanceFollowRedirects = false
                headers.forEach(conn::setRequestProperty)
                conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
                val status = conn.responseCode
                val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                HttpAnswer(status, stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty())
            } finally {
                conn.disconnect()
            }
        }
    }
}
