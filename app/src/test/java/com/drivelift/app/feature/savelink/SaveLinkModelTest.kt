package com.drivelift.app.feature.savelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** URL parsing, link kinds, largest-quality addresses and file names for Save to DriveLift. */
class SaveLinkModelTest {

    @Test
    fun extractUrlsFindsEveryDistinctLinkAndTrimsPunctuation() {
        val text = "Look: https://example.com/a.jpg, and (https://example.com/b.mp4). Again https://example.com/a.jpg!"
        assertEquals(
            listOf("https://example.com/a.jpg", "https://example.com/b.mp4"),
            SaveLinkModel.extractUrls(text),
        )
        assertTrue(SaveLinkModel.extractUrls("no link here").isEmpty())
        assertTrue(SaveLinkModel.extractUrls(null).isEmpty())
        assertTrue(SaveLinkModel.extractUrls("   ").isEmpty())
    }

    @Test
    fun extractUrlsKeepsQueryAndIgnoresOtherSchemes() {
        val found = SaveLinkModel.extractUrls("ftp://x.example/a.jpg http://example.com/p?id=1&x=2 mailto:a@b.c")
        assertEquals(listOf("http://example.com/p?id=1&x=2"), found)
    }

    @Test
    fun classifyDirectFilesByExtension() {
        assertEquals(LinkKind.IMAGE, SaveLinkModel.classify("https://example.com/photo.JPG"))
        assertEquals(LinkKind.IMAGE, SaveLinkModel.classify("https://example.com/a/b/pic.webp?x=1"))
        assertEquals(LinkKind.VIDEO, SaveLinkModel.classify("https://example.com/clip.mp4"))
        assertEquals(LinkKind.VIDEO, SaveLinkModel.classify("https://example.com/clip.MOV"))
        assertEquals(LinkKind.UNKNOWN_MEDIA, SaveLinkModel.classify("https://example.com/download?id=7"))
        assertEquals(LinkKind.UNKNOWN_MEDIA, SaveLinkModel.classify("https://example.com/"))
    }

    @Test
    fun classifyKnownHostsAndUnsupportedLinks() {
        assertEquals(LinkKind.IMAGE, SaveLinkModel.classify("https://pbs.twimg.com/media/Abc123?format=jpg&name=small"))
        assertEquals(LinkKind.VIDEO, SaveLinkModel.classify("https://video.twimg.com/ext_tw_video/1/pu/vid/720x1280/a.mp4?tag=12"))
        assertEquals(LinkKind.X_POST, SaveLinkModel.classify("https://x.com/someone/status/1234567890?s=20"))
        assertEquals(LinkKind.X_POST, SaveLinkModel.classify("https://twitter.com/someone/status/1234567890"))
        assertEquals(LinkKind.UNKNOWN_MEDIA, SaveLinkModel.classify("https://x.com/someone"))
        assertEquals(LinkKind.UNSUPPORTED, SaveLinkModel.classify("ftp://example.com/a.jpg"))
        assertEquals(LinkKind.UNSUPPORTED, SaveLinkModel.classify("not a link"))
        assertEquals(LinkKind.UNSUPPORTED, SaveLinkModel.classify("javascript:alert(1)"))
    }

    @Test
    fun xPicturesAskForTheOriginalSize() {
        assertEquals(
            "https://pbs.twimg.com/media/Abc123?format=jpg&name=orig",
            SaveLinkModel.bestQualityUrl("https://pbs.twimg.com/media/Abc123?format=jpg&name=small"),
        )
        assertEquals(
            "https://pbs.twimg.com/media/Abc123?format=png&name=orig",
            SaveLinkModel.bestQualityUrl("https://pbs.twimg.com/media/Abc123?format=png"),
        )
        assertEquals(
            "https://pbs.twimg.com/media/Abc123?format=jpg&name=orig",
            SaveLinkModel.bestQualityUrl("https://pbs.twimg.com/media/Abc123?format=jpg&name=orig"),
        )
        assertEquals(
            "https://pbs.twimg.com/media/Abc123.jpg:orig",
            SaveLinkModel.bestQualityUrl("https://pbs.twimg.com/media/Abc123.jpg:large"),
        )
    }

    @Test
    fun otherLinksAreFetchedExactlyAsGiven() {
        val url = "https://example.com/photo.jpg?size=small"
        assertEquals(url, SaveLinkModel.bestQualityUrl(url))
        assertEquals(listOf(url), SaveLinkModel.candidates(url))
        assertEquals(
            listOf(
                "https://pbs.twimg.com/media/Abc123?format=jpg&name=orig",
                "https://pbs.twimg.com/media/Abc123?format=jpg&name=small",
            ),
            SaveLinkModel.candidates("https://pbs.twimg.com/media/Abc123?format=jpg&name=small"),
        )
    }

    @Test
    fun mediaKindAndExtensionFollowTheReportedType() {
        assertEquals(MediaKind.IMAGE, SaveLinkModel.mediaKindOf("image/jpeg"))
        assertEquals(MediaKind.IMAGE, SaveLinkModel.mediaKindOf("IMAGE/PNG; charset=binary"))
        assertEquals(MediaKind.VIDEO, SaveLinkModel.mediaKindOf("video/mp4"))
        assertNull(SaveLinkModel.mediaKindOf("text/html"))
        assertNull(SaveLinkModel.mediaKindOf("application/json"))
        assertNull(SaveLinkModel.mediaKindOf(null))
        assertEquals("jpg", SaveLinkModel.extensionFor("image/jpeg"))
        assertEquals("mov", SaveLinkModel.extensionFor("video/quicktime"))
        assertNull(SaveLinkModel.extensionFor("application/pdf"))
    }

    @Test
    fun fileNamesAreSafeAndHaveAnExtension() {
        assertEquals("photo.jpg", SaveLinkModel.fileNameFor("https://example.com/a/photo.jpg?x=1", "image/jpeg"))
        assertEquals("Abc123.jpg", SaveLinkModel.fileNameFor("https://pbs.twimg.com/media/Abc123?format=jpg&name=orig", "image/jpeg"))
        assertEquals("Abc123.jpg", SaveLinkModel.fileNameFor("https://pbs.twimg.com/media/Abc123.jpg:orig", "image/jpeg"))
        assertEquals("download.mp4", SaveLinkModel.fileNameFor("https://example.com/", "video/mp4"))
        assertEquals("clip.mp4", SaveLinkModel.fileNameFor("https://example.com/clip", "video/mp4"))
        val long = "a".repeat(300) + ".png"
        val name = SaveLinkModel.fileNameFor("https://example.com/$long", "image/png")
        assertEquals(SaveLinkModel.MAX_NAME_LENGTH, name.length)
        assertTrue(name.endsWith(".png"))
        assertEquals("a_b.jpg", SaveLinkModel.fileNameFor("https://example.com/a%3Ab.jpg", "image/jpeg"))
    }

    @Test
    fun displayHostDropsWww() {
        assertEquals("example.com", SaveLinkModel.displayHost("https://www.example.com/a.jpg"))
        assertEquals("pbs.twimg.com", SaveLinkModel.displayHost("https://pbs.twimg.com/media/x"))
    }
}
