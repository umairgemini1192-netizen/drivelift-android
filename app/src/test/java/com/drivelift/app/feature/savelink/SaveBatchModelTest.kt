package com.drivelift.app.feature.savelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Owner request, 16 December 2026: "Same kind of progress in downloader with complete details". */
class SaveBatchModelTest {

    private fun item(
        id: Long,
        status: DownloadStatus,
        createdAt: Long,
        bytes: Long = 0,
        total: Long = -1,
        mime: String = "",
        name: String = "X post 21328165205$id",
        error: String? = null,
    ) = DownloadEntity(
        id = id, source = "https://x.com/someone/status/$id", name = name, mime = mime, status = status.name,
        bytes = bytes, total = total, lastError = error, createdAt = createdAt,
    )

    /** The owner's screen at 2:06 AM: one 2.8 GB video saving and ten X posts waiting. */
    private val video = item(1, DownloadStatus.DOWNLOADING, 1_000, 1_300_000_000, 2_800_000_000, "video/mp4", "VJ_WWirggZVHRNKM.mp4")
    private val posts = (2L..11L).map { item(it, DownloadStatus.QUEUED, 1_000 + it) }
    private val live = SaveProgress.State(
        id = 1, name = "VJ_WWirggZVHRNKM.mp4", bytes = 1_300_000_000, total = 2_800_000_000,
        bytesPerSecond = 1_300_000, secondsLeft = 1_154, folder = "Movies/DriveLift",
    )

    @Test
    fun theOwnersQueueShowsTotalsSpeedCountsAndEveryFile() {
        val older = item(20, DownloadStatus.SAVED, 10, 5_000_000, 5_000_000, "image/jpeg", "old.jpg")
        val summary = SaveBatchModel.summary(listOf(video) + posts + older, live)!!
        assertEquals("Saving VJ_WWirggZVHRNKM.mp4", summary.status)
        assertEquals("1.3 GB of 2.8 GB  ·  1.3 MB/s  ·  19m left", summary.detail)
        assertEquals("10 sizes not known until those files start", summary.unknownNote)
        assertEquals(10, summary.waiting)
        assertEquals(1, summary.saving)
        // The older saved picture was finished before this batch began.
        assertEquals(0, summary.done)
        assertEquals(0, summary.failed)
        // Sizes are missing, so the gauge counts files: 0.46 of one file out of eleven.
        assertEquals((1_300f / 2_800f) / 11f, summary.fraction, 0.001f)
        assertEquals(11, summary.rows.size)
        val first = summary.rows.first()
        assertEquals(1L, first.id)
        // These rows are X posts, which save into the vault (owner's request, 19 December 2026).
        assertEquals("Saving  ·  1.3 GB of 2.8 GB  ·  1.3 MB/s  ·  19m left  ·  Vault", first.line)
        assertEquals(1_300f / 2_800f, first.progress!!, 0.001f)
        assertEquals("Waiting  ·  size not known yet", summary.rows[1].line)
        // The gauge's inner arc follows the video, and it moves while bytes arrive.
        assertEquals(1_300f / 2_800f, summary.fileFraction!!, 0.001f)
        assertEquals(true, summary.moving)
    }

    @Test
    fun withEverySizeKnownTheGaugeCountsBytesAndFinishedFilesOfTheBatchCount() {
        val saved = item(3, DownloadStatus.SAVED, 1_200, 1_200_000_000, 1_200_000_000, "video/mp4", "a.mp4")
        val failed = item(4, DownloadStatus.FAILED, 1_300, error = "The site answered 500.")
        val cancelled = item(5, DownloadStatus.CANCELLED, 1_400)
        val summary = SaveBatchModel.summary(listOf(video, saved, failed, cancelled), live)!!
        assertEquals(2_500f / 4_000f, summary.fraction, 0.001f)
        assertEquals("2.5 GB of 4.0 GB  ·  1.3 MB/s  ·  19m left", summary.detail)
        assertNull(summary.unknownNote)
        assertEquals(1, summary.done)
        assertEquals(1, summary.failed)
        // Saved and cancelled files are in the grid already; the list holds the saving and the failed one.
        assertEquals(listOf(1L, 4L), summary.rows.map { it.id })
        assertEquals("Could not save", summary.rows[1].line)
        assertEquals("The site answered 500.", summary.rows[1].problem)
    }

    /**
     * Codex review: files save oldest first, so once the oldest finished, a batch that started at the
     * oldest pending file dropped it, and Done and the gauge fell back between files. The screen now
     * keeps the start until nothing waits.
     */
    @Test
    fun aFinishedFileStaysInTheBatchUntilTheBatchIsOver() {
        val first = item(1, DownloadStatus.QUEUED, 1_000, total = 1_000_000, mime = "image/jpeg", name = "a.jpg")
        val second = item(2, DownloadStatus.QUEUED, 2_000, total = 1_000_000, mime = "image/jpeg", name = "b.jpg")
        val start = SaveBatchModel.batchStart(listOf(first, second), null)
        assertEquals(1_000L, start)
        // The first file is saved; the second is saving.
        val now = listOf(
            first.copy(status = DownloadStatus.SAVED.name, bytes = 1_000_000),
            second.copy(status = DownloadStatus.DOWNLOADING.name),
        )
        val kept = SaveBatchModel.batchStart(now, start)
        assertEquals(1_000L, kept)
        val summary = SaveBatchModel.summary(now, SaveProgress.State(id = 2, bytes = 500_000, total = 1_000_000), kept)!!
        assertEquals(1, summary.done)
        assertEquals(0.75f, summary.fraction, 0.001f)
        // Once nothing waits the start resets, so the next batch begins afresh.
        assertNull(SaveBatchModel.batchStart(now.map { it.copy(status = DownloadStatus.SAVED.name) }, kept))
    }

    @Test
    fun nothingWaitingOrSavingShowsNoPanel() {
        assertNull(SaveBatchModel.summary(emptyList(), SaveProgress.State()))
        assertNull(SaveBatchModel.summary(listOf(item(3, DownloadStatus.SAVED, 5, 10, 10, "image/jpeg")), SaveProgress.State()))
    }

    @Test
    fun aRetryingFileSaysSoAndKeepsItsReason() {
        val retrying = item(6, DownloadStatus.QUEUED, 100, total = 4_200_000, mime = "image/jpeg", error = "No connection to the site.")
        val summary = SaveBatchModel.summary(listOf(retrying), SaveProgress.State())!!
        assertEquals("Waiting to try again. This resumes on its own.", summary.status)
        assertEquals("0 B of 4.2 MB", summary.detail)
        assertEquals("Trying again soon  ·  4.2 MB  ·  Vault", summary.rows[0].line)
        assertEquals("No connection to the site.", summary.rows[0].problem)
    }
}
