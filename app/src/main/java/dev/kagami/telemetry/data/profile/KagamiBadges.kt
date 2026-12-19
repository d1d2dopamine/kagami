package dev.kagami.telemetry.data.profile

import dev.kagami.telemetry.data.music.ListeningLibrary
import dev.kagami.telemetry.sync.PcActivityPayloadDto

enum class BadgeDifficulty(val level: Int, val labelRu: String, val signalTag: String) {
    BASE(1, "базовый", "TIER I"),
    RARE(2, "редкий", "TIER II"),
    HARD(3, "сложный", "TIER III"),
    LEGEND(4, "легендарный", "TIER IV")
}

data class KagamiBadge(
    val id: String,
    val title: String,
    val subtitle: String,
    val difficulty: BadgeDifficulty,
    val unlocked: Boolean,
    val progress: Float,
    val metricText: String,
    val artAssetName: String
)

/**
 * Pure local badge evaluator. Zero circulation/supply counters, zero social features —
 * strictly personal behavioral milestones with honest difficulty tiers and progress.
 *
 * Ready for custom 3D artwork drops: place PNG images at `app/src/main/assets/badges/<artAssetName>`
 * and [dev.kagami.telemetry.ui.components.Badge3DViewerSheet] renders them with layered 3D depth.
 */
object KagamiBadgeEngine {

    fun evaluate(
        portrait: ProfilePortrait,
        musicLibrary: ListeningLibrary?,
        importedPlaylistCount: Int = 0,
        pcPayload: PcActivityPayloadDto? = null,
        maxDailyOverlapMs: Long = 0L
    ): List<KagamiBadge> {
        val tracks = musicLibrary?.tracks.orEmpty()
        val maxStarts = tracks.maxOfOrNull { it.starts } ?: 0
        val peakVol = tracks.mapNotNull { it.peakVolumePct }.maxOrNull() ?: 0
        val nightMusicMs = listOf(0, 1, 2, 3, 4).sumOf { musicLibrary?.hourlyMs?.getOrElse(it) { 0L } ?: 0L }
        val catalogSize = maxOf(tracks.size, importedPlaylistCount)
        val pcDays = pcPayload?.days?.size ?: 0
        val bestSteps = portrait.movement.bestDaySteps ?: 0

        return listOf(
            KagamiBadge(
                id = "on_repeat",
                title = "На репите",
                subtitle = "Один трек ≥ 5 запусков",
                difficulty = BadgeDifficulty.BASE,
                unlocked = maxStarts >= 5,
                progress = (maxStarts / 5f).coerceIn(0f, 1f),
                metricText = "макс. $maxStarts из 5 запусков",
                artAssetName = "badge_on_repeat.png"
            ),
            KagamiBadge(
                id = "max_volume",
                title = "На максимуме",
                subtitle = "Музыка на громкости ≥ 85%",
                difficulty = BadgeDifficulty.RARE,
                unlocked = peakVol >= 85,
                progress = (peakVol / 85f).coerceIn(0f, 1f),
                metricText = if (peakVol > 0) "пик $peakVol%" else "пока нет замеров",
                artAssetName = "badge_max_volume.png"
            ),
            KagamiBadge(
                id = "night_soundtrack",
                title = "Ночной звук",
                subtitle = "≥ 60 мин музыки после полуночи",
                difficulty = BadgeDifficulty.RARE,
                unlocked = nightMusicMs >= 60L * 60_000L,
                progress = (nightMusicMs.toFloat() / (60f * 60_000f)).coerceIn(0f, 1f),
                metricText = "${nightMusicMs / 60_000L} из 60 мин (00–05)",
                artAssetName = "badge_night_soundtrack.png"
            ),
            KagamiBadge(
                id = "dual_screen",
                title = "Два экрана",
                subtitle = "ПК + телефон одновременно ≥ 60 мин",
                difficulty = BadgeDifficulty.RARE,
                unlocked = maxDailyOverlapMs >= 60L * 60_000L,
                progress = (maxDailyOverlapMs.toFloat() / (60f * 60_000f)).coerceIn(0f, 1f),
                metricText = if (pcDays == 0) "свяжите ПК по LAN" else "пик ${maxDailyOverlapMs / 60_000L} из 60 мин",
                artAssetName = "badge_dual_screen.png"
            ),
            KagamiBadge(
                id = "night_owl",
                title = "Ночной дозор",
                subtitle = "Хронотип «сова» (≥ 3 ночей)",
                difficulty = BadgeDifficulty.HARD,
                unlocked = portrait.chronotype.label == "сова",
                progress = if (portrait.chronotype.label == "сова") 1f
                else (portrait.chronotype.sampleNights / 3f).coerceIn(0f, 0.85f),
                metricText = portrait.chronotype.detail,
                artAssetName = "badge_night_owl.png"
            ),
            KagamiBadge(
                id = "deep_focus",
                title = "Глубокий фокус",
                subtitle = "Средняя сессия ≥ 6м и ≤ 18 перекл./ч",
                difficulty = BadgeDifficulty.HARD,
                unlocked = portrait.attention.label == "глубокий",
                progress = if (portrait.attention.label == "глубокий") 1f
                else (portrait.attention.sampleDays / 3f).coerceIn(0f, 0.7f),
                metricText = portrait.attention.detail,
                artAssetName = "badge_deep_focus.png"
            ),
            KagamiBadge(
                id = "collector",
                title = "Коллекционер",
                subtitle = "100+ треков в каталоге или списке",
                difficulty = BadgeDifficulty.HARD,
                unlocked = catalogSize >= 100,
                progress = (catalogSize / 100f).coerceIn(0f, 1f),
                metricText = "$catalogSize из 100 треков",
                artAssetName = "badge_collector.png"
            ),
            KagamiBadge(
                id = "ten_k_steps",
                title = "10K шагов",
                subtitle = "Пройти ≥ 10 000 шагов за день",
                difficulty = BadgeDifficulty.HARD,
                unlocked = bestSteps >= 10_000,
                progress = (bestSteps / 10_000f).coerceIn(0f, 1f),
                metricText = "рекорд $bestSteps из 10 000",
                artAssetName = "badge_ten_k_steps.png"
            ),
            KagamiBadge(
                id = "mirror_month",
                title = "Месяц в зеркале",
                subtitle = "30 дней непрерывной телеметрии",
                difficulty = BadgeDifficulty.LEGEND,
                unlocked = portrait.totalTrackedDays >= 30,
                progress = (portrait.totalTrackedDays / 30f).coerceIn(0f, 1f),
                metricText = "${portrait.totalTrackedDays} из 30 дней",
                artAssetName = "badge_mirror_month.png"
            )
        ).sortedWith(compareByDescending<KagamiBadge> { it.unlocked }.thenByDescending { it.difficulty.level })
    }
}
