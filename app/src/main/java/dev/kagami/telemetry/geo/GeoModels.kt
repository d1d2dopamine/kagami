package dev.kagami.telemetry.geo

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale

enum class GeoCategory(
    val id: String,
    val labelRu: String,
    val defaultPriority: Int
) {
    HOME("home", "дом", 100),
    SCHOOL("school", "учёба", 100),
    MEDICAL("medical", "медицина", 100),
    SHOP("shop", "магазины", 95),
    PICKUP("pickup", "пункты выдачи", 95),
    LEISURE("leisure", "отдых", 95),
    CIVIC("civic", "учреждения", 95),
    VILLAGE("village", "населённый пункт", 10),
    ROAD("road", "дороги", 5),
    WATER("water", "водоёмы", 4),
    CUSTOM("custom", "места", 80),
    OUTSIDE("outside", "вне зон", 0);

    val isNavigableZone: Boolean
        get() = this != ROAD && this != WATER

    companion object {
        fun fromId(raw: String?): GeoCategory {
            val clean = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return entries.firstOrNull { it.id == clean } ?: CUSTOM
        }

        val editableCategories: List<GeoCategory> = listOf(
            HOME, SCHOOL, MEDICAL, SHOP, PICKUP, LEISURE, CIVIC, CUSTOM
        )
    }
}

data class GeoCoord(
    val lat: Double,
    val lon: Double
)

data class GeoFix(
    val lat: Double,
    val lon: Double,
    val tsMs: Long,
    val accuracyM: Float = 15f,
    val provider: String = "gps"
)

data class GeoBBox(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double
) {
    fun contains(lat: Double, lon: Double): Boolean =
        lat in minLat..maxLat && lon in minLon..maxLon

    fun union(other: GeoBBox): GeoBBox = GeoBBox(
        minLat = minOf(minLat, other.minLat),
        maxLat = maxOf(maxLat, other.maxLat),
        minLon = minOf(minLon, other.minLon),
        maxLon = maxOf(maxLon, other.maxLon)
    )
}

sealed interface GeoGeometry {
    val bbox: GeoBBox
    val areaProxySqM: Double

    /**
     * Standard GeoJSON Polygon: `rings[0]` is outer ring, `rings[1..]` are optional holes.
     */
    data class Polygon(
        val rings: List<List<GeoCoord>>,
        override val bbox: GeoBBox,
        override val areaProxySqM: Double
    ) : GeoGeometry

    /**
     * Standard GeoJSON MultiPolygon: list of Polygons (each a list of rings).
     */
    data class MultiPolygon(
        val polygons: List<List<List<GeoCoord>>>,
        override val bbox: GeoBBox,
        override val areaProxySqM: Double
    ) : GeoGeometry

    /**
     * Circular hitbox centered at ([lat], [lon]) with radius [radiusM] meters.
     */
    data class Circle(
        val lat: Double,
        val lon: Double,
        val radiusM: Double,
        override val bbox: GeoBBox = GeoMath.circleBBox(lat, lon, radiusM),
        override val areaProxySqM: Double = Math.PI * radiusM * radiusM
    ) : GeoGeometry

    /**
     * Standard GeoJSON LineString (used for offline map streets, rivers, and orientation lines).
     * Never matches point-in-zone hitbox checks.
     */
    data class LineString(
        val points: List<GeoCoord>,
        override val bbox: GeoBBox,
        override val areaProxySqM: Double = 0.0
    ) : GeoGeometry

    /**
     * Standard GeoJSON MultiLineString (used for multi-segment streets and rivers).
     * Never matches point-in-zone hitbox checks.
     */
    data class MultiLineString(
        val lines: List<List<GeoCoord>>,
        override val bbox: GeoBBox,
        override val areaProxySqM: Double = 0.0
    ) : GeoGeometry
}

data class GeoZone(
    val id: String,
    val label: String,
    val category: GeoCategory,
    val priority: Int,
    val geometry: GeoGeometry,
    val roadClass: String? = null
) {
    fun contains(lat: Double, lon: Double): Boolean =
        category.isNavigableZone && GeoMath.contains(geometry, lat, lon)
}

/**
 * Stored in `events.meta_json` for `EventKind.ZONE_TRANSITION` (k=70).
 * Strictly contains NO raw latitude/longitude coordinates.
 */
@Serializable
data class ZoneTransitionMeta(
    @SerialName("zone_id") val zoneId: String,
    @SerialName("label") val label: String,
    @SerialName("category") val category: String,
    @SerialName("prev_zone_id") val prevZoneId: String? = null,
    @SerialName("dur_ms") val durMs: Long = 0L,
    @SerialName("steps") val steps: Int = 0,
    @SerialName("trigger") val trigger: String? = null
)

/**
 * Stored in `events.meta_json` for `EventKind.TRIP_SUMMARY` (k=71).
 * Strictly contains NO raw latitude/longitude coordinates.
 */
@Serializable
data class TripSummaryMeta(
    @SerialName("trip_id") val tripId: String = "",
    @SerialName("from_zone") val fromZone: String,
    @SerialName("from_label") val fromLabel: String = "",
    @SerialName("to_zone") val toZone: String,
    @SerialName("to_label") val toLabel: String = "",
    @SerialName("start_ms") val startMs: Long,
    @SerialName("end_ms") val endMs: Long,
    @SerialName("dur_ms") val durMs: Long,
    @SerialName("dist_m") val distM: Int,
    @SerialName("steps") val steps: Int = 0,
    @SerialName("avg_speed_kmh") val avgSpeedKmh: Double = 0.0,
    @SerialName("travel_mode") val travelMode: String = "walk",
    @SerialName("route_cluster_id") val routeClusterId: String = "",
    @SerialName("point_count") val pointCount: Int = 0
)

/**
 * Compact Douglas-Peucker simplified point in `trips_geo.jsonl` / `trips_geo.jsonl.gz`.
 * `dt` is seconds elapsed since `trip.startMs`.
 */
@Serializable
data class CompactTrackPoint(
    @SerialName("lat") val lat: Double,
    @SerialName("lon") val lon: Double,
    @SerialName("dt") val dtSec: Int = 0
)

/**
 * Simplified trip record persisted in local `filesDir/geo/trips_geo.jsonl` (and exported
 * optionally as `trips_geo.jsonl.gz`). Kept separate from frozen Room v1.
 */
@Serializable
data class StoredGeoTrip(
    @SerialName("trip_id") val tripId: String,
    @SerialName("from_zone") val fromZone: String,
    @SerialName("from_label") val fromLabel: String,
    @SerialName("to_zone") val toZone: String,
    @SerialName("to_label") val toLabel: String,
    @SerialName("start_ms") val startMs: Long,
    @SerialName("end_ms") val endMs: Long,
    @SerialName("dur_ms") val durMs: Long,
    @SerialName("dist_m") val distM: Int,
    @SerialName("steps") val steps: Int = 0,
    @SerialName("avg_speed_kmh") val avgSpeedKmh: Double = 0.0,
    @SerialName("travel_mode") val travelMode: String = "walk",
    @SerialName("route_cluster_id") val routeClusterId: String = "",
    @SerialName("points") val points: List<CompactTrackPoint> = emptyList()
)

data class ZoneDurationSlice(
    val zoneId: String,
    val label: String,
    val category: GeoCategory,
    val durationMs: Long,
    val visits: Int,
    val steps: Int
)

data class FrequentRouteSummary(
    val clusterId: String,
    val fromZone: String,
    val fromLabel: String,
    val toZone: String,
    val toLabel: String,
    val tripCount: Int,
    val avgDurationMs: Long,
    val avgDistanceM: Int,
    val avgSteps: Int,
    val dominantMode: String,
    val samplePoints: List<GeoCoord>,
    val lastTripMs: Long
)

data class GeoDayOverview(
    val zoneSlices: List<ZoneDurationSlice> = emptyList(),
    val trips: List<StoredGeoTrip> = emptyList(),
    val frequentRoutes: List<FrequentRouteSummary> = emptyList(),
    val totalDistanceM: Int = 0,
    val totalTripDurationMs: Long = 0L
) {
    val hasData: Boolean get() = zoneSlices.isNotEmpty() || trips.isNotEmpty()
}

data class ZoneVisitStats(
    val zoneId: String,
    val totalVisits: Int,
    val totalDurationMs: Long,
    val lastVisitTsMs: Long?
)

data class GeoLiveStatus(
    val currentZoneId: String? = null,
    val currentZoneLabel: String? = null,
    val currentCategory: GeoCategory = GeoCategory.OUTSIDE,
    val onHomeWifi: Boolean = false,
    val gpsSleeping: Boolean = true,
    val inActiveTrip: Boolean = false,
    val lastFixLat: Double? = null,
    val lastFixLon: Double? = null,
    val lastFixTsMs: Long = 0L,
    val lastFixAccuracyM: Float? = null,
    val lastFixProvider: String? = null,
    val lastTransitionTsMs: Long = 0L,
    val lastTrigger: String? = null,
    val nextRecommendedIntervalMs: Long = 0L
) {
    val lastAccuracyM: Float? get() = lastFixAccuracyM
}

const val ZONE_ID_HOME: String = "home"
const val ZONE_ID_OUTSIDE: String = "outside"
const val ZONE_LABEL_HOME_RU: String = "дома"
const val ZONE_LABEL_AWAY_RU: String = "вне дома"
const val ZONE_LABEL_OUTSIDE_RU: String = "вне зон"
const val TRIGGER_WIFI_DISCONNECT: String = "wifi_disconnect"
const val TRIGGER_WIFI_RECONNECT: String = "wifi_reconnect"
const val TRIGGER_PROXIMITY_EXIT: String = "proximity_exit"
const val TRIGGER_PROXIMITY_ENTER: String = "proximity_enter"
const val TRIGGER_GPS: String = "gps"
