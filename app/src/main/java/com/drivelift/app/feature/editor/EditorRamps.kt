package com.drivelift.app.feature.editor

/**
 * Stage 5c (owner request, 21 December 2026): speed ramps. A ramp eases a clip between normal
 * speed (1.00x) and the clip's own speed, at its start, its end or both, so a clip can slow into
 * a moment and speed out of it again.
 *
 * A ramp is a run of short constant-speed steps in source time. The editor's timing, the preview
 * and the export all walk the same steps, so the three always agree: the clip's length is the sum
 * of its steps' lengths, and an export renders each step as its own constant-speed piece, the
 * same way a plain speed change already exports.
 */
enum class SpeedRamp(val label: String) {
    NONE("No ramp"),

    /** Starts at 1.00x and eases to the clip's speed. */
    EASE_IN("Ease in"),

    /** Holds the clip's speed and eases back to 1.00x at the end. */
    EASE_OUT("Ease out"),

    /** 1.00x, eases to the clip's speed, then back to 1.00x. */
    EASE_IN_OUT("In and out"),
    ;

    companion object {
        fun of(name: String?): SpeedRamp = entries.firstOrNull { it.name == name } ?: NONE
    }
}

/** One constant-speed step of a clip, in source time relative to the clip's in point. */
data class SpeedStep(val sourceStartUs: Long, val sourceEndUs: Long, val hundredths: Int) {
    val sourceLengthUs: Long get() = sourceEndUs - sourceStartUs
    val durationUs: Long get() = EditorLooks.durationAt(sourceLengthUs, hundredths)
}

object EditorRamps {

    /** How many steps each eased part has. */
    const val STEPS = 8

    /** One millisecond, the unit the export cuts source time in. */
    private const val MS = 1_000L

    /** How much of the clip's source each eased part takes, in thousandths. */
    const val ZONE_PERMILLE = 300

    /**
     * The clip's steps, in order, covering its whole source range from [sourceInUs] to
     * [sourceOutUs], relative to [sourceInUs]. One step when it has no ramp. Every boundary inside
     * the clip falls on a whole millisecond of source time, the unit the export cuts in, so the
     * exported pieces meet exactly and last as long as the timeline says (Codex P2).
     */
    fun steps(sourceInUs: Long, sourceOutUs: Long, hundredths: Int, ramp: SpeedRamp): List<SpeedStep> {
        val sourceLengthUs = sourceOutUs - sourceInUs
        if (ramp == SpeedRamp.NONE || hundredths == 100 || sourceLengthUs <= 0L) {
            return listOf(SpeedStep(0L, sourceLengthUs.coerceAtLeast(0L), hundredths))
        }
        val zone = sourceLengthUs * ZONE_PERMILLE / 1000
        if (zone < STEPS * MS) return listOf(SpeedStep(0L, sourceLengthUs, hundredths))
        // A boundary inside the clip, moved to the nearest whole millisecond of source time.
        fun snap(rel: Long): Long = (Math.floorDiv(sourceInUs + rel + MS / 2, MS) * MS - sourceInUs).coerceIn(0L, sourceLengthUs)
        val raw = ArrayList<SpeedStep>()
        fun ease(from: Long, to: Long, startSpeed: Int, endSpeed: Int) {
            for (i in 0 until STEPS) {
                val a = from + (to - from) * i / STEPS
                val b = from + (to - from) * (i + 1) / STEPS
                // The speed at the middle of the step, on a smooth curve (smoothstep).
                val t = (i + 0.5) / STEPS
                val sm = t * t * (3 - 2 * t)
                val speed = Math.round(startSpeed + (endSpeed - startSpeed) * sm).toInt()
                    .coerceIn(EditorLooks.MIN_SPEED, EditorLooks.MAX_SPEED)
                raw += SpeedStep(a, b, speed)
            }
        }
        val easeIn = ramp == SpeedRamp.EASE_IN || ramp == SpeedRamp.EASE_IN_OUT
        val easeOut = ramp == SpeedRamp.EASE_OUT || ramp == SpeedRamp.EASE_IN_OUT
        val holdStart = if (easeIn) zone else 0L
        val holdEnd = if (easeOut) sourceLengthUs - zone else sourceLengthUs
        if (easeIn) ease(0L, zone, 100, hundredths)
        if (holdEnd > holdStart) raw += SpeedStep(holdStart, holdEnd, hundredths)
        if (easeOut) ease(holdEnd, sourceLengthUs, hundredths, 100)
        // Snap the inside boundaries; the clip's own ends stay where they are.
        val snapped = raw.mapIndexed { i, st ->
            val a = if (i == 0) 0L else snap(st.sourceStartUs)
            val b = if (i == raw.lastIndex) sourceLengthUs else snap(st.sourceEndUs)
            SpeedStep(a, b, st.hundredths)
        }.filter { it.sourceEndUs > it.sourceStartUs }
        return mergeSame(snapped)
    }

    /** Joins neighbouring steps that ended up at the same speed. */
    private fun mergeSame(steps: List<SpeedStep>): List<SpeedStep> {
        val out = ArrayList<SpeedStep>()
        for (s in steps) {
            val last = out.lastOrNull()
            if (last != null && last.hundredths == s.hundredths && last.sourceEndUs == s.sourceStartUs) {
                out[out.size - 1] = last.copy(sourceEndUs = s.sourceEndUs)
            } else {
                out += s
            }
        }
        return out
    }

    fun steps(clip: EditorClip): List<SpeedStep> = steps(clip.sourceInUs, clip.sourceOutUs, clip.speedHundredths, clip.ramp)

    /** How long the source from [sourceInUs] to [sourceOutUs] lasts on the timeline. */
    fun durationUs(sourceInUs: Long, sourceOutUs: Long, hundredths: Int, ramp: SpeedRamp): Long =
        steps(sourceInUs, sourceOutUs, hundredths, ramp).sumOf { it.durationUs }

    /** The source offset (from the in point) shown [timelineOffsetUs] into the clip. */
    fun sourceOffsetAt(steps: List<SpeedStep>, timelineOffsetUs: Long): Long {
        var t = 0L
        for (s in steps) {
            val d = s.durationUs
            if (timelineOffsetUs < t + d) return s.sourceStartUs + (timelineOffsetUs - t) * s.hundredths / 100
            t += d
        }
        return steps.lastOrNull()?.sourceEndUs ?: 0L
    }

    /** How far into the clip, on the timeline, the source offset [sourceOffsetUs] plays. */
    fun timelineOffsetAt(steps: List<SpeedStep>, sourceOffsetUs: Long): Long {
        var t = 0L
        for (s in steps) {
            if (sourceOffsetUs < s.sourceEndUs) {
                // Rounded up, so the time found shows this source time and not the one before it (Codex P2).
                val inside = (sourceOffsetUs - s.sourceStartUs).coerceAtLeast(0L)
                return t + (inside * 100 + s.hundredths - 1) / s.hundredths
            }
            t += s.durationUs
        }
        return t
    }

    /** The speed the preview plays at [sourceOffsetUs] into the clip. */
    fun speedAt(steps: List<SpeedStep>, sourceOffsetUs: Long): Int =
        steps.firstOrNull { sourceOffsetUs < it.sourceEndUs }?.hundredths ?: steps.lastOrNull()?.hundredths ?: 100

    /**
     * Sets [clipId]'s ramp. Its length changes and later clips on its track move with it, as a
     * speed change does. A ramp needs a speed other than 1.00x to ease to.
     */
    fun setRamp(project: EditorProject, clipId: String, ramp: SpeedRamp): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        if (clip.ramp == ramp) return EditOutcome.NoChange
        if (ramp != SpeedRamp.NONE && clip.speedHundredths == 100) {
            return EditOutcome.Refused("Pick a speed other than 1.00x first. The ramp eases between 1.00x and that speed.")
        }
        val track = project.trackOf(clipId)!!
        if (track.locked) return EditOutcome.Refused("Track ${track.id} is locked. Unlock it to change it.")
        val changed = clip.copy(ramp = ramp)
        val delta = changed.durationUs - clip.durationUs
        val clips = track.clips.map {
            when {
                it.id == clipId -> changed
                it.startUs >= clip.endUs -> it.copy(startUs = it.startUs + delta)
                else -> it
            }
        }
        val moved = project.withTrack(track.copy(clips = clips))
        return EditOutcome.Applied(moved.copy(transitions = EditorLooks.fitTransitions(moved)), "Ramp: ${ramp.label}")
    }

    /**
     * A clip with a ramp keeps its in and out points: trimming, splitting or a fine edit inside it
     * would have to move every step. Null when [after] keeps every ramped clip of [before] whole,
     * otherwise the reason to give.
     */
    fun brokenRamp(before: EditorProject, after: EditorProject, clipboard: EditorClipboard? = null): String? {
        val earlier = before.tracks.flatMap { it.clips }.associateBy { it.id }
        // Whole ramped clips: those on the timeline, and those copied or cut whole, so a cut clip
        // can be pasted back after its original is gone (Codex P2).
        val wholes = earlier.values.filter { it.ramp != SpeedRamp.NONE }.map { Triple(it.mediaId, it.sourceInUs, it.sourceOutUs) }.toSet() +
            (clipboard?.entries.orEmpty()).filter { it.ramp != SpeedRamp.NONE }.map { Triple(it.mediaId, it.sourceInUs, it.sourceOutUs) }
        for (c in after.tracks.flatMap { it.clips }) {
            if (c.ramp == SpeedRamp.NONE) continue
            val old = earlier[c.id]
            // A clip that was already there keeps its in and out points, whether or not it had a
            // ramp before (adding a ramp is fine, Codex P1); a new clip must be a whole ramped copy.
            val whole = if (old != null) old.sourceInUs == c.sourceInUs && old.sourceOutUs == c.sourceOutUs
            else Triple(c.mediaId, c.sourceInUs, c.sourceOutUs) in wholes
            if (!whole) return "This clip has a speed ramp. Set its ramp to No ramp in Speed before trimming or splitting it."
        }
        return null
    }

    /**
     * What the clip's source plays at its own frame rate when slowed: a clip shot at 120 fps and
     * played at 0.25x still shows 30 real frames a second. Null when the clip has no high frame
     * rate to spend (under 50 fps).
     */
    fun smoothSlowMotionHundredths(frameUs: Long): Int? {
        if (frameUs <= 0L) return null
        val fps = 1_000_000.0 / frameUs
        if (fps < HIGH_FRAME_RATE_FPS) return null
        return Math.round(TARGET_FPS * 100 / fps).toInt().coerceIn(EditorLooks.MIN_SPEED, 100)
    }

    /** Footage at or above this is shot for slow motion. */
    const val HIGH_FRAME_RATE_FPS = 50.0

    /** The frame rate smooth slow motion keeps. */
    const val TARGET_FPS = 30.0
}
