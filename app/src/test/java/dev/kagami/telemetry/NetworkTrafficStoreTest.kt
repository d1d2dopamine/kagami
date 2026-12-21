package dev.kagami.telemetry

import android.app.usage.NetworkStats
import android.os.Process
import dev.kagami.telemetry.collector.NetworkTrafficCollector
import dev.kagami.telemetry.data.net.AppNetworkTrafficEntry
import dev.kagami.telemetry.data.net.DailyNetworkTraffic
import dev.kagami.telemetry.data.net.NetworkTrafficStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NetworkTrafficStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun upsertAndReload_persistsAtomicallyAcrossInstances() {
        val dir = tempFolder.newFolder("net_store")
        val store1 = NetworkTrafficStore(dir)
        assertTrue(store1.dailyTraffic.value.isEmpty())

        val day1 = DailyNetworkTraffic(
            dayKey = "2026-05-09",
            updatedTsMs = 1_000L,
            totalWifiBytes = 10_000L,
            totalMobileBytes = 2_000L,
            apps = listOf(AppNetworkTrafficEntry("com.app.one", 8_000L, 1_500L))
        )
        val day2 = DailyNetworkTraffic(
            dayKey = "2026-05-10",
            updatedTsMs = 2_000L,
            totalWifiBytes = 5_000L,
            totalMobileBytes = 500L,
            apps = listOf(AppNetworkTrafficEntry("com.app.two", 5_000L, 500L))
        )

        store1.upsert(day1)
        store1.upsert(day2)

        assertEquals(2, store1.dailyTraffic.value.size)
        assertEquals(12_000L, store1.dailyTraffic.value["2026-05-09"]?.totalBytes)
        assertEquals(9_500L, store1.dailyTraffic.value["2026-05-09"]?.apps?.first()?.totalBytes)

        val store2 = NetworkTrafficStore(dir)
        assertEquals(store1.dailyTraffic.value, store2.dailyTraffic.value)
    }

    @Test
    fun mergeFromJsonl_keepsNewerTimestampsAndIgnoresOlder() {
        val dirA = tempFolder.newFolder("net_a")
        val dirB = tempFolder.newFolder("net_b")
        val storeA = NetworkTrafficStore(dirA)
        val storeB = NetworkTrafficStore(dirB)

        storeA.upsert(
            DailyNetworkTraffic(
                dayKey = "2026-05-10",
                updatedTsMs = 5_000L,
                totalWifiBytes = 20_000L,
                totalMobileBytes = 1_000L,
                apps = listOf(AppNetworkTrafficEntry("com.newer", 20_000L, 1_000L))
            )
        )
        storeB.upsert(
            DailyNetworkTraffic(
                dayKey = "2026-05-10",
                updatedTsMs = 2_000L,
                totalWifiBytes = 3_000L,
                totalMobileBytes = 0L,
                apps = emptyList()
            )
        )
        storeB.upsert(
            DailyNetworkTraffic(
                dayKey = "2026-05-11",
                updatedTsMs = 6_000L,
                totalWifiBytes = 4_000L,
                totalMobileBytes = 2_000L,
                apps = emptyList()
            )
        )

        val exportedFromB = storeB.exportJsonl()
        val merged = storeA.mergeFromJsonl(exportedFromB)

        assertEquals(1, merged)
        assertEquals(5_000L, storeA.dailyTraffic.value["2026-05-10"]?.updatedTsMs)
        assertEquals(20_000L, storeA.dailyTraffic.value["2026-05-10"]?.totalWifiBytes)
        assertEquals(6_000L, storeA.dailyTraffic.value["2026-05-11"]?.totalBytes)
    }

    @Test
    fun resolveUidPackage_mapsSpecialAndSharedUidsDeterministically() {
        assertEquals("android", NetworkTrafficCollector.resolveUidPackage(Process.SYSTEM_UID, null))
        assertEquals("_removed", NetworkTrafficCollector.resolveUidPackage(NetworkStats.Bucket.UID_REMOVED, null))
        assertEquals("_tethering", NetworkTrafficCollector.resolveUidPackage(NetworkStats.Bucket.UID_TETHERING, null))
        assertEquals(
            "com.alpha.app",
            NetworkTrafficCollector.resolveUidPackage(10123, arrayOf("com.zeta.app", "com.alpha.app"))
        )
        assertNull(NetworkTrafficCollector.resolveUidPackage(10124, emptyArray()))
        assertNull(NetworkTrafficCollector.resolveUidPackage(10124, null))
    }
}
