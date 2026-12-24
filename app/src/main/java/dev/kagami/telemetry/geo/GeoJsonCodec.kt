package dev.kagami.telemetry.geo

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Locale

/**
 * Pure Kotlin RFC 7946 GeoJSON FeatureCollection parser & encoder.
 * Supports `Polygon`, `MultiPolygon`, `Point` (with `properties.radius_m`),
 * `LineString`, and `MultiLineString` (streets & rivers for offline map orientation).
 * Keeps coordinate order `[lon, lat]` strictly compliant with RFC 7946.
 */
object GeoJsonCodec {

    const val DEFAULT_CIRCLE_RADIUS_M: Double = 60.0
    const val DEFAULT_HOME_RADIUS_M: Double = 40.0

    private val prettyJson = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    fun parseFeatureCollection(rawJson: String): List<GeoZone> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()
        val root = prettyJson.parseToJsonElement(trimmed).jsonObject
        val type = root["type"]?.jsonPrimitive?.content.orEmpty()
        val features: List<JsonElement> = when {
            type.equals("FeatureCollection", ignoreCase = true) ->
                root["features"]?.jsonArray?.toList().orEmpty()
            type.equals("Feature", ignoreCase = true) -> listOf(root)
            else -> throw IllegalArgumentException("Unsupported GeoJSON root type: '$type'")
        }

        val usedIds = HashSet<String>()
        val result = ArrayList<GeoZone>(features.size)
        features.forEachIndexed { idx, elem ->
            val feature = runCatching { elem.jsonObject }.getOrNull() ?: return@forEachIndexed
            val props = runCatching { feature["properties"]?.jsonObject }.getOrNull()
            val geomObj = runCatching { feature["geometry"]?.jsonObject }.getOrNull() ?: return@forEachIndexed
            val geometry = parseGeometry(geomObj, props) ?: return@forEachIndexed

            val rawCategory = props?.stringField("category")
            val category = when {
                !rawCategory.isNullOrBlank() -> GeoCategory.fromId(rawCategory)
                geometry is GeoGeometry.LineString || geometry is GeoGeometry.MultiLineString -> GeoCategory.ROAD
                else -> GeoCategory.CUSTOM
            }
            val label = props?.stringField("label")
                ?: props?.stringField("name")
                ?: props?.stringField("id")
                ?: "Место ${idx + 1}"
            val baseId = props?.stringField("id")
                ?: feature["id"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }?.takeIf { it.isNotBlank() }
                ?: slugifyId(label, idx)
            var uniqueId = baseId
            var suffix = 2
            while (!usedIds.add(uniqueId)) {
                uniqueId = "${baseId}_$suffix"
                suffix++
            }
            val priority = props?.intField("priority") ?: category.defaultPriority
            val roadClass = props?.stringField("road_class") ?: props?.stringField("highway")

            result += GeoZone(
                id = uniqueId,
                label = label.trim(),
                category = category,
                priority = priority,
                geometry = geometry,
                roadClass = roadClass
            )
        }
        return result
    }

    fun encodeFeatureCollection(zones: List<GeoZone>): String {
        val root = buildJsonObject {
            put("type", "FeatureCollection")
            put("features", buildJsonArray {
                for (zone in zones) {
                    add(buildJsonObject {
                        put("type", "Feature")
                        put("properties", buildJsonObject {
                            put("id", zone.id)
                            put("label", zone.label)
                            put("category", zone.category.id)
                            put("priority", zone.priority)
                            if (zone.geometry is GeoGeometry.Circle) {
                                put("radius_m", zone.geometry.radiusM.toInt())
                            }
                            if (!zone.roadClass.isNullOrBlank()) {
                                put("road_class", zone.roadClass)
                            }
                        })
                        put("geometry", encodeGeometry(zone.geometry))
                    })
                }
            })
        }
        return prettyJson.encodeToString(JsonObject.serializer(), root)
    }

    private fun parseGeometry(geom: JsonObject, props: JsonObject?): GeoGeometry? {
        val type = geom["type"]?.jsonPrimitive?.content ?: return null
        val coordsElem = geom["coordinates"] ?: return null
        return when (type) {
            "Point" -> {
                val pt = parseCoord(coordsElem) ?: return null
                val radius = (props?.doubleField("radius_m")
                    ?: props?.doubleField("radius")
                    ?: DEFAULT_CIRCLE_RADIUS_M).coerceIn(15.0, 25_000.0)
                GeoGeometry.Circle(lat = pt.lat, lon = pt.lon, radiusM = radius)
            }
            "Polygon" -> {
                val rings = parseRings(coordsElem)
                if (rings.isEmpty()) return null
                val bbox = GeoMath.computeBBox(rings)
                val area = GeoMath.approximateRingAreaSqM(rings[0])
                GeoGeometry.Polygon(rings = rings, bbox = bbox, areaProxySqM = area)
            }
            "MultiPolygon" -> {
                val arr = runCatching { coordsElem.jsonArray }.getOrNull() ?: return null
                val polygons = arr.mapNotNull { polyElem ->
                    val rings = parseRings(polyElem)
                    rings.takeIf { it.isNotEmpty() }
                }
                if (polygons.isEmpty()) return null
                val allRings = polygons.flatten()
                val bbox = GeoMath.computeBBox(allRings)
                val area = polygons.sumOf { GeoMath.approximateRingAreaSqM(it[0]) }
                GeoGeometry.MultiPolygon(polygons = polygons, bbox = bbox, areaProxySqM = area)
            }
            "LineString" -> {
                val pts = parseLine(coordsElem)
                if (pts.size < 2) return null
                GeoGeometry.LineString(points = pts, bbox = GeoMath.computeBBox(listOf(pts)))
            }
            "MultiLineString" -> {
                val arr = runCatching { coordsElem.jsonArray }.getOrNull() ?: return null
                val lines = arr.mapNotNull { lineElem ->
                    val pts = parseLine(lineElem)
                    pts.takeIf { it.size >= 2 }
                }
                if (lines.isEmpty()) return null
                GeoGeometry.MultiLineString(lines = lines, bbox = GeoMath.computeBBox(lines))
            }
            else -> null
        }
    }

    private fun parseLine(elem: JsonElement): List<GeoCoord> {
        val arr = runCatching { elem.jsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { parseCoord(it) }
    }

    private fun parseRings(elem: JsonElement): List<List<GeoCoord>> {
        val arr = runCatching { elem.jsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { ringElem ->
            val ptsArr = runCatching { ringElem.jsonArray }.getOrNull() ?: return@mapNotNull null
            val pts = ptsArr.mapNotNull { parseCoord(it) }
            pts.takeIf { it.size >= 3 }
        }
    }

    private fun parseCoord(elem: JsonElement): GeoCoord? {
        val arr = runCatching { elem.jsonArray }.getOrNull() ?: return null
        if (arr.size < 2) return null
        val lon = arr[0].jsonPrimitive.doubleOrNull ?: return null
        val lat = arr[1].jsonPrimitive.doubleOrNull ?: return null
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
            return null
        }
        return GeoCoord(lat = lat, lon = lon)
    }

    private fun encodeGeometry(geometry: GeoGeometry): JsonObject = when (geometry) {
        is GeoGeometry.Circle -> buildJsonObject {
            put("type", "Point")
            put("coordinates", buildJsonArray {
                add(JsonPrimitive(roundCoord(geometry.lon)))
                add(JsonPrimitive(roundCoord(geometry.lat)))
            })
        }
        is GeoGeometry.Polygon -> buildJsonObject {
            put("type", "Polygon")
            put("coordinates", encodeRings(geometry.rings))
        }
        is GeoGeometry.MultiPolygon -> buildJsonObject {
            put("type", "MultiPolygon")
            put("coordinates", buildJsonArray {
                for (poly in geometry.polygons) {
                    add(encodeRings(poly))
                }
            })
        }
        is GeoGeometry.LineString -> buildJsonObject {
            put("type", "LineString")
            put("coordinates", encodeLine(geometry.points))
        }
        is GeoGeometry.MultiLineString -> buildJsonObject {
            put("type", "MultiLineString")
            put("coordinates", buildJsonArray {
                for (line in geometry.lines) {
                    add(encodeLine(line))
                }
            })
        }
    }

    private fun encodeLine(points: List<GeoCoord>): JsonArray = buildJsonArray {
        for (pt in points) {
            add(buildJsonArray {
                add(JsonPrimitive(roundCoord(pt.lon)))
                add(JsonPrimitive(roundCoord(pt.lat)))
            })
        }
    }

    private fun encodeRings(rings: List<List<GeoCoord>>): JsonArray = buildJsonArray {
        for (ring in rings) {
            add(buildJsonArray {
                val closed = if (ring.size >= 3 && ring.first() != ring.last()) ring + ring.first() else ring
                for (pt in closed) {
                    add(buildJsonArray {
                        add(JsonPrimitive(roundCoord(pt.lon)))
                        add(JsonPrimitive(roundCoord(pt.lat)))
                    })
                }
            })
        }
    }

    private fun roundCoord(v: Double): Double = kotlin.math.round(v * 1_000_000.0) / 1_000_000.0

    private fun JsonObject.stringField(key: String): String? =
        runCatching { this[key]?.jsonPrimitive?.content }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.intField(key: String): Int? =
        runCatching { this[key]?.jsonPrimitive?.intOrNull }.getOrNull()

    private fun JsonObject.doubleField(key: String): Double? =
        runCatching { this[key]?.jsonPrimitive?.doubleOrNull }.getOrNull()

    fun slugifyId(label: String, fallbackIndex: Int = 0): String {
        val clean = label.lowercase(Locale.ROOT)
            .replace(Regex("""[^a-zа-яё0-9]+"""), "_")
            .trim('_')
            .take(36)
        return clean.ifBlank { "zone_${fallbackIndex + 1}" }
    }
}
