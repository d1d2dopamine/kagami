package dev.kagami.telemetry.geo

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Locale

/**
 * Atomic local persistence for the user's offline geozones (`filesDir/geo/zones.geojson`).
 * Supports importing/exporting standard GeoJSON FeatureCollections and quick in-app creation
 * ("Запомнить текущее место") without touching the frozen Room v1 database.
 */
class GeoZoneStore(context: Context) {
    private val geoDir = File(context.applicationContext.filesDir, GEO_DIR_NAME)
    private val zonesFile = File(geoDir, ZONES_FILE_NAME)

    private val _zones = MutableStateFlow(loadFromDisk())
    val zones: StateFlow<List<GeoZone>> = _zones.asStateFlow()

    private fun loadFromDisk(): List<GeoZone> {
        if (!zonesFile.exists() || zonesFile.length() <= 0L) return emptyList()
        return runCatching {
            GeoJsonCodec.parseFeatureCollection(zonesFile.readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun replaceAll(newZones: List<GeoZone>): Int {
        persistAtomic(newZones)
        _zones.value = newZones
        return newZones.size
    }

    @Synchronized
    fun importGeoJson(rawJson: String, mergeWithExisting: Boolean = false): Int {
        val parsed = GeoJsonCodec.parseFeatureCollection(rawJson)
        val finalList = if (!mergeWithExisting) {
            parsed
        } else {
            val byId = LinkedHashMap<String, GeoZone>()
            for (z in _zones.value) byId[z.id] = z
            for (z in parsed) byId[z.id] = z
            byId.values.toList()
        }
        persistAtomic(finalList)
        _zones.value = finalList
        return parsed.size
    }

    @Synchronized
    fun importGeoJsonPreservingHome(rawJson: String): Int {
        val parsed = GeoJsonCodec.parseFeatureCollection(rawJson)
        if (parsed.isEmpty()) return 0
        val finalList = mergeZonesPreservingHome(_zones.value, parsed)
        persistAtomic(finalList)
        _zones.value = finalList
        return finalList.size
    }

    @Synchronized
    fun upsertCircleZone(
        label: String,
        category: GeoCategory,
        lat: Double,
        lon: Double,
        radiusM: Double,
        explicitId: String? = null,
        priority: Int = category.defaultPriority
    ): GeoZone {
        val cleanLabel = label.trim().ifBlank { category.labelRu }
        val id = explicitId?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (category == GeoCategory.HOME) ZONE_ID_HOME else makeUniqueId(cleanLabel)
        val zone = GeoZone(
            id = id,
            label = cleanLabel,
            category = category,
            priority = priority,
            geometry = GeoGeometry.Circle(
                lat = lat,
                lon = lon,
                radiusM = radiusM.coerceIn(25.0, 500.0)
            )
        )
        val current = _zones.value.toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx >= 0) {
            current[idx] = zone
        } else {
            current += zone
        }
        persistAtomic(current)
        _zones.value = current
        return zone
    }

    @Synchronized
    fun deleteZone(id: String): Boolean {
        val next = _zones.value.filterNot { it.id == id }
        if (next.size == _zones.value.size) return false
        persistAtomic(next)
        _zones.value = next
        return true
    }

    fun exportGeoJson(): String = GeoJsonCodec.encodeFeatureCollection(_zones.value)

    private fun makeUniqueId(label: String): String {
        val existing = _zones.value.map { it.id.lowercase(Locale.ROOT) }.toSet()
        val base = GeoJsonCodec.slugifyId(label, _zones.value.size)
        if (base !in existing) return base
        var n = 2
        while ("${base}_$n" in existing) n++
        return "${base}_$n"
    }

    private fun persistAtomic(list: List<GeoZone>) {
        runCatching {
            if (!geoDir.exists()) geoDir.mkdirs()
            val encoded = GeoJsonCodec.encodeFeatureCollection(list)
            val tmp = File(geoDir, "$ZONES_FILE_NAME.tmp")
            tmp.writeText(encoded, Charsets.UTF_8)
            if (!tmp.renameTo(zonesFile)) {
                tmp.copyTo(zonesFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    companion object {
        const val GEO_DIR_NAME = "geo"
        const val ZONES_FILE_NAME = "zones.geojson"

        /**
         * Replaces zones with an incoming GeoJSON set while keeping an existing locally-pinned
         * `home` zone whenever the incoming set doesn't explicitly define a home zone.
         */
        fun mergeZonesPreservingHome(existing: List<GeoZone>, incoming: List<GeoZone>): List<GeoZone> {
            val incomingHasHome = incoming.any { it.category == GeoCategory.HOME || it.id == ZONE_ID_HOME }
            if (incomingHasHome) return incoming
            val existingHomes = existing.filter { it.category == GeoCategory.HOME || it.id == ZONE_ID_HOME }
            return if (existingHomes.isEmpty()) incoming else incoming + existingHomes
        }
    }
}
