package com.drivelift.app.feature.vault.engine

/**
 * One file kept in the encrypted vault. Everything here is stored inside the encrypted vault
 * index, so file names and types are never readable on disk either.
 */
data class VaultEntry(
    val id: String,
    val name: String,
    val mime: String,
    /** Plaintext size in bytes, counted while the file was encrypted and again when it was read back. */
    val size: Long,
    /** SHA-256 of the plaintext, lower-case hex, taken from the source and confirmed on read-back. */
    val sha256: String,
    val addedAtMs: Long,
    val hasThumbnail: Boolean,
    /** The Google Drive file this was uploaded to and checked against, or null when it was never sent. */
    val driveFileId: String? = null,
    /** When the Drive copy was checked; 0 when never sent. */
    val sentToDriveAtMs: Long = 0L,
    /** When the owner asked to send it to Drive; 0 when no send waits. Kept until it is sent or fails for good. */
    val driveQueuedAtMs: Long = 0L,
    /** The open Drive upload session, so an interrupted send resumes instead of starting again. */
    val driveSession: String? = null,
    /**
     * A Drive file a send produced that did not match the vault copy. It is kept here until it
     * is moved to Drive's trash, and no new upload starts before that.
     */
    val driveBadFileId: String? = null,
    /** The Google account that confirmed the send; the upload goes only to this account's Drive. */
    val driveAccount: String? = null,
    /** App or site where this file came from, when recorded; null displays as "Unknown". */
    val sourceApp: String? = null,
) {
    val waitingForDrive: Boolean get() = driveQueuedAtMs > 0

    val sentToDrive: Boolean get() = driveFileId != null

    val kind: VaultKind get() = VaultKind.of(mime, name)

    val displaySourceApp: String get() = sourceApp?.takeIf { it.isNotBlank() } ?: UNKNOWN_SOURCE

    companion object {
        const val UNKNOWN_SOURCE = "Unknown"
    }
}

/** How a vault file can be shown inside the vault. */
enum class VaultKind {
    IMAGE, VIDEO, AUDIO, PDF, TEXT, OTHER;

    companion object {
        private val TEXT_MIMES = setOf(
            "application/json",
            "application/xml",
            "application/javascript",
            "application/x-subrip",
        )
        private val TEXT_EXTENSIONS = setOf("txt", "md", "csv", "log", "json", "xml", "srt", "ini", "yaml", "yml")
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp", "avif")
        private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "3gp", "mov", "m4v")
        private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr")

        fun of(mime: String, name: String): VaultKind {
            val type = mime.lowercase()
            val ext = name.substringAfterLast('.', "").lowercase()
            return when {
                type.startsWith("image/") -> IMAGE
                type.startsWith("video/") -> VIDEO
                type.startsWith("audio/") -> AUDIO
                type == "application/pdf" -> PDF
                type.startsWith("text/") || type in TEXT_MIMES -> TEXT
                ext in IMAGE_EXTENSIONS -> IMAGE
                ext in VIDEO_EXTENSIONS -> VIDEO
                ext in AUDIO_EXTENSIONS -> AUDIO
                ext == "pdf" -> PDF
                ext in TEXT_EXTENSIONS -> TEXT
                else -> OTHER
            }
        }
    }
}

/** The outcome of moving one file into the vault. */
sealed interface VaultImportResult {
    /** Encrypted, read back and matched byte for byte (size and SHA-256), and listed in the index. */
    data class Verified(val entry: VaultEntry) : VaultImportResult

    /** Nothing was kept in the vault. The original was never touched. */
    data class Failed(val reason: String) : VaultImportResult
}

/** The outcome of writing a vault file back out as a normal file. */
sealed interface VaultExportResult {
    data class Exported(val bytes: Long) : VaultExportResult
    data class Failed(val reason: String) : VaultExportResult
}

/** The vault key exists on disk but cannot be opened, or is missing while files exist. */
class VaultKeyUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The encrypted vault index exists but cannot be read. It is never overwritten in that case. */
class VaultIndexUnreadableException(message: String, cause: Throwable? = null) : Exception(message, cause)
