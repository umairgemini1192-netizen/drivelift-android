package com.drivelift.app.feature.edgelight

import android.content.Context
import android.graphics.RectF
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LightFillStatus
import com.drivelift.app.ui.Tokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EdgeLightTest {
    @Test
    fun allSwitchesDefaultOff() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(EdgeLightPrefs.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val prefs = EdgeLightPrefs(context)
        val settings = prefs.state.value
        assertFalse(settings.masterEnabled)
        assertFalse(settings.forUploads)
        assertFalse(settings.forDownloads)
        assertFalse(settings.forExports)
        assertFalse(settings.forHeat)
    }

    @Test
    fun phaseTimelineProgressesThroughSparkBloomSmokeThinAndClose() {
        val bloomStart = Tokens.EdgeLight.SPARK_CIRCLE_MS
        val smokyStart = bloomStart + Tokens.EdgeLight.BLOOM_STRETCH_MS
        val thinStart = smokyStart + Tokens.EdgeLight.SMOKY_DRIFT_MS

        assertEquals(EdgeLightPhase.SPARK_CIRCLE, computeEdgeLightPhase(0L, finishing = false, finishElapsedMs = 0L, stillMode = false))
        assertEquals(EdgeLightPhase.SPARK_CIRCLE, computeEdgeLightPhase(bloomStart - 1L, finishing = false, finishElapsedMs = 0L, stillMode = false))
        assertEquals(EdgeLightPhase.BLOOM_STRETCH, computeEdgeLightPhase(bloomStart, finishing = false, finishElapsedMs = 0L, stillMode = false))
        assertEquals(EdgeLightPhase.SMOKY_DRIFT, computeEdgeLightPhase(smokyStart, finishing = false, finishElapsedMs = 0L, stillMode = false))
        assertEquals(EdgeLightPhase.THIN_LINE, computeEdgeLightPhase(thinStart, finishing = false, finishElapsedMs = 0L, stillMode = false))
        assertEquals(EdgeLightPhase.CLOSE_AND_FADE, computeEdgeLightPhase(thinStart, finishing = true, finishElapsedMs = 100L, stillMode = false))
        assertEquals(EdgeLightPhase.IDLE, computeEdgeLightPhase(thinStart, finishing = true, finishElapsedMs = Tokens.EdgeLight.CLOSE_FADE_MS, stillMode = false))
    }

    @Test
    fun stillModeSkipsIntroAndCloseAnimation() {
        assertEquals(EdgeLightPhase.THIN_LINE, computeEdgeLightPhase(0L, finishing = false, finishElapsedMs = 0L, stillMode = true))
        assertEquals(EdgeLightPhase.IDLE, computeEdgeLightPhase(500L, finishing = true, finishElapsedMs = 0L, stillMode = true))
    }

    @Test
    fun heatUsesDestructiveRedAndCutoutClearanceStaysBelowCamera() {
        assertEquals(GlassPalette.DestructiveRed, edgeLightColorFor(EdgeLightSource.HEAT, LightFillStatus.RUNNING))
        assertEquals(GlassPalette.PrimaryCyan, edgeLightColorFor(EdgeLightSource.UPLOAD, LightFillStatus.RUNNING))
        assertEquals(GlassPalette.SuccessGreen, edgeLightColorFor(EdgeLightSource.DOWNLOAD, LightFillStatus.DONE))
        val metrics = EdgeLightMetrics(
            widthPx = 1080f,
            heightPx = 2400f,
            topLeftRadiusPx = 96f,
            topRightRadiusPx = 96f,
            bottomRightRadiusPx = 96f,
            bottomLeftRadiusPx = 96f,
            topCutoutRect = RectF(500f, 0f, 580f, 92f),
        )
        val path = buildEdgeLightPath(metrics, insetPx = 4f, cutoutClearancePx = 12f)
        assertFalse(path.isEmpty)
        assertEquals(104f, edgeLightClearsCutout(metrics, 12f), 0.01f)
    }

    @Test
    fun overlayWindowNeverBlocksTouchesAndUsesCutoutAlwaysMode() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = EdgeLightPrefs(context)
        val controller = EdgeLightController(
            context = context,
            prefs = prefs,
            batteryDetailsFlow = kotlinx.coroutines.flow.MutableStateFlow(com.drivelift.app.feature.cockpit.hardware.BatteryDetails.Unknown),
            editorExportFlow = kotlinx.coroutines.flow.MutableStateFlow(null),
        )
        val window = EdgeLightWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, controller)
        val lp = window.createLayoutParams()
        assertTrue((lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)
        assertTrue((lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)
        assertTrue((lp.flags and WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) != 0)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS, lp.layoutInDisplayCutoutMode)
    }
}
