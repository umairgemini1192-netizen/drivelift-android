package com.drivelift.app.feature.savelink

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import kotlin.coroutines.resume

/**
 * Opens one Instagram post page in a web view nobody sees and lets Instagram's own page load the
 * post, then reads the post's files from what the page received ([IgPageCapture]). This is how a
 * browser sees the post, so it keeps working when Instagram changes its query ids or tokens.
 *
 * Signed in, the sealed session ([IgCookies]) is put in the web view's cookie jar for
 * www.instagram.com only for this one load and the jar is wiped afterwards, as after a sign-in
 * ([clearSignInWebCookies]). The page may not leave Instagram: any other address is refused.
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
        val signedIn = session != null
        return withContext(Dispatchers.Main) {
            var web: WebView? = null
            try {
                val view = newWebView(code, session, userAgent, texts)
                web = view
                view.loadUrl(IgModel.canonical(code))
                val found = withTimeoutOrNull(timeoutMs) { awaitPost(texts, code, signedIn) }
                if (found != null) Outcome.Found(found)
                else Outcome.Missed(if (texts.isEmpty()) "page nothing" else "page no post")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                Outcome.Missed("page error")
            } finally {
                web?.let {
                    it.stopLoading()
                    it.destroy()
                }
                if (session != null) clearSignInWebCookies()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun newWebView(code: String, session: IgCookies?, userAgent: String?, texts: MutableList<String>): WebView {
        val manager = CookieManager.getInstance()
        manager.setAcceptCookie(true)
        if (session != null) {
            awaitRemoved(manager)
            IgPageCapture.cookiePairs(session).forEach { (name, value) ->
                manager.setCookie(PAGE_ORIGIN, "$name=$value; Domain=.instagram.com; Path=/; Secure")
            }
            manager.flush()
        }
        val web = WebView(context.applicationContext)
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
    private suspend fun awaitPost(texts: MutableList<String>, code: String, signedIn: Boolean): IgResolution.Found {
        var checked = 0
        while (true) {
            val fresh = synchronized(texts) { texts.drop(checked) }
            checked += fresh.size
            withContext(Dispatchers.Default) { IgPageCapture.findIn(fresh, code, signedIn) }?.let { return it }
            delay(POLL_MS)
        }
    }

    companion object {
        const val PAGE_ORIGIN = "https://www.instagram.com"
        const val TIMEOUT_MS = 25_000L
        private const val POLL_MS = 400L
        private const val MAX_TEXTS = 60
        private const val PAGE_WIDTH = 1080
        private const val PAGE_HEIGHT = 2340
    }
}
