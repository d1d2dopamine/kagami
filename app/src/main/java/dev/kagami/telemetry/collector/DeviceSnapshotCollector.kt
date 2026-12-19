package dev.kagami.telemetry.collector

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Resources
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.data.repo.TelemetryRepository
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.roundToInt

@Serializable
data class DeviceSnapshotMeta(
    @SerialName("bat") val batteryPct: Int,
    @SerialName("chg") val chargeState: String,
    @SerialName("tmp") val tempDeciC: Int,
    @SerialName("rng") val ringerMode: String,
    @SerialName("pwr") val powerSave: Boolean,
    @SerialName("brt") val brightness: Int,
    @SerialName("brt_max") val brightnessMax: Int? = null,
    @SerialName("brt_pct") val brightnessPct: Int? = null,
    @SerialName("net") val networkType: String,
    @SerialName("vpn") val vpnActive: Boolean,
    @SerialName("bssid") val bssidHash: String? = null,
    @SerialName("aud") val audioOutput: String
)

data class BrightnessReading(
    val raw: Int,
    val maxScale: Int?,
    val percent: Int?
)

class DeviceSnapshotCollector(
    private val context: Context,
    private val repository: TelemetryRepository,
    private val bssidHasher: BssidHasher = BssidHasher(context)
) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    /**
     * Captures current device state and persists `k=40` only when throttling/change rules pass:
     * - at least [MIN_SNAPSHOT_INTERVAL_MS] (12 min) elapsed since previous snapshot, OR
     * - a meaningful state changed (chargeState, networkType, vpnActive, bssidHash, audioOutput, or battery >= 3%), OR
     * - [force] is true.
     */
    suspend fun collect(
        nowMs: Long = System.currentTimeMillis(),
        force: Boolean = false
    ): DeviceSnapshotMeta {
        val snapshot = captureSnapshot()
        val prevEvent = repository.getLatestEventByKind(EventKind.DEVICE_SNAPSHOT)
        val prevMeta = parseMeta(prevEvent?.metaJson)

        val persisted = shouldPersistSnapshot(
            prevTsMs = prevEvent?.tsMs,
            prevMeta = prevMeta,
            nowMs = nowMs,
            current = snapshot,
            force = force
        )

        if (persisted) {
            val encoded = json.encodeToString(snapshot)
            repository.insertSingleEvent(
                kind = EventKind.DEVICE_SNAPSHOT,
                tsMs = nowMs,
                valInt = snapshot.batteryPct.toLong(),
                metaJson = encoded
            )
        }

        repository.updateSyncState(
            SyncStateEntity(
                source = SyncSource.DEVICE_SNAPSHOT,
                lastTsMs = if (persisted) nowMs else (prevEvent?.tsMs ?: nowMs),
                lastVal = snapshot.batteryPct.toLong(),
                lastRunTsMs = nowMs,
                lastRunStatus = if (persisted) "ok" else "throttled",
                lastError = null
            )
        )
        return snapshot
    }

    fun captureSnapshot(): DeviceSnapshotMeta {
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) ((level * 100) / scale).coerceIn(0, 100) else -1
        val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val chargeState = when {
            plugged and BatteryManager.BATTERY_PLUGGED_AC != 0 -> "ac"
            plugged and BatteryManager.BATTERY_PLUGGED_USB != 0 -> "usb"
            plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS != 0 -> "wireless"
            plugged and BatteryManager.BATTERY_PLUGGED_DOCK != 0 -> "dock"
            else -> "none"
        }
        val tempDeciC = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0

        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val ringerMode = when (audioManager?.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            AudioManager.RINGER_MODE_NORMAL -> "normal"
            else -> "unknown"
        }

        val audioOutput = detectAudioOutput(audioManager)
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val powerSave = powerManager?.isPowerSaveMode == true

        val brt = readBrightness()
        val (networkType, vpnActive, netHash) = readNetworkState()

        return DeviceSnapshotMeta(
            batteryPct = batteryPct,
            chargeState = chargeState,
            tempDeciC = tempDeciC,
            ringerMode = ringerMode,
            powerSave = powerSave,
            brightness = brt.raw,
            brightnessMax = brt.maxScale,
            brightnessPct = brt.percent,
            networkType = networkType,
            vpnActive = vpnActive,
            bssidHash = netHash,
            audioOutput = audioOutput
        )
    }

    /**
     * Reads screen brightness without clamping to 255.
     * ColorOS / realme UI and modern Android devices often use 0..4095 or 0..10000 integer scales
     * and/or expose `screen_brightness_float` in [0.0, 1.0].
     */
    private fun readBrightness(): BrightnessReading {
        val rawInt = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrDefault(-1)

        val floatBrt = runCatching {
            Settings.System.getFloat(context.contentResolver, "screen_brightness_float", -1f)
        }.getOrDefault(-1f)

        val sysMax = readSystemMaxBrightness()
        return normalizeBrightness(rawInt = rawInt, floatBrightness = floatBrt, systemMax = sysMax)
    }

    private fun readSystemMaxBrightness(): Int? {
        return runCatching {
            val res = Resources.getSystem()
            val id = res.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")
            if (id != 0) res.getInteger(id).takeIf { it > 0 } else null
        }.getOrNull()
    }

    private fun readNetworkState(): Triple<String, Boolean, String?> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return Triple("offline", false, null)

        val active = runCatching { cm.activeNetwork }.getOrNull()
            ?: return Triple("offline", false, null)
        val caps = runCatching { cm.getNetworkCapabilities(active) }.getOrNull()
            ?: return Triple("offline", false, null)

        val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        val type = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }

        val netHash = if (type == "wifi") {
            val wifiInfo = caps.transportInfo as? WifiInfo
            val bssidHash = bssidHasher.hashOrNull(wifiInfo?.bssid)
            bssidHash ?: run {
                val linkProps = runCatching { cm.getLinkProperties(active) }.getOrNull()
                bssidHasher.hashNetworkFingerprintOrNull(buildLinkFingerprint(linkProps))
            }
        } else {
            null
        }

        return Triple(type, vpn, netHash)
    }

    /**
     * Builds a location-free Wi-Fi network fingerprint from gateway + DNS routes
     * so home vs away networks can be distinguished on Android 12-16 without GPS permission.
     */
    private fun buildLinkFingerprint(props: LinkProperties?): String? {
        if (props == null) return null
        val gateways = props.routes
            .mapNotNull { it.gateway?.hostAddress }
            .filter { it.isNotBlank() && it != "0.0.0.0" && it != "::" }
            .distinct()
            .sorted()
        val dns = props.dnsServers
            .mapNotNull { it.hostAddress }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
        val domain = props.domains?.trim().orEmpty()
        if (gateways.isEmpty() && dns.isEmpty()) return null
        return "gw=${gateways.joinToString(",")}|dns=${dns.joinToString(",")}|dom=$domain"
    }

    companion object {
        const val MIN_SNAPSHOT_INTERVAL_MS: Long = 12L * 60L * 1000L
        const val BATTERY_CHANGE_THRESHOLD_PCT: Int = 3

        private val decoder = Json { ignoreUnknownKeys = true }

        fun parseMeta(metaJson: String?): DeviceSnapshotMeta? {
            if (metaJson.isNullOrBlank()) return null
            return runCatching { decoder.decodeFromString<DeviceSnapshotMeta>(metaJson) }.getOrNull()
        }

        fun shouldPersistSnapshot(
            prevTsMs: Long?,
            prevMeta: DeviceSnapshotMeta?,
            nowMs: Long,
            current: DeviceSnapshotMeta,
            force: Boolean = false
        ): Boolean {
            if (force || prevTsMs == null || prevMeta == null) return true
            if (nowMs - prevTsMs >= MIN_SNAPSHOT_INTERVAL_MS) return true
            if (current.chargeState != prevMeta.chargeState) return true
            if (current.networkType != prevMeta.networkType) return true
            if (current.vpnActive != prevMeta.vpnActive) return true
            if (current.bssidHash != prevMeta.bssidHash) return true
            if (current.audioOutput != prevMeta.audioOutput) return true
            if (current.batteryPct >= 0 && prevMeta.batteryPct >= 0 &&
                abs(current.batteryPct - prevMeta.batteryPct) >= BATTERY_CHANGE_THRESHOLD_PCT
            ) {
                return true
            }
            return false
        }

        fun normalizeBrightness(
            rawInt: Int,
            floatBrightness: Float,
            systemMax: Int?
        ): BrightnessReading {
            val validFloat = floatBrightness in 0f..1f
            val inferredMax = when {
                systemMax != null && systemMax > 0 -> maxOf(systemMax, rawInt.coerceAtLeast(0))
                rawInt > 4095 -> 10_000
                rawInt > 255 -> 4095
                rawInt >= 0 -> 255
                else -> null
            }
            val effectiveRaw = when {
                rawInt >= 0 && (!validFloat || rawInt != 255 || (inferredMax ?: 255) <= 255) -> rawInt
                validFloat && inferredMax != null -> (floatBrightness * inferredMax).roundToInt()
                else -> rawInt
            }
            val pct = when {
                validFloat -> (floatBrightness * 100f).roundToInt().coerceIn(0, 100)
                effectiveRaw >= 0 && inferredMax != null && inferredMax > 0 ->
                    ((effectiveRaw.toFloat() / inferredMax.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
                else -> null
            }
            return BrightnessReading(
                raw = effectiveRaw,
                maxScale = inferredMax,
                percent = pct
            )
        }

        fun detectAudioOutput(audioManager: AudioManager?): String {
            val outputs = runCatching {
                audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
            }.getOrDefault(emptyArray())

            for (device in outputs) {
                when (device.type) {
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                    AudioDeviceInfo.TYPE_BLE_HEADSET,
                    AudioDeviceInfo.TYPE_BLE_SPEAKER -> return "bluetooth"
                }
            }
            for (device in outputs) {
                when (device.type) {
                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> return "wired"
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_USB_DEVICE -> return "usb"
                }
            }
            return "speaker"
        }
    }
}
