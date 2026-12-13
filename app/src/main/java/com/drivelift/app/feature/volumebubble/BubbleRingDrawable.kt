package com.drivelift.app.feature.volumebubble

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * The bubble's round glass background with its outline ring, drawn for the current [BubbleRing]:
 * a thin soft edge normally, a red ring while media is muted, and a ring that is cyan on the top
 * half and red on the bottom half when the ringer is silent and media is muted.
 */
class BubbleRingDrawable(
    private val fill: Int,
    private val edge: Int,
    private val cyan: Int,
    private val red: Int,
    private val thinPx: Float,
    private val ringPx: Float,
) : Drawable() {
    var ring: BubbleRing = BubbleRing.NORMAL
        set(value) {
            if (field != value) {
                field = value
                invalidateSelf()
            }
        }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = fill }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val oval = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val width = if (ring == BubbleRing.NORMAL) thinPx else ringPx
        oval.set(b.left + width / 2, b.top + width / 2, b.right - width / 2, b.bottom - width / 2)
        canvas.drawOval(oval, fillPaint)
        ringPaint.strokeWidth = width
        when (ring) {
            BubbleRing.NORMAL -> {
                ringPaint.color = edge
                canvas.drawOval(oval, ringPaint)
            }
            BubbleRing.MEDIA_MUTED -> {
                ringPaint.color = red
                canvas.drawOval(oval, ringPaint)
            }
            BubbleRing.SILENT_AND_MUTED -> {
                ringPaint.color = cyan
                canvas.drawArc(oval, 180f, 180f, false, ringPaint) // top half
                ringPaint.color = red
                canvas.drawArc(oval, 0f, 180f, false, ringPaint) // bottom half
            }
        }
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        ringPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        ringPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
