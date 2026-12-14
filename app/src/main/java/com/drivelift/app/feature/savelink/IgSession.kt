package com.drivelift.app.feature.savelink

import android.content.Context
import android.util.Base64

/**
 * The Instagram sign-in DriveLift keeps: the session cookies, and [browserCookies], the other
 * cookies Instagram set on the sign-in page (its device and browser cookies such as `mid`,
 * `ig_did` and `datr`) as one cookie header. Owner's preview.74 test (14 December 2026): with
 * only the three session cookies, Instagram sent every signed-in query back to its home page.
 * A sign-in saved before preview.75 has no [browserCookies] and asks to be made again.
 */
data class IgCookies(
    val sessionId: String,
    val csrfToken: String,
    val userId: String = "",
    val browserCookies: String = "",
    /** The browser name the sign-in page went out under, so saved-post requests use the very same one. */
    val userAgent: String = "",
) {
    override fun toString(): String = "IgCookies(signed in, ${if (browserCookies.isBlank()) "old" else "full"} sign-in)"
}

/**
 * The saved Instagram sign-in, kept like the X one: only the session cookies, sealed by
 * [SecretBox] with a key that never leaves Android Keystore. DriveLift never sees the password
 * (the user signs in on Instagram's own page) and sends the session only to Instagram.
 */
class IgSessionStore(context: Context, private val box: SecretBox) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(cookies: IgCookies) {
        val lines = listOf(cookies.sessionId, cookies.csrfToken, cookies.userId, cookies.browserCookies, cookies.userAgent)
        val plain = lines.joinToString("\n") { it.replace("\n", "") }.toByteArray(Charsets.UTF_8)
        prefs.edit().putString(KEY, Base64.encodeToString(box.seal(plain), Base64.NO_WRAP)).apply()
    }

    /** The saved cookies, or null when signed out (or the saved copy cannot be opened). */
    fun load(): IgCookies? {
        val stored = prefs.getString(KEY, null) ?: return null
        val sealed = runCatching { Base64.decode(stored, Base64.NO_WRAP) }.getOrNull() ?: return null
        val plain = box.open(sealed) ?: return null
        val parts = String(plain, Charsets.UTF_8).split("\n")
        if (parts.size !in 3..5 || parts[0].isBlank() || parts[1].isBlank()) return null
        return IgCookies(parts[0], parts[1], parts[2], parts.getOrNull(3).orEmpty(), parts.getOrNull(4).orEmpty())
    }

    fun isSignedIn(): Boolean = load() != null

    fun signOut() {
        prefs.edit().remove(KEY).apply()
    }

    companion object {
        const val PREFS = "drivelift-ig-session"
        const val KEY = "ig-session"
        const val SESSION_COOKIE = "sessionid"
        const val CSRF_COOKIE = "csrftoken"
        const val USER_COOKIE = "ds_user_id"

        private val NAME = Regex("^[A-Za-z0-9_]{1,40}$")

        /** Cookie values as browsers send them: printable, no separators, not too long. */
        private val VALUE = Regex("^[\\x21\\x23-\\x2B\\x2D-\\x3A\\x3C-\\x5B\\x5D-\\x7E\"\\\\]{1,600}$")
        private const val MAX_BROWSER_COOKIES = 4_000

        /**
         * Picks the sign-in out of a cookie header: the session cookies, and every other plain
         * Instagram cookie kept as it was sent. Null until the session and its token are both there.
         */
        fun fromCookieHeader(header: String?): IgCookies? {
            if (header.isNullOrBlank()) return null
            val pairs = header.split(";").mapNotNull { pair ->
                val index = pair.indexOf('=')
                if (index <= 0) null else pair.substring(0, index).trim() to pair.substring(index + 1).trim()
            }
            val values = pairs.toMap()
            val session = values[SESSION_COOKIE]?.takeIf { it.isNotBlank() && it != "\"\"" } ?: return null
            val csrf = values[CSRF_COOKIE]?.takeIf { it.isNotBlank() } ?: return null
            val others = LinkedHashMap<String, String>()
            for ((name, value) in pairs) {
                if (name == SESSION_COOKIE || name == CSRF_COOKIE || name == USER_COOKIE) continue
                if (!NAME.matches(name) || !VALUE.matches(value) || value == "\"\"") continue
                others[name] = value
            }
            val browser = buildString {
                for ((name, value) in others) {
                    val piece = "$name=$value"
                    if (length + piece.length + 2 > MAX_BROWSER_COOKIES) break
                    if (isNotEmpty()) append("; ")
                    append(piece)
                }
            }
            return IgCookies(session, csrf, values[USER_COOKIE].orEmpty(), browser)
        }
    }
}
