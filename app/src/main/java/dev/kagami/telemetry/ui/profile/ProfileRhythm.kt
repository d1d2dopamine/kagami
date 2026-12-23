package dev.kagami.telemetry.ui.profile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.data.db.*
import dev.kagami.telemetry.data.music.ListeningLibrary
import dev.kagami.telemetry.data.profile.*
import dev.kagami.telemetry.ui.components.*
import dev.kagami.telemetry.ui.components.TelemetryFormatters.formatDuration
import dev.kagami.telemetry.ui.theme.*
import java.time.*
import kotlin.math.*

data class ProfileRange(
    val days: Int,
    val portrait: ProfilePortrait,
    val previous: Long?,
    val dial: List<Long>,
    val sleep: List<Long>,
    val steps: List<Long>,
    val music: List<Long>,
)

internal fun profileRange(
    days: Int,
    end: LocalDate,
    zone: ZoneId,
    daily: List<DailySummaryEntity>,
    hours: List<HourlySummaryEntity>,
    lib: ListeningLibrary,
): ProfileRange {
    val from = end.minusDays(days - 1L)
    val left = from.atStartOfDay(zone).toInstant().toEpochMilli()
    val right = end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val active = daily.filter { it.dayKey in from.toString()..end.toString() }
    val past =
        daily.filter {
            it.dayKey >= from.minusDays(days.toLong()).toString() &&
                it.dayKey < from.toString() &&
                it.screenTimeMs > 0
        }
    val hourly = hours.filter { it.hourStartMs in left until right }
    val totals = MutableList(24) { 0L }
    for (h in hourly) totals[Instant.ofEpochMilli(h.hourStartMs).atZone(zone).hour] +=
        h.screenTimeMs
    val music = mutableMapOf<String, Long>()
    val byHour = MutableList(24) { 0L }
    val tracks =
        lib.tracks.mapNotNull { track ->
            val sessions =
                track.sessions.mapNotNull session@{ s ->
                    val start = maxOf(left, s.endMs - s.durationMs)
                    val stop = minOf(right, s.endMs)
                    if (stop <= start) return@session null
                    var t = start
                    while (t < stop) {
                        val z = Instant.ofEpochMilli(t).atZone(zone)
                        val next =
                            minOf(
                                stop,
                                z.truncatedTo(java.time.temporal.ChronoUnit.HOURS)
                                    .plusHours(1)
                                    .toInstant()
                                    .toEpochMilli()
                                    .coerceAtLeast(t + 1),
                            )
                        val key = z.toLocalDate().toString()
                        music[key] = (music[key] ?: 0L) + next - t
                        byHour[z.hour] += next - t
                        t = next
                    }
                    s.copy(
                        endMs = stop,
                        durationMs = stop - start,
                        startedHere = s.startedHere && s.endMs - s.durationMs >= left,
                    )
                }
            if (sessions.isEmpty()) null else track.copy(sessions = sessions)
        }
    val local =
        lib.copy(
            tracks = tracks,
            totalMs = music.values.sum(),
            hourlyMs = byHour,
            activeDays = music.size,
        )
    val profile = ProfileInsightsEngine.build(active, hourly, local, zone)
    val byDate = active.associateBy { it.dayKey }
    val keys = List(days) { from.plusDays(it.toLong()).toString() }
    fun series(value: (String) -> Long) =
        keys.chunked((days + 6) / 7).map { chunk ->
            chunk.map(value).filter { it > 0 }.takeIf { it.isNotEmpty() }?.average()?.toLong() ?: 0L
        }
    return ProfileRange(
        days,
        profile,
        past.takeIf { it.size >= 2 }?.map { it.screenTimeMs }?.average()?.toLong(),
        totals,
        series { key ->
            byDate[key]?.let { (it.sleepEndMs ?: 0L) - (it.sleepStartMs ?: 0L) } ?: 0L
        },
        series { (byDate[it]?.steps ?: 0).toLong() },
        series { music[it] ?: 0L },
    )
}

@Composable
internal fun ProfileDial(range: ProfileRange, open: () -> Unit) {
    val c = LocalKagamiColors.current
    val avg = range.portrait.attention.avgScreenTimeMs
    val max = range.dial.maxOrNull() ?: 0L
    val peak = range.dial.indexOf(max)
    Column(Modifier.fillMaxWidth().clickable(onClick = open).padding(vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Экранное время в день",
                modifier = Modifier.weight(1f),
                color = c.muted,
                style = MaterialTheme.typography.bodyMedium,
            )
            KagamiGlyphIcon(KagamiGlyph.CHEVRON_RIGHT, c.muted, size = 17.dp)
        }
        Text(
            avg?.let { formatDuration(it) } ?: "—",
            color = c.ink,
            style = MaterialTheme.typography.headlineMedium,
        )
        if (avg != null && range.previous != null) {
            val delta = avg - range.previous
            Text(
                when {
                    abs(delta) < 60_000L -> "Как в прошлом периоде"
                    delta < 0 -> "На " + formatDuration(abs(delta)) + " меньше, чем раньше"
                    else -> "На " + formatDuration(delta) + " больше, чем раньше"
                },
                style = MaterialTheme.typography.bodySmall,
                color = c.muted,
            )
        }
        if (max > 0) {
            Canvas(Modifier.fillMaxWidth().padding(top = 18.dp).height(90.dp)) {
                val step = size.width / 24
                range.dial.forEachIndexed { index, ms ->
                    val height = (size.height * ms / max).coerceAtLeast(2.dp.toPx())
                    drawRoundRect(
                        if (ms == max) c.accent
                        else if (ms > 0) c.muted.copy(alpha = .7f) else c.line,
                        Offset(step * (index + .15f), size.height - height),
                        androidx.compose.ui.geometry.Size(step * .7f, height),
                        androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()),
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                for (tick in listOf("00", "06", "12", "18", "24")) Text(
                    tick,
                    color = c.muted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Text(
            if (max > 0) "Самый активный час   %02d:00 – %02d:00".format(peak, (peak + 1) % 24)
            else "Пока нет данных по часам",
            Modifier.padding(top = 12.dp),
            color = c.ink,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
internal fun Habit(label: String, value: String?, data: List<Long>, open: () -> Unit) {
    val c = LocalKagamiColors.current
    KagamiListDivider(verticalPadding = 0.dp)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = open).padding(vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, style = MaterialTheme.typography.bodyMedium, color = c.muted)
            }
            Text(value ?: "—", style = MaterialTheme.typography.titleLarge, color = c.ink)
        }
        Canvas(Modifier.size(88.dp, 40.dp)) {
            val max = (data.maxOrNull() ?: 0).coerceAtLeast(1)
            val step = size.width / data.size
            data.forEachIndexed { i, v ->
                val x = step * (i + .5f)
                drawLine(
                    if (v > 0) c.muted else c.line,
                    Offset(x, size.height),
                    Offset(x, size.height - size.height * v / max),
                    step * .5f,
                    StrokeCap.Butt,
                )
            }
        }
        KagamiGlyphIcon(KagamiGlyph.CHEVRON_RIGHT, c.muted, size = 16.dp)
    }
}
