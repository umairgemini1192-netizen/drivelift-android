package com.drivelift.app.feature.savelink

import com.drivelift.app.feature.vault.engine.SealedKeysetVaultKeys
import com.drivelift.app.feature.vault.engine.VaultStore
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
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Random
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Owner's ask, 19 December 2026: downloads from X, Instagram and Facebook go into the vault and
 * stay out of the Gallery and Google Photos.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SaveVaultTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var vaultDir: File
    private lateinit var incoming: File
    private lateinit var store: VaultStore
    private var nextId = 0

    @Before
    fun setUp() {
        vaultDir = temp.newFolder("vault")
        incoming = temp.newFolder("vault-incoming")
        nextId = 0
        store = VaultStore(
            root = vaultDir,
            keys = SealedKeysetVaultKeys(vaultDir, MemoryBox()),
            clock = { 5_000L },
            newId = { "save%08d".format(++nextId) },
        )
    }

    private fun sink(thumbnail: (File, String) -> ByteArray? = { _, _ -> byteArrayOf(9, 9) }) =
        VaultSaveSink(incoming, { store }, thumbnail)

    private fun bytes(size: Int): ByteArray = ByteArray(size).also { Random(3).nextBytes(it) }

    private fun sha(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    @Test
    fun xInstagramAndFacebookLinksAndTheirMediaAddressesGoToTheVault() {
        listOf(
            "https://x.com/someone/status/1234567890123",
            "https://twitter.com/someone/status/1",
            "https://pbs.twimg.com/media/abc.jpg?name=orig",
            "https://video.twimg.com/ext_tw_video/1/pu/vid/720x1280/a.mp4",
            "https://www.instagram.com/reel/DghNllfApL5/",
            "https://instagram.com/p/abc/",
            "https://scontent-sin6-1.cdninstagram.com/v/t51/1.mp4",
            "https://www.facebook.com/share/v/19TVskS6cA/",
            "https://m.facebook.com/watch/?v=1",
            "https://fb.watch/abc/",
            "https://video.fkhi1-1.fna.fbcdn.net/v/t42/1.mp4",
            "HTTPS://WWW.INSTAGRAM.COM/reel/A/",
            "https://instagr.am/share/reel/abc",
            "https://www.instagr.am/p/abc/",
        ).forEach { assertTrue(it, SaveVaultRule.toVault(it)) }
    }

    @Test
    fun otherLinksAndSharedFilesStayInThePhoneFolders() {
        listOf(
            "https://example.com/cat.jpg",
            "https://notx.com/a.jpg",
            "https://evilinstagram.com/a.jpg",
            "https://x.com.example.net/a.jpg",
            "file:///data/user/0/com.drivelift.app/cache/shared/1.jpg",
            "not a link",
        ).forEach { assertFalse(it, SaveVaultRule.toVault(it)) }
    }

    @Test
    fun aSaveIsEncryptedCheckedListedAndItsPlainFileRemoved() {
        val data = bytes(200_000)
        val target = sink().create(MediaKind.VIDEO, "reel.mp4", "video/mp4")!!
        target.open()!!.use { it.write(data) }

        target.finish()

        assertTrue(target.uri, target.uri.startsWith("vault:"))
        val id = SaveVaultRule.vaultId(target.uri)!!
        val entry = store.list().single()
        assertEquals(id, entry.id)
        assertEquals("reel.mp4", entry.name)
        assertEquals("video/mp4", entry.mime)
        assertEquals(data.size.toLong(), entry.size)
        assertEquals(sha(data), entry.sha256)
        assertTrue(entry.hasThumbnail)
        assertArrayEquals(data, store.openStream(entry).use { it.readBytes() })
        assertEquals("no plain copy may stay behind", 0, incoming.listFiles()!!.size)
    }

    @Test
    fun aFailedSaveLeavesNothingInTheVaultOrOnDisk() {
        val target = sink().create(MediaKind.IMAGE, "a.jpg", "image/jpeg")!!
        target.open()!!.use { it.write(bytes(1_000)) }

        target.discard()

        assertTrue(store.list().isEmpty())
        assertEquals(0, incoming.listFiles()!!.size)
    }

    @Test
    fun aVaultThatCannotKeepTheFileFailsTheSaveWithoutListingIt() {
        // A key file that exists but cannot be opened: the vault refuses, and the save must fail.
        File(vaultDir, SealedKeysetVaultKeys.KEY_FILE).writeBytes(byteArrayOf(1, 2, 3))
        val target = sink().create(MediaKind.IMAGE, "a.jpg", "image/jpeg")!!
        target.open()!!.use { it.write(bytes(1_000)) }

        try {
            target.finish()
            fail("the save should fail")
        } catch (e: PermanentSaveException) {
            // Expected: the worker fails the row once (no endless retries) and discards the plain file.
            assertTrue(e.message!!.startsWith("The vault cannot be opened"))
        }
        assertFalse(target.uri.startsWith("vault:"))
        target.discard()
        assertEquals(0, incoming.listFiles()!!.size)
    }

    @Test
    fun aThumbnailThatCannotBeMadeDoesNotStopTheSave() {
        val target = sink(thumbnail = { _, _ -> throw IOException("no frame") }).create(MediaKind.VIDEO, "v.mp4", "video/mp4")!!
        target.open()!!.use { it.write(bytes(5_000)) }

        target.finish()

        assertFalse(store.list().single().hasThumbnail)
    }

    @Test
    fun leftoversFromAStoppedSaveAreCleared() {
        File(incoming, "old.part").writeBytes(bytes(10))

        sink().clearLeftovers()

        assertEquals(0, incoming.listFiles()!!.size)
    }

    @Test
    fun theListNamesTheVaultForVaultSavesAndKeepsOlderSavesInTheirFolder() {
        val saving = DownloadEntity(source = "https://www.instagram.com/reel/A/", name = "r", mime = "video/mp4")
        assertEquals("Vault", folderOf(saving))
        val savedEarlier = saving.copy(status = DownloadStatus.SAVED.name, savedUri = "content://media/external_primary/video/media/12")
        assertEquals("Movies/DriveLift", folderOf(savedEarlier))
        val savedInVault = saving.copy(status = DownloadStatus.SAVED.name, savedUri = "vault:abc12345")
        assertEquals("Vault", folderOf(savedInVault))
        val other = DownloadEntity(source = "https://example.com/a.jpg", name = "a.jpg", mime = "image/jpeg")
        assertEquals("Pictures/DriveLift", folderOf(other))
    }

    @Test
    fun aVaultTileShowsNoPictureOutsideTheVault() {
        val item = DownloadEntity(
            source = "https://x.com/a/status/1",
            name = "a.jpg",
            mime = "image/jpeg",
            status = DownloadStatus.SAVED.name,
            savedUri = "vault:abc12345",
        )
        val tile = SaveTiles.content(item, SaveProgress.State(), media = null)
        assertTrue(tile.inVault)
        assertNull(tile.thumbnail)
        assertTrue(tile.description.endsWith("saved in the vault"))
        assertNull(SaveVaultRule.vaultId("content://media/external/images/media/3"))
    }

    @Test
    fun isSavedInVaultMatchesVaultSavesWithoutDeletingVaultEntries() {
        val target = sink().create(MediaKind.IMAGE, "kept.jpg", "image/jpeg")!!
        target.open()!!.use { it.write(bytes(512)) }
        target.finish()
        val vaultSavedUri = target.uri
        val savedRows = listOf(
            DownloadEntity(source = "https://example.com/a.jpg", name = "phone.jpg", status = DownloadStatus.SAVED.name, savedUri = "content://media/external/images/media/1"),
            DownloadEntity(source = "https://example.com/b.mp4", name = "phone.mp4", status = DownloadStatus.SAVED.name, savedUri = "file:///storage/emulated/0/Movies/DriveLift/b.mp4"),
            DownloadEntity(source = "https://x.com/u/status/1", name = "vault1.jpg", status = DownloadStatus.SAVED.name, savedUri = vaultSavedUri),
            DownloadEntity(source = "https://www.instagram.com/reel/abc/", name = "vault2.mp4", status = DownloadStatus.SAVED.name, savedUri = null),
            DownloadEntity(source = "vault-file:file:///tmp/shared.jpg", name = "vault3.jpg", status = DownloadStatus.SAVED.name, savedUri = null),
            DownloadEntity(source = "https://x.com/u/status/2", name = "active.mp4", status = DownloadStatus.DOWNLOADING.name, savedUri = null),
        )
        val visible = savedRows.filterNot(SaveVaultRule::isSavedInVault)
        assertEquals(listOf("phone.jpg", "phone.mp4", "active.mp4"), visible.map { it.name })
        // Vault entry itself stays completely untouched.
        assertEquals(1, store.list().size)
        assertEquals("kept.jpg", store.list().single().name)
    }

    @Test
    fun sharedFilesMarkedForTheVaultRouteToVaultAndToastSaysSo() {
        val sharedFile = temp.newFile("my photo.jpg")
        val source = SaveVaultRule.sharedVaultSource(sharedFile)
        assertTrue(source.startsWith(SaveVaultRule.SHARED_VAULT_SCHEME))
        assertTrue(SaveVaultRule.toVault(source))
        assertTrue(SaveVaultRule.isSharedFileSource(source))
        assertEquals(sharedFile.absolutePath, SaveVaultRule.sharedFilePath(source))
        assertEquals(
            "Vault",
            folderOf(DownloadEntity(source = source, name = "my photo.jpg", mime = "image/jpeg")),
        )
        assertEquals(
            "Saving to the vault. Tap the notification to follow it.",
            SaveToDriveLiftActivity.describe(queuedFiles = 1, skippedFiles = 0, links = null),
        )
        assertEquals(
            "Saving to the vault and DriveLift. Tap the notification to follow it.",
            SaveToDriveLiftActivity.describe(queuedFiles = 1, skippedFiles = 0, links = EnqueueResult(1, 0, 0)),
        )
        assertEquals(
            "Saving to DriveLift. Tap the notification to follow it.",
            SaveToDriveLiftActivity.describe(queuedFiles = 0, skippedFiles = 0, links = EnqueueResult(1, 0, 0)),
        )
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
