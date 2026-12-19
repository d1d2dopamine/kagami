package dev.kagami.telemetry.data.music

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

enum class TrackOrder { TIME, COUNT, RECENT }

data class ListeningSession(val endMs: Long, val durationMs: Long, val startedHere: Boolean)

data class LibraryTrack(
    val key: String,
    val title: String,
    val artist: String,
    val player: String,
    val liked: Boolean,
    val sessions: List<ListeningSession>
) {
    val totalMs = sessions.sumOf { it.durationMs }
    val starts = sessions.count { it.startedHere }
    val lastMs = sessions.first().endMs
    val search = listOf(artist, title, player).joinToString(" ").lowercase(Locale.ROOT)
}

data class ListeningLibrary(
    val tracks: List<LibraryTrack>,
    val totalMs: Long,
    val unidentified: Int,
    val archiveErrors: Int,
    val activeDays: Int,
    val failed: Boolean = false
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

private class Song(val title: String, val artist: String, val player: String) {
    val sessions = mutableListOf<ListeningSession>()
    var liked = false
}

internal fun listeningLibrary(
    hot: List<EventEntity>, cold: List<EventEntity>, players: Map<Long, PackageEntity>,
    archiveErrors: Int, from: Long, until: Long, zone: ZoneId
): ListeningLibrary {
    val bySong = mutableMapOf<String, Song>()
    val seen = hashSetOf<Pair<Long, Long?>>()
    val days = mutableSetOf<java.time.LocalDate>()
    var total = 0L
    var unidentified = 0
    for (row in hot.asSequence() + cold.asSequence()) {
        val ms = row.valInt ?: continue
        if (row.kind != EventKind.MEDIA_SESSION || ms <= 0 || row.tsMs <= from) continue
        if (!seen.add(row.tsMs to row.pkgId)) continue
        val meta = MediaSessionAccumulator.parseMeta(row.metaJson)
        val spans = segments(row.tsMs, ms, meta)
        var played = 0L
        var last = 0L
        for (span in spans) {
            val overlap = span.overlap(from, until)
            if (overlap == 0L) continue
            played += overlap
            last = minOf(span.until, until)
            val date = Instant.ofEpochMilli(maxOf(span.from, from)).atZone(zone).toLocalDate()
            days += date
            days += Instant.ofEpochMilli(last - 1).atZone(zone).toLocalDate()
        }
        if (played == 0L) continue
        total += played
        val title = meta?.title?.trim().orEmpty()
        if (title.isBlank()) {
            unidentified++
            continue
        }
        val artist = meta?.artist?.trim().orEmpty()
        val pkg = row.pkgId?.let { players[it] }
        val player = pkg?.label ?: pkg?.pkgName ?: "Неизвестный плеер"
        val key = listOf(pkg?.pkgName ?: row.pkgId.toString(), artist, title)
            .joinToString("\u0000").lowercase(Locale.ROOT)
        val song = bySong.getOrPut(key) { Song(title, artist, player) }
        if (meta?.liked == true) song.liked = true
        song.sessions += ListeningSession(last, played, spans.first().from >= from)
    }
    val tracks = bySong.map { (key, s) ->
        LibraryTrack(key, s.title, s.artist, s.player, s.liked, s.sessions.sortedByDescending { it.endMs })
    }
    return ListeningLibrary(tracks, total, unidentified, archiveErrors, days.size)
}
