package dev.kagami.telemetry.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.sp
import dev.kagami.telemetry.data.profile.KagamiBadge
import dev.kagami.telemetry.data.profile.NA_LABEL
import dev.kagami.telemetry.data.profile.ProfileInsightsEngine
import dev.kagami.telemetry.ui.components.Badge3DViewerSheet
import dev.kagami.telemetry.ui.components.BadgeThumbnailTile
import dev.kagami.telemetry.ui.components.KagamiAuraHeaderBackdrop
import dev.kagami.telemetry.ui.components.KagamiGlyph
import dev.kagami.telemetry.ui.components.KagamiGlyphIcon
import dev.kagami.telemetry.ui.components.KagamiKeyValueRow
import dev.kagami.telemetry.ui.components.KagamiListDivider
import dev.kagami.telemetry.ui.components.KagamiMirrorCard
import dev.kagami.telemetry.ui.components.KagamiPill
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
    var onlyUnlockedBadges by rememberSaveable { mutableStateOf(false) }
    var inspectedBadge by remember { mutableStateOf<KagamiBadge?>(null) }

    val visibleBadges = remember(state.badges, onlyUnlockedBadges) {
        if (onlyUnlockedBadges) state.badges.filter { it.unlocked } else state.badges
    }
    val unlockedCount = remember(state.badges) { state.badges.count { it.unlocked } }

    Box(modifier = modifier.fillMaxSize()) {
        KagamiAuraHeaderBackdrop()

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = KagamiSpace.edge,
                vertical = KagamiSpace.lg
            ),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.md)
        ) {
            // 1. Minimal header
            item(key = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        text = "профиль",
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.ink,
                        maxLines = 1,
                        softWrap = false
                    )
                    val trackedLabel = if (portrait != null && portrait.totalTrackedDays > 0) {
                        TelemetryFormatters.formatDaysRu(portrait.totalTrackedDays)
                    } else {
                        NA_LABEL
                    }
                    Text(
                        text = trackedLabel,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = PlexMonoFamily,
                            fontFeatureSettings = "tnum"
                        ),
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
            }

            // 2. Behavioral identity 2x2 grid inside KagamiMirrorCard
            item(key = "portrait_card") {
                KagamiMirrorCard(emphasized = true) {
                    val chrono = portrait?.chronotype
                    val att = portrait?.attention
                    val mus = portrait?.music
                    val mov = portrait?.movement

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                    ) {
                        PortraitTile(
                            glyph = KagamiGlyph.MOON,
                            title = "хронотип",
                            value = chrono?.label ?: NA_LABEL,
                            detail = chrono?.detail ?: NA_LABEL,
                            active = chrono?.hasData == true,
                            modifier = Modifier.weight(1f)
                        )
                        PortraitTile(
                            glyph = KagamiGlyph.SPARK,
                            title = "фокус",
                            value = att?.label ?: NA_LABEL,
                            detail = att?.detail ?: NA_LABEL,
                            active = att?.hasData == true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(Modifier.height(KagamiSpace.sm))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                    ) {
                        PortraitTile(
                            glyph = KagamiGlyph.VINYL,
                            title = "в музыке",
                            value = mus?.label ?: NA_LABEL,
                            detail = mus?.detail ?: NA_LABEL,
                            active = mus?.hasData == true,
                            modifier = Modifier.weight(1f)
                        )
                        val stepsValue = mov?.avgStepsPerDay?.let {
                            "${TelemetryFormatters.formatCount(it)}/д"
                        } ?: NA_LABEL
                        val stepsDetail = mov?.bestDaySteps?.let {
                            "макс. ${TelemetryFormatters.formatCount(it)}"
                        } ?: "нужно 2 дня"
                        PortraitTile(
                            glyph = KagamiGlyph.FOOTSTEPS,
                            title = "движение",
                            value = stepsValue,
                            detail = stepsDetail,
                            active = mov?.hasData == true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 3. Interactive 3D Badges Collection (Lane-inspired inspection, zero circulation)
            if (state.badges.isNotEmpty()) {
                item(key = "badges_collection") {
                    Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)) {
                        KagamiSectionHeader(
                            glyph = KagamiGlyph.SPARK,
                            title = "коллекция",
                            trailing = {
                                Text(
                                    text = "$unlockedCount / ${state.badges.size}",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = PlexMonoFamily,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = if (unlockedCount > 0) colors.accent else colors.faint,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            KagamiPill(
                                label = "все",
                                selected = !onlyUnlockedBadges,
                                onClick = { onlyUnlockedBadges = false }
                            )
                            KagamiPill(
                                label = "получены ($unlockedCount)",
                                selected = onlyUnlockedBadges,
                                onClick = { onlyUnlockedBadges = true }
                            )
                        }

                        if (visibleBadges.isEmpty()) {
                            Text(
                                text = "пока нет открытых бейджей",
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

            // 4. 7-day rhythm matrix
            item(key = "week_matrix") {
                WeekRhythmMatrix(
                    days = weekDays,
                    onSelectDate = onSelectDateFromWeek
                )
            }

            // 5. Music taste — artist chips + volume stats inside Mirror Card
            item(key = "music_taste") {
                val mus = portrait?.music
                KagamiMirrorCard {
                    KagamiSectionHeader(
                        glyph = KagamiGlyph.VINYL,
                        title = "музыкальный вкус",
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
                                    text = "открыть",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.accent,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                KagamiGlyphIcon(KagamiGlyph.ARROW_RIGHT, colors.accent, size = 13.dp)
                            }
                        }
                    )
                    Spacer(Modifier.height(KagamiSpace.sm))

                    val totalText = if (mus != null && mus.totalListeningMs > 0L) {
                        TelemetryFormatters.formatDurationCompact(mus.totalListeningMs)
                    } else NA_LABEL
                    val freqText = if (mus != null && mus.activeMusicDays > 0) {
                        val avg = mus.avgPerMusicDayMs?.let { TelemetryFormatters.formatDurationCompact(it) } ?: NA_LABEL
                        "${mus.activeMusicDays} дн. · ~$avg/д"
                    } else NA_LABEL
                    val peakText = mus?.peakHour?.let {
                        String.format(Locale.US, "%02d:00", it)
                    } ?: NA_LABEL
                    val vol = mus?.volumeProfile
                    val volumeText = when {
                        vol != null && vol.avgPct != null && vol.peakPct != null ->
                            "ср. ${vol.avgPct}% · пик ${vol.peakPct}%"
                        state.avgMusicVolumePct != null && state.peakMusicVolumePct != null ->
                            "ср. ${state.avgMusicVolumePct}% · пик ${state.peakMusicVolumePct}%"
                        state.avgMusicVolumePct != null -> "${state.avgMusicVolumePct}%"
                        else -> NA_LABEL
                    }
                    val volumeSplitText = buildList {
                        vol?.headphonesAvgPct?.let { add("наушн. $it%") }
                        vol?.speakerAvgPct?.let { add("динам. $it%") }
                    }.joinToString(" · ").ifEmpty { null }
                    val volumeDayNightText = buildList {
                        vol?.dayAvgPct?.let { add("день $it%") }
                        vol?.nightAvgPct?.let { add("ночь $it%") }
                    }.joinToString(" · ").ifEmpty { null }
                    val catalogText = if (mus != null && mus.uniqueTracks > 0) {
                        "${mus.uniqueTracks} трек. · ${mus.likedCount} люб."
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
                        KagamiKeyValueRow("громк. ритм", volumeDayNightText, valueColor = colors.muted)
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
                                        .background(colors.background.copy(alpha = 0.65f))
                                        .border(
                                            width = 0.75.dp,
                                            color = if (idx == 0) colors.accent.copy(alpha = 0.65f) else colors.line.copy(alpha = 0.5f),
                                            shape = chipShape
                                        )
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

            // 6. Sleep & focus profile metrics inside Mirror Card
            item(key = "sleep_focus_details") {
                val chrono = portrait?.chronotype
                val att = portrait?.attention
                KagamiMirrorCard {
                    KagamiSectionHeader(
                        glyph = KagamiGlyph.MOON,
                        title = "сон и ритм"
                    )
                    Spacer(Modifier.height(KagamiSpace.sm))

                    val bedText = chrono?.medianSleepStartMin?.let { ProfileInsightsEngine.formatClockMin(it) } ?: NA_LABEL
                    val wakeText = chrono?.medianWakeMin?.let { ProfileInsightsEngine.formatClockMin(it) } ?: NA_LABEL
                    val avgSleepText = chrono?.avgSleepMs?.let { TelemetryFormatters.formatDurationCompact(it) } ?: NA_LABEL
                    val peakActText = chrono?.peakActivityHour?.let { String.format(Locale.US, "%02d:00", it) } ?: NA_LABEL
                    val avgScreenText = att?.avgScreenTimeMs?.let { TelemetryFormatters.formatDurationCompact(it) } ?: NA_LABEL
                    val nightShareText = att?.nightSharePct?.let { "$it%" } ?: NA_LABEL

                    KagamiKeyValueRow("засыпание", bedText, valueColor = if (bedText != NA_LABEL) colors.ink else colors.faint)
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("подъём", wakeText, valueColor = if (wakeText != NA_LABEL) colors.ink else colors.faint)
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("средний сон", avgSleepText, valueColor = if (avgSleepText != NA_LABEL) colors.accent else colors.faint)
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("экран / день", avgScreenText, valueColor = if (avgScreenText != NA_LABEL) colors.ink else colors.faint)
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("пик дня", peakActText, valueColor = if (peakActText != NA_LABEL) colors.ink else colors.faint)
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("ночью (00–06)", nightShareText, valueColor = if (nightShareText != NA_LABEL) colors.ink else colors.faint)
                }
            }

            item(key = "bottom_pad") {
                Spacer(Modifier.height(KagamiSpace.lg))
            }
        }
    }

    inspectedBadge?.let { badge ->
        Badge3DViewerSheet(
            badge = badge,
            onDismiss = { inspectedBadge = null }
        )
    }
}

@Composable
private fun PortraitTile(
    glyph: KagamiGlyph,
    title: String,
    value: String,
    detail: String,
    active: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    Column(
        modifier = modifier
            .clip(kagamiControlShape())
            .background(colors.background.copy(alpha = 0.60f))
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            KagamiGlyphIcon(
                glyph = glyph,
                color = if (active) colors.accent else colors.faint,
                accentColor = colors.accent,
                size = 13.dp
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = colors.muted,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum"
            ),
            color = if (active) colors.ink else colors.faint,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontFamily = PlexMonoFamily,
                fontFeatureSettings = "tnum"
            ),
            color = colors.muted,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}
