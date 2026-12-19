package com.drivelift.app.feature.cockpit

import android.content.Intent
import android.os.BatteryManager
import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsModel
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsReader
import com.drivelift.app.feature.cockpit.hardware.BatteryHealth
import com.drivelift.app.feature.cockpit.hardware.BatteryLiquidTone
import com.drivelift.app.feature.cockpit.hardware.BatteryPlug
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Rules behind the Battery screen: unit handling, estimates, labels and the charging liquid. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BatteryDetailsModelTest {

    private val charging = BatteryDetails(
        percent = 76,
        status = BatteryChargeStatus.CHARGING,
        plug = BatteryPlug.AC,
        currentMilliAmps = 2_400,
        voltageMilliVolts = 4_120,
        temperatureTenthsC = 315,
        health = BatteryHealth.GOOD,
        technology = "Li-ion",
        chargeMilliAmpHours = 3_800,
        cycleCount = 212,
        systemChargeTimeRemainingMs = 45L * 60_000L,
    )

    private val onBattery = charging.copy(
        percent = 50,
        status = BatteryChargeStatus.DISCHARGING,
        plug = BatteryPlug.NONE,
        currentMilliAmps = -500,
        chargeMilliAmpHours = 2_500,
        systemChargeTimeRemainingMs = null,
    )

    @Test
    fun voltageIsBroughtToMillivoltsWhateverUnitThePhoneUses() {
        assertEquals(4_120, BatteryDetailsModel.normalizeVoltageMilliVolts(4_120))
        assertEquals(4_000, BatteryDetailsModel.normalizeVoltageMilliVolts(4))
        assertEquals(4_120, BatteryDetailsModel.normalizeVoltageMilliVolts(4_120_000))
        assertNull(BatteryDetailsModel.normalizeVoltageMilliVolts(0))
        assertNull(BatteryDetailsModel.normalizeVoltageMilliVolts(-1))
        assertNull(BatteryDetailsModel.normalizeVoltageMilliVolts(500))
    }

    @Test
    fun powerIsCurrentTimesVoltageAndNeedsBoth() {
        assertEquals(9.888, BatteryDetailsModel.powerWatts(charging)!!, 0.001)
        assertEquals("9.9 W", BatteryDetailsModel.powerText(charging))
        assertEquals(2.06, BatteryDetailsModel.powerWatts(onBattery)!!, 0.001)
        assertNull(BatteryDetailsModel.powerWatts(charging.copy(voltageMilliVolts = null)))
        assertEquals(BatteryDetailsModel.NOT_REPORTED, BatteryDetailsModel.powerText(charging.copy(currentMilliAmps = null)))
    }

    @Test
    fun figuresAreWrittenPlainly() {
        assertEquals("+2,400 mA", BatteryDetailsModel.currentText(2_400))
        assertEquals("-500 mA", BatteryDetailsModel.currentText(-500))
        assertEquals("0 mA", BatteryDetailsModel.currentText(0))
        assertEquals(BatteryDetailsModel.NOT_REPORTED, BatteryDetailsModel.currentText(null))
        assertEquals("4.12 V", BatteryDetailsModel.voltageText(4_120))
        assertEquals("31.5°C", BatteryDetailsModel.temperatureText(315))
        assertEquals(BatteryDetailsModel.NOT_REPORTED, BatteryDetailsModel.temperatureText(null))
        assertEquals("3,800 mAh", BatteryDetailsModel.chargeText(3_800))
        assertEquals("212", BatteryDetailsModel.cycleText(212))
        assertEquals(BatteryDetailsModel.NOT_REPORTED, BatteryDetailsModel.cycleText(null))
        assertEquals("76%", BatteryDetailsModel.percentText(charging))
        assertEquals("--%", BatteryDetailsModel.percentText(BatteryDetails.Unknown))
    }

    @Test
    fun capacityIsWorkedOutFromChargeAndPercentOnlyAboveFivePercent() {
        assertEquals(5_000, BatteryDetailsModel.estimatedCapacityMilliAmpHours(charging))
        assertEquals("About 5,000 mAh", BatteryDetailsModel.capacityText(charging))
        assertNull(BatteryDetailsModel.estimatedCapacityMilliAmpHours(charging.copy(percent = 4)))
        assertNull(BatteryDetailsModel.estimatedCapacityMilliAmpHours(charging.copy(chargeMilliAmpHours = null)))
    }

    @Test
    fun healthIsCapacityNowAgainstTheDesignSize() {
        assertEquals(5_050, BatteryDetailsModel.designCapacityMilliAmpHours("Pixel 8 Pro"))
        assertNull(BatteryDetailsModel.designCapacityMilliAmpHours("robolectric"))
        assertEquals(99, BatteryDetailsModel.healthEstimatePercent(charging, 5_050))
        // Pixel 8 Pro report of 17 December 2026: about 4,505 mAh now is about 89%.
        assertEquals(89, BatteryDetailsModel.healthEstimatePercent(charging.copy(chargeMilliAmpHours = 1_982, percent = 44), 5_050))
        assertNull(BatteryDetailsModel.healthEstimatePercent(charging, null))
        // Readings above the design size cap at 100%.
        assertEquals(100, BatteryDetailsModel.healthEstimatePercent(charging, 4_000))
    }

    @Test
    fun timeUntilFullPrefersAndroidsEstimateThenTheChargingRate() {
        assertEquals(45L, BatteryDetailsModel.minutesUntilFull(charging))
        // 1,200 mAh missing at 2,400 mA is 30 minutes.
        assertEquals(30L, BatteryDetailsModel.minutesUntilFull(charging.copy(systemChargeTimeRemainingMs = null)))
        assertNull(BatteryDetailsModel.minutesUntilFull(onBattery))
        assertNull(BatteryDetailsModel.minutesUntilFull(charging.copy(percent = 100)))
        assertNull(
            BatteryDetailsModel.minutesUntilFull(
                charging.copy(systemChargeTimeRemainingMs = null, currentMilliAmps = 5),
            ),
        )
        assertEquals("45 min until full", BatteryDetailsModel.headlineDetail(charging))
    }

    @Test
    fun timeLeftOnBatteryFollowsTheDrain() {
        // 2,500 mAh at 500 mA is 5 hours.
        assertEquals(300L, BatteryDetailsModel.minutesLeftOnBattery(onBattery))
        assertEquals("About 5 h left at this rate", BatteryDetailsModel.headlineDetail(onBattery))
        assertNull(BatteryDetailsModel.minutesLeftOnBattery(charging))
        assertNull(BatteryDetailsModel.minutesLeftOnBattery(onBattery.copy(currentMilliAmps = null)))
        assertEquals("On battery", BatteryDetailsModel.headlineDetail(onBattery.copy(currentMilliAmps = null)))
    }

    @Test
    fun durationsReadNaturally() {
        assertEquals("45 min", BatteryDetailsModel.durationText(45))
        assertEquals("1 h 5 min", BatteryDetailsModel.durationText(65))
        assertEquals("3 h", BatteryDetailsModel.durationText(180))
        assertEquals("0 min", BatteryDetailsModel.durationText(-3))
    }

    @Test
    fun liquidMovesOnlyWhileChargingAndTakesItsColourFromTheState() {
        assertTrue(charging.isCharging)
        assertFalse(onBattery.isCharging)
        assertFalse(charging.copy(status = BatteryChargeStatus.FULL).isCharging)
        assertEquals(0.76f, BatteryDetailsModel.liquidLevel(charging), 0.0001f)
        assertEquals(0f, BatteryDetailsModel.liquidLevel(BatteryDetails.Unknown), 0.0001f)
        assertEquals(BatteryLiquidTone.CHARGING, BatteryDetailsModel.liquidTone(charging))
        assertEquals(BatteryLiquidTone.NORMAL, BatteryDetailsModel.liquidTone(onBattery))
        assertEquals(BatteryLiquidTone.LOW, BatteryDetailsModel.liquidTone(onBattery.copy(percent = 12)))
        assertEquals(BatteryLiquidTone.HOT, BatteryDetailsModel.liquidTone(charging.copy(temperatureTenthsC = 460)))
        assertEquals(0, BatteryDetailsModel.bubbleCount(onBattery))
        assertEquals(4, BatteryDetailsModel.bubbleCount(charging))
        assertEquals(
            BatteryDetailsModel.MAX_BUBBLES,
            BatteryDetailsModel.bubbleCount(charging.copy(currentMilliAmps = 9_000, voltageMilliVolts = 9_000)),
        )
        assertEquals(
            BatteryDetailsModel.MIN_BUBBLES,
            BatteryDetailsModel.bubbleCount(charging.copy(currentMilliAmps = null)),
        )
    }

    @Test
    fun liquidMovesOnlyWhileChargingWithAnimationsOn() {
        assertTrue(BatteryDetailsModel.liquidMoves(charging, reducedMotion = false))
        assertFalse(BatteryDetailsModel.liquidMoves(charging, reducedMotion = true))
        assertFalse(BatteryDetailsModel.liquidMoves(onBattery, reducedMotion = false))
        assertFalse(
            BatteryDetailsModel.liquidMoves(charging.copy(status = BatteryChargeStatus.FULL), reducedMotion = false),
        )
    }

    @Test
    fun statusAndSourceLabels() {
        assertEquals("Charging", BatteryDetailsModel.statusLabel(charging))
        assertEquals("On battery", BatteryDetailsModel.statusLabel(onBattery))
        assertEquals("Full, still plugged in", BatteryDetailsModel.statusLabel(charging.copy(status = BatteryChargeStatus.FULL)))
        assertEquals(
            "Plugged in, not charging",
            BatteryDetailsModel.statusLabel(charging.copy(status = BatteryChargeStatus.NOT_CHARGING)),
        )
        assertEquals("Wall charger", BatteryDetailsModel.plugLabel(BatteryPlug.AC))
        assertEquals("Wireless charger", BatteryDetailsModel.plugLabel(BatteryPlug.WIRELESS))
        assertEquals("Good", BatteryDetailsModel.healthLabel(BatteryHealth.GOOD))
        assertEquals(BatteryDetailsModel.NOT_REPORTED, BatteryDetailsModel.healthLabel(BatteryHealth.UNKNOWN))
        assertEquals(BatteryPlug.WIRELESS, BatteryDetailsModel.plugFrom(BatteryManager.BATTERY_PLUGGED_WIRELESS))
        assertEquals(BatteryPlug.USB, BatteryDetailsModel.plugFrom(BatteryManager.BATTERY_PLUGGED_USB))
        assertEquals(BatteryPlug.NONE, BatteryDetailsModel.plugFrom(0))
    }

    @Test
    fun chargerRatingShowsOnlyWhenThePhoneReportsBothValues() {
        val rated = charging.copy(chargerMaxMilliAmps = 2_770, chargerMaxMilliVolts = 9_000)
        assertEquals("25 W (9.0 V, 2.8 A)", BatteryDetailsModel.chargerRatingText(rated))
        assertNull(BatteryDetailsModel.chargerRatingText(charging))
    }

    @Test
    fun spokenSummaryCarriesTheHeadlineFigures() {
        assertEquals(
            "Battery 76 percent, charging, 45 min until full, 9.9 watts",
            BatteryDetailsModel.spokenSummary(charging),
        )
    }

    @Test
    fun readerTurnsTheBatteryBroadcastIntoDetails() {
        val intent = Intent(Intent.ACTION_BATTERY_CHANGED)
            .putExtra(BatteryManager.EXTRA_LEVEL, 38)
            .putExtra(BatteryManager.EXTRA_SCALE, 50)
            .putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_CHARGING)
            .putExtra(BatteryManager.EXTRA_PLUGGED, BatteryManager.BATTERY_PLUGGED_USB)
            .putExtra(BatteryManager.EXTRA_VOLTAGE, 4_050)
            .putExtra(BatteryManager.EXTRA_TEMPERATURE, 298)
            .putExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_GOOD)
            .putExtra(BatteryManager.EXTRA_TECHNOLOGY, "Li-poly")
            .putExtra("android.os.extra.CYCLE_COUNT", 140)
            .putExtra("max_charging_current", 3_000_000)
            .putExtra("max_charging_voltage", 5_000_000)
        val details = BatteryDetailsReader.fromSources(intent, manager = null)
        assertEquals(76, details.percent)
        assertEquals(BatteryChargeStatus.CHARGING, details.status)
        assertEquals(BatteryPlug.USB, details.plug)
        assertEquals(4_050, details.voltageMilliVolts)
        assertEquals(298, details.temperatureTenthsC)
        assertEquals(BatteryHealth.GOOD, details.health)
        assertEquals("Li-poly", details.technology)
        assertEquals(140, details.cycleCount)
        assertEquals(3_000, details.chargerMaxMilliAmps)
        assertEquals(5_000, details.chargerMaxMilliVolts)
        // No BatteryManager: current and charge counter are simply not reported, never zero.
        assertNull(details.currentMilliAmps)
        assertNull(details.chargeMilliAmpHours)
        assertNull(details.systemChargeTimeRemainingMs)
    }

    @Test
    fun readerWithNoBroadcastReportsNothingRatherThanZeros() {
        val details = BatteryDetailsReader.fromSources(intent = null, manager = null)
        assertNull(details.percent)
        assertEquals(BatteryChargeStatus.UNKNOWN, details.status)
        assertEquals(BatteryPlug.NONE, details.plug)
        assertNull(details.voltageMilliVolts)
        assertNull(details.temperatureTenthsC)
        assertNull(details.cycleCount)
        assertEquals("--%", BatteryDetailsModel.percentText(details))
    }
}
