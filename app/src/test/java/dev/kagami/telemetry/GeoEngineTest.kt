package dev.kagami.telemetry

import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.geo.CompactTrackPoint
import dev.kagami.telemetry.geo.FrequentRouteClusterer
import dev.kagami.telemetry.geo.GeoCategory
import dev.kagami.telemetry.geo.GeoCoord
import dev.kagami.telemetry.geo.GeoDayAnalytics
import dev.kagami.telemetry.geo.GeoEngineSnapshot
import dev.kagami.telemetry.geo.GeoFix
import dev.kagami.telemetry.geo.GeoGeometry
import dev.kagami.telemetry.geo.GeoJsonCodec
import dev.kagami.telemetry.geo.GeoLiveStatus
import dev.kagami.telemetry.geo.GeoMath
import dev.kagami.telemetry.geo.GeoStateMachine
import dev.kagami.telemetry.geo.GeoZone
import dev.kagami.telemetry.geo.HomeWifiPresenceMonitor
import dev.kagami.telemetry.geo.StoredGeoTrip
import dev.kagami.telemetry.geo.TRIGGER_PROXIMITY_ENTER
import dev.kagami.telemetry.geo.TRIGGER_PROXIMITY_EXIT
import dev.kagami.telemetry.geo.TRIGGER_WIFI_DISCONNECT
import dev.kagami.telemetry.geo.TRIGGER_WIFI_RECONNECT
import dev.kagami.telemetry.geo.TripSummaryMeta
import dev.kagami.telemetry.geo.ZONE_ID_HOME
import dev.kagami.telemetry.geo.ZONE_ID_OUTSIDE
import dev.kagami.telemetry.geo.ZoneTransitionMeta
import dev.kagami.telemetry.ui.components.GeoMapEngine
import androidx.compose.ui.geometry.Offset
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure unit tests for the offline geozone, Douglas-Peucker, hysteresis, and frequent-route engine.
 * Uses strictly synthetic coordinates (0,0 / 50,30) with zero personal locations.
 */
class GeoEngineTest {

    private fun squarePolygon(
        id: String,
        label: String,
        cat: GeoCategory,
        priority: Int,
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        hole: List<GeoCoord>? = null
    ): GeoZone {
        val outer = listOf(
            GeoCoord(minLat, minLon),
            GeoCoord(minLat, maxLon),
            GeoCoord(maxLat, maxLon),
            GeoCoord(maxLat, minLon),
            GeoCoord(minLat, minLon)
        )
        val rings = if (hole != null) listOf(outer, hole) else listOf(outer)
        return GeoZone(
            id = id,
            label = label,
            category = cat,
            priority = priority,
            geometry = GeoGeometry.Polygon(
                rings = rings,
                bbox = GeoMath.computeBBox(rings),
                areaProxySqM = GeoMath.approximateRingAreaSqM(outer)
            )
        )
    }

    @Test
    fun pointInPolygon_handlesOuterRingHolesAndMultiPolygon() {
        val hole = listOf(
            GeoCoord(50.002, 30.002),
            GeoCoord(50.002, 30.004),
            GeoCoord(50.004, 30.004),
            GeoCoord(50.004, 30.002),
            GeoCoord(50.002, 30.002)
        )
        val polyZone = squarePolygon(
            id = "park",
            label = "Park",
            cat = GeoCategory.LEISURE,
            priority = 90,
            minLat = 50.000,
            maxLat = 50.010,
            minLon = 30.000,
            maxLon = 30.010,
            hole = hole
        )

        assertTrue(polyZone.contains(50.001, 30.001))
        assertFalse("Point inside polygon hole must be excluded", polyZone.contains(50.003, 30.003))
        assertFalse("Point outside bbox must be excluded", polyZone.contains(50.020, 30.005))

        val multi = GeoZone(
            id = "campus",
            label = "Campus",
            category = GeoCategory.SCHOOL,
            priority = 100,
            geometry = GeoGeometry.MultiPolygon(
                polygons = listOf(
                    listOf(
                        listOf(
                            GeoCoord(50.000, 30.000),
                            GeoCoord(50.000, 30.001),
                            GeoCoord(50.001, 30.001),
                            GeoCoord(50.001, 30.000)
                        )
                    ),
                    listOf(
                        listOf(
                            GeoCoord(50.005, 30.005),
                            GeoCoord(50.005, 30.006),
                            GeoCoord(50.006, 30.006),
                            GeoCoord(50.006, 30.005)
                        )
                    )
                ),
                bbox = GeoBBoxHelper(50.000, 50.006, 30.000, 30.006),
                areaProxySqM = 10_000.0
            )
        )
        assertTrue(multi.contains(50.0005, 30.0005))
        assertTrue(multi.contains(50.0055, 30.0055))
        assertFalse(multi.contains(50.003, 30.003))
    }

    private fun GeoBBoxHelper(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double) =
        dev.kagami.telemetry.geo.GeoBBox(minLat, maxLat, minLon, maxLon)

    @Test
    fun circleZoneAndPriority_higherPriorityOverridesOuterBoundary() {
        val outerTown = squarePolygon(
            id = "town_boundary",
            label = "Town",
            cat = GeoCategory.VILLAGE,
            priority = 10,
            minLat = 50.000,
            maxLat = 50.050,
            minLon = 30.000,
            maxLon = 30.050
        )
        val school = GeoZone(
            id = "school_1",
            label = "School #1",
            category = GeoCategory.SCHOOL,
            priority = 100,
            geometry = GeoGeometry.Circle(lat = 50.020, lon = 30.020, radiusM = 80.0)
        )
        val zones = listOf(outerTown, school)

        // Inside school circle (and inside town) -> school (priority 100) wins over town (priority 10)
        val insideSchool = GeoMath.resolveZone(50.0203, 30.0202, zones)
        assertEquals("school_1", insideSchool?.id)

        // 200m away from school but still inside town -> town wins
        val inStreet = GeoMath.resolveZone(50.0225, 30.0200, zones)
        assertEquals("town_boundary", inStreet?.id)

        // Outside everything -> null (outside)
        assertNull(GeoMath.resolveZone(50.090, 30.090, zones))
    }

    @Test
    fun geoJsonCodec_roundTripsPolygonMultiPolygonAndPointWithRadius() {
        val raw = """
        {
          "type": "FeatureCollection",
          "features": [
            {
              "type": "Feature",
              "properties": {"id": "home", "label": "Home", "category": "home", "priority": 100, "radius_m": 65},
              "geometry": {"type": "Point", "coordinates": [30.010, 50.010]}
            },
            {
              "type": "Feature",
              "properties": {"id": "school", "label": "School", "category": "school", "priority": 100},
              "geometry": {
                "type": "Polygon",
                "coordinates": [[[30.020, 50.020], [30.022, 50.020], [30.022, 50.022], [30.020, 50.022], [30.020, 50.020]]]
              }
            },
            {
              "type": "Feature",
              "properties": {"id": "town", "label": "Town", "category": "village", "priority": 10},
              "geometry": {
                "type": "MultiPolygon",
                "coordinates": [[[[30.000, 50.000], [30.050, 50.000], [30.050, 50.050], [30.000, 50.050], [30.000, 50.000]]]]
              }
            }
          ]
        }
        """.trimIndent()

        val parsed = GeoJsonCodec.parseFeatureCollection(raw)
        assertEquals(3, parsed.size)
        val home = parsed.first { it.id == "home" }
        assertTrue(home.geometry is GeoGeometry.Circle)
        assertEquals(65.0, (home.geometry as GeoGeometry.Circle).radiusM, 0.01)

        val encoded = GeoJsonCodec.encodeFeatureCollection(parsed)
        val reparsed = GeoJsonCodec.parseFeatureCollection(encoded)
        assertEquals(3, reparsed.size)
        assertEquals("school", GeoMath.resolveZone(50.021, 30.021, reparsed)?.id)
        assertEquals("home", GeoMath.resolveZone(50.010, 30.010, reparsed)?.id)
        assertEquals("town", GeoMath.resolveZone(50.035, 30.035, reparsed)?.id)
    }

    @Test
    fun douglasPeucker_simplifiesStraightJitterWhileKeepingCorners() {
        // Straight East line with tiny <=3m jitter + sharp 200m North turn at the end
        val pts = listOf(
            CompactTrackPoint(50.00000, 30.00000, 0),
            CompactTrackPoint(50.00001, 30.00100, 20),
            CompactTrackPoint(49.99999, 30.00200, 40),
            CompactTrackPoint(50.00001, 30.00300, 60),
            CompactTrackPoint(50.00000, 30.00400, 80), // corner
            CompactTrackPoint(50.00100, 30.00401, 100),
            CompactTrackPoint(50.00200, 30.00400, 120)
        )
        val simplified = GeoMath.douglasPeucker(pts, toleranceMeters = 12.0)
        assertEquals("Start, corner, and end should remain", 3, simplified.size)
        assertEquals(0, simplified.first().dtSec)
        assertEquals(80, simplified[1].dtSec)
        assertEquals(120, simplified.last().dtSec)
    }

    @Test
    fun geoStateMachine_hysteresisHomeWifiAndTripLifecycle() {
        val town = squarePolygon("town", "Town", GeoCategory.VILLAGE, 10, 50.000, 50.050, 30.000, 30.050)
        val home = GeoZone("home", "Home", GeoCategory.HOME, 100, GeoGeometry.Circle(50.010, 30.010, 60.0))
        val school = GeoZone("school", "School", GeoCategory.SCHOOL, 100, GeoGeometry.Circle(50.018, 30.010, 80.0))
        val zones = listOf(town, home, school)

        // 1. On home Wi-Fi -> immediately pinned to home with GPS OFF (nextInterval = 0)
        val t0 = 1_700_000_000_000L
        var u = GeoStateMachine.onHomeWifiTick(GeoEngineSnapshot(), zones, t0)
        assertEquals(ZONE_ID_HOME, u.nextState.currentZoneId)
        assertEquals(0L, u.nextRecommendedIntervalMs)
        assertNotNull(u.emittedTransition)

        // 2. Single noisy GPS jump (accuracy = 50m > 35m) outside home must NOT flip zone immediately
        u = GeoStateMachine.onLocationFix(u.nextState, GeoFix(50.012, 30.010, t0 + 60_000L, accuracyM = 50f), zones)
        assertEquals(ZONE_ID_HOME, u.nextState.currentZoneId)
        assertNull(u.emittedTransition)
        assertEquals("town", u.nextState.pendingZoneId)

        // 3. Second confirming sample in street flips zone to town and opens an active trip from home
        u = GeoStateMachine.onLocationFix(u.nextState, GeoFix(50.013, 30.010, t0 + 120_000L, accuracyM = 45f), zones, stepDeltaSinceLastTick = 120)
        assertEquals("town", u.nextState.currentZoneId)
        assertNotNull(u.emittedTransition)
        assertTrue(u.nextState.activeTripStartMs > 0L)
        assertEquals(GeoStateMachine.ACTIVE_MOVEMENT_INTERVAL_MS, u.nextRecommendedIntervalMs)

        // 4. Mid-trip sample + arrival at school with high accuracy (15m <= 35m) -> emits trip immediately!
        u = GeoStateMachine.onLocationFix(u.nextState, GeoFix(50.0155, 30.010, t0 + 240_000L, accuracyM = 15f), zones, stepDeltaSinceLastTick = 260)
        u = GeoStateMachine.onLocationFix(u.nextState, GeoFix(50.0180, 30.010, t0 + 480_000L, accuracyM = 12f), zones, stepDeltaSinceLastTick = 320)
        assertEquals("school", u.nextState.currentZoneId)
        val trip = u.emittedTrip
        assertNotNull("Arriving at destination anchor zone should emit completed trip", trip)
        assertEquals("home", trip!!.fromZone)
        assertEquals("school", trip.toZone)
        assertTrue("Distance should be ~600-900m, was ${trip.distM}", trip.distM in 450..1_100)
        assertEquals("walk", trip.travelMode)
        assertTrue(trip.steps >= 580)
        assertEquals(0L, u.nextState.activeTripStartMs)

        // 5. Stationary fix inside school slows polling down to 7 minutes
        u = GeoStateMachine.onLocationFix(u.nextState, GeoFix(50.01802, 30.01001, t0 + 780_000L, accuracyM = 12f), zones, stepDeltaSinceLastTick = 0)
        assertEquals(GeoStateMachine.STATIONARY_INTERVAL_MS, u.nextRecommendedIntervalMs)

        // 6. Grossly inaccurate fix (>65m) is ignored cleanly
        val before = u.nextState.currentZoneId
        u = GeoStateMachine.onLocationFix(u.nextState, GeoFix(50.090, 30.090, t0 + 840_000L, accuracyM = 120f), zones)
        assertEquals(before, u.nextState.currentZoneId)
        assertNull(u.emittedTransition)
    }

    @Test
    fun frequentRouteClusterer_mergesRoundTripsAndSplitsDistinctCorridors() {
        val pathDirect = listOf(
            CompactTrackPoint(50.010, 30.010, 0),
            CompactTrackPoint(50.014, 30.010, 180),
            CompactTrackPoint(50.018, 30.010, 360)
        )
        val pathReverse = listOf(
            CompactTrackPoint(50.018, 30.010, 0),
            CompactTrackPoint(50.014, 30.0102, 180),
            CompactTrackPoint(50.010, 30.010, 360)
        )
        // Detour ~500m East
        val pathDetour = listOf(
            CompactTrackPoint(50.010, 30.010, 0),
            CompactTrackPoint(50.014, 30.018, 300),
            CompactTrackPoint(50.018, 30.010, 600)
        )

        val t1 = StoredGeoTrip("t1", "home", "дом", "school", "школа", 1000L, 601_000L, 600_000L, 900, 1100, 5.4, "walk", "", pathDirect)
        val t2 = StoredGeoTrip("t2", "school", "школа", "home", "дом", 2_000_000L, 2_720_000L, 720_000L, 920, 1140, 4.6, "walk", "", pathReverse)
        val t3 = StoredGeoTrip("t3", "home", "дом", "school", "школа", 5_000_000L, 5_900_000L, 900_000L, 1600, 2000, 6.4, "walk", "", pathDetour)

        val cid1 = FrequentRouteClusterer.assignClusterId(t1, emptyList())
        val cid2 = FrequentRouteClusterer.assignClusterId(t2, listOf(t1.copy(routeClusterId = cid1)))
        val cid3 = FrequentRouteClusterer.assignClusterId(t3, listOf(t1.copy(routeClusterId = cid1), t2.copy(routeClusterId = cid2)))

        assertEquals("Forward and reverse along same street must merge", cid1, cid2)
        assertNotEquals("500m detour must get a separate cluster", cid1, cid3)

        val clusters = FrequentRouteClusterer.summarize(listOf(t1, t2, t3))
        assertEquals(2, clusters.size)
        assertEquals(2, clusters.first().tripCount)
        assertEquals("home", clusters.first().fromZone)
        assertEquals(660_000L, clusters.first().avgDurationMs)
        assertEquals(910, clusters.first().avgDistanceM)
    }

    @Test
    fun geoDayAnalytics_computesDwellTimesAndKindMapIncludesGeoEvents() {
        val kinds = EventKind.kindMap()
        assertEquals("zone_transition", kinds["70"])
        assertEquals("trip_summary", kinds["71"])

        val dayStart = 1_700_000_000_000L
        val dayEnd = dayStart + 24L * 3_600_000L
        val rows = listOf(
            DayTimelineEventRow(
                tsMs = dayStart - 3_600_000L,
                kind = EventKind.ZONE_TRANSITION,
                pkgId = null,
                pkgName = null,
                valInt = 0L,
                metaJson = GeoDayAnalytics.encodeTransitionMeta(ZoneTransitionMeta("home", "дом", "home"))
            ),
            DayTimelineEventRow(
                tsMs = dayStart + 8L * 3_600_000L,
                kind = EventKind.ZONE_TRANSITION,
                pkgId = null,
                pkgName = null,
                valInt = 8L * 3_600_000L,
                metaJson = GeoDayAnalytics.encodeTransitionMeta(ZoneTransitionMeta("school", "школа", "school", "home", 8L * 3_600_000L, 400))
            ),
            DayTimelineEventRow(
                tsMs = dayStart + 14L * 3_600_000L,
                kind = EventKind.ZONE_TRANSITION,
                pkgId = null,
                pkgName = null,
                valInt = 6L * 3_600_000L,
                metaJson = GeoDayAnalytics.encodeTransitionMeta(ZoneTransitionMeta("home", "дом", "home", "school", 6L * 3_600_000L, 600))
            ),
            DayTimelineEventRow(
                tsMs = dayStart + 14L * 3_600_000L,
                kind = EventKind.TRIP_SUMMARY,
                pkgId = null,
                pkgName = null,
                valInt = 1100L,
                metaJson = GeoDayAnalytics.encodeTripMeta(
                    TripSummaryMeta(
                        tripId = "trip_fallback",
                        fromZone = "school",
                        fromLabel = "школа",
                        toZone = "home",
                        toLabel = "дом",
                        startMs = dayStart + 13L * 3_600_000L + 45L * 60_000L,
                        endMs = dayStart + 14L * 3_600_000L,
                        durMs = 15L * 60_000L,
                        distM = 1100,
                        steps = 1300
                    )
                )
            )
        )

        val overview = GeoDayAnalytics.buildOverview(
            rows = rows,
            rangeStartMs = dayStart,
            rangeEndMs = dayEnd,
            allStoredTrips = emptyList(),
            nowMs = dayStart + 16L * 3_600_000L
        )
        val homeSlice = overview.zoneSlices.first { it.zoneId == "home" }
        val schoolSlice = overview.zoneSlices.first { it.zoneId == "school" }
        assertEquals(10L * 3_600_000L, homeSlice.durationMs) // 00-08 + 14-16
        assertEquals(6L * 3_600_000L, schoolSlice.durationMs) // 08-14
        assertEquals(1, overview.trips.size)
        assertEquals(1100, overview.totalDistanceM)
    }

    @Test
    fun geoStateMachine_rejectsImpossibleGpsTeleportSpikeAndKeepsTripClean() {
        val town = squarePolygon("town", "Town", GeoCategory.VILLAGE, 10, 50.000, 50.050, 30.000, 30.050)
        val school = GeoZone("school", "School", GeoCategory.SCHOOL, 100, GeoGeometry.Circle(50.018, 30.010, 80.0))
        val zones = listOf(town, school)

        val t0 = 1_700_000_000_000L
        var u = GeoStateMachine.onLocationFix(
            GeoEngineSnapshot(),
            GeoFix(50.0180, 30.0100, t0, accuracyM = 12f),
            zones
        )
        assertEquals("school", u.nextState.currentZoneId)

        // Sudden 5 km jump in 10 seconds (~1800 km/h) -> must be rejected as teleport spike!
        val spike = GeoFix(50.0630, 30.0100, t0 + 10_000L, accuracyM = 15f)
        assertTrue(GeoStateMachine.isTeleportSpike(u.nextState.lastFixLat, u.nextState.lastFixLon, u.nextState.lastFixTsMs, spike))
        u = GeoStateMachine.onLocationFix(u.nextState, spike, zones, stepDeltaSinceLastTick = 5)
        assertEquals("school", u.nextState.currentZoneId)
        assertEquals(50.0180, u.nextState.lastFixLat!!, 1e-6)
        assertNull(u.emittedTransition)

        // Accuracy > 60m (e.g. 62m) must also be rejected
        u = GeoStateMachine.onLocationFix(
            u.nextState,
            GeoFix(50.0250, 30.0100, t0 + 60_000L, accuracyM = 62f),
            zones
        )
        assertEquals("school", u.nextState.currentZoneId)

        // Legitimate 60 km/h car move (~1 km in 60s) must be accepted
        val carMove = GeoFix(50.0270, 30.0100, t0 + 60_000L, accuracyM = 14f)
        assertFalse(GeoStateMachine.isTeleportSpike(u.nextState.lastFixLat, u.nextState.lastFixLon, u.nextState.lastFixTsMs, carMove))
        u = GeoStateMachine.onLocationFix(u.nextState, carMove, zones)
        assertEquals("town", u.nextState.currentZoneId)
    }

    @Test
    fun geoZoneStore_mergeZonesPreservingHomeKeepsPinnedHomeWhenRemoteLacksIt() {
        val localHome = GeoZone("home", "Дом", GeoCategory.HOME, 100, GeoGeometry.Circle(50.010, 30.010, 60.0))
        val oldShop = GeoZone("old_shop", "Old Shop", GeoCategory.SHOP, 95, GeoGeometry.Circle(50.012, 30.012, 50.0))
        val newSchool = GeoZone("school_1", "School 1", GeoCategory.SCHOOL, 100, GeoGeometry.Circle(50.018, 30.010, 80.0))

        val merged = dev.kagami.telemetry.geo.GeoZoneStore.mergeZonesPreservingHome(
            existing = listOf(localHome, oldShop),
            incoming = listOf(newSchool)
        )
        assertEquals(2, merged.size)
        assertTrue(merged.any { it.id == "school_1" })
        assertTrue(merged.any { it.id == "home" })
        assertFalse(merged.any { it.id == "old_shop" })

        val remoteHome = GeoZone("home", "Remote Home", GeoCategory.HOME, 100, GeoGeometry.Circle(50.011, 30.011, 55.0))
        val replaced = dev.kagami.telemetry.geo.GeoZoneStore.mergeZonesPreservingHome(
            existing = listOf(localHome),
            incoming = listOf(newSchool, remoteHome)
        )
        assertEquals(2, replaced.size)
        assertEquals("Remote Home", replaced.first { it.id == "home" }.label)
    }

    @Test
    fun shortWifiOuting_andProximityAlert_emitExactTriggersAndDurations() {
        val home = GeoZone("home", "дом", GeoCategory.HOME, 100, GeoGeometry.Circle(50.010, 30.010, 40.0))
        val zones = listOf(home)
        val t0 = 1_700_000_000_000L

        // Start at home on Wi-Fi
        var u = GeoStateMachine.onHomeWifiTick(GeoEngineSnapshot(), zones, t0)
        assertEquals(ZONE_ID_HOME, u.nextState.currentZoneId)
        assertTrue(u.nextState.onHomeWifi)

        // Disconnect from home Wi-Fi for a 5-minute errand
        val tLeave = t0 + 3_600_000L
        u = GeoStateMachine.onHomeWifiDisconnected(u.nextState, zones, tLeave)
        assertEquals(ZONE_ID_OUTSIDE, u.nextState.currentZoneId)
        assertFalse(u.nextState.onHomeWifi)
        assertEquals(TRIGGER_WIFI_DISCONNECT, u.emittedTransition?.second?.trigger)

        // Reconnect 5 minutes later -> return transition carries exact 5m duration
        val tReturn = tLeave + 5L * 60_000L
        u = GeoStateMachine.onHomeWifiTick(u.nextState, zones, tReturn, stepDeltaSinceLastTick = 320, trigger = TRIGGER_WIFI_RECONNECT)
        assertEquals(ZONE_ID_HOME, u.nextState.currentZoneId)
        assertTrue(u.nextState.onHomeWifi)
        assertEquals(0L, u.nextRecommendedIntervalMs)
        assertEquals(TRIGGER_WIFI_RECONNECT, u.emittedTransition?.second?.trigger)
        assertEquals(5L * 60_000L, u.emittedTransition?.second?.durMs)
        assertEquals(320, u.emittedTransition?.second?.steps)

        // Framework proximity alert exit & enter (0% GMS)
        val tProxExit = tReturn + 600_000L
        u = GeoStateMachine.onProximityAlert(u.nextState, zones, entering = false, nowMs = tProxExit)
        assertEquals(ZONE_ID_OUTSIDE, u.nextState.currentZoneId)
        assertEquals(TRIGGER_PROXIMITY_EXIT, u.emittedTransition?.second?.trigger)

        val tProxEnter = tProxExit + 4L * 60_000L
        u = GeoStateMachine.onProximityAlert(u.nextState, zones, entering = true, nowMs = tProxEnter)
        assertEquals(ZONE_ID_HOME, u.nextState.currentZoneId)
        assertFalse("Proximity enter alone must not pretend Wi-Fi is connected", u.nextState.onHomeWifi)
        assertEquals(TRIGGER_PROXIMITY_ENTER, u.emittedTransition?.second?.trigger)
    }

    @Test
    fun geoJsonLineStringAndWater_roundTripAndNeverHijackZoneMatching() {
        val raw = """
        {
          "type": "FeatureCollection",
          "features": [
            {
              "type": "Feature",
              "properties": {"id": "road_main", "label": "ул. Центральная", "category": "road", "road_class": "primary", "priority": 8},
              "geometry": {"type": "LineString", "coordinates": [[30.000, 50.000], [30.020, 50.000]]}
            },
            {
              "type": "Feature",
              "properties": {"id": "river_1", "label": "р. Река", "category": "water", "priority": 4},
              "geometry": {"type": "MultiLineString", "coordinates": [[[30.000, 50.005], [30.020, 50.005]]]}
            },
            {
              "type": "Feature",
              "properties": {"id": "shop_1", "label": "Магазин", "category": "shop", "priority": 96, "radius_m": 45},
              "geometry": {"type": "Point", "coordinates": [30.010, 50.000]}
            }
          ]
        }
        """.trimIndent()

        val parsed = GeoJsonCodec.parseFeatureCollection(raw)
        assertEquals(3, parsed.size)
        val road = parsed.first { it.id == "road_main" }
        assertEquals(GeoCategory.ROAD, road.category)
        assertEquals("primary", road.roadClass)
        assertTrue(road.geometry is GeoGeometry.LineString)
        assertFalse(road.contains(50.000, 30.005))

        // Standing directly on the road away from the shop resolves to null (outside), NOT road_main
        assertNull(GeoMath.resolveZone(50.000, 30.002, parsed))
        assertEquals("shop_1", GeoMath.resolveZone(50.000, 30.010, parsed)?.id)

        // Round-trip encode/decode preserves LineString & MultiLineString
        val reparsed = GeoJsonCodec.parseFeatureCollection(GeoJsonCodec.encodeFeatureCollection(parsed))
        assertEquals(3, reparsed.size)
        assertTrue(reparsed.first { it.id == "river_1" }.geometry is GeoGeometry.MultiLineString)
    }

    @Test
    fun homeWifiAutoDetect_requiresMultiNightDominance() {
        val day1 = 1_700_000_000_000L
        val day2 = day1 + 24L * 3_600_000L
        val goodSamples = listOf(
            day1 to "hash_home",
            day1 + 3_600_000L to "hash_home",
            day2 to "hash_home",
            day2 + 3_600_000L to "hash_other"
        )
        assertEquals("hash_home", HomeWifiPresenceMonitor.inferDominantHomeWifiHash(goodSamples, ZoneOffset.UTC))

        // Single night only -> must NOT auto-lock
        val singleNight = listOf(day1 to "hash_home", day1 + 1000L to "hash_home", day1 + 2000L to "hash_home")
        assertNull(HomeWifiPresenceMonitor.inferDominantHomeWifiHash(singleNight, ZoneOffset.UTC))
    }

    @Test
    fun mapEngine_zoomLabelsHitTestAndVisitStatsWorkDeterministically() {
        val primaryRoad = GeoZone(
            "r1", "ул. Главная", GeoCategory.ROAD, 8,
            GeoGeometry.LineString(listOf(GeoCoord(50.0, 30.0), GeoCoord(50.01, 30.01)), GeoBBoxHelper(50.0, 50.01, 30.0, 30.01)),
            roadClass = "primary"
        )
        val residentialRoad = GeoZone(
            "r2", "ул. Тихая", GeoCategory.ROAD, 5,
            GeoGeometry.LineString(listOf(GeoCoord(50.0, 30.0), GeoCoord(50.01, 30.0)), GeoBBoxHelper(50.0, 50.01, 30.0, 30.0)),
            roadClass = "residential"
        )
        val home = GeoZone("home", "Дом", GeoCategory.HOME, 100, GeoGeometry.Circle(50.005, 30.005, 40.0))
        val school = GeoZone("school_1", "Школа №1", GeoCategory.SCHOOL, 100, GeoGeometry.Circle(50.008, 30.008, 60.0))
        val smallShop = GeoZone("shop_1", "Кафе (ул. Тихая, 5)", GeoCategory.SHOP, 95, GeoGeometry.Circle(50.002, 30.002, 35.0))
        val zones = listOf(primaryRoad, residentialRoad, home, school, smallShop)

        // Zoom 1.0x: primary road, home, school visible; residential road & minor shop hidden
        assertTrue(GeoMapEngine.isLabelVisibleAtScale(primaryRoad, 1.0f))
        assertTrue(GeoMapEngine.isLabelVisibleAtScale(home, 1.0f))
        assertTrue(GeoMapEngine.isLabelVisibleAtScale(school, 1.0f))
        assertFalse(GeoMapEngine.isLabelVisibleAtScale(residentialRoad, 1.0f))
        assertFalse(GeoMapEngine.isLabelVisibleAtScale(smallShop, 1.0f))

        // Zoom 3.5x: residential road & minor shop appear, and full label is preserved
        assertTrue(GeoMapEngine.isLabelVisibleAtScale(residentialRoad, 3.5f))
        assertTrue(GeoMapEngine.isLabelVisibleAtScale(smallShop, 3.5f))
        assertEquals("Пятёрочка", GeoMapEngine.compactMapLabel("Пятёрочка (ул. Центральная, 15)", 2.0f))
        assertEquals("Пятёрочка (ул. Центральная, 15)", GeoMapEngine.compactMapLabel("Пятёрочка (ул. Центральная, 15)", 3.5f))

        // Hit-test directly on school center hits school_1 (not road)
        val vp = GeoMapEngine.buildViewport(GeoBBoxHelper(50.0, 50.01, 30.0, 30.01), 400f, 400f, 20f, 1f, Offset.Zero)
        val schoolScreenPt = vp.project(GeoCoord(50.008, 30.008))
        assertEquals("school_1", GeoMapEngine.hitTestZone(schoolScreenPt, vp, zones, touchRadiusPx = 24f)?.id)

        // Marker resolves cleanly for Home Wi-Fi vs GPS
        val markerWifi = GeoMapEngine.resolveCurrentMarker(GeoLiveStatus(onHomeWifi = true), zones)
        assertNotNull(markerWifi)
        assertTrue(markerWifi!!.isHomeWifi)
        assertEquals("сейчас · дома по Wi-Fi", markerWifi.statusText)

        // Visit stats aggregation
        val t0 = 1_700_000_000_000L
        val rows = listOf(
            DayTimelineEventRow(t0, EventKind.ZONE_TRANSITION, null, null, 0L, GeoDayAnalytics.encodeTransitionMeta(ZoneTransitionMeta("home", "Дом", "home"))),
            DayTimelineEventRow(t0 + 3_600_000L, EventKind.ZONE_TRANSITION, null, null, 0L, GeoDayAnalytics.encodeTransitionMeta(ZoneTransitionMeta("school_1", "Школа №1", "school"))),
            DayTimelineEventRow(t0 + 7_200_000L, EventKind.ZONE_TRANSITION, null, null, 0L, GeoDayAnalytics.encodeTransitionMeta(ZoneTransitionMeta("home", "Дом", "home")))
        )
        val stats = GeoDayAnalytics.computeZoneVisitStats(rows, nowMs = t0 + 9_000_000L)
        assertEquals(2, stats["home"]?.totalVisits)
        assertEquals(1, stats["school_1"]?.totalVisits)
        assertEquals(3_600_000L, stats["school_1"]?.totalDurationMs)
        assertEquals(t0 + 3_600_000L, stats["school_1"]?.lastVisitTsMs)
    }
}
