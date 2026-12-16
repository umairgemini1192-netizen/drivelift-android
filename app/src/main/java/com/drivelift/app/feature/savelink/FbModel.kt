package com.drivelift.app.feature.savelink

import java.net.URI
import java.util.Locale

/** One picture or video in a Facebook post, at the largest size the page lists. */
data class FbMedia(
    val url: String,
    val kind: MediaKind,
    val width: Int = 0,
    val height: Int = 0,
)

/** Why a Facebook post could not be turned into files, in plain words. */
enum class FbError(val text: String) {
    NOT_AVAILABLE("This Facebook post is deleted, or it is shared only with people you are not connected to."),
    NEEDS_SIGN_IN("This Facebook post needs a sign-in. Sign in to Facebook in DriveLift to save posts that are not public."),
    SESSION_EXPIRED("Your Facebook sign-in expired, sign in again."),
    BLOCKED("Facebook is blocking requests right now, try later."),
    SITE_CHANGED("Facebook changed its site, so DriveLift could not read this post. Nothing was saved."),
    NO_MEDIA("This Facebook post has no picture or video."),
}

sealed interface FbResolution {
    data class Found(val media: List<FbMedia>) : FbResolution

    /** [code] is a short, secret-free note on what Facebook answered, shown after the message. */
    data class Failed(val error: FbError, val code: String? = null) : FbResolution {
        val message: String get() = FbModel.message(error, code)
    }
}

/**
 * Pure rules for Facebook posts, reels, videos and photos (owner request, 13 December 2026): which
 * links are Facebook posts, the one address each is stored under, and the files on a post's page.
 * Videos are the progressive mp4 Facebook plays in a browser (`browser_native_*`, `playable_url*`),
 * which carries the sound, at HD when listed. Pictures are taken at the size the photo viewer shows.
 */
object FbModel {
    private val pageHosts = setOf(
        "facebook.com", "www.facebook.com", "m.facebook.com", "web.facebook.com", "mbasic.facebook.com",
        "touch.facebook.com", "mobile.facebook.com", "business.facebook.com",
    )
    private val shortHosts = setOf("fb.watch", "www.fb.watch")
    private val reelPattern = Regex("""^/reels?/(\d{5,25})(?:/|$)""")
    private val videoPattern = Regex("""^/(?:[^/]+/)?videos/(?:[^/]+/)?(\d{5,25})(?:/|$)""")
    private val sharePattern = Regex("""^/share/(?:r/|v/|p/)?[A-Za-z0-9_-]{4,64}/?$""")
    private val postPattern = Regex(
        """^/(?:[^/]+/posts/[^/]+|groups/[^/]+/(?:posts|permalink)/[^/]+|permalink\.php|story\.php|photo\.php|photo|watch|[^/]+/photos/.+)/?$""",
    )
    private val photoPathPattern = Regex("""^/[^/]+/photos/(?:[^/]+/)?(\d{5,25})/?$""")
    private val keptParams = listOf("v", "fbid", "story_fbid", "id", "set")

    private fun uri(url: String): URI? = runCatching { URI(url.trim()) }.getOrNull()

    private fun host(u: URI): String = u.host?.lowercase(Locale.ROOT).orEmpty()

    fun isFacebookHost(host: String?): Boolean {
        val h = host?.lowercase(Locale.ROOT) ?: return false
        return h in pageHosts || h in shortHosts || h.endsWith(".facebook.com")
    }

    private fun query(u: URI): Map<String, String> = u.rawQuery.orEmpty().split('&').mapNotNull { pair ->
        val i = pair.indexOf('=')
        if (i <= 0) null else pair.substring(0, i) to pair.substring(i + 1)
    }.toMap()

    /** A reel's or video's numeric id, from `/reel/ID`, `/videos/ID`, `/watch/?v=ID`; or null. */
    fun videoId(url: String): String? {
        val u = uri(url) ?: return null
        if (host(u) !in pageHosts) return null
        val path = u.path.orEmpty()
        reelPattern.find(path)?.let { return it.groupValues[1] }
        videoPattern.find(path)?.let { return it.groupValues[1] }
        if (path.trimEnd('/') == "/watch") return query(u)["v"]?.takeIf { it.all(Char::isDigit) && it.isNotEmpty() }
        return null
    }

    /** A photo's numeric id, from `/photo/?fbid=ID`, `/photo.php?fbid=ID` or `/NAME/photos/ALBUM/ID`; or null. */
    fun photoId(url: String): String? {
        val u = uri(url) ?: return null
        if (host(u) !in pageHosts) return null
        val path = u.path.orEmpty()
        if (path.trimEnd('/') in setOf("/photo", "/photo.php")) {
            return query(u)["fbid"]?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
        }
        return photoPathPattern.find(path)?.groupValues?.get(1)
    }

    /** A link that only says its post once Facebook redirects it (`fb.watch/...`, `/share/r/...`). */
    fun isShareLink(url: String): Boolean {
        val u = uri(url) ?: return false
        val h = host(u)
        if (h in shortHosts) return u.path.orEmpty().trim('/').isNotEmpty()
        return h in pageHosts && sharePattern.matches(u.path.orEmpty())
    }

    /** Whether a link is a Facebook post, reel, video, photo or share link that DriveLift reads. */
    fun isPostLink(url: String): Boolean {
        val u = uri(url) ?: return false
        val scheme = u.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return false
        if (isShareLink(url) || videoId(url) != null) return true
        if (host(u) !in pageHosts) return false
        val path = u.path.orEmpty()
        if (!postPattern.matches(path)) return false
        val q = query(u)
        return when (path.trimEnd('/')) {
            "/permalink.php", "/story.php" -> q["story_fbid"] != null
            "/photo.php", "/photo" -> q["fbid"] != null
            "/watch" -> q["v"] != null
            else -> true
        }
    }

    /**
     * The one address every link to one post is stored under: a reel or video by its id, anything
     * else on www.facebook.com with only the parameters that name the post. Share links are kept as given.
     */
    fun canonical(url: String): String {
        val u = uri(url) ?: return url
        if (isShareLink(url)) return url.trim()
        videoId(url)?.let { id ->
            return if (reelPattern.containsMatchIn(u.path.orEmpty())) "https://www.facebook.com/reel/$id/" else "https://www.facebook.com/watch/?v=$id"
        }
        val q = query(u)
        val kept = keptParams.mapNotNull { key -> q[key]?.let { "$key=$it" } }
        val path = u.rawPath.orEmpty().ifEmpty { "/" }
        return "https://www.facebook.com$path" + if (kept.isEmpty()) "" else "?" + kept.joinToString("&")
    }

    /** The name a new row shows before the post is read. */
    fun displayName(url: String): String {
        val u = uri(url)
        val path = u?.path.orEmpty()
        val id = videoId(url)
        return when {
            id != null && reelPattern.containsMatchIn(path) -> "Facebook reel $id"
            id != null -> "Facebook video $id"
            path.contains("photo") -> "Facebook photo"
            else -> "Facebook post"
        }
    }

    fun message(error: FbError, code: String?): String =
        if (code.isNullOrBlank()) error.text else "${error.text} (code $code)"

    /** Whether a saved failure message asks the user to sign in to Facebook. */
    fun asksForSignIn(message: String?): Boolean =
        message != null && (message.startsWith(FbError.NEEDS_SIGN_IN.text) || message.startsWith(FbError.SESSION_EXPIRED.text))

    /** Whether an address is Facebook's log-in or security check page. */
    fun isLoginAddress(url: String?): Boolean {
        val path = uri(url.orEmpty())?.path.orEmpty()
        return path.startsWith("/login") || path.startsWith("/checkpoint") || path.startsWith("/two_step_verification")
    }

    private val hdKeys = listOf("browser_native_hd_url", "playable_url_quality_hd", "hd_src_no_ratelimit", "hd_src")
    private val sdKeys = listOf("browser_native_sd_url", "playable_url", "sd_src_no_ratelimit", "sd_src")
    private val imageKeys = listOf("viewer_image", "photo_image")
    private const val JSON_STRING = """"((?:[^"\\]|\\.)*)""""
    private val metaPattern = Regex("""<meta\s+[^>]*>""", RegexOption.IGNORE_CASE)
    private const val MIN_PICTURE_SIDE = 200
    private const val MAX_PICTURES = 30
    private const val PROGRESSIVE_LOOKAHEAD = 600
    private const val OBJECT_REACH = 200_000
    private const val TYPENAME_REACH = 40
    private const val VIDEO_TYPE = "\"__typename\":\"Video\""

    /**
     * Reads a post's page. A video is returned alone (the one named by [videoId] when the page holds
     * several, as a reel page does), else every large picture of the post. A page that only shows
     * Facebook's log-in form asks for a sign-in.
     */
    fun parsePage(html: String, signedIn: Boolean, videoId: String? = null, photoId: String? = null): FbResolution {
        video(html, videoId)?.let { return FbResolution.Found(listOf(it)) }
        val pictures = pictures(html, photoId)
        if (pictures.isNotEmpty()) return FbResolution.Found(pictures)
        val loginError = if (signedIn) FbError.SESSION_EXPIRED else FbError.NEEDS_SIGN_IN
        if (showsLoginForm(html)) return FbResolution.Failed(loginError, "login form")
        if (saysNotAvailable(html)) {
            return FbResolution.Failed(if (signedIn) FbError.NOT_AVAILABLE else FbError.NEEDS_SIGN_IN, "not available")
        }
        return if (signedIn) FbResolution.Failed(FbError.SITE_CHANGED, "no media") else FbResolution.Failed(FbError.NEEDS_SIGN_IN, "no media")
    }

    fun showsLoginForm(html: String): Boolean =
        html.contains("id=\"login_form\"") || html.contains("\"login_form\"") || html.contains("id=\"loginform\"")

    private fun saysNotAvailable(html: String): Boolean =
        html.contains("content isn't available", ignoreCase = true) || html.contains("content isn\\u2019t available", ignoreCase = true) ||
            html.contains("content isn’t available", ignoreCase = true) || html.contains("Page Not Found", ignoreCase = false)

    private data class Hit(val url: String, val at: Int)

    private fun hits(html: String, keys: List<String>): List<Hit> = keys.flatMap { key ->
        Regex("\"" + Regex.escape(key) + "\":" + JSON_STRING).findAll(html).mapNotNull { m ->
            val url = decodeJson(m.groupValues[1])
            if (url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)) Hit(url, m.range.first) else null
        }.toList()
    }

    /** The post's video in one piece of page text, or null. See [parsePage] for which one is taken. */
    fun videoIn(html: String, videoId: String?): FbMedia? = video(html, videoId)

    /** Like [videoIn], but only the HD file; null when the text lists no HD file. */
    fun hdVideoIn(html: String, videoId: String?): FbMedia? = video(html, videoId, hdOnly = true)

    /** The post's large pictures in one piece of page text (the Open Graph picture last), or none. */
    fun picturesIn(html: String, photoId: String? = null): List<FbMedia> = pictures(html, photoId)

    private fun video(html: String, videoId: String?, hdOnly: Boolean = false): FbMedia? {
        val anchors: List<Int> = if (videoId == null) emptyList() else {
            Regex("\"(?:id|video_id|videoId)\":\"" + Regex.escape(videoId) + "\"").findAll(html).map { it.range.first }.toList()
        }
        // Where other videos are named in the same text, a file belongs to the video whose id comes
        // last before it (or, with none before it, first after it); only the requested video's files
        // are taken (Codex review: another video's HD file must not win over this video's SD file).
        val others: List<Int> = if (videoId == null) emptyList() else otherVideoAnchors(html, videoId)
        val owners = (anchors.map { it to true } + others.map { it to false }).sortedBy { it.first }
        fun owned(hit: Hit): Int? {
            val before = owners.lastOrNull { it.first <= hit.at }
            val owner = before ?: owners.firstOrNull { it.first > hit.at } ?: return null
            return if (owner.second) kotlin.math.abs(hit.at - owner.first) else null
        }
        // A video's files follow its id in Facebook's page data, so the nearest owned file wins.
        fun pick(list: List<Hit>): Hit? {
            if (list.isEmpty()) return null
            if (anchors.isEmpty()) return list.minByOrNull { it.at }
            return list.mapNotNull { hit -> owned(hit)?.let { hit to it } }.minByOrNull { it.second }?.first
        }
        val progressive = progressiveHits(html)
        if (hdOnly) {
            val hd = pick(hits(html, hdKeys)) ?: pick(progressive.filter { it.second }.map { it.first })
            return hd?.let { FbMedia(it.url, MediaKind.VIDEO) }
        }
        val chosen = pick(hits(html, hdKeys)) ?: pick(progressive.filter { it.second }.map { it.first })
            ?: pick(hits(html, sdKeys)) ?: pick(progressive.map { it.first })
        if (chosen != null) return FbMedia(chosen.url, MediaKind.VIDEO)
        val og = meta(html, "og:video:secure_url") ?: meta(html, "og:video:url") ?: meta(html, "og:video")
        return og?.let { FbMedia(it, MediaKind.VIDEO) }
    }

    /**
     * Where other videos' data starts in [html]: their `video_id` / `videoId`, and an `id` that is
     * such a video's or sits right beside `"__typename":"Video"`. An owner's or a page's `id` is not one.
     */
    private fun otherVideoAnchors(html: String, videoId: String): List<Int> {
        val videoKeyed = Regex("\"(?:video_id|videoId)\":\"(\\d{5,25})\"").findAll(html)
            .filter { it.groupValues[1] != videoId }.toList()
        val videoIds = videoKeyed.map { it.groupValues[1] }.toSet()
        val typed = Regex("\"id\":\"(\\d{5,25})\"").findAll(html).filter { m ->
            val id = m.groupValues[1]
            if (id == videoId) return@filter false
            if (id in videoIds) return@filter true
            // Only the object's own type: `"__typename":"Video"` right before or right after the id.
            val before = html.substring(maxOf(0, m.range.first - TYPENAME_REACH), m.range.first).trimEnd().removeSuffix(",").trimEnd()
            val after = html.substring(m.range.last + 1, minOf(html.length, m.range.last + 1 + TYPENAME_REACH)).trimStart().removePrefix(",").trimStart()
            before.endsWith(VIDEO_TYPE) || after.startsWith(VIDEO_TYPE)
        }
        return (videoKeyed.map { it.range.first } + typed.map { it.range.first }).sorted()
    }

    /**
     * Facebook's newer video data (2025 on) lists files as `progressive_urls`, each
     * `{"progressive_url":"…","failure_reason":null,"metadata":{"quality":"HD"}}`, and leaves
     * `browser_native_hd_url` empty. Each hit says whether it is the HD file.
     */
    private fun progressiveHits(html: String): List<Pair<Hit, Boolean>> =
        Regex("\"progressive_url\":" + JSON_STRING).findAll(html).mapNotNull { m ->
            val url = decodeJson(m.groupValues[1])
            if (!url.startsWith("https://", ignoreCase = true)) return@mapNotNull null
            Hit(url, m.range.first) to (variantIsHd(html, m.range.first, m.range.last + 1) ?: lookaheadIsHd(html, m.range.last + 1))
        }.toList()

    /**
     * Whether the file object holding the `progressive_url` at [at] says HD, whatever order its
     * fields come in (Codex review). Null when that object can't be told apart from its neighbours.
     */
    private fun variantIsHd(html: String, at: Int, after: Int): Boolean? {
        val open = enclosingOpen(html, at) ?: return null
        val close = matchingClose(html, open) ?: return null
        val variant = html.substring(open, close + 1)
        if (Regex("\"progressive_url\":").findAll(variant).count() != 1 || after > close) return null
        return variant.contains("\"quality\":\"HD\"")
    }

    /** The older guess: the quality written after the URL, before the next file's URL. */
    private fun lookaheadIsHd(html: String, after: Int): Boolean {
        val tail = html.substring(after, minOf(html.length, after + PROGRESSIVE_LOOKAHEAD))
        return tail.substringBefore("\"progressive_url\"").contains("\"quality\":\"HD\"")
    }

    private fun pictures(html: String, photoId: String? = null): List<FbMedia> {
        val found = LinkedHashMap<String, FbMedia>()
        // A photo link the page names takes only pictures held by that photo's own object (Codex review).
        val named = photoId != null && html.contains("\"id\":\"$photoId\"")
        for (key in imageKeys) {
            Regex("\"" + key + "\":\\{([^{}]*)\\}").findAll(html).forEach { m ->
                if (named && !ownedBy(html, m.range.first, photoId!!)) return@forEach
                val body = m.groupValues[1]
                val url = Regex("\"uri\":$JSON_STRING").find(body)?.groupValues?.get(1)?.let { decodeJson(it) } ?: return@forEach
                if (!url.startsWith("http", ignoreCase = true)) return@forEach
                val w = Regex("\"width\":(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val h = Regex("\"height\":(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                if (w in 1 until MIN_PICTURE_SIDE && h in 1 until MIN_PICTURE_SIDE) return@forEach
                val sameFile = url.substringBefore('?')
                val known = found[sameFile]
                if (known == null || w.toLong() * h > known.width.toLong() * known.height) found[sameFile] = FbMedia(url, MediaKind.IMAGE, w, h)
            }
            if (found.isNotEmpty()) break
        }
        if (found.isEmpty()) photoImages(html, photoId).forEach { found.putIfAbsent(it.url.substringBefore('?'), it) }
        if (found.isEmpty()) {
            meta(html, "og:image")?.let { found[it.substringBefore('?')] = FbMedia(it, MediaKind.IMAGE) }
        }
        return found.values.take(MAX_PICTURES)
    }

    /**
     * A signed-in post page names its photos as `{"__typename":"Photo",…,"image":{"uri":…}}` and has
     * no Open Graph tags, so each Photo object's own picture is taken, if large enough. Such a page
     * also names photos of other posts, so for a photo link ([photoId]) only that photo is taken when
     * the page names it. The id and the picture are read from the same Photo object, whatever order
     * its fields come in (Codex review).
     */
    private fun photoImages(html: String, photoId: String?): List<FbMedia> {
        val out = ArrayList<FbMedia>()
        val named = photoId != null && html.contains("\"id\":\"$photoId\"")
        Regex("\"__typename\":\"Photo\"").findAll(html).forEach { typed ->
            val open = enclosingOpen(html, typed.range.first) ?: return@forEach
            val close = matchingClose(html, open) ?: return@forEach
            if (named) {
                val id = topLevelValue(html, open, close, "id") ?: return@forEach
                if (stringValue(html, id) != photoId) return@forEach
            }
            val imageAt = (listOf("image") + imageKeys).firstNotNullOfOrNull { topLevelValue(html, open, close, it) } ?: return@forEach
            if (html[imageAt] != '{') return@forEach
            val imageEnd = matchingClose(html, imageAt) ?: return@forEach
            val body = html.substring(imageAt + 1, imageEnd)
            val url = Regex("\"uri\":$JSON_STRING").find(body)?.groupValues?.get(1)?.let { decodeJson(it) } ?: return@forEach
            if (!url.startsWith("http", ignoreCase = true)) return@forEach
            val w = Regex("\"width\":(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val h = Regex("\"height\":(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            if (w in 1 until MIN_PICTURE_SIDE && h in 1 until MIN_PICTURE_SIDE) return@forEach
            // The same picture named twice keeps its largest size.
            val at = out.indexOfFirst { it.url.substringBefore('?') == url.substringBefore('?') }
            if (at < 0) out += FbMedia(url, MediaKind.IMAGE, w, h)
            else if (w.toLong() * h > out[at].width.toLong() * out[at].height) out[at] = FbMedia(url, MediaKind.IMAGE, w, h)
        }
        return out
    }

    /** Whether the object holding the key at [at] has [id] as its own id. */
    private fun ownedBy(html: String, at: Int, id: String): Boolean {
        val open = enclosingOpen(html, at) ?: return false
        val close = matchingClose(html, open) ?: return false
        val value = topLevelValue(html, open, close, "id") ?: return false
        return stringValue(html, value) == id
    }

    /** Whether the quote at [i] is escaped by an odd run of backslashes before it. */
    private fun escaped(text: String, i: Int): Boolean {
        var n = 0
        var j = i - 1
        while (j >= 0 && text[j] == '\\') { n++; j-- }
        return n % 2 == 1
    }

    /** The `{` of the JSON object holding [at], which stands outside any string. */
    private fun enclosingOpen(text: String, at: Int): Int? {
        var depth = 0
        var inString = false
        var i = at - 1
        val stop = maxOf(0, at - OBJECT_REACH)
        while (i >= stop) {
            val c = text[i]
            if (c == '"' && !escaped(text, i)) inString = !inString
            else if (!inString) {
                if (c == '}' || c == ']') depth++
                else if (c == '{' || c == '[') {
                    if (depth == 0) return if (c == '{') i else null
                    depth--
                }
            }
            i--
        }
        return null
    }

    /** The `}` that closes the object opened at [open]. */
    private fun matchingClose(text: String, open: Int): Int? {
        var depth = 0
        var inString = false
        val stop = minOf(text.length, open + OBJECT_REACH)
        var i = open
        while (i < stop) {
            val c = text[i]
            if (inString) {
                if (c == '\\') i++ else if (c == '"') inString = false
            } else when (c) {
                '"' -> inString = true
                '{', '[' -> depth++
                '}', ']' -> { depth--; if (depth == 0) return if (c == '}') i else null }
            }
            i++
        }
        return null
    }

    /** Where the value of the object's own [key] starts, not a key of an object inside it. */
    private fun topLevelValue(text: String, open: Int, close: Int, key: String): Int? {
        val name = "\"$key\":"
        var depth = 0
        var inString = false
        var i = open + 1
        while (i < close) {
            val c = text[i]
            if (inString) {
                if (c == '\\') i++ else if (c == '"') inString = false
            } else when (c) {
                '"' -> {
                    if (depth == 0 && text.startsWith(name, i)) return (i + name.length).takeIf { it < close }
                    inString = true
                }
                '{', '[' -> depth++
                '}', ']' -> depth--
            }
            i++
        }
        return null
    }

    /** The JSON string that starts at [at], or null when the value there is not a string. */
    private fun stringValue(text: String, at: Int): String? {
        if (at >= text.length || text[at] != '"') return null
        val m = Regex(JSON_STRING).find(text, at)?.takeIf { it.range.first == at } ?: return null
        return decodeJson(m.groupValues[1])
    }

    /** The content of a `<meta property="NAME">` (or `name=`) tag, with HTML entities decoded. */
    fun meta(html: String, name: String): String? {
        for (tag in metaPattern.findAll(html)) {
            val t = tag.value
            val key = Regex("""(?:property|name)\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1) ?: continue
            if (!key.equals(name, ignoreCase = true)) continue
            val content = Regex("""content\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1) ?: continue
            val decoded = decodeHtml(content)
            if (decoded.startsWith("http", ignoreCase = true)) return decoded
        }
        return null
    }

    /** Undoes JSON string escapes (`\/`, `%`, `\\`, `\"`). */
    fun decodeJson(raw: String): String {
        val out = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c != '\\' || i == raw.lastIndex) {
                out.append(c)
                i++
                continue
            }
            when (val next = raw[i + 1]) {
                'u' -> {
                    val hex = raw.substring(i + 2, minOf(i + 6, raw.length))
                    val code = hex.takeIf { it.length == 4 }?.toIntOrNull(16)
                    if (code != null) {
                        out.append(code.toChar())
                        i += 6
                    } else {
                        out.append(next)
                        i += 2
                    }
                }
                'n' -> { out.append('\n'); i += 2 }
                't' -> { out.append('\t'); i += 2 }
                else -> { out.append(next); i += 2 }
            }
        }
        return out.toString()
    }

    fun decodeHtml(raw: String): String = raw
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#039;", "'")
        .replace("&#x27;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
}
