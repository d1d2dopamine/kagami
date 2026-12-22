package dev.kagami.telemetry

import dev.kagami.telemetry.collector.*
import dev.kagami.telemetry.data.db.MediaSessionEventRow
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.diagnostics.*
import org.junit.Assert.*
import org.junit.Test

class CollectionAuditTest {
    @Test fun siteNamesAreRestrictedToBrowserMetadata() {
        fun row(value: String, pkg: String = "com.brave.browser") = MediaSessionEventRow(
            1L, pkg, null, 30000L, MediaSessionAccumulator.encodeMeta(MediaSessionMeta(value, "other.org")))
        val result = browserSites(listOf(row("WWW.Example.org"), row("https://example.org/private?q=test")),
            listOf(row("example.org"), row("Band"), row("other.org", "com.spotify.music")))
        assertEquals(2, result.size)
        assertEquals(SiteTime("example.org", 60000L, 30000L), result.first())
        assertEquals(SiteTime(null, 0L, 30000L), result.last())
        for (invalid in listOf("a@b.org", "https://user:pass@example.org", "127.0.0.1", "Band - site.org"))
            assertNull(mediaHost(invalid))
    }

    @Test fun outagesStayIndependentAndRecoverOnce() {
        val screen = SyncSource.USAGE_EVENTS
        val media = SyncSource.MEDIA_SESSION
        val open = emptyList<Interruption>().checked(screen, "no_permission", 1)
            .checked(screen, "no_permission", 2).checked(media, "error", 3)
        val rows = open.checked(screen, "ok", 4).checked(screen, "ok", 5)
        assertEquals(2, rows.size)
        assertEquals(Interruption(screen, "no_permission", 1, 4), rows.last())
        assertNull(rows.first().end)
        assertEquals(6L, rows.checked(media, "off", 6).first().end)
    }

    @Test fun longCheckPausesAreNotPlaybackLossAndHistoryIsBounded() {
        var rows = emptyList<Interruption>().checked(SyncSource.MEDIA_SESSION, "ok", 8000000, 1)
        assertTrue(rows.isEmpty())
        rows = rows.checked(SyncSource.STEP_COUNTER, "timeout", 1)
        repeat(75) {
            rows = rows.checked(SyncSource.USAGE_EVENTS, "ok", 4000001L + it, 1L + it)
        }
        assertEquals(51, rows.size)
        assertNull(rows.first().end)
        assertEquals("pause", rows.last().reason)
    }

    @Test fun compareBothDirectionsEvenWhenTotalsMatch() {
        val rows = compareUsage(mapOf("a" to 150000L, "b" to 119000L, "c" to 3600000L),
            mapOf("d" to 150000L, "c" to 3300000L))
        assertEquals(setOf("a", "d"), rows.map { it.app }.toSet())
        assertEquals(1, compareUsage(mapOf("x" to 1200000L), mapOf("x" to 1080000L)).size)
    }
}
