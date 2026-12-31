package com.drivelift.app.feature.sidepanel

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.RectF
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import com.drivelift.app.feature.cockpit.hardware.AndroidAutoTileState
import com.drivelift.app.feature.cockpit.hardware.BluetoothTileState
import com.drivelift.app.feature.cockpit.hardware.CockpitQuickControlsState
import com.drivelift.app.feature.cockpit.hardware.CockpitRingerMode
import com.drivelift.app.feature.cockpit.hardware.RingerTileState
import com.drivelift.app.feature.cockpit.hardware.TorchUiState
import com.drivelift.app.feature.volumebubble.PanelStart
import com.drivelift.app.feature.volumebubble.PillSize
import com.drivelift.app.feature.volumebubble.PillVisualState
import com.drivelift.app.feature.volumebubble.SidePanelPage
import com.drivelift.app.feature.volumebubble.drawPill
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.GlassBackdrop
import com.drivelift.app.ui.Tokens
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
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
import java.io.File

/**
 * Synthetic screenshots and Compose behavior tests for PR B: two-part pill states (software
 * fallback), Apps with folders, open folder sheet, hold menu, Edit mode with tray and letter
 * strip, Tools page with the 4 shared Cockpit LivingSwitches + 12 tools, Settings with live
 * real-pill preview, and More settings on both screen edges.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SidePanelScreenshotTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val record = System.getProperty("roborazzi.test.record") == "true"

    private enum class Variant(val qualifiers: String, val fontScale: Float) {
        STANDARD("w360dp-h780dp-xhdpi", 1f),
        LARGE_FONT("w360dp-h780dp-xhdpi", 1.5f),
        COMPACT("w320dp-h640dp-xhdpi", 1f),
    }

    private fun iconBitmap(bgHex: Int, glyph: String): Bitmap {
        val bmp = Bitmap.createBitmap(84, 84, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgHex }
        c.drawCircle(42f, 42f, 42f, p)
        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.WHITE
            textSize = 36f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        c.drawText(glyph, 42f, 54f, t)
        return bmp
    }

    private val syntheticApps by lazy {
        listOf(
            PinnedAppInfo("com.syn.alpha", "Alpha", iconBitmap = iconBitmap(AndroidColor.rgb(34, 197, 94), "A")),
            PinnedAppInfo("com.syn.browser", "Browser", iconBitmap = iconBitmap(AndroidColor.rgb(14, 165, 233), "B")),
            PinnedAppInfo("com.syn.camera", "Camera", iconBitmap = iconBitmap(AndroidColor.rgb(99, 102, 241), "C")),
            PinnedAppInfo("com.syn.clock", "Clock", iconBitmap = iconBitmap(AndroidColor.rgb(245, 158, 11), "K")),
            PinnedAppInfo("com.syn.gallery", "Gallery", iconBitmap = iconBitmap(AndroidColor.rgb(236, 72, 153), "G")),
            PinnedAppInfo("com.syn.maps", "Maps", iconBitmap = iconBitmap(AndroidColor.rgb(16, 185, 129), "M")),
            PinnedAppInfo("com.syn.music", "Music", iconBitmap = iconBitmap(AndroidColor.rgb(139, 92, 246), "U")),
            PinnedAppInfo("com.syn.notes", "Notes", iconBitmap = iconBitmap(AndroidColor.rgb(251, 146, 60), "N")),
        )
    }

    private val allSyntheticApps by lazy {
        syntheticApps + listOf(
            PinnedAppInfo("com.syn.calc", "Calculator", iconBitmap = iconBitmap(AndroidColor.rgb(59, 130, 246), "+")),
            PinnedAppInfo("com.syn.chat", "Chat", iconBitmap = iconBitmap(AndroidColor.rgb(20, 184, 166), "H")),
            PinnedAppInfo("com.syn.clean", "Cleaner", iconBitmap = iconBitmap(AndroidColor.rgb(168, 85, 247), "L")),
            PinnedAppInfo("com.syn.mail", "Mail", iconBitmap = iconBitmap(AndroidColor.rgb(239, 68, 68), "E")),
            PinnedAppInfo("com.syn.photos", "Photos", iconBitmap = iconBitmap(AndroidColor.rgb(14, 165, 233), "P")),
            PinnedAppInfo("com.syn.radio", "Radio", iconBitmap = iconBitmap(AndroidColor.rgb(234, 179, 8), "R")),
        )
    }

    private val syntheticRecent by lazy {
        listOf(syntheticApps[2], syntheticApps[1], syntheticApps[6], syntheticApps[7])
    }

    private val syntheticEntries by lazy {
        listOf(
            SidePanelEntry.App("com.syn.alpha"),
            SidePanelEntry.App("com.syn.browser"),
            SidePanelEntry.Folder("f_ai", "Tools A", listOf("com.syn.camera", "com.syn.clock")),
            SidePanelEntry.Folder("f_media", "Media", listOf("com.syn.gallery", "com.syn.music")),
            SidePanelEntry.Folder("f_nav", "Travel", listOf("com.syn.maps", "com.syn.notes")),
        )
    }

    private val syntheticQuickControls = CockpitQuickControlsState(
        bluetooth = BluetoothTileState(isEnabled = true, connectedCount = 1, hasPermission = true),
        ringer = RingerTileState(mode = CockpitRingerMode.SILENT),
        androidAuto = AndroidAutoTileState(installed = true, enabled = true, busy = false),
    )

    private val syntheticTorch = TorchUiState(available = true, isOn = true, brightnessLevel = 1, maxLevel = 1)

    @After
    fun tearDown() {
        RuntimeEnvironment.setFontScale(1f)
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
    }

    private fun pump(times: Int = 8) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }

    private fun show(variant: Variant, content: @Composable () -> Unit, verify: () -> Unit) {
        RuntimeEnvironment.setQualifiers(variant.qualifiers)
        RuntimeEnvironment.setFontScale(variant.fontScale)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent { DriveLiftTheme { content() } } }
            pump()
            verify()
        }
    }

    @Test
    fun allPillStatesRenderClearlyOnDarkAndWhite() {
        val states = listOf(
            Triple("At rest", false, PillVisualState(volumeFraction = 0.52f)),
            Triple("Upper touched", false, PillVisualState(volumeFraction = 0.52f, upperTouched = 1f)),
            Triple("Lower touched", false, PillVisualState(volumeFraction = 0.52f, lowerTouched = 1f)),
            Triple("Right edge", false, PillVisualState(volumeFraction = 0.52f, onRight = true)),
            Triple("Volume full", false, PillVisualState(volumeFraction = 1f)),
            Triple("Volume at 1", false, PillVisualState(volumeFraction = 0.08f)),
            Triple("Media muted", false, PillVisualState(volumeFraction = 0f, muted = 1f)),
            Triple("Silent + muted", false, PillVisualState(volumeFraction = 0f, muted = 1f, silent = 1f)),
            Triple("Vibrate", false, PillVisualState(volumeFraction = 0.52f, vibrate = true)),
            Triple("Small", false, PillVisualState(volumeFraction = 0.52f, size = PillSize.SMALL)),
            Triple("Large", false, PillVisualState(volumeFraction = 0.52f, size = PillSize.LARGE)),
            Triple("60% see-through", false, PillVisualState(volumeFraction = 0.52f, see = 0.4f)),
            Triple("Full-screen line", false, PillVisualState(volumeFraction = 0.52f, thin = 1f)),
            Triple("White page", true, PillVisualState(volumeFraction = 0.52f)),
            Triple("White, muted", true, PillVisualState(volumeFraction = 0f, muted = 1f)),
            Triple("White, thin line", true, PillVisualState(volumeFraction = 0.52f, thin = 1f)),
        )
        for (variant in Variant.entries) {
            val cols = 4
            val cellW = 240
            val cellH = 440
            val sheet = Bitmap.createBitmap(cols * cellW, ((states.size + cols - 1) / cols) * cellH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(sheet)
            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 20f
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
            }
            for ((idx, entry) in states.withIndex()) {
                val (label, onWhite, state) = entry
                val x = (idx % cols) * cellW
                val y = (idx / cols) * cellH
                val bg = Paint().apply {
                    color = if (onWhite) AndroidColor.WHITE else AndroidColor.rgb(8, 12, 24)
                }
                canvas.drawRect(RectF(x.toFloat(), y.toFloat(), (x + cellW).toFloat(), (y + cellH).toFloat()), bg)
                canvas.save()
                canvas.translate(x.toFloat(), y.toFloat() + 18f)
                drawPill(canvas, cellW.toFloat(), (cellH - 54).toFloat(), density = 1.95f, state = state, shader = null, useHardwareShader = false)
                canvas.restore()
                labelPaint.color = if (onWhite) AndroidColor.rgb(20, 24, 34) else AndroidColor.rgb(225, 232, 240)
                canvas.drawText(label, x + cellW / 2f, y + cellH - 14f, labelPaint)
            }
            assertTrue(sheet.width > 0 && sheet.height > 0)
            if (record) {
                val out = File("build/outputs/screenshots/side-pill-states-${variant.name.lowercase()}.png")
                out.parentFile?.mkdirs()
                out.outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    @Test
    fun sidePanelAppsPageOnLeftEdge() = capturePanel("side-panel-apps", onRight = false, onWhite = false, useFolders = true) {
        compose.onNodeWithTag("side-panel").getUnclippedBoundsInRoot()
        compose.onNodeWithText("8 apps, 3 folders").assertExists()
        compose.onNodeWithTag("side-panel-edit-btn").assertHeightIsAtLeast(Tokens.TouchTarget)
        compose.onNodeWithTag("side-panel-settings-btn").assertHeightIsAtLeast(Tokens.TouchTarget)
        compose.onNodeWithTag("side-panel-add").assertHeightIsAtLeast(Tokens.TouchTarget)
        compose.onNodeWithTag("side-panel-search-bar").assertHeightIsAtLeast(Tokens.TouchTarget)
    }

    @Test
    fun sidePanelAppsPageOnRightEdgeKeepsLeftToRightOrder() = capturePanel("side-panel-right-edge", onRight = true, onWhite = false, useFolders = true) {
        val alpha = compose.onNodeWithTag("side-panel-app-com.syn.alpha").getUnclippedBoundsInRoot()
        val browser = compose.onNodeWithTag("side-panel-app-com.syn.browser").getUnclippedBoundsInRoot()
        assertTrue("Alpha stays left of Browser on right edge", alpha.left < browser.left)
    }

    @Test
    fun sidePanelSearchHighlightsBestMatchAndTools() = capturePanel(
        name = "side-panel-search",
        onRight = false,
        onWhite = false,
        searchQuery = "c",
    ) {
        compose.onNodeWithTag("side-panel-search-input-row", useUnmergedTree = true).assertHeightIsAtLeast(Tokens.TouchTarget)
        compose.onNodeWithTag("side-panel-search-input").assertExists()
        compose.onNodeWithTag("side-panel-search-apps-heading", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("side-panel-search-tools-heading", useUnmergedTree = true).assertExists()
    }

    @Test
    fun sidePanelHoldMenuShowsSplitMoveAndAppInfo() = capturePanel(
        name = "side-panel-hold",
        onRight = false,
        onWhite = false,
        heldPkg = "com.syn.browser",
    ) {
        compose.onNodeWithTag("side-panel-hold-menu", useUnmergedTree = true).getUnclippedBoundsInRoot()
        compose.onNodeWithTag("side-panel-hold-split").assertHeightIsAtLeast(Tokens.TouchTarget)
        compose.onNodeWithTag("side-panel-hold-move-remove").assertHeightIsAtLeast(Tokens.TouchTarget)
        compose.onNodeWithTag("side-panel-hold-info").assertHeightIsAtLeast(Tokens.TouchTarget)
    }

    @Test
    fun sidePanelHoldMenuRightEdge() = capturePanel(
        name = "side-panel-hold-right",
        onRight = true,
        onWhite = false,
        heldPkg = "com.syn.browser",
    ) {
        compose.onNodeWithTag("side-panel-hold-menu", useUnmergedTree = true).assertExists()
    }

    @Test
    fun sidePanelOverBrightWhitePageWithoutBlur() = capturePanel(
        name = "side-panel-white-bg",
        onRight = false,
        onWhite = true,
        blursBehind = false,
        useFolders = true,
    ) {
        compose.onNodeWithTag("side-panel-search-bar").assertHeightIsAtLeast(Tokens.TouchTarget)
    }

    @Test
    fun sidePanelOpenFolderLeftEdge() = capturePanel(
        name = "side-panel-folder",
        onRight = false,
        onWhite = false,
        useFolders = true,
        openFolderId = "f_ai",
    ) {
        compose.onNodeWithTag("side-panel-folder-sheet", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("side-panel-folder-rename-btn").assertHeightIsAtLeast(Tokens.TouchTarget)
    }

    @Test
    fun sidePanelOpenFolderRightEdge() = capturePanel(
        name = "side-panel-folder-right",
        onRight = true,
        onWhite = false,
        useFolders = true,
        openFolderId = "f_ai",
    ) {
        compose.onNodeWithTag("side-panel-folder-sheet", useUnmergedTree = true).assertExists()
    }

    @Test
    fun sidePanelEditLeftEdge() = capturePanel(
        name = "side-panel-edit",
        onRight = false,
        onWhite = false,
        useFolders = true,
        editing = true,
    ) {
        compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("side-panel-tray-letters", useUnmergedTree = true).assertExists()
    }

    @Test
    fun sidePanelEditRightEdge() = capturePanel(
        name = "side-panel-edit-right",
        onRight = true,
        onWhite = false,
        useFolders = true,
        editing = true,
    ) {
        compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).assertExists()
    }

    @Test
    fun sidePanelToolsLeftEdge() = capturePanel(
        name = "side-panel-tools",
        onRight = false,
        onWhite = false,
        page = SidePanelPage.TOOLS,
        a11yRunning = true,
    ) {
        compose.onNodeWithTag("side-panel-switch-deck", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("side-panel-tool-screenshot").assertHeightIsAtLeast(Tokens.TouchTarget)
    }

    @Test
    fun sidePanelToolsRightEdge() = capturePanel(
        name = "side-panel-tools-right",
        onRight = true,
        onWhite = false,
        page = SidePanelPage.TOOLS,
        a11yRunning = true,
    ) {
        compose.onNodeWithTag("side-panel-switch-deck", useUnmergedTree = true).assertExists()
    }

    @Test
    fun sidePanelSettingsLeftEdge() = capturePanel(
        name = "side-panel-settings",
        onRight = false,
        onWhite = false,
        settingsPage = SidePanelSettingsPageMode.MAIN,
    ) {
        compose.onNodeWithTag("side-panel-settings-page", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("settings-more-row").assertHeightIsAtLeast(Tokens.TouchTarget)
    }

    @Test
    fun sidePanelSettingsRightEdge() = capturePanel(
        name = "side-panel-settings-right",
        onRight = true,
        onWhite = false,
        settingsPage = SidePanelSettingsPageMode.MAIN,
    ) {
        compose.onNodeWithTag("side-panel-settings-page", useUnmergedTree = true).assertExists()
    }

    @Test
    fun sidePanelMoreSettingsLeftEdge() = capturePanel(
        name = "side-panel-more-settings",
        onRight = false,
        onWhite = false,
        settingsPage = SidePanelSettingsPageMode.MORE,
    ) {
        compose.onNodeWithTag("side-panel-more-settings-page", useUnmergedTree = true).assertExists()
    }

    @Test
    fun sidePanelMoreSettingsRightEdge() = capturePanel(
        name = "side-panel-more-settings-right",
        onRight = true,
        onWhite = false,
        settingsPage = SidePanelSettingsPageMode.MORE,
    ) {
        compose.onNodeWithTag("side-panel-more-settings-page", useUnmergedTree = true).assertExists()
    }

    // ---- Non-recording behavior tests ----

    @Test
    fun sidePanelTracksPillHeightAtTopMiddleAndBottomOnBothEdges() {
        for (onRight in listOf(false, true)) {
            val tops = mutableListOf<Float>()
            for (startY in listOf(20f, 650f, 1320f)) {
                show(
                    Variant.STANDARD,
                    {
                        GlassBackdrop {
                            SidePanel(
                                apps = syntheticApps,
                                recentApps = syntheticRecent,
                                allApps = allSyntheticApps,
                                onRightEdge = onRight,
                                onLaunchApp = {},
                                onAddApp = {},
                                onRemoveApp = {},
                                onAppInfo = {},
                                onClose = {},
                                start = PanelStart(Rect(0f, startY, 80f, startY + 200f), 40f),
                            )
                        }
                    },
                ) {
                    val bounds = compose.onNodeWithTag("side-panel").getUnclippedBoundsInRoot()
                    tops.add(bounds.top.value)
                    if (onRight) assertTrue("Expected panel on right side", bounds.right.value > 280f)
                    else assertTrue("Expected panel on left side", bounds.left.value < 80f)
                }
            }
            assertTrue(
                "onRight=$onRight expected top < mid < bottom, got $tops",
                tops[0] < tops[1] && tops[1] < tops[2],
            )
        }
    }

    @Test
    fun holdMenuMoveOrRemoveExposesEveryTalkBackAction() {
        var movedLeft: Pair<Int, Int>? = null
        var movedRight: Pair<Int, Int>? = null
        var addedToFolder: Pair<String, String>? = null
        show(
            Variant.STANDARD,
            {
                GlassBackdrop {
                    SidePanel(
                        apps = syntheticApps,
                        recentApps = syntheticRecent,
                        allApps = allSyntheticApps,
                        entries = syntheticEntries,
                        onRightEdge = false,
                        onLaunchApp = {},
                        onAddApp = {},
                        onRemoveApp = {},
                        onAppInfo = {},
                        onClose = {},
                        onMoveEntryBy = { idx, delta ->
                            if (delta < 0) movedLeft = idx to delta else movedRight = idx to delta
                        },
                        onAddAppToFolder = { fid, pkg -> addedToFolder = fid to pkg },
                        start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                        initialHeldPackage = "com.syn.browser",
                        initialHoldSubmenu = true,
                    )
                }
            },
        ) {
            compose.onNodeWithTag("side-panel-hold-move-left", useUnmergedTree = true).performClick()
            pump(2)
            assertEquals(1 to -1, movedLeft)
        }

        show(
            Variant.STANDARD,
            {
                GlassBackdrop {
                    SidePanel(
                        apps = syntheticApps,
                        recentApps = syntheticRecent,
                        allApps = allSyntheticApps,
                        entries = syntheticEntries,
                        onRightEdge = false,
                        onLaunchApp = {},
                        onAddApp = {},
                        onRemoveApp = {},
                        onAppInfo = {},
                        onClose = {},
                        onMoveEntryBy = { idx, delta ->
                            if (delta > 0) movedRight = idx to delta
                        },
                        onAddAppToFolder = { fid, pkg -> addedToFolder = fid to pkg },
                        start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                        initialHeldPackage = "com.syn.alpha",
                        initialHoldSubmenu = true,
                    )
                }
            },
        ) {
            compose.onNodeWithTag("side-panel-hold-move-right", useUnmergedTree = true).performClick()
            pump(2)
            assertEquals(0 to 1, movedRight)
        }

        show(
            Variant.STANDARD,
            {
                GlassBackdrop {
                    SidePanel(
                        apps = syntheticApps,
                        recentApps = syntheticRecent,
                        allApps = allSyntheticApps,
                        entries = syntheticEntries,
                        onRightEdge = false,
                        onLaunchApp = {},
                        onAddApp = {},
                        onRemoveApp = {},
                        onAppInfo = {},
                        onClose = {},
                        onAddAppToFolder = { fid, pkg -> addedToFolder = fid to pkg },
                        start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                        initialHeldPackage = "com.syn.alpha",
                        initialHoldSubmenu = true,
                    )
                }
            },
        ) {
            compose.onNodeWithTag("side-panel-hold-add-folder", useUnmergedTree = true).performClick()
            pump(2)
            compose.onNodeWithTag("side-panel-pick-folder-f_ai", useUnmergedTree = true).performClick()
            pump(2)
            assertEquals("f_ai" to "com.syn.alpha", addedToFolder)
        }
    }

    @Test
    fun toolsWithoutServiceShowExplanationNotice() {
        var toolTapped = false
        show(
            Variant.STANDARD,
            {
                GlassBackdrop {
                    SidePanel(
                        apps = syntheticApps,
                        recentApps = syntheticRecent,
                        allApps = allSyntheticApps,
                        onRightEdge = false,
                        onLaunchApp = {},
                        onAddApp = {},
                        onRemoveApp = {},
                        onAppInfo = {},
                        onClose = {},
                        quickControls = syntheticQuickControls,
                        torchState = syntheticTorch,
                        accessibilityRunning = false,
                        onTapTool = { toolTapped = true },
                        initialPage = SidePanelPage.TOOLS,
                        start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                    )
                }
            },
        ) {
            compose.onNodeWithTag("side-panel-tool-screenshot").performClick()
            pump(2)
            compose.onNodeWithTag("side-panel-tool-notice", useUnmergedTree = true).assertExists()
            assertTrue("Greyed tool must not trigger action without service", !toolTapped)
        }
    }

    @Test
    fun backClosesHoldThenSearchAndEveryLayerBeforePanel() {
        var closed = 0
        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(Variant.STANDARD.fontScale)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            SidePanel(
                                apps = syntheticApps,
                                recentApps = syntheticRecent,
                                allApps = allSyntheticApps,
                                entries = syntheticEntries,
                                onRightEdge = false,
                                onLaunchApp = {},
                                onAddApp = {},
                                onRemoveApp = {},
                                onAppInfo = {},
                                onClose = { closed++ },
                                start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                                initialSearchQuery = "c",
                                initialHeldPackage = "com.syn.camera",
                                initialHoldSubmenu = true,
                            )
                        }
                    }
                }
            }
            pump()
            // Hold submenu -> hold menu -> search.
            compose.onNodeWithTag("side-panel-hold-move-left", useUnmergedTree = true).assertExists()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            pump()
            compose.onNodeWithTag("side-panel-hold-move-remove", useUnmergedTree = true).assertExists()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            pump()
            compose.onNodeWithTag("side-panel-hold-menu", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("side-panel-search-input").assertExists()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            pump()
            compose.onNodeWithTag("side-panel-search-input").assertDoesNotExist()
            assertTrue("Back closed panel prematurely", closed == 0)
        }

        // Folder rename -> folder.
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            SidePanel(
                                apps = syntheticApps,
                                recentApps = syntheticRecent,
                                allApps = allSyntheticApps,
                                entries = syntheticEntries,
                                onRightEdge = false,
                                onLaunchApp = {},
                                onAddApp = {},
                                onRemoveApp = {},
                                onAppInfo = {},
                                onClose = { closed++ },
                                start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                                initialOpenFolderId = "f_ai",
                                initialRenamingFolder = true,
                            )
                        }
                    }
                }
            }
            pump()
            compose.onNodeWithTag("side-panel-folder-rename-input", useUnmergedTree = true).assertExists()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            pump()
            compose.onNodeWithTag("side-panel-folder-rename-input", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("side-panel-folder-sheet", useUnmergedTree = true).assertExists()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            pump()
            compose.onNodeWithTag("side-panel-folder-sheet", useUnmergedTree = true).assertDoesNotExist()
            assertTrue("Back closed panel prematurely", closed == 0)
        }

        // More settings -> Settings -> main.
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            SidePanel(
                                apps = syntheticApps,
                                recentApps = syntheticRecent,
                                allApps = allSyntheticApps,
                                entries = syntheticEntries,
                                onRightEdge = false,
                                onLaunchApp = {},
                                onAddApp = {},
                                onRemoveApp = {},
                                onAppInfo = {},
                                onClose = { closed++ },
                                start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                                initialSettingsPage = SidePanelSettingsPageMode.MORE,
                            )
                        }
                    }
                }
            }
            pump()
            compose.onNodeWithTag("side-panel-more-settings-page", useUnmergedTree = true).assertExists()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            pump()
            compose.onNodeWithTag("side-panel-settings-page", useUnmergedTree = true).assertExists()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            pump()
            compose.onNodeWithTag("side-panel-settings-page", useUnmergedTree = true).assertDoesNotExist()
            assertTrue("Back closed panel prematurely", closed == 0)
        }

        // Edit -> main.
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            SidePanel(
                                apps = syntheticApps,
                                recentApps = syntheticRecent,
                                allApps = allSyntheticApps,
                                entries = syntheticEntries,
                                onRightEdge = false,
                                onLaunchApp = {},
                                onAddApp = {},
                                onRemoveApp = {},
                                onAppInfo = {},
                                onClose = { closed++ },
                                start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                                initialEditing = true,
                            )
                        }
                    }
                }
            }
            pump()
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).assertExists()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            pump()
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).assertDoesNotExist()
            assertTrue("Back closed panel prematurely", closed == 0)
        }
    }

    @Test
    fun singleAppUsesSingularSubtitle() {
        show(
            Variant.STANDARD,
            {
                GlassBackdrop {
                    SidePanel(
                        apps = listOf(syntheticApps.first()),
                        recentApps = emptyList(),
                        allApps = syntheticApps,
                        onRightEdge = false,
                        onLaunchApp = {},
                        onAddApp = {},
                        onRemoveApp = {},
                        onAppInfo = {},
                        onClose = {},
                        start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                    )
                }
            },
        ) {
            compose.onNodeWithText("1 app").assertExists()
            compose.onNodeWithText("1 apps").assertDoesNotExist()
        }
    }

    @Test
    fun addDoesNotRequestKeyboardWhileSearchDoes() {
        class FakeKeyboard : SoftwareKeyboardController {
            var showCount = 0
            override fun show() { showCount++ }
            override fun hide() {}
        }

        val addKeyboard = FakeKeyboard()
        show(
            Variant.STANDARD,
            {
                CompositionLocalProvider(LocalSoftwareKeyboardController provides addKeyboard) {
                    GlassBackdrop {
                        SidePanel(
                            apps = syntheticApps,
                            recentApps = syntheticRecent,
                            allApps = allSyntheticApps,
                            onRightEdge = false,
                            onLaunchApp = {},
                            onAddApp = {},
                            onRemoveApp = {},
                            onAppInfo = {},
                            onClose = {},
                            start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                            initialAdding = true,
                        )
                    }
                }
            },
        ) {
            compose.onNodeWithText("Add apps").assertExists()
            assertTrue("Add picker must not request keyboard on open, got ${addKeyboard.showCount}", addKeyboard.showCount == 0)
        }

        val searchKeyboard = FakeKeyboard()
        show(
            Variant.STANDARD,
            {
                CompositionLocalProvider(LocalSoftwareKeyboardController provides searchKeyboard) {
                    GlassBackdrop {
                        SidePanel(
                            apps = syntheticApps,
                            recentApps = syntheticRecent,
                            allApps = allSyntheticApps,
                            onRightEdge = false,
                            onLaunchApp = {},
                            onAddApp = {},
                            onRemoveApp = {},
                            onAppInfo = {},
                            onClose = {},
                            start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                            initialSearchQuery = "c",
                        )
                    }
                }
            },
        ) {
            compose.onNodeWithTag("side-panel-search-input").assertExists()
            assertTrue("Search must request keyboard on open, got ${searchKeyboard.showCount}", searchKeyboard.showCount > 0)
        }
    }

    @Test
    fun backCancelsEditDragWithoutPersistingChanges() {
        var reordered = false
        var folderChanged = false
        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(Variant.STANDARD.fontScale)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        GlassBackdrop {
                            SidePanel(
                                apps = syntheticApps,
                                recentApps = syntheticRecent,
                                allApps = allSyntheticApps,
                                entries = syntheticEntries,
                                onRightEdge = false,
                                onLaunchApp = {},
                                onAddApp = {},
                                onRemoveApp = {},
                                onAppInfo = {},
                                onClose = {},
                                onReorder = { _, _ -> reordered = true },
                                onCreateOrAddFolder = { _, _ -> folderChanged = true },
                                start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                                initialEditing = true,
                                initialActiveDrag = EditDragState(
                                    sourceIndex = 0,
                                    pointerInRoot = Offset.Zero,
                                    hoverIndex = 1,
                                    hoverCreatesFolder = true,
                                ),
                            )
                        }
                    }
                }
            }
            pump()
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).assertExists()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            pump()
            // First Back cancels the drag while staying in Edit mode.
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).assertExists()
            assertTrue("Cancelled drag must not reorder entries", !reordered)
            assertTrue("Cancelled drag must not create or modify folders", !folderChanged)
        }
    }

    @Test
    fun holdMenuTakeOutOfFolderCallsCallback() {
        var takenOut: Pair<String, String>? = null
        show(
            Variant.STANDARD,
            {
                GlassBackdrop {
                    SidePanel(
                        apps = syntheticApps,
                        recentApps = syntheticRecent,
                        allApps = allSyntheticApps,
                        entries = syntheticEntries,
                        onRightEdge = false,
                        onLaunchApp = {},
                        onAddApp = {},
                        onRemoveApp = {},
                        onAppInfo = {},
                        onClose = {},
                        onTakeOutOfFolder = { folderId, pkg -> takenOut = folderId to pkg },
                        start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                        initialOpenFolderId = "f_ai",
                        initialHeldPackage = "com.syn.camera",
                        initialHeldSource = HeldSource.FOLDER,
                        initialHeldFolderId = "f_ai",
                        initialHoldSubmenu = true,
                    )
                }
            },
        ) {
            compose.onNodeWithTag("side-panel-hold-take-out", useUnmergedTree = true).performClick()
            pump(2)
            assertEquals("f_ai" to "com.syn.camera", takenOut)
        }
    }

    private fun capturePanel(
        name: String,
        onRight: Boolean,
        onWhite: Boolean,
        blursBehind: Boolean = true,
        useFolders: Boolean = false,
        searchQuery: String = "",
        heldPkg: String? = null,
        openFolderId: String? = null,
        editing: Boolean = false,
        page: SidePanelPage = SidePanelPage.APPS,
        a11yRunning: Boolean = false,
        settingsPage: SidePanelSettingsPageMode = SidePanelSettingsPageMode.NONE,
        verify: () -> Unit,
    ) {
        for (variant in Variant.entries) {
            show(
                variant,
                {
                    val bg: @Composable (@Composable () -> Unit) -> Unit = { inner ->
                        if (onWhite) Box(Modifier.fillMaxSize().background(Color.White)) { inner() }
                        else GlassBackdrop { inner() }
                    }
                    bg {
                        SidePanel(
                            apps = syntheticApps,
                            recentApps = syntheticRecent,
                            allApps = allSyntheticApps,
                            entries = if (useFolders) syntheticEntries else syntheticApps.map { SidePanelEntry.App(it.packageName) },
                            onRightEdge = onRight,
                            onLaunchApp = {},
                            onAddApp = {},
                            onRemoveApp = {},
                            onAppInfo = {},
                            onClose = {},
                            quickControls = syntheticQuickControls,
                            torchState = syntheticTorch,
                            accessibilityRunning = a11yRunning,
                            settingsState = SidePanelSettingsState(onRight = onRight, seeThroughPercent = 15),
                            start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                            blursBehind = blursBehind,
                            initialPage = page,
                            initialSearchQuery = searchQuery,
                            initialHeldPackage = heldPkg,
                            initialOpenFolderId = openFolderId,
                            initialEditing = editing,
                            initialSettingsPage = settingsPage,
                        )
                    }
                },
            ) {
                verify()
                if (record) compose.onRoot().captureRoboImage("build/outputs/screenshots/$name-${variant.name.lowercase()}.png")
            }
        }
    }
}
