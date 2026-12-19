package dev.kagami.telemetry.collector

enum class PresenceState {
    HOME,
    AWAY,
    UNKNOWN
}

data class HomePresenceSummary(
    val currentState: PresenceState,
    val homeSnapshots: Int,
    val awaySnapshots: Int,
    val estimatedAwayMs: Long,
    val stayedHomeAllDay: Boolean
) {
    /**
     * Compact quiet Russian label for the status strip (shown only when home Wi-Fi hash is configured).
     */
    fun compactLabel(): String {
        val awayHours = estimatedAwayMs / (60L * 60L * 1000L)
        val awayMins = (estimatedAwayMs / 60_000L) % 60L
        val awayDurationText = when {
            awayHours > 0L && awayMins >= 15L -> "${awayHours}ч ${awayMins}м"
            awayHours > 0L -> "${awayHours} ч"
            awayMins >= 10L -> "${awayMins} м"
            else -> null
        }
        return when {
            stayedHomeAllDay -> "дома · без выхода"
            currentState == PresenceState.HOME && awayDurationText != null -> "дома · вне $awayDurationText"
            currentState == PresenceState.HOME -> "дома"
            currentState == PresenceState.AWAY && awayDurationText != null -> "вне дома · $awayDurationText"
            currentState == PresenceState.AWAY -> "вне дома"
            awayDurationText != null -> "вне дома · $awayDurationText"
            else -> "дом задан"
        }
    }
}

object HomePresenceAnalyzer {
    private const val MAX_SNAPSHOT_GAP_MS: Long = 3L * 60L * 60L * 1000L
    private const val STAYED_HOME_MAX_STEPS: Int = 800

    /**
     * Evaluates home vs away status from salted local Wi-Fi hashes without any GPS or SSID.
     * Returns null when [homeNetworkHash] is not configured by the user.
     */
    fun analyze(
        snapshots: List<Pair<Long, DeviceSnapshotMeta>>,
        homeNetworkHash: String?,
        steps: Int
    ): HomePresenceSummary? {
        val homeHash = homeNetworkHash?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (snapshots.isEmpty()) {
            return HomePresenceSummary(
                currentState = PresenceState.UNKNOWN,
                homeSnapshots = 0,
                awaySnapshots = 0,
                estimatedAwayMs = 0L,
                stayedHomeAllDay = false
            )
        }

        val ordered = snapshots.sortedBy { it.first }
        var homeCount = 0
        var awayCount = 0
        var estimatedAwayMs = 0L

        for (i in ordered.indices) {
            val (ts, meta) = ordered[i]
            val state = classifySnapshot(meta, homeHash)
            when (state) {
                PresenceState.HOME -> homeCount++
                PresenceState.AWAY -> awayCount++
                PresenceState.UNKNOWN -> Unit
            }

            if (i > 0) {
                val (prevTs, prevMeta) = ordered[i - 1]
                val prevState = classifySnapshot(prevMeta, homeHash)
                val gap = (ts - prevTs).coerceIn(0L, MAX_SNAPSHOT_GAP_MS)
                when {
                    prevState == PresenceState.AWAY && state == PresenceState.AWAY -> {
                        estimatedAwayMs += gap
                    }
                    prevState == PresenceState.AWAY || state == PresenceState.AWAY -> {
                        estimatedAwayMs += gap / 2L
                    }
                }
            }
        }

        val latestState = classifySnapshot(ordered.last().second, homeHash)
        val stayedHomeAllDay = homeCount > 0 && awayCount == 0 && steps < STAYED_HOME_MAX_STEPS

        return HomePresenceSummary(
            currentState = latestState,
            homeSnapshots = homeCount,
            awaySnapshots = awayCount,
            estimatedAwayMs = estimatedAwayMs,
            stayedHomeAllDay = stayedHomeAllDay
        )
    }

    fun classifySnapshot(meta: DeviceSnapshotMeta, homeNetworkHash: String): PresenceState {
        return when {
            meta.networkType == "wifi" && !meta.bssidHash.isNullOrBlank() -> {
                if (meta.bssidHash == homeNetworkHash) PresenceState.HOME else PresenceState.AWAY
            }
            meta.networkType == "cellular" -> PresenceState.AWAY
            else -> PresenceState.UNKNOWN
        }
    }
}
