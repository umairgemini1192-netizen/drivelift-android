package com.drivelift.app.feature.savelink

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Reads one Instagram post and says which files it has, the way Instagram's own web site does.
 *
 * Signed in, it asks the media info on Instagram's app host ([appBase], i.instagram.com) first,
 * then on the web host ([base], www.instagram.com), then the web post query with the session.
 * Every visitor then gets a fresh visitor token from Instagram (the anonymous `csrftoken` cookie
 * Instagram's web site sets before its first query) and asks the same post query with it, and
 * last the older page reply. Owner's phone test of preview.72 (13 December 2026): the old order
 * sent the web query with a made-up token and no cookie (403), and read the media info on the
 * web host with a phone browser's name (a web page, not JSON), so a public reel that other
 * downloaders save failed. The session cookies go only to [appBase] and [base], both
 * Instagram's own hosts, and no request follows a redirect, so they never reach another host.
 * A dropped connection, a rate limit or a server error throws [IOException] and is retried.
 */
class IgSource(
    private val client: OkHttpClient,
    private val base: String,
    private val cookies: IgCookies?,
    private val appBase: String = base,
) {
    private sealed interface Step {
        data class Done(val result: IgResolution) : Step
        data class Next(val code: String, val soft: IgError? = null, val forbidden: Boolean = false) : Step
    }

    /** Cookies and the matching token one query is sent with. */
    private data class Pass(val cookieHeader: String, val csrfToken: String)

    private val noRedirects: OkHttpClient by lazy {
        client.newBuilder().followRedirects(false).followSslRedirects(false).build()
    }

    suspend fun resolve(code: String): IgResolution {
        val signedIn = cookies != null
        val pk = IgModel.mediaId(code)
        val codes = ArrayList<String>()
        var soft: IgError? = null
        var forbidden = false

        fun tryRoute(label: String, withSession: Boolean, request: () -> Request): IgResolution? {
            when (val step = attempt(label, request(), withSession)) {
                is Step.Done -> return step.result
                is Step.Next -> {
                    codes += step.code
                    // Signed in, a visitor route turned away only says the visitor needs a sign-in.
                    val counted = if (signedIn && !withSession && step.soft == IgError.NEEDS_SIGN_IN) null else step.soft
                    if (counted != null && (soft == null || rank(counted) > rank(soft!!))) soft = counted
                    if (step.forbidden) forbidden = true
                }
            }
            return null
        }

        if (cookies != null) {
            val pass = Pass(sessionCookieHeader(cookies), cookies.csrfToken)
            if (pk != null) {
                tryRoute("info", true) { apiRequest("$appBase/api/v1/media/$pk/info/", pass).build() }?.let { return it }
                if (appBase != base) {
                    tryRoute("web info", true) { apiRequest("$base/api/v1/media/$pk/info/", pass).build() }?.let { return it }
                }
            }
            DOC_IDS.forEach { doc -> tryRoute("gql", true) { graphqlRequest(doc, code, pass) }?.let { return it } }
        }

        val visitor = visitorPass(pk, code)
        DOC_IDS.forEach { doc -> tryRoute("open gql", false) { graphqlRequest(doc, code, visitor) }?.let { return it } }
        tryRoute("open", false) { apiRequest(pageUrl(code), null).build() }?.let { return it }

        val joined = codes.joinToString(", ")
        return when {
            soft != null -> IgResolution.Failed(soft!!, joined)
            forbidden -> IgResolution.Failed(IgError.BLOCKED, joined)
            else -> IgResolution.Failed(IgError.SITE_CHANGED, joined)
        }
    }

    /** Which soft answer wins when every route failed: an expired sign-in says the most. */
    private fun rank(error: IgError): Int = when (error) {
        IgError.SESSION_EXPIRED -> 4
        IgError.NOT_AVAILABLE -> 3
        IgError.NEEDS_SIGN_IN -> 2
        IgError.NO_MEDIA -> 1
        else -> 0
    }

    private fun attempt(label: String, request: Request, withSession: Boolean): Step {
        return noRedirects.newCall(request).execute().use { response ->
            val status = response.code
            val loginError = if (withSession) IgError.SESSION_EXPIRED else IgError.NEEDS_SIGN_IN
            when {
                status == 429 || status >= 500 -> throw IOException("Instagram answered $status.")
                // Instagram sends a visitor it will not serve to its log-in page.
                status in 300..399 -> {
                    val location = response.header("Location").orEmpty()
                    val toLogin = location.contains("/accounts/login") || location.contains("/challenge")
                    Step.Next("$label $status", soft = if (toLogin) loginError else null)
                }
                status == 401 || status == 403 || status == 400 || status == 404 -> {
                    val body = runCatching { response.body?.string() }.getOrNull()
                    when {
                        IgModel.asksToLogIn(body) -> Step.Next("$label $status login", soft = loginError)
                        status == 404 -> Step.Next("$label 404", soft = if (withSession) IgError.NOT_AVAILABLE else IgError.NEEDS_SIGN_IN)
                        else -> Step.Next("$label $status", forbidden = status == 403)
                    }
                }
                !response.isSuccessful -> Step.Next("$label $status")
                else -> {
                    val body = response.body?.string() ?: throw IOException("Instagram sent nothing.")
                    when (val parsed = IgModel.parse(body, withSession)) {
                        is IgResolution.Found -> Step.Done(parsed)
                        is IgResolution.Failed ->
                            if (parsed.error == IgError.SITE_CHANGED) Step.Next("$label ${parsed.code ?: "shape"}")
                            else Step.Next("$label ${parsed.code ?: parsed.error.name.lowercase()}", soft = parsed.error)
                    }
                }
            }
        }
    }

    /**
     * The visitor cookies Instagram's web site starts with, above all `csrftoken`, read from what
     * Instagram sets on its own content-check call (and, failing that, on the post page). Nothing
     * of the user's goes with these calls. When both calls answer normally and Instagram sets no
     * token, a fresh random one is sent as both cookie and header, which is what its web site's
     * check compares. When no token came because a call dropped, was rate limited (429) or hit a
     * server error (5xx), an [IOException] is thrown so the save is retried later, not failed for
     * good (Codex review of PR #151).
     */
    private fun visitorPass(pk: String?, code: String): Pass {
        val found = LinkedHashMap<String, String>()
        val tries = buildList {
            if (pk != null) add("$appBase/api/v1/web/get_ruling_for_content/?content_type=MEDIA&target_id=$pk")
            add("$base/p/$code/")
        }
        var transient: IOException? = null
        for (url in tries) {
            try {
                noRedirects.newCall(apiRequest(url, null).build()).execute().use { response ->
                    response.headers("Set-Cookie").forEach { line ->
                        visitorCookie(line)?.let { (name, value) -> found[name] = value }
                    }
                    if (found[IgSessionStore.CSRF_COOKIE] == null && (response.code == 429 || response.code >= 500)) {
                        transient = IOException("Instagram answered ${response.code} while setting up.")
                    }
                }
            } catch (e: IOException) {
                transient = e
            }
            if (found[IgSessionStore.CSRF_COOKIE] != null) break
        }
        if (found[IgSessionStore.CSRF_COOKIE] == null) {
            transient?.let { throw it }
            found[IgSessionStore.CSRF_COOKIE] = randomToken()
        }
        return Pass(found.entries.joinToString("; ") { "${it.key}=${it.value}" }, found.getValue(IgSessionStore.CSRF_COOKIE))
    }

    private fun pageUrl(code: String): String = "$base/p/$code/?__a=1&__d=dis"

    private fun sessionCookieHeader(session: IgCookies): String = buildList {
        add("${IgSessionStore.CSRF_COOKIE}=${session.csrfToken}")
        if (session.userId.isNotBlank()) add("${IgSessionStore.USER_COOKIE}=${session.userId}")
        add("${IgSessionStore.SESSION_COOKIE}=${session.sessionId}")
    }.joinToString("; ")

    /** The headers Instagram's web site sends on its own API calls, with the cookies of [pass] if any. */
    private fun apiRequest(url: String, pass: Pass?): Request.Builder {
        val b = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "*/*")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("X-IG-App-ID", WEB_APP_ID)
            .header("X-ASBD-ID", ASBD_ID)
            .header("X-IG-WWW-Claim", "0")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Origin", base)
            .header("Referer", "$base/")
        if (pass != null) {
            b.header("Cookie", pass.cookieHeader)
            b.header("X-CSRFToken", pass.csrfToken)
        }
        return b
    }

    private fun graphqlRequest(docId: String, code: String, pass: Pass): Request {
        val variables = """{"shortcode":"$code","child_comment_count":3,"fetch_comment_count":40,"parent_comment_count":24,"has_threaded_comments":true}"""
        val url = "$base/graphql/query/".toHttpUrl().newBuilder()
            .addQueryParameter("doc_id", docId)
            .addQueryParameter("variables", variables)
            .build()
        return apiRequest(url.toString(), pass)
            .header("Referer", "$base/p/$code/")
            .header("Sec-Fetch-Site", "same-origin")
            .header("Sec-Fetch-Mode", "cors")
            .build()
    }

    companion object {
        /** The public app id Instagram's own web site sends. Not a secret of the user. */
        const val WEB_APP_ID = "936619743392459"

        /** Ids of Instagram's web post query (`PolarisPostActionLoadPostQueryQuery`). Instagram rotates them. */
        val DOC_IDS = listOf("8845758582119845")
        private const val ASBD_ID = "198387"

        /** What a computer's Chrome sends. Instagram answers its web API in JSON to this name. */
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val COOKIE_NAME = Regex("^[A-Za-z0-9_]{1,40}$")
        private val COOKIE_VALUE = Regex("^[A-Za-z0-9_\\-.:%]{1,200}$")

        /** One visitor cookie from a `Set-Cookie` line, or null for a cleared, odd or session cookie. */
        internal fun visitorCookie(line: String): Pair<String, String>? {
            val pair = line.substringBefore(';')
            val index = pair.indexOf('=')
            if (index <= 0) return null
            val name = pair.substring(0, index).trim()
            val value = pair.substring(index + 1).trim().removeSurrounding("\"")
            if (!COOKIE_NAME.matches(name) || !COOKIE_VALUE.matches(value)) return null
            if (name == IgSessionStore.SESSION_COOKIE || name == IgSessionStore.USER_COOKIE) return null
            return name to value
        }

        private fun randomToken(): String {
            val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
            val random = java.security.SecureRandom()
            return String(CharArray(32) { chars[random.nextInt(chars.length)] })
        }

        /**
         * The post a `/share/...` link from the Instagram app leads to, read from Instagram's redirect
         * without following it and without any session. Null when Instagram does not say.
         */
        fun resolveShareLink(client: OkHttpClient, url: String): String? {
            val noRedirects = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
            var address = url
            repeat(3) {
                val request = Request.Builder().url(address).header("User-Agent", XApiSource.WEB_USER_AGENT).build()
                val next = noRedirects.newCall(request).execute().use { response ->
                    if (response.code !in 300..399) return null
                    response.header("Location")
                } ?: return null
                val absolute = runCatching { request.url.resolve(next)?.toString() }.getOrNull() ?: return null
                IgModel.shortcode(absolute)?.let { return it }
                if (!IgModel.isInstagramHost(runCatching { java.net.URI(absolute).host }.getOrNull())) return null
                address = absolute
            }
            return null
        }
    }
}
