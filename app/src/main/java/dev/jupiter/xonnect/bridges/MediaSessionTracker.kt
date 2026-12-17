package dev.jupiter.xonnect.bridges

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import dev.jupiter.xonnect.protocol.ClusterMediaCommand
import dev.jupiter.xonnect.state.NowPlayingTrack
import dev.jupiter.xonnect.state.RideStateStore
import java.io.ByteArrayOutputStream

/**
 * Observes active Android MediaSessions (Apple Music, Spotify, YouTube Music, etc.)
 * using `MediaSessionManager` once Notification Access is granted, with a fallback to
 * Media3 / `MediaStyle` (`CATEGORY_TRANSPORT`) notifications when paused sessions drop out
 * of the active session stack.
 */
class MediaSessionTracker(
    private val context: Context,
    private val listenerComponent: ComponentName,
) {
    private val sessionManager =
        context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager

    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeCallbacks = mutableMapOf<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    private var lastTransportTrack: NowPlayingTrack? = null
    private var lastNotificationToken: MediaSession.Token? = null
    private var lastNotificationActions: Map<ClusterMediaCommand, PendingIntent> = emptyMap()
    private var lastPublishedKey: String? = null
    private var started = false

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        syncControllers(controllers.orEmpty())
    }

    fun start(activeNotifications: Array<StatusBarNotification>? = null) {
        updateFromNotifications(activeNotifications)
        if (started) {
            refreshNow(activeNotifications)
            return
        }
        val mgr = sessionManager ?: return
        runCatching {
            mgr.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent)
            syncControllers(mgr.getActiveSessions(listenerComponent))
            started = true
        }.onFailure {
            RideStateStore.log("SYS", "MediaSession access pending Notification Access: ${it.message}")
        }
    }

    fun refreshNow(activeNotifications: Array<StatusBarNotification>? = null) {
        if (activeNotifications != null) {
            updateFromNotifications(activeNotifications)
        }
        val mgr = sessionManager ?: run {
            publishFallbackIfNeeded()
            return
        }
        runCatching {
            syncControllers(mgr.getActiveSessions(listenerComponent))
        }.onFailure {
            publishFallbackIfNeeded()
        }
    }

    fun stop() {
        synchronized(this) {
            if (!started) return
            started = false
            lastTransportTrack = null
            lastNotificationToken = null
            lastNotificationActions = emptyMap()
            lastPublishedKey = null
            runCatching { sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener) }
            activeCallbacks.values.forEach { (ctrl, cb) ->
                runCatching { ctrl.unregisterCallback(cb) }
            }
            activeCallbacks.clear()
        }
    }

    /**
     * Dispatches playback commands through live [MediaController.TransportControls],
     * falling back to the latest `MediaStyle` notification token or notification `PendingIntent`
     * actions when backgrounded/paused players drop from `getActiveSessions()`.
     */
    fun dispatchTransportCommand(command: ClusterMediaCommand): Boolean {
        val activeList = snapshotControllers().ifEmpty {
            runCatching { sessionManager?.getActiveSessions(listenerComponent).orEmpty() }.getOrDefault(emptyList())
        }.toMutableList()
        lastNotificationToken?.let { fallbackToken ->
            if (activeList.none { it.sessionToken == fallbackToken }) {
                runCatching { MediaController(context, fallbackToken) }.getOrNull()?.let { activeList.add(it) }
            }
        }

        val target = selectControllableSession(activeList)

        if (target != null && canControllerHandle(target, command)) {
            val controls = target.transportControls
            val token = target.sessionToken
            val pb = target.playbackState
            val trackBeforeKey = trackIdentityKey(target.metadata)
            val effectivePosMs = computeEffectivePositionMs(pb)
            val ok = runCatching {
                when (command) {
                    ClusterMediaCommand.PLAY -> controls.play()
                    ClusterMediaCommand.PAUSE -> controls.pause()
                    ClusterMediaCommand.TOGGLE -> {
                        val st = pb?.state
                        if (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING) {
                            controls.pause()
                        } else {
                            controls.play()
                        }
                    }
                    ClusterMediaCommand.NEXT -> controls.skipToNext()
                    ClusterMediaCommand.PREVIOUS -> {
                        controls.skipToPrevious()
                        // Many players (Spotify, Apple Music, YT Music) restart the current song
                        // on the first skipToPrevious() when >3.5s in. Re-skip cleanly only if track didn't change.
                        if (effectivePosMs != null && effectivePosMs > 3_500L) {
                            mainHandler.postDelayed({
                                val liveCtrl = snapshotControllers().firstOrNull { it.sessionToken == token }
                                    ?: runCatching { MediaController(context, token) }.getOrNull()
                                if (liveCtrl != null &&
                                    trackBeforeKey.isNotBlank() &&
                                    trackIdentityKey(liveCtrl.metadata) == trackBeforeKey
                                ) {
                                    runCatching { liveCtrl.transportControls.skipToPrevious() }
                                }
                            }, 320L)
                        }
                    }
                    else -> return false
                }
                true
            }.getOrDefault(false)

            if (ok) {
                RideStateStore.log("SYS", "MediaSession ${command.label} -> ${target.packageName}")
                mainHandler.postDelayed({ refreshNow() }, 180L)
                mainHandler.postDelayed({ refreshNow() }, 500L)
                return true
            }
        }

        val actionIntent = resolveNotificationActionIntent(command, lastNotificationActions, lastTransportTrack?.isPlaying == true)
        if (actionIntent != null) {
            val sent = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val opts = ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                        .toBundle()
                    actionIntent.send(context, 0, null, null, null, null, opts)
                } else {
                    actionIntent.send()
                }
                true
            }.getOrDefault(false)
            if (sent) {
                RideStateStore.log("SYS", "Media notification action ${command.label} sent")
                mainHandler.postDelayed({ refreshNow() }, 180L)
                mainHandler.postDelayed({ refreshNow() }, 500L)
                return true
            }
        }
        return false
    }

    private fun selectControllableSession(activeList: List<MediaController>): MediaController? =
        activeList.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING && it.metadata != null
        } ?: activeList.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: activeList.firstOrNull {
            val st = it.playbackState?.state
            st == PlaybackState.STATE_BUFFERING || st == PlaybackState.STATE_CONNECTING
        } ?: activeList.firstOrNull {
            val st = it.playbackState?.state
            st == PlaybackState.STATE_PAUSED && it.metadata != null
        } ?: activeList.firstOrNull {
            val st = it.playbackState?.state
            it.metadata != null && st != PlaybackState.STATE_STOPPED && st != PlaybackState.STATE_NONE && st != PlaybackState.STATE_ERROR
        } ?: lastNotificationToken?.let { token ->
            activeList.firstOrNull { it.sessionToken == token }
        } ?: activeList.firstOrNull()

    private fun canControllerHandle(ctrl: MediaController, command: ClusterMediaCommand): Boolean {
        val pb = ctrl.playbackState ?: return ctrl.metadata != null
        val st = pb.state
        if (st == PlaybackState.STATE_STOPPED || st == PlaybackState.STATE_NONE || st == PlaybackState.STATE_ERROR) {
            // Stopped/dead sessions rarely respond to TransportControls.play(); let notification/AudioManager wake them.
            return false
        }
        val actions = pb.actions
        if (actions == 0L) return true
        return when (command) {
            ClusterMediaCommand.PLAY -> (actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE)) != 0L
            ClusterMediaCommand.PAUSE -> (actions and (PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)) != 0L
            ClusterMediaCommand.TOGGLE -> (actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)) != 0L
            ClusterMediaCommand.NEXT -> (actions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L
            ClusterMediaCommand.PREVIOUS -> (actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L
            else -> true
        }
    }

    private fun trackIdentityKey(meta: MediaMetadata?): String {
        if (meta == null) return ""
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        return "${title.trim()}|${artist.trim()}"
    }

    private fun computeEffectivePositionMs(pb: PlaybackState?): Long? {
        pb ?: return null
        val base = pb.position
        if (base < 0L) return null
        if (pb.state != PlaybackState.STATE_PLAYING) return base
        val lastUpdate = pb.lastPositionUpdateTime
        if (lastUpdate <= 0L) return base
        val delta = (SystemClock.elapsedRealtime() - lastUpdate).coerceAtLeast(0L)
        val speed = if (pb.playbackSpeed > 0f) pb.playbackSpeed else 1.0f
        return base + (delta * speed).toLong()
    }

    @Synchronized
    private fun syncControllers(controllers: List<MediaController>) {
        val currentTokens = controllers.map { it.sessionToken }.toSet()
        val toRemove = activeCallbacks.keys.filter { it !in currentTokens }
        toRemove.forEach { token ->
            activeCallbacks.remove(token)?.let { (ctrl, cb) ->
                runCatching { ctrl.unregisterCallback(cb) }
            }
        }

        controllers.forEach { ctrl ->
            val token = ctrl.sessionToken
            if (!activeCallbacks.containsKey(token)) {
                val cb = object : MediaController.Callback() {
                    override fun onMetadataChanged(metadata: MediaMetadata?) {
                        publishBest(snapshotControllers())
                    }

                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        publishBest(snapshotControllers())
                    }

                    override fun onSessionDestroyed() {
                        removeDestroyedSession(token)
                    }
                }
                runCatching { ctrl.registerCallback(cb, mainHandler) }
                activeCallbacks[token] = ctrl to cb
            }
        }
        publishBest(controllers)
    }

    @Synchronized
    private fun snapshotControllers(): List<MediaController> =
        activeCallbacks.values.map { it.first }

    @Synchronized
    private fun removeDestroyedSession(token: MediaSession.Token) {
        activeCallbacks.remove(token)?.let { (ctrl, cb) ->
            runCatching { ctrl.unregisterCallback(cb) }
        }
        publishBest(snapshotControllers())
    }

    private fun publishBest(controllers: List<MediaController>) {
        val activeList = snapshotControllers().ifEmpty { controllers }
        val playing = activeList.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING && it.metadata != null
        } ?: activeList.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        }
        val buffering = activeList.firstOrNull {
            val st = it.playbackState?.state
            (st == PlaybackState.STATE_BUFFERING || st == PlaybackState.STATE_CONNECTING) && it.metadata != null
        }
        val best = playing ?: buffering ?: activeList.firstOrNull {
            val st = it.playbackState?.state
            it.metadata != null && st != null && st != PlaybackState.STATE_NONE && st != PlaybackState.STATE_STOPPED && st != PlaybackState.STATE_ERROR
        } ?: activeList.firstOrNull {
            val st = it.playbackState?.state
            it.metadata != null && st != PlaybackState.STATE_STOPPED
        }

        if (best != null) {
            extractFromController(best)?.let {
                setNowPlayingIfChanged(it)
                return
            }
        }

        publishFallbackIfNeeded()
    }

    private fun publishFallbackIfNeeded() {
        setNowPlayingIfChanged(lastTransportTrack)
    }

    private fun setNowPlayingIfChanged(track: NowPlayingTrack?) {
        val key = track?.let { "${it.sourcePackage}|${it.title}|${it.artist}|${it.album}|${it.isPlaying}" }
        if (key != lastPublishedKey) {
            lastPublishedKey = key
            if (track != null) {
                val stateLabel = if (track.isPlaying) "PLAYING" else "PAUSED"
                RideStateStore.log("SYS", "Music [$stateLabel]: ${track.title} — ${track.artist} (${track.sourcePackage})")
            } else {
                RideStateStore.log("SYS", "Music cleared / stopped")
            }
        }
        RideStateStore.setNowPlaying(track)
    }

    private fun extractFromController(ctrl: MediaController): NowPlayingTrack? {
        val meta = ctrl.metadata ?: return null
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: meta.getString(MediaMetadata.METADATA_KEY_AUTHOR)
            ?: meta.getString(MediaMetadata.METADATA_KEY_WRITER)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION)
            ?: ""
        val album = meta.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        if (title.isBlank() && artist.isBlank()) return null

        val pb = ctrl.playbackState
        val st = pb?.state
        val playing = st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
        val durationMs = meta.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
        val rawPos = computeEffectivePositionMs(pb)?.coerceAtLeast(0L) ?: 0L
        val posMs = if (durationMs > 0L) rawPos.coerceAtMost(durationMs) else rawPos
        val speed = pb?.playbackSpeed?.takeIf { it > 0f } ?: if (playing) 1.0f else 0.0f
        val artBmp = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val artBytes = encodeThumbnailJpeg(artBmp)
        return NowPlayingTrack(
            title = title.ifBlank { artist },
            artist = if (title.isNotBlank()) artist else "",
            album = album,
            sourcePackage = ctrl.packageName,
            isPlaying = playing,
            positionMs = posMs,
            durationMs = durationMs,
            playbackSpeed = speed,
            positionUpdatedAtMs = System.currentTimeMillis(),
            artBytes = artBytes,
        )
    }

    private fun encodeThumbnailJpeg(bitmap: Bitmap?): ByteArray? {
        bitmap ?: return null
        return runCatching {
            val maxDim = 96
            val scale = minOf(maxDim.toFloat() / bitmap.width.coerceAtLeast(1), maxDim.toFloat() / bitmap.height.coerceAtLeast(1))
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true,
                )
            } else {
                bitmap
            }
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 78, out)
            if (scaled !== bitmap) scaled.recycle()
            out.toByteArray()
        }.getOrNull()
    }

    private fun updateFromNotifications(notifications: Array<StatusBarNotification>?) {
        val list = notifications ?: return
        val extracted = list.mapNotNull { extractMediaEntry(it) }
        val chosen = extracted.firstOrNull { it.track.isPlaying } ?: extracted.firstOrNull()
        lastTransportTrack = chosen?.track
        lastNotificationToken = chosen?.token
        lastNotificationActions = chosen?.actions.orEmpty()
    }

    private data class MediaNotificationEntry(
        val track: NowPlayingTrack,
        val token: MediaSession.Token?,
        val actions: Map<ClusterMediaCommand, PendingIntent>,
    )

    @Suppress("DEPRECATION")
    private fun extractMediaEntry(sbn: StatusBarNotification): MediaNotificationEntry? {
        val notif = sbn.notification ?: return null
        val extras = notif.extras ?: return null
        val template = extras.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        val isMediaStyle = notif.category == Notification.CATEGORY_TRANSPORT ||
            template.contains("MediaStyle", ignoreCase = true) ||
            extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
        if (!isMediaStyle) return null

        val token = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        } else {
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION)
        }
        val actions = buildMap<ClusterMediaCommand, PendingIntent> {
            notif.actions?.forEach { action ->
                val pi = action.actionIntent ?: return@forEach
                val cmd = mapActionTitleToCommand(action.title?.toString().orEmpty()) ?: return@forEach
                putIfAbsent(cmd, pi)
            }
        }
        var controllerIsPlaying: Boolean? = null
        if (token != null) {
            val ctrl = runCatching { MediaController(context, token) }.getOrNull()
            if (ctrl != null) {
                extractFromController(ctrl)?.let { track ->
                    return MediaNotificationEntry(track = track, token = token, actions = actions)
                }
                ctrl.playbackState?.state?.let { st ->
                    if (st == PlaybackState.STATE_STOPPED || st == PlaybackState.STATE_NONE) {
                        return null
                    }
                    controllerIsPlaying = st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
                }
            }
        }

        val actionTitles = notif.actions?.mapNotNull { it.title?.toString() }.orEmpty()
        val track = extractFromNotificationFields(
            packageName = sbn.packageName,
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString(),
            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            actionTitles = actionTitles,
            controllerIsPlaying = controllerIsPlaying,
        ) ?: return null
        return MediaNotificationEntry(track = track, token = token, actions = actions)
    }

    companion object {
        internal fun mapActionTitleToCommand(rawTitle: String): ClusterMediaCommand? {
            val t = rawTitle.trim().lowercase()
            if (t.isBlank()) return null
            return when {
                "prev" in t || "rewind" in t || "skip back" in t || "previous" in t -> ClusterMediaCommand.PREVIOUS
                "next" in t || "forward" in t || "skip forward" in t -> ClusterMediaCommand.NEXT
                "pause" in t -> ClusterMediaCommand.PAUSE
                "play" in t -> ClusterMediaCommand.PLAY
                else -> null
            }
        }

        internal fun <T> resolveNotificationActionIntent(
            command: ClusterMediaCommand,
            actions: Map<ClusterMediaCommand, T>,
            isCurrentlyPlaying: Boolean,
        ): T? = when (command) {
            ClusterMediaCommand.TOGGLE ->
                if (isCurrentlyPlaying) {
                    actions[ClusterMediaCommand.PAUSE] ?: actions[ClusterMediaCommand.PLAY]
                } else {
                    actions[ClusterMediaCommand.PLAY] ?: actions[ClusterMediaCommand.PAUSE]
                }
            else -> actions[command]
        }

        internal fun extractFromNotificationFields(
            packageName: String,
            title: String?,
            text: String?,
            subText: String?,
            actionTitles: List<String>,
            controllerIsPlaying: Boolean? = null,
        ): NowPlayingTrack? {
            val cleanTitle = title?.trim().orEmpty()
            val cleanArtist = text?.trim().orEmpty()
            if (cleanTitle.isBlank() && cleanArtist.isBlank()) return null

            val isPlaying = controllerIsPlaying ?: actionTitles.any {
                it.contains("pause", ignoreCase = true)
            }
            return NowPlayingTrack(
                title = cleanTitle.ifBlank { cleanArtist },
                artist = if (cleanTitle.isNotBlank()) cleanArtist else "",
                album = subText?.trim().orEmpty(),
                sourcePackage = packageName,
                isPlaying = isPlaying,
            )
        }
    }
}
