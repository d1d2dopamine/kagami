package dev.kagami.telemetry.ui.home

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Stable seven-day pages ending today, then seven days ago, etc. */
internal fun homeWeekEnd(date: LocalDate, today: LocalDate): LocalDate {
    val distance = ChronoUnit.DAYS.between(date, today).coerceAtLeast(0)
    return today.minusDays(distance / 7 * 7)
}

internal fun weekMean(durations: List<Long?>): Long? {
    val recorded = durations.filterNotNull()
    return if (recorded.isEmpty()) null else recorded.sum() / recorded.size
}
