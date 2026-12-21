package dev.kagami.telemetry.collector

import android.os.BatteryManager
import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventKind
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class ChargingTransitionMeta(
    val state: String,
    @SerialName("bat") val batteryPct: Int,
    @SerialName("chg") val chargeState: String,
    @SerialName("tmp") val tempDeciC: Int,
    @SerialName("watts") val wattsDeci: Int? = null,
    @SerialName("volt_mv") val voltageMv: Int? = null,
    @SerialName("chg_uah") val chargeCounterUah: Long? = null,
    @SerialName("bat_health") val batteryHealth: Int? = null
)

data class ChargingSession(
    val startMs: Long,
    val endMs: Long,
    val durationMs: Long,
    val startPct: Int,
    val endPct: Int,
    val chargeType: String,
    val avgWatts: Float?,
    val peakWatts: Float?,
    val peakTempC: Float?,
    val chargedMah: Int?,
    val sotSincePrevUnplugMs: Long,
    val drainPctSincePrevUnplug: Int?
)

data class DailyChargingSummary(
    val sessions: List<ChargingSession>,
    val totalChargeMs: Long,
    val currentSotSinceUnplugMs: Long,
    val lastUnplugMs: Long?,
    val isCurrentlyCharging: Boolean,
    val currentBatteryPct: Int?,
    val peakChargeWatts: Float?,
    val peakTempC: Float?,
    val batteryHealthLabel: String?
)

object ChargingSessionAnalyzer {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseTransitionMeta(metaJson: String?): ChargingTransitionMeta? {
        if (metaJson.isNullOrBlank()) return null
        return runCatching { json.decodeFromString<ChargingTransitionMeta>(metaJson) }.getOrNull()
    }

    fun analyze(
        rows: List<DayTimelineEventRow>,
        dayStartMs: Long,
        dayEndMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): DailyChargingSummary {
        val samples = ArrayList<BatterySample>()
        val pausedEvents = ArrayList<DayTimelineEventRow>()

        for (row in rows) {
            when (row.kind) {
                EventKind.CHARGING_TRANSITION -> {
                    val meta = parseTransitionMeta(row.metaJson) ?: continue
                    samples.add(
                        BatterySample(
                            tsMs = row.tsMs,
                            isTransition = true,
                            transitionState = meta.state,
                            batteryPct = meta.batteryPct,
                            chargeState = meta.chargeState,
                            tempDeciC = meta.tempDeciC,
                            wattsDeci = meta.wattsDeci,
                            chargeCounterUah = meta.chargeCounterUah,
                            batteryHealth = meta.batteryHealth
                        )
                    )
                }
                EventKind.DEVICE_SNAPSHOT -> {
                    val meta = DeviceSnapshotCollector.parseMeta(row.metaJson) ?: continue
                    samples.add(
                        BatterySample(
                            tsMs = row.tsMs,
                            isTransition = false,
                            transitionState = null,
                            batteryPct = meta.batteryPct,
                            chargeState = meta.chargeState,
                            tempDeciC = meta.tempDeciC,
                            wattsDeci = meta.batteryWattsDeci,
                            chargeCounterUah = meta.chargeCounterUah,
                            batteryHealth = meta.batteryHealth
                        )
                    )
                }
                EventKind.ACTIVITY_PAUSED -> {
                    val dur = row.valInt ?: 0L
                    if (dur > 0L && !UsageEventsCollector.isSystemNoisePackage(row.pkgName)) {
                        pausedEvents.add(row)
                    }
                }
            }
        }

        samples.sortWith(compareBy<BatterySample> { it.tsMs }.thenByDescending { it.isTransition })

        var currentBatteryPct: Int? = null
        var latestHealth: Int? = null
        for (s in samples) {
            if (s.batteryPct >= 0) currentBatteryPct = s.batteryPct
            if (s.batteryHealth != null && s.batteryHealth > 0) latestHealth = s.batteryHealth
        }

        val allSessions = ArrayList<ChargingSession>()
        var openAcc: SessionAccumulator? = null
        var prevUnplugMs: Long? = null
        var prevUnplugPct: Int? = null

        for (s in samples) {
            val indicatesCharging = if (s.isTransition) {
                s.transitionState == STATE_CONNECTED
            } else {
                s.chargeState != "none" && s.chargeState.isNotBlank()
            }

            if (indicatesCharging) {
                if (openAcc == null) {
                    openAcc = SessionAccumulator(
                        startMs = s.tsMs,
                        startPct = s.batteryPct.takeIf { it >= 0 } ?: 0,
                        chargeType = s.chargeState.takeIf { it != "none" && it.isNotBlank() } ?: "ac"
                    )
                }
                openAcc.recordSample(s)
            } else {
                if (openAcc != null) {
                    val closed = openAcc.close(
                        endMs = s.tsMs.coerceAtLeast(openAcc.startMs),
                        endSample = s,
                        prevUnplugMs = prevUnplugMs,
                        prevUnplugPct = prevUnplugPct,
                        pausedEvents = pausedEvents
                    )
                    allSessions.add(closed)
                    prevUnplugMs = closed.endMs
                    prevUnplugPct = closed.endPct
                    openAcc = null
                } else if (s.isTransition && s.transitionState == STATE_DISCONNECTED) {
                    prevUnplugMs = s.tsMs
                    prevUnplugPct = s.batteryPct.takeIf { it >= 0 }
                }
            }
        }

        val effectiveNowMs = minOf(nowMs, dayEndMs).coerceAtLeast(dayStartMs)
        val isCurrentlyCharging = openAcc != null
        if (openAcc != null) {
            val closed = openAcc.close(
                endMs = effectiveNowMs.coerceAtLeast(openAcc.startMs),
                endSample = null,
                prevUnplugMs = prevUnplugMs,
                prevUnplugPct = prevUnplugPct,
                pausedEvents = pausedEvents
            )
            allSessions.add(closed)
        }

        val daySessions = allSessions.filter { s ->
            (s.endMs > dayStartMs && s.startMs < dayEndMs) ||
                (s.startMs == s.endMs && s.startMs in dayStartMs until dayEndMs)
        }

        val totalChargeMs = daySessions.sumOf { s ->
            val clippedStart = maxOf(s.startMs, dayStartMs)
            val clippedEnd = minOf(s.endMs, dayEndMs)
            (clippedEnd - clippedStart).coerceAtLeast(0L)
        }

        val lastUnplugMs = prevUnplugMs?.takeIf { it <= effectiveNowMs }
        val currentSotSinceUnplugMs = if (!isCurrentlyCharging && lastUnplugMs != null && effectiveNowMs > lastUnplugMs) {
            computeSotMs(pausedEvents, lastUnplugMs, effectiveNowMs)
        } else {
            0L
        }

        val peakChargeWatts = daySessions.mapNotNull { it.peakWatts }.maxOrNull()
        val peakTempC = daySessions.mapNotNull { it.peakTempC }.maxOrNull()

        return DailyChargingSummary(
            sessions = daySessions,
            totalChargeMs = totalChargeMs,
            currentSotSinceUnplugMs = currentSotSinceUnplugMs,
            lastUnplugMs = lastUnplugMs,
            isCurrentlyCharging = isCurrentlyCharging,
            currentBatteryPct = currentBatteryPct,
            peakChargeWatts = peakChargeWatts,
            peakTempC = peakTempC,
            batteryHealthLabel = mapBatteryHealthLabel(latestHealth)
        )
    }

    private fun computeSotMs(
        pausedEvents: List<DayTimelineEventRow>,
        windowStartMs: Long,
        windowEndMs: Long
    ): Long {
        if (windowEndMs <= windowStartMs) return 0L
        var total = 0L
        for (ev in pausedEvents) {
            val dur = ev.valInt ?: continue
            if (dur <= 0L) continue
            val evStart = ev.tsMs - dur
            val evEnd = ev.tsMs
            val overlapStart = maxOf(evStart, windowStartMs)
            val overlapEnd = minOf(evEnd, windowEndMs)
            if (overlapEnd > overlapStart) {
                total += overlapEnd - overlapStart
            }
        }
        return total
    }

    private fun mapBatteryHealthLabel(health: Int?): String? = when (health) {
        BatteryManager.BATTERY_HEALTH_GOOD -> "Хорошее"
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Перегрев"
        BatteryManager.BATTERY_HEALTH_DEAD -> "Изношена"
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Перенапряжение"
        BatteryManager.BATTERY_HEALTH_COLD -> "Холодная"
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Ошибка"
        else -> null
    }

    private data class BatterySample(
        val tsMs: Long,
        val isTransition: Boolean,
        val transitionState: String?,
        val batteryPct: Int,
        val chargeState: String,
        val tempDeciC: Int,
        val wattsDeci: Int?,
        val chargeCounterUah: Long?,
        val batteryHealth: Int?
    )

    private class SessionAccumulator(
        val startMs: Long,
        val startPct: Int,
        var chargeType: String
    ) {
        private var lastPct: Int = startPct
        private var wattsSum: Double = 0.0
        private var wattsCount: Int = 0
        private var peakWattsDeci: Int? = null
        private var peakTempDeciC: Int? = null
        private var firstUah: Long? = null
        private var lastUah: Long? = null

        fun recordSample(s: BatterySample) {
            if (s.batteryPct >= 0) lastPct = s.batteryPct
            if (s.chargeState != "none" && s.chargeState.isNotBlank() && chargeType == "ac") {
                chargeType = s.chargeState
            }
            val w = s.wattsDeci
            if (w != null && w > 0) {
                wattsSum += w / 10.0
                wattsCount++
                if (peakWattsDeci == null || w > peakWattsDeci!!) {
                    peakWattsDeci = w
                }
            }
            if (s.tempDeciC > 0 && (peakTempDeciC == null || s.tempDeciC > peakTempDeciC!!)) {
                peakTempDeciC = s.tempDeciC
            }
            val uah = s.chargeCounterUah
            if (uah != null && uah > 0L) {
                if (firstUah == null) firstUah = uah
                lastUah = uah
            }
        }

        fun close(
            endMs: Long,
            endSample: BatterySample?,
            prevUnplugMs: Long?,
            prevUnplugPct: Int?,
            pausedEvents: List<DayTimelineEventRow>
        ): ChargingSession {
            if (endSample != null) {
                if (endSample.batteryPct >= 0) lastPct = endSample.batteryPct
                if (endSample.tempDeciC > 0 && (peakTempDeciC == null || endSample.tempDeciC > peakTempDeciC!!)) {
                    peakTempDeciC = endSample.tempDeciC
                }
                val uah = endSample.chargeCounterUah
                if (uah != null && uah > 0L) {
                    if (firstUah == null) firstUah = uah
                    lastUah = uah
                }
            }

            val durationMs = (endMs - startMs).coerceAtLeast(0L)
            val avgWatts = if (wattsCount > 0) (wattsSum / wattsCount).toFloat() else null
            val peakWatts = peakWattsDeci?.let { it / 10f }
            val peakTempC = peakTempDeciC?.let { it / 10f }
            val chargedMah = if (firstUah != null && lastUah != null && lastUah!! > firstUah!!) {
                ((lastUah!! - firstUah!!) / 1000L).toInt().takeIf { it > 0 }
            } else {
                null
            }
            val sotSincePrev = if (prevUnplugMs != null && startMs > prevUnplugMs) {
                computeSotMs(pausedEvents, prevUnplugMs, startMs)
            } else {
                0L
            }
            val drainPct = if (prevUnplugMs != null && prevUnplugPct != null && prevUnplugPct >= 0 && startPct >= 0) {
                (prevUnplugPct - startPct).coerceAtLeast(0)
            } else {
                null
            }

            return ChargingSession(
                startMs = startMs,
                endMs = endMs,
                durationMs = durationMs,
                startPct = startPct,
                endPct = lastPct,
                chargeType = chargeType,
                avgWatts = avgWatts,
                peakWatts = peakWatts,
                peakTempC = peakTempC,
                chargedMah = chargedMah,
                sotSincePrevUnplugMs = sotSincePrev,
                drainPctSincePrevUnplug = drainPct
            )
        }
    }

    private const val STATE_CONNECTED = "connected"
    private const val STATE_DISCONNECTED = "disconnected"
}
