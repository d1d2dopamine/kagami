package dev.kagami.telemetry.sync

/**
 * Strict fail-closed RFC1918 private IPv4 allowlist.
 *
 * Ensures kagami's LAN sync client can NEVER connect to any public IP, domain name,
 * cloud relay, or non-private network address.
 */
object LanAddressGuard {
    fun isAllowedLanIpv4(rawHost: String?): Boolean {
        val host = rawHost?.trim() ?: return false
        if (host.isEmpty()) return false
        val parts = host.split('.')
        if (parts.size != 4) return false

        val octets = IntArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || (part.length > 1 && part.startsWith("0"))) return false
            val v = part.toIntOrNull() ?: return false
            if (v !in 0..255) return false
            octets[i] = v
        }

        val a = octets[0]
        val b = octets[1]
        return when {
            a == 10 -> true // 10.0.0.0/8
            a == 172 && b in 16..31 -> true // 172.16.0.0/12
            a == 192 && b == 168 -> true // 192.168.0.0/16
            else -> false
        }
    }

    fun requireAllowedLanEndpoint(host: String?, port: Int): Pair<String, Int> {
        val clean = host?.trim().orEmpty()
        require(isAllowedLanIpv4(clean)) {
            "Blocked non-LAN host '$clean': only private RFC1918 IPv4 addresses are allowed"
        }
        require(port in 1024..65535) {
            "Invalid LAN sync port: $port"
        }
        return clean to port
    }
}
