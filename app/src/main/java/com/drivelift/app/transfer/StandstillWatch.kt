package com.drivelift.app.transfer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Notices when a transfer stands still. Its speed is measured as data moves, so on a frozen connection the last figure
 * stayed on show until the connection gave up, for up to two minutes (review of PR 311, 30 December 2026).
 *
 * Every step moves the one check on, so it never runs while data moves, does not repeat, and never wakes the phone.
 */
class StandstillWatch(
    private val quietMs: Long = QUIET_MS,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private var check: Job? = null

    /** Something moved. [onStill] runs when nothing does for [quietMs]. */
    @Synchronized
    fun moved(onStill: () -> Unit) {
        check?.cancel()
        check = scope.launch {
            delay(quietMs)
            onStill()
        }
    }

    /** The file is over, however it ended. */
    @Synchronized
    fun stop() {
        check?.cancel()
        check = null
    }

    companion object {
        /** Longer than the pauses of a weak connection, and short enough that nobody trusts an old speed. */
        const val QUIET_MS = 5_000L
    }
}
