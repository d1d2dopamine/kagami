package dev.kagami.telemetry.ui.components

import androidx.compose.runtime.compositionLocalOf

/**
 * UI-level Recording Mode ("Режим записи").
 *
 * Masks only personal/network identifiers (LAN IP/port, Wi-Fi hashes, home/away presence,
 * invite URIs, server/device IDs, personal notes, and device build identifiers).
 * Intentionally keeps apps, music tracks, artists, and taste profile untouched.
 * Never sets FLAG_SECURE so screen recordings stay clear and usable.
 */
val LocalRecordingMode = compositionLocalOf { false }

object RecordingMask {
    const val MASKED_HOST = "•••.•••.•••.•••:••••"
    const val MASKED_HASH = "#••••••"
    const val MASKED_DEVICE = "устройство скрыто"
    const val MASKED_AUDIO_DEVICE = "аудио скрыто"
    const val MASKED_INVITE = "скрыто в режиме записи"

    fun audioDevice(name: String?, recordingMode: Boolean): String? {
        if (name.isNullOrBlank()) return null
        return if (recordingMode) MASKED_AUDIO_DEVICE else name
    }

    fun lanAddress(host: String?, port: Int, recordingMode: Boolean): String {
        if (recordingMode) return MASKED_HOST
        return "${host ?: "—"}:$port"
    }

    fun wifiHash(hash: String?, recordingMode: Boolean): String {
        if (hash == null) return "не задана"
        return if (recordingMode) MASKED_HASH else "#${hash.take(6)}…"
    }

    fun deviceSummary(manufacturer: String, model: String, apiLevel: Int, recordingMode: Boolean): String {
        return if (recordingMode) {
            "$MASKED_DEVICE · API $apiLevel"
        } else {
            "$manufacturer $model · API $apiLevel"
        }
    }
}
