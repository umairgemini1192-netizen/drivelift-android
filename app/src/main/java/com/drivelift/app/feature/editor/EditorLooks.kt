package com.drivelift.app.feature.editor

/**
 * Stage 5 of the video editor (brief sections 7 and 7A): a clip's speed from 0.05x to 2.00x in
 * hundredths, its color, titles with an optional second language line, and dissolves at cuts.
 * Pure functions in the same all-or-nothing style as the other edit files.
 */
object EditorLooks {

    const val MIN_SPEED = 5
    const val MAX_SPEED = 200

    private fun lockedReason(track: EditorTrack): String = "Track ${track.id} is locked. Unlock it to change it."

    // --- Speed ---------------------------------------------------------------------------------

    /**
     * Plays the clip at [hundredths] (5 is 0.05x, 200 is 2.00x). The clip keeps its content and
     * start; its length becomes source length / speed, and later clips on the track move (ripple).
     * Transitions at its cuts are dropped when they no longer fit.
     */
    fun setSpeed(project: EditorProject, clipId: String, hundredths: Int): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        if (hundredths !in MIN_SPEED..MAX_SPEED) return EditOutcome.Refused("Speed goes from 0.05x to 2.00x.")
        if (clip.speedHundredths == hundredths) return EditOutcome.NoChange
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val changed = clip.copy(speedHundredths = hundredths)
        val delta = changed.durationUs - clip.durationUs
        val clips = track.clips.map {
            when {
                it.id == clipId -> changed
                it.startUs >= clip.endUs -> it.copy(startUs = it.startUs + delta)
                else -> it
            }
        }
        val moved = project.withTrack(track.copy(clips = clips))
        return EditOutcome.Applied(moved.copy(transitions = fitTransitions(moved)), "Speed ${label(hundredths)}")
    }

    /** "0.05x", "1.00x", "1.93x". */
    fun label(hundredths: Int): String = "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}x"

    /** How long [sourceUs] of video lasts at [hundredths]. */
    fun durationAt(sourceUs: Long, hundredths: Int): Long = sourceUs * 100 / hundredths

    // --- Color ---------------------------------------------------------------------------------

    fun setColor(project: EditorProject, clipId: String, color: ClipColor): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val c = ClipColor(color.brightness.coerceIn(-1f, 1f), color.contrast.coerceIn(-1f, 1f), color.saturation.coerceIn(-1f, 1f))
        if (c == clip.color) return EditOutcome.NoChange
        return EditOutcome.Applied(project.withTrack(track.copy(clips = track.clips.map { if (it.id == clipId) it.copy(color = c) else it })), "Color")
    }

    /** Copies [color] onto every clip on the main strip as one Undo-able edit. */
    fun applyColorToAll(project: EditorProject, color: ClipColor): EditOutcome {
        val track = project.mainTrack
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val c = ClipColor(color.brightness.coerceIn(-1f, 1f), color.contrast.coerceIn(-1f, 1f), color.saturation.coerceIn(-1f, 1f))
        val updated = track.clips.map { it.copy(color = c) }
        if (updated == track.clips) return EditOutcome.NoChange
        return EditOutcome.Applied(project.withTrack(track.copy(clips = updated)), "Color to all")
    }

    /** Copies [hundredths] speed onto every clip on the main strip (rippling positions) as one Undo-able edit. */
    fun applySpeedToAll(project: EditorProject, hundredths: Int): EditOutcome {
        val track = project.mainTrack
        if (hundredths !in MIN_SPEED..MAX_SPEED) return EditOutcome.Refused("Speed goes from 0.05x to 2.00x.")
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        var cursor = 0L
        var changed = false
        val sorted = track.clips.sortedBy { it.startUs }
        val updated = ArrayList<EditorClip>(sorted.size)
        for (clip in sorted) {
            if (clip.startUs > cursor) cursor = clip.startUs
            val next = clip.copy(speedHundredths = hundredths, startUs = cursor)
            if (next != clip) changed = true
            updated += next
            cursor = next.endUs
        }
        if (!changed) return EditOutcome.NoChange
        val moved = project.withTrack(track.copy(clips = updated))
        return EditOutcome.Applied(moved.copy(transitions = fitTransitions(moved)), "Speed to all")
    }

    /** Updates normalized crop and straightening angle for [clipId]. */
    fun setCrop(project: EditorProject, clipId: String, crop: ClipCrop): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val safe = crop.copy(
            left = crop.left.coerceIn(0f, 0.9f),
            top = crop.top.coerceIn(0f, 0.9f),
            right = crop.right.coerceIn((crop.left + 0.1f).coerceAtMost(1f), 1f),
            bottom = crop.bottom.coerceIn((crop.top + 0.1f).coerceAtMost(1f), 1f),
            rotationDeg = crop.rotationDeg.coerceIn(-45f, 45f),
        )
        if (safe == clip.crop) return EditOutcome.NoChange
        val srcAspect = project.aspectOf(clipId)
        val staged = project.withTrack(track.copy(clips = track.clips.map { if (it.id == clipId) it.copy(crop = safe) else it }))
        val outAspect = staged.outputAspect(srcAspect)
        val updatedClip = if (track.kind == TrackKind.MAIN) {
            val minScale = EditorLayers.coverFrame(ClipTransform(scale = 1f), safe, outAspect, srcAspect).scale
            clip.copy(
                crop = safe,
                transform = EditorLayers.coverFrame(clip.transform, safe, outAspect, srcAspect),
                keyframes = clip.keyframes.map { k -> k.copy(transform = EditorLayers.coverFrame(k.transform, safe, outAspect, srcAspect)) },
                propertyKeys = clip.propertyKeys.map { k ->
                    if (k.property == KeyframeProperty.SCALE && k.value < minScale) k.copy(value = minScale) else k
                },
            )
        } else {
            clip.copy(crop = safe)
        }
        return EditOutcome.Applied(
            project.withTrack(track.copy(clips = track.clips.map { if (it.id == clipId) updatedClip else it })),
            "Crop",
        )
    }

    // --- Titles --------------------------------------------------------------------------------

    /** Adds a title from [atUs] for [lengthUs] (cut to the timeline's end), selected for editing. */
    fun addTitle(project: EditorProject, atUs: Long, text: String, secondText: String = "", lengthUs: Long = 3 * EditorTime.SECOND_US): EditOutcome {
        if (text.isBlank() && secondText.isBlank()) return EditOutcome.Refused("Type the words for the title first.")
        val start = atUs.coerceIn(0L, project.durationUs)
        val end = (start + lengthUs).coerceAtMost(project.durationUs)
        if (end - start < EditorEdits.MIN_CLIP_US) return EditOutcome.Refused("Move the playhead before the end to add a title.")
        val title = EditorTitle("t${project.nextSerial}", start, end, text.trim(), secondText.trim())
        return EditOutcome.Applied(
            project.copy(titles = (project.titles + title).sortedBy { it.startUs }, nextSerial = project.nextSerial + 1),
            "Add title",
        )
    }

    /** Changes a title's words, times, size or place. */
    fun updateTitle(project: EditorProject, title: EditorTitle): EditOutcome {
        val old = project.titles.firstOrNull { it.id == title.id } ?: return EditOutcome.Refused("That title is gone.")
        if (title.text.isBlank() && title.secondText.isBlank()) return EditOutcome.Refused("A title needs some words.")
        val fixed = title.copy(
            startUs = title.startUs.coerceIn(0L, project.durationUs),
            endUs = title.endUs.coerceIn(0L, project.durationUs),
            size = title.size.coerceIn(0.02f, 0.3f),
            x = title.x.coerceIn(-0.5f, 0.5f),
            y = title.y.coerceIn(-0.5f, 0.5f),
        )
        if (fixed.durationUs < EditorEdits.MIN_CLIP_US) return EditOutcome.Refused("A title's end must come after its start.")
        if (fixed == old) return EditOutcome.NoChange
        return EditOutcome.Applied(project.copy(titles = project.titles.map { if (it.id == title.id) fixed else it }.sortedBy { it.startUs }), "Title")
    }

    fun removeTitle(project: EditorProject, titleId: String): EditOutcome {
        if (project.titles.none { it.id == titleId }) return EditOutcome.NoChange
        return EditOutcome.Applied(project.copy(titles = project.titles.filterNot { it.id == titleId }), "Remove title")
    }

    fun titlesAt(project: EditorProject, us: Long): List<EditorTitle> = project.titles.filter { it.contains(us) }

    // --- Transitions ---------------------------------------------------------------------------

    /** The longest dissolve a cut can take: half the shorter of the two clips. */
    fun maxTransition(left: EditorClip, right: EditorClip): Long = minOf(left.durationUs, right.durationUs) / 2

    /**
     * A dissolve of [durationUs] centred on the cut at [cutUs] on the main strip. The timeline keeps
     * its length: the two clips overlap only in the picture, and the sound cuts at the cut, so no
     * two sounds are ever heard together (brief section 6).
     */
    fun addTransition(project: EditorProject, cutUs: Long, durationUs: Long): EditOutcome {
        val track = project.mainTrack
        val left = track.clips.firstOrNull { it.endUs == cutUs }
        val right = track.clips.firstOrNull { it.startUs == cutUs }
        if (left == null || right == null) return EditOutcome.Refused("A dissolve goes on a cut between two clips.")
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        if (durationUs < EditorEdits.MIN_CLIP_US) return EditOutcome.Refused("A dissolve needs some length.")
        if (durationUs > maxTransition(left, right)) {
            return EditOutcome.Refused("This cut takes a dissolve of ${EditorTime.formatDuration(maxTransition(left, right))} at most.")
        }
        val existing = project.transitions.firstOrNull { it.leftClipId == left.id && it.rightClipId == right.id }
        if (existing?.durationUs == durationUs) return EditOutcome.NoChange
        val t = EditorTransition(left.id, right.id, durationUs)
        return EditOutcome.Applied(
            project.copy(transitions = project.transitions.filterNot { it.leftClipId == left.id && it.rightClipId == right.id } + t),
            "Dissolve",
        )
    }

    fun removeTransition(project: EditorProject, cutUs: Long): EditOutcome {
        val track = project.mainTrack
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val left = track.clips.firstOrNull { it.endUs == cutUs } ?: return EditOutcome.NoChange
        val kept = project.transitions.filterNot { it.leftClipId == left.id }
        if (kept.size == project.transitions.size) return EditOutcome.NoChange
        return EditOutcome.Applied(project.copy(transitions = kept), "Remove dissolve")
    }

    /** Keeps only transitions whose two clips still touch and still have room for them. */
    fun fitTransitions(project: EditorProject): List<EditorTransition> = project.transitions.filter { t ->
        val l = project.clip(t.leftClipId)
        val r = project.clip(t.rightClipId)
        l != null && r != null && l.endUs == r.startUs && t.durationUs <= maxTransition(l, r)
    }

    /**
     * How strongly the right clip shows at [us] near a cut with a dissolve: 0 before the dissolve,
     * rising in a straight line to 1 after it. Null when [us] is not inside a dissolve.
     */
    fun dissolveAt(project: EditorProject, us: Long): Pair<EditorTransition, Float>? {
        for (t in project.transitions) {
            val l = project.clip(t.leftClipId) ?: continue
            val start = l.endUs - t.durationUs / 2
            val end = start + t.durationUs
            if (us in start until end) return t to (us - start).toFloat() / t.durationUs.toFloat()
        }
        return null
    }
}
