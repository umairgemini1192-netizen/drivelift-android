package com.drivelift.app.feature.savelink

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Opens one Instagram post page in a web view nobody sees and lets Instagram's own page load the
 * post, then reads the post's files from what the page received ([IgPageCapture]). This is how a
 * browser sees the post, so it keeps working when Instagram changes its query ids or tokens.
 *
 * Signed in, the sealed session ([IgCookies]) goes into a cookie jar of the reader's own (a
 * separate web view profile, [READER_PROFILE]) for this one load, and that jar is wiped afterwards.
 * The app's shared jar, which the sign-in screens for X, Facebook and Instagram use, is never
 * touched (Codex review: a background save must not wipe a sign-in in progress, nor the other way
 * round). A web view too old for profiles reads the page signed out and leaves every jar alone.
 * The page may not leave Instagram: any other address is refused.
 */
class IgPageReader(private val context: Context) {
    /** What one page load came to: the post, or a short secret-free code for the failure list. */
    sealed interface Outcome {
        data class Found(val result: IgResolution.Found) : Outcome
        data class Missed(val code: String) : Outcome
    }

    suspend fun read(code: String, session: IgCookies?, userAgent: String?, timeoutMs: Long = TIMEOUT_MS): Outcome {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) return Outcome.Missed("page old web view")
        val texts = Collections.synchronizedList(ArrayList<String>())
        val ownJar = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        // Without a jar of its own the reader goes signed out: the post page is public.
        val pageSession = if (ownJar) session else null
        val signedIn = pageSession != null
        return withContext(Dispatchers.Main) {
            var web: WebView? = null
            var jar: CookieManager? = null
            // Set when Android stops or loses the page's drawing process; the read then ends as missed.
            val gone = AtomicBoolean(false)
            try {
                jar = if (ownJar) ProfileStore.getInstance().getOrCreateProfile(READER_PROFILE).cookieManager else null
                val view = newWebView(code, pageSession, userAgent, texts, jar, gone)
                web = view
                view.loadUrl(IgModel.canonical(code))
                val found = withTimeoutOrNull(timeoutMs) { awaitPost(texts, code, signedIn, gone) }
                when {
                    found != null -> Outcome.Found(found)
                    gone.get() -> Outcome.Missed("page renderer gone")
                    else -> Outcome.Missed(if (texts.isEmpty()) "page nothing" else "page no post")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                Outcome.Missed("page error")
            } finally {
                web?.let {
                    if (!gone.get()) runCatching { it.stopLoading() }
                    runCatching { it.destroy() }
                }
                // Only the reader's own jar is emptied; nothing it held outlives the load.
                jar?.let { runCatching { it.removeAllCookies(null); it.flush() } }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun newWebView(
        code: String,
        session: IgCookies?,
        userAgent: String?,
        texts: MutableList<String>,
        jar: CookieManager?,
        gone: AtomicBoolean,
    ): WebView {
        if (jar != null) {
            jar.setAcceptCookie(true)
            awaitRemoved(jar)
            if (session != null) {
                IgPageCapture.cookiePairs(session).forEach { (name, value) ->
                    jar.setCookie(PAGE_ORIGIN, "$name=$value; Domain=.instagram.com; Path=/; Secure")
                }
            }
            jar.flush()
        }
        val web = WebView(context.applicationContext)
        // The profile is set before anything else touches the web view, so it never uses the shared jar.
        if (jar != null) WebViewCompat.setProfile(web, READER_PROFILE)
        // Never shown, but given a phone-sized page so Instagram lays out and loads the post.
        web.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(PAGE_WIDTH, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(PAGE_HEIGHT, android.view.View.MeasureSpec.EXACTLY),
        )
        web.layout(0, 0, PAGE_WIDTH, PAGE_HEIGHT)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            blockNetworkImage = true
            mediaPlaybackRequiresUserGesture = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            val name = userAgent?.takeIf { it.isNotBlank() }
                ?: runCatching { XWebUserAgent.build(userAgentString) }.getOrNull()
            if (!name.isNullOrBlank()) userAgentString = name
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                !(request.url.scheme == "https" && IgPageCapture.isPageHost(request.url.host))

            // Without this, Android ends the whole app when the hidden page's drawing process dies.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                gone.set(true)
                return true
            }
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        ) return web
        WebViewCompat.addDocumentStartJavaScript(web, IgPageCapture.captureScript(code), setOf(PAGE_ORIGIN))
        WebViewCompat.addWebMessageListener(web, IgPageCapture.CHANNEL, setOf(PAGE_ORIGIN)) { _, message, sourceOrigin, isMainFrame, _ ->
            val host = runCatching { Uri.parse(sourceOrigin.toString()).host }.getOrNull()
            val text = message.data
            if (isMainFrame && IgPageCapture.isPageHost(host) && text != null && text.length <= IgPageCapture.MAX_TEXT && texts.size < MAX_TEXTS) {
                texts += text
            }
        }
        return web
    }

    private suspend fun awaitRemoved(manager: CookieManager) {
        suspendCancellableCoroutine { cont -> manager.removeAllCookies { if (cont.isActive) cont.resume(Unit) } }
    }

    /** Checks each new piece of page text until one carries the post. */
    private suspend fun awaitPost(
        texts: MutableList<String>,
        code: String,
        signedIn: Boolean,
        gone: AtomicBoolean,
    ): IgResolution.Found? {
        var checked = 0
        while (true) {
            val fresh = synchronized(texts) { texts.drop(checked) }
            checked += fresh.size
            withContext(Dispatchers.Default) { IgPageCapture.findIn(fresh, code, signedIn) }?.let { return it }
            if (gone.get()) return null
            delay(POLL_MS)
        }
    }

    companion object {
        const val PAGE_ORIGIN = "https://www.instagram.com"
        /** The reader's own web view profile, with its own cookie jar and storage. */
        const val READER_PROFILE = "drivelift-ig-reader"
        const val TIMEOUT_MS = 25_000L
        private const val POLL_MS = 400L
        private const val MAX_TEXTS = 60
        private const val PAGE_WIDTH = 1080
        private const val PAGE_HEIGHT = 2340
    }
}
