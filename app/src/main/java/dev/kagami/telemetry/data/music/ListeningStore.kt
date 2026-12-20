package dev.kagami.telemetry.data.music

import dev.kagami.telemetry.collector.MediaContentKind
import dev.kagami.telemetry.data.archive.ColdArchiver
import dev.kagami.telemetry.data.archive.CompactEventLine
import dev.kagami.telemetry.data.db.ArchiveIndexEntity
import dev.kagami.telemetry.data.db.EventEntity
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.KagamiDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.Json
import java.io.File
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import java.time.YearMonth
import java.util.zip.GZIPInputStream

private val json = Json { ignoreUnknownKeys = true }

internal suspend fun readArchivedSessions(file: File, entry: ArchiveIndexEntity): List<EventEntity> {
    val digest = MessageDigest.getInstance("SHA-256")
    val rows = mutableListOf<EventEntity>()
    val context = currentCoroutineContext()
    val input = DigestInputStream(file.inputStream().buffered(), digest)
    input.use {
        GZIPInputStream(it).bufferedReader().useLines { lines ->
            for (line in lines) {
                context.ensureActive()
                if (line.isBlank()) continue
                val e = json.decodeFromString(CompactEventLine.serializer(), line)
                if (e.k == EventKind.MEDIA_SESSION) {
                    rows += EventEntity(tsMs = e.t, tzOffsetMin = e.z, kind = e.k,
                        pkgId = e.p, valInt = e.v, metaJson = e.m)
                }
            }
        }
    }
    val actual = digest.digest().joinToString("") { "%02x".format(it) }
    check(actual.equals(entry.sha256, ignoreCase = true)) { "Archive checksum mismatch" }
    return rows
}

private data class Archived(val rows: List<EventEntity>, val errors: Int)

// Archive names use the device timezone at creation. Use a margin for timezone
// changes and for sessions whose final timestamp falls in the following month.
internal fun relevantArchive(month: String, start: LocalDate, end: LocalDate): Boolean {
    val key = runCatching { YearMonth.parse(month) }.getOrNull() ?: return true
    return key >= YearMonth.from(start.minusDays(2)) && key <= YearMonth.from(end.plusDays(3))
}

class ListeningStore(
    private val database: KagamiDatabase,
    private val archiver: ColdArchiver,
    private val favoriteTracksStore: FavoriteTracksStore? = null
) {
    private fun archives(start: LocalDate?, end: LocalDate) = database.archiveIndexDao().observeAll()
        .distinctUntilChanged().map { entries ->
            val files = archiver.listArchiveFiles().associateBy { it.name }
            val rows = mutableListOf<EventEntity>()
            val missing = files.keys - entries.map { it.fileName }.toSet()
            var errors = missing.count { name ->
                start == null || relevantArchive(name.removePrefix("events_").removeSuffix(".jsonl.gz"), start, end)
            }
            for (entry in entries) {
                if (start != null && !relevantArchive(entry.monthKey, start, end)) continue
                try {
                    rows += readArchivedSessions(files.getValue(entry.fileName), entry)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    errors++
                }
            }
            Archived(rows, errors)
        }.catch { emit(Archived(emptyList(), 1)) }.flowOn(Dispatchers.IO)

    private val players = database.packageDao().observeAll().distinctUntilChanged()
        .map { rows -> rows.associateBy { it.id } }

    fun observe(
        endDay: LocalDate,
        days: Int,
        source: Flow<String>,
        contentFilter: Flow<MediaContentKind?> = flowOf(null)
    ): Flow<ListeningLibrary> {
        val zone = ZoneId.systemDefault()
        val start = if (days == 0) null else endDay.minusDays(days - 1L)
        val from = start?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: 0L
        val until = if (days == 0) Long.MAX_VALUE else endDay.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val readUntil = if (days == 0) Long.MAX_VALUE else until + 86_400_000L
        val sessions = database.eventDao()
            .observeEventsByKindInRange(EventKind.MEDIA_SESSION, from, readUntil)
            .distinctUntilChanged()
        val favoritesFlow = favoriteTracksStore?.keys ?: flowOf(emptySet())
        val addedDatesFlow = favoriteTracksStore?.addedDates ?: flowOf(emptyMap())
        val protectedFlow = favoriteTracksStore?.protectedKeys ?: flowOf(emptySet())
        val favBundleFlow = combine(favoritesFlow, addedDatesFlow, protectedFlow) { keys, dates, protected ->
            Triple(keys, dates, protected)
        }
        val queryFilterFlow = combine(source, contentFilter) { src, kind -> src to kind }
        // Source changes reuse the existing database result and decompressed months.
        return combine(sessions, archives(start, endDay), players, queryFilterFlow, favBundleFlow) { hot, cold, packages, (filter, kind), (favKeys, addedMap, protectedKeys) ->
            listeningLibrary(hot, cold.rows, packages, cold.errors, from, until, zone, filter, favKeys, addedMap, protectedKeys, kind)
        }.flowOn(Dispatchers.Default).catch {
            emit(ListeningLibrary(emptyList(), 0, 0, 0, 0, failed = true))
        }
    }
}
