package com.drivelift.app.feature.sidepanel

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.overlay.CockpitAccessibilityService
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Isolated from SidePanelScreenshotTest so launching SidePanelActivity (which initializes Graph)
 * never leaks background Room SQLite activity into screenshot tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class SidePanelActivityLeaveTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private fun pump(times: Int = 6) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }

    @Test
    fun openingAppSetsLeaveWhileGlobalActionFinishesDirectly() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = SidePanelStore(ctx)
        val installedPkg = ctx.packageName
        SidePanelAppCache.refresh(ctx)
        store.setEntries(listOf(SidePanelEntry.App(installedPkg)))
        CockpitAccessibilityService.isRunningOverrideForTest = true
        CockpitAccessibilityService.globalActionRunnerForTest = { true }
        compose.mainClock.autoAdvance = false
        try {
            ActivityScenario.launch(SidePanelActivity::class.java).use { scenario ->
                pump(6)
                compose.onNodeWithTag("side-panel-app-$installedPkg", useUnmergedTree = true).performClick()
                pump(2)
                scenario.onActivity { activity ->
                    assertTrue("Opening an app must set leave=true to flow back into pill", activity.isLeavingForTest)
                }
            }
            ActivityScenario.launch(SidePanelActivity::class.java).use { scenario ->
                pump(6)
                compose.onNodeWithTag("side-panel-tab-tools").performClick()
                pump(4)
                compose.onNodeWithTag("side-panel-tool-screenshot").performClick()
                pump(2)
                scenario.onActivity { activity ->
                    assertTrue("Global action must not wait on leave morph", !activity.isLeavingForTest)
                    assertTrue("Global action must finish immediately", activity.isFinishing)
                }
            }
        } finally {
            CockpitAccessibilityService.isRunningOverrideForTest = null
            CockpitAccessibilityService.globalActionRunnerForTest = null
        }
    }
}
