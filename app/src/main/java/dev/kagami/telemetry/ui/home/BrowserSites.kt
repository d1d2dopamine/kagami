package dev.kagami.telemetry.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.collector.SiteTime
import dev.kagami.telemetry.ui.components.KagamiKeyValueRow
import dev.kagami.telemetry.ui.components.KagamiSecondaryButton
import dev.kagami.telemetry.ui.components.TelemetryFormatters.formatDuration
import dev.kagami.telemetry.ui.theme.LocalKagamiColors

@Composable
internal fun BrowserSites(sites: List<SiteTime>) {
    val colors = LocalKagamiColors.current
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Сайты в браузерах", style = MaterialTheme.typography.titleMedium, color = colors.ink)
        Text("Только воспроизведение медиа. Чтение страниц сюда не входит.",
            style = MaterialTheme.typography.bodySmall, color = colors.muted)
        for (site in if (expanded) sites else sites.take(3)) {
            KagamiKeyValueRow(site.host ?: "Сайт неизвестен", formatDuration(site.totalMs))
            val parts = listOfNotNull(
                if (site.videoMs > 0) "Видео · " + formatDuration(site.videoMs) else null,
                if (site.audioMs > 0) "Аудио · " + formatDuration(site.audioMs) else null
            )
            Text(parts.joinToString("    "), style = MaterialTheme.typography.bodySmall, color = colors.muted)
        }
        if (sites.size > 3) KagamiSecondaryButton(
            if (expanded) "Свернуть" else "Показать все (${sites.size})",
            onClick = { expanded = !expanded }
        )
    }
}
