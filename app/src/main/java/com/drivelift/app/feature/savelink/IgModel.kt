package com.drivelift.app.feature.savelink

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.math.BigInteger
import java.net.URI
import java.util.Locale

/** One picture or video in an Instagram post, at the largest size Instagram lists. */
data class IgMedia(
    val url: String,
    val kind: MediaKind,
    val width: Int = 0,
    val height: Int = 0,
)

/** Why an Instagram post could not be turned into files, in plain words. */
enum class IgError(val text: String) {
    NOT_AVAILABLE("This Instagram post is deleted, or its account is private and you do not follow it."),
    NEEDS_SIGN_IN("This Instagram post needs a sign-in. Sign in to Instagram in DriveLift to save posts from private accounts you follow."),
    SESSION_EXPIRED("Your Instagram sign-in expired, sign in again."),
    BLOCKED("Instagram is blocking requests right now, try later."),
    SITE_CHANGED("Instagram changed its site, so DriveLift could not read this post. Nothing was saved."),
    NO_MEDIA("This Instagram post has no picture or video."),
}

sealed interface IgResolution {
    data class Found(val media: List<IgMedia>) : IgResolution

    /** [code] is a short, secret-free note on what Instagram answered, shown after the message. */
    data class Failed(val error: IgError, val code: String? = null) : IgResolution {
        val message: String get() = IgModel.message(error, code)
    }
}

/**
 * Pure rules for Instagram posts, reels and videos (owner request, 12 December 2026): the post's
 * short code, its numeric media id, and the files in Instagram's replies. Pictures are taken at
 * the largest size listed, every picture of a carousel is kept, and videos are the progressive
 * mp4 Instagram plays, which carries the sound.
 */
object IgModel {
    private val hosts = setOf("instagram.com", "www.instagram.com", "m.instagram.com", "instagr.am", "www.instagr.am")
    private val codePattern = Regex("""^/(?:[A-Za-z0-9_.]{1,30}/)?(?:p|reel|reels|tv)/([A-Za-z0-9_-]{5,64})(?:/|$)""")
    private val sharePattern = Regex("""^/share/(?:p/|reel/|reels/|tv/)?[A-Za-z0-9_-]{4,64}/?$""")
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    /** The longest short code that maps to a media id; private posts add more characters after it. */
    private const val ID_CHARS = 11

    private fun uri(url: String): URI? = runCatching { URI(url.trim()) }.getOrNull()

    fun isInstagramHost(host: String?): Boolean = host?.lowercase(Locale.ROOT) in hosts

    /** The short code in a post, reel or video link (`/p/CODE/`, `/reel/CODE/`, `/user/p/CODE/`), or null. */
    fun shortcode(url: String): String? {
        val u = uri(url) ?: return null
        if (!isInstagramHost(u.host)) return null
        return codePattern.find(u.path.orEmpty())?.groupValues?.get(1)
    }

    /** A `/share/...` link from the Instagram app, which only says its post once Instagram redirects it. */
    fun isShareLink(url: String): Boolean {
        val u = uri(url) ?: return false
        return isInstagramHost(u.host) && sharePattern.matches(u.path.orEmpty())
    }

    /** Whether a link is an Instagram post, reel, video or share link that DriveLift reads. */
    fun isPostLink(url: String): Boolean = shortcode(url) != null || isShareLink(url)

    /** The one address every link to one post is stored under, so /p/ and /reel/ links of one post match. */
    fun canonical(code: String): String = "https://www.instagram.com/p/$code/"

    /** The numeric media id behind a short code (Instagram's base64 alphabet), or null. */
    fun mediaId(code: String): String? {
        val head = code.take(ID_CHARS)
        if (head.isEmpty()) return null
        var id = BigInteger.ZERO
        val base = BigInteger.valueOf(64)
        for (c in head) {
            val digit = ALPHABET.indexOf(c)
            if (digit < 0) return null
            id = id.multiply(base).add(BigInteger.valueOf(digit.toLong()))
        }
        return id.toString()
    }

    fun message(error: IgError, code: String?): String =
        if (code.isNullOrBlank()) error.text else "${error.text} (code $code)"

    /** Whether a saved failure message asks the user to sign in to Instagram. */
    fun asksForSignIn(message: String?): Boolean =
        message != null && (message.startsWith(IgError.NEEDS_SIGN_IN.text) || message.startsWith(IgError.SESSION_EXPIRED.text))

    /** Instagram's "log in first" reply (`{"message":"login_required"}` or `"require_login":true`). */
    fun asksToLogIn(body: String?): Boolean {
        if (body.isNullOrBlank()) return false
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return false
        return root.optBoolean("require_login", false) ||
            root.optString("message").equals("login_required", ignoreCase = true) ||
            root.optString("message").equals("checkpoint_required", ignoreCase = true)
    }

    /**
     * Reads any of Instagram's post replies: the signed-in media info (`items`), the web GraphQL
     * post query (`data.xdt_shortcode_media`), or the older page reply (`graphql.shortcode_media`).
     * A reply that names no post says the post is not there for this visitor.
     */
    fun parse(body: String, signedIn: Boolean): IgResolution {
        val root = try {
            JSONObject(body)
        } catch (e: JSONException) {
            return IgResolution.Failed(IgError.SITE_CHANGED, notJsonCode(body))
        }
        if (asksToLogIn(body)) {
            return IgResolution.Failed(if (signedIn) IgError.SESSION_EXPIRED else IgError.NEEDS_SIGN_IN, "login")
        }
        root.optJSONArray("items")?.let { items ->
            val item = items.optJSONObject(0) ?: return IgResolution.Failed(notThere(signedIn), "items empty")
            return collectV1(item)
        }
        val data = root.optJSONObject("data")
        val graphql = root.optJSONObject("graphql")
        if (data == null && graphql == null) return IgResolution.Failed(IgError.SITE_CHANGED, shapeCode(root))
        val keys = listOf("xdt_shortcode_media", "shortcode_media")
        val node = keys.firstNotNullOfOrNull { data?.optJSONObject(it) }
            ?: keys.firstNotNullOfOrNull { graphql?.optJSONObject(it) }
            ?: return IgResolution.Failed(notThere(signedIn), "gql empty")
        return collectGraphql(node)
    }

    /**
     * "shape", followed by Instagram's own short reason when its reply carries one
     * (`{"message":"useragent mismatch","status":"fail"}` reads "shape useragent mismatch"), kept to
     * letters, digits, spaces and underscores and cut short so nothing else of the reply shows.
     */
    fun shapeCode(root: JSONObject): String {
        val raw = root.optString("message").ifBlank { root.optString("error_type") }
        val reason = raw.lowercase(Locale.ROOT)
            .filter { it in 'a'..'z' || it in '0'..'9' || it == ' ' || it == '_' }
            .trim().take(32).trim()
        return if (reason.isEmpty()) "shape" else "shape $reason"
    }

    /** A short, secret-free name for a reply that is not JSON: a web page, Instagram's log-in page, or other. */
    fun notJsonCode(body: String): String {
        val text = body.trimStart()
        if (!text.startsWith("<")) return "not json"
        val head = text.take(20_000)
        return if (head.contains("/accounts/login", ignoreCase = true) && !head.contains("\"shortcode\"")) "html login" else "html"
    }

    /** Signed out, a missing post may be private; signed in, it is gone or not followed. */
    private fun notThere(signedIn: Boolean): IgError = if (signedIn) IgError.NOT_AVAILABLE else IgError.NEEDS_SIGN_IN

    private fun collectV1(item: JSONObject): IgResolution {
        val children = item.optJSONArray("carousel_media")
        val nodes = if (children != null && children.length() > 0) {
            (0 until children.length()).mapNotNull { children.optJSONObject(it) }
        } else listOf(item)
        val found = nodes.mapNotNull { v1Node(it) }
        return if (found.isEmpty()) IgResolution.Failed(IgError.NO_MEDIA) else IgResolution.Found(found)
    }

    private fun v1Node(node: JSONObject): IgMedia? {
        largest(node.optJSONArray("video_versions"), "width", "height", "url")?.let { (url, w, h) ->
            return IgMedia(url, MediaKind.VIDEO, w, h)
        }
        val candidates = node.optJSONObject("image_versions2")?.optJSONArray("candidates")
        return largest(candidates, "width", "height", "url")?.let { (url, w, h) -> IgMedia(url, MediaKind.IMAGE, w, h) }
    }

    private fun collectGraphql(node: JSONObject): IgResolution {
        val edges = node.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges")
        val nodes = if (edges != null && edges.length() > 0) {
            (0 until edges.length()).mapNotNull { edges.optJSONObject(it)?.optJSONObject("node") }
        } else listOf(node)
        val found = nodes.mapNotNull { graphqlNode(it) }
        return if (found.isEmpty()) IgResolution.Failed(IgError.NO_MEDIA) else IgResolution.Found(found)
    }

    private fun graphqlNode(node: JSONObject): IgMedia? {
        val dims = node.optJSONObject("dimensions")
        val w = dims?.optInt("width", 0) ?: 0
        val h = dims?.optInt("height", 0) ?: 0
        if (node.optBoolean("is_video", false)) {
            val video = node.optString("video_url").takeIf { it.startsWith("http", ignoreCase = true) }
            if (video != null) return IgMedia(video, MediaKind.VIDEO, w, h)
        }
        largest(node.optJSONArray("display_resources"), "config_width", "config_height", "src")?.let { (url, rw, rh) ->
            return IgMedia(url, MediaKind.IMAGE, rw, rh)
        }
        val display = node.optString("display_url").takeIf { it.startsWith("http", ignoreCase = true) } ?: return null
        return IgMedia(display, MediaKind.IMAGE, w, h)
    }

    /** The entry with the most pixels (ties: the first), as address, width and height. */
    private fun largest(list: JSONArray?, wKey: String, hKey: String, urlKey: String): Triple<String, Int, Int>? {
        if (list == null) return null
        var best: Triple<String, Int, Int>? = null
        var bestPixels = -1L
        for (i in 0 until list.length()) {
            val entry = list.optJSONObject(i) ?: continue
            val url = entry.optString(urlKey).takeIf { it.startsWith("http", ignoreCase = true) } ?: continue
            val w = entry.optInt(wKey, 0)
            val h = entry.optInt(hKey, 0)
            val pixels = w.toLong() * h.toLong()
            if (pixels > bestPixels) {
                best = Triple(url, w, h)
                bestPixels = pixels
            }
        }
        return best
    }
}
