package com.drivelift.app.feature.hibernation.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner report, 23 December 2026 PKT: WhatsApp protected by default, removable by the owner; minutes read "7230m". */
class MessengerProtectionTest {
    private val whatsApp = AppUsageSnapshot(
        packageName = "com.whatsapp",
        appLabel = "WhatsApp",
        isSystemApp = false,
        backgroundTimeMs = 30 * 60_000L,
        lastTimeUsedMs = 1_000L,
        standbyBucket = StandbyBucket.ACTIVE,
        isRunningInBackground = true,
    )

    @Test
    fun messengersAreProtectedByDefaultAndRemovable() {
        assertTrue("com.whatsapp" in BackgroundDrainerScorer.DEFAULT_MESSENGER_PACKAGES)
        assertTrue("com.google.android.apps.messaging" in BackgroundDrainerScorer.DEFAULT_MESSENGER_PACKAGES)
        assertTrue("com.microsoft.office.outlook" in BackgroundDrainerScorer.DEFAULT_MESSENGER_PACKAGES)

        // Not immutable: owner can remove a messenger from the protected list.
        assertFalse("com.whatsapp" in BackgroundDrainerScorer.ALWAYS_PROTECTED_PACKAGES)
        assertTrue("com.drivelift.app" in BackgroundDrainerScorer.ALWAYS_PROTECTED_PACKAGES)
        assertFalse(ProtectedAppRule("com.whatsapp", ProtectionReason.MESSENGER, "WhatsApp").immutable)

        val scorer = BackgroundDrainerScorer()
        assertEquals(ProtectionReason.MESSENGER, scorer.protectionReasonFor(whatsApp))
        assertTrue(scorer.rankCandidates(listOf(whatsApp), nowMs = 2_000L).isEmpty())

        // Once removed by the owner, it becomes eligible for sleep scoring and commands.
        val removed = setOf("com.whatsapp")
        assertNull(scorer.protectionReasonFor(whatsApp, unprotectedMessengers = removed))
        assertEquals(1, scorer.rankCandidates(listOf(whatsApp), nowMs = 2_000L, unprotectedMessengers = removed).size)

        assertTrue(
            HibernationCommandBuilder.buildSleepSequence("com.whatsapp", protectedPackages = emptySet()).isNotEmpty(),
        )
        val blocked = runCatching {
            HibernationCommandBuilder.buildSleepSequence("com.whatsapp", protectedPackages = setOf("com.whatsapp"))
        }
        assertTrue(blocked.isFailure)
    }

    @Test
    fun backgroundTimeReadsInHoursAndMinutes() {
        assertEquals("45 min", BackgroundDrainerScorer.formatBackgroundTime(45 * 60_000L))
        assertEquals("2 h", BackgroundDrainerScorer.formatBackgroundTime(120 * 60_000L))
        assertEquals("120 h 30 min", BackgroundDrainerScorer.formatBackgroundTime(7230 * 60_000L))
        assertEquals("1 min", BackgroundDrainerScorer.formatBackgroundTime(5_000L))
    }
}
