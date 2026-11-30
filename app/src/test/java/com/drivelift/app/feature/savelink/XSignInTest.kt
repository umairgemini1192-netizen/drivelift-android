package com.drivelift.app.feature.savelink

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The X sign-in: what is kept, how it is sealed, what is sent where, and how each answer reads. */
@RunWith(RobolectricTestRunner::class)
class XSignInTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: MockWebServer

    /** A test-only stand-in for Keystore: the bytes are not readable as plain text. */
    private class ReversibleBox : SecretBox {
        override fun seal(plain: ByteArray): ByteArray = byteArrayOf(7) + plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
        override fun open(sealed: ByteArray): ByteArray? =
            if (sealed.isEmpty() || sealed[0] != 7.toByte()) null
            else sealed.copyOfRange(1, sealed.size).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        context.getSharedPreferences(XSessionStore.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun onlyTheTwoSessionCookiesAreKeptAndTheyAreSealed() {
        val store = XSessionStore(context, ReversibleBox())
        store.save(XCookies("AUTHSECRET", "CSRFSECRET"))
        assertEquals(XCookies("AUTHSECRET", "CSRFSECRET"), store.load())
        assertTrue(store.isSignedIn())
        val raw = context.getSharedPreferences(XSessionStore.PREFS, Context.MODE_PRIVATE).all.values.joinToString()
        assertTrue(!raw.contains("AUTHSECRET") && !raw.contains("CSRFSECRET"))
        store.signOut()
        assertNull(store.load())
        assertTrue(!store.isSignedIn())
    }

    @Test
    fun aSavedCopyThatCannotBeOpenedMeansSignedOut() {
        val store = XSessionStore(context, object : SecretBox {
            override fun seal(plain: ByteArray) = plain
            override fun open(sealed: ByteArray): ByteArray? = null
        })
        store.save(XCookies("a", "b"))
        assertNull(store.load())
    }

    @Test
    fun cookiesAreReadOnlyWhenBothSessionCookiesArePresent() {
        assertEquals(
            XCookies("abc", "def"),
            XSessionStore.fromCookieHeader("guest_id=1; auth_token=abc; ct0=def; lang=en"),
        )
        assertNull(XSessionStore.fromCookieHeader("auth_token=abc"))
        assertNull(XSessionStore.fromCookieHeader("auth_token=; ct0=def"))
        assertNull(XSessionStore.fromCookieHeader(null))
    }

    @Test
    fun onlyXAddressesAreAllowedInTheSignInPage() {
        assertTrue(isXAddress("https://x.com/i/flow/login"))
        assertTrue(isXAddress("https://twitter.com/login"))
        assertTrue(!isXAddress("https://accounts.google.com/signin"))
        assertTrue(!isXAddress("https://x.com.evil.example/login"))
        assertTrue(!isXAddress("http://x.com/login"))
    }

    @Test
    fun theStatusFormatReadsPicturesAndTheBestVideo() {
        val media = (XModel.parseStatus(STATUS_WITH_PHOTO_AND_VIDEO) as XResolution.Found).media
        assertEquals(
            listOf("https://pbs.twimg.com/media/PIC.jpg?name=orig", "https://video.twimg.com/a/vid/avc1/1280x720/best.mp4"),
            media.map { it.url },
        )
    }

    @Test
    fun everyLinkToOnePostIsStoredUnderOneAddress() {
        assertEquals(
            XModel.canonical("1234567890123"),
            XModel.canonical(XModel.postId("https://twitter.com/a/status/1234567890123")!!),
        )
        assertEquals(
            XModel.postId("https://x.com/b/status/1234567890123"),
            XModel.postId(XModel.canonical("1234567890123")),
        )
    }

    @Test
    fun userAgentLooksLikePlainMobileChromeAndCarriesNoSecrets() {
        val webView = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/UQ1A.231205.015; wv) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Version/4.0 Chrome/120.0.6099.230 Mobile Safari/537.36"
        val built = XWebUserAgent.build(webView)
        assertTrue(built.startsWith("Mozilla/5.0 (Linux; Android 14; Pixel 8)"))
        assertTrue(built.contains("Chrome/120.0.6099.230 Mobile Safari/537.36"))
        for (marker in listOf("wv", "Version/", "Build/", "DriveLift", "auth_token", "ct0")) {
            assertTrue("user agent must not contain $marker: $built", !built.contains(marker))
        }
        // Anything that is not a Chrome-based string falls back to a generic one, never to the odd input.
        for (odd in listOf(null, "", "curl/8.0", "Mozilla/5.0 (X11) Gecko/20100101 Firefox/120.0")) {
            val fallback = XWebUserAgent.build(odd)
            assertTrue(fallback.contains("Chrome/") && !fallback.contains("wv") && !fallback.contains("Version/"))
        }
    }

    @Test
    fun signInAlsoAllowsXApiAddressesButNotLookalikes() {
        assertTrue(isXAddress("https://api.x.com/1.1/onboarding/task.json"))
        assertTrue(!isXAddress("https://x.com.evil.example/login"))
        assertTrue(!isXAddress(null))
    }

    @Test
    fun savedVideoIsFoundInTheMediaListByTheIdInItsAddress() {
        fun item(id: Long) = com.drivelift.app.data.MediaItem(
            id = id, uri = android.net.Uri.parse("content://media/external/video/media/$id"), name = "clip$id.mp4",
            size = 1, mime = "video/mp4", dateTakenMs = 0, dateModifiedMs = 0, bucketId = 7, bucketName = "DriveLift",
            relativePath = "Movies/DriveLift/", isVideo = true, durationMs = 1000,
        )
        val media = listOf(item(11), item(42))
        assertEquals(42L, savedMediaItem("content://media/external/video/media/42", media)?.id)
        assertNull(savedMediaItem("content://media/external/video/media/99", media))
        assertNull(savedMediaItem(null, media))
        assertNull(savedMediaItem("content://other/not-a-number", media))
    }

    private companion object {
        const val STATUS_WITH_VIDEO = """{"id_str":"2127177496428785743","extended_entities":{"media":[
            {"type":"video","video_info":{"variants":[
              {"content_type":"application/x-mpegURL","url":"https://video.twimg.com/a/pl/master.m3u8"},
              {"bitrate":256000,"content_type":"video/mp4","url":"https://video.twimg.com/a/vid/avc1/480x270/low.mp4"},
              {"bitrate":2176000,"content_type":"video/mp4","url":"https://video.twimg.com/a/vid/avc1/1280x720/best.mp4"}
            ]}}]}}"""

        const val STATUS_WITH_PHOTO_AND_VIDEO = """{"id_str":"5","extended_entities":{"media":[
            {"type":"photo","media_url_https":"https://pbs.twimg.com/media/PIC.jpg"},
            {"type":"video","video_info":{"variants":[
              {"bitrate":2176000,"content_type":"video/mp4","url":"https://video.twimg.com/a/vid/avc1/1280x720/best.mp4"}
            ]}}]}}"""
    }
}
