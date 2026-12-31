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
import com.drivelift.app.Graph
import com.drivelift.app.feature.volumebubble.PanelStart
import com.drivelift.app.feature.volumebubble.VolumeBubblePrefs
import com.drivelift.app.feature.volumebubble.VolumeBubbleWindow
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.rememberCrossWindowBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Translucent side panel opened immediately by tapping the lower half of the two-part edge pill.
 * Grows out of [PanelStart] with living glass and flows back into it on Back or outside tap.
 */
class SidePanelActivity : ComponentActivity() {
    private val leave = mutableStateOf(false)
    private val start = mutableStateOf<PanelStart?>(null)
    private var glassStep = -1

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
        val repo = Graph.get(this).cockpit.pinnedAppsRepo

        start.value = PanelStart.from(intent) ?: edgeStart(prefs)
        onBackPressedDispatcher.addCallback(this) { leave.value = true }

        setContent {
            DriveLiftTheme {
                val blurs by rememberCrossWindowBlur()
                var allApps by remember { mutableStateOf(SidePanelAppCache.allApps) }
                var recentApps by remember {
                    mutableStateOf(if (prefs.showRecentApps) SidePanelAppCache.recentApps else emptyList())
                }
                var entries by remember { mutableStateOf(store.entries()) }

                // Refresh off the main thread so opening is instant from the cached list.
                LaunchedEffect(Unit) {
                    val (freshAll, freshRecent) = withContext(Dispatchers.IO) {
                        SidePanelAppCache.refresh(applicationContext)
                    }
                    val installedSet = freshAll.mapTo(HashSet()) { it.packageName }
                    store.seedIfFirstRun(freshAll.filterNot { it.packageName == packageName })
                    store.pruneMissing(installedSet)
                    allApps = freshAll
                    recentApps = if (prefs.showRecentApps) freshRecent else emptyList()
                    entries = store.entries()
                }

                val byPkg = remember(allApps) { allApps.associateBy { it.packageName } }
                val shownApps = remember(entries, byPkg) {
                    entries.filterIsInstance<SidePanelEntry.App>().mapNotNull { byPkg[it.packageName] }
                }
                SidePanel(
                    apps = shownApps,
                    recentApps = recentApps,
                    allApps = allApps,
                    onRightEdge = prefs.onRight,
                    onLaunchApp = { pkg -> launch(repo.buildLaunchIntent(pkg)) },
                    onAddApp = { pkg ->
                        store.addApp(pkg)
                        entries = store.entries()
                    },
                    onRemoveApp = { pkg ->
                        store.removeApp(pkg)
                        entries = store.entries()
                    },
                    onAppInfo = { pkg -> openAppInfo(pkg) },
                    onClose = { finish() },
                    start = start.value,
                    leave = leave.value,
                    blursBehind = blurs,
                    onMorph = ::blurBehind,
                )
            }
        }
    }

    private fun edgeStart(prefs: VolumeBubblePrefs): PanelStart {
        val metrics = resources.displayMetrics
        return PanelStart.pillAtEdge(
            prefs = prefs,
            density = metrics.density,
            screenWidth = metrics.widthPixels.toFloat(),
            screenHeight = metrics.heightPixels.toFloat(),
        )
    }

    private fun launch(intent: Intent?) {
        if (intent == null) {
            Toast.makeText(this, "Could not open app.", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching { startActivity(intent) }
            .onFailure { Toast.makeText(this, "Could not open app.", Toast.LENGTH_SHORT).show() }
        leave.value = true
    }

    private fun openAppInfo(packageName: String) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
        leave.value = true
    }

    companion object {
        @Volatile
        var isOpen: Boolean = false
            private set
    }
}
