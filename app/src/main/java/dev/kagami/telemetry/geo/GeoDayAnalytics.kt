package dev.kagami.telemetry.geo

import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventKind
import kotlinx.serialization.json.Json

/**
 * Pure day/week aggregator for geozone dwell times (`k=70`), trips (`k=71` + polylines),
 * and frequent routes.
 */
object GeoDayAnalytics {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun parseTransitionMeta(metaJson: String?): ZoneTransitionMeta? {
        if (metaJson.isNullOrBlank()) return null
        return runCatching { json.decodeFromString(ZoneTransitionMeta.serializer(), metaJson) }.getOrNull()
    }

    fun encodeTransitionMeta(meta: ZoneTransitionMeta): String =
        json.encodeToString(ZoneTransitionMeta.serializer(), meta)

    fun parseTripMeta(metaJson: String?): TripSummaryMeta? {
        if (metaJson.isNullOrBlank()) return null
        return runCatching { json.decodeFromString(TripSummaryMeta.serializer(), metaJson) }.getOrNull()
    }

    fun encodeTripMeta(meta: TripSummaryMeta): String =
        json.encodeToString(TripSummaryMeta.serializer(), meta)

    fun buildOverview(
        rows: List<DayTimelineEventRow>,
        rangeStartMs: Long,
        rangeEndMs: Long,
        allStoredTrips: List<StoredGeoTrip>,
        nowMs: Long = System.currentTimeMillis(),
        liveStatus: GeoLiveStatus? = null
    ): GeoDayOverview {
        val effectiveEnd = minOf(rangeEndMs, nowMs).coerceAtLeast(rangeStartMs)

        data class ZoneAcc(
            val zoneId: String,
            var label: String,
            var category: GeoCategory,
            var durMs: Long = 0L,
            var visits: Int = 0,
            var steps: Int = 0
        )

        val transitions = rows
            .asSequence()
            .filter { it.kind == EventKind.ZONE_TRANSITION && it.tsMs < effectiveEnd }
            .mapNotNull { row -> parseTransitionMeta(row.metaJson)?.let { row.tsMs to it } }
            .sortedBy { it.first }
            .toList()

        val accMap = LinkedHashMap<String, ZoneAcc>()
        fun getAcc(zoneId: String, label: String, category: GeoCategory): ZoneAcc =
            accMap.getOrPut(zoneId) {
                ZoneAcc(zoneId = zoneId, label = label.ifBlank { zoneId }, category = category)
            }

        var prevZoneId: String? = null
        var prevLabel = ""
        var prevCategory = GeoCategory.OUTSIDE
        var prevTs = rangeStartMs

        for ((ts, meta) in transitions) {
            val cat = GeoCategory.fromId(meta.category)
            if (ts <= rangeStartMs) {
                // Most recent state before range started
                prevZoneId = meta.zoneId
                prevLabel = meta.label
                prevCategory = cat
                prevTs = rangeStartMs
                continue
            }
            if (prevZoneId != null) {
                val slice = (ts - prevTs).coerceAtLeast(0L)
                if (slice > 0L) {
                    val a = getAcc(prevZoneId, prevLabel, prevCategory)
                    a.durMs += slice
                    a.steps += meta.steps.coerceAtLeast(0)
                }
            }
            val entered = getAcc(meta.zoneId, meta.label, cat)
            entered.visits += 1
            prevZoneId = meta.zoneId
            prevLabel = meta.label
            prevCategory = cat
            prevTs = ts
        }

        // Attribute tail interval up to effectiveEnd
        if (prevZoneId != null && effectiveEnd > prevTs) {
            val tail = (effectiveEnd - prevTs).coerceAtLeast(0L)
            if (tail > 0L) {
                getAcc(prevZoneId, prevLabel, prevCategory).durMs += tail
            }
        } else if (accMap.isEmpty() && liveStatus?.currentZoneId != null && nowMs in rangeStartMs..rangeEndMs) {
            // If user just enabled geo tracking today and is currently inside a zone (e.g. home Wi-Fi)
            val a = getAcc(
                liveStatus.currentZoneId,
                liveStatus.currentZoneLabel ?: liveStatus.currentZoneId,
                liveStatus.currentCategory
            )
            a.visits = 1
        }

        val zoneSlices = accMap.values
            .filter { it.durMs > 0L || it.visits > 0 }
            .map {
                ZoneDurationSlice(
                    zoneId = it.zoneId,
                    label = it.label,
                    category = it.category,
                    durationMs = it.durMs,
                    visits = it.visits.coerceAtLeast(1),
                    steps = it.steps
                )
            }
            .sortedByDescending { it.durationMs }

        // Combine trips from stored polylines AND any k=71 events without stored polylines
        val rangeTrips = allStoredTrips
            .filter { it.endMs > rangeStartMs && it.startMs < rangeEndMs }
            .sortedByDescending { it.endMs }
            .toMutableList()
        val knownTripIds = rangeTrips.mapTo(HashSet()) { it.tripId }

        for (row in rows) {
            if (row.kind != EventKind.TRIP_SUMMARY || row.tsMs !in rangeStartMs until rangeEndMs) continue
            val m = parseTripMeta(row.metaJson) ?: continue
            val id = m.tripId.ifBlank { "trip_${m.startMs}_${m.endMs}" }
            if (id in knownTripIds) continue
            knownTripIds += id
            rangeTrips += StoredGeoTrip(
                tripId = id,
                fromZone = m.fromZone,
                fromLabel = m.fromLabel.ifBlank { m.fromZone },
                toZone = m.toZone,
                toLabel = m.toLabel.ifBlank { m.toZone },
                startMs = m.startMs,
                endMs = m.endMs,
                durMs = m.durMs,
                distM = m.distM,
                steps = m.steps,
                avgSpeedKmh = m.avgSpeedKmh,
                travelMode = m.travelMode,
                routeClusterId = m.routeClusterId,
                points = emptyList()
            )
        }
        rangeTrips.sortByDescending { it.endMs }

        val frequentRoutes = FrequentRouteClusterer.summarize(allStoredTrips)

        return GeoDayOverview(
            zoneSlices = zoneSlices,
            trips = rangeTrips,
            frequentRoutes = frequentRoutes,
            totalDistanceM = rangeTrips.sumOf { it.distM },
            totalTripDurationMs = rangeTrips.sumOf { it.durMs }
        )
    }
}
