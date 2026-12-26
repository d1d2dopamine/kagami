package dev.kagami.telemetry.sync

import android.content.Context
import java.io.File
import java.io.IOException
import java.time.Instant
import javax.net.ssl.SSLException

internal object LanLog {
    fun error(context: Context, stage: String, cause: Throwable? = null) {
        runCatching { append(context.noBackupFilesDir, stage, cause) }
    }

    // Only fixed stage names, status codes and exception types. Never write messages or bodies.
    @Synchronized
    internal fun append(dir: File, stage: String, cause: Throwable?) {
        val file = File(dir, "lan-sync.log")
        if (file.length() >= 256 * 1024) {
            file.copyTo(File(dir, "lan-sync.log.1"), overwrite = true)
            file.writeText("")
        }
        val types = generateSequence(cause) { it.cause }.take(4)
            .joinToString("/") { it.javaClass.simpleName }
        file.appendText("${Instant.now()} $stage $types\n")
    }
}

// Retry only connection establishment. Never replay a POST or retry a rejected certificate.
internal fun <T> connectLan(wifi: (() -> T)?, fallback: () -> T): T {
    if (wifi != null) {
        try {
            return wifi()
        } catch (e: SSLException) {
            throw e
        } catch (_: IOException) {
            // Some VPNs reject explicitly bound sockets but route LAN on the default network.
        } catch (_: SecurityException) {
            // Network binding denied.
        }
    }
    return fallback()
}
