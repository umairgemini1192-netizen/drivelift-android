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
 * Owner request, 13 December 2026: a Facebook saver beside the X and Instagram ones. Links, the
 * HD video with sound, every large picture of a photo post, public posts without a sign-in, other
 * posts through the sealed session, and the session sent to Facebook only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FbSaverTest {
    private lateinit var server: MockWebServer
    private val session = FbCookies("100042", "XSSECRET")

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

    private fun page(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setBody(body)

    private fun resolve(cookies: FbCookies?, link: String = "https://www.facebook.com/reel/1234567890/"): FbResolution =
        runBlocking { FbSource(OkHttpClient(), base(), cookies).resolve(link) }

    // ---------------------------------------------------------------- links

    @Test
    fun reelVideoPostPhotoAndShareLinksAreFacebookPosts() {
        val links = listOf(
            "https://www.facebook.com/reel/1234567890/?mibextid=abc",
            "https://m.facebook.com/reel/1234567890",
            "https://www.facebook.com/watch/?v=1234567890",
            "https://www.facebook.com/somepage/videos/1234567890/",
            "https://web.facebook.com/somepage/videos/a-title/1234567890/",
            "https://www.facebook.com/somepage/posts/pfbid0abcDEF123/",
            "https://www.facebook.com/permalink.php?story_fbid=987&id=654",
            "https://www.facebook.com/photo/?fbid=555&set=a.1",
            "https://www.facebook.com/groups/42/permalink/777/",
            "https://www.facebook.com/share/r/AbCdEf12/",
            "https://www.facebook.com/share/v/AbCdEf12/",
            "https://fb.watch/AbC_12dEf/",
        )
        for (link in links) {
            assertEquals(link, LinkKind.FACEBOOK_POST, SaveLinkModel.classify(link))
        }
        assertEquals(LinkKind.UNKNOWN_MEDIA, SaveLinkModel.classify("https://www.facebook.com/"))
        assertEquals(LinkKind.UNKNOWN_MEDIA, SaveLinkModel.classify("https://www.facebook.com/somepage"))
        assertEquals(LinkKind.UNKNOWN_MEDIA, SaveLinkModel.classify("https://www.facebook.com/permalink.php?id=654"))
        assertFalse(FbModel.isPostLink("https://notfacebook.com/reel/1234567890/"))
    }

    @Test
    fun everyLinkToOneReelOrVideoIsStoredUnderOneAddress() {
        assertEquals("https://www.facebook.com/reel/1234567890/", FbModel.canonical("https://m.facebook.com/reel/1234567890?mibextid=x"))
        assertEquals("https://www.facebook.com/watch/?v=1234567890", FbModel.canonical("https://www.facebook.com/page/videos/1234567890/"))
        assertEquals("https://www.facebook.com/watch/?v=1234567890", FbModel.canonical("https://web.facebook.com/watch?v=1234567890&ref=sharing"))
        assertEquals(
            "https://www.facebook.com/permalink.php?story_fbid=987&id=654",
            FbModel.canonical("https://m.facebook.com/permalink.php?story_fbid=987&id=654&mibextid=q"),
        )
        assertEquals("https://fb.watch/AbC_12dEf/", FbModel.canonical("https://fb.watch/AbC_12dEf/"))
        assertEquals("Facebook reel 1234567890", FbModel.displayName("https://www.facebook.com/reel/1234567890/"))
        assertEquals("Facebook video 1234567890", FbModel.displayName("https://www.facebook.com/watch/?v=1234567890"))
    }

    // ---------------------------------------------------------------- page

    @Test
    fun theHdVideoWithSoundIsChosenAndItsAddressDecoded() {
        val found = FbModel.parsePage(REEL_PAGE, signedIn = false, videoId = "1234567890") as FbResolution.Found
        val video = found.media.single()
        assertEquals(MediaKind.VIDEO, video.kind)
        assertEquals("https://video.fbcdn.example/v/hd.mp4?a=1&b=2", video.url)
    }

    @Test
    fun onAReelPageWithOtherReelsTheNamedOneIsKept() {
        val found = FbModel.parsePage(REEL_PAGE, signedIn = false, videoId = "999000111") as FbResolution.Found
        assertEquals("https://video.fbcdn.example/v/other-hd.mp4", found.media.single().url)
    }

    @Test
    fun withoutAnHdFileTheSdFileIsSaved() {
        val html = """<script>{"id":"5","playable_url":"https:\/\/video.fbcdn.example\/sd.mp4","playable_url_quality_hd":null}</script>"""
        val found = FbModel.parsePage(html, signedIn = false, videoId = "5") as FbResolution.Found
        assertEquals("https://video.fbcdn.example/sd.mp4", found.media.single().url)
    }

    @Test
    fun aPhotoPostKeepsEveryLargePictureOnceAndSkipsSmallOnes() {
        val found = FbModel.parsePage(PHOTO_PAGE, signedIn = false) as FbResolution.Found
        assertEquals(listOf("https://scontent.example/p1.jpg?x=1", "https://scontent.example/p2.jpg"), found.media.map { it.url })
        assertEquals(2048, found.media.first().width)
        assertTrue(found.media.all { it.kind == MediaKind.IMAGE })
    }

    @Test
    fun theOpenGraphPictureIsTheLastResort() {
        val html = """<head><meta property="og:image" content="https://scontent.example/og.jpg?a=1&amp;b=2" /></head>"""
        val found = FbModel.parsePage(html, signedIn = false) as FbResolution.Found
        assertEquals("https://scontent.example/og.jpg?a=1&b=2", found.media.single().url)
    }

    @Test
    fun aLogInPageAsksForTheSignInOrSaysTheSessionExpired() {
        val html = """<html><form id="login_form" action="/login/"></form></html>"""
        assertEquals(FbError.NEEDS_SIGN_IN, (FbModel.parsePage(html, signedIn = false) as FbResolution.Failed).error)
        assertEquals(FbError.SESSION_EXPIRED, (FbModel.parsePage(html, signedIn = true) as FbResolution.Failed).error)
        assertTrue(FbModel.asksForSignIn(FbResolution.Failed(FbError.NEEDS_SIGN_IN, "login form").message))
    }

    // ---------------------------------------------------------------- routes

    @Test
    fun aPublicReelSavesWithoutASessionAndSendsNoCookies() {
        answer { page(REEL_PAGE) }
        val found = resolve(cookies = null) as FbResolution.Found
        assertEquals("https://video.fbcdn.example/v/hd.mp4?a=1&b=2", found.media.single().url)
        val request = server.takeRequest()
        assertEquals("/reel/1234567890/", request.path)
        assertNull(request.getHeader("Cookie"))
        assertEquals(FbSource.DESKTOP_USER_AGENT, request.getHeader("User-Agent"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun signedInTheSessionGoesWithTheRequestAndRedirectsOnTheSameSiteAreFollowed() {
        answer { request ->
            when (request.path) {
                "/share/r/AbCdEf12/" -> MockResponse().setResponseCode(302).setHeader("Location", "/reel/1234567890/")
                "/reel/1234567890/" -> page(REEL_PAGE)
                else -> page("", 404)
            }
        }
        val found = resolve(cookies = session, link = "https://www.facebook.com/share/r/AbCdEf12/") as FbResolution.Found
        assertEquals("https://video.fbcdn.example/v/hd.mp4?a=1&b=2", found.media.single().url)
        val first = server.takeRequest()
        val second = server.takeRequest()
        assertEquals("/reel/1234567890/", second.path)
        for (request in listOf(first, second)) {
            assertEquals("c_user=100042; xs=XSSECRET", request.getHeader("Cookie"))
        }
    }

    @Test
    fun aRedirectToTheLogInPageAsksForTheSignInAndNoOtherSiteIsVisited() {
        answer { MockResponse().setResponseCode(302).setHeader("Location", "https://www.facebook.com/login/?next=x") }
        val failed = resolve(cookies = null) as FbResolution.Failed
        assertEquals(FbError.NEEDS_SIGN_IN, failed.error)
        // The desktop and the phone attempt each asked once; the log-in page was never opened.
        assertEquals(2, server.requestCount)
    }

    @Test
    fun aRedirectToAnotherSiteIsNotFollowedSoTheSessionStaysWithFacebook() {
        answer { MockResponse().setResponseCode(302).setHeader("Location", "https://evil.example/steal") }
        val failed = resolve(cookies = session) as FbResolution.Failed
        assertEquals(FbError.SITE_CHANGED, failed.error)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun theSealedSessionRoundTripsAndOnlyTheSessionCookiesAreRead() {
        val cookies = FbSessionStore.fromCookieHeader("datr=a; sb=b; c_user=100042; xs=12%3AabC; fr=z")
        assertEquals(FbCookies("100042", "12%3AabC"), cookies)
        assertNull(FbSessionStore.fromCookieHeader("datr=a; c_user=100042"))
        assertNull(FbSessionStore.fromCookieHeader("c_user=100042; xs=deleted"))
        val box = object : SecretBox {
            override fun seal(plain: ByteArray) = plain.reversedArray()
            override fun open(sealed: ByteArray) = sealed.reversedArray()
        }
        val store = FbSessionStore(org.robolectric.RuntimeEnvironment.getApplication(), box)
        store.save(cookies!!)
        assertEquals(cookies, store.load())
        store.signOut()
        assertNull(store.load())
    }

    companion object {
        private val REEL_PAGE = """
            <html><head><meta property="og:video" content="https://video.fbcdn.example/og.mp4" /></head><body>
            <script type="application/json">{"video":{"id":"1234567890","videoDeliveryLegacyFields":{
            "browser_native_sd_url":"https:\/\/video.fbcdn.example\/v\/sd.mp4",
            "browser_native_hd_url":"https:\/\/video.fbcdn.example\/v\/hd.mp4?a=1&b=2"}}}</script>
            <script type="application/json">{"video":{"id":"999000111","videoDeliveryLegacyFields":{
            "browser_native_sd_url":"https:\/\/video.fbcdn.example\/v\/other-sd.mp4",
            "browser_native_hd_url":"https:\/\/video.fbcdn.example\/v\/other-hd.mp4"}}}</script>
            </body></html>
        """.trimIndent()

        private val PHOTO_PAGE = """
            <script>{"actor":{"profile_picture":{"image":{"uri":"https:\/\/scontent.example\/avatar.jpg","width":40,"height":40}}},
            "viewer_image":{"height":1536,"width":2048,"uri":"https:\/\/scontent.example\/p1.jpg?x=1"},
            "viewer_image":{"uri":"https:\/\/scontent.example\/p1.jpg?x=2","width":640,"height":480},
            "viewer_image":{"height":1080,"width":1080,"uri":"https:\/\/scontent.example\/p2.jpg"},
            "viewer_image":{"height":64,"width":64,"uri":"https:\/\/scontent.example\/icon.png"}}</script>
        """.trimIndent()
    }
}
