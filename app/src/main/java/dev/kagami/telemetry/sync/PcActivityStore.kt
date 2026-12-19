package dev.kagami.telemetry.sync

import android.content.Context
import dev.kagami.telemetry.collector.UsageEventsCollector
import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate

@Serializable
data class PcAppUsageDto(
    @SerialName("name") val name: String,
    @SerialName("ms") val ms: Long
)

@Serializable
data class PcDayActivityDto(
    @SerialName("active_ms") val activeMs: Long = 0L,
    @SerialName("intervals") val intervals: List<List<Long>> = emptyList(),
    @SerialName("top_apps") val topApps: List<PcAppUsageDto> = emptyList()
)

@Serializable
data class PcActivityPayloadDto(
    @SerialName("ok") val ok: Boolean = true,
    @SerialName("schema") val schema: Int = 1,
    @SerialName("tz_offset_min") val tzOffsetMin: Int = 0,
    @SerialName("generated_at_ms") val generatedAtMs: Long = 0L,
    @SerialName("days") val days: Map<String, PcDayActivityDto> = emptyMap()
)

data class DualScreenDaySplit(
    val phoneTotalMs: Long,
    val pcTotalMs: Long,
    val phoneOnlyMs: Long,
    val pcOnlyMs: Long,
    val overlapMs: Long,
    val unionTotalMs: Long,
    val pcHourlyMs: List<Long>,
    val overlapHourlyMs: List<Long>,
    val pcTopApps: List<PcAppUsageDto>
) {
    val hasPcData: Boolean get() = pcTotalMs > 0L
}

/**
 * Local-only cache for PC activity intervals pulled from `hitaru sync-server` over pinned-TLS LAN.
 * Stored as a plain JSON file under `filesDir` — keeps Room v1 schema 100% frozen.
 */
class PcActivityStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, FILE_NAME)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _payload = MutableStateFlow(load())
    val payload: StateFlow<PcActivityPayloadDto?> = _payload.asStateFlow()

    private fun load(): PcActivityPayloadDto? {
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching {
            json.decodeFromString(PcActivityPayloadDto.serializer(), file.readText())
        }.getOrNull()
    }

    @Synchronized
    fun saveFromRawJson(rawJson: String): Boolean {
        val parsed = runCatching {
            json.decodeFromString(PcActivityPayloadDto.serializer(), rawJson)
        }.getOrNull() ?: return false
        if (!parsed.ok) return false
        val mergedDays = LinkedHashMap<String, PcDayActivityDto>()
        _payload.value?.days?.let { mergedDays.putAll(it) }
        mergedDays.putAll(parsed.days)
        // Keep last 45 days so the cache file stays tiny (< 80 KB)
        val trimmed = mergedDays.entries
            .sortedByDescending { it.key }
            .take(45)
            .associate { it.key to it.value }
        val next = parsed.copy(days = trimmed)
        runCatching {
            val tmp = File(file.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(json.encodeToString(next))
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
        _payload.value = next
        return true
    }

    fun getDay(date: LocalDate): PcDayActivityDto? = _payload.value?.days?.get(date.toString())

    companion object {
        private const val FILE_NAME = "pc_activity_cache.json"
    }
}

/**
 * Pure deterministic interval algebra for separating:
 * - Phone-only screen time (`P \ C`)
 * - PC-only screen time (`C \ P`)
 * - Simultaneous dual-screen time (`P ∩ C`)
 * - Deduplicated total screen time (`P ∪ C`)
 */
object DualScreenAnalyzer {

    fun computeDaySplit(
        dayRows: List<DayTimelineEventRow>,
        pcDay: PcDayActivityDto?,
        dayStartMs: Long,
        dayEndMs: Long
    ): DualScreenDaySplit? {
        if (pcDay == null || pcDay.intervals.isEmpty()) return null

        val rawPhone = ArrayList<Pair<Long, Long>>()
        for (row in dayRows) {
            if (row.kind != EventKind.ACTIVITY_PAUSED) continue
            val dur = row.valInt ?: continue
            if (dur <= 0L || UsageEventsCollector.isSystemNoisePackage(row.pkgName)) continue
            val s = (row.tsMs - dur).coerceAtLeast(dayStartMs)
            val e = row.tsMs.coerceAtMost(dayEndMs)
            if (e > s) rawPhone += s to e
        }

        val rawPc = pcDay.intervals.mapNotNull { pair ->
            if (pair.size != 2) return@mapNotNull null
            val s = pair[0].coerceAtLeast(dayStartMs)
            val e = pair[1].coerceAtMost(dayEndMs)
            if (e > s) s to e else null
        }

        return computeFromIntervals(
            phoneRaw = rawPhone,
            pcRaw = rawPc,
            dayStartMs = dayStartMs,
            dayEndMs = dayEndMs,
            pcTopApps = pcDay.topApps
        )
    }

    fun computeFromIntervals(
        phoneRaw: List<Pair<Long, Long>>,
        pcRaw: List<Pair<Long, Long>>,
        dayStartMs: Long,
        dayEndMs: Long,
        pcTopApps: List<PcAppUsageDto> = emptyList()
    ): DualScreenDaySplit {
        val phone = mergeIntervals(phoneRaw)
        val pc = mergeIntervals(pcRaw)
        val overlap = intersectIntervals(phone, pc)

        val phoneTotal = sumDuration(phone)
        val pcTotal = sumDuration(pc)
        val overlapMs = sumDuration(overlap)
        val phoneOnly = (phoneTotal - overlapMs).coerceAtLeast(0L)
        val pcOnly = (pcTotal - overlapMs).coerceAtLeast(0L)
        val unionTotal = phoneOnly + pcOnly + overlapMs

        val pcHourly = bucketHourly(pc, dayStartMs, dayEndMs)
        val overlapHourly = bucketHourly(overlap, dayStartMs, dayEndMs)

        return DualScreenDaySplit(
            phoneTotalMs = phoneTotal,
            pcTotalMs = pcTotal,
            phoneOnlyMs = phoneOnly,
            pcOnlyMs = pcOnly,
            overlapMs = overlapMs,
            unionTotalMs = unionTotal,
            pcHourlyMs = pcHourly,
            overlapHourlyMs = overlapHourly,
            pcTopApps = pcTopApps
        )
    }

    internal fun mergeIntervals(raw: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
        val valid = raw.filter { it.second > it.first }.sortedWith(compareBy({ it.first }, { it.second }))
        if (valid.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Long, Long>>(valid.size)
        var curS = valid[0].first
        var curE = valid[0].second
        for (i in 1 until valid.size) {
            val (s, e) = valid[i]
            if (s <= curE) {
                if (e > curE) curE = e
            } else {
                out += curS to curE
                curS = s
                curE = e
            }
        }
        out += curS to curE
        return out
    }

    internal fun intersectIntervals(
        a: List<Pair<Long, Long>>,
        b: List<Pair<Long, Long>>
    ): List<Pair<Long, Long>> {
        if (a.isEmpty() || b.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Long, Long>>()
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) {
            val s = maxOf(a[i].first, b[j].first)
            val e = minOf(a[i].second, b[j].second)
            if (e > s) out += s to e
            if (a[i].second < b[j].second) i++ else j++
        }
        return out
    }

    private fun sumDuration(intervals: List<Pair<Long, Long>>): Long =
        intervals.sumOf { (s, e) -> (e - s).coerceAtLeast(0L) }

    private fun bucketHourly(
        intervals: List<Pair<Long, Long>>,
        dayStartMs: Long,
        dayEndMs: Long
    ): List<Long> {
        val hourMs = 3_600_000L
        val out = LongArray(24)
        for ((rawS, rawE) in intervals) {
            var cursor = rawS.coerceAtLeast(dayStartMs)
            val end = rawE.coerceAtMost(dayEndMs)
            while (cursor < end) {
                val h = ((cursor - dayStartMs) / hourMs).toInt().coerceIn(0, 23)
                val bucketEnd = dayStartMs + (h + 1L) * hourMs
                val sliceEnd = minOf(end, bucketEnd)
                out[h] = (out[h] + (sliceEnd - cursor).coerceAtLeast(0L)).coerceAtMost(hourMs)
                cursor = sliceEnd
            }
        }
        return out.toList()
    }
}
