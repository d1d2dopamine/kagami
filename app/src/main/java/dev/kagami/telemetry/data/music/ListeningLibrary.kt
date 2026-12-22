package dev.kagami.telemetry.data.music

import dev.kagami.telemetry.collector.MediaContentClassifier
import dev.kagami.telemetry.collector.MediaContentKind
import dev.kagami.telemetry.collector.MediaNoiseFilter
import dev.kagami.telemetry.collector.MediaSessionAccumulator
import dev.kagami.telemetry.collector.MediaSessionMeta
import dev.kagami.telemetry.collector.PlayedInterval
import dev.kagami.telemetry.data.db.EventEntity
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.MediaSessionEventRow
import dev.kagami.telemetry.data.db.PackageEntity
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

enum class TrackOrder { TIME, COUNT, RECENT, LOUDEST }

data class MusicVolumeProfile(
    val avgPct: Int?,
    val peakPct: Int?,
    val headphonesAvgPct: Int?,
    val speakerAvgPct: Int?,
    val dayAvgPct: Int?,
    val nightAvgPct: Int?,
    val sampleCount: Int
) {
    val hasData: Boolean get() = avgPct != null && sampleCount > 0
}

internal const val SOURCE_ALL = "*"
internal const val SOURCE_VIDEO = ":video"
internal const val SOURCE_NO_VIDEO = ":other"

data class ListeningSession(
    val endMs: Long,
    val durationMs: Long,
    val startedHere: Boolean,
    val continues: Boolean = false,
    val volumePct: Int? = null,
    val volumePeakPct: Int? = null,
    val audioOut: String? = null
)

data class LibraryTrack(
    val key: String,
    val title: String,
    val artist: String,
    val player: String,
    val liked: Boolean,
    val sessions: List<ListeningSession>,
    val packageName: String = "",
    val playlistAddedAtMs: Long? = null,
    val playlistAddedApproximate: Boolean = false,
    val favoriteLocked: Boolean = false,
    val contentKind: MediaContentKind = MediaContentKind.MUSIC
) {
    val isVideo: Boolean get() = contentKind == MediaContentKind.VIDEO
    val totalMs = sessions.sumOf { it.durationMs }
    val starts = sessions.count { it.startedHere }
    val lastMs = sessions.first().endMs
    val avgVolumePct: Int? = sessions.mapNotNull { it.volumePct }.takeIf { it.isNotEmpty() }?.average()?.toInt()
    val peakVolumePct: Int? = sessions.mapNotNull { it.volumePeakPct ?: it.volumePct }.maxOrNull()
    val search = listOf(artist, title, player).joinToString(" ").lowercase(Locale.ROOT)
}

data class LibraryArtist(val key: String, val name: String, val tracks: List<LibraryTrack>) {
    val totalMs = tracks.sumOf { it.totalMs }
    val starts = tracks.sumOf { it.starts }
    val lastMs = tracks.maxOf { it.lastMs }
    val avgVolumePct: Int? = tracks.mapNotNull { it.avgVolumePct }.takeIf { it.isNotEmpty() }?.average()?.toInt()
    val peakVolumePct: Int? = tracks.mapNotNull { it.peakVolumePct }.maxOrNull()
}

internal fun rankArtists(tracks: List<LibraryTrack>, order: TrackOrder): List<LibraryArtist> {
    val artists = tracks.asSequence().filter { it.artist.isNotBlank() }
        .groupBy { it.artist.trim().lowercase(Locale.ROOT) }
        .map { (key, rows) -> LibraryArtist(key, rows.first().artist.trim(), rows) }
    val by = when (order) {
        TrackOrder.TIME -> compareByDescending<LibraryArtist> { it.totalMs }.thenByDescending { it.starts }
        TrackOrder.COUNT -> compareByDescending<LibraryArtist> { it.starts }.thenByDescending { it.totalMs }
        TrackOrder.RECENT -> compareByDescending<LibraryArtist> { it.lastMs }
        TrackOrder.LOUDEST -> compareByDescending<LibraryArtist> { it.peakVolumePct ?: it.avgVolumePct ?: -1 }
            .thenByDescending { it.avgVolumePct ?: -1 }
            .thenByDescending { it.totalMs }
    }
    return artists.sortedWith(by.thenByDescending { it.lastMs }.thenBy { it.key })
}

/**
 * Groups watched videos/films by channel/website (metadata `artist`) when present,
 * falling back to the app/browser name (`player`) so browser movies without a hostname
 * still appear cleanly under their source app.
 */
internal fun rankVideoSources(tracks: List<LibraryTrack>, order: TrackOrder): List<LibraryArtist> {
    val sources = tracks.asSequence()
        .map { row ->
            val label = row.artist.trim().ifBlank { row.player.trim() }
            label to row
        }
        .filter { it.first.isNotBlank() }
        .groupBy { it.first.lowercase(Locale.ROOT) }
        .map { (key, pairs) -> LibraryArtist(key, pairs.first().first, pairs.map { it.second }) }
    val by = when (order) {
        TrackOrder.TIME -> compareByDescending<LibraryArtist> { it.totalMs }.thenByDescending { it.starts }
        TrackOrder.COUNT -> compareByDescending<LibraryArtist> { it.starts }.thenByDescending { it.totalMs }
        TrackOrder.RECENT -> compareByDescending<LibraryArtist> { it.lastMs }
        TrackOrder.LOUDEST -> compareByDescending<LibraryArtist> { it.peakVolumePct ?: it.avgVolumePct ?: -1 }
            .thenByDescending { it.avgVolumePct ?: -1 }
            .thenByDescending { it.totalMs }
    }
    return sources.sortedWith(by.thenByDescending { it.lastMs }.thenBy { it.key })
}

data class ListeningLibrary(
    val tracks: List<LibraryTrack>,
    val totalMs: Long,
    val unidentified: Int,
    val archiveErrors: Int,
    val activeDays: Int,
    val failed: Boolean = false,
    val hourlyMs: List<Long> = List(24) { 0L },
    val players: Map<String, String> = emptyMap(),
    val musicPlayers: Map<String, String> = emptyMap(),
    val videoPlayers: Map<String, String> = emptyMap()
) {
    fun select(order: TrackOrder, query: String, likedOnly: Boolean = false): List<LibraryTrack> {
        val words = query.lowercase(Locale.ROOT).split(' ').filter(String::isNotBlank)
        val byTime = compareByDescending<LibraryTrack> { it.totalMs }.thenByDescending { it.starts }
        val comparator = when (order) {
            TrackOrder.TIME -> byTime
            TrackOrder.COUNT -> compareByDescending<LibraryTrack> { it.starts }.thenByDescending { it.totalMs }
            TrackOrder.RECENT -> compareByDescending<LibraryTrack> { it.lastMs }
            TrackOrder.LOUDEST -> compareByDescending<LibraryTrack> { it.peakVolumePct ?: it.avgVolumePct ?: -1 }
                .thenByDescending { it.avgVolumePct ?: -1 }
                .thenByDescending { it.totalMs }
        }
        return tracks.filter { row ->
            (!likedOnly || row.liked) && words.all { it in row.search }
        }.sortedWith(comparator.thenByDescending { it.lastMs }.thenBy { it.key })
    }

    fun volumeProfile(zone: ZoneId = ZoneId.systemDefault()): MusicVolumeProfile {
        var totalWeight = 0L
        var weightedSum = 0.0
        var peak: Int? = null
        var hpWeight = 0L
        var hpSum = 0.0
        var spkWeight = 0L
        var spkSum = 0.0
        var dayWeight = 0L
        var daySum = 0.0
        var nightWeight = 0L
        var nightSum = 0.0
        var samples = 0

        for (track in tracks) {
            for (s in track.sessions) {
                val vol = s.volumePct ?: continue
                val w = s.durationMs.coerceAtLeast(1_000L)
                samples++
                totalWeight += w
                weightedSum += vol * w
                val p = s.volumePeakPct ?: vol
                peak = maxOf(peak ?: p, p)

                when (s.audioOut?.lowercase(Locale.ROOT)) {
                    "speaker" -> {
                        spkWeight += w
                        spkSum += vol * w
                    }
                    "bluetooth", "wired", "bt_a2dp", "bt_le_audio", "usb" -> {
                        hpWeight += w
                        hpSum += vol * w
                    }
                }

                val hour = Instant.ofEpochMilli(s.endMs).atZone(zone).hour
                if (hour >= 23 || hour < 6) {
                    nightWeight += w
                    nightSum += vol * w
                } else {
                    dayWeight += w
                    daySum += vol * w
                }
            }
        }

        return MusicVolumeProfile(
            avgPct = if (totalWeight > 0L) (weightedSum / totalWeight).toInt() else null,
            peakPct = peak,
            headphonesAvgPct = if (hpWeight > 0L) (hpSum / hpWeight).toInt() else null,
            speakerAvgPct = if (spkWeight > 0L) (spkSum / spkWeight).toInt() else null,
            dayAvgPct = if (dayWeight > 0L) (daySum / dayWeight).toInt() else null,
            nightAvgPct = if (nightWeight > 0L) (nightSum / nightWeight).toInt() else null,
            sampleCount = samples
        )
    }
}

// Older sessions have only end and net playback time. For new, paused sessions
// each contiguous interval is recorded separately, so pauses never count as audio.
private fun segments(end: Long, ms: Long, meta: MediaSessionMeta?): List<PlayedInterval> {
    val recorded = meta?.intervals.orEmpty()
    if (recorded.isNotEmpty() && recorded.last().until == end &&
        recorded.all { it.from >= 0 && it.until > it.from } &&
        recorded.zipWithNext().all { (a, b) -> a.until <= b.from } &&
        recorded.sumOf { it.until - it.from } == ms
    ) return recorded
    return listOf(PlayedInterval(end - ms, end))
}

private fun PlayedInterval.overlap(from: Long, untilMs: Long): Long =
    (minOf(until, untilMs) - maxOf(this.from, from)).coerceAtLeast(0L)

internal fun clipSessions(rows: List<MediaSessionEventRow>, from: Long, until: Long) =
    rows.mapNotNull { row ->
        val ms = row.valInt ?: return@mapNotNull null
        if (ms <= 0L || row.tsMs <= from) return@mapNotNull null
        val spans = segments(row.tsMs, ms, MediaSessionAccumulator.parseMeta(row.metaJson))
        val kept = spans.sumOf { it.overlap(from, until) }
        if (kept == 0L) null else row.copy(valInt = kept)
    }

private class Song(
    val title: String,
    val artist: String,
    val player: String,
    val packageName: String,
    val contentKind: MediaContentKind
) {
    val sessions = mutableListOf<ListeningSession>()
    val likedTimeline = mutableListOf<Pair<Long, Boolean>>()
    var liked = false
    var observedMetaLiked = false
}

internal fun listeningLibrary(
    hot: List<EventEntity>, cold: List<EventEntity>, players: Map<Long, PackageEntity>,
    archiveErrors: Int, from: Long, until: Long, zone: ZoneId, source: String = SOURCE_ALL,
    favoriteKeys: Set<String> = emptySet(),
    favoriteAddedMap: Map<String, PlaylistAddedInfo> = emptyMap(),
    protectedFavoriteKeys: Set<String> = emptySet(),
    contentFilter: MediaContentKind? = null
): ListeningLibrary {
    val bySong = mutableMapOf<String, Song>()
    val seen = hashSetOf<Pair<Long, Long?>>()
    val days = mutableSetOf<java.time.LocalDate>()
    val hourly = LongArray(24)
    val available = mutableMapOf<String, String>()
    val musicPlayers = mutableMapOf<String, String>()
    val videoPlayers = mutableMapOf<String, String>()
    var total = 0L
    var unidentified = 0
    for (row in hot.asSequence() + cold.asSequence()) {
        val ms = row.valInt ?: continue
        if (row.kind != EventKind.MEDIA_SESSION || ms !in 1L..43_200_000L || row.tsMs <= from) continue
        if (!seen.add(row.tsMs to row.pkgId)) continue
        val meta = MediaSessionAccumulator.parseMeta(row.metaJson)
        val pkg = row.pkgId?.let { players[it] }
        if (MediaNoiseFilter.isNonMusicVoiceOrCall(pkg?.pkgName, meta?.artist, meta?.title, meta?.album)) {
            continue
        }
        val spans = segments(row.tsMs, ms, meta)
        val player = pkg?.label?.takeIf { it.isNotBlank() } ?: pkg?.pkgName ?: "Неизвестный плеер"
        val id = pkg?.pkgName ?: ":unknown"
        val contentKind = MediaContentClassifier.classify(
            pkgName = pkg?.pkgName,
            artist = meta?.artist,
            title = meta?.title,
            album = meta?.album,
            trackDurMs = meta?.trackDurMs,
            appLabel = pkg?.label
        )
        val video = contentKind == MediaContentKind.VIDEO
        if (spans.none { it.overlap(from, until) > 0L }) continue
        available[id] = player
        if (video) {
            videoPlayers[id] = player
        } else {
            musicPlayers[id] = player
        }
        val includedByKind = contentFilter == null || contentKind == contentFilter
        val included = includedByKind && when (source) {
            SOURCE_ALL -> true
            SOURCE_VIDEO -> video
            SOURCE_NO_VIDEO -> !video
            else -> source == id
        }
        if (!included) continue
        var played = 0L
        var last = 0L
        for (span in spans) {
            val overlap = span.overlap(from, until)
            if (overlap == 0L) continue
            played += overlap
            last = minOf(span.until, until)
            var cursor = maxOf(span.from, from)
            while (cursor < last) {
                val local = Instant.ofEpochMilli(cursor).atZone(zone)
                days += local.toLocalDate()
                // Walking the instant timeline keeps both occurrences of a repeated hour.
                val boundary = local.withMinute(0).withSecond(0).withNano(0).plusHours(1)
                    .toInstant().toEpochMilli()
                val next = if (boundary > cursor) minOf(boundary, last) else last
                hourly[local.hour] += next - cursor
                cursor = next
            }
        }
        if (played == 0L) continue
        total += played
        val rawArtist = meta?.artist?.trim().orEmpty()
        val artist = if (video) MediaContentClassifier.cleanVideoSource(rawArtist).orEmpty() else rawArtist
        val rawTitle = meta?.title?.trim().orEmpty()
        val title = if (video) {
            MediaContentClassifier.cleanVideoTitle(rawTitle, artist).orEmpty()
        } else {
            rawTitle
        }
        if (title.isBlank()) {
            unidentified++
            continue
        }
        val key = listOf(pkg?.pkgName ?: row.pkgId.toString(), artist, title, contentKind.id)
            .joinToString("\u0000").lowercase(Locale.ROOT)
        val song = bySong.getOrPut(key) { Song(title, artist, player, pkg?.pkgName.orEmpty(), contentKind) }
        if (!video) {
            val metaLiked = meta?.liked == true
            song.likedTimeline += (last to metaLiked)
            if (metaLiked) song.observedMetaLiked = true
            if (metaLiked || FavoriteTracksStore.matchesFavoriteSet(artist, title, favoriteKeys)) {
                song.liked = true
            }
        }
        song.sessions += ListeningSession(
            endMs = last,
            durationMs = played,
            startedHere = spans.first().from >= from && meta?.isCheckpoint != true,
            continues = row.tsMs > until,
            volumePct = meta?.volumePct,
            volumePeakPct = meta?.volumePeakPct,
            audioOut = meta?.audioOut
        )
    }
    val tracks = bySong.map { (key, s) ->
        val isMusic = s.contentKind == MediaContentKind.MUSIC
        val storedAdded = if (isMusic) {
            FavoriteTracksStore.lookupAddedInfo(s.artist, s.title, favoriteAddedMap)
        } else null
        val transitionAddedMs = if (isMusic && s.liked) {
            detectUnlikedToLikedTransitionMs(s.likedTimeline)
        } else null
        val (addedMs, addedApprox) = when {
            !isMusic || !s.liked -> null to false
            storedAdded?.addedAtMs != null && !storedAdded.approximate -> storedAdded.addedAtMs to false
            transitionAddedMs != null -> transitionAddedMs to false
            storedAdded?.addedAtMs != null -> storedAdded.addedAtMs to storedAdded.approximate
            else -> null to false
        }
        val locked = isMusic && s.liked && (
            s.observedMetaLiked ||
                FavoriteTracksStore.matchesFavoriteSet(s.artist, s.title, protectedFavoriteKeys)
            )
        LibraryTrack(
            key = key,
            title = s.title,
            artist = s.artist,
            player = s.player,
            liked = isMusic && s.liked,
            sessions = s.sessions.sortedByDescending { it.endMs },
            packageName = s.packageName,
            playlistAddedAtMs = addedMs,
            playlistAddedApproximate = addedApprox,
            favoriteLocked = locked,
            contentKind = s.contentKind
        )
    }
    return ListeningLibrary(
        tracks = tracks,
        totalMs = total,
        unidentified = unidentified,
        archiveErrors = archiveErrors,
        activeDays = days.size,
        hourlyMs = hourly.toList(),
        players = available.toList().sortedBy { it.second }.toMap(),
        musicPlayers = musicPlayers.toList().sortedBy { it.second }.toMap(),
        videoPlayers = videoPlayers.toList().sortedBy { it.second }.toMap()
    )
}

/**
 * Finds the exact timestamp when a track transitioned from unliked -> liked in recorded
 * MediaSession history. If a track was already liked on its very first recorded session,
 * returns null so Kagami stays honest and reports "unknown date".
 */
internal fun detectUnlikedToLikedTransitionMs(timeline: List<Pair<Long, Boolean>>): Long? {
    if (timeline.size < 2) return null
    val sorted = timeline.sortedBy { it.first }
    var sawUnliked = false
    for ((ts, liked) in sorted) {
        if (!liked) {
            sawUnliked = true
        } else if (sawUnliked) {
            return ts
        }
    }
    return null
}
