package dev.kagami.telemetry.ui.health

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import dev.kagami.telemetry.data.db.PackageEntity
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.data.prefs.KagamiSettings
import dev.kagami.telemetry.data.prefs.SUGGESTED_SCROLL_WATCHLIST_PACKAGES
import dev.kagami.telemetry.diagnostics.BackgroundHealthReport
import dev.kagami.telemetry.diagnostics.PendingJobDiagnostic
import dev.kagami.telemetry.diagnostics.WorkerHealthEntry
import dev.kagami.telemetry.ui.components.AppBadgeIcon
import dev.kagami.telemetry.ui.components.KagamiDashedRule
import dev.kagami.telemetry.ui.components.KagamiGlyph
import dev.kagami.telemetry.ui.components.KagamiGlyphIcon
import dev.kagami.telemetry.ui.components.KagamiKeyValueRow
import dev.kagami.telemetry.ui.components.KagamiListDivider
import dev.kagami.telemetry.ui.components.KagamiPaletteSwatch
import dev.kagami.telemetry.ui.components.KagamiPrimaryButton
import dev.kagami.telemetry.ui.components.KagamiSecondaryButton
import dev.kagami.telemetry.ui.components.KagamiSegmentedControl
import dev.kagami.telemetry.ui.components.KagamiStatusDot
import dev.kagami.telemetry.ui.components.KagamiTextAction
import dev.kagami.telemetry.ui.components.KagamiToggle
import dev.kagami.telemetry.ui.components.KagamiWell
import dev.kagami.telemetry.ui.components.MediaSessionDiagnosticsCard
import dev.kagami.telemetry.ui.components.TelemetryFormatters
import dev.kagami.telemetry.ui.theme.KagamiPalettes
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import dev.kagami.telemetry.ui.theme.kagamiCompactShape
import dev.kagami.telemetry.update.UpdateLogic
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HealthScreen(
    state: HealthUiState,
    settings: KagamiSettings,
    onSelectPalette: (String) -> Unit,
    onSetGreyLighting: (Boolean) -> Unit,
    onSetRoundedCorners: (Boolean) -> Unit,
    onSetMoodTagsEnabled: (Boolean) -> Unit,
    onSetVespianBridgeEnabled: (Boolean) -> Unit,
    onSetMediaTrackingEnabled: (Boolean) -> Unit,
    onSetScrollTrackingEnabled: (Boolean) -> Unit,
    onToggleScrollWatchlistPackage: (String) -> Unit,
    onSetScrollThresholdMin: (Int) -> Unit,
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
    onSyncVespianNow: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onRunColdArchive: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onOpenUsageSettings: () -> Unit,
    onRequestBatteryUnrestricted: () -> Unit,
    onRequestActivityRecognition: () -> Unit,
    onOpenAppDetails: () -> Unit,
    onRefreshDiagnostics: () -> Unit,
    onRescheduleWorkers: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val perms = state.permissions
    val profile = state.profile
    val stats = state.dbStats
    var showTechDiagnostics by remember { mutableStateOf(false) }

    val statusDotColor = when {
        perms?.coreReady == true -> colors.ok
        perms?.usageStatsGranted == true -> colors.accent
        else -> colors.danger
    }
    val statusText = when {
        perms?.coreReady == true -> "сбор активен · только на устройстве"
        perms?.usageStatsGranted == true -> "снимите ограничения батареи"
        else -> "нужен доступ к статистике"
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = KagamiSpace.edge,
            vertical = KagamiSpace.lg
        ),
        verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
    ) {
        // 1. Header
        item(key = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.xs)) {
                Text(
                    text = "система",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.ink
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                ) {
                    KagamiStatusDot(statusDotColor)
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted
                    )
                }
            }
        }

        item(key = "div_appearance") { KagamiDashedRule() }

        // 2. Appearance — full ikna 12-palette system + dark/grey + rounded/angular
        item(key = "appearance") {
            Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.md)) {
                Text(
                    text = "внешний вид",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink
                )

                KagamiSegmentedControl(
                    options = listOf(false to "Тёмная", true to "Серая"),
                    selected = settings.useGreyLighting,
                    onSelect = onSetGreyLighting
                )

                KagamiSegmentedControl(
                    options = listOf(true to "Скруглённые", false to "Угловатые"),
                    selected = settings.roundedCorners,
                    onSelect = onSetRoundedCorners
                )

                // 12 ikna palettes in 3-column grid (10.dp gap, exact IknaPaletteTiles proportions)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    KagamiPalettes.chunked(3).forEach { rowSpecs ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowSpecs.forEach { spec ->
                                KagamiPaletteSwatch(
                                    spec = spec,
                                    useGrey = settings.useGreyLighting,
                                    selected = settings.paletteId == spec.id,
                                    onClick = { onSelectPalette(spec.id) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "div_database") { KagamiDashedRule() }

        // 3. Database Info + Export / Import / Cold Archive
        item(key = "database_transfer") {
            Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)) {
                Text(
                    text = "база данных и перенос",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink
                )

                val periodText = TelemetryFormatters.formatRecordSpan(
                    firstTsMs = stats?.firstEventTsMs,
                    lastTsMs = stats?.lastEventTsMs
                )

                KagamiKeyValueRow(label = "период записей", value = periodText)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow(
                    label = "размер (SQLite + WAL)",
                    value = TelemetryFormatters.formatStorageMb(stats?.footprint?.totalBytes ?: 0L),
                    valueColor = colors.accent
                )
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow(
                    label = "событий / приложений / дней",
                    value = "${stats?.totalEvents ?: 0} · ${stats?.totalPackages ?: 0} · ${stats?.totalDays ?: 0}"
                )
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow(
                    label = "холодный архив (> 90 дн.)",
                    value = if ((stats?.coldArchiveCount ?: 0) > 0) {
                        "${stats?.coldArchiveCount} мес. · ${TelemetryFormatters.formatStorageMb(stats?.coldArchiveBytes ?: 0L)}"
                    } else {
                        "0 мес."
                    }
                )

                Spacer(Modifier.height(KagamiSpace.sm))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                ) {
                    KagamiSecondaryButton(
                        label = "Экспорт ZIP",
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
                    label = if (state.transferBusy) "Выполняется..." else "Архивировать старше 90 дн.",
                    onClick = onRunColdArchive,
                    enabled = !state.transferBusy,
                    modifier = Modifier.fillMaxWidth()
                )

                if (!state.transferMessage.isNullOrBlank()) {
                    Text(
                        text = state.transferMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.accent
                    )
                }
            }
        }

        item(key = "div_lan_sync") { KagamiDashedRule() }

        // 3b. Automatic LAN sync (kagami -> hitaru on PC over pinned-TLS + mDNS)
        item(key = "lan_sync") {
            var inviteText by remember { mutableStateOf("") }
            val lan = state.lanSyncConfig
            Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "синхронизация с ПК (LAN)",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.ink
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        KagamiStatusDot(if (lan.isPaired) colors.ok else colors.faint)
                        Text(
                            text = if (lan.isPaired) "привязано" else "не настроено",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (lan.isPaired) colors.ok else colors.muted
                        )
                    }
                }

                if (!lan.isPaired) {
                    Text(
                        text = "Односторонняя отправка новых данных на ноутбук по домашнему Wi-Fi (pinned-TLS, без облаков). На ПК выполните `hitaru pair` и вставьте приглашение:",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted
                    )
                    OutlinedTextField(
                        value = inviteText,
                        onValueChange = { inviteText = it },
                        singleLine = true,
                        placeholder = {
                            Text(
                                text = "hitaru-pair-v1://...",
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
                    KagamiSecondaryButton(
                        label = if (state.lanSyncBusy) "Подключение..." else "Связать с ПК",
                        onClick = {
                            if (inviteText.isNotBlank()) {
                                onPairLan(inviteText.trim())
                                inviteText = ""
                            }
                        },
                        enabled = !state.lanSyncBusy && inviteText.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    KagamiKeyValueRow(
                        label = "адрес ПК (RFC1918)",
                        value = "${lan.host ?: "—"}:${lan.port}"
                    )
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow(
                        label = "чекпоинт / статус",
                        value = "#${lan.lastSyncedEventId} · ${lan.lastSyncStatus}"
                    )
                    if (lan.lastSyncAtMs > 0L) {
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow(
                            label = "последний обмен",
                            value = TelemetryFormatters.formatDateTimeShort(lan.lastSyncAtMs)
                        )
                    }
                    Spacer(Modifier.height(KagamiSpace.xs))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                    ) {
                        KagamiSecondaryButton(
                            label = if (state.lanSyncBusy) "Отправка..." else "Синхронизировать",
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
                }

                if (!state.lanSyncFeedback.isNullOrBlank()) {
                    Text(
                        text = state.lanSyncFeedback,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.accent
                    )
                }
            }
        }

        item(key = "div_options") { KagamiDashedRule() }

        // 4. Optional modules (opt-in only, hidden from main screens by default — ikna principle)
        item(key = "options") {
            Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.xs)) {
                Text(
                    text = "опции",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink
                )
                Spacer(Modifier.height(KagamiSpace.xs))

                ToggleSettingRow(
                    title = "Метки состояния",
                    subtitle = "Показывать блок быстрых меток энергии и фокуса на главном экране",
                    checked = settings.moodTagsEnabled,
                    onCheckedChange = onSetMoodTagsEnabled
                )
                KagamiListDivider(verticalPadding = 2.dp)

                val vespianSub = if (state.vespianInstalled) {
                    "dev.vespian обнаружен · локальный мост сна (ночей в кэше: ${state.vespianCachedNights})"
                } else {
                    "Локальный обмен с проектом Vespian (dev.vespian не установлен)"
                }
                ToggleSettingRow(
                    title = "Подключение к Vespian",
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
                            label = "Синхронизировать мост Vespian",
                            onClick = onSyncVespianNow,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (!state.vespianFeedback.isNullOrBlank()) {
                            Text(
                                text = state.vespianFeedback,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.accent
                            )
                        }
                    }
                }
                KagamiListDivider(verticalPadding = 2.dp)

                ToggleSettingRow(
                    title = "Записывать треки и медиа (MediaSession)",
                    subtitle = "Пассивный трекинг Lane, YouTube, Chrome через MediaSessionManager. Обычные уведомления не читаются",
                    checked = settings.mediaTrackingEnabled,
                    onCheckedChange = onSetMediaTrackingEnabled
                )
                AnimatedVisibility(visible = settings.mediaTrackingEnabled) {
                    MediaSessionDiagnosticsCard(
                        accessGranted = perms?.notificationAccessGranted == true,
                        apiLevel = profile.apiLevel,
                        liveState = state.mediaLiveState,
                        onOpenNotificationSettings = onOpenNotificationSettings,
                        onOpenAppDetails = onOpenAppDetails,
                        modifier = Modifier.padding(top = KagamiSpace.xs, bottom = KagamiSpace.sm)
                    )
                }
                KagamiListDivider(verticalPadding = 2.dp)

                ToggleSettingRow(
                    title = "Учёт скролла и витрин",
                    subtitle = "Сухие цифры по выбранным лентам/витринам (YouTube считается без просмотра видео ≥ 60 с). Без Accessibility",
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

                // Home Wi-Fi hash (GPS-free home/away label)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Домашняя Wi-Fi сеть (без GPS)",
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.ink
                        )
                        val homeHash = settings.homeNetworkHash
                        Text(
                            text = if (homeHash != null) {
                                "Локальный хэш #${homeHash.take(6)}… · показывает «дома / вне дома» в строке статуса"
                            } else {
                                "Хранится только солёный SHA-256 хэш шлюза, без имени сети и геолокации"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.muted
                        )
                    }
                    if (settings.homeNetworkHash == null) {
                        KagamiSecondaryButton(
                            label = "Запомнить текущую Wi-Fi как дом",
                            onClick = onRememberHomeWifi,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                        ) {
                            KagamiSecondaryButton(
                                label = "Обновить сеть",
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
                    if (!state.homeWifiFeedback.isNullOrBlank()) {
                        Text(
                            text = state.homeWifiFeedback,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.accent
                        )
                    }
                }
            }
        }

        item(key = "div_permissions") { KagamiDashedRule() }

        // 5. Permissions & OEM guide
        item(key = "permissions") {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "разрешения и фон",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.ink
                    )
                    Text(
                        text = "мастер прав",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.accent,
                        modifier = Modifier
                            .clickable(onClick = onOpenOnboarding)
                            .padding(vertical = 4.dp, horizontal = 6.dp)
                    )
                }
                Spacer(Modifier.height(KagamiSpace.xs))

                PermissionLineRow(
                    title = "Статистика экрана и приложений",
                    subtitle = if (perms?.usageStatsGranted == true) "выдано" else "требуется",
                    ok = perms?.usageStatsGranted == true,
                    onClick = onOpenUsageSettings
                )
                KagamiListDivider(verticalPadding = 0.dp)
                PermissionLineRow(
                    title = "Без ограничений батареи",
                    subtitle = if (perms?.batteryOptimizationIgnored == true) "ограничения сняты" else "рекомендуется",
                    ok = perms?.batteryOptimizationIgnored == true,
                    onClick = onRequestBatteryUnrestricted
                )
                KagamiListDivider(verticalPadding = 0.dp)
                PermissionLineRow(
                    title = "Аппаратный шагомер",
                    subtitle = when {
                        perms?.stepCounterHardwarePresent == false -> "датчик отсутствует"
                        perms?.activityRecognitionGranted == true -> "выдано"
                        else -> "по желанию"
                    },
                    ok = perms?.activityRecognitionGranted == true,
                    onClick = onRequestActivityRecognition
                )
                KagamiListDivider(verticalPadding = 0.dp)
                PermissionLineRow(
                    title = "Доступ к уведомлениям (для MediaSession)",
                    subtitle = when {
                        state.mediaLiveState.listenerConnected -> "подключён · ${state.mediaLiveState.activeSessions.size} акт. сессий"
                        perms?.notificationAccessGranted == true -> "выдано · ожидание подключения"
                        else -> "по желанию · только для музыки и медиа"
                    },
                    ok = perms?.notificationAccessGranted == true,
                    onClick = onOpenNotificationSettings
                )
                Spacer(Modifier.height(KagamiSpace.sm))
                KagamiSecondaryButton(
                    label = "Открыть «О приложении» в системе",
                    onClick = onOpenAppDetails,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Ярлык для автозапуска и ограниченных настроек (${profile.family.displayName.lowercase()}). Android не отдаёт статус этих системных тумблеров приложениям.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.faint
                )
            }
        }

        item(key = "div_updates") { KagamiDashedRule() }

        // 5b. In-app updates (Releases + rolling main-stable commits, mirroring ikna)
        item(key = "updates") {
            val upd = state.updateState

            Column(verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)) {
                Text(
                    text = "обновления",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink
                )
                Text(
                    text = "установлено: ${upd.installedBuildLabel}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = PlexMonoFamily),
                    color = colors.muted
                )
                ToggleSettingRow(
                    title = "Канал main (свежие коммиты)",
                    subtitle = "Проверять каждый зелёный коммит main-stable, а не только тегированные релизы",
                    checked = settings.updateMainChannel,
                    onCheckedChange = onSetUpdateMainChannel
                )

                KagamiSecondaryButton(
                    label = if (upd.checking) "Проверка..." else "Проверить обновления",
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
                            color = colors.ink
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "Размер: ${UpdateLogic.megabytes(rel.sizeBytes)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = PlexMonoFamily),
                            color = colors.muted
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
                                    text = "Загрузка APK · ${upd.downloadPercent}%",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = PlexMonoFamily),
                                    color = colors.accent
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(kagamiCompactShape())
                                        .background(colors.line.copy(alpha = 0.4f))
                                ) {
                                    Box(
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
                                label = "Разрешить установку и обновить",
                                onClick = onInstallPendingUpdate,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else if (upd.pendingApkFile != null) {
                            KagamiPrimaryButton(
                                label = "Установить скачанный APK",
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
                            label = "Удалить старый токен",
                            onClick = { onSaveGithubToken(null) }
                        )
                    }
                    KagamiTextAction(
                        label = "релизы",
                        onClick = onOpenReleasesPage
                    )
                }
            }
        }

        item(key = "div_diag") { KagamiDashedRule() }

        // 6. Collapsible technical diagnostics (WorkManager + API 36 JobScheduler + sync_state)
        item(key = "tech_diagnostics") {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clickable { showTechDiagnostics = !showTechDiagnostics },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "техническая диагностика",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.muted
                        )
                        Text(
                            text = "${profile.manufacturer} ${profile.model} · API ${profile.apiLevel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.faint
                        )
                    }
                    KagamiGlyphIcon(
                        glyph = if (showTechDiagnostics) KagamiGlyph.CHEVRON_DOWN else KagamiGlyph.CHEVRON_RIGHT,
                        color = colors.muted,
                        size = 16.dp
                    )
                }

                AnimatedVisibility(visible = showTechDiagnostics) {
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

        item(key = "bottom_pad") {
            Spacer(Modifier.height(KagamiSpace.lg))
        }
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
        // 1. Selected packages first
        for (pkg in selectedPackages.sorted()) {
            ordered[pkg] = knownByPkg[pkg]?.label ?: pkg.substringAfterLast('.')
        }
        // 2. Suggested presets that exist in DB
        for (pkg in SUGGESTED_SCROLL_WATCHLIST_PACKAGES) {
            if (pkg !in ordered && pkg in knownByPkg) {
                ordered[pkg] = knownByPkg[pkg]?.label ?: pkg.substringAfterLast('.')
            }
        }
        // 3. Remaining seen packages
        for (item in knownPackages) {
            if (item.pkgName !in ordered) {
                ordered[item.pkgName] = item.label ?: item.pkgName.substringAfterLast('.')
            }
        }
        // 4. If DB is still empty, show suggested presets as selectable chips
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
            color = colors.muted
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
                text = "приложения в списке (${selectedPackages.size})",
                style = MaterialTheme.typography.labelMedium,
                color = colors.muted
            )
            if (candidates.size > 12) {
                Text(
                    text = if (showAllPackages) "свернуть" else "все (${candidates.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accent,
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
                        .background(if (selected) colors.accent.copy(alpha = 0.18f) else colors.background)
                        .border(
                            width = 1.dp,
                            color = if (selected) colors.accent else colors.line.copy(alpha = 0.5f),
                            shape = shape
                        )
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
                        color = if (selected) colors.ink else colors.muted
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
                color = colors.ink
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted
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
            .padding(vertical = 12.dp),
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
                style = MaterialTheme.typography.bodyMedium,
                color = colors.ink
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = when (ok) {
                    true -> colors.ok
                    false -> colors.accent
                    null -> colors.muted
                }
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
    KagamiWell(modifier = Modifier.padding(top = KagamiSpace.sm)) {
        if (report == null) {
            Text(
                text = "Чтение статуса планировщика...",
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

            KagamiDashedRule(verticalPadding = KagamiSpace.md)

            Text(
                text = "JobScheduler (${report.pendingJobs.size})",
                style = MaterialTheme.typography.titleSmall,
                color = colors.ink
            )
            Spacer(Modifier.height(KagamiSpace.xs))
            if (report.pendingJobs.isEmpty()) {
                Text(
                    text = "Отложенных системных задач сейчас нет.",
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
            KagamiDashedRule(verticalPadding = KagamiSpace.md)
            Text(
                text = "sync_state",
                style = MaterialTheme.typography.titleSmall,
                color = colors.ink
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
                label = if (isRefreshing) "Обновление..." else "Обновить",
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
                color = colors.ink
            )
            Text(
                text = worker.stateLabel,
                style = MaterialTheme.typography.labelMedium,
                color = if (worker.isHealthy) colors.ok else colors.danger
            )
        }
        KagamiKeyValueRow(
            label = "getStopReason()",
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
            color = colors.ink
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
                    text = "getPendingJobReasonsHistory(): задержек нет",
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
