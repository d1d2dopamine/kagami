package dev.kagami.telemetry.ui.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.KagamiApplication
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.diagnostics.*
import dev.kagami.telemetry.ui.components.KagamiKeyValueRow
import dev.kagami.telemetry.ui.components.KagamiListDivider
import dev.kagami.telemetry.ui.components.KagamiSecondaryButton
import dev.kagami.telemetry.ui.components.TelemetryFormatters.formatDuration
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val stamp = DateTimeFormatter.ofPattern("dd.MM HH:mm")
private fun time(ms: Long) = stamp.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = LocalKagamiColors.current.muted)
}

@Composable
internal fun CoveragePanel(granted: Boolean) {
    val app = LocalContext.current.applicationContext as KagamiApplication
    val colors = LocalKagamiColors.current
    var request by remember(granted) { mutableIntStateOf(0) }
    var busy by remember(granted) { mutableStateOf(false) }
    var result by remember(granted) { mutableStateOf<Coverage?>(null) }
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(request, granted) {
        if (request == 0 || !granted) return@LaunchedEffect
        busy = true
        result = try {
            withContext(Dispatchers.IO) { app.checkCoverage() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            busy = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Сверка экранного времени", style = MaterialTheme.typography.titleMedium, color = colors.ink)
        if (!granted) Note("Разреши доступ к статистике использования, чтобы сравнить время с Android.")
        else {
            Note("Сравниваем время в приложениях за последний период Android. Системные окна исключены.")
            val report = result
            if (!busy && request > 0) {
                if (report == null) Note("Нет сопоставимых данных. Обнови главную и повтори проверку позже.")
                else {
                    Note(time(report.start) + " — " + time(report.end))
                    KagamiKeyValueRow("Android", formatDuration(report.system))
                    KagamiKeyValueRow("Kagami", formatDuration(report.local))
                    if (report.stale) Note("Данные Kagami могли устареть. Потяни вниз на главной и повтори сверку.")
                    if (report.differences.isEmpty()) Note("Заметных расхождений по приложениям нет.")
                    else {
                        Note("Расхождения по приложениям. Сначала время Android, затем Kagami.")
                        val rows = report.differences
                        for (row in if (expanded) rows else rows.take(3)) {
                            Text(row.app, color = colors.ink, style = MaterialTheme.typography.bodyMedium)
                            Note(formatDuration(row.system) + "  /  " + formatDuration(row.local))
                        }
                        if (rows.size > 3) KagamiSecondaryButton(if (expanded) "Свернуть" else "Все расхождения",
                            onClick = { expanded = !expanded })
                    }
                    Note("Порог для приложения — от 2 минут и 10%. Открытые сеансы и разные способы подсчёта могут влиять на результат.")
                }
            }
            KagamiSecondaryButton(if (busy) "Сверяем…" else if (request > 0) "Сверить ещё раз" else "Сверить с Android",
                onClick = { request++ }, enabled = !busy)
        }
        KagamiListDivider(verticalPadding = 8.dp)
    }
}

@Composable
internal fun InterruptionPanel() {
    val app = LocalContext.current.applicationContext as KagamiApplication
    val rows by app.repository.interruptions.history.collectAsState()
    val colors = LocalKagamiColors.current
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("История пропусков", style = MaterialTheme.typography.titleMedium, color = colors.ink)
        if (rows.isEmpty()) Note("С начала наблюдения сбоев и долгих пауз не замечено.")
        else {
            Note("Время от первой ошибки до следующей успешной проверки или смены статуса. Часть данных может восстановиться.")
            for (row in if (expanded) rows else rows.take(3)) {
                val source = when (row.source) {
                    SyncSource.USAGE_EVENTS -> "Экран"
                    SyncSource.STEP_COUNTER -> "Шаги"
                    SyncSource.NETWORK_TRAFFIC -> "Трафик"
                    SyncSource.MEDIA_SESSION -> "Медиа"
                    MEDIA_WRITE -> "Запись медиа"
                    else -> "Устройство"
                }
                val reason = when (row.reason) {
                    "pause" -> "между проверками больше часа"
                    "no_permission" -> "нет доступа"
                    "timeout" -> "датчик не ответил"
                    "unavailable" -> "источник недоступен"
                    else -> "ошибка"
                }
                Text(source + " · " + reason, color = colors.ink, style = MaterialTheme.typography.bodyMedium)
                Note(time(row.start) + " — " + (row.end?.let { time(it) + " · " + formatDuration(it - row.start) }
                    ?: "нет подтверждения восстановления"))
            }
            if (rows.size > 3) KagamiSecondaryButton(if (expanded) "Свернуть" else "Вся история (" + rows.size + ")",
                onClick = { expanded = !expanded })
            Note("На устройстве хранятся открытые сбои и последние 50 завершённых записей.")
        }
        KagamiListDivider(verticalPadding = 8.dp)
    }
}
