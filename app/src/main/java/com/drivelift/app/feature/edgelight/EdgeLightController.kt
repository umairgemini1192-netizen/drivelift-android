package com.drivelift.app.feature.edgelight

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.ui.HeatWarningTracker
import com.drivelift.app.feature.editor.ActiveEditorExport
import com.drivelift.app.feature.savelink.SaveProgress
import com.drivelift.app.transfer.LiveProgress
import com.drivelift.app.ui.LightFillStatus
import com.drivelift.app.ui.MotionLevel
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.motionLevelOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Coordinates Edge Light state strictly from existing app flows with zero new polling:
 * - [LiveProgress.state] for uploads and Save-to-Phone downloads
 * - [SaveProgress.state] for link downloads
 * - [editorExportFlow] for active video exports (`EditorExportManager.active`)
 * - [batteryDetailsFlow] fed through [HeatWarningTracker] (40.0 C enter / 39.0 C clear)
 */
class EdgeLightController(
    private val context: Context,
    private val prefs: EdgeLightPrefs,
    private val batteryDetailsFlow: StateFlow<BatteryDetails>,
    private val editorExportFlow: StateFlow<ActiveEditorExport?>,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    /** Wake screen for alerts; returns true when it turned the screen on. */
    private val wakeScreen: suspend (dndQuiet: Boolean) -> Boolean = { dnd ->
        EdgeLightWaker(context).wakeIfAllowed(enabled = true, dndQuiet = dnd)
    },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val heatTracker = HeatWarningTracker()
    private val _state = MutableStateFlow(EdgeLightState())
    val state: StateFlow<EdgeLightState> = _state.asStateFlow()

    private var lastSource = EdgeLightSource.NONE
    private var sourceStartedAtMs = 0L
    private var finishStartedAtMs = 0L
    private var lastActiveStatus = LightFillStatus.RUNNING
    private var lastActiveProgress = 0f
    private var finishing = false
    private var previewUntilMs = 0L
    private var finishJob: Job? = null
    private var sweepJob: Job? = null
    private var motionLevel = MotionLevel.FULL
    private var motionReadAtMs: Long? = null
    private var screenInteractive = true
    private var started = false
    private var lastBaseCandidate: Candidate? = null

    private data class ActiveCall(val color: androidx.compose.ui.graphics.Color, val startedAtMs: Long)
    private data class PendingSweep(val color: androidx.compose.ui.graphics.Color, val expiresAtMs: Long)
    private val activeCalls = LinkedHashMap<String, ActiveCall>()
    private val seenMessages = LinkedHashMap<String, Long>()
    private var activeSweepColor: androidx.compose.ui.graphics.Color? = null
    private var sweepStartedAtMs = 0L
    private var pendingSweep: PendingSweep? = null

    private data class Candidate(
        val source: EdgeLightSource,
        val progress: Float,
        val status: LightFillStatus,
    )

    fun start() {
        if (started) return
        started = true
        screenInteractive = readInteractive()
        scope.launch {
            combine(
                prefs.state,
                LiveProgress.state,
                SaveProgress.state,
                editorExportFlow,
                batteryDetailsFlow,
            ) { settings, live, save, export, battery ->
                resolveCandidate(settings, live, save, export, battery)
            }.collect { candidate ->
                lastBaseCandidate = candidate
                applyCandidate(candidate)
            }
        }
        // The noise behind the smoke takes a moment to work out. Do it once, off the main thread and
        // only when the edge light is switched on, so the first light does not stutter.
        scope.launch(Dispatchers.Default) {
            prefs.state.first { it.masterEnabled }
            EdgeSmokeTile.argb
        }
    }

    fun triggerPreview() {
        val now = clockMs()
        previewUntilMs = now + Tokens.EdgeLight.PREVIEW_MS
        lastSource = EdgeLightSource.PREVIEW
        sourceStartedAtMs = now
        finishing = false
        finishStartedAtMs = 0L
        finishJob?.cancel()
        val still = holdsStill(EdgeLightSource.PREVIEW, now)
        _state.value = EdgeLightState(
            active = true,
            phase = computeEdgeLightPhase(0L, finishing = false, finishElapsedMs = 0L, stillMode = still),
            source = EdgeLightSource.PREVIEW,
            progress = 0.72f,
            status = LightFillStatus.RUNNING,
            color = edgeLightColorFor(EdgeLightSource.PREVIEW, LightFillStatus.RUNNING, prefs.state.value),
            startedAtMs = now,
            stillMode = still,
        )
        finishJob = scope.launch {
            delay((previewUntilMs - now).coerceAtLeast(100L))
            if (lastSource == EdgeLightSource.PREVIEW) {
                previewUntilMs = 0L
                applyCandidate(null)
            }
        }
    }

    fun onScreenInteractiveChanged(interactive: Boolean, nowMs: Long = clockMs()) {
        screenInteractive = interactive
        if (!interactive) {
            _state.value = EdgeLightState()
            return
        }
        val pending = pendingSweep
        pendingSweep = null
        if (pending != null && nowMs <= pending.expiresAtMs && activeCalls.isEmpty()) {
            startMessageSweep(pending.color, nowMs)
        } else if (activeCalls.isNotEmpty()) {
            publishCallPulse(nowMs)
        } else {
            applyCandidate(lastBaseCandidate)
        }
    }

    /** Starts a continuous call pulse until [onCallEndedOrAnswered] or [onAllCallsCleared]. */
    fun onIncomingCall(
        notificationKey: String,
        callerName: String?,
        dndQuiet: Boolean,
        nowMs: Long = clockMs(),
    ) {
        val settings = prefs.state.value
        if (!settings.masterEnabled || !settings.forCalls || dndQuiet) return
        val color = resolveMessageColor(
            packageName = "",
            senderName = callerName,
            personColors = settings.personColors,
            fallbackColor = edgeLightColorFor(EdgeLightSource.CALL, LightFillStatus.RUNNING, settings),
        )
        activeCalls[notificationKey] = ActiveCall(color = color, startedAtMs = nowMs)
        sweepJob?.cancel()
        activeSweepColor = null
        if (screenInteractive) {
            publishCallPulse(nowMs)
        } else if (settings.wakeForAlerts) {
            scope.launch { wakeScreen(dndQuiet) }
        }
    }

    fun onCallEndedOrAnswered(notificationKey: String, nowMs: Long = clockMs()) {
        if (activeCalls.remove(notificationKey) == null) return
        if (activeCalls.isNotEmpty()) {
            if (screenInteractive) publishCallPulse(nowMs)
        } else {
            lastSource = EdgeLightSource.NONE
            applyCandidate(lastBaseCandidate)
        }
    }

    fun onAllCallsCleared() {
        if (activeCalls.isEmpty()) return
        activeCalls.clear()
        lastSource = EdgeLightSource.NONE
        applyCandidate(lastBaseCandidate)
    }

    /**
     * Triggers one edge sweep in the person's custom color or sending app color, then clears.
     * With the screen off it wakes the display only when Wake screen for alerts is on (and the
     * phone is not face down, in a pocket or on Do Not Disturb); otherwise it holds a short 1.5 s
     * grace window in case the phone's own Wake screen for notifications turns the lock screen on.
     */
    fun onMessagePosted(
        notificationKey: String,
        packageName: String,
        senderName: String?,
        postTimeMs: Long,
        dndQuiet: Boolean,
        nowMs: Long = clockMs(),
    ) {
        val settings = prefs.state.value
        if (!settings.masterEnabled || !settings.forMessages || dndQuiet) return
        if (seenMessages[notificationKey] == postTimeMs) return
        seenMessages[notificationKey] = postTimeMs
        while (seenMessages.size > 64) {
            val firstKey = seenMessages.keys.firstOrNull() ?: break
            seenMessages.remove(firstKey)
        }
        if (activeCalls.isNotEmpty()) return
        val color = resolveMessageColor(
            packageName = packageName,
            senderName = senderName,
            personColors = settings.personColors,
            fallbackColor = settings.messageColor?.color ?: appColorForPackage(packageName),
        )
        if (!screenInteractive) {
            if (settings.wakeForAlerts) {
                // The screen turns on a moment later; keep the sweep until it does.
                pendingSweep = PendingSweep(color = color, expiresAtMs = nowMs + Tokens.EdgeLight.WAKE_HOLD_MS)
                scope.launch { if (!wakeScreen(dndQuiet)) pendingSweep = null }
            } else {
                pendingSweep = PendingSweep(color = color, expiresAtMs = nowMs + Tokens.EdgeLight.SCREEN_WAKE_GRACE_MS)
            }
            return
        }
        startMessageSweep(color, nowMs)
    }

    private fun publishCallPulse(nowMs: Long) {
        val call = activeCalls.values.lastOrNull() ?: return
        val still = holdsStill(EdgeLightSource.CALL, nowMs)
        val elapsed = (nowMs - call.startedAtMs).coerceAtLeast(0L)
        lastSource = EdgeLightSource.CALL
        sourceStartedAtMs = call.startedAtMs
        finishing = false
        _state.value = EdgeLightState(
            active = true,
            phase = EdgeLightPhase.CALL_PULSE,
            source = EdgeLightSource.CALL,
            progress = 1f,
            status = LightFillStatus.RUNNING,
            color = call.color,
            startedAtMs = call.startedAtMs,
            phaseElapsedMs = elapsed,
            elapsedMs = elapsed,
            stillMode = still,
        )
    }

    private fun startMessageSweep(color: androidx.compose.ui.graphics.Color, nowMs: Long) {
        val still = holdsStill(EdgeLightSource.MESSAGE, nowMs)
        activeSweepColor = color
        sweepStartedAtMs = nowMs
        sweepJob?.cancel()
        _state.value = EdgeLightState(
            active = true,
            phase = EdgeLightPhase.MESSAGE_SWEEP,
            source = EdgeLightSource.MESSAGE,
            progress = 1f,
            status = LightFillStatus.RUNNING,
            color = color,
            startedAtMs = nowMs,
            stillMode = still,
        )
        sweepJob = scope.launch {
            delay(if (still) 600L else Tokens.EdgeLight.MESSAGE_SWEEP_MS)
            if (activeSweepColor != null) {
                activeSweepColor = null
                if (activeCalls.isNotEmpty() && screenInteractive) {
                    publishCallPulse(clockMs())
                } else {
                    lastSource = EdgeLightSource.NONE
                    applyCandidate(lastBaseCandidate)
                }
            }
        }
    }

    /**
     * The light as it is at [nowMs]. Called for every frame, so [state] itself changes only when the
     * phase or the still picture does; the elapsed times are in the returned snapshot alone.
     */
    fun refreshPhase(nowMs: Long = clockMs()): EdgeLightState {
        val current = _state.value
        if (!current.active) return current
        val still = holdsStill(current.source, nowMs)
        if (current.phase == EdgeLightPhase.CALL_PULSE) {
            val elapsed = (nowMs - current.startedAtMs).coerceAtLeast(0L)
            return publish(current, current.copy(phaseElapsedMs = elapsed, elapsedMs = elapsed, stillMode = still))
        }
        if (current.phase == EdgeLightPhase.MESSAGE_SWEEP) {
            val elapsed = (nowMs - sweepStartedAtMs).coerceAtLeast(0L)
            if (elapsed >= Tokens.EdgeLight.MESSAGE_SWEEP_MS) {
                activeSweepColor = null
                if (activeCalls.isNotEmpty() && screenInteractive) {
                    publishCallPulse(nowMs)
                } else {
                    lastSource = EdgeLightSource.NONE
                    _state.value = EdgeLightState()
                }
                return _state.value
            }
            return publish(current, current.copy(phaseElapsedMs = elapsed, elapsedMs = elapsed, stillMode = still))
        }
        val elapsed = (nowMs - sourceStartedAtMs).coerceAtLeast(0L)
        val finElapsed = if (finishing) (nowMs - finishStartedAtMs).coerceAtLeast(0L) else 0L
        val nextPhase = computeEdgeLightPhase(elapsed, finishing, finElapsed, still)
        if (nextPhase == EdgeLightPhase.IDLE) {
            finishing = false
            lastSource = EdgeLightSource.NONE
            _state.value = EdgeLightState()
            return _state.value
        }
        return publish(
            current,
            current.copy(
                phase = nextPhase,
                phaseElapsedMs = if (finishing) finElapsed else edgeLightPhaseElapsedMs(nextPhase, elapsed, still),
                elapsedMs = elapsed,
                stillMode = still,
            ),
        )
    }

    private fun publish(current: EdgeLightState, next: EdgeLightState): EdgeLightState {
        if (next.phase != current.phase || next.stillMode != current.stillMode) _state.value = next
        return next
    }

    /** Battery Saver went on or off: the smoke on screen stops, or drifts again, at once. */
    fun onMotionSettingsChanged(nowMs: Long = clockMs()) {
        motionReadAtMs = null
        refreshPhase(nowMs)
    }

    private fun resolveCandidate(
        settings: EdgeLightSettings,
        live: LiveProgress.State,
        save: SaveProgress.State,
        export: ActiveEditorExport?,
        battery: BatteryDetails,
    ): Candidate? {
        val isHot = heatTracker.update(battery.temperatureTenthsC)
        if (!settings.masterEnabled) return null
        if (settings.forHeat && isHot) {
            return Candidate(EdgeLightSource.HEAT, 1f, LightFillStatus.FAILED)
        }
        if (settings.forExports && export != null) {
            val status = when (export.state.name) {
                "FAILED" -> LightFillStatus.FAILED
                "PAUSED" -> LightFillStatus.PAUSED
                "FINISHED" -> LightFillStatus.DONE
                else -> LightFillStatus.RUNNING
            }
            val pct = export.percent?.let { it / 100f } ?: 0.25f
            return Candidate(EdgeLightSource.EXPORT, normalizeEdgeProgress(pct), status)
        }
        if (settings.forUploads && live.phase == LiveProgress.Phase.UPLOADING) {
            val frac = if (live.total > 0L) live.sent.toFloat() / live.total else 0.15f
            return Candidate(EdgeLightSource.UPLOAD, normalizeEdgeProgress(frac), LightFillStatus.RUNNING)
        }
        if (settings.forDownloads && live.phase == LiveProgress.Phase.DOWNLOADING) {
            val frac = if (live.total > 0L) live.sent.toFloat() / live.total else 0.15f
            return Candidate(EdgeLightSource.DOWNLOAD, normalizeEdgeProgress(frac), LightFillStatus.RUNNING)
        }
        if (settings.forDownloads && (save.id >= 0L || save.reading)) {
            val frac = if (save.total > 0L) save.bytes.toFloat() / save.total else 0.15f
            return Candidate(EdgeLightSource.DOWNLOAD, normalizeEdgeProgress(frac), LightFillStatus.RUNNING)
        }
        if ((settings.forUploads || settings.forDownloads) && live.phase == LiveProgress.Phase.RETRY_WAIT) {
            return Candidate(lastSource.takeIf { it != EdgeLightSource.NONE } ?: EdgeLightSource.UPLOAD, lastActiveProgress, LightFillStatus.WAITING)
        }
        return null
    }

    private fun applyCandidate(candidate: Candidate?) {
        val now = clockMs()
        if (previewUntilMs > now || activeCalls.isNotEmpty() || activeSweepColor != null) return
        if (!screenInteractive) {
            _state.value = EdgeLightState()
            return
        }
        val still = holdsStill(candidate?.source ?: lastSource, now)
        if (candidate != null) {
            val isNew = candidate.source != lastSource || finishing || !_state.value.active
            if (isNew) {
                sourceStartedAtMs = now
                lastSource = candidate.source
            }
            finishing = false
            finishStartedAtMs = 0L
            finishJob?.cancel()
            lastActiveStatus = candidate.status
            lastActiveProgress = candidate.progress
            val elapsed = (now - sourceStartedAtMs).coerceAtLeast(0L)
            val phase = computeEdgeLightPhase(elapsed, finishing = false, finishElapsedMs = 0L, stillMode = still)
            _state.value = EdgeLightState(
                active = true,
                phase = phase,
                source = candidate.source,
                progress = candidate.progress,
                status = candidate.status,
                color = edgeLightColorFor(candidate.source, candidate.status, prefs.state.value),
                startedAtMs = sourceStartedAtMs,
                phaseElapsedMs = edgeLightPhaseElapsedMs(phase, elapsed, still),
                elapsedMs = elapsed,
                stillMode = still,
            )
        } else if (lastSource != EdgeLightSource.NONE && _state.value.active && !finishing) {
            if (still) {
                lastSource = EdgeLightSource.NONE
                _state.value = EdgeLightState()
                return
            }
            finishing = true
            finishStartedAtMs = now
            val color = edgeLightColorFor(lastSource, LightFillStatus.DONE, prefs.state.value)
            _state.value = _state.value.copy(
                active = true,
                phase = EdgeLightPhase.CLOSE_AND_FADE,
                progress = 1f,
                status = LightFillStatus.DONE,
                color = color,
                phaseElapsedMs = 0L,
                elapsedMs = (now - sourceStartedAtMs).coerceAtLeast(0L),
            )
            finishJob?.cancel()
            finishJob = scope.launch {
                delay(Tokens.EdgeLight.CLOSE_FADE_MS)
                if (finishing) {
                    finishing = false
                    lastSource = EdgeLightSource.NONE
                    _state.value = EdgeLightState()
                }
            }
        } else if (candidate == null && lastSource == EdgeLightSource.NONE && !finishing && _state.value.active) {
            // A call or message light that just ended with nothing else running: turn it off,
            // so a call pulse never keeps glowing after the call is answered or ends.
            _state.value = EdgeLightState()
        }
    }

    private fun readInteractive(): Boolean = runCatching {
        context.getSystemService(PowerManager::class.java)?.isInteractive ?: true
    }.getOrDefault(true)

    /** [edgeLightHoldsStill] for [source]; the phone's settings are read at most once a second. */
    private fun holdsStill(source: EdgeLightSource, nowMs: Long): Boolean {
        val readAt = motionReadAtMs
        if (readAt == null || nowMs < readAt || nowMs - readAt >= Tokens.EdgeLight.MOTION_RECHECK_MS) {
            motionLevel = readMotionLevel()
            motionReadAtMs = nowMs
        }
        return edgeLightHoldsStill(motionLevel, source)
    }

    private fun readMotionLevel(): MotionLevel = runCatching {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
        val power = context.getSystemService(PowerManager::class.java)
        motionLevelOf(
            reducedMotion = scale == 0f,
            batterySaver = power?.isPowerSaveMode == true,
            thermalStatus = runCatching { power?.currentThermalStatus }.getOrNull() ?: 0,
        )
    }.getOrDefault(MotionLevel.FULL)
}
