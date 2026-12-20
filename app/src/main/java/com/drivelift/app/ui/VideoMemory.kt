package com.drivelift.app.ui

import android.content.Context

/**
 * Playback memory (player brief stage 5, 20 December 2026): where each video was left, at what
 * speed and turned which way, kept on this phone so the video opens there again next time.
 *
 * - A video is known by its source, its account (Drive), its own id and a revision (size and
 *   modified time), so a replaced file with the same name never inherits another one's place, and
 *   two Drive accounts never share one.
 * - Places are written at checkpoints (pause, leaving the screen, closing, and every few seconds
 *   while playing), never on every frame. A video played to its end opens at the start again.
 * - Memory can be turned off (which also clears it), cleared, or forgotten for one video.
 * - Vault videos have no memory key, so nothing about them is kept outside the vault.
 * - The Skip time and other settings for all videos stay global and are not kept here.
 */
internal data class VideoMemoryRecord(
    val positionMs: Long,
    val speed: Float,
    val quarterTurns: Int,
    val savedAtMs: Long,
)

internal object VideoMemory {
    private const val PREFS = "video_memory"
    private const val OFF_KEY = "__memory_off"

    /** Only this many videos are remembered; the least recently played are forgotten first. */
    const val MAX_VIDEOS = 200

    /** A place this close to the end counts as finished: the video opens at the start. */
    const val FINISHED_TAIL_MS = 2_000L

    /** A place this close to the start, at normal speed and unturned, is not worth keeping. */
    const val NOT_WORTH_KEEPING_MS = 3_000L

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = !prefs(context).getBoolean(OFF_KEY, false)

    /** Turning memory off also clears every place it kept. */
    fun setEnabled(context: Context, on: Boolean) {
        val sp = prefs(context)
        if (on) {
            sp.edit().remove(OFF_KEY).apply()
        } else {
            sp.edit().clear().putBoolean(OFF_KEY, true).apply()
        }
    }

    fun load(context: Context, key: String): VideoMemoryRecord? =
        if (!enabled(context)) null else decode(prefs(context).getString(key, null))

    fun save(context: Context, key: String, positionMs: Long, durationMs: Long, speed: Float, quarterTurns: Int, nowMs: Long) {
        if (!enabled(context)) return
        val sp = prefs(context)
        if (!worthKeeping(positionMs, durationMs, speed, quarterTurns)) {
            if (sp.contains(key)) sp.edit().remove(key).apply()
            return
        }
        val record = VideoMemoryRecord(positionMs.coerceAtLeast(0L), speed, quarterTurns.mod(4), nowMs)
        val edit = sp.edit().putString(key, encode(record))
        val saved = sp.all.mapNotNull { (k, v) -> if (k == OFF_KEY || k == key) null else (v as? String)?.let { decode(it) }?.let { k to it.savedAtMs } }
            .toMap() + (key to nowMs)
        evicted(saved, MAX_VIDEOS).forEach { edit.remove(it) }
        edit.apply()
    }

    fun forget(context: Context, key: String) {
        prefs(context).edit().remove(key).apply()
    }

    /** Clears every kept place; memory stays on or off as it was. */
    fun clear(context: Context) {
        val sp = prefs(context)
        val off = !enabled(context)
        val edit = sp.edit().clear()
        if (off) edit.putBoolean(OFF_KEY, true)
        edit.apply()
    }

    /** False for a finished video, an unknown spot or one at the start with nothing changed. */
    fun worthKeeping(positionMs: Long, durationMs: Long, speed: Float, quarterTurns: Int): Boolean {
        if (finished(positionMs, durationMs)) return false
        val changedLook = speed != 1f || quarterTurns.mod(4) != 0
        return positionMs >= NOT_WORTH_KEEPING_MS || changedLook
    }

    fun finished(positionMs: Long, durationMs: Long): Boolean =
        durationMs > 0L && positionMs >= durationMs - FINISHED_TAIL_MS

    /** The keys to drop so at most [max] remain, the least recently saved first. */
    fun evicted(savedAt: Map<String, Long>, max: Int): List<String> {
        if (savedAt.size <= max) return emptyList()
        return savedAt.entries.sortedBy { it.value }.take(savedAt.size - max).map { it.key }
    }

    fun encode(record: VideoMemoryRecord): String =
        "${record.positionMs}|${record.speed}|${record.quarterTurns}|${record.savedAtMs}"

    fun decode(raw: String?): VideoMemoryRecord? {
        val parts = raw?.split('|') ?: return null
        if (parts.size != 4) return null
        val position = parts[0].toLongOrNull()?.takeIf { it >= 0 } ?: return null
        val speed = parts[1].toFloatOrNull()?.takeIf { it > 0f && it <= MAX_SPEED } ?: return null
        val turns = parts[2].toIntOrNull()?.mod(4) ?: return null
        val at = parts[3].toLongOrNull() ?: return null
        return VideoMemoryRecord(position, speed, turns, at)
    }

    private const val MAX_SPEED = 4f
}

/**
 * The identity a video's memory and bookmarks are kept under: the source kind, the account (only
 * for Drive), the video's own id and its revision. Null parts are left empty.
 */
internal fun videoMemoryKey(kind: String, account: String?, id: String, revision: String): String =
    "$kind:${account.orEmpty()}:$id#$revision"

/**
 * Players this process has opened. A screen restored by Android with a player that this process
 * never opened was brought back after the process ended: that video opens paused, never playing
 * by itself.
 */
internal object LivePlayback {
    private val opened = mutableSetOf<String>()

    /** True the first time [key] is opened in this process. */
    @Synchronized
    fun firstOpen(key: String): Boolean = opened.add(key)
}

/** A restored screen opens paused when the process that played it is gone. */
internal fun opensPaused(restoredScreen: Boolean, firstOpenInProcess: Boolean): Boolean =
    restoredScreen && firstOpenInProcess
