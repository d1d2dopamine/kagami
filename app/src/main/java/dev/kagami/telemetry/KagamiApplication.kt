package dev.kagami.telemetry

import android.app.Activity
import android.app.Application
import dev.kagami.telemetry.diagnostics.MEDIA_WRITE
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import androidx.room.withTransaction
import dev.kagami.telemetry.collector.ChargingTransitionMeta
import dev.kagami.telemetry.collector.CompletedMediaSession
import dev.kagami.telemetry.collector.DeviceSnapshotCollector
import dev.kagami.telemetry.collector.MediaSessionAccumulator
import dev.kagami.telemetry.collector.MediaSessionEngine
import dev.kagami.telemetry.collector.MediaSessionLiveRegistry
import dev.kagami.telemetry.collector.NetworkTrafficCollector
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.data.net.NetworkTrafficStore
import dev.kagami.telemetry.diagnostics.PermissionInspector
import dev.kagami.telemetry.ui.components.TelemetryFormatters
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import dev.kagami.telemetry.bridge.VespianBridgeClient
import dev.kagami.telemetry.collector.SummaryAggregator
import dev.kagami.telemetry.collector.TelemetrySyncCoordinator
import dev.kagami.telemetry.data.archive.ColdArchiver
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.KagamiDatabase
import dev.kagami.telemetry.data.export.BackupTransferManager
import dev.kagami.telemetry.data.prefs.KagamiPrefsStore
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.geo.GeoLocationCollector
import dev.kagami.telemetry.geo.GeoProximityRegistrar
import dev.kagami.telemetry.geo.GeoTripTrackStore
import dev.kagami.telemetry.geo.GeoZoneStore
import dev.kagami.telemetry.geo.HomeWifiPresenceMonitor
import kotlinx.coroutines.flow.combine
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
            pcActivityStore = pcActivityStore,
            geoZoneStore = geoZoneStore,
            networkTrafficStore = networkTrafficStore,
            favoriteTracksStore = favoriteTracksStore
        )
    }
    val geoZoneStore: GeoZoneStore by lazy { GeoZoneStore(this) }
    val geoTripTrackStore: GeoTripTrackStore by lazy { GeoTripTrackStore(this) }
    val geoCollector: GeoLocationCollector by lazy {
        GeoLocationCollector(this, repository, prefsStore, geoZoneStore, geoTripTrackStore)
    }
    val homeWifiPresenceMonitor: HomeWifiPresenceMonitor by lazy {
        HomeWifiPresenceMonitor(this, prefsStore, repository, geoCollector)
    }
    val networkTrafficStore: NetworkTrafficStore by lazy { NetworkTrafficStore(this) }
    val networkTrafficCollector: NetworkTrafficCollector by lazy {
        NetworkTrafficCollector(this, networkTrafficStore)
    }
    val backupManager: BackupTransferManager by lazy {
        BackupTransferManager(
            this,
            database,
            repository,
            coldArchiver,
            vespianBridge,
            prefsStore,
            geoTripTrackStore,
            networkTrafficStore
        )
    }
    val syncCoordinator: TelemetrySyncCoordinator by lazy {
        TelemetrySyncCoordinator(this, database, repository, geoCollector, networkTrafficCollector)
    }
    val mediaSessionEngine: MediaSessionEngine by lazy {
        MediaSessionEngine(this)
    }

    private val transitionJson = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    private val mediaWriteMutex = Mutex()
    @Volatile
    private var lastQuietLanSyncAttemptMs: Long = 0L
    @Volatile
    private var lastFastForegroundCatchupMs: Long = 0L

    /**
     * Quietly triggers an incremental LAN sync in the background after an interactive refresh
     * when the phone is on home Wi-Fi and new events exist (throttled to at most once per 3 min).
     */
    internal fun triggerQuietLanSyncIfDue(forceMinGapMs: Long = 3L * 60_000L) {
        if (!lanSyncStore.config.value.isPaired) return
        val now = System.currentTimeMillis()
        if (now - lastQuietLanSyncAttemptMs < forceMinGapMs) return
        lastQuietLanSyncAttemptMs = now
        appScope.launch {
            runCatching {
                val includeVespian = prefsStore.settings.value.vespianBridgeEnabled
                lanSyncClient.syncIfNeededInBackground(
                    includeVespianBridge = includeVespian,
                    trigger = "quiet"
                )
            }
        }
    }

    // A listener can be destroyed immediately after flushing a track. The application owns
    // pending writes so cancelling listener callbacks cannot cancel a completed session.
    internal fun saveListening(session: CompletedMediaSession) {
        appScope.launch {
            persistListeningInternal(session)
        }
    }

    /**
     * Synchronous bounded write used during NotificationListenerService teardown and
     * foreground resume checkpoints so Repeat-1 / video sessions are guaranteed to hit SQLite
     * before process death or UI read.
     */
    internal fun saveListeningBlocking(sessions: List<CompletedMediaSession>) {
        if (sessions.isEmpty()) return
        runCatching {
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(2_000L) {
                    for (session in sessions) {
                        persistListeningInternal(session)
                    }
                }
            }
        }
    }

    private suspend fun persistListeningInternal(session: CompletedMediaSession) {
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
                repository.interruptions.check(MEDIA_WRITE, "ok")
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
                repository.interruptions.check(MEDIA_WRITE, "error")
                MediaSessionLiveRegistry.recordSaveFailure()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        registerChargingTransitionReceiver()
        registerFastForegroundCatchupCallbacks()
        runCatching { PermissionInspector.requestMediaListenerRebindIfGranted(this) }
        runCatching { mediaSessionEngine.ensureAttached() }
        appScope.launch {
            var initial = true
            prefsStore.settings.map { it.mediaTrackingEnabled }.distinctUntilChanged().collect { enabled ->
                if (!enabled) {
                    repository.interruptions.check(SyncSource.MEDIA_SESSION, "off")
                    repository.interruptions.check(MEDIA_WRITE, "off")
                } else if (!initial) {
                    runCatching { mediaSessionEngine.ensureAttached() }
                }
                initial = false
            }
        }
        runCatching { KagamiWorkScheduler.ensureScheduled(this) }
        runCatching { homeWifiPresenceMonitor.start() }
        runCatching {
            if (prefsStore.settings.value.geoTrackingEnabled) {
                KagamiWorkScheduler.ensureGeoScheduled(this)
            }
        }
        // Keep framework LocationManager proximity alert synchronized with home zone & toggle (0% GMS)
        appScope.launch {
            combine(
                prefsStore.settings.map { it.geoTrackingEnabled }.distinctUntilChanged(),
                geoZoneStore.zones
            ) { enabled, zones -> enabled to zones }
                .collect { (enabled, zones) ->
                    runCatching {
                        GeoProximityRegistrar.syncHomeGeofence(this@KagamiApplication, enabled, zones)
                    }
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
                if (settings.noiseFilterVersion < KagamiPrefsStore.CURRENT_NOISE_FILTER_VERSION) {
                    SummaryAggregator(database).rebuildAllDaysFromEvents()
                    prefsStore.markNoiseFilterVersion(KagamiPrefsStore.CURRENT_NOISE_FILTER_VERSION)
                }
            }
        }
    }

    /**
     * Triggers an ultra-fast (<150ms) UsageStats + MediaSession checkpoint catch-up every time
     * the user brings Kagami to the foreground (throttled to 2s), bypassing the 45s full-sync
     * cooldown and slow hardware sensors so all tabs show up-to-the-second stats immediately.
     */
    private fun registerFastForegroundCatchupCallbacks() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                val now = System.currentTimeMillis()
                if (now - lastFastForegroundCatchupMs < FAST_FOREGROUND_COOLDOWN_MS) return
                lastFastForegroundCatchupMs = now
                appScope.launch {
                    // The coordinator already checkpoints before taking its sensor lock.
                    runCatching { syncCoordinator.runFastForegroundCatchup() }
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    companion object {
        private const val FAST_FOREGROUND_COOLDOWN_MS: Long = 2_000L
    }

    private fun registerChargingTransitionReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                val state = when (action) {
                    Intent.ACTION_POWER_CONNECTED -> "connected"
                    Intent.ACTION_POWER_DISCONNECTED -> "disconnected"
                    else -> return
                }
                val nowMs = System.currentTimeMillis()
                appScope.launch {
                    runCatching { recordChargingTransition(state, nowMs) }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(receiver, filter)
        }
    }

    private suspend fun recordChargingTransition(state: String, nowMs: Long) {
        val batteryIntent = runCatching {
            registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) ((level * 100) / scale).coerceIn(0, 100) else -1
        val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val chargeState = when {
            plugged and BatteryManager.BATTERY_PLUGGED_AC != 0 -> "ac"
            plugged and BatteryManager.BATTERY_PLUGGED_USB != 0 -> "usb"
            plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS != 0 -> "wireless"
            plugged and BatteryManager.BATTERY_PLUGGED_DOCK != 0 -> "dock"
            else -> "none"
        }
        val tempDeciC = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val voltageMv = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)
            ?.takeIf { it in 2_000..15_000 }
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
            ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val isChargingStatus = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            (plugged != 0 && status != BatteryManager.BATTERY_STATUS_DISCHARGING)
        val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val rawNow = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: Int.MIN_VALUE
        val currentRaw = if (rawNow != Int.MIN_VALUE && rawNow != 0) {
            rawNow
        } else {
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE) ?: Int.MIN_VALUE
        }
        val wattsDeci = if (currentRaw != Int.MIN_VALUE && currentRaw != 0 && voltageMv != null) {
            DeviceSnapshotCollector.computeBatteryPowerDeciWatts(
                rawCurrent = currentRaw,
                voltageMv = voltageMv,
                isChargingStatus = isChargingStatus
            )
        } else null
        val chargeCounterUah = bm?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
            ?.takeIf { it > 0L && it != Long.MIN_VALUE }
        val batteryHealth = batteryIntent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)
            ?.takeIf { it > 0 }

        val meta = ChargingTransitionMeta(
            state = state,
            batteryPct = batteryPct,
            chargeState = chargeState,
            tempDeciC = tempDeciC,
            wattsDeci = wattsDeci,
            voltageMv = voltageMv,
            chargeCounterUah = chargeCounterUah,
            batteryHealth = batteryHealth
        )
        repository.insertSingleEvent(
            kind = EventKind.CHARGING_TRANSITION,
            tsMs = nowMs,
            valInt = batteryPct.toLong(),
            metaJson = transitionJson.encodeToString(meta),
            packageName = null
        )
    }
}
