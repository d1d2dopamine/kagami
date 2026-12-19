package dev.kagami.telemetry.data.music

import dev.kagami.telemetry.collector.MediaNoiseFilter
import dev.kagami.telemetry.collector.MediaSessionAccumulator
import dev.kagami.telemetry.collector.MediaSessionMeta
import dev.kagami.telemetry.collector.PlayedInterval
import dev.kagami.telemetry.collector.ScrollBehaviorAnalyzer
import dev.kagami.telemetry.data.db.EventEntity
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.MediaSessionEventRow
import dev.kagami.telemetry.data.db.PackageEntity
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

enum class TrackOrder { TIME, COUNT, RECENT }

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
    val packageName: String = ""
) {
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
}

internal fun rankArtists(tracks: List<LibraryTrack>, order: TrackOrder): List<LibraryArtist> {
    val artists = tracks.asSequence().filter { it.artist.isNotBlank() }
        .groupBy { it.artist.trim().lowercase(Locale.ROOT) }
        .map { (key, rows) -> LibraryArtist(key, rows.first().artist.trim(), rows) }
    val by = when (order) {
        TrackOrder.TIME -> compareByDescending<LibraryArtist> { it.totalMs }.thenByDescending { it.starts }
        TrackOrder.COUNT -> compareByDescending<LibraryArtist> { it.starts }.thenByDescending { it.totalMs }
        TrackOrder.RECENT -> compareByDescending<LibraryArtist> { it.lastMs }
    }
    return artists.sortedWith(by.thenByDescending { it.lastMs }.thenBy { it.key })
}

data class ListeningLibrary(
    val tracks: List<LibraryTrack>,
    val totalMs: Long,
    val unidentified: Int,
    val archiveErrors: Int,
    val activeDays: Int,
    val failed: Boolean = false,
    val hourlyMs: List<Long> = List(24) { 0L },
    val players: Map<String, String> = emptyMap()
) {
    fun select(order: TrackOrder, query: String, likedOnly: Boolean = false): List<LibraryTrack> {
        val words = query.lowercase(Locale.ROOT).split(' ').filter(String::isNotBlank)
        val byTime = compareByDescending<LibraryTrack> { it.totalMs }.thenByDescending { it.starts }
        val comparator = when (order) {
            TrackOrder.TIME -> byTime
            TrackOrder.COUNT -> compareByDescending<LibraryTrack> { it.starts }.thenByDescending { it.totalMs }
            TrackOrder.RECENT -> compareByDescending<LibraryTrack> { it.lastMs }
        }
        return tracks.filter { row ->
            (!likedOnly || row.liked) && words.all { it in row.search }
        }.sortedWith(comparator.thenByDescending { it.lastMs }.thenBy { it.key })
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

private class Song(val title: String, val artist: String, val player: String, val packageName: String) {
    val sessions = mutableListOf<ListeningSession>()
    var liked = false
}

internal fun listeningLibrary(
    hot: List<EventEntity>, cold: List<EventEntity>, players: Map<Long, PackageEntity>,
    archiveErrors: Int, from: Long, until: Long, zone: ZoneId, source: String = SOURCE_ALL,
    favoriteKeys: Set<String> = emptySet()
): ListeningLibrary {
    val bySong = mutableMapOf<String, Song>()
    val seen = hashSetOf<Pair<Long, Long?>>()
    val days = mutableSetOf<java.time.LocalDate>()
    val hourly = LongArray(24)
    val available = mutableMapOf<String, String>()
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
        val video = ScrollBehaviorAnalyzer.isVideoMediaPackage(pkg?.pkgName)
        if (spans.none { it.overlap(from, until) > 0L }) continue
        available[id] = player
        val included = when (source) {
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
        val title = meta?.title?.trim().orEmpty()
        if (title.isBlank()) {
            unidentified++
            continue
        }
        val artist = meta?.artist?.trim().orEmpty()
        val key = listOf(pkg?.pkgName ?: row.pkgId.toString(), artist, title)
            .joinToString("\u0000").lowercase(Locale.ROOT)
        val song = bySong.getOrPut(key) { Song(title, artist, player, pkg?.pkgName.orEmpty()) }
        if (meta?.liked == true || FavoriteTracksStore.matchesFavoriteSet(artist, title, favoriteKeys)) {
            song.liked = true
        }
        song.sessions += ListeningSession(
            endMs = last,
            durationMs = played,
            startedHere = spans.first().from >= from,
            continues = row.tsMs > until,
            volumePct = meta?.volumePct,
            volumePeakPct = meta?.volumePeakPct,
            audioOut = meta?.audioOut
        )
    }
    val tracks = bySong.map { (key, s) ->
        LibraryTrack(
            key = key,
            title = s.title,
            artist = s.artist,
            player = s.player,
            liked = s.liked,
            sessions = s.sessions.sortedByDescending { it.endMs },
            packageName = s.packageName
        )
    }
    return ListeningLibrary(tracks, total, unidentified, archiveErrors, days.size,
        hourlyMs = hourly.toList(), players = available.toList().sortedBy { it.second }.toMap())
}
