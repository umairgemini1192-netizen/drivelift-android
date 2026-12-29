package com.drivelift.app.feature.cockpit.launcher

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drivelift.app.Graph
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.Tokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where the owner types the city whose weather the launcher shows. */
@Composable
fun CityWeatherSection() {
    val context = LocalContext.current
    val weather = remember(context) { Graph.get(context).cityWeather }
    val state by weather.state.collectAsStateWithLifecycle()
    var typed by rememberSaveable { mutableStateOf("") }
    var cities by remember { mutableStateOf<CityList?>(null) }
    var matches by remember { mutableStateOf<List<City>?>(null) }
    LaunchedEffect(typed) {
        if (typed.trim().length < CityList.LEAST_LETTERS) {
            matches = null
            return@LaunchedEffect
        }
        matches = withContext(Dispatchers.Default) {
            val list = cities ?: CityList.load(context)
            cities = list
            list.matches(typed)
        }
    }
    CityWeatherSectionContent(
        state = state,
        typed = typed,
        matches = matches,
        nowMs = System.currentTimeMillis(),
        onType = { typed = it },
        onChoose = {
            weather.choose(it)
            typed = ""
        },
        onRemove = { weather.choose(null) },
    )
}

/** [matches] is null while nothing is looked for, and empty when no city has that name. */
@Composable
internal fun CityWeatherSectionContent(
    state: CityWeatherState,
    typed: String,
    matches: List<City>?,
    nowMs: Long,
    onType: (String) -> Unit,
    onChoose: (City) -> Unit,
    onRemove: () -> Unit,
) {
    GlassPanel(Modifier.fillMaxWidth().testTag("settings-weather")) {
        Column(Modifier.padding(horizontal = Tokens.Gutter, vertical = Tokens.Medium)) {
            val city = state.city
            if (city != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(city.label(), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            weatherStory(state, nowMs),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("weather-story").semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    IconButton(onClick = onRemove, modifier = Modifier.size(Tokens.TouchTarget).testTag("weather-remove")) {
                        Icon(Icons.Outlined.Close, contentDescription = "Remove ${city.name}")
                    }
                }
            } else {
                Text("Shows the weather and the air quality on the DriveLift Launcher.", style = MaterialTheme.typography.bodyLarge)
            }
            OutlinedTextField(
                value = typed,
                onValueChange = onType,
                label = { Text(if (city == null) "Type your city" else "Type another city") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = Tokens.Small).testTag("weather-city-input"),
            )
            matches?.forEachIndexed { at, match ->
                if (at > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(role = Role.Button) { onChoose(match) }
                        .heightIn(min = Tokens.TouchTarget)
                        .padding(vertical = Tokens.Small)
                        .testTag("weather-match-$at"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(match.label(), style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (matches?.isEmpty() == true) {
                Text(
                    "No city of that name in the list. Check the spelling, or type the nearest larger city.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = Tokens.Small).testTag("weather-no-match"),
                )
            }
            Text(
                WEATHER_PRIVACY,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Tokens.Medium),
            )
            Text(
                WEATHER_CREDIT,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Tokens.Small),
            )
        }
    }
}

internal const val WEATHER_PRIVACY =
    "Fetched while Home is on screen, at most every 30 minutes. Only the coordinates of the city are sent. No account, and your location is never asked for."

internal const val WEATHER_CREDIT =
    "Weather by Open-Meteo.com, air quality by CAMS, cities by GeoNames. All CC BY 4.0."

/** One line about the city's weather, or why there is none. */
internal fun weatherStory(state: CityWeatherState, nowMs: Long): String {
    val now = state.weather
    if (now == null) {
        return when {
            state.isLoading -> "Getting the weather."
            state.hasFailed -> "The weather did not come. It is tried again when Home is on screen. Check the internet connection."
            else -> "The weather comes when Home is on screen."
        }
    }
    val figures = listOfNotNull("${now.tempC}\u00B0 ${now.condition}", now.aqi?.let { "air quality $it" }).joinToString(", ")
    val minutes = ((nowMs - now.fetchedAtMs) / 60_000L).coerceAtLeast(0L)
    val age = when {
        minutes < 1L -> "just now"
        minutes < 60L -> "$minutes min ago"
        else -> "${minutes / 60L} h ago"
    }
    return if (state.hasFailed) "$figures. From $age, newer weather did not come." else "$figures. Updated $age."
}
