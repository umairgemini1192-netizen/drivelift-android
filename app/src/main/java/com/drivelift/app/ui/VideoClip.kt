package com.drivelift.app.ui

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.SpeedChangingAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import java.io.File

/**
 * Clips (player brief stage 7, 20 December 2026): a part of a video on this phone saved as a new
 * video in Movies/DriveLift. The original is never changed, and nothing is sent or shared.
 *
 * - The part comes from the A-B loop, else Review's range, else the ten seconds before now, and
 *   both ends can be typed. B must be after A and inside the video.
 * - Media3 Transformer cuts it. Most of the clip is copied as it is; only the stretch before the
 *   first full frame is encoded again, so the clip starts exactly at the chosen start and never
 *   holds footage from before it. The saved clip's length is read back and any difference is said.
 * - The clip is made in the app's own cache and copied into Movies/DriveLift only when complete;
 *   a cancel, error or full storage leaves nothing behind.
 * - Only for a video on this phone and never for the vault.
 */
internal data class ClipRange(val startMs: Long, val endMs: Long) {
    val durationMs: Long get() = endMs - startMs
}

/** The part to offer first: A-B, else Review's range, else the ten seconds before [positionMs]. */
internal fun suggestedClip(aMs: Long?, bMs: Long?, review: LoopRange?, positionMs: Long, durationMs: Long): ClipRange? {
    abLoop(aMs, bMs)?.let { return validClip(it.startMs, it.endMs, durationMs) }
    review?.let { return validClip(it.startMs, it.endMs, durationMs) }
    val end = positionMs.coerceIn(0L, durationMs.coerceAtLeast(0L))
    return validClip((end - DEFAULT_CLIP_MS).coerceAtLeast(0L), end, durationMs)
}

internal const val DEFAULT_CLIP_MS = 10_000L

/** A clip of at least a tenth of a second inside a video of known length, or null. */
internal fun validClip(startMs: Long, endMs: Long, durationMs: Long): ClipRange? {
    if (durationMs <= 0L || startMs < 0L || endMs > durationMs || endMs - startMs < MIN_CLIP_MS) return null
    return ClipRange(startMs, endMs)
}

internal const val MIN_CLIP_MS = 100L

/** Typed ends ("1:05", "65", "0:12.5"), checked against the video. */
internal fun parseClip(startText: String, endText: String, durationMs: Long): ClipRange? {
    val start = parsePlaybackTime(startText) ?: return null
    val end = parsePlaybackTime(endText) ?: return null
    return validClip(start, end, durationMs)
}

/** Room for the clip in the cache and again in Movies: a share of the source, with margin. */
internal fun clipFits(freeBytes: Long, sourceBytes: Long, sourceDurationMs: Long, clip: ClipRange): Boolean {
    if (sourceBytes <= 0L || sourceDurationMs <= 0L) return freeBytes > CLIP_SPACE_MARGIN
    val share = clip.durationMs.toDouble() / sourceDurationMs
    val estimate = (sourceBytes * share * 1.5).toLong()
    return freeBytes > estimate * 2 + CLIP_SPACE_MARGIN
}

private const val CLIP_SPACE_MARGIN = 50L * 1024 * 1024

/** What to say about a saved clip whose read-back length differs from the chosen one. */
internal fun clipLengthNote(expectedMs: Long, actualMs: Long?): String? = when {
    actualMs == null -> "Its length could not be read back."
    kotlin.math.abs(actualMs - expectedMs) <= CLIP_LENGTH_TOLERANCE_MS -> null
    else -> "It is ${formatPreciseTime(actualMs)} long instead of ${formatPreciseTime(expectedMs)}."
}

internal const val CLIP_LENGTH_TOLERANCE_MS = 300L

internal sealed interface ClipResult {
    data class Saved(val name: String, val note: String?, val uri: Uri? = null, val sizeBytes: Long = 0L) : ClipResult
    data class Failed(val reason: String) : ClipResult
    data object Cancelled : ClipResult
}

/** Result of handing a rendered temp MP4 to a caller-supplied destination (such as the vault). */
sealed interface ClipPublishOutcome {
    data class Saved(val uri: Uri? = null, val sizeBytes: Long = 0L) : ClipPublishOutcome
    data class Failed(val reason: String) : ClipPublishOutcome
}

/**
 * Manages temporary render directories under [root] so unencrypted export files are always isolated
 * per job, swept when stale, and deleted immediately after publish, failure, or cancellation.
 */
internal class ClipTempStore(private val root: File) {
    private val lock = Any()
    private var activeDir: File? = null

    fun sweepStale(exclude: File? = null) = synchronized(lock) {
        val keep = exclude ?: activeDir
        root.listFiles()?.filter { it.isFile || (it.isDirectory && it != keep) }?.forEach { it.deleteRecursively() }
    }

    fun beginJob(): Pair<File, File> = synchronized(lock) {
        sweepStale(exclude = activeDir)
        val suffix = java.util.UUID.randomUUID().toString().replace("-", "").take(8)
        val dir = File(root, "job-${System.currentTimeMillis()}-$suffix").apply { mkdirs() }
        activeDir = dir
        dir to File(dir, "clip.mp4")
    }

    fun cleanupJob(dir: File) = synchronized(lock) {
        dir.deleteRecursively()
        if (activeDir == dir) activeDir = null
    }

    fun publishAndCleanup(
        dir: File,
        out: File,
        cancelled: java.util.concurrent.atomic.AtomicBoolean,
        publish: (File) -> ClipResult,
    ): ClipResult = try {
        if (cancelled.get()) ClipResult.Cancelled else publish(out)
    } finally {
        out.delete()
        cleanupJob(dir)
    }
}

/** Cuts one clip at a time; results come back on the main thread. */
@OptIn(UnstableApi::class)
internal class ClipExporter(private val context: Context) {
    private companion object {
        /** The frame size used when no video's size can be read (Full HD, wide). */
        const val FALLBACK_WIDTH = 1920
        const val FALLBACK_HEIGHT = 1080
    }

    private enum class ExportStage { RENDERING, PUBLISHING, COMMITTED, CANCELLED }

    private val main = Handler(Looper.getMainLooper())
    private var transformer: Transformer? = null
    private var temp: File? = null
    private var jobDir: File? = null
    private var tempStore: ClipTempStore? = null
    private var jobCancelled: java.util.concurrent.atomic.AtomicBoolean? = null
    private var jobStage: java.util.concurrent.atomic.AtomicReference<ExportStage>? = null
    private val publishing = java.util.concurrent.atomic.AtomicBoolean(false)

    val running: Boolean get() = transformer != null || publishing.get()

    fun start(source: Uri, range: ClipRange, name: String, onDone: (ClipResult) -> Unit) {
        startPieces(
            listOf(com.drivelift.app.feature.editor.ExportPiece(source.toString(), range.startMs * 1000L, range.endMs * 1000L)),
            name,
            onDone = onDone,
        )
    }

    /**
     * Renders [pieces] one after another into one new video (the editor's whole timeline or a
     * selection; a single piece is Save a clip). Each job works in its own folder in the cache, so
     * one export never removes another's files, and keeps its folder until it has been published
     * or has failed. Times are rounded to whole milliseconds here, where Media3 takes them.
     */
    fun startPieces(
        pieces: List<com.drivelift.app.feature.editor.ExportPiece>,
        name: String,
        layers: com.drivelift.app.feature.editor.ExportLayerPlan? = null,
        dataSourceFactory: androidx.media3.datasource.DataSource.Factory? = null,
        openMediaDataSource: (() -> android.media.MediaDataSource)? = null,
        tempRoot: File = File(context.cacheDir, "clips"),
        publishTo: ((out: File, name: String, isCancelled: () -> Boolean, beforeCommit: () -> Boolean) -> ClipPublishOutcome)? = null,
        exportOptions: com.drivelift.app.feature.editor.ExportOptions? = null,
        onDone: (ClipResult) -> Unit,
    ) {
        if (transformer != null || publishing.get() || pieces.isEmpty()) return
        val store = ClipTempStore(tempRoot)
        val (dir, out) = store.beginJob()
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val stage = java.util.concurrent.atomic.AtomicReference(ExportStage.RENDERING)
        tempStore = store
        jobDir = dir
        temp = out
        jobCancelled = cancelled
        jobStage = stage
        val expectedMs = pieces.sumOf { it.durationUs } / 1000L
        // A gap left by Lift has no video of its own: it is rendered as black with silence.
        fun item(
            piece: com.drivelift.app.feature.editor.ExportPiece,
            removeAudio: Boolean = false,
            mainEffects: androidx.media3.transformer.Effects? = null,
            directCrop: com.drivelift.app.feature.editor.ClipCrop? = null,
            pieceDissolve: androidx.media3.effect.TextureOverlay? = null,
        ): androidx.media3.transformer.EditedMediaItem {
            val audioProcessors = mutableListOf<androidx.media3.common.audio.AudioProcessor>()
            val videoEffects = mutableListOf<androidx.media3.common.Effect>()
            // Effect order matches preview: speed, then color, then crop/picture transform, then main-strip dissolve.
            if (piece.speedHundredths != 100) {
                val speed = piece.speedHundredths / 100f
                val speedProvider = object : SpeedProvider {
                    override fun getSpeed(timeUs: Long): Float = speed
                    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
                }
                if (!removeAudio) audioProcessors += SpeedChangingAudioProcessor(speedProvider)
                videoEffects += SpeedChangeEffect(speedProvider)
            }
            if (!piece.color.isNone) {
                val rgb = com.drivelift.app.feature.editor.EditorLookRender.openGlRgbMatrix(piece.color)
                videoEffects += androidx.media3.effect.RgbMatrix { _, _ -> rgb }
            }
            if (directCrop != null && !directCrop.isNone) {
                val ndc = com.drivelift.app.feature.editor.EditorCropMath.media3CropBounds(directCrop)
                videoEffects += androidx.media3.effect.Crop(ndc[0], ndc[1], ndc[2], ndc[3])
            }
            if (mainEffects != null) {
                videoEffects += mainEffects.videoEffects
            }
            if (pieceDissolve != null) {
                videoEffects += OverlayEffect(ImmutableList.of(pieceDissolve))
            }
            if (exportOptions != null && layers == null) {
                videoEffects += androidx.media3.effect.Presentation.createForShortSide(exportOptions.resolution.shortSidePx)
                videoEffects += androidx.media3.effect.FrameDropEffect.createDefaultFrameDropEffect(exportOptions.fps.toFloat())
            }
            return androidx.media3.transformer.EditedMediaItem.Builder(
                MediaItem.Builder()
                    .setUri(Uri.parse(piece.uri!!))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(piece.startUs / 1000L)
                            .setEndPositionMs((piece.endUs + 999L) / 1000L)
                            .build(),
                    )
                    .build(),
            ).setRemoveAudio(removeAudio)
                .apply {
                    if (audioProcessors.isNotEmpty() || videoEffects.isNotEmpty()) {
                        setEffects(androidx.media3.transformer.Effects(audioProcessors, videoEffects))
                    }
                }
                .build()
        }
        val items = pieces.filterNot { it.isGap }.map { item(it) }
        val hasGaps = pieces.any { it.isGap }
        val hasPieceLook = pieces.any { it.speedHundredths != 100 || !it.color.isNone }
        val t = Transformer.Builder(context)
            // Copies most of a single plain clip as it is; speed, color, titles, dissolves, layers,
            // or a custom data source (such as the vault) re-encode so the custom reader is used.
            .experimentalSetTrimOptimizationEnabled(
                pieces.size == 1 && layers == null && !hasPieceLook && dataSourceFactory == null && exportOptions == null,
            )
            .apply {
                if (dataSourceFactory != null) {
                    setAssetLoaderFactory(
                        androidx.media3.transformer.ExoPlayerAssetLoader.Factory(
                            context,
                            androidx.media3.transformer.DefaultDecoderFactory.Builder(context)
                                .setEnableDecoderFallback(true)
                                .build(),
                            androidx.media3.common.util.Clock.DEFAULT,
                            androidx.media3.exoplayer.source.DefaultMediaSourceFactory(dataSourceFactory),
                        ),
                    )
                }
            }
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    transformer = null
                    if (cancelled.get() || !stage.compareAndSet(ExportStage.RENDERING, ExportStage.PUBLISHING)) {
                        out.delete()
                        store.cleanupJob(dir)
                        if (jobDir == dir) {
                            jobDir = null
                            temp = null
                        }
                        main.post { onDone(ClipResult.Cancelled) }
                        return
                    }
                    publishing.set(true)
                    Thread {
                        val result = try {
                            val raw = store.publishAndCleanup(dir, out, cancelled) { file ->
                                publish(
                                    out = file,
                                    name = name,
                                    expectedMs = expectedMs,
                                    publishTo = publishTo,
                                    isCancelled = { cancelled.get() || stage.get() == ExportStage.CANCELLED },
                                    beforeCommit = { stage.compareAndSet(ExportStage.PUBLISHING, ExportStage.COMMITTED) },
                                )
                            }
                            if (raw !is ClipResult.Saved && (cancelled.get() || stage.get() == ExportStage.CANCELLED)) {
                                ClipResult.Cancelled
                            } else {
                                raw
                            }
                        } finally {
                            publishing.set(false)
                            if (jobDir == dir) {
                                jobDir = null
                                temp = null
                            }
                            if (jobStage === stage) jobStage = null
                        }
                        main.post { onDone(result) }
                    }.start()
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    transformer = null
                    out.delete()
                    store.cleanupJob(dir)
                    if (jobDir == dir) {
                        jobDir = null
                        temp = null
                    }
                    onDone(
                        if (cancelled.get()) ClipResult.Cancelled
                        else ClipResult.Failed(exportException.message ?: "the video could not be cut"),
                    )
                }
            })
            .build()
        transformer = t
        if (items.isEmpty() && layers?.hasOverlays != true) {
            transformer = null
            out.delete()
            store.cleanupJob(dir)
            if (jobDir == dir) {
                jobDir = null
                temp = null
            }
            onDone(ClipResult.Failed("there is no video in that part"))
            return
        }
        if (layers != null) {
            val firstMainClip = layers.project.mainTrack.clips.minByOrNull { it.startUs }
            val shapeSourceUri = firstMainClip?.let { layers.project.mediaById(it.mediaId)?.uri }
                ?: (layers.main + layers.layers.flatten()).firstOrNull { !it.isGap }?.uri
            val rawFrame = shapeSourceUri?.let { frameSizeOf(it, openMediaDataSource) }
                ?: androidx.media3.common.util.Size(FALLBACK_WIDTH, FALLBACK_HEIGHT)
            val (outW, outH) = com.drivelift.app.feature.editor.EditorCropMath.outputSize(
                rawFrame.width,
                rawFrame.height,
                layers.outputCrop,
                exportOptions?.resolution?.shortSidePx,
            )
            val frame = androidx.media3.common.util.Size(outW, outH)
            val emptyOverlayBitmap = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
            val dissolveCache = BoundedDissolveFrameCache(layers.project, frame, emptyOverlayBitmap, openMediaDataSource)
            val hasDissolves = layers.project.transitions.isNotEmpty()
            // Stage 4: picture layers over the main strip. Layers carry no sound; only the main
            // strip is heard (brief section 6). Main-strip dissolves run inside the main strip
            // BEFORE layer compositing so layers stay above the dissolve, matching the preview.
            @Suppress("DEPRECATION")
            fun sequenceOf(list: List<com.drivelift.app.feature.editor.ExportPiece>, isLayer: Boolean, mainEffects: Boolean) =
                androidx.media3.transformer.EditedMediaItemSequence.Builder().apply {
                    var timelineCursor = 0L
                    for (piece in list) {
                        val pieceStart = timelineCursor
                        timelineCursor += piece.durationUs
                        if (piece.isGap) {
                            addGap(piece.durationUs)
                        } else {
                            val dissolve = if (!isLayer && overlapsDissolve(layers.project, pieceStart, timelineCursor)) {
                                dissolveCache.overlay()
                            } else {
                                null
                            }
                            val pieceClip = piece.clipId?.let { layers.project.clip(it) }
                            val useDirectMainCrop = !isLayer &&
                                mainEffects &&
                                dissolve == null &&
                                pieceClip != null &&
                                com.drivelift.app.feature.editor.EditorCropMath.canUseDirectMedia3Crop(
                                    piece.crop,
                                    pieceClip.transform,
                                    pieceClip.hasKeyframes,
                                )
                            val useDirectLayerCrop = isLayer &&
                                !piece.crop.isNone &&
                                kotlin.math.abs(piece.crop.rotationDeg) < 0.01f
                            val directCrop = if (useDirectMainCrop || useDirectLayerCrop) piece.crop else null
                            addItem(
                                item(
                                    piece,
                                    removeAudio = isLayer,
                                    mainEffects = if (mainEffects && !useDirectMainCrop) mainPictureEffects(layers, frame) else null,
                                    directCrop = directCrop,
                                    pieceDissolve = dissolve,
                                ),
                            )
                        }
                    }
                    if (list.firstOrNull()?.isGap == true) {
                        experimentalSetForceVideoTrack(true)
                        if (!isLayer) experimentalSetForceAudioTrack(true)
                    }
                }.build()
            val withClips = layers.layers.withIndex().filter { (_, list) -> list.any { !it.isGap } }
            val compositionVideoEffects = mutableListOf<androidx.media3.common.Effect>(
                androidx.media3.effect.Presentation.createForWidthAndHeight(
                    frame.width,
                    frame.height,
                    androidx.media3.effect.Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP,
                ),
            )
            if (exportOptions != null) {
                compositionVideoEffects += androidx.media3.effect.FrameDropEffect.createDefaultFrameDropEffect(exportOptions.fps.toFloat())
            }
            // Bilingual titles sit above both the main strip and all picture layers.
            val titleOverlay = buildTitleOverlay(layers.project, frame, emptyOverlayBitmap)
            if (titleOverlay != null) {
                compositionVideoEffects += OverlayEffect(ImmutableList.of(titleOverlay))
            }
            val fixedFrame = androidx.media3.transformer.Effects(emptyList(), compositionVideoEffects)
            try {
                val mainEffectsOnItems = layers.mainHasPictureTransform || layers.hasOutputCrop
                if (withClips.isEmpty()) {
                    // Only the main strip has clips: attach picture transform effects only when needed.
                    t.start(
                        Composition.Builder(listOf(sequenceOf(layers.main, isLayer = false, mainEffects = mainEffectsOnItems)))
                            .apply {
                                if (titleOverlay != null || hasDissolves) {
                                    setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                                }
                            }
                            .setEffects(fixedFrame)
                            .build(),
                        out.absolutePath,
                    )
                } else {
                    // Layers top first, the main strip last. Every input runs the whole timeline
                    // (ExportLayerPlan pads each one), so the first input, which sets the output's
                    // timing, never ends early; a layer is hidden where it has no clip (Codex P1).
                    // When a main-strip dissolve coincides with main picture settings, apply the
                    // main strip's settings before its dissolve overlay so the compositor does not
                    // apply the current clip's transform to the other clip's frozen dissolve frame.
                    val sequences = withClips.map { sequenceOf(it.value, isLayer = true, mainEffects = false) } +
                        sequenceOf(layers.main, isLayer = false, mainEffects = mainEffectsOnItems)
                    val inputTracks = withClips.map { it.index } + layers.layers.size
                    val compositor = object : androidx.media3.common.VideoCompositorSettings {
                        override fun getOutputSize(inputSizes: List<androidx.media3.common.util.Size>): androidx.media3.common.util.Size = frame

                        override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): androidx.media3.effect.StaticOverlaySettings {
                            val track = inputTracks.getOrElse(inputId) { layers.layers.size }
                            if (mainEffectsOnItems && track == layers.layers.size) {
                                return overlayFor(com.drivelift.app.feature.editor.ClipTransform.NONE)
                            }
                            return overlayFor(layers.pictureAt(track, presentationTimeUs))
                        }
                    }
                    // The compositor takes standard range pictures only, so an HDR video is tone mapped
                    // first (Codex P2).
                    t.start(
                        Composition.Builder(sequences)
                            .setVideoCompositorSettings(compositor)
                            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                            .setEffects(fixedFrame)
                            .build(),
                        out.absolutePath,
                    )
                }
            } catch (e: RuntimeException) {
                // Codex P1: a composition Media3 refuses ends the export with its reason, never a crash.
                transformer = null
                out.delete()
                store.cleanupJob(dir)
                if (jobDir == dir) {
                    jobDir = null
                    temp = null
                }
                onDone(ClipResult.Failed(e.message ?: "the edit could not be rendered"))
            }
        } else {
            try {
                if (items.size == 1 && !hasGaps) {
                    t.start(items.single(), out.absolutePath)
                } else if (!hasGaps) {
                    @Suppress("DEPRECATION")
                    t.start(Composition.Builder(androidx.media3.transformer.EditedMediaItemSequence(items)).build(), out.absolutePath)
                } else {
                    @Suppress("DEPRECATION")
                    val sequence = androidx.media3.transformer.EditedMediaItemSequence.Builder().apply {
                        for (piece in pieces) {
                            if (piece.isGap) addGap(piece.durationUs) else addItem(item(piece))
                        }
                    }.build()
                    t.start(Composition.Builder(sequence).build(), out.absolutePath)
                }
            } catch (e: RuntimeException) {
                transformer = null
                out.delete()
                store.cleanupJob(dir)
                if (jobDir == dir) {
                    jobDir = null
                    temp = null
                }
                onDone(ClipResult.Failed(e.message ?: "the edit could not be rendered"))
            }
        }
    }

    /**
     * The main strip's picture settings as effects on its own frames, for an export with no
     * layers: a matrix for scale, turn and position (kept square on a wide frame) and a color
     * matrix that fades toward black for opacity. Frame times are timeline times.
     */
    private fun mainPictureEffects(
        plan: com.drivelift.app.feature.editor.ExportLayerPlan,
        frame: androidx.media3.common.util.Size,
    ): androidx.media3.transformer.Effects {
        val main = plan.layers.size
        val outAspect = if (frame.height > 0) frame.width.toFloat() / frame.height.toFloat() else 1f
        val matrix = object : androidx.media3.effect.MatrixTransformation {
            private var srcAspect = outAspect

            override fun configure(inputWidth: Int, inputHeight: Int): androidx.media3.common.util.Size {
                srcAspect = if (inputHeight > 0) inputWidth.toFloat() / inputHeight else outAspect
                return frame
            }

            override fun getMatrix(presentationTimeUs: Long): android.graphics.Matrix {
                val crop = plan.cropAt(main, presentationTimeUs)
                val t = com.drivelift.app.feature.editor.EditorLayers.coverFrame(
                    plan.pictureAt(main, presentationTimeUs),
                    crop,
                    outAspect,
                    srcAspect,
                )
                return android.graphics.Matrix().also { m ->
                    com.drivelift.app.feature.editor.EditorCropMath.applyExportMatrix(m, srcAspect, crop, outAspect, t)
                }
            }
        }
        val fade = androidx.media3.effect.RgbMatrix { presentationTimeUs, _ ->
            val o = plan.pictureAt(main, presentationTimeUs).opacity
            floatArrayOf(o, 0f, 0f, 0f, 0f, o, 0f, 0f, 0f, 0f, o, 0f, 0f, 0f, 0f, 1f)
        }
        return androidx.media3.transformer.Effects(emptyList(), listOf(matrix, fade))
    }

    /**
     * Picture settings for the compositor: scale about the centre, the centre moved by a fraction
     * of the frame (the compositor measures from -1 to 1, up positive), a clockwise turn and opacity.
     */
    private fun overlayFor(t: com.drivelift.app.feature.editor.ClipTransform): androidx.media3.effect.StaticOverlaySettings =
        androidx.media3.effect.StaticOverlaySettings.Builder()
            .setScale(t.scale, t.scale)
            .setOverlayFrameAnchor(0f, 0f)
            .setBackgroundFrameAnchor(2f * t.x, -2f * t.y)
            .setRotationDegrees(-t.rotationDeg)
            .setAlphaScale(t.opacity)
            .build()

    /** True when `[startUs, endUs)` overlaps any dissolve window on the main strip. */
    private fun overlapsDissolve(
        project: com.drivelift.app.feature.editor.EditorProject,
        startUs: Long,
        endUs: Long,
    ): Boolean = project.transitions.any { tr ->
        val left = project.clip(tr.leftClipId) ?: return@any false
        val trStart = left.endUs - tr.durationUs / 2
        val trEnd = trStart + tr.durationUs
        startUs < trEnd && endUs > trStart
    }

    /**
     * Bounded single-transition cache for dissolve boundary frames: lazily decodes only the
     * active transition pair and drops previous references as soon as export moves past it.
     */
    private inner class BoundedDissolveFrameCache(
        private val project: com.drivelift.app.feature.editor.EditorProject,
        private val frame: androidx.media3.common.util.Size,
        private val empty: android.graphics.Bitmap,
        private val openMediaDataSource: (() -> android.media.MediaDataSource)? = null,
    ) {
        private var currentTransition: com.drivelift.app.feature.editor.EditorTransition? = null
        private var currentLeft: android.graphics.Bitmap? = null
        private var currentRight: android.graphics.Bitmap? = null

        private fun ensureFrames(tr: com.drivelift.app.feature.editor.EditorTransition): Pair<android.graphics.Bitmap, android.graphics.Bitmap>? {
            if (currentTransition == tr) {
                val l = currentLeft
                val r = currentRight
                if (l != null && r != null) return l to r
            }
            val left = project.clip(tr.leftClipId) ?: return null
            val right = project.clip(tr.rightClipId) ?: return null
            val leftUri = project.mediaById(left.mediaId)?.uri ?: return null
            val rightUri = project.mediaById(right.mediaId)?.uri ?: return null
            val leftTransform = com.drivelift.app.feature.editor.EditorLayers.transformAt(
                left, (left.endUs - 1L).coerceAtLeast(left.startUs),
            )
            val rightTransform = com.drivelift.app.feature.editor.EditorLayers.transformAt(right, right.startUs)
            currentTransition = tr
            currentLeft = scaledFrameWithColor(
                leftUri,
                (left.sourceOutUs - 1L).coerceAtLeast(left.sourceInUs),
                frame.width,
                frame.height,
                left.color,
                leftTransform,
                left.crop,
                project.aspectOf(left.id),
                openMediaDataSource,
            )
            currentRight = scaledFrameWithColor(
                rightUri,
                right.sourceInUs,
                frame.width,
                frame.height,
                right.color,
                rightTransform,
                right.crop,
                project.aspectOf(right.id),
                openMediaDataSource,
            )
            return currentLeft!! to currentRight!!
        }

        private fun release() {
            currentTransition = null
            currentLeft = null
            currentRight = null
        }

        fun overlay(): androidx.media3.effect.TextureOverlay = object : BitmapOverlay() {
            private fun active(presentationTimeUs: Long): Pair<android.graphics.Bitmap, Float>? {
                // Media3 1.8's VideoGraphInput already offsets presentationTimeUs to sequence time.
                val hit = com.drivelift.app.feature.editor.EditorLooks.dissolveAt(project, presentationTimeUs)
                if (hit == null) {
                    if (currentTransition != null) release()
                    return null
                }
                val (leftFrame, rightFrame) = ensureFrames(hit.first) ?: return null
                val cutUs = project.clip(hit.first.leftClipId)?.endUs ?: return null
                val progress = hit.second.coerceIn(0f, 1f)
                return if (presentationTimeUs < cutUs) rightFrame to progress else leftFrame to (1f - progress)
            }

            override fun getBitmap(presentationTimeUs: Long): android.graphics.Bitmap =
                active(presentationTimeUs)?.first ?: empty

            override fun getOverlaySettings(presentationTimeUs: Long): androidx.media3.effect.StaticOverlaySettings =
                androidx.media3.effect.StaticOverlaySettings.Builder()
                    .setOverlayFrameAnchor(0f, 0f)
                    .setBackgroundFrameAnchor(0f, 0f)
                    .setAlphaScale(active(presentationTimeUs)?.second ?: 0f)
                    .build()
        }
    }

    /**
     * Bilingual title overlay using a single-entry cache (releasing prior bitmap references on
     * change) and the exact same shared theme colors (`GlassPalette`) as preview.
     */
    private fun buildTitleOverlay(
        project: com.drivelift.app.feature.editor.EditorProject,
        frame: androidx.media3.common.util.Size,
        empty: android.graphics.Bitmap,
    ): androidx.media3.effect.TextureOverlay? {
        if (project.titles.isEmpty()) return null
        var lastKey: List<String>? = null
        var lastBitmap: android.graphics.Bitmap? = null
        val textArgb = GlassPalette.HudGaugeTextPrimary.toArgb()
        val bgArgb = GlassPalette.OledBlack.copy(alpha = 0.72f).toArgb()
        return object : BitmapOverlay() {
            override fun getBitmap(presentationTimeUs: Long): android.graphics.Bitmap {
                val active = com.drivelift.app.feature.editor.EditorLooks.titlesAt(project, presentationTimeUs)
                if (active.isEmpty()) {
                    lastKey = null
                    lastBitmap = null
                    return empty
                }
                val key = active.map { it.id }
                if (key == lastKey && lastBitmap != null) return lastBitmap!!
                lastKey = key
                val next = com.drivelift.app.feature.editor.EditorLookRender.renderTitleBitmap(
                    active, frame.width, frame.height, textArgb, bgArgb,
                )
                lastBitmap = next
                return next
            }

            override fun getOverlaySettings(presentationTimeUs: Long): androidx.media3.effect.StaticOverlaySettings =
                androidx.media3.effect.StaticOverlaySettings.Builder()
                    .setOverlayFrameAnchor(0f, 0f)
                    .setBackgroundFrameAnchor(0f, 0f)
                    .setAlphaScale(if (com.drivelift.app.feature.editor.EditorLooks.titlesAt(project, presentationTimeUs).isEmpty()) 0f else 1f)
                    .build()
        }
    }

    /**
     * Decodes one frame at [atUs], fits it into [width]x[height], and applies [color] plus
     * boundary-time [transform] (scale, position, rotation, opacity) for dissolves.
     */
    private fun scaledFrameWithColor(
        uri: String,
        atUs: Long,
        width: Int,
        height: Int,
        color: com.drivelift.app.feature.editor.ClipColor,
        transform: com.drivelift.app.feature.editor.ClipTransform = com.drivelift.app.feature.editor.ClipTransform.NONE,
        crop: com.drivelift.app.feature.editor.ClipCrop = com.drivelift.app.feature.editor.ClipCrop.NONE,
        aspect: Float = 1f,
        openMediaDataSource: (() -> android.media.MediaDataSource)? = null,
    ): android.graphics.Bitmap {
        val out = android.graphics.Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
        val decodeCap = maxOf(width, height).coerceAtLeast(1)
        val raw = runCatching {
            val dataSource = openMediaDataSource?.invoke()
            try {
                android.media.MediaMetadataRetriever().use { r ->
                    if (dataSource != null) r.setDataSource(dataSource) else r.setDataSource(context, Uri.parse(uri))
                    r.getScaledFrameAtTime(atUs, android.media.MediaMetadataRetriever.OPTION_CLOSEST, decodeCap, decodeCap)
                }
            } finally {
                dataSource?.close()
            }
        }.getOrNull() ?: return out
        val coloredRaw = if (color.isNone) raw else com.drivelift.app.feature.editor.EditorLookRender.applyLinearColor(raw, color)
        val outAspect = if (height > 0) width.toFloat() / height.toFloat() else aspect
        val srcAspect = if (coloredRaw.height > 0) coloredRaw.width.toFloat() / coloredRaw.height.toFloat() else aspect
        val effective = com.drivelift.app.feature.editor.EditorLayers.coverFrame(transform, crop, outAspect, srcAspect)
        val placement = com.drivelift.app.feature.editor.EditorCropMath.previewPlacement(
            outWidthPx = width.toFloat(),
            outHeightPx = height.toFloat(),
            srcAspect = srcAspect,
            crop = crop,
            transform = effective,
        )
        val drawnW = if (srcAspect > outAspect) width.toFloat() else height.toFloat() * srcAspect
        val drawnH = drawnW / srcAspect
        val canvas = android.graphics.Canvas(out)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            alpha = (placement.alpha * 255f).toInt()
        }
        canvas.save()
        canvas.translate(width / 2f + placement.translationXPx, height / 2f + placement.translationYPx)
        canvas.rotate(placement.rotationDeg)
        canvas.scale(placement.scale, placement.scale)
        canvas.drawBitmap(coloredRaw, null, android.graphics.RectF(-drawnW / 2f, -drawnH / 2f, drawnW / 2f, drawnH / 2f), paint)
        canvas.restore()
        if (coloredRaw !== raw) coloredRaw.recycle()
        raw.recycle()
        return out
    }

    /** 0 to 100, or null while it is not known yet. */
    fun progress(): Int? {
        val t = transformer ?: return null
        val holder = ProgressHolder()
        return if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) holder.progress else null
    }

    /**
     * Cancels the active export if it has not yet committed to its destination.
     * Returns `true` when cancelled (or idle), or `false` when the vault commit already won.
     */
    fun cancel(): Boolean {
        val stage = jobStage
        if (stage != null) {
            while (true) {
                val cur = stage.get()
                if (cur == ExportStage.COMMITTED) return false
                if (cur == ExportStage.CANCELLED) break
                if (stage.compareAndSet(cur, ExportStage.CANCELLED)) break
            }
        }
        jobCancelled?.set(true)
        transformer?.cancel()
        transformer = null
        if (!publishing.get()) {
            temp?.delete()
            temp = null
            jobDir?.let { dir ->
                val store = tempStore
                if (store != null) store.cleanupJob(dir) else dir.deleteRecursively()
            }
            jobDir = null
            jobStage = null
        }
        return true
    }

    /** A video's picture size as shown (turned for a portrait recording), even numbers; null if unreadable. */
    private fun frameSizeOf(
        uri: String,
        openMediaDataSource: (() -> android.media.MediaDataSource)? = null,
    ): androidx.media3.common.util.Size? = runCatching {
        val dataSource = openMediaDataSource?.invoke()
        try {
            android.media.MediaMetadataRetriever().use { r ->
                if (dataSource != null) r.setDataSource(dataSource) else r.setDataSource(context, Uri.parse(uri))
                val w = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return@use null
                val h = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return@use null
                val turn = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val (shownW, shownH) = if (turn % 180 != 0) h to w else w to h
                if (shownW < 2 || shownH < 2) null else androidx.media3.common.util.Size(shownW and 1.inv(), shownH and 1.inv())
            }
        } finally {
            dataSource?.close()
        }
    }.getOrNull()

    private fun publish(
        out: File,
        name: String,
        expectedMs: Long,
        publishTo: ((out: File, name: String, isCancelled: () -> Boolean, beforeCommit: () -> Boolean) -> ClipPublishOutcome)? = null,
        isCancelled: () -> Boolean = { false },
        beforeCommit: () -> Boolean = { true },
    ): ClipResult {
        try {
            if (isCancelled()) return ClipResult.Cancelled
            if (!out.exists() || out.length() == 0L) return ClipResult.Failed("the clip came out empty")
            val actual = runCatching {
                android.media.MediaMetadataRetriever().use { r ->
                    r.setDataSource(out.absolutePath)
                    r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                }
            }.getOrNull()
            if (publishTo != null) {
                return when (val outcome = publishTo(out, name, isCancelled, beforeCommit)) {
                    is ClipPublishOutcome.Saved -> ClipResult.Saved(name, clipLengthNote(expectedMs, actual), outcome.uri, outcome.sizeBytes)
                    is ClipPublishOutcome.Failed ->
                        if (isCancelled()) ClipResult.Cancelled else ClipResult.Failed(outcome.reason)
                }
            }
            if (!beforeCommit()) return ClipResult.Cancelled
            val sizeBytes = out.length()
            val saved = com.drivelift.app.data.saveClipToMovies(context, out, name)
                ?: return ClipResult.Failed("it could not be saved; check that the phone has free space")
            return ClipResult.Saved(name, clipLengthNote(expectedMs, actual), saved, sizeBytes)
        } catch (e: Exception) {
            return if (isCancelled()) ClipResult.Cancelled else ClipResult.Failed(e.message ?: "the video could not be saved")
        } finally {
            out.delete()
        }
    }
}

/** Shows the source, the exact part, its length and where it goes; then the progress. */
@Composable
internal fun ClipDialog(
    sourceName: String,
    suggested: ClipRange?,
    durationMs: Long,
    progress: Int?,
    exporting: Boolean,
    onSave: (ClipRange) -> Unit,
    onCancel: () -> Unit,
) {
    var startText by remember { mutableStateOf(suggested?.let { formatPreciseTime(it.startMs) }.orEmpty()) }
    var endText by remember { mutableStateOf(suggested?.let { formatPreciseTime(it.endMs) }.orEmpty()) }
    val range = parseClip(startText, endText, durationMs)
    AlertDialog(
        onDismissRequest = { if (!exporting) onCancel() },
        title = { Text("Save a clip") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(com.drivelift.app.ui.Tokens.Small), modifier = Modifier.testTag("video-clip")) {
                Text(sourceName, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(com.drivelift.app.ui.Tokens.Small)) {
                    OutlinedTextField(
                        value = startText,
                        onValueChange = { startText = it },
                        label = { Text("Start") },
                        enabled = !exporting,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        modifier = Modifier.weight(1f).testTag("video-clip-start"),
                    )
                    OutlinedTextField(
                        value = endText,
                        onValueChange = { endText = it },
                        label = { Text("End") },
                        enabled = !exporting,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        modifier = Modifier.weight(1f).testTag("video-clip-end"),
                    )
                }
                Text(
                    range?.let { "${formatPreciseTime(it.durationMs)} long. Saved as a new video in Movies/$MOVIES_FOLDER_LABEL; the original stays as it is." }
                        ?: "The end has to be after the start, inside the video.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (range == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("video-clip-summary"),
                )
                if (exporting) {
                    val fraction = (progress?.div(100f) ?: 0f).coerceIn(0f, 1f)
                    LightFillCard(
                        fraction = fraction,
                        label = if (progress != null) "$progress%" else "...",
                        status = LightFillStatus.RUNNING,
                        compact = true,
                        active = true,
                        indeterminate = progress == null,
                        modifier = Modifier.testTag("video-clip-progress"),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { range?.let(onSave) },
                enabled = range != null && !exporting,
                modifier = Modifier.testTag("video-clip-save"),
            ) { Text("Save clip") }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("video-clip-cancel")) { Text(if (exporting) "Stop" else "Cancel") }
        },
    )
}

private const val MOVIES_FOLDER_LABEL = com.drivelift.app.data.CLIP_FOLDER
