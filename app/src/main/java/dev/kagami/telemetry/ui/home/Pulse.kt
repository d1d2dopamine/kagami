package dev.kagami.telemetry.ui.home

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.ui.components.*
import dev.kagami.telemetry.ui.components.TelemetryFormatters.formatDuration
import dev.kagami.telemetry.ui.components.TelemetryFormatters.formatTimeHm
import dev.kagami.telemetry.ui.theme.*
import java.time.*
import kotlin.math.*

@Composable
internal fun DayPulse(day: PersonalDay, media: Boolean) {
    val c = LocalKagamiColors.current
    var inspect by remember { mutableStateOf<Int?>(null) }
    val tracks =
        listOfNotNull(
            Triple("Экран", day.screen, Color(0xff83ecda)),
            if (media) Triple("Музыка", day.music, Color(0xffb3a1ff)) else null,
            Triple("Шаги", day.movement, Color(0xffffb288)),
        )
    val idx = inspect
    val span = day.to - day.from
    Text(
        if (idx == null) "Пульс дня"
        else
            formatTimeHm(day.from + span * idx / 36) +
                " – " +
                formatTimeHm(day.from + span * (idx + 1) / 36),
        color = c.ink,
        style = MaterialTheme.typography.titleMedium,
    )
    Canvas(
        Modifier.fillMaxWidth().height(135.dp).pointerInput(day.from) {
            detectHorizontalDragGestures(
                onDragEnd = { inspect = null },
                onDragCancel = { inspect = null },
            ) { change, _ ->
                inspect = (change.position.x / size.width * 36).toInt().coerceIn(0, 35)
            }
        }
    ) {
        val band = size.height / tracks.size
        tracks.forEachIndexed { j, (_, series, tint) ->
            val y = band * (j + .5f)
            val max = series.maxOrNull()?.coerceAtLeast(1L) ?: 1L
            val h = series.map { it.toFloat() / max * band * .42f }
            val path = Path()
            path.moveTo(0f, y)
            h.forEachIndexed { i, v -> path.lineTo(size.width * (i + .5f) / 36, y - v) }
            path.lineTo(size.width, y)
            for (i in h.indices.reversed()) path.lineTo(size.width * (i + .5f) / 36, y + h[i])
            path.close()
            drawPath(
                path,
                Brush.verticalGradient(listOf(tint, tint.copy(.3f)), y - band / 2, y + band / 2),
            )
            drawLine(tint.copy(.65f), Offset(0f, y), Offset(size.width, y))
        }
        idx?.let {
            val x = size.width * (it + .5f) / 36
            drawLine(c.ink, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        for (i in 0..3) Text(
            formatTimeHm(day.from + span * i / 3),
            color = c.muted,
            style = MaterialTheme.typography.labelSmall,
        )
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        tracks.forEach { (name, list, tint) ->
            Text(
                if (idx == null) name
                else if (list === day.movement) list[idx].toString() + " шаг."
                else formatDuration(list[idx]),
                color = tint,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
internal fun ScreenTotal(day: PersonalDay, expanded: Boolean, toggle: () -> Unit) {
    val c = LocalKagamiColors.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = toggle).padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1.2f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Экранное время",
                    Modifier.weight(1f, fill = false),
                    color = c.muted,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.width(6.dp))
                KagamiGlyphIcon(
                    if (expanded) KagamiGlyph.CHEVRON_UP else KagamiGlyph.CHEVRON_DOWN,
                    c.muted,
                    size = 15.dp,
                )
            }
            Text(
                formatDuration(day.screenMs),
                style = MaterialTheme.typography.headlineMedium,
                color = c.ink,
            )
        }
        Column(Modifier.weight(1f)) {
            Canvas(Modifier.fillMaxWidth().height(43.dp)) {
                val step = size.width / day.screen.size
                val max = day.screen.maxOrNull()?.coerceAtLeast(1L) ?: 1L
                day.screen.forEachIndexed { i, ms ->
                    val x = step * (i + .5f)
                    drawLine(
                        if (ms == 0L) c.line else c.accent,
                        Offset(x, size.height),
                        Offset(x, size.height - (size.height * ms / max).coerceAtLeast(2f)),
                        step * .58f,
                        StrokeCap.Butt,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf(day.from, day.to).forEach {
                    Text(
                        formatTimeHm(it),
                        color = c.muted,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
    KagamiListDivider(verticalPadding = 0.dp)
}
