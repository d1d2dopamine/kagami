package dev.kagami.telemetry

import androidx.work.WorkInfo
import dev.kagami.telemetry.collector.BssidHasher
import dev.kagami.telemetry.bridge.VespianBridgeClient
import dev.kagami.telemetry.collector.DeviceSnapshotCollector
import dev.kagami.telemetry.collector.DeviceSnapshotMeta
import dev.kagami.telemetry.collector.HomePresenceAnalyzer
import dev.kagami.telemetry.collector.MediaSessionAccumulator
import dev.kagami.telemetry.collector.MediaSessionMeta
import dev.kagami.telemetry.collector.MediaTrackKey
import dev.kagami.telemetry.collector.PresenceState
import dev.kagami.telemetry.collector.ScrollBehaviorAnalyzer
import dev.kagami.telemetry.collector.StepCounterReader
import dev.kagami.telemetry.collector.SummaryAggregator
import dev.kagami.telemetry.collector.UsageEventsCollector
import dev.kagami.telemetry.data.db.DailySummaryEntity
import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventEntity
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.HourlySummaryEntity
import dev.kagami.telemetry.data.db.PackageEntity
import dev.kagami.telemetry.data.export.BackupManifestDto
import dev.kagami.telemetry.data.export.ExportDateRangeDto
import dev.kagami.telemetry.data.export.ExportMediaTrackDto
import dev.kagami.telemetry.data.export.MediaTrackExporter
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.diagnostics.BackgroundDiagnosticsReader
import dev.kagami.telemetry.diagnostics.OemFamily
import dev.kagami.telemetry.diagnostics.OemProfileDetector
import dev.kagami.telemetry.sync.LanAddressGuard
import dev.kagami.telemetry.sync.LanSyncClient
import dev.kagami.telemetry.ui.components.TelemetryFormatters
import dev.kagami.telemetry.ui.theme.KagamiPalettes
import dev.kagami.telemetry.ui.theme.kagamiPaletteSpec
import dev.kagami.telemetry.update.UpdateAsset
import dev.kagami.telemetry.update.UpdateLogic
import dev.kagami.telemetry.worker.ColdArchiveWorker
import dev.kagami.telemetry.worker.KagamiWorkScheduler
import java.util.Base64
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class TelemetryCoreTest {

    @Test
    fun normalizeBssid_rejectsInvalidAndNormalizesValidMac() {
        assertNull(BssidHasher.normalizeBssid(null))
        assertNull(BssidHasher.normalizeBssid(""))
        assertNull(BssidHasher.normalizeBssid("   "))
        assertNull(BssidHasher.normalizeBssid("02:00:00:00:00:00"))
        assertNull(BssidHasher.normalizeBssid("00:00:00:00:00:00"))
        assertNull(BssidHasher.normalizeBssid("ff:ff:ff:ff:ff:ff"))
        assertNull(BssidHasher.normalizeBssid("not-a-bssid"))
        assertEquals("aa:bb:cc:dd:ee:ff", BssidHasher.normalizeBssid("  AA:BB:CC:DD:EE:FF  "))
    }

    @Test
    fun hashWithSalt_isDeterministic16HexCharsAndSensitiveToSaltOrBssid() {
        val h1a = BssidHasher.hashWithSalt("aa:bb:cc:dd:ee:ff", "salt-one")
        val h1b = BssidHasher.hashWithSalt("aa:bb:cc:dd:ee:ff", "salt-one")
        val hDiffSalt = BssidHasher.hashWithSalt("aa:bb:cc:dd:ee:ff", "salt-two")
        val hDiffVal = BssidHasher.hashWithSalt("gw=192.168.1.1|dns=1.1.1.1", "salt-one")

        assertEquals(h1a, h1b)
        assertEquals(16, h1a.length)
        assertTrue(h1a.matches(Regex("^[0-9a-f]{16}$")))
        assertNotEquals(h1a, hDiffSalt)
        assertNotEquals(h1a, hDiffVal)
    }

    @Test
    fun computeStepDelta_handlesBaselineNormalRebootAndBootTimeChange() {
        val baseline = StepCounterReader.computeStepDelta(0L, false, 5_432L)
        assertEquals(0L, baseline.delta)
        assertTrue(baseline.isBaseline)

        val normal = StepCounterReader.computeStepDelta(5_432L, true, 6_100L)
        assertEquals(668L, normal.delta)
        assertFalse(normal.rebootDetected)

        val rebootLower = StepCounterReader.computeStepDelta(6_100L, true, 240L)
        assertEquals(240L, rebootLower.delta)
        assertTrue(rebootLower.rebootDetected)

        // Even if user walked more steps after reboot than before, bootTimeChanged catches it!
        val rebootHigher = StepCounterReader.computeStepDelta(500L, true, 900L, bootTimeChanged = true)
        assertEquals(900L, rebootHigher.delta)
        assertTrue(rebootHigher.rebootDetected)
    }

    @Test
    fun resolveStepAttributionTimestamp_keepsOvernightZeroActivityOnPreviousDay() {
        val zone = ZoneOffset.UTC
        val prevEvening = 1_700_000_000_000L // 2023-11-14T22:13:20Z
        val earlyNextMorning = prevEvening + 4L * 60L * 60L * 1000L // 2023-11-15T02:13:20Z

        val attributed = StepCounterReader.resolveStepAttributionTimestamp(
            prevTsMs = prevEvening,
            nowMs = earlyNextMorning,
            screenOnsSinceMidnight = 0,
            zoneId = zone
        )
        assertTrue("Overnight untouched step burst should stay on previous day", attributed < earlyNextMorning)

        val touched = StepCounterReader.resolveStepAttributionTimestamp(
            prevTsMs = prevEvening,
            nowMs = earlyNextMorning,
            screenOnsSinceMidnight = 2,
            zoneId = zone
        )
        assertEquals(earlyNextMorning, touched)
    }

    @Test
    fun computeQueryWindowStart_respectsBackfillOverlapAndMaxClamp() {
        val hourMs = 60L * 60L * 1000L
        val dayMs = 24L * hourMs
        val nowMs = 30L * dayMs

        assertEquals(
            nowMs - 72L * hourMs,
            UsageEventsCollector.computeQueryWindowStart(lastSyncedTs = 0L, nowMs = nowMs)
        )

        val recentSync = nowMs - 3L * hourMs
        assertEquals(
            recentSync - 1_000L,
            UsageEventsCollector.computeQueryWindowStart(lastSyncedTs = recentSync, nowMs = nowMs)
        )

        val veryOldSync = nowMs - 25L * dayMs
        assertEquals(
            nowMs - 14L * dayMs,
            UsageEventsCollector.computeQueryWindowStart(lastSyncedTs = veryOldSync, nowMs = nowMs)
        )
    }

    @Test
    fun isSystemNoisePackage_filtersLaunchersAndSystemUi() {
        assertTrue(UsageEventsCollector.isSystemNoisePackage("com.android.systemui"))
        assertTrue(UsageEventsCollector.isSystemNoisePackage("com.oppo.launcher"))
        assertTrue(UsageEventsCollector.isSystemNoisePackage("dev.kagami.telemetry"))
        assertFalse(UsageEventsCollector.isSystemNoisePackage("org.telegram.messenger"))
        assertFalse(UsageEventsCollector.isSystemNoisePackage("com.google.android.youtube"))
    }

    @Test
    fun buildHourlyRhythm_splitsCrossHourSessionsAndExcludesSystemNoise() {
        val hourMs = 60L * 60L * 1000L
        val minMs = 60L * 1000L
        val dayStart = 1_700_000_000_000L

        val rows = listOf(
            DayTimelineEventRow(
                tsMs = dayStart + 10L * hourMs + 15L * minMs,
                kind = EventKind.ACTIVITY_PAUSED,
                pkgId = 1L,
                pkgName = "org.telegram.messenger",
                valInt = 25L * minMs
            ),
            DayTimelineEventRow(
                tsMs = dayStart + 10L * hourMs + 20L * minMs,
                kind = EventKind.ACTIVITY_PAUSED,
                pkgId = 2L,
                pkgName = "com.oppo.launcher",
                valInt = 10L * minMs
            ),
            DayTimelineEventRow(
                tsMs = dayStart + 10L * hourMs + 5L * minMs,
                kind = EventKind.KEYGUARD_HIDDEN,
                pkgId = null,
                pkgName = null,
                valInt = null
            ),
            DayTimelineEventRow(
                tsMs = dayStart + 10L * hourMs + 20L * minMs,
                kind = EventKind.STEP_DELTA,
                pkgId = null,
                pkgName = null,
                valInt = 350L
            )
        )

        val buckets = TelemetryRepository.buildHourlyRhythm(rows, dayStart)
        assertEquals(24, buckets.size)
        assertEquals(10, buckets[9].activeMinutes)
        assertEquals(15, buckets[10].activeMinutes) // launcher's 10m excluded
        assertEquals(1, buckets[10].unlocks)
        assertEquals(350, buckets[10].steps)
    }

    @Test
    fun estimateSleepWindow_detectsOvernightSleepAcrossBriefMidnightCheck() {
        val hourMs = 60L * 60L * 1000L
        val minMs = 60L * 1000L
        val dayStart = 1_700_006_400_000L // midnight
        val dayEnd = dayStart + 24L * hourMs

        val rows = listOf(
            // Last evening activity at 00:30
            DayTimelineEventRow(dayStart + 30L * minMs, EventKind.SCREEN_INTERACTIVE, null, null, null),
            // Brief 1-minute clock check at 03:30
            DayTimelineEventRow(dayStart + 3L * hourMs + 30L * minMs, EventKind.SCREEN_INTERACTIVE, null, null, null),
            // Morning wake at 08:30
            DayTimelineEventRow(dayStart + 8L * hourMs + 30L * minMs, EventKind.SCREEN_INTERACTIVE, null, null, null),
            DayTimelineEventRow(dayStart + 8L * hourMs + 31L * minMs, EventKind.KEYGUARD_HIDDEN, null, null, null)
        )

        val sleep = SummaryAggregator.estimateSleepWindow(rows, dayStart, dayEnd)
        assertNotNull(sleep)
        assertEquals(dayStart + 30L * minMs, sleep!!.startMs)
        assertEquals(dayStart + 8L * hourMs + 30L * minMs, sleep.endMs)
        assertEquals(8L * hourMs, sleep.durationMs)
        assertEquals(1, sleep.nightChecksCount) // only the brief 03:30 check inside the sleep window
    }

    @Test
    fun detectFrom_andPalettes_andDecoders_areValid() {
        val realmeCn = OemProfileDetector.detectFrom("realme", "realme", "RMX3706", "RMX3706_16.0.5(CN01)", "16", 36)
        assertEquals(OemFamily.COLOROS_REALME, realmeCn.family)
        assertTrue(realmeCn.isCnBuildLikely)

        assertEquals(6, KagamiPalettes.size)
        assertEquals(6, KagamiPalettes.map { it.id }.toSet().size)
        assertEquals("lane", kagamiPaletteSpec("unknown_id").id)

        assertTrue(BackgroundDiagnosticsReader.decodeWorkStopReason(WorkInfo.STOP_REASON_QUOTA).isNotBlank())
        assertTrue(BackgroundDiagnosticsReader.decodePendingJobReason(3).isNotBlank())
    }

    @Test
    fun baselineComparison_requiresAtLeastTwoPreviousDays() {
        val hourMs = 60L * 60L * 1000L
        val targetDate = LocalDate.of(2026, 5, 10)

        assertNull(SummaryAggregator.computeBaselineComparison(targetDate, emptyList()))

        val day1 = DailySummaryEntity(
            dayKey = "2026-05-08",
            tzOffsetMin = 0,
            screenTimeMs = 2L * hourMs,
            unlockCount = 20,
            steps = 4_000,
            sleepStartMs = 1_000_000L,
            sleepEndMs = 1_000_000L + 7L * hourMs
        )
        val targetDay = DailySummaryEntity(
            dayKey = targetDate.toString(),
            tzOffsetMin = 0,
            screenTimeMs = 10L * hourMs,
            unlockCount = 100,
            steps = 12_000,
            sleepStartMs = 3_000_000L,
            sleepEndMs = 3_000_000L + 5L * hourMs
        )
        val emptyDay = DailySummaryEntity(
            dayKey = "2026-05-07",
            tzOffsetMin = 0
        )

        // Only 1 active previous day (targetDate and empty day are excluded) -> null
        assertNull(
            SummaryAggregator.computeBaselineComparison(
                targetDate,
                listOf(day1, targetDay, emptyDay)
            )
        )

        val day2 = DailySummaryEntity(
            dayKey = "2026-05-09",
            tzOffsetMin = 0,
            screenTimeMs = 4L * hourMs,
            unlockCount = 40,
            steps = 6_000,
            sleepStartMs = 2_000_000L,
            sleepEndMs = 2_000_000L + 9L * hourMs
        )

        val baseline = SummaryAggregator.computeBaselineComparison(
            targetDate,
            listOf(day1, day2, targetDay, emptyDay)
        )
        assertNotNull(baseline)
        assertEquals(2, baseline!!.sampleDays)
        assertEquals(3L * hourMs, baseline.avgScreenTimeMs)
        assertEquals(5_000, baseline.avgSteps)
        assertEquals(30, baseline.avgUnlocks)
        assertEquals(8L * hourMs, baseline.avgSleepDurationMs)
        assertEquals(30L * 60_000L, baseline.screenTimeDeltaMs(3L * hourMs + 30L * 60_000L))
        assertEquals(-500, baseline.stepsDelta(4_500))
    }

    @Test
    fun weekOverview_buildsSevenDayMatrixAndAverages() {
        val hourMs = 60L * 60L * 1000L
        val minMs = 60L * 1000L
        val zone = ZoneOffset.UTC
        val endDate = LocalDate.of(2026, 5, 10)
        val day5Date = LocalDate.of(2026, 5, 8)
        val day5StartMs = day5Date.atStartOfDay(zone).toInstant().toEpochMilli()

        val dailies = listOf(
            DailySummaryEntity(
                dayKey = "2026-05-08",
                tzOffsetMin = 0,
                screenTimeMs = 60L * minMs,
                unlockCount = 10,
                appSwitchCount = 20,
                steps = 2_000,
                sleepStartMs = 1_000L,
                sleepEndMs = 1_000L + 6L * hourMs,
                notificationCount = 5
            ),
            DailySummaryEntity(
                dayKey = "2026-05-09",
                tzOffsetMin = 0,
                notificationCount = 4 // inactive day: 0 screen/unlocks/steps
            ),
            DailySummaryEntity(
                dayKey = "2026-05-10",
                tzOffsetMin = 0,
                screenTimeMs = 120L * minMs,
                unlockCount = 30,
                appSwitchCount = 40,
                steps = 4_000,
                sleepStartMs = 2_000L,
                sleepEndMs = 2_000L + 8L * hourMs,
                notificationCount = 7
            )
        )
        val hourlies = listOf(
            HourlySummaryEntity(
                hourStartMs = day5StartMs + 9L * hourMs,
                tzOffsetMin = 0,
                screenTimeMs = 20L * minMs
            ),
            HourlySummaryEntity(
                hourStartMs = day5StartMs + 21L * hourMs,
                tzOffsetMin = 0,
                screenTimeMs = 40L * minMs
            )
        )

        val overview = SummaryAggregator.buildWeekOverview(
            endDate = endDate,
            dailyEntities = dailies,
            hourlyEntities = hourlies,
            zoneId = zone
        )

        assertEquals(7, overview.days.size)
        assertEquals(LocalDate.of(2026, 5, 4), overview.days.first().date)
        assertEquals(endDate, overview.days.last().date)

        val day5 = overview.days[4]
        assertEquals(day5Date, day5.date)
        assertEquals(24, day5.hourlyActiveMs.size)
        assertEquals(20L * minMs, day5.hourlyActiveMs[9])
        assertEquals(40L * minMs, day5.hourlyActiveMs[21])
        assertEquals(0L, day5.hourlyActiveMs[0])

        assertEquals(2, overview.activeDaysCount)
        assertEquals(90L * minMs, overview.avgScreenTimeMs)
        assertEquals(20, overview.avgUnlocks)
        assertEquals(30, overview.avgSwitches)
        assertEquals(3_000, overview.avgSteps)
        assertEquals(7L * hourMs, overview.avgSleepDurationMs)
        assertEquals(16, overview.totalNotifications)
    }

    @Test
    fun homePresence_returnsNullWhenUnconfigured_andClassifiesHomeAway() {
        val hourMs = 60L * 60L * 1000L
        val minMs = 60L * 1000L
        fun meta(networkType: String, bssidHash: String?) = DeviceSnapshotMeta(
            batteryPct = 80,
            chargeState = "discharging",
            tempDeciC = 280,
            ringerMode = "normal",
            powerSave = false,
            brightness = 100,
            networkType = networkType,
            vpnActive = false,
            bssidHash = bssidHash,
            audioOutput = "speaker"
        )

        assertNull(HomePresenceAnalyzer.analyze(emptyList(), null, 0))
        assertNull(HomePresenceAnalyzer.analyze(emptyList(), "   ", 0))

        val homeHash = "home_hash_123456"
        assertEquals(PresenceState.HOME, HomePresenceAnalyzer.classifySnapshot(meta("wifi", homeHash), homeHash))
        assertEquals(PresenceState.AWAY, HomePresenceAnalyzer.classifySnapshot(meta("wifi", "other_hash"), homeHash))
        assertEquals(PresenceState.AWAY, HomePresenceAnalyzer.classifySnapshot(meta("cellular", null), homeHash))
        assertEquals(PresenceState.UNKNOWN, HomePresenceAnalyzer.classifySnapshot(meta("none", null), homeHash))

        val stayedHome = HomePresenceAnalyzer.analyze(
            snapshots = listOf(
                0L to meta("wifi", homeHash),
                hourMs to meta("wifi", homeHash)
            ),
            homeNetworkHash = homeHash,
            steps = 350
        )
        assertNotNull(stayedHome)
        assertEquals(PresenceState.HOME, stayedHome!!.currentState)
        assertEquals(2, stayedHome.homeSnapshots)
        assertEquals(0, stayedHome.awaySnapshots)
        assertEquals(0L, stayedHome.estimatedAwayMs)
        assertTrue(stayedHome.stayedHomeAllDay)
        assertEquals("дома · без выхода", stayedHome.compactLabel())

        // 5h gap between two AWAY snapshots is capped at 3h; 1h transition AWAY -> HOME adds 30m
        val mixed = HomePresenceAnalyzer.analyze(
            snapshots = listOf(
                0L to meta("cellular", null),
                5L * hourMs to meta("wifi", "cafe_wifi_hash"),
                6L * hourMs to meta("wifi", homeHash)
            ),
            homeNetworkHash = homeHash,
            steps = 1_200
        )
        assertNotNull(mixed)
        assertEquals(PresenceState.HOME, mixed!!.currentState)
        assertEquals(1, mixed.homeSnapshots)
        assertEquals(2, mixed.awaySnapshots)
        assertEquals(3L * hourMs + 30L * minMs, mixed.estimatedAwayMs)
        assertFalse(mixed.stayedHomeAllDay)
        assertEquals("дома · вне 3ч 30м", mixed.compactLabel())

        val awayNow = HomePresenceAnalyzer.analyze(
            snapshots = listOf(
                0L to meta("cellular", null),
                4L * hourMs to meta("wifi", "other_wifi")
            ),
            homeNetworkHash = homeHash,
            steps = 2_000
        )
        assertNotNull(awayNow)
        assertEquals(PresenceState.AWAY, awayNow!!.currentState)
        assertEquals(3L * hourMs, awayNow.estimatedAwayMs)
        assertEquals("вне дома · 3 ч", awayNow.compactLabel())
    }

    @Test
    fun snapshotThrottle_debouncesFrequentSnapshotsAndTriggersOnStateChange() {
        val baseTs = 1_700_000_000_000L
        val minMs = 60_000L
        val base = DeviceSnapshotMeta(
            batteryPct = 80,
            chargeState = "none",
            tempDeciC = 280,
            ringerMode = "normal",
            powerSave = false,
            brightness = 1500,
            brightnessMax = 4095,
            brightnessPct = 37,
            networkType = "wifi",
            vpnActive = false,
            bssidHash = "hash_home",
            audioOutput = "speaker"
        )

        assertTrue(DeviceSnapshotCollector.shouldPersistSnapshot(null, null, baseTs, base))
        assertFalse(
            DeviceSnapshotCollector.shouldPersistSnapshot(
                prevTsMs = baseTs,
                prevMeta = base,
                nowMs = baseTs + 11L * minMs,
                current = base
            )
        )
        assertFalse(
            DeviceSnapshotCollector.shouldPersistSnapshot(
                prevTsMs = baseTs,
                prevMeta = base,
                nowMs = baseTs + 5L * minMs,
                current = base.copy(batteryPct = 79)
            )
        )
        assertTrue(
            DeviceSnapshotCollector.shouldPersistSnapshot(
                prevTsMs = baseTs,
                prevMeta = base,
                nowMs = baseTs + 12L * minMs,
                current = base
            )
        )
        assertTrue(
            DeviceSnapshotCollector.shouldPersistSnapshot(
                prevTsMs = baseTs,
                prevMeta = base,
                nowMs = baseTs + 2L * minMs,
                current = base.copy(batteryPct = 77)
            )
        )
        assertTrue(
            DeviceSnapshotCollector.shouldPersistSnapshot(
                prevTsMs = baseTs,
                prevMeta = base,
                nowMs = baseTs + 2L * minMs,
                current = base.copy(chargeState = "ac")
            )
        )
        assertTrue(
            DeviceSnapshotCollector.shouldPersistSnapshot(
                prevTsMs = baseTs,
                prevMeta = base,
                nowMs = baseTs + 2L * minMs,
                current = base.copy(networkType = "cellular")
            )
        )
        assertTrue(
            DeviceSnapshotCollector.shouldPersistSnapshot(
                prevTsMs = baseTs,
                prevMeta = base,
                nowMs = baseTs + 2L * minMs,
                current = base.copy(vpnActive = true)
            )
        )
        assertTrue(
            DeviceSnapshotCollector.shouldPersistSnapshot(
                prevTsMs = baseTs,
                prevMeta = base,
                nowMs = baseTs + 2L * minMs,
                current = base.copy(bssidHash = "hash_other")
            )
        )
        assertTrue(
            DeviceSnapshotCollector.shouldPersistSnapshot(
                prevTsMs = baseTs,
                prevMeta = base,
                nowMs = baseTs + 2L * minMs,
                current = base.copy(audioOutput = "bluetooth")
            )
        )
        assertFalse(
            DeviceSnapshotCollector.shouldPersistSnapshot(
                prevTsMs = baseTs,
                prevMeta = base,
                nowMs = baseTs + 24_000L,
                current = base.copy(tempDeciC = 310)
            )
        )
        // Even with force=true, identical state (+temp micro-drift only) within 60s is debounced
        assertFalse(
            DeviceSnapshotCollector.shouldPersistSnapshot(
                prevTsMs = baseTs,
                prevMeta = base,
                nowMs = baseTs + 24_000L,
                current = base.copy(tempDeciC = 310),
                force = true
            )
        )
        assertTrue(
            DeviceSnapshotCollector.shouldPersistSnapshot(
                prevTsMs = baseTs,
                prevMeta = base,
                nowMs = baseTs + 1L * minMs,
                current = base,
                force = true
            )
        )
    }

    @Test
    fun brightnessNormalization_handlesHighScaleAndFloatWithout255Clamp() {
        val highScale = DeviceSnapshotCollector.normalizeBrightness(
            rawInt = 2048,
            floatBrightness = -1f,
            systemMax = 4095
        )
        assertEquals(2048, highScale.raw)
        assertEquals(4095, highScale.maxScale)
        assertEquals(50, highScale.percent)

        val rescuedColorOsCap = DeviceSnapshotCollector.normalizeBrightness(
            rawInt = 255,
            floatBrightness = 0.40f,
            systemMax = 4095
        )
        assertEquals(1638, rescuedColorOsCap.raw)
        assertEquals(4095, rescuedColorOsCap.maxScale)
        assertEquals(40, rescuedColorOsCap.percent)

        val inferredTenKScale = DeviceSnapshotCollector.normalizeBrightness(
            rawInt = 6500,
            floatBrightness = -1f,
            systemMax = null
        )
        assertEquals(6500, inferredTenKScale.raw)
        assertEquals(8_191, inferredTenKScale.maxScale)
        assertEquals(79, inferredTenKScale.percent)

        // Realme/ColorOS: raw=255 with framework max=255 but real float=0.18 -> rescue both raw and pct
        val rescuedWith255SysMax = DeviceSnapshotCollector.normalizeBrightness(
            rawInt = 255,
            floatBrightness = 0.18f,
            systemMax = 255,
            mode = "manual"
        )
        assertEquals(46, rescuedWith255SysMax.raw)
        assertEquals(255, rescuedWith255SysMax.maxScale)
        assertEquals(18, rescuedWith255SysMax.percent)

        // Realme GT Neo 5: Oplus hardware max=8191, raw=255 at 7am -> 3%, NOT 100%!
        val realmeHighMax = DeviceSnapshotCollector.normalizeBrightness(
            rawInt = 255,
            floatBrightness = -1f,
            systemMax = 8_191,
            mode = "auto"
        )
        assertEquals(255, realmeHighMax.raw)
        assertEquals(8_191, realmeHighMax.maxScale)
        assertEquals(3, realmeHighMax.percent)

        // ColorOS auto-brightness stuck at legacy 255 with no float & no extended max -> do not fake 100%
        val autoStuck255 = DeviceSnapshotCollector.normalizeBrightness(
            rawInt = 255,
            floatBrightness = -1f,
            systemMax = 255,
            mode = "auto"
        )
        assertEquals(255, autoStuck255.raw)
        assertEquals(255, autoStuck255.maxScale)
        assertNull(autoStuck255.percent)
        assertEquals("auto", autoStuck255.mode)

        // Extended raw value > framework 255 is NEVER clamped to 255
        val rawAbove255With255SysMax = DeviceSnapshotCollector.normalizeBrightness(
            rawInt = 1_600,
            floatBrightness = -1f,
            systemMax = 255
        )
        assertEquals(1_600, rawAbove255With255SysMax.raw)
        assertEquals(4_095, rawAbove255With255SysMax.maxScale)
        assertEquals(39, rawAbove255With255SysMax.percent)
    }

    @Test
    fun sleepWindows_detectsSplitSleepBlocksAndDistinctDates() {
        val hourMs = 60L * 60L * 1000L
        val minMs = 60L * 1000L
        val dayStart = 1_700_006_400_000L // midnight UTC
        val dayEnd = dayStart + 24L * hourMs

        val rows = listOf(
            // Overnight block: 00:30 -> 07:30 with a brief <4m check at 03:30
            DayTimelineEventRow(dayStart + 30L * minMs, EventKind.SCREEN_INTERACTIVE, null, null, null),
            DayTimelineEventRow(dayStart + 3L * hourMs + 30L * minMs, EventKind.SCREEN_INTERACTIVE, null, null, null),
            DayTimelineEventRow(dayStart + 7L * hourMs + 30L * minMs, EventKind.SCREEN_INTERACTIVE, null, null, null),
            DayTimelineEventRow(dayStart + 7L * hourMs + 31L * minMs, EventKind.KEYGUARD_HIDDEN, null, null, null),
            // Daytime wakefulness (gaps < 2.5h)
            DayTimelineEventRow(dayStart + 9L * hourMs + 30L * minMs, EventKind.SCREEN_INTERACTIVE, null, null, null),
            DayTimelineEventRow(dayStart + 11L * hourMs + 30L * minMs, EventKind.SCREEN_INTERACTIVE, null, null, null),
            // Daytime nap block: 13:00 -> 16:00 (3h >= 2.5h)
            DayTimelineEventRow(dayStart + 13L * hourMs, EventKind.SCREEN_INTERACTIVE, null, null, null),
            DayTimelineEventRow(dayStart + 16L * hourMs, EventKind.SCREEN_INTERACTIVE, null, null, null),
            // Evening activity (gaps < 2.5h)
            DayTimelineEventRow(dayStart + 18L * hourMs, EventKind.SCREEN_INTERACTIVE, null, null, null),
            DayTimelineEventRow(dayStart + 20L * hourMs, EventKind.SCREEN_INTERACTIVE, null, null, null)
        )

        val windows = SummaryAggregator.estimateSleepWindows(rows, dayStart, dayEnd)
        assertEquals(2, windows.size)

        assertEquals(dayStart + 30L * minMs, windows[0].startMs)
        assertEquals(dayStart + 7L * hourMs + 30L * minMs, windows[0].endMs)
        assertEquals(7L * hourMs, windows[0].durationMs)
        assertEquals(1, windows[0].nightChecksCount)

        assertEquals(dayStart + 13L * hourMs, windows[1].startMs)
        assertEquals(dayStart + 16L * hourMs, windows[1].endMs)
        assertEquals(3L * hourMs, windows[1].durationMs)
        assertEquals(0, windows[1].nightChecksCount)

        val primary = SummaryAggregator.estimateSleepWindow(rows, dayStart, dayEnd)
        assertEquals(windows[0], primary)

        val timestamps = listOf(
            LocalDate.of(2026, 12, 19).atStartOfDay(ZoneOffset.UTC).plusHours(22).toInstant().toEpochMilli(),
            LocalDate.of(2026, 12, 17).atStartOfDay(ZoneOffset.UTC).plusHours(3).toInstant().toEpochMilli(),
            LocalDate.of(2026, 12, 18).atStartOfDay(ZoneOffset.UTC).plusHours(12).toInstant().toEpochMilli(),
            LocalDate.of(2026, 12, 18).atStartOfDay(ZoneOffset.UTC).plusHours(23).toInstant().toEpochMilli()
        )
        assertEquals(
            listOf(
                LocalDate.of(2026, 12, 17),
                LocalDate.of(2026, 12, 18),
                LocalDate.of(2026, 12, 19)
            ),
            SummaryAggregator.distinctDatesFromTimestamps(timestamps, ZoneOffset.UTC)
        )
    }

    @Test
    fun mediaSessionAccumulator_mergesShortPausesFiltersSkipsAndEmitsOnSwitch() {
        val acc = MediaSessionAccumulator()
        val pkg = "com.spotify.music"
        val trackA = MediaTrackKey(pkg, "Artist A", "Track A", "Album A", 210_000L)
        val trackB = MediaTrackKey(pkg, "Artist B", "Track B", "Album B", 180_000L)
        val trackC = MediaTrackKey(pkg, "Artist C", "Track C", "Album C", 240_000L)

        // 1. Instant skip (< 8s, unliked) is discarded when switching to trackB
        assertTrue(acc.onPlaybackUpdate(pkg, isPlaying = true, isTerminalStop = false, trackA, "bluetooth", 0L).isEmpty())
        assertTrue(acc.onPlaybackUpdate(pkg, isPlaying = true, isTerminalStop = false, trackB, "bluetooth", 5_000L).isEmpty())

        // 1b. Liked short preview (4s >= 3s) IS kept with liked=true!
        val likedShort = MediaTrackKey(pkg, "Artist L", "Instant Fav", "Album L", 190_000L)
        assertTrue(acc.onPlaybackUpdate(pkg, isPlaying = true, isTerminalStop = false, likedShort, "bluetooth", 10_000L, isLiked = true).isEmpty())
        val emittedLiked = acc.onPlaybackUpdate(pkg, isPlaying = true, isTerminalStop = false, trackB, "bluetooth", 14_000L)
        assertEquals(1, emittedLiked.size)
        assertEquals(4_000L, emittedLiked.single().playedMs)
        assertTrue(emittedLiked.single().meta.liked)

        // 2. Pause < 5s on trackB merges into a single continuous session when switching to trackC
        assertTrue(acc.onPlaybackUpdate(pkg, isPlaying = false, isTerminalStop = false, trackB, "bluetooth", 26_000L).isEmpty())
        assertTrue(acc.flushExpiredPaused(29_000L).isEmpty())
        assertTrue(acc.onPlaybackUpdate(pkg, isPlaying = true, isTerminalStop = false, trackB, "bluetooth", 29_000L).isEmpty())

        val onSwitch = acc.onPlaybackUpdate(pkg, isPlaying = true, isTerminalStop = false, trackC, "bluetooth", 37_000L)
        assertEquals(1, onSwitch.size)
        val emittedB = onSwitch.single()
        assertEquals(pkg, emittedB.packageName)
        assertEquals(20_000L, emittedB.playedMs) // 12s + 8s
        assertEquals(37_000L, emittedB.endTsMs)
        assertEquals("Artist B", emittedB.meta.artist)
        assertEquals("Track B", emittedB.meta.title)
        assertEquals("Album B", emittedB.meta.album)
        assertEquals(180_000L, emittedB.meta.trackDurMs)
        assertEquals("bluetooth", emittedB.meta.audioOut)
        assertEquals("music", emittedB.meta.contentType)

        val metaObj = Json.parseToJsonElement(MediaSessionAccumulator.encodeMeta(emittedB.meta)).jsonObject
        assertEquals(
            setOf("artist", "title", "album", "track_dur_ms", "audio_out", "liked", "content_type", "intervals"),
            metaObj.keys
        )

        // 3. Pause >= 30s splits session via flushExpiredPaused (10s listen is kept under new 8s threshold!)
        assertTrue(acc.onPlaybackUpdate(pkg, isPlaying = false, isTerminalStop = false, trackC, "bluetooth", 47_000L).isEmpty())
        assertTrue(acc.flushExpiredPaused(52_000L).isEmpty())
        val expired = acc.flushExpiredPaused(77_000L)
        assertEquals(1, expired.size)
        assertEquals(10_000L, expired.single().playedMs)
        assertEquals(47_000L, expired.single().endTsMs)

        // 4. onSessionRemoved finalizes and emits active session >= 15s
        val ytPkg = "com.google.android.youtube"
        val trackD = MediaTrackKey(ytPkg, "Channel D", "Video D", null, 300_000L)
        assertTrue(acc.onPlaybackUpdate(ytPkg, isPlaying = true, isTerminalStop = false, trackD, "wired", 60_000L).isEmpty())
        val removed = acc.onSessionRemoved(ytPkg, 80_000L)
        assertNotNull(removed)
        assertEquals(ytPkg, removed!!.packageName)
        assertEquals(20_000L, removed.playedMs)
        assertEquals(80_000L, removed.endTsMs)
        assertEquals("wired", removed.meta.audioOut)
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun manifestDto_containsKindMapDateRangeAndNoVespianFlag() {
        val json = Json {
            explicitNulls = false
            encodeDefaults = true
        }
        val dto = BackupManifestDto(
            schemaVersion = 1,
            versionName = "0.6.2",
            model = "Pixel",
            exportedAtMs = 1_700_000_000_000L,
            tzOffsetMin = 180,
            dateRange = ExportDateRangeDto(
                fromMs = 1_699_000_000_000L,
                toMs = 1_700_000_000_000L
            ),
            mediaTrackingEnabledSinceMs = 1_699_500_000_000L,
            fileSha256 = mapOf("packages.json" to "deadbeef")
        )

        val encoded = json.encodeToString(BackupManifestDto.serializer(), dto)
        val obj = Json.parseToJsonElement(encoded).jsonObject

        assertTrue(obj.containsKey("schemaVersion"))
        assertTrue(obj.containsKey("dateRange"))
        assertEquals(1_699_500_000_000L, obj["media_tracking_enabled_since_ms"]?.jsonPrimitive?.content?.toLong())
        val kindMapObj = obj["kindMap"]?.jsonObject
        assertNotNull(kindMapObj)
        assertEquals("media_session", kindMapObj!!["60"]?.jsonPrimitive?.content)
        assertEquals("device_snapshot", kindMapObj["40"]?.jsonPrimitive?.content)
        assertEquals("charging_transition", kindMapObj["41"]?.jsonPrimitive?.content)
        assertFalse(encoded.contains("vespianSleepCompatible"))
        assertFalse(obj.containsKey("vespianSleepCompatible"))
    }

    @Test
    fun formatters_formatDeltasAndCompactDurations() {
        val hourMs = 60L * 60L * 1000L
        val minMs = 60L * 1000L

        assertEquals("как обычно", TelemetryFormatters.formatDeltaDuration(0L))
        assertEquals("как обычно", TelemetryFormatters.formatDeltaDuration(4L * minMs))
        assertEquals("как обычно", TelemetryFormatters.formatDeltaDuration(-4L * minMs))
        assertEquals("+30 м к обычному", TelemetryFormatters.formatDeltaDuration(30L * minMs))
        assertEquals("+2 ч к обычному", TelemetryFormatters.formatDeltaDuration(2L * hourMs))
        assertEquals("+1 ч 35 м к обычному", TelemetryFormatters.formatDeltaDuration(95L * minMs))
        assertEquals("−45 м к обычному", TelemetryFormatters.formatDeltaDuration(-45L * minMs))
        assertEquals("−1 ч 30 м к обычному", TelemetryFormatters.formatDeltaDuration(-90L * minMs))

        assertNull(TelemetryFormatters.formatDeltaSteps(0))
        assertNull(TelemetryFormatters.formatDeltaSteps(199))
        assertNull(TelemetryFormatters.formatDeltaSteps(-199))
        assertEquals("+500 к обычному", TelemetryFormatters.formatDeltaSteps(500))
        assertEquals("−500 к обычному", TelemetryFormatters.formatDeltaSteps(-500))
        val bigStepDelta = TelemetryFormatters.formatDeltaSteps(1_250)
        assertNotNull(bigStepDelta)
        assertTrue(bigStepDelta!!.startsWith("+1") && bigStepDelta.endsWith("250 к обычному"))

        assertEquals("0м", TelemetryFormatters.formatDurationCompact(0L))
        assertEquals("0м", TelemetryFormatters.formatDurationCompact(-1_000L))
        assertEquals("1м", TelemetryFormatters.formatDurationCompact(30_000L))
        assertEquals("45м", TelemetryFormatters.formatDurationCompact(45L * minMs))
        assertEquals("2ч", TelemetryFormatters.formatDurationCompact(2L * hourMs))
        assertEquals("1ч 35м", TelemetryFormatters.formatDurationCompact(95L * minMs))
    }

    @Test
    fun workScheduler_andColdArchiveConstants_areValid() {
        assertEquals(90, ColdArchiveWorker.RETENTION_DAYS)
        assertEquals("kagami_telemetry_periodic", KagamiWorkScheduler.PERIODIC_WORK_NAME)
        assertEquals("kagami_telemetry_charging", KagamiWorkScheduler.CHARGING_WORK_NAME)
        assertEquals("kagami_cold_archive_monthly", KagamiWorkScheduler.COLD_ARCHIVE_WORK_NAME)
        assertEquals("kagami_telemetry_manual", KagamiWorkScheduler.MANUAL_WORK_NAME)

        // Actually build every WorkRequest to catch invalid WorkManager constraint combinations
        // (such as requiresDeviceIdle + setBackoffCriteria which throws IllegalArgumentException).
        assertNotNull(KagamiWorkScheduler.buildPeriodicRequest())
        assertNotNull(KagamiWorkScheduler.buildChargingRequest())
        assertNotNull(KagamiWorkScheduler.buildColdArchiveRequest())
        assertNotNull(KagamiWorkScheduler.buildLanSyncPeriodicRequest())
        assertNotNull(KagamiWorkScheduler.buildLanSyncChargingRequest())
        assertNotNull(KagamiWorkScheduler.buildManualBurstRequest())
    }

    @Test
    fun lanAddressGuard_allowsOnlyRfc1918AndBlocksInternet() {
        assertTrue(LanAddressGuard.isAllowedLanIpv4("192.168.1.42"))
        assertTrue(LanAddressGuard.isAllowedLanIpv4("10.0.0.5"))
        assertTrue(LanAddressGuard.isAllowedLanIpv4("172.16.0.1"))
        assertTrue(LanAddressGuard.isAllowedLanIpv4("172.31.255.254"))

        assertFalse(LanAddressGuard.isAllowedLanIpv4("8.8.8.8"))
        assertFalse(LanAddressGuard.isAllowedLanIpv4("1.1.1.1"))
        assertFalse(LanAddressGuard.isAllowedLanIpv4("172.15.0.1"))
        assertFalse(LanAddressGuard.isAllowedLanIpv4("172.32.0.1"))
        assertFalse(LanAddressGuard.isAllowedLanIpv4("127.0.0.1"))
        assertFalse(LanAddressGuard.isAllowedLanIpv4("example.com"))
        assertFalse(LanAddressGuard.isAllowedLanIpv4("192.168.1.999"))
        assertFalse(LanAddressGuard.isAllowedLanIpv4(""))
        assertFalse(LanAddressGuard.isAllowedLanIpv4(null))
    }

    @Test
    fun lanInviteParser_andVespianBridgeParser_workCleanly() {
        val pin = "a".repeat(64)
        val rawJson = """{"v":1,"host":"192.168.1.50","port":18443,"pin":"$pin","token":"tok123","server_id":"srv1","exp":9999999999}"""
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(rawJson.toByteArray(Charsets.UTF_8))
        val parsed = LanSyncClient.parseInviteUri("hitaru-pair-v1://$b64")
        assertNotNull(parsed)
        assertEquals("192.168.1.50", parsed!!.host)
        assertEquals(18443, parsed.port)
        assertEquals(pin, parsed.pin)
        assertEquals("tok123", parsed.token)

        assertNull(LanSyncClient.parseInviteUri("https://example.com"))

        val vespianJson = """{"schema":"vespian-sleep-v1","nights":[{"date_key":"2026-12-19"},{"date_key":"2026-12-18"}]}"""
        assertEquals(2, VespianBridgeClient.countNightsInPayload(vespianJson))
        assertEquals(0, VespianBridgeClient.countNightsInPayload("""{"schema":"other","nights":[{}]}"""))
    }

    @Test
    fun scrollAnalyzer_splitsYoutubeWatchRapidFlipAndFeedBrowseAccurately() {
        val minMs = 60_000L
        val secMs = 1_000L
        val hourMs = 60L * minMs
        val dayStart = 1_700_006_400_000L
        val dayEnd = dayStart + 24L * hourMs
        val yt = "com.google.android.youtube"

        fun mediaMeta(title: String, artist: String = "Channel") =
            MediaSessionAccumulator.encodeMeta(MediaSessionMeta(artist = artist, title = title))

        // YouTube open in foreground for 30 minutes: 10:00..10:30
        val fgStart = dayStart + 10L * hourMs
        val fgEnd = fgStart + 30L * minMs

        val rows = listOf(
            DayTimelineEventRow(fgEnd, EventKind.ACTIVITY_PAUSED, 1L, yt, 30L * minMs),
            // 1. Stable watch: 10:02..10:12 (10m) + brief 20s pause + 10:12:20..10:20:20 (8m) on SAME video -> 18m watch_ms
            DayTimelineEventRow(fgStart + 12L * minMs, EventKind.MEDIA_SESSION, 1L, yt, 10L * minMs, mediaMeta("Deep Lecture")),
            DayTimelineEventRow(fgStart + 20L * minMs + 20L * secMs, EventKind.MEDIA_SESSION, 1L, yt, 8L * minMs, mediaMeta("Deep Lecture")),
            // 2. Rapid flips / shorts (< 60s each, different titles): 30s + 40s = 70s rapid_flip_ms
            DayTimelineEventRow(fgStart + 22L * minMs + 30L * secMs, EventKind.MEDIA_SESSION, 1L, yt, 30L * secMs, mediaMeta("Short 1")),
            DayTimelineEventRow(fgStart + 23L * minMs + 20L * secMs, EventKind.MEDIA_SESSION, 1L, yt, 40L * secMs, mediaMeta("Short 2"))
        )

        val breakdown = ScrollBehaviorAnalyzer.computeVideoBreakdowns(
            rows = rows,
            rangeStartMs = dayStart,
            rangeEndMs = dayEnd,
            mediaVerifiedSinceMs = dayStart
        )[yt]
        assertNotNull(breakdown)
        assertEquals(30L * minMs, breakdown!!.foregroundMs)
        assertEquals(18L * minMs, breakdown.watchMs)
        assertEquals(70L * secMs, breakdown.rapidFlipMs)
        assertEquals(30L * minMs - 18L * minMs - 70L * secMs, breakdown.silentBrowseMs)
        assertEquals(12L * minMs, breakdown.browseMs) // silentBrowse + rapidFlip = foreground - watch
        assertEquals(
            breakdown.foregroundMs,
            breakdown.watchMs + breakdown.rapidFlipMs + breakdown.silentBrowseMs
        )

        // Historical YouTube time BEFORE mediaVerifiedSinceMs with 0 media events must NOT be labeled as feed scroll
        // and must NOT inflate browse_total_ms or browse_burst_hours!
        val historicalRows = listOf(
            DayTimelineEventRow(dayStart + 9L * hourMs + 1L * minMs, EventKind.ACTIVITY_RESUMED, 1L, yt, null),
            DayTimelineEventRow(dayStart + 9L * hourMs + 10L * minMs, EventKind.ACTIVITY_RESUMED, 1L, yt, null),
            DayTimelineEventRow(dayStart + 9L * hourMs + 20L * minMs, EventKind.ACTIVITY_RESUMED, 1L, yt, null),
            DayTimelineEventRow(dayStart + 9L * hourMs + 30L * minMs, EventKind.ACTIVITY_RESUMED, 1L, yt, null),
            DayTimelineEventRow(fgEnd, EventKind.ACTIVITY_PAUSED, 1L, yt, 41L * minMs)
        )
        assertNull(
            ScrollBehaviorAnalyzer.computeVideoBreakdowns(
                rows = historicalRows,
                rangeStartMs = dayStart,
                rangeEndMs = dayEnd,
                mediaVerifiedSinceMs = fgEnd + 5L * minMs
            )[yt]
        )
        val historicalDay = ScrollBehaviorAnalyzer.analyzeDay(
            dayRows = historicalRows,
            dayStartMs = dayStart,
            dayEndMs = dayEnd,
            watchlistPackages = setOf(yt),
            longSessionThresholdMin = 15,
            mediaTrackingEnabled = true,
            mediaVerifiedSinceMs = fgEnd + 5L * minMs
        )
        assertTrue(historicalDay.videoBreakdowns.isEmpty())
        assertEquals(0L, historicalDay.browseTotalMs)
        assertEquals(0, historicalDay.browseBurstHours)
        assertNull(
            ScrollBehaviorAnalyzer.computeVideoBreakdowns(
                rows = historicalRows,
                rangeStartMs = dayStart,
                rangeEndMs = dayEnd,
                mediaVerifiedSinceMs = 0L
            )[yt]
        )

        // When mediaTrackingEnabled == false, videoBreakdowns must be empty (no breakdown shown)
        val noMedia = ScrollBehaviorAnalyzer.analyzeDay(
            dayRows = rows,
            dayStartMs = dayStart,
            dayEndMs = dayEnd,
            watchlistPackages = setOf(yt),
            longSessionThresholdMin = 15,
            mediaTrackingEnabled = false
        )
        assertTrue(noMedia.videoBreakdowns.isEmpty())
    }

    @Test
    fun scrollAnalyzer_doesNotMisclassifyLongVideosCheckpointsOrSingleShortAsClips() {
        val minMs = 60_000L
        val secMs = 1_000L
        val hourMs = 60L * minMs
        val dayStart = 1_700_006_400_000L
        val dayEnd = dayStart + 24L * hourMs
        val yt = "com.google.android.youtube"

        fun meta(title: String, trackDurMs: Long? = null, checkpoint: Boolean? = null) =
            MediaSessionAccumulator.encodeMeta(
                MediaSessionMeta(artist = "Ch", title = title, trackDurMs = trackDurMs, isCheckpoint = checkpoint)
            )

        val fgStart = dayStart + 11L * hourMs
        val fgEnd = fgStart + 20L * minMs

        val rows = listOf(
            DayTimelineEventRow(fgEnd, EventKind.ACTIVITY_PAUSED, 1L, yt, 20L * minMs),
            // 1. Brief 35s preview of a 45-minute video (trackDurMs = 2700s) -> watch, NOT clips
            DayTimelineEventRow(fgStart + 1L * minMs + 35L * secMs, EventKind.MEDIA_SESSION, 1L, yt, 35L * secMs, meta("Long Podcast", 2_700_000L)),
            // 2. 45s checkpoint tail of a 20-minute video -> watch, NOT clips
            DayTimelineEventRow(fgStart + 4L * minMs + 45L * secMs, EventKind.MEDIA_SESSION, 1L, yt, 45L * secMs, meta("Deep Essay", 1_200_000L, checkpoint = true)),
            // 3. Single standalone 35s short meme with no consecutive shorts -> watch, NOT clips
            DayTimelineEventRow(fgStart + 9L * minMs + 35L * secMs, EventKind.MEDIA_SESSION, 1L, yt, 35L * secMs, meta("Single Meme", 39_000L))
        )

        val breakdown = ScrollBehaviorAnalyzer.computeVideoBreakdowns(
            rows = rows,
            rangeStartMs = dayStart,
            rangeEndMs = dayEnd,
            mediaVerifiedSinceMs = dayStart
        )[yt]
        assertNotNull(breakdown)
        assertEquals(0L, breakdown!!.rapidFlipMs)
        assertEquals(115L * secMs, breakdown.watchMs)
        assertEquals(20L * minMs - 115L * secMs, breakdown.silentBrowseMs)
    }

    @Test
    fun scrollAnalyzer_computesWatchlistBrowseLongSessionsNightAndBurstHours() {
        val minMs = 60_000L
        val hourMs = 60L * minMs
        val dayStart = 1_700_006_400_000L
        val dayEnd = dayStart + 24L * hourMs
        val yt = "com.google.android.youtube"
        val ozon = "ru.ozon.app.android"
        val tg = "org.telegram.messenger"

        fun mediaMeta(title: String) =
            MediaSessionAccumulator.encodeMeta(MediaSessionMeta(artist = "Ch", title = title))

        val rows = listOf(
            // Night Ozon session: 01:00..01:20 (20m >= 15m -> 1 long session + 20m night_ms)
            DayTimelineEventRow(dayStart + 1L * hourMs, EventKind.ACTIVITY_RESUMED, 2L, ozon, null),
            DayTimelineEventRow(dayStart + 1L * hourMs + 20L * minMs, EventKind.ACTIVITY_PAUSED, 2L, ozon, 20L * minMs),
            // YouTube daytime: 14:00..14:30 (30m), of which 25m is a single watched lecture and 5m is feed scroll
            // -> YouTube should contribute ONLY 5m to browse_total_ms and 0 long sessions!
            DayTimelineEventRow(dayStart + 14L * hourMs, EventKind.ACTIVITY_RESUMED, 1L, yt, null),
            DayTimelineEventRow(dayStart + 14L * hourMs + 30L * minMs, EventKind.ACTIVITY_PAUSED, 1L, yt, 30L * minMs),
            DayTimelineEventRow(dayStart + 14L * hourMs + 25L * minMs, EventKind.MEDIA_SESSION, 1L, yt, 25L * minMs, mediaMeta("Long Talk")),
            // Burst hour at 19:00: 4 separate visits to Ozon separated by Telegram switches (plus 1 intra-app noise <30s)
            DayTimelineEventRow(dayStart + 19L * hourMs + 1L * minMs, EventKind.ACTIVITY_RESUMED, 2L, ozon, null),
            DayTimelineEventRow(dayStart + 19L * hourMs + 1L * minMs + 10_000L, EventKind.ACTIVITY_RESUMED, 2L, ozon, null), // intra-app transition ignored
            DayTimelineEventRow(dayStart + 19L * hourMs + 5L * minMs, EventKind.ACTIVITY_RESUMED, 3L, tg, null),
            DayTimelineEventRow(dayStart + 19L * hourMs + 10L * minMs, EventKind.ACTIVITY_RESUMED, 2L, ozon, null),
            DayTimelineEventRow(dayStart + 19L * hourMs + 20L * minMs, EventKind.ACTIVITY_RESUMED, 3L, tg, null),
            DayTimelineEventRow(dayStart + 19L * hourMs + 25L * minMs, EventKind.ACTIVITY_RESUMED, 2L, ozon, null),
            DayTimelineEventRow(dayStart + 19L * hourMs + 35L * minMs, EventKind.ACTIVITY_RESUMED, 3L, tg, null),
            DayTimelineEventRow(dayStart + 19L * hourMs + 40L * minMs, EventKind.ACTIVITY_RESUMED, 2L, ozon, null)
        )

        val summary = ScrollBehaviorAnalyzer.analyzeDay(
            dayRows = rows,
            dayStartMs = dayStart,
            dayEndMs = dayEnd,
            watchlistPackages = setOf(yt, ozon),
            longSessionThresholdMin = 15,
            mediaTrackingEnabled = true,
            packageLabels = mapOf(yt to "YouTube", ozon to "Ozon"),
            mediaVerifiedSinceMs = dayStart
        )

        assertEquals(25L * minMs, summary.browseTotalMs) // 20m Ozon + 5m YouTube browse (NOT 25m lecture)
        assertEquals(1, summary.browseLongSessions) // only Ozon 20m >= 15m
        assertEquals(20L * minMs, summary.browseNightMs)
        assertEquals(1, summary.browseBurstHours) // hour 19 has 4 distinct Ozon entries
        assertTrue(summary.hourly[19].isBurstHour)
        assertEquals(4, summary.hourly[19].maxEntriesSingleApp)
        assertEquals(2, summary.perApp.size)
        assertEquals("ozon", summary.perApp[0].label)
        assertEquals(20L * minMs, summary.perApp[0].browseMs)
        assertEquals("youtube", summary.perApp[1].label)
        assertEquals(5L * minMs, summary.perApp[1].browseMs)
        assertTrue(summary.perApp[1].isVideoFiltered)
    }

    @Test
    fun mediaTrackExporter_aggregatesUniqueTracksSortedByLastPlayedDesc() {
        val packages = mapOf(
            1L to PackageEntity(id = 1L, pkgName = "com.skiy.lane", label = "Lane"),
            2L to PackageEntity(id = 2L, pkgName = "com.google.android.youtube", label = "YouTube")
        )
        fun meta(artist: String?, title: String?, album: String? = null, dur: Long? = 200_000L) =
            MediaSessionAccumulator.encodeMeta(MediaSessionMeta(artist = artist, title = title, album = album, trackDurMs = dur))

        val events = listOf(
            EventEntity(id = 1L, tsMs = 1_000L, tzOffsetMin = 300, kind = EventKind.MEDIA_SESSION, pkgId = 1L, valInt = 180_000L, metaJson = meta("Artist A", "Song 1", "Album 1", 200_000L)),
            // Back-to-back repeat of Song 1 on Lane -> consecutive streak = 2, completed = 2
            EventEntity(id = 2L, tsMs = 4_000L, tzOffsetMin = 300, kind = EventKind.MEDIA_SESSION, pkgId = 1L, valInt = 200_000L, metaJson = meta("artist a", "song 1", "Album 1", 200_000L)),
            EventEntity(id = 3L, tsMs = 5_000L, tzOffsetMin = 300, kind = EventKind.MEDIA_SESSION, pkgId = 2L, valInt = 240_000L, metaJson = meta("Channel B", "Video 1", null, 300_000L)),
            // Queue-discovered surrounding song (not played yet) -> source="queue", play_count=0
            EventEntity(id = 4L, tsMs = 6_000L, tzOffsetMin = 300, kind = EventKind.MEDIA_QUEUE_DISCOVERY, pkgId = 1L, valInt = 0L, metaJson = meta("Artist Q", "Up Next", "Album Q", null)),
            // Replay of Song 1 after queue discovery (still consecutive played on Lane -> streak = 3)
            EventEntity(id = 5L, tsMs = 9_000L, tzOffsetMin = 300, kind = EventKind.MEDIA_SESSION, pkgId = 1L, valInt = 190_000L, metaJson = meta("Artist A", "Song 1", "Album 1", 200_000L)),
            // Non-media event and blank metadata should be ignored
            EventEntity(id = 6L, tsMs = 10_000L, tzOffsetMin = 300, kind = EventKind.ACTIVITY_PAUSED, pkgId = 1L, valInt = 60_000L, metaJson = null),
            EventEntity(id = 7L, tsMs = 11_000L, tzOffsetMin = 300, kind = EventKind.MEDIA_SESSION, pkgId = 1L, valInt = 30_000L, metaJson = meta("", ""))
        )

        val tracks = MediaTrackExporter.aggregateTracks(events, packages)
        assertEquals(3, tracks.size)

        // Most recently played first
        val first = tracks[0]
        assertEquals("com.skiy.lane", first.pkgName)
        assertEquals("played", first.source)
        assertEquals(3, first.playCount)
        assertEquals(3, first.maxConsecutivePlays)
        assertEquals(3, first.completedCount)
        assertEquals(570_000L, first.totalPlayedMs)
        assertEquals(190_000L, first.avgPlayedMs)
        assertEquals(95, first.avgCompletionPct)
        assertEquals(1_000L, first.firstPlayedMs)
        assertEquals(9_000L, first.lastPlayedMs)

        val queued = tracks[1]
        assertEquals("queue", queued.source)
        assertEquals(0, queued.playCount)
        assertEquals("Artist Q", queued.artist)
        assertEquals("Up Next", queued.title)

        val third = tracks[2]
        assertEquals("com.google.android.youtube", third.pkgName)
        assertEquals("played", third.source)
        assertEquals(1, third.playCount)

        // Verify JSONL encoding and roundtrip
        val jsonlText = MediaTrackExporter.encodeJsonlBytes(tracks).toString(Charsets.UTF_8)
        val lines = jsonlText.trim().lines()
        assertEquals(3, lines.size)
        val obj = Json.parseToJsonElement(lines[0]).jsonObject
        assertTrue(obj.containsKey("max_consecutive_plays"))
        assertTrue(obj.containsKey("source"))
        assertTrue(obj.containsKey("completed_count"))
        val roundTrip = Json.decodeFromString(ExportMediaTrackDto.serializer(), lines[0])
        assertEquals(first, roundTrip)

        assertEquals(0, MediaTrackExporter.encodeJsonlBytes(emptyList()).size)
    }

    @Test
    fun mediaAccumulator_detectsInPlaceRepeatLoopAndRecordSpanAndUpdateLogic() {
        val acc = MediaSessionAccumulator()
        val pkg = "com.skiy.lane"
        val song = MediaTrackKey(pkg, "Artist", "Loop Song", "Album", 180_000L)

        // Start playing at position 0 -> advance to 175s -> loop back to 1s (Repeat-1!)
        assertTrue(acc.onPlaybackUpdate(pkg, true, false, song, "bluetooth", 0L, playbackPositionMs = 0L).isEmpty())
        assertTrue(acc.onPlaybackUpdate(pkg, true, false, song, "bluetooth", 175_000L, playbackPositionMs = 175_000L).isEmpty())
        val looped = acc.onPlaybackUpdate(pkg, true, false, song, "bluetooth", 180_000L, playbackPositionMs = 1_000L)
        assertEquals(1, looped.size)
        assertEquals(180_000L, looped.single().playedMs)

        // Record span formatting (> 30 days displays in Russian days)
        val dayMs = 24L * 60L * 60L * 1000L
        val t0 = LocalDate.of(2026, 1, 1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals("31 день", TelemetryFormatters.formatRecordSpan(t0, t0 + 30L * dayMs, ZoneOffset.UTC))
        assertEquals("32 дня", TelemetryFormatters.formatRecordSpan(t0, t0 + 31L * dayMs, ZoneOffset.UTC))
        assertEquals("45 дней", TelemetryFormatters.formatRecordSpan(t0, t0 + 44L * dayMs, ZoneOffset.UTC))
        assertTrue(TelemetryFormatters.formatRecordSpan(t0, t0 + 5L * dayMs, ZoneOffset.UTC).contains("—"))

        // UpdateLogic version & commit comparisons
        assertTrue(UpdateLogic.isNewer("0.5.0", "v0.6.0"))
        assertFalse(UpdateLogic.isNewer("0.6.0", "v0.6.0"))
        assertTrue(UpdateLogic.isNewerCommit("abc1234", "def567890123456"))
        assertFalse(UpdateLogic.isNewerCommit("abc1234", "abc1234567890"))
        assertEquals("deadbee", UpdateLogic.extractCommitSha("main", "commit: deadbee1234\nnotes", "kagami").take(7))
        assertEquals("0.6.0 (abc1234)", UpdateLogic.formatInstalledBuildLabel("0.6.0", "abc1234567"))
        val picked = UpdateLogic.pickApkAsset(
            listOf(
                UpdateAsset("notes.txt", "https://github.com/x/notes.txt"),
                UpdateAsset("kagami-android.apk", "https://github.com/x/kagami-android.apk", sizeBytes = 28_000_000L)
            )
        )
        assertEquals("kagami-android.apk", picked?.name)
    }
}
