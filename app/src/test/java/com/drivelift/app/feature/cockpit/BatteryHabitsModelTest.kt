package com.drivelift.app.feature.cockpit

import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsModel
import com.drivelift.app.feature.cockpit.hardware.BatteryHabitsModel
import com.drivelift.app.feature.cockpit.hardware.BatteryHealth
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryModel
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryState
import com.drivelift.app.feature.cockpit.hardware.BatteryNetworkTransport
import com.drivelift.app.feature.cockpit.hardware.BatteryPlug
import com.drivelift.app.feature.cockpit.hardware.BatterySettingsTarget
import com.drivelift.app.feature.cockpit.hardware.BatteryTimelineModel
import com.drivelift.app.feature.cockpit.hardware.ChargeSession
import com.drivelift.app.feature.cockpit.hardware.ChargerCheckModel
import com.drivelift.app.feature.cockpit.hardware.ChargerSpeed
import com.drivelift.app.feature.cockpit.hardware.LevelSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/** Tests for weekly Battery habit KPIs, JSON compatibility, charger-rating contradiction fix, and non-breaking units. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BatteryHabitsModelTest {

    private val zone = ZoneOffset.UTC
    private val minute = 60_000L
    private val hour = BatteryTimelineModel.HOUR_MS
    private val base = 1_797_508_800_000L // 17 Dec 2026 12:00 UTC

    private fun reading(
        percent: Int,
        charging: Boolean,
        milliAmps: Int,
        milliVolts: Int = 4_200,
        chargerMa: Int? = null,
        chargerMv: Int? = null,
        tempTenthsC: Int? = 320,
        manualBrightness: Boolean? = null,
        network: BatteryNetworkTransport? = null,
        habitsContextSampled: Boolean = false,
    ) = BatteryDetails(
        percent = percent,
        status = if (charging) BatteryChargeStatus.CHARGING else BatteryChargeStatus.DISCHARGING,
        plug = if (charging) BatteryPlug.AC else BatteryPlug.NONE,
        currentMilliAmps = milliAmps,
        voltageMilliVolts = milliVolts,
        temperatureTenthsC = tempTenthsC,
        health = BatteryHealth.GOOD,
        technology = "Li-ion",
        chargeMilliAmpHours = 3_000,
        cycleCount = null,
        systemChargeTimeRemainingMs = null,
        chargerMaxMilliAmps = chargerMa,
        chargerMaxMilliVolts = chargerMv,
        manualBrightness = manualBrightness,
        networkTransport = network,
        habitsContextSampled = habitsContextSampled,
    )

    @Test
    fun emptyHistoryWithholdsScoreAndReportsNoData() {
        val summary = BatteryHabitsModel.summarize(BatteryHistoryState(), base, zone)
        assertFalse(summary.hasBrightnessData)
        assertFalse(summary.hasTemperatureData)
        assertNull(summary.extraDrainVsAutoPercentEst)
        assertNull(summary.habitScore)
        assertEquals("No data", BatteryHabitsModel.brightnessDurationText(summary.manualBrightnessMs, summary.hasBrightnessData))
        assertEquals("Collecting data", BatteryHabitsModel.extraDrainText(summary.extraDrainVsAutoPercentEst))
        assertEquals("No data", BatteryHabitsModel.above40CText(summary.above40CMs, summary.hasTemperatureData))
        assertEquals("No data", BatteryHabitsModel.nightsText(summary.nightsChargedTo100, summary.observedDays))
        assertEquals("Collecting data", BatteryHabitsModel.rateEstText(summary.mobileDrainPerHourEst))
        assertEquals(2, summary.tips.size)
        assertTrue(summary.tips.any { it.target == BatterySettingsTarget.DISPLAY_BRIGHTNESS })
        assertTrue(summary.tips.any { it.target == BatterySettingsTarget.BATTERY_SETTINGS })
    }

    @Test
    fun computesBrightnessHeatNightsNetworkRatesAndHabitScore() {
        val levels = listOf(
            // 2 hours screen on, manual brightness, mobile data, above 40 C, dropped 20%
            LevelSample(base - 5 * hour, 90, charging = false, screenOn = true, temperatureTenthsC = 415, manualBrightness = true, network = BatteryNetworkTransport.MOBILE),
            // 2 hours screen on, auto brightness, Wi-Fi, cool, dropped 10%
            LevelSample(base - 3 * hour, 70, charging = false, screenOn = true, temperatureTenthsC = 320, manualBrightness = false, network = BatteryNetworkTransport.WIFI),
            // 1 hour standby, Wi-Fi, cool, dropped 2%
            LevelSample(base - 1 * hour, 60, charging = false, screenOn = false, temperatureTenthsC = 300, manualBrightness = false, network = BatteryNetworkTransport.WIFI),
            LevelSample(base, 58, charging = false, screenOn = false, temperatureTenthsC = 300, manualBrightness = false, network = BatteryNetworkTransport.WIFI),
        )
        val overnight = ChargeSession(
            startMs = base - 13 * hour, // 23:00 UTC previous night
            endMs = base - 6 * hour, // 06:00 UTC
            startPercent = 20,
            endPercent = 100,
            averageWatts = 12.0,
            peakWatts = 22.0,
            chargerWatts = 25.0,
        )
        val duplicateSameNight = overnight.copy(startMs = base - 12 * hour, endMs = base - 5 * hour - 30 * minute)
        val summary = BatteryHabitsModel.summarize(
            BatteryHistoryState(sessions = listOf(overnight, duplicateSameNight), levels = levels),
            nowMs = base,
            zone = zone,
        )
        assertTrue(summary.hasBrightnessData)
        assertTrue(summary.hasTemperatureData)
        assertEquals(2 * hour, summary.manualBrightnessMs)
        assertEquals(2 * hour, summary.autoBrightnessMs)
        assertEquals(2 * hour, summary.above40CMs)
        assertEquals(1, summary.nightsChargedTo100)
        // Manual drained 10%/h vs Auto 5%/h over 2 h manual => +10% est.
        assertEquals(10, summary.extraDrainVsAutoPercentEst)
        assertEquals("+10% est.", BatteryHabitsModel.extraDrainText(summary.extraDrainVsAutoPercentEst))
        assertEquals(10.0, summary.mobileDrainPerHourEst!!, 0.01)
        assertEquals(4.0, summary.wifiDrainPerHourEst!!, 0.01)
        assertTrue(BatteryHabitsModel.rateEstText(summary.mobileDrainPerHourEst).endsWith("est."))
        assertTrue(BatteryHabitsModel.rateEstText(summary.wifiDrainPerHourEst).endsWith("est."))
        assertNotNull(summary.habitScore)
        assertTrue(summary.habitScore!! in 0..99)
        assertEquals("Try Auto brightness", summary.tips[0].title)
        assertEquals("Set an 80% limit", summary.tips[1].title)
    }

    @Test
    fun legacyThreeElementLevelJsonDecodesAndNewFieldsRoundTrip() {
        val legacyJson = """{"sessions":[],"drain":[],"levels":[[$base,72,3]]}"""
        val legacy = BatteryHistoryModel.fromJson(legacyJson)
        assertEquals(1, legacy.levels.size)
        val l0 = legacy.levels[0]
        assertEquals(72, l0.percent)
        assertTrue(l0.charging)
        assertTrue(l0.screenOn)
        assertNull(l0.temperatureTenthsC)
        assertNull(l0.manualBrightness)
        assertNull(l0.network)

        val rich = BatteryHistoryState(
            levels = listOf(
                LevelSample(base, 80, charging = false, screenOn = true, temperatureTenthsC = 405, manualBrightness = true, network = BatteryNetworkTransport.MOBILE),
                LevelSample(base + minute, 79, charging = false, screenOn = true, temperatureTenthsC = 330, manualBrightness = false, network = BatteryNetworkTransport.WIFI),
            ),
        )
        assertEquals(rich, BatteryHistoryModel.fromJson(BatteryHistoryModel.toJson(rich)))
    }

    @Test
    fun chargerRatingDoesNotContradictPeakWatts() {
        // Taper reading reporting 5 W must not overwrite an earlier 27 W negotiated rating.
        var state = BatteryHistoryState()
        state = BatteryHistoryModel.onReading(state, base, reading(35, charging = true, milliAmps = 6_500, milliVolts = 4_200, chargerMa = 3_000, chargerMv = 9_000))
        state = BatteryHistoryModel.onReading(state, base + 20 * minute, reading(80, charging = true, milliAmps = 1_000, milliVolts = 4_200, chargerMa = 1_000, chargerMv = 5_000))
        assertEquals(27.0, state.open!!.chargerWatts!!, 0.01)

        // Even if a stored session has a lower reported rating than its measured peak, omit the contradiction.
        val contradictory = ChargeSession(base, base + hour, 20, 95, averageWatts = 15.0, peakWatts = 27.3, chargerWatts = 5.0)
        assertEquals("Peak 27.3 W", BatteryHistoryModel.sessionChargerText(contradictory))
        assertFalse(BatteryHistoryModel.sessionChargerText(contradictory)!!.contains("5 W charger"))

        // ChargerCheck treats a 5 W rating alongside 27.3 W delivery as unreported and evaluates as peak fast charging.
        val check = ChargerCheckModel.check(
            reading(40, charging = true, milliAmps = 6_500, milliVolts = 4_200, chargerMa = 1_000, chargerMv = 5_000),
            peakWatts = 27.3,
        )!!
        assertEquals(ChargerSpeed.PEAK, check.speed)
        assertNull(check.ratingWatts)
        assertFalse(check.detail.contains("5.0 W charger"))

        // BatteryDetailsModel suppresses the contradictory charger rating too.
        assertNull(
            BatteryDetailsModel.chargerRatingText(
                reading(40, charging = true, milliAmps = 6_500, milliVolts = 4_200, chargerMa = 1_000, chargerMv = 5_000),
                peakWatts = 27.3,
            ),
        )
    }

    @Test
    fun noBreakUnitsReplacesSpacesBeforeUnits() {
        assertEquals("+2,400\u00A0mA", BatteryDetailsModel.noBreakUnits("+2,400 mA"))
        assertEquals("27.3\u00A0W", BatteryDetailsModel.noBreakUnits("27.3 W"))
        assertEquals("4.12\u00A0V", BatteryDetailsModel.noBreakUnits("4.12 V"))
        assertEquals("31.5\u00A0\u00B0C", BatteryDetailsModel.noBreakUnits("31.5 \u00B0C"))
        assertEquals("1\u00A0h 5\u00A0min", BatteryDetailsModel.noBreakUnits("1 h 5 min"))
        // Words that only start like a unit keep their ordinary space.
        assertEquals("On Wi-Fi at 5\u00A0W", BatteryDetailsModel.noBreakUnits("On Wi-Fi at 5 W"))
        assertEquals("2 Very hot", BatteryDetailsModel.noBreakUnits("2 Very hot"))
    }

    @Test
    fun unsampledIslandTicksPreserveContextAndHeatCrossingUsesHysteresis() {
        var state = BatteryHistoryState()
        state = BatteryHistoryModel.onReading(
            state = state,
            nowMs = base,
            details = reading(
                percent = 80,
                charging = true,
                milliAmps = 2_000,
                tempTenthsC = 400,
                manualBrightness = true,
                network = BatteryNetworkTransport.WIFI,
                habitsContextSampled = true,
            ),
            screenOn = true,
        )
        assertEquals(1, state.levels.size)

        listOf(399, 400, 395, 390).forEachIndexed { idx, temp ->
            state = BatteryHistoryModel.onReading(
                state = state,
                nowMs = base + (idx + 1) * 1_000L,
                details = reading(
                    percent = 80,
                    charging = true,
                    milliAmps = 2_000,
                    tempTenthsC = temp,
                    manualBrightness = null,
                    network = null,
                    habitsContextSampled = false,
                ),
                screenOn = true,
            )
            assertEquals(1, state.levels.size)
        }

        state = BatteryHistoryModel.onReading(
            state = state,
            nowMs = base + 5_000L,
            details = reading(
                percent = 80,
                charging = true,
                milliAmps = 2_000,
                tempTenthsC = 389,
                manualBrightness = null,
                network = null,
                habitsContextSampled = false,
            ),
            screenOn = true,
        )
        assertEquals(2, state.levels.size)
        assertEquals(389, state.levels.last().temperatureTenthsC)
        assertEquals(true, state.levels.last().manualBrightness)
        assertEquals(BatteryNetworkTransport.WIFI, state.levels.last().network)

        state = BatteryHistoryModel.onReading(
            state = state,
            nowMs = base + 6_000L,
            details = reading(
                percent = 80,
                charging = true,
                milliAmps = 2_000,
                tempTenthsC = 385,
                manualBrightness = true,
                network = null,
                habitsContextSampled = true,
            ),
            screenOn = true,
        )
        assertEquals(3, state.levels.size)
        assertNull(state.levels.last().network)
    }

    @Test
    fun spikeReadingsAreIgnoredAndPersistedSpikesSanitized() {
        // 40.4 W / 41.4 W spikes on a 24 W charger must be ignored while credible readings stay.
        assertNull(BatteryHistoryModel.credibleChargeWatts(40.4, 24.0))
        assertNull(BatteryHistoryModel.credibleChargeWatts(41.4, 24.0))
        assertNull(BatteryHistoryModel.credibleChargeWatts(40.4, null))
        assertEquals(24.3, BatteryHistoryModel.credibleChargeWatts(24.3, 24.0)!!, 0.001)
        // Pixel PPS reporting 5 W while delivering 27.3 W stays intact under the 35 W ceiling.
        assertEquals(27.3, BatteryHistoryModel.credibleChargeWatts(27.3, 5.0)!!, 0.001)

        var state = BatteryHistoryState()
        state = BatteryHistoryModel.onReading(state, base, reading(40, charging = true, milliAmps = 4_000, milliVolts = 4_200, chargerMa = 3_000, chargerMv = 8_000))
        state = BatteryHistoryModel.onReading(state, base + 5 * minute, reading(44, charging = true, milliAmps = 9_600, milliVolts = 4_210, chargerMa = 3_000, chargerMv = 8_000))
        assertEquals(16.8, state.open!!.peakWatts!!, 0.01)

        val rawWithSpikes = """{"sessions":[{"s":$base,"e":${base + hour},"sp":20,"ep":90,"w":14.0,"pw":41.4,"cw":24.0}],"open":{"s":$base,"sp":30,"lp":45,"l":${base + minute},"ws":14.0,"wc":1,"pw":40.4,"cw":24.0},"drain":[],"levels":[]}"""
        val decoded = BatteryHistoryModel.fromJson(rawWithSpikes)
        assertNull(decoded.sessions.single().peakWatts)
        assertNull(decoded.open!!.peakWatts)
        assertEquals("24 W charger", BatteryHistoryModel.sessionChargerText(decoded.sessions.single()))
    }

    @Test
    fun chargerCheckHeadlineOmitsRepeatedBadgeAndHabitsExposeWindowLabels() {
        val check = ChargerCheckModel.check(
            reading(85, charging = true, milliAmps = 800, chargerMa = 3_000, chargerMv = 8_000),
            peakWatts = 18.0,
        )!!
        assertEquals("Optimal", ChargerCheckModel.badge(check.speed))
        val headline = ChargerCheckModel.headlineWithoutBadge(check)
        assertFalse(headline.startsWith("Optimal", ignoreCase = true))
        assertTrue(headline.isNotBlank())

        val dayOnlyLevels = listOf(
            LevelSample(base - 2 * hour, 80, charging = false, screenOn = true),
            LevelSample(base - hour, 72, charging = false, screenOn = false),
            LevelSample(base, 71, charging = false, screenOn = false),
        )
        val summary = BatteryHabitsModel.summarize(BatteryHistoryState(levels = dayOnlyLevels), base, zone)
        assertEquals("this week", summary.screenOnWindowLabel)
        assertEquals("this week", summary.standbyWindowLabel)
    }
}
