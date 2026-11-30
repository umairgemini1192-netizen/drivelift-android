package com.drivelift.app.feature.savelink

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Reads one X post and says which files it has. Every route implements this, so the sign-in route
 * can be replaced without touching the queue. A permanent answer (deleted, not signed in, no
 * picture) comes back as [XResolution.Failed]; a dropped connection or a server error throws
 * [IOException] and is retried by the worker.
 */
interface XPostSource {
    suspend fun resolve(postId: String): XResolution
}

/**
 * Route A: X's web API, read with the signed-in session. The session cookies go only to [base]
 * (x.com by default) and to no other host.
 */
class XApiSource(
    private val client: OkHttpClient,
    private val base: String,
    private val cookies: XCookies,
) : XPostSource {
    override suspend fun resolve(postId: String): XResolution {
        val request = Request.Builder()
            .url("$base/i/api/1.1/statuses/show.json?id=$postId&tweet_mode=extended")
            .header("Authorization", "Bearer $WEB_BEARER")
            .header("Cookie", "${XSessionStore.AUTH_COOKIE}=${cookies.authToken}; ${XSessionStore.CSRF_COOKIE}=${cookies.ct0}")
            .header("x-csrf-token", cookies.ct0)
            .header("x-twitter-auth-type", "OAuth2Session")
            .header("x-twitter-active-user", "yes")
            .header("User-Agent", USER_AGENT)
            .build()
        // No redirects: the session cookies must never follow a redirect to another host.
        val noRedirects = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        return noRedirects.newCall(request).execute().use { response ->
            when {
                response.code == 401 -> XResolution.Failed(XError.SESSION_EXPIRED)
                response.code == 403 || response.code == 404 -> XResolution.Failed(XError.POST_NOT_AVAILABLE)
                response.code == 429 || response.code >= 500 -> throw IOException("X answered ${response.code}.")
                !response.isSuccessful -> XResolution.Failed(XError.SITE_CHANGED)
                else -> XModel.parseStatus(response.body?.string() ?: throw IOException("X sent nothing."))
            }
        }
    }

    companion object {
        /** The public bearer token X's own web app sends with every request. Not a secret of the user. */
        const val WEB_BEARER =
            "AAAAAAAAAAAAAAAAAAAAANRILgAAAAAAnNwIzUejRCOuH5E6I8xnZz4puTs%3D1Zv7ttfk8LF81IUq16cHjhLTvJu4FA33AGWWjCpTnA"
        const val USER_AGENT = "DriveLift-Save/1.0"
    }
}

/** The public embed address, used when nobody is signed in. Only public posts answer. */
class XEmbedSource(
    private val client: OkHttpClient,
    private val base: String,
) : XPostSource {
    override suspend fun resolve(postId: String): XResolution {
        val request = Request.Builder()
            .url("$base/tweet-result?id=$postId&token=a")
            .header("User-Agent", XApiSource.USER_AGENT)
            .build()
        return client.newCall(request).execute().use { response ->
            when {
                response.code == 404 -> XResolution.Failed(XError.POST_NOT_AVAILABLE)
                response.code == 429 || response.code >= 500 -> throw IOException("X answered ${response.code}.")
                !response.isSuccessful -> XResolution.Failed(XError.SITE_CHANGED)
                else -> XModel.parse(response.body?.string() ?: throw IOException("X sent nothing."))
            }
        }
    }
}
