package com.drivelift.app.transfer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import com.drivelift.app.ui.MainActivity

object Notifications {
    private const val CHANNEL_PROGRESS = "progress"
    private const val CHANNEL_ALERTS = "alerts"
    const val ID_PROGRESS = 1001
    private const val ID_VERIFIED = 1002
    private const val ID_AUTH = 1003
    /** Saving links and shared pictures; separate from Drive upload progress so the two never overwrite each other. */
    const val ID_SAVE = 1004
    private const val ID_AUTO_REMOVED = 1005
    private const val ID_PHOTOS = 1006
    /** Sending vault files to Drive; its own id so it never overwrites the upload or save notifications. */
    const val ID_VAULT_DRIVE = 1007
    const val EXTRA_OPEN_TRANSFERS = "open_transfers"
    const val EXTRA_OPEN_SAVE_LINKS = "open_save_links"

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, "Transfer progress", NotificationManager.IMPORTANCE_LOW)
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Transfer results", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_OPEN_TRANSFERS, true),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun progress(context: Context, title: String, text: String, percent: Int): Notification =
        NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent.coerceIn(0, 100), percent < 0)
            .setContentIntent(openApp(context))
            .build()

    private fun saving(context: Context, title: String, text: String, percent: Int): Notification =
        NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent.coerceIn(0, 100), percent < 0)
            .setContentIntent(openSaveLinks(context))
            .build()

    /**
     * Sending vault files to Drive. Names no file, since vault file names stay private, and opens
     * the app rather than the vault (which asks for its unlock).
     */
    private fun vaultDrive(context: Context, text: String, percent: Int): Notification =
        NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Sending vault files to Drive")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent.coerceIn(0, 100), percent < 0)
            .setContentIntent(openApp(context))
            .build()

    fun vaultDriveForeground(context: Context, text: String, percent: Int): ForegroundInfo =
        ForegroundInfo(ID_VAULT_DRIVE, vaultDrive(context, text, percent), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

    fun updateVaultDrive(context: Context, text: String, percent: Int) {
        context.getSystemService(NotificationManager::class.java).notify(ID_VAULT_DRIVE, vaultDrive(context, text, percent))
    }

    /** Tapping a save notification opens the Save to DriveLift screen. */
    private fun openSaveLinks(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 1,
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_OPEN_SAVE_LINKS, true),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun savingForeground(context: Context, title: String, text: String, percent: Int): ForegroundInfo =
        ForegroundInfo(
            ID_SAVE, saving(context, title, text, percent),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )

    fun updateSaving(context: Context, title: String, text: String, percent: Int) {
        context.getSystemService(NotificationManager::class.java)
            .notify(ID_SAVE, saving(context, title, text, percent))
    }

    /** The Google Photos import: waiting for picks, then saving them. Tapping opens DriveLift. */
    private fun photos(context: Context, text: String): Notification =
        NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Google Photos to DriveLift")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, 0, true)
            .setContentIntent(openApp(context))
            .build()

    fun photosForeground(context: Context, text: String): ForegroundInfo =
        ForegroundInfo(ID_PHOTOS, photos(context, text), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

    fun updatePhotos(context: Context, text: String) {
        context.getSystemService(NotificationManager::class.java).notify(ID_PHOTOS, photos(context, text))
    }

    fun foreground(context: Context, title: String, text: String, percent: Int): ForegroundInfo =
        ForegroundInfo(
            ID_PROGRESS, progress(context, title, text, percent),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )

    fun updateProgress(context: Context, title: String, text: String, percent: Int) {
        context.getSystemService(NotificationManager::class.java)
            .notify(ID_PROGRESS, progress(context, title, text, percent))
    }

    fun verified(context: Context, count: Int) {
        val n = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("$count files verified in Google Drive")
            .setContentText("Open DriveLift to remove them from this phone.")
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        context.getSystemService(NotificationManager::class.java).notify(ID_VERIFIED, n)
    }

    /** After an automatic removal (Settings > Removal > Auto-remove verified files). */
    fun autoRemoved(context: Context, count: Int, freed: String) {
        val n = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.ic_menu_delete)
            .setContentTitle(autoRemovedTitle(count))
            .setContentText("$freed freed. Their copies are safe in Google Drive. Tap to see the list.")
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(ID_AUTO_REMOVED, n) }
    }

    fun autoRemovedTitle(count: Int): String =
        if (count == 1) "1 verified file removed from this phone" else "$count verified files removed from this phone"

    fun authNeeded(context: Context) {
        val n = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Reconnect Google Drive")
            .setContentText("Transfers are waiting for you to sign in again.")
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context))
            .build()
        context.getSystemService(NotificationManager::class.java).notify(ID_AUTH, n)
    }
}
