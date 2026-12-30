package com.drivelift.app.feature.cleaner.ui

import com.drivelift.app.feature.cleaner.cache.AutoClearProgress
import com.drivelift.app.feature.cleaner.engine.StorageCapacityBreakdown
import com.drivelift.app.ui.ShapeState
import org.junit.Assert.assertEquals
import org.junit.Test

/** The shape's state is worked out from the screen's state, so each moment has exactly one. */
class CleanerPhaseTest {
    private val measured = StorageCapacityBreakdown(
        totalDeviceBytes = 1_000L, freeDeviceBytes = 100L, safeUnneededBytes = 0L, hiddenCacheBytes = 0L, filesToReviewBytes = 0L,
    )
    private val junk = CleanerDashboardUiState(breakdown = measured.copy(hiddenCacheBytes = 50L))

    @Test
    fun aScanAndACleanFromStartToEnd() {
        assertEquals(CleanerPhase.READY, CleanerDashboardUiState().phase)
        assertEquals(CleanerPhase.SCANNING, CleanerDashboardUiState(isLoading = true).phase)
        assertEquals(CleanerPhase.FOUND, junk.phase)
        assertEquals(CleanerPhase.CLEANING, junk.copy(cleaningCount = 3).phase)
        assertEquals(CleanerPhase.CLEANING, junk.copy(autoProgressMessage = "Auto Mode").phase)
        assertEquals(CleanerPhase.CLEANING, junk.copy(autoClear = AutoClearProgress(1, 3, "A", 1, 0, 5L)).phase)
        assertEquals(CleanerPhase.FREED, junk.copy(celebrationReclaimedBytes = 50L, celebrationDeletedCount = 1).phase)
        assertEquals(CleanerPhase.CLEAN, CleanerDashboardUiState(breakdown = measured).phase)
    }

    @Test
    fun aCleanThatFreedNothingIsNotGreen() {
        val ended = junk.copy(celebrationReclaimedBytes = 0L, celebrationDeletedCount = 0)
        assertEquals(CleanerPhase.ENDED, ended.phase)
        assertEquals(ShapeState.CALM, ended.phase.shape)
    }

    @Test
    fun aFailedScanNeverSaysClean() {
        assertEquals(CleanerPhase.FAILED, CleanerDashboardUiState(errorMessage = "x").phase)
        assertEquals(CleanerPhase.FAILED, CleanerDashboardUiState(errorMessage = "x", breakdown = measured).phase)
        assertEquals(CleanerPhase.SCANNING, CleanerDashboardUiState(errorMessage = "x", isLoading = true).phase)
    }
}
