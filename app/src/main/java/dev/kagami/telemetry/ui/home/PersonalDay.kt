package dev.kagami.telemetry.ui.home

import dev.kagami.telemetry.collector.*
import dev.kagami.telemetry.data.db.*
import dev.kagami.telemetry.data.prefs.KagamiSettings
import dev.kagami.telemetry.geo.*
import kotlinx.serialization.json.*

data class MainSleep(
    val start: Long,
    val end: Long,
    val source: String,
    val asleep: Long = end - start,
)

private const val HOUR = 3600000L

internal fun bridgeSleep(payload: String?, now: Long): MainSleep? =
    runCatching {
            val root = Json.parseToJsonElement(payload ?: return null).jsonObject
            if (root["schema"]?.jsonPrimitive?.content != "vespian-sleep-v1") return null
            root["nights"]
                ?.jsonArray
                ?.mapNotNull { item ->
                    val row = item as? JsonObject ?: return@mapNotNull null
                    val start =
                        row["sleep_start_ms"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                    val end =
                        row["sleep_end_ms"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                    if (end - start !in 1..24 * HOUR || now - end !in 0..30 * HOUR)
                        return@mapNotNull null
                    val duration = row["minutes_asleep"]?.jsonPrimitive?.longOrNull?.times(60000L)
                    MainSleep(
                        start,
                        end,
                        "Vespian",
                        duration?.takeIf { it in 1..(end - start) } ?: (end - start),
                    )
                }
                ?.maxByOrNull { it.end }
        }
        .getOrNull()

internal fun lastSleep(
    rows: List<DayTimelineEventRow>,
    midnight: Long,
    now: Long,
    settings: KagamiSettings,
    payload: String?,
): MainSleep? {
    val manual =
        MainSleep(settings.manualSleepStart, settings.manualSleepEnd, "Вручную").takeIf {
            it.start > 0 && it.end > it.start && now - it.end in 0..30 * HOUR
        }
    val bridge = if (settings.vespianBridgeEnabled) bridgeSleep(payload, now) else null
    if (bridge != null && (manual == null || bridge.start >= manual.end)) return bridge
    // Estimate over a rolling interval. A shorter pause soon after waking should
    // not replace the main rest. Use the same rule for every local time of day.
    val activity =
        rows
            .asSequence()
            .filter { it.tsMs in (midnight - 48 * HOUR)..now }
            .filter { row ->
                when (row.kind) {
                    EventKind.KEYGUARD_HIDDEN,
                    EventKind.SCREEN_INTERACTIVE -> true
                    EventKind.ACTIVITY_RESUMED,
                    EventKind.ACTIVITY_PAUSED ->
                        !UsageEventsCollector.isSystemNoisePackage(row.pkgName)
                    else -> false
                }
            }
            .map { it.tsMs }
            .toList()
    val candidates =
        activity.zipWithNext().mapNotNull { (a, b) ->
            if (b - a in 4 * HOUR..16 * HOUR && now - b in 0..30 * HOUR)
                MainSleep(a, b, "Оценка по экрану")
            else null
        }
    val estimated =
        candidates.reduceOrNull { main, next ->
            if (next.end - main.end >= 16 * HOUR || next.asleep >= main.asleep) next else main
        }
    if (
        manual != null &&
            (estimated == null ||
                estimated.start < manual.end ||
                estimated.end - manual.end < 16 * HOUR)
    )
        return manual
    return estimated
}

data class PersonalDay(
    val sleep: MainSleep?,
    val from: Long,
    val to: Long,
    val rows: List<DayTimelineEventRow>,
    val apps: List<AppDurationRow>,
    val screen: List<Long>,
    val music: List<Long>,
    val movement: List<Long>,
    val unlocks: Int,
) {
    val screenMs
        get() = apps.sumOf { it.totalMs }
}

internal fun personalDay(
    sleep: MainSleep?,
    from: Long,
    to: Long,
    events: List<DayTimelineEventRow>,
    labels: Map<String, String>,
    mediaEnabled: Boolean,
): PersonalDay {
    val rows = SummaryAggregator.selectDayRowsWithCrossMidnightTail(events, from, to)
    val spans = SummaryAggregator.resolveAppSessionSpans(rows, from, to)
    val apps =
        spans
            .groupBy { it.pkgName }
            .mapNotNull { (pkg, sessions) ->
                if (pkg == null) return@mapNotNull null
                AppDurationRow(
                    sessions.first().pkgId ?: 0L,
                    pkg,
                    labels[pkg],
                    sessions.sumOf { it.durationMs },
                )
            }
            .sortedByDescending { it.totalMs }
    val screen = MutableList(36) { 0L }
    val music = MutableList(36) { 0L }
    val steps = MutableList(36) { 0L }
    val size = (to - from).coerceAtLeast(1)
    fun split(series: MutableList<Long>, a: Long, b: Long) {
        for (i in series.indices) {
            val left = from + size * i / series.size
            val right = from + size * (i + 1) / series.size
            series[i] += (minOf(b, right) - maxOf(a, left)).coerceAtLeast(0)
        }
    }
    spans.forEach { split(screen, it.startMs, it.endMs) }
    for (row in rows) {
        if (row.kind == EventKind.STEP_DELTA && row.tsMs in from until to) {
            steps[((row.tsMs - from) * 36 / size).toInt()] += (row.valInt ?: 0L).coerceAtLeast(0)
        }
        if (mediaEnabled && row.kind == EventKind.MEDIA_SESSION) {
            val meta = MediaSessionAccumulator.parseMeta(row.metaJson)
            if (
                MediaContentClassifier.isMusic(
                    row.pkgName,
                    meta?.artist,
                    meta?.title,
                    meta?.album,
                    meta?.trackDurMs,
                )
            ) {
                if (meta != null && meta.intervals.isNotEmpty())
                    meta.intervals.forEach { split(music, it.from, it.until) }
                else split(music, row.tsMs - (row.valInt ?: 0L), row.tsMs)
            }
        }
    }
    return PersonalDay(
        sleep,
        from,
        to,
        rows,
        apps,
        screen,
        music,
        steps,
        rows.count { it.kind == EventKind.KEYGUARD_HIDDEN && it.tsMs in from until to },
    )
}

internal fun currentPlace(live: GeoLiveStatus, homeWifi: Boolean, now: Long): String? {
    if (live.onHomeWifi || homeWifi) return "Дома"
    val recentFix = live.lastFixTsMs > 0L && now - live.lastFixTsMs in 0L..15 * 60_000L
    val recentTransition = live.lastTransitionTsMs > 0L && now - live.lastTransitionTsMs in 0L..30 * 60_000L
    if (!recentFix && !recentTransition) return null
    if (live.currentCategory == GeoCategory.HOME || live.currentZoneId == ZONE_ID_HOME)
        return "Дома"
    return live.currentZoneLabel?.takeIf { it.isNotBlank() }
        ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
}
