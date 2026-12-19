package dev.kagami.telemetry

import dev.kagami.telemetry.collector.AppDeepDiveAnalyzer
import dev.kagami.telemetry.collector.DayEnvironmentAnalyzer
import dev.kagami.telemetry.collector.DeviceSnapshotMeta
import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.music.LibraryTrack
import dev.kagami.telemetry.data.music.ListeningLibrary
import dev.kagami.telemetry.data.music.ListeningSession
import dev.kagami.telemetry.data.music.TrackOrder
import dev.kagami.telemetry.data.music.rankArtists
import dev.kagami.telemetry.ui.components.TelemetryFormatters
import dev.kagami.telemetry.ui.home.DayExtraTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class V010AnalyticsTest {

    @Test
    fun appDeepDiveMergesShortGapsAndSplitsHours() {
        val zone = ZoneOffset.UTC
        val day = LocalDate.of(2026, 6, 10)
        val dayStart = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

        // Session 1: 01:55 -> 02:05 (10 min crossing hour boundary 01 -> 02, night hours)
        val seg1End = dayStart + 2 * 3_600_000L + 5 * 60_000L
        // Tiny 3s interruption then 2 min more at 02:05:03 -> 02:07:03 (merged into session 1)
        val seg2End = seg1End + 3_000L + 2 * 60_000L
        // Session 2: 14:00 -> 14:30 (30 min daytime)
        val seg3End = dayStart + 14 * 3_600_000L + 30 * 60_000L

        val rows = listOf(
            DayTimelineEventRow(seg1End, EventKind.ACTIVITY_PAUSED, 1L, "com.example.reader", 10 * 60_000L, null),
            DayTimelineEventRow(seg2End, EventKind.ACTIVITY_PAUSED, 1L, "com.example.reader", 2 * 60_000L, null),
            DayTimelineEventRow(seg3End, EventKind.ACTIVITY_PAUSED, 1L, "com.example.reader", 30 * 60_000L, null),
            // Different package ignored
            DayTimelineEventRow(seg3End, EventKind.ACTIVITY_PAUSED, 2L, "com.example.other", 15 * 60_000L, null)
        )

        val dive = AppDeepDiveAnalyzer.analyze(
            pkgName = "com.example.reader",
            label = "Reader",
            dayRows = rows,
            dayStartMs = dayStart,
            dayEndMs = dayEnd,
            totalDayScreenMs = 84 * 60_000L,
            zoneId = zone
        )

        assertEquals(42 * 60_000L, dive.totalMs)
        assertEquals(50, dive.shareOfDayPct)
        assertEquals(2, dive.entriesCount) // seg1 + seg2 merged into 1 session
        assertEquals(30 * 60_000L, dive.longestSessionMs)
        assertEquals(5 * 60_000L, dive.hourlyMs[1])
        assertEquals(7 * 60_000L, dive.hourlyMs[2])
        assertEquals(30 * 60_000L, dive.hourlyMs[14])
        assertEquals(14, dive.peakHour)
        assertEquals(12 * 60_000L, dive.nightMs)
        assertEquals(29, dive.nightSharePct)
    }

    @Test
    fun dayEnvironmentAggregatesLuxWattsTrafficAndHz() {
        val zone = ZoneOffset.UTC
        val day = LocalDate.of(2026, 6, 10)
        val base = day.atStartOfDay(zone).toInstant().toEpochMilli()

        val snap1 = DeviceSnapshotMeta(
            batteryPct = 40, chargeState = "ac", tempDeciC = 340, ringerMode = "normal",
            powerSave = false, brightness = 1000, networkType = "wifi", vpnActive = false,
            audioOutput = "bluetooth", audioDetail = "bt_a2dp", mediaVolumePct = 65,
            ambientLux = 20, batteryWattsDeci = 450, batteryCycleCount = 112,
            displayRefreshHz = 120, dayWifiMb = 120, dayCellMb = 15, dndActive = true
        )
        val snap2 = DeviceSnapshotMeta(
            batteryPct = 85, chargeState = "none", tempDeciC = 365, ringerMode = "vibrate",
            powerSave = false, brightness = 2400, networkType = "wifi", vpnActive = false,
            audioOutput = "speaker", audioDetail = "speaker", mediaVolumePct = 40,
            ambientLux = 420, batteryWattsDeci = 32, batteryCycleCount = 112,
            displayRefreshHz = 60, dayWifiMb = 310, dayCellMb = 25, dndActive = false
        )

        val env = DayEnvironmentAnalyzer.analyze(
            snapshots = listOf(
                (base + 8 * 3_600_000L) to snap1,
                (base + 14 * 3_600_000L) to snap2
            ),
            extra = DayExtraTelemetry(landscapeMinutes = 18, notificationPulses = 24),
            zoneId = zone
        )

        assertTrue(env.hasAnyData)
        assertEquals(2, env.sampleCount)
        assertEquals(20, env.minLux)
        assertEquals(420, env.maxLux)
        assertEquals(220, env.avgLux)
        assertEquals(20, env.luxHourlyAvg[8])
        assertEquals(420, env.luxHourlyAvg[14])
        assertNull(env.luxHourlyAvg[3])
        assertEquals(45.0, env.peakChargeWatts ?: 0.0, 0.01)
        assertEquals(3.2, env.avgDischargeWatts ?: 0.0, 0.01)
        assertEquals(112, env.batteryCycleCount)
        assertEquals(36.5, env.maxTempC ?: 0.0, 0.01)
        assertEquals(listOf(60, 120), env.refreshRatesHz)
        assertEquals(310, env.dayWifiMb)
        assertEquals(25, env.dayCellMb)
        assertEquals(335, env.totalTrafficMb)
        assertEquals(1, env.dndSamples)
        assertEquals(18, env.landscapeMinutes)
        assertEquals(24, env.notificationPulses)
    }

    @Test
    fun musicVolumeProfileAndLoudestOrderingWork() {
        val zone = ZoneOffset.UTC
        val day = LocalDate.of(2026, 6, 10)
        val base = day.atStartOfDay(zone).toInstant().toEpochMilli()

        val quietTrack = LibraryTrack(
            key = "p:a:quiet",
            title = "Quiet Song",
            artist = "Artist Alpha",
            player = "Player",
            liked = false,
            sessions = listOf(
                ListeningSession(
                    endMs = base + 1 * 3_600_000L, // 01:00 (night)
                    durationMs = 180_000L,
                    startedHere = true,
                    volumePct = 30,
                    volumePeakPct = 35,
                    audioOut = "speaker"
                )
            )
        )
        val loudTrack = LibraryTrack(
            key = "p:b:loud",
            title = "Loud Song",
            artist = "Artist Beta",
            player = "Player",
            liked = true,
            sessions = listOf(
                ListeningSession(
                    endMs = base + 15 * 3_600_000L, // 15:00 (day)
                    durationMs = 180_000L,
                    startedHere = true,
                    volumePct = 80,
                    volumePeakPct = 92,
                    audioOut = "bluetooth"
                )
            )
        )

        val lib = ListeningLibrary(
            tracks = listOf(quietTrack, loudTrack),
            totalMs = 360_000L,
            unidentified = 0,
            archiveErrors = 0,
            activeDays = 1
        )

        val loudest = lib.select(TrackOrder.LOUDEST, "")
        assertEquals("Loud Song", loudest.first().title)

        val artists = rankArtists(lib.tracks, TrackOrder.LOUDEST)
        assertEquals("Artist Beta", artists.first().name)

        val vol = lib.volumeProfile(zone)
        assertTrue(vol.hasData)
        assertNotNull(vol.avgPct)
        assertEquals(55, vol.avgPct)
        assertEquals(92, vol.peakPct)
        assertEquals(80, vol.headphonesAvgPct)
        assertEquals(30, vol.speakerAvgPct)
        assertEquals(80, vol.dayAvgPct)
        assertEquals(30, vol.nightAvgPct)
    }

    @Test
    fun baselineHintIsHumanReadableForTodayAndPastDays() {
        val h = 3_600_000L
        val m = 60_000L
        // Unfinished today at 03:45 AM with 20m screen time vs 5h30m average: calm reference, NOT "-5ч 10м"
        assertEquals("обычно 5ч 30м", TelemetryFormatters.formatBaselineHint(20 * m, 5 * h + 30 * m, isToday = true))
        // Today already above daily average
        assertEquals("+45м выше обычного", TelemetryFormatters.formatBaselineHint(6 * h + 15 * m, 5 * h + 30 * m, isToday = true))
        // Finished past day
        assertEquals("−1ч 30м от обычного", TelemetryFormatters.formatBaselineHint(4 * h, 5 * h + 30 * m, isToday = false))
        assertEquals("+1ч к обычному", TelemetryFormatters.formatBaselineHint(6 * h + 30 * m, 5 * h + 30 * m, isToday = false))
        assertEquals("как обычно", TelemetryFormatters.formatBaselineHint(5 * h + 25 * m, 5 * h + 30 * m, isToday = false))
    }
}
