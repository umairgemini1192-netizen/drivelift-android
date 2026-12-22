package com.drivelift.app.feature.savelink

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.ui.formatBytes
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.GlassBackdrop
import com.drivelift.app.ui.Tokens
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.unit.height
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
        LANDSCAPE("w780dp-h360dp-xhdpi", 1f),
    }

    private val usual = Variant.entries.filter { it != Variant.LANDSCAPE }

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
        width: Int = 0,
        height: Int = 0,
        savedUri: String? = null,
    ) = DownloadEntity(
        id = id, source = source, name = name, mime = mime, status = status.name, bytes = bytes, total = total,
        lastError = error, width = width, height = height, savedUri = savedUri,
        // Fixed times, newest first by id, so the grid order is the order written here.
        createdAt = 1_767_225_600_000L - id * 1_000L,
    )

    /** A generated picture on disk, so the grid has something real to load. No real photos are used. */
    private fun picture(name: String, color: Int): android.net.Uri {
        val file = java.io.File(context.cacheDir, name)
        val bitmap = android.graphics.Bitmap.createBitmap(320, 320, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        canvas.drawColor(color)
        val light = android.graphics.Paint().apply { this.color = android.graphics.Color.argb(120, 255, 255, 255) }
        canvas.drawCircle(220f, 110f, 70f, light)
        val dark = android.graphics.Paint().apply { this.color = android.graphics.Color.argb(90, 0, 0, 0) }
        canvas.drawRect(0f, 220f, 320f, 320f, dark)
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        return android.net.Uri.fromFile(file)
    }

    private fun mediaItem(id: Long, uri: android.net.Uri, name: String, video: Boolean, durationMs: Long = 0) =
        com.drivelift.app.data.MediaItem(
            id = id, uri = uri, name = name, size = 1_000, mime = if (video) "video/mp4" else "image/jpeg",
            dateTakenMs = 1, dateModifiedMs = 1, bucketId = 1, bucketName = "DriveLift", relativePath = "Movies/DriveLift/",
            isVideo = video, durationMs = durationMs,
        )

    /** Saving, waiting, failed and finished items with sizes, the way the grid shows them. */
    private fun richQueue(): List<DownloadEntity> = listOf(
        item(1, "clip_2026.mp4", "https://video.example.com/clip_2026.mp4", DownloadStatus.DOWNLOADING, 18_400_000, 52_000_000, "video/mp4", width = 1920, height = 1080),
        item(2, "Abc123.jpg", "https://pbs.twimg.com/media/Abc123?format=jpg&name=orig", DownloadStatus.QUEUED),
        item(3, "Beach.png", "https://photos.example.org/Beach.png", DownloadStatus.QUEUED, error = "No connection to the site."),
        item(
            4, "Sunset.jpg", "https://photos.example.org/Sunset.jpg", DownloadStatus.SAVED, 4_200_000, 4_200_000,
            savedUri = picture("save-grid-sunset.png", android.graphics.Color.rgb(214, 110, 60)).toString(),
        ),
        item(
            5, "page", "https://news.example.com/article", DownloadStatus.FAILED,
            error = "This link is a web page or another kind of file, not a picture or video (type text/html).",
        ),
        item(6, "old.jpg", "https://photos.example.org/old.jpg", DownloadStatus.CANCELLED),
        item(
            7, "dance.mp4", "https://video.twimg.com/ext_tw_video/7/pu/vid/avc1/1080x1920/dance.mp4", DownloadStatus.SAVED, 31_000_000, 31_000_000,
            "video/mp4", width = 1080, height = 1920, savedUri = "content://media/external/video/media/7",
        ),
        item(
            8, "match.mp4", "https://video.twimg.com/ext_tw_video/8/pu/vid/avc1/1280x720/match.mp4", DownloadStatus.SAVED, 12_000_000, 12_000_000,
            "video/mp4", width = 1280, height = 720, savedUri = "content://media/external/video/media/8",
        ),
        item(
            9, "post", "https://x.com/someone/status/1234567890123", DownloadStatus.FAILED,
            error = XModel.message(XError.NEEDS_SIGN_IN, null),
        ),
    )

    private fun richMedia(): List<com.drivelift.app.data.MediaItem> = listOf(
        mediaItem(7, picture("save-grid-dance.png", android.graphics.Color.rgb(60, 110, 200)), "dance.mp4", true, 47_000),
        mediaItem(8, picture("save-grid-match.png", android.graphics.Color.rgb(70, 160, 110)), "match.mp4", true, 3_725_000),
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
        scrollTo: Int = 3,
        media: List<com.drivelift.app.data.MediaItem> = emptyList(),
        variants: List<Variant> = usual,
        afterRows: (() -> Unit)? = null,
        rowsCheck: (() -> Unit)? = null,
        verify: () -> Unit,
    ) {
        if (record) java.io.File("build/outputs/screenshots/save-link").mkdirs()
        for (variant in variants) {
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
                                    media = media,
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
                    // The progress panel sits right under the paste row while anything is waiting or saving.
                    val panel = if (SaveBatchModel.summary(items, progress) != null) 1 else 0
                    compose.onNodeWithTag("save-link-list").performScrollToIndex(scrollTo + panel)
                    pump(6)
                    rowsCheck()
                    if (record) {
                        compose.onRoot().captureRoboImage(
                            "build/outputs/screenshots/save-link/$name-rows-${variant.name.lowercase()}.png",
                        )
                    }
                    if (afterRows != null) {
                        afterRows()
                        if (record) {
                            compose.onRoot().captureRoboImage(
                                "build/outputs/screenshots/save-link/$name-details-${variant.name.lowercase()}.png",
                            )
                        }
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
            // Owner report, 14 December 2026 ("Header is not hidden taking substantial space"): even on an
            // empty list the paste panel starts as one slim closed row, with no field or buttons showing.
            compose.onNodeWithText("Paste a link").assertIsDisplayed()
            assertTrue(compose.onAllNodesWithTag("save-link-field").fetchSemanticsNodes().isEmpty())
            val toggle = compose.onNodeWithTag("save-link-paste-toggle")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(Tokens.TouchTarget)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "the closed row must stay one slim line, was ${toggle.height}",
                toggle.height <= Tokens.TouchTarget * 1.5f,
            )
        }
    }

    @Test
    fun mixedQueueShowsProgressWaitingSavedFailedAndCancelled() {
        capture(
            "save-link-queue", richQueue(),
            progress = SaveProgress.State(id = 1, name = "clip_2026.mp4", bytes = 18_400_000, total = 52_000_000),
            message = "Saving 2 links. 1 already in the list.",
            media = richMedia(),
            variants = Variant.entries,
            rowsCheck = {
                compose.onNodeWithTag("save-link-row-1").assertExists()
                compose.onNodeWithTag("save-link-resolution-1", useUnmergedTree = true).assertExists()
                compose.onNodeWithTag("save-link-resolution-7", useUnmergedTree = true).assertExists()
                compose.onNodeWithTag("save-link-resolution-8", useUnmergedTree = true).assertExists()
            },
            afterRows = {
                compose.onNodeWithTag("save-link-row-1").performClick()
                pump(6)
                compose.onNodeWithText(
                    "Saving ${formatBytes(context, 18_400_000)} of ${formatBytes(context, 52_000_000)}. Going to Movies/DriveLift",
                ).assertExists()
                compose.onNodeWithTag("save-link-size-detail").assertExists()
            },
        ) {
            compose.onNodeWithTag("save-link-message").assertIsDisplayed()
        }
    }

    /**
     * Owner request, 16 December 2026: "Same kind of progress in downloader with complete details", with
     * his 2:06 AM screen (one 2.8 GB video saving, ten X posts waiting). The Downloader now opens with the
     * Transfers style panel: the two-arc gauge, the totals, the counts and the files.
     */
    @Test
    fun downloaderShowsTheTransfersStyleProgressPanel() {
        val video = item(
            1, "VJ_WWirggZVHRNKM.mp4", "https://x.com/someone/status/1", DownloadStatus.DOWNLOADING,
            1_300_000_000, 2_800_000_000, "video/mp4",
        )
        val posts = (2L..11L).map { item(it, "X post 21328165205$it", "https://x.com/someone/status/$it", DownloadStatus.QUEUED) }
        val live = SaveProgress.State(
            id = 1, name = "VJ_WWirggZVHRNKM.mp4", bytes = 1_300_000_000, total = 2_800_000_000,
            bytesPerSecond = 1_300_000, secondsLeft = 1_154, folder = "Movies/DriveLift",
        )
        capture(
            "save-link-progress", listOf(video) + posts,
            progress = live,
            variants = Variant.entries,
            rowsCheck = { compose.onNodeWithTag("save-link-row-1").assertExists() },
        ) {
            compose.onNodeWithTag("save-link-list").performScrollToKey("progress")
            pump(6)
            compose.onNodeWithTag("save-link-progress").assertExists()
            compose.onNodeWithTag("save-link-progress-status", useUnmergedTree = true)
                .assertTextEquals("Saving VJ_WWirggZVHRNKM.mp4")
            compose.onNodeWithTag("save-link-progress-detail", useUnmergedTree = true)
                .assertTextEquals("1.3 GB of 2.8 GB  ·  1.3 MB/s  ·  19m left")
            // Outer arc: the whole batch. Inner arc: the video saving now (46 percent).
            compose.onNodeWithTag("progress-gauge-split", useUnmergedTree = true)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Overall 4 percent, this file 46 percent"))
            compose.onNodeWithTag("save-link-progress-counts", useUnmergedTree = true).assertExists()
            // Three files show first, so the tiles stay near the top; the rest open on a tap.
            compose.onNodeWithTag("save-link-progress-row-1", useUnmergedTree = true).assertExists()
            compose.onNodeWithTag("save-link-progress-line-1", useUnmergedTree = true)
                // An X video goes to the vault (owner's request, 19 December 2026), so the row names the vault.
                .assertTextEquals("Saving  ·  1.3 GB of 2.8 GB  ·  1.3 MB/s  ·  19m left  ·  Vault")
            // The queue runs oldest first, so the oldest post (2) is the last row and starts folded away.
            compose.onNodeWithTag("save-link-progress-row-11", useUnmergedTree = true).assertExists()
            assertTrue(compose.onAllNodesWithTag("save-link-progress-row-2", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
            // At large text and on the small screen the button sits below the screen edge, so it is pressed by its action.
            compose.onNodeWithTag("save-link-progress-more")
                .assertHeightIsAtLeast(Tokens.TouchTarget)
                .performSemanticsAction(SemanticsActions.OnClick)
            pump(6)
            compose.onNodeWithTag("save-link-progress-row-2", useUnmergedTree = true).assertExists()
            // With every row open the button sits below the screen edge, so it is pressed by its action.
            compose.onNodeWithTag("save-link-progress-less")
                .assertHeightIsAtLeast(Tokens.TouchTarget)
                .performSemanticsAction(SemanticsActions.OnClick)
            pump(6)
            assertTrue(compose.onAllNodesWithTag("save-link-progress-row-2", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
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
            // With a list on screen the paste panel is a closed drop-down (owner request, 14 December 2026):
            // the search bar and the tiles come first, and one tap on "Paste a link" opens the field.
            assertTrue(compose.onAllNodesWithTag("save-link-field").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag("save-link-paste-toggle").assertIsDisplayed().assertHeightIsAtLeast(Tokens.TouchTarget)
            compose.onNodeWithTag("save-link-paste-toggle").performClick()
            pump(4)
            compose.onNodeWithTag("save-link-save").assertIsDisplayed().assertHeightIsAtLeast(Tokens.TouchTarget)
            compose.onNodeWithTag("save-link-save").assertIsNotEnabled()
            compose.onNodeWithTag("save-link-field").performTextInput("https://example.com/a.jpg")
            pump(4)
            compose.onNodeWithTag("save-link-save").performClick()
            pump(4)
            assertEquals("https://example.com/a.jpg", saved)
            // The progress panel sits between the paste row and these buttons while a file is saving.
            compose.onNodeWithTag("save-link-list").performScrollToKey("actions")
            pump(4)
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
                compose.onNodeWithTag("save-link-row-21").assertExists()
            },
            afterRows = {
                compose.onNodeWithTag("save-link-row-22").performClick()
                pump(6)
                compose.onNodeWithText(XError.NEEDS_SIGN_IN.text).assertExists()
                compose.onNodeWithTag("save-link-sign-in-22").assertExists()
            },
        ) {
            compose.onNodeWithText("Paste a link").assertIsDisplayed()
        }
        capture(
            "save-link-x-failed-b",
            listOf(failed(31, XError.BLOCKED, "gql 403, rest 403"), failed(32, XError.NEEDS_AGE), failed(33, XError.SITE_CHANGED, "gql 404, rest 404")),
            rowsCheck = {
                compose.onNodeWithTag("save-link-row-33").assertExists()
            },
            afterRows = {
                compose.onNodeWithTag("save-link-row-33").performClick()
                pump(6)
                compose.onNodeWithText(XModel.message(XError.SITE_CHANGED, "gql 404, rest 404")).assertExists()
            },
        ) {
            compose.onNodeWithText("Paste a link").assertIsDisplayed()
        }
    }

    @Test
    fun tappingAFailedTileShowsItsActionsAndAFinishedTileOpensTheViewer() {
        var opened: Long? = null
        var retried: Long? = null
        var removed: Long? = null
        var signedIn = false
        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(1f)
        compose.mainClock.autoAdvance = false
        val items = richQueue()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            SaveLinkContent(
                                items = items, progress = SaveProgress.State(), message = null, onBack = {},
                                onSave = {}, onCancel = {}, onRetry = { retried = it }, onRemove = { removed = it },
                                onRetryFailed = {}, onClearFinished = {}, onSignIn = { signedIn = true },
                                onOpen = { opened = it.id }, media = richMedia(),
                            )
                        }
                    }
                }
            }
            pump(8)
            compose.onNodeWithTag("save-link-list").performScrollToKey(9L)
            pump(6)
            // A finished video goes straight to the viewer handler.
            compose.onNodeWithTag("save-link-row-7").performClick()
            pump(4)
            assertEquals(7L, opened)
            // A failed X post opens its card with the reason and Sign in to X, Retry and Remove.
            compose.onNodeWithTag("save-link-row-9").performClick()
            pump(6)
            compose.onNodeWithText(XError.NEEDS_SIGN_IN.text).assertExists()
            compose.onNodeWithTag("save-link-sign-in-9").performClick()
            assertTrue(signedIn)
            compose.onNodeWithTag("save-link-retry-9").performClick()
            pump(4)
            assertEquals(9L, retried)
            // The card closes after Retry; a second tile's Remove works the same way.
            compose.onNodeWithTag("save-link-row-5").performClick()
            pump(6)
            compose.onNodeWithTag("save-link-remove-5").performClick()
            pump(4)
            assertEquals(5L, removed)
        }
    }

    @Test
    fun heldTilesAreSelectedAndRemovedFromTheListTogether() {
        val removed = ArrayList<Long>()
        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(1f)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            SaveLinkContent(
                                items = richQueue(), progress = SaveProgress.State(), message = null, onBack = {},
                                onSave = {}, onCancel = {}, onRetry = {}, onRemove = { removed += it },
                                onRetryFailed = {}, onClearFinished = {}, media = richMedia(),
                            )
                        }
                    }
                }
            }
            pump(8)
            compose.onNodeWithText("Select all").performClick()
            pump(4)
            compose.onNodeWithTag("save-link-selection-bar").assertExists()
            compose.onNodeWithTag("save-link-remove-selected").performClick()
            pump(4)
            // Saving and waiting items stay in the list; only finished, failed and cancelled ones are removed.
            assertEquals(listOf(4L, 5L, 6L, 7L, 8L, 9L), removed.sorted())
        }
    }

    @Test
    fun vaultSavedFilesNeverAppearInSaveToDriveLiftList() {
        val removed = ArrayList<Long>()
        val mixed = listOf(
            item(101, "phone_sunset.jpg", "https://example.com/phone_sunset.jpg", DownloadStatus.SAVED, 4_000_000, 4_000_000, savedUri = "file:///storage/emulated/0/Pictures/DriveLift/phone_sunset.jpg"),
            item(102, "phone_clip.mp4", "https://example.com/phone_clip.mp4", DownloadStatus.SAVED, 12_000_000, 12_000_000, "video/mp4", savedUri = "content://media/external/video/media/102"),
            item(103, "secret_x.jpg", "https://x.com/u/status/103", DownloadStatus.SAVED, 2_000_000, 2_000_000, savedUri = "vault:abc12345"),
            item(104, "secret_ig.mp4", "https://www.instagram.com/reel/xyz/", DownloadStatus.SAVED, 9_000_000, 9_000_000, "video/mp4", savedUri = null),
            item(105, "secret_shared.jpg", "vault-file:file:///tmp/shared.jpg", DownloadStatus.SAVED, 1_000_000, 1_000_000, savedUri = null),
        )
        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(1f)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            SaveLinkContent(
                                items = mixed,
                                progress = SaveProgress.State(),
                                message = null,
                                onBack = {},
                                onSave = {},
                                onCancel = {},
                                onRetry = {},
                                onRemove = { removed += it },
                                onRetryFailed = {},
                                onClearFinished = {},
                            )
                        }
                    }
                }
            }
            pump(8)
            compose.onNodeWithTag("save-link-phone-summary").assertExists()
            compose.onNodeWithText("2 files saved", substring = true).assertExists()
            compose.onNodeWithTag("save-link-row-101").assertExists()
            compose.onNodeWithTag("save-link-row-102").assertExists()
            assertTrue(compose.onAllNodesWithTag("save-link-row-103").fetchSemanticsNodes().isEmpty())
            assertTrue(compose.onAllNodesWithTag("save-link-row-104").fetchSemanticsNodes().isEmpty())
            assertTrue(compose.onAllNodesWithTag("save-link-row-105").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithText("Select all").performClick()
            pump(4)
            compose.onNodeWithTag("save-link-remove-selected").performClick()
            pump(4)
            assertEquals(listOf(101L, 102L), removed.sorted())
        }
    }
}
