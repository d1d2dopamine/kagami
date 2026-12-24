package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.collector.MediaSessionLiveState
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import java.util.Locale

/**
 * Reusable live diagnostics & Restricted Settings rescue card for passive MediaSession tracking.
 * Used both in Onboarding (Step 4) and in System Settings / Diagnostics.
 */
@Composable
fun MediaSessionDiagnosticsCard(
    accessGranted: Boolean,
    apiLevel: Int,
    liveState: MediaSessionLiveState,
    onOpenNotificationSettings: () -> Unit,
    onOpenAppDetails: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
    ) {
        // 1. Live connection + active MediaSession status well
        KagamiWell {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                ) {
                    KagamiStatusDot(
                        when {
                            liveState.listenerConnected && liveState.serviceBound -> colors.ok
                            liveState.listenerConnected || accessGranted -> colors.accent
                            else -> colors.danger
                        }
                    )
                    Text(
                        text = when {
                            liveState.listenerConnected && liveState.serviceBound -> "MediaSession подключён"
                            liveState.listenerConnected -> "MediaSession активен · сервис переподключается"
                            accessGranted -> "Доступ выдан · ожидание привязки"
                            else -> "Доступ к уведомлениям не выдан"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = when {
                            liveState.listenerConnected && liveState.serviceBound -> colors.ok
                            liveState.listenerConnected || accessGranted -> colors.accent
                            else -> colors.ink
                        }
                    )
                }
                Text(
                    text = if (liveState.activeSessions.isNotEmpty()) {
                        "${liveState.activeSessions.size} акт."
                    } else {
                        "0 акт."
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = PlexMonoFamily),
                    color = if (liveState.activeSessions.isNotEmpty()) colors.accent else colors.faint
                )
            }

            Spacer(Modifier.height(KagamiSpace.sm))

            if (!accessGranted) {
                Text(
                    text = "Сервис нужен строго как системный ключ для MediaSessionManager. Обычные уведомления и тексты сообщений НЕ читаются и НЕ сохраняются.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.muted
                )
            } else if (liveState.activeSessions.isEmpty()) {
                Text(
                    text = "Активных плееров сейчас не видно. Включите трек в Lane, YouTube или Chrome — он сразу появится здесь.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.muted
                )
            } else {
                liveState.activeSessions.take(3).forEachIndexed { idx, session ->
                    val trackLabel = session.displayTrack().lowercase(Locale.getDefault())
                    val pkgShort = session.packageName.substringAfterLast('.').lowercase(Locale.getDefault())
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                        ) {
                            AppBadgeIcon(
                                pkgName = session.packageName,
                                fallbackChar = pkgShort,
                                size = 15.dp
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = trackLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val statusMeta = buildList {
                                    add(pkgShort)
                                    add(session.audioOutput)
                                    if (session.queueSize > 0) add("очер. ${session.queueSize}")
                                }.joinToString(" · ")
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(
                                        text = statusMeta,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = PlexMonoFamily),
                                        color = colors.faint,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (session.isLiked && !session.isVideo) {
                                        KagamiGlyphIcon(
                                            glyph = KagamiGlyph.HEART_FILLED,
                                            color = colors.ink,
                                            size = 11.dp
                                        )
                                    }
                                }
                                if (!session.customActionsHint.isNullOrBlank()) {
                                    Text(
                                        text = "кнопки: ${session.customActionsHint.lowercase(Locale.getDefault())}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.faint,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(KagamiSpace.sm))
                        Text(
                            text = if (session.isPlaying) "играет" else "пауза",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = PlexMonoFamily),
                            color = if (session.isPlaying) colors.ok else colors.muted
                        )
                    }
                    if (idx < liveState.activeSessions.take(3).lastIndex) {
                        KagamiListDivider(verticalPadding = 2.dp)
                    }
                }
            }

            if (liveState.saveFailed) {
                Text("Не удалось сохранить последний сеанс", style = MaterialTheme.typography.bodyMedium, color = colors.danger)
            } else if (!liveState.lastRecordedSummary.isNullOrBlank()) {
                Spacer(Modifier.height(KagamiSpace.sm))
                Text(
                    text = "записано: ${liveState.lastRecordedSummary}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // 2. Step-by-step Restricted Settings guide (Android 13-16 / realme UI 7.0 CN)
        if (!accessGranted) {
            if (apiLevel >= 33) {
                KagamiWell {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                    ) {
                        KagamiGlyphIcon(
                            glyph = KagamiGlyph.MORE_VERT,
                            color = colors.accent,
                            size = 16.dp
                        )
                        Text(
                            text = "Ограниченные настройки (Android 13–16)",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.ink
                        )
                    }
                    Spacer(Modifier.height(KagamiSpace.sm))
                    Text(
                        text = "1. Нажмите «Доступ к уведомлениям» и попробуйте включить kagami (если появится «Доступ запрещён» — закройте окно).\n" +
                            "2. Откройте «О приложении (⋮)» → нажмите ⋮ в правом верхнем углу → «Разрешить ограниченные настройки».\n" +
                            "3. Вернитесь в «Доступ к уведомлениям» и включите тумблер kagami.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted
                    )
                    Spacer(Modifier.height(KagamiSpace.md))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                    ) {
                        KagamiSecondaryButton(
                            label = "Доступ к увед.",
                            onClick = onOpenNotificationSettings,
                            modifier = Modifier.weight(1f)
                        )
                        KagamiSecondaryButton(
                            label = "О приложении",
                            onClick = onOpenAppDetails,
                            leadingGlyph = KagamiGlyph.MORE_VERT,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            } else {
                KagamiSecondaryButton(
                    label = "Открыть доступ к уведомлениям",
                    onClick = onOpenNotificationSettings,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
