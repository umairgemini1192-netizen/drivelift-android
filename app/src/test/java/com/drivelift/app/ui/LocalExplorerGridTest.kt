package com.drivelift.app.ui

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import coil.Coil
import coil.ImageLoader
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.Graph
import com.drivelift.app.data.FileSystemLocalExplorerSource
import com.drivelift.app.data.LocalFileCategory
import com.drivelift.app.data.LocalFileDetails
import com.drivelift.app.data.LocalFileDetailsReader
import com.drivelift.app.data.LocalFileThumb
import com.drivelift.app.data.LocalFileThumbFetcher
import com.drivelift.app.data.LocalFileType
import com.drivelift.app.data.LocalFsEntry
import com.drivelift.app.data.MediaInfo
import com.drivelift.app.data.folderPreviewChild
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.ZoneOffset

/**
 * The phone file browser's thumbnail grid and details sheet (owner request, 10 December 2026):
 * a Drive-style grid with photo and video thumbnails, folder previews, dates and sizes on every
 * tile, a grid or list switch, and a long-press sheet with every detail of a file or folder.
 * All files and pictures are generated.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class LocalExplorerGridTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val app: DriveLiftApp get() = ApplicationProvider.getApplicationContext()
    private val record = System.getProperty("roborazzi.test.record") == "true"

    private enum class Variant(val qualifiers: String, val fontScale: Float) {
        STANDARD("w360dp-h780dp-xhdpi", 1f),
        LARGE_FONT("w360dp-h780dp-xhdpi", 1.5f),
        COMPACT("w320dp-h640dp-xhdpi", 1f),
    }

    @Before
    fun setUp() {
        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(Variant.STANDARD.fontScale)
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        // Thumbnails come from the real fetcher and keyer, fed generated pictures instead of Android's ThumbnailUtils.
        Coil.setImageLoader(
            ImageLoader.Builder(app)
                .crossfade(false)
                .allowHardware(false)
                .components {
                    add(LocalFileThumbFetcher.ThumbKeyer())
                    add(LocalFileThumbFetcher.Factory { thumb, size, _ -> syntheticPicture(thumb, size.width) })
                }
                .build(),
        )
        Graph.get(app).prefs.setGridDensity(GridDensity.MEDIUM)
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    }

    private val fixedBase = File(System.getProperty("java.io.tmpdir"), "drivelift-explorer-grid-test")

    @After
    fun tearDown() {
        fixedBase.deleteRecursively()
        Graph.get(app).localExplorer = FileSystemLocalExplorerSource()
        Graph.get(app).localDetails = LocalFileDetailsReader()
        Graph.get(app).prefs.setGridDensity(GridDensity.MEDIUM)
        RuntimeEnvironment.setFontScale(1f)
        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        pump(8)
    }

    private fun pump(times: Int = 10) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
        Thread.sleep(15)
    }

    private fun waitForText(text: String, substring: Boolean = false, timeoutMs: Long = 10_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            pump(2)
            if (compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()) return
        }
        compose.onNodeWithText(text, substring = substring).assertExists()
    }

    private fun waitForTag(tag: String, timeoutMs: Long = 10_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            pump(2)
            if (compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()) return
        }
        compose.onNodeWithTag(tag).assertExists()
    }

    // ------------------------------------------------------------------ Logic

    @Test
    fun folderPreviewPicksTheFirstPhotoThenTheFirstVideo() {
        assertEquals(
            "IMG_2.jpg",
            folderPreviewChild(listOf("notes.pdf" to true, "IMG_10.jpg" to true, "IMG_2.jpg" to true, "clip.mp4" to true)),
        )
        assertEquals("a.mp4", folderPreviewChild(listOf("b.mp4" to true, "a.mp4" to true, "x.zip" to true)))
        // A folder named like a picture is not a picture.
        assertNull(folderPreviewChild(listOf("Holiday.jpg" to false, "readme.txt" to true)))
        assertNull(folderPreviewChild(emptyList()))
    }

    @Test
    fun explorerListsAFolderWithItsPreviewPicture() = runBlocking {
        val root = seedTree()
        val source = FileSystemLocalExplorerSource(rootProvider = { root }, permissionCheck = { true }, scanDispatcher = Dispatchers.Unconfined)
        val top = source.listDirectory(root.absolutePath)
        val camera = top.first { it.name == "Camera" }
        assertEquals(File(root, "Camera/SYNTH_Beach.jpg").absolutePath, camera.previewPath)
        assertEquals(File(root, "Camera/SYNTH_Beach.jpg").lastModified(), camera.previewModifiedMs)
        assertEquals(3_100L, camera.previewSizeBytes)
        assertEquals(7, camera.itemCount)
        val docs = top.first { it.name == "Documents" }
        assertNull("A folder with no photo or video has no picture", docs.previewPath)
        val inside = source.listDirectory(File(root, "Camera").absolutePath)
        val edited = inside.first { it.name == "Edited" }
        assertEquals(File(root, "Camera/Edited/SYNTH_Crop.png").absolutePath, edited.previewPath)
        assertTrue(inside.filterNot { it.isDirectory }.all { it.previewPath == null })
    }

    @Test
    fun thumbnailRequestsCoverPhotosVideosAndFolderPreviewsOnly() {
        val photo = entry("/s/DCIM/a.jpg", LocalFileType.IMAGE, size = 10, modified = 5)
        val video = entry("/s/DCIM/b.mp4", LocalFileType.VIDEO, size = 20, modified = 6)
        val pdf = entry("/s/Docs/c.pdf", LocalFileType.PDF)
        assertEquals(LocalFileThumb("/s/DCIM/a.jpg", video = false, modifiedMs = 5, sizeBytes = 10), LocalFileThumb.of(photo))
        assertTrue(LocalFileThumb.of(video)!!.video)
        assertNull(LocalFileThumb.of(pdf))
        val folder = entry("/s/DCIM", LocalFileType.FOLDER, directory = true, modified = 9)
            .copy(previewPath = "/s/DCIM/b.mp4", previewModifiedMs = 12, previewSizeBytes = 34)
        // A folder's picture is keyed by the preview file itself, so editing that file refreshes it.
        assertEquals(LocalFileThumb("/s/DCIM/b.mp4", video = true, modifiedMs = 12, sizeBytes = 34), LocalFileThumb.ofFolder(folder))
        assertFalse(
            LocalFileThumbFetcher.cacheKey(LocalFileThumb.ofFolder(folder)!!) ==
                LocalFileThumbFetcher.cacheKey(LocalFileThumb.ofFolder(folder.copy(previewModifiedMs = 13))!!),
        )
        assertNull(LocalFileThumb.ofFolder(folder.copy(previewPath = null)))
        // An edited file (new time or size) gets a new cache key, so its old picture is not reused.
        val key = LocalFileThumbFetcher.cacheKey(LocalFileThumb.of(photo)!!)
        assertFalse(key == LocalFileThumbFetcher.cacheKey(LocalFileThumb.of(photo.copy(lastModifiedMs = 7))!!))
        assertFalse(key == LocalFileThumbFetcher.cacheKey(LocalFileThumb.of(photo.copy(sizeBytes = 11))!!))
    }

    @Test
    fun folderTotalsCountEveryFileAtAnyDepthAndStopAtTheCap() {
        val root = seedTree()
        val camera = File(root, "Camera")
        val totals = LocalFileDetailsReader.folderTotals(camera)
        // 6 files directly inside, 1 in Edited.
        assertEquals(7, totals.files)
        assertEquals(1, totals.folders)
        assertEquals(camera.walkTopDown().filter { it.isFile }.sumOf { it.length() }, totals.bytes)
        assertFalse(totals.partial)

        val capped = LocalFileDetailsReader.folderTotals(camera, maxEntries = 3)
        assertTrue(capped.partial)
        assertTrue(capped.files + capped.folders <= 3)

        val stopped = LocalFileDetailsReader.folderTotals(camera, isActive = { false })
        assertTrue(stopped.partial)
        assertEquals(0, stopped.files)
    }

    @Test
    fun anUnreadableFolderIsReportedAsIncompleteNotEmpty() {
        val root = seedTree()
        val camera = File(root, "Camera")
        val edited = File(camera, "Edited")
        assertTrue(edited.setReadable(false, false))
        try {
            // Running as a user that can read everything (root) makes this case impossible to set up.
            assumeFalse(edited.listFiles() != null)
            val totals = LocalFileDetailsReader.folderTotals(camera)
            assertTrue("A folder that could not be read makes the total a lower bound", totals.partial)
            assertTrue(totals.readable)
            // Everything readable is still counted: 6 files and the Edited folder itself.
            assertEquals(6, totals.files)
            assertEquals(1, totals.folders)

            val inside = LocalFileDetailsReader.folderTotals(edited)
            assertFalse("An unreadable folder is not shown as empty", inside.readable)
            assertTrue(inside.partial)
        } finally {
            edited.setReadable(true, false)
        }
    }

    @Test
    fun detailsReaderAsksForTheRightFacts() = runBlocking {
        val root = seedTree()
        val reader = LocalFileDetailsReader(
            dispatcher = Dispatchers.Unconfined,
            imageSize = { 4032 to 3024 },
            mediaInfo = { MediaInfo(width = 1080, height = 1920, durationMs = 83_000) },
        )
        val photo = reader.read(entry(File(root, "Camera/SYNTH_Beach.jpg").absolutePath, LocalFileType.IMAGE))
        assertEquals(LocalFileDetails(width = 4032, height = 3024), photo)
        val video = reader.read(entry(File(root, "Camera/SYNTH_Arrival.mp4").absolutePath, LocalFileType.VIDEO))
        assertEquals(LocalFileDetails(width = 1080, height = 1920, durationMs = 83_000), video)
        val folder = reader.read(entry(File(root, "Camera").absolutePath, LocalFileType.FOLDER, directory = true))
        assertEquals(7, folder.folderFiles)
        assertEquals(1, folder.folderFolders)
        val pdf = reader.read(entry(File(root, "Documents/Quarterly_Report.pdf").absolutePath, LocalFileType.PDF))
        assertEquals(LocalFileDetails(), pdf)
        // A reader that fails leaves the facts out rather than failing the sheet.
        val failing = LocalFileDetailsReader(Dispatchers.Unconfined, imageSize = { error("unreadable") }, mediaInfo = { null })
        assertEquals(LocalFileDetails(), failing.read(entry("/x/y.jpg", LocalFileType.IMAGE)))
    }

    @Test
    fun realPictureSizeIsReadFromTheHeaderAndSidewaysVideoIsTurnedUpright() {
        val file = File(tempFolder.newFolder("pic"), "SYNTH.png")
        file.outputStream().use { Bitmap.createBitmap(48, 32, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertEquals(48 to 32, LocalFileDetailsReader.readImageSize(file))
        assertNull(LocalFileDetailsReader.readImageSize(File(file.parentFile, "missing.png")))
        assertEquals(1080 to 1920, LocalFileDetailsReader.uprightSize(1920, 1080, 90))
        assertEquals(1920 to 1080, LocalFileDetailsReader.uprightSize(1920, 1080, 180))
        assertEquals(1080 to 1920, LocalFileDetailsReader.uprightSize(1920, 1080, -90))
    }

    @Test
    fun detailLinesNameEveryFactInPlainWords() {
        val utc = ZoneOffset.UTC
        val photo = entry("/storage/emulated/0/DCIM/Camera/SYNTH_Beach.jpg", LocalFileType.IMAGE, size = 179_200, modified = FIXED_MS)
            .copy(mimeType = "image/jpeg")
        val lines = explorerDetailLines(app, photo, LocalFileDetails(width = 4032, height = 3024), utc).associate { it.label to it.value }
        assertEquals("JPG (image/jpeg)", lines["Type"])
        assertTrue(lines["Size"]!!.contains("179,200 bytes"))
        assertEquals("4032x3024 (3024p)", lines["Resolution"])
        assertEquals("28 Nov 2026, 10:30", lines["Modified"])
        assertEquals("/storage/emulated/0/DCIM/Camera", lines["Location"])
        assertNull(lines["Length"])

        val clip = entry("/s/Movies/SYNTH_Arrival.mp4", LocalFileType.VIDEO, size = 24_000, modified = FIXED_MS)
        val clipLines = explorerDetailLines(app, clip, LocalFileDetails(width = 1080, height = 1920, durationMs = 83_000), utc)
            .associate { it.label to it.value }
        assertEquals("1:23", clipLines["Length"])
        assertEquals("1080x1920 (1080p)", clipLines["Resolution"])

        val folder = entry("/s/DCIM", LocalFileType.FOLDER, directory = true, modified = FIXED_MS).copy(itemCount = 4)
        val counting = explorerDetailLines(app, folder, null, utc).associate { it.label to it.value }
        assertEquals("Folder", counting["Type"])
        assertEquals("4 items directly inside", counting["Contents"])
        assertEquals("Counting files", counting["Total size"])
        val counted = explorerDetailLines(
            app, folder, LocalFileDetails(folderBytes = 2_048, folderFiles = 1, folderFolders = 3, folderPartial = true), utc,
        ).associate { it.label to it.value }
        assertTrue(counted["Total size"]!!.startsWith("At least "))
        assertTrue(counted["Total size"]!!.endsWith("in 1 file, 3 folders at any depth"))
        val unreadable = explorerDetailLines(
            app, folder, LocalFileDetails(folderBytes = 0, folderFiles = 0, folderFolders = 0, folderPartial = true, folderReadable = false), utc,
        ).associate { it.label to it.value }
        assertEquals("Android did not let DriveLift read this folder", unreadable["Total size"])

        assertNull(explorerDate(0L))
        assertEquals("28 Nov 2026", explorerDate(FIXED_MS, zone = utc))
        assertEquals("1 item", explorerItemCount(1))
        assertEquals("0 items", explorerItemCount(0))
    }

    // ------------------------------------------------------------------ Screens

    @Test
    fun thumbnailGridAndDetailsSheetAllVariants() {
        val root = seedTree()
        Graph.get(app).localExplorer = FileSystemLocalExplorerSource(
            rootProvider = { root },
            permissionCheck = { true },
            scanDispatcher = Dispatchers.Unconfined,
        )
        Graph.get(app).localDetails = LocalFileDetailsReader(
            dispatcher = Dispatchers.Unconfined,
            imageSize = { 4032 to 3024 },
            mediaInfo = { MediaInfo(width = 1080, height = 1920, durationMs = 83_000) },
        )

        for (variant in Variant.entries) {
            RuntimeEnvironment.setQualifiers(variant.qualifiers)
            RuntimeEnvironment.setFontScale(variant.fontScale)
            compose.mainClock.autoAdvance = false
            val vm = AppViewModel(app)
            pump(10)

            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                    activity.setContent {
                        DriveLiftTheme {
                            GlassBackdrop {
                                LocalFileExplorerScreen(vm = vm, initialCategory = LocalFileCategory.ALL, onBack = {})
                            }
                        }
                    }
                }
                // Thumbnails are the default view.
                waitForTag("explorer-grid")
                waitForTag("explorer-folder-tile-Camera")
                compose.onNodeWithContentDescription("Show as list").assertExists()
                compose.onNodeWithTag("explorer-folder-tile-Camera").performClick()
                waitForTag("explorer-file-tile-SYNTH_Beach.jpg")
                waitForTag("explorer-folder-tile-Edited")
                waitForText("Video")
                waitForText(explorerDate(FIXED_MS)!!)
                pump(12)
                if (record) {
                    compose.onRoot().captureRoboImage("build/outputs/screenshots/local-explorer-grid-${variant.name.lowercase()}.png")
                }

                // A long press picks the file for the app's shared actions (owner, 20 December 2026:
                // "No option for delete or move?"); Details then opens every detail of it, with the
                // same actions in the sheet.
                compose.onNodeWithTag("explorer-file-tile-SYNTH_Beach.jpg").performSemanticsAction(SemanticsActions.OnLongClick)
                waitForTag("selection-action-bar")
                compose.onNodeWithTag("selection-move-to-drive").assertExists()
                compose.onNodeWithTag("selection-delete").assertExists()
                compose.onNodeWithTag("explorer-move-to-folder").assertExists()
                compose.onNodeWithTag("explorer-send-whatsapp").assertExists()
                compose.onNodeWithTag("explorer-move-to-vault").assertExists()
                compose.onNodeWithTag("explorer-details-button").performClick()
                waitForTag("explorer-details-sheet")
                waitForText("4032x3024 (3024p)")
                waitForText("Resolution")
                waitForText("Modified")
                waitForText("Location")
                pump(20)
                if (record) {
                    captureScreenRoboImage("build/outputs/screenshots/local-explorer-details-${variant.name.lowercase()}.png")
                }

                if (variant == Variant.STANDARD) {
                    compose.onNodeWithText("Close").performClick()
                    pump(20)
                    // Clear ends the pick; a folder's long press still shows its details.
                    compose.onNodeWithTag("selection-clear").performClick()
                    pump(20)
                    // A folder's details count every file inside it.
                    compose.onNodeWithTag("explorer-folder-tile-Edited").performSemanticsAction(SemanticsActions.OnLongClick)
                    waitForTag("explorer-details-sheet")
                    waitForText("in 1 file, 0 folders at any depth", substring = true)
                    compose.onNodeWithText("Close").performClick()
                    pump(20)
                    // The list view is one tap away and keeps the same details.
                    compose.onNodeWithContentDescription("Show as list").performClick()
                    waitForTag("explorer-list")
                    // Each row now ends with its date.
                    waitForText("  \u00B7  ${explorerDate(FIXED_MS)}", substring = true)
                    compose.onNodeWithContentDescription("Show as grid").assertExists()
                }
            }
        }
    }

    // ------------------------------------------------------------------ Fixtures

    private fun entry(
        path: String,
        type: LocalFileType,
        directory: Boolean = false,
        size: Long = 0,
        modified: Long = 0,
    ) = LocalFsEntry(
        path = path,
        name = File(path).name,
        isDirectory = directory,
        sizeBytes = size,
        lastModifiedMs = modified,
        fileType = type,
        mimeType = "",
    )

    /** A generated tree: a camera folder with photos, a video, a PDF and a subfolder, plus documents. */
    private fun seedTree(): File {
        // A fixed place, so the path shown on screen (and in the screenshots) is the same on every run.
        val root = File(fixedBase, "storage/emulated/0")
        fixedBase.deleteRecursively()
        root.mkdirs()
        val camera = File(root, "Camera").apply { mkdirs() }
        File(camera, "SYNTH_Beach.jpg").writeBytes(ByteArray(3_100))
        File(camera, "SYNTH_Sunset.jpg").writeBytes(ByteArray(5_400))
        File(camera, "SYNTH_Garden.png").writeBytes(ByteArray(7_800))
        File(camera, "SYNTH_Arrival.mp4").writeBytes(ByteArray(24_000))
        File(camera, "Trip_Receipt.pdf").writeBytes(ByteArray(14_200))
        File(camera, "Trip_Notes.txt").writeBytes(ByteArray(900))
        val edited = File(camera, "Edited").apply { mkdirs() }
        File(edited, "SYNTH_Crop.png").writeBytes(ByteArray(2_600))
        val docs = File(root, "Documents").apply { mkdirs() }
        File(docs, "Quarterly_Report.pdf").writeBytes(ByteArray(14_200))
        File(docs, "Budget_2026.xlsx").writeBytes(ByteArray(6_400))
        root.walkTopDown().forEach { it.setLastModified(FIXED_MS) }
        return root
    }

    /** A generated gradient picture, different for each file, standing in for Android's thumbnail. */
    private fun syntheticPicture(thumb: LocalFileThumb, edge: Int): Bitmap {
        val palette = intArrayOf(0xFF1E88E5.toInt(), 0xFFFFB300.toInt(), 0xFF43A047.toInt(), 0xFFE53935.toInt(), 0xFF8E24AA.toInt())
        val seed = (File(thumb.path).name.hashCode() and 0x7fffffff)
        val from = palette[seed % palette.size]
        val to = palette[(seed / palette.size + 1) % palette.size]
        val bitmap = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply { shader = LinearGradient(0f, 0f, edge.toFloat(), edge.toFloat(), from, to, Shader.TileMode.CLAMP) }
        Canvas(bitmap).drawRect(0f, 0f, edge.toFloat(), edge.toFloat(), paint)
        return bitmap
    }

    private companion object {
        /** 28 November 2026, 10:30 UTC. */
        const val FIXED_MS = 1_795_861_800_000L
    }
}
