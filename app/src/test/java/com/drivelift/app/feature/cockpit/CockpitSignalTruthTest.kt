package com.drivelift.app.feature.cockpit

import android.telephony.TelephonyManager
import com.drivelift.app.feature.cockpit.widget.CellKind
import com.drivelift.app.feature.cockpit.widget.CellReading
import com.drivelift.app.feature.cockpit.widget.CockpitSignalModel
import com.drivelift.app.feature.cockpit.widget.MobileSignalState
import com.drivelift.app.feature.cockpit.widget.SignalQuality
import com.drivelift.app.feature.cockpit.widget.WifiSignal
import com.drivelift.app.feature.cockpit.widget.WifiSignalState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Mobile cell selection and Wi-Fi level mapping: bars, dBm and type always describe one reading. */
class CockpitSignalTruthTest {

    private fun cell(
        kind: CellKind?,
        level: Int = 3,
        dbm: Int = -95,
        registered: Boolean = true,
        asu: Int = 20,
    ) = CellReading(kind = kind, registered = registered, level = level, dbm = dbm, asuLevel = asu)

    @Test
    fun unknownAsuAndUnavailableValuesAreNeverShownAsDbm() {
        assertNull(CockpitSignalModel.cellDbm(cell(CellKind.LTE, asu = 99)))
        assertNull(CockpitSignalModel.cellDbm(cell(CellKind.GSM, asu = 99)))
        assertNull(CockpitSignalModel.cellDbm(cell(CellKind.NR, dbm = Int.MAX_VALUE)))
        assertEquals(-95, CockpitSignalModel.cellDbm(cell(CellKind.LTE)))
    }

    @Test
    fun gsmCeilingIsKeptOnlyOnARegisteredCellWithARealLevel() {
        assertEquals(-51, CockpitSignalModel.cellDbm(cell(CellKind.GSM, level = 4, dbm = -51)))
        assertNull(CockpitSignalModel.cellDbm(cell(CellKind.GSM, level = 0, dbm = -51)))
        assertNull(CockpitSignalModel.cellDbm(cell(CellKind.GSM, level = 4, dbm = -51, registered = false)))
        // -51 on other kinds is just a strong reading.
        assertEquals(-51, CockpitSignalModel.cellDbm(cell(CellKind.LTE, level = 0, dbm = -51)))
    }

    @Test
    fun selectionUsesRegisteredCellsAndPrefersTheDataNetworkKind() {
        val nrUnregistered = cell(CellKind.NR, level = 4, dbm = -80, registered = false)
        val lte = cell(CellKind.LTE, level = 2, dbm = -105)
        val nr = cell(CellKind.NR, level = 4, dbm = -88)

        assertSame(lte, CockpitSignalModel.selectServingCell(listOf(nrUnregistered, lte), dataKind = null))
        assertSame(lte, CockpitSignalModel.selectServingCell(listOf(nr, lte), dataKind = CellKind.LTE))
        assertSame(nr, CockpitSignalModel.selectServingCell(listOf(lte, nr), dataKind = null))
        assertNull(CockpitSignalModel.selectServingCell(listOf(nrUnregistered), dataKind = null))

        // A cell with a real dBm wins over one of the same kind without.
        val lteNoDbm = cell(CellKind.LTE, asu = 99)
        assertSame(lte, CockpitSignalModel.selectServingCell(listOf(lteNoDbm, lte), dataKind = CellKind.LTE))
    }

    @Test
    fun barsDbmAndTypeComeFromTheSameCell() {
        val signal = CockpitSignalModel.mobileSignalFrom(cell(CellKind.LTE, level = 2, dbm = -105))
        assertEquals(MobileSignalState.CONNECTED, signal.state)
        assertEquals(2, signal.level)
        assertEquals(-105, signal.dbm)
        assertEquals("LTE", signal.networkType)
        assertEquals(MobileSignalState.NO_SERVICE, CockpitSignalModel.mobileSignalFrom(null).state)
    }

    @Test
    fun dataNetworkTypesMapToCellKinds() {
        assertEquals(CellKind.NR, CockpitSignalModel.cellKindForNetworkType(TelephonyManager.NETWORK_TYPE_NR))
        assertEquals(CellKind.LTE, CockpitSignalModel.cellKindForNetworkType(TelephonyManager.NETWORK_TYPE_LTE))
        assertEquals(CellKind.WCDMA, CockpitSignalModel.cellKindForNetworkType(TelephonyManager.NETWORK_TYPE_HSPAP))
        assertEquals(CellKind.GSM, CockpitSignalModel.cellKindForNetworkType(TelephonyManager.NETWORK_TYPE_EDGE))
        assertNull(CockpitSignalModel.cellKindForNetworkType(TelephonyManager.NETWORK_TYPE_UNKNOWN))
    }

    private fun wifi(rssi: Int, level: Int?, max: Int? = 4) =
        WifiSignal(WifiSignalState.CONNECTED, rssi = rssi, level = level, maxLevel = max)

    @Test
    fun wifiArcsFollowAndroidLevelScaledToThreeArcs() {
        assertEquals(3, CockpitSignalModel.wifiArcs(wifi(-80, level = 4)))
        // Level 3 of 4 (three status-bar bars) is no longer drawn as full strength.
        assertEquals(2, CockpitSignalModel.wifiArcs(wifi(-80, level = 3)))
        assertEquals(2, CockpitSignalModel.wifiArcs(wifi(-50, level = 2)))
        assertEquals(1, CockpitSignalModel.wifiArcs(wifi(-50, level = 1)))
        assertEquals(SignalQuality.FAIR, CockpitSignalModel.wifiQuality(wifi(-75, level = 3)))
        // A three-level scale still maps one to one.
        assertEquals(3, CockpitSignalModel.wifiArcs(wifi(-50, level = 3, max = 3)))
        assertEquals(2, CockpitSignalModel.wifiArcs(wifi(-50, level = 2, max = 3)))
        assertEquals(1, CockpitSignalModel.wifiArcs(wifi(-50, level = 1, max = 3)))
        // Connected never shows zero arcs.
        assertEquals(1, CockpitSignalModel.wifiArcs(wifi(-90, level = 0)))
        assertEquals(SignalQuality.GOOD, CockpitSignalModel.wifiQuality(wifi(-80, level = 4)))
        assertEquals(SignalQuality.WEAK, CockpitSignalModel.wifiQuality(wifi(-50, level = 1)))
        // Without a level the fixed dBm bands still apply.
        assertEquals(2, CockpitSignalModel.wifiArcs(wifi(-65, level = null, max = null)))
    }

    @Test
    fun wifiLevelNeedsThreeDbPastABoundaryToChange() {
        // Boundary at -70: level 3 at or above, level 2 below.
        val levelOf: (Int) -> Int = { rssi -> if (rssi >= -70) 3 else 2 }
        assertEquals(3, CockpitSignalModel.wifiLevelWithHysteresis(-70, previous = null, levelOf = levelOf))
        assertEquals(3, CockpitSignalModel.wifiLevelWithHysteresis(-71, previous = 3, levelOf = levelOf))
        assertEquals(3, CockpitSignalModel.wifiLevelWithHysteresis(-73, previous = 3, levelOf = levelOf))
        assertEquals(2, CockpitSignalModel.wifiLevelWithHysteresis(-74, previous = 3, levelOf = levelOf))
        assertEquals(2, CockpitSignalModel.wifiLevelWithHysteresis(-69, previous = 2, levelOf = levelOf))
        assertEquals(2, CockpitSignalModel.wifiLevelWithHysteresis(-68, previous = 2, levelOf = levelOf))
        assertEquals(3, CockpitSignalModel.wifiLevelWithHysteresis(-67, previous = 2, levelOf = levelOf))
    }
}
