package com.drivelift.app.feature.savelink

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * Life of one saved link: QUEUED -> DOWNLOADING -> SAVED. A recoverable error (no connection, a
 * server hiccup) goes back to QUEUED and is retried with a growing wait, with no limit. FAILED is
 * for what no retry can fix (a page that is not a picture or video, a missing file). CANCELLED
 * is the user's choice. These rows are separate from Drive transfers on purpose: a saved file is
 * never a Drive copy and never `VERIFIED`.
 */
enum class DownloadStatus { QUEUED, DOWNLOADING, SAVED, FAILED, CANCELLED }

@Entity(
    tableName = "downloads",
    indices = [Index("status"), Index(value = ["source"], unique = true)],
)
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** An http(s) link, or the cached copy of a file another app shared (a `file:` address). */
    val source: String,
    val name: String,
    /** Empty until the server answers (links) or known from the share (files). */
    val mime: String = "",
    val status: String = DownloadStatus.QUEUED.name,
    val bytes: Long = 0,
    val total: Long = -1,
    /** The saved file in the phone's media store, once saved. */
    val savedUri: String? = null,
    val attempts: Int = 0,
    val lastError: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    /** Pixel size of a video (or picture) when the resolver or the saved file told us; 0 while unknown. */
    val width: Int = 0,
    val height: Int = 0,
)

@Dao
interface DownloadDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(items: List<DownloadEntity>): List<Long>

    @Query(
        """SELECT * FROM downloads ORDER BY CASE status
            WHEN 'DOWNLOADING' THEN 0 WHEN 'QUEUED' THEN 1 WHEN 'FAILED' THEN 2
            WHEN 'SAVED' THEN 3 ELSE 4 END, id DESC LIMIT :limit"""
    )
    fun observeRecent(limit: Int): Flow<List<DownloadEntity>>

    /** When the oldest waiting or saving row was added, or null when nothing waits or saves. */
    @Query("SELECT MIN(createdAt) FROM downloads WHERE status IN ('DOWNLOADING', 'QUEUED')")
    fun observeOldestPending(): Flow<Long?>

    /**
     * Every row added since [since], cancelled ones left out, with no row limit: the Downloader's progress
     * panel counts the whole batch from these, while the list below keeps its own limit (Codex review).
     */
    @Query("SELECT * FROM downloads WHERE createdAt >= :since AND status != 'CANCELLED' ORDER BY id")
    fun observeSince(since: Long): Flow<List<DownloadEntity>>

    @Query(
        """SELECT * FROM downloads WHERE status IN ('DOWNLOADING', 'QUEUED')
            ORDER BY CASE status WHEN 'DOWNLOADING' THEN 0 ELSE 1 END, id LIMIT 1"""
    )
    suspend fun nextPending(): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun get(id: Long): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE source = :source")
    suspend fun bySource(source: String): DownloadEntity?

    @Query("SELECT COUNT(*) FROM downloads WHERE status IN ('DOWNLOADING', 'QUEUED')")
    suspend fun pendingCount(): Int

    @Query("UPDATE downloads SET status = 'DOWNLOADING', lastError = NULL WHERE id = :id AND status = 'QUEUED'")
    suspend fun markDownloading(id: Long)

    @Query("UPDATE downloads SET mime = :mime, name = :name, total = :total WHERE id = :id")
    suspend fun setDetails(id: Long, mime: String, name: String, total: Long)

    @Query("UPDATE downloads SET width = :width, height = :height WHERE id = :id")
    suspend fun setSize(id: Long, width: Int, height: Int)

    @Query("UPDATE downloads SET bytes = :bytes WHERE id = :id")
    suspend fun setBytes(id: Long, bytes: Long)

    @Query(
        """UPDATE downloads SET status = 'SAVED', savedUri = :savedUri, bytes = :bytes, total = :bytes, lastError = NULL
            WHERE id = :id AND status != 'CANCELLED'"""
    )
    suspend fun markSaved(id: Long, savedUri: String, bytes: Long)

    /** Saved rows whose file is in the phone's media store (Pictures/DriveLift or Movies/DriveLift). */
    @Query("SELECT * FROM downloads WHERE status = 'SAVED' AND savedUri LIKE 'content://media/%' ORDER BY id DESC")
    suspend fun savedInMediaStore(): List<DownloadEntity>

    /** Points rows at a file's new place, for example the vault after the file was moved there. */
    @Query("UPDATE downloads SET savedUri = :newUri WHERE savedUri = :oldUri")
    suspend fun repointSaved(oldUri: String, newUri: String)

    @Query("UPDATE downloads SET status = :status, lastError = :error WHERE id = :id AND status != 'CANCELLED'")
    suspend fun setStatus(id: Long, status: String, error: String?)

    /** A recoverable error: back to the queue, counted, with the reason kept for the list. */
    @Query("UPDATE downloads SET status = 'QUEUED', bytes = 0, attempts = attempts + 1, lastError = :error WHERE id = :id AND status != 'CANCELLED'")
    suspend fun requeue(id: Long, error: String)

    @Query("UPDATE downloads SET status = 'CANCELLED' WHERE id = :id AND status IN ('QUEUED', 'DOWNLOADING', 'FAILED')")
    suspend fun cancel(id: Long)

    @Query("UPDATE downloads SET status = 'CANCELLED' WHERE status IN ('QUEUED', 'DOWNLOADING')")
    suspend fun cancelAllPending()

    @Query("UPDATE downloads SET status = 'QUEUED', bytes = 0, lastError = NULL WHERE id = :id AND status IN ('FAILED', 'CANCELLED')")
    suspend fun retry(id: Long)

    @Query("UPDATE downloads SET status = 'QUEUED', bytes = 0, lastError = NULL WHERE status = 'FAILED'")
    suspend fun retryFailed()

    @Query("DELETE FROM downloads WHERE status IN ('SAVED', 'FAILED', 'CANCELLED')")
    suspend fun clearFinished()

    @Query("DELETE FROM downloads WHERE id = :id AND status IN ('SAVED', 'FAILED', 'CANCELLED')")
    suspend fun remove(id: Long)

    /** Rows that were mid-download when the process died go back to the queue. */
    @Query("UPDATE downloads SET status = 'QUEUED', bytes = 0 WHERE status = 'DOWNLOADING'")
    suspend fun requeueInterrupted()
}

/** Version 3 added [DownloadEntity]. A real migration, so an update never wipes the transfer ledger. */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `downloads` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`source` TEXT NOT NULL, `name` TEXT NOT NULL, `mime` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                "`bytes` INTEGER NOT NULL, `total` INTEGER NOT NULL, `savedUri` TEXT, `attempts` INTEGER NOT NULL, " +
                "`lastError` TEXT, `createdAt` INTEGER NOT NULL)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_downloads_status` ON `downloads` (`status`)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_downloads_source` ON `downloads` (`source`)")
    }
}

/** Version 4 added the pixel size of each saved item, so the list can show a video's resolution. */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // A table made by an earlier step of a long update may already have the columns: add only what is missing.
        val have = HashSet<String>()
        db.query("PRAGMA table_info(`downloads`)").use { c ->
            val name = c.getColumnIndex("name")
            while (c.moveToNext()) have += c.getString(name)
        }
        if ("width" !in have) db.execSQL("ALTER TABLE `downloads` ADD COLUMN `width` INTEGER NOT NULL DEFAULT 0")
        if ("height" !in have) db.execSQL("ALTER TABLE `downloads` ADD COLUMN `height` INTEGER NOT NULL DEFAULT 0")
    }
}
