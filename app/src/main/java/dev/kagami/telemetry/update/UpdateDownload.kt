package dev.kagami.telemetry.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Fetches the APK from a GitHub Release into `cacheDir/updates/` and hands it to Android's
 * system package installer via FileProvider (mirrors ikna's UpdateDownload.kt).
 */
class UpdateDownload(private val context: Context) {

    suspend fun fetch(
        release: UpdateRelease,
        onProgress: (percent: Int) -> Unit
    ): File? = withContext(Dispatchers.IO) {
        val name = UpdateLogic.apkFileName(release.tag, release.apkUrl)
        val dir = File(context.cacheDir, UPDATE_DIR)
        if (!dir.isDirectory && !dir.mkdirs()) return@withContext null
        dir.listFiles()?.forEach { it.delete() }

        val target = File(dir, name)
        val partial = File(dir, "$name.part")
        var conn: HttpURLConnection? = null
        try {
            // Prefer the immutable GitHub asset API URL (unique per asset ID) to prevent
            // rolling-tag CDN/proxy cache hits; fall back to browser_download_url if needed.
            val primaryUrl = release.apiAssetUrl.takeIf { it.startsWith("https://") } ?: release.apkUrl
            conn = openFollowingRedirects(primaryUrl)
                ?: if (primaryUrl != release.apkUrl) openFollowingRedirects(release.apkUrl) else null
            if (conn == null) return@withContext null

            val declared = conn.contentLengthLong
            val total = if (declared > 0L) declared else release.sizeBytes
            if (total > MAX_APK_BYTES) return@withContext null

            val digest = MessageDigest.getInstance("SHA-256")
            var read = 0L
            var shown = -1
            onProgress(0)
            conn.inputStream.use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        if (!isActive) return@withContext null
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        read += count
                        if (read > MAX_APK_BYTES) return@withContext null
                        val pct = if (total > 0L) ((read * 100L) / total).toInt().coerceIn(0, 99) else 0
                        if (pct != shown) {
                            shown = pct
                            onProgress(pct)
                        }
                    }
                    output.flush()
                }
            }

            if (read <= 0L) return@withContext null
            if (total > 0L && read < total) return@withContext null
            val expectedSha = release.expectedSha256
            if (!expectedSha.isNullOrBlank()) {
                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    partial.delete()
                    return@withContext null
                }
            }
            if (!partial.renameTo(target)) return@withContext null
            // Sanity-check the APK package name before handing to Android's installer
            @Suppress("DEPRECATION")
            val archiveInfo = runCatching {
                context.packageManager.getPackageArchiveInfo(target.absolutePath, 0)
            }.getOrNull()
            if (archiveInfo != null && archiveInfo.packageName != context.packageName) {
                target.delete()
                return@withContext null
            }
            onProgress(100)
            target
        } catch (cancelled: CancellationException) {
            partial.delete()
            target.delete()
            throw cancelled
        } catch (_: Exception) {
            partial.delete()
            target.delete()
            null
        } finally {
            conn?.disconnect()
            if (partial.exists()) partial.delete()
        }
    }

    private fun openFollowingRedirects(initialUrl: String): HttpURLConnection? {
        var currentUrl = initialUrl
        repeat(5) {
            val url = URL(currentUrl)
            if (url.protocol != "https" || url.host.lowercase() !in ALLOWED_UPDATE_HOSTS) {
                return null
            }
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/octet-stream")
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("Pragma", "no-cache")
                setRequestProperty("User-Agent", "kagami")
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_OK) {
                return conn
            }
            if (code in setOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) return null
                currentUrl = URL(url, loc).toString()
            } else {
                conn.disconnect()
                return null
            }
        }
        return null
    }

    companion object {
        const val UPDATE_DIR: String = "updates"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 60_000
        private const val BUFFER_BYTES = 64 * 1024
        private const val MAX_APK_BYTES = 250L * 1024L * 1024L

        val ALLOWED_UPDATE_HOSTS: Set<String> = setOf(
            "api.github.com",
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
        )

        fun canInstallPackages(context: Context): Boolean =
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

        fun openInstallPermission(context: Context) {
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + context.packageName)
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }

        fun installApk(context: Context, file: File): Boolean = runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            context.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrDefault(false)

        fun openUrlInBrowser(context: Context, url: String) {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }
}
