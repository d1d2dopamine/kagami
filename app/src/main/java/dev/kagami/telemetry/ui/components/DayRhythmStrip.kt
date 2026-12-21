package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.horizontalDrag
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.data.repo.HourRhythmBucket
import dev.kagami.telemetry.ui.home.ChronologyKind
import dev.kagami.telemetry.ui.home.DayChronologyItem
import dev.kagami.telemetry.ui.home.DayTimelineHour
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import dev.kagami.telemetry.ui.theme.kagamiCompactShape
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

/**
 * Real multi-track interactive 24-hour Day Timeline (`шкала`) + Chronological Day Story (`хронология`).
 *
 * - Distinct labeled horizontal tracks (сон, места, экран, музыка) with continuous rounded blocks.
 * - Unmistakable tactile vertical playhead + scrubber knob with single-gesture `awaitEachGesture`
 *   and `change.consume()` so horizontal scrubbing never fights the parent LazyColumn.
 * - Fixed-height live inspector card underneath showing exact app badge, track cover art, place,
 *   steps, unlocks, and notifications for the scrubbed hour (zero layout jumps).
 * - Built-in `[ шкала | хронология ]` mode switch for reading the day as a clean chronological feed.
 */
@Composable
fun DayTimelineCard(
    dateKey: String,
    hours: List<DayTimelineHour>,
    chronology: List<DayChronologyItem> = emptyList(),
    geoTrackingEnabled: Boolean = false,
    mediaTrackingEnabled: Boolean = true,
    recordingMode: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    val haptics = LocalHapticFeedback.current
    val safeHours = remember(hours) {
        if (hours.size == 24) hours else List(24) { DayTimelineHour(hour = it) }
    }
    var mode by rememberSaveable(dateKey) { mutableIntStateOf(0) } // 0 = шкала, 1 = хронология
    var selectedHour by rememberSaveable(dateKey) { mutableIntStateOf(-1) }
    var isScrubbing by remember { mutableStateOf(false) }
    var showAllChronology by rememberSaveable(dateKey) { mutableStateOf(false) }

    val peakHour = remember(safeHours) {
        safeHours.maxByOrNull { it.phoneMs + it.pcMs + (it.mediaMs / 2L) }
            ?.takeIf { it.phoneMs > 0L || it.pcMs > 0L || it.mediaMs > 0L || it.steps > 0 || it.isTrip || it.inSleepWindow }
    }
    val scaleMaxMs = remember(safeHours) {
        safeHours.maxOfOrNull { maxOf(it.phoneMs, it.pcMs) }
            ?.coerceAtLeast(30L * 60_000L) ?: (30L * 60_000L)
    }
    val inspected = safeHours.getOrNull(selectedHour) ?: peakHour

    val showPlacesTrack = remember(safeHours, geoTrackingEnabled) {
        geoTrackingEnabled || safeHours.any { it.placeLabel != null || it.isTrip }
    }
    val showMusicTrack = remember(safeHours, mediaTrackingEnabled) {
        mediaTrackingEnabled || safeHours.any { it.mediaMs >= 60_000L }
    }

    val tracks = remember(showPlacesTrack, showMusicTrack) {
        buildList {
            add(TimelineTrackSpec("сон", 18.dp, TimelineTrackKind.SLEEP))
            if (showPlacesTrack) {
                add(TimelineTrackSpec("места", 18.dp, TimelineTrackKind.PLACES))
            }
            add(TimelineTrackSpec("экран", 42.dp, TimelineTrackKind.SCREEN))
            if (showMusicTrack) {
                add(TimelineTrackSpec("музыка", 18.dp, TimelineTrackKind.MUSIC))
            }
        }
    }

    KagamiMirrorCard(modifier = modifier) {
        // Card Header: Title + clean segmented mode switch [ шкала | хронология ]
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "лента дня",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.ink,
                maxLines = 1,
                softWrap = false
            )
            TimelineModeSwitch(
                selectedIndex = mode,
                onSelect = { next ->
                    if (next != mode) {
                        mode = next
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                }
            )
        }

        Spacer(Modifier.height(KagamiSpace.md))

        if (mode == 0) {
            // === MODE 0: 4-TRACK INTERACTIVE SCRUBBABLE TIMELINE ===
            // Live time pill + active status readout (fixed height = 28.dp -> zero jump)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    val activeHourNum = inspected?.hour
                    val rangeLabel = if (activeHourNum != null) {
                        String.format(Locale.US, "%02d:00–%02d:00", activeHourNum, (activeHourNum + 1) % 24)
                    } else {
                        "00:00–24:00"
                    }
                    val pillActive = isScrubbing || selectedHour >= 0
                    Box(
                        modifier = Modifier
                            .clip(kagamiCompactShape())
                            .background(if (pillActive) colors.accent else colors.panelRaised)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = rangeLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = PlexMonoFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = if (pillActive) colors.background else colors.ink,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    val contextTag = inspected?.let { h ->
                        when {
                            h.isTrip -> "в пути"
                            h.placeLabel != null -> {
                                if (recordingMode && h.placeCategory != "home") "место" else h.placeLabel.lowercase(Locale.getDefault())
                            }
                            h.inSleepWindow && h.phoneMs < 5L * 60_000L -> "сон"
                            h.phoneMs > 0L || h.pcMs > 0L -> if (selectedHour >= 0) "выбран час" else "пик дня"
                            else -> "тихий час"
                        }
                    } ?: "проведите пальцем"
                    Text(
                        text = contextTag,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (pillActive) colors.ink else colors.muted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val rightStat = inspected?.let { h ->
                    when {
                        h.phoneMs >= 60_000L && h.pcMs >= 60_000L ->
                            "${TelemetryFormatters.formatDurationCompact(h.phoneMs)} · пк ${TelemetryFormatters.formatDurationCompact(h.pcMs)}"
                        h.phoneMs >= 60_000L -> TelemetryFormatters.formatDurationCompact(h.phoneMs)
                        h.pcMs >= 60_000L -> "пк ${TelemetryFormatters.formatDurationCompact(h.pcMs)}"
                        h.mediaMs >= 60_000L -> "♪ ${TelemetryFormatters.formatDurationCompact(h.mediaMs)}"
                        h.inSleepWindow -> "сон"
                        else -> "—"
                    }
                } ?: ""
                if (rightStat.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = rightStat,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = PlexMonoFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = colors.ink,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Spacer(Modifier.height(KagamiSpace.sm))

            // Multi-track canvas + left track labels column
            val labelColWidth = 48.dp
            val trackGap = 6.dp
            val topHandleSpace = 14.dp
            val totalCanvasHeight = remember(tracks) {
                topHandleSpace + tracks.fold(0.dp) { acc, t -> acc + t.height } + trackGap * (tracks.size - 1)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                // Left track labels aligned with each track lane
                Column(
                    modifier = Modifier
                        .width(labelColWidth)
                        .padding(top = topHandleSpace),
                    verticalArrangement = Arrangement.spacedBy(trackGap)
                ) {
                    tracks.forEach { track ->
                        Box(
                            modifier = Modifier.height(track.height),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = track.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.muted,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                Spacer(Modifier.width(6.dp))

                // Interactive multi-track Canvas with visible playhead + scrubber knob
                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .height(totalCanvasHeight)
                        .pointerInput(dateKey) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val w = size.width.toFloat()
                                if (w > 0f) {
                                    isScrubbing = true
                                    val h0 = (down.position.x / (w / 24f)).toInt().coerceIn(0, 23)
                                    if (h0 != selectedHour) {
                                        selectedHour = h0
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    down.consume()
                                    horizontalDrag(down.id) { change ->
                                        val hx = (change.position.x / (w / 24f)).toInt().coerceIn(0, 23)
                                        if (hx != selectedHour) {
                                            selectedHour = hx
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        change.consume()
                                    }
                                    isScrubbing = false
                                }
                            }
                        }
                ) {
                    val w = size.width
                    val cellW = w / 24f
                    val gapPx = trackGap.toPx()
                    val topPx = topHandleSpace.toPx()
                    val laneCorner = if (rounded) CornerRadius(6.dp.toPx()) else CornerRadius.Zero
                    val pillCorner = if (rounded) CornerRadius(4.dp.toPx()) else CornerRadius.Zero

                    // Subtle 6h vertical grid hairlines behind all tracks
                    for (tickHour in listOf(6, 12, 18)) {
                        val gx = tickHour * cellW
                        drawLine(
                            color = colors.line.copy(alpha = 0.28f),
                            start = Offset(gx, topPx),
                            end = Offset(gx, size.height),
                            strokeWidth = 1.dp.toPx()
                        )
                    }

                    var curY = topPx
                    tracks.forEach { track ->
                        val th = track.height.toPx()
                        // Recessed lane background
                        drawRoundRect(
                            color = colors.background.copy(alpha = 0.65f),
                            topLeft = Offset(0f, curY),
                            size = Size(w, th),
                            cornerRadius = laneCorner
                        )

                        when (track.kind) {
                            TimelineTrackKind.SLEEP -> {
                                // Merge contiguous sleep hours into smooth continuous pills
                                drawMergedHourRuns(
                                    hours = safeHours,
                                    predicate = { it.inSleepWindow },
                                    cellW = cellW,
                                    topY = curY + 2.dp.toPx(),
                                    height = th - 4.dp.toPx(),
                                    corner = pillCorner,
                                    color = colors.accent.copy(alpha = 0.34f),
                                    edgeColor = colors.accent.copy(alpha = 0.72f)
                                )
                            }

                            TimelineTrackKind.PLACES -> {
                                // Draw merged runs for home, away places, and trips
                                drawMergedPlaceRuns(
                                    hours = safeHours,
                                    cellW = cellW,
                                    topY = curY + 2.dp.toPx(),
                                    height = th - 4.dp.toPx(),
                                    corner = pillCorner,
                                    homeColor = colors.muted.copy(alpha = 0.28f),
                                    awayColor = colors.ok.copy(alpha = 0.72f),
                                    tripColor = colors.accent.copy(alpha = 0.85f)
                                )
                            }

                            TimelineTrackKind.SCREEN -> {
                                val padBottom = 3.dp.toPx()
                                val padTop = 4.dp.toPx()
                                val maxBarH = (th - padBottom - padTop).coerceAtLeast(10.dp.toPx())
                                val baseY = curY + th - padBottom
                                val barW = (cellW * 0.62f).coerceAtLeast(3.dp.toPx())
                                val barCorner = if (rounded) CornerRadius(barW * 0.35f) else CornerRadius.Zero

                                safeHours.forEach { hd ->
                                    val cellLeft = hd.hour * cellW
                                    val bx = cellLeft + (cellW - barW) * 0.5f
                                    val isSel = inspected?.hour == hd.hour

                                    if (hd.pcMs > 0L) {
                                        val pcFrac = (hd.pcMs.toFloat() / scaleMaxMs.toFloat()).coerceIn(0f, 1f)
                                        val pcH = (pcFrac * maxBarH).coerceAtLeast(4.dp.toPx())
                                        drawRoundRect(
                                            color = if (isSel) colors.ink.copy(alpha = 0.32f) else colors.ink.copy(alpha = 0.18f),
                                            topLeft = Offset(cellLeft + cellW * 0.10f, baseY - pcH),
                                            size = Size(cellW * 0.80f, pcH),
                                            cornerRadius = barCorner
                                        )
                                    }

                                    if (hd.phoneMs > 0L || hd.unlocks > 0) {
                                        val pFrac = (hd.phoneMs.toFloat() / scaleMaxMs.toFloat()).coerceIn(0f, 1f)
                                        val minStub = if (hd.phoneMs > 0L) 4.dp.toPx() else 2.5.dp.toPx()
                                        val pH = if (pFrac > 0f) (pFrac * maxBarH).coerceAtLeast(minStub) else minStub
                                        drawRoundRect(
                                            color = if (isSel) colors.ink else colors.accent.copy(alpha = 0.88f),
                                            topLeft = Offset(bx, baseY - pH),
                                            size = Size(barW, pH),
                                            cornerRadius = barCorner
                                        )
                                    }

                                    if (hd.overlapMs >= 60_000L) {
                                        drawRect(
                                            color = colors.ink,
                                            topLeft = Offset(bx, baseY - 3.dp.toPx()),
                                            size = Size(barW, 3.dp.toPx())
                                        )
                                    }
                                }
                            }

                            TimelineTrackKind.MUSIC -> {
                                // Full-height visible soundtrack pills proportional to played minutes
                                safeHours.forEach { hd ->
                                    if (hd.mediaMs >= 60_000L) {
                                        val frac = (hd.mediaMs.toFloat() / (45f * 60_000f)).coerceIn(0.32f, 1f)
                                        val isSel = inspected?.hour == hd.hour
                                        val cellLeft = hd.hour * cellW + 1.dp.toPx()
                                        val pillW = (cellW - 2.dp.toPx()).coerceAtLeast(2.dp.toPx())
                                        drawRoundRect(
                                            color = if (isSel) colors.ink else colors.accent.copy(alpha = 0.35f + 0.55f * frac),
                                            topLeft = Offset(cellLeft, curY + 2.dp.toPx()),
                                            size = Size(pillW, th - 4.dp.toPx()),
                                            cornerRadius = pillCorner
                                        )
                                    }
                                }
                            }
                        }
                        curY += th + gapPx
                    }

                    // Active Playhead + Top Scrubber Knob across ALL tracks
                    val activeH = inspected?.hour
                    if (activeH != null) {
                        val cx = activeH * cellW + cellW * 0.5f
                        val playheadColor = if (isScrubbing || selectedHour >= 0) colors.ink else colors.accent
                        // Soft column highlight across all tracks
                        drawRect(
                            color = playheadColor.copy(alpha = if (isScrubbing) 0.14f else 0.08f),
                            topLeft = Offset(activeH * cellW, topPx),
                            size = Size(cellW, size.height - topPx)
                        )
                        // Crisp vertical playhead needle
                        drawLine(
                            color = playheadColor.copy(alpha = if (isScrubbing) 0.95f else 0.72f),
                            start = Offset(cx, 8.dp.toPx()),
                            end = Offset(cx, size.height),
                            strokeWidth = if (isScrubbing) 2.dp.toPx() else 1.5.dp.toPx()
                        )
                        // Visible scrubber knob at top
                        drawCircle(
                            color = playheadColor,
                            radius = if (isScrubbing) 5.5.dp.toPx() else 4.dp.toPx(),
                            center = Offset(cx, 5.5.dp.toPx())
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))

            // Monospace axis ticks aligned with track lanes
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = labelColWidth + 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                listOf("00", "06", "12", "18", "24").forEach { tick ->
                    Text(
                        text = tick,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = PlexMonoFamily,
                            fontFeatureSettings = "tnum"
                        ),
                        color = colors.faint,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Spacer(Modifier.height(KagamiSpace.sm))

            // Rich Zero-Jump Hour Inspector Well (fixed 2 rows, real AppBadgeIcon + TrackCoverArt)
            TimelineHourInspectorWell(
                hour = inspected,
                recordingMode = recordingMode
            )
        } else {
            // === MODE 1: CHRONOLOGICAL DAY STORY ===
            DayChronologyFeed(
                items = chronology,
                recordingMode = recordingMode,
                expanded = showAllChronology,
                onToggleExpanded = { showAllChronology = !showAllChronology }
            )
        }
    }
}

private enum class TimelineTrackKind { SLEEP, PLACES, SCREEN, MUSIC }

private data class TimelineTrackSpec(
    val label: String,
    val height: androidx.compose.ui.unit.Dp,
    val kind: TimelineTrackKind
)

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawMergedHourRuns(
    hours: List<DayTimelineHour>,
    predicate: (DayTimelineHour) -> Boolean,
    cellW: Float,
    topY: Float,
    height: Float,
    corner: CornerRadius,
    color: Color,
    edgeColor: Color
) {
    var runStart = -1
    for (i in 0..24) {
        val active = i < 24 && predicate(hours[i])
        if (active && runStart < 0) {
            runStart = i
        } else if (!active && runStart >= 0) {
            val left = runStart * cellW + 1.dp.toPx()
            val width = ((i - runStart) * cellW - 2.dp.toPx()).coerceAtLeast(3.dp.toPx())
            drawRoundRect(
                color = color,
                topLeft = Offset(left, topY),
                size = Size(width, height),
                cornerRadius = corner
            )
            // Crisp start cap accent
            drawRoundRect(
                color = edgeColor,
                topLeft = Offset(left, topY),
                size = Size(2.5.dp.toPx().coerceAtMost(width), height),
                cornerRadius = corner
            )
            runStart = -1
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawMergedPlaceRuns(
    hours: List<DayTimelineHour>,
    cellW: Float,
    topY: Float,
    height: Float,
    corner: CornerRadius,
    homeColor: Color,
    awayColor: Color,
    tripColor: Color
) {
    fun keyFor(h: DayTimelineHour): Pair<String, Color>? = when {
        h.isTrip -> "trip" to tripColor
        h.placeCategory == "home" -> "home" to homeColor
        h.placeLabel != null -> "place:${h.placeLabel}" to awayColor
        else -> null
    }

    var runStart = -1
    var runKey: String? = null
    var runColor: Color = homeColor
    for (i in 0..24) {
        val cur = if (i < 24) keyFor(hours[i]) else null
        if (cur != null && cur.first == runKey) continue
        if (runKey != null && runStart >= 0) {
            val left = runStart * cellW + 1.dp.toPx()
            val width = ((i - runStart) * cellW - 2.dp.toPx()).coerceAtLeast(3.dp.toPx())
            drawRoundRect(
                color = runColor,
                topLeft = Offset(left, topY),
                size = Size(width, height),
                cornerRadius = corner
            )
        }
        if (cur != null) {
            runStart = i
            runKey = cur.first
            runColor = cur.second
        } else {
            runStart = -1
            runKey = null
        }
    }
}

@Composable
private fun TimelineModeSwitch(
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    val colors = LocalKagamiColors.current
    Row(
        modifier = Modifier
            .clip(kagamiCompactShape())
            .background(colors.background)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        listOf("шкала", "хронология").forEachIndexed { idx, label ->
            val active = selectedIndex == idx
            Box(
                modifier = Modifier
                    .clip(kagamiCompactShape())
                    .background(if (active) colors.panelRaised else Color.Transparent)
                    .clickable { onSelect(idx) }
                    .padding(horizontal = 9.dp, vertical = 4.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                    ),
                    color = if (active) colors.ink else colors.muted,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun TimelineHourInspectorWell(
    hour: DayTimelineHour?,
    recordingMode: Boolean
) {
    val colors = LocalKagamiColors.current
    KagamiWell {
        // Row 1: Top app with real icon + quantitative micro-metrics (fixed height 22.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (hour != null && !hour.topAppLabel.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (!hour.topAppPkg.isNullOrBlank()) {
                        AppBadgeIcon(
                            pkgName = hour.topAppPkg,
                            fallbackChar = hour.topAppLabel,
                            size = 15.dp
                        )
                    }
                    val appText = if (hour.topAppDurationMs >= 60_000L) {
                        "${hour.topAppLabel} · ${TelemetryFormatters.formatDurationCompact(hour.topAppDurationMs)}"
                    } else {
                        hour.topAppLabel
                    }
                    Text(
                        text = appText,
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = colors.ink,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else if (hour != null && hour.inSleepWindow) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    KagamiGlyphIcon(glyph = KagamiGlyph.MOON, color = colors.accent, size = 14.dp)
                    Text(
                        text = "окно сна",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.ink,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            } else {
                Text(
                    text = if (hour != null) "без экранной активности" else "ведите пальцем по шкале",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.faint,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.weight(1f)
                )
            }

            if (hour != null) {
                val stats = buildList {
                    if (hour.steps > 0) add("${TelemetryFormatters.formatCount(hour.steps)} ш.")
                    if (hour.notificationsCount > 0) add("${hour.notificationsCount} пуш.")
                    if (hour.unlocks > 0 && size < 2) add("${hour.unlocks} разбл.")
                }.joinToString(" · ")
                if (stats.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stats,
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
        }

        Spacer(Modifier.height(4.dp))

        // Row 2: Music soundtrack with cover art OR place context (fixed height 20.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val trackLabel = if (hour != null) {
                listOfNotNull(
                    hour.topTrackArtist?.takeIf { it.isNotBlank() },
                    hour.topTrackTitle?.takeIf { it.isNotBlank() }
                ).joinToString(" — ").lowercase(Locale.getDefault())
            } else ""

            when {
                hour != null && trackLabel.isNotBlank() -> {
                    TrackCoverArt(
                        artist = hour.topTrackArtist,
                        title = hour.topTrackTitle,
                        packageName = hour.topTrackPkg,
                        size = 16.dp
                    )
                    Text(
                        text = trackLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (hour.mediaTracksCount > 1) {
                        Text(
                            text = formatTracksCountRu(hour.mediaTracksCount),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = PlexMonoFamily,
                                fontFeatureSettings = "tnum"
                            ),
                            color = colors.accent,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                hour != null && (hour.placeLabel != null || hour.isTrip) -> {
                    KagamiGlyphIcon(
                        glyph = if (hour.isTrip) KagamiGlyph.ROUTE else KagamiGlyph.LOCATION,
                        color = if (hour.isTrip) colors.accent else colors.ok,
                        size = 14.dp
                    )
                    val pText = when {
                        hour.isTrip && hour.placeLabel != null ->
                            if (recordingMode) "в пути" else "в пути · ${hour.placeLabel.lowercase(Locale.getDefault())}"
                        hour.isTrip -> "в пути"
                        recordingMode && hour.placeCategory != "home" -> "место скрыто (режим записи)"
                        else -> hour.placeLabel!!.lowercase(Locale.getDefault())
                    }
                    Text(
                        text = pText,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                else -> {
                    Text(
                        text = "коснитесь или проведите пальцем по дорожкам",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.faint,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun DayChronologyFeed(
    items: List<DayChronologyItem>,
    recordingMode: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit
) {
    val colors = LocalKagamiColors.current
    if (items.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = KagamiSpace.md),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = "пока недостаточно событий для хронологии дня",
                style = MaterialTheme.typography.bodySmall,
                color = colors.faint
            )
        }
        return
    }

    val visible = if (expanded || items.size <= 8) items else items.take(8)
    Column(modifier = Modifier.fillMaxWidth()) {
        visible.forEachIndexed { index, item ->
            val isLast = index == visible.lastIndex
            val dotColor = when (item.kind) {
                ChronologyKind.SLEEP -> colors.accent.copy(alpha = 0.7f)
                ChronologyKind.PLACE -> colors.ok
                ChronologyKind.TRIP -> colors.accent
                ChronologyKind.CHARGING -> colors.ok
                ChronologyKind.APP_FOCUS -> colors.ink
                ChronologyKind.MUSIC -> colors.accent
            }
            val displayTitle = if (recordingMode && item.isPrivatePlace) {
                if (item.kind == ChronologyKind.TRIP) "поездка" else "место"
            } else {
                item.title
            }
            val displaySub = if (recordingMode && item.isPrivatePlace) null else item.subtitle

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 5.dp),
                verticalAlignment = Alignment.Top
            ) {
                // Left timestamp
                Text(
                    text = TelemetryFormatters.formatTimeHm(item.startMs),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = PlexMonoFamily,
                        fontFeatureSettings = "tnum"
                    ),
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .width(42.dp)
                        .padding(top = 2.dp)
                )

                // Center timeline spine (dot + connector)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(16.dp)
                        .padding(top = 5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    if (!isLast) {
                        Box(
                            modifier = Modifier
                                .padding(top = 3.dp)
                                .width(1.dp)
                                .height(if (displaySub != null) 28.dp else 18.dp)
                                .background(colors.line.copy(alpha = 0.6f))
                        )
                    }
                }

                Spacer(Modifier.width(6.dp))

                // Leading icon / badge / cover art
                Box(
                    modifier = Modifier.padding(top = 1.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when (item.kind) {
                        ChronologyKind.APP_FOCUS -> {
                            if (!item.pkgName.isNullOrBlank()) {
                                AppBadgeIcon(pkgName = item.pkgName, fallbackChar = displayTitle, size = 16.dp)
                            }
                        }
                        ChronologyKind.MUSIC -> {
                            TrackCoverArt(
                                artist = item.artist,
                                title = item.trackTitle,
                                packageName = item.pkgName,
                                size = 18.dp
                            )
                        }
                        ChronologyKind.SLEEP -> KagamiGlyphIcon(glyph = KagamiGlyph.MOON, color = colors.accent, size = 15.dp)
                        ChronologyKind.PLACE -> KagamiGlyphIcon(glyph = KagamiGlyph.LOCATION, color = colors.ok, size = 15.dp)
                        ChronologyKind.TRIP -> KagamiGlyphIcon(glyph = KagamiGlyph.ROUTE, color = colors.accent, size = 15.dp)
                        ChronologyKind.CHARGING -> KagamiGlyphIcon(glyph = KagamiGlyph.CHARGING, color = colors.ok, size = 15.dp)
                    }
                }

                Spacer(Modifier.width(8.dp))

                // Event content
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = displayTitle,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = colors.ink,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (item.durationMs >= 60_000L) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = TelemetryFormatters.formatDurationCompact(item.durationMs),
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
                    if (!displaySub.isNullOrBlank()) {
                        Text(
                            text = displaySub,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = colors.muted,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (items.size > 8) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (expanded) "свернуть" else "показать все (${items.size})",
                style = MaterialTheme.typography.labelMedium,
                color = colors.accent,
                modifier = Modifier
                    .clip(kagamiCompactShape())
                    .clickable(onClick = onToggleExpanded)
                    .padding(vertical = 4.dp, horizontal = 2.dp)
            )
        }
    }
}

private fun formatTracksCountRu(count: Int): String {
    val mod100 = count % 100
    val mod10 = count % 10
    val word = when {
        mod100 in 11..14 -> "треков"
        mod10 == 1 -> "трек"
        mod10 in 2..4 -> "трека"
        else -> "треков"
    }
    return "$count $word"
}
