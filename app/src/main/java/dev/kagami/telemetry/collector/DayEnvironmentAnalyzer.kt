package dev.kagami.telemetry.collector

import dev.kagami.telemetry.ui.home.DayExtraTelemetry
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Aggregated passive environment & hardware telemetry for a single day,
 * derived purely from existing `k=40` DeviceSnapshot events + orientation/notification rows.
 */
data class DayEnvironmentSummary(
    val sampleCount: Int = 0,
    val luxHourlyAvg: List<Int?> = List(24) { null },
    val minLux: Int? = null,
    val avgLux: Int? = null,
    val maxLux: Int? = null,
    val latestLux: Int? = null,
    val minBatteryPct: Int? = null,
    val maxBatteryPct: Int? = null,
    val latestBatteryPct: Int? = null,
    val avgChargeWatts: Double? = null,
    val peakChargeWatts: Double? = null,
    val avgDischargeWatts: Double? = null,
    val batteryCycleCount: Int? = null,
    val maxTempC: Double? = null,
    val latestTempC: Double? = null,
    val refreshRatesHz: List<Int> = emptyList(),
    val latestRefreshHz: Int? = null,
    val dayWifiMb: Int = 0,
    val dayCellMb: Int = 0,
    val latestAudioDetail: String? = null,
    val latestAudioDeviceName: String? = null,
    val latestBtBatteryPct: Int? = null,
    val latestMediaVolPct: Int? = null,
    val latestMediaVolDb: Double? = null,
    val latestRingVolPct: Int? = null,
    val maxThermalStatus: Int? = null,
    val minRamAvailMb: Int? = null,
    val latestWifiRssiDbm: Int? = null,
    val latestWifiFreqMhz: Int? = null,
    val latestWifiLinkMbps: Int? = null,
    val latestCellGen: String? = null,
    val dndSamples: Int = 0,
    val landscapeMinutes: Int = 0,
    val notificationPulses: Int = 0
) {
    val totalTrafficMb: Int get() = dayWifiMb + dayCellMb

    val hasAnyData: Boolean
        get() = sampleCount > 0 || landscapeMinutes > 0 || notificationPulses > 0
}

object DayEnvironmentAnalyzer {

    fun analyze(
        snapshots: List<Pair<Long, DeviceSnapshotMeta>>,
        extra: DayExtraTelemetry = DayExtraTelemetry(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): DayEnvironmentSummary {
        if (snapshots.isEmpty()) {
            return DayEnvironmentSummary(
                landscapeMinutes = extra.landscapeMinutes,
                notificationPulses = extra.notificationPulses
            )
        }

        val sorted = snapshots.sortedBy { it.first }
        val luxSum = LongArray(24)
        val luxCnt = IntArray(24)
        val allLux = mutableListOf<Int>()
        val allBat = mutableListOf<Int>()
        val chargeWatts = mutableListOf<Double>()
        val dischargeWatts = mutableListOf<Double>()
        val refreshSet = linkedSetOf<Int>()
        var maxCycle: Int? = null
        var maxTempDeci: Int? = null
        var maxThermal: Int? = null
        var minRamMb: Int? = null
        var maxWifiMb = 0
        var maxCellMb = 0
        var dndCount = 0

        for ((ts, snap) in sorted) {
            val hour = Instant.ofEpochMilli(ts).atZone(zoneId).hour.coerceIn(0, 23)
            allBat += snap.batteryPct
            if (snap.tempDeciC > 0) {
                maxTempDeci = maxOf(maxTempDeci ?: snap.tempDeciC, snap.tempDeciC)
            }
            snap.thermalStatus?.takeIf { it in 0..6 }?.let { t ->
                maxThermal = maxOf(maxThermal ?: t, t)
            }
            snap.ramAvailMb?.takeIf { it >= 0 }?.let { mb ->
                minRamMb = minOf(minRamMb ?: mb, mb)
            }
            snap.ambientLux?.let { lux ->
                if (lux >= 0) {
                    allLux += lux
                    luxSum[hour] += lux.toLong()
                    luxCnt[hour]++
                }
            }
            snap.batteryWattsDeci?.let { deci ->
                val watts = deci / 10.0
                when {
                    snap.chargeState != "none" && watts > 0.1 -> chargeWatts += watts
                    watts < -0.1 -> dischargeWatts += abs(watts)
                    snap.chargeState == "none" && watts > 0.1 -> dischargeWatts += watts
                }
            }
            snap.batteryCycleCount?.takeIf { it > 0 }?.let { c ->
                maxCycle = maxOf(maxCycle ?: c, c)
            }
            snap.displayRefreshHz?.takeIf { it > 0 }?.let { hz ->
                refreshSet += hz
            }
            snap.dayWifiMb?.takeIf { it >= 0 }?.let { mb ->
                if (mb > maxWifiMb) maxWifiMb = mb
            }
            snap.dayCellMb?.takeIf { it >= 0 }?.let { mb ->
                if (mb > maxCellMb) maxCellMb = mb
            }
            if (snap.dndActive == true) dndCount++
        }

        val latest = sorted.last().second
        val luxHourly = List(24) { h ->
            if (luxCnt[h] > 0) (luxSum[h] / luxCnt[h]).toInt() else null
        }

        fun round1(value: Double): Double = (value * 10.0).roundToInt() / 10.0

        return DayEnvironmentSummary(
            sampleCount = sorted.size,
            luxHourlyAvg = luxHourly,
            minLux = allLux.minOrNull(),
            avgLux = allLux.takeIf { it.isNotEmpty() }?.average()?.roundToInt(),
            maxLux = allLux.maxOrNull(),
            latestLux = sorted.lastOrNull { it.second.ambientLux != null }?.second?.ambientLux,
            minBatteryPct = allBat.minOrNull(),
            maxBatteryPct = allBat.maxOrNull(),
            latestBatteryPct = latest.batteryPct,
            avgChargeWatts = chargeWatts.takeIf { it.isNotEmpty() }?.average()?.let(::round1),
            peakChargeWatts = chargeWatts.maxOrNull()?.let(::round1),
            avgDischargeWatts = dischargeWatts.takeIf { it.isNotEmpty() }?.average()?.let(::round1),
            batteryCycleCount = maxCycle,
            maxTempC = maxTempDeci?.let { round1(it / 10.0) },
            latestTempC = latest.tempDeciC.takeIf { it > 0 }?.let { round1(it / 10.0) },
            refreshRatesHz = refreshSet.sorted(),
            latestRefreshHz = latest.displayRefreshHz,
            dayWifiMb = maxWifiMb,
            dayCellMb = maxCellMb,
            latestAudioDetail = latest.audioDetail ?: latest.audioOutput,
            latestAudioDeviceName = sorted.lastOrNull { !it.second.audioDeviceName.isNullOrBlank() }?.second?.audioDeviceName,
            latestBtBatteryPct = sorted.lastOrNull { it.second.btBatteryPct != null }?.second?.btBatteryPct,
            latestMediaVolPct = latest.mediaVolumePct,
            latestMediaVolDb = sorted.lastOrNull { it.second.mediaVolumeDb != null }?.second?.mediaVolumeDb,
            latestRingVolPct = latest.ringVolumePct,
            maxThermalStatus = maxThermal,
            minRamAvailMb = minRamMb,
            latestWifiRssiDbm = sorted.lastOrNull { it.second.wifiRssiDbm != null }?.second?.wifiRssiDbm,
            latestWifiFreqMhz = sorted.lastOrNull { it.second.wifiFreqMhz != null }?.second?.wifiFreqMhz,
            latestWifiLinkMbps = sorted.lastOrNull { it.second.wifiLinkMbps != null }?.second?.wifiLinkMbps,
            latestCellGen = sorted.lastOrNull { !it.second.cellGen.isNullOrBlank() }?.second?.cellGen,
            dndSamples = dndCount,
            landscapeMinutes = extra.landscapeMinutes,
            notificationPulses = extra.notificationPulses
        )
    }

    fun formatThermalStatusRu(level: Int?): String? = when (level) {
        0 -> "норма"
        1 -> "лёгкий"
        2 -> "умеренный"
        3 -> "сильный"
        4 -> "критический"
        5 -> "аварийный"
        6 -> "отключение"
        else -> null
    }

    fun formatCellGenRu(gen: String?): String? = when (gen?.lowercase()) {
        "5g" -> "5G"
        "lte" -> "LTE"
        "3g" -> "3G"
        "2g" -> "2G"
        else -> null
    }

    fun formatAudioDetailRu(raw: String?): String = when (raw?.lowercase()) {
        "bt_le_audio" -> "BT LE Audio"
        "bt_a2dp", "bluetooth" -> "Bluetooth"
        "wired" -> "проводные"
        "usb" -> "USB аудио"
        "speaker" -> "динамик"
        null, "" -> "—"
        else -> raw
    }
}
