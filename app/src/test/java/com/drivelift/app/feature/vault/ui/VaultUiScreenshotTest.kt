package com.drivelift.app.feature.vault.ui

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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import com.drivelift.app.feature.vault.VaultBusy
import com.drivelift.app.feature.vault.VaultMoveProgress
import com.drivelift.app.feature.vault.VaultPhase
import com.drivelift.app.feature.vault.VaultUiState
import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.feature.vault.engine.VaultKeys
import com.drivelift.app.feature.vault.engine.VaultOriginal
import com.drivelift.app.feature.vault.engine.VaultOriginalsPlan
import com.drivelift.app.feature.vault.engine.VaultStore
import com.drivelift.app.ui.AppViewModel
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LocalVideoSurfaceOverride
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.formatBytes
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.io.File

/**
 * The encrypted vault's screens at standard, 1.5x text and 320dp width, written under
 * `build/outputs/screenshots/v3/` so the counted baseline in `build/outputs/screenshots/` is
 * unchanged. All pictures are generated gradients; no real photos.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class VaultUiScreenshotTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val record = System.getProperty("roborazzi.test.record") == "true"

    private enum class Variant(val qualifiers: String, val fontScale: Float) {
        STANDARD("w360dp-h780dp-xhdpi", 1f),
        LARGE_FONT("w360dp-h780dp-xhdpi", 1.5f),
        COMPACT("w320dp-h640dp-xhdpi", 1f),
    }

    private val entries = listOf(
        entry("a1", "Passport scan.jpg", "image/jpeg", 2_400_000, thumb = true),
        entry("a2", "Family trip.mp4", "video/mp4", 84_000_000, thumb = true),
        entry("a3", "Bank statement.pdf", "application/pdf", 640_000),
        entry("a4", "Voice note.m4a", "audio/mp4", 3_100_000),
        entry("a5", "Notes.txt", "text/plain", 4_200),
        entry("a6", "Contracts.zip", "application/zip", 12_000_000),
    )

    private fun entry(id: String, name: String, mime: String, size: Long, thumb: Boolean = false) = VaultEntry(
        id = "item0000$id",
        name = name,
        mime = mime,
        size = size,
        sha256 = "0".repeat(64),
        // The vault now sorts newest first, so a1 is the newest and the list keeps its order.
        addedAtMs = 1_000L + (10 - id.last().digitToInt()) * 1_000L,
        hasThumbnail = thumb,
    )

    /** A generated gradient in place of a photo. */
    private fun gradient(seed: Int): ImageBitmap {
        val bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
        val start = android.graphics.Color.HSVToColor(floatArrayOf((seed * 70f) % 360f, 0.55f, 0.85f))
        val end = android.graphics.Color.HSVToColor(floatArrayOf((seed * 70f + 120f) % 360f, 0.65f, 0.45f))
        val paint = Paint().apply { shader = LinearGradient(0f, 0f, 192f, 192f, start, end, Shader.TileMode.CLAMP) }
        Canvas(bitmap).drawRect(0f, 0f, 192f, 192f, paint)
        return bitmap.asImageBitmap()
    }

    private val thumbs: suspend (VaultEntry) -> ImageBitmap? = { e -> if (e.hasThumbnail) gradient(e.id.last().code) else null }

    @Before
    fun setUp() {
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
        RuntimeEnvironment.setFontScale(1f)
    }

    @After
    fun tearDown() {
        RuntimeEnvironment.setFontScale(1f)
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
        pump(6)
    }

    private fun pump(times: Int = 8) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
        Thread.sleep(10)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String, content: @Composable () -> Unit, verify: (Variant) -> Unit) {
        if (record) File("build/outputs/screenshots/v3").mkdirs()
        for (variant in Variant.entries) {
            RuntimeEnvironment.setQualifiers(variant.qualifiers)
            RuntimeEnvironment.setFontScale(variant.fontScale)
            compose.mainClock.autoAdvance = false
            pump(4)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                    activity.setContent { DriveLiftTheme { content() } }
                }
                pump(10)
                verify(variant)
                if (record) captureScreenRoboImage("build/outputs/screenshots/v3/$name-${variant.name.lowercase()}.png")
            }
        }
    }

    @Test
    fun lockedVaultAsksForUnlock() {
        var unlocks = 0
        capture(
            name = "vault-locked",
            content = { VaultScreen(VaultUiState(unlocked = false), VaultActions(onUnlock = { unlocks++ })) },
            verify = {
                compose.onNodeWithTag("vault-locked").assertIsDisplayed()
                compose.onNodeWithTag("vault-gate-primary").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("vault-gate-close").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("vault-gate-primary").performClick()
                pump(2)
            },
        )
        assertEquals(Variant.entries.size, unlocks)
    }

    @Test
    fun phoneWithoutScreenLockIsSentToSecuritySettings() {
        capture(
            name = "vault-needs-screen-lock",
            content = { VaultScreen(VaultUiState(unlocked = false, canUnlock = false), VaultActions()) },
            verify = {
                compose.onNodeWithTag("vault-needs-screen-lock").assertIsDisplayed()
                compose.onNodeWithText("Open security settings").assertIsDisplayed()
            },
        )
    }

    @Test
    fun emptyVaultExplainsWhatItKeepsAndWhatIsLostOnUninstall() {
        capture(
            name = "vault-empty",
            content = { VaultScreen(VaultUiState(unlocked = true, phase = VaultPhase.Ready), VaultActions()) },
            verify = {
                compose.onNodeWithTag("vault-empty").assertIsDisplayed()
                compose.onNodeWithTag("vault-empty-action").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("vault-add").assertHeightIsAtLeast(Tokens.TouchTarget)
            },
        )
    }

    @Test
    fun filledVaultShowsThumbnailsDetailsAndANotice() {
        capture(
            name = "vault-grid",
            content = {
                VaultScreen(
                    VaultUiState(
                        unlocked = true,
                        phase = VaultPhase.Ready,
                        entries = entries,
                        notice = "2 files were encrypted into the vault and checked.",
                    ),
                    VaultActions(),
                    loadThumbnail = thumbs,
                )
            },
            verify = {
                compose.onNodeWithTag("vault-grid").assertIsDisplayed()
                compose.onNodeWithTag("vault-tile-item0000a1").assertIsDisplayed()
                compose.onNodeWithTag("vault-notice-ok").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("vault-close").assertHeightIsAtLeast(Tokens.TouchTarget)
            },
        )
    }

    @Test
    fun encryptingShowsProgress() {
        capture(
            name = "vault-busy",
            content = {
                VaultScreen(
                    VaultUiState(
                        unlocked = true,
                        phase = VaultPhase.Ready,
                        entries = entries.take(2),
                        busy = VaultBusy(label = "Encrypting", done = 1, total = 4),
                    ),
                    VaultActions(),
                    loadThumbnail = thumbs,
                )
            },
            verify = { compose.onNodeWithText("Encrypting 2 of 4").assertIsDisplayed() },
        )
    }

    @Test
    fun originalsAreOnlyTrashedFromAnExplicitChoice() {
        var trashed = 0
        var kept = 0
        val plan = VaultOriginalsPlan(
            eligible = listOf(VaultOriginal("Passport scan.jpg", 2_400_000, "content://media/external/images/media/1")),
            heldByTransfer = listOf(VaultOriginal("Family trip.mp4", 84_000_000, "content://media/external/video/media/2")),
            notPhoneMedia = listOf(VaultOriginal("Bank statement.pdf", 640_000, null)),
        )
        capture(
            name = "vault-originals",
            content = {
                VaultScreen(
                    VaultUiState(unlocked = true, phase = VaultPhase.Ready, entries = entries, originals = plan),
                    VaultActions(onTrashOriginals = { trashed++ }, onKeepOriginals = { kept++ }),
                    loadThumbnail = thumbs,
                )
            },
            verify = {
                compose.onNodeWithTag("vault-originals").assertIsDisplayed()
                compose.onNodeWithTag("vault-originals-held").assertIsDisplayed()
                compose.onNodeWithTag("vault-originals-primary").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("vault-originals-secondary").assertHeightIsAtLeast(Tokens.TouchTarget)
            },
        )
        // Showing the choice never trashes anything by itself.
        assertEquals(0, trashed)
        assertEquals(0, kept)
    }

    @Test
    fun noTrashButtonWhenNoOriginalCanGo() {
        val plan = VaultOriginalsPlan(
            eligible = emptyList(),
            heldByTransfer = listOf(VaultOriginal("Family trip.mp4", 84_000_000, "content://media/external/video/media/2")),
            notPhoneMedia = emptyList(),
        )
        capture(
            name = "vault-originals-held",
            content = {
                VaultScreen(
                    VaultUiState(unlocked = true, phase = VaultPhase.Ready, entries = entries, originals = plan),
                    VaultActions(),
                )
            },
            verify = {
                compose.onNodeWithTag("vault-originals-secondary").assertIsDisplayed()
                assertEquals(
                    0,
                    compose.onAllNodesWithTagCount("vault-originals-primary"),
                )
            },
        )
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTagCount(tag: String): Int =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size

    @Test
    fun deleteAsksFirstAndSaysItIsPermanent() {
        val target = entries[2]
        val sizeText = formatBytes(RuntimeEnvironment.getApplication(), target.size)
        capture(
            name = "vault-delete",
            content = {
                VaultScreen(
                    VaultUiState(unlocked = true, phase = VaultPhase.Ready, entries = entries, confirmDelete = listOf(target)),
                    VaultActions(),
                    loadThumbnail = thumbs,
                )
            },
            verify = {
                compose.onNodeWithTag("vault-delete").assertIsDisplayed()
                compose.onNodeWithText("Delete 1 file from the vault?").assertIsDisplayed()
                compose.onNodeWithText("permanently deleted", substring = true).assertExists()
                // The tile behind the dialog shows the size too; the dialog's own line names the file and size.
                compose.onNodeWithText("${target.name} ($sizeText) will be permanently deleted", substring = true).assertExists()
                compose.onNodeWithText("Delete for good").assertIsDisplayed()
                compose.onNodeWithTag("vault-delete-secondary").assertHeightIsAtLeast(Tokens.TouchTarget)
            },
        )
    }

    @Test
    fun viewerBarForAFileThatCannotBeShownOffersExport() {
        val store = VaultStore(File(RuntimeEnvironment.getApplication().cacheDir, "vault-ui-test"), VaultKeys { error("not used") })
        val appVm = AppViewModel(RuntimeEnvironment.getApplication())
        capture(
            name = "vault-viewer-other",
            content = {
                VaultScreen(
                    VaultUiState(unlocked = true, phase = VaultPhase.Ready, entries = entries, viewing = entries[5]),
                    VaultActions(),
                    viewer = { entry, actions -> VaultViewer(appVm, store, entry, actions, saveFrame = { _, _, _ -> }) },
                )
            },
            verify = {
                compose.onNodeWithTag("vault-viewer-bar").assertIsDisplayed()
                compose.onNodeWithTag("vault-viewer-notice").assertIsDisplayed()
                compose.onNodeWithTag("vault-viewer-move").assertHeightIsAtLeast(Tokens.TouchTarget)
                assertEquals(0, compose.onAllNodesWithTagCount("vault-viewer-move-to-phone"))
                compose.onNodeWithTag("vault-viewer-export").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("vault-viewer-delete").assertHeightIsAtLeast(Tokens.TouchTarget)
            },
        )
    }

    @Test
    fun problemStateSaysNothingWasChanged() {
        capture(
            name = "vault-problem",
            content = {
                VaultScreen(
                    VaultUiState(
                        unlocked = true,
                        phase = VaultPhase.Problem("The vault key is on this phone but Android's key store could not open it."),
                    ),
                    VaultActions(),
                )
            },
            verify = { compose.onNodeWithTag("vault-problem").assertIsDisplayed() },
        )
    }

    @Test
    fun aLongPressPicksFilesAndTheSharedBarOffersMoveToDrive() {
        var picked: String? = null
        var sendAsked = 0
        var deleteAsked = 0
        val withDone = entries.mapIndexed { i, e -> if (i == 1) e.copy(driveFileId = "drive1", sentToDriveAtMs = 2_000L) else e }
        capture(
            name = "vault-selecting",
            content = {
                VaultScreen(
                    VaultUiState(
                        unlocked = true,
                        phase = VaultPhase.Ready,
                        entries = withDone,
                        selected = setOf(withDone[0].id, withDone[2].id),
                    ),
                    VaultActions(
                        onToggleSelect = { picked = it.id },
                        onMoveToDrive = { sendAsked++ },
                        onAskDeleteSelected = { deleteAsked++ },
                    ),
                    loadThumbnail = thumbs,
                )
            },
            verify = {
                compose.onNodeWithTag("vault-selection-bar").assertIsDisplayed()
                compose.onNodeWithText("2 selected").assertIsDisplayed()
                compose.onNodeWithTag("vault-on-drive-item0000a2", useUnmergedTree = true).assertExists()
                compose.onNodeWithTag("vault-check-item0000a1", useUnmergedTree = true).assertExists()
                // The Phone screen's own selection bar: count, size, Clear, Delete and Move.
                compose.onNodeWithTag("selection-action-bar").assertIsDisplayed()
                compose.onNodeWithText("2 items").assertIsDisplayed()
                compose.onNodeWithTag("selection-delete").assertIsDisplayed().assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("selection-move-to-drive").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("vault-move-note").assertExists()
                compose.onNodeWithTag("vault-select-all").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("vault-selection-clear").assertHeightIsAtLeast(Tokens.TouchTarget)
                // While picking, a tap picks or unpicks instead of opening the file.
                compose.onNodeWithTag("vault-tile-item0000a2").performClick()
                assertEquals("item0000a2", picked)
                compose.onNodeWithTag("selection-delete").performClick()
                compose.onNodeWithTag("selection-move-to-drive").performClick()
                // PR #249's separate vault phone-folder button is removed in favor of the unified move sheet.
                assertEquals(0, compose.onAllNodesWithTagCount("vault-move-to-phone"))
                compose.onNodeWithTag("vault-filter-control").assertExists()
                compose.onNodeWithTag("vault-sort-control").assertExists()
                compose.onNodeWithTag("vault-grid-density").assertExists()
            },
        )
        assertEquals(Variant.entries.size, sendAsked)
        assertEquals(Variant.entries.size, deleteAsked)
    }

    @Test
    fun aLongPressStartsPickingAndTheDoneMarkShowsOutsidePicking() {
        var picked: String? = null
        var opened: String? = null
        val withDone = entries.mapIndexed { i, e -> if (i == 0) e.copy(driveFileId = "drive1", sentToDriveAtMs = 2_000L) else e }
        capture(
            name = "vault-on-drive",
            content = {
                VaultScreen(
                    VaultUiState(unlocked = true, phase = VaultPhase.Ready, entries = withDone),
                    VaultActions(onToggleSelect = { picked = it.id }, onOpen = { opened = it.id }),
                    loadThumbnail = thumbs,
                )
            },
            verify = {
                compose.onNodeWithTag("vault-top-bar").assertIsDisplayed()
                compose.onNodeWithTag("vault-on-drive-item0000a1", useUnmergedTree = true).assertExists()
                compose.onNodeWithTag("vault-tile-item0000a2").performTouchInput { longClick() }
                assertEquals("item0000a2", picked)
                compose.onNodeWithTag("vault-tile-item0000a1").performClick()
                assertEquals("item0000a1", opened)
            },
        )
    }

    @Test
    fun moveToDriveOpensTheAppsDestinationSheetAndSaysDriveCopiesAreNotEncrypted() {
        var shownTitle: String? = null
        var shownBody: String? = null
        var browsed = 0
        capture(
            name = "vault-move",
            content = {
                VaultScreen(
                    VaultUiState(
                        unlocked = true,
                        phase = VaultPhase.Ready,
                        entries = entries,
                        askMove = listOf(entries[0].id, entries[1].id),
                    ),
                    VaultActions(onBrowseFolders = { browsed++ }),
                    loadThumbnail = thumbs,
                    driveParts = VaultDriveParts(
                        destinationSheet = { title, body, _, onBrowse, _, _ ->
                            shownTitle = title
                            shownBody = body
                            Text(title, modifier = Modifier.testTag("fake-destination-sheet").clickable(onClick = onBrowse))
                        },
                    ),
                )
            },
            verify = {
                compose.onNodeWithTag("fake-destination-sheet").assertIsDisplayed()
                compose.onNodeWithTag("fake-destination-sheet").performClick()
            },
        )
        assertEquals("Move 2 items", shownTitle)
        assertTrue(shownBody!!.contains("leave Vault encryption"))
        assertTrue(shownBody!!.contains("not encrypted"))
        assertTrue(shownBody!!.contains("only after its copy is checked"))
        assertEquals(Variant.entries.size, browsed)
    }

    @Test
    fun theFolderPickerIsTheAppsOwn() {
        capture(
            name = "vault-move-folder",
            content = {
                VaultScreen(
                    VaultUiState(
                        unlocked = true,
                        phase = VaultPhase.Ready,
                        entries = entries,
                        askMove = listOf(entries[0].id),
                        pickingFolder = true,
                    ),
                    VaultActions(),
                    loadThumbnail = thumbs,
                    driveParts = VaultDriveParts(
                        folderPicker = { _, _ -> Text("Drive folders", modifier = Modifier.testTag("fake-folder-picker")) },
                    ),
                )
            },
            verify = {
                compose.onNodeWithTag("vault-folder-picker").assertIsDisplayed()
                compose.onNodeWithTag("fake-folder-picker").assertIsDisplayed()
            },
        )
    }

    @Test
    fun movingFilesShowTheirProgressAndAMark() {
        capture(
            name = "vault-moving",
            content = {
                VaultScreen(
                    VaultUiState(
                        unlocked = true,
                        phase = VaultPhase.Ready,
                        entries = entries,
                        moving = setOf(entries[1].id, entries[2].id),
                        moveProgress = VaultMoveProgress(
                            name = "Family trip.mp4",
                            checking = false,
                            sent = 40_000_000,
                            total = 84_000_000,
                            bytesPerSec = 4_000_000,
                            left = 2,
                            batch = 3,
                            toUpload = 2,
                        ),
                    ),
                    VaultActions(),
                    loadThumbnail = thumbs,
                )
            },
            verify = {
                compose.onNodeWithTag("vault-moving").assertIsDisplayed()
                compose.onNodeWithText("Moving to Drive: Family trip.mp4").assertIsDisplayed()
                // The shared Transfers gauge, not a bar of its own.
                compose.onNodeWithTag("vault-moving-gauge").assertExists()
                compose.onNodeWithTag("vault-moving-item0000a2", useUnmergedTree = true).assertExists()
            },
        )
    }

    @Test
    fun earlierGallerySavesAreCountedAndOnlyMovedOnRequest() {
        var moved = 0
        capture(
            name = "vault-gallery-saves",
            content = {
                VaultScreen(
                    VaultUiState(
                        unlocked = true,
                        phase = VaultPhase.Ready,
                        entries = entries.take(3),
                        gallerySaves = (1..12).map { "content://media/external_primary/images/media/$it" },
                    ),
                    VaultActions(onMoveGallerySaves = { moved++ }),
                    loadThumbnail = thumbs,
                )
            },
            verify = {
                compose.onNodeWithText("12 earlier saves are still in your Gallery").assertIsDisplayed()
                compose.onNodeWithTag("vault-gallery-saves-later").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("vault-gallery-saves-move").assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("vault-gallery-saves-move").performClick()
            },
        )
        assertEquals(Variant.entries.size, moved)
    }

    @Test
    fun vaultCompactFilterDropdownPixel8Pro() {
        val p8pVariants = listOf(
            "w448dp-h997dp-normal-long-notround-any-480dpi-keyshidden-nonav" to 1f to "pixel8pro-standard",
            "w448dp-h997dp-normal-long-notround-any-480dpi-keyshidden-nonav" to 1.5f to "pixel8pro-large_font",
        )
        if (record) File("build/outputs/screenshots/v3").mkdirs()
        for ((spec, suffix) in p8pVariants) {
            val (qualifiers, fontScale) = spec
            RuntimeEnvironment.setQualifiers(qualifiers)
            RuntimeEnvironment.setFontScale(fontScale)
            compose.mainClock.autoAdvance = false
            pump(4)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                    activity.setContent {
                        DriveLiftTheme {
                            VaultScreen(
                                VaultUiState(unlocked = true, phase = VaultPhase.Ready, entries = entries),
                                VaultActions(),
                                loadThumbnail = thumbs,
                            )
                        }
                    }
                }
                pump(10)
                compose.onNodeWithTag("vault-filter-control").assertIsDisplayed().assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("vault-sort-control").assertIsDisplayed()
                compose.onNodeWithText("Filter").assertIsDisplayed()
                compose.onNodeWithTag("vault-filter-control").performClick()
                pump(6)
                compose.onNodeWithText("Photos").assertIsDisplayed().performClick()
                pump(6)
                compose.onNodeWithText("Filter (1)").assertIsDisplayed()
                if (record) captureScreenRoboImage("build/outputs/screenshots/v3/vault-filter-p8p-$suffix.png")
            }
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    fun vaultSelectionDeleteAndConfirmPixel8Pro() {
        val p8pVariants = listOf(
            "w448dp-h997dp-normal-long-notround-any-480dpi-keyshidden-nonav" to 1f to "pixel8pro-standard",
            "w448dp-h997dp-normal-long-notround-any-480dpi-keyshidden-nonav" to 1.5f to "pixel8pro-large_font",
        )
        if (record) File("build/outputs/screenshots").mkdirs()
        val deleting = listOf(entries[0], entries[1])
        val totalSize = formatBytes(RuntimeEnvironment.getApplication(), deleting.sumOf { it.size })
        for ((spec, suffix) in p8pVariants) {
            val (qualifiers, fontScale) = spec
            RuntimeEnvironment.setQualifiers(qualifiers)
            RuntimeEnvironment.setFontScale(fontScale)
            compose.mainClock.autoAdvance = false
            pump(4)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                    activity.setContent {
                        DriveLiftTheme {
                            VaultScreen(
                                VaultUiState(
                                    unlocked = true,
                                    phase = VaultPhase.Ready,
                                    entries = entries,
                                    selected = deleting.map { it.id }.toSet(),
                                ),
                                VaultActions(),
                                loadThumbnail = thumbs,
                            )
                        }
                    }
                }
                pump(10)
                compose.onNodeWithTag("selection-delete").assertIsDisplayed().assertHeightIsAtLeast(Tokens.TouchTarget)
                compose.onNodeWithTag("selection-move-to-drive").assertIsDisplayed().assertHeightIsAtLeast(Tokens.TouchTarget)
                if (record) captureScreenRoboImage("build/outputs/screenshots/vault-selection-delete-$suffix.png")
            }
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                    activity.setContent {
                        DriveLiftTheme {
                            VaultScreen(
                                VaultUiState(
                                    unlocked = true,
                                    phase = VaultPhase.Ready,
                                    entries = entries,
                                    confirmDelete = deleting,
                                ),
                                VaultActions(),
                                loadThumbnail = thumbs,
                            )
                        }
                    }
                }
                pump(10)
                compose.onNodeWithTag("vault-delete").assertIsDisplayed()
                compose.onNodeWithText("Delete 2 files from the vault?").assertIsDisplayed()
                compose.onNodeWithText(totalSize, substring = true).assertExists()
                compose.onNodeWithText("permanently deleted", substring = true).assertExists()
                compose.onNodeWithText("Delete for good").assertIsDisplayed()
                if (record) captureScreenRoboImage("build/outputs/screenshots/vault-delete-multi-$suffix.png")
            }
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    fun vaultVideoTopBarPixel8Pro() {
        val p8pVariants = listOf(
            "w448dp-h997dp-normal-long-notround-any-480dpi-keyshidden-nonav" to 1f to "pixel8pro-standard",
            "w448dp-h997dp-normal-long-notround-any-480dpi-keyshidden-nonav" to 1.5f to "pixel8pro-large_font",
        )
        if (record) File("build/outputs/screenshots").mkdirs()
        val store = VaultStore(File(RuntimeEnvironment.getApplication().cacheDir, "vault-video-ui-test"), VaultKeys { error("not used") })
        val appVm = AppViewModel(RuntimeEnvironment.getApplication())
        for ((spec, suffix) in p8pVariants) {
            val (qualifiers, fontScale) = spec
            RuntimeEnvironment.setQualifiers(qualifiers)
            RuntimeEnvironment.setFontScale(fontScale)
            compose.mainClock.autoAdvance = false
            pump(4)
            var closed = 0
            var moved = 0
            var exported = 0
            var deleted = 0
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                    activity.setContent {
                        DriveLiftTheme {
                            CompositionLocalProvider(
                                LocalVideoSurfaceOverride provides { mod -> Box(mod.background(GlassPalette.OledBlack)) },
                            ) {
                                VaultScreen(
                                    VaultUiState(
                                        unlocked = true,
                                        phase = VaultPhase.Ready,
                                        entries = entries,
                                        viewing = entries[1],
                                    ),
                                    VaultActions(
                                        onCloseViewer = { closed++ },
                                        onMoveToDrive = { moved++ },
                                        onExport = { exported++ },
                                        onAskDelete = { deleted++ },
                                    ),
                                    viewer = { entry, actions ->
                                        VaultViewer(appVm, store, entry, actions, saveFrame = { _, _, _ -> })
                                    },
                                )
                            }
                        }
                    }
                }
                pump(10)
                compose.onNodeWithTag("vault-viewer-bar").assertIsDisplayed()
                compose.onNodeWithTag("vault-viewer-close").assertIsDisplayed().assertHeightIsAtLeast(Tokens.TouchTarget).performClick()
                compose.onNodeWithTag("vault-viewer-move").assertIsDisplayed().assertHeightIsAtLeast(Tokens.TouchTarget).performClick()
                compose.onNodeWithTag("vault-viewer-export").assertIsDisplayed().assertHeightIsAtLeast(Tokens.TouchTarget).performClick()
                compose.onNodeWithTag("vault-viewer-delete").assertIsDisplayed().assertHeightIsAtLeast(Tokens.TouchTarget).performClick()
                if (record) captureScreenRoboImage("build/outputs/screenshots/vault-video-topbar-$suffix.png")
            }
            assertTrue(closed >= 1)
            assertTrue(moved >= 1)
            assertTrue(exported >= 1)
            assertTrue(deleted >= 1)
        }
    }
}
