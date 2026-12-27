package com.drivelift.app.feature.cockpit.launcher

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.GlassBackdrop
import com.drivelift.app.ui.Tokens
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pictures of the weather settings at normal text, large text and on a small phone. The figures are made up. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CityWeatherScreenshotTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val record = System.getProperty("roborazzi.test.record") == "true"
    private val karachi = City("Karachi", "PK", "", 24.86, 67.01)
    private val now = 1_800_000_000_000L
    private val reading = OpenMeteoSnapshot(24, 25, 11, 5, 168, 4, "Haze", intArrayOf(24, 22), floatArrayOf(0.05f, 0.1f), now - 12 * 60_000L)

    @Test
    fun aChosenCity() {
        var isRemoved = false
        eachSize("weather-city", CityWeatherState(karachi, reading), onRemove = { isRemoved = true }) {
            compose.onNodeWithTag("weather-remove").assertHeightIsAtLeast(Tokens.TouchTarget).assertWidthIsAtLeast(Tokens.TouchTarget)
            compose.onNodeWithTag("weather-remove").performClick()
        }
        assertTrue(isRemoved)
    }

    @Test
    fun typingACity() {
        val names = listOf(karachi, City("Karaj", "IR", "", 35.83, 50.99), City("Karaman", "TR", "", 37.18, 33.22))
        val chosen = ArrayList<City>()
        eachSize("weather-typing", CityWeatherState(), typed = "kara", matches = names, onChoose = { chosen += it }) {
            compose.onNodeWithTag("weather-match-1").assertHeightIsAtLeast(Tokens.TouchTarget).performClick()
        }
        assertEquals(List(3) { names[1] }, chosen)
    }

    @Test
    fun noCityOfThatNameAndNoNetwork() {
        eachSize("weather-nothing", CityWeatherState(karachi, hasFailed = true), typed = "qqqq", matches = emptyList()) {
            compose.onNodeWithTag("weather-no-match").assertExists()
        }
    }

    private fun eachSize(
        name: String,
        state: CityWeatherState,
        typed: String = "",
        matches: List<City>? = null,
        onChoose: (City) -> Unit = {},
        onRemove: () -> Unit = {},
        check: () -> Unit,
    ) {
        val sizes = listOf(
            Triple("standard", "w360dp-h780dp-xhdpi", 1f),
            Triple("large_font", "w360dp-h780dp-xhdpi", 1.5f),
            Triple("compact", "w320dp-h640dp-xhdpi", 1f),
        )
        for ((size, qualifiers, fontScale) in sizes) {
            RuntimeEnvironment.setQualifiers(qualifiers)
            RuntimeEnvironment.setFontScale(fontScale)
            compose.mainClock.autoAdvance = false
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        DriveLiftTheme {
                            GlassBackdrop {
                                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Tokens.Edge)) {
                                    CityWeatherSectionContent(state, typed, matches, now, onType = {}, onChoose = onChoose, onRemove = onRemove)
                                }
                            }
                        }
                    }
                }
                repeat(6) {
                    Snapshot.sendApplyNotifications()
                    shadowOf(Looper.getMainLooper()).idle()
                    compose.mainClock.advanceTimeBy(64)
                }
                if (record) compose.onRoot().captureRoboImage("build/outputs/screenshots/$name-$size.png")
                check()
            }
        }
    }
}
