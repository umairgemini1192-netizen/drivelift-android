package com.drivelift.app.feature.vault.engine

import com.google.crypto.tink.StreamingAead
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.SeekableByteChannel
import java.security.MessageDigest
import java.util.UUID

/**
 * The encrypted vault on disk, in app-private no-backup storage:
 *
 * - `vault-key.bin`: the sealed key ([SealedKeysetVaultKeys]).
 * - `index.bin`: the encrypted list of files (names, types, sizes, checksums).
 * - `items/<id>.data`: one encrypted file. `items/<id>.thumb`: its encrypted thumbnail.
 *
 * Every file is encrypted with Tink streaming AEAD; the associated data binds each ciphertext to
 * its own id and role, so files cannot be swapped or renamed on disk without failing to open.
 * Plaintext is never written to disk: it only exists in memory while it is read.
 */
class VaultStore(
    private val root: File,
    private val keys: VaultKeys,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString().replace("-", "") },
) {
    private val itemsDir = File(root, ITEMS_DIR)
    private val indexFile = File(root, INDEX_FILE)
    private val indexLock = Any()

    /** The files in the vault, newest first. */
    fun list(): List<VaultEntry> = synchronized(indexLock) { readIndex() }.sortedByDescending { it.addedAtMs }

    /**
     * Encrypts [source] into the vault. The entry is added only after the encrypted copy was read
     * back and its size and SHA-256 equal what was read from the source (and [expectedSize], when
     * the source reported one). On any failure nothing stays in the vault. The source is never
     * modified or deleted here.
     */
    fun import(
        source: InputStream,
        name: String,
        mime: String,
        expectedSize: Long,
        thumbnail: ByteArray? = null,
        isCancelled: () -> Boolean = { false },
        beforeCommit: () -> Boolean = { true },
        sourceApp: String? = null,
    ): VaultImportResult {
        if (isCancelled()) return VaultImportResult.Failed("cancelled")
        val aead = keys.streamingAead()
        // Read the index first: an index that cannot be read is never overwritten.
        synchronized(indexLock) { readIndex() }
        itemsDir.mkdirs()
        val id = newId()
        val part = File(itemsDir, "$id$DATA_SUFFIX$PART_SUFFIX")
        val data = File(itemsDir, "$id$DATA_SUFFIX")
        val thumb = File(itemsDir, "$id$THUMB_SUFFIX")
        var indexed = false
        try {
            val digest = MessageDigest.getInstance(SHA_256)
            var written = 0L
            aead.newEncryptingStream(SyncOnClose(FileOutputStream(part)), aad(DATA_ROLE, id)).use { out ->
                val buffer = ByteArray(BUFFER_BYTES)
                while (true) {
                    if (isCancelled()) return VaultImportResult.Failed("cancelled")
                    val n = source.read(buffer)
                    if (n < 0) break
                    if (n == 0) continue
                    digest.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                    written += n
                }
            }
            if (isCancelled()) return VaultImportResult.Failed("cancelled")
            val sourceSha = digest.digest().toHex()
            if (expectedSize >= 0 && expectedSize != written) {
                return VaultImportResult.Failed("only $written of $expectedSize bytes could be read")
            }
            val check = readBack(aead, part, id)
            if (check.first != written || check.second != sourceSha) {
                return VaultImportResult.Failed("the encrypted copy did not match the original")
            }
            if (!part.renameTo(data)) {
                return VaultImportResult.Failed("the encrypted copy could not be saved")
            }
            val hasThumb = thumbnail != null && writeThumbnail(aead, id, thumbnail, thumb)
            val entry = VaultEntry(
                id = id,
                name = name.ifBlank { "Unnamed file" },
                mime = mime.ifBlank { DEFAULT_MIME },
                size = written,
                sha256 = sourceSha,
                addedAtMs = clock(),
                hasThumbnail = hasThumb,
                sourceApp = sourceApp?.takeIf { it.isNotBlank() },
            )
            synchronized(indexLock) {
                if (isCancelled() || !beforeCommit()) return VaultImportResult.Failed("cancelled")
                writeIndex(aead, readIndex() + entry)
                indexed = readIndex().any { it.id == id && it.sha256 == sourceSha }
            }
            if (!indexed) return VaultImportResult.Failed("the vault list could not be updated")
            return VaultImportResult.Verified(entry)
        } catch (e: VaultKeyUnavailableException) {
            throw e
        } catch (e: VaultIndexUnreadableException) {
            throw e
        } catch (e: Exception) {
            return VaultImportResult.Failed(e.message ?: "the file could not be encrypted")
        } finally {
            part.delete()
            if (!indexed) {
                data.delete()
                thumb.delete()
            }
        }
    }

    /** Decrypts [entry] as a stream. The caller closes it. */
    fun openStream(entry: VaultEntry): InputStream =
        keys.streamingAead().newDecryptingStream(FileInputStream(dataFile(entry.id)), aad(DATA_ROLE, entry.id))

    /** Decrypts [entry] with random access (for video and audio seeking). The caller closes it. */
    fun openSeekable(entry: VaultEntry): SeekableByteChannel =
        keys.streamingAead().newSeekableDecryptingChannel(
            FileInputStream(dataFile(entry.id)).channel,
            aad(DATA_ROLE, entry.id),
        )

    /** The decrypted thumbnail (JPEG bytes), or null when there is none or it cannot be read. */
    fun readThumbnail(entry: VaultEntry): ByteArray? {
        if (!entry.hasThumbnail) return null
        val file = File(itemsDir, "${entry.id}$THUMB_SUFFIX")
        if (!file.exists()) return null
        return try {
            keys.streamingAead().newDecryptingStream(FileInputStream(file), aad(THUMB_ROLE, entry.id)).use { it.readBytes() }
        } catch (e: VaultKeyUnavailableException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Writes [entry] out as a normal file to [out] and checks the bytes written against the size
     * and SHA-256 recorded when it was added. The vault copy stays. The caller closes [out].
     */
    fun export(entry: VaultEntry, out: OutputStream): VaultExportResult = try {
        val digest = MessageDigest.getInstance(SHA_256)
        var count = 0L
        openStream(entry).use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (n == 0) continue
                digest.update(buffer, 0, n)
                out.write(buffer, 0, n)
                count += n
            }
        }
        out.flush()
        if (count == entry.size && digest.digest().toHex() == entry.sha256) {
            VaultExportResult.Exported(count)
        } else {
            VaultExportResult.Failed("the exported copy did not match the vault copy")
        }
    } catch (e: VaultKeyUnavailableException) {
        throw e
    } catch (e: Exception) {
        VaultExportResult.Failed(e.message ?: "the file could not be written")
    }

    /**
     * Deletes [entry] from the vault for good: it leaves the index first, then its encrypted
     * files are removed. Returns false if the index could not be updated (nothing was deleted).
     */
    fun delete(entry: VaultEntry): Boolean {
        val aead = keys.streamingAead()
        synchronized(indexLock) {
            val current = readIndex()
            if (current.none { it.id == entry.id }) return true
            writeIndex(aead, current.filterNot { it.id == entry.id })
            if (readIndex().any { it.id == entry.id }) return false
        }
        dataFile(entry.id).delete()
        File(itemsDir, "${entry.id}$THUMB_SUFFIX").delete()
        return true
    }

    /**
     * Ends the waits left by the former vault-only Send to Drive (preview.94): vault files now go
     * to Drive through Move to Drive and the app's Transfers queue. Returns how many were waiting,
     * so the owner can be told to move them again. Nothing is uploaded or removed here.
     */
    fun clearLegacyDriveQueue(): Int {
        val aead = keys.streamingAead()
        synchronized(indexLock) {
            val current = readIndex()
            val waiting = current.count { it.waitingForDrive }
            if (waiting == 0) return 0
            writeIndex(
                aead,
                current.map {
                    when {
                        !it.waitingForDrive -> it
                        // A mismatched Drive copy still to be trashed keeps its account, so the
                        // cleanup (VaultMoves.cleanLegacyBadCopies) can still reach it.
                        it.driveBadFileId != null -> it.copy(driveQueuedAtMs = 0L, driveSession = null)
                        else -> it.copy(driveQueuedAtMs = 0L, driveSession = null, driveAccount = null)
                    }
                },
            )
            return waiting
        }
    }

    /** Forgets [id]'s mismatched Drive copy once it is in Drive's trash. False if nothing was written. */
    fun forgetDriveBadFile(id: String): Boolean {
        val aead = keys.streamingAead()
        synchronized(indexLock) {
            val current = readIndex()
            if (current.none { it.id == id }) return false
            writeIndex(aead, current.map { if (it.id == id) it.copy(driveBadFileId = null, driveAccount = null) else it })
            return readIndex().any { it.id == id && it.driveBadFileId == null }
        }
    }

    private fun dataFile(id: String): File {
        require(ID_PATTERN.matches(id)) { "not a vault id" }
        return File(itemsDir, "$id$DATA_SUFFIX")
    }

    private fun readBack(aead: StreamingAead, file: File, id: String): Pair<Long, String> {
        val digest = MessageDigest.getInstance(SHA_256)
        var count = 0L
        aead.newDecryptingStream(FileInputStream(file), aad(DATA_ROLE, id)).use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (n == 0) continue
                digest.update(buffer, 0, n)
                count += n
            }
        }
        return count to digest.digest().toHex()
    }

    private fun writeThumbnail(aead: StreamingAead, id: String, bytes: ByteArray, target: File): Boolean = try {
        val part = File(itemsDir, "$id$THUMB_SUFFIX$PART_SUFFIX")
        aead.newEncryptingStream(SyncOnClose(FileOutputStream(part)), aad(THUMB_ROLE, id)).use { it.write(bytes) }
        val ok = part.renameTo(target)
        if (!ok) part.delete()
        ok
    } catch (e: Exception) {
        false
    }

    /**
     * Editor drafts for vault videos, kept inside the vault and encrypted with its key (owner
     * report, 23 December 2026 PKT: vault edits were lost because none were kept). Each draft is
     * bound to its project id, so one cannot be swapped for another.
     */
    fun editorDraftStore(): com.drivelift.app.feature.editor.EditorDraftStore =
        com.drivelift.app.feature.editor.EditorDraftStore(
            File(root, DRAFTS_DIR),
            object : com.drivelift.app.feature.editor.EditorDraftIo {
                override fun write(file: File, projectId: String, text: String) {
                    keys.streamingAead().newEncryptingStream(SyncOnClose(FileOutputStream(file)), aad(DRAFT_ROLE, projectId))
                        .use { it.write(text.toByteArray(Charsets.UTF_8)) }
                }

                override fun read(file: File, projectId: String): String =
                    keys.streamingAead().newDecryptingStream(FileInputStream(file), aad(DRAFT_ROLE, projectId))
                        .use { it.readBytes().toString(Charsets.UTF_8) }
            },
        )

    /** Callers hold [indexLock]. */
    private fun readIndex(): List<VaultEntry> {
        if (!indexFile.exists()) return emptyList()
        val aead = keys.streamingAead()
        val json = try {
            aead.newDecryptingStream(FileInputStream(indexFile), aad(INDEX_ROLE, INDEX_ROLE)).use { it.readBytes() }
                .toString(Charsets.UTF_8)
        } catch (e: Exception) {
            throw VaultIndexUnreadableException("The vault list could not be decrypted.", e)
        }
        return try {
            val items = JSONObject(json).getJSONArray("items")
            (0 until items.length()).map { i ->
                val o = items.getJSONObject(i)
                VaultEntry(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    mime = o.getString("mime"),
                    size = o.getLong("size"),
                    sha256 = o.getString("sha256"),
                    addedAtMs = o.getLong("addedAt"),
                    hasThumbnail = o.optBoolean("thumb", false),
                    driveFileId = o.optString("drive", "").ifBlank { null },
                    sentToDriveAtMs = o.optLong("driveAt", 0L),
                    driveQueuedAtMs = o.optLong("driveQueued", 0L),
                    driveSession = o.optString("driveSession", "").ifBlank { null },
                    driveBadFileId = o.optString("driveBad", "").ifBlank { null },
                    driveAccount = o.optString("driveAccount", "").ifBlank { null },
                    sourceApp = o.optString("sourceApp", "").ifBlank { null },
                )
            }
        } catch (e: Exception) {
            throw VaultIndexUnreadableException("The vault list is damaged.", e)
        }
    }

    /** Callers hold [indexLock]. Written to a temporary file, synced, then renamed over the old index. */
    private fun writeIndex(aead: StreamingAead, entries: List<VaultEntry>) {
        root.mkdirs()
        val items = JSONArray()
        entries.forEach { e ->
            items.put(
                JSONObject()
                    .put("id", e.id)
                    .put("name", e.name)
                    .put("mime", e.mime)
                    .put("size", e.size)
                    .put("sha256", e.sha256)
                    .put("addedAt", e.addedAtMs)
                    .put("thumb", e.hasThumbnail)
                    .apply {
                        e.driveFileId?.let { put("drive", it) }
                        if (e.sentToDriveAtMs > 0) put("driveAt", e.sentToDriveAtMs)
                        if (e.driveQueuedAtMs > 0) put("driveQueued", e.driveQueuedAtMs)
                        e.driveSession?.let { put("driveSession", it) }
                        e.driveBadFileId?.let { put("driveBad", it) }
                        e.driveAccount?.let { put("driveAccount", it) }
                        e.sourceApp?.takeIf { it.isNotBlank() }?.let { put("sourceApp", it) }
                    },
            )
        }
        val bytes = JSONObject().put("version", INDEX_VERSION).put("items", items).toString().toByteArray(Charsets.UTF_8)
        val part = File(root, "$INDEX_FILE$PART_SUFFIX")
        aead.newEncryptingStream(SyncOnClose(FileOutputStream(part)), aad(INDEX_ROLE, INDEX_ROLE)).use { it.write(bytes) }
        if (!part.renameTo(indexFile)) {
            part.delete()
            throw IOException("the vault list could not be saved")
        }
    }

    /** Flushes the file to storage before it is closed, so a rename after it never points at partial data. */
    private class SyncOnClose(private val file: FileOutputStream) : FilterOutputStream(file) {
        private var closed = false

        override fun write(b: ByteArray, off: Int, len: Int) {
            file.write(b, off, len)
        }

        override fun close() {
            if (closed) return
            closed = true
            try {
                file.flush()
                file.fd.sync()
            } finally {
                file.close()
            }
        }
    }

    companion object {
        const val ITEMS_DIR = "items"
        const val INDEX_FILE = "index.bin"
        const val DATA_SUFFIX = ".data"
        const val THUMB_SUFFIX = ".thumb"
        const val PART_SUFFIX = ".part"
        const val DEFAULT_MIME = "application/octet-stream"
        private const val INDEX_VERSION = 1
        private const val SHA_256 = "SHA-256"
        private const val BUFFER_BYTES = 64 * 1024
        private const val DATA_ROLE = "data"
        private const val THUMB_ROLE = "thumb"
        private const val DRAFT_ROLE = "editor-draft"
        private const val DRAFTS_DIR = "editor-drafts"
        private const val INDEX_ROLE = "index"
        private val ID_PATTERN = Regex("[A-Za-z0-9]{8,64}")

        private fun aad(role: String, id: String): ByteArray = "drivelift-vault/v1/$role/$id".toByteArray(Charsets.UTF_8)

        private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
