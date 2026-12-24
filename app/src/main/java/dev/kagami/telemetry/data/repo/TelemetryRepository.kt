package dev.kagami.telemetry.data.repo

import android.content.Context
import dev.kagami.telemetry.diagnostics.CollectionHistory
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.collector.SiteTime
import dev.kagami.telemetry.collector.browserSites
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.room.withTransaction
import dev.kagami.telemetry.collector.AttentionMetrics
import dev.kagami.telemetry.collector.BaselineComparison
import dev.kagami.telemetry.collector.DeviceSnapshotCollector
import dev.kagami.telemetry.collector.DeviceSnapshotMeta
import dev.kagami.telemetry.collector.MediaContentClassifier
import dev.kagami.telemetry.collector.MediaNoiseFilter
import dev.kagami.telemetry.collector.MediaSessionAccumulator
import dev.kagami.telemetry.collector.SummaryAggregator
import dev.kagami.telemetry.collector.UsageEventsCollector
import dev.kagami.telemetry.collector.WeekOverviewSummary
import dev.kagami.telemetry.data.db.AppDurationRow
import dev.kagami.telemetry.data.db.ArchiveIndexEntity
import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventEntity
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.KagamiDatabase
import dev.kagami.telemetry.data.db.LastOpenSessionRow
import dev.kagami.telemetry.data.db.MediaSessionEventRow
import dev.kagami.telemetry.data.db.MoodTagEntity
import dev.kagami.telemetry.data.db.PackageEntity
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.data.export.MediaTrackExporter
import dev.kagami.telemetry.data.export.SmartMediaTrackSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import dev.kagami.telemetry.data.music.clipSessions
import dev.kagami.telemetry.geo.GeoDayAnalytics
import dev.kagami.telemetry.geo.ZoneVisitStats
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

data class HourAppSlice(
    val pkgName: String,
    val label: String,
    val durationMs: Long
)

data class HourTrackSlice(
    val pkgName: String,
    val artist: String?,
    val title: String,
    val playedMs: Long
)

data class HourRhythmBucket(
    val hour: Int,
    val activeMs: Long,
    val unlocks: Int,
    val screenOns: Int,
    val steps: Int,
    val topApps: List<HourAppSlice> = emptyList(),
    val topTrack: HourTrackSlice? = null,
    val mediaMs: Long = 0L,
    val inSleepWindow: Boolean = false
) {
    val activeMinutes: Int get() = (activeMs / 60_000L).toInt().coerceIn(0, 60)
}

data class MediaSessionSummaryItem(
    val tsMs: Long,
    val pkgName: String,
    val appLabel: String?,
    val artist: String?,
    val title: String?,
    val playedMs: Long,
    val audioOut: String
) {
    fun displayTitle(): String {
        val track = when {
            !artist.isNullOrBlank() && !title.isNullOrBlank() -> "$artist — $title"
            !title.isNullOrBlank() -> title
            !artist.isNullOrBlank() -> artist
            else -> appLabel ?: pkgName.substringAfterLast('.')
        }
        return track
    }
}

data class DaySummarySnapshot(
    val date: LocalDate,
    val attention: AttentionMetrics,
    val steps: Int,
    val topApps: List<AppDurationRow>,
    val hourlyRhythm: List<HourRhythmBucket>,
    val moodTags: List<MoodTagEntity>,
    val latestDeviceSnapshot: EventEntity?,
    val daySnapshots: List<Pair<Long, DeviceSnapshotMeta>> = emptyList(),
    val mediaSessions: List<MediaSessionSummaryItem> = emptyList(),
    val smartMediaTracks: List<SmartMediaTrackSummary> = emptyList(),
    val totalMediaPlayedMs: Long = 0L,
    val sites: List<SiteTime> = emptyList(),
    val smartVideoItems: List<SmartMediaTrackSummary> = emptyList(),
    val totalVideoPlayedMs: Long = 0L,
    val dayRows: List<DayTimelineEventRow> = emptyList(),
    val dayStartMs: Long = 0L,
    val dayEndMs: Long = 0L
)

data class WeekOverviewSnapshot(
    val endDate: LocalDate,
    val summary: WeekOverviewSummary,
    val topApps: List<AppDurationRow>,
    val mediaSessions: List<MediaSessionSummaryItem> = emptyList(),
    val smartMediaTracks: List<SmartMediaTrackSummary> = emptyList(),
    val totalMediaPlayedMs: Long = 0L,
    val weekRows: List<DayTimelineEventRow> = emptyList(),
    val weekStartMs: Long = 0L,
    val weekEndMs: Long = 0L
)

data class DatabaseStats(
    val firstEventTsMs: Long?,
    val lastEventTsMs: Long?,
    val totalEvents: Long,
    val totalPackages: Int,
    val totalDays: Int,
    val coldArchiveCount: Int,
    val coldArchiveBytes: Long,
    val footprint: StorageFootprint
) {
    val totalStorageBytes: Long get() = footprint.totalBytes + coldArchiveBytes
}

data class RawTelemetryEvent(
    val tsMs: Long,
    val tzOffsetMin: Int,
    val kind: Int,
    val packageName: String? = null,
    val valInt: Long? = null,
    val metaJson: String? = null
)

data class StorageFootprint(
    val mainBytes: Long,
    val walBytes: Long,
    val shmBytes: Long
) {
    val totalBytes: Long get() = mainBytes + walBytes + shmBytes
    val totalMegabytes: Double get() = totalBytes.toDouble() / (1024.0 * 1024.0)
}

class TelemetryRepository(
    private val context: Context,
    private val database: KagamiDatabase
) {
    private val packageDao = database.packageDao()
    private val eventDao = database.eventDao()
    private val syncStateDao = database.syncStateDao()
    private val summaryDao = database.summaryDao()
    private val moodTagDao = database.moodTagDao()
    private val archiveIndexDao = database.archiveIndexDao()

    suspend fun getSyncState(source: String): SyncStateEntity? = syncStateDao.get(source)

    internal val interruptions by lazy { CollectionHistory(context) }

    suspend fun updateSyncState(state: SyncStateEntity) {
        val previous = if (state.source == SyncSource.USAGE_EVENTS) getSyncState(state.source)?.lastRunTsMs else null
        syncStateDao.upsert(state)
        if (state.source in setOf(SyncSource.USAGE_EVENTS, SyncSource.STEP_COUNTER,
                SyncSource.NETWORK_TRAFFIC, SyncSource.DEVICE_SNAPSHOT)) {
            interruptions.check(state.source, state.lastRunStatus, state.lastRunTsMs, previous ?: 0L)
        }
    }

    fun observeSyncStates(): Flow<List<SyncStateEntity>> = syncStateDao.observeAll()

    fun observeAllPackages(): Flow<List<PackageEntity>> = packageDao.observeAll()

    fun observeAvailableDayKeys(): Flow<List<String>> = summaryDao.observeAvailableDayKeys()

    fun observeArchives(): Flow<List<ArchiveIndexEntity>> = archiveIndexDao.observeAll()

    suspend fun getLastSessionBoundaryBefore(beforeTsMs: Long): LastOpenSessionRow? =
        eventDao.getLastSessionBoundaryBefore(beforeTsMs)

    suspend fun getRecentSessionBoundariesBefore(beforeTsMs: Long, limit: Int = 60): List<LastOpenSessionRow> =
        eventDao.getRecentSessionBoundariesBefore(beforeTsMs, limit)

    suspend fun getLatestEventByKind(kind: Int): EventEntity? =
        eventDao.getLatestByKind(kind)

    suspend fun getEarliestEventTimestampByKind(kind: Int): Long? =
        eventDao.getEarliestTimestampByKind(kind)

    suspend fun countScreenOnsSinceMidnight(
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Int {
        val dayStart = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
            .atStartOfDay(zoneId).toInstant().toEpochMilli()
        return eventDao.countKindInRange(EventKind.SCREEN_INTERACTIVE, dayStart, nowMs + 1L)
    }

    fun observeDaySummary(
        date: LocalDate,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Flow<DaySummarySnapshot> {
        val dayStartMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val dayEndMs = date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        val lookbackStartMs = dayStartMs - 4L * 60L * 60L * 1000L

        val baseFlow = combine(
            eventDao.observeTimelineEventsInRange(lookbackStartMs, dayEndMs + SummaryAggregator.CROSS_MIDNIGHT_TAIL_MS),
            moodTagDao.observeInRange(dayStartMs, dayEndMs),
            eventDao.observeLatestByKind(EventKind.DEVICE_SNAPSHOT)
        ) { lookbackRows, moods, latestSnap ->
            DayBaseBundle(lookbackRows, moods, latestSnap)
        }

        return combine(
            baseFlow,
            eventDao.observeEventsByKindInRange(EventKind.DEVICE_SNAPSHOT, dayStartMs, dayEndMs),
            eventDao.observeMediaSessionsInRange(EventKind.MEDIA_SESSION, dayStartMs, dayEndMs + 86_400_000L)
                .map { clipSessions(it, dayStartMs, dayEndMs) },
            packageDao.observeAll()
        ) { base, snapshotEvents, rawMedia, allPackages ->
            val sleepLookback = base.lookbackRows.filter { it.tsMs < dayEndMs }
            val dayRows = SummaryAggregator.selectDayRowsWithCrossMidnightTail(base.lookbackRows, dayStartMs, dayEndMs)
            val attention = SummaryAggregator.computeAttentionMetrics(
                dayRows = dayRows,
                lookbackRows = sleepLookback,
                dayStartMs = dayStartMs,
                dayEndMs = dayEndMs
            )
            val steps = dayRows
                .asSequence()
                .filter { it.kind == EventKind.STEP_DELTA && it.tsMs in dayStartMs until dayEndMs }
                .sumOf { (it.valInt ?: 0L).coerceAtLeast(0L).toInt() }
            val pkgById = allPackages.associateBy { it.id }
            val clippedMsByPkg = HashMap<Long, Long>()
            for (span in SummaryAggregator.resolveAppSessionSpans(dayRows, dayStartMs, dayEndMs)) {
                val pkgId = span.pkgId ?: continue
                if (span.durationMs > 0L) {
                    clippedMsByPkg[pkgId] = (clippedMsByPkg[pkgId] ?: 0L) + span.durationMs
                }
            }
            val filteredApps = clippedMsByPkg.entries
                .mapNotNull { (pkgId, totalMs) ->
                    val pkg = pkgById[pkgId] ?: return@mapNotNull null
                    AppDurationRow(
                        pkgId = pkgId,
                        pkgName = pkg.pkgName,
                        label = pkg.label ?: fallbackLabel(pkg.pkgName),
                        totalMs = totalMs
                    )
                }
                .sortedByDescending { it.totalMs }
            val parsedSnapshots = snapshotEvents.mapNotNull { ev ->
                DeviceSnapshotCollector.parseMeta(ev.metaJson)?.let { meta -> ev.tsMs to meta }
            }
            val cleanMedia = rawMedia.filter { mRow ->
                val meta = MediaSessionAccumulator.parseMeta(mRow.metaJson)
                !MediaNoiseFilter.isNonMusicVoiceOrCall(mRow.pkgName, meta?.artist, meta?.title, meta?.album)
            }
            val (videoMedia, musicMedia) = cleanMedia.partition { mRow ->
                val meta = MediaSessionAccumulator.parseMeta(mRow.metaJson)
                MediaContentClassifier.isVideo(
                    pkgName = mRow.pkgName,
                    artist = meta?.artist,
                    title = meta?.title,
                    album = meta?.album,
                    trackDurMs = meta?.trackDurMs,
                    appLabel = mRow.label
                )
            }
            val parsedMusic = musicMedia.mapNotNull { toMediaSummaryItem(it) }
            val smartTracks = MediaTrackExporter.aggregatePlayedTracksForUi(musicMedia)
            val totalMusicMs = parsedMusic.sumOf { it.playedMs }
            val parsedVideos = videoMedia.mapNotNull { toMediaSummaryItem(it) }
            val smartVideos = MediaTrackExporter.aggregatePlayedTracksForUi(videoMedia)
            val totalVideoMs = parsedVideos.sumOf { it.playedMs }
            val labelByPkg = allPackages.associate { it.pkgName to (it.label ?: fallbackLabel(it.pkgName)) }
            val sleepRange = attention.sleepEstimate?.let { it.startMs to it.endMs }
            val rhythm = buildHourlyRhythm(
                rows = dayRows,
                dayStartMs = dayStartMs,
                packageLabels = labelByPkg,
                mediaSessions = musicMedia,
                sleepWindow = sleepRange
            )

            DaySummarySnapshot(
                date = date,
                attention = attention,
                steps = steps,
                topApps = filteredApps,
                hourlyRhythm = rhythm,
                moodTags = base.moods,
                latestDeviceSnapshot = base.latestSnap,
                daySnapshots = parsedSnapshots,
                mediaSessions = parsedMusic.take(8),
                smartMediaTracks = smartTracks.take(8),
                totalMediaPlayedMs = totalMusicMs,
                sites = browserSites(videoMedia, musicMedia),
                smartVideoItems = smartVideos.take(8),
                totalVideoPlayedMs = totalVideoMs,
                dayRows = dayRows,
                dayStartMs = dayStartMs,
                dayEndMs = dayEndMs
            )
        }
    }

    fun observeBaselineComparison(targetDate: LocalDate): Flow<BaselineComparison?> {
        val fromKey = targetDate.minusDays(7).toString()
        val toKey = targetDate.minusDays(1).toString()
        return combine(
            summaryDao.observeDailyRange(fromKey, toKey),
            eventDao.observeTotalCount()
        ) { dailies, _ ->
            SummaryAggregator.computeBaselineComparison(targetDate, dailies)
        }
    }

    fun observeWeekOverview(
        endDate: LocalDate,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Flow<WeekOverviewSnapshot> {
        val startDate = endDate.minusDays(6)
        val fromKey = startDate.toString()
        val toKey = endDate.toString()
        val weekStartMs = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val weekEndMs = endDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()

        return combine(
            summaryDao.observeDailyRange(fromKey, toKey),
            summaryDao.observeHourlyRange(weekStartMs, weekEndMs),
            eventDao.observeAppDurationsInRange(EventKind.ACTIVITY_PAUSED, weekStartMs, weekEndMs),
            eventDao.observeMediaSessionsInRange(EventKind.MEDIA_SESSION, weekStartMs, weekEndMs + 86_400_000L)
                .map { clipSessions(it, weekStartMs, weekEndMs) },
            eventDao.observeTimelineEventsInRange(weekStartMs, weekEndMs)
        ) { dailies, hourlies, rawApps, rawMedia, weekRows ->
            val summary = SummaryAggregator.buildWeekOverview(endDate, dailies, hourlies, zoneId)
            val filteredApps = rawApps
                .filter { !UsageEventsCollector.isSystemNoisePackage(it.pkgName) }
                .take(8)
            val cleanMusicWeek = rawMedia.filter { mRow ->
                val meta = MediaSessionAccumulator.parseMeta(mRow.metaJson)
                !MediaNoiseFilter.isNonMusicVoiceOrCall(mRow.pkgName, meta?.artist, meta?.title, meta?.album) &&
                    !MediaContentClassifier.isVideo(
                        pkgName = mRow.pkgName,
                        artist = meta?.artist,
                        title = meta?.title,
                        album = meta?.album,
                        trackDurMs = meta?.trackDurMs,
                        appLabel = mRow.label
                    )
            }
            val parsedMedia = cleanMusicWeek.mapNotNull { toMediaSummaryItem(it) }
            val smartTracks = MediaTrackExporter.aggregatePlayedTracksForUi(cleanMusicWeek)
            val totalMediaMs = parsedMedia.sumOf { it.playedMs }
            WeekOverviewSnapshot(
                endDate = endDate,
                summary = summary,
                topApps = filteredApps,
                mediaSessions = parsedMedia.take(8),
                smartMediaTracks = smartTracks.take(8),
                totalMediaPlayedMs = totalMediaMs,
                weekRows = weekRows,
                weekStartMs = weekStartMs,
                weekEndMs = weekEndMs
            )
        }
    }

    private fun toMediaSummaryItem(row: MediaSessionEventRow): MediaSessionSummaryItem? {
        val played = (row.valInt ?: 0L).coerceAtLeast(0L)
        if (played <= 0L) return null
        val meta = MediaSessionAccumulator.parseMeta(row.metaJson)
        val pkg = row.pkgName ?: "unknown"
        return MediaSessionSummaryItem(
            tsMs = row.tsMs,
            pkgName = pkg,
            appLabel = row.label,
            artist = meta?.artist,
            title = meta?.title,
            playedMs = played,
            audioOut = meta?.audioOut ?: "speaker"
        )
    }

    suspend fun addMoodTag(
        energy: Int?,
        anxiety: Int?,
        focus: Int?,
        tags: List<String>,
        note: String?,
        nowMs: Long = System.currentTimeMillis()
    ) {
        moodTagDao.insert(
            MoodTagEntity(
                tsMs = nowMs,
                tzOffsetMin = currentTzOffsetMin(nowMs),
                energy = energy,
                anxiety = anxiety,
                focus = focus,
                tagsCsv = tags.joinToString(","),
                note = note?.trim()?.takeIf { it.isNotEmpty() }
            )
        )
    }

    suspend fun ingestEventsIdempotent(
        rawEvents: List<RawTelemetryEvent>,
        dedupFromTsMs: Long
    ): Int {
        if (rawEvents.isEmpty()) return 0

        return database.withTransaction {
            val packageCache = packageDao.getAll().associateByTo(HashMap()) { it.pkgName }
            val existingKeys = eventDao.getKeysFrom(dedupFromTsMs)
                .mapTo(HashSet()) { Triple(it.tsMs, it.kind, it.pkgId) }

            val toInsert = ArrayList<EventEntity>(rawEvents.size)
            for (raw in rawEvents) {
                val pkgId = raw.packageName?.let { name ->
                    resolveOrInsertPackageId(name, packageCache)
                }
                val dedupKey = Triple(raw.tsMs, raw.kind, pkgId)
                if (existingKeys.add(dedupKey)) {
                    toInsert += EventEntity(
                        tsMs = raw.tsMs,
                        tzOffsetMin = raw.tzOffsetMin,
                        kind = raw.kind,
                        pkgId = pkgId,
                        valInt = raw.valInt,
                        metaJson = raw.metaJson
                    )
                }
            }

            if (toInsert.isNotEmpty()) {
                eventDao.insertAll(toInsert)
            }
            toInsert.size
        }
    }

    suspend fun insertSingleEvent(
        kind: Int,
        tsMs: Long,
        valInt: Long? = null,
        metaJson: String? = null,
        packageName: String? = null
    ) {
        database.withTransaction {
            val pkgId = packageName?.let { name ->
                val existing = packageDao.findByName(name)
                existing?.id ?: insertPackage(name)
            }
            eventDao.insert(
                EventEntity(
                    tsMs = tsMs,
                    tzOffsetMin = currentTzOffsetMin(tsMs),
                    kind = kind,
                    pkgId = pkgId,
                    valInt = valInt,
                    metaJson = metaJson
                )
            )
        }
    }

    suspend fun collectDatabaseStats(): DatabaseStats {
        val bounds = eventDao.getEventBounds()
        val pkgCount = packageDao.getCount()
        val dailyCount = summaryDao.getDailyCount()
        val archives = archiveIndexDao.getAll()
        val coldBytes = archives.sumOf { it.sizeBytes }
        return DatabaseStats(
            firstEventTsMs = bounds.minTs,
            lastEventTsMs = bounds.maxTs,
            totalEvents = bounds.totalCount,
            totalPackages = pkgCount,
            totalDays = dailyCount,
            coldArchiveCount = archives.size,
            coldArchiveBytes = coldBytes,
            footprint = measureDatabaseFootprint()
        )
    }

    fun measureDatabaseFootprint(): StorageFootprint {
        val dbFile = context.getDatabasePath(KagamiDatabase.DB_NAME)
        val walFile = File("${dbFile.path}-wal")
        val shmFile = File("${dbFile.path}-shm")
        return StorageFootprint(
            mainBytes = if (dbFile.exists()) dbFile.length() else 0L,
            walBytes = if (walFile.exists()) walFile.length() else 0L,
            shmBytes = if (shmFile.exists()) shmFile.length() else 0L
        )
    }

    fun isVespianInstalled(): Boolean {
        return runCatching {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo("dev.vespian", PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo("dev.vespian", 0)
            }
            true
        }.getOrDefault(false)
    }

    private suspend fun resolveOrInsertPackageId(
        pkgName: String,
        cache: MutableMap<String, PackageEntity>
    ): Long {
        cache[pkgName]?.let { return it.id }
        val id = insertPackage(pkgName)
        val created = packageDao.findByName(pkgName) ?: PackageEntity(id = id, pkgName = pkgName)
        cache[pkgName] = created
        return created.id
    }

    private suspend fun insertPackage(pkgName: String): Long {
        val (label, category) = resolvePackageMeta(pkgName)
        val insertedId = packageDao.insertIgnore(
            PackageEntity(
                pkgName = pkgName,
                label = label,
                category = category
            )
        )
        return if (insertedId > 0L) {
            insertedId
        } else {
            packageDao.findByName(pkgName)?.id ?: insertedId
        }
    }

    suspend fun getTimelineEventsInRange(fromTsMs: Long, toTsMs: Long): List<DayTimelineEventRow> {
        return eventDao.getTimelineEventsInRange(fromTsMs, toTsMs)
    }

    suspend fun getZoneVisitStats(lookbackDays: Int = 90): Map<String, ZoneVisitStats> {
        val nowMs = System.currentTimeMillis()
        val fromMs = nowMs - lookbackDays.coerceAtLeast(1).toLong() * 24L * 3_600_000L
        val rows = eventDao.getTimelineEventsInRange(fromMs, nowMs + 1L)
        return GeoDayAnalytics.computeZoneVisitStats(rows, nowMs)
    }

    private fun resolvePackageMeta(pkgName: String): Pair<String, Int> {
        return runCatching {
            val pm = context.packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(pkgName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkgName, 0)
            }
            val label = pm.getApplicationLabel(appInfo)?.toString()?.takeIf { it.isNotBlank() }
                ?: fallbackLabel(pkgName)
            label to appInfo.category
        }.getOrElse {
            fallbackLabel(pkgName) to ApplicationInfo.CATEGORY_UNDEFINED
        }
    }

    companion object {
        fun currentTzOffsetMin(tsMs: Long = System.currentTimeMillis()): Int {
            return TimeZone.getDefault().getOffset(tsMs) / 60_000
        }

        fun countAppSwitches(resumedPkgIds: List<Long>): Int {
            if (resumedPkgIds.size < 2) return 0
            var switches = 0
            var prev = resumedPkgIds[0]
            for (i in 1 until resumedPkgIds.size) {
                val curr = resumedPkgIds[i]
                if (curr != prev) {
                    switches++
                    prev = curr
                }
            }
            return switches
        }

        fun fallbackLabel(pkgName: String): String {
            val tail = pkgName.substringAfterLast('.').ifBlank { pkgName }
            return tail.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }

        fun buildHourlyRhythm(
            rows: List<DayTimelineEventRow>,
            dayStartMs: Long,
            packageLabels: Map<String, String> = emptyMap(),
            mediaSessions: List<MediaSessionEventRow> = emptyList(),
            sleepWindow: Pair<Long, Long>? = null
        ): List<HourRhythmBucket> {
            val activeMs = LongArray(24)
            val unlocks = IntArray(24)
            val screenOns = IntArray(24)
            val steps = IntArray(24)
            val mediaMs = LongArray(24)
            val appsByHour = Array(24) { HashMap<String, Long>() }
            val tracksByHour = Array(24) { HashMap<String, HourTrackSlice>() }
            val hourMs = 60L * 60L * 1000L
            val dayEndMs = dayStartMs + 24L * hourMs

            for (span in SummaryAggregator.resolveAppSessionSpans(rows, dayStartMs, dayEndMs)) {
                val pkg = span.pkgName
                var cursor = span.startMs
                val clampedEnd = span.endMs
                while (cursor < clampedEnd) {
                    val h = ((cursor - dayStartMs) / hourMs).toInt().coerceIn(0, 23)
                    val bucketEnd = dayStartMs + (h + 1L) * hourMs
                    val sliceEnd = minOf(clampedEnd, bucketEnd)
                    val slice = (sliceEnd - cursor).coerceAtLeast(0L)
                    activeMs[h] = (activeMs[h] + slice).coerceAtMost(hourMs)
                    if (pkg != null && slice > 0L) {
                        appsByHour[h][pkg] = (appsByHour[h][pkg] ?: 0L) + slice
                    }
                    cursor = sliceEnd
                }
            }

            for (row in rows) {
                val endMs = row.tsMs.coerceIn(dayStartMs, dayEndMs - 1L)
                val endHour = ((endMs - dayStartMs) / hourMs).toInt().coerceIn(0, 23)
                when (row.kind) {
                    EventKind.KEYGUARD_HIDDEN -> unlocks[endHour]++
                    EventKind.SCREEN_INTERACTIVE -> screenOns[endHour]++
                    EventKind.STEP_DELTA -> {
                        val delta = (row.valInt ?: 0L).coerceAtLeast(0L).toInt()
                        steps[endHour] += delta
                    }
                }
            }

            for (mRow in mediaSessions) {
                val played = (mRow.valInt ?: 0L).coerceAtLeast(0L)
                if (played <= 0L) continue
                val meta = MediaSessionAccumulator.parseMeta(mRow.metaJson)
                val title = meta?.title?.trim()?.takeIf { it.isNotEmpty() }
                val artist = meta?.artist?.trim()?.takeIf { it.isNotEmpty() }
                val pkg = mRow.pkgName ?: "unknown"
                val intervals = meta?.intervals.orEmpty()
                    .takeIf { it.isNotEmpty() }
                    ?: listOf(dev.kagami.telemetry.collector.PlayedInterval(mRow.tsMs - played, mRow.tsMs))
                for (span in intervals) {
                    var cursor = span.from.coerceAtLeast(dayStartMs)
                    val clampedEnd = span.until.coerceAtMost(dayEndMs)
                    while (cursor < clampedEnd) {
                        val h = ((cursor - dayStartMs) / hourMs).toInt().coerceIn(0, 23)
                        val bucketEnd = dayStartMs + (h + 1L) * hourMs
                        val sliceEnd = minOf(clampedEnd, bucketEnd)
                        val slice = (sliceEnd - cursor).coerceAtLeast(0L)
                        if (slice > 0L) {
                            mediaMs[h] = (mediaMs[h] + slice).coerceAtMost(hourMs)
                            if (title != null) {
                                val tKey = "${artist.orEmpty().lowercase()}|${title.lowercase()}"
                                val prev = tracksByHour[h][tKey]
                                tracksByHour[h][tKey] = HourTrackSlice(
                                    pkgName = pkg,
                                    artist = artist,
                                    title = title,
                                    playedMs = (prev?.playedMs ?: 0L) + slice
                                )
                            }
                        }
                        cursor = sliceEnd
                    }
                }
            }

            return List(24) { hour ->
                val bucketStart = dayStartMs + hour * hourMs
                val bucketEnd = bucketStart + hourMs
                val inSleep = sleepWindow != null &&
                    minOf(bucketEnd, sleepWindow.second) - maxOf(bucketStart, sleepWindow.first) >= 20L * 60_000L
                val topApps = appsByHour[hour].entries
                    .sortedByDescending { it.value }
                    .take(3)
                    .map { (pkg, dur) ->
                        HourAppSlice(
                            pkgName = pkg,
                            label = (packageLabels[pkg] ?: fallbackLabel(pkg)).lowercase(),
                            durationMs = dur
                        )
                    }
                val topTrack = tracksByHour[hour].values.maxByOrNull { it.playedMs }
                HourRhythmBucket(
                    hour = hour,
                    activeMs = activeMs[hour],
                    unlocks = unlocks[hour],
                    screenOns = screenOns[hour],
                    steps = steps[hour],
                    topApps = topApps,
                    topTrack = topTrack,
                    mediaMs = mediaMs[hour],
                    inSleepWindow = inSleep
                )
            }
        }
    }
}

private data class DayBaseBundle(
    val lookbackRows: List<DayTimelineEventRow>,
    val moods: List<MoodTagEntity>,
    val latestSnap: EventEntity?
)
