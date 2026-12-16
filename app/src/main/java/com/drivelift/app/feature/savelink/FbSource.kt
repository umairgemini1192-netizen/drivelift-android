package com.drivelift.app.feature.savelink

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Reads one Facebook post's page and says which files it has. The page is asked for as a desktop
 * browser first (its page lists the HD video), then as a phone. Signed in, the two session cookies
 * go with each request, but only to [base] and to Facebook's own hosts: redirects are followed by
 * hand, at most five, and only to those hosts, so the session never reaches another site.
 * A dropped connection, a rate limit or a server error throws [IOException] and is retried.
 */
class FbSource(
    private val client: OkHttpClient,
    private val base: String,
    private val cookies: FbCookies?,
) {
    private val baseUrl: HttpUrl? = base.toHttpUrlOrNull()

    suspend fun resolve(link: String): FbResolution {
        val signedIn = cookies != null
        val codes = ArrayList<String>()
        var soft: FbError? = null
        var forbidden = false
        for ((label, agent) in AGENTS) {
            val outcome = attempt(label, agent, pageAddress(link) ?: return FbResolution.Failed(FbError.SITE_CHANGED, "link"))
            when (outcome) {
                is FbResolution.Found -> return outcome
                is FbResolution.Failed -> {
                    codes += outcome.code ?: label
                    if (outcome.error == FbError.BLOCKED) forbidden = true
                    else if (outcome.error != FbError.SITE_CHANGED && (soft == null || rank(outcome.error) > rank(soft))) soft = outcome.error
                }
            }
        }
        val joined = codes.joinToString(", ")
        return when {
            soft != null -> FbResolution.Failed(soft, joined)
            forbidden -> FbResolution.Failed(FbError.BLOCKED, joined)
            signedIn -> FbResolution.Failed(FbError.SITE_CHANGED, joined)
            else -> FbResolution.Failed(FbError.NEEDS_SIGN_IN, joined)
        }
    }

    private fun rank(error: FbError): Int = when (error) {
        FbError.SESSION_EXPIRED -> 4
        FbError.NOT_AVAILABLE -> 3
        FbError.NEEDS_SIGN_IN -> 2
        FbError.NO_MEDIA -> 1
        else -> 0
    }

    /** The post's address on [base]; an fb.watch short link is asked for where it is. */
    private fun pageAddress(link: String): HttpUrl? {
        val given = link.trim().toHttpUrlOrNull() ?: return null
        if (given.host.lowercase() in setOf("fb.watch", "www.fb.watch")) return given
        val root = baseUrl ?: return null
        return root.newBuilder().encodedPath(given.encodedPath).encodedQuery(given.encodedQuery).build()
    }

    /** Whether the session may go to this host: [base]'s own, or Facebook's. */
    private fun mayCarrySession(url: HttpUrl): Boolean {
        val host = url.host.lowercase()
        return host == baseUrl?.host?.lowercase() || host == "facebook.com" || host.endsWith(".facebook.com")
    }

    private fun mayFollow(url: HttpUrl): Boolean = mayCarrySession(url) || url.host.lowercase() in setOf("fb.watch", "www.fb.watch")

    private fun attempt(label: String, agent: String, start: HttpUrl): FbResolution {
        val noRedirects = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        val signedIn = cookies != null
        val loginError = if (signedIn) FbError.SESSION_EXPIRED else FbError.NEEDS_SIGN_IN
        var address = start
        repeat(MAX_REDIRECTS + 1) {
            val request = builder(address, agent).build()
            val next: HttpUrl? = noRedirects.newCall(request).execute().use { response ->
                val status = response.code
                when {
                    status == 429 || status >= 500 -> throw IOException("Facebook answered $status.")
                    status in 300..399 -> {
                        val location = response.header("Location")?.let { address.resolve(it) }
                            ?: return FbResolution.Failed(FbError.SITE_CHANGED, "$label $status")
                        if (FbModel.isLoginAddress(location.toString())) return FbResolution.Failed(loginError, "$label login")
                        if (!mayFollow(location)) return FbResolution.Failed(FbError.SITE_CHANGED, "$label off-site")
                        location
                    }
                    status == 401 || status == 403 -> return FbResolution.Failed(FbError.BLOCKED, "$label $status")
                    status == 404 || status == 410 -> return FbResolution.Failed(if (signedIn) FbError.NOT_AVAILABLE else FbError.NEEDS_SIGN_IN, "$label $status")
                    !response.isSuccessful -> return FbResolution.Failed(FbError.SITE_CHANGED, "$label $status")
                    else -> {
                        val html = response.body?.string() ?: throw IOException("Facebook sent nothing.")
                        val parsed = FbModel.parsePage(html, signedIn, videoIdOf(address) ?: videoIdOf(start), photoIdOf(address) ?: photoIdOf(start))
                        return when (parsed) {
                            is FbResolution.Found -> parsed
                            is FbResolution.Failed -> FbResolution.Failed(parsed.error, "$label ${parsed.code ?: parsed.error.name.lowercase()}")
                        }
                    }
                }
            }
            address = next ?: return FbResolution.Failed(FbError.SITE_CHANGED, "$label redirect")
        }
        return FbResolution.Failed(FbError.SITE_CHANGED, "$label redirects")
    }

    /** The reel or video id in an address's path, whichever host it is on. */
    private fun videoIdOf(url: HttpUrl): String? {
        val query = url.encodedQuery?.let { "?$it" }.orEmpty()
        return FbModel.videoId("https://www.facebook.com${url.encodedPath}$query")
    }

    private fun photoIdOf(url: HttpUrl): String? {
        val query = url.encodedQuery?.let { "?$it" }.orEmpty()
        return FbModel.photoId("https://www.facebook.com${url.encodedPath}$query")
    }

    private fun builder(url: HttpUrl, agent: String): Request.Builder {
        val b = Request.Builder()
            .url(url)
            .header("User-Agent", agent)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Dest", "document")
        val session = cookies
        if (session != null && mayCarrySession(url)) {
            b.header("Cookie", FbSessionStore.cookiePairs(session).joinToString("; ") { "${it.first}=${it.second}" })
        }
        return b
    }

    companion object {
        private const val MAX_REDIRECTS = 5

        /** What a desktop Chrome sends: Facebook's desktop page lists the HD video. */
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

        private val AGENTS = listOf("desktop" to DESKTOP_USER_AGENT, "phone" to XApiSource.WEB_USER_AGENT)
    }
}
