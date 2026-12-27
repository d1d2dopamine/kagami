package dev.kagami.telemetry.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import dev.kagami.telemetry.collector.DeviceSnapshotCollector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Fallback local `/24` LAN scanner used ONLY on Wi-Fi when both the saved LAN IP and mDNS fail
 * (e.g. after a router DHCP lease change when Wi-Fi multicast is blocked).
 *
 * Security invariants:
 * - Strictly restricted to the phone's own RFC1918 Wi-Fi `/24` subnet (never scans public or CGNAT ranges).
 * - Only accepts a candidate after the caller verifies its exact SHA-256 TLS pin and `server_id`.
 */
internal object LanSubnetScanner {
    private const val MAX_CONCURRENCY = 32
    private const val TCP_PROBE_TIMEOUT_MS = 280
    private const val SCAN_TIMEOUT_MS = 4_500L

    suspend fun scanForVerifiedPeer(
        context: Context,
        port: Int,
        previousHost: String?,
        verifyEndpoint: (host: String, port: Int) -> Boolean
    ): Pair<String, Int>? {
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return null
        val wifi = DeviceSnapshotCollector.findPhysicalWifiNetwork(cm) ?: return null
        val localIp = readLocalRfc1918Ipv4(cm, wifi) ?: return null
        val candidates = buildCandidateHosts(localIp, previousHost)
        if (candidates.isEmpty()) return null

        val prefix = localIp.substringBeforeLast('.')
        LanLog.info(context, "subnet scan start prefix=$prefix.0/24 port=$port")

        val found = withTimeoutOrNull(SCAN_TIMEOUT_MS) {
            val winner = CompletableDeferred<Pair<String, Int>?>()
            val gate = Semaphore(MAX_CONCURRENCY)
            try {
                coroutineScope {
                    val jobs = candidates.map { candidateIp ->
                        launch(Dispatchers.IO) {
                            if (winner.isCompleted) return@launch
                            gate.withPermit {
                                if (winner.isCompleted) return@withPermit
                                if (isTcpPortOpen(wifi, candidateIp, port) &&
                                    !winner.isCompleted &&
                                    verifyEndpoint(candidateIp, port)
                                ) {
                                    winner.complete(candidateIp to port)
                                }
                            }
                        }
                    }
                    launch {
                        jobs.forEach { it.join() }
                        if (!winner.isCompleted) winner.complete(null)
                    }
                    val result = winner.await()
                    jobs.forEach { it.cancel() }
                    result
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }

        if (found != null) {
            LanLog.info(context, "subnet scan found target=${found.first}:${found.second}")
        } else {
            LanLog.info(context, "subnet scan no_match prefix=$prefix.0/24")
        }
        return found
    }

    private fun readLocalRfc1918Ipv4(cm: ConnectivityManager, wifi: Network): String? {
        val lp = runCatching { cm.getLinkProperties(wifi) }.getOrNull() ?: return null
        return lp.linkAddresses
            .asSequence()
            .mapNotNull { it.address as? Inet4Address }
            .mapNotNull { it.hostAddress }
            .firstOrNull { LanAddressGuard.isRfc1918Ipv4(it) }
    }

    private fun isTcpPortOpen(wifi: Network, host: String, port: Int): Boolean {
        val wifiAttempt = probeTcp(host, port) { wifi.socketFactory.createSocket() }
        if (wifiAttempt != null) return wifiAttempt
        return probeTcp(host, port) { Socket() } == true
    }

    /** Returns `true` if connected, `false` if refused/timed out, `null` if socket bind/factory denied. */
    private fun probeTcp(host: String, port: Int, createSocket: () -> Socket): Boolean? {
        var sock: Socket? = null
        return try {
            sock = createSocket()
            sock.connect(InetSocketAddress(host, port), TCP_PROBE_TIMEOUT_MS)
            true
        } catch (_: SecurityException) {
            null
        } catch (_: IOException) {
            false
        } finally {
            runCatching { sock?.close() }
        }
    }

    /**
     * Builds an ordered list of `/24` RFC1918 candidate IPs for DHCP recovery:
     * 1) Immediate neighborhood around [previousHost] if in the same `/24`
     * 2) Common low DHCP pool (`2..40`)
     * 3) Remaining hosts (`41..254`, then `1`)
     */
    internal fun buildCandidateHosts(localIpv4: String, previousHost: String?): List<String> {
        if (!LanAddressGuard.isRfc1918Ipv4(localIpv4)) return emptyList()
        val parts = localIpv4.split('.')
        if (parts.size != 4) return emptyList()
        val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
        val selfOctet = parts[3].toIntOrNull() ?: return emptyList()

        val prevOctet = if (previousHost != null &&
            LanAddressGuard.isRfc1918Ipv4(previousHost) &&
            previousHost.startsWith("$prefix.")
        ) {
            previousHost.substringAfterLast('.').toIntOrNull()
        } else {
            null
        }

        val ordered = LinkedHashSet<Int>(254)
        if (prevOctet != null) {
            for (delta in 1..20) {
                val up = prevOctet + delta
                val down = prevOctet - delta
                if (up in 1..254) ordered.add(up)
                if (down in 1..254) ordered.add(down)
            }
        }
        for (o in 2..40) ordered.add(o)
        for (o in 41..254) ordered.add(o)
        ordered.add(1)

        ordered.remove(selfOctet)
        if (prevOctet != null) ordered.remove(prevOctet)

        return ordered.map { "$prefix.$it" }
    }
}
