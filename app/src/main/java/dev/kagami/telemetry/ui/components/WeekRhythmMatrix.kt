package dev.kagami.telemetry.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kagami.telemetry.collector.WeekDayRhythm
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import dev.kagami.telemetry.ui.theme.kagamiCompactShape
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
 * Interactive 7-day rhythm visual centerpiece for Profile:
 * - "дни" mode: animated vertical day-by-day columns with a dashed weekly average reference line
 *   and individual sleep-duration bars underneath.
 * - "часы" mode: dense 7x24 circadian heatmap showing sleep bands and active hours.
 * - Fixed-height inline day inspector at the bottom (zero layout shift on tap).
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
    var heatmapMode by rememberSaveable { mutableStateOf(false) }

    val defaultFocus = remember(days, today) {
        days.firstOrNull { it.date == today && it.screenTimeMs > 0L }?.date
            ?: days.maxByOrNull { it.screenTimeMs }?.date
            ?: days.lastOrNull()?.date
    }
    var selectedDate by remember(days) { mutableStateOf(defaultFocus) }
    val inspected = remember(days, selectedDate, defaultFocus) {
        val target = selectedDate ?: defaultFocus
        days.firstOrNull { it.date == target }
    }

    val activeDays = remember(days) { days.filter { it.screenTimeMs > 0L } }
    val avgScreenMs = remember(activeDays) {
        if (activeDays.isEmpty()) 0L else activeDays.sumOf { it.screenTimeMs } / activeDays.size
    }
    val maxDayMs = remember(days) {
        maxOf(days.maxOfOrNull { it.screenTimeMs } ?: 0L, 60L * 60_000L)
    }

    KagamiMirrorCard(modifier = modifier) {
        // Header + view switcher
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Ритм недели",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.ink,
                    maxLines = 1,
                    softWrap = false
                )
                if (avgScreenMs > 0L) {
                    Text(
                        text = "в среднем ${TelemetryFormatters.formatDurationCompact(avgScreenMs)} в день",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = PlexMonoFamily,
                            fontFeatureSettings = "tnum"
                        ),
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                KagamiPill(
                    label = "дни",
                    selected = !heatmapMode,
                    onClick = { heatmapMode = false }
                )
                KagamiPill(
                    label = "часы",
                    selected = heatmapMode,
                    onClick = { heatmapMode = true }
                )
            }
        }

        Spacer(Modifier.height(KagamiSpace.md))

        if (days.isEmpty()) {
            Text(
                text = "пока нет данных за неделю",
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted,
                modifier = Modifier.padding(vertical = KagamiSpace.sm)
            )
        } else if (!heatmapMode) {
            // Mode 1: Expressive 7-day animated column chart + sleep baseline dots
            WeekColumnsChart(
                days = days,
                today = today,
                selectedDate = inspected?.date,
                avgScreenMs = avgScreenMs,
                maxDayMs = maxDayMs,
                onPickDate = { selectedDate = it }
            )
        } else {
            // Mode 2: 7x24 circadian heatmap
            WeekHourlyHeatmap(
                days = days,
                today = today,
                selectedDate = inspected?.date,
                zoneId = zoneId,
                rounded = rounded,
                onPickDate = { selectedDate = it }
            )
        }

        if (inspected != null) {
            Spacer(Modifier.height(KagamiSpace.md))
            KagamiHairline()
            Spacer(Modifier.height(KagamiSpace.sm))

            // Fixed-height day inspector
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    val dateLabel = remember(inspected.date, today) {
                        when (inspected.date) {
                            today -> "сегодня · ${inspected.date.format(SHORT_DATE_FORMATTER)}"
                            today.minusDays(1) -> "вчера · ${inspected.date.format(SHORT_DATE_FORMATTER)}"
                            else -> "${inspected.date.dayOfWeek.shortRu()} · ${inspected.date.format(SHORT_DATE_FORMATTER)}"
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = dateLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.ink,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            text = TelemetryFormatters.formatDurationCompact(inspected.screenTimeMs),
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontFamily = PlexMonoFamily,
                                fontFeatureSettings = "tnum"
                            ),
                            color = colors.accent,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    val subBits = buildList {
                        inspected.sleepDurationMs?.let { add("сон ${TelemetryFormatters.formatDurationCompact(it)}") }
                        if (inspected.steps > 0) add("${TelemetryFormatters.formatCount(inspected.steps)} шагов")
                        if (inspected.unlocks > 0) add(TelemetryFormatters.formatEntriesRu(inspected.unlocks))
                    }
                    Text(
                        text = if (subBits.isEmpty()) "спокойный день без записей" else subBits.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = PlexMonoFamily,
                            fontFeatureSettings = "tnum"
                        ),
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.width(KagamiSpace.sm))

                Row(
                    modifier = Modifier
                        .clip(kagamiCompactShape())
                        .background(colors.background.copy(alpha = 0.65f))
                        .kagamiTactileClick(pressedScale = 0.94f) { onSelectDate(inspected.date) }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Открыть",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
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
        }
    }
}

@Composable
private fun WeekColumnsChart(
    days: List<WeekDayRhythm>,
    today: LocalDate,
    selectedDate: LocalDate?,
    avgScreenMs: Long,
    maxDayMs: Long,
    onPickDate: (LocalDate) -> Unit
) {
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    val avgFrac = (avgScreenMs.toFloat() / maxDayMs.toFloat()).coerceIn(0f, 1f)

    Box(modifier = Modifier.fillMaxWidth()) {
        // Subtle dashed average reference line behind columns
        if (avgScreenMs > 0L) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
            ) {
                val y = (size.height * (1f - avgFrac)).coerceIn(8.dp.toPx(), size.height - 8.dp.toPx())
                drawLine(
                    color = colors.line.copy(alpha = 0.65f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            days.forEach { day ->
                val isSelected = day.date == selectedDate
                val isToday = day.date == today
                val targetFrac = if (day.screenTimeMs > 0L) {
                    (day.screenTimeMs.toFloat() / maxDayMs.toFloat()).coerceIn(0.08f, 1f)
                } else 0.04f
                val animFrac by animateFloatAsState(
                    targetValue = targetFrac,
                    animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
                    label = "week-bar-${day.date}"
                )
                val barShape = if (rounded) RoundedCornerShape(6.dp) else RoundedCornerShape(0.dp)
                val sleepFrac = ((day.sleepDurationMs ?: 0L).toFloat() / (9f * 3_600_000f)).coerceIn(0f, 1f)

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(kagamiCompactShape())
                        .kagamiTactileClick(pressedScale = 0.94f) { onPickDate(day.date) }
                        .padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    // Column stage
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(104.dp),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.72f)
                                .height((104f * animFrac).dp)
                                .clip(barShape)
                                .background(
                                    when {
                                        day.screenTimeMs <= 0L -> colors.line.copy(alpha = 0.25f)
                                        isSelected -> colors.accent
                                        isToday -> colors.ink.copy(alpha = 0.80f)
                                        else -> colors.ink.copy(alpha = 0.34f)
                                    }
                                )
                        )
                    }

                    // Quiet sleep duration bar under each day
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.72f)
                            .height(3.dp)
                            .clip(kagamiCompactShape())
                            .background(colors.line.copy(alpha = 0.20f))
                    ) {
                        if (sleepFrac > 0.05f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(sleepFrac)
                                    .height(3.dp)
                                    .clip(kagamiCompactShape())
                                    .background(if (isSelected) colors.ok else colors.muted.copy(alpha = 0.6f))
                            )
                        }
                    }

                    // Day label + active dot
                    Text(
                        text = day.date.dayOfWeek.shortRu(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            fontFamily = PlexMonoFamily,
                            fontWeight = if (isSelected || isToday) FontWeight.SemiBold else FontWeight.Normal
                        ),
                        color = when {
                            isSelected -> colors.accent
                            isToday -> colors.ink
                            else -> colors.muted
                        },
                        maxLines = 1,
                        softWrap = false
                    )
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .clip(if (rounded) CircleShape else RoundedCornerShape(0.dp))
                            .background(if (isToday) colors.accent else colors.background.copy(alpha = 0f))
                    )
                }
            }
        }
    }
}

@Composable
private fun WeekHourlyHeatmap(
    days: List<WeekDayRhythm>,
    today: LocalDate,
    selectedDate: LocalDate?,
    zoneId: ZoneId,
    rounded: Boolean,
    onPickDate: (LocalDate) -> Unit
) {
    val colors = LocalKagamiColors.current
    val rowShape = if (rounded) RoundedCornerShape(4.dp) else RoundedCornerShape(0.dp)
    val trackShape = if (rounded) RoundedCornerShape(3.dp) else RoundedCornerShape(0.dp)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp)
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
                    .clickable { onPickDate(day.date) }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
            ) {
                Text(
                    text = day.date.dayOfWeek.shortRu(),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = PlexMonoFamily),
                    color = when {
                        isSelected -> colors.accent
                        isToday -> colors.ink
                        else -> colors.muted
                    },
                    maxLines = 1,
                    modifier = Modifier.width(24.dp)
                )

                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .height(18.dp)
                        .clip(trackShape)
                ) {
                    val w = size.width
                    val h = size.height
                    val cellCorner = if (rounded) CornerRadius(2.dp.toPx()) else CornerRadius.Zero

                    drawRoundRect(
                        color = colors.background.copy(alpha = 0.55f),
                        topLeft = Offset.Zero,
                        size = Size(w, h),
                        cornerRadius = cellCorner
                    )

                    val sleepStart = day.sleepStartMs
                    val sleepEnd = day.sleepEndMs
                    if (sleepStart != null && sleepEnd != null && sleepEnd > sleepStart) {
                        val cStart = sleepStart.coerceIn(dayStartMs, dayEndMs)
                        val cEnd = sleepEnd.coerceIn(dayStartMs, dayEndMs)
                        if (cEnd > cStart) {
                            val span = (dayEndMs - dayStartMs).coerceAtLeast(1L).toFloat()
                            val left = ((cStart - dayStartMs) / span).coerceIn(0f, 1f) * w
                            val bw = (((cEnd - cStart) / span).coerceIn(0f, 1f) * w)
                            drawRect(
                                color = colors.ok.copy(alpha = 0.16f),
                                topLeft = Offset(left, 0f),
                                size = Size(bw, h)
                            )
                        }
                    }

                    val cellW = w / 24f
                    val gap = 1.5.dp.toPx()
                    val padY = 2.dp.toPx()
                    for (hour in 0 until 24) {
                        val ms = day.hourlyActiveMs.getOrElse(hour) { 0L }
                        if (ms < 60_000L) continue
                        val intensity = (ms / HOUR_MS_FLOAT).coerceIn(0.18f, 1f)
                        val x = hour * cellW + gap * 0.5f
                        val cw = (cellW - gap).coerceAtLeast(1.5f)
                        val fill = if (isSelected) {
                            colors.accent.copy(alpha = 0.35f + 0.65f * intensity)
                        } else {
                            colors.ink.copy(alpha = 0.22f + 0.68f * intensity)
                        }
                        drawRoundRect(
                            color = fill,
                            topLeft = Offset(x, padY),
                            size = Size(cw, (h - padY * 2f).coerceAtLeast(2f)),
                            cornerRadius = cellCorner
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 32.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("00", "06", "12", "18", "24").forEach { tick ->
                Text(
                    text = tick,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontFamily = PlexMonoFamily
                    ),
                    color = colors.faint,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}
