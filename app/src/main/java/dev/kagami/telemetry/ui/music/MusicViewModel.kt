package dev.kagami.telemetry.ui.music

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.kagami.telemetry.collector.MediaContentKind
import dev.kagami.telemetry.data.music.LibraryArtist
import dev.kagami.telemetry.data.music.LibraryTrack
import dev.kagami.telemetry.data.music.ListeningLibrary
import dev.kagami.telemetry.data.music.ListeningStore
import dev.kagami.telemetry.data.music.SOURCE_NO_VIDEO
import dev.kagami.telemetry.data.music.SOURCE_VIDEO
import dev.kagami.telemetry.data.music.TrackOrder
import dev.kagami.telemetry.data.music.rankArtists
import dev.kagami.telemetry.data.music.rankVideoSources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

enum class MediaSection { MUSIC, VIDEO }

enum class MediaTab { RECENT, TOP, VIDEO }

enum class MediaTopCategory { TRACKS, ARTISTS, VIDEOS }

data class MusicUiState(
    val tab: MediaTab = MediaTab.RECENT,
    val topCategory: MediaTopCategory = MediaTopCategory.TRACKS,
    val section: MediaSection = MediaSection.MUSIC,
    val endDay: LocalDate = LocalDate.now(),
    val days: Int = 0,
    val source: String = SOURCE_NO_VIDEO,
    val order: TrackOrder = TrackOrder.RECENT,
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

private data class MusicModeState(
    val tab: MediaTab,
    val topCategory: MediaTopCategory,
    val section: MediaSection
)

private data class MusicFilterState(
    val mode: MusicModeState,
    val order: TrackOrder,
    val query: String,
    val likedOnly: Boolean
)

/**
 * Activity-scoped ViewModel for the Media tab (Recent Music, Top Rankings, Video) so switching
 * tabs NEVER drops the loaded [ListeningLibrary] or flashes an empty loading screen.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MusicViewModel(
    private val store: ListeningStore
) : ViewModel() {

    private val tabFlow = MutableStateFlow(MediaTab.RECENT)
    private val topCategoryFlow = MutableStateFlow(MediaTopCategory.TRACKS)
    private val sectionFlow = MutableStateFlow(MediaSection.MUSIC)
    private val endDayFlow = MutableStateFlow(LocalDate.now())
    private val daysFlow = MutableStateFlow(0)
    private val retryFlow = MutableStateFlow(0)
    private val sourceFlow = MutableStateFlow(SOURCE_NO_VIDEO)
    private val orderFlow = MutableStateFlow(TrackOrder.RECENT)
    private val queryFlow = MutableStateFlow("")
    private val likedOnlyFlow = MutableStateFlow(false)

    private var warmUpJob: Job? = null

    private val periodFlow = combine(endDayFlow, daysFlow, retryFlow) { endDay, days, retry ->
        MusicPeriodRequest(endDay, days, retry)
    }

    private val contentKindFlow = sectionFlow.map { section ->
        if (section == MediaSection.VIDEO) MediaContentKind.VIDEO else MediaContentKind.MUSIC
    }

    private val libraryFlow = periodFlow.flatMapLatest { req ->
        store.observe(req.endDay, req.days, sourceFlow, contentKindFlow)
    }

    private val modeFlow = combine(tabFlow, topCategoryFlow, sectionFlow) { tab, topCategory, section ->
        MusicModeState(tab, topCategory, section)
    }

    private val filterFlow = combine(modeFlow, orderFlow, queryFlow, likedOnlyFlow) { mode, order, query, liked ->
        MusicFilterState(mode, order, query, liked)
    }

    val uiState: StateFlow<MusicUiState> = combine(
        periodFlow,
        sourceFlow,
        filterFlow,
        libraryFlow
    ) { period, source, filter, lib ->
        val isVideo = filter.mode.section == MediaSection.VIDEO
        val effectiveLikedOnly = !isVideo && filter.likedOnly
        val effectiveOrder = if (filter.mode.tab == MediaTab.TOP && filter.order == TrackOrder.RECENT) {
            TrackOrder.TIME
        } else {
            filter.order
        }
        val rows = lib.select(effectiveOrder, filter.query, effectiveLikedOnly)
        val rankedGroups = if (isVideo) {
            rankVideoSources(rows, effectiveOrder)
        } else {
            rankArtists(rows, effectiveOrder)
        }
        MusicUiState(
            tab = filter.mode.tab,
            topCategory = filter.mode.topCategory,
            section = filter.mode.section,
            endDay = period.endDay,
            days = period.days,
            source = source,
            order = effectiveOrder,
            query = filter.query,
            likedOnly = effectiveLikedOnly,
            library = lib,
            tracks = rows,
            artists = rankedGroups,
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
     * Triggers a single lightweight background subscription so the Media library is
     * already warm in RAM before the user taps the Media tab for the first time.
     */
    fun warmUp() {
        if (warmUpJob != null) return
        warmUpJob = viewModelScope.launch {
            uiState.collect { /* keeps WhileSubscribed upstream warm */ }
        }
    }

    fun setTab(tab: MediaTab) {
        val prevSection = sectionFlow.value
        val nextSection = when (tab) {
            MediaTab.RECENT -> MediaSection.MUSIC
            MediaTab.VIDEO -> MediaSection.VIDEO
            MediaTab.TOP -> if (topCategoryFlow.value == MediaTopCategory.VIDEOS) MediaSection.VIDEO else MediaSection.MUSIC
        }
        tabFlow.value = tab
        if (prevSection != nextSection) {
            queryFlow.value = ""
            sectionFlow.value = nextSection
            sourceFlow.value = if (nextSection == MediaSection.VIDEO) SOURCE_VIDEO else SOURCE_NO_VIDEO
        }
        if (nextSection == MediaSection.VIDEO) {
            likedOnlyFlow.value = false
        }
        when (tab) {
            MediaTab.RECENT, MediaTab.VIDEO -> orderFlow.value = TrackOrder.RECENT
            MediaTab.TOP -> if (orderFlow.value == TrackOrder.RECENT) orderFlow.value = TrackOrder.TIME
        }
    }

    fun setTopCategory(category: MediaTopCategory) {
        if (topCategoryFlow.value == category && tabFlow.value == MediaTab.TOP) return
        topCategoryFlow.value = category
        if (tabFlow.value != MediaTab.TOP) return
        val prevSection = sectionFlow.value
        val nextSection = if (category == MediaTopCategory.VIDEOS) MediaSection.VIDEO else MediaSection.MUSIC
        if (prevSection != nextSection) {
            queryFlow.value = ""
            sectionFlow.value = nextSection
            sourceFlow.value = if (nextSection == MediaSection.VIDEO) SOURCE_VIDEO else SOURCE_NO_VIDEO
        }
        if (nextSection == MediaSection.VIDEO) {
            likedOnlyFlow.value = false
        }
    }

    fun setSection(section: MediaSection) {
        if (sectionFlow.value == section) return
        sectionFlow.value = section
        sourceFlow.value = if (section == MediaSection.VIDEO) SOURCE_VIDEO else SOURCE_NO_VIDEO
        if (section == MediaSection.VIDEO) {
            likedOnlyFlow.value = false
        }
    }

    fun openPeriod(
        days: Int,
        endDay: LocalDate = LocalDate.now(),
        section: MediaSection = MediaSection.MUSIC
    ) {
        endDayFlow.value = endDay
        daysFlow.value = days
        tabFlow.value = if (section == MediaSection.VIDEO) MediaTab.VIDEO else MediaTab.RECENT
        sectionFlow.value = section
        sourceFlow.value = if (section == MediaSection.VIDEO) SOURCE_VIDEO else SOURCE_NO_VIDEO
        orderFlow.value = TrackOrder.RECENT
        queryFlow.value = ""
        likedOnlyFlow.value = false
    }

    private var currentDay = LocalDate.now()

    fun refreshDate(today: LocalDate) {
        if (today != currentDay) {
            if (endDayFlow.value == currentDay) endDayFlow.value = today
            currentDay = today
        }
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
