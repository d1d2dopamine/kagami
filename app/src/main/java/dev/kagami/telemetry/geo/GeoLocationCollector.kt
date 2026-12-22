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
        lastFixTsMs = s.lastFixTsMs,
        lastAccuracyM = s.lastFixAccuracyM,
        nextRecommendedIntervalMs = nextIntervalMs
    )

    companion object {
        private const val PREFS_NAME = "kagami_geo_engine_state"
        private const val KEY_SNAPSHOT = "snapshot_json"
        private const val GPS_FIX_TIMEOUT_MS = 12_000L
    }
}
