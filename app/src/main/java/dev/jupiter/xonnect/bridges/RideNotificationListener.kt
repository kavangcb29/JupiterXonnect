package dev.jupiter.xonnect.bridges

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.core.os.BundleCompat
import dev.jupiter.xonnect.state.RideStateStore

/**
 * Captures turn-by-turn navigation notifications (Google Maps, Waze, OsmAnd, Mappls)
 * and wires [MediaSessionTracker] for universal Now Playing info (Apple Music, Spotify, YT Music).
 */
class RideNotificationListener : NotificationListenerService() {

    private val handler = Handler(Looper.getMainLooper())
    private var mediaTracker: MediaSessionTracker? = null
    private var pendingClearRunnable: Runnable? = null
    private var activeNavNotifKey: String? = null
    private var activeCallNotifKey: String? = null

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
        if ((sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        inspectNotification(sbn)
        mediaTracker?.refreshNow(runCatching { activeNotifications }.getOrNull())
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName in NavNotificationParser.DEFAULT_NAV_PACKAGES) {
            if (activeNavNotifKey == null || sbn.key == activeNavNotifKey) {
                // Google Maps periodically cancels and reposts its ongoing notification (~9-13s).
                // Debounce by 12 seconds so the cluster HUD does not blink mid-ride, and ignore promo/secondary removals.
                pendingClearRunnable?.let { handler.removeCallbacks(it) }
                val r = Runnable {
                    val cur = RideStateStore.state.value.activeNav
                    if (cur != null && System.currentTimeMillis() - cur.updatedAtMs >= 11_500L) {
                        activeNavNotifKey = null
                        RideStateStore.setActiveNav(null)
                        RideStateStore.log("SYS", "Navigation cleared after route end")
                    }
                }
                pendingClearRunnable = r
                handler.postDelayed(r, 12_000L)
            }
        } else if (sbn.key == activeCallNotifKey || sbn.notification.category == Notification.CATEGORY_CALL) {
            if (sbn.key == activeCallNotifKey) activeCallNotifKey = null
            RideStateStore.dispatchDialerNotificationRemoved()
        }
        mediaTracker?.refreshNow(runCatching { activeNotifications }.getOrNull())
    }

    private fun inspectNotification(sbn: StatusBarNotification) {
        val extras = sbn.notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val infoText = extras.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString()
        val summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString()
        val titleBig = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }
            .orEmpty()

        val callCheck = classifyCallNotification(sbn, title, text ?: bigText, subText)
        if (callCheck.isIncomingCall) {
            activeCallNotifKey = sbn.key
            RideStateStore.dispatchDialerNotificationPosted(
                title = title,
                text = text ?: bigText,
                subText = subText,
                isExplicitCategoryCall = callCheck.isExplicitCategoryCall,
                hasCallActions = callCheck.hasCallActions,
                actions = callCheck.actions,
            )
            return
        }

        if (sbn.packageName !in NavNotificationParser.DEFAULT_NAV_PACKAGES) return
        if (isNonRouteMapsNotification(sbn, title, text, subText)) return

        val remoteTexts = extractRemoteViewsTexts(sbn)
        val combinedExtras = buildList {
            if (!titleBig.isNullOrBlank()) add(titleBig)
            if (!infoText.isNullOrBlank()) add(infoText)
            if (!summaryText.isNullOrBlank()) add(summaryText)
            addAll(textLines)
            addAll(remoteTexts)
        }
        val rawSub = subText ?: infoText ?: summaryText
        val synthSub = synthesizeSplitSummary(combinedExtras)
        val effectiveSubText = when {
            rawSub.isNullOrBlank() -> synthSub
            synthSub != null &&
                NavNotificationParser.extractEtaMinutes(rawSub) != null &&
                !Regex("""\d+(?:\.\d+)?\s*(?:km|kms|m|mi|ft)\b""", RegexOption.IGNORE_CASE).containsMatchIn(rawSub) &&
                Regex("""\d+(?:\.\d+)?\s*(?:km|kms|m|mi|ft)\b""", RegexOption.IGNORE_CASE).containsMatchIn(synthSub) -> synthSub
            else -> rawSub
        }

        val parsed = NavNotificationParser.parse(
            packageName = sbn.packageName,
            title = title,
            text = text,
            bigText = bigText,
            subText = effectiveSubText,
            extraLines = combinedExtras,
            previousStep = RideStateStore.state.value.activeNav,
        ) ?: return

        activeNavNotifKey = sbn.key
        pendingClearRunnable?.let { handler.removeCallbacks(it) }
        pendingClearRunnable = null
        val prev = RideStateStore.state.value.activeNav
        if (prev == null ||
            prev.distanceToTurnMeters != parsed.distanceToTurnMeters ||
            prev.remainingMeters != parsed.remainingMeters ||
            prev.etaMinutes != parsed.etaMinutes ||
            prev.pictogramId != parsed.pictogramId ||
            prev.clusterLine != parsed.clusterLine
        ) {
            RideStateStore.log(
                "SYS",
                "Nav parsed: turn=${parsed.distanceToTurnMeters}m, rem=${parsed.remainingMeters}m, eta=${parsed.etaMinutes}m, picto=${parsed.pictogramId} [${parsed.clusterLine}]",
            )
        }
        RideStateStore.setActiveNav(parsed)
    }

    @Suppress("DEPRECATION")
    private fun extractRemoteViewsTexts(sbn: StatusBarNotification): List<String> = runCatching {
        val out = mutableListOf<String>()
        val notif = sbn.notification ?: return emptyList()
        val pkgCtx = runCatching {
            createPackageContext(sbn.packageName, Context.CONTEXT_IGNORE_SECURITY)
        }.getOrDefault(applicationContext)

        val views = listOfNotNull(notif.bigContentView, notif.contentView)
        for (rv: RemoteViews in views) {
            runCatching {
                val root = rv.apply(pkgCtx, FrameLayout(pkgCtx))
                collectTextViews(root, out)
            }
        }
        out.distinct()
    }.getOrDefault(emptyList())

    private fun collectTextViews(view: View, out: MutableList<String>) {
        if (view.visibility != View.VISIBLE) return
        if (view is TextView) {
            val s = view.text?.toString()?.trim()
            if (!s.isNullOrBlank() && (s.length > 1 || s[0].isLetterOrDigit())) out += s
        } else if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectTextViews(view.getChildAt(i), out)
            }
        }
    }

    private data class CallNotifCheck(
        val isIncomingCall: Boolean,
        val isExplicitCategoryCall: Boolean,
        val hasCallActions: Boolean,
        val actions: CallNotificationActions,
    )

    private fun extractCallActions(notif: Notification): CallNotificationActions {
        val extras = notif.extras
        var answer = extras?.let {
            BundleCompat.getParcelable(it, Notification.EXTRA_ANSWER_INTENT, PendingIntent::class.java)
        }
        var decline = extras?.let {
            BundleCompat.getParcelable(it, Notification.EXTRA_DECLINE_INTENT, PendingIntent::class.java)
        }
        var hangUp = extras?.let {
            BundleCompat.getParcelable(it, Notification.EXTRA_HANG_UP_INTENT, PendingIntent::class.java)
        }

        notif.actions?.forEach { action ->
            val label = action.title?.toString()?.trim()?.lowercase().orEmpty()
            val intent = action.actionIntent ?: return@forEach
            when {
                answer == null && ("answer" in label || "accept" in label || "pick" in label) ->
                    answer = intent
                decline == null && ("decline" in label || "reject" in label || "dismiss" in label) ->
                    decline = intent
                hangUp == null && ("hang up" in label || "hangup" in label || "end call" in label || label == "end") ->
                    hangUp = intent
            }
        }
        return CallNotificationActions(
            answerIntent = answer,
            declineIntent = decline,
            hangUpIntent = hangUp,
        )
    }

    private fun classifyCallNotification(
        sbn: StatusBarNotification,
        title: String?,
        text: String?,
        subText: String?,
    ): CallNotifCheck {
        val notif = sbn.notification
        val isExplicitCategoryCall = notif.category == Notification.CATEGORY_CALL
        val actions = extractCallActions(notif)
        val hasCallActions = actions.hasAny()
        val isOngoing = (notif.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val ok = CallAndSmsManager.isIncomingCallNotification(
            packageName = sbn.packageName,
            category = notif.category,
            channelId = notif.channelId,
            isOngoing = isOngoing,
            hasFullScreenIntent = notif.fullScreenIntent != null,
            hasCallActions = hasCallActions,
            title = title,
            text = text,
            subText = subText,
        )
        return CallNotifCheck(
            isIncomingCall = ok,
            isExplicitCategoryCall = isExplicitCategoryCall,
            hasCallActions = hasCallActions,
            actions = actions,
        )
    }

    private fun isNonRouteMapsNotification(
        sbn: StatusBarNotification,
        title: String?,
        text: String?,
        subText: String?,
    ): Boolean {
        val notif = sbn.notification
        if ((notif.flags and Notification.FLAG_ONGOING_EVENT) == 0 &&
            notif.category != Notification.CATEGORY_NAVIGATION
        ) {
            return true
        }
        val combined = listOfNotNull(title, text, subText, notif.channelId)
            .joinToString(" ")
            .lowercase()
        return listOf(
            "offline maps",
            "downloading",
            "location sharing",
            "parking location",
            "recommendations",
            "contribute",
            "ask maps",
        ).any { it in combined }
    }

    /**
     * When Google Maps splits ETA ("14 min") and total trip distance ("4.6 km") into separate
     * RemoteViews TextViews while notification subText is empty, join them so NavNotificationParser
     * keeps total distance separate from next-turn distance.
     */
    private fun synthesizeSplitSummary(lines: List<String>): String? {
        val etaLine = lines.firstOrNull { line ->
            val clean = line.replace('\u00A0', ' ').replace('\u202F', ' ').trim().lowercase()
            clean.matches(Regex("""^(?:about\s+)?(?:\d+\s*(?:h|hr|hrs|hour|hours)\s*)?\d+\s*(?:min|mins|minute|minutes)(?:\s*·.*)?$""")) ||
                clean.endsWith(" eta")
        } ?: return null
        val etaIdx = lines.indexOf(etaLine)
        val distRegex = Regex("""^\d+(?:[.,]\d+)?\s*(?:km|m|mi|ft)$""", RegexOption.IGNORE_CASE)
        val adjacentDist = listOfNotNull(
            lines.getOrNull(etaIdx + 1),
            lines.getOrNull(etaIdx - 1),
        ).firstOrNull { cand ->
            cand.replace('\u00A0', ' ').replace('\u202F', ' ').trim().matches(distRegex)
        } ?: return etaLine
        return "$etaLine · $adjacentDist"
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
