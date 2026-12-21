package com.drivelift.app.ui

import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.drivelift.app.data.CLIP_FOLDER
import com.drivelift.app.drive.DriveFile
import com.drivelift.app.drive.GOOGLE_VIDS_MIME
import com.drivelift.app.drive.driveDownloadFileName
import com.drivelift.app.transfer.Destination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class DriveVideoEditTest {
    @get:Rule
    val temp = TemporaryFolder()

    @get:Rule
    val compose = createEmptyComposeRule()

    private val mb = 1024L * 1024L
    private val gb = 1024L * mb

    private fun pump() = repeat(6) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }

    private fun sampleFile(id: String = "abc123", name: String = "trip.mp4", size: Long = 200L * mb) =
        DriveFile(
            id = id,
            name = name,
            mimeType = "video/mp4",
            size = size,
            md5 = null,
            trashed = false,
            parentId = "folder_99",
        )

    @Test
    fun freeSpaceCheckCoversKnownBoundaryUnknownAndOverflow() {
        // Small file (10 MB): 10 MB + 50 MB floor margin = 60 MB.
        assertEquals(60L * mb, driveEditRequiredBytes(10L * mb))
        assertTrue(driveEditSpaceFits(60L * mb, 10L * mb))
        assertFalse(driveEditSpaceFits(60L * mb - 1L, 10L * mb))

        // Medium file (200 MB): 200 MB + 100 MB (50%) = 300 MB.
        assertEquals(300L * mb, driveEditRequiredBytes(200L * mb))
        assertTrue(driveEditSpaceFits(300L * mb, 200L * mb))
        assertFalse(driveEditSpaceFits(300L * mb - 1L, 200L * mb))

        // Large file (2 GB): 2 GB + 1 GB = 3 GB.
        assertEquals(3L * gb, driveEditRequiredBytes(2L * gb))
        assertTrue(driveEditSpaceFits(3L * gb, 2L * gb))
        assertFalse(driveEditSpaceFits(3L * gb - 1L, 2L * gb))

        // Unknown sizes require the 100 MB floor.
        assertEquals(DRIVE_EDIT_UNKNOWN_MIN_BYTES, driveEditRequiredBytes(0L))
        assertEquals(DRIVE_EDIT_UNKNOWN_MIN_BYTES, driveEditRequiredBytes(-1L))
        assertTrue(driveEditSpaceFits(DRIVE_EDIT_UNKNOWN_MIN_BYTES, 0L))
        assertFalse(driveEditSpaceFits(DRIVE_EDIT_UNKNOWN_MIN_BYTES - 1L, 0L))

        // Zero/negative free space and huge file size never overflow or pass.
        assertFalse(driveEditSpaceFits(0L, 10L * mb))
        assertFalse(driveEditSpaceFits(-100L, 10L * mb))
        assertEquals(Long.MAX_VALUE, driveEditRequiredBytes(Long.MAX_VALUE))
        assertFalse(driveEditSpaceFits(100L * gb, Long.MAX_VALUE))
    }

    @Test
    fun mobileDataPromptOnlyFiresOnMobileForLargeOrUnknownFiles() {
        assertFalse(shouldConfirmMobileDownload(500L * mb, onMobileData = false))
        assertFalse(shouldConfirmMobileDownload(0L, onMobileData = false))
        assertFalse(shouldConfirmMobileDownload(DRIVE_EDIT_MOBILE_WARN_BYTES - 1L, onMobileData = true))
        assertTrue(shouldConfirmMobileDownload(DRIVE_EDIT_MOBILE_WARN_BYTES, onMobileData = true))
        assertTrue(shouldConfirmMobileDownload(500L * mb, onMobileData = true))
        assertTrue(shouldConfirmMobileDownload(0L, onMobileData = true))
        assertTrue(shouldConfirmMobileDownload(-1L, onMobileData = true))
    }

    @Test
    fun tempCachePathsCleanupAndSweepRemovePartialsWithoutColliding() {
        val cacheDir = temp.newFolder("cache")
        val f1 = sampleFile(id = "id1", name = "clip.mp4")
        val f2 = sampleFile(id = "id2", name = "clip.mp4")
        val p1 = driveEditCacheFile(cacheDir, f1)
        val p2 = driveEditCacheFile(cacheDir, f2)
        assertNotEquals(p1.path, p2.path)

        p1.parentFile!!.mkdirs()
        p1.writeBytes(byteArrayOf(1, 2, 3))
        val p1Part = File(p1.parentFile, "${p1.name}.part").apply { writeBytes(byteArrayOf(4, 5)) }
        p2.writeBytes(byteArrayOf(6, 7))

        // Sweep keeps p2 and deletes p1 + p1.part.
        sweepDriveEditCache(cacheDir, keep = p2)
        assertFalse(p1.exists())
        assertFalse(p1Part.exists())
        assertTrue(p2.exists())

        // Direct cleanup removes p2 and its .part sibling.
        val p2Part = File(p2.parentFile, "${p2.name}.part").apply { writeBytes(byteArrayOf(8)) }
        cleanupDriveEditFile(p2)
        assertFalse(p2.exists())
        assertFalse(p2Part.exists())
    }

    @Test
    fun perAttemptFilesIsolateCancelledDownloadCleanup() {
        val cacheDir = temp.newFolder("attempt-cache")
        val f = sampleFile(id = "vid1", name = "clip.mp4")
        val attempt1 = driveEditAttemptFile(cacheDir, f, attemptId = 1)
        val attempt2 = driveEditAttemptFile(cacheDir, f, attemptId = 2)
        assertNotEquals(attempt1.path, attempt2.path)

        attempt1.parentFile!!.mkdirs()
        attempt1.writeBytes(byteArrayOf(1))
        val part1 = File(attempt1.parentFile, "${attempt1.name}.part").apply { writeBytes(byteArrayOf(2)) }
        attempt2.writeBytes(byteArrayOf(3))
        val part2 = File(attempt2.parentFile, "${attempt2.name}.part").apply { writeBytes(byteArrayOf(4)) }

        cleanupDriveEditFile(attempt1)
        assertFalse(attempt1.exists())
        assertFalse(part1.exists())
        assertTrue(attempt2.exists())
        assertTrue(part2.exists())
    }

    @Test
    fun driveDraftIdentitySurvivesReDownloadAndRejectsOtherAccountsOrRevisions() {
        val fileV1 = sampleFile(id = "vid42", name = "trip.mp4", size = 50L * mb).copy(
            md5 = "aaa111",
            modifiedTime = "2026-12-20T10:00:00Z",
        )
        val fileV2 = fileV1.copy(md5 = "bbb222", modifiedTime = "2026-12-21T10:00:00Z")
        val idA1 = driveEditDraftId("acctA", fileV1)
        val idA1Again = driveEditDraftId("acctA", fileV1)
        val idA2 = driveEditDraftId("acctA", fileV2)
        val idB1 = driveEditDraftId("acctB", fileV1)

        assertEquals(idA1, idA1Again)
        assertNotEquals(idA1, idA2)
        assertNotEquals(idA1, idB1)

        val oldMedia = com.drivelift.app.feature.editor.EditorMedia(
            id = "m1",
            uri = "file:///cache/vid42_a1_11111111_trip.mp4",
            name = "trip.mp4",
            durationUs = 10_000_000L,
            sizeBytes = 50L * mb,
            modifiedMs = 1_000L,
        )
        val savedProject = com.drivelift.app.feature.editor.EditorProject.startingWith(idA1, "trip.mp4", oldMedia)
        val newMedia = oldMedia.copy(uri = "file:///cache/vid42_a2_22222222_trip.mp4", modifiedMs = 2_000L)

        val rebound = rebindDriveDraft(savedProject, idA1, newMedia, driveSizeBytes = 50L * mb)
        assertEquals(newMedia.uri, rebound?.mediaById("m1")?.uri)
        assertEquals(2_000L, rebound?.mediaById("m1")?.modifiedMs)

        // Wrong draft id or mismatched byte size is rejected.
        org.junit.Assert.assertNull(rebindDriveDraft(savedProject, idA2, newMedia, driveSizeBytes = 50L * mb))
        org.junit.Assert.assertNull(rebindDriveDraft(savedProject, idA1, newMedia.copy(sizeBytes = 51L * mb), driveSizeBytes = 50L * mb))
    }

    @Test
    fun googleVidsDownloadNameGetsMp4Extension() {
        val vid = DriveFile(
            id = "v1",
            name = "Demo Vid",
            mimeType = GOOGLE_VIDS_MIME,
            size = 1234L,
            md5 = null,
            trashed = false,
        )
        assertEquals("Demo Vid.mp4", driveDownloadFileName(vid))
        assertEquals("Demo Vid.mp4", driveDownloadFileName(vid.copy(name = "Demo Vid.mp4")))
    }

    @Test
    fun driveExportTransferRowTargetsExactSourceFolder() {
        val uri = Uri.parse("content://media/external/video/media/42")
        val dest = Destination(folderId = "folder_99", label = "My Drive / Trips")
        val row = driveExportTransferRow(uri, "trip_edit_20261222_010203.mp4", 98765L, dest, nowMs = 1_000L)
        assertEquals(uri.toString(), row.mediaUri)
        assertEquals("trip_edit_20261222_010203.mp4", row.name)
        assertEquals("video/mp4", row.mime)
        assertEquals(98765L, row.size)
        assertEquals(CLIP_FOLDER, row.bucketName)
        assertEquals("folder_99", row.destFolderId)
        assertEquals("My Drive / Trips", row.destLabel)
    }

    @Test
    fun downloadDialogUsesSharedGaugeAndCancelCallback() {
        var cancelled = false
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        DriveEditDownloadDialog(
                            fileName = "trip.mp4",
                            downloadedBytes = 50L * mb,
                            totalBytes = 100L * mb,
                            error = null,
                            onRetry = {},
                            onCancel = { cancelled = true },
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("drive-edit-download-dialog").assertExists()
            compose.onNodeWithTag("drive-edit-download-gauge").assertExists()
            compose.onNodeWithText("50%").assertExists()
            compose.onNodeWithTag("drive-edit-download-cancel").performClick()
            pump()
        }
        assertTrue(cancelled)
    }

    @Test
    fun mobileDataAndSavedExportDialogsInvokeExpectedActions() {
        var confirmed = false
        var moved = false
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        DriveEditMobileDataDialog(
                            fileName = "trip.mp4",
                            fileSizeBytes = 120L * mb,
                            onConfirm = { confirmed = true },
                            onCancel = {},
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("drive-edit-mobile-dialog").assertExists()
            compose.onNodeWithTag("drive-edit-mobile-confirm").performClick()
            pump()
        }
        assertTrue(confirmed)

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        EditorExportDialog(
                            wholeUs = 10_000_000L,
                            selectionUs = null,
                            exporting = false,
                            progress = null,
                            onExport = {},
                            onCancel = {},
                            moveToDriveFolder = "My Drive / Trips",
                            savedResult = ClipResult.Saved(
                                name = "trip_edit.mp4",
                                note = null,
                                uri = Uri.parse("content://media/external/video/media/7"),
                                sizeBytes = 42L * mb,
                            ),
                            onMoveToDrive = { moved = true },
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-editor-export-saved-dialog").assertExists()
            compose.onNodeWithText("Move to Drive").assertExists()
            compose.onNodeWithTag("video-editor-export-move-to-drive").performClick()
            pump()
        }
        assertTrue(moved)
    }

    @Test
    fun longDriveNamesFitAndroidsFileNameLimit() {
        // Codex P2: a 220-byte name plus the id, attempt and ".part" stays under 255 bytes.
        val long = "a".repeat(216) + ".mp4"
        val file = DriveFile(id = "1".repeat(33), name = long, mimeType = "video/mp4", size = 10L, md5 = null, trashed = false)
        val attempt = driveEditAttemptFile(java.io.File("/cache"), file, 12)
        assertTrue((attempt.name + ".part").toByteArray(Charsets.UTF_8).size <= 255)
        assertTrue(attempt.name.endsWith(".mp4"))
        // Non-Latin names are cut on whole characters.
        val urdu = fitUtf8("\u0627".repeat(200) + ".mp4")
        assertTrue(urdu.toByteArray(Charsets.UTF_8).size <= DRIVE_EDIT_NAME_MAX_BYTES)
        assertTrue(urdu.endsWith(".mp4"))
        assertEquals("short.mp4", fitUtf8("short.mp4"))
    }
}
