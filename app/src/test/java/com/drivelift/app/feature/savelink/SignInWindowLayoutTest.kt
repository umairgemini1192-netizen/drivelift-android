package com.drivelift.app.feature.savelink

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.Graph
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w448dp-h998dp-xxhdpi")
class SignInWindowLayoutTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @After
    fun resetFontScale() {
        RuntimeEnvironment.setFontScale(1f)
    }

    private fun pump(times: Int = 8) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
        Thread.sleep(10)
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findWebView(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun <A : ComponentActivity> checkWebViewLayoutParams(activityClass: Class<A>, tag: String) {
        ActivityScenario.launch(activityClass).use { scenario ->
            pump()
            compose.onNodeWithTag("$tag-sign-in-open").performClick()
            pump()
            val barBottom = compose.onNodeWithTag("$tag-sign-in-bar").fetchSemanticsNode().boundsInRoot.bottom
            scenario.onActivity { activity ->
                val web = findWebView(activity.window.decorView)
                assertNotNull("$tag WebView should be present", web)
                assertEquals(
                    "$tag WebView layoutParams.height must be MATCH_PARENT (never WRAP_CONTENT)",
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    web!!.layoutParams.height,
                )
                val decorHeight = activity.window.decorView.height
                assertTrue("$tag WebView measuredHeight should be > 0", web.measuredHeight > 0)
                val expectedRoom = decorHeight - barBottom.toInt()
                assertTrue(
                    "$tag WebView height ${web.measuredHeight} should fill room under header ~$expectedRoom",
                    kotlin.math.abs(web.measuredHeight - expectedRoom) <= 4,
                )
            }
        }
    }

    @Test
    fun xWebViewUsesMatchParentHeight() = checkWebViewLayoutParams(XSignInActivity::class.java, "x")

    @Test
    fun igWebViewUsesMatchParentHeight() = checkWebViewLayoutParams(IgSignInActivity::class.java, "ig")

    @Test
    fun fbWebViewUsesMatchParentHeight() = checkWebViewLayoutParams(FbSignInActivity::class.java, "fb")

    @Test
    fun plainScreenFillsRoomUnderHeaderForAllThreeSites() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        for (site in listOf(X_SIGN_IN_SITE, IG_SIGN_IN_SITE, FB_SIGN_IN_SITE)) {
            val intent = signInPlainIntent(context, site, 0)
            Robolectric.buildActivity(SignInPlainActivity::class.java, intent).setup().use { controller ->
                val activity = controller.get()
                shadowOf(Looper.getMainLooper()).idle()
                val web = findWebView(activity.window.decorView)
                assertNotNull("${site.tag} plain WebView missing", web)
                val root = web!!.parent as ViewGroup
                val widthPx = activity.resources.displayMetrics.widthPixels
                val heightPx = activity.resources.displayMetrics.heightPixels
                root.requestLayout()
                root.measure(
                    View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
                )
                root.layout(0, 0, widthPx, heightPx)
                val rootHeight = root.measuredHeight
                val usedAbove = (0 until root.childCount - 1)
                    .map { root.getChildAt(it) }
                    .filter { it.visibility != View.GONE }
                    .sumOf { it.measuredHeight }
                assertTrue(
                    "${site.tag} plain WebView measuredHeight should be > 0 (measured=${web.measuredHeight}, root=$rootHeight, usedAbove=$usedAbove)",
                    web.measuredHeight > 0,
                )
                assertEquals(
                    "${site.tag} plain WebView should fill the room under its header",
                    rootHeight - usedAbove - root.paddingBottom,
                    web.measuredHeight,
                )
            }
        }
    }

    private fun dispatchInsetsToContent(activity: Activity, insets: WindowInsetsCompat) {
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        ViewCompat.dispatchApplyWindowInsets(content, insets)
        for (i in 0 until content.childCount) {
            ViewCompat.dispatchApplyWindowInsets(content.getChildAt(i), insets)
        }
    }

    @Test
    fun xCardRespectsStatusBarInsetInAllVariantsAndLandscapeLargeText() {
        val statusBarPx = 120
        val variants = listOf(
            Triple("w360dp-h780dp-xhdpi", 1f, false),
            Triple("w360dp-h780dp-xhdpi", 1.5f, false),
            Triple("w320dp-h640dp-xhdpi", 1f, false),
            Triple("w780dp-h360dp-xhdpi", 1.5f, true),
        )
        for ((qualifiers, fontScale, landscape) in variants) {
            RuntimeEnvironment.setQualifiers(qualifiers)
            RuntimeEnvironment.setFontScale(fontScale)
            ActivityScenario.launch(XSignInActivity::class.java).use { scenario ->
                pump()
                scenario.onActivity { activity ->
                    val insets = WindowInsetsCompat.Builder()
                        .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusBarPx, 0, 0))
                        .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(0, statusBarPx, 0, 0))
                        .build()
                    dispatchInsetsToContent(activity, insets)
                }
                pump()
                val titleTop = compose.onNodeWithText("Sign in to X").fetchSemanticsNode().boundsInRoot.top
                assertTrue(
                    "Title top ($titleTop) should sit below status bar inset ($statusBarPx) for $qualifiers scale=$fontScale",
                    titleTop >= statusBarPx - 2f,
                )
                if (landscape) {
                    compose.onNodeWithTag("x-sign-in-open").performScrollTo().assertIsDisplayed()
                    compose.onNodeWithTag("x-sign-in-cancel").performScrollTo().assertIsDisplayed()
                } else {
                    compose.onNodeWithTag("x-sign-in-open").assertIsDisplayed()
                    compose.onNodeWithTag("x-sign-in-cancel").assertIsDisplayed()
                }
            }
        }
    }

    @Test
    fun keyboardInsetLiftsWebViewOnSharedAndPlainScreens() {
        val imePx = 600
        ActivityScenario.launch(XSignInActivity::class.java).use { scenario ->
            pump()
            compose.onNodeWithTag("x-sign-in-open").performClick()
            pump()
            var decorHeight = 0
            scenario.onActivity { activity ->
                decorHeight = activity.window.decorView.height
                val insets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imePx))
                    .build()
                dispatchInsetsToContent(activity, insets)
            }
            pump()
            val webBounds = compose.onNodeWithTag("x-sign-in-web").fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Shared web view bottom (${webBounds.bottom}) should end above keyboard (${decorHeight - imePx})",
                webBounds.bottom <= decorHeight - imePx + 2f,
            )
        }

        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        Robolectric.buildActivity(SignInPlainActivity::class.java, signInPlainIntent(context, X_SIGN_IN_SITE, 0)).setup().use { controller ->
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()
            val web = findWebView(activity.window.decorView)!!
            val root = web.parent as ViewGroup
            val widthPx = activity.resources.displayMetrics.widthPixels
            val heightPx = activity.resources.displayMetrics.heightPixels
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imePx))
                .build()
            ViewCompat.dispatchApplyWindowInsets(root, insets)
            root.requestLayout()
            root.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
            )
            root.layout(0, 0, widthPx, heightPx)
            val usedAbove = (0 until root.childCount - 1)
                .map { root.getChildAt(it) }
                .filter { it.visibility != View.GONE }
                .sumOf { it.measuredHeight }
            assertEquals("Plain root should apply keyboard bottom padding", imePx, root.paddingBottom)
            assertTrue(
                "Plain web view should have positive measuredHeight (measured=${web.measuredHeight}, usedAbove=$usedAbove, rootH=$heightPx)",
                web.measuredHeight > 0,
            )
            assertTrue(
                "Plain web view bottom (${usedAbove + web.measuredHeight}) should end above keyboard (${heightPx - imePx})",
                usedAbove + web.measuredHeight <= heightPx - imePx + 2,
            )
        }
    }

    @Test
    fun rotationKeepsSameWebViewAndDoesNotReload() {
        ActivityScenario.launch(XSignInActivity::class.java).use { scenario ->
            pump()
            compose.onNodeWithTag("x-sign-in-open").performClick()
            pump()
            var before: WebView? = null
            var urlBefore: String? = null
            scenario.onActivity { activity ->
                before = findWebView(activity.window.decorView)
                assertNotNull(before)
                urlBefore = shadowOf(before!!).lastLoadedUrl
                val rotated = Configuration(activity.resources.configuration).apply {
                    orientation = Configuration.ORIENTATION_LANDSCAPE
                }
                activity.onConfigurationChanged(rotated)
            }
            pump()
            scenario.onActivity { activity ->
                val after = findWebView(activity.window.decorView)
                assertSame("Same WebView instance should survive rotation", before, after)
                assertEquals(urlBefore, shadowOf(after!!).lastLoadedUrl)
            }
        }
    }

    @Test
    fun backGoesBackWhenHistoryExistsAndClosesOtherwiseAndCloseAlwaysCloses() {
        ActivityScenario.launch(XSignInActivity::class.java).use { scenario ->
            pump()
            compose.onNodeWithTag("x-sign-in-open").performClick()
            pump()
            scenario.onActivity { activity ->
                val web = findWebView(activity.window.decorView)!!
                shadowOf(web).pushEntryToHistory("https://x.com/i/flow/login")
                shadowOf(web).pushEntryToHistory("https://x.com/i/flow/login?step=2")
                assertTrue(web.canGoBack())
                activity.onBackPressedDispatcher.onBackPressed()
                assertFalse("Back with history should not finish activity", activity.isFinishing)
                assertEquals("https://x.com/i/flow/login", shadowOf(web).lastLoadedUrl)
            }
            pump()
            scenario.onActivity { activity ->
                val web = findWebView(activity.window.decorView)!!
                assertFalse(web.canGoBack())
                activity.onBackPressedDispatcher.onBackPressed()
                assertTrue("Back without history should finish activity", activity.isFinishing)
            }
        }

        ActivityScenario.launch(XSignInActivity::class.java).use { scenario ->
            pump()
            compose.onNodeWithTag("x-sign-in-open").performClick()
            pump()
            scenario.onActivity { activity ->
                val web = findWebView(activity.window.decorView)!!
                shadowOf(web).pushEntryToHistory("https://x.com/i/flow/login")
                shadowOf(web).pushEntryToHistory("https://x.com/i/flow/login?step=2")
            }
            compose.onNodeWithTag("x-sign-in-close").performClick()
            pump()
            scenario.onActivity { activity ->
                assertTrue("Close button must always finish immediately", activity.isFinishing)
            }
        }
    }

    @Test
    fun xHoldsFramesToXAndUsesPhoneChromeUserAgent() {
        assertTrue(X_SIGN_IN_SITE.holdFrames)
        assertEquals(SignInNavigation.ALLOW, signInNavigation("https://x.com/i/flow/login", false, ::isXAddress, X_SIGN_IN_SITE.holdFrames))
        assertEquals(SignInNavigation.ALLOW, signInNavigation("https://api.twitter.com/1.1/test", false, ::isXAddress, X_SIGN_IN_SITE.holdFrames))
        assertEquals(SignInNavigation.BLOCK, signInNavigation("https://evil.example/", false, ::isXAddress, X_SIGN_IN_SITE.holdFrames))
        assertEquals(SignInNavigation.BLOCK, signInNavigation("about:blank", false, ::isXAddress, X_SIGN_IN_SITE.holdFrames))
        assertEquals(SignInNavigation.BLOCK, signInNavigation("intent://x.com/#Intent;scheme=https;end", false, ::isXAddress, X_SIGN_IN_SITE.holdFrames))

        assertFalse(IG_SIGN_IN_SITE.holdFrames)
        assertFalse(FB_SIGN_IN_SITE.holdFrames)
        assertEquals(SignInIdentity.CHROME_PHONE, X_SIGN_IN_SITE.identity(0))
        ActivityScenario.launch(XSignInActivity::class.java).use { scenario ->
            pump()
            compose.onNodeWithTag("x-sign-in-open").performClick()
            pump()
            scenario.onActivity { activity ->
                val web = findWebView(activity.window.decorView)!!
                val ua = web.settings.userAgentString.orEmpty()
                assertFalse("X user agent must not contain '; wv': $ua", ua.contains("; wv"))
            }
        }
    }

    /** Test-only stand-in for Keystore (Robolectric has no AndroidKeyStore provider). */
    private class ReversibleBox : SecretBox {
        override fun seal(plain: ByteArray): ByteArray = byteArrayOf(7) + plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
        override fun open(sealed: ByteArray): ByteArray? =
            if (sealed.isEmpty() || sealed[0] != 7.toByte()) null
            else sealed.copyOfRange(1, sealed.size).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
    }

    @Test
    fun xSuccessSavesCookiesWipesWebViewAndCloses() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = XSessionStore(context, ReversibleBox())
        store.signOut()
        CookieManager.getInstance().removeAllCookies(null)

        var found: XCookies? = null
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    com.drivelift.app.ui.DriveLiftTheme {
                        XSignInScreen(
                            signedIn = false,
                            onSessionFound = { cookies ->
                                found = cookies
                                store.save(cookies)
                                clearXWebCookies()
                                activity.setResult(Activity.RESULT_OK)
                                activity.finish()
                            },
                            onCancel = { activity.finish() },
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("x-sign-in-open").performClick()
            pump()
            CookieManager.getInstance().setCookie("https://x.com", "auth_token=synthetic_auth")
            CookieManager.getInstance().setCookie("https://x.com", "ct0=synthetic_csrf")
            shadowOf(Looper.getMainLooper()).idleFor(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
            pump(4)
            scenario.onActivity { activity ->
                assertTrue(activity.isFinishing)
                assertEquals(Activity.RESULT_OK, shadowOf(activity).resultCode)
            }
            assertEquals(XCookies("synthetic_auth", "synthetic_csrf"), found)
            assertTrue(store.isSignedIn())
            assertEquals("synthetic_auth", store.load()?.authToken)
            assertEquals("synthetic_csrf", store.load()?.ct0)
            val remaining = CookieManager.getInstance().getCookie("https://x.com").orEmpty()
            assertFalse("WebView cookies must be wiped after success", remaining.contains("synthetic_auth"))
        }
    }

    private fun frameRequest(url: String): WebResourceRequest = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(url)
        override fun isForMainFrame(): Boolean = false
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = false
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
    }

    @Test
    fun holdFramesIsEnforcedByBothRealScreens() {
        val otherFrame = frameRequest("https://other.example/frame")
        val xFrame = frameRequest("https://x.com/")

        // 1. In-app sign-in activities (SignInWebView)
        val activities = listOf(
            Triple(XSignInActivity::class.java, "x", true),
            Triple(IgSignInActivity::class.java, "ig", false),
            Triple(FbSignInActivity::class.java, "fb", false),
        )
        for ((cls, tag, shouldBlockOther) in activities) {
            ActivityScenario.launch(cls).use { scenario ->
                pump()
                compose.onNodeWithTag("$tag-sign-in-open").performClick()
                pump()
                scenario.onActivity { activity ->
                    val web = findWebView(activity.window.decorView)!!
                    val client = shadowOf(web).webViewClient
                    assertEquals(
                        "$tag SignInWebView other-site frame block mismatch",
                        shouldBlockOther,
                        client.shouldOverrideUrlLoading(web, otherFrame),
                    )
                    if (tag == "x") {
                        assertFalse(
                            "X SignInWebView must allow https://x.com/ in a frame",
                            client.shouldOverrideUrlLoading(web, xFrame),
                        )
                    }
                }
            }
        }

        // 2. Plain screen (SignInPlainActivity)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val sites = listOf(
            X_SIGN_IN_SITE to true,
            IG_SIGN_IN_SITE to false,
            FB_SIGN_IN_SITE to false,
        )
        for ((site, shouldBlockOther) in sites) {
            val intent = signInPlainIntent(context, site, 0)
            Robolectric.buildActivity(SignInPlainActivity::class.java, intent).setup().use { controller ->
                val activity = controller.get()
                shadowOf(Looper.getMainLooper()).idle()
                val web = findWebView(activity.window.decorView)!!
                val client = shadowOf(web).webViewClient
                assertEquals(
                    "${site.tag} SignInPlainActivity other-site frame block mismatch",
                    shouldBlockOther,
                    client.shouldOverrideUrlLoading(web, otherFrame),
                )
                if (site == X_SIGN_IN_SITE) {
                    assertFalse(
                        "X SignInPlainActivity must allow https://x.com/ in a frame",
                        client.shouldOverrideUrlLoading(web, xFrame),
                    )
                }
            }
        }
    }

    @Test
    fun xSuccessAfterPlainScreenRunsOnSessionFoundOnceWithBothCookies() {
        CookieManager.getInstance().removeAllCookies(null)
        val received = mutableListOf<XCookies>()
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            var host: ComponentActivity? = null
            scenario.onActivity { activity ->
                host = activity
                activity.setContent {
                    com.drivelift.app.ui.DriveLiftTheme {
                        SignInWebView(
                            X_SIGN_IN_SITE,
                            readSession = { XSessionStore.fromCookieHeader(it) },
                            onSessionFound = { received.add(it) },
                            onClose = {},
                        )
                    }
                }
            }
            pump()
            // Let the blank watchdog expire so Retry appears.
            var elapsed = 0L
            val step = 500L
            while (elapsed <= SIGN_IN_SHOW_TIMEOUT_MS + 2_000) {
                compose.mainClock.advanceTimeBy(step)
                shadowOf(Looper.getMainLooper()).idle()
                elapsed += step
            }
            compose.onNodeWithTag("x-sign-in-retry").assertIsDisplayed().performClick()
            pump()
            val started = shadowOf(host!!).peekNextStartedActivityForResult()
            assertEquals(SignInPlainActivity::class.java.name, started.intent.component?.className)
            assertEquals("x", started.intent.getStringExtra(SignInPlainActivity.EXTRA_SITE))

            CookieManager.getInstance().setCookie("https://x.com", "auth_token=synthetic_plain_auth")
            CookieManager.getInstance().setCookie("https://x.com", "ct0=synthetic_plain_csrf")
            scenario.onActivity { activity ->
                shadowOf(activity).receiveResult(started.intent, Activity.RESULT_OK, null)
            }
            pump()
            assertEquals(listOf(XCookies("synthetic_plain_auth", "synthetic_plain_csrf")), received)
            assertEquals(1, received.size)
            assertEquals(0, compose.onAllNodesWithTag("x-sign-in-failed").fetchSemanticsNodes().size)
        }
    }

    @Test
    fun xManifestActivitiesKeepConfigChanges() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val pm = context.packageManager
        val required = android.content.pm.ActivityInfo.CONFIG_ORIENTATION or
            android.content.pm.ActivityInfo.CONFIG_SCREEN_SIZE or
            android.content.pm.ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or
            android.content.pm.ActivityInfo.CONFIG_SCREEN_LAYOUT or
            android.content.pm.ActivityInfo.CONFIG_KEYBOARD or
            android.content.pm.ActivityInfo.CONFIG_KEYBOARD_HIDDEN or
            android.content.pm.ActivityInfo.CONFIG_UI_MODE
        for (cls in listOf(XSignInActivity::class.java, IgSignInActivity::class.java, FbSignInActivity::class.java, SignInPlainActivity::class.java)) {
            val info = pm.getActivityInfo(android.content.ComponentName(context, cls), 0)
            assertEquals(
                "${cls.simpleName} must declare required configChanges",
                required,
                info.configChanges and required,
            )
        }
    }
}
