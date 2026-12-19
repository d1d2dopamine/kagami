package dev.kagami.telemetry.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.data.profile.NA_LABEL
import dev.kagami.telemetry.data.profile.ProfileInsightsEngine
import dev.kagami.telemetry.ui.components.KagamiBracketDirection
import dev.kagami.telemetry.ui.components.KagamiDashedRule
import dev.kagami.telemetry.ui.components.KagamiEditorialBracket
import dev.kagami.telemetry.ui.components.KagamiGlyph
import dev.kagami.telemetry.ui.components.KagamiGlyphIcon
import dev.kagami.telemetry.ui.components.KagamiKeyValueRow
import dev.kagami.telemetry.ui.components.KagamiListDivider
import dev.kagami.telemetry.ui.components.KagamiSectionHeader
import dev.kagami.telemetry.ui.components.TelemetryFormatters
import dev.kagami.telemetry.ui.components.TrackCoverArt
import dev.kagami.telemetry.ui.components.WeekRhythmMatrix
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import dev.kagami.telemetry.ui.theme.kagamiControlShape
import java.time.LocalDate
import java.util.Locale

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

    LazyColumn(
        modifier = modifier.fillMaxSize(),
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

        // 2. Behavioral identity grid inside ikna editorial brackets (zero duplication of Today)
        item(key = "portrait_card") {
            Column(modifier = Modifier.fillMaxWidth()) {
                KagamiEditorialBracket(direction = KagamiBracketDirection.DOWN)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = KagamiSpace.xs, vertical = KagamiSpace.sm),
                    verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                ) {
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
                KagamiEditorialBracket(direction = KagamiBracketDirection.UP)
            }
        }

        // 3. 7-day rhythm matrix (moved here from Today)
        item(key = "week_matrix") {
            WeekRhythmMatrix(
                days = weekDays,
                onSelectDate = onSelectDateFromWeek
            )
        }

        item(key = "div_music") { KagamiDashedRule() }

        // 4. Music taste & frequency profile (always visible even in Recording Mode per user's choice)
        item(key = "music_taste") {
            val mus = portrait?.music
            Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)) {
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
                                text = "библиотека",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.accent,
                                maxLines = 1,
                                softWrap = false
                            )
                            KagamiGlyphIcon(KagamiGlyph.ARROW_RIGHT, colors.accent, size = 13.dp)
                        }
                    }
                )

                val totalText = if (mus != null && mus.totalListeningMs > 0L) {
                    TelemetryFormatters.formatDuration(mus.totalListeningMs)
                } else NA_LABEL
                val freqText = if (mus != null && mus.activeMusicDays > 0) {
                    val avg = mus.avgPerMusicDayMs?.let { TelemetryFormatters.formatDurationCompact(it) } ?: NA_LABEL
                    "${mus.activeMusicDays} дн. · ~$avg/д"
                } else NA_LABEL
                val peakText = mus?.peakHour?.let {
                    String.format(Locale.US, "%02d:00", it)
                } ?: NA_LABEL
                val catalogText = if (mus != null && mus.uniqueTracks > 0) {
                    "${mus.uniqueTracks} треков · ${mus.likedCount} любим."
                } else NA_LABEL

                KagamiKeyValueRow("всего прослушано", totalText, valueColor = if (totalText != NA_LABEL) colors.accent else colors.faint)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("частота", freqText, valueColor = if (freqText != NA_LABEL) colors.ink else colors.faint)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("пик прослушиваний", peakText, valueColor = if (peakText != NA_LABEL) colors.ink else colors.faint)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("каталог", catalogText, valueColor = if (catalogText != NA_LABEL) colors.ink else colors.faint)

                val topArtists = mus?.topArtists.orEmpty().take(3)
                if (topArtists.isNotEmpty()) {
                    Spacer(Modifier.height(KagamiSpace.xs))
                    Text(
                        text = "топ исполнителей",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false
                    )
                    topArtists.forEachIndexed { idx, artist ->
                        val lead = artist.tracks.maxByOrNull { it.totalMs }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onOpenMusic)
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                        ) {
                            TrackCoverArt(
                                artist = lead?.artist ?: artist.name,
                                title = lead?.title,
                                packageName = lead?.packageName,
                                size = 32.dp
                            )
                            Text(
                                text = artist.name.lowercase(Locale.getDefault()),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.ink,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = TelemetryFormatters.formatDurationCompact(artist.totalMs),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = PlexMonoFamily,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = if (idx == 0) colors.accent else colors.muted,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        if (idx < topArtists.lastIndex) {
                            KagamiListDivider(verticalPadding = 0.dp)
                        }
                    }
                }

                val topTracks = mus?.topTracks.orEmpty().take(3)
                if (topTracks.isNotEmpty()) {
                    Spacer(Modifier.height(KagamiSpace.xs))
                    Text(
                        text = "на репите",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false
                    )
                    topTracks.forEachIndexed { idx, track ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onOpenMusic)
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                        ) {
                            TrackCoverArt(
                                artist = track.artist,
                                title = track.title,
                                packageName = track.packageName,
                                size = 32.dp
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(1.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(
                                        text = track.title.lowercase(Locale.getDefault()),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.ink,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (track.liked) {
                                        KagamiGlyphIcon(
                                            glyph = KagamiGlyph.HEART_FILLED,
                                            color = colors.accent,
                                            accentColor = colors.accent,
                                            size = 11.dp
                                        )
                                    }
                                }
                                if (track.artist.isNotBlank()) {
                                    Text(
                                        text = track.artist.lowercase(Locale.getDefault()),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.muted,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Spacer(Modifier.width(KagamiSpace.xs))
                            Text(
                                text = TelemetryFormatters.formatDurationCompact(track.totalMs),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = PlexMonoFamily,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = if (idx == 0) colors.ink else colors.muted,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        if (idx < topTracks.lastIndex) {
                            KagamiListDivider(verticalPadding = 0.dp)
                        }
                    }
                }
            }
        }

        item(key = "div_sleep_focus") { KagamiDashedRule() }

        // 5. Sleep & focus profile metrics (honest н/д when insufficient data)
        item(key = "sleep_focus_details") {
            val chrono = portrait?.chronotype
            val att = portrait?.attention
            Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.xs)) {
                KagamiSectionHeader(
                    glyph = KagamiGlyph.MOON,
                    title = "сон и ритм"
                )
                Spacer(Modifier.height(2.dp))

                val bedText = chrono?.medianSleepStartMin?.let { ProfileInsightsEngine.formatClockMin(it) } ?: NA_LABEL
                val wakeText = chrono?.medianWakeMin?.let { ProfileInsightsEngine.formatClockMin(it) } ?: NA_LABEL
                val avgSleepText = chrono?.avgSleepMs?.let { TelemetryFormatters.formatDuration(it) } ?: NA_LABEL
                val peakActText = chrono?.peakActivityHour?.let { String.format(Locale.US, "%02d:00", it) } ?: NA_LABEL
                val avgScreenText = att?.avgScreenTimeMs?.let { TelemetryFormatters.formatDuration(it) } ?: NA_LABEL
                val nightShareText = att?.nightSharePct?.let { "$it%" } ?: NA_LABEL

                KagamiKeyValueRow("засыпание (медиана)", bedText, valueColor = if (bedText != NA_LABEL) colors.ink else colors.faint)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("пробуждение (медиана)", wakeText, valueColor = if (wakeText != NA_LABEL) colors.ink else colors.faint)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("средний сон", avgSleepText, valueColor = if (avgSleepText != NA_LABEL) colors.accent else colors.faint)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("средний экран / день", avgScreenText, valueColor = if (avgScreenText != NA_LABEL) colors.ink else colors.faint)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("пик активности", peakActText, valueColor = if (peakActText != NA_LABEL) colors.ink else colors.faint)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("ночной экран (00–06)", nightShareText, valueColor = if (nightShareText != NA_LABEL) colors.ink else colors.faint)
            }
        }

        item(key = "bottom_pad") {
            Spacer(Modifier.height(KagamiSpace.lg))
        }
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
            .background(colors.panel)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            KagamiGlyphIcon(
                glyph = glyph,
                color = if (active) colors.accent else colors.faint,
                accentColor = colors.accent,
                size = 14.dp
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
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            color = if (active) colors.ink else colors.faint,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.labelSmall.copy(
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
