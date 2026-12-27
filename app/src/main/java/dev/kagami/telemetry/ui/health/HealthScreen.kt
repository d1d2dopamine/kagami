package dev.kagami.telemetry.ui.health

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import dev.kagami.telemetry.data.db.PackageEntity
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.data.prefs.KagamiSettings
import dev.kagami.telemetry.data.prefs.SUGGESTED_SCROLL_WATCHLIST_PACKAGES
import dev.kagami.telemetry.diagnostics.BackgroundHealthReport
import dev.kagami.telemetry.diagnostics.PendingJobDiagnostic
import dev.kagami.telemetry.diagnostics.WorkerHealthEntry
import dev.kagami.telemetry.geo.FrequentRouteClusterer
import dev.kagami.telemetry.geo.GeoCategory
import dev.kagami.telemetry.ui.components.AppBadgeIcon
import dev.kagami.telemetry.ui.components.GeoVectorMapSheet
import dev.kagami.telemetry.ui.components.RememberPlaceSheet
import dev.kagami.telemetry.ui.components.KagamiGlyph
import dev.kagami.telemetry.ui.components.KagamiGlyphIcon
import dev.kagami.telemetry.ui.components.KagamiKeyValueRow
import dev.kagami.telemetry.ui.components.KagamiListDivider
import dev.kagami.telemetry.ui.components.KagamiPrimaryButton
import dev.kagami.telemetry.ui.components.KagamiSecondaryButton
import dev.kagami.telemetry.ui.components.KagamiSectionHeader
import dev.kagami.telemetry.ui.components.KagamiSegmentedControl
import dev.kagami.telemetry.ui.components.KagamiSettingsJumpRow
import dev.kagami.telemetry.ui.components.ConfirmRemoval
import dev.kagami.telemetry.ui.components.KagamiStatusDot
import dev.kagami.telemetry.ui.components.KagamiTextAction
import dev.kagami.telemetry.ui.components.KagamiToggle
import dev.kagami.telemetry.ui.components.KagamiWell
import dev.kagami.telemetry.ui.components.LocalRecordingMode
import dev.kagami.telemetry.ui.components.MediaSessionDiagnosticsCard
import dev.kagami.telemetry.ui.components.RecordingMask
import dev.kagami.telemetry.ui.components.TelemetryFormatters
import dev.kagami.telemetry.ui.theme.KagamiPalettes
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import dev.kagami.telemetry.ui.theme.kagamiCompactShape
import dev.kagami.telemetry.update.UpdateLogic
import java.util.Locale

private enum class SettingsPage(val title: String, val hint: String) {
    THEME("Внешний вид", "Цвета и форма элементов"),
    SOURCES("Сбор данных", "Медиа, уведомления, сон и состояние"),
    ACCESS("Приватность и доступы", "Скрытие личных данных и разрешения Android"),
    PLACES("Места и маршруты", "Зоны, карта и домашняя сеть"),
    DATA("Данные и архивы", "Экспорт, импорт и размер истории"),
    PC("Синхронизация с ПК", "Подключение и обмен по локальной сети"),
    UPDATES("Обновления", "Версия приложения и новые сборки")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HealthScreen(
    state: HealthUiState,
    settings: KagamiSettings,
    prefs: dev.kagami.telemetry.data.prefs.KagamiPrefsStore,
    onSelectPalette: (String) -> Unit,
    onSetGreyLighting: (Boolean) -> Unit,
    onSetRoundedCorners: (Boolean) -> Unit,
    onSetRecordingModeEnabled: (Boolean) -> Unit,
    onSetNotificationCountEnabled: (Boolean) -> Unit,
    onSetMoodTagsEnabled: (Boolean) -> Unit,
    onSetVespianBridgeEnabled: (Boolean) -> Unit,
    onSetMediaTrackingEnabled: (Boolean) -> Unit,
    onSetScrollTrackingEnabled: (Boolean) -> Unit,
    onToggleScrollWatchlistPackage: (String) -> Unit,
    onSetScrollThresholdMin: (Int) -> Unit,
    onSetGeoTrackingEnabled: (Boolean) -> Unit,
    onSetExportGeoTracksEnabled: (Boolean) -> Unit,
    onImportGeoJson: () -> Unit,
    onExportGeoJson: () -> Unit,
    onRememberCurrentPlace: (label: String, category: GeoCategory, radiusM: Int, onDone: () -> Unit) -> Unit,
    onDeleteGeoZone: (String) -> Unit,
    onRequestFineLocation: () -> Unit,
    onRequestBackgroundLocation: () -> Unit,
    onSetUpdateMainChannel: (Boolean) -> Unit,
    onCheckUpdates: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onInstallPendingUpdate: () -> Unit,
    onSaveGithubToken: (String?) -> Unit,
    onOpenReleasesPage: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onRememberHomeWifi: () -> Unit,
    onClearHomeWifi: () -> Unit,
    onPairLan: (String) -> Unit,
    onSyncLanNow: () -> Unit,
    onUnpairLan: () -> Unit,
    onUpdateLanEndpoint: (String) -> Unit,
    onUpdateLanFallbackEndpoint: (String?) -> Unit,
    onSetLanSyncOutsideHomeWifi: (Boolean) -> Unit,
    onRefreshLanLog: () -> Unit,
    onClearLanLog: () -> Unit,
    onCopyLanLog: () -> Unit,
    onShareLanLog: () -> Unit,
    onExportLanLog: () -> Unit,
    onOpenLanLogExternal: () -> Unit,
    onSyncVespianNow: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onImportPlaylist: () -> Unit,
    importedPlaylistCount: Int,
    onRunColdArchive: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onOpenUsageSettings: () -> Unit,
    onRequestBatteryUnrestricted: () -> Unit,
    onRequestActivityRecognition: () -> Unit,
    onOpenAppDetails: () -> Unit,
    onRefreshDiagnostics: () -> Unit,
    onRescheduleWorkers: () -> Unit,
    isActiveTab: Boolean = true,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val recordingMode = LocalRecordingMode.current
    val perms = state.permissions
    val profile = state.profile
    val stats = state.dbStats
    var showDetailsPage by rememberSaveable { mutableStateOf(false) }
    var showLanLogPage by rememberSaveable { mutableStateOf(false) }
    var showRememberPlaceSheet by remember { mutableStateOf(false) }
    var showGeoMapSheet by remember { mutableStateOf(false) }

    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    val menuScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    val pageScroll = key(page) { androidx.compose.foundation.lazy.rememberLazyListState() }

    if (showLanLogPage) {
        BackHandler(enabled = isActiveTab) { showLanLogPage = false }
        LanSyncLogScreen(
            lanConfig = state.lanSyncConfig,
            log = state.lanLog,
            lanSyncBusy = state.lanSyncBusy,
            lanSyncFeedback = state.lanSyncFeedback,
            lanLogFeedback = state.lanLogFeedback,
            recordingMode = recordingMode,
            onSyncLanNow = onSyncLanNow,
            onRefreshLog = onRefreshLanLog,
            onCopyLog = onCopyLanLog,
            onShareLog = onShareLanLog,
            onExportLog = onExportLanLog,
            onOpenExternal = onOpenLanLogExternal,
            onClearLog = onClearLanLog,
            onBack = { showLanLogPage = false },
            modifier = modifier
        )
        return
    }

    if (showDetailsPage) {
        BackHandler(enabled = isActiveTab) { showDetailsPage = false }
        SystemDetailsScreen(
            state = state,
            recordingMode = recordingMode,
            onOpenNotificationSettings = onOpenNotificationSettings,
            onOpenAppDetails = onOpenAppDetails,
            onRefreshDiagnostics = onRefreshDiagnostics,
            onRescheduleWorkers = onRescheduleWorkers,
            onBack = { showDetailsPage = false },
            modifier = modifier
        )
        return
    }

    var pendingZone by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = isActiveTab && page != null) { page = null }
    pendingZone?.let { id ->
        ConfirmRemoval(
            title = "Удалить место?",
            message = "Зона исчезнет из списка. Это действие нельзя отменить.",
            onCancel = { pendingZone = null },
            onConfirm = { pendingZone = null; onDeleteGeoZone(id) }
        )
    }

    Column(modifier.fillMaxSize().padding(horizontal = KagamiSpace.edge)) {
        var searchOpen by rememberSaveable { mutableStateOf(false) }
        var searchTerm by rememberSaveable { mutableStateOf("") }
        Row(verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                SettingsHeader(page?.title ?: "Настройки", if (page == null) null else ({ page = null }))
            }
            if(page==null) androidx.compose.material3.IconButton(onClick={
                searchOpen=!searchOpen
                searchTerm=""
            }){
                KagamiGlyphIcon(if(searchOpen)KagamiGlyph.CLOSE else KagamiGlyph.SEARCH,colors.ink,contentDescription="Поиск настроек")
            }
        }
        if(page==null && searchOpen) OutlinedTextField(
            value=searchTerm,onValueChange={searchTerm=it},modifier=Modifier.fillMaxWidth(),
            singleLine=true,placeholder={Text("Найти раздел")})
        val matches=SettingsPage.entries.filter { option->
            val extra=when(option){
                SettingsPage.THEME -> "акцент сон сцена фон пейзаж пульс музыка цвет движение"
                SettingsPage.SOURCES -> "проверка пропуски сверка шаги музыка сон Vespian"
                SettingsPage.PC -> "лог ошибки hitaru вайфай wifi адрес туннель vpn tailscale wireguard мобильный"
                else -> ""
            }
            (option.title+" "+option.hint+" "+extra).contains(searchTerm.trim(),ignoreCase=true)
        }
        LazyColumn(
            state = if (page == null) menuScroll else pageScroll,
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.md)
        ) {
            if (page == null) {
                if(searchTerm.isBlank()) item(key="focus_options") {
                    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Row(Modifier.fillMaxWidth().clickable { page=SettingsPage.THEME }.heightIn(min=42.dp),
                            verticalAlignment=Alignment.CenterVertically){
                            Text("Внешний вид",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,color=colors.ink)
                            KagamiGlyphIcon(KagamiGlyph.CHEVRON_RIGHT,colors.accent)
                        }
                        dev.kagami.telemetry.ui.home.FocusOptions(settings,prefs::setHomeFocus)
                        Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                            KagamiPalettes.forEach { spec ->
                                val selected = settings.paletteId == spec.id
                                Box(
                                    Modifier.weight(1f).heightIn(min = 48.dp)
                                        .semantics { contentDescription = spec.nameRu }
                                        .selectable(selected = selected, role = Role.RadioButton) { onSelectPalette(spec.id) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(Modifier.size(27.dp).background(spec.dark.accent, androidx.compose.foundation.shape.CircleShape))
                                    if (selected) KagamiGlyphIcon(KagamiGlyph.CHECK, spec.dark.background, size = 17.dp)
                                }
                            }
                        }
                    }
                }
                if(matches.isEmpty() && !"О приложении и диагностика".contains(searchTerm, ignoreCase = true)) item { Text("Подходящих разделов нет",color=colors.muted) }
                matches.filterNot{it==SettingsPage.THEME && searchTerm.isBlank()}.forEach { entry ->
                    item(key = entry.name) {
                        KagamiSettingsJumpRow(entry.title, entry.hint, onClick = { page = entry })
                    }
                }
            }

            if (page == SettingsPage.THEME) item(key = "appearance") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    dev.kagami.telemetry.ui.home.FocusOptions(settings,prefs::setHomeFocus)
                    dev.kagami.telemetry.ui.home.SceneOptions(settings,prefs::setSleepScene,prefs::setSceneMotion)
                    Text("Форма элементов", style = MaterialTheme.typography.titleMedium, color = colors.ink)
                    KagamiSegmentedControl(
                        options = listOf(true to "Скруглённые", false to "Угловатые"),
                        selected = settings.roundedCorners,
                        onSelect = onSetRoundedCorners
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("Цветовая тема", style = MaterialTheme.typography.titleMedium, color = colors.ink)
                    Column(Modifier.fillMaxWidth().selectableGroup()) {
                        KagamiPalettes.forEach { spec ->
                            val chosen = settings.paletteId == spec.id
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                    .selectable(selected = chosen, role = Role.RadioButton) { onSelectPalette(spec.id) }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Box(Modifier.size(24.dp).clip(kagamiCompactShape()).background(spec.dark.accent))
                                Text(spec.nameRu, Modifier.weight(1f), color = colors.ink,
                                    style = MaterialTheme.typography.bodyLarge)
                                if (chosen) KagamiGlyphIcon(KagamiGlyph.CHECK, colors.accent, size = 22.dp)
                            }
                        }
                    }
                }
            }

            if (page == SettingsPage.ACCESS) item(key = "privacy_recording") {
                ToggleSettingRow(
                    title = "Скрывать личные данные",
                    subtitle = "Скрывает адрес ПК, сеть, места и метки. Приложения и музыка остаются видны.",
                    checked = settings.recordingModeEnabled,
                    onCheckedChange = onSetRecordingModeEnabled
                )
            }

            if (page == SettingsPage.SOURCES) item(key = "freshness") {
                CollectionStatus(state, settings)
            }
            if (page == SettingsPage.SOURCES) item(key = "coverage") {
                CoveragePanel(state.permissions?.usageStatsGranted == true)
            }
            if (page == SettingsPage.SOURCES) item(key = "interruptions") {
                InterruptionPanel()
            }
            if (page == SettingsPage.SOURCES) item(key = "options") {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {

                    val mediaSub = when {
                        !settings.mediaTrackingEnabled -> "выключено"
                        state.mediaLiveState.listenerConnected -> "подключён, ${state.mediaLiveState.activeSessions.size} активных"
                        perms?.notificationAccessGranted == true -> "ожидание плеера"
                        else -> "нужен доступ к уведомлениям"
                    }
                    ToggleSettingRow(
                        title = "Треки и медиа",
                        subtitle = mediaSub,
                        checked = settings.mediaTrackingEnabled,
                        onCheckedChange = onSetMediaTrackingEnabled
                    )
                    if (settings.mediaTrackingEnabled && perms?.notificationAccessGranted != true) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = KagamiSpace.sm),
                            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                        ) {
                            KagamiSecondaryButton(
                                label = "Доступ",
                                onClick = onOpenNotificationSettings,
                                modifier = Modifier.weight(1f)
                            )
                            KagamiSecondaryButton(
                                label = "Гид",
                                onClick = { showDetailsPage = true },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    KagamiListDivider(verticalPadding = 2.dp)

                    ToggleSettingRow(
                        title = "Ленты и долгий просмотр",
                        subtitle = if (settings.scrollTrackingEnabled) {
                            "${settings.scrollWatchlistPackages.size} приложений, порог ${settings.scrollLongSessionThresholdMin} мин"
                        } else {
                            "выключено"
                        },
                        checked = settings.scrollTrackingEnabled,
                        onCheckedChange = onSetScrollTrackingEnabled
                    )
                    AnimatedVisibility(visible = settings.scrollTrackingEnabled) {
                        ScrollWatchlistConfigPanel(
                            selectedPackages = settings.scrollWatchlistPackages,
                            thresholdMin = settings.scrollLongSessionThresholdMin,
                            knownPackages = state.knownPackages,
                            onTogglePackage = onToggleScrollWatchlistPackage,
                            onSetThresholdMin = onSetScrollThresholdMin,
                            modifier = Modifier.padding(top = KagamiSpace.xs, bottom = KagamiSpace.sm)
                        )
                    }
                    KagamiListDivider(verticalPadding = 2.dp)

                    ToggleSettingRow(
                        title = "Метки состояния",
                        subtitle = if (settings.moodTagsEnabled) "На главной" else "скрыто",
                        checked = settings.moodTagsEnabled,
                        onCheckedChange = onSetMoodTagsEnabled
                    )
                    KagamiListDivider(verticalPadding = 2.dp)

                    ToggleSettingRow(
                        title = "Счётчик уведомлений",
                        subtitle = "Только количество по приложениям, без текста",
                        checked = settings.notificationCountEnabled,
                        onCheckedChange = onSetNotificationCountEnabled
                    )
                    KagamiListDivider(verticalPadding = 2.dp)

                    val vespianSub = if (state.vespianInstalled) {
                        "мост сна, ${state.vespianCachedNights} ночей"
                    } else {
                        "vespian не установлен"
                    }
                    ToggleSettingRow(
                        title = "Синхронизация сна (Vespian)",
                        subtitle = vespianSub,
                        checked = settings.vespianBridgeEnabled,
                        onCheckedChange = onSetVespianBridgeEnabled
                    )
                    AnimatedVisibility(visible = settings.vespianBridgeEnabled) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = KagamiSpace.sm),
                            verticalArrangement = Arrangement.spacedBy(KagamiSpace.xs)
                        ) {
                            KagamiSecondaryButton(
                                label = "Синхронизировать Vespian",
                                onClick = onSyncVespianNow,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (!state.vespianFeedback.isNullOrBlank()) {
                                Text(
                                    text = state.vespianFeedback,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.accent,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            if (page == SettingsPage.PLACES) item(key = "places") {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Offline geozones & paths (opt-in, GPS 100% OFF on home Wi-Fi)
                    val geoLive = state.geoLiveStatus
                    val navigableGeoZones = remember(state.geoZones) {
                        state.geoZones.filter { it.category.isNavigableZone }
                    }
                    val geoSub = when {
                        !settings.geoTrackingEnabled -> "выключено"
                        recordingMode -> "активно, зон: ${navigableGeoZones.size}"
                        geoLive.onHomeWifi -> "дома (Wi-Fi), GPS спит"
                        perms?.fineLocationGranted != true -> "нужен доступ к геолокации"
                        !geoLive.currentZoneLabel.isNullOrBlank() -> "сейчас: ${geoLive.currentZoneLabel.lowercase(Locale.getDefault())}, зон: ${navigableGeoZones.size}"
                        else -> "зон: ${navigableGeoZones.size}, путей: ${state.geoTrips.size}"
                    }
                    ToggleSettingRow(
                        title = "Геозоны и пути",
                        subtitle = geoSub,
                        checked = settings.geoTrackingEnabled,
                        onCheckedChange = onSetGeoTrackingEnabled
                    )
                    AnimatedVisibility(visible = settings.geoTrackingEnabled) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = KagamiSpace.xs, bottom = KagamiSpace.sm),
                            verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                        ) {
                            if (perms?.fineLocationGranted != true || perms?.backgroundLocationGranted != true) {
                                KagamiWell {
                                    Text(
                                        text = if (perms?.fineLocationGranted != true) {
                                            "1. Выдайте точную геолокацию. 2. Затем в настройках Android 16 / realme UI выберите «Разрешить в любом режиме» для фоновых переходов."
                                        } else {
                                            "Для записи путей с выключенным экраном выберите «Разрешить в любом режиме» в правах геолокации."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.muted
                                    )
                                    Spacer(Modifier.height(KagamiSpace.sm))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                                    ) {
                                        if (perms?.fineLocationGranted != true) {
                                            KagamiSecondaryButton(
                                                label = "Точное место",
                                                onClick = onRequestFineLocation,
                                                leadingGlyph = KagamiGlyph.LOCATION,
                                                modifier = Modifier.weight(1f)
                                            )
                                        } else {
                                            KagamiSecondaryButton(
                                                label = "В фоне",
                                                onClick = onRequestBackgroundLocation,
                                                leadingGlyph = KagamiGlyph.LOCATION,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        KagamiSecondaryButton(
                                            label = "Настройки",
                                            onClick = onOpenAppDetails,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                            ) {
                                KagamiSecondaryButton(
                                    label = "Импорт GeoJSON",
                                    onClick = onImportGeoJson,
                                    enabled = !state.geoBusy,
                                    modifier = Modifier.weight(1f)
                                )
                                KagamiSecondaryButton(
                                    label = "Экспорт зон",
                                    onClick = onExportGeoJson,
                                    enabled = !state.geoBusy && state.geoZones.isNotEmpty(),
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                            ) {
                                KagamiSecondaryButton(
                                    label = "Запомнить место",
                                    onClick = { showRememberPlaceSheet = true },
                                    leadingGlyph = KagamiGlyph.MY_LOCATION,
                                    enabled = !state.geoBusy && !recordingMode,
                                    modifier = Modifier.weight(1f)
                                )
                                if (state.geoZones.isNotEmpty() || state.geoTrips.isNotEmpty()) {
                                    KagamiSecondaryButton(
                                        label = "Карта",
                                        onClick = { showGeoMapSheet = true },
                                        leadingGlyph = KagamiGlyph.MAP,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }

                            ToggleSettingRow(
                                title = "Добавлять маршруты в архив",
                                subtitle = "В архив попадут точные координаты поездок.",
                                checked = settings.exportGeoTracksEnabled,
                                onCheckedChange = onSetExportGeoTracksEnabled
                            )

                            if (!state.geoFeedback.isNullOrBlank() && !recordingMode) {
                                Text(
                                    text = state.geoFeedback,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.accent,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (navigableGeoZones.isNotEmpty() && !recordingMode) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    navigableGeoZones.take(8).forEach { z ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 4.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = z.label.lowercase(Locale.getDefault()),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = colors.ink,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${z.category.labelRu}, приор. ${z.priority}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.faint,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .clip(kagamiCompactShape())
                                                    .clickable { pendingZone = z.id }
                                                    .padding(14.dp)
                                            ) {
                                                KagamiGlyphIcon(
                                                    glyph = KagamiGlyph.DELETE,
                                                    color = colors.muted,
                                                    size = 16.dp,
                                                    contentDescription = "Удалить зону"
                                                )
                                            }
                                        }
                                    }
                                    if (navigableGeoZones.size > 8) {
                                        Text(
                                            text = "и ещё ${navigableGeoZones.size - 8} зон",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.faint
                                        )
                                    }
                                }
                            }
                        }
                    }
                    KagamiListDivider(verticalPadding = 2.dp)

                    // Home Wi-Fi hash (masked in Recording Mode)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                    ) {
                        KagamiKeyValueRow(
                            label = "домашняя Wi-Fi сеть",
                            value = RecordingMask.wifiHash(settings.homeNetworkHash, recordingMode),
                            valueColor = if (settings.homeNetworkHash != null) colors.ink else colors.faint
                        )
                        if (settings.homeNetworkHash == null) {
                            KagamiSecondaryButton(
                                label = "Запомнить эту сеть",
                                onClick = onRememberHomeWifi,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                            ) {
                                KagamiSecondaryButton(
                                    label = "Обновить",
                                    onClick = onRememberHomeWifi,
                                    modifier = Modifier.weight(1f)
                                )
                                KagamiSecondaryButton(
                                    label = "Сбросить",
                                    onClick = onClearHomeWifi,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        if (!state.homeWifiFeedback.isNullOrBlank() && !recordingMode) {
                            Text(
                                text = state.homeWifiFeedback,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.accent,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            if (page == SettingsPage.DATA) item(key = "database_transfer") {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val periodText = TelemetryFormatters.formatRecordSpan(
                        firstTsMs = stats?.firstEventTsMs,
                        lastTsMs = stats?.lastEventTsMs
                    )

                    KagamiKeyValueRow(label = "Период", value = periodText)
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow(
                        label = "Размер базы",
                        value = TelemetryFormatters.formatStorageMb(stats?.footprint?.totalBytes ?: 0L),
                        valueColor = colors.accent
                    )
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow(
                        label = "Записи",
                        value = "${stats?.totalEvents ?: 0} за ${stats?.totalDays ?: 0} дн."
                    )
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow(
                        label = "Архив за прошлые месяцы",
                        value = if ((stats?.coldArchiveCount ?: 0) > 0) {
                            "${stats?.coldArchiveCount} мес., ${TelemetryFormatters.formatStorageMb(stats?.coldArchiveBytes ?: 0L)}"
                        } else {
                            "0 мес."
                        }
                    )

                    Spacer(Modifier.height(KagamiSpace.xs))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                    ) {
                        KagamiSecondaryButton(
                            label = "Экспорт",
                            onClick = onExportBackup,
                            enabled = !state.transferBusy,
                            modifier = Modifier.weight(1f)
                        )
                        KagamiSecondaryButton(
                            label = "Импорт ZIP",
                            onClick = onImportBackup,
                            enabled = !state.transferBusy,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    KagamiSecondaryButton(
                        label = if (importedPlaylistCount > 0) {
                            "Импорт песен (в списке $importedPlaylistCount)"
                        } else {
                            "Импорт списка песен (CSV / TXT)"
                        },
                        onClick = onImportPlaylist,
                        leadingGlyph = KagamiGlyph.VINYL,
                        modifier = Modifier.fillMaxWidth()
                    )

                    KagamiSecondaryButton(
                        label = if (state.transferBusy) "Выполняется…" else "Архивировать старше 90 дн.",
                        onClick = onRunColdArchive,
                        enabled = !state.transferBusy,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (!state.transferMessage.isNullOrBlank()) {
                        Text(
                            text = state.transferMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.accent,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (page == SettingsPage.PC) item(key = "lan_sync") {
                val lan = state.lanSyncConfig
                var inviteText by remember { mutableStateOf("") }
                var showEndpointsEditor by rememberSaveable { mutableStateOf(false) }
                var primaryDraft by remember(lan.host, lan.port) {
                    mutableStateOf(if (!lan.host.isNullOrBlank()) "${lan.host}:${lan.port}" else "")
                }
                var fallbackDraft by remember(lan.fallbackHost, lan.fallbackPort) {
                    mutableStateOf(if (!lan.fallbackHost.isNullOrBlank()) "${lan.fallbackHost}:${lan.fallbackPort}" else "")
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        KagamiStatusDot(if (lan.isPaired) colors.ok else colors.faint)
                        Text(
                            text = if (lan.isPaired) "ПК подключён" else "ПК не подключён",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (lan.isPaired) colors.ok else colors.muted,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    if (!lan.isPaired) {
                        Text("Вставь код подключения с компьютера.", color = colors.muted)
                        OutlinedTextField(
                            value = if (recordingMode) "" else inviteText,
                            onValueChange = { if (!recordingMode) inviteText = it },
                            enabled = !recordingMode,
                            singleLine = true,
                            placeholder = {
                                Text(
                                    text = if (recordingMode) RecordingMask.MASKED_INVITE else "hitaru-pair-v1://…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.faint,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = colors.accent,
                                unfocusedBorderColor = colors.line,
                                focusedTextColor = colors.ink,
                                unfocusedTextColor = colors.ink,
                                cursorColor = colors.accent
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        KagamiSecondaryButton(
                            label = if (state.lanSyncBusy) "Подключение…" else "Связать с ПК",
                            onClick = {
                                if (inviteText.isNotBlank()) {
                                    onPairLan(inviteText.trim())
                                    inviteText = ""
                                }
                            },
                            enabled = !recordingMode && !state.lanSyncBusy && inviteText.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        KagamiKeyValueRow(
                            label = "Адрес ПК",
                            value = RecordingMask.lanAddress(lan.host, lan.port, recordingMode)
                        )
                        if (!lan.fallbackHost.isNullOrBlank()) {
                            KagamiListDivider(verticalPadding = 0.dp)
                            KagamiKeyValueRow(
                                label = "Туннель (VPN)",
                                value = RecordingMask.lanAddress(lan.fallbackHost, lan.fallbackPort, recordingMode)
                            )
                        }
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow(
                            label = "Статус",
                            value = "синхронизировано #${lan.lastSyncedEventId} (${lan.lastSyncStatus})"
                        )
                        if (lan.lastSyncAtMs > 0L) {
                            KagamiListDivider(verticalPadding = 0.dp)
                            KagamiKeyValueRow(
                                label = "Последний обмен",
                                value = TelemetryFormatters.formatDateTimeShort(lan.lastSyncAtMs)
                            )
                        }
                        if (!lan.lastSyncError.isNullOrBlank() && !recordingMode) {
                            KagamiListDivider(verticalPadding = 0.dp)
                            KagamiKeyValueRow(
                                label = "Последняя ошибка",
                                value = lan.lastSyncError,
                                valueColor = colors.danger
                            )
                        }
                        Spacer(Modifier.height(KagamiSpace.xs))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                        ) {
                            KagamiSecondaryButton(
                                label = if (state.lanSyncBusy) "Отправка…" else "Отправить",
                                onClick = onSyncLanNow,
                                enabled = !state.lanSyncBusy,
                                modifier = Modifier.weight(1f)
                            )
                            KagamiSecondaryButton(
                                label = "Отвязать",
                                onClick = onUnpairLan,
                                enabled = !state.lanSyncBusy,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showEndpointsEditor = !showEndpointsEditor }
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Адреса и туннель (мобильная сеть)",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.accent
                            )
                            KagamiGlyphIcon(
                                glyph = if (showEndpointsEditor) KagamiGlyph.CHEVRON_UP else KagamiGlyph.CHEVRON_DOWN,
                                color = colors.accent,
                                size = 16.dp
                            )
                        }

                        AnimatedVisibility(visible = showEndpointsEditor) {
                            KagamiWell {
                                Text(
                                    text = "Адрес в домашней сети",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.muted
                                )
                                Spacer(Modifier.height(KagamiSpace.xs))
                                OutlinedTextField(
                                    value = if (recordingMode) RecordingMask.MASKED_HOST else primaryDraft,
                                    onValueChange = { if (!recordingMode) primaryDraft = it },
                                    enabled = !recordingMode,
                                    singleLine = true,
                                    placeholder = {
                                        Text(
                                            text = "192.168.x.x:18443",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.faint
                                        )
                                    },
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = colors.accent,
                                        unfocusedBorderColor = colors.line,
                                        focusedTextColor = colors.ink,
                                        unfocusedTextColor = colors.ink,
                                        cursorColor = colors.accent
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(KagamiSpace.xs))
                                KagamiSecondaryButton(
                                    label = "Обновить адрес ПК",
                                    onClick = { onUpdateLanEndpoint(primaryDraft) },
                                    enabled = !recordingMode && !state.lanSyncBusy && primaryDraft.isNotBlank(),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                KagamiListDivider(verticalPadding = KagamiSpace.sm)

                                Text(
                                    text = "Запасной туннель (Tailscale / WireGuard / ZeroTier)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.muted
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Для синка через мобильный интернет или другой Wi-Fi установите mesh-VPN на ПК и телефон и укажите туннельный IP ПК.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.faint
                                )
                                Spacer(Modifier.height(KagamiSpace.xs))
                                OutlinedTextField(
                                    value = if (recordingMode) RecordingMask.MASKED_HOST else fallbackDraft,
                                    onValueChange = { if (!recordingMode) fallbackDraft = it },
                                    enabled = !recordingMode,
                                    singleLine = true,
                                    placeholder = {
                                        Text(
                                            text = "100.x.x.x:18443",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.faint
                                        )
                                    },
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = colors.accent,
                                        unfocusedBorderColor = colors.line,
                                        focusedTextColor = colors.ink,
                                        unfocusedTextColor = colors.ink,
                                        cursorColor = colors.accent
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(KagamiSpace.xs))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                                ) {
                                    KagamiSecondaryButton(
                                        label = "Сохранить туннель",
                                        onClick = { onUpdateLanFallbackEndpoint(fallbackDraft) },
                                        enabled = !recordingMode && !state.lanSyncBusy && fallbackDraft.isNotBlank(),
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (!lan.fallbackHost.isNullOrBlank()) {
                                        KagamiSecondaryButton(
                                            label = "Убрать",
                                            onClick = {
                                                fallbackDraft = ""
                                                onUpdateLanFallbackEndpoint(null)
                                            },
                                            enabled = !recordingMode && !state.lanSyncBusy,
                                            modifier = Modifier.weight(0.65f)
                                        )
                                    }
                                }

                                KagamiListDivider(verticalPadding = KagamiSpace.sm)
                                ToggleSettingRow(
                                    title = "Синк вне домашнего Wi-Fi",
                                    subtitle = "Отправлять данные в фоне по мобильной сети через туннельный адрес",
                                    checked = lan.syncOutsideHomeWifi,
                                    onCheckedChange = onSetLanSyncOutsideHomeWifi
                                )
                            }
                        }
                    }

                    if (!state.lanSyncFeedback.isNullOrBlank()) {
                        Text(
                            text = if (recordingMode) "статус скрыт в режиме записи" else state.lanSyncFeedback,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.accent,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    KagamiListDivider(verticalPadding = 2.dp)
                    val logSubtitle = if (state.lanLog.totalLines > 0) {
                        "${state.lanLog.totalLines} зап. · ${state.lanLog.pathLabel}"
                    } else {
                        "Пока пуст · ${state.lanLog.pathLabel}"
                    }
                    KagamiSettingsJumpRow(
                        title = "Лог синхронизации",
                        subtitle = logSubtitle,
                        onClick = {
                            onRefreshLanLog()
                            showLanLogPage = true
                        }
                    )
                }
            }

            if (page == SettingsPage.ACCESS) item(key = "permissions") {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Разрешения", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                            color = colors.ink)
                        KagamiTextAction("Настроить", onOpenOnboarding, color = colors.accent)
                    }
                    PermissionLineRow(
                        title = "Статистика экрана",
                        subtitle = if (perms?.usageStatsGranted == true) "выдано" else "требуется",
                        ok = perms?.usageStatsGranted == true,
                        onClick = onOpenUsageSettings
                    )
                    KagamiListDivider(verticalPadding = 0.dp)
                    PermissionLineRow(
                        title = "Без ограничений батареи",
                        subtitle = if (perms?.batteryOptimizationIgnored == true) "сняты" else "рекомендуется",
                        ok = perms?.batteryOptimizationIgnored == true,
                        onClick = onRequestBatteryUnrestricted
                    )
                    KagamiListDivider(verticalPadding = 0.dp)
                    PermissionLineRow(
                        title = "Аппаратный шагомер",
                        subtitle = when {
                            perms?.stepCounterHardwarePresent == false -> "нет датчика"
                            perms?.activityRecognitionGranted == true -> "выдано"
                            else -> "по желанию"
                        },
                        ok = perms?.activityRecognitionGranted == true,
                        onClick = onRequestActivityRecognition
                    )
                    KagamiListDivider(verticalPadding = 0.dp)
                    PermissionLineRow(
                        title = "Доступ к уведомлениям",
                        subtitle = when {
                            state.mediaLiveState.listenerConnected -> "подключён"
                            perms?.notificationAccessGranted == true -> "выдано"
                            else -> "для медиа"
                        },
                        ok = perms?.notificationAccessGranted == true,
                        onClick = onOpenNotificationSettings
                    )
                    KagamiListDivider(verticalPadding = 0.dp)
                    PermissionLineRow(
                        title = "Геолокация (оффлайн-зоны)",
                        subtitle = when {
                            perms?.fineLocationGranted == true && perms.backgroundLocationGranted -> "всегда"
                            perms?.fineLocationGranted == true -> "только при работе"
                            else -> "по желанию"
                        },
                        ok = perms?.fineLocationGranted == true && perms.backgroundLocationGranted,
                        onClick = {
                            if (perms?.fineLocationGranted != true) {
                                onRequestFineLocation()
                            } else {
                                onRequestBackgroundLocation()
                            }
                        }
                    )
                    Spacer(Modifier.height(KagamiSpace.sm))
                    KagamiSecondaryButton(
                        label = "О приложении в системе",
                        onClick = onOpenAppDetails,
                        leadingGlyph = KagamiGlyph.MORE_VERT,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            if (page == SettingsPage.UPDATES) item(key = "updates") {
                val upd = state.updateState
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Установлено · " + upd.installedBuildLabel,
                        style = MaterialTheme.typography.bodyMedium, color = colors.muted)
                    ToggleSettingRow(
                        title = "Тестовые обновления",
                        subtitle = "Получать сборки после каждого изменения основной ветки",
                        checked = settings.updateMainChannel,
                        onCheckedChange = onSetUpdateMainChannel
                    )

                    KagamiSecondaryButton(
                        label = if (upd.checking) "Проверка…" else "Проверить обновления",
                        onClick = onCheckUpdates,
                        enabled = !upd.checking && !upd.downloading,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (upd.available != null) {
                        val rel = upd.available
                        KagamiWell {
                            Text(
                                text = "Доступно: ${rel.version}",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.ink,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = UpdateLogic.megabytes(rel.sizeBytes),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = PlexMonoFamily),
                                color = colors.muted,
                                maxLines = 1,
                                softWrap = false
                            )
                            if (rel.notes.isNotBlank()) {
                                Spacer(Modifier.height(KagamiSpace.sm))
                                Text(
                                    text = rel.notes,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.muted
                                )
                            }
                            Spacer(Modifier.height(KagamiSpace.md))
                            if (upd.downloading) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "Загрузка ${upd.downloadPercent}%",
                                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = PlexMonoFamily),
                                        color = colors.accent,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    androidx.compose.foundation.layout.Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .clip(kagamiCompactShape())
                                            .background(colors.line.copy(alpha = 0.4f))
                                    ) {
                                        androidx.compose.foundation.layout.Box(
                                            modifier = Modifier
                                                .fillMaxWidth((upd.downloadPercent / 100f).coerceIn(0.02f, 1f))
                                                .height(4.dp)
                                                .clip(kagamiCompactShape())
                                                .background(colors.accent)
                                        )
                                    }
                                }
                            } else if (upd.needsInstallPermission && upd.pendingApkFile != null) {
                                KagamiPrimaryButton(
                                    label = "Разрешить установку",
                                    onClick = onInstallPendingUpdate,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else if (upd.pendingApkFile != null) {
                                KagamiPrimaryButton(
                                    label = "Установить APK",
                                    onClick = onInstallPendingUpdate,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                KagamiPrimaryButton(
                                    label = "Скачать и установить",
                                    onClick = onDownloadUpdate,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }

                    if (!upd.note.isNullOrBlank()) {
                        Text(
                            text = upd.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.muted
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (upd.hasGithubToken) {
                            KagamiTextAction(
                                label = "Удалить токен",
                                onClick = { onSaveGithubToken(null) }
                            )
                        }
                        KagamiTextAction(
                            label = "История версий",
                            onClick = onOpenReleasesPage
                        )
                    }
                }
            }

            if (page == null && (searchTerm.isBlank() || "О приложении и диагностика".contains(searchTerm, ignoreCase = true))) item(key = "details_jump") {
                KagamiSettingsJumpRow(
                    title = "О приложении и диагностика",
                    subtitle = RecordingMask.deviceSummary(
                        profile.manufacturer,
                        profile.model,
                        profile.apiLevel,
                        recordingMode
                    ),
                    onClick = { showDetailsPage = true }
                )
            }
        }
    }

    if (showRememberPlaceSheet) {
        RememberPlaceSheet(
            busy = state.geoBusy,
            feedback = state.geoFeedback,
            onSave = { label, category, radiusM ->
                onRememberCurrentPlace(label, category, radiusM) {
                    showRememberPlaceSheet = false
                }
            },
            onDismiss = { showRememberPlaceSheet = false }
        )
    }

    if (showGeoMapSheet) {
        val frequent = remember(state.geoTrips) { FrequentRouteClusterer.summarize(state.geoTrips) }
        GeoVectorMapSheet(
            title = "карта геозон и путей",
            zones = state.geoZones,
            trips = state.geoTrips,
            frequentRoutes = frequent,
            onDismiss = { showGeoMapSheet = false }
        )
    }
}

@Composable
private fun SystemDetailsScreen(
    state: HealthUiState,
    recordingMode: Boolean,
    onOpenNotificationSettings: () -> Unit,
    onOpenAppDetails: () -> Unit,
    onRefreshDiagnostics: () -> Unit,
    onRescheduleWorkers: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val perms = state.permissions
    val profile = state.profile

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = KagamiSpace.edge)
    ) {
        SettingsHeader("О приложении и диагностика", onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = KagamiSpace.xl),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.md)
        ) {
            item(key = "title") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = RecordingMask.deviceSummary(
                            profile.manufacturer,
                            profile.model,
                            profile.apiLevel,
                            recordingMode
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            item(key = "how_it_works") {
                Column {
                    Text(
                        text = "Как собираются данные",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.ink,
                        maxLines = 1,
                        softWrap = false
                    )
                    Spacer(Modifier.height(KagamiSpace.sm))
                    DetailBullet(
                        title = "Экран и шаги",
                        body = "Kagami периодически читает журнал Android и сохраняет историю на телефоне."
                    )
                    KagamiListDivider(verticalPadding = KagamiSpace.sm)
                    DetailBullet(
                        title = "Музыка и видео",
                        body = "Доступ к уведомлениям позволяет получать данные от плеера. Kagami не читает текст сообщений."
                    )
                    KagamiListDivider(verticalPadding = KagamiSpace.sm)
                    DetailBullet(
                        title = "Лента и видео",
                        body = "Для YouTube просмотр длинных видео (≥ 60 с по MediaSession) отделяется от ленты. Работает без AccessibilityService."
                    )
                    KagamiListDivider(verticalPadding = KagamiSpace.sm)
                    DetailBullet(
                        title = "Скрытие личных данных",
                        body = "Маскирует только IP/порт ПК, хэш Wi-Fi, локацию «дома/вне дома», метки состояния и модель устройства. Приложения и музыкальный вкус остаются видимыми."
                    )
                }
            }

            // 2. Live MediaSession diagnostics & Restricted Settings Android 13-16 guide
            item(key = "media_diag") {
                Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)) {
                    KagamiSectionHeader(
                        title = "Диагностика плеера"
                    )
                    MediaSessionDiagnosticsCard(
                        accessGranted = perms?.notificationAccessGranted == true,
                        apiLevel = profile.apiLevel,
                        liveState = state.mediaLiveState,
                        onOpenNotificationSettings = onOpenNotificationSettings,
                        onOpenAppDetails = onOpenAppDetails
                    )
                }
            }

            // 3. WorkManager, JobScheduler & sync_state
            item(key = "scheduler_diag") {
                Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)) {
                    KagamiSectionHeader(
                        title = "Фоновый сбор"
                    )
                    TechnicalDiagnosticsPanel(
                        report = state.backgroundHealth,
                        syncStates = state.syncStates,
                        isRefreshing = state.isRefreshing,
                        onRefresh = onRefreshDiagnostics,
                        onReschedule = onRescheduleWorkers
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailBullet(title: String, body: String) {
    val colors = LocalKagamiColors.current
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = colors.ink,
            maxLines = 1,
            softWrap = false
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = colors.muted
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScrollWatchlistConfigPanel(
    selectedPackages: Set<String>,
    thresholdMin: Int,
    knownPackages: List<PackageEntity>,
    onTogglePackage: (String) -> Unit,
    onSetThresholdMin: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    var showAllPackages by remember { mutableStateOf(false) }

    val knownByPkg = remember(knownPackages) { knownPackages.associateBy { it.pkgName } }
    val candidates = remember(knownPackages, selectedPackages) {
        val ordered = LinkedHashMap<String, String>()
        for (pkg in selectedPackages.sorted()) {
            ordered[pkg] = knownByPkg[pkg]?.label ?: pkg.substringAfterLast('.')
        }
        for (pkg in SUGGESTED_SCROLL_WATCHLIST_PACKAGES) {
            if (pkg !in ordered && pkg in knownByPkg) {
                ordered[pkg] = knownByPkg[pkg]?.label ?: pkg.substringAfterLast('.')
            }
        }
        for (item in knownPackages) {
            if (item.pkgName !in ordered) {
                ordered[item.pkgName] = item.label ?: item.pkgName.substringAfterLast('.')
            }
        }
        if (ordered.isEmpty()) {
            for (pkg in SUGGESTED_SCROLL_WATCHLIST_PACKAGES) {
                ordered[pkg] = pkg.substringAfterLast('.')
            }
        }
        ordered.entries.map { it.key to it.value }
    }

    val visibleCandidates = if (showAllPackages) candidates else candidates.take(12)

    KagamiWell(modifier = modifier) {
        Text(
            text = "порог длинной сессии",
            style = MaterialTheme.typography.labelMedium,
            color = colors.muted,
            maxLines = 1,
            softWrap = false
        )
        Spacer(Modifier.height(KagamiSpace.xs))
        KagamiSegmentedControl(
            options = listOf(10 to "10 м", 15 to "15 м", 20 to "20 м", 30 to "30 м"),
            selected = thresholdMin,
            onSelect = onSetThresholdMin
        )

        Spacer(Modifier.height(KagamiSpace.md))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "в списке (${selectedPackages.size})",
                style = MaterialTheme.typography.labelMedium,
                color = colors.muted,
                maxLines = 1,
                softWrap = false
            )
            if (candidates.size > 12) {
                Text(
                    text = if (showAllPackages) "свернуть" else "все (${candidates.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accent,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clickable { showAllPackages = !showAllPackages }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
        }
        Spacer(Modifier.height(KagamiSpace.sm))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
        ) {
            visibleCandidates.forEach { (pkgName, rawLabel) ->
                val selected = pkgName in selectedPackages
                val lowercaseLabel = rawLabel.lowercase(Locale.getDefault())
                val shape = kagamiCompactShape()
                Row(
                    modifier = Modifier
                        .clip(shape)
                        .background(if (selected) colors.accent.copy(alpha = 0.18f) else colors.panelRaised)
                        .clickable { onTogglePackage(pkgName) }
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AppBadgeIcon(
                        pkgName = pkgName,
                        fallbackChar = lowercaseLabel,
                        size = 14.dp
                    )
                    Text(
                        text = lowercaseLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) colors.ink else colors.muted,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun ToggleSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = LocalKagamiColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = KagamiSpace.md),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.ink,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted,
            )
        }
        KagamiToggle(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun PermissionLineRow(
    title: String,
    subtitle: String,
    ok: Boolean?,
    onClick: () -> Unit
) {
    val colors = LocalKagamiColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = KagamiSpace.md),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.ink,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = when (ok) {
                    true -> colors.ok
                    false -> colors.accent
                    null -> colors.muted
                },
            )
        }
        KagamiGlyphIcon(
            glyph = if (ok == true) KagamiGlyph.CHECK else KagamiGlyph.CHEVRON_RIGHT,
            color = if (ok == true) colors.ok else colors.muted,
            size = 16.dp
        )
    }
}

@Composable
private fun TechnicalDiagnosticsPanel(
    report: BackgroundHealthReport?,
    syncStates: List<SyncStateEntity>,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onReschedule: () -> Unit
) {
    val colors = LocalKagamiColors.current
    KagamiWell {
        if (report == null) {
            Text(
                text = "Чтение статуса планировщика…",
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted
            )
        } else {
            report.workers.forEachIndexed { idx, worker ->
                WorkerDiagnosticRow(worker)
                if (idx < report.workers.lastIndex) {
                    KagamiListDivider(verticalPadding = KagamiSpace.sm)
                }
            }

            KagamiListDivider(verticalPadding = KagamiSpace.md)

            Text(
                text = "Фоновые задачи (${report.pendingJobs.size})",
                style = MaterialTheme.typography.titleSmall,
                color = colors.ink,
                maxLines = 1,
                softWrap = false
            )
            Spacer(Modifier.height(KagamiSpace.xs))
            if (report.pendingJobs.isEmpty()) {
                Text(
                    text = "Отложенных задач сейчас нет",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.muted
                )
            } else {
                report.pendingJobs.forEach { job ->
                    PendingJobLine(job, report.supportsApi36History)
                    Spacer(Modifier.height(KagamiSpace.sm))
                }
            }
        }

        if (syncStates.isNotEmpty()) {
            KagamiListDivider(verticalPadding = KagamiSpace.md)
            Text(
                text = "Состояние источников",
                style = MaterialTheme.typography.titleSmall,
                color = colors.ink,
                maxLines = 1,
                softWrap = false
            )
            Spacer(Modifier.height(KagamiSpace.xs))
            syncStates.forEach { s ->
                KagamiKeyValueRow(
                    label = s.source,
                    value = "${s.lastRunStatus} · ${TelemetryFormatters.formatTimeHms(s.lastRunTsMs)}",
                    valueColor = when (s.lastRunStatus) {
                        "ok", "baseline", "ok_reboot" -> colors.ok
                        "timeout" -> colors.accent
                        else -> colors.danger
                    }
                )
                if (!s.lastError.isNullOrBlank()) {
                    Text(
                        text = s.lastError,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.danger
                    )
                }
            }
        }

        Spacer(Modifier.height(KagamiSpace.md))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
        ) {
            KagamiSecondaryButton(
                label = if (isRefreshing) "Обновление…" else "Обновить",
                onClick = onRefresh,
                enabled = !isRefreshing,
                modifier = Modifier.weight(1f)
            )
            KagamiSecondaryButton(
                label = "Расписание",
                onClick = onReschedule,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun WorkerDiagnosticRow(worker: WorkerHealthEntry) {
    val colors = LocalKagamiColors.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = worker.title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.ink,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = worker.stateLabel,
                style = MaterialTheme.typography.labelMedium,
                color = if (worker.isHealthy) colors.ok else colors.danger,
                maxLines = 1,
                softWrap = false
            )
        }
        KagamiKeyValueRow(
            label = "Причина остановки",
            value = worker.stopReasonLabel,
            valueColor = if (worker.stopReasonCode == WorkInfo.STOP_REASON_NOT_STOPPED) {
                colors.ok
            } else {
                colors.accent
            }
        )
        if (worker.nextScheduleTimeMillis > 0L && worker.nextScheduleTimeMillis != Long.MAX_VALUE) {
            KagamiKeyValueRow(
                label = "Следующий запуск",
                value = TelemetryFormatters.formatDateTimeShort(worker.nextScheduleTimeMillis)
            )
        }
    }
}

@Composable
private fun PendingJobLine(
    job: PendingJobDiagnostic,
    supportsApi36History: Boolean
) {
    val colors = LocalKagamiColors.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = "Job #${job.jobId} · ${job.serviceName}${if (job.requiresCharging) " (зарядка)" else ""}",
            style = MaterialTheme.typography.labelMedium,
            color = colors.ink,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        job.currentReasonLabel?.let { reason ->
            Text(
                text = reason,
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted
            )
        }
        if (supportsApi36History) {
            if (job.history.isEmpty()) {
                Text(
                    text = "История задержек: задержек нет",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.faint
                )
            } else {
                job.history.takeLast(4).reversed().forEach { entry ->
                    val time = TelemetryFormatters.formatTimeHms(entry.timestampMillis)
                    Text(
                        text = "$time — ${entry.reasonLabels.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.accent
                    )
                }
            }
        }
    }
}

@Composable
internal fun SettingsHeader(title: String, onBack: (() -> Unit)? = null) {
    val colors = LocalKagamiColors.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            Box(Modifier.size(48.dp).clip(kagamiCompactShape()).clickable(role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.CenterStart) {
                KagamiGlyphIcon(KagamiGlyph.ARROW_LEFT, colors.ink, size = 24.dp,
                    contentDescription = "Назад к настройкам")
            }
        }
        Text(title, modifier = Modifier.weight(1f), color = colors.ink,
            style = MaterialTheme.typography.headlineSmall)
    }
}
