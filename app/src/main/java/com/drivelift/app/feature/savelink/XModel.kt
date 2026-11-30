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
)

/** Why an X post could not be turned into files. Each says what happened in plain words. */
enum class XError(val text: String) {
    POST_NOT_AVAILABLE("This post is deleted, hidden or from a protected account."),
    NEEDS_SIGN_IN("X only shows this post to signed-in users."),
    SESSION_EXPIRED("Your X sign-in has expired. Sign in to X again in Settings."),
    SITE_CHANGED("X changed its site, so DriveLift could not read this post. Nothing was saved."),
    NO_MEDIA("This post has no picture or video."),
    ONLY_STREAMING("X only offered a streaming version of this video, which DriveLift cannot save yet."),
}

sealed interface XResolution {
    data class Found(val media: List<XMedia>) : XResolution
    data class Failed(val error: XError) : XResolution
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
                    if (best != null) found += XMedia(best.first, MediaKind.VIDEO, isGif = gif, bitrate = best.second)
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
