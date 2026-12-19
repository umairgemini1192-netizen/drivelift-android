package com.drivelift.app.feature.jarvis.actions

/**
 * Automation permission tag for an existing DriveLift action.
 */
enum class JarvisActionTag(val wireValue: String) {
    /** Allowed to run automatically; restricted strictly to DriveLift's own cache and temp files. */
    AUTOMATIC_OK("automatic-ok"),

    /** Requires explicit user confirmation or user-initiated trigger before running. */
    ASK("ask"),

    /** Must never run automatically (deletes user data, sends messages, unlocks, or spends money). */
    NEVER_AUTOMATIC("never-automatic"),
}

/**
 * High-level safety category for enforcing inventory invariants.
 */
enum class JarvisActionCategory {
    CACHE_AND_TEMP,
    DELETE_USER_DATA,
    SEND_MESSAGE_OR_SHARE,
    UNLOCK_OR_AUTH,
    SPEND_MONEY,
    TRANSFER_AND_SYNC,
    FILE_ORGANIZATION,
    DEVICE_AND_SYSTEM,
    SCAN_AND_INDEX,
}

/**
 * Single source-of-truth specification for one existing DriveLift action.
 */
data class JarvisActionSpec(
    val id: String,
    val feature: String,
    val title: String,
    val description: String,
    val category: JarvisActionCategory,
    val tag: JarvisActionTag?,
    val undoable: Boolean,
    val undoDetails: String,
    val codeAnchor: String,
)

/**
 * Single code inventory of every existing DriveLift action with its automation tag
 * (`automatic-ok` / `ask` / `never-automatic`) and undoability.
 *
 * JARVIS Stage 2 (j2-4 gate and j2a1 Today log) must resolve actions only from this list.
 */
object DriveLiftActionInventory {

    val ALL: List<JarvisActionSpec> = listOf(
        // ------------------------------------------------------------------ Transfers & Drive Auth
        JarvisActionSpec(
            id = "auth.connect_drive",
            feature = "Transfers",
            title = "Connect Google Drive account",
            description = "Authorizes Google Drive access via Google Identity Services AuthorizationClient.",
            category = JarvisActionCategory.UNLOCK_OR_AUTH,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = false,
            undoDetails = "Cannot be undone automatically; user must switch or disconnect the account.",
            codeAnchor = "AppViewModel.connectDrive",
        ),
        JarvisActionSpec(
            id = "transfer.enqueue_upload",
            feature = "Transfers",
            title = "Queue phone media for Drive upload",
            description = "Enqueues selected phone photos or videos into the Room transfers table for upload to a chosen Google Drive folder.",
            category = JarvisActionCategory.TRANSFER_AND_SYNC,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Queued transfers can be cancelled before upload completes.",
            codeAnchor = "AppViewModel.startTransfer / TransferRepository.enqueue",
        ),
        JarvisActionSpec(
            id = "transfer.pause_all",
            feature = "Transfers",
            title = "Pause Drive transfers",
            description = "Pauses active and queued Drive upload/verify work.",
            category = JarvisActionCategory.TRANSFER_AND_SYNC,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Transfers can be resumed from the saved offset.",
            codeAnchor = "AppViewModel.pause / TransferRepository.pause",
        ),
        JarvisActionSpec(
            id = "transfer.resume_all",
            feature = "Transfers",
            title = "Resume Drive transfers",
            description = "Resumes paused Drive upload and verification work.",
            category = JarvisActionCategory.TRANSFER_AND_SYNC,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Transfers can be paused again.",
            codeAnchor = "AppViewModel.resume / TransferRepository.resume",
        ),
        JarvisActionSpec(
            id = "transfer.set_wifi_only",
            feature = "Transfers",
            title = "Toggle Wi-Fi only transfers",
            description = "Updates the WorkManager network constraint for Drive transfers between Wi-Fi only and any network.",
            category = JarvisActionCategory.TRANSFER_AND_SYNC,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Switch can be toggled back immediately.",
            codeAnchor = "AppViewModel.setWifiOnly / TransferRepository.applyNetworkRule",
        ),
        JarvisActionSpec(
            id = "transfer.cancel_one",
            feature = "Transfers",
            title = "Cancel a Drive transfer",
            description = "Marks a single queued or active transfer as CANCELLED.",
            category = JarvisActionCategory.TRANSFER_AND_SYNC,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Cancellation cannot be undone directly; the user must re-queue the file.",
            codeAnchor = "AppViewModel.cancel / TransferRepository.cancel",
        ),
        JarvisActionSpec(
            id = "transfer.cancel_all_pending",
            feature = "Transfers",
            title = "Cancel all pending Drive transfers",
            description = "Marks all queued and active Drive transfers as CANCELLED.",
            category = JarvisActionCategory.TRANSFER_AND_SYNC,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Cannot be undone; the user must re-queue files.",
            codeAnchor = "AppViewModel.cancelAllPending / TransferRepository.cancelAllPending",
        ),
        JarvisActionSpec(
            id = "transfer.retry_failed",
            feature = "Transfers",
            title = "Retry failed Drive transfers",
            description = "Requeues failed or cancelled transfers for upload and verification.",
            category = JarvisActionCategory.TRANSFER_AND_SYNC,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Requeued transfers can be cancelled again.",
            codeAnchor = "AppViewModel.retryFailed / TransferRepository.retryFailed",
        ),
        JarvisActionSpec(
            id = "transfer.clear_finished",
            feature = "Transfers",
            title = "Clear finished transfer history",
            description = "Deletes completed and removed transfer rows from the local Transfers list.",
            category = JarvisActionCategory.DELETE_USER_DATA,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = false,
            undoDetails = "Deleted transfer history rows cannot be restored.",
            codeAnchor = "AppViewModel.clearFinished / TransferRepository.clearFinished",
        ),
        JarvisActionSpec(
            id = "transfer.remove_verified_originals",
            feature = "Transfers",
            title = "Remove verified phone originals",
            description = "Performs a fresh Drive size+MD5 check and permanently deletes verified phone originals via MediaStore.createDeleteRequest.",
            category = JarvisActionCategory.DELETE_USER_DATA,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = false,
            undoDetails = "MediaStore delete requests permanently remove phone originals and cannot be undone.",
            codeAnchor = "AppViewModel.textOnlyRemoval / TransferRepository.openRemovalRequest",
        ),
        JarvisActionSpec(
            id = "transfer.toggle_auto_remove",
            feature = "Transfers",
            title = "Toggle auto-remove verified files",
            description = "Enables or disables automatic removal of verified phone originals after upload verification.",
            category = JarvisActionCategory.DELETE_USER_DATA,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = true,
            undoDetails = "The setting can be switched off, though already deleted files cannot be restored.",
            codeAnchor = "SettingsScreen / Prefs",
        ),
        JarvisActionSpec(
            id = "transfer.trash_mismatched_drive_copy",
            feature = "Transfers",
            title = "Trash mismatched Drive copy",
            description = "Moves a Drive copy whose size or MD5 failed verification to Google Drive trash and requeues the upload.",
            category = JarvisActionCategory.DELETE_USER_DATA,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = true,
            undoDetails = "The bad Drive copy is moved to Google Drive trash and can be restored from Drive trash.",
            codeAnchor = "VerifyWorker / Verifier",
        ),
        JarvisActionSpec(
            id = "drive.download_file_to_cache",
            feature = "Transfers",
            title = "Download Drive file to app cache",
            description = "Downloads a Google Drive file into DriveLift's app-private cache for in-app viewing or playback.",
            category = JarvisActionCategory.CACHE_AND_TEMP,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Cached preview files can be cleared from app cache.",
            codeAnchor = "AppViewModel.downloadDriveFileToCache",
        ),

        // ------------------------------------------------------------------ Phone File Manager
        JarvisActionSpec(
            id = "phone.trash_media",
            feature = "Phone Files",
            title = "Trash selected phone media",
            description = "Moves user-selected phone photos or videos to Android trash via MediaStore.createTrashRequest, skipping files held by active transfers.",
            category = JarvisActionCategory.DELETE_USER_DATA,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = true,
            undoDetails = "Recoverable from Android trash until the system retention window expires.",
            codeAnchor = "AppViewModel.startPendingTrash / PhoneDelete",
        ),
        JarvisActionSpec(
            id = "phone.move_media",
            feature = "Phone Files",
            title = "Move phone media to another folder",
            description = "Updates MediaStore RELATIVE_PATH to move non-transfer-locked phone media to another folder on the same volume.",
            category = JarvisActionCategory.FILE_ORGANIZATION,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Files can be moved back to their original folder.",
            codeAnchor = "AppViewModel.startPhoneMove / PhoneMove",
        ),
        JarvisActionSpec(
            id = "phone.rename_media",
            feature = "Phone Files",
            title = "Rename a phone media file",
            description = "Renames a phone photo or video in MediaStore after checking for transfer locks and name collisions.",
            category = JarvisActionCategory.FILE_ORGANIZATION,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "File can be renamed back to its previous name.",
            codeAnchor = "AppViewModel.startPhoneRename / Rename",
        ),
        JarvisActionSpec(
            id = "phone.save_rotated_copy",
            feature = "Phone Files",
            title = "Save rotated image copy",
            description = "Saves a new rotated copy of an image to MediaStore without modifying the original bytes.",
            category = JarvisActionCategory.FILE_ORGANIZATION,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Creates a new media file; user must trash the copy manually to remove it.",
            codeAnchor = "RotatedCopySaver",
        ),
        JarvisActionSpec(
            id = "phone.save_video_frame",
            feature = "Phone Files",
            title = "Save video frame",
            description = "Extracts the current frame from a playing video and saves it as a new image file.",
            category = JarvisActionCategory.FILE_ORGANIZATION,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Creates a new media file; user must trash the copy manually to remove it.",
            codeAnchor = "AppViewModel.saveVideoFrame / FrameSaver",
        ),
        JarvisActionSpec(
            id = "phone.toggle_favorite",
            feature = "Phone Files",
            title = "Toggle phone item favorite",
            description = "Stars or unstars a phone file or folder in DriveLift's local favorites database.",
            category = JarvisActionCategory.FILE_ORGANIZATION,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Favorite state can be toggled back.",
            codeAnchor = "AppViewModel.toggleFavorite / Favorites",
        ),
        JarvisActionSpec(
            id = "phone.delete_in_app_file",
            feature = "Phone Files",
            title = "Delete in-app file",
            description = "Deletes a file stored inside DriveLift's app-private files directory.",
            category = JarvisActionCategory.DELETE_USER_DATA,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = false,
            undoDetails = "Permanently deletes the app-private file and cannot be undone.",
            codeAnchor = "InAppFiles",
        ),
        JarvisActionSpec(
            id = "phone.extract_zip_entry",
            feature = "Phone Files",
            title = "Extract ZIP archive entry",
            description = "Extracts a selected entry from a ZIP archive into app-private storage for viewing.",
            category = JarvisActionCategory.FILE_ORGANIZATION,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Extracted copy remains until deleted.",
            codeAnchor = "ZipBrowse",
        ),

        // ------------------------------------------------------------------ Google Drive File Manager
        JarvisActionSpec(
            id = "drive.create_folder",
            feature = "Drive Files",
            title = "Create Google Drive folder",
            description = "Creates a new folder inside the connected Google Drive account.",
            category = JarvisActionCategory.FILE_ORGANIZATION,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Created folder must be trashed manually to remove it.",
            codeAnchor = "DriveFolderStore",
        ),
        JarvisActionSpec(
            id = "drive.move_files",
            feature = "Drive Files",
            title = "Move Google Drive files",
            description = "Moves selected non-transfer-locked Google Drive files or folders to another Drive folder.",
            category = JarvisActionCategory.FILE_ORGANIZATION,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Files can be moved back to their previous Drive parent folder.",
            codeAnchor = "AppViewModel.moveDriveFiles / DriveMove",
        ),
        JarvisActionSpec(
            id = "drive.rename_file",
            feature = "Drive Files",
            title = "Rename Google Drive file",
            description = "Renames a Google Drive file or folder after checking transfer locks and sibling name collisions.",
            category = JarvisActionCategory.FILE_ORGANIZATION,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "File can be renamed back to its previous name.",
            codeAnchor = "AppViewModel.renameDriveFile / Rename",
        ),
        JarvisActionSpec(
            id = "drive.trash_files",
            feature = "Drive Files",
            title = "Trash Google Drive files",
            description = "Moves user-selected Google Drive files to Google Drive's trash after confirmation.",
            category = JarvisActionCategory.DELETE_USER_DATA,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = true,
            undoDetails = "Recoverable from Google Drive trash.",
            codeAnchor = "AppViewModel.trashDriveFiles / DriveTrash",
        ),
        JarvisActionSpec(
            id = "drive.toggle_favorite",
            feature = "Drive Files",
            title = "Toggle Google Drive favorite",
            description = "Stars or unstars a Google Drive file or folder for the current account.",
            category = JarvisActionCategory.FILE_ORGANIZATION,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Favorite state can be toggled back.",
            codeAnchor = "AppViewModel.toggleDriveFavorite",
        ),
        JarvisActionSpec(
            id = "drive.forget_video_stream",
            feature = "Drive Files",
            title = "Forget cached Google Vids stream memo",
            description = "Removes a single in-memory Google Vids render memo for a Drive file so the next playback requests a fresh stream.",
            category = JarvisActionCategory.CACHE_AND_TEMP,
            tag = JarvisActionTag.AUTOMATIC_OK,
            undoable = true,
            undoDetails = "The in-memory render memo is rebuilt on the next playback attempt.",
            codeAnchor = "AppViewModel.forgetVideoStream / DriveClient.forgetVideoStream",
        ),
        JarvisActionSpec(
            id = "drive.scan_folders",
            feature = "Drive Files",
            title = "Scan Google Drive folder sizes",
            description = "Reads Google Drive folder metadata and computes per-folder item counts and sizes.",
            category = JarvisActionCategory.SCAN_AND_INDEX,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Running scan can be stopped at any time.",
            codeAnchor = "AppViewModel.startDriveFolderScan / DriveFolderSizes",
        ),

        // ------------------------------------------------------------------ Google Photos Importer
        JarvisActionSpec(
            id = "google_photos.import_selection",
            feature = "Google Photos",
            title = "Import from Google Photos Picker",
            description = "Opens Google Photos Picker and downloads user-picked original photos and videos into Pictures/DriveLift/Google Photos.",
            category = JarvisActionCategory.TRANSFER_AND_SYNC,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Imported media files are saved to MediaStore and must be trashed manually if unwanted.",
            codeAnchor = "GooglePhotosImporter / GooglePhotosImportWorker",
        ),

        // ------------------------------------------------------------------ Save to DriveLift
        JarvisActionSpec(
            id = "savelink.enqueue_download",
            feature = "Save to DriveLift",
            title = "Download media from link",
            description = "Queues and downloads highest-quality photo or video from a user-pasted or shared link into Pictures/DriveLift or Movies/DriveLift.",
            category = JarvisActionCategory.TRANSFER_AND_SYNC,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Download can be cancelled while queued or in progress.",
            codeAnchor = "SaveLinkRepository.enqueueLinks / SaveLinkWorker",
        ),
        JarvisActionSpec(
            id = "savelink.cancel_download",
            feature = "Save to DriveLift",
            title = "Cancel link download",
            description = "Cancels one or all queued/active Save to DriveLift downloads.",
            category = JarvisActionCategory.TRANSFER_AND_SYNC,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Cancelled download must be re-queued manually.",
            codeAnchor = "SaveLinkRepository.cancel / SaveLinkRepository.cancelAll",
        ),
        JarvisActionSpec(
            id = "savelink.retry_download",
            feature = "Save to DriveLift",
            title = "Retry failed link download",
            description = "Requeues failed Save to DriveLift downloads.",
            category = JarvisActionCategory.TRANSFER_AND_SYNC,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Download can be cancelled again.",
            codeAnchor = "SaveLinkRepository.retry / SaveLinkRepository.retryFailed",
        ),
        JarvisActionSpec(
            id = "savelink.remove_download_item",
            feature = "Save to DriveLift",
            title = "Remove link download history entry",
            description = "Deletes an entry or finished entries from the Save to DriveLift downloads database.",
            category = JarvisActionCategory.DELETE_USER_DATA,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = false,
            undoDetails = "Deleted download queue entries cannot be restored.",
            codeAnchor = "SaveLinkRepository.remove / SaveLinkRepository.clearFinished",
        ),
        JarvisActionSpec(
            id = "savelink.social_sign_in",
            feature = "Save to DriveLift",
            title = "Sign in to social platform",
            description = "Opens X, Instagram, or Facebook sign-in in WebView and seals session cookies with Android Keystore.",
            category = JarvisActionCategory.UNLOCK_OR_AUTH,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = true,
            undoDetails = "Session can be wiped by signing out.",
            codeAnchor = "SocialSignIn / XSession / IgSession / FbSession",
        ),
        JarvisActionSpec(
            id = "savelink.social_sign_out",
            feature = "Save to DriveLift",
            title = "Sign out of social platform",
            description = "Wipes sealed social session cookies and clears WebView cookies for that platform.",
            category = JarvisActionCategory.UNLOCK_OR_AUTH,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = false,
            undoDetails = "Session cookies are wiped; user must sign in again.",
            codeAnchor = "XSession / IgSession / FbSession",
        ),

        // ------------------------------------------------------------------ Encrypted Vault
        JarvisActionSpec(
            id = "vault.unlock",
            feature = "Vault",
            title = "Unlock encrypted vault",
            description = "Unlocks the encrypted vault in memory after BiometricPrompt or device screen-lock verification.",
            category = JarvisActionCategory.UNLOCK_OR_AUTH,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = true,
            undoDetails = "Vault can be locked again immediately or when leaving the screen.",
            codeAnchor = "VaultActivity / VaultViewModel.onUnlocked",
        ),
        JarvisActionSpec(
            id = "vault.lock",
            feature = "Vault",
            title = "Lock encrypted vault",
            description = "Clears in-memory vault unlock state and closes decrypted viewers.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Requires biometric or screen-lock authentication to unlock again.",
            codeAnchor = "VaultViewModel.lock",
        ),
        JarvisActionSpec(
            id = "vault.import_files",
            feature = "Vault",
            title = "Import files into encrypted vault",
            description = "Encrypts selected files with Tink streaming AEAD and verifies size+SHA-256 before listing.",
            category = JarvisActionCategory.FILE_ORGANIZATION,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Imported vault items remain encrypted until exported or permanently deleted.",
            codeAnchor = "VaultViewModel.importUris",
        ),
        JarvisActionSpec(
            id = "vault.trash_originals",
            feature = "Vault",
            title = "Trash originals after vault import",
            description = "Moves original phone media to Android trash after verified vault encryption, excluding transfer-held items.",
            category = JarvisActionCategory.DELETE_USER_DATA,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = true,
            undoDetails = "Originals are moved to Android trash and can be restored from there.",
            codeAnchor = "VaultViewModel.prepareTrash",
        ),
        JarvisActionSpec(
            id = "vault.export_file",
            feature = "Vault",
            title = "Export decrypted file from vault",
            description = "Decrypts a vault item and writes an unencrypted copy to a user-chosen document URI with size+SHA-256 check.",
            category = JarvisActionCategory.FILE_ORGANIZATION,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Creates an unencrypted copy at the chosen destination.",
            codeAnchor = "VaultViewModel.export",
        ),
        JarvisActionSpec(
            id = "vault.delete_permanently",
            feature = "Vault",
            title = "Permanently delete item from vault",
            description = "Permanently deletes an encrypted item and its thumbnail from the vault.",
            category = JarvisActionCategory.DELETE_USER_DATA,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = false,
            undoDetails = "Permanent deletion from the vault cannot be undone.",
            codeAnchor = "VaultViewModel.confirmDelete",
        ),

        // ------------------------------------------------------------------ App Lock
        JarvisActionSpec(
            id = "applock.unlock_app",
            feature = "App Lock",
            title = "Unlock protected app",
            description = "Grants temporary access to a protected app after PIN or biometric verification.",
            category = JarvisActionCategory.UNLOCK_OR_AUTH,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = true,
            undoDetails = "App re-locks on screen off or unlock expiry.",
            codeAnchor = "AppLockGateActivity / AppLockPolicyEngine.recordUnlock",
        ),
        JarvisActionSpec(
            id = "applock.pause",
            feature = "App Lock",
            title = "Pause App Lock protection",
            description = "Temporarily pauses App Lock enforcement across protected apps.",
            category = JarvisActionCategory.UNLOCK_OR_AUTH,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = true,
            undoDetails = "App Lock protection can be resumed immediately.",
            codeAnchor = "AppLockPolicyEngine.pauseAppLock / AppLockPauseTileService",
        ),
        JarvisActionSpec(
            id = "applock.resume",
            feature = "App Lock",
            title = "Resume App Lock protection",
            description = "Re-enables App Lock enforcement immediately.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Can be paused again after authentication.",
            codeAnchor = "AppLockPolicyEngine.resumeAppLock",
        ),
        JarvisActionSpec(
            id = "applock.configure_policy",
            feature = "App Lock",
            title = "Configure App Lock PIN and protected apps",
            description = "Updates App Lock enabled state, PIN credential hash, or the list of protected apps.",
            category = JarvisActionCategory.UNLOCK_OR_AUTH,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = true,
            undoDetails = "Policy settings and protected app list can be changed back.",
            codeAnchor = "AppLockManagerScreen / AppLockPreferencesRepository",
        ),

        // ------------------------------------------------------------------ Auto Mode
        JarvisActionSpec(
            id = "automode.pair_and_bootstrap",
            feature = "Auto Mode",
            title = "Pair wireless ADB and grant permissions",
            description = "Pairs wireless ADB and executes one-time bootstrap to grant WRITE_SECURE_SETTINGS.",
            category = JarvisActionCategory.UNLOCK_OR_AUTH,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = true,
            undoDetails = "Auto Mode can be turned off.",
            codeAnchor = "AdbSilentExecutor.pairWithCode / runOneTimeBootstrap",
        ),
        JarvisActionSpec(
            id = "automode.turn_off",
            feature = "Auto Mode",
            title = "Turn off Auto Mode",
            description = "Disables Auto Mode and closes active wireless ADB sessions.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Auto Mode can be re-enabled.",
            codeAnchor = "AdbSilentExecutor.turnOffAutoMode",
        ),
        JarvisActionSpec(
            id = "automode.trim_caches_silent",
            feature = "Auto Mode",
            title = "Trim system app caches via ADB",
            description = "Runs pm trim-caches silently via wireless ADB to ask Android to free cache space.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Trimmed system caches cannot be restored, though apps regenerate them.",
            codeAnchor = "AdbSilentExecutor.trimCachesSilent",
        ),

        // ------------------------------------------------------------------ Cleaner
        JarvisActionSpec(
            id = "cleaner.clear_drivelift_cache",
            feature = "Cleaner",
            title = "Clear DriveLift own cache and temp files",
            description = "Deletes DriveLift's own app-private cache and temporary staging files only (requires confirmation until a cache-scoped executor is wired).",
            category = JarvisActionCategory.CACHE_AND_TEMP,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Cache and temporary files are removed permanently and regenerated when needed.",
            codeAnchor = "SafeStorageCleanupExecutor",
        ),
        JarvisActionSpec(
            id = "cleaner.delete_selected_junk",
            feature = "Cleaner",
            title = "Delete selected junk or duplicate files",
            description = "Deletes user-selected junk or duplicate files on device storage after explicit selection.",
            category = JarvisActionCategory.DELETE_USER_DATA,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = false,
            undoDetails = "Deleted files cannot be undone.",
            codeAnchor = "SafeStorageCleanupExecutor.execute",
        ),
        JarvisActionSpec(
            id = "cleaner.scan_storage",
            feature = "Cleaner",
            title = "Scan storage for junk and duplicates",
            description = "Scans local storage for junk files, duplicate hashes, and app cache usage.",
            category = JarvisActionCategory.SCAN_AND_INDEX,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Scan can be cancelled.",
            codeAnchor = "DeepJunkScanner / DuplicateFileFinder / AppCacheAndUsageAggregator",
        ),
        JarvisActionSpec(
            id = "cleaner.guided_cache_session",
            feature = "Cleaner",
            title = "Run guided app cache cleanup",
            description = "Opens Android app info screens sequentially so the user can clear individual app caches.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Cleared app caches cannot be restored.",
            codeAnchor = "GuidedSessionController",
        ),

        // ------------------------------------------------------------------ Hibernation / Sleep Mode
        JarvisActionSpec(
            id = "hibernation.sleep_apps",
            feature = "Hibernation",
            title = "Hibernate selected background apps",
            description = "Runs ADB force-stop/hibernation commands on user-selected background drainer apps.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Hibernated apps can be woken or relaunched.",
            codeAnchor = "HibernationCommandBuilder.buildSleepSequence / AdbSilentExecutor.sleepApp",
        ),
        JarvisActionSpec(
            id = "hibernation.wake_apps",
            feature = "Hibernation",
            title = "Wake hibernated apps",
            description = "Clears sleep-mode restrictions for previously hibernated apps.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Apps can be put back into sleep mode.",
            codeAnchor = "HibernationCommandBuilder.buildWakeSequence / SleepSessionStateMachine",
        ),

        // ------------------------------------------------------------------ Storage Intelligence
        JarvisActionSpec(
            id = "storage_intel.run_scan",
            feature = "Storage Intelligence",
            title = "Run Storage Intelligence scan",
            description = "Scans local storage and Drive metadata for cross-source duplicates, large files, and orphan caches.",
            category = JarvisActionCategory.SCAN_AND_INDEX,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Running scan can be cancelled.",
            codeAnchor = "StorageIntelligenceViewModel.startScan / StorageIntelligenceWorker",
        ),
        JarvisActionSpec(
            id = "storage_intel.clean_orphans",
            feature = "Storage Intelligence",
            title = "Delete selected orphan cache artifacts",
            description = "Deletes user-selected orphan cache directories or artifacts left by uninstalled apps.",
            category = JarvisActionCategory.DELETE_USER_DATA,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = false,
            undoDetails = "Deleted orphan artifacts cannot be undone.",
            codeAnchor = "StorageIntelligenceViewModel.confirmCleanup",
        ),
        JarvisActionSpec(
            id = "storage_intel.trash_duplicates_or_large",
            feature = "Storage Intelligence",
            title = "Trash selected duplicates or large files",
            description = "Moves user-selected local or Drive duplicate/large files to Android or Drive trash while keeping at least one copy per duplicate group.",
            category = JarvisActionCategory.DELETE_USER_DATA,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = true,
            undoDetails = "Recoverable from Android trash or Google Drive trash.",
            codeAnchor = "StorageIntelligenceViewModel.confirmCleanup",
        ),

        // ------------------------------------------------------------------ Intelligence / Smart Rules & OCR
        JarvisActionSpec(
            id = "intelligence.run_smart_rule",
            feature = "Intelligence Rules",
            title = "Execute Smart Folder copy, upload, or dry-run rule",
            description = "Runs an enabled Smart Folder rule in dry-run preview, COPY_LOCAL, or UPLOAD_CLOUD mode on user-picked folders while keeping source documents.",
            category = JarvisActionCategory.FILE_ORGANIZATION,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Dry-run makes no changes; copied or queued files stay alongside originals and must be reversed manually.",
            codeAnchor = "SmartRuleExecutor.run (COPY_LOCAL / UPLOAD_CLOUD / dryRun)",
        ),
        JarvisActionSpec(
            id = "intelligence.move_smart_rule",
            feature = "Intelligence Rules",
            title = "Execute Smart Folder move rule",
            description = "Runs an enabled Smart Folder rule in MOVE_LOCAL mode, copying matched files to the destination and deleting each verified source document.",
            category = JarvisActionCategory.DELETE_USER_DATA,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = false,
            undoDetails = "Source documents are deleted after verified copy; move outcomes are logged and must be reversed manually.",
            codeAnchor = "SmartRuleExecutor.run / SmartRuleEngine (RuleActionType.MOVE_LOCAL)",
        ),
        JarvisActionSpec(
            id = "intelligence.schedule_move_smart_rule",
            feature = "Intelligence Rules",
            title = "Create, edit, or enable scheduled Smart Folder move rule",
            description = "Saves or enables a Smart Folder rule in MOVE_LOCAL mode, which SmartRuleScheduler.sync schedules periodically in WorkManager so SmartRuleWorker deletes each copied source document without another user trigger.",
            category = JarvisActionCategory.DELETE_USER_DATA,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = false,
            undoDetails = "Scheduled MOVE_LOCAL runs delete source documents after verified copy; disabling the rule stops future runs but cannot restore already deleted sources.",
            codeAnchor = "IntelligenceViewModel.saveRule / setRuleEnabled -> SmartRuleScheduler.sync -> SmartRuleWorker (RuleActionType.MOVE_LOCAL)",
        ),
        JarvisActionSpec(
            id = "intelligence.index_ocr",
            feature = "Intelligence Rules",
            title = "Index document text with OCR",
            description = "Extracts text on-device via OCR and updates the local offline search index.",
            category = JarvisActionCategory.SCAN_AND_INDEX,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "OCR index entries can be cleared.",
            codeAnchor = "OcrIndexer",
        ),
        JarvisActionSpec(
            id = "intelligence.offline_search",
            feature = "Intelligence Rules",
            title = "Run offline natural-language search",
            description = "Parses a natural-language query locally and searches DriveLift's offline index.",
            category = JarvisActionCategory.SCAN_AND_INDEX,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Read-only query with no state changes.",
            codeAnchor = "OfflineSearch / NaturalLanguageQueryParser",
        ),

        // ------------------------------------------------------------------ Cockpit / Dynamic Island
        JarvisActionSpec(
            id = "cockpit.toggle_torch",
            feature = "Cockpit",
            title = "Toggle flashlight torch or SOS",
            description = "Turns the device camera flashlight on/off, adjusts torch strength, or toggles SOS pattern.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Torch or SOS can be turned off immediately.",
            codeAnchor = "CockpitTorchController",
        ),
        JarvisActionSpec(
            id = "cockpit.toggle_private_dns",
            feature = "Cockpit",
            title = "Toggle Private DNS",
            description = "Switches Private DNS between off and the last remembered provider hostname via WRITE_SECURE_SETTINGS.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Private DNS can be toggled back to its previous mode.",
            codeAnchor = "PrivateDnsController.toggle",
        ),
        JarvisActionSpec(
            id = "cockpit.cycle_ringer_mode",
            feature = "Cockpit",
            title = "Cycle ringer mode",
            description = "Cycles device ringer mode between Normal, Vibrate, and Silent.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Ringer mode can be cycled back.",
            codeAnchor = "CockpitQuickControlsController.cycleRingerMode",
        ),
        JarvisActionSpec(
            id = "cockpit.call_action",
            feature = "Cockpit",
            title = "Control active phone call",
            description = "Answers, declines, hangs up, mutes microphone, or switches audio output on an active call.",
            category = JarvisActionCategory.SEND_MESSAGE_OR_SHARE,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = false,
            undoDetails = "Answering, declining, or ending a live call cannot be undone.",
            codeAnchor = "CockpitCallActionsController",
        ),
        JarvisActionSpec(
            id = "cockpit.send_inline_reply",
            feature = "Cockpit",
            title = "Send inline WhatsApp reply",
            description = "Sends the user-entered reply text to a WhatsApp notification via its RemoteInput PendingIntent.",
            category = JarvisActionCategory.SEND_MESSAGE_OR_SHARE,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = false,
            undoDetails = "Once sent through the notification PendingIntent, the reply cannot be unsent by DriveLift.",
            codeAnchor = "CockpitNotificationListener.sendInlineReply",
        ),
        JarvisActionSpec(
            id = "cockpit.stop_media_or_recording",
            feature = "Cockpit",
            title = "Stop screen recording or media action",
            description = "Invokes the notification action to stop an active screen recording or media session.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Stopping a screen recording cannot be undone.",
            codeAnchor = "CockpitCallActionsController.stopRecording / CockpitNotificationActions",
        ),
        JarvisActionSpec(
            id = "cockpit.launch_pinned_app",
            feature = "Cockpit",
            title = "Launch pinned app",
            description = "Launches a user-pinned application from the Cockpit Dynamic Island.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Opening another app cannot be undone automatically.",
            codeAnchor = "PinnedAppsRepository",
        ),
        JarvisActionSpec(
            id = "cockpit.open_system_settings",
            feature = "Cockpit",
            title = "Open Android system settings page",
            description = "Opens system settings panels (Wi-Fi, Data Usage, Bluetooth, Private DNS, Location, Usage Access, or DND).",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Navigation action; user presses Back to return.",
            codeAnchor = "CockpitQuickControlsController",
        ),
        JarvisActionSpec(
            id = "cockpit.led_flash_alert",
            feature = "Cockpit",
            title = "Flash LED for system alert",
            description = "Blinks the camera LED briefly for an incoming notification or call alert when enabled.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Flash alert stops automatically or can be cancelled.",
            codeAnchor = "CockpitLedFlashAlertController",
        ),
        JarvisActionSpec(
            id = "cockpit.toggle_overlay",
            feature = "Cockpit",
            title = "Toggle Cockpit Dynamic Island overlay",
            description = "Starts or stops the Cockpit overlay service and Quick Settings tile.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Overlay can be turned off or back on.",
            codeAnchor = "CockpitOverlayService / CockpitQuickSettingsTile",
        ),

        // ------------------------------------------------------------------ Volume Bubble
        JarvisActionSpec(
            id = "volume_bubble.adjust_volume",
            feature = "Volume Bubble",
            title = "Adjust audio stream volume or mute",
            description = "Sets media, ring, notification, or alarm stream volume or toggles media mute.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Volume level or mute state can be restored.",
            codeAnchor = "VolumePanelActivity / VolumeBubbleService",
        ),
        JarvisActionSpec(
            id = "volume_bubble.adjust_brightness",
            feature = "Volume Bubble",
            title = "Adjust screen brightness or Auto mode",
            description = "Updates screen brightness percentage or toggles Auto brightness via WRITE_SETTINGS.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Brightness level or Auto mode can be restored.",
            codeAnchor = "VolumePanelActivity.BrightnessRow",
        ),

        // ------------------------------------------------------------------ Desktop Drop
        JarvisActionSpec(
            id = "desktop_drop.start_server",
            feature = "Desktop Drop",
            title = "Start Desktop Drop LAN server",
            description = "Starts the local HTTP/HTTPS LAN server, mDNS responder, and optional local-only hotspot.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Server and hotspot can be stopped immediately.",
            codeAnchor = "DesktopDropController.startServer",
        ),
        JarvisActionSpec(
            id = "desktop_drop.stop_server",
            feature = "Desktop Drop",
            title = "Stop Desktop Drop LAN server",
            description = "Stops the local LAN server, mDNS responder, and local-only hotspot.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Server can be started again.",
            codeAnchor = "DesktopDropController.stopServer",
        ),
        JarvisActionSpec(
            id = "desktop_drop.approve_peer",
            feature = "Desktop Drop",
            title = "Approve Desktop Drop browser peer",
            description = "Grants a knocking desktop browser session access after biometric confirmation.",
            category = JarvisActionCategory.UNLOCK_OR_AUTH,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = true,
            undoDetails = "Peer session can be revoked immediately.",
            codeAnchor = "DesktopDropController.approveKnockAfterBiometric",
        ),
        JarvisActionSpec(
            id = "desktop_drop.revoke_peer",
            feature = "Desktop Drop",
            title = "Revoke Desktop Drop browser peer",
            description = "Revokes an active Desktop Drop browser session.",
            category = JarvisActionCategory.DEVICE_AND_SYSTEM,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Revoked peer must knock and be approved again.",
            codeAnchor = "DesktopDropController.revokePeer",
        ),
        JarvisActionSpec(
            id = "desktop_drop.receive_upload",
            feature = "Desktop Drop",
            title = "Receive files uploaded from desktop",
            description = "Writes files uploaded by an approved desktop browser to the chosen local destination folder.",
            category = JarvisActionCategory.TRANSFER_AND_SYNC,
            tag = JarvisActionTag.ASK,
            undoable = false,
            undoDetails = "Received files remain in the destination folder until trashed manually.",
            codeAnchor = "DropDestinationWriter / ResumableUploadStore",
        ),
        JarvisActionSpec(
            id = "desktop_drop.share_items",
            feature = "Desktop Drop",
            title = "Stage files for Desktop Drop download",
            description = "Stages selected local files or folders for download by an approved desktop browser.",
            category = JarvisActionCategory.SEND_MESSAGE_OR_SHARE,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = true,
            undoDetails = "Staged items can be removed or cleared from the share list.",
            codeAnchor = "DesktopDropController.addSharedDocumentUris / addSharedMediaFiles",
        ),

        // ------------------------------------------------------------------ WhatsApp Quick Sender
        JarvisActionSpec(
            id = "whatsapp.prepare_zip",
            feature = "WhatsApp Sender",
            title = "Prepare folder ZIP for WhatsApp",
            description = "Packages a selected folder into a temporary ZIP archive in DriveLift's cache.",
            category = JarvisActionCategory.FILE_ORGANIZATION,
            tag = JarvisActionTag.ASK,
            undoable = true,
            undoDetails = "Temporary ZIP in cache can be deleted.",
            codeAnchor = "FolderZipPreparer",
        ),
        JarvisActionSpec(
            id = "whatsapp.cleanup_stale_zip_archives",
            feature = "WhatsApp Sender",
            title = "Clean up stale WhatsApp ZIP staging files",
            description = "Deletes aged .zip and .tmp staging files from DriveLift's WhatsApp ZIP cache directory.",
            category = JarvisActionCategory.CACHE_AND_TEMP,
            tag = JarvisActionTag.AUTOMATIC_OK,
            undoable = false,
            undoDetails = "Expired staged ZIP and temporary files are removed permanently and can be re-created from the source folder.",
            codeAnchor = "FolderZipPreparer.cleanupStaleArchives",
        ),
        JarvisActionSpec(
            id = "whatsapp.send_media",
            feature = "WhatsApp Sender",
            title = "Send media or ZIP to WhatsApp",
            description = "Builds and launches a WhatsApp share intent for selected media items or a prepared folder ZIP.",
            category = JarvisActionCategory.SEND_MESSAGE_OR_SHARE,
            tag = JarvisActionTag.NEVER_AUTOMATIC,
            undoable = false,
            undoDetails = "Once handed off to WhatsApp and sent, the message cannot be undone by DriveLift.",
            codeAnchor = "WhatsAppShareEngine.sendItems / sendStagedArchive",
        ),
    )

    private val byIdMap: Map<String, JarvisActionSpec> = ALL.associateBy { it.id }

    /** Returns the action spec for [id], or null if not in the fixed inventory. */
    fun byId(id: String): JarvisActionSpec? = byIdMap[id]

    /** Returns all validation errors for a single [action]. Empty list means valid. */
    fun validateAction(action: JarvisActionSpec): List<String> {
        val errors = mutableListOf<String>()
        if (action.id.isBlank()) errors += "Action id must not be blank"
        if (action.feature.isBlank()) errors += "${action.id}: feature must not be blank"
        if (action.title.isBlank()) errors += "${action.id}: title must not be blank"
        if (action.description.isBlank()) errors += "${action.id}: description must not be blank"
        if (action.undoDetails.isBlank()) errors += "${action.id}: undoDetails must not be blank"
        if (action.codeAnchor.isBlank()) errors += "${action.id}: codeAnchor must not be blank"

        val tag = action.tag
        if (tag == null) {
            errors += "${action.id}: action must have a tag"
            return errors
        }

        if (action.category in NEVER_AUTOMATIC_CATEGORIES && tag != JarvisActionTag.NEVER_AUTOMATIC) {
            errors += "${action.id}: category ${action.category} must be tagged never-automatic, was ${tag.wireValue}"
        }

        if (looksLikeDeleteAction(action) && tag == JarvisActionTag.AUTOMATIC_OK) {
            errors += "${action.id}: delete-type action must never be tagged automatic-ok"
        }

        if (tag == JarvisActionTag.AUTOMATIC_OK && action.category != JarvisActionCategory.CACHE_AND_TEMP) {
            errors += "${action.id}: automatic-ok is allowed only for CACHE_AND_TEMP, was ${action.category}"
        }

        return errors
    }

    /** Validates the entire [actions] list for duplicates and policy violations. */
    fun validateInventory(actions: List<JarvisActionSpec> = ALL): List<String> {
        val errors = mutableListOf<String>()
        if (actions.isEmpty()) {
            errors += "Inventory must not be empty"
            return errors
        }
        val seenIds = HashSet<String>(actions.size)
        for (action in actions) {
            if (!seenIds.add(action.id)) {
                errors += "Duplicate action id: ${action.id}"
            }
            errors += validateAction(action)
        }
        return errors
    }

    private val NEVER_AUTOMATIC_CATEGORIES = setOf(
        JarvisActionCategory.DELETE_USER_DATA,
        JarvisActionCategory.SEND_MESSAGE_OR_SHARE,
        JarvisActionCategory.UNLOCK_OR_AUTH,
        JarvisActionCategory.SPEND_MONEY,
    )

    private val DELETE_KEYWORDS = listOf("delete", "trash", "remove", "wipe", "purge")

    private fun looksLikeDeleteAction(action: JarvisActionSpec): Boolean {
        if (action.category == JarvisActionCategory.DELETE_USER_DATA) return true
        if (action.category == JarvisActionCategory.CACHE_AND_TEMP) return false
        val combined = "${action.id} ${action.title} ${action.description}".lowercase()
        return DELETE_KEYWORDS.any { keyword -> Regex("\\b$keyword\\w*").containsMatchIn(combined) }
    }
}
