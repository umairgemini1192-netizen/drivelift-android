package com.drivelift.app.feature.editor

import android.app.Application
import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.feature.cockpit.activities.CockpitStateCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Current state of a background video export job. */
data class ActiveEditorExport(
    val name: String,
    val percent: Int? = null,
    val estimatedBytes: Long = 0L,
    val state: CockpitLiveActivity.TransferState = CockpitLiveActivity.TransferState.ACTIVE,
)

/**
 * Application-scoped manager tracking background video exports so closing the editor never stops
 * or loses progress, and publishing progress onto the Dynamic Island reusing the download pill
 * (`CockpitLiveActivity.TransferActivity` + `DownloadFigures` under [CockpitLiveActivity.ID_EDITOR_EXPORT]).
 */
class EditorExportManager(
    private val app: Application? = null,
    private val coordinatorProvider: () -> CockpitStateCoordinator?,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _active = MutableStateFlow<ActiveEditorExport?>(null)
    val active: StateFlow<ActiveEditorExport?> = _active.asStateFlow()
    private val bgExporter by lazy { app?.let { com.drivelift.app.ui.ClipExporter(it.applicationContext) } }
    private var clearJob: Job? = null
    private var pollJob: Job? = null

    /**
     * Runs an editor export in application scope so closing the editor or player does not stop
     * rendering or interrupt Dynamic Island progress updates.
     */
    internal fun startExport(
        pieces: List<ExportPiece>,
        name: String,
        estimatedBytes: Long,
        layers: ExportLayerPlan? = null,
        dataSourceFactory: androidx.media3.datasource.DataSource.Factory? = null,
        openMediaDataSource: (() -> android.media.MediaDataSource)? = null,
        tempRoot: java.io.File? = null,
        publishTo: ((java.io.File, String, () -> Boolean, () -> Boolean) -> com.drivelift.app.ui.ClipPublishOutcome)? = null,
        exportOptions: ExportOptions? = null,
        onComplete: (com.drivelift.app.ui.ClipResult) -> Unit,
    ): Boolean {
        val exporter = bgExporter ?: return false
        if (exporter.running) return false
        val root = tempRoot ?: java.io.File(app!!.cacheDir, "clips")
        pollJob?.cancel()
        publishProgress(
            name = name,
            percent = null,
            estimatedBytes = estimatedBytes,
            state = CockpitLiveActivity.TransferState.ACTIVE,
        )
        pollJob = scope.launch {
            while (true) {
                delay(POLL_INTERVAL_MS)
                if (!exporter.running) break
                val pct = exporter.progress()
                publishProgress(
                    name = name,
                    percent = pct,
                    estimatedBytes = estimatedBytes,
                    state = CockpitLiveActivity.TransferState.ACTIVE,
                )
            }
        }
        exporter.startPieces(
            pieces = pieces,
            name = name,
            layers = layers,
            dataSourceFactory = dataSourceFactory,
            openMediaDataSource = openMediaDataSource,
            tempRoot = root,
            publishTo = publishTo,
            exportOptions = exportOptions,
        ) { result ->
            pollJob?.cancel()
            pollJob = null
            app?.let { EditorExportService.stop(it) }
            when (result) {
                is com.drivelift.app.ui.ClipResult.Saved ->
                    publishProgress(name, 100, estimatedBytes, CockpitLiveActivity.TransferState.FINISHED)
                is com.drivelift.app.ui.ClipResult.Failed ->
                    publishProgress(name, _active.value?.percent, estimatedBytes, CockpitLiveActivity.TransferState.FAILED)
                com.drivelift.app.ui.ClipResult.Cancelled -> dismiss()
            }
            onComplete(result)
        }
        // Keeps the process alive while the app is in the background, so the export finishes and
        // the island's progress stays true.
        if (exporter.running) app?.let { EditorExportService.start(it, name) }
        return true
    }

    internal fun cancelExport(): Boolean {
        val stopped = bgExporter?.cancel() ?: true
        if (stopped) {
            app?.let { EditorExportService.stop(it) }
            pollJob?.cancel()
            pollJob = null
            dismiss()
        }
        return stopped
    }

    fun publishProgress(
        name: String,
        percent: Int?,
        estimatedBytes: Long,
        state: CockpitLiveActivity.TransferState = CockpitLiveActivity.TransferState.ACTIVE,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        clearJob?.cancel()
        val export = ActiveEditorExport(name, percent?.coerceIn(0, 100), estimatedBytes, state)
        _active.value = export
        val activity = islandActivityFor(export, nowMs)
        coordinatorProvider()?.upsertActivity(activity)
        if (state == CockpitLiveActivity.TransferState.FINISHED || state == CockpitLiveActivity.TransferState.FAILED) {
            clearJob = scope.launch {
                delay(FINISH_LINGER_MS)
                dismiss()
            }
        }
    }

    fun dismiss() {
        clearJob?.cancel()
        clearJob = null
        _active.value = null
        coordinatorProvider()?.removeActivity(CockpitLiveActivity.ID_EDITOR_EXPORT)
    }

    companion object {
        private const val FINISH_LINGER_MS = 4_000L
        private const val POLL_INTERVAL_MS = 250L

        /** Pure mapper producing the island download-pill payload for an editor export. */
        fun islandActivityFor(
            export: ActiveEditorExport,
            nowMs: Long = 0L,
        ): CockpitLiveActivity.TransferActivity {
            val total = export.estimatedBytes.coerceAtLeast(1L)
            val pct = export.percent?.coerceIn(0, 100)
            val done = when {
                export.state == CockpitLiveActivity.TransferState.FINISHED -> total
                pct != null -> (total * pct / 100L).coerceIn(0L, total)
                else -> 0L
            }
            val fraction = when {
                export.state == CockpitLiveActivity.TransferState.FINISHED -> 1f
                pct != null -> pct / 100f
                else -> null
            }
            val subtitle = when (export.state) {
                CockpitLiveActivity.TransferState.ACTIVE -> if (pct != null) "Exporting $pct%" else "Exporting"
                CockpitLiveActivity.TransferState.CHECKING -> "Saving video"
                CockpitLiveActivity.TransferState.PAUSED -> "Paused"
                CockpitLiveActivity.TransferState.FAILED -> "Export failed"
                CockpitLiveActivity.TransferState.FINISHED -> "Exported"
            }
            return CockpitLiveActivity.TransferActivity(
                id = CockpitLiveActivity.ID_EDITOR_EXPORT,
                title = export.name,
                subtitle = subtitle,
                speedText = "",
                progressFraction = fraction,
                isDesktopDrop = false,
                // Matches ID_DOWNLOAD so tapping the island opens DriveLift rather than Stop Drop.
                canStop = false,
                activeCount = 1,
                updatedAtMs = nowMs,
                download = CockpitLiveActivity.DownloadFigures(
                    bytesDone = done,
                    bytesTotal = total,
                    bytesPerSecond = 0L,
                    secondsLeft = -1L,
                    reading = pct == null && export.state == CockpitLiveActivity.TransferState.ACTIVE,
                    direction = CockpitLiveActivity.TransferDirection.UP,
                    status = export.state,
                ),
            )
        }
    }
}
