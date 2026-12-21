package dev.kagami.telemetry

import android.os.BatteryManager
import dev.kagami.telemetry.collector.ChargingSessionAnalyzer
import dev.kagami.telemetry.collector.ChargingTransitionMeta
import dev.kagami.telemetry.collector.DeviceSnapshotMeta
import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventKind
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class ChargingSessionAnalyzerTest {

    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val zone = ZoneOffset.UTC
    private val dayStart = LocalDate.of(2026, 5, 10).atStartOfDay(zone).toInstant().toEpochMilli()
    private val dayEnd = LocalDate.of(2026, 5, 11).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun transitionRow(
        tsMs: Long,
        state: String,
        bat: Int,
        chg: String,
        tmp: Int = 310,
        watts: Int? = null,
        chgUah: Long? = null,
        health: Int? = BatteryManager.BATTERY_HEALTH_GOOD
    ): DayTimelineEventRow {
        val meta = ChargingTransitionMeta(
            state = state,
            batteryPct = bat,
            chargeState = chg,
            tempDeciC = tmp,
            wattsDeci = watts,
            voltageMv = 4200,
            chargeCounterUah = chgUah,
            batteryHealth = health
        )
        return DayTimelineEventRow(
            tsMs = tsMs,
            kind = EventKind.CHARGING_TRANSITION,
            pkgId = null,
            pkgName = null,
            valInt = bat.toLong(),
            metaJson = json.encodeToString(meta)
        )
    }

    private fun snapshotRow(
        tsMs: Long,
        bat: Int,
        chg: String,
        tmp: Int = 320,
        watts: Int? = null,
        chgUah: Long? = null,
        health: Int? = BatteryManager.BATTERY_HEALTH_GOOD
    ): DayTimelineEventRow {
        val meta = DeviceSnapshotMeta(
            batteryPct = bat,
            chargeState = chg,
            tempDeciC = tmp,
            ringerMode = "normal",
            powerSave = false,
            brightness = 120,
            networkType = "wifi",
            vpnActive = false,
            audioOutput = "speaker",
            batteryWattsDeci = watts,
            chargeCounterUah = chgUah,
            batteryHealth = health
        )
        return DayTimelineEventRow(
            tsMs = tsMs,
            kind = EventKind.DEVICE_SNAPSHOT,
            pkgId = null,
            pkgName = null,
            valInt = bat.toLong(),
            metaJson = json.encodeToString(meta)
        )
    }

    private fun pausedRow(endTsMs: Long, pkg: String, durationMs: Long): DayTimelineEventRow =
        DayTimelineEventRow(
            tsMs = endTsMs,
            kind = EventKind.ACTIVITY_PAUSED,
            pkgId = 1L,
            pkgName = pkg,
            valInt = durationMs,
            metaJson = null
        )

    @Test
    fun analyze_reconstructsSessionsAndSotBetweenUnplugAndPlug() {
        val s1Start = dayStart + 1 * 3_600_000L // 01:00
        val s1End = dayStart + 2 * 3_600_000L   // 02:00
        val s2Start = dayStart + 8 * 3_600_000L // 08:00
        val s2End = dayStart + 9 * 3_600_000L   // 09:00
        val nowMs = dayStart + 12 * 3_600_000L  // 12:00

        val rows = listOf(
            transitionRow(s1Start, "connected", bat = 20, chg = "ac", tmp = 300, watts = 180, chgUah = 1_000_000L),
            snapshotRow(s1Start + 1_800_000L, bat = 55, chg = "ac", tmp = 365, watts = 220, chgUah = 2_500_000L),
            transitionRow(s1End, "disconnected", bat = 90, chg = "none", tmp = 340, watts = null, chgUah = 4_200_000L),
            // SOT between 02:00 unplug and 08:00 plug: 45m real app + 10m launcher (noise)
            pausedRow(dayStart + 4 * 3_600_000L, "com.browser.app", 45 * 60_000L),
            pausedRow(dayStart + 5 * 3_600_000L, "com.oppo.launcher", 10 * 60_000L),
            transitionRow(s2Start, "connected", bat = 65, chg = "usb", tmp = 290, watts = 50, chgUah = 3_000_000L),
            transitionRow(s2End, "disconnected", bat = 80, chg = "none", tmp = 310, watts = null, chgUah = 3_750_000L),
            // SOT after 09:00 unplug up to 12:00 nowMs: 20m app
            pausedRow(dayStart + 10 * 3_600_000L, "com.music.app", 20 * 60_000L)
        )

        val summary = ChargingSessionAnalyzer.analyze(
            rows = rows,
            dayStartMs = dayStart,
            dayEndMs = dayEnd,
            nowMs = nowMs
        )

        assertFalse(summary.isCurrentlyCharging)
        assertEquals(2, summary.sessions.size)
        assertEquals(2 * 3_600_000L, summary.totalChargeMs)
        assertEquals(s2End, summary.lastUnplugMs)
        assertEquals(20 * 60_000L, summary.currentSotSinceUnplugMs)
        assertEquals(80, summary.currentBatteryPct)
        assertEquals(22.0f, summary.peakChargeWatts!!, 0.01f)
        assertEquals(36.5f, summary.peakTempC!!, 0.01f)
        assertEquals("Хорошее", summary.batteryHealthLabel)

        val first = summary.sessions[0]
        assertEquals(20, first.startPct)
        assertEquals(90, first.endPct)
        assertEquals("ac", first.chargeType)
        assertEquals(20.0f, first.avgWatts!!, 0.01f)
        assertEquals(22.0f, first.peakWatts!!, 0.01f)
        assertEquals(3200, first.chargedMah)
        assertEquals(0L, first.sotSincePrevUnplugMs)
        assertNull(first.drainPctSincePrevUnplug)

        val second = summary.sessions[1]
        assertEquals(65, second.startPct)
        assertEquals(80, second.endPct)
        assertEquals("usb", second.chargeType)
        assertEquals(750, second.chargedMah)
        assertEquals(45 * 60_000L, second.sotSincePrevUnplugMs)
        assertEquals(25, second.drainPctSincePrevUnplug)
    }

    @Test
    fun analyze_handlesCrossMidnightSessionAndOngoingCharge() {
        val beforeMidnight = dayStart - 30 * 60_000L // 23:30 prev day
        val afterMidnightUnplug = dayStart + 45 * 60_000L // 00:45 current day
        val ongoingStart = dayStart + 14 * 3_600_000L // 14:00
        val nowMs = dayStart + 14 * 3_600_000L + 15 * 60_000L // 14:15

        val rows = listOf(
            snapshotRow(beforeMidnight, bat = 30, chg = "wireless", tmp = 315, watts = 150),
            transitionRow(afterMidnightUnplug, "disconnected", bat = 85, chg = "none", tmp = 330),
            transitionRow(ongoingStart, "connected", bat = 50, chg = "ac", tmp = 305, watts = 300)
        )

        val summary = ChargingSessionAnalyzer.analyze(
            rows = rows,
            dayStartMs = dayStart,
            dayEndMs = dayEnd,
            nowMs = nowMs
        )

        assertTrue(summary.isCurrentlyCharging)
        assertEquals(2, summary.sessions.size)
        // Cross-midnight clipped to dayStart: 45m + ongoing 15m = 60m
        assertEquals(60 * 60_000L, summary.totalChargeMs)
        assertEquals(0L, summary.currentSotSinceUnplugMs)

        val crossMidnight = summary.sessions[0]
        assertEquals(beforeMidnight, crossMidnight.startMs)
        assertEquals(afterMidnightUnplug, crossMidnight.endMs)
        assertEquals(75 * 60_000L, crossMidnight.durationMs)
        assertEquals("wireless", crossMidnight.chargeType)

        val ongoing = summary.sessions[1]
        assertEquals(ongoingStart, ongoing.startMs)
        assertEquals(nowMs, ongoing.endMs)
        assertEquals(15 * 60_000L, ongoing.durationMs)
        assertEquals(35, ongoing.drainPctSincePrevUnplug)
    }
}
