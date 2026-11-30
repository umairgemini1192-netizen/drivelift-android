package com.drivelift.app.feature.savelink

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.drivelift.app.Graph
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.Tokens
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
                    Text("Sign in to X", style = MaterialTheme.typography.titleLarge)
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
        XSignInWebView(onSessionFound = onSessionFound)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun XSignInWebView(onSessionFound: (XCookies) -> Unit) {
    AndroidView(
        modifier = Modifier.fillMaxSize().testTag("x-sign-in-web"),
        factory = { context: Context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                CookieManager.getInstance().setAcceptCookie(true)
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
                // X's sign-in is a single-page app: after the password step it changes pages without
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
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        !isXAddress(request.url.toString())

                    override fun onPageFinished(view: WebView, url: String?) = checkCookies()

                    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = checkCookies()
                }
                loadUrl("https://x.com/i/flow/login")
            }
        },
    )
}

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
        Text("X account", style = MaterialTheme.typography.titleSmall)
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
