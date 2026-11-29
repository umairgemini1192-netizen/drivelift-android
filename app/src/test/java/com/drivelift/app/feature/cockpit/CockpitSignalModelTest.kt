package com.drivelift.app.feature.cockpit

import com.drivelift.app.feature.cockpit.widget.CellKind
import com.drivelift.app.feature.cockpit.widget.CockpitSignalModel
import com.drivelift.app.feature.cockpit.widget.MobileSignal
import com.drivelift.app.feature.cockpit.widget.MobileSignalState
import com.drivelift.app.feature.cockpit.widget.SignalQuality
import com.drivelift.app.feature.cockpit.widget.WidgetSizeVariant
import com.drivelift.app.feature.cockpit.widget.WifiSignal
import com.drivelift.app.feature.cockpit.widget.WifiSignalState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Level, quality colour bucket, text and fallbacks for the widget signal dual chip. */
class CockpitSignalModelTest {

    private fun mobile(level: Int, dbm: Int? = -95, type: String? = "5G") =
        MobileSignal(MobileSignalState.CONNECTED, level = level, dbm = dbm, networkType = type)

    private fun wifi(rssi: Int) = WifiSignal(WifiSignalState.CONNECTED, rssi)

    @Test
    fun mobileQualityFollowsAndroidBarLevel() {
        assertEquals(SignalQuality.GOOD, CockpitSignalModel.mobileQuality(mobile(4)))
        assertEquals(SignalQuality.GOOD, CockpitSignalModel.mobileQuality(mobile(3)))
        assertEquals(SignalQuality.FAIR, CockpitSignalModel.mobileQuality(mobile(2)))
        assertEquals(SignalQuality.WEAK, CockpitSignalModel.mobileQuality(mobile(1)))
        assertEquals(SignalQuality.WEAK, CockpitSignalModel.mobileQuality(mobile(0)))
    }

    @Test
    fun wifiQualityThresholds() {
        assertEquals(SignalQuality.GOOD, CockpitSignalModel.wifiQuality(wifi(-45)))
        assertEquals(SignalQuality.GOOD, CockpitSignalModel.wifiQuality(wifi(-60)))
        assertEquals(SignalQuality.FAIR, CockpitSignalModel.wifiQuality(wifi(-61)))
        assertEquals(SignalQuality.FAIR, CockpitSignalModel.wifiQuality(wifi(-70)))
        assertEquals(SignalQuality.WEAK, CockpitSignalModel.wifiQuality(wifi(-71)))
        assertEquals(SignalQuality.WEAK, CockpitSignalModel.wifiQuality(wifi(-90)))
    }

    @Test
    fun barsAndArcsMatchQuality() {
        assertEquals(3, CockpitSignalModel.mobileBars(mobile(3)))
        assertEquals(4, CockpitSignalModel.mobileBars(mobile(9)))
        assertEquals(0, CockpitSignalModel.mobileBars(mobile(-1)))
        assertEquals(3, CockpitSignalModel.wifiArcs(wifi(-50)))
        assertEquals(2, CockpitSignalModel.wifiArcs(wifi(-65)))
        assertEquals(1, CockpitSignalModel.wifiArcs(wifi(-80)))
        assertEquals(0, CockpitSignalModel.wifiArcs(WifiSignal(WifiSignalState.OFF)))
    }

    @Test
    fun textOnLargerSizes() {
        assertEquals("5G -95 dBm", CockpitSignalModel.mobileText(mobile(3)))
        assertEquals("LTE", CockpitSignalModel.mobileText(mobile(3, dbm = null, type = "LTE")))
        assertEquals("-101 dBm", CockpitSignalModel.mobileText(mobile(2, dbm = -101, type = null)))
        assertEquals("Mobile", CockpitSignalModel.mobileText(mobile(2, dbm = null, type = null)))
        assertEquals("-58 dBm", CockpitSignalModel.wifiText(wifi(-58)))
    }

    @Test
    fun fallbacksShowAStateAndNoBars() {
        val noSim = MobileSignal(MobileSignalState.NO_SIM)
        val airplane = MobileSignal(MobileSignalState.AIRPLANE)
        val noService = MobileSignal(MobileSignalState.NO_SERVICE)
        for ((signal, text) in listOf(noSim to "No SIM", airplane to "Airplane", noService to "No service")) {
            assertEquals(text, CockpitSignalModel.mobileText(signal))
            assertEquals(SignalQuality.NONE, CockpitSignalModel.mobileQuality(signal))
            assertEquals(0, CockpitSignalModel.mobileBars(signal))
            assertTrue(CockpitSignalModel.showMobile(signal))
        }
        assertEquals("Mobile signal: airplane mode on", CockpitSignalModel.mobileDescription(airplane))

        val off = WifiSignal(WifiSignalState.OFF)
        val notConnected = WifiSignal(WifiSignalState.NOT_CONNECTED)
        assertEquals("Off", CockpitSignalModel.wifiText(off))
        assertEquals("No Wi-Fi", CockpitSignalModel.wifiText(notConnected))
        assertEquals(SignalQuality.NONE, CockpitSignalModel.wifiQuality(off))
        assertEquals("Wi-Fi: off", CockpitSignalModel.wifiDescription(off))
        // A connected state without a reading is never shown as a quality.
        assertEquals(SignalQuality.NONE, CockpitSignalModel.wifiQuality(WifiSignal(WifiSignalState.CONNECTED, null)))
    }

    @Test
    fun unreadableHalvesAreHidden() {
        assertFalse(CockpitSignalModel.showMobile(MobileSignal(MobileSignalState.UNAVAILABLE)))
        assertFalse(CockpitSignalModel.showWifi(WifiSignal(WifiSignalState.UNAVAILABLE)))
        assertEquals("", CockpitSignalModel.mobileText(MobileSignal(MobileSignalState.UNAVAILABLE)))
        assertEquals("", CockpitSignalModel.wifiDescription(WifiSignal(WifiSignalState.UNAVAILABLE)))
    }

    @Test
    fun descriptionsNameQualityTypeAndStrength() {
        assertEquals("Mobile signal good, 5G, -95 dBm", CockpitSignalModel.mobileDescription(mobile(3)))
        assertEquals("Wi-Fi signal fair, -66 dBm", CockpitSignalModel.wifiDescription(wifi(-66)))
    }

    @Test
    fun networkTypeAndRawValueValidation() {
        assertEquals("5G", CockpitSignalModel.networkTypeLabel(CellKind.NR))
        assertEquals("LTE", CockpitSignalModel.networkTypeLabel(CellKind.LTE))
        assertEquals("3G", CockpitSignalModel.networkTypeLabel(CellKind.WCDMA))
        assertEquals("3G", CockpitSignalModel.networkTypeLabel(CellKind.TDSCDMA))
        assertEquals("2G", CockpitSignalModel.networkTypeLabel(CellKind.GSM))
        assertNull(CockpitSignalModel.networkTypeLabel(null))

        assertEquals(-58, CockpitSignalModel.validWifiRssi(-58))
        assertNull(CockpitSignalModel.validWifiRssi(-127))
        assertNull(CockpitSignalModel.validWifiRssi(0))
        assertEquals(-95, CockpitSignalModel.validCellDbm(-95))
        assertNull(CockpitSignalModel.validCellDbm(Int.MAX_VALUE))
    }

    @Test
    fun smallWidgetsLeaveTheChipOutAboveNormalTextAndBigOnesKeepIt() {
        for (variant in listOf(WidgetSizeVariant.COMPACT, WidgetSizeVariant.NORMAL)) {
            assertTrue(CockpitSignalModel.chipShown(variant, 1.0f))
            assertFalse(CockpitSignalModel.chipShown(variant, 1.15f))
            assertFalse(CockpitSignalModel.chipShown(variant, 1.5f))
        }
        for (variant in listOf(WidgetSizeVariant.TALL, WidgetSizeVariant.EXPANDED)) {
            for (scale in listOf(1.0f, 1.15f, 1.3f, 1.5f, 2.0f)) {
                assertTrue(CockpitSignalModel.chipShown(variant, scale))
            }
        }
    }

    @Test
    fun numbersShowOnlyOnBigSizesAtUpToTwentyPercentLargerText() {
        assertTrue(CockpitSignalModel.numbersShown(WidgetSizeVariant.TALL, 1.0f))
        assertTrue(CockpitSignalModel.numbersShown(WidgetSizeVariant.EXPANDED, 1.15f))
        assertFalse(CockpitSignalModel.numbersShown(WidgetSizeVariant.TALL, 1.3f))
        assertFalse(CockpitSignalModel.numbersShown(WidgetSizeVariant.EXPANDED, 1.5f))
        assertFalse(CockpitSignalModel.numbersShown(WidgetSizeVariant.COMPACT, 1.0f))
        assertFalse(CockpitSignalModel.numbersShown(WidgetSizeVariant.NORMAL, 1.0f))
    }
}
