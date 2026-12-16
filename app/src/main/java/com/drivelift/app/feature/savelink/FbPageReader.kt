package com.drivelift.app.feature.savelink

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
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
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

/**
 * Opens one Facebook post page in a web view nobody sees, lets Facebook's own page load the post,
 * and reads the post's files from what the page received ([FbPageCapture]). This is how a browser
 * sees the post, built the same way as the Instagram reader ([IgPageReader]), which fixed
 * Instagram saves on preview.77.
 *
 * Signed in, the sealed sign-in ([FbCookies]) goes into a cookie jar of the reader's own (a
 * separate web view profile, [READER_PROFILE]) for this one load, and that jar is wiped afterwards.
 * The app's shared jar, which the sign-in screens use, is never touched. A web view too old for
 * profiles reads the page signed out and leaves every jar alone. The page may not leave Facebook:
 * any other address is refused, and a turn to Facebook's log-in page ends the read.
 */
class FbPageReader(private val context: Context) {
    /** What one page load came to: the post, or a short secret-free code for the failure list. */
    sealed interface Outcome {
        data class Found(val result: FbResolution.Found) : Outcome
        data class Missed(val code: String, val login: Boolean = false) : Outcome
    }

    /**
     * Reads the post at [link]. The page goes out under a computer Chrome's name by default:
     * Facebook's computer page carries the post's data as JSON, and its HD video file.
     */
    suspend fun read(
        link: String,
        session: FbCookies?,
        userAgent: String? = SIGN_IN_COMPUTER_USER_AGENT,
        timeoutMs: Long = TIMEOUT_MS,
    ): Outcome {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) return Outcome.Missed("page old web view")
        val address = FbModel.canonical(link)
        if (!FbModel.isPostLink(address)) return Outcome.Missed("page link")
        // A share link (`/share/v/…`, fb.watch) names its post only once Facebook redirects it
        // (owner's test link, 16 December 2026: /share/v/… opened /reel/ID/), so the ids follow the page.
        val ids = PostIds(AtomicReference(FbModel.videoId(address)), AtomicReference(FbModel.photoId(address)))
        val texts = Collections.synchronizedList(ArrayList<String>())
        val ownJar = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        // Without a jar of its own the reader goes signed out: a public post still loads.
        val pageSession = if (ownJar) session else null
        return withContext(Dispatchers.Main) {
            var web: WebView? = null
            var jar: CookieManager? = null
            // Set when Android stops or loses the page's drawing process; the read then ends as missed.
            val gone = AtomicBoolean(false)
            // Set when Facebook sends the page to its log-in or security check page.
            val login = AtomicBoolean(false)
            try {
                jar = if (ownJar) ProfileStore.getInstance().getOrCreateProfile(READER_PROFILE).cookieManager else null
                val view = newWebView(pageSession, userAgent, texts, jar, gone, login, ids)
                web = view
                view.loadUrl(address)
                val found = withTimeoutOrNull(timeoutMs) { awaitPost(texts, ids, gone, login) }
                    ?: snapshot(texts).takeUnless { FbPageCapture.isDone(it) }?.let { sofar ->
                        // Out of time before the page said it was done: what it sent so far, pictures included.
                        withContext(Dispatchers.Default) { FbPageCapture.findIn(sofar, ids.video.get(), ids.photo.get(), done = true) }
                    }
                when {
                    found != null -> Outcome.Found(found)
                    login.get() -> Outcome.Missed("page login", login = true)
                    gone.get() -> Outcome.Missed("page renderer gone")
                    else -> Outcome.Missed(if (texts.isEmpty()) "page nothing" else "page no media")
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

    /** The post's video and photo ids, as the page's address says them so far. */
    private class PostIds(val video: AtomicReference<String?>, val photo: AtomicReference<String?>) {
        fun follow(url: String?) {
            val address = url ?: return
            FbModel.videoId(address)?.let { video.set(it) }
            FbModel.photoId(address)?.let { photo.set(it) }
        }
    }

    private fun snapshot(texts: MutableList<String>): List<String> = synchronized(texts) { texts.toList() }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun newWebView(
        session: FbCookies?,
        userAgent: String?,
        texts: MutableList<String>,
        jar: CookieManager?,
        gone: AtomicBoolean,
        login: AtomicBoolean,
        ids: PostIds,
    ): WebView {
        if (jar != null) {
            jar.setAcceptCookie(true)
            awaitRemoved(jar)
            if (session != null) {
                FbSessionStore.cookiePairs(session).forEach { (name, value) ->
                    jar.setCookie(PAGE_ORIGIN, "$name=$value; Domain=.facebook.com; Path=/; Secure")
                }
            }
            jar.flush()
        }
        val web = WebView(context.applicationContext)
        // The profile is set before anything else touches the web view, so it never uses the shared jar.
        if (jar != null) WebViewCompat.setProfile(web, READER_PROFILE)
        // Never shown, but given a phone-sized page so Facebook lays out and loads the post.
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
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.isForMainFrame && FbModel.isLoginAddress(request.url.toString())) {
                    login.set(true)
                    return true
                }
                val allowed = request.url.scheme == "https" && FbPageCapture.isPageHost(request.url.host)
                if (allowed && request.isForMainFrame) ids.follow(request.url.toString())
                return !allowed
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (FbModel.isLoginAddress(url)) {
                    login.set(true)
                    view.stopLoading()
                } else if (FbPageCapture.isPageHost(runCatching { Uri.parse(url.orEmpty()).host }.getOrNull())) {
                    ids.follow(url)
                }
            }

            // Without this, Android ends the whole app when the hidden page's drawing process dies.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                gone.set(true)
                return true
            }
        }
        WebViewCompat.addDocumentStartJavaScript(web, FbPageCapture.captureScript(), FbPageCapture.PAGE_ORIGINS)
        WebViewCompat.addWebMessageListener(web, FbPageCapture.CHANNEL, FbPageCapture.PAGE_ORIGINS) { _, message, sourceOrigin, isMainFrame, _ ->
            val host = runCatching { Uri.parse(sourceOrigin.toString()).host }.getOrNull()
            val text = message.data
            if (isMainFrame && FbPageCapture.isPageHost(host) && text != null && text.length <= FbPageCapture.MAX_TEXT &&
                (texts.size < MAX_TEXTS || text == FbPageCapture.DONE)
            ) {
                texts += text
            }
        }
        return web
    }

    private suspend fun awaitRemoved(manager: CookieManager) {
        suspendCancellableCoroutine { cont -> manager.removeAllCookies { if (cont.isActive) cont.resume(Unit) } }
    }

    /**
     * Checks the page texts as they come until they carry the post: a video at once, pictures only
     * once the page has said it is done, so a video post is not saved as its cover picture.
     */
    private suspend fun awaitPost(
        texts: MutableList<String>,
        ids: PostIds,
        gone: AtomicBoolean,
        login: AtomicBoolean,
    ): FbResolution.Found? {
        var checked = 0
        while (true) {
            val now = snapshot(texts)
            if (FbPageCapture.isDone(now)) {
                // Everything the page sent, now that pictures may be taken too.
                return withContext(Dispatchers.Default) { FbPageCapture.findIn(now, ids.video.get(), ids.photo.get(), done = true) }
            }
            // Until then only the texts not yet looked at, for a video.
            val fresh = now.drop(checked)
            checked = now.size
            if (fresh.isNotEmpty()) {
                withContext(Dispatchers.Default) { FbPageCapture.findIn(fresh, ids.video.get(), ids.photo.get(), done = false) }?.let { return it }
            }
            if (gone.get() || login.get()) return null
            delay(POLL_MS)
        }
    }

    companion object {
        const val PAGE_ORIGIN = "https://www.facebook.com"
        /** The reader's own web view profile, with its own cookie jar and storage. */
        const val READER_PROFILE = "drivelift-fb-reader"
        const val TIMEOUT_MS = 25_000L
        private const val POLL_MS = 400L
        private const val MAX_TEXTS = 60
        private const val PAGE_WIDTH = 1080
        private const val PAGE_HEIGHT = 2340
    }
}
