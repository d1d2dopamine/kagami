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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import dev.kagami.telemetry.ui.components.KagamiPill
import dev.kagami.telemetry.ui.components.KagamiPrimaryButton
import dev.kagami.telemetry.ui.components.KagamiSecondaryButton
import dev.kagami.telemetry.ui.components.KagamiStatusDot
import dev.kagami.telemetry.ui.components.KagamiWell
import dev.kagami.telemetry.ui.components.LocalRecordingMode
import dev.kagami.telemetry.ui.components.TelemetryFormatters
import dev.kagami.telemetry.ui.components.KagamiTextAction
import dev.kagami.telemetry.ui.components.formatTrafficBytesRu
import dev.kagami.telemetry.ui.components.kagamiTactileClick
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import dev.kagami.telemetry.ui.theme.kagamiCompactShape
import java.time.LocalDate

private val QUICK_MOOD_TAGS = listOf(
    "лёг спать", "проснулся", "гиперфокус", "перегруз", "прогулка", "препарат"
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    state: HomeUiState,
    settings: dev.kagami.telemetry.data.prefs.KagamiSettings,
    isActive: Boolean,
    onSleep: (Long,Long)->Unit,
    week: Map<LocalDate, Long>,
    moodTagsEnabled: Boolean,
    mediaTrackingEnabled: Boolean,
    scrollTrackingEnabled: Boolean,
    geoTrackingEnabled: Boolean = false,
    onOpenTrack: (SmartMediaTrackSummary) -> Unit,
    onOpenMusic: () -> Unit,
    onOpenVideos: () -> Unit = onOpenMusic,
    onCollectNow: () -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    onOpenOnboarding: () -> Unit,
    onSaveMoodTag: (Int?, Int?, Int?, List<String>, String?) -> Unit,
    onSetCategory: (String, AppCategory?) -> Unit,
    onInspectApp: (pkgName: String, label: String) -> AppDayDeepDive? = { _, _ -> null },
    onToggleScrollWatchlist: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val recordingMode = LocalRecordingMode.current
    val dayFormat = remember { java.time.format.DateTimeFormatter.ofPattern("d MMMM", java.util.Locale.forLanguageTag("ru")) }
    val summary = state.daySummary
    val attention = summary?.attention
    val day = state.personal
    var picker by remember { mutableStateOf(false) }
    var editSleep by remember(state.selectedDate) { mutableStateOf(false) }
    var moodComposerOpen by remember { mutableStateOf(false) }
    var inspectedApp by remember(state.selectedDate) { mutableStateOf<Pair<String, String>?>(null) }
    var showEnvironmentSheet by remember(state.selectedDate) { mutableStateOf(false) }

    var expanded by remember(state.selectedDate) { mutableStateOf(false) }
    val ready = summary != null && summary.date == state.selectedDate
    val hasUsage = summary != null && ready && (summary.attention.screenTimeMs > 0L || summary.topApps.isNotEmpty() ||
        summary.attention.unlockCount > 0 || summary.attention.screenOnCount > 0)
    var showGeoMapSheet by remember(state.selectedDate) { mutableStateOf(false) }

    if(editSleep && day!=null && isActive) SleepEditor(day,state.isToday,onSleep){editSleep=false}
    PullToRefreshBox(
        isRefreshing = state.isSyncing,
        onRefresh = onCollectNow,
        modifier = modifier.fillMaxSize()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = KagamiSpace.edge,
                vertical = KagamiSpace.sm
            ),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.md)
        ) {
            item(key = "header") {
                val readings = if (hasUsage && attention != null)
                    week + (state.selectedDate to attention.screenTimeMs) else week
                Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).heightIn(min=44.dp).clickable { picker=!picker },
                        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        Text(if(state.isToday)"Мой день" else state.selectedDate.format(dayFormat),style=MaterialTheme.typography.headlineSmall,color=colors.ink)
                        KagamiGlyphIcon(if(picker)KagamiGlyph.CHEVRON_UP else KagamiGlyph.CHEVRON_DOWN,colors.muted)
                    }
                    if(state.isToday && !recordingMode && (geoTrackingEnabled || settings.homeNetworkHash!=null)){
                        val last=summary?.daySnapshots?.lastOrNull()
                        val now=System.currentTimeMillis()
                        val wifi=last!=null && now-last.first in 0L..900000L &&
                            dev.kagami.telemetry.collector.HomePresenceAnalyzer.classifySnapshot(last.second,settings.allHomeNetworkHashes)==dev.kagami.telemetry.collector.PresenceState.HOME
                        val label=currentPlace(if(geoTrackingEnabled)state.geoLiveStatus else dev.kagami.telemetry.geo.GeoLiveStatus(),wifi,now)
                        Row(Modifier.weight(.85f).heightIn(min=44.dp).clickable(enabled=geoTrackingEnabled){showGeoMapSheet=true},
                            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp, Alignment.End)){
                            KagamiGlyphIcon(if(label=="Дома")KagamiGlyph.HOME else KagamiGlyph.LOCATION,colors.accent)
                            Text(label?:"Место неизвестно",color=colors.ink,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if(picker) DayPicker(state.selectedDate, readings) { picker=false;onSelectDate(it) }
                if (recordingMode) Text("Часть данных скрыта", color = colors.muted)
            }
            if (state.permissions?.usageStatsGranted == false) {
                item(key = "permission_notice") {
                    KagamiWell {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                        ) {
                            KagamiStatusDot(colors.danger)
                            Text(
                                text = "Нет доступа к статистике",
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

            if (!ready) {
                item { Text("Загружаем день…", color = colors.muted) }
                return@LazyColumn
            }
            if(day!=null){
                item(key="focus") {
                    when {
                        settings.homeFocus=="pulse" -> DayPulse(day,mediaTrackingEnabled)
                        settings.homeFocus=="music" && !mediaTrackingEnabled -> {
                            KagamiSecondaryButton("Музыка · настроить сбор",onOpenMusic,Modifier.fillMaxWidth())
                        }
                        settings.homeFocus=="music" -> {
                            val live by dev.kagami.telemetry.collector.MediaSessionLiveRegistry.state.collectAsState()
                            val playing=live.activeSessions.firstOrNull { state.isToday && it.isPlaying && !it.isVideo }
                            val last=summary?.mediaSessions?.filter { it.tsMs>=day.from }?.maxByOrNull { it.tsMs }
                            dev.kagami.telemetry.ui.music.MusicArtwork(playing,last?.artist,last?.title,last?.pkgName,
                                isActive,false,{
                                    val track=summary?.smartMediaTracks?.find { last!=null && it.pkgName==last.pkgName && it.title==last.title && it.artist==last.artist }
                                    if(playing==null && track!=null)onOpenTrack(track) else onOpenMusic()
                                },null)
                        }
                        else -> SleepArtwork(day,settings,state.isToday,isActive){editSleep=true}
                    }
                }
            }
            if (day!=null && (hasUsage || day.apps.isNotEmpty() || (state.isToday && day.sleep!=null && state.permissions?.usageStatsGranted==true))) {
                item(key = "overview") {
                    ScreenTotal(day,expanded){expanded=!expanded}
                }
            } else if (state.permissions?.usageStatsGranted == true) {
                item {
                    Text("За этот день нет данных об экране", color = colors.ink)
                    Text("Выбери другую дату или потяни вниз для обновления.", color = colors.muted)
                }
            }
            if (expanded) {
                item(key = "day_rhythm") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically){
                        Text(state.selectedDate.format(dayFormat) + " · с полуночи",Modifier.weight(1f),color=colors.muted)
                        if(mediaTrackingEnabled) KagamiTextAction("Видео",onOpenVideos,color=colors.accent)
                    }
                    DayTimelineCard(
                        dateKey = state.selectedDate.toString(),
                        hours = state.dayTimeline,
                        chronology = state.dayChronology,
                        geoTrackingEnabled = geoTrackingEnabled,
                        mediaTrackingEnabled = mediaTrackingEnabled,
                        recordingMode = recordingMode
                    )
                }
            }
            val topApps = day?.apps ?: summary?.topApps.orEmpty()
            if (topApps.isNotEmpty()) {
                item(key = "apps_${state.selectedDate}") {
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
                            inspectedApp = app.pkgName to label
                        }
                    )
                }
            }
            if(day!=null && settings.homeFocus!="sleep"){
                item(key="sleep_link") {
                    Row(Modifier.fillMaxWidth().heightIn(min=56.dp).clickable{editSleep=true},
                        horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
                        KagamiGlyphIcon(KagamiGlyph.MOON,colors.accent)
                        Text(if(state.isToday)"Последний сон" else "Сон",Modifier.weight(1f),color=colors.ink)
                        Text(day.sleep?.let{TelemetryFormatters.formatDuration(it.asleep)}?:"Нет данных",color=colors.ink)
                        KagamiGlyphIcon(KagamiGlyph.CHEVRON_RIGHT,colors.muted)
                    }
                }
            }
            if(day!=null) item(key="activity"){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    QuietFigure(if(state.permissions?.usageStatsGranted==true) day.unlocks.toString() else "—","Разблокировки",Modifier.weight(1f),KagamiGlyph.UNLOCK)
                    val steps=day.movement.sum()
                    QuietFigure(if(steps>0 || (state.permissions?.activityRecognitionGranted==true && state.permissions?.stepCounterHardwarePresent==true))TelemetryFormatters.formatCount(steps.toInt()) else "—","Шаги",Modifier.weight(1f),KagamiGlyph.FOOTSTEPS)
                }
                state.lastFeedback?.let { Text(it,color=colors.muted) }
            }
            if(expanded){
                item(key="signals"){
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Устройство", Modifier.weight(1f), color = colors.ink, style = MaterialTheme.typography.titleLarge)
                        Text(state.selectedDate.format(dayFormat), color = colors.muted, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (state.isToday) state.latestSnapshotMeta?.let {
                        DeviceStatusIconStrip(snap=it,homePresence=null,modifier=Modifier.padding(bottom=12.dp))
                    }
                    DaySignalsStrip(state.dayNotifications,state.dayCharging,state.dayNetworkTraffic){showEnvironmentSheet=true}
                }
                state.dualScreenSplit?.takeIf{it.hasPcData}?.let { split ->
                    item(key="pc"){DualScreenSplitCard(split=split)}
                }
            }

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
                                text = "Метка состояния",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.ink,
                                maxLines = 1,
                                softWrap = false
                            )
                            KagamiGlyphIcon(
                                glyph = if (moodComposerOpen) KagamiGlyph.CHEVRON_UP else KagamiGlyph.PLUS,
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
            item(key = "bottom_space") {
                Spacer(Modifier.height(KagamiSpace.lg))
            }
        }
    }

    val inspection = androidx.compose.runtime.produceState<AppDayDeepDive?>(
        null, inspectedApp, day, summary, state.dayScrollSummary, state.appCategories, state.categoryOverrides
    ) {
        val target = inspectedApp
        value = if (target == null) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            onInspectApp(target.first, target.second)
        }
    }
    inspection.value?.takeIf { it.pkgName == inspectedApp?.first }?.let { deepDive ->
        val appTraffic = state.dayNetworkTraffic?.apps?.firstOrNull { it.pkgName == deepDive.pkgName }
        val appNotifs = state.dayNotifications.byPackage[deepDive.pkgName]
        AppDeepDiveSheet(
            deepDive = deepDive,
            manualCategory = state.categoryOverrides[deepDive.pkgName],
            onCategory = { onSetCategory(deepDive.pkgName, it) },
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
            attentionSensory = state.dayAttentionSensory,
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
    val trafficValue = if (hasTraffic) {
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
                title = "Уведомления",
                value = notifValue,
                subtitle = notifSub,
                modifier = Modifier.weight(1f)
            )
            SignalColumn(
                title = "Батарея",
                value = batteryValue,
                subtitle = batterySub,
                modifier = Modifier.weight(1f)
            )
            SignalColumn(
                title = "Трафик",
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
    var selectedCategory by remember { mutableStateOf<AppCategory?>(null) }
    val filteredApps = remember(apps, appCategories, selectedCategory, categoryBreakdown) {
        val filter = selectedCategory
        if (filter == null || categoryBreakdown.none { it.category == filter }) apps
        else apps.filter { appCategories[it.pkgName] == filter }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
    ) {
        var showAll by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Приложения", modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge, color = colors.ink)
            if (apps.size > 5 || categoryBreakdown.size >= 2) {
                Row(Modifier.heightIn(min = 44.dp).clickable {
                    showAll = !showAll
                    selectedCategory = null
                }, verticalAlignment = Alignment.CenterVertically) {
                    Text(if (showAll) "Свернуть" else "Все " + apps.size, color = colors.accent)
                    KagamiGlyphIcon(if (showAll) KagamiGlyph.CHEVRON_UP else KagamiGlyph.CHEVRON_DOWN, colors.accent)
                }
            }
        }
        if (showAll && categoryBreakdown.size >= 2) {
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
            (if (showAll) filteredApps else filteredApps.take(5)).forEach { app ->
                AppBadgeRow(
                    app = app,
                    fraction = (app.totalMs.toFloat() / maxMs.toFloat()).coerceIn(0.04f, 1f),
                    videoBreakdown = videoBreakdowns[app.pkgName],
                    onClick = { onSelectApp(app) }
                )
            }
        }
    }
}


@Composable
private fun QuietFigure(value: String, label: String, modifier: Modifier, glyph: KagamiGlyph? = null) {
    val colors = LocalKagamiColors.current
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (glyph != null) KagamiGlyphIcon(glyph, colors.muted)
            Text(value, color = colors.ink, style = MaterialTheme.typography.titleLarge)
        }
        Text(label, color = colors.muted, style = MaterialTheme.typography.bodySmall)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppBadgeRow(
    app: AppDurationRow,
    fraction: Float,
    videoBreakdown: VideoPlaybackBreakdown? = null,
    onClick: () -> Unit = {}
) {
    val colors = LocalKagamiColors.current
    val rawName = app.label ?: app.pkgName.substringAfterLast('.')

    Column(Modifier.fillMaxWidth().clip(kagamiCompactShape())
        .kagamiTactileClick(pressedScale = 0.985f, onClick = onClick)
        .padding(vertical = 5.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            AppBadgeIcon(pkgName = app.pkgName, fallbackChar = rawName, size = 34.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(rawName, Modifier.weight(1f), color = colors.ink,
                        style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(6.dp))
                    Text(TelemetryFormatters.formatDuration(app.totalMs), color = colors.ink,
                        style = MaterialTheme.typography.bodyMedium)
                }
                Box(Modifier.fillMaxWidth().height(4.dp).clip(kagamiCompactShape()).background(colors.line)) {
                    Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(colors.accent))
                }
            }
        }
        if (videoBreakdown != null && videoBreakdown.hasVerifiedCoverage) {
            val showClips = videoBreakdown.rapidFlipMs >= 60_000L
            val feedMs = if (showClips) videoBreakdown.silentBrowseMs else videoBreakdown.browseMs
            val parts = buildList {
                if (videoBreakdown.watchMs > 0L) {
                    add("просмотр ${TelemetryFormatters.formatDurationCompact(videoBreakdown.watchMs)}")
                }
                if (showClips) {
                    add("клипы ${TelemetryFormatters.formatDurationCompact(videoBreakdown.rapidFlipMs)}")
                }
                if (feedMs > 0L) {
                    add("лента ${TelemetryFormatters.formatDurationCompact(feedMs)}")
                }
            }
            if (parts.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.padding(start = 46.dp, top = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    parts.forEach { part ->
                        Text(
                            text = part,
                            style = MaterialTheme.typography.bodySmall,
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
