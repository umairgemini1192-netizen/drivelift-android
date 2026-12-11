package com.drivelift.app.data

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The details of one phone file or folder that the list does not already carry, read on demand
 * when the details sheet opens. Every field is null when it does not apply or could not be read,
 * so the sheet leaves that line out instead of showing a wrong value.
 */
data class LocalFileDetails(
    /** Pixel size of a photo or video, as stored (a portrait video reports its upright size). */
    val width: Int? = null,
    val height: Int? = null,
    /** Length of a video or audio file. */
    val durationMs: Long? = null,
    /** For a folder: the size of every file inside it, at any depth. */
    val folderBytes: Long? = null,
    /** For a folder: how many files are inside it, at any depth. */
    val folderFiles: Int? = null,
    /** For a folder: how many folders are inside it, at any depth. */
    val folderFolders: Int? = null,
    /** True when the folder was too large to count to the end; the totals are then a lower bound. */
    val folderPartial: Boolean = false,
    /** For a folder: false when the folder itself could not be read, so nothing was counted. */
    val folderReadable: Boolean = true,
)

/** Totals for everything inside a folder. */
data class FolderTotals(
    val bytes: Long,
    val files: Int,
    val folders: Int,
    val partial: Boolean,
    /** False when [bytes] and the counts say nothing because the folder itself could not be read. */
    val readable: Boolean = true,
)

/** What Android reports about a video or audio file. */
data class MediaInfo(
    val width: Int?,
    val height: Int?,
    val durationMs: Long?,
)

/**
 * Reads [LocalFileDetails] for a [LocalFsEntry]. The readers are parameters so tests can supply
 * fixed answers; the defaults ask Android.
 */
class LocalFileDetailsReader(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val imageSize: (File) -> Pair<Int, Int>? = { readImageSize(it) },
    private val mediaInfo: (File) -> MediaInfo? = { readMediaInfo(it) },
) {

    suspend fun read(entry: LocalFsEntry): LocalFileDetails = withContext(dispatcher) {
        val file = File(entry.path)
        when {
            entry.isDirectory -> {
                val context = currentCoroutineContext()
                val totals = folderTotals(file, isActive = { context.isActive })
                LocalFileDetails(
                    folderBytes = totals.bytes,
                    folderFiles = totals.files,
                    folderFolders = totals.folders,
                    folderPartial = totals.partial,
                    folderReadable = totals.readable,
                )
            }
            entry.fileType == LocalFileType.IMAGE -> {
                val size = runCatching { imageSize(file) }.getOrNull()
                LocalFileDetails(width = size?.first, height = size?.second)
            }
            entry.fileType == LocalFileType.VIDEO || entry.fileType == LocalFileType.AUDIO -> {
                val info = runCatching { mediaInfo(file) }.getOrNull()
                LocalFileDetails(
                    width = info?.width,
                    height = info?.height,
                    durationMs = info?.durationMs,
                )
            }
            else -> LocalFileDetails()
        }
    }

    companion object {
        /** Stops a folder count after this many entries, so a huge tree cannot hold the sheet open. */
        const val MAX_FOLDER_ENTRIES = 50_000
        private const val MAX_FOLDER_DEPTH = 24

        /**
         * Adds up every file inside [dir], at any depth, without following a folder twice (links).
         * Hidden entries count, because they take space too. Stops early, marking the result
         * partial, after [maxEntries] entries or when [isActive] turns false. A folder that cannot be
         * read also marks it partial (and, for [dir] itself, not readable); the rest is still counted.
         */
        fun folderTotals(
            dir: File,
            maxEntries: Int = MAX_FOLDER_ENTRIES,
            isActive: () -> Boolean = { true },
        ): FolderTotals {
            var bytes = 0L
            var files = 0
            var folders = 0
            var seen = 0
            var partial = false
            val visited = HashSet<String>()
            var unreadable = false
            var rootUnreadable = false

            fun walk(current: File, depth: Int) {
                if (partial) return
                if (depth > MAX_FOLDER_DEPTH) {
                    partial = true
                    return
                }
                val canonical = runCatching { current.canonicalPath }.getOrNull() ?: current.absolutePath
                if (!visited.add(canonical)) return
                val children = runCatching { current.listFiles() }.getOrNull()
                if (children == null) {
                    // An unreadable folder: what was counted is a lower bound, not the total.
                    // Counting goes on in its readable neighbours.
                    if (depth == 0) rootUnreadable = true
                    unreadable = true
                    return
                }
                for (child in children) {
                    if (seen >= maxEntries || !isActive()) {
                        partial = true
                        return
                    }
                    seen++
                    if (child.isDirectory) {
                        folders++
                        walk(child, depth + 1)
                        if (partial) return
                    } else if (child.isFile) {
                        files++
                        bytes += child.length().coerceAtLeast(0L)
                    }
                }
            }

            walk(dir, 0)
            return FolderTotals(
                bytes = bytes,
                files = files,
                folders = folders,
                partial = partial || unreadable,
                readable = !rootUnreadable,
            )
        }

        /** Width and height of a picture, read from its header only (the picture is not decoded). */
        fun readImageSize(file: File): Pair<Int, Int>? {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, options)
            val w = options.outWidth
            val h = options.outHeight
            return if (w > 0 && h > 0) w to h else null
        }

        /** Size (upright) and length of a video, or length of an audio file. */
        fun readMediaInfo(file: File): MediaInfo? {
            val retriever = MediaMetadataRetriever()
            return try {
                retriever.setDataSource(file.absolutePath)
                val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                val (w, h) = uprightSize(rawW, rawH, rotation)
                MediaInfo(width = w, height = h, durationMs = duration?.takeIf { it > 0 })
            } catch (e: Exception) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }

        /** A video stored sideways with a 90 or 270 degree rotation plays upright, so its sides swap. */
        fun uprightSize(width: Int?, height: Int?, rotation: Int): Pair<Int?, Int?> {
            val turned = ((rotation % 360) + 360) % 360
            return if (turned == 90 || turned == 270) height to width else width to height
        }
    }
}
