package dev.kagami.telemetry.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.security.MessageDigest

/** Only a published digest can identify reusable bytes across rolling releases. */
internal class ApkTransfer(
    private val open: (String, LongRange?) -> HttpURLConnection?,
    private val progress: (Int) -> Unit
) {
    private var shown = -1

    @Synchronized
    private fun report(bytes: Long, size: Long) {
        val percent = if (size > 0) (bytes * 99 / size).coerceIn(0, 99).toInt() else 0
        if (percent > shown) {
            shown = percent
            progress(percent)
        }
    }

    suspend fun download(release: UpdateRelease, target: File): Boolean {
        val size = release.sizeBytes
        if (size > MAX_BYTES) return false
        val sha = release.expectedSha256?.let(UpdateLogic::parseSha256Digest)
        if (!release.expectedSha256.isNullOrBlank() && sha == null) return false
        val dir = target.parentFile ?: return false
        val urls = listOf(release.apiAssetUrl, release.apkUrl).filter { it.startsWith("https://") }.distinct()
        val tmp = File(dir, "${target.name}.part")
        val pieces = List(3) { File(dir, "$sha.$it.chunk") }
        val ranged = sha != null && size >= 8L * 1024 * 1024
        dir.listFiles()?.forEach { if (it != target && (!ranged || it !in pieces)) it.delete() }
        report(0, size)
        if (sha != null && target.isFile && target.length() == size &&
            digest(target) == sha) return true
        target.delete()
        try {
            if (ranged) {
                val ranges = pieces.indices.map { size * it / 3 until size * (it + 1) / 3 }
                pieces.forEachIndexed { i, file ->
                    if (file.length() > ranges[i].lengthBytes) file.delete()
                }
                val done = pieces.map { it.length() }.toLongArray()
                report(done.sum(), size)
                try {
                    coroutineScope {
                        pieces.mapIndexed { i, file ->
                            async(Dispatchers.IO) {
                                val range = ranges[i]
                                if (file.length() == range.lengthBytes) return@async
                                var failure: IOException? = null
                                for (url in urls) {
                                    currentCoroutineContext().ensureActive()
                                    val start = range.first + file.length()
                                    if (start > range.last) return@async
                                    val request = start..range.last
                                    try {
                                        val conn = open(url, request) ?: continue
                                        try {
                                            val expected = "bytes $start-${range.last}/$size"
                                            if (conn.responseCode != 206 || conn.getHeaderField("Content-Range") != expected) {
                                                throw UnsupportedRange()
                                            }
                                            copy(conn.inputStream, file, request.lengthBytes, append = true) { count ->
                                                synchronized(done) {
                                                    done[i] += count
                                                    report(done.sum(), size)
                                                }
                                            }
                                            return@async
                                        } finally {
                                            conn.disconnect()
                                        }
                                    } catch (e: IOException) {
                                        failure = e
                                    }
                                }
                                throw failure ?: UnsupportedRange()
                            }
                        }.awaitAll()
                    }
                    val hash = MessageDigest.getInstance("SHA-256")
                    tmp.outputStream().buffered(BUFFER).use { output ->
                        for (file in pieces) {
                            currentCoroutineContext().ensureActive()
                            file.inputStream().use { input ->
                                java.security.DigestInputStream(input, hash).copyTo(output, BUFFER)
                            }
                        }
                    }
                    if (tmp.length() == size && hash.hex() == sha) {
                        if (!tmp.renameTo(target)) return false
                        pieces.forEach { it.delete() }
                        return true
                    }
                    // A stale or corrupted chunk must not poison future attempts.
                    pieces.forEach { it.delete() }
                } catch (_: UnsupportedRange) {
                    // A proxy may ignore Range. Use one complete response in that case.
                }
            }
            for (url in urls) {
                currentCoroutineContext().ensureActive()
                try {
                    val conn = open(url, null) ?: continue
                    try {
                        if (conn.responseCode != 200) continue
                        val total = if (size > 0) size else conn.contentLengthLong
                        if (total > MAX_BYTES) return false
                        var read = 0L
                        copy(conn.inputStream, tmp, total, append = false) {
                            read += it
                            report(read, total)
                        }
                        if (sha != null && digest(tmp) != sha) continue
                        if (!tmp.renameTo(target)) return false
                        pieces.forEach { it.delete() }
                        return true
                    } finally {
                        conn.disconnect()
                    }
                } catch (_: IOException) {
                    currentCoroutineContext().ensureActive()
                }
            }
            return false
        } finally {
            tmp.delete()
        }
    }

    private suspend fun copy(input: InputStream, file: File, expected: Long, append: Boolean, tick: (Long) -> Unit) {
        input.use {
            java.io.FileOutputStream(file, append).buffered(BUFFER).use { output ->
                val buffer = ByteArray(BUFFER)
                var read = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    read += n
                    if (read > MAX_BYTES || (expected > 0 && read > expected)) throw IOException("Oversized APK")
                    output.write(buffer, 0, n)
                    tick(n.toLong())
                }
                if (read == 0L || (expected > 0 && read != expected)) throw IOException("Incomplete APK")
            }
        }
    }

    private fun digest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                hash.update(buffer, 0, n)
            }
        }
        return hash.hex()
    }

    private fun MessageDigest.hex() = digest().joinToString("") { "%02x".format(it) }
    private val LongRange.lengthBytes get() = last - first + 1
    private class UnsupportedRange : Exception()

    private companion object {
        const val BUFFER = 128 * 1024
        const val MAX_BYTES = 250L * 1024 * 1024
    }
}
