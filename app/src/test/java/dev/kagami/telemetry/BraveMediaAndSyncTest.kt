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
}
