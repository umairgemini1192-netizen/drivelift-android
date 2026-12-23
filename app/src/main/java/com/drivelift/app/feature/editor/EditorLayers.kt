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
        val afterScale = transformAt(after, atSequenceUs).scale
        val autoScaled = kotlin.math.abs(afterScale - requestedScale) > 0.005f && afterScale > requestedScale
        val scaleSuffix = if (autoScaled) " (scale ${(afterScale * 100f).roundToInt()}%)" else ""
        if (before.hasKeyframes) {
            val times = after.allPropertyKeys().map { it.sourceUs }.distinct().sorted()
            val idx = times.indexOfFirst { kotlin.math.abs(it - at) <= KEY_MATCH_TOLERANCE_US }
            if (idx >= 0) {
                val existed = before.allPropertyKeys().any { kotlin.math.abs(it.sourceUs - at) <= KEY_MATCH_TOLERANCE_US }
                val verb = if (existed) "Editing" else "Added"
                return "$verb keyframe ${idx + 1} of ${times.size} at ${EditorTime.format(atSequenceUs)}$scaleSuffix"
            }
        }
        return if (autoScaled) "Scaled to ${(afterScale * 100f).roundToInt()}% to fill the frame" else null
    }

    private const val KEY_MATCH_TOLERANCE_US = 1_000L

    /** Expands legacy all-in-one [TransformKey] entries into one [PropertyKey] per property (all Smooth). */
    fun expandLegacyKeyframes(keys: List<TransformKey>): List<PropertyKey> =
        keys.sortedBy { it.sourceUs }.flatMap { k ->
            listOf(
                PropertyKey(k.sourceUs, KeyframeProperty.SCALE, k.transform.scale, 0f, KeyframeEase.SMOOTH),
                PropertyKey(k.sourceUs, KeyframeProperty.POSITION, k.transform.x, k.transform.y, KeyframeEase.SMOOTH),
                PropertyKey(k.sourceUs, KeyframeProperty.ROTATION, k.transform.rotationDeg, 0f, KeyframeEase.SMOOTH),
                PropertyKey(k.sourceUs, KeyframeProperty.OPACITY, k.transform.opacity, 0f, KeyframeEase.SMOOTH),
            )
        }

    private fun syncPropertyKeysFromLegacy(existing: List<PropertyKey>, legacy: List<TransformKey>): List<PropertyKey> {
        val oldEase = existing.associate { (it.sourceUs to it.property) to it.ease }
        return expandLegacyKeyframes(legacy).map { k ->
            val kept = oldEase[k.sourceUs to k.property]
            if (kept != null) k.copy(ease = kept) else k
        }
    }

    private fun applyEase(rawF: Float, ease: KeyframeEase): Float = when (ease) {
        KeyframeEase.HOLD -> 0f
        KeyframeEase.SMOOTH -> rawF
        KeyframeEase.EASE -> rawF * rawF * (3f - 2f * rawF)
    }

    private fun evalChannel(keys: List<PropertyKey>, at: Long, fallback: Float, fallbackY: Float = 0f): Pair<Float, Float> {
        if (keys.isEmpty()) return fallback to fallbackY
        val sorted = keys.sortedBy { it.sourceUs }
        if (at <= sorted.first().sourceUs) return sorted.first().value to sorted.first().valueY
        if (at >= sorted.last().sourceUs) return sorted.last().value to sorted.last().valueY
        val after = sorted.indexOfFirst { it.sourceUs > at }
        val a = sorted[after - 1]
        val b = sorted[after]
        val rawF = (at - a.sourceUs).toFloat() / (b.sourceUs - a.sourceUs).toFloat()
        val f = applyEase(rawF, a.ease)
        return (a.value + (b.value - a.value) * f) to (a.valueY + (b.valueY - a.valueY) * f)
    }

    private fun propertyValuesOf(t: ClipTransform, property: KeyframeProperty): Pair<Float, Float> = when (property) {
        KeyframeProperty.SCALE -> t.scale to 0f
        KeyframeProperty.POSITION -> t.x to t.y
        KeyframeProperty.ROTATION -> t.rotationDeg to 0f
        KeyframeProperty.OPACITY -> t.opacity to 0f
    }

    private fun applyPropertyToTransform(t: ClipTransform, property: KeyframeProperty, value: Float, valueY: Float): ClipTransform =
        when (property) {
            KeyframeProperty.SCALE -> t.copy(scale = value)
            KeyframeProperty.POSITION -> t.copy(x = value, y = valueY)
            KeyframeProperty.ROTATION -> t.copy(rotationDeg = value)
            KeyframeProperty.OPACITY -> t.copy(opacity = value)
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
        val changed = when {
            !clip.hasKeyframes -> {
                if (clip.transform == t) return EditOutcome.NoChange
                clip.copy(transform = t)
            }
            clip.keyframes.isNotEmpty() -> {
                val at = clip.sourceAt(atSequenceUs.coerceIn(clip.startUs, clip.endUs))
                val keys = (clip.keyframes.filterNot { it.sourceUs == at } + TransformKey(at, t)).sortedBy { it.sourceUs }
                val synced = if (clip.propertyKeys.isNotEmpty()) syncPropertyKeysFromLegacy(clip.propertyKeys, keys) else emptyList()
                clip.copy(keyframes = keys, propertyKeys = synced)
            }
            else -> {
                val at = clip.sourceAt(atSequenceUs.coerceIn(clip.startUs, clip.endUs))
                var nextBase = clip.transform
                var nextKeys = clip.propertyKeys
                for (prop in KeyframeProperty.entries) {
                    val (vx, vy) = propertyValuesOf(t, prop)
                    val propKeys = nextKeys.filter { it.property == prop }
                    if (propKeys.isEmpty()) {
                        nextBase = applyPropertyToTransform(nextBase, prop, vx, vy)
                    } else {
                        val oldEase = propKeys.firstOrNull { kotlin.math.abs(it.sourceUs - at) <= KEY_MATCH_TOLERANCE_US }?.ease
                            ?: KeyframeEase.SMOOTH
                        nextKeys = nextKeys.filterNot { it.property == prop && kotlin.math.abs(it.sourceUs - at) <= KEY_MATCH_TOLERANCE_US } +
                            PropertyKey(at, prop, vx, vy, oldEase)
                    }
                }
                clip.copy(transform = nextBase, propertyKeys = nextKeys.sortedWith(compareBy({ it.sourceUs }, { it.property.ordinal })))
            }
        }
        return EditOutcome.Applied(project.withTrack(track.copy(clips = track.clips.map { if (it.id == clipId) changed else it })), "Transform")
    }

    /** Adds or removes a keyframe on a single [property] at the playhead, migrating legacy keys if needed. */
    fun togglePropertyKeyframe(project: EditorProject, clipId: String, property: KeyframeProperty, atSequenceUs: Long): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        if (atSequenceUs < clip.startUs || atSequenceUs >= clip.endUs) return EditOutcome.Refused("Move the playhead onto the clip first.")
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val at = clip.sourceAt(atSequenceUs)
        val working = clip.allPropertyKeys()
        val existing = working.firstOrNull { it.property == property && kotlin.math.abs(it.sourceUs - at) <= KEY_MATCH_TOLERANCE_US }
        val changed = if (existing != null) {
            val rest = working - existing
            val nextBase = if (rest.none { it.property == property }) {
                applyPropertyToTransform(clip.transform, property, existing.value, existing.valueY)
            } else {
                clip.transform
            }
            clip.copy(transform = nextBase, keyframes = emptyList(), propertyKeys = rest)
        } else {
            val cur = transformAt(clip, atSequenceUs)
            val (vx, vy) = propertyValuesOf(cur, property)
            val added = PropertyKey(at, property, vx, vy, KeyframeEase.SMOOTH)
            clip.copy(
                keyframes = emptyList(),
                propertyKeys = (working + added).sortedWith(compareBy({ it.sourceUs }, { it.property.ordinal })),
            )
        }
        val label = if (existing != null) "Remove ${property.label.lowercase()} keyframe" else "Add ${property.label.lowercase()} keyframe"
        return EditOutcome.Applied(project.withTrack(track.copy(clips = track.clips.map { if (it.id == clipId) changed else it })), label)
    }

    /** Updates one [property] at the playhead without affecting other properties' keyframes. */
    fun setPropertyValue(
        project: EditorProject,
        clipId: String,
        property: KeyframeProperty,
        value: Float,
        valueY: Float = 0f,
        atSequenceUs: Long,
        aspect: Float = project.aspectOf(clipId),
    ): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val base = transformAt(clip, atSequenceUs)
        val candidate = applyPropertyToTransform(base, property, value, valueY)
        val covered = if (track.kind == TrackKind.MAIN) coverFrame(candidate, clip.crop, aspect) else clamp(candidate)
        val (vx, vy) = propertyValuesOf(covered, property)
        val at = clip.sourceAt(atSequenceUs.coerceIn(clip.startUs, clip.endUs))
        var nextBase = clip.transform
        var nextKeys = clip.allPropertyKeys()
        val hasPropKeys = nextKeys.any { it.property == property }
        if (hasPropKeys) {
            val oldEase = nextKeys.firstOrNull { it.property == property && kotlin.math.abs(it.sourceUs - at) <= KEY_MATCH_TOLERANCE_US }?.ease
                ?: KeyframeEase.SMOOTH
            nextKeys = nextKeys.filterNot { it.property == property && kotlin.math.abs(it.sourceUs - at) <= KEY_MATCH_TOLERANCE_US } +
                PropertyKey(at, property, vx, vy, oldEase)
        } else {
            nextBase = applyPropertyToTransform(nextBase, property, vx, vy)
        }
        // Rotating a main video can require raising scale so empty corners stay covered.
        if (track.kind == TrackKind.MAIN && property == KeyframeProperty.ROTATION && covered.scale > base.scale + 0.005f) {
            val hasScaleKeys = nextKeys.any { it.property == KeyframeProperty.SCALE }
            if (hasScaleKeys) {
                val oldScaleEase = nextKeys.firstOrNull { it.property == KeyframeProperty.SCALE && kotlin.math.abs(it.sourceUs - at) <= KEY_MATCH_TOLERANCE_US }?.ease
                    ?: KeyframeEase.SMOOTH
                nextKeys = nextKeys.filterNot { it.property == KeyframeProperty.SCALE && kotlin.math.abs(it.sourceUs - at) <= KEY_MATCH_TOLERANCE_US } +
                    PropertyKey(at, KeyframeProperty.SCALE, covered.scale, 0f, oldScaleEase)
            } else {
                nextBase = nextBase.copy(scale = covered.scale)
            }
        }
        val keepLegacy = clip.keyframes.isNotEmpty() && property == KeyframeProperty.SCALE && nextKeys.isEmpty()
        val changed = clip.copy(
            transform = nextBase,
            keyframes = if (keepLegacy) clip.keyframes else emptyList(),
            propertyKeys = nextKeys.sortedWith(compareBy({ it.sourceUs }, { it.property.ordinal })),
        )
        if (changed == clip) return EditOutcome.NoChange
        return EditOutcome.Applied(project.withTrack(track.copy(clips = track.clips.map { if (it.id == clipId) changed else it })), property.label)
    }

    /** Deletes a keyframe by property and source time without needing the playhead on it. */
    fun deletePropertyKeyframe(project: EditorProject, clipId: String, property: KeyframeProperty, sourceUs: Long): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val working = clip.allPropertyKeys()
        val target = working.firstOrNull { it.property == property && kotlin.math.abs(it.sourceUs - sourceUs) <= KEY_MATCH_TOLERANCE_US }
            ?: return EditOutcome.Refused("There is no keyframe to delete.")
        val rest = working - target
        val nextBase = if (rest.none { it.property == property }) {
            applyPropertyToTransform(clip.transform, property, target.value, target.valueY)
        } else {
            clip.transform
        }
        val changed = clip.copy(transform = nextBase, keyframes = emptyList(), propertyKeys = rest)
        return EditOutcome.Applied(project.withTrack(track.copy(clips = track.clips.map { if (it.id == clipId) changed else it })), "Delete keyframe")
    }

    /** Moves a keyframe to a new source timestamp inside the clip, preserving its value and motion curve. */
    fun movePropertyKeyframe(
        project: EditorProject,
        clipId: String,
        property: KeyframeProperty,
        fromSourceUs: Long,
        toSourceUs: Long,
    ): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val working = clip.allPropertyKeys()
        val target = working.firstOrNull { it.property == property && kotlin.math.abs(it.sourceUs - fromSourceUs) <= KEY_MATCH_TOLERANCE_US }
            ?: return EditOutcome.Refused("That keyframe is gone.")
        val dest = toSourceUs.coerceIn(clip.sourceInUs, clip.sourceOutUs)
        if (dest == target.sourceUs) return EditOutcome.NoChange
        val rest = working.filterNot { it === target || (it.property == property && kotlin.math.abs(it.sourceUs - dest) <= KEY_MATCH_TOLERANCE_US) }
        val moved = target.copy(sourceUs = dest)
        val changed = clip.copy(
            keyframes = emptyList(),
            propertyKeys = (rest + moved).sortedWith(compareBy({ it.sourceUs }, { it.property.ordinal })),
        )
        return EditOutcome.Applied(project.withTrack(track.copy(clips = track.clips.map { if (it.id == clipId) changed else it })), "Move keyframe")
    }

    /** Sets the motion choice (Smooth, Ease, Hold) from the matching keyframe to the next. */
    fun setPropertyKeyframeEase(
        project: EditorProject,
        clipId: String,
        property: KeyframeProperty,
        sourceUs: Long,
        ease: KeyframeEase,
    ): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        val working = clip.allPropertyKeys()
        val target = working.firstOrNull { it.property == property && kotlin.math.abs(it.sourceUs - sourceUs) <= KEY_MATCH_TOLERANCE_US }
            ?: return EditOutcome.Refused("There is no keyframe here.")
        if (target.ease == ease) return EditOutcome.NoChange
        val updated = working.map { if (it === target) it.copy(ease = ease) else it }
        val changed = clip.copy(keyframes = emptyList(), propertyKeys = updated)
        return EditOutcome.Applied(project.withTrack(track.copy(clips = track.clips.map { if (it.id == clipId) changed else it })), "Keyframe ${ease.label.lowercase()}")
    }

    /** Sequence time of the previous or next keyframe for [property] (or any property if null). */
    fun jumpPropertyKeyframe(clip: EditorClip, property: KeyframeProperty?, playheadUs: Long, forward: Boolean): Long? {
        val times = clip.allPropertyKeys()
            .filter { property == null || it.property == property }
            .map { clip.sequenceAt(it.sourceUs) }
            .distinct()
            .sorted()
        return if (forward) {
            times.firstOrNull { it > playheadUs + 500L }
        } else {
            times.lastOrNull { it < playheadUs - 500L }
        }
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
        val legacyKeys = (clip.keyframes + key).sortedBy { it.sourceUs }
        val synced = syncPropertyKeysFromLegacy(clip.propertyKeys, legacyKeys)
        val changed = clip.copy(keyframes = legacyKeys, propertyKeys = synced)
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
        val restProps = clip.propertyKeys.filterNot { kotlin.math.abs(it.sourceUs - at) <= KEY_MATCH_TOLERANCE_US }
        val changed = if (rest.isEmpty()) {
            clip.copy(keyframes = emptyList(), propertyKeys = emptyList(), transform = key.transform)
        } else {
            clip.copy(keyframes = rest, propertyKeys = restProps)
        }
        return EditOutcome.Applied(project.withTrack(track.copy(clips = track.clips.map { if (it.id == clipId) changed else it })), "Remove keyframe")
    }

    /** Back to the frame's own size, centred, upright and solid, with no keyframes. */
    fun resetTransform(project: EditorProject, clipId: String): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused(lockedReason(track))
        if (clip.transform.isNone && !clip.hasKeyframes) return EditOutcome.NoChange
        val changed = clip.copy(transform = ClipTransform.NONE, keyframes = emptyList(), propertyKeys = emptyList())
        return EditOutcome.Applied(project.withTrack(track.copy(clips = track.clips.map { if (it.id == clipId) changed else it })), "Reset")
    }

    /**
     * What the clip shows at sequence time [sequenceUs]: evaluates each property channel
     * (Scale, Position, Rotation, Opacity) independently with Smooth, Ease, or Hold interpolation.
     */
    fun transformAt(clip: EditorClip, sequenceUs: Long): ClipTransform {
        val all = clip.allPropertyKeys()
        if (all.isEmpty()) return clip.transform
        val at = clip.sourceAt(sequenceUs.coerceIn(clip.startUs, clip.endUs))
        val scale = evalChannel(all.filter { it.property == KeyframeProperty.SCALE }, at, clip.transform.scale).first
        val (x, y) = evalChannel(all.filter { it.property == KeyframeProperty.POSITION }, at, clip.transform.x, clip.transform.y)
        val rot = evalChannel(all.filter { it.property == KeyframeProperty.ROTATION }, at, clip.transform.rotationDeg).first
        val opacity = evalChannel(all.filter { it.property == KeyframeProperty.OPACITY }, at, clip.transform.opacity).first
        return ClipTransform(scale = scale, x = x, y = y, rotationDeg = rot, opacity = opacity)
    }

    /** Overlay clips showing at [sequenceUs], bottom layer first, with what each shows there. */
    fun layersAt(project: EditorProject, sequenceUs: Long): List<Pair<EditorClip, ClipTransform>> =
        project.tracks.filter { it.kind == TrackKind.OVERLAY }.flatMap { t ->
            t.clips.filter { it.contains(sequenceUs) }.map { it to transformAt(it, sequenceUs) }
        }
}
