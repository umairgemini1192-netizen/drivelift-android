package com.drivelift.app.feature.volumebubble

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.drivelift.app.ui.LiveShader
import com.drivelift.app.ui.PillPalette
import com.drivelift.app.ui.Tokens
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Complete visual state of the two-part edge pill for one drawn frame. */
data class PillVisualState(
    val size: PillSize = PillSize.MEDIUM,
    val onRight: Boolean = false,
    val volumeFraction: Float = 0.55f,
    val muted: Float = 0f,
    val silent: Float = 0f,
    val vibrate: Boolean = false,
    val vibrateShakeDp: Float = 0f,
    val upperTouched: Float = 0f,
    val lowerTouched: Float = 0f,
    val slosh: Float = 0f,
    val see: Float = 1f,
    val thin: Float = 0f,
    val timeSec: Float = 0f,
    val pillCenterXOffsetPx: Float = 0f,
    val thinEdgeLocalX: Float? = null,
    val sparkPhase: Float? = null,
    val fastSparkPhase: Float? = null,
    val panelAlpha: Float = 1f,
)

/** One vertex of the continuous chevron line, in R units from the pill's middle (x toward screen). */
internal data class ChevronPoint(val x: Float, val y: Float, val group: Int)

/** Exact approved chevron polyline (49 points: 0 front, 1 inner, 2 middle). */
internal val PILL_CHEVRON_POINTS: List<ChevronPoint> = listOf(
    ChevronPoint(-0.489f, 0.975f, 0),
    ChevronPoint(0.623f, 1.866f, 0),
    ChevronPoint(0.637f, 1.880f, 0),
    ChevronPoint(0.648f, 1.893f, 0),
    ChevronPoint(0.654f, 1.907f, 0),
    ChevronPoint(0.657f, 1.921f, 0),
    ChevronPoint(0.656f, 1.935f, 0),
    ChevronPoint(0.651f, 1.950f, 0),
    ChevronPoint(0.641f, 1.964f, 0),
    ChevronPoint(0.628f, 1.979f, 0),
    ChevronPoint(-0.583f, 3.169f, 0),
    ChevronPoint(-0.583f, 2.615f, 1),
    ChevronPoint(-0.583f, 2.605f, 1),
    ChevronPoint(-0.582f, 2.596f, 1),
    ChevronPoint(-0.579f, 2.587f, 1),
    ChevronPoint(-0.576f, 2.578f, 1),
    ChevronPoint(-0.572f, 2.570f, 1),
    ChevronPoint(-0.567f, 2.562f, 1),
    ChevronPoint(-0.561f, 2.554f, 1),
    ChevronPoint(-0.555f, 2.547f, 1),
    ChevronPoint(0.033f, 1.979f, 1),
    ChevronPoint(0.047f, 1.964f, 1),
    ChevronPoint(0.056f, 1.949f, 1),
    ChevronPoint(0.061f, 1.935f, 1),
    ChevronPoint(0.063f, 1.921f, 1),
    ChevronPoint(0.060f, 1.907f, 1),
    ChevronPoint(0.053f, 1.893f, 1),
    ChevronPoint(0.043f, 1.879f, 1),
    ChevronPoint(0.028f, 1.866f, 1),
    ChevronPoint(-0.588f, 1.366f, 1),
    ChevronPoint(-0.593f, 1.361f, 1),
    ChevronPoint(-0.598f, 1.356f, 1),
    ChevronPoint(-0.602f, 1.350f, 1),
    ChevronPoint(-0.605f, 1.344f, 1),
    ChevronPoint(-0.608f, 1.338f, 1),
    ChevronPoint(-0.610f, 1.332f, 1),
    ChevronPoint(-0.611f, 1.325f, 1),
    ChevronPoint(-0.611f, 1.317f, 1),
    ChevronPoint(-0.611f, 0.997f, 2),
    ChevronPoint(0.332f, 1.862f, 2),
    ChevronPoint(0.346f, 1.876f, 2),
    ChevronPoint(0.355f, 1.891f, 2),
    ChevronPoint(0.362f, 1.905f, 2),
    ChevronPoint(0.364f, 1.920f, 2),
    ChevronPoint(0.362f, 1.935f, 2),
    ChevronPoint(0.357f, 1.950f, 2),
    ChevronPoint(0.348f, 1.965f, 2),
    ChevronPoint(0.335f, 1.980f, 2),
    ChevronPoint(-0.522f, 2.842f, 2),
)

/** Builds the speaker sign offset above the pill's middle (in R units), rising smoothly from 52% to 76%. */
internal fun speakerLiftR(volumeFraction: Float): Float {
    val u = ((volumeFraction.coerceIn(0f, 1f) - 0.52f) / (0.76f - 0.52f)).coerceIn(0f, 1f)
    val smooth = u * u * (3f - 2f * u)
    return 0.52f * smooth
}

/** Smoothly builds the chevron point position with touch spread toward the screen; far ends stay anchored. */
private fun chevronPointOffset(pt: ChevronPoint, touch: Float): Float {
    val spread = when (pt.group) {
        0 -> 0.105f
        2 -> 0.04f
        else -> -0.03f
    }
    // Anchor far ends (x <= -0.45); shift smoothly toward tips (x > -0.45).
    val weight = ((pt.x + 0.48f) / 0.85f).coerceIn(0f, 1f)
    return pt.x + spread * touch * weight
}

private fun withAlpha(color: Int, factor: Float): Int {
    val a = (Color.alpha(color) * factor.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
    return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
}

private fun blendColor(a: Int, b: Int, t: Float): Int {
    val k = t.coerceIn(0f, 1f)
    return Color.argb(
        (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * k).toInt(),
        (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt(),
    )
}

/** Draws the pill directly into [canvas], centered inside ([width], [height]) or at the edge when thin. */
internal fun drawPill(
    canvas: Canvas,
    width: Float,
    height: Float,
    density: Float,
    state: PillVisualState,
    shader: LiveShader? = null,
    useHardwareShader: Boolean = canvas.isHardwareAccelerated,
) {
    val r = state.size.rDp * density
    val cx = width / 2f + state.pillCenterXOffsetPx
    val cy = height / 2f
    val side = if (state.onRight) -1f else 1f
    val thin = state.thin.coerceIn(0f, 1f)
    val panelAlpha = state.panelAlpha.coerceIn(0f, 1f)
    if (panelAlpha <= 0.005f) return
    val see = state.see.coerceIn(0.4f, 1f) * panelAlpha
    val muted = state.muted.coerceIn(0f, 1f)
    val silent = state.silent.coerceIn(0f, 1f)
    val lvl = if (muted > 0.99f) 0f else state.volumeFraction.coerceIn(0f, 1f)
    val up = state.upperTouched.coerceIn(0f, 1f)
    val dp = state.lowerTouched.coerceIn(0f, 1f)
    val time = wrapPillTime(state.timeSec)
    val sparkPhase = state.sparkPhase ?: ((state.timeSec / 4.5f) % 1f)
    val fastSparkPhase = state.fastSparkPhase ?: ((state.timeSec / 1.6f) % 1f)

    if (thin >= 0.98f) {
        drawThinEdgeLine(canvas, width, height, density, state, r, panelAlpha)
        return
    }

    val pillAlpha = (1f - thin).coerceIn(0f, 1f)
    val touchScale = 1f + (Tokens.SidePill.TOUCH_SCALE - 1f) * max(up, dp)

    canvas.save()
    canvas.scale(touchScale, touchScale, cx, cy)
    if (thin > 0.01f) {
        val sx = 1f - 0.85f * thin
        canvas.scale(sx, 1f, if (state.onRight) cx + r else cx - r, cy)
    }

    val bodyHalfW = r
    val bodyHalfH = Tokens.SidePill.HALF_HEIGHT_R * r
    val bodyRect = RectF(cx - bodyHalfW, cy - bodyHalfH, cx + bodyHalfW, cy + bodyHalfH)

    // 1. Drop shadow: black 60%, blur 0.2 R, 0.15 R lower.
    drawPillShadow(canvas, bodyRect, r, see * pillAlpha)

    // 2. Soft touch glow around only the touched half, fading over the seam (0.7 R each way).
    if (up > 0.01f || dp > 0.01f) {
        drawTouchGlow(canvas, cx, cy, r, bodyRect, up, dp, muted, silent, pillAlpha)
    }

    // 3. Body: AGSL program on API 33+ hardware canvas, or plain drawing fallback.
    if (shader != null && useHardwareShader) {
        val drawRect = RectF(cx - r * 1.1f, cy - (2.64f + 1.1f) * r, cx + r * 1.1f, cy + (2.64f + 1.1f) * r)
        shader.set("ctr", cx, cy)
        shader.set("R", r)
        shader.set("side", side)
        shader.set("time", time)
        shader.set("lvl", lvl)
        shader.set("slosh", state.slosh)
        shader.set("mute", muted)
        shader.set("sil", silent)
        shader.set("up", up)
        shader.set("dp", dp)
        shader.set("lw", pillLineWidth(state.size.rDp))
        shader.set("see", see * pillAlpha)
        shader.set("thin", 0f)
        shader.set("teal", PillPalette.Teal)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader.androidShader }
        canvas.drawRect(drawRect, p)
    } else {
        drawPlainPillBody(canvas, bodyRect, cx, cy, r, side, lvl, muted, silent, up, dp, see * pillAlpha)
    }

    // 4. Speaker sign (never mirrored with side).
    drawSpeakerSign(canvas, cx, cy, r, density, lvl, muted, state.vibrate, state.vibrateShakeDp, see * pillAlpha)

    // 5. Continuous chevron line with running white spark(s).
    drawChevron(canvas, cx, cy, r, side, density, state.size, dp, sparkPhase, fastSparkPhase, see * pillAlpha)

    canvas.restore()

    if (thin > 0.01f) {
        canvas.saveLayerAlpha(0f, 0f, width, height, (thin * panelAlpha * 255f).toInt().coerceIn(0, 255))
        drawThinEdgeLine(canvas, width, height, density, state, r, 1f)
        canvas.restore()
    }
}

private fun drawThinEdgeLine(
    canvas: Canvas,
    width: Float,
    height: Float,
    density: Float,
    state: PillVisualState,
    r: Float,
    alphaFactor: Float,
) {
    val lineW = Tokens.SidePill.THIN_LINE_DP * density
    val halfH = Tokens.SidePill.HALF_HEIGHT_R * r
    val top = (height / 2f - halfH).coerceAtLeast(0f)
    val bottom = (height / 2f + halfH).coerceAtMost(height)
    val seam = height / 2f + Tokens.SidePill.SEAM_R * r
    val left = state.thinEdgeLocalX ?: if (state.onRight) width - lineW else 0f
    val right = left + lineW
    val rad = lineW / 2f

    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val cyan = withAlpha(PillPalette.CyanRim.toArgb(), alphaFactor)
    val red = withAlpha(PillPalette.RedMuted.toArgb(), alphaFactor)
    val violet = withAlpha(PillPalette.ChevronViolet.toArgb(), alphaFactor)

    // Upper half: cyan, red when muted, or split cyan/red when silent and muted.
    if (state.muted > 0.5f && state.silent > 0.5f) {
        val mid = (top + seam) / 2f
        paint.color = cyan
        canvas.drawRoundRect(RectF(left, top, right, mid + rad), rad, rad, paint)
        paint.color = red
        canvas.drawRoundRect(RectF(left, mid - rad, right, seam), rad, rad, paint)
    } else {
        paint.color = if (state.muted > 0.5f) red else cyan
        canvas.drawRoundRect(RectF(left, top, right, seam), rad, rad, paint)
    }

    // Lower half: violet.
    paint.color = violet
    canvas.drawRoundRect(RectF(left, seam + density, right, bottom), rad, rad, paint)
}

private fun drawPillShadow(canvas: Canvas, bodyRect: RectF, r: Float, alphaFactor: Float) {
    val shadowRect = RectF(bodyRect).apply { offset(0f, 0.15f * r) }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = withAlpha(PillPalette.ShadowBlack.toArgb(), alphaFactor)
        maskFilter = BlurMaskFilter(max(1f, 0.2f * r), BlurMaskFilter.Blur.NORMAL)
    }
    canvas.drawRoundRect(shadowRect, r, r, paint)
}

private fun drawTouchGlow(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    r: Float,
    bodyRect: RectF,
    up: Float,
    dp: Float,
    muted: Float,
    silent: Float,
    alphaFactor: Float,
) {
    val seamY = cy + Tokens.SidePill.SEAM_R * r
    val fadeHalf = 0.7f * r
    val blur = max(2f, 0.42f * r)

    if (up > 0.01f) {
        val glowColor = when {
            muted > 0.5f && silent < 0.5f -> PillPalette.RedMuted.toArgb()
            else -> PillPalette.CyanGlow.toArgb()
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(glowColor, 0.62f * up * alphaFactor)
            maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        }
        val fadePaint = Paint().apply {
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
            shader = LinearGradient(
                0f, seamY - fadeHalf, 0f, seamY + fadeHalf,
                intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT),
                floatArrayOf(0f, 0.35f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        val layerRect = RectF(0f, 0f, cx * 2f + r * 4f, seamY + fadeHalf)
        val save = canvas.saveLayer(layerRect, null)
        val upperRect = RectF(bodyRect.left - r * 0.08f, bodyRect.top - r * 0.08f, bodyRect.right + r * 0.08f, seamY)
        canvas.drawRoundRect(upperRect, r, r, paint)
        canvas.drawRect(0f, seamY - fadeHalf, layerRect.right, seamY + fadeHalf, fadePaint)
        canvas.restoreToCount(save)
    }

    if (dp > 0.01f) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(PillPalette.VioletGlow.toArgb(), 0.80f * dp * alphaFactor)
            maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        }
        val fadePaint = Paint().apply {
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
            shader = LinearGradient(
                0f, seamY - fadeHalf, 0f, seamY + fadeHalf,
                intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.BLACK),
                floatArrayOf(0f, 0.65f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        val layerRect = RectF(0f, seamY - fadeHalf, cx * 2f + r * 4f, cy * 2f + r * 4f)
        val save = canvas.saveLayer(layerRect, null)
        val lowerRect = RectF(bodyRect.left - r * 0.08f, seamY, bodyRect.right + r * 0.08f, bodyRect.bottom + r * 0.08f)
        canvas.drawRoundRect(lowerRect, r, r, paint)
        canvas.drawRect(0f, seamY - fadeHalf, layerRect.right, seamY + fadeHalf, fadePaint)
        canvas.restoreToCount(save)
    }
}

/** Plain canvas fallback (below Android 13 or software rendering) matching the pill's look. */
private fun drawPlainPillBody(
    canvas: Canvas,
    bodyRect: RectF,
    cx: Float,
    cy: Float,
    r: Float,
    side: Float,
    lvl: Float,
    muted: Float,
    silent: Float,
    up: Float,
    dp: Float,
    alphaFactor: Float,
) {
    val capsule = Path().apply { addRoundRect(bodyRect, r, r, Path.Direction.CW) }
    val seamY = cy + Tokens.SidePill.SEAM_R * r

    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val teal = PillPalette.Teal.toArgb()
    val cyan = PillPalette.CyanRim.toArgb()
    val red = PillPalette.RedMuted.toArgb()
    val violet = PillPalette.ChevronViolet.toArgb()
    val white = PillPalette.SpecularWhite.toArgb()

    canvas.save()
    canvas.clipPath(capsule)

    // Dark base chambers.
    paint.shader = LinearGradient(
        bodyRect.left, bodyRect.top, bodyRect.left, bodyRect.bottom,
        intArrayOf(
            withAlpha(PillPalette.BodyBase.toArgb(), alphaFactor),
            withAlpha(PillPalette.BodyWall.toArgb(), alphaFactor),
            withAlpha(PillPalette.BodyLower.toArgb(), alphaFactor),
        ),
        floatArrayOf(0f, 0.58f, 1f),
        Shader.TileMode.CLAMP,
    )
    canvas.drawRect(bodyRect, paint)
    paint.shader = null

    // Top specular shoulder light.
    val shoulderX = cx - side * r * 0.42f
    val shoulderY = bodyRect.top + r * 0.55f
    paint.shader = RadialGradient(
        shoulderX, shoulderY, r * 1.15f,
        intArrayOf(withAlpha(white, 0.42f * alphaFactor), withAlpha(white, 0.12f * alphaFactor), Color.TRANSPARENT),
        floatArrayOf(0f, 0.42f, 1f),
        Shader.TileMode.CLAMP,
    )
    canvas.drawCircle(shoulderX, shoulderY, r * 1.15f, paint)
    paint.shader = null

    // Flat teal liquid in the upper chamber with curved meniscus top.
    val vesselBottom = seamY - 0.05f * r
    val vesselTopMax = bodyRect.top + 0.14f * r
    val liquidTop = vesselBottom - (vesselBottom - vesselTopMax) * lvl.coerceIn(0f, 1f)
    if (lvl > 0.02f) {
        val liqLeft = bodyRect.left + 0.08f * r
        val liqRight = bodyRect.right - 0.08f * r
        val meniscusH = 0.09f * r
        val liqRect = RectF(liqLeft, liquidTop, liqRight, vesselBottom)
        paint.shader = LinearGradient(
            liqLeft, liquidTop, liqRight, vesselBottom,
            intArrayOf(
                withAlpha(teal, (0.72f + 0.14f * up) * alphaFactor),
                withAlpha(blendColor(teal, Color.BLACK, 0.42f), (0.86f + 0.08f * up) * alphaFactor),
                withAlpha(teal, (0.76f + 0.12f * up) * alphaFactor),
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        val liqPath = Path().apply {
            addRoundRect(liqRect, floatArrayOf(0f, 0f, 0f, 0f, 0.24f * r, 0.24f * r, 0.24f * r, 0.24f * r), Path.Direction.CW)
        }
        canvas.drawPath(liqPath, paint)
        paint.shader = null

        // Subtle curved top surface oval.
        val topOval = RectF(liqLeft, liquidTop - meniscusH, liqRight, liquidTop + meniscusH)
        paint.style = Paint.Style.FILL
        paint.color = withAlpha(blendColor(teal, white, 0.24f), 0.72f * alphaFactor)
        canvas.drawOval(topOval, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(1f, 0.045f * r)
        paint.color = withAlpha(blendColor(teal, white, 0.55f), 0.90f * alphaFactor)
        canvas.drawOval(topOval, paint)
        paint.style = Paint.Style.FILL
    }

    // Violet glow in the far lower corner.
    val vioX = cx - side * r * 0.62f
    val vioY = bodyRect.bottom - r * 0.95f
    paint.shader = RadialGradient(
        vioX, vioY, r * 1.45f,
        intArrayOf(withAlpha(violet, (0.38f + 0.22f * dp) * alphaFactor), Color.TRANSPARENT),
        floatArrayOf(0f, 1f),
        Shader.TileMode.CLAMP,
    )
    canvas.drawCircle(vioX, vioY, r * 1.45f, paint)
    paint.shader = null

    // Cyan reflection near the screen side of the chevron.
    val cyX = cx + side * r * 0.58f
    val cyY = cy + 1.92f * r
    paint.shader = RadialGradient(
        cyX, cyY, r * 0.85f,
        intArrayOf(withAlpha(cyan, (0.18f + 0.16f * dp) * alphaFactor), Color.TRANSPARENT),
        floatArrayOf(0f, 1f),
        Shader.TileMode.CLAMP,
    )
    canvas.drawCircle(cyX, cyY, r * 0.85f, paint)
    paint.shader = null

    // Seam floor curve separating upper and lower chambers.
    val seamCurve = Path().apply {
        val cupTop = seamY - 0.14f * r
        moveTo(bodyRect.left + 0.06f * r, cupTop)
        quadTo(bodyRect.left + 0.06f * r, seamY + 0.04f * r, cx, seamY + 0.05f * r)
        quadTo(bodyRect.right - 0.06f * r, seamY + 0.04f * r, bodyRect.right - 0.06f * r, cupTop)
    }
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = max(1f, 0.045f * r)
    paint.color = withAlpha(blendColor(white, if (lvl > 0.02f) teal else violet, 0.45f), 0.78f * alphaFactor)
    canvas.drawPath(seamCurve, paint)
    paint.style = Paint.Style.FILL

    canvas.restore()

    // Outer double rim.
    val inset = max(1f, 0.045f * r)
    val outer = RectF(bodyRect.left + inset, bodyRect.top + inset, bodyRect.right - inset, bodyRect.bottom - inset)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = max(1f, 0.05f * r)
    paint.color = withAlpha(white, 0.42f * alphaFactor)
    canvas.drawRoundRect(outer, r - inset, r - inset, paint)

    val rimWidth = max(1.2f, 0.065f * r * (1f + 0.5f * muted))
    paint.strokeWidth = rimWidth
    val rimColor = RectF(bodyRect.left + inset * 2.2f, bodyRect.top + inset * 2.2f, bodyRect.right - inset * 2.2f, bodyRect.bottom - inset * 2.2f)
    val upperTopY = bodyRect.top
    val midSplitY = cy - 1.5f * r

    // Screen-side upper rim: cyan, red when muted, or split cyan/red when silent+muted.
    canvas.save()
    canvas.clipRect(bodyRect.left - 2f, upperTopY - 2f, bodyRect.right + 2f, seamY)
    if (muted > 0.5f && silent > 0.5f) {
        canvas.save()
        canvas.clipRect(bodyRect.left - 2f, upperTopY - 2f, bodyRect.right + 2f, midSplitY)
        paint.color = withAlpha(cyan, 0.92f * alphaFactor)
        canvas.drawRoundRect(rimColor, r - inset * 2f, r - inset * 2f, paint)
        canvas.restore()
        canvas.save()
        canvas.clipRect(bodyRect.left - 2f, midSplitY, bodyRect.right + 2f, seamY)
        paint.color = withAlpha(red, 0.95f * alphaFactor)
        canvas.drawRoundRect(rimColor, r - inset * 2f, r - inset * 2f, paint)
        canvas.restore()
    } else {
        paint.color = withAlpha(if (muted > 0.5f) red else cyan, (0.78f + 0.18f * muted) * alphaFactor)
        canvas.drawRoundRect(rimColor, r - inset * 2f, r - inset * 2f, paint)
    }
    canvas.restore()

    // Lower far-corner violet rim.
    canvas.save()
    canvas.clipRect(bodyRect.left - 2f, seamY, bodyRect.right + 2f, bodyRect.bottom + 2f)
    paint.shader = LinearGradient(
        cx - side * r, bodyRect.bottom, cx + side * r, seamY,
        intArrayOf(withAlpha(violet, 0.85f * alphaFactor), withAlpha(cyan, 0.35f * alphaFactor)),
        floatArrayOf(0f, 1f),
        Shader.TileMode.CLAMP,
    )
    canvas.drawRoundRect(rimColor, r - inset * 2f, r - inset * 2f, paint)
    paint.shader = null
    canvas.restore()
}

/**
 * Draws the speaker (or muted speaker, or shaking vibrate phone).
 * Never mirrored when sitting on the right edge.
 */
private fun drawSpeakerSign(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    r: Float,
    density: Float,
    lvl: Float,
    muted: Float,
    vibrate: Boolean,
    vibrateShakeDp: Float,
    alphaFactor: Float,
) {
    val lift = speakerLiftR(lvl)
    val signY = cy - (2.075f + lift) * r
    val strokeW = max(1.2f, 0.078f * r)
    val white = withAlpha(PillPalette.SpeakerWhite.toArgb(), alphaFactor)
    val showScrim = lvl > 0.80f && muted < 0.5f && !vibrate

    if (showScrim) {
        val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(PillPalette.SpeakerScrim.toArgb(), 0.72f * alphaFactor)
            maskFilter = BlurMaskFilter(max(2f, 0.18f * r), BlurMaskFilter.Blur.NORMAL)
        }
        val oval = RectF(cx - 0.62f * r, signY - 0.44f * r, cx + 0.62f * r, signY + 0.44f * r)
        canvas.drawOval(oval, scrimPaint)
    }

    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeW
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = white
    }

    if (vibrate && muted < 0.5f) {
        val shake = vibrateShakeDp * density
        val px = cx + shake
        val phoneRect = RectF(px - 0.17f * r, signY - 0.28f * r, px + 0.17f * r, signY + 0.28f * r)
        canvas.drawRoundRect(phoneRect, 0.055f * r, 0.055f * r, paint)
        for (dir in floatArrayOf(-1f, 1f)) {
            canvas.drawLine(px + dir * 0.29f * r, signY - 0.15f * r, px + dir * 0.29f * r, signY + 0.15f * r, paint)
            canvas.drawLine(px + dir * 0.41f * r, signY - 0.08f * r, px + dir * 0.41f * r, signY + 0.08f * r, paint)
        }
        return
    }

    // Speaker body (~0.64 R high, 0.40 R wide), shifted left slightly to balance the arcs on its right.
    val left = cx - 0.41f * r
    val cone = Path().apply {
        moveTo(left, signY - 0.14f * r)
        lineTo(left + 0.17f * r, signY - 0.14f * r)
        lineTo(left + 0.40f * r, signY - 0.32f * r)
        lineTo(left + 0.40f * r, signY + 0.32f * r)
        lineTo(left + 0.17f * r, signY + 0.14f * r)
        lineTo(left, signY + 0.14f * r)
        close()
    }
    canvas.drawPath(cone, paint)

    val arcOriginX = left + 0.37f * r
    val r1 = 0.24f * r
    canvas.drawArc(RectF(arcOriginX - r1, signY - r1, arcOriginX + r1, signY + r1), -42f, 84f, false, paint)
    if (lvl > 0.40f || muted > 0.5f) {
        val r2 = 0.40f * r
        canvas.drawArc(RectF(arcOriginX - r2, signY - r2, arcOriginX + r2, signY + r2), -44f, 88f, false, paint)
    }

    if (muted > 0.5f) {
        val slashX0 = cx - 0.46f * r
        val slashY0 = signY - 0.39f * r
        val slashX1 = cx + 0.44f * r
        val slashY1 = signY + 0.39f * r
        // Dark under-stroke keeps the slash readable across the white speaker cone.
        val gapPaint = Paint(paint).apply {
            color = withAlpha(PillPalette.BodyBase.toArgb(), alphaFactor)
            strokeWidth = strokeW * 1.9f
        }
        canvas.drawLine(slashX0, slashY0, slashX1, slashY1, gapPaint)
        canvas.drawLine(slashX0, slashY0, slashX1, slashY1, paint)
    }
}

/** Draws the single continuous chevron line with true end alpha fade, front glow, and soft running spark(s). */
private fun drawChevron(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    r: Float,
    side: Float,
    density: Float,
    size: PillSize,
    touch: Float,
    sparkPhase: Float,
    fastSparkPhase: Float,
    alphaFactor: Float,
) {
    val sizeScale = sqrt(size.rDp / Tokens.SidePill.MEDIUM_R_DP)
    val frontW = max(1f, 0.7f * density * sizeScale)
    val innerW = max(1f, 0.56f * density * sizeScale)

    val fullPath = Path()
    val frontPath = Path()
    val innerPath = Path()
    val middlePath = Path()

    var lastGroup = -1
    var firstInGroup = true
    for ((i, pt) in PILL_CHEVRON_POINTS.withIndex()) {
        val px = cx + side * chevronPointOffset(pt, touch) * r
        val py = cy + pt.y * r
        if (i == 0) fullPath.moveTo(px, py) else fullPath.lineTo(px, py)

        if (pt.group != lastGroup) {
            firstInGroup = true
            lastGroup = pt.group
        }
        val target = when (pt.group) {
            0 -> frontPath
            1 -> innerPath
            else -> middlePath
        }
        if (firstInGroup) {
            target.moveTo(px, py)
            firstInGroup = false
        } else {
            target.lineTo(px, py)
        }
    }

    val violet = PillPalette.ChevronViolet.toArgb()
    val cyan = PillPalette.ChevronCyan.toArgb()
    val inStart = PillPalette.ChevronInnerStart.toArgb()
    val inEnd = PillPalette.ChevronInnerEnd.toArgb()

    // Soft cyan glow behind the front line only (faded smoothly at the start too).
    val frontMeasure = PathMeasure(frontPath, false)
    val frontLen = frontMeasure.length
    val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = frontW * (3.6f + 1.8f * touch)
        color = withAlpha(cyan, (0.28f + 0.22f * touch) * alphaFactor)
        maskFilter = BlurMaskFilter(max(1.5f, 3.0f * density), BlurMaskFilter.Blur.NORMAL)
    }
    if (frontLen > 1f) {
        val glowCore = Path()
        frontMeasure.getSegment(frontLen * 0.08f, frontLen, glowCore, true)
        canvas.drawPath(glowCore, glowPaint)
    }

    fun gradientPaint(start: Int, end: Int, width: Float, brightness: Float): Paint {
        val grad = LinearGradient(
            cx - side * 0.62f * r, cy + 3.17f * r,
            cx + side * 0.66f * r, cy + 1.88f * r,
            intArrayOf(
                withAlpha(start, brightness * alphaFactor),
                withAlpha(blendColor(start, end, 0.55f), brightness * alphaFactor),
                withAlpha(end, brightness * alphaFactor),
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = width
            shader = grad
        }
    }

    // True alpha fade on the first 4.5% of the whole line (head of front) and last 10% (tail of middle).
    val measure = PathMeasure(fullPath, false)
    val totalLen = measure.length
    if (totalLen > 1f) {
        val fadeInEnd = totalLen * 0.045f
        val fadeOutStart = totalLen * 0.90f
        val middleMeasure = PathMeasure(middlePath, false)
        val middleLen = middleMeasure.length

        // Inner line stays full inside its group.
        canvas.drawPath(innerPath, gradientPaint(inStart, inEnd, innerW, 0.86f))

        // Middle line: full until fadeOutStart, then smoothly faded to alpha 0 over the last 10% of fullPath.
        val outLen = totalLen - fadeOutStart
        if (middleLen > outLen && outLen > 1f) {
            val midSolid = Path()
            val midSolidEnd = middleLen - outLen
            middleMeasure.getSegment(0f, midSolidEnd, midSolid, true)
            canvas.drawPath(midSolid, gradientPaint(inStart, inEnd, innerW, 0.80f))
            val steps = 8
            for (i in 0 until steps) {
                val u0 = i.toFloat() / steps
                val u1 = (i + 1).toFloat() / steps
                val seg = Path()
                middleMeasure.getSegment(midSolidEnd + u0 * outLen, midSolidEnd + u1 * outLen, seg, true)
                val fade = (1f - (u0 + u1) * 0.5f)
                canvas.drawPath(seg, gradientPaint(inStart, inEnd, innerW, 0.80f * fade * fade))
            }
        } else {
            canvas.drawPath(middlePath, gradientPaint(inStart, inEnd, innerW, 0.80f))
        }

        // Front line: smoothly faded from alpha 0 over the first 4.5% of fullPath, then full.
        if (frontLen > fadeInEnd && fadeInEnd > 1f) {
            val steps = 6
            for (i in 0 until steps) {
                val u0 = i.toFloat() / steps
                val u1 = (i + 1).toFloat() / steps
                val seg = Path()
                frontMeasure.getSegment(u0 * fadeInEnd, u1 * fadeInEnd, seg, true)
                val fade = (u0 + u1) * 0.5f
                canvas.drawPath(seg, gradientPaint(violet, cyan, frontW, fade * fade))
            }
            val frontSolid = Path()
            frontMeasure.getSegment(fadeInEnd, frontLen, frontSolid, true)
            canvas.drawPath(frontSolid, gradientPaint(violet, cyan, frontW, 1.0f))
        } else {
            canvas.drawPath(frontPath, gradientPaint(violet, cyan, frontW, 1.0f))
        }

        // Running white spark along the whole line (4.5 s lap, width ~4.5%, soft tapered ends).
        val sparkLen = totalLen * 0.045f
        val head = sparkPhase.mod(1f) * totalLen
        drawSpark(canvas, measure, head, sparkLen, totalLen, frontW * 1.45f, 0.92f * alphaFactor)

        // Second faster spark while touched (1.6 s lap, independent phase).
        if (touch > 0.05f) {
            val fastHead = fastSparkPhase.mod(1f) * totalLen
            drawSpark(canvas, measure, fastHead, sparkLen * 1.15f, totalLen, frontW * 1.65f, touch * alphaFactor)
        }
    }
}

private fun drawSpark(
    canvas: Canvas,
    measure: PathMeasure,
    head: Float,
    span: Float,
    totalLen: Float,
    width: Float,
    alpha: Float,
) {
    val segCount = 6
    val startBase = head - span
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    for (i in 0 until segCount) {
        val u0 = i.toFloat() / segCount
        val u1 = (i + 1).toFloat() / segCount
        val s = (startBase + u0 * span).coerceIn(0f, totalLen)
        val e = (startBase + u1 * span).coerceIn(0f, totalLen)
        if (e <= s) continue
        val mid = (u0 + u1) * 0.5f
        // Bell-shaped envelope so both leading and trailing ends taper softly to zero.
        val env = 4f * mid * (1f - mid)
        val seg = Path()
        measure.getSegment(s, e, seg, true)
        paint.strokeWidth = width * (0.65f + 0.55f * env)
        paint.color = withAlpha(Color.WHITE, alpha * env)
        canvas.drawPath(seg, paint)
    }
}

/** Compose wrapper for drawing the pill in the side panel header preview and screenshot tests. */
@Composable
internal fun PillCanvas(
    state: PillVisualState,
    modifier: Modifier = Modifier,
    fitToBounds: Boolean = false,
) {
    val shader = remember { createPillShader() }
    ComposeCanvas(modifier) {
        val canvas = drawContext.canvas.nativeCanvas
        if (fitToBounds) {
            val pillW = state.size.widthDp * density
            val pillH = state.size.heightDp * density
            val k = min(size.width / pillW.coerceAtLeast(1f), size.height / pillH.coerceAtLeast(1f))
            canvas.save()
            canvas.translate(size.width / 2f, size.height / 2f)
            canvas.scale(k, k)
            canvas.translate(-pillW / 2f, -pillH / 2f)
            drawPill(canvas = canvas, width = pillW, height = pillH, density = density, state = state, shader = shader)
            canvas.restore()
        } else {
            drawPill(canvas = canvas, width = size.width, height = size.height, density = density, state = state, shader = shader)
        }
    }
}
