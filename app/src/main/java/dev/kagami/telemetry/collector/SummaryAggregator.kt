package dev.kagami.telemetry.collector

import dev.kagami.telemetry.data.db.DailySummaryEntity
import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.HourlySummaryEntity
import dev.kagami.telemetry.data.db.KagamiDatabase
import dev.kagami.telemetry.data.db.SyncStateEntity
import androidx.room.withTransaction
import dev.kagami.telemetry.data.repo.TelemetryRepository
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

data class AppSessionSpan(
    val pkgId: Long?,
    val pkgName: String?,
    val startMs: Long,
    val endMs: Long
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

data class SleepWindowEstimate(
    val startMs: Long,
    val endMs: Long,
    val nightChecksCount: Int
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

data class AttentionMetrics(
    val screenTimeMs: Long,
    val unlockCount: Int,
    val screenOnCount: Int,
    val emptyChecksCount: Int,
    val appSwitchCount: Int,
    val avgSessionMs: Long,
    val switchesPerHour: Double,
    val nightChecksCount: Int,
    val sleepEstimate: SleepWindowEstimate?
)

data class BaselineComparison(
    val sampleDays: Int,
    val avgScreenTimeMs: Long,
    val avgSteps: Int,
    val avgUnlocks: Int,
    val avgSleepDurationMs: Long?
) {
    fun screenTimeDeltaMs(currentMs: Long): Long = currentMs - avgScreenTimeMs
    fun stepsDelta(currentSteps: Int): Int = currentSteps - avgSteps
}

data class WeekDayRhythm(
    val date: LocalDate,
    val screenTimeMs: Long,
    val unlocks: Int,
    val appSwitches: Int,
    val steps: Int,
    val notificationCount: Int,
    val sleepStartMs: Long?,
    val sleepEndMs: Long?,
    val hourlyActiveMs: List<Long>
) {
    val sleepDurationMs: Long?
        get() = if (sleepStartMs != null && sleepEndMs != null && sleepEndMs > sleepStartMs) {
            sleepEndMs - sleepStartMs
        } else {
            null
        }
}

data class WeekOverviewSummary(
    val days: List<WeekDayRhythm>,
    val activeDaysCount: Int,
    val avgScreenTimeMs: Long,
    val avgUnlocks: Int,
    val avgSwitches: Int,
    val avgSteps: Int,
    val avgSleepDurationMs: Long?,
    val totalNotifications: Int
)

internal fun affectedSummaryDays(timestamps: List<Long>, zone: ZoneId): Set<LocalDate> = buildSet {
    for (ts in timestamps) {
        val date = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
        add(date)
        val next = date.plusDays(1)
        if (ts >= next.atStartOfDay(zone).toInstant().toEpochMilli() - 4 * 3_600_000L) add(next)
    }
}

class SummaryAggregator(private val database: KagamiDatabase) {
    private val eventDao = database.eventDao()
    private val summaryDao = database.summaryDao()

    // The row id, unlike event time, also catches late arrivals and imports. Advance only
    // after every affected day has been written so a failed run can safely be retried.
    suspend fun refreshChangedDays(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()) {
        val key = "summary:" + zone.id
        val state = database.syncStateDao()
        val previous = state.get(key)?.lastVal ?: 0L
        val through = eventDao.latestId() ?: return
        if (previous == through) return
        val after = if (previous > through) 0L else previous
        val timestamps = eventDao.insertedTimestamps(after, through)
        rebuildDays(affectedSummaryDays(timestamps, zone), zone, nowMs)
        database.withTransaction {
            state.clearOtherSummaryZones(key)
            state.upsert(SyncStateEntity(key, nowMs, through, nowMs, "ok"))
        }
    }

    suspend fun rebuildDays(
        dates: Collection<LocalDate>,
        zoneId: ZoneId = ZoneId.systemDefault(),
        nowMs: Long = System.currentTimeMillis()
    ) {
        for (date in dates.distinct().sorted()) {
            rebuildSingleDay(date, zoneId, nowMs)
        }
    }

    /**
     * Rebuilds hourly_summary and daily_summary for EVERY distinct local date that has events
     * in the `events` table, preventing missing historical days (e.g. initial catch-up days).
     */
    suspend fun rebuildAllDaysFromEvents(
        zoneId: ZoneId = ZoneId.systemDefault(),
        nowMs: Long = System.currentTimeMillis()
    ): Int {
        val timestamps = eventDao.getAllEventTimestamps()
        if (timestamps.isEmpty()) return 0
        val dates = distinctDatesFromTimestamps(timestamps, zoneId)
        for (date in dates) {
            rebuildSingleDay(date, zoneId, nowMs)
        }
        return dates.size
    }

    suspend fun computeSleepWindowsForDay(
        date: LocalDate,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<SleepWindowEstimate> {
        val dayStartMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val dayEndMs = date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        val sleepLookbackStartMs = dayStartMs - 4L * HOUR_MS
        val lookbackRows = eventDao.getTimelineEventsInRange(sleepLookbackStartMs, dayEndMs)
        return estimateSleepWindows(lookbackRows, dayStartMs, dayEndMs)
    }

    suspend fun computeScrollSummaryForDay(
        date: LocalDate,
        watchlistPackages: Set<String>,
        longSessionThresholdMin: Int,
        mediaTrackingEnabled: Boolean,
        packageLabels: Map<String, String> = emptyMap(),
        mediaVerifiedSinceMs: Long = 0L,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): DailyScrollSummary {
        val dayStartMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val dayEndMs = date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        val extendedRows = eventDao.getTimelineEventsInRange(dayStartMs, dayEndMs + CROSS_MIDNIGHT_TAIL_MS)
        val dayRows = selectDayRowsWithCrossMidnightTail(extendedRows, dayStartMs, dayEndMs)
        return ScrollBehaviorAnalyzer.analyzeDay(
            dayRows = dayRows,
            dayStartMs = dayStartMs,
            dayEndMs = dayEndMs,
            watchlistPackages = watchlistPackages,
            longSessionThresholdMin = longSessionThresholdMin,
            mediaTrackingEnabled = mediaTrackingEnabled,
            packageLabels = packageLabels,
            mediaVerifiedSinceMs = mediaVerifiedSinceMs
        )
    }

    suspend fun rebuildSingleDay(
        date: LocalDate,
        zoneId: ZoneId = ZoneId.systemDefault(),
        nowMs: Long = System.currentTimeMillis()
    ) {
        val dayStartMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val dayEndMs = date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        // Include 4 hours from previous evening (20:00..24:00) for accurate sleep-onset estimation
        // AND up to 12 hours after midnight so sessions spanning 23:xx..00:xx are never lost for `date`.
        val sleepLookbackStartMs = dayStartMs - 4L * HOUR_MS

        val extendedRows = eventDao.getTimelineEventsInRange(sleepLookbackStartMs, dayEndMs + CROSS_MIDNIGHT_TAIL_MS)
        val lookbackRows = extendedRows.filter { it.tsMs < dayEndMs }
        val dayRows = selectDayRowsWithCrossMidnightTail(extendedRows, dayStartMs, dayEndMs)
        if (dayRows.isEmpty()) return

        val tzOffsetMin = TelemetryRepository.currentTzOffsetMin(dayStartMs)
        val hourlies = buildHourlyEntities(date, dayRows, dayStartMs, dayEndMs, zoneId, tzOffsetMin, nowMs)
        val sleep = estimateSleepWindow(lookbackRows, dayStartMs, dayEndMs)
        val daily = buildDailyEntity(date, dayRows, dayStartMs, dayEndMs, tzOffsetMin, sleep, nowMs)

        if (hourlies.isNotEmpty()) {
            summaryDao.upsertHourlyAll(hourlies)
        }
        summaryDao.upsertDaily(daily)
    }

    companion object {
        private const val HOUR_MS = 60L * 60L * 1000L
        const val CROSS_MIDNIGHT_TAIL_MS = 12L * HOUR_MS
        private const val MIN_SLEEP_GAP_MS = 150L * 60L * 1000L // 2.5 hours
        private const val BRIEF_CHECK_TOLERANCE_MS = 4L * 60L * 1000L
        private const val MAX_SLEEP_WINDOWS_PER_DAY = 3
        private const val MAX_RECONSTRUCTED_SESSION_MS = 4L * HOUR_MS
        private const val DUPLICATE_PAUSED_GUARD_MS = 1_500L

        /**
         * Extracts all non-noise foreground app sessions overlapping `[dayStartMs, dayEndMs)`:
         * 1. Uses recorded `ACTIVITY_PAUSED` durations (`valInt > 0`) as primary ground truth.
         * 2. Deterministically recovers historical sessions whose `valInt` was lost (`null`) on
         *    `ACTIVITY_PAUSED` or whose screen turned off (`SCREEN_NON_INTERACTIVE` / `KEYGUARD_SHOWN` /
         *    `DEVICE_SHUTDOWN`) without a synthetic closing `ACTIVITY_PAUSED`, while strictly avoiding
         *    double-counting whenever a real `valInt > 0` close exists within ±1.5s.
         */
        fun resolveAppSessionSpans(
            dayRows: List<DayTimelineEventRow>,
            dayStartMs: Long,
            dayEndMs: Long
        ): List<AppSessionSpan> {
            if (dayRows.isEmpty()) return emptyList()
            val spans = ArrayList<AppSessionSpan>()
            // key: pkgName -> (resumedTsMs, pkgId)
            val openByPkg = HashMap<String, Pair<Long, Long?>>()

            fun hasRecordedCloseNearby(index: Int, pkgName: String, tsMs: Long): Boolean {
                val lo = (index - 6).coerceAtLeast(0)
                val hi = (index + 6).coerceAtMost(dayRows.lastIndex)
                for (j in lo..hi) {
                    val other = dayRows[j]
                    if (other.kind == EventKind.ACTIVITY_PAUSED &&
                        other.pkgName == pkgName &&
                        (other.valInt ?: 0L) > 0L &&
                        kotlin.math.abs(other.tsMs - tsMs) <= DUPLICATE_PAUSED_GUARD_MS
                    ) {
                        return true
                    }
                }
                return false
            }

            fun addClamped(pkgId: Long?, pkgName: String?, rawStartMs: Long, rawEndMs: Long) {
                if (UsageEventsCollector.isSystemNoisePackage(pkgName)) return
                val start = rawStartMs.coerceAtLeast(dayStartMs)
                val end = rawEndMs.coerceAtMost(dayEndMs)
                if (end > start) {
                    spans += AppSessionSpan(pkgId = pkgId, pkgName = pkgName, startMs = start, endMs = end)
                }
            }

            for (i in dayRows.indices) {
                val row = dayRows[i]
                when (row.kind) {
                    EventKind.ACTIVITY_RESUMED -> {
                        val pkg = row.pkgName
                        if (!pkg.isNullOrBlank()) {
                            openByPkg[pkg] = row.tsMs to row.pkgId
                        }
                    }
                    EventKind.ACTIVITY_PAUSED -> {
                        val pkg = row.pkgName
                        val dur = row.valInt ?: 0L
                        if (dur > 0L) {
                            if (pkg != null) openByPkg.remove(pkg)
                            addClamped(row.pkgId, pkg, row.tsMs - dur, row.tsMs)
                        } else if (!pkg.isNullOrBlank()) {
                            val opened = openByPkg.remove(pkg)
                            if (opened != null) {
                                val (startedAt, openPkgId) = opened
                                val recDur = row.tsMs - startedAt
                                if (recDur in 1L..MAX_RECONSTRUCTED_SESSION_MS &&
                                    !hasRecordedCloseNearby(i, pkg, row.tsMs)
                                ) {
                                    addClamped(row.pkgId ?: openPkgId, pkg, startedAt, row.tsMs)
                                }
                            }
                        }
                    }
                    EventKind.SCREEN_NON_INTERACTIVE,
                    EventKind.KEYGUARD_SHOWN,
                    EventKind.DEVICE_SHUTDOWN -> {
                        if (openByPkg.isNotEmpty()) {
                            val latestEntry = openByPkg.entries.maxByOrNull { it.value.first }
                            if (latestEntry != null) {
                                val pkg = latestEntry.key
                                val (startedAt, openPkgId) = latestEntry.value
                                val recDur = row.tsMs - startedAt
                                if (recDur in 1L..MAX_RECONSTRUCTED_SESSION_MS &&
                                    !hasRecordedCloseNearby(i, pkg, row.tsMs)
                                ) {
                                    addClamped(openPkgId, pkg, startedAt, row.tsMs)
                                }
                            }
                            openByPkg.clear()
                        }
                    }
                    EventKind.DEVICE_STARTUP -> openByPkg.clear()
                }
            }
            return spans
        }

        /**
         * Returns all events occurring within `[dayStartMs, dayEndMs)` PLUS any `ACTIVITY_PAUSED`
         * or `MEDIA_SESSION` event ending after `dayEndMs` whose session interval started before `dayEndMs`,
         * so cross-midnight sessions (e.g. 23:40..00:20) contribute their exact pre-midnight slice.
         */
        fun selectDayRowsWithCrossMidnightTail(
            rows: List<DayTimelineEventRow>,
            dayStartMs: Long,
            dayEndMs: Long
        ): List<DayTimelineEventRow> {
            return rows.filter { row ->
                when {
                    row.tsMs in dayStartMs until dayEndMs -> true
                    row.tsMs >= dayEndMs &&
                        (row.kind == EventKind.ACTIVITY_PAUSED || row.kind == EventKind.MEDIA_SESSION) -> {
                        val dur = row.valInt ?: 0L
                        dur > 0L && (row.tsMs - dur) < dayEndMs
                    }
                    else -> false
                }
            }
        }

        /**
         * Estimates all sleep/rest windows (>= 2.5h without screen/app activity) for [dayStartMs]..[dayEndMs],
         * looking back 4 hours into the previous evening (20:00..24:00) and bridging brief (<4 min) checks.
         * Supports split sleep (e.g. night block + daytime/second block in the same 24h day).
         */
        fun estimateSleepWindows(
            rowsWithEveningLookback: List<DayTimelineEventRow>,
            dayStartMs: Long,
            dayEndMs: Long
        ): List<SleepWindowEstimate> {
            val windowStart = dayStartMs - 4L * HOUR_MS // 20:00 prev day
            val windowEnd = dayEndMs // 24:00 current day
            val nightStart = dayStartMs // 00:00
            val nightEnd = dayStartMs + 6L * HOUR_MS // 06:00

            val activeTimestamps = rowsWithEveningLookback
                .asSequence()
                .filter { it.tsMs in windowStart..windowEnd }
                .filter {
                    it.kind == EventKind.SCREEN_INTERACTIVE ||
                        it.kind == EventKind.KEYGUARD_HIDDEN ||
                        (it.kind == EventKind.ACTIVITY_RESUMED && !UsageEventsCollector.isSystemNoisePackage(it.pkgName)) ||
                        (it.kind == EventKind.ACTIVITY_PAUSED && !UsageEventsCollector.isSystemNoisePackage(it.pkgName))
                }
                .map { it.tsMs }
                .sorted()
                .toList()

            if (activeTimestamps.size < 2) return emptyList()

            // Cluster nearby touches into active bursts so brief <4m checks inside sleep can be bridged
            val bursts = ArrayList<Pair<Long, Long>>()
            var bStart = activeTimestamps[0]
            var bEnd = activeTimestamps[0]
            for (i in 1 until activeTimestamps.size) {
                val ts = activeTimestamps[i]
                if (ts - bEnd <= 10L * 60L * 1000L) {
                    bEnd = ts
                } else {
                    bursts += bStart to bEnd
                    bStart = ts
                    bEnd = ts
                }
            }
            bursts += bStart to bEnd

            val windows = ArrayList<SleepWindowEstimate>()
            var idx = 0
            while (idx < bursts.size - 1) {
                val gapStart = bursts[idx].second
                var gapEnd = bursts[idx + 1].first
                var nextIdx = idx + 1
                var bridgedChecks = 0

                // Bridge over up to 2 brief (<4 min) checks strictly during overnight hours (22:00..06:30)
                // when both sides of the check have substantial inactivity (>= 60 min).
                val bridgeWindowStart = dayStartMs - 2L * HOUR_MS // 22:00 prev evening
                val bridgeWindowEnd = dayStartMs + 6L * HOUR_MS + 30L * 60L * 1000L // 06:30
                while (bridgedChecks < 2 && nextIdx + 1 < bursts.size) {
                    val midBurst = bursts[nextIdx]
                    val midLen = midBurst.second - midBurst.first
                    val prevGap = midBurst.first - gapStart
                    val nextGap = bursts[nextIdx + 1].first - midBurst.second
                    val isNightBridge = midBurst.first in bridgeWindowStart..bridgeWindowEnd
                    if (isNightBridge &&
                        midLen <= BRIEF_CHECK_TOLERANCE_MS &&
                        prevGap >= 60L * 60L * 1000L &&
                        nextGap >= 60L * 60L * 1000L
                    ) {
                        gapEnd = bursts[nextIdx + 1].first
                        nextIdx++
                        bridgedChecks++
                    } else {
                        break
                    }
                }

                val duration = gapEnd - gapStart
                // Only attribute windows that overlap the target day (end after 00:00)
                if (duration >= MIN_SLEEP_GAP_MS && gapEnd > dayStartMs) {
                    val checksInside = rowsWithEveningLookback.count {
                        it.tsMs in (gapStart + 1L) until gapEnd &&
                            it.tsMs in nightStart until nightEnd &&
                            it.kind == EventKind.SCREEN_INTERACTIVE
                    }
                    windows += SleepWindowEstimate(
                        startMs = gapStart,
                        endMs = gapEnd,
                        nightChecksCount = checksInside
                    )
                }
                idx = nextIdx
            }

            return windows
                .sortedByDescending { it.durationMs }
                .take(MAX_SLEEP_WINDOWS_PER_DAY)
                .sortedBy { it.startMs }
        }

        /**
         * Returns the primary (longest) sleep window for [dayStartMs]..[dayEndMs].
         */
        fun estimateSleepWindow(
            rowsWithEveningLookback: List<DayTimelineEventRow>,
            dayStartMs: Long,
            dayEndMs: Long
        ): SleepWindowEstimate? {
            val all = estimateSleepWindows(rowsWithEveningLookback, dayStartMs, dayEndMs)
            return all.maxByOrNull { it.durationMs }
        }

        fun distinctDatesFromTimestamps(
            timestampsMs: List<Long>,
            zoneId: ZoneId = ZoneId.systemDefault()
        ): List<LocalDate> {
            return timestampsMs
                .asSequence()
                .map { Instant.ofEpochMilli(it).atZone(zoneId).toLocalDate() }
                .distinct()
                .sorted()
                .toList()
        }

        fun computeAttentionMetrics(
            dayRows: List<DayTimelineEventRow>,
            lookbackRows: List<DayTimelineEventRow>,
            dayStartMs: Long,
            dayEndMs: Long
        ): AttentionMetrics {
            val appSpans = resolveAppSessionSpans(dayRows, dayStartMs, dayEndMs)
            val totalScreenMs = appSpans.sumOf { it.durationMs }
            val sessionCount = appSpans.size
            var unlocks = 0
            var screenOns = 0
            val resumedPkgs = ArrayList<Long>()

            for (row in dayRows) {
                val inDay = row.tsMs in dayStartMs until dayEndMs
                when (row.kind) {
                    EventKind.ACTIVITY_RESUMED -> {
                        if (inDay && row.pkgId != null && !UsageEventsCollector.isSystemNoisePackage(row.pkgName)) {
                            resumedPkgs += row.pkgId
                        }
                    }
                    EventKind.KEYGUARD_HIDDEN -> if (inDay) unlocks++
                    EventKind.SCREEN_INTERACTIVE -> if (inDay) screenOns++
                }
            }

            val switches = TelemetryRepository.countAppSwitches(resumedPkgs)
            val emptyChecks = (screenOns - unlocks).coerceAtLeast(0)
            val avgSessionMs = if (sessionCount > 0) totalScreenMs / sessionCount else 0L
            val activeHours = totalScreenMs.toDouble() / HOUR_MS.toDouble()
            val switchesPerHour = if (activeHours >= 0.15) {
                ((switches / activeHours) * 10.0).roundToInt() / 10.0
            } else {
                0.0
            }
            val sleep = estimateSleepWindow(lookbackRows, dayStartMs, dayEndMs)
            val nightStart = dayStartMs
            val nightEnd = dayStartMs + 6L * HOUR_MS
            val nightChecks = dayRows.count {
                it.tsMs in nightStart until nightEnd && it.kind == EventKind.SCREEN_INTERACTIVE
            }

            return AttentionMetrics(
                screenTimeMs = totalScreenMs,
                unlockCount = unlocks,
                screenOnCount = screenOns,
                emptyChecksCount = emptyChecks,
                appSwitchCount = switches,
                avgSessionMs = avgSessionMs,
                switchesPerHour = switchesPerHour,
                nightChecksCount = nightChecks,
                sleepEstimate = sleep
            )
        }

        internal fun buildHourlyEntities(
            date: LocalDate,
            dayRows: List<DayTimelineEventRow>,
            dayStartMs: Long,
            dayEndMs: Long,
            zoneId: ZoneId,
            tzOffsetMin: Int,
            nowMs: Long
        ): List<HourlySummaryEntity> {
            val screenMs = LongArray(24)
            val unlocks = IntArray(24)
            val screenOns = IntArray(24)
            val steps = IntArray(24)
            val notifications = IntArray(24)
            val resumedByHour = Array(24) { ArrayList<Long>() }
            val appSecByHour = Array(24) { HashMap<Long, Long>() }
            val batterySum = IntArray(24)
            val batteryCount = IntArray(24)

            val appSpans = resolveAppSessionSpans(dayRows, dayStartMs, dayEndMs)
            for (span in appSpans) {
                var cursor = span.startMs
                val clampedEnd = span.endMs
                while (cursor < clampedEnd) {
                    val local = Instant.ofEpochMilli(cursor).atZone(zoneId)
                    val bh = local.hour.coerceIn(0, 23)
                    val nextBoundary = local.withMinute(0).withSecond(0).withNano(0)
                        .plusHours(1).toInstant().toEpochMilli()
                    val sliceEnd = if (nextBoundary > cursor) minOf(clampedEnd, nextBoundary) else clampedEnd
                    val slice = (sliceEnd - cursor).coerceAtLeast(0L)
                    screenMs[bh] = (screenMs[bh] + slice).coerceAtMost(HOUR_MS)
                    if (span.pkgId != null && slice > 0L) {
                        appSecByHour[bh][span.pkgId] = (appSecByHour[bh][span.pkgId] ?: 0L) + (slice / 1000L)
                    }
                    cursor = sliceEnd
                }
            }

            for (row in dayRows) {
                val inDay = row.tsMs in dayStartMs until dayEndMs
                val h = if (inDay) {
                    Instant.ofEpochMilli(row.tsMs).atZone(zoneId).hour.coerceIn(0, 23)
                } else 0
                when (row.kind) {
                    EventKind.ACTIVITY_RESUMED -> {
                        if (inDay && row.pkgId != null && !UsageEventsCollector.isSystemNoisePackage(row.pkgName)) {
                            resumedByHour[h] += row.pkgId
                        }
                    }
                    EventKind.KEYGUARD_HIDDEN -> if (inDay) unlocks[h]++
                    EventKind.SCREEN_INTERACTIVE -> if (inDay) screenOns[h]++
                    EventKind.STEP_DELTA -> if (inDay) steps[h] += (row.valInt ?: 0L).coerceAtLeast(0L).toInt()
                    EventKind.NOTIFICATION_PULSE -> if (inDay) {
                        notifications[h] += (row.valInt ?: 1L).coerceAtLeast(1L).toInt()
                    }
                    EventKind.DEVICE_SNAPSHOT -> if (inDay) {
                        val pct = (row.valInt ?: -1L).toInt()
                        if (pct in 0..100) {
                            batterySum[h] += pct
                            batteryCount[h]++
                        }
                    }
                }
            }

            val result = ArrayList<HourlySummaryEntity>()
            for (h in 0 until 24) {
                val hasData = screenMs[h] > 0L || unlocks[h] > 0 || screenOns[h] > 0 ||
                    steps[h] > 0 || notifications[h] > 0 || batteryCount[h] > 0
                if (!hasData) continue
                val hourStartMs = date.atTime(h, 0).atZone(zoneId).toInstant().toEpochMilli()
                result += HourlySummaryEntity(
                    hourStartMs = hourStartMs,
                    tzOffsetMin = tzOffsetMin,
                    screenTimeMs = screenMs[h],
                    unlockCount = unlocks[h],
                    screenOnCount = screenOns[h],
                    appSwitchCount = TelemetryRepository.countAppSwitches(resumedByHour[h]),
                    steps = steps[h],
                    topAppsJson = encodeTopAppsJson(appSecByHour[h]),
                    avgBatteryPct = if (batteryCount[h] > 0) batterySum[h] / batteryCount[h] else null,
                    notificationCount = notifications[h],
                    updatedTsMs = nowMs
                )
            }
            return result
        }

        internal fun buildDailyEntity(
            date: LocalDate,
            dayRows: List<DayTimelineEventRow>,
            dayStartMs: Long,
            dayEndMs: Long,
            tzOffsetMin: Int,
            sleep: SleepWindowEstimate?,
            nowMs: Long
        ): DailySummaryEntity {
            val metrics = computeAttentionMetrics(dayRows, dayRows, dayStartMs, dayEndMs)
            val appSec = HashMap<Long, Long>()
            var steps = 0
            var notifications = 0
            var batSum = 0
            var batCount = 0

            val appSpans = resolveAppSessionSpans(dayRows, dayStartMs, dayEndMs)
            for (span in appSpans) {
                val pkgId = span.pkgId ?: continue
                val inDaySec = span.durationMs / 1000L
                if (inDaySec > 0L) {
                    appSec[pkgId] = (appSec[pkgId] ?: 0L) + inDaySec
                }
            }

            for (row in dayRows) {
                val inDay = row.tsMs in dayStartMs until dayEndMs
                when (row.kind) {
                    EventKind.STEP_DELTA -> if (inDay) steps += (row.valInt ?: 0L).coerceAtLeast(0L).toInt()
                    EventKind.NOTIFICATION_PULSE -> if (inDay) {
                        notifications += (row.valInt ?: 1L).coerceAtLeast(1L).toInt()
                    }
                    EventKind.DEVICE_SNAPSHOT -> if (inDay) {
                        val pct = (row.valInt ?: -1L).toInt()
                        if (pct in 0..100) {
                            batSum += pct
                            batCount++
                        }
                    }
                }
            }

            return DailySummaryEntity(
                dayKey = date.toString(),
                tzOffsetMin = tzOffsetMin,
                screenTimeMs = metrics.screenTimeMs,
                unlockCount = metrics.unlockCount,
                screenOnCount = metrics.screenOnCount,
                appSwitchCount = metrics.appSwitchCount,
                steps = steps,
                sleepStartMs = sleep?.startMs,
                sleepEndMs = sleep?.endMs,
                topAppsJson = encodeTopAppsJson(appSec),
                avgBatteryPct = if (batCount > 0) batSum / batCount else null,
                notificationCount = notifications,
                updatedTsMs = nowMs
            )
        }

        private fun encodeTopAppsJson(appSeconds: Map<Long, Long>): String {
            if (appSeconds.isEmpty()) return "{}"
            return appSeconds.entries
                .sortedByDescending { it.value }
                .take(10)
                .joinToString(prefix = "{", postfix = "}") { (id, sec) -> "\"$id\":$sec" }
        }

        fun computeBaselineComparison(
            targetDate: LocalDate,
            previousDailySummaries: List<DailySummaryEntity>
        ): BaselineComparison? {
            val targetKey = targetDate.toString()
            val samples = previousDailySummaries.filter {
                it.dayKey != targetKey && (it.screenTimeMs > 0L || it.steps > 0 || it.unlockCount > 0)
            }
            if (samples.size < 2) return null

            val avgScreen = samples.map { it.screenTimeMs }.average().toLong()
            val avgSteps = samples.map { it.steps }.average().roundToInt()
            val avgUnlocks = samples.map { it.unlockCount }.average().roundToInt()
            val sleepDurations = samples.mapNotNull {
                val s = it.sleepStartMs
                val e = it.sleepEndMs
                if (s != null && e != null && e > s) e - s else null
            }
            val avgSleep = if (sleepDurations.isNotEmpty()) sleepDurations.average().toLong() else null

            return BaselineComparison(
                sampleDays = samples.size,
                avgScreenTimeMs = avgScreen,
                avgSteps = avgSteps,
                avgUnlocks = avgUnlocks,
                avgSleepDurationMs = avgSleep
            )
        }

        fun buildWeekOverview(
            endDate: LocalDate,
            dailyEntities: List<DailySummaryEntity>,
            hourlyEntities: List<HourlySummaryEntity>,
            zoneId: ZoneId = ZoneId.systemDefault()
        ): WeekOverviewSummary {
            val dailyByKey = dailyEntities.associateBy { it.dayKey }
            val hourlyByStart = hourlyEntities.associateBy { it.hourStartMs }

            val days = (6L downTo 0L).map { offset ->
                val date = endDate.minusDays(offset)
                val dayStartMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
                val daily = dailyByKey[date.toString()]
                val hours = List(24) { h ->
                    val hourMs = dayStartMs + h * HOUR_MS
                    hourlyByStart[hourMs]?.screenTimeMs ?: 0L
                }
                val screenMs = daily?.screenTimeMs ?: hours.sum()
                WeekDayRhythm(
                    date = date,
                    screenTimeMs = screenMs,
                    unlocks = daily?.unlockCount ?: 0,
                    appSwitches = daily?.appSwitchCount ?: 0,
                    steps = daily?.steps ?: 0,
                    notificationCount = daily?.notificationCount ?: 0,
                    sleepStartMs = daily?.sleepStartMs,
                    sleepEndMs = daily?.sleepEndMs,
                    hourlyActiveMs = hours
                )
            }

            val active = days.filter { it.screenTimeMs > 0L || it.unlocks > 0 || it.steps > 0 }
            val avgScreen = if (active.isNotEmpty()) active.map { it.screenTimeMs }.average().toLong() else 0L
            val avgUnlocks = if (active.isNotEmpty()) active.map { it.unlocks }.average().roundToInt() else 0
            val avgSwitches = if (active.isNotEmpty()) active.map { it.appSwitches }.average().roundToInt() else 0
            val avgSteps = if (active.isNotEmpty()) active.map { it.steps }.average().roundToInt() else 0
            val sleepList = days.mapNotNull { it.sleepDurationMs }
            val avgSleep = if (sleepList.isNotEmpty()) sleepList.average().toLong() else null

            return WeekOverviewSummary(
                days = days,
                activeDaysCount = active.size,
                avgScreenTimeMs = avgScreen,
                avgUnlocks = avgUnlocks,
                avgSwitches = avgSwitches,
                avgSteps = avgSteps,
                avgSleepDurationMs = avgSleep,
                totalNotifications = days.sumOf { it.notificationCount }
            )
        }

        fun affectedDates(minTsMs: Long?, maxTsMs: Long?, nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): Set<LocalDate> {
            val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
            val result = linkedSetOf(today, today.minusDays(1))
            if (minTsMs != null && maxTsMs != null && minTsMs <= maxTsMs) {
                var d = Instant.ofEpochMilli(minTsMs).atZone(zoneId).toLocalDate()
                val end = Instant.ofEpochMilli(maxTsMs).atZone(zoneId).toLocalDate()
                var guard = 0
                while (!d.isAfter(end) && guard < 15) {
                    result += d
                    d = d.plusDays(1)
                    guard++
                }
            }
            return result
        }
    }
}
