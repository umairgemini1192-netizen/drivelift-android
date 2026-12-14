package com.drivelift.app.feature.volumebubble

import android.media.AudioManager
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import com.drivelift.app.ui.DriveLiftTheme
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

/**
 * The volume bubble's panel with screen brightness (owner request, 14 December 2026: "Add screen
 * brightness level in volume picker, along with auto, 50% 80% 90%"), at normal text, 1.5x text and
 * a 320 dp phone. Images go to `build/outputs/screenshots/volume-panel/`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class VolumePanelUiTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val record = System.getProperty("roborazzi.test.record") == "true"

    private enum class Variant(val qualifiers: String, val fontScale: Float) {
        STANDARD("w360dp-h780dp-xhdpi", 1f),
        LARGE_FONT("w360dp-h780dp-xhdpi", 1.5f),
        COMPACT("w320dp-h640dp-xhdpi", 1f),
    }

    private class FakeVolumes : VolumeReader {
        override fun level(stream: PanelStream) = 7
        override fun max(stream: PanelStream) = 15
        override fun min(stream: PanelStream) = 0
        override fun set(stream: PanelStream, value: Int) = true
        override fun mediaMuted() = false
        override fun toggleMediaMute() = Unit
        override fun ringerMode() = AudioManager.RINGER_MODE_NORMAL
        override fun setRingerMode(mode: Int) = true
    }

    private class FakeBrightness(var allowed: Boolean, var auto: Boolean = false, var level: Int = 80) : BrightnessControl {
        val writes = ArrayList<String>()
        override fun canWrite() = allowed
        override fun isAuto() = auto
        override fun percent() = level
        override fun setAuto(): Boolean {
            writes += "auto"
            auto = true
            return true
        }
        override fun setPercent(percent: Int): Boolean {
            writes += "$percent"
            auto = false
            level = percent
            return true
        }
    }

    private fun pump(times: Int = 8, stepMs: Long = 64) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(stepMs)
        Thread.sleep(10)
    }

    private fun show(variant: Variant, brightness: FakeBrightness, onAllow: () -> Unit = {}, check: () -> Unit) {
        RuntimeEnvironment.setQualifiers(variant.qualifiers)
        RuntimeEnvironment.setFontScale(variant.fontScale)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        VolumePanel(reader = FakeVolumes(), onClose = {}, brightness = brightness, onAllowBrightness = onAllow)
                    }
                }
            }
            pump()
            check()
        }
    }

    @Test
    fun brightnessShowsTheLevelAndItsPresets() {
        if (record) java.io.File("build/outputs/screenshots/volume-panel").mkdirs()
        for (variant in Variant.entries) {
            val brightness = FakeBrightness(allowed = true, level = 80)
            show(variant, brightness) {
                compose.onNodeWithTag("volume-row-brightness", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag("volume-brightness-level", useUnmergedTree = true).assertTextEquals("80%")
                compose.onNodeWithTag("volume-brightness-80").assertIsSelected()
                // Captured before any tap: a tap's ripple keeps the render thread animating, and a
                // capture taken during it can wait forever on CI.
                if (record) {
                    compose.onRoot().captureRoboImage(
                        "build/outputs/screenshots/volume-panel/volume-panel-brightness-${variant.name.lowercase()}.png",
                    )
                }
                compose.onNodeWithTag("volume-brightness-90").performClick()
                pump(6, stepMs = 200)
                compose.onNodeWithTag("volume-brightness-level", useUnmergedTree = true).assertTextEquals("90%")
                compose.onNodeWithTag("volume-brightness-auto").performClick()
                pump(6, stepMs = 200)
                compose.onNodeWithTag("volume-brightness-level", useUnmergedTree = true).assertTextEquals("Auto")
                compose.onNodeWithTag("volume-brightness-auto").assertIsSelected()
                assertEquals(listOf("90", "auto"), brightness.writes)
                assertTrue(compose.onAllNodesWithTagCount("volume-brightness-allow") == 0)
            }
        }
    }

    @Test
    fun withoutPermissionATapAsksAndChangesNothing() {
        if (record) java.io.File("build/outputs/screenshots/volume-panel").mkdirs()
        for (variant in Variant.entries) {
            var asked = 0
            val brightness = FakeBrightness(allowed = false, auto = true)
            show(variant, brightness, onAllow = { asked++ }) {
                compose.onNodeWithTag("volume-brightness-allow").performScrollTo().assertIsDisplayed()
                if (record) {
                    compose.onRoot().captureRoboImage(
                        "build/outputs/screenshots/volume-panel/volume-panel-brightness-allow-${variant.name.lowercase()}.png",
                    )
                }
                compose.onNodeWithTag("volume-brightness-50").performClick()
                pump(6, stepMs = 200)
                assertEquals(1, asked)
                assertTrue(brightness.writes.isEmpty())
                compose.onNodeWithTag("volume-brightness-level", useUnmergedTree = true).assertTextEquals("Auto")
            }
        }
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTagCount(tag: String): Int =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size
}
