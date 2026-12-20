package dev.kagami.telemetry.collector

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.diagnostics.PermissionInspector
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToLong

data class StepDeltaCalculation(
    val delta: Long,
    val isBaseline: Boolean,
    val rebootDetected: Boolean
)

data class StepCollectionResult(
    val delta: Long,
    val totalCounter: Long?,
    val status: String,
    val error: String? = null
)

/**
 * One-shot reader for the hardware step counter (Sensor.TYPE_STEP_COUNTER).
 * Uses a dedicated HandlerThread, maxReportLatencyUs = 0, and boot-time tracking so reboots
 * and stationary Sensor Hub caches are handled accurately without background polling.
 */
class StepCounterReader(
    private val context: Context,
    private val repository: TelemetryRepository
) {
    private val metaPrefs = context.applicationContext.getSharedPreferences(
        PREFS_STEP_META,
        Context.MODE_PRIVATE
    )

    suspend fun collect(nowMs: Long = System.currentTimeMillis()): StepCollectionResult {
        val prev = repository.getSyncState(SyncSource.STEP_COUNTER)
        if (!PermissionInspector.hasActivityRecognitionPermission(context)) {
            repository.updateSyncState(
                SyncStateEntity(
                    source = SyncSource.STEP_COUNTER,
                    lastTsMs = prev?.lastTsMs ?: 0L,
                    lastVal = prev?.lastVal ?: 0L,
                    lastRunTsMs = nowMs,
                    lastRunStatus = "no_permission",
                    lastError = "Нет доступа к физической активности"
                )
            )
            return StepCollectionResult(0L, null, "no_permission", "Нет доступа к шагомеру")
        }

        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val stepSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        if (sensorManager == null || stepSensor == null) {
            repository.updateSyncState(
                SyncStateEntity(
                    source = SyncSource.STEP_COUNTER,
                    lastTsMs = prev?.lastTsMs ?: 0L,
                    lastVal = prev?.lastVal ?: 0L,
                    lastRunTsMs = nowMs,
                    lastRunStatus = "no_sensor",
                    lastError = "Аппаратный шагомер TYPE_STEP_COUNTER отсутствует"
                )
            )
            return StepCollectionResult(0L, null, "no_sensor", "Аппаратный шагомер не найден")
        }

        val reading = readSingleCounterValue(sensorManager, stepSensor)
        if (reading == null) {
            repository.updateSyncState(
                SyncStateEntity(
                    source = SyncSource.STEP_COUNTER,
                    lastTsMs = prev?.lastTsMs ?: 0L,
                    lastVal = prev?.lastVal ?: 0L,
                    lastRunTsMs = nowMs,
                    lastRunStatus = "timeout",
                    lastError = "Датчик не ответил за ${READ_TIMEOUT_MS} мс (0 шагов с загрузки или спящий хаб)"
                )
            )
            return StepCollectionResult(0L, null, "timeout")
        }

        val currentElapsedMs = SystemClock.elapsedRealtime()
        val savedElapsedMs = metaPrefs.getLong(KEY_ELAPSED_MS, 0L)
        val rebootByElapsed = detectRealReboot(
            savedElapsedRealtimeMs = savedElapsedMs,
            currentElapsedRealtimeMs = currentElapsedMs,
            previousCounter = prev?.lastVal ?: 0L,
            currentCounter = reading
        )

        val calc = computeStepDelta(
            previousCounter = prev?.lastVal ?: 0L,
            hasBaseline = (prev?.lastTsMs ?: 0L) > 0L,
            currentCounter = reading,
            bootTimeChanged = rebootByElapsed
        )

        val currentBootMs = nowMs - currentElapsedMs
        metaPrefs.edit()
            .putLong(KEY_BOOT_MS, currentBootMs)
            .putLong(KEY_ELAPSED_MS, currentElapsedMs)
            .apply()

        if (calc.delta > 0L) {
            val attributionTs = resolveStepAttributionTimestamp(
                prevTsMs = prev?.lastTsMs ?: 0L,
                nowMs = nowMs,
                screenOnsSinceMidnight = repository.countScreenOnsSinceMidnight(nowMs)
            )
            val meta = if (calc.rebootDetected) {
                """{"reboot":true,"raw":$reading}"""
            } else {
                """{"raw":$reading}"""
            }
            repository.insertSingleEvent(
                kind = EventKind.STEP_DELTA,
                tsMs = attributionTs,
                valInt = calc.delta,
                metaJson = meta
            )
        }

        val status = when {
            calc.isBaseline -> "baseline"
            calc.rebootDetected -> "ok_reboot"
            else -> "ok"
        }

        repository.updateSyncState(
            SyncStateEntity(
                source = SyncSource.STEP_COUNTER,
                lastTsMs = nowMs,
                lastVal = reading,
                lastRunTsMs = nowMs,
                lastRunStatus = status,
                lastError = null
            )
        )
        return StepCollectionResult(calc.delta, reading, status)
    }

    private suspend fun readSingleCounterValue(
        sensorManager: SensorManager,
        sensor: Sensor
    ): Long? {
        val thread = HandlerThread("kagami-step-reader")
        thread.start()
        val handler = Handler(thread.looper)

        return try {
            withTimeoutOrNull(READ_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    var completed = false
                    val listener = object : SensorEventListener {
                        override fun onSensorChanged(event: SensorEvent?) {
                            if (completed) return
                            val raw = event?.values?.firstOrNull() ?: return
                            completed = true
                            sensorManager.unregisterListener(this)
                            if (cont.isActive) {
                                cont.resume(raw.roundToLong().coerceAtLeast(0L))
                            }
                        }

                        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                    }

                    cont.invokeOnCancellation {
                        sensorManager.unregisterListener(listener)
                    }

                    // maxReportLatencyUs = 0 forces immediate delivery of the cached SLPI counter.
                    val registered = sensorManager.registerListener(
                        listener,
                        sensor,
                        SensorManager.SENSOR_DELAY_FASTEST,
                        0,
                        handler
                    )
                    if (!registered) {
                        sensorManager.unregisterListener(listener)
                        if (cont.isActive) cont.resume(null)
                    } else {
                        runCatching { sensorManager.flush(listener) }
                    }
                }
            }
        } finally {
            runCatching { thread.quitSafely() }
        }
    }

    companion object {
        private const val PREFS_STEP_META = "kagami_step_meta"
        private const val KEY_BOOT_MS = "last_boot_ts_ms"
        private const val KEY_ELAPSED_MS = "last_elapsed_realtime_ms"
        private const val READ_TIMEOUT_MS = 4_000L

        /**
         * Monotonic reboot detector immune to NTP / wall-clock adjustments:
         * `SystemClock.elapsedRealtime()` only decreases when the kernel actually rebooted.
         */
        fun detectRealReboot(
            savedElapsedRealtimeMs: Long,
            currentElapsedRealtimeMs: Long,
            previousCounter: Long,
            currentCounter: Long
        ): Boolean {
            if (currentCounter < previousCounter) return true
            if (savedElapsedRealtimeMs > 0L && currentElapsedRealtimeMs < savedElapsedRealtimeMs) return true
            return false
        }

        fun computeStepDelta(
            previousCounter: Long,
            hasBaseline: Boolean,
            currentCounter: Long,
            bootTimeChanged: Boolean = false
        ): StepDeltaCalculation {
            val safeCurrent = currentCounter.coerceAtLeast(0L)
            if (!hasBaseline) {
                return StepDeltaCalculation(
                    delta = 0L,
                    isBaseline = true,
                    rebootDetected = false
                )
            }
            return if (bootTimeChanged || safeCurrent < previousCounter) {
                StepDeltaCalculation(
                    delta = safeCurrent,
                    isBaseline = false,
                    rebootDetected = true
                )
            } else {
                StepDeltaCalculation(
                    delta = safeCurrent - previousCounter,
                    isBaseline = false,
                    rebootDetected = false
                )
            }
        }

        /**
         * Prevents evening steps from leaking into 01:00–05:00 of the next day when WorkManager
         * wakes up overnight while the phone has not been touched since midnight.
         */
        fun resolveStepAttributionTimestamp(
            prevTsMs: Long,
            nowMs: Long,
            screenOnsSinceMidnight: Int,
            zoneId: ZoneId = ZoneId.systemDefault()
        ): Long {
            if (prevTsMs <= 0L || screenOnsSinceMidnight > 0) return nowMs
            val prevZoned = Instant.ofEpochMilli(prevTsMs).atZone(zoneId)
            val nowZoned = Instant.ofEpochMilli(nowMs).atZone(zoneId)
            if (prevZoned.toLocalDate() != nowZoned.toLocalDate() && nowZoned.hour < 5) {
                val endOfPrevDay = nowZoned.toLocalDate().atStartOfDay(zoneId).toInstant().toEpochMilli() - 60_000L
                return endOfPrevDay.coerceAtLeast(prevTsMs)
            }
            return nowMs
        }
    }
}
