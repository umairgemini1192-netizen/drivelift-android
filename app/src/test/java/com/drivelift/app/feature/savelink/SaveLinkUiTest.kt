package com.drivelift.app.feature.savelink

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.ui.formatBytes
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.GlassBackdrop
import com.drivelift.app.ui.Tokens
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Save to DriveLift screen with synthetic data at normal text, 1.5x text and a 320 dp phone:
 * empty, a mixed queue (saving, waiting, saved, failed, cancelled) and a failure with a reason.
 * Images go to `build/outputs/screenshots/save-link/`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SaveLinkUiTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val record = System.getProperty("roborazzi.test.record") == "true"
    private val context: Context = ApplicationProvider.getApplicationContext()

    private enum class Variant(val qualifiers: String, val fontScale: Float) {
        STANDARD("w360dp-h780dp-xhdpi", 1f),
        LARGE_FONT("w360dp-h780dp-xhdpi", 1.5f),
        COMPACT("w320dp-h640dp-xhdpi", 1f),
    }

    private fun pump(times: Int = 8) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
        Thread.sleep(10)
    }

    private fun item(
        id: Long,
        name: String,
        source: String,
        status: DownloadStatus,
        bytes: Long = 0,
        total: Long = -1,
        mime: String = "image/jpeg",
        error: String? = null,
    ) = DownloadEntity(
        id = id, source = source, name = name, mime = mime, status = status.name, bytes = bytes, total = total,
        lastError = error,
    )

    private val queue = listOf(
        item(1, "clip_2026.mp4", "https://video.example.com/clip_2026.mp4", DownloadStatus.DOWNLOADING, 18_400_000, 52_000_000, "video/mp4"),
        item(2, "Abc123.jpg", "https://pbs.twimg.com/media/Abc123?format=jpg&name=orig", DownloadStatus.QUEUED),
        item(3, "Beach.png", "https://photos.example.org/Beach.png", DownloadStatus.QUEUED, error = "No connection to the site."),
        item(4, "Sunset.jpg", "https://photos.example.org/Sunset.jpg", DownloadStatus.SAVED, 4_200_000, 4_200_000),
        item(5, "page", "https://news.example.com/article", DownloadStatus.FAILED,
            error = "This link is a web page or another kind of file, not a picture or video (type text/html)."),
        item(6, "old.jpg", "https://photos.example.org/old.jpg", DownloadStatus.CANCELLED),
    )

    private fun capture(
        name: String,
        items: List<DownloadEntity>,
        progress: SaveProgress.State = SaveProgress.State(),
        message: String? = null,
        scrollTo: Int = 2,
        rowsCheck: (() -> Unit)? = null,
        verify: () -> Unit,
    ) {
        if (record) java.io.File("build/outputs/screenshots/save-link").mkdirs()
        for (variant in Variant.entries) {
            RuntimeEnvironment.setQualifiers(variant.qualifiers)
            RuntimeEnvironment.setFontScale(variant.fontScale)
            compose.mainClock.autoAdvance = false
            pump(4)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                    activity.setContent {
                        DriveLiftTheme {
                            GlassBackdrop {
                                SaveLinkContent(
                                    items = items,
                                    progress = progress,
                                    message = message,
                                    onBack = {},
                                    onSave = {},
                                    onCancel = {},
                                    onRetry = {},
                                    onRemove = {},
                                    onRetryFailed = {},
                                    onClearFinished = {},
                                )
                            }
                        }
                    }
                }
                pump(8)
                verify()
                if (record) {
                    compose.onRoot().captureRoboImage(
                        "build/outputs/screenshots/save-link/$name-${variant.name.lowercase()}.png",
                    )
                }
                if (rowsCheck != null) {
                    // Rows start below the paste panel, which fills the screen at large text: scroll to them.
                    compose.onNodeWithTag("save-link-list").performScrollToIndex(scrollTo)
                    pump(6)
                    rowsCheck()
                    if (record) {
                        compose.onRoot().captureRoboImage(
                            "build/outputs/screenshots/save-link/$name-rows-${variant.name.lowercase()}.png",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun emptyScreenExplainsWhatToDo() {
        capture(
            "save-link-empty", emptyList(),
            scrollTo = 1,
            rowsCheck = { compose.onNodeWithTag("save-link-empty").assertExists() },
        ) {
            compose.onNodeWithText("Save to DriveLift").assertIsDisplayed()
            compose.onNodeWithText("Paste a link").assertIsDisplayed()
            compose.onNodeWithTag("save-link-paste").assertIsDisplayed().assertHeightIsAtLeast(Tokens.TouchTarget)
        }
    }

    @Test
    fun mixedQueueShowsProgressWaitingSavedFailedAndCancelled() {
        capture(
            "save-link-queue", queue,
            progress = SaveProgress.State(id = 1, name = "clip_2026.mp4", bytes = 18_400_000, total = 52_000_000),
            message = "Saving 2 links. 1 already in the list.",
            rowsCheck = {
                compose.onNodeWithTag("save-link-row-1").assertExists()
                compose.onNodeWithText(
                    "Saving ${formatBytes(context, 18_400_000)} of ${formatBytes(context, 52_000_000)}. Going to Movies/DriveLift",
                ).assertExists()
            },
        ) {
            compose.onNodeWithTag("save-link-message").assertIsDisplayed()
        }
    }

    @Test
    fun buttonsKeepTheTouchTargetAndSaveIsOffUntilTextIsEntered() {
        var saved: String? = null
        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(1f)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            SaveLinkContent(
                                items = queue, progress = SaveProgress.State(), message = null, onBack = {},
                                onSave = { saved = it }, onCancel = {}, onRetry = {}, onRemove = {},
                                onRetryFailed = {}, onClearFinished = {},
                            )
                        }
                    }
                }
            }
            pump(8)
            compose.onNodeWithTag("save-link-save").assertIsDisplayed().assertHeightIsAtLeast(Tokens.TouchTarget)
            compose.onNodeWithTag("save-link-save").assertIsNotEnabled()
            compose.onNodeWithTag("save-link-field").performTextInput("https://example.com/a.jpg")
            pump(4)
            compose.onNodeWithTag("save-link-save").performClick()
            pump(4)
            assertEquals("https://example.com/a.jpg", saved)
            compose.onNodeWithText("Retry failed").assertExists()
            compose.onNodeWithText("Clear finished").assertExists()
        }
    }

    @Test
    fun statusLinesSayWhatIsHappening() {
        val none = SaveProgress.State()
        val live = SaveProgress.State(1, "clip", 18_400_000, 52_000_000)
        assertEquals(
            "Saving ${formatBytes(context, 18_400_000)} of ${formatBytes(context, 52_000_000)}. Going to Movies/DriveLift",
            downloadStatusLine(context, queue[0], live),
        )
        assertEquals("Waiting", downloadStatusLine(context, queue[1], none))
        assertEquals("No connection to the site. Trying again soon.", downloadStatusLine(context, queue[2], none))
        assertEquals(
            "Saved ${formatBytes(context, 4_200_000)} in Pictures/DriveLift",
            downloadStatusLine(context, queue[3], none),
        )
        assertTrue(downloadStatusLine(context, queue[4], none).contains("not a picture or video"))
        assertEquals("Cancelled", downloadStatusLine(context, queue[5], none))
        assertTrue(downloadStatusLine(context, queue[3].copy(mime = "video/mp4"), none).endsWith("Movies/DriveLift"))
    }

    @Test
    fun enqueueSummaryNamesWhatWasQueuedAndSkipped() {
        assertEquals(
            "Saving 2 links. 1 already in the list. 1 not a web link.",
            SaveLinkViewModel.describe(EnqueueResult(added = 2, alreadyQueued = 1, unsupported = 1)),
        )
        assertEquals("Saving 1 link.", SaveLinkViewModel.describe(EnqueueResult(1, 0, 0)))
        assertEquals("Nothing to save.", SaveLinkViewModel.describe(EnqueueResult(0, 0, 0)))
    }

    private val xPost = "https://x.com/someone/status/1234567890123"

    @Test
    fun xRowsShowSavingAndSaved() {
        val items = listOf(
            item(11, "X post 1234567890123", xPost, DownloadStatus.DOWNLOADING, 9_800_000, 31_000_000, "video/mp4"),
            item(12, "high.mp4", "https://video.twimg.com/ext_tw_video/1/pu/vid/avc1/1920x1080/high.mp4", DownloadStatus.SAVED, 31_000_000, 31_000_000, "video/mp4"),
            item(13, "AAA.jpg", "https://pbs.twimg.com/media/AAA.jpg?name=orig", DownloadStatus.SAVED, 2_400_000, 2_400_000),
        )
        capture(
            "save-link-x-saved", items,
            progress = SaveProgress.State(id = 11, name = "high.mp4", bytes = 9_800_000, total = 31_000_000),
            rowsCheck = { compose.onNodeWithTag("save-link-row-11").assertExists() },
        ) {
            compose.onNodeWithText("Paste a link").assertIsDisplayed()
        }
    }

    @Test
    fun xRowsShowEachFailureReasonInPlainWords() {
        fun failed(id: Long, error: XError, code: String? = null) =
            item(id, "X post 1234567890$id", xPost + id, DownloadStatus.FAILED, error = XModel.message(error, code))
        capture(
            "save-link-x-failed-a",
            listOf(failed(21, XError.POST_NOT_AVAILABLE), failed(22, XError.NEEDS_SIGN_IN), failed(23, XError.SESSION_EXPIRED)),
            rowsCheck = {
                compose.onNodeWithText(XError.POST_NOT_AVAILABLE.text).assertExists()
            },
        ) {
            compose.onNodeWithText("Paste a link").assertIsDisplayed()
        }
        capture(
            "save-link-x-failed-b",
            listOf(failed(31, XError.BLOCKED, "gql 403, rest 403"), failed(32, XError.NEEDS_AGE), failed(33, XError.SITE_CHANGED, "gql 404, rest 404")),
            rowsCheck = {
                compose.onNodeWithText(XModel.message(XError.SITE_CHANGED, "gql 404, rest 404")).assertExists()
            },
        ) {
            compose.onNodeWithText("Paste a link").assertIsDisplayed()
        }
    }
}
