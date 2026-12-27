package dev.kagami.telemetry.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.kagami.telemetry.KagamiApplication

/**
 * Unattended background LAN sync worker (`kagami` -> `hitaru sync-server` on unmetered Wi-Fi).
 *
 * When the laptop is offline or not on the same Wi-Fi, fails fast (~2.5s connect timeout)
 * and returns [Result.success] so WorkManager does not drain battery with aggressive retries;
 * the next scheduled window or charging catch-up will pick up seamlessly from the contiguous checkpoint.
 */
class LanSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? KagamiApplication ?: return Result.failure()
        if (!app.lanSyncStore.config.value.isPaired) {
            return Result.success()
        }

        return runCatching {
            dev.kagami.telemetry.sync.LanLog.info(app, "worker start")
            val includeVespian = app.prefsStore.settings.value.vespianBridgeEnabled
            app.lanSyncClient.syncIfNeededInBackground(
                includeVespianBridge = includeVespian,
                trigger = "worker"
            )
            Result.success()
        }.getOrElse {
            if (it is kotlinx.coroutines.CancellationException) throw it
            dev.kagami.telemetry.sync.LanLog.error(app, "worker", it)
            Result.success()
        }
    }
}
