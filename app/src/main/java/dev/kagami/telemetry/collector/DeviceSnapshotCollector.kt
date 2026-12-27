package dev.kagami.telemetry.collector

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.NotificationManager
import android.app.usage.NetworkStatsManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.content.res.Resources
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.Display
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.data.repo.TelemetryRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.resume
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
    @SerialName("brt_mode") val brightnessMode: String? = null,
    @SerialName("net") val networkType: String,
    @SerialName("vpn") val vpnActive: Boolean,
    @SerialName("bssid") val bssidHash: String? = null,
    @SerialName("aud") val audioOutput: String,
    @SerialName("aud_detail") val audioDetail: String? = null,
    @SerialName("vol_pct") val mediaVolumePct: Int? = null,
    @SerialName("vol_ring_pct") val ringVolumePct: Int? = null,
    @SerialName("dnd") val dndActive: Boolean? = null,
    @SerialName("lux") val ambientLux: Int? = null,
    @SerialName("watts") val batteryWattsDeci: Int? = null,
    @SerialName("cur_ua") val batteryCurrentRaw: Int? = null,
    @SerialName("volt_mv") val batteryVoltageMv: Int? = null,
    @SerialName("cyc") val batteryCycleCount: Int? = null,
    @SerialName("hz") val displayRefreshHz: Int? = null,
    @SerialName("wifi_mb") val dayWifiMb: Int? = null,
    @SerialName("cell_mb") val dayCellMb: Int? = null,
    @SerialName("chg_uah") val chargeCounterUah: Long? = null,
    @SerialName("bat_health") val batteryHealth: Int? = null,
    @SerialName("aud_act") val audioActive: Boolean? = null,
    @SerialName("aud_use") val audioUsage: String? = null,
    @SerialName("aud_call") val audioInCall: Boolean? = null,
    @SerialName("vol_db") val mediaVolumeDb: Double? = null,
    @SerialName("aud_dev") val audioDeviceName: String? = null,
    @SerialName("bt_bat") val btBatteryPct: Int? = null,
    @SerialName("therm") val thermalStatus: Int? = null,
    @SerialName("ram_avail_mb") val ramAvailMb: Int? = null,
    @SerialName("deep_sleep_pct") val deepSleepPct: Int? = null,
    @SerialName("wifi_rssi") val wifiRssiDbm: Int? = null,
    @SerialName("wifi_mhz") val wifiFreqMhz: Int? = null,
    @SerialName("wifi_mbps") val wifiLinkMbps: Int? = null,
    @SerialName("cell_gen") val cellGen: String? = null,
    @SerialName("hpa") val pressureHpa: Double? = null,
    @SerialName("night_ui") val nightUiActive: Boolean? = null
)

data class BrightnessReading(
    val raw: Int,
    val maxScale: Int?,
    val percent: Int?,
    val mode: String? = null
)

data class SnapshotCollectionResult(
    val snapshot: DeviceSnapshotMeta,
    val persisted: Boolean
)

class DeviceSnapshotCollector(
    private val context: Context,
    private val repository: TelemetryRepository,
    private val bssidHasher: BssidHasher = BssidHasher(context)
) {
    /**
     * Captures current device state and persists `k=40` only when throttling/change rules pass
     * against the latest `k=40` stored in Room (serialized across concurrent callers):
     * - at least [MIN_SNAPSHOT_INTERVAL_MS] (12 min) elapsed since previous snapshot, OR
     * - a meaningful state changed (chargeState, networkType, vpnActive, bssidHash, audioOutput,
     *   audioActive, audioInCall, elevated thermalStatus, or battery >= 3%), OR
     * - [force] is true AND at least [MIN_FORCE_DEBOUNCE_MS] (60s) elapsed since previous snapshot.
     *
     * Battery temperature drift (`tmp`), brightness, and ringer changes never bypass the throttle.
     */
    suspend fun collect(
        nowMs: Long = System.currentTimeMillis(),
        force: Boolean = false
    ): DeviceSnapshotMeta = collectWithStatus(nowMs = nowMs, force = force).snapshot

    suspend fun collectWithStatus(
        nowMs: Long = System.currentTimeMillis(),
        force: Boolean = false
    ): SnapshotCollectionResult = collectMutex.withLock {
        val baseSnapshot = captureSnapshot()
        val (lux, pressureHpa) = coroutineScope {
            val luxDef = async { readAmbientLuxOnce() }
            val pressureDef = async { readPressureHpaOnce() }
            luxDef.await() to pressureDef.await()
        }
        val snapshot = baseSnapshot.copy(
            ambientLux = lux ?: baseSnapshot.ambientLux,
            pressureHpa = pressureHpa ?: baseSnapshot.pressureHpa
        )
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
            val encoded = encodeMeta(snapshot)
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
        SnapshotCollectionResult(snapshot = snapshot, persisted = persisted)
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
        val audio = readAudioState(audioManager)
        val dndActive = runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val filter = nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
            filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        }.getOrNull()

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val powerSave = powerManager?.isPowerSaveMode == true
        val thermalStatus = runCatching {
            powerManager?.currentThermalStatus?.takeIf { it in 0..6 }
        }.getOrNull()

        val ramAvailMb = readAvailableRamMb()
        val deepSleepPct = runCatching {
            computeDeepSleepPct(
                elapsedRealtimeMs = SystemClock.elapsedRealtime(),
                uptimeMs = SystemClock.uptimeMillis()
            )
        }.getOrNull()
        val nightUiActive = runCatching {
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        }.getOrNull()

        val powerReading = readBatteryPower(batteryIntent)
        val wattsDeci = powerReading.wattsDeci
        val chargeCounterUah = runCatching {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            bm?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                ?.takeIf { it > 0L && it != Long.MIN_VALUE }
        }.getOrNull()
        val batteryHealth = batteryIntent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)?.takeIf { it > 0 }
        val cycleCount = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            batteryIntent?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1)?.takeIf { it >= 0 }
        } else null
        val refreshHz = runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            dm?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate?.roundToInt()?.takeIf { it in 30..240 }
        }.getOrNull()

        val brt = readBrightness(powerManager)
        val net = readNetworkState()
        val (wifiMb, cellMb) = readTodayTrafficMb()

        return DeviceSnapshotMeta(
            batteryPct = batteryPct,
            chargeState = chargeState,
            tempDeciC = tempDeciC,
            ringerMode = audio.ringerMode,
            powerSave = powerSave,
            brightness = brt.raw,
            brightnessMax = brt.maxScale,
            brightnessPct = brt.percent,
            brightnessMode = brt.mode,
            networkType = net.networkType,
            vpnActive = net.vpnActive,
            bssidHash = net.bssidHash,
            audioOutput = audio.audioOutput,
            audioDetail = audio.audioDetail,
            mediaVolumePct = audio.mediaVolumePct,
            ringVolumePct = audio.ringVolumePct,
            dndActive = dndActive,
            batteryWattsDeci = wattsDeci,
            batteryCurrentRaw = powerReading.currentRaw,
            batteryVoltageMv = powerReading.voltageMv,
            batteryCycleCount = cycleCount,
            displayRefreshHz = refreshHz,
            dayWifiMb = wifiMb,
            dayCellMb = cellMb,
            chargeCounterUah = chargeCounterUah,
            batteryHealth = batteryHealth,
            audioActive = audio.audioActive,
            audioUsage = audio.audioUsage,
            audioInCall = audio.audioInCall,
            mediaVolumeDb = audio.mediaVolumeDb,
            audioDeviceName = audio.audioDeviceName,
            btBatteryPct = audio.btBatteryPct,
            thermalStatus = thermalStatus,
            ramAvailMb = ramAvailMb,
            deepSleepPct = deepSleepPct,
            wifiRssiDbm = net.wifiRssiDbm,
            wifiFreqMhz = net.wifiFreqMhz,
            wifiLinkMbps = net.wifiLinkMbps,
            cellGen = net.cellGen,
            nightUiActive = nightUiActive
        )
    }

    private data class AudioStateReading(
        val ringerMode: String,
        val audioOutput: String,
        val audioDetail: String,
        val mediaVolumePct: Int?,
        val ringVolumePct: Int?,
        val audioActive: Boolean?,
        val audioUsage: String?,
        val audioInCall: Boolean?,
        val mediaVolumeDb: Double?,
        val audioDeviceName: String?,
        val btBatteryPct: Int?
    )

    private fun readAudioState(audioManager: AudioManager?): AudioStateReading {
        val ringerMode = when (audioManager?.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            AudioManager.RINGER_MODE_NORMAL -> "normal"
            else -> "unknown"
        }
        val audioOutput = detectAudioOutput(audioManager)
        val audioDetail = detectAudioDetail(audioManager)
        val mediaVolPct = readStreamVolumePct(audioManager, AudioManager.STREAM_MUSIC)
        val ringVolPct = readStreamVolumePct(audioManager, AudioManager.STREAM_RING)

        if (audioManager == null) {
            return AudioStateReading(
                ringerMode = ringerMode,
                audioOutput = audioOutput,
                audioDetail = audioDetail,
                mediaVolumePct = mediaVolPct,
                ringVolumePct = ringVolPct,
                audioActive = null,
                audioUsage = null,
                audioInCall = null,
                mediaVolumeDb = null,
                audioDeviceName = null,
                btBatteryPct = null
            )
        }

        val inCall = runCatching {
            val mode = audioManager.mode
            mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
        }.getOrNull()

        val playbackUsages = runCatching {
            audioManager.activePlaybackConfigurations.map { it.audioAttributes.usage }
        }.getOrDefault(emptyList())

        val isMusicActive = runCatching { audioManager.isMusicActive }.getOrDefault(false)
        val audioActive = isMusicActive || playbackUsages.isNotEmpty()
        val audioUsage = resolveAudioUsage(
            audioInCall = inCall == true,
            playbackUsages = playbackUsages,
            isMusicActive = isMusicActive
        )

        val activeDevice = resolveActiveMediaOutputDevice(audioManager)
        val outputDeviceType = activeDevice?.type ?: AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        val mediaVolDb = runCatching {
            val idx = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val db = audioManager.getStreamVolumeDb(AudioManager.STREAM_MUSIC, idx, outputDeviceType)
            roundDbOrNull(db)
        }.getOrNull()

        val audioDeviceName = activeDevice
            ?.takeIf { isExternalAudioDeviceType(it.type) }
            ?.let { sanitizeAudioDeviceName(it.productName) }

        val btBatteryPct = if (audioOutput == "bluetooth") readBluetoothBatteryPct() else null

        return AudioStateReading(
            ringerMode = ringerMode,
            audioOutput = audioOutput,
            audioDetail = audioDetail,
            mediaVolumePct = mediaVolPct,
            ringVolumePct = ringVolPct,
            audioActive = audioActive,
            audioUsage = audioUsage,
            audioInCall = inCall,
            mediaVolumeDb = mediaVolDb,
            audioDeviceName = audioDeviceName,
            btBatteryPct = btBatteryPct
        )
    }

    private fun resolveActiveMediaOutputDevice(audioManager: AudioManager): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val routed: List<AudioDeviceInfo> = runCatching {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
                audioManager.getAudioDevicesForAttributes(attrs)
            }.getOrDefault(emptyList())
            if (routed.isNotEmpty()) {
                return routed.firstOrNull { isExternalAudioDeviceType(it.type) } ?: routed.first()
            }
        }
        val outputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
        }.getOrDefault(emptyArray())
        return outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
        } ?: outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        } ?: outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        } ?: outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
        } ?: outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        }
    }

    /**
     * Best-effort connected Bluetooth audio battery level (0..100) without requesting
     * `BLUETOOTH_CONNECT` or any new runtime permission. Swallows `SecurityException` cleanly.
     */
    @SuppressLint("MissingPermission")
    private fun readBluetoothBatteryPct(): Int? {
        val stickyPct = runCatching {
            val intent = context.registerReceiver(
                null,
                IntentFilter("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED")
            )
            intent?.getIntExtra("android.bluetooth.device.extra.BATTERY_LEVEL", -1)
                ?.takeIf { it in 0..100 }
        }.getOrNull()
        if (stickyPct != null) return stickyPct

        return runCatching {
            val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val bonded = bm?.adapter?.bondedDevices.orEmpty()
            for (device in bonded) {
                val isConnected = runCatching {
                    val m = device.javaClass.getMethod("isConnected")
                    (m.invoke(device) as? Boolean) == true
                }.getOrDefault(false)
                if (!isConnected) continue
                val level = runCatching {
                    val m = device.javaClass.getMethod("getBatteryLevel")
                    (m.invoke(device) as? Int) ?: -1
                }.getOrDefault(-1)
                if (level in 0..100) return@runCatching level
            }
            null
        }.getOrNull()
    }

    private fun readAvailableRamMb(): Int? = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        (info.availMem / (1024L * 1024L)).toInt().takeIf { it >= 0 }
    }.getOrNull()

    private fun readStreamVolumePct(audioManager: AudioManager?, stream: Int): Int? {
        if (audioManager == null) return null
        return runCatching {
            val cur = audioManager.getStreamVolume(stream)
            val max = audioManager.getStreamMaxVolume(stream)
            if (max > 0) ((cur * 100f) / max.toFloat()).roundToInt().coerceIn(0, 100) else null
        }.getOrNull()
    }

    private data class BatteryPowerReading(
        val wattsDeci: Int?,
        val currentRaw: Int?,
        val voltageMv: Int?
    )

    private fun readBatteryPower(batteryIntent: Intent?): BatteryPowerReading {
        return runCatching {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                ?: return BatteryPowerReading(null, null, null)
            val rawNow = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            val currentRaw = if (rawNow != Int.MIN_VALUE && rawNow != 0) {
                rawNow
            } else {
                bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
            }
            val voltageMv = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
            val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
                ?: BatteryManager.BATTERY_STATUS_UNKNOWN
            val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
            val isChargingStatus = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                (plugged != 0 && status != BatteryManager.BATTERY_STATUS_DISCHARGING)
            val validCurrent = currentRaw.takeIf { it != Int.MIN_VALUE && it != 0 }
            val validVolt = voltageMv.takeIf { it in 2_000..15_000 }
            val wattsDeci = if (validCurrent != null && validVolt != null) {
                computeBatteryPowerDeciWatts(
                    rawCurrent = validCurrent,
                    voltageMv = validVolt,
                    isChargingStatus = isChargingStatus
                )
            } else null
            BatteryPowerReading(wattsDeci, validCurrent, validVolt)
        }.getOrElse { BatteryPowerReading(null, null, null) }
    }

    private fun readTodayTrafficMb(): Pair<Int?, Int?> {
        return runCatching {
            val nsm = context.getSystemService(Context.NETWORK_STATS_SERVICE) as? NetworkStatsManager
                ?: return null to null
            val zone = ZoneId.systemDefault()
            val startMs = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
            val nowMs = System.currentTimeMillis()
            if (nowMs <= startMs) return null to null

            @Suppress("DEPRECATION")
            val wifiBytes = runCatching {
                val b = nsm.querySummaryForDevice(ConnectivityManager.TYPE_WIFI, "", startMs, nowMs)
                (b.rxBytes + b.txBytes).coerceAtLeast(0L)
            }.getOrNull()

            @Suppress("DEPRECATION")
            val cellBytes = runCatching {
                val b = nsm.querySummaryForDevice(ConnectivityManager.TYPE_MOBILE, null, startMs, nowMs)
                (b.rxBytes + b.txBytes).coerceAtLeast(0L)
            }.getOrNull()

            val wifiMb = wifiBytes?.let { (it / (1024L * 1024L)).toInt() }
            val cellMb = cellBytes?.let { (it / (1024L * 1024L)).toInt() }
            wifiMb to cellMb
        }.getOrElse { null to null }
    }

    /**
     * One-shot ambient light reading (zero polling):
     * Uses `SENSOR_DELAY_FASTEST` with `maxReportLatencyUs = 0` and a 1200ms budget so slower
     * OEM light HALs (e.g. ColorOS / realme UI) reliably deliver their first reading instead of
     * timing out at 350ms. Falls back to the first available light sensor if `getDefaultSensor` is null,
     * and unregisters immediately after reading.
     */
    private suspend fun readAmbientLuxOnce(): Int? {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return null
        val sensor = sm.getDefaultSensor(Sensor.TYPE_LIGHT)
            ?: sm.getSensorList(Sensor.TYPE_LIGHT).firstOrNull()
            ?: return null
        return withTimeoutOrNull(700L) {
            suspendCancellableCoroutine { cont ->
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent?) {
                        val value = event?.values?.firstOrNull()
                        runCatching { sm.unregisterListener(this) }
                        if (cont.isActive) {
                            cont.resume(value?.takeIf { it.isFinite() && it >= 0f }?.roundToInt())
                        }
                    }

                    override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
                }
                val ok = runCatching {
                    sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_FASTEST, 0)
                }.getOrDefault(false)
                if (!ok && cont.isActive) {
                    cont.resume(null)
                }
                cont.invokeOnCancellation { runCatching { sm.unregisterListener(listener) } }
            }
        }
    }

    /**
     * One-shot barometric pressure reading (zero polling, <= 1200ms budget):
     * Returns pressure in hPa rounded to 1 decimal, or `null` if barometer sensor is absent.
     */
    private suspend fun readPressureHpaOnce(): Double? {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return null
        val sensor = sm.getDefaultSensor(Sensor.TYPE_PRESSURE)
            ?: sm.getSensorList(Sensor.TYPE_PRESSURE).firstOrNull()
            ?: return null
        return withTimeoutOrNull(700L) {
            suspendCancellableCoroutine { cont ->
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent?) {
                        val value = event?.values?.firstOrNull()
                        runCatching { sm.unregisterListener(this) }
                        if (cont.isActive) {
                            val hpa = value
                                ?.takeIf { it.isFinite() && it in 300f..1200f }
                                ?.let { (it.toDouble() * 10.0).roundToInt() / 10.0 }
                            cont.resume(hpa)
                        }
                    }

                    override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
                }
                val ok = runCatching {
                    sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_FASTEST, 0)
                }.getOrDefault(false)
                if (!ok && cont.isActive) {
                    cont.resume(null)
                }
                cont.invokeOnCancellation { runCatching { sm.unregisterListener(listener) } }
            }
        }
    }

    /**
     * Reads screen brightness without clamping to 255.
     * ColorOS / realme UI / OxygenOS and modern Android devices often use 0..4095, 0..8191,
     * or 0..10000 hardware scales and/or expose `screen_brightness_float` in [0.0, 1.0].
     */
    private fun readBrightness(powerManager: PowerManager?): BrightnessReading {
        val rawInt = runCatching {
            val rawStr = Settings.System.getString(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)?.trim()
            rawStr?.toIntOrNull()
                ?: rawStr?.toFloatOrNull()?.roundToInt()
                ?: Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrDefault(-1)

        val settingsFloatBrt = runCatching {
            val rawFloatStr = Settings.System.getString(context.contentResolver, "screen_brightness_float")?.trim()
            rawFloatStr?.toFloatOrNull()
                ?: Settings.System.getFloat(context.contentResolver, "screen_brightness_float", -1f)
        }.getOrDefault(-1f)

        val displayFloatBrt = if (settingsFloatBrt in 0f..1f) {
            settingsFloatBrt
        } else {
            runCatching {
                val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                val method = dm?.javaClass?.getMethod("getBrightness", Int::class.javaPrimitiveType)
                (method?.invoke(dm, Display.DEFAULT_DISPLAY) as? Number)?.toFloat() ?: -1f
            }.getOrDefault(-1f)
        }
        val floatBrt = if (settingsFloatBrt in 0f..1f) settingsFloatBrt else displayFloatBrt

        val mode = runCatching {
            when (Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, -1)) {
                Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC -> "auto"
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL -> "manual"
                else -> null
            }
        }.getOrNull()

        val sysMax = readSystemMaxBrightness(powerManager)
        return normalizeBrightness(
            rawInt = rawInt,
            floatBrightness = floatBrt,
            systemMax = sysMax,
            mode = mode
        )
    }

    private fun readSystemMaxBrightness(powerManager: PowerManager?): Int? {
        val candidates = ArrayList<Int>(4)

        // 1. Framework integer resources
        runCatching {
            val res = Resources.getSystem()
            for (name in listOf("config_screenBrightnessSettingMaximum", "config_screenBrightnessSettingMaximumInt")) {
                val id = res.getIdentifier(name, "integer", "android")
                if (id != 0) {
                    res.getInteger(id).takeIf { it in 255..100_000 }?.let { candidates += it }
                }
            }
        }

        // 2. PowerManager hidden max getter (returns 4095/8191 on many ColorOS/MIUI/Samsung builds)
        if (powerManager != null) {
            runCatching {
                val method = powerManager.javaClass.getMethod("getMaxScreenBrightnessSetting")
                val value = (method.invoke(powerManager) as? Number)?.toInt()
                if (value != null && value in 255..100_000) {
                    candidates += value
                }
            }
        }

        // 3. Read-only OEM display max brightness properties (Oplus / ColorOS / realme UI / OxygenOS)
        runCatching {
            val spClass = Class.forName("android.os.SystemProperties")
            val getMethod = spClass.getMethod("get", String::class.java, String::class.java)
            for (prop in OEM_MAX_BRIGHTNESS_PROPS) {
                val rawVal = (getMethod.invoke(null, prop, "") as? String)?.trim().orEmpty()
                val parsed = rawVal.toIntOrNull()
                if (parsed != null && parsed in 255..100_000) {
                    candidates += parsed
                }
            }
        }

        return candidates.maxOrNull()
    }

    private data class NetworkStateReading(
        val networkType: String,
        val vpnActive: Boolean,
        val bssidHash: String?,
        val wifiRssiDbm: Int? = null,
        val wifiFreqMhz: Int? = null,
        val wifiLinkMbps: Int? = null,
        val cellGen: String? = null
    )

    private fun readNetworkState(): NetworkStateReading {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return NetworkStateReading("offline", false, null)

        val active = runCatching { cm.activeNetwork }.getOrNull()
            ?: return NetworkStateReading("offline", false, null)
        val caps = runCatching { cm.getNetworkCapabilities(active) }.getOrNull()
            ?: return NetworkStateReading("offline", false, null)

        val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        val physicalWifi = findPhysicalWifiNetwork(cm)
        val effectiveNetwork: Network
        val effectiveCaps: NetworkCapabilities
        val type: String
        if (physicalWifi != null) {
            effectiveNetwork = physicalWifi
            effectiveCaps = runCatching { cm.getNetworkCapabilities(physicalWifi) }.getOrNull() ?: caps
            type = "wifi"
        } else {
            effectiveNetwork = active
            effectiveCaps = caps
            type = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                else -> "other"
            }
        }

        if (type == "wifi") {
            val wifiInfo = effectiveCaps.transportInfo as? WifiInfo
            val bssidHash = bssidHasher.hashOrNull(wifiInfo?.bssid)
            val netHash = bssidHash ?: run {
                val linkProps = runCatching { cm.getLinkProperties(effectiveNetwork) }.getOrNull()
                bssidHasher.hashNetworkFingerprintOrNull(buildLinkFingerprint(linkProps))
            }
            val rssi = wifiInfo?.rssi?.takeIf { it in -126..-1 }
                ?: runCatching { effectiveCaps.signalStrength.takeIf { it in -126..-1 } }.getOrNull()
            val freqMhz = wifiInfo?.frequency?.takeIf { it in 2_000..7_500 }
            val linkMbps = wifiInfo?.linkSpeed?.takeIf { it in 1..20_000 }
            return NetworkStateReading(
                networkType = type,
                vpnActive = vpn,
                bssidHash = netHash,
                wifiRssiDbm = rssi,
                wifiFreqMhz = freqMhz,
                wifiLinkMbps = linkMbps
            )
        }

        val cellGen = if (type == "cellular") readCellularGeneration() else null
        return NetworkStateReading(
            networkType = type,
            vpnActive = vpn,
            bssidHash = null,
            cellGen = cellGen
        )
    }

    @SuppressLint("MissingPermission")
    private fun readCellularGeneration(): String? = runCatching {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return null
        mapCellGeneration(tm.dataNetworkType)
    }.getOrNull()

    /**
     * Reads current Wi-Fi network hash (physical Wi-Fi network even when VPN is active)
     * without touching battery/display/traffic APIs — fast O(1) check for background LAN sync.
     */
    fun readCurrentWifiState(): Pair<Boolean, String?> {
        val net = readNetworkState()
        return (net.networkType == "wifi") to net.bssidHash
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
        const val MIN_FORCE_DEBOUNCE_MS: Long = 60L * 1000L
        const val BATTERY_CHANGE_THRESHOLD_PCT: Int = 3
        const val THERMAL_MEANINGFUL_THRESHOLD: Int = PowerManager.THERMAL_STATUS_MODERATE
        const val MAX_AUDIO_DEVICE_NAME_LEN: Int = 40

        private val collectMutex = Mutex()
        @OptIn(ExperimentalSerializationApi::class)
        private val wireJson = Json {
            encodeDefaults = true
            explicitNulls = false
            ignoreUnknownKeys = true
        }
        private val decoder = Json { ignoreUnknownKeys = true }

        fun encodeMeta(meta: DeviceSnapshotMeta): String = wireJson.encodeToString(meta)

        /**
         * Finds an active physical Wi-Fi [Network] (excluding VPN tunnels such as KeqDroid/Happ),
         * so both Wi-Fi fingerprinting and local RFC1918 LAN sync stay reliable while VPN is ON.
         */
        @Suppress("DEPRECATION")
        fun findPhysicalWifiNetwork(cm: ConnectivityManager): Network? {
            val active = runCatching { cm.activeNetwork }.getOrNull()
            if (active != null) {
                val activeCaps = runCatching { cm.getNetworkCapabilities(active) }.getOrNull()
                if (activeCaps != null &&
                    activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    !activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                ) {
                    return active
                }
            }
            val networks = runCatching { cm.allNetworks }.getOrNull().orEmpty()
            return networks.firstOrNull { net ->
                val c = runCatching { cm.getNetworkCapabilities(net) }.getOrNull() ?: return@firstOrNull false
                c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }
        }

        private val OEM_MAX_BRIGHTNESS_PROPS = listOf(
            "ro.oplus.display.brightness.normal_max_brightness",
            "ro.oplus.display.brightness.apollo.normal_max_brightness",
            "ro.oplus.display.brightness.max_brightness",
            "persist.sys.oplus.display.brightness.max",
            "ro.display.brightness.max",
            "ro.vendor.display.brightness.max"
        )

        fun parseMeta(metaJson: String?): DeviceSnapshotMeta? {
            if (metaJson.isNullOrBlank()) return null
            return runCatching { decoder.decodeFromString<DeviceSnapshotMeta>(metaJson) }.getOrNull()
        }

        fun hasMeaningfulStateChange(
            prevMeta: DeviceSnapshotMeta,
            current: DeviceSnapshotMeta
        ): Boolean {
            if (current.chargeState != prevMeta.chargeState) return true
            if (current.networkType != prevMeta.networkType) return true
            if (current.vpnActive != prevMeta.vpnActive) return true
            if (current.bssidHash != prevMeta.bssidHash) return true
            if (current.audioOutput != prevMeta.audioOutput) return true
            if ((current.audioInCall == true) != (prevMeta.audioInCall == true)) return true
            if ((current.audioActive == true) != (prevMeta.audioActive == true)) return true
            val prevTherm = prevMeta.thermalStatus
            val currTherm = current.thermalStatus
            if (currTherm != null && prevTherm != null && currTherm != prevTherm &&
                (currTherm >= THERMAL_MEANINGFUL_THRESHOLD || prevTherm >= THERMAL_MEANINGFUL_THRESHOLD)
            ) {
                return true
            }
            if (prevTherm == null && currTherm != null && currTherm >= THERMAL_MEANINGFUL_THRESHOLD) {
                return true
            }
            if (current.batteryPct >= 0 && prevMeta.batteryPct >= 0 &&
                abs(current.batteryPct - prevMeta.batteryPct) >= BATTERY_CHANGE_THRESHOLD_PCT
            ) {
                return true
            }
            // Intentionally ignore noisy micro-drift (tempDeciC, brightness, ringerMode, RSSI, RAM, pressure, dB, light thermal 0<->1).
            return false
        }

        fun resolveAudioUsage(
            audioInCall: Boolean,
            playbackUsages: List<Int>,
            isMusicActive: Boolean = false
        ): String? {
            if (audioInCall) return "voice"
            if (playbackUsages.isEmpty()) return if (isMusicActive) "media" else null
            val mapped = playbackUsages.map { mapAudioAttributeUsage(it) }
            val priority = listOf("voice", "media", "game", "assistant", "alarm", "ring", "other")
            return priority.firstOrNull { it in mapped } ?: mapped.firstOrNull()
        }

        fun mapAudioAttributeUsage(usage: Int): String = when (usage) {
            AudioAttributes.USAGE_VOICE_COMMUNICATION,
            AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING -> "voice"
            AudioAttributes.USAGE_MEDIA -> "media"
            AudioAttributes.USAGE_GAME -> "game"
            AudioAttributes.USAGE_ALARM -> "alarm"
            AudioAttributes.USAGE_NOTIFICATION_RINGTONE -> "ring"
            AudioAttributes.USAGE_ASSISTANT,
            AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY,
            AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE,
            AudioAttributes.USAGE_ASSISTANCE_SONIFICATION -> "assistant"
            else -> "other"
        }

        fun isExternalAudioDeviceType(deviceType: Int): Boolean = when (deviceType) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY,
            AudioDeviceInfo.TYPE_HEARING_AID -> true
            else -> false
        }

        fun sanitizeAudioDeviceName(raw: CharSequence?): String? {
            if (raw == null) return null
            val cleaned = buildString(raw.length) {
                var prevSpace = false
                for (ch in raw) {
                    if (ch.isISOControl()) continue
                    if (ch.isWhitespace()) {
                        if (!prevSpace && isNotEmpty()) {
                            append(' ')
                            prevSpace = true
                        }
                    } else {
                        append(ch)
                        prevSpace = false
                    }
                }
            }.trim()
            if (cleaned.isEmpty()) return null
            return cleaned.take(MAX_AUDIO_DEVICE_NAME_LEN).trimEnd()
        }

        fun roundDbOrNull(db: Float): Double? {
            if (!db.isFinite()) return null
            return (db.toDouble() * 10.0).roundToInt() / 10.0
        }

        fun computeDeepSleepPct(elapsedRealtimeMs: Long, uptimeMs: Long): Int? {
            if (elapsedRealtimeMs <= 0L) return null
            val sleepMs = (elapsedRealtimeMs - uptimeMs).coerceAtLeast(0L)
            return ((sleepMs * 100L) / elapsedRealtimeMs).toInt().coerceIn(0, 100)
        }

        @Suppress("DEPRECATION")
        fun mapCellGeneration(networkType: Int): String? = when (networkType) {
            TelephonyManager.NETWORK_TYPE_NR -> "5g"
            TelephonyManager.NETWORK_TYPE_LTE,
            TelephonyManager.NETWORK_TYPE_IWLAN -> "lte"
            TelephonyManager.NETWORK_TYPE_UMTS,
            TelephonyManager.NETWORK_TYPE_EVDO_0,
            TelephonyManager.NETWORK_TYPE_EVDO_A,
            TelephonyManager.NETWORK_TYPE_HSDPA,
            TelephonyManager.NETWORK_TYPE_HSUPA,
            TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_EVDO_B,
            TelephonyManager.NETWORK_TYPE_EHRPD,
            TelephonyManager.NETWORK_TYPE_HSPAP,
            TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "3g"
            TelephonyManager.NETWORK_TYPE_GPRS,
            TelephonyManager.NETWORK_TYPE_EDGE,
            TelephonyManager.NETWORK_TYPE_CDMA,
            TelephonyManager.NETWORK_TYPE_1xRTT,
            TelephonyManager.NETWORK_TYPE_IDEN,
            TelephonyManager.NETWORK_TYPE_GSM -> "2g"
            else -> null
        }

        fun shouldPersistSnapshot(
            prevTsMs: Long?,
            prevMeta: DeviceSnapshotMeta?,
            nowMs: Long,
            current: DeviceSnapshotMeta,
            force: Boolean = false
        ): Boolean {
            if (prevTsMs == null || prevMeta == null) return true
            val elapsedMs = nowMs - prevTsMs
            if (elapsedMs >= MIN_SNAPSHOT_INTERVAL_MS) return true
            if (hasMeaningfulStateChange(prevMeta, current)) return true
            if (prevMeta.ambientLux == null && current.ambientLux != null && elapsedMs >= MIN_FORCE_DEBOUNCE_MS) return true
            if (force && elapsedMs >= MIN_FORCE_DEBOUNCE_MS) return true
            return false
        }

        /**
         * Converts kernel `BATTERY_PROPERTY_CURRENT_NOW` + `EXTRA_VOLTAGE` into signed deci-watts:
         * positive = net charging, negative = net discharging.
         *
         * Physics-based unit disambiguation (fixes the old `|cur| <= 20_000` bug where 12 mA idle
         * current in uA was mistaken for 12 A = 50 W, and SuperVOOC >20 A was divided by 1000):
         * - Standard Android kernels report microamperes (uA): a real phone draws >= 0.05 W.
         * - Only if assuming uA implies an unphysically tiny power (< 0.05 W) AND |raw| <= 15_000
         *   do we interpret raw as milliamperes (mA) from legacy OEM kernels.
         */
        fun computeBatteryPowerDeciWatts(
            rawCurrent: Int,
            voltageMv: Int,
            isChargingStatus: Boolean
        ): Int? {
            if (rawCurrent == Int.MIN_VALUE || rawCurrent == 0 || voltageMv !in 2_000..15_000) return null
            val absRaw = abs(rawCurrent.toDouble())
            val wattsAssumingUa = (absRaw / 1_000_000.0) * (voltageMv.toDouble() / 1_000.0)
            val watts = if (wattsAssumingUa >= 0.02) {
                wattsAssumingUa
            } else if (absRaw <= 4_500.0) {
                (absRaw / 1_000.0) * (voltageMv.toDouble() / 1_000.0)
            } else {
                wattsAssumingUa
            }
            if (watts !in 0.02..260.0) return null
            val deci = (watts * 10.0).roundToInt().coerceAtLeast(1)
            return if (isChargingStatus) deci else -deci
        }

        fun normalizeBrightness(
            rawInt: Int,
            floatBrightness: Float,
            systemMax: Int?,
            mode: String? = null
        ): BrightnessReading {
            val normalizedFloat = floatBrightness in 0f..1f
            val extendedFloat = floatBrightness > 1f && floatBrightness.isFinite()

            val effectiveInputRaw = when {
                rawInt > 255 -> rawInt
                extendedFloat && (rawInt < 0 || rawInt == 255) -> floatBrightness.roundToInt()
                else -> rawInt
            }

            val inferredMax = inferBrightnessMax(effectiveInputRaw, systemMax)

            val effectiveRaw = when {
                // Whenever AOSP/DisplayManager float brightness in [0.0, 1.0] is available, prefer it
                // over stale OEM integers (e.g. stuck at 255 or 8191 on ColorOS/realme UI).
                normalizedFloat && inferredMax != null && (
                    effectiveInputRaw < 0 ||
                        ((effectiveInputRaw == 255 || effectiveInputRaw == inferredMax) && floatBrightness < 0.99f)
                    ) ->
                    (floatBrightness * inferredMax).roundToInt()
                else -> effectiveInputRaw
            }

            val pct = when {
                normalizedFloat -> (floatBrightness * 100f).roundToInt().coerceIn(0, 100)
                // Under ColorOS/OEM auto-brightness, legacy SCREEN_BRIGHTNESS often sticks at 255 while
                // screen_brightness_float is unavailable and framework max stays 255 — do not fabricate 100%.
                mode == "auto" && effectiveRaw == 255 && inferredMax == 255 -> null
                effectiveRaw >= 0 && inferredMax != null && inferredMax > 0 ->
                    ((effectiveRaw.toFloat() / inferredMax.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
                else -> null
            }

            return BrightnessReading(
                raw = effectiveRaw,
                maxScale = inferredMax,
                percent = pct,
                mode = mode
            )
        }

        private fun inferBrightnessMax(rawValue: Int, systemMax: Int?): Int? {
            if (systemMax != null && systemMax > 255) {
                return maxOf(systemMax, rawValue.coerceAtLeast(0))
            }
            return when {
                rawValue > 8_191 -> maxOf(10_000, rawValue)
                rawValue > 4_095 -> 8_191
                rawValue > 255 -> 4_095
                systemMax != null && systemMax > 0 -> systemMax
                rawValue >= 0 -> 255
                else -> null
            }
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

        fun detectAudioDetail(audioManager: AudioManager?): String {
            val outputs = runCatching {
                audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
            }.getOrDefault(emptyArray())
            for (device in outputs) {
                when (device.type) {
                    AudioDeviceInfo.TYPE_BLE_HEADSET,
                    AudioDeviceInfo.TYPE_BLE_SPEAKER -> return "bt_le_audio"
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> return "bt_a2dp"
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> return "bt_sco"
                }
            }
            for (device in outputs) {
                when (device.type) {
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_USB_DEVICE -> return "usb"
                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> return "wired"
                }
            }
            return "speaker"
        }
    }
}
