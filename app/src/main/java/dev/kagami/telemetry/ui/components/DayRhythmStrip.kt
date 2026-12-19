package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.data.repo.HourRhythmBucket
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded
import java.time.LocalTime
import java.util.Locale

/**
 * Interactive 24-hour mirror of the day's rhythm (00 -> 24).
 * Tapping any bar inspects that hour inline.
 */
@Composable
fun DayRhythmStrip(
    buckets: List<HourRhythmBucket>,
    isToday: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    val safeBuckets = if (buckets.size == 24) buckets else List(24) { HourRhythmBucket(it, 0L, 0, 0, 0) }
    val currentHour = remember(isToday) { if (isToday) LocalTime.now().hour else 23 }
    var selectedHour by remember(buckets) { mutableIntStateOf(-1) }

    val peakBucket = safeBuckets.maxByOrNull { it.activeMs }
    val scaleMaxMs = (peakBucket?.activeMs ?: 0L).coerceAtLeast(30L * 60_000L)

    KagamiWell(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "ритм суток",
                style = MaterialTheme.typography.titleSmall,
                color = colors.ink
            )
            val inspected = safeBuckets.getOrNull(selectedHour)
            val caption = when {
                inspected != null -> {
                    val hStart = String.format(Locale.US, "%02d:00", inspected.hour)
                    val hEnd = String.format(Locale.US, "%02d:00", (inspected.hour + 1) % 24)
                    val parts = buildList {
                        add("${inspected.activeMinutes} м")
                        if (inspected.unlocks > 0) add("${inspected.unlocks} разбл.")
                        if (inspected.steps > 0) add("${inspected.steps} шаг.")
                    }
                    "$hStart–$hEnd · ${parts.joinToString(" · ")}"
                }
                peakBucket != null && peakBucket.activeMs > 0L -> {
                    val peakLabel = String.format(Locale.US, "%02d:00", peakBucket.hour)
                    "пик $peakLabel · ${peakBucket.activeMinutes} м"
                }
                else -> "00–24 · коснитесь часа"
            }
            Text(
                text = caption,
                style = MaterialTheme.typography.labelMedium,
                color = if (inspected != null) colors.accent else colors.muted
            )
        }

        Spacer(Modifier.height(KagamiSpace.lg))

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(82.dp)
                .pointerInput(safeBuckets) {
                    detectTapGestures { offset ->
                        val step = size.width / 24f
                        if (step > 0f) {
                            val tapped = (offset.x / step).toInt().coerceIn(0, 23)
                            selectedHour = if (selectedHour == tapped) -1 else tapped
                        }
                    }
                }
        ) {
            val w = size.width
            val h = size.height
            val baselineY = h - 4.dp.toPx()
            val maxBarH = baselineY - 8.dp.toPx()
            val cellW = w / 24f
            val barW = (cellW * 0.56f).coerceAtLeast(3.dp.toPx())
            val radius = if (rounded) CornerRadius(barW * 0.42f) else CornerRadius.Zero

            drawLine(
                color = colors.line.copy(alpha = 0.45f),
                start = Offset(0f, baselineY - maxBarH * 0.5f),
                end = Offset(w, baselineY - maxBarH * 0.5f),
                strokeWidth = 1.dp.toPx()
            )
            drawLine(
                color = colors.line.copy(alpha = 0.7f),
                start = Offset(0f, baselineY),
                end = Offset(w, baselineY),
                strokeWidth = 1.dp.toPx()
            )

            safeBuckets.forEach { bucket ->
                val x = bucket.hour * cellW + (cellW - barW) * 0.5f
                val isFuture = isToday && bucket.hour > currentHour
                val isCurrent = isToday && bucket.hour == currentHour
                val isSelected = bucket.hour == selectedHour

                val fraction = (bucket.activeMs.toFloat() / scaleMaxMs.toFloat()).coerceIn(0f, 1f)
                val minStub = if (bucket.activeMs > 0L || bucket.unlocks > 0) 6.dp.toPx() else 2.5.dp.toPx()
                val barH = if (fraction > 0f) (fraction * maxBarH).coerceAtLeast(minStub) else minStub

                val barColor = when {
                    isSelected -> colors.ink
                    isFuture -> colors.line.copy(alpha = 0.32f)
                    bucket.activeMs > 0L -> if (isCurrent) colors.accent else colors.accent.copy(alpha = 0.80f)
                    bucket.unlocks > 0 -> colors.muted.copy(alpha = 0.55f)
                    else -> colors.line.copy(alpha = 0.65f)
                }

                drawRoundRect(
                    color = barColor,
                    topLeft = Offset(x, baselineY - barH),
                    size = Size(barW, barH),
                    cornerRadius = radius
                )

                if (isCurrent) {
                    drawCircle(
                        color = colors.accent,
                        radius = 2.dp.toPx(),
                        center = Offset(x + barW * 0.5f, h - 1.dp.toPx())
                    )
                }
            }
        }

        Spacer(Modifier.height(KagamiSpace.sm))

        Row(
            modifier = Modifier.fillMaxWidth(),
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
    }
}
