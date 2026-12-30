package com.drivelift.app.feature.cockpit.launcher

import android.content.Context
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.launcher.DriveTimeContract.putRoad
import com.drivelift.app.feature.savelink.SecretBox
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The places and the key are made up, and nobody is asked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DriveTimeTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = context.getSharedPreferences("drive-time-test", Context.MODE_PRIVATE)
    private val zone = ZoneId.of("Asia/Karachi")

    /** A Wednesday. */
    private val day = LocalDate.of(2026, 12, 30)
    private var now = at(9, 0)
    private val asked = ArrayList<Pair<Map<String, String>, JSONObject>>()
    private var answer = { RoutesClient.HttpAnswer(200, route(1_560, 1_200)) }

    /** Turns every byte round, so that a test can see that nothing is kept as it was typed. */
    private val box = object : SecretBox {
        override fun seal(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor 0x5a).toByte() }
        override fun open(sealed: ByteArray) = seal(sealed)
    }

    private fun at(hour: Int, minute: Int, on: LocalDate = day): Long = on.atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()

    private fun route(seconds: Int, clear: Int) = """{"routes":[{"distanceMeters":14200,"duration":"${seconds}s","staticDuration":"${clear}s"}]}"""

    private fun drive() = DriveTime(
        prefs = prefs,
        box = box,
        client = RoutesClient(app = { CallingApp("com.example.app", "AB12") }) { headers, body ->
            asked += headers to JSONObject(body)
            answer()
        },
        clockMs = { now },
        zone = { zone },
        dispatcher = Dispatchers.Unconfined,
    )

    private fun ready() = drive().apply { setUp("1 Example Street, Karachi", "2 Sample Road, Karachi", "made-up-key") }

    @Before
    fun nothingKept() {
        prefs.edit().clear().commit()
    }

    @Test
    fun itLooksOnlyInTheHoursOfOfficeTraffic() {
        fun way(hour: Int, minute: Int, on: LocalDate = day) = DriveHours.at(at(hour, minute, on), zone)?.way
        assertNull(way(8, 59))
        assertEquals(DriveWay.TO_OFFICE, way(9, 0))
        assertEquals(DriveWay.TO_OFFICE, way(10, 29))
        assertNull(way(10, 30))
        assertNull(way(15, 59))
        assertEquals(DriveWay.TO_HOME, way(16, 0))
        assertNull(way(18, 0))
        for (weekend in listOf(LocalDate.of(2027, 1, 2), LocalDate.of(2027, 1, 3))) assertNull(way(9, 30, weekend))
        assertEquals(at(10, 30), DriveHours.at(at(9, 30), zone)?.untilMs)
        assertEquals(at(16, 0), DriveHours.nextStartMs(at(10, 30), zone))
        val friday = LocalDate.of(2027, 1, 1)
        assertEquals("from Friday evening to Monday", at(9, 0, friday.plusDays(3)), DriveHours.nextStartMs(at(18, 0, friday), zone))
    }

    @Test
    fun withoutAKeyNobodyIsAsked() {
        val drive = drive()
        drive.renew()
        drive.setUp("1 Example Street, Karachi", "2 Sample Road, Karachi")
        drive.renew()
        assertTrue(asked.isEmpty())
        assertNull(drive.figuresForHome())
    }

    @Test
    fun aCheckSendsOnlyThePlacesTheKeyAndWhichAppAsks() {
        ready()
        val (headers, body) = asked.single()
        assertEquals(setOf("Content-Type", "User-Agent", "X-Goog-Api-Key", "X-Goog-FieldMask", "X-Android-Package", "X-Android-Cert"), headers.keys)
        assertEquals("made-up-key", headers["X-Goog-Api-Key"])
        assertEquals("com.example.app" to "AB12", headers["X-Android-Package"] to headers["X-Android-Cert"])
        assertEquals("DriveLift", headers["User-Agent"])
        assertEquals(setOf("origin", "destination", "travelMode", "routingPreference", "languageCode", "units"), body.keys().asSequence().toSet())
        assertEquals("1 Example Street, Karachi", body.getJSONObject("origin").getString("address"))
        assertFalse("the key is in no address and no body", "made-up-key" in body.toString() || "key=" in RoutesClient.ENDPOINT)
    }

    @Test
    fun aPointFromGoogleMapsIsAPointAndAPlusCodeIsAnAddress() {
        val point = RoutesClient.place("(12.345678, -98.7654321)").getJSONObject("location").getJSONObject("latLng")
        assertEquals(12.345678, point.getDouble("latitude"), 0.0)
        assertEquals(-98.7654321, point.getDouble("longitude"), 0.0)
        for (typed in listOf("849VCWC8+R9", "12, 34th Street", "99.5, 20.1", "24.8 Avenue, Karachi")) {
            assertEquals(typed, RoutesClient.place(typed).getString("address"))
        }
    }

    @Test
    fun itAsksEveryFiveMinutesOnlyInTheHours() {
        val drive = ready()
        assertEquals("once when it is set up", 1, asked.size)
        repeat(100) { drive.renew() }
        assertEquals(1, asked.size)
        now = at(9, 5)
        drive.renew()
        assertEquals(2, asked.size)
        now = at(12, 0)
        drive.renew()
        assertEquals("not at noon", 2, asked.size)
        now = at(16, 0)
        drive.renew()
        assertEquals("and in the afternoon the other way", "2 Sample Road, Karachi", asked.last().second.getJSONObject("origin").getString("address"))
        answer = { throw IOException("no network") }
        now = at(16, 5)
        repeat(20) { drive.renew() }
        assertEquals("one that fails also waits for five minutes", 4, asked.size)
        assertEquals(DriveProblem.OFFLINE, drive.state.value.problem)
    }

    /** Goes through a whole day as [DriveTime.keepFresh] does: it asks when it is time, and waits as long as it says. */
    @Test
    fun aWholeDayOnHomeStaysUnderTheLimit() {
        now = at(0, 0)
        val drive = ready()
        var rounds = 0
        while (now < at(0, 0, day.plusDays(1))) {
            drive.renew()
            now += drive.waitMs()
            rounds++
        }
        assertEquals("one when it is set up, 18 from 9:00 to 10:25 and 24 from 4:00 to 5:55 PM", 1 + 18 + 24, asked.size)
        assertTrue("$rounds times awake in a day", rounds < 100)
    }

    @Test
    fun theLimitHoldsWhateverHappens() {
        val drive = ready()
        repeat(500) { drive.lookOnce() }
        assertEquals(DriveTime.MOST_A_DAY, asked.size)
        assertEquals(DriveProblem.LIMIT, drive.state.value.problem)
        val again = drive()
        again.lookOnce()
        assertEquals("also after a restart", DriveTime.MOST_A_DAY, asked.size)
        again.forget()
        again.setUp("3 Example Street", "4 Sample Road", "another-key")
        assertEquals("also with another key", DriveTime.MOST_A_DAY, asked.size)
        repeat(40) { later ->
            now = at(9, 0, LocalDate.of(2027, 1, 1).plusDays(later.toLong() % 31))
            repeat(100) { again.lookOnce() }
        }
        assertEquals("a month has its own limit, far below the 5,000 that are free", DriveTime.MOST_A_DAY + DriveTime.MOST_A_MONTH, asked.size)
        assertTrue(DriveTime.MOST_A_MONTH + DriveTime.MOST_A_DAY < 5_000)
    }

    /** Found in the review of December 30: each new day used to forget the one before. */
    @Test
    fun aClockThatGoesForthAndBackMakesNoCheckFree() {
        val drive = ready()
        repeat(100) { drive.lookOnce() }
        assertEquals(DriveTime.MOST_A_DAY, asked.size)
        now = at(9, 0, day.plusDays(1))
        drive.lookOnce()
        assertEquals("the next day has its own", DriveTime.MOST_A_DAY + 1, asked.size)
        now = at(9, 0)
        repeat(100) { drive.lookOnce() }
        assertEquals("and this one is still used up", DriveTime.MOST_A_DAY + 1, asked.size)
        repeat(40) { later ->
            now = at(9, 0, LocalDate.of(2027, 1, 1).plusDays(later.toLong()))
            repeat(100) { drive.lookOnce() }
        }
        val januaryIsFull = asked.size
        now = at(9, 0, LocalDate.of(2027, 1, 31))
        repeat(100) { drive.lookOnce() }
        assertEquals("back from February, January is still full", januaryIsFull, asked.size)
        now = at(9, 0, LocalDate.of(2036, 5, 1))
        drive.lookOnce()
        now = at(9, 0, LocalDate.of(2027, 3, 1))
        drive.lookOnce()
        assertEquals("a year that was wrong for a moment blocks nothing", januaryIsFull + 2, asked.size)
    }

    @Test
    fun anOldFigureIsNeverShownAsNew() {
        val drive = ready()
        assertEquals(DriveReading(1_560, 1_200, 14_200), drive.figuresForHome()?.first?.reading)
        now = at(9, 14)
        assertEquals(at(9, 0), drive.figuresForHome()?.first?.readAtMs)
        now = at(9, 15)
        assertNull(drive.figuresForHome())
        now = at(16, 1)
        assertNull("the way to the office is no way home", drive.figuresForHome())
        assertNull("nothing about the road is kept for the next start", drive().state.value.figures)
    }

    @Test
    fun aCheckOutsideTheHoursIsForSettingsOnly() {
        now = at(13, 0)
        val drive = ready()
        assertEquals(1_560, drive.state.value.figures?.reading?.seconds)
        assertNull(drive.figuresForHome())
        assertTrue(Bundle().apply { putRoad(context, drive, now) }.isEmpty)
    }

    @Test
    fun thePlacesAndTheKeyAreKeptSealedAndGoWhenTheOwnerSaysSo() {
        val drive = ready()
        val kept = prefs.all.values.joinToString()
        for (secret in listOf("Example", "Sample", "made-up-key")) assertFalse(secret, secret in kept)
        assertFalse("the key is in no state", "made-up-key" in drive.state.value.toString())
        val again = drive()
        assertTrue(again.state.value.isSetUp)
        again.forget()
        assertFalse(drive().state.value.isSetUp)
    }

    @Test
    fun theLauncherGetsTheMinutesAndNoPlace() {
        val drive = ready()
        val told = Bundle().apply { putRoad(context, drive, now) }
        assertEquals("office", told.getString(DriveTimeContract.KEY_TO))
        assertEquals(1_560, told.getInt(DriveTimeContract.KEY_SECONDS))
        assertEquals(1_200, told.getInt(DriveTimeContract.KEY_CLEAR_SECONDS))
        assertEquals("slow", told.getString(DriveTimeContract.KEY_TRAFFIC))
        assertEquals(at(10, 30), told.getLong(DriveTimeContract.KEY_UNTIL_MS))
        assertTrue(told.containsKey(DriveTimeContract.KEY_OPEN))
        val words = told.keySet().filter { it != DriveTimeContract.KEY_OPEN }.joinToString { "$it ${told.get(it)}" }
        assertFalse("Example" in words || "Sample" in words)
        val maps = DriveTimeContract.mapsIntent(context, "2 Sample Road, Karachi & more")
        assertEquals("2 Sample Road, Karachi & more", maps.data?.getQueryParameter("destination"))
        assertEquals("driving", maps.data?.getQueryParameter("travelmode"))
        assertNull("where the phone is now, not where home is", maps.data?.getQueryParameter("origin"))
    }

    @Test
    fun theColourFollowsTheDelay() {
        assertEquals(DriveTraffic.CLEAR, DriveHours.traffic(1_300, 1_200))
        assertEquals("two minutes on a short way are nothing", DriveTraffic.CLEAR, DriveHours.traffic(420, 300))
        assertEquals(DriveTraffic.SLOW, DriveHours.traffic(1_560, 1_200))
        assertEquals(DriveTraffic.HEAVY, DriveHours.traffic(1_800, 1_200))
    }

    @Test
    fun eachRefusalOfGoogleHasItsOwnName() {
        fun refusal(status: Int, reason: String?) = RoutesClient.problemOf(
            status,
            """{"error":{"code":$status,"message":"made up","details":[${reason?.let { """{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"$it"}""" }.orEmpty()}]}}""",
        )
        assertEquals(DriveProblem.KEY, refusal(400, "API_KEY_INVALID"))
        assertEquals(DriveProblem.KEY, refusal(403, "API_KEY_ANDROID_APP_BLOCKED"))
        assertEquals(DriveProblem.BILLING, refusal(403, "BILLING_DISABLED"))
        assertEquals(DriveProblem.API_OFF, refusal(403, "SERVICE_DISABLED"))
        assertEquals(DriveProblem.LIMIT, refusal(429, "RATE_LIMIT_EXCEEDED"))
        assertEquals(DriveProblem.PLACE, refusal(400, null))
        assertEquals(DriveProblem.OTHER, RoutesClient.problemOf(503, "not json"))
        assertEquals(DriveAnswer.Failed(DriveProblem.NO_ROUTE), RoutesClient.read("{}"))
        assertEquals(
            "a drive without its traffic is no live figure",
            DriveAnswer.Failed(DriveProblem.NOT_LIVE),
            RoutesClient.read("""{"routes":[{"duration":"900s","staticDuration":"900s"}],"fallbackInfo":{"routingMode":"FALLBACK_TRAFFIC_UNAWARE","reason":"LATENCY_EXCEEDED"}}"""),
        )
    }

    @Test
    fun anAnswerAboutAnotherPlaceIsDropped() {
        lateinit var drive: DriveTime
        drive = drive()
        var isFirst = true
        answer = {
            if (isFirst) {
                isFirst = false
                drive.forget()
            }
            RoutesClient.HttpAnswer(200, route(600, 600))
        }
        drive.setUp("1 Example Street", "2 Sample Road", "made-up-key")
        assertEquals(DriveTimeState(isLoaded = true), drive.state.value)
    }
}
