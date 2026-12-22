package dev.kagami.telemetry.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.kagami.telemetry.KagamiApplication
import dev.kagami.telemetry.diagnostics.PermissionInspector

/**
 * Short-burst background telemetry collector.
 * Runs for ~0.3-2.5 seconds via WorkManager without any ForegroundService or WakeLock.
 */
class TelemetrySyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? KagamiApplication
            ?: return Result.failure()

        runCatching { PermissionInspector.requestMediaListenerRebindIfGranted(applicationContext) }

        return runCatching {
            app.syncCoordinator.runFullSync()
            Result.success()
        }.getOrElse {
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
