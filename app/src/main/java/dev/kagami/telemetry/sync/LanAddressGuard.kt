package dev.kagami.telemetry.sync

/**
 * Strict fail-closed private & mesh-VPN IPv4 allowlist.
 *
 * Allows:
 * - RFC1918 private LAN IPv4 (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`)
 * - RFC6598 private mesh-VPN IPv4 (`100.64.0.0/10` — Tailscale, Headscale, NetBird, etc.)
 *
 * Ensures kagami's sync client can NEVER connect to any public IP, domain name,
 * cloud relay, or non-private network address.
 */
object LanAddressGuard {
    private fun parseIpv4Octets(rawHost: String?): IntArray? {
        val host = rawHost?.trim() ?: return null
        if (host.isEmpty()) return null
        val parts = host.split('.')
        if (parts.size != 4) return null

        val octets = IntArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || (part.length > 1 && part.startsWith("0"))) return null
            val v = part.toIntOrNull() ?: return null
            if (v !in 0..255) return null
            octets[i] = v
        }
        return octets
    }

    fun isRfc1918Ipv4(rawHost: String?): Boolean {
        val octets = parseIpv4Octets(rawHost) ?: return false
        val a = octets[0]
        val b = octets[1]
        return when {
            a == 10 -> true // 10.0.0.0/8
            a == 172 && b in 16..31 -> true // 172.16.0.0/12
            a == 192 && b == 168 -> true // 192.168.0.0/16
            else -> false
        }
    }

    fun isCgnatMeshIpv4(rawHost: String?): Boolean {
        val octets = parseIpv4Octets(rawHost) ?: return false
        return octets[0] == 100 && octets[1] in 64..127 // 100.64.0.0/10
    }

    fun isAllowedLanIpv4(rawHost: String?): Boolean =
        isRfc1918Ipv4(rawHost) || isCgnatMeshIpv4(rawHost)

    fun requireAllowedLanEndpoint(host: String?, port: Int): Pair<String, Int> {
        val clean = host?.trim().orEmpty()
        require(isAllowedLanIpv4(clean)) {
            "Blocked non-private host '$clean': only RFC1918 LAN or 100.64.0.0/10 mesh-VPN IPv4 addresses are allowed"
        }
        require(port in 1024..65535) {
            "Invalid LAN sync port: $port"
        }
        return clean to port
    }

    fun parseHostPort(raw: String?, defaultPort: Int = 18443): Pair<String, Int>? {
        val cleaned = raw?.trim()
            ?.removePrefix("https://")
            ?.removePrefix("http://")
            ?.substringBefore('/')
            ?.trim()
            .orEmpty()
        if (cleaned.isEmpty()) return null
        val colonIdx = cleaned.lastIndexOf(':')
        val host: String
        val port: Int
        if (colonIdx > 0) {
            host = cleaned.substring(0, colonIdx).trim()
            port = cleaned.substring(colonIdx + 1).trim().toIntOrNull() ?: return null
        } else {
            host = cleaned
            port = defaultPort
        }
        return runCatching { requireAllowedLanEndpoint(host, port) }.getOrNull()
    }
}
