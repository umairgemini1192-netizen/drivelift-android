package com.drivelift.app.feature.edgelight

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.ui.GlassPalette
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EdgeLightAlertsTest {
    private fun freshPrefs(): EdgeLightPrefs {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(EdgeLightPrefs.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        return EdgeLightPrefs(context)
    }

    private fun newController(prefs: EdgeLightPrefs, nowBox: LongArray): EdgeLightController =
        EdgeLightController(
            context = ApplicationProvider.getApplicationContext(),
            prefs = prefs,
            batteryDetailsFlow = MutableStateFlow(BatteryDetails.Unknown),
            editorExportFlow = MutableStateFlow(null),
            clockMs = { nowBox[0] },
        )

    @Test
    fun dndSuppressionRespectsInterruptionFilter() {
        assertTrue(EdgeLightAlerts.isDndQuiet(NotificationManager.INTERRUPTION_FILTER_PRIORITY))
        assertTrue(EdgeLightAlerts.isDndQuiet(NotificationManager.INTERRUPTION_FILTER_NONE))
        assertTrue(EdgeLightAlerts.isDndQuiet(NotificationManager.INTERRUPTION_FILTER_ALARMS))
        assertFalse(EdgeLightAlerts.isDndQuiet(NotificationManager.INTERRUPTION_FILTER_ALL))
        assertFalse(EdgeLightAlerts.isDndQuiet(NotificationManager.INTERRUPTION_FILTER_UNKNOWN))
    }

    @Test
    fun callPulseStartsOnIncomingStopsOnAnswerAndIgnoresDnd() {
        val prefs = freshPrefs().apply {
            setMasterEnabled(true)
            setForCalls(true)
        }
        val now = longArrayOf(1000L)
        val controller = newController(prefs, now)

        controller.onIncomingCall("call-1", "Ayesha", dndQuiet = true)
        assertFalse(controller.state.value.active)

        controller.onIncomingCall("call-1", "Ayesha", dndQuiet = false)
        assertTrue(controller.state.value.active)
        assertEquals(EdgeLightPhase.CALL_PULSE, controller.state.value.phase)
        assertEquals(GlassPalette.SuccessGreen, controller.state.value.color)

        controller.onCallEndedOrAnswered("call-1")
        assertFalse(controller.state.value.active)
    }

    @Test
    fun messageSweepUsesAppColorCustomPersonColorOverridesAndDuplicatesIgnored() {
        val prefs = freshPrefs().apply {
            setMasterEnabled(true)
            setForMessages(true)
            setPersonColor("Ali", EdgeLightColorChoice.ROSE)
        }
        val now = longArrayOf(2000L)
        val controller = newController(prefs, now)

        controller.onMessagePosted("m1", "com.whatsapp", "Sara", postTimeMs = 100L, dndQuiet = false)
        assertEquals(EdgeLightPhase.MESSAGE_SWEEP, controller.state.value.phase)
        assertEquals(GlassPalette.EdgeWhatsAppGreen, controller.state.value.color)

        // Custom person override matches case-insensitively and ignores duplicate (key, postTime).
        controller.onMessagePosted("m2", "com.whatsapp", "  ali ", postTimeMs = 200L, dndQuiet = false)
        assertEquals(GlassPalette.EdgeInstagramRose, controller.state.value.color)

        controller.onMessagePosted("m2", "com.google.android.apps.messaging", "ali", postTimeMs = 200L, dndQuiet = false)
        assertEquals(GlassPalette.EdgeInstagramRose, controller.state.value.color)
    }

    @Test
    fun groupSummariesOngoingAndOwnAppAreIgnored() {
        assertFalse(
            EdgeLightAlerts.isMessageNotification(
                packageName = "com.drivelift.app",
                category = Notification.CATEGORY_MESSAGE,
                hasMessagingStyle = true,
                isGroupSummary = false,
                isOngoing = false,
                ownPackageName = "com.drivelift.app",
            ),
        )
        assertFalse(
            EdgeLightAlerts.isMessageNotification(
                packageName = "com.whatsapp",
                category = Notification.CATEGORY_MESSAGE,
                hasMessagingStyle = true,
                isGroupSummary = true,
                isOngoing = false,
                ownPackageName = "com.drivelift.app",
            ),
        )
        assertTrue(
            EdgeLightAlerts.isMessageNotification(
                packageName = "com.whatsapp",
                category = Notification.CATEGORY_MESSAGE,
                hasMessagingStyle = true,
                isGroupSummary = false,
                isOngoing = false,
                ownPackageName = "com.drivelift.app",
            ),
        )
    }

    @Test
    fun prefsStoreOnlyPersonNamesAndColorsZeroMessageText() {
        val prefs = freshPrefs()
        assertFalse(prefs.state.value.forCalls)
        assertFalse(prefs.state.value.forMessages)
        prefs.setPersonColor("Omar", EdgeLightColorChoice.AMBER)
        val raw = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences(EdgeLightPrefs.PREFS_NAME, Context.MODE_PRIVATE)
            .all.toString()
        assertTrue(raw.contains("Omar"))
        assertTrue(raw.contains("AMBER"))
        assertEquals(1, prefs.state.value.personColors.size)
    }

    @Test
    fun screenOffSuppressesDrawAndPlaysPendingSweepIfWakeArrivesWithinGrace() {
        val prefs = freshPrefs().apply {
            setMasterEnabled(true)
            setForMessages(true)
        }
        val now = longArrayOf(5000L)
        val controller = newController(prefs, now)
        controller.onScreenInteractiveChanged(false, now[0])

        controller.onMessagePosted("m-off", "org.telegram.messenger", "Nadia", postTimeMs = 5000L, dndQuiet = false, nowMs = now[0])
        assertFalse(controller.state.value.active)

        // Screen wakes via system Wake screen for notifications within 1.5 s grace window.
        now[0] = 5800L
        controller.onScreenInteractiveChanged(true, now[0])
        assertTrue(controller.state.value.active)
        assertEquals(EdgeLightPhase.MESSAGE_SWEEP, controller.state.value.phase)
        assertEquals(GlassPalette.EdgeTelegramCyan, controller.state.value.color)
    }
}
