package com.drivelift.app.feature.cockpit

import com.drivelift.app.feature.cockpit.ui.CollapsedAlertArrangement
import com.drivelift.app.feature.cockpit.ui.collapsedAlertArrangement
import org.junit.Assert.assertEquals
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
}
