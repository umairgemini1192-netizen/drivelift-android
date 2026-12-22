package com.drivelift.app.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.drivelift.app.transfer.Destination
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class DashboardPartsTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private fun pump() = repeat(6) {
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }

    @Test
    fun ringArcChartAndEmptyStatesRenderNoData() {
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            Column(
                                Modifier.padding(Tokens.Medium),
                                verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                            ) {
                                DashboardRingGauge(centerLabel = "68%", fraction = 0.68f, state = DashboardPartState.NORMAL)
                                DashboardRingGauge(centerLabel = "0%", fraction = 0f, state = DashboardPartState.EMPTY)
                                DashboardSegmentedArc(
                                    centerLabel = "6.4 GB",
                                    subLabel = "Safe",
                                    segments = listOf(
                                        ArcSegment(2f, DashboardAccent.GREEN, "Safe"),
                                        ArcSegment(3f, DashboardAccent.CYAN, "Caches"),
                                        ArcSegment(1.4f, DashboardAccent.AMBER, "Review"),
                                    ),
                                )
                                DashboardGlowChart(
                                    series = listOf(GlowSeries("Drain", DashboardAccent.CYAN, listOf(0.4f, null, 0.7f))),
                                    xLabels = listOf("10:00", "12:00", "14:00"),
                                    yLabels = listOf("10%", "0%"),
                                    selectedIndex = 2,
                                    bubbleText = { "14:00  7%" },
                                    state = DashboardPartState.HIGHLIGHTED,
                                )
                                DashboardHorizontalPillBar(
                                    label = "Hidden caches",
                                    valueText = "3 GB",
                                    fraction = 0.6f,
                                )
                            }
                        }
                    }
                }
            }
            pump()
            compose.onNodeWithText("68%").assertExists()
            compose.onNodeWithText("No data").assertExists()
            compose.onNodeWithText("6.4 GB").assertExists()
            compose.onNodeWithText("14:00  7%").assertExists()
            compose.onNodeWithText("Hidden caches").assertExists()
        }
    }

    @Test
    fun emptyStatTileAndPillBarPreserveCustomCollectingText() {
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            Column(
                                Modifier.padding(Tokens.Medium),
                                verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                            ) {
                                DashboardStatTile(value = "Collecting data", label = "Extra vs Auto", state = DashboardPartState.EMPTY)
                                DashboardStatTile(value = "", label = "Blank", state = DashboardPartState.EMPTY)
                                DashboardHorizontalPillBar(label = "Wi-Fi", valueText = "Collecting data", fraction = 0f, state = DashboardPartState.EMPTY)
                                DashboardHorizontalPillBar(label = "Empty", valueText = "", fraction = 0f, state = DashboardPartState.EMPTY)
                            }
                        }
                    }
                }
            }
            pump()
            assertEquals(2, compose.onAllNodesWithText("Collecting data").fetchSemanticsNodes().size)
            compose.onNodeWithText("--").assertExists()
            compose.onNodeWithText("No data").assertExists()
        }
    }

    @Test
    fun treemapFiltersSortAndListModeHandleInteractions() {
        var clicked: String? = null
        var toggled: String? = null
        var sortedBy by mutableStateOf("newest")
        val items = listOf(
            TreemapItem("cam", "Camera", "60 GB", 60L, DashboardAccent.CYAN),
            TreemapItem("dl", "Downloads", "25 GB", 25L, DashboardAccent.VIOLET),
            TreemapItem("other", "Other", "15 GB", 15L, DashboardAccent.GREEN),
        )
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            Column(
                                Modifier.padding(Tokens.Medium),
                                verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                            ) {
                                DashboardTreemap(items = items, onItemClick = { clicked = it.id })
                                DashboardTreemap(items = items, onItemClick = { clicked = it.id }, listMode = true)
                                DashboardStatTile(value = "32 °C", label = "Temp", icon = Icons.Outlined.Thermostat)
                                DashboardFilterChips(
                                    options = listOf(
                                        DashboardFilterOption("photos", "Photos", Icons.Outlined.Image, selected = true),
                                        DashboardFilterOption("videos", "Videos", Icons.Outlined.Videocam, selected = false),
                                    ),
                                    onToggle = { toggled = it },
                                    columns = 2,
                                )
                                DashboardSortControl(
                                    options = listOf(
                                        DashboardSortOption("newest", "Newest"),
                                        DashboardSortOption("oldest", "Oldest"),
                                        DashboardSortOption("largest", "Largest"),
                                        DashboardSortOption("name", "Name"),
                                    ),
                                    selectedId = sortedBy,
                                    onSelect = { sortedBy = it },
                                )
                            }
                        }
                    }
                }
            }
            pump()
            compose.onAllNodesWithText("Camera")[0].performClick()
            pump()
            assertEquals("cam", clicked)
            compose.onNodeWithText("Photos").performClick()
            pump()
            assertEquals("photos", toggled)
            compose.onNodeWithText("Newest").performClick()
            pump()
            compose.onNodeWithText("Largest").performClick()
            pump()
            assertEquals("largest", sortedBy)
            compose.onNodeWithText("32 °C").assertExists()
        }
    }

    @Test
    fun moveDestinationSheetShowsWarningSelectionAndConfirmState() {
        var selected by mutableStateOf<MoveDestinationTarget?>(null)
        var confirmed = false
        val phoneFolders = listOf(MovePhoneFolderItem("cam", "Camera", "DCIM/Camera", "external_primary"))
        val driveOptions = listOf(MoveDriveOption("trips", "Trips", Destination("f1", "My Drive / Trips")))
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        MoveDestinationSheetContent(
                            title = "Move to",
                            subtitle = "2 files",
                            warningText = "Files will leave Vault encryption.",
                            phoneFolders = phoneFolders,
                            driveOptions = driveOptions,
                            selectedTarget = selected,
                            onSelectTarget = { selected = it },
                            onConfirm = { confirmed = true },
                            modifier = Modifier.padding(Tokens.Edge),
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("move-sheet-warning").assertExists()
            compose.onNodeWithTag("move-sheet-confirm").assertIsNotEnabled()
            compose.onNodeWithTag("move-sheet-drive-trips").performClick()
            pump()
            assertTrue(selected is MoveDestinationTarget.DriveFolder)
            compose.onNodeWithTag("move-sheet-confirm").performClick()
            pump()
            assertTrue(confirmed)
        }
    }

    @Test
    fun moveDestinationSheetSupportsOptionalVaultTarget() {
        var selected by mutableStateOf<MoveDestinationTarget?>(null)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        MoveDestinationSheetContent(
                            title = "Save export to",
                            phoneFolders = listOf(MovePhoneFolderItem("movies", "Movies", "Movies/DriveLift", "external_primary")),
                            driveOptions = emptyList(),
                            selectedTarget = selected,
                            onSelectTarget = { selected = it },
                            onConfirm = {},
                            showVaultOption = true,
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("move-sheet-vault").performClick()
            pump()
            assertEquals(MoveDestinationTarget.Vault, selected)
        }
    }

    @Test
    fun sharedControlsMeetTouchTargetAtLargeFont() {
        RuntimeEnvironment.setFontScale(1.5f)
        try {
            compose.mainClock.autoAdvance = false
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity {
                    it.setContent {
                        DriveLiftTheme {
                            GlassBackdrop {
                                Column(Modifier.padding(Tokens.Medium), verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                                    DashboardFilterChips(
                                        options = listOf(DashboardFilterOption("photos", "Photos", Icons.Outlined.Image, selected = true)),
                                        onToggle = {},
                                    )
                                    DashboardSortControl(
                                        options = listOf(DashboardSortOption("newest", "Newest")),
                                        selectedId = "newest",
                                        onSelect = {},
                                    )
                                    DashboardStatTile(value = "32 °C", label = "Temperature", icon = Icons.Outlined.Thermostat)
                                }
                            }
                        }
                    }
                }
                pump()
                compose.onNodeWithText("Photos").assertHeightIsAtLeast(Tokens.TouchTarget - Tokens.Medium)
                compose.onNodeWithText("Temperature").assertExists()
                compose.onNodeWithText("32 °C").assertExists()
            }
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun treemapShowsNameAndSizeOnSmallWhatsAppTile() {
        val items = listOf(
            TreemapItem("cam", "Camera", "60 GB", 60_000_000_000L, DashboardAccent.CYAN),
            TreemapItem("sc", "Screenshots", "12 GB", 12_000_000_000L, DashboardAccent.VIOLET),
            TreemapItem("wa", "WhatsApp Images", "2.4 GB", 2_400_000_000L, DashboardAccent.GREEN),
        )
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            Column(Modifier.padding(Tokens.Medium)) {
                                DashboardTreemap(items = items, onItemClick = {})
                            }
                        }
                    }
                }
            }
            pump()
            compose.onNodeWithText("WhatsApp Images").assertExists()
            compose.onNodeWithText("2.4 GB").assertExists()
        }
    }
}
