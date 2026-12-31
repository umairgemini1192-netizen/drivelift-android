package com.drivelift.app.feature.volumebubble

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.drivelift.app.R
import com.drivelift.app.feature.cockpit.overlay.CockpitAccessibilityService
import com.drivelift.app.feature.cockpit.overlay.CockpitOverlayService

/**
 * The floating volume bubble (owner request, 12 December 2026), on its own. Owner request,
 * 19 December 2026: one DriveLift notification instead of two, so this service, with its own
 * notification, runs only when neither of Cockpit's services is there to host the bubble's
 * [VolumeBubbleWindow]. Needs Android's "Display over other apps" access, which Settings asks for
 * with an explanation.
 */
class VolumeBubbleService : Service() {
    private var window: VolumeBubbleWindow? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = VolumeBubblePrefs(this)
        if (intent?.action == ACTION_STOP) {
            // "Turn off" from any DriveLift notification: the bubble goes wherever it is hosted.
            prefs.enabled = false
            syncHosts()
        }
        if (hostNow(this) != BubbleHost.OWN_SERVICE) {
            window?.remove()
            window = null
            stopSelf()
            return START_NOT_STICKY
        }
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification())
            }
        }.isSuccess
        if (!started) {
            stopSelf()
            return START_NOT_STICKY
        }
        val host = window ?: VolumeBubbleWindow(this, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY).also { window = it }
        host.show()
        return START_STICKY
    }

    override fun onDestroy() {
        window?.remove()
        window = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        window?.onConfigurationChanged()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager?.getNotificationChannel(CHANNEL) == null) {
            manager?.createNotificationChannel(
                NotificationChannel(CHANNEL, "Volume bubble", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Keeps the floating volume bubble on screen."
                    setShowBadge(false)
                },
            )
        }
        val stop = stopIntent(this)
        val panel = panelIntent(this)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_volume_bubble)
            .setContentTitle("Volume bubble is on")
            .setContentText("Tap for the volume panel.")
            .setContentIntent(panel)
            .addAction(0, "Turn off", stop)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.drivelift.app.volumebubble.STOP"
        private const val CHANNEL = "volume_bubble"
        private const val NOTIFICATION_ID = 7311

        /** Where the bubble belongs right now. */
        fun hostNow(context: Context): BubbleHost = bubbleHost(
            enabled = VolumeBubblePrefs(context).enabled,
            canDrawOverlays = Settings.canDrawOverlays(context),
            accessibilityRunning = CockpitAccessibilityService.isRunning(),
            islandOverlayRunning = CockpitOverlayService.isRunning(),
        )

        /** Tells Cockpit's running service, if any, to show or take away the bubble. */
        private fun syncHosts() {
            CockpitAccessibilityService.syncVolumeBubble()
            CockpitOverlayService.syncVolumeBubble()
        }

        /**
         * Puts the bubble where it belongs: in Cockpit's accessibility service or its overlay
         * service while one runs, otherwise in this service; or nowhere when it is off.
         */
        fun sync(context: Context) {
            syncHosts()
            val intent = Intent(context, VolumeBubbleService::class.java)
            if (hostNow(context) == BubbleHost.OWN_SERVICE) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
                }
            } else {
                runCatching { context.stopService(intent) }
            }
        }

        /** The action that turns the bubble off, for any DriveLift notification. */
        fun stopIntent(context: Context): PendingIntent = PendingIntent.getService(
            context, 0, Intent(context, VolumeBubbleService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** The action that opens the volume panel, for any DriveLift notification. */
        fun panelIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 1, Intent(context, VolumePanelActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
