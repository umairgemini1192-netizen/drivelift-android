package com.drivelift.app.feature.cockpit.launcher

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The chosen city, its weather as far as it is known, and whether the last try to renew it failed. */
data class CityWeatherState(
    val city: City? = null,
    val weather: OpenMeteoSnapshot? = null,
    val isLoading: Boolean = false,
    val hasFailed: Boolean = false,
)

/**
 * The weather of the one city that the owner typed. Off until there is a city. It asks nobody by itself:
 * Open-Meteo is asked when the launcher shows Home, or a city is chosen, and at most every 30 minutes. So
 * nothing runs in the background, and without the launcher nothing is ever fetched.
 */
class CityWeather(
    private val prefs: SharedPreferences,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val client: OpenMeteoClient = OpenMeteoClient(clockMs = clockMs),
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    constructor(context: Context) : this(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE))

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var isAsking = false
    private var triedAtMs = 0L

    private val current = MutableStateFlow(load())
    val state: StateFlow<CityWeatherState> = current.asStateFlow()

    init {
        publish(current.value)
    }

    /** Another city, or none. The weather of the old one is gone at once. */
    @Synchronized
    fun choose(city: City?) {
        prefs.edit {
            clear()
            if (city != null) {
                putString(NAME, city.name)
                putString(COUNTRY, city.countryCode)
                putString(REGION, city.region)
                putString(LATITUDE, city.latitude.toString())
                putString(LONGITUDE, city.longitude.toString())
            }
        }
        triedAtMs = 0L
        show(CityWeatherState(city))
        if (city != null) renew()
    }

    /** Fetches when the last weather is 30 minutes old. [onNews] is called only when newer weather came. */
    @Synchronized
    fun renew(onNews: () -> Unit = {}) {
        val asked = current.value
        val city = asked.city ?: return
        val now = clockMs()
        val age = asked.weather?.let { now - it.fetchedAtMs }
        // A clock that was set back must not keep old weather for ever.
        if (age != null && age in 0 until OpenMeteoClient.WEATHER_REFRESH_MS) return
        if (now - triedAtMs in 0 until TRY_AGAIN_MS) return
        if (isAsking) return
        isAsking = true
        triedAtMs = now
        show(asked.copy(isLoading = true))
        scope.launch {
            val news = runCatching { client.fetchIfStale(city.coordinates, force = true) }.getOrNull()
                ?.takeIf { it.fetchedAtMs != asked.weather?.fetchedAtMs }
            if (keep(city, asked.weather, news, onNews)) onNews()
        }
    }

    /** True when [news] is about the city that is still the chosen one. */
    @Synchronized
    private fun keep(city: City, before: OpenMeteoSnapshot?, news: OpenMeteoSnapshot?, onNews: () -> Unit): Boolean {
        isAsking = false
        if (current.value.city != city) {
            renew(onNews)
            return false
        }
        if (news != null) prefs.edit { putString(WEATHER, news.toJson()) }
        show(CityWeatherState(city, news ?: before, isLoading = false, hasFailed = news == null))
        return news != null
    }

    private fun show(state: CityWeatherState) {
        current.value = state
        publish(state)
    }

    private fun publish(state: CityWeatherState) {
        LauncherBridgeState.update { it.withWeather(state.weather, citySet = state.city != null) }
    }

    private fun load(): CityWeatherState {
        val name = prefs.getString(NAME, null) ?: return CityWeatherState()
        val latitude = prefs.getString(LATITUDE, null)?.toDoubleOrNull() ?: return CityWeatherState()
        val longitude = prefs.getString(LONGITUDE, null)?.toDoubleOrNull() ?: return CityWeatherState()
        val city = City(name, prefs.getString(COUNTRY, "").orEmpty(), prefs.getString(REGION, "").orEmpty(), latitude, longitude)
        val weather = prefs.getString(WEATHER, null)?.let(::weatherFromJson)
        return CityWeatherState(city, weather)
    }

    companion object {
        internal const val PREFS = "launcher_weather_prefs"

        /** After a try that failed, for example without a network. */
        internal const val TRY_AGAIN_MS = 5L * 60_000L

        private const val NAME = "city"
        private const val COUNTRY = "country"
        private const val REGION = "region"
        private const val LATITUDE = "latitude"
        private const val LONGITUDE = "longitude"
        private const val WEATHER = "weather"
    }
}
