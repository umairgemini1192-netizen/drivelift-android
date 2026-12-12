package com.drivelift.app.feature.savelink

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import com.drivelift.app.Graph
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.Tokens
import kotlinx.coroutines.delay
import java.net.URI

/**
 * Signs DriveLift in to Instagram, once, for posts from private accounts the user follows. The
 * user types the password on Instagram's own page in a web view; DriveLift never sees it. When
 * Instagram sets its session cookies, only those are kept (sealed, see [IgSessionStore]), the web
 * view's own copy is wiped, and the page closes.
 */
class IgSignInActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Graph.get(this).igSession
        setContent {
            DriveLiftTheme {
                IgSignInScreen(
                    signedIn = store.isSignedIn(),
                    onSessionFound = { cookies ->
                        store.save(cookies)
                        clearSignInWebCookies()
                        setResult(RESULT_OK)
                        finish()
                    },
                    onCancel = { finish() },
                )
            }
        }
    }
}

/** Whether a page address belongs to Instagram, the only place the sign-in web view may go. */
fun isInstagramAddress(url: String?): Boolean {
    val uri = runCatching { URI(url.orEmpty()) }.getOrNull() ?: return false
    if (uri.scheme?.lowercase() != "https") return false
    val host = uri.host?.lowercase() ?: return false
    return host == "instagram.com" || host.endsWith(".instagram.com")
}

/** Wipes every cookie and page store of the sign-in web view; the sealed sessions are kept apart. */
fun clearSignInWebCookies() {
    val manager = CookieManager.getInstance()
    manager.removeAllCookies(null)
    manager.flush()
    runCatching { android.webkit.WebStorage.getInstance().deleteAllData() }
}

internal const val IG_SIGN_IN_EXPLANATION =
    "Public posts save without a sign-in. To save posts from private accounts you follow, sign in to " +
        "Instagram once on Instagram's own page. DriveLift never sees your password. It keeps only your " +
        "Instagram session, sealed on this phone, and sends it only to Instagram."

@Composable
fun IgSignInScreen(
    signedIn: Boolean,
    onSessionFound: (IgCookies) -> Unit,
    onCancel: () -> Unit,
) {
    var webOpen by remember { mutableStateOf(false) }
    if (!webOpen) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().padding(Tokens.Edge).testTag("ig-sign-in-screen"),
            verticalArrangement = Arrangement.spacedBy(Tokens.Medium),
        ) {
            GlassPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Tokens.Gutter), verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                    Text("Sign in to Instagram", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                    Text(IG_SIGN_IN_EXPLANATION, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (signedIn) {
                        Text(
                            "You are already signed in to Instagram.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = { webOpen = true },
                        modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("ig-sign-in-open"),
                    ) { Text("Open Instagram sign-in") }
                    OutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("ig-sign-in-cancel"),
                    ) { Text("Not now") }
                }
            }
        }
    } else {
        IgSignInWebView(onSessionFound = onSessionFound, onClose = onCancel)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun IgSignInWebView(onSessionFound: (IgCookies) -> Unit, onClose: () -> Unit) {
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var attempt by remember { mutableStateOf(0) }
    var painted by remember { mutableStateOf(false) }
    LaunchedEffect(attempt) {
        delay(X_BLANK_PAGE_TIMEOUT_MS)
        if (!painted) {
            failed = true
            loading = false
        }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).statusBarsPadding().testTag("ig-sign-in-bar")) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Tokens.Gutter),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Medium),
            ) {
                OutlinedButton(
                    onClick = onClose,
                    modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("ig-sign-in-close"),
                ) { Text("Close") }
                Text("Sign in to Instagram", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (failed) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Tokens.Gutter, vertical = Tokens.Small).testTag("ig-sign-in-failed"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Medium),
                ) {
                    Text(
                        "The Instagram sign-in page did not load. Check your connection and try again.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            failed = false
                            loading = true
                            painted = false
                            attempt++
                            web?.loadUrl(IG_LOGIN_URL)
                        },
                        modifier = Modifier.heightIn(min = Tokens.TouchTarget),
                    ) { Text("Retry") }
                }
            }
        }
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().testTag("ig-sign-in-web"),
            factory = { context: Context ->
                val day = Configuration(context.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
                }
                val dayContext = ContextThemeWrapper(context, 0).apply { applyOverrideConfiguration(day) }
                WebView(dayContext).apply {
                    web = this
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
                        IgSessionStore.fromCookieHeader(CookieManager.getInstance().getCookie("https://www.instagram.com"))?.let {
                            found = true
                            onSessionFound(it)
                        }
                    }
                    val poll = object : Runnable {
                        override fun run() {
                            checkCookies()
                            if (!found) postDelayed(this, 1000)
                        }
                    }
                    postDelayed(poll, 1000)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                            !isInstagramAddress(request.url.toString())

                        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                            loading = true
                        }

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
                    loadUrl(IG_LOGIN_URL)
                }
            },
        )
    }
}

private const val IG_LOGIN_URL = "https://www.instagram.com/accounts/login/"

/** The Instagram panel in Settings, under the X one: reads the saved sign-in and signs in or out. */
@Composable
fun IgAccountSection() {
    val context = LocalContext.current
    val store = remember(context) { Graph.get(context).igSession }
    var signedIn by remember { mutableStateOf(store.isSignedIn()) }
    val signIn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        signedIn = store.isSignedIn()
    }
    GlassPanel(Modifier.fillMaxWidth()) {
        IgAccountRow(
            signedIn = signedIn,
            onSignIn = { signIn.launch(Intent(context, IgSignInActivity::class.java)) },
            onSignOut = {
                store.signOut()
                clearSignInWebCookies()
                signedIn = false
            },
        )
    }
}

@Composable
fun IgAccountRow(signedIn: Boolean, onSignIn: () -> Unit, onSignOut: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Tokens.Gutter, vertical = Tokens.Medium).testTag("settings-ig-row"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        Text("Instagram account", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        Text(
            if (signedIn) {
                "Signed in to Instagram. Posts from private accounts you follow can be saved. Your session is kept sealed on this phone."
            } else {
                "Not signed in. Public posts, reels and videos save without a sign-in. Private accounts need one."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (signedIn) {
            OutlinedButton(
                onClick = onSignOut,
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("settings-ig-sign-out"),
            ) { Text("Sign out of Instagram") }
        } else {
            Button(
                onClick = onSignIn,
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("settings-ig-sign-in"),
            ) { Text("Sign in to Instagram") }
        }
    }
}
