package dev.kagami.telemetry.data.music

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale

/**
 * Persistent local memory of favorite tracks + imported playlists (stored outside Room v1).
 *
 * Matches both exact normalized `(artist, title)` and primary-artist `(firstArtist, title)` so
 * multi-artist imports like `"Artist A, Artist B"` still match players reporting only
 * the lead artist or slightly different spacing.
 */
class FavoriteTracksStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val importedFile = File(appContext.filesDir, IMPORTED_FILE_NAME)
    private val json = Json { ignoreUnknownKeys = true }

    private val _importedTracks = MutableStateFlow(loadImported())
    val importedTracks: StateFlow<List<ImportedTrack>> = _importedTracks.asStateFlow()

    private val _keys = MutableStateFlow(computeEffectiveKeys(loadManualKeys(), _importedTracks.value))
    val keys: StateFlow<Set<String>> = _keys.asStateFlow()

    private fun loadManualKeys(): Set<String> =
        prefs.getStringSet(KEY_FAVORITES, emptySet()).orEmpty().toSet()

    private fun loadImported(): List<ImportedTrack> {
        if (!importedFile.exists() || importedFile.length() <= 0L) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(ImportedTrack.serializer()), importedFile.readText())
        }.getOrDefault(emptyList())
    }

    fun isFavorite(artist: String?, title: String?): Boolean {
        val current = _keys.value
        return matchesFavoriteSet(artist, title, current)
    }

    @Synchronized
    fun markFavorite(artist: String?, title: String?) {
        val key = canonicalTrackKey(artist, title) ?: return
        val manual = loadManualKeys()
        if (key in manual) return
        val nextManual = manual + key
        prefs.edit().putStringSet(KEY_FAVORITES, nextManual.toSet()).apply()
        _keys.value = computeEffectiveKeys(nextManual, _importedTracks.value)
    }

    @Synchronized
    fun toggleFavorite(artist: String?, title: String?): Boolean {
        val key = canonicalTrackKey(artist, title) ?: return false
        val manual = loadManualKeys()
        val effective = _keys.value
        val currentlyLiked = matchesFavoriteSet(artist, title, effective)
        if (currentlyLiked) {
            val nextManual = manual - key
            prefs.edit().putStringSet(KEY_FAVORITES, nextManual.toSet()).apply()
            // Also remove from imported list if it came from an import
            val remainingImported = _importedTracks.value.filterNot {
                canonicalTrackKey(it.artist, it.title) == key
            }
            if (remainingImported.size != _importedTracks.value.size) {
                persistImported(remainingImported)
            }
            _keys.value = computeEffectiveKeys(nextManual, remainingImported)
            return false
        } else {
            val nextManual = manual + key
            prefs.edit().putStringSet(KEY_FAVORITES, nextManual.toSet()).apply()
            _keys.value = computeEffectiveKeys(nextManual, _importedTracks.value)
            return true
        }
    }

    @Synchronized
    fun importPlaylist(newTracks: List<ImportedTrack>): Int {
        if (newTracks.isEmpty()) return 0
        val existing = _importedTracks.value
        val seen = existing.mapNotNull { canonicalTrackKey(it.artist, it.title) }.toHashSet()
        val merged = ArrayList<ImportedTrack>(existing.size + newTracks.size)
        merged.addAll(existing)
        var added = 0
        for (t in newTracks) {
            val key = canonicalTrackKey(t.artist, t.title) ?: continue
            if (seen.add(key)) {
                merged += t
                added++
            }
        }
        persistImported(merged)
        _keys.value = computeEffectiveKeys(loadManualKeys(), merged)
        return added
    }

    @Synchronized
    fun clearImported() {
        persistImported(emptyList())
        _keys.value = computeEffectiveKeys(loadManualKeys(), emptyList())
    }

    private fun persistImported(tracks: List<ImportedTrack>) {
        runCatching {
            if (tracks.isEmpty()) {
                importedFile.delete()
            } else {
                val encoded = json.encodeToString(ListSerializer(ImportedTrack.serializer()), tracks)
                val tmp = File(appContext.filesDir, "$IMPORTED_FILE_NAME.tmp")
                tmp.writeText(encoded)
                if (!tmp.renameTo(importedFile)) {
                    tmp.copyTo(importedFile, overwrite = true)
                    tmp.delete()
                }
            }
        }
        _importedTracks.value = tracks
    }

    companion object {
        private const val PREFS_NAME = "kagami_favorite_tracks"
        private const val KEY_FAVORITES = "favorite_keys"
        private const val IMPORTED_FILE_NAME = "imported_favorites.json"
        private val MULTI_SPACE = Regex("""\s+""")
        private val ARTIST_SPLIT = Regex("""\s*(?:,|&|feat\.?|ft\.?|x)\s*""", RegexOption.IGNORE_CASE)

        fun canonicalTrackKey(artist: String?, title: String?): String? {
            val t = normalize(title)
            if (t.isEmpty()) return null
            val a = normalize(artist)
            return "$a\u0000$t"
        }

        fun primaryArtistTrackKey(artist: String?, title: String?): String? {
            val t = normalize(title)
            if (t.isEmpty()) return null
            val a = normalize(artist)
            if (a.isEmpty()) return null
            val primary = a.split(ARTIST_SPLIT).firstOrNull()?.trim().orEmpty()
            if (primary.isEmpty() || primary == a) return null
            return "$primary\u0000$t"
        }

        fun matchesFavoriteSet(artist: String?, title: String?, favoriteKeys: Set<String>): Boolean {
            if (favoriteKeys.isEmpty()) return false
            val exact = canonicalTrackKey(artist, title) ?: return false
            if (exact in favoriteKeys) return true
            val primary = primaryArtistTrackKey(artist, title)
            if (primary != null && primary in favoriteKeys) return true
            return false
        }

        private fun computeEffectiveKeys(manual: Set<String>, imported: List<ImportedTrack>): Set<String> {
            val out = HashSet<String>(manual.size + imported.size * 2)
            out.addAll(manual)
            for (t in imported) {
                canonicalTrackKey(t.artist, t.title)?.let { out += it }
                primaryArtistTrackKey(t.artist, t.title)?.let { out += it }
            }
            return out
        }

        private fun normalize(raw: String?): String {
            return raw?.trim()?.lowercase(Locale.ROOT)?.replace(MULTI_SPACE, " ").orEmpty()
        }
    }
}
