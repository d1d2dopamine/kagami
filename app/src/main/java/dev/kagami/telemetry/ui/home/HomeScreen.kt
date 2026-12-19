package dev.kagami.telemetry.ui.home

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.collector.DailyScrollSummary
import dev.kagami.telemetry.collector.VideoPlaybackBreakdown
import dev.kagami.telemetry.data.db.AppDurationRow
import dev.kagami.telemetry.data.export.SmartMediaTrackSummary
import dev.kagami.telemetry.ui.components.AppBadgeIcon
import dev.kagami.telemetry.ui.components.DayRhythmStrip
import dev.kagami.telemetry.ui.components.DeviceStatusIconStrip
import dev.kagami.telemetry.ui.components.KagamiBracketDirection
import dev.kagami.telemetry.ui.components.KagamiDashedRule
import dev.kagami.telemetry.ui.components.KagamiEditorialBracket
import dev.kagami.telemetry.ui.components.KagamiGlyph
import dev.kagami.telemetry.ui.components.KagamiGlyphIcon
import dev.kagami.telemetry.ui.components.KagamiListDivider
import dev.kagami.telemetry.ui.components.KagamiPrimaryButton
import dev.kagami.telemetry.ui.components.KagamiSecondaryButton
import dev.kagami.telemetry.ui.components.KagamiSegmentedControl
import dev.kagami.telemetry.ui.components.KagamiTextAction
import dev.kagami.telemetry.ui.components.KagamiStatusDot
import dev.kagami.telemetry.ui.components.KagamiWell
import dev.kagami.telemetry.ui.components.TelemetryFormatters
import dev.kagami.telemetry.ui.components.WeekRhythmMatrix
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import dev.kagami.telemetry.ui.theme.kagamiCompactShape
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val QUICK_MOOD_TAGS = listOf(
    "лёг спать", "проснулся", "гиперфокус", "перегруз", "прогулка", "препарат"
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    state: HomeUiState,
    moodTagsEnabled: Boolean,
    mediaTrackingEnabled: Boolean,
    scrollTrackingEnabled: Boolean,
    onOpenMusic: () -> Unit,
    onSetPeriodMode: (HomePeriodMode) -> Unit,
    onSelectDateFromWeek: (LocalDate) -> Unit,
    onCollectNow: () -> Unit,
    onPreviousDay: () -> Unit,
    onNextDay: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onSaveMoodTag: (Int?, Int?, Int?, List<String>, String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val summary = state.daySummary
    val attention = summary?.attention
    val week = state.weekOverview
    val dateLabel = remember(state.selectedDate, state.periodMode) {
        val ru = Locale("ru")
        val shortFmt = DateTimeFormatter.ofPattern("d MMM", ru)
        if (state.periodMode == HomePeriodMode.WEEK) {
            val start = state.selectedDate.minusDays(6)
            "${start.format(shortFmt)} — ${state.selectedDate.format(shortFmt)}"
        } else {
            val today = LocalDate.now()
            when (state.selectedDate) {
                today -> "сегодня · ${state.selectedDate.format(shortFmt)}"
                today.minusDays(1) -> "вчера · ${state.selectedDate.format(shortFmt)}"
                else -> state.selectedDate.format(DateTimeFormatter.ofPattern("d MMMM, EEE", ru))
            }
        }
    }

    var moodComposerOpen by remember { mutableStateOf(false) }

    PullToRefreshBox(
        isRefreshing = state.isSyncing,
        onRefresh = onCollectNow,
        modifier = modifier.fillMaxSize()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = KagamiSpace.edge,
                vertical = KagamiSpace.lg
            ),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.md)
        ) {
            // 1. Calm top header: kagami wordmark + subtle date switcher
            item(key = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                    ) {
                        KagamiGlyphIcon(
                            glyph = KagamiGlyph.MIRROR,
                            color = colors.ink,
                            accentColor = colors.accent,
                            size = 18.dp
                        )
                        Text(
                            text = "kagami",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.ink
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(kagamiCompactShape())
                                .clickable(onClick = onPreviousDay),
                            contentAlignment = Alignment.Center
                        ) {
                            KagamiGlyphIcon(
                                glyph = KagamiGlyph.CHEVRON_LEFT,
                                color = colors.muted,
                                size = 16.dp,
                                contentDescription = "Предыдущий день"
                            )
                        }
                        Text(
                            text = dateLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.muted
                        )
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(kagamiCompactShape())
                                .clickable(enabled = !state.isToday, onClick = onNextDay),
                            contentAlignment = Alignment.Center
                        ) {
                            KagamiGlyphIcon(
                                glyph = KagamiGlyph.CHEVRON_RIGHT,
                                color = if (state.isToday) colors.line else colors.muted,
                                size = 16.dp,
                                contentDescription = "Следующий день"
                            )
                        }
                    }
                }
            }

            // Quiet day / week switcher
            item(key = "period_switch") {
                KagamiSegmentedControl(
                    options = listOf(
                        HomePeriodMode.DAY to "день",
                        HomePeriodMode.WEEK to "неделя"
                    ),
                    selected = state.periodMode,
                    onSelect = onSetPeriodMode
                )
            }

            // Compact icon-only device status row (plus optional home/away Wi-Fi label when configured)
            if (state.periodMode == HomePeriodMode.DAY && state.isToday && state.latestSnapshotMeta != null) {
                item(key = "status_icons") {
                    DeviceStatusIconStrip(
                        snap = state.latestSnapshotMeta,
                        homePresence = state.homePresence,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }

            if (state.permissions != null && !state.permissions.usageStatsGranted) {
                item(key = "permission_notice") {
                    KagamiWell {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                        ) {
                            KagamiStatusDot(colors.danger)
                            Text(
                                text = "нет доступа к статистике экрана",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.ink
                            )
                        }
                        Spacer(Modifier.height(KagamiSpace.sm))
                        Text(
                            text = "Откройте мастер настройки — внутри есть пошаговый обход «Ограниченных настроек» Android 13–16.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.muted
                        )
                        Spacer(Modifier.height(KagamiSpace.md))
                        KagamiPrimaryButton(
                            label = "Настроить доступ",
                            onClick = onOpenOnboarding,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            if (state.periodMode == HomePeriodMode.DAY) {
                // 2. DAY MODE — Editorial bracketed hero with 7-day baseline deltas
                item(key = "hero_bracket_day") {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        KagamiEditorialBracket(direction = KagamiBracketDirection.DOWN)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = KagamiSpace.sm, vertical = KagamiSpace.sm)
                        ) {
                            val currentScreenMs = attention?.screenTimeMs ?: 0L
                            val screenDeltaLabel = state.baseline?.let { base ->
                                if (currentScreenMs > 0L) {
                                    TelemetryFormatters.formatDeltaDuration(base.screenTimeDeltaMs(currentScreenMs))
                                } else null
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                Text(
                                    text = TelemetryFormatters.formatDuration(currentScreenMs),
                                    style = MaterialTheme.typography.displayMedium,
                                    color = colors.ink
                                )
                                if (screenDeltaLabel != null) {
                                    val deltaMs = state.baseline?.screenTimeDeltaMs(currentScreenMs) ?: 0L
                                    Text(
                                        text = screenDeltaLabel,
                                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = PlexMonoFamily),
                                        color = if (deltaMs < -5L * 60_000L) colors.ok else colors.muted,
                                        modifier = Modifier.padding(bottom = 6.dp)
                                    )
                                }
                            }

                            val sleep = attention?.sleepEstimate
                            if (sleep != null) {
                                Spacer(Modifier.height(KagamiSpace.sm))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    KagamiGlyphIcon(
                                        glyph = KagamiGlyph.MOON,
                                        color = colors.accent,
                                        size = 14.dp
                                    )
                                    val sleepRange = "${TelemetryFormatters.formatTimeHm(sleep.startMs)}–${TelemetryFormatters.formatTimeHm(sleep.endMs)}"
                                    val nightNote = if (sleep.nightChecksCount > 0) " · ${sleep.nightChecksCount} ночн." else ""
                                    Text(
                                        text = "сон $sleepRange · ${TelemetryFormatters.formatDuration(sleep.durationMs)}$nightNote",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.muted
                                    )
                                }
                            } else if (state.lastFeedback != null) {
                                Spacer(Modifier.height(KagamiSpace.xs))
                                Text(
                                    text = state.lastFeedback,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.danger
                                )
                            }

                            Spacer(Modifier.height(KagamiSpace.lg))

                            val currentSteps = summary?.steps ?: 0
                            val stepsDeltaLabel = state.baseline?.let { base ->
                                if (currentSteps > 0) {
                                    TelemetryFormatters.formatDeltaSteps(base.stepsDelta(currentSteps))
                                } else null
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                val emptySub = if ((attention?.emptyChecksCount ?: 0) > 0) {
                                    "пустых ${attention?.emptyChecksCount}"
                                } else {
                                    "разбл."
                                }
                                QuietFigure(
                                    value = TelemetryFormatters.formatCount(attention?.unlockCount ?: 0),
                                    label = emptySub
                                )
                                QuietFigure(
                                    value = if ((attention?.avgSessionMs ?: 0L) > 0L) {
                                        TelemetryFormatters.formatDuration(attention?.avgSessionMs ?: 0L)
                                    } else "—",
                                    label = "ср. сессия"
                                )
                                QuietFigure(
                                    value = if ((attention?.switchesPerHour ?: 0.0) > 0.0) {
                                        "${attention?.switchesPerHour}"
                                    } else "0",
                                    label = "перекл./ч"
                                )
                                QuietFigure(
                                    value = TelemetryFormatters.formatCount(currentSteps),
                                    label = stepsDeltaLabel ?: "шагов"
                                )
                            }
                        }
                        KagamiEditorialBracket(direction = KagamiBracketDirection.UP)
                    }
                }

                // 3. Quiet opt-in scroll & storefront summary (neutral numbers only, hidden by default)
                val dayScroll = state.dayScrollSummary
                if (scrollTrackingEnabled && dayScroll != null && dayScroll.browseTotalMs > 0L) {
                    item(key = "day_scroll_summary") {
                        QuietScrollSummaryRow(
                            prefix = "скролл",
                            scroll = dayScroll
                        )
                    }
                }

                // 3b. Interactive 24-hour day rhythm mirror
                item(key = "day_rhythm") {
                    DayRhythmStrip(
                        buckets = summary?.hourlyRhythm.orEmpty(),
                        isToday = state.isToday
                    )
                }

                // 4. Optional passive media sessions (ONLY visible when opted in)
                if (mediaTrackingEnabled) {
                    item(key = "day_media_opt_in") {
                        MediaSessionsSection(
                            title = "медиа",
                            totalPlayedMs = summary?.totalMediaPlayedMs ?: 0L,
                            tracks = summary?.smartMediaTracks.orEmpty(),
                            onOpenMusic = onOpenMusic,
                            accessGranted = state.permissions?.notificationAccessGranted == true
                        )
                    }
                }

                // 5. Optional mood tags (ONLY visible when opted in)
                if (moodTagsEnabled && state.isToday) {
                    item(key = "mood_opt_in") {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            KagamiDashedRule()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { moodComposerOpen = !moodComposerOpen }
                                    .padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "метка состояния",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.ink
                                )
                                KagamiGlyphIcon(
                                    glyph = if (moodComposerOpen) KagamiGlyph.CHEVRON_DOWN else KagamiGlyph.PLUS,
                                    color = colors.accent,
                                    size = 16.dp
                                )
                            }
                            AnimatedVisibility(visible = moodComposerOpen) {
                                QuickMoodPanel(
                                    onSave = { e, a, f, tags ->
                                        onSaveMoodTag(e, a, f, tags, null)
                                        moodComposerOpen = false
                                    }
                                )
                            }
                        }
                    }
                }

                item(key = "apps_divider") {
                    KagamiDashedRule()
                }

                // 6. Day apps — lowercase names preceded by 15.dp rounded square icon badges
                val topApps = summary?.topApps.orEmpty()
                item(key = "apps_section") {
                    AppsUsageSection(
                        title = "приложения",
                        apps = topApps,
                        videoBreakdowns = if (mediaTrackingEnabled) {
                            state.dayScrollSummary?.videoBreakdowns.orEmpty()
                        } else {
                            emptyMap()
                        },
                        emptyText = if (state.isToday) {
                            "Потяните экран вниз, чтобы подтянуть свежие данные дня."
                        } else {
                            "За этот день записей нет."
                        }
                    )
                }
            } else {
                // WEEK MODE — 7-day average hero + 7-day sleep & activity matrix + 7-day top apps
                val weekSummary = week?.summary
                item(key = "hero_bracket_week") {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        KagamiEditorialBracket(direction = KagamiBracketDirection.DOWN)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = KagamiSpace.sm, vertical = KagamiSpace.sm)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                Text(
                                    text = TelemetryFormatters.formatDuration(weekSummary?.avgScreenTimeMs ?: 0L),
                                    style = MaterialTheme.typography.displayMedium,
                                    color = colors.ink
                                )
                                Text(
                                    text = "в среднем / день",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.muted,
                                    modifier = Modifier.padding(bottom = 6.dp)
                                )
                            }

                            val avgSleep = weekSummary?.avgSleepDurationMs
                            if (avgSleep != null) {
                                Spacer(Modifier.height(KagamiSpace.sm))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    KagamiGlyphIcon(
                                        glyph = KagamiGlyph.MOON,
                                        color = colors.accent,
                                        size = 14.dp
                                    )
                                    Text(
                                        text = "средний сон · ${TelemetryFormatters.formatDuration(avgSleep)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.muted
                                    )
                                }
                            }

                            Spacer(Modifier.height(KagamiSpace.lg))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                QuietFigure(
                                    value = TelemetryFormatters.formatCount(weekSummary?.avgUnlocks ?: 0),
                                    label = "разбл./д"
                                )
                                QuietFigure(
                                    value = TelemetryFormatters.formatCount(weekSummary?.avgSwitches ?: 0),
                                    label = "перекл./д"
                                )
                                QuietFigure(
                                    value = TelemetryFormatters.formatCount(weekSummary?.avgSteps ?: 0),
                                    label = "шагов/д"
                                )
                                QuietFigure(
                                    value = "${weekSummary?.activeDaysCount ?: 0}/7",
                                    label = "акт. дн."
                                )
                            }
                        }
                        KagamiEditorialBracket(direction = KagamiBracketDirection.UP)
                    }
                }

                val weekScroll = state.weekScrollSummary
                if (scrollTrackingEnabled && weekScroll != null && weekScroll.browseTotalMs > 0L) {
                    item(key = "week_scroll_summary") {
                        QuietScrollSummaryRow(
                            prefix = "скролл за 7 дн.",
                            scroll = weekScroll
                        )
                    }
                }

                item(key = "week_matrix") {
                    WeekRhythmMatrix(
                        days = weekSummary?.days.orEmpty(),
                        onSelectDate = onSelectDateFromWeek
                    )
                }

                if (mediaTrackingEnabled) {
                    item(key = "week_media_opt_in") {
                        MediaSessionsSection(
                            title = "медиа за 7 дн.",
                            totalPlayedMs = week?.totalMediaPlayedMs ?: 0L,
                            tracks = week?.smartMediaTracks.orEmpty(),
                            onOpenMusic = onOpenMusic,
                            accessGranted = state.permissions?.notificationAccessGranted == true
                        )
                    }
                }

                item(key = "week_apps_divider") {
                    KagamiDashedRule()
                }

                item(key = "week_apps_section") {
                    AppsUsageSection(
                        title = "приложения за 7 дн.",
                        apps = week?.topApps.orEmpty(),
                        videoBreakdowns = if (mediaTrackingEnabled) {
                            state.weekScrollSummary?.videoBreakdowns.orEmpty()
                        } else {
                            emptyMap()
                        },
                        emptyText = "За последние 7 дней записей пока нет."
                    )
                }
            }

            item(key = "bottom_space") {
                Spacer(Modifier.height(KagamiSpace.lg))
            }
        }
    }
}

@Composable
private fun MediaSessionsSection(
    title: String,
    totalPlayedMs: Long,
    tracks: List<SmartMediaTrackSummary>,
    onOpenMusic: () -> Unit,
    accessGranted: Boolean
) {
    val colors = LocalKagamiColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        KagamiDashedRule()
        Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                ) {
                    KagamiGlyphIcon(
                        glyph = KagamiGlyph.HEADPHONES,
                        color = colors.accent,
                        size = 15.dp
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.ink
                    )
                }
                Text(
                    text = if (totalPlayedMs > 0L) TelemetryFormatters.formatDuration(totalPlayedMs) else "0 мин",
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = PlexMonoFamily),
                    color = if (totalPlayedMs > 0L) colors.accent else colors.faint
                )
            }

            if (!accessGranted && tracks.isEmpty()) {
                Text(
                    text = "Откройте «Музыку», чтобы разрешить запись новых треков.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.muted
                )
            } else if (tracks.isEmpty()) {
                Text(
                    text = "За этот период пока нет сохранённых треков.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.muted
                )
            } else {
                val visible = tracks.take(6)
                visible.forEachIndexed { idx, item ->
                    val trackTitle = item.displayTitle()
                    val metaBits = buildList {
                        if (item.liked) add("♥")
                        if (item.playCount > 1) add("×${item.playCount}")
                        if (item.maxConsecutivePlays >= 2) add("×${item.maxConsecutivePlays} подряд")
                        item.avgCompletionPct?.let { pct ->
                            if (pct > 0) add("$pct%")
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                            ) {
                                AppBadgeIcon(
                                    pkgName = item.pkgName,
                                    fallbackChar = trackTitle,
                                    size = 15.dp
                                )
                                Text(
                                    text = trackTitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(KagamiSpace.md))
                            Text(
                                text = TelemetryFormatters.formatDuration(item.totalPlayedMs),
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = PlexMonoFamily),
                                color = if (idx == 0) colors.ink else colors.muted
                            )
                        }
                        if (metaBits.isNotEmpty()) {
                            Text(
                                text = metaBits.joinToString(" · "),
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.muted,
                                modifier = Modifier.padding(start = 23.dp)
                            )
                        }
                    }
                    if (idx < visible.lastIndex) {
                        KagamiListDivider(verticalPadding = 2.dp)
                    }
                }
            }
            KagamiTextAction(
                label = "Все треки →", onClick = onOpenMusic, color = colors.accent
            )
        }
    }
}

@Composable
private fun QuietScrollSummaryRow(
    prefix: String,
    scroll: DailyScrollSummary
) {
    val colors = LocalKagamiColors.current
    val perAppText = scroll.perApp
        .filter { it.browseMs > 0L }
        .take(3)
        .joinToString(", ") { app ->
            "${app.label} ${TelemetryFormatters.formatDurationCompact(app.browseMs)}"
        }
    val headline = if (perAppText.isNotEmpty()) {
        "$prefix · ${TelemetryFormatters.formatDurationCompact(scroll.browseTotalMs)} ($perAppText)"
    } else {
        "$prefix · ${TelemetryFormatters.formatDurationCompact(scroll.browseTotalMs)}"
    }

    val details = buildList {
        if (scroll.browseLongSessions > 0) add("длинных ${scroll.browseLongSessions}")
        if (scroll.browseNightMs >= 60_000L) {
            add("ночью ${TelemetryFormatters.formatDurationCompact(scroll.browseNightMs)}")
        }
        if (scroll.browseBurstHours > 0) add("частых ч. ${scroll.browseBurstHours}")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = KagamiSpace.sm, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = headline,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = PlexMonoFamily),
            color = colors.muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (details.isNotEmpty()) {
            Text(
                text = details.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = colors.faint
            )
        }
    }
}

@Composable
private fun AppsUsageSection(
    title: String,
    apps: List<AppDurationRow>,
    videoBreakdowns: Map<String, VideoPlaybackBreakdown> = emptyMap(),
    emptyText: String
) {
    val colors = LocalKagamiColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink
            )
            if (apps.isNotEmpty()) {
                Text(
                    text = "${apps.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.faint
                )
            }
        }

        if (apps.isEmpty()) {
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted,
                modifier = Modifier.padding(vertical = KagamiSpace.sm)
            )
        } else {
            val maxMs = apps.maxOfOrNull { it.totalMs }?.coerceAtLeast(1L) ?: 1L
            apps.forEachIndexed { idx, app ->
                AppBadgeRow(
                    app = app,
                    fraction = (app.totalMs.toFloat() / maxMs.toFloat()).coerceIn(0.04f, 1f),
                    emphasized = idx == 0,
                    videoBreakdown = videoBreakdowns[app.pkgName]
                )
                if (idx < apps.lastIndex) {
                    KagamiListDivider(verticalPadding = 4.dp)
                }
            }
        }
    }
}

@Composable
private fun QuietFigure(
    value: String,
    label: String
) {
    val colors = LocalKagamiColors.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(fontFamily = PlexMonoFamily),
            color = colors.ink
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.muted
        )
    }
}

@Composable
private fun AppBadgeRow(
    app: AppDurationRow,
    fraction: Float,
    emphasized: Boolean,
    videoBreakdown: VideoPlaybackBreakdown? = null
) {
    val colors = LocalKagamiColors.current
    val rawName = app.label ?: app.pkgName.substringAfterLast('.')
    val lowercaseName = rawName.lowercase(Locale.getDefault())

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
            ) {
                AppBadgeIcon(
                    pkgName = app.pkgName,
                    fallbackChar = lowercaseName,
                    size = 15.dp
                )
                Text(
                    text = lowercaseName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(KagamiSpace.md))
            Text(
                text = TelemetryFormatters.formatDuration(app.totalMs),
                style = MaterialTheme.typography.labelLarge,
                color = if (emphasized) colors.ink else colors.muted
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.5.dp)
                .clip(kagamiCompactShape())
                .background(colors.line.copy(alpha = 0.35f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(2.5.dp)
                    .clip(kagamiCompactShape())
                    .background(if (emphasized) colors.accent else colors.muted.copy(alpha = 0.65f))
            )
        }
        if (videoBreakdown != null && videoBreakdown.hasVerifiedCoverage) {
            val parts = buildList {
                if (videoBreakdown.watchMs > 0L) {
                    add("просмотр ${TelemetryFormatters.formatDurationCompact(videoBreakdown.watchMs)}")
                }
                if (videoBreakdown.rapidFlipMs >= 60_000L) {
                    add("клипы ${TelemetryFormatters.formatDurationCompact(videoBreakdown.rapidFlipMs)}")
                }
                if (videoBreakdown.browseMs > 0L) {
                    add("лента ${TelemetryFormatters.formatDurationCompact(videoBreakdown.browseMs)}")
                }
            }
            if (parts.isNotEmpty()) {
                Text(
                    text = parts.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = PlexMonoFamily),
                    color = colors.muted
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickMoodPanel(
    onSave: (Int?, Int?, Int?, List<String>) -> Unit
) {
    val colors = LocalKagamiColors.current
    var energy by remember { mutableStateOf<Int?>(null) }
    var focus by remember { mutableStateOf<Int?>(null) }
    var selectedTags by remember { mutableStateOf(setOf<String>()) }

    KagamiWell(modifier = Modifier.padding(top = KagamiSpace.sm)) {
        ScalePickerRow("энергия", energy) { energy = it }
        Spacer(Modifier.height(KagamiSpace.sm))
        ScalePickerRow("фокус", focus) { focus = it }
        Spacer(Modifier.height(KagamiSpace.md))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
        ) {
            QUICK_MOOD_TAGS.forEach { tag ->
                val active = tag in selectedTags
                val shape = kagamiCompactShape()
                Box(
                    modifier = Modifier
                        .clip(shape)
                        .background(if (active) colors.accent.copy(alpha = 0.22f) else colors.background)
                        .border(1.dp, if (active) colors.accent else colors.line.copy(alpha = 0.5f), shape)
                        .clickable {
                            selectedTags = if (active) selectedTags - tag else selectedTags + tag
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = tag,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (active) colors.accent else colors.muted
                    )
                }
            }
        }
        Spacer(Modifier.height(KagamiSpace.md))
        KagamiSecondaryButton(
            label = "Сохранить метку",
            onClick = { onSave(energy, null, focus, selectedTags.toList()) },
            enabled = energy != null || focus != null || selectedTags.isNotEmpty(),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun ScalePickerRow(
    label: String,
    value: Int?,
    onSelect: (Int?) -> Unit
) {
    val colors = LocalKagamiColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.muted
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (1..5).forEach { n ->
                val selected = value == n
                val shape = kagamiCompactShape()
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(shape)
                        .background(if (selected) colors.accent else colors.background)
                        .clickable { onSelect(if (selected) null else n) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = n.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) colors.background else colors.muted
                    )
                }
            }
        }
    }
}
