package dev.kagami.telemetry.collector

import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventKind
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Per-app deep-dive metrics for a single day, computed deterministically from already stored
 * `events` rows (0 extra DB queries, 0 battery overhead).
 */
data class AppDayDeepDive(
    val pkgName: String,
    val label: String,
    val category: AppCategory = AppCategory.OTHER,
    val totalMs: Long,
    val shareOfDayPct: Int,
    val entriesCount: Int,
    val avgSessionMs: Long,
    val longestSessionMs: Long,
    val nightMs: Long,
    val nightSharePct: Int,
    val peakHour: Int?,
    val hourlyMs: List<Long>,
    val firstSeenTsMs: Long?,
    val lastSeenTsMs: Long?,
    val videoBreakdown: VideoPlaybackBreakdown? = null
)

object AppDeepDiveAnalyzer {

    private const val MIN_RAW_SEGMENT_MS = 1_500L
    private const val MAX_SINGLE_SEGMENT_MS = 6L * 3_600_000L
    private const val SESSION_MERGE_GAP_MS = 8_000L

    fun analyze(
        pkgName: String,
        label: String,
        dayRows: List<DayTimelineEventRow>,
        dayStartMs: Long,
        dayEndMs: Long,
        totalDayScreenMs: Long,
        category: AppCategory = AppCategory.OTHER,
        videoBreakdown: VideoPlaybackBreakdown? = null,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): AppDayDeepDive {
        val rawIntervals = mutableListOf<Pair<Long, Long>>()
        for (row in dayRows) {
            if (row.kind != EventKind.ACTIVITY_PAUSED) continue
            if (row.pkgName != pkgName) continue
            val rawDur = row.valInt ?: continue
            if (rawDur < MIN_RAW_SEGMENT_MS) continue
            val boundedDur = rawDur.coerceAtMost(MAX_SINGLE_SEGMENT_MS)
            val end = row.tsMs.coerceIn(dayStartMs, dayEndMs)
            val start = (row.tsMs - boundedDur).coerceIn(dayStartMs, end)
            if (end > start) {
                rawIntervals += start to end
            }
        }

        if (rawIntervals.isEmpty()) {
            return AppDayDeepDive(
                pkgName = pkgName,
                label = label,
                category = category,
                totalMs = 0L,
                shareOfDayPct = 0,
                entriesCount = 0,
                avgSessionMs = 0L,
                longestSessionMs = 0L,
                nightMs = 0L,
                nightSharePct = 0,
                peakHour = null,
                hourlyMs = List(24) { 0L },
                firstSeenTsMs = null,
                lastSeenTsMs = null,
                videoBreakdown = videoBreakdown
            )
        }

        rawIntervals.sortBy { it.first }

        // Merge tiny gaps (< 8s, e.g. system dialogs or quick switches) into coherent human sessions
        val mergedSessions = mutableListOf<Pair<Long, Long>>()
        var curStart = rawIntervals.first().first
        var curEnd = rawIntervals.first().second
        for (i in 1 until rawIntervals.size) {
            val (s, e) = rawIntervals[i]
            if (s <= curEnd + SESSION_MERGE_GAP_MS) {
                if (e > curEnd) curEnd = e
            } else {
                mergedSessions += curStart to curEnd
                curStart = s
                curEnd = e
            }
        }
        mergedSessions += curStart to curEnd

        // Accumulate exact active time per hour from raw (non-inflated) intervals so gaps aren't counted
        val dedupRaw = mutableListOf<Pair<Long, Long>>()
        var rStart = rawIntervals.first().first
        var rEnd = rawIntervals.first().second
        for (i in 1 until rawIntervals.size) {
            val (s, e) = rawIntervals[i]
            if (s <= rEnd) {
                if (e > rEnd) rEnd = e
            } else {
                dedupRaw += rStart to rEnd
                rStart = s
                rEnd = e
            }
        }
        dedupRaw += rStart to rEnd

        val hourly = LongArray(24)
        var totalMs = 0L
        for ((s, e) in dedupRaw) {
            totalMs += (e - s)
            var cursor = s
            while (cursor < e) {
                val local = Instant.ofEpochMilli(cursor).atZone(zoneId)
                val nextHourMs = local.withMinute(0).withSecond(0).withNano(0)
                    .plusHours(1).toInstant().toEpochMilli()
                val next = if (nextHourMs > cursor) minOf(nextHourMs, e) else e
                hourly[local.hour.coerceIn(0, 23)] += (next - cursor)
                cursor = next
            }
        }

        val sessionDurations = mergedSessions.map { (s, e) -> (e - s).coerceAtLeast(1L) }
        val entries = sessionDurations.size
        val avgSessionMs = if (entries > 0) totalMs / entries else 0L
        val longestSessionMs = sessionDurations.maxOrNull() ?: 0L
        val nightMs = (0..5).sumOf { hourly[it] }
        val nightSharePct = if (totalMs > 0L) ((nightMs * 100.0) / totalMs).roundToInt().coerceIn(0, 100) else 0
        val shareOfDayPct = if (totalDayScreenMs > 0L) {
            ((totalMs * 100.0) / totalDayScreenMs).roundToInt().coerceIn(0, 100)
        } else 0
        val peakHour = hourly.indices.maxByOrNull { hourly[it] }?.takeIf { hourly[it] > 0L }

        return AppDayDeepDive(
            pkgName = pkgName,
            label = label,
            category = category,
            totalMs = totalMs,
            shareOfDayPct = shareOfDayPct,
            entriesCount = entries,
            avgSessionMs = avgSessionMs,
            longestSessionMs = longestSessionMs,
            nightMs = nightMs,
            nightSharePct = nightSharePct,
            peakHour = peakHour,
            hourlyMs = hourly.toList(),
            firstSeenTsMs = dedupRaw.first().first,
            lastSeenTsMs = dedupRaw.last().second,
            videoBreakdown = videoBreakdown
        )
    }
}
