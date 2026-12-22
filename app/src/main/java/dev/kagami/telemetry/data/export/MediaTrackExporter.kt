package dev.kagami.telemetry.data.export

import dev.kagami.telemetry.collector.MediaContentClassifier
import dev.kagami.telemetry.collector.MediaContentKind
import dev.kagami.telemetry.collector.MediaNoiseFilter
import dev.kagami.telemetry.collector.MediaSessionAccumulator
import dev.kagami.telemetry.data.db.EventEntity
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.MediaSessionEventRow
import dev.kagami.telemetry.data.db.PackageEntity
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.util.Locale
import kotlin.math.roundToInt

@Serializable
data class ExportMediaTrackDto(
    @SerialName("pkg_name") val pkgName: String,
    @SerialName("artist") val artist: String = "",
    @SerialName("title") val title: String = "",
    @SerialName("album") val album: String = "",
    @SerialName("source") val source: String = "played",
    @SerialName("content_type") val contentType: String = MediaContentKind.MUSIC.id,
    @SerialName("liked") val liked: Boolean = false,
    @SerialName("play_count") val playCount: Int,
    @SerialName("max_consecutive_plays") val maxConsecutivePlays: Int = 0,
    @SerialName("completed_count") val completedCount: Int = 0,
    @SerialName("avg_played_ms") val avgPlayedMs: Long = 0L,
    @SerialName("track_dur_ms") val trackDurMs: Long? = null,
    @SerialName("avg_completion_pct") val avgCompletionPct: Int? = null,
    @SerialName("total_played_ms") val totalPlayedMs: Long,
    @SerialName("first_played_ms") val firstPlayedMs: Long,
    @SerialName("last_played_ms") val lastPlayedMs: Long
)

data class SmartMediaTrackSummary(
    val pkgName: String,
    val appLabel: String?,
    val artist: String?,
    val title: String?,
    val liked: Boolean = false,
    val playCount: Int,
    val maxConsecutivePlays: Int,
    val completedCount: Int,
    val totalPlayedMs: Long,
    val avgCompletionPct: Int?,
    val lastPlayedMs: Long,
    val contentKind: MediaContentKind = MediaContentKind.MUSIC
) {
    val isVideo: Boolean get() = contentKind == MediaContentKind.VIDEO

    fun displayTitle(): String {
        return when {
            !artist.isNullOrBlank() && !title.isNullOrBlank() -> "$artist — $title"
            !title.isNullOrBlank() -> title
            !artist.isNullOrBlank() -> artist
            else -> appLabel ?: pkgName.substringAfterLast('.')
        }
    }
}

/**
 * Aggregates `MEDIA_SESSION` (played) and `MEDIA_QUEUE_DISCOVERY` (surrounding queue) events
 * into unique `(pkg_name, artist, title)` records with repeat-streak and completion analytics,
 * ordered by `last_played_ms DESC`.
 */
object MediaTrackExporter {
    private const val COMPLETION_RATIO_THRESHOLD = 0.80

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private data class TrackKey(
        val pkgName: String,
        val normArtist: String,
        val normTitle: String
    )

    // A checkpoint adds time to an existing play. Replace that play's completion
    // sample instead of counting each saved chunk as a separate start.
    private data class PlayProgress(
        val key: TrackKey,
        val elapsed: Long,
        val duration: Long?,
        val streak: Int
    ) {
        val completed = duration != null && elapsed >= (duration * COMPLETION_RATIO_THRESHOLD).toLong()
        val pct = duration?.let { (elapsed.toDouble() / it * 100).roundToInt().coerceIn(0, 100) }
    }

    private class PlayerHistory {
        private val last = mutableMapOf<String, PlayProgress>()

        fun advance(key: TrackKey, ms: Long, duration: Long?, continuation: Boolean, totals: TrackAccum?): PlayProgress {
            val previous = last[key.pkgName]?.takeIf { it.key == key }
            val partial = previous?.takeIf { continuation }
            if (partial != null && totals != null) {
                if (partial.completed) totals.completedCount--
                partial.pct?.let {
                    totals.completionPctSum -= it
                    totals.completionPctSamples--
                }
            }
            val starts = if (continuation) 0 else 1
            return PlayProgress(key, (partial?.elapsed ?: 0L) + ms, duration ?: partial?.duration,
                (previous?.streak ?: 0) + starts).also { last[key.pkgName] = it }
        }
    }

    private data class TrackAccum(
        val pkgName: String,
        var appLabel: String?,
        var artist: String,
        var title: String,
        var album: String,
        var isPlayed: Boolean,
        var contentKind: MediaContentKind,
        var liked: Boolean,
        var playCount: Int,
        var maxConsecutivePlays: Int,
        var completedCount: Int,
        var totalPlayedMs: Long,
        var trackDurMs: Long?,
        var completionPctSum: Int,
        var completionPctSamples: Int,
        var firstPlayedMs: Long,
        var lastPlayedMs: Long
    )

    fun aggregateTracks(
        events: List<EventEntity>,
        packagesById: Map<Long, PackageEntity>
    ): List<ExportMediaTrackDto> {
        val accMap = LinkedHashMap<TrackKey, TrackAccum>()
        // Chronological streak tracking per player package
        val history = PlayerHistory()

        val ordered = events
            .asSequence()
            .filter { it.kind == EventKind.MEDIA_SESSION || it.kind == EventKind.MEDIA_QUEUE_DISCOVERY }
            .sortedBy { it.tsMs }

        for (ev in ordered) {
            val pkgEntity = ev.pkgId?.let { packagesById[it] }
            val pkgName = pkgEntity?.pkgName ?: "unknown"
            val meta = MediaSessionAccumulator.parseMeta(ev.metaJson) ?: continue
            val artist = meta.artist?.trim().orEmpty()
            val title = meta.title?.trim().orEmpty()
            if (artist.isEmpty() && title.isEmpty()) continue
            val album = meta.album?.trim().orEmpty()
            if (MediaNoiseFilter.isNonMusicVoiceOrCall(pkgName, artist, title, album)) continue
            val contentKind = MediaContentClassifier.classify(
                pkgName = pkgName,
                artist = artist,
                title = title,
                album = album,
                trackDurMs = meta.trackDurMs,
                appLabel = pkgEntity?.label
            )
            val effectiveLiked = meta.liked && contentKind == MediaContentKind.MUSIC

            val key = TrackKey(
                pkgName = pkgName,
                normArtist = artist.lowercase(Locale.ROOT),
                normTitle = title.lowercase(Locale.ROOT)
            )

            if (ev.kind == EventKind.MEDIA_SESSION) {
                val playedMs = (ev.valInt ?: 0L).coerceAtLeast(0L)
                if (playedMs <= 0L) continue

                val existing = accMap[key]
                val continuation = meta.isCheckpoint == true
                val starts = if (continuation) 0 else 1
                val progress = history.advance(key, playedMs, meta.trackDurMs?.takeIf { it > 0L }, continuation, existing)
                val nextStreak = progress.streak
                val durMs = progress.duration
                val completed = progress.completed
                val pct = progress.pct
                if (existing == null) {
                    accMap[key] = TrackAccum(
                        pkgName = pkgName,
                        appLabel = pkgEntity?.label,
                        artist = artist,
                        title = title,
                        album = album,
                        isPlayed = true,
                        contentKind = contentKind,
                        liked = effectiveLiked,
                        playCount = starts,
                        maxConsecutivePlays = nextStreak,
                        completedCount = if (completed) 1 else 0,
                        totalPlayedMs = playedMs,
                        trackDurMs = durMs,
                        completionPctSum = pct ?: 0,
                        completionPctSamples = if (pct != null) 1 else 0,
                        firstPlayedMs = ev.tsMs,
                        lastPlayedMs = ev.tsMs
                    )
                } else {
                    if (!existing.isPlayed) {
                        // Upgrade queue-discovered entry to a real played track
                        existing.isPlayed = true
                        existing.firstPlayedMs = ev.tsMs
                        existing.lastPlayedMs = ev.tsMs
                    } else {
                        if (ev.tsMs < existing.firstPlayedMs) existing.firstPlayedMs = ev.tsMs
                        if (ev.tsMs >= existing.lastPlayedMs) existing.lastPlayedMs = ev.tsMs
                    }
                    existing.playCount += starts
                    if (effectiveLiked) existing.liked = true
                    if (contentKind == MediaContentKind.VIDEO) existing.contentKind = MediaContentKind.VIDEO
                    existing.maxConsecutivePlays = maxOf(existing.maxConsecutivePlays, nextStreak)
                    if (completed) existing.completedCount += 1
                    existing.totalPlayedMs += playedMs
                    if (durMs != null) existing.trackDurMs = durMs
                    if (pct != null) {
                        existing.completionPctSum += pct
                        existing.completionPctSamples += 1
                    }
                    if (artist.isNotEmpty()) existing.artist = artist
                    if (title.isNotEmpty()) existing.title = title
                    if (album.isNotEmpty()) existing.album = album
                }
            } else {
                // MEDIA_QUEUE_DISCOVERY: add only if not yet present; never inflate played metrics.
                val existing = accMap[key]
                if (existing == null) {
                    accMap[key] = TrackAccum(
                        pkgName = pkgName,
                        appLabel = pkgEntity?.label,
                        artist = artist,
                        title = title,
                        album = album,
                        isPlayed = false,
                        contentKind = contentKind,
                        liked = effectiveLiked,
                        playCount = 0,
                        maxConsecutivePlays = 0,
                        completedCount = 0,
                        totalPlayedMs = 0L,
                        trackDurMs = meta.trackDurMs?.takeIf { it > 0L },
                        completionPctSum = 0,
                        completionPctSamples = 0,
                        firstPlayedMs = ev.tsMs,
                        lastPlayedMs = ev.tsMs
                    )
                } else if (!existing.isPlayed) {
                    if (ev.tsMs > existing.lastPlayedMs) existing.lastPlayedMs = ev.tsMs
                    if (existing.album.isEmpty() && album.isNotEmpty()) existing.album = album
                }
            }
        }

        return accMap.values
            .map {
                val avgPlayed = if (it.playCount > 0) it.totalPlayedMs / it.playCount else 0L
                val avgPct = if (it.completionPctSamples > 0) {
                    it.completionPctSum / it.completionPctSamples
                } else {
                    null
                }
                ExportMediaTrackDto(
                    pkgName = it.pkgName,
                    artist = it.artist,
                    title = it.title,
                    album = it.album,
                    source = if (it.isPlayed) "played" else "queue",
                    contentType = it.contentKind.id,
                    liked = it.liked && it.contentKind == MediaContentKind.MUSIC,
                    playCount = it.playCount,
                    maxConsecutivePlays = it.maxConsecutivePlays,
                    completedCount = it.completedCount,
                    avgPlayedMs = avgPlayed,
                    trackDurMs = it.trackDurMs,
                    avgCompletionPct = avgPct,
                    totalPlayedMs = it.totalPlayedMs,
                    firstPlayedMs = it.firstPlayedMs,
                    lastPlayedMs = it.lastPlayedMs
                )
            }
            .sortedWith(
                compareByDescending<ExportMediaTrackDto> { it.lastPlayedMs }
                    .thenByDescending { it.totalPlayedMs }
                    .thenBy { it.pkgName }
            )
    }

    /**
     * Builds smart per-track summaries for the Day/Week "медиа" UI section (counts, repeat streaks,
     * total duration, completion %) directly from queried `MEDIA_SESSION` rows.
     */
    fun aggregatePlayedTracksForUi(rows: List<MediaSessionEventRow>): List<SmartMediaTrackSummary> {
        if (rows.isEmpty()) return emptyList()
        val ordered = rows.sortedBy { it.tsMs }
        val accMap = LinkedHashMap<TrackKey, TrackAccum>()
        val history = PlayerHistory()

        for (row in ordered) {
            val playedMs = (row.valInt ?: 0L).coerceAtLeast(0L)
            if (playedMs <= 0L) continue
            val pkgName = row.pkgName ?: "unknown"
            val meta = MediaSessionAccumulator.parseMeta(row.metaJson)
            val artist = meta?.artist?.trim().orEmpty()
            val title = meta?.title?.trim().orEmpty()
            if (title.isBlank()) continue
            val album = meta?.album?.trim().orEmpty()
            if (MediaNoiseFilter.isNonMusicVoiceOrCall(pkgName, artist, title, album)) continue
            val contentKind = MediaContentClassifier.classify(
                pkgName = pkgName,
                artist = artist,
                title = title,
                album = album,
                trackDurMs = meta?.trackDurMs,
                appLabel = row.label
            )
            val effectiveLiked = meta?.liked == true && contentKind == MediaContentKind.MUSIC
            val key = TrackKey(
                pkgName = pkgName,
                normArtist = artist.lowercase(Locale.ROOT),
                normTitle = title.lowercase(Locale.ROOT)
            )

            val existing = accMap[key]
            val continuation = meta?.isCheckpoint == true
            val starts = if (continuation) 0 else 1
            val progress = history.advance(key, playedMs, meta?.trackDurMs?.takeIf { it > 0L }, continuation, existing)
            val nextStreak = progress.streak
            val durMs = progress.duration
            val completed = progress.completed
            val pct = progress.pct
            if (existing == null) {
                accMap[key] = TrackAccum(
                    pkgName = pkgName,
                    appLabel = row.label,
                    artist = artist,
                    title = title,
                    album = album,
                    isPlayed = true,
                    contentKind = contentKind,
                    liked = effectiveLiked,
                    playCount = starts,
                    maxConsecutivePlays = nextStreak,
                    completedCount = if (completed) 1 else 0,
                    totalPlayedMs = playedMs,
                    trackDurMs = durMs,
                    completionPctSum = pct ?: 0,
                    completionPctSamples = if (pct != null) 1 else 0,
                    firstPlayedMs = row.tsMs,
                    lastPlayedMs = row.tsMs
                )
            } else {
                existing.playCount += starts
                if (effectiveLiked) existing.liked = true
                if (contentKind == MediaContentKind.VIDEO) existing.contentKind = MediaContentKind.VIDEO
                existing.maxConsecutivePlays = maxOf(existing.maxConsecutivePlays, nextStreak)
                if (completed) existing.completedCount += 1
                existing.totalPlayedMs += playedMs
                if (row.tsMs > existing.lastPlayedMs) existing.lastPlayedMs = row.tsMs
                if (durMs != null) existing.trackDurMs = durMs
                if (pct != null) {
                    existing.completionPctSum += pct
                    existing.completionPctSamples += 1
                }
            }
        }

        return accMap.values
            .map {
                SmartMediaTrackSummary(
                    pkgName = it.pkgName,
                    appLabel = it.appLabel,
                    artist = it.artist.takeIf { s -> s.isNotEmpty() },
                    title = it.title.takeIf { s -> s.isNotEmpty() },
                    liked = it.liked && it.contentKind == MediaContentKind.MUSIC,
                    playCount = it.playCount,
                    maxConsecutivePlays = it.maxConsecutivePlays,
                    completedCount = it.completedCount,
                    totalPlayedMs = it.totalPlayedMs,
                    avgCompletionPct = if (it.completionPctSamples > 0) it.completionPctSum / it.completionPctSamples else null,
                    lastPlayedMs = it.lastPlayedMs,
                    contentKind = it.contentKind
                )
            }
            .sortedWith(
                compareByDescending<SmartMediaTrackSummary> { it.totalPlayedMs }
                    .thenByDescending { it.playCount }
                    .thenByDescending { it.lastPlayedMs }
            )
    }

    fun encodeJsonlBytes(tracks: List<ExportMediaTrackDto>): ByteArray {
        if (tracks.isEmpty()) return ByteArray(0)
        val baos = ByteArrayOutputStream()
        BufferedWriter(OutputStreamWriter(baos, Charsets.UTF_8)).use { writer ->
            for (track in tracks) {
                writer.write(json.encodeToString(ExportMediaTrackDto.serializer(), track))
                writer.newLine()
            }
        }
        return baos.toByteArray()
    }
}
