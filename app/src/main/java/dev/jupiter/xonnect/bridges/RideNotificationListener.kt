package dev.jupiter.xonnect.bridges

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import dev.jupiter.xonnect.calls.CallNotificationExtractor
import dev.jupiter.xonnect.nav.MapsTurnIconReader
import dev.jupiter.xonnect.nav.NavIconClassifier
import dev.jupiter.xonnect.nav.NavNotificationParser
import dev.jupiter.xonnect.nav.NavRouteTracker
import dev.jupiter.xonnect.protocol.ClusterMediaCommand
import dev.jupiter.xonnect.state.MediaControlObserver
import dev.jupiter.xonnect.state.RideStateStore
import java.util.concurrent.Executors

/**
 * System NotificationListenerService routing notifications cleanly into three independent modules:
 * 1. Calling (`CallNotificationExtractor` -> `RideStateStore` -> `CallControlManager`)
 * 2. Navigation (`MapsTurnIconReader` + `NavNotificationParser` + `NavRouteTracker` -> `RideStateStore`)
 * 3. Music (`MediaSessionTracker`)
 */
class RideNotificationListener : NotificationListenerService() {

    private val handler = Handler(Looper.getMainLooper())
    private var mediaTracker: MediaSessionTracker? = null
    private lateinit var turnIconReader: MapsTurnIconReader
    private val navRouteTracker = NavRouteTracker()
    private val iconWarmExecutor = Executors.newSingleThreadExecutor()
    private var pendingNavClear: Runnable? = null
    private var navStaleWatchdog: Runnable? = null
    private var replayRunnable: Runnable? = null
    private var replayAttempts: Int = 0
    private var replayActiveCheck: (() -> Boolean)? = null

    private var activeNavKey: String? = null
    private var activeNavPackage: String? = null
    private var activeCallKey: String? = null
    private var lastNavRawLogAtMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        turnIconReader = MapsTurnIconReader(applicationContext)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        listenerBound = true
        RideStateStore.setNotificationAccessEnabled(true)
        RideStateStore.log("SYS", "NotificationListener connected (Nav Icons, Calls & Media ready)")

        // Pre-warm Google Maps maneuver drawable templates off the binder thread.
        runCatching { iconWarmExecutor.execute { runCatching { turnIconReader.warmUp() } } }

        val tracker = mediaTracker ?: MediaSessionTracker(
            applicationContext,
            ComponentName(this, RideNotificationListener::class.java),
        ).also { mediaTracker = it }

        val current = runCatching { activeNotifications }.getOrNull()
        tracker.start(current)
        RideStateStore.setMediaControlObserver(
            object : MediaControlObserver {
                override fun dispatchCommand(command: ClusterMediaCommand): Boolean =
                    tracker.dispatchTransportCommand(command)
            },
        )

        // Immediately inspect any live route or ongoing call already sitting in the notification shade.
        current?.forEach { inspectNotification(it) }
    }

    override fun onListenerDisconnected() {
        listenerBound = false
        if (instance === this) instance = null
        pendingNavClear?.let { handler.removeCallbacks(it) }
        navStaleWatchdog?.let { handler.removeCallbacks(it) }
        replayRunnable?.let { handler.removeCallbacks(it) }
        RideStateStore.setMediaControlObserver(null)
        mediaTracker?.stop()
        RideStateStore.setNotificationAccessEnabled(false)
        RideStateStore.log("SYS", "NotificationListener disconnected — requesting rebind")
        requestRebind(applicationContext)
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        runCatching { iconWarmExecutor.shutdownNow() }
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if ((sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        inspectNotification(sbn)
        mediaTracker?.refreshNow(runCatching { activeNotifications }.getOrNull())
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        val pkg = sbn.packageName

        if (pkg in NavNotificationParser.DEFAULT_NAV_PACKAGES) {
            if (activeNavKey == null || sbn.key == activeNavKey) {
                activeNavKey = null
                pendingNavClear?.let { handler.removeCallbacks(it) }
                val clearTask = Runnable {
                    if (hasLiveNavNotification(activeNavPackage ?: pkg)) {
                        return@Runnable
                    }
                    val cur = RideStateStore.state.value.activeNav
                    if (cur != null && System.currentTimeMillis() - cur.updatedAtMs >= 11_000L) {
                        activeNavPackage = null
                        navRouteTracker.reset()
                        RideStateStore.setActiveNav(null)
                        RideStateStore.log("SYS", "Navigation ended")
                    }
                }
                pendingNavClear = clearTask
                handler.postDelayed(clearTask, 12_000L)
            }
        } else if (sbn.key == activeCallKey || sbn.notification.category == Notification.CATEGORY_CALL) {
            val anotherCallAlive = runCatching { activeNotifications }.getOrNull().orEmpty().any {
                it.key != sbn.key && it.notification?.category == Notification.CATEGORY_CALL
            }
            if (!anotherCallAlive) {
                activeCallKey = null
                RideStateStore.dispatchDialerNotificationRemoved()
            }
        }

        mediaTracker?.refreshNow(runCatching { activeNotifications }.getOrNull())
    }

    private fun inspectNotification(sbn: StatusBarNotification) {
        // Section 2: Calling
        val callExtracted = runCatching { CallNotificationExtractor.extract(applicationContext, sbn) }.getOrNull()
        if (callExtracted != null) {
            activeCallKey = sbn.key
            RideStateStore.dispatchDialerNotificationPosted(callExtracted)
            return
        }

        // Section 1: Navigation
        if (sbn.packageName !in NavNotificationParser.DEFAULT_NAV_PACKAGES) return
        val notif = sbn.notification ?: return
        val extras = notif.extras ?: return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val infoText = extras.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString()
        val summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString()
        val titleBig = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()
        val shortCritical = extras.getCharSequence("android.shortCriticalText")?.toString()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }
            .orEmpty()

        if (isNonRouteMapsNotification(notif, title, text, subText)) return

        val progress = runCatching { extras.getInt(Notification.EXTRA_PROGRESS, -1) }.getOrDefault(-1)
        val progressMax = runCatching { extras.getInt(Notification.EXTRA_PROGRESS_MAX, -1) }.getOrDefault(-1)

        // Extract turn arrow bitmap (`getLargeIcon()`, `EXTRA_LARGE_ICON`, or `RemoteViews` `ImageView`).
        val largeIcon = notif.getLargeIcon()
        @Suppress("DEPRECATION")
        val legacyLargeBitmap = extras.getParcelable(Notification.EXTRA_LARGE_ICON) as? Bitmap

        val rvData = extractRemoteViewsData(sbn)
        val fallbackRvBmp = if (largeIcon == null && legacyLargeBitmap == null) rvData.arrowBitmap else null
        val iconMatch = runCatching {
            turnIconReader.classify(
                packageName = sbn.packageName,
                largeIcon = largeIcon,
                legacyLargeBitmap = legacyLargeBitmap ?: fallbackRvBmp,
                smallIcon = notif.smallIcon,
            )
        }.getOrNull()

        val extraLines = buildList {
            if (!titleBig.isNullOrBlank()) add(titleBig)
            if (!infoText.isNullOrBlank()) add(infoText)
            if (!summaryText.isNullOrBlank()) add(summaryText)
            if (!shortCritical.isNullOrBlank()) add(shortCritical)
            addAll(textLines)
            addAll(rvData.texts)
        }.distinct()

        val effectiveSub = listOfNotNull(
            subText?.takeIf { it.isNotBlank() },
            infoText?.takeIf { it.isNotBlank() },
            summaryText?.takeIf { it.isNotBlank() },
            shortCritical?.takeIf { it.isNotBlank() },
        ).firstOrNull()

        val isCountDown = extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false)
        val countdownWhenMs = if (isCountDown && notif.`when` > 0L) notif.`when` else null

        val parsed = NavNotificationParser.parse(
            packageName = sbn.packageName,
            title = title,
            text = text,
            bigText = bigText,
            subText = effectiveSub,
            extraLines = extraLines,
            previousStep = RideStateStore.state.value.activeNav,
            countdownWhenMs = countdownWhenMs,
            iconPictogramId = iconMatch?.pictogramId,
            iconSource = iconMatch?.source.orEmpty(),
            progress = progress,
            progressMax = progressMax,
        )

        val step = navRouteTracker.update(
            parsed = parsed,
            progress = progress,
            progressMax = progressMax,
            hasTurnIcon = (largeIcon != null || legacyLargeBitmap != null || fallbackRvBmp != null),
        )

        val nowMs = System.currentTimeMillis()
        val prev = RideStateStore.state.value.activeNav
        if ((step == null || prev == null || step.remainingMeters <= 0) && nowMs - lastNavRawLogAtMs >= 6_000L) {
            lastNavRawLogAtMs = nowMs
            RideStateStore.log(
                "SYS",
                "Nav raw (${sbn.packageName}): title='${title.orEmpty()}' text='${text.orEmpty()}' sub='${effectiveSub.orEmpty()}' prog=$progress/$progressMax icon=${iconMatch?.detail ?: "none"} (${turnIconReader.templateCount} tpl)",
            )
        }
        step ?: return

        activeNavKey = sbn.key
        activeNavPackage = sbn.packageName
        pendingNavClear?.let { handler.removeCallbacks(it) }
        pendingNavClear = null
        scheduleNavStaleWatchdog(sbn.packageName)

        if (prev == null ||
            prev.distanceToTurnMeters != step.distanceToTurnMeters ||
            prev.remainingMeters != step.remainingMeters ||
            prev.etaMinutes != step.etaMinutes ||
            prev.pictogramId != step.pictogramId ||
            prev.clusterLine != step.clusterLine
        ) {
            RideStateStore.log(
                "SYS",
                "Nav step [${step.maneuverSource}]: turn=${step.distanceToTurnMeters}m total=${step.remainingMeters}m eta=${step.etaMinutes}m picto=${step.pictogramId} '${step.clusterLine}'",
            )
        }
        RideStateStore.setActiveNav(step)
    }

    private fun hasLiveNavNotification(pkg: String): Boolean = runCatching {
        activeNotifications.orEmpty().any { sbn ->
            if (sbn.packageName != pkg) return@any false
            val n = sbn.notification ?: return@any false
            val extras = n.extras ?: return@any false
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
            !isNonRouteMapsNotification(n, title, text, subText)
        }
    }.getOrDefault(false)

    private fun isNonRouteMapsNotification(
        notif: Notification,
        title: String?,
        text: String?,
        subText: String?,
    ): Boolean {
        if ((notif.flags and Notification.FLAG_ONGOING_EVENT) == 0 &&
            notif.category != Notification.CATEGORY_NAVIGATION
        ) {
            return true
        }
        val combined = listOfNotNull(title, text, subText, notif.channelId).joinToString(" ").lowercase()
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

    private data class RemoteViewsData(
        val texts: List<String> = emptyList(),
        val arrowBitmap: Bitmap? = null,
    )

    @Suppress("DEPRECATION")
    private fun extractRemoteViewsData(sbn: StatusBarNotification): RemoteViewsData = runCatching {
        val notif = sbn.notification ?: return RemoteViewsData()
        val pkgCtx = runCatching {
            createPackageContext(sbn.packageName, Context.CONTEXT_IGNORE_SECURITY)
        }.getOrDefault(applicationContext)
        val themedPkgCtx = ContextThemeWrapper(pkgCtx, android.R.style.Theme_DeviceDefault_DayNight)

        val texts = mutableListOf<String>()
        var foundBitmap: Bitmap? = null
        val views = listOfNotNull(notif.bigContentView, notif.contentView, notif.headsUpContentView)
        for (rv: RemoteViews in views) {
            for (ctx in listOf(themedPkgCtx, pkgCtx, applicationContext)) {
                val ok = runCatching {
                    val root = rv.apply(ctx, FrameLayout(ctx))
                    collectRemoteViews(root, texts) { bmp ->
                        if (foundBitmap == null) foundBitmap = bmp
                    }
                    true
                }.getOrDefault(false)
                if (ok) break
            }
        }
        RemoteViewsData(texts = texts.distinct(), arrowBitmap = foundBitmap)
    }.getOrDefault(RemoteViewsData())

    private fun collectRemoteViews(
        view: View,
        outTexts: MutableList<String>,
        onBitmap: (Bitmap) -> Unit,
    ) {
        if (view.visibility != View.VISIBLE) return
        when (view) {
            is TextView -> {
                val s = view.text?.toString()?.trim()
                if (!s.isNullOrBlank() && (s.length > 1 || s[0].isLetterOrDigit())) {
                    outTexts += s
                } else {
                    val cd = view.contentDescription?.toString()?.trim()
                    if (!cd.isNullOrBlank() && cd.any { it.isDigit() }) outTexts += cd
                }
            }
            is ImageView -> {
                val w = view.width.takeIf { it > 0 } ?: view.drawable?.intrinsicWidth ?: 0
                val h = view.height.takeIf { it > 0 } ?: view.drawable?.intrinsicHeight ?: 0
                if (w >= 32 && h >= 32 && view.drawable != null) {
                    val d = view.drawable
                    val bmp = (d as? BitmapDrawable)?.bitmap ?: runCatching {
                        Bitmap.createBitmap(w.coerceAtMost(160), h.coerceAtMost(160), Bitmap.Config.ARGB_8888).also {
                            d.setBounds(0, 0, it.width, it.height)
                            d.draw(Canvas(it))
                        }
                    }.getOrNull()
                    if (bmp != null) onBitmap(bmp)
                }
            }
            else -> {
                if (view is ViewGroup) {
                    for (i in 0 until view.childCount) {
                        collectRemoteViews(view.getChildAt(i), outTexts, onBitmap)
                    }
                }
            }
        }
    }

    private fun scheduleNavStaleWatchdog(pkg: String) {
        navStaleWatchdog?.let { handler.removeCallbacks(it) }
        val task = Runnable {
            if (!hasLiveNavNotification(pkg)) {
                activeNavKey = null
                activeNavPackage = null
                navRouteTracker.reset()
                RideStateStore.setActiveNav(null)
                RideStateStore.log("SYS", "Navigation cleared (180s screen-off watchdog)")
            } else {
                scheduleNavStaleWatchdog(pkg)
            }
        }
        navStaleWatchdog = task
        handler.postDelayed(task, NAV_STALE_WATCHDOG_MS)
    }

    private fun startReconnectReplay(isScooterStillActive: () -> Boolean) {
        replayRunnable?.let { handler.removeCallbacks(it) }
        replayAttempts = 0
        replayActiveCheck = isScooterStillActive

        val task = object : Runnable {
            override fun run() {
                val stillActive = replayActiveCheck?.invoke() ?: true
                if (!stillActive) {
                    replayRunnable = null
                    return
                }
                val current = runCatching { activeNotifications }.getOrNull()
                mediaTracker?.refreshNow(current)
                current?.forEach { inspectNotification(it) }

                val nav = RideStateStore.state.value.activeNav
                val hasUsableRoute = nav != null && nav.distanceToTurnMeters >= 0
                if (!hasUsableRoute && replayAttempts < REPLAY_MAX_ATTEMPTS) {
                    replayAttempts++
                    handler.postDelayed(this, REPLAY_RETRY_MS)
                } else {
                    replayRunnable = null
                }
            }
        }
        replayRunnable = task
        handler.post(task)
    }

    companion object {
        private const val NAV_STALE_WATCHDOG_MS = 180_000L
        private const val REPLAY_RETRY_MS = 2_000L
        private const val REPLAY_MAX_ATTEMPTS = 30

        @Volatile
        private var instance: RideNotificationListener? = null
        @Volatile
        private var listenerBound: Boolean = false

        fun isAccessEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                ?: return false
            val target = ComponentName(context, RideNotificationListener::class.java).flattenToString()
            return flat.split(":").any { it.equals(target, ignoreCase = true) }
        }

        fun requestRebind(context: Context) {
            if (listenerBound || !isAccessEnabled(context)) return
            runCatching {
                requestRebind(ComponentName(context, RideNotificationListener::class.java))
                RideStateStore.log("SYS", "NotificationListener rebind requested")
            }.onFailure { err ->
                RideStateStore.log("SYS", "NotificationListener rebind skipped: ${err.message}")
            }
        }

        /**
         * Persistently replays live shade notifications (Maps/Calls/Media) upon BLE connect/reconnect.
         * Retries every 2s up to 60s when Maps is momentarily silent or mid-repost (`TVSRideCompanion`).
         */
        fun replayActiveOnConnect(context: Context, isScooterStillActive: () -> Boolean) {
            requestRebind(context)
            val listener = instance ?: return
            listener.startReconnectReplay(isScooterStillActive)
        }
    }
}
