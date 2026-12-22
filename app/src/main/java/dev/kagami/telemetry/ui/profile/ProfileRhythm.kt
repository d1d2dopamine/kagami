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
    Box(Modifier.fillMaxWidth().clickable(onClick = open), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(254.dp)) {
            val r = size.minDimension / 2
            drawCircle(
                c.accent.copy(.18f),
                r * .62f,
                style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
            )
            repeat(120) { i ->
                val t = i % 5 / 5f
                val level =
                    (range.dial[i / 5] * (1 - t) + range.dial[(i / 5 + 1) % 24] * t) /
                        max.coerceAtLeast(1L)
                val angle = i * PI / 60
                val unit = Offset(sin(angle).toFloat(), -cos(angle).toFloat())
                drawLine(
                    c.accent.copy(.22f + .78f * level),
                    center + unit * (r * .66f),
                    center + unit * (r * (.69f + .29f * level)),
                    2.35.dp.toPx(),
                    StrokeCap.Round,
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.widthIn(max = 155.dp),
        ) {
            Text("Экран в день", color = c.muted, style = MaterialTheme.typography.bodyMedium)
            Text(
                avg?.let { formatDuration(it) } ?: "—",
                color = c.ink,
                style = MaterialTheme.typography.headlineSmall,
            )
            if (avg != null && range.previous != null) {
                val delta = avg - range.previous
                Text(
                    (if (delta < 0) "− " else "+ ") + formatDuration(abs(delta)),
                    color = c.accent,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
    Text(
        if (avg == null) "Нужно хотя бы два дня с данными"
        else if (max > 0)
            "Больше всего экранного времени с %02d:00 до %02d:00".format(peak, (peak + 1) % 24)
        else "Недостаточно данных по часам",
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        color = c.muted,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
internal fun Habit(
    icon: KagamiGlyph,
    label: String,
    value: String?,
    data: List<Long>,
    open: () -> Unit,
) {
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
                KagamiGlyphIcon(icon, c.accent, size = 17.dp)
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
                    if (v > 0) c.accent else c.line,
                    Offset(x, size.height),
                    Offset(x, size.height - size.height * v / max),
                    step * .6f,
                    StrokeCap.Round,
                )
            }
        }
        KagamiGlyphIcon(KagamiGlyph.CHEVRON_RIGHT, c.muted, size = 16.dp)
    }
}
