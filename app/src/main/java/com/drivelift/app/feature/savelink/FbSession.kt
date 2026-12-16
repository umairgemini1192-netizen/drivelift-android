package com.drivelift.app.feature.savelink

import android.content.Context
import android.util.Base64

/**
 * The Facebook sign-in DriveLift keeps: the session cookies (`c_user`, `xs`), and from preview.81
 * [browserCookies], the other cookies Facebook set on its sign-in page (its browser and device
 * cookies such as `datr`, `sb` and `fr`) as one cookie header, plus the browser name the sign-in
 * page went out under. Owner's preview.80 test (16 December 2026): signed in with only the two
 * session cookies, a post page read outside a browser had no video or photo in it. The same lesson
 * as Instagram's (preview.74): Facebook trusts a session only together with its browser's cookies.
 * A sign-in saved before preview.81 has no [browserCookies] and still works, as before.
 */
data class FbCookies(
    val userId: String,
    val xs: String,
    val browserCookies: String = "",
    val userAgent: String = "",
) {
    override fun toString(): String = "FbCookies(signed in, ${if (browserCookies.isBlank()) "old" else "full"} sign-in)"
}

/**
 * The saved Facebook sign-in, kept like the Instagram one: only the two session cookies, sealed by
 * [SecretBox] with a key that never leaves Android Keystore. DriveLift never sees the password
 * (the user signs in on Facebook's own page) and sends the session only to Facebook.
 */
class FbSessionStore(context: Context, private val box: SecretBox) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(cookies: FbCookies) {
        val lines = listOf(cookies.userId, cookies.xs, cookies.browserCookies, cookies.userAgent)
        val plain = lines.joinToString("\n") { it.replace("\n", "") }.toByteArray(Charsets.UTF_8)
        prefs.edit().putString(KEY, Base64.encodeToString(box.seal(plain), Base64.NO_WRAP)).apply()
    }

    /** The saved cookies, or null when signed out (or the saved copy cannot be opened). */
    fun load(): FbCookies? {
        val stored = prefs.getString(KEY, null) ?: return null
        val sealed = runCatching { Base64.decode(stored, Base64.NO_WRAP) }.getOrNull() ?: return null
        val plain = box.open(sealed) ?: return null
        val parts = String(plain, Charsets.UTF_8).split("\n")
        if (parts.size !in 2..4 || parts[0].isBlank() || parts[1].isBlank()) return null
        return FbCookies(parts[0], parts[1], parts.getOrNull(2).orEmpty(), parts.getOrNull(3).orEmpty())
    }

    fun isSignedIn(): Boolean = load() != null

    fun signOut() {
        prefs.edit().remove(KEY).apply()
    }

    companion object {
        const val PREFS = "drivelift-fb-session"
        const val KEY = "fb-session"
        const val USER_COOKIE = "c_user"
        const val SESSION_COOKIE = "xs"

        private val NAME = Regex("^[A-Za-z0-9_]{1,40}$")

        /** Cookie values as browsers send them: printable, no separators, not too long. */
        private val VALUE = Regex("^[\\x21\\x23-\\x2B\\x2D-\\x3A\\x3C-\\x5B\\x5D-\\x7E]{1,600}$")
        private const val MAX_BROWSER_COOKIES = 4_000

        /**
         * Picks the sign-in out of a cookie header: the session cookies, and every other plain
         * Facebook cookie kept as it was sent. Null until both session cookies are there.
         */
        fun fromCookieHeader(header: String?): FbCookies? {
            if (header.isNullOrBlank()) return null
            val pairs = header.split(";").mapNotNull { pair ->
                val index = pair.indexOf('=')
                if (index <= 0) null else pair.substring(0, index).trim() to pair.substring(index + 1).trim()
            }
            val values = pairs.toMap()
            val user = values[USER_COOKIE]?.takeIf { it.isNotBlank() && it.all(Char::isDigit) } ?: return null
            val xs = values[SESSION_COOKIE]?.takeIf { it.isNotBlank() && it != "\"\"" && it != "deleted" } ?: return null
            val browser = buildString {
                for ((name, value) in pairs) {
                    if (name == USER_COOKIE || name == SESSION_COOKIE) continue
                    if (!NAME.matches(name) || !VALUE.matches(value)) continue
                    val piece = "$name=$value"
                    if (length + piece.length + 2 > MAX_BROWSER_COOKIES) break
                    if (isNotEmpty()) append("; ")
                    append(piece)
                }
            }
            return FbCookies(user, xs, browser)
        }

        /**
         * The `name=value` pairs a saved sign-in sends to Facebook: the browser cookies, then the
         * session cookies, which win over any copy with the same name. Odd pairs are skipped.
         */
        fun cookiePairs(session: FbCookies): List<Pair<String, String>> {
            val pairs = LinkedHashMap<String, String>()
            val all = buildList {
                if (session.browserCookies.isNotBlank()) addAll(session.browserCookies.split(';'))
                add("$USER_COOKIE=${session.userId}")
                add("$SESSION_COOKIE=${session.xs}")
            }
            for (part in all) {
                val index = part.indexOf('=')
                if (index <= 0) continue
                val name = part.substring(0, index).trim()
                val value = part.substring(index + 1).trim()
                if (!NAME.matches(name) || value.isEmpty() || value.any { it == ';' || it == '\n' || it == '\r' }) continue
                pairs.remove(name)
                pairs[name] = value
            }
            return pairs.map { it.key to it.value }
        }
    }
}
