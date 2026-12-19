package dev.kagami.telemetry.ui.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.kagami.telemetry.collector.BaselineComparison
import dev.kagami.telemetry.collector.DailyScrollSummary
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
import dev.kagami.telemetry.data.prefs.KagamiPrefsStore
import dev.kagami.telemetry.data.repo.DaySummarySnapshot
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.data.repo.WeekOverviewSnapshot
import dev.kagami.telemetry.diagnostics.PermissionAudit
import dev.kagami.telemetry.diagnostics.PermissionInspector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

enum class HomePeriodMode {
    DAY,
    WEEK
}

data class HomeUiState(
    val periodMode: HomePeriodMode = HomePeriodMode.DAY,
    val selectedDate: LocalDate = LocalDate.now(),
    val isToday: Boolean = true,
    val daySummary: DaySummarySnapshot? = null,
    val baseline: BaselineComparison? = null,
    val weekOverview: WeekOverviewSnapshot? = null,
    val dayScrollSummary: DailyScrollSummary? = null,
    val weekScrollSummary: DailyScrollSummary? = null,
    val latestSnapshotMeta: DeviceSnapshotMeta? = null,
    val homePresence: HomePresenceSummary? = null,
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
    private val prefsStore: KagamiPrefsStore
) : ViewModel() {

    private val periodModeFlow = MutableStateFlow(HomePeriodMode.DAY)
    private val selectedDateFlow = MutableStateFlow(LocalDate.now())
    private val permissionsFlow = MutableStateFlow(PermissionInspector.audit(appContext))
    private val isSyncingFlow = MutableStateFlow(false)
    private val feedbackFlow = MutableStateFlow<String?>(null)

    private val dayDataFlow = selectedDateFlow.flatMapLatest { date ->
        repository.observeDaySummary(date)
    }

    private val baselineFlow = selectedDateFlow.flatMapLatest { date ->
        repository.observeBaselineComparison(date)
    }

    private val weekFlow = selectedDateFlow.flatMapLatest { date ->
        repository.observeWeekOverview(date)
    }

    private val telemetryBundleFlow = combine(
        dayDataFlow,
        baselineFlow,
        weekFlow,
        repository.observeSyncStates(),
        repository.observeAllPackages()
    ) { day, baseline, week, syncs, packages ->
        TelemetryBundle(day, baseline, week, syncs, packages)
    }

    private val chromeFlow = combine(
        periodModeFlow,
        selectedDateFlow,
        permissionsFlow,
        isSyncingFlow,
        feedbackFlow
    ) { mode, date, perms, syncing, feedback ->
        HomeChrome(mode, date, perms, syncing, feedback)
    }

    val uiState: StateFlow<HomeUiState> = combine(
        telemetryBundleFlow,
        chromeFlow,
        prefsStore.settings,
        MediaSessionLiveRegistry.state
    ) { bundle, chrome, settings, mediaLive ->
        val today = LocalDate.now()
        val isToday = chrome.date == today
        val summary = bundle.day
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
            mediaLive.activeSessions
                .filter { it.playedMsSoFar >= MediaSessionAccumulator.MIN_PLAYED_DURATION_MS }
                .map { s ->
                    DayTimelineEventRow(
                        tsMs = nowMs,
                        kind = EventKind.MEDIA_SESSION,
                        pkgId = null,
                        pkgName = s.packageName,
                        valInt = s.playedMsSoFar,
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
        val weekScroll = if (chrome.periodMode == HomePeriodMode.WEEK &&
            (settings.scrollTrackingEnabled || settings.mediaTrackingEnabled)
        ) {
            val zone = ZoneId.systemDefault()
            val endDate = bundle.week.endDate
            val byDate = bundle.week.weekRows.groupBy { java.time.Instant.ofEpochMilli(it.tsMs).atZone(zone).toLocalDate() }
            val perDay = (6L downTo 0L).map { offset ->
                val d = endDate.minusDays(offset)
                val dStart = d.atStartOfDay(zone).toInstant().toEpochMilli()
                val dEnd = d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                val baseRows = byDate[d].orEmpty()
                val dRows = if (d == today && liveRows.isNotEmpty()) baseRows + liveRows else baseRows
                ScrollBehaviorAnalyzer.analyzeDay(
                    dayRows = dRows,
                    dayStartMs = dStart,
                    dayEndMs = dEnd,
                    watchlistPackages = activeWatchlist,
                    longSessionThresholdMin = settings.scrollLongSessionThresholdMin,
                    mediaTrackingEnabled = settings.mediaTrackingEnabled,
                    packageLabels = pkgLabels,
                    mediaVerifiedSinceMs = settings.mediaTrackingVerifiedSinceMs
                )
            }
            ScrollBehaviorAnalyzer.combineDays(perDay)
        } else {
            null
        }
        HomeUiState(
            periodMode = chrome.periodMode,
            selectedDate = chrome.date,
            isToday = isToday,
            daySummary = summary,
            baseline = bundle.baseline,
            weekOverview = bundle.week,
            dayScrollSummary = dayScroll,
            weekScrollSummary = weekScroll,
            latestSnapshotMeta = DeviceSnapshotCollector.parseMeta(summary.latestDeviceSnapshot?.metaJson),
            homePresence = homePresence,
            syncStates = bundle.syncs,
            permissions = chrome.permissions,
            isSyncing = chrome.isSyncing,
            lastFeedback = chrome.lastFeedback
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = HomeUiState()
    )

    fun setPeriodMode(mode: HomePeriodMode) {
        periodModeFlow.value = mode
    }

    fun selectDateAndShowDay(date: LocalDate) {
        val capped = if (date.isAfter(LocalDate.now())) LocalDate.now() else date
        selectedDateFlow.value = capped
        periodModeFlow.value = HomePeriodMode.DAY
    }

    fun previousDay() {
        selectedDateFlow.value = selectedDateFlow.value.minusDays(1)
    }

    fun nextDay() {
        val next = selectedDateFlow.value.plusDays(1)
        if (!next.isAfter(LocalDate.now())) {
            selectedDateFlow.value = next
        }
    }

    fun refreshLocalState() {
        viewModelScope.launch {
            permissionsFlow.value = withContext(Dispatchers.IO) {
                PermissionInspector.audit(appContext)
            }
        }
    }

    fun collectNow() {
        if (isSyncingFlow.value) return
        viewModelScope.launch {
            isSyncingFlow.value = true
            feedbackFlow.value = null
            runCatching {
                val report = syncCoordinator.runFullSync()
                permissionsFlow.value = PermissionInspector.audit(appContext)
                if (report.usageResult.status == "no_permission") {
                    feedbackFlow.value = "нет доступа к статистике"
                } else {
                    feedbackFlow.value = null
                }
            }.onFailure { err ->
                feedbackFlow.value = "ошибка сбора: ${err.message ?: err::class.java.simpleName}"
            }
            isSyncingFlow.value = false
        }
    }

    fun maybeAutoCatchUp() {
        viewModelScope.launch {
            val perms = PermissionInspector.audit(appContext)
            permissionsFlow.value = perms
            if (!perms.usageStatsGranted) return@launch
            val lastRun = withContext(Dispatchers.IO) {
                repository.getSyncState(SyncSource.USAGE_EVENTS)?.lastRunTsMs ?: 0L
            }
            if (System.currentTimeMillis() - lastRun > 2L * 60L * 1000L) {
                collectNow()
            }
        }
    }

    fun saveMoodTag(energy: Int?, anxiety: Int?, focus: Int?, tags: List<String>, note: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.addMoodTag(energy, anxiety, focus, tags, note)
        }
    }

    class Factory(
        private val context: Context,
        private val repository: TelemetryRepository,
        private val coordinator: TelemetrySyncCoordinator,
        private val prefsStore: KagamiPrefsStore
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(context.applicationContext, repository, coordinator, prefsStore) as T
        }
    }
}

private data class TelemetryBundle(
    val day: DaySummarySnapshot,
    val baseline: BaselineComparison?,
    val week: WeekOverviewSnapshot,
    val syncs: List<SyncStateEntity>,
    val packages: List<PackageEntity>
)

private data class HomeChrome(
    val periodMode: HomePeriodMode,
    val date: LocalDate,
    val permissions: PermissionAudit,
    val isSyncing: Boolean,
    val lastFeedback: String?
)
