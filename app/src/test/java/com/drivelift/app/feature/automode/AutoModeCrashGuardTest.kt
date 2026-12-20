package com.drivelift.app.feature.automode

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Owner, preview.94: "When i tap finish app shut down even island". An exception thrown on the
 * connection library's own threads must not end DriveLift; every other crash still goes to
 * Android as before.
 */
class AutoModeCrashGuardTest {

    private fun thrownAt(className: String, error: Throwable = IOException("socket closed")): Throwable = error.apply {
        stackTrace = arrayOf(
            StackTraceElement(className, "run", "X.java", 10),
            StackTraceElement("java.lang.Thread", "run", "Thread.java", 1),
        )
    }

    @Test
    fun aBackgroundErrorFromTheAdbLibraryOrConscryptOrAutoModeIsKept() {
        assertTrue(AutoModeCrashGuard.shouldContain(false, thrownAt("io.github.muntashirakon.adb.AdbConnection")))
        assertTrue(AutoModeCrashGuard.shouldContain(false, thrownAt("org.conscrypt.ConscryptEngineSocket")))
        assertTrue(AutoModeCrashGuard.shouldContain(false, thrownAt("com.drivelift.app.feature.automode.LibAdbTransport")))
    }

    @Test
    fun aCauseThroughTheLibraryCountsToo() {
        val wrapped = thrownAt("java.util.concurrent.FutureTask", RuntimeException("wrapped", thrownAt("org.conscrypt.NativeSsl")))
        assertTrue(AutoModeCrashGuard.shouldContain(false, wrapped))
    }

    @Test
    fun theMainThreadOtherCodeAndMemoryErrorsStillGoToAndroid() {
        assertFalse(AutoModeCrashGuard.shouldContain(true, thrownAt("io.github.muntashirakon.adb.AdbConnection")))
        assertFalse(AutoModeCrashGuard.shouldContain(false, thrownAt("com.drivelift.app.ui.AppViewModel")))
        assertFalse(AutoModeCrashGuard.shouldContain(false, thrownAt("io.github.muntashirakon.adb.AdbConnection", OutOfMemoryError("full"))))
    }

    @Test
    fun theReportNamesTheErrorThreadAndFramesWithoutMore() {
        val report = AutoModeCrashGuard.report("adb-reader", thrownAt("org.conscrypt.NativeSsl"), contained = true, atMs = 5L)
        val lines = report.lines()
        assertEquals("IOException: socket closed", lines[0])
        assertEquals("thread=adb-reader contained=true at=5", lines[1])
        assertTrue(lines[2].startsWith("  at org.conscrypt.NativeSsl.run"))
    }

    @Test
    fun theSetupScreenSaysWhatHappenedAndWhatToDo() {
        assertEquals(
            "DriveLift closed while finishing setup last time (IOException: socket closed). It is now guarded, so tap Finish setup to try again.",
            AutoModeCrashGuard.interruptedSetupMessage("IOException: socket closed"),
        )
        assertEquals(
            "DriveLift closed while finishing setup last time. It is now guarded, so tap Finish setup to try again.",
            AutoModeCrashGuard.interruptedSetupMessage(null),
        )
    }
}
