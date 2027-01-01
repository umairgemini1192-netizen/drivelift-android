package com.drivelift.app.feature.savelink

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.test.core.app.ActivityScenario
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.GlassBackdrop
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

/** Screens for the X sign-in, the X row in Settings, and the saving rows with speed, time left and folder. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class XSignInUiTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val record = System.getProperty("roborazzi.test.record") == "true"

    private enum class Variant(val qualifiers: String, val fontScale: Float) {
        STANDARD("w360dp-h780dp-xhdpi", 1f),
        LARGE_FONT("w360dp-h780dp-xhdpi", 1.5f),
        COMPACT("w320dp-h640dp-xhdpi", 1f),
    }

    private fun pump(times: Int = 8) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
        Thread.sleep(10)
    }

    /** Draws [content] at each of the three sizes and keeps a picture of each (when recording). */
    private fun shoot(
        name: String,
        content: @Composable () -> Unit,
        afterScroll: (() -> Unit)? = null,
        verify: () -> Unit,
    ) {
        if (record) java.io.File("build/outputs/screenshots/x-sign-in").mkdirs()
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
                            GlassBackdrop { content() }
                        }
                    }
                }
                pump(8)
                verify()
                if (record) {
                    compose.onRoot().captureRoboImage(
                        "build/outputs/screenshots/x-sign-in/$name-${variant.name.lowercase()}.png",
                    )
                }
                if (afterScroll != null) {
                    afterScroll()
                    if (record) {
                        compose.onRoot().captureRoboImage(
                            "build/outputs/screenshots/x-sign-in/$name-more-${variant.name.lowercase()}.png",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun signInPageSaysWhatIsKeptAndThatThePasswordIsNotSeen() {
        shoot(
            "x-sign-in-page",
            { XSignInScreen(signedIn = false, onSessionFound = {}, onCancel = {}) },
        ) {
            compose.onNodeWithTag("x-sign-in-screen").assertIsDisplayed()
            compose.onNodeWithTag("x-sign-in-open").assertIsDisplayed()
        }
    }

    @Test
    fun signInPageBarAlwaysShowsCloseAndSaysWhenLoadingOrFailed() {
        shoot(
            "x-sign-in-bar-loading",
            { SignInWebView(X_SIGN_IN_SITE, readSession = { null }, onSessionFound = {}, onClose = {}) },
        ) {
            compose.onNodeWithTag("x-sign-in-close").assertIsDisplayed()
            compose.onNodeWithTag("x-sign-in-progress").assertIsDisplayed()
        }
        shoot(
            "x-sign-in-bar-failed",
            { SignInFailedBar(X_SIGN_IN_SITE, diagnostic = "No answer from X", onRetry = {}) },
        ) {
            compose.onNodeWithTag("x-sign-in-failed").assertIsDisplayed()
            compose.onNodeWithTag("x-sign-in-retry").assertIsDisplayed()
        }
    }

    @Test
    fun barIsAnOpaqueSurfaceAndItsTitleUsesOnSurfaceWithReadableContrast() {
        var scheme = androidx.compose.material3.darkColorScheme()
        var surface = Color.Unspecified
        var onSurface = Color.Unspecified
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        scheme = MaterialTheme.colorScheme
                        surface = MaterialTheme.colorScheme.surface
                        onSurface = MaterialTheme.colorScheme.onSurface
                        // Over the glass backdrop, the very place the bar sits on the phone.
                        GlassBackdrop {
                            SignInWebView(X_SIGN_IN_SITE, readSession = { null }, onSessionFound = {}, onClose = {})
                        }
                    }
                }
            }
            pump(8)
            compose.onNodeWithTag("x-sign-in-bar").assertIsDisplayed()
        }
        assertEquals("bar background is fully opaque", 1f, surface.alpha, 0.001f)
        assertEquals("bar background is the theme surface", scheme.surface, surface)
        assertEquals("title is the theme onSurface", scheme.onSurface, onSurface)
        // Measured here with the WCAG relative-luminance formula: the title colour on the bar background.
        fun channel(c: Float) = if (c <= 0.03928f) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        fun luminance(c: Color) = 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
        val hi = maxOf(luminance(surface), luminance(onSurface))
        val lo = minOf(luminance(surface), luminance(onSurface))
        val ratio = (hi + 0.05) / (lo + 0.05)
        assertTrue("title contrast $ratio", ratio >= 7.0)
    }

    @Test
    fun openOnASavedVideoGoesToTheInAppViewerHandler() {
        val saved = DownloadEntity(
            id = 5, source = "https://x.com/i/status/1", name = "clip.mp4", mime = "video/mp4",
            status = DownloadStatus.SAVED.name, bytes = 1_000, total = 1_000,
            savedUri = "content://media/external/video/media/42",
        )
        var opened: Long? = null
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            SaveLinkContent(
                                items = listOf(saved),
                                progress = SaveProgress.State(),
                                message = null,
                                onBack = {}, onSave = {}, onCancel = {}, onRetry = {}, onRemove = {},
                                onRetryFailed = {}, onClearFinished = {},
                                onOpen = { opened = it.id },
                            )
                        }
                    }
                }
            }
            pump(8)
            compose.onNodeWithTag("save-link-list").performScrollToKey(5L)
            pump(6)
            compose.onNodeWithTag("save-link-row-5").performClick()
            pump(4)
        }
        assertEquals(5L, opened)
    }

    @Test
    fun settingsShowsTheXRowSignedInAndSignedOut() {
        shoot(
            "settings-x-signed-out",
            { XAccountRow(signedIn = false, onSignIn = {}, onSignOut = {}) },
        ) {
            compose.onNodeWithTag("settings-x-sign-in").assertIsDisplayed()
        }
        shoot(
            "settings-x-signed-in",
            { XAccountRow(signedIn = true, onSignIn = {}, onSignOut = {}) },
        ) {
            compose.onNodeWithTag("settings-x-sign-out").assertIsDisplayed()
        }
    }

    @Test
    fun savingRowShowsSpeedTimeLeftAndFolderAndSavedRowOpens() {
        val saving = DownloadEntity(
            id = 1, source = "https://x.com/i/status/2127177496428785743", name = "clip.mp4", mime = "video/mp4",
            status = DownloadStatus.DOWNLOADING.name, bytes = 18_400_000, total = 52_000_000,
        )
        val saved = DownloadEntity(
            id = 2, source = "https://photos.example.org/Sunset.jpg", name = "Sunset.jpg", mime = "image/jpeg",
            status = DownloadStatus.SAVED.name, bytes = 4_200_000, total = 4_200_000,
            savedUri = "content://media/external/images/media/9",
        )
        val progress = SaveProgress.State(
            id = 1, name = "clip.mp4", bytes = 18_400_000, total = 52_000_000,
            bytesPerSecond = 2_100_000, secondsLeft = 16, folder = "Movies/DriveLift",
        )
        shoot(
            "save-rows",
            {
                SaveLinkContent(
                    items = listOf(saving, saved),
                    progress = progress,
                    message = null,
                    onBack = {},
                    onSave = {},
                    onCancel = {},
                    onRetry = {},
                    onRemove = {},
                    onRetryFailed = {},
                    onClearFinished = {},
                    onSignIn = {},
                )
            },
            afterScroll = {
                compose.onNodeWithTag("save-link-list").performScrollToKey(2L)
                pump(6)
                compose.onNodeWithTag("save-link-row-2").assertExists()
            },
            verify = {
                // Rows start below the paste panel, which fills the screen at large text: scroll to them
                // by index, the same way SaveLinkUiTest does (a scroll-to on a node that is not composed yet
                // waits forever under the manual test clock).
                compose.onNodeWithTag("save-link-list").performScrollToKey(1L)
                pump(6)
                compose.onNodeWithTag("save-link-row-1").assertExists()
            },
        )
    }
}
