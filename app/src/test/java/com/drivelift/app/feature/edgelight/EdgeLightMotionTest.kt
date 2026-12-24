package com.drivelift.app.feature.edgelight

import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.editor.ActiveEditorExport
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.motionLevelOf
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * When the edge light's smoke drifts, when it is a still picture, how long it stays and how often it
 * is redrawn (owner request, 24 December 2026).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class EdgeLightMotionTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val power = shadowOf(context.getSystemService(PowerManager::class.java))
    private val looper = shadowOf(Looper.getMainLooper())
    private val battery = MutableStateFlow(BatteryDetails.Unknown)
    private val export = MutableStateFlow<ActiveEditorExport?>(null)
    private var now = 1_000L

    private fun prefs(set: EdgeLightPrefs.() -> Unit = {}): EdgeLightPrefs {
        context.getSharedPreferences(EdgeLightPrefs.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        return EdgeLightPrefs(context).apply { setMasterEnabled(true) }.apply(set)
    }

    private fun controller(prefs: EdgeLightPrefs = prefs(), clockMs: () -> Long = { now }) =
        EdgeLightController(
            context = context,
            prefs = prefs,
            batteryDetailsFlow = battery,
            editorExportFlow = export,
            clockMs = clockMs,
        )

    @Test
    fun theSmokeMovesOnlyWhenTheAppsOwnMotionRuleSaysSo() {
        fun still(
            source: EdgeLightSource,
            animationsOff: Boolean = false,
            batterySaver: Boolean = false,
            heat: Int = PowerManager.THERMAL_STATUS_NONE,
        ) = edgeLightHoldsStill(motionLevelOf(animationsOff, batterySaver, heat), source)

        for (source in EdgeLightSource.entries) {
            // The "Phone getting warm" light is a still picture even on a phone that has cooled down.
            assertEquals("$source", source == EdgeLightSource.HEAT, still(source))
            assertTrue("$source with Battery Saver", still(source, batterySaver = true))
            assertTrue("$source with animations off", still(source, animationsOff = true))
            assertTrue("$source on a warm phone", still(source, heat = PowerManager.THERMAL_STATUS_MODERATE))
        }
    }

    @Test
    fun animationsOffShowsTheStillPictureFromTheStart() {
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val controller = controller()
        controller.triggerPreview()
        for (elapsedMs in listOf(0L, 700L, 10_000L)) {
            val light = controller.refreshPhase(now + elapsedMs)
            assertTrue(light.stillMode)
            // No ring and no flat glow first: the full smoke at once.
            assertEquals(EdgeLightPhase.SMOKY_DRIFT, light.phase)
            assertEquals(1f, edgeSmokeStrength(light), 0f)
        }
    }

    @Test
    fun batterySaverHoldsTheSmokeStillAndLetsItDriftAgain() {
        val controller = controller()
        controller.triggerPreview()
        assertFalse(controller.refreshPhase(now + 3_000L).stillMode)

        power.setIsPowerSaveMode(true)
        controller.onMotionSettingsChanged(now + 3_100L)
        assertTrue(controller.state.value.stillMode)
        assertEquals(EdgeLightPhase.SMOKY_DRIFT, controller.state.value.phase)
        assertEquals(1f, edgeSmokeStrength(controller.state.value), 0f)

        power.setIsPowerSaveMode(false)
        controller.onMotionSettingsChanged(now + 3_200L)
        assertFalse(controller.state.value.stillMode)
        assertEquals(1f, edgeSmokeStrength(controller.state.value), 0f)
    }

    @Test
    fun aPhoneThatWarmsUpStopsTheSmokeWithinASecond() {
        val controller = controller()
        controller.triggerPreview()
        assertFalse(controller.refreshPhase(now + 3_000L).stillMode)
        power.setCurrentThermalStatus(PowerManager.THERMAL_STATUS_MODERATE)
        assertTrue(controller.refreshPhase(now + 3_000L + Tokens.EdgeLight.MOTION_RECHECK_MS).stillMode)
    }

    @Test
    fun phoneGettingWarmAlertIsAStillPicture() {
        val controller = controller(prefs { setForHeat(true) })
        battery.value = BatteryDetails.Unknown.copy(temperatureTenthsC = 410)
        controller.start()
        looper.idle()
        val light = controller.state.value
        assertEquals(EdgeLightSource.HEAT, light.source)
        assertTrue(light.stillMode)
        assertEquals(EdgeLightPhase.SMOKY_DRIFT, light.phase)
        assertEquals(1f, edgeSmokeStrength(light), 0f)
    }

    @Test
    fun theOpeningStretchesFromItsFirstMomentAndTheSmokeFollows() {
        val controller = controller()
        controller.triggerPreview()

        val ring = controller.refreshPhase(now + 500L)
        assertEquals(EdgeLightPhase.SPARK_CIRCLE, ring.phase)
        assertEquals(0f, edgeSmokeStrength(ring), 0f)

        val stretching = controller.refreshPhase(now + 1_300L)
        assertEquals(EdgeLightPhase.BLOOM_STRETCH, stretching.phase)
        // Counted from when the ring began to stretch, not from when the light came on: with the old
        // clock the ring jumped straight to the end.
        assertEquals(300L, stretching.phaseElapsedMs)
        assertEquals(1_300L, stretching.elapsedMs)

        val smoky = controller.refreshPhase(now + 2_000L)
        assertEquals(EdgeLightPhase.SMOKY_DRIFT, smoky.phase)
        assertEquals(1f, edgeSmokeStrength(smoky), 0f)
    }

    @Test
    fun theSmokeStaysForAsLongAsTheLightIsOnThenCloses() {
        val controller = controller(prefs { setForExports(true) })
        export.value = ActiveEditorExport(name = "clip.mp4", percent = 40)
        controller.start()
        looper.idle()
        assertEquals(EdgeLightSource.EXPORT, controller.state.value.source)

        for (elapsedMs in listOf(2_000L, 3_200L, 10_000L, 600_000L, 3_600_000L)) {
            val light = controller.refreshPhase(1_000L + elapsedMs)
            assertEquals("at $elapsedMs ms", EdgeLightPhase.SMOKY_DRIFT, light.phase)
            assertEquals("at $elapsedMs ms", 1f, edgeSmokeStrength(light), 0f)
        }

        now = 3_601_000L
        export.value = null
        looper.idle()
        assertEquals(EdgeLightPhase.CLOSE_AND_FADE, controller.state.value.phase)
        val closing = controller.refreshPhase(now + Tokens.EdgeLight.CLOSE_FADE_MS / 2)
        assertEquals(0.5f, edgeSmokeStrength(closing), 0.01f)
        assertFalse(controller.refreshPhase(now + Tokens.EdgeLight.CLOSE_FADE_MS).active)
    }

    @Test
    fun aMessageSweepsOnceAndEnds() {
        val controller = controller(prefs { setForMessages(true) })
        controller.onMessagePosted("m1", "com.whatsapp", "Sara", postTimeMs = 1L, dndQuiet = false)
        assertEquals(0f, edgeSmokeStrength(controller.state.value), 0f)

        val passing = controller.refreshPhase(now + Tokens.EdgeLight.MESSAGE_SWEEP_MS / 2)
        assertEquals(EdgeLightPhase.MESSAGE_SWEEP, passing.phase)
        assertEquals(1f, edgeSmokeStrength(passing), 0f)

        val leaving = controller.refreshPhase(now + Tokens.EdgeLight.MESSAGE_SWEEP_MS - 40L)
        assertTrue(edgeSmokeStrength(leaving) < 0.15f)
        assertFalse(controller.refreshPhase(now + Tokens.EdgeLight.MESSAGE_SWEEP_MS).active)
        assertFalse(controller.refreshPhase(now + 60_000L).active)
    }

    /**
     * The light the way the services run it: the controller, the window and the phone's own Battery
     * Saver and screen broadcasts, all on the test clock. Every redraw reads the clock exactly once,
     * which is how they are counted.
     */
    @Test
    fun redrawsStayWithinThirtyASecondAndStopWhenNothingMoves() {
        var clockReads = 0
        fun redrawsIn(ms: Long, meanwhile: () -> Unit = {}): Int {
            val before = clockReads
            repeat(10) {
                meanwhile()
                looper.idleFor(Duration.ofMillis(ms / 10))
            }
            return clockReads - before
        }

        val controller = controller(clockMs = { clockReads++; SystemClock.uptimeMillis() })
        val window = EdgeLightWindow(context, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, controller)
        val service = CoroutineScope(Job() + Dispatchers.Main.immediate)
        window.startScreenObserver()
        service.launch { controller.state.collect { window.update(it) } }
        try {
            controller.triggerPreview()
            looper.idle()
            assertTrue(window.isShown)
            val drifting = redrawsIn(1_000L)
            assertTrue("$drifting redraws a second while drifting", drifting in 20..31)

            // An upload reports progress far more often than that; it may not add redraws.
            var progress = 0f
            val busy = redrawsIn(1_000L) {
                repeat(20) {
                    progress += 0.005f
                    window.update(controller.state.value.copy(progress = progress))
                }
            }
            assertTrue("$busy redraws a second while progress races", busy in 20..31)

            power.setIsPowerSaveMode(true)
            context.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
            looper.idle()
            assertTrue(controller.state.value.stillMode)
            assertTrue(window.isShown)
            redrawsIn(100L)
            assertEquals("redraws of the still picture", 0, redrawsIn(1_000L))

            power.setIsPowerSaveMode(false)
            context.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
            looper.idle()
            val again = redrawsIn(1_000L)
            assertTrue("$again redraws a second after Battery Saver", again in 20..31)

            power.setIsInteractive(false)
            context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            looper.idle()
            assertFalse(window.isShown)
            assertEquals("redraws with the screen off", 0, redrawsIn(1_000L))
        } finally {
            service.cancel()
            window.stopScreenObserver()
            window.remove()
        }
    }

    @Test
    fun theLightTurnsItselfOffAndDrawingStops() {
        var clockReads = 0
        val controller = controller(clockMs = { clockReads++; SystemClock.uptimeMillis() })
        val window = EdgeLightWindow(context, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, controller)
        val service = CoroutineScope(Job() + Dispatchers.Main.immediate)
        service.launch { controller.state.collect { window.update(it) } }
        try {
            controller.triggerPreview()
            looper.idleFor(Duration.ofMillis(Tokens.EdgeLight.PREVIEW_MS - 500L))
            assertTrue("the preview ended early", window.isShown)
            looper.idleFor(Duration.ofMillis(Tokens.EdgeLight.CLOSE_FADE_MS + 1_000L))
            assertFalse("the preview never ended", controller.state.value.active)
            assertFalse(window.isShown)
            val reads = clockReads
            looper.idleFor(Duration.ofMillis(2_000L))
            assertEquals("redraws after the light went off", reads, clockReads)
        } finally {
            service.cancel()
            window.remove()
        }
    }
}
