package dev.kagami.telemetry.data.export

import android.content.Context
import android.os.Build
import androidx.room.withTransaction
import dev.kagami.telemetry.BuildConfig
import dev.kagami.telemetry.bridge.VespianBridgeClient
import dev.kagami.telemetry.collector.DailyScrollSummary
import dev.kagami.telemetry.collector.HourlyScrollMetrics
import dev.kagami.telemetry.collector.SummaryAggregator
import dev.kagami.telemetry.data.archive.ColdArchiver
import dev.kagami.telemetry.data.archive.CompactEventLine
import dev.kagami.telemetry.data.db.ArchiveIndexEntity
import dev.kagami.telemetry.data.db.DailySummaryEntity
import dev.kagami.telemetry.data.db.EventEntity
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.HourlySummaryEntity
import dev.kagami.telemetry.data.db.KagamiDatabase
import dev.kagami.telemetry.data.db.MoodTagEntity
import dev.kagami.telemetry.data.db.PackageEntity
import dev.kagami.telemetry.data.prefs.KagamiPrefsStore
import dev.kagami.telemetry.data.net.NetworkTrafficStore
import dev.kagami.telemetry.data.repo.RawTelemetryEvent
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.geo.GeoTripTrackStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.LocalDate
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class ExportDateRangeDto(
    val fromMs: Long,
    val toMs: Long
)

@Serializable
data class BackupManifestDto(
    val schemaVersion: Int = 1,
    val app: String = "kagami",
    val versionName: String = "",
    val model: String = "",
    val exportedAtMs: Long = 0L,
    val tzOffsetMin: Int = 0,
    val dateRange: ExportDateRangeDto? = null,
    @SerialName("media_tracking_enabled_since_ms") val mediaTrackingEnabledSinceMs: Long? = null,
    val vespianSleepCompatible: Boolean? = null,
    val kindMap: Map<String, String> = EventKind.kindMap(),
    val fileSha256: Map<String, String> = emptyMap()
)

@Serializable
data class ExportSleepWindowDto(
    @SerialName("start_ms") val startMs: Long,
    @SerialName("end_ms") val endMs: Long,
    @SerialName("dur_ms") val durationMs: Long,
    @SerialName("night_checks") val nightChecks: Int = 0
)

@Serializable
data class ExportPackageDto(
    val id: Long,
    val pkgName: String,
    val label: String? = null,
    val category: Int = -1
)

@Serializable
data class ExportDailySummaryDto(
    @SerialName("day_key") val dayKey: String,
    @SerialName("tz_offset_min") val tzOffsetMin: Int = 0,
    @SerialName("screen_time_ms") val screenTimeMs: Long = 0L,
    @SerialName("unlock_count") val unlockCount: Int = 0,
    @SerialName("screen_on_count") val screenOnCount: Int = 0,
    @SerialName("app_switch_count") val appSwitchCount: Int = 0,
    @SerialName("steps") val steps: Int = 0,
    @SerialName("sleep_start_ms") val sleepStartMs: Long? = null,
    @SerialName("sleep_end_ms") val sleepEndMs: Long? = null,
    @SerialName("sleep_windows") val sleepWindows: List<ExportSleepWindowDto> = emptyList(),
    @SerialName("top_apps_json") val topAppsJson: String = "{}",
    @SerialName("avg_battery_pct") val avgBatteryPct: Int? = null,
    @SerialName("notification_count") val notificationCount: Int = 0,
    @SerialName("browse_total_ms") val browseTotalMs: Long? = null,
    @SerialName("browse_long_sessions") val browseLongSessions: Int? = null,
    @SerialName("browse_night_ms") val browseNightMs: Long? = null,
    @SerialName("browse_burst_hours") val browseBurstHours: Int? = null,
    @SerialName("video_watch_ms") val videoWatchMs: Long? = null,
    @SerialName("video_rapid_flip_ms") val videoRapidFlipMs: Long? = null,
    @SerialName("video_browse_ms") val videoBrowseMs: Long? = null,
    @SerialName("updated_ts_ms") val updatedTsMs: Long = 0L
)

@Serializable
data class ExportHourlySummaryDto(
    @SerialName("hour_start_ms") val hourStartMs: Long,
    @SerialName("tz_offset_min") val tzOffsetMin: Int = 0,
    @SerialName("screen_time_ms") val screenTimeMs: Long = 0L,
    @SerialName("unlock_count") val unlockCount: Int = 0,
    @SerialName("screen_on_count") val screenOnCount: Int = 0,
    @SerialName("app_switch_count") val appSwitchCount: Int = 0,
    @SerialName("steps") val steps: Int = 0,
    @SerialName("top_apps_json") val topAppsJson: String = "{}",
    @SerialName("avg_battery_pct") val avgBatteryPct: Int? = null,
    @SerialName("notification_count") val notificationCount: Int = 0,
    @SerialName("browse_total_ms") val browseTotalMs: Long? = null,
    @SerialName("browse_long_sessions") val browseLongSessions: Int? = null,
    @SerialName("browse_night_ms") val browseNightMs: Long? = null,
    @SerialName("browse_burst_hour") val browseBurstHour: Boolean? = null,
    @SerialName("updated_ts_ms") val updatedTsMs: Long = 0L
)

@Serializable
data class ExportMoodTagDto(
    @SerialName("ts_ms") val tsMs: Long,
    @SerialName("tz_offset_min") val tzOffsetMin: Int = 0,
    @SerialName("energy") val energy: Int? = null,
    @SerialName("anxiety") val anxiety: Int? = null,
    @SerialName("focus") val focus: Int? = null,
    @SerialName("tags_csv") val tagsCsv: String = "",
    @SerialName("note") val note: String? = null
)

data class ExportResult(
    val totalEvents: Int,
    val dailySummaries: Int,
    val archiveFiles: Int,
    val bytesWritten: Long
)

data class ImportResult(
    val importedEvents: Int,
    val importedDailySummaries: Int,
    val importedMoodTags: Int,
    val importedArchives: Int
)

class BackupTransferManager(
    private val context: Context,
    private val database: KagamiDatabase,
    private val repository: TelemetryRepository,
    private val archiver: ColdArchiver,
    private val vespianBridge: VespianBridgeClient? = null,
    private val prefsStore: KagamiPrefsStore? = null,
    private val geoTripTrackStore: GeoTripTrackStore? = null,
    private val networkTrafficStore: NetworkTrafficStore? = null
) {
    private val packageDao = database.packageDao()
    private val eventDao = database.eventDao()
    private val summaryDao = database.summaryDao()
    private val moodTagDao = database.moodTagDao()
    private val archiveIndexDao = database.archiveIndexDao()

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    suspend fun exportZip(
        outputStream: OutputStream
    ): ExportResult = withContext(Dispatchers.IO) {
        val nowMs = System.currentTimeMillis()
        val aggregator = SummaryAggregator(database)
        runCatching { aggregator.rebuildAllDaysFromEvents(nowMs = nowMs) }

        val packages = packageDao.getAll().sortedBy { it.id }
        val dailySummaries = summaryDao.getAllDaily()
        val hourlySummaries = summaryDao.getAllHourly()
        val moodTags = moodTagDao.getAllOrdered()
        val archiveFiles = archiver.listArchiveFiles()
        val archiveIndexByName = archiveIndexDao.getAll().associateBy { it.fileName }

        val sleepWindowsByDay = HashMap<String, List<ExportSleepWindowDto>>(dailySummaries.size)
        val scrollByDay = HashMap<String, DailyScrollSummary>(dailySummaries.size)
        val scrollByHourStart = HashMap<Long, HourlyScrollMetrics>()
        val uiSettings = prefsStore?.settings?.value
        val activeWatchlist = if (uiSettings?.scrollTrackingEnabled == true) {
            uiSettings.scrollWatchlistPackages
        } else {
            emptySet()
        }
        val thresholdMin = uiSettings?.scrollLongSessionThresholdMin ?: 15
        val mediaEnabled = uiSettings?.mediaTrackingEnabled == true
        val earliestMediaTs = if (mediaEnabled) {
            eventDao.getEarliestTimestampByKind(EventKind.MEDIA_SESSION)
        } else {
            null
        }
        val mediaEnabledSinceMs = if (mediaEnabled) {
            KagamiPrefsStore.resolveMediaTrackingEnabledSinceMs(
                prefsSinceMs = uiSettings?.mediaTrackingVerifiedSinceMs ?: 0L,
                earliestMediaEventTsMs = earliestMediaTs
            ).also { resolved ->
                if (resolved > 0L) prefsStore?.markMediaTrackingVerified(resolved)
            }
        } else {
            0L
        }
        val packageLabels = packages.associate { it.pkgName to (it.label ?: it.pkgName) }
        val packagesById = packages.associateBy { it.id }

        for (d in dailySummaries) {
            val parsedDate = runCatching { LocalDate.parse(d.dayKey) }.getOrNull()
            if (parsedDate != null) {
                val windows = aggregator.computeSleepWindowsForDay(parsedDate).map { w ->
                    ExportSleepWindowDto(
                        startMs = w.startMs,
                        endMs = w.endMs,
                        durationMs = w.durationMs,
                        nightChecks = w.nightChecksCount
                    )
                }
                sleepWindowsByDay[d.dayKey] = windows

                if (activeWatchlist.isNotEmpty() || mediaEnabled) {
                    val scroll = aggregator.computeScrollSummaryForDay(
                        date = parsedDate,
                        watchlistPackages = activeWatchlist,
                        longSessionThresholdMin = thresholdMin,
                        mediaTrackingEnabled = mediaEnabled,
                        packageLabels = packageLabels,
                        mediaVerifiedSinceMs = mediaEnabledSinceMs
                    )
                    scrollByDay[d.dayKey] = scroll
                    for (hm in scroll.hourly) {
                        scrollByHourStart[hm.hourStartMs] = hm
                    }
                }
            }
        }

        val packagesBytes = json.encodeToString(
            ListSerializer(ExportPackageDto.serializer()),
            packages.map {
                ExportPackageDto(
                    id = it.id,
                    pkgName = it.pkgName,
                    label = it.label,
                    category = it.category
                )
            }
        ).toByteArray(Charsets.UTF_8)

        val dailyBytes = buildJsonlBytes(dailySummaries) { d ->
            val windows = sleepWindowsByDay[d.dayKey].orEmpty()
            val scroll = scrollByDay[d.dayKey]
            val hasWatchlist = activeWatchlist.isNotEmpty() && scroll != null
            val hasVideo = mediaEnabled && scroll != null && scroll.videoBreakdowns.isNotEmpty()
            json.encodeToString(
                ExportDailySummaryDto.serializer(),
                ExportDailySummaryDto(
                    dayKey = d.dayKey,
                    tzOffsetMin = d.tzOffsetMin,
                    screenTimeMs = d.screenTimeMs,
                    unlockCount = d.unlockCount,
                    screenOnCount = d.screenOnCount,
                    appSwitchCount = d.appSwitchCount,
                    steps = d.steps,
                    sleepStartMs = d.sleepStartMs,
                    sleepEndMs = d.sleepEndMs,
                    sleepWindows = windows,
                    topAppsJson = d.topAppsJson,
                    avgBatteryPct = d.avgBatteryPct,
                    notificationCount = d.notificationCount,
                    browseTotalMs = if (hasWatchlist) scroll!!.browseTotalMs else null,
                    browseLongSessions = if (hasWatchlist) scroll!!.browseLongSessions else null,
                    browseNightMs = if (hasWatchlist) scroll!!.browseNightMs else null,
                    browseBurstHours = if (hasWatchlist) scroll!!.browseBurstHours else null,
                    videoWatchMs = if (hasVideo) scroll!!.totalVideoWatchMs else null,
                    videoRapidFlipMs = if (hasVideo) scroll!!.totalVideoRapidFlipMs else null,
                    videoBrowseMs = if (hasVideo) scroll!!.totalVideoBrowseMs else null,
                    updatedTsMs = d.updatedTsMs
                )
            )
        }

        val hourlyBytes = buildJsonlBytes(hourlySummaries) { h ->
            val hm = if (activeWatchlist.isNotEmpty()) scrollByHourStart[h.hourStartMs] else null
            json.encodeToString(
                ExportHourlySummaryDto.serializer(),
                ExportHourlySummaryDto(
                    hourStartMs = h.hourStartMs,
                    tzOffsetMin = h.tzOffsetMin,
                    screenTimeMs = h.screenTimeMs,
                    unlockCount = h.unlockCount,
                    screenOnCount = h.screenOnCount,
                    appSwitchCount = h.appSwitchCount,
                    steps = h.steps,
                    topAppsJson = h.topAppsJson,
                    avgBatteryPct = h.avgBatteryPct,
                    notificationCount = h.notificationCount,
                    browseTotalMs = hm?.browseTotalMs,
                    browseLongSessions = hm?.browseLongSessions,
                    browseNightMs = hm?.browseNightMs,
                    browseBurstHour = hm?.isBurstHour,
                    updatedTsMs = h.updatedTsMs
                )
            )
        }

        val moodBytes = buildJsonlBytes(moodTags) { m ->
            json.encodeToString(
                ExportMoodTagDto.serializer(),
                ExportMoodTagDto(
                    tsMs = m.tsMs,
                    tzOffsetMin = m.tzOffsetMin,
                    energy = m.energy,
                    anxiety = m.anxiety,
                    focus = m.focus,
                    tagsCsv = m.tagsCsv,
                    note = m.note
                )
            )
        }

        // Stream hot events in bounded pages to avoid OOM on large 90-day databases,
        // while collecting only MEDIA_SESSION rows for media_tracks.jsonl and exact timestamp bounds.
        val hotEventsTmp = File.createTempFile("kagami_hot_events_", ".jsonl.gz", context.cacheDir)
        val tripsGeoTmp = File.createTempFile("kagami_trips_geo_", ".jsonl.gz", context.cacheDir)
        try {
            var hotEventCount = 0
            var minHotTs: Long? = null
            var maxHotTs: Long? = null
            val mediaEvents = ArrayList<EventEntity>()

            BufferedWriter(
                OutputStreamWriter(
                    GZIPOutputStream(BufferedOutputStream(FileOutputStream(hotEventsTmp))),
                    Charsets.UTF_8
                )
            ).use { writer ->
                var cursorId = 0L
                while (true) {
                    val page = eventDao.getEventsAfterId(cursorId, EXPORT_PAGE_SIZE)
                    if (page.isEmpty()) break
                    for (ev in page) {
                        hotEventCount++
                        if (minHotTs == null || ev.tsMs < minHotTs) minHotTs = ev.tsMs
                        if (maxHotTs == null || ev.tsMs > maxHotTs) maxHotTs = ev.tsMs
                        if (ev.kind == EventKind.MEDIA_SESSION) {
                            mediaEvents += ev
                        }
                        val compact = CompactEventLine(
                            t = ev.tsMs,
                            z = ev.tzOffsetMin,
                            k = ev.kind,
                            p = ev.pkgId,
                            v = ev.valInt,
                            m = ev.metaJson
                        )
                        writer.write(json.encodeToString(CompactEventLine.serializer(), compact))
                        writer.newLine()
                    }
                    cursorId = page.last().id
                    if (page.size < EXPORT_PAGE_SIZE) break
                }
            }

            val mediaTracks = MediaTrackExporter.aggregateTracks(mediaEvents, packagesById)
            val mediaTracksBytes = MediaTrackExporter.encodeJsonlBytes(mediaTracks)

            val vespianBytes = vespianBridge?.readCachedPayloadJson()?.toByteArray(Charsets.UTF_8)
            val netTrafficBytes = networkTrafficStore?.exportJsonl()?.takeIf { it.isNotBlank() }?.toByteArray(Charsets.UTF_8)
            val includeGeoTracks = uiSettings?.exportGeoTracksEnabled == true && geoTripTrackStore != null
            val exportedTripsCount = if (includeGeoTracks) {
                geoTripTrackStore!!.writeTripsGzip(tripsGeoTmp)
            } else {
                0
            }

            val fileSha256 = linkedMapOf<String, String>()
            fileSha256[ENTRY_PACKAGES] = sha256Hex(packagesBytes)
            fileSha256[ENTRY_DAILY_SUMMARY] = sha256Hex(dailyBytes)
            fileSha256[ENTRY_HOURLY_SUMMARY] = sha256Hex(hourlyBytes)
            fileSha256[ENTRY_MOOD_TAGS] = sha256Hex(moodBytes)
            fileSha256[ENTRY_MEDIA_TRACKS] = sha256Hex(mediaTracksBytes)
            fileSha256[ENTRY_HOT_EVENTS] = sha256Hex(hotEventsTmp)
            if (netTrafficBytes != null) {
                fileSha256[ENTRY_NETWORK_TRAFFIC] = sha256Hex(netTrafficBytes)
            }
            if (exportedTripsCount > 0 && tripsGeoTmp.length() > 0L) {
                fileSha256[ENTRY_TRIPS_GEO] = sha256Hex(tripsGeoTmp)
            }
            if (vespianBytes != null) {
                fileSha256[ENTRY_VESPIAN_SLEEP] = sha256Hex(vespianBytes)
            }

            for (archiveFile in archiveFiles) {
                fileSha256["$ENTRY_ARCHIVE_PREFIX${archiveFile.name}"] = sha256Hex(archiveFile)
            }

            val dateRange = if (minHotTs != null && maxHotTs != null) {
                ExportDateRangeDto(
                    fromMs = minHotTs,
                    toMs = maxHotTs
                )
            } else {
                null
            }

            val manifest = BackupManifestDto(
                schemaVersion = SCHEMA_VERSION,
                app = APP_NAME,
                versionName = BuildConfig.VERSION_NAME,
                model = Build.MODEL ?: "unknown",
                exportedAtMs = nowMs,
                tzOffsetMin = TelemetryRepository.currentTzOffsetMin(nowMs),
                dateRange = dateRange,
                mediaTrackingEnabledSinceMs = mediaEnabledSinceMs.takeIf { mediaEnabled && it > 0L },
                vespianSleepCompatible = if (vespianBytes != null) true else null,
                kindMap = EventKind.kindMap(),
                fileSha256 = fileSha256
            )
            val manifestBytes = encodeManifestJson(manifest).toByteArray(Charsets.UTF_8)

            val countingOut = CountingOutputStream(outputStream)
            val zos = ZipOutputStream(BufferedOutputStream(countingOut))
            writeZipBytesEntry(zos, ENTRY_MANIFEST, manifestBytes)
            writeZipBytesEntry(zos, ENTRY_PACKAGES, packagesBytes)
            writeZipBytesEntry(zos, ENTRY_DAILY_SUMMARY, dailyBytes)
            writeZipBytesEntry(zos, ENTRY_HOURLY_SUMMARY, hourlyBytes)
            writeZipBytesEntry(zos, ENTRY_MOOD_TAGS, moodBytes)
            writeZipBytesEntry(zos, ENTRY_MEDIA_TRACKS, mediaTracksBytes)
            if (netTrafficBytes != null) {
                writeZipBytesEntry(zos, ENTRY_NETWORK_TRAFFIC, netTrafficBytes)
            }
            if (vespianBytes != null) {
                writeZipBytesEntry(zos, ENTRY_VESPIAN_SLEEP, vespianBytes)
            }
            writeStoredZipFileEntry(zos, ENTRY_HOT_EVENTS, hotEventsTmp)
            if (exportedTripsCount > 0 && tripsGeoTmp.length() > 0L) {
                writeStoredZipFileEntry(zos, ENTRY_TRIPS_GEO, tripsGeoTmp)
            }

            for (archiveFile in archiveFiles) {
                writeStoredZipFileEntry(zos, "$ENTRY_ARCHIVE_PREFIX${archiveFile.name}", archiveFile)
            }

            zos.finish()
            zos.flush()
            countingOut.flush()

            val archivedEventCount = archiveFiles.sumOf { file ->
                archiveIndexByName[file.name]?.eventCount ?: countGzipLines(file)
            }

            ExportResult(
                totalEvents = hotEventCount + archivedEventCount,
                dailySummaries = dailySummaries.size,
                archiveFiles = archiveFiles.size,
                bytesWritten = countingOut.bytesWritten
            )
        } finally {
            if (hotEventsTmp.exists()) {
                hotEventsTmp.delete()
            }
            if (tripsGeoTmp.exists()) {
                tripsGeoTmp.delete()
            }
        }
    }

    suspend fun importZip(inputStream: InputStream): ImportResult = withContext(Dispatchers.IO) {
        val stagingDir = Files.createTempDirectory(context.cacheDir.toPath(), "kagami_import_").toFile()
        try {
            var manifest: BackupManifestDto? = null
            var packages: List<ExportPackageDto> = emptyList()
            var dailyDtos: List<ExportDailySummaryDto> = emptyList()
            var hourlyDtos: List<ExportHourlySummaryDto> = emptyList()
            var moodDtos: List<ExportMoodTagDto> = emptyList()
            var hotEventsFile: File? = null
            var tripsGeoFile: File? = null
            var netTrafficJsonl: String? = null
            val stagedArchives = ArrayList<StagedArchive>()
            val actualChecksums = HashMap<String, String>()

            var entryCount = 0
            var totalBytesRead = 0L

            val zis = ZipInputStream(BufferedInputStream(inputStream))
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                if (entryCount > MAX_ENTRY_COUNT) {
                    throw IllegalArgumentException("Backup archive exceeds maximum entry limit ($MAX_ENTRY_COUNT)")
                }

                val name = entry.name
                validateZipEntryName(name)
                if (entry.isDirectory) {
                    zis.closeEntry()
                    continue
                }

                when {
                    name == ENTRY_MANIFEST -> {
                        val (bytes, sha) = readEntryBytesBounded(zis, MAX_TEXT_ENTRY_BYTES, totalBytesRead)
                        totalBytesRead += bytes.size
                        actualChecksums[name] = sha
                        val parsed = json.decodeFromString(
                            BackupManifestDto.serializer(),
                            bytes.toString(Charsets.UTF_8)
                        )
                        if (parsed.schemaVersion > SCHEMA_VERSION) {
                            throw IllegalArgumentException(
                                "Unsupported backup schemaVersion=${parsed.schemaVersion}"
                            )
                        }
                        manifest = parsed
                    }

                    name == ENTRY_PACKAGES -> {
                        val (bytes, sha) = readEntryBytesBounded(zis, MAX_TEXT_ENTRY_BYTES, totalBytesRead)
                        totalBytesRead += bytes.size
                        actualChecksums[name] = sha
                        val text = bytes.toString(Charsets.UTF_8).trim()
                        if (text.isNotEmpty()) {
                            packages = json.decodeFromString(
                                ListSerializer(ExportPackageDto.serializer()),
                                text
                            )
                        }
                    }

                    name == ENTRY_DAILY_SUMMARY -> {
                        val (bytes, sha) = readEntryBytesBounded(zis, MAX_TEXT_ENTRY_BYTES, totalBytesRead)
                        totalBytesRead += bytes.size
                        actualChecksums[name] = sha
                        dailyDtos = parseJsonlBytes(bytes) { line ->
                            json.decodeFromString(ExportDailySummaryDto.serializer(), line)
                        }
                    }

                    name == ENTRY_HOURLY_SUMMARY -> {
                        val (bytes, sha) = readEntryBytesBounded(zis, MAX_TEXT_ENTRY_BYTES, totalBytesRead)
                        totalBytesRead += bytes.size
                        actualChecksums[name] = sha
                        hourlyDtos = parseJsonlBytes(bytes) { line ->
                            json.decodeFromString(ExportHourlySummaryDto.serializer(), line)
                        }
                    }

                    name == ENTRY_MOOD_TAGS -> {
                        val (bytes, sha) = readEntryBytesBounded(zis, MAX_TEXT_ENTRY_BYTES, totalBytesRead)
                        totalBytesRead += bytes.size
                        actualChecksums[name] = sha
                        moodDtos = parseJsonlBytes(bytes) { line ->
                            json.decodeFromString(ExportMoodTagDto.serializer(), line)
                        }
                    }

                    name == ENTRY_MEDIA_TRACKS -> {
                        // Derived aggregate file: verify its SHA-256 checksum; raw events come from hot_events.
                        val (bytes, sha) = readEntryBytesBounded(zis, MAX_TEXT_ENTRY_BYTES, totalBytesRead)
                        totalBytesRead += bytes.size
                        actualChecksums[name] = sha
                    }

                    name == ENTRY_NETWORK_TRAFFIC -> {
                        val (bytes, sha) = readEntryBytesBounded(zis, MAX_TEXT_ENTRY_BYTES, totalBytesRead)
                        totalBytesRead += bytes.size
                        actualChecksums[name] = sha
                        netTrafficJsonl = bytes.toString(Charsets.UTF_8)
                    }

                    name == ENTRY_HOT_EVENTS -> {
                        val target = File(stagingDir, "hot_events.jsonl.gz")
                        val (written, sha) = copyEntryToFileBounded(zis, target, MAX_GZIP_ENTRY_BYTES, totalBytesRead)
                        totalBytesRead += written
                        actualChecksums[name] = sha
                        hotEventsFile = target
                    }

                    name == ENTRY_TRIPS_GEO -> {
                        val target = File(stagingDir, "trips_geo.jsonl.gz")
                        val (written, sha) = copyEntryToFileBounded(zis, target, MAX_GZIP_ENTRY_BYTES, totalBytesRead)
                        totalBytesRead += written
                        actualChecksums[name] = sha
                        tripsGeoFile = target
                    }

                    ARCHIVE_ENTRY_REGEX.matches(name) -> {
                        val fileName = name.removePrefix(ENTRY_ARCHIVE_PREFIX)
                        val target = File(stagingDir, fileName)
                        if (target.canonicalFile.parentFile != stagingDir.canonicalFile) {
                            throw SecurityException("Unsafe archive path: $name")
                        }
                        val (written, sha) = copyEntryToFileBounded(zis, target, MAX_GZIP_ENTRY_BYTES, totalBytesRead)
                        totalBytesRead += written
                        actualChecksums[name] = sha
                        stagedArchives += StagedArchive(fileName = fileName, tempFile = target, sha256 = sha)
                    }

                    else -> {
                        val drained = drainEntryBounded(zis, MAX_TEXT_ENTRY_BYTES, totalBytesRead)
                        totalBytesRead += drained
                    }
                }

                zis.closeEntry()
            }

            manifest?.fileSha256?.let { expectedMap ->
                verifyManifestChecksums(expectedMap, actualChecksums)
            }

            val pkgIdToName = HashMap<Long, String>(packages.size)
            val oldToNewPkgId = HashMap<Long, Long>(packages.size)
            if (packages.isNotEmpty()) {
                database.withTransaction {
                    for (pkg in packages) {
                        pkgIdToName[pkg.id] = pkg.pkgName
                        var local = packageDao.findByName(pkg.pkgName)
                        if (local == null) {
                            packageDao.insertIgnore(
                                PackageEntity(
                                    pkgName = pkg.pkgName,
                                    label = pkg.label,
                                    category = pkg.category
                                )
                            )
                            local = packageDao.findByName(pkg.pkgName)
                        }
                        if (local != null) {
                            oldToNewPkgId[pkg.id] = local.id
                        }
                    }
                }
            }

            var importedEvents = 0
            val stagedHotFile = hotEventsFile
            if (stagedHotFile != null && stagedHotFile.length() > 0L) {
                val rawEvents = ArrayList<RawTelemetryEvent>()
                BufferedReader(
                    InputStreamReader(
                        GZIPInputStream(BufferedInputStream(FileInputStream(stagedHotFile))),
                        Charsets.UTF_8
                    )
                ).use { reader ->
                    reader.lineSequence().forEach { rawLine ->
                        val trimmed = rawLine.trim()
                        if (trimmed.isNotEmpty()) {
                            val line = json.decodeFromString(CompactEventLine.serializer(), trimmed)
                            rawEvents += RawTelemetryEvent(
                                tsMs = line.t,
                                tzOffsetMin = line.z,
                                kind = line.k,
                                packageName = line.p?.let { pkgIdToName[it] },
                                valInt = line.v,
                                metaJson = line.m
                            )
                        }
                    }
                }

                if (rawEvents.isNotEmpty()) {
                    val minTs = rawEvents.minOf { it.tsMs }
                    importedEvents = repository.ingestEventsIdempotent(
                        rawEvents = rawEvents,
                        dedupFromTsMs = minTs
                    )
                }
            }

            if (dailyDtos.isNotEmpty()) {
                summaryDao.upsertDailyAll(
                    dailyDtos.map { d ->
                        DailySummaryEntity(
                            dayKey = d.dayKey,
                            tzOffsetMin = d.tzOffsetMin,
                            screenTimeMs = d.screenTimeMs,
                            unlockCount = d.unlockCount,
                            screenOnCount = d.screenOnCount,
                            appSwitchCount = d.appSwitchCount,
                            steps = d.steps,
                            sleepStartMs = d.sleepStartMs,
                            sleepEndMs = d.sleepEndMs,
                            topAppsJson = remapTopAppsJson(d.topAppsJson, oldToNewPkgId),
                            avgBatteryPct = d.avgBatteryPct,
                            notificationCount = d.notificationCount,
                            updatedTsMs = d.updatedTsMs
                        )
                    }
                )
            }

            if (hourlyDtos.isNotEmpty()) {
                summaryDao.upsertHourlyAll(
                    hourlyDtos.map { h ->
                        HourlySummaryEntity(
                            hourStartMs = h.hourStartMs,
                            tzOffsetMin = h.tzOffsetMin,
                            screenTimeMs = h.screenTimeMs,
                            unlockCount = h.unlockCount,
                            screenOnCount = h.screenOnCount,
                            appSwitchCount = h.appSwitchCount,
                            steps = h.steps,
                            topAppsJson = remapTopAppsJson(h.topAppsJson, oldToNewPkgId),
                            avgBatteryPct = h.avgBatteryPct,
                            notificationCount = h.notificationCount,
                            updatedTsMs = h.updatedTsMs
                        )
                    }
                )
            }

            var importedMoodTags = 0
            if (moodDtos.isNotEmpty()) {
                val existingMoodKeys = moodTagDao.getAllOrdered()
                    .mapTo(HashSet()) { it.tsMs to it.tagsCsv }
                val toInsert = ArrayList<MoodTagEntity>(moodDtos.size)
                for (dto in moodDtos) {
                    if (existingMoodKeys.add(dto.tsMs to dto.tagsCsv)) {
                        toInsert += MoodTagEntity(
                            tsMs = dto.tsMs,
                            tzOffsetMin = dto.tzOffsetMin,
                            energy = dto.energy,
                            anxiety = dto.anxiety,
                            focus = dto.focus,
                            tagsCsv = dto.tagsCsv,
                            note = dto.note
                        )
                    }
                }
                if (toInsert.isNotEmpty()) {
                    moodTagDao.insertAll(toInsert)
                    importedMoodTags = toInsert.size
                }
            }

            var importedArchives = 0
            if (stagedArchives.isNotEmpty()) {
                val archiveDir = archiver.archiveDir()
                val canonicalArchiveDir = archiveDir.canonicalFile
                val nowMs = System.currentTimeMillis()
                for (staged in stagedArchives) {
                    val monthKey = staged.fileName
                        .removePrefix("events_")
                        .removeSuffix(".jsonl.gz")
                    val destFile = File(archiveDir, staged.fileName)
                    if (destFile.canonicalFile.parentFile != canonicalArchiveDir) {
                        throw SecurityException("Unsafe archive destination: ${staged.fileName}")
                    }

                    val existingIndex = archiveIndexDao.find(monthKey)
                    val needsPkgRemap = oldToNewPkgId.any { (oldId, newId) -> oldId != newId }
                    if (!destFile.exists()) {
                        val (lineCount, finalSha) = if (needsPkgRemap) {
                            val remappedTmp = File(stagingDir, "${staged.fileName}.remap")
                            val count = remapGzipArchivePkgIds(staged.tempFile, remappedTmp, oldToNewPkgId)
                            moveAtomically(remappedTmp, destFile)
                            count to sha256Hex(destFile)
                        } else {
                            val count = countGzipLines(staged.tempFile)
                            moveAtomically(staged.tempFile, destFile)
                            count to staged.sha256
                        }
                        if (existingIndex == null) {
                            archiveIndexDao.upsert(
                                ArchiveIndexEntity(
                                    monthKey = monthKey,
                                    fileName = staged.fileName,
                                    eventCount = lineCount,
                                    sizeBytes = destFile.length(),
                                    sha256 = finalSha,
                                    createdTsMs = nowMs
                                )
                            )
                        }
                        importedArchives++
                    } else if (existingIndex == null) {
                        val lineCount = countGzipLines(destFile)
                        val sha = sha256Hex(destFile)
                        archiveIndexDao.upsert(
                            ArchiveIndexEntity(
                                monthKey = monthKey,
                                fileName = staged.fileName,
                                eventCount = lineCount,
                                sizeBytes = destFile.length(),
                                sha256 = sha,
                                createdTsMs = nowMs
                            )
                        )
                    }
                }
            }

            if (importedEvents > 0) {
                runCatching { SummaryAggregator(database).rebuildAllDaysFromEvents() }
            }
            val stagedTripsGeo = tripsGeoFile
            if (stagedTripsGeo != null && stagedTripsGeo.length() > 0L) {
                runCatching { geoTripTrackStore?.importTripsGzip(stagedTripsGeo) }
            }
            val stagedNetTraffic = netTrafficJsonl
            if (!stagedNetTraffic.isNullOrBlank()) {
                runCatching { networkTrafficStore?.mergeFromJsonl(stagedNetTraffic) }
            }

            ImportResult(
                importedEvents = importedEvents,
                importedDailySummaries = dailyDtos.size,
                importedMoodTags = importedMoodTags,
                importedArchives = importedArchives
            )
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    private inline fun <T> buildJsonlBytes(items: List<T>, encode: (T) -> String): ByteArray {
        val baos = ByteArrayOutputStream()
        BufferedWriter(OutputStreamWriter(baos, Charsets.UTF_8)).use { writer ->
            for (item in items) {
                writer.write(encode(item))
                writer.newLine()
            }
        }
        return baos.toByteArray()
    }

    private inline fun <T> parseJsonlBytes(bytes: ByteArray, decode: (String) -> T): List<T> {
        if (bytes.isEmpty()) return emptyList()
        val result = ArrayList<T>()
        BufferedReader(InputStreamReader(bytes.inputStream(), Charsets.UTF_8)).use { reader ->
            reader.lineSequence().forEach { rawLine ->
                val trimmed = rawLine.trim()
                if (trimmed.isNotEmpty()) {
                    result += decode(trimmed)
                }
            }
        }
        return result
    }

    private fun writeZipBytesEntry(zos: ZipOutputStream, name: String, data: ByteArray) {
        val entry = ZipEntry(name).apply { size = data.size.toLong() }
        zos.putNextEntry(entry)
        zos.write(data)
        zos.closeEntry()
    }

    /**
     * Writes pre-compressed files (`.jsonl.gz`) using [ZipEntry.STORED] with precomputed size & CRC32
     * to avoid wasteful double compression inside the ZIP container.
     */
    private fun writeStoredZipFileEntry(zos: ZipOutputStream, name: String, file: File) {
        val length = file.length()
        val crcValue = computeCrc32(file)
        val entry = ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = length
            compressedSize = length
            crc = crcValue
        }
        zos.putNextEntry(entry)
        BufferedInputStream(FileInputStream(file)).use { input ->
            input.copyTo(zos, BUFFER_SIZE)
        }
        zos.closeEntry()
    }

    private fun computeCrc32(file: File): Long {
        val crc = CRC32()
        val buffer = ByteArray(BUFFER_SIZE)
        BufferedInputStream(FileInputStream(file)).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                crc.update(buffer, 0, read)
            }
        }
        return crc.value
    }

    private fun validateZipEntryName(name: String) {
        if (name.isBlank() ||
            name.startsWith("/") ||
            name.startsWith("\\") ||
            name.contains("..") ||
            name.contains('\u0000') ||
            name.contains(':')
        ) {
            throw SecurityException("Unsafe ZIP entry name: $name")
        }
    }

    private fun readEntryBytesBounded(
        input: InputStream,
        maxEntryBytes: Long,
        totalBytesSoFar: Long
    ): Pair<ByteArray, String> {
        val baos = ByteArrayOutputStream()
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        var entryRead = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            entryRead += read
            if (entryRead > maxEntryBytes || totalBytesSoFar + entryRead > MAX_TOTAL_DECOMPRESSED_BYTES) {
                throw IllegalArgumentException("ZIP entry exceeds size limit")
            }
            digest.update(buffer, 0, read)
            baos.write(buffer, 0, read)
        }
        return baos.toByteArray() to digest.digest().toHex()
    }

    private fun copyEntryToFileBounded(
        input: InputStream,
        target: File,
        maxEntryBytes: Long,
        totalBytesSoFar: Long
    ): Pair<Long, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        var entryRead = 0L
        BufferedOutputStream(FileOutputStream(target)).use { out ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                entryRead += read
                if (entryRead > maxEntryBytes || totalBytesSoFar + entryRead > MAX_TOTAL_DECOMPRESSED_BYTES) {
                    throw IllegalArgumentException("ZIP entry exceeds size limit")
                }
                digest.update(buffer, 0, read)
                out.write(buffer, 0, read)
            }
        }
        return entryRead to digest.digest().toHex()
    }

    private fun drainEntryBounded(
        input: InputStream,
        maxEntryBytes: Long,
        totalBytesSoFar: Long
    ): Long {
        val buffer = ByteArray(BUFFER_SIZE)
        var entryRead = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            entryRead += read
            if (entryRead > maxEntryBytes || totalBytesSoFar + entryRead > MAX_TOTAL_DECOMPRESSED_BYTES) {
                throw IllegalArgumentException("ZIP entry exceeds size limit")
            }
        }
        return entryRead
    }

    private fun remapGzipArchivePkgIds(
        source: File,
        dest: File,
        oldToNewPkgId: Map<Long, Long>
    ): Int {
        var count = 0
        BufferedReader(
            InputStreamReader(GZIPInputStream(BufferedInputStream(FileInputStream(source))), Charsets.UTF_8)
        ).use { reader ->
            BufferedWriter(
                OutputStreamWriter(GZIPOutputStream(BufferedOutputStream(FileOutputStream(dest))), Charsets.UTF_8)
            ).use { writer ->
                while (true) {
                    val raw = reader.readLine() ?: break
                    val trimmed = raw.trim()
                    if (trimmed.isEmpty()) continue
                    val parsed = json.decodeFromString(CompactEventLine.serializer(), trimmed)
                    val remapped = if (parsed.p != null) {
                        parsed.copy(p = oldToNewPkgId[parsed.p] ?: parsed.p)
                    } else parsed
                    writer.write(json.encodeToString(CompactEventLine.serializer(), remapped))
                    writer.newLine()
                    count++
                }
            }
        }
        return count
    }

    private fun countGzipLines(file: File): Int {
        var count = 0
        BufferedReader(
            InputStreamReader(
                GZIPInputStream(BufferedInputStream(FileInputStream(file))),
                Charsets.UTF_8
            )
        ).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isNotEmpty()) count++
            }
        }
        return count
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

    private fun sha256Hex(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-256").digest(bytes).toHex()
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        BufferedInputStream(FileInputStream(file)).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private data class StagedArchive(
        val fileName: String,
        val tempFile: File,
        val sha256: String
    )

    private class CountingOutputStream(
        out: OutputStream
    ) : FilterOutputStream(out) {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            bytesWritten += len
        }
    }

    companion object {
        private const val SCHEMA_VERSION = 1
        private const val APP_NAME = "kagami"
        private const val BUFFER_SIZE = 16 * 1024
        private const val EXPORT_PAGE_SIZE = 2_000

        @OptIn(ExperimentalSerializationApi::class)
        private val manifestJson = Json {
            encodeDefaults = true
            explicitNulls = false
            ignoreUnknownKeys = true
        }

        private val TOP_APPS_PAIR_REGEX = Regex(""""(\d+)"\s*:\s*(\d+)""")

        internal fun encodeManifestJson(manifest: BackupManifestDto): String {
            return manifestJson.encodeToString(BackupManifestDto.serializer(), manifest)
        }

        internal fun verifyManifestChecksums(
            expectedSha256: Map<String, String>,
            actualSha256: Map<String, String>
        ) {
            for ((entryName, expectedSha) in expectedSha256) {
                val actualSha = actualSha256[entryName]
                    ?: throw IllegalStateException("Missing required archive entry: $entryName")
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    throw IllegalStateException("Checksum mismatch for $entryName")
                }
            }
        }

        internal fun remapTopAppsJson(
            rawJson: String,
            oldToNewPkgId: Map<Long, Long>
        ): String {
            if (oldToNewPkgId.isEmpty() || rawJson.isBlank() || rawJson == "{}") return rawJson
            val matches = TOP_APPS_PAIR_REGEX.findAll(rawJson).toList()
            if (matches.isEmpty()) return rawJson
            val merged = LinkedHashMap<Long, Long>()
            for (m in matches) {
                val oldId = m.groupValues[1].toLongOrNull() ?: continue
                val sec = m.groupValues[2].toLongOrNull() ?: continue
                val newId = oldToNewPkgId[oldId] ?: oldId
                merged[newId] = (merged[newId] ?: 0L) + sec
            }
            return merged.entries
                .sortedByDescending { it.value }
                .joinToString(separator = ",", prefix = "{", postfix = "}") { (id, sec) -> "\"$id\":$sec" }
        }

        private const val ENTRY_MANIFEST = "manifest.json"
        private const val ENTRY_PACKAGES = "packages.json"
        private const val ENTRY_DAILY_SUMMARY = "daily_summary.jsonl"
        private const val ENTRY_HOURLY_SUMMARY = "hourly_summary.jsonl"
        private const val ENTRY_VESPIAN_SLEEP = "vespian_sleep.json"
        private const val ENTRY_MOOD_TAGS = "mood_tags.jsonl"
        private const val ENTRY_MEDIA_TRACKS = "media_tracks.jsonl"
        private const val ENTRY_NETWORK_TRAFFIC = "network_traffic.jsonl"
        private const val ENTRY_HOT_EVENTS = "hot_events.jsonl.gz"
        private const val ENTRY_TRIPS_GEO = "trips_geo.jsonl.gz"
        private const val ENTRY_ARCHIVE_PREFIX = "archive/"

        private val ARCHIVE_ENTRY_REGEX = Regex("""^archive/events_\d{4}-\d{2}\.jsonl\.gz$""")

        private const val MAX_ENTRY_COUNT = 1024
        private const val MAX_TEXT_ENTRY_BYTES = 64L * 1024L * 1024L
        private const val MAX_GZIP_ENTRY_BYTES = 256L * 1024L * 1024L
        private const val MAX_TOTAL_DECOMPRESSED_BYTES = 512L * 1024L * 1024L
    }
}
