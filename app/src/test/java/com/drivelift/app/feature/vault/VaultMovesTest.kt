package com.drivelift.app.feature.vault

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.data.ALL_MIGRATIONS
import com.drivelift.app.data.AppDatabase
import com.drivelift.app.data.SourceMissingException
import com.drivelift.app.data.TransferStatus
import com.drivelift.app.drive.DriveFile
import com.drivelift.app.feature.savelink.SecretBox
import com.drivelift.app.feature.vault.engine.SealedKeysetVaultKeys
import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.feature.vault.engine.VaultImportResult
import com.drivelift.app.feature.vault.engine.VaultStore
import com.drivelift.app.transfer.Destination
import com.drivelift.app.transfer.DriveCopyFence
import kotlinx.coroutines.runBlocking
import org.junit.After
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
import java.io.IOException
import java.security.MessageDigest
import java.util.Random
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Owner's ask, 20 December 2026: Move to Drive from the vault works like the Phone screen's, through
 * the same Transfers queue, and "once moved from vault to drive the file should be verified &
 * removed as already working in the app". Nothing leaves the vault before its Drive copy is checked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VaultMovesTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var db: AppDatabase
    private lateinit var store: VaultStore
    private val fence = DriveCopyFence()
    private val data = ByteArray(300_000).also { Random(5).nextBytes(it) }
    private val md5 = MessageDigest.getInstance("MD5").digest(data).joinToString("") { "%02x".format(it) }
    private var nextId = 0

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .addMigrations(*ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        val dir = temp.newFolder("vault")
        store = VaultStore(
            root = dir,
            keys = SealedKeysetVaultKeys(dir, MemoryBox()),
            clock = { 7_000L },
            newId = { "move%08d".format(++nextId) },
        )
    }

    @After
    fun tearDown() = db.close()

    private fun addVideo(): VaultEntry {
        val result = store.import(ByteArrayInputStream(data), "Family trip.mp4", "video/mp4", data.size.toLong())
        return (result as VaultImportResult.Verified).entry
    }

    /** Queues [entry] like the vault's Move to Drive and walks its row to [status] with a Drive copy. */
    private suspend fun rowAt(entry: VaultEntry, status: TransferStatus): Long {
        db.transfers().insertAll(listOf(VaultMoves.rowFor(entry, Destination(null, VaultViewModel.AUTO_LABEL))))
        val row = db.transfers().byStatus(TransferStatus.QUEUED.name, 10).single()
        db.transfers().markUploaded(row.id, "drive-copy-1")
        if (status == TransferStatus.VERIFIED) db.transfers().setStatus(row.id, TransferStatus.VERIFIED.name, null)
        return row.id
    }

    private fun copy(size: Long = data.size.toLong(), md5: String? = this.md5, trashed: Boolean = false) =
        DriveFile("drive-copy-1", "Family trip.mp4", "video/mp4", size, md5, trashed)

    @Test
    fun aVaultRowGoesToAutoOrganizeVaultAndNeverCarriesTheRealName() {
        val entry = addVideo()
        val row = VaultMoves.rowFor(entry, Destination(null, VaultViewModel.AUTO_LABEL))
        assertEquals("vault:${entry.id}", row.mediaUri)
        assertTrue(VaultMoves.isVault(row.mediaUri))
        assertEquals(entry.id, VaultMoves.idOf(row.mediaUri))
        assertEquals("Vault video", row.name)
        assertFalse(row.name.contains("Family"))
        assertEquals(VaultMoves.FOLDER, row.bucketName)
        assertNull(row.destFolderId)
        assertEquals("DriveLift Backup / Vault", row.destLabel)
        assertEquals(data.size.toLong(), row.size)
        assertNull(VaultMoves.idOf("content://media/external/video/media/4"))
    }

    @Test
    fun theUploadReadsTheVaultCopyFromAnyOffset() {
        val entry = addVideo()
        val tail = VaultMoves.openAt(store, entry, 123_456).use { it.readBytes() }
        assertTrue(data.copyOfRange(123_456, data.size).contentEquals(tail))
    }

    @Test
    fun theCheckReadsTheVaultCopyInFullAndRefusesOneThatChanged() {
        val entry = addVideo()
        val local = VaultMoves.readCopy(store, entry)
        assertEquals(data.size.toLong(), local.size)
        assertEquals(md5, local.md5)
        try {
            VaultMoves.readCopy(store, entry.copy(sha256 = "0".repeat(64)))
            fail("a copy that reads back different must not be checked")
        } catch (e: SourceMissingException) {
            assertEquals(VaultMoves.READ_BACK_DIFFERS, e.message)
        }
    }

    @Test
    fun aFileJustVerifiedLeavesTheVaultAndItsRowShowsRemoved() = runBlocking {
        val entry = addVideo()
        val id = rowAt(entry, TransferStatus.VERIFIED)
        val local = VaultMoves.readCopy(store, entry)
        var lookups = 0
        val done = VaultMoves.finish(db.transfers().get(id)!!, store, db.transfers(), fence, { lookups++; copy() }, local)
        assertEquals(VaultMoves.Finish.REMOVED, done)
        // The Drive copy is looked up again after it is reserved, right before the vault file goes.
        assertEquals(1, lookups)
        assertTrue(store.list().none { it.id == entry.id })
        assertEquals(TransferStatus.REMOVED.name, db.transfers().get(id)!!.status)
    }

    @Test
    fun aDriveCopyChangedByAnotherAppDuringTheCheckKeepsTheVaultFile() = runBlocking {
        val entry = addVideo()
        val id = rowAt(entry, TransferStatus.VERIFIED)
        val local = VaultMoves.readCopy(store, entry)
        val done = VaultMoves.finish(db.transfers().get(id)!!, store, db.transfers(), fence, { copy(trashed = true) }, local)
        assertEquals(VaultMoves.Finish.KEPT, done)
        assertTrue(store.list().any { it.id == entry.id })
    }

    @Test
    fun aMismatchedCopyFromTheOldSenderIsTrashedBeforeItsVaultFileCanLeave() = runBlocking {
        val entry = addVideo()
        // What preview.94's sender recorded: a mismatched copy still to be trashed, for its account.
        writeLegacyBadCopy(entry.id, "bad-copy", "owner@example.com")
        val id = rowAt(entry, TransferStatus.VERIFIED)
        assertEquals(
            VaultMoves.Finish.LATER,
            VaultMoves.finish(db.transfers().get(id)!!, store, db.transfers(), fence, { copy() }, VaultMoves.readCopy(store, entry)),
        )
        assertTrue(store.list().any { it.id == entry.id })
        assertTrue(VaultMoves.hasLegacyBadCopies(store))
        // A trash that fails keeps the record.
        assertEquals(1, VaultMoves.cleanLegacyBadCopies(store) { _, _ -> throw IOException("offline") })
        assertEquals("bad-copy", store.list().single().driveBadFileId)
        val trashed = mutableListOf<Pair<String, String>>()
        assertEquals(0, VaultMoves.cleanLegacyBadCopies(store) { file, account -> trashed += file to account })
        assertEquals(listOf("bad-copy" to "owner@example.com"), trashed)
        assertFalse(VaultMoves.hasLegacyBadCopies(store))
        assertNull(store.list().single().driveBadFileId)
        assertEquals(
            VaultMoves.Finish.REMOVED,
            VaultMoves.finish(db.transfers().get(id)!!, store, db.transfers(), fence, { copy() }, VaultMoves.readCopy(store, entry)),
        )
    }

    @Test
    fun endingAnOldSendKeepsTheAccountOfACopyStillToBeTrashed() {
        val entry = addVideo()
        writeLegacyBadCopy(entry.id, "bad-copy", "owner@example.com", queued = true)
        assertEquals(1, store.clearLegacyDriveQueue())
        val after = store.list().single()
        assertFalse(after.waitingForDrive)
        assertEquals("bad-copy", after.driveBadFileId)
        assertEquals("owner@example.com", after.driveAccount)
    }

    /** Writes the fields preview.94's sender kept, through the store's own index format. */
    private fun writeLegacyBadCopy(id: String, bad: String, account: String, queued: Boolean = false) {
        val method = VaultStore::class.java.getDeclaredMethod("writeIndex", com.google.crypto.tink.StreamingAead::class.java, List::class.java)
        method.isAccessible = true
        val keysField = VaultStore::class.java.getDeclaredField("keys").apply { isAccessible = true }
        val aead = (keysField.get(store) as com.drivelift.app.feature.vault.engine.VaultKeys).streamingAead()
        val entries = store.list().map {
            if (it.id == id) it.copy(driveBadFileId = bad, driveAccount = account, driveQueuedAtMs = if (queued) 9L else 0L) else it
        }
        method.invoke(store, aead, entries)
    }

    @Test
    fun nothingLeavesTheVaultBeforeItsDriveCopyIsVerified() = runBlocking {
        val entry = addVideo()
        val id = rowAt(entry, TransferStatus.UPLOADED)
        val done = VaultMoves.finish(db.transfers().get(id)!!, store, db.transfers(), fence, { copy() })
        assertEquals(VaultMoves.Finish.LATER, done)
        assertTrue(store.list().any { it.id == entry.id })
        assertEquals(TransferStatus.UPLOADED.name, db.transfers().get(id)!!.status)
    }

    @Test
    fun anEarlierVerifiedRowIsCheckedAgainBeforeTheFileLeaves() = runBlocking {
        val entry = addVideo()
        val id = rowAt(entry, TransferStatus.VERIFIED)
        assertEquals(listOf(id), VaultMoves.verifiedRows(db.transfers()).map { it.id })
        val done = VaultMoves.finish(db.transfers().get(id)!!, store, db.transfers(), fence, { copy() })
        assertEquals(VaultMoves.Finish.REMOVED, done)
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun verifiedPhoneFilesNeverHideAVaultRowFromTheFinishingPass() = runBlocking {
        val phone = (1..2_100).map { i ->
            com.drivelift.app.data.TransferEntity(
                mediaUri = "content://media/external/images/media/$i", name = "p$i.jpg", mime = "image/jpeg", size = 1,
                dateModifiedMs = 1, dateTakenMs = 1, bucketName = "Camera", destFolderId = null, destLabel = "Auto",
                status = TransferStatus.VERIFIED.name, driveFileId = "d$i",
            )
        }
        db.transfers().insertAll(phone)
        val entry = addVideo()
        db.transfers().insertAll(
            listOf(VaultMoves.rowFor(entry, Destination(null, VaultViewModel.AUTO_LABEL)).copy(status = TransferStatus.VERIFIED.name, driveFileId = "drive-copy-1")),
        )
        assertEquals(listOf(VaultMoves.uriFor(entry.id)), VaultMoves.verifiedRows(db.transfers()).map { it.mediaUri })
    }

    @Test
    fun verifiedVaultRowsNeverHoldBackPhoneFilesFromTheRemovalPrompt() = runBlocking {
        val vault = (1..250).map { i ->
            VaultMoves.rowFor(addVideo(), Destination(null, VaultViewModel.AUTO_LABEL))
                .copy(status = TransferStatus.VERIFIED.name, driveFileId = "v$i")
        }
        db.transfers().insertAll(vault)
        db.transfers().insertAll(
            listOf(
                com.drivelift.app.data.TransferEntity(
                    mediaUri = "content://media/external/images/media/9", name = "p.jpg", mime = "image/jpeg", size = 1,
                    dateModifiedMs = 1, dateTakenMs = 1, bucketName = "Camera", destFolderId = null, destLabel = "Auto",
                    status = TransferStatus.VERIFIED.name, driveFileId = "d9",
                ),
            ),
        )
        val forPrompt = db.transfers().byStatusWithoutPrefix(TransferStatus.VERIFIED.name, VaultMoves.PREFIX, 200)
        assertEquals(listOf("content://media/external/images/media/9"), forPrompt.map { it.mediaUri })
    }

    @Test
    fun aDriveCopyThatIsGoneTrashedOrDifferentKeepsTheVaultFile() = runBlocking {
        for (there in listOf<DriveFile?>(null, copy(trashed = true), copy(md5 = "f".repeat(32)), copy(size = 1))) {
            val entry = addVideo()
            val id = rowAt(entry, TransferStatus.VERIFIED)
            val done = VaultMoves.finish(db.transfers().get(id)!!, store, db.transfers(), fence, { there })
            assertEquals(VaultMoves.Finish.KEPT, done)
            assertTrue(store.list().any { it.id == entry.id })
            val row = db.transfers().get(id)!!
            assertEquals(TransferStatus.FAILED.name, row.status)
            assertEquals(VaultMoves.DRIVE_COPY_CHANGED, row.lastError)
            db.transfers().clearFinished()
        }
    }

    @Test
    fun aDriveThatCannotBeReachedLeavesTheRowForTheNextPass() = runBlocking {
        val entry = addVideo()
        val id = rowAt(entry, TransferStatus.VERIFIED)
        val done = VaultMoves.finish(db.transfers().get(id)!!, store, db.transfers(), fence, { throw IOException("offline") })
        assertEquals(VaultMoves.Finish.LATER, done)
        assertTrue(store.list().any { it.id == entry.id })
        assertEquals(TransferStatus.VERIFIED.name, db.transfers().get(id)!!.status)
    }

    @Test
    fun aDriveCopyBeingTrashedKeepsTheVaultFile() = runBlocking {
        val entry = addVideo()
        val id = rowAt(entry, TransferStatus.VERIFIED)
        assertTrue(fence.beginTrash("drive-copy-1"))
        val done = VaultMoves.finish(db.transfers().get(id)!!, store, db.transfers(), fence, { copy() }, VaultMoves.readCopy(store, entry))
        assertEquals(VaultMoves.Finish.LATER, done)
        assertTrue(store.list().any { it.id == entry.id })
        fence.endTrash("drive-copy-1", trashedNow = false)
    }

    @Test
    fun aVaultFileAlreadyDeletedThereClosesItsRow() = runBlocking {
        val entry = addVideo()
        val id = rowAt(entry, TransferStatus.VERIFIED)
        assertTrue(store.delete(entry))
        val done = VaultMoves.finish(db.transfers().get(id)!!, store, db.transfers(), fence, { copy() })
        assertEquals(VaultMoves.Finish.REMOVED, done)
        assertEquals(TransferStatus.REMOVED.name, db.transfers().get(id)!!.status)
    }

    @Test
    fun aRowForAFileNoLongerInTheVaultFailsWithTheReason() {
        try {
            VaultMoves.entryFor(store, VaultMoves.uriFor("gone"))
            fail("a missing vault file must end its row")
        } catch (e: SourceMissingException) {
            assertEquals(VaultMoves.NOT_IN_VAULT, e.message)
        }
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
