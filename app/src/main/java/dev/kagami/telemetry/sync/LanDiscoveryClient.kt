package dev.kagami.telemetry.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import kotlin.coroutines.resume

data class DiscoveredLanServer(
    val host: String,
    val port: Int,
    val serverId: String?
)

/**
 * Discovers a running `hitaru sync-server` on the local Wi-Fi network via Android NSD (mDNS)
 * for service type `_hitaru-sync._tcp.`. Strictly enforces RFC1918 IPv4 via [LanAddressGuard].
 */
class LanDiscoveryClient(private val context: Context) {

    suspend fun discover(
        expectedServerId: String? = null,
        timeoutMs: Long = 2_500L
    ): DiscoveredLanServer? = withTimeoutOrNull(timeoutMs) {
        val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
            ?: return@withTimeoutOrNull null

        suspendCancellableCoroutine { cont ->
            var finished = false
            fun finish(result: DiscoveredLanServer?) {
                if (finished) return
                finished = true
                if (cont.isActive) cont.resume(result)
            }

            val discoveryListener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String?) = Unit
                override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = LanLog.error(context, "nsd $errorCode")
                override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                    LanLog.error(context, "discovery start $errorCode")
                    runCatching { nsd.stopServiceDiscovery(this) }
                    finish(null)
                }

                override fun onDiscoveryStopped(serviceType: String?) = Unit
                override fun onServiceLost(serviceInfo: NsdServiceInfo?) = Unit

                @Suppress("DEPRECATION")
                override fun onServiceFound(serviceInfo: NsdServiceInfo?) {
                    if (finished || serviceInfo == null) return
                    val outerListener = this
                    nsd.resolveService(
                        serviceInfo,
                        object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo?, errorCode: Int) = LanLog.error(context, "nsd $errorCode")

                            override fun onServiceResolved(resolved: NsdServiceInfo?) {
                                if (finished || resolved == null) return
                                val host = (resolved.host as? Inet4Address)?.hostAddress
                                val port = resolved.port
                                val sid = resolved.attributes["sid"]?.toString(Charsets.UTF_8)
                                val sidMatches = expectedServerId.isNullOrBlank() || sid.isNullOrBlank() || sid == expectedServerId
                                if (host != null &&
                                    LanAddressGuard.isAllowedLanIpv4(host) &&
                                    port in 1024..65535 &&
                                    sidMatches
                                ) {
                                    LanLog.info(context, "discovery matched target=$host:$port")
                                    runCatching { nsd.stopServiceDiscovery(outerListener) }
                                    finish(DiscoveredLanServer(host, port, sid))
                                } else if (host != null && !sidMatches) {
                                    LanLog.info(context, "discovery ignored_sid target=$host:$port")
                                }
                            }
                        }
                    )
                }
            }

            cont.invokeOnCancellation {
                finished = true
                runCatching { nsd.stopServiceDiscovery(discoveryListener) }
            }

            runCatching {
                val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
                val wifi = cm?.let { dev.kagami.telemetry.collector.DeviceSnapshotCollector.findPhysicalWifiNetwork(it) }
                if (android.os.Build.VERSION.SDK_INT >= 33 && wifi != null) {
                    nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, wifi,
                        context.mainExecutor, discoveryListener)
                } else {
                    nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
                }
            }.onFailure {
                LanLog.error(context, "discovery", it)
                finish(null)
            }
        }
    }

    companion object {
        const val SERVICE_TYPE = "_hitaru-sync._tcp."
    }
}
