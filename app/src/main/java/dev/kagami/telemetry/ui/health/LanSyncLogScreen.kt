package dev.kagami.telemetry.ui.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kagami.telemetry.sync.LanLog
import dev.kagami.telemetry.sync.LanLogSnapshot
import dev.kagami.telemetry.sync.LanSyncConfig
import dev.kagami.telemetry.ui.components.ConfirmRemoval
import dev.kagami.telemetry.ui.components.KagamiGlyph
import dev.kagami.telemetry.ui.components.KagamiKeyValueRow
import dev.kagami.telemetry.ui.components.KagamiListDivider
import dev.kagami.telemetry.ui.components.KagamiSecondaryButton
import dev.kagami.telemetry.ui.components.KagamiTextAction
import dev.kagami.telemetry.ui.components.KagamiWell
import dev.kagami.telemetry.ui.components.TelemetryFormatters
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import java.util.Locale

private enum class LogSeverity {
    ERROR,
    WARN,
    OK,
    INFO
}

private data class ParsedLogEntry(
    val timestamp: String,
    val message: String,
    val severity: LogSeverity
)

@Composable
internal fun LanSyncLogScreen(
    lanConfig: LanSyncConfig,
    log: LanLogSnapshot,
    lanSyncBusy: Boolean,
    lanSyncFeedback: String?,
    lanLogFeedback: String?,
    recordingMode: Boolean,
    onSyncLanNow: () -> Unit,
    onRefreshLog: () -> Unit,
    onCopyLog: () -> Unit,
    onShareLog: () -> Unit,
    onExportLog: () -> Unit,
    onOpenExternal: () -> Unit,
    onClearLog: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    var confirmClear by remember { mutableStateOf(false) }

    if (confirmClear) {
        ConfirmRemoval(
            title = "Очистить лог синка?",
            message = "Текущие записи в приложении и файле ${log.pathLabel} будут удалены.",
            onCancel = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                onClearLog()
            }
        )
    }

    val entries = remember(log.lines, recordingMode) {
        log.lines.asReversed().map { raw ->
            val safe = if (recordingMode) LanLog.maskForRecording(raw) else raw
            val (ts, body) = LanLog.formatLineForDisplay(safe)
            ParsedLogEntry(
                timestamp = ts,
                message = body,
                severity = classifyLogSeverity(body)
            )
        }
    }

    val countLabel = if (log.totalLines > log.lines.size) {
        "${log.totalLines} (посл. ${log.lines.size}) · ${TelemetryFormatters.formatStorageMb(log.sizeBytes)}"
    } else {
        "${log.totalLines} · ${TelemetryFormatters.formatStorageMb(log.sizeBytes)}"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = KagamiSpace.edge)
    ) {
        SettingsHeader("Лог синхронизации", onBack)

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.md)
        ) {
            item(key = "summary") {
                KagamiWell {
                    KagamiKeyValueRow(
                        label = "Файл",
                        value = log.pathLabel
                    )
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow(
                        label = "Записей",
                        value = countLabel
                    )
                    if (lanConfig.isPaired) {
                        KagamiListDivider(verticalPadding = 0.dp)
                        val statusText = buildString {
                            append(lanConfig.lastSyncStatus)
                            if (lanConfig.lastSyncAtMs > 0L) {
                                append(" · ")
                                append(TelemetryFormatters.formatDateTimeShort(lanConfig.lastSyncAtMs))
                            }
                        }
                        KagamiKeyValueRow(
                            label = "Последний обмен",
                            value = statusText,
                            valueColor = when (lanConfig.lastSyncStatus) {
                                "ok", "paired" -> colors.ok
                                "offline", "timeout" -> colors.accent
                                else -> colors.danger
                            }
                        )
                    }
                    if (!lanConfig.lastSyncError.isNullOrBlank() && !recordingMode) {
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow(
                            label = "Ошибка",
                            value = lanConfig.lastSyncError,
                            valueColor = colors.danger
                        )
                    }
                }
            }

            item(key = "actions") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                    ) {
                        if (lanConfig.isPaired) {
                            KagamiSecondaryButton(
                                label = if (lanSyncBusy) "Отправка…" else "Проверить синк",
                                onClick = onSyncLanNow,
                                enabled = !lanSyncBusy,
                                leadingGlyph = KagamiGlyph.SYNC_LAN,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            KagamiSecondaryButton(
                                label = "Обновить",
                                onClick = onRefreshLog,
                                leadingGlyph = KagamiGlyph.REPEAT,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        KagamiSecondaryButton(
                            label = "Поделиться",
                            onClick = onShareLog,
                            enabled = log.totalLines > 0,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                    ) {
                        KagamiSecondaryButton(
                            label = "Копировать",
                            onClick = onCopyLog,
                            enabled = log.totalLines > 0,
                            leadingGlyph = KagamiGlyph.COPY,
                            modifier = Modifier.weight(1f)
                        )
                        KagamiSecondaryButton(
                            label = "Сохранить",
                            onClick = onExportLog,
                            enabled = log.totalLines > 0,
                            leadingGlyph = KagamiGlyph.DOWNLOAD,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (log.totalLines > 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            KagamiTextAction(
                                label = "Открыть файл",
                                onClick = onOpenExternal,
                                color = colors.accent
                            )
                            KagamiTextAction(
                                label = "Очистить",
                                onClick = { confirmClear = true },
                                color = colors.muted
                            )
                        }
                    }

                    val feedback = listOfNotNull(
                        lanLogFeedback?.takeIf { it.isNotBlank() },
                        lanSyncFeedback?.takeIf { it.isNotBlank() }?.let {
                            if (recordingMode) "статус скрыт в режиме записи" else it
                        }
                    ).joinToString(" · ")
                    if (feedback.isNotBlank()) {
                        Text(
                            text = feedback,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.accent,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (entries.isEmpty()) {
                item(key = "empty") {
                    KagamiWell {
                        Text(
                            text = "Записей пока нет",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.ink
                        )
                        Spacer(Modifier.height(KagamiSpace.xs))
                        Text(
                            text = "Нажмите «Проверить синк» или дождитесь фоновой отправки — шаги подключения и ошибки появятся здесь и в файле ${log.pathLabel}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.muted
                        )
                    }
                }
            } else {
                item(key = "log_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Последние события сверху",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.muted
                        )
                        KagamiTextAction(
                            label = "Обновить",
                            onClick = onRefreshLog,
                            color = colors.accent
                        )
                    }
                }

                itemsIndexed(
                    items = entries,
                    key = { index, item -> "$index:${item.timestamp}:${item.message.hashCode()}" },
                    contentType = { _, _ -> "log_line" }
                ) { index, entry ->
                    SelectionContainer {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (entry.timestamp.isNotEmpty()) {
                                Text(
                                    text = entry.timestamp,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = PlexMonoFamily,
                                        fontSize = 10.sp,
                                        lineHeight = 14.sp
                                    ),
                                    color = colors.faint
                                )
                            }
                            Text(
                                text = entry.message,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = PlexMonoFamily,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp
                                ),
                                color = severityColor(entry.severity)
                            )
                        }
                    }
                    if (index < entries.lastIndex) {
                        KagamiListDivider(verticalPadding = 2.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun severityColor(severity: LogSeverity): Color {
    val colors = LocalKagamiColors.current
    return when (severity) {
        LogSeverity.ERROR -> colors.danger
        LogSeverity.WARN -> colors.accent
        LogSeverity.OK -> colors.ok
        LogSeverity.INFO -> colors.ink
    }
}

private fun classifyLogSeverity(body: String): LogSeverity {
    val lower = body.lowercase(Locale.ROOT)
    return when {
        "exception" in lower ||
            "failed" in lower ||
            "timeout" in lower ||
            "blocked_host" in lower ||
            "no match" in lower ||
            "mismatch" in lower ||
            "invalid" in lower ||
            "unreachable" in lower ||
            "bad_invite" in lower ||
            "http 4" in lower ||
            "http 5" in lower ||
            lower.startsWith("nsd ") ||
            lower.startsWith("discovery start") -> LogSeverity.ERROR

        "skip " in lower ||
            "health miss" in lower ||
            "ignored_sid" in lower ||
            "409 rewind" in lower ||
            "fallback_ok" in lower -> LogSeverity.WARN

        "sync ok" in lower ||
            "ingest ok" in lower ||
            "health ok" in lower ||
            "pair ok" in lower ||
            "discovery matched" in lower ||
            "discovery updated" in lower -> LogSeverity.OK

        else -> LogSeverity.INFO
    }
}
