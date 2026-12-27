package com.drivelift.app.feature.cockpit.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CityWeatherTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = context.getSharedPreferences("city-weather-test", Context.MODE_PRIVATE)
    private val karachi = City("Karachi", "PK", "", 24.86, 67.01)
    private val lahore = City("Lahore", "PK", "", 31.56, 74.35)

    private var now = 1_800_000_000_000L
    private val asked = ArrayList<String>()
    private var isOffline = false

    @Before
    fun nothingKept() {
        prefs.edit().clear().commit()
        LauncherBridgeState.resetForTest()
    }

    private fun weather(dispatcher: CoroutineDispatcher = Dispatchers.Unconfined) = CityWeather(
        prefs = prefs,
        clockMs = { now },
        client = OpenMeteoClient(
            httpGet = { url ->
                asked += url
                if (isOffline) error("offline")
                if ("air-quality" in url) AIR else FORECAST
            },
            clockMs = { now },
        ),
        dispatcher = dispatcher,
    )

    @Test
    fun withoutACityNobodyIsAsked() {
        val weather = weather()
        weather.renew()
        now += OpenMeteoClient.WEATHER_REFRESH_MS * 10
        weather.renew()
        assertTrue(asked.isEmpty())
        assertNull(LauncherBridgeState.snapshot().tempC)
        assertFalse(LauncherBridgeState.snapshot().weatherCitySet)
    }

    @Test
    fun aChosenCityReachesTheBridgeWithoutItsName() {
        weather().choose(karachi)
        val kept = LauncherBridgeState.snapshot()
        assertEquals(24, kept.tempC)
        assertEquals(168, kept.aqi)
        assertEquals(now, kept.weatherAtMs)
        val sent = kept.toBundle()
        assertTrue(sent.getBoolean(LauncherBridgeContract.KEY_WEATHER_CITY_SET))
        assertEquals(now, sent.getLong(LauncherBridgeContract.KEY_WEATHER_AT_MS))
        @Suppress("DEPRECATION")
        assertTrue(sent.keySet().none { "Karachi" in sent.get(it).toString() })
        assertTrue(asked.none { "Karachi" in it || "PK" in it })
    }

    @Test
    fun itIsFetchedAtMostEveryThirtyMinutes() {
        var news = 0
        val weather = weather()
        weather.choose(karachi)
        assertEquals(2, asked.size)
        now += OpenMeteoClient.WEATHER_REFRESH_MS - 1
        weather.renew { news++ }
        assertEquals(2, asked.size)
        now += 1
        weather.renew { news++ }
        assertEquals(4, asked.size)
        assertEquals(1, news)
    }

    @Test
    fun aRestartKeepsTheCityAndItsWeatherAndDoesNotAskAgain() {
        weather().choose(karachi)
        LauncherBridgeState.resetForTest()
        val again = weather()
        assertEquals(karachi, again.state.value.city)
        assertEquals(24, LauncherBridgeState.snapshot().tempC)
        again.renew()
        assertEquals(2, asked.size)
    }

    @Test
    fun withoutANetworkTheOldWeatherStaysWithItsOwnTimeAndIsNotAskedForAllTheTime() {
        val weather = weather()
        weather.choose(karachi)
        val came = now
        isOffline = true
        now += OpenMeteoClient.WEATHER_REFRESH_MS
        weather.renew()
        assertEquals(3, asked.size)
        assertTrue(weather.state.value.hasFailed)
        assertEquals(came, LauncherBridgeState.snapshot().weatherAtMs)
        now += CityWeather.TRY_AGAIN_MS - 1
        weather.renew()
        assertEquals(3, asked.size)
        isOffline = false
        now += 1
        weather.renew()
        assertEquals(5, asked.size)
        assertFalse(weather.state.value.hasFailed)
        assertEquals(now, LauncherBridgeState.snapshot().weatherAtMs)
    }

    @Test
    fun aClockThatWasSetBackDoesNotKeepOldWeatherForEver() {
        val weather = weather()
        weather.choose(karachi)
        now -= 24L * 60L * 60_000L
        weather.renew()
        assertEquals(4, asked.size)
    }

    @Test
    fun removingTheCityTakesItsWeatherAwayAndStopsAsking() {
        val weather = weather()
        weather.choose(karachi)
        weather.choose(null)
        now += OpenMeteoClient.WEATHER_REFRESH_MS
        weather.renew()
        assertEquals(2, asked.size)
        assertNull(LauncherBridgeState.snapshot().tempC)
        assertFalse(LauncherBridgeState.snapshot().weatherCitySet)
        assertNull(weather().state.value.city)
    }

    @Test
    fun anAnswerAboutTheCityBeforeIsNotShownForTheNewOne() {
        val waiting = ArrayDeque<Runnable>()
        val held = object : CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                waiting += block
            }
        }
        val weather = weather(held)
        weather.choose(karachi)
        weather.choose(lahore)
        waiting.removeFirst().run()
        assertEquals(lahore, weather.state.value.city)
        assertNull(weather.state.value.weather)
        waiting.removeFirst().run()
        assertNotNull(weather.state.value.weather)
        assertTrue("latitude=31.56" in asked.last())
    }

    @Test
    fun keptWeatherReadsBackAsItWas() {
        val came = OpenMeteoClient.parseWeatherAndAqi(FORECAST, AIR, now)
        assertEquals(came, weatherFromJson(came.toJson()))
        val withoutAir = OpenMeteoClient.parseWeatherAndAqi(FORECAST, null, now)
        assertEquals(withoutAir, weatherFromJson(withoutAir.toJson()))
        assertNull(weatherFromJson("{broken"))
    }

    @Test
    fun figuresAreRoundedAndNotCutOff() {
        val came = OpenMeteoClient.parseWeatherAndAqi(
            """{"current":{"temperature_2m":24.8,"apparent_temperature":-0.7,"weather_code":1,"wind_speed_10m":11.6}}""",
            """{"current":{"uv_index":4.6}}""",
            now,
        )
        assertEquals(25, came.tempC)
        assertEquals(-1, came.feelsLikeC)
        assertEquals(12, came.windKmh)
        assertEquals(5, came.uv)
        assertEquals("Clear", came.condition)
    }

    @Test
    fun theListInTheAppKnowsCitiesByNameWithoutAccentsAndTheLargestFirst() {
        val cities = CityList.load(context)
        assertEquals("Karachi, Pakistan", cities.matches(" karachi ").first().label(Locale.US))
        assertEquals("Dubai", cities.matches("dub").first().name)
        assertEquals("S\u00E3o Paulo", cities.matches("sao paulo").first().name)
        assertTrue("Springfield, Illinois, United States" in cities.matches("springfield", limit = 20).map { it.label(Locale.US) })
        assertEquals(CityList.SHOWN, cities.matches("san").size)
        assertTrue(cities.matches("k").isEmpty())
        assertTrue(cities.matches("qqqq").isEmpty())
    }

    @Test
    fun theLauncherIsAnsweredAtOnceAndAgainWhenNewerWeatherComes() {
        val answers = ArrayList<Int?>()
        val asker = android.os.Messenger(
            object : android.os.Handler(android.os.Looper.getMainLooper()) {
                override fun handleMessage(msg: android.os.Message) {
                    answers += msg.data.takeIf { it.containsKey(LauncherBridgeContract.KEY_TEMP_C) }?.getInt(LauncherBridgeContract.KEY_TEMP_C)
                }
            },
        )
        var tell: (() -> Unit)? = null
        fun ask(isTrusted: Boolean) = LauncherBridgeService.createHandler(
            context = context,
            callerVerifier = { _, _ -> isTrusted },
            signalReader = { null },
            renewWeather = { _, onNews -> tell = onNews },
        ).handleMessage(
            android.os.Message.obtain(null, LauncherBridgeContract.MSG_REQUEST_SNAPSHOT).apply { replyTo = asker },
        )
        val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())

        ask(isTrusted = false)
        main.idle()
        assertNull("a stranger must not make DriveLift fetch anything", tell)
        assertTrue(answers.isEmpty())

        ask(isTrusted = true)
        main.idle()
        assertEquals(listOf<Int?>(null), answers)
        LauncherBridgeState.update { it.copy(tempC = 24) }
        tell!!.invoke()
        main.idle()
        assertEquals(listOf(null, 24), answers)
    }

    @Test
    fun theLineSaysWhatIsKnownAndWhyThereIsNothing() {
        val came = OpenMeteoClient.parseWeatherAndAqi(FORECAST, AIR, now)
        assertEquals("24\u00B0 Haze, air quality 168. Updated just now.", weatherStory(CityWeatherState(karachi, came), now))
        assertEquals("24\u00B0 Haze, air quality 168. Updated 12 min ago.", weatherStory(CityWeatherState(karachi, came), now + 12 * 60_000L))
        assertTrue("did not come" in weatherStory(CityWeatherState(karachi, hasFailed = true), now))
        assertTrue("2 h ago" in weatherStory(CityWeatherState(karachi, came, hasFailed = true), now + 130 * 60_000L))
    }

    private companion object {
        const val FORECAST =
            """{"current":{"temperature_2m":24.3,"apparent_temperature":25.1,"weather_code":45,"wind_speed_10m":11.2,"precipitation_probability":5},"hourly":{"temperature_2m":[24,22,20],"precipitation_probability":[5,10,20]}}"""
        const val AIR = """{"current":{"us_aqi":168,"uv_index":4.1}}"""
    }
}
