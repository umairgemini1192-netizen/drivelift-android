package com.drivelift.app.feature.savelink

import java.net.URI
import java.util.Locale

/** What a pasted or shared link is, before any network call. */
enum class LinkKind {
    /** A picture file or a known picture host path. */
    IMAGE,

    /** A video file or a known video host path. */
    VIDEO,

    /** An http(s) link whose type is only known once the server answers. */
    UNKNOWN_MEDIA,

    /** A post on X. Saving X videos and GIFs needs the sign-in add-on, which is separate. */
    X_POST,

    /** An Instagram post, reel or video (or the app's share link to one). Public posts need no sign-in. */
    INSTAGRAM_POST,

    /** A Facebook post, reel, video or photo (or a share link to one). Public posts need no sign-in. */
    FACEBOOK_POST,

    /** Not an http or https link. */
    UNSUPPORTED,
}

enum class MediaKind { IMAGE, VIDEO }

/**
 * Pure rules for "Save to DriveLift": which links are saved, which address is fetched so the
 * LARGEST original quality is kept (there is no quality picker), and what the file is called.
 */
object SaveLinkModel {
    private val urlPattern = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private const val TRAILING = ".,;:!?)]}\u2019\u201d"
    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp", "avif")
    private val videoExtensions = setOf("mp4", "mov", "webm", "m4v", "mkv", "3gp")
    private val xHosts = setOf("x.com", "www.x.com", "twitter.com", "www.twitter.com", "mobile.twitter.com")
    const val MAX_NAME_LENGTH = 120

    /** Every distinct http(s) link in [text], in order, without trailing punctuation. */
    fun extractUrls(text: String?): List<String> {
        if (text.isNullOrBlank()) return emptyList()
        return urlPattern.findAll(text)
            .map { it.value.trimEnd { c -> c in TRAILING } }
            .filter { it.length > "https://x".length }
            .distinct()
            .toList()
    }

    private fun uriOrNull(url: String): URI? = runCatching { URI(url.trim()) }.getOrNull()

    private fun extensionOf(path: String): String? = extensionOfName(path.substringAfterLast('/').substringBefore(':'))

    private fun extensionOfName(name: String): String? {
        val dot = name.lastIndexOf('.')
        return if (dot in 1 until name.length - 1) name.substring(dot + 1).lowercase(Locale.ROOT) else null
    }

    fun classify(url: String): LinkKind {
        val uri = uriOrNull(url) ?: return LinkKind.UNSUPPORTED
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return LinkKind.UNSUPPORTED
        val host = uri.host?.lowercase(Locale.ROOT) ?: return LinkKind.UNSUPPORTED
        val path = uri.path.orEmpty()
        if (host in xHosts && path.contains("/status/")) return LinkKind.X_POST
        if (IgModel.isPostLink(url)) return LinkKind.INSTAGRAM_POST
        if (FbModel.isPostLink(url)) return LinkKind.FACEBOOK_POST
        if (host == "pbs.twimg.com" && path.startsWith("/media/")) return LinkKind.IMAGE
        if (host == "video.twimg.com") return LinkKind.VIDEO
        return when (extensionOf(path)) {
            in imageExtensions -> LinkKind.IMAGE
            in videoExtensions -> LinkKind.VIDEO
            else -> LinkKind.UNKNOWN_MEDIA
        }
    }

    /**
     * The address to fetch for the largest original picture. X serves a picture at the size in its
     * `name` parameter (or a `:large` suffix on old links); `orig` is the uploaded original.
     * Any other link is fetched exactly as given.
     */
    fun bestQualityUrl(url: String): String {
        val uri = uriOrNull(url) ?: return url
        val host = uri.host?.lowercase(Locale.ROOT) ?: return url
        if (host != "pbs.twimg.com" || !uri.path.orEmpty().startsWith("/media/")) return url
        val path = uri.path.orEmpty()
        val colon = path.substringAfterLast('/').indexOf(':')
        if (colon >= 0) {
            val base = path.substring(0, path.length - (path.substringAfterLast('/').length - colon))
            return rebuild(uri, base + ":orig", uri.rawQuery)
        }
        val params = uri.rawQuery.orEmpty().split('&').filter { it.isNotBlank() && !it.startsWith("name=") }
        return rebuild(uri, path, (params + "name=orig").joinToString("&"))
    }

    /** The best address first, then the link as given, so a refused `orig` still saves something. */
    fun candidates(url: String): List<String> = listOf(bestQualityUrl(url), url).distinct()

    private fun rebuild(uri: URI, path: String, query: String?): String =
        URI(uri.scheme, uri.rawAuthority, path, null, null).toString() + if (query.isNullOrEmpty()) "" else "?$query"

    fun mediaKindOf(mime: String?): MediaKind? {
        val type = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when {
            type.startsWith("image/") -> MediaKind.IMAGE
            type.startsWith("video/") -> MediaKind.VIDEO
            else -> null
        }
    }

    fun extensionFor(mime: String?): String? = when (mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/heic" -> "heic"
        "image/heif" -> "heif"
        "image/avif" -> "avif"
        "image/bmp" -> "bmp"
        "video/mp4" -> "mp4"
        "video/quicktime" -> "mov"
        "video/webm" -> "webm"
        "video/x-matroska" -> "mkv"
        "video/3gpp" -> "3gp"
        else -> null
    }

    /** A safe file name from the link and the type the server reported. */
    fun fileNameFor(url: String, mime: String?): String {
        val uri = uriOrNull(url)
        val rawLast = uri?.path.orEmpty().substringAfterLast('/')
        // Only X puts a size after a colon (".jpg:large"); on other hosts a colon is part of the name.
        val last = if (uri?.host?.lowercase(Locale.ROOT) == "pbs.twimg.com") rawLast.substringBefore(':') else rawLast
        var base = last.ifBlank { "download" }
        val formatParam = uri?.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("format=") }?.substringAfter('=')
        if (extensionOfName(base) == null) {
            val ext = formatParam?.takeIf { it.isNotBlank() } ?: extensionFor(mime)
            if (ext != null) base = "$base.$ext"
        }
        val cleaned = base.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").trim().trim('.')
        val name = cleaned.ifBlank { "download" }
        if (name.length <= MAX_NAME_LENGTH) return name
        val ext = extensionOfName(name)
        return if (ext != null) name.take(MAX_NAME_LENGTH - ext.length - 1) + "." + ext else name.take(MAX_NAME_LENGTH)
    }

    /** One short line for the list: the host and the file name. */
    fun displayHost(url: String): String = uriOrNull(url)?.host?.removePrefix("www.") ?: url
}
