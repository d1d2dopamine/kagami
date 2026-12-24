package dev.kagami.telemetry.collector

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.kagami.telemetry.KagamiApplication
import dev.kagami.telemetry.data.db.EventKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight NotificationListenerService used STRICTLY as:
 * 1. The system privilege key in `ENABLED_NOTIFICATION_LISTENERS` for [MediaSessionEngine].
 * 2. Background notification-pulse counter (package name + timestamp only, zero text/content).
 *
 * All MediaSession tracking logic lives in [KagamiApplication.mediaSessionEngine] so passive
 * playback capture still works immediately even when ColorOS / realme UI leaves this service
 * unbound after reboots or APK updates.
 */
class KagamiNotificationListenerService : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lastNotifTsByPkg = ConcurrentHashMap<String, Long>()

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // PRIVACY GUARANTEE: notification titles, texts, senders, and extras values are NEVER read.
        if (sbn == null) return
        val notif = sbn.notification ?: return
        val app = applicationContext as? KagamiApplication ?: return

        // Event-driven wakeup nudge for media transport notifications (0 text read): if a player
        // starts or switches track while its controller wasn't yet attached, rescan immediately.
        val isMediaTransport = notif.category == Notification.CATEGORY_TRANSPORT ||
            (sbn.isOngoing && notif.extras?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true)
        if (isMediaTransport) {
            app.mediaSessionEngine.onMediaNotificationSignal(sbn.packageName)
            return
        }

        // Only when the user explicitly opts into the notification-noise counter do we record
        // the bare packageName + timestamp (debounced per package).
        if (sbn.isOngoing) return
        if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (notif.category in IGNORED_NOTIFICATION_CATEGORIES) return
        if (!app.prefsStore.settings.value.notificationCountEnabled) return
        val pkg = sbn.packageName?.takeIf { it.isNotBlank() } ?: return
        if (pkg == packageName || UsageEventsCollector.isSystemNoisePackage(pkg)) return
        val nowMs = System.currentTimeMillis()
        var accepted = false
        lastNotifTsByPkg.compute(pkg) { _, prev ->
            if (prev != null && nowMs - prev < NOTIF_PULSE_DEBOUNCE_MS) {
                prev
            } else {
                accepted = true
                nowMs
            }
        }
        if (!accepted) return
        scope.launch {
            runCatching {
                app.repository.insertSingleEvent(
                    kind = EventKind.NOTIFICATION_PULSE,
                    tsMs = nowMs,
                    valInt = 1L,
                    metaJson = null,
                    packageName = pkg
                )
            }
        }
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int
    ) {
        // Intentionally empty.
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        (applicationContext as? KagamiApplication)?.mediaSessionEngine?.onServiceBound(true)
    }

    override fun onListenerDisconnected() {
        (applicationContext as? KagamiApplication)?.mediaSessionEngine?.onServiceBound(false)
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        (applicationContext as? KagamiApplication)?.mediaSessionEngine?.onServiceBound(false)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_PULSE_DEBOUNCE_MS: Long = 3_000L
        private val IGNORED_NOTIFICATION_CATEGORIES = setOf(
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SYSTEM,
            Notification.CATEGORY_TRANSPORT
        )

        fun refreshAndCheckpointNow(context: Context, blocking: Boolean = true): Int {
            val app = context.applicationContext as? KagamiApplication ?: return 0
            return runCatching { app.mediaSessionEngine.refreshAndCheckpointNow(blocking) }.getOrDefault(0)
        }
    }
}
