package dev.kagami.telemetry.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.kagami.telemetry.collector.AttentionMetricsAnalyzer
import dev.kagami.telemetry.collector.AttentionSensorySummary
import dev.kagami.telemetry.data.db.KagamiDatabase
import dev.kagami.telemetry.data.music.FavoriteTracksStore
import dev.kagami.telemetry.data.music.ListeningStore
import dev.kagami.telemetry.data.music.SOURCE_NO_VIDEO
import dev.kagami.telemetry.data.prefs.KagamiPrefsStore
import dev.kagami.telemetry.data.profile.KagamiBadge
import dev.kagami.telemetry.data.profile.KagamiBadgeEngine
import dev.kagami.telemetry.data.profile.ProfileInsightsEngine
import dev.kagami.telemetry.data.profile.ProfilePortrait
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.data.repo.WeekOverviewSnapshot
import dev.kagami.telemetry.geo.GeoDayAnalytics
import dev.kagami.telemetry.geo.GeoDayOverview
import dev.kagami.telemetry.geo.GeoTripTrackStore
import dev.kagami.telemetry.geo.GeoZone
import dev.kagami.telemetry.geo.GeoZoneStore
import dev.kagami.telemetry.sync.DualScreenAnalyzer
import dev.kagami.telemetry.sync.PcActivityStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

data class ProfileUiState(
    val range: ProfileRange? = null,
    val portrait: ProfilePortrait? = null,
    val weekAttentionSensory: AttentionSensorySummary = AttentionSensorySummary(),
    val weekOverview: WeekOverviewSnapshot? = null,
    val badges: List<KagamiBadge> = emptyList(),
    val avgMusicVolumePct: Int? = null,
    val peakMusicVolumePct: Int? = null,
    val weekGeoOverview: GeoDayOverview = GeoDayOverview(),
    val geoZones: List<GeoZone> = emptyList(),
    val geoTrackingEnabled: Boolean = false
)

class ProfileViewModel(
    database: KagamiDatabase,
    repository: TelemetryRepository,
    listeningStore: ListeningStore,
    favoriteTracksStore: FavoriteTracksStore,
    pcActivityStore: PcActivityStore,
    prefsStore: KagamiPrefsStore,
    geoZoneStore: GeoZoneStore,
    geoTripTrackStore: GeoTripTrackStore
) : ViewModel() {

    private val calendarDay = MutableStateFlow(LocalDate.now())
    private val period = MutableStateFlow(7)
    fun selectPeriod(days:Int) { if(days in listOf(7,30,90)) period.value=days }
    private val zone = ZoneId.systemDefault()

    fun refreshDate(today: LocalDate) {
        calendarDay.value = today
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val baseFlow = calendarDay.flatMapLatest { today ->
        val fromDayKey = today.minusDays(179).toString()
        val toDayKey = today.toString()
        val hourlyFromMs = today.minusDays(89).atStartOfDay(zone).toInstant().toEpochMilli()
        val hourlyToMs = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

        combine(
            database.summaryDao().observeDailyRange(fromDayKey, toDayKey),
            database.summaryDao().observeHourlyRange(hourlyFromMs, hourlyToMs),
            listeningStore.observe(today, 0, flowOf(SOURCE_NO_VIDEO)),
            repository.observeWeekOverview(today, zone)
        ) { dailies, hourlies, musicLib, week ->
            ProfileBaseBundle(today, dailies, hourlies, musicLib, week)
        }
    }

    private val geoExtraFlow = combine(
        prefsStore.settings,
        geoZoneStore.zones,
        geoTripTrackStore.trips
    ) { settings, zones, trips ->
        Triple(settings.geoTrackingEnabled, zones, trips)
    }

    private val ranged = combine(baseFlow,period) { base, days ->
        base to profileRange(days,base.today,zone,base.dailies,base.hourlies,base.musicLib)
    }

    val uiState: StateFlow<ProfileUiState> = combine(
        ranged,
        favoriteTracksStore.importedTracks,
        pcActivityStore.payload,
        geoExtraFlow
    ) { (base,range), imported, pcPayload, (geoEnabled, zones, trips) ->
        val portrait = ProfileInsightsEngine.build(
            dailies = base.dailies.filter { it.dayKey>=base.today.minusDays(29).toString() },
            hourlies = base.hourlies.filter { it.hourStartMs>=base.today.minusDays(13).atStartOfDay(zone).toInstant().toEpochMilli() },
            musicLibrary = base.musicLib,
            zoneId = zone
        )

        var maxOverlapMs = 0L
        if (pcPayload != null && pcPayload.days.isNotEmpty()) {
            val rowsByDate = base.week.weekRows.groupBy {
                java.time.Instant.ofEpochMilli(it.tsMs).atZone(zone).toLocalDate()
            }
            for ((dayKey, pcDay) in pcPayload.days) {
                val d = runCatching { LocalDate.parse(dayKey) }.getOrNull() ?: continue
                val rows = rowsByDate[d].orEmpty()
                if (rows.isEmpty()) continue
                val dStart = d.atStartOfDay(zone).toInstant().toEpochMilli()
                val dEnd = d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                val split = DualScreenAnalyzer.computeDaySplit(rows, pcDay, dStart, dEnd)
                if (split != null && split.overlapMs > maxOverlapMs) {
                    maxOverlapMs = split.overlapMs
                }
            }
        }

        val badges = KagamiBadgeEngine.evaluate(
            portrait = portrait,
            musicLibrary = base.musicLib,
            importedPlaylistCount = imported.size,
            pcPayload = pcPayload,
            maxDailyOverlapMs = maxOverlapMs
        )

        val tracks = base.musicLib.tracks
        val avgVol = tracks.mapNotNull { it.avgVolumePct }.takeIf { it.isNotEmpty() }?.average()?.toInt()
        val peakVol = tracks.mapNotNull { it.peakVolumePct }.maxOrNull()

        val weekGeoOverview = if (geoEnabled) {
            GeoDayAnalytics.buildOverview(
                rows = base.week.weekRows,
                rangeStartMs = base.week.weekStartMs,
                rangeEndMs = base.week.weekEndMs,
                allStoredTrips = trips
            )
        } else {
            GeoDayOverview()
        }

        val weekAttentionSensory = AttentionMetricsAnalyzer.analyze(
            rows = base.week.weekRows,
            rangeStartMs = base.week.weekStartMs,
            rangeEndMs = base.week.weekEndMs,
            zoneId = zone
        )

        ProfileUiState(
            range = range,
            portrait = range.portrait,
            weekAttentionSensory = weekAttentionSensory,
            weekOverview = base.week,
            badges = badges,
            avgMusicVolumePct = avgVol,
            peakMusicVolumePct = peakVol,
            weekGeoOverview = weekGeoOverview,
            geoZones = zones,
            geoTrackingEnabled = geoEnabled
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(120_000L),
        initialValue = ProfileUiState()
    )

    private var warmUpJob: Job? = null

    fun warmUp() {
        if (warmUpJob != null) return
        warmUpJob = viewModelScope.launch {
            uiState.collect { /* pre-warms profile state before tab switch */ }
        }
    }

    class Factory(
        private val database: KagamiDatabase,
        private val repository: TelemetryRepository,
        private val listeningStore: ListeningStore,
        private val favoriteTracksStore: FavoriteTracksStore,
        private val pcActivityStore: PcActivityStore,
        private val prefsStore: KagamiPrefsStore,
        private val geoZoneStore: GeoZoneStore,
        private val geoTripTrackStore: GeoTripTrackStore
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ProfileViewModel(
                database,
                repository,
                listeningStore,
                favoriteTracksStore,
                pcActivityStore,
                prefsStore,
                geoZoneStore,
                geoTripTrackStore
            ) as T
        }
    }
}

private data class ProfileBaseBundle(
    val today: LocalDate,
    val dailies: List<dev.kagami.telemetry.data.db.DailySummaryEntity>,
    val hourlies: List<dev.kagami.telemetry.data.db.HourlySummaryEntity>,
    val musicLib: dev.kagami.telemetry.data.music.ListeningLibrary,
    val week: WeekOverviewSnapshot
)
