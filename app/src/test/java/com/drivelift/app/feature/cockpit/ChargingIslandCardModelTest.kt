package com.drivelift.app.feature.cockpit

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.alerts.CockpitSystemAlert
import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryHealth
import com.drivelift.app.feature.cockpit.hardware.BatteryPlug
import com.drivelift.app.feature.cockpit.overlay.CockpitOverlayService
import com.drivelift.app.feature.cockpit.ui.ChargingIslandCardModel
import com.drivelift.app.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The island's charging card (owner request, 12 December 2026): what it says from the live battery
 * reading and the charging alert, and the link from its chevron to the Battery screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChargingIslandCardModelTest {

    private val reading = BatteryDetails(
        percent = 63,
        status = BatteryChargeStatus.CHARGING,
        plug = BatteryPlug.AC,
        currentMilliAmps = 3_000,
        voltageMilliVolts = 4_000,
        temperatureTenthsC = 330,
        health = BatteryHealth.GOOD,
        technology = "Li-ion",
        chargeMilliAmpHours = 3_000,
        cycleCount = null,
        systemChargeTimeRemainingMs = 70L * 60_000L,
    )

    @Test
    fun liveReadingGivesEveryFigureAndAndroidsOwnTimeToFull() {
        val alert = CockpitSystemAlert.BatteryCharging(60, isFastCharging = true, estimatedFullMinutes = 20L)
        val figures = ChargingIslandCardModel.figures(alert, reading)
        assertEquals("Fast charging", figures.title)
        assertEquals("63%", figures.percentText)
        assertEquals("1 h 10 min until full", figures.untilFullText)
        assertEquals("+3,000 mA", figures.currentText)
        assertEquals("4.00 V", figures.voltageText)
        assertEquals("12.0 W", figures.powerText)
        assertTrue(figures.temperatureText.orEmpty().startsWith("33"))
        assertEquals("Battery 63 percent, fast charging, 1 h 10 min until full, 3000 milliamps, 12.0 watts", figures.spokenSummary)
    }

    @Test
    fun thePowerNoteFollowsTheCurrentsDirection() {
        assertTrue(com.drivelift.app.feature.cockpit.hardware.BatteryDetailsModel.powerNote(2_583).startsWith("Into the battery"))
        assertTrue(com.drivelift.app.feature.cockpit.hardware.BatteryDetailsModel.powerNote(-1_000).startsWith("Out of the battery"))
        assertEquals("Current times voltage", com.drivelift.app.feature.cockpit.hardware.BatteryDetailsModel.powerNote(null))
    }

    @Test
    fun withoutAReadingTheCardUsesTheAlertAndLeavesUnknownFiguresOff() {
        val alert = CockpitSystemAlert.BatteryCharging(18, isFastCharging = false, estimatedFullMinutes = 95L)
        val figures = ChargingIslandCardModel.figures(alert, null)
        assertEquals("Charging", figures.title)
        assertEquals("18%", figures.percentText)
        assertEquals("1 h 35 min until full", figures.untilFullText)
        assertNull(figures.voltageText)
        assertNull(figures.powerText)
        assertNull(figures.temperatureText)
        // The liquid still moves: an unknown status counts as charging while the alert shows.
        assertTrue(ChargingIslandCardModel.cardDetails(alert, null).isCharging)
    }

    @Test
    fun timeToFullIsHiddenWhenNobodyKnowsIt() {
        val alert = CockpitSystemAlert.BatteryCharging(40, isFastCharging = false, estimatedFullMinutes = null)
        val unknown = reading.copy(systemChargeTimeRemainingMs = null, chargeMilliAmpHours = null)
        assertNull(ChargingIslandCardModel.figures(alert, unknown).untilFullText)
        assertNull(ChargingIslandCardModel.figures(alert, null).untilFullText)
    }

    @Test
    fun unpluggingWhileTheCardShowsSaysSoAndStopsTheEstimate() {
        val alert = CockpitSystemAlert.BatteryCharging(63, isFastCharging = true, estimatedFullMinutes = 40L)
        val unplugged = reading.copy(status = BatteryChargeStatus.DISCHARGING, plug = BatteryPlug.NONE, currentMilliAmps = -500)
        val figures = ChargingIslandCardModel.figures(alert, unplugged)
        assertEquals("On battery", figures.title)
        assertFalse(ChargingIslandCardModel.cardDetails(alert, unplugged).isCharging)
        assertNull(figures.untilFullText)
        val full = reading.copy(status = BatteryChargeStatus.FULL, percent = 100)
        assertEquals("Battery full", ChargingIslandCardModel.figures(alert, full.copy(currentMilliAmps = 0)).title)
        // Owner report, 19 December 2026: "Battery full" beside -4,687 mA and 20.4 W. The title now
        // says which way the current flows.
        assertEquals("Full, still topping up", ChargingIslandCardModel.figures(alert, full.copy(currentMilliAmps = 4_687)).title)
        assertEquals("Full, phone using battery", ChargingIslandCardModel.figures(alert, full.copy(currentMilliAmps = -450)).title)
    }

    @Test
    fun chevronOpensDriveLiftOnTheBatteryScreen() {
        val intent = CockpitOverlayService.batteryDetailsIntent(ApplicationProvider.getApplicationContext())
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertTrue(intent.getBooleanExtra(CockpitOverlayService.EXTRA_OPEN_COCKPIT, false))
        assertTrue(intent.getBooleanExtra(CockpitOverlayService.EXTRA_OPEN_BATTERY, false))
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }
}
