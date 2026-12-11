package com.drivelift.app.feature.vault

import android.content.Context
import com.drivelift.app.feature.savelink.KeystoreSecretBox
import com.drivelift.app.feature.vault.engine.SealedKeysetVaultKeys
import com.drivelift.app.feature.vault.engine.VaultStore
import java.io.File

/**
 * Where the encrypted vault lives: `noBackupFilesDir/vault`, which Android never backs up or
 * moves to a new phone (the app also sets allowBackup="false"). Kept apart from the app graph so
 * the vault has no effect on any other screen.
 */
object VaultModule {
    /** Replaced in tests with a store whose key does not need Android Keystore. */
    @Volatile
    var storeOverride: VaultStore? = null

    @Volatile
    private var store: VaultStore? = null

    fun store(context: Context): VaultStore {
        storeOverride?.let { return it }
        store?.let { return it }
        return synchronized(this) {
            store ?: create(context.applicationContext).also { store = it }
        }
    }

    private fun create(app: Context): VaultStore {
        val dir = File(app.noBackupFilesDir, DIR)
        return VaultStore(dir, SealedKeysetVaultKeys(dir, KeystoreSecretBox(SealedKeysetVaultKeys.KEYSTORE_ALIAS)))
    }

    private const val DIR = "vault"
}
