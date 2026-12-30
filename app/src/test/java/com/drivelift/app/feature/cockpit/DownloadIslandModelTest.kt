package com.drivelift.app.feature.cockpit

import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.feature.cockpit.notifications.DriveLiftTelemetryAdapter
import com.drivelift.app.feature.cockpit.ui.DownloadIslandModel
import com.drivelift.app.feature.savelink.SaveProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner request, 14 December 2026: the island pill shows a download's time left, size left and total size. */
class DownloadIslandModelTest {

    private val figures = CockpitLiveActivity.DownloadFigures(
        bytesDone = 12_000_000L,
        bytesTotal = 48_000_000L,
        bytesPerSecond = 2_100_000L,
        secondsLeft = 72L,
    )

    @Test
    fun thePillShowsTimeLeftOnTheLeftAndSizeLeftOverTheTotalOnTheRight() {
        val pill = DownloadIslandModel.pill("clip.mp4", figures)
        assertEquals("1m 12s", pill.leftText)
        assertEquals("2.1 MB/s", pill.leftBottomText)
        assertEquals("36 MB left", pill.rightTopText)
        assertEquals("of 48 MB", pill.rightBottomText)
        assertEquals(
            "Downloading clip.mp4, 25 percent, 36 MB left of 48 MB, about 1 minute 12 seconds left, at 2.1 MB/s",
            pill.spoken,
        )
    }

    @Test
    fun withoutATotalThePillShowsTheSpeedAndTheSizeSoFar() {
        val unknown = CockpitLiveActivity.DownloadFigures(bytesDone = 5_400_000L, bytesPerSecond = 850_000L)
        val pill = DownloadIslandModel.pill("page", unknown)
        assertEquals("", pill.leftText)
        assertEquals("", pill.leftBottomText)
        assertEquals("5.4 MB", pill.rightTopText)
        assertEquals("850 KB/s", pill.rightBottomText)
        assertNull(unknown.fraction)
        assertEquals("", DownloadIslandModel.pill("x", CockpitLiveActivity.DownloadFigures(0L)).leftText)
        assertEquals("so far", DownloadIslandModel.pill("x", CockpitLiveActivity.DownloadFigures(0L)).rightBottomText)
    }

    @Test
    fun theExpandedLineCarriesAllFourFigures() {
        assertEquals("36 MB left of 48 MB · 1m 12s left · 2.1 MB/s", DownloadIslandModel.detailLine(figures))
    }

    @Test
    fun timesAndSizesStayShort() {
        assertEquals("0s", DownloadIslandModel.etaText(0))
        assertEquals("42s", DownloadIslandModel.etaText(42))
        assertEquals("9m 59s", DownloadIslandModel.etaText(599))
        assertEquals("12m", DownloadIslandModel.etaText(725))
        assertEquals("1h 05m", DownloadIslandModel.etaText(3_900))
        assertEquals("820 KB", DownloadIslandModel.sizeText(820_000))
        assertEquals("4.2 MB", DownloadIslandModel.sizeText(4_200_000))
        assertEquals("1.3 GB", DownloadIslandModel.sizeText(1_300_000_000))
        assertEquals("12 GB", DownloadIslandModel.sizeText(12_000_000_000))
    }

    @Test
    fun bothSidesFitTheirFiguresAtLargeText() {
        // The longest figures: an hour-long time, a three-digit speed and a size in GB.
        val long = CockpitLiveActivity.DownloadFigures(
            bytesDone = 800_000_000L,
            bytesTotal = 2_800_000_000L,
            bytesPerSecond = 850_000L,
            secondsLeft = 13_140L,
        )
        val pill = DownloadIslandModel.pill("clip.mp4", long)
        assertEquals("3h 39m", pill.leftText)
        assertEquals("850 KB/s", pill.leftBottomText)
        // Each side of the camera can grow to about 92 dp in the 224 dp pill. At normal text the
        // time, the speed and the heat sign all fit. What gives way at large text is measured as drawn
        // (theSpeedMovesAcrossTheCameraBeforeItGivesWay).
        assertTrue(DownloadIslandModel.leftNeedDp(pill, 1f, hot = true) <= 92f)
        assertTrue(DownloadIslandModel.rightNeedDp(pill, 1f) <= 92f)
        assertTrue(DownloadIslandModel.rightNeedDp(DownloadIslandModel.pill("clip.mp4", figures), 1.5f) <= 92f)
    }

    @Test
    fun theHeatSignAddsItsWidthToTheLeftSide() {
        val pill = DownloadIslandModel.pill("clip.mp4", figures)
        val cool = DownloadIslandModel.leftNeedDp(pill)
        val hot = DownloadIslandModel.leftNeedDp(pill, hot = true)
        assertEquals(15f, hot - cool, 0.01f)
    }

    @Test
    fun aSaveInProgressBecomesAnIslandDownloadAndAnIdleStateBecomesNothing() {
        assertNull(DriveLiftTelemetryAdapter.downloadActivityFor(SaveProgress.State(), 0L))
        val activity = DriveLiftTelemetryAdapter.downloadActivityFor(
            SaveProgress.State(
                id = 7, name = "clip.mp4", bytes = 12_000_000, total = 48_000_000,
                bytesPerSecond = 2_100_000, secondsLeft = 17, folder = "DriveLift",
            ),
            nowMs = 5L,
        )!!
        assertEquals(CockpitLiveActivity.ID_DOWNLOAD, activity.id)
        assertEquals("clip.mp4", activity.title)
        assertEquals("25% to DriveLift", activity.subtitle)
        assertEquals(0.25f, activity.progressFraction!!, 0.001f)
        assertEquals(36_000_000L, activity.download!!.bytesLeft)
        assertEquals(17L, activity.download!!.secondsLeft)
    }

    @Test
    fun whileTheLinkIsReadTheIslandAlreadyShowsTheSave() {
        // Owner report, 18 December 2026: "No video downloading visibility in the island". Reading
        // an Instagram or Facebook post takes seconds before the first byte; the pill shows it.
        val activity = DriveLiftTelemetryAdapter.downloadActivityFor(
            SaveProgress.State(id = 9, name = "instagram.com", reading = true),
            nowMs = 3L,
        )!!
        assertEquals(CockpitLiveActivity.ID_DOWNLOAD, activity.id)
        assertEquals("instagram.com", activity.title)
        assertEquals("Reading the link", activity.subtitle)
        assertNull(activity.progressFraction)
        val figures = activity.download!!
        assertTrue(figures.reading)
        assertNull(figures.fraction)

        val pill = DownloadIslandModel.pill(activity.title, figures)
        assertEquals("", pill.leftText)
        assertEquals("", pill.leftBottomText)
        assertEquals("Reading", pill.rightTopText)
        assertEquals("link", pill.rightBottomText)
        assertEquals("Reading the link for instagram.com. The download starts next", pill.spoken)
        assertEquals("Reading the link. The download starts next.", DownloadIslandModel.detailLine(figures))
        assertTrue(DownloadIslandModel.rightNeedDp(pill, 1.3f) < DownloadIslandModel.rightNeedDp(
            DownloadIslandModel.pill("clip.mp4", this.figures), 1.3f,
        ) + 0.01f)
    }

    @Test
    fun onceBytesArriveTheReadingLinesGiveWayToTheFigures() {
        val activity = DriveLiftTelemetryAdapter.downloadActivityFor(
            SaveProgress.State(id = 9, name = "reel.mp4", bytes = 0, total = 48_000_000, folder = "Movies/DriveLift"),
            nowMs = 4L,
        )!!
        assertTrue(!activity.download!!.reading)
        assertEquals("0% to Movies/DriveLift", activity.subtitle)
        val pill = DownloadIslandModel.pill(activity.title, activity.download!!)
        assertEquals("48 MB left", pill.rightTopText)
        assertEquals("of 48 MB", pill.rightBottomText)
    }

    /** Owner report, 30 December 2026: "No where speed of downloading & uploading mentioned". */
    @Test
    fun theSpeedMovesAcrossTheCameraBeforeItGivesWay() {
        fun spot(left: Float, right: Float, speed: Float = 40f) =
            DownloadIslandModel.speedSpot(eta = 16f, speed = speed, beside = 28f, leftRoom = left, rightRoom = right)
        assertEquals("under the time left", DownloadIslandModel.SpeedSpot.LEFT, spot(left = 76f, right = 76f))
        // The pill of his screenshot: as wide as it may get, and the camera's place takes the rest.
        assertEquals("in place of the total size", DownloadIslandModel.SpeedSpot.RIGHT, spot(left = 60f, right = 60f))
        assertEquals("no room on either side", DownloadIslandModel.SpeedSpot.NONE, spot(left = 60f, right = 38f))
        assertEquals("no speed to show", DownloadIslandModel.SpeedSpot.NONE, spot(left = 76f, right = 76f, speed = 0f))
    }

    /** Review of PR 311: the speed crossed the camera and came back each time its number got longer or shorter. */
    @Test
    fun onceItHasMovedTheSpeedStaysThere() {
        val right = DownloadIslandModel.SpeedSpot.RIGHT
        fun spot(speed: Float, was: DownloadIslandModel.SpeedSpot, rightRoom: Float = 60f) =
            DownloadIslandModel.speedSpot(eta = 16f, speed = speed, beside = 28f, leftRoom = 70f, rightRoom = rightRoom, was = was)
        assertEquals("short, so it stands under the time left", DownloadIslandModel.SpeedSpot.LEFT, spot(40f, DownloadIslandModel.SpeedSpot.NONE))
        assertEquals("longer, so it moves", right, spot(46f, DownloadIslandModel.SpeedSpot.LEFT))
        assertEquals("short again, and it stays", right, spot(40f, right))
        assertEquals("no room there any more", DownloadIslandModel.SpeedSpot.LEFT, spot(40f, right, rightRoom = 30f))
    }

    @Test
    fun aTransferThatStandsStillSaysSoInPlaceOfTheTimeLeft() {
        val pill = DownloadIslandModel.pill("clip.mp4", figures.copy(bytesPerSecond = 0L, secondsLeft = -1L, isStill = true))
        assertEquals("Waiting", pill.leftText)
        assertEquals("", pill.leftBottomText)
        assertTrue(pill.spoken, pill.spoken.contains("waiting for the connection"))
    }
}
