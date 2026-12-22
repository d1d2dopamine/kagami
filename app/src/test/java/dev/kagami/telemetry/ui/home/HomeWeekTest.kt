package dev.kagami.telemetry.ui.home

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeWeekTest {
    @Test fun pageDoesNotMoveWhenSelectingAnyOfItsDays() {
        val today = LocalDate.of(2026, 1, 2)
        repeat(7) { index ->
            assertEquals(today, homeWeekEnd(today.minusDays(index.toLong()), today))
            assertEquals(today.minusDays(7), homeWeekEnd(today.minusDays(7L + index), today))
        }
    }

    @Test fun absentDaysDoNotCountAsZero() {
        assertNull(weekMean(listOf(null, null)))
        assertEquals(60L, weekMean(listOf(120L, null, 0L)))
    }
}
