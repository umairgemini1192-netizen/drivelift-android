package com.drivelift.app.feature.editor

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Editor drafts, saved after every committed edit so a closed app or a phone restart loses
 * nothing. One draft per source video, in the app's own files (never shared, never in the
 * gallery). A draft holds clip references only: no video bytes, no frames.
 *
 * Each save writes a new file and swaps it in, keeping the previous good draft beside it; a draft
 * that cannot be read falls back to that one. Deleting a draft never touches the source video or
 * any exported video.
 */
object EditorDraftCodec {
    const val VERSION = 1

    fun encode(project: EditorProject): String = JSONObject().apply {
        put("version", VERSION)
        put("id", project.id)
        put("name", project.name)
        put("playheadUs", project.playheadUs)
        put("nextSerial", project.nextSerial)
        put("selected", JSONArray(project.selectedClipIds.sorted()))
        project.mark?.let { put("mark", JSONObject().put("startUs", it.startUs).put("endUs", it.endUs)) }
        project.targetTrackId?.let { put("target", it) }
        put("markers", JSONArray(project.markers.map { JSONObject().put("id", it.id).put("timeUs", it.timeUs).put("label", it.label) }))
        put("titles", JSONArray(project.titles.map {
            JSONObject().put("id", it.id).put("start", it.startUs).put("end", it.endUs).put("text", it.text).put("second", it.secondText)
                .put("size", it.size.toDouble()).put("x", it.x.toDouble()).put("y", it.y.toDouble())
        }))
        put("transitions", JSONArray(project.transitions.map {
            JSONObject().put("left", it.leftClipId).put("right", it.rightClipId).put("duration", it.durationUs)
        }))
        put("media", JSONArray(project.media.map { m ->
            JSONObject()
                .put("id", m.id).put("uri", m.uri).put("name", m.name)
                .put("durationUs", m.durationUs).put("sizeBytes", m.sizeBytes)
                .put("modifiedMs", m.modifiedMs).put("frameUs", m.frameUs)
                .apply { if (m.aspect.isFinite() && m.aspect > 0.05f) put("aspect", m.aspect.toDouble()) }
        }))
        put("tracks", JSONArray(project.tracks.map { t ->
            JSONObject()
                .put("id", t.id).put("kind", t.kind.name).put("locked", t.locked)
                .put("clips", JSONArray(t.clips.map { c ->
                    JSONObject()
                        .put("id", c.id).put("mediaId", c.mediaId)
                        .put("in", c.sourceInUs).put("out", c.sourceOutUs)
                        .put("start", c.startUs).put("speed", c.speedHundredths)
                        .apply { if (c.ramp != SpeedRamp.NONE) put("ramp", c.ramp.name) }
                        .apply { c.groupId?.let { put("group", it) } }
                        .apply { if (!c.transform.isNone) put("transform", transformJson(c.transform)) }
                        .apply {
                            if (!c.color.isNone) {
                                put("color", JSONObject().put("b", c.color.brightness.toDouble()).put("c", c.color.contrast.toDouble()).put("s", c.color.saturation.toDouble()))
                            }
                        }
                        .apply {
                            if (c.keyframes.isNotEmpty()) {
                                put("keys", JSONArray(c.keyframes.map { k -> transformJson(k.transform).put("at", k.sourceUs) }))
                            }
                            if (c.propertyKeys.isNotEmpty()) {
                                put(
                                    "pkeys",
                                    JSONArray(c.propertyKeys.map { k ->
                                        JSONObject()
                                            .put("at", k.sourceUs)
                                            .put("p", k.property.name)
                                            .put("v", k.value.toDouble())
                                            .put("vy", k.valueY.toDouble())
                                            .put("e", k.ease.name)
                                    }),
                                )
                            }
                        }
                        .apply {
                            if (!c.crop.isNone) {
                                put(
                                    "crop",
                                    JSONObject()
                                        .put("l", c.crop.left.toDouble())
                                        .put("t", c.crop.top.toDouble())
                                        .put("r", c.crop.right.toDouble())
                                        .put("b", c.crop.bottom.toDouble())
                                        .put("rot", c.crop.rotationDeg.toDouble())
                                        .put("a", c.crop.aspect.name),
                                )
                            }
                        }
                }))
        }))
    }.toString()

    /** Reads a draft, or null when it is not a draft this version understands. */
    fun decode(text: String): EditorProject? = runCatching {
        val o = JSONObject(text)
        if (o.getInt("version") != VERSION) return null
        val media = o.getJSONArray("media").objects().map { m ->
            EditorMedia(
                id = m.getString("id"), uri = m.getString("uri"), name = m.getString("name"),
                durationUs = m.getLong("durationUs"), sizeBytes = m.getLong("sizeBytes"),
                modifiedMs = m.getLong("modifiedMs"), frameUs = m.optLong("frameUs", EditorMedia.DEFAULT_FRAME_US),
                aspect = m.optDouble("aspect", 0.0).toFloat(),
            )
        }
        val tracks = o.getJSONArray("tracks").objects().map { t ->
            EditorTrack(
                id = t.getString("id"),
                kind = TrackKind.valueOf(t.getString("kind")),
                locked = t.optBoolean("locked", false),
                clips = t.getJSONArray("clips").objects().map { c ->
                    val rawLegacyKeys = c.optJSONArray("keys")?.objects()?.map { k -> TransformKey(k.getLong("at"), readTransform(k)) }
                        ?.sortedBy { it.sourceUs }
                    val rawPKeys = c.optJSONArray("pkeys")?.objects()?.mapNotNull { k ->
                        val prop = runCatching { KeyframeProperty.valueOf(k.getString("p")) }.getOrNull() ?: return@mapNotNull null
                        PropertyKey(
                            sourceUs = k.getLong("at"),
                            property = prop,
                            value = k.optDouble("v", 0.0).toFloat(),
                            valueY = k.optDouble("vy", 0.0).toFloat(),
                            ease = KeyframeEase.of(k.optString("e", KeyframeEase.SMOOTH.name)),
                        )
                    }?.sortedWith(compareBy({ it.sourceUs }, { it.property.ordinal }))
                    // Old all-in-one drafts (keys without pkeys) load as one keyframe per property.
                    val migratedKeys = when {
                        rawPKeys != null -> (rawLegacyKeys ?: emptyList()) to rawPKeys
                        !rawLegacyKeys.isNullOrEmpty() -> emptyList<TransformKey>() to EditorLayers.expandLegacyKeyframes(rawLegacyKeys)
                        else -> emptyList<TransformKey>() to emptyList()
                    }
                    EditorClip(
                        id = c.getString("id"), mediaId = c.getString("mediaId"),
                        sourceInUs = c.getLong("in"), sourceOutUs = c.getLong("out"),
                        startUs = c.getLong("start"), speedHundredths = c.optInt("speed", 100),
                        ramp = SpeedRamp.of(c.optString("ramp", "")),
                        groupId = if (c.has("group")) c.getString("group") else null,
                        transform = c.optJSONObject("transform")?.let(::readTransform) ?: ClipTransform.NONE,
                        color = c.optJSONObject("color")?.let {
                            ClipColor(it.optDouble("b", 0.0).toFloat(), it.optDouble("c", 0.0).toFloat(), it.optDouble("s", 0.0).toFloat())
                        } ?: ClipColor.NONE,
                        keyframes = migratedKeys.first,
                        propertyKeys = migratedKeys.second,
                        crop = c.optJSONObject("crop")?.let {
                            val asp = runCatching { CropAspect.valueOf(it.optString("a", "CUSTOM")) }.getOrDefault(CropAspect.CUSTOM)
                            ClipCrop(
                                left = it.optDouble("l", 0.0).toFloat().coerceIn(0f, 0.9f),
                                top = it.optDouble("t", 0.0).toFloat().coerceIn(0f, 0.9f),
                                right = it.optDouble("r", 1.0).toFloat().coerceIn(0.1f, 1f),
                                bottom = it.optDouble("b", 1.0).toFloat().coerceIn(0.1f, 1f),
                                rotationDeg = it.optDouble("rot", 0.0).toFloat().coerceIn(-45f, 45f),
                                aspect = asp,
                            )
                        } ?: ClipCrop.NONE,
                    )
                }.sortedBy { it.startUs },
            )
        }
        val selected = o.optJSONArray("selected")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet()
        val mark = o.optJSONObject("mark")?.let { TimeRange(it.getLong("startUs"), it.getLong("endUs")) }
        val markers = o.optJSONArray("markers")?.objects()?.map {
            EditorMarker(it.getString("id"), it.getLong("timeUs"), it.optString("label", ""))
        }?.sortedBy { it.timeUs } ?: emptyList()
        val target = if (o.has("target")) o.getString("target") else null
        val titles = o.optJSONArray("titles")?.objects()?.map {
            EditorTitle(
                id = it.getString("id"), startUs = it.getLong("start"), endUs = it.getLong("end"),
                text = it.optString("text", ""), secondText = it.optString("second", ""),
                size = it.optDouble("size", 0.06).toFloat(), x = it.optDouble("x", 0.0).toFloat(), y = it.optDouble("y", 0.35).toFloat(),
            )
        }?.sortedBy { it.startUs } ?: emptyList()
        val transitions = o.optJSONArray("transitions")?.objects()?.map {
            EditorTransition(it.getString("left"), it.getString("right"), it.getLong("duration"))
        } ?: emptyList()
        val project = EditorProject(
            id = o.getString("id"),
            name = o.getString("name"),
            media = media,
            tracks = tracks,
            playheadUs = o.optLong("playheadUs", 0L),
            selectedClipIds = selected,
            mark = mark,
            nextSerial = o.getLong("nextSerial"),
            markers = markers,
            targetTrackId = target,
            titles = titles,
            transitions = transitions,
        )
        project.takeIf { valid(it) }
    }.getOrNull()

    /** A draft only opens when every clip points at a known source and stays inside it. */
    internal fun valid(p: EditorProject): Boolean =
        p.tracks.count { it.kind == TrackKind.MAIN } == 1 &&
            p.tracks.all { t ->
                t.clips.all { c ->
                    val m = p.mediaById(c.mediaId)
                    m != null && c.sourceInUs >= 0L && c.sourceOutUs <= m.durationUs && c.sourceOutUs > c.sourceInUs &&
                        c.speedHundredths in 5..200
                }
            }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

    private fun transformJson(t: ClipTransform): JSONObject = JSONObject()
        .put("scale", t.scale.toDouble()).put("x", t.x.toDouble()).put("y", t.y.toDouble())
        .put("rotation", t.rotationDeg.toDouble()).put("opacity", t.opacity.toDouble())

    private fun readTransform(o: JSONObject): ClipTransform = ClipTransform(
        scale = o.optDouble("scale", 1.0).toFloat(),
        x = o.optDouble("x", 0.0).toFloat(),
        y = o.optDouble("y", 0.0).toFloat(),
        rotationDeg = o.optDouble("rotation", 0.0).toFloat(),
        opacity = o.optDouble("opacity", 1.0).toFloat(),
    )
}

/** Lightweight summary of one saved editor draft for the Drafts list sheet. */
data class EditorDraftSummary(
    val id: String,
    val name: String,
    val durationUs: Long,
    val clipCount: Int,
    val modifiedMs: Long,
)

/**
 * How a draft's text is written and read. Plain text for the app's own drafts; the vault passes
 * one that encrypts with the vault's key, so a vault video's edits never sit on the phone in the
 * clear (owner report, 23 December 2026 PKT: vault edits were lost because none were kept).
 */
interface EditorDraftIo {
    fun write(file: File, projectId: String, text: String)
    fun read(file: File, projectId: String): String

    object Plain : EditorDraftIo {
        override fun write(file: File, projectId: String, text: String) = file.writeText(text)
        override fun read(file: File, projectId: String): String = file.readText()
    }
}

/** Where drafts live: the app's own files, one per source video (the vault keeps its own, encrypted). */
class EditorDraftStore(private val dir: File, private val io: EditorDraftIo = EditorDraftIo.Plain) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, "editor-drafts"))

    private fun file(projectId: String) = File(dir, "$projectId.json")
    private fun previous(projectId: String) = File(dir, "$projectId.prev.json")

    /**
     * Writes one draft. Writes for a project run one at a time, across every store in the app,
     * and a snapshot older than the one already written is skipped, so a slow autosave can never
     * publish over the save made when the editor closed (Codex P1). [stamp] is taken with
     * [nextStamp] when the snapshot is taken, on the caller's thread.
     */
    fun save(project: EditorProject, stamp: Long = nextStamp()): Boolean = synchronized(lockFor(project.id)) {
        if (stamp <= (written[project.id] ?: Long.MIN_VALUE)) return@synchronized true
        val ok = runCatching {
            dir.mkdirs()
            val target = file(project.id)
            val temp = File(dir, "${project.id}.tmp")
            io.write(temp, project.id, EditorDraftCodec.encode(project))
            if (target.exists()) {
                previous(project.id).delete()
                target.renameTo(previous(project.id))
            }
            temp.renameTo(target)
        }.getOrDefault(false)
        if (ok) written[project.id] = stamp
        ok
    }

    /** The latest draft, else the one before it, else null. */
    fun load(projectId: String): EditorProject? =
        listOf(file(projectId), previous(projectId)).firstNotNullOfOrNull { f ->
            runCatching { f.takeIf { it.exists() }?.let { io.read(it, projectId) }?.let(EditorDraftCodec::decode) }.getOrNull()
        }

    fun has(projectId: String): Boolean = load(projectId) != null

    /** Lists all readable saved drafts (ignoring backups/temp files), newest modified first. */
    fun listAll(): List<EditorDraftSummary> {
        val entries = dir.listFiles() ?: return emptyList()
        return entries
            .filter { it.isFile && it.name.endsWith(".json") && !it.name.endsWith(".prev.json") }
            .mapNotNull { f ->
                val project = runCatching { io.read(f, f.name.substringBefore('.')).let(EditorDraftCodec::decode) }.getOrNull()
                    ?: return@mapNotNull null
                EditorDraftSummary(
                    id = project.id,
                    name = project.name,
                    durationUs = project.durationUs,
                    clipCount = project.tracks.sumOf { it.clips.size },
                    modifiedMs = f.lastModified(),
                )
            }
            .sortedByDescending { it.modifiedMs }
    }

    /** Removes the draft only; the source video and any exported video stay. */
    fun delete(projectId: String): Unit = synchronized(lockFor(projectId)) {
        file(projectId).delete()
        previous(projectId).delete()
        File(dir, "$projectId.tmp").delete()
    }

    companion object {
        private val stamps = java.util.concurrent.atomic.AtomicLong()
        private val written = java.util.concurrent.ConcurrentHashMap<String, Long>()
        private val locks = java.util.concurrent.ConcurrentHashMap<String, Any>()

        private fun lockFor(projectId: String): Any = locks.getOrPut(projectId) { Any() }

        /** Orders draft snapshots: a higher stamp is a newer snapshot. */
        fun nextStamp(): Long = stamps.incrementAndGet()

        /** One draft per source: the id comes from the source's address. */
        fun projectIdFor(sourceUri: String): String =
            "p" + java.security.MessageDigest.getInstance("SHA-256")
                .digest(sourceUri.toByteArray())
                .take(10)
                .joinToString("") { "%02x".format(it) }
    }
}
