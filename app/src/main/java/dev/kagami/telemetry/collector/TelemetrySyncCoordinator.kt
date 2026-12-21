package dev.kagami.telemetry.collector

import android.content.Context
import dev.kagami.telemetry.data.db.KagamiDatabase
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.diagnostics.PermissionInspector
import dev.kagami.telemetry.geo.GeoLocationCollector
import dev.kagami.telemetry.widget.KagamiTodayWidgetUpdater
import kotlinx.coroutines.Dispatchers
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

    suspend fun runFullSync(): SyncRunReport = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val started = System.currentTimeMillis()
            val usage = usageCollector.collect(started)
            val steps = stepReader.collect(started)
            val snapResult = snapshotCollector.collectWithStatus(started)
            runCatching {
                geoCollector?.runAdaptiveTick(
                    nowMs = started,
                    stepDelta = steps.delta.coerceAtLeast(0L).toInt()
                )
            }
            if (networkTrafficCollector != null) {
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
                } else {
                    runCatching {
                        networkTrafficCollector.collectRecentDays(nowMs = started)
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

            summaryAggregator.refreshChangedDays(nowMs = started)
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
}
