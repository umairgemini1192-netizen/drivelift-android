package com.drivelift.app.data

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.media.ThumbnailUtils
import android.os.CancellationSignal
import android.util.Size
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.key.Keyer
import coil.request.Options
import coil.size.pxOrElse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

/**
 * A request for the small picture of a photo or video in the phone file browser, by path.
 * [modifiedMs] and [sizeBytes] are part of the cache key, so an edited file gets a new picture.
 */
data class LocalFileThumb(
    val path: String,
    val video: Boolean,
    val modifiedMs: Long,
    val sizeBytes: Long,
) {
    companion object {
        /** The picture to show for [entry], or null when it is not a photo or video. */
        fun of(entry: LocalFsEntry): LocalFileThumb? = when (entry.fileType) {
            LocalFileType.IMAGE -> LocalFileThumb(entry.path, video = false, entry.lastModifiedMs, entry.sizeBytes)
            LocalFileType.VIDEO -> LocalFileThumb(entry.path, video = true, entry.lastModifiedMs, entry.sizeBytes)
            else -> null
        }

        /** The picture for a folder: its preview child, keyed by that child's own date and size. */
        fun ofFolder(entry: LocalFsEntry): LocalFileThumb? {
            val path = entry.previewPath ?: return null
            val video = classifyLocalFile(File(path).name, isDirectory = false) == LocalFileType.VIDEO
            return LocalFileThumb(path, video = video, entry.previewModifiedMs, entry.previewSizeBytes)
        }
    }
}

/**
 * Makes the small picture for a [LocalFileThumb] with Android's [ThumbnailUtils], which uses the
 * thumbnail a camera stores inside a photo when there is one and samples the picture down
 * otherwise, and takes one frame for a video. The full original is never decoded at full size.
 *
 * Coil keeps the result in its memory cache under [ThumbKeyer]'s key, so scrolling back to the
 * same files shows them at once. A file Android cannot read gives an error, and the tile keeps
 * its type icon.
 */
class LocalFileThumbFetcher(
    private val data: LocalFileThumb,
    private val options: Options,
    private val load: (thumb: LocalFileThumb, size: Size, signal: CancellationSignal) -> Bitmap,
) : Fetcher {

    override suspend fun fetch(): FetchResult {
        val width = options.size.width.pxOrElse { DEFAULT_EDGE_PX }
        val height = options.size.height.pxOrElse { DEFAULT_EDGE_PX }
        val signal = CancellationSignal()
        // A tile scrolled away cancels its request, and that must stop Android's work at once
        // (see MediaThumbnailFetcher for why this listens for cancelling, not completion).
        @OptIn(InternalCoroutinesApi::class)
        val handle = currentCoroutineContext()[Job]?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) {
            signal.cancel()
        }
        val bitmap = try {
            load(data, Size(width, height), signal)
        } catch (e: CancellationException) {
            throw e
        } finally {
            handle?.dispose()
        }
        currentCoroutineContext().ensureActive()
        return DrawableResult(
            drawable = BitmapDrawable(options.context.resources, bitmap),
            isSampled = true,
            dataSource = DataSource.DISK,
        )
    }

    class Factory(
        private val load: ((LocalFileThumb, Size, CancellationSignal) -> Bitmap)? = null,
    ) : Fetcher.Factory<LocalFileThumb> {
        override fun create(data: LocalFileThumb, options: Options, imageLoader: ImageLoader): Fetcher =
            LocalFileThumbFetcher(data, options, load ?: { thumb, size, signal -> loadWithAndroid(thumb, size, signal) })
    }

    /** Memory-cache key: the path plus the file's change time and size. */
    class ThumbKeyer : Keyer<LocalFileThumb> {
        override fun key(data: LocalFileThumb, options: Options): String = cacheKey(data)
    }

    companion object {
        /** Used when a request does not say how large the image will be shown. */
        const val DEFAULT_EDGE_PX = 256

        fun cacheKey(data: LocalFileThumb): String =
            "local-thumb:${data.path}:${data.modifiedMs}:${data.sizeBytes}"

        private fun loadWithAndroid(thumb: LocalFileThumb, size: Size, signal: CancellationSignal): Bitmap {
            val file = File(thumb.path)
            return if (thumb.video) {
                ThumbnailUtils.createVideoThumbnail(file, size, signal)
            } else {
                ThumbnailUtils.createImageThumbnail(file, size, signal)
            }
        }
    }
}
