package com.drivelift.app.feature.editor

import kotlin.math.roundToInt

/**
 * Stage 4 of the video editor (brief sections 6 and 7C): overlay tracks above the main strip for
 * picture in picture, and a clip's scale, position, rotation and opacity, fixed or changing over
 * time through keyframes. Only the main strip's sound is ever heard (section 6), so nothing here
 * carries sound.
 */
object EditorLayers {

    private fun lockedReason(track: EditorTrack): String = "Track ${track.id} is locked. Unlock it to change it."

    // --- Overlay tracks ------------------------------------------------------------------------

    /** Adds an empty overlay track above the others: V2, then V3 and so on. */
    fun addOverlayTrack(project: EditorProject): EditOutcome {
        val used = project.tracks.mapNotNull { it.id.removePrefix("V").toIntOrNull() }.toSet()
        val number = generateSequence(2) { it + 1 }.first { it !in used }
        if (project.tracks.size >= MAX_TRACKS) return EditOutcome.Refused("There can be at most ${MAX_TRACKS - 1} picture layers.")
        val track = EditorTrack("V$number", TrackKind.OVERLAY)
        return EditOutcome.Applied(project.copy(tracks = project.tracks + track, targetTrackId = track.id), "Add layer V$number")
    }

    /** Removes an overlay track; it must be empty, so nothing is lost by accident. */
    fun removeOverlayTrack(project: EditorProject, trackId: String): EditOutcome {
        val track = project.track(trackId) ?: return EditOutcome.Refused("That track is gone.")
        if (track.kind == TrackKind.MAIN) return EditOutcome.Refused("The main track can't be removed.")
        if (track.clips.isNotEmpty()) return EditOutcome.Refused("Remove the clips on ${track.id} first.")
        return EditOutcome.Applied(
            project.copy(
                tracks = project.tracks.filterNot { it.id == trackId },
                targetTrackId = project.targetTrackId.takeIf { it != trackId },
            ),
            "Remove layer ${track.id}",
        )
    }

    /**
     * Puts the clipboard on overlay [trackId] at [atUs] as picture in picture: overwrite (never
     * moving the main strip), starting at half size in the lower right so the main picture
     * still shows. Pasting onto the main strip is [EditorEdits.pasteInsert]'s job.
     */
    fun pasteOverlay(project: EditorProject, clipboard: EditorClipboard?, trackId: String, atUs: Long): EditOutcome {
        val track = project.track(trackId) ?: return EditOutcome.Refused("That track is gone.")
        if (track.kind != TrackKind.OVERLAY) return EditOutcome.Refused("Choose a picture layer (V2 or above) first.")
        val outcome = EditorEdits.pasteOverwrite(project, clipboard, trackId, atUs)
        if (outcome !is EditOutcome.Applied) return outcome
        val added = outcome.project.selectedClipIds
        val placed = outcome.project.track(trackId)!!.let { t ->
            // A copy that already had picture settings keeps them; a plain one starts as a small picture.
            t.copy(clips = t.clips.map { if (it.id in added && it.transform.isNone && it.keyframes.isEmpty()) it.copy(transform = PIP) else it })
        }
        return EditOutcome.Applied(outcome.project.withTrack(placed), "Picture in picture")
    }

    /** Where a pasted overlay starts: half size, in the lower right. */
    val PIP = ClipTransform(scale = 0.5f, x = 0.22f, y = 0.22f)

    const val MAX_TRACKS = 5

    // --- Transform -----------------------------------------------------------------------------

    /** Keeps a transform inside sensible bounds; the angle is kept as given (a full spin stays). */
    fun clamp(t: ClipTransform): ClipTransform = t.copy(
        scale = t.scale.coerceIn(ClipTransform.MIN_SCALE, ClipTransform.MAX_SCALE),
        x = t.x.coerceIn(-ClipTransform.MAX_MOVE, ClipTransform.MAX_MOVE),
        y = t.y.coerceIn(-ClipTransform.MAX_MOVE, ClipTransform.MAX_MOVE),
        opacity = t.opacity.coerceIn(0f, 1f),
    )

    /** Valid normalized X/Y translation limits for a clip at its current scale, crop, and rotation. */
    data class MoveBounds(val minX: Float, val maxX: Float, val minY: Float, val maxY: Float)

    /** Minimum scale needed so a rectangle of aspect [aspect] (width / height) rotated by [rotationDeg] leaves no empty corners. */
    fun minCoverScale(rotationDeg: Float, aspect: Float = 1f): Float {
        val a = aspect.takeIf { it.isFinite() && it > 0.05f } ?: 1f
        val rad = Math.toRadians(rotationDeg.toDouble())
        return (kotlin.math.abs(kotlin.math.cos(rad)).toFloat() + maxOf(a, 1f / a) * kotlin.math.abs(kotlin.math.sin(rad)).toFloat())
            .coerceAtLeast(1f)
    }

    /**
     * The main video always fills the frame (owner request, 23 December 2026 PKT: "once done it
     * should allow me what should be in the frame"). Measured on the picture as actually displayed,
     * including [crop], [t.rotationDeg] + [crop.rotationDeg], and [aspect] (width / height), so
     * dragging reaches the video's real edge without exposing empty corners.
     * Preview, Move tool, and export all read this, so they match.
     */
    fun coverFrame(t: ClipTransform, crop: ClipCrop = ClipCrop.NONE, aspect: Float = 1f): ClipTransform {
        val a = aspect.takeIf { it.isFinite() && it > 0.05f } ?: 1f
        val cropW = if (crop.isNone) 1f else (crop.right - crop.left).coerceIn(0.1f, 1f)
        val cropH = if (crop.isNone) 1f else (crop.bottom - crop.top).coerceIn(0.1f, 1f)
        val cropZoom = if (crop.isNone) 1f else 1f / minOf(cropW, cropH)
        val cropCx = if (crop.isNone) 0f else (crop.left + crop.right) / 2f - 0.5f
        val cropCy = if (crop.isNone) 0f else (crop.top + crop.bottom) / 2f - 0.5f
        val rad = Math.toRadians((t.rotationDeg + crop.rotationDeg).toDouble())
        val cosT = kotlin.math.cos(rad).toFloat()
        val sinT = kotlin.math.sin(rad).toFloat()
        val c = kotlin.math.abs(cosT)
        val s = kotlin.math.abs(sinT)
        val needU = c + s / a
        val needV = c + a * s
        val minScale = (maxOf(needU, needV, 1f) / cropZoom).coerceAtLeast(1f)
        val scale = t.scale.coerceIn(minScale, ClipTransform.MAX_SCALE)
        val totalScale = scale * cropZoom
        val uLimit = ((totalScale - needU) / 2f).coerceAtLeast(0f)
        val vLimit = ((totalScale - needV) / 2f).coerceAtLeast(0f)
        val tx = t.x - cropCx * totalScale
        val ty = t.y - cropCy * totalScale
        val uShift = (tx * cosT + (ty / a) * sinT).coerceIn(-uLimit, uLimit)
        val vShift = (-tx * a * sinT + ty * cosT).coerceIn(-vLimit, vLimit)
        val clampedTx = uShift * cosT - (vShift / a) * sinT
        val clampedTy = uShift * a * sinT + vShift * cosT
        return t.copy(
            scale = scale,
            x = clampedTx + cropCx * totalScale,
            y = clampedTy + cropCy * totalScale,
            opacity = t.opacity.coerceIn(0f, 1f),
        )
    }

    /** Normalized X/Y range a user may drag or slide to while keeping a main video covering the frame. */
    fun moveBounds(t: ClipTransform, crop: ClipCrop = ClipCrop.NONE, aspect: Float = 1f, isMain: Boolean = true): MoveBounds {
        if (!isMain) return MoveBounds(-ClipTransform.MAX_MOVE, ClipTransform.MAX_MOVE, -ClipTransform.MAX_MOVE, ClipTransform.MAX_MOVE)
        val a = aspect.takeIf { it.isFinite() && it > 0.05f } ?: 1f
        val cropW = if (crop.isNone) 1f else (crop.right - crop.left).coerceIn(0.1f, 1f)
        val cropH = if (crop.isNone) 1f else (crop.bottom - crop.top).coerceIn(0.1f, 1f)
        val cropZoom = if (crop.isNone) 1f else 1f / minOf(cropW, cropH)
        val cropCx = if (crop.isNone) 0f else (crop.left + crop.right) / 2f - 0.5f
        val cropCy = if (crop.isNone) 0f else (crop.top + crop.bottom) / 2f - 0.5f
        val covered = coverFrame(t, crop, a)
        val totalScale = covered.scale * cropZoom
        val rad = Math.toRadians((covered.rotationDeg + crop.rotationDeg).toDouble())
        val c = kotlin.math.abs(kotlin.math.cos(rad).toFloat())
        val s = kotlin.math.abs(kotlin.math.sin(rad).toFloat())
        val needU = c + s / a
        val needV = c + a * s
        val uLimit = ((totalScale - needU) / 2f).coerceAtLeast(0f)
        val vLimit = ((totalScale - needV) / 2f).coerceAtLeast(0f)
        val maxTx = uLimit * c + (vLimit / a) * s
        val maxTy = uLimit * a * s + vLimit * c
        return MoveBounds(
            minX = cropCx * totalScale - maxTx,
            maxX = cropCx * totalScale + maxTx,
            minY = cropCy * totalScale - maxTy,
            maxY = cropCy * totalScale + maxTy,
        )
    }

    /** Explains which keyframe was changed and/or when auto-enlarge raised the scale to fill the frame. */
    fun keyframeEditNotice(before: EditorClip, after: EditorClip, requestedScale: Float, atSequenceUs: Long): String? {
        val at = after.sourceAt(atSequenceUs.coerceIn(after.startUs, after.endUs))
        val afterScale = if (after.keyframes.isEmpty()) after.transform.scale else after.keyframes.firstOrNull { it.sourceUs == at }?.transform?.scale ?: after.transform.scale
        val autoScaled = kotlin.math.abs(afterScale - requestedScale) > 0.005f && afterScale > requestedScale
        val scaleSuffix = if (autoScaled) " (scale ${(afterScale * 100f).roundToInt()}%)" else ""
        if (before.keyframes.isNotEmpty()) {
            val idx = after.keyframes.indexOfFirst { it.sourceUs == at }
            if (idx >= 0) {
                val existed = before.keyframes.any { it.sourceUs == at }
                val verb = if (existed) "Editing" else "Added"
                return "$verb keyframe ${idx + 1} of ${after.keyframes.size} at ${EditorTime.format(atSequenceUs)}$scaleSuffix"
            }
        }
        return if (autoScaled) "Scaled to ${(afterScale * 100f).roundToInt()}% to fill the frame" else null
    }

    /**
     * Sets the clip's transform. Without keyframes it is the clip's one transform; with keyframes
     * it sets (or adds) the keyframe at the playhead, so an animated clip is changed where the
     * viewer is, never everywhere at once.
     */
    fun setTransform(
        project: EditorProject,
        clipId: String,
        transform: ClipTransform,
        atSequenceUs: Long,
        aspect: Float = project.aspectOf(clipId),
    ): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val t = if (track.kind == TrackKind.MAIN) coverFrame(transform, clip.crop, aspect) else clamp(transform)
        val changed = if (clip.keyframes.isEmpty()) {
            if (clip.transform == t) return EditOutcome.NoChange
            clip.copy(transform = t)
        } else {
            val at = clip.sourceAt(atSequenceUs.coerceIn(clip.startUs, clip.endUs))
            val keys = clip.keyframes.filterNot { it.sourceUs == at } + TransformKey(at, t)
            clip.copy(keyframes = keys.sortedBy { it.sourceUs })
        }
        return EditOutcome.Applied(project.withTrack(track.copy(clips = track.clips.map { if (it.id == clipId) changed else it })), "Transform")
    }

    /** Adds a keyframe at the playhead holding what the clip shows there now. */
    fun addKeyframe(project: EditorProject, clipId: String, atSequenceUs: Long): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        if (atSequenceUs < clip.startUs || atSequenceUs >= clip.endUs) return EditOutcome.Refused("Move the playhead onto the clip first.")
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val at = clip.sourceAt(atSequenceUs)
        if (clip.keyframes.any { it.sourceUs == at }) return EditOutcome.NoChange
        val key = TransformKey(at, transformAt(clip, atSequenceUs))
        val changed = clip.copy(keyframes = (clip.keyframes + key).sortedBy { it.sourceUs })
        return EditOutcome.Applied(project.withTrack(track.copy(clips = track.clips.map { if (it.id == clipId) changed else it })), "Add keyframe")
    }

    /** Removes the keyframe at the playhead; the last one gone, the clip keeps that transform. */
    fun removeKeyframe(project: EditorProject, clipId: String, atSequenceUs: Long): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val at = clip.sourceAt(atSequenceUs.coerceIn(clip.startUs, clip.endUs))
        val key = clip.keyframes.firstOrNull { it.sourceUs == at } ?: return EditOutcome.Refused("There is no keyframe here.")
        val rest = clip.keyframes - key
        val changed = if (rest.isEmpty()) clip.copy(keyframes = emptyList(), transform = key.transform) else clip.copy(keyframes = rest)
        return EditOutcome.Applied(project.withTrack(track.copy(clips = track.clips.map { if (it.id == clipId) changed else it })), "Remove keyframe")
    }

    /** Back to the frame's own size, centred, upright and solid, with no keyframes. */
    fun resetTransform(project: EditorProject, clipId: String): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        if (clip.transform.isNone && clip.keyframes.isEmpty()) return EditOutcome.NoChange
        val changed = clip.copy(transform = ClipTransform.NONE, keyframes = emptyList())
        return EditOutcome.Applied(project.withTrack(track.copy(clips = track.clips.map { if (it.id == clipId) changed else it })), "Reset")
    }

    /**
     * What the clip shows at sequence time [sequenceUs]: its one transform, or the keyframes
     * eased between in a straight line (before the first and after the last, they hold).
     */
    fun transformAt(clip: EditorClip, sequenceUs: Long): ClipTransform {
        val keys = clip.keyframes
        if (keys.isEmpty()) return clip.transform
        val at = clip.sourceAt(sequenceUs.coerceIn(clip.startUs, clip.endUs))
        if (at <= keys.first().sourceUs) return keys.first().transform
        if (at >= keys.last().sourceUs) return keys.last().transform
        val after = keys.indexOfFirst { it.sourceUs > at }
        val a = keys[after - 1]
        val b = keys[after]
        val f = (at - a.sourceUs).toFloat() / (b.sourceUs - a.sourceUs).toFloat()
        fun mix(p: Float, q: Float) = p + (q - p) * f
        return ClipTransform(
            scale = mix(a.transform.scale, b.transform.scale),
            x = mix(a.transform.x, b.transform.x),
            y = mix(a.transform.y, b.transform.y),
            rotationDeg = mix(a.transform.rotationDeg, b.transform.rotationDeg),
            opacity = mix(a.transform.opacity, b.transform.opacity),
        )
    }

    /** Overlay clips showing at [sequenceUs], bottom layer first, with what each shows there. */
    fun layersAt(project: EditorProject, sequenceUs: Long): List<Pair<EditorClip, ClipTransform>> =
        project.tracks.filter { it.kind == TrackKind.OVERLAY }.flatMap { t ->
            t.clips.filter { it.contains(sequenceUs) }.map { it to transformAt(it, sequenceUs) }
        }
}
