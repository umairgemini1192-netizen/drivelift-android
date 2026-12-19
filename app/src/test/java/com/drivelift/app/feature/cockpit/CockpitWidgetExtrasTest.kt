package com.drivelift.app.feature.cockpit

import android.graphics.Color
import android.media.session.PlaybackState
import android.view.KeyEvent
import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryHealth
import com.drivelift.app.feature.cockpit.hardware.BatteryPlug
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkKind
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkSnapshot
import com.drivelift.app.feature.cockpit.hardware.LevelSample
import com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidget
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetExtras
import com.drivelift.app.feature.cockpit.widget.Prayer
import com.drivelift.app.feature.cockpit.widget.PrayerTimesModel
import com.drivelift.app.feature.cockpit.widget.WidgetSizeVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

/**
 * Rules behind the home screen widget's extra rows (owner request, 18 December 2026): prayer times
 * for Karachi, the battery trend line, the live speed beside the signal reading and when each row
 * fits.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CockpitWidgetExtrasTest {

    private val karachi = ZoneId.of("Asia/Karachi")
    private val day = LocalDate.of(2026, 12, 18)

    private fun at(hour: Int, minute: Int): Long = day.atTime(hour, minute).atZone(karachi).toInstant().toEpochMilli()

    private fun clockOf(ms: Long): LocalTime =
        java.time.Instant.ofEpochMilli(ms).atZone(karachi).toLocalTime()

    @Test
    fun karachiPrayerTimesMatchThePublishedTimetableWithinThreeMinutes() {
        // University of Islamic Sciences, Karachi, Hanafi Asr, for 18 December.
        val expected = mapOf(
            Prayer.FAJR to LocalTime.of(5, 48),
            Prayer.DHUHR to LocalTime.of(12, 28),
            Prayer.ASR to LocalTime.of(16, 10),
            Prayer.MAGHRIB to LocalTime.of(17, 46),
            Prayer.ISHA to LocalTime.of(19, 7),
        )
        val times = PrayerTimesModel.forDay(day, zone = karachi)
        assertEquals(Prayer.values().toList(), times.map { it.prayer })
        for (time in times) {
            val got = clockOf(time.timeMs)
            val want = expected.getValue(time.prayer)
            val diff = abs(got.toSecondOfDay() - want.toSecondOfDay()) / 60
            assertTrue("${time.prayer} at $got, expected about $want", diff <= 3)
        }
        assertEquals(times.sortedBy { it.timeMs }, times)
    }

    @Test
    fun prayerTimesStayRightOnDaylightSavingChangeDays() {
        // New York changes its clocks on 8 March and 1 November 2026; Dhuhr must follow the new clock.
        val newYork = ZoneId.of("America/New_York")
        fun dhuhr(date: LocalDate): LocalTime {
            val time = PrayerTimesModel.forDay(date, 40.7128, -74.0060, newYork).first { it.prayer == Prayer.DHUHR }
            return java.time.Instant.ofEpochMilli(time.timeMs).atZone(newYork).toLocalTime()
        }
        for ((date, want) in listOf(
            LocalDate.of(2026, 3, 8) to LocalTime.of(13, 6),
            LocalDate.of(2026, 11, 1) to LocalTime.of(11, 40),
        )) {
            val got = dhuhr(date)
            val diff = abs(got.toSecondOfDay() - want.toSecondOfDay()) / 60
            assertTrue("Dhuhr on $date at $got, expected about $want", diff <= 3)
        }
    }

    @Test
    fun nextPrayerMovesThroughTheDayAndPastIshaToTomorrowsFajr() {
        assertEquals(Prayer.DHUHR, PrayerTimesModel.next(at(9, 0), zone = karachi).prayer)
        assertEquals(Prayer.ASR, PrayerTimesModel.next(at(15, 28), zone = karachi).prayer)
        val afterIsha = PrayerTimesModel.next(at(21, 0), zone = karachi)
        assertEquals(Prayer.FAJR, afterIsha.prayer)
        assertEquals(day.plusDays(1), java.time.Instant.ofEpochMilli(afterIsha.timeMs).atZone(karachi).toLocalDate())

        val asr = PrayerTimesModel.next(at(15, 28), zone = karachi)
        val later = PrayerTimesModel.laterSameDay(asr, PrayerTimesModel.KARACHI_LATITUDE, PrayerTimesModel.KARACHI_LONGITUDE, karachi)
        assertEquals(listOf(Prayer.MAGHRIB, Prayer.ISHA), later.map { it.prayer })
    }

    @Test
    fun countdownReadsInMinutesThenHours() {
        val now = at(15, 0)
        assertEquals("now", PrayerTimesModel.countdownText(now, now))
        assertEquals("now", PrayerTimesModel.countdownText(now, now - 60_000L))
        assertEquals("in 1 min", PrayerTimesModel.countdownText(now, now + 20_000L))
        assertEquals("in 42 min", PrayerTimesModel.countdownText(now, now + 42 * 60_000L))
        assertEquals("in 2 h", PrayerTimesModel.countdownText(now, now + 120 * 60_000L))
        assertEquals("in 1 h 5 min", PrayerTimesModel.countdownText(now, now + 65 * 60_000L))
    }

    @Test
    fun prayerLineNamesTheNextPrayerAndTheRestOfTheDay() {
        val line = CockpitWidgetExtras.prayerLine(at(15, 28), karachi, is24Hour = false)
        assertTrue(line.title, line.title.startsWith("Asr 4:"))
        assertTrue(line.title, line.title.endsWith("PM"))
        assertTrue(line.countdown, line.countdown.startsWith("in ") && line.countdown.endsWith(" min"))
        assertTrue(line.later, line.later.startsWith("Maghrib 5:4") && line.later.contains(" · Isha 7:"))
        assertEquals("Next prayer ${line.title}, ${line.countdown}", line.spoken)

        val clock24 = CockpitWidgetExtras.prayerLine(at(15, 28), karachi, is24Hour = true)
        assertTrue(clock24.title, clock24.title.startsWith("Asr 16:"))

        val lastOfDay = CockpitWidgetExtras.prayerLine(at(18, 30), karachi, is24Hour = false)
        assertTrue(lastOfDay.title, lastOfDay.title.startsWith("Isha "))
        assertEquals("", lastOfDay.later)
    }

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
    fun batteryTrendSaysWhenItIsFullOrEmpty() {
        val now = at(12, 0)
        assertEquals("Full in 45 min", CockpitWidgetExtras.batteryTrendText(null, charging, now))
        assertEquals("Full", CockpitWidgetExtras.batteryTrendText(null, charging.copy(percent = 100), now))
        assertEquals(
            "Charging",
            CockpitWidgetExtras.batteryTrendText(null, charging.copy(systemChargeTimeRemainingMs = null, currentMilliAmps = null), now),
        )
        assertEquals("About 5 h left", CockpitWidgetExtras.batteryTrendText(null, onBattery, now))
        assertEquals("50% now", CockpitWidgetExtras.batteryTrendText(null, onBattery.copy(currentMilliAmps = null), now))
        assertEquals(
            CockpitWidgetExtras.TREND_UNKNOWN,
            CockpitWidgetExtras.batteryTrendText(null, onBattery.copy(currentMilliAmps = null, percent = null), now),
        )
    }

    @Test
    fun sparklineNeedsTwoReadingsAndDrawsTheLevelEndingAtNow() {
        val now = at(12, 0)
        val hour = 3_600_000L
        val one = listOf(LevelSample(now - hour, 60, charging = false, screenOn = true))
        assertNull(CockpitWidgetExtras.renderLevelSparkline(one, now, 88, 44, 2.8f, Color.CYAN))

        val levels = listOf(
            LevelSample(now - 20 * hour, 90, charging = false, screenOn = true),
            LevelSample(now - 10 * hour, 40, charging = false, screenOn = true),
            LevelSample(now, 70, charging = false, screenOn = true),
        )
        val bitmap = CockpitWidgetExtras.renderLevelSparkline(levels, now, 88, 44, 2.8f, Color.CYAN)
        assertNotNull(bitmap)
        bitmap!!
        assertEquals(88, bitmap.width)
        assertEquals(44, bitmap.height)
        // Something is drawn, and the top-left corner (no reading there) stays clear.
        var drawn = 0
        for (x in 0 until bitmap.width) for (y in 0 until bitmap.height) if (Color.alpha(bitmap.getPixel(x, y)) > 0) drawn++
        assertTrue("sparkline is empty", drawn > 40)
        assertEquals(0, Color.alpha(bitmap.getPixel(0, 0)))
    }

    @Test
    fun speedLineShowsDownloadAndUploadAndNothingOffline() {
        val wifi = IdleNetworkSnapshot(
            kind = IdleNetworkKind.WIFI,
            label = "Wi-Fi",
            uploadBytesPerSec = 12_000L,
            downloadBytesPerSec = 1_400_000L,
        )
        assertEquals("\u2193${wifi.downloadText} \u2191${wifi.uploadText}", CockpitWidgetExtras.speedLine(wifi))
        assertEquals("\u21931.4M \u219112K", CockpitWidgetExtras.speedLine(wifi))
        assertNull(CockpitWidgetExtras.speedLine(IdleNetworkSnapshot()))
        assertNull(CockpitWidgetExtras.speedLine(null))
        assertTrue(CockpitWidgetExtras.speedDescription(wifi).startsWith("Download "))
    }

    @Test
    fun speedShowsOnlyOnTallSizesWithRoomAtNormalText() {
        assertFalse(CockpitGlanceWidget.signalSpeedShown(WidgetSizeVariant.NORMAL, 1f, 406f))
        assertFalse(CockpitGlanceWidget.signalSpeedShown(WidgetSizeVariant.COMPACT, 1f, 406f))
        assertTrue(CockpitGlanceWidget.signalSpeedShown(WidgetSizeVariant.TALL, 1f, 406f))
        assertTrue(CockpitGlanceWidget.signalSpeedShown(WidgetSizeVariant.TALL, 1f, null))
        assertFalse(CockpitGlanceWidget.signalSpeedShown(WidgetSizeVariant.TALL, 1f, 276f))
        assertFalse(CockpitGlanceWidget.signalSpeedShown(WidgetSizeVariant.TALL, 1.15f, 406f))
        assertTrue(CockpitGlanceWidget.signalSpeedShown(WidgetSizeVariant.EXPANDED, 1f, 406f))
        assertFalse(CockpitGlanceWidget.signalSpeedShown(WidgetSizeVariant.EXPANDED, 1f, 340f))
    }

    @Test
    fun extraRowsAppearOnlyWhenTheWidgetIsTallEnough() {
        val tall = WidgetSizeVariant.TALL
        val (info, media) = tall.extraRowMinHeightsDp(1f)
        assertTrue(info < media)
        assertEquals(true to true, tall.extraRowsFit(null, 1f))
        assertEquals(false to false, tall.extraRowsFit(info - 1f, 1f))
        assertEquals(true to false, tall.extraRowsFit(info, 1f))
        assertEquals(true to true, tall.extraRowsFit(media, 1f))
        // The owner's widget (about 406 by 348 dp) shows both rows.
        assertEquals(true to true, tall.extraRowsFit(348f, 1f))
        // Larger text needs more height.
        val (largeInfo, _) = tall.extraRowMinHeightsDp(1.3f)
        assertTrue(largeInfo > info)
        assertEquals(false to false, WidgetSizeVariant.NORMAL.extraRowsFit(500f, 1f))
        assertEquals(false to false, WidgetSizeVariant.COMPACT.extraRowsFit(null, 1f))
    }

    @Test
    fun eachLayoutSizesItsRowsByTheSmallestSizeThatSelectsIt() {
        val base = CockpitGlanceWidget.Companion.WidgetExtrasData(
            prayer = null,
            batteryTrend = CockpitWidgetExtras.TREND_UNKNOWN,
            batteryLevels = emptyList(),
            nowMs = 0L,
            media = null,
            heightDp = 420f,
            widthDp = 406f,
            // Portrait 406 x 420 picks the expanded layout; landscape 800 x 300 picks the tall one.
            sizesDp = listOf(406f to 420f, 800f to 300f),
        )
        val expanded = base.forVariant(WidgetSizeVariant.EXPANDED)
        assertEquals(420f, expanded.heightDp)
        assertEquals(406f, expanded.widthDp)
        val tall = base.forVariant(WidgetSizeVariant.TALL)
        assertEquals(300f, tall.heightDp)
        assertEquals(800f, tall.widthDp)
        // At 300 dp the tall layout has no room for either row, so landscape never clips the dock.
        assertEquals(false to false, WidgetSizeVariant.TALL.extraRowsFit(tall.heightDp, 1f))
        // No size picks the normal layout, so its data stays as read.
        assertEquals(base, base.forVariant(WidgetSizeVariant.NORMAL))
        // Two sizes on the same layout: the shorter one decides.
        val both = base.copy(sizesDp = listOf(406f to 348f, 760f to 300f)).forVariant(WidgetSizeVariant.TALL)
        assertEquals(300f, both.heightDp)
        assertEquals(406f, both.widthDp)
    }

    @Test
    fun mediaLineJoinsTitleAndArtist() {
        assertEquals(
            "Surah Ar-Rahman · Mishary Alafasy",
            CockpitWidgetExtras.mediaLine(CockpitWidgetExtras.WidgetMedia("Surah Ar-Rahman", "Mishary Alafasy", playing = true)),
        )
        assertEquals("Podcast", CockpitWidgetExtras.mediaLine(CockpitWidgetExtras.WidgetMedia("Podcast", null, playing = false)))
    }

    /**
     * Owner report, 19 December 2026 (preview.87): pause and next in the island did nothing. A
     * command uses the app's transport control only when the app lists it, and a media key otherwise.
     */
    @Test
    fun mediaCommandsUseTheAppsListedControlsOrAMediaKey() {
        val all = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        assertEquals(
            CockpitWidgetExtras.MediaRoute.Transport(PlaybackState.ACTION_PAUSE),
            CockpitWidgetExtras.mediaRoute(CockpitWidgetExtras.MediaCommand.PLAY_PAUSE, all, playing = true),
        )
        assertEquals(
            CockpitWidgetExtras.MediaRoute.Transport(PlaybackState.ACTION_PLAY),
            CockpitWidgetExtras.mediaRoute(CockpitWidgetExtras.MediaCommand.PLAY_PAUSE, all, playing = false),
        )
        assertEquals(
            CockpitWidgetExtras.MediaRoute.Transport(PlaybackState.ACTION_SKIP_TO_NEXT),
            CockpitWidgetExtras.mediaRoute(CockpitWidgetExtras.MediaCommand.NEXT, all, playing = true),
        )
        // A video app that lists only play and pause still skips with the media key.
        val playPauseOnly = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE
        assertEquals(
            CockpitWidgetExtras.MediaRoute.Key(KeyEvent.KEYCODE_MEDIA_NEXT),
            CockpitWidgetExtras.mediaRoute(CockpitWidgetExtras.MediaCommand.NEXT, playPauseOnly, playing = true),
        )
        assertEquals(
            CockpitWidgetExtras.MediaRoute.Key(KeyEvent.KEYCODE_MEDIA_PREVIOUS),
            CockpitWidgetExtras.mediaRoute(CockpitWidgetExtras.MediaCommand.PREVIOUS, playPauseOnly, playing = true),
        )
        // An app that lists no actions gets the play and pause key.
        assertEquals(
            CockpitWidgetExtras.MediaRoute.Key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
            CockpitWidgetExtras.mediaRoute(CockpitWidgetExtras.MediaCommand.PLAY_PAUSE, 0L, playing = true),
        )
    }

    /**
     * Owner report, 19 December 2026 (preview.87): the island showed a video as playing while
     * nothing played. Only a session that says it plays, has a media notification posted and has
     * sound running shows.
     */
    @Test
    fun theIslandShowsMediaOnlyWhileItReallyPlays() {
        val show = { state: Int?, posted: Boolean, sound: Boolean ->
            com.drivelift.app.feature.cockpit.notifications.CockpitMediaIsland.showsSession(state, posted, sound)
        }
        assertTrue(show(PlaybackState.STATE_PLAYING, true, true))
        assertTrue(show(PlaybackState.STATE_BUFFERING, true, true))
        assertFalse("paused", show(PlaybackState.STATE_PAUSED, true, true))
        assertFalse("stopped", show(PlaybackState.STATE_STOPPED, true, true))
        assertFalse("no state", show(null, true, true))
        assertFalse("no media notification", show(PlaybackState.STATE_PLAYING, false, true))
        assertFalse("no sound running", show(PlaybackState.STATE_PLAYING, true, false))
        // The widget, the card and the commands share one rule for buffering.
        assertTrue(CockpitWidgetExtras.playsOrBuffers(PlaybackState.STATE_BUFFERING))
        assertFalse(CockpitWidgetExtras.playsOrBuffers(PlaybackState.STATE_PAUSED))
    }
}
