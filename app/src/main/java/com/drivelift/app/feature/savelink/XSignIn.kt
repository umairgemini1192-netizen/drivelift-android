package com.drivelift.app.feature.savelink

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.content.res.Configuration
import android.net.http.SslError
import android.view.ContextThemeWrapper
import android.webkit.SslErrorHandler
import android.webkit.WebResourceResponse
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.drivelift.app.Graph
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.Tokens
import kotlinx.coroutines.delay
import java.net.URI

/**
 * Signs DriveLift in to X. The user types the password on X's own page inside a web view; DriveLift
 * never sees it. When X sets its session cookies, only those two are kept (sealed, see
 * [XSessionStore]) and the page closes.
 */
class XSignInActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Graph.get(this).xSession
        setContent {
            DriveLiftTheme {
                XSignInScreen(
                    signedIn = store.isSignedIn(),
                    onSessionFound = { cookies ->
                        store.save(cookies)
                        // The sealed copy is the only one kept: the web view's own copy is wiped.
                        clearXWebCookies()
                        setResult(RESULT_OK)
                        finish()
                    },
                    onCancel = { finish() },
                )
            }
        }
    }
}

/** Whether a page address belongs to X, the only place the sign-in web view may go. */
fun isXAddress(url: String?): Boolean {
    val uri = runCatching { URI(url.orEmpty()) }.getOrNull() ?: return false
    if (uri.scheme?.lowercase() != "https") return false
    val host = uri.host?.lowercase() ?: return false
    return host == "x.com" || host.endsWith(".x.com") || host == "twitter.com" || host.endsWith(".twitter.com")
}

/**
 * The browser identity the sign-in page presents. Android's default web view string contains `; wv` and
 * `Version/x.x`, which X treats as an embedded browser and answers with a blank or broken login. This is
 * the same string with those two markers removed (and the device build id dropped), so it reads as plain
 * mobile Chrome. It holds nothing about the user: no account, cookie or app name.
 */
object XWebUserAgent {
    private const val FALLBACK =
        "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Mobile Safari/537.36"

    fun build(webViewDefault: String?): String {
        val base = webViewDefault.orEmpty()
        if (!base.contains("Chrome/") || !base.startsWith("Mozilla/5.0")) return FALLBACK
        return base
            .replace(Regex(";\\s*wv\\b"), "")
            .replace(Regex("\\s*Build/[^;)]*"), "")
            .replace(Regex("\\s*Version/\\d+(\\.\\d+)*"), "")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
    }
}

/** How long the page may stay unpainted before the sign-in shows its failure bar with Retry. */
internal const val X_BLANK_PAGE_TIMEOUT_MS = 12_000L

/** Removes X's cookies from the web view, so a signed-out phone keeps no X session anywhere. */
fun clearXWebCookies() {
    val manager = CookieManager.getInstance()
    for (domain in listOf("x.com", "twitter.com")) {
        for (name in listOf(XSessionStore.AUTH_COOKIE, XSessionStore.CSRF_COOKIE)) {
            manager.setCookie("https://$domain", "$name=; Max-Age=0; Path=/; Domain=.$domain")
        }
    }
    // The web view is used only for the X sign-in, so nothing else lives in it: wipe the rest of X's
    // cookies and page storage too, not just the two session cookies.
    manager.removeAllCookies(null)
    manager.flush()
    runCatching { android.webkit.WebStorage.getInstance().deleteAllData() }
}

@Composable
fun XSignInScreen(
    signedIn: Boolean,
    onSessionFound: (XCookies) -> Unit,
    onCancel: () -> Unit,
) {
    var webOpen by remember { mutableStateOf(false) }
    if (!webOpen) {
        Column(
            Modifier.fillMaxSize().padding(Tokens.Edge).testTag("x-sign-in-screen"),
            verticalArrangement = Arrangement.spacedBy(Tokens.Medium),
        ) {
            GlassPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Tokens.Gutter), verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                    Text("Sign in to X", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        "Some X posts only show to signed-in users. To read them, sign in to X on X's own page. " +
                            "DriveLift never sees your password. It keeps only your X session, sealed on this phone, " +
                            "and sends it only to X.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (signedIn) {
                        Text(
                            "You are already signed in to X.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = { webOpen = true },
                        modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("x-sign-in-open"),
                    ) { Text("Open X sign-in") }
                    OutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("x-sign-in-cancel"),
                    ) { Text("Not now") }
                }
            }
        }
    } else {
        XSignInWebView(onSessionFound = onSessionFound, onClose = onCancel)
    }
}

/** The colours of the sign-in bar: an opaque surface with the matching on-surface title. */
internal object XSignInBarStyle {
    @Composable
    fun background() = MaterialTheme.colorScheme.surface

    @Composable
    fun title() = MaterialTheme.colorScheme.onSurface
}

/** The bar over the sign-in page: a Close button that always shows, a loading line, and a failure message with Retry. */
@Composable
fun XSignInBar(
    loading: Boolean,
    failed: Boolean,
    onClose: () -> Unit,
    onRetry: () -> Unit,
) {
    Column(
        // An opaque surface of its own (not the glass behind it), so the title always reads and the bar
        // never lets the black page show through.
        Modifier.fillMaxWidth().background(XSignInBarStyle.background()).statusBarsPadding().testTag("x-sign-in-bar"),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Tokens.Gutter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Medium),
        ) {
            OutlinedButton(
                onClick = onClose,
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("x-sign-in-close"),
            ) { Text("Close") }
            Text("Sign in to X", style = MaterialTheme.typography.titleMedium, color = XSignInBarStyle.title())
        }
        if (loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth().testTag("x-sign-in-loading"))
        }
        if (failed) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Tokens.Gutter, vertical = Tokens.Small).testTag("x-sign-in-failed"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Medium),
            ) {
                Text(
                    "The X sign-in page did not load. Check your connection and try again.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = onRetry,
                    modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("x-sign-in-retry"),
                ) { Text("Retry") }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun XSignInWebView(onSessionFound: (XCookies) -> Unit, onClose: () -> Unit) {
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var attempt by remember { mutableStateOf(0) }
    var painted by remember { mutableStateOf(false) }
    // A page that never paints (a black screen) is reported as a failure instead of staying blank.
    LaunchedEffect(attempt) {
        delay(X_BLANK_PAGE_TIMEOUT_MS)
        if (!painted) {
            failed = true
            loading = false
        }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        XSignInBar(
            loading = loading,
            failed = failed,
            onClose = onClose,
            onRetry = {
                failed = false
                loading = true
                painted = false
                attempt++
                web?.loadUrl(LOGIN_URL)
            },
        )
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().testTag("x-sign-in-web"),
            factory = { context: Context ->
                // X follows the phone's night mode through the page's own dark style (prefers-color-scheme),
                // which painted the page black. The web view gets a daytime configuration of its own.
                val day = Configuration(context.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
                }
                val dayContext = ContextThemeWrapper(context, 0).apply { applyOverrideConfiguration(day) }
                WebView(dayContext).apply {
                    web = this
                    // The page is drawn on white and never darkened by Android: forced dark mode
                    // turned the fields and buttons of X's page black on black.
                    setBackgroundColor(android.graphics.Color.WHITE)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.userAgentString = XWebUserAgent.build(settings.userAgentString)
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setSupportMultipleWindows(false)
                    if (Build.VERSION.SDK_INT >= 33) {
                        settings.isAlgorithmicDarkeningAllowed = false
                    } else if (Build.VERSION.SDK_INT >= 29) {
                        @Suppress("DEPRECATION")
                        settings.forceDark = android.webkit.WebSettings.FORCE_DARK_OFF
                    }
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    var found = false
                    // Only the session cookies are read; the page itself is never inspected.
                    fun checkCookies() {
                        if (found) return
                        val header = CookieManager.getInstance().getCookie("https://x.com")
                        XSessionStore.fromCookieHeader(header)?.let {
                            found = true
                            onSessionFound(it)
                        }
                    }
                    // The sign-in is a single-page app: after the password step it changes pages without
                    // a full page load, so onPageFinished alone can miss the moment the cookies exist.
                    // Also look when the page address changes and every second while the page is open.
                    val poll = object : Runnable {
                        override fun run() {
                            checkCookies()
                            if (!found) postDelayed(this, 1000)
                        }
                    }
                    postDelayed(poll, 1000)
                    webViewClient = object : WebViewClient() {
                        // The flow moves between x.com and twitter.com (and their sub-addresses) while signing in.
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                            !isXAddress(request.url.toString())

                        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                            loading = true
                        }

                        // Something is on screen: the blank-page timer no longer applies.
                        override fun onPageCommitVisible(view: WebView, url: String?) {
                            painted = true
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            loading = false
                            checkCookies()
                        }

                        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = checkCookies()

                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                            if (request.isForMainFrame) {
                                failed = true
                                loading = false
                            }
                        }

                        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                            if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                                failed = true
                                loading = false
                            }
                        }

                        // A certificate problem is never clicked through: the page is refused.
                        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                            handler.cancel()
                            failed = true
                            loading = false
                        }
                    }
                    loadUrl(LOGIN_URL)
                }
            },
        )
    }
}

private const val LOGIN_URL = "https://x.com/i/flow/login"

/** The X panel in Settings: reads the saved sign-in and signs in or out from there. */
@Composable
fun XAccountSection() {
    val context = LocalContext.current
    val store = remember(context) { Graph.get(context).xSession }
    var signedIn by remember { mutableStateOf(store.isSignedIn()) }
    val signIn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        signedIn = store.isSignedIn()
    }
    GlassPanel(Modifier.fillMaxWidth()) {
        XAccountRow(
            signedIn = signedIn,
            onSignIn = { signIn.launch(Intent(context, XSignInActivity::class.java)) },
            onSignOut = {
                store.signOut()
                clearXWebCookies()
                signedIn = false
            },
        )
    }
}

/** The X row in Settings: says whether DriveLift is signed in, and signs in or out. */
@Composable
fun XAccountRow(
    signedIn: Boolean,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Tokens.Gutter, vertical = Tokens.Medium).testTag("settings-x-row"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        Text("X account", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        Text(
            if (signedIn) {
                "Signed in to X. Posts that need a sign-in can be saved. Your session is kept sealed on this phone."
            } else {
                "Not signed in. Posts that only show to signed-in users cannot be saved until you sign in."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (signedIn) {
            OutlinedButton(
                onClick = onSignOut,
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("settings-x-sign-out"),
            ) { Text("Sign out of X") }
        } else {
            Button(
                onClick = onSignIn,
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("settings-x-sign-in"),
            ) { Text("Sign in to X") }
        }
    }
}
