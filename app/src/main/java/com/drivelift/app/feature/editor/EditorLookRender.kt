package com.drivelift.app.feature.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Shared stage 5 rendering helpers used by BOTH the editor preview and `ClipExporter` so colors,
 * bilingual titles (including right-to-left Urdu and Arabic), and cut dissolves match.
 */
object EditorLookRender {
    private const val LUMA_R = 0.2126f
    private const val LUMA_G = 0.7152f
    private const val LUMA_B = 0.0722f

    /**
     * Row-major 3x3 RGB coefficients plus additive offset in `[0..1]` space for [color].
     * Neutral color produces the identity matrix with zero offset.
     */
    internal fun colorCoeffs(color: ClipColor): FloatArray {
        val b = color.brightness.coerceIn(-1f, 1f)
        val c = (1f + color.contrast).coerceIn(0f, 2f)
        val s = (1f + color.saturation).coerceIn(0f, 2f)
        val sr = (1f - s) * LUMA_R
        val sg = (1f - s) * LUMA_G
        val sb = (1f - s) * LUMA_B
        val offset = 0.5f * (1f - c) + b
        return floatArrayOf(
            c * (sr + s), c * sg, c * sb,
            c * sr, c * (sg + s), c * sb,
            c * sr, c * sg, c * (sb + s),
            offset, offset, offset,
        )
    }

    private const val LINEAR_LUT_MAX = 4095

    private val SRGB_TO_LINEAR: FloatArray = FloatArray(256) { i ->
        val c = i / 255f
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }

    private val LINEAR_TO_SRGB: IntArray = IntArray(LINEAR_LUT_MAX + 1) { i ->
        val c = i.toFloat() / LINEAR_LUT_MAX
        val s = if (c <= 0.0031308f) c * 12.92f else 1.055f * c.pow(1f / 2.4f) - 0.055f
        (s.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    }

    /** 4x4 column-major matrix for Media3 OpenGL `RgbMatrix` (offset in indices 12..14, linear RGB). */
    fun openGlRgbMatrix(color: ClipColor): FloatArray {
        val k = colorCoeffs(color)
        return floatArrayOf(
            k[0], k[3], k[6], 0f,
            k[1], k[4], k[7], 0f,
            k[2], k[5], k[8], 0f,
            k[9], k[10], k[11], 1f,
        )
    }

    /**
     * Applies [color] in linear RGB to straight (un-premultiplied) ARGB pixels using the exact
     * same coefficients as [openGlRgbMatrix], matching Media3 1.8's `RgbMatrix` contract.
     */
    internal fun applyLinearColorToArgb(pixels: IntArray, color: ClipColor) {
        if (color.isNone) return
        val k = colorCoeffs(color)
        val m00 = k[0]; val m01 = k[1]; val m02 = k[2]
        val m10 = k[3]; val m11 = k[4]; val m12 = k[5]
        val m20 = k[6]; val m21 = k[7]; val m22 = k[8]
        val offR = k[9]; val offG = k[10]; val offB = k[11]
        for (i in pixels.indices) {
            val p = pixels[i]
            val a = p and -0x1000000
            val r = SRGB_TO_LINEAR[(p ushr 16) and 0xFF]
            val g = SRGB_TO_LINEAR[(p ushr 8) and 0xFF]
            val b = SRGB_TO_LINEAR[p and 0xFF]
            val outR = (m00 * r + m01 * g + m02 * b + offR).coerceIn(0f, 1f)
            val outG = (m10 * r + m11 * g + m12 * b + offG).coerceIn(0f, 1f)
            val outB = (m20 * r + m21 * g + m22 * b + offB).coerceIn(0f, 1f)
            val sr = LINEAR_TO_SRGB[(outR * LINEAR_LUT_MAX).roundToInt()]
            val sg = LINEAR_TO_SRGB[(outG * LINEAR_LUT_MAX).roundToInt()]
            val sb = LINEAR_TO_SRGB[(outB * LINEAR_LUT_MAX).roundToInt()]
            pixels[i] = a or (sr shl 16) or (sg shl 8) or sb
        }
    }

    /**
     * Returns a bitmap with [color] applied in linear RGB (matching Media3 `RgbMatrix`), processing
     * row by row so peak temporary memory stays small even for 4K dissolve frames.
     */
    fun applyLinearColor(source: Bitmap, color: ClipColor): Bitmap {
        if (color.isNone) return source
        val safeSource = if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false)
        val w = safeSource.width.coerceAtLeast(1)
        val h = safeSource.height.coerceAtLeast(1)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val row = IntArray(w)
        for (y in 0 until h) {
            safeSource.getPixels(row, 0, w, 0, y, w, 1)
            applyLinearColorToArgb(row, color)
            out.setPixels(row, 0, w, 0, y, w, 1)
        }
        if (safeSource !== source) safeSource.recycle()
        return out
    }

    /** Non-blank lines of a bilingual title, primary first, second language line below. */
    fun titleLines(title: EditorTitle): List<String> =
        listOf(title.text.trim(), title.secondText.trim()).filter { it.isNotEmpty() }

    /** Closest touching cut between two clips on the main strip to [atUs], or null if none exist. */
    fun nearestCutUs(project: EditorProject, atUs: Long): Long? {
        val clips = project.mainTrack.clips.sortedBy { it.startUs }
        var best: Long? = null
        var bestDist = Long.MAX_VALUE
        for (i in 0 until clips.lastIndex) {
            val left = clips[i]
            val right = clips[i + 1]
            if (left.endUs == right.startUs) {
                val dist = abs(left.endUs - atUs)
                if (dist < bestDist) {
                    bestDist = dist
                    best = left.endUs
                }
            }
        }
        return best
    }

    /** Proportional layout metrics for a title drawn at [width] x [height] (no absolute pixel floors). */
    internal data class TitleLayoutMetrics(
        val primaryTextPx: Float,
        val secondaryTextPx: Float,
        val padXPx: Float,
        val padYPx: Float,
        val cornerRadiusPx: Float,
        val lineGapPx: Float,
    )

    internal fun titleMetrics(title: EditorTitle, width: Int, height: Int): TitleLayoutMetrics {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        val primary = (title.size.coerceIn(0.02f, 0.3f) * safeH).coerceAtLeast(1f)
        val padY = safeH * 0.014f
        return TitleLayoutMetrics(
            primaryTextPx = primary,
            secondaryTextPx = (primary * 0.85f).coerceAtLeast(1f),
            padXPx = safeW * 0.025f,
            padYPx = padY,
            cornerRadiusPx = padY * 1.1f,
            lineGapPx = safeH * 0.01f,
        )
    }

    /**
     * Renders [titles] onto a transparent `ARGB_8888` bitmap sized [width] x [height].
     * Uses Android's `StaticLayout` with `FIRSTSTRONG_LTR` so Urdu and Arabic lines shape and
     * lay out right-to-left while English lines stay left-to-right.
     */
    fun renderTitleBitmap(
        titles: List<EditorTitle>,
        width: Int,
        height: Int,
        textColor: Int,
        backgroundColor: Int,
    ): Bitmap {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        if (titles.isEmpty()) return bitmap
        val canvas = Canvas(bitmap)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = backgroundColor }
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = textColor }
        val maxTextWidth = (safeW * 0.88f).toInt().coerceAtLeast(1)

        for (title in titles) {
            val lines = titleLines(title)
            if (lines.isEmpty()) continue
            val m = titleMetrics(title, safeW, safeH)
            val layouts = lines.mapIndexed { idx, line ->
                textPaint.textSize = if (idx == 0) m.primaryTextPx else m.secondaryTextPx
                StaticLayout.Builder.obtain(line, 0, line.length, TextPaint(textPaint), maxTextWidth)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                    .setIncludePad(false)
                    .build()
            }
            val blockHeight = layouts.sumOf { it.height }.toFloat() + (layouts.size - 1) * m.lineGapPx
            val contentWidth = layouts.maxOf { layout ->
                (0 until layout.lineCount).maxOfOrNull { layout.getLineWidth(it) } ?: 0f
            }.coerceAtLeast(1f)
            val centerX = (0.5f + title.x.coerceIn(-0.5f, 0.5f)) * safeW
            val centerY = (0.5f + title.y.coerceIn(-0.5f, 0.5f)) * safeH
            val rect = RectF(
                (centerX - contentWidth / 2f - m.padXPx).coerceAtLeast(0f),
                (centerY - blockHeight / 2f - m.padYPx).coerceAtLeast(0f),
                (centerX + contentWidth / 2f + m.padXPx).coerceAtMost(safeW.toFloat()),
                (centerY + blockHeight / 2f + m.padYPx).coerceAtMost(safeH.toFloat()),
            )
            canvas.drawRoundRect(rect, m.cornerRadiusPx, m.cornerRadiusPx, bgPaint)

            var y = centerY - blockHeight / 2f
            for (layout in layouts) {
                canvas.save()
                canvas.translate(centerX - layout.width / 2f, y)
                layout.draw(canvas)
                canvas.restore()
                y += layout.height + m.lineGapPx
            }
        }
        return bitmap
    }
}
