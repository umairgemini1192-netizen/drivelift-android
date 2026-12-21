package com.drivelift.app.feature.editor

/**
 * How the preview player walks the main strip: one slot per clip, and for a gap left by Lift one
 * or more stand-in slots that play a stretch of a source muted, behind black, so the timing stays
 * exact without the player needing a real gap (stage 3).
 */
data class EditorSlot(
    /** The clip shown, or null for a gap. */
    val clipId: String?,
    val startUs: Long,
    val durationUs: Long,
    val uri: String,
    val sourceInUs: Long,
    val sourceOutUs: Long,
    val speedHundredths: Int = 100,
    /** A speed ramp (stage 5c): the preview walks the same steps as the timeline and the export. */
    val ramp: SpeedRamp = SpeedRamp.NONE,
) {
    val isGap: Boolean get() = clipId == null

    /** The slot's constant-speed steps; one step without a ramp. */
    val steps: List<SpeedStep> by lazy { EditorRamps.steps(sourceOutUs - sourceInUs, speedHundredths, ramp) }

    /** The speed to play at [positionMs], the player's place inside the slot (source time from its in point), in hundredths. */
    fun speedAt(positionMs: Long): Int =
        if (ramp == SpeedRamp.NONE) speedHundredths else EditorRamps.speedAt(steps, positionMs * 1000L)
    val endUs: Long get() = startUs + durationUs

    /** The player's item id: the clip's id, or "gap@" and the start for a gap. */
    val itemId: String get() = clipId ?: "$GAP_PREFIX$startUs"

    companion object {
        const val GAP_PREFIX = "gap@"
    }
}

object EditorPlayback {

    /** The main strip as slots in time order, gaps filled with muted, hidden stand-ins. */
    fun slots(project: EditorProject): List<EditorSlot> {
        val clips = project.mainTrack.clips.sortedBy { it.startUs }
        // Any clip's video can stand in for a gap, a layer's too when the main strip is empty.
        val filler = (clips + project.tracks.flatMap { it.clips }).firstNotNullOfOrNull { project.mediaById(it.mediaId) }
            ?: return emptyList()
        val out = ArrayList<EditorSlot>()
        var cursor = 0L
        for (c in clips) {
            val media = project.mediaById(c.mediaId) ?: continue
            if (c.startUs > cursor) out += gap(filler, cursor, c.startUs - cursor)
            out += EditorSlot(c.id, c.startUs, c.durationUs, media.uri, c.sourceInUs, c.sourceOutUs, c.speedHundredths, c.ramp)
            cursor = c.endUs
        }
        // A layer that runs past the main strip plays over black to the end, as the export does (Codex P2).
        if (project.durationUs > cursor) out += gap(filler, cursor, project.durationUs - cursor)
        return out
    }

    /** A gap as stand-ins no longer than the filler video, each starting at its start. */
    private fun gap(filler: EditorMedia, startUs: Long, lengthUs: Long): List<EditorSlot> {
        val piece = filler.durationUs.coerceAtLeast(EditorEdits.MIN_CLIP_US)
        val out = ArrayList<EditorSlot>()
        var at = startUs
        var left = lengthUs
        while (left > 0L) {
            val take = minOf(left, piece)
            out += EditorSlot(null, at, take, filler.uri, 0L, take)
            at += take
            left -= take
        }
        return out
    }

    /** The slot index and the millisecond inside it (source time) for sequence time [us]. */
    fun locate(slots: List<EditorSlot>, us: Long): Pair<Int, Long> {
        if (slots.isEmpty()) return 0 to 0L
        val index = slots.indexOfFirst { us < it.endUs }.let { if (it < 0) slots.size - 1 else it }
        val slot = slots[index]
        val inside = (us - slot.startUs).coerceIn(0L, (slot.durationUs - 1L).coerceAtLeast(0L))
        val sourceInside = (if (slot.ramp == SpeedRamp.NONE) inside * slot.speedHundredths / 100 else EditorRamps.sourceOffsetAt(slot.steps, inside))
            .coerceIn(0L, (slot.sourceOutUs - slot.sourceInUs - 1L).coerceAtLeast(0L))
        return index to sourceInside / 1000L
    }

    /** Sequence time for the player at [positionMs] (source time) inside the item [itemId]; null if unknown. */
    fun sequenceTime(slots: List<EditorSlot>, itemId: String?, positionMs: Long): Long? {
        val slot = slots.firstOrNull { it.itemId == itemId } ?: return null
        val inside = positionMs.coerceAtLeast(0L) * 1000L
        val timelineOffset = if (slot.ramp == SpeedRamp.NONE) inside * 100 / slot.speedHundredths else EditorRamps.timelineOffsetAt(slot.steps, inside)
        return (slot.startUs + timelineOffset).coerceAtMost(slot.endUs)
    }
}
