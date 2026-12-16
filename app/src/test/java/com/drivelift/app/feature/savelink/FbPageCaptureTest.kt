package com.drivelift.app.feature.savelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Owner's preview.80 test (16 December 2026): signed in, a Facebook post saved nothing ("desktop no
 * media, phone no media"). The post is now read from what Facebook's own page loads in a web view
 * nobody sees, like Instagram's since preview.77. These check what is taken from that page's texts.
 */
class FbPageCaptureTest {
    private val reelData = """
        {"data":{"video":{"id":"1234567890","videoDeliveryResponseFragment":{"videoDeliveryResponseResult":{
        "progressive_urls":[
        {"progressive_url":"https:\/\/video.fbcdn.example\/v\/sd.mp4","failure_reason":null,"metadata":{"quality":"SD"}},
        {"progressive_url":"https:\/\/video.fbcdn.example\/v\/hd.mp4","failure_reason":null,"metadata":{"quality":"HD"}}
        ]}}}}}
    """.trimIndent()

    private val otherReel = reelData.replace("1234567890", "555000111").replace("/hd.mp4", "/other-hd.mp4")

    private val coverPicture = """{"__typename":"Photo","id":"9","image":{"uri":"https:\/\/scontent.fbcdn.example\/p\/cover.jpg","width":1080,"height":1920}}"""

    @Test
    fun aVideoIsTakenAsSoonAsItArrives() {
        val found = FbPageCapture.findIn(listOf(reelData), "1234567890", null, done = false)!!
        assertEquals(listOf("https://video.fbcdn.example/v/hd.mp4"), found.media.map { it.url })
        assertEquals(MediaKind.VIDEO, found.media.single().kind)
    }

    /** Codex review: a smaller file sent first does not end the read before the HD one arrives. */
    @Test
    fun anSdFileWaitsForTheHdFileUntilThePageIsDone() {
        val sdOnly = reelData.replace("\"quality\":\"HD\"", "\"quality\":\"SD2\"").replace("hd.mp4", "sd2.mp4")
        assertNull(FbPageCapture.findIn(listOf(sdOnly), "1234567890", null, done = false))
        val both = FbPageCapture.findIn(listOf(sdOnly, reelData), "1234567890", null, done = false)!!
        assertEquals("https://video.fbcdn.example/v/hd.mp4", both.media.single().url)
        val onlySd = FbPageCapture.findIn(listOf(sdOnly, FbPageCapture.DONE), "1234567890", null, done = true)!!
        assertEquals("https://video.fbcdn.example/v/sd.mp4", onlySd.media.single().url)
    }

    /** Codex review: one answer naming two videos; the other video's HD file is not this reel's. */
    @Test
    fun anotherVideosHdFileInTheSameAnswerIsNotTaken() {
        val mixed = """
            {"a":{"__typename":"Video","id":"1234567890","owner":{"id":"77700011"},"progressive_urls":[
            {"progressive_url":"https:\/\/video.fbcdn.example\/v\/mine-sd.mp4","failure_reason":null,"metadata":{"quality":"SD"}}]},
            "b":{"__typename":"Video","id":"555000111","progressive_urls":[
            {"progressive_url":"https:\/\/video.fbcdn.example\/v\/theirs-hd.mp4","failure_reason":null,"metadata":{"quality":"HD"}}]}}
        """.trimIndent()
        assertNull(FbModel.hdVideoIn(mixed, "1234567890"))
        assertNull(FbPageCapture.findIn(listOf(mixed), "1234567890", null, done = false))
        val done = FbPageCapture.findIn(listOf(mixed, FbPageCapture.DONE), "1234567890", null, done = true)!!
        assertEquals("https://video.fbcdn.example/v/mine-sd.mp4", done.media.single().url)
        // The same with the other video named by its videoId key.
        val keyed = mixed.replace("\"__typename\":\"Video\",\"id\":\"555000111\"", "\"videoId\":\"555000111\"")
        assertEquals("https://video.fbcdn.example/v/mine-sd.mp4", FbModel.videoIn(keyed, "1234567890")!!.url)
    }

    @Test
    fun theScriptKeepsAnswersThatShareTheirStart() {
        assertTrue(FbPageCapture.captureScript().contains("Math.imul"))
    }

    @Test
    fun theLinkedReelWinsOverOtherReelsOnThePage() {
        val found = FbPageCapture.findIn(listOf(otherReel, reelData), "1234567890", null, done = false)!!
        assertEquals("https://video.fbcdn.example/v/hd.mp4", found.media.single().url)
    }

    @Test
    fun picturesWaitForTheDoneMarkSoAVideoPostIsNotSavedAsItsCover() {
        assertNull(FbPageCapture.findIn(listOf(coverPicture), "1234567890", null, done = false))
        val later = FbPageCapture.findIn(listOf(coverPicture, reelData), "1234567890", null, done = false)!!
        assertEquals(MediaKind.VIDEO, later.media.single().kind)
        // A reel link whose page never sent its video gives nothing rather than the cover.
        assertNull(FbPageCapture.findIn(listOf(coverPicture, FbPageCapture.DONE), "1234567890", null, done = true))
    }

    @Test
    fun aPhotoPostGivesItsPictureOnceThePageIsDone() {
        val texts = listOf(coverPicture, FbPageCapture.DONE)
        assertTrue(FbPageCapture.isDone(texts))
        val found = FbPageCapture.findIn(texts, null, null, done = true)!!
        assertEquals(listOf("https://scontent.fbcdn.example/p/cover.jpg"), found.media.map { it.url })
        assertEquals(MediaKind.IMAGE, found.media.single().kind)
    }

    /** Codex review: video data that never names the linked reel is another reel's, not a save. */
    @Test
    fun anotherReelsVideoIsNeverSavedForTheLinkedReel() {
        assertNull(FbPageCapture.findIn(listOf(otherReel, FbPageCapture.DONE), "1234567890", null, done = true))
    }

    /** Codex review: photos sent in separate answers are all kept, and a photo link finds its own photo. */
    @Test
    fun picturesFromEverySentTextAreKeptAndALinkedPhotoIsFoundWherever() {
        val second = coverPicture.replace("\"id\":\"9\"", "\"id\":\"10\"").replace("cover.jpg", "second.jpg")
        val texts = listOf(coverPicture, second, FbPageCapture.DONE)
        assertEquals(
            listOf("https://scontent.fbcdn.example/p/cover.jpg", "https://scontent.fbcdn.example/p/second.jpg"),
            FbPageCapture.findIn(texts, null, null, done = true)!!.media.map { it.url },
        )
        assertEquals(
            listOf("https://scontent.fbcdn.example/p/second.jpg"),
            FbPageCapture.findIn(texts, null, "10", done = true)!!.media.map { it.url },
        )
    }

    /** Codex review: a photo link never saves a video the page loads beside the photo. */
    @Test
    fun aPhotoLinkNeverTakesAVideoLoadedBesideIt() {
        val photo = coverPicture.replace("\"id\":\"9\"", "\"id\":\"56\"").replace("cover.jpg", "photo56.jpg")
        assertNull(FbPageCapture.findIn(listOf(reelData, photo), null, "56", done = false))
        val found = FbPageCapture.findIn(listOf(reelData, photo, FbPageCapture.DONE), null, "56", done = true)!!
        assertEquals(listOf("https://scontent.fbcdn.example/p/photo56.jpg"), found.media.map { it.url })
        assertEquals(MediaKind.IMAGE, found.media.single().kind)
    }

    /** Codex review: the same picture sent small first and large later is saved at its larger size. */
    @Test
    fun theLargestSizeOfAPictureIsKeptAcrossAnswers() {
        val small = coverPicture.replace("cover.jpg", "cover.jpg?stp=s320").replace("\"width\":1080,\"height\":1920", "\"width\":320,\"height\":569")
        val large = coverPicture.replace("cover.jpg", "cover.jpg?stp=s1080")
        val found = FbPageCapture.findIn(listOf(small, large, FbPageCapture.DONE), null, null, done = true)!!
        assertEquals(listOf("https://scontent.fbcdn.example/p/cover.jpg?stp=s1080"), found.media.map { it.url })
    }

    /** Codex review: a photo link whose photo no text names takes no other photo, only the page's own tags. */
    @Test
    fun aPhotoLinkNeverTakesAnotherPhotoWhenItsOwnIsAbsent() {
        val other = coverPicture.replace("\"id\":\"9\"", "\"id\":\"999999\"")
        assertNull(FbPageCapture.findIn(listOf(other, FbPageCapture.DONE), null, "123456", done = true))
        val og = "<og><meta property=\"og:image\" content=\"https://scontent.fbcdn.example/p/og.jpg\">"
        assertEquals(
            listOf("https://scontent.fbcdn.example/p/og.jpg"),
            FbPageCapture.findIn(listOf(other, og, FbPageCapture.DONE), null, "123456", done = true)!!.media.map { it.url },
        )
    }

    @Test
    fun thePagesOpenGraphTagsAreTheLastResort() {
        val og = "<og><meta property=\"og:image\" content=\"https://scontent.fbcdn.example/p/og.jpg?a=1&amp;b=2\">"
        val found = FbPageCapture.findIn(listOf(og, FbPageCapture.DONE), null, null, done = true)!!
        assertEquals("https://scontent.fbcdn.example/p/og.jpg?a=1&b=2", found.media.single().url)
        val video = "<og><meta property=\"og:video\" content=\"https://video.fbcdn.example/v/og.mp4\">" +
            "<meta property=\"og:image\" content=\"https://scontent.fbcdn.example/p/og.jpg\">"
        assertEquals(MediaKind.VIDEO, FbPageCapture.findIn(listOf(video), null, null, done = true)!!.media.single().kind)
    }

    @Test
    fun aPageWithNothingGivesNothing() {
        assertNull(FbPageCapture.findIn(emptyList(), null, null, done = true))
        assertNull(FbPageCapture.findIn(listOf("{\"data\":{}}", FbPageCapture.DONE), "1", null, done = true))
    }

    @Test
    fun onlyFacebooksOwnHostsMayHandTextOver() {
        assertTrue(FbPageCapture.isPageHost("www.facebook.com"))
        assertTrue(FbPageCapture.isPageHost("m.facebook.com"))
        assertFalse(FbPageCapture.isPageHost("facebook.com.evil.example"))
        assertFalse(FbPageCapture.isPageHost("evilfacebook.com"))
        assertFalse(FbPageCapture.isPageHost(null))
    }

    @Test
    fun theScriptNamesItsChannelAndDoneMark() {
        val script = FbPageCapture.captureScript()
        assertTrue(script.contains(FbPageCapture.CHANNEL))
        assertTrue(script.contains(FbPageCapture.DONE))
        assertTrue(script.contains("progressive_url"))
        assertTrue(script.contains("'\"__typename\":\"Photo\"'"))
    }
}
