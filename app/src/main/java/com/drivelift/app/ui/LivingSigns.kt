package com.drivelift.app.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The line signs on the living glass: one weight, and one line through a sign that is off. */
internal enum class LivingSign { BLUETOOTH, BELL, VIBRATE, TORCH, CAR, SHIELD, SPEAKER, ALARM, MESSAGE, PHONE, SUN, CLOSE }

/**
 * Draws [sign] in a square of side [side] round [at]. [cut] from 0 to 1 is how far the line
 * through it has come (off, silent, muted), over [behind]. [level] opens a speaker's waves and a
 * sun's rays.
 */
internal fun DrawScope.livingSign(
    sign: LivingSign,
    at: Offset,
    side: Float,
    color: Color,
    alpha: Float = 1f,
    cut: Float = 0f,
    behind: Color = LivingPalette.Obsidian,
    level: Float = 1f,
) {
    if (alpha <= 0.003f) return
    val s = side
    val line = Stroke(s * 0.082f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun p(x: Float, y: Float) = Offset(at.x + s * x, at.y + s * y)
    fun line(x0: Float, y0: Float, x1: Float, y1: Float) =
        drawLine(color, p(x0, y0), p(x1, y1), line.width, StrokeCap.Round, alpha = alpha)
    fun shape(vararg points: Float, close: Boolean = false) {
        val path = Path()
        for (i in points.indices step 2) {
            val q = p(points[i], points[i + 1])
            if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y)
        }
        if (close) path.close()
        drawPath(path, color, alpha, line)
    }
    fun curve(build: Path.() -> Unit) = drawPath(Path().apply(build), color, alpha, line)
    fun Path.to(x: Float, y: Float) = p(x, y).let { lineTo(it.x, it.y) }
    fun Path.from(x: Float, y: Float) = p(x, y).let { moveTo(it.x, it.y) }
    fun Path.bend(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        val a = p(x1, y1)
        val b = p(x2, y2)
        val c = p(x3, y3)
        cubicTo(a.x, a.y, b.x, b.y, c.x, c.y)
    }
    fun arc(x: Float, y: Float, r: Float, start: Float, sweep: Float, a: Float) = drawArc(
        color, start, sweep, false, p(x - r, y - r), Size(2 * r * s, 2 * r * s), a, line,
    )
    fun box(l: Float, t: Float, r: Float, b: Float, corner: Float) = drawRoundRect(
        color, p(l, t), Size((r - l) * s, (b - t) * s), CornerRadius(corner * s), line, alpha,
    )

    when (sign) {
        LivingSign.BLUETOOTH -> shape(-.24f, -.22f, .22f, .22f, 0f, .46f, 0f, -.46f, .22f, -.22f, -.24f, .22f)
        LivingSign.BELL -> {
            line(-.36f, .26f, .36f, .26f)
            curve { from(-.26f, .26f); to(-.26f, -.04f); bend(-.26f, -.42f, .26f, -.42f, .26f, -.04f); to(.26f, .26f) }
            line(0f, -.34f, 0f, -.44f)
            curve { from(-.10f, .42f); bend(-.04f, .47f, .04f, .47f, .10f, .42f) }
        }
        LivingSign.VIBRATE -> {
            box(-.17f, -.36f, .17f, .36f, .07f)
            line(-.32f, -.18f, -.32f, .18f)
            line(.32f, -.18f, .32f, .18f)
            line(-.46f, -.09f, -.46f, .09f)
            line(.46f, -.09f, .46f, .09f)
        }
        LivingSign.TORCH -> {
            shape(
                -.24f, -.46f, .24f, -.46f, .24f, -.26f, .13f, -.06f, .13f, .46f,
                -.13f, .46f, -.13f, -.06f, -.24f, -.26f, close = true,
            )
            line(-.24f, -.28f, .24f, -.28f)
            line(0f, .08f, 0f, .18f)
        }
        LivingSign.CAR -> {
            shape(
                -.42f, .06f, -.28f, -.32f, -.22f, -.34f, .22f, -.34f, .28f, -.32f, .42f, .06f, .42f, .40f,
                .28f, .40f, .28f, .28f, -.28f, .28f, -.28f, .40f, -.42f, .40f, close = true,
            )
            line(-.40f, -.04f, .40f, -.04f)
            drawCircle(color, .055f * s, p(-.22f, .12f), alpha)
            drawCircle(color, .055f * s, p(.22f, .12f), alpha)
        }
        LivingSign.SHIELD -> curve {
            from(0f, -.46f)
            to(.36f, -.32f)
            to(.36f, .02f)
            bend(.36f, .26f, .16f, .40f, 0f, .47f)
            bend(-.16f, .40f, -.36f, .26f, -.36f, .02f)
            to(-.36f, -.32f)
            close()
        }
        LivingSign.SPEAKER -> {
            shape(-.40f, -.14f, -.24f, -.14f, -.02f, -.34f, -.02f, .34f, -.24f, .14f, -.40f, .14f, close = true)
            arc(0f, 0f, .20f, -42f, 84f, alpha * (level * 2.2f).coerceIn(0f, 1f))
            arc(0f, 0f, .38f, -42f, 84f, alpha * (level * 2.2f - 1f).coerceIn(0f, 1f))
        }
        LivingSign.ALARM -> {
            drawCircle(color, .34f * s, p(0f, .05f), alpha, line)
            line(0f, -.14f, 0f, .06f)
            line(0f, .06f, .13f, .14f)
            line(-.42f, -.24f, -.24f, -.40f)
            line(.42f, -.24f, .24f, -.40f)
        }
        LivingSign.MESSAGE -> {
            shape(
                -.36f, -.34f, .36f, -.34f, .36f, .20f, -.08f, .20f, -.26f, .40f, -.26f, .20f, -.36f, .20f, close = true,
            )
            for (i in -1..1) drawCircle(color, .045f * s, p(i * .17f, -.07f), alpha)
        }
        LivingSign.PHONE -> curve {
            from(-.36f, -.36f)
            to(-.14f, -.40f)
            to(-.04f, -.16f)
            to(-.17f, -.05f)
            bend(-.10f, .08f, -.02f, .15f, .08f, .20f)
            to(.19f, .06f)
            to(.42f, .16f)
            to(.38f, .38f)
            bend(.02f, .48f, -.44f, .04f, -.36f, -.36f)
            close()
        }
        LivingSign.SUN -> {
            drawCircle(color, .19f * s, at, alpha, line)
            for (i in 0 until 8) {
                val a = i * PI.toFloat() / 4f
                line(cos(a) * .32f, sin(a) * .32f, cos(a) * (.32f + .14f * level), sin(a) * (.32f + .14f * level))
            }
        }
        LivingSign.CLOSE -> {
            line(-.28f, -.28f, .28f, .28f)
            line(-.28f, .28f, .28f, -.28f)
        }
    }
    if (cut > 0.003f) {
        val end = -.42f + .84f * cut.coerceIn(0f, 1f)
        drawLine(behind, p(-.42f, -.42f), p(end, end), line.width * 3f, StrokeCap.Round, alpha = alpha)
        drawLine(color, p(-.42f, -.42f), p(end, end), line.width, StrokeCap.Round, alpha = alpha)
    }
}

/**
 * Wi-Fi arcs, [lit] of three, growing from the dot. [sweep] from 0 to 1 is a soft light running
 * outwards through the lit ones; below 0 there is none. [on] draws the line through the sign as
 * it falls to 0.
 */
internal fun DrawScope.livingWifi(at: Offset, side: Float, color: Color, lit: Int, on: Float, sweep: Float, alpha: Float) {
    if (alpha <= 0.003f) return
    val s = side
    val w = s * 0.105f
    val foot = Offset(at.x, at.y + s * 0.40f)
    val tone = lerp(LivingPalette.Quiet, color, on)
    drawCircle(tone, s * 0.085f, foot, alpha)
    for (i in 1..3) {
        val r = s * (0.02f + 0.235f * i)
        val near = if (sweep < 0f) 0f else gauss((sweep * 4.2f - i) / 0.5f) * 0.55f * on
        val strength = (if (i <= lit) 1f else 0.24f) * on + 0.5f * (1f - on)
        drawArc(
            lerp(tone, CockpitLivePalette.White, near), 226f, 88f, false,
            Offset(foot.x - r, foot.y - r), Size(2 * r, 2 * r), alpha * strength, Stroke(w, cap = StrokeCap.Round),
        )
    }
    livingSlash(at, s, w, 1f - on, alpha)
}

/** Mobile signal bars, [lit] of four, with the same light and line as [livingWifi]. */
internal fun DrawScope.livingBars(at: Offset, side: Float, color: Color, lit: Int, on: Float, sweep: Float, alpha: Float) {
    if (alpha <= 0.003f) return
    val s = side
    val tone = lerp(LivingPalette.Quiet, color, on)
    for (i in 0 until 4) {
        val x = at.x + (i - 1.5f) * s * 0.25f
        val h = s * (0.26f + 0.20f * i)
        val near = if (sweep < 0f) 0f else gauss((sweep * 5f - i) / 0.6f) * 0.5f * on
        val bar = Rect(x - s * 0.075f, at.y + s * 0.40f - h, x + s * 0.075f, at.y + s * 0.40f)
        drawRoundRect(
            if (i < lit) lerp(tone, CockpitLivePalette.White, near) else LivingPalette.Edge,
            bar.topLeft, bar.size, CornerRadius(s * 0.035f), alpha = alpha * if (i < lit) 1f else 0.55f,
        )
    }
    livingSlash(at, s, s * 0.09f, 1f - on, alpha)
}

private fun DrawScope.livingSlash(at: Offset, s: Float, width: Float, drawn: Float, alpha: Float) {
    if (drawn <= 0.003f) return
    val from = Offset(at.x - s * 0.45f, at.y - s * 0.40f)
    val to = Offset(from.x + s * 0.90f * drawn, from.y + s * 0.90f * drawn)
    drawLine(LivingPalette.Obsidian, from, to, width * 2.6f, StrokeCap.Round, alpha = alpha)
    drawLine(LivingPalette.Quiet, from, to, width, StrokeCap.Round, alpha = alpha)
}

private fun gauss(x: Float): Float = kotlin.math.exp(-x * x)
