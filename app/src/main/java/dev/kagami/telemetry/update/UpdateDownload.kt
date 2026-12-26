package dev.kagami.telemetry.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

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
        downloadLock.withLock {
            val target = File(dir, name)
            try {
                if (!ApkTransfer(ReleaseConnection()::open, onProgress).download(release, target)) {
                    return@withContext null
                }
                // Sanity-check the APK package name before handing to Android's installer
                @Suppress("DEPRECATION")
                val archiveInfo = runCatching {
                    context.packageManager.getPackageArchiveInfo(target.absolutePath, 0)
                }.getOrNull()
                if (archiveInfo?.packageName != context.packageName) {
                    target.delete()
                    return@withContext null
                }
                onProgress(100)
                target
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }

    companion object {
        const val UPDATE_DIR: String = "updates"
        private val downloadLock = Mutex()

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
