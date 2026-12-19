package dev.kagami.telemetry.data.music

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Persistent local memory of favorite tracks keyed by normalized (artist, title).
 *
 * Solves the Android MediaSession limitation where players (like Lane) only expose liked state
 * while playing from Favorites or right after toggling heart: once Kagami observes a track as liked
 * (or the user marks it manually inside Kagami), it remains recognized as favorite in radio/wave too.
 */
class FavoriteTracksStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val _keys = MutableStateFlow(loadKeys())
    val keys: StateFlow<Set<String>> = _keys.asStateFlow()

    private fun loadKeys(): Set<String> =
        prefs.getStringSet(KEY_FAVORITES, emptySet()).orEmpty().toSet()

    fun isFavorite(artist: String?, title: String?): Boolean {
        val key = canonicalTrackKey(artist, title) ?: return false
        return key in _keys.value
    }

    @Synchronized
    fun markFavorite(artist: String?, title: String?) {
        val key = canonicalTrackKey(artist, title) ?: return
        if (key in _keys.value) return
        val next = _keys.value + key
        persist(next)
    }

    @Synchronized
    fun toggleFavorite(artist: String?, title: String?): Boolean {
        val key = canonicalTrackKey(artist, title) ?: return false
        val current = _keys.value
        val nowLiked = key !in current
        val next = if (nowLiked) current + key else current - key
        persist(next)
        return nowLiked
    }

    private fun persist(next: Set<String>) {
        prefs.edit().putStringSet(KEY_FAVORITES, next.toSet()).apply()
        _keys.value = next
    }

    companion object {
        private const val PREFS_NAME = "kagami_favorite_tracks"
        private const val KEY_FAVORITES = "favorite_keys"

        fun canonicalTrackKey(artist: String?, title: String?): String? {
            val t = title?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (t.isEmpty()) return null
            val a = artist?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return "$a\u0000$t"
        }
    }
}
