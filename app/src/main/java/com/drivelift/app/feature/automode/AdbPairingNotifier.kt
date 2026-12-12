package com.drivelift.app.feature.automode

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat

/**
 * Result of checking whether DriveLift can display the inline Wireless debugging pairing
 * notification on Android 13+ (runtime permission, app-wide toggle, and channel importance).
 */
enum class NotificationAccessState {
    ALLOWED,
    NEEDS_RUNTIME_PERMISSION,
    BLOCKED_IN_SETTINGS,
}

/**
 * Posts and updates DriveLift's Wireless debugging pairing notification with an inline
 * [RemoteInput] field ("Enter pairing code") so the owner can type the 6-digit code directly
 * from the notification shade without leaving Android's Wireless debugging settings screen.
 */
object AdbPairingNotifier {
    const val CHANNEL_ID = "auto_mode_pairing"
    const val NOTIFICATION_ID = 4409
    const val ACTION_PAIRING_REPLY = "com.drivelift.app.action.ADB_PAIRING_REPLY"
    const val KEY_PAIRING_CODE = "key_adb_pairing_code"
    /** Heads-up text posted the moment Android's pairing dialog opens, over Wireless debugging. */
    const val DIALOG_OPEN_HINT =
        "The pairing dialog is open. Pull down this notification and type the 6-digit code here, " +
            "so the dialog stays open."
    const val BLOCKED_EXPLANATION =
        "Allow DriveLift notifications so the pairing reply box can appear while you are in Wireless debugging."

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Auto Mode setup",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Inline reply prompt for one-time Wireless debugging pairing."
            },
        )
    }

    /**
     * Checks POST_NOTIFICATIONS runtime permission (API 33+), app-level notifications enabled,
     * and the pairing channel importance so DriveLift never silently posts into a blocked channel.
     */
    fun checkNotificationAccess(context: Context): NotificationAccessState {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                return NotificationAccessState.NEEDS_RUNTIME_PERMISSION
            }
        }
        val appEnabled = runCatching {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }.getOrDefault(true)
        if (!appEnabled) {
            return NotificationAccessState.BLOCKED_IN_SETTINGS
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        val existingChannel = manager?.getNotificationChannel(CHANNEL_ID)
        val channel = if (existingChannel == null) {
            ensureChannel(context)
            manager?.getNotificationChannel(CHANNEL_ID)
        } else {
            existingChannel
        }
        if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) {
            return NotificationAccessState.BLOCKED_IN_SETTINGS
        }
        return NotificationAccessState.ALLOWED
    }

    fun createNotificationSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /**
     * Posts the inline RemoteInput pairing notification if notification access is allowed.
     * Returns true when posted, false when blocked by missing permission or disabled channel.
     */
    fun showPairingPrompt(
        context: Context,
        errorHint: String? = null,
        alert: Boolean = errorHint != null,
    ): Boolean {
        if (checkNotificationAccess(context) != NotificationAccessState.ALLOWED) {
            return false
        }
        ensureChannel(context)
        val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel("Enter pairing code")
            .build()

        val replyIntent = Intent(ACTION_PAIRING_REPLY).setPackage(context.packageName)
        val replyPendingIntent = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID,
            replyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )

        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "Enter pairing code",
            replyPendingIntent,
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .build()

        val bodyText = errorHint
            ?: "Open Wireless debugging, tap Pair device with pairing code, then reply here with the 6-digit code."

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("DriveLift Auto Mode pairing")
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setOnlyAlertOnce(!alert)
            .addAction(replyAction)
            .build()

        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        manager.notify(NOTIFICATION_ID, notification)
        return true
    }

    fun showProgress(context: Context, message: String) {
        ensureChannel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Setting up Auto Mode")
            .setContentText(message)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(0, 0, true)
            .build()
        context.getSystemService(NotificationManager::class.java)
            ?.notify(NOTIFICATION_ID, notification)
    }

    fun showReady(context: Context) {
        ensureChannel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("Auto Mode is on")
            .setContentText("Clean and Sleep now run silently on Wi-Fi, even after reboot.")
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java)
            ?.notify(NOTIFICATION_ID, notification)
    }

    fun dismiss(context: Context) {
        context.getSystemService(NotificationManager::class.java)
            ?.cancel(NOTIFICATION_ID)
    }
}
