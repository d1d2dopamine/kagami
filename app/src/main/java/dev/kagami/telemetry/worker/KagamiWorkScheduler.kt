package dev.kagami.telemetry.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

object KagamiWorkScheduler {
    const val PERIODIC_WORK_NAME: String = "kagami_telemetry_periodic"
    const val CHARGING_WORK_NAME: String = "kagami_telemetry_charging"
    const val COLD_ARCHIVE_WORK_NAME: String = "kagami_cold_archive_monthly"
    const val LAN_SYNC_WORK_NAME: String = "kagami_lan_sync_periodic"
    const val LAN_SYNC_CHARGING_WORK_NAME: String = "kagami_lan_sync_charging"
    const val MANUAL_WORK_NAME: String = "kagami_telemetry_manual"
    const val GEO_PERIODIC_WORK_NAME: String = "kagami_geo_periodic"
    const val GEO_ADAPTIVE_WORK_NAME: String = "kagami_geo_adaptive"

    const val TAG_PERIODIC: String = "kagami_periodic"
    const val TAG_CHARGING: String = "kagami_charging"
    const val TAG_COLD_ARCHIVE: String = "kagami_cold_archive"
    const val TAG_LAN_SYNC: String = "kagami_lan_sync"
    const val TAG_MANUAL: String = "kagami_manual"
    const val TAG_GEO: String = "kagami_geo"

    internal fun buildPeriodicRequest(): PeriodicWorkRequest =
        PeriodicWorkRequestBuilder<TelemetrySyncWorker>(
            repeatInterval = 30L,
            repeatIntervalTimeUnit = TimeUnit.MINUTES,
            flexTimeInterval = 10L,
            flexTimeIntervalUnit = TimeUnit.MINUTES
        )
            .addTag(TAG_PERIODIC)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.MINUTES)
            .build()

    internal fun buildChargingRequest(): PeriodicWorkRequest =
        PeriodicWorkRequestBuilder<TelemetrySyncWorker>(
            repeatInterval = 3L,
            repeatIntervalTimeUnit = TimeUnit.HOURS,
            flexTimeInterval = 30L,
            flexTimeIntervalUnit = TimeUnit.MINUTES
        )
            .addTag(TAG_CHARGING)
            .setConstraints(
                Constraints.Builder()
                    .setRequiresCharging(true)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20L, TimeUnit.MINUTES)
            .build()

    /**
     * Note: WorkManager forbids setting explicit backoff criteria on device-idle jobs
     * (`IllegalArgumentException: Cannot set backoff criteria on an idle mode job`).
     */
    internal fun buildColdArchiveRequest(): PeriodicWorkRequest =
        PeriodicWorkRequestBuilder<ColdArchiveWorker>(
            repeatInterval = 30L,
            repeatIntervalTimeUnit = TimeUnit.DAYS,
            flexTimeInterval = 24L,
            flexTimeIntervalUnit = TimeUnit.HOURS
        )
            .addTag(TAG_COLD_ARCHIVE)
            .setConstraints(
                Constraints.Builder()
                    .setRequiresCharging(true)
                    .setRequiresDeviceIdle(true)
                    .build()
            )
            .build()

    /**
     * Uses [NetworkType.CONNECTED] instead of [NetworkType.UNMETERED] because active Android VPN
     * clients (e.g. KeqDroid / Happ) often cause WorkManager to treat Wi-Fi as metered and starve
     * the worker indefinitely. [LanSyncWorker] strictly enforces home Wi-Fi + new-events checks
     * before sending a single packet.
     */
    internal fun buildLanSyncPeriodicRequest(): PeriodicWorkRequest =
        PeriodicWorkRequestBuilder<LanSyncWorker>(
            repeatInterval = 45L,
            repeatIntervalTimeUnit = TimeUnit.MINUTES,
            flexTimeInterval = 15L,
            flexTimeIntervalUnit = TimeUnit.MINUTES
        )
            .addTag(TAG_LAN_SYNC)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

    internal fun buildLanSyncChargingRequest(): PeriodicWorkRequest =
        PeriodicWorkRequestBuilder<LanSyncWorker>(
            repeatInterval = 2L,
            repeatIntervalTimeUnit = TimeUnit.HOURS,
            flexTimeInterval = 30L,
            flexTimeIntervalUnit = TimeUnit.MINUTES
        )
            .addTag(TAG_LAN_SYNC)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresCharging(true)
                    .build()
            )
            .build()

    internal fun buildManualBurstRequest(): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<TelemetrySyncWorker>()
            .addTag(TAG_MANUAL)
            .build()

    internal fun buildGeoPeriodicRequest(): PeriodicWorkRequest =
        PeriodicWorkRequestBuilder<GeoTrackingWorker>(
            repeatInterval = 15L,
            repeatIntervalTimeUnit = TimeUnit.MINUTES
        )
            .addTag(TAG_GEO)
            .build()

    internal fun buildGeoAdaptiveRequest(delayMs: Long): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<GeoTrackingWorker>()
            .setInitialDelay(delayMs.coerceIn(60_000L, 10L * 60_000L), TimeUnit.MILLISECONDS)
            .addTag(TAG_GEO)
            .build()

    /**
     * Ensures all periodic workers are registered without resetting existing schedules.
     * - Regular burst every 3 hours (flex 30m), zero network/charging constraints.
     * - Charging catch-up every 6 hours to guarantee ingestion on aggressive OEM ROMs.
     * - Monthly cold archive compression on charging + device idle.
     */
    fun ensureScheduled(context: Context) {
        val wm = WorkManager.getInstance(context.applicationContext)

        wm.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            buildPeriodicRequest()
        )
        wm.enqueueUniquePeriodicWork(
            CHARGING_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            buildChargingRequest()
        )
        wm.enqueueUniquePeriodicWork(
            COLD_ARCHIVE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            buildColdArchiveRequest()
        )
        wm.enqueueUniquePeriodicWork(
            LAN_SYNC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            buildLanSyncPeriodicRequest()
        )
        wm.enqueueUniquePeriodicWork(
            LAN_SYNC_CHARGING_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            buildLanSyncChargingRequest()
        )
    }

    fun enqueueManualBurst(context: Context) {
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            MANUAL_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            buildManualBurstRequest()
        )
    }

    fun ensureGeoScheduled(context: Context) {
        val wm = WorkManager.getInstance(context.applicationContext)
        wm.enqueueUniquePeriodicWork(
            GEO_PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            buildGeoPeriodicRequest()
        )
        wm.enqueueUniqueWork(
            GEO_ADAPTIVE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<GeoTrackingWorker>().addTag(TAG_GEO).build()
        )
    }

    fun scheduleNextAdaptiveGeoTick(context: Context, delayMs: Long) {
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            GEO_ADAPTIVE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            buildGeoAdaptiveRequest(delayMs)
        )
    }

    fun cancelGeoTracking(context: Context) {
        val wm = WorkManager.getInstance(context.applicationContext)
        wm.cancelUniqueWork(GEO_PERIODIC_WORK_NAME)
        wm.cancelUniqueWork(GEO_ADAPTIVE_WORK_NAME)
    }
}
