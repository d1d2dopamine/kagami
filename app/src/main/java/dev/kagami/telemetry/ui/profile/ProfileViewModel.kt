package dev.kagami.telemetry.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.kagami.telemetry.data.db.KagamiDatabase
import dev.kagami.telemetry.data.music.ListeningStore
import dev.kagami.telemetry.data.music.SOURCE_NO_VIDEO
import dev.kagami.telemetry.data.profile.ProfileInsightsEngine
import dev.kagami.telemetry.data.profile.ProfilePortrait
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.data.repo.WeekOverviewSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.ZoneId

data class ProfileUiState(
    val portrait: ProfilePortrait? = null,
    val weekOverview: WeekOverviewSnapshot? = null
)

class ProfileViewModel(
    database: KagamiDatabase,
    repository: TelemetryRepository,
    listeningStore: ListeningStore
) : ViewModel() {

    private val today = LocalDate.now()
    private val zone = ZoneId.systemDefault()
    private val fromDayKey = today.minusDays(29).toString()
    private val toDayKey = today.toString()
    private val hourlyFromMs = today.minusDays(13).atStartOfDay(zone).toInstant().toEpochMilli()
    private val hourlyToMs = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    val uiState: StateFlow<ProfileUiState> = combine(
        database.summaryDao().observeDailyRange(fromDayKey, toDayKey),
        database.summaryDao().observeHourlyRange(hourlyFromMs, hourlyToMs),
        listeningStore.observe(today, 0, flowOf(SOURCE_NO_VIDEO)),
        repository.observeWeekOverview(today, zone)
    ) { dailies, hourlies, musicLib, week ->
        val portrait = ProfileInsightsEngine.build(
            dailies = dailies,
            hourlies = hourlies,
            musicLibrary = musicLib,
            zoneId = zone
        )
        ProfileUiState(
            portrait = portrait,
            weekOverview = week
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ProfileUiState()
    )

    class Factory(
        private val database: KagamiDatabase,
        private val repository: TelemetryRepository,
        private val listeningStore: ListeningStore
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ProfileViewModel(database, repository, listeningStore) as T
        }
    }
}
