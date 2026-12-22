package com.drivelift.app.feature.editor

import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for export resolution/fps gating, estimated file size, and island pill payloads. */
class EditorExportSpecTest {
    private val s = EditorTime.SECOND_US

    @Test
    fun fourKAndSixtyFpsAppearOnlyWhenSourceSupportsThem() {
        assertEquals(
            listOf(ExportResolution.P720, ExportResolution.P1080),
            EditorExportSpec.availableResolutions(1920, 1080),
        )
        assertEquals(
            listOf(ExportResolution.P720, ExportResolution.P1080, ExportResolution.P4K),
            EditorExportSpec.availableResolutions(3840, 2160),
        )
        assertEquals(
            listOf(ExportResolution.P720, ExportResolution.P1080, ExportResolution.P4K),
            EditorExportSpec.availableResolutions(2160, 3840),
        )
        assertEquals(listOf(30), EditorExportSpec.availableFrameRates(30f))
        assertEquals(listOf(30), EditorExportSpec.availableFrameRates(29.97f))
        assertEquals(listOf(30, 60), EditorExportSpec.availableFrameRates(60f))
        assertEquals(listOf(30, 60), EditorExportSpec.availableFrameRates(59.94f))
    }

    @Test
    fun estimatedSizeScalesWithDurationResolutionAndFps() {
        val s1080_30 = EditorExportSpec.estimatedSizeBytes(60 * s, ExportResolution.P1080, 30)
        val s1080_60 = EditorExportSpec.estimatedSizeBytes(60 * s, ExportResolution.P1080, 60)
        val s4k_30 = EditorExportSpec.estimatedSizeBytes(60 * s, ExportResolution.P4K, 30)
        assertTrue(s1080_60 > s1080_30)
        assertTrue(s4k_30 > s1080_30 * 3)
        assertTrue(EditorExportSpec.formatEstimatedSize(s1080_30).endsWith("est."))
        assertEquals("Unknown size", EditorExportSpec.formatEstimatedSize(0L))
    }

    @Test
    fun islandPayloadReusesDownloadPillAndHandlesStates() {
        val active = EditorExportManager.islandActivityFor(
            ActiveEditorExport("lecture.mp4", percent = 45, estimatedBytes = 100_000_000L),
            nowMs = 1000L,
        )
        assertEquals(CockpitLiveActivity.ID_EDITOR_EXPORT, active.id)
        assertEquals(0.45f, active.progressFraction!!, 0.001f)
        assertEquals(45_000_000L, active.download!!.bytesDone)
        assertEquals(CockpitLiveActivity.TransferState.ACTIVE, active.download!!.status)
        assertFalse(active.canStop)

        val done = EditorExportManager.islandActivityFor(
            ActiveEditorExport("lecture.mp4", percent = 100, estimatedBytes = 100_000_000L, state = CockpitLiveActivity.TransferState.FINISHED),
        )
        assertEquals(1f, done.progressFraction!!, 0.001f)
        assertFalse(done.canStop)
        assertEquals("Exported", done.subtitle)

        val failed = EditorExportManager.islandActivityFor(
            ActiveEditorExport("lecture.mp4", percent = 45, estimatedBytes = 100_000_000L, state = CockpitLiveActivity.TransferState.FAILED),
        )
        assertFalse(failed.canStop)
        assertEquals("Export failed", failed.subtitle)
        assertEquals(CockpitLiveActivity.TransferState.FAILED, failed.download!!.status)
    }

    @Test
    fun scaledOutputSizePreservesAspectNeverUpscalesAndStaysEven() {
        assertEquals(1920 to 1080, EditorExportSpec.scaledOutputSize(3840, 2160, 1080))
        assertEquals(1280 to 720, EditorExportSpec.scaledOutputSize(3840, 2160, 720))
        assertEquals(1080 to 1920, EditorExportSpec.scaledOutputSize(2160, 3840, 1080))
        assertEquals(1280 to 720, EditorExportSpec.scaledOutputSize(1280, 720, 1080))
        val odd = EditorExportSpec.scaledOutputSize(1081, 1921, 1080)
        assertEquals(0, odd.first % 2)
        assertEquals(0, odd.second % 2)
    }
}
