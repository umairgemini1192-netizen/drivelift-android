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
) {
    companion object {
        val IDLE = TransferSignal(CockpitLauncherContract.STATE_IDLE, -1)
    }
}

/**
 * Sends transfer percentage and speed updates (and nothing else) to the companion DriveLift Launcher.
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
    private var lastSpeed = ""
    private var lastSentAtMs = 0L

    fun publish(signal: TransferSignal) = publish(signal.state, signal.percent, signal.bytesPerSecond, signal.isUpload)

    /**
     * A new state or percentage goes out at once. A speed that reads differently goes out by itself at most every
     * [SPEED_EVERY_MS], and not with the screen off, because nobody can see it then.
     */
    @Synchronized
    fun publish(state: String, percent: Int, bytesPerSecond: Long = 0L, isUpload: Boolean = false) {
        if (sdkInt < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val normalizedPercent = when (state) {
            CockpitLauncherContract.STATE_ACTIVE -> percent.coerceIn(0, 100)
            CockpitLauncherContract.STATE_DONE -> 100
            CockpitLauncherContract.STATE_IDLE -> -1
            else -> return
        }
        val rate = if (state == CockpitLauncherContract.STATE_ACTIVE) bytesPerSecond.coerceAtLeast(0L) else 0L
        val speed = if (rate > 0L) "$isUpload ${DownloadIslandModel.rateText(rate)}" else ""
        val now = clock()
        if (state == lastState && normalizedPercent == lastPercent) {
            if (speed == lastSpeed || now - lastSentAtMs < SPEED_EVERY_MS || !isScreenOn()) return
        }
        lastState = state
        lastPercent = normalizedPercent
        lastSpeed = speed
        lastSentAtMs = now
        val intent = Intent(CockpitLauncherContract.ACTION_TRANSFER_PROGRESS)
            .setPackage(CockpitLauncherContract.LAUNCHER_PACKAGE)
            .putExtra(CockpitLauncherContract.EXTRA_STATE, state)
            .putExtra(CockpitLauncherContract.EXTRA_PERCENT, normalizedPercent)
        if (rate > 0L) {
            intent.putExtra(CockpitLauncherContract.EXTRA_BYTES_PER_SECOND, rate)
                .putExtra(CockpitLauncherContract.EXTRA_IS_UPLOAD, isUpload)
        }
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
