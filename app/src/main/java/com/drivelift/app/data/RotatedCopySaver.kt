package com.drivelift.app.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer

/** The longest edge, in pixels, of a turned copy that has to be drawn again (not a JPEG). */
internal const val ROTATED_COPY_MAX_EDGE = 4096

/** Clockwise quarter-turn order of the EXIF orientation values, plain and mirrored. */
private val EXIF_TURN_ORDER = intArrayOf(
    ExifInterface.ORIENTATION_NORMAL,
    ExifInterface.ORIENTATION_ROTATE_90,
    ExifInterface.ORIENTATION_ROTATE_180,
    ExifInterface.ORIENTATION_ROTATE_270,
)
private val EXIF_MIRRORED_TURN_ORDER = intArrayOf(
    ExifInterface.ORIENTATION_FLIP_HORIZONTAL,
    ExifInterface.ORIENTATION_TRANSVERSE,
    ExifInterface.ORIENTATION_FLIP_VERTICAL,
    ExifInterface.ORIENTATION_TRANSPOSE,
)

/**
 * The EXIF orientation that shows a picture tagged [orientation] turned a further [quarterTurns]
 * clockwise. A missing or unknown tag counts as upright.
 */
fun exifOrientationAfterTurns(orientation: Int, quarterTurns: Int): Int {
    val turns = Math.floorMod(quarterTurns, 4)
    val plain = EXIF_TURN_ORDER.indexOf(orientation)
    if (plain >= 0) return EXIF_TURN_ORDER[(plain + turns) % 4]
    val mirrored = EXIF_MIRRORED_TURN_ORDER.indexOf(orientation)
    if (mirrored >= 0) return EXIF_MIRRORED_TURN_ORDER[(mirrored + turns) % 4]
    return EXIF_TURN_ORDER[turns]
}

/** True for pictures whose turned copy keeps every original pixel (only the EXIF tag changes). */
fun isJpeg(mime: String, name: String): Boolean =
    mime.equals("image/jpeg", ignoreCase = true) || mime.equals("image/jpg", ignoreCase = true) ||
        name.endsWith(".jpg", ignoreCase = true) || name.endsWith(".jpeg", ignoreCase = true)

/**
 * The name and type a turned copy is saved under. A JPEG stays a JPEG with every pixel kept; a
 * PNG stays a PNG; anything else (HEIC, WebP, GIF) is drawn again as a JPEG.
 * "IMG_0042.jpg" becomes "IMG_0042_rotated.jpg".
 */
fun rotatedCopyName(sourceName: String, mime: String): Pair<String, String> {
    val base = sourceName.substringBeforeLast('.').ifBlank { "photo" }
        .replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').take(80).ifBlank { "photo" }
    val png = mime.equals("image/png", ignoreCase = true) || sourceName.endsWith(".png", ignoreCase = true)
    return when {
        isJpeg(mime, sourceName) -> "${base}_rotated.jpg" to "image/jpeg"
        png -> "${base}_rotated.png" to "image/png"
        else -> "${base}_rotated.jpg" to "image/jpeg"
    }
}

/**
 * Saves a copy of the picture in [bytes] turned [quarterTurns] clockwise into Pictures/DriveLift,
 * and returns the copy's name, or null when it could not be saved. The original file, on the
 * phone or in Google Drive, is never changed. A JPEG copy keeps every original pixel and only its
 * EXIF orientation tag changes; any other picture is drawn again, turned, at up to
 * [ROTATED_COPY_MAX_EDGE] pixels.
 */
fun saveRotatedCopy(
    context: Context,
    bytes: ByteArray,
    mime: String,
    sourceName: String,
    quarterTurns: Int,
): String? {
    val turns = Math.floorMod(quarterTurns, 4)
    if (turns == 0 || bytes.isEmpty()) return null
    val (name, outMime) = rotatedCopyName(sourceName, mime)
    return if (isJpeg(mime, sourceName)) {
        saveTurnedJpeg(context, bytes, turns, name)
    } else {
        saveRedrawnCopy(context, bytes, turns, name, outMime)
    }
}

private fun saveTurnedJpeg(context: Context, bytes: ByteArray, turns: Int, name: String): String? {
    val temp = File(context.cacheDir, "rotated-copy-${System.nanoTime()}.jpg")
    return try {
        temp.writeBytes(bytes)
        val exif = ExifInterface(temp.absolutePath)
        val current = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, exifOrientationAfterTurns(current, turns).toString())
        exif.saveAttributes()
        insertIntoPictures(context, name, "image/jpeg") { out ->
            temp.inputStream().use { it.copyTo(out) }
            true
        }?.let { name }
    } catch (_: Exception) {
        null
    } finally {
        temp.delete()
    }
}

private fun saveRedrawnCopy(context: Context, bytes: ByteArray, turns: Int, name: String, outMime: String): String? {
    var decoded: Bitmap? = null
    var turned: Bitmap? = null
    return try {
        // ImageDecoder applies the picture's own EXIF orientation, so the turn starts upright.
        val source: Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val edge = maxOf(info.size.width, info.size.height)
            var sample = 1
            while (edge / sample > ROTATED_COPY_MAX_EDGE) sample *= 2
            if (sample > 1) decoder.setTargetSampleSize(sample)
        }
        decoded = source
        val matrix = Matrix().apply { setRotate(turns * 90f) }
        val output = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        turned = output
        val format = if (outMime == "image/png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        insertIntoPictures(context, name, outMime) { out -> output.compress(format, 95, out) }?.let { name }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    } finally {
        if (turned !== decoded) turned?.recycle()
        decoded?.recycle()
    }
}

/**
 * Adds a picture to Pictures/DriveLift through MediaStore, which an app may do on Android 10 and
 * later without any storage permission. Removes the half-made item on any failure.
 */
private fun insertIntoPictures(
    context: Context,
    displayName: String,
    mime: String,
    write: (OutputStream) -> Boolean,
): Uri? {
    val resolver = context.contentResolver
    var pending: Uri? = null
    return try {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FRAME_FOLDER")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: return null
        pending = uri
        val written = resolver.openOutputStream(uri)?.use(write) == true
        if (!written) throw IOException("The picture could not be written")
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        pending = null
        uri
    } catch (_: Exception) {
        pending?.let { runCatching { resolver.delete(it, null, null) } }
        null
    }
}
