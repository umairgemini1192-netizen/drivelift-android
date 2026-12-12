package com.drivelift.app.feature.savelink

import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Reads one Instagram post and says which files it has. Signed in, it asks Instagram's media
 * info first (what the app uses, and the route for private accounts the user follows), then the
 * post page's own reply. Every visitor then tries the public post query Instagram's web site
 * uses, and the page reply without a session. The session cookies go only to [base]
 * (www.instagram.com) and no request follows a redirect, so they never reach another host.
 * A dropped connection, a rate limit or a server error throws [IOException] and is retried.
 */
class IgSource(
    private val client: OkHttpClient,
    private val base: String,
    private val cookies: IgCookies?,
) {
    private sealed interface Step {
        data class Done(val result: IgResolution) : Step
        data class Next(val code: String, val soft: IgError? = null, val forbidden: Boolean = false) : Step
    }

    suspend fun resolve(code: String): IgResolution {
        val signedIn = cookies != null
        val attempts = ArrayList<Pair<String, Request>>()
        if (cookies != null) {
            IgModel.mediaId(code)?.let { attempts += "info" to builder("$base/api/v1/media/$it/info/", cookies).build() }
            attempts += "page" to builder(pageUrl(code), cookies).build()
        }
        DOC_IDS.forEach { attempts += "gql" to graphqlRequest(it, code) }
        attempts += "open" to builder(pageUrl(code), null).build()

        val codes = ArrayList<String>()
        var soft: IgError? = null
        var forbidden = false
        for ((label, request) in attempts) {
            when (val step = attempt(label, request, signedIn && label in SESSION_LABELS)) {
                is Step.Done -> return step.result
                is Step.Next -> {
                    codes += step.code
                    if (step.soft != null && (soft == null || rank(step.soft) > rank(soft))) soft = step.soft
                    if (step.forbidden) forbidden = true
                }
            }
        }
        val joined = codes.joinToString(", ")
        return when {
            soft != null -> IgResolution.Failed(soft, joined)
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
        val noRedirects = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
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

    private fun pageUrl(code: String): String = "$base/p/$code/?__a=1&__d=dis"

    private fun builder(url: String, session: IgCookies?): Request.Builder {
        val b = Request.Builder()
            .url(url)
            .header("User-Agent", XApiSource.WEB_USER_AGENT)
            .header("Accept", "*/*")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("X-IG-App-ID", WEB_APP_ID)
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Referer", "$base/")
        if (session != null) {
            val parts = buildList {
                add("${IgSessionStore.SESSION_COOKIE}=${session.sessionId}")
                add("${IgSessionStore.CSRF_COOKIE}=${session.csrfToken}")
                if (session.userId.isNotBlank()) add("${IgSessionStore.USER_COOKIE}=${session.userId}")
            }
            b.header("Cookie", parts.joinToString("; "))
            b.header("X-CSRFToken", session.csrfToken)
        }
        return b
    }

    private fun graphqlRequest(docId: String, code: String): Request {
        val variables = """{"shortcode":"$code","fetch_tagged_user_count":null,"hoisted_comment_id":null,"hoisted_reply_id":null}"""
        val form = FormBody.Builder()
            .add("variables", variables)
            .add("doc_id", docId)
            .add("lsd", LSD)
            .build()
        return builder("$base/graphql/query".toHttpUrl().toString(), null)
            .header("X-FB-LSD", LSD)
            .header("X-ASBD-ID", ASBD_ID)
            .header("Sec-Fetch-Site", "same-origin")
            .post(form)
            .build()
    }

    companion object {
        /** The public app id Instagram's own web site sends. Not a secret of the user. */
        const val WEB_APP_ID = "936619743392459"

        /** Ids of Instagram's web post query (`PolarisPostActionLoadPostQueryQuery`). Instagram rotates them. */
        val DOC_IDS = listOf("8845758582119845")
        private const val LSD = "AVqbxe3J_YA"
        private const val ASBD_ID = "129477"
        private val SESSION_LABELS = setOf("info", "page")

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
