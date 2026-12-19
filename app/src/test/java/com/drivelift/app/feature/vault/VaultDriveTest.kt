package com.drivelift.app.feature.vault

import com.drivelift.app.drive.AccountChangedException
import com.drivelift.app.drive.AuthRequiredException
import com.drivelift.app.drive.DriveFile
import com.drivelift.app.drive.DriveHttpException
import com.drivelift.app.drive.SessionExpiredException
import com.drivelift.app.drive.SessionState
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

    private companion object {
        const val ACCOUNT = "owner@example.com"
    }

    private fun bytes(size: Int, seed: Long = 11): ByteArray = ByteArray(size).also { Random(seed).nextBytes(it) }

    private fun add(store: VaultStore, data: ByteArray, name: String = "reel.mp4"): VaultEntry =
        (store.import(ByteArrayInputStream(data), name, "video/mp4", data.size.toLong()) as VaultImportResult.Verified).entry

    private fun md5(data: ByteArray) = MessageDigest.getInstance("MD5").digest(data).joinToString("") { "%02x".format(it) }

    /**
     * Drive in memory with resumable sessions. [corrupt] changes the MD5 it reports; [dropAfter]
     * makes each of the next [failTimes] uploads stop after that many bytes, as a dropped
     * connection does; [loseAnswer] finishes the next upload but loses Drive's answer.
     */
    private class FakeDrive(
        var corrupt: Boolean = false,
        var failTimes: Int = 0,
        var dropAfter: Long = 0,
        var signedOut: Boolean = false,
        var loseAnswer: Boolean = false,
        var refuse: DriveHttpException? = null,
        var trashFails: Boolean = false,
        var accountChanged: Boolean = false,
    ) : VaultDriveTarget {
        val trashed = ArrayList<String>()

        override suspend fun trash(fileId: String) {
            if (trashFails) throw IOException("Drive could not be reached")
            trashed += fileId
            files.remove(fileId)
        }

        val files = HashMap<String, Pair<DriveFile, ByteArray>>()
        private val sessions = HashMap<String, java.io.ByteArrayOutputStream>()
        private val finished = HashMap<String, DriveFile>()
        var sessionsStarted = 0
        var folderCalls = 0
        val offsets = ArrayList<Long>()

        override suspend fun folderId(): String {
            if (signedOut) throw AuthRequiredException()
            if (accountChanged) throw AccountChangedException()
            folderCalls++
            return "folder1"
        }

        override suspend fun existing(fileId: String): DriveFile? = files[fileId]?.first

        override suspend fun startSession(name: String, mime: String, parentId: String, size: Long, createdMs: Long): String {
            refuse?.let { throw it }
            sessionsStarted++
            val id = "session$sessionsStarted"
            sessions[id] = java.io.ByteArrayOutputStream()
            return id
        }

        override suspend fun query(session: String, size: Long): SessionState {
            finished[session]?.let { return SessionState.Done(it) }
            val got = sessions[session] ?: return SessionState.Expired
            return SessionState.Offset(got.size().toLong())
        }

        override suspend fun uploadFrom(
            session: String,
            offset: Long,
            size: Long,
            mime: String,
            open: () -> InputStream,
            onProgress: (Long) -> Unit,
        ): DriveFile {
            offsets += offset
            val got = sessions[session] ?: throw SessionExpiredException()
            val data = open().use { it.readBytes() }
            if (failTimes > 0) {
                failTimes--
                got.write(data, 0, minOf(dropAfter, data.size.toLong()).toInt())
                throw IOException("connection reset")
            }
            got.write(data)
            onProgress(size)
            val all = got.toByteArray()
            val digest = MessageDigest.getInstance("MD5").digest(all).joinToString("") { "%02x".format(it) }
            val file = DriveFile(
                id = "drive${files.size + 1}",
                name = "f",
                mimeType = mime,
                size = all.size.toLong(),
                md5 = if (corrupt) "0".repeat(32) else digest,
                trashed = false,
            )
            files[file.id] = file to all
            finished[session] = file
            if (loseAnswer) {
                loseAnswer = false
                throw IOException("the answer was lost")
            }
            return file
        }
    }

    @Test
    fun aSentFileMatchesTheVaultCopyAndIsMarkedOnDrive(): Unit = runBlocking {
        val store = store()
        val data = bytes(1_500_000)
        val entry = add(store, data)
        store.queueForDrive(listOf(entry.id), ACCOUNT)
        val drive = FakeDrive()

        val outcome = VaultDrive(store, drive, clock = { 9_000L }).send(store.list().single())

        assertTrue(outcome is VaultDriveOutcome.Sent)
        val id = (outcome as VaultDriveOutcome.Sent).driveFileId
        assertArrayEquals("Drive gets the original bytes, not the encrypted ones", data, drive.files[id]!!.second)
        assertEquals(md5(data), drive.files[id]!!.first.md5)
        val marked = store.list().single()
        assertEquals(id, marked.driveFileId)
        assertEquals(9_000L, marked.sentToDriveAtMs)
        assertTrue(marked.sentToDrive)
        assertFalse("a sent file no longer waits", marked.waitingForDrive)
        assertNull(marked.driveSession)
        assertArrayEquals("the vault copy stays", data, store.openStream(marked).use { it.readBytes() })
    }

    @Test
    fun theDoneMarkAndTheWaitingListSurviveANewStoreAndOlderListsReadWithoutThem() {
        val store = store()
        val first = add(store, bytes(2_000))
        val second = add(store, bytes(3_000, seed = 5), name = "b.jpg")
        assertNull(first.driveFileId)
        assertFalse(first.waitingForDrive)
        assertTrue(store.markSentToDrive(first.id, "driveX", 123L))
        assertEquals(1, store.queueForDrive(listOf(second.id), ACCOUNT))
        assertTrue(store.setDriveSession(second.id, "session9"))

        val reopened = store().list().associateBy { it.id }

        assertEquals("driveX", reopened[first.id]!!.driveFileId)
        assertEquals(123L, reopened[first.id]!!.sentToDriveAtMs)
        assertTrue(reopened[second.id]!!.waitingForDrive)
        assertEquals("session9", reopened[second.id]!!.driveSession)
        assertFalse(store.markSentToDrive("gone0000", "driveY"))
        assertTrue(store.unqueueDrive(second.id))
        assertFalse(store().list().single { it.id == second.id }.waitingForDrive)
    }

    @Test
    fun aCopyDriveReportsWrongIsNotMarkedAsSentAndGoesToDrivesTrash(): Unit = runBlocking {
        val store = store()
        val entry = add(store, bytes(10_000))
        val drive = FakeDrive(corrupt = true)

        val outcome = VaultDrive(store, drive).send(entry)

        assertTrue(outcome is VaultDriveOutcome.TryLater)
        assertNull(store.list().single().driveFileId)
        assertEquals("every mismatched copy went to Drive's trash", 3, drive.trashed.size)
        assertTrue("no mismatched copy is left visible on Drive", drive.files.isEmpty())
        assertNull(store.list().single().driveBadFileId)
    }

    @Test
    fun aMismatchedCopyThatCannotBeTrashedYetBlocksNewUploadsUntilItIs(): Unit = runBlocking {
        val store = store()
        val data = bytes(10_000)
        val entry = add(store, data)
        val drive = FakeDrive(corrupt = true, trashFails = true)

        val first = VaultDrive(store, drive).send(entry)

        assertTrue(first is VaultDriveOutcome.TryLater)
        assertEquals("one upload, then it waits for the trash", 1, drive.sessionsStarted)
        val kept = store.list().single()
        assertEquals("drive1", kept.driveBadFileId)

        // Drive cannot trash yet: nothing new is uploaded.
        assertTrue(VaultDrive(store, drive).send(kept) is VaultDriveOutcome.TryLater)
        assertEquals(1, drive.sessionsStarted)

        // Drive is back to normal: the bad copy goes to the trash first, then a good copy is sent.
        drive.trashFails = false
        drive.corrupt = false
        val third = VaultDrive(store, drive).send(store.list().single())

        assertTrue(third is VaultDriveOutcome.Sent)
        assertEquals(listOf("drive1"), drive.trashed)
        assertArrayEquals(data, drive.files.values.single().second)
        assertNull(store.list().single().driveBadFileId)
    }

    @Test
    fun anInterruptedUploadResumesFromWhatDriveHas(): Unit = runBlocking {
        val store = store()
        val data = bytes(200_000)
        val entry = add(store, data)
        val drive = FakeDrive(failTimes = 1, dropAfter = 80_000)

        val outcome = VaultDrive(store, drive).send(entry)

        assertTrue(outcome is VaultDriveOutcome.Sent)
        assertEquals("one session for the whole file", 1, drive.sessionsStarted)
        assertEquals(listOf(0L, 80_000L), drive.offsets)
        assertArrayEquals(data, drive.files[(outcome as VaultDriveOutcome.Sent).driveFileId]!!.second)
    }

    @Test
    fun aSessionKeptFromAnEarlierRunResumesInsteadOfStartingAgain(): Unit = runBlocking {
        val store = store()
        val data = bytes(50_000)
        val entry = add(store, data)
        val drive = FakeDrive(failTimes = 3, dropAfter = 15_000)
        // An earlier run: every attempt drops, so the file keeps waiting with its session kept.
        val first = VaultDrive(store, drive).send(entry)
        assertTrue(first is VaultDriveOutcome.TryLater)
        val kept = store.list().single()
        assertEquals("session1", kept.driveSession)

        val second = VaultDrive(store, drive).send(kept)

        assertTrue(second is VaultDriveOutcome.Sent)
        assertEquals(1, drive.sessionsStarted)
        assertArrayEquals(data, drive.files.values.single().second)
    }

    @Test
    fun anUploadWhoseAnswerWasLostIsAcceptedWithoutASecondCopy(): Unit = runBlocking {
        val store = store()
        val entry = add(store, bytes(30_000))
        val drive = FakeDrive(loseAnswer = true)

        val outcome = VaultDrive(store, drive).send(entry)

        assertTrue(outcome is VaultDriveOutcome.Sent)
        assertEquals("Drive holds one copy", 1, drive.files.size)
        assertEquals(1, drive.sessionsStarted)
    }

    @Test
    fun aDropThatLastsKeepsTheFileWaitingForTheNextTry(): Unit = runBlocking {
        val store = store()
        val entry = add(store, bytes(10_000))
        store.queueForDrive(listOf(entry.id), ACCOUNT)

        val outcome = VaultDrive(store, FakeDrive(failTimes = 5)).send(store.list().single())

        assertTrue(outcome is VaultDriveOutcome.TryLater)
        assertTrue(store.list().single().waitingForDrive)
    }

    @Test
    fun aRefusalARetryCannotFixFailsAtOnce(): Unit = runBlocking {
        val store = store()
        val entry = add(store, bytes(10_000))
        val full = DriveHttpException(403, "storageQuotaExceeded", "The user's Drive storage quota has been exceeded.")

        val outcome = VaultDrive(store, FakeDrive(refuse = full)).send(entry)

        assertTrue(outcome is VaultDriveOutcome.Failed)
    }

    @Test
    fun aFileAlreadyOnDriveUnchangedIsNotSentAgain(): Unit = runBlocking {
        val store = store()
        val drive = FakeDrive()
        val sender = VaultDrive(store, drive)
        sender.send(add(store, bytes(4_000)))

        val again = sender.send(store.list().single())

        assertEquals(VaultDriveOutcome.AlreadyThere, again)
        assertEquals(1, drive.sessionsStarted)
    }

    @Test
    fun aVaultListThatCannotBeWrittenKeepsAnAlreadySentFileWaiting(): Unit = runBlocking {
        val store = store()
        val drive = FakeDrive()
        val sender = VaultDrive(store, drive)
        sender.send(add(store, bytes(4_000)))
        val marked = store.list().single()
        // A directory where the new list would be written: every list write fails until it goes.
        val blocker = File(root, VaultStore.INDEX_FILE + VaultStore.PART_SUFFIX).apply { mkdirs() }

        val outcome = sender.send(marked)

        assertTrue(outcome is VaultDriveOutcome.TryLater)
        blocker.delete()
        assertEquals(VaultDriveOutcome.AlreadyThere, sender.send(marked))
    }

    @Test
    fun aDriveCopyChangedToOtherBytesOfTheSameSizeIsSentAgain(): Unit = runBlocking {
        val store = store()
        val drive = FakeDrive()
        val sender = VaultDrive(store, drive)
        sender.send(add(store, bytes(4_000)))
        val (file, _) = drive.files.values.single()
        drive.files[file.id] = file.copy(md5 = "f".repeat(32)) to bytes(4_000, seed = 99)

        val again = sender.send(store.list().single())

        assertTrue(again is VaultDriveOutcome.Sent)
        assertEquals(2, drive.sessionsStarted)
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
        assertEquals(2, drive.sessionsStarted)
    }

    @Test
    fun aSendGoesOnlyToTheAccountThatConfirmedIt(): Unit = runBlocking {
        val store = store()
        val entry = add(store, bytes(2_000))
        store.queueForDrive(listOf(entry.id), ACCOUNT)
        assertEquals(ACCOUNT, store.list().single().driveAccount)

        val outcome = VaultDrive(store, FakeDrive(accountChanged = true)).send(store.list().single())

        assertTrue("another connected account gets nothing", outcome is VaultDriveOutcome.Failed)
        assertTrue((outcome as VaultDriveOutcome.Failed).reason.contains("account"))
    }

    @Test
    fun sendingAgainFromAnotherAccountStartsAFreshSendForIt() {
        val store = store()
        val entry = add(store, bytes(2_000))
        store.queueForDrive(listOf(entry.id), ACCOUNT)
        store.setDriveSession(entry.id, "sessionA")

        store.queueForDrive(listOf(entry.id), ACCOUNT.uppercase())
        assertEquals("the same account keeps its session", "sessionA", store.list().single().driveSession)

        store.queueForDrive(listOf(entry.id), "other@example.com")
        val now = store.list().single()
        assertEquals("other@example.com", now.driveAccount)
        assertNull("another account never resumes the first one's session", now.driveSession)
    }

    @Test
    fun aMissingDriveSignInStopsTheSendAndTheFileKeepsWaiting(): Unit = runBlocking {
        val store = store()
        val entry = add(store, bytes(1_000))
        store.queueForDrive(listOf(entry.id), ACCOUNT)
        try {
            VaultDrive(store, FakeDrive(signedOut = true)).send(store.list().single())
            fail("a missing sign-in must stop the send so the owner is asked to sign in")
        } catch (e: AuthRequiredException) {
            // Expected.
        }
        assertNull(store.list().single().driveFileId)
        assertTrue(store.list().single().waitingForDrive)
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
