package dev.kagami.telemetry.ui.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
        "в плейлисте с ~$dateStr (по обновлению списка)"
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MusicScreen(
    state: MusicUiState,
    onSelectSection: (MediaSection) -> Unit,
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

    var showArtists by rememberSaveable(section) { mutableStateOf(false) }
    var showImportedList by rememberSaveable { mutableStateOf(false) }
    var artistKey by rememberSaveable(section) { mutableStateOf<String?>(null) }
    var selected by rememberSaveable(section) { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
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
        ImportedPlaylistView(
            tracks = importedTracks,
            onImportMore = onImportPlaylist,
            onClear = {
                onClearImportedPlaylist()
                showImportedList = false
            },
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

    Box(modifier = Modifier.fillMaxSize()) {
        KagamiAuraHeaderBackdrop()
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(KagamiSpace.edge)
        ) {
        item(key = "header") {
            KagamiScreenHeader(
                title = "медиа",
                trailing = {
                    PlayerPicker(
                        players = sectionPlayers,
                        source = source,
                        isVideo = isVideo,
                        select = onSelectSource
                    )
                }
            )
            Spacer(Modifier.height(KagamiSpace.sm))
            KagamiSegmentedControl(
                options = listOf(
                    MediaSection.MUSIC to "музыка",
                    MediaSection.VIDEO to "видео"
                ),
                selected = section,
                onSelect = { next ->
                    showImportedList = false
                    selected = null
                    artistKey = null
                    onSelectSection(next)
                }
            )
            Spacer(Modifier.height(KagamiSpace.sm))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(1 to "день", 7 to "7 дней", 30 to "30 дней", 0 to "всё").forEach { (dVal, label) ->
                    KagamiPill(
                        label = label,
                        selected = days == dVal,
                        onClick = { onDays(dVal) }
                    )
                }
            }
            if (days > 0) {
                KagamiPeriodNavigator(endDay, days, onSelectPeriodEnd)
            } else {
                Spacer(Modifier.height(KagamiSpace.md))
            }

            // Fixed-height live status bar so starting/stopping/switching tracks NEVER shifts page layout
            StableNowPlayingBar(
                tracking = tracking,
                access = access,
                live = live,
                preferredSection = section,
                onEnable = onEnable
            )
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

        when {
            library == null -> item { Text("Читаем историю…", color = colors.muted) }
            library.failed -> item {
                Text("Не удалось прочитать историю", color = colors.danger)
                KagamiTextAction("Повторить", onRetry)
            }
            else -> {
                item(key = "stats") {
                    val volProfile = remember(library) { library.volumeProfile() }
                    KagamiMirrorCard(emphasized = true) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Text(
                                text = duration(library.totalMs),
                                style = type.displaySmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.ink,
                                maxLines = 1,
                                softWrap = false
                            )
                            if (volProfile.hasData) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(bottom = 4.dp)
                                ) {
                                    Text(
                                        text = "звук ${volProfile.avgPct}%",
                                        style = type.labelSmall.copy(
                                            fontFamily = PlexMonoFamily,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = colors.ink,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    volProfile.peakPct?.let { peak ->
                                        Text(
                                            text = "пик $peak%",
                                            style = type.labelSmall.copy(
                                                fontFamily = PlexMonoFamily,
                                                fontFeatureSettings = "tnum"
                                            ),
                                            color = colors.muted,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                        val itemsCountLabel = if (isVideo) {
                            "${library.tracks.size} видео"
                        } else {
                            number(library.tracks.size, "трек", "трека", "треков")
                        }
                        val summary = listOf(
                            itemsCountLabel,
                            number(library.activeDays, "день", "дня", "дней")
                        )
                        Text(
                            text = summary.joinToString(", "),
                            style = type.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = colors.muted,
                            maxLines = 1,
                            softWrap = false
                        )
                        if (volProfile.headphonesAvgPct != null || volProfile.speakerAvgPct != null) {
                            val splitBits = buildList {
                                volProfile.headphonesAvgPct?.let { add("наушники $it%") }
                                volProfile.speakerAvgPct?.let { add("динамик $it%") }
                                volProfile.nightAvgPct?.let { add("ночью $it%") }
                            }
                            if (splitBits.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    splitBits.forEach { bit ->
                                        Text(
                                            text = bit,
                                            style = type.labelSmall.copy(
                                                fontFamily = PlexMonoFamily,
                                                fontFeatureSettings = "tnum"
                                            ),
                                            color = colors.muted,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                        if (library.totalMs > 0L) {
                            MusicHours(
                                hours = library.hourlyMs,
                                peakLabel = if (isVideo) "пик просмотров" else "пик прослушиваний"
                            )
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
                        if (!isVideo) {
                            Spacer(Modifier.height(KagamiSpace.sm))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                            ) {
                                KagamiSecondaryButton(
                                    label = "Импорт списка",
                                    onClick = onImportPlaylist,
                                    leadingGlyph = KagamiGlyph.PLUS,
                                    modifier = Modifier.weight(1f)
                                )
                                if (importedTracks.isNotEmpty()) {
                                    KagamiSecondaryButton(
                                        label = "Список (${importedTracks.size})",
                                        onClick = { showImportedList = true },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
                if (library.tracks.isNotEmpty()) {
                    item(key = "filters") {
                        KagamiSegmentedControl(
                            options = if (isVideo) {
                                listOf(false to "видео", true to "источники")
                            } else {
                                listOf(false to "треки", true to "исполнители")
                            },
                            selected = showArtists,
                            onSelect = { showArtists = it }
                        )
                        Spacer(Modifier.height(KagamiSpace.sm))
                        OutlinedTextField(
                            value = query,
                            onValueChange = onQueryChange,
                            singleLine = true,
                            placeholder = {
                                Text(
                                    text = if (isVideo) "видео, фильм, канал или сайт" else "трек, исполнитель или плеер",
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
                                            .size(36.dp)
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
                        Spacer(Modifier.height(KagamiSpace.sm))
                        KagamiSegmentedControl(
                            options = listOf(
                                TrackOrder.TIME to "время",
                                TrackOrder.COUNT to if (isVideo) "просмотры" else "запуски",
                                TrackOrder.RECENT to "недавние",
                                TrackOrder.LOUDEST to "звук"
                            ),
                            selected = order,
                            onSelect = onSelectOrder
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = KagamiSpace.xs),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val countLabel = when {
                                isVideo && showArtists -> number(artists.size, "источник", "источника", "источников")
                                isVideo -> "${tracks.size} видео"
                                showArtists -> number(artists.size, "исполнитель", "исполнителя", "исполнителей")
                                else -> number(tracks.size, "трек", "трека", "треков")
                            }
                            Text(
                                text = countLabel,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = KagamiSpace.sm),
                                style = type.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.muted,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!isVideo) {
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
                                        text = if (importedTracks.isNotEmpty()) "список ${importedTracks.size}" else "импорт",
                                        style = type.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = if (importedTracks.isNotEmpty()) colors.ink else colors.muted,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .clip(kagamiCompactShape())
                                        .clickable { onToggleLikedOnly(!liked) }
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    KagamiGlyphIcon(
                                        glyph = if (liked) KagamiGlyph.HEART_FILLED else KagamiGlyph.HEART_OUTLINE,
                                        color = if (liked) colors.ink else colors.muted,
                                        size = 14.dp
                                    )
                                    Text(
                                        text = "любимые",
                                        style = type.labelSmall,
                                        color = if (liked) colors.ink else colors.muted,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        KagamiHairline()
                        if (showArtists && artists.isEmpty() && tracks.isNotEmpty()) {
                            Text(
                                text = if (isVideo) "Источник не указан" else "Плеер не указал исполнителя",
                                modifier = Modifier.padding(vertical = KagamiSpace.md),
                                color = colors.muted,
                                style = type.bodySmall
                            )
                        } else if (tracks.isEmpty()) {
                            Text("Совпадений нет", Modifier.padding(vertical = KagamiSpace.md), color = colors.muted, style = type.bodySmall)
                            KagamiTextAction("Сбросить фильтры", { onQueryChange(""); onToggleLikedOnly(false) }, color = colors.accent)
                        }
                    }
                    if (showArtists) {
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
                                index = index,
                                track = track,
                                order = order,
                                onToggleFavorite = { onToggleFavorite(track.artist, track.title) },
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
                        text = if (!tracking) "сбор медиа выключен" else "нужен доступ к уведомлениям",
                        style = type.bodySmall,
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(KagamiSpace.sm))
                    Text(
                        text = if (!tracking) "включить" else "открыть",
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
private fun TrackHistory(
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
                        val peak = track.peakVolumePct?.takeIf { it > avg }?.let { "/$it%" } ?: "%"
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "$avg$peak",
                                style = type.titleMedium.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
                                color = colors.ink,
                                maxLines = 1,
                                softWrap = false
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
    index: Int,
    track: LibraryTrack,
    order: TrackOrder,
    onToggleFavorite: () -> Unit,
    onClick: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val type = MaterialTheme.typography
    val subtitle = when {
        track.isVideo && track.artist.isNotBlank() && !track.artist.equals(track.player, ignoreCase = true) ->
            "${track.artist}, ${track.player.lowercase(Locale.getDefault())}"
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
        Text(
            text = (index + 1).toString(),
            style = type.labelMedium.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
            color = if (index == 0) colors.accent else colors.faint,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(22.dp)
        )
        TrackCoverArt(
            artist = track.artist,
            title = track.title,
            packageName = track.packageName,
            size = 38.dp
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = track.title,
                    style = type.bodyMedium,
                    color = colors.ink,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (!track.isVideo) {
                    AnimatedFavoriteHeart(
                        liked = track.liked,
                        onClick = onToggleFavorite,
                        size = 15.dp,
                        locked = track.favoriteLocked
                    )
                }
            }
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
        MetricTrailing(
            totalMs = track.totalMs,
            starts = track.starts,
            lastMs = track.lastMs,
            volumePct = track.peakVolumePct ?: track.avgVolumePct,
            order = order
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
            order = order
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
    order: TrackOrder
) {
    val colors = LocalKagamiColors.current
    val type = MaterialTheme.typography
    val time = TelemetryFormatters.formatDurationCompact(totalMs)
    val main = when (order) {
        TrackOrder.TIME -> time
        TrackOrder.COUNT -> "$starts"
        TrackOrder.RECENT -> Instant.ofEpochMilli(lastMs - 1)
            .atZone(ZoneId.systemDefault()).format(shortDate)
        TrackOrder.LOUDEST -> volumePct?.let { "$it%" } ?: "—"
    }
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (order == TrackOrder.COUNT) {
                KagamiGlyphIcon(KagamiGlyph.REPEAT, colors.accent, size = 11.dp)
            }
            Text(
                text = main,
                style = type.labelMedium.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
                color = colors.ink,
                maxLines = 1,
                softWrap = false
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (order == TrackOrder.TIME) {
                KagamiGlyphIcon(KagamiGlyph.REPEAT, colors.faint, size = 10.dp)
                Text(
                    text = "$starts",
                    style = type.labelSmall.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false
                )
            } else {
                Text(
                    text = time,
                    style = type.labelSmall.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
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
                    index = index,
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
