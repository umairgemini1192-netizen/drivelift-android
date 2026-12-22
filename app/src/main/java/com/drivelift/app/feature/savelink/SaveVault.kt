package com.drivelift.app.feature.savelink

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.ThumbnailUtils
import android.util.Size
import com.drivelift.app.feature.vault.VaultModule
import com.drivelift.app.feature.vault.engine.VaultImportResult
import com.drivelift.app.feature.vault.engine.VaultIndexUnreadableException
import com.drivelift.app.feature.vault.engine.VaultKeyUnavailableException
import com.drivelift.app.feature.vault.engine.VaultStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.URI
import java.util.Locale
import java.util.UUID

/**
 * Which saves go to the encrypted vault instead of the Gallery. Everything saved from X,
 * Instagram or Facebook does (owner's ask, 19 December 2026: "I want all files downloaded from
 * X.com, Instagram, and Facebook to be stored in a vault and kept out of my Gallery and Google
 * Photos"), and every image or video shared to DriveLift from any app does too (owner decision,
 * 21 December 2026). That covers post links, media addresses added by a post (X's twimg.com,
 * Instagram's cdninstagram.com and Facebook's fbcdn.net), and shared-file rows prefixed with
 * [SHARED_VAULT_SCHEME]. Other web links keep going to Pictures/DriveLift and Movies/DriveLift.
 */
object SaveVaultRule {
    /** Reserved source prefix marking a shared image or video queued for the encrypted vault. */
    const val SHARED_VAULT_SCHEME = "vault-file:"

    private val siteDomains = listOf(
        "x.com", "twitter.com", "twimg.com",
        "instagram.com", "instagr.am", "cdninstagram.com",
        "facebook.com", "fb.com", "fb.watch", "fbcdn.net",
    )

    /** Source string for a cached image or video shared from another app, routed to the vault. */
    fun sharedVaultSource(file: File): String = SHARED_VAULT_SCHEME + file.toURI().toString()

    /** True when [source] points at a cached file shared from another app (vault or legacy). */
    fun isSharedFileSource(source: String): Boolean =
        source.startsWith("file:") || source.startsWith(SHARED_VAULT_SCHEME)

    /** Local path of a shared-file [source], or null if [source] is not a valid file URI. */
    fun sharedFilePath(source: String): String? {
        val fileUri = when {
            source.startsWith(SHARED_VAULT_SCHEME) -> source.removePrefix(SHARED_VAULT_SCHEME)
            source.startsWith("file:") -> source
            else -> return null
        }
        return runCatching { URI(fileUri).path }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** The link's host, lower case, or null when [source] is not an http(s) link. */
    private fun hostOf(source: String): String? {
        if (!source.startsWith("http://", ignoreCase = true) && !source.startsWith("https://", ignoreCase = true)) return null
        return runCatching { URI(source.trim()).host }.getOrNull()?.lowercase(Locale.ROOT)?.trimEnd('.')
    }

    /** True when a save of [source] belongs in the vault. */
    fun toVault(source: String): Boolean {
        if (source.startsWith(SHARED_VAULT_SCHEME)) return true
        val host = hostOf(source) ?: return false
        // The savers' own host rules first, so any address a saver accepts is covered.
        if (IgModel.isInstagramHost(host) || FbModel.isFacebookHost(host) || XModel.postId(source) != null) return true
        return siteDomains.any { host == it || host.endsWith(".$it") }
    }

    /** True when [savedUri] is a file kept in the vault rather than a phone media file. */
    fun isVaultUri(savedUri: String?): Boolean = savedUri?.startsWith(VaultSaveSink.SCHEME) == true

    /** The vault file id in [savedUri], or null when it is not a vault address. */
    fun vaultId(savedUri: String?): String? =
        savedUri?.takeIf { isVaultUri(it) }?.removePrefix(VaultSaveSink.SCHEME)?.takeIf { it.isNotBlank() }

    /**
     * True when [item] finished saving into the encrypted Vault rather than onto the phone.
     * Hidden from Save to DriveLift so Vault files appear only inside the Vault.
     */
    fun isSavedInVault(item: DownloadEntity): Boolean {
        if (item.status != DownloadStatus.SAVED.name) return false
        if (isVaultUri(item.savedUri)) return true
        return item.savedUri == null && toVault(item.source)
    }
}

/**
 * Saves into the encrypted vault. The download is written to a file in app-private no-backup
 * storage (never the phone's media store, so neither the Gallery nor Google Photos can see it),
 * then encrypted into the vault with [VaultStore.import], which reads the encrypted copy back and
 * compares its size and SHA-256 before it lists it. Only after that check passes is the plain
 * download file removed; when the check fails the save fails and the vault is unchanged.
 */
class VaultSaveSink(
    private val incomingDir: File,
    private val store: () -> VaultStore,
    private val thumbnail: (File, String) -> ByteArray? = ::vaultThumbnailFor,
) : SaveSink {
    constructor(context: Context) : this(
        File(context.applicationContext.noBackupFilesDir, INCOMING_DIR),
        { VaultModule.store(context.applicationContext) },
    )

    override fun folderLabel(kind: MediaKind): String = FOLDER_LABEL

    /** Removes plain download files left behind when the app stopped in the middle of a save. */
    override fun clearLeftovers() {
        incomingDir.listFiles()?.forEach { it.delete() }
    }

    override fun create(kind: MediaKind, name: String, mime: String): SaveTarget? {
        if (!incomingDir.isDirectory && !incomingDir.mkdirs()) return null
        val part = File(incomingDir, UUID.randomUUID().toString().replace("-", "") + PART_SUFFIX)
        return object : SaveTarget {
            private var saved: String? = null

            /** The vault address once [finish] has verified the copy; the incoming file before that. */
            override val uri: String get() = saved ?: part.toURI().toString()

            override fun open(): OutputStream? = FileOutputStream(part)

            override fun finish() {
                val size = part.length()
                val thumb = runCatching { thumbnail(part, mime) }.getOrNull()
                val result = try {
                    part.inputStream().use { input -> store().import(input, name, mime, size, thumb) }
                } catch (e: VaultKeyUnavailableException) {
                    // Retrying cannot help while the vault cannot be opened, so the save fails once.
                    throw PermanentSaveException("The vault cannot be opened, so this file was not saved. Open the vault to see why.")
                } catch (e: VaultIndexUnreadableException) {
                    throw PermanentSaveException("The vault cannot be opened, so this file was not saved. Open the vault to see why.")
                }
                when (result) {
                    is VaultImportResult.Verified -> {
                        saved = SCHEME + result.entry.id
                        part.delete()
                    }
                    is VaultImportResult.Failed ->
                        throw IOException("The vault could not keep this file (${result.reason}). Nothing was saved.")
                }
            }

            override fun discard() {
                part.delete()
            }
        }
    }

    companion object {
        /** How a vault file is recorded in the downloads list: `vault:<id>`. */
        const val SCHEME = "vault:"
        const val FOLDER_LABEL = "Vault"
        const val INCOMING_DIR = "vault-incoming"
        private const val PART_SUFFIX = ".part"

    }
}

/** A small JPEG of a saved picture or video frame, kept encrypted beside the vault file. */
fun vaultThumbnailFor(file: File, mime: String): ByteArray? {
    val px = 384
    val bitmap: Bitmap = when {
        mime.startsWith("image/") -> ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            var sample = 1
            while (longest / (sample * 2) >= px) sample *= 2
            decoder.setTargetSampleSize(sample)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        mime.startsWith("video/") -> ThumbnailUtils.createVideoThumbnail(file, Size(px, px), null)
        else -> return null
    }
    return try {
        ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
            out.toByteArray()
        }
    } finally {
        bitmap.recycle()
    }
}
