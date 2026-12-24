package dev.kagami.telemetry.geo

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure offline computational geometry for geozones, Douglas-Peucker polyline simplification,
 * and route similarity clustering. Zero Android or GMS dependencies.
 */
object GeoMath {

    private const val EARTH_RADIUS_M = 6_371_000.0
    private const val METERS_PER_DEG_LAT = 111_320.0

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val radLat1 = Math.toRadians(lat1)
        val radLat2 = Math.toRadians(lat2)
        val sinLat = sin(dLat * 0.5)
        val sinLon = sin(dLon * 0.5)
        val a = sinLat * sinLat + cos(radLat1) * cos(radLat2) * sinLon * sinLon
        val c = 2.0 * atan2(sqrt(a.coerceIn(0.0, 1.0)), sqrt((1.0 - a).coerceIn(0.0, 1.0)))
        return EARTH_RADIUS_M * c
    }

    fun circleBBox(lat: Double, lon: Double, radiusM: Double): GeoBBox {
        val r = radiusM.coerceAtLeast(1.0)
        val dLat = r / METERS_PER_DEG_LAT
        val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(0.05)
        val dLon = r / (METERS_PER_DEG_LAT * cosLat)
        return GeoBBox(
            minLat = (lat - dLat).coerceIn(-90.0, 90.0),
            maxLat = (lat + dLat).coerceIn(-90.0, 90.0),
            minLon = (lon - dLon).coerceIn(-180.0, 180.0),
            maxLon = (lon + dLon).coerceIn(-180.0, 180.0)
        )
    }

    fun computeBBox(rings: List<List<GeoCoord>>): GeoBBox {
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY
        for (ring in rings) {
            for (pt in ring) {
                if (pt.lat < minLat) minLat = pt.lat
                if (pt.lat > maxLat) maxLat = pt.lat
                if (pt.lon < minLon) minLon = pt.lon
                if (pt.lon > maxLon) maxLon = pt.lon
            }
        }
        return if (minLat.isFinite()) {
            GeoBBox(minLat, maxLat, minLon, maxLon)
        } else {
            GeoBBox(0.0, 0.0, 0.0, 0.0)
        }
    }

    fun approximateRingAreaSqM(ring: List<GeoCoord>): Double {
        if (ring.size < 3) return 0.0
        val meanLat = ring.sumOf { it.lat } / ring.size.toDouble()
        val metersPerDegLon = METERS_PER_DEG_LAT * cos(Math.toRadians(meanLat)).coerceAtLeast(0.05)
        var sum = 0.0
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            val ax = a.lon * metersPerDegLon
            val ay = a.lat * METERS_PER_DEG_LAT
            val bx = b.lon * metersPerDegLon
            val by = b.lat * METERS_PER_DEG_LAT
            sum += (ax * by) - (bx * ay)
        }
        return abs(sum) * 0.5
    }

    fun pointInRing(lat: Double, lon: Double, ring: List<GeoCoord>): Boolean {
        val n = ring.size
        if (n < 3) return false
        var inside = false
        var j = n - 1
        for (i in 0 until n) {
            val pi = ring[i]
            val pj = ring[j]
            // Boundary check (within ~1e-9 deg)
            if (isPointOnSegment(lat, lon, pj.lat, pj.lon, pi.lat, pi.lon)) {
                return true
            }
            val intersects = ((pi.lat > lat) != (pj.lat > lat)) &&
                (lon < (pj.lon - pi.lon) * (lat - pi.lat) / ((pj.lat - pi.lat) + 1e-18) + pi.lon)
            if (intersects) inside = !inside
            j = i
        }
        return inside
    }

    private fun isPointOnSegment(
        py: Double,
        px: Double,
        ay: Double,
        ax: Double,
        by: Double,
        bx: Double
    ): Boolean {
        val eps = 1e-9
        if (px < min(ax, bx) - eps || px > max(ax, bx) + eps ||
            py < min(ay, by) - eps || py > max(ay, by) + eps
        ) {
            return false
        }
        val cross = abs((py - ay) * (bx - ax) - (px - ax) * (by - ay))
        return cross <= eps * max(1.0, hypot(bx - ax, by - ay))
    }

    fun pointInPolygon(lat: Double, lon: Double, rings: List<List<GeoCoord>>): Boolean {
        if (rings.isEmpty()) return false
        if (!pointInRing(lat, lon, rings[0])) return false
        for (holeIdx in 1 until rings.size) {
            if (pointInRing(lat, lon, rings[holeIdx])) return false
        }
        return true
    }

    fun contains(geometry: GeoGeometry, lat: Double, lon: Double): Boolean {
        if (!geometry.bbox.contains(lat, lon)) return false
        return when (geometry) {
            is GeoGeometry.Circle -> haversineMeters(lat, lon, geometry.lat, geometry.lon) <= geometry.radiusM
            is GeoGeometry.Polygon -> pointInPolygon(lat, lon, geometry.rings)
            is GeoGeometry.MultiPolygon -> geometry.polygons.any { pointInPolygon(lat, lon, it) }
            is GeoGeometry.LineString, is GeoGeometry.MultiLineString -> false
        }
    }

    /**
     * Returns the visual center coordinate of any [GeoGeometry] (circle center, polygon bbox center,
     * or midpoint of a polyline) for map labels, markers, and recentering.
     */
    fun geometryCenter(geometry: GeoGeometry): GeoCoord = when (geometry) {
        is GeoGeometry.Circle -> GeoCoord(geometry.lat, geometry.lon)
        is GeoGeometry.Polygon -> {
            val ring = geometry.rings.firstOrNull().orEmpty()
            if (ring.isEmpty()) {
                GeoCoord((geometry.bbox.minLat + geometry.bbox.maxLat) * 0.5, (geometry.bbox.minLon + geometry.bbox.maxLon) * 0.5)
            } else {
                var sumLat = 0.0
                var sumLon = 0.0
                val n = if (ring.size > 1 && ring.first() == ring.last()) ring.size - 1 else ring.size
                for (i in 0 until n) {
                    sumLat += ring[i].lat
                    sumLon += ring[i].lon
                }
                GeoCoord(sumLat / n.coerceAtLeast(1), sumLon / n.coerceAtLeast(1))
            }
        }
        is GeoGeometry.MultiPolygon -> {
            val largest = geometry.polygons.maxByOrNull { approximateRingAreaSqM(it.firstOrNull().orEmpty()) }
            val ring = largest?.firstOrNull().orEmpty()
            if (ring.isEmpty()) {
                GeoCoord((geometry.bbox.minLat + geometry.bbox.maxLat) * 0.5, (geometry.bbox.minLon + geometry.bbox.maxLon) * 0.5)
            } else {
                var sumLat = 0.0
                var sumLon = 0.0
                val n = if (ring.size > 1 && ring.first() == ring.last()) ring.size - 1 else ring.size
                for (i in 0 until n) {
                    sumLat += ring[i].lat
                    sumLon += ring[i].lon
                }
                GeoCoord(sumLat / n.coerceAtLeast(1), sumLon / n.coerceAtLeast(1))
            }
        }
        is GeoGeometry.LineString -> {
            if (geometry.points.isEmpty()) GeoCoord(0.0, 0.0)
            else geometry.points[geometry.points.size / 2]
        }
        is GeoGeometry.MultiLineString -> {
            val longest = geometry.lines.maxByOrNull { computePathDistanceMeters(it) }.orEmpty()
            if (longest.isEmpty()) GeoCoord(0.0, 0.0)
            else longest[longest.size / 2]
        }
    }

    /**
     * Resolves the winning navigable [GeoZone] for a coordinate using fast bbox prefiltering + exact
     * geometry check. Higher `priority` wins; ties break by smaller area/radius then `id`.
     * Roads and water layers are ignored. Returns null when outside all zones (`outside`).
     */
    fun resolveZone(lat: Double, lon: Double, zones: List<GeoZone>): GeoZone? {
        var best: GeoZone? = null
        for (zone in zones) {
            if (!zone.category.isNavigableZone) continue
            if (!zone.contains(lat, lon)) continue
            if (best == null) {
                best = zone
            } else if (zone.priority != best.priority) {
                if (zone.priority > best.priority) best = zone
            } else if (zone.geometry.areaProxySqM != best.geometry.areaProxySqM) {
                if (zone.geometry.areaProxySqM < best.geometry.areaProxySqM) best = zone
            } else if (zone.id < best.id) {
                best = zone
            }
        }
        return best
    }

    fun computePathDistanceMeters(points: List<GeoCoord>): Double {
        if (points.size < 2) return 0.0
        var total = 0.0
        for (i in 1 until points.size) {
            total += haversineMeters(points[i - 1].lat, points[i - 1].lon, points[i].lat, points[i].lon)
        }
        return total
    }

    fun computeTrackDistanceMeters(points: List<CompactTrackPoint>): Double {
        if (points.size < 2) return 0.0
        var total = 0.0
        for (i in 1 until points.size) {
            total += haversineMeters(points[i - 1].lat, points[i - 1].lon, points[i].lat, points[i].lon)
        }
        return total
    }

    /**
     * Simplifies a track using Douglas-Peucker with perpendicular distance measured in meters
     * (equirectangular local projection, accurate to <0.1% at village/city scales).
     */
    fun douglasPeucker(
        points: List<CompactTrackPoint>,
        toleranceMeters: Double = 12.0
    ): List<CompactTrackPoint> {
        if (points.size <= 2 || toleranceMeters <= 0.0) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true

        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to points.lastIndex)

        while (stack.isNotEmpty()) {
            val (start, end) = stack.removeLast()
            if (end - start <= 1) continue
            val a = points[start]
            val b = points[end]
            var maxDist = -1.0
            var maxIdx = -1
            for (i in (start + 1) until end) {
                val d = perpendicularDistanceMeters(points[i], a, b)
                if (d > maxDist) {
                    maxDist = d
                    maxIdx = i
                }
            }
            if (maxDist > toleranceMeters && maxIdx > start) {
                keep[maxIdx] = true
                stack.addLast(start to maxIdx)
                stack.addLast(maxIdx to end)
            }
        }

        val out = ArrayList<CompactTrackPoint>(points.size)
        for (i in points.indices) {
            if (keep[i]) out += points[i]
        }
        return out
    }

    internal fun perpendicularDistanceMeters(
        p: CompactTrackPoint,
        a: CompactTrackPoint,
        b: CompactTrackPoint
    ): Double {
        val refLat = (a.lat + b.lat) * 0.5
        val cosLat = cos(Math.toRadians(refLat)).coerceAtLeast(0.05)
        val ax = a.lon * METERS_PER_DEG_LAT * cosLat
        val ay = a.lat * METERS_PER_DEG_LAT
        val bx = b.lon * METERS_PER_DEG_LAT * cosLat
        val by = b.lat * METERS_PER_DEG_LAT
        val px = p.lon * METERS_PER_DEG_LAT * cosLat
        val py = p.lat * METERS_PER_DEG_LAT

        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-6) {
            return hypot(px - ax, py - ay)
        }
        val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
        val projX = ax + t * dx
        val projY = ay + t * dy
        return hypot(px - projX, py - projY)
    }

    /**
     * Resamples a polyline to [sampleCount] evenly-spaced points along its arc length,
     * enabling fast direction-invariant route similarity comparison (`A->B` vs `B->A`).
     */
    fun resamplePolyline(points: List<GeoCoord>, sampleCount: Int = 12): List<GeoCoord> {
        if (points.isEmpty()) return emptyList()
        if (points.size == 1 || sampleCount <= 1) return listOf(points.first())
        val cumulative = DoubleArray(points.size)
        for (i in 1 until points.size) {
            cumulative[i] = cumulative[i - 1] + haversineMeters(
                points[i - 1].lat, points[i - 1].lon, points[i].lat, points[i].lon
            )
        }
        val total = cumulative.last()
        if (total < 1.0) return List(sampleCount) { points.first() }

        val out = ArrayList<GeoCoord>(sampleCount)
        var seg = 0
        for (k in 0 until sampleCount) {
            val target = total * k.toDouble() / (sampleCount - 1).toDouble()
            while (seg < points.lastIndex - 1 && cumulative[seg + 1] < target) {
                seg++
            }
            val segStart = cumulative[seg]
            val segEnd = cumulative[seg + 1]
            val frac = if (segEnd > segStart) ((target - segStart) / (segEnd - segStart)).coerceIn(0.0, 1.0) else 0.0
            val p0 = points[seg]
            val p1 = points[seg + 1]
            out += GeoCoord(
                lat = p0.lat + (p1.lat - p0.lat) * frac,
                lon = p0.lon + (p1.lon - p0.lon) * frac
            )
        }
        return out
    }

    /**
     * Direction-invariant average point-to-point distance (meters) between two polylines
     * (checks both forward and reversed alignment so `A->B` and `B->A` match).
     */
    fun routeSimilarityDistanceMeters(a: List<GeoCoord>, b: List<GeoCoord>): Double {
        if (a.size < 2 || b.size < 2) return Double.POSITIVE_INFINITY
        val ra = resamplePolyline(a, 12)
        val rb = resamplePolyline(b, 12)
        var forwardSum = 0.0
        var reverseSum = 0.0
        val n = ra.size
        for (i in 0 until n) {
            forwardSum += haversineMeters(ra[i].lat, ra[i].lon, rb[i].lat, rb[i].lon)
            reverseSum += haversineMeters(ra[i].lat, ra[i].lon, rb[n - 1 - i].lat, rb[n - 1 - i].lon)
        }
        return min(forwardSum, reverseSum) / n.toDouble()
    }

    /**
     * Generates a circle polygon ring (for exporting/rendering approximations if needed).
     */
    fun circleRing(lat: Double, lon: Double, radiusM: Double, segments: Int = 24): List<GeoCoord> {
        val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(0.05)
        val dLat = radiusM / METERS_PER_DEG_LAT
        val dLon = radiusM / (METERS_PER_DEG_LAT * cosLat)
        return List(segments) { idx ->
            val angle = 2.0 * PI * idx / segments.toDouble()
            GeoCoord(lat = lat + dLat * sin(angle), lon = lon + dLon * cos(angle))
        }
    }
}
