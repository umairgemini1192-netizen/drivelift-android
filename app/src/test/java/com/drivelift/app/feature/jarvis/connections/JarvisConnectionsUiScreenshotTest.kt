package com.drivelift.app.feature.jarvis.connections

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.feature.jarvis.harness.NetworkCallTripwireRule
import com.drivelift.app.feature.savelink.SecretBox
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.GlassBackdrop
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class JarvisConnectionsUiScreenshotTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    @get:Rule
    val tripwire = NetworkCallTripwireRule()

    private val app: DriveLiftApp get() = ApplicationProvider.getApplicationContext()
    private val record = System.getProperty("roborazzi.test.record") == "true"

    private enum class Variant(val qualifiers: String, val fontScale: Float) {
        STANDARD("w360dp-h780dp-xhdpi", 1f),
        LARGE_FONT("w360dp-h780dp-xhdpi", 1.5f),
        COMPACT("w320dp-h640dp-xhdpi", 1f),
    }

    @Before
    fun setUp() {
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
        RuntimeEnvironment.setFontScale(1f)
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun tearDown() {
        RuntimeEnvironment.setFontScale(1f)
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
        pump(6)
    }

    private fun pump(times: Int = 8) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
        Thread.sleep(10)
    }

    // performScrollTo() waits for idle on an animated verticalScroll while mainClock.autoAdvance is false,
    // which never returns. Swipe the root container manually until the target node is displayed.
    private fun ensureVisible(tag: String) {
        if (runCatching { compose.onNodeWithTag(tag).assertIsDisplayed() }.isSuccess) return
        for ((startRatio, endRatio) in listOf(0.8f to 0.3f, 0.3f to 0.8f)) {
            var swipes = 0
            while (swipes < 12 && runCatching { compose.onNodeWithTag(tag).assertIsDisplayed() }.isFailure) {
                compose.onRoot().performTouchInput {
                    swipe(
                        start = Offset(centerX, height * startRatio),
                        end = Offset(centerX, height * endRatio),
                        durationMillis = 200,
                    )
                }
                pump(8)
                swipes += 1
            }
            if (runCatching { compose.onNodeWithTag(tag).assertIsDisplayed() }.isSuccess) return
        }
        compose.onNodeWithTag(tag).assertIsDisplayed()
    }

    private fun newController(): JarvisConnectionsController {
        val passthroughBox = object : SecretBox {
            override fun seal(plain: ByteArray): ByteArray = plain
            override fun open(sealed: ByteArray): ByteArray = sealed
        }
        return JarvisConnectionsController(
            store = JarvisConnectionsStore(temp.newFolder("jarvis-ui"), passthroughBox),
        )
    }

    private fun launchAndCaptureV3(
        name: String,
        content: @androidx.compose.runtime.Composable () -> Unit,
        verify: (Variant) -> Unit,
    ) {
        if (record) java.io.File("build/outputs/screenshots/v3").mkdirs()
        for (variant in Variant.entries) {
            RuntimeEnvironment.setQualifiers(variant.qualifiers)
            RuntimeEnvironment.setFontScale(variant.fontScale)
            compose.mainClock.autoAdvance = false
            pump(4)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                    activity.setContent {
                        DriveLiftTheme {
                            GlassBackdrop {
                                content()
                            }
                        }
                    }
                }
                pump(8)
                verify(variant)
                if (record) {
                    compose.onRoot().captureRoboImage(
                        "build/outputs/screenshots/v3/$name-${variant.name.lowercase()}.png",
                    )
                }
            }
        }
    }

    @Test
    fun connectionsDefaultOffAcrossAllVariants() {
        val controller = newController()
        launchAndCaptureV3(
            name = "jarvis_connections_default_off",
            content = {
                JarvisConnectionsScreen(onBack = {}, controller = controller)
            },
            verify = {
                compose.onNodeWithTag("jarvis-privacy-mode-row").assertIsDisplayed().assertIsOff()
                for (feature in JarvisConnectionFeature.entries) {
                    val tag = "jarvis-connection-${feature.id}"
                    ensureVisible(tag)
                    compose.onNodeWithTag(tag).assertIsOff()
                }
            },
        )
    }

    @Test
    fun connectionsWithSelectedFeaturesEnabledAcrossAllVariants() {
        val controller = newController().apply {
            setFeatureEnabled(JarvisConnectionFeature.CLOUD_AI, true)
            setFeatureEnabled(JarvisConnectionFeature.DRIVE, true)
        }
        launchAndCaptureV3(
            name = "jarvis_connections_enabled",
            content = {
                JarvisConnectionsScreen(onBack = {}, controller = controller)
            },
            verify = {
                compose.onNodeWithTag("jarvis-privacy-mode-row").assertIsDisplayed().assertIsOff()
                ensureVisible("jarvis-connection-cloud_ai")
                compose.onNodeWithTag("jarvis-connection-cloud_ai").assertIsOn()
                ensureVisible("jarvis-connection-drive")
                compose.onNodeWithTag("jarvis-connection-drive").assertIsOn()
                ensureVisible("jarvis-connection-network_speech")
                compose.onNodeWithTag("jarvis-connection-network_speech").assertIsOff()
            },
        )
    }

    @Test
    fun connectionsWithPrivacyModeOnAcrossAllVariants() {
        val controller = newController().apply {
            setFeatureEnabled(JarvisConnectionFeature.CLOUD_AI, true)
            setFeatureEnabled(JarvisConnectionFeature.NETWORK_SPEECH, true)
            setPrivacyMode(true)
        }
        launchAndCaptureV3(
            name = "jarvis_connections_privacy_mode",
            content = {
                JarvisConnectionsScreen(onBack = {}, controller = controller)
            },
            verify = {
                compose.onNodeWithTag("jarvis-privacy-mode-row").assertIsDisplayed().assertIsOn()
                compose.onNodeWithTag("jarvis-privacy-mode-banner").assertIsDisplayed()
            },
        )
    }

    @Test
    fun togglingSwitchesUpdatesControllerAndUi() {
        val controller = newController()
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            JarvisConnectionsScreen(onBack = {}, controller = controller)
                        }
                    }
                }
            }
            pump(8)

            ensureVisible("jarvis-connection-cloud_ai")
            compose.onNodeWithTag("jarvis-connection-cloud_ai").performClick()
            pump(4)
            assertTrue(controller.isNetworkAllowed(JarvisConnectionFeature.CLOUD_AI))

            ensureVisible("jarvis-privacy-mode-row")
            compose.onNodeWithTag("jarvis-privacy-mode-row").performClick()
            pump(4)
            assertTrue(controller.state.value.privacyMode)
            compose.onNodeWithTag("jarvis-privacy-mode-banner").assertIsDisplayed()
        }
    }
}
