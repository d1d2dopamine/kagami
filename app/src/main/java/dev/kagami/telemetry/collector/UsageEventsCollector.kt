package dev.kagami.telemetry.collector

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.SyncSource
import dev.kagami.telemetry.data.db.SyncStateEntity
import dev.kagami.telemetry.data.repo.RawTelemetryEvent
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.diagnostics.PermissionInspector

data class UsageCollectionResult(
    val insertedCount: Int,
    val scannedCount: Int,
    val minIngestedTsMs: Long?,
    val maxIngestedTsMs: Long?,
    val status: String,
    val error: String? = null
)

class UsageEventsCollector(
    private val context: Context,
    private val repository: TelemetryRepository
) {
    suspend fun collect(nowMs: Long = System.currentTimeMillis()): UsageCollectionResult {
        if (!PermissionInspector.hasUsageStatsPermission(context)) {
            val prev = repository.getSyncState(SyncSource.USAGE_EVENTS)
            repository.updateSyncState(
                SyncStateEntity(
                    source = SyncSource.USAGE_EVENTS,
                    lastTsMs = prev?.lastTsMs ?: 0L,
                    lastVal = prev?.lastVal ?: 0L,
                    lastRunTsMs = nowMs,
                    lastRunStatus = "no_permission",
                    lastError = "Доступ к статистике не выдан"
                )
            )
            return UsageCollectionResult(0, 0, null, null, "no_permission", "Нет доступа к статистике использования")
        }

        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return UsageCollectionResult(0, 0, null, null, "unavailable", "UsageStatsManager недоступен")

        val prev = repository.getSyncState(SyncSource.USAGE_EVENTS)
        val lastSyncedTs = prev?.lastTsMs ?: 0L
        val beginMs = computeQueryWindowStart(lastSyncedTs, nowMs)

        return runCatching {
            // Seed active session from the last unclosed ACTIVITY_RESUMED stored before this window,
            // so sessions spanning two sync bursts are never lost.
            val activeSessions = HashMap<String, Long>()
            val priorBoundary = repository.getLastSessionBoundaryBefore(beginMs)
            if (priorBoundary != null &&
                priorBoundary.kind == EventKind.ACTIVITY_RESUMED &&
                !priorBoundary.pkgName.isNullOrBlank()
            ) {
                activeSessions[priorBoundary.pkgName] = priorBoundary.tsMs
            }

            val usageEvents = usm.queryEvents(beginMs, nowMs)
            val parsed = ArrayList<RawTelemetryEvent>(256)
            val event = UsageEvents.Event()
            var maxSeenTs = lastSyncedTs
            var minBatchTs: Long? = null
            var maxBatchTs: Long? = null
            var scanned = 0

            var lastOrientation = 0
            while (usageEvents.hasNextEvent()) {
                usageEvents.getNextEvent(event)
                scanned++
                val ts = event.timeStamp
                if (ts > maxSeenTs) maxSeenTs = ts

                val mappedKind = mapUsageEventType(event.eventType) ?: continue
                val pkg = event.packageName?.takeIf { it.isNotBlank() }

                if (minBatchTs == null || ts < minBatchTs) minBatchTs = ts
                if (maxBatchTs == null || ts > maxBatchTs) maxBatchTs = ts

                when (mappedKind) {
                    EventKind.ACTIVITY_RESUMED -> {
                        if (pkg != null) activeSessions[pkg] = ts
                        parsed += RawTelemetryEvent(
                            tsMs = ts,
                            tzOffsetMin = TelemetryRepository.currentTzOffsetMin(ts),
                            kind = EventKind.ACTIVITY_RESUMED,
                            packageName = pkg
                        )
                    }
                    EventKind.ACTIVITY_PAUSED -> {
                        val startedAt = if (pkg != null) activeSessions.remove(pkg) else null
                        val duration = computeClampedDurationMs(startedAt, ts)
                        parsed += RawTelemetryEvent(
                            tsMs = ts,
                            tzOffsetMin = TelemetryRepository.currentTzOffsetMin(ts),
                            kind = EventKind.ACTIVITY_PAUSED,
                            packageName = pkg,
                            valInt = duration
                        )
                    }
                    EventKind.SCREEN_NON_INTERACTIVE,
                    EventKind.KEYGUARD_SHOWN,
                    EventKind.DEVICE_SHUTDOWN -> {
                        // Close any still-open app session at the exact moment the screen locked,
                        // turned off, or shut down instead of discarding its foreground duration.
                        if (activeSessions.isNotEmpty()) {
                            for ((openPkg, startedAt) in activeSessions) {
                                val duration = computeClampedDurationMs(startedAt, ts)
                                if (duration != null) {
                                    parsed += RawTelemetryEvent(
                                        tsMs = ts,
                                        tzOffsetMin = TelemetryRepository.currentTzOffsetMin(ts),
                                        kind = EventKind.ACTIVITY_PAUSED,
                                        packageName = openPkg,
                                        valInt = duration,
                                        metaJson = """{"closed_by":$mappedKind}"""
                                    )
                                }
                            }
                            activeSessions.clear()
                        }
                        parsed += RawTelemetryEvent(
                            tsMs = ts,
                            tzOffsetMin = TelemetryRepository.currentTzOffsetMin(ts),
                            kind = mappedKind,
                            packageName = pkg
                        )
                    }
                    EventKind.DEVICE_STARTUP -> {
                        // After an unexpected reboot/crash without DEVICE_SHUTDOWN, discard any stale
                        // pre-reboot open session pointers so powered-off hours are never billed to an app.
                        activeSessions.clear()
                        parsed += RawTelemetryEvent(
                            tsMs = ts,
                            tzOffsetMin = TelemetryRepository.currentTzOffsetMin(ts),
                            kind = mappedKind,
                            packageName = pkg
                        )
                    }
                    EventKind.ORIENTATION_CHANGE -> {
                        val orient = event.configuration?.orientation ?: 0
                        if ((orient == 1 || orient == 2) && orient != lastOrientation) {
                            lastOrientation = orient
                            parsed += RawTelemetryEvent(
                                tsMs = ts,
                                tzOffsetMin = TelemetryRepository.currentTzOffsetMin(ts),
                                kind = EventKind.ORIENTATION_CHANGE,
                                packageName = null,
                                valInt = orient.toLong()
                            )
                        }
                    }
                    else -> {
                        parsed += RawTelemetryEvent(
                            tsMs = ts,
                            tzOffsetMin = TelemetryRepository.currentTzOffsetMin(ts),
                            kind = mappedKind,
                            packageName = pkg
                        )
                    }
                }
            }

            val inserted = repository.ingestEventsIdempotent(
                rawEvents = parsed,
                dedupFromTsMs = beginMs
            )

            val newWatermark = if (maxSeenTs > 0L) maxSeenTs else nowMs
            repository.updateSyncState(
                SyncStateEntity(
                    source = SyncSource.USAGE_EVENTS,
                    lastTsMs = newWatermark,
                    lastVal = inserted.toLong(),
                    lastRunTsMs = nowMs,
                    lastRunStatus = "ok",
                    lastError = null
                )
            )
            UsageCollectionResult(inserted, scanned, minBatchTs, maxBatchTs, "ok")
        }.getOrElse { ex ->
            repository.updateSyncState(
                SyncStateEntity(
                    source = SyncSource.USAGE_EVENTS,
                    lastTsMs = lastSyncedTs,
                    lastVal = prev?.lastVal ?: 0L,
                    lastRunTsMs = nowMs,
                    lastRunStatus = "error",
                    lastError = ex.message ?: ex::class.java.simpleName
                )
            )
            UsageCollectionResult(0, 0, null, null, "error", ex.message ?: "Ошибка чтения UsageEvents")
        }
    }

    companion object {
        private const val INITIAL_BACKFILL_MS = 72L * 60L * 60L * 1000L
        private const val MAX_LOOKBACK_MS = 14L * 24L * 60L * 60L * 1000L
        private const val OVERLAP_SAFETY_MS = 1_000L
        private const val MAX_SINGLE_SESSION_MS = 12L * 60L * 60L * 1000L

        fun computeQueryWindowStart(lastSyncedTs: Long, nowMs: Long): Long {
            if (lastSyncedTs <= 0L) {
                return (nowMs - INITIAL_BACKFILL_MS).coerceAtLeast(0L)
            }
            val earliestAllowed = (nowMs - MAX_LOOKBACK_MS).coerceAtLeast(0L)
            return (lastSyncedTs - OVERLAP_SAFETY_MS).coerceAtLeast(earliestAllowed)
        }

        fun computeClampedDurationMs(startedAt: Long?, endedAt: Long): Long? {
            if (startedAt == null || endedAt < startedAt) return null
            val diff = endedAt - startedAt
            return if (diff in 1L..MAX_SINGLE_SESSION_MS) diff else null
        }

        fun mapUsageEventType(eventType: Int): Int? = when (eventType) {
            UsageEvents.Event.ACTIVITY_RESUMED -> EventKind.ACTIVITY_RESUMED
            UsageEvents.Event.ACTIVITY_PAUSED,
            UsageEvents.Event.ACTIVITY_STOPPED -> EventKind.ACTIVITY_PAUSED
            UsageEvents.Event.SCREEN_INTERACTIVE -> EventKind.SCREEN_INTERACTIVE
            UsageEvents.Event.SCREEN_NON_INTERACTIVE -> EventKind.SCREEN_NON_INTERACTIVE
            UsageEvents.Event.KEYGUARD_SHOWN -> EventKind.KEYGUARD_SHOWN
            UsageEvents.Event.KEYGUARD_HIDDEN -> EventKind.KEYGUARD_HIDDEN
            UsageEvents.Event.CONFIGURATION_CHANGE -> EventKind.ORIENTATION_CHANGE
            UsageEvents.Event.DEVICE_SHUTDOWN -> EventKind.DEVICE_SHUTDOWN
            UsageEvents.Event.DEVICE_STARTUP -> EventKind.DEVICE_STARTUP
            else -> null
        }

        /**
         * Identifies system launchers, overlays, and permission dialogs that should not pollute
         * the user's top-apps list or active screen-time metrics.
         */
        fun isSystemNoisePackage(pkgName: String?): Boolean {
            if (pkgName.isNullOrBlank()) return true
            val p = pkgName.lowercase()
            if (p == "android" || p == "com.android.systemui" || p == "dev.kagami.telemetry") return true
            if (p.contains("launcher") ||
                p.contains("permissioncontroller") ||
                p.contains("packageinstaller") ||
                p.contains("safecenter") ||
                p.contains("securitypermission")
            ) return true
            if (p in OEM_SYSTEM_OVERLAY_PACKAGES) return true
            return false
        }

        private val OEM_SYSTEM_OVERLAY_PACKAGES: Set<String> = setOf(
            "com.miui.home",
            "com.miui.securitycenter",
            "com.sec.android.app.launcher",
            "com.samsung.android.lool",
            "com.huawei.android.launcher",
            "com.oppo.launcher",
            "com.oppo.safe",
            "com.oplus.safecenter",
            "com.coloros.safecenter",
            "com.oplus.apprecover",
            "com.oplus.exsystemservice",
            "com.oplus.gesture",
            "com.oplus.screenshot",
            "com.oneplus.launcher",
            "com.bbk.launcher2"
        )
    }
}
