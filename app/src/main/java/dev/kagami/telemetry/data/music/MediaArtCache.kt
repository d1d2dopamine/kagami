package dev.kagami.telemetry.data.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * 100% local-only LRU album-art cache fed strictly from in-memory Android MediaMetadata bitmaps.
 * Zero network calls, zero extra permissions, zero Room schema changes.
 */
class MediaArtCache(context: Context) {
    private val cacheDir = File(context.applicationContext.filesDir, DIR_NAME).apply { mkdirs() }
    private val memory = object : LruCache<String, ImageBitmap>(MEMORY_MAX_ITEMS) {}

    // Retain full detail for the player without expanding the thumbnail cache.
    private val playerArt = LruCache<String, ImageBitmap>(2)

    fun playerCover(artist: String?, title: String?, packageName: String?): ImageBitmap? =
        artKey(artist, title, packageName)?.let { playerArt.get(it) }

    @Synchronized
    fun storePlayerArt(artist: String?, title: String?, packageName: String?, bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        val key = artKey(artist, title, packageName) ?: return
        val edge = maxOf(bitmap.width, bitmap.height)
        val current = playerArt.get(key)
        if (current == null || maxOf(current.width, current.height) < minOf(edge, PLAYER_EDGE)) {
            runCatching { scaleDown(bitmap, PLAYER_EDGE).asImageBitmap() }.getOrNull()?.let {
                playerArt.put(key, it)
                _revision.value += 1
            }
        }
        storeIfAbsent(artist, title, packageName, bitmap)
    }

    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    @Synchronized
    fun storeIfAbsent(artist: String?, title: String?, packageName: String?, bitmap: Bitmap?) {
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return
        val key = artKey(artist, title, packageName) ?: return
        val target = File(cacheDir, "$key.webp")
        if (target.exists() && target.length() > 0L) {
            target.setLastModified(System.currentTimeMillis())
            return
        }
        runCatching {
            val scaled = scaleDown(bitmap, MAX_EDGE_PX)
            val tmp = File(cacheDir, "$key.tmp")
            FileOutputStream(tmp).use { out ->
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                scaled.compress(format, WEBP_QUALITY, out)
            }
            if (tmp.length() > 0L) {
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                memory.put(key, scaled.asImageBitmap())
                trimDiskIfNeeded()
                _revision.value = _revision.value + 1
            } else {
                tmp.delete()
            }
            if (scaled !== bitmap && !scaled.isRecycled) {
                // Keep scaled referenced inside ImageBitmap in memory cache; do not recycle.
            }
        }
    }

    fun peekMemory(artist: String?, title: String?, packageName: String? = null): ImageBitmap? {
        val key = artKey(artist, title, packageName) ?: return null
        return memory.get(key)
    }

    suspend fun load(artist: String?, title: String?, packageName: String? = null): ImageBitmap? {
        val key = artKey(artist, title, packageName) ?: return null
        memory.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            val file = File(cacheDir, "$key.webp")
            if (!file.exists() || file.length() <= 0L) return@withContext null
            runCatching {
                val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return@runCatching null
                val img = bmp.asImageBitmap()
                memory.put(key, img)
                img
            }.getOrNull()
        }
    }

    fun cacheSizeBytes(): Long {
        return cacheDir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
    }

    private fun trimDiskIfNeeded() {
        val files = cacheDir.listFiles()?.filter { it.isFile && it.name.endsWith(".webp") } ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_DISK_BYTES) return
        val oldestFirst = files.sortedBy { it.lastModified() }
        for (file in oldestFirst) {
            if (total <= TARGET_DISK_BYTES) break
            val len = file.length()
            if (file.delete()) {
                total -= len
            }
        }
    }

    companion object {
        private const val DIR_NAME = "media_art"
        private const val PLAYER_EDGE = 640
        private const val MAX_EDGE_PX = 160
        private const val WEBP_QUALITY = 82
        private const val MEMORY_MAX_ITEMS = 72
        private const val MAX_DISK_BYTES = 2L * 1024L * 1024L
        private const val TARGET_DISK_BYTES = 1536L * 1024L

        fun artKey(artist: String?, title: String?, packageName: String? = null): String? {
            val cleanTitle = title?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (cleanTitle.isEmpty()) return null
            val cleanArtist = artist?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val raw = if (cleanArtist.isNotEmpty()) {
                "$cleanArtist\u0000$cleanTitle"
            } else {
                val pkg = packageName?.trim()?.lowercase(Locale.ROOT).orEmpty()
                "$pkg\u0000$cleanTitle"
            }
            val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            return digest.take(12).joinToString("") { "%02x".format(it) }
        }

        private fun scaleDown(src: Bitmap, maxEdge: Int): Bitmap {
            val w = src.width
            val h = src.height
            val longest = maxOf(w, h)
            if (longest <= maxEdge) {
                return src.copy(Bitmap.Config.ARGB_8888, false) ?: src
            }
            val ratio = maxEdge.toFloat() / longest.toFloat()
            val tw = (w * ratio).toInt().coerceAtLeast(1)
            val th = (h * ratio).toInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(src, tw, th, true)
        }
    }
}
