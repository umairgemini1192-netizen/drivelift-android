package com.drivelift.app.feature.automode

import android.content.Context
import android.os.Looper
import java.io.File

/**
 * Keeps Auto Mode setup from closing DriveLift, and says what happened when it did.
 *
 * The owner's report on preview.94: tapping Finish setup (step 3) closed the whole app, the
 * island included, every time. Step 3 is the one place DriveLift opens a Wireless debugging
 * connection on its own (libadb-android with Conscrypt TLS), and that library does its reading
 * on background threads of its own. An exception on one of those threads is not caught by any
 * code of ours, and Android ends the whole process for it.
 *
 * - [install] puts a process-wide handler in front of Android's own. An uncaught exception on a
 *   background thread whose stack passes through the ADB library, Conscrypt or DriveLift's Auto
 *   Mode code is recorded and the thread is let go, so DriveLift and the island stay up and the
 *   setup step reports a failure instead. Anything else, and anything on the main thread or an
 *   out-of-memory error, goes to Android's handler exactly as before.
 * - [beginSetup] and [endSetup] mark step 3 as running in a small file. If DriveLift is closed
 *   while it runs, for any reason, the next launch finds the mark ([takeInterruptedSetup]) and
 *   the setup screen says so, with the last recorded problem, instead of silently starting over.
 *
 * Nothing private is written: the file holds the time, the thread name and the exception's class,
 * message and stack frames.
 */
object AutoModeCrashGuard {
    private const val PROBLEM_FILE = "auto-mode-last-problem.txt"
    private const val SETUP_MARK = "auto-mode-setup-running"
    private const val SESSION_MARK = "auto-mode-session-interrupted"
    private const val PROBLEM_WINDOW_MS = 24L * 60 * 60 * 1000
    private const val MAX_FRAMES = 12
    private const val MAX_MESSAGE = 200

    /** Package prefixes whose frames mark an exception as Auto Mode's own. */
    internal val CONTAINED_PREFIXES = listOf(
        "io.github.muntashirakon.adb.",
        "org.conscrypt.",
        "com.drivelift.app.feature.automode.",
        // Android's own NSD thread, which delivers the Wireless debugging discovery answers.
        "android.net.nsd.",
    )

    @Volatile private var dir: File? = null
    @Volatile private var installed = false

    fun install(context: Context) {
        synchronized(this) {
            dir = context.applicationContext.filesDir
            if (installed) return
            installed = true
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val main = runCatching { thread === Looper.getMainLooper().thread }.getOrDefault(false)
            val contained = shouldContain(main, error)
            runCatching { record(thread.name, error, contained) }
            if (!contained) previous?.uncaughtException(thread, error)
        }
    }

    /**
     * Whether an uncaught [error] is kept from ending the process: only off the main thread, never
     * for an error of the virtual machine itself (out of memory and the like), and only when the
     * error or one of its causes was thrown through Auto Mode's connection code.
     */
    internal fun shouldContain(mainThread: Boolean, error: Throwable): Boolean {
        if (mainThread) return false
        return causes(error).none { it is VirtualMachineError } &&
            causes(error).any { cause -> cause.stackTrace.any { frame -> CONTAINED_PREFIXES.any { frame.className.startsWith(it) } } }
    }

    private fun causes(error: Throwable): List<Throwable> {
        val list = mutableListOf<Throwable>()
        var current: Throwable? = error
        while (current != null && current !in list && list.size < 8) {
            list += current
            current = current.cause
        }
        return list
    }

    /** One line naming the exception: its class and the start of its message. */
    internal fun summary(error: Throwable): String {
        val message = error.message?.take(MAX_MESSAGE)?.replace('\n', ' ')
        return error.javaClass.simpleName + if (message.isNullOrBlank()) "" else ": $message"
    }

    internal fun report(threadName: String, error: Throwable, contained: Boolean, atMs: Long): String = buildString {
        appendLine(summary(error))
        appendLine("thread=$threadName contained=$contained at=$atMs")
        causes(error).forEachIndexed { i, cause ->
            if (i > 0) appendLine("caused by ${summary(cause)}")
            cause.stackTrace.take(MAX_FRAMES).forEach { appendLine("  at $it") }
        }
    }

    private fun record(threadName: String, error: Throwable, contained: Boolean) {
        val target = dir ?: return
        File(target, PROBLEM_FILE).writeText(report(threadName, error, contained, System.currentTimeMillis()))
    }

    /** Step 3 is starting. */
    fun beginSetup(context: Context) {
        runCatching { File(context.applicationContext.filesDir, SETUP_MARK).writeText(System.currentTimeMillis().toString()) }
    }

    /** Step 3 ended, with success or a reported failure. */
    fun endSetup(context: Context) {
        runCatching { File(context.applicationContext.filesDir, SETUP_MARK).delete() }
    }

    /**
     * Whether step 3 was still running when DriveLift last closed. Returns the line to show, with
     * the last recorded problem when there is one, and clears the mark; null when it ended normally.
     */
    fun takeInterruptedSetup(context: Context): String? {
        val files = context.applicationContext.filesDir
        val mark = File(files, SETUP_MARK)
        if (!runCatching { mark.exists() }.getOrDefault(false)) return null
        val markedAt = runCatching { mark.lastModified() }.getOrDefault(0L)
        runCatching { mark.delete() }
        // Only a problem recorded while this setup ran; an older one is about something else.
        val problem = runCatching {
            File(files, PROBLEM_FILE).takeIf { it.exists() && it.lastModified() >= markedAt }?.readLines()?.firstOrNull()
        }.getOrNull()
        return interruptedSetupMessage(problem)
    }

    internal fun interruptedSetupMessage(problem: String?): String =
        "DriveLift closed while finishing setup last time" +
            (if (problem.isNullOrBlank()) "." else " ($problem).") +
            " It is now guarded, so tap Finish setup to try again."

    /**
     * An Auto Mode clean or sleep was still running when DriveLift last closed (the launch found
     * its session open). Marked so the next clean can avoid the same connection once.
     */
    fun noteInterruptedSession(context: Context) {
        runCatching { File(context.applicationContext.filesDir, SESSION_MARK).writeText(System.currentTimeMillis().toString()) }
    }

    /**
     * Whether DriveLift closed during an Auto Mode session since this was last asked. Returns the
     * line to show, with the problem recorded shortly before when there is one, and clears the
     * mark; null when nothing was cut short.
     */
    fun takeInterruptedSession(context: Context): String? {
        val files = context.applicationContext.filesDir
        val mark = File(files, SESSION_MARK)
        if (!runCatching { mark.exists() }.getOrDefault(false)) return null
        val markedAt = runCatching { mark.lastModified() }.getOrDefault(0L)
        runCatching { mark.delete() }
        val problem = runCatching {
            File(files, PROBLEM_FILE)
                .takeIf { it.exists() && it.lastModified() >= markedAt - PROBLEM_WINDOW_MS }
                ?.readLines()?.firstOrNull()
        }.getOrNull()
        return interruptedSessionMessage(problem)
    }

    internal fun interruptedSessionMessage(problem: String?): String =
        "DriveLift closed during the last Auto Mode clean" +
            (if (problem.isNullOrBlank()) "." else " ($problem).") +
            " This clean used one-tap steps instead of Auto Mode."
}
