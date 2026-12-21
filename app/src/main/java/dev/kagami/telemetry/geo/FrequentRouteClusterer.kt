package dev.kagami.telemetry.geo

import java.util.Locale
import kotlin.math.roundToInt

/**
 * Local frequent-route clusterer.
 * Groups recurring trips by canonical undirected endpoint pair (`A <-> B`) AND geometric
 * similarity (average resampled distance <= [GEOMETRY_CLUSTER_THRESHOLD_M] meters) so
 * round-trips (`home -> school` + `school -> home`) merge cleanly while distinct alternate
 * paths between the same endpoints stay separated.
 */
object FrequentRouteClusterer {

    const val GEOMETRY_CLUSTER_THRESHOLD_M: Double = 140.0

    fun canonicalPairKey(fromZone: String, toZone: String): String {
        val a = fromZone.trim().lowercase(Locale.ROOT)
        val b = toZone.trim().lowercase(Locale.ROOT)
        return if (a <= b) "${a}__${b}" else "${b}__${a}"
    }

    /**
     * Assigns a deterministic `routeClusterId` for a newly completed trip against existing history.
     */
    fun assignClusterId(
        newTrip: StoredGeoTrip,
        existingTrips: List<StoredGeoTrip>
    ): String {
        val pairKey = canonicalPairKey(newTrip.fromZone, newTrip.toZone)
        val newCoords = newTrip.points.map { GeoCoord(it.lat, it.lon) }

        val samePair = existingTrips.filter {
            canonicalPairKey(it.fromZone, it.toZone) == pairKey
        }
        if (samePair.isEmpty()) {
            return "${pairKey}_1"
        }

        val byCluster = samePair.groupBy {
            it.routeClusterId.ifBlank { "${pairKey}_1" }
        }
        if (newCoords.size >= 2) {
            var bestCluster: String? = null
            var bestDist = Double.POSITIVE_INFINITY
            for ((clusterId, members) in byCluster) {
                val rep = members.maxByOrNull { it.points.size }?.points
                    ?.map { GeoCoord(it.lat, it.lon) }.orEmpty()
                if (rep.size < 2) continue
                val d = GeoMath.routeSimilarityDistanceMeters(newCoords, rep)
                if (d < bestDist) {
                    bestDist = d
                    bestCluster = clusterId
                }
            }
            if (bestCluster != null && bestDist <= GEOMETRY_CLUSTER_THRESHOLD_M) {
                return bestCluster
            }
            if (byCluster.values.any { list -> list.any { it.points.size >= 2 } }) {
                return "${pairKey}_${byCluster.size + 1}"
            }
        }
        return byCluster.keys.first()
    }

    /**
     * Clusters a list of trips into sorted [FrequentRouteSummary] items (most frequent first).
     */
    fun summarize(trips: List<StoredGeoTrip>): List<FrequentRouteSummary> {
        if (trips.isEmpty()) return emptyList()

        data class Bucket(
            val clusterId: String,
            val pairKey: String,
            val members: MutableList<StoredGeoTrip> = mutableListOf(),
            var representative: List<GeoCoord> = emptyList()
        )

        val buckets = ArrayList<Bucket>()
        val countPerPair = HashMap<String, Int>()

        for (trip in trips.sortedBy { it.startMs }) {
            val pairKey = canonicalPairKey(trip.fromZone, trip.toZone)
            val coords = trip.points.map { GeoCoord(it.lat, it.lon) }

            val matchingBucket = buckets
                .filter { it.pairKey == pairKey }
                .minByOrNull { b ->
                    if (coords.size >= 2 && b.representative.size >= 2) {
                        GeoMath.routeSimilarityDistanceMeters(coords, b.representative)
                    } else {
                        0.0
                    }
                }
                ?.takeIf { b ->
                    if (coords.size >= 2 && b.representative.size >= 2) {
                        GeoMath.routeSimilarityDistanceMeters(coords, b.representative) <= GEOMETRY_CLUSTER_THRESHOLD_M
                    } else {
                        true
                    }
                }

            if (matchingBucket != null) {
                matchingBucket.members += trip
                if (coords.size > matchingBucket.representative.size) {
                    matchingBucket.representative = coords
                }
            } else {
                val idx = (countPerPair[pairKey] ?: 0) + 1
                countPerPair[pairKey] = idx
                val cid = trip.routeClusterId.ifBlank { "${pairKey}_$idx" }
                buckets += Bucket(
                    clusterId = cid,
                    pairKey = pairKey,
                    members = mutableListOf(trip),
                    representative = coords
                )
            }
        }

        return buckets.map { bucket ->
            val list = bucket.members
            val first = list.first()
            // Prefer "home" on the left side when present for natural reading ("дом ↔ школа №1")
            val (fromZone, fromLabel, toZone, toLabel) = if (first.toZone == ZONE_ID_HOME && first.fromZone != ZONE_ID_HOME) {
                Quad(first.toZone, first.toLabel, first.fromZone, first.fromLabel)
            } else {
                Quad(first.fromZone, first.fromLabel, first.toZone, first.toLabel)
            }
            val mode = list.groupingBy { it.travelMode }.eachCount().maxByOrNull { it.value }?.key ?: "walk"
            FrequentRouteSummary(
                clusterId = bucket.clusterId,
                fromZone = fromZone,
                fromLabel = fromLabel.ifBlank { fromZone },
                toZone = toZone,
                toLabel = toLabel.ifBlank { toZone },
                tripCount = list.size,
                avgDurationMs = list.sumOf { it.durMs } / list.size,
                avgDistanceM = (list.sumOf { it.distM }.toDouble() / list.size.toDouble()).roundToInt(),
                avgSteps = (list.sumOf { it.steps }.toDouble() / list.size.toDouble()).roundToInt(),
                dominantMode = mode,
                samplePoints = bucket.representative,
                lastTripMs = list.maxOf { it.endMs }
            )
        }.sortedWith(
            compareByDescending<FrequentRouteSummary> { it.tripCount }
                .thenByDescending { it.lastTripMs }
        )
    }

    private data class Quad(val a: String, val b: String, val c: String, val d: String)
}
