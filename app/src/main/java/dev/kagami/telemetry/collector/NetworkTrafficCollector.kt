package dev.kagami.telemetry.collector

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Process
import android.os.RemoteException
import dev.kagami.telemetry.data.net.AppNetworkTrafficEntry
import dev.kagami.telemetry.data.net.DailyNetworkTraffic
import dev.kagami.telemetry.data.net.NetworkTrafficStore
import dev.kagami.telemetry.diagnostics.PermissionInspector
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class NetworkTrafficCollector(
    private val context: Context,
    private val store: NetworkTrafficStore
) {
    suspend fun collectRecentDays(
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Int {
        if (!PermissionInspector.hasUsageStatsPermission(context)) return 0
        val nsm = context.getSystemService(Context.NETWORK_STATS_SERVICE) as? NetworkStatsManager
            ?: return 0

        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val yesterday = today.minusDays(1)
        val yesterdayStartMs = yesterday.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val todayStartMs = today.atStartOfDay(zoneId).toInstant().toEpochMilli()

        var updated = 0
        val existingYesterday = store.dailyTraffic.value[yesterday.toString()]
        if (existingYesterday == null || existingYesterday.updatedTsMs < todayStartMs) {
            val yTraffic = collectRange(nsm, yesterday, yesterdayStartMs, todayStartMs, nowMs)
            if (yTraffic != null) {
                store.upsert(yTraffic)
                updated++
            }
        }

        if (nowMs > todayStartMs) {
            val tTraffic = collectRange(nsm, today, todayStartMs, nowMs, nowMs)
            if (tTraffic != null) {
                store.upsert(tTraffic)
                updated++
            }
        }

        return updated
    }

    @Suppress("DEPRECATION")
    private fun collectRange(
        nsm: NetworkStatsManager,
        date: LocalDate,
        startMs: Long,
        endMs: Long,
        nowMs: Long
    ): DailyNetworkTraffic? {
        if (endMs <= startMs) return null
        return try {
            val wifiByUid = queryTransportByUid(nsm, ConnectivityManager.TYPE_WIFI, startMs, endMs, tryEmptyFallback = true)
            val mobileByUid = queryTransportByUid(nsm, ConnectivityManager.TYPE_MOBILE, startMs, endMs, tryEmptyFallback = false)

            val pm = context.packageManager
            val allUids = (wifiByUid.keys + mobileByUid.keys).toSet()
            val pkgTotals = HashMap<String, Pair<Long, Long>>()
            var totalWifi = 0L
            var totalMobile = 0L

            for (uid in allUids) {
                val w = wifiByUid[uid] ?: 0L
                val m = mobileByUid[uid] ?: 0L
                totalWifi += w
                totalMobile += m
                val pkgs = runCatching { pm.getPackagesForUid(uid) }.getOrNull()
                val resolved = resolveUidPackage(uid, pkgs) ?: continue
                val prev = pkgTotals[resolved]
                pkgTotals[resolved] = ((prev?.first ?: 0L) + w) to ((prev?.second ?: 0L) + m)
            }

            val apps = pkgTotals.entries
                .map { (pkg, pair) ->
                    AppNetworkTrafficEntry(
                        pkgName = pkg,
                        wifiBytes = pair.first,
                        mobileBytes = pair.second
                    )
                }
                .filter { it.totalBytes >= MIN_APP_BYTES }
                .sortedByDescending { it.totalBytes }

            DailyNetworkTraffic(
                dayKey = date.toString(),
                updatedTsMs = nowMs,
                totalWifiBytes = totalWifi,
                totalMobileBytes = totalMobile,
                apps = apps
            )
        } catch (_: SecurityException) {
            null
        } catch (_: RemoteException) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun queryTransportByUid(
        nsm: NetworkStatsManager,
        networkType: Int,
        startMs: Long,
        endMs: Long,
        tryEmptyFallback: Boolean
    ): Map<Int, Long> {
        val result = HashMap<Int, Long>()
        var stats: NetworkStats? = null
        try {
            stats = try {
                nsm.querySummary(networkType, null, startMs, endMs)
            } catch (t: Throwable) {
                if (tryEmptyFallback) {
                    nsm.querySummary(networkType, "", startMs, endMs)
                } else {
                    throw t
                }
            }
            if (stats == null) return emptyMap()
            val bucket = NetworkStats.Bucket()
            while (stats.hasNextBucket()) {
                stats.getNextBucket(bucket)
                val bytes = (bucket.rxBytes + bucket.txBytes).coerceAtLeast(0L)
                if (bytes > 0L) {
                    result[bucket.uid] = (result[bucket.uid] ?: 0L) + bytes
                }
            }
        } finally {
            runCatching { stats?.close() }
        }
        return result
    }

    companion object {
        const val MIN_APP_BYTES: Long = 1024L

        fun resolveUidPackage(uid: Int, packagesForUid: Array<String>?): String? {
            return when (uid) {
                Process.SYSTEM_UID -> "android"
                NetworkStats.Bucket.UID_REMOVED -> "_removed"
                NetworkStats.Bucket.UID_TETHERING -> "_tethering"
                else -> {
                    packagesForUid
                        ?.mapNotNull { it.trim().takeIf { s -> s.isNotEmpty() } }
                        ?.sorted()
                        ?.firstOrNull()
                }
            }
        }
    }
}
