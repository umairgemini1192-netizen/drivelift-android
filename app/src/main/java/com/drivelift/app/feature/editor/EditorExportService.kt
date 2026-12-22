package com.drivelift.app.feature.editor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Keeps DriveLift's process at foreground priority while an editor export renders, so the export
 * (and the island's progress for it) carries on after the app goes to the background. It holds no
 * export logic: [EditorExportManager] starts it when an export begins and stops it when the export
 * ends. On Android 15 and later it runs as a media processing service (the type Android made for
 * transcoding); before that, as a data sync service.
 */
class EditorExportService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }
        val name = intent?.getStringExtra(EXTRA_NAME).orEmpty()
        val type = if (Build.VERSION.SDK_INT >= 35) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(this, name), type)
        } catch (e: Exception) {
            // Android refused (for example a start from the background): the export still runs
            // while the process lives, as before this service existed.
            Log.w(TAG, "startForeground refused: ${e.javaClass.simpleName}")
            stopSelf()
        }
        // An export never restarts on its own after the process dies, so neither does this.
        return START_NOT_STICKY
    }

    /** Android 15 caps media processing at 6 hours a day; stop cleanly if that is ever reached. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopForegroundAndSelf()
    }

    private fun stopForegroundAndSelf() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val TAG = "EditorExportService"
        private const val CHANNEL_ID = "editor_export"
        private const val NOTIFICATION_ID = 2101
        private const val EXTRA_NAME = "name"
        private const val ACTION_START = "com.drivelift.app.action.EDITOR_EXPORT_START"
        private const val ACTION_STOP = "com.drivelift.app.action.EDITOR_EXPORT_STOP"

        private fun notification(context: Context, name: String): Notification {
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Video export", NotificationManager.IMPORTANCE_LOW),
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentTitle("Exporting video")
                .setContentText(name)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(0, 0, true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .build()
        }

        /** Starts the service; returns false when Android refuses, so the caller simply carries on. */
        fun start(context: Context, name: String): Boolean = try {
            context.startForegroundService(
                Intent(context, EditorExportService::class.java).setAction(ACTION_START).putExtra(EXTRA_NAME, name),
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "startForegroundService refused: ${e.javaClass.simpleName}")
            false
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, EditorExportService::class.java)) }
        }
    }
}
