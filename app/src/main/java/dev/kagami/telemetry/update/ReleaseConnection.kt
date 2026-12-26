package dev.kagami.telemetry.update

import java.net.HttpURLConnection
import java.net.URL

/** Scope signed redirect URLs to a single download. Share the API redirect across all parts. */
internal class ReleaseConnection {
    private val redirects = mutableMapOf<String, String>()

    fun open(initialUrl: String, range: LongRange?): HttpURLConnection? {
        var currentUrl = initialUrl
        repeat(5) {
            val url = URL(currentUrl)
            if (url.protocol != "https" || url.host.lowercase() !in ALLOWED_UPDATE_HOSTS) return null
            if (url.host == "api.github.com" || url.host == "github.com") {
                synchronized(redirects) {
                    val cached = redirects[currentUrl]
                    if (cached != null) {
                        currentUrl = cached
                    } else {
                        val conn = request(url, range)
                        if (conn.responseCode == 200 || conn.responseCode == 206) return conn
                        val next = redirect(conn) ?: return null
                        redirects[currentUrl] = next
                        currentUrl = next
                    }
                }
            } else {
                val conn = request(url, range)
                if (conn.responseCode == 200 || conn.responseCode == 206) return conn
                currentUrl = redirect(conn) ?: return null
            }
        }
        return null
    }

    private fun redirect(conn: HttpURLConnection): String? {
        try {
            if (conn.responseCode !in setOf(301, 302, 303, 307, 308)) return null
            val location = conn.getHeaderField("Location")?.takeIf { it.isNotBlank() } ?: return null
            return URL(conn.url, location).toString()
        } finally {
            conn.disconnect()
        }
    }

    private fun request(url: URL, range: LongRange?): HttpURLConnection {
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/octet-stream")
                setRequestProperty("Accept-Encoding", "identity")
                if (range != null) setRequestProperty("Range", "bytes=${range.first}-${range.last}")
                setRequestProperty("User-Agent", "kagami")
            }
            conn.responseCode
            return conn
        } catch (e: Exception) {
            conn.disconnect()
            throw e
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 20_000


        val ALLOWED_UPDATE_HOSTS: Set<String> = setOf(
            "api.github.com",
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
        )

    }
}
