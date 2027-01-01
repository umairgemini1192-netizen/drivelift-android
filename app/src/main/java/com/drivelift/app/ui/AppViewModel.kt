package com.drivelift.app.ui

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.drivelift.app.Graph
import com.drivelift.app.data.MediaAccess
import com.drivelift.app.data.MediaFolder
import com.drivelift.app.data.PresetEntity
import com.drivelift.app.data.StatusCount
import com.drivelift.app.data.TransferEntity
import com.drivelift.app.data.groupFolders
import com.drivelift.app.drive.ACCOUNT_BOUND_STATUSES
import com.drivelift.app.drive.AccountConnector
import com.drivelift.app.drive.ConnectOutcome
import com.drivelift.app.drive.DriveAbout
import com.drivelift.app.drive.DriveAuth
import com.drivelift.app.drive.DriveFolders
import com.drivelift.app.drive.stillConnected
import com.drivelift.app.transfer.Destination
import com.drivelift.app.transfer.LiveProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class DriveConn { UNKNOWN, CONNECTING, CONNECTED, DISCONNECTED }

/** Non-PII layout and window inset measurements recorded by the destination folder picker. */
data class PickerWindowMetrics(
    val windowWidthPx: Int = 0,
    val windowHeightPx: Int = 0,
    val topInsetPx: Int = 0,
    val bottomInsetPx: Int = 0,
    val rootBottomPx: Int = 0,
    val footerTopPx: Int = 0,
    val footerBottomPx: Int = 0,
    val moveHereTopPx: Int = 0,
    val moveHereBottomPx: Int = 0,
    val moveHereHeightPx: Int = 0,
)


/** Outlives any one screen, so removal reservations asked to be released as a screen closes still are. */
private val RELEASE_SCOPE = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = Graph.get(app)
    private val dao = graph.db.transfers()
    val drive get() = graph.drive

    /** What the Drive browser lists and creates folders through. Replaced only in screenshot tests. */
    var driveFolders: DriveFolders = graph.drive
    val localExplorer get() = graph.localExplorer
    val localDetails get() = graph.localDetails
    val prefs get() = graph.prefs

    val tab = MutableStateFlow(0)

    /** The screen Home asked for, until the unlocked app shows it. */
    val homeRoute = MutableStateFlow<HomeRoute?>(null)

    /** Pending request from the side panel Tools page to open Storage Cleaner behind LockGate. */
    val openCleanerPending = MutableStateFlow(false)

    /** Persists lazy list and grid scroll offsets per route and folder path across tab switches and Back. */
    val scrollPositions = ScrollPositionStore()

    /**
     * In-memory active video editor snapshot preserved across app switches, share sheets,
     * configuration changes, and lock-gate unmounts. Never writes Vault drafts to disk.
     */
    data class ActiveEditorSnapshot(
        val sourceKey: String,
        val session: com.drivelift.app.feature.editor.EditorSession,
        val navState: com.drivelift.app.feature.editor.EditorUiNavState = com.drivelift.app.feature.editor.EditorUiNavState(),
    )

    private var activeEditor: ActiveEditorSnapshot? = null

    fun activeEditorFor(sourceKey: String): ActiveEditorSnapshot? =
        activeEditor?.takeIf { it.sourceKey == sourceKey }

    fun updateActiveEditor(
        sourceKey: String,
        session: com.drivelift.app.feature.editor.EditorSession,
        navState: com.drivelift.app.feature.editor.EditorUiNavState,
    ) {
        activeEditor = ActiveEditorSnapshot(sourceKey = sourceKey, session = session, navState = navState)
    }

    fun clearActiveEditor(sourceKey: String? = null) {
        if (sourceKey == null || activeEditor?.sourceKey == sourceKey) {
            activeEditor = null
        }
    }

    // Phone media
    val media = graph.media.items
    val mediaLoaded = graph.media.loaded
    val folders: StateFlow<List<MediaFolder>> = media.map { groupFolders(it) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val selection = MutableStateFlow<Set<Long>>(emptySet())

    // Drive connection
    val driveConn = MutableStateFlow(DriveConn.UNKNOWN)
    val account = MutableStateFlow<DriveAbout?>(null)

    /** When [account], and so the Drive quota, was last read from Drive (Storage, issue #42). */
    val accountReadAt = MutableStateFlow<Long?>(null)
    val consentRequests = MutableSharedFlow<PendingIntent>(extraBufferCapacity = 1)
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    // Transfers
    val transfers: StateFlow<List<TransferEntity>> = dao.observeRecent(400)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val counts: StateFlow<Map<String, StatusCount>> = dao.observeCounts()
        .map { list -> list.associateBy { it.status } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val trackedUris: StateFlow<Set<String>> = dao.observeTrackedUris()
        .map { it.toHashSet() as Set<String> }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())
    val presets: StateFlow<List<PresetEntity>> = graph.db.presets().observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    // Favorites (file manager, issues #36 and #42)
    private val favoriteDao = graph.db.favorites()
    val favorites: StateFlow<List<com.drivelift.app.data.FavoriteEntity>> = favoriteDao.observe()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val favoriteIds: StateFlow<Set<String>> = favorites.map { list -> list.mapTo(HashSet()) { it.id } as Set<String> }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /**
     * [com.drivelift.app.data.accountHash] of the connected Drive account (the saved pin), or null
     * while Drive is not connected. Drive favorites of any other account are never looked up.
     */
    val connectedAccountHash: StateFlow<String?> = kotlinx.coroutines.flow.combine(driveConn, prefs.accountEmailFlow) { conn, pin ->
        if (conn == DriveConn.CONNECTED) pin?.takeIf { it.isNotBlank() }?.let { com.drivelift.app.data.accountHash(it) }
        else null
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Drive lookups for favorites of the connected account, by favorite id. */
    val driveChecks = MutableStateFlow<Map<String, com.drivelift.app.data.DriveCheck>>(emptyMap())

    /**
     * Favorites shown for the account in use and those kept out of sight (Drive favorites of any
     * other account, or every Drive favorite while Drive is not connected).
     */
    val favoriteCounts: StateFlow<com.drivelift.app.data.FavoriteCounts> =
        kotlinx.coroutines.flow.combine(favorites, connectedAccountHash) { favs, connected ->
            com.drivelift.app.data.favoriteCounts(favs, connected)
        }
            .stateIn(viewModelScope, SharingStarted.Eagerly, com.drivelift.app.data.FavoriteCounts(0, 0))

    /**
     * Every favorite that may be shown, with where it is now, or null until first worked out.
     * Drive favorites of another account (or all of them while Drive is not connected) are left
     * out entirely: nothing saved for them reaches the screen. Recomputed when the listing,
     * account or a lookup changes.
     */
    val favoriteRows: StateFlow<List<com.drivelift.app.data.FavoriteRow>?> = kotlinx.coroutines.flow.combine(
        favorites, media, mediaLoaded, folders, kotlinx.coroutines.flow.combine(connectedAccountHash, driveChecks, ::Pair),
    ) { favs, items, loaded, folderList, (connected, checks) ->
        val ctx = com.drivelift.app.data.FavoriteContext(
            phoneLoaded = loaded,
            visibility = MediaAccess.visibility(getApplication()),
            mediaById = items.associateBy { it.id },
            foldersByBucket = folderList.associateBy { it.bucketId },
            connectedAccount = connected,
            driveChecks = checks,
        )
        favs.filter { com.drivelift.app.data.isFavoriteShown(it, connected) }
            .map { com.drivelift.app.data.FavoriteRow(it, com.drivelift.app.data.resolveFavorite(it, ctx)) }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun toggleFavorite(favorite: com.drivelift.app.data.FavoriteEntity) {
        viewModelScope.launch {
            val added = favoriteDao.toggle(favorite)
            messages.emit(if (added) "Added ${favorite.name} to favorites" else "Removed ${favorite.name} from favorites")
        }
    }

    fun toggleFavorite(folder: MediaFolder) = toggleFavorite(com.drivelift.app.data.favoriteOf(folder))

    fun toggleFavorite(item: com.drivelift.app.data.MediaItem) = toggleFavorite(com.drivelift.app.data.favoriteOf(item))

    /** Stars a Drive file or folder for the connected account. [location] is the Drive path it is in. */
    fun toggleDriveFavorite(file: com.drivelift.app.drive.DriveFile, location: String) {
        val account = connectedAccountHash.value
        if (account == null) {
            messages.tryEmit("Connect Google Drive first.")
            return
        }
        // A file already saved keeps its first location; a new one records where it was starred.
        toggleFavorite(com.drivelift.app.data.favoriteOf(file, account, location))
    }

    /** Whether the Drive item [driveId] is a favorite of the connected account. */
    fun isDriveFavorite(ids: Set<String>, account: String?, driveId: String): Boolean =
        account != null && com.drivelift.app.data.driveKey(account, driveId) in ids

    /** Removes one favorite (for example one that can no longer be found). The item itself is not touched. */
    fun removeFavorite(id: String) {
        viewModelScope.launch {
            // Named only when it may be shown for the account in use.
            val name = favoriteDao.get(id)
                ?.takeIf { com.drivelift.app.data.isFavoriteShown(it, connectedAccountHash.value) }?.name
            if (favoriteDao.delete(id) > 0) messages.emit(if (name != null) "Removed $name from favorites" else "Removed 1 hidden favorite")
            driveChecks.value = driveChecks.value - id
        }
    }

    /**
     * Removes every favorite kept out of sight for the account in use, without naming any of them.
     * The files themselves are not touched.
     */
    fun removeHiddenFavorites() {
        viewModelScope.launch {
            val connected = connectedAccountHash.value
            val hidden = favorites.value.filterNot { com.drivelift.app.data.isFavoriteShown(it, connected) }
            val removed = hidden.sumOf { favoriteDao.delete(it.id) }
            driveChecks.value = driveChecks.value - hidden.map { it.id }.toSet()
            if (removed > 0) messages.emit(if (removed == 1) "Removed 1 hidden favorite" else "Removed $removed hidden favorites")
        }
    }

    private var favoriteCheckJob: kotlinx.coroutines.Job? = null

    /**
     * Looks up, one by one, the Drive favorites saved from the connected account, as that
     * account. Favorites of any other account are left alone: no call is made for them.
     */
    fun checkDriveFavorites() {
        val hash = connectedAccountHash.value
        val email = prefs.accountEmail?.takeIf { it.isNotBlank() }
        val due = com.drivelift.app.data.driveFavoritesToCheck(favorites.value, hash)
        if (hash == null || email == null || due.isEmpty()) return
        favoriteCheckJob?.cancel()
        driveChecks.value = driveChecks.value + due.associate { it.id to com.drivelift.app.data.DriveCheck.Checking }
        favoriteCheckJob = viewModelScope.launch {
            for (favorite in due) {
                // The account may change while the list is checked; stop rather than ask as another.
                if (connectedAccountHash.value != hash) break
                val check = lookUpDriveFavorite(favorite.itemId, email)
                driveChecks.value = driveChecks.value + (favorite.id to check)
            }
        }
    }

    private suspend fun lookUpDriveFavorite(driveId: String, email: String): com.drivelift.app.data.DriveCheck =
        try {
            driveFolders.fileInfo(driveId, email)?.let { com.drivelift.app.data.DriveCheck.Found(it) }
                ?: com.drivelift.app.data.DriveCheck.Missing
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: com.drivelift.app.drive.AccountChangedException) {
            com.drivelift.app.data.DriveCheck.Failed("The connected Google account changed. Try again.")
        } catch (e: com.drivelift.app.drive.AuthRequiredException) {
            com.drivelift.app.data.DriveCheck.Failed("Google Drive authorization expired. Reconnect and try again.")
        } catch (e: com.drivelift.app.drive.DriveHttpException) {
            if (com.drivelift.app.data.isDriveAccessRefused(e.code, e.reason)) com.drivelift.app.data.DriveCheck.Denied(
                "This account can no longer open it. The owner may have stopped sharing it.",
            ) else com.drivelift.app.data.DriveCheck.Failed("Could not check it. ${com.drivelift.app.transfer.describeError(e)}.")
        } catch (e: Exception) {
            com.drivelift.app.data.DriveCheck.Failed("Could not check it. ${com.drivelift.app.transfer.describeError(e)}.")
        }

    /** A Drive folder to show next in the Drive tab, set when a favorite folder is opened. */
    data class DriveFolderRequest(
        val id: String,
        val name: String,
        /** A file to show ticked in that folder (Storage intelligence's folder arrow). */
        val highlightId: String? = null,
        /** A file to open in the viewer once the folder is shown (Storage intelligence's tap). */
        val openFile: com.drivelift.app.drive.DriveFile? = null,
    )

    val driveFolderRequest = MutableStateFlow<DriveFolderRequest?>(null)

    fun openDriveFolder(
        file: com.drivelift.app.drive.DriveFile,
        highlightId: String? = null,
        openFile: com.drivelift.app.drive.DriveFile? = null,
    ) {
        driveFolderRequest.value = DriveFolderRequest(file.id, file.name, highlightId, openFile)
        tab.value = TAB_DRIVE
    }

    val live = LiveProgress.state
    val pickerMetrics = MutableStateFlow(PickerWindowMetrics())
    val gridDensity: StateFlow<GridDensity> = graph.prefs.gridDensity
    /** Fill (true) or Fit (false) for every video; see [com.drivelift.app.data.Prefs.videoFill]. */
    val videoFill: StateFlow<Boolean> = graph.prefs.videoFill
    fun setVideoFill(fill: Boolean) = graph.prefs.setVideoFill(fill)

    /** Sideways swipe on a video: seek (true) or next file (false); see [com.drivelift.app.data.Prefs.videoSwipeSeek]. */
    val videoSwipeSeek: StateFlow<Boolean> = graph.prefs.videoSwipeSeek
    fun setVideoSwipeSeek(seek: Boolean) = graph.prefs.setVideoSwipeSeek(seek)

    /** The video player's Quick shortcuts and floating strip; see [com.drivelift.app.data.Prefs.videoPins]. */
    val videoPins: StateFlow<List<String>> = graph.prefs.videoPins
    fun setVideoPins(pins: List<String>) = graph.prefs.setVideoPins(pins)
    val videoFloating: StateFlow<Boolean> = graph.prefs.videoFloating
    val videoBackgroundAudio: StateFlow<Boolean> = graph.prefs.videoBackgroundAudio
    fun setVideoBackgroundAudio(on: Boolean) = graph.prefs.setVideoBackgroundAudio(on)
    fun setVideoFloating(on: Boolean) = graph.prefs.setVideoFloating(on)
    internal fun videoFloatSpot(landscape: Boolean): FloatSpot = graph.prefs.videoFloatSpot(landscape)
    internal fun setVideoFloatSpot(landscape: Boolean, spot: FloatSpot) = graph.prefs.setVideoFloatSpot(landscape, spot)
    val phoneSort: StateFlow<com.drivelift.app.data.FileSort> = graph.prefs.phoneSort
    val driveSort: StateFlow<com.drivelift.app.data.FileSort> = graph.prefs.driveSort
    /** Seconds the video player's skip buttons jump, kept across restarts. */
    val skipSeconds: StateFlow<Int> = graph.prefs.skipSeconds
    fun setSkipSeconds(value: Int) = graph.prefs.setSkipSeconds(value)
    fun setPhoneSort(value: com.drivelift.app.data.FileSort) = graph.prefs.setPhoneSort(value)
    fun setDriveSort(value: com.drivelift.app.data.FileSort) = graph.prefs.setDriveSort(value)

    fun setGridDensity(density: GridDensity) {
        graph.prefs.setGridDensity(density)
    }

    fun cycleGridDensity() {
        setGridDensity(gridDensity.value.nextAccessible())
    }

    val online: StateFlow<Boolean> = callbackFlow {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(true)
            }

            override fun onLost(network: Network) {
                trySend(manager.activeNetwork != null)
            }
        }
        trySend(manager.activeNetwork != null)
        manager.registerDefaultNetworkCallback(callback)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    init {
        refreshMedia()
        connectDrive(interactive = false)
        // Once the phone listing has loaded, a selection never names files that no longer exist,
        // for example files a trash request removed while the app was away, even when a saved
        // selection is restored after the process was recreated.
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(selection, media, mediaLoaded) { selected, items, loaded ->
                if (!loaded || selected.isEmpty()) null
                else items.mapTo(HashSet()) { it.id }.let { present -> selected.filterTo(HashSet()) { it in present } }
                    .takeIf { it.size != selected.size }
            }.collect { pruned -> if (pruned != null) selection.value = pruned }
        }
    }

    fun refreshMedia() {
        viewModelScope.launch { graph.media.refresh() }
    }

    /**
     * Work that belongs to the connected account and blocks switching to another one: transfers
     * that can still call Drive, and a confirmed Drive trash, move or rename that is still running.
     */
    suspend fun accountSwitchBlockers(): Int =
        dao.count(ACCOUNT_BOUND_STATUSES) +
            (if (driveTrashRun.value?.working == true) 1 else 0) +
            (if (driveMoveRun.value?.working == true) 1 else 0) +
            (if (driveRenameRun.value?.working == true) 1 else 0) +
            legacyVaultCleanupWaiting()

    /**
     * A mismatched Drive copy left by preview.94's vault sender is trashed only as the account
     * that made it, so it blocks a switch until it is gone, as a transfer does.
     */
    private suspend fun legacyVaultCleanupWaiting(): Int = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (com.drivelift.app.feature.vault.VaultMoves.hasLegacyBadCopies(
                com.drivelift.app.feature.vault.VaultModule.store(getApplication()),
            )
        ) 1 else 0
    }

    /** Account this session has a working authorization for. Null until a connection succeeds. */
    private var provenEmail: String? = null

    private val connector = AccountConnector(
        pin = prefs,
        identify = { token -> drive.about(token) },
        // A running Drive trash batch belongs to the account it was confirmed for, so it blocks a
        // switch the same way transfers do (issue #36).
        openTransfers = { accountSwitchBlockers() },
        forgetDestinations = {
            graph.db.presets().clear()
            drive.clearPreviewCache()
        },
    )

    /** A stream for the in-app video player, authorised for the connected account. */
    suspend fun openVideoStream(file: com.drivelift.app.drive.DriveFile): com.drivelift.app.drive.DriveVideoStream =
        driveFolders.openVideoStream(file)

    /** The player could not use the stream for [file]; see [com.drivelift.app.drive.DriveFolders.forgetVideoStream]. */
    fun forgetVideoStream(file: com.drivelift.app.drive.DriveFile) = driveFolders.forgetVideoStream(file)

    /**
     * Enqueues copy-only Drive-to-Phone downloads into the shared Transfers queue after checking
     * available phone storage first. Drive files are never moved or deleted.
     */
    fun saveDriveFilesToPhone(
        files: List<com.drivelift.app.drive.DriveFile>,
        folderRelativePath: String,
        folderLabel: String,
    ) {
        val targetFiles = files.filterNot { it.isFolder }
        if (targetFiles.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val totalKnown = targetFiles.fold(0L) { acc, f ->
                if (f.size <= 0L) acc else if (Long.MAX_VALUE - acc < f.size) Long.MAX_VALUE else acc + f.size
            }
            val freeBytes = com.drivelift.app.transfer.DriveSaveToPhone.availablePhoneBytes()
            if (!com.drivelift.app.transfer.DriveSaveToPhone.hasEnoughFreeSpace(freeBytes, totalKnown)) {
                messages.emit("Not enough free space on phone to save these files.")
                return@launch
            }
            val hash = connectedAccountHash.value.orEmpty()
            val rows = targetFiles.map { file ->
                com.drivelift.app.transfer.DriveSaveToPhone.rowFor(
                    file = file,
                    folderRelativePath = folderRelativePath,
                    folderLabel = folderLabel,
                    accountHash = hash,
                )
            }
            val added = graph.transfers.enqueueRows(rows)
            messages.emit(
                when {
                    added == 1 -> "Saving 1 file to $folderLabel"
                    added > 1 -> "Saving $added files to $folderLabel"
                    else -> "Already in Transfers queue"
                },
            )
        }
    }

    /**
     * Downloads a Drive file (or exports Google Docs/Sheets/Slides to PDF) into app-private cache
     * so it can be opened natively via FileProvider.
     */
    suspend fun downloadDriveFileToCache(
        file: com.drivelift.app.drive.DriveFile,
        targetFile: java.io.File? = null,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): java.io.File {
        val target = targetFile ?: java.io.File(
            java.io.File(getApplication<Application>().cacheDir, "drive_downloads"),
            com.drivelift.app.drive.driveDownloadFileName(file),
        )
        return driveFolders.downloadToFile(file, target, onProgress)
    }

    /** Saves a frame captured from a video into Pictures/DriveLift and says how it went. */
    suspend fun saveVideoFrame(bitmap: android.graphics.Bitmap, videoName: String, positionMs: Long) {
        val name = com.drivelift.app.data.frameFileName(videoName, positionMs)
        val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.drivelift.app.data.saveFrameToPictures(getApplication(), bitmap, name)
        }
        messages.emit(
            if (saved != null) "Saved $name to Pictures/${com.drivelift.app.data.FRAME_FOLDER}"
            else "Couldn't save the frame. Check that the phone has free space.",
        )
    }

    fun connectDrive(interactive: Boolean) {
        if (driveConn.value == DriveConn.CONNECTING) return
        driveConn.value = DriveConn.CONNECTING
        viewModelScope.launch {
            try {
                // A tap on Connect may be a switch of account, so that request is not pinned.
                // The saved pin itself is left alone until another account has been proven.
                val pinned = if (interactive) null else prefs.accountEmail?.takeIf { it.isNotBlank() }
                val result = DriveAuth.authorize(getApplication(), pinned)
                if (result.hasResolution()) {
                    settleUnchanged()
                    if (interactive) result.pendingIntent?.let { consentRequests.emit(it) }
                } else if (pinned != null) {
                    // Google answered for the saved account itself, so the pin already holds.
                    // The profile is only for display and may be missing while offline.
                    provenEmail = pinned
                    driveConn.value = DriveConn.CONNECTED
                    runCatching { drive.about() }
                        .onSuccess {
                            account.value = it
                            graph.driveSpace.keep(it)
                            accountReadAt.value = graph.clock()
                        }
                        .onFailure { messages.emit("Connected, but Drive did not answer: ${it.message}") }
                } else {
                    finish(connector.establish(result.accessToken))
                }
            } catch (e: Exception) {
                settleUnchanged()
                if (interactive) messages.emit(
                    "Could not reach Google sign-in (${e.message}). See docs/GOOGLE_SETUP.md."
                )
            }
        }
    }

    fun onConsentResult(data: Intent?) {
        viewModelScope.launch {
            try {
                finish(connector.establish(DriveAuth.tokenFromConsent(getApplication(), data)))
            } catch (e: Exception) {
                settleUnchanged()
                messages.emit("Google Drive was not connected (${e.message}). See docs/GOOGLE_SETUP.md.")
            }
        }
    }

    private suspend fun finish(outcome: ConnectOutcome) {
        when (outcome) {
            is ConnectOutcome.Connected -> {
                // The pin is saved by now, so work started from here runs on the proven account.
                account.value = outcome.about
                graph.driveSpace.keep(outcome.about)
                accountReadAt.value = graph.clock()
                provenEmail = outcome.about.email
                driveConn.value = DriveConn.CONNECTED
                graph.transfers.recover()
            }
            ConnectOutcome.Cancelled -> settleUnchanged()
            is ConnectOutcome.SwitchRefused -> {
                settleUnchanged()
                messages.emit(
                    "Still using ${outcome.current}. Finish, cancel or clear its transfers, and let a " +
                        "Drive trash finish, before switching to ${outcome.requested}."
                )
            }
        }
    }

    /** Nothing new was proven: connected only if the account connected before is still the saved pin. */
    private fun settleUnchanged() {
        driveConn.value =
            if (stillConnected(provenEmail, prefs.accountEmail)) DriveConn.CONNECTED else DriveConn.DISCONNECTED
    }

    // Selection
    fun toggle(id: Long) {
        selection.value = selection.value.let { if (id in it) it - id else it + id }
    }

    fun setSelected(ids: Collection<Long>, selected: Boolean) {
        selection.value = if (selected) selection.value + ids else selection.value - ids.toSet()
    }

    fun clearSelection() {
        selection.value = emptySet()
    }

    fun selectFolder(bucketId: Long) {
        selection.value = media.value.filter { it.bucketId == bucketId }.mapTo(HashSet()) { it.id }
    }

    // Transfers
    fun startTransfer(dest: Destination) {
        val ids = selection.value
        if (ids.isEmpty()) return
        selection.value = emptySet()
        viewModelScope.launch {
            if (!mediaLoaded.value && MediaAccess.hasPermission(getApplication())) {
                mediaLoaded.first { it }
            }
            val items = media.value.filter { it.id in ids }
            if (items.isEmpty()) return@launch
            val added = graph.transfers.enqueue(items, dest)
            val skipped = items.size - added
            messages.emit(
                if (skipped == 0) "$added items queued for Drive"
                else "$added queued. $skipped were already in a transfer or are waiting to go to the trash"
            )
            tab.value = TAB_TRANSFERS
        }
    }

    /**
     * Queues browsed files (the phone's file browser) for Move to Drive through the same Transfers
     * pipeline as Phone screen files, then shows Transfers. [unreachable] files Android gave no
     * address for are counted in the message.
     */
    fun startFileTransfer(rows: List<com.drivelift.app.data.TransferEntity>, unreachable: Int) {
        viewModelScope.launch {
            val added = if (rows.isEmpty()) 0 else graph.transfers.enqueueRows(rows)
            val skipped = rows.size - added + unreachable
            messages.emit(
                when {
                    added == 0 -> "Nothing was queued. These files are already in a transfer or Android could not find them."
                    skipped == 0 -> "$added ${if (added == 1) "file" else "files"} queued for Drive"
                    else -> "$added queued. $skipped were already in a transfer or Android could not find them"
                },
            )
            if (added > 0) tab.value = TAB_TRANSFERS
        }
    }

    /**
     * Which of [uris] a transfer still needs (waiting, uploading or not yet checked), by any of the
     * file's media store addresses. Those are left alone by the browser's trash, move and rename,
     * and not queued twice.
     */
    /**
     * Reserves files the browser is about to send to Android's trash, checked against transfers in
     * the same step as queuing takes (as the vault does), so a transfer queued while Android's
     * prompt is open cannot be undercut. Release the result with [endBrowserTrash].
     */
    suspend fun beginBrowserTrash(uris: List<android.net.Uri>): List<android.net.Uri> =
        graph.phoneFileFence.beginCheckedTrash(uris.map { it.toString() }) { asked ->
            filesHeldByTransfers(asked.map(android.net.Uri::parse)).map { it.toString() }.toSet()
        }.map(android.net.Uri::parse)

    fun endBrowserTrash(uris: List<android.net.Uri>) = graph.phoneFileFence.endTrash(uris.map { it.toString() })

    suspend fun filesHeldByTransfers(uris: List<android.net.Uri>): Set<android.net.Uri> {
        val byAddress = uris.flatMap { uri -> com.drivelift.app.data.LocalFileActions.sameFileAddresses(uri).map { it to uri } }
        if (byAddress.isEmpty()) return emptySet()
        val rows = byAddress.map { it.first }.chunked(400).flatMap { graph.db.transfers().byMediaUris(it) }
        val held = rows.filter { it.status in com.drivelift.app.data.TRANSFER_HOLDS_FILE }.map { it.mediaUri }.toSet()
        return byAddress.filter { it.first in held }.map { it.second }.toSet()
    }

    fun pin(preset: PresetEntity) {
        viewModelScope.launch { graph.db.presets().upsert(preset) }
    }

    fun unpin(folderId: String) {
        viewModelScope.launch { graph.db.presets().delete(folderId) }
    }

    fun pause() = graph.transfers.pause()
    fun resume() = graph.transfers.resume()

    fun setWifiOnly(value: Boolean) {
        prefs.setWifiOnly(value)
        graph.transfers.applyNetworkRule()
    }

    fun cancel(id: Long) {
        viewModelScope.launch { graph.transfers.cancel(id) }
    }

    fun cancelAllPending() {
        viewModelScope.launch { graph.transfers.cancelAllPending() }
    }

    fun retryFailed() {
        viewModelScope.launch { graph.transfers.retryFailed() }
    }

    fun clearFinished() {
        viewModelScope.launch { graph.transfers.clearFinished() }
    }

    suspend fun verifiedForRemoval(limit: Int): List<String> = prepareRemoval(limit).uris

    /**
     * Opens a removal request: verified files checked again just now (issue #2). Says in a message
     * why any verified file was held back, unless [quiet] (a repeat of a pass that already said so).
     */
    suspend fun prepareRemoval(limit: Int, quiet: Boolean = false): com.drivelift.app.transfer.TransferRepository.RemovalBatch {
        val batch = graph.transfers.prepareRemoval(limit)
        if (!quiet) batch.note?.let { messages.tryEmit(it) }
        return batch
    }

    /** Checks the files of an open request again right before Android is asked (issue #2). */
    suspend fun recheckBeforeRemoval(uris: List<String>): List<String> {
        val batch = graph.transfers.recheckBeforeRemoval(uris)
        batch.note?.let { messages.tryEmit(it) }
        return batch.uris
    }

    /**
     * The removal request [id] was answered, cancelled or not shown: releases only its own
     * reservations (issue #36). Null ends every open request.
     */
    fun removalFinished(id: Long? = null) {
        // Not the view model's scope: a release asked for as the screen closes must still happen.
        RELEASE_SCOPE.launch { graph.transfers.removalFinished(id) }
    }

    /**
     * The exact files in [uris] that are still VERIFIED, with name and size, looked up by their
     * own addresses. The text-only confirmation shows these and removes only these, so what the
     * user confirms is always exactly what is deleted.
     */
    suspend fun describeForRemoval(uris: List<String>): List<RemovalItem> {
        val rows = uris.chunked(400).flatMap { graph.db.transfers().byMediaUris(it) }
            .filter { it.status == com.drivelift.app.data.TransferStatus.VERIFIED.name }
            .associateBy { it.mediaUri }
        return uris.mapNotNull { uri -> rows[uri]?.let { RemovalItem(it.name, it.size, uri) } }
    }

    /** Whether removal can use DriveLift's text-only confirmation instead of Android's preview. */
    fun textOnlyRemoval(): Boolean = graph.canManageMedia(getApplication())

    /**
     * Android said the removal went through. Only files MediaStore confirms are gone are closed out
     * as removed (issue #36), and [onConfirmed] gets exactly those, for an honest count.
     */
    fun confirmRemoved(uris: List<String>, onConfirmed: (List<String>) -> Unit = {}) {
        viewModelScope.launch {
            val gone = graph.transfers.confirmGone(uris)
            graph.media.refresh()
            if (gone.isNotEmpty()) messages.emit("${gone.size} files removed from this phone")
            if (gone.size < uris.size) {
                messages.emit("${uris.size - gone.size} files are still on this phone and stay listed as verified")
            }
            onConfirmed(gone)
        }
    }

    /**
     * Works out a user-directed phone delete for the selected items (issue #36): which go to the
     * trash and which a transfer still depends on. Nothing is changed.
     */
    suspend fun planPhoneDelete(ids: List<Long>): com.drivelift.app.data.PhoneDeletePlan {
        // A request restored after the process was recreated can arrive before the listing has
        // loaded; resolve the ids only against a loaded listing.
        // (Without media permission the listing never loads, so there is nothing to wait for.)
        if (!mediaLoaded.value && MediaAccess.hasPermission(getApplication())) mediaLoaded.first { it }
        val byId = media.value.associateBy { it.id }
        val selected = ids.mapNotNull(byId::get)
        val rows = selected.map { it.uri.toString() }.chunked(400).flatMap { graph.db.transfers().byMediaUris(it) }
        return com.drivelift.app.data.planPhoneDelete(selected, rows)
    }

    /**
     * A phone trash request (issue #36). [ids] is what the user confirmed; [submitted] is the
     * exact list of URIs handed to Android once its dialog is started (files that left the folder
     * in between are not sent and are counted in [notSent]). Kept here, outside the lock-gated
     * screen, so a rotation or the app locking cannot lose it; PhoneTrashHost also keeps a saved
     * copy of [submitted] for process recreation.
     */
    data class PendingTrash(
        val ids: List<Long>,
        val launched: Boolean = false,
        val submitted: List<String> = emptyList(),
        val notSent: Int = 0,
        /** A duplicate cleanup's reservation (issue #42), released once Android has answered. */
        val cleanup: com.drivelift.app.transfer.PhoneFileFence.Reservation? = null,
        /**
         * The file browser's batch: addresses already checked against transfers and reserved
         * ([requestBrowserTrash]), sent as they are rather than looked up by [ids].
         */
        val reservedUris: List<String>? = null,
    )

    val pendingTrash = MutableStateFlow<PendingTrash?>(null)

    /** Counts trash requests Android has answered, so the file browser reloads after each. */
    val trashAnswers = MutableStateFlow(0)

    /**
     * The file browser's trash (images, videos and audio): checked against transfers and reserved
     * in one step, then shown by PhoneTrashHost like the Phone screen's, so the reservation is
     * released on Android's answer even after a rotation or the app locking. Returns whether the
     * request was taken.
     */
    suspend fun requestBrowserTrash(uris: List<android.net.Uri>): Boolean {
        if (uris.isEmpty()) return false
        if (pendingTrash.value != null) {
            messages.tryEmit("Another trash request is still open. Nothing was sent; try again once it is answered.")
            return false
        }
        val reserved = beginBrowserTrash(uris)
        if (reserved.isEmpty()) {
            messages.tryEmit("Nothing went to the trash: a transfer needs these files now.")
            return false
        }
        if (pendingTrash.value != null) {
            endBrowserTrash(reserved)
            messages.tryEmit("Another trash request is still open. Nothing was sent; try again once it is answered.")
            return false
        }
        pendingTrash.value = PendingTrash(ids = emptyList(), notSent = uris.size - reserved.size, reservedUris = reserved.map { it.toString() })
        return true
    }

    /**
     * Asks for exactly [ids] to be moved to the phone's trash; PhoneTrashHost shows Android's
     * dialog. One request at a time: while another is pending (or its dialog is open) nothing is
     * replaced, this one is refused and its [cleanup] reservation released, so each answer
     * applies to its own batch and each reservation lasts until its own answer. Returns whether
     * the request was taken.
     */
    fun requestPhoneTrash(ids: List<Long>, cleanup: com.drivelift.app.transfer.PhoneFileFence.Reservation? = null): Boolean {
        if (ids.isEmpty() || pendingTrash.value != null) {
            cleanup?.let(graph.phoneFileFence::endCleanup)
            if (ids.isNotEmpty()) {
                messages.tryEmit("Another trash request is still open. Nothing was sent; try again once it is answered.")
            }
            return false
        }
        pendingTrash.value = PendingTrash(ids, cleanup = cleanup)
        return true
    }

    /**
     * Records the exact URIs sent to Android for the pending batch, marks it started (so it is
     * never shown twice) and builds Android's request. Returns null when nothing is left to send.
     */
    fun startPendingTrash(): android.app.PendingIntent? {
        val pending = pendingTrash.value?.takeIf { !it.launched } ?: return null
        pending.reservedUris?.let { reserved ->
            // The browser's batch is already checked and reserved.
            pendingTrash.value = pending.copy(launched = true, submitted = reserved)
            return graph.trashRequest(getApplication<android.app.Application>().contentResolver, reserved.map(android.net.Uri::parse))
        }
        val byId = media.value.associateBy { it.id }
        // Reserved until Android answers: no transfer can be queued for these meanwhile, and a
        // copy a duplicate cleanup keeps is never sent ([com.drivelift.app.transfer.PhoneFileFence]).
        val allowed = graph.phoneFileFence.beginTrash(pending.ids.mapNotNull { byId[it]?.uri?.toString() }).toSet()
        val uris = pending.ids.mapNotNull { byId[it]?.uri }.filter { it.toString() in allowed }
        if (uris.isEmpty()) {
            pendingTrash.value = null
            pending.cleanup?.let(graph.phoneFileFence::endCleanup)
            messages.tryEmit("These files are no longer in the folder. Nothing was sent to the trash.")
            return null
        }
        pendingTrash.value = pending.copy(
            launched = true,
            submitted = uris.map { it.toString() },
            notSent = pending.ids.size - uris.size,
        )
        return graph.trashRequest(getApplication<android.app.Application>().contentResolver, uris)
    }

    /**
     * Android answered (or could not show its dialog). The result applies only to the submitted
     * URIs. [savedSubmitted] is PhoneTrashHost's saved copy, used when the process was recreated
     * while Android's dialog was open and this view model starts without the batch.
     */
    fun pendingTrashFinished(confirmed: Boolean, failure: String? = null, savedSubmitted: List<String>? = null) {
        val pending = pendingTrash.value
        val submitted = pending?.submitted?.takeIf { it.isNotEmpty() } ?: savedSubmitted
        pendingTrash.value = null
        trashAnswers.value += 1
        submitted?.let(graph.phoneFileFence::endTrash)
        pending?.cleanup?.let(graph.phoneFileFence::endCleanup)
        if (failure != null) {
            messages.tryEmit("Android could not open the trash request: $failure")
            return
        }
        if (submitted.isNullOrEmpty()) return
        finishPhoneTrash(submitted, pending?.notSent ?: 0, confirmed)
    }

    /** The user cancelled DriveLift's own confirmation: nothing was sent. */
    fun cancelPhoneDelete() {
        messages.tryEmit("Nothing was moved to the trash.")
    }

    /**
     * After Android finished the trash request: reads each submitted file's trash state back from
     * MediaStore and reports confirmed, still present and unchecked files separately. Nothing is
     * inferred from the file having left the listing.
     */
    private fun finishPhoneTrash(submitted: List<String>, notSent: Int, confirmed: Boolean) {
        viewModelScope.launch {
            if (!confirmed) {
                messages.emit("Nothing was moved to the trash.")
                return@launch
            }
            val resolver = getApplication<android.app.Application>().contentResolver
            val states = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                submitted.map { graph.trashState(resolver, android.net.Uri.parse(it)) }
            }
            lastTrashOutcome = com.drivelift.app.data.trashOutcome(states, notSent)
            graph.media.refresh()
            clearSelection()
            messages.emit(lastTrashOutcome!!.message())
        }
    }

    /** The last reported trash result; read by tests. */
    @Volatile
    var lastTrashOutcome: com.drivelift.app.data.TrashOutcome? = null
        private set

    // ------------------------------------------------------------------ Storage insights (issue #42)

    /** When the phone listing the Storage screen measures was last loaded. Null until it loads. */
    val mediaListedAt: StateFlow<Long?> = kotlinx.coroutines.flow.combine(media, mediaLoaded) { _, loaded ->
        if (loaded) graph.clock() else null
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val quotaRefreshing = MutableStateFlow(false)

    /** Reads the connected account's quota. Replaced in screenshot tests, which have no Drive. */
    var quotaSource: suspend () -> DriveAbout = { drive.about() }

    /** Reads the Drive quota again for the connected account; keeps the last figure on failure. */
    fun refreshQuota() {
        if (driveConn.value != DriveConn.CONNECTED || quotaRefreshing.value) return
        quotaRefreshing.value = true
        viewModelScope.launch {
            try {
                val about = quotaSource()
                // Shown only if it is still the account the app is pinned to.
                if (about.email.equals(prefs.accountEmail, ignoreCase = true)) {
                    account.value = about
                    graph.driveSpace.keep(about)
                    accountReadAt.value = graph.clock()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                messages.emit("Couldn't read the Drive quota: ${com.drivelift.app.transfer.describeError(e)}")
            } finally {
                quotaRefreshing.value = false
            }
        }
    }

    // ------------------------------------------------------------------ Drive folder details (issue #42)

    /**
     * Counting the files in My Drive folders. Bound to the account it started for: a result of
     * another account is never shown. [Done] may be incomplete; its [Done.stop] says why.
     */
    sealed interface DriveFolderScan {
        data object Idle : DriveFolderScan

        /** Counting. [previous] is the earlier count, still shown while this one runs. */
        data class Running(
            val account: String,
            val items: Int,
            val pages: Int,
            val stopping: Boolean = false,
            val previous: Done? = null,
        ) : DriveFolderScan

        data class Done(
            val account: String,
            val tree: com.drivelift.app.data.DriveFolderTree,
            val items: Int,
            val at: Long,
            /** Null when every page was read; otherwise why the count stopped early. */
            val stop: com.drivelift.app.data.ScanStop?,
            /** Set when a later count did not finish and these earlier figures were kept instead. */
            val refreshMiss: RefreshMiss? = null,
        ) : DriveFolderScan {
            val complete: Boolean get() = stop == null
        }

        /** Why a recount did not replace the figures shown: how it stopped, after how many items. */
        data class RefreshMiss(val stop: com.drivelift.app.data.ScanStop, val items: Int)

        /** Nothing could be counted. */
        data class Failed(val account: String, val message: String, val needsSignIn: Boolean) : DriveFolderScan
    }

    val driveFolderScan = MutableStateFlow<DriveFolderScan>(DriveFolderScan.Idle)

    /** The Drive folder whose subfolders the Storage screen lists; null for My Drive itself. */
    val driveFolderOpen = MutableStateFlow<String?>(null)

    /** How many folders of [driveFolderOpen] are listed; "Show more folders" raises it. */
    val driveFoldersShown = MutableStateFlow(DRIVE_FOLDERS_FIRST)

    /** Waits before a retry of a failed page. Zero in tests. */
    var driveScanRetryDelayMs = 2_000L

    private var driveScanJob: kotlinx.coroutines.Job? = null
    private var driveScanRun = 0
    private val driveScanLock = Any()

    private fun publishDriveScan(run: Int, state: DriveFolderScan) {
        synchronized(driveScanLock) { if (run == driveScanRun) driveFolderScan.value = state }
    }

    /** The account whose count is saved on the phone, as far as this view model knows. */
    @Volatile
    private var savedDriveAccount: String? = null

    @Volatile
    private var savedDriveLoaded = false

    /** Storage is open and its saved figures may need a refresh once Drive is connected. */
    private var driveRefreshWanted = false

    /** True once a background refresh has started in this launch. */
    private var driveRefreshedThisLaunch = false

    @Volatile
    private var driveStopRequested = false

    init {
        // A count belongs to one account: when the saved pin moves to another, it is stopped and
        // dropped, so no figure of the old account is shown under the new one.
        viewModelScope.launch {
            prefs.accountEmailFlow.collect { pin ->
                val owner = when (val s = driveFolderScan.value) {
                    DriveFolderScan.Idle -> null
                    is DriveFolderScan.Running -> s.account
                    is DriveFolderScan.Done -> s.account
                    is DriveFolderScan.Failed -> s.account
                }
                if (owner != null && !owner.equals(pin, ignoreCase = true)) resetDriveFolderScan()
                // The saved count goes with it: it is never shown for, or kept under, another account.
                val saved = savedDriveAccount
                if (saved != null && !saved.equals(pin, ignoreCase = true)) {
                    savedDriveAccount = null
                    viewModelScope.launch(Dispatchers.IO) { graph.driveFolderStore.clear() }
                }
            }
        }
        // The last count saved on the phone is shown at once, before Drive has even connected.
        viewModelScope.launch {
            val saved = kotlinx.coroutines.withContext(Dispatchers.IO) { graph.driveFolderStore.load() }
            val pin = prefs.accountEmail
            if (saved != null && pin != null && saved.account.equals(pin, ignoreCase = true)) {
                savedDriveAccount = saved.account
                synchronized(driveScanLock) {
                    if (driveFolderScan.value == DriveFolderScan.Idle) {
                        driveFolderScan.value = DriveFolderScan.Done(saved.account, saved.tree, saved.items, saved.at, saved.stop)
                    }
                }
            } else if (saved != null) {
                kotlinx.coroutines.withContext(Dispatchers.IO) { graph.driveFolderStore.clear() }
            }
            savedDriveLoaded = true
            maybeRefreshDriveFolders()
        }
        // A count that failed (for example on a sign-in error) is cleared once Drive connects
        // again, so Count Drive folders is offered instead of a stale Reconnect.
        viewModelScope.launch {
            driveConn.collect { conn ->
                if (conn == DriveConn.CONNECTED && driveFolderScan.value is DriveFolderScan.Failed) {
                    synchronized(driveScanLock) {
                        if (driveFolderScan.value is DriveFolderScan.Failed) driveFolderScan.value = DriveFolderScan.Idle
                    }
                }
                if (conn == DriveConn.CONNECTED) maybeRefreshDriveFolders()
            }
        }
    }

    /**
     * Storage opened: the saved count is refreshed in the background, its figures staying on
     * screen meanwhile. Once per launch, then again only when the shown count is older than
     * [DRIVE_REFRESH_AFTER_MS], so going in and out of Storage does not read the whole Drive each
     * time. Without a saved count nothing starts: the first count is the user's choice.
     */
    fun storageOpened() {
        driveRefreshWanted = true
        maybeRefreshDriveFolders()
    }

    /** Storage closed: a refresh that was waiting for Drive to connect is no longer wanted. */
    fun storageClosed() {
        driveRefreshWanted = false
    }

    /** The app's clock, fixed in tests. */
    fun now(): Long = graph.clock()

    private fun maybeRefreshDriveFolders() {
        if (!driveRefreshWanted || !savedDriveLoaded || driveConn.value != DriveConn.CONNECTED) return
        val shown = driveFolderScan.value
        if (shown !is DriveFolderScan.Done) {
            // Nothing to refresh (never counted), or a count is already running.
            driveRefreshWanted = false
            return
        }
        driveRefreshWanted = false
        if (!shown.account.equals(prefs.accountEmail, ignoreCase = true)) return
        if (driveRefreshedThisLaunch && graph.clock() - shown.at < DRIVE_REFRESH_AFTER_MS) return
        driveRefreshedThisLaunch = true
        startDriveFolderScan()
    }

    private fun resetDriveFolderScan() {
        driveScanJob?.cancel()
        driveScanJob = null
        synchronized(driveScanLock) {
            driveScanRun++
            driveFolderScan.value = DriveFolderScan.Idle
        }
        driveFolderOpen.value = null
        driveFoldersShown.value = DRIVE_FOLDERS_FIRST
    }

    /**
     * Reads every item of the connected account page by page and counts My Drive folders. Runs in
     * the view model, so leaving the screen does not stop it; [stopDriveFolderScan] does. Read
     * only: nothing on Drive is changed. A failed page is retried twice, then the count ends as
     * incomplete with what was read.
     */
    fun startDriveFolderScan() {
        if (driveFolderScan.value is DriveFolderScan.Running) return
        val account = prefs.accountEmail?.takeIf { it.isNotBlank() }
        if (driveConn.value != DriveConn.CONNECTED || account == null) return
        val stillPinned = { account.equals(prefs.accountEmail, ignoreCase = true) }
        val previous = (driveFolderScan.value as? DriveFolderScan.Done)
            ?.takeIf { it.account.equals(account, ignoreCase = true) }
            ?.copy(refreshMiss = null)
        val run = synchronized(driveScanLock) {
            driveScanRun++
            driveStopRequested = false
            driveFolderScan.value = DriveFolderScan.Running(account, 0, 0, previous = previous)
            driveScanRun
        }
        // With earlier figures on screen, the open folder stays open while they are refreshed.
        if (previous == null) {
            driveFolderOpen.value = null
            driveFoldersShown.value = DRIVE_FOLDERS_FIRST
        }
        val stopRequested = { driveStopRequested }
        driveScanJob = viewModelScope.launch {
            val source = driveFolders
            val rootId = try {
                withDriveRetries(stopRequested) { source.myDriveRootId() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val stop = if (stopRequested()) com.drivelift.app.data.ScanStop.ByUser else describeDriveScanError(e)
                finishDriveScan(run, account, null, com.drivelift.app.data.DriveScan(emptyList(), 0, stop), previous)
                return@launch
            }
            val scan = com.drivelift.app.data.scanDriveEntries(
                fetch = { token -> withDriveRetries(stopRequested) { source.listEntriesPage(token) } },
                accountStillPinned = stillPinned,
                describe = ::describeDriveScanError,
                stopRequested = stopRequested,
                onPage = { items, pages ->
                    publishDriveScan(
                        run,
                        DriveFolderScan.Running(account, items, pages, stopping = stopRequested(), previous = previous),
                    )
                },
            )
            finishDriveScan(run, account, rootId, scan, previous)
        }
    }

    /**
     * Ends a count. With no earlier figures it shows what was read, as before. With earlier
     * figures on screen ([previous]), a recount replaces them only when it is complete, or when the
     * earlier count was incomplete too; otherwise they stay, with a note on why the recount did not
     * finish. A count that replaces the figures is saved on the phone for the next launch.
     */
    private suspend fun finishDriveScan(
        run: Int,
        account: String,
        rootId: String?,
        scan: com.drivelift.app.data.DriveScan,
        previous: DriveFolderScan.Done?,
    ) {
        val stop = scan.stop
        if (stop == com.drivelift.app.data.ScanStop.AccountChanged) {
            publishDriveScan(run, DriveFolderScan.Idle)
            return
        }
        if (scan.entries.isEmpty() && stop != null) {
            when {
                previous != null ->
                    publishDriveScan(run, previous.copy(refreshMiss = DriveFolderScan.RefreshMiss(stop, 0)))
                stop == com.drivelift.app.data.ScanStop.ByUser -> {
                    publishDriveScan(run, DriveFolderScan.Idle)
                    messages.tryEmit("Drive folder count stopped before anything was read. Nothing was changed.")
                }
                stop is com.drivelift.app.data.ScanStop.Error ->
                    publishDriveScan(run, DriveFolderScan.Failed(account, stop.message, stop.needsSignIn))
                else -> publishDriveScan(run, DriveFolderScan.Idle)
            }
            return
        }
        if (stop != null && previous != null && previous.complete) {
            publishDriveScan(run, previous.copy(refreshMiss = DriveFolderScan.RefreshMiss(stop, scan.entries.size)))
            return
        }
        val tree = kotlinx.coroutines.withContext(Dispatchers.Default) {
            com.drivelift.app.data.driveFolderTotals(rootId!!, MY_DRIVE, scan.entries)
        }
        val done = DriveFolderScan.Done(account, tree, scan.entries.size, graph.clock(), stop)
        publishDriveScan(run, done)
        saveDriveCount(run, done)
    }

    /**
     * Keeps [done] on the phone for the next launch. Skipped when a newer count has started or
     * the account changed meanwhile, so a late write never brings back another account's figures.
     */
    private suspend fun saveDriveCount(run: Int, done: DriveFolderScan.Done) {
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            synchronized(driveScanLock) {
                if (run != driveScanRun || !done.account.equals(prefs.accountEmail, ignoreCase = true)) return@withContext
                savedDriveAccount = done.account
            }
            try {
                graph.driveFolderStore.save(
                    com.drivelift.app.data.SavedDriveCount(done.account, done.tree, done.items, done.at, done.stop),
                )
            } catch (e: Exception) {
                // Not saved: this launch still shows the figures; the next one starts without them.
                graph.driveFolderStore.clear()
            }
            // The account changed while writing: the account collector may have cleared before
            // the write landed, so clear again.
            if (!done.account.equals(prefs.accountEmail, ignoreCase = true)) graph.driveFolderStore.clear()
        }
    }

    /**
     * Asks a running count to stop after the page it is reading. What was read so far is kept and
     * shown as incomplete.
     */
    fun stopDriveFolderScan() {
        val running = driveFolderScan.value as? DriveFolderScan.Running ?: return
        if (running.stopping) return
        driveStopRequested = true
        synchronized(driveScanLock) {
            if (driveFolderScan.value === running) driveFolderScan.value = running.copy(stopping = true)
        }
    }

    fun openDriveFolder(folderId: String?) {
        driveFolderOpen.value = folderId
        driveFoldersShown.value = DRIVE_FOLDERS_FIRST
    }

    fun showMoreDriveFolders() {
        driveFoldersShown.value += DRIVE_FOLDERS_MORE
    }

    /** Runs [block], retrying twice after a connection or temporary Drive error. */
    private suspend fun <T> withDriveRetries(stopRequested: () -> Boolean, block: suspend () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (stopRequested()) throw e
                val temporary = e is com.drivelift.app.drive.DriveHttpException && (e.code == 429 || e.code >= 500) ||
                    (e is java.io.IOException && e !is com.drivelift.app.drive.DriveHttpException &&
                        e !is com.drivelift.app.drive.AccountChangedException)
                if (!temporary || attempt >= DRIVE_SCAN_RETRIES) throw e
                attempt++
                kotlinx.coroutines.delay(driveScanRetryDelayMs * attempt)
            }
        }
    }

    private fun describeDriveScanError(e: Exception): com.drivelift.app.data.ScanStop.Error = when (e) {
        is com.drivelift.app.drive.AuthRequiredException ->
            com.drivelift.app.data.ScanStop.Error("Google Drive needs you to sign in again.", needsSignIn = true)
        is com.drivelift.app.drive.DriveHttpException -> com.drivelift.app.data.ScanStop.Error(
            when {
                e.code == 429 || e.reason?.contains("RateLimit", ignoreCase = true) == true ->
                    "Drive asked to slow down. Try again in a few minutes."
                e.code >= 500 -> "Drive is temporarily unavailable. Try again later."
                e.code == 401 || e.code == 403 -> "Drive refused the request (error ${e.code}). Reconnect and try again."
                else -> "Drive error ${e.code}: ${e.message}"
            },
            needsSignIn = e.code == 401,
        )
        is java.io.IOException -> com.drivelift.app.data.ScanStop.Error(
            "Connection problem: ${e.message ?: "network unavailable"}. Check the connection and try again.",
            needsSignIn = false,
        )
        else -> com.drivelift.app.data.ScanStop.Error(e.message ?: e.javaClass.simpleName, needsSignIn = false)
    }

    /** The duplicate check: not started, reading files, or finished with its result. */
    sealed interface DuplicateScan {
        data object Idle : DuplicateScan
        data class Running(val filesDone: Int, val filesTotal: Int, val bytesDone: Long, val bytesTotal: Long) : DuplicateScan
        data class Done(val result: com.drivelift.app.data.DuplicateResult, val at: Long, val candidates: Int) : DuplicateScan
    }

    val duplicateScan = MutableStateFlow<DuplicateScan>(DuplicateScan.Idle)
    private var duplicateJob: kotlinx.coroutines.Job? = null

    /**
     * Which scan may publish its state. Stop and every new start move it on, so a read that
     * returns after Stop (it can be blocked inside the file read) cannot bring Reading back.
     */
    private var duplicateScanRun = 0
    private val duplicateScanLock = Any()

    private fun publishScan(run: Int, state: DuplicateScan) {
        synchronized(duplicateScanLock) { if (run == duplicateScanRun) duplicateScan.value = state }
    }

    /** The checked groups, minus files that have since left the listing or changed size. */
    val duplicateGroups: StateFlow<List<com.drivelift.app.data.DuplicateGroup>> =
        kotlinx.coroutines.flow.combine(duplicateScan, media) { scan, items ->
            if (scan is DuplicateScan.Done) com.drivelift.app.data.pruneGroups(scan.result.groups, items) else emptyList()
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Files the user picked for cleanup inside the duplicate groups. Nothing is picked by default. */
    val duplicateSelection = MutableStateFlow<Set<Long>>(emptySet())

    init {
        // A duplicate selection only ever names files still in a group.
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(duplicateSelection, duplicateGroups) { selected, groups ->
                val present = groups.flatMap { g -> g.items.map { it.id } }.toHashSet()
                selected.filterTo(HashSet()) { it in present }.takeIf { it.size != selected.size }
            }.collect { pruned -> if (pruned != null) duplicateSelection.value = pruned }
        }
    }

    /**
     * Reads the SHA-256 of a file's original bytes, or null when it cannot be read. Cancellation
     * is passed on, never turned into "unreadable".
     */
    private suspend fun digestOf(item: com.drivelift.app.data.MediaItem, onRead: (Int) -> Unit = {}): String? =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            try {
                com.drivelift.app.data.sha256Of(graph.openOriginalStream(getApplication(), item.uri), onRead)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }

    /**
     * Groups the listed files by size, then reads every file that shares its size with another and
     * compares SHA-256 checksums. Runs in the view model, so leaving the screen or rotating does not
     * stop it; [cancelDuplicateScan] does. Nothing on the phone is changed.
     */
    fun startDuplicateScan() {
        if (duplicateScan.value is DuplicateScan.Running) return
        duplicateSelection.value = emptySet()
        val candidates = com.drivelift.app.data.sizeCandidates(media.value)
        val files = candidates.sumOf { it.size }
        val bytes = candidates.sumOf { group -> group.sumOf { it.size } }
        val run = synchronized(duplicateScanLock) {
            duplicateScanRun++
            duplicateScan.value = DuplicateScan.Running(0, files, 0, bytes)
            duplicateScanRun
        }
        duplicateJob = viewModelScope.launch {
            var filesDone = 0
            var bytesDone = 0L
            val result = com.drivelift.app.data.findDuplicates(candidates) { item ->
                digestOf(item) { read ->
                    bytesDone += read
                    publishScan(run, DuplicateScan.Running(filesDone, files, bytesDone, bytes))
                }.also {
                    filesDone++
                    publishScan(run, DuplicateScan.Running(filesDone, files, bytesDone, bytes))
                }
            }
            publishScan(run, DuplicateScan.Done(result, graph.clock(), files))
        }
    }

    fun cancelDuplicateScan() {
        val job = duplicateJob ?: return
        if (duplicateScan.value !is DuplicateScan.Running) return
        job.cancel()
        duplicateJob = null
        synchronized(duplicateScanLock) {
            duplicateScanRun++
            duplicateScan.value = DuplicateScan.Idle
        }
        messages.tryEmit("Duplicate check stopped. Nothing was changed.")
    }

    /** Selects or clears one file, never the last unselected copy of its group. */
    fun toggleDuplicate(id: Long) {
        val current = duplicateSelection.value
        val group = duplicateGroups.value.firstOrNull { g -> g.items.any { it.id == id } } ?: return
        duplicateSelection.value = when {
            id in current -> current - id
            com.drivelift.app.data.canSelect(group, current, id) -> current + id
            else -> current
        }
    }

    /** A duplicate cleanup being prepared: files read again, then the plan to confirm. */
    sealed interface DuplicateCleanup {
        data object Checking : DuplicateCleanup
        data class Confirm(val plan: com.drivelift.app.data.DuplicateCleanupPlan) : DuplicateCleanup
    }

    val duplicateCleanup = MutableStateFlow<DuplicateCleanup?>(null)

    private suspend fun planCleanupFor(selected: Set<Long>): com.drivelift.app.data.DuplicateCleanupPlan {
        val groups = duplicateGroups.value
        val uris = groups.flatMap { it.items }.map { it.uri.toString() }
        val rows = uris.chunked(400).flatMap { graph.db.transfers().byMediaUris(it) }
        return com.drivelift.app.data.planDuplicateCleanup(groups, selected, media.value, rows) { digestOf(it) }
    }

    /** Reads the selected files and the copies that stay again, then offers the plan to confirm. */
    fun reviewDuplicateCleanup() {
        if (duplicateCleanup.value != null || duplicateSelection.value.isEmpty()) return
        duplicateCleanup.value = DuplicateCleanup.Checking
        viewModelScope.launch {
            duplicateCleanup.value = DuplicateCleanup.Confirm(planCleanupFor(duplicateSelection.value))
        }
    }

    fun cancelDuplicateCleanup() {
        duplicateCleanup.value = null
        messages.tryEmit("Nothing was moved to the trash.")
    }

    /**
     * The user confirmed. Every confirmed file and the copies that stay are read again. Then, in
     * one step under the [com.drivelift.app.transfer.PhoneFileFence] lock and right before Android
     * is asked, transfers and the phone listing are read again and the files to trash and the
     * copies that stay are reserved until Android has answered. A copy a transfer now holds is
     * left out; a group whose kept copy is gone, changed, or in an open removal request is
     * refused. Only files that pass go to the trash request (the released Phone trash flow, #36).
     */
    fun confirmDuplicateCleanup() {
        val shown = (duplicateCleanup.value as? DuplicateCleanup.Confirm)?.plan ?: return
        duplicateCleanup.value = DuplicateCleanup.Checking
        viewModelScope.launch {
            val confirmed = shown.eligible.mapTo(HashSet()) { it.id }
            val fresh = planCleanupFor(confirmed)
            val going = fresh.eligible.filter { it.id in confirmed }
            val fenceGroups = fresh.kept.mapNotNull { keeper ->
                val group = duplicateGroups.value.firstOrNull { g -> g.items.any { it.id == keeper.id } }
                    ?: return@mapNotNull null
                val trash = going.filter { f -> group.items.any { it.id == f.id } }.map { it.uri.toString() }
                com.drivelift.app.transfer.PhoneFileFence.Group(keeper.uri.toString(), trash, group.size)
            }
            val reservation = graph.phoneFileFence.beginCleanup(
                fenceGroups,
                held = { uris ->
                    uris.chunked(400).flatMap { graph.db.transfers().byMediaUris(it) }
                        .filter { it.status in com.drivelift.app.data.TRANSFER_HOLDS_FILE }
                        .mapTo(HashSet()) { it.mediaUri }
                },
                present = {
                    graph.media.refresh()
                    graph.media.items.value.associate { it.uri.toString() to it.size }
                },
            )
            val reserved = reservation.trash.toSet()
            val ids = going.filter { it.uri.toString() in reserved }.map { it.id }
            duplicateCleanup.value = null
            val dropped = confirmed.size - ids.size
            when {
                ids.isEmpty() -> messages.emit(
                    "Nothing was sent to the trash: the files or the copy that stays changed, or they became part of a transfer."
                )
                dropped > 0 -> messages.emit(
                    "$dropped left out because they or the copy that stays changed, or they became part of a transfer."
                )
            }
            lastCleanupSent = if (requestPhoneTrash(ids, reservation)) ids else emptyList()
        }
    }

    /** The ids the last confirmed duplicate cleanup handed to the trash request; read by tests. */
    @Volatile
    var lastCleanupSent: List<Long>? = null
        private set

    /** Transfer rows that could make [files] depend on a transfer: by Drive id, or active by name. */
    private suspend fun transferRowsFor(files: List<com.drivelift.app.drive.DriveFile>): List<com.drivelift.app.data.TransferEntity> {
        val dao = graph.db.transfers()
        return files.chunked(200).flatMap { batch ->
            dao.dependingOnDriveFiles(batch.map { it.id }, batch.map { it.name }.distinct())
        }
    }

    /**
     * Works out a user-directed Drive trash for [files] (issue #36). Nothing is changed. The plan
     * records the connected account; the batch runs for that account only.
     */
    suspend fun planDriveTrash(files: List<com.drivelift.app.drive.DriveFile>): com.drivelift.app.data.DriveTrashPlan =
        com.drivelift.app.data.planDriveTrash(files, transferRowsFor(files), prefs.accountEmail)

    /** A confirmed Drive trash batch: running, then its outcome until the screen applies it. */
    data class DriveTrashRun(val working: Boolean, val outcome: com.drivelift.app.data.DriveTrashOutcome? = null)

    val driveTrashRun = MutableStateFlow<DriveTrashRun?>(null)

    /**
     * Runs a confirmed Drive trash batch in the view model's scope, so a rotation or screen
     * change does not cancel it halfway. The screen observes [driveTrashRun] for the outcome.
     */
    fun startDriveTrash(plan: com.drivelift.app.data.DriveTrashPlan) {
        if (driveTrashRun.value?.working == true) return
        driveTrashRun.value = DriveTrashRun(working = true)
        viewModelScope.launch {
            val outcome = trashDriveFiles(plan.eligible, plan.account)
            // A trashed file can no longer be moved: it leaves the move pill too.
            driveMoveClip.value = driveMoveClip.value?.without(outcome.trashed.map { it.id }.toSet())
            driveTrashRun.value = DriveTrashRun(working = false, outcome = outcome)
            messages.emit(outcome.message())
        }
    }

    /** The screen applied the outcome (removed the files from its listing). */
    fun driveTrashApplied() {
        if (driveTrashRun.value?.working == false) driveTrashRun.value = null
    }

    /**
     * Moves exactly [files] to Google Drive's trash as [account], one call per file, and reports
     * each result. For each file, in this order:
     * 1. its copy is reserved in the [com.drivelift.app.transfer.DriveCopyFence], unless an open
     *    phone-removal request relies on it (then it is left alone);
     * 2. transfers are read again: a file a transfer now depends on is left alone;
     * 3. the connected account must still be [account], or this and the remaining files are not
     *    tried; Drive is asked with a token proven to belong to [account];
     * 4. a row verified meanwhile is sent back to be checked, and only then is the copy released.
     * While the copy is reserved no removal request can include a file that relies on it, and the
     * verifier cannot mark it VERIFIED. Stops at an authorization problem.
     */
    suspend fun trashDriveFiles(
        files: List<com.drivelift.app.drive.DriveFile>,
        account: String?,
    ): com.drivelift.app.data.DriveTrashOutcome {
        val trashed = mutableListOf<com.drivelift.app.drive.DriveFile>()
        val failed = mutableListOf<Pair<com.drivelift.app.drive.DriveFile, String>>()
        val skipped = mutableListOf<com.drivelift.app.drive.DriveFile>()
        val fence = graph.driveCopyFence
        fun stop(from: Int, reason: String) =
            com.drivelift.app.data.DriveTrashOutcome(trashed, failed, skipped, files.drop(from), reason)
        if (account.isNullOrBlank()) return stop(0, NOT_CONNECTED)
        for ((i, file) in files.withIndex()) {
            if (!account.equals(prefs.accountEmail, ignoreCase = true)) return stop(i, ACCOUNT_CHANGED)
            if (!fence.beginTrash(file.id)) {
                skipped += file
                continue
            }
            var trashedNow = false
            try {
                // Checked again right before the change: a transfer may have come to depend on this
                // file since the confirmation was shown (for example its upload id was just recorded).
                if (com.drivelift.app.data.transferHolds(file, transferRowsFor(listOf(file)))) {
                    skipped += file
                    continue
                }
                driveFolders.moveToTrash(file.id, account)
                trashedNow = true
                trashed += file
                // A check that read this copy just before it was trashed could have marked it
                // verified meanwhile; send any such row back so the verifier sees the trash.
                if (graph.db.transfers().recheckTrashedCopy(file.id) > 0) graph.transfers.kickVerify()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: com.drivelift.app.drive.AccountChangedException) {
                return stop(i, ACCOUNT_CHANGED)
            } catch (e: com.drivelift.app.drive.AuthRequiredException) {
                files.drop(i).forEach { failed += it to "Google Drive authorization expired. Reconnect and try again." }
                break
            } catch (e: Exception) {
                failed += file to com.drivelift.app.transfer.describeError(e)
            } finally {
                fence.endTrash(file.id, trashedNow)
            }
        }
        return com.drivelift.app.data.DriveTrashOutcome(trashed, failed, skipped)
    }

    /**
     * Works out a user-directed move of [files] from [fromFolderId] into [toFolderId] (issue #36).
     * Nothing is changed. The plan records the connected account; the batch runs for it only.
     */
    suspend fun planDriveMove(
        files: List<com.drivelift.app.drive.DriveFile>,
        fromFolderId: String,
        toFolderId: String,
        toLabel: String,
    ): com.drivelift.app.data.DriveMovePlan =
        com.drivelift.app.data.planDriveMove(files, transferRowsFor(files), fromFolderId, toFolderId, toLabel, prefs.accountEmail)

    /**
     * Drive files held in the move pill: chosen with Move in one folder, waiting for "Move here"
     * in another (two taps instead of a separate folder picker). Kept in the view model, so it
     * stays while the user browses, opens Favorites or switches tabs; nothing changes on Drive
     * until a move is started.
     */
    val driveMoveClip = MutableStateFlow<com.drivelift.app.data.DriveMoveClip?>(null)

    /** Puts [files] (folders are left out) from folder [fromFolderId] in the move pill. */
    /**
     * Puts the selected files in the move pill and names any folders left out. A selection with no
     * files keeps whatever already waits in the pill. True when the pill now holds the selection.
     */
    fun holdForMove(files: List<com.drivelift.app.drive.DriveFile>, fromFolderId: String, fromName: String): Boolean {
        com.drivelift.app.data.holdNotice(files)?.let { messages.tryEmit(it) }
        val clip = com.drivelift.app.data.holdForMove(files, fromFolderId, fromName, prefs.accountEmail) ?: return false
        driveMoveClip.value = clip
        return true
    }

    /** Empties the move pill. Nothing on Drive changes. */
    fun cancelMoveClip() {
        driveMoveClip.value = null
    }

    /** A confirmed Drive move batch: running, then its outcome until the screen applies it. */
    data class DriveMoveRun(val working: Boolean, val outcome: com.drivelift.app.data.DriveMoveOutcome? = null)

    val driveMoveRun = MutableStateFlow<DriveMoveRun?>(null)

    /** Runs a confirmed move in the view model's scope, so a rotation does not cancel it halfway. */
    fun startDriveMove(plan: com.drivelift.app.data.DriveMovePlan) {
        if (driveMoveRun.value?.working == true) return
        driveMoveRun.value = DriveMoveRun(working = true)
        viewModelScope.launch {
            val outcome = moveDriveFiles(plan)
            driveMoveClip.value = driveMoveClip.value?.afterMove(plan, outcome)
            driveMoveRun.value = DriveMoveRun(working = false, outcome = outcome)
            messages.emit(outcome.message())
        }
    }

    /** The screen applied the outcome (removed the moved files from the folder it shows). */
    fun driveMoveApplied() {
        if (driveMoveRun.value?.working == false) driveMoveRun.value = null
    }

    /**
     * Moves exactly the plan's files, one call per file, for the plan's account only, and reports
     * each result. Before each file the transfers are read again (a file a transfer now depends on
     * stays put) and the connected account must still be the plan's, or this and the remaining
     * files are not tried. A file no longer in the source folder is reported, not moved.
     */
    suspend fun moveDriveFiles(plan: com.drivelift.app.data.DriveMovePlan): com.drivelift.app.data.DriveMoveOutcome {
        val files = plan.eligible
        val account = plan.account
        val moved = mutableListOf<com.drivelift.app.drive.DriveFile>()
        val failed = mutableListOf<Pair<com.drivelift.app.drive.DriveFile, String>>()
        val skipped = mutableListOf<com.drivelift.app.drive.DriveFile>()
        fun stop(from: Int, reason: String) =
            com.drivelift.app.data.DriveMoveOutcome(
                plan.toName, moved, failed, skipped, files.drop(from), reason, plan.fromFolderId, plan.toFolderId,
            )
        if (account.isNullOrBlank()) return stop(0, NOT_CONNECTED)
        for ((i, file) in files.withIndex()) {
            if (!account.equals(prefs.accountEmail, ignoreCase = true)) return stop(i, ACCOUNT_CHANGED)
            if (com.drivelift.app.data.transferHolds(file, transferRowsFor(listOf(file)))) {
                skipped += file
                continue
            }
            try {
                driveFolders.moveFile(file.id, plan.fromFolderId, plan.toFolderId, account)
                moved += file
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: com.drivelift.app.drive.AccountChangedException) {
                return stop(i, ACCOUNT_CHANGED)
            } catch (e: com.drivelift.app.drive.AuthRequiredException) {
                files.drop(i).forEach { failed += it to "Google Drive authorization expired. Reconnect and try again." }
                break
            } catch (e: Exception) {
                failed += file to com.drivelift.app.transfer.describeError(e)
            }
        }
        return com.drivelift.app.data.DriveMoveOutcome(
            plan.toName, moved, failed, skipped, fromFolderId = plan.fromFolderId, toFolderId = plan.toFolderId,
        )
    }

    // ------------------------------------------------------------------ phone move (19 Nov 2026)

    /**
     * Phone files held in the move pill: chosen in one phone folder, waiting for "Move here" in
     * another. Holding them changes nothing; the move is planned and confirmed like a Drive move.
     */
    val phoneMoveClip = MutableStateFlow<com.drivelift.app.data.PhoneMoveClip?>(null)

    /** Puts the phone files [ids] of folder [bucketId] in the move pill, in listing order. */
    fun holdPhoneForMove(ids: Collection<Long>, bucketId: Long, folderName: String) {
        val chosen = ids.toSet()
        val items = media.value.filter { it.id in chosen && it.bucketId == bucketId }
        phoneMoveClip.value = com.drivelift.app.data.holdPhoneForMove(items, bucketId, folderName)
    }

    /** Empties the phone move pill. Nothing on the phone changes. */
    fun cancelPhoneMoveClip() {
        phoneMoveClip.value = null
    }

    /**
     * Works out moving the pill's files into phone folder [toBucketId]. The files are read from
     * the listing again (files gone since are dropped from the pill) and the names already in the
     * destination are gathered. Null when the pill is empty or the folder is no longer listed.
     */
    suspend fun planPhoneMove(toBucketId: Long): com.drivelift.app.data.PhoneMovePlan? {
        val clip = phoneMoveClip.value?.refreshed(media.value)
        phoneMoveClip.value = clip
        if (clip == null) return null
        val dest = media.value.firstOrNull { it.bucketId == toBucketId } ?: return null
        val listed = media.value.filter { it.bucketId == toBucketId && it.relativePath == dest.relativePath && it.volume == dest.volume }.map { it.name }
        val resolver = getApplication<android.app.Application>().contentResolver
        val others = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            graph.folderNames(resolver, dest.relativePath)
        }
        val rows = graph.db.transfers().byMediaUris(clip.items.map { it.uri.toString() })
        return com.drivelift.app.data.planPhoneMove(
            clip.items, rows, toBucketId, dest.relativePath, dest.bucketName, (listed + others).distinct(), dest.volume,
        )
    }

    /** A confirmed phone move: running, then its outcome until the screen has shown it. */
    data class PhoneMoveRun(val working: Boolean, val outcome: com.drivelift.app.data.PhoneMoveOutcome? = null)

    val phoneMoveRun = MutableStateFlow<PhoneMoveRun?>(null)

    /**
     * Files of a confirmed phone move that Android needs the user's write consent for (files
     * DriveLift does not own), with what was done before asking. Kept here, outside the lock-gated
     * screen, so the app locking while Android's dialog is open keeps it. PhoneMoveHost asks.
     */
    data class PendingPhoneMove(
        val plan: com.drivelift.app.data.PhoneMovePlan,
        val needConsent: List<com.drivelift.app.data.MediaItem>,
        val moved: List<com.drivelift.app.data.MediaItem>,
        val failed: List<Pair<com.drivelift.app.data.MediaItem, String>>,
        val skipped: List<com.drivelift.app.data.MediaItem>,
        val launched: Boolean = false,
    )

    val pendingPhoneMove = MutableStateFlow<PendingPhoneMove?>(null)

    /** The last phone move message; read by tests. */
    @Volatile
    var lastPhoneMove: String? = null
        private set

    private class PhoneMoveTally {
        val moved = mutableListOf<com.drivelift.app.data.MediaItem>()
        val failed = mutableListOf<Pair<com.drivelift.app.data.MediaItem, String>>()
        val skipped = mutableListOf<com.drivelift.app.data.MediaItem>()
        val needConsent = mutableListOf<com.drivelift.app.data.MediaItem>()
    }

    /**
     * Moves the current phone selection straight into a chosen phone folder (one tap from
     * [UnifiedMoveSheet]). Transfers, collisions, and cross-volume guards run before moving,
     * and every moved file is read back to confirm its new folder.
     */
    fun moveSelectionToPhoneFolder(toBucketId: Long?, toPath: String, toName: String, toVolume: String) {
        val chosen = selection.value
        val items = media.value.filter { it.id in chosen }
        if (items.isEmpty()) return
        selection.value = emptySet()
        viewModelScope.launch {
            val relPath = toPath.trim().trim('/') + "/"
            val bucket = toBucketId
                ?: media.value.firstOrNull { it.relativePath == relPath && it.volume == toVolume }?.bucketId
                ?: -1L
            val listed = media.value
                .filter { it.bucketId == bucket && it.relativePath == relPath && it.volume == toVolume }
                .map { it.name }
            val resolver = getApplication<android.app.Application>().contentResolver
            val others = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                graph.folderNames(resolver, relPath)
            }
            val rows = graph.db.transfers().byMediaUris(items.map { it.uri.toString() })
            val plan = com.drivelift.app.data.planPhoneMove(
                items, rows, bucket, relPath, toName, (listed + others).distinct(), toVolume,
            )
            if (plan.eligible.isNotEmpty()) {
                startPhoneMove(plan)
            } else {
                val msg = when {
                    plan.heldByTransfer.isNotEmpty() ->
                        "Left in place because a transfer still depends on them. Finish them in Transfers first."
                    plan.alreadyThere.isNotEmpty() ->
                        "Already in $toName."
                    plan.nameTaken.isNotEmpty() ->
                        "$toName already has a file with the same name."
                    plan.otherVolume.isNotEmpty() ->
                        "Android moves files only between folders on the same storage."
                    else ->
                        "Nothing was moved."
                }
                lastPhoneMove = msg
                messages.emit(msg)
            }
        }
    }

    /**
     * Moves exactly the plan's eligible files, one at a time. Before each file the transfers are
     * read again (a file a transfer now depends on stays where it is). After each move the folder
     * is read back: a file Android put anywhere else is reported, not counted as moved. Files
     * Android needs consent for are gathered and asked about once, together.
     */
    fun startPhoneMove(plan: com.drivelift.app.data.PhoneMovePlan) {
        if (phoneMoveRun.value?.working == true || pendingPhoneMove.value != null) return
        phoneMoveRun.value = PhoneMoveRun(working = true)
        viewModelScope.launch {
            val tally = PhoneMoveTally()
            applyPhoneMoves(plan, plan.eligible, tally, consentGiven = false)
            if (tally.needConsent.isNotEmpty()) {
                pendingPhoneMove.value = PendingPhoneMove(
                    plan, tally.needConsent.toList(), tally.moved.toList(), tally.failed.toList(), tally.skipped.toList(),
                )
            } else {
                finishPhoneMove(plan, tally)
            }
        }
    }

    private suspend fun applyPhoneMoves(
        plan: com.drivelift.app.data.PhoneMovePlan,
        files: List<com.drivelift.app.data.MediaItem>,
        tally: PhoneMoveTally,
        consentGiven: Boolean,
    ) {
        val resolver = getApplication<android.app.Application>().contentResolver
        for (item in files) {
            val rows = graph.db.transfers().byMediaUris(listOf(item.uri.toString()))
            if (rows.any { it.status in com.drivelift.app.data.TRANSFER_HOLDS_FILE }) {
                tally.skipped += item
                continue
            }
            val failure: Exception? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    graph.moveMedia(resolver, item.uri, plan.toRelativePath)
                    null
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e
                }
            }
            when {
                failure is SecurityException && !consentGiven -> tally.needConsent += item
                failure is SecurityException -> tally.failed += item to "Android did not allow DriveLift to move it"
                failure != null -> tally.failed += item to com.drivelift.app.transfer.describeError(failure)
                else -> {
                    val now = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        graph.mediaFolder(resolver, item.uri)
                    }
                    if (now == plan.toRelativePath) tally.moved += item
                    else tally.failed += item to (now?.let { "Android kept it in $it" } ?: "Android did not confirm where it is now")
                }
            }
        }
    }

    private suspend fun finishPhoneMove(plan: com.drivelift.app.data.PhoneMovePlan, tally: PhoneMoveTally) {
        val outcome = com.drivelift.app.data.PhoneMoveOutcome(plan.toName, tally.moved, tally.failed, tally.skipped)
        phoneMoveClip.value = phoneMoveClip.value?.afterMove(plan, outcome)
        if (outcome.moved.isNotEmpty()) graph.media.refresh()
        lastPhoneMove = outcome.message()
        phoneMoveRun.value = PhoneMoveRun(working = false, outcome = outcome)
        messages.emit(outcome.message())
    }

    /** The screen has shown the outcome. */
    fun phoneMoveApplied() {
        if (phoneMoveRun.value?.working == false) phoneMoveRun.value = null
    }

    /** Marks the pending move as shown to Android (never twice) and builds Android's request. */
    fun startPendingPhoneMove(): android.app.PendingIntent? {
        val pending = pendingPhoneMove.value?.takeIf { !it.launched } ?: return null
        pendingPhoneMove.value = pending.copy(launched = true)
        val resolver = getApplication<android.app.Application>().contentResolver
        return graph.writeRequest(resolver, pending.needConsent.map { it.uri })
    }

    /**
     * Android answered its write-consent dialog (or could not show it). Only on consent are the
     * remaining files moved; on refusal they stay where they are and are reported.
     */
    fun pendingPhoneMoveFinished(confirmed: Boolean, failure: String? = null) {
        val pending = pendingPhoneMove.value ?: return
        pendingPhoneMove.value = null
        viewModelScope.launch {
            val tally = PhoneMoveTally().apply {
                moved += pending.moved
                failed += pending.failed
                skipped += pending.skipped
            }
            when {
                failure != null -> pending.needConsent.forEach { tally.failed += it to "Android could not open the move request: $failure" }
                !confirmed -> pending.needConsent.forEach { tally.failed += it to "You did not allow the move" }
                else -> applyPhoneMoves(pending.plan, pending.needConsent, tally, consentGiven = true)
            }
            finishPhoneMove(pending.plan, tally)
        }
    }

    // ------------------------------------------------------------------ rename (issue #42)

    /**
     * Works out a rename of the phone file [id] (issue #42): refused while a transfer depends on
     * it. Null when the file is no longer in the listing. Nothing is changed.
     */
    suspend fun planPhoneRename(id: Long): com.drivelift.app.data.PhoneRenamePlan? {
        if (!mediaLoaded.value && MediaAccess.hasPermission(getApplication())) mediaLoaded.first { it }
        val item = media.value.firstOrNull { it.id == id } ?: return null
        val rows = graph.db.transfers().byMediaUris(listOf(item.uri.toString()))
        return com.drivelift.app.data.planPhoneRename(item, rows, phoneFolderNames(item))
    }

    /**
     * Names already in [item]'s folder, the item itself left out: the photos and videos listed,
     * plus every other file MediaStore shows DriveLift there.
     */
    private suspend fun phoneFolderNames(item: com.drivelift.app.data.MediaItem): List<String> {
        val listed = media.value
            .filter { it.bucketId == item.bucketId && it.relativePath == item.relativePath && it.id != item.id }
            .map { it.name }
        val resolver = getApplication<android.app.Application>().contentResolver
        val others = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            graph.folderNames(resolver, item.relativePath)
        }
        // MediaStore lists the item itself under its current name; that is not a collision.
        return (listed + others.filterNot { it == item.name }).distinct()
    }

    /**
     * A phone rename waiting for Android's write consent (a file DriveLift does not own). Kept here,
     * outside the lock-gated screen, so the app locking while Android's dialog is open keeps it.
     */
    data class PendingRename(val uri: String, val from: String, val to: String, val launched: Boolean = false)

    val pendingRename = MutableStateFlow<PendingRename?>(null)

    /** True from a confirmed phone rename until its result is reported; the dialog waits for it. */
    val phoneRenameWorking = MutableStateFlow(false)

    /** The last phone rename message; read by tests. */
    @Volatile
    var lastPhoneRename: String? = null
        private set

    /**
     * Renames the planned phone file to [newName] (already checked). Before anything is sent the
     * transfers are read again, so a file a transfer came to depend on is left alone. When Android
     * needs the user's consent first, [pendingRename] is set and PhoneRenameHost asks.
     */
    fun startPhoneRename(plan: com.drivelift.app.data.PhoneRenamePlan, newName: String) {
        if (phoneRenameWorking.value || pendingRename.value != null) return
        phoneRenameWorking.value = true
        viewModelScope.launch {
            var waiting = false
            try {
                if (applyPhoneRename(plan.item.uri.toString(), plan.item.name, newName) == RenameStep.NEEDS_CONSENT) {
                    pendingRename.value = PendingRename(plan.item.uri.toString(), plan.item.name, newName)
                    waiting = true
                }
            } finally {
                if (!waiting) phoneRenameWorking.value = false
            }
        }
    }

    private enum class RenameStep { DONE, NEEDS_CONSENT }

    /**
     * Sends the new name and reads it back. Returns NEEDS_CONSENT, having changed nothing, when
     * Android needs the user's write consent first.
     */
    private suspend fun applyPhoneRename(uri: String, from: String, to: String): RenameStep {
        val rows = graph.db.transfers().byMediaUris(listOf(uri))
        if (rows.any { it.status in com.drivelift.app.data.TRANSFER_HOLDS_FILE }) {
            finishPhoneRename("$from is now part of a transfer, so it was not renamed.", renamed = false)
            return RenameStep.DONE
        }
        val resolver = getApplication<android.app.Application>().contentResolver
        val parsed = android.net.Uri.parse(uri)
        val failure: Exception? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                graph.renameMedia(resolver, parsed, to)
                null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                e
            }
        }
        if (failure is SecurityException) return RenameStep.NEEDS_CONSENT
        if (failure != null) {
            finishPhoneRename("Could not rename $from: ${com.drivelift.app.transfer.describeError(failure)}", renamed = false)
            return RenameStep.DONE
        }
        val after = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { graph.mediaName(resolver, parsed) }
        finishPhoneRename(com.drivelift.app.data.phoneRenameMessage(from, to, after), renamed = after != from)
        return RenameStep.DONE
    }

    private suspend fun finishPhoneRename(message: String, renamed: Boolean) {
        lastPhoneRename = message
        if (renamed) {
            graph.media.refresh()
            clearSelection()
        }
        messages.emit(message)
    }

    /** Marks the pending rename as shown to Android (never twice) and builds Android's request. */
    fun startPendingRename(): android.app.PendingIntent? {
        val pending = pendingRename.value?.takeIf { !it.launched } ?: return null
        pendingRename.value = pending.copy(launched = true)
        val resolver = getApplication<android.app.Application>().contentResolver
        return graph.writeRequest(resolver, listOf(android.net.Uri.parse(pending.uri)))
    }

    /**
     * Android answered its write-consent dialog (or could not show it). Only on consent is the name
     * sent; on refusal nothing changes.
     */
    fun pendingRenameFinished(confirmed: Boolean, failure: String? = null) {
        val pending = pendingRename.value ?: return
        pendingRename.value = null
        viewModelScope.launch {
            try {
                when {
                    failure != null -> finishPhoneRename("Android could not open the rename request: $failure", renamed = false)
                    !confirmed -> finishPhoneRename("Nothing was renamed.", renamed = false)
                    // Consent given: a second refusal is reported, never asked about again.
                    applyPhoneRename(pending.uri, pending.from, pending.to) == RenameStep.NEEDS_CONSENT ->
                        finishPhoneRename("Android did not allow DriveLift to rename ${pending.from}. Nothing was changed.", renamed = false)
                }
            } finally {
                phoneRenameWorking.value = false
            }
        }
    }

    /** The user cancelled the rename dialog: nothing was sent. */
    fun cancelRename() {
        messages.tryEmit("Nothing was renamed.")
    }

    /**
     * Works out a rename of the Drive [file] in [folderId], whose listing holds [siblings]. The plan
     * records the connected account; the rename runs for it only. Nothing is changed.
     */
    suspend fun planDriveRename(
        file: com.drivelift.app.drive.DriveFile,
        folderId: String,
        siblings: List<String>,
    ): com.drivelift.app.data.DriveRenamePlan {
        val dao = graph.db.transfers()
        val rows = transferRowsFor(listOf(file)) + dao.byStatus(com.drivelift.app.data.TransferStatus.QUEUED.name, Int.MAX_VALUE) +
            dao.byStatus(com.drivelift.app.data.TransferStatus.UPLOADING.name, Int.MAX_VALUE)
        return com.drivelift.app.data.planDriveRename(file, folderId, rows.distinctBy { it.id }, siblings, prefs.accountEmail)
    }

    /** A confirmed Drive rename: running, then its outcome until the screen applies it. */
    data class DriveRenameRun(val working: Boolean, val outcome: com.drivelift.app.data.DriveRenameOutcome? = null)

    val driveRenameRun = MutableStateFlow<DriveRenameRun?>(null)

    /** Runs a confirmed Drive rename in the view model's scope, so a rotation does not cancel it. */
    fun startDriveRename(plan: com.drivelift.app.data.DriveRenamePlan, newName: String) {
        if (driveRenameRun.value?.working == true) return
        driveRenameRun.value = DriveRenameRun(working = true)
        viewModelScope.launch {
            val outcome = renameDriveFile(plan, newName)
            outcome.renamed?.let { renamed -> driveMoveClip.value = driveMoveClip.value?.renamed(renamed) }
            driveRenameRun.value = DriveRenameRun(working = false, outcome = outcome)
            // A taken name is shown in the dialog, which stays open for another name.
            if (!outcome.nameTaken) messages.emit(outcome.message())
        }
    }

    /** The screen applied the outcome. */
    fun driveRenameApplied() {
        if (driveRenameRun.value?.working == false) driveRenameRun.value = null
    }

    /**
     * Renames exactly the plan's file, for the plan's account only. Before the call the transfers
     * are read again (a file a transfer now depends on is left alone, and a name a transfer is now
     * uploading is refused) and the connected account must still be the plan's.
     */
    suspend fun renameDriveFile(
        plan: com.drivelift.app.data.DriveRenamePlan,
        newName: String,
    ): com.drivelift.app.data.DriveRenameOutcome {
        val file = plan.file
        fun failed(reason: String) =
            com.drivelift.app.data.DriveRenameOutcome(file, newName, failure = reason, folderId = plan.folderId)
        val account = plan.account ?: return failed(NOT_CONNECTED)
        if (!plan.allowed) return failed("DriveLift can't rename this item")
        if (!account.equals(prefs.accountEmail, ignoreCase = true)) return failed(ACCOUNT_CHANGED)
        val rows = transferRowsFor(listOf(file)) + graph.db.transfers().dependingOnDriveFiles(emptyList(), listOf(newName))
        if (com.drivelift.app.data.transferHolds(file, rows)) return failed("a transfer now depends on it")
        if (com.drivelift.app.data.nameOfActiveUpload(newName, rows)) return failed("a transfer is now uploading a file with that name")
        return try {
            val renamed = driveFolders.renameFile(file.id, plan.folderId, newName, account)
            com.drivelift.app.data.DriveRenameOutcome(file, newName, renamed = renamed, folderId = plan.folderId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: com.drivelift.app.drive.NameTakenException) {
            com.drivelift.app.data.DriveRenameOutcome(file, newName, nameTaken = true, folderId = plan.folderId)
        } catch (e: com.drivelift.app.drive.AccountChangedException) {
            failed(ACCOUNT_CHANGED)
        } catch (e: com.drivelift.app.drive.AuthRequiredException) {
            failed("Google Drive authorization expired. Reconnect and try again.")
        } catch (e: Exception) {
            failed(com.drivelift.app.transfer.describeError(e))
        }
    }

    companion object {
        const val TAB_PHONE = 0
        const val TAB_DRIVE = 1
        const val TAB_TRANSFERS = 2
        const val ACCOUNT_CHANGED =
            "the connected Google account changed. Reconnect the account you confirmed with and try again."
        const val NOT_CONNECTED = "Google Drive is not connected. Connect and try again."

        /** Drive folders listed at first on the Storage screen, and how many more each tap adds. */
        const val DRIVE_FOLDERS_FIRST = 8
        const val DRIVE_FOLDERS_MORE = 25
        private const val DRIVE_SCAN_RETRIES = 2
        const val MY_DRIVE = "My Drive"

        /** After the first refresh of a launch, Storage refreshes Drive folders again only past this age. */
        const val DRIVE_REFRESH_AFTER_MS = 10 * 60 * 1000L
    }
}
