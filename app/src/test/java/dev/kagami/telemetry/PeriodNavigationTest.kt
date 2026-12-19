package dev.kagami.telemetry

import dev.kagami.telemetry.ui.components.dateFromPicker
import dev.kagami.telemetry.ui.components.periodLabel
import dev.kagami.telemetry.ui.components.pickerMillis
import dev.kagami.telemetry.ui.components.shiftPeriod
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PeriodNavigationTest {
    private val today = LocalDate.of(2026, 12, 19)

    @Test fun previousPeriodEndsJustBeforeTheCurrentOneStarts() {
        val end = LocalDate.of(2024, 3, 1)
        assertEquals(LocalDate.of(2024, 2, 29), shiftPeriod(end, -1, today))
        assertEquals(LocalDate.of(2024, 2, 23), shiftPeriod(end, -7, today))
        assertEquals(LocalDate.of(2024, 1, 31), shiftPeriod(end, -30, today))
        assertEquals(end, shiftPeriod(shiftPeriod(end, -30, today), 30, today))
    }

    @Test fun nextPeriodStopsAtToday() {
        assertEquals(today, shiftPeriod(today.minusDays(2), 7, today))
        assertEquals(today, shiftPeriod(today, 1, today))
    }

    @Test fun labelsIncludeBothYearsAndUseInclusiveBounds() {
        val range = periodLabel(LocalDate.of(2026, 1, 4), 7, today)
        assertTrue(range.startsWith("29 ") && range.contains("2025 — 4 ") && range.endsWith("2026"))
        assertTrue(periodLabel(today, 7, today).startsWith("13 — 19 "))
        assertTrue(periodLabel(today, 1, today).startsWith("сегодня"))
        assertTrue(periodLabel(today.minusDays(1), 1, today).startsWith("вчера"))
    }

    @Test fun pickerRepresentsACalendarDayAtUtcMidnight() {
        val midnight = Instant.parse("2026-12-19T00:00:00Z").toEpochMilli()
        assertEquals(midnight, pickerMillis(today))
        assertEquals(today, dateFromPicker(midnight))
    }
}
