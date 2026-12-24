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
    fun phaseTimelineRunsSparkThenBloomThenSmokeUntilTheLightEnds() {
        val bloomStart = Tokens.EdgeLight.SPARK_CIRCLE_MS
        val smokyStart = bloomStart + Tokens.EdgeLight.BLOOM_STRETCH_MS

        assertEquals(EdgeLightPhase.SPARK_CIRCLE, computeEdgeLightPhase(0L, finishing = false, finishElapsedMs = 0L, stillMode = false))
        assertEquals(EdgeLightPhase.SPARK_CIRCLE, computeEdgeLightPhase(bloomStart - 1L, finishing = false, finishElapsedMs = 0L, stillMode = false))
        assertEquals(EdgeLightPhase.BLOOM_STRETCH, computeEdgeLightPhase(bloomStart, finishing = false, finishElapsedMs = 0L, stillMode = false))
        // The smoke has no end of its own: not at the old 3.2 s, not at 10 s, not after an hour.
        for (elapsedMs in listOf(smokyStart, 3_200L, 10_000L, 3_600_000L)) {
            assertEquals(EdgeLightPhase.SMOKY_DRIFT, computeEdgeLightPhase(elapsedMs, finishing = false, finishElapsedMs = 0L, stillMode = false))
        }
        assertEquals(EdgeLightPhase.CLOSE_AND_FADE, computeEdgeLightPhase(10_000L, finishing = true, finishElapsedMs = 100L, stillMode = false))
        assertEquals(EdgeLightPhase.IDLE, computeEdgeLightPhase(10_000L, finishing = true, finishElapsedMs = Tokens.EdgeLight.CLOSE_FADE_MS, stillMode = false))
    }

    @Test
    fun stillPictureShowsTheSmokeAtOnceKeepsItAndSkipsTheClosing() {
        for (elapsedMs in listOf(0L, 1_000L, 10_000L, 3_600_000L)) {
            assertEquals(EdgeLightPhase.SMOKY_DRIFT, computeEdgeLightPhase(elapsedMs, finishing = false, finishElapsedMs = 0L, stillMode = true))
        }
        assertEquals(EdgeLightPhase.IDLE, computeEdgeLightPhase(500L, finishing = true, finishElapsedMs = 0L, stillMode = true))
    }

    @Test
    fun punchHoleStaysStraightAndTouchingNotchDips() {
        val punchHole = EdgeLightMetrics(
            widthPx = 1080f,
            heightPx = 2400f,
            topLeftRadiusPx = 96f,
            topRightRadiusPx = 96f,
            bottomRightRadiusPx = 96f,
            bottomLeftRadiusPx = 96f,
            topCutoutRect = RectF(500f, 36f, 580f, 116f),
        )
        val teardropNotch = punchHole.copy(topCutoutRect = RectF(480f, 0f, 600f, 88f))
        val touchThresholdPx = 6f // 2 dp at 3x density

        assertFalse(shouldDipForTopCutout(punchHole, insetPx = 4f, cutoutClearancePx = 12f, edgeTouchThresholdPx = touchThresholdPx))
        assertTrue(shouldDipForTopCutout(teardropNotch, insetPx = 4f, cutoutClearancePx = 12f, edgeTouchThresholdPx = touchThresholdPx))

        val straightPath = buildEdgeLightPath(punchHole, insetPx = 4f, cutoutClearancePx = 12f, edgeTouchThresholdPx = touchThresholdPx)
        val dipPath = buildEdgeLightPath(teardropNotch, insetPx = 4f, cutoutClearancePx = 12f, edgeTouchThresholdPx = touchThresholdPx)
        val straightPm = android.graphics.PathMeasure(straightPath, false)
        val dipPm = android.graphics.PathMeasure(dipPath, false)
        assertTrue("Touching notch must detour further than straight top line", dipPm.length > straightPm.length + 50f)
    }

    // Arcs need real path geometry; the legacy Robolectric path shadow drops them.
    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun morphStretchesSparkCircleContinuouslyIntoScreenEdge() {
        val metrics = EdgeLightMetrics(
            widthPx = 1080f,
            heightPx = 2400f,
            topLeftRadiusPx = 96f,
            topRightRadiusPx = 96f,
            bottomRightRadiusPx = 96f,
            bottomLeftRadiusPx = 96f,
            topCutoutRect = RectF(500f, 36f, 580f, 116f),
        )
        val circle = buildSparkCirclePath(metrics, cutoutClearancePx = 18f, sparkRadiusPx = 132f)
        val perimeter = buildEdgeLightPath(metrics, insetPx = 5f, cutoutClearancePx = 18f, edgeTouchThresholdPx = 6f)
        val atStart = buildMorphedEdgePath(circle, perimeter, fraction = 0f)
        val atMid = buildMorphedEdgePath(circle, perimeter, fraction = 0.5f)
        val atEnd = buildMorphedEdgePath(circle, perimeter, fraction = 1f)

        val lenStart = android.graphics.PathMeasure(atStart, false).length
        val lenMid = android.graphics.PathMeasure(atMid, false).length
        val lenEnd = android.graphics.PathMeasure(atEnd, false).length
        assertTrue("Morph length must grow smoothly: $lenStart < $lenMid < $lenEnd", lenStart < lenMid && lenMid < lenEnd)
    }

    @Test
    fun islandBorderGlowKeepsAlertPriorityOverEdgeLight() {
        assertEquals(
            GlassPalette.DestructiveRed,
            com.drivelift.app.feature.cockpit.ui.resolveIslandBorderGlow(GlassPalette.DestructiveRed, GlassPalette.PrimaryCyan),
        )
        assertEquals(
            GlassPalette.HudAmber,
            com.drivelift.app.feature.cockpit.ui.resolveIslandBorderGlow(GlassPalette.HudAmber, GlassPalette.EdgeWhatsAppGreen),
        )
        assertEquals(
            GlassPalette.PrimaryCyan,
            com.drivelift.app.feature.cockpit.ui.resolveIslandBorderGlow(null, GlassPalette.PrimaryCyan),
        )
        assertEquals(
            null,
            com.drivelift.app.feature.cockpit.ui.resolveIslandBorderGlow(null, null),
        )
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
        val windowTypes = listOf(
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        )
        for (type in windowTypes) {
            val lp = EdgeLightWindow(context, type, controller).createLayoutParams()
            assertEquals(type, lp.type)
            assertTrue((lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)
            assertTrue((lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)
            assertTrue((lp.flags and WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) != 0)
            assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS, lp.layoutInDisplayCutoutMode)
            if (type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) {
                // Since Android 12 an ordinary overlay above this opacity loses every touch under it.
                assertTrue("opacity ${lp.alpha} would block touches", lp.alpha <= Tokens.EdgeLight.TOUCH_THROUGH_OPACITY)
                assertTrue("opacity ${lp.alpha} is too faint to see", lp.alpha >= 0.5f)
            } else {
                assertEquals(1f, lp.alpha, 0f)
            }
        }
    }
}
