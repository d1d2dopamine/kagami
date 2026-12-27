package dev.kagami.telemetry.sync

import dev.kagami.telemetry.ui.components.RecordingMask
import java.io.File
import java.io.IOException
import java.time.ZoneOffset
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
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

    @Test fun combinesRotatedAndCurrentLogsWithTailLimit() {
        File(temp.root, LanLog.ROTATED_LOG_FILE_NAME).writeText(
            "2026-12-27T01:00:00Z worker start\n2026-12-27T01:00:01Z sync failed\n"
        )
        File(temp.root, LanLog.LOG_FILE_NAME).writeText(
            "2026-12-27T02:00:00Z sync start trigger=manual\n2026-12-27T02:00:02Z sync ok pushed=5\n"
        )

        val (tail, total) = LanLog.readCombinedLines(temp.root, maxLines = 3)
        assertEquals(4, total)
        assertEquals(3, tail.size)
        assertTrue(tail.first().contains("sync failed"))
        assertTrue(tail.last().contains("sync ok pushed=5"))

        val full = LanLog.readFullText(temp.root)
        assertTrue(full.contains("worker start"))
        assertTrue(full.contains("sync ok pushed=5"))
    }

    @Test fun formatsTimestampAndMasksIpForRecording() {
        val line = "2026-12-27T06:42:10.004Z sync start trigger=manual target=192.168.1.42:18443 vpn=true"
        val masked = LanLog.maskForRecording(line)
        assertFalse(masked.contains("192.168.1.42"))
        assertTrue(masked.contains(RecordingMask.MASKED_HOST))
        assertTrue(masked.contains("vpn=true"))

        val (ts, body) = LanLog.formatLineForDisplay(masked, ZoneOffset.ofHours(5))
        assertEquals("27.12 11:42:10", ts)
        assertTrue(body.startsWith("sync start trigger=manual"))
    }

    @Test fun appendWithoutCauseHasNoTrailingSpace() {
        LanLog.append(temp.root, "sync ok pushed=3", null)
        val line = File(temp.root, LanLog.LOG_FILE_NAME).readText().trimEnd('\n')
        assertTrue(line.endsWith("sync ok pushed=3"))
    }

    @Test fun addressGuardAllowsMeshVpnCgnatAndParsesHostPort() {
        assertTrue(LanAddressGuard.isAllowedLanIpv4("100.64.0.1"))
        assertTrue(LanAddressGuard.isAllowedLanIpv4("100.100.20.5"))
        assertTrue(LanAddressGuard.isAllowedLanIpv4("100.127.255.254"))
        assertTrue(LanAddressGuard.isCgnatMeshIpv4("100.100.20.5"))
        assertFalse(LanAddressGuard.isRfc1918Ipv4("100.100.20.5"))

        assertFalse(LanAddressGuard.isAllowedLanIpv4("100.63.255.255"))
        assertFalse(LanAddressGuard.isAllowedLanIpv4("100.128.0.1"))
        assertFalse(LanAddressGuard.isAllowedLanIpv4("8.8.8.8"))

        assertEquals("100.80.1.5" to 18443, LanAddressGuard.parseHostPort("100.80.1.5"))
        assertEquals("192.168.1.20" to 19443, LanAddressGuard.parseHostPort("https://192.168.1.20:19443/v1/health"))
        assertNull(LanAddressGuard.parseHostPort("8.8.8.8:18443"))
        assertNull(LanAddressGuard.parseHostPort("example.com:18443"))
        assertNull(LanAddressGuard.parseHostPort("192.168.1.20:80"))
    }

    @Test fun subnetScannerPrioritizesDhcpNeighborhoodAndRejectsNonRfc1918() {
        val candidates = LanSubnetScanner.buildCandidateHosts(
            localIpv4 = "192.168.50.42",
            previousHost = "192.168.50.6"
        )
        assertEquals(252, candidates.size)
        assertFalse("192.168.50.42" in candidates)
        assertFalse("192.168.50.6" in candidates)
        // Immediate DHCP neighbors around .6 should be probed in the very first wave.
        assertTrue(candidates.take(10).contains("192.168.50.9"))
        assertTrue(candidates.take(10).contains("192.168.50.7"))
        assertTrue(candidates.take(10).contains("192.168.50.5"))

        // Never scan CGNAT mesh or public subnets.
        assertTrue(LanSubnetScanner.buildCandidateHosts("100.80.1.5", null).isEmpty())
        assertTrue(LanSubnetScanner.buildCandidateHosts("8.8.8.8", null).isEmpty())
    }
}
