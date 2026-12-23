package com.drivelift.app.feature.edgelight

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LightFillStatus
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EdgeLightColoursTest {

    private fun freshPrefs(): EdgeLightPrefs {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(EdgeLightPrefs.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        return EdgeLightPrefs(context)
    }

    private fun newController(prefs: EdgeLightPrefs, nowMs: Long = 1000L): EdgeLightController =
        EdgeLightController(
            context = ApplicationProvider.getApplicationContext(),
            prefs = prefs,
            batteryDetailsFlow = MutableStateFlow(BatteryDetails.Unknown),
            editorExportFlow = MutableStateFlow(null),
            clockMs = { nowMs },
        )

    @Test
    fun existingUsersWithNoColourKeysGetTodaysDefaults() {
        val prefs = freshPrefs()
        val settings = prefs.state.value
        assertEquals(EdgeLightColorChoice.CYAN, settings.uploadColor)
        assertEquals(EdgeLightColorChoice.CYAN, settings.downloadColor)
        assertEquals(EdgeLightColorChoice.CYAN, settings.exportColor)
        assertEquals(EdgeLightColorChoice.RED, settings.heatColor)
        assertEquals(EdgeLightColorChoice.GREEN, settings.callColor)
        assertNull(settings.messageColor)
        assertEquals(GlassPalette.PrimaryCyan, edgeLightColorFor(EdgeLightSource.UPLOAD, LightFillStatus.RUNNING, settings))
        assertEquals(GlassPalette.PrimaryCyan, edgeLightColorFor(EdgeLightSource.DOWNLOAD, LightFillStatus.RUNNING, settings))
        assertEquals(GlassPalette.PrimaryCyan, edgeLightColorFor(EdgeLightSource.EXPORT, LightFillStatus.RUNNING, settings))
        assertEquals(GlassPalette.DestructiveRed, edgeLightColorFor(EdgeLightSource.HEAT, LightFillStatus.RUNNING, settings))
        assertEquals(GlassPalette.SuccessGreen, edgeLightColorFor(EdgeLightSource.CALL, LightFillStatus.RUNNING, settings))
    }

    @Test
    fun eachUseResolvesToItsPickedColourWhileRunning() {
        val prefs = freshPrefs().apply {
            setUploadColor(EdgeLightColorChoice.VIOLET)
            setDownloadColor(EdgeLightColorChoice.GOLD)
            setExportColor(EdgeLightColorChoice.BLUE)
            setHeatColor(EdgeLightColorChoice.AMBER)
            setCallColor(EdgeLightColorChoice.CORAL)
            setMessageColor(EdgeLightColorChoice.INDIGO)
        }
        val settings = prefs.state.value
        assertEquals(EdgeLightColorChoice.VIOLET.color, edgeLightColorFor(EdgeLightSource.UPLOAD, LightFillStatus.RUNNING, settings))
        assertEquals(EdgeLightColorChoice.GOLD.color, edgeLightColorFor(EdgeLightSource.DOWNLOAD, LightFillStatus.RUNNING, settings))
        assertEquals(EdgeLightColorChoice.BLUE.color, edgeLightColorFor(EdgeLightSource.EXPORT, LightFillStatus.RUNNING, settings))
        assertEquals(EdgeLightColorChoice.AMBER.color, edgeLightColorFor(EdgeLightSource.HEAT, LightFillStatus.RUNNING, settings))
        assertEquals(EdgeLightColorChoice.CORAL.color, edgeLightColorFor(EdgeLightSource.CALL, LightFillStatus.RUNNING, settings))
        assertEquals(EdgeLightColorChoice.INDIGO.color, edgeLightColorFor(EdgeLightSource.MESSAGE, LightFillStatus.RUNNING, settings))
    }

    @Test
    fun doneStaysGreenAndFailedStaysRedRegardlessOfPickedColour() {
        val settings = EdgeLightSettings(
            uploadColor = EdgeLightColorChoice.VIOLET,
            downloadColor = EdgeLightColorChoice.GOLD,
            exportColor = EdgeLightColorChoice.ROSE,
        )
        for (source in listOf(EdgeLightSource.UPLOAD, EdgeLightSource.DOWNLOAD, EdgeLightSource.EXPORT)) {
            assertEquals(GlassPalette.SuccessGreen, edgeLightColorFor(source, LightFillStatus.DONE, settings))
            assertEquals(GlassPalette.DestructiveRed, edgeLightColorFor(source, LightFillStatus.FAILED, settings))
        }
    }

    @Test
    fun personColourWinsOverPickedCallAndMessageColours() {
        val prefs = freshPrefs().apply {
            setMasterEnabled(true)
            setForCalls(true)
            setForMessages(true)
            setCallColor(EdgeLightColorChoice.AMBER)
            setMessageColor(EdgeLightColorChoice.VIOLET)
            setPersonColor("Ali", EdgeLightColorChoice.ROSE)
        }
        val controller = newController(prefs)

        // Unknown caller uses picked call colour.
        controller.onIncomingCall("c1", "Sara", dndQuiet = false)
        assertEquals(EdgeLightColorChoice.AMBER.color, controller.state.value.color)
        controller.onCallEndedOrAnswered("c1")

        // Known person overrides picked call colour.
        controller.onIncomingCall("c2", "ali", dndQuiet = false)
        assertEquals(EdgeLightColorChoice.ROSE.color, controller.state.value.color)
        controller.onCallEndedOrAnswered("c2")

        // Unknown sender uses picked message colour.
        controller.onMessagePosted("m1", "com.whatsapp", "Sara", postTimeMs = 1L, dndQuiet = false)
        assertEquals(EdgeLightColorChoice.VIOLET.color, controller.state.value.color)

        // Known person overrides picked message colour.
        controller.onMessagePosted("m2", "com.whatsapp", "  ALI ", postTimeMs = 2L, dndQuiet = false)
        assertEquals(EdgeLightColorChoice.ROSE.color, controller.state.value.color)
    }

    @Test
    fun messagesWithNullChoiceUsesSendingAppColour() {
        val prefs = freshPrefs().apply {
            setMasterEnabled(true)
            setForMessages(true)
            setMessageColor(EdgeLightColorChoice.CORAL)
        }
        // Reset back to "App colour" (null).
        prefs.setMessageColor(null)
        assertNull(prefs.state.value.messageColor)
        val controller = newController(prefs)
        controller.onMessagePosted("m1", "com.whatsapp", "Sara", postTimeMs = 1L, dndQuiet = false)
        assertEquals(GlassPalette.EdgeWhatsAppGreen, controller.state.value.color)
    }

    @Test
    fun prefsPersistOnlyEnumChoicesAndReloadCleanly() {
        val prefs = freshPrefs().apply {
            setUploadColor(EdgeLightColorChoice.MINT)
            setMessageColor(EdgeLightColorChoice.BLUE)
        }
        val reloaded = EdgeLightPrefs(ApplicationProvider.getApplicationContext())
        assertEquals(EdgeLightColorChoice.MINT, reloaded.state.value.uploadColor)
        assertEquals(EdgeLightColorChoice.BLUE, reloaded.state.value.messageColor)
        val raw = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences(EdgeLightPrefs.PREFS_NAME, Context.MODE_PRIVATE)
            .all
        assertTrue(raw.containsKey(EdgeLightPrefs.KEY_COLOR_UPLOADS))
        assertTrue(raw.containsKey(EdgeLightPrefs.KEY_COLOR_MESSAGES))
        assertEquals("MINT", raw[EdgeLightPrefs.KEY_COLOR_UPLOADS])
        assertEquals("BLUE", raw[EdgeLightPrefs.KEY_COLOR_MESSAGES])
        // Setting back to null removes the key so defaults stay clean.
        prefs.setMessageColor(null)
        assertNull(EdgeLightPrefs(ApplicationProvider.getApplicationContext()).state.value.messageColor)
    }
}
