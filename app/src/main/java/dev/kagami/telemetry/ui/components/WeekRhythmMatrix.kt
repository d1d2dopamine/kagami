package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.collector.WeekDayRhythm
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val SHORT_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM", Locale("ru"))

private const val HOUR_MS_FLOAT = 60f * 60_000f

private fun DayOfWeek.shortRu(): String = when (this) {
    DayOfWeek.MONDAY -> "пн"
    DayOfWeek.TUESDAY -> "вт"
    DayOfWeek.WEDNESDAY -> "ср"
    DayOfWeek.THURSDAY -> "чт"
    DayOfWeek.FRIDAY -> "пт"
    DayOfWeek.SATURDAY -> "сб"
    DayOfWeek.SUNDAY -> "вс"
}

/**
 * 7-day 24-hour rhythm matrix combining overnight sleep bands and hourly screen activity.
 * Tapping a row inspects that day inline and reveals a shortcut to open it.
 */
@Composable
fun WeekRhythmMatrix(
    days: List<WeekDayRhythm>,
    onSelectDate: (LocalDate) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    val zoneId = remember { ZoneId.systemDefault() }
    val today = remember { LocalDate.now(zoneId) }
    var selectedDate by remember(days) { mutableStateOf<LocalDate?>(null) }

    val inspected = remember(days, selectedDate) {
        selectedDate?.let { target -> days.firstOrNull { it.date == target } }
    }

    KagamiWell(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "ритм недели",
                style = MaterialTheme.typography.titleSmall,
                color = colors.ink
            )

            if (inspected != null) {
                val shortDate = remember(inspected.date) {
                    inspected.date.format(SHORT_DATE_FORMATTER)
                }
                val sleepMs = inspected.sleepDurationMs
                val caption = buildString {
                    append(shortDate)
                    append(" · ")
                    append(TelemetryFormatters.formatDurationCompact(inspected.screenTimeMs))
                    if (sleepMs != null) {
                        append(" · сон ")
                        append(TelemetryFormatters.formatDurationCompact(sleepMs))
                    }
                }
                Row(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(start = KagamiSpace.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                ) {
                    Text(
                        text = caption,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Row(
                        modifier = Modifier
                            .clip(if (rounded) RoundedCornerShape(4.dp) else RoundedCornerShape(0.dp))
                            .clickable { onSelectDate(inspected.date) }
                            .padding(horizontal = KagamiSpace.xs, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "открыть",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.ink,
                            maxLines = 1,
                            softWrap = false
                        )
                        KagamiGlyphIcon(
                            glyph = KagamiGlyph.ARROW_RIGHT,
                            color = colors.accent,
                            size = 12.dp
                        )
                    }
                }
            } else {
                Text(
                    text = "7 дн. · коснитесь дня",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.muted
                )
            }
        }

        Spacer(Modifier.height(KagamiSpace.md))

        val rowShape = if (rounded) RoundedCornerShape(4.dp) else RoundedCornerShape(0.dp)
        val trackShape = if (rounded) RoundedCornerShape(2.dp) else RoundedCornerShape(0.dp)

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.xs)
        ) {
            days.forEach { day ->
                val isSelected = day.date == selectedDate
                val isToday = day.date == today
                val dayStartMs = remember(day.date, zoneId) {
                    day.date.atStartOfDay(zoneId).toInstant().toEpochMilli()
                }
                val dayEndMs = remember(day.date, zoneId) {
                    day.date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(rowShape)
                        .clickable {
                            selectedDate = if (isSelected) null else day.date
                        }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
                ) {
                    Text(
                        text = day.date.dayOfWeek.shortRu(),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = PlexMonoFamily),
                        color = when {
                            isSelected -> colors.ink
                            isToday -> colors.accent
                            else -> colors.muted
                        },
                        maxLines = 1,
                        modifier = Modifier.width(26.dp)
                    )

                    Canvas(
                        modifier = Modifier
                            .weight(1f)
                            .height(20.dp)
                            .clip(trackShape)
                    ) {
                        val w = size.width
                        val h = size.height
                        val cellCorner = if (rounded) CornerRadius(2.dp.toPx()) else CornerRadius.Zero

                        // 1. Subtle background track
                        drawRoundRect(
                            color = colors.background.copy(alpha = 0.55f),
                            topLeft = Offset.Zero,
                            size = Size(w, h),
                            cornerRadius = cellCorner
                        )

                        // 2. Sleep band clamped to this day's [00:00..24:00) window
                        val sleepStart = day.sleepStartMs
                        val sleepEnd = day.sleepEndMs
                        if (sleepStart != null && sleepEnd != null && sleepEnd > sleepStart) {
                            val clampedStart = sleepStart.coerceIn(dayStartMs, dayEndMs)
                            val clampedEnd = sleepEnd.coerceIn(dayStartMs, dayEndMs)
                            if (clampedEnd > clampedStart) {
                                val spanMs = (dayEndMs - dayStartMs).coerceAtLeast(1L).toFloat()
                                val startFrac = ((clampedStart - dayStartMs).toFloat() / spanMs).coerceIn(0f, 1f)
                                val endFrac = ((clampedEnd - dayStartMs).toFloat() / spanMs).coerceIn(0f, 1f)
                                val bandLeft = startFrac * w
                                val bandWidth = ((endFrac - startFrac) * w).coerceAtLeast(0f)

                                if (bandWidth > 0f) {
                                    drawRect(
                                        color = colors.muted.copy(alpha = 0.24f),
                                        topLeft = Offset(bandLeft, 0f),
                                        size = Size(bandWidth, h)
                                    )
                                    val hairlinePx = 1.dp.toPx()
                                    val hairlineColor = colors.muted.copy(alpha = 0.45f)
                                    drawLine(
                                        color = hairlineColor,
                                        start = Offset(bandLeft, hairlinePx * 0.5f),
                                        end = Offset(bandLeft + bandWidth, hairlinePx * 0.5f),
                                        strokeWidth = hairlinePx
                                    )
                                    drawLine(
                                        color = hairlineColor,
                                        start = Offset(bandLeft, h - hairlinePx * 0.5f),
                                        end = Offset(bandLeft + bandWidth, h - hairlinePx * 0.5f),
                                        strokeWidth = hairlinePx
                                    )
                                }
                            }
                        }

                        // 3. 24 hourly activity cells
                        val cellW = w / 24f
                        val cellGap = (cellW * 0.14f).coerceAtMost(1.5.dp.toPx())
                        val barW = (cellW - cellGap).coerceAtLeast(1.dp.toPx())
                        val topInset = 2.dp.toPx()
                        val barH = (h - topInset * 2f).coerceAtLeast(1f)
                        val baseColor = if (isSelected) colors.ink else colors.accent

                        for (hour in 0 until 24) {
                            val activeMs = day.hourlyActiveMs.getOrElse(hour) { 0L }
                            if (activeMs > 0L) {
                                val fraction = (activeMs.toFloat() / HOUR_MS_FLOAT).coerceIn(0.15f, 1f)
                                val alpha = 0.28f + 0.72f * fraction
                                val x = hour * cellW + cellGap * 0.5f
                                drawRoundRect(
                                    color = baseColor.copy(alpha = alpha),
                                    topLeft = Offset(x, topInset),
                                    size = Size(barW, barH),
                                    cornerRadius = cellCorner
                                )
                            }
                        }

                        // 4. Subtle vertical tick hairlines at 06, 12, 18
                        val tickColor = colors.line.copy(alpha = 0.35f)
                        val tickStroke = 1.dp.toPx()
                        listOf(6, 12, 18).forEach { hour ->
                            val tickX = (hour / 24f) * w
                            drawLine(
                                color = tickColor,
                                start = Offset(tickX, 0f),
                                end = Offset(tickX, h),
                                strokeWidth = tickStroke
                            )
                        }
                    }

                    Text(
                        text = if (day.screenTimeMs > 0L) {
                            TelemetryFormatters.formatDurationCompact(day.screenTimeMs)
                        } else {
                            "—"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = PlexMonoFamily),
                        color = when {
                            isSelected -> colors.ink
                            day.screenTimeMs > 0L -> colors.muted
                            else -> colors.faint
                        },
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        modifier = Modifier.width(44.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(KagamiSpace.sm))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 34.dp, end = 52.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("00", "06", "12", "18", "24").forEach { tick ->
                Text(
                    text = tick,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.faint
                )
            }
        }

        Spacer(Modifier.height(KagamiSpace.sm))

        val swatchShape = if (rounded) RoundedCornerShape(2.dp) else RoundedCornerShape(0.dp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RhythmLegendItem(
                color = colors.accent,
                label = "экран",
                shape = swatchShape,
                textColor = colors.muted
            )
            RhythmLegendItem(
                color = colors.muted.copy(alpha = 0.30f),
                label = "сон",
                shape = swatchShape,
                textColor = colors.muted
            )
        }
    }
}

@Composable
private fun RhythmLegendItem(
    color: Color,
    label: String,
    shape: Shape,
    textColor: Color
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KagamiSpace.xs)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(shape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = textColor
        )
    }
}
