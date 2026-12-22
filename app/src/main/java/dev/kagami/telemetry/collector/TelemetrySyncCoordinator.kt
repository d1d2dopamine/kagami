package dev.kagami.telemetry.collector

import android.content.Context
import dev.kagami.telemetry.data.db.KagamiDatabase
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.diagnostics.PermissionInspector
import dev.kagami.telemetry.geo.GeoLocationCollector
import dev.kagami.telemetry.widget.KagamiTodayWidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class SyncRunReport(
    val usageResult: UsageCollectionResult,
    val stepResult: StepCollectionResult,
    val snapshot: DeviceSnapshotMeta,
    val snapshotPersisted: Boolean,
    val durationMs: Long
) {
    val totalInsertedEvents: Int
        get() = usageResult.insertedCount +
            (if (stepResult.delta > 0L) 1 else 0) +
            (if (snapshotPersisted) 1 else 0)
}

class TelemetrySyncCoordinator(
    context: Context,
    private val database: KagamiDatabase,
    private val repository: TelemetryRepository,
    private val geoCollector: GeoLocationCollector? = null,
    private val networkTrafficCollector: NetworkTrafficCollector? = null
) {
    private val appContext = context.applicationContext
    private val usageCollector = UsageEventsCollector(context, repository)
    private val stepReader = StepCounterReader(context, repository)
    private val snapshotCollector = DeviceSnapshotCollector(context, repository)
    private val summaryAggregator = SummaryAggregator(database)
    private val syncMutex = Mutex()
    private val backgroundGeoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Ultra-fast foreground catch-up (~50-150 ms, zero sensor/GPS/NetworkStats blocking):
     * 1. Checkpoints any active Repeat-1 music / video session directly to Room (and nudges
     *    NotificationListenerService rebind if ColorOS dropped it).
     * 2. Collects fresh UsageStats delta.
     * 3. Refreshes changed day summaries so Today, Media, and Profile react immediately.
     */
    suspend fun runFastForegroundCatchup(): Boolean = withContext(Dispatchers.IO) {
        // Always checkpoint active media first even if syncMutex is busy with slow sensors.
        runCatching {
            KagamiNotificationListenerService.refreshAndCheckpointNow(appContext, blocking = true)
        }
        if (!syncMutex.tryLock()) return@withContext false
        try {
            val started = System.currentTimeMillis()
            val usage = usageCollector.collect(started)
            summaryAggregator.refreshChangedDays(nowMs = started)
            usage.status == "ok"
        } finally {
            syncMutex.unlock()
        }
    }

    suspend fun runFullSync(): SyncRunReport = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val started = System.currentTimeMillis()

            // Phase 1 (instant, <150ms): checkpoint active media + collect UsageStats + update summaries
            // immediately so the UI NEVER waits on slow hardware sensors, NetworkStats, or GPS!
            runCatching {
                KagamiNotificationListenerService.refreshAndCheckpointNow(appContext, blocking = true)
            }
            val usage = usageCollector.collect(started)
            summaryAggregator.refreshChangedDays(nowMs = started)

            // Phase 2 (parallel): steps + device snapshot (lux/battery/wifi) + per-app network traffic
            val (steps, snapResult) = coroutineScope {
                val stepsDeferred = async { stepReader.collect(started) }
                val snapDeferred = async { snapshotCollector.collectWithStatus(started) }
                val trafficDeferred = async { collectNetworkTraffic(started) }
                val s = stepsDeferred.await()
                val snap = snapDeferred.await()
                trafficDeferred.await()
                s to snap
            }

            // Geo fix can take up to 12-17s outdoors/indoors when away from home Wi-Fi:
            // never block interactive telemetry refresh on GPS! Run asynchronously.
            if (geoCollector != null) {
                val stepDeltaInt = steps.delta.coerceAtLeast(0L).toInt()
                backgroundGeoScope.launch {
                    runCatching {
                        geoCollector.runAdaptiveTick(
                            nowMs = System.currentTimeMillis(),
                            stepDelta = stepDeltaInt
                        )
                    }
                }
            }

            // Refresh changed days again only for newly added steps/snapshot rows (no-op if unchanged)
            summaryAggregator.refreshChangedDays(nowMs = System.currentTimeMillis())
            runCatching { KagamiTodayWidgetUpdater.refreshAll(appContext) }

            val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            SyncRunReport(
                usageResult = usage,
                stepResult = steps,
                snapshot = snapResult.snapshot,
                snapshotPersisted = snapResult.persisted,
                durationMs = elapsed
            )
        }
    }

    private suspend fun collectNetworkTraffic(started: Long) {
        val collector = networkTrafficCollector ?: return
        val prevNet = repository.getSyncState(SyncSource.NETWORK_TRAFFIC)
        if (!PermissionInspector.hasUsageStatsPermission(appContext)) {
            repository.updateSyncState(
                SyncStateEntity(
                    source = SyncSource.NETWORK_TRAFFIC,
                    lastTsMs = prevNet?.lastTsMs ?: 0L,
                    lastVal = prevNet?.lastVal ?: 0L,
                    lastRunTsMs = started,
                    lastRunStatus = "no_permission",
                    lastError = "Доступ к статистике не выдан"
                )
            )
            return
        }
        runCatching {
            collector.collectRecentDays(nowMs = started)
        }.onSuccess { updatedDays ->
            repository.updateSyncState(
                SyncStateEntity(
                    source = SyncSource.NETWORK_TRAFFIC,
                    lastTsMs = started,
                    lastVal = updatedDays.toLong(),
                    lastRunTsMs = started,
                    lastRunStatus = "ok",
                    lastError = null
                )
            )
        }.onFailure { ex ->
            repository.updateSyncState(
                SyncStateEntity(
                    source = SyncSource.NETWORK_TRAFFIC,
                    lastTsMs = prevNet?.lastTsMs ?: 0L,
                    lastVal = prevNet?.lastVal ?: 0L,
                    lastRunTsMs = started,
                    lastRunStatus = "error",
                    lastError = ex.message ?: ex::class.java.simpleName
                )
            )
        }
    }
}
