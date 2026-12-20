package com.drivelift.app.feature.editor

/**
 * Undo and redo over whole project states. A committed edit clears redo; an edit that changes
 * nothing adds no entry. A drag is committed once, on release, so it undoes as one step.
 */
data class EditorHistory(
    val current: EditorProject,
    val past: List<EditorProject> = emptyList(),
    val future: List<EditorProject> = emptyList(),
    val lastLabel: String? = null,
) {
    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    /** Records [outcome] if it changed something; a refusal or no change leaves history as it was. */
    fun commit(outcome: EditOutcome): EditorHistory = when (outcome) {
        is EditOutcome.Applied ->
            if (outcome.project == current) {
                this
            } else {
                EditorHistory(outcome.project, (past + current).takeLast(MAX_STEPS), emptyList(), outcome.label)
            }
        else -> this
    }

    fun undo(): EditorHistory =
        if (past.isEmpty()) this else EditorHistory(past.last(), past.dropLast(1), listOf(current) + future, lastLabel)

    fun redo(): EditorHistory =
        if (future.isEmpty()) this else EditorHistory(future.first(), past + current, future.drop(1), lastLabel)

    /** A change that is not an edit (playhead, selection, mark): kept, but not an undo step. */
    fun move(update: (EditorProject) -> EditorProject): EditorHistory = copy(current = update(current))

    companion object {
        const val MAX_STEPS = 100
    }
}
