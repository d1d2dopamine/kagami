package dev.kagami.telemetry.data.music

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class PlaylistAddedInfo(
    val addedAtMs: Long? = null,
    val approximate: Boolean = false
)

@Serializable
data class SyncedFavoriteTrack(
    val artist: String = "",
    val title: String,
    val addedAtMs: Long? = null,
    val approximate: Boolean = false,
    val source: String = "manual"
)

/**
 * Persistent local memory of favorite tracks + imported playlists (stored outside Room v1).
 *
 * Tracks honest "added to playlist" timestamps when known:
 * - exact timestamp when user toggles a favorite inside Kagami,
 * - exact timestamp from CSV/JSON `added_at` columns during playlist import,
 * - exact timestamp when MediaSession observes an unliked track transition to liked,
 * - approximate timestamp when a track first appears in a subsequent playlist re-import diff,
 * - `null` when unknown (e.g. legacy imports without date column or pre-existing favorites),
 *   so the UI can explicitly tell the user the addition date is unknown.
 */
class FavoriteTracksStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val importedFile = File(appContext.filesDir, IMPORTED_FILE_NAME)
    private val addedMetaFile = File(appContext.filesDir, ADDED_META_FILE_NAME)
    private val json = Json { ignoreUnknownKeys = true }

    private val observedUnlikedKeys = ConcurrentHashMap.newKeySet<String>()

    private val _importedTracks = MutableStateFlow(loadImported())
    val importedTracks: StateFlow<List<ImportedTrack>> = _importedTracks.asStateFlow()

    private val manualAddedMeta: MutableMap<String, PlaylistAddedInfo> = loadAddedMeta().toMutableMap()

    private val _protectedKeys = MutableStateFlow(computeEffectiveKeys(loadAutoKeys(), _importedTracks.value))
    val protectedKeys: StateFlow<Set<String>> = _protectedKeys.asStateFlow()

    private val _keys = MutableStateFlow(computeEffectiveKeys(loadManualKeys() + loadAutoKeys(), _importedTracks.value))
    val keys: StateFlow<Set<String>> = _keys.asStateFlow()

    private val _addedDates = MutableStateFlow(computeEffectiveAddedDates(manualAddedMeta, _importedTracks.value))
    val addedDates: StateFlow<Map<String, PlaylistAddedInfo>> = _addedDates.asStateFlow()

    private fun loadManualKeys(): Set<String> =
        prefs.getStringSet(KEY_FAVORITES, emptySet()).orEmpty().toSet()

    private fun loadAutoKeys(): Set<String> =
        prefs.getStringSet(KEY_AUTO_FAVORITES, emptySet()).orEmpty().toSet()

    private fun loadImported(): List<ImportedTrack> {
        if (!importedFile.exists() || importedFile.length() <= 0L) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(ImportedTrack.serializer()), importedFile.readText())
        }.getOrDefault(emptyList())
    }

    private fun loadAddedMeta(): Map<String, PlaylistAddedInfo> {
        if (!addedMetaFile.exists() || addedMetaFile.length() <= 0L) return emptyMap()
        return runCatching {
            json.decodeFromString(
                MapSerializer(String.serializer(), PlaylistAddedInfo.serializer()),
                addedMetaFile.readText()
            )
        }.getOrDefault(emptyMap())
    }

    fun isFavorite(artist: String?, title: String?): Boolean {
        val current = _keys.value
        return matchesFavoriteSet(artist, title, current)
    }

    /**
     * Returns true when a track was automatically detected as liked by a player (MediaSession)
     * or imported from the user's playlist. Protected favorites cannot be accidentally unliked
     * by a stray tap in the list.
     */
    fun isProtectedFavorite(artist: String?, title: String?): Boolean {
        return matchesFavoriteSet(artist, title, _protectedKeys.value)
    }

    fun recordObservedUnliked(artist: String?, title: String?) {
        val key = canonicalTrackKey(artist, title) ?: return
        if (observedUnlikedKeys.size > 4_000) observedUnlikedKeys.clear()
        observedUnlikedKeys.add(key)
        primaryArtistTrackKey(artist, title)?.let { observedUnlikedKeys.add(it) }
    }

    fun wasObservedUnliked(artist: String?, title: String?): Boolean {
        val exact = canonicalTrackKey(artist, title) ?: return false
        if (exact in observedUnlikedKeys) return true
        val primary = primaryArtistTrackKey(artist, title)
        return primary != null && primary in observedUnlikedKeys
    }

    @Synchronized
    fun markFavorite(
        artist: String?,
        title: String?,
        addedAtMs: Long? = null,
        approximate: Boolean = false
    ) {
        val key = canonicalTrackKey(artist, title) ?: return
        observedUnlikedKeys.remove(key)
        primaryArtistTrackKey(artist, title)?.let { observedUnlikedKeys.remove(it) }
        val auto = loadAutoKeys()
        var changed = false
        val nextAuto = if (key in auto) auto else {
            changed = true
            val updated = auto + key
            prefs.edit().putStringSet(KEY_AUTO_FAVORITES, updated.toSet()).apply()
            updated
        }
        if (addedAtMs != null && addedAtMs > 0L) {
            val prev = manualAddedMeta[key]
            val shouldUpgrade = prev == null || prev.addedAtMs == null || (prev.approximate && !approximate)
            if (shouldUpgrade) {
                manualAddedMeta[key] = PlaylistAddedInfo(addedAtMs = addedAtMs, approximate = approximate)
                persistAddedMeta()
                changed = true
            }
        }
        if (changed) {
            _protectedKeys.value = computeEffectiveKeys(nextAuto, _importedTracks.value)
            _keys.value = computeEffectiveKeys(loadManualKeys() + nextAuto, _importedTracks.value)
            _addedDates.value = computeEffectiveAddedDates(manualAddedMeta, _importedTracks.value)
        }
    }

    @Synchronized
    fun toggleFavorite(
        artist: String?,
        title: String?,
        nowMs: Long = System.currentTimeMillis(),
        allowRemoveProtected: Boolean = false
    ): Boolean {
        val key = canonicalTrackKey(artist, title) ?: return false
        val primary = primaryArtistTrackKey(artist, title)
        val manual = loadManualKeys()
        val auto = loadAutoKeys()
        val effective = _keys.value
        val currentlyLiked = matchesFavoriteSet(artist, title, effective)
        if (currentlyLiked) {
            if (!allowRemoveProtected && isProtectedFavorite(artist, title)) {
                // Keep player-detected / imported favorites locked against accidental single taps.
                return true
            }
            val nextManual = manual - key - listOfNotNull(primary).toSet()
            val nextAuto = auto - key - listOfNotNull(primary).toSet()
            prefs.edit()
                .putStringSet(KEY_FAVORITES, nextManual.toSet())
                .putStringSet(KEY_AUTO_FAVORITES, nextAuto.toSet())
                .apply()
            val metaRemoved = (manualAddedMeta.remove(key) != null) ||
                (primary != null && manualAddedMeta.remove(primary) != null)
            if (metaRemoved) persistAddedMeta()
            val remainingImported = _importedTracks.value.filterNot {
                val k = canonicalTrackKey(it.artist, it.title)
                val p = primaryArtistTrackKey(it.artist, it.title)
                k == key || (primary != null && (k == primary || p == primary))
            }
            if (remainingImported.size != _importedTracks.value.size) {
                persistImported(remainingImported)
            }
            _protectedKeys.value = computeEffectiveKeys(nextAuto, remainingImported)
            _keys.value = computeEffectiveKeys(nextManual + nextAuto, remainingImported)
            _addedDates.value = computeEffectiveAddedDates(manualAddedMeta, remainingImported)
            return false
        } else {
            observedUnlikedKeys.remove(key)
            if (primary != null) observedUnlikedKeys.remove(primary)
            val nextManual = manual + key
            prefs.edit().putStringSet(KEY_FAVORITES, nextManual.toSet()).apply()
            manualAddedMeta[key] = PlaylistAddedInfo(addedAtMs = nowMs, approximate = false)
            persistAddedMeta()
            _keys.value = computeEffectiveKeys(nextManual + auto, _importedTracks.value)
            _addedDates.value = computeEffectiveAddedDates(manualAddedMeta, _importedTracks.value)
            return true
        }
    }

    @Synchronized
    fun importPlaylist(
        newTracks: List<ImportedTrack>,
        nowMs: Long = System.currentTimeMillis()
    ): Int {
        if (newTracks.isEmpty()) return 0
        val existing = _importedTracks.value
        val hadPreviousSnapshot = existing.isNotEmpty()
        val indexByKey = HashMap<String, Int>(existing.size * 2)
        val merged = ArrayList<ImportedTrack>(existing.size + newTracks.size)
        for (t in existing) {
            val k = canonicalTrackKey(t.artist, t.title)
            if (k != null) indexByKey[k] = merged.size
            merged += t
        }
        var added = 0
        var upgradedDates = false
        for (t in newTracks) {
            val key = canonicalTrackKey(t.artist, t.title) ?: continue
            val existingIdx = indexByKey[key]
            if (existingIdx == null) {
                val stamped = when {
                    t.addedAtMs != null -> t
                    hadPreviousSnapshot -> t.copy(addedAtMs = nowMs, addedApproximate = true)
                    else -> t.copy(addedAtMs = null, addedApproximate = false)
                }
                indexByKey[key] = merged.size
                merged += stamped
                added++
            } else {
                // Backfill exact date if previously unknown or approximate
                val cur = merged[existingIdx]
                if (t.addedAtMs != null && (cur.addedAtMs == null || (cur.addedApproximate && !t.addedApproximate))) {
                    merged[existingIdx] = cur.copy(
                        addedAtMs = t.addedAtMs,
                        addedApproximate = t.addedApproximate
                    )
                    upgradedDates = true
                }
            }
        }
        if (added > 0 || upgradedDates) {
            persistImported(merged)
            val auto = loadAutoKeys()
            _protectedKeys.value = computeEffectiveKeys(auto, merged)
            _keys.value = computeEffectiveKeys(loadManualKeys() + auto, merged)
            _addedDates.value = computeEffectiveAddedDates(manualAddedMeta, merged)
        }
        return added
    }

    fun exportForSync(): List<SyncedFavoriteTrack> {
        return buildSyncFavorites(
            manualKeys = loadManualKeys(),
            autoKeys = loadAutoKeys(),
            imported = _importedTracks.value,
            addedMeta = _addedDates.value
        )
    }

    @Synchronized
    fun clearImported() {
        persistImported(emptyList())
        val auto = loadAutoKeys()
        _protectedKeys.value = computeEffectiveKeys(auto, emptyList())
        _keys.value = computeEffectiveKeys(loadManualKeys() + auto, emptyList())
        _addedDates.value = computeEffectiveAddedDates(manualAddedMeta, emptyList())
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

    private fun persistAddedMeta() {
        runCatching {
            if (manualAddedMeta.isEmpty()) {
                addedMetaFile.delete()
            } else {
                val encoded = json.encodeToString(
                    MapSerializer(String.serializer(), PlaylistAddedInfo.serializer()),
                    manualAddedMeta.toMap()
                )
                val tmp = File(appContext.filesDir, "$ADDED_META_FILE_NAME.tmp")
                tmp.writeText(encoded)
                if (!tmp.renameTo(addedMetaFile)) {
                    tmp.copyTo(addedMetaFile, overwrite = true)
                    tmp.delete()
                }
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "kagami_favorite_tracks"
        private const val KEY_FAVORITES = "favorite_keys"
        private const val KEY_AUTO_FAVORITES = "auto_favorite_keys"
        private const val IMPORTED_FILE_NAME = "imported_favorites.json"
        private const val ADDED_META_FILE_NAME = "favorite_added_meta.json"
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

        fun lookupAddedInfo(
            artist: String?,
            title: String?,
            addedMap: Map<String, PlaylistAddedInfo>
        ): PlaylistAddedInfo? {
            if (addedMap.isEmpty()) return null
            val exact = canonicalTrackKey(artist, title) ?: return null
            addedMap[exact]?.let { return it }
            val primary = primaryArtistTrackKey(artist, title)
            if (primary != null) {
                addedMap[primary]?.let { return it }
            }
            return null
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

        private fun computeEffectiveAddedDates(
            manual: Map<String, PlaylistAddedInfo>,
            imported: List<ImportedTrack>
        ): Map<String, PlaylistAddedInfo> {
            val out = HashMap<String, PlaylistAddedInfo>(manual.size + imported.size * 2)
            fun putBest(key: String, candidate: PlaylistAddedInfo) {
                if (candidate.addedAtMs == null) return
                val cur = out[key]
                val better = cur == null ||
                    cur.addedAtMs == null ||
                    (cur.approximate && !candidate.approximate) ||
                    (cur.approximate == candidate.approximate && candidate.addedAtMs < cur.addedAtMs)
                if (better) out[key] = candidate
            }
            for ((k, info) in manual) {
                putBest(k, info)
            }
            for (t in imported) {
                val ts = t.addedAtMs ?: continue
                val info = PlaylistAddedInfo(addedAtMs = ts, approximate = t.addedApproximate)
                canonicalTrackKey(t.artist, t.title)?.let { putBest(it, info) }
                primaryArtistTrackKey(t.artist, t.title)?.let { putBest(it, info) }
            }
            return out
        }

        fun buildSyncFavorites(
            manualKeys: Set<String>,
            autoKeys: Set<String>,
            imported: List<ImportedTrack>,
            addedMeta: Map<String, PlaylistAddedInfo>
        ): List<SyncedFavoriteTrack> {
            val byKey = LinkedHashMap<String, SyncedFavoriteTrack>()
            for (t in imported) {
                val key = canonicalTrackKey(t.artist, t.title) ?: continue
                val info = addedMeta[key]
                byKey[key] = SyncedFavoriteTrack(
                    artist = t.artist.trim(),
                    title = t.title.trim(),
                    addedAtMs = t.addedAtMs ?: info?.addedAtMs,
                    approximate = if (t.addedAtMs != null) t.addedApproximate else (info?.approximate ?: false),
                    source = "imported"
                )
            }
            fun addKeySet(keys: Set<String>, src: String) {
                for (rawKey in keys) {
                    val parts = rawKey.split('\u0000')
                    if (parts.size != 2) continue
                    val artist = parts[0].trim()
                    val title = parts[1].trim()
                    if (title.isEmpty()) continue
                    val key = canonicalTrackKey(artist, title) ?: continue
                    val info = addedMeta[key]
                    val existing = byKey[key]
                    if (existing == null) {
                        byKey[key] = SyncedFavoriteTrack(
                            artist = artist,
                            title = title,
                            addedAtMs = info?.addedAtMs,
                            approximate = info?.approximate ?: false,
                            source = src
                        )
                    } else if (existing.addedAtMs == null && info?.addedAtMs != null) {
                        byKey[key] = existing.copy(
                            addedAtMs = info.addedAtMs,
                            approximate = info.approximate
                        )
                    }
                }
            }
            addKeySet(autoKeys, "auto")
            addKeySet(manualKeys, "manual")
            return byKey.values.sortedWith(
                compareByDescending<SyncedFavoriteTrack> { it.addedAtMs ?: Long.MIN_VALUE }
                    .thenBy { it.artist.lowercase(Locale.ROOT) }
                    .thenBy { it.title.lowercase(Locale.ROOT) }
            )
        }

        private fun normalize(raw: String?): String {
            return raw?.trim()?.lowercase(Locale.ROOT)?.replace(MULTI_SPACE, " ").orEmpty()
        }
    }
}
