package com.drivelift.app.feature.vault

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.savelink.SecretBox
import com.drivelift.app.feature.vault.engine.SealedKeysetVaultKeys
import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.feature.vault.engine.VaultImportResult
import com.drivelift.app.feature.vault.engine.VaultKind
import com.drivelift.app.feature.vault.engine.VaultStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Random
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Move to a phone folder from the vault (owner request, 21 December 2026). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VaultPhoneMovesTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun entry(id: String, name: String, mime: String) = VaultEntry(
        id = id, name = name, mime = mime, size = 1_000L, sha256 = "0".repeat(64), addedAtMs = 1L, hasThumbnail = false,
    )

    private fun createStore(): VaultStore {
        val dir = temp.newFolder("vault")
        var nextId = 0
        return VaultStore(
            root = dir,
            keys = SealedKeysetVaultKeys(dir, MemoryBox()),
            clock = { 10_000L },
            newId = { "pmove%04d".format(++nextId) },
        )
    }

    private fun registerFakeMediaProvider(storageDir: File): FakeMediaProvider {
        val provider = FakeMediaProvider(storageDir)
        // Robolectric only routes "media" to a provider whose own authority says "media".
        provider.attachInfo(
            ApplicationProvider.getApplicationContext<android.app.Application>(),
            android.content.pm.ProviderInfo().apply { authority = "media" },
        )
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("media", provider)
        return provider
    }

    @Test
    fun onlyPhotosAndVideosCanGoToAPhoneFolder() {
        val plan = VaultPhoneMoves.plan(
            listOf(
                entry("a", "beach.jpg", "image/jpeg"),
                entry("b", "clip.mp4", "video/mp4"),
                entry("c", "notes.txt", "text/plain"),
                entry("d", "song.mp3", "audio/mpeg"),
            ),
        )
        assertEquals(listOf("a", "b"), plan.movable.map { it.id })
        assertEquals(listOf("c", "d"), plan.other.map { it.id })
    }

    @Test
    fun theFolderPathEndsWithOneSlash() {
        assertEquals("Pictures/Holiday/", VaultPhoneMoves.relativePathFor("Pictures/Holiday"))
        assertEquals("DCIM/Camera/", VaultPhoneMoves.relativePathFor("/DCIM/Camera//"))
    }

    @Test
    fun androidFolderRulesForPhotosAndVideos() {
        assertTrue(VaultPhoneMoves.folderTakes(VaultKind.IMAGE, "DCIM/Camera/"))
        assertTrue(VaultPhoneMoves.folderTakes(VaultKind.IMAGE, "Pictures/Screenshots/"))
        assertFalse(VaultPhoneMoves.folderTakes(VaultKind.IMAGE, "Movies/DriveLift/"))
        assertTrue(VaultPhoneMoves.folderTakes(VaultKind.VIDEO, "Movies/DriveLift/"))
        assertTrue(VaultPhoneMoves.folderTakes(VaultKind.VIDEO, "DCIM/Camera/"))
        assertFalse(VaultPhoneMoves.folderTakes(VaultKind.VIDEO, "Download/"))
        assertFalse(VaultPhoneMoves.folderTakes(VaultKind.TEXT, "Pictures/"))
    }

    @Test
    fun theMessageSaysWhatMovedAndWhatStayed() {
        val folder = VaultPhoneMoves.Folder("Camera", "DCIM/Camera/")
        val failed = listOf(entry("x", "big.mp4", "video/mp4") to "the copy did not match the vault file")
        val text = VaultPhoneMoves.message(folder, moved = 2, kept = 0, failed = failed, other = 1)
        assertTrue(text.startsWith("2 files moved to Camera."))
        assertTrue(text.contains("not encrypted"))
        assertTrue(text.contains("big.mp4 stayed in the vault: the copy did not match the vault file."))
        assertTrue(text.contains("1 file is not a photo or video, so it stayed."))
        assertEquals("Nothing was moved.", VaultPhoneMoves.message(folder, 0, 0, emptyList(), 0))
    }

    @Test
    fun readBackMismatchKeepsVaultCopyAndDeletesPendingTarget() {
        val store = createStore()
        val data = ByteArray(16_384).also { Random(7).nextBytes(it) }
        val imported = (store.import(ByteArrayInputStream(data), "beach.jpg", "image/jpeg", data.size.toLong()) as VaultImportResult.Verified).entry
        val provider = registerFakeMediaProvider(temp.newFolder("mediastore"))
        val resolver = ApplicationProvider.getApplicationContext<android.app.Application>().contentResolver
        val result = VaultPhoneMoves.moveOne(
            resolver,
            store,
            imported,
            VaultPhoneMoves.Folder("Camera", "DCIM/Camera/"),
        ) { false }

        assertTrue(result is VaultPhoneMoves.Result.Failed)
        assertEquals("the copy did not match the vault file", (result as VaultPhoneMoves.Result.Failed).reason)
        assertTrue(store.list().any { it.id == imported.id })
        assertTrue(data.contentEquals(store.openStream(imported).use { it.readBytes() }))
        assertEquals(0, provider.files.size)
    }

    @Test
    fun readBackUnreadableKeepsVaultCopyAndDeletesPendingTarget() {
        val store = createStore()
        val data = ByteArray(8_192).also { Random(9).nextBytes(it) }
        val imported = (store.import(ByteArrayInputStream(data), "clip.mp4", "video/mp4", data.size.toLong()) as VaultImportResult.Verified).entry
        val provider = registerFakeMediaProvider(temp.newFolder("mediastore"))
        val resolver = ApplicationProvider.getApplicationContext<android.app.Application>().contentResolver
        val result = VaultPhoneMoves.moveOne(
            resolver,
            store,
            imported,
            VaultPhoneMoves.Folder("Movies", "Movies/DriveLift/"),
        ) { null }

        assertTrue(result is VaultPhoneMoves.Result.Failed)
        assertTrue(store.list().any { it.id == imported.id })
        assertEquals(0, provider.files.size)
    }

    @Test
    fun readBackMatchCommitsFileAndRemovesFromVault() {
        val store = createStore()
        val data = ByteArray(12_288).also { Random(11).nextBytes(it) }
        val imported = (store.import(ByteArrayInputStream(data), "sunset.jpg", "image/jpeg", data.size.toLong()) as VaultImportResult.Verified).entry
        val provider = registerFakeMediaProvider(temp.newFolder("mediastore"))
        val resolver = ApplicationProvider.getApplicationContext<android.app.Application>().contentResolver
        val result = VaultPhoneMoves.moveOne(
            resolver,
            store,
            imported,
            VaultPhoneMoves.Folder("Camera", "DCIM/Camera/"),
        ) { uri ->
            resolver.openInputStream(uri)?.use { it.readBytes().contentEquals(data) }
        }

        assertTrue(result is VaultPhoneMoves.Result.Moved)
        val moved = result as VaultPhoneMoves.Result.Moved
        assertEquals("sunset.jpg", moved.savedName)
        assertFalse(store.list().any { it.id == imported.id })
        assertEquals(0, provider.pending[moved.uri])
        assertTrue(data.contentEquals(provider.files[moved.uri]!!.readBytes()))
    }

    private class FakeMediaProvider(private val root: File) : ContentProvider() {
        val files = LinkedHashMap<Uri, File>()
        val names = LinkedHashMap<Uri, String>()
        val pending = LinkedHashMap<Uri, Int>()
        private var nextId = 1L

        override fun onCreate(): Boolean = true

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            val id = nextId++
            val rowUri = ContentUris.withAppendedId(uri, id)
            val name = values?.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) ?: "file_$id"
            val file = File(root, "${id}_$name").apply { createNewFile() }
            files[rowUri] = file
            names[rowUri] = name
            pending[rowUri] = values?.getAsInteger(MediaStore.MediaColumns.IS_PENDING) ?: 0
            return rowUri
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = files[uri] ?: error("missing $uri")
            val flags = if ("w" in mode) {
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
            } else {
                ParcelFileDescriptor.MODE_READ_ONLY
            }
            return ParcelFileDescriptor.open(file, flags)
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            if (uri !in files) return 0
            values?.getAsInteger(MediaStore.MediaColumns.IS_PENDING)?.let { pending[uri] = it }
            return 1
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            val removed = files.remove(uri) ?: return 0
            names.remove(uri)
            pending.remove(uri)
            removed.delete()
            return 1
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val cols = projection ?: arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
            val cursor = MatrixCursor(cols)
            if (uri in files) {
                cursor.addRow(cols.map { col -> if (col == MediaStore.MediaColumns.DISPLAY_NAME) names[uri] else null })
            }
            return cursor
        }

        override fun getType(uri: Uri): String? = null
    }

    private class MemoryBox : SecretBox {
        private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        override fun seal(plain: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            return cipher.iv + cipher.doFinal(plain)
        }

        override fun open(sealed: ByteArray): ByteArray? = runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed.copyOfRange(0, 12)))
            cipher.doFinal(sealed.copyOfRange(12, sealed.size))
        }.getOrNull()
    }
}
