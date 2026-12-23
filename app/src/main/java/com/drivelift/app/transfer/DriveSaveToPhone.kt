package com.drivelift.app.transfer

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import com.drivelift.app.data.TransferEntity
import com.drivelift.app.drive.DriveFile
import com.drivelift.app.drive.DrivePreviewKind
import com.drivelift.app.drive.classifyDriveFile
import com.drivelift.app.drive.driveDownloadFileName
import com.drivelift.app.drive.driveDownloadMimeType
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Copy-only Drive-to-Phone saves routed through the existing Transfers queue (`TransferWorker`),
 * sharing `LiveProgress`, foreground notification, retry/cancel, and LightFill progress UI.
 *
 * Drive files are never moved or deleted. Saved copies live on disk under `TransferStatus.SAVED`
 * and carry the [PREFIX] URI prefix so removal prompts and `VerifyWorker` can never treat them as
 * phone-origin uploads.
 */
object DriveSaveToPhone {
    const val PREFIX = "drive-save:"
    const val DOWNLOAD_DEFAULT_PATH = "Download/DriveLift"
    const val DOCUMENTS_DEFAULT_PATH = "Documents/DriveLift"
    const val MOBILE_WARN_BYTES = 25L * 1024L * 1024L
    const val UNKNOWN_MIN_FREE_BYTES = 100L * 1024L * 1024L
    const val MIN_FREE_MARGIN_BYTES = 25L * 1024L * 1024L

    fun isSave(mediaUri: String): Boolean = mediaUri.startsWith(PREFIX)

    fun isWorkspacePdf(file: DriveFile): Boolean =
        classifyDriveFile(file) == DrivePreviewKind.WORKSPACE_PDF_EXPORT

    fun mediaUri(accountHash: String, fileId: String, folderRelativePath: String): String {
        val cleanPath = normalizeRelativePath(folderRelativePath).trimEnd('/')
        return "$PREFIX${accountHash.ifBlank { "default" }}:$fileId:$cleanPath"
    }

    fun rowFor(
        file: DriveFile,
        folderRelativePath: String,
        folderLabel: String,
        accountHash: String,
        nowMs: Long = System.currentTimeMillis(),
    ): TransferEntity {
        val cleanPath = normalizeRelativePath(folderRelativePath).trimEnd('/')
        return TransferEntity(
            mediaUri = mediaUri(accountHash, file.id, cleanPath),
            name = driveDownloadFileName(file),
            mime = driveDownloadMimeType(file),
            size = file.size.coerceAtLeast(0L),
            dateModifiedMs = nowMs,
            dateTakenMs = nowMs,
            bucketName = folderLabel,
            destFolderId = cleanPath,
            destLabel = folderLabel,
            driveFileId = file.id,
        )
    }

    fun normalizeRelativePath(raw: String): String {
        val trimmed = raw.trim().replace('\\', '/').trim('/')
        return if (trimmed.isEmpty()) "$DOWNLOAD_DEFAULT_PATH/" else "$trimmed/"
    }

    fun requiredFreeBytes(totalBytes: Long): Long {
        if (totalBytes <= 0L) return UNKNOWN_MIN_FREE_BYTES
        if (totalBytes > Long.MAX_VALUE / 2) return Long.MAX_VALUE
        return totalBytes + maxOf(MIN_FREE_MARGIN_BYTES, totalBytes / 10L)
    }

    fun hasEnoughFreeSpace(freeBytes: Long, totalBytes: Long): Boolean =
        freeBytes > 0L && freeBytes >= requiredFreeBytes(totalBytes)

    fun availablePhoneBytes(): Long = runCatching {
        StatFs(Environment.getExternalStorageDirectory().path).availableBytes
    }.getOrDefault(0L)

    fun needsMobileDataConfirm(files: List<DriveFile>, onMobileData: Boolean): Boolean {
        if (!onMobileData || files.isEmpty()) return false
        if (files.any { it.size <= 0L || isWorkspacePdf(it) }) return true
        val total = files.fold(0L) { acc, f ->
            if (Long.MAX_VALUE - acc < f.size) Long.MAX_VALUE else acc + f.size
        }
        return total >= MOBILE_WARN_BYTES
    }

    data class MediaStoreTarget(
        val collectionUri: Uri,
        val relativePath: String,
        val displayName: String,
        val mimeType: String,
    )

    /**
     * Resolves a scoped-storage MediaStore collection and validated relative path for [mimeType]
     * so `ContentResolver.insert` never throws `IllegalArgumentException` on Android 11+.
     */
    fun mediaStoreTarget(
        mimeType: String,
        displayName: String,
        requestedRelativePath: String,
        volume: String = MediaStore.VOLUME_EXTERNAL_PRIMARY,
    ): MediaStoreTarget {
        val cleanMime = mimeType.ifBlank { "application/octet-stream" }
        val normalized = normalizeRelativePath(requestedRelativePath)
        val top = normalized.substringBefore('/')
        return when {
            cleanMime.startsWith("image/") -> {
                val safePath = if (top == "DCIM" || top == "Pictures") normalized else "Pictures/DriveLift/"
                MediaStoreTarget(MediaStore.Images.Media.getContentUri(volume), safePath, displayName, cleanMime)
            }
            cleanMime.startsWith("video/") -> {
                val safePath = if (top == "DCIM" || top == "Pictures" || top == "Movies") normalized else "Movies/DriveLift/"
                MediaStoreTarget(MediaStore.Video.Media.getContentUri(volume), safePath, displayName, cleanMime)
            }
            cleanMime.startsWith("audio/") -> {
                val safePath = if (top == "Music" || top == "Podcasts" || top == "Alarms" || top == "Ringtones" || top == "Notifications") {
                    normalized
                } else {
                    "Music/DriveLift/"
                }
                MediaStoreTarget(MediaStore.Audio.Media.getContentUri(volume), safePath, displayName, cleanMime)
            }
            top == "Documents" -> {
                MediaStoreTarget(MediaStore.Files.getContentUri(volume), normalized, displayName, cleanMime)
            }
            top == "Download" -> {
                MediaStoreTarget(MediaStore.Downloads.getContentUri(volume), normalized, displayName, cleanMime)
            }
            else -> {
                MediaStoreTarget(MediaStore.Downloads.getContentUri(volume), "$DOWNLOAD_DEFAULT_PATH/", displayName, cleanMime)
            }
        }
    }

    sealed class VerifyResult {
        data object Ok : VerifyResult()
        data class Mismatch(val reason: String) : VerifyResult()
    }

    /**
     * Checks the copy written into MediaStore after reading it back.
     * - Google Docs/Sheets/Slides exported as PDF verify exact non-empty size only (Drive has no
     *   MD5 for exported PDF streams).
     * - All other Drive files verify both exact size AND MD5 checksum match.
     */
    fun verifySavedCopy(
        isWorkspacePdf: Boolean,
        remoteSize: Long,
        remoteMd5: String?,
        downloadedBytes: Long,
        readBackSize: Long,
        readBackMd5: String,
    ): VerifyResult {
        if (downloadedBytes <= 0L) return VerifyResult.Mismatch("Downloaded file is empty")
        if (readBackSize <= 0L || readBackSize != downloadedBytes) {
            return VerifyResult.Mismatch("Saved copy size mismatch ($readBackSize vs $downloadedBytes bytes)")
        }
        if (isWorkspacePdf) return VerifyResult.Ok
        if (remoteSize > 0L && readBackSize != remoteSize) {
            return VerifyResult.Mismatch("Saved copy size did not match Drive ($readBackSize vs $remoteSize bytes)")
        }
        val expectedMd5 = remoteMd5?.trim().orEmpty()
        if (expectedMd5.isEmpty()) {
            return VerifyResult.Mismatch("Drive did not return a checksum to verify this copy")
        }
        if (!readBackMd5.equals(expectedMd5, ignoreCase = true)) {
            return VerifyResult.Mismatch("Saved copy checksum did not match Drive")
        }
        return VerifyResult.Ok
    }

    /** Reads back a newly inserted MediaStore URI to compute its real size and lowercase MD5. */
    fun readBackSizeAndMd5(resolver: ContentResolver, uri: Uri): Pair<Long, String> {
        val digest = MessageDigest.getInstance("MD5")
        val buf = ByteArray(64 * 1024)
        var size = 0L
        resolver.openInputStream(uri)?.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
                size += n
            }
        } ?: throw IOException("Could not read saved copy back for verification")
        val md5 = digest.digest().joinToString("") { "%02x".format(it) }
        return size to md5
    }

    /**
     * Copies [tempFile] into MediaStore with `IS_PENDING = 1`, reads it back, verifies size + MD5
     * (size only for Workspace PDF exports), and publishes `IS_PENDING = 0` only when verified.
     * Any failure or mismatch deletes the pending MediaStore row before returning.
     */
    fun commitVerifiedCopy(
        context: Context,
        tempFile: File,
        target: MediaStoreTarget,
        isWorkspacePdf: Boolean,
        remoteSize: Long,
        remoteMd5: String?,
        downloadedBytes: Long,
    ): VerifyResult {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, target.displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, target.mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, target.relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = try {
            resolver.insert(target.collectionUri, values)
        } catch (e: Exception) {
            return VerifyResult.Mismatch(e.message ?: "Android could not create the destination file")
        } ?: return VerifyResult.Mismatch("Android did not create the destination file")

        var keep = false
        try {
            resolver.openOutputStream(uri, "w")?.use { out ->
                tempFile.inputStream().use { input -> input.copyTo(out) }
            } ?: return VerifyResult.Mismatch("Could not open the destination file for writing")

            val (readSize, readMd5) = readBackSizeAndMd5(resolver, uri)
            val verdict = verifySavedCopy(
                isWorkspacePdf = isWorkspacePdf,
                remoteSize = remoteSize,
                remoteMd5 = remoteMd5,
                downloadedBytes = downloadedBytes,
                readBackSize = readSize,
                readBackMd5 = readMd5,
            )
            if (verdict !is VerifyResult.Ok) return verdict

            val published = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            if (resolver.update(uri, published, null, null) < 1) {
                return VerifyResult.Mismatch("Android could not publish the saved file")
            }
            keep = true
            return VerifyResult.Ok
        } catch (e: Exception) {
            return VerifyResult.Mismatch(e.message ?: "Could not verify the saved copy")
        } finally {
            if (!keep) runCatching { resolver.delete(uri, null, null) }
        }
    }
}
