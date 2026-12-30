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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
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

/** Pictures of the drive time settings at normal text, large text and on a small phone. The places, the key and the figures are made up. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class DriveTimeScreenshotTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val record = System.getProperty("roborazzi.test.record") == "true"
    private val now = 1_800_000_000_000L
    private val ready = DriveTimeState("1 Example Street, Karachi", "2 Sample Road, Karachi", hasKey = true, isLoaded = true)

    @Test
    fun beforeItIsSetUp() {
        val saved = ArrayList<Triple<String, String, String>>()
        eachSize("drive-time-empty", DriveTimeState(isLoaded = true), onSave = { home, office, key -> saved += Triple(home, office, key) }) {
            compose.onNodeWithTag("drive-forget").assertDoesNotExist()
            compose.onNodeWithTag("drive-save").assertHeightIsAtLeast(Tokens.TouchTarget).assertIsNotEnabled()
            compose.onNodeWithTag("drive-home").performTextInput("1 Example Street")
            compose.onNodeWithTag("drive-office").performTextInput("2 Sample Road")
            settle()
            compose.onNodeWithTag("drive-save").assertIsNotEnabled()
            compose.onNodeWithTag("drive-key").performTextInput("made-up-key")
            settle()
            compose.onNodeWithTag("drive-key").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
            press("drive-save")
        }
        assertEquals(List(3) { Triple("1 Example Street", "2 Sample Road", "made-up-key") }, saved)
    }

    @Test
    fun aDriveWithTraffic() {
        var looks = 0
        var isForgotten = false
        val reading = DriveFigures(DriveWay.TO_OFFICE, DriveReading(1_740, 1_260, 14_200), now - 3 * 60_000L)
        eachSize("drive-time-ready", ready.copy(figures = reading), onLook = { looks++ }, onForget = { isForgotten = true }) {
            compose.onNodeWithText("Home to office: 29 min, 14.2 km. 8 min of that is traffic. Checked 3 min ago.").assertExists()
            compose.onNodeWithText(GOOGLE_MAPS_NAME).assertExists()
            press("drive-save")
            press("drive-forget")
        }
        assertEquals(3, looks)
        assertTrue(isForgotten)
    }

    @Test
    fun billingIsOff() {
        eachSize("drive-time-billing", ready.copy(problem = DriveProblem.BILLING)) {
            compose.onNodeWithText("Billing is off", substring = true).assertExists()
        }
    }

    /**
     * Presses it where it is, also below the edge. `performScrollTo` waits until its scroll has ended, and here the clock
     * stands still, so it never came back (the first build of this test, stopped after 20 minutes).
     */
    private fun press(tag: String) {
        compose.onNodeWithTag(tag).assertHeightIsAtLeast(Tokens.TouchTarget).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    private fun settle() = repeat(4) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }

    private fun eachSize(
        name: String,
        state: DriveTimeState,
        onSave: (String, String, String) -> Unit = { _, _, _ -> },
        onLook: () -> Unit = {},
        onForget: () -> Unit = {},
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
                                    DriveTimeSectionContent(state, now, onSave, onLook, onOpenMaps = {}, onForget = onForget)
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
