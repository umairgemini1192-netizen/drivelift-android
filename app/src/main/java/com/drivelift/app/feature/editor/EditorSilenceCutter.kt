package com.drivelift.app.feature.editor

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.log10
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Audio-level silence cutter (PR 7): finds pauses from decoded PCM RMS levels (no ML model,
 * no network, no disk writes) and removes them as a single Undo-able edit.
 */
object EditorSilenceCutter {
    const val DEFAULT_THRESHOLD_DB = -36.0
    const val DEFAULT_MIN_SILENCE_US = 600_000L
    const val DEFAULT_PADDING_US = 120_000L
    const val WINDOW_US = 50_000L
    private const val CODEC_TIMEOUT_US = 10_000L
    private const val PCM_16_MAX = 32768.0
    private const val MIN_LINEAR_RMS = 1e-6

    /**
     * Pure solver converting timestamped window RMS dBFS readings into timeline [TimeRange] spans
     * that stay at or below [thresholdDb] for at least [minSilenceUs] after keeping [paddingUs]
     * around non-silent speech on adjacent edges.
     */
    fun computeSilentRanges(
        windowRmsDb: List<Pair<Long, Double>>,
        durationUs: Long,
        thresholdDb: Double = DEFAULT_THRESHOLD_DB,
        minSilenceUs: Long = DEFAULT_MIN_SILENCE_US,
        paddingUs: Long = DEFAULT_PADDING_US,
    ): List<TimeRange> {
        if (windowRmsDb.isEmpty() || durationUs <= 0L) return emptyList()
        val sorted = windowRmsDb.sortedBy { it.first }
        val raw = ArrayList<TimeRange>()
        var runStart: Long? = null
        var runStartIndex = -1
        for (i in sorted.indices) {
            val (t, db) = sorted[i]
            val silent = db <= thresholdDb
            if (silent && runStart == null) {
                runStart = t.coerceIn(0L, durationUs)
                runStartIndex = i
            } else if (!silent && runStart != null) {
                val end = t.coerceIn(runStart, durationUs)
                raw += trimPadding(
                    startUs = runStart,
                    endUs = end,
                    padStart = runStartIndex > 0,
                    padEnd = true,
                    paddingUs = paddingUs,
                )
                runStart = null
                runStartIndex = -1
            }
        }
        if (runStart != null) {
            val lastEnd = (sorted.last().first + WINDOW_US).coerceIn(runStart, durationUs)
            raw += trimPadding(
                startUs = runStart,
                endUs = lastEnd,
                padStart = runStartIndex > 0,
                padEnd = false,
                paddingUs = paddingUs,
            )
        }
        return raw.filter { it.durationUs >= minSilenceUs.coerceAtLeast(EditorEdits.MIN_CLIP_US) }
    }

    private fun trimPadding(
        startUs: Long,
        endUs: Long,
        padStart: Boolean,
        padEnd: Boolean,
        paddingUs: Long,
    ): TimeRange {
        val pad = paddingUs.coerceAtLeast(0L)
        val s = if (padStart) startUs + pad else startUs
        val e = if (padEnd) endUs - pad else endUs
        return TimeRange(s, e)
    }

    /**
     * Removes [silentRanges] from [project]'s main strip with ripple delete in one atomic
     * [EditOutcome.Applied] so one Undo restores the original timeline verbatim.
     */
    fun removeSilentRanges(project: EditorProject, silentRanges: List<TimeRange>): EditOutcome {
        val track = project.mainTrack
        if (track.locked) {
            return EditOutcome.Refused("Track ${track.id} is locked. Unlock it to change it.")
        }
        val merged = mergeRanges(silentRanges, project.durationUs)
        if (merged.isEmpty()) return EditOutcome.NoChange
        var current = project
        var changed = false
        for (range in merged.sortedByDescending { it.startUs }) {
            when (val step = EditorEdits.deleteRange(current, track.id, range, ripple = true)) {
                is EditOutcome.Applied -> {
                    current = step.project
                    changed = true
                }
                is EditOutcome.Refused -> return step
                EditOutcome.NoChange -> Unit
            }
        }
        if (!changed) return EditOutcome.NoChange
        if (current.mainTrack.clips.isEmpty()) {
            return EditOutcome.Refused("Every clip was silent. No cuts were made.")
        }
        val fitted = current.copy(
            playheadUs = current.playheadUs.coerceIn(0L, current.durationUs),
            transitions = EditorLooks.fitTransitions(current),
        )
        return EditOutcome.Applied(fitted, "Cut silences")
    }

    private fun mergeRanges(ranges: List<TimeRange>, durationUs: Long): List<TimeRange> {
        val valid = ranges
            .map { TimeRange(it.startUs.coerceIn(0L, durationUs), it.endUs.coerceIn(0L, durationUs)) }
            .filter { it.durationUs >= EditorEdits.MIN_CLIP_US }
            .sortedBy { it.startUs }
        if (valid.isEmpty()) return emptyList()
        val out = ArrayList<TimeRange>()
        var cur = valid.first()
        for (i in 1 until valid.size) {
            val next = valid[i]
            if (next.startUs <= cur.endUs) {
                cur = TimeRange(cur.startUs, maxOf(cur.endUs, next.endUs))
            } else {
                out += cur
                cur = next
            }
        }
        out += cur
        return out
    }

    /** Computes RMS dBFS for a slice of signed 16-bit PCM samples. */
    fun rmsDb(samples: ShortArray, count: Int = samples.size): Double {
        if (count <= 0) return 20.0 * log10(MIN_LINEAR_RMS)
        var sumSq = 0.0
        for (i in 0 until count) {
            val norm = samples[i].toDouble() / PCM_16_MAX
            sumSq += norm * norm
        }
        val rms = sqrt(sumSq / count).coerceAtLeast(MIN_LINEAR_RMS)
        return 20.0 * log10(rms)
    }

    /** Decodes main-track clips in memory to find silent timeline ranges (zero disk writes). */
    suspend fun analyzeSilences(
        context: Context,
        project: EditorProject,
        openMediaDataSource: (() -> MediaDataSource)? = null,
        thresholdDb: Double = DEFAULT_THRESHOLD_DB,
        minSilenceUs: Long = DEFAULT_MIN_SILENCE_US,
        paddingUs: Long = DEFAULT_PADDING_US,
        onProgress: (Float) -> Unit = {},
    ): List<TimeRange> = withContext(Dispatchers.IO) {
        val clips = project.mainTrack.clips.sortedBy { it.startUs }
        if (clips.isEmpty()) return@withContext emptyList()
        val windows = ArrayList<Pair<Long, Double>>()
        clips.forEachIndexed { idx, clip ->
            coroutineContext.ensureActive()
            val media = project.mediaById(clip.mediaId) ?: return@forEachIndexed
            val clipWindows = decodeClipWindowRmsDb(context, media.uri, clip, openMediaDataSource) { frac ->
                onProgress(((idx + frac) / clips.size).coerceIn(0f, 1f))
            }
            windows += clipWindows
        }
        onProgress(1f)
        computeSilentRanges(windows, project.durationUs, thresholdDb, minSilenceUs, paddingUs)
    }

    private suspend fun decodeClipWindowRmsDb(
        context: Context,
        uri: String,
        clip: EditorClip,
        openMediaDataSource: (() -> MediaDataSource)?,
        onProgress: (Float) -> Unit,
    ): List<Pair<Long, Double>> {
        val extractor = MediaExtractor()
        val dataSource = openMediaDataSource?.invoke()
        var codec: MediaCodec? = null
        val results = ArrayList<Pair<Long, Double>>()
        try {
            if (dataSource != null) extractor.setDataSource(dataSource) else extractor.setDataSource(context, Uri.parse(uri), null)
            val audioTrack = (0 until extractor.trackCount).firstOrNull { i ->
                extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return emptyList()
            extractor.selectTrack(audioTrack)
            val format = extractor.getTrackFormat(audioTrack)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return emptyList()
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8_000)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            val pcmEncoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                format.getInteger(MediaFormat.KEY_PCM_ENCODING)
            } else {
                AudioFormat.ENCODING_PCM_16BIT
            }
            if (pcmEncoding != AudioFormat.ENCODING_PCM_16BIT) return emptyList()

            extractor.seekTo(clip.sourceInUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }
            val info = MediaCodec.BufferInfo()
            val framesPerWindow = ((sampleRate * WINDOW_US) / 1_000_000L).toInt().coerceAtLeast(1)
            var sumSq = 0.0
            var frameCount = 0
            var windowStartUs = clip.sourceInUs
            var inputDone = false
            var outputDone = false
            val spanUs = (clip.sourceOutUs - clip.sourceInUs).coerceAtLeast(1L)

            while (!outputDone) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inBuf = codec.getInputBuffer(inIndex)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        val sampleTime = extractor.sampleTime
                        if (sampleSize < 0 || sampleTime > clip.sourceOutUs) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, sampleSize, sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)
                if (outIndex >= 0) {
                    val outBuf = codec.getOutputBuffer(outIndex)
                    if (outBuf != null && info.size > 0 && info.presentationTimeUs >= clip.sourceInUs) {
                        if (frameCount == 0) windowStartUs = info.presentationTimeUs
                        val dup = outBuf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                        dup.position(info.offset)
                        dup.limit(info.offset + info.size)
                        val totalShorts = info.size / 2
                        val totalFrames = totalShorts / channels
                        var f = 0
                        while (f < totalFrames) {
                            var mono = 0.0
                            for (c in 0 until channels) {
                                mono += dup.short.toDouble() / PCM_16_MAX
                            }
                            mono /= channels
                            sumSq += mono * mono
                            frameCount++
                            if (frameCount >= framesPerWindow) {
                                val rms = sqrt(sumSq / frameCount).coerceAtLeast(MIN_LINEAR_RMS)
                                val seqUs = clip.sequenceAt(windowStartUs.coerceIn(clip.sourceInUs, clip.sourceOutUs))
                                results += seqUs to (20.0 * log10(rms))
                                sumSq = 0.0
                                frameCount = 0
                                windowStartUs += WINDOW_US
                            }
                            f++
                        }
                        onProgress(((info.presentationTimeUs - clip.sourceInUs).toFloat() / spanUs).coerceIn(0f, 1f))
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                }
            }
            if (frameCount > 0) {
                val rms = sqrt(sumSq / frameCount).coerceAtLeast(MIN_LINEAR_RMS)
                val seqUs = clip.sequenceAt(windowStartUs.coerceIn(clip.sourceInUs, clip.sourceOutUs))
                results += seqUs to (20.0 * log10(rms))
            }
        } catch (_: Exception) {
            return emptyList()
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
            dataSource?.close()
        }
        return results
    }
}
