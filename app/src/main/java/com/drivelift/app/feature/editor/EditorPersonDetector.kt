package com.drivelift.app.feature.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * On-device dual-model person detector (PR 8): combines ML Kit Pose Detection (any landmark)
 * with Selfie Segmentation (any human pixels, so lone hands or legs count) across 0, 90, 180,
 * and 270 degree rotations. Frames stay strictly in memory (recycled immediately) and nothing
 * leaves the phone or is saved about people in the video.
 */
object EditorPersonDetector {
    private const val MAX_FRAME_PX = 512
    private const val POSE_PERSON_LIKELIHOOD = 0.35f
    private const val MASK_STRONG_CONFIDENCE = 0.50f
    private const val MASK_BORDERLINE_CONFIDENCE = 0.25f
    private const val STRONG_PERSON_SHARE = 0.015f
    private const val BORDERLINE_PERSON_SHARE = 0.005f
    private val ROTATIONS_DEG = intArrayOf(0, 90, 180, 270)

    /**
     * Pure classifier combining pose landmark confidence and segmentation mask shares.
     * Any confident body part flags [FramePersonVerdict.PERSON]; borderline scores or errors
     * return [FramePersonVerdict.UNSURE_KEEP] so unsure frames are never cut.
     */
    fun classifyMaskAndPose(
        maxLandmarkLikelihood: Float,
        strongPersonPixelShare: Float,
        borderlinePixelShare: Float,
        hadError: Boolean,
    ): FramePersonVerdict = when {
        maxLandmarkLikelihood >= POSE_PERSON_LIKELIHOOD || strongPersonPixelShare >= STRONG_PERSON_SHARE ->
            FramePersonVerdict.PERSON
        hadError || borderlinePixelShare >= BORDERLINE_PERSON_SHARE ->
            FramePersonVerdict.UNSURE_KEEP
        else -> FramePersonVerdict.EMPTY
    }

    /**
     * Scans [project]'s main strip at ~2 fps strictly in memory, returning transient
     * [PersonSample] verdicts mapped to sequence timeline timestamps.
     */
    suspend fun analyzeMainTrack(
        context: Context,
        project: EditorProject,
        openMediaDataSource: (() -> MediaDataSource)? = null,
        sampleStepUs: Long = PersonFilterSettings.DEFAULT_SAMPLE_STEP_US,
        onProgress: (Float) -> Unit = {},
    ): List<PersonSample> = withContext(Dispatchers.IO) {
        val clips = project.mainTrack.clips.sortedBy { it.startUs }
        if (clips.isEmpty()) return@withContext emptyList()
        val poseDetector = PoseDetection.getClient(
            PoseDetectorOptions.Builder()
                .setDetectorMode(PoseDetectorOptions.SINGLE_IMAGE_MODE)
                .build(),
        )
        val segmenter = Segmentation.getClient(
            SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .enableRawSizeMask()
                .build(),
        )
        val samples = ArrayList<PersonSample>()
        try {
            val step = sampleStepUs.coerceAtLeast(100_000L)
            clips.forEachIndexed { clipIndex, clip ->
                coroutineContext.ensureActive()
                val media = project.mediaById(clip.mediaId) ?: return@forEachIndexed
                val dataSource = openMediaDataSource?.invoke()
                try {
                    MediaMetadataRetriever().use { retriever ->
                        if (dataSource != null) {
                            retriever.setDataSource(dataSource)
                        } else {
                            retriever.setDataSource(context, Uri.parse(media.uri))
                        }
                        val sourceTimes = ArrayList<Long>()
                        var srcUs = clip.sourceInUs
                        while (srcUs < clip.sourceOutUs) {
                            sourceTimes += srcUs
                            srcUs += step
                        }
                        if (sourceTimes.isEmpty()) sourceTimes += clip.sourceInUs
                        sourceTimes.forEachIndexed { i, atSourceUs ->
                            coroutineContext.ensureActive()
                            val baseBmp = runCatching {
                                retriever.getScaledFrameAtTime(
                                    atSourceUs,
                                    MediaMetadataRetriever.OPTION_CLOSEST,
                                    MAX_FRAME_PX,
                                    MAX_FRAME_PX,
                                )
                            }.getOrNull()
                            val verdict = if (baseBmp == null) {
                                FramePersonVerdict.UNSURE_KEEP
                            } else {
                                try {
                                    checkAllRotations(baseBmp, poseDetector, segmenter)
                                } finally {
                                    baseBmp.recycle()
                                }
                            }
                            samples += PersonSample(
                                timelineUs = clip.sequenceAt(atSourceUs.coerceIn(clip.sourceInUs, clip.sourceOutUs)),
                                verdict = verdict,
                            )
                            val done = (clipIndex + (i + 1).toFloat() / sourceTimes.size) / clips.size
                            onProgress(done.coerceIn(0f, 1f))
                        }
                    }
                } finally {
                    dataSource?.close()
                }
            }
        } finally {
            poseDetector.close()
            segmenter.close()
        }
        onProgress(1f)
        samples
    }

    private fun checkAllRotations(
        base: Bitmap,
        poseDetector: com.google.mlkit.vision.pose.PoseDetector,
        segmenter: com.google.mlkit.vision.segmentation.Segmenter,
    ): FramePersonVerdict {
        var sawUnsure = false
        for (deg in ROTATIONS_DEG) {
            val candidate = if (deg == 0) {
                base
            } else {
                val matrix = Matrix().apply { postRotate(deg.toFloat()) }
                runCatching { Bitmap.createBitmap(base, 0, 0, base.width, base.height, matrix, true) }.getOrNull()
            }
            if (candidate == null) {
                sawUnsure = true
                continue
            }
            try {
                val verdict = inspectBitmap(candidate, poseDetector, segmenter)
                if (verdict == FramePersonVerdict.PERSON) return FramePersonVerdict.PERSON
                if (verdict == FramePersonVerdict.UNSURE_KEEP) sawUnsure = true
            } finally {
                if (candidate !== base) candidate.recycle()
            }
        }
        return if (sawUnsure) FramePersonVerdict.UNSURE_KEEP else FramePersonVerdict.EMPTY
    }

    private fun inspectBitmap(
        bitmap: Bitmap,
        poseDetector: com.google.mlkit.vision.pose.PoseDetector,
        segmenter: com.google.mlkit.vision.segmentation.Segmenter,
    ): FramePersonVerdict {
        val image = InputImage.fromBitmap(bitmap, 0)
        var hadError = false
        val maxLikelihood = runCatching {
            val pose = Tasks.await(poseDetector.process(image))
            pose.allPoseLandmarks.maxOfOrNull { it.inFrameLikelihood } ?: 0f
        }.getOrElse {
            hadError = true
            0f
        }
        var strongShare = 0f
        var borderlineShare = 0f
        runCatching {
            val mask = Tasks.await(segmenter.process(image))
            val total = mask.width * mask.height
            if (total > 0) {
                val buf = mask.buffer.duplicate()
                buf.rewind()
                val floats = buf.order(ByteOrder.nativeOrder()).asFloatBuffer()
                val count = minOf(total, floats.remaining())
                if (count > 0) {
                    var strong = 0
                    var borderline = 0
                    for (i in 0 until count) {
                        val conf = floats.get(i)
                        if (conf >= MASK_STRONG_CONFIDENCE) {
                            strong++
                            borderline++
                        } else if (conf >= MASK_BORDERLINE_CONFIDENCE) {
                            borderline++
                        }
                    }
                    strongShare = strong.toFloat() / count.toFloat()
                    borderlineShare = borderline.toFloat() / count.toFloat()
                }
            }
        }.onFailure {
            hadError = true
        }
        return classifyMaskAndPose(maxLikelihood, strongShare, borderlineShare, hadError)
    }
}
