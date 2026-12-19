package com.drivelift.app.feature.jarvis.connections

import android.content.Context
import com.drivelift.app.feature.savelink.SecretBox
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Thrown when existing encrypted Connections settings cannot be opened or decoded.
 * Existing ciphertext on disk is never overwritten when this occurs.
 */
class JarvisConnectionsStorageException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/**
 * Encrypted, backup-excluded persistent store for [JarvisConnectionsState].
 *
 * Stored in [Context.getNoBackupFilesDir] (`jarvis/connections.enc`) and sealed at rest
 * with [SecretBox] (Android Keystore AES-256-GCM in production).
 */
class JarvisConnectionsStore(
    private val dir: File,
    private val box: SecretBox,
) {
    private val storeFile = File(dir, CONNECTIONS_FILE)
    private val lock = Any()

    fun load(): JarvisConnectionsState = synchronized(lock) {
        if (!storeFile.exists()) return@synchronized JarvisConnectionsState()
        val encrypted = try {
            storeFile.readBytes()
        } catch (e: Exception) {
            throw JarvisConnectionsStorageException(
                "Unable to read encrypted JARVIS connections settings.",
                e,
            )
        }
        val plain = try {
            box.open(encrypted)
        } catch (e: Exception) {
            throw JarvisConnectionsStorageException(
                "Unable to decrypt JARVIS connections settings.",
                e,
            )
        } ?: throw JarvisConnectionsStorageException(
            "Unable to decrypt JARVIS connections settings.",
        )
        decode(plain)
    }

    fun save(state: JarvisConnectionsState) = synchronized(lock) {
        if (!dir.exists() && !dir.mkdirs()) {
            throw JarvisConnectionsStorageException(
                "Unable to create JARVIS connections directory: ${dir.absolutePath}",
            )
        }
        val plain = encode(state)
        val encrypted = box.seal(plain)
        val partFile = File(dir, "$CONNECTIONS_FILE.part")
        FileOutputStream(partFile).use { out ->
            out.write(encrypted)
            out.flush()
            out.fd.sync()
        }
        if (storeFile.exists() && !storeFile.delete()) {
            throw JarvisConnectionsStorageException(
                "Unable to replace existing JARVIS connections file: ${storeFile.absolutePath}",
            )
        }
        if (!partFile.renameTo(storeFile)) {
            throw JarvisConnectionsStorageException(
                "Unable to move JARVIS connections file into place: ${storeFile.absolutePath}",
            )
        }
    }

    private fun encode(state: JarvisConnectionsState): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.writeInt(FORMAT_VERSION)
            out.writeBoolean(state.privacyMode)
            val ordered = JarvisConnectionFeature.entries.filter { it in state.enabledFeatures }
            out.writeInt(ordered.size)
            for (feature in ordered) {
                out.writeUTF(feature.id)
            }
        }
        return baos.toByteArray()
    }

    private fun decode(bytes: ByteArray): JarvisConnectionsState {
        return try {
            DataInputStream(ByteArrayInputStream(bytes)).use { input ->
                val version = input.readInt()
                if (version != FORMAT_VERSION) {
                    throw JarvisConnectionsStorageException(
                        "Unsupported JARVIS connections format version: $version",
                    )
                }
                val privacyMode = input.readBoolean()
                val count = input.readInt()
                if (count < 0 || count > JarvisConnectionFeature.entries.size * 2) {
                    throw JarvisConnectionsStorageException(
                        "Corrupt JARVIS connections feature count: $count",
                    )
                }
                val enabled = LinkedHashSet<JarvisConnectionFeature>(count)
                repeat(count) {
                    val id = input.readUTF()
                    JarvisConnectionFeature.fromId(id)?.let { enabled.add(it) }
                }
                JarvisConnectionsState(
                    privacyMode = privacyMode,
                    enabledFeatures = enabled,
                )
            }
        } catch (e: JarvisConnectionsStorageException) {
            throw e
        } catch (e: Exception) {
            throw JarvisConnectionsStorageException(
                "Unable to decode JARVIS connections payload.",
                e,
            )
        }
    }

    companion object {
        const val KEYSTORE_ALIAS = "drivelift-jarvis-connections"
        private const val JARVIS_DIR = "jarvis"
        private const val CONNECTIONS_FILE = "connections.enc"
        private const val FORMAT_VERSION = 1

        fun defaultDir(context: Context): File = File(context.noBackupFilesDir, JARVIS_DIR)
    }
}
