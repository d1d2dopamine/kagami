package dev.kagami.telemetry.ui.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.data.prefs.KagamiSettings
import dev.kagami.telemetry.ui.components.KagamiKeyValueRow
import dev.kagami.telemetry.ui.components.KagamiListDivider
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val stamp = DateTimeFormatter.ofPattern("dd.MM · HH:mm")

internal fun collectionLabel(row: SyncStateEntity?, now: Long): String {
    if (row == null || row.lastRunTsMs <= 0L) return "Ещё не проверяли"
    val time = stamp.format(Instant.ofEpochMilli(row.lastRunTsMs).atZone(ZoneId.systemDefault()))
    return when (row.lastRunStatus) {
        "no_permission" -> "Нет доступа"
        "no_sensor" -> "Нет датчика"
        "timeout" -> "Нет ответа · $time"
        "error", "unavailable" -> "Ошибка · $time"
        "baseline" -> "Первый замер · $time"
        "throttled" -> "Без записи · $time"
        "ok", "ok_reboot" -> if (now - row.lastRunTsMs >= 60 * 60_000L) "Давно · $time" else time
        else -> "Нет подтверждения"
    }
}

@Composable
internal fun CollectionStatus(state: HealthUiState, settings: KagamiSettings) {
    val colors = LocalKagamiColors.current
    val live = state.mediaLiveState
    val permissions = state.permissions
    val now = System.currentTimeMillis()
    val records = state.syncStates.associateBy { it.source }
    val screen = records[SyncSource.USAGE_EVENTS]
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Последняя проверка", color = colors.ink, style = MaterialTheme.typography.titleMedium)
        KagamiKeyValueRow("Экран", if (permissions?.usageStatsGranted == false) "Нет доступа"
            else collectionLabel(screen, now))
        KagamiKeyValueRow("Шаги", collectionLabel(records[SyncSource.STEP_COUNTER], now))
        KagamiKeyValueRow("Устройство", collectionLabel(records[SyncSource.DEVICE_SNAPSHOT], now))
        KagamiKeyValueRow("Трафик", collectionLabel(records[SyncSource.NETWORK_TRAFFIC], now))
        KagamiKeyValueRow("Медиа сейчас", when {
            !settings.mediaTrackingEnabled -> "Выключено"
            permissions?.notificationAccessGranted == false -> "Нет доступа"
            live.saveFailed -> "Ошибка записи"
            live.activeSessions.any { it.isPlaying } -> "Идёт воспроизведение"
            live.listenerConnected -> "Ждём плеер"
            else -> "Нет подключения"
        })
        if (screen != null && screen.lastRunTsMs > 0 && now - screen.lastRunTsMs >= 60 * 60_000L) {
            Text("Экран не проверялся больше часа. Потяни вниз на главной, чтобы запросить историю Android.",
                style = MaterialTheme.typography.bodySmall, color = colors.muted)
        }
        KagamiListDivider(verticalPadding = 8.dp)
    }
}
