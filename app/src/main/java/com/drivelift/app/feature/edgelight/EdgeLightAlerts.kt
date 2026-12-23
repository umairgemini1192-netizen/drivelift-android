package com.drivelift.app.feature.edgelight

import android.app.Notification
import android.app.NotificationManager

/**
 * Pure policy helpers for call and message Edge Light alerts.
 * Privacy guarantee: message body text (`EXTRA_TEXT`, `EXTRA_BIG_TEXT`, `EXTRA_MESSAGES`) is
 * never read, logged, or stored. Only package name and sender title are inspected.
 */
object EdgeLightAlerts {
    private val KNOWN_MESSAGING_PACKAGES = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
        "com.google.android.apps.messaging",
        "com.android.mms",
        "com.samsung.android.messaging",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thunderdog.challegram",
        "org.thoughtcrime.securesms",
        "com.instagram.android",
        "com.facebook.orca",
        "com.facebook.mlite",
        "com.discord",
        "com.Slack",
        "com.google.android.gm",
        "com.microsoft.teams",
    )

    /** True while Do Not Disturb restricts notifications (`PRIORITY`, `NONE`, or `ALARMS`). */
    fun isDndQuiet(interruptionFilter: Int): Boolean = when (interruptionFilter) {
        NotificationManager.INTERRUPTION_FILTER_PRIORITY,
        NotificationManager.INTERRUPTION_FILTER_NONE,
        NotificationManager.INTERRUPTION_FILTER_ALARMS,
        -> true
        else -> false
    }

    /** True when a posted notification represents a chat/message alert suitable for one edge sweep. */
    fun isMessageNotification(
        packageName: String,
        category: String?,
        hasMessagingStyle: Boolean,
        isGroupSummary: Boolean,
        isOngoing: Boolean,
        ownPackageName: String,
    ): Boolean {
        if (packageName.isBlank() || packageName == ownPackageName) return false
        if (isGroupSummary || isOngoing) return false
        if (category == Notification.CATEGORY_CALL) return false
        return category == Notification.CATEGORY_MESSAGE ||
            hasMessagingStyle ||
            packageName in KNOWN_MESSAGING_PACKAGES
    }

    /** Reads only the sender/conversation title, never any message body text. */
    fun extractSenderName(title: CharSequence?, conversationTitle: CharSequence?): String? {
        val conv = conversationTitle?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val sender = title?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        return sender ?: conv
    }

    /** Android 17 honest capability summary shown in Settings and PR documentation. */
    const val ANDROID_17_SCREEN_OFF_NOTE =
        "Works while unlocked and on the lock screen (with DriveLift Accessibility on, such as incoming calls or Wake screen for notifications). Android 17 does not allow third-party apps to light pixels while the display is fully off."
}
