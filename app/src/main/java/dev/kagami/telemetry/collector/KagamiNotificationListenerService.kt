package dev.kagami.telemetry.collector

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.kagami.telemetry.KagamiApplication
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.ui.components.TelemetryFormatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight NotificationListenerService used STRICTLY as the system privilege key
 * for [MediaSessionManager.addOnActiveSessionsChangedListener].
 *
 * PRIVACY GUARANTEE:
 * [onNotificationPosted] and [onNotificationRemoved] are intentionally empty — regular
 * notifications, messages, titles, and notification extras are NEVER read or persisted.
 */
class KagamiNotificationListenerService : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val accumulator = MediaSessionAccumulator()
    private val trackedControllers = ConcurrentHashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    private val pauseFlushJobs = ConcurrentHashMap<String, Job>()
    private val discoveredQueueKeys = ConcurrentHashMap.newKeySet<String>()

    private var mediaSessionManager: MediaSessionManager? = null
    private var sessionsChangedListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var settingsWatchJob: Job? = null

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // Intentionally empty: ordinary notifications and message texts are NEVER read or stored.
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
        MediaSessionLiveRegistry.setConnected(true)

        val manager = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        mediaSessionManager = manager
        if (manager == null) return

        val component = ComponentName(this, KagamiNotificationListenerService::class.java)
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            syncControllers(controllers.orEmpty())
        }
        sessionsChangedListener = listener

        runCatching {
            manager.addOnActiveSessionsChangedListener(listener, component)
            val initial = manager.getActiveSessions(component)
            syncControllers(initial)
        }

        val app = applicationContext as? KagamiApplication
        if (app != null) {
            settingsWatchJob?.cancel()
            settingsWatchJob = scope.launch {
                app.prefsStore.settings.collect { settings ->
                    if (!settings.mediaTrackingEnabled) {
                        val flushed = accumulator.flushAll(System.currentTimeMillis())
                        // Flush already accumulated sessions only if tracking was just turned off;
                        // do not start new recording while disabled.
                        flushed.forEach { persistSession(app, it) }
                    } else {
                        app.prefsStore.markMediaTrackingVerified(System.currentTimeMillis())
                        // Seed currently playing controllers immediately when user flips toggle ON
                        trackedControllers.values.forEach { (controller, _) ->
                            handleControllerUpdate(controller, System.currentTimeMillis())
                            harvestQueueIfAvailable(controller)
                        }
                    }
                }
            }
        }
    }

    override fun onListenerDisconnected() {
        teardownMediaSessions()
        MediaSessionLiveRegistry.setConnected(false)
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        teardownMediaSessions()
        MediaSessionLiveRegistry.setConnected(false)
        scope.cancel()
        super.onDestroy()
    }

    private fun syncControllers(activeList: List<MediaController>) {
        val nowMs = System.currentTimeMillis()
        val activeTokens = activeList.map { it.sessionToken }.toSet()

        // Detach controllers that disappeared
        val removedTokens = trackedControllers.keys.filter { it !in activeTokens }
        for (token in removedTokens) {
            val removed = trackedControllers.remove(token) ?: continue
            val (controller, callback) = removed
            runCatching { controller.unregisterCallback(callback) }
            pauseFlushJobs.remove(controller.packageName)?.cancel()
            val completed = accumulator.onSessionRemoved(controller.packageName, nowMs)
            if (completed != null) {
                persistIfEnabled(completed)
            }
        }

        // Attach callbacks to newly appeared controllers
        for (controller in activeList) {
            val token = controller.sessionToken
            if (trackedControllers.containsKey(token)) continue
            val callback = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    handleControllerUpdate(controller, System.currentTimeMillis())
                    harvestQueueIfAvailable(controller)
                }

                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    handleControllerUpdate(controller, System.currentTimeMillis())
                }

                override fun onQueueChanged(queue: MutableList<MediaSession.QueueItem>?) {
                    harvestQueueIfAvailable(controller, queue)
                }

                override fun onSessionDestroyed() {
                    val detached = trackedControllers.remove(token)
                    detached?.let { (ctrl, cb) -> runCatching { ctrl.unregisterCallback(cb) } }
                    pauseFlushJobs.remove(controller.packageName)?.cancel()
                    val completed = accumulator.onSessionRemoved(controller.packageName, System.currentTimeMillis())
                    if (completed != null) {
                        persistIfEnabled(completed)
                    }
                    publishLiveSessions()
                }
            }
            trackedControllers[token] = controller to callback
            runCatching { controller.registerCallback(callback) }
            handleControllerUpdate(controller, nowMs)
            harvestQueueIfAvailable(controller)
        }

        publishLiveSessions()
    }

    private fun handleControllerUpdate(controller: MediaController, nowMs: Long) {
        publishLiveSessions()

        val app = applicationContext as? KagamiApplication ?: return
        if (!app.prefsStore.settings.value.mediaTrackingEnabled) return

        val pkg = controller.packageName ?: return
        val pb = controller.playbackState
        val pbState = pb?.state ?: PlaybackState.STATE_NONE
        val isPlaying = pbState == PlaybackState.STATE_PLAYING
        val isBuffering = pbState == PlaybackState.STATE_BUFFERING || pbState == PlaybackState.STATE_CONNECTING
        val isTerminalStop = pbState == PlaybackState.STATE_STOPPED ||
            pbState == PlaybackState.STATE_NONE ||
            pbState == PlaybackState.STATE_ERROR
        val positionMs = pb?.position?.takeIf { it >= 0L }

        val trackKey = extractTrackKey(pkg, controller.metadata)
        val audioOut = currentAudioOutput()
        val isLiked = detectLikedState(controller.metadata, pb)

        val completed = accumulator.onPlaybackUpdate(
            packageName = pkg,
            isPlaying = isPlaying,
            isTerminalStop = isTerminalStop,
            trackKey = trackKey,
            audioOutput = audioOut,
            nowMs = nowMs,
            playbackPositionMs = positionMs,
            isLiked = isLiked
        )

        if (isPlaying || isTerminalStop) {
            pauseFlushJobs.remove(pkg)?.cancel()
        } else {
            // Event-driven delayed flush for pauses >= 5s (longer tolerance for transient buffering)
            pauseFlushJobs.remove(pkg)?.cancel()
            val delayMs = if (isBuffering) {
                MediaSessionAccumulator.PAUSE_MERGE_THRESHOLD_MS + 10_000L
            } else {
                MediaSessionAccumulator.PAUSE_MERGE_THRESHOLD_MS + 400L
            }
            pauseFlushJobs[pkg] = scope.launch {
                delay(delayMs)
                val expired = accumulator.flushExpiredPaused(System.currentTimeMillis())
                expired.forEach { persistIfEnabled(it) }
            }
        }

        completed.forEach { persistIfEnabled(it) }
        publishLiveSessions()
    }

    /**
     * Passively harvests surrounding tracks from `MediaController.getQueue()` (up to 30 items around
     * the currently active queue entry) so playing 1 song in a queue-publishing player (e.g. Lane /
     * Media3 / ExoPlayer / YouTube Music) discovers neighboring playlist tracks with zero polling.
     */
    private fun harvestQueueIfAvailable(
        controller: MediaController,
        explicitQueue: List<MediaSession.QueueItem>? = null
    ) {
        val app = applicationContext as? KagamiApplication ?: return
        if (!app.prefsStore.settings.value.mediaTrackingEnabled) return
        val pkg = controller.packageName ?: return
        val queue = explicitQueue ?: runCatching { controller.queue }.getOrNull() ?: return
        if (queue.isEmpty()) return

        val activeId = controller.playbackState?.activeQueueItemId ?: MediaSession.QueueItem.UNKNOWN_ID.toLong()
        val activeIdx = if (activeId != MediaSession.QueueItem.UNKNOWN_ID.toLong()) {
            queue.indexOfFirst { it.queueId == activeId }
        } else {
            -1
        }
        val slice = if (activeIdx >= 0) {
            val from = (activeIdx - QUEUE_RADIUS).coerceAtLeast(0)
            val to = (activeIdx + QUEUE_RADIUS + 1).coerceAtMost(queue.size)
            queue.subList(from, to)
        } else {
            queue.take(MAX_QUEUE_HARVEST_ITEMS)
        }

        val nowMs = System.currentTimeMillis()
        val audioOut = currentAudioOutput()
        val newItems = ArrayList<MediaSessionMeta>()
        for (item in slice) {
            val desc = item.description ?: continue
            val title = desc.title?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val artist = desc.subtitle?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            val album = desc.description?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            val dedupKey = "$pkg|${artist.orEmpty().lowercase()}|${title.lowercase()}"
            if (discoveredQueueKeys.size > 4_000) {
                discoveredQueueKeys.clear()
            }
            if (discoveredQueueKeys.add(dedupKey)) {
                newItems += MediaSessionMeta(
                    artist = artist,
                    title = title,
                    album = album,
                    trackDurMs = null,
                    audioOut = audioOut
                )
            }
        }
        if (newItems.isEmpty()) return

        scope.launch {
            runCatching {
                val baseTs = nowMs
                newItems.forEachIndexed { idx, meta ->
                    app.repository.insertSingleEvent(
                        kind = EventKind.MEDIA_QUEUE_DISCOVERY,
                        tsMs = baseTs + idx.toLong(),
                        valInt = 0L,
                        metaJson = MediaSessionAccumulator.encodeMeta(meta),
                        packageName = pkg
                    )
                }
            }
        }
    }

    private fun publishLiveSessions() {
        val nowMs = System.currentTimeMillis()
        val audioOut = currentAudioOutput()
        val live = trackedControllers.values.map { (controller, _) ->
            val pkg = controller.packageName ?: "unknown"
            val meta = controller.metadata
            val pb = controller.playbackState
            val pbState = pb?.state ?: PlaybackState.STATE_NONE
            val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            val playedSoFar = accumulator.currentPlayedMs(pkg, nowMs)
            val queueSize = runCatching { controller.queue?.size ?: 0 }.getOrDefault(0)
            val isLiked = detectLikedState(meta, pb)
            val customHint = pb?.customActions
                ?.mapNotNull { act ->
                    val label = act.name?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: act.action
                    label.takeIf { it.isNotBlank() }
                }
                ?.take(3)
                ?.joinToString(", ")
                ?.takeIf { it.isNotEmpty() }
            ActiveMediaSessionInfo(
                packageName = pkg,
                artist = artist?.trim()?.takeIf { it.isNotEmpty() },
                title = title?.trim()?.takeIf { it.isNotEmpty() },
                isPlaying = pbState == PlaybackState.STATE_PLAYING,
                audioOutput = audioOut,
                startedAtMs = if (playedSoFar > 0L) nowMs - playedSoFar else 0L,
                playedMsSoFar = playedSoFar,
                queueSize = queueSize,
                isLiked = isLiked,
                customActionsHint = customHint
            )
        }.sortedByDescending { it.isPlaying }
        MediaSessionLiveRegistry.updateActiveSessions(live)
    }

    /**
     * Passively detects whether the current track is marked as liked/favorite in Android's
     * MediaSession (`METADATA_KEY_USER_RATING` / `METADATA_KEY_RATING` or PlaybackState customActions).
     */
    private fun detectLikedState(meta: MediaMetadata?, pb: PlaybackState?): Boolean {
        val userRating = runCatching { meta?.getRating(MediaMetadata.METADATA_KEY_USER_RATING) }.getOrNull()
            ?: runCatching { meta?.getRating(MediaMetadata.METADATA_KEY_RATING) }.getOrNull()
        if (userRating != null && userRating.isRated) {
            if (runCatching { userRating.hasHeart() }.getOrDefault(false)) return true
            if (runCatching { userRating.isThumbUp }.getOrDefault(false)) return true
        }
        val actions = pb?.customActions.orEmpty()
        for (act in actions) {
            val combined = "${act.action} ${act.name ?: ""}".lowercase()
            if (LIKED_ACTION_KEYWORDS.any { combined.contains(it) }) {
                return true
            }
        }
        return false
    }

    private fun extractTrackKey(pkg: String, meta: MediaMetadata?): MediaTrackKey {
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        val album = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM)
        val duration = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0L }
        return MediaTrackKey(
            packageName = pkg,
            artist = artist,
            title = title,
            album = album,
            trackDurMs = duration
        )
    }

    private fun currentAudioOutput(): String {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        return DeviceSnapshotCollector.detectAudioOutput(audioManager)
    }

    private fun persistIfEnabled(session: CompletedMediaSession) {
        val app = applicationContext as? KagamiApplication ?: return
        if (!app.prefsStore.settings.value.mediaTrackingEnabled) return
        persistSession(app, session)
    }

    private fun persistSession(app: KagamiApplication, session: CompletedMediaSession) {
        app.prefsStore.markMediaTrackingVerified((session.endTsMs - session.playedMs).coerceAtLeast(1L))
        val metaJson = MediaSessionAccumulator.encodeMeta(session.meta)
        val label = listOfNotNull(session.meta.artist, session.meta.title).joinToString(" — ")
            .ifBlank { session.packageName.substringAfterLast('.') }
        MediaSessionLiveRegistry.recordLastSaved(
            "$label (${TelemetryFormatters.formatDurationCompact(session.playedMs)})"
        )

        scope.launch {
            runCatching {
                app.repository.insertSingleEvent(
                    kind = EventKind.MEDIA_SESSION,
                    tsMs = session.endTsMs,
                    valInt = session.playedMs,
                    metaJson = metaJson,
                    packageName = session.packageName
                )
                app.repository.updateSyncState(
                    SyncStateEntity(
                        source = SyncSource.MEDIA_SESSION,
                        lastTsMs = session.endTsMs,
                        lastVal = session.playedMs,
                        lastRunTsMs = System.currentTimeMillis(),
                        lastRunStatus = "ok",
                        lastError = null
                    )
                )
            }
        }
    }

    private fun teardownMediaSessions() {
        settingsWatchJob?.cancel()
        settingsWatchJob = null
        pauseFlushJobs.values.forEach { it.cancel() }
        pauseFlushJobs.clear()

        sessionsChangedListener?.let { listener ->
            runCatching { mediaSessionManager?.removeOnActiveSessionsChangedListener(listener) }
        }
        sessionsChangedListener = null

        trackedControllers.values.forEach { (controller, callback) ->
            runCatching { controller.unregisterCallback(callback) }
        }
        trackedControllers.clear()

        val flushed = accumulator.flushAll(System.currentTimeMillis())
        val app = applicationContext as? KagamiApplication
        if (app != null && app.prefsStore.settings.value.mediaTrackingEnabled) {
            flushed.forEach { persistSession(app, it) }
        }
    }

    companion object {
        private const val QUEUE_RADIUS: Int = 15
        private const val MAX_QUEUE_HARVEST_ITEMS: Int = 30
        private val LIKED_ACTION_KEYWORDS = listOf(
            "unlike",
            "unfavorite",
            "unfav",
            "remove_like",
            "remove_fav",
            "already_liked",
            "in_favorites",
            "убрать из любим",
            "удалить из любим",
            "в любимых"
        )
    }
}
