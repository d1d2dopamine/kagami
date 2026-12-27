package dev.kagami.telemetry

import android.media.AudioAttributes
import android.os.PowerManager
import android.telephony.TelephonyManager
import dev.kagami.telemetry.collector.AttentionMetricsAnalyzer
import dev.kagami.telemetry.collector.DayEnvironmentAnalyzer
import dev.kagami.telemetry.collector.DeviceSnapshotCollector
import dev.kagami.telemetry.collector.DeviceSnapshotMeta
import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.ui.components.RecordingMask
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class RichZeroBatteryTelemetryTest {

    private fun baseSnapshot() = DeviceSnapshotMeta(
        batteryPct = 78,
        chargeState = "none",
        tempDeciC = 305,
        ringerMode = "normal",
        powerSave = false,
        brightness = 1200,
        brightnessMax = 4095,
        brightnessPct = 29,
        networkType = "wifi",
        vpnActive = false,
        bssidHash = "abcd1234abcd1234",
        audioOutput = "speaker"
    )

    @Test
    fun deviceSnapshotMeta_wireContractRoundtripAndLegacyBackwardsCompatibility() {
        val rich = baseSnapshot().copy(
            audioOutput = "bluetooth",
            audioDetail = "bt_a2dp",
            audioActive = true,
            audioUsage = "media",
            audioInCall = false,
            mediaVolumeDb = -12.4,
            audioDeviceName = "Test Headset X1",
            btBatteryPct = 85,
            thermalStatus = 1,
            ramAvailMb = 3420,
            deepSleepPct = 64,
            wifiRssiDbm = -58,
            wifiFreqMhz = 5180,
            wifiLinkMbps = 866,
            cellGen = "5g",
            pressureHpa = 1013.2,
            nightUiActive = true
        )

        val encoded = DeviceSnapshotCollector.encodeMeta(rich)
        val obj = Json.parseToJsonElement(encoded).jsonObject

        assertEquals(true, obj["aud_act"]?.jsonPrimitive?.boolean)
        assertEquals("media", obj["aud_use"]?.jsonPrimitive?.content)
        assertEquals(false, obj["aud_call"]?.jsonPrimitive?.boolean)
        assertEquals(-12.4, obj["vol_db"]?.jsonPrimitive?.double ?: 0.0, 0.001)
        assertEquals("Test Headset X1", obj["aud_dev"]?.jsonPrimitive?.content)
        assertEquals(85, obj["bt_bat"]?.jsonPrimitive?.int)
        assertEquals(1, obj["therm"]?.jsonPrimitive?.int)
        assertEquals(3420, obj["ram_avail_mb"]?.jsonPrimitive?.int)
        assertEquals(64, obj["deep_sleep_pct"]?.jsonPrimitive?.int)
        assertEquals(-58, obj["wifi_rssi"]?.jsonPrimitive?.int)
        assertEquals(5180, obj["wifi_mhz"]?.jsonPrimitive?.int)
        assertEquals(866, obj["wifi_mbps"]?.jsonPrimitive?.int)
        assertEquals("5g", obj["cell_gen"]?.jsonPrimitive?.content)
        assertEquals(1013.2, obj["hpa"]?.jsonPrimitive?.double ?: 0.0, 0.001)
        assertEquals(true, obj["night_ui"]?.jsonPrimitive?.boolean)

        val decoded = DeviceSnapshotCollector.parseMeta(encoded)
        assertEquals(rich, decoded)

        // Null optional fields are omitted for compact storage
        val minimalEncoded = DeviceSnapshotCollector.encodeMeta(baseSnapshot())
        val minimalObj = Json.parseToJsonElement(minimalEncoded).jsonObject
        assertFalse(minimalObj.containsKey("aud_act"))
        assertFalse(minimalObj.containsKey("vol_db"))
        assertFalse(minimalObj.containsKey("hpa"))

        // Legacy Room v1 JSON without any new fields + unknown future key decodes cleanly
        val legacyJson = """
            {
              "bat": 62,
              "chg": "ac",
              "tmp": 330,
              "rng": "vibrate",
              "pwr": false,
              "brt": 128,
              "net": "wifi",
              "vpn": true,
              "aud": "wired",
              "future_key": 123
            }
        """.trimIndent()
        val parsedLegacy = DeviceSnapshotCollector.parseMeta(legacyJson)
        assertNotNull(parsedLegacy)
        assertEquals(62, parsedLegacy!!.batteryPct)
        assertEquals("ac", parsedLegacy.chargeState)
        assertEquals("wired", parsedLegacy.audioOutput)
        assertNull(parsedLegacy.audioActive)
        assertNull(parsedLegacy.audioUsage)
        assertNull(parsedLegacy.audioInCall)
        assertNull(parsedLegacy.mediaVolumeDb)
        assertNull(parsedLegacy.audioDeviceName)
        assertNull(parsedLegacy.btBatteryPct)
        assertNull(parsedLegacy.thermalStatus)
        assertNull(parsedLegacy.ramAvailMb)
        assertNull(parsedLegacy.deepSleepPct)
        assertNull(parsedLegacy.wifiRssiDbm)
        assertNull(parsedLegacy.wifiFreqMhz)
        assertNull(parsedLegacy.wifiLinkMbps)
        assertNull(parsedLegacy.cellGen)
        assertNull(parsedLegacy.pressureHpa)
        assertNull(parsedLegacy.nightUiActive)
    }

    @Test
    fun deviceSnapshotHelpers_sanitizeFormatAndClassifyCleanly() {
        assertEquals("voice", DeviceSnapshotCollector.resolveAudioUsage(true, listOf(AudioAttributes.USAGE_MEDIA)))
        assertEquals("media", DeviceSnapshotCollector.resolveAudioUsage(false, listOf(AudioAttributes.USAGE_NOTIFICATION, AudioAttributes.USAGE_MEDIA)))
        assertEquals("game", DeviceSnapshotCollector.resolveAudioUsage(false, listOf(AudioAttributes.USAGE_GAME)))
        assertEquals("alarm", DeviceSnapshotCollector.resolveAudioUsage(false, listOf(AudioAttributes.USAGE_ALARM)))
        assertEquals("ring", DeviceSnapshotCollector.resolveAudioUsage(false, listOf(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)))
        assertEquals("assistant", DeviceSnapshotCollector.resolveAudioUsage(false, listOf(AudioAttributes.USAGE_ASSISTANT)))
        assertEquals("other", DeviceSnapshotCollector.resolveAudioUsage(false, listOf(AudioAttributes.USAGE_UNKNOWN)))
        assertEquals("media", DeviceSnapshotCollector.resolveAudioUsage(false, emptyList(), isMusicActive = true))
        assertNull(DeviceSnapshotCollector.resolveAudioUsage(false, emptyList(), isMusicActive = false))

        assertNull(DeviceSnapshotCollector.sanitizeAudioDeviceName(null))
        assertNull(DeviceSnapshotCollector.sanitizeAudioDeviceName("   \n\t  "))
        assertEquals("BT Earbuds Pro", DeviceSnapshotCollector.sanitizeAudioDeviceName("  BT\u0000  Earbuds\tPro  "))
        val longName = "A".repeat(55)
        assertEquals(40, DeviceSnapshotCollector.sanitizeAudioDeviceName(longName)?.length)

        assertEquals(-14.3, DeviceSnapshotCollector.roundDbOrNull(-14.26f) ?: 0.0, 0.001)
        assertEquals(0.0, DeviceSnapshotCollector.roundDbOrNull(0f) ?: 1.0, 0.001)
        assertNull(DeviceSnapshotCollector.roundDbOrNull(Float.NEGATIVE_INFINITY))
        assertNull(DeviceSnapshotCollector.roundDbOrNull(Float.NaN))

        assertNull(DeviceSnapshotCollector.computeDeepSleepPct(0L, 0L))
        assertEquals(75, DeviceSnapshotCollector.computeDeepSleepPct(100_000L, 25_000L))
        assertEquals(0, DeviceSnapshotCollector.computeDeepSleepPct(100_000L, 120_000L))

        assertEquals("5g", DeviceSnapshotCollector.mapCellGeneration(TelephonyManager.NETWORK_TYPE_NR))
        assertEquals("lte", DeviceSnapshotCollector.mapCellGeneration(TelephonyManager.NETWORK_TYPE_LTE))
        assertEquals("3g", DeviceSnapshotCollector.mapCellGeneration(TelephonyManager.NETWORK_TYPE_HSPAP))
        assertEquals("2g", DeviceSnapshotCollector.mapCellGeneration(TelephonyManager.NETWORK_TYPE_EDGE))
        assertNull(DeviceSnapshotCollector.mapCellGeneration(TelephonyManager.NETWORK_TYPE_UNKNOWN))

        assertEquals(RecordingMask.MASKED_AUDIO_DEVICE, RecordingMask.audioDevice("Test Headset X1", recordingMode = true))
        assertEquals("Test Headset X1", RecordingMask.audioDevice("Test Headset X1", recordingMode = false))
        assertNull(RecordingMask.audioDevice(null, recordingMode = true))
    }

    @Test
    fun hasMeaningfulStateChange_capturesAudioCallAndElevatedThermalWithoutSpam() {
        val base = baseSnapshot().copy(
            audioActive = false,
            audioInCall = false,
            thermalStatus = PowerManager.THERMAL_STATUS_NONE,
            ramAvailMb = 3000,
            wifiRssiDbm = -60,
            pressureHpa = 1012.0,
            mediaVolumeDb = -15.0,
            nightUiActive = false
        )

        // Meaningful audio playback transitions
        assertTrue(DeviceSnapshotCollector.hasMeaningfulStateChange(base, base.copy(audioActive = true)))
        assertTrue(DeviceSnapshotCollector.hasMeaningfulStateChange(base.copy(audioActive = true), base.copy(audioActive = false)))
        assertFalse(DeviceSnapshotCollector.hasMeaningfulStateChange(base.copy(audioActive = null), base.copy(audioActive = false)))
        assertTrue(DeviceSnapshotCollector.hasMeaningfulStateChange(base.copy(audioActive = null), base.copy(audioActive = true)))

        // Meaningful call transitions
        assertTrue(DeviceSnapshotCollector.hasMeaningfulStateChange(base, base.copy(audioInCall = true)))
        assertTrue(DeviceSnapshotCollector.hasMeaningfulStateChange(base.copy(audioInCall = true), base.copy(audioInCall = false)))
        assertFalse(DeviceSnapshotCollector.hasMeaningfulStateChange(base.copy(audioInCall = null), base.copy(audioInCall = false)))

        // Thermal transitions: ignore NONE <-> LIGHT noise, capture MODERATE+ crossings
        assertFalse(DeviceSnapshotCollector.hasMeaningfulStateChange(base, base.copy(thermalStatus = PowerManager.THERMAL_STATUS_LIGHT)))
        assertFalse(
            DeviceSnapshotCollector.hasMeaningfulStateChange(
                base.copy(thermalStatus = PowerManager.THERMAL_STATUS_LIGHT),
                base.copy(thermalStatus = PowerManager.THERMAL_STATUS_NONE)
            )
        )
        assertTrue(DeviceSnapshotCollector.hasMeaningfulStateChange(base, base.copy(thermalStatus = PowerManager.THERMAL_STATUS_MODERATE)))
        assertTrue(
            DeviceSnapshotCollector.hasMeaningfulStateChange(
                base.copy(thermalStatus = PowerManager.THERMAL_STATUS_MODERATE),
                base.copy(thermalStatus = PowerManager.THERMAL_STATUS_SEVERE)
            )
        )
        assertTrue(
            DeviceSnapshotCollector.hasMeaningfulStateChange(
                base.copy(thermalStatus = PowerManager.THERMAL_STATUS_MODERATE),
                base.copy(thermalStatus = PowerManager.THERMAL_STATUS_NONE)
            )
        )

        // Non-meaningful continuous drift must NOT bypass snapshot throttle
        assertFalse(
            DeviceSnapshotCollector.hasMeaningfulStateChange(
                base,
                base.copy(
                    ramAvailMb = 2500,
                    wifiRssiDbm = -72,
                    wifiLinkMbps = 433,
                    pressureHpa = 1011.4,
                    mediaVolumeDb = -9.0,
                    deepSleepPct = 55,
                    nightUiActive = true
                )
            )
        )
    }

    @Test
    fun attentionMetricsAnalyzer_computesPickupsDeepSessionsFragmentationGlareAndSensory() {
        val zone = ZoneOffset.UTC
        val day = LocalDate.of(2026, 12, 20)
        val dayStart = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val min = 60_000L
        val hour = 3_600_000L

        val snapNightGlare1 = baseSnapshot().copy(
            ambientLux = 2,
            brightnessPct = 55,
            audioActive = true,
            audioOutput = "bluetooth",
            mediaVolumeDb = -10.0,
            deepSleepPct = 70,
            pressureHpa = 1010.2
        )
        val snapNightGlare2 = baseSnapshot().copy(
            ambientLux = 0,
            brightnessPct = 45,
            audioActive = true,
            audioOutput = "speaker",
            mediaVolumeDb = -14.0,
            deepSleepPct = 50,
            pressureHpa = 1014.6
        )
        val snapNotGlareDarkLowBrt = baseSnapshot().copy(
            ambientLux = 1,
            brightnessPct = 30, // < 45% -> NOT glare
            audioActive = false,
            audioOutput = "speaker",
            mediaVolumeDb = -24.0, // ignored for avgVolumeDb because active audio snapshots exist
            audioInCall = true,
            audioUsage = "voice",
            deepSleepPct = 60,
            pressureHpa = 1012.0
        )
        val snapDaytimeNotGlare = baseSnapshot().copy(
            ambientLux = 2,
            brightnessPct = 80, // daytime 14:00 -> NOT night glare
            audioActive = true,
            audioOutput = "wired",
            mediaVolumeDb = -6.0
        )

        val rows = listOf(
            // Screen session 1: 8s micro-pickup (01:00:00 -> 01:00:08)
            DayTimelineEventRow(dayStart + 1 * hour, EventKind.SCREEN_INTERACTIVE, null, null, null),
            DayTimelineEventRow(dayStart + 1 * hour + 8_000L, EventKind.SCREEN_NON_INTERACTIVE, null, null, null),

            // Screen session 2: 14s micro-pickup (09:00:00 -> 09:00:14)
            DayTimelineEventRow(dayStart + 9 * hour, EventKind.SCREEN_INTERACTIVE, null, null, null),
            DayTimelineEventRow(dayStart + 9 * hour + 14_000L, EventKind.SCREEN_NON_INTERACTIVE, null, null, null),

            // Screen session 3: 3m normal session (10:00 -> 10:03)
            DayTimelineEventRow(dayStart + 10 * hour, EventKind.SCREEN_INTERACTIVE, null, null, null),
            DayTimelineEventRow(dayStart + 10 * hour + 3 * min, EventKind.SCREEN_NON_INTERACTIVE, null, null, null),

            // Screen session 4: 25m deep session (12:00 -> 12:25)
            DayTimelineEventRow(dayStart + 12 * hour, EventKind.SCREEN_INTERACTIVE, null, null, null),
            DayTimelineEventRow(dayStart + 12 * hour + 25 * min, EventKind.SCREEN_NON_INTERACTIVE, null, null, null),

            // Screen session 5: 10m deep session closed by shutdown (15:00 -> 15:10)
            DayTimelineEventRow(dayStart + 15 * hour, EventKind.SCREEN_INTERACTIVE, null, null, null),
            DayTimelineEventRow(dayStart + 15 * hour + 10 * min, EventKind.DEVICE_SHUTDOWN, null, null, null),

            // App sessions totalling 30m (0.5h) with 3 real switches (system noise ignored)
            DayTimelineEventRow(dayStart + 12 * hour + 1 * min, EventKind.ACTIVITY_RESUMED, 1L, "com.example.reader", null),
            DayTimelineEventRow(dayStart + 12 * hour + 11 * min, EventKind.ACTIVITY_PAUSED, 1L, "com.example.reader", 10 * min),
            DayTimelineEventRow(dayStart + 12 * hour + 11 * min + 500L, EventKind.ACTIVITY_RESUMED, 99L, "com.android.systemui", null),
            DayTimelineEventRow(dayStart + 12 * hour + 12 * min, EventKind.ACTIVITY_RESUMED, 2L, "com.example.chat", null),
            DayTimelineEventRow(dayStart + 12 * hour + 22 * min, EventKind.ACTIVITY_PAUSED, 2L, "com.example.chat", 10 * min),
            DayTimelineEventRow(dayStart + 12 * hour + 22 * min + 500L, EventKind.ACTIVITY_RESUMED, 1L, "com.example.reader", null),
            DayTimelineEventRow(dayStart + 12 * hour + 27 * min + 500L, EventKind.ACTIVITY_PAUSED, 1L, "com.example.reader", 5 * min),
            DayTimelineEventRow(dayStart + 12 * hour + 28 * min, EventKind.ACTIVITY_RESUMED, 3L, "com.example.notes", null),
            DayTimelineEventRow(dayStart + 12 * hour + 33 * min, EventKind.ACTIVITY_PAUSED, 3L, "com.example.notes", 5 * min),

            // Device snapshots embedded in rows (tests row-extraction path used by ProfileViewModel too!)
            DayTimelineEventRow(
                tsMs = dayStart + 2 * hour, // 02:00 -> late night glare #1
                kind = EventKind.DEVICE_SNAPSHOT,
                pkgId = null,
                pkgName = null,
                valInt = 78L,
                metaJson = DeviceSnapshotCollector.encodeMeta(snapNightGlare1)
            ),
            DayTimelineEventRow(
                tsMs = dayStart + 23 * hour, // 23:00 -> late night glare #2
                kind = EventKind.DEVICE_SNAPSHOT,
                pkgId = null,
                pkgName = null,
                valInt = 78L,
                metaJson = DeviceSnapshotCollector.encodeMeta(snapNightGlare2)
            ),
            DayTimelineEventRow(
                tsMs = dayStart + 4 * hour + 30 * min, // 04:30 -> low brightness, voice call
                kind = EventKind.DEVICE_SNAPSHOT,
                pkgId = null,
                pkgName = null,
                valInt = 78L,
                metaJson = DeviceSnapshotCollector.encodeMeta(snapNotGlareDarkLowBrt)
            ),
            DayTimelineEventRow(
                tsMs = dayStart + 14 * hour, // 14:00 -> daytime, not night glare
                kind = EventKind.DEVICE_SNAPSHOT,
                pkgId = null,
                pkgName = null,
                valInt = 78L,
                metaJson = DeviceSnapshotCollector.encodeMeta(snapDaytimeNotGlare)
            )
        )

        val metrics = AttentionMetricsAnalyzer.analyze(
            rows = rows,
            rangeStartMs = dayStart,
            rangeEndMs = dayEnd,
            zoneId = zone
        )

        assertTrue(metrics.hasAnyData)
        assertEquals(5, metrics.totalScreenSessions)
        assertEquals(2, metrics.microPickups)
        assertEquals(2, metrics.deepSessions)
        assertEquals(6.0, metrics.fragmentationPerHour, 0.05) // 3 switches / 0.5h = 6.0/h
        assertEquals(2, metrics.nightGlareSnapshots)
        assertEquals(3, metrics.activeAudioSnapshots)
        assertEquals(-10.0, metrics.avgVolumeDb ?: 0.0, 0.05) // (-10 + -14 + -6) / 3 = -10.0
        assertEquals(67, metrics.headphonesSharePct) // 2 of 3 active audio snapshots (bt + wired)
        assertEquals(1, metrics.voiceCallSnapshots)
        assertEquals(60, metrics.avgDeepSleepPct) // (70 + 50 + 60) / 3 = 60
        assertEquals(1010.2, metrics.minPressureHpa ?: 0.0, 0.01)
        assertEquals(1014.6, metrics.maxPressureHpa ?: 0.0, 0.01)
        assertEquals(4.4, metrics.pressureRangeHpa ?: 0.0, 0.01)

        // Verify DayEnvironmentAnalyzer also aggregates new hardware & radio fields
        val env = DayEnvironmentAnalyzer.analyze(
            snapshots = listOf(
                (dayStart + 2 * hour) to snapNightGlare1.copy(
                    thermalStatus = 2,
                    ramAvailMb = 2800,
                    wifiRssiDbm = -58,
                    wifiFreqMhz = 5180,
                    wifiLinkMbps = 866,
                    audioDeviceName = "Test Headset X1",
                    btBatteryPct = 80
                ),
                (dayStart + 14 * hour) to snapDaytimeNotGlare.copy(
                    thermalStatus = 1,
                    ramAvailMb = 2100,
                    cellGen = "5g"
                )
            ),
            zoneId = zone
        )
        assertEquals(2, env.maxThermalStatus)
        assertEquals(2100, env.minRamAvailMb)
        assertEquals(-58, env.latestWifiRssiDbm)
        assertEquals(5180, env.latestWifiFreqMhz)
        assertEquals(866, env.latestWifiLinkMbps)
        assertEquals("5g", env.latestCellGen)
        assertEquals("Test Headset X1", env.latestAudioDeviceName)
        assertEquals(80, env.latestBtBatteryPct)
        assertEquals("умеренный", DayEnvironmentAnalyzer.formatThermalStatusRu(env.maxThermalStatus))
        assertEquals("5G", DayEnvironmentAnalyzer.formatCellGenRu(env.latestCellGen))
    }
}
