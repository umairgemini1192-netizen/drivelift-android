package com.drivelift.app.feature.cockpit

import com.drivelift.app.feature.cockpit.hardware.AppBatteryModel
import com.drivelift.app.feature.cockpit.hardware.AppForegroundSpan
import com.drivelift.app.feature.cockpit.hardware.AppUsageEvent
import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryHealth
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryModel
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryState
import com.drivelift.app.feature.cockpit.hardware.BatteryPlug
import com.drivelift.app.feature.cockpit.hardware.BatteryTimelineModel
import com.drivelift.app.feature.cockpit.hardware.ChargerCheckModel
import com.drivelift.app.feature.cockpit.hardware.ChargerSpeed
import com.drivelift.app.feature.cockpit.hardware.HourBucket
import com.drivelift.app.feature.cockpit.hardware.LevelSample
import com.drivelift.app.feature.cockpit.ui.BatteryIntelligenceText
import com.drivelift.app.feature.cockpit.ui.BatteryTileModel
import com.drivelift.app.feature.cockpit.ui.androidFigureRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Battery intelligence (owner request, 17 December 2026): the 24-hour and 7-day record, drain with
 * the screen on and off, the charger check, the per-app estimate and Android's own figures.
 */
// Robolectric because the history store round-trips through org.json, which plain JVM tests stub out.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BatteryIntelligenceTest {

    private val zone: ZoneId = ZoneOffset.UTC
    private val hour = BatteryTimelineModel.HOUR_MS
    private val minute = 60_000L

    /** 17 December 2026, 12:00 UTC. */
    private val noon = 1_797_508_800_000L

    private fun details(
        percent: Int,
        status: BatteryChargeStatus,
        plug: BatteryPlug = if (status == BatteryChargeStatus.DISCHARGING) BatteryPlug.NONE else BatteryPlug.AC,
        milliAmps: Int? = null,
        milliVolts: Int? = 4_000,
        tenthsC: Int? = 300,
        chargerMa: Int? = 3_000,
        chargerMv: Int? = 9_000,
    ) = BatteryDetails(
        percent = percent,
        status = status,
        plug = plug,
        currentMilliAmps = milliAmps,
        voltageMilliVolts = milliVolts,
        temperatureTenthsC = tenthsC,
        health = BatteryHealth.GOOD,
        technology = "Li-ion",
        chargeMilliAmpHours = 2_500,
        cycleCount = null,
        systemChargeTimeRemainingMs = null,
        chargerMaxMilliAmps = chargerMa,
        chargerMaxMilliVolts = chargerMv,
    )

    @Test
    fun theLevelRecordKeepsOnlyChangesAndOneWeek() {
        var levels = BatteryTimelineModel.onLevel(emptyList(), noon, 80, charging = false, screenOn = true)
        levels = BatteryTimelineModel.onLevel(levels, noon + minute, 80, charging = false, screenOn = true)
        assertEquals("Same level, charger and screen: nothing new", 1, levels.size)
        levels = BatteryTimelineModel.onLevel(levels, noon + 2 * minute, 80, charging = false, screenOn = false)
        levels = BatteryTimelineModel.onLevel(levels, noon + 3 * minute, 79, charging = false, screenOn = false)
        assertEquals(3, levels.size)
        val later = noon + BatteryTimelineModel.KEEP_MS + 10 * minute
        levels = BatteryTimelineModel.onLevel(levels, later, 50, charging = false, screenOn = false)
        assertEquals(listOf(LevelSample(later, 50, false, false)), levels)
        // A reading timed just before the last one arrived late: it is ignored, not a reset.
        val late = BatteryTimelineModel.onLevel(levels, later - 30_000L, 49, charging = false, screenOn = true)
        assertTrue(late === levels)
        // A clock set back starts the record again instead of making negative stretches.
        assertEquals(1, BatteryTimelineModel.onLevel(levels, later - hour, 50, charging = true, screenOn = true).size)
    }

    @Test
    fun eachHourSplitsChargingFromUseWithTheScreenOnAndOff() {
        val levels = listOf(
            LevelSample(noon - 3 * hour + 5 * minute, 60, charging = false, screenOn = true),
            LevelSample(noon - 3 * hour + 40 * minute, 55, charging = false, screenOn = false),
            LevelSample(noon - 2 * hour + 30 * minute, 53, charging = true, screenOn = false),
            LevelSample(noon - hour + 10 * minute, 80, charging = false, screenOn = true),
            LevelSample(noon + 20 * minute, 78, charging = false, screenOn = true),
        )
        val hours = BatteryTimelineModel.hourly(levels, noon + 30 * minute, zone)
        assertEquals(24, hours.size)
        assertEquals(noon, hours.last().startMs)
        val nine = hours.first { it.startMs == noon - 3 * hour }
        assertEquals(HourBucket(noon - 3 * hour, 0, 5, 0), nine)
        val ten = hours.first { it.startMs == noon - 2 * hour }
        assertEquals(2, ten.drainedScreenOff)
        val eleven = hours.first { it.startMs == noon - hour }
        assertEquals(27, eleven.chargedPercent)
        assertEquals(2, hours.last().drainedScreenOn)
        assertEquals("Used 9% and charged 27% in the last 24 hours.", BatteryIntelligenceText.dayTotals(hours))
        // Ties go to the later hour.
        assertEquals(listOf(nine, hours.last(), ten), BatteryTimelineModel.busiestHours(hours))
    }

    @Test
    fun theWeekGroupsByDayAndTheRatesSplitByScreen() {
        val yesterday = noon - 24 * hour
        val levels = listOf(
            LevelSample(yesterday, 100, charging = false, screenOn = true),
            LevelSample(yesterday + hour, 90, charging = false, screenOn = false),
            LevelSample(yesterday + 5 * hour, 86, charging = true, screenOn = false),
            LevelSample(noon - hour, 100, charging = false, screenOn = true),
            LevelSample(noon, 94, charging = false, screenOn = false),
        )
        val days = BatteryTimelineModel.daily(levels, noon + hour, zone)
        assertEquals(7, days.size)
        assertEquals(LocalDate.of(2026, 12, 17), days.last().date)
        assertEquals(14, days[5].drainedPercent)
        assertEquals(14, days[6].chargedPercent)
        assertEquals(6, days[6].drainedPercent)
        val drain = BatteryTimelineModel.screenDrain(levels, noon + hour, windowMs = 2 * BatteryTimelineModel.DAY_MS)
        // Screen on: 10% in the first hour and 6% in the last, over 2 hours.
        assertEquals(8.0, drain.screenOnPerHour!!, 0.001)
        // Screen off: 4% over 4 hours, plus the hour since the last sample with no change yet.
        assertEquals(0.8, drain.screenOffPerHour!!, 0.001)
        assertEquals("On battery: 8.0% an hour with the screen on, 0.8% with it off.", BatteryIntelligenceText.screenRates(drain))
        assertEquals("Today", BatteryIntelligenceText.dayTitle(days[6].date, days[6].date))
        assertEquals("Mon 14 Dec", BatteryIntelligenceText.dayTitle(LocalDate.of(2026, 12, 14), days[6].date))
    }

    @Test
    fun theChargerCheckSaysPeakOptimalModerateOrSlow() {
        // A 27 W charger (9 V, 3 A).
        val peak = ChargerCheckModel.check(details(40, BatteryChargeStatus.CHARGING, milliAmps = 4_500), null)!!
        assertEquals(ChargerSpeed.PEAK, peak.speed)
        assertEquals(18.0, peak.nowWatts!!, 0.001)
        assertEquals(27.0, peak.ratingWatts!!, 0.001)
        assertEquals(ChargerSpeed.MODERATE, ChargerCheckModel.check(details(40, BatteryChargeStatus.CHARGING, milliAmps = 2_500), null)!!.speed)
        assertEquals(ChargerSpeed.SLOW, ChargerCheckModel.check(details(40, BatteryChargeStatus.CHARGING, milliAmps = 1_000), null)!!.speed)
        val usb = ChargerCheckModel.check(details(40, BatteryChargeStatus.CHARGING, plug = BatteryPlug.USB, milliAmps = 500), null)!!
        assertEquals("Slow: USB port", usb.title)
        val taper = ChargerCheckModel.check(details(85, BatteryChargeStatus.CHARGING, milliAmps = 800), 19.5)!!
        assertEquals(ChargerSpeed.OPTIMAL, taper.speed)
        assertEquals(19.5, taper.peakWatts!!, 0.001)
        assertEquals("Optimal: slowed by heat", ChargerCheckModel.check(details(40, BatteryChargeStatus.CHARGING, milliAmps = 1_000, tenthsC = 415), null)!!.title)
        assertEquals("Optimal: battery full", ChargerCheckModel.check(details(100, BatteryChargeStatus.FULL, milliAmps = 0), null)!!.title)
        assertEquals("Optimal: charging paused by the phone", ChargerCheckModel.check(details(80, BatteryChargeStatus.NOT_CHARGING, milliAmps = 0), null)!!.title)
        val unrated = ChargerCheckModel.check(details(40, BatteryChargeStatus.CHARGING, milliAmps = 4_500, chargerMa = null), null)!!
        assertEquals(ChargerSpeed.PEAK, unrated.speed)
        assertNull(unrated.ratingWatts)
        assertNull(ChargerCheckModel.check(details(40, BatteryChargeStatus.DISCHARGING, milliAmps = -400), null))
    }

    @Test
    fun aLowFigureAfterAHighPeakOrWhileWarmIsThePhoneNotTheCable() {
        // Pixel 8 Pro report of 17 December 2026: 24 W charger, 5.8 W now after an 18.0 W peak, 38.4 °C, 44%.
        fun pixel(tenthsC: Int, peak: Double?) = ChargerCheckModel.check(
            details(44, BatteryChargeStatus.CHARGING, milliAmps = 1_450, tenthsC = tenthsC, chargerMa = 3_000, chargerMv = 8_000),
            peak,
        )!!
        val warm = pixel(384, 18.0)
        assertEquals(ChargerSpeed.OPTIMAL, warm.speed)
        assertEquals("Optimal: slowed as the battery warms", warm.title)
        assertTrue(warm.detail, warm.detail.contains("18.0 W earlier"))
        assertTrue(warm.detail, !warm.detail.contains("cable,"))
        val cool = pixel(330, 18.0)
        assertEquals("Optimal: the phone slowed charging", cool.title)
        assertTrue(cool.detail, cool.detail.contains("5.8 W is going in now"))
        // A middling peak earlier makes it moderate, not slow.
        assertEquals("Moderate: slower than earlier", pixel(330, 9.0).title)
        // Only a charge that stayed low the whole time points at the cable.
        val low = pixel(330, 6.0)
        assertEquals(ChargerSpeed.SLOW, low.speed)
        assertTrue(low.detail, low.detail.contains("Try another cable"))
        // Without a rating: a fast peak earlier means the phone slowed it.
        val unrated = ChargerCheckModel.check(
            details(44, BatteryChargeStatus.CHARGING, milliAmps = 1_450, tenthsC = 330, chargerMa = null),
            18.0,
        )!!
        assertEquals("Optimal: the phone slowed charging", unrated.title)
    }

    @Test
    fun theMainScreenTileShowsTheLevelThePowerAndTheCheck() {
        // Charging at 3,469 mA (13.9 W) from a 27 W charger, 38.4 °C, 44%, after an 18.0 W peak.
        val charging = details(44, BatteryChargeStatus.CHARGING, milliAmps = 3_469, tenthsC = 384)
        val power = BatteryTileModel.text(charging, 18.0, nowMs = 0L)
        assertEquals("Battery 44%", power.title)
        assertEquals("13.9 W \u00B7 3,469 mA", power.subtitle)
        assertTrue(power.isCharging)
        // Every other five seconds the line shows the charger check and the temperature.
        val check = BatteryTileModel.text(charging, 18.0, nowMs = BatteryTileModel.SWAP_MS)
        assertEquals("Optimal \u00B7 38\u00B0C", check.subtitle)
        val onBattery = details(60, BatteryChargeStatus.DISCHARGING, milliAmps = -500, tenthsC = 310)
        assertEquals("Battery 60%", BatteryTileModel.text(onBattery, null, 0L).title)
        assertTrue(BatteryTileModel.text(onBattery, null, 0L).subtitle.endsWith("left"))
        assertEquals("500 mA \u00B7 31\u00B0C", BatteryTileModel.text(onBattery, null, BatteryTileModel.SWAP_MS).subtitle)
        assertEquals(BatteryTileModel.IDLE_LINE, BatteryTileModel.text(BatteryDetails.Unknown, null, 0L).subtitle)
    }

    @Test
    fun appsWithoutALabelGetAReadableName() {
        assertEquals("Pixel Launcher", AppBatteryModel.fallbackLabel("com.google.android.apps.nexuslauncher"))
        assertEquals("Notes", AppBatteryModel.fallbackLabel("com.example.notes"))
        assertEquals("Plain", AppBatteryModel.fallbackLabel("plain"))
    }

    @Test
    fun daysBeforeTheFirstReadingShowNoData() {
        val levels = listOf(
            LevelSample(noon - 26 * hour, 80, charging = false, screenOn = true),
            LevelSample(noon - hour, 70, charging = false, screenOn = true),
        )
        val days = BatteryTimelineModel.daily(levels, noon, zone)
        // The first reading was yesterday morning (UTC), so the five days before have no data.
        assertEquals(listOf(false, false, false, false, false, true, true), days.map { it.hasData })
        assertTrue(BatteryTimelineModel.daily(emptyList(), noon, zone).none { it.hasData })
    }

    @Test
    fun aChargeKeepsItsPeakAndChargerAndTheRecordSurvivesARestart() {
        var state = BatteryHistoryState()
        state = BatteryHistoryModel.onReading(state, noon, details(30, BatteryChargeStatus.CHARGING, milliAmps = 4_000), screenOn = false)
        state = BatteryHistoryModel.onReading(state, noon + 10 * minute, details(40, BatteryChargeStatus.CHARGING, milliAmps = 5_000), screenOn = false)
        state = BatteryHistoryModel.onReading(state, noon + 20 * minute, details(48, BatteryChargeStatus.CHARGING, milliAmps = 3_000), screenOn = true)
        assertEquals(20.0, state.open!!.peakWatts!!, 0.001)
        state = BatteryHistoryModel.onReading(state, noon + 30 * minute, details(50, BatteryChargeStatus.DISCHARGING, milliAmps = -300), screenOn = true)
        val session = state.sessions.first()
        assertEquals(20.0, session.peakWatts!!, 0.001)
        assertEquals(27.0, session.chargerWatts!!, 0.001)
        assertEquals("Peak 20.0 W from a 27 W charger", BatteryHistoryModel.sessionChargerText(session))
        assertEquals(listOf(30, 40, 48, 50), state.levels.map { it.percent })
        assertEquals(listOf(true, true, true, false), state.levels.map { it.charging })
        assertEquals(listOf(false, false, true, true), state.levels.map { it.screenOn })
        assertEquals(state, BatteryHistoryModel.fromJson(BatteryHistoryModel.toJson(state)))
        // A null screen state keeps the last one, so a reading without it adds nothing new.
        val same = BatteryHistoryModel.onReading(state, noon + 31 * minute, details(50, BatteryChargeStatus.DISCHARGING, milliAmps = -300))
        assertEquals(state.levels, same.levels)
    }

    @Test
    fun screenTimeSpansFollowEveryActivityAndEndWhenTheScreenGoesOff() {
        val from = noon - 2 * hour
        val events = listOf(
            // Opened before the window: counted from its start.
            AppUsageEvent(from - 10 * minute, "com.youtube", "Main", AppUsageEvent.Kind.RESUMED),
            // A second activity of the same app opens before the first one pauses.
            AppUsageEvent(from + 5 * minute, "com.youtube", "Player", AppUsageEvent.Kind.RESUMED),
            AppUsageEvent(from + 6 * minute, "com.youtube", "Main", AppUsageEvent.Kind.PAUSED),
            AppUsageEvent(from + 20 * minute, "com.youtube", "Player", AppUsageEvent.Kind.PAUSED),
            AppUsageEvent(from + 30 * minute, "com.whatsapp", "Chat", AppUsageEvent.Kind.RESUMED),
            AppUsageEvent(from + 40 * minute, "", null, AppUsageEvent.Kind.SCREEN_OFF),
            AppUsageEvent(from + 100 * minute, "com.chrome", "Tab", AppUsageEvent.Kind.RESUMED),
        )
        val spans = AppBatteryModel.spans(events, from, noon)
        assertEquals(
            listOf(
                AppForegroundSpan("com.youtube", from, from + 20 * minute),
                AppForegroundSpan("com.whatsapp", from + 30 * minute, from + 40 * minute),
                AppForegroundSpan("com.chrome", from + 100 * minute, noon),
            ),
            spans,
        )
    }

    @Test
    fun eachHoursScreenOnUseIsSharedByScreenTime() {
        val hours = listOf(
            HourBucket(noon - hour, chargedPercent = 0, drainedScreenOn = 6, drainedScreenOff = 2),
            HourBucket(noon, chargedPercent = 0, drainedScreenOn = 1, drainedScreenOff = 0),
        )
        val spans = listOf(
            AppForegroundSpan("com.youtube", noon - hour, noon - 20 * minute),
            AppForegroundSpan("com.whatsapp", noon - 20 * minute, noon),
            AppForegroundSpan("com.whatsapp", noon, noon + 30 * minute),
        )
        val estimates = AppBatteryModel.estimates(spans, hours)
        assertEquals(listOf("com.youtube", "com.whatsapp"), estimates.map { it.packageName })
        assertEquals(4.0, estimates[0].estimatedPercent, 0.001)
        assertEquals(3.0, estimates[1].estimatedPercent, 0.001)
        assertEquals(40 * minute, estimates[0].foregroundMs)
        assertEquals(50 * minute, estimates[1].foregroundMs)
        assertEquals(noon - hour, estimates[0].busiestHourStartMs)
        assertEquals("4% est.", AppBatteryModel.estimateText(estimates[0].estimatedPercent))
        assertEquals("Under 1% est.", AppBatteryModel.estimateText(0.4))
        assertEquals("40 min on screen", AppBatteryModel.screenTimeText(estimates[0].foregroundMs))
        assertEquals("com.youtube", AppBatteryModel.topAppInHour(spans, noon - hour))
        assertEquals(
            "11 AM to 12 PM: used 8%, mostly YouTube",
            BatteryIntelligenceText.busyHourLine(hours[0], "YouTube", zone),
        )
    }

    @Test
    fun androidsOwnFiguresAreReadPerAppAndMergedByName() {
        val text = """
            9,0,l,pws,4950,820.5,700,760
            9,0,l,pwi,scrn,120.0,0,0,0
            9,10153,l,pwi,uid,312.4,0,80.1,2.0
            9,10153,l,pwi,uid,10.0,0,0,0
            9,1000,l,pwi,uid,90.0,0,0,0
            9,1041,l,pwi,uid,30.0,0,0,0
            9,10200,l,pwi,uid,nonsense,0,0,0
            9,10201,l,pwi,uid,57.6,0,0,0
            garbage line
        """.trimIndent()
        val stats = AppBatteryModel.parseCheckin(text)
        assertEquals(4950.0, stats.capacityMilliAmpHours!!, 0.001)
        assertEquals(listOf(10153, 1000, 10201, 1041), stats.apps.map { it.uid })
        assertEquals(322.4, stats.apps[0].milliAmpHours, 0.001)
        assertTrue(AppBatteryModel.isSystemUid(1041))
        assertTrue(AppBatteryModel.isSystemUid(1_001_000))
        val rows = androidFigureRows(stats, labelFor = { uid ->
            when {
                AppBatteryModel.isSystemUid(uid) -> "Android system"
                uid == 10153 -> "YouTube"
                else -> "Chrome"
            }
        })
        assertEquals(
            listOf("YouTube" to "322 mAh, 64%", "Android system" to "120 mAh, 24%", "Chrome" to "58 mAh, 12%"),
            rows,
        )
        assertNotNull(stats)
    }

    // Owner report, 18 December 2026: the 24-hour chart was "bars only". It now draws the level line.
    @Test
    fun levelLineCarriesTheLevelInFromBeforeTheWindowAndEndsAtNow() {
        val hour = BatteryTimelineModel.HOUR_MS
        val now = 100 * hour
        val start = now - 24 * hour
        val levels = listOf(
            LevelSample(start - 3 * hour, 80, charging = false, screenOn = false),
            LevelSample(start + 2 * hour, 70, charging = true, screenOn = false),
            LevelSample(now - hour, 95, charging = false, screenOn = true),
        )
        val line = BatteryTimelineModel.levelLine(levels, start, now)
        assertEquals(listOf(start, start + 2 * hour, now - hour, now), line.map { it.timeMs })
        assertEquals(listOf(80, 70, 95, 95), line.map { it.percent })
        assertTrue(line[1].charging)
        assertEquals(80, BatteryTimelineModel.levelAt(levels, start + hour))
        assertEquals(70, BatteryTimelineModel.levelAt(levels, start + 2 * hour))
        assertNull(BatteryTimelineModel.levelAt(levels, start - 4 * hour))
    }

    @Test
    fun levelLineStartsAtTheFirstReadingWhenDriveLiftStartedInsideTheWindow() {
        val hour = BatteryTimelineModel.HOUR_MS
        val now = 100 * hour
        val start = now - 24 * hour
        val levels = listOf(LevelSample(start + 5 * hour, 60, charging = false, screenOn = false))
        val line = BatteryTimelineModel.levelLine(levels, start, now)
        assertEquals(listOf(start + 5 * hour, now), line.map { it.timeMs })
        assertEquals(start + 5 * hour, BatteryTimelineModel.firstReadingMs(levels))
        assertTrue(BatteryTimelineModel.levelLine(emptyList(), start, now).isEmpty())
    }

    @Test
    fun hourReadoutSaysWhatTheHourDidInPlainWords() {
        val busy = HourBucket(0L, chargedPercent = 0, drainedScreenOn = 5, drainedScreenOff = 1)
        assertEquals(
            "Battery 84% to 78%. Used 6%: 5% with the screen on, 1% with it off. Mostly YouTube on screen.",
            BatteryIntelligenceText.hourReadout(busy, 84, 78, "YouTube", recorded = true),
        )
        val charge = HourBucket(0L, chargedPercent = 30, drainedScreenOn = 0, drainedScreenOff = 0)
        assertEquals("Battery 62% to 92%. Charged 30%.", BatteryIntelligenceText.hourReadout(charge, 62, 92, "YouTube", recorded = true))
        val quiet = HourBucket(0L, 0, 0, 0)
        assertEquals("Battery stayed at 100%.", BatteryIntelligenceText.hourReadout(quiet, 100, 100, null, recorded = true))
        val standby = HourBucket(0L, 0, 0, 2)
        assertEquals("Battery 50% to 48%. Used 2%, all with the screen off.", BatteryIntelligenceText.hourReadout(standby, 50, 48, "Chrome", recorded = true))
        assertEquals(
            "No readings for this hour. DriveLift had not started recording yet.",
            BatteryIntelligenceText.hourReadout(quiet, null, null, null, recorded = false),
        )
    }
}
