package com.drivelift.app.feature.savelink

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URI
import java.util.Locale

/** One picture or video file found in an X post, at the best quality X lists. */
data class XMedia(
    val url: String,
    val kind: MediaKind,
    /** An animated GIF (X serves it as a short mp4). */
    val isGif: Boolean = false,
    /** Bits per second of the chosen video variant; 0 for pictures. */
    val bitrate: Long = 0,
    /** Pixel size of the chosen variant, read from its address (`/1920x1080/`); 0 when X does not say. */
    val width: Int = 0,
    val height: Int = 0,
)

/** Why an X post could not be turned into files. Each says what happened in plain words. */
enum class XError(val text: String) {
    POST_NOT_AVAILABLE("This post is deleted or private."),
    NEEDS_SIGN_IN("Sign in to X to save this post."),
    SESSION_EXPIRED("Your X sign-in expired, sign in again."),
    NEEDS_AGE("This post is age-restricted. Confirm your age and allow sensitive content in your X account, then try again."),
    BLOCKED("X is blocking requests right now, try later."),
    SITE_CHANGED("X changed its site, so DriveLift could not read this post. Nothing was saved."),
    NO_MEDIA("This post has no picture or video."),
    ONLY_STREAMING("X only offered a streaming version of this video, which DriveLift cannot save yet."),
}

sealed interface XResolution {
    data class Found(val media: List<XMedia>) : XResolution
    /**
     * [code] is a short, secret-free note on what X answered (for example `gql 404, rest 403`).
     * It is shown after the message so a phone test says exactly what X returned.
     */
    data class Failed(val error: XError, val code: String? = null) : XResolution {
        val message: String get() = XModel.message(error, code)
    }
}

/** Pure rules for reading an X post: its id, and the files in X's replies (signed-in API or public embed). */
object XModel {
    private val idPattern = Regex("""/status(?:es)?/(\d{5,25})""")
    private val xHosts = setOf("x.com", "www.x.com", "twitter.com", "www.twitter.com", "mobile.twitter.com")

    /** The numeric post id in an X or Twitter post link, or null for any other address. */
    fun postId(url: String): String? {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        if (uri.host?.lowercase(Locale.ROOT) !in xHosts) return null
        return idPattern.find(uri.path.orEmpty())?.groupValues?.get(1)
    }

    /** The text shown on a failed row: the plain reason, then the diagnostic code when there is one. */
    fun message(error: XError, code: String?): String =
        if (code.isNullOrBlank()) error.text else "${error.text} (code $code)"

    /** Whether a saved failure message asks the user to sign in to X (with or without a code). */
    fun asksForSignIn(message: String?): Boolean =
        message != null && (message.startsWith(XError.NEEDS_SIGN_IN.text) || message.startsWith(XError.SESSION_EXPIRED.text))

    /** X's own error number from a failed reply (`{"errors":[{"code":32}]}`), or null. */
    fun errorCode(body: String?): Int? {
        if (body.isNullOrBlank()) return null
        return runCatching { JSONObject(body).optJSONArray("errors")?.optJSONObject(0)?.optInt("code", -1) }
            .getOrNull()?.takeIf { it >= 0 }
    }

    /**
     * Reads X's GraphQL post reply (`TweetResultByRestId`). The post may come wrapped as
     * `TweetWithVisibilityResults` (age-restricted and limited posts), or as a tombstone or
     * `TweetUnavailable` that says why it cannot be shown.
     */
    fun parseGraphql(body: String): XResolution {
        val root = try {
            JSONObject(body)
        } catch (e: JSONException) {
            return XResolution.Failed(XError.SITE_CHANGED)
        }
        val data = root.optJSONObject("data") ?: return XResolution.Failed(XError.SITE_CHANGED)
        val result = data.optJSONObject("tweetResult")?.optJSONObject("result")
            ?: return XResolution.Failed(XError.POST_NOT_AVAILABLE, "gql empty")
        return parseGraphqlResult(result, 0)
    }

    private fun parseGraphqlResult(result: JSONObject, depth: Int): XResolution {
        when (val type = result.optString("__typename")) {
            "TweetWithVisibilityResults" -> {
                val inner = result.optJSONObject("tweet") ?: return XResolution.Failed(XError.SITE_CHANGED, "gql visibility")
                return parseGraphqlResult(inner, depth)
            }
            "TweetTombstone" -> {
                val text = result.optJSONObject("tombstone")?.optJSONObject("text")?.optString("text").orEmpty().lowercase(Locale.ROOT)
                val needsSignIn = listOf("sign in", "log in", "age-restricted", "sensitive").any { text.contains(it) }
                return XResolution.Failed(if (needsSignIn) XError.NEEDS_SIGN_IN else XError.POST_NOT_AVAILABLE, "gql tombstone")
            }
            "TweetUnavailable" -> {
                val reason = result.optString("reason")
                val error = when {
                    reason.equals("NsfwLoggedOut", ignoreCase = true) -> XError.NEEDS_SIGN_IN
                    reason.contains("Nsfw", ignoreCase = true) -> XError.NEEDS_AGE
                    else -> XError.POST_NOT_AVAILABLE
                }
                return XResolution.Failed(error, "gql ${reason.ifBlank { "unavailable" }.take(40)}")
            }
            "Tweet" -> Unit
            else -> if (!result.has("legacy")) return XResolution.Failed(XError.SITE_CHANGED, "gql ${type.take(30)}")
        }
        val legacy = result.optJSONObject("legacy") ?: return XResolution.Failed(XError.SITE_CHANGED, "gql no legacy")
        val media = legacy.optJSONObject("extended_entities")?.optJSONArray("media")
            ?: legacy.optJSONObject("entities")?.optJSONArray("media")
        if (media != null) return collect(media)
        val shared = legacy.optJSONObject("retweeted_status_result")?.optJSONObject("result")
        if (shared != null && depth < 2) return parseGraphqlResult(shared, depth + 1)
        return XResolution.Failed(XError.NO_MEDIA)
    }

    /** The one address every X post link is stored under, so x.com and twitter.com links of one post match. */
    fun canonical(postId: String): String = "https://x.com/i/status/$postId"

    /** Reads the public embed reply for a post and returns the files to save, or why there are none. */
    fun parse(body: String): XResolution {
        val root = try {
            JSONObject(body)
        } catch (e: JSONException) {
            return XResolution.Failed(XError.SITE_CHANGED)
        }
        val type = root.optString("__typename")
        if (type == "TweetTombstone" || root.has("tombstone")) {
            val text = root.optJSONObject("tombstone")?.optJSONObject("text")?.optString("text").orEmpty().lowercase(Locale.ROOT)
            val needsSignIn = listOf("sign in", "log in", "age-restricted", "sensitive").any { text.contains(it) }
            return XResolution.Failed(if (needsSignIn) XError.NEEDS_SIGN_IN else XError.POST_NOT_AVAILABLE)
        }
        if (!root.has("id_str") && !root.has("mediaDetails") && !root.has("photos")) {
            return XResolution.Failed(XError.SITE_CHANGED)
        }
        val details = root.optJSONArray("mediaDetails")
        if (details != null) return collect(details)
        val photos = root.optJSONArray("photos") ?: return XResolution.Failed(XError.NO_MEDIA)
        val found = ArrayList<XMedia>()
        for (i in 0 until photos.length()) {
            photoUrl(photos.optJSONObject(i)?.optString("url").orEmpty())?.let { found += XMedia(it, MediaKind.IMAGE) }
        }
        return if (found.isEmpty()) XResolution.Failed(XError.NO_MEDIA) else XResolution.Found(found)
    }

    /**
     * Reads a post from X's signed-in web API (`statuses/show`). Its media sits under
     * `extended_entities`, with the same picture and video rules as [parse].
     */
    fun parseStatus(body: String): XResolution {
        val root = try {
            JSONObject(body)
        } catch (e: JSONException) {
            return XResolution.Failed(XError.SITE_CHANGED)
        }
        if (!root.has("id_str")) return XResolution.Failed(XError.SITE_CHANGED)
        val media = root.optJSONObject("extended_entities")?.optJSONArray("media")
            ?: root.optJSONObject("entities")?.optJSONArray("media")
            ?: return XResolution.Failed(XError.NO_MEDIA)
        return collect(media)
    }

    private fun collect(items: JSONArray): XResolution {
        val found = ArrayList<XMedia>()
        var streamingOnly = false
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            when (item.optString("type")) {
                "photo" -> photoUrl(item.optString("media_url_https"))?.let { found += XMedia(it, MediaKind.IMAGE) }
                "video", "animated_gif" -> {
                    val gif = item.optString("type") == "animated_gif"
                    val best = bestVideo(item.optJSONObject("video_info")?.optJSONArray("variants"))
                    if (best != null) found += XMedia(
                            best.first, MediaKind.VIDEO, isGif = gif, bitrate = best.second,
                            width = sizeInAddress(best.first)?.first ?: 0, height = sizeInAddress(best.first)?.second ?: 0,
                        )
                    else streamingOnly = true
                }
            }
        }
        return when {
            found.isNotEmpty() -> XResolution.Found(found)
            streamingOnly -> XResolution.Failed(XError.ONLY_STREAMING)
            else -> XResolution.Failed(XError.NO_MEDIA)
        }
    }

    private val sizePattern = Regex("""/(\d{2,5})x(\d{2,5})/""")

    /** The width and height X puts in a video address (`.../vid/avc1/1920x1080/x.mp4`), or null. */
    fun sizeInAddress(url: String): Pair<Int, Int>? {
        val m = sizePattern.find(url) ?: return null
        val w = m.groupValues[1].toIntOrNull() ?: return null
        val h = m.groupValues[2].toIntOrNull() ?: return null
        return if (w > 0 && h > 0) w to h else null
    }

    /** A picture address asked for at the original size. */
    private fun photoUrl(url: String): String? =
        url.takeIf { it.startsWith("http", ignoreCase = true) }?.let { SaveLinkModel.bestQualityUrl(it) }

    /**
     * The highest-bitrate mp4 among a video's variants, with its bitrate. The streaming playlist
     * ("application/x-mpegURL") has no bitrate and is never chosen. Null when there is no mp4.
     */
    fun bestVideo(variants: JSONArray?): Pair<String, Long>? {
        if (variants == null) return null
        var best: Pair<String, Long>? = null
        for (i in 0 until variants.length()) {
            val v = variants.optJSONObject(i) ?: continue
            if (!v.optString("content_type").equals("video/mp4", ignoreCase = true)) continue
            val url = v.optString("url").takeIf { it.startsWith("http", ignoreCase = true) } ?: continue
            val bitrate = v.optLong("bitrate", 0)
            if (best == null || bitrate > best.second) best = url to bitrate
        }
        return best
    }
}
