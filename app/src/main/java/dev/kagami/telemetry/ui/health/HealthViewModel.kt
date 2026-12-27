package dev.kagami.telemetry.ui.health

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.kagami.telemetry.BuildConfig
import dev.kagami.telemetry.bridge.VespianBridgeClient
import dev.kagami.telemetry.collector.DeviceSnapshotCollector
import dev.kagami.telemetry.collector.MediaSessionLiveRegistry
import dev.kagami.telemetry.collector.MediaSessionLiveState
import dev.kagami.telemetry.collector.UsageEventsCollector
import dev.kagami.telemetry.data.archive.ColdArchiver
import dev.kagami.telemetry.data.db.PackageEntity
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.data.export.BackupTransferManager
import dev.kagami.telemetry.data.prefs.KagamiPrefsStore
import dev.kagami.telemetry.data.prefs.SUGGESTED_SCROLL_WATCHLIST_PACKAGES
import dev.kagami.telemetry.data.repo.DatabaseStats
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.diagnostics.BackgroundDiagnosticsReader
import dev.kagami.telemetry.diagnostics.BackgroundHealthReport
import dev.kagami.telemetry.diagnostics.OemDeviceProfile
import dev.kagami.telemetry.diagnostics.OemProfileDetector
import dev.kagami.telemetry.diagnostics.PermissionAudit
import dev.kagami.telemetry.diagnostics.PermissionInspector
import dev.kagami.telemetry.geo.GeoCategory
import dev.kagami.telemetry.geo.GeoLiveStatus
import dev.kagami.telemetry.geo.GeoLocationCollector
import dev.kagami.telemetry.geo.GeoTripTrackStore
import dev.kagami.telemetry.geo.GeoZone
import dev.kagami.telemetry.geo.GeoZoneStore
import dev.kagami.telemetry.geo.StoredGeoTrip
import dev.kagami.telemetry.sync.LanAddressGuard
import dev.kagami.telemetry.sync.LanLog
import dev.kagami.telemetry.sync.LanAddressGuard
import dev.kagami.telemetry.sync.LanLogSnapshot
import dev.kagami.telemetry.sync.LanSyncClient
import dev.kagami.telemetry.sync.LanSyncConfig
import dev.kagami.telemetry.sync.LanSyncStore
import dev.kagami.telemetry.ui.components.TelemetryFormatters
import dev.kagami.telemetry.update.UpdateCheck
import dev.kagami.telemetry.update.UpdateCheckOutcome
import dev.kagami.telemetry.update.UpdateDownload
import dev.kagami.telemetry.update.UpdateLogic
import dev.kagami.telemetry.update.UpdateRelease
import dev.kagami.telemetry.worker.KagamiWorkScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class UpdateUiState(
    val installedBuildLabel: String = UpdateLogic.formatInstalledBuildLabel(BuildConfig.VERSION_NAME, BuildConfig.GIT_SHA),
    val checking: Boolean = false,
    val available: UpdateRelease? = null,
    val note: String? = null,
    val hasGithubToken: Boolean = false,
    val downloading: Boolean = false,
    val downloadPercent: Int = 0,
    val pendingApkFile: File? = null,
    val needsInstallPermission: Boolean = false
)

data class HealthUiState(
    val profile: OemDeviceProfile = OemProfileDetector.detect(),
    val permissions: PermissionAudit? = null,
    val backgroundHealth: BackgroundHealthReport? = null,
    val dbStats: DatabaseStats? = null,
    val syncStates: List<SyncStateEntity> = emptyList(),
    val knownPackages: List<PackageEntity> = emptyList(),
    val vespianInstalled: Boolean = false,
    val vespianCachedNights: Int = 0,
    val vespianFeedback: String? = null,
    val lanSyncConfig: LanSyncConfig = LanSyncConfig(),
    val lanSyncBusy: Boolean = false,
    val lanSyncFeedback: String? = null,
    val lanLog: LanLogSnapshot = LanLogSnapshot(),
    val lanLogFeedback: String? = null,
    val updateState: UpdateUiState = UpdateUiState(),
    val mediaLiveState: MediaSessionLiveState = MediaSessionLiveState(),
    val isRefreshing: Boolean = false,
    val transferBusy: Boolean = false,
    val transferMessage: String? = null,
    val homeWifiFeedback: String? = null,
    val geoZones: List<GeoZone> = emptyList(),
    val geoTrips: List<StoredGeoTrip> = emptyList(),
    val geoLiveStatus: GeoLiveStatus = GeoLiveStatus(),
    val geoBusy: Boolean = false,
    val geoFeedback: String? = null
)

class HealthViewModel(
    private val appContext: Context,
    private val repository: TelemetryRepository,
    private val archiver: ColdArchiver,
    private val backupManager: BackupTransferManager,
    private val prefsStore: KagamiPrefsStore,
    private val lanSyncStore: LanSyncStore,
    private val lanSyncClient: LanSyncClient,
    private val vespianBridge: VespianBridgeClient,
    private val geoZoneStore: GeoZoneStore,
    private val geoTripTrackStore: GeoTripTrackStore,
    private val geoCollector: GeoLocationCollector
) : ViewModel() {

    private val profile = OemProfileDetector.detect()
    private val permissionsFlow = MutableStateFlow(PermissionInspector.audit(appContext))
    private val bgHealthFlow = MutableStateFlow<BackgroundHealthReport?>(null)
    private val dbStatsFlow = MutableStateFlow<DatabaseStats?>(null)
    private val vespianFlow = MutableStateFlow(repository.isVespianInstalled())
    private val vespianNightsFlow = MutableStateFlow(0)
    private val vespianFeedbackFlow = MutableStateFlow<String?>(null)
    private val lanBusyFlow = MutableStateFlow(false)
    private val lanFeedbackFlow = MutableStateFlow<String?>(null)
    private val lanLogFlow = MutableStateFlow(LanLogSnapshot())
    private val lanLogFeedbackFlow = MutableStateFlow<String?>(null)
    private val refreshingFlow = MutableStateFlow(false)
    private val transferBusyFlow = MutableStateFlow(false)
    private val transferMsgFlow = MutableStateFlow<String?>(null)
    private val homeWifiFeedbackFlow = MutableStateFlow<String?>(null)
    private val geoBusyFlow = MutableStateFlow(false)
    private val geoFeedbackFlow = MutableStateFlow<String?>(null)
    private val updateStateFlow = MutableStateFlow(
        UpdateUiState(hasGithubToken = !lanSyncStore.getGithubUpdateToken().isNullOrBlank())
    )

    private val diagFlow = combine(
        permissionsFlow,
        bgHealthFlow,
        dbStatsFlow,
        vespianFlow,
        vespianNightsFlow
    ) { perms, bg, stats, vespian, vespianNights ->
        DiagBundle(perms, bg, stats, vespian, vespianNights)
    }

    private val lanLogPairFlow = combine(lanLogFlow, lanLogFeedbackFlow) { log, fb -> log to fb }

    private val lanCoreFlow = combine(
        lanSyncStore.config,
        lanBusyFlow,
        lanFeedbackFlow,
        vespianFeedbackFlow,
        repository.observeAllPackages()
    ) { lanCfg, lanBusy, lanFb, vespianFb, packages ->
        val filteredPkgs = packages.filter { !UsageEventsCollector.isSystemNoisePackage(it.pkgName) }
        LanBundle(lanCfg, lanBusy, lanFb, vespianFb, filteredPkgs)
    }

    private val lanFlow = combine(lanCoreFlow, lanLogPairFlow) { base, (log, logFb) ->
        base.copy(lanLog = log, lanLogFeedback = logFb)
    }

    private val actionFlow = combine(
        refreshingFlow,
        transferBusyFlow,
        transferMsgFlow,
        homeWifiFeedbackFlow,
        updateStateFlow
    ) { refreshing, busy, msg, wifiMsg, update ->
        ActionBundle(refreshing, busy, msg, wifiMsg, update)
    }

    private val geoBundleFlow = combine(
        geoZoneStore.zones,
        geoTripTrackStore.trips,
        geoCollector.liveStatus,
        geoBusyFlow,
        geoFeedbackFlow
    ) { zones, trips, live, busy, fb ->
        GeoHealthBundle(zones, trips, live, busy, fb)
    }

    private val liveAndGeoFlow = combine(
        MediaSessionLiveRegistry.state,
        geoBundleFlow
    ) { mediaLive, geo ->
        mediaLive to geo
    }

    val uiState: StateFlow<HealthUiState> = combine(
        diagFlow,
        repository.observeSyncStates(),
        actionFlow,
        liveAndGeoFlow,
        lanFlow
    ) { diag, syncs, actions, (mediaLive, geo), lan ->
        HealthUiState(
            profile = profile,
            permissions = diag.perms,
            backgroundHealth = diag.bg,
            dbStats = diag.stats,
            syncStates = syncs,
            knownPackages = lan.knownPackages,
            vespianInstalled = diag.vespianInstalled,
            vespianCachedNights = diag.vespianNights,
            vespianFeedback = lan.vespianFeedback,
            lanSyncConfig = lan.config,
            lanSyncBusy = lan.busy,
            lanSyncFeedback = lan.feedback,
            lanLog = lan.lanLog,
            lanLogFeedback = lan.lanLogFeedback,
            updateState = actions.updateState,
            mediaLiveState = mediaLive,
            isRefreshing = actions.isRefreshing,
            transferBusy = actions.transferBusy,
            transferMessage = actions.transferMessage,
            homeWifiFeedback = actions.homeWifiFeedback,
            geoZones = geo.zones,
            geoTrips = geo.trips,
            geoLiveStatus = geo.live,
            geoBusy = geo.busy,
            geoFeedback = geo.feedback
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(120_000L),
        initialValue = HealthUiState(profile = profile, permissions = permissionsFlow.value)
    )

    private var warmUpJob: kotlinx.coroutines.Job? = null

    fun warmUp() {
        if (warmUpJob != null) return
        warmUpJob = viewModelScope.launch {
            uiState.collect { /* keeps System state warm across tab switches */ }
        }
    }

    init {
        refresh()
        viewModelScope.launch {
            LanLog.revision.collect {
                lanLogFlow.value = withContext(Dispatchers.IO) { LanLog.readSnapshot(appContext) }
            }
        }
    }

    fun refreshLanLog() {
        viewModelScope.launch {
            lanLogFeedbackFlow.value = null
            lanLogFlow.value = withContext(Dispatchers.IO) { LanLog.readSnapshot(appContext) }
        }
    }

    fun clearLanLog() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { LanLog.clear(appContext) }
            lanLogFlow.value = withContext(Dispatchers.IO) { LanLog.readSnapshot(appContext) }
            lanLogFeedbackFlow.value = "лог очищен"
        }
    }

    fun exportLanLog(uri: Uri) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { LanLog.exportToUri(appContext, uri) }
            lanLogFeedbackFlow.value = if (ok) "лог сохранён" else "не удалось сохранить лог"
        }
    }

    fun setLanLogFeedback(message: String?) {
        lanLogFeedbackFlow.value = message
    }

    fun refresh() {
        viewModelScope.launch {
            refreshingFlow.value = true
            permissionsFlow.value = PermissionInspector.audit(appContext)
            vespianFlow.value = repository.isVespianInstalled()
            vespianNightsFlow.value = withContext(Dispatchers.IO) { vespianBridge.cachedNightsCount() }
            bgHealthFlow.value = BackgroundDiagnosticsReader.read(appContext)
            dbStatsFlow.value = withContext(Dispatchers.IO) { repository.collectDatabaseStats() }
            refreshingFlow.value = false
        }
    }

    fun checkForUpdates() {
        val current = updateStateFlow.value
        if (current.checking || current.downloading) return
        viewModelScope.launch {
            updateStateFlow.value = current.copy(
                checking = true,
                note = null,
                needsInstallPermission = false
            )
            val includeMain = prefsStore.settings.value.updateMainChannel
            val outcome = UpdateCheck(
                installedVersion = BuildConfig.VERSION_NAME,
                installedCommit = BuildConfig.GIT_SHA
            ).check(includeMainCommits = includeMain)
            updateStateFlow.value = when (outcome) {
                is UpdateCheckOutcome.Available -> updateStateFlow.value.copy(
                    checking = false,
                    available = outcome.release,
                    note = null,
                    pendingApkFile = null
                )
                UpdateCheckOutcome.UpToDate -> updateStateFlow.value.copy(
                    checking = false,
                    available = null,
                    note = "Нет доступных обновлений"
                )
                is UpdateCheckOutcome.Failed -> updateStateFlow.value.copy(
                    checking = false,
                    note = "Не удалось проверить: ${outcome.reason}"
                )
            }
        }
    }

    fun downloadAndInstallUpdate() {
        val st = updateStateFlow.value
        val release = st.available ?: return
        if (st.downloading) return
        viewModelScope.launch {
            updateStateFlow.value = st.copy(
                downloading = true,
                downloadPercent = 0,
                note = null,
                needsInstallPermission = false
            )
            val file = UpdateDownload(appContext).fetch(
                release = release,
                onProgress = { pct ->
                    updateStateFlow.value = updateStateFlow.value.copy(downloadPercent = pct)
                }
            )
            if (file == null) {
                updateStateFlow.value = updateStateFlow.value.copy(
                    downloading = false,
                    note = "Не удалось скачать APK — попробуйте через браузер"
                )
                return@launch
            }
            if (!UpdateDownload.canInstallPackages(appContext)) {
                updateStateFlow.value = updateStateFlow.value.copy(
                    downloading = false,
                    downloadPercent = 100,
                    pendingApkFile = file,
                    needsInstallPermission = true,
                    note = "APK скачан. Разрешите установку из этого источника и нажмите «Установить»"
                )
                return@launch
            }
            val launched = UpdateDownload.installApk(appContext, file)
            updateStateFlow.value = updateStateFlow.value.copy(
                downloading = false,
                downloadPercent = 100,
                pendingApkFile = file,
                needsInstallPermission = false,
                note = if (launched) "Открыт системный установщик" else "Не удалось открыть установщик"
            )
        }
    }

    fun installPendingApkOrOpenPermission() {
        val file = updateStateFlow.value.pendingApkFile ?: return
        if (!UpdateDownload.canInstallPackages(appContext)) {
            UpdateDownload.openInstallPermission(appContext)
            return
        }
        val launched = UpdateDownload.installApk(appContext, file)
        updateStateFlow.value = updateStateFlow.value.copy(
            needsInstallPermission = false,
            note = if (launched) "Открыт системный установщик" else "Не удалось открыть установщик"
        )
    }

    fun saveGithubUpdateToken(token: String?) {
        lanSyncStore.setGithubUpdateToken(token)
        val hasToken = !lanSyncStore.getGithubUpdateToken().isNullOrBlank()
        updateStateFlow.value = updateStateFlow.value.copy(
            hasGithubToken = hasToken,
            note = if (hasToken) "Токен сохранён только локально" else "Токен удалён"
        )
    }

    fun setScrollTrackingEnabled(enabled: Boolean) {
        if (!enabled) {
            prefsStore.setScrollTrackingEnabled(false)
            return
        }
        viewModelScope.launch {
            val seed = withContext(Dispatchers.IO) {
                val knownSet = uiState.value.knownPackages.map { it.pkgName }.toSet()
                SUGGESTED_SCROLL_WATCHLIST_PACKAGES.filter { pkg ->
                    pkg in knownSet || isPackageInstalled(pkg)
                }.toSet()
            }
            prefsStore.setScrollTrackingEnabled(true, seedPackagesIfEmpty = seed)
        }
    }

    private fun isPackageInstalled(pkgName: String): Boolean {
        return runCatching {
            val pm = appContext.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkgName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkgName, 0)
            }
            true
        }.getOrDefault(false)
    }

    fun rescheduleWorkers() {
        KagamiWorkScheduler.ensureScheduled(appContext)
        refresh()
    }

    fun pairWithLanInvite(inviteUri: String) {
        if (lanBusyFlow.value) return
        viewModelScope.launch {
            lanBusyFlow.value = true
            lanFeedbackFlow.value = null
            val outcome = lanSyncClient.pairWithInvite(inviteUri)
            lanFeedbackFlow.value = outcome.message
            lanBusyFlow.value = false
            if (outcome.ok) {
                syncLanNow()
            }
        }
    }

    fun syncLanNow() {
        if (lanBusyFlow.value) return
        viewModelScope.launch {
            lanBusyFlow.value = true
            lanFeedbackFlow.value = null
            val outcome = lanSyncClient.syncIncremental(
                includeVespianBridge = prefsStore.settings.value.vespianBridgeEnabled
            )
            lanFeedbackFlow.value = outcome.message
            vespianNightsFlow.value = withContext(Dispatchers.IO) { vespianBridge.cachedNightsCount() }
            lanBusyFlow.value = false
        }
    }

    fun unpairLan() {
        lanSyncStore.clearPairing()
        lanFeedbackFlow.value = "связь с ПК удалена"
    }

    fun updateLanEndpoint(rawInput: String) {
        val currentPort = lanSyncStore.config.value.port
        val parsed = LanAddressGuard.parseHostPort(rawInput, defaultPort = currentPort)
        if (parsed == null) {
            lanFeedbackFlow.value = "нужен частный IPv4 (192.168.x.x, 10.x.x.x или 100.64–127.x.x)"
            return
        }
        lanSyncStore.updateManualEndpoint(parsed.first, parsed.second)
        lanFeedbackFlow.value = "адрес ПК обновлён: ${parsed.first}:${parsed.second}"
    }

    fun updateLanFallbackEndpoint(rawInput: String?) {
        val trimmed = rawInput?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            lanSyncStore.updateFallbackEndpoint(null)
            lanFeedbackFlow.value = "туннельный адрес удалён"
            return
        }
        val currentPort = lanSyncStore.config.value.fallbackPort
        val parsed = LanAddressGuard.parseHostPort(trimmed, defaultPort = currentPort)
        if (parsed == null) {
            lanFeedbackFlow.value = "нужен частный или туннельный IPv4 (100.64–127.x.x, 10.x.x.x, 172.16–31.x.x)"
            return
        }
        lanSyncStore.updateFallbackEndpoint(parsed.first, parsed.second)
        lanFeedbackFlow.value = "туннель сохранён: ${parsed.first}:${parsed.second}"
    }

    fun setLanSyncOutsideHomeWifi(enabled: Boolean) {
        lanSyncStore.setSyncOutsideHomeWifi(enabled)
        lanFeedbackFlow.value = if (enabled) {
            "синк вне домашнего Wi-Fi включён"
        } else {
            "синк только в домашнем Wi-Fi"
        }
    }

    fun syncVespianBridgeNow() {
        viewModelScope.launch {
            vespianFeedbackFlow.value = null
            val res = vespianBridge.pullSleepAndPushSignals(pushScreenSignals = true)
            vespianNightsFlow.value = res.nightsCount
            vespianFeedbackFlow.value = res.statusMessage
        }
    }

    fun rememberCurrentWifiAsHome() {
        viewModelScope.launch {
            homeWifiFeedbackFlow.value = null
            val snapshot = withContext(Dispatchers.IO) {
                DeviceSnapshotCollector(appContext, repository).collect(force = false)
            }
            val hash = snapshot.bssidHash
            if (snapshot.networkType == "wifi" && !hash.isNullOrBlank()) {
                prefsStore.setHomeNetworkHash(hash)
                homeWifiFeedbackFlow.value = "домашняя Wi-Fi запомнена (#${hash.take(6)})"
            } else {
                homeWifiFeedbackFlow.value = "подключитесь к домашнему Wi-Fi и нажмите ещё раз"
            }
        }
    }

    fun clearHomeWifi() {
        prefsStore.setHomeNetworkHash(null)
        homeWifiFeedbackFlow.value = "метка домашней сети сброшена"
    }

    fun runColdArchive() {
        if (transferBusyFlow.value) return
        viewModelScope.launch {
            transferBusyFlow.value = true
            transferMsgFlow.value = null
            runCatching {
                val res = archiver.archiveOlderThan(retentionDays = 90)
                dbStatsFlow.value = withContext(Dispatchers.IO) { repository.collectDatabaseStats() }
                transferMsgFlow.value = if (res.archivedMonths > 0) {
                    "Заархивировано месяцев: ${res.archivedMonths} (${res.archivedEvents} событий)"
                } else {
                    "Событий старше 90 дней пока нет"
                }
            }.onFailure { err ->
                transferMsgFlow.value = "Ошибка архивации: ${err.message ?: err::class.java.simpleName}"
            }
            transferBusyFlow.value = false
        }
    }

    fun exportBackup(uri: Uri) {
        if (transferBusyFlow.value) return
        viewModelScope.launch {
            transferBusyFlow.value = true
            transferMsgFlow.value = null
            runCatching {
                if (prefsStore.settings.value.vespianBridgeEnabled) {
                    runCatching { vespianBridge.pullSleepAndPushSignals(pushScreenSignals = false) }
                }
                val res = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        backupManager.exportZip(out)
                    } ?: error("Не удалось открыть файл для записи")
                }
                transferMsgFlow.value =
                    "Экспорт готов: ${res.totalEvents} событий, ${res.dailySummaries} дн. (${TelemetryFormatters.formatStorageMb(res.bytesWritten)})"
            }.onFailure { err ->
                transferMsgFlow.value = "Ошибка экспорта: ${err.message ?: err::class.java.simpleName}"
            }
            transferBusyFlow.value = false
        }
    }

    fun importBackup(uri: Uri) {
        if (transferBusyFlow.value) return
        viewModelScope.launch {
            transferBusyFlow.value = true
            transferMsgFlow.value = null
            runCatching {
                val res = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.use { input ->
                        backupManager.importZip(input)
                    } ?: error("Не удалось прочитать выбранный архив")
                }
                dbStatsFlow.value = withContext(Dispatchers.IO) { repository.collectDatabaseStats() }
                transferMsgFlow.value =
                    "Импортировано: +${res.importedEvents} событий, ${res.importedDailySummaries} дн., ${res.importedArchives} архивов"
            }.onFailure { err ->
                transferMsgFlow.value = "Ошибка импорта: ${err.message ?: err::class.java.simpleName}"
            }
            transferBusyFlow.value = false
        }
    }

    fun setGeoTrackingEnabled(enabled: Boolean) {
        prefsStore.setGeoTrackingEnabled(enabled)
        if (enabled) {
            KagamiWorkScheduler.ensureGeoScheduled(appContext)
            viewModelScope.launch {
                val tick = geoCollector.runAdaptiveTick()
                geoFeedbackFlow.value = when (tick.status) {
                    "home_wifi" -> "домашний Wi-Fi: GPS спит (0% расхода)"
                    "no_permission" -> "выдайте доступ к точной геолокации"
                    "ok" -> tick.liveStatus.currentZoneLabel?.let { "зона: $it" } ?: "геозоны активны"
                    else -> "геозоны включены"
                }
            }
        } else {
            KagamiWorkScheduler.cancelGeoTracking(appContext)
            geoFeedbackFlow.value = "геозоны выключены"
        }
    }

    fun importGeoJson(uri: Uri) {
        if (geoBusyFlow.value) return
        viewModelScope.launch {
            geoBusyFlow.value = true
            geoFeedbackFlow.value = null
            runCatching {
                val raw = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                        it.readText()
                    } ?: error("Не удалось прочитать GeoJSON")
                }
                val count = withContext(Dispatchers.IO) {
                    geoZoneStore.importGeoJson(raw, mergeWithExisting = false)
                }
                geoFeedbackFlow.value = "импортировано зон: $count"
            }.onFailure { err ->
                geoFeedbackFlow.value = "ошибка GeoJSON: ${err.message ?: err::class.java.simpleName}"
            }
            geoBusyFlow.value = false
        }
    }

    fun exportGeoJson(uri: Uri) {
        if (geoBusyFlow.value) return
        viewModelScope.launch {
            geoBusyFlow.value = true
            geoFeedbackFlow.value = null
            runCatching {
                val content = geoZoneStore.exportGeoJson()
                withContext(Dispatchers.IO) {
                    appContext.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(content)
                    } ?: error("Не удалось записать файл")
                }
                geoFeedbackFlow.value = "экспортировано зон: ${geoZoneStore.zones.value.size}"
            }.onFailure { err ->
                geoFeedbackFlow.value = "ошибка экспорта: ${err.message ?: err::class.java.simpleName}"
            }
            geoBusyFlow.value = false
        }
    }

    fun rememberCurrentPlace(
        label: String,
        category: GeoCategory,
        radiusM: Int,
        onDone: () -> Unit = {}
    ) {
        if (geoBusyFlow.value) return
        viewModelScope.launch {
            geoBusyFlow.value = true
            geoFeedbackFlow.value = "определяем координаты…"
            if (!PermissionInspector.hasFineLocationPermission(appContext)) {
                geoFeedbackFlow.value = "сначала выдайте разрешение на точную геолокацию"
                geoBusyFlow.value = false
                return@launch
            }
            val fix = geoCollector.captureCurrentFixForZone()
            if (fix == null) {
                geoFeedbackFlow.value = "не удалось получить сигнал GPS — попробуйте у окна или на улице"
                geoBusyFlow.value = false
                return@launch
            }
            val saved = withContext(Dispatchers.IO) {
                geoZoneStore.upsertCircleZone(
                    label = label,
                    category = category,
                    lat = fix.lat,
                    lon = fix.lon,
                    radiusM = radiusM.toDouble()
                )
            }
            geoFeedbackFlow.value = "сохранено: ${saved.label} (${radiusM} м, точн. ±${fix.accuracyM.toInt()} м)"
            geoBusyFlow.value = false
            onDone()
        }
    }

    fun deleteGeoZone(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            geoZoneStore.deleteZone(id)
        }
    }

    class Factory(
        private val context: Context,
        private val repository: TelemetryRepository,
        private val archiver: ColdArchiver,
        private val backupManager: BackupTransferManager,
        private val prefsStore: KagamiPrefsStore,
        private val lanSyncStore: LanSyncStore,
        private val lanSyncClient: LanSyncClient,
        private val vespianBridge: VespianBridgeClient,
        private val geoZoneStore: GeoZoneStore,
        private val geoTripTrackStore: GeoTripTrackStore,
        private val geoCollector: GeoLocationCollector
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HealthViewModel(
                context.applicationContext,
                repository,
                archiver,
                backupManager,
                prefsStore,
                lanSyncStore,
                lanSyncClient,
                vespianBridge,
                geoZoneStore,
                geoTripTrackStore,
                geoCollector
            ) as T
        }
    }
}

private data class GeoHealthBundle(
    val zones: List<GeoZone>,
    val trips: List<StoredGeoTrip>,
    val live: GeoLiveStatus,
    val busy: Boolean,
    val feedback: String?
)

private data class DiagBundle(
    val perms: PermissionAudit,
    val bg: BackgroundHealthReport?,
    val stats: DatabaseStats?,
    val vespianInstalled: Boolean,
    val vespianNights: Int
)

private data class LanBundle(
    val config: LanSyncConfig,
    val busy: Boolean,
    val feedback: String?,
    val vespianFeedback: String?,
    val knownPackages: List<PackageEntity>,
    val lanLog: LanLogSnapshot = LanLogSnapshot(),
    val lanLogFeedback: String? = null
)

private data class ActionBundle(
    val isRefreshing: Boolean,
    val transferBusy: Boolean,
    val transferMessage: String?,
    val homeWifiFeedback: String?,
    val updateState: UpdateUiState
)
