package dev.kagami.telemetry.ui.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.kagami.telemetry.collector.AppCategory
import dev.kagami.telemetry.collector.AppCategoryClassifier
import dev.kagami.telemetry.collector.AppDayDeepDive
import dev.kagami.telemetry.collector.AppDeepDiveAnalyzer
import dev.kagami.telemetry.collector.BaselineComparison
import dev.kagami.telemetry.collector.CategoryBreakdownRow
import dev.kagami.telemetry.collector.DailyScrollSummary
import dev.kagami.telemetry.collector.DayEnvironmentAnalyzer
import dev.kagami.telemetry.collector.DayEnvironmentSummary
import dev.kagami.telemetry.collector.DeviceSnapshotCollector
import dev.kagami.telemetry.collector.DeviceSnapshotMeta
import dev.kagami.telemetry.collector.HomePresenceAnalyzer
import dev.kagami.telemetry.collector.HomePresenceSummary
import dev.kagami.telemetry.collector.MediaSessionAccumulator
import dev.kagami.telemetry.collector.MediaSessionLiveRegistry
import dev.kagami.telemetry.collector.MediaSessionMeta
import dev.kagami.telemetry.collector.ScrollBehaviorAnalyzer
import dev.kagami.telemetry.collector.TelemetrySyncCoordinator
import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.PackageEntity
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.data.music.FavoriteTracksStore
import dev.kagami.telemetry.data.prefs.KagamiPrefsStore
import dev.kagami.telemetry.data.repo.DaySummarySnapshot
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.diagnostics.PermissionAudit
import dev.kagami.telemetry.diagnostics.PermissionInspector
import dev.kagami.telemetry.geo.GeoDayAnalytics
import dev.kagami.telemetry.geo.GeoDayOverview
import dev.kagami.telemetry.geo.GeoLiveStatus
import dev.kagami.telemetry.geo.GeoLocationCollector
import dev.kagami.telemetry.geo.GeoTripTrackStore
import dev.kagami.telemetry.geo.GeoZone
import dev.kagami.telemetry.geo.GeoZoneStore
import dev.kagami.telemetry.sync.DualScreenAnalyzer
import dev.kagami.telemetry.sync.DualScreenDaySplit
import dev.kagami.telemetry.sync.PcActivityStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class DayExtraTelemetry(
    val landscapeMinutes: Int = 0,
    val notificationPulses: Int = 0,
    val firstAppLabel: String? = null,
    val lastAppLabel: String? = null
)

data class HomeUiState(
    val selectedDate: LocalDate = LocalDate.now(),
    val isToday: Boolean = true,
    val daySummary: DaySummarySnapshot? = null,
    val baseline: BaselineComparison? = null,
    val dayScrollSummary: DailyScrollSummary? = null,
    val dualScreenSplit: DualScreenDaySplit? = null,
    val extraTelemetry: DayExtraTelemetry = DayExtraTelemetry(),
    val dayEnvironment: DayEnvironmentSummary = DayEnvironmentSummary(),
    val appCategories: Map<String, AppCategory> = emptyMap(),
    val categoryBreakdown: List<CategoryBreakdownRow> = emptyList(),
    val scrollWatchlistPackages: Set<String> = emptySet(),
    val latestSnapshotMeta: DeviceSnapshotMeta? = null,
    val homePresence: HomePresenceSummary? = null,
    val geoOverview: GeoDayOverview = GeoDayOverview(),
    val geoZones: List<GeoZone> = emptyList(),
    val geoLiveStatus: GeoLiveStatus = GeoLiveStatus(),
    val syncStates: List<SyncStateEntity> = emptyList(),
    val permissions: PermissionAudit? = null,
    val isSyncing: Boolean = false,
    val lastFeedback: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val appContext: Context,
    private val repository: TelemetryRepository,
    private val syncCoordinator: TelemetrySyncCoordinator,
    private val prefsStore: KagamiPrefsStore,
    private val favoriteTracksStore: FavoriteTracksStore,
    private val pcActivityStore: PcActivityStore,
    private val geoZoneStore: GeoZoneStore,
    private val geoTripTrackStore: GeoTripTrackStore,
    private val geoCollector: GeoLocationCollector
) : ViewModel() {

    private var pinnedTodayDate: LocalDate = LocalDate.now()
    private val selectedDateFlow = MutableStateFlow(pinnedTodayDate)
    private val permissionsFlow = MutableStateFlow(PermissionInspector.audit(appContext))
    private val isPullRefreshingFlow = MutableStateFlow(false)
    private val feedbackFlow = MutableStateFlow<String?>(null)
    private val syncInFlight = AtomicBoolean(false)
    private var deferredResumeJob: Job? = null
    private val categoryCache = ConcurrentHashMap<String, AppCategory>()

    private val dayDataFlow = selectedDateFlow.flatMapLatest { date ->
        repository.observeDaySummary(date)
    }

    private val baselineFlow = selectedDateFlow.flatMapLatest { date ->
        repository.observeBaselineComparison(date)
    }

    // Coarse-grained live media flow: avoids recomposing the entire Today screen on every tick
    // while still capturing active playback for real-time YouTube watch/browse classification.
    private val stableLiveMediaFlow = MediaSessionLiveRegistry.state
        .map { live ->
            live.activeSessions.map { s ->
                StableLiveSession(
                    packageName = s.packageName,
                    artist = s.artist,
                    title = s.title,
                    audioOutput = s.audioOutput,
                    isPlaying = s.isPlaying,
                    playedBucketSec = (s.playedMsSoFar / 15_000L) * 15L
                )
            }
        }
        .distinctUntilChanged()

    private val telemetryBundleFlow = combine(
        dayDataFlow,
        baselineFlow,
        repository.observeSyncStates(),
        repository.observeAllPackages(),
        favoriteTracksStore.keys
    ) { day, baseline, syncs, packages, favKeys ->
        TelemetryBundle(day, baseline, syncs, packages, favKeys)
    }

    private val chromeFlow = combine(
        selectedDateFlow,
        permissionsFlow,
        isPullRefreshingFlow,
        feedbackFlow
    ) { date, perms, syncing, feedback ->
        HomeChrome(date, perms, syncing, feedback)
    }

    private val geoBundleFlow = combine(
        geoZoneStore.zones,
        geoTripTrackStore.trips,
        geoCollector.liveStatus
    ) { zones, trips, live ->
        GeoHomeBundle(zones, trips, live)
    }

    private val externalContextFlow = combine(
        pcActivityStore.payload,
        geoBundleFlow
    ) { pcPayload, geo ->
        pcPayload to geo
    }

    val uiState: StateFlow<HomeUiState> = combine(
        telemetryBundleFlow,
        chromeFlow,
        prefsStore.settings,
        stableLiveMediaFlow,
        externalContextFlow
    ) { bundle, chrome, settings, stableLive, (pcPayload, geoBundle) ->
        val today = LocalDate.now()
        val isToday = chrome.date == today
        val rawSummary = bundle.day
        val enrichedTracks = rawSummary.smartMediaTracks.map { track ->
            if (!track.liked && FavoriteTracksStore.matchesFavoriteSet(track.artist, track.title, bundle.favoriteKeys)) {
                track.copy(liked = true)
            } else {
                track
            }
        }
        val summary = if (enrichedTracks == rawSummary.smartMediaTracks) {
            rawSummary
        } else {
            rawSummary.copy(smartMediaTracks = enrichedTracks)
        }

        val homePresence = HomePresenceAnalyzer.analyze(
            snapshots = summary.daySnapshots,
            homeNetworkHash = settings.homeNetworkHash,
            steps = summary.steps
        )
        val pkgLabels = bundle.packages.associate { it.pkgName to (it.label ?: it.pkgName) }
        val activeWatchlist = if (settings.scrollTrackingEnabled) {
            settings.scrollWatchlistPackages
        } else {
            emptySet()
        }
        val liveRows = if (isToday && settings.mediaTrackingEnabled) {
            val nowMs = System.currentTimeMillis()
            stableLive
                .filter { it.playedBucketSec * 1000L >= MediaSessionAccumulator.MIN_PLAYED_DURATION_MS }
                .map { s ->
                    DayTimelineEventRow(
                        tsMs = nowMs,
                        kind = EventKind.MEDIA_SESSION,
                        pkgId = null,
                        pkgName = s.packageName,
                        valInt = s.playedBucketSec * 1000L,
                        metaJson = MediaSessionAccumulator.encodeMeta(
                            MediaSessionMeta(artist = s.artist, title = s.title, audioOut = s.audioOutput)
                        )
                    )
                }
        } else {
            emptyList()
        }
        val effectiveDayRows = if (liveRows.isEmpty()) summary.dayRows else summary.dayRows + liveRows
        val dayScroll = if (settings.scrollTrackingEnabled || settings.mediaTrackingEnabled) {
            ScrollBehaviorAnalyzer.analyzeDay(
                dayRows = effectiveDayRows,
                dayStartMs = summary.dayStartMs,
                dayEndMs = summary.dayEndMs,
                watchlistPackages = activeWatchlist,
                longSessionThresholdMin = settings.scrollLongSessionThresholdMin,
                mediaTrackingEnabled = settings.mediaTrackingEnabled,
                packageLabels = pkgLabels,
                mediaVerifiedSinceMs = settings.mediaTrackingVerifiedSinceMs
            )
        } else {
            null
        }

        val dualSplit = DualScreenAnalyzer.computeDaySplit(
            dayRows = summary.dayRows,
            pcDay = pcPayload?.days?.get(chrome.date.toString()),
            dayStartMs = summary.dayStartMs,
            dayEndMs = summary.dayEndMs
        )
        val extra = computeExtraTelemetry(summary.dayRows, pkgLabels)
        val dayEnvironment = DayEnvironmentAnalyzer.analyze(
            snapshots = summary.daySnapshots,
            extra = extra
        )
        val appCategories = summary.topApps.associate { app ->
            val cat = categoryCache.getOrPut(app.pkgName) {
                AppCategoryClassifier.resolveForInstalledPackage(appContext, app.pkgName, app.label)
            }
            app.pkgName to cat
        }
        val categoryBreakdown = AppCategoryClassifier.summarizeDurations(
            summary.topApps.map { app -> (appCategories[app.pkgName] ?: AppCategory.OTHER) to app.totalMs }
        )

        val geoOverview = if (settings.geoTrackingEnabled) {
            GeoDayAnalytics.buildOverview(
                rows = summary.dayRows,
                rangeStartMs = summary.dayStartMs,
                rangeEndMs = summary.dayEndMs,
                allStoredTrips = geoBundle.trips,
                liveStatus = if (isToday) geoBundle.live else null
            )
        } else {
            GeoDayOverview()
        }

        HomeUiState(
            selectedDate = chrome.date,
            isToday = isToday,
            daySummary = summary,
            baseline = bundle.baseline,
            dayScrollSummary = dayScroll,
            dualScreenSplit = dualSplit,
            extraTelemetry = extra,
            dayEnvironment = dayEnvironment,
            appCategories = appCategories,
            categoryBreakdown = categoryBreakdown,
            scrollWatchlistPackages = settings.scrollWatchlistPackages,
            latestSnapshotMeta = DeviceSnapshotCollector.parseMeta(summary.latestDeviceSnapshot?.metaJson),
            homePresence = homePresence,
            geoOverview = geoOverview,
            geoZones = geoBundle.zones,
            geoLiveStatus = geoBundle.live,
            syncStates = bundle.syncs,
            permissions = chrome.permissions,
            isSyncing = chrome.isSyncing,
            lastFeedback = chrome.lastFeedback
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(120_000L),
        initialValue = HomeUiState(permissions = permissionsFlow.value)
    )

    fun selectDate(date: LocalDate) {
        val today = LocalDate.now()
        pinnedTodayDate = today
        selectedDateFlow.value = minOf(date, today)
    }

    fun refreshLocalState() {
        viewModelScope.launch {
            advanceDateIfMidnightPassed()
            permissionsFlow.value = withContext(Dispatchers.IO) {
                PermissionInspector.audit(appContext)
            }
        }
    }

    /**
     * Called on Activity ON_RESUME and when returning to the Today tab:
     * advances past midnight if needed and defers the background UsageStats catch-up by
     * [deferMs] so window-open / tab-switch animations render smoothly at full refresh rate.
     */
    fun onAppResumed(deferMs: Long = RESUME_SYNC_DEFER_MS) {
        deferredResumeJob?.cancel()
        deferredResumeJob = viewModelScope.launch {
            advanceDateIfMidnightPassed()
            val perms = withContext(Dispatchers.IO) {
                PermissionInspector.audit(appContext)
            }
            permissionsFlow.value = perms
            if (!perms.usageStatsGranted) return@launch
            if (deferMs > 0L) delay(deferMs)
            val lastRun = withContext(Dispatchers.IO) {
                repository.getSyncState(SyncSource.USAGE_EVENTS)?.lastRunTsMs ?: 0L
            }
            if (System.currentTimeMillis() - lastRun >= AUTO_REFRESH_COOLDOWN_MS) {
                collectInternal(showPullIndicator = false)
            }
        }
    }

    fun collectNow() {
        viewModelScope.launch {
            advanceDateIfMidnightPassed()
            collectInternal(showPullIndicator = true)
        }
    }

    private suspend fun collectInternal(showPullIndicator: Boolean) {
        if (!syncInFlight.compareAndSet(false, true)) return
        if (showPullIndicator) {
            isPullRefreshingFlow.value = true
            feedbackFlow.value = null
        }
        try {
            val report = syncCoordinator.runFullSync()
            permissionsFlow.value = withContext(Dispatchers.IO) {
                PermissionInspector.audit(appContext)
            }
            if (report.usageResult.status == "no_permission") {
                feedbackFlow.value = "нет доступа к статистике"
            } else if (showPullIndicator) {
                feedbackFlow.value = null
            }
        } catch (err: Exception) {
            if (showPullIndicator) {
                feedbackFlow.value = "ошибка сбора: ${err.message ?: err::class.java.simpleName}"
            }
        } finally {
            if (showPullIndicator) {
                isPullRefreshingFlow.value = false
            }
            syncInFlight.set(false)
        }
    }

    private fun advanceDateIfMidnightPassed() {
        val nowDate = LocalDate.now()
        if (nowDate != pinnedTodayDate) {
            if (selectedDateFlow.value == pinnedTodayDate) {
                selectedDateFlow.value = nowDate
            }
            pinnedTodayDate = nowDate
        }
    }

    fun saveMoodTag(energy: Int?, anxiety: Int?, focus: Int?, tags: List<String>, note: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.addMoodTag(energy, anxiety, focus, tags, note)
        }
    }

    fun toggleScrollWatchlistPackage(pkgName: String) {
        prefsStore.toggleScrollWatchlistPackage(pkgName)
    }

    fun analyzeAppDeepDive(pkgName: String, label: String): AppDayDeepDive? {
        val state = uiState.value
        val summary = state.daySummary ?: return null
        val category = state.appCategories[pkgName]
            ?: categoryCache.getOrPut(pkgName) {
                AppCategoryClassifier.resolveForInstalledPackage(appContext, pkgName, label)
            }
        return AppDeepDiveAnalyzer.analyze(
            pkgName = pkgName,
            label = label,
            dayRows = summary.dayRows,
            dayStartMs = summary.dayStartMs,
            dayEndMs = summary.dayEndMs,
            totalDayScreenMs = summary.attention.screenTimeMs,
            category = category,
            videoBreakdown = state.dayScrollSummary?.videoBreakdowns?.get(pkgName)
        )
    }

    private fun computeExtraTelemetry(
        dayRows: List<DayTimelineEventRow>,
        pkgLabels: Map<String, String>
    ): DayExtraTelemetry {
        var notifCount = 0
        var firstApp: String? = null
        var lastApp: String? = null
        var landscapeMs = 0L
        var landscapeStart: Long? = null

        for (row in dayRows) {
            when (row.kind) {
                EventKind.NOTIFICATION_PULSE -> notifCount++
                EventKind.ACTIVITY_PAUSED -> {
                    val pkg = row.pkgName
                    if (pkg != null && (row.valInt ?: 0L) >= 5_000L &&
                        !dev.kagami.telemetry.collector.UsageEventsCollector.isSystemNoisePackage(pkg)
                    ) {
                        val lbl = (pkgLabels[pkg] ?: pkg.substringAfterLast('.')).lowercase()
                        if (firstApp == null) firstApp = lbl
                        lastApp = lbl
                    }
                }
                EventKind.ORIENTATION_CHANGE -> {
                    val orient = row.valInt ?: 0L
                    if (orient == 2L && landscapeStart == null) {
                        landscapeStart = row.tsMs
                    } else if (orient == 1L && landscapeStart != null) {
                        landscapeMs += (row.tsMs - landscapeStart).coerceIn(0L, 4L * 3_600_000L)
                        landscapeStart = null
                    }
                }
                EventKind.SCREEN_NON_INTERACTIVE -> {
                    if (landscapeStart != null) {
                        landscapeMs += (row.tsMs - landscapeStart).coerceIn(0L, 4L * 3_600_000L)
                        landscapeStart = null
                    }
                }
            }
        }
        return DayExtraTelemetry(
            landscapeMinutes = (landscapeMs / 60_000L).toInt(),
            notificationPulses = notifCount,
            firstAppLabel = firstApp,
            lastAppLabel = lastApp
        )
    }

    class Factory(
        private val context: Context,
        private val repository: TelemetryRepository,
        private val coordinator: TelemetrySyncCoordinator,
        private val prefsStore: KagamiPrefsStore,
        private val favoriteTracksStore: FavoriteTracksStore,
        private val pcActivityStore: PcActivityStore,
        private val geoZoneStore: GeoZoneStore,
        private val geoTripTrackStore: GeoTripTrackStore,
        private val geoCollector: GeoLocationCollector
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(
                context.applicationContext,
                repository,
                coordinator,
                prefsStore,
                favoriteTracksStore,
                pcActivityStore,
                geoZoneStore,
                geoTripTrackStore,
                geoCollector
            ) as T
        }
    }

    companion object {
        private const val AUTO_REFRESH_COOLDOWN_MS = 45_000L
        private const val RESUME_SYNC_DEFER_MS = 700L
    }
}

private data class StableLiveSession(
    val packageName: String,
    val artist: String?,
    val title: String?,
    val audioOutput: String,
    val isPlaying: Boolean,
    val playedBucketSec: Long
)

private data class TelemetryBundle(
    val day: DaySummarySnapshot,
    val baseline: BaselineComparison?,
    val syncs: List<SyncStateEntity>,
    val packages: List<PackageEntity>,
    val favoriteKeys: Set<String>
)

private data class HomeChrome(
    val date: LocalDate,
    val permissions: PermissionAudit,
    val isSyncing: Boolean,
    val lastFeedback: String?
)

private data class GeoHomeBundle(
    val zones: List<GeoZone>,
    val trips: List<dev.kagami.telemetry.geo.StoredGeoTrip>,
    val live: GeoLiveStatus
)
