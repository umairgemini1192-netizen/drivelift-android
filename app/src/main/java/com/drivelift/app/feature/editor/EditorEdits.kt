package com.drivelift.app.feature.editor

/**
 * The editor's commands as pure functions: each takes a project and returns the edited project,
 * an explained refusal, or no change. A refusal leaves everything as it was, so a compound edit is
 * all or nothing. Clip ids are never reused: a split or a paste takes fresh ones.
 */
object EditorEdits {

    /** The shortest clip an edit may leave; one frame of the source in practice. */
    const val MIN_CLIP_US = 1_000L

    // --- Building blocks ---------------------------------------------------------------------

    private class Ids(var next: Long) {
        fun fresh(): String = "c${next++}"
    }

    /** Splits the clip that [atUs] falls strictly inside; a time on a boundary changes nothing. */
    private fun splitClips(clips: List<EditorClip>, atUs: Long, ids: Ids): List<EditorClip> =
        clips.flatMap { c ->
            if (atUs > c.startUs && atUs < c.endUs) {
                val sourceCut = c.sourceAt(atUs)
                listOf(
                    c.copy(sourceOutUs = sourceCut),
                    c.copy(id = ids.fresh(), sourceInUs = sourceCut, startUs = atUs),
                )
            } else {
                listOf(c)
            }
        }

    /** Takes out whatever lies in [startUs, endUs), cutting clips at both edges. */
    private fun removeSpan(clips: List<EditorClip>, startUs: Long, endUs: Long, ids: Ids): List<EditorClip> =
        splitClips(splitClips(clips, startUs, ids), endUs, ids)
            .filterNot { it.startUs >= startUs && it.endUs <= endUs }

    /** Moves every clip that starts at or after [fromUs] by [deltaUs]. */
    private fun shiftFrom(clips: List<EditorClip>, fromUs: Long, deltaUs: Long): List<EditorClip> =
        clips.map { if (it.startUs >= fromUs) it.copy(startUs = it.startUs + deltaUs) else it }

    private fun lockedReason(track: EditorTrack): String =
        "Track ${track.id} is locked. Unlock it to change it."

    /** The track an edit goes to: the selected clip's track, or the main strip. */
    fun targetTrackId(project: EditorProject): String =
        project.selectedClipIds.firstNotNullOfOrNull { project.trackOf(it)?.id }
            ?: project.targetTrackId?.takeIf { project.track(it) != null }
            ?: EditorProject.MAIN_TRACK_ID

    /** The main strip has no gap before its end: a paste past the end lands at the end. */
    private fun placeOn(track: EditorTrack, atUs: Long): Long {
        val at = atUs.coerceAtLeast(0L)
        return if (track.kind == TrackKind.MAIN) at.coerceAtMost(track.endUs) else at
    }

    // --- Split ---------------------------------------------------------------------------------

    fun split(project: EditorProject, trackId: String, atUs: Long): EditOutcome {
        val track = project.track(trackId) ?: return EditOutcome.Refused("That track is gone.")
        if (track.clips.none { atUs > it.startUs && atUs < it.endUs }) return EditOutcome.NoChange
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val ids = Ids(project.nextSerial)
        val clips = splitClips(track.clips, atUs, ids)
        val right = clips.first { it.startUs == atUs }
        return EditOutcome.Applied(
            project.withTrack(track.copy(clips = clips)).copy(nextSerial = ids.next, selectedClipIds = setOf(right.id)),
            "Split",
        )
    }

    // --- Copy ----------------------------------------------------------------------------------

    /** Copies what lies in [range] on [trackId], keeping gaps and places relative to its start. */
    fun copyRange(project: EditorProject, trackId: String, range: TimeRange): Result<EditorClipboard> {
        if (range.isEmpty) return Result.failure(EditRefusal("Mark a range first: its Out must come after its In."))
        val track = project.track(trackId) ?: return Result.failure(EditRefusal("That track is gone."))
        val touched = track.clips.filter { it.startUs < range.endUs && it.endUs > range.startUs }
        // A clip with a speed ramp is copied whole or not at all: part of a ramp has no length of its own (stage 5c).
        if (touched.any { it.ramp != SpeedRamp.NONE && (it.startUs < range.startUs || it.endUs > range.endUs) }) {
            return Result.failure(EditRefusal("A clip with a speed ramp is copied whole. Mark the whole clip, or set its ramp to No ramp first."))
        }
        val entries = touched.map { c ->
            val partStart = maxOf(c.startUs, range.startUs)
            val partEnd = minOf(c.endUs, range.endUs)
            EditorClipboard.Entry(
                mediaId = c.mediaId,
                offsetUs = partStart - range.startUs,
                sourceInUs = c.sourceAt(partStart),
                sourceOutUs = if (partEnd == c.endUs) c.sourceOutUs else c.sourceAt(partEnd),
                speedHundredths = c.speedHundredths,
                transform = c.transform,
                keyframes = c.keyframes,
                propertyKeys = c.propertyKeys,
                color = c.color,
                ramp = c.ramp,
                crop = c.crop,
            )
        }.filter { it.sourceOutUs > it.sourceInUs }
        if (entries.isEmpty()) return Result.failure(EditRefusal("There is no video in that range to copy."))
        return Result.success(EditorClipboard(range.durationUs, entries))
    }

    /** Copies the selected clips (on one track), keeping their spacing. */
    fun copyClips(project: EditorProject, clipIds: Set<String>): Result<EditorClipboard> {
        val clips = clipIds.mapNotNull { project.clip(it) }.sortedBy { it.startUs }
        if (clips.isEmpty()) return Result.failure(EditRefusal("Select a clip or mark a range first."))
        if (clips.map { project.trackOf(it.id)?.id }.distinct().size > 1) {
            return Result.failure(EditRefusal("Select clips on one track to copy them together."))
        }
        val start = clips.first().startUs
        val end = clips.maxOf { it.endUs }
        return Result.success(
            EditorClipboard(
                durationUs = end - start,
                entries = clips.map {
                    EditorClipboard.Entry(it.mediaId, it.startUs - start, it.sourceInUs, it.sourceOutUs, it.speedHundredths, it.transform, it.keyframes, it.propertyKeys, it.color, it.ramp, it.crop)
                },
            ),
        )
    }

    // --- Paste ---------------------------------------------------------------------------------

    private fun newClips(clipboard: EditorClipboard, atUs: Long, ids: Ids): List<EditorClip> =
        clipboard.entries.map {
            EditorClip(
                ids.fresh(), it.mediaId, it.sourceInUs, it.sourceOutUs, atUs + it.offsetUs, it.speedHundredths,
                transform = it.transform, keyframes = it.keyframes, propertyKeys = it.propertyKeys, color = it.color, ramp = it.ramp, crop = it.crop,
            )
        }

    private fun checkPaste(project: EditorProject, clipboard: EditorClipboard?, track: EditorTrack?): String? = when {
        clipboard == null || clipboard.entries.isEmpty() -> "Nothing is copied yet."
        track == null -> "That track is gone."
        track.locked -> lockedReason(track)
        clipboard.entries.any { project.mediaById(it.mediaId) == null } -> "The copied video is no longer in this project."
        else -> null
    }

    /**
     * Insert: cuts the track at the playhead, moves everything after it later by the copied
     * length and puts the copy in the opening. The new clips are selected and the playhead goes
     * to their end, so a second paste follows the first.
     */
    fun pasteInsert(project: EditorProject, clipboard: EditorClipboard?, trackId: String, atUs: Long): EditOutcome {
        val track = project.track(trackId)
        checkPaste(project, clipboard, track)?.let { return EditOutcome.Refused(it) }
        clipboard!!; track!!
        val at = placeOn(track, atUs)
        val ids = Ids(project.nextSerial)
        val opened = shiftFrom(splitClips(track.clips, at, ids), at, clipboard.durationUs)
        val added = newClips(clipboard, at, ids)
        return EditOutcome.Applied(
            project.withTrack(track.copy(clips = opened + added)).copy(
                nextSerial = ids.next,
                selectedClipIds = added.map { it.id }.toSet(),
                playheadUs = at + clipboard.durationUs,
            ),
            "Paste insert",
        )
    }

    /**
     * Overwrite: replaces only what lies under the copy, from the playhead for the copied length.
     * Both outside parts stay where they are; past the old end the track grows by the overflow.
     */
    fun pasteOverwrite(project: EditorProject, clipboard: EditorClipboard?, trackId: String, atUs: Long): EditOutcome {
        val track = project.track(trackId)
        checkPaste(project, clipboard, track)?.let { return EditOutcome.Refused(it) }
        clipboard!!; track!!
        val at = placeOn(track, atUs)
        val ids = Ids(project.nextSerial)
        val kept = removeSpan(track.clips, at, at + clipboard.durationUs, ids)
        val added = newClips(clipboard, at, ids)
        return EditOutcome.Applied(
            project.withTrack(track.copy(clips = kept + added)).copy(
                nextSerial = ids.next,
                selectedClipIds = added.map { it.id }.toSet(),
                playheadUs = at + clipboard.durationUs,
            ),
            "Paste overwrite",
        )
    }

    // --- Remove --------------------------------------------------------------------------------

    /** Ripple delete closes the gap; lift leaves it. Only the timeline changes, never the file. */
    fun deleteRange(project: EditorProject, trackId: String, range: TimeRange, ripple: Boolean): EditOutcome {
        if (range.isEmpty) return EditOutcome.Refused("Mark a range first: its Out must come after its In.")
        val track = project.track(trackId) ?: return EditOutcome.Refused("That track is gone.")
        val covers = track.clips.any { it.startUs < range.endUs && it.endUs > range.startUs }
        // An empty stretch (a gap left by Lift) still closes up with ripple when something follows it.
        val closesGap = ripple && track.clips.any { it.startUs >= range.endUs }
        if (!covers && !closesGap) return EditOutcome.NoChange
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val ids = Ids(project.nextSerial)
        var clips = removeSpan(track.clips, range.startUs, range.endUs, ids)
        if (ripple) clips = shiftFrom(clips, range.endUs, -range.durationUs)
        val remaining = project.selectedClipIds.filter { id -> clips.any { it.id == id } }.toSet()
        return EditOutcome.Applied(
            project.withTrack(track.copy(clips = clips)).copy(
                nextSerial = ids.next,
                selectedClipIds = remaining,
                playheadUs = range.startUs,
                mark = null,
            ),
            if (ripple) "Ripple delete" else "Lift",
        )
    }

    /** Removes whole clips from the timeline; with [ripple] later clips close up. */
    fun deleteClips(project: EditorProject, clipIds: Set<String>, ripple: Boolean): EditOutcome {
        val clips = clipIds.mapNotNull { project.clip(it) }
        if (clips.isEmpty()) return EditOutcome.Refused("Select a clip first.")
        project.tracks.firstOrNull { t -> t.locked && t.clips.any { it.id in clipIds } }?.let {
            return EditOutcome.Refused(lockedReason(it))
        }
        var result = project
        for (track in project.tracks) {
            var kept = track.clips
            for (c in track.clips.filter { it.id in clipIds }.sortedByDescending { it.startUs }) {
                kept = kept.filterNot { it.id == c.id }
                if (ripple) kept = shiftFrom(kept, c.endUs, -c.durationUs)
            }
            if (kept !== track.clips) result = result.withTrack(track.copy(clips = kept))
        }
        return EditOutcome.Applied(
            result.copy(selectedClipIds = emptySet(), playheadUs = clips.minOf { it.startUs }),
            if (ripple) "Ripple delete" else "Lift",
        )
    }

    // --- Trim ----------------------------------------------------------------------------------

    /**
     * Sets a clip's In and/or Out in source time. With [ripple] the clip keeps its start and
     * everything after it moves by the change in length (the main strip's default). Without it the
     * left edge moves with the In and nothing else moves; a trim that would cover a neighbour is
     * refused.
     */
    fun trim(
        project: EditorProject,
        clipId: String,
        newInUs: Long?,
        newOutUs: Long?,
        ripple: Boolean,
        minUs: Long = MIN_CLIP_US,
    ): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        val track = project.trackOf(clipId)!!
        val media = project.mediaById(clip.mediaId) ?: return EditOutcome.Refused("This clip's video is offline.")
        val inUs = newInUs ?: clip.sourceInUs
        val outUs = newOutUs ?: clip.sourceOutUs
        when {
            inUs < 0L -> return EditOutcome.Refused("In can't be before the start of the video.")
            outUs > media.durationUs -> return EditOutcome.Refused("Out can't be past the end of the video.")
            outUs - inUs < minUs -> return EditOutcome.Refused("Out must come after In.")
        }
        if (inUs == clip.sourceInUs && outUs == clip.sourceOutUs) return EditOutcome.NoChange
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val others = track.clips.filterNot { it.id == clipId }
        val trimmed: EditorClip
        val clips: List<EditorClip>
        if (ripple) {
            trimmed = clip.copy(sourceInUs = inUs, sourceOutUs = outUs)
            val delta = trimmed.durationUs - clip.durationUs
            clips = shiftFrom(others, clip.endUs, delta) + trimmed
        } else {
            val start = clip.startUs + (inUs - clip.sourceInUs) * 100 / clip.speedHundredths
            trimmed = clip.copy(sourceInUs = inUs, sourceOutUs = outUs, startUs = start)
            if (start < 0L) return EditOutcome.Refused("The clip can't start before the timeline does.")
            val before = others.filter { it.startUs < clip.startUs }.maxOfOrNull { it.endUs } ?: 0L
            val after = others.filter { it.startUs >= clip.endUs }.minOfOrNull { it.startUs } ?: Long.MAX_VALUE
            if (start < before || trimmed.endUs > after) {
                return EditOutcome.Refused("That would cover the next clip. Turn on ripple or make room first.")
            }
            clips = others + trimmed
        }
        return EditOutcome.Applied(
            project.withTrack(track.copy(clips = clips)).copy(selectedClipIds = setOf(clipId)),
            "Trim",
        )
    }

    // --- Duplicate -----------------------------------------------------------------------------

    /** Puts a copy right after the clip, with a fresh id, moving later clips along. */
    fun duplicate(project: EditorProject, clipId: String): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val ids = Ids(project.nextSerial)
        val copy = clip.copy(id = ids.fresh(), startUs = clip.endUs)
        val clips = shiftFrom(track.clips, clip.endUs, clip.durationUs) + copy
        return EditOutcome.Applied(
            project.withTrack(track.copy(clips = clips)).copy(
                nextSerial = ids.next,
                selectedClipIds = setOf(copy.id),
                playheadUs = copy.endUs,
            ),
            "Duplicate",
        )
    }
}

/** An edit that could not be made, with the reason to show. */
class EditRefusal(message: String) : Exception(message)
