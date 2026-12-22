package dev.kagami.telemetry

import dev.kagami.telemetry.collector.*
import dev.kagami.telemetry.data.db.*
import dev.kagami.telemetry.data.export.MediaTrackExporter
import dev.kagami.telemetry.data.music.*
import org.junit.Assert.*
import kotlinx.coroutines.runBlocking
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class ListeningTest {
    private val song = MediaTrackKey("player", "Artist", "Song", null, 240_000L)
    private val acc = MediaSessionAccumulator()

    @Test fun checkpointsKeepOneStartAndCompletionAcrossViews() {
        fun part(end: Long, ms: Long, continuation: Boolean) = event("Song", end, ms).copy(
            metaJson = MediaSessionAccumulator.encodeMeta(MediaSessionMeta("Artist", "Song",
                trackDurMs = 100_000L, isCheckpoint = continuation)))
        val rows = listOf(part(50000, 50000, false), part(100000, 50000, true), part(200000, 100000, false))
        val exported = MediaTrackExporter.aggregateTracks(rows, players).single()
        val ui = MediaTrackExporter.aggregatePlayedTracksForUi(rows.map {
            MediaSessionEventRow(it.tsMs, "player", "Player", it.valInt, it.metaJson)
        }).single()
        val library = listeningLibrary(rows, emptyList(), players, 0, midnight, midnight + 86400000L, ZoneOffset.UTC)
        assertEquals(2, library.tracks.single().starts)
        assertEquals(2, exported.playCount)
        assertEquals(2, ui.playCount)
        assertEquals(2, ui.maxConsecutivePlays)
        assertEquals(2, ui.completedCount)
        assertEquals(2, exported.completedCount)
        assertEquals(200000L, ui.totalPlayedMs)
        assertEquals(100, ui.avgCompletionPct)
        assertEquals(0, MediaTrackExporter.aggregateTracks(listOf(rows[1]), players).single().playCount)
    }

    @Test fun seekAndBriefPauseAreNotRepeats() {
        fun play(t: Long, pos: Long) =
            acc.onPlaybackUpdate("player", true, false, song, "wired", t, pos)
        play(0, 0)
        play(45_000, 45_000)
        assertTrue(play(46_000, 5_000).isEmpty())
        acc.onPlaybackUpdate("player", false, false, song, "wired", 56_000, 15_000)
        assertTrue(acc.flushExpiredPaused(62_000).isEmpty())
        assertTrue(play(62_000, 15_000).isEmpty())
        assertEquals(66_000L, acc.onSessionRemoved("player", 72_000)!!.playedMs)
    }

    @Test fun pauseEndsAtLastSoundAndLateMetadataDoesNotLoseTime() {
        acc.onPlaybackUpdate("player", true, false, song.copy(album = null), "wired", 0)
        assertTrue(acc.onPlaybackUpdate("player", true, false, song.copy(album = "LP"), "wired", 6000).isEmpty())
        acc.onPlaybackUpdate("player", false, false, song.copy(album = "LP"), "wired", 10_000)
        val session = acc.onSessionRemoved("player", 20_000)!!
        assertEquals(10_000L, session.endTsMs)
        assertEquals(10_000L, session.playedMs)
        assertEquals("LP", session.meta.album)
    }

    private val day = LocalDate.of(2026, 12, 19)
    private val midnight = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun event(title: String?, offset: Long, duration: Long = 30_000L, kind: Int = EventKind.MEDIA_SESSION) =
        EventEntity(tsMs = midnight + offset, tzOffsetMin = 0, kind = kind, pkgId = 1, valInt = duration,
            metaJson = MediaSessionAccumulator.encodeMeta(MediaSessionMeta("Artist", title)))
    private val players = mapOf(1L to PackageEntity(id = 1, pkgName = "player", label = "Player"))

    @Test fun librarySeparatesUnidentifiedAndQueueAndKeepsHistoryAcrossArchiveOverlap() {
        val a = event("Song", 60_000)
        val rows = listOf(a, event(" SONG ", 160_000), event("Other", 300_000, 100_000),
            event(null, 500_000), event("Next", 580_000, kind = EventKind.MEDIA_QUEUE_DISCOVERY))
        val library = listeningLibrary(rows, listOf(a), players, 0, midnight, midnight + 86400000L, ZoneOffset.UTC)
        assertEquals(190_000L, library.totalMs)
        assertEquals(1, library.unidentified)
        assertEquals(2, library.tracks.size)
        assertEquals("Other", library.select(TrackOrder.TIME, "").first().title)
        val top = library.select(TrackOrder.COUNT, "").first()
        assertEquals(2, top.sessions.size)
        assertEquals(60_000L, top.totalMs)
        assertEquals(160_000L, top.sessions.first().endMs - midnight)
        assertEquals(listOf(top), library.select(TrackOrder.RECENT, "artIST song"))
        assertTrue(library.select(TrackOrder.TIME, "missing").isEmpty())
    }

    @Test fun crossingMidnightSplitsMinutesAndCountsOneStart() {
        val rows = listOf(event("Song", 120_000L, 240_000L))
        fun window(start: Long) = listeningLibrary(rows, emptyList(), players, 0, start, start + 86400000L, ZoneOffset.UTC)
        val yesterday = window(midnight - 86400000L)
        val today = window(midnight)
        assertEquals(120_000L, yesterday.totalMs)
        assertEquals(120_000L, today.totalMs)
        assertEquals(1, yesterday.tracks.single().starts)
        assertEquals(0, today.tracks.single().starts)
        assertEquals(0, MediaTrackExporter.aggregateTracks(rows, players).single().completedCount)
    }

    @Test fun lateEveningDataInvalidatesNextDaysSleep() {
        val hours = listOf(1L, 2L, 21L).map { midnight + it * 3600000L }
        assertEquals(setOf(day, day.plusDays(1)), affectedSummaryDays(hours, ZoneOffset.UTC))
        assertEquals(setOf(day), affectedSummaryDays(hours.take(2), ZoneOffset.UTC))
        assertTrue(affectedSummaryDays(emptyList(), ZoneOffset.UTC).isEmpty())
    }

    @Test fun archivedQueueIsExcludedAndDamagedArchiveIsRejected() = runBlocking {
        val file = File.createTempFile("listening", ".jsonl.gz")
        try {
            GZIPOutputStream(file.outputStream()).bufferedWriter().use {
                it.write("""{"t":123000,"z":0,"k":60,"p":1,"v":12000}""")
                it.newLine()
                it.write("""{"t":124000,"z":0,"k":61,"p":1,"v":0}""")
            }
            val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                .joinToString("") { "%02x".format(it) }
            val index = ArchiveIndexEntity("2026-01", file.name, 2, file.length(), hash, 0)
            assertEquals(12000L, readArchivedSessions(file, index).single().valInt)
            val bad = runCatching { readArchivedSessions(file, index.copy(sha256 = "wrong")) }
            assertTrue(bad.isFailure)
        } finally {
            file.delete()
        }
    }

    @Test fun pauseOverMidnightHasNoPhantomPlayback() {
        acc.onPlaybackUpdate("player", true, false, song, "wired", midnight - 20_000)
        acc.onPlaybackUpdate("player", false, false, song, "wired", midnight - 10_000)
        acc.onPlaybackUpdate("player", true, false, song, "wired", midnight + 5_000)
        val session = acc.onSessionRemoved("player", midnight + 25_000)!!
        val json = MediaSessionAccumulator.encodeMeta(session.meta)
        val row = event("Song", 25_000L, session.playedMs).copy(metaJson = json)
        val yesterday = listeningLibrary(listOf(row), emptyList(), players, 0, 0, midnight, ZoneOffset.UTC)
        val today = listeningLibrary(listOf(row), emptyList(), players, 0, midnight, Long.MAX_VALUE, ZoneOffset.UTC)
        assertEquals(10_000L, yesterday.totalMs)
        assertEquals(20_000L, today.totalMs)
        assertEquals(30_000L, session.playedMs)
        assertEquals(10_000L, yesterday.hourlyMs[23])
        assertEquals(20_000L, today.hourlyMs[0])
        assertEquals(0, today.select(TrackOrder.TIME, "", likedOnly = true).size)
    }

    @Test fun artistRankingCombinesPlayersAndKeepsRealTrackRows() {
        val apps = players + (2L to PackageEntity(id = 2L, pkgName = "second", label = "Two"))
        fun named(name: String?, title: String, end: Long, ms: Long, pkg: Long = 1L) =
            event(title, end, ms).copy(pkgId = pkg,
                metaJson = MediaSessionAccumulator.encodeMeta(MediaSessionMeta(name, title)))
        val rows = listOf(
            named("Anna", "Song", 100_000, 30_000),
            named(" ANNA ", "Song", 200_000, 10_000, 2),
            named("Anna", "Live version", 300_000, 30_000),
            named("Ann", "Other", 400_000, 90_000),
            named(null, "No artist", 500_000, 60_000)
        )
        val library = listeningLibrary(rows, emptyList(), apps, 0, midnight, Long.MAX_VALUE, ZoneOffset.UTC)
        val ranked = rankArtists(library.tracks, TrackOrder.COUNT)
        assertEquals(2, ranked.size)
        assertEquals(3, ranked.first().starts)
        assertEquals(3, ranked.first().tracks.size)
        assertEquals(70_000L, ranked.first().totalMs)
        assertEquals("Ann", rankArtists(library.tracks, TrackOrder.TIME).first().name)
        assertEquals("Ann", rankArtists(library.tracks, TrackOrder.RECENT).first().name)
    }

    @Test fun playerFilterAlsoChangesTimeUnknownCountAndRhythm() {
        val apps = players + (2L to PackageEntity(id = 2L, pkgName = "com.google.android.youtube", label = "YT"))
        val rows = listOf(event("Audio", 3_630_000, 90_000),
            event("Video", 4_000_000, 60_000).copy(pkgId = 2),
            event(null, 5_000_000, 30_000).copy(pkgId = 2))
        fun window(filter: String) = listeningLibrary(rows, emptyList(), apps, 0, midnight, Long.MAX_VALUE,
            ZoneOffset.UTC, filter)
        val audio = window(SOURCE_NO_VIDEO)
        assertEquals(listOf(60_000L, 30_000L), audio.hourlyMs.take(2))
        assertEquals(0, audio.unidentified)
        assertEquals(1, window(SOURCE_VIDEO).unidentified)
        assertEquals(90_000L, window("com.google.android.youtube").totalMs)
        val all = window(SOURCE_ALL)
        assertEquals(180_000L, all.hourlyMs.sum())
        assertEquals(all.totalMs, audio.totalMs + window(SOURCE_VIDEO).totalMs)
        assertEquals(2, audio.players.size)
    }

    @Test fun rhythmCoversBothRepeatedHoursAtDaylightSavingBoundary() {
        val zone = java.time.ZoneId.of("Europe/Berlin")
        val end = java.time.Instant.parse("2026-10-25T02:00:00Z").toEpochMilli()
        val row = event("DST", end - midnight, 7_200_000)
        val all = listeningLibrary(listOf(row), emptyList(), players, 0, 0, Long.MAX_VALUE, zone)
        assertEquals(7_200_000L, all.hourlyMs[2])
        assertEquals(all.totalMs, all.hourlyMs.sum())
    }

    @Test fun archiveWindowKeepsAdjacentMonthAtMidnight() {
        val first = LocalDate.of(2026, 12, 31)
        assertTrue(relevantArchive("2027-01", first, first))
        assertTrue(relevantArchive("2026-12", first, first))
        assertFalse(relevantArchive("2026-10", first, first))
        assertTrue(relevantArchive("unexpected", first, first))
    }

    @Test fun mediaContentClassifierSeparatesBrowserMoviesAndVideoAppsFromMusic() {
        // Music players stay MUSIC
        assertEquals(MediaContentKind.MUSIC, MediaContentClassifier.classify("com.skiy.lane", "Artist", "Song"))
        assertEquals(MediaContentKind.MUSIC, MediaContentClassifier.classify("com.spotify.music", "Artist", "Song"))
        assertEquals(MediaContentKind.MUSIC, MediaContentClassifier.classify("ru.yandex.music", "Artist", "Song"))
        assertEquals(MediaContentKind.MUSIC, MediaContentClassifier.classify("com.google.android.apps.youtube.music", "Artist", "Song"))

        // Video, cinema, streaming, short-video, and browser movies are VIDEO
        assertEquals(MediaContentKind.VIDEO, MediaContentClassifier.classify("com.google.android.youtube", "Channel", "Video"))
        assertEquals(MediaContentKind.VIDEO, MediaContentClassifier.classify("com.android.chrome", "hdrezka.ag", "Интерстеллар смотреть онлайн"))
        assertEquals(MediaContentKind.VIDEO, MediaContentClassifier.classify("org.mozilla.firefox", "lordfilm.tv", "Dune Part Two"))
        assertEquals(MediaContentKind.VIDEO, MediaContentClassifier.classify("com.yandex.browser", "", "Фильм 2026"))
        assertEquals(MediaContentKind.VIDEO, MediaContentClassifier.classify("com.heytap.browser", "kinogo.biz", "Сериал 1 сезон 2 серия"))
        assertEquals(MediaContentKind.VIDEO, MediaContentClassifier.classify("ru.kinopoisk", "", "Начало"))
        assertEquals(MediaContentKind.VIDEO, MediaContentClassifier.classify("org.videolan.vlc", "", "movie_1080p.mkv"))
        assertEquals(MediaContentKind.VIDEO, MediaContentClassifier.classify("tv.twitch.android.app", "Streamer", "Live"))
        assertEquals(MediaContentKind.VIDEO, MediaContentClassifier.classify("com.zhiliaoapp.musically", "Creator", "Clip"))

        // Explicit web-music host inside a browser still counts as MUSIC
        assertEquals(MediaContentKind.MUSIC, MediaContentClassifier.classify("com.android.chrome", "music.yandex.ru", "Track Name"))
        assertEquals(MediaContentKind.MUSIC, MediaContentClassifier.classify("com.android.chrome", "open.spotify.com", "Track Name"))

        // Messenger shared video vs shared music
        assertEquals(MediaContentKind.VIDEO, MediaContentClassifier.classify("org.telegram.messenger", "Chat", "clip_1080p.mp4"))
        assertEquals(MediaContentKind.MUSIC, MediaContentClassifier.classify("org.telegram.messenger", "Artist", "Song Title", "Album", 210_000L))
    }

    @Test fun listeningLibrarySeparatesMusicAndVideoEvenWithinSameBrowserAndNeverLikesVideo() {
        val apps = mapOf(
            1L to PackageEntity(id = 1L, pkgName = "com.skiy.lane", label = "Lane"),
            2L to PackageEntity(id = 2L, pkgName = "com.android.chrome", label = "Chrome"),
            3L to PackageEntity(id = 3L, pkgName = "ru.kinopoisk", label = "Кинопоиск")
        )
        val rows = listOf(
            EventEntity(
                tsMs = midnight + 120_000L, tzOffsetMin = 0, kind = EventKind.MEDIA_SESSION, pkgId = 1L, valInt = 90_000L,
                metaJson = MediaSessionAccumulator.encodeMeta(MediaSessionMeta("Artist", "Favorite Song", liked = true))
            ),
            EventEntity(
                tsMs = midnight + 300_000L, tzOffsetMin = 0, kind = EventKind.MEDIA_SESSION, pkgId = 2L, valInt = 180_000L,
                metaJson = MediaSessionAccumulator.encodeMeta(MediaSessionMeta("hdrezka.ag", "Favorite Song", liked = true))
            ),
            EventEntity(
                tsMs = midnight + 500_000L, tzOffsetMin = 0, kind = EventKind.MEDIA_SESSION, pkgId = 2L, valInt = 60_000L,
                metaJson = MediaSessionAccumulator.encodeMeta(MediaSessionMeta("music.yandex.ru", "Web Song"))
            ),
            EventEntity(
                tsMs = midnight + 700_000L, tzOffsetMin = 0, kind = EventKind.MEDIA_SESSION, pkgId = 3L, valInt = 240_000L,
                metaJson = MediaSessionAccumulator.encodeMeta(MediaSessionMeta("", "Cinema Film"))
            )
        )
        val favKeys = setOfNotNull(
            FavoriteTracksStore.canonicalTrackKey("Artist", "Favorite Song"),
            FavoriteTracksStore.canonicalTrackKey("hdrezka.ag", "Favorite Song")
        )

        val musicOnly = listeningLibrary(
            hot = rows, cold = emptyList(), players = apps, archiveErrors = 0,
            from = midnight, until = Long.MAX_VALUE, zone = ZoneOffset.UTC,
            source = SOURCE_NO_VIDEO, favoriteKeys = favKeys, contentFilter = MediaContentKind.MUSIC
        )
        val videoOnly = listeningLibrary(
            hot = rows, cold = emptyList(), players = apps, archiveErrors = 0,
            from = midnight, until = Long.MAX_VALUE, zone = ZoneOffset.UTC,
            source = SOURCE_VIDEO, favoriteKeys = favKeys, contentFilter = MediaContentKind.VIDEO
        )
        val chromeVideoOnly = listeningLibrary(
            hot = rows, cold = emptyList(), players = apps, archiveErrors = 0,
            from = midnight, until = Long.MAX_VALUE, zone = ZoneOffset.UTC,
            source = "com.android.chrome", contentFilter = MediaContentKind.VIDEO
        )

        assertEquals(150_000L, musicOnly.totalMs)
        assertEquals(2, musicOnly.tracks.size)
        assertTrue(musicOnly.tracks.all { !it.isVideo })
        assertEquals(setOf("com.skiy.lane", "com.android.chrome"), musicOnly.musicPlayers.keys)

        assertEquals(420_000L, videoOnly.totalMs)
        assertEquals(2, videoOnly.tracks.size)
        assertTrue(videoOnly.tracks.all { it.isVideo && !it.liked && !it.favoriteLocked })
        assertEquals(setOf("com.android.chrome", "ru.kinopoisk"), videoOnly.videoPlayers.keys)

        assertEquals(180_000L, chromeVideoOnly.totalMs)
        assertEquals("hdrezka.ag", chromeVideoOnly.tracks.single().artist)

        val videoSources = rankVideoSources(videoOnly.tracks, TrackOrder.TIME)
        assertEquals(listOf("Кинопоиск", "hdrezka.ag"), videoSources.map { it.name })
    }

    @Test fun accumulatorAndExporterTagContentTypeAndSuppressVideoLikes() {
        val chromeAcc = MediaSessionAccumulator()
        val movie = MediaTrackKey("com.android.chrome", "hdrezka.ag", "Interstellar", null, 7_200_000L)
        chromeAcc.onPlaybackUpdate("com.android.chrome", true, false, movie, "bluetooth", 0L, isLiked = true)
        val session = chromeAcc.onSessionRemoved("com.android.chrome", 60_000L)!!
        assertEquals("video", session.meta.contentType)
        assertFalse(session.meta.liked)

        val apps = mapOf(1L to PackageEntity(id = 1L, pkgName = "com.android.chrome", label = "Chrome"))
        val row = EventEntity(
            tsMs = midnight + 60_000L, tzOffsetMin = 0, kind = EventKind.MEDIA_SESSION, pkgId = 1L,
            valInt = 60_000L, metaJson = MediaSessionAccumulator.encodeMeta(session.meta.copy(liked = true))
        )
        val exported = MediaTrackExporter.aggregateTracks(listOf(row), apps).single()
        assertEquals("video", exported.contentType)
        assertFalse(exported.liked)
    }
}
