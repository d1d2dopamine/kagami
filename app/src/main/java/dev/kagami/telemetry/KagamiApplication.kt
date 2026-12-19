package dev.kagami.telemetry

import android.app.Application
import dev.kagami.telemetry.bridge.VespianBridgeClient
import dev.kagami.telemetry.collector.TelemetrySyncCoordinator
import dev.kagami.telemetry.data.archive.ColdArchiver
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.KagamiDatabase
import dev.kagami.telemetry.data.export.BackupTransferManager
import dev.kagami.telemetry.data.prefs.KagamiPrefsStore
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.sync.LanSyncClient
import dev.kagami.telemetry.sync.LanSyncStore
import dev.kagami.telemetry.worker.KagamiWorkScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class KagamiApplication : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val prefsStore: KagamiPrefsStore by lazy { KagamiPrefsStore(this) }
    val database: KagamiDatabase by lazy { KagamiDatabase.getInstance(this) }
    val repository: TelemetryRepository by lazy { TelemetryRepository(this, database) }
    val coldArchiver: ColdArchiver by lazy { ColdArchiver(this, database) }
    val vespianBridge: VespianBridgeClient by lazy { VespianBridgeClient(this, database) }
    val lanSyncStore: LanSyncStore by lazy { LanSyncStore(this) }
    val lanSyncClient: LanSyncClient by lazy {
        LanSyncClient(this, database, lanSyncStore, vespianBridge, prefsStore = prefsStore)
    }
    val backupManager: BackupTransferManager by lazy {
        BackupTransferManager(this, database, repository, coldArchiver, vespianBridge, prefsStore)
    }
    val syncCoordinator: TelemetrySyncCoordinator by lazy {
        TelemetrySyncCoordinator(this, database, repository)
    }

    override fun onCreate() {
        super.onCreate()
        runCatching { KagamiWorkScheduler.ensureScheduled(this) }
        appScope.launch {
            runCatching {
                val settings = prefsStore.settings.value
                if (settings.mediaTrackingEnabled && settings.mediaTrackingVerifiedSinceMs <= 0L) {
                    val earliest = repository.getEarliestEventTimestampByKind(EventKind.MEDIA_SESSION)
                    if (earliest != null && earliest > 0L) {
                        prefsStore.markMediaTrackingVerified(earliest)
                    }
                }
            }
        }
    }
}
