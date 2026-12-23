package com.drivelift.app.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.drivelift.app.data.CLIP_FOLDER
import com.drivelift.app.data.TransferEntity
import com.drivelift.app.drive.DriveFile
import com.drivelift.app.drive.driveDownloadFileName
import com.drivelift.app.feature.editor.EditorDraftStore
import com.drivelift.app.feature.editor.EditorMedia
import com.drivelift.app.feature.editor.EditorProject
import com.drivelift.app.transfer.Destination
import java.io.File

internal const val DRIVE_EDIT_CACHE_DIR = "drive_downloads/edit"
internal const val DRIVE_EDIT_SPACE_MARGIN_BYTES = 50L * 1024L * 1024L
internal const val DRIVE_EDIT_UNKNOWN_MIN_BYTES = 100L * 1024L * 1024L
internal const val DRIVE_EDIT_MOBILE_WARN_BYTES = 25L * 1024L * 1024L

/** Configuration passed from the Drive viewer into the shared video player for download-then-edit. */
internal data class DriveEditConfig(
    val file: DriveFile,
    val sourceFolder: Destination?,
    val onCloseViewer: () -> Unit,
)

/**
 * Minimum free bytes required before downloading a Drive video for editing:
 * the downloaded file itself plus working margin (at least 50 MB or 50% of the file).
 * Unknown file sizes require a safe 100 MB floor.
 */
internal fun driveEditRequiredBytes(fileSizeBytes: Long): Long {
    if (fileSizeBytes <= 0L) return DRIVE_EDIT_UNKNOWN_MIN_BYTES
    if (fileSizeBytes > Long.MAX_VALUE / 2) return Long.MAX_VALUE
    return fileSizeBytes + maxOf(DRIVE_EDIT_SPACE_MARGIN_BYTES, fileSizeBytes / 2)
}

internal fun driveEditSpaceFits(freeBytes: Long, fileSizeBytes: Long): Boolean =
    freeBytes > 0L && freeBytes >= driveEditRequiredBytes(fileSizeBytes)

/** True when downloading [fileSizeBytes] over mobile/metered data should ask the user first. */
internal fun shouldConfirmMobileDownload(fileSizeBytes: Long, onMobileData: Boolean): Boolean =
    onMobileData && (fileSizeBytes <= 0L || fileSizeBytes >= DRIVE_EDIT_MOBILE_WARN_BYTES)

/** True when the active network is cellular or metered. */
internal fun isOnMobileData(context: Context): Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
    val network = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    return caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}

/** Room for the file name inside a cache name: Android allows 255 bytes, less the id, attempt and ".part". */
internal const val DRIVE_EDIT_NAME_MAX_BYTES = 120

/**
 * [name] cut to at most [maxBytes] bytes of UTF-8, keeping its extension and never splitting a
 * character, so a long or non-Latin Drive file name still fits Android's 255-byte limit (Codex P2).
 */
internal fun fitUtf8(name: String, maxBytes: Int = DRIVE_EDIT_NAME_MAX_BYTES): String {
    if (name.toByteArray(Charsets.UTF_8).size <= maxBytes) return name
    val dot = name.lastIndexOf('.')
    val ext = if (dot > 0 && name.length - dot <= 10) name.substring(dot) else ""
    val budget = maxBytes - ext.toByteArray(Charsets.UTF_8).size
    val sb = StringBuilder()
    var used = 0
    var i = 0
    val stem = name.substring(0, name.length - ext.length)
    while (i < stem.length) {
        val cp = stem.codePointAt(i)
        val bytes = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
        if (used + bytes > budget) break
        sb.appendCodePoint(cp)
        used += bytes
        i += Character.charCount(cp)
    }
    return sb.toString() + ext
}

/** Cache path for a Drive video downloaded temporarily for editing, keyed by file id and name. */
internal fun driveEditCacheFile(cacheDir: File, file: DriveFile): File {
    val safeId = file.id.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "file" }.take(64)
    val safeName = fitUtf8(driveDownloadFileName(file))
    return File(File(cacheDir, DRIVE_EDIT_CACHE_DIR), "${safeId}_$safeName")
}

/** Unique per-attempt cache path so a cancelled download can never delete a newer attempt's files. */
internal fun driveEditAttemptFile(cacheDir: File, file: DriveFile, attemptId: Int): File {
    val safeId = file.id.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "file" }.take(64)
    val suffix = java.util.UUID.randomUUID().toString().replace("-", "").take(8)
    val safeName = fitUtf8(driveDownloadFileName(file))
    return File(File(cacheDir, DRIVE_EDIT_CACHE_DIR), "${safeId}_a${attemptId}_${suffix}_$safeName")
}

/** Deletes a downloaded Drive edit temp file and any matching `.part` partial download. */
internal fun cleanupDriveEditFile(file: File?) {
    if (file == null) return
    file.delete()
    file.parentFile?.let { parent -> File(parent, "${file.name}.part").delete() }
}

/** Removes stale Drive edit downloads except [keep]. */
internal fun sweepDriveEditCache(cacheDir: File, keep: File? = null) {
    val dir = File(cacheDir, DRIVE_EDIT_CACHE_DIR)
    val keepPath = keep?.canonicalPath
    val keepPartPath = keep?.let { File(it.parentFile, "${it.name}.part").canonicalPath }
    dir.listFiles()?.forEach { child ->
        val path = runCatching { child.canonicalPath }.getOrNull()
        if (path != keepPath && path != keepPartPath) {
            child.deleteRecursively()
        }
    }
}

/**
 * Stable draft project id for a Drive video, tied to account hash, file id, MD5, size, and
 * modified time so saved edits survive rotation, viewer close/reopen, and re-downloads while
 * ignoring drafts from other accounts or replaced Drive revisions.
 */
internal fun driveEditDraftId(accountHash: String?, file: DriveFile): String =
    EditorDraftStore.projectIdFor(
        "drive-edit:${accountHash.orEmpty()}:${file.id}:${file.md5.orEmpty()}:${file.size}:${file.modifiedTime.orEmpty()}",
    )

/**
 * Rebinds a saved Drive draft's primary media entry (`m1`) to a freshly downloaded local file
 * whose size matches the expected Drive revision. Returns null if the draft does not match.
 */
internal fun rebindDriveDraft(
    draft: EditorProject,
    expectedDraftId: String,
    media: EditorMedia,
    driveSizeBytes: Long,
): EditorProject? {
    if (draft.id != expectedDraftId) return null
    val existing = draft.mediaById("m1") ?: return null
    if (driveSizeBytes > 0L && existing.sizeBytes != media.sizeBytes) return null
    val rebound = draft.media.map { m ->
        if (m.id == "m1") {
            m.copy(uri = media.uri, sizeBytes = media.sizeBytes, modifiedMs = media.modifiedMs, name = media.name)
        } else {
            m
        }
    }
    return draft.copy(media = rebound)
}

/** Builds the Transfers row that uploads an exported video back to its source Drive folder. */
internal fun driveExportTransferRow(
    uri: Uri,
    name: String,
    sizeBytes: Long,
    sourceFolder: Destination,
    nowMs: Long = System.currentTimeMillis(),
): TransferEntity = TransferEntity(
    mediaUri = uri.toString(),
    name = name,
    mime = "video/mp4",
    size = sizeBytes.coerceAtLeast(0L),
    dateModifiedMs = nowMs,
    dateTakenMs = nowMs,
    bucketName = CLIP_FOLDER,
    destFolderId = sourceFolder.folderId,
    destLabel = sourceFolder.label,
)

/** Asks before downloading a large (or unknown-size) Drive video over mobile data. */
@Composable
internal fun DriveEditMobileDataDialog(
    fileName: String,
    fileSizeBytes: Long,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val sizeText = if (fileSizeBytes > 0L) formatBytes(context, fileSizeBytes) else "an unknown size"
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Download over mobile data?") },
        text = {
            Text(
                "$fileName is $sizeText. You are on mobile data. Download it now to open in the editor?",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("drive-edit-mobile-dialog"),
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("drive-edit-mobile-confirm"),
            ) { Text("Download") }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("drive-edit-mobile-cancel"),
            ) { Text("Cancel") }
        },
    )
}

/** Progress dialog for downloading a Drive video before opening the editor, using the shared LightFillCard. */
@Composable
internal fun DriveEditDownloadDialog(
    fileName: String,
    downloadedBytes: Long,
    totalBytes: Long,
    error: String?,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val hasTotal = totalBytes > 0L
    val fraction = if (hasTotal) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (error != null) "Download failed" else "Downloading for editing") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().testTag("drive-edit-download-dialog"),
                verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    fileName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) {
                    Text(
                        error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LightFillCard(
                        fraction = fraction,
                        label = if (hasTotal) "${(fraction * 100).toInt()}%" else "...",
                        status = LightFillStatus.RUNNING,
                        compact = true,
                        active = true,
                        indeterminate = !hasTotal,
                        modifier = Modifier.testTag("drive-edit-download-gauge"),
                    )
                    Text(
                        if (hasTotal) {
                            "${formatBytes(context, downloadedBytes)} of ${formatBytes(context, totalBytes)}"
                        } else if (downloadedBytes > 0L) {
                            "Downloaded ${formatBytes(context, downloadedBytes)}"
                        } else {
                            "Starting download"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            if (error != null) {
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("drive-edit-download-retry"),
                ) { Text("Try again") }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("drive-edit-download-cancel"),
            ) { Text("Cancel") }
        },
    )
}
