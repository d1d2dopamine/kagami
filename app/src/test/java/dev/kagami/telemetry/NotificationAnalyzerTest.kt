package dev.kagami.telemetry

import dev.kagami.telemetry.collector.NotificationAnalyzer
import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class NotificationAnalyzerTest {

    private val zone = ZoneOffset.UTC
    private val dayStart = LocalDate.of(2026, 5, 10).atStartOfDay(zone).toInstant().toEpochMilli()
    private val dayEnd = LocalDate.of(2026, 5, 11).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun notif(tsMs: Long, pkg: String?): DayTimelineEventRow = DayTimelineEventRow(
        tsMs = tsMs,
        kind = EventKind.NOTIFICATION_PULSE,
        pkgId = 1L,
        pkgName = pkg,
        valInt = 1L,
        metaJson = null
    )

    private fun resume(tsMs: Long, pkg: String): DayTimelineEventRow = DayTimelineEventRow(
        tsMs = tsMs,
        kind = EventKind.ACTIVITY_RESUMED,
        pkgId = 1L,
        pkgName = pkg,
        valInt = null,
        metaJson = null
    )

    @Test
    fun analyze_emptyRows_returnsZeroSummary() {
        val summary = NotificationAnalyzer.analyze(
            dayRows = emptyList(),
            dayStartMs = dayStart,
            dayEndMs = dayEnd,
            labelResolver = { it },
            zoneId = zone
        )
        assertEquals(0, summary.totalReceived)
        assertEquals(0, summary.totalOpenedWithin60s)
        assertEquals(0f, summary.conversionRate, 0.0001f)
        assertEquals(24, summary.hourlyDensity.size)
        assertTrue(summary.hourlyDensity.all { it == 0 })
        assertTrue(summary.topApps.isEmpty())
        assertTrue(summary.byPackage.isEmpty())
    }

    @Test
    fun analyze_matchesBinarySearchWindowBoundaries() {
        val tBase = dayStart + 10 * 3_600_000L // 10:00 UTC
        val rows = listOf(
            // Same timestamp as notification -> NOT matched (must be >= t_notif + 1L)
            notif(tBase, "com.chat.a"),
            resume(tBase, "com.chat.a"),
            // Exact +60_000L -> matched
            notif(tBase + 100_000L, "com.chat.a"),
            resume(tBase + 160_000L, "com.chat.a"),
            // +60_001L -> NOT matched
            notif(tBase + 300_000L, "com.chat.a"),
            resume(tBase + 360_001L, "com.chat.a"),
            // Different package opened -> NOT matched
            notif(tBase + 500_000L, "com.mail.b"),
            resume(tBase + 505_000L, "com.other.c")
        )

        val summary = NotificationAnalyzer.analyze(
            dayRows = rows,
            dayStartMs = dayStart,
            dayEndMs = dayEnd,
            labelResolver = { pkg -> "Label:$pkg" },
            zoneId = zone
        )

        assertEquals(4, summary.totalReceived)
        assertEquals(1, summary.totalOpenedWithin60s)
        assertEquals(0.25f, summary.conversionRate, 0.0001f)
        assertEquals(4, summary.hourlyDensity[10])

        val chatStats = summary.byPackage["com.chat.a"]!!
        assertEquals("Label:com.chat.a", chatStats.label)
        assertEquals(3, chatStats.receivedCount)
        assertEquals(1, chatStats.openedWithin60sCount)
        assertEquals(60_000L, chatStats.avgOpenDelayMs)
        assertEquals(1f / 3f, chatStats.conversionRate, 0.0001f)

        val mailStats = summary.byPackage["com.mail.b"]!!
        assertEquals(1, mailStats.receivedCount)
        assertEquals(0, mailStats.openedWithin60sCount)
        assertEquals(0L, mailStats.avgOpenDelayMs)
    }

    @Test
    fun analyze_handlesUnsortedRowsAndCrossMidnightOpen() {
        val tLate = dayEnd - 20_000L // 23:59:40 UTC
        val tAfterMidnight = dayEnd + 15_000L // 00:00:15 next day (still within +60s)
        val rows = listOf(
            // Unsorted input
            resume(tAfterMidnight, "com.msg"),
            notif(dayStart - 5_000L, "com.msg"), // Before dayStart -> ignored
            notif(dayEnd, "com.msg"), // At dayEnd (exclusive) -> ignored
            notif(tLate, "com.msg"),
            notif(dayStart + 2 * 3_600_000L, "com.news"),
            notif(dayStart + 2 * 3_600_000L + 5_000L, "com.news"),
            resume(dayStart + 2 * 3_600_000L + 15_000L, "com.news"),
            notif(dayStart + 3 * 3_600_000L, null) // Null pkg -> ignored
        )

        val summary = NotificationAnalyzer.analyze(
            dayRows = rows,
            dayStartMs = dayStart,
            dayEndMs = dayEnd,
            labelResolver = { it },
            zoneId = zone
        )

        assertEquals(3, summary.totalReceived)
        assertEquals(2, summary.totalOpenedWithin60s)
        assertEquals(2, summary.hourlyDensity[2])
        assertEquals(1, summary.hourlyDensity[23])
        assertEquals(listOf("com.news", "com.msg"), summary.topApps.map { it.pkgName })
        assertEquals(35_000L, summary.byPackage["com.msg"]!!.avgOpenDelayMs)
        assertEquals(10_000L, summary.byPackage["com.news"]!!.avgOpenDelayMs)
    }
}
