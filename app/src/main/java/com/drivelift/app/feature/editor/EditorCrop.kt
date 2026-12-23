package com.drivelift.app.feature.editor

import android.graphics.Matrix
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure geometry for the video editor's output shape, crop, preview placement, and export matrix.
 *
 * Preview (`EditorMonitor`), dissolve rendering (`VideoClip.scaledFrameWithColor`), cover-frame
 * clamping (`EditorLayers`), and Media3 export (`VideoClip.mainPictureEffects`) all read this
 * object so a crop, scale, move, or rotation produces the exact same frame everywhere.
 */
object EditorCropMath {

    private const val MIN_ASPECT = 0.05f
    private const val MIN_CROP_FRACTION = 0.1f

    fun safeAspect(aspect: Float, fallback: Float = 16f / 9f): Float =
        aspect.takeIf { it.isFinite() && it > MIN_ASPECT }
            ?: fallback.takeIf { it.isFinite() && it > MIN_ASPECT }
            ?: (16f / 9f)

    /** Width/height fraction of [crop], clamped safely inside `[0.1..1]`. */
    fun cropSpan(crop: ClipCrop): Pair<Float, Float> {
        if (crop.isNone) return 1f to 1f
        val w = (crop.right - crop.left).coerceIn(MIN_CROP_FRACTION, 1f)
        val h = (crop.bottom - crop.top).coerceIn(MIN_CROP_FRACTION, 1f)
        return w to h
    }

    /** Offset of [crop]'s center from the source frame center `(-0.5..0.5)`. */
    fun cropCenterOffset(crop: ClipCrop): Pair<Float, Float> {
        if (crop.isNone) return 0f to 0f
        return ((crop.left + crop.right) / 2f - 0.5f) to ((crop.top + crop.bottom) / 2f - 0.5f)
    }

    /** The first main-track clip's crop sets the project's output shape. */
    fun outputCrop(project: EditorProject): ClipCrop =
        project.mainTrack.clips.minByOrNull { it.startUs }?.crop ?: ClipCrop.NONE

    /** Output display aspect ratio (`width / height`) after applying [crop] to [sourceAspect]. */
    fun outputAspect(sourceAspect: Float, crop: ClipCrop): Float {
        val src = safeAspect(sourceAspect)
        if (crop.isNone) return src
        val (cw, ch) = cropSpan(crop)
        return (src * cw / ch).coerceIn(MIN_ASPECT, 20f)
    }

    /** Output display aspect ratio for [project], falling back to [fallbackSourceAspect] when unknown. */
    fun projectOutputAspect(project: EditorProject, fallbackSourceAspect: Float): Float {
        val first = project.mainTrack.clips.minByOrNull { it.startUs }
        val src = first?.let { project.mediaById(it.mediaId)?.aspect }
            ?.takeIf { it.isFinite() && it > MIN_ASPECT }
            ?: safeAspect(fallbackSourceAspect)
        return outputAspect(src, first?.crop ?: ClipCrop.NONE)
    }

    /** Even pixel dimensions of [crop] applied to `(sourceWidth, sourceHeight)`. */
    fun croppedSourceSize(sourceWidth: Int, sourceHeight: Int, crop: ClipCrop): Pair<Int, Int> {
        val srcW = sourceWidth.coerceAtLeast(2)
        val srcH = sourceHeight.coerceAtLeast(2)
        if (crop.isNone) return (srcW and 1.inv()).coerceAtLeast(2) to (srcH and 1.inv()).coerceAtLeast(2)
        val (cw, ch) = cropSpan(crop)
        val w = (srcW * cw).roundToInt().coerceAtLeast(2) and 1.inv()
        val h = (srcH * ch).roundToInt().coerceAtLeast(2) and 1.inv()
        return w.coerceAtLeast(2) to h.coerceAtLeast(2)
    }

    /**
     * Output pixel size for `(sourceWidth, sourceHeight)` with [crop] applied, optionally scaled
     * by its short side to at most [targetShortSidePx] (never upscaling). Always even dimensions.
     */
    fun outputSize(
        sourceWidth: Int,
        sourceHeight: Int,
        crop: ClipCrop,
        targetShortSidePx: Int?,
    ): Pair<Int, Int> {
        val (rawW, rawH) = croppedSourceSize(sourceWidth, sourceHeight, crop)
        return if (targetShortSidePx != null) {
            EditorExportSpec.scaledOutputSize(rawW, rawH, targetShortSidePx)
        } else {
            rawW to rawH
        }
    }

    /**
     * True when Media3's axis-aligned `Crop` effect can render [crop] directly with zero zoom
     * matrix (no straightening angle, no transform, and no keyframes).
     */
    fun canUseDirectMedia3Crop(crop: ClipCrop, transform: ClipTransform, hasKeyframes: Boolean): Boolean =
        !crop.isNone && abs(crop.rotationDeg) < 0.01f && transform.isNone && !hasKeyframes

    /** Returns `[left, right, bottom, top]` in Media3 NDC space (`[-1, 1]`, +Y up). */
    fun media3CropBounds(crop: ClipCrop): FloatArray {
        val l = (-1f + 2f * crop.left).coerceIn(-1f, 0.99f)
        val r = (-1f + 2f * crop.right).coerceIn(l + 0.01f, 1f)
        val b = (1f - 2f * crop.bottom).coerceIn(-1f, 0.99f)
        val t = (1f - 2f * crop.top).coerceIn(b + 0.01f, 1f)
        return floatArrayOf(l, r, b, t)
    }

    /**
     * Scale factors `(fitScaleX, fitScaleY)` mapping a full source frame `(srcAspect)` normalized
     * to `1 x 1` so that its [crop] region covers the output frame `(outAspect)` centered, with
     * zero extra zoom when `cropAspect == outAspect`.
     */
    fun fitScale(srcAspect: Float, crop: ClipCrop, outAspect: Float): Pair<Float, Float> {
        val src = safeAspect(srcAspect)
        val out = safeAspect(outAspect)
        val (cw, ch) = cropSpan(crop)
        val cropAspect = src * cw / ch
        return if (cropAspect >= out) {
            // Height fills output exactly; width matches or overflows evenly.
            ((src / out) / ch) to (1f / ch)
        } else {
            // Width fills output exactly; height matches or overflows evenly.
            (1f / cw) to ((out / src) / cw)
        }
    }

    /**
     * How much larger than the output frame the cropped region is along `(width, height)` when
     * covering `outAspect` (`>= 1f` on both axes; `1f` on the tight axis).
     */
    fun cropFillFactors(srcAspect: Float, crop: ClipCrop, outAspect: Float): Pair<Float, Float> {
        val (cw, ch) = cropSpan(crop)
        val (fitX, fitY) = fitScale(srcAspect, crop, outAspect)
        return (cw * fitX).coerceAtLeast(1f) to (ch * fitY).coerceAtLeast(1f)
    }

    /** Compose `graphicsLayer` placement values for drawing a source view inside an output box. */
    data class CropPlacement(
        val scale: Float,
        val translationXPx: Float,
        val translationYPx: Float,
        val rotationDeg: Float,
        val alpha: Float,
        val targetFullWPx: Float,
        val targetFullHPx: Float,
    )

    /**
     * Computes `graphicsLayer` parameters for a source rectangle fitted unscaled inside
     * `(outWidthPx, outHeightPx)` so it matches the export matrix pixel-for-pixel.
     */
    fun previewPlacement(
        outWidthPx: Float,
        outHeightPx: Float,
        srcAspect: Float,
        crop: ClipCrop,
        transform: ClipTransform,
    ): CropPlacement {
        val outW = outWidthPx.coerceAtLeast(1f)
        val outH = outHeightPx.coerceAtLeast(1f)
        val src = safeAspect(srcAspect)
        val outAspect = outW / outH
        val (fitX, fitY) = fitScale(src, crop, outAspect)
        val (cx, cy) = cropCenterOffset(crop)

        val drawnW = if (src > outAspect) outW else outH * src
        val targetFullW = outW * fitX
        val targetFullH = outH * fitY
        val baseScale = targetFullW / drawnW.coerceAtLeast(1f)

        val totalRotDeg = transform.rotationDeg + crop.rotationDeg
        val rad = Math.toRadians(totalRotDeg.toDouble())
        val cosT = cos(rad).toFloat()
        val sinT = sin(rad).toFloat()

        // Crop center shift in output pixels, rotated clockwise then scaled by user zoom.
        val dx = -cx * targetFullW
        val dy = -cy * targetFullH
        val rx = dx * cosT - dy * sinT
        val ry = dx * sinT + dy * cosT

        return CropPlacement(
            scale = baseScale * transform.scale,
            translationXPx = transform.x * outW + rx * transform.scale,
            translationYPx = transform.y * outH + ry * transform.scale,
            rotationDeg = totalRotDeg,
            alpha = transform.opacity.coerceIn(0f, 1f),
            targetFullWPx = targetFullW,
            targetFullHPx = targetFullH,
        )
    }

    /** Maps source normalized offset `(srcU, srcV)` in `[-0.5, 0.5]` (+Y down) to preview output px. */
    fun mapSourceToPreviewPx(
        srcU: Float,
        srcV: Float,
        srcAspect: Float,
        outWidthPx: Float,
        outHeightPx: Float,
        placement: CropPlacement,
    ): Pair<Float, Float> {
        val outW = outWidthPx.coerceAtLeast(1f)
        val outH = outHeightPx.coerceAtLeast(1f)
        val src = safeAspect(srcAspect)
        val outAspect = outW / outH
        val drawnW = if (src > outAspect) outW else outH * src
        val drawnH = drawnW / src

        val localX = srcU * drawnW * placement.scale
        val localY = srcV * drawnH * placement.scale
        val rad = Math.toRadians(placement.rotationDeg.toDouble())
        val cosT = cos(rad).toFloat()
        val sinT = sin(rad).toFloat()
        val rotX = localX * cosT - localY * sinT
        val rotY = localX * sinT + localY * cosT
        return (outW / 2f + placement.translationXPx + rotX) to (outH / 2f + placement.translationYPx + rotY)
    }

    /** Maps source normalized offset `(srcU, srcV)` in `[-0.5, 0.5]` (+Y down) to export NDC (`[-1, 1]`, +Y up). */
    fun mapSourceToOutputNdc(
        srcU: Float,
        srcV: Float,
        srcAspect: Float,
        crop: ClipCrop,
        outAspect: Float,
        transform: ClipTransform,
    ): Pair<Float, Float> {
        val out = safeAspect(outAspect)
        val (fitX, fitY) = fitScale(srcAspect, crop, out)
        val (cx, cy) = cropCenterOffset(crop)

        // NDC coordinates before transform (+Y up).
        var x = (srcU - cx) * 2f * fitX
        var y = -(srcV - cy) * 2f * fitY

        // Rotate clockwise in physical square space (negative angle because NDC +Y is up).
        val rad = Math.toRadians(-(transform.rotationDeg + crop.rotationDeg).toDouble())
        val cosT = cos(rad).toFloat()
        val sinT = sin(rad).toFloat()
        val px = x * out
        val py = y
        val rx = px * cosT - py * sinT
        val ry = px * sinT + py * cosT
        x = (rx / out) * transform.scale + 2f * transform.x
        y = ry * transform.scale - 2f * transform.y
        return x to y
    }

    /** Writes the exact export transformation matching [mapSourceToOutputNdc] into [matrix]. */
    fun applyExportMatrix(
        matrix: Matrix,
        srcAspect: Float,
        crop: ClipCrop,
        outAspect: Float,
        transform: ClipTransform,
    ) {
        val out = safeAspect(outAspect)
        val (fitX, fitY) = fitScale(srcAspect, crop, out)
        val (cx, cy) = cropCenterOffset(crop)
        matrix.reset()
        matrix.postTranslate(-2f * cx, 2f * cy)
        matrix.postScale(fitX, fitY)
        matrix.postScale(out, 1f)
        matrix.postRotate(-(transform.rotationDeg + crop.rotationDeg))
        matrix.postScale(1f / out, 1f)
        matrix.postScale(transform.scale, transform.scale)
        matrix.postTranslate(2f * transform.x, -2f * transform.y)
    }
}

/** Interactive handles on the Crop screen overlay box. */
enum class CropDragHandle {
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    TOP,
    BOTTOM,
    LEFT,
    RIGHT,
    MOVE,
}

/** Fitted video rectangle dimensions inside the Crop screen container (in pixels). */
data class CropRect(val width: Float, val height: Float)

/** Pure hit-testing and clamped drag math for the interactive Crop screen overlay. */
object EditorCropDrag {

    private const val MIN_SIZE = 0.1f

    /** Largest rectangle of [sourceAspect] that fits inside `(containerW, containerH)`. */
    fun fittedVideoRect(containerW: Float, containerH: Float, sourceAspect: Float): CropRect {
        val cw = containerW.coerceAtLeast(1f)
        val ch = containerH.coerceAtLeast(1f)
        val src = EditorCropMath.safeAspect(sourceAspect)
        return if (cw / ch > src) {
            val h = ch
            CropRect(width = h * src, height = h)
        } else {
            val w = cw
            CropRect(width = w, height = w / src)
        }
    }

    /** Returns which handle (or [CropDragHandle.MOVE] inside the box) matches `(px, py)`. */
    fun hitTest(
        px: Float,
        py: Float,
        rectW: Float,
        rectH: Float,
        crop: ClipCrop,
        touchRadiusPx: Float,
    ): CropDragHandle? {
        val l = crop.left * rectW
        val t = crop.top * rectH
        val r = crop.right * rectW
        val b = crop.bottom * rectH
        val midX = (l + r) / 2f
        val midY = (t + b) / 2f
        val rad = touchRadiusPx.coerceAtLeast(24f)

        val corners = listOf(
            CropDragHandle.TOP_LEFT to hypot(px - l, py - t),
            CropDragHandle.TOP_RIGHT to hypot(px - r, py - t),
            CropDragHandle.BOTTOM_LEFT to hypot(px - l, py - b),
            CropDragHandle.BOTTOM_RIGHT to hypot(px - r, py - b),
        )
        corners.minByOrNull { it.second }?.takeIf { it.second <= rad }?.let { return it.first }

        val edges = listOf(
            CropDragHandle.TOP to hypot(px - midX, py - t),
            CropDragHandle.BOTTOM to hypot(px - midX, py - b),
            CropDragHandle.LEFT to hypot(px - l, py - midY),
            CropDragHandle.RIGHT to hypot(px - r, py - midY),
        )
        edges.minByOrNull { it.second }?.takeIf { it.second <= rad }?.let { return it.first }

        // Edge strips between corners.
        if (abs(py - t) <= rad * 0.65f && px in l..r) return CropDragHandle.TOP
        if (abs(py - b) <= rad * 0.65f && px in l..r) return CropDragHandle.BOTTOM
        if (abs(px - l) <= rad * 0.65f && py in t..b) return CropDragHandle.LEFT
        if (abs(px - r) <= rad * 0.65f && py in t..b) return CropDragHandle.RIGHT

        return if (px in l..r && py in t..b) CropDragHandle.MOVE else null
    }

    /**
     * Applies a normalized drag delta `(dxNorm, dyNorm)` from [crop] using [handle].
     * Always clamps inside `[0..1] x [0..1]`. Fixed aspect presets preserve exact aspect ratio;
     * [CropAspect.CUSTOM] resizes freely.
     */
    fun drag(
        crop: ClipCrop,
        handle: CropDragHandle,
        dxNorm: Float,
        dyNorm: Float,
        sourceAspect: Float,
    ): ClipCrop {
        val src = EditorCropMath.safeAspect(sourceAspect)
        if (handle == CropDragHandle.MOVE) {
            val w = (crop.right - crop.left).coerceIn(MIN_SIZE, 1f)
            val h = (crop.bottom - crop.top).coerceIn(MIN_SIZE, 1f)
            val l = (crop.left + dxNorm).coerceIn(0f, 1f - w)
            val t = (crop.top + dyNorm).coerceIn(0f, 1f - h)
            return crop.copy(left = l, top = t, right = l + w, bottom = t + h)
        }

        val lockedRatio = crop.aspect.ratio
        if (lockedRatio == null) {
            var l = crop.left
            var t = crop.top
            var r = crop.right
            var b = crop.bottom
            when (handle) {
                CropDragHandle.LEFT, CropDragHandle.TOP_LEFT, CropDragHandle.BOTTOM_LEFT ->
                    l = (l + dxNorm).coerceIn(0f, r - MIN_SIZE)
                CropDragHandle.RIGHT, CropDragHandle.TOP_RIGHT, CropDragHandle.BOTTOM_RIGHT ->
                    r = (r + dxNorm).coerceIn(l + MIN_SIZE, 1f)
                else -> {}
            }
            when (handle) {
                CropDragHandle.TOP, CropDragHandle.TOP_LEFT, CropDragHandle.TOP_RIGHT ->
                    t = (t + dyNorm).coerceIn(0f, b - MIN_SIZE)
                CropDragHandle.BOTTOM, CropDragHandle.BOTTOM_LEFT, CropDragHandle.BOTTOM_RIGHT ->
                    b = (b + dyNorm).coerceIn(t + MIN_SIZE, 1f)
                else -> {}
            }
            return crop.copy(left = l, top = t, right = r, bottom = b)
        }

        // Fixed aspect: (w * src) / h == lockedRatio => w = h * (lockedRatio / src).
        val k = lockedRatio / src
        val minW = maxOf(MIN_SIZE, MIN_SIZE * k)
        val minH = minW / k

        fun fitBox(anchorLeft: Float?, anchorRight: Float?, anchorTop: Float?, anchorBottom: Float?, wantW: Float, wantH: Float): ClipCrop {
            val maxW = when {
                anchorLeft != null -> 1f - anchorLeft
                anchorRight != null -> anchorRight
                else -> minOf(crop.left + crop.right, 2f - crop.left - crop.right)
            }.coerceAtLeast(MIN_SIZE)
            val maxH = when {
                anchorTop != null -> 1f - anchorTop
                anchorBottom != null -> anchorBottom
                else -> minOf(crop.top + crop.bottom, 2f - crop.top - crop.bottom)
            }.coerceAtLeast(MIN_SIZE)
            val clampedH = minOf(wantH, maxH, maxW / k).coerceAtLeast(minOf(minH, maxH, maxW / k))
            val clampedW = clampedH * k
            val l = when {
                anchorLeft != null -> anchorLeft
                anchorRight != null -> anchorRight - clampedW
                else -> ((crop.left + crop.right) / 2f - clampedW / 2f).coerceIn(0f, 1f - clampedW)
            }
            val t = when {
                anchorTop != null -> anchorTop
                anchorBottom != null -> anchorBottom - clampedH
                else -> ((crop.top + crop.bottom) / 2f - clampedH / 2f).coerceIn(0f, 1f - clampedH)
            }
            return crop.copy(
                left = l.coerceIn(0f, 1f - clampedW),
                top = t.coerceIn(0f, 1f - clampedH),
                right = (l + clampedW).coerceIn(clampedW, 1f),
                bottom = (t + clampedH).coerceIn(clampedH, 1f),
            )
        }

        val curW = (crop.right - crop.left).coerceAtLeast(MIN_SIZE)
        val curH = (crop.bottom - crop.top).coerceAtLeast(MIN_SIZE)
        return when (handle) {
            CropDragHandle.BOTTOM_RIGHT -> {
                val h = if (abs(dxNorm / k) > abs(dyNorm)) (curW + dxNorm) / k else curH + dyNorm
                fitBox(crop.left, null, crop.top, null, h * k, h)
            }
            CropDragHandle.BOTTOM_LEFT -> {
                val h = if (abs(dxNorm / k) > abs(dyNorm)) (curW - dxNorm) / k else curH + dyNorm
                fitBox(null, crop.right, crop.top, null, h * k, h)
            }
            CropDragHandle.TOP_RIGHT -> {
                val h = if (abs(dxNorm / k) > abs(dyNorm)) (curW + dxNorm) / k else curH - dyNorm
                fitBox(crop.left, null, null, crop.bottom, h * k, h)
            }
            CropDragHandle.TOP_LEFT -> {
                val h = if (abs(dxNorm / k) > abs(dyNorm)) (curW - dxNorm) / k else curH - dyNorm
                fitBox(null, crop.right, null, crop.bottom, h * k, h)
            }
            CropDragHandle.RIGHT -> {
                val w = curW + dxNorm
                fitBox(crop.left, null, null, null, w, w / k)
            }
            CropDragHandle.LEFT -> {
                val w = curW - dxNorm
                fitBox(null, crop.right, null, null, w, w / k)
            }
            CropDragHandle.BOTTOM -> {
                val h = curH + dyNorm
                fitBox(null, null, crop.top, null, h * k, h)
            }
            CropDragHandle.TOP -> {
                val h = curH - dyNorm
                fitBox(null, null, null, crop.bottom, h * k, h)
            }
            CropDragHandle.MOVE -> crop
        }
    }
}
