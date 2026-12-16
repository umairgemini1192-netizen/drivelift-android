package com.drivelift.app.feature.savelink

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.data.ALL_MIGRATIONS
import com.drivelift.app.data.AppDatabase
import com.drivelift.app.data.TransferEntity
import com.drivelift.app.data.TransferStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Queue states for saved links, and the update that adds the table without touching transfers. */
@RunWith(RobolectricTestRunner::class)
class SaveLinkQueueTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private val dao get() = db.downloads()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun row(source: String, name: String = "a.jpg") = DownloadEntity(source = source, name = name)

    private fun status(id: Long) = runBlocking { dao.get(id)!!.status }

    private fun add(source: String): Long = runBlocking {
        dao.insertAll(listOf(row(source)))
        dao.bySource(source)!!.id
    }

    @Test
    fun aLinkIsQueuedOnceAndTheQueueRunsOldestFirst(): Unit = runBlocking {
        val first = add("https://example.com/1.jpg")
        val second = add("https://example.com/2.jpg")
        // The same link again is ignored: one row per source.
        assertEquals(listOf(-1L), dao.insertAll(listOf(row("https://example.com/1.jpg"))))
        assertEquals(first, dao.nextPending()!!.id)
        dao.markDownloading(first)
        assertEquals(DownloadStatus.DOWNLOADING.name, status(first))
        assertEquals(first, dao.nextPending()!!.id)
        dao.markSaved(first, "content://media/1", 1234)
        assertEquals(second, dao.nextPending()!!.id)
        assertEquals(1, dao.pendingCount())
        val saved = dao.get(first)!!
        assertEquals(DownloadStatus.SAVED.name, saved.status)
        assertEquals("content://media/1", saved.savedUri)
        assertEquals(1234, saved.bytes)
    }

    @Test
    fun aRecoverableErrorGoesBackToTheQueueAndKeepsTheReason(): Unit = runBlocking {
        val id = add("https://example.com/1.jpg")
        dao.markDownloading(id)
        dao.setBytes(id, 500)
        dao.requeue(id, "No connection to the site.")
        val row = dao.get(id)!!
        assertEquals(DownloadStatus.QUEUED.name, row.status)
        assertEquals(1, row.attempts)
        assertEquals(0, row.bytes)
        assertEquals("No connection to the site.", row.lastError)
        // Starting again clears the reason shown in the list.
        dao.markDownloading(id)
        assertNull(dao.get(id)!!.lastError)
    }

    @Test
    fun failedAndCancelledRowsCanBeRetriedAndFinishedOnesCleared(): Unit = runBlocking {
        val failed = add("https://example.com/f.jpg")
        val cancelled = add("https://example.com/c.jpg")
        val saved = add("https://example.com/s.jpg")
        dao.setStatus(failed, DownloadStatus.FAILED.name, "The file is not there any more (404).")
        dao.cancel(cancelled)
        dao.markSaved(saved, "content://media/9", 10)

        assertEquals(DownloadStatus.CANCELLED.name, status(cancelled))
        dao.retry(failed)
        dao.retry(cancelled)
        assertEquals(DownloadStatus.QUEUED.name, status(failed))
        assertEquals(DownloadStatus.QUEUED.name, status(cancelled))
        assertNull(dao.get(failed)!!.lastError)
        // A saved row is not retried.
        dao.retry(saved)
        assertEquals(DownloadStatus.SAVED.name, status(saved))

        dao.setStatus(failed, DownloadStatus.FAILED.name, "x")
        dao.clearFinished()
        assertNull(dao.get(failed))
        assertNull(dao.get(saved))
        assertEquals(DownloadStatus.QUEUED.name, status(cancelled))
    }

    @Test
    fun cancelledRowsStayCancelledEvenIfAWorkerReportsLate(): Unit = runBlocking {
        val id = add("https://example.com/1.jpg")
        dao.markDownloading(id)
        dao.cancel(id)
        dao.markSaved(id, "content://media/1", 10)
        dao.requeue(id, "late error")
        dao.setStatus(id, DownloadStatus.FAILED.name, "late")
        assertEquals(DownloadStatus.CANCELLED.name, status(id))
    }

    @Test
    fun cancelAllStopsEverythingPendingButNotSavedOrFailed(): Unit = runBlocking {
        val a = add("https://example.com/a.jpg")
        val b = add("https://example.com/b.jpg")
        val c = add("https://example.com/c.jpg")
        dao.markSaved(a, "content://media/1", 1)
        dao.setStatus(b, DownloadStatus.FAILED.name, "x")
        dao.cancelAllPending()
        assertEquals(DownloadStatus.SAVED.name, status(a))
        assertEquals(DownloadStatus.FAILED.name, status(b))
        assertEquals(DownloadStatus.CANCELLED.name, status(c))
        assertNull(dao.nextPending())
    }

    @Test
    fun anInterruptedDownloadGoesBackToTheQueueAfterARestart(): Unit = runBlocking {
        val id = add("https://example.com/1.jpg")
        dao.markDownloading(id)
        dao.setBytes(id, 900)
        dao.requeueInterrupted()
        val row = dao.get(id)!!
        assertEquals(DownloadStatus.QUEUED.name, row.status)
        assertEquals(0, row.bytes)
    }

    @Test
    fun theListShowsActiveFirstThenWaitingFailedSavedAndCancelled(): Unit = runBlocking {
        val cancelled = add("https://example.com/1.jpg")
        val saved = add("https://example.com/2.jpg")
        val failed = add("https://example.com/3.jpg")
        val waiting = add("https://example.com/4.jpg")
        val active = add("https://example.com/5.jpg")
        dao.cancel(cancelled)
        dao.markSaved(saved, "content://media/2", 1)
        dao.setStatus(failed, DownloadStatus.FAILED.name, "x")
        dao.markDownloading(active)
        assertEquals(
            listOf(active, waiting, failed, saved, cancelled),
            dao.observeRecent(20).first().map { it.id },
        )
    }

    @Test
    fun savedLinksAreNeverTransfers(): Unit = runBlocking {
        add("https://example.com/1.jpg")
        assertEquals(0, db.transfers().count(TransferStatus.values().map { it.name }))
        assertTrue(dao.observeRecent(10).first().size == 1)
    }

    /** Updating from version 2 adds the downloads table and keeps every transfer row. */
    @Test
    fun updatingFromVersionTwoAddsDownloadsAndKeepsTheLedger() {
        val name = "save-link-migration-test.db"
        context.deleteDatabase(name)
        fun open(): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(*ALL_MIGRATIONS)
                .allowMainThreadQueries()
                .build()
        val transfer = TransferEntity(
            mediaUri = "content://media/external/images/media/1", name = "IMG_0001.jpg", mime = "image/jpeg",
            size = 3_400_000, dateModifiedMs = 1, dateTakenMs = 1, bucketName = "Camera", destFolderId = "folder-1",
            destLabel = "DriveLift Backup / Camera", status = TransferStatus.VERIFIED.name, driveFileId = "drive-1",
        )
        runBlocking {
            open().apply {
                transfers().insertAll(listOf(transfer))
                close()
            }
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { raw ->
                raw.execSQL("DROP TABLE downloads")
                raw.version = 2
            }
            // Room runs MIGRATION_2_3 and then checks the new table against the entity.
            val upgraded = open()
            assertEquals("drive-1", upgraded.transfers().byStatus(TransferStatus.VERIFIED.name, 10).single().driveFileId)
            upgraded.downloads().insertAll(listOf(DownloadEntity(source = "https://example.com/x.jpg", name = "x.jpg")))
            assertEquals("x.jpg", upgraded.downloads().nextPending()!!.name)
            assertEquals(4, upgraded.openHelper.readableDatabase.version)
            upgraded.close()
        }
        context.deleteDatabase(name)
    }

    /** Updating from version 3 adds the size columns, defaulted to 0, and keeps the transfer ledger and every saved row. */
    @Test
    fun updatingFromVersionThreeKeepsRowsAndDefaultsTheNewSizeColumns() {
        val name = "save-link-migration-3-4-test.db"
        context.deleteDatabase(name)
        fun open(): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(*ALL_MIGRATIONS)
                .allowMainThreadQueries()
                .build()
        val transfer = TransferEntity(
            mediaUri = "content://media/external/images/media/1", name = "IMG_0001.jpg", mime = "image/jpeg",
            size = 3_400_000, dateModifiedMs = 1, dateTakenMs = 1, bucketName = "Camera", destFolderId = "folder-1",
            destLabel = "DriveLift Backup / Camera", status = TransferStatus.VERIFIED.name, driveFileId = "drive-1",
        )
        runBlocking {
            open().apply {
                transfers().insertAll(listOf(transfer))
                close()
            }
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { raw ->
                // The version 3 table: no size columns.
                raw.execSQL("DROP TABLE downloads")
                raw.execSQL(
                    "CREATE TABLE IF NOT EXISTS `downloads` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`source` TEXT NOT NULL, `name` TEXT NOT NULL, `mime` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                        "`bytes` INTEGER NOT NULL, `total` INTEGER NOT NULL, `savedUri` TEXT, `attempts` INTEGER NOT NULL, " +
                        "`lastError` TEXT, `createdAt` INTEGER NOT NULL)",
                )
                raw.execSQL("CREATE INDEX IF NOT EXISTS `index_downloads_status` ON `downloads` (`status`)")
                raw.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_downloads_source` ON `downloads` (`source`)")
                raw.execSQL(
                    "INSERT INTO downloads (source, name, mime, status, bytes, total, savedUri, attempts, lastError, createdAt) " +
                        "VALUES ('https://example.com/v.mp4', 'v.mp4', 'video/mp4', 'SAVED', 10, 10, 'content://media/external/video/media/5', 0, NULL, 1)",
                )
                raw.version = 3
            }
            val upgraded = open()
            assertEquals("drive-1", upgraded.transfers().byStatus(TransferStatus.VERIFIED.name, 10).single().driveFileId)
            val row = upgraded.downloads().observeRecent(10).first().single()
            assertEquals("v.mp4", row.name)
            assertEquals("content://media/external/video/media/5", row.savedUri)
            assertEquals(0, row.width)
            assertEquals(0, row.height)
            upgraded.downloads().setSize(row.id, 1920, 1080)
            assertEquals(1920, upgraded.downloads().get(row.id)!!.width)
            assertEquals(4, upgraded.openHelper.readableDatabase.version)
            upgraded.close()
        }
        context.deleteDatabase(name)
    }

    /**
     * Codex review of PR #173: the list reads at most 200 rows, waiting ones first, so in a batch of more than
     * 200 files the first finished file fell off it and the panel showed Done 0. The panel now reads the batch
     * from the database with no row limit, keeping the start while files finish.
     */
    @Test
    fun theProgressPanelCountsEveryFileOfABatchLongerThanTheList(): Unit = runBlocking {
        dao.insertAll(
            (1..205).map {
                DownloadEntity(source = "https://example.com/$it.jpg", name = "$it.jpg", createdAt = 1_000L + it, total = 100)
            },
        )
        val first = dao.nextPending()!!.id
        dao.markDownloading(first)
        dao.markSaved(first, "content://media/1", 100)
        // The list's own limit leaves the finished file out.
        assertTrue(dao.observeRecent(200).first().none { it.id == first })
        // The batch began at the first file; the database's oldest pending file is now the second.
        assertEquals(1_002L, dao.observeOldestPending().first())
        val start = kotlinx.coroutines.flow.MutableStateFlow<Long?>(1_001L)
        val rows = SaveBatchModel.batchRows(start) { dao.observeSince(it) }.first { it.isNotEmpty() }
        assertEquals(205, rows.size)
        val summary = SaveBatchModel.summary(rows, SaveProgress.State(), 1_001L)!!
        assertEquals(1, summary.done)
        assertEquals(204, summary.waiting)
        // Once nothing waits or saves the start resets and the panel goes away.
        assertNull(SaveBatchModel.keepStart(1_001L, null))
        assertEquals(1_001L, SaveBatchModel.keepStart(1_001L, 1_002L))
    }

    /**
     * Codex review of PR #177: the screen's subscription stops a few seconds after the app goes to the
     * background. The batch start is kept outside it, so a file that finishes meanwhile stays in the batch
     * when the screen subscribes again.
     */
    @Test
    fun theBatchStartSurvivesTheScreenLeavingAndComingBack(): Unit = runBlocking {
        dao.insertAll(
            (1..3).map {
                DownloadEntity(source = "https://example.com/b$it.jpg", name = "b$it.jpg", createdAt = 2_000L + it, total = 100)
            },
        )
        val start = kotlinx.coroutines.flow.MutableStateFlow<Long?>(null)
        val tracker = launch(kotlinx.coroutines.Dispatchers.IO) { SaveBatchModel.trackStart(dao.observeOldestPending(), start) }
        kotlinx.coroutines.withTimeout(5_000) { start.first { it == 2_001L } }
        // The screen reads the batch, then leaves.
        assertEquals(3, SaveBatchModel.batchRows(start) { dao.observeSince(it) }.first { it.isNotEmpty() }.size)
        // While nobody watches the screen, the first file finishes.
        val first = dao.nextPending()!!.id
        dao.markDownloading(first)
        dao.markSaved(first, "content://media/b1", 100)
        kotlinx.coroutines.delay(300)
        // Coming back, the finished file is still part of the batch.
        val rows = SaveBatchModel.batchRows(start) { dao.observeSince(it) }.first { it.isNotEmpty() }
        assertEquals(1, SaveBatchModel.summary(rows, SaveProgress.State(), start.value)!!.done)
        // Once the batch is over the start clears.
        dao.cancelAllPending()
        kotlinx.coroutines.withTimeout(5_000) { start.first { it == null } }
        tracker.cancel()
    }
}
