package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.ui.components.TelemetryFormatters.formatDuration
import dev.kagami.telemetry.ui.components.TelemetryFormatters.formatTimeHm
import dev.kagami.telemetry.ui.home.*
import dev.kagami.telemetry.ui.theme.LocalKagamiColors

internal fun timelineEvents(
    chronology: List<DayChronologyItem>,
    geo: Boolean,
    media: Boolean,
    privateMode: Boolean,
) =
    chronology
        .filter {
            when (it.kind) {
                ChronologyKind.PLACE,
                ChronologyKind.TRIP -> geo && !privateMode
                ChronologyKind.MUSIC -> media
                else -> !privateMode || !it.isPrivatePlace
            }
        }
        .sortedByDescending { it.startMs }

@Composable
fun DayTimelineCard(
    dateKey: String,
    hours: List<DayTimelineHour>,
    chronology: List<DayChronologyItem>,
    geoTrackingEnabled: Boolean,
    mediaTrackingEnabled: Boolean,
    recordingMode: Boolean,
) {
    val c = LocalKagamiColors.current
    val type = MaterialTheme.typography
    val events =
        remember(chronology, geoTrackingEnabled, mediaTrackingEnabled, recordingMode) {
            timelineEvents(chronology, geoTrackingEnabled, mediaTrackingEnabled, recordingMode)
        }
    var byHour by rememberSaveable(dateKey) { mutableStateOf(false) }
    var more by rememberSaveable(dateKey) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        val hourly = byHour || events.isEmpty()
        if (events.isNotEmpty()) {
            KagamiSegmentedControl(
                listOf(false to "События", true to "По часам"),
                hourly,
                { byHour = it },
            )
            Spacer(Modifier.height(10.dp))
        }
        if (hourly) {
            HourlyActivity(
                dateKey,
                hours,
                geoTrackingEnabled && !recordingMode,
                mediaTrackingEnabled,
            )
        } else {
            for (event in if (more) events else events.take(4)) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(formatTimeHm(event.startMs), style = type.bodyMedium, color = c.muted)
                    if (event.kind == ChronologyKind.APP_FOCUS && !event.pkgName.isNullOrBlank())
                        AppBadgeIcon(
                            pkgName = event.pkgName,
                            fallbackChar = event.title,
                            size = 28.dp,
                        )
                    if (event.kind == ChronologyKind.MUSIC)
                        TrackCoverArt(event.artist, event.trackTitle, event.pkgName, size = 28.dp)
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (
                                event.kind == ChronologyKind.APP_FOCUS ||
                                    event.kind == ChronologyKind.MUSIC
                            )
                                event.title
                            else event.title.replaceFirstChar { it.uppercase() },
                            color = c.ink,
                            style = type.bodyLarge,
                        )
                        if (
                            !event.subtitle.isNullOrBlank() &&
                                event.kind != ChronologyKind.APP_FOCUS
                        )
                            Text(event.subtitle, color = c.muted, style = type.bodySmall)
                    }
                    if (event.durationMs > 0)
                        Text(
                            formatDuration(event.durationMs),
                            color = c.muted,
                            style = type.bodyMedium,
                        )
                }
                KagamiListDivider(verticalPadding = 0.dp)
            }
            if (events.size > 4)
                KagamiTextAction(
                    if (more) "Свернуть" else "Все события (${events.size})",
                    { more = !more },
                    color = c.accent,
                )
        }
    }
}

@Composable
private fun HourlyActivity(
    dateKey: String,
    hours: List<DayTimelineHour>,
    places: Boolean,
    media: Boolean,
) {
    val c = LocalKagamiColors.current
    val type = MaterialTheme.typography
    if (hours.size != 24) {
        Text("Пока нет данных по часам", color = c.muted)
        return
    }
    var manual by rememberSaveable(dateKey) { mutableIntStateOf(-1) }
    val selected =
        hours.getOrNull(manual)
            ?: hours.maxBy { it.phoneMs + it.pcMs + if (media) it.mediaMs else 0L }
    val h = selected.hour
    val bars = hours.map { (it.phoneMs + it.pcMs - it.overlapMs).coerceIn(0L, 3600000L) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (hours.any { it.pcMs > 0 }) "Телефон и ПК" else "Экранное время",
            color = c.muted,
            style = type.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Text("%02d:00 – %02d:00".format(h, (h + 1) % 24), color = c.ink, style = type.titleMedium)
    }
    Canvas(
        Modifier.fillMaxWidth()
            .padding(top = 12.dp)
            .height(78.dp)
            .pointerInput(dateKey) {
                detectTapGestures { manual = (it.x * 24 / size.width).toInt().coerceIn(0, 23) }
            }
            .pointerInput(dateKey) {
                detectHorizontalDragGestures { change, _ ->
                    manual = (change.position.x * 24 / size.width).toInt().coerceIn(0, 23)
                }
            }
    ) {
        val step = size.width / 24
        bars.forEachIndexed { index, ms ->
            val height = (size.height * ms / 3600000f).coerceAtLeast(2.dp.toPx())
            drawRoundRect(
                if (index == h) c.accent else if (ms > 0) c.muted else c.line,
                Offset((index + .17f) * step, size.height - height),
                Size(.66f * step, height),
                CornerRadius(2.dp.toPx()),
            )
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        for (tick in listOf("00", "06", "12", "18", "24")) Text(
            tick,
            color = c.muted,
            style = type.bodySmall,
        )
    }
    val details = buildList {
        if (selected.phoneMs > 0) add("Телефон " + formatDuration(selected.phoneMs))
        if (selected.pcMs > 0) add("ПК " + formatDuration(selected.pcMs))
        if (media && selected.mediaMs > 0) add("Музыка " + formatDuration(selected.mediaMs))
        if (selected.inSleepWindow) add("Сон")
        if (places && selected.isTrip) add("В пути")
        if (places) selected.placeLabel?.let { add(it) }
        if (selected.steps > 0) add("Шаги " + selected.steps)
        if (selected.notificationsCount > 0) add("Уведомления " + selected.notificationsCount)
        if (selected.unlocks > 0) add("Разблокировки " + selected.unlocks)
    }
    Text(
        details.joinToString("  ·  ").ifBlank { "За этот час нет записей" },
        color = c.ink,
        style = type.bodyMedium,
        modifier = Modifier.padding(vertical = 8.dp),
    )
    selected.topAppLabel?.let {
        Text(
            it + "  ·  " + formatDuration(selected.topAppDurationMs),
            color = c.muted,
            style = type.bodyMedium,
        )
    }
    if (media && selected.topTrackTitle != null)
        Text(
            listOfNotNull(selected.topTrackTitle, selected.topTrackArtist).joinToString(" — "),
            color = c.muted,
            style = type.bodyMedium,
        )
}
