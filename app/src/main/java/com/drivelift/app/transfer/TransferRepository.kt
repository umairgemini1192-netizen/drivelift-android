package com.drivelift.app.transfer

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.drivelift.app.data.AppDatabase
import com.drivelift.app.data.MediaAccess
import com.drivelift.app.data.MediaVisibility
import com.drivelift.app.data.MediaItem
import com.drivelift.app.data.MediaRepository
import com.drivelift.app.data.Prefs
import com.drivelift.app.data.TransferEntity
import com.drivelift.app.data.TransferStatus
import com.drivelift.app.feature.vault.VaultMoves
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/** Where a batch goes. A null folder id means auto-organize by phone folder name. */
data class Destination(val folderId: String?, val label: String) {
    companion object {
        const val AUTO_ROOT = "DriveLift Backup"
        val Auto = Destination(null, "$AUTO_ROOT / phone folder name")
    }
}

class TransferRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val prefs: Prefs,
    private val media: MediaRepository,
    private val fence: DriveCopyFence,
    private val phoneFence: PhoneFileFence = PhoneFileFence(),
) {
    /**
     * The last check before a verified file goes into a removal request (issue #2). The app sets
     * the real check ([FreshRemovalCheck]) when it builds the graph; tests that are not about the
     * check put [RemovalCheck.TRUSTING] here.
     */
    @Volatile
    var removalCheck: RemovalCheck = RemovalCheck.TRUSTING
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dao get() = db.transfers()
    private val work get() = WorkManager.getInstance(context)

    @Volatile
    var onResumeCooling: () -> Unit = {}

    private fun constraints(needsWifi: Boolean = prefs.isWifiNeeded) = Constraints.Builder()
        .setRequiredNetworkType(
            if (needsWifi) NetworkType.UNMETERED else NetworkType.CONNECTED,
        )
        .build()

    /** True when either the owner's own pause or the cooling heat hold stops uploads and checks. */
    fun isHeld(): Boolean = prefs.paused.value || prefs.heatHold.value

    /**
     * Queues files and starts the pipeline. Returns how many were newly added. A file that is
     * being moved to the phone's trash (its request is open) is not queued ([PhoneFileFence]).
     */
    suspend fun enqueue(items: List<MediaItem>, dest: Destination): Int = enqueueRows(
        items.map { m ->
            TransferEntity(
                mediaUri = m.uri.toString(), name = m.name, mime = m.mime, size = m.size,
                dateModifiedMs = m.dateModifiedMs, dateTakenMs = m.dateTakenMs,
                bucketName = m.bucketName, destFolderId = dest.folderId, destLabel = dest.label,
            )
        },
    )

    /**
     * Queues prepared rows and starts the pipeline: the one way into the upload queue, used for
     * phone files ([enqueue]) and for vault files (Move to Drive in the vault). Returns how many
     * were newly added.
     */
    suspend fun enqueueRows(rows: List<TransferEntity>): Int = phoneFence.whileEnqueueing { blocked ->
        // A fresh batch starts with a clean ledger; anything still in flight stays.
        val hadNothingWaiting = !hasPendingOrUploaded()
        if (dao.count(PENDING) == 0) dao.clearFinished()
        if (hadNothingWaiting) clearMobileOnce()
        var added = 0
        rows.filter { it.mediaUri !in blocked }.chunked(400).forEach { chunk ->
            dao.purgeFinished(chunk.map { it.mediaUri })
            added += dao.insertAll(chunk).count { it != -1L }
        }
        prefs.setPaused(false)
        // New files queued on a hot phone do not clear the heat hold.
        kickUpload(ExistingWorkPolicy.APPEND_OR_REPLACE)
        added
    }

    /**
     * @param needsWifi true for what is left when mobile data was allowed for uploads only. The
     *   request carries its network with it, because the worker can outlive the permission.
     */
    fun kickUpload(policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP, needsWifi: Boolean = prefs.isWifiNeeded) {
        if (isHeld()) return
        work.enqueueUniqueWork(
            WORK_UPLOAD, policy,
            OneTimeWorkRequestBuilder<TransferWorker>()
                .setConstraints(constraints(needsWifi))
                .setInputData(workDataOf(TransferWorker.KEY_ANY_NETWORK to !needsWifi))
                .build(),
        )
    }

    fun kickVerify(policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE) {
        if (isHeld()) return
        work.enqueueUniqueWork(
            WORK_VERIFY, policy,
            OneTimeWorkRequestBuilder<VerifyWorker>().setConstraints(constraints()).build(),
        )
    }

    /** Restarts unfinished work after a reboot, crash or app update. */
    fun recover() {
        scope.launch {
            if (!hasPendingOrUploaded()) clearMobileOnce()
            val pending = dao.count(PENDING)
            val uploaded = dao.count(listOf(TransferStatus.UPLOADED.name))
            if (pending > 0) kickUpload()
            // A vault file checked before the app stopped still has to leave the vault (VaultMoves).
            if (uploaded > 0 ||
                VaultMoves.verifiedRows(dao).isNotEmpty() ||
                VaultMoves.hasLegacyBadCopies(com.drivelift.app.feature.vault.VaultModule.store(context))
            ) {
                kickVerify(ExistingWorkPolicy.KEEP)
            }
        }
    }

    fun pause() {
        prefs.setPaused(true)
        work.cancelUniqueWork(WORK_UPLOAD)
        work.cancelUniqueWork(WORK_VERIFY)
    }

    fun setHeatHold(active: Boolean) {
        prefs.setHeatHold(active)
        if (active) {
            work.cancelUniqueWork(WORK_UPLOAD)
            work.cancelUniqueWork(WORK_VERIFY)
        } else if (!prefs.paused.value) {
            scope.launch {
                if (dao.count(PENDING) > 0) kickUpload(ExistingWorkPolicy.REPLACE)
                if (dao.count(listOf(TransferStatus.UPLOADED.name)) > 0) kickVerify(ExistingWorkPolicy.REPLACE)
            }
        }
    }

    fun allowMobileOnce() {
        scope.launch {
            if (!hasPendingOrUploaded()) return@launch
            prefs.setMobileOnce(true)
            applyNetworkRule()
        }
    }

    fun clearMobileOnce() {
        if (prefs.mobileOnce.value) prefs.setMobileOnce(false)
    }

    suspend fun hasPendingOrUploaded(): Boolean =
        dao.countWithoutPrefix(PENDING + TransferStatus.UPLOADED.name, DriveSaveToPhone.PREFIX) > 0

    fun resume() {
        prefs.setPaused(false)
        prefs.setHeatHold(false)
        onResumeCooling()
        kickUpload(ExistingWorkPolicy.REPLACE)
        kickVerify(ExistingWorkPolicy.REPLACE)
    }

    /** Re-reads the network rule (Wi-Fi only or any network) by restarting the jobs. */
    fun applyNetworkRule() {
        if (isHeld()) return
        scope.launch {
            if (dao.count(PENDING) > 0) kickUpload(ExistingWorkPolicy.REPLACE)
            if (dao.count(listOf(TransferStatus.UPLOADED.name)) > 0) kickVerify(ExistingWorkPolicy.REPLACE)
        }
    }

    suspend fun cancel(id: Long) {
        dao.cancel(id)
        if (!hasPendingOrUploaded()) clearMobileOnce()
        if (LiveProgress.state.value.itemId == id) LiveProgress.cancelItemId = id
    }

    suspend fun cancelAllPending() {
        dao.cancelAllPending()
        prefs.setMobileOnce(false)
        LiveProgress.cancelItemId = LiveProgress.state.value.itemId
    }

    /**
     * Sends failed rows back to the queue. Like [enqueue] this runs under the [PhoneFileFence]
     * lock: a file a phone trash request is sending stays failed until Android has answered.
     */
    suspend fun retryFailed() {
        if (!hasPendingOrUploaded()) clearMobileOnce()
        phoneFence.whileEnqueueing { blocked -> dao.retryFailedExcept(blocked.toList()) }
        kickUpload(ExistingWorkPolicy.APPEND_OR_REPLACE)
    }

    suspend fun clearFinished() = dao.clearFinished()

    /** One removal request: its own reservations, released by its own answer (issue #36). */
    private data class OpenRemoval(val phone: List<String>, val copies: List<String>, val openedAtMs: Long)

    private val removalLock = kotlinx.coroutines.sync.Mutex()
    private val openRemovals = LinkedHashMap<Long, OpenRemoval>()
    /** Verified rows whose last check was inconclusive; later passes try them after the others. */
    private val deferredRows = LinkedHashSet<Long>()
    private var nextRemovalId = 1L

    /**
     * A removal request ready to show: its id, the files in it, why any verified file was held back,
     * and how many files could not be checked just now (Drive or the phone file out of reach), which
     * a later pass may still remove.
     */
    data class RemovalBatch(val id: Long, val uris: List<String>, val note: String?, val unchecked: Int = 0) {
        companion object {
            val EMPTY = RemovalBatch(0L, emptyList(), null)
        }
    }

    /**
     * Verified files that are still on the phone, ready for the system delete prompt.
     *
     * - Rows whose file is already gone are closed out as removed, but only when the last listing
     *   of the phone succeeded, the app can see every photo and video, and MediaStore confirms each
     *   file's absence by its own address (issue #2): "not listed" alone is not "gone".
     * - Every file is checked again right now ([removalCheck]): the Drive copy must exist, be out of
     *   the trash and match the phone file's current size and MD5. A file that changed, or whose
     *   copy is gone or trashed, leaves VERIFIED with the reason and both copies are kept. A file
     *   that cannot be checked now stays VERIFIED and is left out this time.
     * - At most [limit] files and [REMOVAL_BYTES] bytes are checked per request, off the main thread.
     * - The returned files are reserved in the [DriveCopyFence] and the [PhoneFileFence] until
     *   [removalFinished] with this request's id: no Drive trash can take their copies, no duplicate
     *   cleanup can keep them, and no other removal request can include them while it is open.
     *   Requests open for longer than [STALE_REMOVAL_MS] are taken as abandoned and released.
     */
    suspend fun prepareRemoval(limit: Int): RemovalBatch {
        // The request id, once opened. If the caller is cancelled as this returns, the result is
        // dropped on the way back, so the request is released here rather than left reserved until
        // the stale timeout (issue #36).
        val opened = java.util.concurrent.atomic.AtomicLong(0L)
        try {
            return openRemovalRequest(limit) { opened.set(it) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            opened.get().takeIf { it != 0L }?.let { id ->
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { removalFinished(id) }
            }
            throw e
        }
    }

    private suspend fun openRemovalRequest(limit: Int, onOpened: (Long) -> Unit): RemovalBatch = kotlinx.coroutines.withContext(Dispatchers.IO) {
        media.refresh()
        val present = media.items.value.mapTo(HashSet()) { it.uri.toString() }
        // Rows that could not be checked on an earlier pass go last, so one unreadable or unreachable
        // file cannot hold back every newer verified file from each bounded pass.
        val deferredNow = synchronized(deferredRows) { deferredRows.toSet() }
        // Vault files leave the vault on their own path once checked (VaultMoves), never through
        // Android's removal prompt, which only knows phone files. They are left out in the query,
        // before the limit, so verified vault rows can never hold back newer phone files.
        val rows = dao.byStatusWithoutPrefix(TransferStatus.VERIFIED.name, VaultMoves.PREFIX, limit + deferredNow.size.coerceAtMost(2_000))
            .filterNot { DriveSaveToPhone.isSave(it.mediaUri) }
            .sortedBy { it.id in deferredNow }
            .take(limit)
        val visibility = if (media.lastScanComplete) MediaAccess.visibility(context) else MediaVisibility.PARTIAL
        val (onPhone, unlisted) = splitForRemoval(
            verified = rows.map { it.mediaUri },
            present = present,
            visibility = visibility,
        )
        markRemoved(unlisted.filter { MediaAccess.isGone(context, android.net.Uri.parse(it)) == true })
        val byUri = rows.associateBy { it.mediaUri }
        val candidates = boundRemovalBatch(onPhone.mapNotNull { byUri[it] }, limit, REMOVAL_BYTES)
        val unchecked = ArrayList<String>()
        var changed = 0
        val matching = candidates.filter { row ->
            val result = removalCheck.check(row)
            synchronized(deferredRows) {
                if (result is Recheck.Unknown) deferredRows += row.id else deferredRows -= row.id
            }
            when (result) {
                Recheck.Match -> true
                is Recheck.Changed -> {
                    changed += dao.keepBothCopies(row.id, result.reason)
                    false
                }
                is Recheck.Unknown -> {
                    unchecked += result.reason
                    false
                }
            }
        }
        val note = removalNote(changed, unchecked)
        if (matching.isEmpty()) return@withContext RemovalBatch(0L, emptyList(), note, unchecked.size)
        removalLock.withLock {
            val now = System.currentTimeMillis()
            openRemovals.entries.filter { now - it.value.openedAtMs > STALE_REMOVAL_MS }.forEach { stale ->
                release(stale.value)
                openRemovals.remove(stale.key)
            }
            // Copies a duplicate cleanup keeps, files a phone trash request is sending and files in
            // another open request stay out. Whatever the Drive fence then refuses is released at once.
            val phoneReserved = phoneFence.beginRemoval(matching.map { it.mediaUri })
            val copyOf = matching.associate { it.mediaUri to it.driveFileId }
            val uris = try {
                fence.beginRemoval(phoneReserved.map { it to copyOf[it] })
            } catch (e: Throwable) {
                phoneFence.endRemoval(phoneReserved)
                throw e
            }
            phoneFence.endRemoval(phoneReserved - uris.toSet())
            if (uris.isEmpty()) return@withLock RemovalBatch(0L, emptyList(), note, unchecked.size)
            val id = nextRemovalId++
            openRemovals[id] = OpenRemoval(uris, uris.mapNotNull { copyOf[it] }, now)
            onOpened(id)
            RemovalBatch(id, uris, note, unchecked.size)
        }
    }

    /** [prepareRemoval]'s files only; the request it opened is ended with [removalFinished]. */
    suspend fun verifiedForRemoval(limit: Int): List<String> = prepareRemoval(limit).uris

    /**
     * The removal request [id] was answered, cancelled or never shown: releases exactly its own
     * reservations (issue #36). Without an id it ends every open request (tests, and a fresh start).
     */
    suspend fun removalFinished(id: Long? = null) {
        removalLock.withLock {
            if (id == null) {
                openRemovals.values.forEach { release(it) }
                openRemovals.clear()
            } else {
                openRemovals.remove(id)?.let { release(it) }
            }
        }
    }

    private suspend fun release(request: OpenRemoval) {
        phoneFence.endRemoval(request.phone)
        fence.endRemoval(request.copies)
    }

    /**
     * Checks [uris] once more right before Android is asked, for a confirmation the user may have
     * left open for a while (issue #2). Returns the files that still match; the rest are handled
     * as in [prepareRemoval] and left out.
     */
    suspend fun recheckBeforeRemoval(uris: List<String>): RemovalBatch = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val rows = uris.chunked(400).flatMap { dao.byMediaUris(it) }
            .filter { it.status == TransferStatus.VERIFIED.name }
            .associateBy { it.mediaUri }
        val unchecked = ArrayList<String>()
        var changed = 0
        val still = uris.filter { uri ->
            val row = rows[uri] ?: return@filter false
            when (val result = removalCheck.check(row)) {
                Recheck.Match -> true
                is Recheck.Changed -> {
                    changed += dao.keepBothCopies(row.id, result.reason)
                    false
                }
                is Recheck.Unknown -> {
                    unchecked += result.reason
                    false
                }
            }
        }
        RemovalBatch(0L, still, removalNote(changed, unchecked))
    }

    /**
     * Android said the request went through. Closes out as removed only the files MediaStore now
     * confirms are gone, and returns them (issue #36): a result delivered after the screen was
     * rebuilt, or an answer Android could not complete, never marks a file removed on its word.
     */
    suspend fun confirmGone(uris: List<String>): List<String> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val gone = uris.filter { MediaAccess.isGone(context, android.net.Uri.parse(it)) == true }
        markRemoved(gone)
        gone
    }

    suspend fun markRemoved(uris: List<String>) {
        uris.chunked(400).forEach { dao.markRemoved(it) }
    }

    companion object {
        /** Bytes read again per removal request: the check reads every file in full. */
        const val REMOVAL_BYTES = 2L * 1024 * 1024 * 1024

        /** A removal request open this long was abandoned (its screen went away unanswered). */
        const val STALE_REMOVAL_MS = 15L * 60 * 1000

        /** One line on what the last check held back, or null when nothing was. */
        internal fun removalNote(changed: Int, unchecked: List<String>): String? {
            val parts = ArrayList<String>()
            if (changed > 0) {
                parts += if (changed == 1) "1 file changed since it was checked, so both copies were kept. It is under Failed with the reason."
                else "$changed files changed since they were checked, so both copies were kept. They are under Failed with the reason."
            }
            if (unchecked.isNotEmpty()) {
                val why = unchecked.distinct().joinToString(" and ")
                parts += if (unchecked.size == 1) "1 file stays on the phone for now: $why."
                else "${unchecked.size} files stay on the phone for now: $why."
            }
            return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
        }

        const val WORK_UPLOAD = "drivelift-upload"
        const val WORK_VERIFY = "drivelift-verify"
        val PENDING = listOf(TransferStatus.QUEUED.name, TransferStatus.UPLOADING.name)
    }
}
