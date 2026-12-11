package com.drivelift.app.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.data.InAppViewerKind
import com.drivelift.app.drive.AuthRequiredException
import com.drivelift.app.drive.DriveAbout
import com.drivelift.app.drive.DriveClient
import com.drivelift.app.drive.DriveFile
import com.drivelift.app.drive.DriveFolders
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * In-app viewers for files that are not photos or videos (owner request, 10 December 2026): Drive
 * text, ZIP and PDF files open inside DriveLift, and so do phone files picked in the explorer.
 * All files and names are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class InAppFileViewerTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: DriveLiftApp get() = ApplicationProvider.getApplicationContext()

    private val notes = DriveFile("txt-1", "Packing notes.txt", "text/plain", 64, "00", false)
    private val archive = DriveFile("zip-1", "Trip photos.zip", "application/zip", 900, "00", false)
    private val brokenPdf = DriveFile("pdf-1", "Boarding pass.pdf", "application/pdf", 2_000, "00", false)

    private class FakeDrive(
        private val entries: List<DriveFile>,
        private val bytes: (DriveFile) -> ByteArray,
        private val failAuth: Boolean = false,
    ) : DriveFolders {
        override suspend fun listChildren(folderId: String, foldersOnly: Boolean) =
            if (folderId == DriveClient.ROOT) entries else emptyList()

        override suspend fun createFolder(name: String, parentId: String) = error("not used")

        override suspend fun loadPreviewBytes(
            file: DriveFile,
            maxBytes: Long,
            onProgress: (Long, Long) -> Unit,
        ): ByteArray {
            if (failAuth) throw AuthRequiredException()
            val b = bytes(file)
            onProgress(b.size.toLong(), b.size.toLong())
            return b
        }
    }

    @Before
    fun setUp() {
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
        RuntimeEnvironment.setFontScale(1f)
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun drain() = pump(10)

    private fun pump(times: Int = 10) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
        Thread.sleep(25)
    }

    private fun waitForText(text: String, substring: Boolean = false) = compose.waitUntil(15_000) {
        pump(1)
        compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    }

    private fun showDrive(entries: List<DriveFile>, failAuth: Boolean = false, bytes: (DriveFile) -> ByteArray, test: (ComponentActivity) -> Unit) {
        val vm = AppViewModel(app)
        compose.mainClock.autoAdvance = false
        pump(15)
        vm.driveFolders = FakeDrive(entries, bytes, failAuth)
        vm.driveConn.value = DriveConn.CONNECTED
        vm.account.value = DriveAbout("Test User", "test.user@example.com", 1, 2)
        vm.tab.value = AppViewModel.TAB_DRIVE
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var activity: ComponentActivity
            scenario.onActivity {
                activity = it
                it.setContent { DriveLiftTheme { AppRoot(vm) } }
            }
            pump()
            waitForText(entries.first().name)
            test(activity)
        }
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray?>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                data?.let { zos.write(it) }
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun driveTypesThatOpenInTheApp() {
        assertEquals(InAppViewerKind.PDF, driveInAppViewerKind(brokenPdf))
        assertEquals(InAppViewerKind.TEXT, driveInAppViewerKind(notes))
        assertEquals(InAppViewerKind.ZIP, driveInAppViewerKind(archive))
        assertEquals(
            InAppViewerKind.PDF,
            driveInAppViewerKind(DriveFile("g1", "Plan", "application/vnd.google-apps.document", 0, null, false)),
        )
        assertEquals(
            InAppViewerKind.AUDIO,
            driveInAppViewerKind(DriveFile("a1", "Voice note.m4a", "audio/mp4", 10, "00", false)),
        )
        assertNull(driveInAppViewerKind(DriveFile("i1", "Scan.jpg", "image/jpeg", 10, "00", false)))
        assertNull(driveInAppViewerKind(DriveFile("v1", "Trip.mp4", "video/mp4", 10, "00", false)))
        assertNull(driveInAppViewerKind(DriveFile("f1", "Folder", DriveClient.FOLDER_MIME, 0, null, false)))
        assertNull(driveInAppViewerKind(DriveFile("g2", "Survey", "application/vnd.google-apps.form", 0, null, false)))
        assertNull(
            driveInAppViewerKind(
                DriveFile("o1", "Budget.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", 10, "00", false),
            ),
        )
        pump(2)
    }

    @Test
    fun phoneTypesThatOpenInTheApp() {
        assertEquals(LocalInAppKind.Image, localInAppKind("IMG_0001.jpg", "image/jpeg"))
        assertEquals(LocalInAppKind.Video, localInAppKind("VID_0001.mp4", "video/mp4"))
        assertEquals(LocalInAppKind.Document(InAppViewerKind.PDF), localInAppKind("Ticket.pdf", "application/pdf"))
        assertEquals(LocalInAppKind.Document(InAppViewerKind.TEXT), localInAppKind("crash.log", ""))
        assertNull(localInAppKind("Contract.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        assertNull(localInAppKind("app.apk", "application/vnd.android.package-archive"))
        pump(2)
    }

    @Test
    fun aDriveTextFileOpensInTheApp() = showDrive(
        listOf(notes),
        bytes = { "Hello from the packing list\nPassport\nCharger\n".toByteArray() },
    ) { activity ->
        compose.onNodeWithText(notes.name).performClick()
        waitForText("Hello from the packing list")
        waitForText("Charger")
        assertNull("A text file must open inside DriveLift", shadowOf(activity).nextStartedActivity)
    }

    @Test
    fun aDriveZipListsWhatIsInside() = showDrive(
        listOf(archive),
        bytes = { zipOf("Album/" to null, "Album/beach.jpg" to ByteArray(400), "readme.txt" to "hi".toByteArray()) },
    ) { activity ->
        compose.onNodeWithText(archive.name).performClick()
        waitForText("Album/beach.jpg")
        waitForText("readme.txt")
        waitForText("2 files, 1 folder", substring = true)
        assertNull("A ZIP must open inside DriveLift", shadowOf(activity).nextStartedActivity)
    }

    @Test
    fun aPdfThatCannotBeDrawnOffersTheOtherWaysWithoutCrashing() = showDrive(
        listOf(brokenPdf),
        bytes = { "not really a pdf".toByteArray() },
    ) { activity ->
        compose.onNodeWithText(brokenPdf.name).performClick()
        waitForText("Could not open this PDF")
        compose.onNodeWithText("Try again").performClick()
        waitForText("Could not open this PDF")
        assertNull("Nothing may open outside the app by itself", shadowOf(activity).nextStartedActivity)
        compose.onNodeWithText("Open in Google Drive").performClick()
        pump(4)
        val started = shadowOf(activity).nextStartedActivity
        assertEquals(driveViewUrl(brokenPdf.id), started?.dataString)
    }

    @Test
    fun anExpiredSignInOffersReconnect() = showDrive(
        listOf(notes),
        failAuth = true,
        bytes = { ByteArray(0) },
    ) { activity ->
        compose.onNodeWithText(notes.name).performClick()
        waitForText("Google Drive authorization expired")
        waitForText("Reconnect")
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test
    fun aPhoneTextFileOpensInTheViewer() {
        val file = File(app.filesDir, "viewer-test/Shopping list.csv").apply {
            parentFile?.mkdirs()
            writeText("item,qty\nmilk,2\nbread,1\n")
        }
        val vm = AppViewModel(app)
        compose.mainClock.autoAdvance = false
        pump(10)
        var closed = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        GlassBackdrop { LocalFileViewer(vm = vm, path = file.path, onClose = { closed = true }) }
                    }
                }
            }
            pump()
            waitForText("milk,2")
            compose.waitUntil(5_000) {
                pump(1)
                compose.onAllNodesWithTag("local-file-document").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(false, closed)
        }
    }

    @Test
    fun aPhoneZipOpensInTheViewer() {
        val file = File(app.filesDir, "viewer-test/Backup.zip").apply {
            parentFile?.mkdirs()
            writeBytes(zipOf("notes/" to null, "notes/today.txt" to "x".toByteArray()))
        }
        val vm = AppViewModel(app)
        compose.mainClock.autoAdvance = false
        pump(10)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        GlassBackdrop { LocalFileViewer(vm = vm, path = file.path, onClose = {}) }
                    }
                }
            }
            pump()
            waitForText("notes/today.txt")
            waitForText("1 file, 1 folder", substring = true)
        }
    }
}
