package com.drivelift.app.feature.vault.engine

/**
 * A source file whose encrypted copy is already verified in the vault, and which the user may
 * choose to move to Android's trash.
 */
data class VaultOriginal(
    val name: String,
    val size: Long,
    /** The phone file's MediaStore address in DriveLift's usual form, or null when it is not phone media. */
    val mediaUri: String?,
)

/**
 * Which originals may go to Android's trash. Originals held by a Drive transfer (queued, uploading,
 * uploaded or verified) stay, as for every user-directed delete, and so do files that are not phone
 * media (for example a file picked from another app or a cloud folder), which DriveLift does not
 * remove.
 */
data class VaultOriginalsPlan(
    val eligible: List<VaultOriginal>,
    val heldByTransfer: List<VaultOriginal>,
    val notPhoneMedia: List<VaultOriginal>,
)

private val MEDIA_ITEM = Regex("^content://media/[^/]+/(images|video|audio)/media/(\\d+)$")
private val MEDIA_FILE = Regex("^content://media/[^/]+/(file|downloads)/(\\d+)$")

/**
 * The MediaStore address in the form the rest of DriveLift uses (`content://media/external/...`),
 * whatever storage volume name Android returned, or null when [uri] is not a MediaStore file.
 */
fun canonicalMediaUri(uri: String): String? {
    MEDIA_ITEM.matchEntire(uri)?.let { m ->
        return "content://media/external/${m.groupValues[1]}/media/${m.groupValues[2]}"
    }
    MEDIA_FILE.matchEntire(uri)?.let { m ->
        return "content://media/external/${m.groupValues[1]}/${m.groupValues[2]}"
    }
    return null
}

/** [held] holds the media addresses that a transfer depends on now. */
fun planVaultOriginals(originals: List<VaultOriginal>, held: Set<String>): VaultOriginalsPlan {
    val notMedia = originals.filter { it.mediaUri == null }
    val media = originals.filter { it.mediaUri != null }
    val (heldByTransfer, eligible) = media.partition { it.mediaUri in held }
    return VaultOriginalsPlan(eligible = eligible, heldByTransfer = heldByTransfer, notPhoneMedia = notMedia)
}
