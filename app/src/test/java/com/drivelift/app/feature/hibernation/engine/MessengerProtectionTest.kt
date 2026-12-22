package com.drivelift.app.feature.hibernation.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner report, 23 December 2026 PKT: WhatsApp was ticked for sleep; minutes read "7230m". */
class MessengerProtectionTest {
    @Test
    fun messengersAreNeverSleepCandidates() {
        assertTrue("com.whatsapp" in BackgroundDrainerScorer.ALWAYS_PROTECTED_PACKAGES)
        assertTrue("com.google.android.apps.messaging" in BackgroundDrainerScorer.ALWAYS_PROTECTED_PACKAGES)
        assertTrue("com.microsoft.office.outlook" in BackgroundDrainerScorer.ALWAYS_PROTECTED_PACKAGES)
    }

    @Test
    fun backgroundTimeReadsInHoursAndMinutes() {
        assertEquals("45 min", BackgroundDrainerScorer.formatBackgroundTime(45 * 60_000L))
        assertEquals("2 h", BackgroundDrainerScorer.formatBackgroundTime(120 * 60_000L))
        assertEquals("120 h 30 min", BackgroundDrainerScorer.formatBackgroundTime(7230 * 60_000L))
        assertEquals("1 min", BackgroundDrainerScorer.formatBackgroundTime(5_000L))
    }
}
