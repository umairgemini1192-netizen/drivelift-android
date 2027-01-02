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
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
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
 * strip, the one page with the 4 shared Cockpit LivingSwitches + 12 tools, Settings with live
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
            Triple("Line, muted", false, PillVisualState(volumeFraction = 0f, muted = 1f, thin = 1f)),
            Triple("Line, silent", false, PillVisualState(volumeFraction = 0f, muted = 1f, silent = 1f, thin = 1f)),
            Triple("Line, right edge", false, PillVisualState(volumeFraction = 0.9f, onRight = true, thin = 1f)),
            Triple("White, line muted", true, PillVisualState(volumeFraction = 0f, muted = 1f, thin = 1f)),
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
                canvas.clipRect(x, y, x + cellW, y + cellH)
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
    fun sidePanelAppsPageOnLeftEdge() = capturePanel("side-panel-apps", onRight = false, onWhite = false, useFolders = true, atApps = true, a11yRunning = true) {
        compose.onNodeWithTag("side-panel").getUnclippedBoundsInRoot()
        compose.onNodeWithText("8 apps, 3 folders").assertExists()
        compose.onNodeWithTag("side-panel-edit-btn").assertHeightIsAtLeast(Tokens.TouchTarget)
        compose.onNodeWithTag("side-panel-settings-btn").assertHeightIsAtLeast(Tokens.TouchTarget)
        scrollPageTo("side-panel-add")
        compose.onNodeWithTag("side-panel-add").assertHeightIsAtLeast(Tokens.TouchTarget)
        compose.onNodeWithTag("side-panel-search-bar").assertHeightIsAtLeast(Tokens.TouchTarget)
    }

    @Test
    fun sidePanelAppsPageOnRightEdgeKeepsLeftToRightOrder() = capturePanel("side-panel-right-edge", onRight = true, onWhite = false, useFolders = true, atApps = true) {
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
        a11yRunning = true,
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
        useFolders = true,
        atApps = true,
    ) {
        compose.onNodeWithTag("side-panel-app-com.syn.alpha", useUnmergedTree = true).performTouchInput { longClick() }
        pump(4)
        val panelBounds = compose.onNodeWithTag("side-panel").getUnclippedBoundsInRoot()
        val menuBounds = compose.onNodeWithTag("side-panel-hold-menu", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("Hold menu must stay inside panel: menu=$menuBounds panel=$panelBounds", menuBounds.left >= panelBounds.left && menuBounds.right <= panelBounds.right && menuBounds.top >= panelBounds.top && menuBounds.bottom <= panelBounds.bottom)
        compose.onNodeWithTag("side-panel-hold-split").assertHeightIsAtLeast(Tokens.TouchTarget)
        compose.onNodeWithTag("side-panel-hold-move-remove").assertHeightIsAtLeast(Tokens.TouchTarget)
        compose.onNodeWithTag("side-panel-hold-info").assertHeightIsAtLeast(Tokens.TouchTarget)
    }

    @Test
    fun sidePanelHoldMenuRightEdge() = capturePanel(
        name = "side-panel-hold-right",
        onRight = true,
        onWhite = false,
        useFolders = true,
        atApps = true,
    ) {
        compose.onNodeWithTag("side-panel-app-com.syn.browser", useUnmergedTree = true).performTouchInput { longClick() }
        pump(4)
        compose.onNodeWithTag("side-panel-hold-menu", useUnmergedTree = true).assertExists()
    }

    @Test
    fun sidePanelHoldMenuSecondPage() = capturePanel(
        name = "side-panel-hold-move",
        onRight = false,
        onWhite = false,
        useFolders = true,
        atApps = true,
    ) {
        compose.onNodeWithTag("side-panel-app-com.syn.browser", useUnmergedTree = true).performTouchInput { longClick() }
        pump(4)
        compose.onNodeWithTag("side-panel-hold-move-remove", useUnmergedTree = true).performClick()
        pump(4)
        val panelBounds = compose.onNodeWithTag("side-panel").getUnclippedBoundsInRoot()
        val menuBounds = compose.onNodeWithTag("side-panel-hold-menu", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("Page 2 menu must stay inside panel: menu=$menuBounds panel=$panelBounds", menuBounds.left >= panelBounds.left && menuBounds.right <= panelBounds.right && menuBounds.top >= panelBounds.top && menuBounds.bottom <= panelBounds.bottom)
        compose.onNodeWithTag("side-panel-hold-move-left", useUnmergedTree = true).assertExists()
    }

    @Test
    fun sidePanelEditDragVioletFolderTarget() {
        for (variant in Variant.entries) {
            show(
                variant,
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
                            start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                            initialEditing = true,
                        )
                    }
                },
            ) {
                val srcCenter = editRootCenterOf("side-panel-edit-app-com.syn.alpha")
                val dstCenter = editRootEdgeOf("side-panel-edit-app-com.syn.browser", 0.34f)
                compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput {
                    down(srcCenter)
                    advanceEventTime(600L)
                    moveTo(dstCenter, delayMillis = 80L)
                }
                pump(8)
                compose.mainClock.advanceTimeBy(400L)
                pump(4)
                compose.onNodeWithTag("side-panel-edit-folder-target", useUnmergedTree = true).assertExists()
                if (record) compose.onRoot().captureRoboImage("build/outputs/screenshots/side-panel-edit-drag-folder-${variant.name.lowercase()}.png")
                compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput { cancel() }
            }
        }
    }

    @Test
    fun sidePanelEditTrayFilter() = capturePanel(
        name = "side-panel-edit-tray-filter",
        onRight = false,
        onWhite = false,
        useFolders = true,
        editing = true,
    ) {
        compose.onNodeWithTag("side-panel-tray-search-toggle", useUnmergedTree = true).performClick()
        pump(3)
        compose.onNodeWithTag("side-panel-tray-search", useUnmergedTree = true).performTextInput("c")
        pump(4)
        compose.onNodeWithTag("side-panel-tray-grid", useUnmergedTree = true).assertHeightIsAtLeast(70.dp)
        compose.onNodeWithTag("side-panel-tray-app-com.syn.calc", useUnmergedTree = true).assertExists()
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
        atApps = true,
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
        atApps = true,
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
        useFolders = true,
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
        useFolders = true,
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
        compose.onNodeWithTag("settings-preview-line", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("settings-more-row").assertHeightIsAtLeast(Tokens.TouchTarget)
        if (RuntimeEnvironment.getApplication().resources.configuration.fontScale < 1.3f) {
            val panel = compose.onNodeWithTag("side-panel").getUnclippedBoundsInRoot()
            val more = compose.onNodeWithTag("settings-more-row").getUnclippedBoundsInRoot()
            assertTrue("More settings must fit without scrolling at normal text: more=$more panel=$panel", more.bottom <= panel.bottom)
        }
    }

    @Test
    fun sidePanelSettingsRightEdge() = capturePanel(
        name = "side-panel-settings-right",
        onRight = true,
        onWhite = false,
        settingsPage = SidePanelSettingsPageMode.MAIN,
    ) {
        compose.onNodeWithTag("settings-preview-pill", useUnmergedTree = true).assertExists()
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

    /** One slow finger on the page: up for a minus, down for a plus. It rests before it lifts, so nothing is flung. */
    private fun dragPage(byDp: Float) {
        val px = byDp * RuntimeEnvironment.getApplication().resources.displayMetrics.density
        compose.onNodeWithTag("side-panel-page", useUnmergedTree = true).performTouchInput {
            down(Offset(width / 2f, height * if (byDp < 0f) 0.8f else 0.2f))
            repeat(6) { moveBy(Offset(0f, px / 6f), delayMillis = 16L) }
            moveBy(Offset.Zero, delayMillis = 120L)
            up()
        }
        pump(3)
    }

    private fun wholeOnPage(tag: String): Boolean {
        if (compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) return false
        val page = compose.onNodeWithTag("side-panel-page", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val node = compose.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        return node.top >= page.top - 1.dp && node.bottom <= page.bottom + 1.dp
    }

    /** Scrolls down the page with a real finger until all of [tag] is in sight. */
    private fun scrollPageTo(tag: String) {
        repeat(80) {
            if (wholeOnPage(tag)) return
            dragPage(-80f)
        }
        assertTrue("$tag never came into sight", wholeOnPage(tag))
    }

    private val fortyApps by lazy { (0 until 40).map { PinnedAppInfo("com.syn.bulk$it", "App %02d".format(it)) } }

    @Test
    fun theFirstRowOfAppsShowsUnderEveryToolWithoutScrolling() {
        withStoreBackedPanel(syntheticApps.map { SidePanelEntry.App(it.packageName) }, editing = false) { _, _ ->
            for (tool in SidePanelTool.entries) {
                assertTrue("${tool.id} is not in sight on opening", wholeOnPage("side-panel-tool-${tool.id}"))
            }
            assertTrue("The first row of apps is not in sight on opening", wholeOnPage("side-panel-app-com.syn.alpha"))
            val lastTool = compose.onNodeWithTag("side-panel-tool-all_settings", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val heading = compose.onNodeWithTag("side-panel-apps-heading", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val app = compose.onNodeWithTag("side-panel-app-com.syn.alpha", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue("Tools, heading, apps: $lastTool $heading $app", lastTool.bottom <= heading.top && heading.bottom <= app.top)
        }
    }

    @Test
    fun oneFingerScrollsToTheLastAppWhichOpensAndHolds() {
        for (variant in Variant.entries) {
            val opened = mutableListOf<String>()
            show(
                variant,
                {
                    GlassBackdrop {
                        SidePanel(
                            apps = fortyApps,
                            recentApps = syntheticRecent,
                            allApps = fortyApps,
                            entries = fortyApps.map { SidePanelEntry.App(it.packageName) } +
                                SidePanelEntry.Folder("f_last", "Last", listOf("com.syn.bulk0", "com.syn.bulk1")),
                            onRightEdge = true,
                            onLaunchApp = { opened += it },
                            onAddApp = {},
                            onRemoveApp = {},
                            onAppInfo = {},
                            onClose = {},
                            start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                        )
                    }
                },
            ) {
                scrollPageTo("side-panel-app-com.syn.bulk39")
                assertTrue("$variant: scrolling must open nothing, got $opened", opened.isEmpty())
                compose.onNodeWithTag("side-panel-app-com.syn.bulk39", useUnmergedTree = true).performTouchInput { click() }
                pump(2)
                assertEquals(listOf("com.syn.bulk39"), opened)

                compose.onNodeWithTag("side-panel-app-com.syn.bulk39", useUnmergedTree = true).performTouchInput { longClick() }
                pump(4)
                val panel = compose.onNodeWithTag("side-panel").getUnclippedBoundsInRoot()
                val menu = compose.onNodeWithTag("side-panel-hold-menu", useUnmergedTree = true).getUnclippedBoundsInRoot()
                assertTrue("$variant: menu $menu in $panel", menu.top >= panel.top && menu.bottom <= panel.bottom && menu.left >= panel.left && menu.right <= panel.right)
                compose.onNodeWithTag("side-panel-hold-split", useUnmergedTree = true).performClick()
                pump(4)

                scrollPageTo("side-panel-folder-f_last")
                compose.onNodeWithTag("side-panel-folder-f_last", useUnmergedTree = true).performTouchInput { click() }
                pump(14)
                compose.onNodeWithTag("side-panel-folder-sheet", useUnmergedTree = true).assertExists()
            }
        }
    }

    @Test
    fun thePageComesBackToTheSamePlaceAfterSearch() {
        withStoreBackedPanel(fortyApps.map { SidePanelEntry.App(it.packageName) }, allApps = fortyApps, editing = false) { _, scenario ->
            scrollPageTo("side-panel-app-com.syn.bulk30")
            val before = compose.onNodeWithTag("side-panel-app-com.syn.bulk30", useUnmergedTree = true).getUnclippedBoundsInRoot()
            compose.onNodeWithTag("side-panel-search-bar").performClick()
            pump(10)
            compose.onNodeWithTag("side-panel-search-input").assertExists()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            pump(14)
            val after = compose.onNodeWithTag("side-panel-app-com.syn.bulk30", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertEquals(before.top.value, after.top.value, 1f)
        }
    }

    @Test
    fun aToolThatNeedsTheServiceBringsItsExplanationIntoSight() {
        for (query in listOf("", "quick")) {
            show(
                Variant.LARGE_FONT,
                {
                    GlassBackdrop {
                        SidePanel(
                            apps = fortyApps,
                            recentApps = emptyList(),
                            allApps = fortyApps,
                            onRightEdge = false,
                            onLaunchApp = {},
                            onAddApp = {},
                            onRemoveApp = {},
                            onAppInfo = {},
                            onClose = {},
                            quickControls = syntheticQuickControls,
                            torchState = syntheticTorch,
                            accessibilityRunning = false,
                            initialSearchQuery = query,
                            start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                        )
                    }
                },
            ) {
                if (query.isEmpty()) {
                    scrollPageTo("side-panel-app-com.syn.bulk0")
                    var drags = 0
                    while (!wholeOnPage("side-panel-tool-quick_settings") && drags++ < 40) dragPage(80f)
                }
                compose.onNodeWithTag("side-panel-tool-quick_settings", useUnmergedTree = true).performTouchInput { click() }
                pump(30)
                assertTrue("query='$query': the explanation is out of sight", wholeOnPage("side-panel-tool-notice"))
            }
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

    private fun editRootCenterOf(tag: String, editTag: String = "side-panel-edit-page"): Offset {
        val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
        val root = compose.onNodeWithTag(editTag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val node = compose.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        return Offset(
            (((node.left + node.right).value / 2f) - root.left.value) * density,
            (((node.top + node.bottom).value / 2f) - root.top.value) * density,
        )
    }

    private fun editRootEdgeOf(tag: String, rightFraction: Float): Offset {
        val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
        val root = compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val node = compose.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val w = (node.right - node.left).value
        return Offset(
            ((node.left.value + w * rightFraction) - root.left.value) * density,
            (((node.top + node.bottom).value / 2f) - root.top.value) * density,
        )
    }

    private fun withStoreBackedPanel(
        initial: List<SidePanelEntry>,
        allApps: List<PinnedAppInfo> = allSyntheticApps,
        editing: Boolean = true,
        onRight: Boolean = false,
        verify: (SidePanelStore, ActivityScenario<ComponentActivity>) -> Unit,
    ) {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = SidePanelStore(ctx)
        store.setEntries(initial)
        val byPkg = allApps.associateBy { it.packageName }
        RuntimeEnvironment.setQualifiers(Variant.STANDARD.qualifiers)
        RuntimeEnvironment.setFontScale(Variant.STANDARD.fontScale)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val entriesState = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(store.entries()) }
                    val entries = entriesState.value
                    val shown = entries.flatMap {
                        when (it) {
                            is SidePanelEntry.App -> listOfNotNull(byPkg[it.packageName])
                            is SidePanelEntry.Folder -> it.packages.mapNotNull { pkg -> byPkg[pkg] }
                        }
                    }
                    DriveLiftTheme {
                        GlassBackdrop {
                            SidePanel(
                                apps = shown,
                                recentApps = emptyList(),
                                allApps = allApps,
                                entries = entries,
                                onRightEdge = onRight,
                                onLaunchApp = {},
                                onAddApp = { pkg -> store.addApp(pkg); entriesState.value = store.entries() },
                                onRemoveApp = { pkg -> store.removeApp(pkg); entriesState.value = store.entries() },
                                onAppInfo = {},
                                onClose = {},
                                onReorder = { f, t -> store.reorder(f, t); entriesState.value = store.entries() },
                                onMoveEntryBy = { i, d -> store.moveEntryBy(i, d); entriesState.value = store.entries() },
                                onCreateOrAddFolder = { s, t -> store.createFolderOrAdd(s, t); entriesState.value = store.entries() },
                                onInsertTrayAppAt = { p, i -> store.insertAppAt(p, i); entriesState.value = store.entries() },
                                onCreateOrAddFolderFromTray = { p, t -> store.createOrAddFolderWithPackage(p, t); entriesState.value = store.entries() },
                                onAddAppToFolder = { id, p -> store.addAppToFolder(id, p); entriesState.value = store.entries() },
                                onTakeOutOfFolder = { id, p -> store.takeOutOfFolder(id, p); entriesState.value = store.entries() },
                                onRenameFolder = { id, n -> store.renameFolder(id, n); entriesState.value = store.entries() },
                                onRemoveFolder = { id -> store.removeFolder(id); entriesState.value = store.entries() },
                                start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                                initialEditing = editing,
                            )
                        }
                    }
                }
            }
            pump()
            verify(store, scenario)
        }
    }

    @Test
    fun realDragReordersAndMovesOthersBeforeFingerLifts() {
        val initial = syntheticApps.take(4).map { SidePanelEntry.App(it.packageName) }
        withStoreBackedPanel(initial) { store, _ ->
            val src = editRootCenterOf("side-panel-edit-app-com.syn.alpha")
            val dstOuter = editRootEdgeOf("side-panel-edit-app-com.syn.camera", 0.90f)
            val browserBefore = compose.onNodeWithTag("side-panel-edit-app-com.syn.browser", useUnmergedTree = true).getUnclippedBoundsInRoot()

            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput {
                down(src)
                advanceEventTime(600L)
                moveTo(editRootEdgeOf("side-panel-edit-app-com.syn.browser", 0.12f), delayMillis = 50L)
                moveTo(dstOuter, delayMillis = 80L)
            }
            pump(10)
            val browserWhileHeld = compose.onNodeWithTag("side-panel-edit-app-com.syn.browser", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue(
                "Other apps must move before finger lifts: before=$browserBefore held=$browserWhileHeld",
                browserWhileHeld.left < browserBefore.left,
            )

            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput { up() }
            pump(6)
            val saved = store.entries().map { (it as SidePanelEntry.App).packageName }
            assertEquals(listOf("com.syn.browser", "com.syn.camera", "com.syn.alpha", "com.syn.clock"), saved)
        }
    }

    @Test
    fun realDragRestsForFolderAndDropsIntoExistingFolder() {
        val initial = syntheticApps.take(4).map { SidePanelEntry.App(it.packageName) }
        withStoreBackedPanel(initial) { store, _ ->
            // 1. Rest Alpha on Browser center for >= 300 ms -> violet folder target -> drop creates folder.
            val alphaPos = editRootCenterOf("side-panel-edit-app-com.syn.alpha")
            val browserPos = editRootCenterOf("side-panel-edit-app-com.syn.browser")
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput {
                down(alphaPos)
                advanceEventTime(600L)
                moveTo(browserPos, delayMillis = 60L)
            }
            pump(4)
            compose.mainClock.advanceTimeBy(380L)
            pump(4)
            compose.onNodeWithTag("side-panel-edit-folder-target", useUnmergedTree = true).assertExists()
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput { up() }
            pump(6)
            val created = store.entries().firstOrNull { it is SidePanelEntry.Folder } as? SidePanelEntry.Folder
            assertTrue("Dropping after 300 ms dwell must create a folder, got ${store.entries()}", created != null)
            assertEquals(setOf("com.syn.browser", "com.syn.alpha"), created!!.packages.toSet())

            // 2. Drag Camera onto that existing folder -> wait >= 300 ms -> drop adds Camera to folder.
            val camPos = editRootCenterOf("side-panel-edit-app-com.syn.camera")
            val folderPos = editRootCenterOf("side-panel-folder-${created.id}")
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput {
                down(camPos)
                advanceEventTime(600L)
                moveTo(folderPos, delayMillis = 60L)
            }
            pump(4)
            compose.mainClock.advanceTimeBy(380L)
            pump(4)
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput { up() }
            pump(6)
            val updated = store.entries().first { it is SidePanelEntry.Folder } as SidePanelEntry.Folder
            assertEquals(setOf("com.syn.browser", "com.syn.alpha", "com.syn.camera"), updated.packages.toSet())

            // 3. Drag folder onto Clock center and wait 400 ms -> folder must NEVER nest into another folder.
            val folderPos2 = editRootCenterOf("side-panel-folder-${updated.id}")
            val clockPos = editRootCenterOf("side-panel-edit-app-com.syn.clock")
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput {
                down(folderPos2)
                advanceEventTime(600L)
                moveTo(clockPos, delayMillis = 60L)
            }
            pump(4)
            compose.mainClock.advanceTimeBy(420L)
            pump(4)
            compose.onNodeWithTag("side-panel-edit-folder-target", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput { up() }
            pump(6)
            assertEquals(1, store.folderCount())
        }
    }

    @Test
    fun realDragFromTrayToGridPlaceAndIntoFolder() {
        val initial = syntheticApps.take(3).map { SidePanelEntry.App(it.packageName) }
        withStoreBackedPanel(initial) { store, _ ->
            // Drag Calculator from tray into slot 1 outer edge -> inserted cleanly.
            val trayCalc = editRootCenterOf("side-panel-tray-app-com.syn.calc")
            val targetOuter = editRootEdgeOf("side-panel-edit-app-com.syn.browser", 0.10f)
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput {
                down(trayCalc)
                advanceEventTime(600L)
                moveTo(targetOuter, delayMillis = 90L)
                up()
            }
            pump(6)
            assertTrue("Calculator must be inserted from tray", "com.syn.calc" in store.appPackages())

            // Drag Chat from tray onto Alpha center for 350 ms -> creates folder with Alpha + Chat.
            val trayChat = editRootCenterOf("side-panel-tray-app-com.syn.chat")
            val alphaCenter = editRootCenterOf("side-panel-edit-app-com.syn.alpha")
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput {
                down(trayChat)
                advanceEventTime(600L)
                moveTo(alphaCenter, delayMillis = 90L)
            }
            pump(4)
            compose.mainClock.advanceTimeBy(380L)
            pump(4)
            compose.onNodeWithTag("side-panel-edit-folder-target", useUnmergedTree = true).assertExists()
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput { up() }
            pump(6)
            val folder = store.entries().firstOrNull { it is SidePanelEntry.Folder } as? SidePanelEntry.Folder
            assertTrue("Tray drop onto app center must create folder", folder != null && "com.syn.chat" in folder.packages)
        }
    }

    @Test
    fun realDragCancelledByBackSavesNothingAndSameFingerDoesNotRestart() {
        val initial = syntheticApps.take(4).map { SidePanelEntry.App(it.packageName) }
        withStoreBackedPanel(initial) { store, scenario ->
            val before = store.entries()
            val src = editRootCenterOf("side-panel-edit-app-com.syn.alpha")
            val dst = editRootEdgeOf("side-panel-edit-app-com.syn.camera", 0.90f)
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput {
                down(src)
                advanceEventTime(600L)
                moveTo(dst, delayMillis = 80L)
            }
            pump(4)
            compose.onNodeWithTag("side-panel-floating-drag-icon", useUnmergedTree = true).assertExists()

            // Press Back while the finger is STILL DOWN.
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            pump(4)
            assertEquals("Cancelled drag must save nothing", before, store.entries())

            // Same finger continues moving & resting >= 600 ms before lifting -> must NOT start a new drag!
            val clockPos = editRootCenterOf("side-panel-edit-app-com.syn.clock")
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput {
                moveTo(clockPos, delayMillis = 80L)
                advanceEventTime(700L)
                up()
            }
            pump(6)
            compose.onNodeWithTag("side-panel-floating-drag-icon", useUnmergedTree = true).assertDoesNotExist()
            assertEquals("Same finger after Back must not reorder or save anything", before, store.entries())
        }
    }

    @Test
    fun aSlowFingerCrossesTheEdgeOfACellAndStillMakesAFolder() {
        val initial = syntheticApps.take(4).map { SidePanelEntry.App(it.packageName) }
        withStoreBackedPanel(initial) { store, _ ->
            val from = editRootCenterOf("side-panel-edit-app-com.syn.alpha")
            val to = editRootCenterOf("side-panel-edit-app-com.syn.browser")
            val page = compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true)
            page.performTouchInput {
                down(from)
                advanceEventTime(600L)
            }
            pump(8)
            // About 190 dp a second: the finger is seen several times in the outer part of Browser's cell.
            val steps = 24
            for (i in 1..steps) {
                page.performTouchInput { moveTo(from + (to - from) * (i / steps.toFloat()), delayMillis = 16L) }
                compose.mainClock.advanceTimeBy(16L)
            }
            compose.mainClock.advanceTimeBy(380L)
            pump(3)
            compose.onNodeWithTag("side-panel-edit-folder-target", useUnmergedTree = true).assertExists()
            page.performTouchInput { up() }
            pump(6)
            val folder = store.entries().filterIsInstance<SidePanelEntry.Folder>().single()
            assertEquals(setOf("com.syn.browser", "com.syn.alpha"), folder.packages.toSet())
        }
    }

    @Test
    fun aTapOnTheIconKeepsTheAppAndATapOnTheMinusTakesItOut() {
        val initial = syntheticApps.take(4).map { SidePanelEntry.App(it.packageName) }
        withStoreBackedPanel(initial) { store, _ ->
            val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
            val page = compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true)
            val minus = editRootCenterOf("side-panel-minus-com.syn.alpha")
            // The icon's middle lies 15 dp left of the minus and 12 dp under it.
            val iconMiddle = minus + Offset(-15f * density, 12f * density)
            page.performTouchInput {
                down(iconMiddle)
                advanceEventTime(60L)
                up()
            }
            pump(4)
            assertEquals("A tap on the icon must not remove it", initial, store.entries())

            page.performTouchInput {
                down(minus)
                advanceEventTime(60L)
                up()
            }
            pump(4)
            assertEquals(initial.drop(1), store.entries())
        }
    }

    @Test
    fun aDragTheSystemTakesAwaySavesNothing() {
        val initial = syntheticApps.take(4).map { SidePanelEntry.App(it.packageName) }
        withStoreBackedPanel(initial) { store, _ ->
            val src = editRootCenterOf("side-panel-edit-app-com.syn.alpha")
            val dst = editRootEdgeOf("side-panel-edit-app-com.syn.camera", 0.90f)
            val page = compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true)
            page.performTouchInput {
                down(src)
                advanceEventTime(600L)
                moveTo(dst, delayMillis = 80L)
            }
            pump(8)
            page.performTouchInput { cancel() }
            pump(8)
            compose.onNodeWithTag("side-panel-floating-drag-icon", useUnmergedTree = true).assertDoesNotExist()
            assertEquals(initial, store.entries())
        }
    }

    @Test
    fun aMovingFingerDoesNotBringBackADragThatBackHasJustEnded() {
        val initial = syntheticApps.take(4).map { SidePanelEntry.App(it.packageName) }
        withStoreBackedPanel(initial) { store, scenario ->
            val src = editRootCenterOf("side-panel-edit-app-com.syn.alpha")
            val dst = editRootEdgeOf("side-panel-edit-app-com.syn.camera", 0.90f)
            val page = compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true)
            page.performTouchInput {
                down(src)
                advanceEventTime(600L)
                moveTo(dst, delayMillis = 80L)
            }
            pump(6)
            // No frame between Back and the next movement, as on a phone with a finger that keeps moving.
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            page.performTouchInput {
                moveTo(dst + Offset(4f, 0f), delayMillis = 8L)
                moveTo(dst + Offset(8f, 0f), delayMillis = 8L)
                up()
            }
            pump(8)
            compose.onNodeWithTag("side-panel-floating-drag-icon", useUnmergedTree = true).assertDoesNotExist()
            assertEquals(initial, store.entries())
        }
    }

    @Test
    fun aTrayAppDropsOnAnEmptyPanel() {
        withStoreBackedPanel(emptyList()) { store, _ ->
            val src = editRootCenterOf("side-panel-tray-app-com.syn.calc")
            val root = compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val grid = compose.onNodeWithTag("side-panel-edit-grid", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
            val firstCell = Offset(
                (grid.left - root.left + 30.dp).value * density,
                (grid.top - root.top + 30.dp).value * density,
            )
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput {
                down(src)
                advanceEventTime(600L)
                moveTo(firstCell, delayMillis = 90L)
                up()
            }
            pump(6)
            assertEquals(listOf("com.syn.calc"), store.appPackages())
        }
    }

    @Test
    fun realDragInScrollableGridAutoScrollsWhileRestingNearEdge() {
        val twentyApps = (0 until 20).map { i ->
            PinnedAppInfo("com.syn.grid$i", "App $i")
        }
        val initial = twentyApps.map { SidePanelEntry.App(it.packageName) }
        withStoreBackedPanel(initial, allApps = twentyApps) { store, _ ->
            val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
            val editRoot = compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val gridBounds = compose.onNodeWithTag("side-panel-edit-grid", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val startPos = editRootCenterOf("side-panel-edit-app-com.syn.grid0")
            val nearBottom = Offset(
                ((gridBounds.left + gridBounds.right).value / 2f - editRoot.left.value) * density,
                (gridBounds.bottom.value - editRoot.top.value - 12f) * density,
            )
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput {
                down(startPos)
                advanceEventTime(600L)
                moveTo(nearBottom, delayMillis = 60L)
            }
            // Hold stationary near the bottom edge while advancing display frames so grid auto-scrolls.
            pump(24)
            val afterScroll = compose.onAllNodesWithTag("side-panel-edit-app-com.syn.grid19", useUnmergedTree = true).fetchSemanticsNodes()
            compose.onNodeWithTag("side-panel-edit-page", useUnmergedTree = true).performTouchInput { up() }
            pump(6)
            assertTrue("Auto-scroll near bottom edge should reveal later rows", afterScroll.isNotEmpty())
            val finalIdx = store.appPackages().indexOf("com.syn.grid0")
            assertTrue("Dragged row-0 app should have moved past index 0 after auto-scroll, got $finalIdx", finalIdx > 0)
        }
    }

    @Test
    fun holdMenuFirstAndLastRowBothEdgesBothPagesAndFolder() {
        val twelveApps = (0 until 12).map { i -> PinnedAppInfo("com.syn.h$i", "App $i") }
        val entries = listOf(SidePanelEntry.Folder("f_test", "Tools", listOf("com.syn.h0", "com.syn.h1"))) +
            twelveApps.drop(2).map { SidePanelEntry.App(it.packageName) }

        for (onRight in listOf(false, true)) {
            for (tag in listOf("side-panel-app-com.syn.h2", "side-panel-app-com.syn.h11")) {
                withStoreBackedPanel(entries, allApps = twelveApps, editing = false, onRight = onRight) { _, _ ->
                    scrollPageTo(tag)
                    val panel = compose.onNodeWithTag("side-panel").getUnclippedBoundsInRoot()
                    val cell = compose.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
                    compose.onNodeWithTag(tag, useUnmergedTree = true).performTouchInput { longClick() }
                    pump(4)
                    val p1 = compose.onNodeWithTag("side-panel-hold-menu", useUnmergedTree = true).getUnclippedBoundsInRoot()
                    assertTrue("p1 inside panel (onRight=$onRight, tag=$tag): $p1 vs $panel", p1.left >= panel.left && p1.right <= panel.right && p1.top >= panel.top && p1.bottom <= panel.bottom)
                    assertTrue("p1 beside cell (no overlap over held cell): $p1 vs $cell", p1.left >= cell.right - 2.dp || p1.right <= cell.left + 2.dp || p1.top >= cell.bottom - 2.dp || p1.bottom <= cell.top + 2.dp)

                    compose.onNodeWithTag("side-panel-hold-move-remove", useUnmergedTree = true).performClick()
                    pump(4)
                    val p2 = compose.onNodeWithTag("side-panel-hold-menu", useUnmergedTree = true).getUnclippedBoundsInRoot()
                    assertTrue("p2 inside panel (onRight=$onRight, tag=$tag): $p2 vs $panel", p2.left >= panel.left && p2.right <= panel.right && p2.top >= panel.top && p2.bottom <= panel.bottom)
                }
            }
            // Folder hold menu check.
            withStoreBackedPanel(entries, allApps = twelveApps, editing = false, onRight = onRight) { _, _ ->
                scrollPageTo("side-panel-folder-f_test")
                compose.onNodeWithTag("side-panel-folder-f_test", useUnmergedTree = true).performTouchInput { longClick() }
                pump(4)
                compose.onNodeWithTag("side-panel-hold-move-left", useUnmergedTree = true).assertExists()
                compose.onNodeWithTag("side-panel-hold-move-right", useUnmergedTree = true).assertExists()
                compose.onNodeWithTag("side-panel-hold-rename-folder", useUnmergedTree = true).assertExists()
                compose.onNodeWithTag("side-panel-hold-remove-folder", useUnmergedTree = true).assertExists()
            }
        }
    }

    @Test
    fun trayResultsVisibleWithFilterOpenAndAll26LettersSlideable() {
        val alphaApps = ('A'..'Z').map { ch -> PinnedAppInfo("com.syn.let.$ch", "$ch App") }
        withStoreBackedPanel(emptyList(), allApps = alphaApps, editing = true) { _, _ ->
            for (ch in 'A'..'Z') {
                compose.onNodeWithTag("side-panel-tray-letter-$ch", useUnmergedTree = true).assertExists()
            }
            // Slide finger left-to-right across the letter strip to Z.
            val strip = compose.onNodeWithTag("side-panel-tray-letters", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
            val wPx = (strip.right - strip.left).value * density
            val hPx = (strip.bottom - strip.top).value * density
            compose.onNodeWithTag("side-panel-tray-letters", useUnmergedTree = true).performTouchInput {
                down(Offset(4f, hPx / 2f))
                moveTo(Offset(wPx - 4f, hPx / 2f), delayMillis = 60L)
                up()
            }
            pump(6)
            compose.onNodeWithTag("side-panel-tray-app-com.syn.let.Z", useUnmergedTree = true).assertExists()

            // Open inline tray filter and confirm at least one whole row of results is visible.
            compose.onNodeWithTag("side-panel-tray-search-toggle", useUnmergedTree = true).performClick()
            pump(3)
            compose.onNodeWithTag("side-panel-tray-search", useUnmergedTree = true).performTextInput("z")
            pump(4)
            compose.onNodeWithTag("side-panel-tray-grid", useUnmergedTree = true).assertHeightIsAtLeast(Tokens.SidePill.TrayMinGridHeight - 2.dp)
            compose.onNodeWithTag("side-panel-tray-app-com.syn.let.Z", useUnmergedTree = true).assertExists()
        }
    }

    @Test
    fun twoHundredSyntheticAppsComposeOnlyVisibleCells() {
        val twoHundred = (0 until 200).map { i -> PinnedAppInfo("com.syn.bulk$i", "App %03d".format(i)) }
        // 1. Edit tray.
        withStoreBackedPanel(emptyList(), allApps = twoHundred, editing = true) { _, _ ->
            val trayCount = compose.onAllNodesWithTag("side-panel-tray-grid", useUnmergedTree = true).fetchSemanticsNodes().size
            assertTrue(trayCount == 1)
            val composed = (0 until 200).count { i ->
                compose.onAllNodesWithTag("side-panel-tray-app-com.syn.bulk$i", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue("Edit tray must stay lazy with 200 apps, got $composed composed", composed in 1..45)
        }
        // 2. Add picker.
        show(
            Variant.STANDARD,
            {
                GlassBackdrop {
                    SidePanel(
                        apps = emptyList(),
                        recentApps = emptyList(),
                        allApps = twoHundred,
                        entries = emptyList(),
                        onRightEdge = false,
                        onLaunchApp = {},
                        onAddApp = {},
                        onRemoveApp = {},
                        onAppInfo = {},
                        onClose = {},
                        initialAdding = true,
                        start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                    )
                }
            },
        ) {
            val composed = (0 until 200).count { i ->
                compose.onAllNodesWithTag("side-panel-app-com.syn.bulk$i", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue("Add grid must stay lazy with 200 apps, got $composed composed", composed in 1..45)
        }
        // 3. Search.
        show(
            Variant.STANDARD,
            {
                GlassBackdrop {
                    SidePanel(
                        apps = emptyList(),
                        recentApps = emptyList(),
                        allApps = twoHundred,
                        entries = emptyList(),
                        onRightEdge = false,
                        onLaunchApp = {},
                        onAddApp = {},
                        onRemoveApp = {},
                        onAppInfo = {},
                        onClose = {},
                        initialSearchQuery = "app",
                        start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                    )
                }
            },
        ) {
            val composed = (0 until 200).count { i ->
                compose.onAllNodesWithTag("side-panel-app-com.syn.bulk$i", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue("Search grid must stay lazy with 200 apps, got $composed composed", composed in 1..45)
        }
        // 4. The panel's own page, with every one of them on it.
        show(
            Variant.STANDARD,
            {
                GlassBackdrop {
                    SidePanel(
                        apps = twoHundred,
                        recentApps = emptyList(),
                        allApps = twoHundred,
                        onRightEdge = false,
                        onLaunchApp = {},
                        onAddApp = {},
                        onRemoveApp = {},
                        onAppInfo = {},
                        onClose = {},
                        initialAtApps = true,
                        start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                    )
                }
            },
        ) {
            val composed = (0 until 200).count { i ->
                compose.onAllNodesWithTag("side-panel-app-com.syn.bulk$i", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue("The panel's page must stay lazy with 200 apps, got $composed composed", composed in 1..45)
        }
        // 5. More settings excluded list.
        show(
            Variant.STANDARD,
            {
                GlassBackdrop {
                    SidePanel(
                        apps = emptyList(),
                        recentApps = emptyList(),
                        allApps = twoHundred,
                        entries = emptyList(),
                        onRightEdge = false,
                        onLaunchApp = {},
                        onAddApp = {},
                        onRemoveApp = {},
                        onAppInfo = {},
                        onClose = {},
                        initialSettingsPage = SidePanelSettingsPageMode.MORE,
                        start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                    )
                }
            },
        ) {
            val composed = (0 until 200).count { i ->
                compose.onAllNodesWithTag("settings-excluded-com.syn.bulk$i", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue("More settings excluded list must stay lazy with 200 apps, got $composed composed", composed in 1..45)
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
        atApps: Boolean = false,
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
                            settingsState = SidePanelSettingsState(
                                onRight = onRight,
                                seeThroughPercent = 15,
                                // The left edge's pictures show the line, the right edge's the pill.
                                restsAsLine = !onRight,
                            ),
                            start = PanelStart(Rect(0f, 300f, 80f, 600f), 40f),
                            blursBehind = blursBehind,
                            initialAtApps = atApps,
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
