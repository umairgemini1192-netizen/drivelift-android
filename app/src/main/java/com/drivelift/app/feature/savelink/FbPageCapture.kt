package com.drivelift.app.feature.savelink

/**
 * Finds one Facebook post's files in what Facebook's own web page loaded while it showed that post.
 *
 * Why (owner's preview.80 test, 16 December 2026): signed in, saving a Facebook post failed with
 * "desktop no media, phone no media". DriveLift had read the post page outside a browser, with only
 * the two session cookies, and that page held no video or photo. Instagram did the same until
 * preview.77, and was fixed by letting its own page load the post in a web view nobody sees
 * ([IgPageReader]). Facebook gets the same reader ([FbPageReader]): [captureScript] hands back every
 * answer and every JSON data block the page receives that names a video file or a photo, plus the
 * page's Open Graph tags once it has loaded, and a done mark a few seconds after the page loads.
 *
 * Nothing here runs on any other site: the script is added only for Facebook's own web hosts and
 * page messages are taken only from them.
 */
object FbPageCapture {
    /** The longest piece of page text read; Facebook's post answers are up to a few megabytes. */
    const val MAX_TEXT = 6_000_000

    /** The name the page uses to hand text back to the app. */
    const val CHANNEL = "DriveLiftFbPage"

    /** Sent once the page has loaded and been looked through: a photo can be taken from then on. */
    const val DONE = "__drivelift_fb_done__"

    /** The page origins the script runs on and texts are taken from. */
    val PAGE_ORIGINS = setOf("https://www.facebook.com", "https://m.facebook.com", "https://web.facebook.com")

    /** Words one of which a page text must hold to be handed over. */
    private val MARKERS = listOf(
        "browser_native_hd_url", "browser_native_sd_url", "playable_url", "progressive_url",
        "hd_src", "sd_src", "viewer_image", "photo_image", "\"__typename\":\"Photo\"",
    )

    /**
     * The script Facebook's page runs before its own code. It keeps a copy of every fetch and
     * XMLHttpRequest answer, and every JSON data block in the page, that names a video file or a
     * photo, and posts it to [CHANNEL]; after the page loads it also posts the page's Open Graph
     * tags, and four seconds later [DONE]. It changes nothing the page sends.
     */
    fun captureScript(): String {
        val markers = MARKERS.joinToString(",") { "'$it'" }
        return """
(function(){
  if (window.__driveLiftFb) return; window.__driveLiftFb = true;
  var marks = [$markers];
  var seen = {};
  function post(t){ try { if (window.$CHANNEL && window.$CHANNEL.postMessage) window.$CHANNEL.postMessage(t); } catch (e) {} }
  function hand(t){
    try {
      if (typeof t !== 'string' || t.length === 0 || t.length > $MAX_TEXT) return;
      var hit = false;
      for (var i = 0; i < marks.length; i++) { if (t.indexOf(marks[i]) >= 0) { hit = true; break; } }
      if (!hit) return;
      var h = 2166136261;
      for (var j = 0; j < t.length; j++) { h ^= t.charCodeAt(j); h = Math.imul(h, 16777619) >>> 0; }
      var key = t.length + ':' + h;
      if (seen[key]) return; seen[key] = true;
      post(t);
    } catch (e) {}
  }
  var f = window.fetch;
  if (f) {
    window.fetch = function(){
      return f.apply(this, arguments).then(function(r){
        try { r.clone().text().then(hand, function(){}); } catch (e) {}
        return r;
      });
    };
  }
  var send = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.send = function(){
    try {
      this.addEventListener('load', function(){
        try { if (this.responseType === '' || this.responseType === 'text') hand(this.responseText); } catch (e) {}
      });
    } catch (e) {}
    return send.apply(this, arguments);
  };
  function scan(){
    try {
      var s = document.querySelectorAll('script[type="application/json"]');
      for (var i = 0; i < s.length; i++) hand(s[i].textContent);
    } catch (e) {}
  }
  function tags(){
    try {
      var m = document.querySelectorAll('meta[property^="og:"]');
      var out = '';
      for (var i = 0; i < m.length; i++) out += m[i].outerHTML;
      if (out.length > 0 && out.length < 100000) post('<og>' + out);
    } catch (e) {}
  }
  document.addEventListener('DOMContentLoaded', scan);
  window.addEventListener('load', function(){ scan(); tags(); setTimeout(function(){ scan(); post('$DONE'); }, 4000); });
})();
""".trimIndent()
    }

    /**
     * What the page texts so far come to. Before [done] only an HD video is taken (the one named
     * [videoId] where the page holds several): a smaller file may come first and the HD one later
     * (Codex review). Once [done], the best video across every text, then pictures, so a video post
     * still loading is never saved as its cover picture. A photo link ([photoId] without [videoId])
     * never takes a video.
     */
    fun findIn(texts: List<String>, videoId: String?, photoId: String?, done: Boolean): FbResolution.Found? {
        val data = texts.filter { it != DONE }
        val videos = data.filterNot { it.startsWith(OG_PREFIX) }
        // A photo link is a picture post: a video the page loads beside it (a suggestion, say) is
        // never searched for, so it can't be saved in the photo's place (Codex review).
        val photoLink = videoId == null && photoId != null
        val named = when {
            photoLink -> emptyList()
            videoId == null -> videos
            else -> videos.filter { it.contains("\"$videoId\"") }
        }
        for (text in named) FbModel.hdVideoIn(text, videoId)?.let { return FbResolution.Found(listOf(it)) }
        if (!done) return null
        for (text in named) FbModel.videoIn(text, videoId)?.let { return FbResolution.Found(listOf(it)) }
        // The page's own Open Graph tags describe the post the page shows. Video data that never
        // names the linked reel is not taken: it may be another reel's (Codex review).
        val og = data.filter { it.startsWith(OG_PREFIX) }.joinToString("")
        if (og.isNotEmpty() && !photoLink) FbModel.videoIn(og, null)?.let { return FbResolution.Found(listOf(it)) }
        // A reel or video link is never saved as its cover picture.
        if (videoId != null) return null
        // Pictures come from every text the page sent, not the first with any (Codex review): a
        // photo link takes its own photo wherever it arrived; otherwise every large picture, once each.
        // A photo link never falls back to other photos the page loaded: when no text names its photo,
        // only the page's own Open Graph tags may stand in for it (Codex review).
        val sources = if (photoId != null) videos.filter { it.contains("\"id\":\"$photoId\"") } else videos
        val pictures = LinkedHashMap<String, FbMedia>()
        for (text in sources) {
            for (picture in FbModel.picturesIn(text, photoId)) {
                // The same picture may come in several sizes across answers: keep the largest (Codex review).
                val key = picture.url.substringBefore('?')
                val known = pictures[key]
                if (known == null || picture.width.toLong() * picture.height > known.width.toLong() * known.height) pictures[key] = picture
            }
        }
        if (pictures.isNotEmpty()) return FbResolution.Found(pictures.values.take(MAX_PICTURES))
        if (og.isNotEmpty()) FbModel.picturesIn(og).takeIf { it.isNotEmpty() }?.let { return FbResolution.Found(it) }
        return null
    }

    /** Whether the page has said it is done looking. */
    fun isDone(texts: List<String>): Boolean = texts.contains(DONE)

    /** Only Facebook's own web hosts may hand text over or be shown. */
    fun isPageHost(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return h == "facebook.com" || h.endsWith(".facebook.com")
    }

    private const val OG_PREFIX = "<og>"
    private const val MAX_PICTURES = 30
}
