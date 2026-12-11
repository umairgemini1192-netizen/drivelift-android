package com.drivelift.app.feature.cockpit.widget

import android.content.BroadcastReceiver
import com.drivelift.app.ui.Tokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs a Cockpit receiver's work off the main thread under `goAsync()`. The work is limited to
 * [Tokens.Cockpit.WIDGET_ACTION_TIMEOUT_MS], a failure is caught, and the broadcast is always
 * finished, so a slow or failing widget update can never hold the broadcast open or crash the app.
 */
internal fun BroadcastReceiver.runCockpitReceiverWork(work: suspend () -> Unit) {
    val pendingResult = goAsync()
    CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
        try {
            withTimeoutOrNull(Tokens.Cockpit.WIDGET_ACTION_TIMEOUT_MS) { runCatching { work() } }
        } finally {
            pendingResult?.finish()
        }
    }
}
