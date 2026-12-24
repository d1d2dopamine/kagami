package dev.kagami.telemetry

import androidx.work.NetworkType
import dev.kagami.telemetry.collector.MediaContentClassifier
import dev.kagami.telemetry.collector.MediaSessionAccumulator
import dev.kagami.telemetry.collector.MediaTrackKey
import dev.kagami.telemetry.worker.KagamiWorkScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BraveMediaAndSyncTest {

    @Test
    fun cleanVideoTitle_stripsPirateSiteSeoNoiseButKeepsSeriesAndEpisode() {
        assertEquals(
            "Во все тяжкие 2 сезон 5 серия",
            MediaContentClassifier.cleanVideoTitle(
                "(2) Во все тяжкие 2 сезон 5 серия смотреть онлайн бесплатно в хорошем качестве HD 1080 — Lordfilm",
                "https://www.lordfilm.lu/series/bb"
            )
        )
        assertEquals(
            "Разделение 1 сезон 3 серия",
            MediaContentClassifier.cleanVideoTitle(
                "Разделение 1 сезон 3 серия — HDRezka — Brave",
                "hdrezka.ag"
            )
        )
        assertEquals(
            "hdrezka.ag",
            MediaContentClassifier.cleanVideoTitle(
                "Смотреть онлайн",
                "https://www.hdrezka.ag/watch/123"
            )
        )
        assertEquals(
            "hdrezka.ag",
            MediaContentClassifier.cleanVideoSource("https://www.hdrezka.ag/series/123?ep=2")
        )
        assertNull(MediaContentClassifier.cleanVideoTitle("   ", null))
    }

    @Test
    fun videoPauseMergeWindow_merges90SecondBrowserPauseButSplitsMusicAfter35Seconds() {
        val acc = MediaSessionAccumulator()
        val t0 = 1_700_000_000_000L

        // Brave series watch: play 60s -> pause 90s -> resume 60s -> stop => merged into 1 single 120s session
        val braveTrack = MediaTrackKey(
            packageName = "com.brave.browser",
            artist = "hdrezka.ag",
            title = "Клиника 1 сезон 2 серия",
            album = null,
            trackDurMs = 1_320_000L
        )
        acc.onPlaybackUpdate("com.brave.browser", true, false, braveTrack, "bluetooth", t0)
        acc.onPlaybackUpdate("com.brave.browser", false, false, braveTrack, "bluetooth", t0 + 60_000L)
        val afterResume = acc.onPlaybackUpdate("com.brave.browser", true, false, braveTrack, "bluetooth", t0 + 150_000L)
        assertTrue("90s pause on Brave video must not split session", afterResume.isEmpty())
        val done = acc.onPlaybackUpdate("com.brave.browser", false, true, braveTrack, "bluetooth", t0 + 210_000L)
        assertEquals(1, done.size)
        assertEquals(120_000L, done.first().playedMs)
        assertEquals("video", done.first().meta.contentType)

        // Music player (Lane): play 30s -> pause 35s -> resume => splits into previous session
        val laneTrack = MediaTrackKey(
            packageName = "com.skiy.lane",
            artist = "Deftones",
            title = "Sextape",
            album = null,
            trackDurMs = 240_000L
        )
        acc.onPlaybackUpdate("com.skiy.lane", true, false, laneTrack, "bluetooth", t0)
        acc.onPlaybackUpdate("com.skiy.lane", false, false, laneTrack, "bluetooth", t0 + 30_000L)
        val splitMusic = acc.onPlaybackUpdate("com.skiy.lane", true, false, laneTrack, "bluetooth", t0 + 65_000L)
        assertEquals(1, splitMusic.size)
        assertEquals(30_000L, splitMusic.first().playedMs)
        assertEquals("music", splitMusic.first().meta.contentType)
    }

    @Test
    fun lanSyncWorkerSchedule_usesConnectedNetworkSoVpnDoesNotStarveSync() {
        val lanReq = KagamiWorkScheduler.buildLanSyncPeriodicRequest()
        assertEquals(NetworkType.CONNECTED, lanReq.workSpec.constraints.requiredNetworkType)
        val lanChg = KagamiWorkScheduler.buildLanSyncChargingRequest()
        assertEquals(NetworkType.CONNECTED, lanChg.workSpec.constraints.requiredNetworkType)
        assertTrue(lanChg.workSpec.constraints.requiresCharging())
    }

    @Test
    fun buildSyncFavorites_mergesImportedAutoAndManualWithoutDuplicates() {
        val imported = listOf(
            dev.kagami.telemetry.data.music.ImportedTrack("Deftones", "Sextape", addedAtMs = 1000L, addedApproximate = false)
        )
        val autoKey = dev.kagami.telemetry.data.music.FavoriteTracksStore.canonicalTrackKey("Deftones", "Sextape")!!
        val manualKey = dev.kagami.telemetry.data.music.FavoriteTracksStore.canonicalTrackKey("Loathe", "Is It Really You?")!!
        val synced = dev.kagami.telemetry.data.music.FavoriteTracksStore.buildSyncFavorites(
            manualKeys = setOf(manualKey),
            autoKeys = setOf(autoKey),
            imported = imported,
            addedMeta = mapOf(
                manualKey to dev.kagami.telemetry.data.music.PlaylistAddedInfo(2000L, false)
            )
        )
        assertEquals(2, synced.size)
        assertEquals("is it really you?", synced.first().title)
        assertEquals(2000L, synced.first().addedAtMs)
        assertEquals("Sextape", synced[1].title)
        assertEquals("imported", synced[1].source)
    }

    @Test
    fun updateLogic_pickApkAssetPrefersCommitStampedApkAndParsesSha256() {
        val oldAsset = dev.kagami.telemetry.update.UpdateAsset(
            name = "kagami-android-35d2368.apk",
            downloadUrl = "https://github.com/d1d2dopamine/kagami/releases/download/main-stable/kagami-android-35d2368.apk",
            updatedAt = "2026-12-22T01:04:36Z"
        )
        val newAsset = dev.kagami.telemetry.update.UpdateAsset(
            name = "kagami-android-f217dd8.apk",
            downloadUrl = "https://github.com/d1d2dopamine/kagami/releases/download/main-stable/kagami-android-f217dd8.apk",
            updatedAt = "2026-12-22T01:12:37Z"
        )
        val pickedBySha = dev.kagami.telemetry.update.UpdateLogic.pickApkAsset(
            listOf(oldAsset, newAsset),
            commitSha = "f217dd8f3ed6a4380a15980dcf3afe4e82385cad"
        )
        assertEquals("kagami-android-f217dd8.apk", pickedBySha?.name)

        val pickedNewest = dev.kagami.telemetry.update.UpdateLogic.pickApkAsset(listOf(oldAsset, newAsset))
        assertEquals("kagami-android-f217dd8.apk", pickedNewest?.name)

        val validSha = "a".repeat(64)
        assertEquals(validSha, dev.kagami.telemetry.update.UpdateLogic.parseSha256Digest("sha256:$validSha"))
        assertNull(dev.kagami.telemetry.update.UpdateLogic.parseSha256Digest("sha256:short"))
    }

    @Test
    fun systemNoiseFilter_excludesOplusSafecenterAndAppLockOverlays() {
        assertTrue(dev.kagami.telemetry.collector.UsageEventsCollector.isSystemNoisePackage("com.oplus.safecenter"))
        assertTrue(dev.kagami.telemetry.collector.UsageEventsCollector.isSystemNoisePackage("com.coloros.safecenter"))
        assertTrue(dev.kagami.telemetry.collector.UsageEventsCollector.isSystemNoisePackage("com.oplus.securitypermission"))
        assertTrue(dev.kagami.telemetry.collector.UsageEventsCollector.isSystemNoisePackage("com.miui.securitycenter"))
        assertTrue(!dev.kagami.telemetry.collector.UsageEventsCollector.isSystemNoisePackage("com.brave.browser"))
    }

    @Test
    fun homePresenceAnalyzer_recognizesDualBandAndMigratedWifiAliasesAsHome() {
        val snapOld = dev.kagami.telemetry.collector.DeviceSnapshotMeta(
            batteryPct = 50, chargeState = "none", tempDeciC = 280, ringerMode = "normal",
            powerSave = false, brightness = 4000, networkType = "wifi", vpnActive = true,
            bssidHash = "8ae042a96da26f54", audioOutput = "speaker"
        )
        val snapNew = snapOld.copy(bssidHash = "fe175ed2fd5ebfe0", vpnActive = false)
        dev.kagami.telemetry.collector.HomePresenceAnalyzer.setAdditionalHomeHashes(
            setOf("8ae042a96da26f54", "fe175ed2fd5ebfe0")
        )
        try {
            val summary = dev.kagami.telemetry.collector.HomePresenceAnalyzer.analyze(
                snapshots = listOf(1_000_000L to snapOld, 2_000_000L to snapNew),
                homeNetworkHash = "fe175ed2fd5ebfe0",
                steps = 120
            )
            assertEquals(dev.kagami.telemetry.collector.PresenceState.HOME, summary?.currentState)
            assertEquals(2, summary?.homeSnapshots)
            assertEquals(0, summary?.awaySnapshots)
            assertEquals(0L, summary?.estimatedAwayMs)
            assertTrue(summary?.stayedHomeAllDay == true)
        } finally {
            dev.kagami.telemetry.collector.HomePresenceAnalyzer.setAdditionalHomeHashes(emptySet())
        }
    }

    @Test
    fun mediaSessionAccumulator_detectsRepeatOneWithZeroIntermediateCallbacks() {
        val acc = MediaSessionAccumulator()
        val track = MediaTrackKey(
            packageName = "com.skiy.lane",
            artist = "earfzilla",
            title = "purple smoke",
            album = "after glow",
            trackDurMs = 135_000L
        )
        val t0 = 1_700_000_000_000L
        // Media3 / ExoPlayer emits pos=0 on start and pos=0 again when looping 135s later.
        assertTrue(acc.onPlaybackUpdate("com.skiy.lane", true, false, track, "bluetooth", t0, playbackPositionMs = 0L).isEmpty())
        val loop1 = acc.onPlaybackUpdate("com.skiy.lane", true, false, track, "bluetooth", t0 + 135_000L, playbackPositionMs = 0L)
        assertEquals(1, loop1.size)
        assertEquals(135_000L, loop1.first().playedMs)
        assertTrue(loop1.first().meta.isCheckpoint != true)

        // Second loop -> checkpoint mid-song when user opens Kagami (45s into loop #2)
        val midCheckpoint = acc.checkpointActiveSessions(t0 + 180_000L)
        assertEquals(1, midCheckpoint.size)
        assertEquals(45_000L, midCheckpoint.first().playedMs)
        assertTrue(midCheckpoint.first().meta.isCheckpoint != true)

        // Remainder of loop #2 (90s) finishes -> emitted with isCheckpoint=true so loop #2 isn't counted twice
        val loop2Tail = acc.onPlaybackUpdate("com.skiy.lane", false, true, track, "bluetooth", t0 + 270_000L, playbackPositionMs = 135_000L)
        assertEquals(1, loop2Tail.size)
        assertEquals(90_000L, loop2Tail.first().playedMs)
        assertEquals(true, loop2Tail.first().meta.isCheckpoint)

        // Verify ListeningLibrary computes exact total (270s) and exact start count (2, not 3!)
        val players = mapOf(1L to dev.kagami.telemetry.data.db.PackageEntity(1L, "com.skiy.lane", "Lane"))
        val rows = (loop1 + midCheckpoint + loop2Tail).map { s ->
            dev.kagami.telemetry.data.db.EventEntity(
                tsMs = s.endTsMs,
                tzOffsetMin = 0,
                kind = dev.kagami.telemetry.data.db.EventKind.MEDIA_SESSION,
                pkgId = 1L,
                valInt = s.playedMs,
                metaJson = MediaSessionAccumulator.encodeMeta(s.meta)
            )
        }
        val lib = dev.kagami.telemetry.data.music.listeningLibrary(
            hot = rows,
            cold = emptyList(),
            players = players,
            archiveErrors = 0,
            from = t0 - 1_000L,
            until = t0 + 3_600_000L,
            zone = java.time.ZoneOffset.UTC
        )
        assertEquals(270_000L, lib.totalMs)
        assertEquals(2, lib.tracks.single().starts)
    }

    @Test
    fun mediaSessionAccumulator_splitsSilentMultiLoopRepeatIntoHonestPlays() {
        val acc = MediaSessionAccumulator()
        val track = MediaTrackKey(
            packageName = "com.skiy.lane",
            artist = "ONDA ANDAR",
            title = "credits song",
            album = null,
            trackDurMs = 140_000L
        )
        val t0 = 1_700_000_000_000L
        acc.onPlaybackUpdate("com.skiy.lane", true, false, track, "bluetooth", t0, playbackPositionMs = 0L)
        // Player looped 5 times (~725s) without sending a single callback, then user opens Kagami
        val chunks = acc.checkpointPackage("com.skiy.lane", t0 + 725_000L, flushPartial = true)
        assertEquals(6, chunks.size) // 5 full 140s loops + 25s active partial
        assertEquals(725_000L, chunks.sumOf { it.playedMs })
        assertEquals(6, chunks.map { it.endTsMs }.toSet().size)
        assertTrue(chunks.all { it.meta.isCheckpoint != true })
    }

    @Test
    fun usageEventsCollector_reconstructOpenSessionsSurvivesDelayedActivityStopped() {
        // Descending order as returned by SQL `ORDER BY ts_ms DESC, id DESC`:
        // 1) Chrome resumed at 1000
        // 2) Rave resumed at 5000
        // 3) Chrome delayed ACTIVITY_STOPPED (k=2) arrived at 5500 -> Rave MUST still be open!
        val descRows = listOf(
            dev.kagami.telemetry.data.db.LastOpenSessionRow(5_500L, dev.kagami.telemetry.data.db.EventKind.ACTIVITY_PAUSED, "com.android.chrome"),
            dev.kagami.telemetry.data.db.LastOpenSessionRow(5_000L, dev.kagami.telemetry.data.db.EventKind.ACTIVITY_RESUMED, "com.wemesh.android"),
            dev.kagami.telemetry.data.db.LastOpenSessionRow(1_000L, dev.kagami.telemetry.data.db.EventKind.ACTIVITY_RESUMED, "com.android.chrome")
        )
        val open = dev.kagami.telemetry.collector.UsageEventsCollector.reconstructOpenSessions(descRows)
        assertEquals(mapOf("com.wemesh.android" to 5_000L), open)
    }

    @Test
    fun summaryAggregator_recoversLostPausedNullAndScreenOffSessionsWithoutDoubleCount() {
        val dayStart = 1_700_000_000_000L
        val dayEnd = dayStart + 24L * 3_600_000L
        val min = 60_000L
        val rows = listOf(
            // Case 1: normal recorded session (10 min YouTube)
            dev.kagami.telemetry.data.db.DayTimelineEventRow(dayStart + 10 * min, dev.kagami.telemetry.data.db.EventKind.ACTIVITY_RESUMED, 1L, "com.google.android.youtube", null),
            dev.kagami.telemetry.data.db.DayTimelineEventRow(dayStart + 20 * min, dev.kagami.telemetry.data.db.EventKind.ACTIVITY_PAUSED, 1L, "com.google.android.youtube", 10 * min),
            // Duplicate ACTIVITY_STOPPED(null) 200ms later MUST NOT double-count
            dev.kagami.telemetry.data.db.DayTimelineEventRow(dayStart + 20 * min + 200L, dev.kagami.telemetry.data.db.EventKind.ACTIVITY_PAUSED, 1L, "com.google.android.youtube", null),
            // Case 2: lost valInt=null on PAUSED (30 min Rave) -> MUST recover 30 min
            dev.kagami.telemetry.data.db.DayTimelineEventRow(dayStart + 30 * min, dev.kagami.telemetry.data.db.EventKind.ACTIVITY_RESUMED, 2L, "com.wemesh.android", null),
            dev.kagami.telemetry.data.db.DayTimelineEventRow(dayStart + 60 * min, dev.kagami.telemetry.data.db.EventKind.ACTIVITY_PAUSED, 2L, "com.wemesh.android", null),
            // Case 3: screen turned off without synthetic PAUSED (20 min Lane) -> MUST recover 20 min
            dev.kagami.telemetry.data.db.DayTimelineEventRow(dayStart + 70 * min, dev.kagami.telemetry.data.db.EventKind.ACTIVITY_RESUMED, 3L, "com.skiy.lane", null),
            dev.kagami.telemetry.data.db.DayTimelineEventRow(dayStart + 90 * min, dev.kagami.telemetry.data.db.EventKind.SCREEN_NON_INTERACTIVE, null, "android", null)
        )
        val spans = dev.kagami.telemetry.collector.SummaryAggregator.resolveAppSessionSpans(rows, dayStart, dayEnd)
        assertEquals(3, spans.size)
        assertEquals(60 * min, spans.sumOf { it.durationMs })
    }

    @Test
    fun mediaSessionAccumulator_initialElapsedSeedCapturesAlreadyPlayingTrackImmediately() {
        val acc = MediaSessionAccumulator()
        val track = MediaTrackKey(
            packageName = "com.skiy.lane",
            artist = "Deftones",
            title = "Cherry Waves",
            album = "Saturday Night Wrist",
            trackDurMs = 317_000L
        )
        val t0 = 1_700_000_000_000L
        // Engine discovers Lane already 95s into the song after process restart / ColorOS NLS unbind
        val onAttach = acc.onPlaybackUpdate(
            packageName = "com.skiy.lane",
            isPlaying = true,
            isTerminalStop = false,
            trackKey = track,
            audioOutput = "bluetooth",
            nowMs = t0,
            playbackPositionMs = 95_000L,
            initialElapsedSeedMs = 95_000L
        )
        assertTrue(onAttach.isEmpty())
        assertTrue(acc.hasActiveSession("com.skiy.lane"))

        // Immediate foreground checkpoint on app open MUST persist those 95s right away
        val immediate = acc.checkpointActiveSessions(t0, flushPartial = true)
        assertEquals(1, immediate.size)
        assertEquals(95_000L, immediate.first().playedMs)
        assertTrue(immediate.first().meta.isCheckpoint != true)

        // Continuing for another 30s and stopping must only add the new 30s (no double count!)
        val tail = acc.onPlaybackUpdate(
            packageName = "com.skiy.lane",
            isPlaying = false,
            isTerminalStop = true,
            trackKey = track,
            audioOutput = "bluetooth",
            nowMs = t0 + 30_000L,
            playbackPositionMs = 125_000L
        )
        assertEquals(1, tail.size)
        assertEquals(30_000L, tail.first().playedMs)
        assertEquals(true, tail.first().meta.isCheckpoint)
    }

    @Test
    fun mediaSessionAccumulator_pauseCheckpointPersistsImmediatelyAndPreservesRepeatOne() {
        val acc = MediaSessionAccumulator()
        val track = MediaTrackKey(
            packageName = "com.skiy.lane",
            artist = "Radiohead",
            title = "Creep",
            album = "Pablo Honey",
            trackDurMs = 120_000L
        )
        val t0 = 1_700_000_000_000L
        // Play 70s, then pause and immediately checkpoint to SQLite (protects against OEM process freeze)
        acc.onPlaybackUpdate("com.skiy.lane", true, false, track, "bluetooth", t0, playbackPositionMs = 0L)
        acc.onPlaybackUpdate("com.skiy.lane", false, false, track, "bluetooth", t0 + 70_000L, playbackPositionMs = 70_000L)
        val pauseSaved = acc.checkpointPackage("com.skiy.lane", t0 + 70_000L, flushPartial = true)
        assertEquals(1, pauseSaved.size)
        assertEquals(70_000L, pauseSaved.first().playedMs)
        assertTrue(pauseSaved.first().meta.isCheckpoint != true)

        // Resume 10s later (< 30s merge window) and play remaining 50s -> loops to pos=0 (Repeat-1!)
        acc.onPlaybackUpdate("com.skiy.lane", true, false, track, "bluetooth", t0 + 80_000L, playbackPositionMs = 70_000L)
        assertEquals(120_000L, acc.currentPlayedMs("com.skiy.lane", t0 + 130_000L))
        val repeatTail = acc.onPlaybackUpdate("com.skiy.lane", true, false, track, "bluetooth", t0 + 130_000L, playbackPositionMs = 0L)
        assertEquals(1, repeatTail.size)
        assertEquals(50_000L, repeatTail.first().playedMs)
        assertEquals(true, repeatTail.first().meta.isCheckpoint)

        // Loop #2 finishes after 120s -> counted as a brand-new start (starts = 2 total, 240s total)
        val loop2 = acc.onPlaybackUpdate("com.skiy.lane", false, true, track, "bluetooth", t0 + 250_000L, playbackPositionMs = 120_000L)
        assertEquals(1, loop2.size)
        assertEquals(120_000L, loop2.first().playedMs)
        assertTrue(loop2.first().meta.isCheckpoint != true)

        val players = mapOf(1L to dev.kagami.telemetry.data.db.PackageEntity(1L, "com.skiy.lane", "Lane"))
        val rows = (pauseSaved + repeatTail + loop2).map { s ->
            dev.kagami.telemetry.data.db.EventEntity(
                tsMs = s.endTsMs,
                tzOffsetMin = 0,
                kind = dev.kagami.telemetry.data.db.EventKind.MEDIA_SESSION,
                pkgId = 1L,
                valInt = s.playedMs,
                metaJson = MediaSessionAccumulator.encodeMeta(s.meta)
            )
        }
        val lib = dev.kagami.telemetry.data.music.listeningLibrary(
            hot = rows,
            cold = emptyList(),
            players = players,
            archiveErrors = 0,
            from = t0 - 1_000L,
            until = t0 + 3_600_000L,
            zone = java.time.ZoneOffset.UTC
        )
        assertEquals(240_000L, lib.totalMs)
        assertEquals(2, lib.tracks.single().starts)
    }

    @Test
    fun cleanVideoTitle_truncatesSurrogatePairsSafelyWithoutBrokenUtf16() {
        val glyph = "\uD80C\uDC1E" // U+1301E Egyptian hieroglyph (2 UTF-16 code units)
        val raw = "A" + glyph.repeat(80) // odd offset puts a high surrogate right at index 139
        val cleaned = MediaContentClassifier.cleanVideoTitle(raw, "channel")!!
        assertTrue(cleaned.length <= 140)
        assertTrue(!Character.isHighSurrogate(cleaned.last()))
    }
}
