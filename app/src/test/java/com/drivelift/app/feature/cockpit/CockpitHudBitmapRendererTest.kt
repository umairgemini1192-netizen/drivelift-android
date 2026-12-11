package com.drivelift.app.feature.cockpit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import com.drivelift.app.feature.cockpit.widget.CockpitHudBitmapRenderer
import com.drivelift.app.feature.cockpit.widget.GaugeThresholdBand
import com.drivelift.app.ui.GlassPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CockpitHudBitmapRendererTest {

    @Test
    fun batteryAndRamArcColorsFollowSemanticThresholdsAndThermalAndDischargeWarnings() {
        // Charging is green unless the battery is hot (>= 39.0 C), which is amber even while charging.
        assertEquals(GlassPalette.HudEmerald, CockpitHudBitmapRenderer.batteryArcColor(12, isCharging = true))
        assertEquals(GlassPalette.HudAmber, CockpitHudBitmapRenderer.batteryArcColor(80, isCharging = true, temperatureTenthsC = 390))
        assertEquals(GlassPalette.HudEmerald, CockpitHudBitmapRenderer.batteryArcColor(80, isCharging = true, temperatureTenthsC = 389))

        // Normal drain is neutral; amber at <= 20 %, at <= -1000 mA, or when hot. Never red.
        assertEquals(GlassPalette.HudBatteryNeutral, CockpitHudBitmapRenderer.batteryArcColor(100))
        assertEquals(GlassPalette.HudBatteryNeutral, CockpitHudBitmapRenderer.batteryArcColor(26, currentMilliAmps = -500))
        assertEquals(GlassPalette.HudBatteryNeutral, CockpitHudBitmapRenderer.batteryArcColor(21))
        assertEquals(GlassPalette.HudAmber, CockpitHudBitmapRenderer.batteryArcColor(20))
        assertEquals(GlassPalette.HudAmber, CockpitHudBitmapRenderer.batteryArcColor(1))
        assertEquals(GlassPalette.HudBatteryNeutral, CockpitHudBitmapRenderer.batteryArcColor(65, currentMilliAmps = -999))
        assertEquals(GlassPalette.HudAmber, CockpitHudBitmapRenderer.batteryArcColor(65, currentMilliAmps = -1000))
        assertEquals(GlassPalette.HudAmber, CockpitHudBitmapRenderer.batteryArcColor(70, temperatureTenthsC = 425))
        assertNotEquals(GlassPalette.HudCoral, CockpitHudBitmapRenderer.batteryArcColor(1, temperatureTenthsC = 480))

        // Sub-labels reflect CHRG, HOT, LOW, BATT accurately.
        assertEquals("CHRG", CockpitHudBitmapRenderer.batterySubLabel(18, isCharging = true))
        assertEquals("HOT", CockpitHudBitmapRenderer.batterySubLabel(80, isCharging = true, temperatureTenthsC = 420))
        assertEquals("LOW", CockpitHudBitmapRenderer.batterySubLabel(15, isCharging = false))
        assertEquals("BATT", CockpitHudBitmapRenderer.batterySubLabel(25, isCharging = false))

        // RAM: cyan below 93 %, amber at >= 93 % or when Android reports low memory. Never red.
        assertEquals(GlassPalette.HudElectricCyan, CockpitHudBitmapRenderer.ramArcColor(74))
        assertEquals(GlassPalette.HudElectricCyan, CockpitHudBitmapRenderer.ramArcColor(92))
        assertEquals(GlassPalette.HudAmber, CockpitHudBitmapRenderer.ramArcColor(93))
        assertEquals(GlassPalette.HudAmber, CockpitHudBitmapRenderer.ramArcColor(100))
        assertEquals(GlassPalette.HudAmber, CockpitHudBitmapRenderer.ramArcColor(40, lowMemory = true))
    }

    @Test
    fun batteryAlertsHoldUntilTheirClearValues() {
        val hot = CockpitHudBitmapRenderer.batteryAlerts(50, temperatureTenthsC = 390)
        assertTrue(hot.hot)
        assertTrue(CockpitHudBitmapRenderer.batteryAlerts(50, temperatureTenthsC = 361, previous = hot).hot)
        assertEquals(false, CockpitHudBitmapRenderer.batteryAlerts(50, temperatureTenthsC = 360, previous = hot).hot)
        assertEquals(false, CockpitHudBitmapRenderer.batteryAlerts(50, temperatureTenthsC = 385).hot)

        val drain = CockpitHudBitmapRenderer.batteryAlerts(50, currentMilliAmps = -1000)
        assertTrue(drain.heavyDrain)
        assertTrue(CockpitHudBitmapRenderer.batteryAlerts(50, currentMilliAmps = -801, previous = drain).heavyDrain)
        assertEquals(false, CockpitHudBitmapRenderer.batteryAlerts(50, currentMilliAmps = -800, previous = drain).heavyDrain)
        assertEquals(false, CockpitHudBitmapRenderer.batteryAlerts(50, isCharging = true, currentMilliAmps = -1200).heavyDrain)

        val low = CockpitHudBitmapRenderer.batteryAlerts(20)
        assertTrue(low.low)
        assertTrue(CockpitHudBitmapRenderer.batteryAlerts(22, previous = low).low)
        assertEquals(false, CockpitHudBitmapRenderer.batteryAlerts(23, previous = low).low)
        assertEquals(false, CockpitHudBitmapRenderer.batteryAlerts(22).low)

        assertTrue(CockpitHudBitmapRenderer.ramAlert(90, previous = true))
        assertEquals(false, CockpitHudBitmapRenderer.ramAlert(88, previous = true))
        assertEquals(false, CockpitHudBitmapRenderer.ramAlert(90, previous = false))
        assertEquals(GaugeThresholdBand.RAM_ELEVATED, CockpitHudBitmapRenderer.ramThresholdBand(90, alert = true))
    }

    @Test
    fun shellBitmapRespectsDimensionsAndHasNonTransparentCenter() {
        val bmp = CockpitHudBitmapRenderer.renderShellBitmap(
            widthPx = 680,
            heightPx = 440,
            cornerRadiusDp = 26f,
            density = 2f,
        )
        assertEquals(680, bmp.width)
        assertEquals(440, bmp.height)
        val centerPixel = bmp.getPixel(340, 220)
        assertTrue(((centerPixel ushr 24) and 0xFF) > 150)
    }

    @Test
    fun arcGaugeBitmapRendersChargingHaloBoltLowStateAndUsedOverTotalRam() {
        val normalBatt = CockpitHudBitmapRenderer.renderArcGaugeBitmap(
            sizePx = 128,
            fraction = 0.84f,
            valueText = "84%",
            subLabel = "BATT",
            accentColor = CockpitHudBitmapRenderer.batteryArcColor(84, isCharging = false),
            density = 2f,
            isCharging = false,
        )
        val chargingBatt = CockpitHudBitmapRenderer.renderArcGaugeBitmap(
            sizePx = 128,
            fraction = 0.84f,
            valueText = "84%",
            subLabel = "CHRG",
            accentColor = CockpitHudBitmapRenderer.batteryArcColor(84, isCharging = true),
            density = 2f,
            isCharging = true,
        )
        val lowBatt = CockpitHudBitmapRenderer.renderArcGaugeBitmap(
            sizePx = 128,
            fraction = 0.18f,
            valueText = "18%",
            subLabel = "LOW",
            accentColor = CockpitHudBitmapRenderer.batteryArcColor(18, isCharging = false),
            density = 2f,
            isCharging = false,
        )
        val ramMetric = CockpitHudBitmapRenderer.formatRamHudMetric(
            availBytes = (1.5 * 1024 * 1024 * 1024).toLong(),
            totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
        )
        assertEquals("10.5/12.0G", ramMetric.valueText)
        assertEquals("RAM", ramMetric.label)
        assertEquals("88%", ramMetric.usedPercentText)
        assertEquals("1.5G free", ramMetric.freeText)

        val ramBmp = CockpitHudBitmapRenderer.renderArcGaugeBitmap(
            sizePx = 128,
            fraction = ramMetric.fraction,
            valueText = ramMetric.usedPercentText,
            subLabel = ramMetric.label,
            accentColor = GlassPalette.HudElectricCyan,
            density = 2f,
        )
        assertEquals(128, normalBatt.width)
        assertEquals(128, chargingBatt.width)
        assertEquals(128, lowBatt.width)
        assertEquals(128, ramBmp.width)
        // Outer halo pixel on charging battery gauge differs from non-charging.
        assertNotEquals(normalBatt.getPixel(64, 2), chargingBatt.getPixel(64, 2))
        assertTrue(((lowBmpAlpha(lowBatt)) > 0))
        assertTrue(((ramBmp.getPixel(64, 64) ushr 24) and 0xFF) > 0)
    }

    private fun lowBmpAlpha(bmp: Bitmap): Int = (bmp.getPixel(64, 64) ushr 24) and 0xFF

    @Test
    fun controlTilePlatesVisiblyDifferBetweenActiveInactiveAndDisabledStates() {
        val offPlate = CockpitHudBitmapRenderer.renderControlTileBitmap(
            widthPx = 200,
            heightPx = 96,
            active = false,
            accentColor = GlassPalette.HudElectricCyan,
            density = 2f,
            enabled = true,
        )
        val onPlate = CockpitHudBitmapRenderer.renderControlTileBitmap(
            widthPx = 200,
            heightPx = 96,
            active = true,
            accentColor = GlassPalette.HudElectricCyan,
            density = 2f,
            enabled = true,
        )
        val disabledPlate = CockpitHudBitmapRenderer.renderControlTileBitmap(
            widthPx = 200,
            heightPx = 96,
            active = false,
            accentColor = GlassPalette.HudAmber,
            density = 2f,
            enabled = false,
        )
        assertNotEquals(offPlate.getPixel(100, 48), onPlate.getPixel(100, 48))
        assertNotEquals(offPlate.getPixel(100, 2), onPlate.getPixel(100, 2))
        assertNotEquals(offPlate.getPixel(100, 48), disabledPlate.getPixel(100, 48))
    }

    @Test
    fun appHaloBitmapCompositesAppIconSafely() {
        val icon = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply {
            val canvas = Canvas(this)
            canvas.drawCircle(24f, 24f, 20f, Paint().apply { color = android.graphics.Color.CYAN })
        }
        val halo = CockpitHudBitmapRenderer.renderAppHaloBitmap(
            sizePx = 64,
            appIcon = icon,
            accentColor = GlassPalette.HudElectricCyan,
            density = 2f,
        )
        assertEquals(64, halo.width)
        assertEquals(64, halo.height)
        assertTrue(((halo.getPixel(32, 32) ushr 24) and 0xFF) > 0)
    }

    @Test
    fun ramFormatterKeepsConsistentOneDecimalPrecisionFromSingleSnapshot() {
        val bytesPerGb = 1024.0 * 1024.0 * 1024.0
        val metric = CockpitHudBitmapRenderer.formatRamHudMetric(
            availBytes = (3.46 * bytesPerGb).toLong(),
            totalBytes = (11.46 * bytesPerGb).toLong(),
        )
        assertEquals("8.0/11.5G", metric.valueText)
        assertEquals("3.5G free", metric.freeText)
        val parts = metric.valueText.removeSuffix("G").split("/")
        val usedDisplayed = parts[0].toDouble()
        val totalDisplayed = parts[1].toDouble()
        val freeDisplayed = metric.freeText.removeSuffix("G free").toDouble()
        assertEquals(totalDisplayed, usedDisplayed + freeDisplayed, 0.001)
    }

    @Test
    fun arcGaugeRendererEnforcesStrictByteBudgetAndSkipsRedrawWhenPercentAndBandUnchanged() {
        CockpitHudBitmapRenderer.resetArcGaugeCacheForTest()

        // Oversized input clamps to MAX_GAUGE_SIZE_PX and stays within MAX_GAUGE_BITMAP_BYTES (64 KiB).
        val first = CockpitHudBitmapRenderer.renderArcGaugeBitmap(
            sizePx = 512,
            fraction = 0.72f,
            valueText = "72%",
            subLabel = "BATT",
            accentColor = CockpitHudBitmapRenderer.batteryArcColor(72, isCharging = false),
            density = 2f,
            isCharging = false,
        )
        assertEquals(CockpitHudBitmapRenderer.MAX_GAUGE_SIZE_PX, first.width)
        assertEquals(CockpitHudBitmapRenderer.MAX_GAUGE_SIZE_PX, first.height)
        assertEquals(Bitmap.Config.ARGB_8888, first.config)
        assertTrue(first.allocationByteCount <= CockpitHudBitmapRenderer.MAX_GAUGE_BITMAP_BYTES)
        assertEquals(1, CockpitHudBitmapRenderer.arcGaugeRedrawCountForTest)

        // Repeating with identical integer % (0.722f -> 72%) and threshold band reuses cached bitmap with zero redraw.
        val reused = CockpitHudBitmapRenderer.renderArcGaugeBitmap(
            sizePx = 512,
            fraction = 0.722f,
            valueText = "72%",
            subLabel = "BATT",
            accentColor = CockpitHudBitmapRenderer.batteryArcColor(72, isCharging = false),
            density = 2f,
            isCharging = false,
            thresholdBand = GaugeThresholdBand.HEALTHY,
        )
        assertSame(first, reused)
        assertEquals(1, CockpitHudBitmapRenderer.arcGaugeRedrawCountForTest)

        // Changing threshold band at the SAME integer % (e.g. heavy discharge amber at 72%) invalidates cache and redraws.
        val heavyDischargeAtSamePct = CockpitHudBitmapRenderer.renderArcGaugeBitmap(
            sizePx = 512,
            fraction = 0.72f,
            valueText = "72%",
            subLabel = "BATT",
            accentColor = CockpitHudBitmapRenderer.batteryArcColor(72, currentMilliAmps = -1050),
            density = 2f,
            isCharging = false,
            thresholdBand = GaugeThresholdBand.AMBER_WARN,
        )
        assertNotSame(first, heavyDischargeAtSamePct)
        assertEquals(Bitmap.Config.ARGB_8888, heavyDischargeAtSamePct.config)
        assertTrue(heavyDischargeAtSamePct.allocationByteCount <= CockpitHudBitmapRenderer.MAX_GAUGE_BITMAP_BYTES)
        assertEquals(2, CockpitHudBitmapRenderer.arcGaugeRedrawCountForTest)

        // Changing threshold band or integer % forces a fresh bitmap draw.
        val lowBand = CockpitHudBitmapRenderer.renderArcGaugeBitmap(
            sizePx = 128,
            fraction = 0.15f,
            valueText = "15%",
            subLabel = "LOW",
            accentColor = CockpitHudBitmapRenderer.batteryArcColor(15, isCharging = false),
            density = 2f,
            isCharging = false,
        )
        assertNotSame(first, lowBand)
        assertEquals(3, CockpitHudBitmapRenderer.arcGaugeRedrawCountForTest)

        // Arc-only mode (showCenterText = false) caches separately and stays within byte budget.
        val arcOnly = CockpitHudBitmapRenderer.renderArcGaugeBitmap(
            sizePx = 512,
            fraction = 0.72f,
            valueText = "72%",
            subLabel = "BATT",
            accentColor = CockpitHudBitmapRenderer.batteryArcColor(72, isCharging = false),
            density = 2f,
            isCharging = false,
            thresholdBand = GaugeThresholdBand.HEALTHY,
            showCenterText = false,
        )
        assertNotSame(first, arcOnly)
        assertEquals(CockpitHudBitmapRenderer.MAX_GAUGE_SIZE_PX, arcOnly.width)
        assertEquals(CockpitHudBitmapRenderer.MAX_GAUGE_SIZE_PX, arcOnly.height)
        assertEquals(Bitmap.Config.ARGB_8888, arcOnly.config)
        assertTrue(arcOnly.allocationByteCount <= CockpitHudBitmapRenderer.MAX_GAUGE_BITMAP_BYTES)
        assertEquals(4, CockpitHudBitmapRenderer.arcGaugeRedrawCountForTest)
    }
}
