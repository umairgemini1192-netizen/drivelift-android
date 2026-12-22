package com.drivelift.app.feature.editor

/** Per-sample verdict from on-device pose + person segmentation across all 4 rotations. */
enum class FramePersonVerdict {
    PERSON,
    EMPTY,
    UNSURE_KEEP,
}

/** Transient in-memory sample at a timeline timestamp; never written to disk or drafts. */
data class PersonSample(
    val timelineUs: Long,
    val verdict: FramePersonVerdict,
)

/** Live-adjustable thresholds for previewing and removing parts without a person. */
data class PersonFilterSettings(
    val minGapUs: Long = DEFAULT_MIN_GAP_US,
    val paddingUs: Long = DEFAULT_PADDING_US,
) {
    companion object {
        const val DEFAULT_MIN_GAP_US = 1_000_000L
        const val DEFAULT_PADDING_US = 300_000L
        const val DEFAULT_SAMPLE_STEP_US = 500_000L
        const val MIN_GAP_US = 500_000L
        const val MAX_GAP_US = 5_000_000L
        const val MIN_PADDING_US = 0L
        const val MAX_PADDING_US = 1_500_000L
    }
}

/**
 * Pure range solver and atomic Undo-able cut command for "keep only parts where a person is
 * visible" (PR 8). When unsure (`UNSURE_KEEP`), frames are always kept. Nothing is persisted.
 */
object EditorPersonRanges {
    /**
     * Computes contiguous [TimeRange] spans where every sample was strictly [FramePersonVerdict.EMPTY],
     * keeping [PersonFilterSettings.paddingUs] around adjacent kept regions and dropping spans
     * shorter than [PersonFilterSettings.minGapUs].
     */
    fun computeEmptyRanges(
        samples: List<PersonSample>,
        durationUs: Long,
        settings: PersonFilterSettings = PersonFilterSettings(),
    ): List<TimeRange> {
        if (samples.isEmpty() || durationUs <= 0L) return emptyList()
        val sorted = samples.sortedBy { it.timelineUs }
        val pad = settings.paddingUs.coerceAtLeast(0L)
        val minGap = settings.minGapUs.coerceAtLeast(EditorEdits.MIN_CLIP_US)
        val raw = ArrayList<TimeRange>()
        var runStart: Long? = null
        var runStartIndex = -1
        for (i in sorted.indices) {
            val s = sorted[i]
            val empty = s.verdict == FramePersonVerdict.EMPTY
            if (empty && runStart == null) {
                runStart = s.timelineUs.coerceIn(0L, durationUs)
                runStartIndex = i
            } else if (!empty && runStart != null) {
                val end = s.timelineUs.coerceIn(runStart, durationUs)
                val paddedStart = if (runStartIndex > 0) runStart + pad else runStart
                val paddedEnd = end - pad
                if (paddedEnd > paddedStart) raw += TimeRange(paddedStart, paddedEnd)
                runStart = null
                runStartIndex = -1
            }
        }
        if (runStart != null) {
            val paddedStart = if (runStartIndex > 0) runStart + pad else runStart
            if (durationUs > paddedStart) raw += TimeRange(paddedStart, durationUs)
        }
        return raw.filter { it.durationUs >= minGap }
    }

    /**
     * Cuts all [emptyRanges] from [project]'s main strip with ripple delete as a single
     * [EditOutcome.Applied] so one Undo restores everything verbatim.
     */
    fun removeEmptyRanges(project: EditorProject, emptyRanges: List<TimeRange>): EditOutcome {
        val track = project.mainTrack
        if (track.locked) {
            return EditOutcome.Refused("Track ${track.id} is locked. Unlock it to change it.")
        }
        val merged = mergeRanges(emptyRanges, project.durationUs)
        if (merged.isEmpty()) return EditOutcome.NoChange
        var current = project
        var changed = false
        for (range in merged.sortedByDescending { it.startUs }) {
            when (val step = EditorEdits.deleteRange(current, track.id, range, ripple = true)) {
                is EditOutcome.Applied -> {
                    current = step.project
                    changed = true
                }
                is EditOutcome.Refused -> return step
                EditOutcome.NoChange -> Unit
            }
        }
        if (!changed) return EditOutcome.NoChange
        if (current.mainTrack.clips.isEmpty()) {
            return EditOutcome.Refused("No person was found in the clip. Nothing was removed.")
        }
        val fitted = current.copy(
            playheadUs = current.playheadUs.coerceIn(0L, current.durationUs),
            transitions = EditorLooks.fitTransitions(current),
        )
        return EditOutcome.Applied(fitted, "Remove parts without a person")
    }

    private fun mergeRanges(ranges: List<TimeRange>, durationUs: Long): List<TimeRange> {
        val valid = ranges
            .map { TimeRange(it.startUs.coerceIn(0L, durationUs), it.endUs.coerceIn(0L, durationUs)) }
            .filter { it.durationUs >= EditorEdits.MIN_CLIP_US }
            .sortedBy { it.startUs }
        if (valid.isEmpty()) return emptyList()
        val out = ArrayList<TimeRange>()
        var cur = valid.first()
        for (i in 1 until valid.size) {
            val next = valid[i]
            if (next.startUs <= cur.endUs) {
                cur = TimeRange(cur.startUs, maxOf(cur.endUs, next.endUs))
            } else {
                out += cur
                cur = next
            }
        }
        out += cur
        return out
    }
}
