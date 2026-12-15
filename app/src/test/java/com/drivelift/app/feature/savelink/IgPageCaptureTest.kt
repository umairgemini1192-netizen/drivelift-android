package com.drivelift.app.feature.savelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Owner's phone tests of preview.72 to 76 (13 and 14 December 2026): every Instagram query built by
 * hand was turned away, while the same public reel played in a plain browser. DriveLift now reads
 * the post from what Instagram's own page received; these tests cover picking it out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IgPageCaptureTest {
    private val code = "DghNllfApL5"

    /** The shape of Instagram's page answer for a reel: the media info wrapped in its query name. */
    private val reelAnswer = """
        {"data":{"xdt_api__v1__media__shortcode__web_info":{"items":[{"code":"$code","pk":"1",
        "video_versions":[{"width":480,"height":854,"url":"https://scontent.cdninstagram.com/v/small.mp4"},
        {"width":720,"height":1280,"url":"https://scontent.cdninstagram.com/v/large.mp4"}],
        "image_versions2":{"candidates":[{"width":720,"height":1280,"url":"https://scontent.cdninstagram.com/v/cover.jpg"}]}}]}},
        "extensions":{"is_final":true}}
    """.trimIndent()

    @Test
    fun aReelInThePagesAnswerGivesTheLargestVideo() {
        val found = IgPageCapture.find(reelAnswer, code, signedIn = false)
        assertNotNull(found)
        assertEquals("https://scontent.cdninstagram.com/v/large.mp4", found!!.media.single().url)
        assertEquals(MediaKind.VIDEO, found.media.single().kind)
        assertEquals(720, found.media.single().width)
    }

    @Test
    fun anAnswerThatStartsWithInstagramsGuardIsRead() {
        assertNotNull(IgPageCapture.find("for (;;);$reelAnswer", code, signedIn = true))
    }

    @Test
    fun aPostDeepInsideAnEmbeddedPageBlockIsFound() {
        val block = """
            {"require":[["ScheduledServerJS","handle",null,[{"__bbox":{"require":[["RelayPrefetchedStreamCache","next",[],
            ["adp_PolarisPostRootQueryRelayPreloader",{"__bbox":{"complete":true,"result":$reelAnswer}}]]]}}]]]}
        """.trimIndent()
        val found = IgPageCapture.find(block, code, signedIn = false)
        assertEquals("https://scontent.cdninstagram.com/v/large.mp4", found!!.media.single().url)
    }

    @Test
    fun everySlideOfACarouselIsKept() {
        val carousel = """
            {"items":[{"code":"$code","carousel_media":[
            {"image_versions2":{"candidates":[{"width":1080,"height":1350,"url":"https://scontent.cdninstagram.com/v/a.jpg"}]}},
            {"video_versions":[{"width":720,"height":1280,"url":"https://scontent.cdninstagram.com/v/b.mp4"}]}]}]}
        """.trimIndent()
        val found = IgPageCapture.find(carousel, code, signedIn = true)
        assertEquals(listOf("https://scontent.cdninstagram.com/v/a.jpg", "https://scontent.cdninstagram.com/v/b.mp4"), found!!.media.map { it.url })
    }

    @Test
    fun theWebStylePostNodeIsReadToo() {
        val node = """
            {"data":{"xdt_shortcode_media":{"shortcode":"$code","is_video":true,
            "video_url":"https://scontent.cdninstagram.com/v/web.mp4","dimensions":{"width":720,"height":1280}}}}
        """.trimIndent()
        assertEquals("https://scontent.cdninstagram.com/v/web.mp4", IgPageCapture.find(node, code, signedIn = false)!!.media.single().url)
    }

    @Test
    fun anotherPostOnThePageIsNotTaken() {
        val other = reelAnswer.replace(code, "Dg48eHInX_q")
        assertNull(IgPageCapture.find(other, code, signedIn = false))
        // The page's "more posts" list names this post's code elsewhere, but has no files for it.
        assertNull(IgPageCapture.find("""{"related":[{"code":"Dg48eHInX_q","video_versions":[]}],"link":"/p/$code/"}""", code, signedIn = false))
    }

    /** Codex review: a reel's block with only its cover so far must not be saved as a picture. */
    @Test
    fun aVideoWithOnlyItsCoverSoFarIsNotTakenAndTheFullAnswerIsLaterOn() {
        val coverOnly = """
            {"items":[{"code":"$code","media_type":2,"product_type":"clips",
            "image_versions2":{"candidates":[{"width":720,"height":1280,"url":"https://scontent.cdninstagram.com/v/cover.jpg"}]}}]}
        """.trimIndent()
        assertNull(IgPageCapture.find(coverOnly, code, signedIn = false))
        val found = IgPageCapture.findIn(listOf(coverOnly, reelAnswer), code, signedIn = false)
        assertEquals(MediaKind.VIDEO, found!!.media.single().kind)
    }

    @Test
    fun aCarouselWithAVideoSlideStillMissingItsFilesIsNotTaken() {
        val partial = """
            {"items":[{"code":"$code","carousel_media":[
            {"image_versions2":{"candidates":[{"width":1080,"height":1350,"url":"https://scontent.cdninstagram.com/v/a.jpg"}]}},
            {"media_type":2,"image_versions2":{"candidates":[{"width":1080,"height":1350,"url":"https://scontent.cdninstagram.com/v/b.jpg"}]}}]}]}
        """.trimIndent()
        assertNull(IgPageCapture.find(partial, code, signedIn = false))
    }

    @Test
    fun aCarouselWithAPictureSlideStillMissingItsFilesIsNotTakenAndTheFullAnswerIsLaterOn() {
        val partial = """
            {"items":[{"code":"$code","carousel_media":[
            {"image_versions2":{"candidates":[{"width":1080,"height":1350,"url":"https://scontent.cdninstagram.com/v/a.jpg"}]}},
            {"media_type":1,"image_versions2":{"candidates":[]}}]}]}
        """.trimIndent()
        assertNull(IgPageCapture.find(partial, code, signedIn = false))
        val full = """
            {"items":[{"code":"$code","carousel_media":[
            {"image_versions2":{"candidates":[{"width":1080,"height":1350,"url":"https://scontent.cdninstagram.com/v/a.jpg"}]}},
            {"media_type":1,"image_versions2":{"candidates":[{"width":1080,"height":1350,"url":"https://scontent.cdninstagram.com/v/b.jpg"}]}}]}]}
        """.trimIndent()
        val found = IgPageCapture.findIn(listOf(partial, full), code, signedIn = false)
        assertNotNull(found)
        assertEquals(2, found!!.media.size)
    }

    @Test
    fun aWebCarouselWithAPictureSlideWithoutAnAddressIsNotTaken() {
        val node = """
            {"data":{"xdt_shortcode_media":{"shortcode":"$code","edge_sidecar_to_children":{"edges":[
            {"node":{"is_video":false,"display_url":"https://scontent.cdninstagram.com/v/a.jpg"}},
            {"node":{"is_video":false,"display_url":""}}]}}}}
        """.trimIndent()
        assertNull(IgPageCapture.find(node, code, signedIn = false))
    }

    @Test
    fun aWebVideoNodeWithoutItsVideoAddressIsNotTaken() {
        val node = """
            {"data":{"xdt_shortcode_media":{"shortcode":"$code","is_video":true,
            "display_url":"https://scontent.cdninstagram.com/v/cover.jpg","dimensions":{"width":720,"height":1280}}}}
        """.trimIndent()
        assertNull(IgPageCapture.find(node, code, signedIn = false))
    }

    @Test
    fun textThatIsNotJsonGivesNothing() {
        assertNull(IgPageCapture.find("<html>$code video_versions</html>", code, signedIn = false))
        assertNull(IgPageCapture.find("", code, signedIn = false))
    }

    @Test
    fun theFirstPieceThatCarriesThePostWins() {
        val texts = listOf("""{"viewer":null,"code":"$code"}""", reelAnswer)
        assertNotNull(IgPageCapture.findIn(texts, code, signedIn = false))
    }

    @Test
    fun theScriptNamesOnlyThePostAndTheChannel() {
        val script = IgPageCapture.captureScript(code)
        assertTrue(script.contains("'$code'"))
        assertTrue(script.contains(IgPageCapture.CHANNEL))
        assertFalse(script.contains("\$code"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun aCodeThatCouldBreakOutOfTheScriptIsRefused() {
        IgPageCapture.captureScript("abc'); alert(1); ('")
    }

    @Test
    fun onlyInstagramsWebHostMayHandTextOver() {
        assertTrue(IgPageCapture.isPageHost("www.instagram.com"))
        assertTrue(IgPageCapture.isPageHost("WWW.INSTAGRAM.COM"))
        assertFalse(IgPageCapture.isPageHost("www.instagram.com.example.org"))
        assertFalse(IgPageCapture.isPageHost("i.instagram.com"))
        assertFalse(IgPageCapture.isPageHost(null))
    }

    @Test
    fun theSignInsCookiesGoInOnceWithTheSessionOnesLast() {
        val session = IgCookies("SESSION", "CSRF", "4242", "mid=MID; ig_did=DEVICE; csrftoken=OLD; bad pair; x=a\nb")
        val pairs = IgPageCapture.cookiePairs(session)
        assertEquals(listOf("mid", "ig_did", "csrftoken", "ds_user_id", "sessionid"), pairs.map { it.first })
        assertEquals("CSRF", pairs.first { it.first == "csrftoken" }.second)
        assertEquals("SESSION", pairs.last().second)
    }
}
