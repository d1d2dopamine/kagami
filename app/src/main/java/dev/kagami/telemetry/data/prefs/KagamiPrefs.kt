package dev.kagami.telemetry.data.prefs

import android.content.Context
import dev.kagami.telemetry.collector.HomePresenceAnalyzer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

import dev.kagami.telemetry.collector.AppCategory

data class KagamiSettings(
    val homeFocus: String = "sleep",
    val sleepScene: String = "shrine",
    val sceneMotion: Boolean = true,
    val manualSleepStart: Long = 0,
    val manualSleepEnd: Long = 0,
    val categoryOverrides: Map<String, AppCategory> = emptyMap(),
    val paletteId: String = DEFAULT_PALETTE_ID,
    val useGreyLighting: Boolean = false,
    val roundedCorners: Boolean = true,
    val moodTagsEnabled: Boolean = false,
    val vespianBridgeEnabled: Boolean = false,
    val mediaTrackingEnabled: Boolean = false,
    val mediaTrackingVerifiedSinceMs: Long = 0L,
    val homeNetworkHash: String? = null,
    val homeNetworkAliases: Set<String> = emptySet(),
    val scrollTrackingEnabled: Boolean = false,
    val scrollWatchlistPackages: Set<String> = emptySet(),
    val scrollLongSessionThresholdMin: Int = DEFAULT_SCROLL_THRESHOLD_MIN,
    val updateMainChannel: Boolean = false,
    val recordingModeEnabled: Boolean = false,
    val notificationCountEnabled: Boolean = false,
    val geoTrackingEnabled: Boolean = false,
    val exportGeoTracksEnabled: Boolean = false,
    val noiseFilterVersion: Int = 0
) {
    val allHomeNetworkHashes: Set<String>
        get() = buildSet {
            homeNetworkHash?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
            homeNetworkAliases.forEach { alias ->
                val clean = alias.trim()
                if (clean.isNotEmpty()) add(clean)
            }
        }
}

const val DEFAULT_PALETTE_ID: String = "lane"
const val DEFAULT_SCROLL_THRESHOLD_MIN: Int = 15

val SUGGESTED_SCROLL_WATCHLIST_PACKAGES: List<String> = listOf(
    "com.avito.android",
    "ru.ozon.app.android",
    "com.google.android.youtube",
    "com.zhiliaoapp.musically",
    "com.instagram.android"
)

class KagamiPrefsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val _settings = MutableStateFlow(load().also {
        HomePresenceAnalyzer.setAdditionalHomeHashes(it.allHomeNetworkHashes)
    })
    val settings: StateFlow<KagamiSettings> = _settings.asStateFlow()

    private fun load(): KagamiSettings = KagamiSettings(
        homeFocus = prefs.getString("home_focus", null) ?: "sleep",
        sleepScene = prefs.getString("sleep_scene", null) ?: "shrine",
        sceneMotion = prefs.getBoolean("scene_motion", true),
        manualSleepStart = prefs.getLong("personal_sleep_start", 0L),
        manualSleepEnd = prefs.getLong("personal_sleep_end", 0L),
        categoryOverrides = prefs.getStringSet(KEY_CATEGORIES, emptySet()).orEmpty().mapNotNull { entry ->
            val category = AppCategory.entries.find { it.id == entry.substringAfter(':') }
            category?.let { entry.substringBefore(':') to it }
        }.toMap(),
        paletteId = prefs.getString(KEY_PALETTE_ID, DEFAULT_PALETTE_ID) ?: DEFAULT_PALETTE_ID,
        useGreyLighting = prefs.getBoolean(KEY_USE_GREY, false),
        roundedCorners = prefs.getBoolean(KEY_ROUNDED, true),
        moodTagsEnabled = prefs.getBoolean(KEY_MOOD_TAGS, false),
        vespianBridgeEnabled = prefs.getBoolean(KEY_VESPIAN_BRIDGE, false),
        mediaTrackingEnabled = prefs.getBoolean(KEY_MEDIA_TRACKING, false),
        mediaTrackingVerifiedSinceMs = prefs.getLong(KEY_MEDIA_VERIFIED_SINCE, 0L),
        homeNetworkHash = prefs.getString(KEY_HOME_NETWORK_HASH, null)?.takeIf { it.isNotBlank() },
        homeNetworkAliases = prefs.getStringSet(KEY_HOME_NETWORK_ALIASES, emptySet())
            .orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet(),
        scrollTrackingEnabled = prefs.getBoolean(KEY_SCROLL_TRACKING, false),
        scrollWatchlistPackages = prefs.getStringSet(KEY_SCROLL_WATCHLIST, emptySet())
            .orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet(),
        scrollLongSessionThresholdMin = prefs.getInt(KEY_SCROLL_THRESHOLD_MIN, DEFAULT_SCROLL_THRESHOLD_MIN)
            .coerceIn(5, 120),
        updateMainChannel = prefs.getBoolean(KEY_UPDATE_MAIN_CHANNEL, false),
        recordingModeEnabled = prefs.getBoolean(KEY_RECORDING_MODE, false),
        notificationCountEnabled = prefs.getBoolean(KEY_NOTIF_COUNT, false),
        geoTrackingEnabled = prefs.getBoolean(KEY_GEO_TRACKING, false),
        exportGeoTracksEnabled = prefs.getBoolean(KEY_EXPORT_GEO_TRACKS, false),
        noiseFilterVersion = prefs.getInt(KEY_NOISE_FILTER_VERSION, 0)
    )

    fun setHomeFocus(focus: String) = update { it.copy(homeFocus = focus) }
    fun setSleepScene(scene: String) = update { it.copy(sleepScene = scene) }
    fun setSceneMotion(enabled: Boolean) = update { it.copy(sceneMotion = enabled) }
    fun setManualSleep(start: Long, end: Long) = update { it.copy(manualSleepStart = start, manualSleepEnd = end) }
    fun setPalette(id: String) = update { it.copy(paletteId = id) }
    fun setUseGreyLighting(grey: Boolean) = update { it.copy(useGreyLighting = grey) }
    fun setRoundedCorners(rounded: Boolean) = update { it.copy(roundedCorners = rounded) }
    fun setMoodTagsEnabled(enabled: Boolean) = update { it.copy(moodTagsEnabled = enabled) }
    fun setVespianBridgeEnabled(enabled: Boolean) = update { it.copy(vespianBridgeEnabled = enabled) }
    fun setMediaTrackingEnabled(enabled: Boolean) = update {
        it.copy(
            mediaTrackingEnabled = enabled,
            mediaTrackingVerifiedSinceMs = if (enabled) it.mediaTrackingVerifiedSinceMs else 0L
        )
    }
    fun markMediaTrackingVerified(tsMs: Long = System.currentTimeMillis()) = update {
        if (!it.mediaTrackingEnabled) return@update it
        val earliest = if (it.mediaTrackingVerifiedSinceMs in 1L..tsMs) {
            it.mediaTrackingVerifiedSinceMs
        } else {
            tsMs
        }
        it.copy(mediaTrackingVerifiedSinceMs = earliest)
    }
    fun setUpdateMainChannel(enabled: Boolean) = update { it.copy(updateMainChannel = enabled) }
    fun setRecordingModeEnabled(enabled: Boolean) = update { it.copy(recordingModeEnabled = enabled) }
    fun setNotificationCountEnabled(enabled: Boolean) = update { it.copy(notificationCountEnabled = enabled) }
    fun setGeoTrackingEnabled(enabled: Boolean) = update { it.copy(geoTrackingEnabled = enabled) }
    fun setExportGeoTracksEnabled(enabled: Boolean) = update { it.copy(exportGeoTracksEnabled = enabled) }
    fun setHomeNetworkHash(hash: String?) = update {
        val clean = hash?.trim()?.takeIf { value -> value.isNotEmpty() }
        it.copy(
            homeNetworkHash = clean,
            homeNetworkAliases = if (clean == null) emptySet() else setOf(clean)
        )
    }

    /**
     * Learns an additional Wi-Fi hash for the same home router (e.g. 2.4 GHz vs 5 GHz BSSID,
     * or transition from link-fingerprint to real BSSID after granting location / bypassing VPN)
     * while preserving earlier hashes from the same day so presence never flips to "away".
     */
    fun addHomeNetworkAlias(hash: String) = update {
        val clean = hash.trim()
        if (clean.isEmpty()) return@update it
        val combined = LinkedHashSet<String>()
        combined += clean
        it.homeNetworkHash?.trim()?.takeIf { s -> s.isNotEmpty() }?.let { combined += it }
        it.homeNetworkAliases.forEach { a -> if (a.isNotBlank()) combined += a.trim() }
        val capped = combined.take(MAX_HOME_NETWORK_ALIASES).toSet()
        it.copy(
            homeNetworkHash = clean,
            homeNetworkAliases = capped
        )
    }

    fun markNoiseFilterVersion(version: Int) = update {
        if (it.noiseFilterVersion >= version) it else it.copy(noiseFilterVersion = version)
    }
    fun setScrollTrackingEnabled(enabled: Boolean, seedPackagesIfEmpty: Set<String> = emptySet()) = update {
        val nextList = if (enabled && it.scrollWatchlistPackages.isEmpty() && seedPackagesIfEmpty.isNotEmpty()) {
            seedPackagesIfEmpty
        } else {
            it.scrollWatchlistPackages
        }
        it.copy(
            scrollTrackingEnabled = enabled,
            scrollWatchlistPackages = nextList
        )
    }
    fun toggleScrollWatchlistPackage(pkgName: String) = update {
        val clean = pkgName.trim()
        if (clean.isEmpty()) return@update it
        val next = if (clean in it.scrollWatchlistPackages) {
            it.scrollWatchlistPackages - clean
        } else {
            it.scrollWatchlistPackages + clean
        }
        it.copy(scrollWatchlistPackages = next)
    }
    fun setScrollLongSessionThresholdMin(minutes: Int) = update {
        it.copy(scrollLongSessionThresholdMin = minutes.coerceIn(5, 120))
    }

    fun setCategory(pkg: String, category: AppCategory?) = update {
        it.copy(categoryOverrides = if (category == null) it.categoryOverrides - pkg
            else it.categoryOverrides + (pkg to category))
    }

    @Synchronized
    private fun update(transform: (KagamiSettings) -> KagamiSettings) {
        val next = transform(_settings.value)
        if (next == _settings.value) return
        prefs.edit()
            .putStringSet(KEY_CATEGORIES, next.categoryOverrides.map { "${it.key}:${it.value.id}" }.toSet())
            .putString("home_focus", next.homeFocus)
            .putString("sleep_scene", next.sleepScene)
            .putBoolean("scene_motion", next.sceneMotion)
            .putLong("personal_sleep_start", next.manualSleepStart)
            .putLong("personal_sleep_end", next.manualSleepEnd)
            .putString(KEY_PALETTE_ID, next.paletteId)
            .putBoolean(KEY_USE_GREY, next.useGreyLighting)
            .putBoolean(KEY_ROUNDED, next.roundedCorners)
            .putBoolean(KEY_MOOD_TAGS, next.moodTagsEnabled)
            .putBoolean(KEY_VESPIAN_BRIDGE, next.vespianBridgeEnabled)
            .putBoolean(KEY_MEDIA_TRACKING, next.mediaTrackingEnabled)
            .putLong(KEY_MEDIA_VERIFIED_SINCE, next.mediaTrackingVerifiedSinceMs)
            .putBoolean(KEY_SCROLL_TRACKING, next.scrollTrackingEnabled)
            .putStringSet(KEY_SCROLL_WATCHLIST, next.scrollWatchlistPackages.toSet())
            .putInt(KEY_SCROLL_THRESHOLD_MIN, next.scrollLongSessionThresholdMin)
            .putBoolean(KEY_UPDATE_MAIN_CHANNEL, next.updateMainChannel)
            .putBoolean(KEY_RECORDING_MODE, next.recordingModeEnabled)
            .putBoolean(KEY_NOTIF_COUNT, next.notificationCountEnabled)
            .putBoolean(KEY_GEO_TRACKING, next.geoTrackingEnabled)
            .putBoolean(KEY_EXPORT_GEO_TRACKS, next.exportGeoTracksEnabled)
            .putStringSet(KEY_HOME_NETWORK_ALIASES, next.homeNetworkAliases.toSet())
            .putInt(KEY_NOISE_FILTER_VERSION, next.noiseFilterVersion)
            .apply {
                if (next.homeNetworkHash == null) {
                    remove(KEY_HOME_NETWORK_HASH)
                } else {
                    putString(KEY_HOME_NETWORK_HASH, next.homeNetworkHash)
                }
            }
            .apply()
        HomePresenceAnalyzer.setAdditionalHomeHashes(next.allHomeNetworkHashes)
        _settings.value = next
    }

    companion object {
        fun resolveMediaTrackingEnabledSinceMs(
            prefsSinceMs: Long,
            earliestMediaEventTsMs: Long?
        ): Long {
            val fromEvent = earliestMediaEventTsMs?.takeIf { it > 0L }
            return when {
                prefsSinceMs > 0L && fromEvent != null -> minOf(prefsSinceMs, fromEvent)
                prefsSinceMs > 0L -> prefsSinceMs
                fromEvent != null -> fromEvent
                else -> 0L
            }
        }

        const val CURRENT_NOISE_FILTER_VERSION = 3
        private const val MAX_HOME_NETWORK_ALIASES = 6
        private const val PREFS_NAME = "kagami_ui_prefs"
        private const val KEY_CATEGORIES = "category_overrides"
        private const val KEY_PALETTE_ID = "palette_id"
        private const val KEY_USE_GREY = "use_grey_lighting"
        private const val KEY_ROUNDED = "rounded_corners"
        private const val KEY_MOOD_TAGS = "mood_tags_enabled"
        private const val KEY_VESPIAN_BRIDGE = "vespian_bridge_enabled"
        private const val KEY_MEDIA_TRACKING = "media_tracking_enabled"
        private const val KEY_MEDIA_VERIFIED_SINCE = "media_tracking_verified_since_ms"
        private const val KEY_HOME_NETWORK_HASH = "home_network_hash"
        private const val KEY_HOME_NETWORK_ALIASES = "home_network_aliases"
        private const val KEY_NOISE_FILTER_VERSION = "noise_filter_version"
        private const val KEY_SCROLL_TRACKING = "scroll_tracking_enabled"
        private const val KEY_SCROLL_WATCHLIST = "scroll_watchlist_packages"
        private const val KEY_SCROLL_THRESHOLD_MIN = "scroll_threshold_min"
        private const val KEY_UPDATE_MAIN_CHANNEL = "update_main_channel"
        private const val KEY_RECORDING_MODE = "recording_mode_enabled"
        private const val KEY_NOTIF_COUNT = "notification_count_enabled"
        private const val KEY_GEO_TRACKING = "geo_tracking_enabled"
        private const val KEY_EXPORT_GEO_TRACKS = "export_geo_tracks_enabled"
    }
}
