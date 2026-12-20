package com.drivelift.app.data

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.ui.moveResultMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The phone file browser's shared actions (owner, 20 December 2026, on the APKs & ZIPs details
 * sheet: "No option for delete or move?").
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalFileActionsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun aNewNameIsCheckedBeforeAnythingChanges() {
        val siblings = setOf("a.zip", "Report.pdf")
        assertNull(LocalFileActions.renameProblem("b.zip", "a.zip", siblings))
        assertEquals("Type a name.", LocalFileActions.renameProblem("  ", "a.zip", siblings))
        assertEquals("That is already its name.", LocalFileActions.renameProblem("a.zip", "a.zip", siblings))
        assertEquals("A name can't contain / or be . or ..", LocalFileActions.renameProblem("x/y", "a.zip", siblings))
        assertEquals("A name can't contain / or be . or ..", LocalFileActions.renameProblem("..", "a.zip", siblings))
        assertEquals("A file with that name is already in this folder.", LocalFileActions.renameProblem("report.PDF", "a.zip", siblings))
    }

    @Test
    fun renameKeepsTheFolderAndNeverOverwrites() = runBlocking {
        val dir = temp.newFolder("Download")
        val file = java.io.File(dir, "app.apk").apply { writeText("x") }
        java.io.File(dir, "taken.apk").writeText("y")
        assertTrue(LocalFileActions.rename(context, file.path, "taken.apk").isFailure)
        assertTrue(file.exists())
        val renamed = LocalFileActions.rename(context, file.path, "tool.apk").getOrThrow()
        assertEquals(java.io.File(dir, "tool.apk").path, renamed)
        assertFalse(file.exists())
        assertEquals("x", java.io.File(renamed).readText())
    }

    @Test
    fun moveGoesIntoAnotherFolderAndSkipsWhatItCannotDo() = runBlocking {
        val from = temp.newFolder("Download")
        val to = temp.newFolder("Archive")
        val a = java.io.File(from, "a.zip").apply { writeText("aaa") }
        val b = java.io.File(from, "b.zip").apply { writeText("bbb") }
        java.io.File(to, "b.zip").writeText("other")
        assertFalse(LocalFileActions.canMoveInto(a.path, from.path))
        assertTrue(LocalFileActions.canMoveInto(a.path, to.path))
        assertFalse(LocalFileActions.canMoveInto(from.path, java.io.File(from, "inner").path))

        val result = LocalFileActions.moveInto(context, listOf(a.path, b.path), to.path)
        assertEquals(listOf(java.io.File(to, "a.zip").path), result.moved)
        assertEquals(listOf("b.zip"), result.skipped)
        assertFalse(a.exists())
        assertTrue(b.exists())
        assertEquals("other", java.io.File(to, "b.zip").readText())
        assertEquals(
            "Moved 1 file. 1 stayed where it was (same folder, a file with that name is already there, or Android refused).",
            moveResultMessage(result),
        )
    }

    @Test
    fun oneFileHasTheSameIdUnderEveryMediaStoreAddress() {
        val addresses = LocalFileActions.sameFileAddresses(Uri.parse("content://media/external/file/42"))
        assertTrue(addresses.contains("content://media/external/file/42"))
        assertTrue(addresses.contains("content://media/external/images/media/42"))
        assertTrue(addresses.contains("content://media/external/video/media/42"))
        assertTrue(addresses.all { it.endsWith("/42") })
    }

    @Test
    fun aBrowsedFileBecomesATransfersRowLikeAPhoneFile() {
        val entry = LocalFsEntry(
            path = "/storage/emulated/0/Download/tool.apk", name = "tool.apk", isDirectory = false,
            sizeBytes = 1234, lastModifiedMs = 99, fileType = LocalFileType.APK,
            mimeType = "application/vnd.android.package-archive",
        )
        val row = LocalFileActions.transferRow(entry, Uri.parse("content://media/external/file/7"), com.drivelift.app.transfer.Destination.Auto)
        assertEquals("content://media/external/file/7", row.mediaUri)
        assertEquals("Download", row.bucketName)
        assertEquals(1234L, row.size)
        assertNull(row.destFolderId)
        val item = LocalFileActions.sendItem(entry)
        assertEquals("/storage/emulated/0/Download/tool.apk", item.filePath)
    }

    // Codex P1 on PR #214: a photo or video gets the same address as on the Phone screen and in
    // Transfers, so the queue's duplicate and removal checks see one file.
    @Test
    fun photosAndVideosShareThePhoneScreensAddressAndOnlyTheyMoveToDrive() {
        val image = android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
        val video = android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
        val none = android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_NONE
        assertEquals("content://media/external/images/media/7", LocalFileActions.canonicalUri(7L, image).toString())
        assertEquals("content://media/external/video/media/7", LocalFileActions.canonicalUri(7L, video).toString())
        assertEquals("content://media/external/file/7", LocalFileActions.canonicalUri(7L, none).toString())
        assertTrue(LocalFileActions.movesToDrive("image/jpeg"))
        assertTrue(LocalFileActions.movesToDrive("video/mp4"))
        assertFalse(LocalFileActions.movesToDrive("application/vnd.android.package-archive"))
        assertFalse(LocalFileActions.movesToDrive("application/zip"))
    }

    // Codex P1 on PR #214: Android's trash takes only image, video and audio addresses.
    @Test
    fun onlyMediaAddressesGoToAndroidsTrash() {
        assertTrue(LocalFileActions.trashable(Uri.parse("content://media/external/images/media/7")))
        assertTrue(LocalFileActions.trashable(Uri.parse("content://media/external/video/media/7")))
        assertTrue(LocalFileActions.trashable(Uri.parse("content://media/external/audio/media/7")))
        assertFalse(LocalFileActions.trashable(Uri.parse("content://media/external/file/7")))
    }

    @Test
    fun deletingForGoodRemovesOnlyFilesThatExist() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dir = temp.newFolder("Download")
        val apk = java.io.File(dir, "tool.apk").apply { writeText("x") }
        val gone = java.io.File(dir, "gone.zip")
        val done = LocalFileActions.deleteForGood(context, listOf(apk.path, gone.path, dir.path))
        assertEquals(listOf("tool.apk"), done)
        assertFalse(apk.exists())
        assertTrue(dir.exists())
    }

    // Codex on PR #214: transfers are asked again just before each file moves.
    @Test
    fun aFileATransferNeedsAtItsTurnStaysWhereItIs() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val from = temp.newFolder("From")
        val to = temp.newFolder("To")
        val a = java.io.File(from, "a.jpg").apply { writeText("a") }
        val b = java.io.File(from, "b.jpg").apply { writeText("b") }
        val asked = mutableListOf<String>()
        val result = LocalFileActions.moveInto(context, listOf(a.path, b.path), to.path) { path ->
            asked += path
            // b is queued for a transfer while a is moving.
            path != b.path
        }
        assertEquals(listOf(a.path, b.path), asked)
        assertEquals(listOf(java.io.File(to, "a.jpg").path), result.moved)
        assertEquals(listOf("b.jpg"), result.held)
        assertTrue(b.exists())
        assertTrue(com.drivelift.app.ui.moveResultMessage(result).contains("1 kept: a transfer still needs it."))
    }
}
