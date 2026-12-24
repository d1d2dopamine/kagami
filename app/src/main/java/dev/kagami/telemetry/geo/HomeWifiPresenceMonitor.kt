package dev.kagami.telemetry.geo

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import dev.kagami.telemetry.collector.DeviceSnapshotCollector
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.prefs.KagamiPrefsStore
import dev.kagami.telemetry.data.repo.TelemetryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Event-driven, ~0% battery home Wi-Fi monitor built on [ConnectivityManager.NetworkCallback].
 *
 * - Observes physical `TRANSPORT_WIFI` networks directly (immune to active VPN tunnels).
 * - On disconnect from home Wi-Fi: waits [DISCONNECT_DEBOUNCE_MS] (50s) to filter brief router
 *   blips; if still disconnected, emits a leave-home transition (`k=70`, `wifi_disconnect`) and
 *   fires ONE bounded single-shot location check without holding GPS or wakelocks.
 * - On reconnect to home Wi-Fi: immediately cancels pending debounce and emits a return-home
 *   transition (`k=70`, `wifi_reconnect`), capturing even 3-10 minute outings cleanly.
 * - Also infers the dominant night-time Wi-Fi hash automatically if the user hasn't explicitly
 *   saved one yet (manual setting always takes precedence).
 */
class HomeWifiPresenceMonitor(
    context: Context,
    private val prefsStore: KagamiPrefsStore,
    private val repository: TelemetryRepository,
    private val geoCollector: GeoLocationCollector
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val registered = AtomicBoolean(false)
    private val callbackLock = Any()

    @Volatile
    private var lastKnownOnHomeWifi: Boolean = false
    private var pendingDisconnectJob: Job? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            scheduleEvaluation("wifi_available")
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            scheduleEvaluation("wifi_caps")
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            scheduleEvaluation("wifi_link")
        }

        override fun onLost(network: Network) {
            scheduleEvaluation("wifi_lost")
        }
    }

    fun start() {
        if (!registered.compareAndSet(false, true)) return
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            registered.set(false)
            return
        }

        // Seed initial state & auto-detect home Wi-Fi if not configured yet.
        scope.launch {
            runCatching { autoDetectHomeWifiIfUnset() }
            runCatching { evaluateCurrentWifiState(allowLeaveTransition = false) }
        }

        runCatching {
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            cm.registerNetworkCallback(request, networkCallback)
        }.onFailure {
            registered.set(false)
        }
    }

    private fun scheduleEvaluation(reason: String) {
        scope.launch {
            runCatching { evaluateCurrentWifiState(allowLeaveTransition = true, reason = reason) }
        }
    }

    private suspend fun evaluateCurrentWifiState(
        allowLeaveTransition: Boolean,
        @Suppress("UNUSED_PARAMETER") reason: String = ""
    ) {
        val settings = prefsStore.settings.value
        val homeHashes = settings.allHomeNetworkHashes
        if (homeHashes.isEmpty()) return

        val (onWifi, currentHash) = runCatching {
            DeviceSnapshotCollector(appContext, repository).readCurrentWifiState()
        }.getOrDefault(false to null)

        val nowOnHomeWifi = onWifi && !currentHash.isNullOrBlank() && currentHash in homeHashes

        if (nowOnHomeWifi) {
            synchronized(callbackLock) {
                pendingDisconnectJob?.cancel()
                pendingDisconnectJob = null
            }
            val wasAway = !lastKnownOnHomeWifi
            lastKnownOnHomeWifi = true
            if (wasAway || !geoCollector.liveStatus.value.onHomeWifi) {
                geoCollector.onHomeWifiReconnectedEvent()
            }
            return
        }

        // Not on home Wi-Fi right now
        val wasAtHome = lastKnownOnHomeWifi || geoCollector.liveStatus.value.onHomeWifi
        if (!allowLeaveTransition || !wasAtHome) {
            lastKnownOnHomeWifi = false
            return
        }

        synchronized(callbackLock) {
            if (pendingDisconnectJob?.isActive == true) return
            pendingDisconnectJob = scope.launch {
                delay(DISCONNECT_DEBOUNCE_MS)
                val latestHashes = prefsStore.settings.value.allHomeNetworkHashes
                if (latestHashes.isEmpty()) return@launch
                val (stillWifi, stillHash) = runCatching {
                    DeviceSnapshotCollector(appContext, repository).readCurrentWifiState()
                }.getOrDefault(false to null)
                val backOnHome = stillWifi && !stillHash.isNullOrBlank() && stillHash in latestHashes
                if (backOnHome) {
                    lastKnownOnHomeWifi = true
                    return@launch
                }
                lastKnownOnHomeWifi = false
                runCatching { geoCollector.onHomeWifiDisconnectedEvent() }
            }
        }
    }

    /**
     * Infers the user's home Wi-Fi hash automatically from the last 14 days of night-time
     * device snapshots (00:00-07:00) if and only if no manual home Wi-Fi has been set yet.
     */
    private suspend fun autoDetectHomeWifiIfUnset() {
        if (prefsStore.settings.value.allHomeNetworkHashes.isNotEmpty()) return
        val nowMs = System.currentTimeMillis()
        val fromMs = nowMs - 14L * 24L * 3_600_000L
        val rows = repository.getTimelineEventsInRange(fromMs, nowMs)
        val nightHashes = ArrayList<Pair<Long, String>>()
        val zoneId = ZoneId.systemDefault()
        for (row in rows) {
            if (row.kind != EventKind.DEVICE_SNAPSHOT) continue
            val hour = Instant.ofEpochMilli(row.tsMs).atZone(zoneId).hour
            if (hour !in 0..7) continue
            val meta = DeviceSnapshotCollector.parseMeta(row.metaJson) ?: continue
            if (meta.networkType == "wifi" && !meta.bssidHash.isNullOrBlank()) {
                nightHashes += row.tsMs to meta.bssidHash
            }
        }
        val inferred = inferDominantHomeWifiHash(nightHashes, zoneId)
        if (!inferred.isNullOrBlank()) {
            prefsStore.addHomeNetworkAlias(inferred)
        }
    }

    companion object {
        const val DISCONNECT_DEBOUNCE_MS: Long = 50_000L

        /**
         * Pure helper: returns the dominant night Wi-Fi hash only when it appears across
         * at least 2 distinct nights and accounts for >= 60% of night Wi-Fi samples.
         */
        fun inferDominantHomeWifiHash(
            nightWifiSamples: List<Pair<Long, String>>,
            zoneId: ZoneId = ZoneId.systemDefault()
        ): String? {
            if (nightWifiSamples.size < 3) return null
            val counts = HashMap<String, Int>()
            val distinctNights = HashMap<String, HashSet<String>>()
            for ((ts, hash) in nightWifiSamples) {
                val clean = hash.trim()
                if (clean.isEmpty()) continue
                counts[clean] = (counts[clean] ?: 0) + 1
                val dayKey = Instant.ofEpochMilli(ts).atZone(zoneId).toLocalDate().toString()
                distinctNights.getOrPut(clean) { HashSet() }.add(dayKey)
            }
            val total = counts.values.sum()
            if (total == 0) return null
            val best = counts.maxByOrNull { it.value } ?: return null
            val nights = distinctNights[best.key]?.size ?: 0
            val share = best.value.toDouble() / total.toDouble()
            return if (nights >= 2 && share >= 0.60) best.key else null
        }
    }
}
