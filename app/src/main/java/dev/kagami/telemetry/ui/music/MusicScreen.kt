package dev.kagami.telemetry.ui.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.collector.ActiveMediaSessionInfo
import dev.kagami.telemetry.collector.MediaSessionLiveState
import dev.kagami.telemetry.data.music.*
import dev.kagami.telemetry.ui.components.*
import dev.kagami.telemetry.ui.theme.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ru = Locale.forLanguageTag("ru")
private val shortDate = DateTimeFormatter.ofPattern("d MMM", ru)
private val playlistDate = DateTimeFormatter.ofPattern("d MMM yyyy", ru)
private val eventDate = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", ru)

internal fun formatPlaylistAddedLabel(
    liked: Boolean,
    addedAtMs: Long?,
    approximate: Boolean,
    zone: ZoneId = ZoneId.systemDefault()
): String {
    if (!liked) return "не в плейлисте"
    if (addedAtMs == null || addedAtMs <= 0L) {
        return "дата добавления в плейлист неизвестна"
    }
    val dateStr = Instant.ofEpochMilli(addedAtMs).atZone(zone).format(playlistDate)
    return if (approximate) {
        "в плейлисте с ~$dateStr"
    } else {
        "в плейлисте с $dateStr"
    }
}

internal fun formatPlaylistAddedShort(
    addedAtMs: Long?,
    approximate: Boolean,
    zone: ZoneId = ZoneId.systemDefault()
): String {
    if (addedAtMs == null || addedAtMs <= 0L) return "дата неизв."
    val dateStr = Instant.ofEpochMilli(addedAtMs).atZone(zone).format(playlistDate)
    return if (approximate) "~$dateStr" else dateStr
}

private fun number(n: Int, one: String, few: String, many: String): String {
    val word = when {
        n % 100 in 11..14 -> many
        n % 10 == 1 -> one
        n % 10 in 2..4 -> few
        else -> many
    }
    return "$n $word"
}

internal fun duration(ms: Long): String {
    val minutes = ms / 60_000
    val seconds = ms / 1000 % 60
    return when {
        minutes == 0L -> "$seconds с"
        minutes < 60 && seconds > 0L -> "$minutes м $seconds с"
        else -> TelemetryFormatters.formatDuration(ms)
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun MusicScreen(
    state: MusicUiState,
    onSelectTab: (MediaTab) -> Unit,
    onSelectTopCategory: (MediaTopCategory) -> Unit,
    onDays: (Int) -> Unit,
    onSelectPeriodEnd: (LocalDate) -> Unit,
    onSelectSource: (String) -> Unit,
    onSelectOrder: (TrackOrder) -> Unit,
    onQueryChange: (String) -> Unit,
    onToggleLikedOnly: (Boolean) -> Unit,
    onRetry: () -> Unit,
    tracking: Boolean,
    access: Boolean,
    live: MediaSessionLiveState,
    importedTracks: List<ImportedTrack>,
    importFeedback: String?,
    onImportPlaylist: () -> Unit,
    onClearImportedPlaylist: () -> Unit,
    onToggleFavorite: (artist: String?, title: String?) -> Unit,
    onEnable: () -> Unit,
    onBack: () -> Unit,
    isActiveTab: Boolean = true
) {
    val colors = LocalKagamiColors.current
    val type = MaterialTheme.typography
    val tab = state.tab
    val topCategory = state.topCategory
    val isTopMode = tab == MediaTab.TOP
    val section = state.section
    val isVideo = section == MediaSection.VIDEO
    val endDay = state.endDay
    val days = state.days
    val source = state.source
    val order = state.order
    val query = state.query
    val liked = state.likedOnly
    val library = state.library
    val tracks = state.tracks
    val artists = state.artists

    var periods by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf(false) }
    val playing = live.activeSessions.firstOrNull { tracking && access && !isVideo && it.isPlaying && !it.isVideo &&
        (days==0 || endDay==LocalDate.now()) && !liked && query.isBlank() && (source==SOURCE_NO_VIDEO || source==SOURCE_ALL || it.packageName==source) }
    val lastTrack = remember(tracks,playing?.packageName,playing?.title,playing?.artist) {
        if(playing==null) tracks.maxByOrNull { it.lastMs }
        else tracks.firstOrNull { it.packageName==playing.packageName && it.title==playing.title && it.artist==playing.artist }
    }
    var showArtists by rememberSaveable(section) { mutableStateOf(false) }
    val showingArtists = (isTopMode && topCategory == MediaTopCategory.ARTISTS) || (!isTopMode && showArtists)
    var showImportedList by rememberSaveable { mutableStateOf(false) }
    var artistKey by rememberSaveable(section) { mutableStateOf<String?>(null) }
    var selected by rememberSaveable(section) { mutableStateOf<String?>(null) }
    val list = key(tab, topCategory, section, endDay, days, showingArtists) { rememberLazyListState() }
    val artistList = key(section, artistKey) { rememberLazyListState() }
    val detail = selected?.let { id -> library?.tracks?.find { it.key == id } }
    val artist = artistKey?.let { id -> artists.find { it.key == id } }

    BackHandler(enabled = isActiveTab) {
        when {
            showImportedList -> showImportedList = false
            selected != null -> selected = null
            artistKey != null -> artistKey = null
            else -> onBack()
        }
    }
    if (showImportedList) {
        var confirmClear by remember { mutableStateOf(false) }
        if (confirmClear) {
            ConfirmRemoval(
                title = "Очистить список песен?",
                message = "Удалится импортированный список. История прослушиваний сохранится.",
                onCancel = { confirmClear = false },
                onConfirm = {
                    confirmClear = false
                    onClearImportedPlaylist()
                    showImportedList = false
                }
            )
        }
        ImportedPlaylistView(
            tracks = importedTracks,
            onImportMore = onImportPlaylist,
            onClear = { confirmClear = true },
            onBack = { showImportedList = false }
        )
        return
    }
    if (detail != null) {
        TrackHistory(
            track = detail,
            onToggleFavorite = { onToggleFavorite(detail.artist, detail.title) },
            onBack = { selected = null }
        )
        return
    }
    if (artist != null) {
        ArtistSongs(
            artist = artist,
            isVideo = isVideo,
            order = order,
            state = artistList,
            onToggleFavorite = onToggleFavorite,
            onBack = { artistKey = null },
            onTrack = { selected = it }
        )
        return
    }

    val sectionPlayers = remember(library, isVideo) {
        if (isVideo) library?.videoPlayers.orEmpty() else library?.musicPlayers.orEmpty()
    }
    val defaultSectionSource = if (isVideo) SOURCE_VIDEO else SOURCE_NO_VIDEO

    var showFilters by rememberSaveable { mutableStateOf(false) }
    var showStats by rememberSaveable(section) { mutableStateOf(false) }
    val defaultOrder = if (isTopMode) TrackOrder.TIME else TrackOrder.RECENT
    val hasFilters = (source != defaultSectionSource && source != SOURCE_ALL) || order != defaultOrder || liked
    val orderLabels = buildList {
        add(TrackOrder.TIME to "По длительности")
        add(TrackOrder.COUNT to if (isVideo) "По числу просмотров" else "По числу запусков")
        if (!isTopMode) add(TrackOrder.RECENT to "Сначала недавние")
        add(TrackOrder.LOUDEST to "По громкости")
    }
    if (showFilters && isActiveTab) {
        ModalBottomSheet(
            onDismissRequest = { showFilters = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.panel
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = KagamiSpace.edge)
                .navigationBarsPadding().padding(bottom = 16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Фильтры", Modifier.weight(1f), color = colors.ink, style = type.titleLarge)
                    KagamiTextAction("Сбросить", {
                        onSelectSource(defaultSectionSource)
                        onToggleLikedOnly(false)
                        onSelectOrder(defaultOrder)
                    }, color = colors.accent)
                }
                if (!isTopMode) {
                    KagamiTextAction(if (isVideo) "По источникам" else "По исполнителям", { showArtists = true; showFilters = false })
                }
                PlayerPicker(players = sectionPlayers, source = source, isVideo = isVideo, select = onSelectSource)
                if (!isVideo) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onToggleLikedOnly(!liked) },
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Только любимые", Modifier.weight(1f), color = colors.ink)
                        KagamiGlyphIcon(if (liked) KagamiGlyph.HEART_FILLED else KagamiGlyph.HEART_OUTLINE,
                            if (liked) colors.accent else colors.muted, size = 22.dp,
                            contentDescription = if (liked) "Включено" else "Выключено")
                    }
                }
                KagamiListDivider(verticalPadding = 12.dp)
                Text("Сортировка", color = colors.muted, style = type.bodyMedium)
                orderLabels.forEach { (value, label) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onSelectOrder(value) },
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f), color = if (order == value) colors.accent else colors.ink)
                        if (order == value) KagamiGlyphIcon(KagamiGlyph.CHECK, colors.accent, contentDescription = "Выбрано")
                    }
                }
                Spacer(Modifier.height(12.dp))
                KagamiPrimaryButton("Готово", { showFilters = false }, modifier = Modifier.fillMaxWidth())
            }
        }
    }

    if (showStats && library != null && isActiveTab) {
        ModalBottomSheet(
            onDismissRequest = { showStats = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.panel
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = KagamiSpace.edge).navigationBarsPadding().padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (isVideo) "Время просмотра" else "Время прослушивания", color = colors.muted)
                Text(duration(library.totalMs), style = type.displaySmall, color = colors.ink)
                val counts = if (isVideo) "${library.tracks.size} видео"
                    else number(library.tracks.size, "трек", "трека", "треков")
                Text(counts + " · " + number(library.activeDays, "день", "дня", "дней") + " с записями",
                    style = type.bodyMedium, color = colors.muted)
                MusicHours(hours = library.hourlyMs,
                    peakLabel = if (isVideo) "Пик просмотров" else "Пик прослушиваний")
                val volume = remember(library) { library.volumeProfile() }
                if (volume.hasData) {
                    Text("Громкость", style = type.titleMedium, color = colors.ink)
                    listOf("В среднем" to volume.avgPct, "Максимум" to volume.peakPct,
                        "В наушниках" to volume.headphonesAvgPct, "Через динамик" to volume.speakerAvgPct,
                        "Ночью" to volume.nightAvgPct).forEach { (label, percent) ->
                        if (percent != null) KagamiKeyValueRow(label, "$percent%")
                    }
                }
            }
        }
    }

    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(KagamiSpace.edge)
    ) {
        item(key = "header") {
            val tools: @Composable ()->Unit = {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text("Медиа",Modifier.weight(1f),style=type.headlineSmall,color=colors.ink)
                    androidx.compose.material3.IconButton(onClick={search=!search;if(!search)onQueryChange("")}){
                        KagamiGlyphIcon(if(search)KagamiGlyph.CLOSE else KagamiGlyph.SEARCH,colors.ink,contentDescription="Поиск")
                    }
                    androidx.compose.material3.IconButton(onClick={showFilters=true}){
                        KagamiGlyphIcon(KagamiGlyph.SLIDERS,colors.accent,contentDescription="Фильтры")
                    }
                }
            }
            if (!isVideo && !isTopMode && (playing!=null || lastTrack!=null) && !search) {
                MusicArtwork(playing,lastTrack?.artist,lastTrack?.title,lastTrack?.packageName,isActiveTab,true,
                    { if(lastTrack!=null)selected=lastTrack.key else showStats=true },
                    if(lastTrack!=null && !lastTrack.favoriteLocked) ({ onToggleFavorite(lastTrack.artist,lastTrack.title) }) else null,
                    lastTrack?.liked==true,tools)
            } else tools()
            if(search || query.isNotEmpty()){
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                placeholder = {
                    Text(
                        text = if (isVideo) "Видео, канал или сайт" else "Трек, исполнитель или плеер",
                        style = type.bodyMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    KagamiGlyphIcon(KagamiGlyph.SEARCH, colors.muted, size = 16.dp)
                },
                trailingIcon = if (query.isBlank()) null else {
                    {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(kagamiCompactShape())
                                .clickable { onQueryChange("") },
                            contentAlignment = Alignment.Center
                        ) {
                            KagamiGlyphIcon(KagamiGlyph.CLOSE, colors.muted, size = 15.dp, contentDescription = "Очистить")
                        }
                    }
                },
                textStyle = type.bodyMedium,
                modifier = Modifier.fillMaxWidth(),
                shape = kagamiControlShape(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colors.ink,
                    unfocusedTextColor = colors.ink,
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.line,
                    focusedPlaceholderColor = colors.muted,
                    unfocusedPlaceholderColor = colors.muted,
                    cursorColor = colors.accent
                )
            )
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable { periods = !periods },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (periods) "Период" else if (days == 0) "Всё время" else periodLabel(endDay, days, LocalDate.now()),
                        style = type.bodyMedium, color = colors.ink, modifier = Modifier.weight(1f, fill = false))
                    KagamiGlyphIcon(if (periods) KagamiGlyph.CHEVRON_UP else KagamiGlyph.CHEVRON_DOWN, colors.muted, size = 16.dp)
                }
                if (library != null && library.totalMs > 0)
                    KagamiTextAction("Статистика", { showStats = true }, color = colors.accent)
            }
            if (periods) {
                KagamiSegmentedControl(
                    options = listOf(1 to "День", 7 to "7 дней", 30 to "30 дней", 0 to "Всё"),
                    selected = days,
                    onSelect = { onDays(it); if (it == 0) periods = false }
                )
                if (days > 0) KagamiPeriodNavigator(endDay, days, onSelectPeriodEnd)
            }
            if (!tracking || !access || live.saveFailed || (isVideo && live.activeSessions.any { it.isVideo })) {
                StableNowPlayingBar(
                    tracking = tracking,
                    access = access,
                    live = live,
                    preferredSection = section,
                    onEnable = onEnable
                )
            }
            if (hasFilters) {
                val filters = buildList {
                    if (source != defaultSectionSource && source != SOURCE_ALL) add(sectionPlayers[source] ?: "Один плеер")
                    if (liked) add("Только любимые")
                    if (order != defaultOrder) {
                        orderLabels.firstOrNull { it.first == order }?.let { add(it.second) }
                    }
                }
                if (filters.isNotEmpty()) {
                    Text(filters.joinToString(" · "), modifier = Modifier.fillMaxWidth().clickable { showFilters = true }
                        .padding(vertical = 10.dp), style = type.bodyMedium, color = colors.accent)
                }
            }
            if (!isVideo && !importFeedback.isNullOrBlank()) {
                Spacer(Modifier.height(KagamiSpace.xs))
                Text(
                    text = importFeedback,
                    style = type.labelSmall,
                    color = colors.accent,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(KagamiSpace.md))
        }

        item(key="media_modes") {
            if(library!=null && library.tracks.isNotEmpty()){
                Row(Modifier.fillMaxWidth().padding(bottom=14.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    listOf(duration(library.totalMs) to if(isVideo)"Просмотр" else "Музыка",
                        library.tracks.size.toString() to if(isVideo)"Видео" else "Треков",
                        library.tracks.distinctBy { it.artist.ifBlank { it.player } }.size.toString() to if(isVideo)"Источников" else "Исполнителей").forEach { (value,label) ->
                        Column(Modifier.weight(1f).clickable{showStats=true}){
                            Text(value,style=type.titleMedium,color=colors.ink)
                            Text(label,style=type.bodySmall,color=colors.muted)
                        }
                    }
                }
            }
            KagamiSegmentedControl(
                options = listOf(
                    MediaTab.RECENT to if (tab == MediaTab.RECENT && order != TrackOrder.RECENT) "Музыка" else "Недавние",
                    MediaTab.TOP to "Топ",
                    MediaTab.VIDEO to "Видео"
                ),
                selected = tab,
                onSelect = { nextTab ->
                    onSelectTab(nextTab)
                    showArtists = false
                }
            )
            if (isTopMode) {
                Spacer(Modifier.height(8.dp))
                KagamiSegmentedControl(
                    options = listOf(
                        MediaTopCategory.TRACKS to "Треки",
                        MediaTopCategory.ARTISTS to "Исполнители",
                        MediaTopCategory.VIDEOS to "Видео"
                    ),
                    selected = topCategory,
                    onSelect = { nextCategory ->
                        onSelectTopCategory(nextCategory)
                        showArtists = false
                    }
                )
            }
            Spacer(Modifier.height(8.dp))
        }
        when {
            library == null -> item { Text("Читаем историю…", color = colors.muted) }
            library.failed -> item {
                Text("Не удалось прочитать историю", color = colors.danger)
                KagamiTextAction("Повторить", onRetry)
            }
            else -> {
                item(key = "stats") {
                    if(tracking && !LocalRecordingMode.current) {
                        val sites=remember(tracks){
                            tracks.filter {dev.kagami.telemetry.collector.MediaContentClassifier.isBrowserPackage(it.packageName)}
                                .groupBy {dev.kagami.telemetry.collector.mediaHost(it.artist)}
                                .map { (host,group)->dev.kagami.telemetry.collector.SiteTime(host,group.filter{it.isVideo}.sumOf{it.totalMs},group.filterNot{it.isVideo}.sumOf{it.totalMs}) }
                                .sortedByDescending{it.totalMs}
                        }
                        if(sites.isNotEmpty()) {
                            var showSites by rememberSaveable { mutableStateOf(false) }
                            KagamiTextAction(if(showSites)"Скрыть сайты" else "Сайты в браузерах",{showSites=!showSites},color=colors.accent)
                            if(showSites)dev.kagami.telemetry.ui.home.BrowserSites(sites)
                        }
                    }
                    if (library.archiveErrors > 0) {
                        Spacer(Modifier.height(KagamiSpace.xs))
                        Text(
                            text = "Не прочитано архивов: ${library.archiveErrors}",
                            color = colors.danger,
                            style = type.bodySmall,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Spacer(Modifier.height(KagamiSpace.md))
                    if (library.tracks.isEmpty()) {
                        if (source != defaultSectionSource && source != SOURCE_ALL) {
                            Text(
                                text = if (isVideo) "У выбранного источника нет видео за период" else "У выбранного плеера нет треков за период",
                                color = colors.muted,
                                style = type.bodySmall
                            )
                            KagamiTextAction(
                                label = if (isVideo) "Все источники" else "Все плееры",
                                onClick = { onSelectSource(defaultSectionSource) },
                                color = colors.accent
                            )
                        } else {
                            Text(
                                text = if (isVideo) "За этот период видео и фильмов пока нет" else "За этот период треков пока нет",
                                style = type.bodySmall,
                                color = colors.muted
                            )
                        }
                    }
                    if (!isVideo && library.tracks.isEmpty()) {
                        KagamiTextAction(if (importedTracks.isEmpty()) "Импортировать список" else "Мой список",
                            { if (importedTracks.isEmpty()) onImportPlaylist() else showImportedList = true },
                            color = colors.accent)
                    }
                }
                if (library.tracks.isNotEmpty()) {
                    if (!isVideo || isTopMode || hasFilters || query.isNotBlank() || showingArtists || tracks.isEmpty()) item(key = "filters") {
                        if (!isTopMode && showArtists) KagamiSegmentedControl(
                            options = if (isVideo) {
                                listOf(false to "Видео", true to "Источники")
                            } else {
                                listOf(false to "Треки", true to "Исполнители")
                            },
                            selected = showArtists,
                            onSelect = { showArtists = it }
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = KagamiSpace.xs),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val countLabel = when {
                                isVideo && showingArtists -> number(artists.size, "источник", "источника", "источников")
                                isVideo -> "${tracks.size} видео"
                                showingArtists -> number(artists.size, "исполнитель", "исполнителя", "исполнителей")
                                else -> number(tracks.size, "трек", "трека", "треков")
                            }
                            Text(
                                text = if (hasFilters || query.isNotBlank() || liked || showingArtists || isTopMode) countLabel else "",
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = KagamiSpace.sm),
                                style = type.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.muted,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!isVideo && !isTopMode) {
                                Row(
                                    modifier = Modifier
                                        .clip(kagamiCompactShape())
                                        .clickable {
                                            if (importedTracks.isNotEmpty()) showImportedList = true else onImportPlaylist()
                                        }
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    KagamiGlyphIcon(
                                        glyph = KagamiGlyph.PLUS,
                                        color = if (importedTracks.isNotEmpty()) colors.ink else colors.muted,
                                        size = 13.dp
                                    )
                                    Text(
                                        text = if (importedTracks.isNotEmpty()) "Мой список" else "Импорт списка",
                                        style = type.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = if (importedTracks.isNotEmpty()) colors.ink else colors.muted,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        KagamiHairline()
                        if (showingArtists && artists.isEmpty() && tracks.isNotEmpty()) {
                            Text(
                                text = if (isVideo) "Источник не указан" else "Плеер не указал исполнителя",
                                modifier = Modifier.padding(vertical = KagamiSpace.md),
                                color = colors.muted,
                                style = type.bodySmall
                            )
                        } else if (tracks.isEmpty()) {
                            Text("Совпадений нет", Modifier.padding(vertical = KagamiSpace.md), color = colors.muted, style = type.bodySmall)
                            KagamiTextAction("Сбросить поиск и фильтры", {
                                onQueryChange("")
                                onToggleLikedOnly(false)
                                onSelectSource(defaultSectionSource)
                                onSelectOrder(defaultOrder)
                            }, color = colors.accent)
                        }
                    }
                    if (showingArtists) {
                        itemsIndexed(artists, key = { _, a -> "artist:" + a.key }) { index, a ->
                            val leadTrack = a.tracks.maxByOrNull { it.totalMs }
                            ArtistRankedRow(
                                index = index,
                                artist = a,
                                leadTrack = leadTrack,
                                isVideo = isVideo,
                                order = order,
                                onClick = { artistKey = a.key }
                            )
                        }
                    } else {
                        itemsIndexed(tracks, key = { _, track -> track.key }) { index, track ->
                            TrackRow(
                                track = track,
                                order = order,
                                onToggleFavorite = { onToggleFavorite(track.artist, track.title) },
                                singleDay = days == 1,
                                rank = if (isTopMode) index + 1 else null,
                                onClick = { selected = track.key }
                            )
                        }
                    }
                    item {
                        Spacer(Modifier.height(KagamiSpace.lg))
                    }
                }
            }
        }
    }
}

@Composable
private fun StableNowPlayingBar(
    tracking: Boolean,
    access: Boolean,
    live: MediaSessionLiveState,
    preferredSection: MediaSection,
    onEnable: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val type = MaterialTheme.typography
    val wantVideo = preferredSection == MediaSection.VIDEO
    val playing: ActiveMediaSessionInfo? =
        live.activeSessions.firstOrNull { it.isPlaying && it.isVideo == wantVideo }
            ?: live.activeSessions.firstOrNull { it.isPlaying }
            ?: live.activeSessions.firstOrNull { it.isVideo == wantVideo }
            ?: live.activeSessions.firstOrNull()

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(kagamiControlShape())
            .background(colors.panel)
            .clickable(enabled = !tracking || !access, onClick = onEnable)
            .padding(horizontal = KagamiSpace.md),
        contentAlignment = Alignment.CenterStart
    ) {
        when {
            !tracking || !access -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (!tracking) "История медиа выключена" else "Нужен доступ к уведомлениям",
                        style = type.bodySmall,
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(KagamiSpace.sm))
                    Text(
                        text = if (!tracking) "Включить" else "Настроить",
                        style = type.labelMedium,
                        color = colors.accent,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            live.saveFailed -> {
                Text(
                    text = "последний сеанс не сохранился",
                    style = type.bodySmall,
                    color = colors.danger,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            playing != null -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                ) {
                    TrackCoverArt(
                        artist = playing.artist,
                        title = playing.title,
                        packageName = playing.packageName,
                        size = 28.dp,
                        observeLiveUpdates = true
                    )
                    Text(
                        text = playing.displayTrack().lowercase(Locale.getDefault()),
                        style = type.bodySmall,
                        color = if (playing.isPlaying) colors.ink else colors.muted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (playing.isVideo) {
                        Text(
                            text = "видео",
                            style = type.labelSmall,
                            color = colors.faint,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    if (playing.volumePct != null) {
                        Text(
                            text = "${playing.volumePct}%",
                            style = type.labelSmall.copy(
                                fontFamily = PlexMonoFamily,
                                fontFeatureSettings = "tnum"
                            ),
                            color = colors.muted,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    if (playing.isLiked && !playing.isVideo) {
                        KagamiGlyphIcon(
                            glyph = KagamiGlyph.HEART_FILLED,
                            color = colors.ink,
                            size = 13.dp
                        )
                    }
                    KagamiStatusDot(if (playing.isPlaying) colors.accent else colors.faint)
                }
            }
            else -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                ) {
                    KagamiStatusDot(if (live.listenerConnected) colors.ok else colors.faint)
                    Text(
                        text = if (live.listenerConnected) "тишина, ожидание плеера" else "подключение к плеерам…",
                        style = type.bodySmall,
                        color = colors.faint,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrackHistory(
    track: LibraryTrack,
    onToggleFavorite: () -> Unit,
    onBack: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val type = MaterialTheme.typography
    val zone = ZoneId.systemDefault()
    Column(Modifier.fillMaxSize().padding(horizontal = KagamiSpace.edge)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = KagamiSpace.sm),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .clip(kagamiCompactShape())
                    .clickable(onClick = onBack)
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                KagamiGlyphIcon(KagamiGlyph.CHEVRON_LEFT, colors.ink, size = 18.dp)
                Text("назад", style = type.titleSmall, color = colors.ink, maxLines = 1, softWrap = false)
            }
            if (!track.isVideo) {
                val favInteractive = !(track.liked && track.favoriteLocked)
                Row(
                    modifier = Modifier
                        .clip(kagamiCompactShape())
                        .then(if (favInteractive) Modifier.clickable(onClick = onToggleFavorite) else Modifier)
                        .padding(vertical = 8.dp, horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    KagamiGlyphIcon(
                        glyph = if (track.liked) KagamiGlyph.HEART_FILLED else KagamiGlyph.HEART_OUTLINE,
                        color = if (track.liked) colors.ink else colors.muted,
                        size = 17.dp
                    )
                    Text(
                        text = if (track.liked) "в любимых" else "в любимые",
                        style = type.labelMedium,
                        color = if (track.liked) colors.ink else colors.muted,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
        LazyColumn {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = KagamiSpace.xs),
                    horizontalArrangement = Arrangement.spacedBy(KagamiSpace.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TrackCoverArt(
                        artist = track.artist,
                        title = track.title,
                        packageName = track.packageName,
                        size = 56.dp
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = track.title,
                            style = type.headlineSmall,
                            color = colors.ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (track.artist.isNotBlank()) {
                            Text(
                                text = track.artist,
                                style = type.bodyMedium,
                                color = colors.muted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (track.player.isNotBlank()) {
                            Text(
                                text = track.player,
                                style = type.labelSmall,
                                color = colors.faint,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
                Spacer(Modifier.height(KagamiSpace.lg))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(KagamiSpace.md)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = duration(track.totalMs),
                            style = type.titleMedium.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
                            color = colors.ink,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text("всего", style = type.labelSmall, color = colors.muted)
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "${track.starts}",
                            style = type.titleMedium.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
                            color = colors.ink,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(if (track.isVideo) "просмотров" else "запусков", style = type.labelSmall, color = colors.muted)
                    }
                    track.avgVolumePct?.let { avg ->
                        val volumeLabel = track.peakVolumePct?.takeIf { it > avg }
                            ?.let { "ср. $avg% · макс. $it%" }
                            ?: "$avg%"
                        Column(modifier = Modifier.weight(1.5f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = volumeLabel,
                                style = type.titleMedium.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
                                color = colors.ink,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text("звук", style = type.labelSmall, color = colors.muted)
                        }
                    }
                }
                Spacer(Modifier.height(KagamiSpace.md))
                if (!track.isVideo) {
                    val addedLabel = formatPlaylistAddedLabel(
                        liked = track.liked,
                        addedAtMs = track.playlistAddedAtMs,
                        approximate = track.playlistAddedApproximate,
                        zone = zone
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = KagamiSpace.md),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        KagamiGlyphIcon(
                            glyph = if (track.liked) KagamiGlyph.HEART_FILLED else KagamiGlyph.HEART_OUTLINE,
                            color = if (track.liked) colors.ink else colors.muted,
                            size = 14.dp
                        )
                        Text(
                            text = addedLabel,
                            style = type.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = if (track.liked && track.playlistAddedAtMs != null) colors.ink else colors.muted,
                            maxLines = 2
                        )
                    }
                }
                KagamiHairline()
            }
            itemsIndexed(track.sessions) { _, session ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = KagamiSpace.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = Instant.ofEpochMilli(session.endMs).atZone(zone).format(eventDate),
                            color = colors.ink,
                            style = type.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            softWrap = false
                        )
                        val sessionMeta = buildList {
                            session.volumePct?.let { add("звук $it%") }
                            session.audioOut?.takeIf { it.isNotBlank() }?.let { add(it) }
                            if (!session.startedHere) add("начался раньше")
                            if (session.continues) add("продолжился дальше")
                        }
                        if (sessionMeta.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                sessionMeta.forEach { bit ->
                                    Text(
                                        text = bit,
                                        color = colors.muted,
                                        style = type.bodySmall,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = duration(session.durationMs),
                        color = colors.ink,
                        style = type.labelLarge.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        softWrap = false
                    )
                }
                KagamiListDivider(verticalPadding = 0.dp)
            }
        }
    }
}

@Composable
private fun TrackRow(
    track: LibraryTrack,
    singleDay: Boolean = false,
    order: TrackOrder,
    onToggleFavorite: () -> Unit,
    rank: Int? = null,
    onClick: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val type = MaterialTheme.typography
    val subtitle = when {
        track.isVideo && track.artist.isNotBlank() && !track.artist.equals(track.player, ignoreCase = true) ->
            "${track.artist}, ${track.player}"
        else -> track.artist.ifBlank { track.player }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
    ) {
        if (rank != null) {
            Text(
                text = rank.toString(),
                style = type.labelMedium.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
                color = if (rank == 1) colors.accent else colors.faint,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.width(24.dp)
            )
        }
        TrackCoverArt(
            artist = track.artist,
            title = track.title,
            packageName = track.packageName,
            video = track.isVideo,
            observeLiveUpdates = true,
            size = 44.dp
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(track.title, style = type.bodyLarge, color = colors.ink,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = type.bodySmall,
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (!track.isVideo) {
            AnimatedFavoriteHeart(
                liked = track.liked, onClick = onToggleFavorite,
                size = 19.dp, locked = track.favoriteLocked,
                modifier = Modifier.size(44.dp)
            )
        }
        MetricTrailing(
            totalMs = track.totalMs,
            starts = track.starts,
            lastMs = track.lastMs,
            volumePct = track.peakVolumePct ?: track.avgVolumePct,
            order = order,
            isVideo = track.isVideo,
            singleDay = singleDay
        )
    }
    KagamiListDivider(verticalPadding = 0.dp)
}

@Composable
private fun ArtistRankedRow(
    index: Int,
    artist: LibraryArtist,
    leadTrack: LibraryTrack?,
    isVideo: Boolean,
    order: TrackOrder,
    onClick: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val type = MaterialTheme.typography
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
    ) {
        Text(
            text = (index + 1).toString(),
            style = type.labelMedium.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
            color = if (index == 0) colors.accent else colors.faint,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(22.dp)
        )
        TrackCoverArt(
            artist = leadTrack?.artist ?: artist.name,
            title = leadTrack?.title,
            packageName = leadTrack?.packageName,
            size = 36.dp
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = artist.name,
                style = type.bodyMedium,
                color = colors.ink,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (isVideo) "${artist.tracks.size} видео" else number(artist.tracks.size, "трек", "трека", "треков"),
                style = type.bodySmall,
                color = colors.muted,
                maxLines = 1,
                softWrap = false
            )
        }
        MetricTrailing(
            totalMs = artist.totalMs,
            starts = artist.starts,
            lastMs = artist.lastMs,
            volumePct = artist.peakVolumePct ?: artist.avgVolumePct,
            order = order,
            isVideo = isVideo
        )
    }
    KagamiListDivider(verticalPadding = 0.dp)
}

@Composable
private fun MetricTrailing(
    totalMs: Long,
    starts: Int,
    lastMs: Long,
    volumePct: Int? = null,
    order: TrackOrder,
    isVideo: Boolean = false,
    singleDay: Boolean = false
) {
    val colors = LocalKagamiColors.current
    val type = MaterialTheme.typography
    val time = TelemetryFormatters.formatDurationCompact(totalMs)
    val startsLabel = if (isVideo) {
        number(starts, "просмотр", "просмотра", "просмотров")
    } else {
        number(starts, "запуск", "запуска", "запусков")
    }
    val main = when (order) {
        TrackOrder.TIME -> time
        TrackOrder.COUNT -> startsLabel
        TrackOrder.RECENT -> if (singleDay) TelemetryFormatters.formatTimeHm(lastMs - 1) else Instant.ofEpochMilli(lastMs - 1)
            .atZone(ZoneId.systemDefault()).format(shortDate)
        TrackOrder.LOUDEST -> volumePct?.let { "$it%" } ?: "—"
    }
    val secondary = if (order == TrackOrder.TIME) startsLabel else time
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = main,
            style = type.labelMedium.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
            color = colors.ink,
            maxLines = 1,
            softWrap = false
        )
        Text(
            text = secondary,
            style = type.labelSmall.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
            color = colors.muted,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun ArtistSongs(
    artist: LibraryArtist,
    isVideo: Boolean,
    order: TrackOrder,
    state: LazyListState,
    onToggleFavorite: (artist: String?, title: String?) -> Unit,
    onBack: () -> Unit,
    onTrack: (String) -> Unit
) {
    val colors = LocalKagamiColors.current
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxSize().padding(horizontal = KagamiSpace.edge)) {
        Row(
            modifier = Modifier
                .clip(kagamiCompactShape())
                .clickable(onClick = onBack)
                .padding(vertical = 12.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            KagamiGlyphIcon(KagamiGlyph.CHEVRON_LEFT, colors.accent, size = 16.dp)
            Text(
                text = if (isVideo) "источники" else "исполнители",
                style = type.titleSmall,
                color = colors.accent,
                maxLines = 1,
                softWrap = false
            )
        }
        LazyColumn(state = state) {
            item {
                Text(
                    text = artist.name,
                    style = type.headlineMedium,
                    color = colors.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val startsLabel = if (isVideo) {
                    number(artist.starts, "просмотр", "просмотра", "просмотров")
                } else {
                    number(artist.starts, "запуск", "запуска", "запусков")
                }
                Text(
                    text = duration(artist.totalMs) + ", " + startsLabel,
                    modifier = Modifier.padding(vertical = KagamiSpace.md),
                    style = type.titleMedium.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false
                )
                KagamiListDivider(verticalPadding = KagamiSpace.xs)
            }
            itemsIndexed(artist.tracks, key = { _, track -> track.key }) { index, track ->
                TrackRow(
                    track = track,
                    order = order,
                    onToggleFavorite = { onToggleFavorite(track.artist, track.title) },
                    onClick = { onTrack(track.key) }
                )
            }
        }
    }
}

@Composable
private fun ImportedPlaylistView(
    tracks: List<ImportedTrack>,
    onImportMore: () -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val type = MaterialTheme.typography
    var filter by rememberSaveable { mutableStateOf("") }
    val filtered = remember(tracks, filter) {
        val q = filter.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) tracks else tracks.filter {
            it.title.lowercase(Locale.ROOT).contains(q) || it.artist.lowercase(Locale.ROOT).contains(q)
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = KagamiSpace.edge)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = KagamiSpace.sm),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .clip(kagamiCompactShape())
                    .clickable(onClick = onBack)
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                KagamiGlyphIcon(KagamiGlyph.CHEVRON_LEFT, colors.accent, size = 16.dp)
                Text("медиа", style = type.titleSmall, color = colors.accent, maxLines = 1, softWrap = false)
            }
            Text(
                text = "${tracks.size} треков",
                style = type.labelMedium.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
                color = colors.muted,
                maxLines = 1,
                softWrap = false
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
        ) {
            KagamiSecondaryButton(
                label = "Импорт CSV/TXT",
                onClick = onImportMore,
                leadingGlyph = KagamiGlyph.PLUS,
                modifier = Modifier.weight(1f)
            )
            if (tracks.isNotEmpty()) {
                KagamiSecondaryButton(
                    label = "Очистить",
                    onClick = onClear,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(Modifier.height(KagamiSpace.sm))
        OutlinedTextField(
            value = filter,
            onValueChange = { filter = it },
            singleLine = true,
            placeholder = { Text("поиск в списке", style = type.bodyMedium, maxLines = 1, softWrap = false) },
            leadingIcon = { KagamiGlyphIcon(KagamiGlyph.SEARCH, colors.muted, size = 15.dp) },
            trailingIcon = if (filter.isBlank()) null else {
                {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(kagamiCompactShape())
                            .clickable { filter = "" },
                        contentAlignment = Alignment.Center
                    ) {
                        KagamiGlyphIcon(KagamiGlyph.CLOSE, colors.muted, size = 14.dp)
                    }
                }
            },
            textStyle = type.bodyMedium,
            modifier = Modifier.fillMaxWidth(),
            shape = kagamiControlShape(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = colors.ink,
                unfocusedTextColor = colors.ink,
                focusedBorderColor = colors.accent,
                unfocusedBorderColor = colors.line,
                focusedPlaceholderColor = colors.muted,
                unfocusedPlaceholderColor = colors.muted,
                cursorColor = colors.accent
            )
        )
        Spacer(Modifier.height(KagamiSpace.sm))
        KagamiListDivider(verticalPadding = 0.dp)

        val zone = remember { ZoneId.systemDefault() }
        LazyColumn(modifier = Modifier.weight(1f)) {
            itemsIndexed(filtered, key = { idx, t -> "${t.artist}|${t.title}|$idx" }) { idx, track ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                ) {
                    Text(
                        text = "${idx + 1}",
                        style = type.labelSmall.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
                        color = colors.faint,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.width(28.dp)
                    )
                    TrackCoverArt(
                        artist = track.artist,
                        title = track.title,
                        packageName = null,
                        size = 32.dp
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = track.title,
                            style = type.bodyMedium,
                            color = colors.ink,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (track.artist.isNotBlank()) {
                            Text(
                                text = track.artist,
                                style = type.bodySmall,
                                color = colors.muted,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Text(
                        text = formatPlaylistAddedShort(track.addedAtMs, track.addedApproximate, zone),
                        style = type.labelSmall.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
                        color = if (track.addedAtMs != null) colors.muted else colors.faint,
                        maxLines = 1,
                        softWrap = false
                    )
                    KagamiGlyphIcon(
                        glyph = KagamiGlyph.HEART_FILLED,
                        color = colors.ink,
                        size = 13.dp
                    )
                }
                KagamiListDivider(verticalPadding = 0.dp)
            }
        }
    }
}
