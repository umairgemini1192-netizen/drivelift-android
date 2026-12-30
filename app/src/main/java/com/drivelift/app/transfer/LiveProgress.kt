package com.drivelift.app.transfer

import com.drivelift.app.drive.AuthRequiredException
import com.drivelift.app.drive.DriveHttpException
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException

/**
 * What the workers are doing right now. Byte-level progress lives here in
 * memory (the workers and the UI share a process) so the database is written
 * only on real state changes.
 */
object LiveProgress {
    enum class Phase { IDLE, UPLOADING, DOWNLOADING, VERIFYING, RETRY_WAIT }

    data class State(
        val phase: Phase = Phase.IDLE,
        val itemId: Long = -1,
        val name: String = "",
        val sent: Long = 0,
        val total: Long = 0,
        val bytesPerSec: Long = 0,
        /** The whole run's speed, eased over about 20 seconds: use it for the time left. */
        val batchBytesPerSec: Long = 0,
        val message: String? = null,
        val retryAtMs: Long = 0,
        /** No byte has moved for a while, though nothing has failed yet. The next one that does ends it. */
        val isStill: Boolean = false,
    )

    /** Takes the speed away from [seen], unless something has moved since. All of it being sent is not a standstill. */
    internal fun tellStill(seen: State) {
        state.compareAndSet(seen, seen.copy(bytesPerSec = 0, batchBytesPerSec = 0, isStill = seen.total <= 0L || seen.sent < seen.total))
    }

    val state = MutableStateFlow(State())

    /** Set by the UI to abort the file that is uploading at this moment. */
    @Volatile
    var cancelItemId: Long = -1
}

/** Plain-language reason shown next to a file that is being retried. */
fun describeError(e: Throwable): String = when (e) {
    is AuthRequiredException -> "Google Drive needs you to sign in again. Open the app to reconnect"
    is DriveHttpException -> when {
        e.reason == "storageQuotaExceeded" -> "Google Drive storage is full"
        e.code == 404 -> "The destination folder was not found in Drive"
        e.code == 429 || e.reason?.contains("RateLimit", ignoreCase = true) == true ->
            "Drive asked to slow down"
        e.code >= 500 -> "Drive is temporarily unavailable"
        else -> "Drive error ${e.code}: ${e.message}"
    }
    is IOException -> "Connection problem: ${e.message ?: "network unavailable"}"
    else -> e.message ?: e.javaClass.simpleName
}
