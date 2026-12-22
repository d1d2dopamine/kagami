package dev.kagami.telemetry.collector

import dev.kagami.telemetry.data.db.MediaSessionEventRow
import java.util.Locale

data class SiteTime(val host: String?, val videoMs: Long, val audioMs: Long) {
    val totalMs get() = videoMs + audioMs
}

private val hostPattern = Regex("""(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,24}""")

// Only accept a standalone web host supplied by a browser. Never parse page titles.
internal fun mediaHost(value: String?): String? {
    val raw = value?.trim()?.lowercase(Locale.ROOT) ?: return null
    val host = if (raw.startsWith("https://") || raw.startsWith("http://")) {
        raw.substringAfter("://").takeWhile { it !in "/?#" }
    } else raw
    return host.removePrefix("www.").takeIf { it.length <= 253 && hostPattern.matches(it) }
}

internal fun browserSites(video: List<MediaSessionEventRow>, audio: List<MediaSessionEventRow>): List<SiteTime> {
    val sites = mutableMapOf<String?, SiteTime>()
    fun add(rows: List<MediaSessionEventRow>, isVideo: Boolean) {
        for (row in rows) {
            if (!BrowserCatalog.matches(row.pkgName, row.label)) continue
            val ms = row.valInt ?: continue
            if (ms <= 0) continue
            val meta = MediaSessionAccumulator.parseMeta(row.metaJson)
            val host = mediaHost(meta?.artist) ?: mediaHost(meta?.album)
            val old = sites[host] ?: SiteTime(host, 0, 0)
            sites[host] = if (isVideo) old.copy(videoMs = old.videoMs + ms)
                else old.copy(audioMs = old.audioMs + ms)
        }
    }
    add(video, true)
    add(audio, false)
    return sites.values.sortedByDescending { it.totalMs }
}
