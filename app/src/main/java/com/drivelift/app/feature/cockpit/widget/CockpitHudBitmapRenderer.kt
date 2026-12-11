package com.drivelift.app.feature.cockpit.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.GlassWidgetLevel
import com.drivelift.app.ui.GlassWidgetStyle
import com.drivelift.app.ui.Tokens
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

enum class GaugeThresholdBand {
    CRITICAL_LOW,
    AMBER_WARN,
    HEALTHY,
    CHARGING,
    RAM_CYAN,
    RAM_ELEVATED,
    RAM_HIGH,
}

/** Amber battery alerts that are on, each latched between its enter and clear value. */
data class BatteryAlerts(
    val hot: Boolean = false,
    val heavyDrain: Boolean = false,
    val low: Boolean = false,
)

/**
 * Shared Canvas-to-Bitmap renderer powering both the Home Screen `CockpitGlanceWidget` and the
 * 1:1 in-app Bento HUD preview in `CockpitSetupScreen`. Pre-renders smoked obsidian glass shells,
 * 270-degree neon telemetry arc gauges (charging halo + lightning bolt, `<= 20%` low warning,
 * and `Used / Total` RAM context), sculptural ON/OFF/disabled control plates, and app halo badges.
 */
object CockpitHudBitmapRenderer {

    private const val MAX_SYSTEM_WIDGET_RADIUS_DP = 28f
    private const val ARC_START_DEG = 135f
    private const val ARC_SWEEP_MAX_DEG = 270f
    /** Low battery turns amber at this percent (cleared at [Tokens.Cockpit.BATTERY_LOW_CLEAR_PERCENT]). */
    const val LOW_BATTERY_THRESHOLD = Tokens.Cockpit.BATTERY_LOW_ENTER_PERCENT
    const val HEAVY_DISCHARGE_THRESHOLD_MA = Tokens.Cockpit.BATTERY_HEAVY_DRAIN_ENTER_MA
    const val THERMAL_WARNING_THRESHOLD_TENTHS_C = Tokens.Cockpit.BATTERY_HOT_ENTER_TENTHS_C
    const val RAM_ALERT_THRESHOLD_PERCENT = Tokens.Cockpit.RAM_ALERT_ENTER_PERCENT
    private const val BYTES_PER_GB = 1024.0 * 1024.0 * 1024.0
    private const val MAX_GAUGE_CACHE_ENTRIES = 16

    /** Strict Android 17 RemoteViews per-gauge dimension and byte ceiling (128x128 ARGB_8888 = 64 KiB). */
    const val MAX_GAUGE_SIZE_PX = 128
    const val MAX_GAUGE_BITMAP_BYTES = MAX_GAUGE_SIZE_PX * MAX_GAUGE_SIZE_PX * 4

    private data class ArcGaugeCacheKey(
        val sizePx: Int,
        val percent: Int,
        val thresholdBand: GaugeThresholdBand,
        val valueText: String,
        val subLabel: String,
        val accentColorArgb: Int,
        val densityTenths: Int,
        val isCharging: Boolean,
        val showCenterText: Boolean = true,
    )

    private val gaugeCacheLock = Any()
    private val gaugeCache = object : LinkedHashMap<ArcGaugeCacheKey, Bitmap>(
        MAX_GAUGE_CACHE_ENTRIES + 1,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<ArcGaugeCacheKey, Bitmap>?,
        ): Boolean = size > MAX_GAUGE_CACHE_ENTRIES
    }

    internal var arcGaugeRedrawCountForTest: Int = 0
        private set

    internal fun resetArcGaugeCacheForTest() {
        synchronized(gaugeCacheLock) {
            gaugeCache.clear()
            arcGaugeRedrawCountForTest = 0
        }
    }

    /**
     * Which amber battery alerts are on. Each alert turns on at its enter value in
     * [Tokens.Cockpit] and, when [previous] says it was already on, stays on until its clear
     * value, so a reading that hovers at one line does not flicker. Heat is judged on its own,
     * charging or not; heavy drain and low charge only while the battery is not charging.
     */
    fun batteryAlerts(
        percent: Int,
        isCharging: Boolean = false,
        currentMilliAmps: Int? = null,
        temperatureTenthsC: Int? = null,
        previous: BatteryAlerts? = null,
    ): BatteryAlerts {
        val prev = previous ?: BatteryAlerts()
        val hot = temperatureTenthsC != null && (
            temperatureTenthsC >= Tokens.Cockpit.BATTERY_HOT_ENTER_TENTHS_C ||
                (prev.hot && temperatureTenthsC > Tokens.Cockpit.BATTERY_HOT_CLEAR_TENTHS_C)
            )
        val heavyDrain = !isCharging && currentMilliAmps != null && (
            currentMilliAmps <= Tokens.Cockpit.BATTERY_HEAVY_DRAIN_ENTER_MA ||
                (prev.heavyDrain && currentMilliAmps < Tokens.Cockpit.BATTERY_HEAVY_DRAIN_CLEAR_MA)
            )
        val low = !isCharging && percent in 0..100 && (
            percent <= Tokens.Cockpit.BATTERY_LOW_ENTER_PERCENT ||
                (prev.low && percent < Tokens.Cockpit.BATTERY_LOW_CLEAR_PERCENT)
            )
        return BatteryAlerts(hot = hot, heavyDrain = heavyDrain, low = low)
    }

    /**
     * The battery gauge band: amber for any alert (heat first, even while charging), charging
     * otherwise while plugged in, and neutral for normal drain. [alerts] carries latched alerts
     * from the last reading; without it only the enter values apply.
     */
    fun batteryThresholdBand(
        percent: Int,
        isCharging: Boolean = false,
        currentMilliAmps: Int? = null,
        temperatureTenthsC: Int? = null,
        alerts: BatteryAlerts? = null,
    ): GaugeThresholdBand {
        val a = alerts ?: batteryAlerts(percent, isCharging, currentMilliAmps, temperatureTenthsC)
        return when {
            a.hot -> GaugeThresholdBand.AMBER_WARN
            isCharging -> GaugeThresholdBand.CHARGING
            a.heavyDrain || a.low -> GaugeThresholdBand.AMBER_WARN
            else -> GaugeThresholdBand.HEALTHY
        }
    }

    fun batteryArcColor(
        percent: Int,
        isCharging: Boolean = false,
        currentMilliAmps: Int? = null,
        temperatureTenthsC: Int? = null,
        alerts: BatteryAlerts? = null,
    ): Color = bandColor(batteryThresholdBand(percent, isCharging, currentMilliAmps, temperatureTenthsC, alerts))

    /** Arc colour for a band: green while charging, neutral for normal drain, amber for any alert. */
    fun bandColor(band: GaugeThresholdBand): Color = when (band) {
        GaugeThresholdBand.CHARGING -> GlassPalette.HudEmerald
        GaugeThresholdBand.HEALTHY -> GlassPalette.HudBatteryNeutral
        GaugeThresholdBand.AMBER_WARN,
        GaugeThresholdBand.CRITICAL_LOW,
        GaugeThresholdBand.RAM_ELEVATED,
        GaugeThresholdBand.RAM_HIGH,
        -> GlassPalette.HudAmber
        GaugeThresholdBand.RAM_CYAN -> GlassPalette.HudElectricCyan
    }

    fun batterySubLabel(
        percent: Int,
        isCharging: Boolean = false,
        temperatureTenthsC: Int? = null,
        alerts: BatteryAlerts? = null,
    ): String {
        val a = alerts ?: batteryAlerts(percent, isCharging, null, temperatureTenthsC)
        return when {
            a.hot -> "HOT"
            isCharging -> "CHRG"
            a.low -> "LOW"
            else -> "BATT"
        }
    }

    /**
     * RAM alert: on when Android reports low memory or use reaches the enter value, and, when
     * [previous] says it was on, held until use falls to the clear value.
     */
    fun ramAlert(usedPercent: Int, lowMemory: Boolean = false, previous: Boolean? = null): Boolean =
        lowMemory ||
            usedPercent >= Tokens.Cockpit.RAM_ALERT_ENTER_PERCENT ||
            (previous == true && usedPercent > Tokens.Cockpit.RAM_ALERT_CLEAR_PERCENT)

    /** RAM gauge band: amber while the alert is on, cyan otherwise. Never red. */
    fun ramThresholdBand(usedPercent: Int, lowMemory: Boolean = false, alert: Boolean? = null): GaugeThresholdBand =
        if (alert ?: ramAlert(usedPercent, lowMemory)) GaugeThresholdBand.RAM_ELEVATED else GaugeThresholdBand.RAM_CYAN

    /** Band for a whole reading, using its latched alert when the reader set one. */
    fun ramThresholdBand(metric: RamHudMetric): GaugeThresholdBand =
        ramThresholdBand(ramUsedPercent(metric), metric.lowMemory, metric.alert)

    fun ramArcColor(usedPercent: Int, lowMemory: Boolean = false, alert: Boolean? = null): Color =
        bandColor(ramThresholdBand(usedPercent, lowMemory, alert))

    fun ramUsedPercent(metric: RamHudMetric): Int =
        metric.usedPercentText.removeSuffix("%").trim().toIntOrNull()
            ?: (metric.fraction * 100f).roundToInt().coerceIn(0, 100)

    fun formatRamHudMetric(availBytes: Long, totalBytes: Long): RamHudMetric {
        if (totalBytes <= 0L) {
            return RamHudMetric(
                freeGb = 0.0,
                usedGb = 0.0,
                totalGb = 0.0,
                fraction = 0f,
                valueText = "--",
                label = "RAM",
                usedPercentText = "--%",
                freeText = "-- free",
            )
        }
        val safeAvail = availBytes.coerceIn(0L, totalBytes)
        val rawTotalGb = totalBytes / BYTES_PER_GB
        val rawFreeGb = safeAvail / BYTES_PER_GB
        val rawUsedGb = (rawTotalGb - rawFreeGb).coerceAtLeast(0.0)
        val totalTenths = (rawTotalGb * 10.0).roundToInt().coerceAtLeast(1)
        val freeTenths = (rawFreeGb * 10.0).roundToInt().coerceIn(0, totalTenths)
        val usedTenths = (totalTenths - freeTenths).coerceAtLeast(0)
        val fraction = (rawUsedGb / rawTotalGb).toFloat().coerceIn(0.05f, 1f)
        val usedPercent = (rawUsedGb / rawTotalGb * 100.0).roundToInt().coerceIn(0, 100)
        val valueText = "%.1f/%.1fG".format(Locale.US, usedTenths / 10.0, totalTenths / 10.0)
        val freeText = "%.1fG free".format(Locale.US, freeTenths / 10.0)
        return RamHudMetric(
            freeGb = rawFreeGb,
            usedGb = rawUsedGb,
            totalGb = rawTotalGb,
            fraction = fraction,
            valueText = valueText,
            label = "RAM",
            usedPercentText = "$usedPercent%",
            freeText = freeText,
        )
    }

    fun renderShellBitmap(
        widthPx: Int,
        heightPx: Int,
        cornerRadiusDp: Float = 26f,
        density: Float = 2.5f,
    ): Bitmap = GlassWidgetStyle.renderSurfaceBitmap(
        widthPx = widthPx,
        heightPx = heightPx,
        cornerRadiusDp = cornerRadiusDp,
        density = density,
        level = GlassWidgetLevel.Shell,
    )

    fun renderArcGaugeBitmap(
        sizePx: Int,
        fraction: Float,
        valueText: String,
        subLabel: String,
        accentColor: Color,
        density: Float = 2.5f,
        isCharging: Boolean = false,
        thresholdBand: GaugeThresholdBand? = null,
        showCenterText: Boolean = true,
    ): Bitmap {
        val size = sizePx.coerceIn(48, MAX_GAUGE_SIZE_PX)
        val clampedFraction = fraction.coerceIn(0f, 1f)
        val percent = (clampedFraction * 100f).roundToInt().coerceIn(0, 100)
        val resolvedBand = thresholdBand ?: if (subLabel == "RAM") {
            ramThresholdBand(percent)
        } else {
            batteryThresholdBand(percent, isCharging)
        }
        val cacheKey = ArcGaugeCacheKey(
            sizePx = size,
            percent = percent,
            thresholdBand = resolvedBand,
            valueText = valueText,
            subLabel = subLabel,
            accentColorArgb = accentColor.toArgb(),
            densityTenths = (density * 10f).roundToInt(),
            isCharging = isCharging,
            showCenterText = showCenterText,
        )
        synchronized(gaugeCacheLock) {
            val cached = gaugeCache[cacheKey]
            if (cached != null && !cached.isRecycled) {
                return cached
            }
        }
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val strokePx = (4.6f * density).coerceIn(4f, size * 0.11f)
        val pad = strokePx * 1.45f
        val oval = RectF(pad, pad, size - pad, size - pad)
        val cx = size * 0.5f
        val cy = size * 0.5f

        // Dark recessed circular well.
        val wellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = GlassPalette.HudTrackRecessed.toArgb()
        }
        canvas.drawCircle(cx, cy, (size * 0.5f) - strokePx * 0.45f, wellPaint)

        // Glowing outer emerald charging halo ring when plugged in.
        if (isCharging) {
            val outerAuraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokePx * 1.15f
                color = GlassPalette.HudEmerald.copy(alpha = 0.28f).toArgb()
            }
            canvas.drawCircle(cx, cy, (size * 0.5f) - strokePx * 0.42f, outerAuraPaint)

            val haloRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.4f * density
                color = GlassPalette.HudEmerald.copy(alpha = 0.85f).toArgb()
            }
            canvas.drawCircle(cx, cy, (size * 0.5f) - 1.1f * density, haloRingPaint)
        } else {
            // Outer dim concentric border on the well.
            val wellEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 0.8f * density
                color = GlassPalette.HudRimBottom.toArgb()
            }
            canvas.drawCircle(cx, cy, (size * 0.5f) - strokePx * 0.5f, wellEdgePaint)
        }

        // 270-degree recessed track.
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokePx
            strokeCap = Paint.Cap.ROUND
            color = GlassPalette.HudTrackRing.toArgb()
        }
        canvas.drawArc(oval, ARC_START_DEG, ARC_SWEEP_MAX_DEG, false, trackPaint)

        val sweep = ARC_SWEEP_MAX_DEG * clampedFraction
        if (sweep > 0.5f) {
            val accentArgb = accentColor.toArgb()
            val haloArgb = accentColor.copy(alpha = 0.24f).toArgb()
            val softBloomArgb = accentColor.copy(alpha = 0.45f).toArgb()

            val outerBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokePx * 2.1f
                strokeCap = Paint.Cap.ROUND
                color = haloArgb
            }
            canvas.drawArc(oval, ARC_START_DEG, sweep, false, outerBloomPaint)

            val midBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokePx * 1.35f
                strokeCap = Paint.Cap.ROUND
                color = softBloomArgb
            }
            canvas.drawArc(oval, ARC_START_DEG, sweep, false, midBloomPaint)

            val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokePx
                strokeCap = Paint.Cap.ROUND
                color = accentArgb
            }
            canvas.drawArc(oval, ARC_START_DEG, sweep, false, arcPaint)

            // Glowing tip highlight dot on the active arc end.
            val endAngleRad = Math.toRadians((ARC_START_DEG + sweep).toDouble())
            val arcRadius = oval.width() * 0.5f
            val tipX = (cx + arcRadius * cos(endAngleRad)).toFloat()
            val tipY = (cy + arcRadius * sin(endAngleRad)).toFloat()
            val tipGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = GlassPalette.HudGaugeTextPrimary.copy(alpha = 0.92f).toArgb()
            }
            canvas.drawCircle(tipX, tipY, strokePx * 0.34f, tipGlow)
        }

        if (showCenterText) {
            // Crisp lightning bolt icon inside the upper-center when charging.
            if (isCharging) {
                drawChargingBolt(canvas = canvas, cx = cx, cy = cy - size * 0.20f, boltHeight = size * 0.15f)
            }

            // Centered metric value (tabular figures) strictly bounded inside the inner diameter of
            // the arc stroke so text never touches or clips against the ring.
            val innerDiameter = (oval.width() - strokePx).coerceAtLeast(size * 0.45f)
            val maxTextWidth = innerDiameter * 0.72f
            val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = GlassPalette.HudGaugeTextPrimary.toArgb()
                textAlign = Paint.Align.CENTER
                textSize = if (isCharging) size * 0.195f else size * 0.22f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                fontFeatureSettings = "tnum"
            }
            val measuredVal = valuePaint.measureText(valueText)
            if (measuredVal > maxTextWidth && measuredVal > 0f) {
                valuePaint.textSize = (valuePaint.textSize * (maxTextWidth / measuredVal))
                    .coerceAtLeast(size * 0.12f)
            }
            val valueFm = valuePaint.fontMetrics
            val valueBaseline = if (isCharging) {
                cy - (valueFm.ascent + valueFm.descent) * 0.45f + size * 0.03f
            } else {
                cy - (valueFm.ascent + valueFm.descent) * 0.45f - size * 0.03f
            }
            canvas.drawText(valueText, cx, valueBaseline, valuePaint)

            // Compact sub-label ("CHRG", "LOW", "BATT", or "RAM") centred inside the 90-degree bottom
            // opening of the 270-degree arc so it never touches the arc caps or clips at the bottom.
            val labelMaxWidth = innerDiameter * 0.56f
            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentColor.toArgb()
                textAlign = Paint.Align.CENTER
                textSize = size * 0.125f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                fontFeatureSettings = "tnum"
                letterSpacing = 0.03f
            }
            val measuredLabel = labelPaint.measureText(subLabel)
            if (measuredLabel > labelMaxWidth && measuredLabel > 0f) {
                labelPaint.textSize = (labelPaint.textSize * (labelMaxWidth / measuredLabel))
                    .coerceAtLeast(size * 0.085f)
            }
            canvas.drawText(subLabel, cx, cy + oval.height() * 0.36f, labelPaint)
        } else if (isCharging) {
            // Arc-only accessible ring mode: show centered bolt while percentages render as native sp TextViews.
            drawChargingBolt(canvas = canvas, cx = cx, cy = cy, boltHeight = size * 0.34f)
        }
        synchronized(gaugeCacheLock) {
            gaugeCache[cacheKey] = bitmap
            arcGaugeRedrawCountForTest++
        }
        return bitmap
    }

    private fun drawChargingBolt(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        boltHeight: Float,
    ) {
        val halfH = boltHeight * 0.5f
        val halfW = boltHeight * 0.36f
        val path = Path().apply {
            moveTo(cx + halfW * 0.18f, cy - halfH)
            lineTo(cx - halfW, cy + halfH * 0.08f)
            lineTo(cx - halfW * 0.08f, cy + halfH * 0.08f)
            lineTo(cx - halfW * 0.22f, cy + halfH)
            lineTo(cx + halfW, cy - halfH * 0.10f)
            lineTo(cx + halfW * 0.08f, cy - halfH * 0.10f)
            close()
        }
        val boltGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (boltHeight * 0.18f).coerceAtLeast(1.5f)
            strokeJoin = Paint.Join.ROUND
            color = GlassPalette.HudEmerald.copy(alpha = 0.45f).toArgb()
        }
        canvas.drawPath(path, boltGlowPaint)

        val boltFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = GlassPalette.HudEmerald.toArgb()
        }
        canvas.drawPath(path, boltFillPaint)
    }

    fun renderControlTileBitmap(
        widthPx: Int,
        heightPx: Int,
        cornerRadiusDp: Float = 16f,
        active: Boolean,
        accentColor: Color,
        density: Float = 2.5f,
        enabled: Boolean = true,
    ): Bitmap = GlassWidgetStyle.renderSurfaceBitmap(
        widthPx = widthPx,
        heightPx = heightPx,
        cornerRadiusDp = cornerRadiusDp,
        density = density,
        level = GlassWidgetLevel.Tile,
        accentColor = accentColor,
        active = active,
        enabled = enabled,
    )

    fun renderStatusPillBitmap(
        widthPx: Int,
        heightPx: Int,
        active: Boolean,
        accentColor: Color,
        density: Float = 2.5f,
    ): Bitmap = GlassWidgetStyle.renderSurfaceBitmap(
        widthPx = widthPx,
        heightPx = heightPx,
        cornerRadiusDp = 14f,
        density = density,
        level = GlassWidgetLevel.StatusPill,
        accentColor = accentColor,
        active = active,
        enabled = true,
    )

    fun renderDockTrayBitmap(
        widthPx: Int,
        heightPx: Int,
        cornerRadiusDp: Float = 18f,
        density: Float = 2.5f,
    ): Bitmap = GlassWidgetStyle.renderSurfaceBitmap(
        widthPx = widthPx,
        heightPx = heightPx,
        cornerRadiusDp = cornerRadiusDp,
        density = density,
        level = GlassWidgetLevel.Dock,
    )

    fun renderAppHaloBitmap(
        sizePx: Int,
        appIcon: Bitmap?,
        accentColor: Color = GlassPalette.HudElectricCyan,
        density: Float = 2.5f,
        fallbackLabel: String = "",
    ): Bitmap {
        val size = sizePx.coerceAtLeast(32)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = size * 0.5f
        val cy = size * 0.5f
        val outerR = size * 0.48f

        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = RadialGradient(
                cx,
                cy,
                outerR,
                intArrayOf(
                    accentColor.copy(alpha = 0.24f).toArgb(),
                    GlassPalette.HudTileRecessed.toArgb(),
                ),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(cx, cy, outerR, haloPaint)

        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
            color = GlassPalette.HudRimTop.toArgb()
        }
        canvas.drawCircle(cx, cy, outerR - 0.5f * density, rimPaint)

        if (appIcon != null && !appIcon.isRecycled) {
            val iconMargin = size * 0.2f
            val dst = RectF(iconMargin, iconMargin, size - iconMargin, size - iconMargin)
            val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(appIcon, null, dst, bmpPaint)
        } else {
            val initial = fallbackLabel.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "A"
            val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentColor.toArgb()
                textAlign = Paint.Align.CENTER
                textSize = size * 0.44f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val fm = glyphPaint.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(initial, cx, baseline, glyphPaint)
        }
        return bitmap
    }
}
