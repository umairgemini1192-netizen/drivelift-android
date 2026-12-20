package com.drivelift.app.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

/**
 * Precision tools (player brief stage 4, 20 December 2026): Review, the A-B loop and bookmarks.
 *
 * - Review plays the last N seconds (the Skip time) before the moment it was started at half
 *   speed, round and round, and Exit review puts the video back exactly where, how fast and
 *   whether it was playing. It never carries over to another video.
 * - A-B loops [A, B). B must be after A. A seek outside the range pauses the loop and keeps the
 *   ends until they are cleared.
 * - Bookmarks are moments of one video, kept on this phone by the video's identity. Vault videos
 *   keep none, so no trace of them is written outside the vault.
 *
 * Only one loop runs at a time: Review takes over while it runs and gives the A-B loop back after.
 */
internal data class LoopRange(val startMs: Long, val endMs: Long)

/** Review's range: the [seconds] before [positionMs], or null at the very start. */
internal fun reviewRange(positionMs: Long, seconds: Int): LoopRange? {
    if (positionMs <= 0L) return null
    val span = clampSkipSeconds(seconds) * 1000L
    return LoopRange((positionMs - span).coerceAtLeast(0L), positionMs)
}

/** The A-B loop for these ends, or null unless both are set and B is after A. */
internal fun abLoop(a: Long?, b: Long?): LoopRange? = if (a != null && b != null && b > a) LoopRange(a, b) else null

/** Where playback jumps when it reaches the end of [loop], or null to carry on. */
internal fun loopSeekTarget(positionMs: Long, loop: LoopRange?): Long? =
    if (loop != null && positionMs >= loop.endMs) loop.startMs else null

/** True when [targetMs] is outside [loop], so an explicit seek there pauses the loop. */
internal fun leavesLoop(targetMs: Long, loop: LoopRange?): Boolean =
    loop != null && (targetMs < loop.startMs || targetMs >= loop.endMs)

/** "A-B 0:08 to 0:12 (4 s)". */
internal fun abLabel(loop: LoopRange): String =
    "A-B ${formatPlaybackTime(loop.startMs)} to ${formatPlaybackTime(loop.endMs)} (${(loop.endMs - loop.startMs + 500) / 1000} s)"

/** What Review and its exit restore: where, how fast, whether it played, and the loop before it. */
internal data class ReviewSnapshot(
    val positionMs: Long,
    val speed: Float,
    val playing: Boolean,
    val range: LoopRange,
)

/** Saves a running Review as text, so it survives a rotation or a recreated screen. */
internal val ReviewSnapshotSaver = androidx.compose.runtime.saveable.Saver<ReviewSnapshot?, String>(
    save = { r -> r?.let { "${it.positionMs}|${it.speed}|${it.playing}|${it.range.startMs}|${it.range.endMs}" } ?: "" },
    restore = { decodeReviewSnapshot(it) },
)

internal fun decodeReviewSnapshot(raw: String): ReviewSnapshot? {
    val p = raw.split('|')
    if (p.size != 5) return null
    val position = p[0].toLongOrNull() ?: return null
    val speed = p[1].toFloatOrNull()?.takeIf { it > 0f } ?: return null
    val playing = p[2].toBooleanStrictOrNull() ?: return null
    val start = p[3].toLongOrNull() ?: return null
    val end = p[4].toLongOrNull()?.takeIf { it > start } ?: return null
    return ReviewSnapshot(position, speed, playing, LoopRange(start, end))
}

/** Bookmarks of one video, kept in app preferences by the video's identity (never for the vault). */
internal object VideoBookmarks {
    private const val PREFS = "video_bookmarks"

    /** Two bookmarks closer than this are the same moment. */
    const val SAME_MOMENT_MS = 250L

    fun load(context: Context, key: String): List<Long> =
        decode(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null))

    /**
     * Bookmarks under [key], moving any kept under the older [legacyKey] (the source's own key,
     * used before the video memory key existed) across, so none are lost.
     */
    fun loadMoving(context: Context, key: String, legacyKey: String?): List<Long> {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = decode(sp.getString(key, null))
        if (legacyKey == null || legacyKey == key) return current
        val legacy = sp.getString(legacyKey, null) ?: return current
        val merged = decode(legacy).fold(current) { acc, ms -> added(acc, ms) }
        sp.edit().remove(legacyKey).putString(key, encode(merged)).apply()
        return merged
    }

    fun save(context: Context, key: String, marks: List<Long>) {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (marks.isEmpty()) sp.edit().remove(key).apply() else sp.edit().putString(key, encode(marks)).apply()
    }

    /** [marks] with [ms] added in order; unchanged when a bookmark is already within [SAME_MOMENT_MS]. */
    fun added(marks: List<Long>, ms: Long): List<Long> =
        if (marks.any { kotlin.math.abs(it - ms) < SAME_MOMENT_MS }) marks else (marks + ms.coerceAtLeast(0L)).sorted()

    fun encode(marks: List<Long>): String = marks.joinToString(",")

    fun decode(raw: String?): List<Long> =
        raw.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.filter { it >= 0 }.distinct().sorted()
}

/** The bookmarks of the video playing: go to one, or remove it with Undo while the list is open. */
@Composable
internal fun BookmarksDialog(
    marks: List<Long>,
    onGo: (Long) -> Unit,
    onRemove: (Long) -> Unit,
    onUndo: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var removed by remember { mutableStateOf<Long?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bookmarks") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()).testTag("video-bookmarks"),
                verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            ) {
                if (marks.isEmpty()) {
                    Text("No bookmarks in this video yet.", style = MaterialTheme.typography.bodyMedium)
                }
                marks.forEach { ms ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(formatPlaybackTime(ms), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        TextButton(
                            onClick = { onGo(ms) },
                            modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-bookmark-go-$ms"),
                        ) { Text("Go") }
                        TextButton(
                            onClick = {
                                removed = ms
                                onRemove(ms)
                            },
                            modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-bookmark-remove-$ms"),
                        ) { Text("Remove") }
                    }
                }
                removed?.let { ms ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Removed ${formatPlaybackTime(ms)}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                onUndo(ms)
                                removed = null
                            },
                            modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-bookmark-undo"),
                        ) { Text("Undo") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
