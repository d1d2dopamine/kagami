package dev.kagami.telemetry.data.net

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
data class AppNetworkTrafficEntry(
    val pkgName: String,
    val wifiBytes: Long,
    val mobileBytes: Long
) {
    val totalBytes: Long
        get() = wifiBytes + mobileBytes
}

@Serializable
data class DailyNetworkTraffic(
    val dayKey: String,
    val updatedTsMs: Long,
    val totalWifiBytes: Long,
    val totalMobileBytes: Long,
    val apps: List<AppNetworkTrafficEntry>
) {
    val totalBytes: Long
        get() = totalWifiBytes + totalMobileBytes
}

class NetworkTrafficStore internal constructor(
    private val netDir: File
) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, NET_DIR_NAME))

    private val trafficFile = File(netDir, TRAFFIC_FILE_NAME)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _dailyTraffic = MutableStateFlow(loadFromDisk())
    val dailyTraffic: StateFlow<Map<String, DailyNetworkTraffic>> = _dailyTraffic.asStateFlow()

    private fun loadFromDisk(): Map<String, DailyNetworkTraffic> {
        if (!trafficFile.exists() || trafficFile.length() <= 0L) return emptyMap()
        return runCatching {
            val out = LinkedHashMap<String, DailyNetworkTraffic>()
            trafficFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { raw ->
                    val trimmed = raw.trim()
                    if (trimmed.isNotEmpty()) {
                        runCatching {
                            json.decodeFromString(DailyNetworkTraffic.serializer(), trimmed)
                        }.getOrNull()?.let { day ->
                            out[day.dayKey] = day
                        }
                    }
                }
            }
            out.toSortedMap()
        }.getOrDefault(emptyMap())
    }

    @Synchronized
    fun upsert(day: DailyNetworkTraffic) {
        val updated = LinkedHashMap(_dailyTraffic.value)
        updated[day.dayKey] = day
        val sorted = updated.toSortedMap()
        persistAtomic(sorted.values)
        _dailyTraffic.value = sorted
    }

    @Synchronized
    fun mergeFromJsonl(jsonl: String): Int {
        if (jsonl.isBlank()) return 0
        val current = LinkedHashMap(_dailyTraffic.value)
        var mergedCount = 0
        jsonl.lineSequence().forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty()) {
                val parsed = runCatching {
                    json.decodeFromString(DailyNetworkTraffic.serializer(), trimmed)
                }.getOrNull()
                if (parsed != null) {
                    val existing = current[parsed.dayKey]
                    if (existing == null || parsed.updatedTsMs > existing.updatedTsMs) {
                        current[parsed.dayKey] = parsed
                        mergedCount++
                    }
                }
            }
        }
        if (mergedCount > 0) {
            val sorted = current.toSortedMap()
            persistAtomic(sorted.values)
            _dailyTraffic.value = sorted
        }
        return mergedCount
    }

    fun exportJsonl(): String {
        val values = _dailyTraffic.value.toSortedMap().values
        if (values.isEmpty()) return ""
        return buildString {
            for (day in values) {
                append(json.encodeToString(DailyNetworkTraffic.serializer(), day))
                append('\n')
            }
        }
    }

    private fun persistAtomic(days: Collection<DailyNetworkTraffic>) {
        if (!netDir.exists()) netDir.mkdirs()
        val tmp = File(netDir, "$TRAFFIC_FILE_NAME.tmp")
        tmp.bufferedWriter(Charsets.UTF_8).use { writer ->
            for (day in days) {
                writer.write(json.encodeToString(DailyNetworkTraffic.serializer(), day))
                writer.newLine()
            }
        }
        if (!tmp.renameTo(trafficFile)) {
            Files.move(tmp.toPath(), trafficFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        const val NET_DIR_NAME: String = "net"
        private const val TRAFFIC_FILE_NAME: String = "daily_traffic.jsonl"
    }
}
