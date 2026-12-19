package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kagami.telemetry.collector.AppDayDeepDive
import dev.kagami.telemetry.collector.DayEnvironmentAnalyzer
import dev.kagami.telemetry.collector.DayEnvironmentSummary
import dev.kagami.telemetry.ui.theme.KagamiSpace
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.PlexMonoFamily
import dev.kagami.telemetry.ui.theme.kagamiCompactShape
import dev.kagami.telemetry.ui.theme.kagamiControlShape
import java.util.Locale

/**
 * Lane-inspired minimalist BottomSheet for per-app daily telemetry:
 * 24h hourly curve, launch count, avg/max session, night share, optional watch/browse split,
 * and quick toggle to include/exclude from the scroll watchlist.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDeepDiveSheet(
    deepDive: AppDayDeepDive,
    inWatchlist: Boolean,
    onToggleWatchlist: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val lowerName = deepDive.label.lowercase(Locale.getDefault())

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.panel,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = KagamiSpace.edge, vertical = KagamiSpace.lg),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.md)
        ) {
            // Top bar: app badge + name + share of day
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AppBadgeIcon(
                        pkgName = deepDive.pkgName,
                        fallbackChar = lowerName,
                        size = 24.dp
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = lowerName,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.ink,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        val span = if (deepDive.firstSeenTsMs != null && deepDive.lastSeenTsMs != null) {
                            "${deepDive.category.labelRu} · ${TelemetryFormatters.formatTimeHm(deepDive.firstSeenTsMs)}–${TelemetryFormatters.formatTimeHm(deepDive.lastSeenTsMs)}"
                        } else {
                            deepDive.category.labelRu
                        }
                        Text(
                            text = span,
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
                }
                if (deepDive.shareOfDayPct > 0) {
                    Text(
                        text = "${deepDive.shareOfDayPct}% дня",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = PlexMonoFamily,
                            fontFeatureSettings = "tnum"
                        ),
                        color = colors.accent,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            // Primary duration hero
            Text(
                text = TelemetryFormatters.formatDuration(deepDive.totalMs),
                style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
                color = colors.ink,
                maxLines = 1,
                softWrap = false
            )

            // 4 compact stat tiles
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SheetMetricTile(
                    label = "заходов",
                    value = "${deepDive.entriesCount}",
                    modifier = Modifier.weight(1f)
                )
                SheetMetricTile(
                    label = "средняя",
                    value = if (deepDive.avgSessionMs > 0L) {
                        TelemetryFormatters.formatDurationCompact(deepDive.avgSessionMs)
                    } else "—",
                    modifier = Modifier.weight(1f)
                )
                SheetMetricTile(
                    label = "макс.",
                    value = if (deepDive.longestSessionMs > 0L) {
                        TelemetryFormatters.formatDurationCompact(deepDive.longestSessionMs)
                    } else "—",
                    modifier = Modifier.weight(1f)
                )
                SheetMetricTile(
                    label = "ночью",
                    value = if (deepDive.nightMs > 0L) "${deepDive.nightSharePct}%" else "0%",
                    modifier = Modifier.weight(1f)
                )
            }

            // 24-hour activity chart for this app
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "по часам",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false
                    )
                    val peakText = deepDive.peakHour?.let { h ->
                        val peakMin = (deepDive.hourlyMs.getOrElse(h) { 0L } / 60_000L).coerceAtLeast(1L)
                        String.format(Locale.US, "пик %02d:00 · %dм", h, peakMin)
                    } ?: "—"
                    Text(
                        text = peakText,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = PlexMonoFamily,
                            fontFeatureSettings = "tnum"
                        ),
                        color = colors.accent,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                HourlyMiniBarChart(
                    values = deepDive.hourlyMs.map { it.toFloat() },
                    highlightIndex = deepDive.peakHour
                )
            }

            // Verified video / browse split if available
            val vb = deepDive.videoBreakdown
            if (vb != null && vb.hasVerifiedCoverage && (vb.watchMs + vb.rapidFlipMs + vb.browseMs) > 0L) {
                val sum = (vb.watchMs + vb.rapidFlipMs + vb.browseMs).coerceAtLeast(1L)
                val watchFrac = (vb.watchMs.toFloat() / sum.toFloat()).coerceIn(0f, 1f)
                val clipFrac = (vb.rapidFlipMs.toFloat() / sum.toFloat()).coerceIn(0f, 1f)
                val browseFrac = (vb.browseMs.toFloat() / sum.toFloat()).coerceIn(0f, 1f)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(kagamiControlShape())
                        .background(colors.background.copy(alpha = 0.55f))
                        .padding(KagamiSpace.md),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "просмотр и лента",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.ink,
                        maxLines = 1,
                        softWrap = false
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(kagamiCompactShape())
                            .background(colors.line.copy(alpha = 0.35f)),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (watchFrac > 0.01f) {
                            Box(
                                Modifier
                                    .weight(watchFrac)
                                    .height(6.dp)
                                    .background(colors.ok)
                            )
                        }
                        if (clipFrac > 0.01f) {
                            Box(
                                Modifier
                                    .weight(clipFrac)
                                    .height(6.dp)
                                    .background(colors.accent)
                            )
                        }
                        if (browseFrac > 0.01f) {
                            Box(
                                Modifier
                                    .weight(browseFrac)
                                    .height(6.dp)
                                    .background(colors.muted.copy(alpha = 0.75f))
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "просмотр ${TelemetryFormatters.formatDurationCompact(vb.watchMs)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = PlexMonoFamily),
                            color = colors.ok,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (vb.rapidFlipMs >= 60_000L) {
                            Text(
                                text = "клипы ${TelemetryFormatters.formatDurationCompact(vb.rapidFlipMs)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = PlexMonoFamily),
                                color = colors.accent,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                        Text(
                            text = "лента ${TelemetryFormatters.formatDurationCompact(vb.browseMs)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = PlexMonoFamily),
                            color = colors.muted,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                }
            }

            // Watchlist quick toggle
            val toggleShape = kagamiControlShape()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(toggleShape)
                    .background(colors.background.copy(alpha = 0.55f))
                    .border(
                        width = 0.75.dp,
                        color = if (inWatchlist) colors.accent.copy(alpha = 0.55f) else colors.line.copy(alpha = 0.4f),
                        shape = toggleShape
                    )
                    .clickable(onClick = onToggleWatchlist)
                    .padding(horizontal = KagamiSpace.md, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "учёт в списке витрин",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.ink,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = if (inWatchlist) "отслеживается как лента/витрина" else "не в списке витрин",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = if (inWatchlist) "убрать" else "добавить",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (inWatchlist) colors.accent else colors.ink,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

/**
 * Passive daily environment & hardware sheet ("среда и железо дня"):
 * surfaces lux curve, battery watts/cycles/temp, traffic Wi-Fi vs Cellular, display Hz,
 * audio detail, volume, DND, landscape minutes, and notification pulse count.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayEnvironmentSheet(
    env: DayEnvironmentSummary,
    onDismiss: () -> Unit
) {
    val colors = LocalKagamiColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.panel,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = KagamiSpace.edge, vertical = KagamiSpace.lg),
            verticalArrangement = Arrangement.spacedBy(KagamiSpace.md)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "среда и железо дня",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.ink,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = "${env.sampleCount} срезов",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = PlexMonoFamily,
                        fontFeatureSettings = "tnum"
                    ),
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false
                )
            }

            // Ambient light chart if lux samples exist
            if (env.avgLux != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "освещённость (lux)",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.muted,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            text = "мин ${env.minLux ?: 0} · сред. ${env.avgLux} · макс ${env.maxLux ?: 0}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = PlexMonoFamily,
                                fontFeatureSettings = "tnum"
                            ),
                            color = colors.accent,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    val maxHour = env.luxHourlyAvg.indices
                        .maxByOrNull { env.luxHourlyAvg[it] ?: -1 }
                        ?.takeIf { (env.luxHourlyAvg[it] ?: 0) > 0 }
                    HourlyMiniBarChart(
                        values = env.luxHourlyAvg.map { (it ?: 0).toFloat() },
                        highlightIndex = maxHour
                    )
                }
            }

            // Power & battery block
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(kagamiControlShape())
                    .background(colors.background.copy(alpha = 0.55f))
                    .padding(horizontal = KagamiSpace.md, vertical = KagamiSpace.sm)
            ) {
                val batRange = if (env.minBatteryPct != null && env.maxBatteryPct != null) {
                    "${env.minBatteryPct}%–${env.maxBatteryPct}% (сейчас ${env.latestBatteryPct ?: env.minBatteryPct}%)"
                } else "—"
                val chargeW = when {
                    env.avgChargeWatts != null && env.peakChargeWatts != null ->
                        String.format(Locale.US, "сред. %.1f · пик %.1f Вт", env.avgChargeWatts, env.peakChargeWatts)
                    env.avgChargeWatts != null -> String.format(Locale.US, "%.1f Вт", env.avgChargeWatts)
                    else -> "—"
                }
                val dischargeW = env.avgDischargeWatts?.let { String.format(Locale.US, "%.1f Вт", it) } ?: "—"
                val tempText = env.maxTempC?.let { maxT ->
                    val latest = env.latestTempC?.let { String.format(Locale.US, "%.1f° / ", it) }.orEmpty()
                    "${latest}макс. ${String.format(Locale.US, "%.1f°C", maxT)}"
                } ?: "—"

                KagamiKeyValueRow("заряд батареи", batRange)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("мощность зарядки", chargeW, valueColor = if (chargeW != "—") colors.ok else colors.faint)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("расход батареи", dischargeW)
                if (env.batteryCycleCount != null) {
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("циклы батареи", "${env.batteryCycleCount}")
                }
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("температура", tempText)
            }

            // Screen, traffic, audio, context block
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(kagamiControlShape())
                    .background(colors.background.copy(alpha = 0.55f))
                    .padding(horizontal = KagamiSpace.md, vertical = KagamiSpace.sm)
            ) {
                val trafficText = if (env.totalTrafficMb > 0) {
                    "Wi-Fi ${env.dayWifiMb} · сеть ${env.dayCellMb} МБ"
                } else "—"
                val hzText = if (env.refreshRatesHz.isNotEmpty()) {
                    env.refreshRatesHz.joinToString(" / ") { "${it} Гц" }
                } else "—"
                val audioText = buildString {
                    append(DayEnvironmentAnalyzer.formatAudioDetailRu(env.latestAudioDetail))
                    env.latestMediaVolPct?.let { append(" · $it%") }
                }
                val landscapeText = if (env.landscapeMinutes > 0) "${env.landscapeMinutes} м" else "0 м"
                val notifText = if (env.notificationPulses > 0) "${env.notificationPulses}" else "—"

                KagamiKeyValueRow("трафик за день", trafficText, valueColor = if (trafficText != "—") colors.accent else colors.faint)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("экран", hzText)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("аудиовыход", audioText)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("горизонтальный режим", landscapeText)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("импульсы уведомлений", notifText)
                if (env.dndSamples > 0) {
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("не беспокоить", "${env.dndSamples} срезов")
                }
            }
        }
    }
}

@Composable
private fun SheetMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    Column(
        modifier = modifier
            .clip(kagamiCompactShape())
            .background(colors.background.copy(alpha = 0.55f))
            .padding(horizontal = 8.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontSize = 14.sp,
                fontFamily = PlexMonoFamily,
                fontFeatureSettings = "tnum"
            ),
            color = colors.ink,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = colors.muted,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HourlyMiniBarChart(
    values: List<Float>,
    highlightIndex: Int?,
    modifier: Modifier = Modifier
) {
    val colors = LocalKagamiColors.current
    val maxVal = values.maxOrNull()?.coerceAtLeast(1f) ?: 1f

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(kagamiCompactShape())
                .background(colors.background.copy(alpha = 0.45f))
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            val count = 24
            val gap = 3.dp.toPx()
            val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
            val radius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            for (h in 0 until count) {
                val raw = values.getOrElse(h) { 0f }
                val frac = (raw / maxVal).coerceIn(0f, 1f)
                val barH = if (raw > 0f) (size.height * frac).coerceAtLeast(3.dp.toPx()) else 2.dp.toPx()
                val x = h * (barW + gap)
                val y = size.height - barH
                val barColor = when {
                    raw <= 0f -> colors.line.copy(alpha = 0.25f)
                    h == highlightIndex -> colors.accent
                    else -> colors.ink.copy(alpha = 0.62f)
                }
                drawRoundRect(
                    color = barColor,
                    topLeft = Offset(x, y),
                    size = Size(barW, barH),
                    cornerRadius = radius
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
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
