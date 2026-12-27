package dev.kagami.telemetry.ui.home

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.kagami.telemetry.KagamiApplication
import dev.kagami.telemetry.collector.AppCategory
import dev.kagami.telemetry.collector.AppCategoryClassifier
import dev.kagami.telemetry.collector.AppDayDeepDive
import dev.kagami.telemetry.collector.AppDeepDiveAnalyzer
import dev.kagami.telemetry.collector.AttentionMetricsAnalyzer
import dev.kagami.telemetry.collector.AttentionSensorySummary
import dev.kagami.telemetry.collector.BaselineComparison
import dev.kagami.telemetry.collector.CategoryBreakdownRow
import dev.kagami.telemetry.collector.ChargingSessionAnalyzer
import dev.kagami.telemetry.collector.DailyChargingSummary
import dev.kagami.telemetry.collector.DailyNotificationSummary
import dev.kagami.telemetry.collector.DailyScrollSummary
import dev.kagami.telemetry.collector.DayEnvironmentAnalyzer
import dev.kagami.telemetry.collector.DayEnvironmentSummary
import dev.kagami.telemetry.collector.DeviceSnapshotCollector
import dev.kagami.telemetry.collector.DeviceSnapshotMeta
import dev.kagami.telemetry.collector.HomePresenceAnalyzer
import dev.kagami.telemetry.collector.HomePresenceSummary
import dev.kagami.telemetry.collector.MediaContentClassifier
import dev.kagami.telemetry.collector.MediaNoiseFilter
import dev.kagami.telemetry.collector.MediaSessionAccumulator
import dev.kagami.telemetry.collector.MediaSessionLiveRegistry
import dev.kagami.telemetry.collector.MediaSessionMeta
import dev.kagami.telemetry.collector.NotificationAnalyzer
import dev.kagami.telemetry.collector.ScrollBehaviorAnalyzer
import dev.kagami.telemetry.collector.TelemetrySyncCoordinator
import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.PackageEntity
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.data.music.FavoriteTracksStore
import dev.kagami.telemetry.data.net.DailyNetworkTraffic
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class DayExtraTelemetry(
    val landscapeMinutes: Int = 0,
    val notificationPulses: Int = 0,
    val firstAppLabel: String? = null,
    val lastAppLabel: String? = null
)

@Immutable
data class DayTimelineHour(
    val hour: Int,
    val phoneMs: Long = 0L,
    val pcMs: Long = 0L,
    val overlapMs: Long = 0L,
    val inSleepWindow: Boolean = false,
    val unlocks: Int = 0,
    val steps: Int = 0,
    val notificationsCount: Int = 0,
    val placeLabel: String? = null,
    val placeCategory: String? = null,
    val isTrip: Boolean = false,
    val mediaMs: Long = 0L,
    val mediaTracksCount: Int = 0,
    val topTrackTitle: String? = null,
    val topTrackArtist: String? = null,
    val topTrackPkg: String? = null,
    val topAppLabel: String? = null,
    val topAppPkg: String? = null,
    val topAppDurationMs: Long = 0L
)

enum class ChronologyKind {
    SLEEP,
    PLACE,
    TRIP,
    CHARGING,
    APP_FOCUS,
    MUSIC
}

@Immutable
data class DayChronologyItem(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val kind: ChronologyKind,
    val title: String,
    val subtitle: String? = null,
    val durationMs: Long = 0L,
    val pkgName: String? = null,
    val artist: String? = null,
    val trackTitle: String? = null,
    val isPrivatePlace: Boolean = false
)

private val EMPTY_NOTIFICATION_SUMMARY = DailyNotificationSummary(
    totalReceived = 0,
    totalOpenedWithin60s = 0,
    hourlyDensity = List(24) { 0 },
    topApps = emptyList(),
    byPackage = emptyMap()
)

private val EMPTY_CHARGING_SUMMARY = DailyChargingSummary(
    sessions = emptyList(),
    totalChargeMs = 0L,
    currentSotSinceUnplugMs = 0L,
    lastUnplugMs = null,
    isCurrentlyCharging = false,
    currentBatteryPct = null,
    peakChargeWatts = null,
    peakTempC = null,
    batteryHealthLabel = null
)

data class HomeUiState(
    val selectedDate: LocalDate = LocalDate.now(),
    val isToday: Boolean = true,
    val personal: PersonalDay? = null,
    val daySummary: DaySummarySnapshot? = null,
    val baseline: BaselineComparison? = null,
    val dayScrollSummary: DailyScrollSummary? = null,
    val dualScreenSplit: DualScreenDaySplit? = null,
    val extraTelemetry: DayExtraTelemetry = DayExtraTelemetry(),
    val dayEnvironment: DayEnvironmentSummary = DayEnvironmentSummary(),
    val dayAttentionSensory: AttentionSensorySummary = AttentionSensorySummary(),
    val dayNetworkTraffic: DailyNetworkTraffic? = null,
    val dayNotifications: DailyNotificationSummary = EMPTY_NOTIFICATION_SUMMARY,
    val dayCharging: DailyChargingSummary = EMPTY_CHARGING_SUMMARY,
    val dayTimeline: List<DayTimelineHour> = emptyList(),
    val dayChronology: List<DayChronologyItem> = emptyList(),
    val categoryOverrides: Map<String, AppCategory> = emptyMap(),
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

    private val kagamiApp: KagamiApplication? = appContext as? KagamiApplication
    private var pinnedTodayDate: LocalDate = LocalDate.now()
    private val selectedDateFlow = MutableStateFlow(pinnedTodayDate)
    private val permissionsFlow = MutableStateFlow(PermissionInspector.audit(appContext))
    private val isPullRefreshingFlow = MutableStateFlow(false)
    private val feedbackFlow = MutableStateFlow<String?>(null)
    private val syncInFlight = AtomicBoolean(false)
    private var deferredResumeJob: Job? = null
    private val categoryCache = ConcurrentHashMap<String, AppCategory>()

    val weekDurations: StateFlow<Map<LocalDate, Long>> = selectedDateFlow
        .map { homeWeekEnd(it, LocalDate.now()) }
        .distinctUntilChanged()
        .flatMapLatest { end ->
            val dao = kagamiApp?.database?.summaryDao()
            if (dao == null) flowOf(emptyMap<LocalDate, Long>())
            else dao.observeDailyRange(end.minusDays(6).toString(), end.toString()).map { rows ->
                // A sensor-only summary does not establish that the screen was monitored.
                rows.filter { it.screenTimeMs > 0 || it.screenOnCount > 0 || it.unlockCount > 0 }
                    .associate { LocalDate.parse(it.dayKey) to it.screenTimeMs }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    private val dayDataFlow = selectedDateFlow.flatMapLatest { date ->
        repository.observeDaySummary(date)
    }

    private val baselineFlow = selectedDateFlow.flatMapLatest { date ->
        repository.observeBaselineComparison(date)
    }

    private val chargingLookbackFlow: Flow<List<DayTimelineEventRow>> = selectedDateFlow.flatMapLatest { date ->
        val eventDao = kagamiApp?.database?.eventDao()
        if (eventDao == null) {
            flowOf(emptyList())
        } else {
            val zoneId = ZoneId.systemDefault()
            val dayStartMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
            val dayEndMs = date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
            val lookbackHours = if (date == LocalDate.now()) 48L else 12L
            eventDao.observeTimelineEventsInRange(dayStartMs - lookbackHours * 3_600_000L, dayEndMs)
        }
    }

    private val networkTrafficFlow: StateFlow<Map<String, DailyNetworkTraffic>> =
        kagamiApp?.networkTrafficStore?.dailyTraffic ?: MutableStateFlow(emptyMap())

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
        geoBundleFlow,
        networkTrafficFlow,
        chargingLookbackFlow
    ) { pcPayload, geo, trafficMap, chargingLookback ->
        ExternalContextBundle(pcPayload, geo, trafficMap, chargingLookback)
    }

    val uiState: StateFlow<HomeUiState> = combine(
        telemetryBundleFlow,
        chromeFlow,
        prefsStore.settings,
        stableLiveMediaFlow,
        externalContextFlow
    ) { bundle, chrome, settings, stableLive, ext ->
        val pcPayload = ext.pcPayload
        val geoBundle = ext.geoBundle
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
        val at = System.currentTimeMillis()
        val liveDay = isToday && summary.date == today
        val rows = if (liveDay) ext.chargingLookbackRows.ifEmpty { summary.dayRows } else summary.dayRows
        val sleep = if (liveDay) lastSleep(rows, summary.dayStartMs, at, settings,
            if (settings.vespianBridgeEnabled) kagamiApp?.vespianBridge?.readCachedPayloadJson() else null)
            else summary.attention.sleepEstimate?.let { MainSleep(it.startMs, it.endMs, "Оценка по экрану") }
        val personal = personalDay(sleep, if (liveDay) sleep?.end ?: summary.dayStartMs else summary.dayStartMs,
            if (liveDay) at else summary.dayEndMs, rows, pkgLabels, settings.mediaTrackingEnabled)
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
                dayRows = personal.rows + liveRows,
                dayStartMs = personal.from,
                dayEndMs = personal.to,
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
        val dayAttentionSensory = AttentionMetricsAnalyzer.analyze(
            rows = summary.dayRows,
            rangeStartMs = summary.dayStartMs,
            rangeEndMs = summary.dayEndMs,
            snapshots = summary.daySnapshots
        )
        val appCategories = personal.apps.associate { app ->
            val cat = settings.categoryOverrides[app.pkgName] ?: categoryCache.getOrPut(app.pkgName) {
                AppCategoryClassifier.resolveForInstalledPackage(appContext, app.pkgName, app.label)
            }
            app.pkgName to cat
        }
        val categoryBreakdown = AppCategoryClassifier.summarizeDurations(
            personal.apps.map { app -> (appCategories[app.pkgName] ?: AppCategory.OTHER) to app.totalMs }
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

        val dayNetworkTraffic = ext.dailyTrafficMap[chrome.date.toString()]
        val dayNotifications = NotificationAnalyzer.analyze(
            dayRows = summary.dayRows,
            dayStartMs = summary.dayStartMs,
            dayEndMs = summary.dayEndMs,
            labelResolver = { pkg -> pkgLabels[pkg] ?: pkg.substringAfterLast('.') }
        )
        val chargingRows = if (ext.chargingLookbackRows.isNotEmpty()) {
            ext.chargingLookbackRows
        } else {
            summary.dayRows
        }
        val dayCharging = ChargingSessionAnalyzer.analyze(
            rows = chargingRows,
            dayStartMs = summary.dayStartMs,
            dayEndMs = summary.dayEndMs
        )
        val dayTimeline = buildDayTimeline(
            personalSleep = personal.sleep,
            summary = summary,
            effectiveDayRows = effectiveDayRows,
            dualSplit = dualSplit,
            geoOverview = geoOverview,
            dayNotifications = dayNotifications
        )
        val dayChronology = buildDayChronology(
            personalSleep = personal.sleep,
            summary = summary,
            effectiveDayRows = effectiveDayRows,
            geoOverview = geoOverview,
            dayCharging = dayCharging,
            pkgLabels = pkgLabels
        )

        HomeUiState(
            selectedDate = chrome.date,
            isToday = isToday,
            personal = personal,
            daySummary = summary,
            baseline = bundle.baseline,
            dayScrollSummary = dayScroll,
            dualScreenSplit = dualSplit,
            extraTelemetry = extra,
            dayEnvironment = dayEnvironment,
            dayAttentionSensory = dayAttentionSensory,
            dayNetworkTraffic = dayNetworkTraffic,
            dayNotifications = dayNotifications,
            dayCharging = dayCharging,
            dayTimeline = dayTimeline,
            dayChronology = dayChronology,
            categoryOverrides = settings.categoryOverrides,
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
                // Usage is also advanced by the fast resume path, which skips sensors.
                repository.getSyncState(SyncSource.DEVICE_SNAPSHOT)?.lastRunTsMs ?: 0L
            }
            if (System.currentTimeMillis() - lastRun !in 0L until AUTO_REFRESH_COOLDOWN_MS) {
                collectInternal(showPullIndicator = false)
            }
        }
    }

    suspend fun refreshWhileVisible() {
        advanceDateIfMidnightPassed()
        if (syncInFlight.get()) return
        // Keep playback and usage current without querying traffic, GPS and LAN every minute.
        val lastSnapshot = withContext(Dispatchers.IO) {
            repository.getSyncState(SyncSource.DEVICE_SNAPSHOT)?.lastRunTsMs ?: 0L
        }
        if (System.currentTimeMillis() - lastSnapshot !in 0L until 5 * 60_000L) {
            collectInternal(showPullIndicator = false)
            return
        }
        try {
            syncCoordinator.runFastForegroundCatchup()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            feedbackFlow.value = "Не удалось обновить данные. Потяни вниз, чтобы повторить."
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
            val status = report.usageResult.status
            feedbackFlow.value = when (status) {
                "ok" -> null
                "no_permission" -> null // HomeScreen already shows a permission action.
                else -> "Не удалось обновить экранное время. Потяни вниз, чтобы повторить."
            }
            if (status == "ok") {
                // Quietly push new events to paired PC when on home Wi-Fi
                kagamiApp?.triggerQuietLanSyncIfDue(
                    forceMinGapMs = if (showPullIndicator) 30_000L else 3L * 60_000L
                )
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            feedbackFlow.value = "Не удалось обновить данные. Потяни вниз, чтобы повторить."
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
        val category = state.categoryOverrides[pkgName] ?: state.appCategories[pkgName]
            ?: categoryCache.getOrPut(pkgName) {
                AppCategoryClassifier.resolveForInstalledPackage(appContext, pkgName, label)
            }
        val personal = state.personal
        return AppDeepDiveAnalyzer.analyze(
            pkgName = pkgName,
            label = label,
            dayRows = personal?.rows ?: summary.dayRows,
            dayStartMs = personal?.from ?: summary.dayStartMs,
            dayEndMs = personal?.to ?: summary.dayEndMs,
            totalDayScreenMs = personal?.screenMs ?: summary.attention.screenTimeMs,
            category = category,
            videoBreakdown = state.dayScrollSummary?.videoBreakdowns?.get(pkgName)
        )
    }

    private fun buildDayTimeline(
        personalSleep: MainSleep?,
        summary: DaySummarySnapshot,
        effectiveDayRows: List<DayTimelineEventRow>,
        dualSplit: DualScreenDaySplit?,
        geoOverview: GeoDayOverview,
        dayNotifications: DailyNotificationSummary
    ): List<DayTimelineHour> {
        val zoneId = ZoneId.systemDefault()
        val dayStartMs = summary.dayStartMs
        val dayEndMs = summary.dayEndMs
        val effectiveEndMs = minOf(dayEndMs, System.currentTimeMillis()).coerceAtLeast(dayStartMs)

        // 1. Parse k=70 zone transitions and k=71 trips
        val transitions = summary.dayRows
            .asSequence()
            .filter { it.kind == EventKind.ZONE_TRANSITION && it.tsMs < effectiveEndMs }
            .mapNotNull { row -> GeoDayAnalytics.parseTransitionMeta(row.metaJson)?.let { row.tsMs to it } }
            .sortedBy { it.first }
            .toList()

        val tripIntervals = ArrayList<Pair<Long, Long>>()
        for (trip in geoOverview.trips) {
            tripIntervals.add(trip.startMs to trip.endMs)
        }
        for (row in summary.dayRows) {
            if (row.kind == EventKind.TRIP_SUMMARY) {
                GeoDayAnalytics.parseTripMeta(row.metaJson)?.let { meta ->
                    tripIntervals.add(meta.startMs to meta.endMs)
                }
            }
        }

        // Compute dominant place per hour from zone transitions
        val hourPlaceLabel = arrayOfNulls<String>(24)
        val hourPlaceCat = arrayOfNulls<String>(24)
        if (transitions.isNotEmpty()) {
            // Build contiguous zone intervals [start, end, label, category]
            data class ZoneSpan(val startMs: Long, val endMs: Long, val label: String, val category: String)
            val spans = ArrayList<ZoneSpan>()
            var curLabel: String? = null
            var curCat: String? = null
            var curStart = dayStartMs
            for ((ts, meta) in transitions) {
                if (ts <= dayStartMs) {
                    curLabel = meta.label.ifBlank { meta.zoneId }
                    curCat = meta.category
                    curStart = dayStartMs
                    continue
                }
                if (curLabel != null && curCat != null && ts > curStart) {
                    spans.add(ZoneSpan(curStart, ts, curLabel, curCat))
                }
                curLabel = meta.label.ifBlank { meta.zoneId }
                curCat = meta.category
                curStart = ts
            }
            if (curLabel != null && curCat != null && effectiveEndMs > curStart) {
                spans.add(ZoneSpan(curStart, effectiveEndMs, curLabel, curCat))
            }

            for (h in 0 until 24) {
                val hStart = dayStartMs + h * 3_600_000L
                val hEnd = hStart + 3_600_000L
                var bestDur = 0L
                var bestLabel: String? = null
                var bestCat: String? = null
                for (span in spans) {
                    if (span.category == "outside") continue
                    val overlap = (minOf(span.endMs, hEnd) - maxOf(span.startMs, hStart)).coerceAtLeast(0L)
                    if (overlap > bestDur) {
                        bestDur = overlap
                        bestLabel = span.label
                        bestCat = span.category
                    }
                }
                hourPlaceLabel[h] = bestLabel
                hourPlaceCat[h] = bestCat
            }
        }

        // 2. Parse k=60 media sessions per hour
        data class TrackAcc(val title: String?, val artist: String?, val pkgName: String?, var playedMs: Long)
        val mediaMsByHour = LongArray(24)
        val tracksByHour = Array(24) { LinkedHashMap<String, TrackAcc>() }
        for (row in effectiveDayRows) {
            if (row.kind != EventKind.MEDIA_SESSION) continue
            if (row.tsMs !in dayStartMs until dayEndMs) continue
            val played = (row.valInt ?: 0L).coerceAtLeast(0L)
            if (played <= 0L) continue
            val meta = MediaSessionAccumulator.parseMeta(row.metaJson)
            if (MediaNoiseFilter.isNonMusicVoiceOrCall(row.pkgName, meta?.artist, meta?.title, meta?.album)) continue
            if (MediaContentClassifier.isVideo(
                    pkgName = row.pkgName,
                    artist = meta?.artist,
                    title = meta?.title,
                    album = meta?.album,
                    trackDurMs = meta?.trackDurMs,
                    appLabel = null
                )
            ) continue
            val hour = Instant.ofEpochMilli(row.tsMs).atZone(zoneId).hour.coerceIn(0, 23)
            mediaMsByHour[hour] += played
            val key = "${meta?.artist.orEmpty().lowercase(Locale.ROOT)}|${meta?.title.orEmpty().lowercase(Locale.ROOT)}"
            val map = tracksByHour[hour]
            val acc = map.getOrPut(key) { TrackAcc(meta?.title, meta?.artist, row.pkgName, 0L) }
            acc.playedMs += played
        }

        val rhythm = summary.hourlyRhythm
        return (0 until 24).map { h ->
            val bucket = rhythm.getOrNull(h)
            val hStart = dayStartMs + h * 3_600_000L
            val hEnd = hStart + 3_600_000L
            val isTrip = tripIntervals.any { (s, e) -> e > hStart && s < hEnd }
            val tracks = tracksByHour[h]
            val topTrack = tracks.values.maxByOrNull { it.playedMs }
            val fallbackTrack = bucket?.topTrack
            val effectiveMediaMs = maxOf(mediaMsByHour[h], bucket?.mediaMs ?: 0L)
            val trackCount = when {
                tracks.isNotEmpty() -> tracks.size
                fallbackTrack != null -> 1
                else -> 0
            }
            val topApp = bucket?.topApps?.firstOrNull()

            DayTimelineHour(
                hour = h,
                phoneMs = bucket?.activeMs ?: 0L,
                pcMs = dualSplit?.pcHourlyMs?.getOrElse(h) { 0L } ?: 0L,
                overlapMs = dualSplit?.overlapHourlyMs?.getOrElse(h) { 0L } ?: 0L,
                inSleepWindow = personalSleep != null && personalSleep.start < hEnd && personalSleep.end > hStart,
                unlocks = bucket?.unlocks ?: 0,
                steps = bucket?.steps ?: 0,
                notificationsCount = dayNotifications.hourlyDensity.getOrElse(h) { 0 },
                placeLabel = hourPlaceLabel[h],
                placeCategory = hourPlaceCat[h],
                isTrip = isTrip,
                mediaMs = effectiveMediaMs,
                mediaTracksCount = trackCount,
                topTrackTitle = topTrack?.title ?: fallbackTrack?.title,
                topTrackArtist = topTrack?.artist ?: fallbackTrack?.artist,
                topTrackPkg = topTrack?.pkgName ?: fallbackTrack?.pkgName,
                topAppLabel = topApp?.label?.lowercase(Locale.getDefault()),
                topAppPkg = topApp?.pkgName,
                topAppDurationMs = topApp?.durationMs ?: 0L
            )
        }
    }

    private fun buildDayChronology(
        personalSleep: MainSleep?,
        summary: DaySummarySnapshot,
        effectiveDayRows: List<DayTimelineEventRow>,
        geoOverview: GeoDayOverview,
        dayCharging: DailyChargingSummary,
        pkgLabels: Map<String, String>
    ): List<DayChronologyItem> {
        val items = ArrayList<DayChronologyItem>()
        val dayStartMs = summary.dayStartMs
        val dayEndMs = summary.dayEndMs
        val effectiveEndMs = minOf(dayEndMs, System.currentTimeMillis()).coerceAtLeast(dayStartMs)

        personalSleep?.takeIf { it.end > dayStartMs && it.start < dayEndMs }?.let { sleep ->
            val start = maxOf(dayStartMs, sleep.start)
            val end = minOf(dayEndMs, sleep.end)
            val formatter = dev.kagami.telemetry.ui.components.TelemetryFormatters
            items.add(
                DayChronologyItem(
                    id = "sleep_${sleep.start}",
                    startMs = start,
                    endMs = end,
                    kind = ChronologyKind.SLEEP,
                    title = "Сон",
                    subtitle = "До " + formatter.formatTimeHm(end) + " · " + sleep.source,
                    durationMs = if (start == sleep.start && end == sleep.end) sleep.asleep else 0L
                )
            )
        }

        // 2. Geozone stays (>= 10 min) & trips
        val zoneTransitions = summary.dayRows
            .asSequence()
            .filter { it.kind == EventKind.ZONE_TRANSITION && it.tsMs < effectiveEndMs }
            .mapNotNull { row -> GeoDayAnalytics.parseTransitionMeta(row.metaJson)?.let { row.tsMs to it } }
            .sortedBy { it.first }
            .toList()
        if (zoneTransitions.isNotEmpty()) {
            var curLabel: String? = null
            var curCat: String? = null
            var curStart = dayStartMs
            fun emitStay(start: Long, end: Long, label: String, cat: String) {
                val dur = end - start
                if (cat == "outside" || dur < 10L * 60_000L) return
                items.add(
                    DayChronologyItem(
                        id = "place_${start}_${label}",
                        startMs = start,
                        endMs = end,
                        kind = ChronologyKind.PLACE,
                        title = label.lowercase(Locale.getDefault()),
                        subtitle = if (cat == "home") "дома" else "место",
                        durationMs = dur,
                        isPrivatePlace = cat != "home"
                    )
                )
            }
            for ((ts, meta) in zoneTransitions) {
                if (ts <= dayStartMs) {
                    curLabel = meta.label.ifBlank { meta.zoneId }
                    curCat = meta.category
                    curStart = dayStartMs
                    continue
                }
                if (curLabel != null && curCat != null && ts > curStart) {
                    emitStay(curStart, ts, curLabel, curCat)
                }
                curLabel = meta.label.ifBlank { meta.zoneId }
                curCat = meta.category
                curStart = ts
            }
            if (curLabel != null && curCat != null && effectiveEndMs > curStart) {
                emitStay(curStart, effectiveEndMs, curLabel, curCat)
            }
        }
        for (trip in geoOverview.trips) {
            if (trip.endMs < dayStartMs || trip.startMs >= dayEndMs) continue
            val distStr = if (trip.distM >= 1000) {
                String.format(Locale.US, "%.1f км", trip.distM / 1000.0)
            } else {
                "${trip.distM} м"
            }
            val sub = buildList {
                add(distStr)
                if (trip.steps > 0) add("${dev.kagami.telemetry.ui.components.TelemetryFormatters.formatCount(trip.steps)} шагов")
            }.joinToString(" · ")
            items.add(
                DayChronologyItem(
                    id = "trip_${trip.startMs}",
                    startMs = trip.startMs,
                    endMs = trip.endMs,
                    kind = ChronologyKind.TRIP,
                    title = "${trip.fromLabel} → ${trip.toLabel}".lowercase(Locale.getDefault()),
                    subtitle = sub,
                    durationMs = trip.durMs,
                    isPrivatePlace = true
                )
            )
        }

        // 3. Charging sessions (>= 5 min)
        for (chg in dayCharging.sessions) {
            if (chg.durationMs < 5L * 60_000L) continue
            val sub = buildList {
                add("${chg.startPct}% → ${chg.endPct}%")
                chg.avgWatts?.let { w -> if (w >= 1f) add(String.format(Locale.US, "%.0f Вт", w)) }
                chg.peakTempC?.let { t -> add(String.format(Locale.US, "%.0f°C", t)) }
            }.joinToString(" · ")
            items.add(
                DayChronologyItem(
                    id = "chg_${chg.startMs}",
                    startMs = chg.startMs,
                    endMs = chg.endMs,
                    kind = ChronologyKind.CHARGING,
                    title = "зарядка",
                    subtitle = sub,
                    durationMs = chg.durationMs
                )
            )
        }

        // 4. Merged significant app focus sessions (>= 12 min, gap <= 3 min)
        data class AppBlock(val pkg: String, val startMs: Long, var endMs: Long, var activeMs: Long)
        val appBlocks = ArrayList<AppBlock>()
        for (row in effectiveDayRows) {
            if (row.kind != EventKind.ACTIVITY_PAUSED) continue
            val dur = row.valInt ?: 0L
            val pkg = row.pkgName ?: continue
            if (dur < 10_000L || dev.kagami.telemetry.collector.UsageEventsCollector.isSystemNoisePackage(pkg)) continue
            val segStart = (row.tsMs - dur).coerceAtLeast(dayStartMs)
            val segEnd = row.tsMs.coerceAtMost(dayEndMs)
            if (segEnd <= segStart) continue
            val prev = appBlocks.lastOrNull()
            if (prev != null && prev.pkg == pkg && segStart - prev.endMs <= 3L * 60_000L) {
                prev.endMs = maxOf(prev.endMs, segEnd)
                prev.activeMs += dur
            } else {
                appBlocks.add(AppBlock(pkg, segStart, segEnd, dur))
            }
        }
        for (b in appBlocks) {
            if (b.activeMs < 12L * 60_000L) continue
            val lbl = pkgLabels[b.pkg] ?: b.pkg.substringAfterLast('.')
            items.add(
                DayChronologyItem(
                    id = "app_${b.startMs}_${b.pkg}",
                    startMs = b.startMs,
                    endMs = b.endMs,
                    kind = ChronologyKind.APP_FOCUS,
                    title = lbl,
                    subtitle = "фокус-сессия",
                    durationMs = b.activeMs,
                    pkgName = b.pkg
                )
            )
        }

        // 5. Merged music listening streaks (>= 5 min or >= 2 tracks, gap <= 8 min)
        data class MusicStreak(
            val startMs: Long,
            var endMs: Long,
            var playedMs: Long,
            var tracksCount: Int,
            var topTrackMs: Long,
            var topArtist: String?,
            var topTitle: String?,
            var topPkg: String?
        )
        val musicStreaks = ArrayList<MusicStreak>()
        for (row in effectiveDayRows) {
            if (row.kind != EventKind.MEDIA_SESSION) continue
            if (row.tsMs !in dayStartMs until dayEndMs) continue
            val played = (row.valInt ?: 0L).coerceAtLeast(0L)
            if (played < 15_000L) continue
            val meta = MediaSessionAccumulator.parseMeta(row.metaJson)
            if (MediaNoiseFilter.isNonMusicVoiceOrCall(row.pkgName, meta?.artist, meta?.title, meta?.album)) continue
            if (MediaContentClassifier.isVideo(
                    pkgName = row.pkgName,
                    artist = meta?.artist,
                    title = meta?.title,
                    album = meta?.album,
                    trackDurMs = meta?.trackDurMs,
                    appLabel = null
                )
            ) continue
            val segStart = (row.tsMs - played).coerceAtLeast(dayStartMs)
            val segEnd = row.tsMs
            val prev = musicStreaks.lastOrNull()
            if (prev != null && segStart - prev.endMs <= 8L * 60_000L) {
                prev.endMs = maxOf(prev.endMs, segEnd)
                prev.playedMs += played
                prev.tracksCount++
                if (played > prev.topTrackMs) {
                    prev.topTrackMs = played
                    prev.topArtist = meta?.artist
                    prev.topTitle = meta?.title
                    prev.topPkg = row.pkgName
                }
            } else {
                musicStreaks.add(
                    MusicStreak(
                        startMs = segStart,
                        endMs = segEnd,
                        playedMs = played,
                        tracksCount = 1,
                        topTrackMs = played,
                        topArtist = meta?.artist,
                        topTitle = meta?.title,
                        topPkg = row.pkgName
                    )
                )
            }
        }
        for (ms in musicStreaks) {
            if (ms.playedMs < 5L * 60_000L && ms.tracksCount < 2) continue
            val topLabel = listOfNotNull(
                ms.topArtist?.takeIf { it.isNotBlank() },
                ms.topTitle?.takeIf { it.isNotBlank() }
            ).joinToString(" — ").lowercase(Locale.getDefault()).ifBlank { null }
            items.add(
                DayChronologyItem(
                    id = "music_${ms.startMs}",
                    startMs = ms.startMs,
                    endMs = ms.endMs,
                    kind = ChronologyKind.MUSIC,
                    title = if (ms.tracksCount == 1 && topLabel != null) topLabel else "музыка · ${ms.tracksCount} тр.",
                    subtitle = if (ms.tracksCount > 1) topLabel else null,
                    durationMs = ms.playedMs,
                    pkgName = ms.topPkg,
                    artist = ms.topArtist,
                    trackTitle = ms.topTitle
                )
            )
        }

        return items.sortedBy { it.startMs }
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

private data class ExternalContextBundle(
    val pcPayload: dev.kagami.telemetry.sync.PcActivityPayloadDto?,
    val geoBundle: GeoHomeBundle,
    val dailyTrafficMap: Map<String, DailyNetworkTraffic>,
    val chargingLookbackRows: List<DayTimelineEventRow>
)
