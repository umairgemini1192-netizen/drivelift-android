package com.drivelift.app.feature.savelink

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.http.SslError
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.drivelift.app.R

/**
 * A sign-in site on a plain screen of its own: an ordinary Android screen holding only a Close
 * button, the grey status line and the site's page in a plain web view, with none of the app's own
 * drawing around it.
 *
 * Phone test of preview.71 (13 December 2026, Pixel 8 Pro, WebView 159): inside the app's screen
 * both sign-in forms were on the page and shown by the page's own styles, yet the screen stayed
 * white. This screen is the second way [SignInWebView] tries ([SignInRenderMode.OWN_PAGE]). It reads
 * only whether the site's session cookies are there, then closes; the app reads the session from
 * the shared cookies. Closing without a session hands its last status line back, so the app's
 * screen can show it with Retry.
 */
class SignInPlainActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var finished = false

    private var step = "opening"
    private var host: String? = null
    private var probe: SignInProbe? = null
    private var screen = SignInScreenState.NOT_CHECKED
    private var screenColour: Int? = null
    private var webViewDrew = SignInScreenState.NOT_CHECKED
    private var webViewColour: Int? = null
    private var identity: SignInIdentity? = null
    private var scriptErrors = 0
    private var firstScriptError: String? = null
    private var lastScriptError: String? = null
    private var blankFor = 0L
    private var tick = 0
    private val webViewVersion by lazy {
        runCatching { WebView.getCurrentWebViewPackage()?.versionName?.substringBefore(' ') }.getOrNull()
    }

    private lateinit var site: SignInSite
    private lateinit var hasSession: (String?) -> Boolean
    private lateinit var status: TextView
    private lateinit var hint: TextView
    private lateinit var passkeyRow: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val found = signInSiteForTag(intent.getStringExtra(EXTRA_SITE))
        if (found == null) {
            finish()
            return
        }
        site = found.first
        hasSession = found.second
        val attempt = intent.getIntExtra(EXTRA_ATTEMPT, 0)

        val dark = ContextCompat.getColor(this, R.color.window_background)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(dark)
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(4), dp(16), 0)
        }
        bar.addView(
            Button(this).apply {
                text = "Close"
                minimumHeight = dp(48)
                tag = "${site.tag}-plain-close"
                setOnClickListener { closeWithoutSession() }
            },
        )
        bar.addView(
            TextView(this).apply {
                text = "Sign in to ${site.name}"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setPadding(dp(12), 0, 0, 0)
            },
        )
        root.addView(bar)
        status = TextView(this).apply {
            setTextColor(Color.LTGRAY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(16), dp(2), dp(16), dp(4))
            tag = "${site.tag}-plain-status"
        }
        root.addView(status)
        hint = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(16), 0, dp(16), dp(6))
            text = "Nothing showed. Tap Close, then Retry to open it another way."
            visibility = android.view.View.GONE
        }
        root.addView(hint)
        // Shown while the page asks for a passkey (preview.78): the text, then the button under it.
        passkeyRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(6))
            visibility = android.view.View.GONE
            tag = "${site.tag}-plain-passkey"
            addView(
                TextView(this@SignInPlainActivity).apply {
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    text = "${site.name} is asking for a passkey, which can't work inside DriveLift. " +
                        "Tap Password page to start again on ${site.name}'s password form."
                },
            )
            addView(
                Button(this@SignInPlainActivity).apply {
                    text = "Password page"
                    minimumHeight = dp(48)
                    tag = "${site.tag}-plain-password-page"
                    setOnClickListener { closeForPasswordPage() }
                },
            )
        }
        root.addView(passkeyRow)

        val view = WebView(this)
        web = view
        identity = site.identity(attempt)
        configureSignInWebView(view, SignInRenderMode.OWN_PAGE, identity)
        view.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    scriptErrors++
                    val text = signInScriptError(message.message(), message.sourceId(), message.lineNumber())
                    if (firstScriptError == null) firstScriptError = text
                    lastScriptError = text
                    Log.i(LOG_TAG, "${site.tag} own page script error: $text")
                    showStatus()
                }
                return true
            }
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (signInNavigation(url, request.isForMainFrame, site.isOwnAddress, site.holdFrames) == SignInNavigation.ALLOW) return false
                note("kept the page from leaving for ${signInShortAddress(url)}")
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                view.evaluateJavascript(SIGN_IN_PAGE_HELPERS, null)
                host = signInHost(url)
                note("page started")
            }

            override fun onPageCommitVisible(view: WebView, url: String?) = note("page drawn")

            override fun onPageFinished(view: WebView, url: String?) {
                host = signInHost(url) ?: host
                note("page finished")
                checkSession()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = checkSession()

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                if (request.isForMainFrame) note("error ${error.errorCode}")
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                if (request.isForMainFrame && errorResponse.statusCode >= 400) note("HTTP ${errorResponse.statusCode}")
            }

            // A certificate problem is never clicked through: the page is refused.
            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                note("certificate refused")
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                note(if (detail.didCrash()) "drawing process crashed" else "drawing process stopped by Android")
                web = null
                closeWithoutSession()
                return true
            }
        }
        root.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // The screen reaches under the status bar, navigation bar, keyboard and cut-out: keep clear of all of them.
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime() or WindowInsetsCompat.Type.displayCutout(),
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val page = web
                    if (page != null && page.canGoBack()) page.goBack() else closeWithoutSession()
                }
            },
        )
        showStatus()
        view.loadUrl(site.entryUrl(attempt))
        handler.postDelayed(watch, CHECK_EVERY_MS)
    }

    /** Every second: the session cookies, what the page holds, what the screen and the web view show. */
    private val watch = object : Runnable {
        override fun run() {
            if (finished) return
            checkSession()
            val view = web ?: return
            view.evaluateJavascript(SIGN_IN_RENDER_PROBE) { answer ->
                parseSignInRenderProbe(answer)?.let { probe = it }
                showPasskeyRow(probe?.passkeyScreen == true)
                showStatus()
            }
            checkSignInScreen(view) { result, colour ->
                if (result != SignInScreenState.UNREADABLE) {
                    screen = result
                    screenColour = colour
                    showStatus()
                }
            }
            if (tick++ % 2 == 0 && screen != SignInScreenState.VISIBLE) {
                val (drew, colour) = checkSignInWebViewDrawing(view)
                webViewDrew = drew
                webViewColour = colour
            }
            blankFor = if (screen == SignInScreenState.VISIBLE) 0L else blankFor + CHECK_EVERY_MS
            if (signInWatchdogFires(blankFor, screen == SignInScreenState.VISIBLE, failed = false) && hint.visibility != android.view.View.VISIBLE) {
                hint.visibility = android.view.View.VISIBLE
                note("nothing showed for ${blankFor / 1000} s")
            } else if (screen == SignInScreenState.VISIBLE && hint.visibility == android.view.View.VISIBLE) {
                hint.visibility = android.view.View.GONE
            }
            showStatus()
            handler.postDelayed(this, CHECK_EVERY_MS)
        }
    }

    private fun note(what: String) {
        step = what
        Log.i(LOG_TAG, "${site.tag} own page: $what (${host ?: "-"}, ${screen.label})")
        showStatus()
    }

    private fun statusLine(): String {
        val view = web
        return signInStatusLine(
            step, host, view?.width ?: 0, view?.height ?: 0, probe, screen, SignInRenderMode.OWN_PAGE, webViewVersion,
            scriptErrors, lastScriptError, firstScriptError, signInColourName(screenColour), webViewDrew, signInColourName(webViewColour),
            identity,
        )
    }

    private fun showStatus() {
        if (::status.isInitialized) status.text = statusLine()
    }

    private fun checkSession() {
        if (finished) return
        if (hasSession(CookieManager.getInstance().getCookie(site.cookieUrl))) {
            finished = true
            setResult(RESULT_OK)
            finish()
        }
    }

    internal fun showPasskeyRow(show: Boolean) {
        if (!::passkeyRow.isInitialized) return
        passkeyRow.visibility = if (show) android.view.View.VISIBLE else android.view.View.GONE
    }

    /** Back to the sign-in screen, which opens the next way, clean. */
    private fun closeForPasswordPage() {
        if (finished) return
        finished = true
        setResult(
            RESULT_CANCELED,
            Intent().putExtra(EXTRA_STATUS, statusLine()).putExtra(EXTRA_PASSWORD_PAGE, true),
        )
        finish()
    }

    private fun closeWithoutSession() {
        if (finished) return
        finished = true
        setResult(
            RESULT_CANCELED,
            Intent().putExtra(EXTRA_STATUS, statusLine()).putExtra(EXTRA_BLANK, screen == SignInScreenState.BLANK),
        )
        finish()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        web?.destroy()
        web = null
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_SITE = "com.drivelift.app.signin.SITE"
        const val EXTRA_ATTEMPT = "com.drivelift.app.signin.ATTEMPT"
        const val EXTRA_STATUS = "com.drivelift.app.signin.STATUS"
        const val EXTRA_BLANK = "com.drivelift.app.signin.BLANK"
        const val EXTRA_PASSWORD_PAGE = "com.drivelift.app.signin.PASSWORD_PAGE"
        private const val LOG_TAG = "DriveLiftSignIn"
        private const val CHECK_EVERY_MS = 1_000L
    }
}

/** The sign-in sites that can open on their own screen, with how to tell their session is there. */
fun signInSiteForTag(tag: String?): Pair<SignInSite, (String?) -> Boolean>? = when (tag) {
    X_SIGN_IN_SITE.tag -> X_SIGN_IN_SITE to { header: String? -> XSessionStore.fromCookieHeader(header) != null }
    IG_SIGN_IN_SITE.tag -> IG_SIGN_IN_SITE to { header: String? -> IgSessionStore.fromCookieHeader(header) != null }
    FB_SIGN_IN_SITE.tag -> FB_SIGN_IN_SITE to { header: String? -> FbSessionStore.fromCookieHeader(header) != null }
    else -> null
}

/** Opens [site]'s sign-in on its own screen, on the sign-in address for [attempt]. */
fun signInPlainIntent(context: Context, site: SignInSite, attempt: Int): Intent =
    Intent(context, SignInPlainActivity::class.java)
        .putExtra(SignInPlainActivity.EXTRA_SITE, site.tag)
        .putExtra(SignInPlainActivity.EXTRA_ATTEMPT, attempt)
