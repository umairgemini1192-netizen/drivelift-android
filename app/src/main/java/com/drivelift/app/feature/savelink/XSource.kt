package com.drivelift.app.feature.savelink

import okhttp3.HttpUrl.Companion.toHttpUrl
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
 * (x.com by default) and to no other host. It asks X's GraphQL post query first (what X's own
 * site uses, and the route that shows age-restricted posts), then the older REST address if
 * GraphQL is gone or unsure. Every step leaves a short secret-free code, shown on a failure.
 */
class XApiSource(
    private val client: OkHttpClient,
    private val base: String,
    private val cookies: XCookies,
) : XPostSource {
    /** One attempt: a final answer, or "try the next route" with a code saying why. */
    private sealed interface Step {
        data class Done(val result: XResolution) : Step
        data class Next(val code: String, val soft: XError? = null, val forbidden: Boolean = false) : Step
    }

    override suspend fun resolve(postId: String): XResolution {
        val codes = ArrayList<String>()
        var soft: XError? = null
        var forbidden = false
        val attempts = QUERY_IDS.map { id -> "gql" to graphqlRequest(id, postId) } + ("rest" to restRequest(postId))
        for ((label, request) in attempts) {
            when (val step = attempt(label, request)) {
                is Step.Done -> return step.result
                is Step.Next -> {
                    codes += step.code
                    if (step.soft != null) soft = step.soft
                    if (step.forbidden) forbidden = true
                }
            }
        }
        val joined = codes.joinToString(", ")
        return when {
            soft != null -> XResolution.Failed(soft, joined)
            forbidden -> XResolution.Failed(XError.BLOCKED, joined)
            else -> XResolution.Failed(XError.SITE_CHANGED, joined)
        }
    }

    private fun attempt(label: String, request: Request): Step {
        // No redirects: the session cookies must never follow a redirect to another host.
        val noRedirects = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        return noRedirects.newCall(request).execute().use { response ->
            val code = response.code
            when {
                code == 401 -> Step.Done(XResolution.Failed(XError.SESSION_EXPIRED, "$label 401"))
                code == 429 || code >= 500 -> throw IOException("X answered $code.")
                code == 403 || code == 404 || code == 400 -> {
                    val xCode = XModel.errorCode(runCatching { response.body?.string() }.getOrNull())
                    val tag = if (xCode != null) "$label $code x$xCode" else "$label $code"
                    when (xCode) {
                        32, 89, 135, 215, 353 -> Step.Done(XResolution.Failed(XError.SESSION_EXPIRED, tag))
                        144, 34, 179, 220 -> Step.Done(XResolution.Failed(XError.POST_NOT_AVAILABLE, tag))
                        else -> Step.Next(tag, forbidden = code == 403)
                    }
                }
                !response.isSuccessful -> Step.Next("$label $code")
                else -> {
                    val body = response.body?.string() ?: throw IOException("X sent nothing.")
                    val parsed = if (label == "gql") XModel.parseGraphql(body) else XModel.parseStatus(body)
                    val failed = parsed as? XResolution.Failed
                    when {
                        failed == null -> Step.Done(parsed)
                        failed.error == XError.SITE_CHANGED -> Step.Next(failed.code ?: "$label shape")
                        failed.error == XError.POST_NOT_AVAILABLE -> Step.Next(failed.code ?: "$label gone", soft = failed.error)
                        else -> Step.Done(XResolution.Failed(failed.error, failed.code ?: label))
                    }
                }
            }
        }
    }

    private fun builder(url: String): Request.Builder = Request.Builder()
        .url(url)
        .header("Authorization", "Bearer $WEB_BEARER")
        .header("Cookie", "${XSessionStore.AUTH_COOKIE}=${cookies.authToken}; ${XSessionStore.CSRF_COOKIE}=${cookies.ct0}")
        .header("x-csrf-token", cookies.ct0)
        .header("x-twitter-auth-type", "OAuth2Session")
        .header("x-twitter-active-user", "yes")
        .header("x-twitter-client-language", "en")
        .header("Accept", "*/*")
        .header("Accept-Language", "en-US,en;q=0.9")
        .header("Referer", "$base/")
        .header("User-Agent", WEB_USER_AGENT)

    private fun graphqlRequest(queryId: String, postId: String): Request {
        val variables = """{"tweetId":"$postId","withCommunity":false,"includePromotedContent":false,"withVoice":false}"""
        val url = "$base/i/api/graphql/$queryId/TweetResultByRestId".toHttpUrl().newBuilder()
            .addQueryParameter("variables", variables)
            .addQueryParameter("features", FEATURES)
            .addQueryParameter("fieldToggles", FIELD_TOGGLES)
            .build()
        return builder(url.toString()).build()
    }

    private fun restRequest(postId: String): Request =
        builder("$base/i/api/1.1/statuses/show.json?id=$postId&tweet_mode=extended").build()

    companion object {
        /** The public bearer token X's own web app sends with every request. Not a secret of the user. */
        const val WEB_BEARER =
            "AAAAAAAAAAAAAAAAAAAAANRILgAAAAAAnNwIzUejRCOuH5E6I8xnZz4puTs%3D1Zv7ttfk8LF81IUq16cHjhLTvJu4FA33AGWWjCpTnA"
        const val USER_AGENT = "DriveLift-Save/1.0"

        /** What a phone's Chrome sends. X turns away unknown clients on its web API with a 403. */
        const val WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

        /** Recent ids of X's `TweetResultByRestId` query, newest first. X rotates them; a 404 moves to the next. */
        val QUERY_IDS = listOf("zAz9764BcLZOJ0JU2wrd1w", "kLXoXTloWpv9d2FSXRg-Tg", "0hWvDhmW8YQ-S_ib3azIrw")

        private const val FEATURES =
            """{"creator_subscriptions_tweet_preview_api_enabled":true,"premium_content_api_read_enabled":false,""" +
                """"communities_web_enable_tweet_community_results_fetch":true,"c9s_tweet_anatomy_moderator_badge_enabled":true,""" +
                """"responsive_web_grok_analyze_button_fetch_trends_enabled":false,"responsive_web_grok_analyze_post_followups_enabled":true,""" +
                """"responsive_web_jetfuel_frame":false,"responsive_web_grok_share_attachment_enabled":true,"articles_preview_enabled":true,""" +
                """"responsive_web_edit_tweet_api_enabled":true,"graphql_is_translatable_rweb_tweet_is_translatable_enabled":true,""" +
                """"view_counts_everywhere_api_enabled":true,"longform_notetweets_consumption_enabled":true,""" +
                """"responsive_web_twitter_article_tweet_consumption_enabled":true,"tweet_awards_web_tipping_enabled":false,""" +
                """"responsive_web_grok_show_grok_translated_post":false,"responsive_web_grok_analysis_button_from_backend":true,""" +
                """"creator_subscriptions_quote_tweet_preview_enabled":false,"freedom_of_speech_not_reach_fetch_enabled":true,""" +
                """"standardized_nudges_misinfo":true,"tweet_with_visibility_results_prefer_gql_limited_actions_policy_enabled":true,""" +
                """"longform_notetweets_rich_text_read_enabled":true,"longform_notetweets_inline_media_enabled":true,""" +
                """"profile_label_improvements_pcf_label_in_post_enabled":true,"rweb_tipjar_consumption_enabled":true,""" +
                """"verified_phone_label_enabled":false,"responsive_web_graphql_skip_user_profile_image_extensions_enabled":false,""" +
                """"responsive_web_graphql_timeline_navigation_enabled":true,"responsive_web_enhance_cards_enabled":false}"""
        private const val FIELD_TOGGLES =
            """{"withArticleRichContentState":true,"withArticlePlainText":false,"withGrokAnalyze":false,"withDisallowedReplyControls":false}"""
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
                // Signed out, a missing answer cannot tell a deleted post from one that needs a sign-in.
                response.code == 404 -> XResolution.Failed(XError.NEEDS_SIGN_IN, "embed 404")
                response.code == 429 || response.code >= 500 -> throw IOException("X answered ${response.code}.")
                !response.isSuccessful -> XResolution.Failed(XError.SITE_CHANGED, "embed ${response.code}")
                else -> XModel.parse(response.body?.string() ?: throw IOException("X sent nothing."))
            }
        }
    }
}
