package dev.kagami.telemetry.sync

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class LanSyncConfig(
    val host: String? = null,
    val port: Int = 18443,
    val fallbackHost: String? = null,
    val fallbackPort: Int = 18443,
    val syncOutsideHomeWifi: Boolean = false,
    val pinSha256: String? = null,
    val serverId: String? = null,
    val deviceId: String = "",
    val deviceSecret: String? = null,
    val lastSyncedEventId: Long = 0L,
    val lastSyncedTsMs: Long = 0L,
    val lastSyncAtMs: Long = 0L,
    val lastSyncStatus: String = "not_paired",
    val lastSyncError: String? = null,
    val lastGeoZonesSha256: String? = null
) {
    val isPaired: Boolean
        get() = !host.isNullOrBlank() &&
            !pinSha256.isNullOrBlank() &&
            !deviceSecret.isNullOrBlank() &&
            deviceId.isNotBlank()

    val hasFallbackEndpoint: Boolean
        get() = !fallbackHost.isNullOrBlank()
}

/**
 * Local-only store for LAN pairing credentials, optional mesh-VPN fallback endpoint,
 * and contiguous checkpoint state. Never included in BackupTransferManager ZIP exports.
 */
class LanSyncStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val _config = MutableStateFlow(load())
    val config: StateFlow<LanSyncConfig> = _config.asStateFlow()

    private fun load(): LanSyncConfig {
        val existingId = prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }
        val devId = existingId ?: UUID.randomUUID().toString().replace("-", "").take(16).also {
            prefs.edit().putString(KEY_DEVICE_ID, it).apply()
        }
        return LanSyncConfig(
            host = prefs.getString(KEY_HOST, null)?.takeIf { it.isNotBlank() },
            port = prefs.getInt(KEY_PORT, 18443),
            fallbackHost = prefs.getString(KEY_FALLBACK_HOST, null)?.takeIf { it.isNotBlank() },
            fallbackPort = prefs.getInt(KEY_FALLBACK_PORT, 18443),
            syncOutsideHomeWifi = prefs.getBoolean(KEY_SYNC_OUTSIDE_HOME_WIFI, false),
            pinSha256 = prefs.getString(KEY_PIN, null)?.takeIf { it.isNotBlank() },
            serverId = prefs.getString(KEY_SERVER_ID, null)?.takeIf { it.isNotBlank() },
            deviceId = devId,
            deviceSecret = prefs.getString(KEY_DEVICE_SECRET, null)?.takeIf { it.isNotBlank() },
            lastSyncedEventId = prefs.getLong(KEY_LAST_EVENT_ID, 0L),
            lastSyncedTsMs = prefs.getLong(KEY_LAST_TS_MS, 0L),
            lastSyncAtMs = prefs.getLong(KEY_LAST_SYNC_AT, 0L),
            lastSyncStatus = prefs.getString(KEY_LAST_STATUS, "not_paired") ?: "not_paired",
            lastSyncError = prefs.getString(KEY_LAST_ERROR, null)?.takeIf { it.isNotBlank() },
            lastGeoZonesSha256 = prefs.getString(KEY_LAST_GEO_ZONES_SHA256, null)?.takeIf { it.isNotBlank() }
        )
    }

    fun savePairing(
        host: String,
        port: Int,
        pinSha256: String,
        serverId: String,
        deviceId: String,
        deviceSecret: String
    ) = update {
        val autoOutside = it.syncOutsideHomeWifi || LanAddressGuard.isCgnatMeshIpv4(host)
        it.copy(
            host = host,
            port = port,
            syncOutsideHomeWifi = autoOutside,
            pinSha256 = pinSha256,
            serverId = serverId,
            deviceId = deviceId,
            deviceSecret = deviceSecret,
            lastSyncedEventId = 0L,
            lastSyncedTsMs = 0L,
            lastSyncAtMs = System.currentTimeMillis(),
            lastSyncStatus = "paired",
            lastSyncError = null
        )
    }

    fun updateDiscoveredEndpoint(host: String, port: Int) = update {
        it.copy(host = host, port = port)
    }

    fun updateManualEndpoint(host: String, port: Int) = update {
        it.copy(
            host = host,
            port = port,
            syncOutsideHomeWifi = it.syncOutsideHomeWifi || LanAddressGuard.isCgnatMeshIpv4(host)
        )
    }

    fun updateFallbackEndpoint(host: String?, port: Int = 18443) = update {
        val clean = host?.trim()?.takeIf { h -> h.isNotEmpty() }
        it.copy(
            fallbackHost = clean,
            fallbackPort = port,
            syncOutsideHomeWifi = if (clean != null) true else it.syncOutsideHomeWifi && LanAddressGuard.isCgnatMeshIpv4(it.host)
        )
    }

    fun setSyncOutsideHomeWifi(enabled: Boolean) = update {
        it.copy(syncOutsideHomeWifi = enabled)
    }

    fun recordSyncSuccess(ackedEventId: Long, lastTsMs: Long, nowMs: Long = System.currentTimeMillis()) = update {
        it.copy(
            lastSyncedEventId = maxOf(it.lastSyncedEventId, ackedEventId),
            lastSyncedTsMs = maxOf(it.lastSyncedTsMs, lastTsMs),
            lastSyncAtMs = nowMs,
            lastSyncStatus = "ok",
            lastSyncError = null
        )
    }

    /**
     * Re-aligns local cursor with server-reported checkpoint (e.g. after HTTP 409 recovery)
     * so any unsent events after the server checkpoint are re-transmitted without loss.
     */
    fun alignCursorToServer(serverCheckpointEventId: Long) = update {
        it.copy(
            lastSyncedEventId = serverCheckpointEventId.coerceAtLeast(0L)
        )
    }

    fun updateGeoZonesSha256(sha256: String?) = update {
        it.copy(lastGeoZonesSha256 = sha256?.trim()?.lowercase()?.takeIf { s -> s.isNotEmpty() })
    }

    fun recordSyncStatus(status: String, error: String? = null, nowMs: Long = System.currentTimeMillis()) = update {
        it.copy(
            lastSyncAtMs = nowMs,
            lastSyncStatus = status,
            lastSyncError = error
        )
    }

    fun clearPairing() = update {
        LanSyncConfig(
            deviceId = it.deviceId,
            lastSyncStatus = "not_paired"
        )
    }

    fun getGithubUpdateToken(): String? =
        prefs.getString(KEY_GITHUB_UPDATE_TOKEN, null)?.trim()?.takeIf { it.isNotEmpty() }

    fun setGithubUpdateToken(token: String?) {
        val clean = token?.trim()?.takeIf { it.isNotEmpty() }
        prefs.edit().apply {
            if (clean == null) remove(KEY_GITHUB_UPDATE_TOKEN) else putString(KEY_GITHUB_UPDATE_TOKEN, clean)
        }.apply()
    }

    private fun update(transform: (LanSyncConfig) -> LanSyncConfig) {
        val next = transform(_config.value)
        _config.value = next
        prefs.edit()
            .putString(KEY_HOST, next.host)
            .putInt(KEY_PORT, next.port)
            .putString(KEY_FALLBACK_HOST, next.fallbackHost)
            .putInt(KEY_FALLBACK_PORT, next.fallbackPort)
            .putBoolean(KEY_SYNC_OUTSIDE_HOME_WIFI, next.syncOutsideHomeWifi)
            .putString(KEY_PIN, next.pinSha256)
            .putString(KEY_SERVER_ID, next.serverId)
            .putString(KEY_DEVICE_ID, next.deviceId)
            .putString(KEY_DEVICE_SECRET, next.deviceSecret)
            .putLong(KEY_LAST_EVENT_ID, next.lastSyncedEventId)
            .putLong(KEY_LAST_TS_MS, next.lastSyncedTsMs)
            .putLong(KEY_LAST_SYNC_AT, next.lastSyncAtMs)
            .putString(KEY_LAST_STATUS, next.lastSyncStatus)
            .putString(KEY_LAST_ERROR, next.lastSyncError)
            .putString(KEY_LAST_GEO_ZONES_SHA256, next.lastGeoZonesSha256)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "kagami_lan_sync_secrets"
        private const val KEY_HOST = "host"
        private const val KEY_PORT = "port"
        private const val KEY_FALLBACK_HOST = "fallback_host"
        private const val KEY_FALLBACK_PORT = "fallback_port"
        private const val KEY_SYNC_OUTSIDE_HOME_WIFI = "sync_outside_home_wifi"
        private const val KEY_PIN = "pin_sha256"
        private const val KEY_SERVER_ID = "server_id"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DEVICE_SECRET = "device_secret"
        private const val KEY_LAST_EVENT_ID = "last_synced_event_id"
        private const val KEY_LAST_TS_MS = "last_synced_ts_ms"
        private const val KEY_LAST_SYNC_AT = "last_sync_at_ms"
        private const val KEY_LAST_STATUS = "last_sync_status"
        private const val KEY_LAST_ERROR = "last_sync_error"
        private const val KEY_LAST_GEO_ZONES_SHA256 = "last_geo_zones_sha256"
        private const val KEY_GITHUB_UPDATE_TOKEN = "github_update_token"
    }
}
