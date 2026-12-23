package com.drivelift.app.feature.vault

import android.app.Application
import android.content.IntentSender
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.drivelift.app.Graph
import com.drivelift.app.data.TRANSFER_HOLDS_FILE
import com.drivelift.app.data.trashOutcome
import com.drivelift.app.transfer.Destination
import com.drivelift.app.transfer.LiveProgress
import com.drivelift.app.feature.savelink.SaveVaultRule
import com.drivelift.app.feature.savelink.VaultSaveSink
import com.drivelift.app.data.TrashState
import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.feature.vault.engine.canonicalMediaUri
import com.drivelift.app.feature.vault.engine.VaultExportResult
import com.drivelift.app.feature.vault.engine.VaultImportResult
import com.drivelift.app.feature.vault.engine.VaultIndexUnreadableException
import com.drivelift.app.feature.vault.engine.VaultKeyUnavailableException
import com.drivelift.app.feature.vault.engine.VaultOriginal
import com.drivelift.app.feature.vault.engine.VaultOriginalsPlan
import com.drivelift.app.feature.vault.engine.planVaultOriginals
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the vault screen shows. Nothing here is saved across process death, so a new process starts locked. */
data class VaultUiState(
    val unlocked: Boolean = false,
    /** False when the phone has no screen lock, fingerprint or face unlock to open the vault with. */
    val canUnlock: Boolean = true,
    val phase: VaultPhase = VaultPhase.Loading,
    val entries: List<VaultEntry> = emptyList(),
    val busy: VaultBusy? = null,
    val notice: String? = null,
    /** Files just added, whose originals the user may choose to move to the phone's trash. */
    val originals: VaultOriginalsPlan? = null,
    val confirmDelete: List<VaultEntry> = emptyList(),
    val viewing: VaultEntry? = null,
    /** Vault file ids picked with a long press, for Move. */
    val selected: Set<String> = emptySet(),
    /** Set while the app's unified move sheet is open: the ids it is about. */
    val askMove: List<String>? = null,
    /** True while the app's Drive folder picker is open for that move. */
    val pickingFolder: Boolean = false,
    /** Vault files with a Move to Drive under way in Transfers (queued, uploading or being checked). */
    val moving: Set<String> = emptySet(),
    /** The vault file Transfers is uploading or checking right now. */
    val moveProgress: VaultMoveProgress? = null,
    /**
     * X, Instagram and Facebook saves made before the vault took them, still in the phone's
     * Gallery (Pictures/DriveLift or Movies/DriveLift). Offered for a move; never moved unasked.
     */
    val gallerySaves: List<String> = emptyList(),
) {
    val selecting: Boolean get() = selected.isNotEmpty()
}

sealed interface VaultPhase {
    data object Loading : VaultPhase
    data object Ready : VaultPhase

    /** The key or the vault list cannot be opened. Nothing is changed on disk in this state. */
    data class Problem(val message: String) : VaultPhase
}

data class VaultBusy(val label: String, val done: Int, val total: Int)

/** The vault file the app's Transfers queue is working on, as the vault shows it. */
data class VaultMoveProgress(
    val name: String,
    val checking: Boolean,
    val sent: Long,
    val total: Long,
    val bytesPerSec: Long,
    /** Vault files still in the queue, this one included. */
    val left: Int,
    /** Vault files in this run of moves, done ones included, for the whole-run arc. */
    val batch: Int = left,
    /** Vault files of this run not yet uploaded (waiting or uploading), this one included while it uploads. */
    val toUpload: Int = left,
    /**
     * How far the vault file still uploading is, 0 to 1, or null when none is: kept from the last
     * upload figure even while a check of another file is shown (Codex P2).
     */
    val uploadPart: Float? = if (!checking && total > 0) (sent.toFloat() / total).coerceIn(0f, 1f) else null,
) {
    /** How far this file is, 0 to 1, or null while its size is unknown. */
    val fileFraction: Float? get() = if (total > 0) (sent.toFloat() / total).coerceIn(0f, 1f) else null

    /**
     * How far the whole run is, as on Transfers: files already uploaded plus the part of the one
     * uploading now, over the run's files. Uploaded files stay counted while they are checked, so
     * the outer arc never falls back; only the inner arc starts again for each file (Codex P2).
     */
    val fraction: Float get() {
        val runFiles = maxOf(batch, left, 1)
        val uploaded = (runFiles - toUpload).coerceIn(0, runFiles)
        // Only a file still marked uploading adds its part; a file just marked uploaded is already counted.
        val current = if (toUpload > 0) uploadPart ?: 0f else 0f
        return ((uploaded + current) / runFiles).coerceIn(0f, 1f)
    }
}

class VaultViewModel(app: Application) : AndroidViewModel(app) {
    private val graph get() = Graph.get(getApplication())
    private val store get() = VaultModule.store(getApplication())

    private val _state = MutableStateFlow(VaultUiState())
    val state: StateFlow<VaultUiState> = _state.asStateFlow()

    /** Kept here so a rotation neither shows the unlock prompt twice nor locks mid-prompt. */
    var prompting = false
    var autoPrompted = false

    /** The vault file id behind each original offered for the trash, checked again before the trash. */
    private var originalEntries: Map<String, String> = emptyMap()
    private var pendingTrash: List<String> = emptyList()
    private var pendingNotSent = 0

    /** The file the open "save a copy" picker is for. Kept here so a rotation does not lose it. */
    var pendingExport: VaultEntry? = null

    fun setCanUnlock(can: Boolean) = _state.update { it.copy(canUnlock = can) }

    /** Phone files sent here with "Move to Vault", encrypted as soon as the vault is unlocked. */
    private var queuedMove: List<Uri> = emptyList()

    /** How many phone files wait for the unlock to be moved in. */
    internal val queuedMoveCount: Int get() = queuedMove.size

    fun queueMove(uris: List<Uri>) {
        queuedMove = uris
        _state.update {
            it.copy(
                notice = if (uris.size == 1) {
                    "Unlock to move 1 file into the vault. The original stays on this phone until you choose to move it to the trash."
                } else {
                    "Unlock to move ${uris.size} files into the vault. The originals stay on this phone until you choose to move them to the trash."
                },
            )
        }
    }

    /** The row id Transfers works on, and its vault file id, looked up once per row. */
    private var liveRow: Pair<Long, String?>? = null

    init {
        // Move to Drive runs in the app's Transfers queue. The vault follows the rows that are its
        // own files: a tile shows that it is moving, and a file that has left (checked on Drive,
        // then removed from the vault) drops out of the grid.
        viewModelScope.launch {
            var lastMoving: Set<String>? = null
            // Every vault file seen moving in this run, finished ones kept, until none are left (Codex P2).
            val runIds = HashSet<String>()
            var lastUpload: LiveProgress.State? = null
            combine(graph.db.transfers().observeTrackedUris(), LiveProgress.state) { uris, live -> uris to live }
                .collect { (uris, live) ->
                    val moving = uris.mapNotNull { VaultMoves.idOf(it) }.toSet()
                    if (moving.isEmpty()) runIds.clear() else runIds.addAll(moving)
                    val runFiles = runIds.size
                    val toUpload = if (moving.isEmpty()) 0 else withContext(Dispatchers.IO) {
                        // Counted in the database, so a long queue of phone files ahead cannot hide them (Codex P2).
                        runCatching { graph.db.transfers().countToUploadWithPrefix(VaultMoves.PREFIX) }.getOrDefault(moving.size)
                    }
                    // As on Transfers: keep the last upload figure, even while a check of another file is
                    // shown, and count it only while its row is still uploading.
                    if (live.phase == LiveProgress.Phase.UPLOADING) lastUpload = live
                    val upload = lastUpload
                    val uploadPart = if (upload != null && upload.total > 0 && withContext(Dispatchers.IO) {
                            // Only a vault file of this run counts; a phone upload beside it does not (Codex P2).
                            runCatching {
                                graph.db.transfers().get(upload.itemId)?.let { row ->
                                    row.status == com.drivelift.app.data.TransferStatus.UPLOADING.name &&
                                        VaultMoves.idOf(row.mediaUri)?.let { it in runIds } == true
                                } == true
                            }.getOrDefault(false)
                        }
                    ) (upload.sent.toFloat() / upload.total).coerceIn(0f, 1f) else null
                    if (moving.isEmpty()) lastUpload = null
                    val progress = progressFor(live, moving.size)
                        ?.copy(batch = runFiles, toUpload = toUpload, uploadPart = uploadPart)
                    _state.update { it.copy(moving = moving, moveProgress = progress) }
                    if (lastMoving != null && lastMoving != moving) refresh()
                    lastMoving = moving
                }
        }
    }

    private suspend fun progressFor(live: LiveProgress.State, left: Int): VaultMoveProgress? {
        val working = live.phase == LiveProgress.Phase.UPLOADING || live.phase == LiveProgress.Phase.VERIFYING
        if (!working || left == 0) return null
        val cached = liveRow?.takeIf { it.first == live.itemId }
        val vaultId = if (cached != null) {
            cached.second
        } else {
            withContext(Dispatchers.IO) {
                graph.db.transfers().get(live.itemId)?.mediaUri?.let { VaultMoves.idOf(it) }
            }.also { liveRow = live.itemId to it }
        }
        vaultId ?: return null
        // The real name shows only inside the unlocked vault; Transfers shows "Vault video".
        val name = _state.value.entries.firstOrNull { it.id == vaultId }?.name ?: live.name
        return VaultMoveProgress(
            name = name,
            checking = live.phase == LiveProgress.Phase.VERIFYING,
            sent = live.sent,
            total = live.total,
            bytesPerSec = live.bytesPerSec,
            left = left,
        )
    }

    fun onUnlocked() {
        prompting = false
        _state.update { it.copy(unlocked = true) }
        // Remove any unencrypted vault editor temp files left behind by a prior crash.
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                java.io.File(getApplication<Application>().noBackupFilesDir, com.drivelift.app.ui.VAULT_EDIT_TEMP_DIR).deleteRecursively()
            }
        }
        refresh()
        findGallerySaves()
        val moving = queuedMove
        if (moving.isNotEmpty()) {
            queuedMove = emptyList()
            importUris(moving)
        }
    }

    /** Hides everything decrypted. Work that is encrypting files keeps going. */
    fun lock() {
        autoPrompted = false
        originalEntries = emptyMap()
        _state.update {
            VaultUiState(unlocked = false, canUnlock = it.canUnlock, busy = it.busy, moving = it.moving)
        }
    }

    /** A long press: picks or unpicks [entry] for Send to Drive. */
    fun toggleSelected(entry: VaultEntry) = _state.update {
        if (!it.unlocked) it else it.copy(selected = if (entry.id in it.selected) it.selected - entry.id else it.selected + entry.id)
    }

    fun selectAll() = _state.update { if (it.unlocked) it.copy(selected = it.entries.map { e -> e.id }.toSet()) else it }

    fun clearSelection() = _state.update { it.copy(selected = emptySet()) }

    /** A short message from the app's shared parts (the player, the Drive sheet), shown in the vault. */
    fun showMessage(text: String) = _state.update { it.withNotice(text, null) }

    /**
     * The snapshot button of the app's video player, for a vault video: the frame is encrypted
     * into the vault as a JPEG and checked like any other file. It never goes to Pictures.
     */
    suspend fun saveFrame(bitmap: android.graphics.Bitmap, videoName: String, positionMs: Long) {
        val name = com.drivelift.app.data.frameFileName(videoName, positionMs)
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = java.io.ByteArrayOutputStream().use { out ->
                    if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, FRAME_QUALITY, out)) error("not encoded")
                    out.toByteArray()
                }
                val thumb = java.io.ByteArrayOutputStream().use { out ->
                    val scale = THUMB_EDGE.toFloat() / maxOf(bitmap.width, bitmap.height, 1)
                    val small = android.graphics.Bitmap.createScaledBitmap(
                        bitmap,
                        (bitmap.width * scale).toInt().coerceAtLeast(1),
                        (bitmap.height * scale).toInt().coerceAtLeast(1),
                        true,
                    )
                    small.compress(android.graphics.Bitmap.CompressFormat.JPEG, THUMB_QUALITY, out)
                    out.toByteArray()
                }
                store.import(java.io.ByteArrayInputStream(bytes), name, "image/jpeg", bytes.size.toLong(), thumb)
            }
        }
        val saved = result.getOrNull() is com.drivelift.app.feature.vault.engine.VaultImportResult.Verified
        _state.update {
            it.withNotice(
                if (saved) "Saved $name to the vault." else "Couldn't save the frame to the vault.",
                if (saved) "Saved a frame to the vault." else "Couldn't save the frame to the vault.",
            )
        }
        if (saved) refresh()
    }

    /**
     * Imports a video exported by the shared editor directly into the encrypted vault (called on
     * [com.drivelift.app.ui.ClipExporter]'s background publish thread). The caller always deletes
     * [file] right after this returns.
     */
    fun saveEditedVideo(
        file: java.io.File,
        name: String,
        isCancelled: () -> Boolean = { false },
        beforeCommit: () -> Boolean = { true },
    ): com.drivelift.app.ui.ClipPublishOutcome {
        return try {
            if (isCancelled()) return com.drivelift.app.ui.ClipPublishOutcome.Failed("cancelled")
            val thumb = runCatching { com.drivelift.app.feature.savelink.vaultThumbnailFor(file, "video/mp4") }.getOrNull()
            if (isCancelled()) return com.drivelift.app.ui.ClipPublishOutcome.Failed("cancelled")
            val result = file.inputStream().use { input ->
                store.import(
                    source = input,
                    name = name,
                    mime = "video/mp4",
                    expectedSize = file.length(),
                    thumbnail = thumb,
                    isCancelled = isCancelled,
                    beforeCommit = beforeCommit,
                )
            }
            when (result) {
                is VaultImportResult.Verified -> {
                    viewModelScope.launch { refresh() }
                    com.drivelift.app.ui.ClipPublishOutcome.Saved(sizeBytes = result.entry.size)
                }
                is VaultImportResult.Failed -> com.drivelift.app.ui.ClipPublishOutcome.Failed(result.reason)
            }
        } catch (e: VaultKeyUnavailableException) {
            com.drivelift.app.ui.ClipPublishOutcome.Failed(e.message ?: "the vault key is unavailable")
        } catch (e: VaultIndexUnreadableException) {
            com.drivelift.app.ui.ClipPublishOutcome.Failed(e.message ?: "the vault list could not be read")
        } catch (e: Exception) {
            com.drivelift.app.ui.ClipPublishOutcome.Failed(e.message ?: "the video could not be saved to the vault")
        }
    }

    /** Opens the app's own Move to Drive sheet (the one the Phone screen uses) for the picked files. */
    fun askMoveToDrive() = _state.update {
        val ids = it.entries.filter { e -> e.id in it.selected && e.id !in it.moving }.map { e -> e.id }
        if (!it.unlocked || ids.isEmpty()) it else it.copy(askMove = ids, pickingFolder = false)
    }

    fun cancelMoveToDrive() = _state.update { it.copy(askMove = null, pickingFolder = false) }

    /** "Choose a Drive folder" in the sheet: the app's Drive folder picker. */
    fun browseDriveFolders() = _state.update { if (it.askMove != null) it.copy(pickingFolder = true) else it }

    /** Back from the folder picker to the sheet. */
    fun closeDriveFolders() = _state.update { it.copy(pickingFolder = false) }

    /**
     * Queues the picked files in the app's Transfers queue for [dest]. Each one is uploaded, its
     * Drive copy is checked against the vault copy read again, and only then does it leave the
     * vault. Auto-organize puts vault files in My Drive, DriveLift Backup, Vault.
     */
    fun moveToDrive(dest: Destination) {
        val state = _state.value
        val ids = state.askMove ?: return
        _state.update { it.copy(askMove = null, pickingFolder = false, selected = emptySet()) }
        val entries = state.entries.filter { it.id in ids }
        if (entries.isEmpty()) return
        val target = if (dest.folderId == null) Destination(null, AUTO_LABEL) else dest
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) {
                runCatching { graph.transfers.enqueueRows(entries.map { VaultMoves.rowFor(it, target) }) }
            }
            added.onSuccess { n ->
                val skipped = entries.size - n
                val text = buildString {
                    append(if (n == 1) "1 file is moving to Drive, to ${target.label}. " else "$n files are moving to Drive, to ${target.label}. ")
                    append("Each one leaves the vault only after its Drive copy is checked. You can follow them here or in Transfers.")
                    if (skipped > 0) append(" $skipped were already moving.")
                }
                _state.update { it.withNotice(text, "Files are moving to Drive. Follow them in Transfers.") }
            }.onFailure {
                _state.update { s -> s.withNotice("The files could not be queued for Drive. Try again.", "The files could not be queued for Drive.") }
            }
        }
    }

    /**
     * A phone folder was tapped in [UnifiedMoveSheet]: moves right away with no second dialog.
     * Each file is written, read back and compared with the vault copy, and only then removed
     * from the vault.
     */
    fun choosePhoneFolder(name: String, path: String, volume: String) {
        val current = _state.value
        val ids = current.askMove ?: return
        val picked = current.entries.filter { e -> e.id in ids && e.id !in current.moving }
        val plan = VaultPhoneMoves.plan(picked)
        if (plan.movable.isEmpty()) {
            _state.update {
                it.copy(askMove = null, pickingFolder = false).withNotice(
                    "Only photos and videos can go to a phone folder. Export a copy to take other files out.",
                    "Only photos and videos can go to a phone folder.",
                )
            }
            return
        }
        val folder = VaultPhoneMoves.Folder(name, VaultPhoneMoves.relativePathFor(path), volume)
        val otherCount = plan.other.size
        val movableIds = plan.movable.map { it.id }.toSet()
        _state.update { it.copy(askMove = null, pickingFolder = false, selected = emptySet()) }
        viewModelScope.launch {
            val context = getApplication<Application>()
            val entries = _state.value.entries.filter { it.id in movableIds && it.id !in _state.value.moving }
            var moved = 0
            var kept = 0
            val failed = ArrayList<Pair<VaultEntry, String>>()
            entries.forEachIndexed { i, entry ->
                if (!_state.value.unlocked) return@forEachIndexed
                _state.update { it.copy(busy = VaultBusy(label = "Moving to ${folder.name}", done = i, total = entries.size)) }
                val result = withContext(Dispatchers.IO) {
                    VaultPhoneMoves.moveOne(context.contentResolver, store, entry, folder) { uri -> sameBytes(context, uri, entry) }
                }
                when (result) {
                    is VaultPhoneMoves.Result.Moved -> {
                        moved++
                        // A Downloader save that went to the vault now opens from its phone folder (Codex P2).
                        withContext(Dispatchers.IO) {
                            runCatching { graph.db.downloads().repointSaved(VaultSaveSink.SCHEME + entry.id, result.uri.toString()) }
                        }
                    }
                    is VaultPhoneMoves.Result.CopiedKept -> kept++
                    is VaultPhoneMoves.Result.Failed -> failed += entry to result.reason
                }
            }
            val text = VaultPhoneMoves.message(folder, moved, kept, failed, otherCount)
            _state.update {
                it.withNotice(text, if (moved > 0) "Files moved to a phone folder." else "A move to a phone folder did not finish.")
                    .copy(busy = null)
            }
            refresh()
        }
    }

    /**
     * Counts the X, Instagram and Facebook saves that were put in the Gallery before the vault
     * took them, and that are still there. Nothing is moved here.
     */
    fun findGallerySaves() {
        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = getApplication<Application>().contentResolver
                    graph.db.downloads().savedInMediaStore()
                        .filter { SaveVaultRule.toVault(it.source) }
                        .mapNotNull { it.savedUri }
                        .distinct()
                        .filter { uri -> stillThere(resolver, Uri.parse(uri)) }
                }.getOrDefault(emptyList())
            }
            _state.update { if (it.unlocked) it.copy(gallerySaves = found) else it }
        }
    }

    /** Gallery saves being moved now, so their vault copies are remembered. */
    private var movingGallery: Set<String> = emptySet()

    /** Earlier Gallery saves already copied into the vault, by their download row's address, until the original is trashed. */
    private val galleryMoves get() = getApplication<Application>().getSharedPreferences(GALLERY_MOVES, android.content.Context.MODE_PRIVATE)

    /**
     * The owner chose to move the earlier saves into the vault: the usual checked move. A save
     * whose vault copy already exists from an earlier, unfinished move is not copied again; its
     * original is only offered for the trash again.
     */
    fun moveGallerySaves() {
        val uris = _state.value.gallerySaves
        if (uris.isEmpty() || _state.value.busy != null) return
        _state.update { it.copy(gallerySaves = emptyList()) }
        viewModelScope.launch {
            val (fresh, already) = withContext(Dispatchers.IO) {
                val inVault = runCatching { store.list().associateBy { it.id } }.getOrDefault(emptyMap())
                val context = getApplication<Application>()
                val already = mutableListOf<Pair<VaultOriginal, String>>()
                val fresh = mutableListOf<Uri>()
                for (uri in uris) {
                    val entry = galleryMoves.getString(uri, null)?.let { inVault[it] }
                    if (entry != null) {
                        // Reuse the earlier vault copy only when the original still has exactly its
                        // bytes; an edited original is copied again, an unreadable one is left alone.
                        when (sameBytes(context, Uri.parse(uri), entry)) {
                            true -> {
                                val picked = runCatching { describePicked(context, Uri.parse(uri)) }.getOrNull()
                                if (picked != null) already += VaultOriginal(picked.name, picked.size, picked.mediaUri) to entry.id
                                continue
                            }
                            null -> continue
                            false -> galleryMoves.edit().remove(uri).apply()
                        }
                    }
                    fresh += Uri.parse(uri)
                }
                fresh to already
            }
            movingGallery = uris.toSet()
            importUris(fresh, already)
        }
    }

    fun dismissGallerySaves() = _state.update { it.copy(gallerySaves = emptyList()) }

    fun refresh() {
        if (!_state.value.unlocked) return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.list() } }
            result.onSuccess { list ->
                if (list.any { it.waitingForDrive }) endLegacySends()
                // The vault may have locked while the list was read: a locked vault lists nothing.
                _state.update {
                    if (it.unlocked) {
                        val ids = list.map { e -> e.id }.toSet()
                        it.copy(
                            phase = VaultPhase.Ready,
                            entries = list,
                            selected = it.selected.filter { id -> id in ids }.toSet(),
                            // A file that left (moved to Drive) closes its viewer.
                            viewing = it.viewing?.takeIf { v -> v.id in ids },
                        )
                    } else it
                }
            }.onFailure { e -> showProblem(e) }
        }
    }

    /**
     * Sends waiting from the former vault-only Send to Drive (preview.94) are ended, never sent by
     * a second uploader: the owner moves those files again with Move to Drive.
     */
    private fun endLegacySends() {
        viewModelScope.launch {
            val ended = withContext(Dispatchers.IO) { runCatching { store.clearLegacyDriveQueue() }.getOrDefault(0) }
            // A mismatched Drive copy the old sender left still goes to Drive's trash: the
            // verification pass does that, and retries until it has.
            if (withContext(Dispatchers.IO) { VaultMoves.hasLegacyBadCopies(store) }) graph.transfers.kickVerify()
            if (ended > 0) {
                val text = if (ended == 1) {
                    "1 file was still waiting for the old Send to Drive, which is now Move to Drive. Select it and choose Move to Drive to send it."
                } else {
                    "$ended files were still waiting for the old Send to Drive, which is now Move to Drive. Select them and choose Move to Drive to send them."
                }
                _state.update { it.withNotice(text, text) }
            }
        }
    }

    /**
     * Shows [private], which may name vault files, only while the vault is unlocked. Work that
     * finishes after the vault locked shows [locked] instead, which names nothing.
     */
    private fun VaultUiState.withNotice(private: String?, locked: String?): VaultUiState =
        copy(notice = if (unlocked) private else locked)

    fun open(entry: VaultEntry) = _state.update { if (it.unlocked) it.copy(viewing = entry) else it }

    fun closeViewer() = _state.update { it.copy(viewing = null) }

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    /**
     * Encrypts each picked file into the vault and checks the copy. Originals are never touched
     * here; once some files are verified the user is asked whether to move their originals to the
     * phone's trash, and nothing happens unless they confirm.
     */
    fun importUris(uris: List<Uri>, alreadyIn: List<Pair<VaultOriginal, String>> = emptyList()) {
        if ((uris.isEmpty() && alreadyIn.isEmpty()) || _state.value.busy != null) return
        viewModelScope.launch {
            val total = uris.size
            // Originals whose verified vault copy already exists (an earlier move the owner did not
            // finish) are offered for the trash again, without a second copy in the vault.
            val added = alreadyIn.toMutableList()
            val failed = mutableListOf<String>()
            var stopped: Throwable? = null
            for ((i, uri) in uris.withIndex()) {
                _state.update { it.copy(busy = VaultBusy(label = "Encrypting", done = i, total = total)) }
                try {
                    val (picked, result) = withContext(Dispatchers.IO) { importOne(uri) }
                    when (result) {
                        is VaultImportResult.Verified -> {
                            // An earlier Gallery save: its download row keeps pointing at the Gallery
                            // file until that file is really in the trash, so an unfinished move is
                            // offered again. Until then the vault copy is remembered here.
                            if (uri.toString() in movingGallery) galleryMoves.edit().putString(uri.toString(), result.entry.id).apply()
                            added += VaultOriginal(
                                name = picked.name.ifBlank { result.entry.name },
                                size = result.entry.size,
                                mediaUri = picked.mediaUri,
                            ) to result.entry.id
                        }
                        is VaultImportResult.Failed -> failed += "${picked.name.ifBlank { "A file" }} (${result.reason})"
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: VaultKeyUnavailableException) {
                    stopped = e
                    break
                } catch (e: VaultIndexUnreadableException) {
                    stopped = e
                    break
                } catch (e: Exception) {
                    failed += "A file (${e.message ?: "it could not be read"})"
                }
            }
            _state.update { it.copy(busy = null) }
            stopped?.let { showProblem(it) }
            val notice = buildString {
                if (added.isNotEmpty()) {
                    append(if (added.size == 1) "1 file was encrypted into the vault and checked." else "${added.size} files were encrypted into the vault and checked.")
                }
                if (failed.isNotEmpty()) {
                    if (isNotEmpty()) append(' ')
                    append(if (failed.size == 1) "Not added: " else "${failed.size} not added: ")
                    append(failed.joinToString("; "))
                    append(". Their originals were not changed.")
                }
            }
            val plan = if (added.isEmpty()) null else planFor(added.map { it.first })
            originalEntries = added.mapNotNull { (original, id) -> original.mediaUri?.let { it to id } }.toMap()
            _state.update {
                it.withNotice(
                    private = notice.ifBlank { null },
                    locked = when {
                        added.isNotEmpty() -> "Encrypting finished. Unlock to see the result."
                        failed.isNotEmpty() -> "Some files were not added. Their originals were not changed."
                        else -> null
                    },
                ).copy(originals = plan)
            }
            if (stopped == null) refresh()
        }
    }

    private fun importOne(uri: Uri): Pair<PickedFile, VaultImportResult> {
        val context = getApplication<Application>()
        val picked = describePicked(context, uri)
        val thumb = runCatching { thumbnailFor(context, uri, picked.mime) }.getOrNull()
        val result = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                store.import(input, picked.name, picked.mime, picked.size, thumb)
            } ?: VaultImportResult.Failed("it could not be opened")
        } catch (e: VaultKeyUnavailableException) {
            throw e
        } catch (e: VaultIndexUnreadableException) {
            throw e
        } catch (e: SecurityException) {
            VaultImportResult.Failed("DriveLift was not allowed to read it")
        }
        return picked to result
    }

    private suspend fun planFor(originals: List<VaultOriginal>): VaultOriginalsPlan {
        val held = heldMediaUris(originals.mapNotNull { it.mediaUri })
        return planVaultOriginals(originals, held)
    }

    private suspend fun heldMediaUris(uris: List<String>): Set<String> {
        if (uris.isEmpty()) return emptySet()
        return withContext(Dispatchers.IO) {
            graph.db.transfers().byMediaUris(uris).filter { it.status in TRANSFER_HOLDS_FILE }.map { it.mediaUri }.toSet()
        }
    }

    fun keepOriginals() {
        originalEntries = emptyMap()
        _state.update { it.copy(originals = null) }
    }

    /**
     * Builds Android's trash request for the originals the user confirmed. Checks again, right now,
     * that each one still has its verified vault copy and is not held by a Drive transfer. Returns
     * null when nothing is left to send.
     */
    suspend fun prepareTrash(): IntentSender? {
        val plan = _state.value.originals ?: return null
        val context = getApplication<Application>()
        val candidates = plan.eligible.mapNotNull { it.mediaUri }
        if (!_state.value.unlocked) return null
        val stillInVault = withContext(Dispatchers.IO) {
            val listed = runCatching { store.list().map { it.id }.toSet() }.getOrDefault(emptySet())
            candidates.filter { uri -> originalEntries[uri]?.let { it in listed } == true }
        }
        // The transfer check and the reservation happen in one step under the lock that queuing a
        // transfer takes, so a transfer queued meanwhile can neither slip in nor be undercut.
        val sent = graph.phoneFileFence.beginCheckedTrash(stillInVault) { uris -> heldMediaUris(uris) }
        val notSent = candidates.size - sent.size
        if (sent.isEmpty()) {
            _state.update {
                it.copy(originals = null, notice = "No originals were moved. They are still on this phone.")
            }
            return null
        }
        return try {
            val request = graph.trashRequest(context.contentResolver, sent.map(Uri::parse))
            pendingTrash = sent
            pendingNotSent = notSent
            request.intentSender
        } catch (e: Exception) {
            graph.phoneFileFence.endTrash(sent)
            _state.update {
                it.copy(originals = null, notice = "Android could not open its trash request. The originals are still on this phone.")
            }
            null
        }
    }

    /** Android answered the trash request. Reads each file's state back instead of trusting the answer. */
    fun onTrashAnswered() {
        val sent = pendingTrash
        val notSent = pendingNotSent
        pendingTrash = emptyList()
        pendingNotSent = 0
        if (sent.isEmpty()) return
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            val states = withContext(Dispatchers.IO) { sent.map { graph.trashState(resolver, Uri.parse(it)) } }
            graph.phoneFileFence.endTrash(sent)
            // Gallery saves whose original is now in the trash open from the vault from here on.
            withContext(Dispatchers.IO) {
                val trashed = sent.zip(states).filter { it.second == TrashState.TRASHED }.map { it.first }.toSet()
                galleryMoves.all.forEach { (rowUri, id) ->
                    val canonical = canonicalMediaUri(rowUri) ?: rowUri
                    if (canonical in trashed && id is String) {
                        runCatching { graph.db.downloads().repointSaved(rowUri, VaultSaveSink.SCHEME + id) }
                        galleryMoves.edit().remove(rowUri).apply()
                    }
                }
            }
            originalEntries = emptyMap()
            _state.update {
                val kept = when (notSent) {
                    0 -> ""
                    1 -> " 1 original was kept on the phone because it was no longer safe to remove."
                    else -> " $notSent originals were kept on the phone because they were no longer safe to remove."
                }
                it.copy(originals = null, notice = trashOutcome(states, 0).message() + "." + kept)
            }
        }
    }

    /**
     * The "save a copy" picker answered. When the file it was for is no longer known (the app was
     * restarted meanwhile), the empty document it just created is removed and nothing is written.
     */
    fun onExportTargetPicked(target: Uri?) {
        val entry = pendingExport
        pendingExport = null
        if (target == null) return
        if (entry != null && _state.value.unlocked) {
            export(entry, target)
            return
        }
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            withContext(Dispatchers.IO) { runCatching { DocumentsContract.deleteDocument(resolver, target) } }
            _state.update { it.copy(notice = "The export was interrupted, so nothing was saved. Start it again from the file.") }
        }
    }

    /** Writes a copy of [entry] to [target], a document the user just created, and checks it. */
    fun export(entry: VaultEntry, target: Uri) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            _state.update { it.copy(busy = VaultBusy(label = "Exporting", done = 0, total = 1)) }
            val result = withContext(Dispatchers.IO) {
                val outcome = try {
                    context.contentResolver.openOutputStream(target, "w")?.use { out -> store.export(entry, out) }
                        ?: VaultExportResult.Failed("the new file could not be opened")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    VaultExportResult.Failed(e.message ?: "the file could not be written")
                }
                // A partial copy is removed; it is the document the user just created for this export.
                if (outcome is VaultExportResult.Failed) {
                    runCatching { DocumentsContract.deleteDocument(context.contentResolver, target) }
                }
                outcome
            }
            val notice = when (result) {
                is VaultExportResult.Exported -> "Saved a copy of ${entry.name}. It is not encrypted. The vault copy stays."
                is VaultExportResult.Failed -> "Could not export ${entry.name}: ${result.reason}."
            }
            val locked = when (result) {
                is VaultExportResult.Exported -> "The export finished. The saved copy is not encrypted."
                is VaultExportResult.Failed -> "An export did not finish. Nothing was saved."
            }
            _state.update { it.withNotice(notice, locked).copy(busy = null) }
        }
    }

    fun askDelete(entry: VaultEntry) = _state.update {
        if (!it.unlocked) return@update it
        if (entry.id in it.moving) {
            it.withNotice(
                private = "Wait for ${entry.name} to finish moving before deleting it.",
                locked = "Wait for the move to finish before deleting.",
            )
        } else {
            it.copy(confirmDelete = listOf(entry))
        }
    }

    fun askDeleteSelected() = _state.update {
        if (!it.unlocked || it.selected.isEmpty()) return@update it
        val targets = it.entries.filter { e -> e.id in it.selected && e.id !in it.moving }
        if (targets.isEmpty()) {
            it.withNotice(
                private = "Wait for the move to finish before deleting.",
                locked = "Wait for the move to finish before deleting.",
            )
        } else {
            it.copy(confirmDelete = targets)
        }
    }

    fun cancelDelete() = _state.update { it.copy(confirmDelete = emptyList()) }

    fun confirmDelete() {
        val targets = _state.value.confirmDelete
        if (targets.isEmpty()) return
        _state.update { it.copy(confirmDelete = emptyList()) }
        viewModelScope.launch {
            val deletedIds = mutableSetOf<String>()
            var skippedMoving = 0
            for (entry in targets) {
                if (entry.id in _state.value.moving) {
                    skippedMoving++
                    continue
                }
                val ok = withContext(Dispatchers.IO) { runCatching { store.delete(entry) }.getOrDefault(false) }
                if (ok) deletedIds += entry.id
            }
            val failedCount = targets.size - deletedIds.size - skippedMoving
            val privateNotice = when {
                targets.size == 1 && deletedIds.size == 1 ->
                    "${targets.first().name} was deleted from the vault."
                targets.size == 1 && skippedMoving == 1 ->
                    "Wait for ${targets.first().name} to finish moving before deleting it."
                targets.size == 1 ->
                    "Could not delete ${targets.first().name}. It is still in the vault."
                deletedIds.size == targets.size ->
                    "${deletedIds.size} files were deleted from the vault."
                deletedIds.isNotEmpty() ->
                    "Deleted ${deletedIds.size} of ${targets.size} files. The rest stayed in the vault."
                failedCount > 0 ->
                    "Could not delete the selected files. They are still in the vault."
                else ->
                    "Selected files are still moving and stayed in the vault."
            }
            val lockedNotice = when {
                deletedIds.size == 1 && targets.size == 1 -> "A file was deleted from the vault."
                deletedIds.size > 1 && failedCount == 0 && skippedMoving == 0 -> "Files were deleted from the vault."
                deletedIds.isNotEmpty() -> "Some files were deleted from the vault."
                else -> "The selected files could not be deleted and are still in the vault."
            }
            _state.update {
                it.withNotice(private = privateNotice, locked = lockedNotice).copy(
                    selected = it.selected - deletedIds,
                    viewing = if (it.viewing?.id in deletedIds) null else it.viewing,
                )
            }
            refresh()
        }
    }


    /** True when [uri] holds exactly [entry]'s bytes (size and SHA-256), false when not, null when it cannot be read. */
    private fun sameBytes(context: android.content.Context, uri: Uri, entry: VaultEntry): Boolean? = try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            var count = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
                count += n
            }
            count == entry.size && digest.digest().joinToString("") { "%02x".format(it) } == entry.sha256
        }
    } catch (e: Exception) {
        null
    }

    private fun stillThere(resolver: android.content.ContentResolver, uri: Uri): Boolean = runCatching {
        resolver.query(uri, arrayOf(android.provider.BaseColumns._ID), null, null, null)?.use { it.moveToFirst() } ?: false
    }.getOrDefault(false)

    private fun showProblem(e: Throwable) {
        val message = when (e) {
            is VaultKeyUnavailableException, is VaultIndexUnreadableException -> e.message.orEmpty()
            else -> "The vault could not be read."
        }
        _state.update { it.copy(phase = VaultPhase.Problem(message), entries = emptyList(), viewing = null) }
    }

    companion object {
        private const val GALLERY_MOVES = "vault_gallery_moves"
        private const val FRAME_QUALITY = 95
        private const val THUMB_QUALITY = 82
        private const val THUMB_EDGE = 384

        /** Where Auto-organize puts vault files. */
        const val AUTO_LABEL = "DriveLift Backup / ${VaultMoves.FOLDER}"
    }
}
