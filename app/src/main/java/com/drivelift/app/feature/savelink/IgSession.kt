package com.drivelift.app.feature.savelink

import android.content.Context
import android.util.Base64

/** The Instagram session cookies DriveLift keeps. Nothing else from Instagram is kept. */
data class IgCookies(val sessionId: String, val csrfToken: String, val userId: String = "")

/**
 * The saved Instagram sign-in, kept like the X one: only the session cookies, sealed by
 * [SecretBox] with a key that never leaves Android Keystore. DriveLift never sees the password
 * (the user signs in on Instagram's own page) and sends the session only to Instagram.
 */
class IgSessionStore(context: Context, private val box: SecretBox) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(cookies: IgCookies) {
        val plain = "${cookies.sessionId}\n${cookies.csrfToken}\n${cookies.userId}".toByteArray(Charsets.UTF_8)
        prefs.edit().putString(KEY, Base64.encodeToString(box.seal(plain), Base64.NO_WRAP)).apply()
    }

    /** The saved cookies, or null when signed out (or the saved copy cannot be opened). */
    fun load(): IgCookies? {
        val stored = prefs.getString(KEY, null) ?: return null
        val sealed = runCatching { Base64.decode(stored, Base64.NO_WRAP) }.getOrNull() ?: return null
        val plain = box.open(sealed) ?: return null
        val parts = String(plain, Charsets.UTF_8).split("\n")
        if (parts.size != 3 || parts[0].isBlank() || parts[1].isBlank()) return null
        return IgCookies(parts[0], parts[1], parts[2])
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

        /** Picks the session cookies out of a cookie header. Null until the session and its token are both there. */
        fun fromCookieHeader(header: String?): IgCookies? {
            if (header.isNullOrBlank()) return null
            val values = header.split(";").mapNotNull { pair ->
                val index = pair.indexOf('=')
                if (index <= 0) null else pair.substring(0, index).trim() to pair.substring(index + 1).trim()
            }.toMap()
            val session = values[SESSION_COOKIE]?.takeIf { it.isNotBlank() && it != "\"\"" } ?: return null
            val csrf = values[CSRF_COOKIE]?.takeIf { it.isNotBlank() } ?: return null
            return IgCookies(session, csrf, values[USER_COOKIE].orEmpty())
        }
    }
}
