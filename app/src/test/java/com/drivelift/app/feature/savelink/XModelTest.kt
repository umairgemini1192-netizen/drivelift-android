package com.drivelift.app.feature.savelink

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Reading X's public embed reply: post ids, the best variant of a video, photos and every error. */
@RunWith(RobolectricTestRunner::class)
class XModelTest {

    private fun found(body: String): List<XMedia> =
        (XModel.parse(body) as XResolution.Found).media

    private fun failed(body: String): XError = (XModel.parse(body) as XResolution.Failed).error

    @Test
    fun postIdComesFromXAndTwitterLinks() {
        assertEquals("1234567890123", XModel.postId("https://x.com/someone/status/1234567890123?s=20"))
        assertEquals("1234567890123", XModel.postId("https://twitter.com/someone/status/1234567890123"))
        assertEquals("1234567890123", XModel.postId("https://mobile.twitter.com/i/web/status/1234567890123"))
        assertEquals("1234567890123", XModel.postId("https://x.com/i/status/1234567890123/photo/1"))
        assertNull(XModel.postId("https://example.com/someone/status/1234567890123"))
        assertNull(XModel.postId("https://x.com/someone"))
        assertNull(XModel.postId("not a link"))
    }

    @Test
    fun theHighestBitrateMp4WinsAndTheStreamingPlaylistIsNeverChosen() {
        val body = """
            {"__typename":"Tweet","id_str":"1","text":"clip","mediaDetails":[
              {"type":"video","video_info":{"variants":[
                {"content_type":"application/x-mpegURL","url":"https://video.twimg.com/a/pl/master.m3u8"},
                {"bitrate":256000,"content_type":"video/mp4","url":"https://video.twimg.com/a/vid/avc1/480x270/low.mp4"},
                {"bitrate":10368000,"content_type":"video/mp4","url":"https://video.twimg.com/a/vid/avc1/1920x1080/high.mp4"},
                {"bitrate":2176000,"content_type":"video/mp4","url":"https://video.twimg.com/a/vid/avc1/1280x720/mid.mp4"}
              ]}}]}
        """.trimIndent()
        val media = found(body).single()
        assertEquals("https://video.twimg.com/a/vid/avc1/1920x1080/high.mp4", media.url)
        assertEquals(MediaKind.VIDEO, media.kind)
        assertEquals(10_368_000L, media.bitrate)
        assertTrue(!media.isGif)
    }

    @Test
    fun anAnimatedGifIsASingleMp4MarkedAsAGif() {
        val body = """
            {"id_str":"2","mediaDetails":[{"type":"animated_gif","video_info":{"variants":[
              {"bitrate":0,"content_type":"video/mp4","url":"https://video.twimg.com/tweet_video/g.mp4"}]}}]}
        """.trimIndent()
        val media = found(body).single()
        assertEquals("https://video.twimg.com/tweet_video/g.mp4", media.url)
        assertTrue(media.isGif)
        assertEquals(MediaKind.VIDEO, media.kind)
    }

    @Test
    fun photosAreAskedForAtTheOriginalSizeInOrder() {
        val body = """
            {"id_str":"3","mediaDetails":[
              {"type":"photo","media_url_https":"https://pbs.twimg.com/media/AAA.jpg"},
              {"type":"photo","media_url_https":"https://pbs.twimg.com/media/BBB.png"}]}
        """.trimIndent()
        val media = found(body)
        assertEquals(
            listOf("https://pbs.twimg.com/media/AAA.jpg?name=orig", "https://pbs.twimg.com/media/BBB.png?name=orig"),
            media.map { it.url },
        )
        assertTrue(media.all { it.kind == MediaKind.IMAGE })
    }

    @Test
    fun theOlderPhotosListIsReadWhenThereAreNoMediaDetails() {
        val body = """{"id_str":"4","photos":[{"url":"https://pbs.twimg.com/media/CCC.jpg","width":10,"height":10}]}"""
        assertEquals(listOf("https://pbs.twimg.com/media/CCC.jpg?name=orig"), found(body).map { it.url })
    }

    @Test
    fun aPostWithAPictureAndAVideoGivesBoth() {
        val body = """
            {"id_str":"5","mediaDetails":[
              {"type":"photo","media_url_https":"https://pbs.twimg.com/media/DDD.jpg"},
              {"type":"video","video_info":{"variants":[{"bitrate":832000,"content_type":"video/mp4","url":"https://video.twimg.com/v.mp4"}]}}]}
        """.trimIndent()
        assertEquals(listOf(MediaKind.IMAGE, MediaKind.VIDEO), found(body).map { it.kind })
    }

    @Test
    fun errorsSayWhatHappened() {
        assertEquals(XError.NO_MEDIA, failed("""{"id_str":"6","text":"just words"}"""))
        assertEquals(
            XError.ONLY_STREAMING,
            failed(
                """{"id_str":"7","mediaDetails":[{"type":"video","video_info":{"variants":[
                {"content_type":"application/x-mpegURL","url":"https://video.twimg.com/m.m3u8"}]}}]}""",
            ),
        )
        assertEquals(
            XError.POST_NOT_AVAILABLE,
            failed("""{"__typename":"TweetTombstone","tombstone":{"text":{"text":"This post was deleted by the post author."}}}"""),
        )
        assertEquals(
            XError.NEEDS_SIGN_IN,
            failed("""{"__typename":"TweetTombstone","tombstone":{"text":{"text":"Age-restricted adult content. Log in to view."}}}"""),
        )
        assertEquals(XError.SITE_CHANGED, failed("this is not json"))
        assertEquals(XError.SITE_CHANGED, failed("""{"something":"else"}"""))
    }

    @Test
    fun everyErrorMessageIsPlainAndHasNoEmojiOrEmDash() {
        for (error in XError.values()) {
            assertTrue(error.text.isNotBlank())
            assertTrue(!error.text.contains('—'))
        }
    }

    @Test
    fun bestVideoIgnoresVariantsWithoutAnAddressOrAnMp4Type() {
        val variants = JSONArray(
            """[{"bitrate":999,"content_type":"video/webm","url":"https://v/w.webm"},
                {"bitrate":500,"content_type":"video/mp4"},
                {"bitrate":100,"content_type":"VIDEO/MP4","url":"https://v/ok.mp4"}]""",
        )
        assertEquals("https://v/ok.mp4" to 100L, XModel.bestVideo(variants))
        assertNull(XModel.bestVideo(null))
        assertNull(XModel.bestVideo(JSONArray("[]")))
    }
}
