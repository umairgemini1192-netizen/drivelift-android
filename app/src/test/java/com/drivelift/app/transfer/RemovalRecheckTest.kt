package com.drivelift.app.transfer

import com.drivelift.app.data.TransferEntity
import com.drivelift.app.data.TransferStatus
import com.drivelift.app.drive.DriveFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Issue #2: a verified file is checked against Drive again, just before it may leave the phone. */
class RemovalRecheckTest {
    private val row = TransferEntity(
        id = 7, mediaUri = "content://media/external/images/media/7", name = "IMG_7.jpg", mime = "image/jpeg",
        size = 1_000, dateModifiedMs = 0, dateTakenMs = 0, bucketName = "Camera", destFolderId = "f",
        destLabel = "Camera", status = TransferStatus.VERIFIED.name, driveFileId = "drive-7",
    )
    private val copy = DriveFile(id = "drive-7", name = "IMG_7.jpg", mimeType = "image/jpeg", size = 1_000, md5 = "abc", trashed = false)
    private val same = LocalCopy(size = 1_000, md5 = "ABC")

    private fun check(remote: suspend (String) -> DriveFile?, local: suspend (TransferEntity) -> LocalCopy) =
        runBlocking { FreshRemovalCheck(remote, local).check(row) }

    @Test
    fun unchangedCopiesStillMatch() {
        assertEquals(Recheck.Match, check({ copy }, { same }))
    }

    @Test
    fun aSameSizeEditOnThePhoneKeepsBothCopies() {
        assertEquals(Recheck.Changed(FreshRemovalCheck.CHANGED), check({ copy }, { LocalCopy(1_000, "def") }))
    }

    @Test
    fun aDriveCopyThatIsGoneOrTrashedKeepsThePhoneFile() {
        assertEquals(Recheck.Changed(FreshRemovalCheck.COPY_GONE), check({ null }, { same }))
        assertEquals(Recheck.Changed(FreshRemovalCheck.COPY_TRASHED), check({ copy.copy(trashed = true) }, { same }))
        assertEquals(
            Recheck.Changed(FreshRemovalCheck.COPY_GONE),
            runBlocking { FreshRemovalCheck({ copy }, { same }).check(row.copy(driveFileId = null)) },
        )
    }

    @Test
    fun aDriveCopyWithNoChecksumIsNotProof() {
        assertEquals(Recheck.Changed(FreshRemovalCheck.CHANGED), check({ copy.copy(md5 = null) }, { same }))
    }

    @Test
    fun offlineOrUnreadableChangesNothing() {
        assertEquals(Recheck.Unknown(FreshRemovalCheck.DRIVE_UNREACHABLE), check({ throw IOException("offline") }, { same }))
        assertEquals(Recheck.Unknown(FreshRemovalCheck.PHONE_UNREADABLE), check({ copy }, { throw IOException("gone") }))
    }

    @Test
    fun batchIsBoundedByCountAndBytesButNeverEmpty() {
        val rows = (1..5).map { row.copy(id = it.toLong(), size = 400) }
        assertEquals(3, boundRemovalBatch(rows, maxFiles = 3, maxBytes = 10_000).size)
        assertEquals(2, boundRemovalBatch(rows, maxFiles = 10, maxBytes = 1_000).size)
        val big = listOf(row.copy(size = 5_000), row.copy(id = 8, size = 1))
        assertEquals(listOf(big[0]), boundRemovalBatch(big, maxFiles = 10, maxBytes = 1_000))
        assertTrue(boundRemovalBatch(emptyList(), 10, 10).isEmpty())
    }

    @Test
    fun theNoteSaysWhatWasHeldBack() {
        assertNull(TransferRepository.removalNote(0, emptyList()))
        assertEquals(
            "1 file changed since it was checked, so both copies were kept. It is under Failed with the reason.",
            TransferRepository.removalNote(1, emptyList()),
        )
        assertEquals(
            "2 files stay on the phone for now: Drive could not be reached.",
            TransferRepository.removalNote(0, listOf(FreshRemovalCheck.DRIVE_UNREACHABLE, FreshRemovalCheck.DRIVE_UNREACHABLE)),
        )
    }
}
