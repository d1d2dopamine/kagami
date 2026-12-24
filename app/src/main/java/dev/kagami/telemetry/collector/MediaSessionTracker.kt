package dev.kagami.telemetry.collector

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class PlayedInterval(val from: Long, val until: Long)

@Serializable
data class MediaSessionMeta(
    @SerialName("artist") val artist: String? = null,
    @SerialName("title") val title: String? = null,
    @SerialName("album") val album: String? = null,
    @SerialName("track_dur_ms") val trackDurMs: Long? = null,
    @SerialName("audio_out") val audioOut: String = "speaker",
    @SerialName("liked") val liked: Boolean = false,
    @SerialName("vol_pct") val volumePct: Int? = null,
    @SerialName("vol_peak_pct") val volumePeakPct: Int? = null,
    @SerialName("vol_step") val volumeStep: Int? = null,
    @SerialName("vol_max") val volumeMax: Int? = null,
    @SerialName("content_type") val contentType: String? = null,
    // Set to true only for mid-session periodic/foreground checkpoints so ListeningLibrary adds
    // elapsed duration without inflating play/start counts (omitted from JSON when null/false).
    @SerialName("checkpoint") val isCheckpoint: Boolean? = null,
    // Empty for contiguous sessions and legacy events.
    @SerialName("intervals") val intervals: List<PlayedInterval> = emptyList()
)

data class MediaTrackKey(
    val packageName: String,
    val artist: String?,
    val title: String?,
    val album: String?,
    val trackDurMs: Long?
) {
    fun normalized(): MediaTrackKey = copy(
        artist = artist?.trim()?.takeIf { it.isNotEmpty() },
        title = title?.trim()?.takeIf { it.isNotEmpty() },
        album = album?.trim()?.takeIf { it.isNotEmpty() },
        trackDurMs = trackDurMs?.takeIf { it > 0L }
    )

    fun sameTrackAs(other: MediaTrackKey): Boolean {
        val a = normalized()
        val b = other.normalized()
        return a.packageName == b.packageName &&
            a.title.equals(b.title, ignoreCase = true) &&
            (a.artist == null || b.artist == null || a.artist.equals(b.artist, ignoreCase = true)) &&
            (a.album == null || b.album == null || a.album.equals(b.album, ignoreCase = true))
    }
}

data class CompletedMediaSession(
    val packageName: String,
    val endTsMs: Long,
    val playedMs: Long,
    val meta: MediaSessionMeta
)

data class ActiveMediaSessionInfo(
    val packageName: String,
    val artist: String?,
    val title: String?,
    val isPlaying: Boolean,
    val audioOutput: String,
    val startedAtMs: Long = 0L,
    val playedMsSoFar: Long = 0L,
    val queueSize: Int = 0,
    val isLiked: Boolean = false,
    val customActionsHint: String? = null,
    val volumePct: Int? = null,
    val trackDurationMs: Long? = null,
    val positionMs: Long? = null,
    val measuredAtMs: Long = 0L,
    val speed: Float = 1f,
    val contentKind: MediaContentKind = MediaContentKind.MUSIC
) {
    val isVideo: Boolean get() = contentKind == MediaContentKind.VIDEO

    fun displayTrack(): String {
        return when {
            !artist.isNullOrBlank() && !title.isNullOrBlank() -> "$artist — $title"
            !title.isNullOrBlank() -> title
            !artist.isNullOrBlank() -> artist
            else -> "без метаданных"
        }
    }
}

data class MediaSessionLiveState(
    val listenerConnected: Boolean = false,
    val serviceBound: Boolean = false,
    val activeSessions: List<ActiveMediaSessionInfo> = emptyList(),
    val lastRecordedSummary: String? = null,
    val saveFailed: Boolean = false
)

object MediaSessionLiveRegistry {
    private val _state = MutableStateFlow(MediaSessionLiveState())
    val state: StateFlow<MediaSessionLiveState> = _state.asStateFlow()

    fun setConnected(connected: Boolean) {
        _state.update { state ->
            if (connected) state.copy(listenerConnected = true)
            else state.copy(listenerConnected = false, activeSessions = emptyList())
        }
    }

    fun setServiceBound(bound: Boolean) {
        _state.update { it.copy(serviceBound = bound) }
    }

    fun updateActiveSessions(sessions: List<ActiveMediaSessionInfo>) {
        _state.update { it.copy(activeSessions = sessions) }
    }

    fun recordLastSaved(summary: String) {
        _state.update { it.copy(lastRecordedSummary = summary, saveFailed = false) }
    }

    fun recordSaveFailure() {
        _state.update { it.copy(saveFailed = true) }
    }
}

/**
 * Pure event-driven state machine that accumulates real playback time per media session:
 * - merges brief pauses (< 30 s) on the same track into one continuous listening session;
 * - discards instant skips shorter than 8 s (unless the track was explicitly liked, where >= 3 s is kept);
 * - detects Repeat-1 loops on the same track via playback position drops;
 * - emits [CompletedMediaSession] when playback stops, pauses >= 30 s, loops, or switches track.
 */
class MediaSessionAccumulator(
    private val minPlayedMs: Long = MIN_PLAYED_DURATION_MS,
    private val minLikedMs: Long = MIN_LIKED_DURATION_MS,
    private val pauseMergeThresholdMs: Long = PAUSE_MERGE_THRESHOLD_MS,
    private val videoPauseMergeThresholdMs: Long = VIDEO_PAUSE_MERGE_THRESHOLD_MS
) {
    private fun effectivePauseThresholdMs(track: MediaTrackKey): Long {
        val isVideo = MediaContentClassifier.isVideo(
            pkgName = track.packageName,
            artist = track.artist,
            title = track.title,
            album = track.album,
            trackDurMs = track.trackDurMs
        )
        return if (isVideo) maxOf(pauseMergeThresholdMs, videoPauseMergeThresholdMs) else pauseMergeThresholdMs
    }
    private data class TrackState(
        var track: MediaTrackKey,
        var audioOutput: String,
        var accumulatedPlayedMs: Long = 0L,
        var flushedPlayedMsInCurrentLoop: Long = 0L,
        var playingSinceMs: Long? = null,
        var pausedAtMs: Long? = null,
        var lastPlaybackPosMs: Long? = null,
        var lastPlaybackPosTsMs: Long? = null,
        var playbackSpeed: Float = 1f,
        var hasEmittedCheckpoint: Boolean = false,
        var liked: Boolean = false,
        var volumePctSum: Long = 0L,
        var volumeSamples: Int = 0,
        var volumePeakPct: Int? = null,
        var lastVolumeStep: Int? = null,
        var lastVolumeMax: Int? = null,
        val intervals: MutableList<PlayedInterval> = mutableListOf()
    )

    private fun TrackState.recordVolume(volPct: Int?, volStep: Int?, volMax: Int?) {
        if (volPct != null && volPct in 0..100) {
            volumePctSum += volPct
            volumeSamples++
            val prevPeak = volumePeakPct
            if (prevPeak == null || volPct > prevPeak) {
                volumePeakPct = volPct
            }
        }
        if (volStep != null && volMax != null && volMax > 0) {
            lastVolumeStep = volStep
            lastVolumeMax = volMax
        }
    }

    @Synchronized
    fun onVolumeSample(packageName: String, volumePct: Int?, volumeStep: Int?, volumeMax: Int?) {
        sessionsByPkg[packageName]?.recordVolume(volumePct, volumeStep, volumeMax)
    }

    private val sessionsByPkg = HashMap<String, TrackState>()

    @Synchronized
    fun onPlaybackUpdate(
        packageName: String,
        isPlaying: Boolean,
        isTerminalStop: Boolean,
        trackKey: MediaTrackKey,
        audioOutput: String,
        nowMs: Long,
        playbackPositionMs: Long? = null,
        isLiked: Boolean = false,
        volumePct: Int? = null,
        volumeStep: Int? = null,
        volumeMax: Int? = null,
        playbackSpeed: Float = 1f,
        initialElapsedSeedMs: Long = 0L
    ): List<CompletedMediaSession> {
        val rawClean = trackKey.normalized()
        val emitted = ArrayList<CompletedMediaSession>()
        val existing = sessionsByPkg[packageName]
        val safeSpeed = playbackSpeed.takeIf { it.isFinite() && it in 0.25f..4f } ?: 1f

        // Players like YouTube transiently emit empty metadata during ads/buffering/quality switches;
        // preserve the active track identity rather than splitting or dropping the session.
        val cleanTrack = when {
            existing == null -> rawClean
            rawClean.artist == null && rawClean.title == null -> existing.track
            existing.track.title == null && rawClean.title != null &&
                (existing.track.artist == null || existing.track.artist == rawClean.artist) -> {
                existing.track = rawClean
                rawClean
            }
            else -> rawClean
        }

        if (existing != null && !existing.track.sameTrackAs(cleanTrack)) {
            // Track changed: finalize old track first
            emitted += finalizeStateSessions(existing, nowMs)
            sessionsByPkg.remove(packageName)
        } else if (existing != null && isPlaying && playbackPositionMs != null) {
            // Detect in-place repeat loop (Repeat-1 on the exact same song without a title change).
            // Media3/ExoPlayer players (including Lane) do NOT emit per-second position callbacks:
            // they emit pos=0 on start and pos=0 again when looping! Extrapolate expected position
            // from lastPlaybackPosMs + elapsed * playbackSpeed AND check wall-clock elapsed.
            val prevPos = existing.lastPlaybackPosMs
            val prevPosTs = existing.lastPlaybackPosTsMs
            val duration = existing.track.trackDurMs ?: cleanTrack.trackDurMs
            val currentElapsed = existing.flushedPlayedMsInCurrentLoop +
                existing.accumulatedPlayedMs +
                (existing.playingSinceMs?.let { (nowMs - it).coerceAtLeast(0L) } ?: 0L)
            val extrapolatedPrevPos = if (prevPos != null && prevPosTs != null && nowMs > prevPosTs && existing.pausedAtMs == null) {
                prevPos + ((nowMs - prevPosTs) * existing.playbackSpeed).toLong()
            } else {
                prevPos
            }
            // A backward seek in the middle of a track (e.g. 45s -> 5s in a 4m song) is NOT a repeat.
            val reachedEndByPosition = duration != null && duration >= REPEAT_LOOP_MIN_DURATION_MS &&
                extrapolatedPrevPos != null &&
                extrapolatedPrevPos >= duration - minOf(duration / 5, REPEAT_LOOP_END_MARGIN_MS) &&
                extrapolatedPrevPos >= REPEAT_LOOP_MIN_PREV_POS_MS &&
                (extrapolatedPrevPos - playbackPositionMs) >= REPEAT_LOOP_MIN_DROP_MS
            val reachedEndByElapsed = duration != null && duration >= REPEAT_LOOP_MIN_DURATION_MS &&
                currentElapsed >= maxOf(REPEAT_LOOP_MIN_PREV_POS_MS, (duration * 0.80).toLong())
            if (existing.pausedAtMs == null &&
                playbackPositionMs in 0L..REPEAT_LOOP_MAX_NEW_POS_MS &&
                (reachedEndByPosition || reachedEndByElapsed) &&
                currentElapsed >= minPlayedMs
            ) {
                emitted += finalizeStateSessions(existing, nowMs)
                sessionsByPkg.remove(packageName)
            }
        }

        val current = sessionsByPkg[packageName]

        if (isPlaying) {
            if (current == null) {
                val safeSeed = initialElapsedSeedMs.coerceIn(0L, MAX_INITIAL_SEED_MS)
                val created = TrackState(
                    track = cleanTrack,
                    audioOutput = audioOutput,
                    accumulatedPlayedMs = 0L,
                    playingSinceMs = (nowMs - safeSeed).coerceAtLeast(0L),
                    pausedAtMs = null,
                    lastPlaybackPosMs = playbackPositionMs?.takeIf { it >= 0L },
                    lastPlaybackPosTsMs = if (playbackPositionMs != null && playbackPositionMs >= 0L) nowMs else null,
                    playbackSpeed = safeSpeed,
                    liked = isLiked
                )
                created.recordVolume(volumePct, volumeStep, volumeMax)
                sessionsByPkg[packageName] = created
            } else {
                val pausedAt = current.pausedAtMs
                val pauseLimitMs = effectivePauseThresholdMs(current.track)
                if (pausedAt != null && nowMs - pausedAt >= pauseLimitMs) {
                    // Pause exceeded merge window -> finalize old session and start fresh
                    emitted += finalizeStateSessions(current, pausedAt)
                    val created = TrackState(
                        track = cleanTrack,
                        audioOutput = audioOutput,
                        accumulatedPlayedMs = 0L,
                        playingSinceMs = nowMs,
                        pausedAtMs = null,
                        lastPlaybackPosMs = playbackPositionMs?.takeIf { it >= 0L },
                        lastPlaybackPosTsMs = if (playbackPositionMs != null && playbackPositionMs >= 0L) nowMs else null,
                        playbackSpeed = safeSpeed,
                        liked = isLiked
                    )
                    created.recordVolume(volumePct, volumeStep, volumeMax)
                    sessionsByPkg[packageName] = created
                } else {
                    // Still playing or resumed within the pause window -> seamlessly continue
                    if (current.playingSinceMs == null) {
                        current.playingSinceMs = nowMs
                    }
                    current.pausedAtMs = null
                    current.audioOutput = audioOutput
                    current.playbackSpeed = safeSpeed
                    if (isLiked) current.liked = true
                    current.recordVolume(volumePct, volumeStep, volumeMax)
                    if (playbackPositionMs != null && playbackPositionMs >= 0L) {
                        current.lastPlaybackPosMs = playbackPositionMs
                        current.lastPlaybackPosTsMs = nowMs
                    }
                    current.track = current.track.copy(
                        artist = cleanTrack.artist ?: current.track.artist,
                        album = cleanTrack.album ?: current.track.album,
                        trackDurMs = cleanTrack.trackDurMs ?: current.track.trackDurMs
                    )
                }
            }
        } else if (isTerminalStop) {
            if (current != null) {
                if (isLiked) current.liked = true
                current.recordVolume(volumePct, volumeStep, volumeMax)
                emitted += finalizeStateSessions(current, nowMs)
                sessionsByPkg.remove(packageName)
            }
        } else {
            // Paused or buffering: accumulate elapsed time and mark pausedAtMs
            if (current != null) {
                if (isLiked) current.liked = true
                current.recordVolume(volumePct, volumeStep, volumeMax)
                val started = current.playingSinceMs
                if (started != null) {
                    if (nowMs > started) {
                        current.accumulatedPlayedMs += nowMs - started
                        current.intervals += PlayedInterval(started, nowMs)
                    }
                    current.playingSinceMs = null
                }
                if (playbackPositionMs != null && playbackPositionMs >= 0L) {
                    current.lastPlaybackPosMs = playbackPositionMs
                    current.lastPlaybackPosTsMs = nowMs
                }
                if (current.pausedAtMs == null) {
                    current.pausedAtMs = nowMs
                }
            }
        }

        return emitted
    }

    @Synchronized
    fun hasActiveSession(packageName: String): Boolean = sessionsByPkg.containsKey(packageName)

    @Synchronized
    fun currentPlayedMs(packageName: String, nowMs: Long): Long {
        val state = sessionsByPkg[packageName] ?: return 0L
        val running = state.playingSinceMs?.let { (nowMs - it).coerceAtLeast(0L) } ?: 0L
        return (state.flushedPlayedMsInCurrentLoop + state.accumulatedPlayedMs + running)
            .coerceAtMost(MAX_SINGLE_SESSION_MS)
    }

    @Synchronized
    fun onSessionRemoved(packageName: String, nowMs: Long): CompletedMediaSession? {
        return onSessionRemovedAll(packageName, nowMs).lastOrNull()
    }

    @Synchronized
    fun onSessionRemovedAll(packageName: String, nowMs: Long): List<CompletedMediaSession> {
        val state = sessionsByPkg.remove(packageName) ?: return emptyList()
        return finalizeStateSessions(state, nowMs)
    }

    /**
     * Checkpoints currently active (playing or paused) sessions into completed chunks without
     * interrupting playback and without double-counting time:
     * - For Repeat-1 music loops whose elapsed playback exceeded `trackDurMs`, splits full
     *   completed loops into distinct sessions (`isCheckpoint = false`) so repeat counts stay exact.
     * - For an in-progress single track or long video, flushes elapsed seconds (`>= minChunkMs`)
     *   immediately to Room so opening the app or process kills never lose listening time.
     */
    @Synchronized
    fun checkpointPackage(
        packageName: String,
        nowMs: Long,
        minChunkMs: Long = MIN_PLAYED_DURATION_MS,
        flushPartial: Boolean = true
    ): List<CompletedMediaSession> {
        val state = sessionsByPkg[packageName] ?: return emptyList()
        return checkpointStateLocked(state, nowMs, minChunkMs, flushPartial)
    }

    @Synchronized
    fun checkpointActiveSessions(
        nowMs: Long,
        minChunkMs: Long = MIN_PLAYED_DURATION_MS,
        flushPartial: Boolean = true
    ): List<CompletedMediaSession> {
        val emitted = ArrayList<CompletedMediaSession>()
        for (state in sessionsByPkg.values) {
            emitted += checkpointStateLocked(state, nowMs, minChunkMs, flushPartial)
        }
        return emitted
    }

    private fun checkpointStateLocked(
        state: TrackState,
        nowMs: Long,
        minChunkMs: Long,
        flushPartial: Boolean
    ): List<CompletedMediaSession> {
        val started = state.playingSinceMs
        val effectiveEndMs = if (started != null) nowMs else (state.pausedAtMs ?: nowMs)
        var total = state.accumulatedPlayedMs
        if (started != null && nowMs > started) {
            total += (nowMs - started)
        }
        val requiredMin = minOf(minChunkMs, if (state.liked) minLikedMs else minPlayedMs)
        if (total < requiredMin) return emptyList()

        val track = state.track.normalized()
        val contentKind = MediaContentClassifier.classify(
            pkgName = track.packageName,
            artist = track.artist,
            title = track.title,
            album = track.album,
            trackDurMs = track.trackDurMs
        )
        val trackDur = track.trackDurMs
        val canSplitMusicLoops = contentKind == MediaContentKind.MUSIC &&
            trackDur != null &&
            trackDur in REPEAT_LOOP_MIN_DURATION_MS..MAX_REPEAT_LOOP_TRACK_MS

        val emitted = ArrayList<CompletedMediaSession>()

        if (canSplitMusicLoops && total >= trackDur!!) {
            var remaining = total.coerceAtMost(MAX_SINGLE_SESSION_MS)
            val loopCount = (remaining / trackDur).toInt().coerceAtMost(MAX_SPLIT_LOOPS)
            val baseStartMs = effectiveEndMs - remaining
            for (i in 0 until loopCount) {
                val loopEndMs = baseStartMs + (i + 1L) * trackDur
                val chunkIsCheckpoint = (i == 0 && state.hasEmittedCheckpoint)
                emitted += buildCompletedSession(
                    state = state,
                    track = track,
                    contentKind = contentKind,
                    endTsMs = loopEndMs,
                    playedMs = trackDur,
                    intervals = emptyList(),
                    isCheckpoint = chunkIsCheckpoint
                )
                state.hasEmittedCheckpoint = false
                remaining -= trackDur
            }
            if (flushPartial && remaining >= requiredMin) {
                emitted += buildCompletedSession(
                    state = state,
                    track = track,
                    contentKind = contentKind,
                    endTsMs = effectiveEndMs,
                    playedMs = remaining,
                    intervals = emptyList(),
                    isCheckpoint = false
                )
                state.hasEmittedCheckpoint = true
                state.flushedPlayedMsInCurrentLoop = remaining
                state.accumulatedPlayedMs = 0L
                state.intervals.clear()
                if (started != null) state.playingSinceMs = nowMs
            } else {
                // Keep remainder (< trackDur) accumulating into the next loop
                state.flushedPlayedMsInCurrentLoop = 0L
                state.accumulatedPlayedMs = if (started != null) 0L else remaining
                state.intervals.clear()
                if (started != null) {
                    state.playingSinceMs = (nowMs - remaining).coerceAtLeast(0L)
                }
            }
            return emitted
        }

        if (!flushPartial) return emptyList()

        val cappedTotal = total.coerceAtMost(MAX_SINGLE_SESSION_MS)
        val intervals = if (state.intervals.isNotEmpty() && total == cappedTotal) {
            state.intervals + listOfNotNull(started?.takeIf { it < effectiveEndMs }?.let { PlayedInterval(it, effectiveEndMs) })
        } else emptyList()

        emitted += buildCompletedSession(
            state = state,
            track = track,
            contentKind = contentKind,
            endTsMs = effectiveEndMs,
            playedMs = cappedTotal,
            intervals = intervals,
            isCheckpoint = state.hasEmittedCheckpoint
        )
        state.hasEmittedCheckpoint = true
        state.flushedPlayedMsInCurrentLoop = (state.flushedPlayedMsInCurrentLoop + cappedTotal)
            .coerceAtMost(MAX_SINGLE_SESSION_MS)
        state.accumulatedPlayedMs = 0L
        state.intervals.clear()
        if (started != null) {
            state.playingSinceMs = nowMs
        }
        return emitted
    }

    @Synchronized
    fun flushExpiredPaused(nowMs: Long): List<CompletedMediaSession> {
        val emitted = ArrayList<CompletedMediaSession>()
        val toRemove = ArrayList<String>()
        for ((pkg, state) in sessionsByPkg) {
            val pausedAt = state.pausedAtMs
            val pauseLimitMs = effectivePauseThresholdMs(state.track)
            if (state.playingSinceMs == null && pausedAt != null && nowMs - pausedAt >= pauseLimitMs) {
                emitted += finalizeStateSessions(state, pausedAt)
                toRemove += pkg
            }
        }
        toRemove.forEach { sessionsByPkg.remove(it) }
        return emitted
    }

    @Synchronized
    fun flushAll(nowMs: Long): List<CompletedMediaSession> {
        val emitted = ArrayList<CompletedMediaSession>()
        for ((_, state) in sessionsByPkg) {
            emitted += finalizeStateSessions(state, nowMs)
        }
        sessionsByPkg.clear()
        return emitted
    }

    private fun finalizeStateSessions(state: TrackState, endTsMs: Long): List<CompletedMediaSession> {
        val started = state.playingSinceMs
        var total = state.accumulatedPlayedMs
        if (started != null && endTsMs > started) {
            total += (endTsMs - started)
        }
        val requiredMin = if (state.hasEmittedCheckpoint) {
            MIN_CHECKPOINT_TAIL_MS
        } else if (state.liked) {
            minLikedMs
        } else {
            minPlayedMs
        }
        if (total < requiredMin) return emptyList()

        val track = state.track.normalized()
        val cappedTotal = total.coerceAtMost(MAX_SINGLE_SESSION_MS)
        val effectiveEndMs = state.pausedAtMs ?: endTsMs
        val contentKind = MediaContentClassifier.classify(
            pkgName = track.packageName,
            artist = track.artist,
            title = track.title,
            album = track.album,
            trackDurMs = track.trackDurMs
        )

        // If a music track looped multiple times silently without intermediate callbacks,
        // split into honest per-loop entries so Repeat-1 play counts match real listens.
        val trackDur = track.trackDurMs
        if (contentKind == MediaContentKind.MUSIC &&
            trackDur != null &&
            trackDur in REPEAT_LOOP_MIN_DURATION_MS..MAX_REPEAT_LOOP_TRACK_MS &&
            cappedTotal >= (trackDur * 1.85).toLong()
        ) {
            val sessions = ArrayList<CompletedMediaSession>()
            var remaining = cappedTotal
            val baseStartMs = effectiveEndMs - cappedTotal
            var cursorEnd = baseStartMs
            var idx = 0
            while (remaining >= trackDur && idx < MAX_SPLIT_LOOPS) {
                cursorEnd += trackDur
                sessions += buildCompletedSession(
                    state = state,
                    track = track,
                    contentKind = contentKind,
                    endTsMs = cursorEnd,
                    playedMs = trackDur,
                    intervals = emptyList(),
                    isCheckpoint = (idx == 0 && state.hasEmittedCheckpoint)
                )
                remaining -= trackDur
                idx++
            }
            if (remaining >= minPlayedMs) {
                sessions += buildCompletedSession(
                    state = state,
                    track = track,
                    contentKind = contentKind,
                    endTsMs = maxOf(effectiveEndMs, cursorEnd + 1L),
                    playedMs = remaining,
                    intervals = emptyList(),
                    isCheckpoint = false
                )
            } else if (remaining > 0L && sessions.isNotEmpty()) {
                val last = sessions.removeAt(sessions.lastIndex)
                sessions += last.copy(
                    endTsMs = maxOf(effectiveEndMs, last.endTsMs),
                    playedMs = last.playedMs + remaining
                )
            }
            return sessions
        }

        val intervals = if (state.intervals.isNotEmpty() && total == cappedTotal) {
            state.intervals + listOfNotNull(started?.takeIf { it < endTsMs }?.let { PlayedInterval(it, endTsMs) })
        } else emptyList()

        return listOf(
            buildCompletedSession(
                state = state,
                track = track,
                contentKind = contentKind,
                endTsMs = effectiveEndMs,
                playedMs = cappedTotal,
                intervals = intervals,
                isCheckpoint = state.hasEmittedCheckpoint
            )
        )
    }

    private fun buildCompletedSession(
        state: TrackState,
        track: MediaTrackKey,
        contentKind: MediaContentKind,
        endTsMs: Long,
        playedMs: Long,
        intervals: List<PlayedInterval>,
        isCheckpoint: Boolean
    ): CompletedMediaSession {
        val avgVol = if (state.volumeSamples > 0) {
            (state.volumePctSum / state.volumeSamples).toInt().coerceIn(0, 100)
        } else null
        return CompletedMediaSession(
            packageName = track.packageName,
            endTsMs = endTsMs,
            playedMs = playedMs,
            meta = MediaSessionMeta(
                artist = track.artist,
                title = track.title,
                album = track.album,
                trackDurMs = track.trackDurMs,
                audioOut = state.audioOutput,
                liked = state.liked && contentKind == MediaContentKind.MUSIC,
                volumePct = avgVol,
                volumePeakPct = state.volumePeakPct,
                volumeStep = state.lastVolumeStep,
                volumeMax = state.lastVolumeMax,
                contentType = contentKind.id,
                isCheckpoint = if (isCheckpoint) true else null,
                intervals = intervals.takeIf { it.size > 1 }.orEmpty()
            )
        )
    }

    companion object {
        const val MIN_PLAYED_DURATION_MS: Long = 8_000L
        const val MIN_LIKED_DURATION_MS: Long = 3_000L
        private const val MIN_CHECKPOINT_TAIL_MS: Long = 2_000L
        const val PAUSE_MERGE_THRESHOLD_MS: Long = 30_000L
        const val VIDEO_PAUSE_MERGE_THRESHOLD_MS: Long = 120_000L
        private const val REPEAT_LOOP_MIN_DURATION_MS: Long = 15_000L
        private const val MAX_REPEAT_LOOP_TRACK_MS: Long = 20L * 60L * 1000L
        private const val REPEAT_LOOP_MIN_PREV_POS_MS: Long = 25_000L
        private const val REPEAT_LOOP_MAX_NEW_POS_MS: Long = 15_000L
        private const val REPEAT_LOOP_MIN_DROP_MS: Long = 15_000L
        private const val REPEAT_LOOP_END_MARGIN_MS: Long = 18_000L
        private const val MAX_SPLIT_LOOPS: Int = 200
        private const val MAX_INITIAL_SEED_MS: Long = 10L * 60L * 1000L
        private const val MAX_SINGLE_SESSION_MS: Long = 12L * 60L * 60L * 1000L

        @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
        private val json = Json {
            encodeDefaults = true
            explicitNulls = false
            ignoreUnknownKeys = true
        }

        fun encodeMeta(meta: MediaSessionMeta): String = json.encodeToString(meta)

        fun parseMeta(metaJson: String?): MediaSessionMeta? {
            if (metaJson.isNullOrBlank()) return null
            return runCatching { json.decodeFromString<MediaSessionMeta>(metaJson) }.getOrNull()
        }
    }
}
