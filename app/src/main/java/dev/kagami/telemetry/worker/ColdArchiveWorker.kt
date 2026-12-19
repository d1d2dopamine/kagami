package dev.kagami.telemetry.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.kagami.telemetry.KagamiApplication

/**
 * Monthly maintenance worker that compresses completed months older than 90 days
 * into verified `.jsonl.gz` cold archives while the device is charging and idle.
 */
class ColdArchiveWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? KagamiApplication
            ?: return Result.failure()

        return runCatching {
            app.coldArchiver.archiveOlderThan(retentionDays = RETENTION_DAYS)
            Result.success()
        }.getOrElse {
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val RETENTION_DAYS: Int = 90
    }
}
