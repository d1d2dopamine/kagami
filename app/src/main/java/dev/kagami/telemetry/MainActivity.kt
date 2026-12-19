package dev.kagami.telemetry

import android.Manifest
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.kagami.telemetry.diagnostics.PermissionInspector
import dev.kagami.telemetry.ui.components.KagamiGlyph
import dev.kagami.telemetry.ui.components.KagamiGlyphIcon
import dev.kagami.telemetry.ui.components.KagamiHairline
import dev.kagami.telemetry.ui.components.LocalRecordingMode
import dev.kagami.telemetry.ui.health.HealthScreen
import dev.kagami.telemetry.ui.health.HealthViewModel
import dev.kagami.telemetry.ui.home.HomeScreen
import dev.kagami.telemetry.ui.home.HomeViewModel
import dev.kagami.telemetry.ui.music.MusicScreen
import dev.kagami.telemetry.ui.onboarding.OnboardingScreen
import dev.kagami.telemetry.ui.profile.ProfileScreen
import dev.kagami.telemetry.ui.profile.ProfileViewModel
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.KagamiTheme
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.kagamiControlShape
import dev.kagami.telemetry.update.UpdateDownload
import dev.kagami.telemetry.update.UpdateLogic
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private enum class KagamiTab(val label: String, val glyph: KagamiGlyph) {
    TODAY("сегодня", KagamiGlyph.RHYTHM),
    MUSIC("музыка", KagamiGlyph.VINYL),
    PROFILE("профиль", KagamiGlyph.PERSON),
    SYSTEM("система", KagamiGlyph.SLIDERS)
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
    settings: dev.kagami.telemetry.data.prefs.KagamiSettings
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val homeViewModel: HomeViewModel = viewModel(
        factory = HomeViewModel.Factory(
            context,
            app.repository,
            app.syncCoordinator,
            app.prefsStore,
            app.favoriteTracksStore
        )
    )
    val profileViewModel: ProfileViewModel = viewModel(
        factory = ProfileViewModel.Factory(
            app.database,
            app.repository,
            app.listeningStore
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
            app.vespianBridge
        )
    )

    val homeState by homeViewModel.uiState.collectAsStateWithLifecycle()
    val profileState by profileViewModel.uiState.collectAsStateWithLifecycle()
    val healthState by healthViewModel.uiState.collectAsStateWithLifecycle()

    var showOnboarding by rememberSaveable {
        mutableStateOf(!PermissionInspector.hasUsageStatsPermission(context))
    }
    var activeTab by rememberSaveable { mutableStateOf(KagamiTab.TODAY) }

    val tabState = rememberSaveableStateHolder()
    var musicDays by rememberSaveable { mutableStateOf(0) }
    var musicEnd by rememberSaveable { mutableStateOf(LocalDate.now().toEpochDay()) }

    val activityPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        homeViewModel.refreshLocalState()
        healthViewModel.refresh()
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            healthViewModel.exportBackup(uri)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            healthViewModel.importBackup(uri)
        }
    }

    LaunchedEffect(Unit) {
        homeViewModel.onAppResumed()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                PermissionInspector.requestMediaListenerRebindIfGranted(context)
                homeViewModel.onAppResumed()
                healthViewModel.refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    if (showOnboarding) {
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
                    activeTab = tab
                    when (tab) {
                        KagamiTab.SYSTEM -> healthViewModel.refresh()
                        KagamiTab.TODAY -> homeViewModel.onAppResumed()
                        else -> homeViewModel.refreshLocalState()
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
            tabState.SaveableStateProvider(activeTab.name) {
                when (activeTab) {
                    KagamiTab.TODAY -> HomeScreen(
                        state = homeState,
                        moodTagsEnabled = settings.moodTagsEnabled,
                        mediaTrackingEnabled = settings.mediaTrackingEnabled,
                        scrollTrackingEnabled = settings.scrollTrackingEnabled,
                        onOpenMusic = {
                            tabState.removeState(KagamiTab.MUSIC.name)
                            musicDays = 1
                            musicEnd = homeState.selectedDate.toEpochDay()
                            activeTab = KagamiTab.MUSIC
                        },
                        onCollectNow = { homeViewModel.collectNow() },
                        onSelectDate = homeViewModel::selectDate,
                        onOpenOnboarding = { showOnboarding = true },
                        onSaveMoodTag = { e, a, f, tags, note ->
                            homeViewModel.saveMoodTag(e, a, f, tags, note)
                        }
                    )
                    KagamiTab.MUSIC -> MusicScreen(
                        store = app.listeningStore,
                        endDay = LocalDate.ofEpochDay(musicEnd),
                        days = musicDays,
                        onSelectPeriodEnd = { musicEnd = it.toEpochDay() },
                        onDays = {
                            if (musicDays == 0) musicEnd = LocalDate.now().toEpochDay()
                            musicDays = it
                        },
                        tracking = settings.mediaTrackingEnabled,
                        access = healthState.permissions?.notificationAccessGranted == true,
                        live = healthState.mediaLiveState,
                        onToggleFavorite = { artist, title ->
                            app.favoriteTracksStore.toggleFavorite(artist, title)
                        },
                        onEnable = {
                            app.prefsStore.setMediaTrackingEnabled(true)
                            if (healthState.permissions?.notificationAccessGranted == true) {
                                PermissionInspector.requestMediaListenerRebindIfGranted(context)
                            } else {
                                PermissionInspector.openNotificationListenerSettings(context)
                            }
                        },
                        onBack = { activeTab = KagamiTab.TODAY }
                    )
                    KagamiTab.PROFILE -> ProfileScreen(
                        state = profileState,
                        onSelectDateFromWeek = { date ->
                            homeViewModel.selectDate(date)
                            activeTab = KagamiTab.TODAY
                        },
                        onOpenMusic = {
                            tabState.removeState(KagamiTab.MUSIC.name)
                            musicDays = 0
                            musicEnd = LocalDate.now().toEpochDay()
                            activeTab = KagamiTab.MUSIC
                        }
                    )
                    KagamiTab.SYSTEM -> HealthScreen(
                        state = healthState,
                        settings = settings,
                        onSelectPalette = { app.prefsStore.setPalette(it) },
                        onSetGreyLighting = { app.prefsStore.setUseGreyLighting(it) },
                        onSetRoundedCorners = { app.prefsStore.setRoundedCorners(it) },
                        onSetRecordingModeEnabled = { app.prefsStore.setRecordingModeEnabled(it) },
                        onSetMoodTagsEnabled = { app.prefsStore.setMoodTagsEnabled(it) },
                        onSetVespianBridgeEnabled = { app.prefsStore.setVespianBridgeEnabled(it) },
                        onSetMediaTrackingEnabled = { enabled ->
                            app.prefsStore.setMediaTrackingEnabled(enabled)
                            if (enabled) {
                                PermissionInspector.requestMediaListenerRebindIfGranted(context)
                            }
                        },
                        onSetScrollTrackingEnabled = { enabled ->
                            healthViewModel.setScrollTrackingEnabled(enabled)
                        },
                        onToggleScrollWatchlistPackage = { pkgName ->
                            app.prefsStore.toggleScrollWatchlistPackage(pkgName)
                        },
                        onSetScrollThresholdMin = { mins ->
                            app.prefsStore.setScrollLongSessionThresholdMin(mins)
                        },
                        onSetUpdateMainChannel = { enabled ->
                            app.prefsStore.setUpdateMainChannel(enabled)
                        },
                        onCheckUpdates = { healthViewModel.checkForUpdates() },
                        onDownloadUpdate = { healthViewModel.downloadAndInstallUpdate() },
                        onInstallPendingUpdate = { healthViewModel.installPendingApkOrOpenPermission() },
                        onSaveGithubToken = { token -> healthViewModel.saveGithubUpdateToken(token) },
                        onOpenReleasesPage = { UpdateDownload.openUrlInBrowser(context, UpdateLogic.RELEASES_PAGE) },
                        onOpenNotificationSettings = {
                            PermissionInspector.openNotificationListenerSettings(context)
                        },
                        onRememberHomeWifi = { healthViewModel.rememberCurrentWifiAsHome() },
                        onClearHomeWifi = { healthViewModel.clearHomeWifi() },
                        onPairLan = { healthViewModel.pairWithLanInvite(it) },
                        onSyncLanNow = { healthViewModel.syncLanNow() },
                        onUnpairLan = { healthViewModel.unpairLan() },
                        onSyncVespianNow = { healthViewModel.syncVespianBridgeNow() },
                        onExportBackup = {
                            val stamp = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
                            exportLauncher.launch("kagami_export_$stamp.zip")
                        },
                        onImportBackup = {
                            importLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                        },
                        onRunColdArchive = { healthViewModel.runColdArchive() },
                        onOpenOnboarding = { showOnboarding = true },
                        onOpenUsageSettings = { PermissionInspector.openUsageAccessSettings(context) },
                        onRequestBatteryUnrestricted = {
                            PermissionInspector.requestIgnoreBatteryOptimizations(context)
                        },
                        onRequestActivityRecognition = {
                            activityPermissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                        },
                        onOpenAppDetails = { PermissionInspector.openAppDetailsSettings(context) },
                        onRefreshDiagnostics = { healthViewModel.refresh() },
                        onRescheduleWorkers = { healthViewModel.rescheduleWorkers() }
                    )
                }
            }
        }
    }
}

@Composable
private fun KagamiBottomBar(
    activeTab: KagamiTab,
    onSelect: (KagamiTab) -> Unit
) {
    val colors = LocalKagamiColors.current
    val shape = kagamiControlShape()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.background)
            .navigationBarsPadding()
    ) {
        KagamiHairline()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .heightIn(min = 60.dp)
                .padding(horizontal = KagamiSpace.sm, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            KagamiTab.entries.forEach { tab ->
                val selected = tab == activeTab
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 50.dp)
                        .clip(shape)
                        .background(if (selected) colors.panel else colors.background)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(tab) })
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    KagamiGlyphIcon(
                        glyph = tab.glyph,
                        color = if (selected) colors.accent else colors.muted,
                        accentColor = if (selected) colors.accent else colors.muted,
                        size = 18.dp
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) colors.ink else colors.muted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
