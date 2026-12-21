package dev.kagami.telemetry.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.kagami.telemetry.KagamiApplication

/**
 * Lightweight, zero-FGS adaptive geo-tracking worker.
 * - Immediately exits with 0% GPS usage if geo-tracking is disabled or phone is on home Wi-Fi.
 * - While away, grabs a single short LocationManager fix and schedules the next adaptive wakeup
 *   (75s while moving/in-trip, 7m when stationary in a known zone).
 */
class GeoTrackingWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? KagamiApplication ?: return Result.success()
        if (!app.prefsStore.settings.value.geoTrackingEnabled) {
            KagamiWorkScheduler.cancelGeoTracking(applicationContext)
            return Result.success()
        }
        return try {
            val tick = app.geoCollector.runAdaptiveTick()
            if (tick.nextIntervalMs > 0L && app.prefsStore.settings.value.geoTrackingEnabled) {
                KagamiWorkScheduler.scheduleNextAdaptiveGeoTick(
                    context = applicationContext,
                    delayMs = tick.nextIntervalMs
                )
            }
            Result.success()
        } catch (_: Exception) {
            Result.success()
        }
    }
}
