package com.drivelift.app.feature.cockpit.notifications

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.session.MediaSession
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.drivelift.app.Graph
import com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetExtras
import java.util.concurrent.ConcurrentHashMap

/**
 * Listens for phone and VoIP calls, SystemUI screen recording, Google Maps and Waze navigation,
 * WhatsApp, Clock timers/stopwatches, and audio recording notifications, forwarding parsed
 * activities into [CockpitStateCoordinator] and caching [RemoteInput] / content intents (and the
 * call and screen recording buttons, through [CockpitCallActionsController]) for quick actions
 * from the Cockpit card.
 */
class CockpitNotificationListener : NotificationListenerService() {

    private data class CachedNotificationActions(
        val contentIntent: PendingIntent?,
        val replyIntent: PendingIntent?,
        val remoteInput: RemoteInput?,
    )

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = this
        runCatching {
            activeNotifications?.forEach(::handlePosted)
        }
        CockpitMediaIsland.onMediaNotificationChanged(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        refreshWidgetIfMedia(sbn)
        handlePosted(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        refreshWidgetIfMedia(sbn)
        cachedActions.remove(sbn.key)
        runCatching {
            val cockpit = Graph.get(applicationContext).cockpit
            cockpit.callActionsController.clear(sbn.key)
            cockpit.coordinator.removeByNotificationKey(sbn.key)
            cockpit.edgeLightController.onCallEndedOrAnswered(sbn.key)
        }
    }

    override fun onListenerDisconnected() {
        cachedActions.clear()
        runCatching {
            val cockpit = Graph.get(applicationContext).cockpit
            cockpit.callActionsController.clearAll()
            cockpit.coordinator.clearNotificationBackedActivities()
            cockpit.coordinator.removeActivity(CockpitLiveActivity.ID_MEDIA)
            cockpit.edgeLightController.onAllCallsCleared()
        }
        if (activeInstance === this) activeInstance = null
        super.onListenerDisconnected()
    }

    /** The home screen widget's media row follows play, pause, track changes and stop. */
    private fun refreshWidgetIfMedia(sbn: StatusBarNotification) {
        runCatching {
            if (sbn.notification?.extras?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true) {
                CockpitWidgetExtras.onMediaNotificationChanged(applicationContext)
                CockpitMediaIsland.onMediaNotificationChanged(applicationContext)
            }
        }
    }

    private fun handlePosted(sbn: StatusBarNotification) {
        val snapshot = LiveNotificationParser.fromStatusBarNotification(
            sbn = sbn,
            context = applicationContext,
        )
        val parsed = LiveNotificationParser.parse(snapshot)
        val cockpit = runCatching { Graph.get(applicationContext).cockpit }.getOrNull() ?: return
        val coordinator = cockpit.coordinator
        val dndQuiet = com.drivelift.app.feature.edgelight.EdgeLightAlerts.isDndQuiet(
            runCatching { currentInterruptionFilter }.getOrDefault(android.app.NotificationManager.INTERRUPTION_FILTER_ALL),
        )
        if (!cockpit.prefsRepo.isMasterEnabledMirrored()) {
            coordinator.setExpanded(false)
        }
        if (parsed == null) {
            cachedActions.remove(sbn.key)
            cockpit.callActionsController.clear(sbn.key)
            coordinator.removeByNotificationKey(sbn.key)
            cockpit.edgeLightController.onCallEndedOrAnswered(sbn.key)
            notifyMessageEdgeLight(sbn, cockpit, dndQuiet)
            return
        }
        when (parsed) {
            is CockpitLiveActivity.CallActivity -> {
                cockpit.callActionsController.cacheCall(sbn.key, sbn.notification)
                if (parsed.state == com.drivelift.app.feature.cockpit.activities.CallState.INCOMING) {
                    cockpit.edgeLightController.onIncomingCall(sbn.key, parsed.callerName, dndQuiet)
                } else {
                    cockpit.edgeLightController.onCallEndedOrAnswered(sbn.key)
                }
            }
            is CockpitLiveActivity.ScreenRecordingActivity ->
                cockpit.callActionsController.cacheScreenRecording(sbn.key, sbn.notification)
            else -> notifyMessageEdgeLight(sbn, cockpit, dndQuiet)
        }
        val replyAction = sbn.notification.actions.orEmpty().firstOrNull { action ->
            action.remoteInputs?.isNotEmpty() == true && action.actionIntent != null
        }
        val remoteInput = replyAction?.remoteInputs?.firstOrNull()
        cachedActions[sbn.key] = CachedNotificationActions(
            contentIntent = sbn.notification.contentIntent,
            replyIntent = replyAction?.actionIntent,
            remoteInput = remoteInput,
        )
        coordinator.upsertActivity(parsed)
    }

    /** Forwards only package name and sender title (zero message text is read or stored). */
    private fun notifyMessageEdgeLight(
        sbn: StatusBarNotification,
        cockpit: com.drivelift.app.feature.cockpit.CockpitModule,
        dndQuiet: Boolean,
    ) {
        val notif = sbn.notification ?: return
        val extras = notif.extras
        val hasMessagingStyle = extras?.getString(Notification.EXTRA_TEMPLATE) == Notification.MessagingStyle::class.java.name
        val isGroupSummary = (notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val isOngoing = (notif.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val isMessage = com.drivelift.app.feature.edgelight.EdgeLightAlerts.isMessageNotification(
            packageName = sbn.packageName.orEmpty(),
            category = notif.category,
            hasMessagingStyle = hasMessagingStyle,
            isGroupSummary = isGroupSummary,
            isOngoing = isOngoing,
            ownPackageName = applicationContext.packageName,
        )
        if (!isMessage) return
        val sender = com.drivelift.app.feature.edgelight.EdgeLightAlerts.extractSenderName(
            title = extras?.getCharSequence(Notification.EXTRA_TITLE),
            conversationTitle = extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE),
        )
        cockpit.edgeLightController.onMessagePosted(
            notificationKey = sbn.key,
            packageName = sbn.packageName.orEmpty(),
            senderName = sender,
            postTimeMs = sbn.postTime,
            dndQuiet = dndQuiet,
        )
    }

    companion object {
        @Volatile
        private var activeInstance: CockpitNotificationListener? = null
        private val cachedActions = ConcurrentHashMap<String, CachedNotificationActions>()

        /**
         * The media sessions that have a media notification posted now, the ones Android itself
         * shows media controls for. Empty when the listener is not connected.
         */
        fun postedMediaSessions(): Set<MediaSession.Token> = runCatching {
            activeInstance?.activeNotifications.orEmpty().mapNotNull { sbn ->
                sbn.notification?.extras?.let { extras ->
                    @Suppress("DEPRECATION")
                    extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)
                }
            }.toSet()
        }.getOrDefault(emptySet())

        fun isPermissionGranted(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            ).orEmpty()
            val expected = ComponentName(context, CockpitNotificationListener::class.java).flattenToString()
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
        }

        fun launchNotification(notificationKey: String?): Boolean {
            if (notificationKey.isNullOrBlank()) return false
            val intent = cachedActions[notificationKey]?.contentIntent ?: return false
            return CockpitPendingIntents.send(intent)
        }

        fun sendInlineReply(context: Context, notificationKey: String, replyText: String): Boolean {
            val trimmed = replyText.trim()
            if (trimmed.isEmpty()) return false
            val cached = cachedActions[notificationKey] ?: return false
            val replyIntent = cached.replyIntent ?: return false
            val remoteInput = cached.remoteInput ?: return false
            val bundle = Bundle().apply {
                putCharSequence(remoteInput.resultKey, trimmed)
            }
            val fillIn = Intent()
            RemoteInput.addResultsToIntent(arrayOf(remoteInput), fillIn, bundle)
            return runCatching {
                replyIntent.send(context, 0, fillIn)
                true
            }.getOrDefault(false)
        }
    }
}
