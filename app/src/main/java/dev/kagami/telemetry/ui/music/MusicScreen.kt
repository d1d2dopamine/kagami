package dev.kagami.telemetry.ui.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.kagami.telemetry.collector.MediaSessionLiveState
import dev.kagami.telemetry.data.music.*
import dev.kagami.telemetry.ui.components.*
import dev.kagami.telemetry.ui.theme.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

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
        minutes < 60 && seconds > 0L -> "$minutes мин $seconds с"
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
            selected != null -> selected = null
            artistKey != null -> artistKey = null
            else -> onBack()
        }
    }
    if (detail != null) {
        TrackHistory(detail, onBack = { selected = null })
        return
    }
    if (artist != null) {
        ArtistSongs(artist, order, artistList, onBack = { artistKey = null }, onTrack = { selected = it })
        return
    }

    // A short loading list would clamp the saved scroll position before the rows arrive.
    if ((library == null || (!library.failed && result == null)) && list.firstVisibleItemIndex > 0) {
        Text("Читаем историю…", Modifier.padding(KagamiSpace.edge), color = colors.muted)
        return
    }

    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(KagamiSpace.edge)
    ) {
        item(key = "header") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("музыка", color = colors.ink, style = type.headlineMedium)
                Spacer(Modifier.width(KagamiSpace.sm))
                PlayerPicker(library?.players.orEmpty(), source, { source = it }, Modifier.weight(1f))
            }
            Spacer(Modifier.height(KagamiSpace.md))
            KagamiSegmentedControl(
                options = listOf(1 to "день", 7 to "7 дн.", 30 to "30 дн.", 0 to "всё"),
                selected = days, onSelect = onDays
            )
            if (days > 0) {
                KagamiPeriodNavigator(endDay, days, onSelectPeriodEnd)
            } else {
                Spacer(Modifier.height(KagamiSpace.lg))
            }
            if (!tracking || !access) {
                Text(
                    if (!tracking) "Сбор выключен. Сохранённая история доступна."
                    else "Для новых записей нужен доступ к уведомлениям. Тексты уведомлений не сохраняются.",
                    style = type.bodyMedium, color = colors.muted
                )
                KagamiTextAction(if (!tracking) "Включить сбор" else "Открыть доступ", onEnable, color = colors.accent)
            } else if (!live.listenerConnected) {
                Text("Ожидаем подключения к плеерам", style = type.bodyMedium, color = colors.muted)
            } else {
                live.activeSessions.firstOrNull { it.isPlaying }?.let {
                    Text("Сейчас играет · " + it.displayTrack(), style = type.bodyMedium, color = colors.accent,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(KagamiSpace.md))
                }
            }
            if (live.saveFailed) Text("Последний сеанс не сохранился", color = colors.danger, style = type.bodyMedium)
        }

        when {
            library == null -> item { Text("Читаем историю…", color = colors.muted) }
            library.failed -> item {
                Text("Не удалось прочитать историю", color = colors.danger)
                KagamiTextAction("Повторить", { retry++ })
            }
            else -> {
                item(key = "stats") {
                    Text(duration(library.totalMs), style = type.displaySmall, color = colors.ink)
                    val summary = listOf(
                        number(library.tracks.size, "трек", "трека", "треков"),
                        number(library.activeDays, "день", "дня", "дней") + " с записями"
                    )
                    Text(summary.joinToString(" · "), style = type.bodyMedium, color = colors.muted)
                    if (library.totalMs > 0L) MusicHours(library.hourlyMs)
                    if (library.unidentified > 0) {
                        Text("Без названия · " + library.unidentified + ". Учтены только во времени.",
                            color = colors.muted, style = type.bodySmall)
                    }
                    if (library.archiveErrors > 0) {
                        Text("История неполная. Не прочитано архивов — " + library.archiveErrors,
                            color = colors.danger, style = type.bodyMedium)
                    }
                    Spacer(Modifier.height(KagamiSpace.lg))
                    if (library.tracks.isEmpty()) {
                        if (source != SOURCE_ALL) {
                            Text("У выбранного источника нет треков за этот период.", color = colors.muted)
                            KagamiTextAction("Все плееры", { source = SOURCE_ALL }, color = colors.accent)
                        } else {
                            Text("Пока нет треков за этот период. История пополняется после завершения сеанса.",
                                style = type.bodyMedium, color = colors.muted)
                        }
                    }
                }
                if (library.tracks.isNotEmpty()) {
                    item(key = "filters") {
                        KagamiSegmentedControl(
                            listOf(false to "треки", true to "исполнители"),
                            selected = showArtists, onSelect = { showArtists = it }
                        )
                        Spacer(Modifier.height(KagamiSpace.md))
                        OutlinedTextField(
                            value = query, onValueChange = { query = it }, singleLine = true,
                            placeholder = { Text("Трек, исполнитель или плеер", style = type.bodyMedium) },
                            textStyle = type.bodyLarge, modifier = Modifier.fillMaxWidth(),
                            shape = kagamiControlShape(),
                            trailingIcon = if (query.isBlank()) null else {
                                { KagamiTextAction("Сброс", { query = "" }) }
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = colors.ink, unfocusedTextColor = colors.ink,
                                focusedBorderColor = colors.accent, unfocusedBorderColor = colors.line,
                                focusedPlaceholderColor = colors.muted, unfocusedPlaceholderColor = colors.muted,
                                cursorColor = colors.accent
                            )
                        )
                        Spacer(Modifier.height(KagamiSpace.md))
                        KagamiSegmentedControl(
                            options = listOf(TrackOrder.TIME to "время", TrackOrder.COUNT to "запуски",
                                TrackOrder.RECENT to "недавние"),
                            selected = order, onSelect = { order = it }
                        )
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val countLabel = if (showArtists) {
                                number(artists.size, "исполнитель", "исполнителя", "исполнителей")
                            } else number(tracks.size, "трек", "трека", "треков")
                            Text(if (result == null) "Поиск…" else countLabel,
                                Modifier.weight(1f).padding(vertical = KagamiSpace.sm),
                                style = type.bodySmall, color = colors.muted)
                            if (liked || library.tracks.any { it.liked }) {
                                KagamiTextAction(if (liked) "♥ любимые" else "♡ любимые", { liked = !liked },
                                    color = if (liked) colors.accent else colors.muted)
                            }
                        }
                        KagamiDashedRule()
                        if (result != null && showArtists && artists.isEmpty() && tracks.isNotEmpty()) {
                            Text("Плеер не указал исполнителя.", Modifier.padding(vertical = KagamiSpace.md), color = colors.muted)
                        } else if (result != null && tracks.isEmpty()) {
                            Text("Совпадений нет", Modifier.padding(vertical = KagamiSpace.md), color = colors.muted)
                            KagamiTextAction("Сбросить фильтры", { query = ""; liked = false })
                        }
                    }
                    if (showArtists) {
                        itemsIndexed(artists, key = { _, a -> "artist:" + a.key }) { index, a ->
                            RankedRow(index, a.name, number(a.tracks.size, "трек", "трека", "треков"),
                                a.totalMs, a.starts, a.lastMs, order) {
                                artistKey = a.key
                            }
                        }
                    } else {
                        itemsIndexed(tracks, key = { _, track -> track.key }) { index, track ->
                            TrackRow(index, track, order) { selected = track.key }
                        }
                    }
                    item {
                        Text("Запуск учитывается в день начала. Паузы короче 30 с объединяются. Фильтр видео работает по списку приложений. У одного трека в разных плеерах отдельные строки.",
                            Modifier.padding(vertical = KagamiSpace.lg), color = colors.muted, style = type.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackHistory(track: LibraryTrack, onBack: () -> Unit) {
    val colors = LocalKagamiColors.current
    val type = MaterialTheme.typography
    val zone = ZoneId.systemDefault()
    Column(Modifier.fillMaxSize().padding(horizontal = KagamiSpace.edge)) {
        KagamiTextAction("‹ Назад", onBack, color = colors.accent)
        LazyColumn {
            item {
                Text(track.title, style = type.headlineMedium, color = colors.ink)
                Text(listOf(track.artist, track.player).filter(String::isNotBlank).joinToString(" · "),
                    style = type.bodyLarge, color = colors.muted)
                Text(duration(track.totalMs) + " · " + number(track.starts, "запуск", "запуска", "запусков"),
                    modifier = Modifier.padding(vertical = KagamiSpace.lg),
                    style = type.headlineSmall, color = colors.ink)
                Text("Конец в выбранном периоде · длительность", style = type.bodySmall, color = colors.muted)
                KagamiDashedRule()
            }
            itemsIndexed(track.sessions) { _, session ->
                Row(Modifier.fillMaxWidth().padding(vertical = KagamiSpace.md),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(Instant.ofEpochMilli(session.endMs).atZone(zone).format(eventDate),
                            color = colors.ink, style = type.bodyMedium)
                        if (!session.startedHere) Text("Начался раньше", color = colors.muted, style = type.bodySmall)
                        if (session.continues) Text("Продолжился за пределами периода", color = colors.muted, style = type.bodySmall)
                    }
                    Text(duration(session.durationMs), color = colors.ink, style = type.labelLarge)
                }
                KagamiListDivider(verticalPadding = 0.dp)
            }
        }
    }
}


@Composable
private fun RankedRow(
    index: Int, title: String, subtitle: String, totalMs: Long, starts: Int, lastMs: Long,
    order: TrackOrder, onClick: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val type = MaterialTheme.typography
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = KagamiSpace.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.md)) {
        Text((index + 1).toString(), style = type.labelLarge,
            color = if (index == 0) colors.accent else colors.muted)
        Column(Modifier.weight(1f)) {
            Text(title, style = type.titleMedium, color = colors.ink,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = type.bodySmall, color = colors.muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            val time = duration(totalMs)
            val count = "× " + starts
            val main = when (order) {
                TrackOrder.TIME -> time
                TrackOrder.COUNT -> count
                TrackOrder.RECENT -> Instant.ofEpochMilli(lastMs - 1)
                    .atZone(ZoneId.systemDefault()).format(shortDate)
            }
            Text(main, style = type.labelLarge, color = colors.ink)
            Text(if (order == TrackOrder.TIME) count else time,
                style = type.labelLarge, color = colors.muted)
        }
    }
    KagamiListDivider(verticalPadding = 0.dp)
}

@Composable
private fun TrackRow(index: Int, track: LibraryTrack, order: TrackOrder, onClick: () -> Unit) {
    val subtitle = listOf(track.artist, track.player).filter(String::isNotBlank).joinToString(" · ")
    RankedRow(index, track.title, subtitle, track.totalMs, track.starts, track.lastMs, order, onClick)
}

@Composable
private fun ArtistSongs(
    artist: LibraryArtist, order: TrackOrder, state: LazyListState,
    onBack: () -> Unit, onTrack: (String) -> Unit
) {
    val colors = LocalKagamiColors.current
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxSize().padding(horizontal = KagamiSpace.edge)) {
        KagamiTextAction("‹ Исполнители", onBack, color = colors.accent)
        LazyColumn(state = state) {
            item {
                Text(artist.name, style = type.headlineMedium, color = colors.ink)
                Text(duration(artist.totalMs) + " · " + number(artist.starts, "запуск", "запуска", "запусков"),
                    Modifier.padding(vertical = KagamiSpace.md), style = type.headlineSmall, color = colors.ink)
                KagamiDashedRule()
            }
            itemsIndexed(artist.tracks, key = { _, track -> track.key }) { index, track ->
                RankedRow(index, track.title, track.player, track.totalMs, track.starts, track.lastMs, order) {
                    onTrack(track.key)
                }
            }
        }
    }
}
