package com.drivelift.app.feature.editor

import android.content.Context
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Normalized face centre sampled at [sourceUs] inside a source video (`0f..1f`), or null if none. */
data class FaceCenterSample(
    val sourceUs: Long,
    val centerXNorm: Float?,
    val centerYNorm: Float?,
)

/**
 * On-device Auto Reframe (9:16) using bundled ML Kit Face Detection (`16.1.7`, zero network):
 * samples frames strictly in memory, follows the largest detected face smoothly, and saves the
 * resulting keyframes as one atomic Undo-able edit.
 */
object EditorAutoReframe {
    const val TARGET_ASPECT = 9f / 16f
    const val SAMPLE_STEP_US = 500_000L
    const val SMOOTH_ALPHA = 0.35f
    private const val MAX_FRAME_PX = 512
    private const val DEDUP_DELTA = 0.005f

    /**
     * Converts face-centre samples into smoothed 9:16 pan/scale [TransformKey] entries in source
     * time. Returns an empty list if the source is already vertical (`<= 9:16`).
     */
    fun computeReframeKeyframes(
        samples: List<FaceCenterSample>,
        sourceWidth: Int,
        sourceHeight: Int,
    ): List<TransformKey> {
        if (samples.isEmpty() || sourceWidth <= 0 || sourceHeight <= 0) return emptyList()
        val srcAspect = sourceWidth.toFloat() / sourceHeight.toFloat()
        if (srcAspect <= TARGET_ASPECT + 0.01f) return emptyList()
        val fillScale = (srcAspect / TARGET_ASPECT).coerceIn(1f, ClipTransform.MAX_SCALE)
        val maxPan = minOf(ClipTransform.MAX_MOVE, (fillScale - 1f) / 2f).coerceAtLeast(0f)

        val sorted = samples.sortedBy { it.sourceUs }
        var lastTargetX = 0f
        var smoothedX = 0f
        val all = ArrayList<TransformKey>(sorted.size)
        for ((index, sample) in sorted.withIndex()) {
            val rawTarget = sample.centerXNorm?.let { cx ->
                ((0.5f - cx.coerceIn(0f, 1f)) * fillScale).coerceIn(-maxPan, maxPan)
            } ?: lastTargetX
            lastTargetX = rawTarget
            smoothedX = if (index == 0) rawTarget else smoothedX + SMOOTH_ALPHA * (rawTarget - smoothedX)
            all += TransformKey(
                sourceUs = sample.sourceUs,
                transform = ClipTransform(scale = fillScale, x = smoothedX, y = 0f, rotationDeg = 0f, opacity = 1f),
            )
        }
        if (all.size <= 2) return all
        val compact = ArrayList<TransformKey>()
        compact += all.first()
        for (i in 1 until all.lastIndex) {
            if (abs(all[i].transform.x - compact.last().transform.x) >= DEDUP_DELTA) {
                compact += all[i]
            }
        }
        compact += all.last()
        return compact
    }

    /** Applies [keyframes] to [clipId] as one atomic Undo-able [EditOutcome.Applied]. */
    fun applyReframe(
        project: EditorProject,
        clipId: String,
        keyframes: List<TransformKey>,
    ): EditOutcome {
        val clip = project.clip(clipId) ?: return EditOutcome.Refused("Select a clip first.")
        val track = project.trackOf(clipId) ?: return EditOutcome.Refused("That track is gone.")
        if (track.locked) return EditOutcome.Refused("Track ${track.id} is locked. Unlock it to change it.")
        if (keyframes.isEmpty()) return EditOutcome.Refused("This clip is already vertical (9:16) or narrower.")
        val updated = clip.copy(
            transform = keyframes.first().transform,
            keyframes = keyframes.sortedBy { it.sourceUs },
        )
        val next = project.withTrack(track.copy(clips = track.clips.map { if (it.id == clipId) updated else it }))
        return EditOutcome.Applied(next, "Auto reframe")
    }

    /**
     * Samples [clip] at ~2 fps strictly in memory, returning `(displayWidth to displayHeight)`
     * and the detected face centres. Bitmaps are recycled immediately and never saved or uploaded.
     */
    suspend fun detectFacesForClip(
        context: Context,
        uri: String,
        clip: EditorClip,
        openMediaDataSource: (() -> MediaDataSource)? = null,
        sampleStepUs: Long = SAMPLE_STEP_US,
        onProgress: (Float) -> Unit = {},
    ): Pair<Pair<Int, Int>, List<FaceCenterSample>> = withContext(Dispatchers.IO) {
        val detector = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .build(),
        )
        val dataSource = openMediaDataSource?.invoke()
        val samples = ArrayList<FaceCenterSample>()
        var dims = 1920 to 1080
        try {
            MediaMetadataRetriever().use { retriever ->
                if (dataSource != null) retriever.setDataSource(dataSource) else retriever.setDataSource(context, Uri.parse(uri))
                val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1920
                val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1080
                val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                dims = if (rot % 180 != 0) h to w else w to h

                val step = sampleStepUs.coerceAtLeast(100_000L)
                val times = ArrayList<Long>()
                var t = clip.sourceInUs
                while (t < clip.sourceOutUs) {
                    times += t
                    t += step
                }
                if (times.isEmpty()) times += clip.sourceInUs
                times.forEachIndexed { i, sourceUs ->
                    coroutineContext.ensureActive()
                    val bmp = runCatching {
                        retriever.getScaledFrameAtTime(sourceUs, MediaMetadataRetriever.OPTION_CLOSEST, MAX_FRAME_PX, MAX_FRAME_PX)
                    }.getOrNull()
                    if (bmp != null) {
                        try {
                            val image = InputImage.fromBitmap(bmp, 0)
                            val faces = runCatching { Tasks.await(detector.process(image)) }.getOrDefault(emptyList())
                            val mainFace = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                            if (mainFace != null && bmp.width > 0 && bmp.height > 0) {
                                val box = mainFace.boundingBox
                                samples += FaceCenterSample(
                                    sourceUs = sourceUs,
                                    centerXNorm = (box.exactCenterX() / bmp.width.toFloat()).coerceIn(0f, 1f),
                                    centerYNorm = (box.exactCenterY() / bmp.height.toFloat()).coerceIn(0f, 1f),
                                )
                            } else {
                                samples += FaceCenterSample(sourceUs, null, null)
                            }
                        } finally {
                            bmp.recycle()
                        }
                    }
                    onProgress(((i + 1).toFloat() / times.size).coerceIn(0f, 1f))
                }
            }
        } finally {
            detector.close()
            dataSource?.close()
        }
        dims to samples
    }
}
