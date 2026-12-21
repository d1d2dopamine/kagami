package dev.kagami.telemetry.collector

import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventKind
import java.time.Instant
import java.time.ZoneId

data class PackageNotificationStats(
    val pkgName: String,
    val label: String,
    val receivedCount: Int,
    val openedWithin60sCount: Int,
    val avgOpenDelayMs: Long
) {
    val conversionRate: Float
        get() = if (receivedCount > 0) openedWithin60sCount.toFloat() / receivedCount.toFloat() else 0f
}

data class DailyNotificationSummary(
    val totalReceived: Int,
    val totalOpenedWithin60s: Int,
    val hourlyDensity: List<Int>,
    val topApps: List<PackageNotificationStats>,
    val byPackage: Map<String, PackageNotificationStats>
) {
    val conversionRate: Float
        get() = if (totalReceived > 0) totalOpenedWithin60s.toFloat() / totalReceived.toFloat() else 0f
}

object NotificationAnalyzer {
    private const val OPEN_WINDOW_MS: Long = 60_000L

    fun analyze(
        dayRows: List<DayTimelineEventRow>,
        dayStartMs: Long,
        dayEndMs: Long,
        labelResolver: (String) -> String,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): DailyNotificationSummary {
        val resumesByPkg = HashMap<String, MutableList<Long>>()
        val notifs = ArrayList<DayTimelineEventRow>()

        for (row in dayRows) {
            val pkg = row.pkgName?.takeIf { it.isNotBlank() } ?: continue
            when (row.kind) {
                EventKind.ACTIVITY_RESUMED -> {
                    resumesByPkg.getOrPut(pkg) { ArrayList() }.add(row.tsMs)
                }
                EventKind.NOTIFICATION_PULSE -> {
                    if (row.tsMs in dayStartMs until dayEndMs) {
                        notifs.add(row)
                    }
                }
            }
        }

        val sortedResumes = HashMap<String, LongArray>(resumesByPkg.size)
        for ((pkg, list) in resumesByPkg) {
            list.sort()
            sortedResumes[pkg] = list.toLongArray()
        }

        val hourly = IntArray(24)
        val receivedByPkg = HashMap<String, Int>()
        val openedByPkg = HashMap<String, Int>()
        val delaySumByPkg = HashMap<String, Long>()

        for (notif in notifs) {
            val pkg = notif.pkgName ?: continue
            val hour = Instant.ofEpochMilli(notif.tsMs).atZone(zoneId).hour.coerceIn(0, 23)
            hourly[hour]++
            receivedByPkg[pkg] = (receivedByPkg[pkg] ?: 0) + 1

            val resumeTimes = sortedResumes[pkg]
            if (resumeTimes != null && resumeTimes.isNotEmpty()) {
                val minTarget = notif.tsMs + 1L
                val maxTarget = notif.tsMs + OPEN_WINDOW_MS
                val matchedTs = findFirstAtOrAfter(resumeTimes, minTarget)
                if (matchedTs != null && matchedTs <= maxTarget) {
                    openedByPkg[pkg] = (openedByPkg[pkg] ?: 0) + 1
                    delaySumByPkg[pkg] = (delaySumByPkg[pkg] ?: 0L) + (matchedTs - notif.tsMs)
                }
            }
        }

        val byPackage = LinkedHashMap<String, PackageNotificationStats>(receivedByPkg.size)
        for ((pkg, received) in receivedByPkg) {
            val opened = openedByPkg[pkg] ?: 0
            val avgDelay = if (opened > 0) (delaySumByPkg[pkg] ?: 0L) / opened else 0L
            byPackage[pkg] = PackageNotificationStats(
                pkgName = pkg,
                label = labelResolver(pkg),
                receivedCount = received,
                openedWithin60sCount = opened,
                avgOpenDelayMs = avgDelay
            )
        }

        val topApps = byPackage.values.sortedWith(
            compareByDescending<PackageNotificationStats> { it.receivedCount }
                .thenByDescending { it.openedWithin60sCount }
                .thenBy { it.pkgName }
        )

        val totalReceived = notifs.size
        val totalOpened = openedByPkg.values.sum()

        return DailyNotificationSummary(
            totalReceived = totalReceived,
            totalOpenedWithin60s = totalOpened,
            hourlyDensity = hourly.toList(),
            topApps = topApps,
            byPackage = byPackage
        )
    }

    private fun findFirstAtOrAfter(sortedTimes: LongArray, target: Long): Long? {
        var low = 0
        var high = sortedTimes.size - 1
        var resultIdx = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (sortedTimes[mid] >= target) {
                resultIdx = mid
                high = mid - 1
            } else {
                low = mid + 1
            }
        }
        return if (resultIdx >= 0) sortedTimes[resultIdx] else null
    }
}
