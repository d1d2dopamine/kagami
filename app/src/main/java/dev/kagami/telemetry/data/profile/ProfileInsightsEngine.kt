package dev.kagami.telemetry.data.profile

import dev.kagami.telemetry.data.db.DailySummaryEntity
import dev.kagami.telemetry.data.db.HourlySummaryEntity
import dev.kagami.telemetry.data.music.LibraryArtist
import dev.kagami.telemetry.data.music.LibraryTrack
import dev.kagami.telemetry.data.music.ListeningLibrary
import dev.kagami.telemetry.data.music.MusicVolumeProfile
import dev.kagami.telemetry.data.music.TrackOrder
import dev.kagami.telemetry.data.music.rankArtists
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

data class ChronotypeInsight(
    val label: String,
    val detail: String,
    val medianSleepStartMin: Int? = null,
    val medianWakeMin: Int? = null,
    val avgSleepMs: Long? = null,
    val peakActivityHour: Int? = null,
    val sampleNights: Int = 0
) {
    val hasData: Boolean get() = label != NA_LABEL
}

data class AttentionProfileInsight(
    val label: String,
    val detail: String,
    val avgScreenTimeMs: Long? = null,
    val avgSessionMs: Long? = null,
    val avgUnlocksPerDay: Int? = null,
    val avgSwitchesPerHour: Double? = null,
    val nightSharePct: Int? = null,
    val sampleDays: Int = 0
) {
    val hasData: Boolean get() = label != NA_LABEL
}

data class MusicPersonaInsight(
    val label: String,
    val detail: String,
    val totalListeningMs: Long = 0L,
    val activeMusicDays: Int = 0,
    val observedDays: Int = 0,
    val avgPerMusicDayMs: Long? = null,
    val peakHour: Int? = null,
    val uniqueTracks: Int = 0,
    val likedCount: Int = 0,
    val repeatRatio: Double? = null,
    val topArtists: List<LibraryArtist> = emptyList(),
    val topTracks: List<LibraryTrack> = emptyList(),
    val volumeProfile: MusicVolumeProfile? = null
) {
    val hasData: Boolean get() = label != NA_LABEL
}

data class MovementInsight(
    val avgStepsPerDay: Int? = null,
    val bestDaySteps: Int? = null,
    val sampleDays: Int = 0
) {
    val hasData: Boolean get() = avgStepsPerDay != null
}

data class ProfilePortrait(
    val totalTrackedDays: Int,
    val chronotype: ChronotypeInsight,
    val attention: AttentionProfileInsight,
    val music: MusicPersonaInsight,
    val movement: MovementInsight
)

const val NA_LABEL: String = "н/д"

/**
 * Pure, deterministic behavioral profile builder.
 * Never fabricates insights when sample size is below threshold — always returns [NA_LABEL] honestly.
 */
object ProfileInsightsEngine {

    const val MIN_NIGHTS_FOR_CHRONOTYPE = 3
    const val MIN_DAYS_FOR_ATTENTION = 2
    const val MIN_DAYS_FOR_MOVEMENT = 2
    const val MIN_MUSIC_MS_FOR_PERSONA = 25L * 60_000L
    const val MIN_MUSIC_STARTS_FOR_PERSONA = 5

    fun build(
        dailies: List<DailySummaryEntity>,
        hourlies: List<HourlySummaryEntity>,
        musicLibrary: ListeningLibrary?,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): ProfilePortrait {
        val activeDailies = dailies.filter {
            it.screenTimeMs > 0L || it.unlockCount > 0 || it.steps > 0 ||
                (it.sleepStartMs != null && it.sleepEndMs != null)
        }

        val hourlyTotals = LongArray(24)
        for (h in hourlies) {
            val hour = Instant.ofEpochMilli(h.hourStartMs).atZone(zoneId).hour.coerceIn(0, 23)
            hourlyTotals[hour] += h.screenTimeMs.coerceAtLeast(0L)
        }
        val peakHour = hourlyTotals.indices
            .maxByOrNull { hourlyTotals[it] }
            ?.takeIf { hourlyTotals[it] > 0L }

        val chronotype = computeChronotype(activeDailies, peakHour, zoneId)
        val attention = computeAttention(activeDailies, hourlyTotals)
        val music = computeMusic(musicLibrary, activeDailies.size, zoneId)
        val movement = computeMovement(activeDailies)

        return ProfilePortrait(
            totalTrackedDays = activeDailies.size,
            chronotype = chronotype,
            attention = attention,
            music = music,
            movement = movement
        )
    }

    private fun computeChronotype(
        dailies: List<DailySummaryEntity>,
        peakHour: Int?,
        zoneId: ZoneId
    ): ChronotypeInsight {
        val sleepStarts = mutableListOf<Int>()
        val sleepEnds = mutableListOf<Int>()
        val sleepDurations = mutableListOf<Long>()

        for (d in dailies) {
            val start = d.sleepStartMs ?: continue
            val end = d.sleepEndMs ?: continue
            val dur = end - start
            if (dur < 2L * 3_600_000L) continue
            sleepDurations += dur
            val sLocal = Instant.ofEpochMilli(start).atZone(zoneId)
            val sMinRaw = sLocal.hour * 60 + sLocal.minute
            // Center bedtime around midnight: 18:00..23:59 -> -360..-1, 00:00..17:59 -> 0..1079
            val sCentered = if (sMinRaw >= 18 * 60) sMinRaw - 24 * 60 else sMinRaw
            sleepStarts += sCentered

            val eLocal = Instant.ofEpochMilli(end).atZone(zoneId)
            sleepEnds += eLocal.hour * 60 + eLocal.minute
        }

        if (sleepStarts.size < MIN_NIGHTS_FOR_CHRONOTYPE) {
            return ChronotypeInsight(
                label = NA_LABEL,
                detail = "${sleepStarts.size} из $MIN_NIGHTS_FOR_CHRONOTYPE ночей",
                peakActivityHour = peakHour,
                sampleNights = sleepStarts.size
            )
        }

        val medStartCentered = medianInt(sleepStarts)
        val medStartClock = ((medStartCentered % 1440) + 1440) % 1440
        val medWakeClock = medianInt(sleepEnds)
        val avgSleep = sleepDurations.sum() / sleepDurations.size

        val label = when {
            medStartCentered >= 60 -> "сова"            // median bedtime >= 01:00
            medStartCentered >= -30 -> "поздний"        // 23:30 .. 00:59
            medStartCentered <= -150 && medWakeClock <= 7 * 60 + 30 -> "жаворонок" // <= 21:30 & wake <= 07:30
            else -> "ровный"
        }

        val detail = "сон ${formatClockMin(medStartClock)}–${formatClockMin(medWakeClock)}"

        return ChronotypeInsight(
            label = label,
            detail = detail,
            medianSleepStartMin = medStartClock,
            medianWakeMin = medWakeClock,
            avgSleepMs = avgSleep,
            peakActivityHour = peakHour,
            sampleNights = sleepStarts.size
        )
    }

    private fun computeAttention(
        dailies: List<DailySummaryEntity>,
        hourlyTotals: LongArray
    ): AttentionProfileInsight {
        val screenDays = dailies.filter { it.screenTimeMs > 0L }
        if (screenDays.size < MIN_DAYS_FOR_ATTENTION) {
            return AttentionProfileInsight(
                label = NA_LABEL,
                detail = "${screenDays.size} из $MIN_DAYS_FOR_ATTENTION дн.",
                sampleDays = screenDays.size
            )
        }

        val totalScreenMs = screenDays.sumOf { it.screenTimeMs }
        val avgScreenMs = totalScreenMs / screenDays.size
        val avgUnlocks = (screenDays.sumOf { it.unlockCount }.toDouble() / screenDays.size).roundToInt()
        val totalSwitches = screenDays.sumOf { it.appSwitchCount }
        val totalHours = (totalScreenMs.toDouble() / 3_600_000.0).coerceAtLeast(0.1)
        val switchesPerHour = ((totalSwitches / totalHours) * 10.0).roundToInt() / 10.0

        val totalHourly = hourlyTotals.sum()
        val nightMs = (0..5).sumOf { hourlyTotals[it] }
        val nightPct = if (totalHourly > 0L) ((nightMs * 100.0) / totalHourly).roundToInt() else null

        val avgSessionMs = if (avgUnlocks > 0) avgScreenMs / avgUnlocks else avgScreenMs
        val label = when {
            avgSessionMs >= 6L * 60_000L && switchesPerHour <= 18.0 -> "глубокий"
            avgSessionMs < 2L * 60_000L || switchesPerHour >= 36.0 -> "рваный"
            else -> "ровный"
        }
        val avgSessionMin = (avgSessionMs / 60_000L).toInt()
        val detail = if (avgSessionMin >= 1) {
            "заход ~${avgSessionMin}м · ${switchesPerHour.roundToInt()} смен/ч"
        } else {
            "${switchesPerHour.roundToInt()} смен/ч"
        }

        return AttentionProfileInsight(
            label = label,
            detail = detail,
            avgScreenTimeMs = avgScreenMs,
            avgSessionMs = avgSessionMs,
            avgUnlocksPerDay = avgUnlocks,
            avgSwitchesPerHour = switchesPerHour,
            nightSharePct = nightPct,
            sampleDays = screenDays.size
        )
    }

    private fun computeMusic(
        library: ListeningLibrary?,
        observedDays: Int,
        zoneId: ZoneId
    ): MusicPersonaInsight {
        if (library == null || library.failed) {
            return MusicPersonaInsight(label = NA_LABEL, detail = "нет записей медиа", observedDays = observedDays)
        }
        val tracks = library.tracks
        val totalStarts = tracks.sumOf { it.starts.coerceAtLeast(1) }
        val uniqueTracks = tracks.size
        val likedCount = tracks.count { it.liked }
        val peakHour = library.hourlyMs.indices
            .maxByOrNull { library.hourlyMs[it] }
            ?.takeIf { library.hourlyMs[it] > 0L }
        val topArtists = rankArtists(tracks, TrackOrder.TIME).take(4)
        val topTracks = library.select(TrackOrder.TIME, "").take(4)
        val volProfile = library.volumeProfile(zoneId).takeIf { it.hasData }

        if (library.totalMs < MIN_MUSIC_MS_FOR_PERSONA || totalStarts < MIN_MUSIC_STARTS_FOR_PERSONA || uniqueTracks == 0) {
            return MusicPersonaInsight(
                label = NA_LABEL,
                detail = "мало прослушиваний",
                totalListeningMs = library.totalMs,
                activeMusicDays = library.activeDays,
                observedDays = observedDays,
                peakHour = peakHour,
                uniqueTracks = uniqueTracks,
                likedCount = likedCount,
                topArtists = topArtists,
                topTracks = topTracks,
                volumeProfile = volProfile
            )
        }

        val repeatRatio = (totalStarts.toDouble() / uniqueTracks.toDouble())
        val uniqueShare = uniqueTracks.toDouble() / totalStarts.toDouble()
        val avgPerMusicDay = if (library.activeDays > 0) library.totalMs / library.activeDays else library.totalMs
        val nightHours = listOf(22, 23, 0, 1, 2, 3, 4)
        val nightMs = nightHours.sumOf { library.hourlyMs.getOrElse(it) { 0L } }
        val nightRatio = if (library.totalMs > 0L) nightMs.toDouble() / library.totalMs.toDouble() else 0.0
        val maxTrackStarts = tracks.maxOfOrNull { it.starts } ?: 0

        val label = when {
            repeatRatio >= 2.2 || maxTrackStarts >= 5 -> "репитер"
            nightRatio >= 0.42 -> "ночной"
            uniqueShare >= 0.72 && uniqueTracks >= 10 -> "искатель"
            avgPerMusicDay >= 60L * 60_000L -> "марафон"
            else -> "меломан"
        }

        val freqNote = if (observedDays > 0) {
            "${library.activeDays} из $observedDays дн."
        } else {
            "${library.activeDays} дн."
        }

        return MusicPersonaInsight(
            label = label,
            detail = freqNote,
            totalListeningMs = library.totalMs,
            activeMusicDays = library.activeDays,
            observedDays = observedDays,
            avgPerMusicDayMs = avgPerMusicDay,
            peakHour = peakHour,
            uniqueTracks = uniqueTracks,
            likedCount = likedCount,
            repeatRatio = (repeatRatio * 10.0).roundToInt() / 10.0,
            topArtists = topArtists,
            topTracks = topTracks,
            volumeProfile = volProfile
        )
    }

    private fun computeMovement(dailies: List<DailySummaryEntity>): MovementInsight {
        val stepDays = dailies.filter { it.steps > 0 }
        if (stepDays.size < MIN_DAYS_FOR_MOVEMENT) {
            return MovementInsight(sampleDays = stepDays.size)
        }
        val avg = (stepDays.sumOf { it.steps }.toDouble() / stepDays.size).roundToInt()
        val best = stepDays.maxOf { it.steps }
        return MovementInsight(avgStepsPerDay = avg, bestDaySteps = best, sampleDays = stepDays.size)
    }

    private fun medianInt(values: List<Int>): Int {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
    }

    internal fun formatClockMin(minutesOfDay: Int): String {
        val norm = ((minutesOfDay % 1440) + 1440) % 1440
        return String.format(Locale.US, "%02d:%02d", norm / 60, norm % 60)
    }
}
