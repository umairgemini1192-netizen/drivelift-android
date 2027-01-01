package com.drivelift.app.feature.sidepanel

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drivelift.app.Graph
import com.drivelift.app.feature.cockpit.hardware.CockpitHaptics
import com.drivelift.app.feature.cockpit.overlay.CockpitAccessibilityService
import com.drivelift.app.feature.vault.ui.VaultActivity
import com.drivelift.app.feature.volumebubble.PanelStart
import com.drivelift.app.feature.volumebubble.VolumeBubblePrefs
import com.drivelift.app.feature.volumebubble.VolumeBubbleWindow
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.HomeRoute
import com.drivelift.app.ui.MainActivity
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.rememberCrossWindowBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Translucent side panel opened immediately by tapping the lower half of the two-part edge pill.
 * Grows out of [PanelStart] with living glass and flows back into the pill (at its latest edge if
 * the owner changed Edge while Settings was open) on Back or outside tap.
 */
class SidePanelActivity : ComponentActivity() {
    private val leave = mutableStateOf(false)
    private val start = mutableStateOf<PanelStart?>(null)
    private var glassStep = -1

    internal val isLeavingForTest: Boolean
        get() = leave.value

    private fun closeIntoPill(prefs: VolumeBubblePrefs) {
        start.value = edgeStart(prefs)
        leave.value = true
    }

    override fun onResume() {
        super.onResume()
        isOpen = true
        VolumeBubbleWindow.notifyPanelChanged()
    }

    override fun onPause() {
        isOpen = false
        VolumeBubbleWindow.notifyPanelChanged()
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        PanelStart.from(intent)?.let { start.value = it }
        leave.value = false
    }

    override fun finish() {
        val newer = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        if (newer) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        super.finish()
        @Suppress("DEPRECATION")
        if (!newer) overridePendingTransition(0, 0)
    }

    private fun blurBehind(shown: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val step = (shown * Tokens.Living.BLUR_STEPS).roundToInt()
        if (step == glassStep) return
        glassStep = step
        window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        window.attributes = window.attributes.apply {
            blurBehindRadius = Tokens.Cockpit.OVERLAY_BLUR_RADIUS_PX * step / Tokens.Living.BLUR_STEPS
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val prefs = VolumeBubblePrefs(this)
        val store = SidePanelStore(this)
        val graph = Graph.get(this)
        val repo = graph.cockpit.pinnedAppsRepo
        val cockpit = graph.cockpit

        // Keep panel on the side it opened on even if Edge changes live in Settings; closing flows to the new edge.
        val openedOnRight = prefs.onRight
        start.value = PanelStart.from(intent) ?: edgeStart(prefs)
        onBackPressedDispatcher.addCallback(this) {
            // Recompute closing target so changing Edge while open flows back into the pill's new edge.
            start.value = edgeStart(prefs)
            leave.value = true
        }

        cockpit.quickControlsController.refreshAll()

        setContent {
            DriveLiftTheme {
                val blurs by rememberCrossWindowBlur()
                val quickControls by cockpit.quickControlsController.state.collectAsStateWithLifecycle()
                val torchState by cockpit.torchController.state.collectAsStateWithLifecycle()

                var allApps by remember { mutableStateOf(SidePanelAppCache.allApps) }
                var recentApps by remember {
                    mutableStateOf(if (prefs.showRecentApps) SidePanelAppCache.recentApps else emptyList())
                }
                var entries by remember { mutableStateOf(store.entries()) }
                var settingsState by remember { mutableStateOf(readSettings(prefs)) }

                LaunchedEffect(Unit) {
                    val (freshAll, freshRecent) = withContext(Dispatchers.IO) {
                        val loaded = SidePanelAppCache.refresh(applicationContext)
                        store.seedIfFirstRun(loaded.first.filterNot { it.packageName == packageName })
                        store.pruneUninstalled(packageManager)
                        loaded
                    }
                    allApps = freshAll
                    recentApps = if (prefs.showRecentApps) freshRecent else emptyList()
                    entries = store.entries()
                }

                val byPkg = remember(allApps) { allApps.associateBy { it.packageName } }
                val shownApps = remember(entries, byPkg) {
                    entries.flatMap {
                        when (it) {
                            is SidePanelEntry.App -> listOfNotNull(byPkg[it.packageName])
                            is SidePanelEntry.Folder -> it.packages.mapNotNull { pkg -> byPkg[pkg] }
                        }
                    }
                }

                val switchActions = remember {
                    SidePanelSwitchActions(
                        onTapBluetooth = { cockpit.quickControlsController.openBluetoothSettings() },
                        onCycleRingerMode = { cockpit.quickControlsController.cycleRingerMode() },
                        onToggleTorch = {
                            CockpitHaptics.performClick(this@SidePanelActivity)
                            cockpit.torchController.toggleTorch()
                        },
                        onTapAndroidAuto = {
                            cockpit.quickControlsController.toggleAndroidAuto(
                                onOpenedSettings = { closeIntoPill(prefs) },
                            )
                        },
                        onLongPressAndroidAuto = {
                            cockpit.quickControlsController.openAndroidAutoAppInfo()
                            closeIntoPill(prefs)
                        },
                    )
                }

                val settingsActions = remember {
                    SidePanelSettingsActions(
                        onEdgeChange = { right ->
                            prefs.onRight = right
                            settingsState = readSettings(prefs)
                            start.value = edgeStart(prefs)
                        },
                        onSizeChange = { size ->
                            prefs.pillSize = size
                            settingsState = readSettings(prefs)
                        },
                        onRestChange = { line ->
                            prefs.restsAsLine = line
                            settingsState = readSettings(prefs)
                        },
                        onFullScreenChange = { mode ->
                            prefs.chooseFullScreenMode(mode)
                            settingsState = readSettings(prefs)
                        },
                        onSeeThroughChange = { pct ->
                            prefs.seeThroughPercent = pct
                            settingsState = readSettings(prefs)
                        },
                        onShowRecentChange = { on ->
                            prefs.showRecentApps = on
                            settingsState = readSettings(prefs)
                            recentApps = if (on) SidePanelAppCache.recentApps else emptyList()
                        },
                        onVibrateChange = { on ->
                            prefs.vibrateOnTouch = on
                            settingsState = readSettings(prefs)
                        },
                        onColumnsChange = { cols ->
                            prefs.panelColumns = cols
                            settingsState = readSettings(prefs)
                        },
                        onShowNamesChange = { show ->
                            prefs.showAppNames = show
                            settingsState = readSettings(prefs)
                        },
                        onToggleExcluded = { pkg ->
                            val next = prefs.excludedPackages.toMutableSet()
                            if (!next.add(pkg)) next.remove(pkg)
                            prefs.excludedPackages = next
                            settingsState = readSettings(prefs)
                        },
                    )
                }

                SidePanel(
                    apps = shownApps,
                    recentApps = recentApps,
                    allApps = allApps,
                    entries = entries,
                    onRightEdge = openedOnRight,
                    onLaunchApp = { pkg -> launch(repo.buildLaunchIntent(pkg), prefs) },
                    onSplitScreenApp = { pkg -> launchSplitScreen(repo.buildLaunchIntent(pkg), prefs) },
                    onAddApp = { pkg ->
                        store.addApp(pkg)
                        entries = store.entries()
                    },
                    onInsertTrayAppAt = { pkg, idx ->
                        store.insertAppAt(pkg, idx)
                        entries = store.entries()
                    },
                    onCreateOrAddFolderFromTray = { pkg, dstIdx ->
                        store.createOrAddFolderWithPackage(pkg, dstIdx)
                        entries = store.entries()
                    },
                    onRemoveApp = { pkg ->
                        store.removeApp(pkg)
                        entries = store.entries()
                    },
                    onAppInfo = { pkg -> openAppInfo(pkg, prefs) },
                    onReorder = { fromIdx, toIdx ->
                        store.reorder(fromIdx, toIdx)
                        entries = store.entries()
                    },
                    onMoveEntryBy = { idx, delta ->
                        store.moveEntryBy(idx, delta)
                        entries = store.entries()
                    },
                    onCreateOrAddFolder = { srcIdx, dstIdx ->
                        store.createFolderOrAdd(srcIdx, dstIdx)
                        entries = store.entries()
                    },
                    onAddAppToFolder = { folderId, pkg ->
                        store.addAppToFolder(folderId, pkg)
                        entries = store.entries()
                    },
                    onTakeOutOfFolder = { folderId, pkg ->
                        store.takeOutOfFolder(folderId, pkg)
                        entries = store.entries()
                    },
                    onMoveAppInFolderBy = { folderId, pkg, delta ->
                        store.moveAppInFolderBy(folderId, pkg, delta)
                        entries = store.entries()
                    },
                    onRenameFolder = { folderId, name ->
                        store.renameFolder(folderId, name)
                        entries = store.entries()
                    },
                    onRemoveFolder = { folderId ->
                        store.removeFolder(folderId)
                        entries = store.entries()
                    },
                    quickControls = quickControls,
                    torchState = torchState,
                    accessibilityRunning = CockpitAccessibilityService.isRunning(),
                    switchActions = switchActions,
                    onTapTool = { tool -> runTool(tool, prefs, cockpit.quickControlsController::openInternetPanel) },
                    onOpenAccessibilitySettings = {
                        runCatching {
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                        closeIntoPill(prefs)
                    },
                    settingsState = settingsState,
                    settingsActions = settingsActions,
                    onClose = { finish() },
                    start = start.value,
                    leave = leave.value,
                    blursBehind = blurs,
                    onMorph = ::blurBehind,
                )
            }
        }
    }

    private fun readSettings(prefs: VolumeBubblePrefs) = SidePanelSettingsState(
        onRight = prefs.onRight,
        pillSize = prefs.pillSize,
        restsAsLine = prefs.restsAsLine,
        fullScreenMode = prefs.fullScreenMode,
        seeThroughPercent = prefs.seeThroughPercent,
        showRecentApps = prefs.showRecentApps,
        vibrateOnTouch = prefs.vibrateOnTouch,
        panelColumns = prefs.panelColumns,
        showAppNames = prefs.showAppNames,
        excludedPackages = prefs.excludedPackages,
    )

    private fun runTool(tool: SidePanelTool, prefs: VolumeBubblePrefs, openWifi: () -> Unit) {
        val action = tool.globalAction
        if (action != null) {
            SidePanelTools.scheduleGlobalActionAfterClose(action)
            finish()
            return
        }
        when (tool) {
            SidePanelTool.DESKTOP_DROP -> launch(homeScreenIntent(HomeRoute.DESKTOP_DROP), prefs)
            SidePanelTool.TRANSFERS -> launch(homeScreenIntent(HomeRoute.TRANSFERS), prefs)
            SidePanelTool.BATTERY -> launch(homeScreenIntent(HomeRoute.BATTERY), prefs)
            SidePanelTool.CLEAN_UP -> launch(
                Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_OPEN_CLEANER, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                prefs,
            )
            SidePanelTool.VAULT -> {
                runCatching { VaultActivity.launch(this) }
                    .onFailure { Toast.makeText(this, "Could not open Vault.", Toast.LENGTH_SHORT).show() }
                closeIntoPill(prefs)
            }
            SidePanelTool.WIFI -> {
                runCatching { openWifi() }
                    .onFailure { Toast.makeText(this, "Could not open Wi-Fi panel.", Toast.LENGTH_SHORT).show() }
                closeIntoPill(prefs)
            }
            SidePanelTool.ALL_SETTINGS -> launch(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), prefs)
            else -> {}
        }
    }

    private fun homeScreenIntent(route: HomeRoute): Intent =
        Intent(HomeRoute.ACTION)
            .setClass(this, MainActivity::class.java)
            .putExtra(HomeRoute.EXTRA_SCREEN, route.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun edgeStart(prefs: VolumeBubblePrefs): PanelStart {
        val metrics = resources.displayMetrics
        return PanelStart.pillAtEdge(
            prefs = prefs,
            density = metrics.density,
            screenWidth = metrics.widthPixels.toFloat(),
            screenHeight = metrics.heightPixels.toFloat(),
        )
    }

    private fun launch(intent: Intent?, prefs: VolumeBubblePrefs) {
        if (intent == null) {
            Toast.makeText(this, "Could not open that app.", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching { startActivity(intent) }
            .onFailure { Toast.makeText(this, "Could not open that app.", Toast.LENGTH_SHORT).show() }
        closeIntoPill(prefs)
    }

    private fun launchSplitScreen(intent: Intent?, prefs: VolumeBubblePrefs) {
        if (intent == null) {
            Toast.makeText(this, "Could not open that app.", Toast.LENGTH_SHORT).show()
            return
        }
        val adjacent = Intent(intent).addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { startActivity(adjacent) }.isSuccess
        if (!ok) {
            runCatching { startActivity(intent) }
                .onFailure { Toast.makeText(this, "Could not open that app.", Toast.LENGTH_SHORT).show() }
        }
        closeIntoPill(prefs)
    }

    private fun openAppInfo(packageName: String, prefs: VolumeBubblePrefs) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
            .onFailure { Toast.makeText(this, "Could not open app info.", Toast.LENGTH_SHORT).show() }
        closeIntoPill(prefs)
    }

    companion object {
        @Volatile
        var isOpen: Boolean = false
            private set

        internal fun setOpenForTest(open: Boolean) {
            isOpen = open
        }
    }
}
