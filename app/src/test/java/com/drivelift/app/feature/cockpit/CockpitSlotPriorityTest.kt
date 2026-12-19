package com.drivelift.app.feature.cockpit

import com.drivelift.app.feature.cockpit.activities.CallState
import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.feature.cockpit.activities.CockpitStateCoordinator
import com.drivelift.app.feature.cockpit.activities.MapsTurnDirection
import com.drivelift.app.feature.cockpit.data.CockpitPrefsState
import com.drivelift.app.feature.cockpit.overlay.CockpitOverlayService
import com.drivelift.app.feature.cockpit.ui.collapsedIslandPrimary
import com.drivelift.app.feature.cockpit.ui.collapsedIslandSecondary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CockpitSlotPriorityTest {

    private val callActivity = CockpitLiveActivity.CallActivity(
        id = "call_1",
        callerName = "Amina Khan",
        sourceLabel = "WhatsApp Audio",
        isVideo = false,
        state = CallState.ONGOING,
        startedAtMs = 1_000L,
        packageName = "com.whatsapp",
        notificationKey = "notif_call_1",
        updatedAtMs = 50L,
    )

    private val recordingActivity = CockpitLiveActivity.ScreenRecordingActivity(
        id = "screenrec_1",
        startedAtMs = 2_000L,
        notificationKey = "notif_rec_1",
        updatedAtMs = 60L,
    )

    private val dropActivity = CockpitLiveActivity.TransferActivity(
        id = CockpitLiveActivity.ID_DESKTOP_DROP,
        title = "Desktop Drop",
        subtitle = "1 active",
        speedText = "58 MB/s",
        progressFraction = 0.5f,
        isDesktopDrop = true,
        canStop = true,
        updatedAtMs = 100L,
    )

    private val timerActivity = CockpitLiveActivity.TimerRecordingActivity(
        id = "timer_1",
        label = "Kitchen Timer",
        timeText = "04:12",
        isRecording = false,
        packageName = "com.google.android.deskclock",
        notificationKey = "notif_timer_1",
        updatedAtMs = 200L,
    )

    private val mapsActivity = CockpitLiveActivity.MapsNavActivity(
        id = CockpitLiveActivity.ID_MAPS,
        maneuverText = "Turn right onto Main St",
        distanceText = "350 m",
        etaText = "12 min",
        turnDirection = MapsTurnDirection.RIGHT,
        notificationKey = "notif_maps",
        updatedAtMs = 300L,
    )

    private val mediaActivity = CockpitLiveActivity.MediaActivity(
        id = "media_1",
        title = "Evening Drive",
        artist = "Night Radio",
        packageName = "com.example.music",
        notificationKey = "notif_media_1",
        updatedAtMs = 350L,
    )

    private val whatsappActivity = CockpitLiveActivity.WhatsAppAlertActivity(
        id = "wa_1",
        senderName = "Amina",
        messageSnippet = "On my way now",
        notificationKey = "notif_wa_1",
        canInlineReply = true,
        updatedAtMs = 400L,
    )

    @Test
    fun emptyCoordinatorDefaultsToIdleWithNoSecondaryBubble() {
        val coordinator = CockpitStateCoordinator()
        val state = coordinator.slotState.value
        assertTrue(state.primary is CockpitLiveActivity.IdleQuickDockActivity)
        assertNull(state.secondary)
        assertTrue(state.visibleQueue.isEmpty())
        assertEquals(0, state.activeIndex)
    }

    @Test
    fun priorityConstantsAreCallThenRecordingThenNavigationThenTransferThenTimerThenMedia() {
        assertEquals(0, callActivity.priority)
        assertEquals(1, recordingActivity.priority)
        assertEquals(2, mapsActivity.priority)
        assertEquals(3, dropActivity.priority)
        assertEquals(4, timerActivity.priority)
        assertEquals(5, mediaActivity.priority)
        assertTrue(whatsappActivity.priority > mediaActivity.priority)
    }

    @Test
    fun queueIsSortedByPriorityWhateverTheArrivalOrder() {
        val coordinator = CockpitStateCoordinator()
        listOf(whatsappActivity, mediaActivity, timerActivity, dropActivity, mapsActivity, recordingActivity, callActivity)
            .forEach(coordinator::upsertActivity)

        val state = coordinator.slotState.value
        assertEquals(
            listOf(
                callActivity.id,
                recordingActivity.id,
                mapsActivity.id,
                dropActivity.id,
                timerActivity.id,
                mediaActivity.id,
                whatsappActivity.id,
            ),
            state.visibleQueue.map { it.id },
        )
        assertEquals(callActivity.id, state.primary.id)
        assertEquals(recordingActivity.id, state.secondary?.id)
        assertEquals(0, state.activeIndex)
    }

    @Test
    fun swipeLeftAndRightWrapAroundTheQueueAndReportTheDirection() {
        val coordinator = CockpitStateCoordinator()
        coordinator.upsertActivity(timerActivity)
        coordinator.upsertActivity(mapsActivity)
        coordinator.upsertActivity(whatsappActivity)
        // Queue by priority: Maps, Timer, WhatsApp.

        coordinator.cycleNext()
        var state = coordinator.slotState.value
        assertEquals(timerActivity.id, state.primary.id)
        assertEquals(whatsappActivity.id, state.secondary?.id)
        assertEquals(1, state.activeIndex)
        assertEquals(1, state.swapDirection)

        coordinator.cycleNext()
        state = coordinator.slotState.value
        assertEquals(whatsappActivity.id, state.primary.id)
        assertEquals(mapsActivity.id, state.secondary?.id)
        assertEquals(2, state.activeIndex)

        // After the last activity comes the island's default view (owner report, 19 December
        // 2026), with no satellite bubble, and the activities stay in the queue.
        coordinator.cycleNext()
        state = coordinator.slotState.value
        assertTrue(state.primary is CockpitLiveActivity.IdleQuickDockActivity)
        assertNull(state.secondary)
        assertEquals(3, state.activeIndex)
        assertEquals(4, state.pageCount)
        assertEquals(3, state.visibleQueue.size)

        // Swipe left on the default view wraps to the first activity.
        coordinator.cycleNext()
        state = coordinator.slotState.value
        assertEquals(mapsActivity.id, state.primary.id)
        assertEquals(0, state.activeIndex)

        // Swipe right on the first activity wraps to the default view, then the last activity.
        coordinator.cyclePrevious()
        state = coordinator.slotState.value
        assertTrue(state.primary is CockpitLiveActivity.IdleQuickDockActivity)
        assertEquals(-1, state.swapDirection)
        coordinator.cyclePrevious()
        state = coordinator.slotState.value
        assertEquals(whatsappActivity.id, state.primary.id)
        assertEquals(2, state.activeIndex)
        assertEquals(-1, state.swapDirection)

        // Any other change reports no swap direction.
        coordinator.setExpanded(true)
        assertEquals(0, coordinator.slotState.value.swapDirection)
    }

    @Test
    fun swipingAwayFromARingingCallDoesNothing() {
        val coordinator = CockpitStateCoordinator()
        coordinator.upsertActivity(callActivity.copy(state = CallState.INCOMING))
        assertEquals(1, coordinator.slotState.value.pageCount)
        coordinator.cycleNext()
        coordinator.cyclePrevious()
        val state = coordinator.slotState.value
        assertEquals(callActivity.id, state.primary.id)
        assertNull(state.secondary)
        assertEquals(0, state.swapDirection)
    }

    /**
     * Owner report, 19 December 2026 on preview.90: while the phone recorded its screen the island
     * showed only the recorder's dot and stop box, and a swipe no longer brought back the default
     * view (signal, readout and speeds). One swipe reaches it and the next one goes back.
     */
    @Test
    fun whileRecordingASwipeReachesTheDefaultViewAndTheNextOneGoesBack() {
        val coordinator = CockpitStateCoordinator()
        coordinator.upsertActivity(recordingActivity)
        var state = coordinator.slotState.value
        assertEquals(recordingActivity.id, state.primary.id)
        assertEquals(2, state.pageCount)

        coordinator.cycleNext()
        state = coordinator.slotState.value
        assertTrue(state.primary is CockpitLiveActivity.IdleQuickDockActivity)
        assertTrue(collapsedIslandPrimary(state) is CockpitLiveActivity.IdleQuickDockActivity)
        assertNull(state.secondary)
        assertEquals(1, state.activeIndex)
        assertEquals(1, state.swapDirection)
        // The recording is still known, so the pill keeps clear of the recorder's timer.
        assertEquals(listOf(recordingActivity.id), state.visibleQueue.map { it.id })

        // A timer update while on the default view does not pull the island away from it.
        coordinator.upsertActivity(recordingActivity.copy(updatedAtMs = 61L))
        assertTrue(coordinator.slotState.value.primary is CockpitLiveActivity.IdleQuickDockActivity)

        coordinator.cycleNext()
        state = coordinator.slotState.value
        assertEquals(recordingActivity.id, state.primary.id)
        assertEquals(0, state.activeIndex)

        // Swiping the other way works too.
        coordinator.cyclePrevious()
        assertTrue(coordinator.slotState.value.primary is CockpitLiveActivity.IdleQuickDockActivity)
    }

    @Test
    fun aCallDuringTheDefaultViewTakesFocusAndTheDefaultViewReturnsWhenItEnds() {
        val coordinator = CockpitStateCoordinator()
        coordinator.upsertActivity(recordingActivity)
        coordinator.cycleNext()
        assertTrue(coordinator.slotState.value.primary is CockpitLiveActivity.IdleQuickDockActivity)

        coordinator.upsertActivity(callActivity)
        assertEquals(callActivity.id, coordinator.slotState.value.primary.id)

        coordinator.removeByNotificationKey("notif_call_1")
        assertTrue(coordinator.slotState.value.primary is CockpitLiveActivity.IdleQuickDockActivity)
    }

    @Test
    fun withMediaInTheQueueNoExtraDefaultPageIsAdded() {
        val coordinator = CockpitStateCoordinator()
        coordinator.upsertActivity(recordingActivity)
        coordinator.upsertActivity(mediaActivity)
        val state = coordinator.slotState.value
        // The media page already shows the default figures on the collapsed island.
        assertEquals(2, state.pageCount)
        coordinator.cycleNext()
        assertTrue(collapsedIslandPrimary(coordinator.slotState.value) is CockpitLiveActivity.IdleQuickDockActivity)
    }

    @Test
    fun tappingTheSatelliteSwapsItIntoThePrimarySlotWithoutExpanding() {
        val coordinator = CockpitStateCoordinator()
        coordinator.upsertActivity(callActivity)
        coordinator.upsertActivity(recordingActivity)

        val satellite = coordinator.slotState.value.secondary!!
        assertEquals(recordingActivity.id, satellite.id)
        coordinator.focusActivity(satellite.id)

        val state = coordinator.slotState.value
        assertEquals(recordingActivity.id, state.primary.id)
        assertEquals(callActivity.id, state.secondary?.id)
        assertFalse(state.isExpanded)
        assertEquals(1, state.swapDirection)
    }

    @Test
    fun higherPriorityArrivalTakesFocusAndTheUsersChoiceIsRestoredWhenItEnds() {
        val coordinator = CockpitStateCoordinator()
        coordinator.upsertActivity(dropActivity)
        coordinator.upsertActivity(timerActivity)
        coordinator.upsertActivity(whatsappActivity)
        coordinator.cycleNext()
        assertEquals(timerActivity.id, coordinator.slotState.value.primary.id)

        // An incoming call outranks everything and takes the primary slot.
        coordinator.upsertActivity(callActivity.copy(state = CallState.ONGOING))
        assertEquals(callActivity.id, coordinator.slotState.value.primary.id)

        // When the call ends, the Timer the user was looking at comes back, not the Transfer.
        coordinator.removeByNotificationKey("notif_call_1")
        val state = coordinator.slotState.value
        assertEquals(timerActivity.id, state.primary.id)
        assertEquals(1, state.activeIndex)
    }

    @Test
    fun withoutAManualChoiceTheQueueFallsBackToPriorityWhenTheNewcomerEnds() {
        val coordinator = CockpitStateCoordinator()
        coordinator.upsertActivity(dropActivity)
        coordinator.upsertActivity(timerActivity)
        coordinator.upsertActivity(recordingActivity)
        assertEquals(recordingActivity.id, coordinator.slotState.value.primary.id)

        coordinator.removeByNotificationKey("notif_rec_1")
        assertEquals(dropActivity.id, coordinator.slotState.value.primary.id)
    }

    @Test
    fun incomingCallExpandsTheIslandAndCollapsesWhenConnectedOrEnded() {
        val coordinator = CockpitStateCoordinator()
        coordinator.upsertActivity(timerActivity)
        val ringing = callActivity.copy(state = CallState.INCOMING)

        coordinator.upsertActivity(ringing)
        assertTrue(coordinator.slotState.value.isExpanded)
        assertEquals(ringing.id, coordinator.slotState.value.primary.id)

        // Answering turns the same call into an ongoing one and the island returns to a pill.
        coordinator.upsertActivity(ringing.copy(state = CallState.ONGOING))
        assertFalse(coordinator.slotState.value.isExpanded)
        assertEquals(callActivity.id, coordinator.slotState.value.primary.id)

        // A ringing call that is declined collapses the island too.
        val second = ringing.copy(id = "call_2", notificationKey = "notif_call_2")
        coordinator.upsertActivity(second)
        assertTrue(coordinator.slotState.value.isExpanded)
        coordinator.removeByNotificationKey("notif_call_2")
        assertFalse(coordinator.slotState.value.isExpanded)
    }

    @Test
    fun softDismissHidesWithoutDestroyingSourceAndRestoreBringsItBack() {
        val coordinator = CockpitStateCoordinator()
        coordinator.upsertActivity(dropActivity)
        coordinator.upsertActivity(whatsappActivity)

        coordinator.softDismiss(dropActivity.id)
        var state = coordinator.slotState.value
        assertEquals(whatsappActivity.id, state.primary.id)
        assertNull(state.secondary)
        assertEquals(1, state.dismissedCount)

        coordinator.restoreDismissed(dropActivity.id)
        state = coordinator.slotState.value
        assertEquals(dropActivity.id, state.primary.id)
        assertEquals(whatsappActivity.id, state.secondary?.id)
        assertEquals(0, state.dismissedCount)
    }

    @Test
    fun categoryTogglesHideAndRestoreWithoutDroppingUnderlyingState() {
        val coordinator = CockpitStateCoordinator()
        coordinator.upsertActivity(mapsActivity)
        coordinator.upsertActivity(whatsappActivity)

        coordinator.applyPrefs(CockpitPrefsState(mapsEnabled = false))
        var state = coordinator.slotState.value
        assertEquals(whatsappActivity.id, state.primary.id)
        assertNull(state.secondary)

        coordinator.applyPrefs(CockpitPrefsState(mapsEnabled = true))
        state = coordinator.slotState.value
        assertEquals(mapsActivity.id, state.primary.id)
        assertEquals(whatsappActivity.id, state.secondary?.id)

        coordinator.removeByNotificationKey("notif_maps")
        state = coordinator.slotState.value
        assertEquals(whatsappActivity.id, state.primary.id)
        assertNull(state.secondary)
    }

    @Test
    fun disablingDynamicIslandBlocksOverlayMountOnIncomingNotifications() {
        val coordinator = CockpitStateCoordinator()
        coordinator.upsertActivity(whatsappActivity)

        assertFalse(
            CockpitOverlayService.shouldMountFallbackOverlay(
                masterEnabled = false,
                hasOverlayPermission = true,
                accessibilityOverlayActive = false,
            ),
        )
        assertFalse(
            CockpitOverlayService.shouldMountFallbackOverlay(
                masterEnabled = true,
                hasOverlayPermission = true,
                accessibilityOverlayActive = true,
            ),
        )
        assertTrue(
            CockpitOverlayService.shouldMountFallbackOverlay(
                masterEnabled = true,
                hasOverlayPermission = true,
                accessibilityOverlayActive = false,
            ),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun transientEmptyStateEmissionIsDebounced500msAndIgnoredWhenActivityReturns() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val coordinator = CockpitStateCoordinator(
            scope = scope,
            emptyStateDebounceMs = CockpitStateCoordinator.EMPTY_STATE_DEBOUNCE_MS,
        )

        coordinator.upsertActivity(mapsActivity)
        coordinator.setExpanded(true)
        assertEquals(mapsActivity.id, coordinator.slotState.value.primary.id)
        assertTrue(coordinator.slotState.value.isExpanded)

        // Notification momentarily removed during an update: must NOT drop to empty before 500ms.
        coordinator.removeByNotificationKey("notif_maps")
        scope.advanceTimeBy(300L)
        scope.runCurrent()
        assertEquals(mapsActivity.id, coordinator.slotState.value.primary.id)
        assertTrue(coordinator.slotState.value.isExpanded)
        assertTrue(coordinator.hasPendingEmptyDebounceForTest())

        // Activity re-emits within 500ms: debounce cancels and Island stays open without glitch.
        coordinator.upsertActivity(mapsActivity.copy(distanceText = "200 m"))
        scope.advanceTimeBy(1_000L)
        scope.runCurrent()
        assertEquals(mapsActivity.id, coordinator.slotState.value.primary.id)
        assertFalse(coordinator.hasPendingEmptyDebounceForTest())

        // Genuine removal lasting >= 500ms cleanly commits empty/idle state.
        coordinator.removeByNotificationKey("notif_maps")
        scope.advanceTimeBy(500L)
        scope.runCurrent()
        assertTrue(coordinator.slotState.value.primary is CockpitLiveActivity.IdleQuickDockActivity)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun pendingAutoCollapseTimerIsCancelledOnTouchExpansionOrStateUpdate() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val coordinator = CockpitStateCoordinator(scope = scope)

        coordinator.upsertActivity(timerActivity)
        coordinator.setExpanded(true)

        // Touch cancels pending auto-collapse.
        coordinator.scheduleAutoCollapse(3_000L)
        assertTrue(coordinator.hasPendingAutoCollapseForTest())
        coordinator.onUserInteraction()
        assertFalse(coordinator.hasPendingAutoCollapseForTest())
        scope.advanceTimeBy(5_000L)
        scope.runCurrent()
        assertTrue(coordinator.slotState.value.isExpanded)

        // New state update cancels pending auto-collapse.
        coordinator.scheduleAutoCollapse(3_000L)
        assertTrue(coordinator.hasPendingAutoCollapseForTest())
        coordinator.upsertActivity(timerActivity.copy(timeText = "04:11"))
        assertFalse(coordinator.hasPendingAutoCollapseForTest())
        scope.advanceTimeBy(5_000L)
        scope.runCurrent()
        assertTrue(coordinator.slotState.value.isExpanded)

        // Re-expanding cancels pending auto-collapse.
        coordinator.scheduleAutoCollapse(3_000L)
        coordinator.setExpanded(true)
        assertFalse(coordinator.hasPendingAutoCollapseForTest())
        scope.advanceTimeBy(5_000L)
        scope.runCurrent()
        assertTrue(coordinator.slotState.value.isExpanded)

        // Uninterrupted timer collapses cleanly.
        coordinator.scheduleAutoCollapse(3_000L)
        scope.advanceTimeBy(3_000L)
        scope.runCurrent()
        assertFalse(coordinator.slotState.value.isExpanded)
    }

    /**
     * Owner request, 19 December 2026 (preview.87): playing media hid the island's figures, so the
     * collapsed island shows the analytics instead, while the focus (and so the expanded card) stays
     * on the media for its controls.
     */
    @Test
    fun playingMediaNeverTakesTheCollapsedIsland() {
        val coordinator = CockpitStateCoordinator()
        coordinator.upsertActivity(mediaActivity)
        val alone = coordinator.slotState.value
        assertTrue(alone.primary is CockpitLiveActivity.MediaActivity)
        assertTrue(collapsedIslandPrimary(alone) is CockpitLiveActivity.IdleQuickDockActivity)
        assertNull(collapsedIslandSecondary(alone))

        coordinator.upsertActivity(dropActivity)
        val withTransfer = coordinator.slotState.value
        assertEquals(dropActivity.id, collapsedIslandPrimary(withTransfer).id)
        assertTrue(withTransfer.secondary is CockpitLiveActivity.MediaActivity)
        assertNull("media gets no satellite bubble", collapsedIslandSecondary(withTransfer))

        coordinator.removeActivity(dropActivity.id)
        coordinator.upsertActivity(whatsappActivity)
        val withChat = coordinator.slotState.value
        assertTrue(withChat.primary is CockpitLiveActivity.MediaActivity)
        assertTrue(collapsedIslandPrimary(withChat) is CockpitLiveActivity.IdleQuickDockActivity)
        assertEquals(whatsappActivity.id, collapsedIslandSecondary(withChat)?.id)
    }
}
