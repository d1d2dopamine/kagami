package dev.kagami.telemetry.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import dev.kagami.telemetry.ui.components.KagamiSegmentedControl
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.data.profile.KagamiBadge
import dev.kagami.telemetry.data.profile.NA_LABEL
import dev.kagami.telemetry.data.profile.ProfileInsightsEngine
import dev.kagami.telemetry.data.profile.ProfilePortrait
import dev.kagami.telemetry.ui.components.Badge3DViewerSheet
import dev.kagami.telemetry.ui.components.BadgeThumbnailTile
import dev.kagami.telemetry.ui.components.GeoPlacesAndRoutesCard
import dev.kagami.telemetry.ui.components.GeoVectorMapSheet
import dev.kagami.telemetry.ui.components.KagamiGlyph
import dev.kagami.telemetry.ui.components.KagamiGlyphIcon
import dev.kagami.telemetry.ui.components.KagamiKeyValueRow
import dev.kagami.telemetry.ui.components.KagamiListDivider
import dev.kagami.telemetry.ui.components.KagamiMirrorCard
import dev.kagami.telemetry.ui.components.KagamiPill
import dev.kagami.telemetry.ui.components.KagamiScreenHeader
import dev.kagami.telemetry.ui.components.KagamiSectionHeader
import dev.kagami.telemetry.ui.components.TelemetryFormatters
import dev.kagami.telemetry.ui.components.TrackCoverArt
import dev.kagami.telemetry.ui.components.WeekRhythmMatrix
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import dev.kagami.telemetry.ui.theme.kagamiCompactShape
import dev.kagami.telemetry.ui.theme.kagamiControlShape
import java.time.LocalDate
import java.util.Locale

private enum class PortraitTopic { CHRONOTYPE, FOCUS, MUSIC, MOVEMENT }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(
    state: ProfileUiState,
    onSelectDateFromWeek: (LocalDate) -> Unit,
    onOpenMusic: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val portrait = state.portrait
    val weekDays = state.weekOverview?.summary?.days.orEmpty()
    var section by rememberSaveable { mutableStateOf(0) }
    var onlyUnlockedBadges by rememberSaveable { mutableStateOf(false) }
    var inspectedBadge by remember { mutableStateOf<KagamiBadge?>(null) }
    var inspectedTopic by remember { mutableStateOf<PortraitTopic?>(null) }
    var showWeekGeoMap by remember { mutableStateOf(false) }

    val visibleBadges = remember(state.badges, onlyUnlockedBadges) {
        if (onlyUnlockedBadges) state.badges.filter { it.unlocked } else state.badges
    }
    val unlockedCount = remember(state.badges) { state.badges.count { it.unlocked } }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = KagamiSpace.edge,
            vertical = KagamiSpace.lg
        ),
        verticalArrangement = Arrangement.spacedBy(KagamiSpace.md)
    ) {
        item(key = "header") {
            KagamiScreenHeader(title = "Профиль")
            Spacer(Modifier.height(10.dp))
            KagamiSegmentedControl(
                options = listOf(0 to "Обзор", 1 to "Неделя", 2 to "Награды"),
                selected = section,
                onSelect = { section = it }
            )
        }
        if (section == 0) {
            item(key = "habits") {
                val attention = portrait?.attention
                val sleep = portrait?.chronotype
                val music = portrait?.music
                val movement = portrait?.movement
                val average = attention?.avgScreenTimeMs
                Column(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(8.dp))
                    Text("Экранное время в день", style = MaterialTheme.typography.bodyMedium, color = colors.muted)
                    if (average != null) {
                        Text(TelemetryFormatters.formatDuration(average),
                            style = MaterialTheme.typography.displayMedium, color = colors.ink)
                        Text("Среднее за " + TelemetryFormatters.formatDaysRu(attention.sampleDays) + " с записями",
                            color = colors.muted, style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("Среднее появится после двух дней с записями.",
                            modifier = Modifier.padding(vertical = 8.dp), color = colors.ink)
                    }
                    KagamiListDivider(verticalPadding = 16.dp)
                    val bedtime = sleep?.medianSleepStartMin
                    val wake = sleep?.medianWakeMin
                    Observation(
                        KagamiGlyph.MOON, "Режим сна",
                        if (bedtime != null && wake != null)
                            ProfileInsightsEngine.formatClockMin(bedtime) + " – " + ProfileInsightsEngine.formatClockMin(wake)
                        else null,
                        sleep?.avgSleepMs?.let { "В среднем " + TelemetryFormatters.formatDuration(it) + " за ночь" }
                            ?: "Ночей с данными: ${sleep?.sampleNights ?: 0} из ${ProfileInsightsEngine.MIN_NIGHTS_FOR_CHRONOTYPE}"
                    ) { inspectedTopic = PortraitTopic.CHRONOTYPE }
                    Observation(
                        KagamiGlyph.RHYTHM, "Внимание",
                        attention?.avgSessionMs?.let { TelemetryFormatters.formatDuration(it) + " за сеанс" },
                        attention?.avgSwitchesPerHour?.let { "Смен приложений в час: " + "%.1f".format(it) }
                            ?: "Нужны два дня с данными об экране"
                    ) { inspectedTopic = PortraitTopic.FOCUS }
                    Observation(
                        KagamiGlyph.MEDIA, "Музыка",
                        music?.totalListeningMs?.takeIf { it > 0L }?.let { TelemetryFormatters.formatDuration(it) },
                        if (music != null && music.totalListeningMs > 0)
                            "За всё время · разных треков: ${music.uniqueTracks}"
                        else "Пока нет прослушиваний"
                    ) { inspectedTopic = PortraitTopic.MUSIC }
                    Observation(
                        KagamiGlyph.FOOTSTEPS, "Шаги за день",
                        movement?.avgStepsPerDay?.let { TelemetryFormatters.formatCount(it) },
                        movement?.bestDaySteps?.let { "Рекорд за день: " + TelemetryFormatters.formatCount(it) }
                            ?: "Для среднего нужны два дня с шагами"
                    ) { inspectedTopic = PortraitTopic.MOVEMENT }
                }
            }
            if ((portrait?.music?.totalListeningMs ?: 0L) > 0L) item(key = "music_taste") {
                val mus = portrait?.music
                KagamiMirrorCard {
                    KagamiSectionHeader(
                        title = "Статистика музыки",
                        trailing = {
                            Row(
                                modifier = Modifier
                                    .clip(kagamiControlShape())
                                    .clickable(onClick = onOpenMusic)
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "В медиа",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.ink,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                KagamiGlyphIcon(KagamiGlyph.ARROW_RIGHT, colors.ink, size = 14.dp)
                            }
                        }
                    )
                    Spacer(Modifier.height(KagamiSpace.sm))

                    val totalText = if (mus != null && mus.totalListeningMs > 0L) {
                        TelemetryFormatters.formatDurationCompact(mus.totalListeningMs)
                    } else NA_LABEL
                    val freqText = if (mus != null && mus.activeMusicDays > 0) {
                        val avg = mus.avgPerMusicDayMs?.let { TelemetryFormatters.formatDurationCompact(it) } ?: NA_LABEL
                        "${TelemetryFormatters.formatDaysRu(mus.activeMusicDays)}, ~$avg в день"
                    } else NA_LABEL
                    val peakText = mus?.peakHour?.let {
                        String.format(Locale.US, "%02d:00", it)
                    } ?: NA_LABEL
                    val vol = mus?.volumeProfile
                    val volumeText = when {
                        vol != null && vol.avgPct != null && vol.peakPct != null ->
                            "ср. ${vol.avgPct}% · макс. ${vol.peakPct}%"
                        state.avgMusicVolumePct != null && state.peakMusicVolumePct != null ->
                            "ср. ${state.avgMusicVolumePct}% · макс. ${state.peakMusicVolumePct}%"
                        state.avgMusicVolumePct != null -> "${state.avgMusicVolumePct}%"
                        else -> NA_LABEL
                    }
                    val volumeSplitText = buildList {
                        vol?.headphonesAvgPct?.let { add("наушники $it%") }
                        vol?.speakerAvgPct?.let { add("динамик $it%") }
                    }.joinToString(", ").ifEmpty { null }
                    val volumeDayNightText = buildList {
                        vol?.dayAvgPct?.let { add("днём $it%") }
                        vol?.nightAvgPct?.let { add("ночью $it%") }
                    }.joinToString(", ").ifEmpty { null }
                    val catalogText = if (mus != null && mus.uniqueTracks > 0) {
                        "${mus.uniqueTracks} треков, ${mus.likedCount} любимых"
                    } else NA_LABEL

                    KagamiKeyValueRow("всего", totalText, valueColor = if (totalText != NA_LABEL) colors.accent else colors.faint)
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("частота", freqText, valueColor = if (freqText != NA_LABEL) colors.ink else colors.faint)
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("громкость", volumeText, valueColor = if (volumeText != NA_LABEL) colors.ink else colors.faint)
                    if (volumeSplitText != null) {
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("вывод звука", volumeSplitText, valueColor = colors.muted)
                    }
                    if (volumeDayNightText != null) {
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("днём и ночью", volumeDayNightText, valueColor = colors.muted)
                    }
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("пик музыки", peakText, valueColor = if (peakText != NA_LABEL) colors.ink else colors.faint)
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("каталог", catalogText, valueColor = if (catalogText != NA_LABEL) colors.ink else colors.faint)

                    val topArtists = mus?.topArtists.orEmpty().take(5)
                    if (topArtists.isNotEmpty()) {
                        Spacer(Modifier.height(KagamiSpace.sm))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            topArtists.forEachIndexed { idx, artist ->
                                val lead = artist.tracks.maxByOrNull { it.totalMs }
                                val chipShape = kagamiCompactShape()
                                Row(
                                    modifier = Modifier
                                        .clip(chipShape)
                                        .background(if (idx == 0) colors.panelRaised else colors.background)
                                        .clickable(onClick = onOpenMusic)
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    TrackCoverArt(
                                        artist = lead?.artist ?: artist.name,
                                        title = lead?.title,
                                        packageName = lead?.packageName,
                                        size = 20.dp
                                    )
                                    Text(
                                        text = artist.name.lowercase(Locale.getDefault()),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.ink,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = TelemetryFormatters.formatDurationCompact(artist.totalMs),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = PlexMonoFamily,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = if (idx == 0) colors.accent else colors.muted,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            }

        }
        if (section == 1) {
            item(key = "week_matrix") {
                WeekRhythmMatrix(
                    days = weekDays,
                    onSelectDate = onSelectDateFromWeek
                )
            }

            // 4b. Week places & frequent routes (only when geo tracking is enabled & has data)
            if (state.geoTrackingEnabled && state.weekGeoOverview.hasData) {
                item(key = "week_geo_places") {
                    GeoPlacesAndRoutesCard(
                        title = "Места и маршруты",
                        overview = state.weekGeoOverview,
                        zones = state.geoZones,
                        onOpenMap = { showWeekGeoMap = true }
                    )
                }
            }

        }
        if (section == 2) {
            if (state.badges.isEmpty()) {
                item { Text("Пока нет достижений", color = colors.muted) }
            }
            if (state.badges.isNotEmpty()) {
                item(key = "badges_collection") {
                    Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)) {
                        Text("Получено $unlockedCount из ${state.badges.size}",
                            color = colors.ink, style = MaterialTheme.typography.titleLarge)

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            KagamiPill(
                                label = "Все",
                                selected = !onlyUnlockedBadges,
                                onClick = { onlyUnlockedBadges = false }
                            )
                            KagamiPill(
                                label = "Получены",
                                selected = onlyUnlockedBadges,
                                onClick = { onlyUnlockedBadges = true }
                            )
                        }

                        if (visibleBadges.isEmpty()) {
                            Text(
                                text = "Пока нет наград. Выбери «Все», чтобы посмотреть условия.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.muted
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)) {
                                visibleBadges.chunked(3).forEach { rowBadges ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                                    ) {
                                        rowBadges.forEach { badge ->
                                            BadgeThumbnailTile(
                                                badge = badge,
                                                onClick = { inspectedBadge = badge },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        repeat(3 - rowBadges.size) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

        }
        item(key = "bottom_pad") {
            Spacer(Modifier.height(KagamiSpace.lg))
        }
    }

    inspectedBadge?.let { badge ->
        Badge3DViewerSheet(
            badge = badge,
            onDismiss = { inspectedBadge = null }
        )
    }

    inspectedTopic?.let { topic ->
        PortraitInsightSheet(
            topic = topic,
            portrait = portrait,
            onDismiss = { inspectedTopic = null }
        )
    }

    if (showWeekGeoMap) {
        GeoVectorMapSheet(
            title = "карта и маршруты недели",
            zones = state.geoZones,
            trips = state.weekGeoOverview.trips,
            frequentRoutes = state.weekGeoOverview.frequentRoutes,
            onDismiss = { showWeekGeoMap = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PortraitInsightSheet(
    topic: PortraitTopic,
    portrait: ProfilePortrait?,
    onDismiss: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.panel,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = KagamiSpace.edge, vertical = KagamiSpace.lg),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.md)
        ) {
            when (topic) {
                PortraitTopic.CHRONOTYPE -> {
                    val c = portrait?.chronotype
                    SheetTopicHeader(
                        glyph = KagamiGlyph.MOON,
                        title = "Режим сна",
                        value = c?.label ?: NA_LABEL
                    )
                    Text(
                        text = "Режим зависит от обычного времени засыпания и подъёма. Для расчёта нужны хотя бы три ночи с записями.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = KagamiSpace.xs)
                    ) {
                        KagamiKeyValueRow("обычно засыпаете", c?.medianSleepStartMin?.let { ProfileInsightsEngine.formatClockMin(it) } ?: NA_LABEL)
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("обычно встаёте", c?.medianWakeMin?.let { ProfileInsightsEngine.formatClockMin(it) } ?: NA_LABEL)
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("средняя длительность", c?.avgSleepMs?.let { TelemetryFormatters.formatDurationCompact(it) } ?: NA_LABEL)
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("пик активности", c?.peakActivityHour?.let { String.format(Locale.US, "%02d:00", it) } ?: NA_LABEL)
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("ночей в расчёте", "${c?.sampleNights ?: 0} (нужно от ${ProfileInsightsEngine.MIN_NIGHTS_FOR_CHRONOTYPE})")
                    }
                }
                PortraitTopic.FOCUS -> {
                    val a = portrait?.attention
                    SheetTopicHeader(
                        glyph = KagamiGlyph.SPARK,
                        title = "Внимание",
                        value = a?.label ?: NA_LABEL
                    )
                    Text(
                        text = "Оценка основана на длительности сеансов и частоте смены приложений. Телефон не измеряет концентрацию напрямую.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = KagamiSpace.xs)
                    ) {
                        KagamiKeyValueRow("смен приложений в час", a?.avgSwitchesPerHour?.let { "$it / час" } ?: NA_LABEL)
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("входов в телефон в день", a?.avgUnlocksPerDay?.let { "$it раз" } ?: NA_LABEL)
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("средняя длина захода", a?.avgSessionMs?.let { TelemetryFormatters.formatDurationCompact(it) } ?: NA_LABEL)
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("экранное время в день", a?.avgScreenTimeMs?.let { TelemetryFormatters.formatDurationCompact(it) } ?: NA_LABEL)
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("доля ночью (00–06)", a?.nightSharePct?.let { "$it%" } ?: NA_LABEL)
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("дней в расчёте", "${a?.sampleDays ?: 0}")
                    }
                }
                PortraitTopic.MUSIC -> {
                    val m = portrait?.music
                    SheetTopicHeader(
                        glyph = KagamiGlyph.VINYL,
                        title = "Музыка",
                        value = m?.label ?: NA_LABEL
                    )
                    Text(
                        text = if (m?.hasData == true)
                            "Учитываем повторы, время прослушивания и количество разных треков."
                        else "Для оценки нужны 25 минут музыки и хотя бы пять запусков.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = KagamiSpace.xs)
                    ) {
                        KagamiKeyValueRow("всего прослушано", m?.totalListeningMs?.takeIf { it > 0L }?.let { TelemetryFormatters.formatDurationCompact(it) } ?: NA_LABEL)
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("повторов на трек", m?.repeatRatio?.let { "${it}×" } ?: NA_LABEL)
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("уникальных треков", if ((m?.uniqueTracks ?: 0) > 0) "${m?.uniqueTracks}" else NA_LABEL)
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("пиковый час", m?.peakHour?.let { String.format(Locale.US, "%02d:00", it) } ?: NA_LABEL)
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("активных дней", if ((m?.activeMusicDays ?: 0) > 0) "${m?.activeMusicDays}" else NA_LABEL)
                    }
                }
                PortraitTopic.MOVEMENT -> {
                    val mv = portrait?.movement
                    SheetTopicHeader(
                        glyph = KagamiGlyph.FOOTSTEPS,
                        title = "Движение",
                        value = mv?.avgStepsPerDay?.let { "${TelemetryFormatters.formatCount(it)} / день" } ?: NA_LABEL
                    )
                    Text(
                        text = "Среднее учитывает только дни, когда шагомер зарегистрировал шаги. Для расчёта нужны хотя бы два таких дня.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = KagamiSpace.xs)
                    ) {
                        KagamiKeyValueRow("в среднем за день", mv?.avgStepsPerDay?.let { "${TelemetryFormatters.formatCount(it)} шагов" } ?: NA_LABEL)
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("лучший день", mv?.bestDaySteps?.let { "${TelemetryFormatters.formatCount(it)} шагов" } ?: NA_LABEL)
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("дней с замерами", "${mv?.sampleDays ?: 0}")
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetTopicHeader(
    glyph: KagamiGlyph,
    title: String,
    value: String
) {
    val colors = LocalKagamiColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            KagamiGlyphIcon(glyph = glyph, color = colors.ink, size = 18.dp)
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.ink,
                maxLines = 1,
                softWrap = false
            )
        }
        Text(
            text = if (value == NA_LABEL) "Мало данных" else value,
            style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = PlexMonoFamily,
                fontFeatureSettings = "tnum"
            ),
            color = colors.accent,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun Observation(
    glyph: KagamiGlyph,
    title: String,
    value: String?,
    detail: String,
    onClick: () -> Unit
) {
    val colors = LocalKagamiColors.current
    Row(
        Modifier.fillMaxWidth().clip(kagamiControlShape()).clickable(onClick = onClick)
            .padding(vertical = 13.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        KagamiGlyphIcon(glyph, if (value != null) colors.accent else colors.muted, size = 23.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = if (value == null) colors.ink else colors.muted,
                style = MaterialTheme.typography.bodyMedium)
            if (value != null) Text(value, color = colors.ink, style = MaterialTheme.typography.titleLarge)
            Text(detail, color = colors.muted, style = MaterialTheme.typography.bodySmall)
        }
        KagamiGlyphIcon(KagamiGlyph.CHEVRON_RIGHT, colors.muted)
    }
}
