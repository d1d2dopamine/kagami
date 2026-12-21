package dev.kagami.telemetry.geo

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Dedicated local store for Douglas-Peucker simplified trip polylines (`filesDir/geo/trips_geo.jsonl`).
 *
 * Kept strictly outside the frozen Room v1 database so:
 * - Room v1 schema and existing user data stay 100% untouched;
 * - Raw coordinate polylines are physically isolated from `events` (`k=70`/`k=71` store only zone
 *   names & summary metrics, zero lat/lon);
 * - Opt-in `trips_geo.jsonl.gz` export and restore stay fast, atomic, and bounded.
 */
class GeoTripTrackStore(context: Context) {
    private val geoDir = File(context.applicationContext.filesDir, GeoZoneStore.GEO_DIR_NAME)
    private val tripsFile = File(geoDir, TRIPS_FILE_NAME)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _trips = MutableStateFlow(loadFromDisk())
    val trips: StateFlow<List<StoredGeoTrip>> = _trips.asStateFlow()

    private fun loadFromDisk(): List<StoredGeoTrip> {
        if (!tripsFile.exists() || tripsFile.length() <= 0L) return emptyList()
        return runCatching {
            val out = ArrayList<StoredGeoTrip>()
            tripsFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { raw ->
                    val trimmed = raw.trim()
                    if (trimmed.isNotEmpty()) {
                        runCatching {
                            json.decodeFromString(StoredGeoTrip.serializer(), trimmed)
                        }.getOrNull()?.let { out += it }
                    }
                }
            }
            out.sortedByDescending { it.endMs }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun appendTrip(trip: StoredGeoTrip): StoredGeoTrip {
        val current = _trips.value
        val existingIdx = current.indexOfFirst { it.tripId == trip.tripId }
        val clustered = if (existingIdx >= 0) {
            trip
        } else {
            val cid = FrequentRouteClusterer.assignClusterId(trip, current)
            trip.copy(routeClusterId = cid)
        }
        val updated = if (existingIdx >= 0) {
            current.toMutableList().apply { this[existingIdx] = clustered }
        } else {
            (listOf(clustered) + current).sortedByDescending { it.endMs }
        }
        persistAtomic(updated)
        _trips.value = updated
        return clustered
    }

    @Synchronized
    fun importTripsGzip(gzipFile: File): Int {
        if (!gzipFile.exists() || gzipFile.length() <= 0L) return 0
        val parsed = ArrayList<StoredGeoTrip>()
        BufferedReader(
            InputStreamReader(GZIPInputStream(FileInputStream(gzipFile)), Charsets.UTF_8)
        ).use { reader ->
            reader.lineSequence().forEach { raw ->
                val trimmed = raw.trim()
                if (trimmed.isNotEmpty()) {
                    runCatching {
                        json.decodeFromString(StoredGeoTrip.serializer(), trimmed)
                    }.getOrNull()?.let { parsed += it }
                }
            }
        }
        if (parsed.isEmpty()) return 0
        val byId = LinkedHashMap<String, StoredGeoTrip>()
        for (t in _trips.value) byId[t.tripId] = t
        var added = 0
        for (t in parsed) {
            if (!byId.containsKey(t.tripId)) {
                byId[t.tripId] = t
                added++
            }
        }
        if (added > 0) {
            val merged = byId.values.sortedByDescending { it.endMs }
            persistAtomic(merged)
            _trips.value = merged
        }
        return added
    }

    /**
     * Writes all stored trips as gzipped JSONL to [targetFile]. Returns number of trips written.
     */
    fun writeTripsGzip(targetFile: File): Int {
        val snapshot = _trips.value.sortedBy { it.startMs }
        if (snapshot.isEmpty()) return 0
        BufferedWriter(
            OutputStreamWriter(
                GZIPOutputStream(BufferedOutputStream(FileOutputStream(targetFile))),
                Charsets.UTF_8
            )
        ).use { writer ->
            for (trip in snapshot) {
                writer.write(json.encodeToString(StoredGeoTrip.serializer(), trip))
                writer.newLine()
            }
        }
        return snapshot.size
    }

    fun tripsInRange(fromMs: Long, untilMs: Long): List<StoredGeoTrip> =
        _trips.value.filter { it.endMs > fromMs && it.startMs < untilMs }

    fun totalBytesOnDisk(): Long = if (tripsFile.exists()) tripsFile.length() else 0L

    private fun persistAtomic(list: List<StoredGeoTrip>) {
        runCatching {
            if (!geoDir.exists()) geoDir.mkdirs()
            val tmp = File(geoDir, "$TRIPS_FILE_NAME.tmp")
            BufferedWriter(OutputStreamWriter(FileOutputStream(tmp), Charsets.UTF_8)).use { w ->
                for (trip in list) {
                    w.write(json.encodeToString(StoredGeoTrip.serializer(), trip))
                    w.newLine()
                }
            }
            if (!tmp.renameTo(tripsFile)) {
                tmp.copyTo(tripsFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    companion object {
        const val TRIPS_FILE_NAME = "trips_geo.jsonl"
    }
}
