package com.drivelift.app.feature.editor

/**
 * Stage 3 of the video editor: the fine edits a professional editor expects, as pure functions in
 * the same style as [EditorEdits] (an applied project, an explained refusal, or no change).
 *
 * - Roll moves the cut between two touching clips: one gets longer, the other shorter, the
 *   timeline keeps its length.
 * - Slip changes which part of the source a clip shows, without moving or resizing it.
 * - Slide moves a clip between its neighbours: the clip keeps its content and length, the clip
 *   before and the clip after give and take time.
 * - Groups, markers, snapping and the target track.
 */
object EditorFineEdits {

    private const val MIN = EditorEdits.MIN_CLIP_US

    private fun lockedReason(track: EditorTrack): String = "Track ${track.id} is locked. Unlock it to change it."

    /** Sequence time to source time for a clip at its own speed (exact at normal speed). */
    private fun sourceDelta(clip: EditorClip, sequenceDeltaUs: Long): Long = sequenceDeltaUs * clip.speedHundredths / 100

    // --- Roll ----------------------------------------------------------------------------------

    /**
     * Moves the cut at [cutUs] on [trackId] by [deltaUs]: the clip before it ends later (or
     * earlier) and the clip after it starts later (or earlier) in its source. Both must keep at
     * least the minimum length and stay inside their videos. The timeline keeps its length.
     */
    fun roll(project: EditorProject, trackId: String, cutUs: Long, deltaUs: Long): EditOutcome {
        if (deltaUs == 0L) return EditOutcome.NoChange
        val track = project.track(trackId) ?: return EditOutcome.Refused("That track is gone.")
        val left = track.clips.firstOrNull { it.endUs == cutUs }
        val right = track.clips.firstOrNull { it.startUs == cutUs }
        if (left == null || right == null) return EditOutcome.Refused("Roll needs two clips that touch at the cut.")
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val leftMedia = project.mediaById(left.mediaId) ?: return EditOutcome.Refused("A clip's video is offline.")
        val rightMedia = project.mediaById(right.mediaId) ?: return EditOutcome.Refused("A clip's video is offline.")
        val newLeftOut = left.sourceOutUs + sourceDelta(left, deltaUs)
        val newRightIn = right.sourceInUs + sourceDelta(right, deltaUs)
        when {
            newLeftOut > leftMedia.durationUs -> return EditOutcome.Refused("The clip before the cut has no more video after its Out.")
            newRightIn < 0L -> return EditOutcome.Refused("The clip after the cut has no more video before its In.")
            newLeftOut - left.sourceInUs < MIN || right.sourceOutUs - newRightIn < MIN ->
                return EditOutcome.Refused("A clip can't get shorter than one frame.")
        }
        if (newRightIn > rightMedia.durationUs) return EditOutcome.Refused("The clip after the cut has no more video.")
        val newLeft = left.copy(sourceOutUs = newLeftOut)
        // The right clip starts exactly where the left one now ends, and its end stays put.
        val newRight = right.copy(sourceInUs = newRightIn, startUs = newLeft.endUs)
        val clips = track.clips.map { if (it.id == left.id) newLeft else if (it.id == right.id) newRight else it }
        return EditOutcome.Applied(project.withTrack(track.copy(clips = clips)).copy(playheadUs = newLeft.endUs), "Roll")
    }

    // --- Slip ----------------------------------------------------------------------------------

    /** Shows a later (positive) or earlier part of the source in the same place and length. */
    fun slip(project: EditorProject, clipId: String, deltaSourceUs: Long): EditOutcome {
        if (deltaSourceUs == 0L) return EditOutcome.NoChange
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val media = project.mediaById(clip.mediaId) ?: return EditOutcome.Refused("This clip's video is offline.")
        val inUs = clip.sourceInUs + deltaSourceUs
        val outUs = clip.sourceOutUs + deltaSourceUs
        if (inUs < 0L) return EditOutcome.Refused("There is no more video before this clip's In.")
        if (outUs > media.durationUs) return EditOutcome.Refused("There is no more video after this clip's Out.")
        val slipped = clip.copy(sourceInUs = inUs, sourceOutUs = outUs)
        val clips = track.clips.map { if (it.id == clipId) slipped else it }
        return EditOutcome.Applied(project.withTrack(track.copy(clips = clips)).copy(selectedClipIds = setOf(clipId)), "Slip")
    }

    // --- Slide ---------------------------------------------------------------------------------

    /**
     * Moves a clip by [deltaUs] between its neighbours. A touching clip before it ends later or
     * earlier by the same amount; a touching clip after it starts later or earlier in its source.
     * Without a touching neighbour the clip moves into the gap on that side, never over a clip.
     */
    fun slide(project: EditorProject, clipId: String, deltaUs: Long): EditOutcome {
        if (deltaUs == 0L) return EditOutcome.NoChange
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val others = track.clips.filterNot { it.id == clipId }
        val left = others.firstOrNull { it.endUs == clip.startUs }
        val right = others.firstOrNull { it.startUs == clip.endUs }
        var newLeft: EditorClip? = null
        var newRight: EditorClip? = null
        var start = clip.startUs + deltaUs
        if (left != null) {
            val media = project.mediaById(left.mediaId) ?: return EditOutcome.Refused("A clip's video is offline.")
            val out = left.sourceOutUs + sourceDelta(left, deltaUs)
            if (out > media.durationUs) return EditOutcome.Refused("The clip before has no more video to fill the space.")
            if (out - left.sourceInUs < MIN) return EditOutcome.Refused("The clip before can't get shorter than one frame.")
            newLeft = left.copy(sourceOutUs = out)
            start = newLeft.endUs
        } else {
            val before = others.filter { it.endUs <= clip.startUs }.maxOfOrNull { it.endUs } ?: 0L
            if (start < before) return EditOutcome.Refused("There is no room before this clip.")
        }
        val moved = clip.copy(startUs = start)
        if (right != null) {
            val media = project.mediaById(right.mediaId) ?: return EditOutcome.Refused("A clip's video is offline.")
            val inUs = right.sourceInUs + sourceDelta(right, moved.endUs - clip.endUs)
            if (inUs < 0L) return EditOutcome.Refused("The clip after has no more video to fill the space.")
            if (right.sourceOutUs - inUs < MIN) return EditOutcome.Refused("The clip after can't get shorter than one frame.")
            if (inUs > media.durationUs) return EditOutcome.Refused("The clip after has no more video.")
            newRight = right.copy(sourceInUs = inUs, startUs = moved.endUs)
        } else {
            val after = others.filter { it.startUs >= clip.endUs }.minOfOrNull { it.startUs }
            if (after != null && moved.endUs > after) return EditOutcome.Refused("There is no room after this clip.")
        }
        val clips = track.clips.map {
            when (it.id) {
                clipId -> moved
                newLeft?.id -> newLeft
                newRight?.id -> newRight
                else -> it
            }
        }
        return EditOutcome.Applied(
            project.withTrack(track.copy(clips = clips)).copy(selectedClipIds = setOf(clipId)),
            "Slide",
        )
    }

    // --- Groups --------------------------------------------------------------------------------

    /** The clips that go with [clipIds]: each one's whole group. */
    fun withGroups(project: EditorProject, clipIds: Set<String>): Set<String> {
        val groups = clipIds.mapNotNull { project.clip(it)?.groupId }.toSet()
        if (groups.isEmpty()) return clipIds
        return clipIds + project.tracks.flatMap { t -> t.clips.filter { it.groupId in groups }.map { it.id } }
    }

    /** Puts the selected clips (two or more) in one new group. */
    fun group(project: EditorProject, clipIds: Set<String>): EditOutcome {
        val clips = clipIds.mapNotNull { project.clip(it) }
        if (clips.size < 2) return EditOutcome.Refused("Select two or more clips to group them.")
        project.tracks.firstOrNull { t -> t.locked && t.clips.any { it.id in clipIds } }?.let {
            return EditOutcome.Refused(lockedReason(it))
        }
        val groupId = "g${project.nextSerial}"
        val result = project.tracks.fold(project) { p, t ->
            if (t.clips.none { it.id in clipIds }) p else p.withTrack(t.copy(clips = t.clips.map { if (it.id in clipIds) it.copy(groupId = groupId) else it }))
        }
        return EditOutcome.Applied(result.copy(nextSerial = project.nextSerial + 1, selectedClipIds = clipIds), "Group")
    }

    /** Takes the selected clips' groups apart. */
    fun ungroup(project: EditorProject, clipIds: Set<String>): EditOutcome {
        val groups = clipIds.mapNotNull { project.clip(it)?.groupId }.toSet()
        if (groups.isEmpty()) return EditOutcome.NoChange
        project.tracks.firstOrNull { t -> t.locked && t.clips.any { it.groupId in groups } }?.let {
            return EditOutcome.Refused(lockedReason(it))
        }
        val result = project.tracks.fold(project) { p, t ->
            if (t.clips.none { it.groupId in groups }) p else p.withTrack(t.copy(clips = t.clips.map { if (it.groupId in groups) it.copy(groupId = null) else it }))
        }
        return EditOutcome.Applied(result, "Ungroup")
    }

    // --- Markers -------------------------------------------------------------------------------

    /** Adds a marker at [atUs], numbered in order; a marker already there changes nothing. */
    fun addMarker(project: EditorProject, atUs: Long, label: String? = null): EditOutcome {
        val at = atUs.coerceIn(0L, project.durationUs)
        if (project.markers.any { it.timeUs == at }) return EditOutcome.NoChange
        val marker = EditorMarker("k${project.nextSerial}", at, label ?: "Marker ${project.markers.size + 1}")
        return EditOutcome.Applied(
            project.copy(markers = (project.markers + marker).sortedBy { it.timeUs }, nextSerial = project.nextSerial + 1),
            "Add marker",
        )
    }

    fun removeMarker(project: EditorProject, markerId: String): EditOutcome {
        if (project.markers.none { it.id == markerId }) return EditOutcome.NoChange
        return EditOutcome.Applied(project.copy(markers = project.markers.filterNot { it.id == markerId }), "Remove marker")
    }

    /** The marker after (or before) [fromUs], for Next and Previous marker. */
    fun markerFrom(project: EditorProject, fromUs: Long, forward: Boolean): EditorMarker? =
        if (forward) project.markers.firstOrNull { it.timeUs > fromUs } else project.markers.lastOrNull { it.timeUs < fromUs }

    // --- Snapping ------------------------------------------------------------------------------

    /**
     * The time [timeUs] snaps to: the nearest clip edge, marker, mark edge, playhead or the start,
     * within [thresholdUs]. Edges of [excludeClipIds] (the clips being dragged) are left out.
     */
    fun snap(
        project: EditorProject,
        timeUs: Long,
        thresholdUs: Long,
        excludeClipIds: Set<String> = emptySet(),
        usePlayhead: Boolean = true,
        extraPoints: List<Long> = emptyList(),
    ): Long {
        val points = buildList {
            addAll(extraPoints)
            add(0L)
            if (usePlayhead) add(project.playheadUs)
            project.tracks.forEach { t -> t.clips.filterNot { it.id in excludeClipIds }.forEach { add(it.startUs); add(it.endUs) } }
            project.markers.forEach { add(it.timeUs) }
            project.mark?.let { add(it.startUs); add(it.endUs) }
        }
        val best = points.minByOrNull { kotlin.math.abs(it - timeUs) } ?: return timeUs
        return if (kotlin.math.abs(best - timeUs) <= thresholdUs) best else timeUs
    }

    // --- Track targeting -----------------------------------------------------------------------

    /** Chooses the track that Paste and Split use when no clip is selected. */
    fun target(project: EditorProject, trackId: String): EditOutcome {
        if (project.track(trackId) == null) return EditOutcome.Refused("That track is gone.")
        if (project.targetTrackId == trackId || (project.targetTrackId == null && trackId == EditorProject.MAIN_TRACK_ID)) {
            return EditOutcome.NoChange
        }
        return EditOutcome.Applied(project.copy(targetTrackId = trackId), "Target ${trackId}")
    }

    /** Locks or unlocks a track; a locked track refuses every edit. */
    fun setLocked(project: EditorProject, trackId: String, locked: Boolean): EditOutcome {
        val track = project.track(trackId) ?: return EditOutcome.Refused("That track is gone.")
        if (track.locked == locked) return EditOutcome.NoChange
        return EditOutcome.Applied(project.withTrack(track.copy(locked = locked)), if (locked) "Lock ${trackId}" else "Unlock ${trackId}")
    }
}
