package dev.kagami.telemetry.diagnostics

import android.content.Context
import dev.kagami.telemetry.data.db.SyncSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal const val MEDIA_WRITE = "media_write"

@Serializable
internal data class Interruption(
    val source: String, val reason: String, val start: Long, val end: Long? = null
)

internal fun List<Interruption>.checked(
    source: String, status: String, now: Long, previous: Long = 0L
): List<Interruption> {
    val active = firstOrNull { it.source == source && it.end == null }
    val failure = status in setOf("error", "timeout", "no_permission", "unavailable")
    if (active != null && (now < active.start || active.reason == status)) return this
    val next = toMutableList()
    if (active != null) next[next.indexOf(active)] = active.copy(end = now)
    if (source == SyncSource.USAGE_EVENTS && previous > 0 && now - previous >= 3_600_000L && active == null) {
        next.add(0, Interruption(source, "pause", previous, now))
    }
    if (failure) next.add(0, Interruption(source, status, now))
    return next.filter { it.end == null } + next.filter { it.end != null }.take(50)
}

// Local diagnostics only. No package names, addresses, media titles or exception text.
internal class CollectionHistory(context: Context) {
    private val prefs = context.getSharedPreferences("collection_history", Context.MODE_PRIVATE)
    private val entries = MutableStateFlow(runCatching {
        Json.decodeFromString<List<Interruption>>(prefs.getString("entries", null) ?: "[]")
    }.getOrDefault(emptyList()))
    val history: StateFlow<List<Interruption>> = entries

    @Synchronized
    fun check(source: String, status: String, now: Long = System.currentTimeMillis(), previous: Long = 0L) {
        val next = entries.value.checked(source, status, now, previous)
        if (next == entries.value) return
        entries.value = next
        prefs.edit().putString("entries", Json.encodeToString(next)).apply()
    }
}
