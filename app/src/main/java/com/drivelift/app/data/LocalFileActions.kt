package com.drivelift.app.data

import android.content.ContentUris
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.provider.MediaStore
import com.drivelift.app.feature.whatsappsender.model.LocalSendItem
import com.drivelift.app.feature.whatsappsender.model.LocalSourceKind
import com.drivelift.app.transfer.Destination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

/**
 * The shared file actions for the phone's file browser (owner, 20 December 2026, on the APKs &
 * ZIPs details sheet: "No option for delete or move?"). The browser lists files by path, so these
 * turn a path into what the app's shared actions already take: Android's own address for the file
 * (for Move to Drive through Transfers, the trash, the vault and WhatsApp), and checked rename and
 * move inside this phone's storage.
 */
object LocalFileActions {
    private const val SCAN_TIMEOUT_MS = 10_000L

    /**
     * Android's media store address for [path]: found by its path, or added by a media scan when
     * Android has not listed it yet. Null when Android will not give one.
     */
    suspend fun mediaUriFor(context: Context, path: String): Uri? = withContext(Dispatchers.IO) {
        queryUri(context, path) ?: scan(context, path)
    }

    private fun queryUri(context: Context, path: String): Uri? = runCatching {
        val files = MediaStore.Files.getContentUri("external")
        context.contentResolver.query(
            files,
            arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE),
            "${MediaStore.Files.FileColumns.DATA} = ?",
            arrayOf(path),
            null,
        )?.use { c -> if (c.moveToFirst()) canonicalUri(c.getLong(0), c.getInt(1)) else null }
    }.getOrNull()

    /**
     * One address per file across the app: a photo or video gets the same images or video address
     * the Phone screen and the Transfers queue use, so a file is never queued twice or trashed while
     * a transfer from the other screen still needs it. Other files keep the files address.
     */
    fun canonicalUri(id: Long, mediaType: Int): Uri = ContentUris.withAppendedId(
        when (mediaType) {
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            else -> MediaStore.Files.getContentUri("external")
        },
        id,
    )

    /** True for an address Android's trash takes: an image, video or audio item. */
    fun trashable(uri: Uri): Boolean {
        val s = uri.toString()
        return listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
            .any { s.startsWith(it.toString() + "/") }
    }

    /**
     * Deletes files Android's trash does not take, after the user confirmed deleting them for good.
     * Returns the names deleted; a file that is gone or refuses is left out.
     */
    suspend fun deleteForGood(context: Context, paths: List<String>): List<String> = withContext(Dispatchers.IO) {
        val done = paths.filter { path -> runCatching { File(path).let { it.isFile && it.delete() } }.getOrDefault(false) }
        rescan(context, done)
        done.map { File(it).name }
    }

    /** Photos and videos go through Move to Drive; the queue's removal step knows only those. */
    fun movesToDrive(mime: String): Boolean = mime.startsWith("image/") || mime.startsWith("video/")

    private suspend fun scan(context: Context, path: String): Uri? = withTimeoutOrNull(SCAN_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            MediaScannerConnection.scanFile(context, arrayOf(path), null) { _, uri ->
                if (cont.isActive) cont.resume(uri)
            }
        }
    }

    /**
     * Every address the media store can give the same file: the Phone screen names a photo by its
     * images address and the browser by its files address, and both end in the same id.
     */
    fun sameFileAddresses(uri: Uri): List<String> {
        val id = runCatching { ContentUris.parseId(uri) }.getOrNull()?.takeIf { it >= 0 } ?: return listOf(uri.toString())
        return listOf(
            MediaStore.Files.getContentUri("external"),
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
        ).map { ContentUris.withAppendedId(it, id).toString() }.distinct()
    }

    /** Tells Android that files appeared or went, so other apps and the media store see it. */
    fun rescan(context: Context, paths: List<String>) {
        if (paths.isNotEmpty()) runCatching { MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null) }
    }

    /** One Transfers row for a browsed file, like a Phone screen file's. */
    fun transferRow(entry: LocalFsEntry, uri: Uri, dest: Destination): TransferEntity = TransferEntity(
        mediaUri = uri.toString(),
        name = entry.name,
        mime = entry.mimeType.ifBlank { "application/octet-stream" },
        size = entry.sizeBytes,
        dateModifiedMs = entry.lastModifiedMs,
        dateTakenMs = 0L,
        bucketName = File(entry.path).parentFile?.name.orEmpty().ifBlank { "Phone" },
        destFolderId = dest.folderId,
        destLabel = dest.label,
    )

    /** One WhatsApp sender item for a browsed file. */
    fun sendItem(entry: LocalFsEntry): LocalSendItem = LocalSendItem(
        id = "file:${entry.path}",
        name = entry.name,
        sizeBytes = entry.sizeBytes,
        mimeType = entry.mimeType.ifBlank { "application/octet-stream" },
        uriString = null,
        filePath = entry.path,
        isReadable = File(entry.path).canRead(),
        sourceKind = LocalSourceKind.LOCAL_FILE,
        relativeFolderPath = entry.relativeParent.trim('/'),
        bucketName = File(entry.path).parentFile?.name.orEmpty(),
    )

    /** Why [newName] cannot be the new name for a file among [siblings], or null when it can. */
    fun renameProblem(newName: String, currentName: String, siblings: Set<String>): String? {
        val name = newName.trim()
        return when {
            name.isEmpty() -> "Type a name."
            name == currentName -> "That is already its name."
            name == "." || name == ".." || '/' in name || '\u0000' in name -> "A name can't contain / or be . or .."
            name.length > 255 -> "That name is too long."
            siblings.any { it.equals(name, ignoreCase = true) } -> "A file with that name is already in this folder."
            else -> null
        }
    }

    /** Renames [path] in its folder. Returns the new path. */
    suspend fun rename(context: Context, path: String, newName: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val from = File(path)
            val parent = from.parentFile ?: error("This file has no folder.")
            renameProblem(newName, from.name, parent.list()?.toSet().orEmpty())?.let { error(it) }
            val to = File(parent, newName.trim())
            check(from.renameTo(to)) { "Android did not allow the rename." }
            rescan(context, listOf(from.path, to.path))
            to.path
        }
    }

    /** Whether [path] can be moved into [folder]: a different folder, and not into itself. */
    fun canMoveInto(path: String, folder: String): Boolean {
        val from = File(path)
        val target = File(folder)
        if (from.parentFile?.path == target.path) return false
        if (target.path == from.path || target.path.startsWith(from.path + File.separator)) return false
        return true
    }

    /** Outcome of moving files into a folder. */
    /** [held] are names a transfer needed at the moment of their move, so they stayed. */
    data class MoveResult(val moved: List<String>, val skipped: List<String>, val held: List<String> = emptyList())

    /**
     * Moves each of [paths] into [folder], never over an existing file. A file that cannot be
     * renamed across (another storage) is copied, read back by size and only then deleted.
     */
    suspend fun moveInto(
        context: Context,
        paths: List<String>,
        folder: String,
        /** Asked just before each file moves: false when a transfer needs it now, so it stays. */
        freeToMove: suspend (String) -> Boolean = { true },
    ): MoveResult = withContext(Dispatchers.IO) {
        val moved = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        val held = mutableListOf<String>()
        val target = File(folder)
        for (path in paths) {
            val from = File(path)
            val to = File(target, from.name)
            if (!freeToMove(path)) {
                held += from.name
                continue
            }
            if (!canMoveInto(path, folder) || to.exists() || !target.isDirectory) {
                skipped += from.name
                continue
            }
            val ok = from.renameTo(to) || runCatching {
                from.copyTo(to, overwrite = false)
                if (to.length() == from.length()) from.delete() else {
                    to.delete()
                    false
                }
            }.getOrDefault(false)
            if (ok) {
                moved += to.path
                rescan(context, listOf(from.path, to.path))
            } else {
                skipped += from.name
            }
        }
        MoveResult(moved, skipped, held)
    }
}
