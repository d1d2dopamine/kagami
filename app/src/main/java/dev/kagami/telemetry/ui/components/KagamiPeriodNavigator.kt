package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.kagamiCardShape
import dev.kagami.telemetry.ui.theme.kagamiCompactShape
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val earliest = LocalDate.of(1900, 1, 1)
private val shortDate = DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("ru"))
private val weekdayDate = DateTimeFormatter.ofPattern("d MMM, EEE", Locale.forLanguageTag("ru"))

internal fun shiftPeriod(end: LocalDate, offsetDays: Int, today: LocalDate): LocalDate =
    end.plusDays(offsetDays.toLong()).coerceIn(earliest, today)

internal fun periodLabel(end: LocalDate, days: Int, today: LocalDate): String {
    val start = end.minusDays(days - 1L)
    val last = end.format(shortDate)
    if (days == 1) return when (end) {
        today -> "сегодня · $last"
        today.minusDays(1) -> "вчера · $last"
        else -> if (end.year == today.year) end.format(weekdayDate) else "$last ${end.year}"
    }
    if (start.year != end.year) return "${start.format(shortDate)} ${start.year} — $last ${end.year}"
    val first = if (start.month == end.month) start.dayOfMonth.toString() else start.format(shortDate)
    val year = if (end.year == today.year) "" else " ${end.year}"
    return "$first — $last$year"
}

// Material's calendar encodes the date in UTC, independent of the device time zone.
internal fun pickerMillis(day: LocalDate) = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
internal fun dateFromPicker(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()

@Composable
fun KagamiPeriodNavigator(end: LocalDate, days: Int, onSelect: (LocalDate) -> Unit) {
    val colors = LocalKagamiColors.current
    val today = LocalDate.now()
    var open by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        PeriodArrow(forward = false, days = days, enabled = end > earliest) {
            onSelect(shiftPeriod(end, -days, today))
        }
        Row(
            Modifier.weight(1f).heightIn(min = 48.dp).clip(kagamiCompactShape())
                .clickable(role = Role.Button, onClickLabel = "Открыть календарь") { open = true },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                periodLabel(end, days, today),
                modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.titleSmall,
                color = colors.ink,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(KagamiSpace.xs))
            KagamiGlyphIcon(KagamiGlyph.CHEVRON_DOWN, colors.accent, size = 14.dp)
        }
        PeriodArrow(forward = true, days = days, enabled = end < today) {
            onSelect(shiftPeriod(end, days, today))
        }
        if (end < today) {
            Spacer(Modifier.width(2.dp))
            Box(
                modifier = Modifier
                    .clip(kagamiCompactShape())
                    .background(colors.panel)
                    .border(0.75.dp, colors.accent.copy(alpha = 0.45f), kagamiCompactShape())
                    .clickable(role = Role.Button, onClickLabel = "Вернуться к сегодня") {
                        onSelect(today)
                    }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "сегодня",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accent,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
    if (open) {
        PeriodCalendar(end, days, today, onDismiss = { open = false }) {
            open = false
            onSelect(it)
        }
    }
}

@Composable
private fun PeriodArrow(forward: Boolean, days: Int, enabled: Boolean, onClick: () -> Unit) {
    val colors = LocalKagamiColors.current
    val description = when (days) {
        1 -> if (forward) "Следующий день" else "Предыдущий день"
        7 -> if (forward) "Следующая неделя" else "Предыдущая неделя"
        else -> if (forward) "Вперёд на $days дней" else "Назад на $days дней"
    }
    Box(
        Modifier.size(48.dp).clip(kagamiCompactShape())
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        KagamiGlyphIcon(
            if (forward) KagamiGlyph.CHEVRON_RIGHT else KagamiGlyph.CHEVRON_LEFT,
            if (enabled) colors.muted else colors.line,
            size = 18.dp,
            contentDescription = description
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeriodCalendar(
    end: LocalDate,
    days: Int,
    today: LocalDate,
    onDismiss: () -> Unit,
    onSelect: (LocalDate) -> Unit
) {
    val colors = LocalKagamiColors.current
    val palette = DatePickerDefaults.colors(containerColor = colors.panel)
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = pickerMillis(minOf(end, today)),
        yearRange = earliest.year..today.year,
        selectableDates = remember(today) {
            object : SelectableDates {
                private val max = pickerMillis(today)
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= max
            }
        }
    )
    val selected = picker.selectedDateMillis?.let(::dateFromPicker)?.takeIf { it <= today }
    DatePickerDialog(
        onDismissRequest = onDismiss,
        shape = kagamiCardShape(),
        colors = palette,
        confirmButton = {
            TextButton(enabled = selected != null, onClick = { selected?.let(onSelect) }) { Text("Готово") }
        },
        dismissButton = {
            TextButton(onClick = { onSelect(today) }) { Text("Сегодня") }
            TextButton(onClick = onDismiss) { Text("Отмена") }
        }
    ) {
        DatePicker(
            state = picker,
            colors = palette,
            showModeToggle = false,
            title = null,
            headline = {
                Column(Modifier.padding(horizontal = KagamiSpace.edge, vertical = KagamiSpace.md)) {
                    Text(if (days == 1) "Выберите день" else "Последний день периода",
                        color = colors.muted, style = MaterialTheme.typography.bodySmall)
                    if (selected != null) {
                        Text(periodLabel(selected, days, today), color = colors.ink,
                            style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        )
    }
}
