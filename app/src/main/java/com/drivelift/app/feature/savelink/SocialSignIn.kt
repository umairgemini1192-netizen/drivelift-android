package com.drivelift.app.feature.savelink

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.net.http.SslError
import android.os.Build
import android.view.ContextThemeWrapper
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.Tokens
import kotlinx.coroutines.delay
import java.net.URI

/**
 * One site's sign-in page (Instagram, Facebook): where it opens, which top-level pages it may
 * show, and where its session cookies are read. [tag] prefixes every test tag ("ig", "fb").
 */
class SignInSite(
    val name: String,
    val tag: String,
    val entryUrls: List<String>,
    val cookieUrl: String,
    val isOwnAddress: (String?) -> Boolean,
) {
    /** Where each attempt opens: Retry walks through [entryUrls], so a page that drew white is not simply reloaded. */
    fun entryUrl(attempt: Int): String = entryUrls[Math.floorMod(attempt, entryUrls.size)]
}

/** What the sign-in web view does with a navigation. */
enum class SignInNavigation { ALLOW, BLOCK }

/**
 * Only the top page is held to the site. Frames inside it (the site's own helpers, a security
 * check, `about:blank`) are left alone: blocking them is what left preview.68's Instagram page
 * white on a Pixel 8 Pro. Other schemes (an `intent://` hand-off to the site's app) are refused.
 */
fun signInNavigation(url: String?, isMainFrame: Boolean, isOwnAddress: (String?) -> Boolean): SignInNavigation {
    val raw = url.orEmpty()
    if (isMainFrame) return if (isOwnAddress(raw)) SignInNavigation.ALLOW else SignInNavigation.BLOCK
    val scheme = runCatching { URI(raw).scheme?.lowercase() }.getOrNull()
    return if (scheme == "https" || raw == "about:blank" || raw == "about:srcdoc") SignInNavigation.ALLOW else SignInNavigation.BLOCK
}

/** Whether a finished page drew nothing a person could use: no text box and hardly any text. */
fun signInPageLooksBlank(inputCount: Int, textLength: Int): Boolean = inputCount == 0 && textLength < SIGN_IN_MIN_TEXT

private const val SIGN_IN_MIN_TEXT = 20

/** How long a finished page may stay empty before the failure bar with Retry shows. */
internal const val SIGN_IN_BLANK_RENDER_TIMEOUT_MS = 8_000L

/** Counts the page's text boxes and the length of its visible text. Never reads what anyone types. */
internal const val SIGN_IN_RENDER_PROBE =
    "(function(){var b=document.body;return document.querySelectorAll('input').length+','+(b?b.innerText.trim().length:0);})()"

/** Reads the probe's answer, a quoted "inputs,text" pair; null if it cannot be read. */
fun parseSignInRenderProbe(answer: String?): Pair<Int, Int>? {
    val parts = answer.orEmpty().trim('"').split(',')
    if (parts.size != 2) return null
    val inputs = parts[0].trim().toIntOrNull() ?: return null
    val text = parts[1].trim().toIntOrNull() ?: return null
    return inputs to text
}

/** One plain line under the failure message: what Android last reported, so a phone test can say why. */
fun signInDiagnostic(site: String, status: Int?, refused: String?, blank: Boolean): String = buildList {
    if (status != null) add("$site answered HTTP $status")
    if (blank) add("the page loaded but showed nothing")
    if (refused != null) add("DriveLift kept the page from leaving for $refused")
}.joinToString("; ").ifEmpty { "No answer from $site" }

/** Scheme and host of an address, never its path or query, for [signInDiagnostic]. */
fun signInShortAddress(url: String?): String {
    val uri = runCatching { URI(url.orEmpty()) }.getOrNull()
    val scheme = uri?.scheme ?: return "an unknown address"
    return if (uri.host != null) "$scheme://${uri.host}" else "$scheme:"
}

/** Wipes every cookie and page store of the sign-in web view; the sealed sessions are kept apart. */
fun clearSignInWebCookies() {
    val manager = CookieManager.getInstance()
    manager.removeAllCookies(null)
    manager.flush()
    runCatching { android.webkit.WebStorage.getInstance().deleteAllData() }
}

/** The page before the web view: what signing in does, then Open or Not now. */
@Composable
fun SignInIntro(site: SignInSite, explanation: String, signedIn: Boolean, onOpen: () -> Unit, onCancel: () -> Unit) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().padding(Tokens.Edge).testTag("${site.tag}-sign-in-screen"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Medium),
    ) {
        GlassPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(Tokens.Gutter), verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                Text("Sign in to ${site.name}", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                Text(explanation, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (signedIn) {
                    Text(
                        "You are already signed in to ${site.name}.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(
                    onClick = onOpen,
                    modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("${site.tag}-sign-in-open"),
                ) { Text("Open ${site.name} sign-in") }
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("${site.tag}-sign-in-cancel"),
                ) { Text("Not now") }
            }
        }
    }
}

/** The failure bar: a plain message, the diagnostic line and Retry. */
@Composable
fun SignInFailedBar(site: SignInSite, diagnostic: String, onRetry: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Tokens.Gutter, vertical = Tokens.Small).testTag("${site.tag}-sign-in-failed"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Medium),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "The ${site.name} sign-in page did not load. Tap Retry to open it a different way.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            Text(
                diagnostic,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("${site.tag}-sign-in-diagnostic"),
            )
        }
        Button(
            onClick = onRetry,
            modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("${site.tag}-sign-in-retry"),
        ) { Text("Retry") }
    }
}

/**
 * The site's own sign-in page in a web view. The person types the password on the site's page;
 * DriveLift reads only the session cookies (through [readSession]) and never the page's fields.
 * A page that fails, answers an HTTP error, or finishes but draws nothing shows [SignInFailedBar].
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun <T : Any> SignInWebView(
    site: SignInSite,
    readSession: (String?) -> T?,
    onSessionFound: (T) -> Unit,
    onClose: () -> Unit,
) {
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var attempt by remember { mutableStateOf(0) }
    var painted by remember { mutableStateOf(false) }
    // Set once the page shows a text box or real text; until then a white page is a failure.
    var rendered by remember { mutableStateOf(false) }
    var httpStatus by remember { mutableStateOf<Int?>(null) }
    var refused by remember { mutableStateOf<String?>(null) }
    var blank by remember { mutableStateOf(false) }
    LaunchedEffect(attempt) {
        delay(X_BLANK_PAGE_TIMEOUT_MS)
        if (!painted) {
            failed = true
            loading = false
        }
    }
    // A page can finish and still draw nothing (preview.68 on a Pixel 8 Pro). Check what it shows.
    LaunchedEffect(attempt) {
        val start = System.currentTimeMillis()
        while (!rendered && !failed) {
            delay(1000)
            web?.evaluateJavascript(SIGN_IN_RENDER_PROBE) { answer ->
                val counts = parseSignInRenderProbe(answer)
                if (counts != null && !signInPageLooksBlank(counts.first, counts.second)) rendered = true
            }
            if (!rendered && System.currentTimeMillis() - start > X_BLANK_PAGE_TIMEOUT_MS + SIGN_IN_BLANK_RENDER_TIMEOUT_MS) {
                blank = true
                failed = true
                loading = false
            }
        }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).statusBarsPadding().testTag("${site.tag}-sign-in-bar")) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Tokens.Gutter),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Medium),
            ) {
                OutlinedButton(
                    onClick = onClose,
                    modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("${site.tag}-sign-in-close"),
                ) { Text("Close") }
                Text("Sign in to ${site.name}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (failed) {
                SignInFailedBar(site, signInDiagnostic(site.name, httpStatus, refused, blank)) {
                    failed = false
                    loading = true
                    painted = false
                    rendered = false
                    blank = false
                    httpStatus = null
                    refused = null
                    attempt++
                    // A stale copy of the page kept by the web view can draw white: start clean.
                    web?.clearCache(true)
                    runCatching { android.webkit.WebStorage.getInstance().deleteAllData() }
                    web?.loadUrl(site.entryUrl(attempt))
                }
            }
        }
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().testTag("${site.tag}-sign-in-web"),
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
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    if (Build.VERSION.SDK_INT >= 33) {
                        settings.isAlgorithmicDarkeningAllowed = false
                    } else if (Build.VERSION.SDK_INT >= 29) {
                        @Suppress("DEPRECATION")
                        settings.forceDark = android.webkit.WebSettings.FORCE_DARK_OFF
                    }
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    var found = false
                    // Only the session cookies are read; the page's fields are never inspected.
                    fun checkCookies() {
                        if (found) return
                        readSession(CookieManager.getInstance().getCookie(site.cookieUrl))?.let {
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
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val url = request.url.toString()
                            if (signInNavigation(url, request.isForMainFrame, site.isOwnAddress) == SignInNavigation.ALLOW) return false
                            refused = signInShortAddress(url)
                            return true
                        }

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
                                httpStatus = errorResponse.statusCode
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
                    loadUrl(site.entryUrl(0))
                }
            },
        )
    }
}
