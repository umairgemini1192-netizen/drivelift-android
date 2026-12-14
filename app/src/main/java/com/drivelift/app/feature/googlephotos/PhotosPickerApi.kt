package com.drivelift.app.feature.googlephotos

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException

/** Google refused the token: the next try asks Android for a fresh one, or the person signs in again. */
class PhotosAuthException : IOException("Google asked to sign in again")

/** Google answered with an error no retry changes, such as the Photos Picker API being off in the project. */
class PhotosApiException(val status: Int, val reason: String, message: String) : IOException(message)

/** A picked file's download answered [status]. 408, 429 and 5xx pass with time; other codes do not. */
class PhotosDownloadException(val status: Int, message: String) : IOException(message) {
    val recoverable: Boolean get() = status == 408 || status == 429 || status >= 500
}

/** One picking session: [pickerUri] is Google's picking page; [mediaItemsSet] turns true once the person is done. */
data class PickerSession(
    val id: String,
    val pickerUri: String,
    val mediaItemsSet: Boolean,
    val pollIntervalMs: Long,
    val timeoutMs: Long,
)

/** One picked photo or video, with the address its original file is read from. */
data class PickedItem(
    val id: String,
    val isVideo: Boolean,
    val baseUrl: String,
    val mimeType: String,
    val filename: String,
) {
    /** `=d` gives a photo's original with its details, `=dv` a video's original file. */
    val downloadUrl: String get() = baseUrl + if (isVideo) "=dv" else "=d"
}

/**
 * Google's Photos Picker API (https://developers.google.com/photos/picker). Since March 2025 an app can no
 * longer read the whole Google Photos library; instead the person picks photos and videos on Google's own
 * picking page, and the app reads only those, for as long as the session lasts.
 */
class PhotosPickerApi(
    private val client: OkHttpClient,
    private val base: HttpUrl = DEFAULT_BASE.toHttpUrl(),
) {
    fun createSession(token: String): PickerSession {
        val request = Request.Builder()
            .url(base.newBuilder().addPathSegments("v1/sessions").build())
            .header("Authorization", "Bearer $token")
            .post("{}".toRequestBody(JSON))
            .build()
        return client.newCall(request).execute().use { parseSession(read(it)) }
    }

    fun getSession(token: String, id: String): PickerSession {
        val request = Request.Builder()
            .url(base.newBuilder().addPathSegments("v1/sessions").addPathSegment(id).build())
            .header("Authorization", "Bearer $token")
            .build()
        return client.newCall(request).execute().use { parseSession(read(it)) }
    }

    /** Every picked item of the session, across pages. */
    fun listItems(token: String, sessionId: String): List<PickedItem> {
        val out = ArrayList<PickedItem>()
        var page: String? = null
        do {
            val url = base.newBuilder().addPathSegments("v1/mediaItems")
                .addQueryParameter("sessionId", sessionId)
                .addQueryParameter("pageSize", "100")
                .apply { if (page != null) addQueryParameter("pageToken", page) }
                .build()
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
            val json = client.newCall(request).execute().use { read(it) }
            out += parseItems(json)
            page = json.optString("nextPageToken").takeIf { it.isNotBlank() }
        } while (page != null)
        return out
    }

    /** The original file. The caller closes the response. */
    fun download(token: String, item: PickedItem): Response {
        val request = Request.Builder().url(item.downloadUrl).header("Authorization", "Bearer $token").build()
        val response = client.newCall(request).execute()
        if (response.code == 401) {
            response.close()
            throw PhotosAuthException()
        }
        if (!response.isSuccessful) {
            response.close()
            throw PhotosDownloadException(response.code, "Google Photos sent code ${response.code} for ${item.filename}")
        }
        return response
    }

    /** Ends the session once its items are saved, as Google asks. Best effort. */
    fun deleteSession(token: String, id: String) {
        val request = Request.Builder()
            .url(base.newBuilder().addPathSegments("v1/sessions").addPathSegment(id).build())
            .header("Authorization", "Bearer $token")
            .delete()
            .build()
        runCatching { client.newCall(request).execute().close() }
    }

    private fun read(response: Response): JSONObject {
        val text = response.body?.string().orEmpty()
        if (response.code == 401) throw PhotosAuthException()
        if (!response.isSuccessful) {
            val error = runCatching { JSONObject(text).optJSONObject("error") }.getOrNull()
            throw PhotosApiException(response.code, reasonOf(error), describe(response.code, error))
        }
        return runCatching { JSONObject(text) }.getOrElse { throw IOException("Google Photos sent an unreadable answer") }
    }

    companion object {
        const val DEFAULT_BASE = "https://photospicker.googleapis.com/"
        const val SCOPE = "https://www.googleapis.com/auth/photospicker.mediaitems.readonly"
        private val JSON = "application/json; charset=utf-8".toMediaType()

        /** Google's reason word, such as SERVICE_DISABLED when the Photos Picker API is off in the project. */
        fun reasonOf(error: JSONObject?): String {
            val details = error?.optJSONArray("details") ?: return error?.optString("status").orEmpty()
            for (i in 0 until details.length()) {
                val reason = details.optJSONObject(i)?.optString("reason").orEmpty()
                if (reason.isNotBlank()) return reason
            }
            return error.optString("status")
        }

        fun describe(code: Int, error: JSONObject?): String {
            val reason = reasonOf(error)
            return when {
                reason == "SERVICE_DISABLED" || reason == "ACCESS_NOT_CONFIGURED" ->
                    "The Photos Picker API is turned off in DriveLift's Google Cloud project."
                code == 403 -> "Google did not allow access to Google Photos ($reason)."
                code == 429 -> "Google Photos asked to wait a little. Try again in a minute."
                else -> "Google Photos sent code $code" + (if (reason.isNotBlank()) " ($reason)" else "") + "."
            }
        }

        fun parseSession(json: JSONObject): PickerSession {
            val polling = json.optJSONObject("pollingConfig")
            return PickerSession(
                id = json.optString("id"),
                pickerUri = json.optString("pickerUri"),
                mediaItemsSet = json.optBoolean("mediaItemsSet", false),
                pollIntervalMs = durationMs(polling?.optString("pollInterval"), 5_000L),
                timeoutMs = durationMs(polling?.optString("timeoutIn"), 30 * 60_000L),
            )
        }

        fun parseItems(json: JSONObject): List<PickedItem> {
            val array = json.optJSONArray("mediaItems") ?: return emptyList()
            return (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                val file = item.optJSONObject("mediaFile") ?: return@mapNotNull null
                val baseUrl = file.optString("baseUrl")
                val id = item.optString("id")
                if (baseUrl.isBlank() || id.isBlank()) return@mapNotNull null
                val mime = file.optString("mimeType")
                val isVideo = item.optString("type") == "VIDEO" || mime.startsWith("video/")
                PickedItem(
                    id = id,
                    isVideo = isVideo,
                    baseUrl = baseUrl,
                    mimeType = mime.ifBlank { if (isVideo) "video/mp4" else "image/jpeg" },
                    filename = file.optString("filename").ifBlank { id.take(24) + if (isVideo) ".mp4" else ".jpg" },
                )
            }
        }

        /** Google writes durations as "5s" or "1799.5s". */
        fun durationMs(text: String?, fallback: Long): Long {
            val seconds = text?.removeSuffix("s")?.toDoubleOrNull() ?: return fallback
            return (seconds * 1000).toLong().coerceAtLeast(1_000L)
        }
    }
}
