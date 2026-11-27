package dev.jupiter.xonnect.bridges

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.service.notification.StatusBarNotification
import dev.jupiter.xonnect.state.NowPlayingTrack
import dev.jupiter.xonnect.state.RideStateStore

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

    private val activeCallbacks = mutableMapOf<String, Pair<MediaController, MediaController.Callback>>()
    private var lastTransportTrack: NowPlayingTrack? = null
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
        if (!started) return
        started = false
        lastTransportTrack = null
        runCatching { sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener) }
        activeCallbacks.values.forEach { (ctrl, cb) ->
            runCatching { ctrl.unregisterCallback(cb) }
        }
        activeCallbacks.clear()
    }

    private fun syncControllers(controllers: List<MediaController>) {
        val currentTokens = controllers.map { it.packageName }.toSet()
        val toRemove = activeCallbacks.keys.filter { it !in currentTokens }
        toRemove.forEach { pkg ->
            activeCallbacks.remove(pkg)?.let { (ctrl, cb) ->
                runCatching { ctrl.unregisterCallback(cb) }
            }
        }

        controllers.forEach { ctrl ->
            if (!activeCallbacks.containsKey(ctrl.packageName)) {
                val cb = object : MediaController.Callback() {
                    override fun onMetadataChanged(metadata: MediaMetadata?) {
                        publishBest(activeCallbacks.values.map { it.first })
                    }

                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        publishBest(activeCallbacks.values.map { it.first })
                    }
                }
                ctrl.registerCallback(cb)
                activeCallbacks[ctrl.packageName] = ctrl to cb
            }
        }
        publishBest(controllers)
    }

    private fun publishBest(controllers: List<MediaController>) {
        val activeList = activeCallbacks.values.map { it.first }.ifEmpty { controllers }
        val playing = activeList.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        }
        val best = playing ?: activeList.firstOrNull {
            it.metadata != null && it.playbackState?.state != PlaybackState.STATE_NONE
        } ?: activeList.firstOrNull { it.metadata != null }

        if (best != null) {
            extractFromController(best)?.let {
                RideStateStore.setNowPlaying(it)
                return
            }
        }

        publishFallbackIfNeeded()
    }

    private fun publishFallbackIfNeeded() {
        RideStateStore.setNowPlaying(lastTransportTrack)
    }

    private fun extractFromController(ctrl: MediaController): NowPlayingTrack? {
        val meta = ctrl.metadata ?: return null
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        val album = meta.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        if (title.isBlank() && artist.isBlank()) return null

        return NowPlayingTrack(
            title = title,
            artist = artist,
            album = album,
            sourcePackage = ctrl.packageName,
            isPlaying = ctrl.playbackState?.state == PlaybackState.STATE_PLAYING,
        )
    }

    private fun updateFromNotifications(notifications: Array<StatusBarNotification>?) {
        val list = notifications ?: return
        val candidates = list.mapNotNull { extractFromMediaNotification(it) }
        lastTransportTrack = candidates.firstOrNull { it.isPlaying } ?: candidates.firstOrNull()
    }

    @Suppress("DEPRECATION")
    private fun extractFromMediaNotification(sbn: StatusBarNotification): NowPlayingTrack? {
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
        if (token != null) {
            runCatching {
                extractFromController(MediaController(context, token))
            }.getOrNull()?.let { return it }
        }

        val actionTitles = notif.actions?.mapNotNull { it.title?.toString() }.orEmpty()
        return extractFromNotificationFields(
            packageName = sbn.packageName,
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            actionTitles = actionTitles,
        )
    }

    companion object {
        internal fun extractFromNotificationFields(
            packageName: String,
            title: String?,
            text: String?,
            subText: String?,
            actionTitles: List<String>,
        ): NowPlayingTrack? {
            val cleanTitle = title?.trim().orEmpty()
            val cleanArtist = text?.trim().orEmpty()
            if (cleanTitle.isBlank() && cleanArtist.isBlank()) return null

            val isPlaying = actionTitles.any { it.contains("pause", ignoreCase = true) }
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
