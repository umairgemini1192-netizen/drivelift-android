package com.drivelift.app.feature.editor

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Supported UI languages for on-device caption probing. */
enum class CaptionLanguage(val localeTag: String, val label: String) {
    ENGLISH("en-US", "English"),
    URDU("ur-PK", "Urdu"),
}

/** Availability of a language pack for strictly offline on-device transcription. */
enum class CaptionSupport {
    AVAILABLE,
    DOWNLOADABLE_OFFLINE,
    UNSUPPORTED,
    REQUIRES_ANDROID_13,
}

/** One timed caption phrase produced on-device before being inserted as an editable [EditorTitle]. */
data class CaptionSegment(
    val startUs: Long,
    val endUs: Long,
    val text: String,
)

/** Outcome of an on-device caption generation run (zero network fallback). */
sealed interface CaptionResult {
    data class Ready(val segments: List<CaptionSegment>) : CaptionResult
    data class Unavailable(val reason: String) : CaptionResult
    data class Failed(val reason: String) : CaptionResult
}

/**
 * On-device Auto Captions (PR 7): uses Android 13+ `SpeechRecognizer.createOnDeviceSpeechRecognizer`
 * with `EXTRA_AUDIO_SOURCE` streaming decoded 16 kHz mono PCM from a temporary file (immediately
 * deleted in `finally`). Never falls back to a network service and never adds >50 MB bundled models.
 */
object EditorAutoCaptions {
    private const val TARGET_SAMPLE_RATE = 16_000
    private const val CODEC_TIMEOUT_US = 10_000L
    private const val TEMP_DIR_NAME = "captions-pcm"

    /**
     * Converts recognized [segments] into timed, editable [EditorTitle] entries as one atomic
     * Undo-able [EditOutcome.Applied].
     */
    fun applyCaptions(project: EditorProject, segments: List<CaptionSegment>): EditOutcome {
        val duration = project.durationUs
        if (duration <= 0L) return EditOutcome.NoChange
        var serial = project.nextSerial
        val added = ArrayList<EditorTitle>()
        for (seg in segments) {
            val cleaned = seg.text.trim()
            if (cleaned.isEmpty()) continue
            val start = seg.startUs.coerceIn(0L, duration)
            val end = seg.endUs.coerceIn(start, duration)
            if (end - start < EditorEdits.MIN_CLIP_US) continue
            added += EditorTitle(
                id = "t${serial++}",
                startUs = start,
                endUs = end,
                text = cleaned,
                secondText = "",
                size = 0.055f,
                x = 0f,
                y = 0.36f,
            )
        }
        if (added.isEmpty()) return EditOutcome.NoChange
        val merged = (project.titles + added).sortedBy { it.startUs }
        return EditOutcome.Applied(project.copy(titles = merged, nextSerial = serial), "Auto captions")
    }

    /** Splits a chunk of recognized words evenly into compact subtitle cues across `[startUs, endUs]`. */
    fun splitTranscriptIntoSegments(
        text: String,
        startUs: Long,
        endUs: Long,
        maxWordsPerCue: Int = 7,
    ): List<CaptionSegment> {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty() || endUs <= startUs) return emptyList()
        val cueSize = maxWordsPerCue.coerceAtLeast(1)
        val chunks = words.chunked(cueSize)
        val totalSpan = endUs - startUs
        return chunks.mapIndexedNotNull { idx, chunk ->
            val s = startUs + (totalSpan * idx) / chunks.size
            val e = startUs + (totalSpan * (idx + 1)) / chunks.size
            if (e - s < EditorEdits.MIN_CLIP_US) null else CaptionSegment(s, e, chunk.joinToString(" "))
        }
    }

    /** Checks offline on-device pack status without making any network request. */
    suspend fun checkOnDeviceLanguageSupport(context: Context, localeTag: String): CaptionSupport {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return CaptionSupport.REQUIRES_ANDROID_13
        }
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            return CaptionSupport.UNSUPPORTED
        }
        return withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { cont ->
                val recognizer = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrNull()
                if (recognizer == null) {
                    cont.resume(CaptionSupport.UNSUPPORTED)
                    return@suspendCancellableCoroutine
                }
                cont.invokeOnCancellation { runCatching { recognizer.destroy() } }
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                }
                val prefix = localeTag.substringBefore('-').lowercase()
                try {
                    recognizer.checkRecognitionSupport(
                        intent,
                        ContextCompat.getMainExecutor(context),
                        object : RecognitionSupportCallback {
                            override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                                val installed = recognitionSupport.installedOnDeviceLanguages
                                val supported = recognitionSupport.supportedOnDeviceLanguages
                                val pending = recognitionSupport.pendingOnDeviceLanguages
                                val status = when {
                                    installed.any { it.lowercase().startsWith(prefix) } -> CaptionSupport.AVAILABLE
                                    supported.any { it.lowercase().startsWith(prefix) } ||
                                        pending.any { it.lowercase().startsWith(prefix) } -> CaptionSupport.DOWNLOADABLE_OFFLINE
                                    else -> CaptionSupport.UNSUPPORTED
                                }
                                runCatching { recognizer.destroy() }
                                if (cont.isActive) cont.resume(status)
                            }

                            override fun onError(error: Int) {
                                runCatching { recognizer.destroy() }
                                if (cont.isActive) cont.resume(CaptionSupport.UNSUPPORTED)
                            }
                        },
                    )
                } catch (_: Exception) {
                    runCatching { recognizer.destroy() }
                    if (cont.isActive) cont.resume(CaptionSupport.UNSUPPORTED)
                }
            }
        }
    }

    /**
     * Transcribes [project]'s main strip strictly on-device. Returns [CaptionResult.Unavailable]
     * if Android 13+ or the offline language pack is missing (never falls back to network).
     */
    suspend fun transcribeOnDevice(
        context: Context,
        project: EditorProject,
        localeTag: String = CaptionLanguage.ENGLISH.localeTag,
        vaultMode: Boolean = false,
        openMediaDataSource: (() -> MediaDataSource)? = null,
        onProgress: (Float) -> Unit = {},
    ): CaptionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return CaptionResult.Unavailable("On-device file captions require Android 13 or newer.")
        }
        val support = checkOnDeviceLanguageSupport(context, localeTag)
        if (support != CaptionSupport.AVAILABLE) {
            val langName = CaptionLanguage.entries.firstOrNull { it.localeTag == localeTag }?.label ?: localeTag
            val detail = when (support) {
                CaptionSupport.DOWNLOADABLE_OFFLINE ->
                    "$langName offline speech pack is not downloaded on this phone. Install it in Android Speech Services settings."
                CaptionSupport.REQUIRES_ANDROID_13 ->
                    "On-device file captions require Android 13 or newer."
                else ->
                    "$langName is not supported by this phone's on-device speech recognizer (zero network fallback)."
            }
            return CaptionResult.Unavailable(detail)
        }
        // The decoded audio goes straight from the decoder to the recognizer through a pipe, so no
        // copy of the sound (a vault video's included) is ever written to storage.
        val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull()
            ?: return CaptionResult.Failed("On-device captioning could not start.")
        val readEnd = pipe[0]
        val writeEnd = pipe[1]
        return try {
            coroutineScope {
                val recognizerDone = AtomicBoolean(false)
                val decoding = async(Dispatchers.IO) {
                    try {
                        // Non-blocking writes, so a recognizer that stops reading can never leave
                        // the decoder stuck on a full pipe.
                        java.io.BufferedOutputStream(
                            NonBlockingPipeOutput(writeEnd.fileDescriptor) { recognizerDone.get() },
                            PIPE_WRITE_BUFFER_BYTES,
                        ).use { out ->
                            decodeMainTrackToPcm16kMono(context, project, out, openMediaDataSource) { frac ->
                                onProgress(frac * 0.95f)
                            }
                        }
                    } catch (e: IOException) {
                        0L
                    } finally {
                        // End of stream for the recognizer.
                        runCatching { writeEnd.close() }
                    }
                }
                val phrases = recognizePcmOnDevice(context, readEnd, localeTag)
                recognizerDone.set(true)
                val totalDurationUs = runCatching { decoding.await() }.getOrDefault(0L)
                    .takeIf { it > 0L } ?: project.durationUs
                onProgress(1f)
                when {
                    phrases.isEmpty() -> CaptionResult.Failed("No speech was recognized on-device.")
                    else -> CaptionResult.Ready(
                        splitTranscriptIntoSegments(phrases.joinToString(" "), 0L, minOf(totalDurationUs, project.durationUs)),
                    )
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            CaptionResult.Failed(e.message ?: "On-device captioning failed.")
        } finally {
            runCatching { readEnd.close() }
            runCatching { writeEnd.close() }
        }
    }

    private suspend fun recognizePcmOnDevice(
        context: Context,
        pfd: ParcelFileDescriptor,
        localeTag: String,
    ): List<String> = withContext(Dispatchers.Main.immediate) {
        suspendCancellableCoroutine { cont ->
            val recognizer = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrNull()
            if (recognizer == null) {
                runCatching { pfd.close() }
                cont.resume(emptyList())
                return@suspendCancellableCoroutine
            }
            val chunks = ArrayList<String>()
            var finished = false
            fun finish() {
                if (finished) return
                finished = true
                runCatching { recognizer.destroy() }
                runCatching { pfd.close() }
                if (cont.isActive) cont.resume(chunks.toList())
            }
            cont.invokeOnCancellation {
                finished = true
                runCatching { recognizer.destroy() }
                runCatching { pfd.close() }
            }
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) = finish()
                override fun onResults(results: Bundle?) {
                    val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                    if (!best.isNullOrEmpty() && chunks.isEmpty()) chunks += best
                    finish()
                }
                override fun onSegmentResults(segmentResults: Bundle) {
                    val best = segmentResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                    if (!best.isNullOrEmpty()) chunks += best
                }
                override fun onEndOfSegmentedSession() = finish()
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pfd)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, TARGET_SAMPLE_RATE)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
                }
            }
            runCatching { recognizer.startListening(intent) }.onFailure { finish() }
        }
    }

    /** Decodes main-strip clips into 16 kHz mono 16-bit raw PCM at [outFile]. */
    private suspend fun decodeMainTrackToPcm16kMono(
        context: Context,
        project: EditorProject,
        out: OutputStream,
        openMediaDataSource: (() -> MediaDataSource)?,
        onProgress: (Float) -> Unit,
    ): Long {
        val clips = project.mainTrack.clips.sortedBy { it.startUs }
        if (clips.isEmpty()) return 0L
        var writtenSamples = 0L
        clips.forEachIndexed { idx, clip ->
            coroutineContext.ensureActive()
            val media = project.mediaById(clip.mediaId) ?: return@forEachIndexed
            writtenSamples += decodeClipToPcm16kMono(context, media.uri, clip, openMediaDataSource, out) { f ->
                onProgress(((idx + f) / clips.size).coerceIn(0f, 1f))
            }
        }
        return (writtenSamples * 1_000_000L) / TARGET_SAMPLE_RATE
    }

    private suspend fun decodeClipToPcm16kMono(
        context: Context,
        uri: String,
        clip: EditorClip,
        openMediaDataSource: (() -> MediaDataSource)?,
        fos: OutputStream,
        onProgress: (Float) -> Unit,
    ): Long {
        val extractor = MediaExtractor()
        val dataSource = openMediaDataSource?.invoke()
        var codec: MediaCodec? = null
        var emitted = 0L
        try {
            if (dataSource != null) extractor.setDataSource(dataSource) else extractor.setDataSource(context, Uri.parse(uri), null)
            val audioTrack = (0 until extractor.trackCount).firstOrNull { i ->
                extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return 0L
            extractor.selectTrack(audioTrack)
            val format = extractor.getTrackFormat(audioTrack)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return 0L
            val srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8_000)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            extractor.seekTo(clip.sourceInUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }
            val info = MediaCodec.BufferInfo()
            val spanUs = (clip.sourceOutUs - clip.sourceInUs).coerceAtLeast(1L)
            val step = srcRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
            var readCursor = 0.0
            var inputDone = false
            var outputDone = false
            val outBytes = ByteArray(2)
            while (!outputDone) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sz = extractor.readSampleData(inBuf, 0)
                        val pt = extractor.sampleTime
                        if (sz < 0 || pt > clip.sourceOutUs) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sz, pt, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0 && info.presentationTimeUs >= clip.sourceInUs) {
                        val dup = outBuf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                        dup.position(info.offset)
                        dup.limit(info.offset + info.size)
                        val totalFrames = (info.size / 2) / channels
                        val mono = ShortArray(totalFrames)
                        for (f in 0 until totalFrames) {
                            var acc = 0
                            for (c in 0 until channels) acc += dup.short.toInt()
                            mono[f] = (acc / channels).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                        }
                        while (readCursor < totalFrames) {
                            val idx0 = readCursor.toInt()
                            val sample = mono[idx0].toInt()
                            outBytes[0] = (sample and 0xFF).toByte()
                            outBytes[1] = ((sample ushr 8) and 0xFF).toByte()
                            fos.write(outBytes)
                            emitted++
                            readCursor += step
                        }
                        readCursor -= totalFrames
                        onProgress(((info.presentationTimeUs - clip.sourceInUs).toFloat() / spanUs).coerceIn(0f, 1f))
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                }
            }
        } catch (_: Exception) {
            return emitted
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
            dataSource?.close()
        }
        return emitted
    }
}

/**
 * Writes PCM into the recognizer's pipe without ever blocking: when the pipe is full it waits a
 * few milliseconds and tries again, and gives up as soon as [stopped] says the recognizer is done.
 */
private class NonBlockingPipeOutput(
    private val fd: java.io.FileDescriptor,
    private val stopped: () -> Boolean,
) : java.io.OutputStream() {
    init {
        android.system.Os.fcntlInt(fd, android.system.OsConstants.F_SETFL, android.system.OsConstants.O_NONBLOCK)
    }

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        var offset = off
        var left = len
        while (left > 0) {
            if (stopped()) throw IOException("The recognizer stopped reading.")
            val written = try {
                android.system.Os.write(fd, b, offset, left)
            } catch (e: android.system.ErrnoException) {
                if (e.errno == android.system.OsConstants.EAGAIN) {
                    Thread.sleep(PIPE_RETRY_MS)
                    0
                } else {
                    throw IOException(e)
                }
            }
            offset += written
            left -= written
        }
    }
}

private const val PIPE_RETRY_MS = 5L
private const val PIPE_WRITE_BUFFER_BYTES = 32 * 1024
