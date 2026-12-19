package dev.kagami.telemetry

import dev.kagami.telemetry.collector.MediaNoiseFilter
import dev.kagami.telemetry.collector.MediaSessionAccumulator
import dev.kagami.telemetry.collector.MediaSessionMeta
import dev.kagami.telemetry.collector.MediaTrackKey
import dev.kagami.telemetry.data.db.DailySummaryEntity
import dev.kagami.telemetry.data.db.DayTimelineEventRow
import dev.kagami.telemetry.data.db.EventEntity
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.HourlySummaryEntity
import dev.kagami.telemetry.data.db.MediaSessionEventRow
import dev.kagami.telemetry.data.db.PackageEntity
import dev.kagami.telemetry.data.music.FavoriteTracksStore
import dev.kagami.telemetry.data.music.MediaArtCache
import dev.kagami.telemetry.data.music.PlaylistImporter
import dev.kagami.telemetry.data.music.listeningLibrary
import dev.kagami.telemetry.data.profile.KagamiBadgeEngine
import dev.kagami.telemetry.data.profile.NA_LABEL
import dev.kagami.telemetry.data.profile.ProfileInsightsEngine
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.sync.DualScreenAnalyzer
import dev.kagami.telemetry.ui.components.RecordingMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class ProfileInsightsTest {

    private val zone = ZoneOffset.UTC
    private val baseDay = LocalDate.of(2026, 12, 19)
    private val midnight = baseDay.atStartOfDay(zone).toInstant().toEpochMilli()

    @Test
    fun returnsHonestNaWhenDataIsInsufficient() {
        val portrait = ProfileInsightsEngine.build(
            dailies = emptyList(),
            hourlies = emptyList(),
            musicLibrary = null,
            zoneId = zone
        )
        assertEquals(0, portrait.totalTrackedDays)
        assertEquals(NA_LABEL, portrait.chronotype.label)
        assertFalse(portrait.chronotype.hasData)
        assertEquals(NA_LABEL, portrait.attention.label)
        assertFalse(portrait.attention.hasData)
        assertEquals(NA_LABEL, portrait.music.label)
        assertFalse(portrait.music.hasData)
        assertFalse(portrait.movement.hasData)
    }

    @Test
    fun classifiesNightOwlAndMusicRepeaterCorrectly() {
        val dailies = (0L..3L).map { offset ->
            val d = baseDay.minusDays(offset)
            val dStart = d.atStartOfDay(zone).toInstant().toEpochMilli()
            // Bedtime at 01:30 UTC, wake at 09:00 UTC -> 7.5h sleep -> "сова"
            val sleepStart = dStart + 90L * 60_000L
            val sleepEnd = dStart + 540L * 60_000L
            DailySummaryEntity(
                dayKey = d.toString(),
                tzOffsetMin = 0,
                screenTimeMs = 4L * 3_600_000L,
                unlockCount = 30,
                appSwitchCount = 40,
                steps = 6500,
                sleepStartMs = sleepStart,
                sleepEndMs = sleepEnd
            )
        }
        val hourlies = listOf(
            HourlySummaryEntity(
                hourStartMs = midnight + 23L * 3_600_000L,
                tzOffsetMin = 0,
                screenTimeMs = 45L * 60_000L,
                unlockCount = 4,
                appSwitchCount = 8,
                steps = 120
            )
        )
        val players = mapOf(1L to PackageEntity(id = 1L, pkgName = "com.skiy.lane", label = "Lane"))
        // 6 plays of same track (30 min total) -> "репитер"
        val musicEvents = (1L..6L).map { idx ->
            EventEntity(
                tsMs = midnight + idx * 600_000L,
                tzOffsetMin = 0,
                kind = EventKind.MEDIA_SESSION,
                pkgId = 1L,
                valInt = 300_000L,
                metaJson = MediaSessionAccumulator.encodeMeta(MediaSessionMeta("Artist", "Fav Track"))
            )
        }
        val favKey = FavoriteTracksStore.canonicalTrackKey("Artist", "Fav Track")!!
        val lib = listeningLibrary(
            hot = musicEvents,
            cold = emptyList(),
            players = players,
            archiveErrors = 0,
            from = midnight,
            until = midnight + 86_400_000L,
            zone = zone,
            favoriteKeys = setOf(favKey)
        )

        assertTrue("Persisted favorite key must mark track as liked even without live flag", lib.tracks.single().liked)

        val portrait = ProfileInsightsEngine.build(dailies, hourlies, lib, zone)
        assertEquals("сова", portrait.chronotype.label)
        assertEquals(23, portrait.chronotype.peakActivityHour)
        assertEquals("глубокий", portrait.attention.label)
        assertEquals("репитер", portrait.music.label)
        assertEquals(1, portrait.music.likedCount)
        assertEquals(6500, portrait.movement.avgStepsPerDay)
    }

    @Test
    fun hourlyRhythmPopulatesAppsTrackAndSleepWindow() {
        val h14Start = midnight + 14L * 3_600_000L
        val rows = listOf(
            DayTimelineEventRow(
                tsMs = h14Start + 20L * 60_000L,
                kind = EventKind.ACTIVITY_PAUSED,
                pkgId = 1L,
                pkgName = "org.telegram.messenger",
                valInt = 15L * 60_000L
            ),
            DayTimelineEventRow(
                tsMs = h14Start + 35L * 60_000L,
                kind = EventKind.KEYGUARD_HIDDEN,
                pkgId = null,
                pkgName = null,
                valInt = null
            )
        )
        val media = listOf(
            MediaSessionEventRow(
                tsMs = h14Start + 25L * 60_000L,
                pkgName = "com.skiy.lane",
                label = "Lane",
                valInt = 4L * 60_000L,
                metaJson = MediaSessionAccumulator.encodeMeta(MediaSessionMeta("Artist", "Night Song"))
            )
        )
        val sleepStart = midnight + 2L * 3_600_000L
        val sleepEnd = midnight + 6L * 3_600_000L

        val buckets = TelemetryRepository.buildHourlyRhythm(
            rows = rows,
            dayStartMs = midnight,
            packageLabels = mapOf("org.telegram.messenger" to "Telegram"),
            mediaSessions = media,
            sleepWindow = sleepStart to sleepEnd
        )

        assertTrue(buckets[3].inSleepWindow)
        assertFalse(buckets[14].inSleepWindow)
        assertEquals("telegram", buckets[14].topApps.first().label)
        assertEquals(15L * 60_000L, buckets[14].topApps.first().durationMs)
        assertNotNull(buckets[14].topTrack)
        assertEquals("Night Song", buckets[14].topTrack?.title)
        assertEquals(4L * 60_000L, buckets[14].mediaMs)
    }

    @Test
    fun recordingMaskHidesSensitiveNetworkInfoOnly() {
        assertEquals("192.168.1.10:8765", RecordingMask.lanAddress("192.168.1.10", 8765, false))
        assertEquals(RecordingMask.MASKED_HOST, RecordingMask.lanAddress("192.168.1.10", 8765, true))
        assertEquals("#abcdef…", RecordingMask.wifiHash("abcdef123456", false))
        assertEquals(RecordingMask.MASKED_HASH, RecordingMask.wifiHash("abcdef123456", true))
        assertTrue(RecordingMask.deviceSummary("realme", "RMX3706", 36, true).contains("скрыто"))
        assertFalse(RecordingMask.deviceSummary("realme", "RMX3706", 36, true).contains("RMX3706"))
    }

    @Test
    fun mediaArtKeyNormalizesCaseAndWhitespace() {
        val k1 = MediaArtCache.artKey("  Artist ", "Song Title", "com.skiy.lane")
        val k2 = MediaArtCache.artKey("artist", "song title", "com.other")
        assertNotNull(k1)
        assertEquals(k1, k2)
        assertNull(MediaArtCache.artKey("Artist", "   ", "com.skiy.lane"))
    }

    @Test
    fun mediaNoiseFilterExcludesMessengerVoiceNotesAndKeepsMusic() {
        assertTrue(MediaNoiseFilter.isNonMusicVoiceOrCall("org.telegram.messenger", "Сегодня в 14:20", "Alex", null))
        assertTrue(MediaNoiseFilter.isNonMusicVoiceOrCall("org.telegram.messenger", "18 дек. в 19:05", "Alex", null))
        assertTrue(MediaNoiseFilter.isNonMusicVoiceOrCall("com.whatsapp", null, "Голосовое сообщение", null))
        assertTrue(MediaNoiseFilter.isNonMusicVoiceOrCall("org.telegram.messenger", "", "Видеосообщение", null))
        assertTrue(MediaNoiseFilter.isNonMusicVoiceOrCall("com.radolyn.ayugram", null, "Contact Name", null))

        // Real music in music player or tagged MP3 in messenger stays allowed
        assertFalse(MediaNoiseFilter.isNonMusicVoiceOrCall("com.skiy.lane", "Artist", "Track", "Album"))
        assertFalse(MediaNoiseFilter.isNonMusicVoiceOrCall("org.telegram.messenger", "Boards of Canada", "Roygbiv", "MHTRTC"))

        val apps = mapOf(
            1L to PackageEntity(id = 1L, pkgName = "org.telegram.messenger", label = "Telegram"),
            2L to PackageEntity(id = 2L, pkgName = "com.skiy.lane", label = "Lane")
        )
        val rows = listOf(
            EventEntity(
                tsMs = midnight + 60_000L, tzOffsetMin = 0, kind = EventKind.MEDIA_SESSION,
                pkgId = 1L, valInt = 35_000L,
                metaJson = MediaSessionAccumulator.encodeMeta(MediaSessionMeta("Сегодня в 12:15", "Friend"))
            ),
            EventEntity(
                tsMs = midnight + 240_000L, tzOffsetMin = 0, kind = EventKind.MEDIA_SESSION,
                pkgId = 2L, valInt = 120_000L,
                metaJson = MediaSessionAccumulator.encodeMeta(MediaSessionMeta("Artist", "Real Song"))
            )
        )
        val lib = listeningLibrary(rows, emptyList(), apps, 0, midnight, midnight + 86_400_000L, zone)
        assertEquals(1, lib.tracks.size)
        assertEquals("Real Song", lib.tracks.single().title)
        assertEquals(120_000L, lib.totalMs)
    }

    @Test
    fun playlistImporterParsesCsvTxtM3uAndMatchesPrimaryArtist() {
        val csv = """
            #,Artist,Title,VideoTimeSec
            1,ArtistOne,Track One - Slowed Down,0.0
            2,"LeadArtist, GuestOne, GuestTwo",Collab Song,0.5
            3,ArtistOne,Track One - Slowed Down,1.0
        """.trimIndent()
        val csvRes = PlaylistImporter.parse(csv, "playlist.csv")
        assertEquals("csv", csvRes.format)
        assertEquals(2, csvRes.tracks.size)
        assertEquals("LeadArtist, GuestOne, GuestTwo", csvRes.tracks[1].artist)
        assertEquals("Track One - Slowed Down", csvRes.tracks[0].title)

        val txt = """
            ArtistA - First Song - Remix
            1. ArtistB — Second Song
            - ArtistC – Third Song
        """.trimIndent()
        val txtRes = PlaylistImporter.parse(txt, "tracks.txt")
        assertEquals("txt", txtRes.format)
        assertEquals(3, txtRes.tracks.size)
        assertEquals("First Song - Remix", txtRes.tracks[0].title)
        assertEquals("ArtistB", txtRes.tracks[1].artist)

        val m3u = """
            #EXTM3U
            #EXTINF:210,SynthArtist - Night Drive
            /music/night.mp3
        """.trimIndent()
        val m3uRes = PlaylistImporter.parse(m3u, "favs.m3u")
        assertEquals("m3u", m3uRes.format)
        assertEquals(1, m3uRes.tracks.size)
        assertEquals("SynthArtist", m3uRes.tracks.single().artist)

        // Primary artist fallback matching for multi-artist imported tracks
        val favKeys = setOfNotNull(
            FavoriteTracksStore.canonicalTrackKey("LeadArtist, GuestOne", "Collab Song"),
            FavoriteTracksStore.primaryArtistTrackKey("LeadArtist, GuestOne", "Collab Song")
        )
        assertTrue(FavoriteTracksStore.matchesFavoriteSet("LeadArtist", "Collab Song", favKeys))
        assertTrue(FavoriteTracksStore.matchesFavoriteSet("LeadArtist, GuestOne", "Collab Song", favKeys))
    }

    @Test
    fun mediaAccumulatorTracksAverageAndPeakVolume() {
        val acc = MediaSessionAccumulator()
        val track = MediaTrackKey("com.skiy.lane", "Artist", "Loud Song", "LP", 200_000L)
        acc.onPlaybackUpdate("com.skiy.lane", true, false, track, "bluetooth", 0L, 0L, false, 60, 9, 15)
        acc.onVolumeSample("com.skiy.lane", 90, 14, 15)
        val done = acc.onSessionRemoved("com.skiy.lane", 40_000L)!!
        assertEquals(75, done.meta.volumePct)
        assertEquals(90, done.meta.volumePeakPct)
        assertEquals(14, done.meta.volumeStep)
        assertEquals(15, done.meta.volumeMax)

        val apps = mapOf(1L to PackageEntity(id = 1L, pkgName = "com.skiy.lane", label = "Lane"))
        val row = EventEntity(
            tsMs = midnight + 60_000L, tzOffsetMin = 0, kind = EventKind.MEDIA_SESSION,
            pkgId = 1L, valInt = done.playedMs,
            metaJson = MediaSessionAccumulator.encodeMeta(done.meta)
        )
        val lib = listeningLibrary(listOf(row), emptyList(), apps, 0, midnight, midnight + 86_400_000L, zone)
        assertEquals(75, lib.tracks.single().avgVolumePct)
        assertEquals(90, lib.tracks.single().peakVolumePct)
    }

    @Test
    fun dualScreenAnalyzerSeparatesPhonePcAndSimultaneousOverlap() {
        val h10 = midnight + 10L * 3_600_000L
        // PC active 10:00..10:40 (40m), Phone active 10:30..10:50 (20m) -> overlap 10m, union 50m
        val split = DualScreenAnalyzer.computeFromIntervals(
            phoneRaw = listOf((h10 + 30L * 60_000L) to (h10 + 50L * 60_000L)),
            pcRaw = listOf(h10 to (h10 + 40L * 60_000L)),
            dayStartMs = midnight,
            dayEndMs = midnight + 86_400_000L
        )
        assertEquals(40L * 60_000L, split.pcTotalMs)
        assertEquals(20L * 60_000L, split.phoneTotalMs)
        assertEquals(10L * 60_000L, split.overlapMs)
        assertEquals(30L * 60_000L, split.pcOnlyMs)
        assertEquals(10L * 60_000L, split.phoneOnlyMs)
        assertEquals(50L * 60_000L, split.unionTotalMs)
        assertEquals(40L * 60_000L, split.pcHourlyMs[10])
        assertEquals(10L * 60_000L, split.overlapHourlyMs[10])
    }

    @Test
    fun badgeEngineEvaluatesDifficultyTiersAndUnlocks() {
        val emptyPortrait = ProfileInsightsEngine.build(emptyList(), emptyList(), null, zone)
        val badges = KagamiBadgeEngine.evaluate(
            portrait = emptyPortrait,
            musicLibrary = null,
            importedPlaylistCount = 150,
            pcPayload = null,
            maxDailyOverlapMs = 70L * 60_000L
        )
        val collector = badges.first { it.id == "collector" }
        val dual = badges.first { it.id == "dual_screen" }
        val month = badges.first { it.id == "mirror_month" }
        assertTrue(collector.unlocked)
        assertTrue(dual.unlocked)
        assertFalse(month.unlocked)
    }
}
