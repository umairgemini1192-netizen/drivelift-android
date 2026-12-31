package com.drivelift.app.feature.volumebubble

import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ActivityScenario
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.GlassBackdrop
import com.drivelift.app.ui.Tokens
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
 * The volume and brightness panel (owner request, 31 December 2026) at normal text, at 1.5 times
 * the text size and 320 dp wide, and what a finger does on its balls.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class VolumePanelScreenshotTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val record = System.getProperty("roborazzi.test.record") == "true"

    private enum class Variant(val qualifiers: String, val fontScale: Float) {
        STANDARD("w360dp-h780dp-xhdpi", 1f),
        LARGE_FONT("w360dp-h780dp-xhdpi", 1.5f),
        COMPACT("w320dp-h640dp-xhdpi", 1f),
    }

    private class Levels(var muted: Boolean = false, var ringer: Int = AudioManager.RINGER_MODE_NORMAL) : VolumeReader {
        val now = mutableMapOf(
            PanelStream.CALL to 14, PanelStream.MEDIA to 12, PanelStream.RING to 5, PanelStream.NOTIFICATION to 4, PanelStream.ALARM to 3,
        )
        override fun level(stream: PanelStream) = now.getValue(stream)
        override fun max(stream: PanelStream) = when (stream) {
            PanelStream.CALL -> 14
            PanelStream.MEDIA -> 25
            PanelStream.ALARM -> 6
            else -> 7
        }
        override fun min(stream: PanelStream) = 0
        override fun set(stream: PanelStream, value: Int): Boolean {
            now[stream] = value
            return true
        }
        override fun mediaMuted() = muted
        override fun toggleMediaMute() {
            muted = !muted
        }
        override fun ringerMode() = ringer
        override fun setRingerMode(mode: Int): Boolean {
            ringer = mode
            return true
        }
    }

    private class Light(private val allowed: Boolean, private var auto: Boolean, private var level: Int) : BrightnessControl {
        override fun canWrite() = allowed
        override fun isAuto() = auto
        override fun percent() = level
        override fun setAuto(): Boolean {
            auto = true
            return true
        }
        override fun setPercent(percent: Int): Boolean {
            auto = false
            level = percent
            return true
        }
    }

    @After
    fun tearDown() {
        RuntimeEnvironment.setFontScale(1f)
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
    }

    private fun pump(times: Int = 8) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }

    private fun show(variant: Variant, content: @Composable () -> Unit, check: () -> Unit) {
        RuntimeEnvironment.setQualifiers(variant.qualifiers)
        RuntimeEnvironment.setFontScale(variant.fontScale)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent { DriveLiftTheme { GlassBackdrop { content() } } } }
            pump()
            check()
        }
    }

    private fun picture(name: String, levels: () -> Levels, light: () -> Light, verify: () -> Unit = {}) {
        for (variant in Variant.entries) {
            val reader = levels()
            val control = light()
            show(variant, { VolumePanel(reader = reader, onClose = {}, brightness = control) }) {
                val panel = compose.onNodeWithTag("volume-panel").getBoundsInRoot()
                val tags = PanelStream.entries.map { "volume-row-${it.name.lowercase()}" } +
                    listOf("mute", "vibrate", "silent", "close").map { "volume-panel-$it" } +
                    listOf("auto", "50", "80", "90", "slider").map { "volume-brightness-$it" }
                tags.forEach { tag ->
                    val box = compose.onNodeWithTag(tag).assertHeightIsAtLeast(Tokens.TouchTarget).assertWidthIsAtLeast(Tokens.TouchTarget).getUnclippedBoundsInRoot()
                    assertTrue("$tag starts inside the panel", box.left >= panel.left)
                    assertTrue("$tag ends inside the panel", box.right <= panel.right)
                }
                // The five levels never lie over each other.
                val balls = PanelStream.entries.map { it to compose.onNodeWithTag("volume-row-${it.name.lowercase()}").getUnclippedBoundsInRoot() }
                balls.forEach { (a, first) ->
                    balls.filter { it.first > a }.forEach { (b, second) ->
                        val apart = first.right <= second.left || second.right <= first.left || first.bottom <= second.top || second.bottom <= first.top
                        assertTrue("$a and $b stand apart", apart)
                    }
                }
                verify()
                if (record) compose.onRoot().captureRoboImage("build/outputs/screenshots/$name-${variant.name.lowercase()}.png")
            }
        }
    }

    @Test
    fun theLevelsStandRoundTheBigOne() = picture("volume-panel", { Levels() }, { Light(allowed = true, auto = false, level = 80) }) {
        compose.onAllNodesWithText("12 of 25", useUnmergedTree = true)[0].assertExists()
        compose.onAllNodesWithText("14 of 14", useUnmergedTree = true)[0].assertExists()
        compose.onNodeWithTag("volume-brightness-80").assertIsSelected()
    }

    @Test
    fun silentWithMediaMutedAndBrightnessNotAllowed() = picture(
        "volume-panel-silent",
        {
            Levels(muted = true, ringer = AudioManager.RINGER_MODE_SILENT).apply {
                now[PanelStream.RING] = 0
                now[PanelStream.NOTIFICATION] = 0
            }
        },
        { Light(allowed = false, auto = true, level = 55) },
    ) {
        compose.onAllNodesWithText("Muted", useUnmergedTree = true)[0].assertExists()
        compose.onNodeWithTag("volume-panel-mute").assertIsSelected()
        compose.onNodeWithTag("volume-panel-silent").assertIsSelected()
        compose.onNodeWithTag("volume-brightness-allow").performScrollTo().assertHeightIsAtLeast(Tokens.TouchTarget)
    }

    @Test
    fun aSlideOnTheBigBallMovesItsLevelStepByStep() {
        val levels = Levels()
        show(Variant.STANDARD, { VolumePanel(reader = levels, onClose = {}) }) {
            compose.onNodeWithTag("volume-row-media").performTouchInput {
                swipe(center, center - Offset(0f, height * 0.4f), durationMillis = 300)
            }
            pump()
            val louder = levels.now.getValue(PanelStream.MEDIA)
            assertTrue("up is louder: $louder", louder in 17..25)
            compose.onNodeWithTag("volume-row-media").performTouchInput {
                swipe(center, center + Offset(0f, height * 0.45f), durationMillis = 300)
            }
            pump()
            assertTrue("down is quieter", levels.now.getValue(PanelStream.MEDIA) < louder)
            assertEquals("nothing else moved", 3, levels.now.getValue(PanelStream.ALARM))
        }
    }

    @Test
    fun aTouchedLevelTradesPlacesWithTheBigOneAndOneMoveAlsoSetsIt() {
        val levels = Levels()
        show(Variant.STANDARD, { VolumePanel(reader = levels, onClose = {}) }) {
            val before = compose.onNodeWithTag("volume-row-alarm").getUnclippedBoundsInRoot()
            compose.onNodeWithTag("volume-row-alarm").performTouchInput { click(Offset(centerX, height * 0.3f)) }
            pump()
            val alarm = compose.onNodeWithTag("volume-row-alarm").getUnclippedBoundsInRoot()
            assertTrue("the alarm is the big one now", (alarm.right - alarm.left) > (before.right - before.left))
            assertEquals("a tap alone changes no level", 3, levels.now.getValue(PanelStream.ALARM))
            val media = compose.onNodeWithTag("volume-row-media").getUnclippedBoundsInRoot()
            assertEquals("media waits where the alarm was", before.left.value, media.left.value, 1f)

            compose.onNodeWithTag("volume-row-ring").performTouchInput {
                val from = Offset(centerX, height * 0.3f)
                swipe(from, from - Offset(0f, height * 0.8f), durationMillis = 300)
            }
            pump()
            assertTrue("one move on a waiting ball sets it", levels.now.getValue(PanelStream.RING) > 5)
        }
    }

    @Test
    fun talkBackSetsALevelThroughTheSameRow() {
        val levels = Levels()
        show(Variant.STANDARD, { VolumePanel(reader = levels, onClose = {}) }) {
            compose.onNodeWithTag("volume-row-call").performSemanticsAction(SemanticsActions.SetProgress) { it(6f) }
            pump()
            assertEquals(6, levels.now.getValue(PanelStream.CALL))
        }
    }

    @Test
    fun doneAndATapOutsideCloseThePanel() {
        var closed = 0
        show(Variant.STANDARD, { VolumePanel(reader = Levels(), onClose = { closed++ }) }) {
            compose.onNodeWithTag("volume-panel").performTouchInput { click(Offset(centerX, 4f)) }
            pump()
            assertEquals("a tap on the panel keeps it", 0, closed)
            compose.onNodeWithTag("volume-panel-close").performClick()
            pump()
            assertEquals(1, closed)
        }
        show(Variant.STANDARD, { VolumePanel(reader = Levels(), onClose = { closed++ }) }) {
            compose.onNodeWithTag("volume-panel-scrim").performTouchInput { click(Offset(4f, 4f)) }
            pump()
            assertEquals(2, closed)
        }
    }

    @Test
    fun anyShapeCanBeTheStart() {
        val pill = PanelStart(Rect(1_000f, 400f, 1_080f, 700f), corner = 40f)
        assertEquals(pill, PanelStart.from(pill.writeTo(Intent())))
        assertNull(PanelStart.from(Intent()))
        // A corner larger than the box is a full circle or pill, and a box with no size is no start.
        assertEquals(40f, PanelStart.from(PanelStart(pill.box, corner = 500f).writeTo(Intent()))!!.corner, 0f)
        assertNull(PanelStart.from(PanelStart(Rect(5f, 5f, 5f, 5f), corner = 0f).writeTo(Intent())))
    }

    @Test
    fun withoutAStartThePanelComesFromTheBubbleOrTheKeysSide() {
        val left = PanelStart.atEdge(bubbleShown = true, onRight = false, bubbleTop = 900, sizePx = 96f, screenWidth = 1_080f, screenHeight = 2_400f)
        assertEquals(Offset(0f, 948f), left.box.center)
        val keys = PanelStart.atEdge(bubbleShown = false, onRight = false, bubbleTop = -1, sizePx = 96f, screenWidth = 1_080f, screenHeight = 2_400f)
        assertEquals(1_080f, keys.box.center.x, 0f)
    }
}
