package com.drivelift.app.feature.cockpit

import com.drivelift.app.feature.cockpit.hardware.CockpitDiagnostics
import com.drivelift.app.feature.cockpit.hardware.TelemetryHudSnapshot
import com.drivelift.app.feature.cockpit.widget.BatteryAlerts
import com.drivelift.app.feature.cockpit.widget.BatteryChargeReading
import com.drivelift.app.feature.cockpit.widget.BatteryCurrentReading
import com.drivelift.app.feature.cockpit.widget.BatteryCurrentTone
import com.drivelift.app.feature.cockpit.widget.BatteryHudMetric
import com.drivelift.app.feature.cockpit.widget.MobileSignal
import com.drivelift.app.feature.cockpit.widget.MobileSignalState
import com.drivelift.app.feature.cockpit.widget.RamHudMetric
import com.drivelift.app.feature.cockpit.widget.WidgetSignalState
import com.drivelift.app.feature.cockpit.widget.WifiSignal
import com.drivelift.app.feature.cockpit.widget.WifiSignalState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CockpitDiagnosticsTest {

    private val wallClock = 1_797_024_000_000L // 2026-12-11T21:20:00Z

    @Test
    fun formatsEveryReadingWithItsSourceAndTime() {
        val snapshot = TelemetryHudSnapshot(
            battery = BatteryHudMetric(
                percent = 64,
                fraction = 0.64f,
                valueText = "64%",
                current = BatteryCurrentReading(-1006, "-1,006 mA", BatteryCurrentTone.DISCHARGING),
                charge = BatteryChargeReading(3120, "3,120 mAh"),
                temperatureTenthsC = 385,
                alerts = BatteryAlerts(hot = false, heavyDrain = true, low = false),
            ),
            ram = RamHudMetric(
                freeGb = 3.1,
                usedGb = 8.9,
                totalGb = 12.0,
                fraction = 0.74f,
                valueText = "74%",
                usedPercentText = "74.2%",
                freeText = "3.1 GB free",
            ),
            isLoadingInitial = false,
            signal = WidgetSignalState(
                mobile = MobileSignal(MobileSignalState.CONNECTED, level = 3, dbm = -95, networkType = "5G"),
                wifi = WifiSignal(WifiSignalState.CONNECTED, rssi = -63, level = 3, maxLevel = 4),
            ),
        )

        val text = CockpitDiagnostics.format(snapshot, wallClock, "1.0.0-preview.65 (build 57)")
        val lines = text.lines()

        assertEquals("DriveLift cockpit diagnostics", lines[0])
        assertEquals("build: 1.0.0-preview.65 (build 57)", lines[1])
        assertEquals("captured: 2026-12-11T21:20:00Z", lines[2])
        assertTrue(text, lines.any { it.startsWith("battery: 64% charging=false current=-1006 mA charge=3120 mAh temp=38.5 C") })
        assertTrue(text, text.contains("heavyDrain=true"))
        assertTrue(text, lines.any { it.startsWith("ram: used=74.2% 3.1 GB free total=12.0 GB lowMemory=false") })
        assertTrue(text, lines.contains("mobile: connected type=5G level=3/4 dbm=-95 (source: serving cell)"))
        assertTrue(text, lines.contains("wifi: connected rssi=-63 dBm level=3/4 (source: WifiManager)"))
    }

    @Test
    fun unknownAndMissingReadingsAreSpelledOut() {
        val text = CockpitDiagnostics.format(TelemetryHudSnapshot(), wallClock, "test")

        assertTrue(text, text.contains("state: initial reading not taken yet"))
        assertTrue(text, text.contains("current=unknown charge=unknown temp=unknown alerts=none"))
        assertTrue(text, text.contains("mobile: not read"))
        assertTrue(text, text.contains("wifi: not read"))
    }

    @Test
    fun disconnectedSignalsGiveOnlyTheirState() {
        val text = CockpitDiagnostics.format(
            TelemetryHudSnapshot(
                isLoadingInitial = false,
                signal = WidgetSignalState(
                    mobile = MobileSignal(MobileSignalState.NO_SIM),
                    wifi = WifiSignal(WifiSignalState.OFF),
                ),
            ),
            wallClock,
            "test",
        )

        assertTrue(text, text.lines().contains("mobile: no_sim"))
        assertTrue(text, text.lines().contains("wifi: off"))
    }
}
