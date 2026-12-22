package dev.kagami.telemetry.diagnostics

import android.app.usage.UsageStatsManager
import android.content.Context
import dev.kagami.telemetry.KagamiApplication
import dev.kagami.telemetry.collector.SummaryAggregator
import dev.kagami.telemetry.collector.UsageEventsCollector
import dev.kagami.telemetry.data.db.SyncSource
import kotlinx.coroutines.flow.first
import kotlin.math.abs

internal data class Difference(val app: String, val system: Long, val local: Long) {
    val delta get() = abs(system - local)
}

internal data class Coverage(
    val start: Long, val end: Long, val system: Long, val local: Long,
    val differences: List<Difference>, val stale: Boolean
)

internal fun compareUsage(
    system: Map<String, Long>, local: Map<String, Long>, labels: Map<String, String> = emptyMap()
): List<Difference> = (system.keys + local.keys).map { pkg ->
    Difference(labels[pkg] ?: pkg, system[pkg] ?: 0L, local[pkg] ?: 0L)
}.filter { it.delta >= 120_000L && it.delta * 10 >= maxOf(it.system, it.local) }
    .sortedByDescending { it.delta }

// Android can expand the requested range. Compare only one actual daily bucket,
// using its own boundaries and the same app filter and session rules as Home.
internal suspend fun KagamiApplication.checkCoverage(): Coverage? {
    if (!PermissionInspector.hasUsageStatsPermission(this)) return null
    val manager = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
    val now = System.currentTimeMillis()
    val stats = manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 86_400_000L, now)
        .orEmpty().filter { it.firstTimeStamp in (now - 2 * 86_400_000L) until now }
    val start = stats.maxOfOrNull { it.firstTimeStamp } ?: return null
    val bucket = stats.filter { it.firstTimeStamp == start }
    val end = bucket.maxOf { it.lastTimeStamp }.coerceAtMost(now)
    if (end <= start) return null
    val system = bucket.filter { it.totalTimeInForeground > 0 &&
        !UsageEventsCollector.isSystemNoisePackage(it.packageName) }
        .associate { it.packageName to it.totalTimeInForeground }
    if (system.isEmpty()) return null
    val rows = database.eventDao().getTimelineEventsInRange(start, now + 1)
    val local = mutableMapOf<String, Long>()
    for (span in SummaryAggregator.resolveAppSessionSpans(rows, start, end)) {
        val pkg = span.pkgName ?: continue
        local[pkg] = (local[pkg] ?: 0L) + span.durationMs
    }
    val labels = repository.observeAllPackages().first().associate { it.pkgName to (it.label ?: it.pkgName) }
    val sync = repository.getSyncState(SyncSource.USAGE_EVENTS)
    return Coverage(start, end, system.values.sum(), local.values.sum(),
        compareUsage(system, local, labels),
        sync == null || sync.lastRunStatus != "ok" || end - sync.lastRunTsMs > 120_000L)
}
