package com.drivelift.app.feature.cockpit.launcher

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import com.drivelift.app.feature.cockpit.hardware.CockpitSignalReader
import com.drivelift.app.feature.cockpit.widget.MobileSignalState
import com.drivelift.app.feature.cockpit.widget.WifiSignalState

/**
 * Bound service exposing sanitized weather, air quality, signal, Drive quota, island box, and
 * event updates to the companion DriveLift Launcher (`com.drivelift.launcher`).
 * Every incoming message is rejected unless the caller's package name AND signing certificate match.
 */
class LauncherBridgeService : Service() {
    private val messenger by lazy {
        Messenger(createHandler(applicationContext))
    }

    override fun onBind(intent: Intent?): IBinder? {
        if (intent?.action != LauncherBridgeContract.ACTION_BIND_BRIDGE) return null
        return messenger.binder
    }

    internal class IncomingHandler(
        private val context: Context,
        private val callerVerifier: (Context, Int) -> Boolean = { ctx, uid ->
            LauncherCallerVerifier.isTrustedLauncher(ctx, uid)
        },
        private val signalReader: (Context) -> Pair<Int?, Int?>? = { ctx ->
            runCatching { CockpitSignalReader.read(ctx) }.getOrNull()?.let { signals ->
                val wifiDbm = signals.wifi.takeIf { it.state == WifiSignalState.CONNECTED }?.rssi
                val mobileDbm = signals.mobile.takeIf { it.state == MobileSignalState.CONNECTED }?.dbm
                wifiDbm to mobileDbm
            }
        },
    ) : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            if (!callerVerifier(context, msg.sendingUid)) return
            when (msg.what) {
                LauncherBridgeContract.MSG_REQUEST_SNAPSHOT -> {
                    val reading = signalReader(context)
                    if (reading != null) {
                        LauncherBridgeState.update {
                            it.copy(wifiDbm = reading.first, mobileDbm = reading.second)
                        }
                    }
                    val reply = Message.obtain(null, LauncherBridgeContract.MSG_SNAPSHOT_RESPONSE).apply {
                        data = LauncherBridgeState.snapshot().toBundle()
                    }
                    runCatching { msg.replyTo?.send(reply) }
                }
                LauncherBridgeContract.MSG_SET_RIM_VISIBLE -> {
                    val visible = msg.data.getBoolean(LauncherBridgeContract.KEY_RIM_VISIBLE, true)
                    LauncherBridgeState.setRimVisible(visible)
                }
                LauncherBridgeContract.MSG_SET_SMOKE_OWNER -> {
                    val launcherDrawing = msg.data.getBoolean(LauncherBridgeContract.KEY_LAUNCHER_SMOKE_ACTIVE, false)
                    // Mutual exclusion: if the launcher takes smoke ownership, DriveLift stops drawing its own.
                    if (launcherDrawing) LauncherBridgeState.setDriveLiftSmokeActive(false)
                }
            }
        }
    }

    companion object {
        internal fun createHandler(
            context: Context,
            callerVerifier: (Context, Int) -> Boolean = { ctx, uid ->
                LauncherCallerVerifier.isTrustedLauncher(ctx, uid)
            },
            signalReader: (Context) -> Pair<Int?, Int?>? = { ctx ->
                runCatching { CockpitSignalReader.read(ctx) }.getOrNull()?.let { signals ->
                    val wifiDbm = signals.wifi.takeIf { it.state == WifiSignalState.CONNECTED }?.rssi
                    val mobileDbm = signals.mobile.takeIf { it.state == MobileSignalState.CONNECTED }?.dbm
                    wifiDbm to mobileDbm
                }
            },
        ): Handler = IncomingHandler(context.applicationContext ?: context, callerVerifier, signalReader)
    }
}
