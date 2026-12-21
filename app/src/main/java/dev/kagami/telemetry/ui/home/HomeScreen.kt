package dev.kagami.telemetry.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.unit.sp
import dev.kagami.telemetry.collector.AppCategory
import dev.kagami.telemetry.collector.AppDayDeepDive
import dev.kagami.telemetry.collector.CategoryBreakdownRow
import dev.kagami.telemetry.collector.DailyChargingSummary
import dev.kagami.telemetry.collector.DailyNotificationSummary
import dev.kagami.telemetry.collector.VideoPlaybackBreakdown
import dev.kagami.telemetry.data.db.AppDurationRow
import dev.kagami.telemetry.data.export.SmartMediaTrackSummary
import dev.kagami.telemetry.data.net.DailyNetworkTraffic
import dev.kagami.telemetry.ui.components.AppBadgeIcon
import dev.kagami.telemetry.ui.components.AppDeepDiveSheet
import dev.kagami.telemetry.ui.components.DayEnvironmentSheet
import dev.kagami.telemetry.ui.components.DayTimelineCard
import dev.kagami.telemetry.ui.components.DeviceStatusIconStrip
import dev.kagami.telemetry.ui.components.DualScreenSplitCard
import dev.kagami.telemetry.ui.components.GeoPlacesAndRoutesCard
import dev.kagami.telemetry.ui.components.GeoVectorMapSheet
import dev.kagami.telemetry.ui.components.KagamiGlyph
import dev.kagami.telemetry.ui.components.KagamiGlyphIcon
import dev.kagami.telemetry.ui.components.KagamiListDivider
import dev.kagami.telemetry.ui.components.KagamiMirrorCard
import dev.kagami.telemetry.ui.components.KagamiPeriodNavigator
import dev.kagami.telemetry.ui.components.KagamiPill
import dev.kagami.telemetry.ui.components.KagamiPrimaryButton
import dev.kagami.telemetry.ui.components.KagamiScreenHeader
import dev.kagami.telemetry.ui.components.KagamiSecondaryButton
import dev.kagami.telemetry.ui.components.KagamiStatusDot
import dev.kagami.telemetry.ui.components.KagamiWell
import dev.kagami.telemetry.ui.components.LocalRecordingMode
import dev.kagami.telemetry.ui.components.TelemetryFormatters
import dev.kagami.telemetry.ui.components.TrackCoverArt
import dev.kagami.telemetry.ui.components.formatTrafficBytesRu
import dev.kagami.telemetry.ui.components.kagamiTactileClick
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import dev.kagami.telemetry.ui.theme.kagamiCompactShape
import java.time.LocalDate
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
    geoTrackingEnabled: Boolean = false,
    onOpenMusic: () -> Unit,
    onOpenVideos: () -> Unit = onOpenMusic,
    onCollectNow: () -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    onOpenOnboarding: () -> Unit,
    onSaveMoodTag: (Int?, Int?, Int?, List<String>, String?) -> Unit,
    onInspectApp: (pkgName: String, label: String) -> AppDayDeepDive? = { _, _ -> null },
    onToggleScrollWatchlist: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val recordingMode = LocalRecordingMode.current
    val summary = state.daySummary
    val attention = summary?.attention
    var moodComposerOpen by remember { mutableStateOf(false) }
    var inspectedApp by remember(state.selectedDate) { mutableStateOf<AppDayDeepDive?>(null) }
    var showEnvironmentSheet by remember(state.selectedDate) { mutableStateOf(false) }
    var showGeoMapSheet by remember(state.selectedDate) { mutableStateOf(false) }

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
            // 1. Unified Kagami header (exact same size & baseline across all 4 tabs; zero greeting slop)
            item(key = "header") {
                Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.xs)) {
                    KagamiScreenHeader(
                        title = if (state.isToday) "главная" else "день",
                        trailing = if (recordingMode) {
                            {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier
                                        .clip(kagamiCompactShape())
                                        .background(colors.panel)
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    KagamiGlyphIcon(
                                        glyph = KagamiGlyph.EYE_OFF,
                                        color = colors.ink,
                                        size = 14.dp
                                    )
                                    Text(
                                        text = "запись",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.ink,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        } else null
                    )

                    KagamiPeriodNavigator(
                        end = state.selectedDate,
                        days = 1,
                        onSelect = onSelectDate
                    )
                }
            }

            // Quiet icon-only status bar for today (home/away tag hidden automatically in Recording Mode)
            if (state.isToday && state.latestSnapshotMeta != null) {
                item(key = "status_icons") {
                    DeviceStatusIconStrip(
                        snap = state.latestSnapshotMeta,
                        homePresence = state.homePresence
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
                                text = "нет доступа к статистике",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.ink,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        Spacer(Modifier.height(KagamiSpace.md))
                        KagamiPrimaryButton(
                            label = "Настроить доступ",
                            onClick = onOpenOnboarding,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // 2. Kagami mirror hero card (own visual identity, no ikna brackets)
            item(key = "hero_mirror_day") {
                KagamiMirrorCard(emphasized = true) {
                    val currentScreenMs = attention?.screenTimeMs ?: 0L
                    val baselineHint = state.baseline?.let { base ->
                        if (currentScreenMs > 0L || state.isToday) {
                            TelemetryFormatters.formatBaselineHint(
                                currentMs = currentScreenMs,
                                avgMs = base.avgScreenTimeMs,
                                isToday = state.isToday
                            )
                        } else null
                    }

                    Text(
                        text = if (state.isToday) "экран сегодня" else "экран за день",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false
                    )

                    Spacer(Modifier.height(2.dp))

                    Text(
                        text = TelemetryFormatters.formatDuration(currentScreenMs),
                        style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"),
                        color = colors.ink,
                        maxLines = 1,
                        softWrap = false
                    )

                    if (baselineHint != null) {
                        val deltaMs = state.baseline?.screenTimeDeltaMs(currentScreenMs) ?: 0L
                        val isCalmLower = !state.isToday && deltaMs < -10L * 60_000L
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = baselineHint,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = PlexMonoFamily,
                                fontFeatureSettings = "tnum"
                            ),
                            color = if (isCalmLower) colors.ok else colors.muted,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    val sleep = attention?.sleepEstimate
                    if (sleep != null) {
                        Spacer(Modifier.height(KagamiSpace.sm))
                        val sleepRange = "${TelemetryFormatters.formatTimeHm(sleep.startMs)}–${TelemetryFormatters.formatTimeHm(sleep.endMs)}"
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "сон $sleepRange",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = PlexMonoFamily,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = colors.muted,
                                maxLines = 1,
                                softWrap = false
                            )
                            Text(
                                text = TelemetryFormatters.formatDurationCompact(sleep.durationMs),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = PlexMonoFamily,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = colors.ink,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        if (sleep.nightChecksCount > 0) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = TelemetryFormatters.formatWakeupsRu(sleep.nightChecksCount),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.faint,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    } else if (state.lastFeedback != null) {
                        Spacer(Modifier.height(KagamiSpace.xs))
                        Text(
                            text = state.lastFeedback,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.danger,
                            maxLines = 2
                        )
                    }

                    Spacer(Modifier.height(KagamiSpace.lg))

                    val currentSteps = summary?.steps ?: 0
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QuietFigure(
                            value = TelemetryFormatters.formatCount(attention?.unlockCount ?: 0),
                            label = "разблокировки",
                            modifier = Modifier.weight(1f)
                        )
                        QuietFigure(
                            value = if ((attention?.avgSessionMs ?: 0L) > 0L) {
                                TelemetryFormatters.formatDurationCompact(attention?.avgSessionMs ?: 0L)
                            } else "—",
                            label = "ср. заход",
                            modifier = Modifier.weight(1f)
                        )
                        QuietFigure(
                            value = if ((attention?.switchesPerHour ?: 0.0) > 0.0) {
                                "${attention?.switchesPerHour}"
                            } else "0",
                            label = "перекл./ч",
                            modifier = Modifier.weight(1f)
                        )
                        QuietFigure(
                            value = TelemetryFormatters.formatCount(currentSteps),
                            label = "шаги",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 2a. Real multi-track interactive 24-hour day timeline + chronological feed (immediately visible!)
            item(key = "day_rhythm") {
                DayTimelineCard(
                    dateKey = state.selectedDate.toString(),
                    hours = state.dayTimeline,
                    chronology = state.dayChronology,
                    geoTrackingEnabled = geoTrackingEnabled,
                    mediaTrackingEnabled = mediaTrackingEnabled,
                    recordingMode = recordingMode
                )
            }

            // 2b. Clean 3-column summary card (notifications, battery/SOT, traffic) -> opens DayEnvironmentSheet
            item(key = "day_signals_strip") {
                DaySignalsStrip(
                    notifications = state.dayNotifications,
                    charging = state.dayCharging,
                    traffic = state.dayNetworkTraffic,
                    onClick = { showEnvironmentSheet = true }
                )
            }

            // 2c. PC vs Phone + Simultaneous dual-screen split (appears automatically after hitaru LAN sync)
            val dualSplit = state.dualScreenSplit
            if (dualSplit != null && dualSplit.hasPcData) {
                item(key = "dual_screen_split") {
                    DualScreenSplitCard(split = dualSplit)
                }
            }

            // 4b. Opt-in offline geozones & trips summary (places + routes + offline Canvas vector map)
            if (geoTrackingEnabled && (state.geoOverview.hasData || state.geoZones.isNotEmpty())) {
                item(key = "day_geo_places") {
                    GeoPlacesAndRoutesCard(
                        title = "места и пути",
                        overview = state.geoOverview,
                        zones = state.geoZones,
                        onOpenMap = { showGeoMapSheet = true }
                    )
                }
            }

            // 5. Optional day soundtrack — strictly music tracks (no YouTube / browser movies)
            if (mediaTrackingEnabled && (summary?.smartMediaTracks?.isNotEmpty() == true || (summary?.totalMediaPlayedMs ?: 0L) > 0L)) {
                item(key = "day_media_opt_in") {
                    TodayMediaShelf(
                        heading = "саундтрек дня",
                        totalPlayedMs = summary?.totalMediaPlayedMs ?: 0L,
                        items = summary?.smartMediaTracks.orEmpty(),
                        showFavoriteBadges = true,
                        onOpenAll = onOpenMusic
                    )
                }
            }

            // 5b. Optional watched videos / films shelf — strictly videos & browser movies
            if (mediaTrackingEnabled && (summary?.smartVideoItems?.isNotEmpty() == true || (summary?.totalVideoPlayedMs ?: 0L) > 0L)) {
                item(key = "day_video_opt_in") {
                    TodayMediaShelf(
                        heading = "просмотры дня",
                        totalPlayedMs = summary?.totalVideoPlayedMs ?: 0L,
                        items = summary?.smartVideoItems.orEmpty(),
                        showFavoriteBadges = false,
                        onOpenAll = onOpenVideos
                    )
                }
            }

            // 6. Optional mood tags (hidden in Recording Mode to keep personal notes private)
            if (moodTagsEnabled && state.isToday && !recordingMode) {
                item(key = "mood_opt_in") {
                    KagamiMirrorCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { moodComposerOpen = !moodComposerOpen },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "метка состояния",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.ink,
                                maxLines = 1,
                                softWrap = false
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

            // 7. Day apps — with automatic category breakdown & filter pills + deep-dive on tap
            val topApps = summary?.topApps.orEmpty()
            item(key = "apps_section") {
                KagamiMirrorCard {
                    AppsUsageSection(
                        apps = topApps,
                        appCategories = state.appCategories,
                        categoryBreakdown = state.categoryBreakdown,
                        videoBreakdowns = if (mediaTrackingEnabled) {
                            state.dayScrollSummary?.videoBreakdowns.orEmpty()
                        } else {
                            emptyMap()
                        },
                        emptyText = if (state.isToday) {
                            "потяните вниз для обновления"
                        } else {
                            "за этот день записей нет"
                        },
                        onSelectApp = { app ->
                            val label = app.label ?: app.pkgName.substringAfterLast('.')
                            inspectedApp = onInspectApp(app.pkgName, label)
                        }
                    )
                }
            }

            item(key = "bottom_space") {
                Spacer(Modifier.height(KagamiSpace.lg))
            }
        }
    }

    inspectedApp?.let { deepDive ->
        val appTraffic = state.dayNetworkTraffic?.apps?.firstOrNull { it.pkgName == deepDive.pkgName }
        val appNotifs = state.dayNotifications.byPackage[deepDive.pkgName]
        AppDeepDiveSheet(
            deepDive = deepDive,
            inWatchlist = deepDive.pkgName in state.scrollWatchlistPackages,
            onToggleWatchlist = { onToggleScrollWatchlist(deepDive.pkgName) },
            onDismiss = { inspectedApp = null },
            traffic = appTraffic,
            notifications = appNotifs
        )
    }

    if (showEnvironmentSheet) {
        val pkgLabels = remember(summary?.topApps) {
            summary?.topApps?.associate { it.pkgName to (it.label ?: it.pkgName) }.orEmpty()
        }
        DayEnvironmentSheet(
            env = state.dayEnvironment,
            onDismiss = { showEnvironmentSheet = false },
            charging = state.dayCharging,
            network = state.dayNetworkTraffic,
            notifications = state.dayNotifications,
            pkgLabels = pkgLabels
        )
    }

    if (showGeoMapSheet) {
        GeoVectorMapSheet(
            title = if (state.isToday) "карта и пути дня" else "пути за ${state.selectedDate}",
            zones = state.geoZones,
            trips = state.geoOverview.trips,
            frequentRoutes = state.geoOverview.frequentRoutes,
            onDismiss = { showGeoMapSheet = false }
        )
    }
}

@Composable
private fun TodayMediaShelf(
    heading: String,
    totalPlayedMs: Long,
    items: List<SmartMediaTrackSummary>,
    showFavoriteBadges: Boolean,
    onOpenAll: () -> Unit
) {
    val colors = LocalKagamiColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
    ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenAll)
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = heading,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink,
                    maxLines = 1,
                    softWrap = false
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = TelemetryFormatters.formatDurationCompact(totalPlayedMs),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = PlexMonoFamily,
                            fontFeatureSettings = "tnum"
                        ),
                        color = colors.accent,
                        maxLines = 1,
                        softWrap = false
                    )
                    KagamiGlyphIcon(
                        glyph = KagamiGlyph.ARROW_RIGHT,
                        color = colors.muted,
                        size = 14.dp
                    )
                }
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                itemsIndexed(items.take(8), key = { idx, t -> "${t.pkgName}:${t.artist}:${t.title}:$idx" }) { _, item ->
                    val titleText = (item.title?.takeIf { it.isNotBlank() } ?: item.displayTitle())
                        .lowercase(Locale.getDefault())
                    val artistText = (item.artist?.takeIf { it.isNotBlank() }
                        ?: item.appLabel?.takeIf { it.isNotBlank() })
                        ?.lowercase(Locale.getDefault())
                    Column(
                        modifier = Modifier
                            .width(78.dp)
                            .clip(kagamiCompactShape())
                            .kagamiTactileClick(pressedScale = 0.94f, onClick = onOpenAll),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(modifier = Modifier.size(78.dp)) {
                            TrackCoverArt(
                                artist = item.artist,
                                title = item.title,
                                packageName = item.pkgName,
                                size = 78.dp
                            )
                            if (showFavoriteBadges && item.liked && !item.isVideo) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(5.dp)
                                        .size(18.dp)
                                        .clip(kagamiCompactShape())
                                        .background(colors.background.copy(alpha = 0.78f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    KagamiGlyphIcon(
                                        glyph = KagamiGlyph.HEART_FILLED,
                                        color = colors.ink,
                                        size = 10.dp
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(4.dp)
                                    .clip(kagamiCompactShape())
                                    .background(colors.background.copy(alpha = 0.78f))
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = TelemetryFormatters.formatDurationCompact(item.totalPlayedMs),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 9.5.sp,
                                        fontFamily = PlexMonoFamily,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = colors.ink,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        Text(
                            text = titleText,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.ink,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!artistText.isNullOrBlank()) {
                            Text(
                                text = artistText,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = colors.muted,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
    }
}

@Composable
private fun DaySignalsStrip(
    notifications: DailyNotificationSummary,
    charging: DailyChargingSummary,
    traffic: DailyNetworkTraffic?,
    onClick: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val notifValue = "${notifications.totalReceived}"
    val notifSub = if (notifications.totalReceived > 0) {
        "откр. ${(notifications.conversionRate * 100f).toInt()}%"
    } else {
        "0 за день"
    }

    val batteryValue = when {
        charging.currentSotSinceUnplugMs > 0L ->
            TelemetryFormatters.formatDurationCompact(charging.currentSotSinceUnplugMs)
        charging.totalChargeMs > 0L ->
            TelemetryFormatters.formatDurationCompact(charging.totalChargeMs)
        else -> "—"
    }
    val batterySub = when {
        charging.currentSotSinceUnplugMs > 0L -> "от батареи"
        charging.totalChargeMs > 0L -> "зарядка"
        else -> "батарея"
    }

    val hasTraffic = traffic != null && traffic.totalBytes > 0L
    val trafficValue = if (hasTraffic && traffic != null) {
        formatTrafficBytesRu(traffic.totalBytes)
    } else {
        "—"
    }
    val trafficSub = if (hasTraffic) "Wi-Fi · сеть" else "трафик"

    KagamiMirrorCard(
        modifier = Modifier
            .clip(kagamiCompactShape())
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SignalColumn(
                title = "уведомления",
                value = notifValue,
                subtitle = notifSub,
                modifier = Modifier.weight(1f)
            )
            SignalColumn(
                title = "батарея",
                value = batteryValue,
                subtitle = batterySub,
                modifier = Modifier.weight(1f)
            )
            SignalColumn(
                title = "трафик",
                value = trafficValue,
                subtitle = trafficSub,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SignalColumn(
    title: String,
    value: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = colors.muted,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 15.5.sp,
                fontFamily = PlexMonoFamily,
                fontFeatureSettings = "tnum"
            ),
            color = colors.ink,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall.copy(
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

@Composable
private fun AppsUsageSection(
    apps: List<AppDurationRow>,
    appCategories: Map<String, AppCategory> = emptyMap(),
    categoryBreakdown: List<CategoryBreakdownRow> = emptyList(),
    videoBreakdowns: Map<String, VideoPlaybackBreakdown> = emptyMap(),
    emptyText: String,
    onSelectApp: (AppDurationRow) -> Unit = {}
) {
    val colors = LocalKagamiColors.current
    var selectedCategory by remember(apps) { mutableStateOf<AppCategory?>(null) }
    val filteredApps = remember(apps, appCategories, selectedCategory) {
        val filter = selectedCategory
        if (filter == null) apps else apps.filter { appCategories[it.pkgName] == filter }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
    ) {
        Text(
            text = "приложения",
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
            maxLines = 1,
            softWrap = false
        )

        // Clean category filter shelf (games, video, browser, messenger, tools, etc.)
        if (categoryBreakdown.size >= 2) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item(key = "cat_all") {
                    KagamiPill(
                        label = "все",
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null }
                    )
                }
                itemsIndexed(categoryBreakdown, key = { _, row -> row.category.id }) { _, row ->
                    val label = "${row.category.shortRu} ${TelemetryFormatters.formatDurationCompact(row.totalMs)}"
                    KagamiPill(
                        label = label,
                        selected = selectedCategory == row.category,
                        onClick = {
                            selectedCategory = if (selectedCategory == row.category) null else row.category
                        }
                    )
                }
            }
        }

        if (filteredApps.isEmpty()) {
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted,
                modifier = Modifier.padding(vertical = KagamiSpace.sm)
            )
        } else {
            val maxMs = filteredApps.maxOfOrNull { it.totalMs }?.coerceAtLeast(1L) ?: 1L
            filteredApps.forEachIndexed { idx, app ->
                AppBadgeRow(
                    app = app,
                    category = appCategories[app.pkgName],
                    fraction = (app.totalMs.toFloat() / maxMs.toFloat()).coerceIn(0.04f, 1f),
                    emphasized = idx == 0,
                    videoBreakdown = videoBreakdowns[app.pkgName],
                    onClick = { onSelectApp(app) }
                )
                if (idx < filteredApps.lastIndex) {
                    KagamiListDivider(verticalPadding = 4.dp)
                }
            }
        }
    }
}

@Composable
private fun QuietFigure(
    value: String,
    label: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 15.5.sp,
                fontFamily = PlexMonoFamily,
                fontFeatureSettings = "tnum"
            ),
            color = colors.ink,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.muted,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppBadgeRow(
    app: AppDurationRow,
    category: AppCategory? = null,
    fraction: Float,
    emphasized: Boolean,
    videoBreakdown: VideoPlaybackBreakdown? = null,
    onClick: () -> Unit = {}
) {
    val colors = LocalKagamiColors.current
    val rawName = app.label ?: app.pkgName.substringAfterLast('.')
    val lowercaseName = rawName.lowercase(Locale.getDefault())

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(kagamiCompactShape())
            .kagamiTactileClick(pressedScale = 0.985f, onClick = onClick)
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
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
                    pkgName = app.pkgName,
                    fallbackChar = lowercaseName,
                    size = 15.dp
                )
                Text(
                    text = lowercaseName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.ink,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(KagamiSpace.md))
            Text(
                text = TelemetryFormatters.formatDuration(app.totalMs),
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                color = if (emphasized) colors.ink else colors.muted,
                maxLines = 1,
                softWrap = false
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
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    parts.forEach { part ->
                        Text(
                            text = part,
                            style = MaterialTheme.typography.labelSmall.copy(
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
                        .background(if (active) colors.accent.copy(alpha = 0.16f) else colors.panelRaised)
                        .clickable {
                            selectedTags = if (active) selectedTags - tag else selectedTags + tag
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = tag,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (active) colors.accent else colors.muted,
                        maxLines = 1,
                        softWrap = false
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
            color = colors.muted,
            maxLines = 1,
            softWrap = false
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
                        color = if (selected) colors.background else colors.muted,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}
