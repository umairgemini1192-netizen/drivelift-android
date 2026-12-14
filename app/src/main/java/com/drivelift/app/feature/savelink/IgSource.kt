package com.drivelift.app.feature.savelink

import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Reads one Instagram post and says which files it has.
 *
 * Signed in, it sends every cookie the sign-in page had and goes out as the browser that made
 * the sign-in ([browserAgent]): the media info on the web host ([base], www.instagram.com), then
 * on Instagram's app host ([appBase], i.instagram.com) the way Instagram's own phone app asks,
 * then the web post query as a GET and as the POST Instagram's web site sends.
 * Every visitor then gets a fresh visitor token from Instagram (the anonymous `csrftoken` cookie
 * Instagram's web site sets before its first query) and asks the same post query with it, and
 * last the older page reply.
 *
 * Owner's phone tests: preview.72 (13 December 2026) failed on a made-up token and a phone
 * browser's name; preview.73 (14 December 2026) answered "info shape, web info html, gql 302,
 * open gql 401 login, open 404"; preview.74 (14 December 2026) said why: "info shape were sorry
 * but something went wr, web info html, gql 302 to /, gql post 302 to /". Instagram sent every
 * signed-in query back to its home page because only three of the sign-in page's cookies went
 * with it, under another browser's name. Failure codes carry Instagram's own short reason and
 * where a redirect pointed (never the address itself). The session cookies go only to [appBase] and [base], both Instagram's own
 * hosts, and no request follows a redirect, so they never reach another host. A dropped
 * connection, a rate limit or a server error throws [IOException] and is retried.
 */
class IgSource(
    private val client: OkHttpClient,
    private val base: String,
    private val cookies: IgCookies?,
    private val appBase: String = base,
    private val browserAgent: String? = null,
) {
    /** The browser name and Instagram web app id one request goes out with. */
    private data class Agent(val userAgent: String, val appId: String)

    private val desktop = Agent(USER_AGENT, WEB_APP_ID)

    /**
     * Signed in, the web routes go out as the browser that made the sign-in: [browserAgent] (the
     * phone's Chrome name the sign-in page used) with the app id of Instagram's phone web site.
     * Without it, a computer's Chrome name and the computer web app id.
     */
    private val signedInWeb: Agent =
        browserAgent?.takeIf { it.isNotBlank() }?.let { Agent(it, MOBILE_WEB_APP_ID) } ?: desktop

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
                tryRoute("web info", true) { apiRequest("$base/api/v1/media/$pk/info/", pass, signedInWeb).build() }?.let { return it }
                tryRoute("info", true) { appRequest("$appBase/api/v1/media/$pk/info/", pass, cookies.userId) }?.let { return it }
            }
            DOC_IDS.forEach { doc -> tryRoute("gql", true) { graphqlRequest(doc, code, pass, signedInWeb) }?.let { return it } }
            DOC_IDS.forEach { doc -> tryRoute("gql post", true) { graphqlPost(doc, code, pass, signedInWeb) }?.let { return it } }
        }

        val visitor = visitorPass(pk, code)
        DOC_IDS.forEach { doc -> tryRoute("open gql", false) { graphqlRequest(doc, code, visitor) }?.let { return it } }
        tryRoute("open", false) { apiRequest(pageUrl(code), null).build() }?.let { return it }

        // A sign-in saved before preview.75 kept only the session cookies, which Instagram no longer
        // takes (owner's preview.74 test); only a new sign-in keeps the rest.
        if (cookies != null && cookies.browserCookies.isBlank()) {
            codes += "old sign-in"
            return IgResolution.Failed(IgError.SESSION_EXPIRED, codes.joinToString(", "))
        }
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
                    if (toLogin) Step.Next("$label $status", soft = loginError)
                    else Step.Next("$label $status ${redirectHint(request, location)}")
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

    /** Every cookie the sign-in page had: the browser's own cookies, then the session ones. */
    private fun sessionCookieHeader(session: IgCookies): String = buildList {
        if (session.browserCookies.isNotBlank()) add(session.browserCookies)
        add("${IgSessionStore.CSRF_COOKIE}=${session.csrfToken}")
        if (session.userId.isNotBlank()) add("${IgSessionStore.USER_COOKIE}=${session.userId}")
        add("${IgSessionStore.SESSION_COOKIE}=${session.sessionId}")
    }.joinToString("; ")

    /** The headers Instagram's web site sends on its own API calls, with the cookies of [pass] if any. */
    private fun apiRequest(url: String, pass: Pass?, agent: Agent = desktop): Request.Builder {
        val b = Request.Builder()
            .url(url)
            .header("User-Agent", agent.userAgent)
            .header("Accept", "*/*")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("X-IG-App-ID", agent.appId)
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

    /**
     * The media info the way Instagram's own iPhone app asks it: its app name, app id and headers,
     * with the session cookies. Instagram's app host answers a computer browser's name with JSON
     * that is not a post (owner's preview.73 test).
     */
    private fun appRequest(url: String, pass: Pass, userId: String): Request {
        val b = Request.Builder()
            .url(url)
            .header("User-Agent", APP_USER_AGENT)
            .header("Accept", "*/*")
            .header("Accept-Language", "en-US")
            .header("X-IG-App-ID", IPHONE_APP_ID)
            .header("X-IG-Capabilities", "36r/F/8=")
            .header("X-IG-Connection-Type", "WiFi")
            .header("X-IG-App-Locale", "en_US")
            .header("X-IG-Device-Locale", "en_US")
            .header("X-IG-Mapped-Locale", "en_US")
            .header("X-IG-WWW-Claim", "0")
            .header("X-FB-HTTP-Engine", "Liger")
            .header("X-Ads-Opt-Out", "1")
            .header("Cookie", pass.cookieHeader)
            .header("X-CSRFToken", pass.csrfToken)
        if (userId.isNotBlank()) b.header("IG-Intended-User-ID", userId)
        return b.build()
    }

    /** The web post query as Instagram's web site sends it: a form POST with the session. */
    private fun graphqlPost(docId: String, code: String, pass: Pass, agent: Agent): Request {
        val form = FormBody.Builder()
            .add("variables", postVariables(code))
            .add("doc_id", docId)
            .add("server_timestamps", "true")
            .build()
        return apiRequest("$base/graphql/query", pass, agent)
            .header("Referer", "$base/p/$code/")
            .header("X-FB-Friendly-Name", "PolarisPostActionLoadPostQueryQuery")
            .header("Sec-Fetch-Site", "same-origin")
            .header("Sec-Fetch-Mode", "cors")
            .post(form)
            .build()
    }

    private fun postVariables(code: String): String =
        """{"shortcode":"$code","child_comment_count":3,"fetch_comment_count":40,"parent_comment_count":24,"has_threaded_comments":true}"""

    private fun graphqlRequest(docId: String, code: String, pass: Pass, agent: Agent = desktop): Request {
        val url = "$base/graphql/query/".toHttpUrl().newBuilder()
            .addQueryParameter("doc_id", docId)
            .addQueryParameter("variables", postVariables(code))
            .build()
        return apiRequest(url.toString(), pass, agent)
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

        /** The public app id Instagram's phone web site sends. Not a secret of the user. */
        const val MOBILE_WEB_APP_ID = "1217981644879628"

        /** The public app id Instagram's own iPhone app sends. Not a secret of the user. */
        const val IPHONE_APP_ID = "124024574287414"

        /** What Instagram's own iPhone app sends as its name to the app host. */
        const val APP_USER_AGENT =
            "Instagram 361.0.0.35.82 (iPad13,8; iOS 18_0; en_US; en-US; scale=2.00; 2048x2732; 674117118) AppleWebKit/420+"

        /**
         * Where a redirect that is not a log-in pointed, as a short secret-free hint: the first part
         * of its path on Instagram ("to /", "to p"), or "elsewhere" for another host. Never the
         * address itself, which can carry tokens.
         */
        internal fun redirectHint(request: Request, location: String): String {
            if (location.isBlank()) return "to nowhere"
            val target = runCatching { request.url.resolve(location) }.getOrNull() ?: return "to odd"
            val sameSite = target.host == request.url.host || IgModel.isInstagramHost(target.host) ||
                target.host.endsWith(".instagram.com")
            if (!sameSite) return "elsewhere"
            val first = target.pathSegments.firstOrNull { it.isNotBlank() }.orEmpty().lowercase()
            val safe = first.filter { it.isLetterOrDigit() || it == '_' }.take(20)
            return if (safe.isEmpty()) "to /" else "to $safe"
        }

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
