package com.drivelift.app.feature.savelink

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.Tokens
import java.net.URI
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.delay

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
    /** The browser name a site's page is opened with, by its address; null keeps the render mode's own. */
    val identityFor: (String) -> SignInIdentity? = { null },
    /**
     * Whether every attempt starts with the sign-in web view's cookies and page stores wiped, so the
     * site does not remember an account from an earlier try (see [FB_SIGN_IN_SITE]).
     */
    val startClean: Boolean = false,
    /**
     * When true, frames inside the page are held to [isOwnAddress] just like the top page. X uses
     * this to match its original rule; Instagram and Facebook keep https frames allowed.
     */
    val holdFrames: Boolean = false,
) {
    /** The browser name for this attempt's page, or null for the render mode's own. */
    fun identity(attempt: Int): SignInIdentity? = identityFor(entryUrl(attempt))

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
fun signInNavigation(
    url: String?,
    isMainFrame: Boolean,
    isOwnAddress: (String?) -> Boolean,
    holdFrames: Boolean = false,
): SignInNavigation {
    val raw = url.orEmpty()
    if (isMainFrame || holdFrames) return if (isOwnAddress(raw)) SignInNavigation.ALLOW else SignInNavigation.BLOCK
    val scheme = runCatching { URI(raw).scheme?.lowercase() }.getOrNull()
    return if (scheme == "https" || raw == "about:blank" || raw == "about:srcdoc") SignInNavigation.ALLOW else SignInNavigation.BLOCK
}

/** Whether a finished page drew nothing a person could use: no text box and hardly any text. */
fun signInPageLooksBlank(inputCount: Int, textLength: Int): Boolean = inputCount == 0 && textLength < SIGN_IN_MIN_TEXT

private const val SIGN_IN_MIN_TEXT = 20

/**
 * Counts the page's text boxes, how many of them are actually shown (on screen size, not hidden,
 * not see-through through any parent), the length of its visible text, whether the page thinks it
 * is hidden, the page's own width and height, and what lies on top at the middle of the first shown
 * text box ("self" when the box itself, "off" when outside the page's view, "under-" and the covering
 * element's tag and id otherwise), and whether the page asks for a passkey with no text box shown
 * (1, else 0). Never reads what anyone types.
 */
internal const val SIGN_IN_RENDER_PROBE =
    "(function(){var b=document.body;var f=document.querySelectorAll('input');var s=0;var first=null;" +
        "for(var k=0;k<f.length;k++){var r=f[k].getBoundingClientRect();var o=1;var e=f[k];var v=true;" +
        "while(e&&e.nodeType===1){var c=getComputedStyle(e);o*=parseFloat(c.opacity);if(c.visibility==='hidden'||c.display==='none')v=false;e=e.parentElement;}" +
        "if(v&&o>0.05&&r.width>0&&r.height>0){s++;if(!first)first=f[k];}}" +
        "var top='none';if(first){var q=first.getBoundingClientRect();var x=q.left+q.width/2,y=q.top+q.height/2;" +
        "if(x<0||y<0||x>innerWidth||y>innerHeight){top='off';}else{var t=document.elementFromPoint(x,y);" +
        "if(!t){top='nothing';}else if(t===first||first.contains(t)||(t.tagName==='LABEL'&&t.contains(first))){top='self';}" +
        "else{var n=t.tagName.toLowerCase();if(t.id)n+='#'+t.id;top='under-'+n.replace(/[^a-z0-9#_-]/gi,'').slice(0,28);}}}" +
        "return f.length+','+(b?b.innerText.trim().length:0)+','+s+','+(document.visibilityState==='hidden'?1:0)+','+" +
        "innerWidth+','+innerHeight+','+top+','+(s===0&&b&&/passkey/i.test(b.innerText)?1:0);})()"

/** What [SIGN_IN_RENDER_PROBE] found on the page. */
data class SignInProbe(
    val fields: Int,
    val letters: Int,
    val shownFields: Int? = null,
    val pageHidden: Boolean = false,
    val pageWidth: Int? = null,
    val pageHeight: Int? = null,
    val firstFieldTop: String? = null,
    /** The page asks for a passkey and shows no text box: the screen a web view cannot get past by itself. */
    val passkeyScreen: Boolean = false,
)

/**
 * Reads the probe's answer, "fields,letters", "fields,letters,shown,hidden",
 * "fields,letters,shown,hidden,width,height,top" or the same with ",passkey" after it; null if it cannot be read.
 */
fun parseSignInRenderProbe(answer: String?): SignInProbe? {
    val raw = answer.orEmpty().trim('"').split(',').map { it.trim() }
    val numbers = raw.take(if (raw.size >= 7) 6 else raw.size).map { it.toIntOrNull() ?: return null }
    return when (raw.size) {
        2 -> SignInProbe(numbers[0], numbers[1])
        4 -> SignInProbe(numbers[0], numbers[1], numbers[2], numbers[3] == 1)
        7, 8 -> SignInProbe(
            numbers[0], numbers[1], numbers[2], numbers[3] == 1, numbers[4], numbers[5],
            raw[6].filter { it.isLetterOrDigit() || it in "#_-" }.take(40).ifEmpty { null },
            passkeyScreen = raw.size == 8 && raw[7] == "1",
        )
        else -> null
    }
}

/** What lies on the first shown text box, in plain words for the status line; null when there is none. */
fun signInFieldTopLabel(top: String?): String? = when {
    top == null || top == "none" -> null
    top == "self" -> "first field on top"
    top == "off" -> "first field off screen"
    top == "nothing" -> "nothing at the first field"
    top.startsWith("under-") -> "first field covered by ${top.removePrefix("under-")}"
    else -> null
}

/**
 * A page script error for the status line: web addresses cut to their host, at most [max] letters.
 * The first error is shown whole (up to [SIGN_IN_FULL_ERROR] letters); later ones shorter.
 */
fun signInShortError(message: String?, max: Int = SIGN_IN_FULL_ERROR): String {
    // Keep only the host of an address, plus a trailing line (and column) number of a script.
    val plain = Regex("https?://([^/\\s'\")]+)(/[^\\s'\")]*)?").replace(message.orEmpty()) { m ->
        val path = m.groupValues[2]
        val line = if (path.isEmpty()) "" else Regex("(:\\d+){1,2}$").find(path)?.value.orEmpty()
        m.groupValues[1] + line
    }
    val oneLine = plain.replace(Regex("\\s+"), " ").trim()
    return if (oneLine.length <= max) oneLine else oneLine.take(max - 1) + "\u2026"
}

internal const val SIGN_IN_FULL_ERROR = 180
internal const val SIGN_IN_SHORT_ERROR = 70

/** A script error with where it came from: the script's host and line, never its path or query. */
fun signInScriptError(message: String?, sourceId: String?, line: Int, max: Int = SIGN_IN_FULL_ERROR): String {
    val where = signInHost(sourceId)?.let { if (line > 0) "$it:$line" else it }
    val text = signInShortError(message, max)
    return if (where == null || text.contains(where)) text else "$text ($where)"
}

/** One plain line under the failure message: what Android last reported, so a phone test can say why. */
fun signInDiagnostic(
    site: String,
    status: Int?,
    refused: String?,
    blank: Boolean,
    screenBlank: Boolean = false,
    rendererGone: Boolean = false,
): String = buildList {
    if (status != null) add("$site answered HTTP $status")
    if (rendererGone) add("the web view's drawing process stopped")
    if (screenBlank) add("the screen stayed blank")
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

/**
 * How one sign-in attempt builds its web view. Each Retry moves to the next way.
 *
 * Phone test of preview.70 (13 December 2026, Pixel 8 Pro, WebView 159): Instagram's landing page
 * drew only when drawn in software, and both sites' sign-in forms were on the page but never shown,
 * in every drawing mode. The sign-in pages had been told the web view was Chrome (the "wv" mark
 * taken out of its identity), which can make a site use Chrome-only features that a web view lacks.
 * So the first ways keep the web view's own identity; the last says Chrome, as X needs.
 *
 * Phone test of preview.71 (13 December 2026, 5:54 PM): both forms were on the page and shown by the
 * page's own styles, yet the screen stayed white in software and standard drawing, and Facebook's
 * script stopped with "Cannot read properties of undefined (reading 'get…". So the first way now
 * draws as Android normally does, with the missing sign-in helper filled in (see
 * [SIGN_IN_PAGE_HELPERS]); the second opens the page on a plain screen of its own
 * ([SignInPlainActivity]), outside the app's own drawing, in case that is what hides it.
 */
enum class SignInRenderMode(
    val label: String,
    val software: Boolean,
    val webViewIdentity: Boolean,
    val ownPage: Boolean = false,
) {
    STANDARD_WEBVIEW("standard, web view identity", software = false, webViewIdentity = true),
    OWN_PAGE("own page, standard, web view identity", software = false, webViewIdentity = true, ownPage = true),
    SOFTWARE_WEBVIEW("software, web view identity", software = true, webViewIdentity = true),
    SOFTWARE_CHROME("software, Chrome identity", software = true, webViewIdentity = false),
}

/**
 * Which browser a sign-in page is told it is. Facebook's phone page stops with a script error in
 * an Android web view (preview.72 phone test, 13 December 2026: "reading 'getElementsByTagName'"
 * at fbcdn line 74, white in every drawing mode), so Facebook opens its computer page under a
 * computer Chrome's name, and its phone page under phone Chrome's name, never the web view's.
 */
enum class SignInIdentity(val label: String) {
    WEB_VIEW("web view identity"),
    CHROME_PHONE("Chrome identity"),
    CHROME_COMPUTER("computer Chrome identity"),
}

/** What a computer's Chrome sends, for a site whose phone page does not work in a web view. */
const val SIGN_IN_COMPUTER_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

/** The user agent for [identity], from the web view's own [webViewDefault]. */
fun signInUserAgent(identity: SignInIdentity, webViewDefault: String?): String = when (identity) {
    SignInIdentity.WEB_VIEW -> webViewDefault.orEmpty()
    SignInIdentity.CHROME_PHONE -> XWebUserAgent.build(webViewDefault)
    SignInIdentity.CHROME_COMPUTER -> SIGN_IN_COMPUTER_USER_AGENT
}

/** The mode's label with the site's own browser name in place of the mode's, when the site sets one. */
fun signInModeLabel(mode: SignInRenderMode, identity: SignInIdentity?): String =
    if (identity == null) mode.label
    else mode.label.replace("web view identity", identity.label).replace(Regex("^(.*), Chrome identity$"), "$1, ${identity.label}")

/** The way for this attempt; Retry moves to the next one, and after the last it starts again. */
fun signInRenderMode(attempt: Int): SignInRenderMode =
    SignInRenderMode.entries[Math.floorMod(attempt, SignInRenderMode.entries.size)]

/**
 * How long the sign-in screen may go without anything visible on it before the failure bar with
 * Retry shows. The clock starts when the screen opens (and again on Retry), whatever the page reports.
 */
internal const val SIGN_IN_SHOW_TIMEOUT_MS = 15_000L

/**
 * Whether the timer should show the failure bar now: the screen has shown nothing for [blankForMs]
 * in a row. It counts from screen open and starts again whenever the screen shows something, so a
 * page that goes blank later (Instagram's "Log in" link does not load a new page) is caught too.
 */
fun signInWatchdogFires(blankForMs: Long, seenOnScreen: Boolean, failed: Boolean): Boolean =
    !seenOnScreen && !failed && blankForMs >= SIGN_IN_SHOW_TIMEOUT_MS

/**
 * Whether a picture of the web view, as the screen shows it, is blank: nearly every pixel one colour.
 * A sign-in form has a logo, text boxes, a button and text, so it always has far more than this.
 */
fun signInScreenLooksBlank(pixels: IntArray): Boolean {
    if (pixels.isEmpty()) return true
    val counts = HashMap<Int, Int>()
    var top = 0
    for (p in pixels) {
        // Four bits a channel: the slight shading of a plain page still counts as one colour.
        val key = (((p shr 20) and 0xF) shl 8) or (((p shr 12) and 0xF) shl 4) or ((p shr 4) and 0xF)
        val n = (counts[key] ?: 0) + 1
        counts[key] = n
        if (n > top) top = n
    }
    val other = pixels.size - top
    return other < maxOf(SIGN_IN_MIN_VISIBLE_PIXELS, (pixels.size * SIGN_IN_MIN_VISIBLE_SHARE).toInt())
}

private const val SIGN_IN_MIN_VISIBLE_PIXELS = 12
private const val SIGN_IN_MIN_VISIBLE_SHARE = 0.004

/** What the screen check last saw. */
enum class SignInScreenState(val label: String) {
    NOT_CHECKED("screen not checked yet"),
    BLANK("screen blank"),
    VISIBLE("page visible"),
    UNREADABLE("screen check failed"),
}

/**
 * The small grey line always shown under the title: the last thing the web view reported, the
 * page's host, the view's size, what the page holds and what the screen shows. A phone screenshot
 * of it says why a page is blank. Never a path, a query or anything typed.
 */
fun signInStatusLine(
    step: String,
    host: String?,
    widthPx: Int,
    heightPx: Int,
    probe: SignInProbe?,
    screen: SignInScreenState,
    mode: SignInRenderMode,
    webViewVersion: String?,
    scriptErrors: Int = 0,
    lastScriptError: String? = null,
    firstScriptError: String? = null,
    screenColour: String? = null,
    webViewDrew: SignInScreenState? = null,
    webViewColour: String? = null,
    identity: SignInIdentity? = null,
): String = buildList {
    add(step)
    if (host != null) add(host)
    add("view ${widthPx}x$heightPx")
    add(
        when {
            probe == null -> "page not read"
            probe.shownFields == null -> "${probe.fields} fields, ${probe.letters} letters"
            else -> "${probe.fields} fields (${probe.shownFields} shown), ${probe.letters} letters"
        },
    )
    if (probe?.pageWidth != null && probe.pageHeight != null) add("page ${probe.pageWidth}x${probe.pageHeight}")
    signInFieldTopLabel(probe?.firstFieldTop)?.let { add(it) }
    if (probe?.pageHidden == true) add("page thinks it is hidden")
    add(if (screen == SignInScreenState.BLANK && screenColour != null) "${screen.label} ($screenColour)" else screen.label)
    // The web view's own drawing is checked only while the screen shows nothing; once the screen shows
    // the page, an older "drew blank" reading says nothing (preview.78 showed it beside a drawn page).
    if (screen != SignInScreenState.VISIBLE) when (webViewDrew) {
        null, SignInScreenState.NOT_CHECKED -> Unit
        SignInScreenState.VISIBLE -> add("web view drew the page")
        SignInScreenState.BLANK -> add("web view drew blank" + (webViewColour?.let { " ($it)" } ?: ""))
        SignInScreenState.UNREADABLE -> add("web view drawing not read")
    }
    add("mode ${signInModeLabel(mode, identity)}")
    if (webViewVersion != null) add("WebView $webViewVersion")
    if (scriptErrors > 0) {
        add(
            "$scriptErrors script errors" + when {
                firstScriptError != null && lastScriptError != null && lastScriptError != firstScriptError ->
                    ", first: $firstScriptError; last: ${signInShortError(lastScriptError, SIGN_IN_SHORT_ERROR)}"
                firstScriptError != null -> ", first: $firstScriptError"
                lastScriptError != null -> ", last: $lastScriptError"
                else -> ""
            },
        )
    }
}.joinToString(" · ")

/**
 * The web view's own background on the sign-in screens: a pale grey, not white, so a phone screenshot
 * tells a page that drew white (white) from a page that drew nothing at all (this grey).
 */
internal val SIGN_IN_BACKGROUND: Int = 0xFFE6E8EC.toInt()

/** The colour most of a picture is, or null for an empty picture. */
fun signInMainColour(pixels: IntArray): Int? {
    if (pixels.isEmpty()) return null
    val counts = HashMap<Int, Int>()
    var best = pixels[0]
    var top = 0
    for (p in pixels) {
        val n = (counts[p or 0xFF000000.toInt()] ?: 0) + 1
        counts[p or 0xFF000000.toInt()] = n
        if (n > top) {
            top = n
            best = p or 0xFF000000.toInt()
        }
    }
    return best
}

/** A blank picture's colour in words: our own grey means the page drew nothing over the web view. */
fun signInColourName(colour: Int?, background: Int = SIGN_IN_BACKGROUND): String? {
    colour ?: return null
    fun ch(c: Int, shift: Int) = (c shr shift) and 0xFF
    fun near(a: Int, b: Int) = listOf(16, 8, 0).all { kotlin.math.abs(ch(a, it) - ch(b, it)) <= 6 }
    return when {
        near(colour, background) -> "our grey: the page drew nothing"
        listOf(16, 8, 0).all { ch(colour, it) >= 0xF8 } -> "white: the page drew white"
        listOf(16, 8, 0).all { ch(colour, it) <= 0x08 } -> "black"
        else -> "#%06X".format(colour and 0xFFFFFF)
    }
}

/** The host of an address for [signInStatusLine], or null. */
fun signInHost(url: String?): String? = runCatching { URI(url.orEmpty()).host }.getOrNull()

/** The page before the web view: what signing in does, then Open or Not now. */
@Composable
fun SignInIntro(site: SignInSite, explanation: String, signedIn: Boolean, onOpen: () -> Unit, onCancel: () -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(Tokens.Edge).testTag("${site.tag}-sign-in-screen"),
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
fun SignInFailedBar(site: SignInSite, diagnostic: String, alternative: String? = null, onRetry: () -> Unit) {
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
            if (alternative != null) {
                Text(
                    alternative,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("${site.tag}-sign-in-alternative"),
                )
            }
        }
        Button(
            onClick = onRetry,
            modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("${site.tag}-sign-in-retry"),
        ) { Text("Retry") }
    }
}

/**
 * Shown while the site's page asks for a passkey (Facebook, preview.78 phone test, 15 December 2026:
 * "Use face scan, fingerprint or screen lock"; Continue did nothing and "Try another way" came back to
 * it). A passkey saved for a site works only in a browser or the site's own app, never inside another
 * app's sign-in page, so this offers the site's other sign-in page, opened clean.
 */
@Composable
fun SignInPasskeyBar(site: SignInSite, onPasswordPage: () -> Unit) {
    // Text and button stack at large font scales and on compact phones (design rule 8).
    val stacked = androidx.compose.ui.platform.LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE ||
        androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < Tokens.COMPACT_WIDTH_DP
    val explanation: @Composable (Modifier) -> Unit = { modifier ->
        Text(
            "${site.name} is asking for a passkey, which can't work inside DriveLift. Tap Password page to start again on ${site.name}'s password form.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = modifier,
        )
    }
    val button: @Composable (Modifier) -> Unit = { modifier ->
        Button(
            onClick = onPasswordPage,
            modifier = modifier.heightIn(min = Tokens.TouchTarget).testTag("${site.tag}-sign-in-password-page"),
        ) { Text("Password page") }
    }
    val outer = Modifier.fillMaxWidth().padding(horizontal = Tokens.Gutter, vertical = Tokens.Small).testTag("${site.tag}-sign-in-passkey")
    if (stacked) {
        Column(outer, verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
            explanation(Modifier.fillMaxWidth())
            button(Modifier.fillMaxWidth())
        }
    } else {
        Row(outer, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Medium)) {
            explanation(Modifier.weight(1f))
            button(Modifier)
        }
    }
}

/**
 * The site's own sign-in page in a web view. The person types the password on the site's page;
 * DriveLift reads only the session cookies (through [readSession]) and never the page's fields.
 *
 * Phone tests of preview.68 and preview.69 (13 December 2026, Pixel 8 Pro) showed a white page with
 * no progress bar and no failure bar: the page reported that it had loaded, yet nothing showed. So
 * this screen no longer trusts the page's own reports. A timer starts when the screen opens; it
 * looks at the screen itself (a picture of the web view as shown) and, unless something visible
 * appears within [SIGN_IN_SHOW_TIMEOUT_MS], shows [SignInFailedBar] with Retry. Retry builds a new
 * web view another way ([SignInRenderMode]); the timer keeps watching, so a page that goes blank later
 * also shows the bar. A grey status line under the title always shows what
 * the web view last reported, so a screenshot says why.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun <T : Any> SignInWebView(
    site: SignInSite,
    readSession: (String?) -> T?,
    onSessionFound: (T) -> Unit,
    onClose: () -> Unit,
) {
    var attempt by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var step by remember { mutableStateOf("opening") }
    var host by remember { mutableStateOf<String?>(null) }
    var viewSize by remember { mutableStateOf(0 to 0) }
    var probe by remember { mutableStateOf<SignInProbe?>(null) }
    var scriptErrors by remember { mutableStateOf(0) }
    var lastScriptError by remember { mutableStateOf<String?>(null) }
    var firstScriptError by remember { mutableStateOf<String?>(null) }
    var screen by remember { mutableStateOf(SignInScreenState.NOT_CHECKED) }
    var screenColour by remember { mutableStateOf<Int?>(null) }
    var webViewDrew by remember { mutableStateOf(SignInScreenState.NOT_CHECKED) }
    var webViewColour by remember { mutableStateOf<Int?>(null) }
    var ownPageStatus by remember { mutableStateOf<String?>(null) }
    var httpStatus by remember { mutableStateOf<Int?>(null) }
    var refused by remember { mutableStateOf<String?>(null) }
    var rendererGone by remember { mutableStateOf(false) }
    // The first attempt's clean start (see [SignInSite.startClean]), before its web view loads; later
    // attempts start clean in nextAttempt. Cookie changes reach the page loads that follow them.
    remember { site.startClean.also { if (it) clearSignInWebCookies() } }
    val mode = signInRenderMode(attempt)
    val webViewVersion = remember { signInWebViewVersion() }
    val context = LocalContext.current

    BackHandler {
        val page = web
        if (page != null && page.canGoBack()) page.goBack() else onClose()
    }

    fun note(what: String) {
        step = what
        Log.i(SIGN_IN_LOG_TAG, "${site.tag} attempt $attempt: $what (${host ?: "-"}, ${viewSize.first}x${viewSize.second}, ${screen.label})")
    }

    /** A new web view, built the next way, on the next sign-in address (Retry, or Password page). */
    fun nextAttempt() {
        web?.clearCache(true)
        if (site.startClean) clearSignInWebCookies() else runCatching { android.webkit.WebStorage.getInstance().deleteAllData() }
        web = null
        failed = false
        loading = true
        probe = null
        scriptErrors = 0
        lastScriptError = null
        firstScriptError = null
        screen = SignInScreenState.NOT_CHECKED
        screenColour = null
        webViewDrew = SignInScreenState.NOT_CHECKED
        webViewColour = null
        ownPageStatus = null
        httpStatus = null
        refused = null
        rendererGone = false
        host = null
        attempt++
        step = "retrying"
    }

    // The sign-in on its own plain screen (SignInPlainActivity): on its return the session is read
    // from the shared cookies; otherwise its last status line shows here with Retry.
    val ownPage = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val session = readSession(CookieManager.getInstance().getCookie(site.cookieUrl))
        if (session != null) {
            onSessionFound(session)
        } else if (result.data?.getBooleanExtra(SignInPlainActivity.EXTRA_PASSWORD_PAGE, false) == true) {
            // Its passkey bar's Password page button: the next way, clean, at once.
            nextAttempt()
        } else {
            ownPageStatus = result.data?.getStringExtra(SignInPlainActivity.EXTRA_STATUS)
            if (result.data?.getBooleanExtra(SignInPlainActivity.EXTRA_BLANK, false) == true) screen = SignInScreenState.BLANK
            failed = true
            loading = false
            note("own page closed")
        }
    }

    // The screen-open timer. It runs whatever the page reports and stops only once something shows.
    LaunchedEffect(attempt) {
        val thisAttempt = attempt
        if (mode.ownPage) {
            note("opened on its own page")
            ownPage.launch(signInPlainIntent(context, site, attempt))
            return@LaunchedEffect
        }
        var blankFor = 0L
        var tick = 0
        while (true) {
            delay(SIGN_IN_CHECK_EVERY_MS)
            if (failed) break
            blankFor = if (screen == SignInScreenState.VISIBLE) 0L else blankFor + SIGN_IN_CHECK_EVERY_MS
            val view = web
            if (view != null && !rendererGone) {
                viewSize = view.width to view.height
                view.evaluateJavascript(SIGN_IN_RENDER_PROBE) { answer ->
                    if (attempt == thisAttempt) parseSignInRenderProbe(answer)?.let { probe = it }
                }
                checkSignInScreen(view) { result, colour ->
                    // A picture from an earlier attempt's web view says nothing about this one.
                    if (attempt == thisAttempt && result != SignInScreenState.UNREADABLE) {
                        screen = result
                        screenColour = colour
                    }
                }
                // Every other second, the web view's own drawing, apart from the screen.
                if (tick++ % 2 == 0 && screen != SignInScreenState.VISIBLE) {
                    checkSignInWebViewDrawing(view).let { (drew, colour) ->
                        webViewDrew = drew
                        webViewColour = colour
                    }
                }
            }
            if (signInWatchdogFires(blankFor, screen == SignInScreenState.VISIBLE, failed)) {
                failed = true
                loading = false
                note("nothing showed for ${blankFor / 1000} s")
                break
            }
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .testTag("${site.tag}-sign-in-bar"),
        ) {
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
            Text(
                ownPageStatus.takeIf { mode.ownPage } ?: signInStatusLine(
                    step, host, viewSize.first, viewSize.second, probe, screen, mode, webViewVersion, scriptErrors,
                    lastScriptError, firstScriptError, signInColourName(screenColour), webViewDrew, signInColourName(webViewColour),
                    site.identity(attempt),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Tokens.Gutter, vertical = 2.dp).testTag("${site.tag}-sign-in-status"),
            )
            if (loading && !failed) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("${site.tag}-sign-in-progress"))
            if (failed) {
                SignInFailedBar(
                    site,
                    signInDiagnostic(
                        site.name,
                        httpStatus,
                        refused,
                        blank = probe?.let { signInPageLooksBlank(it.fields, it.letters) } ?: false,
                        screenBlank = screen == SignInScreenState.BLANK,
                        rendererGone = rendererGone,
                    ),
                    alternative = if (attempt >= 1) "You can still save public ${site.name} posts without signing in." else null,
                ) { nextAttempt() }
            }
            if (!failed && !mode.ownPage && probe?.passkeyScreen == true) SignInPasskeyBar(site) { nextAttempt() }
        }
        if (mode.ownPage && !failed) {
            Box(Modifier.weight(1f).fillMaxWidth().testTag("${site.tag}-sign-in-own-page"), contentAlignment = Alignment.Center) {
                Text(
                    "${site.name}'s sign-in page is open on its own screen.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(Tokens.Gutter),
                )
            }
        } else if (!rendererGone && !mode.ownPage) {
            key(attempt) {
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                        .testTag("${site.tag}-sign-in-web")
                        .onSizeChanged { viewSize = it.width to it.height },
                    factory = { context: Context ->
                        // The activity itself (no changed configuration) with a plain light theme, so the
                        // page shows its light colours on the white background below it.
                        val themed = ContextThemeWrapper(context, android.R.style.Theme_Material_Light_NoActionBar)
                        WebView(themed).apply {
                            web = this
                            configureSignInWebView(this, mode, site.identity(attempt))
                            webChromeClient = object : WebChromeClient() {
                                // Only the site's own script errors are counted, for the status line.
                                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                    if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                        scriptErrors++
                                        val text = signInScriptError(message.message(), message.sourceId(), message.lineNumber())
                                        if (firstScriptError == null) firstScriptError = text
                                        lastScriptError = text
                                        Log.i(SIGN_IN_LOG_TAG, "${site.tag} script error: $text")
                                    }
                                    return true
                                }
                            }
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
                                    if (signInNavigation(url, request.isForMainFrame, site.isOwnAddress, site.holdFrames) == SignInNavigation.ALLOW) return false
                                    refused = signInShortAddress(url)
                                    note("kept the page from leaving for ${refused}")
                                    return true
                                }

                                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                    // Where the web view cannot add the helpers before the page's scripts.
                                    view.evaluateJavascript(SIGN_IN_PAGE_HELPERS, null)
                                    loading = true
                                    host = signInHost(url)
                                    note("page started")
                                }

                                override fun onPageCommitVisible(view: WebView, url: String?) {
                                    note("page drawn")
                                }

                                override fun onPageFinished(view: WebView, url: String?) {
                                    loading = false
                                    host = signInHost(url) ?: host
                                    note("page finished")
                                    checkCookies()
                                }

                                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = checkCookies()

                                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                                    if (request.isForMainFrame) {
                                        failed = true
                                        loading = false
                                        note("error ${error.errorCode}")
                                    }
                                }

                                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                                    if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                                        httpStatus = errorResponse.statusCode
                                        failed = true
                                        loading = false
                                        note("HTTP ${errorResponse.statusCode}")
                                    }
                                }

                                // A certificate problem is never clicked through: the page is refused.
                                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                                    handler.cancel()
                                    failed = true
                                    loading = false
                                    note("certificate refused")
                                }

                                // The web view's drawing process stopped: drop this web view; Retry builds a new one.
                                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                    rendererGone = true
                                    failed = true
                                    loading = false
                                    web = null
                                    note(if (detail.didCrash()) "drawing process crashed" else "drawing process stopped by Android")
                                    return true
                                }
                            }
                            note("loading")
                            loadUrl(site.entryUrl(attempt))
                        }
                    },
                    onRelease = { it.destroy() },
                )
            }
        }
    }
}

private const val SIGN_IN_LOG_TAG = "DriveLiftSignIn"
private const val SIGN_IN_CHECK_EVERY_MS = 1_000L

/** The installed Android System WebView version, for the status line; null if Android does not say. */
private fun signInWebViewVersion(): String? =
    runCatching { WebView.getCurrentWebViewPackage()?.versionName?.substringBefore(' ') }.getOrNull()

private tailrec fun Context.signInActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.signInActivity()
    else -> null
}

/**
 * Takes a small picture of [view] exactly as the screen shows it (not as the page says it drew)
 * and reports whether it is blank. Anything that stops the picture reports [SignInScreenState.UNREADABLE].
 */
internal fun checkSignInScreen(view: WebView, onResult: (SignInScreenState, Int?) -> Unit) {
    val activity = view.context.signInActivity()
    val decor = activity?.window?.peekDecorView()
    if (activity == null || decor == null || !view.isAttachedToWindow || view.width <= 0 || view.height <= 0) {
        onResult(SignInScreenState.UNREADABLE, null)
        return
    }
    val at = IntArray(2)
    view.getLocationInWindow(at)
    val area = Rect(at[0], at[1], at[0] + view.width, at[1] + view.height)
    if (!area.intersect(0, 0, decor.width, decor.height) || area.width() <= 0 || area.height() <= 0) {
        onResult(SignInScreenState.UNREADABLE, null)
        return
    }
    val w = SIGN_IN_PICTURE_WIDTH
    val h = (w.toLong() * area.height() / area.width()).toInt().coerceIn(1, w * 4)
    val picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    try {
        PixelCopy.request(activity.window, area, picture, { code ->
            if (code == PixelCopy.SUCCESS) {
                val pixels = IntArray(w * h)
                picture.getPixels(pixels, 0, w, 0, 0, w, h)
                onResult(if (signInScreenLooksBlank(pixels)) SignInScreenState.BLANK else SignInScreenState.VISIBLE, signInMainColour(pixels))
            } else {
                onResult(SignInScreenState.UNREADABLE, null)
            }
            picture.recycle()
        }, Handler(Looper.getMainLooper()))
    } catch (e: RuntimeException) {
        // No picture this time (for example the window is not drawn by the graphics chip).
        picture.recycle()
        onResult(SignInScreenState.UNREADABLE, null)
    }
}

/**
 * Asks [view] to draw itself into a small picture, apart from the screen. When this shows the page
 * but [checkSignInScreen] finds the screen blank, the page is drawn but never reaches the screen.
 */
internal fun checkSignInWebViewDrawing(view: WebView): Pair<SignInScreenState, Int?> {
    if (view.width <= 0 || view.height <= 0) return SignInScreenState.UNREADABLE to null
    val w = SIGN_IN_PICTURE_WIDTH
    val h = (w.toLong() * view.height / view.width).toInt().coerceIn(1, w * 4)
    val picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    return try {
        val canvas = Canvas(picture)
        canvas.scale(w.toFloat() / view.width, h.toFloat() / view.height)
        view.draw(canvas)
        val pixels = IntArray(w * h)
        picture.getPixels(pixels, 0, w, 0, 0, w, h)
        (if (signInScreenLooksBlank(pixels)) SignInScreenState.BLANK else SignInScreenState.VISIBLE) to signInMainColour(pixels)
    } catch (e: RuntimeException) {
        SignInScreenState.UNREADABLE to null
    } finally {
        picture.recycle()
    }
}

/**
 * Small page helpers added before the sign-in page's own scripts.
 *
 * Facebook's page stopped on preview.71 with "Cannot read properties of undefined (reading 'get…":
 * Android's web view had no navigator.credentials (Chrome's saved-sign-in helper). This fills it
 * in, answering "nothing saved", only where it is missing, so the page's script can go on.
 *
 * Passkeys (preview.77, 15 December 2026): with Chrome's name, Facebook offered the saved passkey
 * ("Use face scan, fingerprint or screen lock"), asked the web view for it, got "Error connecting
 * to Credential Management service" and froze greyed out, Continue and Try another way included.
 * A passkey is tied to the browser that made it, and Android lets only browsers it lists use one
 * inside a web view, so DriveLift cannot. The helpers therefore say plainly that passkeys are not
 * here: no PublicKeyCredential, and any passkey request is turned down at once as "not allowed"
 * (what a cancelled prompt gives), so the site moves on to the password. Other credential
 * requests go to the web view as before.
 */
internal const val SIGN_IN_PAGE_HELPERS =
    "(function(){try{var n=navigator;if(!n.credentials){var none=function(){return Promise.resolve(null);};" +
        "Object.defineProperty(n,'credentials',{configurable:true,value:{get:none,create:none," +
        "store:function(c){return Promise.resolve(c);},preventSilentAccess:function(){return Promise.resolve();}}});}" +
        "}catch(e){}" +
        "try{var w=window;try{delete w.PublicKeyCredential;}catch(e){}" +
        "if(w.PublicKeyCredential){Object.defineProperty(w,'PublicKeyCredential',{configurable:true,writable:true,value:undefined});}" +
        "}catch(e){}" +
        "try{var c=navigator.credentials;if(c){" +
        "var no=function(){var e;try{e=new DOMException('Passkeys are not available in this app.','NotAllowedError');}" +
        "catch(x){e=new Error('Passkeys are not available in this app.');e.name='NotAllowedError';}return Promise.reject(e);};" +
        "var wrap=function(k){var f=c[k];if(typeof f!=='function')return;var o=f.bind(c);" +
        "Object.defineProperty(c,k,{configurable:true,writable:true,value:function(a){" +
        "if(a&&(a.publicKey||a.mediation==='conditional'))return no();return o.apply(null,arguments);}});};" +
        "wrap('get');wrap('create');}}catch(e){}" +
        "})();"

/**
 * The settings every sign-in web view gets, in the app and on its own page: scripts, page storage
 * (local and database), cookies including third-party ones, no dark recolouring, our grey background,
 * the page helpers before the page's scripts, and no header naming DriveLift to the site.
 */
@SuppressLint("SetJavaScriptEnabled")
/**
 * The browser name the last sign-in web view went out under, in this web view or on its own screen
 * ([SignInPlainActivity] runs in the same process). Kept with the Instagram session so saved-post
 * requests use exactly the name the sign-in used, whichever way the page was drawn.
 */
@Volatile
internal var lastSignInUserAgent: String? = null

internal fun configureSignInWebView(web: WebView, mode: SignInRenderMode, identity: SignInIdentity? = null) {
    // Must be MATCH_PARENT, never WRAP_CONTENT: Compose's AndroidView calls addView(view) with no
    // layoutParams, which defaults to WRAP_CONTENT, and Chromium's AwLayoutSizer.updateLayoutSettings
    // calls setForceZeroLayoutHeight(true) for WRAP_CONTENT, collapsing the page to a thin strip.
    web.layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )
    if (mode.software) web.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
    web.setBackgroundColor(SIGN_IN_BACKGROUND)
    val settings = web.settings
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    @Suppress("DEPRECATION")
    settings.databaseEnabled = true
    // The web view's own identity unless this way says Chrome (see SignInRenderMode).
    if (identity != null) {
        if (identity != SignInIdentity.WEB_VIEW) settings.userAgentString = signInUserAgent(identity, settings.userAgentString)
        if (identity == SignInIdentity.CHROME_COMPUTER) {
            // A computer page is drawn to fit the screen; let the user zoom in to type.
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
        }
    } else if (!mode.webViewIdentity) {
        settings.userAgentString = XWebUserAgent.build(settings.userAgentString)
    }
    lastSignInUserAgent = settings.userAgentString
    settings.javaScriptCanOpenWindowsAutomatically = false
    settings.setSupportMultipleWindows(false)
    settings.loadWithOverviewMode = true
    settings.useWideViewPort = true
    settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
    if (Build.VERSION.SDK_INT >= 33) {
        settings.isAlgorithmicDarkeningAllowed = false
    } else {
        @Suppress("DEPRECATION")
        settings.forceDark = android.webkit.WebSettings.FORCE_DARK_OFF
    }
    CookieManager.getInstance().setAcceptCookie(true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
    runCatching {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(web, SIGN_IN_PAGE_HELPERS, setOf("*"))
        }
    }
    runCatching {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
        }
    }
}

private const val SIGN_IN_PICTURE_WIDTH = 96
