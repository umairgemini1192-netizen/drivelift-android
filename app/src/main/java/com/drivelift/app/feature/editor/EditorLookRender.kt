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

    /** 4x5 row-major matrix for Android/Compose `ColorMatrix` (offset scaled to `0..255`). */
    fun androidColorMatrix(color: ClipColor): FloatArray {
        val k = colorCoeffs(color)
        return floatArrayOf(
            k[0], k[1], k[2], 0f, k[9] * 255f,
            k[3], k[4], k[5], 0f, k[10] * 255f,
            k[6], k[7], k[8], 0f, k[11] * 255f,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    /** 4x4 column-major matrix for Media3 OpenGL `RgbMatrix` (offset in indices 12..14). */
    fun openGlRgbMatrix(color: ClipColor): FloatArray {
        val k = colorCoeffs(color)
        return floatArrayOf(
            k[0], k[3], k[6], 0f,
            k[1], k[4], k[7], 0f,
            k[2], k[5], k[8], 0f,
            k[9], k[10], k[11], 1f,
        )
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
            textPaint.textSize = (title.size.coerceIn(0.02f, 0.3f) * safeH).coerceAtLeast(10f)
            val layouts = lines.mapIndexed { idx, line ->
                textPaint.textSize = ((title.size.coerceIn(0.02f, 0.3f) * safeH) * if (idx == 0) 1f else 0.85f).coerceAtLeast(10f)
                StaticLayout.Builder.obtain(line, 0, line.length, TextPaint(textPaint), maxTextWidth)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                    .setIncludePad(false)
                    .build()
            }
            val blockHeight = layouts.sumOf { it.height } + (layouts.size - 1) * (safeH * 0.01f).toInt()
            val contentWidth = layouts.maxOf { layout ->
                (0 until layout.lineCount).maxOfOrNull { layout.getLineWidth(it) } ?: 0f
            }.coerceAtLeast(1f)
            val padX = (safeW * 0.025f).coerceAtLeast(8f)
            val padY = (safeH * 0.014f).coerceAtLeast(6f)
            val centerX = (0.5f + title.x.coerceIn(-0.5f, 0.5f)) * safeW
            val centerY = (0.5f + title.y.coerceIn(-0.5f, 0.5f)) * safeH
            val rect = RectF(
                (centerX - contentWidth / 2f - padX).coerceAtLeast(0f),
                (centerY - blockHeight / 2f - padY).coerceAtLeast(0f),
                (centerX + contentWidth / 2f + padX).coerceAtMost(safeW.toFloat()),
                (centerY + blockHeight / 2f + padY).coerceAtMost(safeH.toFloat()),
            )
            val radius = (padY * 1.1f).coerceAtLeast(6f)
            canvas.drawRoundRect(rect, radius, radius, bgPaint)

            var y = centerY - blockHeight / 2f
            val gap = safeH * 0.01f
            for (layout in layouts) {
                canvas.save()
                canvas.translate(centerX - layout.width / 2f, y)
                layout.draw(canvas)
                canvas.restore()
                y += layout.height + gap
            }
        }
        return bitmap
    }
}
