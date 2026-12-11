package com.drivelift.app.feature.vault.engine

import com.drivelift.app.feature.savelink.SecretBox
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.StreamingAead
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.streamingaead.StreamingAeadConfig
import java.io.File
import java.io.FileOutputStream

/** Gives the vault its streaming cipher. */
fun interface VaultKeys {
    /** Throws [VaultKeyUnavailableException] when the key exists but cannot be opened. */
    fun streamingAead(): StreamingAead
}

/**
 * The vault key: a Tink keyset for streaming AES-256-GCM (AES256_GCM_HKDF_1MB, each 1 MB segment
 * authenticated, so files can be read from any position and any change is detected). The keyset
 * itself is sealed with [box], an AES-GCM key that never leaves Android Keystore, and kept in
 * app-private, no-backup storage.
 *
 * Safety rules, because losing this key makes every vault file unreadable for good:
 * - A key file that exists is never replaced. If it cannot be opened, this throws and nothing is
 *   written; the files stay on disk untouched.
 * - A new key is made only when there is no key file and the vault holds no files at all.
 * - A new key is read back and opened before anything is encrypted with it.
 * - The Keystore key is not tied to fingerprints or the screen lock, so adding a fingerprint or
 *   changing the screen lock does not destroy it. Unlocking is enforced by the vault screen.
 */
class SealedKeysetVaultKeys(
    private val dir: File,
    private val box: SecretBox,
) : VaultKeys {
    @Volatile
    private var cached: StreamingAead? = null

    @Synchronized
    override fun streamingAead(): StreamingAead {
        cached?.let { return it }
        try {
            StreamingAeadConfig.register()
        } catch (e: Exception) {
            throw VaultKeyUnavailableException("The vault cipher is not available on this phone.", e)
        }
        val keyFile = File(dir, KEY_FILE)
        val handle = if (keyFile.exists()) open(keyFile) else create(keyFile)
        val aead = try {
            handle.getPrimitive(RegistryConfiguration.get(), StreamingAead::class.java)
        } catch (e: Exception) {
            throw VaultKeyUnavailableException("The vault key could not be used.", e)
        }
        cached = aead
        return aead
    }

    private fun open(keyFile: File): KeysetHandle {
        val sealed = try {
            keyFile.readBytes()
        } catch (e: Exception) {
            throw VaultKeyUnavailableException("The vault key could not be read.", e)
        }
        val plain = box.open(sealed)
            ?: throw VaultKeyUnavailableException(
                "The vault key is on this phone but Android's key store could not open it.",
            )
        return try {
            TinkProtoKeysetFormat.parseKeyset(plain, InsecureSecretKeyAccess.get())
        } catch (e: Exception) {
            throw VaultKeyUnavailableException("The vault key is damaged.", e)
        } finally {
            plain.fill(0)
        }
    }

    private fun create(keyFile: File): KeysetHandle {
        if (holdsVaultFiles()) {
            // Files without their key: never make a new key over them.
            throw VaultKeyUnavailableException("The vault key is missing, so the files in the vault cannot be opened.")
        }
        dir.mkdirs()
        val handle = KeysetHandle.generateNew(KeyTemplates.get(TEMPLATE))
        val plain = TinkProtoKeysetFormat.serializeKeyset(handle, InsecureSecretKeyAccess.get())
        val sealed = try {
            box.seal(plain)
        } finally {
            plain.fill(0)
        }
        val part = File(dir, "$KEY_FILE.part")
        FileOutputStream(part).use { out ->
            out.write(sealed)
            out.fd.sync()
        }
        if (!part.renameTo(keyFile)) {
            part.delete()
            throw VaultKeyUnavailableException("The vault key could not be saved.")
        }
        // Read the saved key back and open it before anything is encrypted with it.
        return open(keyFile)
    }

    private fun holdsVaultFiles(): Boolean {
        val items = File(dir, VaultStore.ITEMS_DIR).listFiles().orEmpty()
        return items.isNotEmpty() || File(dir, VaultStore.INDEX_FILE).exists()
    }

    companion object {
        const val KEY_FILE = "vault-key.bin"
        const val TEMPLATE = "AES256_GCM_HKDF_1MB"
        const val KEYSTORE_ALIAS = "drivelift-vault-key"
    }
}
