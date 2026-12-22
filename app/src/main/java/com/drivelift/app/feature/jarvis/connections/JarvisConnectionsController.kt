package com.drivelift.app.feature.jarvis.connections

import com.drivelift.app.feature.jarvis.records.ActionRecordResult
import com.drivelift.app.feature.jarvis.records.ActionRecordState
import com.drivelift.app.feature.jarvis.records.ActionRecordStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thrown (wrapped in [Result.failure]) when a network operation is refused before starting
 * because its feature switch is off or Privacy mode is active.
 */
class JarvisNetworkBlockedException(
    val feature: JarvisConnectionFeature,
    val privacyMode: Boolean,
    message: String = if (privacyMode) {
        "Blocked: Privacy mode is active."
    } else {
        "Blocked: ${feature.title} is switched off."
    },
) : IllegalStateException(message)

/**
 * Thrown (wrapped in [Result.failure]) when an in-flight network operation is cancelled
 * because its feature switch was turned off or Privacy mode was turned on.
 */
class JarvisNetworkCancelledException(
    val feature: JarvisConnectionFeature,
    val uncertain: Boolean,
    message: String = if (uncertain) STOPPED_MAY_HAVE_BEEN_SENT else STOPPED_CLEANLY,
) : CancellationException(message) {
    companion object {
        const val STOPPED_MAY_HAVE_BEEN_SENT = "stopped, may have been sent"
        const val STOPPED_CLEANLY = "stopped"
    }
}

/**
 * Scope passed to guarded network operations so they can mark the moment a request
 * crosses the boundary where it may already have been sent on the wire.
 */
class JarvisRequestScope internal constructor(
    private val uncertainFlag: AtomicBoolean,
) {
    fun markDispatched() {
        uncertainFlag.set(true)
    }

    internal fun isUncertain(): Boolean = uncertainFlag.get()
}

/**
 * Single source of truth for JARVIS network feature switches, Privacy mode,
 * mid-flight cancellation, no-retry enforcement, and honest action logging.
 */
class JarvisConnectionsController(
    private val store: JarvisConnectionsStore,
    private val actionRecords: ActionRecordStore? = null,
) {
    private val stateLock = Any()
    private val _state = MutableStateFlow(
        JarvisConnectionsState(privacyMode = true, enabledFeatures = emptySet()),
    )
    val state: StateFlow<JarvisConnectionsState> = _state.asStateFlow()

    private val _storageError = MutableStateFlow<String?>(null)
    val storageError: StateFlow<String?> = _storageError.asStateFlow()

    init {
        try {
            _state.value = store.load()
        } catch (e: Exception) {
            _state.value = JarvisConnectionsState(
                privacyMode = true,
                enabledFeatures = emptySet(),
            )
            _storageError.value = e.message?.takeIf { it.isNotBlank() }
                ?: "Unable to load connections settings."
        }
    }

    fun clearStorageError() {
        _storageError.value = null
    }

    private data class ActiveRequest(
        val token: String,
        val feature: JarvisConnectionFeature,
        val job: Job,
        val uncertain: AtomicBoolean,
        val cancelledByRevocation: AtomicBoolean,
        val onCancel: () -> Unit,
    )

    private val activeRequests = ConcurrentHashMap<String, ActiveRequest>()

    fun isNetworkAllowed(feature: JarvisConnectionFeature): Boolean =
        _state.value.isNetworkAllowed(feature)

    fun setFeatureEnabled(feature: JarvisConnectionFeature, enabled: Boolean) {
        applyStateChange(
            restricting = !enabled,
            cancelActive = { cancelActiveForFeature(feature) },
        ) { current ->
            val nextSet = if (enabled) {
                current.enabledFeatures + feature
            } else {
                current.enabledFeatures - feature
            }
            current.copy(enabledFeatures = nextSet)
        }
    }

    fun setPrivacyMode(enabled: Boolean) {
        applyStateChange(
            restricting = enabled,
            cancelActive = ::cancelAllActive,
        ) { current ->
            current.copy(privacyMode = enabled)
        }
    }

    private fun applyStateChange(
        restricting: Boolean,
        cancelActive: () -> Unit = {},
        transform: (JarvisConnectionsState) -> JarvisConnectionsState,
    ) {
        synchronized(stateLock) {
            val updated = transform(_state.value)
            if (restricting) {
                _state.value = updated
                cancelActive()
                tryPersist(updated)
            } else if (tryPersist(updated)) {
                _state.value = updated
            }
        }
    }

    private fun tryPersist(state: JarvisConnectionsState): Boolean {
        return try {
            store.save(state)
            _storageError.value = null
            true
        } catch (e: Exception) {
            _storageError.value = e.message?.takeIf { it.isNotBlank() }
                ?: "Unable to save connections settings."
            false
        }
    }

    /**
     * Executes a single guarded network operation for [feature].
     *
     * - If [feature] is off or Privacy mode is on, returns [Result.failure] with
     *   [JarvisNetworkBlockedException] without invoking [block].
     * - If [feature] is switched off or Privacy mode is turned on while [block] is running,
     *   the operation is cancelled immediately, [onCancel] is invoked, and any uncertain
     *   request is logged in [ActionRecordStore] with `"stopped, may have been sent"`.
     */
    suspend fun <T> execute(
        actionId: String,
        actionTypeId: String,
        feature: JarvisConnectionFeature,
        summary: String,
        undoable: Boolean = false,
        onCancel: () -> Unit = {},
        block: suspend JarvisRequestScope.() -> Result<T>,
    ): Result<T> {
        val snapshot = _state.value
        if (!snapshot.isNetworkAllowed(feature)) {
            return Result.failure(
                JarvisNetworkBlockedException(
                    feature = feature,
                    privacyMode = snapshot.privacyMode,
                ),
            )
        }

        val parentJob = currentCoroutineContext()[Job]
        val requestJob = Job(parentJob)
        val token = UUID.randomUUID().toString()
        val uncertain = AtomicBoolean(false)
        val cancelledByRevocation = AtomicBoolean(false)
        val active = ActiveRequest(
            token = token,
            feature = feature,
            job = requestJob,
            uncertain = uncertain,
            cancelledByRevocation = cancelledByRevocation,
            onCancel = onCancel,
        )
        activeRequests[token] = active

        // Re-check after registering so a concurrent toggle cannot slip past.
        val afterRegister = _state.value
        if (!afterRegister.isNetworkAllowed(feature)) {
            activeRequests.remove(token)
            requestJob.cancel()
            return Result.failure(
                JarvisNetworkBlockedException(
                    feature = feature,
                    privacyMode = afterRegister.privacyMode,
                ),
            )
        }

        val scope = JarvisRequestScope(uncertain)
        return try {
            withContext(requestJob) {
                scope.block()
            }
        } catch (e: CancellationException) {
            if (cancelledByRevocation.get()) {
                val wasUncertain = uncertain.get()
                val reason = if (wasUncertain) {
                    JarvisNetworkCancelledException.STOPPED_MAY_HAVE_BEEN_SENT
                } else {
                    JarvisNetworkCancelledException.STOPPED_CLEANLY
                }
                logFailure(
                    actionId = actionId,
                    actionTypeId = actionTypeId,
                    summary = summary,
                    undoable = undoable,
                    reason = reason,
                )
                Result.failure(
                    JarvisNetworkCancelledException(
                        feature = feature,
                        uncertain = wasUncertain,
                        message = reason,
                    ),
                )
            } else {
                throw e
            }
        } finally {
            activeRequests.remove(token)
            requestJob.cancel()
        }
    }

    /**
     * Executes a guarded network operation with bounded retries for recoverable failures
     * (such as offline [IOException]).
     *
     * Never retries when [feature] is blocked, when Privacy mode is on, or when the
     * in-flight operation was cancelled by switching the feature off or turning Privacy mode on.
     */
    suspend fun <T> executeWithRetry(
        actionIdPrefix: String,
        actionTypeId: String,
        feature: JarvisConnectionFeature,
        summary: String,
        undoable: Boolean = false,
        maxAttempts: Int = 3,
        isRecoverable: (Throwable) -> Boolean = { it is IOException },
        onCancel: () -> Unit = {},
        block: suspend JarvisRequestScope.(attempt: Int) -> Result<T>,
    ): Result<T> {
        val attempts = maxAttempts.coerceAtLeast(1)
        var lastResult: Result<T>? = null
        for (attempt in 1..attempts) {
            if (!isNetworkAllowed(feature)) {
                val privacy = _state.value.privacyMode
                return Result.failure(
                    JarvisNetworkBlockedException(feature = feature, privacyMode = privacy),
                )
            }
            val attemptActionId = if (attempts == 1) actionIdPrefix else "$actionIdPrefix#attempt-$attempt"
            val result = execute(
                actionId = attemptActionId,
                actionTypeId = actionTypeId,
                feature = feature,
                summary = summary,
                undoable = undoable,
                onCancel = onCancel,
                block = { block(attempt) },
            )
            lastResult = result
            if (result.isSuccess) return result

            val error = result.exceptionOrNull()
            if (error is JarvisNetworkBlockedException || error is JarvisNetworkCancelledException) {
                return result
            }
            if (error == null || !isRecoverable(error)) {
                return result
            }
            if (!isNetworkAllowed(feature)) {
                val privacy = _state.value.privacyMode
                return Result.failure(
                    JarvisNetworkBlockedException(feature = feature, privacyMode = privacy),
                )
            }
        }
        return lastResult ?: Result.failure(IllegalStateException("No attempts executed"))
    }

    fun activeRequestCount(feature: JarvisConnectionFeature? = null): Int =
        if (feature == null) activeRequests.size else activeRequests.values.count { it.feature == feature }

    private fun cancelActiveForFeature(feature: JarvisConnectionFeature) {
        for (entry in activeRequests.values) {
            if (entry.feature == feature) {
                cancelEntry(entry)
            }
        }
    }

    private fun cancelAllActive() {
        for (entry in activeRequests.values) {
            cancelEntry(entry)
        }
    }

    private fun cancelEntry(entry: ActiveRequest) {
        if (entry.cancelledByRevocation.compareAndSet(false, true)) {
            runCatching { entry.onCancel() }
            val wasUncertain = entry.uncertain.get()
            entry.job.cancel(
                JarvisNetworkCancelledException(
                    feature = entry.feature,
                    uncertain = wasUncertain,
                ),
            )
        }
    }

    private fun logFailure(
        actionId: String,
        actionTypeId: String,
        summary: String,
        undoable: Boolean,
        reason: String,
    ) {
        val store = actionRecords ?: return
        val firstAttempt = store.propose(
            actionId = actionId,
            actionTypeId = actionTypeId,
            summary = summary,
            undoable = undoable,
        )
        val targetId = when (firstAttempt) {
            is ActionRecordResult.Success -> actionId
            is ActionRecordResult.DuplicateActionId -> {
                val uniqueId = "$actionId-${UUID.randomUUID()}"
                val retry = store.propose(
                    actionId = uniqueId,
                    actionTypeId = actionTypeId,
                    summary = summary,
                    undoable = undoable,
                )
                if (retry !is ActionRecordResult.Success) return
                uniqueId
            }
            else -> return
        }
        store.transition(
            actionId = targetId,
            toState = ActionRecordState.FAILED,
            failureReason = reason,
        )
    }
}
