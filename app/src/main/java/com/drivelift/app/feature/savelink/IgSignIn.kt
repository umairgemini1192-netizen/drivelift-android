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
                        val agent = lastSignInUserAgent?.replace("\n", "")?.take(MAX_SIGN_IN_AGENT).orEmpty()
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

private const val MAX_SIGN_IN_AGENT = 512

/** Whether a page address belongs to Instagram, the only place the sign-in web view may go. */
fun isInstagramAddress(url: String?): Boolean {
    val uri = runCatching { URI(url.orEmpty()) }.getOrNull() ?: return false
    if (uri.scheme?.lowercase() != "https") return false
    val host = uri.host?.lowercase() ?: return false
    return host == "instagram.com" || host.endsWith(".instagram.com")
}

/**
 * Instagram's sign-in page. Retry walks to Instagram's home page (it shows the same form) and the
 * English login page, so a page that drew white is not simply reloaded.
 */
val IG_SIGN_IN_SITE = SignInSite(
    name = "Instagram",
    tag = "ig",
    entryUrls = listOf(
        "https://www.instagram.com/accounts/login/",
        "https://www.instagram.com/accounts/login/?hl=en",
        "https://www.instagram.com/accounts/login/?source=auth_switcher",
    ),
    cookieUrl = "https://www.instagram.com",
    isOwnAddress = ::isInstagramAddress,
)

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
    var webOpen by rememberSaveable { mutableStateOf(false) }
    if (!webOpen) {
        SignInIntro(IG_SIGN_IN_SITE, IG_SIGN_IN_EXPLANATION, signedIn, onOpen = { webOpen = true }, onCancel = onCancel)
    } else {
        SignInWebView(IG_SIGN_IN_SITE, { IgSessionStore.fromCookieHeader(it) }, onSessionFound, onCancel)
    }
}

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
