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
        assertEquals(0, today.select(TrackOrder.TIME, "", likedOnly = true).size)
    }
}
