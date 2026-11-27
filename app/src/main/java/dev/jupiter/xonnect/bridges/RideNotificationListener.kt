package dev.jupiter.xonnect.bridges

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.jupiter.xonnect.state.RideStateStore

/**
 * Captures turn-by-turn navigation notifications (Google Maps, Waze, OsmAnd, Mappls)
 * and wires [MediaSessionTracker] for universal Now Playing info (Apple Music, Spotify, YT Music).
 */
class RideNotificationListener : NotificationListenerService() {

    private val handler = Handler(Looper.getMainLooper())
    private var mediaTracker: MediaSessionTracker? = null
    private var pendingClearRunnable: Runnable? = null

    override fun onListenerConnected() {
        super.onListenerConnected()
        RideStateStore.setNotificationAccessEnabled(true)
        RideStateStore.log("SYS", "NotificationListener connected (Nav + MediaSession ready)")

        val tracker = mediaTracker ?: MediaSessionTracker(
            applicationContext,
            ComponentName(this, RideNotificationListener::class.java),
        ).also { mediaTracker = it }
        val current = runCatching { activeNotifications }.getOrNull()
        tracker.start(current)

        current?.forEach { inspectNotification(it) }
    }

    override fun onListenerDisconnected() {
        mediaTracker?.stop()
        RideStateStore.setNotificationAccessEnabled(false)
        RideStateStore.log("SYS", "NotificationListener disconnected")
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        inspectNotification(sbn)
        mediaTracker?.refreshNow(runCatching { activeNotifications }.getOrNull())
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName in NavNotificationParser.DEFAULT_NAV_PACKAGES) {
            // Google Maps periodically cancels and reposts its ongoing notification (~9-13s).
            // Debounce by 12 seconds so the cluster HUD does not blink mid-ride.
            pendingClearRunnable?.let { handler.removeCallbacks(it) }
            val r = Runnable {
                val cur = RideStateStore.state.value.activeNav
                if (cur != null && System.currentTimeMillis() - cur.updatedAtMs >= 11_500L) {
                    RideStateStore.setActiveNav(null)
                    RideStateStore.log("SYS", "Navigation cleared after route end")
                }
            }
            pendingClearRunnable = r
            handler.postDelayed(r, 12_000L)
        }
        mediaTracker?.refreshNow(runCatching { activeNotifications }.getOrNull())
    }

    private fun inspectNotification(sbn: StatusBarNotification) {
        if (sbn.packageName !in NavNotificationParser.DEFAULT_NAV_PACKAGES) return
        val extras = sbn.notification.extras ?: return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()

        val parsed = NavNotificationParser.parse(
            packageName = sbn.packageName,
            title = title,
            text = text,
            bigText = bigText,
            subText = subText,
        ) ?: return

        pendingClearRunnable?.let { handler.removeCallbacks(it) }
        pendingClearRunnable = null
        RideStateStore.setActiveNav(parsed)
    }

    companion object {
        fun isAccessEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                ?: return false
            val target = ComponentName(context, RideNotificationListener::class.java).flattenToString()
            return flat.split(":").any { it.equals(target, ignoreCase = true) }
        }
    }
}
