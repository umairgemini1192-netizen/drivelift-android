package com.drivelift.app.feature.savelink

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * PR-4 (owner request, 12 December 2026): the Instagram saver beside the X one. Links, the
 * largest picture of every carousel slide, videos with sound, public posts without a sign-in,
 * private accounts through the sealed session, and the session sent to Instagram only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IgSaverTest {
    private lateinit var server: MockWebServer
    private val session = IgCookies("SESSIONSECRET", "CSRFSECRET", "4242")

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun base() = server.url("/").toString().trimEnd('/')

    private fun answer(route: (RecordedRequest) -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = route(request)
        }
    }

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setBody(body)

    private fun resolve(cookies: IgCookies?, code: String = "C1aBcDeFgHi"): IgResolution =
        runBlocking { IgSource(OkHttpClient(), base(), cookies).resolve(code) }

    // ---------------------------------------------------------------- links

    @Test
    fun postReelAndVideoLinksAreInstagramPostsUnderOneAddress() {
        val links = listOf(
            "https://www.instagram.com/p/C1aBcDeFgHi/?igsh=abc",
            "https://instagram.com/reel/C1aBcDeFgHi/",
            "https://www.instagram.com/reels/C1aBcDeFgHi",
            "https://m.instagram.com/tv/C1aBcDeFgHi/",
            "https://www.instagram.com/some.user/p/C1aBcDeFgHi/",
        )
        for (link in links) {
            assertEquals(link, LinkKind.INSTAGRAM_POST, SaveLinkModel.classify(link))
            assertEquals(link, "C1aBcDeFgHi", IgModel.shortcode(link))
        }
        assertEquals("https://www.instagram.com/p/C1aBcDeFgHi/", IgModel.canonical("C1aBcDeFgHi"))
        assertTrue(IgModel.isShareLink("https://www.instagram.com/share/reel/BAbc123xyz/"))
        assertEquals(LinkKind.INSTAGRAM_POST, SaveLinkModel.classify("https://www.instagram.com/share/BAbc123xyz/"))
        // A profile, the home page and other hosts are not posts.
        assertNull(IgModel.shortcode("https://www.instagram.com/some.user/"))
        assertFalse(IgModel.isPostLink("https://www.instagram.com/"))
        assertNull(IgModel.shortcode("https://notinstagram.com/p/C1aBcDeFgHi/"))
        assertEquals(LinkKind.UNKNOWN_MEDIA, SaveLinkModel.classify("https://www.instagram.com/explore/"))
    }

    @Test
    fun theShortCodeTurnsIntoInstagramsMediaId() {
        // "B" is 1 and "BA" is 64 in Instagram's base64 alphabet.
        assertEquals("1", IgModel.mediaId("B"))
        assertEquals("64", IgModel.mediaId("BA"))
        // Private posts add characters after the first eleven; only those eleven make the id.
        assertEquals(IgModel.mediaId("C1aBcDeFgHi"), IgModel.mediaId("C1aBcDeFgHiEXTRAEXTRAEXTRA"))
        assertNull(IgModel.mediaId("bad*code"))
    }

    // ---------------------------------------------------------------- replies

    @Test
    fun aSignedInCarouselKeepsEverySlideAtItsLargestSizeAndTheVideoWithSound() {
        val result = IgModel.parse(V1_CAROUSEL, signedIn = true) as IgResolution.Found
        assertEquals(
            listOf("https://cdn.example/big1.jpg", "https://cdn.example/clip-hd.mp4", "https://cdn.example/big3.jpg"),
            result.media.map { it.url },
        )
        assertEquals(listOf(MediaKind.IMAGE, MediaKind.VIDEO, MediaKind.IMAGE), result.media.map { it.kind })
        assertEquals(1440, result.media[0].width)
        assertEquals(1080, result.media[1].width)
    }

    @Test
    fun aPublicReelFromTheWebQueryIsItsVideo() {
        val media = (IgModel.parse(GQL_REEL, signedIn = false) as IgResolution.Found).media.single()
        assertEquals("https://cdn.example/reel.mp4", media.url)
        assertEquals(MediaKind.VIDEO, media.kind)
    }

    @Test
    fun aPublicSidecarFromTheWebQueryKeepsTheLargestPictureOfEachSlide() {
        val media = (IgModel.parse(GQL_SIDECAR, signedIn = false) as IgResolution.Found).media
        assertEquals(listOf("https://cdn.example/s1-1080.jpg", "https://cdn.example/s2-1080.jpg"), media.map { it.url })
    }

    @Test
    fun anEmptyAnswerAsksForASignInWhenSignedOutAndSaysNotAvailableWhenSignedIn() {
        val empty = """{"data":{"xdt_shortcode_media":null},"status":"ok"}"""
        assertEquals(IgError.NEEDS_SIGN_IN, (IgModel.parse(empty, signedIn = false) as IgResolution.Failed).error)
        assertEquals(IgError.NOT_AVAILABLE, (IgModel.parse(empty, signedIn = true) as IgResolution.Failed).error)
        val login = """{"message":"login_required","require_login":true,"status":"fail"}"""
        assertEquals(IgError.SESSION_EXPIRED, (IgModel.parse(login, signedIn = true) as IgResolution.Failed).error)
        assertTrue(IgModel.asksForSignIn(IgResolution.Failed(IgError.NEEDS_SIGN_IN, "gql empty").message))
        assertFalse(IgModel.asksForSignIn(IgResolution.Failed(IgError.NO_MEDIA).message))
    }

    // ---------------------------------------------------------------- routes

    @Test
    fun aPublicPostSavesWithoutASessionAndSendsNoCookies() {
        answer { request ->
            if (request.path.orEmpty().startsWith("/graphql/query")) json(GQL_REEL) else json("{}", 404)
        }
        val found = resolve(cookies = null) as IgResolution.Found
        assertEquals("https://cdn.example/reel.mp4", found.media.single().url)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertTrue(request.body.readUtf8().contains("C1aBcDeFgHi"))
        assertNull(request.getHeader("Cookie"))
        assertEquals(IgSource.WEB_APP_ID, request.getHeader("X-IG-App-ID"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun signedInTheMediaInfoIsAskedFirstWithTheSessionOnly() {
        answer { request ->
            if (request.path.orEmpty().startsWith("/api/v1/media/")) json(V1_CAROUSEL) else json("{}", 500)
        }
        val found = resolve(cookies = session) as IgResolution.Found
        assertEquals(3, found.media.size)
        val request = server.takeRequest()
        assertEquals("/api/v1/media/${IgModel.mediaId("C1aBcDeFgHi")}/info/", request.path)
        assertTrue(request.getHeader("Cookie").orEmpty().contains("sessionid=SESSIONSECRET"))
        assertTrue(request.getHeader("Cookie").orEmpty().contains("csrftoken=CSRFSECRET"))
        assertEquals("CSRFSECRET", request.getHeader("X-CSRFToken"))
    }

    @Test
    fun aPrivatePostSignedOutAsksForTheSignIn() {
        answer { request ->
            when {
                request.path.orEmpty().startsWith("/graphql/query") -> json("""{"data":{"xdt_shortcode_media":null},"status":"ok"}""")
                else -> MockResponse().setResponseCode(302).setHeader("Location", "https://www.instagram.com/accounts/login/")
            }
        }
        val failed = resolve(cookies = null) as IgResolution.Failed
        assertEquals(IgError.NEEDS_SIGN_IN, failed.error)
        assertTrue(IgModel.asksForSignIn(failed.message))
    }

    @Test
    fun anExpiredSessionSaysSoAndNoRedirectIsFollowed() {
        answer { request ->
            when {
                request.path.orEmpty().startsWith("/graphql/query") -> json("""{"data":{"xdt_shortcode_media":null},"status":"ok"}""")
                else -> MockResponse().setResponseCode(302).setHeader("Location", "https://evil.example/accounts/login/")
            }
        }
        val failed = resolve(cookies = session) as IgResolution.Failed
        assertEquals(IgError.SESSION_EXPIRED, failed.error)
        // Every call went to the local server; none followed the redirect elsewhere.
        assertEquals(4, server.requestCount)
    }

    @Test
    fun theSealedSessionRoundTripsAndOnlyTheSessionCookiesAreRead() {
        val cookies = IgSessionStore.fromCookieHeader("mid=x; csrftoken=TOKEN; sessionid=SESSION; ds_user_id=99; rur=y")
        assertEquals(IgCookies("SESSION", "TOKEN", "99"), cookies)
        assertNull(IgSessionStore.fromCookieHeader("csrftoken=TOKEN; mid=x"))
        val box = object : SecretBox {
            override fun seal(plain: ByteArray) = plain.reversedArray()
            override fun open(sealed: ByteArray) = sealed.reversedArray()
        }
        val store = IgSessionStore(org.robolectric.RuntimeEnvironment.getApplication(), box)
        store.save(cookies!!)
        assertEquals(cookies, store.load())
        store.signOut()
        assertNull(store.load())
    }

    private companion object {
        val V1_CAROUSEL = """
            {"items":[{"media_type":8,"carousel_media":[
              {"media_type":1,"image_versions2":{"candidates":[
                {"width":640,"height":640,"url":"https://cdn.example/small1.jpg"},
                {"width":1440,"height":1440,"url":"https://cdn.example/big1.jpg"}]}},
              {"media_type":2,"image_versions2":{"candidates":[{"width":1080,"height":1920,"url":"https://cdn.example/cover.jpg"}]},
               "video_versions":[
                {"width":480,"height":854,"url":"https://cdn.example/clip-sd.mp4"},
                {"width":1080,"height":1920,"url":"https://cdn.example/clip-hd.mp4"}]},
              {"media_type":1,"image_versions2":{"candidates":[
                {"width":1080,"height":1350,"url":"https://cdn.example/big3.jpg"},
                {"width":320,"height":400,"url":"https://cdn.example/small3.jpg"}]}}
            ]}]}
        """.trimIndent()

        val GQL_REEL = """
            {"data":{"xdt_shortcode_media":{"__typename":"XDTGraphVideo","is_video":true,
              "video_url":"https://cdn.example/reel.mp4","display_url":"https://cdn.example/reel-cover.jpg",
              "dimensions":{"width":1080,"height":1920}}},"status":"ok"}
        """.trimIndent()

        val GQL_SIDECAR = """
            {"data":{"xdt_shortcode_media":{"__typename":"XDTGraphSidecar","is_video":false,
              "display_url":"https://cdn.example/cover.jpg",
              "edge_sidecar_to_children":{"edges":[
                {"node":{"is_video":false,"display_url":"https://cdn.example/s1.jpg","display_resources":[
                  {"src":"https://cdn.example/s1-640.jpg","config_width":640,"config_height":640},
                  {"src":"https://cdn.example/s1-1080.jpg","config_width":1080,"config_height":1080}]}},
                {"node":{"is_video":false,"display_url":"https://cdn.example/s2.jpg","display_resources":[
                  {"src":"https://cdn.example/s2-1080.jpg","config_width":1080,"config_height":1350}]}}]}}},"status":"ok"}
        """.trimIndent()
    }
}
