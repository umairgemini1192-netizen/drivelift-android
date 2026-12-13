package com.drivelift.app.feature.savelink

import android.content.Context
import android.util.Base64

/** The Facebook session cookies DriveLift keeps (`c_user`, `xs`). Nothing else from Facebook is kept. */
data class FbCookies(val userId: String, val xs: String)

/**
 * The saved Facebook sign-in, kept like the Instagram one: only the two session cookies, sealed by
 * [SecretBox] with a key that never leaves Android Keystore. DriveLift never sees the password
 * (the user signs in on Facebook's own page) and sends the session only to Facebook.
 */
class FbSessionStore(context: Context, private val box: SecretBox) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(cookies: FbCookies) {
        val plain = "${cookies.userId}\n${cookies.xs}".toByteArray(Charsets.UTF_8)
        prefs.edit().putString(KEY, Base64.encodeToString(box.seal(plain), Base64.NO_WRAP)).apply()
    }

    /** The saved cookies, or null when signed out (or the saved copy cannot be opened). */
    fun load(): FbCookies? {
        val stored = prefs.getString(KEY, null) ?: return null
        val sealed = runCatching { Base64.decode(stored, Base64.NO_WRAP) }.getOrNull() ?: return null
        val plain = box.open(sealed) ?: return null
        val parts = String(plain, Charsets.UTF_8).split("\n")
        if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) return null
        return FbCookies(parts[0], parts[1])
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

        /** Picks the session cookies out of a cookie header. Null until both are there. */
        fun fromCookieHeader(header: String?): FbCookies? {
            if (header.isNullOrBlank()) return null
            val values = header.split(";").mapNotNull { pair ->
                val index = pair.indexOf('=')
                if (index <= 0) null else pair.substring(0, index).trim() to pair.substring(index + 1).trim()
            }.toMap()
            val user = values[USER_COOKIE]?.takeIf { it.isNotBlank() && it.all(Char::isDigit) } ?: return null
            val xs = values[SESSION_COOKIE]?.takeIf { it.isNotBlank() && it != "\"\"" && it != "deleted" } ?: return null
            return FbCookies(user, xs)
        }
    }
}
