package dev.kagami.telemetry.collector

import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventKind
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Pure read-only attention & sensory metrics derived from existing Room events
 * (`UsageEvents` screen/app lifecycle + `DEVICE_SNAPSHOT` k=40 rows) at 0% battery cost.
 */
data class AttentionSensorySummary(
    val microPickups: Int = 0,
    val deepSessions: Int = 0,
    val totalScreenSessions: Int = 0,
    val fragmentationPerHour: Double = 0.0,
    val nightGlareSnapshots: Int = 0,
    val activeAudioSnapshots: Int = 0,
    val avgVolumeDb: Double? = null,
    val headphonesSharePct: Int? = null,
    val voiceCallSnapshots: Int = 0,
    val avgDeepSleepPct: Int? = null,
    val minPressureHpa: Double? = null,
    val maxPressureHpa: Double? = null,
    val pressureRangeHpa: Double? = null
) {
    val hasAttentionData: Boolean
        get() = totalScreenSessions > 0 || fragmentationPerHour > 0.0 || nightGlareSnapshots > 0

    val hasSensoryData: Boolean
        get() = activeAudioSnapshots > 0 ||
            avgVolumeDb != null ||
            headphonesSharePct != null ||
            voiceCallSnapshots > 0 ||
            avgDeepSleepPct != null ||
            pressureRangeHpa != null ||
            nightGlareSnapshots > 0

    val hasAnyData: Boolean
        get() = hasAttentionData || hasSensoryData
}

object AttentionMetricsAnalyzer {

    const val MICRO_PICKUP_MAX_MS: Long = 15_000L
    const val DEEP_SESSION_MIN_MS: Long = 10L * 60L * 1000L
    const val MAX_VALID_SCREEN_SESSION_MS: Long = 8L * 60L * 60L * 1000L
    const val MIN_ACTIVE_HOURS_FOR_FRAGMENTATION: Double = 0.1
    const val NIGHT_GLARE_MAX_LUX: Int = 4
    const val NIGHT_GLARE_MIN_BRIGHTNESS_PCT: Int = 45

    private val HEADPHONES_OUTPUTS = setOf("bluetooth", "wired", "usb")

    /**
     * Analyzes a time range `[rangeStartMs, rangeEndMs)` from existing Room timeline rows
     * and optional pre-parsed `DEVICE_SNAPSHOT` rows. If [snapshots] is null, `k=40` rows are
     * extracted directly from [rows].
     */
    fun analyze(
        rows: List<DayTimelineEventRow>,
        rangeStartMs: Long,
        rangeEndMs: Long,
        snapshots: List<Pair<Long, DeviceSnapshotMeta>>? = null,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): AttentionSensorySummary {
        val inRangeRows = rows
            .asSequence()
            .filter { it.tsMs in rangeStartMs until rangeEndMs }
            .sortedBy { it.tsMs }
            .toList()

        // 1. Screen-on session lengths -> microPickups (<15s) & deepSessions (>=10m)
        var openScreenStartMs: Long? = null
        var microPickups = 0
        var deepSessions = 0
        var totalScreenSessions = 0

        for (row in inRangeRows) {
            when (row.kind) {
                EventKind.SCREEN_INTERACTIVE -> {
                    if (openScreenStartMs == null) {
                        openScreenStartMs = row.tsMs
                    }
                }
                EventKind.SCREEN_NON_INTERACTIVE,
                EventKind.DEVICE_SHUTDOWN -> {
                    val start = openScreenStartMs
                    if (start != null) {
                        val durMs = row.tsMs - start
                        if (durMs in 0L..MAX_VALID_SCREEN_SESSION_MS) {
                            totalScreenSessions++
                            if (durMs < MICRO_PICKUP_MAX_MS) {
                                microPickups++
                            } else if (durMs >= DEEP_SESSION_MIN_MS) {
                                deepSessions++
                            }
                        }
                        openScreenStartMs = null
                    }
                }
                EventKind.DEVICE_STARTUP -> {
                    openScreenStartMs = null
                }
            }
        }

        // 2. Fragmentation: non-noise app switches per active screen hour
        val appSpans = SummaryAggregator.resolveAppSessionSpans(rows, rangeStartMs, rangeEndMs)
        val totalScreenMs = appSpans.sumOf { it.durationMs }
        var appSwitches = 0
        var lastAppKey: String? = null
        for (row in inRangeRows) {
            if (row.kind != EventKind.ACTIVITY_RESUMED) continue
            if (UsageEventsCollector.isSystemNoisePackage(row.pkgName)) continue
            val key = row.pkgName?.takeIf { it.isNotBlank() } ?: row.pkgId?.toString() ?: continue
            if (lastAppKey != null && key != lastAppKey) {
                appSwitches++
            }
            lastAppKey = key
        }
        val activeHours = totalScreenMs.toDouble() / 3_600_000.0
        val fragmentationPerHour = if (activeHours >= MIN_ACTIVE_HOURS_FOR_FRAGMENTATION) {
            round1(appSwitches.toDouble() / activeHours)
        } else {
            0.0
        }

        // 3. Sensory, glare, audio, deep sleep & barometric metrics from k=40 snapshots
        val effectiveSnapshots = snapshots ?: inRangeRows.mapNotNull { row ->
            if (row.kind != EventKind.DEVICE_SNAPSHOT) return@mapNotNull null
            val meta = DeviceSnapshotCollector.parseMeta(row.metaJson) ?: return@mapNotNull null
            row.tsMs to meta
        }

        var nightGlareSnapshots = 0
        var activeAudioSnapshots = 0
        var activeHeadphonesSnapshots = 0
        var totalHeadphonesSnapshots = 0
        var voiceCallSnapshots = 0
        val activeVolDbs = ArrayList<Double>()
        val allVolDbs = ArrayList<Double>()
        val deepSleepValues = ArrayList<Int>()
        val pressures = ArrayList<Double>()

        for ((ts, snap) in effectiveSnapshots) {
            if (ts !in rangeStartMs until rangeEndMs) continue

            val hour = Instant.ofEpochMilli(ts).atZone(zoneId).hour
            val isLateHour = hour >= 22 || hour <= 4
            val lux = snap.ambientLux
            val brtPct = snap.brightnessPct
            if (isLateHour &&
                lux != null && lux in 0..NIGHT_GLARE_MAX_LUX &&
                brtPct != null && brtPct >= NIGHT_GLARE_MIN_BRIGHTNESS_PCT
            ) {
                nightGlareSnapshots++
            }

            val isHeadphones = snap.audioOutput in HEADPHONES_OUTPUTS
            if (isHeadphones) totalHeadphonesSnapshots++

            val volDb = snap.mediaVolumeDb?.takeIf { it.isFinite() }
            if (volDb != null) allVolDbs += volDb

            if (snap.audioActive == true) {
                activeAudioSnapshots++
                if (isHeadphones) activeHeadphonesSnapshots++
                if (volDb != null) activeVolDbs += volDb
            }

            if (snap.audioInCall == true || snap.audioUsage == "voice") {
                voiceCallSnapshots++
            }

            snap.deepSleepPct?.takeIf { it in 0..100 }?.let { deepSleepValues += it }
            snap.pressureHpa?.takeIf { it.isFinite() && it in 300.0..1200.0 }?.let { pressures += it }
        }

        val effectiveVolDbs = activeVolDbs.ifEmpty { allVolDbs }
        val avgVolumeDb = effectiveVolDbs.takeIf { it.isNotEmpty() }?.average()?.let(::round1)

        val validSnapshotCount = effectiveSnapshots.count { it.first in rangeStartMs until rangeEndMs }
        val headphonesSharePct = when {
            activeAudioSnapshots > 0 ->
                ((activeHeadphonesSnapshots * 100.0) / activeAudioSnapshots).roundToInt().coerceIn(0, 100)
            validSnapshotCount > 0 ->
                ((totalHeadphonesSnapshots * 100.0) / validSnapshotCount).roundToInt().coerceIn(0, 100)
            else -> null
        }

        val avgDeepSleepPct = deepSleepValues.takeIf { it.isNotEmpty() }?.average()?.roundToInt()?.coerceIn(0, 100)
        val minPressure = pressures.minOrNull()?.let(::round1)
        val maxPressure = pressures.maxOrNull()?.let(::round1)
        val pressureRange = if (minPressure != null && maxPressure != null) {
            round1((maxPressure - minPressure).coerceAtLeast(0.0))
        } else {
            null
        }

        return AttentionSensorySummary(
            microPickups = microPickups,
            deepSessions = deepSessions,
            totalScreenSessions = totalScreenSessions,
            fragmentationPerHour = fragmentationPerHour,
            nightGlareSnapshots = nightGlareSnapshots,
            activeAudioSnapshots = activeAudioSnapshots,
            avgVolumeDb = avgVolumeDb,
            headphonesSharePct = headphonesSharePct,
            voiceCallSnapshots = voiceCallSnapshots,
            avgDeepSleepPct = avgDeepSleepPct,
            minPressureHpa = minPressure,
            maxPressureHpa = maxPressure,
            pressureRangeHpa = pressureRange
        )
    }

    private fun round1(value: Double): Double = (value * 10.0).roundToInt() / 10.0
}
