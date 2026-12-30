package com.drivelift.app.feature.cockpit.launcher

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.hardware.AppBatteryEstimate
import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryState
import com.drivelift.app.feature.cockpit.hardware.BatteryPlug
import com.drivelift.app.feature.cockpit.hardware.ChargeSession
import com.drivelift.app.feature.cockpit.hardware.HeatEstimateInputs
import com.drivelift.app.feature.cockpit.hardware.HeatRiseEpisode
import com.drivelift.app.feature.cockpit.hardware.HeatRiseLogState
import com.drivelift.app.feature.cockpit.hardware.LevelSample
import com.drivelift.app.feature.cockpit.hardware.OpenCharge
import com.drivelift.app.feature.cockpit.launcher.LauncherPanels.Companion.putApps
import com.drivelift.app.feature.cockpit.launcher.LauncherPanels.Companion.putBattery
import com.drivelift.app.feature.cockpit.launcher.LauncherPanels.Companion.putCauses
import com.drivelift.app.feature.cockpit.launcher.LauncherPanels.Companion.putHeatDay
import com.drivelift.app.feature.cockpit.launcher.LauncherPanels.Companion.putRises
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What a small ball opens to: DriveLift's own figures, and nothing where it knows nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LauncherPanelsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val hour = 60L * 60_000L

    /** A full hour, so that the clock hours and the hours back from now are the same. */
    private val now = 500_000L * hour
    private val onBattery = BatteryDetails.Unknown.copy(percent = 37, chargeMilliAmpHours = 1_780, cycleCount = 212)

    private fun at(hoursAgo: Int, percent: Int, isScreenOn: Boolean = true, tenths: Int? = null) =
        LevelSample(now - hoursAgo * hour, percent, charging = false, screenOn = isScreenOn, temperatureTenthsC = tenths)

    private fun battery(history: BatteryHistoryState, details: BatteryDetails = onBattery) =
        Bundle().apply { putBattery(history, details, now, ZoneOffset.UTC, designMah = 5_050) }

    @Test
    fun theBatteryPanelHasTheFiguresOfTheBatteryScreen() {
        val charge = ChargeSession(now - 20 * hour, now - 18 * hour, 38, 100, averageWatts = 6.4)
        val told = battery(BatteryHistoryState(sessions = listOf(charge), levels = listOf(at(3, 60), at(2, 52), at(1, 44), at(0, 37))))
        val levels = told.getIntArray(LauncherPanelContract.KEY_HOUR_LEVELS)!!
        assertEquals(25, levels.size)
        assertEquals(listOf(-1, 60, 52, 44, 37), levels.takeLast(5))
        assertEquals(24, told.getIntArray(LauncherPanelContract.KEY_HOUR_DRAIN)!!.size)
        assertEquals(23, told.getIntArray(LauncherPanelContract.KEY_HOUR_DRAIN)!!.sum())
        assertEquals("23 percent in three hours", 77, told.getInt(LauncherPanelContract.KEY_SCREEN_ON_TENTHS))
        assertFalse("the screen was never off", told.containsKey(LauncherPanelContract.KEY_STANDBY_TENTHS))
        assertEquals(38, told.getIntArray(LauncherPanelContract.KEY_CHARGE_FROM)!!.single())
        assertEquals(100, told.getIntArray(LauncherPanelContract.KEY_CHARGE_TO)!!.single())
        assertEquals(95, told.getInt(LauncherPanelContract.KEY_HEALTH_PERCENT))
        assertEquals(212, told.getInt(LauncherPanelContract.KEY_CYCLES))
        assertFalse("nothing is plugged in", told.containsKey(LauncherPanelContract.KEY_CHARGER_SPEED))
    }

    @Test
    fun onTheChargerItIsTheChargerCheckAndThisCharge() {
        val since = now - hour
        val details = onBattery.copy(
            percent = 64, status = BatteryChargeStatus.CHARGING, plug = BatteryPlug.AC, currentMilliAmps = 5_280,
            voltageMilliVolts = 4_240, temperatureTenthsC = 361, chargerMaxMilliAmps = 3_000, chargerMaxMilliVolts = 10_000,
        )
        val told = battery(
            BatteryHistoryState(
                open = OpenCharge(since, startPercent = 21, lastPercent = 64, lastMs = now, peakWatts = 24.1),
                levels = listOf(LevelSample(since, 21, true, true), LevelSample(since + hour / 2, 40, true, true), LevelSample(now, 64, true, true)),
            ),
            details,
        )
        assertEquals("peak", told.getString(LauncherPanelContract.KEY_CHARGER_SPEED))
        assertEquals(241, told.getInt(LauncherPanelContract.KEY_PEAK_TENTH_WATTS))
        assertEquals(300, told.getInt(LauncherPanelContract.KEY_CHARGER_TENTH_WATTS))
        assertEquals(since, told.getLong(LauncherPanelContract.KEY_PLUGGED_SINCE_MS))
        val levels = told.getIntArray(LauncherPanelContract.KEY_PLUGGED_LEVELS)!!
        assertEquals(listOf(21, 40, 64), listOf(levels.first(), levels[6], levels.last()))
    }

    @Test
    fun ofAnAppOnlyItsPackageGoesAlong() {
        val told = Bundle().apply {
            putApps(
                listOf(
                    AppBatteryEstimate("one.video", 112 * 60_000L, 17.2, null),
                    AppBatteryEstimate("two.social", 76 * 60_000L, 11.0, null),
                    AppBatteryEstimate("three.short", 20_000L, 0.1, null),
                ),
            )
        }
        assertEquals(listOf("one.video", "two.social"), told.getStringArray(LauncherPanelContract.KEY_APPS)!!.toList())
        assertEquals(listOf(112, 76), told.getIntArray(LauncherPanelContract.KEY_APP_MINUTES)!!.toList())
        assertEquals(listOf(17, 11), told.getIntArray(LauncherPanelContract.KEY_APP_PERCENT)!!.toList())
        assertTrue(Bundle().apply { putApps(emptyList()) }.isEmpty)
    }

    @Test
    fun theDayOfHeatKeepsThePeakAndForgetsWhatIsTooOld() {
        val told = Bundle().apply { putHeatDay(listOf(at(9, 80, tenths = 413), at(8, 79, tenths = 372), at(1, 40, tenths = 341)), now) }
        val day = told.getIntArray(LauncherPanelContract.KEY_HEAT_DAY)!!
        assertEquals(49, day.size)
        assertEquals("nine hours ago", 413, day[30])
        assertEquals("eight hours ago", 372, day[32])
        assertEquals("it still holds two hours later", 372, day[36])
        assertEquals("but not longer", LauncherPanelContract.UNKNOWN, day[37])
        assertEquals(341, day.last())
        assertTrue(Bundle().apply { putHeatDay(listOf(at(1, 40)), now) }.isEmpty)
    }

    @Test
    fun theCausesAreTheOnesOfWhyIsItHot() {
        val draining = onBattery.copy(currentMilliAmps = -900, voltageMilliVolts = 3_900)
        val inputs = HeatEstimateInputs(draining, "one.video", "Video", brightnessPercent = 62, weakSignalDetail = "Weak LTE signal", activeDriveLiftJobs = emptyList())
        val told = Bundle().apply { putCauses(inputs) }
        assertEquals("3.5 watts with it open", listOf("app", "brightness", "signal"), told.getStringArray(LauncherPanelContract.KEY_CAUSES)!!.toList())
        assertEquals(listOf(1, 1, 1), told.getIntArray(LauncherPanelContract.KEY_CAUSE_LEVELS)!!.toList())
        assertEquals(listOf("one.video", "62", ""), told.getStringArray(LauncherPanelContract.KEY_CAUSE_WITH)!!.toList())
        val bright = Bundle().apply { putCauses(inputs.copy(brightnessPercent = 90)) }
        assertEquals("high", 2, bright.getIntArray(LauncherPanelContract.KEY_CAUSE_LEVELS)!![1])
        for (calm in listOf(draining.copy(currentMilliAmps = -400), draining.copy(currentMilliAmps = null), draining.copy(currentMilliAmps = 900, plug = BatteryPlug.AC, status = BatteryChargeStatus.CHARGING))) {
            val quiet = Bundle().apply { putCauses(inputs.copy(battery = calm)) }
            assertFalse("an app that is only open is not a cause", "app" in quiet.getStringArray(LauncherPanelContract.KEY_CAUSES)!!)
        }
        val none = HeatEstimateInputs(onBattery, null, null, null, null, emptyList())
        assertTrue("nothing found is nothing sent", Bundle().apply { putCauses(none) }.isEmpty)
    }

    @Test
    fun theLogSaysHowOftenWhenLastAndWithWhat() {
        fun rise(hoursAgo: Int, peak: Int, app: String?, isCharging: Boolean = false) = HeatRiseEpisode(
            now - hoursAgo * hour, now - hoursAgo * hour + 60_000L, peak, app, app, isCharging, highBrightness = false, weakSignal = false,
            driveLiftJobs = listOf("Drive upload"), culprits = emptyList(),
        )
        val told = Bundle().apply { putRises(HeatRiseLogState(episodes = listOf(rise(30, 405, "one.video"), rise(20, 402, null), rise(4, 413, "one.video", isCharging = true)))) }
        assertEquals(3, told.getInt(LauncherPanelContract.KEY_RISES))
        assertEquals(413, told.getInt(LauncherPanelContract.KEY_RISE_PEAK_TENTHS))
        assertEquals("one.video", told.getString(LauncherPanelContract.KEY_RISE_APP))
        assertEquals(listOf("charging", "jobs"), told.getStringArray(LauncherPanelContract.KEY_RISE_CAUSES)!!.toList())
        assertFalse("twice is no pattern", told.containsKey(LauncherPanelContract.KEY_OFTEN_APP))
        val pattern = Bundle().apply { putRises(HeatRiseLogState(episodes = List(3) { rise(9 - it, 402, "one.video") } + rise(1, 402, null))) }
        assertEquals("one.video", pattern.getString(LauncherPanelContract.KEY_OFTEN_APP))
        assertEquals(3, pattern.getInt(LauncherPanelContract.KEY_OFTEN_COUNT))
        assertTrue(Bundle().apply { putRises(HeatRiseLogState()) }.isEmpty)
    }

    @Test
    fun beforeTheFirstScanStorageSaysNothingOfOne() = runBlocking {
        val told = LauncherPanels(context).read(LauncherPanelContract.PANEL_STORAGE)!!
        assertEquals(LauncherPanelContract.PANEL_STORAGE, told.getString(LauncherPanelContract.KEY_PANEL))
        assertFalse(told.containsKey(LauncherPanelContract.KEY_SCANNED_AT_MS))
        assertNull(LauncherPanels(context).read("vault"))
        assertNull(LauncherPanels(context).read(null))
    }

    @Test
    fun aStrangerGetsNoPanel() {
        val answers = mutableListOf<Int>()
        val asker = Messenger(object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(msg: Message) {
                answers += msg.what
            }
        })
        val handler = LauncherBridgeService.createHandler(context, callerVerifier = { _, _ -> false }, signalReader = { null })
        handler.handleMessage(
            Message.obtain(null, LauncherPanelContract.MSG_ASK).apply {
                replyTo = asker
                data = Bundle().apply { putString(LauncherPanelContract.KEY_PANEL, LauncherPanelContract.PANEL_HEAT) }
            },
        )
        Thread.sleep(200L)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(answers.isEmpty())
    }
}
