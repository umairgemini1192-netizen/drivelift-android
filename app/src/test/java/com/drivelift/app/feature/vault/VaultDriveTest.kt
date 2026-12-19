package com.drivelift.app.feature.vault

import com.drivelift.app.drive.AuthRequiredException
import com.drivelift.app.drive.DriveFile
import com.drivelift.app.feature.savelink.SecretBox
import com.drivelift.app.feature.vault.engine.SealedKeysetVaultKeys
import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.feature.vault.engine.VaultImportResult
import com.drivelift.app.feature.vault.engine.VaultStore
import kotlinx.coroutines.runBlocking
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
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Random
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Send to Drive from the vault: a file is marked as on Drive only after Drive's copy was checked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VaultDriveTest {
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

    private fun store() = VaultStore(
        root = root,
        keys = SealedKeysetVaultKeys(root, box),
        clock = { 7_000L },
        newId = { "file%08d".format(++nextId) },
    )

    private fun bytes(size: Int, seed: Long = 11): ByteArray = ByteArray(size).also { Random(seed).nextBytes(it) }

    private fun add(store: VaultStore, data: ByteArray, name: String = "reel.mp4"): VaultEntry =
        (store.import(ByteArrayInputStream(data), name, "video/mp4", data.size.toLong()) as VaultImportResult.Verified).entry

    private fun md5(data: ByteArray) = MessageDigest.getInstance("MD5").digest(data).joinToString("") { "%02x".format(it) }

    /** Drive in memory. [corrupt] changes the MD5 it reports; [failTimes] fails that many uploads first. */
    private class FakeDrive(var corrupt: Boolean = false, var failTimes: Int = 0, var signedOut: Boolean = false) : VaultDriveTarget {
        val files = HashMap<String, Pair<DriveFile, ByteArray>>()
        var uploads = 0
        var folderCalls = 0

        override suspend fun folderId(): String {
            if (signedOut) throw AuthRequiredException()
            folderCalls++
            return "folder1"
        }

        override suspend fun existing(fileId: String): DriveFile? = files[fileId]?.first

        override suspend fun upload(
            name: String,
            mime: String,
            parentId: String,
            size: Long,
            createdMs: Long,
            open: () -> InputStream,
            onProgress: (Long) -> Unit,
        ): DriveFile {
            uploads++
            val data = open().use { it.readBytes() }
            onProgress(data.size.toLong())
            if (failTimes > 0) {
                failTimes--
                throw IOException("connection reset")
            }
            val digest = MessageDigest.getInstance("MD5").digest(data).joinToString("") { "%02x".format(it) }
            val file = DriveFile(
                id = "drive${files.size + 1}",
                name = name,
                mimeType = mime,
                size = data.size.toLong(),
                md5 = if (corrupt) "0".repeat(32) else digest,
                trashed = false,
            )
            files[file.id] = file to data
            return file
        }
    }

    @Test
    fun aSentFileMatchesTheVaultCopyAndIsMarkedOnDrive(): Unit = runBlocking {
        val store = store()
        val data = bytes(1_500_000)
        val entry = add(store, data)
        val drive = FakeDrive()

        val outcome = VaultDrive(store, drive, clock = { 9_000L }).send(entry)

        assertTrue(outcome is VaultDriveOutcome.Sent)
        val id = (outcome as VaultDriveOutcome.Sent).driveFileId
        assertArrayEquals("Drive gets the original bytes, not the encrypted ones", data, drive.files[id]!!.second)
        assertEquals(md5(data), drive.files[id]!!.first.md5)
        val marked = store.list().single()
        assertEquals(id, marked.driveFileId)
        assertEquals(9_000L, marked.sentToDriveAtMs)
        assertTrue(marked.sentToDrive)
        assertArrayEquals("the vault copy stays", data, store.openStream(marked).use { it.readBytes() })
    }

    @Test
    fun theDoneMarkSurvivesANewStoreAndOlderListsReadWithoutIt() {
        val store = store()
        val entry = add(store, bytes(2_000))
        assertNull(entry.driveFileId)
        assertTrue(store.markSentToDrive(entry.id, "driveX", 123L))

        val reopened = store().list().single()

        assertEquals("driveX", reopened.driveFileId)
        assertEquals(123L, reopened.sentToDriveAtMs)
        assertFalse(store.markSentToDrive("gone0000", "driveY"))
    }

    @Test
    fun aCopyDriveReportsWrongIsNotMarkedAsSent(): Unit = runBlocking {
        val store = store()
        val entry = add(store, bytes(10_000))

        val outcome = VaultDrive(store, FakeDrive(corrupt = true)).send(entry)

        assertTrue(outcome is VaultDriveOutcome.Failed)
        assertNull(store.list().single().driveFileId)
    }

    @Test
    fun aDroppedConnectionIsTriedAgain(): Unit = runBlocking {
        val store = store()
        val entry = add(store, bytes(10_000))
        val drive = FakeDrive(failTimes = 2)

        val outcome = VaultDrive(store, drive).send(entry)

        assertTrue(outcome is VaultDriveOutcome.Sent)
        assertEquals(3, drive.uploads)
        assertEquals("the folder is looked up once", 1, drive.folderCalls)
    }

    @Test
    fun aFileAlreadyOnDriveIsNotSentAgain(): Unit = runBlocking {
        val store = store()
        val drive = FakeDrive()
        val sender = VaultDrive(store, drive)
        sender.send(add(store, bytes(4_000)))
        val marked = store.list().single()

        val again = sender.send(marked)

        assertEquals(VaultDriveOutcome.AlreadyThere, again)
        assertEquals(1, drive.uploads)
    }

    @Test
    fun aFileRemovedFromDriveIsSentAgain(): Unit = runBlocking {
        val store = store()
        val drive = FakeDrive()
        val sender = VaultDrive(store, drive)
        sender.send(add(store, bytes(4_000)))
        drive.files.clear()

        val again = sender.send(store.list().single())

        assertTrue(again is VaultDriveOutcome.Sent)
        assertEquals(2, drive.uploads)
    }

    @Test
    fun aMissingDriveSignInStopsTheSend(): Unit = runBlocking {
        val store = store()
        val entry = add(store, bytes(1_000))
        try {
            VaultDrive(store, FakeDrive(signedOut = true)).send(entry)
            fail("a missing sign-in must stop the send so the owner is asked to sign in")
        } catch (e: AuthRequiredException) {
            // Expected.
        }
        assertNull(store.list().single().driveFileId)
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
