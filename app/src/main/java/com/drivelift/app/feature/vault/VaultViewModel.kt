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
    val confirmDelete: VaultEntry? = null,
    val viewing: VaultEntry? = null,
    /** Vault file ids picked with a long press, for Send to Drive. */
    val selected: Set<String> = emptySet(),
    /** Set while the "Send to Drive?" question is open: the ids it is about. */
    val confirmSend: List<String>? = null,
    /** A send to Drive in progress, shown under the grid. */
    val sending: VaultBusy? = null,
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

    private var lastSummaryAt = VaultDriveProgress.state.value.last?.finishedAtMs ?: 0L

    init {
        // A send to Drive runs in the background; the screen follows it and refreshes the done
        // marks as files finish.
        viewModelScope.launch {
            var lastDone = -1
            VaultDriveProgress.state.collect { progress ->
                val sending = if (progress.running && progress.total > 0) {
                    VaultBusy(label = "Sending to Drive", done = progress.done, total = progress.total)
                } else null
                _state.update { it.copy(sending = sending) }
                if (progress.done != lastDone) {
                    lastDone = progress.done
                    refresh()
                }
                val summary = progress.last
                if (summary != null && summary.finishedAtMs > lastSummaryAt) {
                    lastSummaryAt = summary.finishedAtMs
                    _state.update { it.withNotice(summary.privateText(), summary.lockedText()) }
                    refresh()
                }
            }
        }
    }

    fun onUnlocked() {
        prompting = false
        _state.update { it.copy(unlocked = true) }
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
            VaultUiState(unlocked = false, canUnlock = it.canUnlock, busy = it.busy, sending = it.sending)
        }
    }

    /** A long press: picks or unpicks [entry] for Send to Drive. */
    fun toggleSelected(entry: VaultEntry) = _state.update {
        if (!it.unlocked) it else it.copy(selected = if (entry.id in it.selected) it.selected - entry.id else it.selected + entry.id)
    }

    fun selectAll() = _state.update { if (it.unlocked) it.copy(selected = it.entries.map { e -> e.id }.toSet()) else it }

    fun clearSelection() = _state.update { it.copy(selected = emptySet()) }

    /** Asks first: copies on Drive are not encrypted. */
    fun askSendToDrive() = _state.update {
        val ids = it.entries.filter { e -> e.id in it.selected }.map { e -> e.id }
        if (!it.unlocked || ids.isEmpty()) it else it.copy(confirmSend = ids)
    }

    fun cancelSendToDrive() = _state.update { it.copy(confirmSend = null) }

    fun confirmSendToDrive() {
        val ids = _state.value.confirmSend ?: return
        _state.update { it.copy(confirmSend = null, selected = emptySet()) }
        val account = graph.prefs.accountEmail
        if (account == null) {
            _state.update { it.withNotice("Sign in to Google Drive in DriveLift first, then send again.", "Sign in to Google Drive in DriveLift first.") }
            return
        }
        viewModelScope.launch {
            // The waiting list is kept in the encrypted vault list, so any number of files can
            // wait and a restart loses none; the work request itself carries no file ids. Each
            // file is bound to the account connected now, and goes to no other.
            val queued = withContext(Dispatchers.IO) { runCatching { store.queueForDrive(ids, account) } }
            queued.onSuccess { VaultDriveWorker.enqueue(getApplication()) }
                .onFailure { e -> showProblem(e) }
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
                // Files still waiting for Drive (after a missing sign-in, say) start again here.
                if (list.any { it.waitingForDrive } && !VaultDriveProgress.state.value.running) {
                    VaultDriveWorker.resume(getApplication())
                }
                // The vault may have locked while the list was read: a locked vault lists nothing.
                _state.update {
                    if (it.unlocked) {
                        val ids = list.map { e -> e.id }.toSet()
                        it.copy(phase = VaultPhase.Ready, entries = list, selected = it.selected.filter { id -> id in ids }.toSet())
                    } else it
                }
            }.onFailure { e -> showProblem(e) }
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

    fun askDelete(entry: VaultEntry) = _state.update { it.copy(confirmDelete = entry) }

    fun cancelDelete() = _state.update { it.copy(confirmDelete = null) }

    fun confirmDelete() {
        val entry = _state.value.confirmDelete ?: return
        _state.update { it.copy(confirmDelete = null) }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { store.delete(entry) }.getOrDefault(false) }
            _state.update {
                it.withNotice(
                    private = if (ok) "${entry.name} was deleted from the vault." else "Could not delete ${entry.name}. It is still in the vault.",
                    locked = if (ok) "A file was deleted from the vault." else "A file could not be deleted. It is still in the vault.",
                ).copy(viewing = if (ok && it.viewing?.id == entry.id) null else it.viewing)
            }
            refresh()
        }
    }

    private companion object {
        const val GALLERY_MOVES = "vault_gallery_moves"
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

    private fun VaultDriveProgress.Summary.privateText(): String = buildString {
        if (signInNeeded) append("Sign in to Google Drive in DriveLift. The files waiting go the next time you open the vault. ")
        when (sent) {
            0 -> Unit
            1 -> append("1 file was sent to Drive and checked. ")
            else -> append("$sent files were sent to Drive and checked. ")
        }
        when (alreadyThere) {
            0 -> Unit
            1 -> append("1 was already on Drive. ")
            else -> append("$alreadyThere were already on Drive. ")
        }
        if (failed.isNotEmpty()) append("Not sent: ").append(failed.joinToString("; ")).append(". ")
        when (waiting) {
            0 -> Unit
            1 -> append("1 file is waiting for the connection; DriveLift sends it by itself. ")
            else -> append("$waiting files are waiting for the connection; DriveLift sends them by itself. ")
        }
        if (sent > 0) append("They are in My Drive, DriveLift Backup, Vault. The vault copies stay.")
    }.trim()

    private fun VaultDriveProgress.Summary.lockedText(): String = when {
        signInNeeded -> "Sign in to Google Drive in DriveLift. The files waiting go the next time you open the vault."
        failed.isNotEmpty() -> "Some files were not sent to Drive. Unlock to see which."
        waiting > 0 -> "Some files are waiting for the connection. DriveLift sends them by itself."
        else -> "Sending to Drive finished."
    }

    private fun showProblem(e: Throwable) {
        val message = when (e) {
            is VaultKeyUnavailableException, is VaultIndexUnreadableException -> e.message.orEmpty()
            else -> "The vault could not be read."
        }
        _state.update { it.copy(phase = VaultPhase.Problem(message), entries = emptyList(), viewing = null) }
    }
}
