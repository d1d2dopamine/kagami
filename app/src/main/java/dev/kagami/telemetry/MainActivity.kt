package dev.kagami.telemetry

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.kagami.telemetry.collector.MediaSessionLiveRegistry
import dev.kagami.telemetry.data.music.PlaylistImporter
import dev.kagami.telemetry.data.prefs.KagamiSettings
import dev.kagami.telemetry.diagnostics.PermissionInspector
import dev.kagami.telemetry.sync.LanLog
import dev.kagami.telemetry.ui.components.KagamiGlyph
import dev.kagami.telemetry.ui.components.KagamiGlyphIcon
import dev.kagami.telemetry.ui.components.LocalRecordingMode
import dev.kagami.telemetry.ui.health.HealthScreen
import dev.kagami.telemetry.ui.health.HealthViewModel
import dev.kagami.telemetry.data.export.SmartMediaTrackSummary
import dev.kagami.telemetry.ui.home.HomeScreen
import dev.kagami.telemetry.ui.home.DayTrackSheet
import dev.kagami.telemetry.ui.home.HomeViewModel
import dev.kagami.telemetry.ui.music.MediaSection
import dev.kagami.telemetry.ui.music.MusicScreen
import dev.kagami.telemetry.ui.music.MusicViewModel
import dev.kagami.telemetry.ui.onboarding.OnboardingScreen
import dev.kagami.telemetry.ui.profile.ProfileScreen
import dev.kagami.telemetry.ui.profile.ProfileViewModel
import dev.kagami.telemetry.ui.theme.KagamiTheme
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.update.UpdateDownload
import dev.kagami.telemetry.update.UpdateLogic
import dev.kagami.telemetry.widget.KagamiTodayWidgetUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private enum class KagamiTab(val label: String, val glyph: KagamiGlyph) {
    TODAY("Главная", KagamiGlyph.HOME),
    MEDIA("Медиа", KagamiGlyph.MEDIA),
    PROFILE("Профиль", KagamiGlyph.PERSON),
    SYSTEM("Настройки", KagamiGlyph.SLIDERS)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        val app = application as KagamiApplication

        setContent {
            val uiSettings by app.prefsStore.settings.collectAsStateWithLifecycle()
            KagamiTheme(settings = uiSettings) {
                CompositionLocalProvider(LocalRecordingMode provides uiSettings.recordingModeEnabled) {
                    KagamiRootApp(app, uiSettings)
                }
            }
        }
    }
}

@Composable
private fun KagamiRootApp(
    app: KagamiApplication,
    settings: KagamiSettings
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val homeViewModel: HomeViewModel = viewModel(
        factory = HomeViewModel.Factory(
            context,
            app.repository,
            app.syncCoordinator,
            app.prefsStore,
            app.favoriteTracksStore,
            app.pcActivityStore,
            app.geoZoneStore,
            app.geoTripTrackStore,
            app.geoCollector
        )
    )
    val musicViewModel: MusicViewModel = viewModel(
        factory = MusicViewModel.Factory(app.listeningStore)
    )
    val profileViewModel: ProfileViewModel = viewModel(
        factory = ProfileViewModel.Factory(
            app.database,
            app.repository,
            app.listeningStore,
            app.favoriteTracksStore,
            app.pcActivityStore,
            app.prefsStore,
            app.geoZoneStore,
            app.geoTripTrackStore
        )
    )
    val healthViewModel: HealthViewModel = viewModel(
        factory = HealthViewModel.Factory(
            context,
            app.repository,
            app.coldArchiver,
            app.backupManager,
            app.prefsStore,
            app.lanSyncStore,
            app.lanSyncClient,
            app.vespianBridge,
            app.geoZoneStore,
            app.geoTripTrackStore,
            app.geoCollector
        )
    )

    var showOnboarding by rememberSaveable {
        mutableStateOf(!PermissionInspector.hasUsageStatsPermission(context))
    }
    var mediaOrigin by rememberSaveable { mutableStateOf(KagamiTab.TODAY) }
    var activeTab by rememberSaveable { mutableStateOf(KagamiTab.TODAY) }
    var visitedTabs by remember { mutableStateOf(setOf(activeTab)) }
    var playlistImportFeedback by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(activeTab) {
        if (activeTab !in visitedTabs) {
            visitedTabs = visitedTabs + activeTab
        }
    }

    // Pre-warm Music, Profile, and System ViewModels right after the first Today frame renders
    // so switching tabs is instantaneous with zero empty/loading flash.
    LaunchedEffect(showOnboarding) {
        if (!showOnboarding) {
            delay(180L)
            musicViewModel.warmUp()
            profileViewModel.warmUp()
            healthViewModel.warmUp()
        }
    }

    val playlistImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                playlistImportFeedback = "читаем список…"
                val msg = importPlaylistFromUri(context, uri, app)
                playlistImportFeedback = msg
            }
        }
    }

    val openPlaylistPicker = {
        playlistImportLauncher.launch(
            arrayOf(
                "text/csv",
                "text/comma-separated-values",
                "text/plain",
                "text/markdown",
                "application/json",
                "audio/x-mpegurl",
                "*/*"
            )
        )
    }

    // A long open session gets fresh snapshots too. No timer when paused or onboarding.
    LaunchedEffect(lifecycleOwner, showOnboarding) {
        if (showOnboarding) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var previous: LocalDate? = null
            var ticks = 0
            while (true) {
                val today = LocalDate.now()
                if (today != previous) {
                    profileViewModel.refreshDate(today)
                    musicViewModel.refreshDate(today)
                    if (previous != null) homeViewModel.refreshLocalState()
                    previous = today
                }
                if (ticks == 4) {
                    homeViewModel.refreshWhileVisible()
                    if (activeTab == KagamiTab.SYSTEM) healthViewModel.refresh()
                    ticks = 0
                }
                delay(15_000L)
                ticks++
            }
        }
    }

    // Refresh lightweight delta telemetry whenever the app resumes (on any tab) so Today,
    // Media, Profile and System always reflect fresh data without manual refresh taps.
    DisposableEffect(lifecycleOwner, showOnboarding) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                PermissionInspector.requestMediaListenerRebindIfGranted(context)
                if (!showOnboarding) {
                    homeViewModel.onAppResumed()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    if (showOnboarding) {
        OnboardingRoute(
            app = app,
            onFinish = {
                showOnboarding = false
                activeTab = KagamiTab.TODAY
                homeViewModel.collectNow()
            }
        )
        return
    }

    val colors = LocalKagamiColors.current
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        containerColor = colors.background,
        bottomBar = {
            KagamiBottomBar(
                activeTab = activeTab,
                onSelect = { tab ->
                    if (tab == KagamiTab.MEDIA) mediaOrigin = KagamiTab.TODAY
                    activeTab = tab
                    if (tab == KagamiTab.TODAY) {
                        homeViewModel.onAppResumed(deferMs = 350L)
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Keep already-visited tabs alive in a z-ordered stack so switching tabs never
            // disposes LazyColumn state or flashes a blank frame while recomposing.
            KagamiTab.entries.forEach { tab ->
                if (tab !in visitedTabs) return@forEach
                val isSelected = tab == activeTab
                val tabAlpha by animateFloatAsState(
                    targetValue = if (isSelected) 1f else 0f,
                    animationSpec = tween(durationMillis = 130, easing = FastOutSlowInEasing),
                    label = "tab-alpha-${tab.name}"
                )
                val tabOffsetPx by animateFloatAsState(
                    targetValue = if (isSelected) 0f else 10f,
                    animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                    label = "tab-offset-${tab.name}"
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(if (isSelected) 1f else 0f)
                        .graphicsLayer {
                            alpha = tabAlpha
                            translationY = tabOffsetPx
                        }
                        .background(colors.background)
                        .then(
                            if (isSelected) {
                                Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {}
                                )
                            } else {
                                Modifier.clearAndSetSemantics {}
                            }
                        )
                ) {
                    when (tab) {
                        KagamiTab.TODAY -> {
                            val homeState by homeViewModel.uiState.collectAsStateWithLifecycle()
                            val week by homeViewModel.weekDurations.collectAsStateWithLifecycle()
                            var selectedTrack by remember(homeState.selectedDate, isSelected) {
                                mutableStateOf<SmartMediaTrackSummary?>(null)
                            }
                            selectedTrack?.let { track ->
                                DayTrackSheet(
                                    track, homeState.selectedDate, app.listeningStore,
                                    onToggleFavorite = { artist, title -> app.favoriteTracksStore.toggleFavorite(artist, title) },
                                    onDismiss = { selectedTrack = null }
                                )
                            }
                            HomeScreen(
                                onOpenTrack = { selectedTrack = it },
                                week = week,
                                state = homeState,
                                settings = settings,
                                isActive = isSelected,
                                onSleep = app.prefsStore::setManualSleep,
                                moodTagsEnabled = settings.moodTagsEnabled,
                                mediaTrackingEnabled = settings.mediaTrackingEnabled,
                                scrollTrackingEnabled = settings.scrollTrackingEnabled,
                                geoTrackingEnabled = settings.geoTrackingEnabled,
                                onOpenMusic = {
                                    mediaOrigin = activeTab
                                    musicViewModel.openPeriod(
                                        days = 1,
                                        endDay = homeState.selectedDate,
                                        section = MediaSection.MUSIC
                                    )
                                    activeTab = KagamiTab.MEDIA
                                },
                                onOpenVideos = {
                                    mediaOrigin = activeTab
                                    musicViewModel.openPeriod(
                                        days = 1,
                                        endDay = homeState.selectedDate,
                                        section = MediaSection.VIDEO
                                    )
                                    activeTab = KagamiTab.MEDIA
                                },
                                onCollectNow = { homeViewModel.collectNow() },
                                onSelectDate = homeViewModel::selectDate,
                                onOpenOnboarding = { showOnboarding = true },
                                onSaveMoodTag = { e, a, f, tags, note ->
                                    homeViewModel.saveMoodTag(e, a, f, tags, note)
                                },
                                onSetCategory = app.prefsStore::setCategory,
                                onInspectApp = { pkg, label ->
                                    homeViewModel.analyzeAppDeepDive(pkg, label)
                                },
                                onToggleScrollWatchlist = { pkg ->
                                    homeViewModel.toggleScrollWatchlistPackage(pkg)
                                }
                            )
                        }

                        KagamiTab.MEDIA -> {
                            val musicState by musicViewModel.uiState.collectAsStateWithLifecycle()
                            val live by MediaSessionLiveRegistry.state.collectAsStateWithLifecycle()
                            val importedTracks by app.favoriteTracksStore.importedTracks.collectAsStateWithLifecycle()
                            var notifAccess by remember {
                                mutableStateOf(PermissionInspector.hasNotificationListenerPermission(context))
                            }
                            DisposableEffect(lifecycleOwner) {
                                val obs = LifecycleEventObserver { _, ev ->
                                    if (ev == Lifecycle.Event.ON_RESUME) {
                                        notifAccess = PermissionInspector.hasNotificationListenerPermission(context)
                                    }
                                }
                                lifecycleOwner.lifecycle.addObserver(obs)
                                onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
                            }
                            MusicScreen(
                                state = musicState,
                                onSelectTab = musicViewModel::setTab,
                                onSelectTopCategory = musicViewModel::setTopCategory,
                                onSelectPeriodEnd = musicViewModel::selectPeriodEnd,
                                onDays = musicViewModel::setDays,
                                onSelectSource = musicViewModel::setSource,
                                onSelectOrder = musicViewModel::setOrder,
                                onQueryChange = musicViewModel::setQuery,
                                onToggleLikedOnly = musicViewModel::setLikedOnly,
                                onRetry = musicViewModel::retry,
                                tracking = settings.mediaTrackingEnabled,
                                access = notifAccess,
                                live = live,
                                importedTracks = importedTracks,
                                importFeedback = playlistImportFeedback,
                                onImportPlaylist = openPlaylistPicker,
                                onClearImportedPlaylist = {
                                    app.favoriteTracksStore.clearImported()
                                    playlistImportFeedback = "список очищен"
                                },
                                onToggleFavorite = { artist, title ->
                                    app.favoriteTracksStore.toggleFavorite(artist, title)
                                },
                                onEnable = {
                                    app.prefsStore.setMediaTrackingEnabled(true)
                                    if (notifAccess) {
                                        PermissionInspector.requestMediaListenerRebindIfGranted(context)
                                    } else {
                                        PermissionInspector.openNotificationListenerSettings(context)
                                    }
                                },
                                onBack = { activeTab = mediaOrigin },
                                isActiveTab = isSelected
                            )
                        }

                        KagamiTab.PROFILE -> {
                            val profileState by profileViewModel.uiState.collectAsStateWithLifecycle()
                            ProfileScreen(
                                state = profileState,
                                onPeriod = profileViewModel::selectPeriod,
                                onSelectDateFromWeek = { date ->
                                    homeViewModel.selectDate(date)
                                    activeTab = KagamiTab.TODAY
                                },
                                onOpenMusic = {
                                    mediaOrigin = activeTab
                                    musicViewModel.openPeriod(
                                        days = 0,
                                        endDay = LocalDate.now(),
                                        section = MediaSection.MUSIC
                                    )
                                    activeTab = KagamiTab.MEDIA
                                }
                            )
                        }

                        KagamiTab.SYSTEM -> {
                            SystemRoute(
                                app = app,
                                healthViewModel = healthViewModel,
                                settings = settings,
                                isActiveTab = isSelected,
                                onOpenOnboarding = { showOnboarding = true },
                                onImportPlaylist = openPlaylistPicker,
                                onPermissionChanged = { homeViewModel.refreshLocalState() }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingRoute(
    app: KagamiApplication,
    onFinish: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val healthViewModel: HealthViewModel = viewModel(
        factory = HealthViewModel.Factory(
            context,
            app.repository,
            app.coldArchiver,
            app.backupManager,
            app.prefsStore,
            app.lanSyncStore,
            app.lanSyncClient,
            app.vespianBridge,
            app.geoZoneStore,
            app.geoTripTrackStore,
            app.geoCollector
        )
    )
    val healthState by healthViewModel.uiState.collectAsStateWithLifecycle()
    val activityPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { healthViewModel.refresh() }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, ev ->
            if (ev == Lifecycle.Event.ON_RESUME) healthViewModel.refresh()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    OnboardingScreen(
        profile = healthState.profile,
        permissions = healthState.permissions,
        mediaLiveState = healthState.mediaLiveState,
        onOpenUsageSettings = { PermissionInspector.openUsageAccessSettings(context) },
        onOpenAppDetails = { PermissionInspector.openAppDetailsSettings(context) },
        onRequestBatteryUnrestricted = {
            PermissionInspector.requestIgnoreBatteryOptimizations(context)
        },
        onRequestActivityRecognition = {
            activityPermissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
        },
        onOpenNotificationSettings = {
            PermissionInspector.openNotificationListenerSettings(context)
        },
        onEnableMediaTracking = {
            app.prefsStore.setMediaTrackingEnabled(true)
        },
        onFinish = onFinish
    )
}

@Composable
private fun SystemRoute(
    app: KagamiApplication,
    healthViewModel: HealthViewModel,
    settings: KagamiSettings,
    isActiveTab: Boolean,
    onOpenOnboarding: () -> Unit,
    onImportPlaylist: () -> Unit,
    onPermissionChanged: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val healthState by healthViewModel.uiState.collectAsStateWithLifecycle()
    val importedTracks by app.favoriteTracksStore.importedTracks.collectAsStateWithLifecycle()

    val activityPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        onPermissionChanged()
        healthViewModel.refresh()
    }
    val fineLocationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onPermissionChanged()
        healthViewModel.refresh()
    }
    val backgroundLocationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        onPermissionChanged()
        healthViewModel.refresh()
    }
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri -> if (uri != null) healthViewModel.exportBackup(uri) }
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) healthViewModel.importBackup(uri) }
    val importGeoJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) healthViewModel.importGeoJson(uri) }
    val exportGeoJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/geo+json")
    ) { uri -> if (uri != null) healthViewModel.exportGeoJson(uri) }
    val exportLanLogLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri -> if (uri != null) healthViewModel.exportLanLog(uri) }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, ev ->
            if (ev == Lifecycle.Event.ON_RESUME) healthViewModel.refresh()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    HealthScreen(
        state = healthState,
        settings = settings,
        prefs = app.prefsStore,
        onSelectPalette = {
            app.prefsStore.setPalette(it)
            scope.launch(Dispatchers.IO) { runCatching { KagamiTodayWidgetUpdater.refreshAll(context) } }
        },
        onSetGreyLighting = {
            app.prefsStore.setUseGreyLighting(it)
            scope.launch(Dispatchers.IO) { runCatching { KagamiTodayWidgetUpdater.refreshAll(context) } }
        },
        onSetRoundedCorners = { app.prefsStore.setRoundedCorners(it) },
        onSetRecordingModeEnabled = { app.prefsStore.setRecordingModeEnabled(it) },
        onSetNotificationCountEnabled = { app.prefsStore.setNotificationCountEnabled(it) },
        onSetMoodTagsEnabled = { app.prefsStore.setMoodTagsEnabled(it) },
        onSetVespianBridgeEnabled = { app.prefsStore.setVespianBridgeEnabled(it) },
        onSetMediaTrackingEnabled = { enabled ->
            app.prefsStore.setMediaTrackingEnabled(enabled)
            if (enabled) PermissionInspector.requestMediaListenerRebindIfGranted(context)
        },
        onSetScrollTrackingEnabled = { healthViewModel.setScrollTrackingEnabled(it) },
        onToggleScrollWatchlistPackage = { app.prefsStore.toggleScrollWatchlistPackage(it) },
        onSetScrollThresholdMin = { app.prefsStore.setScrollLongSessionThresholdMin(it) },
        onSetGeoTrackingEnabled = { healthViewModel.setGeoTrackingEnabled(it) },
        onSetExportGeoTracksEnabled = { app.prefsStore.setExportGeoTracksEnabled(it) },
        onImportGeoJson = {
            importGeoJsonLauncher.launch(arrayOf("application/geo+json", "application/json", "*/*"))
        },
        onExportGeoJson = {
            exportGeoJsonLauncher.launch("zones.geojson")
        },
        onRememberCurrentPlace = { label, category, radiusM, onDone ->
            healthViewModel.rememberCurrentPlace(label, category, radiusM, onDone)
        },
        onDeleteGeoZone = { healthViewModel.deleteGeoZone(it) },
        onRequestFineLocation = {
            fineLocationLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        },
        onRequestBackgroundLocation = {
            backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        },
        onSetUpdateMainChannel = { app.prefsStore.setUpdateMainChannel(it) },
        onCheckUpdates = { healthViewModel.checkForUpdates() },
        onDownloadUpdate = { healthViewModel.downloadAndInstallUpdate() },
        onInstallPendingUpdate = { healthViewModel.installPendingApkOrOpenPermission() },
        onSaveGithubToken = { healthViewModel.saveGithubUpdateToken(it) },
        onOpenReleasesPage = { UpdateDownload.openUrlInBrowser(context, UpdateLogic.RELEASES_PAGE) },
        onOpenNotificationSettings = { PermissionInspector.openNotificationListenerSettings(context) },
        onRememberHomeWifi = { healthViewModel.rememberCurrentWifiAsHome() },
        onClearHomeWifi = { healthViewModel.clearHomeWifi() },
        onPairLan = { healthViewModel.pairWithLanInvite(it) },
        onSyncLanNow = { healthViewModel.syncLanNow() },
        onUnpairLan = { healthViewModel.unpairLan() },
        onUpdateLanEndpoint = { healthViewModel.updateLanEndpoint(it) },
        onUpdateLanFallbackEndpoint = { healthViewModel.updateLanFallbackEndpoint(it) },
        onSetLanSyncOutsideHomeWifi = { healthViewModel.setLanSyncOutsideHomeWifi(it) },
        onRefreshLanLog = { healthViewModel.refreshLanLog() },
        onClearLanLog = { healthViewModel.clearLanLog() },
        onCopyLanLog = {
            val raw = healthState.lanLog.rawText
            if (raw.isBlank()) {
                healthViewModel.setLanLogFeedback("лог пуст")
            } else {
                val textToCopy = if (settings.recordingModeEnabled) {
                    raw.lines().joinToString("\n") { LanLog.maskForRecording(it) }
                } else {
                    raw
                }
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText("Kagami LAN sync log", textToCopy))
                healthViewModel.setLanLogFeedback("лог скопирован")
            }
        },
        onShareLanLog = {
            val chooser = LanLog.createShareIntent(context)
            if (chooser != null) {
                runCatching { context.startActivity(chooser) }
                    .onFailure { healthViewModel.setLanLogFeedback("не удалось открыть отправку") }
            } else {
                healthViewModel.setLanLogFeedback("не удалось подготовить файл лога")
            }
        },
        onExportLanLog = {
            val stamp = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
            exportLanLogLauncher.launch("kagami-lan-sync-$stamp.log")
        },
        onOpenLanLogExternal = {
            val opened = LanLog.openExternalViewer(context)
            if (!opened) {
                healthViewModel.setLanLogFeedback("нет приложения для просмотра .log")
            }
        },
        onSyncVespianNow = { healthViewModel.syncVespianBridgeNow() },
        onExportBackup = {
            val stamp = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
            exportLauncher.launch("kagami_export_$stamp.zip")
        },
        onImportBackup = {
            importLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
        },
        onImportPlaylist = onImportPlaylist,
        importedPlaylistCount = importedTracks.size,
        onRunColdArchive = { healthViewModel.runColdArchive() },
        onOpenOnboarding = onOpenOnboarding,
        onOpenUsageSettings = { PermissionInspector.openUsageAccessSettings(context) },
        onRequestBatteryUnrestricted = { PermissionInspector.requestIgnoreBatteryOptimizations(context) },
        onRequestActivityRecognition = {
            activityPermissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
        },
        onOpenAppDetails = { PermissionInspector.openAppDetailsSettings(context) },
        onRefreshDiagnostics = { healthViewModel.refresh() },
        onRescheduleWorkers = { healthViewModel.rescheduleWorkers() },
        isActiveTab = isActiveTab
    )
}

private suspend fun importPlaylistFromUri(
    context: Context,
    uri: Uri,
    app: KagamiApplication
): String = withContext(Dispatchers.IO) {
    runCatching {
        val fileName = resolveDisplayName(context, uri)
        val content = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
            it.readText()
        } ?: return@runCatching "не удалось прочитать файл"
        val parsed = PlaylistImporter.parse(content, fileName)
        if (parsed.tracks.isEmpty()) {
            return@runCatching "в файле не найдено треков"
        }
        val added = app.favoriteTracksStore.importPlaylist(parsed.tracks)
        val total = app.favoriteTracksStore.importedTracks.value.size
        "импорт (${parsed.format}): +$added, всего $total"
    }.getOrElse { err ->
        "ошибка импорта: ${err.message ?: err::class.java.simpleName}"
    }
}

private fun resolveDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment
}

@Composable
private fun KagamiBottomBar(
    activeTab: KagamiTab,
    onSelect: (KagamiTab) -> Unit
) {
    val colors = LocalKagamiColors.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.background)
            .navigationBarsPadding()
            .selectableGroup()
            .padding(horizontal = 4.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        KagamiTab.entries.forEach { tab ->
            val selected = tab == activeTab
            val tint = if (selected) colors.accent else colors.muted
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 54.dp)
                    .selectable(
                        selected = selected,
                        role = Role.Tab,
                        onClick = { onSelect(tab) }
                    ),
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                KagamiGlyphIcon(tab.glyph, tint, size = 23.dp, filled = selected)
                Text(
                    text = tab.label,
                    color = tint,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
}
