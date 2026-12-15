package com.drivelift.app.feature.savelink

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.drivelift.app.ui.DriveLiftTheme
import org.junit.After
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
 * preview.78 phone test (15 December 2026): Facebook's passkey screen. The bar that offers the
 * password page stacks its text and button at large font scales and on compact phones (design rule 8).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SignInPasskeyBarTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @After
    fun resetFontScale() = RuntimeEnvironment.setFontScale(1f)

    private fun show(check: (Int) -> Unit) {
        var pressed = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent { DriveLiftTheme { SignInPasskeyBar(FB_SIGN_IN_SITE) { pressed++ } } }
            }
            shadowOf(Looper.getMainLooper()).idle()
            compose.waitForIdle()
            compose.onNodeWithTag("fb-sign-in-password-page").performClick()
            compose.waitForIdle()
            check(pressed)
        }
    }

    private fun buttonBelowText(): Boolean {
        val text = compose.onNodeWithText("passkey", substring = true).fetchSemanticsNode().boundsInRoot
        val button = compose.onNodeWithTag("fb-sign-in-password-page").fetchSemanticsNode().boundsInRoot
        return button.top >= text.bottom - 1f
    }

    @Test
    @Config(sdk = [34], qualifiers = "w448dp-h998dp-xxhdpi")
    fun sideBySideAtNormalSizeAndThePressOpensThePasswordPage() = show { pressed ->
        assertEquals(1, pressed)
        assertTrue("button should sit beside the text", !buttonBelowText())
    }

    @Test
    @Config(sdk = [34], qualifiers = "w448dp-h998dp-xxhdpi")
    fun stackedAtLargeFontScale() {
        RuntimeEnvironment.setFontScale(1.5f)
        show { assertTrue("button should sit under the text at font scale 1.5", buttonBelowText()) }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
    fun stackedOnACompactPhone() = show {
        assertTrue("button should sit under the text at 320 dp", buttonBelowText())
    }
}
