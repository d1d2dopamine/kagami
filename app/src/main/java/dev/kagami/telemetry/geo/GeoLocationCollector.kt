package dev.kagami.telemetry.geo

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import dev.kagami.telemetry.collector.DeviceSnapshotCollector
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.data.prefs.KagamiPrefsStore
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.diagnostics.PermissionInspector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.util.concurrent.Executors
import kotlin.coroutines.resume

data class GeoTickResult(
    val status: String,
    val liveStatus: GeoLiveStatus,
    val nextIntervalMs: Long
)

/**
 * Battery-conscious, 100% offline LocationManager collector (zero Google Play Services):
 * - If feature is disabled -> does nothing.
 * - If connected to the user's remembered home Wi-Fi -> GPS stays 100% OFF (`0%` battery),
 *   current zone is immediately pinned to `home`.
 * - If away -> grabs a single short GPS fix (12s timeout, NETWORK_PROVIDER fallback only if null),
 *   feeds [GeoStateMachine] with hysteresis, persists `k=70`/`k=71` into Room `events`,
 *   and stores simplified Douglas-Peucker polylines in [GeoTripTrackStore].
 */
class GeoLocationCollector(
    context: Context,
    private val repository: TelemetryRepository,
    private val prefsStore: KagamiPrefsStore,
    private val zoneStore: GeoZoneStore,
    private val tripTrackStore: GeoTripTrackStore
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val callbackExecutor = Executors.newSingleThreadExecutor()

    private val _liveStatus = MutableStateFlow(toLiveStatus(loadState()))
    val liveStatus: StateFlow<GeoLiveStatus> = _liveStatus.asStateFlow()

    suspend fun runAdaptiveTick(
        nowMs: Long = System.currentTimeMillis(),
        stepDelta: Int = 0
    ): GeoTickResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val settings = prefsStore.settings.value
            val currentState = loadState()
            if (!settings.geoTrackingEnabled) {
                val status = toLiveStatus(currentState, gpsSleeping = true, nextIntervalMs = 0L)
                _liveStatus.value = status
                return@withContext GeoTickResult("disabled", status, 0L)
            }

            val zones = zoneStore.zones.value
            val homeHashes = settings.allHomeNetworkHashes
            val (onWifi, currentWifiHash) = runCatching {
                DeviceSnapshotCollector(appContext, repository).readCurrentWifiState()
            }.getOrDefault(false to null)

            // Primary battery rule: while on any remembered home Wi-Fi alias, GPS is 100% OFF!
            if (onWifi && !currentWifiHash.isNullOrBlank() && currentWifiHash in homeHashes) {
                val update = GeoStateMachine.onHomeWifiTick(
                    state = currentState,
                    zones = zones,
                    nowMs = nowMs,
                    stepDeltaSinceLastTick = stepDelta
                )
                persistUpdate(update, nowMs, "home_wifi")
                val status = toLiveStatus(update.nextState, gpsSleeping = true, nextIntervalMs = 0L)
                _liveStatus.value = status
                return@withContext GeoTickResult("home_wifi", status, 0L)
            }

            if (!PermissionInspector.hasFineLocationPermission(appContext)) {
                val status = toLiveStatus(currentState, gpsSleeping = true, nextIntervalMs = 0L)
                _liveStatus.value = status
                return@withContext GeoTickResult("no_permission", status, 0L)
            }

            val fix = acquireSingleFix(timeoutMs = GPS_FIX_TIMEOUT_MS)
            if (fix == null) {
                val nextInterval = if (currentState.activeTripStartMs > 0L) {
                    GeoStateMachine.ACTIVE_MOVEMENT_INTERVAL_MS
                } else {
                    GeoStateMachine.STATIONARY_INTERVAL_MS
                }
                val status = toLiveStatus(currentState, gpsSleeping = false, nextIntervalMs = nextInterval)
                _liveStatus.value = status
                return@withContext GeoTickResult("no_fix", status, nextInterval)
            }

            val update = GeoStateMachine.onLocationFix(
                state = currentState,
                fix = fix,
                zones = zones,
                stepDeltaSinceLastTick = stepDelta
            )
            // Self-heal dual-band / post-permission home Wi-Fi hash: if GPS confirms we are
            // physically inside the user's `home` zone while connected to Wi-Fi, learn its hash.
            val insideHomeByGps = update.nextState.currentZoneCategory == GeoCategory.HOME.id ||
                update.nextState.currentZoneId == ZONE_ID_HOME
            if (insideHomeByGps && onWifi && !currentWifiHash.isNullOrBlank() && currentWifiHash !in homeHashes) {
                prefsStore.addHomeNetworkAlias(currentWifiHash)
            }
            persistUpdate(update, nowMs, "ok")
            val status = toLiveStatus(
                update.nextState,
                gpsSleeping = false,
                nextIntervalMs = update.nextRecommendedIntervalMs
            )
            _liveStatus.value = status
            GeoTickResult("ok", status, update.nextRecommendedIntervalMs)
        }
    }

    /**
     * Event-driven leave-home handler triggered by [HomeWifiPresenceMonitor] after the 50s
     * disconnect debounce. Emits an objective leave-home transition and runs ONE bounded
     * single-shot location check (no continuous GPS, no wakelock).
     */
    suspend fun onHomeWifiDisconnectedEvent(
        nowMs: Long = System.currentTimeMillis()
    ): GeoTickResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val settings = prefsStore.settings.value
            val currentState = loadState()
            val zones = zoneStore.zones.value

            // Optional single-shot fast fix (only if geo tracking & fine location are enabled)
            val quickFix = if (settings.geoTrackingEnabled && PermissionInspector.hasFineLocationPermission(appContext)) {
                acquireSingleFix(timeoutMs = QUICK_SINGLE_FIX_TIMEOUT_MS)
            } else {
                null
            }

            // If a high-accuracy GPS fix confirms the user is still squarely inside their compact
            // home geofence (e.g. manually turned off Wi-Fi while sitting at home), don't fake an outing.
            if (quickFix != null && quickFix.accuracyM <= 25f) {
                val matched = GeoMath.resolveZone(quickFix.lat, quickFix.lon, zones)
                if (matched != null && (matched.category == GeoCategory.HOME || matched.id == ZONE_ID_HOME)) {
                    val updatedState = currentState.copy(
                        onHomeWifi = false,
                        lastFixLat = quickFix.lat,
                        lastFixLon = quickFix.lon,
                        lastFixTsMs = quickFix.tsMs,
                        lastFixAccuracyM = quickFix.accuracyM,
                        lastFixProvider = quickFix.provider
                    )
                    saveState(updatedState)
                    val status = toLiveStatus(updatedState, gpsSleeping = true, nextIntervalMs = 0L)
                    _liveStatus.value = status
                    return@withContext GeoTickResult("wifi_off_at_home", status, 0L)
                }
            }

            var update = GeoStateMachine.onHomeWifiDisconnected(
                state = currentState,
                zones = zones,
                nowMs = nowMs
            )
            persistUpdate(update, nowMs, TRIGGER_WIFI_DISCONNECT)

            // If we got a valid fix outside home, feed it immediately so zone & trip start accurately
            if (quickFix != null) {
                val fixUpdate = GeoStateMachine.onLocationFix(
                    state = update.nextState,
                    fix = quickFix,
                    zones = zones
                )
                persistUpdate(fixUpdate, nowMs, "wifi_leave_fix")
                update = fixUpdate
            }

            val status = toLiveStatus(
                update.nextState,
                gpsSleeping = !settings.geoTrackingEnabled,
                nextIntervalMs = if (settings.geoTrackingEnabled) update.nextRecommendedIntervalMs else 0L
            )
            _liveStatus.value = status
            GeoTickResult(TRIGGER_WIFI_DISCONNECT, status, status.nextRecommendedIntervalMs)
        }
    }

    /**
     * Event-driven return-home handler triggered immediately when physical home Wi-Fi reconnects.
     * Closes short 3-10 minute outings cleanly and puts GPS back to sleep.
     */
    suspend fun onHomeWifiReconnectedEvent(
        nowMs: Long = System.currentTimeMillis()
    ): GeoTickResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val currentState = loadState()
            val zones = zoneStore.zones.value
            val update = GeoStateMachine.onHomeWifiTick(
                state = currentState,
                zones = zones,
                nowMs = nowMs,
                trigger = TRIGGER_WIFI_RECONNECT
            )
            persistUpdate(update, nowMs, TRIGGER_WIFI_RECONNECT)
            val status = toLiveStatus(update.nextState, gpsSleeping = true, nextIntervalMs = 0L)
            _liveStatus.value = status
            GeoTickResult(TRIGGER_WIFI_RECONNECT, status, 0L)
        }
    }

    /**
     * Event-driven handler for Android framework `LocationManager.addProximityAlert` on the
     * compact home geofence. Cross-checks home Wi-Fi and uses at most one quick single-shot fix.
     */
    suspend fun onProximityAlertEvent(
        entering: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): GeoTickResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val settings = prefsStore.settings.value
            val currentState = loadState()
            if (!settings.geoTrackingEnabled) {
                val status = toLiveStatus(currentState, gpsSleeping = true, nextIntervalMs = 0L)
                _liveStatus.value = status
                return@withContext GeoTickResult("disabled", status, 0L)
            }

            val zones = zoneStore.zones.value
            val homeHashes = settings.allHomeNetworkHashes
            val (onWifi, currentWifiHash) = runCatching {
                DeviceSnapshotCollector(appContext, repository).readCurrentWifiState()
            }.getOrDefault(false to null)
            val onHomeWifiNow = onWifi && !currentWifiHash.isNullOrBlank() && currentWifiHash in homeHashes

            // If proximity says EXIT while still solidly on home Wi-Fi, ignore GPS drift indoors.
            if (!entering && onHomeWifiNow) {
                val status = toLiveStatus(currentState, gpsSleeping = true, nextIntervalMs = 0L)
                _liveStatus.value = status
                return@withContext GeoTickResult("proximity_ignored_home_wifi", status, 0L)
            }

            var update = GeoStateMachine.onProximityAlert(
                state = currentState,
                zones = zones,
                entering = entering,
                nowMs = nowMs
            )
            val tag = if (entering) TRIGGER_PROXIMITY_ENTER else TRIGGER_PROXIMITY_EXIT
            persistUpdate(update, nowMs, tag)

            if (!entering && PermissionInspector.hasFineLocationPermission(appContext)) {
                val fix = acquireSingleFix(timeoutMs = QUICK_SINGLE_FIX_TIMEOUT_MS)
                if (fix != null) {
                    val fixUpdate = GeoStateMachine.onLocationFix(update.nextState, fix, zones)
                    persistUpdate(fixUpdate, nowMs, "proximity_fix")
                    update = fixUpdate
                }
            }

            val status = toLiveStatus(
                update.nextState,
                gpsSleeping = entering || onHomeWifiNow,
                nextIntervalMs = if (entering || onHomeWifiNow) 0L else update.nextRecommendedIntervalMs
            )
            _liveStatus.value = status
            GeoTickResult(tag, status, status.nextRecommendedIntervalMs)
        }
    }

    /**
     * Interactive one-shot position refresh for the offline map's "Обновить позицию" button.
     * Respects home Wi-Fi and never starts continuous GPS.
     */
    suspend fun refreshSingleFixNow(
        nowMs: Long = System.currentTimeMillis()
    ): GeoLiveStatus = withContext(Dispatchers.IO) {
        mutex.withLock {
            val settings = prefsStore.settings.value
            val currentState = loadState()
            val zones = zoneStore.zones.value
            val homeHashes = settings.allHomeNetworkHashes
            val (onWifi, currentWifiHash) = runCatching {
                DeviceSnapshotCollector(appContext, repository).readCurrentWifiState()
            }.getOrDefault(false to null)
            val onHomeWifiNow = onWifi && !currentWifiHash.isNullOrBlank() && currentWifiHash in homeHashes

            if (PermissionInspector.hasFineLocationPermission(appContext)) {
                val fix = acquireSingleFix(timeoutMs = QUICK_SINGLE_FIX_TIMEOUT_MS)
                if (fix != null) {
                    val updatedState = if (settings.geoTrackingEnabled && !onHomeWifiNow) {
                        val upd = GeoStateMachine.onLocationFix(currentState, fix, zones)
                        persistUpdate(upd, nowMs, "map_refresh")
                        upd.nextState
                    } else {
                        val next = currentState.copy(
                            onHomeWifi = onHomeWifiNow,
                            lastFixLat = fix.lat,
                            lastFixLon = fix.lon,
                            lastFixTsMs = fix.tsMs,
                            lastFixAccuracyM = fix.accuracyM,
                            lastFixProvider = fix.provider
                        )
                        saveState(next)
                        next
                    }
                    val status = toLiveStatus(updatedState, gpsSleeping = onHomeWifiNow, nextIntervalMs = 0L)
                    _liveStatus.value = status
                    return@withContext status
                }
            }

            val fallback = if (onHomeWifiNow) {
                val upd = GeoStateMachine.onHomeWifiTick(currentState, zones, nowMs)
                saveState(upd.nextState)
                toLiveStatus(upd.nextState, gpsSleeping = true, nextIntervalMs = 0L)
            } else {
                toLiveStatus(currentState, gpsSleeping = false, nextIntervalMs = 0L)
            }
            _liveStatus.value = fallback
            fallback
        }
    }

    /**
     * Grabs a single fresh coordinate fix for the in-app "Запомнить текущее место" flow.
     */
    suspend fun captureCurrentFixForZone(timeoutMs: Long = GPS_FIX_TIMEOUT_MS): GeoFix? =
        withContext(Dispatchers.IO) {
            if (!PermissionInspector.hasFineLocationPermission(appContext)) return@withContext null
            acquireSingleFix(timeoutMs)
        }

    private suspend fun persistUpdate(update: GeoEngineUpdate, nowMs: Long, statusTag: String) {
        saveState(update.nextState)

        update.emittedTransition?.let { (ts, meta) ->
            repository.insertSingleEvent(
                kind = EventKind.ZONE_TRANSITION,
                tsMs = ts,
                valInt = meta.durMs,
                metaJson = GeoDayAnalytics.encodeTransitionMeta(meta),
                packageName = null
            )
        }

        update.emittedTrip?.let { rawTrip ->
            val stored = tripTrackStore.appendTrip(rawTrip)
            val summaryMeta = TripSummaryMeta(
                tripId = stored.tripId,
                fromZone = stored.fromZone,
                fromLabel = stored.fromLabel,
                toZone = stored.toZone,
                toLabel = stored.toLabel,
                startMs = stored.startMs,
                endMs = stored.endMs,
                durMs = stored.durMs,
                distM = stored.distM,
                steps = stored.steps,
                avgSpeedKmh = stored.avgSpeedKmh,
                travelMode = stored.travelMode,
                routeClusterId = stored.routeClusterId,
                pointCount = stored.points.size
            )
            repository.insertSingleEvent(
                kind = EventKind.TRIP_SUMMARY,
                tsMs = stored.endMs,
                valInt = stored.distM.toLong(),
                metaJson = GeoDayAnalytics.encodeTripMeta(summaryMeta),
                packageName = null
            )
        }

        repository.updateSyncState(
            SyncStateEntity(
                source = SyncSource.GEO_TRACKING,
                lastTsMs = nowMs,
                lastVal = update.nextState.lastFixAccuracyM?.toLong() ?: 0L,
                lastRunTsMs = nowMs,
                lastRunStatus = statusTag
            )
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun acquireSingleFix(timeoutMs: Long): GeoFix? {
        val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val gpsEnabled = runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        val netEnabled = runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)

        if (gpsEnabled) {
            val gpsLoc = requestProviderCurrentLocation(lm, LocationManager.GPS_PROVIDER, timeoutMs)
            if (gpsLoc != null) return gpsLoc.toGeoFix("gps")
        }
        if (netEnabled) {
            val netLoc = requestProviderCurrentLocation(lm, LocationManager.NETWORK_PROVIDER, 5_000L)
            if (netLoc != null) return netLoc.toGeoFix("network")
        }
        // Final fallback: fresh lastKnownLocation (< 2 minutes old)
        val nowMs = System.currentTimeMillis()
        val lastGps = if (gpsEnabled) runCatching { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull() else null
        val lastNet = if (netEnabled) runCatching { lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull() else null
        val freshest = listOfNotNull(lastGps, lastNet)
            .filter { nowMs - it.time <= 120_000L }
            .minByOrNull { it.accuracy }
        return freshest?.toGeoFix(freshest.provider ?: "cached")
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestProviderCurrentLocation(
        lm: LocationManager,
        provider: String,
        timeoutMs: Long
    ): Location? = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            val signal = CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            try {
                lm.getCurrentLocation(provider, signal, callbackExecutor) { loc ->
                    if (cont.isActive) cont.resume(loc)
                }
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    private fun Location.toGeoFix(providerTag: String): GeoFix = GeoFix(
        lat = latitude,
        lon = longitude,
        tsMs = time.takeIf { it > 0L } ?: System.currentTimeMillis(),
        accuracyM = accuracy.takeIf { it > 0f } ?: 25f,
        provider = providerTag
    )

    private fun loadState(): GeoEngineSnapshot {
        val raw = prefs.getString(KEY_SNAPSHOT, null) ?: return GeoEngineSnapshot()
        return runCatching {
            json.decodeFromString(GeoEngineSnapshot.serializer(), raw)
        }.getOrDefault(GeoEngineSnapshot())
    }

    private fun saveState(snapshot: GeoEngineSnapshot) {
        runCatching {
            val encoded = json.encodeToString(GeoEngineSnapshot.serializer(), snapshot)
            prefs.edit().putString(KEY_SNAPSHOT, encoded).apply()
        }
    }

    private fun toLiveStatus(
        s: GeoEngineSnapshot,
        gpsSleeping: Boolean = s.onHomeWifi,
        nextIntervalMs: Long = 0L
    ): GeoLiveStatus = GeoLiveStatus(
        currentZoneId = s.currentZoneId,
        currentZoneLabel = s.currentZoneLabel,
        currentCategory = GeoCategory.fromId(s.currentZoneCategory),
        onHomeWifi = s.onHomeWifi,
        gpsSleeping = gpsSleeping,
        inActiveTrip = s.activeTripStartMs > 0L,
        lastFixLat = s.lastFixLat,
        lastFixLon = s.lastFixLon,
        lastFixTsMs = s.lastFixTsMs,
        lastFixAccuracyM = s.lastFixAccuracyM,
        lastFixProvider = s.lastFixProvider,
        lastTransitionTsMs = s.lastTransitionTsMs,
        lastTrigger = s.lastTrigger,
        nextRecommendedIntervalMs = nextIntervalMs
    )

    companion object {
        private const val PREFS_NAME = "kagami_geo_engine_state"
        private const val KEY_SNAPSHOT = "snapshot_json"
        private const val GPS_FIX_TIMEOUT_MS = 12_000L
        private const val QUICK_SINGLE_FIX_TIMEOUT_MS = 8_000L
    }
}
