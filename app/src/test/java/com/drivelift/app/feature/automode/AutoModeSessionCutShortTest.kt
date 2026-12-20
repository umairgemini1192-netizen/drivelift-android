package com.drivelift.app.feature.automode

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Owner, preview.96 (20 December 2026): "Still same problem app shut down". With Auto Mode on,
 * Clean now closed DriveLift and the island as Auto Mode started. Android's NSD answers must
 * always find an executor that takes them, and a clean cut short must not repeat the same way.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutoModeSessionCutShortTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun nsdAnswersAfterALookEndedAreStillTakenAndAThrowingOneIsDropped() {
        // Many looks one after another, as the pairing watch and each Auto Mode run do.
        repeat(20) { NsdCallbackExecutor.execute { } }
        // An answer that throws is dropped here, never on Android's NSD thread.
        NsdCallbackExecutor.execute { throw IllegalStateException("late answer") }
        val ran = CountDownLatch(1)
        NsdCallbackExecutor.execute { ran.countDown() }
        assertTrue(ran.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun aSessionCutShortIsReportedOnceWithTheRecordedProblem() {
        File(context.filesDir, "auto-mode-last-problem.txt").writeText(
            "RejectedExecutionException: Task rejected\nthread=NsdManager contained=false at=1\n",
        )
        AutoModeCrashGuard.noteInterruptedSession(context)
        assertEquals(
            "DriveLift closed during the last Auto Mode clean (RejectedExecutionException: Task rejected). This clean used one-tap steps instead of Auto Mode.",
            AutoModeCrashGuard.takeInterruptedSession(context),
        )
        // Once only: the clean after that uses Auto Mode again.
        assertNull(AutoModeCrashGuard.takeInterruptedSession(context))
    }

    @Test
    fun aLaunchAfterACleanSessionFindsNothing() {
        File(context.filesDir, "auto-mode-session-interrupted").delete()
        assertNull(AutoModeCrashGuard.takeInterruptedSession(context))
    }
}
