package dev.kagami.telemetry.ui.music

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.kagami.telemetry.data.music.LibraryArtist
import dev.kagami.telemetry.data.music.LibraryTrack
import dev.kagami.telemetry.data.music.ListeningLibrary
import dev.kagami.telemetry.data.music.ListeningStore
import dev.kagami.telemetry.data.music.SOURCE_ALL
import dev.kagami.telemetry.data.music.TrackOrder
import dev.kagami.telemetry.data.music.rankArtists
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

data class MusicUiState(
    val endDay: LocalDate = LocalDate.now(),
    val days: Int = 0,
    val source: String = SOURCE_ALL,
    val order: TrackOrder = TrackOrder.TIME,
    val query: String = "",
    val likedOnly: Boolean = false,
    val library: ListeningLibrary? = null,
    val tracks: List<LibraryTrack> = emptyList(),
    val artists: List<LibraryArtist> = emptyList(),
    val isInitialLoading: Boolean = true
)

private data class MusicPeriodRequest(
    val endDay: LocalDate,
    val days: Int,
    val retry: Int
)

private data class MusicFilterState(
    val order: TrackOrder,
    val query: String,
    val likedOnly: Boolean
)

/**
 * Activity-scoped ViewModel for the Music tab so switching tabs NEVER drops the loaded
 * [ListeningLibrary] or flashes an empty loading screen.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MusicViewModel(
    private val store: ListeningStore
) : ViewModel() {

    private val endDayFlow = MutableStateFlow(LocalDate.now())
    private val daysFlow = MutableStateFlow(0)
    private val retryFlow = MutableStateFlow(0)
    private val sourceFlow = MutableStateFlow(SOURCE_ALL)
    private val orderFlow = MutableStateFlow(TrackOrder.TIME)
    private val queryFlow = MutableStateFlow("")
    private val likedOnlyFlow = MutableStateFlow(false)

    private var warmUpJob: Job? = null

    private val periodFlow = combine(endDayFlow, daysFlow, retryFlow) { endDay, days, retry ->
        MusicPeriodRequest(endDay, days, retry)
    }

    private val libraryFlow = periodFlow.flatMapLatest { req ->
        store.observe(req.endDay, req.days, sourceFlow)
    }

    private val filterFlow = combine(orderFlow, queryFlow, likedOnlyFlow) { order, query, liked ->
        MusicFilterState(order, query, liked)
    }

    val uiState: StateFlow<MusicUiState> = combine(
        periodFlow,
        sourceFlow,
        filterFlow,
        libraryFlow
    ) { period, source, filter, lib ->
        val rows = lib.select(filter.order, filter.query, filter.likedOnly)
        val rankedArtists = rankArtists(rows, filter.order)
        MusicUiState(
            endDay = period.endDay,
            days = period.days,
            source = source,
            order = filter.order,
            query = filter.query,
            likedOnly = filter.likedOnly,
            library = lib,
            tracks = rows,
            artists = rankedArtists,
            isInitialLoading = false
        )
    }
        .flowOn(Dispatchers.Default)
        .scan(MusicUiState()) { prev, next ->
            // Never regress back to blank once we have a real library snapshot.
            if (next.library == null && prev.library != null) prev else next
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(120_000L),
            initialValue = MusicUiState()
        )

    /**
     * Triggers a single lightweight background subscription so the Music library is
     * already warm in RAM before the user taps the Music tab for the first time.
     */
    fun warmUp() {
        if (warmUpJob != null) return
        warmUpJob = viewModelScope.launch {
            uiState.collect { /* keeps WhileSubscribed upstream warm */ }
        }
    }

    fun openPeriod(days: Int, endDay: LocalDate = LocalDate.now()) {
        endDayFlow.value = endDay
        daysFlow.value = days
    }

    fun selectPeriodEnd(date: LocalDate) {
        endDayFlow.value = date
    }

    fun setDays(days: Int) {
        if (daysFlow.value == 0 && days > 0) {
            endDayFlow.value = LocalDate.now()
        }
        daysFlow.value = days
    }

    fun setSource(source: String) {
        sourceFlow.value = source
    }

    fun setOrder(order: TrackOrder) {
        orderFlow.value = order
    }

    fun setQuery(query: String) {
        queryFlow.value = query
    }

    fun setLikedOnly(liked: Boolean) {
        likedOnlyFlow.value = liked
    }

    fun retry() {
        retryFlow.value += 1
    }

    class Factory(
        private val store: ListeningStore
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MusicViewModel(store) as T
        }
    }
}
