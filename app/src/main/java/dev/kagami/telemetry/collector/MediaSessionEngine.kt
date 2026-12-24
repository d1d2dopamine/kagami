package dev.kagami.telemetry.collector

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
import dev.kagami.telemetry.KagamiApplication
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.data.repo.RawTelemetryEvent
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.diagnostics.PermissionInspector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Application-owned passive MediaSession tracking engine.
 *
 * CRITICAL ANDROID 14-16 / ColorOS 16 DESIGN:
 * Android's [MediaSessionManager.addOnActiveSessionsChangedListener] and [MediaSessionManager.getActiveSessions]
 * only require that [KagamiNotificationListenerService] is enabled in `ENABLED_NOTIFICATION_LISTENERS` —
 * they do NOT require the OS to have bound the service instance. On realme UI / ColorOS 16, the OS
 * frequently leaves NotificationListenerService unbound after reboots or APK self-updates even when
 * notification access is granted. Owning the MediaSession listener inside [KagamiApplication] guarantees
 * passive music & video capture works immediately on app start, resume, and WorkManager ticks even if
 * ColorOS dropped the NLS service bind, while [KagamiNotificationListenerService] keeps the process
 * alive and forwards background events when bound.
 */
class MediaSessionEngine(
    private val app: KagamiApplication
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val accumulator = MediaSessionAccumulator()
    private val trackedControllers = ConcurrentHashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    private val pauseFlushJobs = ConcurrentHashMap<String, Job>()
    private val pauseFlushLock = Any()
    private val checkpointJobs = ConcurrentHashMap<String, Job>()
    private val checkpointLock = Any()
    private val attachLock = Any()
    private val discoveredQueueLru = object : LinkedHashMap<String, Unit>(MAX_QUEUE_CACHE_KEYS + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?): Boolean {
            return size > MAX_QUEUE_CACHE_KEYS
        }
    }
    private val discoveredQueueLock = Any()
    private val lastRecordedEndByTrack = ConcurrentHashMap<String, Long>()

    @Volatile
    private var attached: Boolean = false
    @Volatile
    private var serviceBound: Boolean = false
    @Volatile
    private var lastMediaNotifSignalMs: Long = 0L

    val isServiceBound: Boolean get() = serviceBound

    private var mediaSessionManager: MediaSessionManager? = null
    private var sessionsChangedListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var settingsWatchJob: Job? = null
    private var connectRetryJob: Job? = null

    private val listenerComponent: ComponentName
        get() = ComponentName(app, KagamiNotificationListenerService::class.java)

    fun onServiceBound(bound: Boolean) {
        serviceBound = bound
        MediaSessionLiveRegistry.setServiceBound(bound)
        if (bound) {
            ensureAttached(attempt = 0)
        } else {
            // Flush elapsed sessions synchronously when NLS unbinds so nothing in RAM is lost,
            // but keep the engine attached if the app process stays alive.
            checkpointNow(blocking = true)
        }
    }

    /**
     * Event-driven nudge triggered when Android posts/updates a MediaStyle transport notification
     * (zero notification text is read). Ensures MediaSessionEngine is attached and catches players
     * whose active session callback was dropped by ColorOS/OEM background throttling.
     */
    fun onMediaNotificationSignal(pkgName: String?) {
        if (!app.prefsStore.settings.value.mediaTrackingEnabled) return
        val now = System.currentTimeMillis()
        if (now - lastMediaNotifSignalMs < MEDIA_NOTIF_SIGNAL_DEBOUNCE_MS) return
        val alreadyPlaying = !pkgName.isNullOrBlank() && trackedControllers.values.any { (ctrl, _) ->
            ctrl.packageName == pkgName && ctrl.playbackState?.state == PlaybackState.STATE_PLAYING
        }
        if (attached && alreadyPlaying) return
        lastMediaNotifSignalMs = now
        mainHandler.post {
            if (!attached) {
                ensureAttached(attempt = 0)
            } else {
                rescanActiveControllersInternal()
            }
        }
    }

    /**
     * Attaches to [MediaSessionManager] directly using the enabled NLS ComponentName.
     * Safe to call repeatedly from Application.onCreate, onActivityResumed, WorkManager,
     * and NotificationListenerService.onListenerConnected.
     */
    private fun reportAccess(status: String) {
        if (app.prefsStore.settings.value.mediaTrackingEnabled) {
            app.repository.interruptions.check(SyncSource.MEDIA_SESSION, status)
        }
    }

    fun ensureAttached(attempt: Int = 0): Boolean {
        if (!PermissionInspector.hasNotificationListenerPermission(app)) {
            reportAccess("no_permission")
            detachInternal(blockingFlush = false)
            MediaSessionLiveRegistry.setConnected(false)
            return false
        }

        synchronized(attachLock) {
            if (attached && sessionsChangedListener != null) {
                MediaSessionLiveRegistry.setConnected(true)
                rescanActiveControllersInternal()
                return true
            }

            val manager = app.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            mediaSessionManager = manager
            if (manager == null) {
                reportAccess("unavailable")
                MediaSessionLiveRegistry.setConnected(false)
                return false
            }

            val component = listenerComponent
            sessionsChangedListener?.let { old ->
                runCatching { manager.removeOnActiveSessionsChangedListener(old) }
            }
            val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
                syncControllers(controllers.orEmpty())
            }
            sessionsChangedListener = listener

            val attachResult = runCatching {
                manager.addOnActiveSessionsChangedListener(listener, component, mainHandler)
                val initial = manager.getActiveSessions(component)
                syncControllers(initial, refreshExisting = true)
            }
            if (attachResult.isFailure) {
                sessionsChangedListener?.let { old ->
                    runCatching { manager.removeOnActiveSessionsChangedListener(old) }
                }
                sessionsChangedListener = null
                attached = false
                MediaSessionLiveRegistry.setConnected(false)
                val errMsg = attachResult.exceptionOrNull()?.let {
                    "${it::class.java.simpleName}: ${it.message ?: "error"}"
                } ?: "attach_failed"
                reportAccess("error")
                recordSyncDiagnostic("error", errMsg)
                if (attempt < CONNECT_RETRY_DELAYS_MS.size) {
                    val backoff = CONNECT_RETRY_DELAYS_MS[attempt]
                    connectRetryJob?.cancel()
                    connectRetryJob = scope.launch {
                        delay(backoff)
                        mainHandler.post { ensureAttached(attempt + 1) }
                    }
                }
                return false
            }

            connectRetryJob?.cancel()
            connectRetryJob = null
            attached = true
            reportAccess("ok")
            MediaSessionLiveRegistry.setConnected(true)
            ensureSettingsWatcherStarted()
            return true
        }
    }

    /**
     * Ensures MediaSessionManager is attached, rescans all active controllers (catching any player
     * that started while NLS was unbound), and checkpoints accumulated playback into Room.
     */
    fun refreshAndCheckpointNow(blocking: Boolean = true): Int {
        if (!PermissionInspector.hasNotificationListenerPermission(app)) {
            reportAccess("no_permission")
            MediaSessionLiveRegistry.setConnected(false)
            return 0
        }
        if (!serviceBound) {
            runCatching {
                android.service.notification.NotificationListenerService.requestRebind(listenerComponent)
            }
        }
        if (!attached) {
            if (!ensureAttached(attempt = 0)) return 0
        } else {
            rescanActiveControllersInternal()
        }
        return checkpointNow(blocking = blocking)
    }

    fun checkpointNow(blocking: Boolean = true): Int {
        if (!app.prefsStore.settings.value.mediaTrackingEnabled) return 0
        val nowMs = System.currentTimeMillis()
        val checkpoints = accumulator.checkpointActiveSessions(nowMs, flushPartial = true)
        if (checkpoints.isNotEmpty()) {
            checkpoints.forEach { rememberRecordedEnd(it) }
            if (blocking) {
                app.saveListeningBlocking(checkpoints)
            } else {
                checkpoints.forEach { app.saveListening(it) }
            }
        }
        publishLiveSessions()
        return checkpoints.size
    }

    private fun ensureSettingsWatcherStarted() {
        if (settingsWatchJob?.isActive == true) return
        settingsWatchJob = scope.launch(Dispatchers.Main.immediate) {
            app.prefsStore.settings.map { it.mediaTrackingEnabled }.distinctUntilChanged().collect { enabled ->
                if (!enabled) {
                    cancelAllCheckpointJobs()
                    val flushed = accumulator.flushAll(System.currentTimeMillis())
                    flushed.forEach {
                        rememberRecordedEnd(it)
                        app.saveListening(it)
                    }
                } else {
                    app.prefsStore.markMediaTrackingVerified(System.currentTimeMillis())
                    rescanActiveControllersInternal()
                }
            }
        }
    }

    private fun rescanActiveControllersInternal() {
        val manager = mediaSessionManager ?: (app.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager)
        if (manager == null) return
        mediaSessionManager = manager
        val result = runCatching { manager.getActiveSessions(listenerComponent) }
        val activeList = result.getOrElse { err ->
            attached = false
            MediaSessionLiveRegistry.setConnected(false)
            reportAccess("error")
            recordSyncDiagnostic("error", "${err::class.java.simpleName}: ${err.message ?: "rescan_failed"}")
            return
        }
        reportAccess("ok")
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

        // Attach callbacks to newly appeared controllers. Process inactive controllers first so
        // an actively playing controller for the same package always wins over a dormant sibling.
        val orderedActive = activeList.sortedBy { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        for (controller in orderedActive) {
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
            val registered = runCatching { controller.registerCallback(callback, mainHandler) }.isSuccess
            if (registered) {
                trackedControllers[token] = controller to callback
            }
            handleControllerUpdate(controller, nowMs)
            harvestQueueIfAvailable(controller)
        }

        publishLiveSessions()
    }

    private fun handleControllerUpdate(
        controller: MediaController,
        nowMs: Long,
        allowReschedule: Boolean = true
    ) {
        if (!app.prefsStore.settings.value.mediaTrackingEnabled) return

        val pkg = controller.packageName ?: return
        val pb = controller.playbackState
        val pbState = pb?.state ?: PlaybackState.STATE_NONE
        val isPlaying = pbState == PlaybackState.STATE_PLAYING
        val isBuffering = pbState == PlaybackState.STATE_BUFFERING || pbState == PlaybackState.STATE_CONNECTING
        val isTerminalStop = pbState == PlaybackState.STATE_STOPPED ||
            pbState == PlaybackState.STATE_NONE ||
            pbState == PlaybackState.STATE_ERROR
        // Players occasionally keep a second dormant MediaSession token alongside the active one;
        // never let a paused/stopped sibling clobber an actively playing session of the same app.
        if (!isPlaying && hasOtherPlayingSibling(pkg, controller.sessionToken)) {
            publishLiveSessions()
            return
        }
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
        cacheArtAsync(trackKey.artist, trackKey.title, pkg, controller.metadata)

        // When discovering an ALREADY playing controller after process restart or NLS reconnect,
        // seed its already-played elapsed time from playbackPositionMs (capped & overlap-guarded)
        // so the track appears immediately instead of discarding minutes already listened.
        val initialSeedMs = if (isPlaying && !accumulator.hasActiveSession(pkg) && positionMs != null && positionMs >= 3_000L) {
            computeSafeInitialSeedMs(
                pkg = pkg,
                trackKey = trackKey,
                contentKind = contentKind,
                positionMs = positionMs,
                nowMs = nowMs
            )
        } else {
            0L
        }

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
            playbackSpeed = playbackSpeed,
            initialElapsedSeedMs = initialSeedMs
        )

        // Immediately persist accumulated time to SQLite when playback pauses (not just buffering)
        // so aggressive OEM process freezers (e.g. ColorOS Hans) can never wipe listening time
        // waiting in RAM for the 30s/120s pause-merge timer. The session stays open in RAM so a
        // quick resume continues with isCheckpoint=true (zero duplicate play counts).
        val pauseCheckpoints = if (!isPlaying && !isTerminalStop && !isBuffering) {
            accumulator.checkpointPackage(pkg, nowMs, flushPartial = true)
        } else {
            emptyList()
        }

        synchronized(pauseFlushLock) {
            pauseFlushJobs.remove(pkg)?.cancel()
            if (!isPlaying && !isTerminalStop) {
                val basePauseMs = if (contentKind == MediaContentKind.VIDEO) {
                    MediaSessionAccumulator.VIDEO_PAUSE_MERGE_THRESHOLD_MS
                } else {
                    MediaSessionAccumulator.PAUSE_MERGE_THRESHOLD_MS
                }
                val delayMs = if (isBuffering) basePauseMs + 10_000L else basePauseMs + 400L
                pauseFlushJobs[pkg] = scope.launch {
                    delay(delayMs)
                    val expired = accumulator.flushExpiredPaused(System.currentTimeMillis())
                    expired.forEach { persistIfEnabled(it) }
                }
            }
        }

        if (allowReschedule) {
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
        }

        completed.forEach { persistIfEnabled(it) }
        pauseCheckpoints.forEach { persistIfEnabled(it) }
        publishLiveSessions()
    }

    private fun hasOtherPlayingSibling(pkg: String, token: MediaSession.Token): Boolean {
        return trackedControllers.values.any { (other, _) ->
            other.sessionToken != token &&
                other.packageName == pkg &&
                runCatching { other.playbackState?.state == PlaybackState.STATE_PLAYING }.getOrDefault(false)
        }
    }

    private fun computeSafeInitialSeedMs(
        pkg: String,
        trackKey: MediaTrackKey,
        contentKind: MediaContentKind,
        positionMs: Long,
        nowMs: Long
    ): Long {
        val capMs = if (contentKind == MediaContentKind.MUSIC && trackKey.trackDurMs != null && trackKey.trackDurMs > 0L) {
            minOf(trackKey.trackDurMs, MAX_SEED_DURATION_MS)
        } else {
            MAX_SEED_DURATION_MS
        }
        var candidate = positionMs.coerceIn(0L, capMs)
        val sig = trackSignature(pkg, trackKey.artist, trackKey.title)
        val prevEnd = lastRecordedEndByTrack[sig]
        if (prevEnd != null) {
            val gap = (nowMs - prevEnd - 1_000L).coerceAtLeast(0L)
            candidate = minOf(candidate, gap)
        }
        return candidate
    }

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
                    // Avoid cancelling ourselves mid-handler: update state, checkpoint, then schedule next!
                    handleControllerUpdate(controller, now, allowReschedule = false)
                    val flushed = accumulator.checkpointPackage(
                        packageName = pkg,
                        nowMs = now,
                        flushPartial = true
                    )
                    flushed.forEach { persistIfEnabled(it) }
                    publishLiveSessions()

                    val freshMeta = runCatching { controller.metadata }.getOrNull()
                    val freshKey = extractTrackKey(pkg, freshMeta)
                    val freshKind = MediaContentClassifier.classify(
                        pkgName = pkg,
                        artist = freshKey.artist,
                        title = freshKey.title,
                        album = freshKey.album,
                        trackDurMs = freshKey.trackDurMs
                    )
                    val freshPb = runCatching { controller.playbackState }.getOrNull()
                    if (freshPb?.state == PlaybackState.STATE_PLAYING) {
                        val nextPos = computeExtrapolatedPositionMs(freshPb, SystemClock.elapsedRealtime())
                        val nextSpeed = freshPb.playbackSpeed.takeIf { it.isFinite() && it in 0.25f..4f } ?: 1f
                        val nextDelay = when {
                            freshKind == MediaContentKind.MUSIC &&
                                freshKey.trackDurMs != null &&
                                freshKey.trackDurMs in 15_000L..1_200_000L -> {
                                // If player stayed on Repeat-1 without resetting pb.position,
                                // schedule one full track duration ahead.
                                val rawPos = nextPos ?: 0L
                                val modPos = if (rawPos >= freshKey.trackDurMs) {
                                    rawPos % freshKey.trackDurMs
                                } else {
                                    rawPos.coerceAtLeast(0L)
                                }
                                ((freshKey.trackDurMs - modPos).coerceAtLeast(15_000L) / nextSpeed.coerceIn(0.5f, 3f)).toLong() + TRACK_END_GRACE_MS
                            }
                            else -> LONG_CHECKPOINT_INTERVAL_MS
                        }
                        scheduleDelayedCheckpoint(controller, pkg, freshKind, freshKey.trackDurMs, nextDelay.coerceIn(15_000L, LONG_CHECKPOINT_INTERVAL_MS))
                    }
                }
            }
        }
    }

    private fun scheduleDelayedCheckpoint(
        controller: MediaController,
        pkg: String,
        contentKind: MediaContentKind,
        trackDurMs: Long?,
        delayMs: Long
    ) {
        synchronized(checkpointLock) {
            checkpointJobs[pkg] = scope.launch {
                delay(delayMs)
                val now = System.currentTimeMillis()
                val pb = runCatching { controller.playbackState }.getOrNull()
                if (pb?.state == PlaybackState.STATE_PLAYING) {
                    handleControllerUpdate(controller, now, allowReschedule = false)
                    val flushed = accumulator.checkpointPackage(
                        packageName = pkg,
                        nowMs = now,
                        flushPartial = true
                    )
                    flushed.forEach { persistIfEnabled(it) }
                    publishLiveSessions()
                    val nextDelay = if (contentKind == MediaContentKind.MUSIC && trackDurMs != null && trackDurMs in 15_000L..1_200_000L) {
                        (trackDurMs + TRACK_END_GRACE_MS).coerceIn(15_000L, LONG_CHECKPOINT_INTERVAL_MS)
                    } else {
                        LONG_CHECKPOINT_INTERVAL_MS
                    }
                    scheduleDelayedCheckpoint(controller, pkg, contentKind, trackDurMs, nextDelay)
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

    private fun harvestQueueIfAvailable(
        controller: MediaController,
        explicitQueue: List<MediaSession.QueueItem>? = null
    ) {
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
                    RawTelemetryEvent(
                        ts, TelemetryRepository.currentTzOffsetMin(ts),
                        EventKind.MEDIA_QUEUE_DISCOVERY, pkg, 0L, MediaSessionAccumulator.encodeMeta(meta)
                    )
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
                if (detectedLike) {
                    app.favoriteTracksStore.markFavorite(artist, title)
                }
                detectedLike || app.favoriteTracksStore.isFavorite(artist, title)
            } else {
                false
            }
            if (meta != null) {
                cacheArtAsync(artist, title, pkg, meta)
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
                trackDurationMs = durationMs,
                positionMs = computeExtrapolatedPositionMs(pb, SystemClock.elapsedRealtime()),
                measuredAtMs = SystemClock.elapsedRealtime(),
                speed = pb?.playbackSpeed ?: 1f,
                contentKind = contentKind
            )
        }.sortedByDescending { it.isPlaying }
        MediaSessionLiveRegistry.updateActiveSessions(live)
    }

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
            app.mediaArtCache.storePlayerArt(artist, title, pkg, bitmap)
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
        val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        return DeviceSnapshotCollector.detectAudioOutput(audioManager)
    }

    private fun readMediaVolume(info: MediaController.PlaybackInfo?): Triple<Int?, Int?, Int?> {
        val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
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
        if (!app.prefsStore.settings.value.mediaTrackingEnabled) return
        rememberRecordedEnd(session)
        app.saveListening(session)
    }

    private fun rememberRecordedEnd(session: CompletedMediaSession) {
        val sig = trackSignature(session.packageName, session.meta.artist, session.meta.title)
        lastRecordedEndByTrack.compute(sig) { _, prev ->
            if (prev == null || session.endTsMs > prev) session.endTsMs else prev
        }
        if (lastRecordedEndByTrack.size > 256) {
            val cutoff = System.currentTimeMillis() - 60L * 60L * 1000L
            lastRecordedEndByTrack.entries.removeIf { it.value < cutoff }
        }
    }

    private fun trackSignature(pkg: String, artist: String?, title: String?): String =
        "${pkg.lowercase(Locale.ROOT)}|${artist.orEmpty().trim().lowercase(Locale.ROOT)}|${title.orEmpty().trim().lowercase(Locale.ROOT)}"

    private fun recordSyncDiagnostic(status: String, error: String?) {
        val nowMs = System.currentTimeMillis()
        scope.launch {
            runCatching {
                val prev = app.repository.getSyncState(SyncSource.MEDIA_SESSION)
                app.repository.updateSyncState(
                    SyncStateEntity(
                        source = SyncSource.MEDIA_SESSION,
                        lastTsMs = prev?.lastTsMs ?: 0L,
                        lastVal = prev?.lastVal ?: 0L,
                        lastRunTsMs = nowMs,
                        lastRunStatus = status,
                        lastError = error
                    )
                )
            }
        }
    }

    private fun detachInternal(blockingFlush: Boolean) {
        synchronized(attachLock) {
            connectRetryJob?.cancel()
            connectRetryJob = null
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
            attached = false
        }

        val flushed = accumulator.flushAll(System.currentTimeMillis())
        if (app.prefsStore.settings.value.mediaTrackingEnabled && flushed.isNotEmpty()) {
            flushed.forEach { rememberRecordedEnd(it) }
            if (blockingFlush) {
                app.saveListeningBlocking(flushed)
            } else {
                flushed.forEach { app.saveListening(it) }
            }
        }
    }

    companion object {
        private const val QUEUE_RADIUS: Int = 15
        private const val MAX_QUEUE_HARVEST_ITEMS: Int = 30
        private const val MAX_QUEUE_CACHE_KEYS: Int = 4_000
        private const val TRACK_END_GRACE_MS: Long = 2_000L
        private const val LONG_CHECKPOINT_INTERVAL_MS: Long = 3L * 60L * 1000L
        private const val MAX_SEED_DURATION_MS: Long = 10L * 60L * 1000L
        private const val MEDIA_NOTIF_SIGNAL_DEBOUNCE_MS: Long = 2_000L
        private val CONNECT_RETRY_DELAYS_MS: LongArray = longArrayOf(1_500L, 4_000L, 10_000L)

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
    }
}
