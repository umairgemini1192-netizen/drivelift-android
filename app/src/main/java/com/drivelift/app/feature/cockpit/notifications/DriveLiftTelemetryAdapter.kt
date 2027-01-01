package com.drivelift.app.feature.cockpit.notifications

import com.drivelift.app.data.TransferDao
import com.drivelift.app.data.TransferStatus
import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.feature.cockpit.activities.CockpitStateCoordinator
import com.drivelift.app.feature.cockpit.hardware.CockpitUnits
import com.drivelift.app.feature.cockpit.widget.CockpitLauncherContract
import com.drivelift.app.feature.desktopdrop.controller.DesktopDropController
import com.drivelift.app.feature.desktopdrop.model.DesktopDropSnapshot
import com.drivelift.app.feature.desktopdrop.model.DropTransferStatus
import com.drivelift.app.feature.desktopdrop.model.PeerApprovalStatus
import com.drivelift.app.feature.desktopdrop.model.ServerStatus
import com.drivelift.app.feature.desktopdrop.model.TransferDirection
import com.drivelift.app.feature.savelink.SaveProgress
import com.drivelift.app.transfer.LiveProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class DriveLiftTelemetrySummary(
    val isDesktopDropRunning: Boolean = false,
    val isDropAvailable: Boolean = true,
    val connectedPeerName: String? = null,
    val desktopDropSpeedBytesPerSec: Long = 0L,
    val desktopDropActiveCount: Int = 0,
    val desktopDropUrl: String? = null,
    val desktopDropPairingCode: String? = null,
    val desktopDropUploadBytesPerSec: Long = 0L,
    val desktopDropDownloadBytesPerSec: Long = 0L,
    val desktopDropSentCount: Int = 0,
    val desktopDropReceivedCount: Int = 0,
    val uploadPhase: LiveProgress.Phase = LiveProgress.Phase.IDLE,
    val uploadFileName: String = "",
    val uploadFraction: Float = 0f,
    val uploadSpeedBytesPerSec: Long = 0L,
    val queuedCount: Int = 0,
    val verifiedCount: Int = 0,
    val statusHeadline: String = "Ready",
)

/**
 * Strictly read-only telemetry adapter observing Desktop Drop, Drive Upload [LiveProgress],
 * and Room transfer counts without modifying any underlying engine.
 */
class DriveLiftTelemetryAdapter(
    private val desktopDropController: DesktopDropController,
    private val transferDao: TransferDao,
    private val coordinator: CockpitStateCoordinator,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val onTransferProgress: (TransferSignal) -> Unit = {},
    /** Whether the owner has paused the uploads. */
    private val paused: StateFlow<Boolean> = MutableStateFlow(false),
    private val isWifiOnly: () -> Boolean = { false },
    /** Whether the cooling heat hold is active. */
    private val heatHold: StateFlow<Boolean> = MutableStateFlow(false),
    /** Called when pending and uploaded counts reach zero (clears mobile_once). */
    private val onQueueEmpty: () -> Unit = {},
) {
    private val _summary = MutableStateFlow(DriveLiftTelemetrySummary())

    @Volatile
    private var uploadSignal = TransferSignal.IDLE

    @Volatile
    private var downloadSignal = TransferSignal.IDLE

    // Declared before init: the collector below may run at once on another thread.
    private data class UploadQueueBytes(
        val settled: Long,
        val pending: Long,
        val failedCount: Int,
        val uploadingId: Long?,
    )

    private val uploadTracker = UploadBatchTracker()

    /** When the upload and the download that are on their way began, for "1.5 GB in 8 min" at the end. */
    private var uploadBeganAtMs: Long? = null
    private var downloadBeganAtMs: Long? = null
    private var failureLeaves: kotlinx.coroutines.Job? = null
    private var downloadId = -1L
    private var savedInRun = 0L
    private var downloadLeaves: kotlinx.coroutines.Job? = null

    @Volatile
    private var lastUpload: Pair<LiveProgress.State, UploadQueueBytes>? = null
    private var uploadRecheck: kotlinx.coroutines.Job? = null
    val summary: StateFlow<DriveLiftTelemetrySummary> = _summary.asStateFlow()

    init {
        scope.launch {
            val pauseState = combine(paused, heatHold) { p, h -> p to h }
            combine(
                desktopDropController.snapshot,
                LiveProgress.state,
                transferDao.observeLedger(),
                SaveProgress.state,
                pauseState,
            ) { dropSnap, liveState, counts, saveState, _ ->
                val countsByStatus = counts.associateBy { it.status }
                val queued = (countsByStatus[TransferStatus.QUEUED.name]?.count ?: 0) +
                    (countsByStatus[TransferStatus.UPLOADING.name]?.count ?: 0)
                val uploaded = countsByStatus[TransferStatus.UPLOADED.name]?.count ?: 0
                val verified = countsByStatus[TransferStatus.VERIFIED.name]?.count ?: 0
                if (queued + uploaded == 0) onQueueEmpty()
                fun bytes(status: TransferStatus) = countsByStatus[status.name]?.bytes ?: 0L
                val queue = UploadQueueBytes(
                    settled = bytes(TransferStatus.UPLOADED) + bytes(TransferStatus.VERIFIED) +
                        bytes(TransferStatus.REMOVED) + bytes(TransferStatus.SAVED),
                    pending = bytes(TransferStatus.QUEUED) + bytes(TransferStatus.UPLOADING),
                    failedCount = countsByStatus[TransferStatus.FAILED.name]?.count ?: 0,
                    uploadingId = countsByStatus[TransferStatus.UPLOADING.name]?.uploadingId?.takeIf { it >= 0L },
                )
                Triple(buildSummary(dropSnap, liveState, queued, verified), saveState, liveState to queue)
            }.collect { (next, saveState, upload) ->
                _summary.value = next
                lastUpload = upload
                publishLiveActivities(next)
                publishUpload(upload.first, upload.second)
                publishDownload(saveState)
            }
        }
    }

    fun stopDesktopDrop() {
        desktopDropController.stopServer("Stopped from Cockpit")
    }

    fun seedSummaryForTest(summary: DriveLiftTelemetrySummary) {
        _summary.value = summary
    }

    private fun buildSummary(
        dropSnap: DesktopDropSnapshot,
        live: LiveProgress.State,
        queuedCount: Int,
        verifiedCount: Int,
    ): DriveLiftTelemetrySummary {
        val dropRunning = dropSnap.status == ServerStatus.RUNNING || dropSnap.status == ServerStatus.STARTING
        val peerName = dropSnap.peers
            .firstOrNull { it.status == PeerApprovalStatus.APPROVED }
            ?.deviceLabel
            ?: dropSnap.pendingApproval?.deviceLabel
        val uploadFraction = if (live.total > 0L) {
            (live.sent.toFloat() / live.total.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val headline = when {
            dropRunning && dropSnap.activeTransferCount > 0 ->
                "Drop ${formatCompactRate(dropSnap.aggregateSpeedBytesPerSec)}"
            dropRunning ->
                peerName?.let { "Drop: $it" } ?: "Drop listening"
            live.phase == LiveProgress.Phase.UPLOADING ->
                "Uploading ${(uploadFraction * 100).toInt()}%"
            live.phase == LiveProgress.Phase.DOWNLOADING ->
                "Saving ${(uploadFraction * 100).toInt()}%"
            live.phase == LiveProgress.Phase.VERIFYING ->
                "Verifying copy"
            live.phase == LiveProgress.Phase.RETRY_WAIT ->
                "Retry waiting"
            queuedCount > 0 ->
                "$queuedCount queued"
            else ->
                "Ready"
        }
        val dropAvailable = dropRunning ||
            dropSnap.mode == com.drivelift.app.feature.desktopdrop.model.ConnectivityMode.DIRECT_HOTSPOT ||
            dropSnap.status != ServerStatus.ERROR
        val pairingCode = dropSnap.pendingApproval?.matchCode?.takeIf { it.isNotBlank() }
            ?: dropSnap.peers.firstOrNull { it.status == PeerApprovalStatus.APPROVED }
                ?.matchCode?.takeIf { it.isNotBlank() }
        val dropUploadSpeed = dropSnap.transfers
            .filter { it.status == DropTransferStatus.ACTIVE && it.direction == TransferDirection.PHONE_TO_PC }
            .sumOf { it.speedBytesPerSec }
        val dropDownloadSpeed = dropSnap.transfers
            .filter { it.status == DropTransferStatus.ACTIVE && it.direction == TransferDirection.PC_TO_PHONE }
            .sumOf { it.speedBytesPerSec }
        val sentCount = dropSnap.transfers.count {
            it.status == DropTransferStatus.COMPLETED && it.direction == TransferDirection.PHONE_TO_PC
        }
        val receivedCount = dropSnap.transfers.count {
            it.status == DropTransferStatus.COMPLETED && it.direction == TransferDirection.PC_TO_PHONE
        }
        return DriveLiftTelemetrySummary(
            isDesktopDropRunning = dropRunning,
            isDropAvailable = dropAvailable,
            connectedPeerName = peerName,
            desktopDropSpeedBytesPerSec = dropSnap.aggregateSpeedBytesPerSec,
            desktopDropActiveCount = dropSnap.activeTransferCount,
            desktopDropUrl = dropSnap.dropUrl?.takeIf { it.isNotBlank() }
                ?: dropSnap.bookmarkUrl?.takeIf { it.isNotBlank() },
            desktopDropPairingCode = pairingCode,
            desktopDropUploadBytesPerSec = dropUploadSpeed,
            desktopDropDownloadBytesPerSec = dropDownloadSpeed,
            desktopDropSentCount = sentCount,
            desktopDropReceivedCount = receivedCount,
            uploadPhase = live.phase,
            uploadFileName = live.name,
            uploadFraction = uploadFraction,
            uploadSpeedBytesPerSec = live.bytesPerSec,
            queuedCount = queuedCount,
            verifiedCount = verifiedCount,
            statusHeadline = headline,
        )
    }

    private fun publishLiveActivities(summary: DriveLiftTelemetrySummary) {
        val now = clock()
        if (summary.isDesktopDropRunning) {
            val activeLabel = if (summary.desktopDropActiveCount > 0) {
                "${summary.desktopDropActiveCount} active"
            } else {
                "Waiting for transfer"
            }
            coordinator.upsertActivity(
                CockpitLiveActivity.TransferActivity(
                    id = CockpitLiveActivity.ID_DESKTOP_DROP,
                    title = summary.connectedPeerName ?: "Desktop Drop",
                    subtitle = activeLabel,
                    speedText = if (summary.desktopDropSpeedBytesPerSec > 0L) {
                        formatCompactRate(summary.desktopDropSpeedBytesPerSec)
                    } else {
                        "LAN ready"
                    },
                    progressFraction = null,
                    isDesktopDrop = true,
                    canStop = true,
                    activeCount = summary.desktopDropActiveCount.coerceAtLeast(1),
                    updatedAtMs = now,
                ),
            )
        } else {
            coordinator.removeActivity(CockpitLiveActivity.ID_DESKTOP_DROP)
        }
    }

    /**
     * Shows uploads to Drive on the island with the same pill as a download: percent, time left,
     * size left and total, and the speed (owner report, 19 December 2026), coloured by its state.
     */
    @Synchronized
    private fun publishUpload(live: LiveProgress.State, queue: UploadQueueBytes) {
        val figures = uploadTracker.update(live, queue.settled, queue.pending, queue.failedCount, clock(), queue.uploadingId)
        uploadRecheck?.cancel()
        uploadTracker.nextCheckAtMs?.let { at ->
            uploadRecheck = scope.launch {
                kotlinx.coroutines.delay((at - clock()).coerceAtLeast(0L) + 50L)
                lastUpload?.let { (l, q) -> publishUpload(l, q) }
            }
        }
        val activity = uploadActivityFor(live, figures, clock())
        if (activity == null) {
            coordinator.removeActivity(CockpitLiveActivity.ID_TRANSFER)
            tellStandstill()
        } else {
            coordinator.upsertActivity(activity)
            if (uploadBeganAtMs == null && figures?.status == CockpitLiveActivity.TransferState.ACTIVE) uploadBeganAtMs = clock()
            failureLeaves?.cancel()
            val isOver = !uploadTracker.isOpen
            uploadSignal = signalForActivity(activity, uploadBeganAtMs, isOver)
            if (isOver) uploadBeganAtMs = null
        }
        emitCombinedTransferProgress()
    }

    /**
     * The island has nothing to show. The launcher's ball keeps an upload that stands still, because it has room to say why:
     * the owner paused it, or it waits for a network. One that failed stays there long enough to press "Try again".
     */
    private fun tellStandstill() {
        val last = uploadSignal
        val runs = last.state == CockpitLauncherContract.STATE_ACTIVE
        when {
            runs && last.stop == CockpitLauncherContract.STOP_FAILED -> if (failureLeaves?.isActive != true) {
                failureLeaves = scope.launch {
                    kotlinx.coroutines.delay(FAILURE_STAYS_MS)
                    uploadSignal = TransferSignal.IDLE
                    emitCombinedTransferProgress()
                }
            }
            runs && uploadTracker.isOpen -> {
                val userPaused = paused.value
                val holdOnly = !userPaused && heatHold.value
                uploadSignal = last.copy(
                    stop = if (userPaused || holdOnly) CockpitLauncherContract.STOP_PAUSED else CockpitLauncherContract.STOP_WAITING,
                    hold = if (holdOnly) CockpitLauncherContract.HOLD_HEAT else null,
                    isForWifi = isWifiOnly(),
                    phase = null,
                )
            }
            else -> {
                uploadSignal = TransferSignal.IDLE
                uploadBeganAtMs = null
            }
        }
    }

    /**
     * Shows a file being saved through the Downloader on the island, with its size left, total size,
     * time left and speed, and takes it off once the worker resets [SaveProgress.state].
     */
    @Synchronized
    private fun publishDownload(state: SaveProgress.State) {
        val activity = downloadActivityFor(state, clock())
        if (activity == null) {
            coordinator.removeActivity(CockpitLiveActivity.ID_DOWNLOAD)
            if (downloadSignal.state == CockpitLauncherContract.STATE_ACTIVE) finishDownload()
        } else {
            coordinator.upsertActivity(activity)
            downloadLeaves?.cancel()
            if (downloadBeganAtMs == null) downloadBeganAtMs = clock()
            downloadId = state.id
            downloadSignal = signalForActivity(activity, downloadBeganAtMs)
        }
        emitCombinedTransferProgress()
    }

    /**
     * The worker only stops telling. A file that arrived whole is saved, and the launcher shows that for a moment, unless
     * the next file of the same run follows at once: then all of them end together.
     */
    private fun finishDownload() {
        // This is called again with every other news until the wait is over.
        if (downloadLeaves?.isActive == true) return
        val saved = SaveProgress.lastSaved?.takeIf { it.id == downloadId }
        if (saved == null) {
            downloadSignal = TransferSignal.IDLE
            downloadBeganAtMs = null
            savedInRun = 0L
            return
        }
        savedInRun += saved.bytes
        downloadLeaves = scope.launch {
            kotlinx.coroutines.delay(NEXT_FILE_WAIT_MS)
            tellDownload(
                TransferSignal(
                    CockpitLauncherContract.STATE_DONE,
                    100,
                    bytesTotal = savedInRun,
                    secondsTaken = downloadBeganAtMs?.let { ((clock() - it) / 1_000L).coerceAtLeast(1L) } ?: -1L,
                ),
            )
            downloadBeganAtMs = null
            savedInRun = 0L
            kotlinx.coroutines.delay(UploadBatchTracker.FINISHED_HOLD_MS)
            tellDownload(TransferSignal.IDLE)
        }
    }

    @Synchronized
    private fun tellDownload(signal: TransferSignal) {
        downloadSignal = signal
        emitCombinedTransferProgress()
    }

    private fun signalForActivity(activity: CockpitLiveActivity.TransferActivity, beganAtMs: Long?, isOver: Boolean = false): TransferSignal {
        val pct = ((activity.progressFraction ?: 0f) * 100f).toInt().coerceIn(0, 100)
        val figures = activity.download
        val active = TransferSignal(
            CockpitLauncherContract.STATE_ACTIVE,
            pct,
            isUpload = figures?.direction == CockpitLiveActivity.TransferDirection.UP,
            bytesLeft = figures?.bytesLeft ?: -1L,
            bytesTotal = figures?.bytesTotal ?: -1L,
        )
        return when (figures?.status) {
            CockpitLiveActivity.TransferState.FINISHED -> active.copy(
                state = CockpitLauncherContract.STATE_DONE,
                percent = 100,
                secondsTaken = beganAtMs?.let { ((clock() - it) / 1_000L).coerceAtLeast(1L) } ?: -1L,
            )
            CockpitLiveActivity.TransferState.ACTIVE -> if (figures.isStill) {
                active.copy(stop = CockpitLauncherContract.STOP_WAITING)
            } else {
                active.copy(bytesPerSecond = figures.bytesPerSecond, secondsLeft = figures.secondsLeft)
            }
            CockpitLiveActivity.TransferState.CHECKING -> active.copy(phase = CockpitLauncherContract.PHASE_CHECKING)
            // Of a batch that goes on, one file that failed is not the end. When it is over, the ball stays where the batch
            // came to. One of which nothing was seen before has no place on the ball.
            CockpitLiveActivity.TransferState.FAILED -> when {
                isOver -> uploadSignal.takeIf { it.state == CockpitLauncherContract.STATE_ACTIVE }
                    ?.copy(stop = CockpitLauncherContract.STOP_FAILED, filesFailed = uploadTracker.failed) ?: TransferSignal.IDLE
                activity.progressFraction == null -> uploadSignal.takeIf { it.state == CockpitLauncherContract.STATE_ACTIVE } ?: TransferSignal.IDLE
                else -> active
            }
            CockpitLiveActivity.TransferState.PAUSED ->
                if (activity.progressFraction != null) active.copy(stop = CockpitLauncherContract.STOP_WAITING) else TransferSignal.IDLE
            null -> if (activity.progressFraction != null) active else TransferSignal.IDLE
        }
    }

    private fun emitCombinedTransferProgress() {
        val up = uploadSignal
        val down = downloadSignal
        onTransferProgress(
            when {
                up.state == CockpitLauncherContract.STATE_ACTIVE -> up
                down.state == CockpitLauncherContract.STATE_ACTIVE -> down
                up.state == CockpitLauncherContract.STATE_DONE -> up
                down.state == CockpitLauncherContract.STATE_DONE -> down
                else -> TransferSignal.IDLE
            },
        )
    }

    companion object {
        /** So long the next file of a run may take to begin. */
        private const val NEXT_FILE_WAIT_MS = 600L

        /** So long the launcher's ball offers to try again. */
        private const val FAILURE_STAYS_MS = 30_000L

        /** The island activity for [state], or null when nothing is being saved. */
        fun downloadActivityFor(state: SaveProgress.State, nowMs: Long): CockpitLiveActivity.TransferActivity? {
            if (state.id < 0L) return null
            val figures = CockpitLiveActivity.DownloadFigures(
                bytesDone = state.bytes.coerceAtLeast(0L),
                bytesTotal = state.total,
                bytesPerSecond = state.bytesPerSecond.coerceAtLeast(0L),
                secondsLeft = state.secondsLeft,
                reading = state.reading,
                isStill = state.isStill,
            )
            val percent = figures.fraction?.let { "${(it * 100).toInt()}%" }
            return CockpitLiveActivity.TransferActivity(
                id = CockpitLiveActivity.ID_DOWNLOAD,
                title = state.name.ifBlank { "Download" },
                subtitle = if (state.reading) {
                    "Reading the link"
                } else {
                    listOfNotNull(percent, state.folder.takeIf { it.isNotBlank() }?.let { "to $it" })
                        .joinToString(" ")
                        .ifBlank { "Downloading" }
                },
                speedText = if (figures.bytesPerSecond > 0L) formatCompactRate(figures.bytesPerSecond) else "",
                progressFraction = figures.fraction,
                isDesktopDrop = false,
                canStop = false,
                updatedAtMs = nowMs,
                download = figures,
            )
        }

        /** The island activity for an upload batch, or null when there is nothing to show. */
        fun uploadActivityFor(
            live: LiveProgress.State,
            figures: CockpitLiveActivity.DownloadFigures?,
            nowMs: Long,
        ): CockpitLiveActivity.TransferActivity? {
            figures ?: return null
            val percent = figures.fraction?.let { "${(it * 100).toInt()}%" }
            val subtitle = when (figures.status) {
                CockpitLiveActivity.TransferState.FINISHED -> "Uploaded to Drive"
                CockpitLiveActivity.TransferState.FAILED -> "A file could not upload"
                CockpitLiveActivity.TransferState.PAUSED -> "Waiting to retry"
                CockpitLiveActivity.TransferState.CHECKING -> "Checking size and MD5"
                CockpitLiveActivity.TransferState.ACTIVE -> listOfNotNull(percent, "to Drive").joinToString(" ")
            }
            return CockpitLiveActivity.TransferActivity(
                id = CockpitLiveActivity.ID_TRANSFER,
                title = live.name.ifBlank { "Drive upload" },
                subtitle = subtitle,
                speedText = if (figures.bytesPerSecond > 0L) formatCompactRate(figures.bytesPerSecond) else percent.orEmpty(),
                progressFraction = figures.fraction,
                isDesktopDrop = false,
                canStop = false,
                activeCount = 1,
                updatedAtMs = nowMs,
                download = figures,
            )
        }

        fun formatCompactRate(bytesPerSec: Long): String {
            if (bytesPerSec <= 0L) return "0 KB/s"
            // Decimal units, as in CockpitUnits: 1 KB/s = 1,000 B/s, 1 MB/s = 1,000,000 B/s.
            val mb = bytesPerSec.toDouble() / CockpitUnits.BYTES_PER_MB
            return if (mb >= 1.0) String.format(java.util.Locale.US, "%.1f MB/s", mb)
            else "${CockpitUnits.wholeKilobytes(bytesPerSec).coerceAtLeast(1L)} KB/s"
        }
    }
}
