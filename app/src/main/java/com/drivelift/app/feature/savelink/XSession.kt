package com.drivelift.app.feature.savelink

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Seals and opens the X session. The app uses Android Keystore; tests use a fake. */
interface SecretBox {
    /** Returns the IV followed by the ciphertext. */
    fun seal(plain: ByteArray): ByteArray

    /** Null when the bytes cannot be opened (for example the key was lost). */
    fun open(sealed: ByteArray): ByteArray?
}

/** AES-GCM with a key that never leaves Android Keystore. */
class KeystoreSecretBox(private val alias: String = "drivelift-x-session") : SecretBox {
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    override fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray? = runCatching {
        if (sealed.size <= IV_BYTES) return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed.copyOfRange(0, IV_BYTES)))
        cipher.doFinal(sealed.copyOfRange(IV_BYTES, sealed.size))
    }.getOrNull()

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}

/** The two X session cookies DriveLift keeps. Nothing else from X is kept. */
data class XCookies(val authToken: String, val ct0: String)

/**
 * The saved X sign-in. Only the two session cookies are stored, sealed by [SecretBox]; the
 * password is never seen by DriveLift (the user signs in on X's own page).
 */
class XSessionStore(context: Context, private val box: SecretBox) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(cookies: XCookies) {
        val plain = "${cookies.authToken}\n${cookies.ct0}".toByteArray(Charsets.UTF_8)
        prefs.edit().putString(KEY, Base64.encodeToString(box.seal(plain), Base64.NO_WRAP)).apply()
    }

    /** The saved cookies, or null when signed out (or the saved copy cannot be opened). */
    fun load(): XCookies? {
        val stored = prefs.getString(KEY, null) ?: return null
        val sealed = runCatching { Base64.decode(stored, Base64.NO_WRAP) }.getOrNull() ?: return null
        val plain = box.open(sealed) ?: return null
        val parts = String(plain, Charsets.UTF_8).split("\n")
        if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) return null
        return XCookies(parts[0], parts[1])
    }

    fun isSignedIn(): Boolean = load() != null

    fun signOut() {
        prefs.edit().remove(KEY).apply()
    }

    companion object {
        const val PREFS = "drivelift-x-session"
        const val KEY = "x-session"
        const val AUTH_COOKIE = "auth_token"
        const val CSRF_COOKIE = "ct0"

        /** Picks the two session cookies out of a cookie header (`name=value; name=value`). Null until both are there. */
        fun fromCookieHeader(header: String?): XCookies? {
            if (header.isNullOrBlank()) return null
            val values = header.split(";").mapNotNull { pair ->
                val index = pair.indexOf('=')
                if (index <= 0) null else pair.substring(0, index).trim() to pair.substring(index + 1).trim()
            }.toMap()
            val auth = values[AUTH_COOKIE]?.takeIf { it.isNotBlank() } ?: return null
            val csrf = values[CSRF_COOKIE]?.takeIf { it.isNotBlank() } ?: return null
            return XCookies(auth, csrf)
        }
    }
}
