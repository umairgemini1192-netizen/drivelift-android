package com.drivelift.app.feature.cockpit.launcher

import android.app.Service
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
        Messenger(IncomingHandler(this))
    }

    override fun onBind(intent: Intent?): IBinder? {
        if (intent?.action != LauncherBridgeContract.ACTION_BIND_BRIDGE) return null
        return messenger.binder
    }

    private class IncomingHandler(private val service: Service) : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            if (!LauncherCallerVerifier.isTrustedLauncher(service, msg.sendingUid)) return
            when (msg.what) {
                LauncherBridgeContract.MSG_REQUEST_SNAPSHOT -> {
                    val signals = runCatching { CockpitSignalReader.read(service) }.getOrNull()
                    val wifiDbm = signals?.wifi?.takeIf { it.state == WifiSignalState.CONNECTED }?.rssi
                    val mobileDbm = signals?.mobile?.takeIf { it.state == MobileSignalState.CONNECTED }?.dbm
                    LauncherBridgeState.update {
                        it.copy(
                            wifiDbm = wifiDbm ?: it.wifiDbm,
                            mobileDbm = mobileDbm ?: it.mobileDbm,
                        )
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
                    val launcherDrawing = msg.data.getBoolean(LauncherBridgeContract.KEY_DRIVELIFT_SMOKE_ACTIVE, false)
                    // Mutual exclusion: if the launcher requests smoke ownership, DriveLift stops drawing its own.
                    if (launcherDrawing) LauncherBridgeState.setDriveLiftSmokeActive(false)
                }
            }
        }
    }
}
