package com.drivelift.app.feature.cockpit.notifications

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.RequiresApi
import com.drivelift.app.feature.cockpit.ui.DownloadIslandModel
import com.drivelift.app.feature.cockpit.widget.CockpitLauncherContract

/** What the launcher hears about a running transfer. Figures only, never a name. */
data class TransferSignal(
    val state: String,
    val percent: Int,
    /** 0 while it is unknown, and while nothing moves. */
    val bytesPerSecond: Long = 0L,
    val isUpload: Boolean = false,
    /** One of the `STOP_` words of [CockpitLauncherContract], or null while it runs. */
    val stop: String? = null,
    val filesFailed: Int = 0,
    val isForWifi: Boolean = false,
    /** -1 while they are unknown. */
    val secondsLeft: Long = -1L,
    val bytesLeft: Long = -1L,
    val bytesTotal: Long = -1L,
    val secondsTaken: Long = -1L,
    /** Optional phase extra, e.g. [CockpitLauncherContract.PHASE_CHECKING]. */
    val phase: String? = null,
    /** Optional hold extra with [CockpitLauncherContract.STOP_PAUSED], e.g. [CockpitLauncherContract.HOLD_HEAT]. */
    val hold: String? = null,
) {
    companion object {
        val IDLE = TransferSignal(CockpitLauncherContract.STATE_IDLE, -1)
    }
}

/**
 * Sends the figures of a transfer (and nothing else, never a name) to the companion DriveLift Launcher.
 * On Android 14+ (API 34+) it enables BroadcastOptions identity sharing so the launcher can verify
 * getSentFromPackage() plus DriveLift's signing certificate. Below Android 14 it sends nothing.
 */
class LauncherTransferBroadcaster(
    private val context: Context,
    private val sdkInt: Int = Build.VERSION.SDK_INT,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val isScreenOn: () -> Boolean = { context.getSystemService(PowerManager::class.java)?.isInteractive ?: true },
    private val sender: (Intent, Bundle) -> Unit = { intent, options ->
        context.sendBroadcast(intent, null, options)
    },
) {
    private var lastState: String? = null
    private var lastPercent: Int? = null
    private var lastStop: String? = null
    private var lastPhase: String? = null
    private var lastHold: String? = null
    private var hadSpeed = false
    private var lastReads = ""
    private var lastSentAtMs = 0L
    private var lastPublishedSignal: TransferSignal? = null

    fun publish(state: String, percent: Int, bytesPerSecond: Long = 0L, isUpload: Boolean = false) =
        publish(TransferSignal(state, percent, bytesPerSecond, isUpload))

    /**
     * A new state, percentage or stop goes out at once and takes all figures along, and so does a speed that ends, or an
     * old one would stay. Any other figure that reads differently goes out by itself at most every [SPEED_EVERY_MS], and
     * not with the screen off, because nobody can see it then.
     */
    @Synchronized
    fun publish(signal: TransferSignal) = publishInternal(signal, forceResend = false)

    /** Re-sends the current signal without dropping repeats (used when launcher sends MSG_WATCH). */
    @Synchronized
    fun resendLast() {
        lastPublishedSignal?.let { publishInternal(it, forceResend = true) }
    }

    private fun publishInternal(signal: TransferSignal, forceResend: Boolean) {
        lastPublishedSignal = signal
        if (sdkInt < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val state = signal.state
        val isActive = state == CockpitLauncherContract.STATE_ACTIVE
        val isDone = state == CockpitLauncherContract.STATE_DONE
        val normalizedPercent = when (state) {
            CockpitLauncherContract.STATE_ACTIVE -> signal.percent.coerceIn(0, 100)
            CockpitLauncherContract.STATE_DONE -> 100
            CockpitLauncherContract.STATE_IDLE -> -1
            else -> return
        }
        val stop = signal.stop.takeIf { isActive }
        val phase = signal.phase.takeIf { isActive }
        val hold = signal.hold.takeIf { isActive && stop == CockpitLauncherContract.STOP_PAUSED }
        val runs = isActive && stop == null
        val rate = if (runs) signal.bytesPerSecond.coerceAtLeast(0L) else 0L
        val figures = buildMap {
            if (rate > 0L) put(CockpitLauncherContract.EXTRA_BYTES_PER_SECOND, rate)
            if (runs && signal.secondsLeft >= 0L) put(CockpitLauncherContract.EXTRA_SECONDS_LEFT, signal.secondsLeft)
            if (isActive && signal.bytesLeft >= 0L) put(CockpitLauncherContract.EXTRA_BYTES_LEFT, signal.bytesLeft)
            if ((isActive || isDone) && signal.bytesTotal > 0L) put(CockpitLauncherContract.EXTRA_BYTES_TOTAL, signal.bytesTotal)
            if (isDone && signal.secondsTaken > 0L) put(CockpitLauncherContract.EXTRA_SECONDS_TAKEN, signal.secondsTaken)
        }
        val reads = listOf(
            if (rate > 0L) DownloadIslandModel.rateText(rate) else "",
            figures[CockpitLauncherContract.EXTRA_SECONDS_LEFT]?.toString().orEmpty(),
            signal.isUpload.toString().takeIf { figures.isNotEmpty() }.orEmpty(),
        ).joinToString(" ").trim()
        val now = clock()
        val hasEnded = hadSpeed && rate <= 0L
        val stands = stop?.let { "$it ${signal.isForWifi} ${signal.filesFailed}" }
        if (!forceResend &&
            state == lastState &&
            normalizedPercent == lastPercent &&
            stands == lastStop &&
            phase == lastPhase &&
            hold == lastHold &&
            !hasEnded
        ) {
            if (reads == lastReads || now - lastSentAtMs < SPEED_EVERY_MS || !isScreenOn()) return
        }
        lastState = state
        lastPercent = normalizedPercent
        lastStop = stands
        lastPhase = phase
        lastHold = hold
        hadSpeed = rate > 0L
        lastReads = reads
        lastSentAtMs = now
        val intent = Intent(CockpitLauncherContract.ACTION_TRANSFER_PROGRESS)
            .setPackage(CockpitLauncherContract.LAUNCHER_PACKAGE)
            .putExtra(CockpitLauncherContract.EXTRA_STATE, state)
            .putExtra(CockpitLauncherContract.EXTRA_PERCENT, normalizedPercent)
        figures.forEach { (name, figure) -> intent.putExtra(name, figure) }
        stop?.let { intent.putExtra(CockpitLauncherContract.EXTRA_STOP, it) }
        phase?.let { intent.putExtra(CockpitLauncherContract.EXTRA_PHASE, it) }
        hold?.let { intent.putExtra(CockpitLauncherContract.EXTRA_HOLD, it) }
        if (stop == CockpitLauncherContract.STOP_FAILED && signal.filesFailed > 0) intent.putExtra(CockpitLauncherContract.EXTRA_FILES_FAILED, signal.filesFailed)
        if (stop == CockpitLauncherContract.STOP_WAITING && signal.isForWifi) intent.putExtra(CockpitLauncherContract.EXTRA_FOR_WIFI, true)
        if (figures.isNotEmpty() || stop != null || phase != null) intent.putExtra(CockpitLauncherContract.EXTRA_IS_UPLOAD, signal.isUpload)
        runCatching { sender(intent, createShareIdentityOptions().toBundle()) }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    internal fun createShareIdentityOptions(): BroadcastOptions =
        BroadcastOptions.makeBasic().setShareIdentityEnabled(true)

    companion object {
        /** A figure that changes faster than this cannot be read. */
        const val SPEED_EVERY_MS = 2_000L
    }
}
