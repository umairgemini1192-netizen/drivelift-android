package com.drivelift.app.feature.cockpit

import com.drivelift.app.feature.cockpit.ui.CollapsedAlertArrangement
import com.drivelift.app.feature.cockpit.ui.collapsedAlertArrangement
import com.drivelift.app.feature.cockpit.ui.collapsedAlertFits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The collapsed alert keeps one line when it fits and stacks the detail under the title when not. */
class CollapsedAlertArrangementTest {

    private fun pick(max: Int, title: Int, detail: Int) = collapsedAlertArrangement(
        maxWidthPx = max,
        iconPx = 18,
        iconGapPx = 6,
        detailGapPx = 8,
        titlePx = title,
        detailPx = detail,
    )

    @Test
    fun oneLineWhenEverythingFits() {
        // 18 + 6 + 60 + 8 + 22 = 114
        assertEquals(CollapsedAlertArrangement.ONE_LINE, pick(max = 114, title = 60, detail = 22))
        assertEquals(CollapsedAlertArrangement.ONE_LINE, pick(max = 200, title = 60, detail = 22))
    }

    @Test
    fun stacksTheDetailUnderTheTitleBesideASatellite() {
        // Narrow pill beside a call: one line needs 114, stacked needs 18 + 6 + 60 = 84.
        assertEquals(CollapsedAlertArrangement.STACKED, pick(max = 92, title = 60, detail = 22))
    }

    @Test
    fun leavesTheIconOutOnlyWhenTheStackedTitleStillDoesNotFit() {
        // Stacked with icon needs 18 + 6 + 72 = 96 > 92.
        assertEquals(CollapsedAlertArrangement.STACKED_NO_ICON, pick(max = 92, title = 72, detail = 22))
    }

    @Test
    fun keepsOneLineWhenTwoLinesWouldNotFitThePillHeight() {
        val pick = collapsedAlertArrangement(
            maxWidthPx = 92,
            iconPx = 18,
            iconGapPx = 6,
            detailGapPx = 8,
            titlePx = 60,
            detailPx = 22,
            stackedHeightPx = 80,
            maxHeightPx = 72,
        )
        assertEquals(CollapsedAlertArrangement.ONE_LINE, pick)
    }

    @Test
    fun noDetailNeedsNoDetailGap() {
        // 18 + 6 + 68 = 92, no detail, so no gap is reserved for it.
        assertEquals(CollapsedAlertArrangement.ONE_LINE, pick(max = 92, title = 68, detail = 0))
    }

    private fun fits(max: Int, title: Int, detail: Int, stackedHeight: Int, maxHeight: Int = 72) = collapsedAlertFits(
        maxWidthPx = max,
        iconPx = 36,
        iconGapPx = 12,
        detailGapPx = 16,
        titlePx = title,
        detailPx = detail,
        stackedHeightPx = stackedHeight,
        maxHeightPx = maxHeight,
    )

    @Test
    fun fitsWhenOneLineOrStackedFits() {
        // Standard text beside a satellite (CircleCI job 43): "Battery low" 134 px, 15% about 44 px.
        assertTrue(fits(max = 184, title = 134, detail = 44, stackedHeight = 64))
        // Full width at large text: one line fits.
        assertTrue(fits(max = 408, title = 201, detail = 66, stackedHeight = 96))
    }

    @Test
    fun doesNotFitAtLargeTextBesideASatellite() {
        // Large text beside a satellite (CircleCI job 44): too wide for one line, too tall to stack.
        assertFalse(fits(max = 184, title = 201, detail = 66, stackedHeight = 96))
    }
}
