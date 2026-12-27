package dev.kagami.telemetry.sync

import android.content.ClipData
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.system.ErrnoException
import android.system.OsConstants
import androidx.core.content.FileProvider
import dev.kagami.telemetry.ui.components.RecordingMask
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.net.ssl.SSLException

data class LanLogSnapshot(
    val lines: List<String> = emptyList(),
    val totalLines: Int = 0,
    val sizeBytes: Long = 0L,
    val pathLabel: String = "Download/Kagami/lan-sync.log",
    val updatedAtMs: Long = 0L,
    val rawText: String = ""
)

internal object LanLog {
    internal const val LOG_FILE_NAME = "lan-sync.log"
    internal const val ROTATED_LOG_FILE_NAME = "lan-sync.log.1"
    private const val MAX_LOG_BYTES = 256 * 1024L
    private const val MAX_UI_LINES = 400
    private const val PREFS_NAME = "kagami_lan_log_prefs"
    private const val KEY_PUBLIC_URI = "public_log_uri"
    private const val KEY_PUBLIC_NAME = "public_log_name"
    private const val PUBLIC_SUBDIR = "Kagami"
    private fun publicRelativePath(): String =
        "${Environment.DIRECTORY_DOWNLOADS ?: "Download"}/$PUBLIC_SUBDIR"
    private val IPV4_WITH_OPTIONAL_PORT = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}(?::\d{1,5})?\b""")
    private val DISPLAY_TIME_FORMAT = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss")

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    @Volatile
    private var legacyMigrated = false

    fun info(context: Context, stage: String) {
        logInternal(context, stage, null)
    }

    fun error(context: Context, stage: String, cause: Throwable? = null) {
        logInternal(context, stage, cause)
    }

    private fun logInternal(context: Context, stage: String, cause: Throwable?) {
        runCatching {
            val appCtx = context.applicationContext
            val dir = resolveLogDir(appCtx)
            migrateLegacyIfNeeded(appCtx, dir)
            append(dir, stage, cause)
            mirrorToPublicDownloads(appCtx, File(dir, LOG_FILE_NAME))
            _revision.value = _revision.value + 1L
        }
    }

    // Only fixed stage names, status codes and exception types. Never write messages or bodies.
    @Synchronized
    internal fun append(dir: File, stage: String, cause: Throwable?) {
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, LOG_FILE_NAME)
        if (file.length() >= MAX_LOG_BYTES) {
            file.copyTo(File(dir, ROTATED_LOG_FILE_NAME), overwrite = true)
            file.writeText("")
        }
        val types = formatCauseChain(cause)
        val suffix = if (types.isNotEmpty()) " $types" else ""
        file.appendText("${Instant.now()} $stage$suffix\n")
    }

    @Synchronized
    fun readSnapshot(context: Context): LanLogSnapshot {
        val appCtx = context.applicationContext
        val dir = resolveLogDir(appCtx)
        migrateLegacyIfNeeded(appCtx, dir)
        val currentFile = File(dir, LOG_FILE_NAME)
        val rotatedFile = File(dir, ROTATED_LOG_FILE_NAME)
        if (currentFile.exists() && currentFile.length() > 0L) {
            runCatching { mirrorToPublicDownloads(appCtx, currentFile) }
        }
        val (lines, totalLines) = readCombinedLines(dir, MAX_UI_LINES)
        val rawText = readFullText(dir)
        val sizeBytes = (if (currentFile.exists()) currentFile.length() else 0L) +
            (if (rotatedFile.exists()) rotatedFile.length() else 0L)
        val updatedAtMs = maxOf(
            if (currentFile.exists()) currentFile.lastModified() else 0L,
            if (rotatedFile.exists()) rotatedFile.lastModified() else 0L
        )
        return LanLogSnapshot(
            lines = lines,
            totalLines = totalLines,
            sizeBytes = sizeBytes,
            pathLabel = resolvePathLabel(appCtx, dir),
            updatedAtMs = updatedAtMs,
            rawText = rawText
        )
    }

    @Synchronized
    fun clear(context: Context) {
        runCatching {
            val appCtx = context.applicationContext
            val dir = resolveLogDir(appCtx)
            val currentFile = File(dir, LOG_FILE_NAME)
            val rotatedFile = File(dir, ROTATED_LOG_FILE_NAME)
            if (currentFile.exists()) currentFile.writeText("")
            if (rotatedFile.exists()) rotatedFile.delete()
            // Also clean any legacy private log files.
            File(appCtx.noBackupFilesDir, LOG_FILE_NAME).delete()
            File(appCtx.noBackupFilesDir, ROTATED_LOG_FILE_NAME).delete()
            mirrorToPublicDownloads(appCtx, currentFile)
            _revision.value = _revision.value + 1L
        }
    }

    @Synchronized
    fun exportToUri(context: Context, destinationUri: Uri): Boolean {
        val appCtx = context.applicationContext
        val dir = resolveLogDir(appCtx)
        migrateLegacyIfNeeded(appCtx, dir)
        val text = readFullText(dir)
        return runCatching {
            appCtx.contentResolver.openOutputStream(destinationUri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use {
                it.write(text)
            } ?: return false
            true
        }.getOrDefault(false)
    }

    @Synchronized
    fun createShareIntent(context: Context): Intent? {
        val appCtx = context.applicationContext
        val file = ensureShareableFile(appCtx) ?: return null
        return runCatching {
            val uri = FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.files", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Kagami LAN sync log")
                clipData = ClipData.newRawUri(LOG_FILE_NAME, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(send, "Поделиться логом синка").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }.getOrNull()
    }

    @Synchronized
    fun openExternalViewer(context: Context): Boolean {
        val appCtx = context.applicationContext
        val dir = resolveLogDir(appCtx)
        migrateLegacyIfNeeded(appCtx, dir)
        val file = ensureShareableFile(appCtx) ?: return false
        return runCatching {
            val uri = FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.files", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "text/plain")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun ensureShareableFile(appCtx: Context): File? {
        val dir = resolveLogDir(appCtx)
        migrateLegacyIfNeeded(appCtx, dir)
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, LOG_FILE_NAME)
        if (!file.exists()) {
            runCatching { file.writeText("") }.onFailure { return null }
        }
        return file
    }

    private fun resolveLogDir(appCtx: Context): File {
        val external = runCatching { appCtx.getExternalFilesDir("logs") }.getOrNull()
        val chosen = external ?: File(appCtx.filesDir, "logs")
        if (!chosen.exists()) chosen.mkdirs()
        return chosen
    }

    @Synchronized
    private fun migrateLegacyIfNeeded(appCtx: Context, targetDir: File) {
        if (legacyMigrated) return
        legacyMigrated = true
        runCatching {
            val legacyDir = appCtx.noBackupFilesDir
            val legacyFile = File(legacyDir, LOG_FILE_NAME)
            val legacyRotated = File(legacyDir, ROTATED_LOG_FILE_NAME)
            if (!legacyFile.exists() && !legacyRotated.exists()) return

            if (!targetDir.exists()) targetDir.mkdirs()
            val targetFile = File(targetDir, LOG_FILE_NAME)
            val targetRotated = File(targetDir, ROTATED_LOG_FILE_NAME)

            if (legacyRotated.exists() && legacyRotated.length() > 0L && !targetRotated.exists()) {
                legacyRotated.copyTo(targetRotated, overwrite = true)
            }
            if (legacyFile.exists() && legacyFile.length() > 0L) {
                val legacyText = legacyFile.readText()
                if (!targetFile.exists() || targetFile.length() == 0L) {
                    targetFile.writeText(legacyText)
                } else {
                    val existing = targetFile.readText()
                    val merged = (legacyText + existing).takeLast(MAX_LOG_BYTES.toInt())
                    targetFile.writeText(merged)
                }
            }
            legacyFile.delete()
            legacyRotated.delete()
            if (targetFile.exists()) {
                mirrorToPublicDownloads(appCtx, targetFile)
            }
        }
    }

    private fun resolvePathLabel(appCtx: Context, dir: File): String {
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cachedName = prefs.getString(KEY_PUBLIC_NAME, null)?.takeIf { it.isNotBlank() }
        if (cachedName != null) {
            return "${publicRelativePath()}/$cachedName"
        }
        val external = runCatching { appCtx.getExternalFilesDir("logs") }.getOrNull()
        return if (external != null && dir.absolutePath == external.absolutePath) {
            "${publicRelativePath()}/$LOG_FILE_NAME"
        } else {
            "files/logs/$LOG_FILE_NAME"
        }
    }

    /**
     * Mirrors the current log file into public `Download/Kagami/lan-sync.log` via MediaStore
     * (Android 10+ scoped storage, zero extra permissions required) so the user can open or
     * pull the log directly from any file manager or USB connection.
     */
    private fun mirrorToPublicDownloads(appCtx: Context, sourceFile: File) {
        val bytes = if (sourceFile.exists()) {
            runCatching { sourceFile.readBytes() }.getOrElse { ByteArray(0) }
        } else {
            ByteArray(0)
        }
        val resolver = appCtx.contentResolver
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        // 1. Try previously cached MediaStore URI owned by this app install.
        val cachedUriStr = prefs.getString(KEY_PUBLIC_URI, null)
        if (!cachedUriStr.isNullOrBlank()) {
            val cachedUri = runCatching { Uri.parse(cachedUriStr) }.getOrNull()
            if (cachedUri != null && writeBytesToUri(resolver, cachedUri, bytes)) {
                return
            }
        }

        // 2. Look up an existing writable entry in Download/Kagami/.
        val relPath = publicRelativePath()
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND (" +
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} = ?)"
        val selectionArgs = arrayOf(LOG_FILE_NAME, "$relPath/", relPath)
        val existingUri = runCatching {
            resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
                selection,
                selectionArgs,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val name = cursor.getString(1) ?: LOG_FILE_NAME
                    val candidate = ContentUris.withAppendedId(collection, id)
                    if (writeBytesToUri(resolver, candidate, bytes)) {
                        prefs.edit()
                            .putString(KEY_PUBLIC_URI, candidate.toString())
                            .putString(KEY_PUBLIC_NAME, name)
                            .apply()
                        return@use candidate
                    }
                }
                null
            }
        }.getOrNull()
        if (existingUri != null) return

        // 3. Create a fresh MediaStore entry in Download/Kagami/lan-sync.log.
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, LOG_FILE_NAME)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val inserted = runCatching { resolver.insert(collection, values) }.getOrNull() ?: return
        val written = writeBytesToUri(resolver, inserted, bytes)
        if (!written) {
            runCatching { resolver.delete(inserted, null, null) }
            return
        }
        runCatching {
            val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(inserted, ready, null, null)
        }
        val actualName = runCatching {
            resolver.query(
                inserted,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: LOG_FILE_NAME
        prefs.edit()
            .putString(KEY_PUBLIC_URI, inserted.toString())
            .putString(KEY_PUBLIC_NAME, actualName)
            .apply()
    }

    private fun writeBytesToUri(
        resolver: android.content.ContentResolver,
        uri: Uri,
        bytes: ByteArray
    ): Boolean {
        return runCatching {
            resolver.openOutputStream(uri, "wt")?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: return false
            true
        }.getOrDefault(false)
    }

    internal fun formatCauseChain(cause: Throwable?): String {
        if (cause == null) return ""
        return generateSequence(cause) { it.cause }.take(4).joinToString("/") { err ->
            val name = err.javaClass.simpleName.ifBlank { err.javaClass.name.substringAfterLast('.') }
            val errnoTag = extractSafeErrnoName(err)
            if (errnoTag != null) "$name($errnoTag)" else name
        }
    }

    private fun extractSafeErrnoName(err: Throwable): String? {
        if (err !is ErrnoException) return null
        val code = runCatching { err.errno }.getOrNull() ?: return null
        if (code == 0) return null
        return runCatching { OsConstants.errnoName(code) }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: "errno=$code"
    }

    internal fun readCombinedLines(dir: File, maxLines: Int = MAX_UI_LINES): Pair<List<String>, Int> {
        val all = ArrayList<String>()
        val rotated = File(dir, ROTATED_LOG_FILE_NAME)
        val current = File(dir, LOG_FILE_NAME)
        if (rotated.exists()) {
            runCatching {
                rotated.forEachLine(Charsets.UTF_8) { line ->
                    if (line.isNotBlank()) all.add(line)
                }
            }
        }
        if (current.exists()) {
            runCatching {
                current.forEachLine(Charsets.UTF_8) { line ->
                    if (line.isNotBlank()) all.add(line)
                }
            }
        }
        val total = all.size
        val tail = if (total > maxLines) all.subList(total - maxLines, total).toList() else all
        return tail to total
    }

    internal fun readFullText(dir: File): String {
        val sb = StringBuilder()
        val rotated = File(dir, ROTATED_LOG_FILE_NAME)
        val current = File(dir, LOG_FILE_NAME)
        if (rotated.exists()) {
            runCatching { sb.append(rotated.readText(Charsets.UTF_8)) }
        }
        if (current.exists()) {
            runCatching { sb.append(current.readText(Charsets.UTF_8)) }
        }
        return sb.toString()
    }

    internal fun maskForRecording(line: String): String =
        IPV4_WITH_OPTIONAL_PORT.replace(line, RecordingMask.MASKED_HOST)

    internal fun formatLineForDisplay(
        line: String,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Pair<String, String> {
        val spaceIdx = line.indexOf(' ')
        if (spaceIdx <= 0) return "" to line
        val head = line.substring(0, spaceIdx)
        val instant = runCatching { Instant.parse(head) }.getOrNull() ?: return "" to line
        val formattedTime = DISPLAY_TIME_FORMAT.format(instant.atZone(zoneId))
        val body = line.substring(spaceIdx + 1)
        return formattedTime to body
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
