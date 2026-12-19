package dev.kagami.telemetry.bridge

import android.content.Context
import android.net.Uri
import android.os.Bundle
import dev.kagami.telemetry.collector.SummaryAggregator
import dev.kagami.telemetry.data.db.KagamiDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.LocalDate

data class VespianBridgeSyncResult(
    val ok: Boolean,
    val nightsCount: Int,
    val pushedScreenDays: Int,
    val statusMessage: String
)

/**
 * On-device local-first bridge client for `dev.vespian` (`vespian-sleep-v1` / `screen-activity-v1`).
 *
 * Completely optional: if Vespian is not installed or its local bridge switch is disabled,
 * all operations fail closed cleanly without impacting kagami.
 */
class VespianBridgeClient(
    private val context: Context,
    private val database: KagamiDatabase
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun cachedPayloadFile(): File = File(context.filesDir, CACHE_FILE_NAME)

    fun readCachedPayloadJson(): String? {
        val file = cachedPayloadFile()
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
    }

    fun cachedNightsCount(): Int {
        val raw = readCachedPayloadJson() ?: return 0
        return countNightsInPayload(raw)
    }

    suspend fun pullSleepAndPushSignals(pushScreenSignals: Boolean = true): VespianBridgeSyncResult =
        withContext(Dispatchers.IO) {
            val sleepUri = Uri.parse(VESPIAN_SLEEP_URI)
            val payloadJson = runCatching {
                context.contentResolver.query(sleepUri, null, null, null, null)?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val schemaIdx = cursor.getColumnIndex("schema")
                    val payloadIdx = cursor.getColumnIndex("payload_json")
                    if (schemaIdx < 0 || payloadIdx < 0) return@use null
                    val schema = cursor.getString(schemaIdx)
                    if (schema != SCHEMA_SLEEP_V1) return@use null
                    cursor.getString(payloadIdx)
                }
            }.getOrNull()

            if (payloadJson.isNullOrBlank()) {
                return@withContext VespianBridgeSyncResult(
                    ok = false,
                    nightsCount = cachedNightsCount(),
                    pushedScreenDays = 0,
                    statusMessage = "мост Vespian выключен или приложение не установлено"
                )
            }

            val nights = countNightsInPayload(payloadJson)
            writeAtomic(cachedPayloadFile(), payloadJson)

            var pushedDays = 0
            if (pushScreenSignals) {
                pushedDays = pushRecentScreenSignals()
            }

            VespianBridgeSyncResult(
                ok = true,
                nightsCount = nights,
                pushedScreenDays = pushedDays,
                statusMessage = "получено ночей из Vespian: $nights"
            )
        }

    private suspend fun pushRecentScreenSignals(): Int {
        val dailies = database.summaryDao().getAllDaily().takeLast(30)
        if (dailies.isEmpty()) return 0
        val aggregator = SummaryAggregator(database)
        val payload = buildJsonObject {
            put("schema", JsonPrimitive(SCHEMA_SCREEN_V1))
            put(
                "days",
                buildJsonArray {
                    for (d in dailies) {
                        val date = runCatching { LocalDate.parse(d.dayKey) }.getOrNull() ?: continue
                        val windows = runCatching { aggregator.computeSleepWindowsForDay(date) }.getOrDefault(emptyList())
                        val primary = windows.maxByOrNull { it.durationMs }
                        val offMs = primary?.startMs ?: d.sleepStartMs
                        val onMs = primary?.endMs ?: d.sleepEndMs
                        if (offMs == null && onMs == null) continue
                        add(
                            buildJsonObject {
                                put("date_key", JsonPrimitive(d.dayKey))
                                if (offMs != null) put("last_screen_off_ms", JsonPrimitive(offMs))
                                if (onMs != null) put("first_screen_on_ms", JsonPrimitive(onMs))
                                put("night_checks", JsonPrimitive(primary?.nightChecksCount ?: 0))
                            }
                        )
                    }
                }
            )
        }.toString()

        return runCatching {
            val res: Bundle? = context.contentResolver.call(
                Uri.parse("content://$VESPIAN_AUTHORITY"),
                METHOD_INGEST_SCREEN_SIGNALS,
                payload,
                null
            )
            if (res?.getBoolean("ok", false) == true) res.getInt("stored_days", 0) else 0
        }.getOrDefault(0)
    }

    private fun writeAtomic(target: File, text: String) {
        val tmp = File(target.parentFile, ".${target.name}.tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        const val VESPIAN_AUTHORITY = "dev.vespian.bridge"
        const val VESPIAN_SLEEP_URI = "content://$VESPIAN_AUTHORITY/v1/sleep"
        const val SCHEMA_SLEEP_V1 = "vespian-sleep-v1"
        const val SCHEMA_SCREEN_V1 = "screen-activity-v1"
        const val METHOD_INGEST_SCREEN_SIGNALS = "ingest_screen_signals"
        private const val CACHE_FILE_NAME = "vespian_sleep.json"

        private val parser = Json { ignoreUnknownKeys = true }

        fun countNightsInPayload(rawJson: String): Int {
            return runCatching {
                val root: JsonObject = parser.parseToJsonElement(rawJson).jsonObject
                if (root["schema"]?.jsonPrimitive?.content != SCHEMA_SLEEP_V1) return 0
                val arr: JsonArray = root["nights"]?.jsonArray ?: return 0
                arr.size
            }.getOrDefault(0)
        }
    }
}
