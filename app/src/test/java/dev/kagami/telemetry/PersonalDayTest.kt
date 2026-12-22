package dev.kagami.telemetry

import dev.kagami.telemetry.data.db.*
import dev.kagami.telemetry.data.music.ListeningLibrary
import dev.kagami.telemetry.data.prefs.KagamiSettings
import dev.kagami.telemetry.geo.*
import dev.kagami.telemetry.ui.home.*
import dev.kagami.telemetry.ui.profile.profileRange
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class PersonalDayTest {
    private val minute = 60_000L
    private val midnight = Instant.parse("2026-12-22T00:00:00Z").toEpochMilli()
    private val wake = midnight - 280 * minute
    private val bedtime = wake - 462 * minute
    private val now = midnight + 136 * minute
    private val payload =
        """{"schema":"vespian-sleep-v1","nights":[
        {"sleep_start_ms":$bedtime,"sleep_end_ms":$wake,"minutes_asleep":450}],
        "naps":[{"start_ms":$midnight,"end_ms":$now}]}"""

    @Test
    fun vespianSeparatesActualSleepFromElapsedTimeAndIgnoresNaps() {
        val sleep = bridgeSleep(payload, now)!!
        assertEquals(450 * minute, sleep.asleep)
        assertEquals(416 * minute, now - sleep.end)
        assertNull(bridgeSleep("broken", now))
        assertNull(bridgeSleep(payload, now + 2 * 86400000L))
        assertNull(bridgeSleep(payload, wake - 1))
        assertNull(lastSleep(emptyList(), midnight, now, KagamiSettings(), payload))
    }

    @Test
    fun manualEntryOverridesImportedSleepWithoutRewritingHistory() {
        val manual =
            KagamiSettings(
                vespianBridgeEnabled = true,
                manualSleepStart = bedtime,
                manualSleepEnd = wake + minute,
            )
        assertEquals(wake + minute, lastSleep(emptyList(), midnight, now, manual, payload)?.end)
        assertNull(lastSleep(emptyList(), midnight, now + 2 * 86400000L, manual, payload))
    }

    @Test
    fun calendarRolloverKeepsEveningWakeAndClipsApps() {
        val rows =
            listOf(
                DayTimelineEventRow(bedtime, EventKind.SCREEN_INTERACTIVE, null, null, null),
                DayTimelineEventRow(wake, EventKind.KEYGUARD_HIDDEN, null, null, null),
                DayTimelineEventRow(
                    wake + minute,
                    EventKind.ACTIVITY_PAUSED,
                    1,
                    "org.app.alpha",
                    3 * minute,
                ),
                DayTimelineEventRow(midnight - minute, EventKind.STEP_DELTA, null, null, 88),
                DayTimelineEventRow(
                    midnight + minute,
                    EventKind.ACTIVITY_PAUSED,
                    2,
                    "org.app.beta",
                    3 * minute,
                ),
            )
        val sleep = lastSleep(rows, midnight, now, KagamiSettings(), null)
        assertEquals(wake, sleep?.end)
        val day = personalDay(sleep, wake, now, rows, emptyMap(), false)
        assertEquals(4 * minute, day.screenMs)
        assertEquals(4 * minute, day.screen.sum())
        assertEquals(88L, day.movement.sum())
        assertEquals(1, day.unlocks)
        assertEquals("org.app.beta", day.apps.first().pkgName)
    }

    @Test
    fun newSleepMayStartBeforeEightInTheEveningAndEndAfterMidnight() {
        val events =
            listOf(-32L, -24L, -6L, 1L).map { hour ->
                DayTimelineEventRow(
                    midnight + hour * 3600000,
                    EventKind.SCREEN_INTERACTIVE,
                    null,
                    null,
                    null,
                )
            }
        val result = lastSleep(events, midnight, now, KagamiSettings(), null)
        assertEquals(midnight + 3600000L, result?.end)
        assertEquals(7 * 3600000L, result?.asleep)
    }

    @Test
    fun noTopEightLimit() {
        val rows =
            List(12) { i ->
                DayTimelineEventRow(
                    midnight + i * minute,
                    EventKind.ACTIVITY_PAUSED,
                    i.toLong(),
                    "org.app.p$i",
                    minute,
                )
            }
        assertEquals(12, personalDay(null, wake, now, rows, emptyMap(), false).apps.size)
    }

    @Test
    fun locationDoesNotAssumeAwayOnMobile() {
        val home = GeoLiveStatus(currentZoneId = ZONE_ID_HOME, lastFixTsMs = now)
        assertEquals("Дома", currentPlace(home, false, now))
        assertNull(currentPlace(home, false, now + 16 * minute))
        assertNull(currentPlace(GeoLiveStatus(), false, now))
        assertEquals("Дома", currentPlace(GeoLiveStatus(), true, now))
    }

    @Test
    fun profileWindowsExcludeOlderDaysAndKeepRealBuckets() {
        val end = LocalDate.of(2026, 12, 22)
        val days =
            List(15) { i ->
                DailySummaryEntity(
                    dayKey = end.minusDays(i.toLong()).toString(),
                    tzOffsetMin = 0,
                    screenTimeMs = if (i < 7) minute else 3 * minute,
                )
            }
        val library = ListeningLibrary(emptyList(), 0, 0, 0, 0)
        val report = profileRange(7, end, ZoneOffset.UTC, days, emptyList(), library)
        assertEquals(minute, report.portrait.attention.avgScreenTimeMs)
        assertEquals(3 * minute, report.previous)
        assertEquals(7, report.steps.size)
        assertNull(profileRange(30, end, ZoneOffset.UTC, days, emptyList(), library).previous)
    }
}
