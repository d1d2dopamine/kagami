package dev.kagami.telemetry.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks GitHub Releases (`releases/latest` and rolling `main-stable` prerelease) for kagami,
 * following ikna's explicit user-triggered update model.
 */
class UpdateCheck(
    private val installedVersion: String,
    private val installedCommit: String
) {
    suspend fun check(includeMainCommits: Boolean): UpdateCheckOutcome = withContext(Dispatchers.IO) {
        if (includeMainCommits) {
            when (val mainResp = fetchJson(UpdateLogic.MAIN_STABLE_API)) {
                is FetchResult.Ok -> {
                    val parsed = parseMainCommit(mainResp.body)
                    if (parsed != null) return@withContext UpdateCheckOutcome.Available(parsed)
                }
                is FetchResult.HttpError -> {
                    // If main-stable doesn't exist yet (404), fall through to stable latest release check
                    if (mainResp.code != 404) {
                        return@withContext UpdateCheckOutcome.Failed("HTTP ${mainResp.code}")
                    }
                }
                is FetchResult.NetworkError -> return@withContext UpdateCheckOutcome.Failed(mainResp.message)
            }
        }

        when (val relResp = fetchJson(UpdateLogic.LATEST_RELEASE_API)) {
            is FetchResult.Ok -> {
                val parsed = parseRelease(relResp.body)
                if (parsed != null) UpdateCheckOutcome.Available(parsed) else UpdateCheckOutcome.UpToDate
            }
            is FetchResult.HttpError -> {
                if (relResp.code == 404) {
                    UpdateCheckOutcome.UpToDate
                } else {
                    UpdateCheckOutcome.Failed("HTTP ${relResp.code}")
                }
            }
            is FetchResult.NetworkError -> UpdateCheckOutcome.Failed(relResp.message)
        }
    }

    private sealed class FetchResult {
        data class Ok(val body: String) : FetchResult()
        data class HttpError(val code: Int) : FetchResult()
        data class NetworkError(val message: String) : FetchResult()
    }

    private fun fetchJson(endpoint: String): FetchResult {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                useCaches = false
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("Pragma", "no-cache")
                setRequestProperty("User-Agent", "kagami/$installedVersion")
            }
            val code = conn.responseCode
            when {
                code == HttpURLConnection.HTTP_OK -> {
                    val buf = CharArray(8 * 1024)
                    val sb = StringBuilder()
                    conn.inputStream.reader(Charsets.UTF_8).use { reader ->
                        while (true) {
                            val read = reader.read(buf)
                            if (read <= 0) break
                            sb.append(buf, 0, read)
                            if (sb.length > MAX_REPLY) return FetchResult.NetworkError("Ответ превышает лимит")
                        }
                    }
                    FetchResult.Ok(sb.toString())
                }
                else -> FetchResult.HttpError(code)
            }
        } catch (err: Exception) {
            FetchResult.NetworkError(err.message ?: err::class.java.simpleName)
        } finally {
            conn?.disconnect()
        }
    }

    private fun parseRelease(raw: String): UpdateRelease? {
        val root = runCatching { JSON.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        if (root.flag("draft") || root.flag("prerelease")) return null
        val tag = root.text("tag_name").trim()
        if (tag.isEmpty() || !UpdateLogic.isNewer(installedVersion, tag)) return null
        val asset = UpdateLogic.pickApkAsset(parseAssets(root)) ?: return null
        val name = root.text("name").trim().removePrefix("kagami ").trimStart('v', 'V').ifEmpty { tag.trimStart('v', 'V') }
        return UpdateRelease(
            version = name,
            tag = tag,
            notes = UpdateLogic.tidyNotes(root.text("body")),
            apkUrl = asset.downloadUrl,
            apiAssetUrl = asset.apiUrl,
            sizeBytes = asset.sizeBytes,
            isMainCommit = false,
            expectedSha256 = asset.expectedSha256
        )
    }

    private fun parseMainCommit(raw: String): UpdateRelease? {
        val root = runCatching { JSON.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        if (root.flag("draft")) return null
        val tag = root.text("tag_name").trim().ifEmpty { UpdateLogic.MAIN_STABLE_TAG }
        val body = root.text("body")
        val name = root.text("name").trim()
        val sha = UpdateLogic.extractCommitSha(root.text("target_commitish"), body, name)
        if (!UpdateLogic.isNewerCommit(installedCommit, sha)) return null
        val asset = UpdateLogic.pickApkAsset(parseAssets(root), commitSha = sha) ?: return null
        return UpdateRelease(
            version = "main · ${sha.take(7)}",
            tag = tag,
            notes = UpdateLogic.tidyNotes(body),
            apkUrl = asset.downloadUrl,
            apiAssetUrl = asset.apiUrl,
            sizeBytes = asset.sizeBytes,
            isMainCommit = true,
            expectedSha256 = asset.expectedSha256
        )
    }

    private fun parseAssets(root: JsonObject): List<UpdateAsset> {
        val array = root["assets"] as? JsonArray ?: return emptyList()
        val list = ArrayList<UpdateAsset>(array.size)
        for (el in array) {
            val item = el as? JsonObject ?: continue
            val dlUrl = item.text("browser_download_url")
            val apiUrl = item.text("url")
            if (dlUrl.isEmpty() && apiUrl.isEmpty()) continue
            list += UpdateAsset(
                name = item.text("name"),
                downloadUrl = dlUrl,
                apiUrl = apiUrl,
                sizeBytes = item.number("size"),
                expectedSha256 = UpdateLogic.parseSha256Digest(item.text("digest")),
                updatedAt = item.text("updated_at")
            )
        }
        return list
    }

    companion object {
        private const val TIMEOUT_MS = 8_000
        private const val MAX_REPLY = 512 * 1024
        private val JSON = Json { ignoreUnknownKeys = true }
    }
}

private fun JsonObject.text(key: String): String {
    val value = this[key]
    if (value !is JsonPrimitive || value is JsonNull) return ""
    return value.content
}

private fun JsonObject.flag(key: String): Boolean = text(key).equals("true", ignoreCase = true)

private fun JsonObject.number(key: String): Long = text(key).toLongOrNull() ?: 0L
