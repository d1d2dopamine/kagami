package dev.kagami.telemetry

import android.app.Application
import androidx.room.withTransaction
import dev.kagami.telemetry.collector.CompletedMediaSession
import dev.kagami.telemetry.collector.MediaSessionAccumulator
import dev.kagami.telemetry.collector.MediaSessionLiveRegistry
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.ui.components.TelemetryFormatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import dev.kagami.telemetry.bridge.VespianBridgeClient
import dev.kagami.telemetry.collector.TelemetrySyncCoordinator
import dev.kagami.telemetry.data.archive.ColdArchiver
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.KagamiDatabase
import dev.kagami.telemetry.data.export.BackupTransferManager
import dev.kagami.telemetry.data.prefs.KagamiPrefsStore
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.geo.GeoLocationCollector
import dev.kagami.telemetry.geo.GeoTripTrackStore
import dev.kagami.telemetry.geo.GeoZoneStore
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
    val mediaArtCache by lazy { dev.kagami.telemetry.data.music.MediaArtCache(this) }
    val favoriteTracksStore by lazy { dev.kagami.telemetry.data.music.FavoriteTracksStore(this) }
    val listeningStore by lazy {
        dev.kagami.telemetry.data.music.ListeningStore(database, coldArchiver, favoriteTracksStore)
    }
    val vespianBridge: VespianBridgeClient by lazy { VespianBridgeClient(this, database) }
    val lanSyncStore: LanSyncStore by lazy { LanSyncStore(this) }
    val pcActivityStore: dev.kagami.telemetry.sync.PcActivityStore by lazy {
        dev.kagami.telemetry.sync.PcActivityStore(this)
    }
    val lanSyncClient: LanSyncClient by lazy {
        LanSyncClient(
            this,
            database,
            lanSyncStore,
            vespianBridge,
            prefsStore = prefsStore,
            pcActivityStore = pcActivityStore
        )
    }
    val geoZoneStore: GeoZoneStore by lazy { GeoZoneStore(this) }
    val geoTripTrackStore: GeoTripTrackStore by lazy { GeoTripTrackStore(this) }
    val geoCollector: GeoLocationCollector by lazy {
        GeoLocationCollector(this, repository, prefsStore, geoZoneStore, geoTripTrackStore)
    }
    val backupManager: BackupTransferManager by lazy {
        BackupTransferManager(
            this,
            database,
            repository,
            coldArchiver,
            vespianBridge,
            prefsStore,
            geoTripTrackStore
        )
    }
    val syncCoordinator: TelemetrySyncCoordinator by lazy {
        TelemetrySyncCoordinator(this, database, repository, geoCollector)
    }

    private val mediaWriteMutex = Mutex()

    // A listener can be destroyed immediately after flushing a track. The application owns
    // pending writes so cancelling listener callbacks cannot cancel a completed session.
    internal fun saveListening(session: CompletedMediaSession) {
        appScope.launch {
            mediaWriteMutex.withLock {
                try {
                    database.withTransaction {
                        repository.insertSingleEvent(
                            EventKind.MEDIA_SESSION, session.endTsMs, session.playedMs,
                            MediaSessionAccumulator.encodeMeta(session.meta), session.packageName
                        )
                        val previous = repository.getSyncState(SyncSource.MEDIA_SESSION)
                        if (session.endTsMs >= (previous?.lastTsMs ?: 0L)) {
                            repository.updateSyncState(SyncStateEntity(
                                SyncSource.MEDIA_SESSION, session.endTsMs, session.playedMs,
                                System.currentTimeMillis(), "ok"
                            ))
                        }
                    }
                    prefsStore.markMediaTrackingVerified(session.endTsMs - session.playedMs)
                    if (session.meta.liked) {
                        val transitionTs = if (favoriteTracksStore.wasObservedUnliked(session.meta.artist, session.meta.title)) {
                            session.endTsMs
                        } else {
                            null
                        }
                        favoriteTracksStore.markFavorite(session.meta.artist, session.meta.title, addedAtMs = transitionTs)
                    } else if (!favoriteTracksStore.isFavorite(session.meta.artist, session.meta.title)) {
                        favoriteTracksStore.recordObservedUnliked(session.meta.artist, session.meta.title)
                    }
                    val label = listOfNotNull(session.meta.artist, session.meta.title)
                        .joinToString(" — ").ifBlank { session.packageName.substringAfterLast('.') }
                    MediaSessionLiveRegistry.recordLastSaved(
                        label + " · " + TelemetryFormatters.formatDuration(session.playedMs)
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    MediaSessionLiveRegistry.recordSaveFailure()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        runCatching { KagamiWorkScheduler.ensureScheduled(this) }
        runCatching {
            if (prefsStore.settings.value.geoTrackingEnabled) {
                KagamiWorkScheduler.ensureGeoScheduled(this)
            }
        }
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
