package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import dev.kagami.telemetry.collector.AppCategory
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
import dev.kagami.telemetry.collector.AttentionSensorySummary
import dev.kagami.telemetry.collector.DailyChargingSummary
import dev.kagami.telemetry.collector.DailyNotificationSummary
import dev.kagami.telemetry.collector.DayEnvironmentAnalyzer
import dev.kagami.telemetry.collector.DayEnvironmentSummary
import dev.kagami.telemetry.collector.PackageNotificationStats
import dev.kagami.telemetry.data.net.AppNetworkTrafficEntry
import dev.kagami.telemetry.data.net.DailyNetworkTraffic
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
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppDeepDiveSheet(
    deepDive: AppDayDeepDive,
    manualCategory: AppCategory?,
    onCategory: (AppCategory?) -> Unit,
    inWatchlist: Boolean,
    onToggleWatchlist: () -> Unit,
    onDismiss: () -> Unit,
    traffic: AppNetworkTrafficEntry? = null,
    notifications: PackageNotificationStats? = null
) {
    val colors = LocalKagamiColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val lowerName = deepDive.label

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

            val editing = remember(deepDive.pkgName) { mutableStateOf(false) }
            KagamiTextAction(
                label = if (editing.value) "Скрыть категории" else "Изменить категорию",
                color = colors.accent,
                onClick = { editing.value = !editing.value }
            )
            if (editing.value) {
                Text(deepDive.pkgName, color = colors.muted, style = MaterialTheme.typography.bodySmall)
                Text("Выбор действует для всех дней на этом устройстве. Тип музыки и видео определяется отдельно.",
                    color = colors.muted, style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf(null) + AppCategory.entries).forEach { category ->
                        KagamiPill(category?.labelRu ?: "Автоматически", category == manualCategory, {
                            onCategory(category)
                            editing.value = false
                        })
                    }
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
            if (vb != null && vb.hasVerifiedCoverage && (vb.watchMs + vb.rapidFlipMs + vb.silentBrowseMs) > 0L) {
                val showClips = vb.rapidFlipMs >= 60_000L
                val displayClipsMs = if (showClips) vb.rapidFlipMs else 0L
                val displayFeedMs = if (showClips) vb.silentBrowseMs else vb.browseMs
                val sum = (vb.watchMs + displayClipsMs + displayFeedMs).coerceAtLeast(1L)
                val watchFrac = (vb.watchMs.toFloat() / sum.toFloat()).coerceIn(0f, 1f)
                val clipFrac = (displayClipsMs.toFloat() / sum.toFloat()).coerceIn(0f, 1f)
                val browseFrac = (displayFeedMs.toFloat() / sum.toFloat()).coerceIn(0f, 1f)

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
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "просмотр ${TelemetryFormatters.formatDurationCompact(vb.watchMs)}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = PlexMonoFamily,
                                fontFeatureSettings = "tnum"
                            ),
                            color = colors.ok,
                            maxLines = 1,
                            softWrap = false
                        )
                        if (showClips) {
                            Text(
                                text = "клипы ${TelemetryFormatters.formatDurationCompact(displayClipsMs)}",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = PlexMonoFamily,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = colors.accent,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        if (displayFeedMs > 0L) {
                            Text(
                                text = "лента ${TelemetryFormatters.formatDurationCompact(displayFeedMs)}",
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
            }

            // Per-app network traffic & notifications (when present)
            val hasTraffic = traffic != null && traffic.totalBytes > 0L
            val hasNotifs = notifications != null && notifications.receivedCount > 0
            if (hasTraffic || hasNotifs) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(kagamiControlShape())
                        .background(colors.background.copy(alpha = 0.55f))
                        .padding(horizontal = KagamiSpace.md, vertical = KagamiSpace.sm)
                ) {
                    if (hasTraffic && traffic != null) {
                        KagamiKeyValueRow(
                            label = "трафик",
                            value = "Wi-Fi ${formatTrafficBytesRu(traffic.wifiBytes)} · сеть ${formatTrafficBytesRu(traffic.mobileBytes)}"
                        )
                    }
                    if (hasTraffic && hasNotifs) {
                        KagamiListDivider(verticalPadding = 0.dp)
                    }
                    if (hasNotifs && notifications != null) {
                        KagamiKeyValueRow(
                            label = "уведомления",
                            value = "${notifications.receivedCount} за день · открыто ${notifications.openedWithin60sCount}"
                        )
                    }
                }
            }

            // Watchlist quick toggle (tonal surface, no border slop)
            val toggleShape = kagamiControlShape()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(toggleShape)
                    .background(if (inWatchlist) colors.accent.copy(alpha = 0.14f) else colors.panelRaised)
                    .clickable(onClick = onToggleWatchlist)
                    .padding(horizontal = KagamiSpace.md, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "учитывать как ленту",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.ink,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = if (inWatchlist) "отслеживается как лента" else "обычное приложение",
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
    onDismiss: () -> Unit,
    charging: DailyChargingSummary? = null,
    network: DailyNetworkTraffic? = null,
    notifications: DailyNotificationSummary? = null,
    attentionSensory: AttentionSensorySummary? = null,
    pkgLabels: Map<String, String> = emptyMap()
) {
    val colors = LocalKagamiColors.current
    val recordingMode = LocalRecordingMode.current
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
                    text = formatSamplesRu(env.sampleCount),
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
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "освещённость",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.ink,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            text = "мин ${env.minLux ?: 0} · сред. ${env.avgLux} · макс ${env.maxLux ?: 0} лк",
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
                    val maxHour = env.luxHourlyAvg.indices
                        .maxByOrNull { env.luxHourlyAvg[it] ?: -1 }
                        ?.takeIf { (env.luxHourlyAvg[it] ?: 0) > 0 }
                    HourlyMiniBarChart(
                        values = env.luxHourlyAvg.map { (it ?: 0).toFloat() },
                        highlightIndex = maxHour
                    )
                }
            }

            // 1. Battery, Charging & SOT block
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
                val sotText = if (charging != null && charging.currentSotSinceUnplugMs > 0L) {
                    TelemetryFormatters.formatDurationCompact(charging.currentSotSinceUnplugMs)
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
                if (charging != null) {
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("экран от батареи", sotText)
                    if (!charging.batteryHealthLabel.isNullOrBlank()) {
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("состояние батареи", charging.batteryHealthLabel)
                    }
                }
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
                val thermalText = env.maxThermalStatus?.takeIf { it > 0 }?.let {
                    DayEnvironmentAnalyzer.formatThermalStatusRu(it)
                }
                if (thermalText != null) {
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow(
                        "нагрев системы",
                        thermalText,
                        valueColor = if ((env.maxThermalStatus ?: 0) >= 2) colors.accent else colors.ink
                    )
                }
                val deepSleepPct = attentionSensory?.avgDeepSleepPct
                if (deepSleepPct != null) {
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("глубокий сон CPU", "$deepSleepPct%")
                }
                val minRamMb = env.minRamAvailMb
                if (minRamMb != null) {
                    val ramText = if (minRamMb >= 1024) {
                        String.format(Locale.US, "%.1f ГБ", minRamMb / 1024.0)
                    } else {
                        "$minRamMb МБ"
                    }
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("свободная ОЗУ (мин.)", ramText)
                }
                val minHpa = attentionSensory?.minPressureHpa
                val maxHpa = attentionSensory?.maxPressureHpa
                if (minHpa != null && maxHpa != null) {
                    val range = attentionSensory?.pressureRangeHpa ?: 0.0
                    val pressureText = if (range >= 0.2) {
                        String.format(Locale.US, "%.1f–%.1f гПа (Δ%.1f)", minHpa, maxHpa, range)
                    } else {
                        String.format(Locale.US, "%.1f гПа", maxHpa)
                    }
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("атм. давление", pressureText)
                }

                if (charging != null && charging.sessions.isNotEmpty()) {
                    KagamiListDivider(verticalPadding = 4.dp)
                    Text(
                        text = "сессии зарядки",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.muted,
                        modifier = Modifier.padding(vertical = 4.dp),
                        maxLines = 1,
                        softWrap = false
                    )
                    charging.sessions.forEach { session ->
                        val span = "${TelemetryFormatters.formatTimeHm(session.startMs)}–${TelemetryFormatters.formatTimeHm(session.endMs)}"
                        val details = buildString {
                            append("${session.startPct}%→${session.endPct}%")
                            session.peakWatts?.let { append(String.format(Locale.US, " · %.0f Вт", it)) }
                            session.peakTempC?.let { append(String.format(Locale.US, " · %.0f°C", it)) }
                        }
                        KagamiKeyValueRow(label = span, value = details)
                    }
                }
            }

            // 2. Network & Traffic block
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(kagamiControlShape())
                    .background(colors.background.copy(alpha = 0.55f))
                    .padding(horizontal = KagamiSpace.md, vertical = KagamiSpace.sm)
            ) {
                val wifiText = when {
                    network != null && network.totalWifiBytes > 0L -> formatTrafficBytesRu(network.totalWifiBytes)
                    env.dayWifiMb > 0 -> "${env.dayWifiMb} МБ"
                    else -> "—"
                }
                val cellText = when {
                    network != null && network.totalMobileBytes > 0L -> formatTrafficBytesRu(network.totalMobileBytes)
                    env.dayCellMb > 0 -> "${env.dayCellMb} МБ"
                    else -> "—"
                }
                KagamiKeyValueRow("Wi-Fi", wifiText, valueColor = if (wifiText != "—") colors.ink else colors.faint)
                val wifiRadioParts = buildList {
                    env.latestWifiRssiDbm?.let { add("$it дБм") }
                    env.latestWifiFreqMhz?.let { mhz ->
                        val band = when {
                            mhz >= 5900 -> "6 ГГц"
                            mhz >= 4900 -> "5 ГГц"
                            else -> "2.4 ГГц"
                        }
                        add(band)
                    }
                    env.latestWifiLinkMbps?.let { add("$it Мбит/с") }
                }
                if (wifiRadioParts.isNotEmpty()) {
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("сигнал Wi-Fi", wifiRadioParts.joinToString(" · "))
                }
                KagamiListDivider(verticalPadding = 0.dp)
                val cellGenLabel = DayEnvironmentAnalyzer.formatCellGenRu(env.latestCellGen)
                val cellDisplay = when {
                    cellText != "—" && cellGenLabel != null -> "$cellText · $cellGenLabel"
                    cellText != "—" -> cellText
                    cellGenLabel != null -> cellGenLabel
                    else -> "—"
                }
                KagamiKeyValueRow("мобильная сеть", cellDisplay, valueColor = if (cellDisplay != "—") colors.ink else colors.faint)

                val topTrafficApps = network?.apps
                    ?.filter { it.totalBytes > 0L }
                    ?.sortedByDescending { it.totalBytes }
                    ?.take(5)
                    .orEmpty()
                if (topTrafficApps.isNotEmpty()) {
                    val maxBytes = topTrafficApps.maxOf { it.totalBytes }.coerceAtLeast(1L)
                    KagamiListDivider(verticalPadding = 4.dp)
                    Text(
                        text = "топ по трафику",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.muted,
                        modifier = Modifier.padding(vertical = 4.dp),
                        maxLines = 1,
                        softWrap = false
                    )
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 4.dp)
                    ) {
                        topTrafficApps.forEach { app ->
                            val label = (pkgLabels[app.pkgName] ?: app.pkgName.substringAfterLast('.'))
                                .lowercase(Locale.getDefault())
                            val frac = (app.totalBytes.toFloat() / maxBytes.toFloat()).coerceIn(0.04f, 1f)
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.ink,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = formatTrafficBytesRu(app.totalBytes),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = PlexMonoFamily,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = colors.muted,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(2.5.dp)
                                        .clip(kagamiCompactShape())
                                        .background(colors.line.copy(alpha = 0.30f))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(frac)
                                            .height(2.5.dp)
                                            .clip(kagamiCompactShape())
                                            .background(colors.ink.copy(alpha = 0.65f))
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. Notifications & Context block
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(kagamiControlShape())
                    .background(colors.background.copy(alpha = 0.55f))
                    .padding(horizontal = KagamiSpace.md, vertical = KagamiSpace.sm)
            ) {
                val totalNotifs = notifications?.totalReceived ?: env.notificationPulses
                val notifSummaryText = when {
                    notifications != null && notifications.totalReceived > 0 -> {
                        val pct = (notifications.conversionRate * 100f).toInt()
                        "${notifications.totalReceived} · откр. ${notifications.totalOpenedWithin60s} ($pct%)"
                    }
                    totalNotifs > 0 -> "$totalNotifs"
                    else -> "—"
                }
                val hzText = if (env.refreshRatesHz.isNotEmpty()) {
                    env.refreshRatesHz.joinToString(" / ") { "${it} Гц" }
                } else "—"
                val maskedAudioDev = RecordingMask.audioDevice(env.latestAudioDeviceName, recordingMode)
                val audioText = buildString {
                    append(DayEnvironmentAnalyzer.formatAudioDetailRu(env.latestAudioDetail))
                    if (maskedAudioDev != null) {
                        append(" · $maskedAudioDev")
                    }
                    env.latestBtBatteryPct?.let { append(" ($it%)") }
                    env.latestMediaVolPct?.let { append(" · $it%") }
                    val volDb = attentionSensory?.avgVolumeDb ?: env.latestMediaVolDb
                    if (volDb != null) {
                        append(String.format(Locale.US, " (%.1f дБ)", volDb))
                    }
                }
                val landscapeText = if (env.landscapeMinutes > 0) "${env.landscapeMinutes} м" else "0 м"

                KagamiKeyValueRow("уведомления", notifSummaryText)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("экран", hzText)
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("аудиовыход", audioText)
                val audioContextParts = buildList {
                    val activeAudioCount = attentionSensory?.activeAudioSnapshots ?: 0
                    val voiceCallCount = attentionSensory?.voiceCallSnapshots ?: 0
                    attentionSensory?.headphonesSharePct?.takeIf {
                        activeAudioCount > 0 || it > 0
                    }?.let { add("наушники $it%") }
                    if (activeAudioCount > 0) {
                        add("активно $activeAudioCount")
                    }
                    if (voiceCallCount > 0) {
                        add("звонки $voiceCallCount")
                    }
                }
                if (audioContextParts.isNotEmpty()) {
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("аудиоконтекст", audioContextParts.joinToString(" · "))
                }
                KagamiListDivider(verticalPadding = 0.dp)
                KagamiKeyValueRow("альбомная ориентация", landscapeText)
                if (env.dndSamples > 0) {
                    KagamiListDivider(verticalPadding = 0.dp)
                    KagamiKeyValueRow("не беспокоить", formatSamplesRu(env.dndSamples))
                }

                val topNotifApps = notifications?.topApps?.take(5).orEmpty()
                if (topNotifApps.isNotEmpty()) {
                    KagamiListDivider(verticalPadding = 4.dp)
                    Text(
                        text = "источники уведомлений",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.muted,
                        modifier = Modifier.padding(vertical = 4.dp),
                        maxLines = 1,
                        softWrap = false
                    )
                    topNotifApps.forEach { stat ->
                        KagamiKeyValueRow(
                            label = stat.label.lowercase(Locale.getDefault()),
                            value = "${stat.receivedCount} · откр. ${stat.openedWithin60sCount}"
                        )
                    }
                }
            }

            // 4. Attention & Night Glare block (only when read-only metrics exist)
            if (attentionSensory != null && attentionSensory.hasAttentionData) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(kagamiControlShape())
                        .background(colors.background.copy(alpha = 0.55f))
                        .padding(horizontal = KagamiSpace.md, vertical = KagamiSpace.sm)
                ) {
                    var rendered = false
                    if (attentionSensory.totalScreenSessions > 0) {
                        KagamiKeyValueRow("короткие взгляды (<15с)", "${attentionSensory.microPickups}")
                        KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow("глубокие сессии (≥10м)", "${attentionSensory.deepSessions}")
                        rendered = true
                    }
                    if (attentionSensory.fragmentationPerHour > 0.0) {
                        if (rendered) KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow(
                            "переключений в час",
                            String.format(Locale.US, "%.1f / ч", attentionSensory.fragmentationPerHour)
                        )
                        rendered = true
                    }
                    if (attentionSensory.nightGlareSnapshots > 0) {
                        if (rendered) KagamiListDivider(verticalPadding = 0.dp)
                        KagamiKeyValueRow(
                            "ночной блик (22–05)",
                            formatSamplesRu(attentionSensory.nightGlareSnapshots),
                            valueColor = colors.accent
                        )
                    }
                }
            }
        }
    }
}

internal fun formatTrafficBytesRu(bytes: Long): String {
    if (bytes <= 0L) return "0 МБ"
    val gb = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
    return if (gb >= 1.0) {
        String.format(Locale.US, "%.1f ГБ", gb)
    } else {
        val mb = (bytes.toDouble() / (1024.0 * 1024.0)).coerceAtLeast(1.0)
        String.format(Locale.US, "%.0f МБ", mb)
    }
}

private fun formatSamplesRu(count: Int): String {
    val mod100 = count % 100
    val mod10 = count % 10
    val word = when {
        mod100 in 11..14 -> "замеров"
        mod10 == 1 -> "замер"
        mod10 in 2..4 -> "замера"
        else -> "замеров"
    }
    return "$count $word"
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
