package com.drivelift.app.feature.cockpit

import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsModel
import com.drivelift.app.feature.cockpit.hardware.BatteryDrainSmoother
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryModel
import com.drivelift.app.feature.cockpit.hardware.BatteryPlug
import com.drivelift.app.feature.cockpit.hardware.ChargeSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner's preview.104 battery findings, 23 December 2026 PKT. */
class BatteryFigures105Test {
    private fun onBattery(ma: Int) = BatteryDetails.Unknown.copy(
        percent = 98,
        status = BatteryChargeStatus.DISCHARGING,
        plug = BatteryPlug.NONE,
        currentMilliAmps = ma,
        voltageMilliVolts = 4_210,
        chargeMilliAmpHours = 4_086,
    )

    @Test
    fun timeLeftMovesSmoothlyWithTheDrain() {
        val smoother = BatteryDrainSmoother()
        val a = smoother.apply(0L, onBattery(-280))
        val b = smoother.apply(30_000L, onBattery(-1_000))
        val c = smoother.apply(60_000L, onBattery(-560))
        val minutesA = BatteryDetailsModel.minutesLeftOnBattery(a)!!
        val minutesB = BatteryDetailsModel.minutesLeftOnBattery(b)!!
        val minutesC = BatteryDetailsModel.minutesLeftOnBattery(c)!!
        // One spike to 1,000 mA moves the estimate by under a quarter, not from 14 h to 4 h.
        assertTrue("$minutesA then $minutesB", minutesB > minutesA * 0.75)
        assertTrue("$minutesB then $minutesC", minutesC > minutesA * 0.7)
        // Plugging in starts over.
        assertNull(smoother.apply(90_000L, onBattery(-500).copy(plug = BatteryPlug.AC)).averageDrainMilliAmps)
    }

    @Test
    fun aChargesAverageIsWhatItAddedOverItsLength() {
        val hour = 3_600_000L
        val fast = ChargeSession(0L, 62 * 60_000L, 25, 93, averageWatts = 5.4)
        val slow = ChargeSession(0L, 6 * hour + 10 * 60_000L, 58, 100, averageWatts = 7.8)
        assertEquals(10.6, BatteryHistoryModel.averageWatts(fast, capacityMah = 4_169)!!, 0.1)
        assertEquals(1.1, BatteryHistoryModel.averageWatts(slow, capacityMah = 4_169)!!, 0.1)
        // Without the battery's size, the recorded figure stays.
        assertEquals(5.4, BatteryHistoryModel.averageWatts(fast, capacityMah = null)!!, 0.0)
    }

    @Test
    fun powerAlwaysMatchesCurrentTimesVoltageFromSameReading() {
        assertEquals("6.3 W", BatteryDetailsModel.powerText(onBattery(-1_500)))
        assertEquals("3.1 W", BatteryDetailsModel.powerText(onBattery(-733)))
    }
}
