package com.drivelift.app.feature.savelink

import android.content.Intent
import android.os.Bundle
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
 * Signs DriveLift in to Facebook, once, for posts that are not public. The user types the password
 * on Facebook's own page in a web view; DriveLift never sees it. When Facebook sets its session
 * cookies, only those are kept (sealed, see [FbSessionStore]), the web view's own copy is wiped,
 * and the page closes.
 */
class FbSignInActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Graph.get(this).fbSession
        setContent {
            DriveLiftTheme {
                FbSignInScreen(
                    signedIn = store.isSignedIn(),
                    onSessionFound = { cookies ->
                        val agent = lastSignInUserAgent?.replace("\n", "")?.take(MAX_FB_SIGN_IN_AGENT).orEmpty()
                        store.save(cookies.copy(userAgent = agent))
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

private const val MAX_FB_SIGN_IN_AGENT = 512

/** Whether a page address belongs to Facebook, the only place the sign-in web view may go. */
fun isFacebookAddress(url: String?): Boolean {
    val uri = runCatching { URI(url.orEmpty()) }.getOrNull() ?: return false
    if (uri.scheme?.lowercase() != "https") return false
    val host = uri.host?.lowercase() ?: return false
    return host == "facebook.com" || host.endsWith(".facebook.com")
}

/**
 * Facebook's sign-in page. Its phone page stopped with a script error in an Android web view
 * (preview.72 phone test, 13 December 2026), so preview.72 to preview.78 opened Facebook's computer
 * page first. On preview.78 (15 December 2026) that computer page went to its passkey screen, and
 * both Continue and "Try another way" led back to it. The phone page's script error came before the
 * page helpers filled in the sign-in features a web view lacks, so the phone page under phone
 * Chrome's name is first again, then the computer page under a computer Chrome's name; Retry and
 * the passkey bar's Password page button alternate them.
 * The plain mbasic page is gone (it sends visitors to the phone page).
 *
 * Every attempt starts clean (preview.78 phone test, 15 December 2026): with cookies left from an
 * earlier try, Facebook remembered the account and went straight to its passkey screen, which no
 * app's sign-in page can answer. With them wiped it shows its email and password form.
 */
val FB_SIGN_IN_SITE = SignInSite(
    name = "Facebook",
    tag = "fb",
    entryUrls = listOf(
        "https://m.facebook.com/login/",
        "https://www.facebook.com/login/",
    ),
    cookieUrl = "https://www.facebook.com",
    isOwnAddress = ::isFacebookAddress,
    identityFor = ::facebookSignInIdentity,
    startClean = true,
)

/** Facebook's computer page under a computer Chrome's name, every other page under phone Chrome's. */
fun facebookSignInIdentity(url: String): SignInIdentity =
    if (runCatching { URI(url).host?.lowercase() }.getOrNull() == "www.facebook.com") SignInIdentity.CHROME_COMPUTER
    else SignInIdentity.CHROME_PHONE

internal const val FB_SIGN_IN_EXPLANATION =
    "Public posts, reels and videos save without a sign-in. To save posts shared only with friends or " +
        "groups, sign in to Facebook once on Facebook's own page. DriveLift never sees your password. It " +
        "keeps only your Facebook session, sealed on this phone, and sends it only to Facebook."

@Composable
fun FbSignInScreen(
    signedIn: Boolean,
    onSessionFound: (FbCookies) -> Unit,
    onCancel: () -> Unit,
) {
    var webOpen by rememberSaveable { mutableStateOf(false) }
    if (!webOpen) {
        SignInIntro(FB_SIGN_IN_SITE, FB_SIGN_IN_EXPLANATION, signedIn, onOpen = { webOpen = true }, onCancel = onCancel)
    } else {
        SignInWebView(FB_SIGN_IN_SITE, { FbSessionStore.fromCookieHeader(it) }, onSessionFound, onCancel)
    }
}

/** The Facebook panel in Settings, under the X one: reads the saved sign-in and signs in or out. */
@Composable
fun FbAccountSection() {
    val context = LocalContext.current
    val store = remember(context) { Graph.get(context).fbSession }
    var signedIn by remember { mutableStateOf(store.isSignedIn()) }
    val signIn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        signedIn = store.isSignedIn()
    }
    GlassPanel(Modifier.fillMaxWidth()) {
        FbAccountRow(
            signedIn = signedIn,
            onSignIn = { signIn.launch(Intent(context, FbSignInActivity::class.java)) },
            onSignOut = {
                store.signOut()
                clearSignInWebCookies()
                signedIn = false
            },
        )
    }
}

@Composable
fun FbAccountRow(signedIn: Boolean, onSignIn: () -> Unit, onSignOut: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Tokens.Gutter, vertical = Tokens.Medium).testTag("settings-fb-row"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        Text("Facebook account", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        Text(
            if (signedIn) {
                "Signed in to Facebook. Posts shared with you can be saved. Your session is kept sealed on this phone."
            } else {
                "Not signed in. Public posts, reels and videos save without a sign-in. Posts shared only with friends or groups need one."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (signedIn) {
            OutlinedButton(
                onClick = onSignOut,
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("settings-fb-sign-out"),
            ) { Text("Sign out of Facebook") }
        } else {
            Button(
                onClick = onSignIn,
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("settings-fb-sign-in"),
            ) { Text("Sign in to Facebook") }
        }
    }
}
