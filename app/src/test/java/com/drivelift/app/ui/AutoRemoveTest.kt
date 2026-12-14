package com.drivelift.app.ui

import com.drivelift.app.transfer.Notifications
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutoRemoveTest {
    @Test
    fun runsOnlyWhenSwitchedOnIdleInFrontAndNew() {
        assertTrue(shouldAutoRemove(enabled = true, resumed = true, idle = true, verified = 12, lastHandled = -1, busy = false))
        assertFalse(shouldAutoRemove(enabled = false, resumed = true, idle = true, verified = 12, lastHandled = -1, busy = false))
        assertFalse(shouldAutoRemove(enabled = true, resumed = false, idle = true, verified = 12, lastHandled = -1, busy = false))
        assertFalse(shouldAutoRemove(enabled = true, resumed = true, idle = false, verified = 12, lastHandled = -1, busy = false))
        assertFalse(shouldAutoRemove(enabled = true, resumed = true, idle = true, verified = 0, lastHandled = -1, busy = false))
        assertFalse(shouldAutoRemove(enabled = true, resumed = true, idle = true, verified = 12, lastHandled = -1, busy = true))
    }

    @Test
    fun aCancelledAndroidPromptIsNotShownAgainForTheSameBatch() {
        assertFalse(shouldAutoRemove(enabled = true, resumed = true, idle = true, verified = 12, lastHandled = 12, busy = false))
        assertTrue(shouldAutoRemove(enabled = true, resumed = true, idle = true, verified = 15, lastHandled = 12, busy = false))
    }

    @Test
    fun anUncheckablePassIsTriedAgainWithGrowingWaitsUpToALimit() {
        // Drive out of reach is not "done": auto-removal tries again later, a bounded number of times.
        assertEquals(30_000L, autoRemoveRetryWait(1))
        assertEquals(60_000L, autoRemoveRetryWait(2))
        assertEquals(480_000L, autoRemoveRetryWait(AUTO_REMOVE_RETRIES))
        assertEquals(480_000L, autoRemoveRetryWait(20))
        assertTrue(AUTO_REMOVE_RETRIES in 1..10)
    }

    @Test
    fun warningSaysWhatHappensAndWhatStays() {
        assertTrue(AUTO_REMOVE_WARNING.contains("without asking you first"))
        assertTrue(AUTO_REMOVE_WARNING.contains("size and checksum"))
        assertTrue(AUTO_REMOVE_WARNING.contains("Android still shows its own confirmation"))
        assertTrue(autoRemoveVerifiedDescription(false).contains("Android still asks"))
        assertTrue(autoRemoveVerifiedDescription(true).contains("no prompt"))
    }

    @Test
    fun notificationTitleCountsTheFiles() {
        assertEquals("1 verified file removed from this phone", Notifications.autoRemovedTitle(1))
        assertEquals("12 verified files removed from this phone", Notifications.autoRemovedTitle(12))
    }
}
