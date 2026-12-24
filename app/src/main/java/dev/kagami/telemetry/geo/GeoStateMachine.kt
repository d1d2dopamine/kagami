package dev.kagami.telemetry.geo

import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.roundToInt

@Serializable
data class GeoEngineSnapshot(
    val currentZoneId: String? = null,
    val currentZoneLabel: String? = null,
    val currentZoneCategory: String = GeoCategory.OUTSIDE.id,
    val currentZoneEnteredAtMs: Long = 0L,
    val currentZoneSteps: Int = 0,
    val pendingZoneId: String? = null,
    val pendingZoneHits: Int = 0,
    val onHomeWifi: Boolean = false,
    val lastFixLat: Double? = null,
    val lastFixLon: Double? = null,
    val lastFixTsMs: Long = 0L,
    val lastFixAccuracyM: Float? = null,
    val lastFixProvider: String? = null,
    val lastTransitionTsMs: Long = 0L,
    val lastTrigger: String? = null,
    val activeTripStartMs: Long = 0L,
    val activeTripFromZoneId: String? = null,
    val activeTripFromLabel: String? = null,
    val activeTripSteps: Int = 0,
    val activeTripPoints: List<CompactTrackPoint> = emptyList()
)

data class GeoEngineUpdate(
    val nextState: GeoEngineSnapshot,
    val emittedTransition: Pair<Long, ZoneTransitionMeta>? = null,
    val emittedTrip: StoredGeoTrip? = null,
    val nextRecommendedIntervalMs: Long = GeoStateMachine.STATIONARY_INTERVAL_MS
)

/**
 * Pure, deterministic state machine for offline geofencing & trip recording:
 * - Home Wi-Fi short-circuit: while on home Wi-Fi, zone = `home`, GPS stays 100% OFF (0% battery).
 * - GPS drift hysteresis & anti-teleport: ignores noisy fixes (>60 m) and physically impossible
 *   teleport spikes (>140 km/h over >=250 m), requires 2 consecutive confirming samples
 *   unless accuracy <= 35 m, preventing ping-ponging across polygon boundaries.
 * - Trip lifecycle: leaving an anchor zone (or walking >=120 m outside) records points, simplifies
 *   via Douglas-Peucker (~12 m), classifies walk/bike/vehicle speed, and emits `k=70` & `k=71`.
 */
object GeoStateMachine {

    const val MAX_ACCEPTABLE_ACCURACY_M: Float = 60f
    const val CONFIDENT_ACCURACY_M: Float = 35f
    const val MAX_REALISTIC_SPEED_KMH: Double = 140.0
    const val MIN_TELEPORT_CHECK_DIST_M: Double = 250.0
    const val MAX_TELEPORT_WINDOW_MS: Long = 1_800_000L          // 30 min
    const val ACTIVE_MOVEMENT_INTERVAL_MS: Long = 75_000L       // 75s (within 60-90s spec)
    const val STATIONARY_INTERVAL_MS: Long = 420_000L           // 7 min (within 5-10 min spec)
    const val MIN_TRIP_DISTANCE_M: Int = 90
    const val MIN_TRIP_DURATION_MS: Long = 60_000L
    const val DOUGLAS_PEUCKER_TOLERANCE_M: Double = 12.0
    const val MIN_DISPLACEMENT_MOVING_M: Double = 22.0
    const val MAX_ACTIVE_TRIP_POINTS: Int = 600

    /**
     * Detects physically impossible GPS / cell-tower multipath jumps (>140 km/h over >=250 m
     * within a 30-minute window) so a single bad fix cannot poison zone dwell times or trips.
     */
    fun isTeleportSpike(
        prevLat: Double?,
        prevLon: Double?,
        prevTsMs: Long,
        fix: GeoFix
    ): Boolean {
        if (prevLat == null || prevLon == null || prevTsMs <= 0L) return false
        val dtMs = fix.tsMs - prevTsMs
        if (dtMs <= 0L || dtMs > MAX_TELEPORT_WINDOW_MS) return false
        val distM = GeoMath.haversineMeters(prevLat, prevLon, fix.lat, fix.lon)
        if (distM < MIN_TELEPORT_CHECK_DIST_M) return false
        val speedKmh = (distM / 1000.0) / (dtMs.toDouble() / 3_600_000.0)
        return speedKmh > MAX_REALISTIC_SPEED_KMH
    }

    /**
     * Called when the device is confirmed to be on the user's remembered home Wi-Fi.
     * Immediately pins zone to `home` without activating GPS.
     */
    fun onHomeWifiTick(
        state: GeoEngineSnapshot,
        zones: List<GeoZone>,
        nowMs: Long,
        stepDeltaSinceLastTick: Int = 0,
        trigger: String? = null
    ): GeoEngineUpdate {
        val homeZone = zones.firstOrNull { it.category == GeoCategory.HOME || it.id == ZONE_ID_HOME }
        val homeId = homeZone?.id ?: ZONE_ID_HOME
        val homeLabel = homeZone?.label ?: ZONE_LABEL_HOME_RU
        val steps = stepDeltaSinceLastTick.coerceAtLeast(0)

        var next = state.copy(
            onHomeWifi = true,
            pendingZoneId = null,
            pendingZoneHits = 0
        )

        var transition: Pair<Long, ZoneTransitionMeta>? = null
        var completedTrip: StoredGeoTrip? = null

        if (state.currentZoneId != homeId) {
            val prevDur = if (state.currentZoneEnteredAtMs > 0L) {
                (nowMs - state.currentZoneEnteredAtMs).coerceAtLeast(0L)
            } else 0L
            val effTrigger = trigger ?: if (state.currentZoneId != null) TRIGGER_WIFI_RECONNECT else null
            transition = nowMs to ZoneTransitionMeta(
                zoneId = homeId,
                label = homeLabel,
                category = GeoCategory.HOME.id,
                prevZoneId = state.currentZoneId,
                durMs = prevDur,
                steps = state.currentZoneSteps + steps,
                trigger = effTrigger
            )
            // If returning from an active away trip, close the trip into Home.
            if (state.activeTripStartMs > 0L && state.activeTripPoints.size >= 2) {
                completedTrip = buildCompletedTrip(
                    state = state,
                    toZoneId = homeId,
                    toLabel = homeLabel,
                    endMs = nowMs,
                    extraSteps = steps
                )
            }
            next = next.copy(
                currentZoneId = homeId,
                currentZoneLabel = homeLabel,
                currentZoneCategory = GeoCategory.HOME.id,
                currentZoneEnteredAtMs = nowMs,
                currentZoneSteps = 0,
                lastTransitionTsMs = nowMs,
                lastTrigger = effTrigger,
                activeTripStartMs = 0L,
                activeTripFromZoneId = null,
                activeTripFromLabel = null,
                activeTripSteps = 0,
                activeTripPoints = emptyList()
            )
        } else {
            next = next.copy(currentZoneSteps = state.currentZoneSteps + steps)
        }

        return GeoEngineUpdate(
            nextState = next,
            emittedTransition = transition,
            emittedTrip = completedTrip,
            nextRecommendedIntervalMs = 0L // 0 = GPS completely off while on home Wi-Fi
        )
    }

    /**
     * Event-driven leave-home transition fired after the debounced home Wi-Fi disconnect (45-60s).
     * Captures short outings (3-10 min, e.g. taking out trash) even if no GPS polling tick ran.
     */
    fun onHomeWifiDisconnected(
        state: GeoEngineSnapshot,
        zones: List<GeoZone>,
        nowMs: Long,
        stepDeltaSinceLastTick: Int = 0
    ): GeoEngineUpdate {
        val wasAtHome = state.onHomeWifi ||
            state.currentZoneId == ZONE_ID_HOME ||
            state.currentZoneCategory == GeoCategory.HOME.id
        if (!wasAtHome) {
            return GeoEngineUpdate(
                nextState = state.copy(onHomeWifi = false),
                nextRecommendedIntervalMs = ACTIVE_MOVEMENT_INTERVAL_MS
            )
        }
        val homeZone = zones.firstOrNull { it.category == GeoCategory.HOME || it.id == ZONE_ID_HOME }
        val prevId = state.currentZoneId ?: homeZone?.id ?: ZONE_ID_HOME
        val prevLabel = state.currentZoneLabel ?: homeZone?.label ?: ZONE_LABEL_HOME_RU
        val steps = stepDeltaSinceLastTick.coerceAtLeast(0)
        val prevDur = if (state.currentZoneEnteredAtMs > 0L) {
            (nowMs - state.currentZoneEnteredAtMs).coerceAtLeast(0L)
        } else 0L

        val transition = nowMs to ZoneTransitionMeta(
            zoneId = ZONE_ID_OUTSIDE,
            label = ZONE_LABEL_AWAY_RU,
            category = GeoCategory.OUTSIDE.id,
            prevZoneId = prevId,
            durMs = prevDur,
            steps = state.currentZoneSteps + steps,
            trigger = TRIGGER_WIFI_DISCONNECT
        )

        val seedPoints = if (homeZone != null) {
            val c = GeoMath.geometryCenter(homeZone.geometry)
            listOf(CompactTrackPoint(c.lat, c.lon, 0))
        } else if (state.lastFixLat != null && state.lastFixLon != null) {
            listOf(CompactTrackPoint(state.lastFixLat, state.lastFixLon, 0))
        } else {
            emptyList()
        }

        val next = state.copy(
            currentZoneId = ZONE_ID_OUTSIDE,
            currentZoneLabel = ZONE_LABEL_AWAY_RU,
            currentZoneCategory = GeoCategory.OUTSIDE.id,
            currentZoneEnteredAtMs = nowMs,
            currentZoneSteps = 0,
            pendingZoneId = null,
            pendingZoneHits = 0,
            onHomeWifi = false,
            lastTransitionTsMs = nowMs,
            lastTrigger = TRIGGER_WIFI_DISCONNECT,
            activeTripStartMs = nowMs,
            activeTripFromZoneId = prevId,
            activeTripFromLabel = prevLabel,
            activeTripSteps = 0,
            activeTripPoints = seedPoints
        )

        return GeoEngineUpdate(
            nextState = next,
            emittedTransition = transition,
            emittedTrip = null,
            nextRecommendedIntervalMs = ACTIVE_MOVEMENT_INTERVAL_MS
        )
    }

    /**
     * Event-driven transition from Android framework `LocationManager.addProximityAlert`
     * on the compact home geofence (zero GMS, zero continuous GPS).
     */
    fun onProximityAlert(
        state: GeoEngineSnapshot,
        zones: List<GeoZone>,
        entering: Boolean,
        nowMs: Long,
        stepDeltaSinceLastTick: Int = 0
    ): GeoEngineUpdate {
        return if (entering) {
            onHomeWifiTick(
                state = state,
                zones = zones,
                nowMs = nowMs,
                stepDeltaSinceLastTick = stepDeltaSinceLastTick,
                trigger = TRIGGER_PROXIMITY_ENTER
            ).let { upd ->
                // Preserve real Wi-Fi flag (proximity enter doesn't guarantee Wi-Fi is connected yet)
                upd.copy(nextState = upd.nextState.copy(onHomeWifi = state.onHomeWifi))
            }
        } else {
            val wasAtHome = state.currentZoneId == ZONE_ID_HOME ||
                state.currentZoneCategory == GeoCategory.HOME.id
            if (!wasAtHome) {
                return GeoEngineUpdate(
                    nextState = state,
                    nextRecommendedIntervalMs = ACTIVE_MOVEMENT_INTERVAL_MS
                )
            }
            val homeZone = zones.firstOrNull { it.category == GeoCategory.HOME || it.id == ZONE_ID_HOME }
            val prevId = state.currentZoneId ?: homeZone?.id ?: ZONE_ID_HOME
            val prevLabel = state.currentZoneLabel ?: homeZone?.label ?: ZONE_LABEL_HOME_RU
            val steps = stepDeltaSinceLastTick.coerceAtLeast(0)
            val prevDur = if (state.currentZoneEnteredAtMs > 0L) {
                (nowMs - state.currentZoneEnteredAtMs).coerceAtLeast(0L)
            } else 0L
            val transition = nowMs to ZoneTransitionMeta(
                zoneId = ZONE_ID_OUTSIDE,
                label = ZONE_LABEL_AWAY_RU,
                category = GeoCategory.OUTSIDE.id,
                prevZoneId = prevId,
                durMs = prevDur,
                steps = state.currentZoneSteps + steps,
                trigger = TRIGGER_PROXIMITY_EXIT
            )
            val next = state.copy(
                currentZoneId = ZONE_ID_OUTSIDE,
                currentZoneLabel = ZONE_LABEL_AWAY_RU,
                currentZoneCategory = GeoCategory.OUTSIDE.id,
                currentZoneEnteredAtMs = nowMs,
                currentZoneSteps = 0,
                pendingZoneId = null,
                pendingZoneHits = 0,
                onHomeWifi = false,
                lastTransitionTsMs = nowMs,
                lastTrigger = TRIGGER_PROXIMITY_EXIT,
                activeTripStartMs = if (state.activeTripStartMs > 0L) state.activeTripStartMs else nowMs,
                activeTripFromZoneId = state.activeTripFromZoneId ?: prevId,
                activeTripFromLabel = state.activeTripFromLabel ?: prevLabel
            )
            GeoEngineUpdate(
                nextState = next,
                emittedTransition = transition,
                emittedTrip = null,
                nextRecommendedIntervalMs = ACTIVE_MOVEMENT_INTERVAL_MS
            )
        }
    }

    /**
     * Called when away from home Wi-Fi with a fresh [LocationManager] fix.
     */
    fun onLocationFix(
        state: GeoEngineSnapshot,
        fix: GeoFix,
        zones: List<GeoZone>,
        stepDeltaSinceLastTick: Int = 0
    ): GeoEngineUpdate {
        val steps = stepDeltaSinceLastTick.coerceAtLeast(0)
        // Drop grossly inaccurate fixes (>60m) or physically impossible teleport jumps (>140 km/h)
        if (fix.accuracyM > MAX_ACCEPTABLE_ACCURACY_M ||
            isTeleportSpike(state.lastFixLat, state.lastFixLon, state.lastFixTsMs, fix)
        ) {
            return GeoEngineUpdate(
                nextState = state.copy(
                    onHomeWifi = false,
                    currentZoneSteps = state.currentZoneSteps + steps,
                    activeTripSteps = if (state.activeTripStartMs > 0L) state.activeTripSteps + steps else 0
                ),
                nextRecommendedIntervalMs = if (state.activeTripStartMs > 0L || steps > 0) {
                    ACTIVE_MOVEMENT_INTERVAL_MS
                } else {
                    STATIONARY_INTERVAL_MS
                }
            )
        }

        val displacementM = if (state.lastFixLat != null && state.lastFixLon != null) {
            GeoMath.haversineMeters(state.lastFixLat, state.lastFixLon, fix.lat, fix.lon)
        } else {
            0.0
        }
        val isMoving = displacementM >= MIN_DISPLACEMENT_MOVING_M || steps >= 15

        val matched = GeoMath.resolveZone(fix.lat, fix.lon, zones)
        val candidateId = matched?.id ?: ZONE_ID_OUTSIDE
        val candidateLabel = matched?.label ?: ZONE_LABEL_OUTSIDE_RU
        val candidateCategory = matched?.category ?: GeoCategory.OUTSIDE

        var next = state.copy(
            onHomeWifi = false,
            lastFixLat = fix.lat,
            lastFixLon = fix.lon,
            lastFixTsMs = fix.tsMs,
            lastFixAccuracyM = fix.accuracyM,
            lastFixProvider = fix.provider
        )

        var emittedTransition: Pair<Long, ZoneTransitionMeta>? = null
        var emittedTrip: StoredGeoTrip? = null

        val isInitialZone = state.currentZoneId == null
        val zoneChanged = candidateId != state.currentZoneId

        val confirmChange = when {
            !zoneChanged -> false
            isInitialZone -> true
            fix.accuracyM <= CONFIDENT_ACCURACY_M -> true
            state.pendingZoneId == candidateId && state.pendingZoneHits >= 1 -> true
            else -> false
        }

        if (zoneChanged && !confirmChange) {
            // Stage candidate zone for hysteresis confirmation on the next fix
            next = next.copy(
                pendingZoneId = candidateId,
                pendingZoneHits = if (state.pendingZoneId == candidateId) state.pendingZoneHits + 1 else 1,
                currentZoneSteps = state.currentZoneSteps + steps
            )
        } else if (zoneChanged && confirmChange) {
            val prevZoneId = state.currentZoneId
            val prevLabel = state.currentZoneLabel ?: prevZoneId ?: ZONE_LABEL_OUTSIDE_RU
            val prevCategory = GeoCategory.fromId(state.currentZoneCategory)
            val prevDur = if (state.currentZoneEnteredAtMs > 0L) {
                (fix.tsMs - state.currentZoneEnteredAtMs).coerceAtLeast(0L)
            } else 0L

            emittedTransition = fix.tsMs to ZoneTransitionMeta(
                zoneId = candidateId,
                label = candidateLabel,
                category = candidateCategory.id,
                prevZoneId = prevZoneId,
                durMs = prevDur,
                steps = state.currentZoneSteps + steps,
                trigger = TRIGGER_GPS
            )

            val enteringAnchor = isAnchorCategory(candidateCategory)
            val leavingAnchor = prevZoneId != null && isAnchorCategory(prevCategory)

            if (enteringAnchor && state.activeTripStartMs > 0L) {
                // Arrived at a destination anchor zone -> finalize trip!
                val withDestPoint = appendPointToTrip(state, fix, steps)
                emittedTrip = buildCompletedTrip(
                    state = withDestPoint,
                    toZoneId = candidateId,
                    toLabel = candidateLabel,
                    endMs = fix.tsMs,
                    extraSteps = 0
                )
                next = next.copy(
                    activeTripStartMs = 0L,
                    activeTripFromZoneId = null,
                    activeTripFromLabel = null,
                    activeTripSteps = 0,
                    activeTripPoints = emptyList()
                )
            } else if (leavingAnchor && !enteringAnchor) {
                // Left an anchor zone into street/village/outside -> start a new trip!
                val startPoints = ArrayList<CompactTrackPoint>(2)
                if (state.lastFixLat != null && state.lastFixLon != null) {
                    startPoints += CompactTrackPoint(state.lastFixLat, state.lastFixLon, 0)
                }
                val dt = if (startPoints.isNotEmpty() && state.lastFixTsMs > 0L) {
                    ((fix.tsMs - state.lastFixTsMs) / 1000L).toInt().coerceAtLeast(0)
                } else 0
                startPoints += CompactTrackPoint(fix.lat, fix.lon, dt)
                val tripStart = if (startPoints.size == 2 && state.lastFixTsMs > 0L) state.lastFixTsMs else fix.tsMs
                next = next.copy(
                    activeTripStartMs = tripStart,
                    activeTripFromZoneId = prevZoneId,
                    activeTripFromLabel = prevLabel,
                    activeTripSteps = steps,
                    activeTripPoints = startPoints
                )
            } else if (enteringAnchor && leavingAnchor && prevZoneId != candidateId && displacementM >= MIN_TRIP_DISTANCE_M) {
                // Direct hop between two adjacent anchor zones
                val pts = buildList {
                    if (state.lastFixLat != null && state.lastFixLon != null) {
                        add(CompactTrackPoint(state.lastFixLat, state.lastFixLon, 0))
                    }
                    val dt = if (state.lastFixTsMs > 0L) ((fix.tsMs - state.lastFixTsMs) / 1000L).toInt().coerceAtLeast(0) else 0
                    add(CompactTrackPoint(fix.lat, fix.lon, dt))
                }
                val startTs = if (state.lastFixTsMs > 0L) state.lastFixTsMs else fix.tsMs
                val pseudo = state.copy(
                    activeTripStartMs = startTs,
                    activeTripFromZoneId = prevZoneId,
                    activeTripFromLabel = prevLabel,
                    activeTripSteps = steps,
                    activeTripPoints = pts
                )
                emittedTrip = buildCompletedTrip(pseudo, candidateId, candidateLabel, fix.tsMs, 0)
            } else if (state.activeTripStartMs > 0L) {
                // Transitioned between village <-> outside while already in a trip: keep recording
                next = appendPointToTrip(next, fix, steps)
            }

            next = next.copy(
                currentZoneId = candidateId,
                currentZoneLabel = candidateLabel,
                currentZoneCategory = candidateCategory.id,
                currentZoneEnteredAtMs = fix.tsMs,
                currentZoneSteps = 0,
                lastTransitionTsMs = fix.tsMs,
                lastTrigger = TRIGGER_GPS,
                pendingZoneId = null,
                pendingZoneHits = 0
            )
        } else {
            // Staying in the same zone
            next = next.copy(
                pendingZoneId = null,
                pendingZoneHits = 0,
                currentZoneSteps = state.currentZoneSteps + steps
            )
            val currentCat = GeoCategory.fromId(next.currentZoneCategory)
            if (next.activeTripStartMs > 0L) {
                next = appendPointToTrip(next, fix, steps)
            } else if (!isAnchorCategory(currentCat) && isMoving) {
                // Walking outside / inside village without an anchor start
                val startPoints = buildList {
                    if (state.lastFixLat != null && state.lastFixLon != null) {
                        add(CompactTrackPoint(state.lastFixLat, state.lastFixLon, 0))
                    }
                    val dt = if (state.lastFixTsMs > 0L) ((fix.tsMs - state.lastFixTsMs) / 1000L).toInt().coerceAtLeast(0) else 0
                    add(CompactTrackPoint(fix.lat, fix.lon, dt))
                }
                next = next.copy(
                    activeTripStartMs = if (state.lastFixTsMs > 0L) state.lastFixTsMs else fix.tsMs,
                    activeTripFromZoneId = next.currentZoneId ?: ZONE_ID_OUTSIDE,
                    activeTripFromLabel = next.currentZoneLabel ?: ZONE_LABEL_OUTSIDE_RU,
                    activeTripSteps = steps,
                    activeTripPoints = startPoints
                )
            }
        }

        val recommendedInterval = when {
            next.activeTripStartMs > 0L || isMoving -> ACTIVE_MOVEMENT_INTERVAL_MS
            else -> STATIONARY_INTERVAL_MS
        }

        return GeoEngineUpdate(
            nextState = next,
            emittedTransition = emittedTransition,
            emittedTrip = emittedTrip,
            nextRecommendedIntervalMs = recommendedInterval
        )
    }

    private fun appendPointToTrip(
        state: GeoEngineSnapshot,
        fix: GeoFix,
        steps: Int
    ): GeoEngineSnapshot {
        val dtSec = ((fix.tsMs - state.activeTripStartMs) / 1000L).toInt().coerceAtLeast(0)
        val last = state.activeTripPoints.lastOrNull()
        val movedEnough = last == null || GeoMath.haversineMeters(last.lat, last.lon, fix.lat, fix.lon) >= 8.0
        val updatedPoints = if (movedEnough) {
            val raw = state.activeTripPoints + CompactTrackPoint(fix.lat, fix.lon, dtSec)
            if (raw.size > MAX_ACTIVE_TRIP_POINTS) {
                GeoMath.douglasPeucker(raw, DOUGLAS_PEUCKER_TOLERANCE_M)
            } else {
                raw
            }
        } else {
            state.activeTripPoints
        }
        return state.copy(
            activeTripSteps = state.activeTripSteps + steps,
            activeTripPoints = updatedPoints
        )
    }

    private fun buildCompletedTrip(
        state: GeoEngineSnapshot,
        toZoneId: String,
        toLabel: String,
        endMs: Long,
        extraSteps: Int
    ): StoredGeoTrip? {
        val startMs = state.activeTripStartMs
        if (startMs <= 0L || endMs <= startMs) return null
        val simplified = GeoMath.douglasPeucker(state.activeTripPoints, DOUGLAS_PEUCKER_TOLERANCE_M)
        val distM = GeoMath.computeTrackDistanceMeters(simplified).roundToInt()
        val durMs = (endMs - startMs).coerceAtLeast(1L)
        if (distM < MIN_TRIP_DISTANCE_M || durMs < MIN_TRIP_DURATION_MS) {
            return null
        }
        val speedKmh = ((distM.toDouble() / 1000.0) / (durMs.toDouble() / 3_600_000.0))
            .coerceIn(0.0, 220.0)
        val roundedSpeed = (speedKmh * 10.0).roundToInt() / 10.0
        val mode = classifyTravelMode(roundedSpeed)
        val fromId = state.activeTripFromZoneId ?: ZONE_ID_OUTSIDE
        val fromLbl = state.activeTripFromLabel ?: fromId
        val tripId = "trip_${startMs}_${endMs}"
        return StoredGeoTrip(
            tripId = tripId,
            fromZone = fromId,
            fromLabel = fromLbl,
            toZone = toZoneId,
            toLabel = toLabel,
            startMs = startMs,
            endMs = endMs,
            durMs = durMs,
            distM = distM,
            steps = state.activeTripSteps + extraSteps,
            avgSpeedKmh = roundedSpeed,
            travelMode = mode,
            routeClusterId = FrequentRouteClusterer.canonicalPairKey(fromId, toZoneId) + "_1",
            points = simplified
        )
    }

    fun classifyTravelMode(avgSpeedKmh: Double): String = when {
        avgSpeedKmh <= 8.5 -> "walk"
        avgSpeedKmh <= 22.0 -> "bike"
        else -> "vehicle"
    }

    fun travelModeLabelRu(mode: String): String = when (mode.lowercase(Locale.ROOT)) {
        "walk" -> "пешком"
        "bike" -> "велосипед"
        "vehicle" -> "транспорт"
        else -> mode
    }

    private fun isAnchorCategory(cat: GeoCategory): Boolean =
        cat != GeoCategory.VILLAGE && cat != GeoCategory.OUTSIDE
}
