package com.drivelift.app.feature.cockpit

import androidx.compose.ui.graphics.Color
import com.drivelift.app.R
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkKind
import com.drivelift.app.feature.cockpit.ui.IdlePillLayoutMath
import com.drivelift.app.feature.cockpit.ui.IdleSpeedDisplayMode
import com.drivelift.app.feature.cockpit.ui.IdleWifiIndicatorModel
import com.drivelift.app.feature.cockpit.ui.computeSafePillMaxWidthDp
import com.drivelift.app.feature.cockpit.widget.SignalQuality
import com.drivelift.app.feature.cockpit.widget.WifiSignal
import com.drivelift.app.feature.cockpit.widget.WifiSignalState
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.Tokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Island Wi-Fi signal: the island lights the widget's arcs, uses its colours and shows the dBm
 * figure, and the figure never pushes the live speeds out of the collapsed pill.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CockpitIslandWifiSignalTest {

    private fun connected(rssi: Int?) = WifiSignal(WifiSignalState.CONNECTED, rssi)

    // ---- indicator model (same thresholds as the widget signal chip) ----

    @Test
    fun goodFairAndWeakReadingsLightThreeTwoAndOneArcs() {
        val good = IdleWifiIndicatorModel.from(IdleNetworkKind.WIFI, connected(-55))
        assertNotNull(good)
        assertEquals(3, good!!.arcs)
        assertEquals(SignalQuality.GOOD, good.quality)
        assertEquals(-55, good.rssiDbm)

        val fair = IdleWifiIndicatorModel.from(IdleNetworkKind.WIFI, connected(-65))!!
        assertEquals(2, fair.arcs)
        assertEquals(SignalQuality.FAIR, fair.quality)

        val weak = IdleWifiIndicatorModel.from(IdleNetworkKind.WIFI, connected(-75))!!
        assertEquals(1, weak.arcs)
        assertEquals(SignalQuality.WEAK, weak.quality)
    }

    @Test
    fun thresholdEdgesMatchTheWidget() {
        assertEquals(SignalQuality.GOOD, IdleWifiIndicatorModel.from(IdleNetworkKind.WIFI, connected(-60))!!.quality)
        assertEquals(SignalQuality.FAIR, IdleWifiIndicatorModel.from(IdleNetworkKind.WIFI, connected(-61))!!.quality)
        assertEquals(SignalQuality.FAIR, IdleWifiIndicatorModel.from(IdleNetworkKind.WIFI, connected(-70))!!.quality)
        assertEquals(SignalQuality.WEAK, IdleWifiIndicatorModel.from(IdleNetworkKind.WIFI, connected(-71))!!.quality)
    }

    @Test
    fun noIndicatorWithoutAValidWifiReading() {
        assertNull(IdleWifiIndicatorModel.from(IdleNetworkKind.CELLULAR, connected(-55)))
        assertNull(IdleWifiIndicatorModel.from(IdleNetworkKind.OFFLINE, connected(-55)))
        assertNull(IdleWifiIndicatorModel.from(IdleNetworkKind.WIFI, null))
        assertNull(IdleWifiIndicatorModel.from(IdleNetworkKind.WIFI, connected(null)))
        assertNull(IdleWifiIndicatorModel.from(IdleNetworkKind.WIFI, connected(-127)))
        assertNull(IdleWifiIndicatorModel.from(IdleNetworkKind.WIFI, connected(0)))
        assertNull(IdleWifiIndicatorModel.from(IdleNetworkKind.WIFI, WifiSignal(WifiSignalState.NOT_CONNECTED, -55)))
        assertNull(IdleWifiIndicatorModel.from(IdleNetworkKind.WIFI, WifiSignal(WifiSignalState.OFF, null)))
        assertNull(IdleWifiIndicatorModel.from(IdleNetworkKind.WIFI, WifiSignal(WifiSignalState.UNAVAILABLE, null)))
    }

    @Test
    fun textsShowTheFigureTheUnitAndTheSpokenForm() {
        val fair = IdleWifiIndicatorModel.from(IdleNetworkKind.WIFI, connected(-65))!!
        assertEquals("-65", fair.figureText)
        assertEquals("-65 dBm", fair.dbmText)
        assertEquals("Wi-Fi signal fair, -65 dBm", fair.contentDescription)
        assertEquals("Wi-Fi · -65 dBm", IdleWifiIndicatorModel.expandedLabel("Wi-Fi", fair))
        assertEquals("Wi-Fi", IdleWifiIndicatorModel.expandedLabel("Wi-Fi", null))
        assertEquals("LTE", IdleWifiIndicatorModel.expandedLabel("LTE", null))
    }

    @Test
    fun arcsUseTheWidgetDrawablesAndColours() {
        assertEquals(R.drawable.ic_cockpit_wifi_arcs_0, IdleWifiIndicatorModel.arcsDrawable(0))
        assertEquals(R.drawable.ic_cockpit_wifi_arcs_1, IdleWifiIndicatorModel.arcsDrawable(1))
        assertEquals(R.drawable.ic_cockpit_wifi_arcs_2, IdleWifiIndicatorModel.arcsDrawable(2))
        assertEquals(R.drawable.ic_cockpit_wifi_arcs_3, IdleWifiIndicatorModel.arcsDrawable(3))
        assertEquals(R.drawable.ic_cockpit_wifi_arcs_3, IdleWifiIndicatorModel.arcsDrawable(9))
        assertEquals(R.drawable.ic_cockpit_wifi_arcs_0, IdleWifiIndicatorModel.arcsDrawable(-1))

        val fallback = Color.Magenta
        assertEquals(GlassPalette.HudEmerald, IdleWifiIndicatorModel.arcsColor(SignalQuality.GOOD, fallback))
        assertEquals(GlassPalette.HudAmber, IdleWifiIndicatorModel.arcsColor(SignalQuality.FAIR, fallback))
        assertEquals(GlassPalette.HudSignalWeak, IdleWifiIndicatorModel.arcsColor(SignalQuality.WEAK, fallback))
        assertEquals(fallback, IdleWifiIndicatorModel.arcsColor(SignalQuality.NONE, fallback))
    }

    // ---- collapsed pill layout with the dBm figure (Pixel 8 Pro: 200dp content, 34dp cutout) ----

    private fun pixel8Pro(delta: Float, fontScale: Float, withSpeeds: Boolean, minLabel: Float) =
        IdlePillLayoutMath.compute(
            maxContentWidthDp = 200f,
            minContentWidthDp = 124f,
            measuredCutoutWidthDp = 34f,
            cutoutWidthDeltaDp = delta,
            hasUploadTraffic = withSpeeds,
            hasDownloadTraffic = withSpeeds,
            uploadBytesPerSec = if (withSpeeds) 12_000L else 0L,
            downloadBytesPerSec = if (withSpeeds) 1_400_000L else 0L,
            fontScale = fontScale,
            minLabelWidthDp = minLabel,
        )

    private val figure = IdlePillLayoutMath.signalFigureWidthDp("-65")

    @Test
    fun signalFigureIsNarrowerThanTheCompactWord() {
        assertEquals(18f, figure, 0.01f)
        assertTrue(figure < Tokens.Cockpit.IdleCompactLabelWidth.value)
    }

    @Test
    fun figureFitsBesideTheArcsAtEveryFontScaleWithTheDefaultCutout() {
        for (scale in listOf(1.0f, 1.3f, 1.5f)) {
            for (withSpeeds in listOf(false, true)) {
                val layout = pixel8Pro(delta = 0f, fontScale = scale, withSpeeds = withSpeeds, minLabel = figure)
                assertTrue("icon at $scale speeds=$withSpeeds", layout.showConnectionIcon)
                assertTrue("figure at $scale speeds=$withSpeeds", layout.showConnectionLabel)
                assertTrue(layout.totalContentWidthDp <= 200.01f)
                val expected = if (withSpeeds) IdleSpeedDisplayMode.BOTH else IdleSpeedDisplayMode.NONE
                assertEquals(expected, layout.speedDisplayMode)
            }
        }
    }

    @Test
    fun figureStillFitsOnAWiderCutoutWhereTheWordWouldBeDropped() {
        val withFigure = pixel8Pro(delta = 60f, fontScale = 1.0f, withSpeeds = true, minLabel = figure)
        assertTrue(withFigure.showConnectionIcon)
        assertTrue(withFigure.showConnectionLabel)
        assertEquals(IdleSpeedDisplayMode.BOTH, withFigure.speedDisplayMode)

        val withWord = pixel8Pro(
            delta = 60f,
            fontScale = 1.0f,
            withSpeeds = true,
            minLabel = Tokens.Cockpit.IdleCompactLabelWidth.value,
        )
        assertFalse(withWord.showConnectionLabel)
    }

    @Test
    fun onAWideCutoutAtLargeTextTheFigureGoesFirstAndBothSpeedsStay() {
        val layout = pixel8Pro(delta = 60f, fontScale = 1.5f, withSpeeds = true, minLabel = figure)
        assertTrue(layout.showConnectionIcon)
        assertFalse(layout.showConnectionLabel)
        assertEquals(IdleSpeedDisplayMode.BOTH, layout.speedDisplayMode)
    }

    @Test
    fun idleWideCalibrationKeepsTheArcsBesideTheFigure() {
        // Phone test of preview.65: with a wide cutout calibration and larger text the idle pill
        // showed the dBm number alone. The gap now gives back its side padding first.
        val layout = pixel8Pro(delta = 60f, fontScale = 1.3f, withSpeeds = false, minLabel = figure)
        assertTrue(layout.showConnectionIcon)
        assertTrue(layout.showConnectionLabel)
        assertTrue("gap ${layout.centerGapDp} enters the cutout", layout.centerGapDp >= 34f + 60f + (Tokens.Tiny.value * 2f) - 0.01f)
        assertTrue(layout.centerGapDp < IdlePillLayoutMath.computeCenterGapDp(34f, 60f))
        assertTrue(layout.totalContentWidthDp <= 200.01f)
    }

    @Test
    fun idleWideCalibrationAtLargestTextStillDrawsArcsWithTheTightGap() {
        val layout = pixel8Pro(delta = 60f, fontScale = 1.5f, withSpeeds = false, minLabel = figure)
        assertFalse(layout.showConnectionLabel)
        assertTrue(layout.showConnectionIcon)
        assertTrue(IdlePillLayoutMath.arcsBesideFigureFits(layout.leftContentWidthDp, "-65", 1.5f))
        assertTrue(layout.centerGapDp >= 34f + 60f + (Tokens.Tiny.value * 2f) - 0.01f)
    }

    @Test
    fun idleDefaultCutoutKeepsItsFullGap() {
        val layout = pixel8Pro(delta = 0f, fontScale = 1.0f, withSpeeds = false, minLabel = figure)
        assertEquals(IdlePillLayoutMath.computeCenterGapDp(34f, 0f), layout.centerGapDp, 0.01f)
    }

    @Test
    fun arcsBesideFigureNeedsTheIconTheTightGapAndTheFigure() {
        val need = Tokens.IconSmall.value + Tokens.GridGap.value + IdlePillLayoutMath.signalFigureWidthDp("-64")
        assertTrue(IdlePillLayoutMath.arcsBesideFigureFits(need, "-64"))
        assertFalse(IdlePillLayoutMath.arcsBesideFigureFits(need - 1f, "-64"))
    }

    @Test
    fun defaultMinimumLabelWidthIsUnchanged() {
        val explicit = pixel8Pro(
            delta = 60f,
            fontScale = 1.0f,
            withSpeeds = true,
            minLabel = Tokens.Cockpit.IdleCompactLabelWidth.value,
        )
        val implicit = IdlePillLayoutMath.compute(
            maxContentWidthDp = 200f,
            minContentWidthDp = 124f,
            measuredCutoutWidthDp = 34f,
            cutoutWidthDeltaDp = 60f,
            hasUploadTraffic = true,
            hasDownloadTraffic = true,
            uploadBytesPerSec = 12_000L,
            downloadBytesPerSec = 1_400_000L,
            fontScale = 1.0f,
        )
        assertEquals(explicit, implicit)
    }

    // ---- PR-3: arcs and signal always beside the live speeds (owner request, 12 December 2026) ----

    private fun withArcs(base: com.drivelift.app.feature.cockpit.ui.IdlePillZoneLayout, max: Float, scale: Float) =
        IdlePillLayoutMath.ensureLeftRoom(
            layout = base,
            needDp = IdlePillLayoutMath.wifiClusterWidthDp("-65", scale),
            maxContentWidthDp = max,
            symmetric = true,
            minCenterGapDp = 34f + 60f + (Tokens.Tiny.value * 2f),
        )

    @Test
    fun wifiClusterIsTheArcsTheGapAndTheFigure() {
        assertEquals(42f, IdlePillLayoutMath.wifiClusterWidthDp("-65"), 0.01f)
        assertEquals(18f + 6f + (18f * 1.5f), IdlePillLayoutMath.wifiClusterWidthDp("-65", 1.5f), 0.01f)
    }

    @Test
    fun speedsOnAWideCalibrationNoLongerLeaveTheNumberAlone() {
        // preview.66 phone test: with speeds showing the pill kept only the dBm number.
        val base = pixel8Pro(delta = 60f, fontScale = 1.3f, withSpeeds = true, minLabel = figure)
        assertFalse(base.showConnectionLabel)
        assertFalse(IdlePillLayoutMath.arcsBesideFigureFits(base.leftContentWidthDp, "-65", 1.3f))

        val grown = withArcs(base, max = 240f, scale = 1.3f)
        assertTrue(grown.showConnectionIcon)
        assertTrue(grown.showConnectionLabel)
        assertEquals(IdleSpeedDisplayMode.BOTH, grown.speedDisplayMode)
        assertEquals("gap stays over the camera", base.centerGapDp, grown.centerGapDp, 0.01f)
        assertEquals("zones stay symmetric", grown.leftZoneWidthDp, grown.rightZoneWidthDp, 0.01f)
        assertTrue(grown.rightZoneWidthDp >= base.rightZoneWidthDp)
        assertTrue(grown.totalContentWidthDp > base.totalContentWidthDp)
        assertTrue(grown.totalContentWidthDp <= 240.01f)
    }

    @Test
    fun withoutExtraWidthTheGapGivesBackItsPaddingButNeverEntersTheCutout() {
        val base = pixel8Pro(delta = 60f, fontScale = 1.3f, withSpeeds = true, minLabel = figure)
        val grown = withArcs(base, max = 200f, scale = 1.3f)
        assertTrue(grown.showConnectionLabel)
        assertTrue(grown.totalContentWidthDp <= 200.01f)
        assertTrue(grown.centerGapDp < base.centerGapDp)
        assertTrue(grown.centerGapDp >= 34f + 60f + (Tokens.Tiny.value * 2f) - 0.01f)
    }

    @Test
    fun atTheLargestTextTheArcsStillStayBesideTheFigure() {
        val base = pixel8Pro(delta = 60f, fontScale = 1.5f, withSpeeds = true, minLabel = figure)
        val grown = withArcs(base, max = 200f, scale = 1.5f)
        assertTrue(grown.showConnectionIcon)
        assertTrue(IdlePillLayoutMath.arcsBesideFigureFits(grown.leftContentWidthDp, "-65", 1.5f))
        assertEquals(IdleSpeedDisplayMode.BOTH, grown.speedDisplayMode)
        assertTrue(grown.totalContentWidthDp <= 200.01f)
    }

    @Test
    fun aPillThatAlreadyFitsIsLeftAlone() {
        val base = pixel8Pro(delta = 0f, fontScale = 1.0f, withSpeeds = true, minLabel = figure)
        assertEquals(base, withArcs(base, max = 240f, scale = 1.0f))
    }

    @Test
    fun withoutACutoutOnlyTheLeftZoneGrows() {
        val base = IdlePillLayoutMath.compute(
            maxContentWidthDp = 60f,
            hasUploadTraffic = true,
            hasDownloadTraffic = true,
            uploadBytesPerSec = 12_000L,
            downloadBytesPerSec = 1_400_000L,
            minLabelWidthDp = figure,
        )
        val grown = IdlePillLayoutMath.ensureLeftRoom(
            layout = base,
            needDp = IdlePillLayoutMath.wifiClusterWidthDp("-65"),
            maxContentWidthDp = 100f,
            symmetric = false,
        )
        assertTrue(grown.showConnectionLabel)
        assertEquals(base.rightZoneWidthDp, grown.rightZoneWidthDp, 0.01f)
        assertEquals(base.centerGapDp, grown.centerGapDp, 0.01f)
    }

    @Test
    fun theIdlePillMayStretchOnlyInsideTheStatusBarMargins() {
        assertEquals(224, computeSafePillMaxWidthDp(412, 0, hasSatelliteBubble = false))
        val stretch = Tokens.Cockpit.IdleWifiStretch.value.toInt()
        assertEquals(224 + stretch, computeSafePillMaxWidthDp(412, 0, hasSatelliteBubble = false, stretchDp = stretch))
        // A 360dp screen has no room past the status-bar margins, so the cap stays.
        assertEquals(224, computeSafePillMaxWidthDp(360, 0, hasSatelliteBubble = false, stretchDp = stretch))
    }
}
