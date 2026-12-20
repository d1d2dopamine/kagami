package dev.kagami.telemetry.data.music

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Serializable
data class ImportedTrack(
    val artist: String,
    val title: String,
    val addedAtMs: Long? = null,
    val addedApproximate: Boolean = false
)

data class PlaylistImportResult(
    val tracks: List<ImportedTrack>,
    val format: String
)

/**
 * Universal local playlist parser supporting:
 * - CSV with RFC 4180 quotes (e.g. `#,Artist,Title,VideoTimeSec` or `Artist,Title`)
 * - Plain text / Markdown lines (`Artist - Title`, `Artist — Title`, `Artist – Title`, numbered/bulleted)
 * - M3U / M3U8 (`#EXTINF:...,Artist - Title`)
 * - JSON arrays (`[{"artist":"...","title":"..."}]`) and JSONL (`media_tracks.jsonl`)
 */
object PlaylistImporter {
    private val json = Json { ignoreUnknownKeys = true }
    private val leadingMarker = Regex("""^\s*(?:[-*•]\s+|\d+[.)]\s+)""")

    fun parse(content: String, fileNameHint: String? = null): PlaylistImportResult {
        val cleaned = content.removePrefix("\uFEFF")
        val lines = cleaned.lineSequence().map { it.trimEnd('\r') }.toList()
        val nonBlank = lines.filter { it.isNotBlank() }
        if (nonBlank.isEmpty()) return PlaylistImportResult(emptyList(), "empty")

        val hint = fileNameHint?.lowercase(Locale.ROOT).orEmpty()
        val firstTrimmed = nonBlank.first().trim()

        if (hint.endsWith(".json") || firstTrimmed.startsWith("[")) {
            val parsed = parseJsonArray(cleaned)
            if (parsed.isNotEmpty()) return PlaylistImportResult(dedup(parsed), "json")
        }

        if (hint.endsWith(".jsonl") || (firstTrimmed.startsWith("{") && firstTrimmed.endsWith("}"))) {
            val parsed = parseJsonLines(nonBlank)
            if (parsed.isNotEmpty()) return PlaylistImportResult(dedup(parsed), "jsonl")
        }

        if (hint.endsWith(".m3u") || hint.endsWith(".m3u8") || firstTrimmed.startsWith("#EXTM3U")) {
            val parsed = parseM3u(nonBlank)
            if (parsed.isNotEmpty()) return PlaylistImportResult(dedup(parsed), "m3u")
        }

        if (hint.endsWith(".csv") || looksLikeCsvHeader(firstTrimmed)) {
            val parsed = parseCsv(nonBlank)
            if (parsed.isNotEmpty()) return PlaylistImportResult(dedup(parsed), "csv")
        }

        return PlaylistImportResult(dedup(parseTextLines(nonBlank)), "txt")
    }

    private fun looksLikeCsvHeader(line: String): Boolean {
        val cols = splitCsvLine(line).map { it.trim().lowercase(Locale.ROOT) }
        if (cols.size < 2) return false
        val hasArtist = cols.any { it in ARTIST_HEADERS }
        val hasTitle = cols.any { it in TITLE_HEADERS }
        return hasArtist && hasTitle
    }

    private fun parseCsv(lines: List<String>): List<ImportedTrack> {
        val headerCols = splitCsvLine(lines.first()).map { it.trim().lowercase(Locale.ROOT) }
        val artistIdx = headerCols.indexOfFirst { it in ARTIST_HEADERS }
        val titleIdx = headerCols.indexOfFirst { it in TITLE_HEADERS }
        val dateIdx = headerCols.indexOfFirst { it in DATE_HEADERS }

        val hasHeader = artistIdx >= 0 && titleIdx >= 0
        val aCol = if (hasHeader) artistIdx else 0
        val tCol = if (hasHeader) titleIdx else 1
        val dCol = if (hasHeader && dateIdx >= 0) dateIdx else -1
        val dataLines = if (hasHeader) lines.drop(1) else lines

        val out = ArrayList<ImportedTrack>(dataLines.size)
        for (line in dataLines) {
            if (line.isBlank()) continue
            val cols = splitCsvLine(line)
            val title = cols.getOrNull(tCol)?.trim().orEmpty()
            val artist = cols.getOrNull(aCol)?.trim().orEmpty()
            val addedAtMs = if (dCol >= 0) parseAddedTimestampMs(cols.getOrNull(dCol)) else null
            if (title.isNotEmpty()) {
                out += ImportedTrack(artist = artist, title = title, addedAtMs = addedAtMs)
            }
        }
        return out
    }

    private fun parseM3u(lines: List<String>): List<ImportedTrack> {
        val out = ArrayList<ImportedTrack>()
        for (line in lines) {
            if (!line.startsWith("#EXTINF:", ignoreCase = true)) continue
            val payload = line.substringAfter(',', "").trim()
            if (payload.isEmpty()) continue
            parseArtistTitleLine(payload)?.let { out += it }
        }
        return out
    }

    private fun parseJsonArray(raw: String): List<ImportedTrack> {
        val el = runCatching { json.parseToJsonElement(raw) }.getOrNull() as? JsonArray ?: return emptyList()
        return el.mapNotNull { item -> extractFromJsonObject(item as? JsonObject) }
    }

    private fun parseJsonLines(lines: List<String>): List<ImportedTrack> {
        val out = ArrayList<ImportedTrack>()
        for (line in lines) {
            val obj = runCatching { json.parseToJsonElement(line) }.getOrNull() as? JsonObject ?: continue
            extractFromJsonObject(obj)?.let { out += it }
        }
        return out
    }

    private fun extractFromJsonObject(obj: JsonObject?): ImportedTrack? {
        if (obj == null) return null
        val title = (obj["title"] ?: obj["track"] ?: obj["name"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (title.isEmpty()) return null
        val artist = (obj["artist"] ?: obj["artists"] ?: obj["author"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val rawDate = JSON_DATE_KEYS.firstNotNullOfOrNull { k ->
            obj[k]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        }
        val addedAtMs = parseAddedTimestampMs(rawDate)
        return ImportedTrack(artist = artist, title = title, addedAtMs = addedAtMs)
    }

    internal fun parseAddedTimestampMs(raw: String?, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        text.toLongOrNull()?.let { num ->
            return when {
                num in 1_000_000_000_000L..4_999_999_999_999L -> num
                num in 1_000_000_000L..4_999_999_999L -> num * 1000L
                else -> null
            }
        }
        runCatching { return Instant.parse(text).toEpochMilli() }
        runCatching { return OffsetDateTime.parse(text).toInstant().toEpochMilli() }
        for (fmt in LOCAL_DATETIME_FORMATS) {
            runCatching {
                return LocalDateTime.parse(text, fmt).atZone(zone).toInstant().toEpochMilli()
            }
        }
        for (fmt in LOCAL_DATE_FORMATS) {
            runCatching {
                return LocalDate.parse(text, fmt).atStartOfDay(zone).toInstant().toEpochMilli()
            }
        }
        return null
    }

    private fun parseTextLines(lines: List<String>): List<ImportedTrack> {
        val out = ArrayList<ImportedTrack>(lines.size)
        for (raw in lines) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val stripped = leadingMarker.replaceFirst(trimmed, "").trim()
            parseArtistTitleLine(stripped)?.let { out += it }
        }
        return out
    }

    private fun parseArtistTitleLine(line: String): ImportedTrack? {
        if (line.isBlank()) return null
        // Split on the FIRST spaced separator so titles like "kiss me! - Slowed Down" stay intact.
        for (sep in SEPARATORS) {
            val idx = line.indexOf(sep)
            if (idx > 0 && idx + sep.length < line.length) {
                val artist = line.substring(0, idx).trim()
                val title = line.substring(idx + sep.length).trim()
                if (title.isNotEmpty()) {
                    return ImportedTrack(artist = artist, title = title)
                }
            }
        }
        return ImportedTrack(artist = "", title = line.trim())
    }

    internal fun splitCsvLine(line: String): List<String> {
        val result = ArrayList<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        cur.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == ',' && !inQuotes -> {
                    result += cur.toString()
                    cur.setLength(0)
                }
                else -> cur.append(ch)
            }
            i++
        }
        result += cur.toString()
        return result
    }

    private fun dedup(tracks: List<ImportedTrack>): List<ImportedTrack> {
        val indexByKey = HashMap<String, Int>()
        val out = ArrayList<ImportedTrack>(tracks.size)
        for (t in tracks) {
            val key = FavoriteTracksStore.canonicalTrackKey(t.artist, t.title) ?: continue
            val existingIdx = indexByKey[key]
            if (existingIdx == null) {
                indexByKey[key] = out.size
                out += t
            } else if (out[existingIdx].addedAtMs == null && t.addedAtMs != null) {
                out[existingIdx] = out[existingIdx].copy(
                    addedAtMs = t.addedAtMs,
                    addedApproximate = t.addedApproximate
                )
            }
        }
        return out
    }

    private val SEPARATORS = listOf(" — ", " – ", " - ", "\t")
    private val ARTIST_HEADERS = setOf("artist", "artists", "artist name(s)", "author", "исполнитель", "артист")
    private val TITLE_HEADERS = setOf("title", "track", "track name", "song", "name", "название", "трек", "песня")
    private val DATE_HEADERS = setOf(
        "added_at", "added at", "addedat", "date_added", "date added", "dateadded",
        "added", "created_at", "createdat", "date", "timestamp",
        "дата добавления", "добавлен", "добавлено", "дата"
    )
    private val JSON_DATE_KEYS = listOf(
        "added_at", "addedAt", "date_added", "dateAdded", "added_at_ms", "addedAtMs",
        "added", "created_at", "createdAt"
    )
    private val LOCAL_DATETIME_FORMATS = listOf(
        DateTimeFormatter.ISO_LOCAL_DATE_TIME,
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
        DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss"),
        DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
    )
    private val LOCAL_DATE_FORMATS = listOf(
        DateTimeFormatter.ISO_LOCAL_DATE,
        DateTimeFormatter.ofPattern("dd.MM.yyyy"),
        DateTimeFormatter.ofPattern("dd.MM.yy"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd")
    )
}
