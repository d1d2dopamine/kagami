package dev.kagami.telemetry.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kagami.telemetry.ui.components.*
import dev.kagami.telemetry.ui.theme.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val shortDate = DateTimeFormatter.ofPattern("d MMMM", Locale.forLanguageTag("ru"))
private val weekdays = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")

@Composable
internal fun DayPicker(
    date: LocalDate,
    week: Map<LocalDate, Long>,
    onSelect: (LocalDate) -> Unit
) {
    val colors = LocalKagamiColors.current
    val today = LocalDate.now()
    val end = homeWeekEnd(date, today)
    var calendar by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val dates = List(7) { end.minusDays(6L - it) }
    val values = dates.map { week[it] }
    val max = values.filterNotNull().maxOrNull()?.coerceAtLeast(1L) ?: 1L
    val label = when (date) {
        today -> "Сегодня"
        today.minusDays(1) -> "Вчера"
        else -> date.format(shortDate)
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClickLabel = "Открыть календарь") { calendar = true },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(label, color = colors.ink, style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                KagamiGlyphIcon(KagamiGlyph.CALENDAR, colors.muted)
            }
            if (date != today) {
                Text("Сегодня", Modifier.clickable { onSelect(today) }.padding(9.dp, 14.dp),
                    color = colors.accent, style = MaterialTheme.typography.bodyMedium)
            }
            Box(Modifier.size(48.dp).clickable { onSelect(date.minusDays(1)) }, Alignment.Center) {
                KagamiGlyphIcon(KagamiGlyph.CHEVRON_LEFT, colors.ink, contentDescription = "Предыдущий день")
            }
            Box(Modifier.size(48.dp).clickable(enabled = date < today) { onSelect(date.plusDays(1)) }, Alignment.Center) {
                KagamiGlyphIcon(KagamiGlyph.CHEVRON_RIGHT, if (date < today) colors.ink else colors.faint,
                    contentDescription = "Следующий день")
            }
        }
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            dates.forEachIndexed { index, day ->
                val selected = day == date
                val value = values[index]
                val duration = value?.let { TelemetryFormatters.formatDuration(it) } ?: "нет данных"
                Column(
                    Modifier.weight(1f).selectable(selected, role = Role.RadioButton) { onSelect(day) }
                        .semantics { contentDescription = day.format(shortDate) + ", " + duration }
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (expanded) {
                        val stamp = value?.let { "%d:%02d".format(it / 3600000, it / 60000 % 60) } ?: "—"
                        Text(stamp, color = if (selected) colors.accent else colors.muted,
                            fontSize = 11.sp, maxLines = 1)
                        Box(Modifier.height(88.dp).width(20.dp), contentAlignment = Alignment.BottomCenter) {
                            if (value != null) {
                                Box(Modifier.fillMaxWidth().height((86f * value / max).coerceAtLeast(2f).dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(if (selected) colors.accent else colors.muted))
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    Text(weekdays[day.dayOfWeek.value - 1], color = colors.muted, fontSize = 12.sp)
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.sizeIn(minWidth = 34.dp, minHeight = 34.dp).clip(CircleShape)
                        .then(if (selected) Modifier.background(colors.accent) else Modifier),
                        contentAlignment = Alignment.Center) {
                        Text(day.dayOfMonth.toString(), color = if (selected) colors.background else colors.ink,
                            style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        if (expanded) {
            val mean = weekMean(values)
            val count = values.count { it != null }
            Text(
                if (mean == null) "За эти дни нет данных"
                else "В среднем за день " + TelemetryFormatters.formatDuration(mean) + " · дней с данными $count из 7",
                color = colors.ink, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button) { expanded = !expanded },
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
        ) {
            Text(if (expanded) "Свернуть график" else "Сравнить 7 дней", color = colors.accent,
                style = MaterialTheme.typography.bodyMedium)
            KagamiGlyphIcon(if (expanded) KagamiGlyph.CLOSE else KagamiGlyph.RHYTHM, colors.accent)
        }
    }
    if (calendar) {
        PeriodCalendar(date, 1, today, onDismiss = { calendar = false }) {
            calendar = false
            onSelect(it)
        }
    }
}
