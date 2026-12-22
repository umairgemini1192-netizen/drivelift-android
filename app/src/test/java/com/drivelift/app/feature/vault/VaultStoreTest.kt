package com.drivelift.app.feature.vault

import com.drivelift.app.feature.savelink.SecretBox
import com.drivelift.app.feature.vault.engine.SealedKeysetVaultKeys
import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.feature.vault.engine.VaultExportResult
import com.drivelift.app.feature.vault.engine.VaultImportResult
import com.drivelift.app.feature.vault.engine.VaultIndexUnreadableException
import com.drivelift.app.feature.vault.engine.VaultKeyUnavailableException
import com.drivelift.app.feature.vault.engine.VaultKind
import com.drivelift.app.feature.vault.engine.VaultOriginal
import com.drivelift.app.feature.vault.engine.VaultStore
import com.drivelift.app.feature.vault.engine.canonicalMediaUri
import com.drivelift.app.feature.vault.engine.planVaultOriginals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.Random
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The encrypted vault store with synthetic bytes. The Android Keystore box is replaced by an
 * in-memory AES-GCM box with the same contract, since Robolectric has no Keystore.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VaultStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var root: File
    private lateinit var box: MemoryBox
    private var nextId = 0

    @Before
    fun setUp() {
        root = temp.newFolder("vault")
        box = MemoryBox()
        nextId = 0
    }

    private fun store(keysBox: SecretBox = box) = VaultStore(
        root = root,
        keys = SealedKeysetVaultKeys(root, keysBox),
        clock = { 1_000L + nextId },
        newId = { "item%08d".format(++nextId) },
    )

    private fun bytes(size: Int, seed: Long = 7): ByteArray = ByteArray(size).also { Random(seed).nextBytes(it) }

    private fun import(store: VaultStore, data: ByteArray, name: String = "photo.jpg", mime: String = "image/jpeg"): VaultEntry {
        val result = store.import(ByteArrayInputStream(data), name, mime, data.size.toLong(), thumbnail = byteArrayOf(1, 2, 3))
        assertTrue("import should verify: $result", result is VaultImportResult.Verified)
        return (result as VaultImportResult.Verified).entry
    }

    /** Vault editor drafts (owner report, 23 December 2026 PKT): kept, encrypted, bound to their id. */
    @Test
    fun vaultEditorDraftsAreEncryptedAndReopenExactly() {
        val s = com.drivelift.app.feature.editor.EditorTime.SECOND_US
        val media = com.drivelift.app.feature.editor.EditorMedia("m1", "content://com.drivelift.vault/v/abc", "class.mp4", 30 * s, 1_000L, 0L, 33_366L)
        val id = com.drivelift.app.feature.editor.EditorDraftStore.projectIdFor(media.uri)
        val project = com.drivelift.app.feature.editor.EditorProject.startingWith(id, "class.mp4", media)
            .copy(mark = com.drivelift.app.feature.editor.TimeRange(2 * s, 5 * s))
        val drafts = store().editorDraftStore()
        assertTrue(drafts.save(project))
        assertEquals(project, drafts.load(id))
        assertTrue(drafts.has(id))
        // On disk it is not readable text, and nothing names the video.
        val file = File(root, "editor-drafts/$id.json")
        assertTrue(file.exists())
        val raw = file.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(raw.contains("class.mp4"))
        assertFalse(raw.contains("\"tracks\""))
        // A draft moved under another id does not open.
        file.copyTo(File(root, "editor-drafts/other.json"))
        assertNull(drafts.load("other"))
        // A fresh store with the same key reads it back.
        assertEquals(project, store().editorDraftStore().load(id))
    }

    @Test
    fun importEncryptsReadsBackAndListsTheFile() {
        val store = store()
        val data = bytes(3 * 1024 * 1024 + 17)
        val entry = import(store, data)

        assertEquals(data.size.toLong(), entry.size)
        assertEquals(listOf(entry), store.list())
        assertArrayEquals(data, store.openStream(entry).use { it.readBytes() })
        assertArrayEquals(byteArrayOf(1, 2, 3), store.readThumbnail(entry))

        // Nothing readable on disk: neither the bytes nor the file name.
        val onDisk = root.walkTopDown().filter { it.isFile }.map { it.readBytes() }.toList()
        val nameBytes = "photo.jpg".toByteArray()
        onDisk.forEach { file ->
            assertFalse(containsSlice(file, data.copyOfRange(0, 64)))
            assertFalse(containsSlice(file, nameBytes))
        }
        assertTrue(root.walkTopDown().none { it.name.endsWith(".part") })
    }

    @Test
    fun seekableChannelReadsFromAnyPosition() {
        val store = store()
        val data = bytes(2 * 1024 * 1024 + 333, seed = 11)
        val entry = import(store, data, "clip.mp4", "video/mp4")
        store.openSeekable(entry).use { channel ->
            // Tink's channel knows its size only after the first read, so the player uses the
            // size recorded in the index (entry.size) instead.
            val start = 1_500_000L
            channel.position(start)
            val buffer = ByteBuffer.allocate(4096)
            var read = 0
            while (buffer.hasRemaining()) {
                val n = channel.read(buffer)
                if (n < 0) break
                read += n
            }
            assertEquals(4096, read)
            assertArrayEquals(data.copyOfRange(start.toInt(), start.toInt() + 4096), buffer.array())
            assertEquals(data.size.toLong(), channel.size())
            channel.position(0)
            val head = ByteBuffer.allocate(100)
            channel.read(head)
            assertArrayEquals(data.copyOfRange(0, 100), head.array())
        }
    }

    @Test
    fun shortReadFromTheSourceKeepsNothing() {
        val store = store()
        val data = bytes(10_000)
        val result = store.import(ByteArrayInputStream(data), "doc.pdf", "application/pdf", expectedSize = 20_000L)
        assertTrue(result is VaultImportResult.Failed)
        assertTrue(store.list().isEmpty())
        assertTrue(File(root, VaultStore.ITEMS_DIR).listFiles().orEmpty().isEmpty())
    }

    @Test
    fun sourceErrorMidwayKeepsNothing() {
        val store = store()
        val failing = object : InputStream() {
            var left = 100_000
            override fun read(): Int = throw IOException("unsupported")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (left <= 0) throw IOException("the source went away")
                val n = minOf(len, left)
                left -= n
                return n
            }
        }
        val result = store.import(failing, "movie.mp4", "video/mp4", expectedSize = -1L)
        assertTrue(result is VaultImportResult.Failed)
        assertTrue(store.list().isEmpty())
        assertTrue(File(root, VaultStore.ITEMS_DIR).listFiles().orEmpty().isEmpty())
    }

    @Test
    fun exportWritesTheSameBytesAndKeepsTheVaultCopy() {
        val store = store()
        val data = bytes(123_456)
        val entry = import(store, data)
        val out = ByteArrayOutputStream()
        val result = store.export(entry, out)
        assertEquals(VaultExportResult.Exported(data.size.toLong()), result)
        assertArrayEquals(data, out.toByteArray())
        assertEquals(1, store.list().size)
    }

    @Test
    fun deleteRemovesTheEntryAndItsFiles() {
        val store = store()
        val keep = import(store, bytes(1000, 1), "a.jpg")
        val gone = import(store, bytes(1000, 2), "b.jpg")
        assertTrue(store.delete(gone))
        assertEquals(listOf(keep), store.list())
        val names = File(root, VaultStore.ITEMS_DIR).list().orEmpty().toSet()
        assertTrue(names.none { it.startsWith(gone.id) })
        assertTrue(names.any { it.startsWith(keep.id) })
    }

    @Test
    fun aNewStoreWithTheSameKeyOpensEarlierFiles() {
        val data = bytes(50_000)
        val entry = import(store(), data)
        val reopened = store()
        assertEquals(listOf(entry), reopened.list())
        assertArrayEquals(data, reopened.openStream(entry).use { it.readBytes() })
    }

    @Test
    fun aKeyThatCannotBeOpenedIsNeverReplaced() {
        val data = bytes(5_000)
        import(store(), data)
        val keyFile = File(root, SealedKeysetVaultKeys.KEY_FILE)
        val keyBefore = keyFile.readBytes()
        val indexBefore = File(root, VaultStore.INDEX_FILE).readBytes()

        val otherPhone = store(MemoryBox())
        try {
            otherPhone.list()
            fail("a key sealed by another key store must not open")
        } catch (expected: VaultKeyUnavailableException) {
        }
        try {
            otherPhone.import(ByteArrayInputStream(data), "x.jpg", "image/jpeg", data.size.toLong())
            fail("nothing may be added without the key")
        } catch (expected: VaultKeyUnavailableException) {
        }
        assertArrayEquals(keyBefore, keyFile.readBytes())
        assertArrayEquals(indexBefore, File(root, VaultStore.INDEX_FILE).readBytes())
    }

    @Test
    fun noNewKeyIsMadeOverExistingVaultFiles() {
        import(store(), bytes(2_000))
        File(root, SealedKeysetVaultKeys.KEY_FILE).delete()
        try {
            store().list()
            fail("files without their key must not get a new key")
        } catch (expected: VaultKeyUnavailableException) {
        }
        assertFalse(File(root, SealedKeysetVaultKeys.KEY_FILE).exists())
    }

    @Test
    fun aDamagedIndexIsReportedAndNeverOverwritten() {
        val store = store()
        import(store, bytes(2_000))
        val index = File(root, VaultStore.INDEX_FILE)
        val damaged = index.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 0x55).toByte() }
        index.writeBytes(damaged)
        try {
            store.list()
            fail("a changed index must not open")
        } catch (expected: VaultIndexUnreadableException) {
        }
        try {
            store.import(ByteArrayInputStream(bytes(10)), "n.txt", "text/plain", 10)
            fail("nothing may be added over an unreadable index")
        } catch (expected: VaultIndexUnreadableException) {
        }
        assertArrayEquals(damaged, index.readBytes())
    }

    @Test
    fun aSwappedCiphertextDoesNotOpen() {
        val store = store()
        val first = import(store, bytes(4_000, 1), "one.jpg")
        val second = import(store, bytes(4_000, 2), "two.jpg")
        val items = File(root, VaultStore.ITEMS_DIR)
        File(items, "${second.id}.data").copyTo(File(items, "${first.id}.data"), overwrite = true)
        try {
            store.openStream(first).use { it.readBytes() }
            fail("a file moved under another id must fail its check")
        } catch (expected: Exception) {
        }
    }

    @Test
    fun kindsFollowTypeThenExtension() {
        assertEquals(VaultKind.IMAGE, VaultKind.of("image/heic", "a.heic"))
        assertEquals(VaultKind.VIDEO, VaultKind.of("video/mp4", "a.mp4"))
        assertEquals(VaultKind.AUDIO, VaultKind.of("audio/mpeg", "a.mp3"))
        assertEquals(VaultKind.PDF, VaultKind.of("application/pdf", "a.pdf"))
        assertEquals(VaultKind.TEXT, VaultKind.of("text/plain", "a.txt"))
        assertEquals(VaultKind.TEXT, VaultKind.of("application/octet-stream", "notes.md"))
        assertEquals(VaultKind.OTHER, VaultKind.of("application/zip", "a.zip"))
    }

    @Test
    fun mediaAddressesAreNormalisedAndHeldOriginalsStay() {
        assertEquals("content://media/external/images/media/42", canonicalMediaUri("content://media/external_primary/images/media/42"))
        assertEquals("content://media/external/video/media/7", canonicalMediaUri("content://media/external/video/media/7"))
        assertEquals("content://media/external/downloads/9", canonicalMediaUri("content://media/external_primary/downloads/9"))
        assertNull(canonicalMediaUri("content://com.android.externalstorage.documents/document/primary%3Aa.pdf"))

        val held = VaultOriginal("held.jpg", 10, "content://media/external/images/media/1")
        val free = VaultOriginal("free.jpg", 10, "content://media/external/images/media/2")
        val other = VaultOriginal("cloud.pdf", 10, null)
        val plan = planVaultOriginals(listOf(held, free, other), setOf("content://media/external/images/media/1"))
        assertEquals(listOf(free), plan.eligible)
        assertEquals(listOf(held), plan.heldByTransfer)
        assertEquals(listOf(other), plan.notPhoneMedia)
    }

    private fun containsSlice(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || haystack.size < needle.size) return false
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }

    /** AES-GCM with an in-memory key: the same contract as the Keystore box, for tests only. */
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
