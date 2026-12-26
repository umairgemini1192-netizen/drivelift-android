package com.drivelift.app.feature.cockpit.notifications

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import com.drivelift.app.feature.cockpit.widget.CockpitLauncherContract

/**
 * Sends transfer percentage updates (and nothing else) to the companion DriveLift Launcher.
 * On Android 14+ (API 34+) it enables BroadcastOptions identity sharing so the launcher can verify
 * getSentFromPackage() plus DriveLift's signing certificate. Below Android 14 it sends nothing.
 */
class LauncherTransferBroadcaster(
    private val context: Context,
    private val sdkInt: Int = Build.VERSION.SDK_INT,
    private val sender: (Intent, Bundle) -> Unit = { intent, options ->
        context.sendBroadcast(intent, null, options)
    },
) {
    private var lastState: String? = null
    private var lastPercent: Int? = null

    @Synchronized
    fun publish(state: String, percent: Int) {
        if (sdkInt < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val normalizedPercent = when (state) {
            CockpitLauncherContract.STATE_ACTIVE -> percent.coerceIn(0, 100)
            CockpitLauncherContract.STATE_DONE -> 100
            CockpitLauncherContract.STATE_IDLE -> -1
            else -> return
        }
        if (state == lastState && normalizedPercent == lastPercent) return
        lastState = state
        lastPercent = normalizedPercent
        val intent = Intent(CockpitLauncherContract.ACTION_TRANSFER_PROGRESS)
            .setPackage(CockpitLauncherContract.LAUNCHER_PACKAGE)
            .putExtra(CockpitLauncherContract.EXTRA_STATE, state)
            .putExtra(CockpitLauncherContract.EXTRA_PERCENT, normalizedPercent)
        runCatching { sender(intent, createShareIdentityOptions().toBundle()) }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    internal fun createShareIdentityOptions(): BroadcastOptions =
        BroadcastOptions.makeBasic().setShareIdentityEnabled(true)
}
