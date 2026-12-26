package dev.kagami.telemetry.update

import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ApkTransferTest {
    @get:Rule val folder = TemporaryFolder()
    private val data = ByteArray(8 * 1024 * 1024 + 7) { (it % 239).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
    private val release = UpdateRelease("1", "tag", "", "https://github.com/x", "", data.size.toLong(), expectedSha256 = sha)

    private fun response(range: LongRange?, truncate: Boolean = false, corrupt: Boolean = false) =
        object : HttpURLConnection(URL(release.apkUrl)) {
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
            override fun getResponseCode() = if (range == null) 200 else 206
            override fun getHeaderField(name: String) = "bytes ${range?.first}-${range?.last}/${data.size}"
            override fun getInputStream(): ByteArrayInputStream {
                val start = range?.first?.toInt() ?: 0
                val end = range?.last?.toInt()?.plus(1) ?: data.size
                val bytes = if (corrupt) data.clone().apply { set(start, 42) } else data
                return ByteArrayInputStream(bytes, start, if (truncate) 12345 else end - start)
            }
        }

    @Test fun assemblesUnevenRangesAndReusesVerifiedFile() = runBlocking {
        val file = folder.root.resolve("test.apk")
        val calls = ConcurrentLinkedQueue<LongRange>()
        val progress = mutableListOf<Int>()
        val client = ApkTransfer({ _, r -> calls.add(requireNotNull(r)); response(r) }) { progress.add(it) }
        assertTrue(client.download(release, file))
        assertEquals(3, calls.size)
        assertArrayEquals(data, file.readBytes())
        assertEquals(progress.sorted().distinct(), progress)
        assertTrue(ApkTransfer({ _, _ -> error("cache miss") }) {}.download(release, file))
    }

    @Test fun interruptedChunkResumesAtLastWrittenByte() = runBlocking {
        val file = folder.root.resolve("test.apk")
        val first = ApkTransfer({ _, r -> response(r, truncate = r?.first == 0L) }) {}
        try {
            first.download(release, file)
            fail("truncated stream")
        } catch (_: IOException) {}
        assertFalse(file.exists())
        val starts = ConcurrentLinkedQueue<Long>()
        val retry = ApkTransfer({ _, r -> starts.add(requireNotNull(r).first); response(r) }) {}
        assertTrue(retry.download(release, file))
        assertTrue(12345L in starts)
        assertFalse(0L in starts)
    }

    @Test fun ignoredRangesFallBackAndBadDigestNeverInstalls() = runBlocking {
        val file = folder.root.resolve("test.apk")
        assertTrue(ApkTransfer({ _, _ -> response(null) }) {}.download(release, file))
        file.writeBytes(byteArrayOf(1))
        assertFalse(ApkTransfer({ _, r -> response(r, corrupt = true) }) {}.download(release, file))
        assertFalse(file.exists())
    }
}
