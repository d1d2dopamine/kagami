package dev.kagami.telemetry.collector

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Computes salted local SHA-256 fingerprints for network identity (LinkProperties or BSSID).
 * Never stores raw MAC addresses, SSIDs, or IP addresses — allows private home/away grouping without GPS.
 */
class BssidHasher(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    fun hashOrNull(rawBssid: String?): String? {
        val normalized = normalizeBssid(rawBssid) ?: return null
        return hashWithSalt(normalized, getOrCreateSalt())
    }

    fun hashNetworkFingerprintOrNull(rawFingerprint: String?): String? {
        val clean = rawFingerprint?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return hashWithSalt(clean, getOrCreateSalt())
    }

    private fun getOrCreateSalt(): String {
        val existing = prefs.getString(KEY_SALT, null)
        if (!existing.isNullOrBlank()) return existing
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val created = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString(KEY_SALT, created).apply()
        return created
    }

    companion object {
        private const val PREFS_NAME = "kagami_local_crypto"
        private const val KEY_SALT = "bssid_salt_v1"

        private val INVALID_BSSIDS = setOf(
            "00:00:00:00:00:00",
            "02:00:00:00:00:00",
            "ff:ff:ff:ff:ff:ff"
        )

        fun normalizeBssid(raw: String?): String? {
            val trimmed = raw?.trim()?.lowercase() ?: return null
            if (trimmed.isEmpty() || trimmed in INVALID_BSSIDS) return null
            if (trimmed.length != 17 || trimmed.count { it == ':' } != 5) return null
            return trimmed
        }

        fun hashWithSalt(value: String, salt: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$salt:$value".toByteArray(Charsets.UTF_8))
            return digest.take(8).joinToString("") { "%02x".format(it) }
        }
    }
}
