package com.drivelift.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntSize
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.data.MediaItem
import com.drivelift.app.data.exifOrientationAfterTurns
import com.drivelift.app.data.isJpeg
import com.drivelift.app.data.rotatedCopyName
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Owner request, 10 December 2026: "image header should automatically hide; also, I want image
 * tools like Google Photos: one-click rotation & zoom".
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class ImageViewerToolsTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: DriveLiftApp get() = ApplicationProvider.getApplicationContext()
    private val autoHideBefore = ImageViewerChromeTiming.autoHide

    @Before
    fun setup() {
        RuntimeEnvironment.setFontScale(1f)
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun restoreTiming() {
        ImageViewerChromeTiming.autoHide = autoHideBefore
    }

    private fun pump(times: Int = 8) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
        Thread.sleep(15)
    }

    /**
     * Runs state changes made with no screen up inside their own snapshot. A change written
     * straight to the global snapshot from the test thread arms Compose's apply notifier, and
     * Robolectric clears the message that would have reset it when the test ends, so later
     * tests in the same sandbox would never see their own state changes recompose.
     */
    private fun outsideTheGlobalSnapshot(block: () -> Unit) {
        Snapshot.withMutableSnapshot(block)
    }

    // ------------------------------------------------------------------ Zoom and rotate state

    @Test
    fun zoomButtonsStepThroughFitTwiceAndFourTimes() = outsideTheGlobalSnapshot {
        val state = ImageTransformState()
        val bounds = IntSize(400, 800)
        assertTrue(state.canZoomIn)
        assertFalse(state.canZoomOut)

        state.zoomIn()
        assertEquals(2f, state.scale, 0.001f)
        state.zoomIn()
        assertEquals(MAX_IMAGE_ZOOM, state.scale, 0.001f)
        assertFalse(state.canZoomIn)
        state.zoomIn()
        assertEquals(MAX_IMAGE_ZOOM, state.scale, 0.001f)

        state.zoomOut(bounds)
        assertEquals(2f, state.scale, 0.001f)
        state.zoomOut(bounds)
        assertEquals(1f, state.scale, 0.001f)
        assertEquals(Offset.Zero, state.offset)
        assertFalse(state.canZoomOut)
    }

    @Test
    fun zoomOutKeepsThePanInsideTheSmallerLimits() = outsideTheGlobalSnapshot {
        val state = ImageTransformState()
        val bounds = IntSize(400, 800)
        state.zoomIn()
        state.zoomIn()
        // At 4x the picture may move 600 px sideways; at 2x only 200 px.
        state.applyGesture(pan = Offset(600f, 0f), zoom = 1f, bounds = bounds)
        assertEquals(600f, state.offset.x, 0.001f)
        state.zoomOut(bounds)
        assertEquals(2f, state.scale, 0.001f)
        assertEquals(200f, state.offset.x, 0.001f)
    }

    @Test
    fun pinchStopsAtFourTimes() = outsideTheGlobalSnapshot {
        val state = ImageTransformState()
        state.applyGesture(pan = Offset.Zero, zoom = 10f, bounds = IntSize(400, 800))
        assertEquals(MAX_IMAGE_ZOOM, state.scale, 0.001f)
        state.applyGesture(pan = Offset.Zero, zoom = 0.01f, bounds = IntSize(400, 800))
        assertEquals(1f, state.scale, 0.001f)
    }

    @Test
    fun rotateTurnsAQuarterEachTapAndFitsThePictureAgain() = outsideTheGlobalSnapshot {
        val state = ImageTransformState()
        state.zoomIn()
        state.rotateClockwise()
        assertEquals(1, state.turns)
        assertEquals(1f, state.scale, 0.001f)
        assertEquals(Offset.Zero, state.offset)

        state.rotateClockwise()
        state.rotateClockwise()
        state.rotateClockwise()
        assertEquals(0, state.turns)
        // Counted forward, so the fourth turn animates on round instead of spinning back.
        assertEquals(4, state.quarterTurns)

        state.rotateClockwise()
        state.toggleDoubleTap()
        state.reset()
        assertEquals("Resetting the zoom keeps the turn", 1, state.turns)
    }

    @Test
    fun aTurnedPictureIsScaledToFitTheScreenAgain() {
        // A wide 400 x 200 picture on a tall 400 x 800 screen: upright it fills the width; turned
        // a quarter it is 200 x 400 and can be twice as large before it touches an edge.
        assertEquals(1f, rotatedFitFactor(IntSize(400, 200), IntSize(400, 800), 0), 0.001f)
        assertEquals(2f, rotatedFitFactor(IntSize(400, 200), IntSize(400, 800), 1), 0.001f)
        assertEquals(1f, rotatedFitFactor(IntSize(400, 200), IntSize(400, 800), 2), 0.001f)
        assertEquals(2f, rotatedFitFactor(IntSize(400, 200), IntSize(400, 800), 3), 0.001f)
        // A tall picture on a tall screen gets smaller when turned.
        assertEquals(0.5f, rotatedFitFactor(IntSize(400, 800), IntSize(400, 800), 1), 0.001f)
        // Sizes that are not known yet change nothing.
        assertEquals(1f, rotatedFitFactor(IntSize.Zero, IntSize(400, 800), 1), 0.001f)
        assertEquals(1f, rotatedFitFactor(IntSize(400, 200), IntSize.Zero, 1), 0.001f)
    }

    // ------------------------------------------------------------------ Saving a turned copy

    @Test
    fun exifOrientationTurnsClockwiseForPlainAndMirroredPictures() {
        val normal = ExifInterface.ORIENTATION_NORMAL
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, exifOrientationAfterTurns(normal, 1))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_180, exifOrientationAfterTurns(normal, 2))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_270, exifOrientationAfterTurns(normal, 3))
        assertEquals(normal, exifOrientationAfterTurns(normal, 4))
        assertEquals(normal, exifOrientationAfterTurns(ExifInterface.ORIENTATION_ROTATE_270, 1))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_180, exifOrientationAfterTurns(ExifInterface.ORIENTATION_ROTATE_90, 1))
        assertEquals(
            ExifInterface.ORIENTATION_TRANSVERSE,
            exifOrientationAfterTurns(ExifInterface.ORIENTATION_FLIP_HORIZONTAL, 1),
        )
        assertEquals(
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL,
            exifOrientationAfterTurns(ExifInterface.ORIENTATION_TRANSPOSE, 1),
        )
        assertEquals(
            "A missing tag counts as upright",
            ExifInterface.ORIENTATION_ROTATE_90,
            exifOrientationAfterTurns(ExifInterface.ORIENTATION_UNDEFINED, 1),
        )
    }

    @Test
    fun turnedCopiesKeepTheirTypeAndGetAClearName() {
        assertEquals("IMG_0042_rotated.jpg" to "image/jpeg", rotatedCopyName("IMG_0042.jpg", "image/jpeg"))
        assertEquals("Screen_shot_rotated.png" to "image/png", rotatedCopyName("Screen shot.png", "image/png"))
        assertEquals("IMG_7_rotated.jpg" to "image/jpeg", rotatedCopyName("IMG_7.heic", "image/heic"))
        assertEquals("photo_rotated.jpg" to "image/jpeg", rotatedCopyName(".jpg", "image/jpeg"))
        assertTrue(isJpeg("image/jpeg", "a"))
        assertTrue(isJpeg("application/octet-stream", "a.JPEG"))
        assertFalse(isJpeg("image/png", "a.png"))
    }

    // ------------------------------------------------------------------ Viewer on screen

    @Test
    fun barsHideByThemselvesAndASingleTapBringsThemBack() {
        ImageViewerChromeTiming.autoHide = true
        val photo = syntheticMediaItem(id = 501L, name = "IMG_0501.jpg")
        val vm = AppViewModel(app)

        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        LocalMediaViewer(vm = vm, item = photo, onClose = {}, folderItems = listOf(photo))
                    }
                }
            }
            compose.waitUntil(5_000) {
                pump(1)
                compose.onAllNodesWithText("IMG_0501.jpg").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithContentDescription("Rotate right").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Zoom in").assertExists()
            compose.onNodeWithContentDescription("Zoom out").assertExists()

            // No touch: once the picture has loaded, the bars step aside after a quiet spell.
            compose.waitUntil(10_000) {
                pump(1)
                compose.onAllNodesWithText("IMG_0501.jpg").fetchSemanticsNodes().isEmpty()
            }
            assertTrue(
                "The tools step aside with it",
                compose.onAllNodesWithContentDescription("Rotate right").fetchSemanticsNodes().isEmpty(),
            )

            compose.onNodeWithTag("viewer-image").performTouchInput { click(center) }
            compose.waitUntil(5_000) {
                pump(1)
                compose.onAllNodesWithText("IMG_0501.jpg").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Rotate right").assertExists()
        }
    }

    @Test
    fun rotateOffersASavedCopyOnlyOnceThePictureIsTurned() {
        val photo = syntheticMediaItem(id = 502L, name = "IMG_0502.jpg")
        val vm = AppViewModel(app)

        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        LocalMediaViewer(vm = vm, item = photo, onClose = {}, folderItems = listOf(photo))
                    }
                }
            }
            compose.waitUntil(5_000) {
                pump(1)
                compose.onAllNodesWithContentDescription("Rotate right").fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(compose.onAllNodesWithContentDescription("Save a turned copy").fetchSemanticsNodes().isEmpty())

            compose.onNodeWithContentDescription("Rotate right").performClick()
            pump(12)
            compose.onNodeWithContentDescription("Save a turned copy").assertExists()

            repeat(3) {
                compose.onNodeWithContentDescription("Rotate right").performClick()
                pump(12)
            }
            assertTrue(
                "A full turn is the original again, so there is nothing to save",
                compose.onAllNodesWithContentDescription("Save a turned copy").fetchSemanticsNodes().isEmpty(),
            )
        }
    }

    private fun syntheticMediaItem(id: Long, name: String): MediaItem {
        val bmp = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(Color.MAGENTA)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        val bytes = out.toByteArray()
        val uri = Uri.parse("content://media/external/images/media/$id")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(bytes) }
        return MediaItem(
            id = id,
            uri = uri,
            name = name,
            size = bytes.size.toLong(),
            mime = "image/jpeg",
            dateTakenMs = 1_700_000_000_000L + id,
            dateModifiedMs = 1_700_000_000_000L + id,
            bucketId = 42L,
            bucketName = "Camera",
            relativePath = "DCIM/Camera/",
            isVideo = false,
            durationMs = 0L,
        )
    }
}
