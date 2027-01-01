package com.drivelift.app.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/**
 * Life of one file:
 * QUEUED -> UPLOADING -> UPLOADED -> VERIFIED -> REMOVED
 * A failed verification sends the row back to QUEUED. FAILED is reserved for
 * things no retry can fix (the source file is gone). CANCELLED is user choice.
 */
enum class TransferStatus { QUEUED, UPLOADING, UPLOADED, VERIFIED, REMOVED, SAVED, FAILED, CANCELLED }

@Entity(
    tableName = "transfers",
    indices = [Index("status"), Index(value = ["mediaUri"], unique = true)],
)
data class TransferEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mediaUri: String,
    val name: String,
    val mime: String,
    val size: Long,
    val dateModifiedMs: Long,
    val dateTakenMs: Long,
    val bucketName: String,
    /** Null means "auto-organize": resolved to a Drive folder when the upload starts. */
    val destFolderId: String?,
    val destLabel: String,
    val status: String = TransferStatus.QUEUED.name,
    /** Drive resumable-upload session, kept so an interrupted upload continues mid-file. */
    val sessionUri: String? = null,
    val driveFileId: String? = null,
    val attempts: Int = 0,
    val lastError: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

data class StatusCount(val status: String, val count: Int, val bytes: Long)

/** [StatusCount] with the id of the file uploading now, read in one query so the two agree. */
data class LedgerCount(val status: String, val count: Int, val bytes: Long, val uploadingId: Long)

@Entity(tableName = "presets")
data class PresetEntity(
    @PrimaryKey val folderId: String,
    val name: String,
    val path: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface TransferDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(items: List<TransferEntity>): List<Long>

    @Query(
        """SELECT * FROM transfers ORDER BY CASE status
            WHEN 'UPLOADING' THEN 0 WHEN 'QUEUED' THEN 1 WHEN 'UPLOADED' THEN 2
            WHEN 'FAILED' THEN 3 WHEN 'VERIFIED' THEN 4 WHEN 'SAVED' THEN 5 ELSE 6 END, id LIMIT :limit"""
    )
    fun observeRecent(limit: Int): Flow<List<TransferEntity>>

    @Query("SELECT status, COUNT(*) AS count, COALESCE(SUM(size), 0) AS bytes FROM transfers GROUP BY status")
    fun observeCounts(): Flow<List<StatusCount>>

    @Query(
        """SELECT status, COUNT(*) AS count, COALESCE(SUM(size), 0) AS bytes,
            MAX(CASE WHEN status = 'UPLOADING' THEN id ELSE -1 END) AS uploadingId
            FROM transfers GROUP BY status"""
    )
    fun observeLedger(): Flow<List<LedgerCount>>

    @Query("SELECT mediaUri FROM transfers WHERE status NOT IN ('REMOVED', 'SAVED', 'CANCELLED', 'FAILED')")
    fun observeTrackedUris(): Flow<List<String>>

    @Query(
        """SELECT * FROM transfers WHERE status IN ('UPLOADING', 'QUEUED')
            ORDER BY CASE status WHEN 'UPLOADING' THEN 0 ELSE 1 END, id LIMIT 1"""
    )
    suspend fun nextPending(): TransferEntity?

    /** The same without the rows whose address starts with [prefix]. */
    @Query(
        """SELECT * FROM transfers WHERE status IN ('UPLOADING', 'QUEUED') AND substr(mediaUri, 1, length(:prefix)) != :prefix
            ORDER BY CASE status WHEN 'UPLOADING' THEN 0 ELSE 1 END, id LIMIT 1"""
    )
    suspend fun nextPendingWithoutPrefix(prefix: String): TransferEntity?

    @Query("SELECT * FROM transfers WHERE status = :status ORDER BY id LIMIT :limit")
    suspend fun byStatus(status: String, limit: Int): List<TransferEntity>

    /** Rows in [status] whose address starts with [prefix] (vault files: `vault:`), filtered before the limit. */
    @Query("SELECT * FROM transfers WHERE status = :status AND substr(mediaUri, 1, length(:prefix)) = :prefix ORDER BY id LIMIT :limit")
    suspend fun byStatusWithPrefix(status: String, prefix: String, limit: Int): List<TransferEntity>

    /** How many rows whose address starts with [prefix] still wait to upload or are uploading, with no limit. */
    @Query("SELECT COUNT(*) FROM transfers WHERE status IN ('QUEUED', 'UPLOADING') AND substr(mediaUri, 1, length(:prefix)) = :prefix")
    suspend fun countToUploadWithPrefix(prefix: String): Int

    /** Rows in [status] whose address does not start with [prefix], filtered before the limit. */
    @Query("SELECT * FROM transfers WHERE status = :status AND substr(mediaUri, 1, length(:prefix)) != :prefix ORDER BY id LIMIT :limit")
    suspend fun byStatusWithoutPrefix(status: String, prefix: String, limit: Int): List<TransferEntity>

    @Query("SELECT * FROM transfers WHERE id = :id")
    suspend fun get(id: Long): TransferEntity?

    @Query("SELECT * FROM transfers WHERE mediaUri IN (:uris)")
    suspend fun byMediaUris(uris: List<String>): List<TransferEntity>

    @Query("SELECT * FROM transfers WHERE driveFileId IN (:ids)")
    suspend fun byDriveFileIds(ids: List<String>): List<TransferEntity>

    /**
     * In one read: transfers with one of these Drive ids, and transfers still copying a file of
     * one of these names (their Drive id may not be known yet). A single query, so a worker
     * update between two separate reads cannot hide a row from both.
     */
    @Query(
        """SELECT * FROM transfers WHERE driveFileId IN (:ids)
           OR (status IN ('QUEUED', 'UPLOADING') AND name IN (:names))""",
    )
    suspend fun dependingOnDriveFiles(ids: List<String>, names: List<String>): List<TransferEntity>

    /**
     * Sends a verified row whose Drive copy the user has just trashed back to be checked again.
     * The verifier then finds the copy trashed and requeues the upload, so the phone original is
     * never offered for removal against a trashed copy.
     */
    @Query("UPDATE transfers SET status = 'UPLOADED' WHERE driveFileId = :driveFileId AND status = 'VERIFIED'")
    suspend fun recheckTrashedCopy(driveFileId: String): Int

    @Query("SELECT COUNT(*) FROM transfers WHERE status IN (:statuses)")
    suspend fun count(statuses: List<String>): Int

    @Query("SELECT COUNT(*) FROM transfers WHERE status IN (:statuses) AND substr(mediaUri, 1, length(:prefix)) != :prefix")
    suspend fun countWithoutPrefix(statuses: List<String>, prefix: String): Int

    @Query("UPDATE transfers SET destFolderId = :folderId WHERE id = :id")
    suspend fun setDest(id: Long, folderId: String)

    @Query("UPDATE transfers SET sessionUri = :sessionUri WHERE id = :id")
    suspend fun setSession(id: Long, sessionUri: String?)

    @Query("UPDATE transfers SET size = :size WHERE id = :id")
    suspend fun setSize(id: Long, size: Long)

    @Query("UPDATE transfers SET status = 'UPLOADING' WHERE id = :id AND status = 'QUEUED'")
    suspend fun markUploading(id: Long)

    @Query(
        """UPDATE transfers SET status = 'UPLOADED', driveFileId = :fileId, sessionUri = NULL, lastError = NULL
            WHERE id = :id AND status != 'CANCELLED'"""
    )
    suspend fun markUploaded(id: Long, fileId: String)

    @Query("UPDATE transfers SET status = :status, lastError = :error WHERE id = :id")
    suspend fun setStatus(id: Long, status: String, error: String?)

    /**
     * A verified file that no longer matches its Drive copy (or whose copy is gone or trashed) right
     * before removal (issue #2): it leaves VERIFIED as FAILED with [error], and forgets the Drive
     * copy so a retry uploads the phone file again. Neither copy is touched. Returns rows changed.
     */
    @Query(
        """UPDATE transfers SET status = 'FAILED', lastError = :error, driveFileId = NULL, sessionUri = NULL
            WHERE id = :id AND status = 'VERIFIED'"""
    )
    suspend fun keepBothCopies(id: Long, error: String): Int

    @Query("UPDATE transfers SET attempts = attempts + 1, lastError = :error WHERE id = :id")
    suspend fun noteError(id: Long, error: String)

    @Query(
        """UPDATE transfers SET status = 'QUEUED', sessionUri = NULL, driveFileId = NULL,
            attempts = attempts + 1, lastError = :error WHERE id = :id"""
    )
    suspend fun requeue(id: Long, error: String)

    @Query("UPDATE transfers SET status = 'REMOVED', lastError = NULL WHERE mediaUri IN (:uris) AND status = 'VERIFIED'")
    suspend fun markRemoved(uris: List<String>)

    @Query("DELETE FROM transfers WHERE mediaUri IN (:uris) AND status IN ('REMOVED', 'SAVED', 'FAILED', 'CANCELLED')")
    suspend fun purgeFinished(uris: List<String>)

    @Query("DELETE FROM transfers WHERE status IN ('REMOVED', 'SAVED', 'CANCELLED', 'FAILED')")
    suspend fun clearFinished()

    @Query("UPDATE transfers SET status = 'CANCELLED' WHERE id = :id AND status IN ('QUEUED', 'UPLOADING')")
    suspend fun cancel(id: Long)

    @Query("UPDATE transfers SET status = 'CANCELLED' WHERE status IN ('QUEUED', 'UPLOADING')")
    suspend fun cancelAllPending()

    @Query("UPDATE transfers SET status = 'QUEUED', lastError = NULL WHERE status = 'FAILED'")
    suspend fun retryFailed()

    /** Retries failed rows except files a phone trash request is sending ([blocked]). */
    @Query("UPDATE transfers SET status = 'QUEUED', lastError = NULL WHERE status = 'FAILED' AND mediaUri NOT IN (:blocked)")
    suspend fun retryFailedExcept(blocked: List<String>)
}

@Dao
interface PresetDao {
    @Query("SELECT * FROM presets ORDER BY createdAt")
    fun observe(): Flow<List<PresetEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(preset: PresetEntity)

    @Query("DELETE FROM presets WHERE folderId = :folderId")
    suspend fun delete(folderId: String)

    /** Pinned destinations are folder ids of one Drive account; they go when the account changes. */
    @Query("DELETE FROM presets")
    suspend fun clear()
}

/**
 * Version 2 added [FavoriteEntity] and version 3 added the saved-link downloads. Schema changes go through a real migration ([ALL_MIGRATIONS]),
 * never a destructive fallback, so an update never wipes the transfer ledger.
 */
@Database(
    entities = [
        TransferEntity::class, PresetEntity::class, FavoriteEntity::class,
        com.drivelift.app.feature.savelink.DownloadEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun transfers(): TransferDao
    abstract fun presets(): PresetDao
    abstract fun favorites(): FavoriteDao
    abstract fun downloads(): com.drivelift.app.feature.savelink.DownloadDao
}
