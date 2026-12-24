package dev.kagami.telemetry.collector

import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventKind
import java.util.Locale

data class TimeInterval(
    val startMs: Long,
    val endMs: Long
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

data class VideoPlaybackBreakdown(
    val pkgName: String,
    val foregroundMs: Long,
    val watchMs: Long,
    val rapidFlipMs: Long,
    val silentBrowseMs: Long,
    val untrackedMs: Long = 0L
) {
    /**
     * Non-deep-watch foreground time strictly inside the MediaSession-covered window:
     * silent feed scrolling + rapid short-clip switching (< 60s).
     */
    val browseMs: Long get() = (silentBrowseMs + rapidFlipMs).coerceAtLeast(0L)

    /** True only when MediaSession actually observed this app (or verified coverage exists). */
    val hasVerifiedCoverage: Boolean
        get() = watchMs > 0L || rapidFlipMs > 0L || silentBrowseMs > 0L
}

data class WatchlistAppBrowse(
    val pkgName: String,
    val label: String,
    val browseMs: Long,
    val longSessions: Int,
    val isVideoFiltered: Boolean
)

data class HourlyScrollMetrics(
    val hour: Int,
    val hourStartMs: Long,
    val browseTotalMs: Long,
    val browseLongSessions: Int,
    val browseNightMs: Long,
    val isBurstHour: Boolean,
    val maxEntriesSingleApp: Int
)

data class DailyScrollSummary(
    val browseTotalMs: Long,
    val browseLongSessions: Int,
    val browseNightMs: Long,
    val browseBurstHours: Int,
    val perApp: List<WatchlistAppBrowse>,
    val videoBreakdowns: Map<String, VideoPlaybackBreakdown>,
    val hourly: List<HourlyScrollMetrics>
) {
    val totalVideoWatchMs: Long get() = videoBreakdowns.values.sumOf { it.watchMs }
    val totalVideoRapidFlipMs: Long get() = videoBreakdowns.values.sumOf { it.rapidFlipMs }
    val totalVideoBrowseMs: Long get() = videoBreakdowns.values.sumOf { it.browseMs }
}

/**
 * Pure, deterministic analyzer for:
 * 1. Splitting video apps (e.g. YouTube) into stable watching (`watch_ms`, >= 60s same title),
 *    rapid short-clip switching (`rapid_flip_ms`, < 60s), and silent feed browsing (`silent_browse_ms`),
 *    by correlating existing `ACTIVITY_PAUSED` and `MEDIA_SESSION` events (zero polling, zero Accessibility).
 * 2. Computing objective metrics for the user's opt-in `scrollWatchlist` storefronts/feeds.
 */
object ScrollBehaviorAnalyzer {

    const val STABLE_WATCH_THRESHOLD_MS: Long = 60_000L
    const val SAME_TITLE_COALESCE_GAP_MS: Long = 180_000L
    const val SHORT_CLIP_MAX_TRACK_DUR_MS: Long = 180_000L
    const val RAPID_FLIP_CLUSTER_GAP_MS: Long = 90_000L
    const val RAPID_FLIP_MIN_RUN_ITEMS: Int = 2
    const val SESSION_MERGE_GAP_MS: Long = 30_000L
    const val BURST_ENTRY_DEDUP_GAP_MS: Long = 30_000L
    const val BURST_ENTRIES_PER_HOUR_THRESHOLD: Int = 4
    private const val HOUR_MS: Long = 60L * 60L * 1000L
    private const val NIGHT_HOURS: Int = 6

    val VIDEO_MEDIA_PACKAGES: Set<String> = setOf(
        "com.google.android.youtube",
        "app.revanced.android.youtube",
        "com.google.android.apps.youtube.kids",
        "tv.twitch.android.app",
        "com.vk.vkvideo",
        "ru.rutube.app",
        "tv.danmaku.bili",
        "com.bilibili.app.in"
    )

    fun isVideoMediaPackage(pkgName: String?): Boolean {
        if (pkgName.isNullOrBlank()) return false
        return pkgName in VIDEO_MEDIA_PACKAGES
    }

    /**
     * Computes video watch/rapid-flip/browse breakdowns for all video apps present in [rows]
     * within [[rangeStartMs], [rangeEndMs]).
     *
     * [mediaVerifiedSinceMs]: timestamp when MediaSession listener actually started recording.
     * Foreground intervals from BEFORE [mediaVerifiedSinceMs] that lack recorded MEDIA_SESSION
     * events are treated as untracked historical usage, NEVER mislabeled as "лента".
     */
    fun computeVideoBreakdowns(
        rows: List<DayTimelineEventRow>,
        rangeStartMs: Long,
        rangeEndMs: Long,
        mediaVerifiedSinceMs: Long = 0L
    ): Map<String, VideoPlaybackBreakdown> {
        if (rows.isEmpty() || rangeEndMs <= rangeStartMs) return emptyMap()

        val fgByPkg = collectForegroundIntervalsByPackage(rows, rangeStartMs, rangeEndMs)
        val mediaByPkg = rows
            .asSequence()
            .filter { it.kind == EventKind.MEDIA_SESSION && !it.pkgName.isNullOrBlank() && (it.valInt ?: 0L) > 0L }
            .groupBy { it.pkgName!! }

        val candidatePackages = (fgByPkg.keys.filter { isVideoMediaPackage(it) } +
            mediaByPkg.keys.filter { isVideoMediaPackage(it) }).toSet()

        val result = LinkedHashMap<String, VideoPlaybackBreakdown>()
        for (pkg in candidatePackages) {
            val fg = fgByPkg[pkg].orEmpty()
            if (fg.isEmpty()) continue
            val mediaRows = mediaByPkg[pkg].orEmpty()
            val detail = computeSingleVideoBreakdown(pkg, fg, mediaRows, rangeStartMs, rangeEndMs, mediaVerifiedSinceMs)
            if (detail != null) {
                result[pkg] = detail.breakdown
            }
        }
        return result
    }

    /**
     * Full single-day analysis combining video watch/browse separation and opt-in watchlist metrics.
     */
    fun analyzeDay(
        dayRows: List<DayTimelineEventRow>,
        dayStartMs: Long,
        dayEndMs: Long,
        watchlistPackages: Set<String>,
        longSessionThresholdMin: Int,
        mediaTrackingEnabled: Boolean,
        packageLabels: Map<String, String> = emptyMap(),
        mediaVerifiedSinceMs: Long = 0L
    ): DailyScrollSummary {
        val thresholdMs = longSessionThresholdMin.coerceIn(5, 120).toLong() * 60_000L
        val fgByPkg = collectForegroundIntervalsByPackage(dayRows, dayStartMs, dayEndMs)
        val mediaByPkg = if (mediaTrackingEnabled) {
            dayRows
                .asSequence()
                .filter { it.kind == EventKind.MEDIA_SESSION && !it.pkgName.isNullOrBlank() && (it.valInt ?: 0L) > 0L }
                .groupBy { it.pkgName!! }
        } else {
            emptyMap()
        }

        val videoDetails = LinkedHashMap<String, VideoBreakdownDetail>()
        if (mediaTrackingEnabled) {
            val videoCandidates = (fgByPkg.keys.filter { isVideoMediaPackage(it) } +
                mediaByPkg.keys.filter { isVideoMediaPackage(it) }).toSet()
            for (pkg in videoCandidates) {
                val fg = fgByPkg[pkg].orEmpty()
                if (fg.isEmpty()) continue
                val detail = computeSingleVideoBreakdown(
                    pkgName = pkg,
                    fgIntervals = fg,
                    mediaRows = mediaByPkg[pkg].orEmpty(),
                    rangeStartMs = dayStartMs,
                    rangeEndMs = dayEndMs,
                    mediaVerifiedSinceMs = mediaVerifiedSinceMs
                )
                if (detail != null) {
                    videoDetails[pkg] = detail
                }
            }
        }

        val cleanWatchlist = watchlistPackages
            .map { it.trim() }
            .filter { it.isNotEmpty() && !UsageEventsCollector.isSystemNoisePackage(it) }
            .toSet()

        val hourlyBrowseMs = LongArray(24)
        val hourlyNightMs = LongArray(24)
        val hourlyLongSessions = IntArray(24)
        val perAppList = ArrayList<WatchlistAppBrowse>()

        val nightEndMs = minOf(dayEndMs, dayStartMs + NIGHT_HOURS * HOUR_MS)
        val nightInterval = listOf(TimeInterval(dayStartMs, nightEndMs))

        var totalBrowseMs = 0L
        var totalNightMs = 0L
        var totalLongSessions = 0

        for (pkg in cleanWatchlist) {
            val fg = fgByPkg[pkg].orEmpty()
            if (fg.isEmpty()) continue

            val isVideo = isVideoMediaPackage(pkg)
            val videoDetail = if (mediaTrackingEnabled) videoDetails[pkg] else null
            // For video apps when MediaSession is enabled: NEVER fall back to unverified historical
            // foreground time as "browse" (that falsely labels watched videos from before setup as feed scroll).
            val effectiveIntervals = when {
                videoDetail != null -> videoDetail.browseIntervals
                mediaTrackingEnabled && isVideo -> emptyList()
                else -> fg
            }
            val pkgBrowseMs = sumDuration(effectiveIntervals)
            if (pkgBrowseMs <= 0L) continue

            // Continuous browsing sessions (bridging brief <= 30s transitions)
            val continuousSessions = mergeIntervals(effectiveIntervals, maxGapMs = SESSION_MERGE_GAP_MS)
            val longSessions = continuousSessions.filter { it.durationMs >= thresholdMs }
            val pkgLongCount = longSessions.size
            for (session in longSessions) {
                val h = ((session.startMs.coerceIn(dayStartMs, dayEndMs - 1L) - dayStartMs) / HOUR_MS)
                    .toInt().coerceIn(0, 23)
                hourlyLongSessions[h]++
            }

            // Attribute browsing time into hourly buckets and 00:00..06:00 night window
            for (interval in effectiveIntervals) {
                var cursor = interval.startMs.coerceAtLeast(dayStartMs)
                val end = interval.endMs.coerceAtMost(dayEndMs)
                while (cursor < end) {
                    val h = ((cursor - dayStartMs) / HOUR_MS).toInt().coerceIn(0, 23)
                    val bucketEnd = minOf(dayEndMs, dayStartMs + (h + 1L) * HOUR_MS)
                    val sliceEnd = minOf(end, bucketEnd)
                    val slice = (sliceEnd - cursor).coerceAtLeast(0L)
                    hourlyBrowseMs[h] = (hourlyBrowseMs[h] + slice).coerceAtMost(HOUR_MS)
                    if (h < NIGHT_HOURS) {
                        hourlyNightMs[h] = (hourlyNightMs[h] + slice).coerceAtMost(HOUR_MS)
                    }
                    cursor = sliceEnd
                }
            }

            val pkgNightMs = sumDuration(intersectIntervals(effectiveIntervals, nightInterval))
            totalBrowseMs += pkgBrowseMs
            totalNightMs += pkgNightMs
            totalLongSessions += pkgLongCount

            val label = packageLabels[pkg]?.takeIf { it.isNotBlank() }
                ?: pkg.substringAfterLast('.').ifBlank { pkg }
            perAppList += WatchlistAppBrowse(
                pkgName = pkg,
                label = label.lowercase(Locale.getDefault()),
                browseMs = pkgBrowseMs,
                longSessions = pkgLongCount,
                isVideoFiltered = videoDetail != null
            )
        }

        // Compute burst hours: hours where >= 4 distinct entries occurred for the same watchlist app
        val hourlyMaxEntries = computeHourlyWatchlistEntries(
            dayRows = dayRows,
            dayStartMs = dayStartMs,
            dayEndMs = dayEndMs,
            watchlistPackages = cleanWatchlist,
            mediaTrackingEnabled = mediaTrackingEnabled,
            mediaVerifiedSinceMs = mediaVerifiedSinceMs
        )
        val hourlyMetrics = List(24) { h ->
            val maxEntries = hourlyMaxEntries[h]
            HourlyScrollMetrics(
                hour = h,
                hourStartMs = dayStartMs + h * HOUR_MS,
                browseTotalMs = hourlyBrowseMs[h],
                browseLongSessions = hourlyLongSessions[h],
                browseNightMs = hourlyNightMs[h],
                isBurstHour = maxEntries >= BURST_ENTRIES_PER_HOUR_THRESHOLD,
                maxEntriesSingleApp = maxEntries
            )
        }
        val burstHoursCount = hourlyMetrics.count { it.isBurstHour }

        return DailyScrollSummary(
            browseTotalMs = totalBrowseMs,
            browseLongSessions = totalLongSessions,
            browseNightMs = totalNightMs,
            browseBurstHours = burstHoursCount,
            perApp = perAppList.sortedByDescending { it.browseMs },
            videoBreakdowns = videoDetails.mapValues { it.value.breakdown },
            hourly = hourlyMetrics
        )
    }

    /**
     * Aggregates multiple [DailyScrollSummary] objects (e.g. 7-day week window) into one combined summary.
     */
    fun combineDays(days: List<DailyScrollSummary>): DailyScrollSummary {
        if (days.isEmpty()) {
            return DailyScrollSummary(
                browseTotalMs = 0L,
                browseLongSessions = 0,
                browseNightMs = 0L,
                browseBurstHours = 0,
                perApp = emptyList(),
                videoBreakdowns = emptyMap(),
                hourly = emptyList()
            )
        }
        val appMap = LinkedHashMap<String, WatchlistAppBrowse>()
        val videoMap = LinkedHashMap<String, VideoPlaybackBreakdown>()
        for (day in days) {
            for (app in day.perApp) {
                val prev = appMap[app.pkgName]
                appMap[app.pkgName] = if (prev == null) {
                    app
                } else {
                    prev.copy(
                        browseMs = prev.browseMs + app.browseMs,
                        longSessions = prev.longSessions + app.longSessions,
                        isVideoFiltered = prev.isVideoFiltered || app.isVideoFiltered
                    )
                }
            }
            for ((pkg, vb) in day.videoBreakdowns) {
                val prev = videoMap[pkg]
                videoMap[pkg] = if (prev == null) {
                    vb
                } else {
                    VideoPlaybackBreakdown(
                        pkgName = pkg,
                        foregroundMs = prev.foregroundMs + vb.foregroundMs,
                        watchMs = prev.watchMs + vb.watchMs,
                        rapidFlipMs = prev.rapidFlipMs + vb.rapidFlipMs,
                        silentBrowseMs = prev.silentBrowseMs + vb.silentBrowseMs,
                        untrackedMs = prev.untrackedMs + vb.untrackedMs
                    )
                }
            }
        }
        return DailyScrollSummary(
            browseTotalMs = days.sumOf { it.browseTotalMs },
            browseLongSessions = days.sumOf { it.browseLongSessions },
            browseNightMs = days.sumOf { it.browseNightMs },
            browseBurstHours = days.sumOf { it.browseBurstHours },
            perApp = appMap.values.sortedByDescending { it.browseMs },
            videoBreakdowns = videoMap,
            hourly = emptyList()
        )
    }

    private data class VideoBreakdownDetail(
        val breakdown: VideoPlaybackBreakdown,
        val browseIntervals: List<TimeInterval>
    )

    private data class RawMediaPlay(
        val titleKey: String,
        val rawPlayedMs: Long,
        val startMs: Long,
        val endMs: Long,
        val trackDurMs: Long?,
        val isCheckpoint: Boolean
    )

    private data class CoalescedBlock(
        val titleKey: String,
        val totalRawMs: Long,
        val startMs: Long,
        val endMs: Long,
        val maxTrackDurMs: Long?,
        val hasCheckpoint: Boolean,
        val intervals: List<TimeInterval>
    )

    private fun computeSingleVideoBreakdown(
        pkgName: String,
        fgIntervals: List<TimeInterval>,
        mediaRows: List<DayTimelineEventRow>,
        rangeStartMs: Long,
        rangeEndMs: Long,
        mediaVerifiedSinceMs: Long = 0L
    ): VideoBreakdownDetail? {
        val foregroundMs = sumDuration(fgIntervals)
        if (foregroundMs <= 0L) return null

        // Determine which foreground intervals were actually covered by active MediaSession tracking.
        // Without this guard, historical UsageStats time from before MediaSession was connected
        // (or when a player doesn't emit MediaSession) would be falsely reported as 100% feed scrolling.
        val earliestMediaStart = mediaRows
            .mapNotNull { row ->
                val played = (row.valInt ?: 0L).coerceAtLeast(0L)
                if (played > 0L) row.tsMs - played else null
            }
            .minOrNull()

        val effectiveCoverageStart = when {
            earliestMediaStart != null && mediaVerifiedSinceMs > 0L -> minOf(earliestMediaStart, mediaVerifiedSinceMs)
            earliestMediaStart != null -> earliestMediaStart
            mediaVerifiedSinceMs > 0L -> mediaVerifiedSinceMs
            else -> return null // Neither recorded media events nor verified active listener -> unknown
        }

        // If we have ZERO media events for this package on this day AND the verified window
        // hasn't even covered any foreground activity, skip breakdown completely.
        val coveredFg = if (effectiveCoverageStart <= rangeStartMs) {
            fgIntervals
        } else {
            intersectIntervals(fgIntervals, listOf(TimeInterval(effectiveCoverageStart, rangeEndMs)))
        }
        val coveredFgMs = sumDuration(coveredFg)
        if (coveredFgMs <= 0L) return null
        val untrackedMs = (foregroundMs - coveredFgMs).coerceAtLeast(0L)

        if (mediaRows.isEmpty()) {
            // Even after mediaVerifiedSinceMs, if this specific video app has never produced a single
            // MediaSession event during this window, only classify silent browse if strictly after
            // mediaVerifiedSinceMs; if it was only historical or ambiguous (0 verified start), skip.
            if (mediaVerifiedSinceMs <= 0L) return null
            return VideoBreakdownDetail(
                breakdown = VideoPlaybackBreakdown(
                    pkgName = pkgName,
                    foregroundMs = foregroundMs,
                    watchMs = 0L,
                    rapidFlipMs = 0L,
                    silentBrowseMs = coveredFgMs,
                    untrackedMs = untrackedMs
                ),
                browseIntervals = coveredFg
            )
        }

        val plays = mediaRows.mapNotNull { row ->
            val played = (row.valInt ?: 0L).coerceAtLeast(0L)
            if (played <= 0L) return@mapNotNull null
            val rawStart = row.tsMs - played
            val rawEnd = row.tsMs
            if (rawEnd <= rangeStartMs || rawStart >= rangeEndMs) return@mapNotNull null
            val meta = MediaSessionAccumulator.parseMeta(row.metaJson)
            val titleKey = meta?.title?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
                ?: meta?.artist?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
                ?: ""
            RawMediaPlay(
                titleKey = titleKey,
                rawPlayedMs = played,
                startMs = rawStart,
                endMs = rawEnd,
                trackDurMs = meta?.trackDurMs?.takeIf { it > 0L },
                isCheckpoint = meta?.isCheckpoint == true
            )
        }.sortedBy { it.startMs }

        // Titles that are clearly regular long-form videos (either duration > 3m, had a mid-video
        // checkpoint, or accumulated >= 60s across the day) must never be mislabeled as Shorts/clips.
        val totalMsByTitle = HashMap<String, Long>()
        val longFormTitles = HashSet<String>()
        for (play in plays) {
            if (play.titleKey.isNotEmpty()) {
                totalMsByTitle[play.titleKey] = (totalMsByTitle[play.titleKey] ?: 0L) + play.rawPlayedMs
                if (play.isCheckpoint || (play.trackDurMs != null && play.trackDurMs > SHORT_CLIP_MAX_TRACK_DUR_MS)) {
                    longFormTitles += play.titleKey
                }
            }
        }
        for ((titleKey, sumMs) in totalMsByTitle) {
            if (sumMs >= STABLE_WATCH_THRESHOLD_MS) {
                longFormTitles += titleKey
            }
        }

        // Coalesce consecutive plays of the same video title within <= 3m gap so a pause or
        // checkpoint doesn't split one watched video into fragments.
        val coalescedBlocks = ArrayList<CoalescedBlock>()
        var currentTitle: String? = null
        var currentTotalRaw = 0L
        var currentFirstStart = Long.MAX_VALUE
        var currentLastEnd = Long.MIN_VALUE
        var currentMaxTrackDur: Long? = null
        var currentHasCheckpoint = false
        var currentIntervals = ArrayList<TimeInterval>()

        fun flushBlock() {
            if (currentIntervals.isNotEmpty()) {
                coalescedBlocks += CoalescedBlock(
                    titleKey = currentTitle.orEmpty(),
                    totalRawMs = currentTotalRaw,
                    startMs = currentFirstStart,
                    endMs = currentLastEnd,
                    maxTrackDurMs = currentMaxTrackDur,
                    hasCheckpoint = currentHasCheckpoint,
                    intervals = currentIntervals
                )
            }
            currentTitle = null
            currentTotalRaw = 0L
            currentFirstStart = Long.MAX_VALUE
            currentLastEnd = Long.MIN_VALUE
            currentMaxTrackDur = null
            currentHasCheckpoint = false
            currentIntervals = ArrayList()
        }

        for (play in plays) {
            val clippedStart = play.startMs.coerceAtLeast(rangeStartMs)
            val clippedEnd = play.endMs.coerceAtMost(rangeEndMs)
            if (clippedEnd <= clippedStart) continue
            val canCoalesce = currentIntervals.isNotEmpty() &&
                play.titleKey.isNotEmpty() &&
                play.titleKey == currentTitle &&
                (play.startMs - currentLastEnd) <= SAME_TITLE_COALESCE_GAP_MS

            if (canCoalesce) {
                currentTotalRaw += play.rawPlayedMs
                currentLastEnd = maxOf(currentLastEnd, play.endMs)
                if (play.trackDurMs != null) {
                    currentMaxTrackDur = maxOf(currentMaxTrackDur ?: 0L, play.trackDurMs)
                }
                if (play.isCheckpoint) currentHasCheckpoint = true
                currentIntervals += TimeInterval(clippedStart, clippedEnd)
            } else {
                flushBlock()
                currentTitle = play.titleKey
                currentTotalRaw = play.rawPlayedMs
                currentFirstStart = play.startMs
                currentLastEnd = play.endMs
                currentMaxTrackDur = play.trackDurMs
                currentHasCheckpoint = play.isCheckpoint
                currentIntervals += TimeInterval(clippedStart, clippedEnd)
            }
        }
        flushBlock()

        val watchRaw = ArrayList<TimeInterval>()
        val rapidRaw = ArrayList<TimeInterval>()
        val pendingShorts = ArrayList<CoalescedBlock>()

        fun flushPendingShorts() {
            if (pendingShorts.isEmpty()) return
            val target = if (pendingShorts.size >= RAPID_FLIP_MIN_RUN_ITEMS) rapidRaw else watchRaw
            for (b in pendingShorts) {
                target += b.intervals
            }
            pendingShorts.clear()
        }

        for (block in coalescedBlocks) {
            val isLongFormOrStable = block.totalRawMs >= STABLE_WATCH_THRESHOLD_MS ||
                block.hasCheckpoint ||
                (block.maxTrackDurMs != null && block.maxTrackDurMs > SHORT_CLIP_MAX_TRACK_DUR_MS) ||
                (block.titleKey.isNotEmpty() && block.titleKey in longFormTitles)
            if (isLongFormOrStable) {
                flushPendingShorts()
                watchRaw += block.intervals
            } else {
                val prev = pendingShorts.lastOrNull()
                if (prev != null && (block.startMs - prev.endMs) > RAPID_FLIP_CLUSTER_GAP_MS) {
                    flushPendingShorts()
                }
                pendingShorts += block
            }
        }
        flushPendingShorts()

        val watchInFg = intersectIntervals(coveredFg, mergeIntervals(watchRaw))
        val browseIntervals = subtractIntervals(coveredFg, watchInFg)
        val rapidInFg = intersectIntervals(browseIntervals, mergeIntervals(rapidRaw))

        val watchMs = sumDuration(watchInFg)
        val rapidFlipMs = sumDuration(rapidInFg)
        val silentBrowseMs = (coveredFgMs - watchMs - rapidFlipMs).coerceAtLeast(0L)

        return VideoBreakdownDetail(
            breakdown = VideoPlaybackBreakdown(
                pkgName = pkgName,
                foregroundMs = foregroundMs,
                watchMs = watchMs,
                rapidFlipMs = rapidFlipMs,
                silentBrowseMs = silentBrowseMs,
                untrackedMs = untrackedMs
            ),
            browseIntervals = browseIntervals
        )
    }

    private fun collectForegroundIntervalsByPackage(
        rows: List<DayTimelineEventRow>,
        rangeStartMs: Long,
        rangeEndMs: Long
    ): Map<String, List<TimeInterval>> {
        val rawByPkg = HashMap<String, MutableList<TimeInterval>>()
        for (row in rows) {
            if (row.kind != EventKind.ACTIVITY_PAUSED) continue
            val pkg = row.pkgName ?: continue
            if (UsageEventsCollector.isSystemNoisePackage(pkg)) continue
            val dur = row.valInt ?: 0L
            if (dur <= 0L) continue
            val start = (row.tsMs - dur).coerceAtLeast(rangeStartMs)
            val end = row.tsMs.coerceAtMost(rangeEndMs)
            if (end > start) {
                rawByPkg.getOrPut(pkg) { ArrayList() } += TimeInterval(start, end)
            }
        }
        return rawByPkg.mapValues { (_, list) -> mergeIntervals(list) }
    }

    private fun computeHourlyWatchlistEntries(
        dayRows: List<DayTimelineEventRow>,
        dayStartMs: Long,
        dayEndMs: Long,
        watchlistPackages: Set<String>,
        mediaTrackingEnabled: Boolean = false,
        mediaVerifiedSinceMs: Long = 0L
    ): IntArray {
        val maxEntries = IntArray(24)
        if (watchlistPackages.isEmpty()) return maxEntries

        val resumedEvents = dayRows.filter {
            it.kind == EventKind.ACTIVITY_RESUMED &&
                it.tsMs in dayStartMs until dayEndMs &&
                !UsageEventsCollector.isSystemNoisePackage(it.pkgName)
        }

        // Fallback to ACTIVITY_PAUSED start times when ACTIVITY_RESUMED events are absent (e.g. synthetic fixtures)
        val entryPoints: List<Pair<Long, String>> = if (resumedEvents.isNotEmpty()) {
            resumedEvents.mapNotNull { row ->
                val pkg = row.pkgName ?: return@mapNotNull null
                row.tsMs to pkg
            }
        } else {
            dayRows
                .asSequence()
                .filter {
                    it.kind == EventKind.ACTIVITY_PAUSED &&
                        (it.valInt ?: 0L) > 0L &&
                        !UsageEventsCollector.isSystemNoisePackage(it.pkgName)
                }
                .mapNotNull { row ->
                    val pkg = row.pkgName ?: return@mapNotNull null
                    val start = (row.tsMs - (row.valInt ?: 0L)).coerceIn(dayStartMs, dayEndMs - 1L)
                    start to pkg
                }
                .sortedBy { it.first }
                .toList()
        }

        val countsByHour = Array(24) { HashMap<String, Int>() }
        var lastPkg: String? = null
        val lastEntryTsByPkg = HashMap<String, Long>()

        for ((ts, pkg) in entryPoints) {
            val prevTs = lastEntryTsByPkg[pkg]
            val isNewVisit = (pkg != lastPkg) || (prevTs == null) || (ts - prevTs >= BURST_ENTRY_DEDUP_GAP_MS)
            val skipUnverifiedVideo = mediaTrackingEnabled &&
                isVideoMediaPackage(pkg) &&
                (mediaVerifiedSinceMs <= 0L || ts < mediaVerifiedSinceMs)
            if (isNewVisit && pkg in watchlistPackages && !skipUnverifiedVideo) {
                val h = ((ts - dayStartMs) / HOUR_MS).toInt().coerceIn(0, 23)
                countsByHour[h][pkg] = (countsByHour[h][pkg] ?: 0) + 1
                lastEntryTsByPkg[pkg] = ts
            }
            lastPkg = pkg
        }

        for (h in 0 until 24) {
            maxEntries[h] = countsByHour[h].values.maxOrNull() ?: 0
        }
        return maxEntries
    }

    internal fun mergeIntervals(
        intervals: List<TimeInterval>,
        maxGapMs: Long = 0L
    ): List<TimeInterval> {
        if (intervals.isEmpty()) return emptyList()
        val sorted = intervals.filter { it.endMs > it.startMs }.sortedBy { it.startMs }
        if (sorted.isEmpty()) return emptyList()
        val merged = ArrayList<TimeInterval>(sorted.size)
        var curStart = sorted[0].startMs
        var curEnd = sorted[0].endMs
        for (i in 1 until sorted.size) {
            val next = sorted[i]
            if (next.startMs <= curEnd + maxGapMs) {
                curEnd = maxOf(curEnd, next.endMs)
            } else {
                merged += TimeInterval(curStart, curEnd)
                curStart = next.startMs
                curEnd = next.endMs
            }
        }
        merged += TimeInterval(curStart, curEnd)
        return merged
    }

    internal fun intersectIntervals(
        a: List<TimeInterval>,
        b: List<TimeInterval>
    ): List<TimeInterval> {
        if (a.isEmpty() || b.isEmpty()) return emptyList()
        val res = ArrayList<TimeInterval>()
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) {
            val start = maxOf(a[i].startMs, b[j].startMs)
            val end = minOf(a[i].endMs, b[j].endMs)
            if (end > start) {
                res += TimeInterval(start, end)
            }
            if (a[i].endMs < b[j].endMs) i++ else j++
        }
        return res
    }

    internal fun subtractIntervals(
        base: List<TimeInterval>,
        cut: List<TimeInterval>
    ): List<TimeInterval> {
        if (base.isEmpty()) return emptyList()
        if (cut.isEmpty()) return base
        val result = ArrayList<TimeInterval>()
        var j = 0
        for (seg in base) {
            var cur = seg.startMs
            while (j < cut.size && cut[j].endMs <= seg.startMs) j++
            var k = j
            while (k < cut.size && cut[k].startMs < seg.endMs) {
                val c = cut[k]
                if (c.startMs > cur) {
                    result += TimeInterval(cur, minOf(c.startMs, seg.endMs))
                }
                cur = maxOf(cur, c.endMs)
                if (cur >= seg.endMs) break
                k++
            }
            if (cur < seg.endMs) {
                result += TimeInterval(cur, seg.endMs)
            }
        }
        return result
    }

    private fun sumDuration(intervals: List<TimeInterval>): Long =
        intervals.sumOf { it.durationMs }
}
