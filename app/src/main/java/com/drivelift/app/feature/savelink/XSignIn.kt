package com.drivelift.app.feature.savelink

import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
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

private const val LOGIN_URL = "https://x.com/i/flow/login"

/** X's sign-in page on the shared screen; frames are held to X just like the top page. */
val X_SIGN_IN_SITE = SignInSite(
    name = "X",
    tag = "x",
    entryUrls = listOf(LOGIN_URL),
    cookieUrl = "https://x.com",
    isOwnAddress = ::isXAddress,
    identityFor = { SignInIdentity.CHROME_PHONE },
    startClean = false,
    holdFrames = true,
)

internal const val X_SIGN_IN_EXPLANATION =
    "Some X posts only show to signed-in users. To read them, sign in to X on X's own page. " +
        "DriveLift never sees your password. It keeps only your X session, sealed on this phone, " +
        "and sends it only to X."

@Composable
fun XSignInScreen(
    signedIn: Boolean,
    onSessionFound: (XCookies) -> Unit,
    onCancel: () -> Unit,
) {
    var webOpen by rememberSaveable { mutableStateOf(false) }
    if (!webOpen) {
        SignInIntro(X_SIGN_IN_SITE, X_SIGN_IN_EXPLANATION, signedIn, onOpen = { webOpen = true }, onCancel = onCancel)
    } else {
        SignInWebView(X_SIGN_IN_SITE, { XSessionStore.fromCookieHeader(it) }, onSessionFound, onCancel)
    }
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
