package dev.kagami.telemetry.data.music

import dev.kagami.telemetry.data.archive.ColdArchiver
import dev.kagami.telemetry.data.archive.CompactEventLine
import dev.kagami.telemetry.data.db.ArchiveIndexEntity
import dev.kagami.telemetry.data.db.EventEntity
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.KagamiDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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

class ListeningStore(
    database: KagamiDatabase,
    archiver: ColdArchiver,
    scope: CoroutineScope
) {
    // Changing the search, sort or date must not decompress history again.
    private val archives = database.archiveIndexDao().observeAll().distinctUntilChanged().map { entries ->
        val files = archiver.listArchiveFiles().associateBy { it.name }
        val rows = mutableListOf<EventEntity>()
        var errors = files.keys.minus(entries.map { it.fileName }.toSet()).size
        for (entry in entries) {
            try {
                rows += readArchivedSessions(files.getValue(entry.fileName), entry)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                errors++
            }
        }
        Archived(rows, errors)
    }.catch { emit(Archived(emptyList(), 1)) }.flowOn(Dispatchers.IO).shareIn(scope, SharingStarted.WhileSubscribed(5_000L, 0L), replay = 1)

    private val sessions = database.eventDao()
        .observeEventsByKindInRange(EventKind.MEDIA_SESSION, 0L, Long.MAX_VALUE)
        .distinctUntilChanged()
    private val players = database.packageDao().observeAll().distinctUntilChanged()
        .map { rows -> rows.associateBy { it.id } }

    fun observe(endDay: LocalDate, days: Int): Flow<ListeningLibrary> {
        val zone = ZoneId.systemDefault()
        val from = if (days == 0) 0L else endDay.minusDays(days - 1L).atStartOfDay(zone).toInstant().toEpochMilli()
        val until = if (days == 0) Long.MAX_VALUE else endDay.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return combine(sessions, archives, players) { hot, cold, packages ->
            listeningLibrary(hot, cold.rows, packages, cold.errors, from, until, zone)
        }.flowOn(Dispatchers.Default).catch {
            emit(ListeningLibrary(emptyList(), 0, 0, 0, 0, failed = true))
        }
    }
}
