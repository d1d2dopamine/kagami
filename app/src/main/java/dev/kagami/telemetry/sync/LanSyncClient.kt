package dev.kagami.telemetry.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import dev.kagami.telemetry.BuildConfig
import dev.kagami.telemetry.bridge.VespianBridgeClient
import dev.kagami.telemetry.collector.DailyScrollSummary
import dev.kagami.telemetry.collector.DeviceSnapshotCollector
import dev.kagami.telemetry.collector.HourlyScrollMetrics
import dev.kagami.telemetry.collector.SummaryAggregator
import dev.kagami.telemetry.data.archive.CompactEventLine
import dev.kagami.telemetry.data.db.EventKind
import dev.kagami.telemetry.data.db.KagamiDatabase
import dev.kagami.telemetry.data.export.ExportDailySummaryDto
import dev.kagami.telemetry.data.export.ExportHourlySummaryDto
import dev.kagami.telemetry.data.export.ExportMoodTagDto
import dev.kagami.telemetry.data.export.ExportPackageDto
import dev.kagami.telemetry.data.export.ExportSleepWindowDto
import dev.kagami.telemetry.data.music.FavoriteTracksStore
import dev.kagami.telemetry.data.music.SyncedFavoriteTrack
import dev.kagami.telemetry.data.net.DailyNetworkTraffic
import dev.kagami.telemetry.data.net.NetworkTrafficStore
import dev.kagami.telemetry.data.prefs.KagamiPrefsStore
import dev.kagami.telemetry.data.repo.TelemetryRepository
import dev.kagami.telemetry.geo.GeoZoneStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedOutputStream
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.time.LocalDate
import java.util.Base64
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

@Serializable
data class PairingInvitePayload(
    val v: Int = 1,
    val host: String,
    val port: Int,
    val pin: String,
    val token: String,
    @SerialName("server_id") val serverId: String,
    val exp: Long = 0L
)

@Serializable
private data class PairRequestDto(
    @SerialName("invite_token") val inviteToken: String,
    @SerialName("device_name") val deviceName: String,
    @SerialName("device_id") val deviceId: String
)

@Serializable
private data class IngestManifestHintDto(
    val schemaVersion: Int = 1,
    val app: String = "kagami",
    val versionName: String,
    val model: String,
    @SerialName("media_tracking_enabled_since_ms") val mediaTrackingEnabledSinceMs: Long? = null,
    val vespianSleepCompatible: Boolean = false,
    val kindMap: Map<String, String> = EventKind.kindMap()
)

@Serializable
private data class IngestBatchDto(
    @SerialName("after_event_id") val afterEventId: Long,
    @SerialName("from_event_id") val fromEventId: Long,
    @SerialName("to_event_id") val toEventId: Long,
    val packages: List<ExportPackageDto>,
    val events: List<CompactEventLine>,
    @SerialName("daily_summaries") val dailySummaries: List<ExportDailySummaryDto>,
    @SerialName("hourly_summaries") val hourlySummaries: List<ExportHourlySummaryDto>,
    @SerialName("mood_tags") val moodTags: List<ExportMoodTagDto>,
    val manifest: IngestManifestHintDto,
    @SerialName("vespian_sleep") val vespianSleep: JsonElement? = null,
    @SerialName("network_traffic") val networkTraffic: List<DailyNetworkTraffic> = emptyList(),
    @SerialName("favorite_tracks") val favoriteTracks: List<SyncedFavoriteTrack> = emptyList()
)

data class LanSyncOutcome(
    val ok: Boolean,
    val unreachable: Boolean = false,
    val pushedEvents: Int = 0,
    val ackedEventId: Long = 0L,
    val message: String
)

/**
 * Unidirectional Append-Only LAN sync client (`kagami` -> `hitaru sync-server`).
 *
 * Security invariants:
 * - Only RFC1918 IPv4 endpoints allowed ([LanAddressGuard]).
 * - Exact SHA-256 X.509 certificate pinning (no public CA fallback).
 * - Per-device random secret (`X-Kagami-Device-Secret`) + SHA-256 payload digest.
 * - Contiguous checkpoint advances ONLY after HTTP 200 OK from the server.
 */
class LanSyncClient(
    private val context: Context,
    private val database: KagamiDatabase,
    private val store: LanSyncStore,
    private val vespianBridge: VespianBridgeClient,
    private val discovery: LanDiscoveryClient = LanDiscoveryClient(context),
    private val prefsStore: KagamiPrefsStore? = null,
    private val pcActivityStore: PcActivityStore? = null,
    private val geoZoneStore: GeoZoneStore? = null,
    private val networkTrafficStore: NetworkTrafficStore? = null,
    private val favoriteTracksStore: FavoriteTracksStore? = null
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val inFlightLock = Any()
    private var inFlightSync: CompletableDeferred<LanSyncOutcome>? = null

    /**
     * Checks whether the phone is currently on the remembered home Wi-Fi (or any Wi-Fi if home
     * network hasn't been saved yet), resilient to active VPN tunnels (KeqDroid, Happ, etc.).
     */
    fun isOnHomeWifiForBackgroundSync(): Boolean {
        val (onWifi, currentHash) = DeviceSnapshotCollector(
            context.applicationContext,
            TelemetryRepository(context.applicationContext, database)
        ).readCurrentWifiState()
        if (!onWifi) return false
        val savedHomeHashes = prefsStore?.settings?.value?.allHomeNetworkHashes.orEmpty()
        if (savedHomeHashes.isNotEmpty()) {
            // If BSSID/link fingerprint is readable, require home Wi-Fi match so we never probe away LANs
            if (!currentHash.isNullOrBlank() && currentHash !in savedHomeHashes) {
                return false
            }
        }
        return true
    }

    /**
     * Battery-safe background entry point:
     * - skips with 0 network packets if not paired;
     * - on home Wi-Fi: syncs over LAN (with mDNS + `/24` fallback);
     * - outside home Wi-Fi (mobile data / away Wi-Fi): skips with 0 packets unless the user
     *   configured a private mesh-VPN endpoint (Tailscale / WireGuard) and enabled off-home sync;
     * - skips if no new Room events exist since `lastSyncedEventId` (unless >= 4h since last PC pull).
     */
    suspend fun syncIfNeededInBackground(
        includeVespianBridge: Boolean,
        trigger: String = "bg"
    ): LanSyncOutcome = withContext(Dispatchers.IO) {
        val cfg = store.config.value
        if (!cfg.isPaired) {
            return@withContext LanSyncOutcome(false, message = "ПК не привязан")
        }
        val (onWifi, currentHash) = DeviceSnapshotCollector(
            context.applicationContext,
            TelemetryRepository(context.applicationContext, database)
        ).readCurrentWifiState()
        val savedHomeHashes = prefsStore?.settings?.value?.allHomeNetworkHashes.orEmpty()
        val onHomeWifi = onWifi && (
            savedHomeHashes.isEmpty() ||
                currentHash.isNullOrBlank() ||
                currentHash in savedHomeHashes
            )
        val canUseRemoteMesh = cfg.syncOutsideHomeWifi &&
            (cfg.hasFallbackEndpoint || LanAddressGuard.isCgnatMeshIpv4(cfg.host))
        if (!onHomeWifi && !canUseRemoteMesh) {
            val reason = if (!onWifi) "no_wifi" else "away_wifi"
            LanLog.info(
                context,
                "$trigger skip $reason savedHome=${savedHomeHashes.size} vpn=${isVpnCurrentlyActive()}"
            )
            return@withContext LanSyncOutcome(true, pushedEvents = 0, ackedEventId = cfg.lastSyncedEventId, message = "вне домашнего Wi-Fi")
        }
        val latestId = database.eventDao().latestId() ?: 0L
        val hasNewEvents = latestId > cfg.lastSyncedEventId
        val pcRefreshDue = System.currentTimeMillis() - cfg.lastSyncAtMs >= BACKGROUND_PC_REFRESH_INTERVAL_MS
        if (!hasNewEvents && !pcRefreshDue) {
            LanLog.info(context, "$trigger skip up_to_date latest=$latestId acked=${cfg.lastSyncedEventId}")
            return@withContext LanSyncOutcome(true, pushedEvents = 0, ackedEventId = cfg.lastSyncedEventId, message = "нет новых событий")
        }
        syncIncremental(includeVespianBridge = includeVespianBridge, trigger = trigger)
    }

    suspend fun pairWithInvite(inviteUri: String): LanSyncOutcome = withContext(Dispatchers.IO) {
        try {
            pairInternal(inviteUri).also { if (!it.ok) LanLog.error(context, "pair failed") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LanLog.error(context, "pair", e)
            LanSyncOutcome(false, message = "Ошибка сопряжения")
        }
    }

    private suspend fun pairInternal(inviteUri: String): LanSyncOutcome {
        val invite = parseInviteUri(inviteUri)
            ?: run {
                LanLog.error(context, "pair bad_invite")
                return LanSyncOutcome(false, message = "неверный формат приглашения hitaru-pair-v1://")
            }

        val (host, port) = runCatching {
            LanAddressGuard.requireAllowedLanEndpoint(invite.host, invite.port)
        }.getOrElse { err ->
            LanLog.error(context, "pair blocked_host")
            return LanSyncOutcome(false, message = err.message ?: "запрещённый адрес")
        }

        LanLog.info(context, "pair start target=$host:$port wifi=${hasPhysicalWifi()} vpn=${isVpnCurrentlyActive()}")

        val currentCfg = store.config.value
        val reqBody = json.encodeToString(
            PairRequestDto(
                inviteToken = invite.token,
                deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                deviceId = currentCfg.deviceId
            )
        ).toByteArray(Charsets.UTF_8)

        val resp = runCatching {
            postPinnedHttps(
                host = host,
                port = port,
                path = "/v1/pair",
                expectedPinSha256 = invite.pin,
                bodyBytes = reqBody,
                headers = emptyMap(),
                preferDefaultRoute = LanAddressGuard.isCgnatMeshIpv4(host)
            )
        }.getOrElse { err ->
            LanLog.error(context, "pair unreachable target=$host:$port", err)
            return LanSyncOutcome(
                ok = false,
                unreachable = true,
                message = "нет связи с $host:$port (${err.message ?: err::class.java.simpleName})"
            )
        }

        if (resp.first != 200) {
            return LanSyncOutcome(
                ok = false,
                message = "сервер отклонил сопряжение (HTTP ${resp.first})"
            )
        }

        val parsed = runCatching { json.parseToJsonElement(resp.second).jsonObject }.getOrNull()
        val devId = parsed?.get("device_id")?.jsonPrimitive?.content
        val devSecret = parsed?.get("device_secret")?.jsonPrimitive?.content
        val serverId = parsed?.get("server_id")?.jsonPrimitive?.content ?: invite.serverId
        if (devId.isNullOrBlank() || devSecret.isNullOrBlank()) {
            LanLog.error(context, "pair invalid_response")
            return LanSyncOutcome(false, message = "некорректный ответ сопряжения")
        }

        store.savePairing(
            host = host,
            port = port,
            pinSha256 = invite.pin,
            serverId = serverId,
            deviceId = devId,
            deviceSecret = devSecret
        )
        LanLog.info(context, "pair ok target=$host:$port")
        return LanSyncOutcome(ok = true, message = "сопряжено с ПК ($host:$port)")
    }

    suspend fun syncIncremental(
        includeVespianBridge: Boolean,
        trigger: String = "manual"
    ): LanSyncOutcome {
        val existing: CompletableDeferred<LanSyncOutcome>?
        val mine: CompletableDeferred<LanSyncOutcome>?
        synchronized(inFlightLock) {
            val active = inFlightSync
            if (active != null && active.isActive) {
                existing = active
                mine = null
            } else {
                existing = null
                mine = CompletableDeferred<LanSyncOutcome>().also { inFlightSync = it }
            }
        }
        if (existing != null) {
            LanLog.info(context, "sync join_in_flight trigger=$trigger")
            return existing.await()
        }
        val deferred = mine!!
        val outcome = try {
            withContext(Dispatchers.IO) {
                withTimeout(OVERALL_SYNC_TIMEOUT_MS) {
                    syncIncrementalLocked(includeVespianBridge, trigger)
                }
            }
        } catch (e: TimeoutCancellationException) {
            LanLog.error(context, "timeout trigger=$trigger", e)
            store.recordSyncStatus("timeout", "превышено время ожидания")
            LanSyncOutcome(
                ok = false,
                unreachable = true,
                ackedEventId = store.config.value.lastSyncedEventId,
                message = "таймаут синка с ПК"
            )
        } catch (e: CancellationException) {
            deferred.cancel(e)
            synchronized(inFlightLock) {
                if (inFlightSync === deferred) inFlightSync = null
            }
            throw e
        } catch (t: Throwable) {
            LanLog.error(context, "sync trigger=$trigger", t)
            store.recordSyncStatus("error", t.message ?: t::class.java.simpleName)
            LanSyncOutcome(
                ok = false,
                ackedEventId = store.config.value.lastSyncedEventId,
                message = "ошибка синка: ${t.message ?: t::class.java.simpleName}"
            )
        }
        if (!outcome.ok) LanLog.error(context, "sync failed trigger=$trigger")
        deferred.complete(outcome)
        synchronized(inFlightLock) {
            if (inFlightSync === deferred) inFlightSync = null
        }
        return outcome
    }

    private suspend fun syncIncrementalLocked(
        includeVespianBridge: Boolean,
        trigger: String
    ): LanSyncOutcome {
        val cfg = store.config.value
        if (!cfg.isPaired) {
            return LanSyncOutcome(false, message = "ПК не привязан")
        }
        val pin = cfg.pinSha256 ?: return LanSyncOutcome(false, message = "нет TLS-пина")
        val secret = cfg.deviceSecret ?: return LanSyncOutcome(false, message = "нет секрета устройства")

        val onPhysicalWifi = hasPhysicalWifi()
        val onHomeWifi = isOnHomeWifiForBackgroundSync()
        val savedEndpoint = runCatching {
            LanAddressGuard.requireAllowedLanEndpoint(cfg.host, cfg.port)
        }.getOrNull()
        val fallbackEndpoint = cfg.fallbackHost?.let { fh ->
            runCatching { LanAddressGuard.requireAllowedLanEndpoint(fh, cfg.fallbackPort) }.getOrNull()
        }

        LanLog.info(
            context,
            "sync start trigger=$trigger target=${cfg.host ?: "none"}:${cfg.port} fallback=${fallbackEndpoint != null} acked=${cfg.lastSyncedEventId} wifi=$onPhysicalWifi homeWifi=$onHomeWifi vpn=${isVpnCurrentlyActive()}"
        )

        if (savedEndpoint == null && fallbackEndpoint == null) {
            LanLog.error(context, "saved_endpoint invalid")
            store.recordSyncStatus("blocked_host", "некорректный адрес ПК")
            return LanSyncOutcome(false, message = "некорректный адрес ПК")
        }

        val resolvedTarget = resolveReachableEndpoint(
            cfg = cfg,
            pin = pin,
            savedEndpoint = savedEndpoint,
            fallbackEndpoint = fallbackEndpoint,
            onPhysicalWifi = onPhysicalWifi,
            onHomeWifi = onHomeWifi,
            trigger = trigger
        ) ?: run {
            val targetLabel = if (!onHomeWifi && fallbackEndpoint != null) {
                "${fallbackEndpoint.first}:${fallbackEndpoint.second}"
            } else {
                "${cfg.host ?: "—"}:${cfg.port}"
            }
            store.recordSyncStatus("offline", "ПК недоступен ($targetLabel)")
            return LanSyncOutcome(
                ok = false,
                unreachable = true,
                ackedEventId = cfg.lastSyncedEventId,
                message = "ПК недоступен ($targetLabel)"
            )
        }
        val (host, port, viaTunnel) = resolvedTarget

        val nowMs = System.currentTimeMillis()
        val aggregator = SummaryAggregator(database)
        runCatching { aggregator.refreshChangedDays(nowMs = nowMs) }

        var vespianElement: JsonElement? = null
        if (includeVespianBridge) {
            runCatching { vespianBridge.pullSleepAndPushSignals(pushScreenSignals = true) }
            val rawV = vespianBridge.readCachedPayloadJson()
            if (!rawV.isNullOrBlank()) {
                vespianElement = runCatching { json.parseToJsonElement(rawV) }.getOrNull()
            }
        }

        val rawPackages = database.packageDao().getAll().sortedBy { it.id }
        val packages = rawPackages.map {
            ExportPackageDto(it.id, it.pkgName, it.label, it.category)
        }
        val uiSettings = prefsStore?.settings?.value
        val activeWatchlist = if (uiSettings?.scrollTrackingEnabled == true) {
            uiSettings.scrollWatchlistPackages
        } else {
            emptySet()
        }
        val thresholdMin = uiSettings?.scrollLongSessionThresholdMin ?: 15
        val mediaEnabled = uiSettings?.mediaTrackingEnabled == true
        val earliestMediaTs = if (mediaEnabled) {
            database.eventDao().getEarliestTimestampByKind(EventKind.MEDIA_SESSION)
        } else {
            null
        }
        val mediaEnabledSinceMs = if (mediaEnabled) {
            KagamiPrefsStore.resolveMediaTrackingEnabledSinceMs(
                prefsSinceMs = uiSettings?.mediaTrackingVerifiedSinceMs ?: 0L,
                earliestMediaEventTsMs = earliestMediaTs
            ).also { resolved ->
                if (resolved > 0L) prefsStore?.markMediaTrackingVerified(resolved)
            }
        } else {
            0L
        }
        val packageLabels = rawPackages.associate { it.pkgName to (it.label ?: it.pkgName) }
        val scrollByHourStart = HashMap<Long, HourlyScrollMetrics>()

        val dailies = database.summaryDao().getAllDaily().map { d ->
            val date = runCatching { LocalDate.parse(d.dayKey) }.getOrNull()
            val windows = if (date != null) {
                runCatching { aggregator.computeSleepWindowsForDay(date) }.getOrDefault(emptyList()).map { w ->
                    ExportSleepWindowDto(w.startMs, w.endMs, w.durationMs, w.nightChecksCount)
                }
            } else emptyList()
            val scroll: DailyScrollSummary? = if (date != null && (activeWatchlist.isNotEmpty() || mediaEnabled)) {
                runCatching {
                    aggregator.computeScrollSummaryForDay(
                        date = date,
                        watchlistPackages = activeWatchlist,
                        longSessionThresholdMin = thresholdMin,
                        mediaTrackingEnabled = mediaEnabled,
                        packageLabels = packageLabels,
                        mediaVerifiedSinceMs = mediaEnabledSinceMs
                    )
                }.getOrNull()?.also { s ->
                    s.hourly.forEach { hm -> scrollByHourStart[hm.hourStartMs] = hm }
                }
            } else null
            val hasWatchlist = activeWatchlist.isNotEmpty() && scroll != null
            val hasVideo = mediaEnabled && scroll != null && scroll.videoBreakdowns.isNotEmpty()
            ExportDailySummaryDto(
                dayKey = d.dayKey,
                tzOffsetMin = d.tzOffsetMin,
                screenTimeMs = d.screenTimeMs,
                unlockCount = d.unlockCount,
                screenOnCount = d.screenOnCount,
                appSwitchCount = d.appSwitchCount,
                steps = d.steps,
                sleepStartMs = d.sleepStartMs,
                sleepEndMs = d.sleepEndMs,
                sleepWindows = windows,
                topAppsJson = d.topAppsJson,
                avgBatteryPct = d.avgBatteryPct,
                notificationCount = d.notificationCount,
                browseTotalMs = if (hasWatchlist) scroll!!.browseTotalMs else null,
                browseLongSessions = if (hasWatchlist) scroll!!.browseLongSessions else null,
                browseNightMs = if (hasWatchlist) scroll!!.browseNightMs else null,
                browseBurstHours = if (hasWatchlist) scroll!!.browseBurstHours else null,
                videoWatchMs = if (hasVideo) scroll!!.totalVideoWatchMs else null,
                videoRapidFlipMs = if (hasVideo) scroll!!.totalVideoRapidFlipMs else null,
                videoBrowseMs = if (hasVideo) scroll!!.totalVideoBrowseMs else null,
                updatedTsMs = d.updatedTsMs
            )
        }
        val hourlies = database.summaryDao().getAllHourly().takeLast(24 * 14).map { h ->
            val hm = if (activeWatchlist.isNotEmpty()) scrollByHourStart[h.hourStartMs] else null
            ExportHourlySummaryDto(
                hourStartMs = h.hourStartMs,
                tzOffsetMin = h.tzOffsetMin,
                screenTimeMs = h.screenTimeMs,
                unlockCount = h.unlockCount,
                screenOnCount = h.screenOnCount,
                appSwitchCount = h.appSwitchCount,
                steps = h.steps,
                topAppsJson = h.topAppsJson,
                avgBatteryPct = h.avgBatteryPct,
                notificationCount = h.notificationCount,
                browseTotalMs = hm?.browseTotalMs,
                browseLongSessions = hm?.browseLongSessions,
                browseNightMs = hm?.browseNightMs,
                browseBurstHour = hm?.isBurstHour,
                updatedTsMs = h.updatedTsMs
            )
        }
        val moods = database.moodTagDao().getAllOrdered().takeLast(200).map { m ->
            ExportMoodTagDto(m.tsMs, m.tzOffsetMin, m.energy, m.anxiety, m.focus, m.tagsCsv, m.note)
        }
        val trafficDays = networkTrafficStore?.dailyTraffic?.value?.values?.toList()?.takeLast(14).orEmpty()
        val favTracks = runCatching { favoriteTracksStore?.exportForSync().orEmpty() }.getOrDefault(emptyList())

        var cursorId = store.config.value.lastSyncedEventId
        var totalPushed = 0
        var batches = 0
        var conflictRewinds = 0

        while (batches < MAX_BATCHES_PER_RUN) {
            val batchEvents = database.eventDao().getEventsAfterId(cursorId, BATCH_SIZE)
            if (batchEvents.isEmpty() && batches > 0) break

            val fromId = batchEvents.firstOrNull()?.id ?: cursorId
            val toId = batchEvents.lastOrNull()?.id ?: cursorId
            val maxTs = batchEvents.maxOfOrNull { it.tsMs } ?: store.config.value.lastSyncedTsMs

            val payload = IngestBatchDto(
                afterEventId = cursorId,
                fromEventId = fromId,
                toEventId = toId,
                packages = if (batches == 0) packages else emptyList(),
                events = batchEvents.map { ev ->
                    CompactEventLine(ev.tsMs, ev.tzOffsetMin, ev.kind, ev.pkgId, ev.valInt, ev.metaJson)
                },
                dailySummaries = if (batches == 0) dailies else emptyList(),
                hourlySummaries = if (batches == 0) hourlies else emptyList(),
                moodTags = if (batches == 0) moods else emptyList(),
                manifest = IngestManifestHintDto(
                    versionName = BuildConfig.VERSION_NAME,
                    model = Build.MODEL ?: "unknown",
                    mediaTrackingEnabledSinceMs = mediaEnabledSinceMs.takeIf { mediaEnabled && it > 0L },
                    vespianSleepCompatible = vespianElement != null
                ),
                vespianSleep = if (batches == 0) vespianElement else null,
                networkTraffic = if (batches == 0) trafficDays else emptyList(),
                favoriteTracks = if (batches == 0) favTracks else emptyList()
            )

            val bodyBytes = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
            val bodySha = sha256Hex(bodyBytes)
            LanLog.info(
                context,
                "ingest batch=${batches + 1} target=$host:$port events=${batchEvents.size} bytes=${bodyBytes.size} after=$cursorId"
            )

            val resp = runCatching {
                postPinnedHttps(
                    host = host,
                    port = port,
                    path = "/v1/ingest",
                    expectedPinSha256 = pin,
                    bodyBytes = bodyBytes,
                    headers = mapOf(
                        "X-Kagami-Device-Id" to cfg.deviceId,
                        "X-Kagami-Device-Secret" to secret,
                        "X-Kagami-Payload-Sha256" to bodySha
                    ),
                    preferDefaultRoute = viaTunnel
                )
            }.getOrElse { err ->
                store.recordSyncStatus("offline", err.message)
                LanLog.error(context, "push target=$host:$port", err)
                return LanSyncOutcome(
                    ok = false,
                    unreachable = true,
                    pushedEvents = totalPushed,
                    ackedEventId = cursorId,
                    message = if (viaTunnel) "ПК недоступен по туннелю ($host:$port)" else "ПК недоступен в Wi-Fi ($host:$port)"
                )
            }

            if (resp.first == 409 && conflictRewinds < 1) {
                val errJson = runCatching { json.parseToJsonElement(resp.second).jsonObject }.getOrNull()
                val serverCkpt = errJson?.get("server_checkpoint_event_id")?.jsonPrimitive?.content?.toLongOrNull()
                if (serverCkpt != null && serverCkpt != cursorId) {
                    LanLog.info(context, "ingest 409 rewind from=$cursorId to=$serverCkpt")
                    conflictRewinds++
                    store.alignCursorToServer(serverCkpt)
                    cursorId = serverCkpt
                    continue
                }
            }

            if (resp.first != 200) {
                store.recordSyncStatus("http_${resp.first}", "HTTP ${resp.first}")
                return LanSyncOutcome(
                    ok = false,
                    pushedEvents = totalPushed,
                    ackedEventId = cursorId,
                    message = "ошибка приёмника HTTP ${resp.first}"
                )
            }

            val respJson: JsonObject? = runCatching { json.parseToJsonElement(resp.second).jsonObject }.getOrNull()
            val acked = respJson?.get("acked_event_id")?.jsonPrimitive?.content?.toLongOrNull() ?: toId
            store.recordSyncSuccess(ackedEventId = acked, lastTsMs = maxTs)
            LanLog.info(context, "ingest ok batch=${batches + 1} acked=$acked")
            cursorId = acked
            totalPushed += batchEvents.size
            batches++
            if (batchEvents.size < BATCH_SIZE) break
        }

        // Cryptographic proof we are on the home LAN: only learn the current physical Wi-Fi
        // hash when we reached the paired PC directly over RFC1918 LAN (never via mesh-VPN tunnel!).
        if (!viaTunnel && onPhysicalWifi && LanAddressGuard.isRfc1918Ipv4(host)) {
            prefsStore?.let { ps ->
                runCatching {
                    val (onWifi, currentHash) = DeviceSnapshotCollector(
                        context.applicationContext,
                        TelemetryRepository(context.applicationContext, database)
                    ).readCurrentWifiState()
                    val existing = ps.settings.value.allHomeNetworkHashes
                    if (onWifi && !currentHash.isNullOrBlank() && existing.isNotEmpty() && currentHash !in existing) {
                        ps.addHomeNetworkAlias(currentHash)
                    }
                }
            }
        }

        // Pull fresh PC activity intervals from hitaru over the same pinned-TLS link
        val pcStore = pcActivityStore
        val pcPulled = if (pcStore != null) {
            runCatching {
                val (code, body) = getPinnedHttps(
                    host = host,
                    port = port,
                    path = "/v1/pc-activity?days=14",
                    expectedPinSha256 = pin,
                    headers = mapOf(
                        "X-Kagami-Device-Id" to cfg.deviceId,
                        "X-Kagami-Device-Secret" to secret
                    ),
                    preferDefaultRoute = viaTunnel
                )
                code == 200 && pcStore.saveFromRawJson(body).also { if (!it) LanLog.error(context, "pc import") }
            }.onFailure { LanLog.error(context, "pc pull", it) }.getOrDefault(false)
        } else false

        // Reverse LAN pull: auto-update offline geozones if PC serves a newer zones.geojson
        val gStore = geoZoneStore
        val geoUpdated = if (gStore != null) {
            runCatching {
                val knownSha = store.config.value.lastGeoZonesSha256.orEmpty()
                val query = if (knownSha.isNotEmpty()) "?sha256=$knownSha" else ""
                val (code, body) = getPinnedHttps(
                    host = host,
                    port = port,
                    path = "/v1/geo-zones$query",
                    expectedPinSha256 = pin,
                    headers = mapOf(
                        "X-Kagami-Device-Id" to cfg.deviceId,
                        "X-Kagami-Device-Secret" to secret
                    ),
                    preferDefaultRoute = viaTunnel
                )
                if (code == 200) {
                    val obj = json.parseToJsonElement(body).jsonObject
                    val remoteSha = obj["sha256"]?.jsonPrimitive?.content?.trim()?.lowercase().orEmpty()
                    val rawGeoJson = obj["geojson"]?.jsonPrimitive?.content.orEmpty()
                    if (remoteSha.length == 64 && rawGeoJson.isNotBlank() &&
                        sha256Hex(rawGeoJson.toByteArray(Charsets.UTF_8)) == remoteSha
                    ) {
                        val imported = gStore.importGeoJsonPreservingHome(rawGeoJson)
                        if (imported > 0) {
                            store.updateGeoZonesSha256(remoteSha)
                            true
                        } else false
                    } else false
                } else false
            }.onFailure { LanLog.error(context, "geo pull", it) }.getOrDefault(false)
        } else false

        LanLog.info(
            context,
            "sync ok trigger=$trigger route=${if (viaTunnel) "tunnel" else "lan"} pushed=$totalPushed acked=$cursorId pc=$pcPulled geo=$geoUpdated"
        )
        val suffixes = buildList {
            if (viaTunnel) add("туннель")
            if (pcPulled) add("ПК обновлён")
            if (geoUpdated) add("геозоны обновлены")
        }
        val suffix = if (suffixes.isNotEmpty()) " · " + suffixes.joinToString(" · ") else ""
        return LanSyncOutcome(
            ok = true,
            pushedEvents = totalPushed,
            ackedEventId = cursorId,
            message = if (totalPushed > 0) "отправлено: $totalPushed$suffix" else "данные актуальны$suffix"
        )
    }

    private suspend fun resolveReachableEndpoint(
        cfg: LanSyncConfig,
        pin: String,
        savedEndpoint: Pair<String, Int>?,
        fallbackEndpoint: Pair<String, Int>?,
        onPhysicalWifi: Boolean,
        onHomeWifi: Boolean,
        trigger: String
    ): Triple<String, Int, Boolean>? {
        val primaryIsMesh = savedEndpoint != null && LanAddressGuard.isCgnatMeshIpv4(savedEndpoint.first)
        val shouldTryLanDiscovery = (onHomeWifi || (trigger == "manual" && onPhysicalWifi)) && !primaryIsMesh

        // 1. Outside home Wi-Fi (mobile data / away Wi-Fi): try tunnel endpoint directly, never scan foreign LANs.
        if (!shouldTryLanDiscovery) {
            if (fallbackEndpoint != null &&
                probeHealth(fallbackEndpoint.first, fallbackEndpoint.second, pin, cfg.serverId, preferDefaultRoute = true)
            ) {
                LanLog.info(context, "health ok tunnel target=${fallbackEndpoint.first}:${fallbackEndpoint.second}")
                return Triple(fallbackEndpoint.first, fallbackEndpoint.second, true)
            }
            if (savedEndpoint != null &&
                probeHealth(savedEndpoint.first, savedEndpoint.second, pin, cfg.serverId, preferDefaultRoute = true)
            ) {
                LanLog.info(context, "health ok remote target=${savedEndpoint.first}:${savedEndpoint.second}")
                return Triple(savedEndpoint.first, savedEndpoint.second, true)
            }
            return null
        }

        // 2. Fast path on home Wi-Fi: probe the saved LAN endpoint first (<= 1.2s).
        if (savedEndpoint != null &&
            probeHealth(savedEndpoint.first, savedEndpoint.second, pin, cfg.serverId, preferDefaultRoute = false)
        ) {
            LanLog.info(context, "health ok target=${savedEndpoint.first}:${savedEndpoint.second}")
            return Triple(savedEndpoint.first, savedEndpoint.second, false)
        }

        LanLog.info(
            context,
            "health miss target=${savedEndpoint?.first ?: "none"}:${savedEndpoint?.second ?: 0} -> discovery"
        )

        // 3. mDNS discovery (handles DHCP IP change when multicast reaches the phone).
        val discovered = discovery.discover(expectedServerId = cfg.serverId, timeoutMs = 2_200L)
        if (discovered != null) {
            val checked = runCatching {
                LanAddressGuard.requireAllowedLanEndpoint(discovered.host, discovered.port)
            }.getOrNull()
            if (checked != null &&
                probeHealth(checked.first, checked.second, pin, cfg.serverId, preferDefaultRoute = false)
            ) {
                if (checked.first != cfg.host || checked.second != cfg.port) {
                    store.updateDiscoveredEndpoint(checked.first, checked.second)
                    LanLog.info(context, "discovery updated target=${checked.first}:${checked.second}")
                }
                return Triple(checked.first, checked.second, false)
            }
            LanLog.error(context, "discovery verification failed target=${discovered.host}:${discovered.port}")
        } else {
            LanLog.error(context, "discovery no match")
        }

        // 4. Fallback `/24` LAN scan on the phone's own Wi-Fi subnet (recovers from DHCP change even when router drops mDNS).
        val scanPort = savedEndpoint?.second ?: cfg.port
        val scanned = LanSubnetScanner.scanForVerifiedPeer(
            context = context,
            port = scanPort,
            previousHost = savedEndpoint?.first
        ) { candidateIp, candidatePort ->
            probeHealth(candidateIp, candidatePort, pin, cfg.serverId, preferDefaultRoute = false)
        }
        if (scanned != null) {
            if (scanned.first != cfg.host || scanned.second != cfg.port) {
                store.updateDiscoveredEndpoint(scanned.first, scanned.second)
                LanLog.info(context, "subnet updated target=${scanned.first}:${scanned.second}")
            }
            return Triple(scanned.first, scanned.second, false)
        }

        // 5. Final fallback: if a mesh-VPN tunnel endpoint is configured, try it over the default/VPN route.
        if (fallbackEndpoint != null &&
            probeHealth(fallbackEndpoint.first, fallbackEndpoint.second, pin, cfg.serverId, preferDefaultRoute = true)
        ) {
            LanLog.info(context, "health ok tunnel_fallback target=${fallbackEndpoint.first}:${fallbackEndpoint.second}")
            return Triple(fallbackEndpoint.first, fallbackEndpoint.second, true)
        }
        return null
    }

    private fun probeHealth(
        host: String,
        port: Int,
        expectedPinSha256: String,
        expectedServerId: String?,
        preferDefaultRoute: Boolean = false
    ): Boolean {
        return runCatching {
            val (code, body) = getPinnedHttps(
                host = host,
                port = port,
                path = "/v1/health",
                expectedPinSha256 = expectedPinSha256,
                headers = emptyMap(),
                connectTimeoutMs = HEALTH_CONNECT_TIMEOUT_MS,
                readTimeoutMs = HEALTH_READ_TIMEOUT_MS,
                preferDefaultRoute = preferDefaultRoute
            )
            if (code != 200) return false
            if (expectedServerId.isNullOrBlank()) return true
            val parsed = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            val sid = parsed?.get("server_id")?.jsonPrimitive?.content
            val matches = sid.isNullOrBlank() || sid == expectedServerId
            if (!matches) LanLog.error(context, "health server_id_mismatch target=$host:$port")
            matches
        }.getOrDefault(false)
    }

    private fun hasPhysicalWifi(): Boolean {
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return false
        return DeviceSnapshotCollector.findPhysicalWifiNetwork(cm) != null
    }

    private fun isVpnCurrentlyActive(): Boolean {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val active = runCatching { cm.activeNetwork }.getOrNull() ?: return false
        val caps = runCatching { cm.getNetworkCapabilities(active) }.getOrNull() ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    private fun openLanHttpsConnection(
        url: URL,
        preferDefaultRoute: Boolean = false,
        configure: HttpsURLConnection.() -> Unit
    ): HttpsURLConnection {
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)
        val wifi = if (preferDefaultRoute) null else cm?.let { DeviceSnapshotCollector.findPhysicalWifiNetwork(it) }
        var wifiFailed = false
        fun connect(network: Network?): HttpsURLConnection {
            var conn: HttpsURLConnection? = null
            try {
                val proxy = java.net.Proxy.NO_PROXY
                val opened = (network?.openConnection(url, proxy) ?: url.openConnection(proxy)) as HttpsURLConnection
                conn = opened
                opened.instanceFollowRedirects = false
                opened.configure()
                opened.connect()
                if (network == null && wifiFailed) {
                    LanLog.info(context, "connect fallback_ok default ${url.path} vpn=${isVpnCurrentlyActive()}")
                }
                return opened
            } catch (e: Exception) {
                if (network != null) wifiFailed = true
                val route = if (network == null) "default" else "wifi"
                LanLog.error(context, "connect $route ${url.path} vpn=${isVpnCurrentlyActive()}", e)
                conn?.disconnect()
                throw e
            }
        }
        return connectLan(wifi?.let { net -> { connect(net) } }) { connect(null) }
    }

    private fun getPinnedHttps(
        host: String,
        port: Int,
        path: String,
        expectedPinSha256: String,
        headers: Map<String, String>,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
        preferDefaultRoute: Boolean = false
    ): Pair<Int, String> {
        LanAddressGuard.requireAllowedLanEndpoint(host, port)

        val url = URL("https://$host:$port$path")
        val conn = openLanHttpsConnection(url, preferDefaultRoute = preferDefaultRoute) {
            sslSocketFactory = buildPinnedSslContext(expectedPinSha256).socketFactory
            hostnameVerifier = HostnameVerifier { h, _ -> LanAddressGuard.isAllowedLanIpv4(h) }
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            requestMethod = "GET"
            setRequestProperty("Connection", "close")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            val code = conn.responseCode
            if (code >= 300 && code != 304) LanLog.error(context, "${url.path} HTTP $code")
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return code to text
        } catch (e: Exception) {
            LanLog.error(context, "transfer ${url.path}", e)
            throw e
        } finally {
            conn.disconnect()
        }
    }

    private fun postPinnedHttps(
        host: String,
        port: Int,
        path: String,
        expectedPinSha256: String,
        bodyBytes: ByteArray,
        headers: Map<String, String>,
        preferDefaultRoute: Boolean = false
    ): Pair<Int, String> {
        LanAddressGuard.requireAllowedLanEndpoint(host, port)

        val url = URL("https://$host:$port$path")
        val conn = openLanHttpsConnection(url, preferDefaultRoute = preferDefaultRoute) {
            sslSocketFactory = buildPinnedSslContext(expectedPinSha256).socketFactory
            // Certificate identity is cryptographically verified by exact SHA-256 pin above.
            hostnameVerifier = HostnameVerifier { h, _ -> LanAddressGuard.isAllowedLanIpv4(h) }
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Connection", "close")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setFixedLengthStreamingMode(bodyBytes.size)
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }

        try {
            BufferedOutputStream(conn.outputStream).use { out ->
                out.write(bodyBytes)
                out.flush()
            }
            val code = conn.responseCode
            if (code >= 300 && code != 304) LanLog.error(context, "${url.path} HTTP $code")
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return code to text
        } catch (e: Exception) {
            LanLog.error(context, "transfer ${url.path}", e)
            throw e
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val INVITE_PREFIX = "hitaru-pair-v1://"
        private const val BATCH_SIZE = 1_500
        private const val MAX_BATCHES_PER_RUN = 30
        private const val HEALTH_CONNECT_TIMEOUT_MS = 1_200
        private const val HEALTH_READ_TIMEOUT_MS = 2_000
        private const val CONNECT_TIMEOUT_MS = 3_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val OVERALL_SYNC_TIMEOUT_MS = 45_000L
        private const val BACKGROUND_PC_REFRESH_INTERVAL_MS = 4L * 3_600_000L

        private val inviteJson = Json { ignoreUnknownKeys = true }

        fun parseInviteUri(raw: String): PairingInvitePayload? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith(INVITE_PREFIX)) return null
            val b64 = trimmed.removePrefix(INVITE_PREFIX).trim()
            if (b64.isEmpty()) return null
            return runCatching {
                val decoded = Base64.getUrlDecoder().decode(b64).toString(Charsets.UTF_8)
                val parsed = inviteJson.decodeFromString<PairingInvitePayload>(decoded)
                if (parsed.v != 1 || parsed.pin.length != 64 || parsed.token.isBlank()) null else parsed
            }.getOrNull()
        }

        fun sha256Hex(bytes: ByteArray): String {
            return MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }
        }

        fun buildPinnedSslContext(expectedPinSha256: String): SSLContext {
            val cleanPin = expectedPinSha256.trim().lowercase()
            val trustManager = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    val leaf = chain?.firstOrNull()
                        ?: throw CertificateException("Empty server certificate chain")
                    val actualPin = sha256Hex(leaf.encoded)
                    if (!actualPin.equals(cleanPin, ignoreCase = true)) {
                        throw CertificateException("TLS pin mismatch: expected $cleanPin, got $actualPin")
                    }
                }
            }
            return SSLContext.getInstance("TLS").apply {
                init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
            }
        }
    }
}
