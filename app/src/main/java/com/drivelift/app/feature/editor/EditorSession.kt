package com.drivelift.app.feature.editor

/**
 * What the editor screen shows and does, as one value: the project with its undo history, the
 * private clipboard, the active tool and handle, and the last message. Every action returns a
 * new session, so the screen stays a plain view of it and the whole workflow is testable without
 * a phone.
 *
 * Cut and Delete close the gap and trims ripple, as in a phone editor; Lift leaves a gap, and the
 * stage 3 modes (Roll, Slip, Slide) change a selected clip without changing the timeline's length.
 */
enum class EditorTool {
    /** Plain timeline: tap selects a clip, the playhead scrubs. */
    NONE,

    /** A range in sequence time for Copy, Cut and Export selection; nothing is changed by marking. */
    MARK,

    /** The selected clip's own In and Out, in source time; each change is an edit. */
    TRIM,

    /** The selected clip's picture: scale, position, turn, opacity and keyframes (stage 4). */
    PICTURE,

    /** Per-clip playback speed from 0.05x to 2.00x in hundredths (stage 5). */
    SPEED,

    /** Per-clip brightness, contrast and saturation (stage 5). */
    COLOR,

    /** Bilingual titles and captions over the picture (stage 5). */
    TITLE,

    /** Dissolves across cuts on the main strip (stage 5). */
    TRANSITION,
}

/** What a Picture step button changes. */
enum class PictureNudge { SCALE, MOVE_X, MOVE_Y, TURN, OPACITY }

enum class EditorHandle { IN, OUT }

/** What the Trim tool's handles and step buttons change (stage 3). */
enum class TrimMode {
    /** The clip's own In or Out; later clips move (ripple). */
    TRIM,

    /** The cut at the clip's In or Out moves; the neighbour gives or takes the time. */
    ROLL,

    /** The clip shows an earlier or later part of its video in the same place. */
    SLIP,

    /** The clip moves between its neighbours; they give and take the time. */
    SLIDE,
    ;

    /** Short plain-language hint shown under the tool title in the editor panel. */
    fun hint(): String = when (this) {
        TRIM -> "Shortens or extends this clip's start or end. Later clips shift to keep no gap."
        ROLL -> "Moves the cut between two touching clips. Total video length stays the same."
        SLIP -> "Shifts which part of the source video plays in this clip without moving it."
        SLIDE -> "Moves this clip earlier or later between its neighbours without changing its length."
    }
}

/** The two source frames (In and Out, or outgoing and incoming cut frames) shown while dragging a fine edit. */
data class FineEditPreviewFrames(
    val leftLabel: String,
    val leftClip: EditorClip,
    val leftSourceUs: Long,
    val rightLabel: String,
    val rightClip: EditorClip,
    val rightSourceUs: Long,
)

/** The keyframe tapped on the timeline so it can be edited, re-eased, dragged, or deleted directly. */
data class SelectedKeyframe(
    val clipId: String,
    val property: KeyframeProperty,
    val sourceUs: Long,
)

data class EditorSession(
    val history: EditorHistory,
    val clipboard: EditorClipboard? = null,
    val tool: EditorTool = EditorTool.NONE,
    val handle: EditorHandle = EditorHandle.IN,
    val message: String? = null,
    /** A trim being dragged, shown but not yet an edit; released, it becomes one undo step. */
    val pending: EditorProject? = null,
    val trimMode: TrimMode = TrimMode.TRIM,
    /** Dragged mark edges snap to clip edges, markers and the playhead. */
    val snapping: Boolean = true,
    /** Title selected for editing or removal in stage 5. */
    val selectedTitleId: String? = null,
    /** Keyframe selected on the timeline for deletion, curve change, or dragging. */
    val selectedKeyframe: SelectedKeyframe? = null,
    /** Transient in-memory person-only scan results (PR 8); never written to drafts or disk. */
    val personSamples: List<PersonSample> = emptyList(),
    val personSettings: PersonFilterSettings = PersonFilterSettings(),
) {
    /** Greyed timeline ranges where all 4 rotations found no person, live-recomputed from [personSettings]. */
    val personEmptyRanges: List<TimeRange>
        get() = EditorPersonRanges.computeEmptyRanges(personSamples, project.durationUs, personSettings)
    val project: EditorProject get() = pending ?: history.current
    val main: EditorTrack get() = project.mainTrack
    val selectedClip: EditorClip? get() = project.selectedClipIds.singleOrNull()?.let { project.clip(it) }
    val selectedTitle: EditorTitle? get() = selectedTitleId?.let { id -> project.titles.firstOrNull { it.id == id } }
    val hasActiveRange: Boolean get() = tool == EditorTool.MARK && project.mark != null
    val activeClip: EditorClip?
        get() = selectedClip ?: project.mainAt(project.playheadUs)?.first ?: project.mainTrack.clips.singleOrNull()

    // --- Moving around (not edits) ------------------------------------------------------------

    fun seek(us: Long): EditorSession =
        copy(history = history.move { it.copy(playheadUs = us.coerceIn(0L, it.durationUs)) })

    /** Selects the main-strip clip at [us], or clears the selection in empty space. */
    fun selectAt(us: Long, add: Boolean = false, trackId: String? = null): EditorSession {
        val p = history.current
        val track = trackId?.let { p.track(it) } ?: p.mainTrack
        val clip = track.clips.firstOrNull { it.contains(us) }
        // A grouped clip brings its whole group; adding toggles it in or out of the selection.
        val picked = clip?.let { EditorFineEdits.withGroups(p, setOf(it.id)) } ?: emptySet()
        val next = when {
            !add -> picked
            picked.isEmpty() -> p.selectedClipIds
            p.selectedClipIds.containsAll(picked) -> p.selectedClipIds - picked
            else -> p.selectedClipIds + picked
        }
        return copy(history = history.move { it.copy(selectedClipIds = next) }, message = null)
    }

    fun chooseTrimMode(mode: TrimMode): EditorSession = copy(trimMode = mode, message = null)

    fun toggleSnapping(): EditorSession =
        copy(snapping = !snapping, message = if (snapping) "Snapping off" else "Snapping on")

    fun chooseTool(next: EditorTool): EditorSession {
        val p = history.current.let { it.copy(mark = fitMark(it.mark, it.durationUs)) }
        return when (next) {
            EditorTool.MARK -> {
                // The mark starts as before, else the selected clip, else the whole video.
                val mark = p.mark ?: selectedClip?.let { TimeRange(it.startUs, it.endUs) } ?: TimeRange(0L, p.durationUs)
                copy(tool = EditorTool.MARK, history = history.move { it.copy(mark = mark) }, message = null)
            }
            EditorTool.TRIM -> {
                val clip = selectedClip ?: p.mainAt(p.playheadUs)?.first
                    ?: return copy(message = "Select a clip to trim.")
                copy(tool = EditorTool.TRIM, history = history.move { it.copy(selectedClipIds = setOf(clip.id)) }, message = null)
            }
            EditorTool.PICTURE -> {
                val clip = selectedClip ?: p.mainAt(p.playheadUs)?.first
                    ?: return copy(message = "Select a clip to change its picture.")
                copy(tool = EditorTool.PICTURE, history = history.move { it.copy(selectedClipIds = setOf(clip.id)) }, message = null)
            }
            EditorTool.SPEED -> {
                val clip = selectedClip ?: p.mainAt(p.playheadUs)?.first
                    ?: return copy(message = "Select a clip to change its speed.")
                copy(tool = EditorTool.SPEED, history = history.move { it.copy(selectedClipIds = setOf(clip.id)) }, message = null)
            }
            EditorTool.COLOR -> {
                val clip = selectedClip ?: p.mainAt(p.playheadUs)?.first
                    ?: return copy(message = "Select a clip to adjust its color.")
                copy(tool = EditorTool.COLOR, history = history.move { it.copy(selectedClipIds = setOf(clip.id)) }, message = null)
            }
            EditorTool.TITLE -> {
                val atPlayhead = EditorLooks.titlesAt(p, p.playheadUs).firstOrNull()?.id ?: selectedTitleId?.takeIf { id -> p.titles.any { it.id == id } }
                copy(tool = EditorTool.TITLE, selectedTitleId = atPlayhead, message = null)
            }
            EditorTool.TRANSITION -> {
                if (EditorLookRender.nearestCutUs(p, p.playheadUs) == null) {
                    return copy(message = "Split a clip first so there is a cut for a dissolve.")
                }
                copy(tool = EditorTool.TRANSITION, message = null)
            }
            EditorTool.NONE -> copy(tool = EditorTool.NONE, message = null)
        }
    }

    fun chooseHandle(handle: EditorHandle): EditorSession = copy(handle = handle)

    /** Puts the active mark edge at the playhead (Mark In / Mark Out). */
    fun markAtPlayhead(handle: EditorHandle): EditorSession =
        setMarkEdge(handle, history.current.playheadUs).copy(handle = handle)

    /** Sets the range start at the playhead, keeping a valid end when one already exists. */
    fun setRangeStartHere(): EditorSession {
        val p = history.current
        val min = EditorEdits.MIN_CLIP_US
        if (p.durationUs < min) return copy(message = "The timeline is too short for a range.")
        val at = p.playheadUs.coerceIn(0L, p.durationUs)
        if (at > p.durationUs - min) {
            return copy(message = "Move the playhead before the end before tapping Start here.")
        }
        val current = fitMark(p.mark, p.durationUs)
        val end = if (current != null && current.endUs >= at + min) current.endUs else p.durationUs
        return copy(
            tool = EditorTool.MARK,
            handle = EditorHandle.IN,
            history = history.move { it.copy(mark = TimeRange(at, end)) },
            message = null,
        )
    }

    /** Sets the range end at the playhead, keeping a valid start when one already exists. */
    fun setRangeEndHere(): EditorSession {
        val p = history.current
        val min = EditorEdits.MIN_CLIP_US
        if (p.durationUs < min) return copy(message = "The timeline is too short for a range.")
        val at = p.playheadUs.coerceIn(0L, p.durationUs)
        if (at < min) {
            return copy(message = "Move the playhead past the start before tapping End here.")
        }
        val current = fitMark(p.mark, p.durationUs)
        val start = if (current != null && current.startUs <= at - min) current.startUs else 0L
        return copy(
            tool = EditorTool.MARK,
            handle = EditorHandle.OUT,
            history = history.move { it.copy(mark = TimeRange(start, at)) },
            message = null,
        )
    }

    fun setMarkEdge(handle: EditorHandle, us: Long): EditorSession {
        val p = history.current
        val min = EditorEdits.MIN_CLIP_US
        if (p.durationUs < min) return copy(message = "The timeline is too short to mark.")
        // A mark kept from before an edit that shortened the timeline is brought back inside it first.
        val mark = fitMark(p.mark, p.durationUs) ?: TimeRange(0L, p.durationUs)
        val next = when (handle) {
            EditorHandle.IN -> mark.copy(startUs = us.coerceIn(0L, mark.endUs - min))
            EditorHandle.OUT -> mark.copy(endUs = us.coerceIn(mark.startUs + min, p.durationUs))
        }
        return copy(tool = EditorTool.MARK, history = history.move { it.copy(mark = next) }, message = null)
    }

    /** A mark edge dragged on the timeline; it snaps within [thresholdUs] when snapping is on. */
    fun dragMarkEdge(handle: EditorHandle, us: Long, thresholdUs: Long): EditorSession {
        // The edge being dragged never pulls itself back; the other edge still counts (Codex P2).
        val mark = history.current.mark
        val other = mark?.let { if (handle == EditorHandle.IN) it.endUs else it.startUs }
        val target = if (snapping) {
            EditorFineEdits.snap(history.current.copy(mark = null), us, thresholdUs, usePlayhead = true, extraPoints = listOfNotNull(other))
        } else {
            us
        }
        return setMarkEdge(handle, target)
    }

    fun clearMark(): EditorSession = copy(tool = EditorTool.NONE, history = history.move { it.copy(mark = null) })

    // --- The handle under the step buttons -----------------------------------------------------

    /** The active handle's time: sequence time for the mark, source time for a trim. */
    fun handleTime(): Long? = when (tool) {
        EditorTool.MARK -> project.mark?.let { if (handle == EditorHandle.IN) it.startUs else it.endUs }
        EditorTool.TRIM -> selectedClip?.let {
            when (trimMode) {
                TrimMode.TRIM -> if (handle == EditorHandle.IN) it.sourceInUs else it.sourceOutUs
                TrimMode.ROLL -> if (handle == EditorHandle.IN) it.startUs else it.endUs
                TrimMode.SLIP -> if (handle == EditorHandle.IN) it.sourceInUs else it.sourceOutUs
                TrimMode.SLIDE -> it.startUs
            }
        }
        EditorTool.PICTURE, EditorTool.SPEED, EditorTool.COLOR, EditorTool.TITLE, EditorTool.TRANSITION, EditorTool.NONE -> null
    }

    /** Moves the active handle by whole seconds (the fraction stays) or by frames. */
    fun step(
        seconds: Int = 0,
        frames: Int = 0,
        frameTimes: LongArray? = null,
        frameIndex: Map<String, LongArray> = emptyMap(),
    ): EditorSession {
        val at = handleTime() ?: return copy(message = "Choose Mark or Trim first.")
        return when (tool) {
            EditorTool.MARK -> {
                val target = if (frames != 0) {
                    var t = at
                    repeat(kotlin.math.abs(frames)) { t = stepMarkFrame(t, frames > 0, frameIndex) }
                    t
                } else {
                    EditorTime.stepSeconds(at, seconds, 0L, project.durationUs)
                }
                setMarkEdge(handle, target)
            }
            EditorTool.TRIM -> {
                val clip = selectedClip!!
                val media = project.mediaById(clip.mediaId) ?: return copy(message = "This clip's video is offline.")
                if (trimMode != TrimMode.TRIM) {
                    val delta = if (frames != 0) {
                        if (trimMode == TrimMode.SLIP) {
                            // From the active edge (In or Out), so that edge lands on a real frame (Codex P2).
                            EditorTime.stepFrames(at, frames, media.frameUs, 0L, media.durationUs, frameTimes) - at
                        } else {
                            sequenceFrameDelta(clip, frames, frameIndex) ?: (frames * media.frameUs)
                        }
                    } else {
                        seconds * EditorTime.SECOND_US
                    }
                    return moveBy(clip, delta)
                }
                val target = if (frames != 0) {
                    EditorTime.stepFrames(at, frames, media.frameUs, 0L, media.durationUs, frameTimes)
                } else {
                    EditorTime.stepSeconds(at, seconds, 0L, media.durationUs)
                }
                setTrim(handle, target)
            }
            EditorTool.PICTURE, EditorTool.SPEED, EditorTool.COLOR, EditorTool.TITLE, EditorTool.TRANSITION, EditorTool.NONE -> this
        }
    }

    /** Roll, Slip or Slide the selected clip by [deltaUs] (source time for Slip, sequence time otherwise). */
    private fun moveBy(clip: EditorClip, deltaUs: Long): EditorSession {
        if (deltaUs == 0L) return copy(message = "There is nothing further to move to.")
        val p = history.current
        val trackId = p.trackOf(clip.id)?.id ?: EditorProject.MAIN_TRACK_ID
        val outcome = when (trimMode) {
            TrimMode.ROLL -> EditorFineEdits.roll(p, trackId, if (handle == EditorHandle.IN) clip.startUs else clip.endUs, deltaUs)
            TrimMode.SLIP -> EditorFineEdits.slip(p, clip.id, deltaUs)
            TrimMode.SLIDE -> EditorFineEdits.slide(p, clip.id, deltaUs)
            TrimMode.TRIM -> EditOutcome.NoChange
        }
        return apply(outcome).copy(handle = handle).let { next ->
            // Roll leaves the selection as it was; keep the clip selected for the next step.
            if (next.history.current.selectedClipIds.isEmpty()) {
                next.copy(history = next.history.move { it.copy(selectedClipIds = setOf(clip.id)) })
            } else {
                next
            }
        }
    }

    /**
     * For Roll and Slide: how far [frames] real frames move the cut or the clip on the timeline.
     * The edge that changes in its source is stepped through that source's frame times (Roll:
     * the clip ending at the cut; Slide: the clip before, else the clip after) and the change is
     * mapped back to timeline time (Codex P2). Null without frame times, for the nominal step.
     */
    private fun sequenceFrameDelta(clip: EditorClip, frames: Int, frameIndex: Map<String, LongArray>): Long? {
        val p = history.current
        val track = p.trackOf(clip.id) ?: return null
        val cut = if (trimMode == TrimMode.ROLL) {
            if (handle == EditorHandle.IN) clip.startUs else clip.endUs
        } else {
            clip.startUs
        }
        val before = track.clips.firstOrNull { it.endUs == cut && it.id != clip.id } ?: clip.takeIf { cut == it.endUs }
        if (before != null) {
            val times = frameIndex[before.mediaId] ?: return null
            val media = p.mediaById(before.mediaId) ?: return null
            val out = EditorTime.stepFrames(before.sourceOutUs, frames, media.frameUs, 0L, media.durationUs, times)
            return ((out - before.sourceOutUs) * 100 / before.speedHundredths).takeIf { it != 0L }
        }
        // Slide with nothing touching before it: the clip after gives the frame times.
        val after = track.clips.firstOrNull { it.startUs == clip.endUs && it.id != clip.id } ?: return null
        val times = frameIndex[after.mediaId] ?: return null
        val media = p.mediaById(after.mediaId) ?: return null
        val inUs = EditorTime.stepFrames(after.sourceInUs, frames, media.frameUs, 0L, media.durationUs, times)
        return ((inUs - after.sourceInUs) * 100 / after.speedHundredths).takeIf { it != 0L }
    }

    /** A typed time for the active handle, in the same units [handleTime] shows. */
    fun setHandleTime(us: Long): EditorSession {
        val at = handleTime() ?: return copy(message = "Choose Mark range or Trim clip first.")
        return when {
            tool == EditorTool.MARK -> setMarkEdge(handle, us)
            trimMode == TrimMode.TRIM -> setTrim(handle, us)
            else -> moveBy(selectedClip ?: return copy(message = "Select a clip first."), us - at)
        }
    }

    private fun frameUsAt(sequenceUs: Long): Long =
        project.mainAt(sequenceUs)?.first?.let { project.mediaById(it.mediaId)?.frameUs } ?: EditorMedia.DEFAULT_FRAME_US

    /**
     * One frame step of a mark edge in sequence time. The edge is resolved to the clip under it
     * and stepped through that source's real frame times when they are known (Codex P2), then
     * mapped back; at a clip's edge it moves on into the next or previous clip. Without frame
     * times it steps by the source's nominal frame length.
     */
    private fun stepMarkFrame(at: Long, forward: Boolean, frameIndex: Map<String, LongArray>): Long {
        val p = project
        val clip = (if (forward) p.mainAt(at) else p.mainAt(at - 1))?.first
            ?: return EditorTime.stepFrames(at, if (forward) 1 else -1, frameUsAt(at), 0L, p.durationUs)
        val media = p.mediaById(clip.mediaId)
        val times = frameIndex[clip.mediaId]
        if (media == null || times == null || times.isEmpty()) {
            return EditorTime.stepFrames(at, if (forward) 1 else -1, media?.frameUs ?: frameUsAt(at), 0L, p.durationUs)
        }
        val source = if (!forward && at >= clip.endUs) clip.sourceOutUs else clip.sourceAt(at)
        val next = EditorTime.stepFrames(source, if (forward) 1 else -1, media.frameUs, 0L, media.durationUs, times)
        return when {
            forward && (next <= source || next >= clip.sourceOutUs) -> clip.endUs
            !forward && (next >= source || next <= clip.sourceInUs) -> clip.startUs
            else -> clip.sequenceAt(next)
        }.coerceIn(0L, p.durationUs)
    }

    /** Sets the selected clip's In or Out (source time) as one edit; the main strip ripples. */
    fun setTrim(handle: EditorHandle, sourceUs: Long): EditorSession {
        val clip = selectedClip ?: return copy(message = "Select a clip to trim.")
        val outcome = if (handle == EditorHandle.IN) {
            EditorEdits.trim(history.current, clip.id, sourceUs, null, ripple = true)
        } else {
            EditorEdits.trim(history.current, clip.id, null, sourceUs, ripple = true)
        }
        return apply(outcome).copy(handle = handle)
    }

    /** A trim drag in progress: shown live, not yet in the history. */
    fun dragTrim(handle: EditorHandle, sourceUs: Long): EditorSession {
        val clip = history.current.selectedClipIds.singleOrNull()?.let { history.current.clip(it) } ?: return this
        if (clip.ramp != SpeedRamp.NONE) {
            return copy(message = "This clip has a speed ramp. Set its ramp to No ramp in Speed before trimming or splitting it.")
        }
        val outcome = if (handle == EditorHandle.IN) {
            EditorEdits.trim(history.current, clip.id, sourceUs, null, ripple = true)
        } else {
            EditorEdits.trim(history.current, clip.id, null, sourceUs, ripple = true)
        }
        return when (outcome) {
            is EditOutcome.Applied -> copy(pending = outcome.project, handle = handle, message = null)
            is EditOutcome.Refused -> copy(message = outcome.reason)
            EditOutcome.NoChange -> copy(pending = null)
        }
    }

    /** Direct timeline edge drag for a clip, selecting it first without needing a separate Trim mode. */
    fun dragClipTrim(clipId: String, handle: EditorHandle, sourceUs: Long): EditorSession {
        val clip = history.current.clip(clipId) ?: return this
        if (clip.ramp != SpeedRamp.NONE) {
            return copy(message = "This clip has a speed ramp. Set its ramp to No ramp in Speed before trimming or splitting it.")
        }
        val selected = if (history.current.selectedClipIds == setOf(clipId)) {
            this
        } else {
            copy(history = history.move { it.copy(selectedClipIds = setOf(clipId)) })
        }
        val outcome = if (handle == EditorHandle.IN) {
            EditorEdits.trim(selected.history.current, clip.id, sourceUs, null, ripple = true)
        } else {
            EditorEdits.trim(selected.history.current, clip.id, null, sourceUs, ripple = true)
        }
        return when (outcome) {
            is EditOutcome.Applied -> selected.copy(pending = outcome.project, handle = handle, message = null)
            is EditOutcome.Refused -> selected.copy(message = outcome.reason)
            EditOutcome.NoChange -> selected.copy(pending = null, handle = handle)
        }
    }

    /** Previews a timeline handle drag according to the active [trimMode] (Trim, Roll, Slip, or Slide). */
    fun dragFineEdit(clipId: String, handle: EditorHandle, deltaTimelineUs: Long): EditorSession {
        val clip = history.current.clip(clipId) ?: return this
        val track = history.current.trackOf(clipId) ?: return this
        val outcome = when (trimMode) {
            TrimMode.TRIM -> {
                if (clip.ramp != SpeedRamp.NONE) {
                    return copy(message = "This clip has a speed ramp. Set its ramp to No ramp in Speed before trimming or splitting it.")
                }
                val sourceDelta = deltaTimelineUs * clip.speedHundredths / 100L
                val target = (if (handle == EditorHandle.IN) clip.sourceInUs else clip.sourceOutUs) + sourceDelta
                EditorEdits.trim(
                    history.current,
                    clipId,
                    if (handle == EditorHandle.IN) target else null,
                    if (handle == EditorHandle.OUT) target else null,
                    ripple = true,
                )
            }
            TrimMode.ROLL -> {
                val cutUs = if (handle == EditorHandle.IN) clip.startUs else clip.endUs
                EditorFineEdits.roll(history.current, track.id, cutUs, deltaTimelineUs)
            }
            TrimMode.SLIP -> {
                val sourceDelta = deltaTimelineUs * clip.speedHundredths / 100L
                EditorFineEdits.slip(history.current, clipId, sourceDelta)
            }
            TrimMode.SLIDE -> EditorFineEdits.slide(history.current, clipId, deltaTimelineUs)
        }
        return when (outcome) {
            is EditOutcome.Applied -> copy(pending = outcome.project, message = null, handle = handle)
            is EditOutcome.Refused -> copy(message = outcome.reason)
            EditOutcome.NoChange -> copy(pending = null, handle = handle)
        }
    }

    /** Pair of In and Out (or cut-neighbour) source frames to show during an active Trim/Roll/Slip/Slide drag. */
    fun fineEditPreviewFrames(): FineEditPreviewFrames? {
        val p = pending ?: return null
        val activeId = (selectedClip ?: activeClip)?.id ?: return null
        val clip = p.clip(activeId) ?: return null
        val track = p.trackOf(clip.id) ?: return null
        val clipIn = clip.sourceInUs
        val clipOut = (clip.sourceOutUs - 1L).coerceAtLeast(clip.sourceInUs)
        return when (trimMode) {
            TrimMode.TRIM, TrimMode.SLIP -> FineEditPreviewFrames("In", clip, clipIn, "Out", clip, clipOut)
            TrimMode.ROLL -> {
                if (handle == EditorHandle.IN) {
                    val left = track.clips.firstOrNull { it.endUs == clip.startUs }
                    if (left != null) {
                        FineEditPreviewFrames("Out", left, (left.sourceOutUs - 1L).coerceAtLeast(left.sourceInUs), "In", clip, clipIn)
                    } else {
                        FineEditPreviewFrames("In", clip, clipIn, "Out", clip, clipOut)
                    }
                } else {
                    val right = track.clips.firstOrNull { it.startUs == clip.endUs }
                    if (right != null) {
                        FineEditPreviewFrames("Out", clip, clipOut, "In", right, right.sourceInUs)
                    } else {
                        FineEditPreviewFrames("In", clip, clipIn, "Out", clip, clipOut)
                    }
                }
            }
            TrimMode.SLIDE -> {
                val left = track.clips.firstOrNull { it.id != clip.id && it.endUs == clip.startUs }
                val right = track.clips.firstOrNull { it.id != clip.id && it.startUs == clip.endUs }
                FineEditPreviewFrames(
                    leftLabel = if (left != null) "Prev Out" else "In",
                    leftClip = left ?: clip,
                    leftSourceUs = if (left != null) (left.sourceOutUs - 1L).coerceAtLeast(left.sourceInUs) else clipIn,
                    rightLabel = if (right != null) "Next In" else "Out",
                    rightClip = right ?: clip,
                    rightSourceUs = right?.sourceInUs ?: clipOut,
                )
            }
        }
    }

    /** The drag ended: the shown trim becomes one undo step. */
    fun releaseTrim(): EditorSession {
        val shown = pending ?: return this
        return copy(pending = null).apply(EditOutcome.Applied(shown, "Trim"))
    }

    /** The drag was cancelled: back to how it was. */
    fun cancelTrim(): EditorSession = copy(pending = null)

    /** Discards an uncommitted live slider/dial preview without changing history. */
    fun cancelPreview(): EditorSession = copy(pending = null, message = null)

    // --- Edits -------------------------------------------------------------------------------

    /** Public entry point for pure compound edits (such as AI tools) sharing the same undo stack. */
    fun applyOutcome(outcome: EditOutcome): EditorSession = apply(outcome)

    private fun apply(outcome: EditOutcome): EditorSession {
        // A ramped clip keeps its in and out points (stage 5c): a trim or split inside it is refused.
        if (outcome is EditOutcome.Applied) {
            EditorRamps.brokenRamp(history.current, outcome.project, clipboard)?.let { return copy(message = it, pending = null) }
        }
        return applyChecked(outcome)
    }

    private fun applyChecked(outcome: EditOutcome): EditorSession = when (outcome) {
        is EditOutcome.Applied -> {
            // An edit that shortens the timeline keeps the mark and the playhead inside it, or drops
            // the mark when nothing of it is left (Codex P2 for the playhead).
            val p = outcome.project
            // Stage 5: dissolves whose clips no longer touch or fit are dropped, and titles stay inside.
            val fitted = outcome.copy(
                project = p.copy(
                    mark = fitMark(p.mark, p.durationUs),
                    playheadUs = p.playheadUs.coerceIn(0L, p.durationUs),
                    transitions = EditorLooks.fitTransitions(p),
                    titles = p.titles.mapNotNull { t ->
                        val end = t.endUs.coerceAtMost(p.durationUs)
                        if (end - t.startUs < EditorEdits.MIN_CLIP_US) null else t.copy(endUs = end)
                    },
                ),
            )
            copy(history = history.commit(fitted), message = null, pending = null)
        }
        is EditOutcome.Refused -> copy(message = outcome.reason, pending = null)
        EditOutcome.NoChange -> copy(pending = null)
    }

    /** Copy: the marked range when marking, else the selected clips, else the clip under the playhead. */
    fun copyNow(): EditorSession {
        val p = history.current
        val result = copySource(p)
        return result.fold(
            onSuccess = { copy(clipboard = it, message = "Copied ${EditorTime.formatDuration(it.durationUs)}") },
            // A refused copy keeps the clipboard as it was.
            onFailure = { copy(message = it.message) },
        )
    }

    private fun copySource(p: EditorProject): Result<EditorClipboard> {
        val mark = p.mark
        return when {
            tool == EditorTool.MARK && mark != null -> EditorEdits.copyRange(p, EditorProject.MAIN_TRACK_ID, mark)
            p.selectedClipIds.isNotEmpty() -> EditorEdits.copyClips(p, p.selectedClipIds)
            else -> p.mainAt(p.playheadUs)?.first?.let { EditorEdits.copyClips(p, setOf(it.id)) }
                ?: Result.failure(EditRefusal("Select a clip or mark a range first."))
        }
    }

    fun pasteInsert(): EditorSession = apply(
        EditorEdits.pasteInsert(history.current, clipboard, EditorEdits.targetTrackId(history.current), history.current.playheadUs),
    ).copy(tool = EditorTool.NONE)

    fun pasteOverwrite(): EditorSession = apply(
        EditorEdits.pasteOverwrite(history.current, clipboard, EditorEdits.targetTrackId(history.current), history.current.playheadUs),
    ).copy(tool = EditorTool.NONE)

    /** Cut: copies, then removes and closes the gap, as one undo step. A refused copy changes nothing. */
    fun cut(): EditorSession {
        val p = history.current
        val copied = copySource(p).getOrElse { return copy(message = it.message) }
        val mark = p.mark
        val outcome = when {
            tool == EditorTool.MARK && mark != null -> EditorEdits.deleteRange(p, EditorProject.MAIN_TRACK_ID, mark, ripple = true)
            p.selectedClipIds.isNotEmpty() -> EditorEdits.deleteClips(p, p.selectedClipIds, ripple = true)
            else -> EditorEdits.deleteClips(p, setOfNotNull(p.mainAt(p.playheadUs)?.first?.id), ripple = true)
        }
        if (outcome !is EditOutcome.Applied) return apply(outcome)
        if (outcome.project.mainTrack.clips.isEmpty()) return copy(message = "The timeline needs at least one clip.")
        return apply(outcome.copy(label = "Cut")).copy(clipboard = copied, tool = EditorTool.NONE, message = "Cut ${EditorTime.formatDuration(copied.durationUs)}")
    }

    /** Delete: removes the marked range or the selected clips and closes the gap. */
    fun delete(): EditorSession {
        val p = history.current
        val mark = p.mark
        val outcome = when {
            tool == EditorTool.MARK && mark != null -> EditorEdits.deleteRange(p, EditorProject.MAIN_TRACK_ID, mark, ripple = true)
            p.selectedClipIds.isNotEmpty() -> EditorEdits.deleteClips(p, p.selectedClipIds, ripple = true)
            else -> EditOutcome.Refused("Tap a clip or set a range with Start here and End here first.")
        }
        if (outcome is EditOutcome.Applied && outcome.project.mainTrack.clips.isEmpty()) {
            return copy(message = "The timeline needs at least one clip.")
        }
        return apply(outcome).copy(tool = EditorTool.NONE)
    }

    /** Splits at the playhead on the selected clip's track (a picture layer too), else on the main strip. */
    fun split(): EditorSession = apply(
        EditorEdits.split(
            history.current,
            history.current.selectedClipIds.firstNotNullOfOrNull { history.current.trackOf(it)?.id } ?: EditorProject.MAIN_TRACK_ID,
            history.current.playheadUs,
        ),
    ).let { if (it.history === history) it.copy(message = it.message ?: "The playhead is on a cut already.") else it }

    fun duplicate(): EditorSession {
        val clip = selectedClip ?: history.current.mainAt(history.current.playheadUs)?.first
            ?: return copy(message = "Select a clip first.")
        return apply(EditorEdits.duplicate(history.current, clip.id))
    }

    /** Lift: removes the mark's range or the selected clips and leaves the gap, as one undo step. */
    fun lift(): EditorSession {
        val p = history.current
        val mark = p.mark
        val outcome = when {
            tool == EditorTool.MARK && mark != null -> EditorEdits.deleteRange(p, EditorProject.MAIN_TRACK_ID, mark, ripple = false)
            p.selectedClipIds.isNotEmpty() -> EditorEdits.deleteClips(p, p.selectedClipIds, ripple = false)
            else -> EditOutcome.Refused("Select a clip or mark a range first.")
        }
        if (outcome is EditOutcome.Applied && outcome.project.mainTrack.clips.isEmpty()) {
            return copy(message = "The timeline needs at least one clip.")
        }
        return apply(outcome).copy(tool = EditorTool.NONE)
    }

    fun group(): EditorSession = apply(EditorFineEdits.group(history.current, history.current.selectedClipIds))

    fun ungroup(): EditorSession = apply(EditorFineEdits.ungroup(history.current, history.current.selectedClipIds))
        .let { if (it.history === history && it.message == null) it.copy(message = "The selection is not grouped.") else it }

    fun addMarker(): EditorSession = apply(EditorFineEdits.addMarker(history.current, history.current.playheadUs))
        .let { if (it.history === history && it.message == null) it.copy(message = "There is a marker here already.") else it }

    /** Removes the marker at the playhead, if there is one. */
    fun removeMarkerHere(): EditorSession {
        val marker = history.current.markers.firstOrNull { it.timeUs == history.current.playheadUs }
            ?: return copy(message = "Move to a marker first.")
        return apply(EditorFineEdits.removeMarker(history.current, marker.id))
    }

    /** Moves the playhead to the next or previous marker. */
    fun jumpMarker(forward: Boolean): EditorSession {
        val marker = EditorFineEdits.markerFrom(history.current, history.current.playheadUs, forward)
            ?: return copy(message = if (forward) "No marker after the playhead." else "No marker before the playhead.")
        return seek(marker.timeUs).copy(message = marker.label)
    }

    /** Locks or unlocks the main strip; a locked strip refuses every edit. */
    fun toggleLock(): EditorSession {
        val track = history.current.mainTrack
        return apply(EditorFineEdits.setLocked(history.current, track.id, !track.locked))
    }

    fun setPersonAnalysis(samples: List<PersonSample>): EditorSession =
        copy(personSamples = samples, message = null)

    fun updatePersonSettings(settings: PersonFilterSettings): EditorSession =
        copy(personSettings = settings)

    fun clearPersonAnalysis(): EditorSession =
        copy(personSamples = emptyList(), message = null)

    fun removePartsWithoutPerson(): EditorSession {
        val ranges = personEmptyRanges
        if (ranges.isEmpty()) return copy(message = "Every part has a person visible.")
        return when (val outcome = EditorPersonRanges.removeEmptyRanges(history.current, ranges)) {
            is EditOutcome.Applied -> applyChecked(outcome).copy(personSamples = emptyList(), message = "Removed ${ranges.size} empty part(s) (Undo to restore).")
            is EditOutcome.Refused -> copy(message = outcome.reason)
            EditOutcome.NoChange -> copy(message = "Nothing to remove.")
        }
    }

    fun undo(): EditorSession = copy(history = history.undo(), pending = null, message = null, personSamples = emptyList())
    fun redo(): EditorSession = copy(history = history.redo(), pending = null, message = null, personSamples = emptyList())

    // --- Reading back ------------------------------------------------------------------------

    /** "In 00:05 · Out 00:12 · Duration 7s" for the mark or the selected clip's source range. */
    fun rangeSummary(): String? = when (tool) {
        EditorTool.MARK -> project.mark?.let { summary(it.startUs, it.endUs, it.durationUs) }
        EditorTool.TRIM -> selectedClip?.let {
            val base = summary(it.sourceInUs, it.sourceOutUs, it.durationUs)
            when (trimMode) {
                TrimMode.TRIM -> base
                TrimMode.ROLL -> "Roll · cut at ${EditorTime.format(if (handle == EditorHandle.IN) it.startUs else it.endUs)} · $base"
                TrimMode.SLIP -> "Slip · $base"
                TrimMode.SLIDE -> "Slide · starts at ${EditorTime.format(it.startUs)} · $base"
            }
        }
        EditorTool.PICTURE -> pictureSummary()
        EditorTool.SPEED -> selectedClip?.let {
            val ramp = if (it.ramp == SpeedRamp.NONE) "" else " · ${it.ramp.label}"
            "Speed ${EditorLooks.label(it.speedHundredths)}$ramp · Duration ${EditorTime.formatDuration(it.durationUs)}"
        }
        EditorTool.COLOR -> selectedClip?.let { colorSummary(it.color) }
        EditorTool.TITLE -> titleSummary()
        EditorTool.TRANSITION -> transitionSummary()
        EditorTool.NONE -> null
    }

    /** "Range 00:05 to 00:12 · 7s" while a range is set with Start here / End here. */
    fun activeRangeLabel(): String? =
        if (!hasActiveRange) null else project.mark?.let {
            "Range ${EditorTime.format(it.startUs)} to ${EditorTime.format(it.endUs)} · ${EditorTime.formatDuration(it.durationUs)}"
        }

    /** Live readout shown while dragging a clip's start or end edge on the timeline. */
    fun activeTrimPreviewLabel(): String? =
        if (pending == null) null else activeClip?.let {
            "Start ${EditorTime.format(it.sourceInUs)} · End ${EditorTime.format(it.sourceOutUs)} · Duration ${EditorTime.formatDuration(it.durationUs)}"
        }

    fun speedSummary(): String? = activeClip?.let {
        val ramp = if (it.ramp == SpeedRamp.NONE) "" else " · ${it.ramp.label}"
        "Speed ${EditorLooks.label(it.speedHundredths)}$ramp · Duration ${EditorTime.formatDuration(it.durationUs)}"
    }

    fun activeColorSummary(): String? = activeClip?.let { colorSummary(it.color) }

    fun activePictureSummary(): String? {
        val clip = activeClip ?: return null
        val t = EditorLayers.transformAt(clip, project.playheadUs)
        fun pct(f: Float) = kotlin.math.round(f * 100f).toInt()
        val turn = (kotlin.math.round(t.rotationDeg * 10f) / 10f).let { if (it == kotlin.math.floor(it)) it.toInt().toString() else it.toString() }
        val keys = if (!clip.hasKeyframes) "" else " · ${clip.allPropertyKeys().map { it.sourceUs }.distinct().size} keyframes"
        return "Scale ${pct(t.scale)}% · Move ${pct(t.x)}%, ${pct(t.y)}% · Turn $turn° · Opacity ${pct(t.opacity)}%$keys"
    }

    fun activeTitleSummary(): String = titleSummary()

    fun activeTransitionSummary(): String = transitionSummary()

    fun fineTrimSummary(): String? {
        if (hasActiveRange) return activeRangeLabel()
        val clip = activeClip ?: return null
        val base = "Start ${EditorTime.format(clip.sourceInUs)} · End ${EditorTime.format(clip.sourceOutUs)} · Duration ${EditorTime.formatDuration(clip.durationUs)}"
        return when (trimMode) {
            TrimMode.TRIM -> base
            TrimMode.ROLL -> "Roll · cut at ${EditorTime.format(if (handle == EditorHandle.IN) clip.startUs else clip.endUs)} · $base"
            TrimMode.SLIP -> "Slip · $base"
            TrimMode.SLIDE -> "Slide · starts at ${EditorTime.format(clip.startUs)} · $base"
        }
    }

    fun colorSummary(color: ClipColor): String {
        fun pct(f: Float) = kotlin.math.round(f * 100f).toInt()
        fun signed(f: Float): String = pct(f).let { if (it > 0) "+$it%" else "$it%" }
        return "Brightness ${signed(color.brightness)} · Contrast ${signed(color.contrast)} · Saturation ${signed(color.saturation)}"
    }

    private fun titleSummary(): String {
        val t = selectedTitle
        return if (t != null) {
            "Title ${EditorTime.format(t.startUs)} to ${EditorTime.format(t.endUs)} · ${EditorLookRender.titleLines(t).joinToString(" / ")}"
        } else {
            "${project.titles.size} ${if (project.titles.size == 1) "title" else "titles"} on this timeline"
        }
    }

    private fun transitionSummary(): String {
        val cut = EditorLookRender.nearestCutUs(project, project.playheadUs) ?: return "No cut on the main strip"
        val left = project.mainTrack.clips.firstOrNull { it.endUs == cut }
        val existing = left?.let { l -> project.transitions.firstOrNull { it.leftClipId == l.id } }
        return if (existing != null) {
            "Dissolve ${EditorTime.formatDuration(existing.durationUs)} at ${EditorTime.format(cut)}"
        } else {
            "Cut at ${EditorTime.format(cut)} · No dissolve"
        }
    }

    // --- Stage 5: speed, color, titles and dissolves -------------------------------------------

    fun setClipSpeed(hundredths: Int): EditorSession {
        val clipId = selectedClip?.id ?: history.current.mainAt(history.current.playheadUs)?.first?.id
            ?: return copy(message = "Select a clip first.")
        return apply(EditorLooks.setSpeed(history.current, clipId, hundredths))
    }

    /** Stage 5c: eases the selected clip between 1.00x and its speed. */
    fun setClipRamp(ramp: SpeedRamp): EditorSession {
        val clipId = selectedClip?.id ?: history.current.mainAt(history.current.playheadUs)?.first?.id
            ?: return copy(message = "Select a clip first.")
        return apply(EditorRamps.setRamp(history.current, clipId, ramp))
    }

    /**
     * Stage 5c: smooth slow motion for a clip shot at a high frame rate, slowed only as far as its
     * real frames keep 30 a second. Refused, with the reason, for ordinary footage.
     */
    fun setSmoothSlowMotion(): EditorSession {
        val clip = selectedClip ?: history.current.mainAt(history.current.playheadUs)?.first
            ?: return copy(message = "Select a clip first.")
        val media = history.current.mediaById(clip.mediaId) ?: return copy(message = "That video is gone.")
        val target = EditorRamps.smoothSlowMotionHundredths(media.frameUs)
            ?: return copy(message = "This clip was shot at about ${Math.round(1_000_000.0 / media.frameUs)} fps. Smooth slow motion needs a clip shot at 60 fps or more, such as your camera's slow motion mode.")
        return apply(EditorLooks.setSpeed(history.current, clip.id, target))
    }

    fun nudgeClipSpeed(deltaHundredths: Int): EditorSession {
        val clip = selectedClip ?: history.current.mainAt(history.current.playheadUs)?.first
            ?: return copy(message = "Select a clip first.")
        val target = (clip.speedHundredths + deltaHundredths).coerceIn(EditorLooks.MIN_SPEED, EditorLooks.MAX_SPEED)
        return apply(EditorLooks.setSpeed(history.current, clip.id, target))
    }

    fun setClipColor(color: ClipColor): EditorSession {
        val clipId = selectedClip?.id ?: history.current.mainAt(history.current.playheadUs)?.first?.id
            ?: return copy(message = "Select a clip first.")
        return apply(EditorLooks.setColor(history.current, clipId, color))
    }

    fun nudgeColor(brightness: Float = 0f, contrast: Float = 0f, saturation: Float = 0f): EditorSession {
        val clip = selectedClip ?: history.current.mainAt(history.current.playheadUs)?.first
            ?: return copy(message = "Select a clip first.")
        val cur = clip.color
        fun step(v: Float, d: Float) = (kotlin.math.round((v + d) * 10f) / 10f).coerceIn(-1f, 1f)
        return apply(EditorLooks.setColor(history.current, clip.id, ClipColor(step(cur.brightness, brightness), step(cur.contrast, contrast), step(cur.saturation, saturation))))
    }

    fun resetColor(): EditorSession = setClipColor(ClipColor.NONE)

    fun applyColorToAll(): EditorSession {
        val color = activeClip?.color ?: return copy(message = "Select a clip first.")
        return apply(EditorLooks.applyColorToAll(history.current, color))
    }

    fun applySpeedToAll(): EditorSession {
        val speed = activeClip?.speedHundredths ?: return copy(message = "Select a clip first.")
        return apply(EditorLooks.applySpeedToAll(history.current, speed))
    }

    fun setClipCrop(crop: ClipCrop): EditorSession {
        val clipId = selectedClip?.id ?: history.current.mainAt(history.current.playheadUs)?.first?.id
            ?: return copy(message = "Select a clip first.")
        return apply(EditorLooks.setCrop(history.current, clipId, crop))
    }

    fun updateMediaAspect(mediaId: String, aspect: Float): EditorSession {
        if (!aspect.isFinite() || aspect <= 0.05f) return this
        val existing = history.current.mediaById(mediaId) ?: return this
        if (kotlin.math.abs(existing.aspect - aspect) <= 0.005f) return this
        val updatedMedia = history.current.media.map { if (it.id == mediaId) it.copy(aspect = aspect) else it }
        val nextPending = pending?.let { p ->
            p.copy(media = p.media.map { if (it.id == mediaId) it.copy(aspect = aspect) else it })
        }
        return copy(history = history.move { it.copy(media = updatedMedia) }, pending = nextPending)
    }

    fun setClipTransform(transform: ClipTransform): EditorSession {
        val clip = selectedClip ?: history.current.mainAt(history.current.playheadUs)?.first
            ?: return copy(message = "Select a clip first.")
        val at = history.current.playheadUs
        val outcome = EditorLayers.setTransform(history.current, clip.id, transform, at)
        val applied = apply(outcome)
        if (outcome !is EditOutcome.Applied) return applied
        val afterClip = applied.history.current.clip(clip.id) ?: return applied
        val notice = EditorLayers.keyframeEditNotice(clip, afterClip, transform.scale, at)
        return if (notice != null) applied.copy(message = notice) else applied
    }

    private fun previewOutcome(outcome: EditOutcome): EditorSession = when (outcome) {
        is EditOutcome.Applied -> copy(pending = outcome.project, message = null)
        is EditOutcome.Refused -> copy(message = outcome.reason, pending = null)
        EditOutcome.NoChange -> copy(pending = null)
    }

    /** Live slider preview for clip speed; call [commitPreview] when the drag ends. */
    fun previewSpeed(hundredths: Int): EditorSession {
        val clipId = selectedClip?.id ?: history.current.mainAt(history.current.playheadUs)?.first?.id
            ?: return copy(message = "Select a clip first.")
        return previewOutcome(EditorLooks.setSpeed(history.current, clipId, hundredths))
    }

    /** Live slider preview for clip color; call [commitPreview] when the drag ends. */
    fun previewColor(color: ClipColor): EditorSession {
        val clipId = selectedClip?.id ?: history.current.mainAt(history.current.playheadUs)?.first?.id
            ?: return copy(message = "Select a clip first.")
        return previewOutcome(EditorLooks.setColor(history.current, clipId, color))
    }

    /** Live slider preview for clip transform; call [commitPreview] when the drag ends. */
    fun previewTransform(transform: ClipTransform): EditorSession {
        val clip = selectedClip ?: history.current.mainAt(history.current.playheadUs)?.first
            ?: return copy(message = "Select a clip first.")
        val at = history.current.playheadUs
        val outcome = EditorLayers.setTransform(history.current, clip.id, transform, at)
        val next = previewOutcome(outcome)
        if (outcome !is EditOutcome.Applied) return next
        val afterClip = next.pending?.clip(clip.id) ?: return next
        val notice = EditorLayers.keyframeEditNotice(clip, afterClip, transform.scale, at)
        return if (notice != null) next.copy(message = notice) else next
    }

    /** Live slider preview for the dissolve length on the nearest cut. */
    fun previewDissolve(durationUs: Long): EditorSession {
        val cut = EditorLookRender.nearestCutUs(history.current, history.current.playheadUs)
            ?: return copy(message = "A dissolve goes on a cut between two clips.")
        return if (durationUs <= 0L) {
            previewOutcome(EditorLooks.removeTransition(history.current, cut))
        } else {
            previewOutcome(EditorLooks.addTransition(history.current, cut, durationUs))
        }
    }

    /** Commits the current live preview as one undo step. */
    fun commitPreview(label: String): EditorSession {
        val shown = pending ?: return this
        val keptMessage = message
        val keptKf = selectedKeyframe
        val committed = copy(pending = null).apply(EditOutcome.Applied(shown, label))
        return committed.copy(
            message = keptMessage ?: committed.message,
            selectedKeyframe = keptKf,
        )
    }

    fun activeDissolveDurationUs(): Long {
        val cut = EditorLookRender.nearestCutUs(project, project.playheadUs) ?: return 0L
        val left = project.mainTrack.clips.firstOrNull { it.endUs == cut } ?: return 0L
        return project.transitions.firstOrNull { it.leftClipId == left.id }?.durationUs ?: 0L
    }

    fun maxDissolveDurationUs(): Long {
        val cut = EditorLookRender.nearestCutUs(project, project.playheadUs) ?: return 0L
        val left = project.mainTrack.clips.firstOrNull { it.endUs == cut } ?: return 0L
        val right = project.mainTrack.clips.firstOrNull { it.startUs == cut } ?: return 0L
        return EditorLooks.maxTransition(left, right).coerceAtMost(2_000_000L)
    }

    fun saveTitle(id: String?, text: String, secondText: String, y: Float, size: Float): EditorSession {
        val p = history.current
        if (id == null) {
            val outcome = EditorLooks.addTitle(p, p.playheadUs, text, secondText)
            if (outcome !is EditOutcome.Applied) return apply(outcome)
            val added = outcome.project.titles.maxByOrNull { it.id.removePrefix("t").toLongOrNull() ?: 0L }
            val finalOutcome = if (added != null && (added.y != y || added.size != size)) {
                val updated = EditorLooks.updateTitle(outcome.project, added.copy(y = y, size = size))
                if (updated is EditOutcome.Applied) updated else outcome
            } else {
                outcome
            }
            return apply(finalOutcome).copy(selectedTitleId = added?.id)
        }
        val old = p.titles.firstOrNull { it.id == id } ?: return copy(message = "That title is gone.", selectedTitleId = null)
        return apply(EditorLooks.updateTitle(p, old.copy(text = text.trim(), secondText = secondText.trim(), y = y, size = size)))
            .copy(selectedTitleId = id)
    }

    fun removeTitle(id: String): EditorSession =
        apply(EditorLooks.removeTitle(history.current, id)).copy(selectedTitleId = if (selectedTitleId == id) null else selectedTitleId)

    fun selectTitle(id: String?): EditorSession {
        val title = id?.let { tid -> history.current.titles.firstOrNull { it.id == tid } } ?: return copy(selectedTitleId = null)
        return seek(title.startUs).copy(selectedTitleId = title.id, message = null)
    }

    fun setDissolve(durationUs: Long): EditorSession {
        val p = history.current
        val cut = EditorLookRender.nearestCutUs(p, p.playheadUs)
            ?: return copy(message = "A dissolve goes on a cut between two clips.")
        return apply(EditorLooks.addTransition(p, cut, durationUs))
    }

    fun removeDissolve(): EditorSession {
        val p = history.current
        val cut = EditorLookRender.nearestCutUs(p, p.playheadUs) ?: return copy(message = "No cut on the main strip.")
        return apply(EditorLooks.removeTransition(p, cut))
    }

    /** "Scale 50% · Move 22%, 22% · Turn 0° · Opacity 100%", with the keyframe count when animated. */
    fun pictureSummary(): String? {
        val clip = selectedClip ?: return null
        val t = EditorLayers.transformAt(clip, project.playheadUs)
        fun pct(f: Float) = kotlin.math.round(f * 100f).toInt()
        val turn = (kotlin.math.round(t.rotationDeg * 10f) / 10f).let { if (it == kotlin.math.floor(it)) it.toInt().toString() else it.toString() }
        val keys = if (!clip.hasKeyframes) "" else " · ${clip.allPropertyKeys().map { it.sourceUs }.distinct().size} keyframes"
        return "Scale ${pct(t.scale)}% · Move ${pct(t.x)}%, ${pct(t.y)}% · Turn $turn° · Opacity ${pct(t.opacity)}%$keys"
    }

    // --- Picture (stage 4) ---------------------------------------------------------------------

    /** One press of a Picture step button: scale and opacity by 10%, move by 5%, turn by [steps] degrees. */
    fun nudge(kind: PictureNudge, steps: Int): EditorSession {
        val clip = selectedClip ?: history.current.mainAt(history.current.playheadUs)?.first
            ?: return copy(message = "Select a clip first.")
        val at = project.playheadUs
        val t = EditorLayers.transformAt(clip, at)
        val next = when (kind) {
            PictureNudge.SCALE -> t.copy(scale = ((t.scale * 10f).let { kotlin.math.round(it) } + steps) / 10f)
            PictureNudge.MOVE_X -> t.copy(x = ((t.x * 20f).let { kotlin.math.round(it) } + steps) / 20f)
            PictureNudge.MOVE_Y -> t.copy(y = ((t.y * 20f).let { kotlin.math.round(it) } + steps) / 20f)
            PictureNudge.TURN -> t.copy(rotationDeg = t.rotationDeg + steps)
            PictureNudge.OPACITY -> t.copy(opacity = ((t.opacity * 10f).let { kotlin.math.round(it) } + steps) / 10f)
        }
        val outcome = EditorLayers.setTransform(history.current, clip.id, next, at)
        val applied = apply(outcome)
        if (outcome !is EditOutcome.Applied) return applied
        val afterClip = applied.history.current.clip(clip.id) ?: return applied
        val notice = EditorLayers.keyframeEditNotice(clip, afterClip, next.scale, at)
        return if (notice != null) applied.copy(message = notice) else applied
    }

    fun addKeyframeHere(): EditorSession {
        val clip = selectedClip ?: history.current.mainAt(history.current.playheadUs)?.first
            ?: return copy(message = "Select a clip first.")
        return apply(EditorLayers.addKeyframe(history.current, clip.id, history.current.playheadUs))
            .let {
                when {
                    it.history === history && it.message == null -> it.copy(message = "There is a keyframe here already.")
                    // Says what happened and what to do next (owner report, 23 December 2026 PKT:
                    // "Keyframe opens nothing").
                    it.history !== history && it.message == null -> it.copy(
                        message = "Keyframe added at ${EditorTime.format(history.current.playheadUs)}. Move the playhead, then scale or move the picture to animate it.",
                    )
                    else -> it
                }
            }
    }

    fun removeKeyframeHere(): EditorSession {
        val clip = selectedClip ?: history.current.mainAt(history.current.playheadUs)?.first
            ?: return copy(message = "Select a clip first.")
        return apply(EditorLayers.removeKeyframe(history.current, clip.id, history.current.playheadUs))
    }

    fun resetPicture(): EditorSession {
        val clip = selectedClip ?: history.current.mainAt(history.current.playheadUs)?.first
            ?: return copy(message = "Select a clip first.")
        return apply(EditorLayers.resetTransform(history.current, clip.id)).copy(selectedKeyframe = null)
    }

    fun selectKeyframe(clipId: String, property: KeyframeProperty, sourceUs: Long): EditorSession {
        val clip = project.clip(clipId) ?: return this
        val seqUs = clip.sequenceAt(sourceUs)
        return seek(seqUs).copy(
            history = history.move { it.copy(playheadUs = seqUs, selectedClipIds = setOf(clipId)) },
            selectedKeyframe = SelectedKeyframe(clipId, property, sourceUs),
            message = "${property.label} keyframe at ${EditorTime.format(seqUs)}. Drag to move or tap Delete.",
        )
    }

    fun togglePropertyKeyframe(property: KeyframeProperty): EditorSession {
        val clip = selectedClip ?: history.current.mainAt(history.current.playheadUs)?.first
            ?: return copy(message = "Select a clip first.")
        val at = history.current.playheadUs
        val outcome = EditorLayers.togglePropertyKeyframe(history.current, clip.id, property, at)
        val applied = apply(outcome)
        if (outcome !is EditOutcome.Applied) return applied
        val srcAt = clip.sourceAt(at.coerceIn(clip.startUs, clip.endUs))
        val exists = applied.history.current.clip(clip.id)?.allPropertyKeys()
            ?.any { it.property == property && kotlin.math.abs(it.sourceUs - srcAt) <= 1_000L } == true
        return applied.copy(
            selectedKeyframe = if (exists) SelectedKeyframe(clip.id, property, srcAt) else null,
            message = if (exists) "${property.label} keyframe added at ${EditorTime.format(at)}." else "${property.label} keyframe removed.",
        )
    }

    fun previewPropertyValue(property: KeyframeProperty, value: Float, valueY: Float = 0f): EditorSession {
        val clip = selectedClip ?: history.current.mainAt(history.current.playheadUs)?.first
            ?: return copy(message = "Select a clip first.")
        val at = history.current.playheadUs
        val outcome = EditorLayers.setPropertyValue(history.current, clip.id, property, value, valueY, at)
        val next = previewOutcome(outcome)
        if (outcome !is EditOutcome.Applied) return next
        val afterClip = next.pending?.clip(clip.id) ?: return next
        val srcAt = afterClip.sourceAt(at.coerceIn(afterClip.startUs, afterClip.endUs))
        val requestedScale = if (property == KeyframeProperty.SCALE) value else EditorLayers.transformAt(clip, at).scale
        val notice = EditorLayers.keyframeEditNotice(clip, afterClip, requestedScale, at)
        val keyed = afterClip.allPropertyKeys().any { it.property == property && kotlin.math.abs(it.sourceUs - srcAt) <= 1_000L }
        return next.copy(
            message = notice ?: next.message,
            selectedKeyframe = if (keyed) SelectedKeyframe(clip.id, property, srcAt) else next.selectedKeyframe,
        )
    }

    fun jumpKeyframe(property: KeyframeProperty?, forward: Boolean): EditorSession {
        val clip = selectedClip ?: history.current.mainAt(history.current.playheadUs)?.first
            ?: return copy(message = "Select a clip first.")
        val targetSeq = EditorLayers.jumpPropertyKeyframe(clip, property, project.playheadUs, forward)
            ?: return copy(message = if (forward) "No later keyframe." else "No earlier keyframe.")
        val targetSrc = clip.sourceAt(targetSeq)
        val match = clip.allPropertyKeys().firstOrNull {
            (property == null || it.property == property) && kotlin.math.abs(it.sourceUs - targetSrc) <= 1_000L
        }
        return seek(targetSeq).copy(
            selectedKeyframe = match?.let { SelectedKeyframe(clip.id, it.property, it.sourceUs) },
            message = match?.let { "${it.property.label} keyframe at ${EditorTime.format(targetSeq)} (${it.ease.label})." },
        )
    }

    fun deleteSelectedKeyframe(property: KeyframeProperty?): EditorSession {
        val clip = selectedClip ?: history.current.mainAt(history.current.playheadUs)?.first
            ?: return copy(message = "Select a clip first.")
        val sel = selectedKeyframe?.takeIf { it.clipId == clip.id && (property == null || it.property == property) }
        val target = sel ?: run {
            val srcAt = clip.sourceAt(history.current.playheadUs.coerceIn(clip.startUs, clip.endUs))
            clip.allPropertyKeys()
                .firstOrNull { (property == null || it.property == property) && kotlin.math.abs(it.sourceUs - srcAt) <= 1_000L }
                ?.let { SelectedKeyframe(clip.id, it.property, it.sourceUs) }
        } ?: return copy(message = "Tap a keyframe diamond first to delete it.")
        return apply(EditorLayers.deletePropertyKeyframe(history.current, target.clipId, target.property, target.sourceUs))
            .copy(selectedKeyframe = null)
    }

    fun previewMoveKeyframe(clipId: String, property: KeyframeProperty, fromSourceUs: Long, toSourceUs: Long): EditorSession {
        val outcome = EditorLayers.movePropertyKeyframe(history.current, clipId, property, fromSourceUs, toSourceUs)
        val next = previewOutcome(outcome)
        if (outcome !is EditOutcome.Applied) return next
        val moved = next.pending?.clip(clipId) ?: return next
        val clampedTo = toSourceUs.coerceIn(moved.sourceInUs, moved.sourceOutUs)
        return next.copy(selectedKeyframe = SelectedKeyframe(clipId, property, clampedTo))
    }

    fun setKeyframeEase(property: KeyframeProperty, ease: KeyframeEase): EditorSession {
        val clip = selectedClip ?: history.current.mainAt(history.current.playheadUs)?.first
            ?: return copy(message = "Select a clip first.")
        val srcAt = clip.sourceAt(history.current.playheadUs.coerceIn(clip.startUs, clip.endUs))
        val target = selectedKeyframe?.takeIf { it.clipId == clip.id && it.property == property }
            ?: clip.allPropertyKeys()
                .firstOrNull { it.property == property && kotlin.math.abs(it.sourceUs - srcAt) <= 1_000L }
                ?.let { SelectedKeyframe(clip.id, it.property, it.sourceUs) }
            ?: return copy(message = "Add or tap a ${property.label.lowercase()} keyframe first.")
        return apply(EditorLayers.setPropertyKeyframeEase(history.current, target.clipId, target.property, target.sourceUs, ease))
            .copy(selectedKeyframe = target)
    }

    /** Resets the picture at the playhead back to neutral without clearing existing keyframes. */
    fun resetPictureKeepKeyframes(): EditorSession {
        val clip = selectedClip ?: history.current.mainAt(history.current.playheadUs)?.first
            ?: return copy(message = "Select a clip first.")
        val at = history.current.playheadUs
        val outcome = EditorLayers.setTransform(history.current, clip.id, ClipTransform.NONE, at)
        return apply(outcome).let { updated ->
            if (updated.history !== history) {
                updated.copy(message = "Reset at ${EditorTime.format(at)} (keyframes kept).")
            } else {
                updated
            }
        }
    }

    /** Adds a picture layer (V2 and up) on top. */
    fun addLayer(): EditorSession = apply(EditorLayers.addOverlayTrack(history.current))

    /** Removes the topmost empty picture layer. */
    fun removeEmptyLayer(): EditorSession {
        val empty = history.current.tracks.lastOrNull { it.kind == TrackKind.OVERLAY && it.clips.isEmpty() }
            ?: return copy(message = "There is no empty picture layer.")
        return apply(EditorLayers.removeOverlayTrack(history.current, empty.id))
    }

    /**
     * Paste as picture in picture: the copy goes on the target layer at the playhead (a new layer
     * when there is none), small in the lower right, as one undo step. The main strip stays put.
     */
    fun pastePicture(): EditorSession {
        var p = history.current
        // The layer of the selected clip comes first, then the chosen target, as for other edits (Codex P2).
        val target = (p.selectedClipIds.firstNotNullOfOrNull { p.trackOf(it) } ?: p.targetTrackId?.let { p.track(it) })
            ?.takeIf { it.kind == TrackKind.OVERLAY }
            ?: p.tracks.lastOrNull { it.kind == TrackKind.OVERLAY }
        val trackId = if (target != null) {
            target.id
        } else {
            p = (EditorLayers.addOverlayTrack(p) as? EditOutcome.Applied)?.project ?: return copy(message = "No more picture layers can be added.")
            p.tracks.last().id
        }
        val outcome = EditorLayers.pasteOverlay(p, clipboard, trackId, p.playheadUs)
        return apply(outcome).copy(tool = EditorTool.NONE)
    }

    private fun summary(inUs: Long, outUs: Long, lengthUs: Long) =
        "In ${EditorTime.format(inUs)} · Out ${EditorTime.format(outUs)} · Duration ${EditorTime.formatDuration(lengthUs)}"

    /**
     * Builds the timeline project that an export renders. For Whole this is the current project;
     * for Part (`selectionOnly = true`) it slices the marked range or selected clips along with
     * every overlapping overlay layer, title, and dissolve, shifting all times so the part starts
     * at 0 while keeping keyframes in source time so preview and export match at every moment.
     */
    fun exportProject(selectionOnly: Boolean): EditorProject? {
        val p = history.current
        if (!selectionOnly) return p
        val mark = p.mark
        if (tool == EditorTool.MARK && mark != null) {
            if (mark.isEmpty) return null
            val mainTouched = p.mainTrack.clips.filter { it.startUs < mark.endUs && it.endUs > mark.startUs }
            if (mainTouched.any { it.ramp != SpeedRamp.NONE && (it.startUs < mark.startUs || it.endUs > mark.endUs) }) {
                return null
            }
            fun sliceInMark(clips: List<EditorClip>): List<EditorClip> =
                clips.filter { it.startUs < mark.endUs && it.endUs > mark.startUs }
                    .mapNotNull { c ->
                        val partStart = maxOf(c.startUs, mark.startUs)
                        val partEnd = minOf(c.endUs, mark.endUs)
                        val srcIn = c.sourceAt(partStart)
                        val srcOut = if (partEnd == c.endUs) c.sourceOutUs else c.sourceAt(partEnd)
                        if (srcOut <= srcIn) return@mapNotNull null
                        val keepRamp = if (c.ramp != SpeedRamp.NONE && (c.startUs < mark.startUs || c.endUs > mark.endUs)) {
                            SpeedRamp.NONE
                        } else {
                            c.ramp
                        }
                        c.copy(sourceInUs = srcIn, sourceOutUs = srcOut, startUs = partStart, ramp = keepRamp)
                    }
            val mainSliced = sliceInMark(p.mainTrack.clips)
            val overlayTracksSliced = p.tracks
                .filter { it.kind == TrackKind.OVERLAY }
                .map { t -> t to sliceInMark(t.clips) }
            val titleMatches = p.titles.filter { it.startUs < mark.endUs && it.endUs > mark.startUs }
            if (mainSliced.isEmpty() && overlayTracksSliced.all { it.second.isEmpty() }) return null
            val originCandidates = buildList {
                mainSliced.minOfOrNull { it.startUs }?.let(::add)
                overlayTracksSliced.mapNotNull { (_, clips) -> clips.minOfOrNull { it.startUs } }.forEach(::add)
                if (titleMatches.isNotEmpty()) {
                    titleMatches.minOfOrNull { maxOf(it.startUs, mark.startUs) }?.let(::add)
                }
            }
            val originUs = originCandidates.minOrNull() ?: mark.startUs
            val shiftedMain = mainSliced.map { it.copy(startUs = it.startUs - originUs) }.sortedBy { it.startUs }
            val shiftedOverlays = overlayTracksSliced.map { (t, clips) ->
                t.copy(clips = clips.map { it.copy(startUs = it.startUs - originUs) }.sortedBy { it.startUs })
            }
            val partEndShifted = maxOf(
                shiftedMain.maxOfOrNull { it.endUs } ?: 0L,
                shiftedOverlays.maxOfOrNull { it.endUs } ?: 0L,
            )
            val shiftedTitles = titleMatches.mapNotNull { t ->
                val st = (maxOf(t.startUs, mark.startUs) - originUs).coerceAtLeast(0L)
                val en = (minOf(t.endUs, mark.endUs) - originUs).coerceAtMost(partEndShifted)
                if (en <= st) null else t.copy(startUs = st, endUs = en)
            }
            val shiftedTransitions = p.transitions.mapNotNull { tr ->
                val l = shiftedMain.firstOrNull { it.id == tr.leftClipId } ?: return@mapNotNull null
                val r = shiftedMain.firstOrNull { it.id == tr.rightClipId } ?: return@mapNotNull null
                if (l.endUs != r.startUs) return@mapNotNull null
                val dur = tr.durationUs.coerceAtMost(minOf(l.durationUs, r.durationUs) * 2L)
                if (dur < EditorEdits.MIN_CLIP_US) null else tr.copy(durationUs = dur)
            }
            return p.copy(
                tracks = listOf(p.mainTrack.copy(clips = shiftedMain)) + shiftedOverlays,
                playheadUs = 0L,
                selectedClipIds = emptySet(),
                mark = null,
                titles = shiftedTitles,
                transitions = shiftedTransitions,
            )
        }
        val selectedClips: List<EditorClip> = when {
            p.selectedClipIds.isNotEmpty() -> p.selectedClipIds.mapNotNull { p.clip(it) }.sortedBy { it.startUs }
            else -> listOfNotNull(p.mainAt(p.playheadUs)?.first)
        }
        if (selectedClips.isEmpty()) return null
        val trackIds = selectedClips.mapNotNull { p.trackOf(it.id)?.id }.distinct()
        if (trackIds.size > 1) return null
        val sourceTrack = p.track(trackIds.single()) ?: return null
        val originUs = selectedClips.minOf { it.startUs }
        val shiftedSelected = selectedClips.map { it.copy(startUs = it.startUs - originUs) }.sortedBy { it.startUs }
        val intervals = selectedClips.map { it.startUs to it.endUs }
        val shiftedTitles = p.titles.flatMap { t ->
            intervals.mapNotNull { (a, b) ->
                if (t.startUs >= b || t.endUs <= a) return@mapNotNull null
                val st = maxOf(t.startUs, a) - originUs
                val en = minOf(t.endUs, b) - originUs
                if (en <= st) null else t.copy(id = if (intervals.size == 1) t.id else "${t.id}_$st", startUs = st, endUs = en)
            }
        }
        if (sourceTrack.kind == TrackKind.OVERLAY) {
            return p.copy(
                tracks = listOf(p.mainTrack.copy(clips = shiftedSelected)),
                playheadUs = 0L,
                selectedClipIds = emptySet(),
                mark = null,
                titles = shiftedTitles,
                transitions = emptyList(),
            )
        }
        val shiftedOverlays = p.tracks
            .filter { it.kind == TrackKind.OVERLAY }
            .map { t ->
                val sliced = t.clips.flatMap { c ->
                    intervals.mapNotNull { (a, b) ->
                        if (c.startUs >= b || c.endUs <= a) return@mapNotNull null
                        val partStart = maxOf(c.startUs, a)
                        val partEnd = minOf(c.endUs, b)
                        val srcIn = c.sourceAt(partStart)
                        val srcOut = if (partEnd == c.endUs) c.sourceOutUs else c.sourceAt(partEnd)
                        if (srcOut <= srcIn) return@mapNotNull null
                        val keepRamp = if (c.ramp != SpeedRamp.NONE && (c.startUs < a || c.endUs > b)) {
                            SpeedRamp.NONE
                        } else {
                            c.ramp
                        }
                        c.copy(
                            id = "${c.id}_${partStart - originUs}",
                            sourceInUs = srcIn,
                            sourceOutUs = srcOut,
                            startUs = partStart - originUs,
                            ramp = keepRamp,
                        )
                    }
                }.sortedBy { it.startUs }
                t.copy(clips = sliced)
            }
        val shiftedTransitions = p.transitions.mapNotNull { tr ->
            val l = shiftedSelected.firstOrNull { it.id == tr.leftClipId } ?: return@mapNotNull null
            val r = shiftedSelected.firstOrNull { it.id == tr.rightClipId } ?: return@mapNotNull null
            if (l.endUs != r.startUs) return@mapNotNull null
            val dur = tr.durationUs.coerceAtMost(minOf(l.durationUs, r.durationUs) * 2L)
            if (dur < EditorEdits.MIN_CLIP_US) null else tr.copy(durationUs = dur)
        }
        return p.copy(
            tracks = listOf(p.mainTrack.copy(clips = shiftedSelected)) + shiftedOverlays,
            playheadUs = 0L,
            selectedClipIds = emptySet(),
            mark = null,
            titles = shiftedTitles,
            transitions = shiftedTransitions,
        )
    }

    /** Returns the [ExportLayerPlan] for Whole or Part export, or null when the fast trim path applies. */
    fun exportLayerPlan(selectionOnly: Boolean): ExportLayerPlan? =
        exportProject(selectionOnly)?.let { ExportLayerPlan.of(it) }

    /**
     * What an export renders, in order: for the whole video every main-strip clip, for a
     * selection the marked range or the selected clips (the clip exporter). Null with a reason
     * in [message] when there is nothing to export.
     */
    fun exportPieces(selectionOnly: Boolean): List<ExportPiece>? {
        val target = exportProject(selectionOnly) ?: return null
        ExportLayerPlan.of(target)?.let { return it.main }
        val p = target
        val clips: List<EditorClipboard.Entry> = p.mainTrack.clips.map {
            EditorClipboard.Entry(it.mediaId, it.startUs, it.sourceInUs, it.sourceOutUs, it.speedHundredths, color = it.color, ramp = it.ramp, crop = it.crop)
        }
        // A gap left by Lift exports as a stretch of black with silence, at its own length.
        val pieces = ArrayList<ExportPiece>()
        var cursor = clips.minOfOrNull { it.offsetUs }?.coerceAtMost(0L) ?: 0L
        for (e in clips.sortedBy { it.offsetUs }) {
            val media = p.mediaById(e.mediaId) ?: continue
            if (e.offsetUs > cursor) pieces += ExportPiece(null, 0L, e.offsetUs - cursor)
            pieces += rampPieces(media.uri, e.sourceInUs, e.sourceOutUs, e.speedHundredths, e.ramp, e.color)
            cursor = e.offsetUs + e.durationUs
        }
        // A gap at the very start or end of the export is left out: it would only add black.
        while (pieces.firstOrNull()?.isGap == true) pieces.removeAt(0)
        // Only picture layers left (the main strip lifted away): the whole video is black under
        // them, as long as the timeline (Codex P2).
        if (!selectionOnly && pieces.none { !it.isGap } && p.tracks.any { it.kind == TrackKind.OVERLAY && it.clips.isNotEmpty() }) {
            return listOf(ExportPiece(null, 0L, p.durationUs))
        }
        return pieces.takeIf { list -> list.any { !it.isGap } }
    }

    companion object {
        /** A new session on [project]; [startRange] (from Review or A-B) becomes the mark. */
        fun open(project: EditorProject, startRange: TimeRange? = null): EditorSession {
            val withMark = startRange?.takeIf { !it.isEmpty && it.endUs <= project.durationUs }
                ?.let { project.copy(mark = it) } ?: project
            return EditorSession(
                history = EditorHistory(withMark),
                tool = if (withMark.mark != null && startRange != null) EditorTool.MARK else EditorTool.NONE,
            )
        }
    }
}

/** [mark] limited to a timeline [durationUs] long, or null when no usable part of it is left. */
internal fun fitMark(mark: TimeRange?, durationUs: Long): TimeRange? {
    mark ?: return null
    if (mark.startUs >= durationUs) return null
    val end = mark.endUs.coerceAtMost(durationUs)
    val start = mark.startUs.coerceAtMost(end - EditorEdits.MIN_CLIP_US)
    return if (start < 0L) null else TimeRange(start, end)
}

/**
 * Stage 4: what a whole-video export with picture layers renders. [main] is the main strip (its
 * sound is the only sound), [layers] the picture layers top first, each from the start with gaps
 * where it is empty. [pictureAt] gives an input's picture settings at a time: inputs 0 until
 * layers.size are the layers, the last input is the main strip.
 */
data class ExportLayerPlan(val main: List<ExportPiece>, val layers: List<List<ExportPiece>>, val project: EditorProject) {
    private val trackIds: List<String> =
        project.tracks.filter { it.kind == TrackKind.OVERLAY }.map { it.id }.reversed() + project.mainTrack.id

    val mainHasPictureTransform: Boolean
        get() = project.mainTrack.clips.any { !it.transform.isNone || it.hasKeyframes || !it.crop.isNone }

    /** First main-track clip's crop, setting the output video shape. */
    val outputCrop: ClipCrop get() = project.outputCrop()

    val hasOutputCrop: Boolean get() = !outputCrop.isNone

    fun cropAt(input: Int, timeUs: Long): ClipCrop {
        val track = trackIds.getOrNull(input)?.let { project.track(it) } ?: return ClipCrop.NONE
        val clip = track.clips.firstOrNull { it.contains(timeUs) } ?: return ClipCrop.NONE
        return clip.crop
    }

    val hasOverlays: Boolean get() = layers.any { list -> list.any { !it.isGap } }

    fun pictureAt(input: Int, timeUs: Long): ClipTransform {
        val track = trackIds.getOrNull(input)?.let { project.track(it) } ?: return ClipTransform.NONE
        // A layer with no clip at this time is hidden: its padding must not cover what is below.
        val clip = track.clips.firstOrNull { it.contains(timeUs) }
            ?: return if (track.kind == TrackKind.OVERLAY) HIDDEN else ClipTransform.NONE
        return EditorLayers.transformAt(clip, timeUs)
    }

    companion object {
        /** How a layer looks where it has no clip: not at all. */
        val HIDDEN = ClipTransform(opacity = 0f)

        /** Null when nothing needs compositing, speed, color, titles or dissolves. */
        fun of(project: EditorProject): ExportLayerPlan? {
            val overlays = project.tracks.filter { it.kind == TrackKind.OVERLAY && it.clips.isNotEmpty() }
            val mainChanged = project.mainTrack.clips.any {
                !it.transform.isNone || it.hasKeyframes || !it.color.isNone || !it.crop.isNone || it.speedHundredths != 100 || it.ramp != SpeedRamp.NONE
            }
            val layersHaveLooks = overlays.any { t -> t.clips.any { !it.color.isNone || it.speedHundredths != 100 } }
            val hasStage5 = project.titles.isNotEmpty() || project.transitions.isNotEmpty()
            if (overlays.isEmpty() && !mainChanged && !layersHaveLooks && !hasStage5) return null
            // Every input runs from the timeline's start to its end, gaps included, so the layers
            // line up in time and the first input never ends before the others (Codex P1).
            val total = project.durationUs
            fun piecesOf(t: EditorTrack): List<ExportPiece> {
                val out = ArrayList<ExportPiece>()
                var cursor = 0L
                for (c in t.clips.sortedBy { it.startUs }) {
                    val media = project.mediaById(c.mediaId) ?: continue
                    if (c.startUs > cursor) out += ExportPiece(null, 0L, c.startUs - cursor)
                    out += rampPieces(media.uri, c.sourceInUs, c.sourceOutUs, c.speedHundredths, c.ramp, c.color, clipId = c.id, crop = c.crop)
                    cursor = c.endUs
                }
                // An empty layer stays empty; an empty main strip is black for the whole timeline.
                if (total > cursor && (out.isNotEmpty() || t.kind == TrackKind.MAIN)) out += ExportPiece(null, 0L, total - cursor)
                return out
            }
            val layers = project.tracks.filter { it.kind == TrackKind.OVERLAY }.reversed().map(::piecesOf)
            return ExportLayerPlan(piecesOf(project.mainTrack), layers, project)
        }
    }
}

/**
 * A clip's source as export pieces: one piece, or with a speed ramp one constant-speed piece per
 * ramp step, so the export follows the same steps as the timeline and the preview (stage 5c).
 */
internal fun rampPieces(
    uri: String,
    sourceInUs: Long,
    sourceOutUs: Long,
    hundredths: Int,
    ramp: SpeedRamp,
    color: ClipColor,
    clipId: String? = null,
    crop: ClipCrop = ClipCrop.NONE,
): List<ExportPiece> =
    EditorRamps.steps(sourceInUs, sourceOutUs, hundredths, ramp).map { s ->
        ExportPiece(
            uri,
            sourceInUs + s.sourceStartUs,
            sourceInUs + s.sourceEndUs,
            speedHundredths = s.hundredths,
            color = color,
            clipId = clipId,
            crop = crop,
        )
    }

/** One stretch of a source to render, in source time, with optional stage 5 speed, color, and crop. */
data class ExportPiece(
    val uri: String?,
    val startUs: Long,
    val endUs: Long,
    val speedHundredths: Int = 100,
    val color: ClipColor = ClipColor.NONE,
    val clipId: String? = null,
    val crop: ClipCrop = ClipCrop.NONE,
) {
    val sourceDurationUs: Long get() = endUs - startUs
    val durationUs: Long get() = if (isGap || speedHundredths == 100) sourceDurationUs else EditorLooks.durationAt(sourceDurationUs, speedHundredths)

    /** A stretch of black with silence (a gap on the timeline); [uri] is null. */
    val isGap: Boolean get() = uri == null
}

/** Top-level categories in the CapCut-style single bottom icon bar, in exact order. */
enum class EditorBarCategory(val label: String, val tag: String) {
    ADVANCED("Advanced", "video-editor-tab-advanced"),
    SPEED("Speed", "video-editor-tab-speed"),
    COLOR("Color", "video-editor-tab-color"),
    TEXT("Text", "video-editor-tab-text"),
    TRANSITIONS("Transitions", "video-editor-tab-transitions"),
    LAYERS("Layers", "video-editor-tab-layers"),
    /** On-device tools (captions, reframe, silences, and person only), last on the bar. */
    AI("AI tools", "video-editor-tab-ai"),
}

/**
 * Navigation state of the 3-level CapCut-style editor bar:
 * level 1 = top categories, level 2 = category sub-tools with back arrow,
 * level 3 = compact quarter-screen adjustment panel with Tick save / X cancel.
 */
data class EditorUiNavState(
    val level: Int = 1,
    val category: EditorBarCategory? = null,
    val subToolId: String? = null,
) {
    fun enterCategory(cat: EditorBarCategory): EditorUiNavState =
        EditorUiNavState(level = 2, category = cat, subToolId = null)

    fun enterSubTool(cat: EditorBarCategory, id: String): EditorUiNavState =
        EditorUiNavState(level = 3, category = cat, subToolId = id)

    fun back(): EditorUiNavState = when {
        level >= 3 && category != null -> EditorUiNavState(level = 2, category = category, subToolId = null)
        level == 2 -> EditorUiNavState(level = 1, category = null, subToolId = null)
        else -> this
    }

    /** Tapping a clip jumps from level 1 straight into contextual level 2 tools. */
    fun onClipSelected(hasSelection: Boolean): EditorUiNavState = when {
        hasSelection && level == 1 -> enterCategory(EditorBarCategory.LAYERS)
        !hasSelection && level > 1 && category == EditorBarCategory.LAYERS -> EditorUiNavState()
        else -> this
    }
}
