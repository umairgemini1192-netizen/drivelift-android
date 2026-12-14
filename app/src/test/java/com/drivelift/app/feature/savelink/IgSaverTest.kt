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
    private val session = IgCookies("SESSIONSECRET", "CSRFSECRET", "4242", "mid=MIDVALUE; ig_did=DEVICE")
    private val oldSession = IgCookies("SESSIONSECRET", "CSRFSECRET", "4242")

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
    fun aPublicPostSavesWithAVisitorTokenAndNoSession() {
        answer { request ->
            val path = request.path.orEmpty()
            when {
                path.startsWith("/api/v1/web/get_ruling_for_content/") -> json("""{"status":"ok"}""")
                    .addHeader("Set-Cookie", "csrftoken=VISITORTOKEN; Path=/; Secure")
                    .addHeader("Set-Cookie", "mid=MIDVALUE; Path=/")
                    .addHeader("Set-Cookie", "sessionid=\"\"; expires=Thu, 01 Jan 1970 00:00:00 GMT")
                path.startsWith("/graphql/query") -> json(GQL_REEL)
                else -> json("{}", 404)
            }
        }
        val found = resolve(cookies = null) as IgResolution.Found
        assertEquals("https://cdn.example/reel.mp4", found.media.single().url)
        assertEquals(2, server.requestCount)
        val setup = server.takeRequest()
        assertTrue(setup.path.orEmpty().contains("target_id=${IgModel.mediaId("C1aBcDeFgHi")}"))
        assertNull(setup.getHeader("Cookie"))
        val query = server.takeRequest()
        assertEquals("GET", query.method)
        assertTrue(query.path.orEmpty().contains("doc_id=${IgSource.DOC_IDS.first()}"))
        assertTrue(query.requestUrl!!.queryParameter("variables").orEmpty().contains("\"shortcode\":\"C1aBcDeFgHi\""))
        assertEquals("VISITORTOKEN", query.getHeader("X-CSRFToken"))
        val cookie = query.getHeader("Cookie").orEmpty()
        assertTrue(cookie.contains("csrftoken=VISITORTOKEN"))
        assertTrue(cookie.contains("mid=MIDVALUE"))
        assertFalse(cookie.contains("sessionid"))
        assertEquals(IgSource.WEB_APP_ID, query.getHeader("X-IG-App-ID"))
        assertEquals(IgSource.USER_AGENT, query.getHeader("User-Agent"))
    }

    @Test
    fun withoutAVisitorTokenFromInstagramAFreshOneIsSentAsCookieAndHeader() {
        answer { request ->
            if (request.path.orEmpty().startsWith("/graphql/query")) json(GQL_REEL) else json("{}", 404)
        }
        assertTrue(resolve(cookies = null) is IgResolution.Found)
        assertEquals(3, server.requestCount)
        server.takeRequest()
        server.takeRequest()
        val query = server.takeRequest()
        val token = query.getHeader("X-CSRFToken").orEmpty()
        assertEquals(32, token.length)
        assertEquals("csrftoken=$token", query.getHeader("Cookie"))
    }

    @Test
    fun aRateLimitWhileGettingTheVisitorTokenIsRetriedNotFailed() {
        answer { request ->
            val path = request.path.orEmpty()
            when {
                path.startsWith("/api/v1/web/get_ruling_for_content/") -> json("{}", 429)
                path.startsWith("/graphql/query") -> json("{}", 403)
                else -> json("{}", 404)
            }
        }
        val thrown = runCatching { resolve(cookies = null) }.exceptionOrNull()
        assertTrue(thrown is java.io.IOException)
        // No query was sent with a made-up token while Instagram was only busy.
        assertEquals(2, server.requestCount)
    }

    @Test
    fun aDroppedConnectionWhileGettingTheVisitorTokenIsRetriedNotFailed() {
        answer { request ->
            if (request.path.orEmpty().startsWith("/api/v1/web/get_ruling_for_content/")) {
                MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)
            } else json("{}", 404)
        }
        val thrown = runCatching { resolve(cookies = null) }.exceptionOrNull()
        assertTrue(thrown is java.io.IOException)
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
        val cookie = request.getHeader("Cookie").orEmpty()
        assertTrue(cookie.contains("sessionid=SESSIONSECRET"))
        assertTrue(cookie.contains("csrftoken=CSRFSECRET"))
        // Every cookie the sign-in page had goes with it (owner's preview.74 test).
        assertTrue(cookie.contains("mid=MIDVALUE"))
        assertTrue(cookie.contains("ig_did=DEVICE"))
        assertEquals("CSRFSECRET", request.getHeader("X-CSRFToken"))
        assertEquals(IgSource.USER_AGENT, request.getHeader("User-Agent"))
        assertEquals(IgSource.WEB_APP_ID, request.getHeader("X-IG-App-ID"))
    }

    @Test
    fun signedInTheWebRoutesGoOutAsTheBrowserThatMadeTheSignIn() {
        val phone = "Mozilla/5.0 (Linux; Android 15; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Mobile Safari/537.36"
        answer { request ->
            if (request.path.orEmpty().startsWith("/graphql/query") && request.getHeader("Cookie").orEmpty().contains("sessionid")) {
                json(GQL_REEL)
            } else json("{}", 404)
        }
        val found = runBlocking { IgSource(OkHttpClient(), base(), session, base(), phone).resolve("C1aBcDeFgHi") }
        assertEquals("https://cdn.example/reel.mp4", (found as IgResolution.Found).media.single().url)
        val web = server.takeRequest()
        assertEquals(phone, web.getHeader("User-Agent"))
        assertEquals(IgSource.MOBILE_WEB_APP_ID, web.getHeader("X-IG-App-ID"))
        assertEquals(IgSource.APP_USER_AGENT, server.takeRequest().getHeader("User-Agent"))
        val query = server.takeRequest()
        assertTrue(query.path.orEmpty().startsWith("/graphql/query"))
        assertEquals(phone, query.getHeader("User-Agent"))
    }

    @Test
    fun aSignInSavedBeforePreview75AsksToBeMadeAgain() {
        answer { json("{}", 404) }
        val failed = resolve(cookies = oldSession) as IgResolution.Failed
        assertEquals(IgError.SESSION_EXPIRED, failed.error)
        assertTrue(failed.message.contains("old sign-in"))
        assertTrue(IgModel.asksForSignIn(failed.message))
    }

    @Test
    fun signedInTheAppHostIsAskedWhenTheWebHostRefuses() {
        val app = MockWebServer().apply { start() }
        try {
            app.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = json(V1_CAROUSEL)
            }
            answer { json("{}", 404) }
            val result = runBlocking {
                IgSource(OkHttpClient(), base(), session, app.url("/").toString().trimEnd('/')).resolve("C1aBcDeFgHi")
            }
            assertEquals(3, (result as IgResolution.Found).media.size)
            assertEquals(1, server.requestCount)
            assertEquals(1, app.requestCount)
            val request = app.takeRequest()
            assertTrue(request.getHeader("Cookie").orEmpty().contains("sessionid=SESSIONSECRET"))
            assertTrue(request.getHeader("Cookie").orEmpty().contains("mid=MIDVALUE"))
            // Asked the way Instagram's own app asks, not with a computer browser's name (preview.73 test).
            assertEquals(IgSource.APP_USER_AGENT, request.getHeader("User-Agent"))
            assertEquals(IgSource.IPHONE_APP_ID, request.getHeader("X-IG-App-ID"))
            assertEquals("4242", request.getHeader("IG-Intended-User-ID"))
            assertNull(request.getHeader("Origin"))
        } finally {
            app.shutdown()
        }
    }

    @Test
    fun aWebPageInPlaceOfTheMediaInfoFallsBackToThePostQueryWithTheSession() {
        answer { request ->
            val path = request.path.orEmpty()
            when {
                path.startsWith("/api/v1/media/") -> json("<!DOCTYPE html><html><a href=\"/accounts/login/\">Log in</a></html>")
                path.startsWith("/graphql/query") -> json(GQL_REEL)
                else -> json("{}", 404)
            }
        }
        val found = resolve(cookies = session) as IgResolution.Found
        assertEquals("https://cdn.example/reel.mp4", found.media.single().url)
        server.takeRequest()
        server.takeRequest()
        val query = server.takeRequest()
        assertTrue(query.path.orEmpty().startsWith("/graphql/query"))
        assertTrue(query.getHeader("Cookie").orEmpty().contains("sessionid=SESSIONSECRET"))
        assertEquals("CSRFSECRET", query.getHeader("X-CSRFToken"))
        assertEquals("html login", IgModel.notJsonCode("<html><a href=\"/accounts/login/\"></a></html>"))
        assertEquals("html", IgModel.notJsonCode("<html></html>"))
        assertEquals("not json", IgModel.notJsonCode("oops"))
    }

    @Test
    fun signedInAPostEveryRouteRefusesSaysBlockedNotSignIn() {
        answer { json("{}", 403) }
        val failed = resolve(cookies = session) as IgResolution.Failed
        assertEquals(IgError.BLOCKED, failed.error)
        assertTrue(failed.message.contains("info 403"))
        assertFalse(IgModel.asksForSignIn(failed.message))
    }

    @Test
    fun anAppReplyThatIsNotAPostFallsBackToTheWebInfoAndSaysWhyItFailed() {
        answer { request ->
            val path = request.path.orEmpty()
            when {
                path.startsWith("/api/v1/media/") && request.getHeader("User-Agent") != IgSource.APP_USER_AGENT ->
                    json("""{"message":"useragent mismatch","status":"fail"}""")
                path.startsWith("/api/v1/media/") -> json(V1_CAROUSEL)
                else -> json("{}", 500)
            }
        }
        val found = resolve(cookies = session) as IgResolution.Found
        assertEquals(3, found.media.size)
        assertEquals(2, server.requestCount)
        val reason = IgModel.parse("""{"message":"useragent mismatch","status":"fail"}""", true) as IgResolution.Failed
        assertEquals("shape useragent mismatch", reason.code)
        val odd = IgModel.parse("""{"message":"<b>https://x.example/?t=SECRET</b> and a very long tail of words","status":"fail"}""", true) as IgResolution.Failed
        assertFalse(odd.code.orEmpty().contains("/"))
        assertFalse(odd.code.orEmpty().contains("<"))
        assertTrue(odd.code.orEmpty().length <= "shape ".length + 32)
        assertEquals("shape", (IgModel.parse("""{"status":"ok"}""", true) as IgResolution.Failed).code)
    }

    @Test
    fun aMovedWebQueryIsSentAgainAsTheWebSitesPostWithTheSession() {
        answer { request ->
            val path = request.path.orEmpty()
            when {
                path.startsWith("/api/v1/media/") -> json("""{"message":"useragent mismatch","status":"fail"}""")
                path.startsWith("/graphql/query") && request.method == "GET" ->
                    MockResponse().setResponseCode(302).setHeader("Location", "/p/C1aBcDeFgHi/?token=SECRET")
                path.startsWith("/graphql/query") && request.method == "POST" -> json(GQL_REEL)
                else -> json("{}", 404)
            }
        }
        val found = resolve(cookies = session) as IgResolution.Found
        assertEquals("https://cdn.example/reel.mp4", found.media.single().url)
        repeat(3) { server.takeRequest() }
        val post = server.takeRequest()
        assertEquals("POST", post.method)
        assertEquals("/graphql/query", post.path)
        val form = post.body.readUtf8()
        assertTrue(form.contains("doc_id=${IgSource.DOC_IDS.first()}"))
        assertTrue(form.contains("C1aBcDeFgHi"))
        assertTrue(post.getHeader("Cookie").orEmpty().contains("sessionid=SESSIONSECRET"))
        assertEquals("CSRFSECRET", post.getHeader("X-CSRFToken"))
    }

    @Test
    fun aRedirectThatIsNotALogInSaysWhereItPointedButNeverTheAddress() {
        answer { request ->
            if (request.path.orEmpty().startsWith("/graphql/query")) {
                MockResponse().setResponseCode(302).setHeader("Location", "/p/C1aBcDeFgHi/?token=SECRET")
            } else json("{}", 404)
        }
        val failed = resolve(cookies = session) as IgResolution.Failed
        assertTrue(failed.message, failed.message.contains("gql 302 to p"))
        assertFalse(failed.message.contains("SECRET"))
        val request = okhttp3.Request.Builder().url("https://www.instagram.com/graphql/query/").build()
        assertEquals("to /", IgSource.redirectHint(request, "https://www.instagram.com/"))
        assertEquals("elsewhere", IgSource.redirectHint(request, "https://evil.example/p/x/"))
        assertEquals("to nowhere", IgSource.redirectHint(request, ""))
    }

    @Test
    fun visitorCookiesKeepOnlyPlainValuesAndNeverASession() {
        assertEquals("csrftoken" to "abc123", IgSource.visitorCookie("csrftoken=abc123; Path=/; Secure"))
        assertEquals("mid" to "Z-1_a.b", IgSource.visitorCookie("mid=\"Z-1_a.b\"; Path=/"))
        assertNull(IgSource.visitorCookie("sessionid=SECRET; Path=/"))
        assertNull(IgSource.visitorCookie("ds_user_id=1; Path=/"))
        assertNull(IgSource.visitorCookie("csrftoken=\"\"; expires=Thu"))
        assertNull(IgSource.visitorCookie("bad name=x"))
        assertNull(IgSource.visitorCookie("rur=a,b"))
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
        // Every call went to the local server; none followed the redirect elsewhere:
        // app info, web info, the post query with the session as GET and as POST,
        // two visitor-token calls, the visitor query, the page.
        assertEquals(8, server.requestCount)
    }

    @Test
    fun theSealedSessionRoundTripsAndOnlyTheSessionCookiesAreRead() {
        val cookies = IgSessionStore.fromCookieHeader("mid=x; csrftoken=TOKEN; sessionid=SESSION; ds_user_id=99; rur=y")
        assertEquals(IgCookies("SESSION", "TOKEN", "99", "mid=x; rur=y"), cookies)
        assertFalse(cookies.toString().contains("SESSION"))
        assertNull(IgSessionStore.fromCookieHeader("csrftoken=TOKEN; mid=x"))
        // Instagram's own quoted values are kept as sent; spaces, commas and empty values are not.
        val quoted = IgSessionStore.fromCookieHeader(
            "rur=\"CLN\\05499\\0541700000000:01f\"; bad name=x; list=a,b; gone=\"\"; csrftoken=T; sessionid=S",
        )
        assertEquals("rur=\"CLN\\05499\\0541700000000:01f\"", quoted!!.browserCookies)
        val box = object : SecretBox {
            override fun seal(plain: ByteArray) = plain.reversedArray()
            override fun open(sealed: ByteArray) = sealed.reversedArray()
        }
        val store = IgSessionStore(org.robolectric.RuntimeEnvironment.getApplication(), box)
        store.save(cookies!!)
        assertEquals(cookies, store.load())
        // The browser name the sign-in used is kept with it (Codex review on PR #156).
        val withAgent = cookies.copy(userAgent = "Mozilla/5.0 (Linux; Android 16; wv) Chrome/159.0")
        store.save(withAgent)
        assertEquals(withAgent, store.load())
        assertFalse(withAgent.toString().contains("Mozilla"))
        // A sign-in saved before preview.75 (three lines) still opens, with no browser cookies.
        val prefs = org.robolectric.RuntimeEnvironment.getApplication()
            .getSharedPreferences(IgSessionStore.PREFS, android.content.Context.MODE_PRIVATE)
        val old = box.seal("S\nT\n7".toByteArray(Charsets.UTF_8))
        prefs.edit().putString(IgSessionStore.KEY, android.util.Base64.encodeToString(old, android.util.Base64.NO_WRAP)).commit()
        assertEquals(IgCookies("S", "T", "7"), store.load())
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
