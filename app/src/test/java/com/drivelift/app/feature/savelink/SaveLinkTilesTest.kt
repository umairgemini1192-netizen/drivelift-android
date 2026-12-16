package com.drivelift.app.feature.savelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The rules behind the Save to DriveLift grid: what each tile shows, the resolution label and what a tap does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SaveLinkTilesTest {

    private fun row(
        status: DownloadStatus,
        mime: String = "video/mp4",
        name: String = "clip.mp4",
        width: Int = 0,
        height: Int = 0,
        bytes: Long = 0,
        total: Long = -1,
        savedUri: String? = null,
        error: String? = null,
        source: String = "https://example.com/clip.mp4",
    ) = DownloadEntity(
        id = 1, source = source, name = name, mime = mime, status = status.name, bytes = bytes, total = total,
        savedUri = savedUri, lastError = error, width = width, height = height,
    )

    // --- resolution label -------------------------------------------------------------------------

    @Test
    fun landscapeSizeIsNamedByItsShortSide() {
        assertEquals("1080p", ResolutionLabel.of(1920, 1080))
        assertEquals("720p", ResolutionLabel.of(1280, 720))
        assertEquals("2160p", ResolutionLabel.of(3840, 2160))
    }

    @Test
    fun portraitSizeIsNamedByItsShortSideToo() {
        assertEquals("1080p", ResolutionLabel.of(1080, 1920))
        assertEquals("720p", ResolutionLabel.of(720, 1280))
    }

    @Test
    fun anUnknownSizeGivesNoLabel() {
        assertNull(ResolutionLabel.of(0, 0))
        assertNull(ResolutionLabel.of(1920, 0))
        assertNull(ResolutionLabel.of(0, 1080))
        assertNull(ResolutionLabel.of(-1, -1))
        assertNull(ResolutionLabel.detail(0, 0))
    }

    @Test
    fun theDetailLineShowsThePixelsAndTheLabel() {
        assertEquals("1920x1080 (1080p)", ResolutionLabel.detail(1920, 1080))
        assertEquals("1080x1920 (1080p)", ResolutionLabel.detail(1080, 1920))
    }

    @Test
    fun xVideoAddressesGiveTheChosenVariantsSize() {
        assertEquals(1920 to 1080, XModel.sizeInAddress("https://video.twimg.com/ext_tw_video/1/pu/vid/avc1/1920x1080/high.mp4?tag=12"))
        assertEquals(720 to 1280, XModel.sizeInAddress("https://video.twimg.com/ext_tw_video/1/pu/vid/avc1/720x1280/a.mp4"))
        assertNull(XModel.sizeInAddress("https://video.twimg.com/tweet_video/abc.mp4"))
        assertNull(XModel.sizeInAddress("https://example.com/a.mp4"))
    }

    // --- state mapping ----------------------------------------------------------------------------

    @Test
    fun aSavedVideoShowsItsFrameAPlayBadgeItsSizeAndNoProgress() {
        val tile = SaveTiles.content(
            row(DownloadStatus.SAVED, width = 1920, height = 1080, savedUri = "content://media/external/video/media/9"),
            SaveProgress.State(), media = null,
        )
        assertEquals(TileKind.SAVED, tile.kind)
        assertTrue(tile.isVideo)
        assertEquals("1080p", tile.resolution)
        assertEquals("content://media/external/video/media/9", tile.thumbnail)
        assertNull(tile.progress)
        assertTrue(tile.description.contains("video"))
        assertTrue(tile.description.endsWith("saved"))
    }

    @Test
    fun aSavedPictureHasNoResolutionLabelOrDuration() {
        val tile = SaveTiles.content(
            row(DownloadStatus.SAVED, mime = "image/jpeg", name = "a.jpg", width = 4000, height = 3000, savedUri = "content://media/external/images/media/3"),
            SaveProgress.State(), media = null,
        )
        assertFalse(tile.isVideo)
        assertNull(tile.resolution)
        assertEquals(0L, tile.durationMs)
    }

    @Test
    fun aSavingVideoShowsAProgressRingAndItsSizeWhenKnown() {
        val item = row(DownloadStatus.DOWNLOADING, width = 1280, height = 720, bytes = 10, total = 40)
        val tile = SaveTiles.content(item, SaveProgress.State(id = 1, name = "clip.mp4", bytes = 20, total = 40), media = null)
        assertEquals(TileKind.SAVING, tile.kind)
        assertEquals(0.5f, tile.progress!!, 0.001f)
        assertEquals("720p", tile.resolution)
        assertNull(tile.thumbnail)
    }

    /** Owner report, 16 December 2026: "While downloading speed is not visible". */
    @Test
    fun aSavingTileShowsTheSameSpeedAsTheIslandAndOnlyForItsOwnFile() {
        val item = row(DownloadStatus.DOWNLOADING, width = 1920, height = 1080, bytes = 10, total = 40)
        val live = SaveProgress.State(id = 1, name = "clip.mp4", bytes = 20, total = 40, bytesPerSecond = 1_300_000)
        val tile = SaveTiles.content(item, live, media = null)
        assertEquals("1.3 MB/s", tile.speedText)
        assertTrue(tile.description.endsWith("saving, 50 percent, at 1.3 MB/s"))
        // Another file's speed, no speed yet, or a waiting tile shows none.
        assertNull(SaveTiles.content(item, live.copy(id = 2), media = null).speedText)
        assertNull(SaveTiles.content(item, live.copy(bytesPerSecond = 0), media = null).speedText)
        assertNull(SaveTiles.content(row(DownloadStatus.QUEUED), live, media = null).speedText)
    }

    @Test
    fun aSavingItemWithAnUnknownTotalShowsAnEndlessRing() {
        val tile = SaveTiles.content(row(DownloadStatus.DOWNLOADING, bytes = 5, total = -1), SaveProgress.State(), media = null)
        assertEquals(TileKind.SAVING, tile.kind)
        assertNull(tile.progress)
        assertNull(tile.resolution)
    }

    @Test
    fun aWaitingFailedAndCancelledItemEachMapToTheirOwnKind() {
        val none = SaveProgress.State()
        assertEquals(TileKind.WAITING, SaveTiles.content(row(DownloadStatus.QUEUED), none, null).kind)
        assertEquals(TileKind.WAITING, SaveTiles.content(row(DownloadStatus.QUEUED, error = "No connection to the site."), none, null).kind)
        val failed = SaveTiles.content(row(DownloadStatus.FAILED, error = "x"), none, null)
        assertEquals(TileKind.FAILED, failed.kind)
        assertTrue(failed.description.endsWith("could not be saved"))
        assertNull(failed.thumbnail)
        assertEquals(TileKind.CANCELLED, SaveTiles.content(row(DownloadStatus.CANCELLED), none, null).kind)
    }

    @Test
    fun aVideoIsRecognisedBeforeTheServerHasAnswered() {
        assertTrue(SaveTiles.isVideo(row(DownloadStatus.QUEUED, mime = "", name = "movie.mp4", source = "https://x.com/i/status/1")))
        assertTrue(SaveTiles.isVideo(row(DownloadStatus.QUEUED, mime = "", name = "x", source = "https://video.twimg.com/a/b")))
        assertFalse(SaveTiles.isVideo(row(DownloadStatus.QUEUED, mime = "", name = "pic.jpg", source = "https://example.com/pic.jpg")))
    }

    @Test
    fun aSizeReadFromTheFileFillsInAnOlderItem() {
        val old = row(DownloadStatus.SAVED, savedUri = "content://media/external/video/media/9")
        assertNull(SaveTiles.content(old, SaveProgress.State(), null).resolution)
        assertEquals("1080p", SaveTiles.content(old, SaveProgress.State(), null, readSize = 1080 to 1920).resolution)
        assertEquals("1920x1080 (1080p)", SaveTiles.sizeDetail(old, readSize = 1920 to 1080))
        assertNull(SaveTiles.sizeDetail(old))
    }

    // --- tap routing ------------------------------------------------------------------------------

    @Test
    fun aFinishedItemOpensTheViewerAndOthersShowTheirDetails() {
        assertEquals(TapAction.OPEN_VIEWER, SaveTiles.tapAction(row(DownloadStatus.SAVED), selecting = false))
        assertEquals(TapAction.SHOW_DETAILS, SaveTiles.tapAction(row(DownloadStatus.FAILED), selecting = false))
        assertEquals(TapAction.SHOW_DETAILS, SaveTiles.tapAction(row(DownloadStatus.DOWNLOADING), selecting = false))
        assertEquals(TapAction.SHOW_DETAILS, SaveTiles.tapAction(row(DownloadStatus.QUEUED), selecting = false))
        assertEquals(TapAction.SHOW_DETAILS, SaveTiles.tapAction(row(DownloadStatus.CANCELLED), selecting = false))
    }

    @Test
    fun whileSelectingATapOnlyTogglesTheSelection() {
        for (status in DownloadStatus.entries) {
            assertEquals(TapAction.TOGGLE_SELECTION, SaveTiles.tapAction(row(status), selecting = true))
        }
    }
}
