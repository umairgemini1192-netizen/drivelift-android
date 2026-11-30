package com.drivelift.app.feature.savelink

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The signed-in X route against recorded-style fake replies: signed out, signed in, an
 * age-restricted post, an expired sign-in, a deleted post, and X blocking requests.
 */
@RunWith(RobolectricTestRunner::class)
class XApiSourceTest {
    private lateinit var server: MockWebServer
    private val cookies = XCookies("AUTHSECRET", "CSRFSECRET")
    private val id = "2127180448363348342"

    /** Answers by address: GraphQL calls with [gql], the REST call with [rest]. */
    private fun answer(gql: (RecordedRequest) -> MockResponse, rest: (RecordedRequest) -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return if (path.startsWith("/i/api/graphql/")) gql(request) else rest(request)
            }
        }
    }

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setBody(body)

    private fun resolve(): XResolution = runBlocking {
        XApiSource(OkHttpClient(), server.url("/").toString().trimEnd('/'), cookies).resolve(id)
    }

    private fun failed(result: XResolution): XResolution.Failed = result as XResolution.Failed

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun signedInReadsThePostWithTheSessionOnlyToXAndABrowserLikeClient() {
        answer(gql = { json(GQL_VIDEO) }, rest = { json("{}", 500) })
        val found = (resolve() as XResolution.Found).media.single()
        assertEquals("https://video.twimg.com/a/vid/avc1/1280x720/best.mp4", found.url)
        assertEquals(MediaKind.VIDEO, found.kind)
        val request = server.takeRequest()
        assertTrue(request.path.orEmpty().startsWith("/i/api/graphql/${XApiSource.QUERY_IDS.first()}/TweetResultByRestId?"))
        assertTrue(request.path.orEmpty().contains("variables="))
        assertTrue(request.path.orEmpty().contains(id))
        assertTrue(request.getHeader("Cookie").orEmpty().contains("auth_token=AUTHSECRET"))
        assertTrue(request.getHeader("Cookie").orEmpty().contains("ct0=CSRFSECRET"))
        assertEquals("CSRFSECRET", request.getHeader("x-csrf-token"))
        assertTrue(request.getHeader("Authorization").orEmpty().startsWith("Bearer "))
        assertTrue(request.getHeader("User-Agent").orEmpty().startsWith("Mozilla/5.0"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun anAgeRestrictedPostWrappedInVisibilityResultsIsSaved() {
        answer(gql = { json(GQL_AGE_RESTRICTED) }, rest = { json("{}", 500) })
        val media = (resolve() as XResolution.Found).media
        assertEquals(listOf("https://pbs.twimg.com/media/SENS.jpg?name=orig"), media.map { it.url })
    }

    @Test
    fun aSharedPostReadsTheMediaOfTheOriginal() {
        answer(gql = { json(GQL_RETWEET) }, rest = { json("{}", 500) })
        val media = (resolve() as XResolution.Found).media
        assertEquals(listOf("https://pbs.twimg.com/media/ORIG.jpg?name=orig"), media.map { it.url })
    }

    @Test
    fun whenGraphqlIsGoneTheOlderRestAddressIsTried() {
        answer(gql = { json("", 404) }, rest = { json(REST_PHOTO) })
        val media = (resolve() as XResolution.Found).media
        assertEquals(listOf("https://pbs.twimg.com/media/REST.jpg?name=orig"), media.map { it.url })
        assertEquals(XApiSource.QUERY_IDS.size + 1, server.requestCount)
    }

    @Test
    fun anExpiredSessionSaysSignInAgain() {
        answer(gql = { json("", 401) }, rest = { json("", 401) })
        assertEquals(XError.SESSION_EXPIRED, failed(resolve()).error)
        // X's own "could not authenticate" and "bad csrf" answers mean the same thing.
        answer(gql = { json("""{"errors":[{"code":32,"message":"Could not authenticate you."}]}""", 403) }, rest = { json("", 403) })
        assertEquals(XError.SESSION_EXPIRED, failed(resolve()).error)
        answer(gql = { json("""{"errors":[{"code":353}]}""", 403) }, rest = { json("", 403) })
        assertEquals(XError.SESSION_EXPIRED, failed(resolve()).error)
    }

    @Test
    fun aDeletedPostSaysDeletedOrPrivate() {
        answer(gql = { json("""{"data":{}}""") }, rest = { json("""{"errors":[{"code":144,"message":"No status found with that ID."}]}""", 404) })
        val deleted = failed(resolve())
        assertEquals(XError.POST_NOT_AVAILABLE, deleted.error)
        assertTrue(deleted.message.startsWith(XError.POST_NOT_AVAILABLE.text))
        answer(gql = { json(GQL_TOMBSTONE) }, rest = { json("", 404) })
        assertEquals(XError.POST_NOT_AVAILABLE, failed(resolve()).error)
        answer(gql = { json(GQL_UNAVAILABLE.replace("REASON", "Protected")) }, rest = { json("", 404) })
        assertEquals(XError.POST_NOT_AVAILABLE, failed(resolve()).error)
    }

    @Test
    fun anAgeRestrictedPostXWillNotShowSaysWhatToDo() {
        answer(gql = { json(GQL_UNAVAILABLE.replace("REASON", "NsfwLoggedOut")) }, rest = { json("{}", 500) })
        assertEquals(XError.NEEDS_SIGN_IN, failed(resolve()).error)
        answer(gql = { json(GQL_UNAVAILABLE.replace("REASON", "NsfwViewerHasNoStatedAge")) }, rest = { json("{}", 500) })
        val noAge = failed(resolve())
        assertEquals(XError.NEEDS_AGE, noAge.error)
        assertTrue(noAge.message.contains("NsfwViewerHasNoStatedAge"))
    }

    @Test
    fun xBlockingRequestsSaysTryLaterAndShowsWhatEachStepGot() {
        answer(gql = { json("", 403) }, rest = { json("", 403) })
        val blocked = failed(resolve())
        assertEquals(XError.BLOCKED, blocked.error)
        assertTrue(blocked.message.contains("gql 403"))
        assertTrue(blocked.message.contains("rest 403"))
    }

    @Test
    fun aReplyOfAnUnknownShapeSaysXChangedAndNeverShowsTheSession() {
        answer(gql = { json("""{"unexpected":true}""") }, rest = { json("""{"unexpected":true}""") })
        val changed = failed(resolve())
        assertEquals(XError.SITE_CHANGED, changed.error)
        assertTrue(!changed.message.contains("AUTHSECRET") && !changed.message.contains("CSRFSECRET"))
    }

    @Test
    fun aRedirectIsNeverFollowedSoTheSessionStaysWithX() {
        answer(
            gql = { MockResponse().setResponseCode(302).setHeader("Location", "https://elsewhere.example/steal") },
            rest = { MockResponse().setResponseCode(302).setHeader("Location", "https://elsewhere.example/steal") },
        )
        assertEquals(XError.SITE_CHANGED, failed(resolve()).error)
        assertEquals(XApiSource.QUERY_IDS.size + 1, server.requestCount)
    }

    @Test
    fun aServerErrorIsRetriedNotReportedAsAFinalAnswer() {
        answer(gql = { json("", 503) }, rest = { json("", 503) })
        assertTrue(runCatching { resolve() }.isFailure)
    }

    @Test
    fun signedOutTheEmbedSaysSignInWhenItHasNothingToShow() = runBlocking {
        val base = server.url("/").toString().trimEnd('/')
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(404)
        }
        val missing = XEmbedSource(OkHttpClient(), base).resolve(id) as XResolution.Failed
        assertEquals(XError.NEEDS_SIGN_IN, missing.error)
        assertEquals("${XError.NEEDS_SIGN_IN.text} (code embed 404)", missing.message)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = json(
                """{"__typename":"TweetTombstone","tombstone":{"text":{"text":"Age-restricted adult content. Log in to view."}}}""",
            )
        }
        assertEquals(XError.NEEDS_SIGN_IN, (XEmbedSource(OkHttpClient(), base).resolve(id) as XResolution.Failed).error)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = json(
                """{"id_str":"$id","mediaDetails":[{"type":"photo","media_url_https":"https://pbs.twimg.com/media/PUB.jpg"}]}""",
            )
        }
        val found = XEmbedSource(OkHttpClient(), base).resolve(id) as XResolution.Found
        assertEquals("https://pbs.twimg.com/media/PUB.jpg?name=orig", found.media.single().url)
    }

    @Test
    fun theSignInRowsAreOfferedOnlyForTheTwoSignInMessages() {
        assertTrue(XModel.asksForSignIn(XError.NEEDS_SIGN_IN.text))
        assertTrue(XModel.asksForSignIn(XModel.message(XError.SESSION_EXPIRED, "gql 401")))
        assertTrue(!XModel.asksForSignIn(XError.POST_NOT_AVAILABLE.text))
        assertTrue(!XModel.asksForSignIn(XModel.message(XError.BLOCKED, "gql 403")))
        assertTrue(!XModel.asksForSignIn(null))
    }

    private companion object {
        const val GQL_VIDEO = """{"data":{"tweetResult":{"result":{"__typename":"Tweet","legacy":{"extended_entities":{"media":[
            {"type":"video","video_info":{"variants":[
              {"content_type":"application/x-mpegURL","url":"https://video.twimg.com/a/pl/master.m3u8"},
              {"bitrate":256000,"content_type":"video/mp4","url":"https://video.twimg.com/a/vid/avc1/480x270/low.mp4"},
              {"bitrate":2176000,"content_type":"video/mp4","url":"https://video.twimg.com/a/vid/avc1/1280x720/best.mp4"}
            ]}}]}}}}}}"""

        const val GQL_AGE_RESTRICTED = """{"data":{"tweetResult":{"result":{"__typename":"TweetWithVisibilityResults",
            "tweetInterstitial":{"__typename":"ContextualMediaInterstitial"},
            "tweet":{"__typename":"Tweet","legacy":{"possibly_sensitive":true,"extended_entities":{"media":[
              {"type":"photo","media_url_https":"https://pbs.twimg.com/media/SENS.jpg","ext_sensitive_media_warning":{"adult_content":true}}
            ]}}}}}}}"""

        const val GQL_RETWEET = """{"data":{"tweetResult":{"result":{"__typename":"Tweet","legacy":{"retweeted_status_result":{"result":{
            "__typename":"Tweet","legacy":{"extended_entities":{"media":[
              {"type":"photo","media_url_https":"https://pbs.twimg.com/media/ORIG.jpg"}]}}}}}}}}}"""

        const val GQL_TOMBSTONE = """{"data":{"tweetResult":{"result":{"__typename":"TweetTombstone",
            "tombstone":{"text":{"text":"This post was deleted by the post author."}}}}}}"""

        const val GQL_UNAVAILABLE = """{"data":{"tweetResult":{"result":{"__typename":"TweetUnavailable","reason":"REASON"}}}}"""

        const val REST_PHOTO = """{"id_str":"1","extended_entities":{"media":[
            {"type":"photo","media_url_https":"https://pbs.twimg.com/media/REST.jpg"}]}}"""
    }
}
