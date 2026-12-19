package com.drivelift.app.feature.cockpit

import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryHealth
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryModel
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryState
import com.drivelift.app.feature.cockpit.hardware.BatteryPlug
import com.drivelift.app.feature.cockpit.ui.ChargingIslandCardModel
import com.drivelift.app.feature.cockpit.ui.DrainWarningTracker
import com.drivelift.app.feature.cockpit.ui.IdlePillLayoutMath
import com.drivelift.app.feature.cockpit.ui.IslandBatteryChipMode
import com.drivelift.app.feature.cockpit.ui.IslandBatteryChipModel
import com.drivelift.app.feature.cockpit.ui.IslandChipFit
import com.drivelift.app.feature.cockpit.ui.IslandLeftClusterMath
import com.drivelift.app.feature.cockpit.ui.computeSafePillMaxWidthDp
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetModel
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
 * PR-3 (owner requests, 12 December 2026, on a Google Pixel 8 Pro): the island's charging pill,
 * the charge history and time left, the high drain warning, and the Wi-Fi arcs that stay beside
 * the speeds while an upload or any other activity owns the pill.
 */
// Robolectric because the history store round-trips through org.json, which plain JVM tests stub out.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IslandChargingAndHistoryTest {

    private fun reading(
        percent: Int,
        charging: Boolean,
        milliAmps: Int,
        status: BatteryChargeStatus = if (charging) BatteryChargeStatus.CHARGING else BatteryChargeStatus.DISCHARGING,
    ) = BatteryDetails(
        percent = percent,
        status = status,
        plug = if (charging || status == BatteryChargeStatus.FULL) BatteryPlug.AC else BatteryPlug.NONE,
        currentMilliAmps = milliAmps,
        voltageMilliVolts = 4_000,
        temperatureTenthsC = 300,
        health = BatteryHealth.GOOD,
        technology = "Li-ion",
        chargeMilliAmpHours = 2_500,
        cycleCount = null,
        systemChargeTimeRemainingMs = 50L * 60_000L,
    )

    private val minute = 60_000L
    private val start = 1_765_000_000_000L

    // ---- Charge history -------------------------------------------------------------------

    @Test
    fun aChargeIsRecordedFromPlugInToUnplugWithItsAverageWatts() {
        var state = BatteryHistoryState()
        state = BatteryHistoryModel.onReading(state, start, reading(23, charging = true, milliAmps = 3_000))
        state = BatteryHistoryModel.onReading(state, start + 30 * minute, reading(60, charging = true, milliAmps = 2_000))
        state = BatteryHistoryModel.onReading(state, start + 95 * minute, reading(100, charging = false, milliAmps = -300))

        val last = BatteryHistoryModel.lastCharge(state)
        assertNotNull(last)
        assertEquals(23, last!!.startPercent)
        assertEquals(100, last.endPercent)
        assertEquals(95L, last.durationMinutes)
        // 3000 mA and 2000 mA at 4 V average 10 W.
        assertEquals(10.0, last.averageWatts!!, 0.01)
        assertNull(state.open)
        assertEquals("23% to 100% in 1 h 35 min, 10.0 W average", BatteryHistoryModel.sessionSummary(last))
    }

    @Test
    fun aPlugInUnderAMinuteIsNotKept() {
        var state = BatteryHistoryState()
        state = BatteryHistoryModel.onReading(state, start, reading(50, charging = true, milliAmps = 1_000))
        state = BatteryHistoryModel.onReading(state, start + 20_000L, reading(50, charging = false, milliAmps = -300))
        assertTrue(state.sessions.isEmpty())
    }

    @Test
    fun onlyTheLastSevenChargesAreShownAndTheHistoryKeepsFifty() {
        var state = BatteryHistoryState()
        var now = start
        repeat(60) {
            state = BatteryHistoryModel.onReading(state, now, reading(40, charging = true, milliAmps = 2_000))
            now += 10 * minute
            state = BatteryHistoryModel.onReading(state, now, reading(60, charging = false, milliAmps = -300))
            now += 10 * minute
        }
        assertEquals(BatteryHistoryModel.MAX_SESSIONS, state.sessions.size)
        assertEquals(7, BatteryHistoryModel.recent(state).size)
    }

    @Test
    fun timeLeftComesFromTheRecentDrainOnBattery() {
        var state = BatteryHistoryState()
        // 80% to 70% over one hour: 10% an hour, so 70% lasts about 7 hours.
        state = BatteryHistoryModel.onReading(state, start, reading(80, charging = false, milliAmps = -400))
        state = BatteryHistoryModel.onReading(state, start + 60 * minute, reading(70, charging = false, milliAmps = -400))
        val now = start + 60 * minute
        assertEquals(10.0, BatteryHistoryModel.drainPercentPerHour(state, now)!!, 0.01)
        assertEquals(420L, BatteryHistoryModel.minutesLeftOnBattery(state, now, reading(70, charging = false, milliAmps = -400)))
        assertEquals("About 7 h at your current use", BatteryHistoryModel.timeLeftText(420L))
        // On the charger there is no time left on battery.
        assertNull(BatteryHistoryModel.minutesLeftOnBattery(state, now, reading(70, charging = true, milliAmps = 2_000)))
    }

    @Test
    fun withoutEnoughHistoryTimeLeftUsesTheCurrentDraw() {
        val state = BatteryHistoryState()
        // 2500 mAh left at 500 mA lasts 5 hours.
        assertEquals(300L, BatteryHistoryModel.minutesLeftOnBattery(state, start, reading(60, charging = false, milliAmps = -500)))
    }

    @Test
    fun theHistorySurvivesARestart() {
        var state = BatteryHistoryState()
        state = BatteryHistoryModel.onReading(state, start, reading(20, charging = true, milliAmps = 3_000))
        state = BatteryHistoryModel.onReading(state, start + 40 * minute, reading(80, charging = false, milliAmps = -300))
        val restored = BatteryHistoryModel.fromJson(BatteryHistoryModel.toJson(state))
        assertEquals(state, restored)
        assertEquals(BatteryHistoryState(), BatteryHistoryModel.fromJson("not json"))
    }

    @Test
    fun theCardListsTheLastChargeAndTheOlderOnes() {
        var state = BatteryHistoryState()
        var now = start
        repeat(3) {
            state = BatteryHistoryModel.onReading(state, now, reading(30, charging = true, milliAmps = 2_000))
            now += 60 * minute
            state = BatteryHistoryModel.onReading(state, now, reading(90, charging = false, milliAmps = -300))
            now += 60 * minute
        }
        val lines = ChargingIslandCardModel.historyLines(state, reading(88, charging = false, milliAmps = -500), now)
        assertTrue(lines.lastCharge.orEmpty().contains("30% to 90% in 1 h"))
        assertEquals(2, lines.recent.size)
        assertTrue(lines.timeLeft.orEmpty().startsWith("About "))
        val onCharger = ChargingIslandCardModel.historyLines(state, reading(88, charging = true, milliAmps = 2_000), now)
        assertNull(onCharger.timeLeft)
    }

    // ---- Battery chip ---------------------------------------------------------------------

    private val notTimeMoment = start - Math.floorMod(start, 60_000L) + 30_000L
    private val timeMoment = start - Math.floorMod(start, 60_000L) + 2_000L

    @Test
    fun whileChargingTheChipShowsLevelAndWatts() {
        val chip = IslandBatteryChipModel.state(reading(63, charging = true, milliAmps = 3_000), notTimeMoment, null, false)!!
        assertEquals(IslandBatteryChipMode.CHARGING, chip.mode)
        assertEquals("63%", chip.topText)
        assertEquals("12W", chip.bottomText)
    }

    @Test
    fun whileChargingTheChipAlsoShowsTheCurrentInMilliAmps() {
        // Owner request, 15 December 2026: the charging current in the pill, swapping with the watts.
        val currentMoment = notTimeMoment + IslandBatteryChipModel.CURRENT_SWAP_MS
        assertTrue(IslandBatteryChipModel.isCurrentMoment(currentMoment))
        assertFalse(IslandBatteryChipModel.isCurrentMoment(notTimeMoment))
        val chip = IslandBatteryChipModel.state(reading(32, charging = true, milliAmps = 2_583), currentMoment, null, false)!!
        assertEquals(IslandBatteryChipMode.CHARGING, chip.mode)
        assertEquals("2583", chip.topText)
        assertEquals("mA", chip.bottomText)
        assertTrue(chip.spokenDescription.contains("2583 milliamps"))
        // The time left still takes the first 5 s of each minute.
        val timeLeft = IslandBatteryChipModel.state(reading(32, charging = true, milliAmps = 2_583), timeMoment, null, false)!!
        assertEquals(IslandBatteryChipMode.TIME_LEFT, timeLeft.mode)
    }

    @Test
    fun atAHundredPercentTheChipReadsFull() {
        val full = reading(100, charging = false, milliAmps = 0, status = BatteryChargeStatus.FULL)
        val chip = IslandBatteryChipModel.state(full, timeMoment, null, false)!!
        assertEquals(IslandBatteryChipMode.FULL, chip.mode)
        assertEquals("Full", chip.topText)
    }

    @Test
    fun forFiveSecondsEachMinuteTheChipShowsTimeLeft() {
        assertTrue(IslandBatteryChipModel.isTimeMoment(timeMoment))
        assertFalse(IslandBatteryChipModel.isTimeMoment(notTimeMoment))
        assertFalse(IslandBatteryChipModel.isTimeMoment(timeMoment + 5_000L))

        val charging = IslandBatteryChipModel.state(reading(63, charging = true, milliAmps = 3_000), timeMoment, null, false)!!
        assertEquals(IslandBatteryChipMode.TIME_LEFT, charging.mode)
        assertEquals("full", charging.bottomText)

        val onBattery = IslandBatteryChipModel.state(reading(70, charging = false, milliAmps = -400), timeMoment, 540L, false)!!
        assertEquals(IslandBatteryChipMode.TIME_LEFT, onBattery.mode)
        assertEquals("9h00", onBattery.topText)
        assertEquals("left", onBattery.bottomText)

        // On battery outside that moment there is nothing to show, so the pill stays as it was.
        assertNull(IslandBatteryChipModel.state(reading(70, charging = false, milliAmps = -400), notTimeMoment, 540L, false))
    }

    @Test
    fun chipTextStaysWithinFourCharacters() {
        listOf(1L, 45L, 65L, 599L, 600L, 5_000L, 99_999L).forEach {
            assertTrue(IslandBatteryChipModel.compactDuration(it).length <= IslandBatteryChipModel.MAX_CHARS)
        }
        assertEquals("7.5W", IslandBatteryChipModel.wattsText(7.5))
        assertEquals("120W", IslandBatteryChipModel.wattsText(120.0))
        assertEquals("1950", IslandBatteryChipModel.milliAmpsText(1_950))
        assertEquals("12A", IslandBatteryChipModel.milliAmpsText(12_000))
    }

    // ---- High drain warning ---------------------------------------------------------------

    @Test
    fun drainOver1800MilliAmpsForTenSecondsWarnsAndClearsWhenItDrops() {
        val tracker = DrainWarningTracker()
        val heavy = reading(70, charging = false, milliAmps = -2_100)
        assertFalse(tracker.update(start, heavy, 1_800))
        assertFalse(tracker.update(start + 9_000L, heavy, 1_800))
        assertTrue(tracker.update(start + 10_000L, heavy, 1_800))
        val chip = IslandBatteryChipModel.state(heavy, notTimeMoment, null, drainWarning = true)!!
        assertEquals(IslandBatteryChipMode.DRAIN_WARNING, chip.mode)
        assertEquals("2100", chip.topText)
        assertEquals("mA", chip.bottomText)

        assertFalse(tracker.update(start + 11_000L, reading(70, charging = false, milliAmps = -900), 1_800))
        // The ten seconds start again after a drop.
        assertFalse(tracker.update(start + 12_000L, heavy, 1_800))
    }

    @Test
    fun theOwnersOwnThresholdIsUsedAndTheChargerNeverWarns() {
        val tracker = DrainWarningTracker()
        val medium = reading(70, charging = false, milliAmps = -1_300)
        tracker.update(start, medium, 1_200)
        assertTrue(tracker.update(start + 10_000L, medium, 1_200))

        val charger = DrainWarningTracker()
        val fastCharge = reading(40, charging = true, milliAmps = 4_000)
        charger.update(start, fastCharge, 1_800)
        assertFalse(charger.update(start + 30_000L, fastCharge, 1_800))
    }

    @Test
    fun pixelMicroampReadingsBecomeMilliamps() {
        // The Pixel 8 Pro reports microamps, negative on battery.
        assertEquals(1_850L, CockpitWidgetModel.normalizeMicroAmpsToMilliAmps(-1_850_000L))
        // Phones that report milliamps directly keep their figure.
        assertEquals(1_850L, CockpitWidgetModel.normalizeMicroAmpsToMilliAmps(-1_850L))
    }

    // ---- Wi-Fi arcs beside the speeds -----------------------------------------------------

    @Test
    fun arcsAndSignalShowBesideAnUploadOnAPixel8Pro() {
        // Pixel 8 Pro: about 448 dp wide with a centre punch-hole. The upload pill shows 1.7M and 43K.
        val pillMax = computeSafePillMaxWidthDp(
            screenWidthDp = 448,
            widthDeltaDp = 0,
            hasSatelliteBubble = false,
        ).toFloat() - Tokens.Medium.value * 2f
        val stretched = computeSafePillMaxWidthDp(
            screenWidthDp = 448,
            widthDeltaDp = 0,
            hasSatelliteBubble = false,
            stretchDp = Tokens.Cockpit.IdleWifiStretch.value.toInt(),
        ).toFloat() - Tokens.Medium.value * 2f
        val cutout = 32f
        val base = IdlePillLayoutMath.compute(
            maxContentWidthDp = pillMax,
            measuredCutoutWidthDp = cutout,
            hasUploadTraffic = true,
            hasDownloadTraffic = true,
            uploadBytesPerSec = 1_700_000L,
            downloadBytesPerSec = 43_000L,
        )
        val need = IslandLeftClusterMath.fullWidthDp(
            hasActivityIcon = true,
            figureText = "-71",
            hasChip = false,
            fontScale = 1f,
        )
        val layout = IdlePillLayoutMath.ensureLeftRoom(
            layout = base,
            needDp = need,
            maxContentWidthDp = maxOf(stretched, pillMax),
            symmetric = true,
            minCenterGapDp = cutout + Tokens.Tiny.value * 2f,
        )
        val plan = IslandLeftClusterMath.plan(
            roomDp = layout.leftContentWidthDp,
            hasActivityIcon = true,
            figureText = "-71",
            hasChip = false,
        )
        assertTrue("arcs are shown", plan.showArcs)
        assertTrue("signal figure is shown", plan.showFigure)
        // The pill still keeps the camera clear.
        assertTrue(layout.centerGapDp >= cutout)
    }

    @Test
    fun whenRoomIsShortTheArcsGiveWayBeforeTheChipText() {
        // Pixel 8 Pro report, 17 December 2026: a few dp short, the chip lost its watts and mA.
        val full = IslandLeftClusterMath.fullWidthDp(
            hasActivityIcon = false,
            figureText = "-68",
            hasChip = true,
            fontScale = 1f,
        )
        val roomy = IslandLeftClusterMath.plan(full, hasActivityIcon = false, figureText = "-68", hasChip = true)
        assertEquals(IslandChipFit.FULL, roomy.chip)
        assertTrue(roomy.showArcs && roomy.showFigure && !roomy.tightArcs)

        // A little short: the arcs move up to the figure and the chip keeps its text.
        val snug = IslandLeftClusterMath.plan(full - 3f, hasActivityIcon = false, figureText = "-68", hasChip = true)
        assertEquals(IslandChipFit.FULL, snug.chip)
        assertTrue(snug.showArcs && snug.showFigure && snug.tightArcs)

        // Shorter still: the arcs give way, the coloured figure and the chip's text stay.
        val tight = IslandLeftClusterMath.plan(full - 10f, hasActivityIcon = false, figureText = "-68", hasChip = true)
        assertEquals(IslandChipFit.FULL, tight.chip)
        assertTrue(!tight.showArcs && tight.showFigure)

        // Only when even that does not fit does the chip fall back to the battery alone.
        val figureAndFullChip = IslandLeftClusterMath.widthDp(tight, "-68", 1f)
        val narrow = IslandLeftClusterMath.plan(figureAndFullChip - 1f, hasActivityIcon = false, figureText = "-68", hasChip = true)
        assertEquals(IslandChipFit.GLYPH, narrow.chip)
        assertTrue(narrow.showFigure)

        // With no chip the Wi-Fi order is as before: arcs and figure, then the figure alone.
        val noChip = IslandLeftClusterMath.plan(full - 10f, hasActivityIcon = false, figureText = "-68", hasChip = false)
        assertTrue(noChip.showArcs && noChip.showFigure)
    }
}
