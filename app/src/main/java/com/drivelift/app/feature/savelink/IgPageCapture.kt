package com.drivelift.app.feature.savelink

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Finds one post's media in what Instagram's own web page loaded while it showed that post.
 *
 * Why (owner's phone tests of preview.72 to preview.76, 13 and 14 December 2026): every query
 * DriveLift built itself was turned away ("gql 400", "gql post 400", "open gql 401 login",
 * "web info html") even right after a fresh sign-in, while the very same public reel played in a
 * plain browser with nobody signed in (checked from the cloud on 14 December 2026 for DghNllfApL5).
 * Instagram's web page sends query ids and page tokens that change without notice; a copy of them
 * goes stale. So DriveLift now opens the post page itself ([IgPageReader]) and lets Instagram's own
 * page ask for the post. [captureScript] hands every answer and every embedded data block that names
 * the post back to the app, and [find] picks the post out of them.
 *
 * Nothing here runs on any other site: the script is added only for https://www.instagram.com and
 * the page messages are taken only from that origin.
 */
object IgPageCapture {
    /** The longest piece of page text read; Instagram's post answers are a few hundred kilobytes. */
    const val MAX_TEXT = 6_000_000

    /** The name the page uses to hand text back to the app. */
    const val CHANNEL = "DriveLiftIgPage"

    private val SAFE_CODE = Regex("^[A-Za-z0-9_-]{5,64}$")

    /**
     * The script Instagram's page runs before its own code: it keeps a copy of every fetch and
     * XMLHttpRequest answer, and every JSON data block in the page, that names [code] and a picture
     * or video list, and posts it to [CHANNEL]. It changes nothing the page sends.
     */
    fun captureScript(code: String): String {
        require(SAFE_CODE.matches(code)) { "not a post code" }
        return """
(function(){
  if (window.__driveLiftIg) return; window.__driveLiftIg = true;
  var code = '$code';
  var seen = {};
  function hand(t){
    try {
      if (typeof t !== 'string' || t.length === 0 || t.length > $MAX_TEXT) return;
      if (t.indexOf(code) < 0) return;
      if (t.indexOf('video_versions') < 0 && t.indexOf('image_versions2') < 0 && t.indexOf('display_url') < 0 && t.indexOf('video_url') < 0) return;
      var key = t.length + ':' + t.slice(0, 64);
      if (seen[key]) return; seen[key] = true;
      if (window.$CHANNEL && window.$CHANNEL.postMessage) window.$CHANNEL.postMessage(t);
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
  document.addEventListener('DOMContentLoaded', scan);
  window.addEventListener('load', scan);
  setTimeout(scan, 4000);
})();
""".trimIndent()
    }

    /**
     * The post [code] in one piece of page text, as an answer [IgModel.parse] reads, or null when
     * the text does not carry it. Instagram's answers can start with `for (;;);`.
     */
    fun find(text: String, code: String, signedIn: Boolean): IgResolution.Found? {
        if (text.length > MAX_TEXT || !text.contains(code)) return null
        val json = text.trimStart().removePrefix("for (;;);").trimStart()
        val root: Any = try {
            if (json.startsWith("[")) JSONArray(json) else JSONObject(json)
        } catch (e: JSONException) {
            return null
        }
        val post = findPost(root, code, depth = 0) ?: return null
        return IgModel.parse(post.toString(), signedIn) as? IgResolution.Found
    }

    /** The first found post in [texts], in the order the page handed them over. */
    fun findIn(texts: List<String>, code: String, signedIn: Boolean): IgResolution.Found? =
        texts.firstNotNullOfOrNull { find(it, code, signedIn) }

    /**
     * Walks the JSON for the post: an app-style item (`code` with `video_versions`,
     * `image_versions2` or `carousel_media`) comes back as `{"items":[item]}`, a web-style node
     * (`shortcode` with `display_url`, `video_url` or children) as `{"data":{"xdt_shortcode_media":node}}`.
     */
    private fun findPost(value: Any?, code: String, depth: Int): JSONObject? {
        if (depth > 64) return null
        when (value) {
            is JSONObject -> {
                if (value.optString("code") == code &&
                    (value.has("video_versions") || value.has("image_versions2") || value.has("carousel_media")) &&
                    appItemComplete(value)
                ) {
                    return JSONObject().put("items", JSONArray().put(value))
                }
                if (value.optString("shortcode") == code &&
                    (value.has("display_url") || value.has("video_url") || value.has("edge_sidecar_to_children")) &&
                    webNodeComplete(value)
                ) {
                    return JSONObject().put("data", JSONObject().put("xdt_shortcode_media", value))
                }
                val keys = value.keys()
                while (keys.hasNext()) {
                    findPost(value.opt(keys.next()), code, depth + 1)?.let { return it }
                }
            }
            is JSONArray -> for (i in 0 until value.length()) {
                findPost(value.opt(i), code, depth + 1)?.let { return it }
            }
        }
        return null
    }

    /**
     * A post is taken only once every part of it can be saved: a video, or video carousel slide,
     * must already list its video files (else a reel is saved as its cover), and every carousel
     * slide must list a picture or video file (else a slide still loading is silently left out).
     * Until then the page keeps loading (Codex review).
     */
    private fun appItemComplete(item: JSONObject): Boolean {
        val children = item.optJSONArray("carousel_media")
        if (children == null || children.length() == 0) {
            return !appIsVideo(item) || hasUrl(item.optJSONArray("video_versions"), "url")
        }
        for (i in 0 until children.length()) {
            val child = children.optJSONObject(i) ?: return false
            if (!appChildUsable(child)) return false
        }
        return true
    }

    private fun appChildUsable(child: JSONObject): Boolean {
        if (hasUrl(child.optJSONArray("video_versions"), "url")) return true
        if (appIsVideo(child)) return false
        return hasUrl(child.optJSONObject("image_versions2")?.optJSONArray("candidates"), "url")
    }

    private fun appIsVideo(item: JSONObject): Boolean =
        item.optInt("media_type") == 2 || item.optString("product_type") == "clips" || item.has("video_duration")

    /** True when [list] has an entry whose [key] is a web address. */
    private fun hasUrl(list: JSONArray?, key: String): Boolean {
        if (list == null) return false
        for (i in 0 until list.length()) {
            if (isWeb(list.optJSONObject(i)?.optString(key))) return true
        }
        return false
    }

    private fun isWeb(text: String?): Boolean = text != null && text.startsWith("http", ignoreCase = true)

    /** The same for a web-style node: a video needs its `video_url`, every slide a file. */
    private fun webNodeComplete(node: JSONObject): Boolean {
        val edges = node.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges")
        if (edges == null || edges.length() == 0) {
            return !node.optBoolean("is_video") || isWeb(node.optString("video_url"))
        }
        for (i in 0 until edges.length()) {
            val child = edges.optJSONObject(i)?.optJSONObject("node") ?: return false
            if (!webChildUsable(child)) return false
        }
        return true
    }

    private fun webChildUsable(child: JSONObject): Boolean {
        if (child.optBoolean("is_video")) return isWeb(child.optString("video_url"))
        return isWeb(child.optString("display_url")) || hasUrl(child.optJSONArray("display_resources"), "src")
    }

    /** Only Instagram's own web host may hand text over or be shown. */
    fun isPageHost(host: String?): Boolean = host.equals("www.instagram.com", ignoreCase = true) ||
        host.equals("instagram.com", ignoreCase = true)

    /**
     * The `name=value` pairs of a saved sign-in, for the page's cookie jar. Odd pairs are skipped.
     * Later pairs with the same name win, so the session cookies, which come last, are the ones kept.
     */
    fun cookiePairs(session: IgCookies): List<Pair<String, String>> {
        val pairs = LinkedHashMap<String, String>()
        val all = buildList {
            if (session.browserCookies.isNotBlank()) addAll(session.browserCookies.split(';'))
            add("${IgSessionStore.CSRF_COOKIE}=${session.csrfToken}")
            if (session.userId.isNotBlank()) add("${IgSessionStore.USER_COOKIE}=${session.userId}")
            add("${IgSessionStore.SESSION_COOKIE}=${session.sessionId}")
        }
        for (part in all) {
            val index = part.indexOf('=')
            if (index <= 0) continue
            val name = part.substring(0, index).trim()
            val value = part.substring(index + 1).trim()
            if (!COOKIE_NAME.matches(name) || value.isEmpty() || value.any { it == ';' || it == '\n' || it == '\r' }) continue
            pairs.remove(name)
            pairs[name] = value
        }
        return pairs.map { it.key to it.value }
    }

    private val COOKIE_NAME = Regex("^[A-Za-z0-9_\\-]{1,64}$")
}
