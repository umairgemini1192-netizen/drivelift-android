package com.drivelift.app.feature.savelink

import android.app.Activity
import android.content.Intent
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.drivelift.app.ui.DriveLiftTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Phone test of preview.69 (13 December 2026, Pixel 8 Pro, 448dp): the Instagram and Facebook
 * sign-in screens stayed white with no progress bar and no failure bar. The web view here draws
 * nothing, as on that phone, so the screen must show the failure bar with Retry on its own timer,
 * and each Retry must try another way and finally offer saving public posts instead.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w448dp-h998dp-xxhdpi")
class SignInBlankScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun aBlankXSignInShowsTheFailureBarThenRetriesAnotherWay() = blankSignInShowsTheBar(X_SIGN_IN_SITE)

    @Test
    fun aBlankFacebookSignInShowsTheFailureBarThenRetriesAnotherWay() = blankSignInShowsTheBar(FB_SIGN_IN_SITE)

    @Test
    fun aBlankInstagramSignInShowsTheFailureBarThenRetriesAnotherWay() = blankSignInShowsTheBar(IG_SIGN_IN_SITE)

    private fun blankSignInShowsTheBar(site: SignInSite) {
        run {
            val tag = site.tag
            compose.mainClock.autoAdvance = false
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                var host: ComponentActivity? = null
                scenario.onActivity {
                    host = it
                    it.setContent {
                        DriveLiftTheme {
                            SignInWebView<String>(site, readSession = { null }, onSessionFound = {}, onClose = {})
                        }
                    }
                }
                pump()
                // The status line shows from the start, and nothing has failed yet.
                compose.onNodeWithTag("$tag-sign-in-status").assertExists()
                assertEquals(0, compose.onAllNodesWithTag("$tag-sign-in-failed").fetchSemanticsNodes().size)

                // Nothing ever shows on screen: the timer from screen open shows the bar and Retry.
                waitFor(SIGN_IN_SHOW_TIMEOUT_MS + 2_000)
                compose.onNodeWithTag("$tag-sign-in-failed").assertExists()
                compose.onNodeWithTag("$tag-sign-in-retry").assertExists()
                assertEquals(0, compose.onAllNodesWithTag("$tag-sign-in-progress").fetchSemanticsNodes().size)
                assertEquals(0, compose.onAllNodesWithTag("$tag-sign-in-alternative").fetchSemanticsNodes().size)

                // Retry opens the page the next way: on a plain screen of its own, outside the app's drawing.
                compose.onNodeWithTag("$tag-sign-in-retry").performClick()
                pump()
                assertEquals(0, compose.onAllNodesWithTag("$tag-sign-in-failed").fetchSemanticsNodes().size)
                compose.onNodeWithTag("$tag-sign-in-own-page").assertExists()
                val started = shadowOf(host!!).peekNextStartedActivityForResult()
                assertEquals(SignInPlainActivity::class.java.name, started.intent.component?.className)
                assertEquals(tag, started.intent.getStringExtra(SignInPlainActivity.EXTRA_SITE))
                assertEquals(1, started.intent.getIntExtra(SignInPlainActivity.EXTRA_ATTEMPT, -1))

                // That screen closes with no session: its last status line shows here with Retry.
                val status = "nothing showed for 15 s · $tag own page test line"
                scenario.onActivity {
                    shadowOf(it).receiveResult(
                        started.intent,
                        Activity.RESULT_CANCELED,
                        Intent().putExtra(SignInPlainActivity.EXTRA_STATUS, status).putExtra(SignInPlainActivity.EXTRA_BLANK, true),
                    )
                }
                pump()
                compose.onNodeWithTag("$tag-sign-in-failed").assertExists()
                compose.onNodeWithTag("$tag-sign-in-alternative").assertExists()
                compose.onNodeWithTag("$tag-sign-in-status").assertTextEquals(status)

                // The next Retry is back in the app, drawn in software.
                compose.onNodeWithTag("$tag-sign-in-retry").performClick()
                pump()
                compose.onNodeWithTag("$tag-sign-in-web").assertExists()
            }
        }
    }

    @Test
    fun aPictureOfOneColourIsBlankAndASignInFormIsNot() {
        val w = 96
        val h = 200
        val white = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        assertTrue(signInScreenLooksBlank(white))
        // White text on a white page (a dark-mode page on a light background) is still blank.
        val faint = white.copyOf().also { for (i in 0 until 40) it[i * 7] = 0xFFFDFDFD.toInt() }
        assertTrue(signInScreenLooksBlank(faint))
        // A small spinner alone is still blank.
        val spinner = white.copyOf().also { for (i in 0 until 8) it[w * 100 + 44 + i] = 0xFF888888.toInt() }
        assertTrue(signInScreenLooksBlank(spinner))
        // A form: a logo, two text boxes with grey borders, a blue button and dark text.
        val form = white.copyOf()
        fun box(x0: Int, y0: Int, x1: Int, y1: Int, color: Int, fill: Boolean) {
            for (y in y0..y1) for (x in x0..x1) {
                if (fill || y == y0 || y == y1 || x == x0 || x == x1) form[y * w + x] = color
            }
        }
        box(30, 20, 66, 34, 0xFF262626.toInt(), fill = true)
        box(10, 60, 86, 72, 0xFFDBDBDB.toInt(), fill = false)
        box(10, 80, 86, 92, 0xFFDBDBDB.toInt(), fill = false)
        box(10, 100, 86, 110, 0xFF0095F6.toInt(), fill = true)
        assertFalse(signInScreenLooksBlank(form))
        assertTrue(signInScreenLooksBlank(IntArray(0)))
        // A black page with nothing on it is blank too.
        assertTrue(signInScreenLooksBlank(IntArray(w * h) { 0xFF000000.toInt() }))
    }

    @Test
    fun theTimerFiresOnlyWhenNothingShowedInTime() {
        assertFalse(signInWatchdogFires(SIGN_IN_SHOW_TIMEOUT_MS - 1, seenOnScreen = false, failed = false))
        assertTrue(signInWatchdogFires(SIGN_IN_SHOW_TIMEOUT_MS, seenOnScreen = false, failed = false))
        assertFalse(signInWatchdogFires(SIGN_IN_SHOW_TIMEOUT_MS * 3, seenOnScreen = true, failed = false))
        assertFalse(signInWatchdogFires(SIGN_IN_SHOW_TIMEOUT_MS * 3, seenOnScreen = false, failed = true))
        // A page that showed and then went blank (Instagram's "Log in" link) fires after the same wait.
        assertFalse(signInWatchdogFires(SIGN_IN_SHOW_TIMEOUT_MS - 1_000, seenOnScreen = false, failed = false))
    }

    @Test
    fun eachRetryUsesAnotherWayAndTheStatusLineSaysWhich() {
        // preview.71: software and standard drawing in the app were both white. Standard comes first,
        // with the page helpers; then the page's own plain screen; then software; Chrome's identity last.
        assertEquals(SignInRenderMode.STANDARD_WEBVIEW, signInRenderMode(0))
        assertEquals(SignInRenderMode.OWN_PAGE, signInRenderMode(1))
        assertEquals(SignInRenderMode.SOFTWARE_WEBVIEW, signInRenderMode(2))
        assertEquals(SignInRenderMode.SOFTWARE_CHROME, signInRenderMode(3))
        assertEquals(SignInRenderMode.STANDARD_WEBVIEW, signInRenderMode(4))
        assertTrue(!signInRenderMode(0).software && signInRenderMode(0).webViewIdentity && !signInRenderMode(0).ownPage)
        assertTrue(signInRenderMode(1).ownPage && !signInRenderMode(1).software)
        assertFalse(signInRenderMode(3).webViewIdentity)
        assertEquals(
            "page finished · m.facebook.com · view 1344x2301 · 2 fields (0 shown), 151 letters · screen blank · " +
                "mode software, web view identity · WebView 159.0.8154.58 · 3 script errors, last: Uncaught TypeError",
            signInStatusLine(
                "page finished", signInHost("https://m.facebook.com/login/?next=secret"), 1344, 2301,
                SignInProbe(2, 151, shownFields = 0), SignInScreenState.BLANK, SignInRenderMode.SOFTWARE_WEBVIEW,
                "159.0.8154.58", scriptErrors = 3, lastScriptError = "Uncaught TypeError",
            ),
        )
        assertEquals(
            "opening · view 0x0 · page not read · screen not checked yet · mode software, Chrome identity",
            signInStatusLine("opening", null, 0, 0, null, SignInScreenState.NOT_CHECKED, SignInRenderMode.SOFTWARE_CHROME, null),
        )
        assertEquals(
            "page finished · www.instagram.com · view 1344x2517 · 0 fields, 625 letters · page thinks it is hidden · page visible · mode standard, web view identity",
            signInStatusLine(
                "page finished", "www.instagram.com", 1344, 2517, SignInProbe(0, 625, pageHidden = true),
                SignInScreenState.VISIBLE, SignInRenderMode.STANDARD_WEBVIEW, null,
            ),
        )
        assertEquals(
            "the web view's drawing process stopped; the screen stayed blank",
            signInDiagnostic("Facebook", null, null, blank = false, screenBlank = true, rendererGone = true),
        )
    }

    @Test
    fun theStatusLineSaysWhatCoversTheFieldWhatWasDrawnAndTheWholeFirstError() {
        val error = signInScriptError(
            "Uncaught TypeError: Cannot read properties of undefined (reading 'get')",
            "https://static.xx.fbcdn.net/rsrc.php/v4/y1/r/abc.js?_nc_x=secret", 12,
        )
        assertEquals("Uncaught TypeError: Cannot read properties of undefined (reading 'get') (static.xx.fbcdn.net:12)", error)
        assertEquals(
            "page finished · m.facebook.com · view 1344x2421 · 2 fields (2 shown), 151 letters · page 412x742 · " +
                "first field covered by div#splash · screen blank (our grey: the page drew nothing) · " +
                "web view drew blank (white: the page drew white) · mode standard, web view identity · WebView 159.0.8154.58 · " +
                "2 script errors, first: $error; last: Uncaught ReferenceError: x",
            signInStatusLine(
                "page finished", "m.facebook.com", 1344, 2421,
                SignInProbe(2, 151, 2, false, 412, 742, "under-div#splash"), SignInScreenState.BLANK,
                SignInRenderMode.STANDARD_WEBVIEW, "159.0.8154.58", scriptErrors = 2,
                lastScriptError = "Uncaught ReferenceError: x", firstScriptError = error,
                screenColour = signInColourName(SIGN_IN_BACKGROUND), webViewDrew = SignInScreenState.BLANK,
                webViewColour = signInColourName(0xFFFFFFFF.toInt()),
            ),
        )
        assertEquals("first field on top", signInFieldTopLabel("self"))
        assertEquals("first field off screen", signInFieldTopLabel("off"))
        assertEquals(null, signInFieldTopLabel("none"))
        assertEquals("black", signInColourName(0xFF000000.toInt()))
        assertEquals("#1877F2", signInColourName(0xFF1877F2.toInt()))
        assertEquals(0xFF1877F2.toInt(), signInMainColour(IntArray(10) { if (it < 7) 0xFF1877F2.toInt() else -1 }))
    }

    private fun waitFor(ms: Long) {
        var left = ms
        while (left > 0) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.mainClock.advanceTimeBy(500)
            left -= 500
        }
        pump()
    }

    private fun pump() = repeat(6) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }
}
