package dev.kagami.telemetry.data.archive

import android.content.Context
import dev.kagami.telemetry.data.db.ArchiveIndexEntity
import dev.kagami.telemetry.data.db.KagamiDatabase
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.data.db.SyncStateEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

@Serializable
data class CompactEventLine(
    @SerialName("t") val t: Long,
    @SerialName("z") val z: Int,
    @SerialName("k") val k: Int,
    @SerialName("p") val p: Long? = null,
    @SerialName("v") val v: Long? = null,
    @SerialName("m") val m: String? = null
)

data class ColdArchiveResult(
    val archivedMonths: Int,
    val archivedEvents: Int,
    val freedBytesApprox: Long
)

class ColdArchiver(
    private val context: Context,
    private val database: KagamiDatabase
) {
    private val eventDao = database.eventDao()
    private val archiveIndexDao = database.archiveIndexDao()
    private val syncStateDao = database.syncStateDao()

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    fun archiveDir(): File {
        return File(context.filesDir, ARCHIVE_DIR_NAME).apply { mkdirs() }
    }

    fun listArchiveFiles(): List<File> {
        val dir = archiveDir()
        return dir.listFiles { file ->
            file.isFile && file.name.startsWith("events_") && file.name.endsWith(".jsonl.gz")
        }?.sortedBy { it.name } ?: emptyList()
    }

    suspend fun archiveOlderThan(
        retentionDays: Int = 90,
        nowMs: Long = System.currentTimeMillis()
    ): ColdArchiveResult = withContext(Dispatchers.IO) {
        val prevSync = syncStateDao.get(SyncSource.COLD_ARCHIVER)
        try {
            val bounds = eventDao.getEventBounds()
            val minTs = bounds.minTs
            if (minTs == null) {
                syncStateDao.upsert(
                    SyncStateEntity(
                        source = SyncSource.COLD_ARCHIVER,
                        lastTsMs = prevSync?.lastTsMs ?: 0L,
                        lastVal = prevSync?.lastVal ?: 0L,
                        lastRunTsMs = nowMs,
                        lastRunStatus = "ok",
                        lastError = null
                    )
                )
                return@withContext ColdArchiveResult(0, 0, 0L)
            }

            val zoneId = ZoneId.systemDefault()
            val nowZdt = Instant.ofEpochMilli(nowMs).atZone(zoneId)
            val cutoffZdt = nowZdt.minusDays(retentionDays.toLong().coerceAtLeast(0L))
            val cutoffMonth = minOf(YearMonth.from(cutoffZdt), YearMonth.from(nowZdt))
            val firstMonth = YearMonth.from(Instant.ofEpochMilli(minTs).atZone(zoneId))

            if (!firstMonth.isBefore(cutoffMonth)) {
                syncStateDao.upsert(
                    SyncStateEntity(
                        source = SyncSource.COLD_ARCHIVER,
                        lastTsMs = prevSync?.lastTsMs ?: 0L,
                        lastVal = prevSync?.lastVal ?: 0L,
                        lastRunTsMs = nowMs,
                        lastRunStatus = "ok",
                        lastError = null
                    )
                )
                return@withContext ColdArchiveResult(0, 0, 0L)
            }

            val dbBytesBefore = measureDbBytes()
            var archivedMonths = 0
            var archivedEvents = 0
            var latestArchivedTsMs: Long? = null

            var month = firstMonth
            while (month.isBefore(cutoffMonth)) {
                val monthStartMs = month.atDay(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
                val monthEndMs = month.plusMonths(1).atDay(1).atStartOfDay(zoneId).toInstant().toEpochMilli()

                val events = eventDao.getRangeOrdered(monthStartMs, monthEndMs)
                if (events.isNotEmpty()) {
                    val monthKey = month.toString()
                    val fileName = "events_${monthKey}.jsonl.gz"
                    val dir = archiveDir()
                    val targetFile = File(dir, fileName)
                    val tmpFile = File(dir, "$fileName.tmp")

                    try {
                        val dbLines = events.map { ev ->
                            CompactEventLine(
                                t = ev.tsMs,
                                z = ev.tzOffsetMin,
                                k = ev.kind,
                                p = ev.pkgId,
                                v = ev.valInt,
                                m = ev.metaJson
                            )
                        }

                        val linesToWrite = if (targetFile.exists()) {
                            mergeExistingArchiveLines(targetFile, dbLines)
                        } else {
                            dbLines
                        }

                        BufferedWriter(
                            OutputStreamWriter(
                                GZIPOutputStream(BufferedOutputStream(FileOutputStream(tmpFile))),
                                Charsets.UTF_8
                            )
                        ).use { writer ->
                            for (line in linesToWrite) {
                                writer.write(json.encodeToString(CompactEventLine.serializer(), line))
                                writer.newLine()
                            }
                        }

                        val (verifiedCount, sha256Hex) = verifyAndHashGzipJsonl(tmpFile)
                        if (verifiedCount != linesToWrite.size) {
                            throw IllegalStateException(
                                "Cold archive verification failed for $fileName: expected ${linesToWrite.size} lines, got $verifiedCount"
                            )
                        }

                        moveAtomically(tmpFile, targetFile)

                        archiveIndexDao.upsert(
                            ArchiveIndexEntity(
                                monthKey = monthKey,
                                fileName = fileName,
                                eventCount = linesToWrite.size,
                                sizeBytes = targetFile.length(),
                                sha256 = sha256Hex,
                                createdTsMs = nowMs
                            )
                        )

                        eventDao.deleteRange(monthStartMs, monthEndMs)
                        archivedMonths++
                        archivedEvents += events.size
                        val batchMaxTs = events.last().tsMs
                        latestArchivedTsMs = maxOf(latestArchivedTsMs ?: batchMaxTs, batchMaxTs)
                    } finally {
                        if (tmpFile.exists()) {
                            tmpFile.delete()
                        }
                    }
                }

                month = month.plusMonths(1)
            }

            if (archivedEvents > 0) {
                runCatching {
                    database.openHelper.writableDatabase.execSQL("PRAGMA incremental_vacuum")
                }
            }

            val dbBytesAfter = measureDbBytes()
            val freedBytesApprox = (dbBytesBefore - dbBytesAfter).coerceAtLeast(0L)

            syncStateDao.upsert(
                SyncStateEntity(
                    source = SyncSource.COLD_ARCHIVER,
                    lastTsMs = latestArchivedTsMs ?: prevSync?.lastTsMs ?: 0L,
                    lastVal = (prevSync?.lastVal ?: 0L) + archivedEvents.toLong(),
                    lastRunTsMs = nowMs,
                    lastRunStatus = "ok",
                    lastError = null
                )
            )

            ColdArchiveResult(
                archivedMonths = archivedMonths,
                archivedEvents = archivedEvents,
                freedBytesApprox = freedBytesApprox
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            runCatching {
                syncStateDao.upsert(
                    SyncStateEntity(
                        source = SyncSource.COLD_ARCHIVER,
                        lastTsMs = prevSync?.lastTsMs ?: 0L,
                        lastVal = prevSync?.lastVal ?: 0L,
                        lastRunTsMs = nowMs,
                        lastRunStatus = "error",
                        lastError = t.message?.take(500) ?: t::class.java.simpleName
                    )
                )
            }
            throw t
        }
    }

    private fun mergeExistingArchiveLines(
        existingFile: File,
        newLines: List<CompactEventLine>
    ): List<CompactEventLine> {
        val merged = ArrayList<CompactEventLine>(newLines.size)
        val seenKeys = HashSet<Triple<Long, Int, Long?>>()

        BufferedReader(
            InputStreamReader(
                GZIPInputStream(BufferedInputStream(FileInputStream(existingFile))),
                Charsets.UTF_8
            )
        ).use { reader ->
            reader.lineSequence().forEach { rawLine ->
                val trimmed = rawLine.trim()
                if (trimmed.isNotEmpty()) {
                    val parsed = json.decodeFromString(CompactEventLine.serializer(), trimmed)
                    if (seenKeys.add(Triple(parsed.t, parsed.k, parsed.p))) {
                        merged += parsed
                    }
                }
            }
        }

        for (line in newLines) {
            if (seenKeys.add(Triple(line.t, line.k, line.p))) {
                merged += line
            }
        }

        merged.sortBy { it.t }
        return merged
    }

    private fun verifyAndHashGzipJsonl(file: File): Pair<Int, String> {
        var lineCount = 0
        BufferedReader(
            InputStreamReader(
                GZIPInputStream(BufferedInputStream(FileInputStream(file))),
                Charsets.UTF_8
            )
        ).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isNotEmpty()) {
                    lineCount++
                }
            }
        }

        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16 * 1024)
        BufferedInputStream(FileInputStream(file)).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        val sha256Hex = digest.digest().joinToString("") { "%02x".format(it) }
        return lineCount to sha256Hex
    }

    private fun moveAtomically(src: File, dst: File) {
        val srcPath = src.toPath()
        val dstPath = dst.toPath()
        try {
            Files.move(
                srcPath,
                dstPath,
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: Exception) {
            Files.move(srcPath, dstPath, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun measureDbBytes(): Long {
        val dbFile = context.getDatabasePath(KagamiDatabase.DB_NAME)
        val walFile = File("${dbFile.path}-wal")
        return (if (dbFile.exists()) dbFile.length() else 0L) +
            (if (walFile.exists()) walFile.length() else 0L)
    }

    companion object {
        private const val ARCHIVE_DIR_NAME = "cold_archives"
    }
}
