package com.drivelift.app.feature.editor

/**
 * The video editor's project (owner request, 20 December 2026: "an intuitive trimmer for precise,
 * second-by-second cuts and the ability to copy and paste clips directly on the timeline").
 *
 * Every time is a whole number of microseconds, and every range starts inclusive and ends
 * exclusive. Nothing is rounded through milliseconds or floating-point seconds. A clip is a
 * reference to part of a source file; the file itself is never changed or copied.
 */

/** A source video the project uses, identified by its address, size and last change. */
data class EditorMedia(
    val id: String,
    val uri: String,
    val name: String,
    val durationUs: Long,
    val sizeBytes: Long,
    val modifiedMs: Long,
    /** Average frame length from the file, for frame steps when exact frame times are unknown. */
    val frameUs: Long = DEFAULT_FRAME_US,
    /** Display aspect ratio (width / height) when known; 0 means unknown (treated as 1f). */
    val aspect: Float = 0f,
) {
    /** Same file, same content: address, size and last change all match. */
    fun sameRevisionAs(other: EditorMedia): Boolean =
        uri == other.uri && sizeBytes == other.sizeBytes && modifiedMs == other.modifiedMs

    companion object {
        const val DEFAULT_FRAME_US = 33_333L
    }
}

/** A start-inclusive, end-exclusive span of sequence or source time. */
data class TimeRange(val startUs: Long, val endUs: Long) {
    val durationUs: Long get() = endUs - startUs
    val isEmpty: Boolean get() = endUs <= startUs
    fun overlaps(start: Long, end: Long): Boolean = start < endUs && end > startUs
}

/**
 * One use of part of a source on a track. [speedHundredths] is the playback rate in hundredths
 * (100 is normal speed); stage 1 keeps it at 100 and later stages change it.
 */
data class EditorClip(
    val id: String,
    val mediaId: String,
    val sourceInUs: Long,
    val sourceOutUs: Long,
    val startUs: Long,
    val speedHundredths: Int = 100,
    /** Clips with the same group move, select and delete together (stage 3); null when alone. */
    val groupId: String? = null,
    /** How the picture sits in the frame when it has no keyframes (stage 4). */
    val transform: ClipTransform = ClipTransform.NONE,
    /** Changes over time, in source time so trims and slips keep them on the same content (stage 4). */
    val keyframes: List<TransformKey> = emptyList(),
    /** Per-property keyframes with independent channels and Smooth/Ease/Hold curves. */
    val propertyKeys: List<PropertyKey> = emptyList(),
    /** Brightness, contrast and saturation (stage 5). */
    val color: ClipColor = ClipColor.NONE,
    /** A speed ramp between 1.00x and [speedHundredths] (stage 5c); see [EditorRamps]. */
    val ramp: SpeedRamp = SpeedRamp.NONE,
    /** Normalized frame crop and straightening angle (PR 5). */
    val crop: ClipCrop = ClipCrop.NONE,
) {
    val sourceLengthUs: Long get() = sourceOutUs - sourceInUs
    val hasKeyframes: Boolean get() = propertyKeys.isNotEmpty() || keyframes.isNotEmpty()
    fun allPropertyKeys(): List<PropertyKey> =
        if (propertyKeys.isNotEmpty()) propertyKeys else EditorLayers.expandLegacyKeyframes(keyframes)
    val durationUs: Long
        get() = if (ramp == SpeedRamp.NONE) sourceLengthUs * 100 / speedHundredths
        else EditorRamps.durationUs(sourceInUs, sourceOutUs, speedHundredths, ramp)
    val endUs: Long get() = startUs + durationUs

    /** The source time shown at sequence time [sequenceUs], which must fall inside the clip. */
    fun sourceAt(sequenceUs: Long): Long =
        if (ramp == SpeedRamp.NONE) {
            (sourceInUs + (sequenceUs - startUs) * speedHundredths / 100).coerceIn(sourceInUs, sourceOutUs)
        } else {
            (sourceInUs + EditorRamps.sourceOffsetAt(EditorRamps.steps(this), sequenceUs - startUs)).coerceIn(sourceInUs, sourceOutUs)
        }

    /** The sequence time where source time [sourceUs] plays, rounded up to whole microseconds. */
    fun sequenceAt(sourceUs: Long): Long {
        val offset = (sourceUs - sourceInUs).coerceIn(0L, sourceLengthUs)
        return if (ramp == SpeedRamp.NONE) startUs + (offset * 100 + speedHundredths - 1) / speedHundredths
        else startUs + EditorRamps.timelineOffsetAt(EditorRamps.steps(this), offset)
    }

    fun contains(sequenceUs: Long): Boolean = sequenceUs >= startUs && sequenceUs < endUs
}

enum class TrackKind {
    /** V1: the main strip. The only track whose sound is heard. */
    MAIN,

    /** V2 and above: pictures only. */
    OVERLAY,
}

data class EditorTrack(
    val id: String,
    val kind: TrackKind,
    val clips: List<EditorClip> = emptyList(),
    val locked: Boolean = false,
) {
    val endUs: Long get() = clips.maxOfOrNull { it.endUs } ?: 0L
    fun sorted(): EditorTrack = copy(clips = clips.sortedBy { it.startUs })
}

data class EditorProject(
    val id: String,
    val name: String,
    val media: List<EditorMedia>,
    val tracks: List<EditorTrack>,
    val playheadUs: Long = 0L,
    val selectedClipIds: Set<String> = emptySet(),
    /** A marked range for Copy, Cut and Export selection; null when none is marked. */
    val mark: TimeRange? = null,
    /** The next number for a fresh clip id, so every paste gets ids never used before. */
    val nextSerial: Long = 1L,
    /** Named points on the timeline, in time order (stage 3). */
    val markers: List<EditorMarker> = emptyList(),
    /** The track that Paste and Split go to when no clip is selected; null means the main strip. */
    val targetTrackId: String? = null,
    /** Titles and captions, in time order (stage 5). */
    val titles: List<EditorTitle> = emptyList(),
    /** Dissolves at cuts on the main strip (stage 5). */
    val transitions: List<EditorTransition> = emptyList(),
) {
    val durationUs: Long get() = tracks.maxOfOrNull { it.endUs } ?: 0L
    val mainTrack: EditorTrack get() = tracks.first { it.kind == TrackKind.MAIN }

    fun mediaById(id: String): EditorMedia? = media.firstOrNull { it.id == id }
    fun aspectOf(clipId: String): Float =
        clip(clipId)?.let { mediaById(it.mediaId)?.aspect }?.takeIf { it.isFinite() && it > 0.05f } ?: 1f

    /** The first main-track clip's crop, which sets the project's output shape. */
    fun outputCrop(): ClipCrop = EditorCropMath.outputCrop(this)

    /** Output display aspect ratio (`width / height`) after applying the first main clip's crop. */
    fun outputAspect(fallbackSourceAspect: Float = 16f / 9f): Float =
        EditorCropMath.projectOutputAspect(this, fallbackSourceAspect)
    fun track(id: String): EditorTrack? = tracks.firstOrNull { it.id == id }
    fun clip(id: String): EditorClip? = tracks.firstNotNullOfOrNull { t -> t.clips.firstOrNull { it.id == id } }
    fun trackOf(clipId: String): EditorTrack? = tracks.firstOrNull { t -> t.clips.any { it.id == clipId } }

    /** The main-strip clip shown at [sequenceUs], with the source time it shows, or null in a gap. */
    fun mainAt(sequenceUs: Long): Pair<EditorClip, Long>? =
        mainTrack.clips.firstOrNull { it.contains(sequenceUs) }?.let { it to it.sourceAt(sequenceUs) }

    fun withTrack(track: EditorTrack): EditorProject =
        copy(tracks = tracks.map { if (it.id == track.id) track.sorted() else it })

    companion object {
        const val MAIN_TRACK_ID = "V1"

        /** A new project holding the whole of [media] on the main strip. */
        fun startingWith(projectId: String, name: String, media: EditorMedia): EditorProject =
            EditorProject(
                id = projectId,
                name = name,
                media = listOf(media),
                tracks = listOf(
                    EditorTrack(
                        id = MAIN_TRACK_ID,
                        kind = TrackKind.MAIN,
                        clips = listOf(EditorClip("c1", media.id, 0L, media.durationUs, 0L)),
                    ),
                ),
                nextSerial = 2L,
            )
    }
}

/**
 * Where a clip's picture sits (stage 4, brief section 7C): [scale] 1.0 is the frame's own size,
 * [x] and [y] move its centre by a fraction of the frame (0.5 is half the frame right or down),
 * [rotationDeg] turns it clockwise about its centre, and [opacity] 1.0 is solid. These are edits
 * kept with the project, applied to the exported pixels; zooming the viewer changes none of them.
 */
data class ClipTransform(
    val scale: Float = 1f,
    val x: Float = 0f,
    val y: Float = 0f,
    val rotationDeg: Float = 0f,
    val opacity: Float = 1f,
) {
    val isNone: Boolean get() = this == NONE

    companion object {
        val NONE = ClipTransform()
        const val MIN_SCALE = 0.1f
        const val MAX_SCALE = 8f

        /** How far the picture's centre may move, as a share of the frame: it stays on the frame,
         *  which is also the range Media3's overlay anchors take (Codex P2). */
        const val MAX_MOVE = 0.5f
    }
}

/** Aspect ratio presets for the full-screen Crop tool. */
enum class CropAspect(val label: String, val ratio: Float?) {
    CUSTOM("Custom", null),
    RATIO_9_16("9:16", 9f / 16f),
    RATIO_16_9("16:9", 16f / 9f),
    RATIO_1_1("1:1", 1f),
    RATIO_4_3("4:3", 4f / 3f),
    RATIO_2_1("2:1", 2f),
}

/** Normalized frame crop `[left, top, right, bottom]` inside `0..1`, plus straightening angle. */
data class ClipCrop(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
    val rotationDeg: Float = 0f,
    val aspect: CropAspect = CropAspect.CUSTOM,
) {
    val isNone: Boolean get() = this == NONE

    companion object {
        val NONE = ClipCrop()
    }
}

/** A clip's color (stage 5): each from -1 (least) through 0 (as filmed) to 1 (most). */
data class ClipColor(val brightness: Float = 0f, val contrast: Float = 0f, val saturation: Float = 0f) {
    val isNone: Boolean get() = this == NONE

    companion object {
        val NONE = ClipColor()
    }
}

/**
 * Words over the picture from [startUs] to [endUs] (stage 5): a main line and an optional second
 * line, for a caption in two languages. Android's own text drawing joins Arabic and Urdu letters.
 */
data class EditorTitle(
    val id: String,
    val startUs: Long,
    val endUs: Long,
    val text: String,
    val secondText: String = "",
    /** Text height as a fraction of the frame height. */
    val size: Float = 0.06f,
    /** Centre of the text block, as in [ClipTransform]: 0 is the middle, 0.5 half the frame down. */
    val x: Float = 0f,
    val y: Float = 0.35f,
) {
    val durationUs: Long get() = endUs - startUs
    fun contains(us: Long): Boolean = us >= startUs && us < endUs
}

/** A dissolve across the cut where [leftClipId] meets [rightClipId] on the main strip (stage 5). */
data class EditorTransition(val leftClipId: String, val rightClipId: String, val durationUs: Long)

/** Which clip picture property a [PropertyKey] controls independently. */
enum class KeyframeProperty(val label: String) {
    SCALE("Scale"),
    POSITION("Position"),
    ROTATION("Rotation"),
    OPACITY("Opacity"),
}

/** Motion curve from a keyframe to the next one on the same property. */
enum class KeyframeEase(val label: String) {
    SMOOTH("Smooth"),
    EASE("Ease"),
    HOLD("Hold"),
    ;

    companion object {
        fun of(name: String?): KeyframeEase = entries.firstOrNull { it.name == name } ?: SMOOTH
    }
}

/** One per-property keyframe stored in source time so trims and slips keep it on the same content. */
data class PropertyKey(
    val sourceUs: Long,
    val property: KeyframeProperty,
    val value: Float,
    val valueY: Float = 0f,
    val ease: KeyframeEase = KeyframeEase.SMOOTH,
)

/** A transform reached at [sourceUs] in the clip's own video. */
data class TransformKey(val sourceUs: Long, val transform: ClipTransform)

/** A named point on the timeline, for finding a moment again and for snapping. */
data class EditorMarker(val id: String, val timeUs: Long, val label: String)

/** What Copy put aside: clip references with their places relative to the copied span's start. */
data class EditorClipboard(
    val durationUs: Long,
    val entries: List<Entry>,
) {
    data class Entry(
        val mediaId: String,
        val offsetUs: Long,
        val sourceInUs: Long,
        val sourceOutUs: Long,
        val speedHundredths: Int,
        /** The copied clip's picture settings, so a pasted copy looks the same (stage 4). */
        val transform: ClipTransform = ClipTransform.NONE,
        val keyframes: List<TransformKey> = emptyList(),
        val propertyKeys: List<PropertyKey> = emptyList(),
        val color: ClipColor = ClipColor.NONE,
        /** A whole copied clip keeps its speed ramp (stage 5c). */
        val ramp: SpeedRamp = SpeedRamp.NONE,
        /** Normalized frame crop and straightening angle preserved on copy/paste and export. */
        val crop: ClipCrop = ClipCrop.NONE,
    ) {
        /** How long the entry lasts on the timeline. */
        val durationUs: Long get() = EditorRamps.durationUs(sourceInUs, sourceOutUs, speedHundredths, ramp)
    }
}

/** The result of an edit: the new project, an explained refusal, or nothing to change. */
sealed interface EditOutcome {
    data class Applied(val project: EditorProject, val label: String) : EditOutcome
    data class Refused(val reason: String) : EditOutcome
    data object NoChange : EditOutcome
}
