package com.drivelift.app.feature.vault

import com.drivelift.app.data.SourceMissingException
import com.drivelift.app.data.TransferDao
import com.drivelift.app.data.TransferEntity
import com.drivelift.app.data.TransferStatus
import com.drivelift.app.drive.DriveFile
import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.feature.vault.engine.VaultKind
import com.drivelift.app.feature.vault.engine.VaultStore
import com.drivelift.app.transfer.Destination
import com.drivelift.app.transfer.DriveCopyFence
import com.drivelift.app.transfer.LocalCopy
import com.drivelift.app.transfer.copiesMatch
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * Move to Drive for vault files, through the app's one upload pipeline: a vault file is queued as
 * an ordinary Transfers row (address `vault:<id>`), uploaded by [com.drivelift.app.transfer.TransferWorker],
 * checked by [com.drivelift.app.transfer.VerifyWorker] (size and MD5 of the Drive copy against the
 * vault copy read just now), and only then removed from the vault. There is no second uploader.
 *
 * The file's real name never leaves the encrypted vault list for the Transfers database: rows,
 * notifications and the island show [label] ("Vault video"), and the upload reads the real name
 * from the vault when it opens the Drive session.
 */
object VaultMoves {
    /** The start of every vault file's Transfers address. */
    const val PREFIX = "vault:"

    /** The folder Auto-organize puts vault files in: My Drive, DriveLift Backup, Vault. */
    const val FOLDER = "Vault"

    fun uriFor(id: String): String = PREFIX + id

    fun isVault(uri: String): Boolean = uri.startsWith(PREFIX)

    fun idOf(uri: String): String? = if (isVault(uri)) uri.removePrefix(PREFIX).takeIf { it.isNotBlank() } else null

    /** What Transfers, notifications and the island show for a vault file. */
    fun label(entry: VaultEntry): String = when (entry.kind) {
        VaultKind.IMAGE -> "Vault photo"
        VaultKind.VIDEO -> "Vault video"
        VaultKind.AUDIO -> "Vault audio"
        else -> "Vault file"
    }

    /** The Transfers row that moves [entry] to [dest]. */
    fun rowFor(entry: VaultEntry, dest: Destination): TransferEntity = TransferEntity(
        mediaUri = uriFor(entry.id),
        name = label(entry),
        mime = entry.mime,
        size = entry.size,
        dateModifiedMs = entry.addedAtMs,
        dateTakenMs = entry.addedAtMs,
        bucketName = FOLDER,
        destFolderId = dest.folderId,
        destLabel = dest.label,
    )

    /** The vault file behind [uri]. A file no longer in the vault ends its row as failed, with the reason. */
    fun entryFor(store: VaultStore, uri: String): VaultEntry {
        val id = idOf(uri) ?: throw SourceMissingException(NOT_IN_VAULT)
        // A list that cannot be read right now throws, and the row is tried again later.
        return store.list().firstOrNull { it.id == id } ?: throw SourceMissingException(NOT_IN_VAULT)
    }

    /** [entry]'s vault copy, positioned at [offset]. */
    fun openAt(store: VaultStore, entry: VaultEntry, offset: Long): InputStream {
        val input = store.openStream(entry)
        try {
            var left = offset
            val buffer = ByteArray(BUFFER)
            while (left > 0) {
                val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                if (n < 0) throw IOException("the vault file is shorter than expected")
                left -= n
            }
        } catch (e: Throwable) {
            input.close()
            throw e
        }
        return input
    }

    /**
     * Reads [entry]'s vault copy in full and returns its size and MD5, for the Drive check. The copy
     * must also match the size and SHA-256 recorded when it entered the vault; anything else throws
     * [SourceMissingException], so nothing is ever checked or removed against a copy that changed.
     */
    fun readCopy(store: VaultStore, entry: VaultEntry, onRead: (Long) -> Unit = {}): LocalCopy {
        val md5 = MessageDigest.getInstance("MD5")
        val sha = MessageDigest.getInstance("SHA-256")
        var count = 0L
        store.openStream(entry).use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                md5.update(buffer, 0, n)
                sha.update(buffer, 0, n)
                count += n
                onRead(count)
            }
        }
        val shaHex = sha.digest().toHex()
        // A copy that reads back different will not read back right later either: the row ends
        // (and the vault file stays), instead of holding the queue on endless retries.
        if (count != entry.size || shaHex != entry.sha256) throw SourceMissingException(READ_BACK_DIFFERS)
        return LocalCopy(count, md5.digest().toHex())
    }

    /** What happened to one checked vault file. */
    enum class Finish { REMOVED, KEPT, LATER }

    /**
     * Removes the vault file of a VERIFIED row from the vault. Its Drive copy is reserved in [fence]
     * first, so no Drive trash in DriveLift can take it meanwhile, and then the Drive copy is looked
     * up again ([remote]), since another Drive app may have changed or trashed it since the check.
     * The vault copy is the one just read for the check ([checked]) or, for a row verified in an
     * earlier run, read again now. A Drive copy that is gone, trashed or different keeps the vault
     * file and ends the row as failed with the reason. Anything that cannot be decided now (Drive
     * out of reach, the vault list not writable, an earlier mismatched copy not yet in Drive's
     * trash) leaves the row VERIFIED for the next pass.
     */
    suspend fun finish(
        row: TransferEntity,
        store: VaultStore,
        dao: TransferDao,
        fence: DriveCopyFence,
        remote: suspend (String) -> DriveFile?,
        checked: LocalCopy? = null,
    ): Finish {
        if (row.status != TransferStatus.VERIFIED.name || !isVault(row.mediaUri)) return Finish.LATER
        val copy = row.driveFileId ?: return Finish.LATER
        if (fence.beginRemoval(listOf(row.mediaUri to copy)).isEmpty()) return Finish.LATER
        try {
            val id = idOf(row.mediaUri) ?: return Finish.LATER
            val entry = try {
                store.list().firstOrNull { it.id == id }
            } catch (e: Exception) {
                return Finish.LATER
            }
            if (entry == null) {
                // Already gone from the vault (deleted there by hand): nothing is left to remove.
                dao.markRemoved(listOf(row.mediaUri))
                return Finish.REMOVED
            }
            // The vault list is the only record of an earlier mismatched copy: it stays until
            // that copy is in Drive's trash (cleanLegacyBadCopies).
            if (entry.driveBadFileId != null) return Finish.LATER
            val local = checked ?: try {
                readCopy(store, entry)
            } catch (e: Exception) {
                return Finish.LATER
            }
            val there = try {
                remote(copy)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                return Finish.LATER
            }
            if (there == null || there.trashed || !copiesMatch(local, there)) {
                dao.keepBothCopies(row.id, DRIVE_COPY_CHANGED)
                return Finish.KEPT
            }
            if (!store.delete(entry)) return Finish.LATER
            dao.markRemoved(listOf(row.mediaUri))
            return Finish.REMOVED
        } finally {
            fence.endRemoval(listOf(copy))
        }
    }

    /**
     * Moves to Drive's trash the mismatched Drive copies recorded by the former vault-only Send to
     * Drive (preview.94), each as the account that made it, and forgets them once trashed. A copy
     * that cannot be trashed now is kept on record and tried on the next pass. Returns how many
     * are still waiting and can be tried again (a copy recorded without its account cannot be
     * reached by any pass, so it is not counted; its vault file stays in the vault).
     */
    suspend fun cleanLegacyBadCopies(store: VaultStore, trash: suspend (fileId: String, account: String) -> Unit): Int {
        val waiting = try {
            store.list().filter { it.driveBadFileId != null }
        } catch (e: Exception) {
            return 1
        }
        var left = 0
        for (entry in waiting) {
            val bad = entry.driveBadFileId ?: continue
            val account = entry.driveAccount
            if (account == null) continue
            val done = try {
                trash(bad, account)
                store.forgetDriveBadFile(entry.id)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (!done) left++
        }
        return left
    }

    /** True when a mismatched Drive copy from preview.94's sender still waits to be trashed. */
    fun hasLegacyBadCopies(store: VaultStore): Boolean =
        try {
            store.list().any { it.driveBadFileId != null && it.driveAccount != null }
        } catch (e: Exception) {
            false
        }

    /** Every VERIFIED vault row in the ledger, for the pass that finishes earlier moves. */
    suspend fun verifiedRows(dao: TransferDao): List<TransferEntity> =
        // Filtered in the query, so verified phone files can never push vault rows past the limit.
        dao.byStatusWithPrefix(TransferStatus.VERIFIED.name, PREFIX, SWEEP_LIMIT)

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    const val NOT_IN_VAULT = "This file is no longer in the vault"
    const val READ_BACK_DIFFERS = "The vault copy did not read back as it went in"
    const val DRIVE_COPY_CHANGED =
        "The Drive copy was missing or different when the file was about to leave the vault, so the vault kept it"
    private const val BUFFER = 64 * 1024
    private const val SWEEP_LIMIT = 2_000
}
