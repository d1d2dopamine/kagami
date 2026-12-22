package dev.kagami.telemetry.collector

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.kagami.telemetry.KagamiApplication
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.diagnostics.PermissionInspector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import dev.kagami.telemetry.data.repo.RawTelemetryEvent
import dev.kagami.telemetry.data.repo.TelemetryRepository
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
    private val mainHandler = Handler(Looper.getMainLooper())
    private val accumulator = MediaSessionAccumulator()
    private val trackedControllers = ConcurrentHashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    private val pauseFlushJobs = ConcurrentHashMap<String, Job>()
    private val pauseFlushLock = Any()
    private val checkpointJobs = ConcurrentHashMap<String, Job>()
    private val checkpointLock = Any()
    private val discoveredQueueLru = object : LinkedHashMap<String, Unit>(MAX_QUEUE_CACHE_KEYS + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?): Boolean {
            return size > MAX_QUEUE_CACHE_KEYS
        }
    }
    private val discoveredQueueLock = Any()
    private val lastNotifTsByPkg = ConcurrentHashMap<String, Long>()

    private var mediaSessionManager: MediaSessionManager? = null
    private var sessionsChangedListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var settingsWatchJob: Job? = null
    private var connectRetryJob: Job? = null

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // PRIVACY GUARANTEE: notification titles, texts, senders, and extras are NEVER read.
        // Only when the user explicitly opts into the notification-noise counter do we record
        // the bare packageName + timestamp (debounced per package).
        if (sbn == null || sbn.isOngoing) return
        val notif = sbn.notification ?: return
        if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (notif.category in IGNORED_NOTIFICATION_CATEGORIES) return
        val app = applicationContext as? KagamiApplication ?: return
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
        activeInstance = this
        connectRetryJob?.cancel()
        connectRetryJob = null
        attachMediaSessionManagerWithRetry(attempt = 0)
    }

    private fun attachMediaSessionManagerWithRetry(attempt: Int) {
        val manager = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        mediaSessionManager = manager
        if (manager == null) {
            MediaSessionLiveRegistry.setConnected(false)
            return
        }

        val component = ComponentName(this, KagamiNotificationListenerService::class.java)
        sessionsChangedListener?.let { old ->
            runCatching { manager.removeOnActiveSessionsChangedListener(old) }
        }
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            syncControllers(controllers.orEmpty())
        }
        sessionsChangedListener = listener

        val attached = runCatching {
            manager.addOnActiveSessionsChangedListener(listener, component, mainHandler)
            val initial = manager.getActiveSessions(component)
            syncControllers(initial)
        }
        if (attached.isFailure) {
            sessionsChangedListener?.let { old ->
                runCatching { manager.removeOnActiveSessionsChangedListener(old) }
            }
            sessionsChangedListener = null
            MediaSessionLiveRegistry.setConnected(false)
            if (attempt < CONNECT_RETRY_DELAYS_MS.size) {
                val backoff = CONNECT_RETRY_DELAYS_MS[attempt]
                connectRetryJob?.cancel()
                connectRetryJob = scope.launch {
                    delay(backoff)
                    if (activeInstance === this@KagamiNotificationListenerService) {
                        mainHandler.post { attachMediaSessionManagerWithRetry(attempt + 1) }
                    }
                }
            }
            return
        }

        MediaSessionLiveRegistry.setConnected(true)

        val app = applicationContext as? KagamiApplication
        if (app != null) {
            settingsWatchJob?.cancel()
            settingsWatchJob = scope.launch(Dispatchers.Main.immediate) {
                app.prefsStore.settings.map { it.mediaTrackingEnabled }.distinctUntilChanged().collect { enabled ->
                    if (!enabled) {
                        cancelAllCheckpointJobs()
                        val flushed = accumulator.flushAll(System.currentTimeMillis())
                        // Flush already accumulated sessions only if tracking was just turned off;
                        // do not start new recording while disabled.
                        flushed.forEach { app.saveListening(it) }
                    } else {
                        app.prefsStore.markMediaTrackingVerified(System.currentTimeMillis())
                        // Seed currently playing controllers immediately when user flips toggle ON
                        rescanActiveControllersInternal()
                    }
                }
            }
        }
    }

    override fun onListenerDisconnected() {
        if (activeInstance === this) activeInstance = null
        teardownMediaSessions(blockingFlush = true)
        MediaSessionLiveRegistry.setConnected(false)
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        teardownMediaSessions(blockingFlush = true)
        MediaSessionLiveRegistry.setConnected(false)
        scope.cancel()
        super.onDestroy()
    }

    /**
     * Re-queries active MediaSessions from Android, refreshes all tracked controllers (even if
     * their callbacks were missed or throttled), and synchronously checkpoints elapsed playback
     * into Room so the user sees up-to-the-second listening stats immediately on app open.
     */
    internal fun refreshAndCheckpointInternal(blocking: Boolean): Int {
        val nowMs = System.currentTimeMillis()
        rescanActiveControllersInternal()
        val app = applicationContext as? KagamiApplication ?: return 0
        if (!app.prefsStore.settings.value.mediaTrackingEnabled) return 0
        val checkpoints = accumulator.checkpointActiveSessions(nowMs, flushPartial = true)
        if (checkpoints.isNotEmpty()) {
            if (blocking) {
                app.saveListeningBlocking(checkpoints)
            } else {
                checkpoints.forEach { app.saveListening(it) }
            }
        }
        publishLiveSessions()
        return checkpoints.size
    }

    private fun rescanActiveControllersInternal() {
        val manager = mediaSessionManager ?: (getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager)
        if (manager == null) return
        mediaSessionManager = manager
        val component = ComponentName(this, KagamiNotificationListenerService::class.java)
        val activeList = runCatching { manager.getActiveSessions(component) }.getOrNull() ?: return
        syncControllers(activeList, refreshExisting = true)
    }

    private fun syncControllers(activeList: List<MediaController>, refreshExisting: Boolean = false) {
        val nowMs = System.currentTimeMillis()
        val activeTokens = activeList.map { it.sessionToken }.toSet()

        // Detach controllers that disappeared
        val removedTokens = trackedControllers.keys.filter { it !in activeTokens }
        for (token in removedTokens) {
            val removed = trackedControllers.remove(token) ?: continue
            val (controller, callback) = removed
            runCatching { controller.unregisterCallback(callback) }
            val pkg = controller.packageName
            val stillHasSibling = !pkg.isNullOrBlank() &&
                trackedControllers.values.any { it.first.packageName == pkg }
            if (!stillHasSibling && !pkg.isNullOrBlank()) {
                synchronized(pauseFlushLock) {
                    pauseFlushJobs.remove(pkg)?.cancel()
                }
                cancelCheckpointJob(pkg)
                val completed = accumulator.onSessionRemovedAll(pkg, nowMs)
                completed.forEach { persistIfEnabled(it) }
            }
        }

        // Attach callbacks to newly appeared controllers
        for (controller in activeList) {
            val token = controller.sessionToken
            if (trackedControllers.containsKey(token)) {
                if (refreshExisting) {
                    handleControllerUpdate(controller, nowMs)
                }
                continue
            }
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

                override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) {
                    val pkg = controller.packageName ?: return
                    val vol = readMediaVolume(info)
                    accumulator.onVolumeSample(pkg, vol.first, vol.second, vol.third)
                    publishLiveSessions()
                }

                override fun onSessionDestroyed() {
                    val detached = trackedControllers.remove(token)
                    detached?.let { (ctrl, cb) -> runCatching { ctrl.unregisterCallback(cb) } }
                    val pkg = controller.packageName
                    val sibling = if (!pkg.isNullOrBlank()) {
                        trackedControllers.values.firstOrNull { it.first.packageName == pkg }?.first
                    } else null
                    if (sibling != null) {
                        // A newer MediaSession token for the same app is still alive (e.g. tab/player recreate):
                        // do NOT wipe the active accumulator state!
                        handleControllerUpdate(sibling, System.currentTimeMillis())
                    } else if (!pkg.isNullOrBlank()) {
                        synchronized(pauseFlushLock) {
                            pauseFlushJobs.remove(pkg)?.cancel()
                        }
                        cancelCheckpointJob(pkg)
                        val completed = accumulator.onSessionRemovedAll(pkg, System.currentTimeMillis())
                        completed.forEach { persistIfEnabled(it) }
                    }
                    publishLiveSessions()
                }
            }
            // Always pass explicit Main Looper handler so registration never silently fails off main thread.
            val registered = runCatching { controller.registerCallback(callback, mainHandler) }.isSuccess
            if (registered) {
                trackedControllers[token] = controller to callback
            }
            handleControllerUpdate(controller, nowMs)
            harvestQueueIfAvailable(controller)
        }

        publishLiveSessions()
    }

    private fun handleControllerUpdate(controller: MediaController, nowMs: Long) {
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
        val positionMs = computeExtrapolatedPositionMs(pb, SystemClock.elapsedRealtime())
        val playbackSpeed = pb?.playbackSpeed?.takeIf { it.isFinite() && it in 0.25f..4f } ?: 1f

        val trackKey = extractTrackKey(pkg, controller.metadata)
        if (MediaNoiseFilter.isNonMusicVoiceOrCall(pkg, trackKey.artist, trackKey.title, trackKey.album)) {
            cancelCheckpointJob(pkg)
            publishLiveSessions()
            return
        }
        val audioOut = currentAudioOutput()
        val vol = readMediaVolume(controller.playbackInfo)
        val contentKind = MediaContentClassifier.classify(
            pkgName = pkg,
            artist = trackKey.artist,
            title = trackKey.title,
            album = trackKey.album,
            trackDurMs = trackKey.trackDurMs
        )
        val isMusic = contentKind == MediaContentKind.MUSIC
        val isLiked = if (isMusic) {
            val detectedLike = detectLikedState(controller.metadata, pb)
            val alreadyFav = app.favoriteTracksStore.isFavorite(trackKey.artist, trackKey.title)
            if (!detectedLike && !alreadyFav) {
                app.favoriteTracksStore.recordObservedUnliked(trackKey.artist, trackKey.title)
            } else if (detectedLike) {
                val transitionTs = if (app.favoriteTracksStore.wasObservedUnliked(trackKey.artist, trackKey.title)) {
                    nowMs
                } else {
                    null
                }
                app.favoriteTracksStore.markFavorite(trackKey.artist, trackKey.title, addedAtMs = transitionTs)
            }
            detectedLike || alreadyFav
        } else {
            false
        }
        cacheArtAsync(app, trackKey.artist, trackKey.title, pkg, controller.metadata)

        val completed = accumulator.onPlaybackUpdate(
            packageName = pkg,
            isPlaying = isPlaying,
            isTerminalStop = isTerminalStop,
            trackKey = trackKey,
            audioOutput = audioOut,
            nowMs = nowMs,
            playbackPositionMs = positionMs,
            isLiked = isLiked,
            volumePct = vol.first,
            volumeStep = vol.second,
            volumeMax = vol.third,
            playbackSpeed = playbackSpeed
        )

        synchronized(pauseFlushLock) {
            pauseFlushJobs.remove(pkg)?.cancel()
            if (!isPlaying && !isTerminalStop) {
                // Event-driven delayed flush for pauses (30s for music, 120s for browser/video series)
                val basePauseMs = if (contentKind == MediaContentKind.VIDEO) {
                    MediaSessionAccumulator.VIDEO_PAUSE_MERGE_THRESHOLD_MS
                } else {
                    MediaSessionAccumulator.PAUSE_MERGE_THRESHOLD_MS
                }
                val delayMs = if (isBuffering) {
                    basePauseMs + 10_000L
                } else {
                    basePauseMs + 400L
                }
                pauseFlushJobs[pkg] = scope.launch {
                    delay(delayMs)
                    val expired = accumulator.flushExpiredPaused(System.currentTimeMillis())
                    expired.forEach { persistIfEnabled(it) }
                }
            }
        }

        if (isPlaying) {
            scheduleTrackEndOrCheckpointJob(
                controller = controller,
                pkg = pkg,
                contentKind = contentKind,
                trackDurMs = trackKey.trackDurMs,
                currentPositionMs = positionMs,
                playbackSpeed = playbackSpeed
            )
        } else {
            cancelCheckpointJob(pkg)
        }

        completed.forEach { persistIfEnabled(it) }
        publishLiveSessions()
    }

    /**
     * Event-driven, zero-polling single-shot wake-up at the expected end of a song (for Repeat-1
     * players that don't emit callbacks on loop) or every 3 minutes for long videos/streams.
     * Cancelled immediately when paused or stopped.
     */
    private fun scheduleTrackEndOrCheckpointJob(
        controller: MediaController,
        pkg: String,
        contentKind: MediaContentKind,
        trackDurMs: Long?,
        currentPositionMs: Long?,
        playbackSpeed: Float
    ) {
        val delayMs = when {
            contentKind == MediaContentKind.MUSIC &&
                trackDurMs != null &&
                trackDurMs in 15_000L..1_200_000L -> {
                val pos = (currentPositionMs ?: 0L).coerceIn(0L, trackDurMs)
                val rawRemaining = (trackDurMs - pos).coerceAtLeast(15_000L)
                val scaled = (rawRemaining / playbackSpeed.coerceIn(0.5f, 3f)).toLong()
                (scaled + TRACK_END_GRACE_MS).coerceIn(15_000L, LONG_CHECKPOINT_INTERVAL_MS)
            }
            else -> LONG_CHECKPOINT_INTERVAL_MS
        }
        synchronized(checkpointLock) {
            checkpointJobs.remove(pkg)?.cancel()
            checkpointJobs[pkg] = scope.launch {
                delay(delayMs)
                val now = System.currentTimeMillis()
                val pb = runCatching { controller.playbackState }.getOrNull()
                if (pb?.state == PlaybackState.STATE_PLAYING) {
                    handleControllerUpdate(controller, now)
                    val flushPartial = contentKind == MediaContentKind.VIDEO || trackDurMs == null
                    val flushed = accumulator.checkpointPackage(
                        packageName = pkg,
                        nowMs = now,
                        flushPartial = flushPartial
                    )
                    flushed.forEach { persistIfEnabled(it) }
                    publishLiveSessions()
                }
            }
        }
    }

    private fun cancelCheckpointJob(pkg: String) {
        synchronized(checkpointLock) {
            checkpointJobs.remove(pkg)?.cancel()
        }
    }

    private fun cancelAllCheckpointJobs() {
        synchronized(checkpointLock) {
            checkpointJobs.values.forEach { it.cancel() }
            checkpointJobs.clear()
        }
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
        if (MediaContentClassifier.isVideoOrBrowserPackage(pkg)) return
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
        val newKeys = ArrayList<String>()
        for (item in slice) {
            val desc = item.description ?: continue
            val title = desc.title?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val artist = desc.subtitle?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            val album = desc.description?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            val queueBmp = runCatching { desc.iconBitmap }.getOrNull()
            if (queueBmp != null && !queueBmp.isRecycled) {
                scope.launch { app.mediaArtCache.storeIfAbsent(artist, title, pkg, queueBmp) }
            }
            val dedupKey = "$pkg|${artist.orEmpty().lowercase()}|${title.lowercase()}"
            val isNew = synchronized(discoveredQueueLock) {
                if (discoveredQueueLru.containsKey(dedupKey)) {
                    false
                } else {
                    discoveredQueueLru[dedupKey] = Unit
                    true
                }
            }
            if (isNew) {
                newKeys += dedupKey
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
                val rows = newItems.mapIndexed { idx, meta ->
                    val ts = nowMs + idx
                    RawTelemetryEvent(ts, TelemetryRepository.currentTzOffsetMin(ts),
                        EventKind.MEDIA_QUEUE_DISCOVERY, pkg, 0L, MediaSessionAccumulator.encodeMeta(meta))
                }
                app.repository.ingestEventsIdempotent(rows, nowMs)
            }.onFailure {
                synchronized(discoveredQueueLock) {
                    newKeys.forEach { discoveredQueueLru.remove(it) }
                }
            }
        }
    }

    private fun publishLiveSessions() {
        val nowMs = System.currentTimeMillis()
        val audioOut = currentAudioOutput()
        val live = trackedControllers.values.mapNotNull { (controller, _) ->
            val pkg = controller.packageName ?: "unknown"
            val meta = controller.metadata
            val pb = controller.playbackState
            val pbState = pb?.state ?: PlaybackState.STATE_NONE
            val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            val album = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM)
            if (MediaNoiseFilter.isNonMusicVoiceOrCall(pkg, artist, title, album)) {
                return@mapNotNull null
            }
            val playedSoFar = accumulator.currentPlayedMs(pkg, nowMs)
            val queueSize = runCatching { controller.queue?.size ?: 0 }.getOrDefault(0)
            val app = applicationContext as? KagamiApplication
            val durationMs = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0L }
            val contentKind = MediaContentClassifier.classify(
                pkgName = pkg,
                artist = artist,
                title = title,
                album = album,
                trackDurMs = durationMs
            )
            val isLiked = if (contentKind == MediaContentKind.MUSIC) {
                val detectedLike = detectLikedState(meta, pb)
                if (detectedLike && app != null) {
                    app.favoriteTracksStore.markFavorite(artist, title)
                }
                detectedLike || (app?.favoriteTracksStore?.isFavorite(artist, title) == true)
            } else {
                false
            }
            if (app != null && meta != null) {
                cacheArtAsync(app, artist, title, pkg, meta)
            }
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
                customActionsHint = customHint,
                volumePct = readMediaVolume(controller.playbackInfo).first,
                contentKind = contentKind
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

    private fun cacheArtAsync(
        app: KagamiApplication,
        artist: String?,
        title: String?,
        pkg: String,
        meta: MediaMetadata?
    ) {
        if (meta == null || title.isNullOrBlank()) return
        val bitmap = runCatching {
            meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        }.getOrNull() ?: return
        if (bitmap.isRecycled) return
        scope.launch {
            app.mediaArtCache.storeIfAbsent(artist, title, pkg, bitmap)
        }
    }

    private fun extractTrackKey(pkg: String, meta: MediaMetadata?): MediaTrackKey {
        val rawArtist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_AUTHOR)
        val rawTitle = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION)
        val album = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM)
        val duration = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0L }
        val isVideo = MediaContentClassifier.isVideo(
            pkgName = pkg,
            artist = rawArtist,
            title = rawTitle,
            album = album,
            trackDurMs = duration
        )
        val cleanArtist = if (isVideo) MediaContentClassifier.cleanVideoSource(rawArtist) else rawArtist
        val cleanTitle = if (isVideo) {
            MediaContentClassifier.cleanVideoTitle(rawTitle, cleanArtist) ?: cleanArtist
        } else {
            rawTitle
        }
        return MediaTrackKey(
            packageName = pkg,
            artist = cleanArtist,
            title = cleanTitle,
            album = album,
            trackDurMs = duration
        )
    }

    private fun currentAudioOutput(): String {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        return DeviceSnapshotCollector.detectAudioOutput(audioManager)
    }

    private fun readMediaVolume(info: MediaController.PlaybackInfo?): Triple<Int?, Int?, Int?> {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val sysStep = runCatching { audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrNull()
        val sysMax = runCatching { audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrNull()
        val step = sysStep ?: info?.currentVolume
        val max = sysMax?.takeIf { it > 0 } ?: info?.maxVolume?.takeIf { it > 0 }
        val pct = if (step != null && max != null && max > 0) {
            ((step * 100f) / max.toFloat()).toInt().coerceIn(0, 100)
        } else null
        return Triple(pct, step, max)
    }

    private fun persistIfEnabled(session: CompletedMediaSession) {
        val app = applicationContext as? KagamiApplication ?: return
        if (!app.prefsStore.settings.value.mediaTrackingEnabled) return
        app.saveListening(session)
    }

    private fun teardownMediaSessions(blockingFlush: Boolean = false) {
        connectRetryJob?.cancel()
        connectRetryJob = null
        settingsWatchJob?.cancel()
        settingsWatchJob = null
        synchronized(pauseFlushLock) {
            pauseFlushJobs.values.forEach { it.cancel() }
            pauseFlushJobs.clear()
        }
        cancelAllCheckpointJobs()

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
        if (app != null && app.prefsStore.settings.value.mediaTrackingEnabled && flushed.isNotEmpty()) {
            if (blockingFlush) {
                app.saveListeningBlocking(flushed)
            } else {
                flushed.forEach { app.saveListening(it) }
            }
        }
    }

    companion object {
        @Volatile
        private var activeInstance: KagamiNotificationListenerService? = null

        private const val QUEUE_RADIUS: Int = 15
        private const val MAX_QUEUE_HARVEST_ITEMS: Int = 30
        private const val MAX_QUEUE_CACHE_KEYS: Int = 4_000
        private const val NOTIF_PULSE_DEBOUNCE_MS: Long = 3_000L
        private const val TRACK_END_GRACE_MS: Long = 2_000L
        private const val LONG_CHECKPOINT_INTERVAL_MS: Long = 3L * 60L * 1000L
        private val CONNECT_RETRY_DELAYS_MS: LongArray = longArrayOf(1_500L, 4_000L, 10_000L)

        /**
         * Called on foreground resume and WorkManager ticks:
         * - If listener is connected: re-scans active MediaControllers and flushes elapsed playback
         *   to Room immediately (zero lost hours on Repeat-1 or long videos).
         * - If listener dropped (e.g. ColorOS reboot/update): requests Android rebind.
         */
        fun refreshAndCheckpointNow(context: Context, blocking: Boolean = true): Int {
            val inst = activeInstance
            if (inst != null) {
                return runCatching { inst.refreshAndCheckpointInternal(blocking) }.getOrDefault(0)
            }
            PermissionInspector.requestMediaListenerRebindIfGranted(context, force = true)
            return 0
        }

        internal fun computeExtrapolatedPositionMs(
            pb: PlaybackState?,
            elapsedRealtimeNowMs: Long
        ): Long? {
            if (pb == null) return null
            val basePos = pb.position
            if (basePos < 0L) return null
            if (pb.state != PlaybackState.STATE_PLAYING) return basePos
            val updateTime = pb.lastPositionUpdateTime
            if (updateTime <= 0L) return basePos
            val delta = (elapsedRealtimeNowMs - updateTime).coerceAtLeast(0L)
            val speed = pb.playbackSpeed.takeIf { it.isFinite() && it in 0.25f..4f } ?: 1f
            return basePos + (delta * speed).toLong()
        }
        private val IGNORED_NOTIFICATION_CATEGORIES = setOf(
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SYSTEM,
            Notification.CATEGORY_TRANSPORT
        )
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
