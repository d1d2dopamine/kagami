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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.kagami.telemetry.collector.ActiveMediaSessionInfo
import dev.kagami.telemetry.collector.MediaSessionLiveState
import dev.kagami.telemetry.data.music.*
import dev.kagami.telemetry.ui.components.*
import dev.kagami.telemetry.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ru = Locale.forLanguageTag("ru")
private val shortDate = DateTimeFormatter.ofPattern("d MMM", ru)
private val eventDate = DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm", ru)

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

@Composable
fun MusicScreen(
    store: ListeningStore,
    endDay: LocalDate,
    days: Int,
    onDays: (Int) -> Unit,
    onSelectPeriodEnd: (LocalDate) -> Unit,
    tracking: Boolean,
    access: Boolean,
    live: MediaSessionLiveState,
    importedTracks: List<ImportedTrack>,
    importFeedback: String?,
    onImportPlaylist: () -> Unit,
    onClearImportedPlaylist: () -> Unit,
    onToggleFavorite: (artist: String?, title: String?) -> Unit,
    onEnable: () -> Unit,
    onBack: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val type = MaterialTheme.typography
    var order by rememberSaveable { mutableStateOf(TrackOrder.TIME) }
    var query by rememberSaveable { mutableStateOf("") }
    var liked by rememberSaveable { mutableStateOf(false) }
    var source by rememberSaveable { mutableStateOf(SOURCE_ALL) }
    var showArtists by rememberSaveable { mutableStateOf(false) }
    var showImportedList by rememberSaveable { mutableStateOf(false) }
    var artistKey by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    val artistList = key(artistKey) { rememberLazyListState() }
    val flow = remember(store, endDay, days, retry) {
        store.observe(endDay, days, snapshotFlow { source })
    }
    val library: ListeningLibrary? = key(flow) { flow.collectAsStateWithLifecycle(initialValue = null).value }
    val resultsFlow = remember(library) {
        snapshotFlow { Triple(order, query, liked) }.map { (sort, search, favorites) ->
            val rows = library?.select(sort, search, favorites).orEmpty()
            rows to rankArtists(rows, sort)
        }.flowOn(Dispatchers.Default)
    }
    val result = key(resultsFlow) {
        resultsFlow.collectAsStateWithLifecycle(initialValue = null).value
    }
    val tracks = result?.first.orEmpty()
    val artists = result?.second.orEmpty()
    val detail = selected?.let { id -> library?.tracks?.find { it.key == id } }
    val artist = artistKey?.let { id -> artists.find { it.key == id } }

    BackHandler {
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
            order = order,
            state = artistList,
            onToggleFavorite = onToggleFavorite,
            onBack = { artistKey = null },
            onTrack = { selected = it }
        )
        return
    }

    if ((library == null || (!library.failed && result == null)) && list.firstVisibleItemIndex > 0) {
        Text("Читаем историю…", Modifier.padding(KagamiSpace.edge), color = colors.muted)
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        KagamiAuraHeaderBackdrop()
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(KagamiSpace.edge)
        ) {
        item(key = "header") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "музыка",
                    color = colors.ink,
                    style = type.headlineMedium,
                    maxLines = 1,
                    softWrap = false
                )
                Spacer(Modifier.width(KagamiSpace.sm))
                PlayerPicker(library?.players.orEmpty(), source, { source = it }, Modifier.weight(1f))
            }
            Spacer(Modifier.height(KagamiSpace.md))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(1 to "день", 7 to "7 дн.", 30 to "30 дн.", 0 to "всё").forEach { (dVal, label) ->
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
                onEnable = onEnable
            )
            if (!importFeedback.isNullOrBlank()) {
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
                KagamiTextAction("Повторить", { retry++ })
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
                                val volLabel = buildString {
                                    append("ср. ${volProfile.avgPct}%")
                                    volProfile.peakPct?.let { append(" · пик $it%") }
                                }
                                Text(
                                    text = volLabel,
                                    style = type.labelSmall.copy(
                                        fontFamily = PlexMonoFamily,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = colors.accent,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(bottom = 4.dp)
                                )
                            }
                        }
                        val summary = listOf(
                            number(library.tracks.size, "трек", "трека", "треков"),
                            number(library.activeDays, "день", "дня", "дней")
                        )
                        Text(
                            text = summary.joinToString(" · "),
                            style = type.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = colors.muted,
                            maxLines = 1,
                            softWrap = false
                        )
                        if (volProfile.headphonesAvgPct != null || volProfile.speakerAvgPct != null) {
                            val splitBits = buildList {
                                volProfile.headphonesAvgPct?.let { add("наушн. $it%") }
                                volProfile.speakerAvgPct?.let { add("динам. $it%") }
                                volProfile.nightAvgPct?.let { add("ночью $it%") }
                            }
                            if (splitBits.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = splitBits.joinToString(" · "),
                                    style = type.labelSmall.copy(
                                        fontFamily = PlexMonoFamily,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = colors.faint,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (library.totalMs > 0L) MusicHours(library.hourlyMs)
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
                        if (source != SOURCE_ALL) {
                            Text("У выбранного плеера нет треков за период", color = colors.muted, style = type.bodySmall)
                            KagamiTextAction("Все плееры", { source = SOURCE_ALL }, color = colors.accent)
                        } else {
                            Text("За этот период треков пока нет", style = type.bodySmall, color = colors.muted)
                        }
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
                if (library.tracks.isNotEmpty()) {
                    item(key = "filters") {
                        KagamiSegmentedControl(
                            listOf(false to "треки", true to "исполнители"),
                            selected = showArtists,
                            onSelect = { showArtists = it }
                        )
                        Spacer(Modifier.height(KagamiSpace.sm))
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            placeholder = {
                                Text(
                                    text = "трек, исполнитель или плеер",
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
                                            .clickable { query = "" },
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
                                TrackOrder.COUNT to "запуски",
                                TrackOrder.RECENT to "недавние",
                                TrackOrder.LOUDEST to "громк."
                            ),
                            selected = order,
                            onSelect = { order = it }
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = KagamiSpace.xs),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val countLabel = if (showArtists) {
                                number(artists.size, "исполнитель", "исполнителя", "исполнителей")
                            } else {
                                number(tracks.size, "трек", "трека", "треков")
                            }
                            Text(
                                text = if (result == null) "поиск…" else countLabel,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = KagamiSpace.sm),
                                style = type.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.muted,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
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
                                    .clickable { liked = !liked }
                                    .padding(horizontal = 6.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                KagamiGlyphIcon(
                                    glyph = if (liked) KagamiGlyph.HEART_FILLED else KagamiGlyph.HEART_OUTLINE,
                                    color = if (liked) colors.accent else colors.muted,
                                    accentColor = colors.accent,
                                    size = 13.dp
                                )
                                Text(
                                    text = "любимые",
                                    style = type.labelSmall,
                                    color = if (liked) colors.accent else colors.muted,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        KagamiHairline()
                        if (result != null && showArtists && artists.isEmpty() && tracks.isNotEmpty()) {
                            Text("Плеер не указал исполнителя", Modifier.padding(vertical = KagamiSpace.md), color = colors.muted, style = type.bodySmall)
                        } else if (result != null && tracks.isEmpty()) {
                            Text("Совпадений нет", Modifier.padding(vertical = KagamiSpace.md), color = colors.muted, style = type.bodySmall)
                            KagamiTextAction("Сбросить фильтры", { query = ""; liked = false }, color = colors.accent)
                        }
                    }
                    if (showArtists) {
                        itemsIndexed(artists, key = { _, a -> "artist:" + a.key }) { index, a ->
                            val leadTrack = a.tracks.maxByOrNull { it.totalMs }
                            ArtistRankedRow(
                                index = index,
                                artist = a,
                                leadTrack = leadTrack,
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
    onEnable: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val type = MaterialTheme.typography
    val playing: ActiveMediaSessionInfo? = live.activeSessions.firstOrNull { it.isPlaying }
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
                        text = if (!tracking) "сбор музыки выключен" else "нужен доступ к уведомлениям",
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
                    if (playing.isLiked) {
                        KagamiGlyphIcon(
                            glyph = KagamiGlyph.HEART_FILLED,
                            color = colors.accent,
                            accentColor = colors.accent,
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
                        text = if (live.listenerConnected) "тишина · ожидание плеера" else "подключение к плеерам…",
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
                KagamiGlyphIcon(KagamiGlyph.CHEVRON_LEFT, colors.accent, size = 16.dp)
                Text("назад", style = type.titleSmall, color = colors.accent, maxLines = 1, softWrap = false)
            }
            Row(
                modifier = Modifier
                    .clip(kagamiCompactShape())
                    .clickable(onClick = onToggleFavorite)
                    .padding(vertical = 8.dp, horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                KagamiGlyphIcon(
                    glyph = if (track.liked) KagamiGlyph.HEART_FILLED else KagamiGlyph.HEART_OUTLINE,
                    color = if (track.liked) colors.accent else colors.muted,
                    accentColor = colors.accent,
                    size = 16.dp
                )
                Text(
                    text = if (track.liked) "в любимых" else "в любимые",
                    style = type.labelMedium,
                    color = if (track.liked) colors.accent else colors.muted,
                    maxLines = 1,
                    softWrap = false
                )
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
                        Text(
                            text = listOf(track.artist, track.player).filter(String::isNotBlank).joinToString(" · "),
                            style = type.bodyMedium,
                            color = colors.muted,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                val volHint = track.avgVolumePct?.let { avg ->
                    val peak = track.peakVolumePct?.takeIf { it > avg }?.let { "/$it%" } ?: "%"
                    " · громк. $avg$peak"
                }.orEmpty()
                Text(
                    text = duration(track.totalMs) + " · " + number(track.starts, "запуск", "запуска", "запусков") + volHint,
                    modifier = Modifier.padding(vertical = KagamiSpace.lg),
                    style = type.titleMedium.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
                    color = colors.ink,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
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
                            session.volumePct?.let { add("громк. $it%") }
                            session.audioOut?.takeIf { it.isNotBlank() }?.let { add(it) }
                            if (!session.startedHere) add("начался раньше")
                            if (session.continues) add("продолжился дальше")
                        }
                        if (sessionMeta.isNotEmpty()) {
                            Text(
                                text = sessionMeta.joinToString(" · "),
                                color = colors.muted,
                                style = type.bodySmall,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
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
    val subtitle = buildList {
        if (track.artist.isNotBlank()) add(track.artist)
        if (track.player.isNotBlank()) add(track.player)
        track.avgVolumePct?.let { add("$it%") }
    }.joinToString(" · ")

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
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(kagamiCompactShape())
                        .clickable(onClick = onToggleFavorite),
                    contentAlignment = Alignment.Center
                ) {
                    KagamiGlyphIcon(
                        glyph = if (track.liked) KagamiGlyph.HEART_FILLED else KagamiGlyph.HEART_OUTLINE,
                        color = if (track.liked) colors.accent else colors.line,
                        accentColor = colors.accent,
                        size = 13.dp,
                        contentDescription = if (track.liked) "Убрать из любимых" else "Добавить в любимые"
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
                text = number(artist.tracks.size, "трек", "трека", "треков"),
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
            Text("исполнители", style = type.titleSmall, color = colors.accent, maxLines = 1, softWrap = false)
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
                Text(
                    text = duration(artist.totalMs) + " · " + number(artist.starts, "запуск", "запуска", "запусков"),
                    modifier = Modifier.padding(vertical = KagamiSpace.md),
                    style = type.titleMedium.copy(fontFamily = PlexMonoFamily, fontFeatureSettings = "tnum"),
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false
                )
                KagamiDashedRule()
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
                Text("музыка", style = type.titleSmall, color = colors.accent, maxLines = 1, softWrap = false)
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
        KagamiDashedRule()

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
                    KagamiGlyphIcon(
                        glyph = KagamiGlyph.HEART_FILLED,
                        color = colors.accent,
                        accentColor = colors.accent,
                        size = 12.dp
                    )
                }
                KagamiListDivider(verticalPadding = 0.dp)
            }
        }
    }
}
