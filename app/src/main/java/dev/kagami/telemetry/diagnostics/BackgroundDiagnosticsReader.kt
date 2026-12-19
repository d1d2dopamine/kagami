package dev.kagami.telemetry.diagnostics

import android.app.job.JobScheduler
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.kagami.telemetry.worker.KagamiWorkScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class WorkerHealthEntry(
    val uniqueName: String,
    val title: String,
    val stateLabel: String,
    val runAttemptCount: Int,
    val nextScheduleTimeMillis: Long,
    val stopReasonCode: Int,
    val stopReasonLabel: String,
    val isHealthy: Boolean
)

data class PendingJobHistoryEntry(
    val timestampMillis: Long,
    val reasonLabels: List<String>
)

data class PendingJobDiagnostic(
    val jobId: Int,
    val serviceName: String,
    val requiresCharging: Boolean,
    val currentReasonLabel: String?,
    val history: List<PendingJobHistoryEntry>
)

data class BackgroundHealthReport(
    val apiLevel: Int,
    val supportsApi36History: Boolean,
    val workers: List<WorkerHealthEntry>,
    val pendingJobs: List<PendingJobDiagnostic>
)

object BackgroundDiagnosticsReader {
    suspend fun read(context: Context): BackgroundHealthReport = withContext(Dispatchers.IO) {
        val wm = WorkManager.getInstance(context.applicationContext)
        val workers = listOf(
            readWorkerEntry(wm, KagamiWorkScheduler.PERIODIC_WORK_NAME, "Основной цикл (3 ч)"),
            readWorkerEntry(wm, KagamiWorkScheduler.CHARGING_WORK_NAME, "Добор на зарядке (6 ч)"),
            readWorkerEntry(wm, KagamiWorkScheduler.LAN_SYNC_WORK_NAME, "LAN-синк на ПК (Wi-Fi 4 ч)"),
            readWorkerEntry(wm, KagamiWorkScheduler.COLD_ARCHIVE_WORK_NAME, "Холодный архив (30 дн.)")
        )

        val pendingJobs = readPendingJobs(context.applicationContext)
        BackgroundHealthReport(
            apiLevel = Build.VERSION.SDK_INT,
            supportsApi36History = Build.VERSION.SDK_INT >= 36,
            workers = workers,
            pendingJobs = pendingJobs
        )
    }

    private fun readWorkerEntry(
        wm: WorkManager,
        uniqueName: String,
        title: String
    ): WorkerHealthEntry {
        val info = runCatching {
            wm.getWorkInfosForUniqueWork(uniqueName).get().firstOrNull()
        }.getOrNull()

        if (info == null) {
            return WorkerHealthEntry(
                uniqueName = uniqueName,
                title = title,
                stateLabel = "Не запланирован",
                runAttemptCount = 0,
                nextScheduleTimeMillis = 0L,
                stopReasonCode = WorkInfo.STOP_REASON_NOT_STOPPED,
                stopReasonLabel = "Задача отсутствует",
                isHealthy = false
            )
        }

        val stateLabel = when (info.state) {
            WorkInfo.State.ENQUEUED -> "В очереди"
            WorkInfo.State.RUNNING -> "Выполняется"
            WorkInfo.State.SUCCEEDED -> "Выполнена"
            WorkInfo.State.FAILED -> "Ошибка"
            WorkInfo.State.BLOCKED -> "Заблокирована"
            WorkInfo.State.CANCELLED -> "Отменена"
        }

        val stopCode = info.stopReason
        val healthy = info.state == WorkInfo.State.ENQUEUED ||
            info.state == WorkInfo.State.RUNNING ||
            info.state == WorkInfo.State.SUCCEEDED

        return WorkerHealthEntry(
            uniqueName = uniqueName,
            title = title,
            stateLabel = stateLabel,
            runAttemptCount = info.runAttemptCount,
            nextScheduleTimeMillis = info.nextScheduleTimeMillis,
            stopReasonCode = stopCode,
            stopReasonLabel = decodeWorkStopReason(stopCode),
            isHealthy = healthy
        )
    }

    private fun readPendingJobs(context: Context): List<PendingJobDiagnostic> {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
            ?: return emptyList()
        val jobs = runCatching { scheduler.allPendingJobs }.getOrDefault(emptyList())
        return jobs.map { job ->
            val currentReason = if (Build.VERSION.SDK_INT >= 34) {
                decodePendingJobReason(readPendingJobReasonApi34(scheduler, job.id))
            } else {
                null
            }
            val history = if (Build.VERSION.SDK_INT >= 36) {
                readPendingHistoryApi36(scheduler, job.id)
            } else {
                emptyList()
            }
            PendingJobDiagnostic(
                jobId = job.id,
                serviceName = job.service.shortClassName.substringAfterLast('.'),
                requiresCharging = job.isRequireCharging,
                currentReasonLabel = currentReason,
                history = history
            )
        }
    }

    @RequiresApi(34)
    private fun readPendingJobReasonApi34(scheduler: JobScheduler, jobId: Int): Int {
        return runCatching { scheduler.getPendingJobReason(jobId) }.getOrDefault(0)
    }

    @RequiresApi(36)
    private fun readPendingHistoryApi36(
        scheduler: JobScheduler,
        jobId: Int
    ): List<PendingJobHistoryEntry> {
        val raw = runCatching { scheduler.getPendingJobReasonsHistory(jobId) }
            .getOrDefault(emptyList())
        return raw.map { entry ->
            val labels = entry.pendingJobReasons.map { decodePendingJobReason(it) }
            PendingJobHistoryEntry(
                timestampMillis = entry.timestampMillis,
                reasonLabels = labels
            )
        }
    }

    fun decodeWorkStopReason(code: Int): String = when (code) {
        WorkInfo.STOP_REASON_NOT_STOPPED -> "Не прерывалась (OK)"
        WorkInfo.STOP_REASON_UNKNOWN -> "Неизвестно"
        WorkInfo.STOP_REASON_CANCELLED_BY_APP -> "Отменена приложением"
        WorkInfo.STOP_REASON_PREEMPT -> "Вытеснена системой (PREEMPT)"
        WorkInfo.STOP_REASON_TIMEOUT -> "Таймаут выполнения (TIMEOUT)"
        WorkInfo.STOP_REASON_DEVICE_STATE -> "Состояние устройства / Doze (DEVICE_STATE)"
        WorkInfo.STOP_REASON_CONSTRAINT_BATTERY_NOT_LOW -> "Низкий заряд батареи"
        WorkInfo.STOP_REASON_CONSTRAINT_CHARGING -> "Отключена зарядка"
        WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY -> "Потеряна сеть"
        WorkInfo.STOP_REASON_CONSTRAINT_DEVICE_IDLE -> "Устройство вышло из простоя"
        WorkInfo.STOP_REASON_CONSTRAINT_STORAGE_NOT_LOW -> "Мало места в памяти"
        WorkInfo.STOP_REASON_QUOTA -> "Исчерпана фоновая квота (QUOTA)"
        WorkInfo.STOP_REASON_BACKGROUND_RESTRICTION -> "Ограничение фона пользователем/OEM"
        WorkInfo.STOP_REASON_APP_STANDBY -> "Ограничение App Standby Bucket"
        WorkInfo.STOP_REASON_USER -> "Остановлена пользователем (Force Stop)"
        WorkInfo.STOP_REASON_SYSTEM_PROCESSING -> "Системная нагрузка (SYSTEM_PROCESSING)"
        WorkInfo.STOP_REASON_ESTIMATED_APP_LAUNCH_TIME_CHANGED -> "Перепланирована системой"
        else -> "Код остановки #$code"
    }

    /**
     * Decodes Android JobScheduler.PENDING_JOB_REASON_* integer codes (API 34-36).
     */
    fun decodePendingJobReason(code: Int): String = when (code) {
        -2 -> "Некорректный ID задачи"
        -1 -> "Задача уже завершена"
        0 -> "Нет ограничений / причина не указана"
        1 -> "Ожидает условий приложения (APP)"
        2 -> "Ограничение App Standby Bucket"
        3 -> "Фон ограничен системой/OEM (BACKGROUND_RESTRICTION)"
        4 -> "Ожидает нормального уровня заряда"
        5 -> "Ожидает подключения зарядки"
        6 -> "Ожидает сетевого подключения"
        7 -> "Ожидает триггера контента"
        8 -> "Ожидает простоя устройства (IDLE)"
        9 -> "Ожидает наступления времени запуска (LATENCY)"
        10 -> "Ожидает окна предзагрузки (PREFETCH)"
        11 -> "Ожидает свободного места в памяти"
        12 -> "Отложена из-за Doze / терморежима (DEVICE_STATE)"
        13 -> "Выполняется прямо сейчас"
        14 -> "Отложена квотой планировщика (QUOTA)"
        15 -> "Приостановлена политикой пользователя (USER)"
        else -> "Причина ожидания #$code"
    }
}
