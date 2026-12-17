package com.drivelift.app.feature.jarvis.records

/**
 * Lifecycle state of a JARVIS action record.
 *
 * Every action transitions honestly through these states:
 * - [PROPOSED] -> [WAITING], [DONE], or [FAILED]
 * - [WAITING] -> [DONE] or [FAILED]
 * - [DONE] -> [UNDONE] (only when [ActionRecord.undoable] is true)
 * - [FAILED] and [UNDONE] are terminal states.
 */
enum class ActionRecordState(val wireValue: String) {
    PROPOSED("proposed"),
    WAITING("waiting"),
    DONE("done"),
    FAILED("failed"),
    UNDONE("undone"),
    ;

    fun canTransitionTo(next: ActionRecordState): Boolean = when (this) {
        PROPOSED -> next == WAITING || next == DONE || next == FAILED
        WAITING -> next == DONE || next == FAILED
        DONE -> next == UNDONE
        FAILED -> false
        UNDONE -> false
    }

    companion object {
        fun fromWireValue(value: String): ActionRecordState? =
            entries.firstOrNull { it.wireValue == value }
    }
}

/**
 * Immutable snapshot of one JARVIS action in the local action log.
 */
data class ActionRecord(
    val actionId: String,
    val actionTypeId: String,
    val state: ActionRecordState,
    val summary: String,
    val undoable: Boolean,
    val undoDetails: String,
    val failureReason: String? = null,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
)

/**
 * Result of creating or transitioning an [ActionRecord] in [ActionRecordStore].
 */
sealed interface ActionRecordResult {
    data class Success(val record: ActionRecord) : ActionRecordResult

    data class DuplicateActionId(val actionId: String) : ActionRecordResult

    data class InvalidInput(val reason: String) : ActionRecordResult

    data class NotFound(val actionId: String) : ActionRecordResult

    data class InvalidTransition(
        val actionId: String,
        val from: ActionRecordState,
        val to: ActionRecordState,
    ) : ActionRecordResult

    data class NotUndoable(
        val actionId: String,
        val undoDetails: String,
    ) : ActionRecordResult
}

/**
 * Thrown when existing encrypted action records cannot be opened or decoded.
 * Existing ciphertext on disk is never overwritten when this occurs.
 */
class ActionRecordStorageException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)
