package com.drivelift.app.feature.vault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Size
import com.drivelift.app.feature.vault.engine.canonicalMediaUri
import java.io.ByteArrayOutputStream

/** A file the user picked to move into the vault. */
internal data class PickedFile(
    val uri: Uri,
    val name: String,
    /** Size reported by the source, or -1 when it reports none. */
    val size: Long,
    val mime: String,
    /** The phone file's MediaStore address, or null when the file is not phone media. */
    val mediaUri: String?,
)

/** Reads what the source says about [uri]. Never opens or changes the file itself. */
internal fun describePicked(context: Context, uri: Uri): PickedFile {
    val resolver = context.contentResolver
    var name = ""
    var size = -1L
    runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameAt = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeAt = c.getColumnIndex(OpenableColumns.SIZE)
                if (nameAt >= 0 && !c.isNull(nameAt)) name = c.getString(nameAt).orEmpty()
                if (sizeAt >= 0 && !c.isNull(sizeAt)) size = c.getLong(sizeAt)
            }
        }
    }
    if (name.isBlank()) name = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
    val mime = runCatching { resolver.getType(uri) }.getOrNull().orEmpty()
    return PickedFile(uri = uri, name = name, size = size, mime = mime, mediaUri = mediaUriFor(context, uri))
}

/**
 * The MediaStore address of a picked file, in DriveLift's usual form, or null when it is not a
 * file on this phone's shared storage (for example a cloud file or another app's document).
 */
internal fun mediaUriFor(context: Context, uri: Uri): String? {
    if (uri.authority == MediaStore.AUTHORITY) return canonicalMediaUri(uri.toString())
    val media = runCatching { MediaStore.getMediaUri(context, uri) }.getOrNull() ?: return null
    return canonicalMediaUri(media.toString())
}

/** A small JPEG preview of a picked photo or video, or null when there is none. */
internal fun thumbnailFor(context: Context, uri: Uri, mime: String): ByteArray? {
    if (!mime.startsWith("image/") && !mime.startsWith("video/")) return null
    val px = THUMBNAIL_PX
    val bitmap = runCatching { context.contentResolver.loadThumbnail(uri, Size(px, px), null) }.getOrNull()
        ?: if (mime.startsWith("image/")) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                    val longest = maxOf(info.size.width, info.size.height)
                    var sample = 1
                    while (longest / (sample * 2) >= px) sample *= 2
                    decoder.setTargetSampleSize(sample)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }.getOrNull()
        } else {
            null
        }
    bitmap ?: return null
    return try {
        ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, THUMBNAIL_QUALITY, out)
            out.toByteArray()
        }
    } finally {
        bitmap.recycle()
    }
}

private const val THUMBNAIL_PX = 384
private const val THUMBNAIL_QUALITY = 82
