package com.drivelift.app.feature.cockpit.launcher

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.data.Prefs
import com.drivelift.app.feature.cockpit.hardware.AppForegroundSpan
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryState
import com.drivelift.app.feature.cockpit.hardware.ChargeSession
import com.drivelift.app.feature.cockpit.hardware.LevelSample
import com.drivelift.app.feature.cockpit.launcher.LauncherPanels.Companion.putDay
import com.drivelift.app.feature.cockpit.notifications.LauncherTransferBroadcaster
import com.drivelift.app.feature.cockpit.notifications.TransferSignal
import com.drivelift.app.feature.cockpit.widget.CockpitLauncherContract
import com.drivelift.app.feature.volumebubble.BrightnessCurve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShelfPart1Test {
    private lateinit var context: Context
    private lateinit var prefs: Prefs

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("drivelift", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = Prefs(context)
    }

    private class FakeBrightness(
        var allowed: Boolean = true,
        var auto: Boolean = false,
        var raw: Int = BrightnessCurve.settingFor(80),
    ) : CoolingBrightnessPort {
        var writes = 0
        override fun canWrite() = allowed
        override fun isAuto() = auto
        override fun rawSetting(): Int = raw
        override fun writeSetting(setting: Int, auto: Boolean): Boolean {
            if (!allowed) return false
            this.raw = setting
            this.auto = auto
            writes++
            return true
        }
    }

    private class FakeScheduler : CoolingScheduler {
        var scheduled = 0
        var cancelled = 0
        override fun scheduleCheck() { scheduled++ }
        override fun cancelCheck() { cancelled++ }
    }

    @Test
    fun coolDownDimsOnlyAboveFiftyAndRestoresBelow38() {
        val brightness = FakeBrightness(allowed = true, auto = true, raw = BrightnessCurve.settingFor(85))
        val originalRaw = brightness.raw
        val scheduler = FakeScheduler()
        var hold = false
        val controller = CoolingHoldController(
            prefs = prefs,
            brightness = brightness,
            scheduler = scheduler,
            setHeatHold = { hold = it; prefs.setHeatHold(it) },
            hasUploadRunningOrWaiting = { true },
        )

        assertTrue(controller.pressCoolDown())
        assertTrue(hold)
        assertTrue(prefs.coolingDimmed.value)
        assertEquals(BrightnessCurve.settingFor(50), brightness.raw)
        assertFalse(brightness.auto)
        assertEquals(1, scheduler.scheduled)

        // Pressing twice changes nothing more.
        assertFalse(controller.pressCoolDown())
        assertEquals(1, brightness.writes)
        assertEquals(1, scheduler.scheduled)

        // 38.0 C stays held.
        controller.onTemperature(380)
        assertTrue(controller.isCooling())
        assertTrue(hold)

        // 37.9 C releases both hold and brightness (including auto mode).
        controller.onTemperature(379)
        assertFalse(controller.isCooling())
        assertFalse(hold)
        assertEquals(originalRaw, brightness.raw)
        assertTrue(brightness.auto)
        assertEquals(1, scheduler.cancelled)
    }

    @Test
    fun userMovedBrightnessIsNotOverwrittenOnRelease() {
        val brightness = FakeBrightness(allowed = true, auto = false, raw = BrightnessCurve.settingFor(90))
        val scheduler = FakeScheduler()
        val controller = CoolingHoldController(
            prefs = prefs,
            brightness = brightness,
            scheduler = scheduler,
            setHeatHold = { prefs.setHeatHold(it) },
            hasUploadRunningOrWaiting = { false },
        )

        assertTrue(controller.pressCoolDown())
        val userRaw = BrightnessCurve.settingFor(70)
        brightness.raw = userRaw
        controller.onTemperature(370)

        assertEquals(userRaw, brightness.raw)
        assertFalse(controller.isCooling())
        assertFalse(prefs.coolingDimmed.value)
    }

    @Test
    fun noWriteSettingsPermissionStillSetsHeatHoldWithoutDimming() {
        val brightness = FakeBrightness(allowed = false, auto = false, raw = BrightnessCurve.settingFor(90))
        val originalRaw = brightness.raw
        val scheduler = FakeScheduler()
        val controller = CoolingHoldController(
            prefs = prefs,
            brightness = brightness,
            scheduler = scheduler,
            setHeatHold = { prefs.setHeatHold(it) },
            hasUploadRunningOrWaiting = { true },
        )

        assertTrue(controller.pressCoolDown())
        assertTrue(prefs.heatHold.value)
        assertFalse(prefs.coolingDimmed.value)
        assertEquals(originalRaw, brightness.raw)
        assertEquals(0, brightness.writes)
    }

    @Test
    fun prefsPersistPausedHeatHoldAndMobileOnceAcrossRestart() {
        prefs.setPaused(true)
        prefs.setHeatHold(true)
        prefs.setWifiOnly(true)
        prefs.setMobileOnce(true)

        val reloaded = Prefs(context)
        assertTrue(reloaded.paused.value)
        assertTrue(reloaded.heatHold.value)
        assertTrue(reloaded.wifiOnly.value)
        assertTrue(reloaded.mobileOnce.value)

        // Touching wifiOnly clears mobileOnce without turning off wifiOnly.
        reloaded.setWifiOnly(true)
        assertTrue(reloaded.wifiOnly.value)
        assertFalse(reloaded.mobileOnce.value)
    }

    @Test
    fun pauseReasonsAndHeatHoldPrecedence() {
        // User pause always wins even when heatHold clears.
        prefs.setPaused(true)
        prefs.setHeatHold(true)
        prefs.setHeatHold(false)
        assertTrue(prefs.paused.value)

        // Heat hold stays when user pause clears? No: Resume clears both.
        prefs.setHeatHold(true)
        assertTrue(prefs.paused.value && prefs.heatHold.value)
    }

    @Test
    fun broadcasterEmitsPhaseHoldAndResendsLastOnWatch() {
        val sent = ArrayList<Intent>()
        val broadcaster = LauncherTransferBroadcaster(
            context = context,
            sdkInt = 34,
            clock = { 10_000L },
            isScreenOn = { true },
            sender = { intent, _ -> sent.add(intent) },
        )

        broadcaster.publish(
            TransferSignal(
                state = CockpitLauncherContract.STATE_ACTIVE,
                percent = 50,
                isUpload = true,
                phase = CockpitLauncherContract.PHASE_CHECKING,
            ),
        )
        assertEquals(1, sent.size)
        assertEquals(
            CockpitLauncherContract.PHASE_CHECKING,
            sent.last().getStringExtra(CockpitLauncherContract.EXTRA_PHASE),
        )

        // Hold extra sent when stop is paused and hold is heat.
        broadcaster.publish(
            TransferSignal(
                state = CockpitLauncherContract.STATE_ACTIVE,
                percent = 50,
                isUpload = true,
                stop = CockpitLauncherContract.STOP_PAUSED,
                hold = CockpitLauncherContract.HOLD_HEAT,
            ),
        )
        assertEquals(2, sent.size)
        assertEquals(
            CockpitLauncherContract.HOLD_HEAT,
            sent.last().getStringExtra(CockpitLauncherContract.EXTRA_HOLD),
        )

        // Duplicate dropped by normal publish, re-sent by resendLast().
        broadcaster.publish(
            TransferSignal(
                state = CockpitLauncherContract.STATE_ACTIVE,
                percent = 50,
                isUpload = true,
                stop = CockpitLauncherContract.STOP_PAUSED,
                hold = CockpitLauncherContract.HOLD_HEAT,
            ),
        )
        assertEquals(2, sent.size)
        broadcaster.resendLast()
        assertEquals(3, sent.size)
        assertEquals(
            CockpitLauncherContract.HOLD_HEAT,
            sent.last().getStringExtra(CockpitLauncherContract.EXTRA_HOLD),
        )
    }

    @Test
    fun mergeAppSpansJoinsShortGapsDropsTinyAndCapsAt200() {
        val raw = mutableListOf(
            AppForegroundSpan("com.a", 0L, 40_000L),
            AppForegroundSpan("com.a", 90_000L, 120_000L), // 50s gap -> joined
            AppForegroundSpan("com.b", 130_000L, 150_000L), // 20s -> dropped
        )
        repeat(210) { i ->
            val start = 200_000L + i * 100_000L
            raw.add(AppForegroundSpan("com.app$i", start, start + 40_000L))
        }
        val merged = LauncherPanels.mergeAppSpans(raw)
        assertEquals(200, merged.size)
        assertEquals("com.a", merged[0].packageName)
        assertEquals(0L, merged[0].startMs)
        assertEquals(120_000L, merged[0].endMs)
    }

    @Test
    fun bucketNetworkBytesDetectsOneAndTwoHourBlocks() {
        val start = 1_700_000_000_000L
        val hours = LongArray(25) { i -> start + i * 3_600_000L }

        val (oneHourBytes, oneHourBlock) = LauncherPanels.bucketNetworkBytes(
            hours,
            listOf(
                LauncherPanels.RawDataBlock(hours[2], hours[3], 1000L),
                LauncherPanels.RawDataBlock(hours[2], hours[3], 500L),
            ),
        )
        assertEquals(1, oneHourBlock)
        assertEquals(1500L, oneHourBytes[2])
        assertEquals(-1L, oneHourBytes[0])

        val (twoHourBytes, twoHourBlock) = LauncherPanels.bucketNetworkBytes(
            hours,
            listOf(LauncherPanels.RawDataBlock(hours[4], hours[6], 9000L)),
        )
        assertEquals(2, twoHourBlock)
        assertEquals(9000L, twoHourBytes[4])
        assertEquals(-1L, twoHourBytes[5])
    }

    @Test
    fun dayPanelOmitsUsageFieldsWithoutAccessAndHandlesDstAndMidnight() {
        val zone = ZoneId.of("America/New_York")
        // Spring forward DST day in 2026: March 8, 2026.
        val now = ZonedDateTime.of(2026, 3, 8, 12, 30, 0, 0, zone).toInstant().toEpochMilli()
        val history = BatteryHistoryState(
            sessions = listOf(ChargeSession(now - 3_600_000L, now - 1_800_000L, 40, 80, 18.0)),
            levels = listOf(
                LevelSample(now - 5_000_000L, 45, false, true, temperatureTenthsC = 360),
                LevelSample(now - 2_000_000L, 70, true, true, temperatureTenthsC = 412),
                LevelSample(now - 60_000L, 80, false, false, temperatureTenthsC = 350),
            ),
        )

        val withoutAccess = Bundle().apply {
            putDay(
                history = history,
                nowMs = now,
                zone = zone,
                hasUsageAccess = false,
                canDim = false,
                brightnessPercent = 72,
                appSpans = listOf(AppForegroundSpan("com.secret", now - 120_000L, now - 10_000L)),
                dataBlocks = listOf(LauncherPanels.RawDataBlock(now - 3_600_000L, now, 1234L)),
            )
        }
        assertEquals(now, withoutAccess.getLong(LauncherPanelContract.KEY_NOW_MS))
        assertEquals(25, withoutAccess.getLongArray(LauncherPanelContract.KEY_HOUR_START_MS)!!.size)
        assertEquals(49, withoutAccess.getIntArray(LauncherPanelContract.KEY_DAY_LEVELS)!!.size)
        assertEquals(412, withoutAccess.getInt(LauncherPanelContract.KEY_PEAK_TENTHS))
        assertEquals(now - 2_000_000L, withoutAccess.getLong(LauncherPanelContract.KEY_PEAK_AT_MS))
        assertFalse(withoutAccess.containsKey(LauncherPanelContract.KEY_DAY_BYTES))
        assertFalse(withoutAccess.containsKey(LauncherPanelContract.KEY_DAY_BLOCK_HOURS))
        assertFalse(withoutAccess.containsKey(LauncherPanelContract.KEY_DAY_APPS))
        assertFalse(withoutAccess.getBoolean(LauncherPanelContract.KEY_CAN_DIM))
        assertEquals(72, withoutAccess.getInt(LauncherPanelContract.KEY_BRIGHTNESS_PERCENT))

        val withAccess = Bundle().apply {
            putDay(
                history = history,
                nowMs = now,
                zone = zone,
                hasUsageAccess = true,
                canDim = true,
                brightnessPercent = 72,
                appSpans = listOf(AppForegroundSpan("com.example.a", now - 120_000L, now - 10_000L)),
                dataBlocks = listOf(LauncherPanels.RawDataBlock(now - 3_600_000L, now, 4096L)),
            )
        }
        assertTrue(withAccess.containsKey(LauncherPanelContract.KEY_DAY_BYTES))
        assertEquals(1, withAccess.getInt(LauncherPanelContract.KEY_DAY_BLOCK_HOURS))
        assertEquals("com.example.a", withAccess.getStringArray(LauncherPanelContract.KEY_DAY_APPS)!![0])
        assertTrue(withAccess.getBoolean(LauncherPanelContract.KEY_CAN_DIM))
        assertEquals(Instant.ofEpochMilli(now).toEpochMilli(), withAccess.getLong(LauncherPanelContract.KEY_NOW_MS))
    }

    @Test
    fun unknownPanelWordStillReturnsNull() {
        val panels = LauncherPanels(context)
        val result = kotlinx.coroutines.runBlocking { panels.read("not_a_panel") }
        assertNull(result)
    }
}
