package dev.kagami.telemetry.sync

import java.io.IOException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class LanRouteTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun physicalWifiFirst() {
        assertEquals("wifi", connectLan({ "wifi" }) { error("unexpected fallback") })
        assertEquals("default", connectLan(null) { "default" })
    }

    @Test fun vpnDeniesBoundSocket() {
        for (error in listOf(IOException(), SecurityException())) {
            assertEquals("default", connectLan({ throw error }) { "default" })
        }
    }

    @Test(expected = SSLHandshakeException::class)
    fun noRetryAfterTlsRejection() {
        connectLan<String>({ throw SSLHandshakeException("pin") }) { error("unexpected fallback") }
    }

    @Test fun rotatesAndOmitsSecrets() {
        val file = temp.newFile("lan-sync.log")
        file.writeText("a".repeat(256 * 1024))
        LanLog.append(temp.root, "pair", IOException("invite-secret"))
        assertTrue(temp.root.resolve("lan-sync.log.1").exists())
        assertTrue(file.readText().contains("pair IOException"))
        assertFalse(file.readText().contains("secret"))
    }
}
