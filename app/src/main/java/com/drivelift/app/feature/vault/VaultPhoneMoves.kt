package com.drivelift.app.feature.vault

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.feature.vault.engine.VaultExportResult
import com.drivelift.app.feature.vault.engine.VaultKind
import com.drivelift.app.feature.vault.engine.VaultStore
import java.io.IOException

/**
 * Move to a phone folder for vault files (owner request, 21 December 2026: the vault should offer
 * the phone's folders as well as Drive, like the Phone screen's move). A file is written into the
 * chosen folder as a normal, unencrypted photo or video, read back and compared with the vault
 * copy (size and SHA-256), and only then removed from the vault. A copy that does not match is
 * removed and the vault keeps the file.
 */
object VaultPhoneMoves {

    /**
     * The folder the owner chose: its name as the Phone screen shows it, its MediaStore path and
     * the storage volume it is on (the phone's own storage, an SD card or a USB drive).
     */
    data class Folder(
        val name: String,
        val relativePath: String,
        val volume: String = MediaStore.VOLUME_EXTERNAL_PRIMARY,
    )

    /** Which picked files can go to a phone folder: photos and videos only, as Android's folders take. */
    data class Plan(val movable: List<VaultEntry>, val other: List<VaultEntry>)

    fun plan(entries: List<VaultEntry>): Plan {
        val (movable, other) = entries.partition { it.kind == VaultKind.IMAGE || it.kind == VaultKind.VIDEO }
        return Plan(movable, other)
    }

    /** "Pictures/Holiday" or "Pictures/Holiday/" as MediaStore wants it: one trailing slash. */
    fun relativePathFor(path: String): String = path.trim().trim('/') + "/"

    /** Android accepts photos in DCIM and Pictures, and videos in DCIM, Movies and Pictures. */
    fun folderTakes(kind: VaultKind, relativePath: String): Boolean {
        val top = relativePath.trim('/').substringBefore('/')
        return when (kind) {
            VaultKind.IMAGE -> top == "DCIM" || top == "Pictures"
            VaultKind.VIDEO -> top == "DCIM" || top == "Pictures" || top == "Movies"
            else -> false
        }
    }

    sealed interface Result {
        /** Written, checked and removed from the vault, at [uri] under [savedName] (Android may add " (1)"). */
        data class Moved(val savedName: String, val uri: Uri) : Result

        /** Written and checked, but the vault copy could not be removed: both copies are kept. */
        data class CopiedKept(val savedName: String) : Result

        data class Failed(val reason: String) : Result
    }

    /**
     * Moves one vault file into [folder]. [sameBytes] reads the new file back and compares it with
     * the vault copy. Runs on a background thread.
     */
    fun moveOne(
        resolver: ContentResolver,
        store: VaultStore,
        entry: VaultEntry,
        folder: Folder,
        sameBytes: (Uri) -> Boolean?,
    ): Result {
        val kind = entry.kind
        if (!folderTakes(kind, folder.relativePath)) {
            return Result.Failed(
                if (kind == VaultKind.IMAGE) "Android keeps photos only in DCIM or Pictures folders"
                else "Android keeps videos only in DCIM, Movies or Pictures folders",
            )
        }
        val collection = when (kind) {
            // The folder's own volume, so a folder on an SD card gets the file there (Codex P2).
            VaultKind.IMAGE -> MediaStore.Images.Media.getContentUri(folder.volume)
            else -> MediaStore.Video.Media.getContentUri(folder.volume)
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, entry.name)
            put(MediaStore.MediaColumns.MIME_TYPE, entry.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder.relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = try {
            resolver.insert(collection, values)
        } catch (e: Exception) {
            null
        } ?: return Result.Failed("Android did not make room for it in ${folder.name}")
        var keep = false
        try {
            val written = resolver.openOutputStream(uri, "w")?.use { out -> store.export(entry, out) }
                ?: return Result.Failed("the new file could not be opened")
            if (written is VaultExportResult.Failed) return Result.Failed(written.reason)
            if (sameBytes(uri) != true) return Result.Failed("the copy did not match the vault file")
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            if (resolver.update(uri, done, null, null) < 1) throw IOException("Android did not finish the file")
            keep = true
            val savedName = displayName(resolver, uri) ?: entry.name
            val removed = runCatching { store.delete(entry) }.getOrDefault(false)
            return if (removed) Result.Moved(savedName, uri) else Result.CopiedKept(savedName)
        } catch (e: Exception) {
            return Result.Failed(e.message ?: "the file could not be written")
        } finally {
            if (!keep) runCatching { resolver.delete(uri, null, null) }
        }
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    /** What the vault says when the move ends. */
    fun message(folder: Folder, moved: Int, kept: Int, failed: List<Pair<VaultEntry, String>>, other: Int): String = buildString {
        if (moved > 0) {
            append(if (moved == 1) "1 file moved to ${folder.name}. " else "$moved files moved to ${folder.name}. ")
            append("On the phone they are normal files, not encrypted. ")
        }
        if (kept > 0) append(if (kept == 1) "1 file was copied but could not leave the vault, so both copies are kept. " else "$kept files were copied but could not leave the vault, so both copies are kept. ")
        if (failed.isNotEmpty()) {
            val (entry, reason) = failed.first()
            append(if (failed.size == 1) "${entry.name} stayed in the vault: $reason. " else "${failed.size} files stayed in the vault, for example ${entry.name}: $reason. ")
        }
        if (other > 0) append(if (other == 1) "1 file is not a photo or video, so it stayed. Export a copy to take it out. " else "$other files are not photos or videos, so they stayed. Export a copy to take them out. ")
        if (isEmpty()) append("Nothing was moved.")
    }.trim()
}
