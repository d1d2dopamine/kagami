package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.data.repo.HourRhythmBucket
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import java.time.LocalTime
import java.util.Locale

/**
 * Interactive, scrubbable 24-hour mirror of the day's rhythm (00 -> 24).
 *
 * - Keeps user's selected hour stable across live updates (keyed by [dateKey], never by [buckets]).
 * - Supports both tap and horizontal scrub across hours.
 * - Renders a fixed-height inline inspector showing the hour's top apps, track + cover art,
 *   steps, unlocks, and sleep window — zero layout shifts on tap or live updates.
 */
@Composable
fun DayRhythmStrip(
    buckets: List<HourRhythmBucket>,
    isToday: Boolean,
    dateKey: String = "",
    pcHourlyMs: List<Long> = emptyList(),
    overlapHourlyMs: List<Long> = emptyList(),
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    val safeBuckets = remember(buckets) {
        if (buckets.size == 24) buckets else List(24) { HourRhythmBucket(it, 0L, 0, 0, 0) }
    }
    val currentHour = remember(isToday) { if (isToday) LocalTime.now().hour else 23 }
    var selectedHour by rememberSaveable(dateKey) { mutableIntStateOf(-1) }

    val peakBucket = remember(safeBuckets, pcHourlyMs) {
        safeBuckets.maxByOrNull { it.activeMs + (pcHourlyMs.getOrElse(it.hour) { 0L }) }
            ?.takeIf { it.activeMs > 0L || pcHourlyMs.getOrElse(it.hour) { 0L } > 0L }
    }
    val scaleMaxMs = remember(safeBuckets, pcHourlyMs) {
        safeBuckets.maxOfOrNull { maxOf(it.activeMs, pcHourlyMs.getOrElse(it.hour) { 0L }) }
            ?.coerceAtLeast(30L * 60_000L) ?: (30L * 60_000L)
    }
    val inspected = safeBuckets.getOrNull(selectedHour) ?: peakBucket

    KagamiMirrorCard(modifier = modifier) {
        // Stable single-line header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "ритм суток",
                style = MaterialTheme.typography.titleSmall,
                color = colors.ink,
                maxLines = 1,
                softWrap = false
            )
            val headerCaption = if (inspected != null) {
                val hStart = String.format(Locale.US, "%02d:00", inspected.hour)
                val hEnd = String.format(Locale.US, "%02d:00", (inspected.hour + 1) % 24)
                val prefix = if (selectedHour < 0) "пик · " else ""
                "$prefix$hStart–$hEnd"
            } else {
                "00–24"
            }
            Text(
                text = headerCaption,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = PlexMonoFamily,
                    fontFeatureSettings = "tnum"
                ),
                color = if (selectedHour >= 0) colors.accent else colors.muted,
                maxLines = 1,
                softWrap = false
            )
        }

        Spacer(Modifier.height(KagamiSpace.md))

        // Scrubbable 24-hour bars + subtle sleep band + media activity underline
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(78.dp)
                .pointerInput(dateKey) {
                    detectTapGestures { offset ->
                        val step = size.width / 24f
                        if (step > 0f) {
                            val tapped = (offset.x / step).toInt().coerceIn(0, 23)
                            selectedHour = if (selectedHour == tapped) -1 else tapped
                        }
                    }
                }
                .pointerInput(dateKey) {
                    detectHorizontalDragGestures { change, _ ->
                        val step = size.width / 24f
                        if (step > 0f) {
                            selectedHour = (change.position.x / step).toInt().coerceIn(0, 23)
                        }
                    }
                }
        ) {
            val w = size.width
            val h = size.height
            val baselineY = h - 7.dp.toPx()
            val maxBarH = baselineY - 6.dp.toPx()
            val cellW = w / 24f
            val barW = (cellW * 0.56f).coerceAtLeast(3.dp.toPx())
            val radius = if (rounded) CornerRadius(barW * 0.42f) else CornerRadius.Zero

            drawLine(
                color = colors.line.copy(alpha = 0.42f),
                start = Offset(0f, baselineY - maxBarH * 0.5f),
                end = Offset(w, baselineY - maxBarH * 0.5f),
                strokeWidth = 1.dp.toPx()
            )
            drawLine(
                color = colors.line.copy(alpha = 0.72f),
                start = Offset(0f, baselineY),
                end = Offset(w, baselineY),
                strokeWidth = 1.dp.toPx()
            )

            safeBuckets.forEach { bucket ->
                val x = bucket.hour * cellW + (cellW - barW) * 0.5f
                val isFuture = isToday && bucket.hour > currentHour
                val isCurrent = isToday && bucket.hour == currentHour
                val isSelected = inspected?.hour == bucket.hour

                // Subtle sleep window backdrop
                if (bucket.inSleepWindow) {
                    drawRoundRect(
                        color = colors.accent.copy(alpha = 0.10f),
                        topLeft = Offset(bucket.hour * cellW + 1.dp.toPx(), 2.dp.toPx()),
                        size = Size((cellW - 2.dp.toPx()).coerceAtLeast(1f), baselineY - 2.dp.toPx()),
                        cornerRadius = if (rounded) CornerRadius(3.dp.toPx()) else CornerRadius.Zero
                    )
                }

                // Subtle PC activity background column when PC LAN cache is present
                val pcMs = pcHourlyMs.getOrElse(bucket.hour) { 0L }
                if (pcMs > 0L) {
                    val pcFrac = (pcMs.toFloat() / scaleMaxMs.toFloat()).coerceIn(0f, 1f)
                    val pcBarH = (pcFrac * maxBarH).coerceAtLeast(4.dp.toPx())
                    drawRoundRect(
                        color = if (isSelected) colors.ink.copy(alpha = 0.32f) else colors.ink.copy(alpha = 0.18f),
                        topLeft = Offset(bucket.hour * cellW + cellW * 0.12f, baselineY - pcBarH),
                        size = Size(cellW * 0.76f, pcBarH),
                        cornerRadius = radius
                    )
                }

                val fraction = (bucket.activeMs.toFloat() / scaleMaxMs.toFloat()).coerceIn(0f, 1f)
                val minStub = if (bucket.activeMs > 0L || bucket.unlocks > 0) 5.dp.toPx() else 2.dp.toPx()
                val barH = if (fraction > 0f) (fraction * maxBarH).coerceAtLeast(minStub) else minStub

                val barColor = when {
                    isSelected -> colors.ink
                    isFuture -> colors.line.copy(alpha = 0.28f)
                    bucket.activeMs > 0L -> if (isCurrent) colors.accent else colors.accent.copy(alpha = 0.78f)
                    bucket.unlocks > 0 -> colors.muted.copy(alpha = 0.52f)
                    else -> colors.line.copy(alpha = 0.62f)
                }

                drawRoundRect(
                    color = barColor,
                    topLeft = Offset(x, baselineY - barH),
                    size = Size(barW, barH),
                    cornerRadius = radius
                )

                // Tiny indicator dot under bar when music played or PC+Phone overlapped
                val overlapMs = overlapHourlyMs.getOrElse(bucket.hour) { 0L }
                if (overlapMs >= 60_000L) {
                    drawCircle(
                        color = colors.ink,
                        radius = 2.dp.toPx(),
                        center = Offset(x + barW * 0.5f, h - 2.dp.toPx())
                    )
                } else if (bucket.mediaMs >= 60_000L) {
                    drawCircle(
                        color = if (isSelected) colors.ink else colors.accent.copy(alpha = 0.85f),
                        radius = 1.8.dp.toPx(),
                        center = Offset(x + barW * 0.5f, h - 2.dp.toPx())
                    )
                } else if (isCurrent) {
                    drawCircle(
                        color = colors.muted,
                        radius = 1.6.dp.toPx(),
                        center = Offset(x + barW * 0.5f, h - 2.dp.toPx())
                    )
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("00", "06", "12", "18", "24").forEach { tick ->
                Text(
                    text = tick,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = colors.faint,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        Spacer(Modifier.height(KagamiSpace.sm))
        KagamiListDivider(verticalPadding = 0.dp)
        Spacer(Modifier.height(KagamiSpace.sm))

        // Fixed-height hour inspector (zero vertical jump on tap or live updates)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (inspected == null) {
                Text(
                    text = "коснитесь любого часа или проведите по шкале",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.faint,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                HourInspectorDetails(
                    bucket = inspected,
                    pcHourMs = pcHourlyMs.getOrElse(inspected.hour) { 0L },
                    overlapHourMs = overlapHourlyMs.getOrElse(inspected.hour) { 0L }
                )
            }
        }
    }
}

@Composable
private fun HourInspectorDetails(
    bucket: HourRhythmBucket,
    pcHourMs: Long = 0L,
    overlapHourMs: Long = 0L
) {
    val colors = LocalKagamiColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // Line 1: concise numeric summary
        val metrics = buildList {
            if (bucket.inSleepWindow && bucket.activeMs < 5L * 60_000L) {
                add("сон")
            }
            if (bucket.activeMs > 0L) {
                add("тел ${TelemetryFormatters.formatDurationCompact(bucket.activeMs)}")
            }
            if (pcHourMs >= 60_000L) {
                add("пк ${TelemetryFormatters.formatDurationCompact(pcHourMs)}")
            }
            if (overlapHourMs >= 60_000L) {
                add("вместе ${TelemetryFormatters.formatDurationCompact(overlapHourMs)}")
            }
            if (bucket.unlocks > 0) add(TelemetryFormatters.formatEntriesRu(bucket.unlocks))
            if (bucket.steps > 0) add("${TelemetryFormatters.formatCount(bucket.steps)} шагов")
            if (bucket.mediaMs >= 60_000L) {
                add("аудио ${TelemetryFormatters.formatDurationCompact(bucket.mediaMs)}")
            }
        }
        Text(
            text = if (metrics.isEmpty()) "тихий час" else metrics.joinToString(" · "),
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = PlexMonoFamily,
                fontFeatureSettings = "tnum"
            ),
            color = if (metrics.isEmpty()) colors.faint else colors.ink,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )

        // Line 2: top apps (with badge icons) OR top track (with cover art)
        val topApps = bucket.topApps
        val topTrack = bucket.topTrack
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KagamiSpace.sm)
        ) {
            when {
                topTrack != null && (topApps.isEmpty() || bucket.mediaMs >= bucket.activeMs) -> {
                    TrackCoverArt(
                        artist = topTrack.artist,
                        title = topTrack.title,
                        packageName = topTrack.pkgName,
                        size = 18.dp
                    )
                    val trackLabel = listOfNotNull(topTrack.artist, topTrack.title)
                        .joinToString(" — ")
                        .lowercase(Locale.getDefault())
                    Text(
                        text = trackLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                topApps.isNotEmpty() -> {
                    topApps.take(2).forEach { app ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.weight(1f, fill = false)
                        ) {
                            AppBadgeIcon(
                                pkgName = app.pkgName,
                                fallbackChar = app.label,
                                size = 14.dp
                            )
                            Text(
                                text = "${app.label} ${TelemetryFormatters.formatDurationCompact(app.durationMs)}",
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.muted,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (topTrack != null) {
                        Spacer(Modifier.width(2.dp))
                        TrackCoverArt(
                            artist = topTrack.artist,
                            title = topTrack.title,
                            packageName = topTrack.pkgName,
                            size = 16.dp
                        )
                    }
                }
                bucket.inSleepWindow -> {
                    KagamiGlyphIcon(
                        glyph = KagamiGlyph.MOON,
                        color = colors.accent,
                        size = 13.dp
                    )
                    Text(
                        text = "оценённое окно сна",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                else -> {
                    Text(
                        text = "без активности",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.faint,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}
