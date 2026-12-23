package com.drivelift.app.transfer

import com.drivelift.app.drive.DriveFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveSaveToPhoneTest {
    private val sampleFile = DriveFile(
        id = "file-123",
        name = "Report",
        mimeType = "application/vnd.google-apps.document",
        size = 0L,
        md5 = null,
        trashed = false,
    )

    private val binaryFile = DriveFile(
        id = "bin-456",
        name = "clip.mp4",
        mimeType = "video/mp4",
        size = 30L * 1024L * 1024L,
        md5 = "abc123def456",
        trashed = false,
    )

    @Test
    fun rowForUsesDriveSavePrefixAndExportsWorkspaceDocsAsPdf() {
        val row = DriveSaveToPhone.rowFor(
            file = sampleFile,
            folderRelativePath = "Download/DriveLift",
            folderLabel = "DriveLift Downloads",
            accountHash = "acct1",
            nowMs = 1000L,
        )
        assertTrue(DriveSaveToPhone.isSave(row.mediaUri))
        assertEquals("Report.pdf", row.name)
        assertEquals("application/pdf", row.mime)
        assertEquals("file-123", row.driveFileId)
        assertEquals("Download/DriveLift", row.destFolderId)
        assertEquals("DriveLift Downloads", row.destLabel)
        assertFalse(DriveSaveToPhone.isSave("content://media/external/images/media/42"))
        assertFalse(DriveSaveToPhone.isSave("vault:item-1"))
    }

    @Test
    fun freeSpaceCheckGuardsKnownAndUnknownSizes() {
        assertFalse(DriveSaveToPhone.hasEnoughFreeSpace(0L, 1024L))
        assertFalse(DriveSaveToPhone.hasEnoughFreeSpace(50L * 1024L * 1024L, 0L))
        assertTrue(DriveSaveToPhone.hasEnoughFreeSpace(120L * 1024L * 1024L, 0L))
        assertFalse(DriveSaveToPhone.hasEnoughFreeSpace(40L * 1024L * 1024L, 30L * 1024L * 1024L))
        assertTrue(DriveSaveToPhone.hasEnoughFreeSpace(80L * 1024L * 1024L, 30L * 1024L * 1024L))
    }

    @Test
    fun mobileDataConfirmationMatchesSizeThresholdAndWorkspaceExports() {
        val small = binaryFile.copy(size = 5L * 1024L * 1024L)
        assertFalse(DriveSaveToPhone.needsMobileDataConfirm(listOf(binaryFile), onMobileData = false))
        assertFalse(DriveSaveToPhone.needsMobileDataConfirm(listOf(small), onMobileData = true))
        assertTrue(DriveSaveToPhone.needsMobileDataConfirm(listOf(binaryFile), onMobileData = true))
        assertTrue(DriveSaveToPhone.needsMobileDataConfirm(listOf(sampleFile), onMobileData = true))
        assertTrue(DriveSaveToPhone.needsMobileDataConfirm(List(6) { small }, onMobileData = true))
    }

    @Test
    fun verifySavedCopyChecksSizeAndMd5ForNormalFilesAndSizeOnlyForWorkspacePdf() {
        assertTrue(
            DriveSaveToPhone.verifySavedCopy(
                isWorkspacePdf = false,
                remoteSize = 100L,
                remoteMd5 = "DEADBEEF",
                downloadedBytes = 100L,
                readBackSize = 100L,
                readBackMd5 = "deadbeef",
            ) is DriveSaveToPhone.VerifyResult.Ok,
        )
        assertTrue(
            DriveSaveToPhone.verifySavedCopy(
                isWorkspacePdf = false,
                remoteSize = 100L,
                remoteMd5 = "deadbeef",
                downloadedBytes = 100L,
                readBackSize = 100L,
                readBackMd5 = "00000000",
            ) is DriveSaveToPhone.VerifyResult.Mismatch,
        )
        assertTrue(
            DriveSaveToPhone.verifySavedCopy(
                isWorkspacePdf = false,
                remoteSize = 100L,
                remoteMd5 = "deadbeef",
                downloadedBytes = 99L,
                readBackSize = 99L,
                readBackMd5 = "deadbeef",
            ) is DriveSaveToPhone.VerifyResult.Mismatch,
        )
        assertTrue(
            DriveSaveToPhone.verifySavedCopy(
                isWorkspacePdf = false,
                remoteSize = 100L,
                remoteMd5 = null,
                downloadedBytes = 100L,
                readBackSize = 100L,
                readBackMd5 = "deadbeef",
            ) is DriveSaveToPhone.VerifyResult.Mismatch,
        )
        assertTrue(
            DriveSaveToPhone.verifySavedCopy(
                isWorkspacePdf = true,
                remoteSize = 0L,
                remoteMd5 = null,
                downloadedBytes = 4096L,
                readBackSize = 4096L,
                readBackMd5 = "ignored-for-workspace-pdf",
            ) is DriveSaveToPhone.VerifyResult.Ok,
        )
        assertTrue(
            DriveSaveToPhone.verifySavedCopy(
                isWorkspacePdf = true,
                remoteSize = 0L,
                remoteMd5 = null,
                downloadedBytes = 0L,
                readBackSize = 0L,
                readBackMd5 = "empty",
            ) is DriveSaveToPhone.VerifyResult.Mismatch,
        )
    }

    @Test
    fun normalizeRelativePathUsesSingleTrailingSlashAndDefaultDownloadFolder() {
        assertEquals("Download/DriveLift/", DriveSaveToPhone.normalizeRelativePath(""))
        assertEquals("DCIM/Camera/", DriveSaveToPhone.normalizeRelativePath("DCIM\\Camera"))
        assertEquals("Documents/DriveLift/", DriveSaveToPhone.normalizeRelativePath("/Documents/DriveLift/"))
    }
}
