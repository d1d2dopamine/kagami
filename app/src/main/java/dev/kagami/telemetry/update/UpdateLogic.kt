package dev.kagami.telemetry.update

import java.util.Locale

data class UpdateAsset(
    val name: String,
    val downloadUrl: String,
    val apiUrl: String = "",
    val sizeBytes: Long = 0L,
    val expectedSha256: String? = null,
    val updatedAt: String = ""
)

data class UpdateRelease(
    val version: String,
    val tag: String,
    val notes: String,
    val apkUrl: String,
    val apiAssetUrl: String,
    val sizeBytes: Long,
    val isMainCommit: Boolean = false,
    val expectedSha256: String? = null
)

sealed class UpdateCheckOutcome {
    data class Available(val release: UpdateRelease) : UpdateCheckOutcome()
    data object UpToDate : UpdateCheckOutcome()
    data class Failed(val reason: String) : UpdateCheckOutcome()
}

/**
 * Pure JVM update comparison and formatting logic (mirrors ikna's UpdateLogic.kt).
 */
object UpdateLogic {
    const val MAIN_STABLE_TAG: String = "main-stable"
    const val RELEASES_PAGE: String = "https://github.com/d1d2dopamine/kagami/releases"
    const val LATEST_RELEASE_API: String = "https://api.github.com/repos/d1d2dopamine/kagami/releases/latest"
    const val MAIN_STABLE_API: String = "https://api.github.com/repos/d1d2dopamine/kagami/releases/tags/$MAIN_STABLE_TAG"

    private val HEX_COMMIT_REGEX = Regex("^[0-9a-f]{7,40}$")
    private val BODY_COMMIT_REGEX = Regex("(?im)^commit:\\s*([0-9a-f]{7,40})\\b")
    private val NAME_COMMIT_REGEX = Regex("\\(([0-9a-f]{7,40})\\)", RegexOption.IGNORE_CASE)

    fun extractCommitSha(targetCommitish: String, body: String, name: String): String {
        BODY_COMMIT_REGEX.find(body)?.groupValues?.getOrNull(1)?.let { return it.lowercase(Locale.ROOT) }
        val target = targetCommitish.trim().lowercase(Locale.ROOT)
        if (HEX_COMMIT_REGEX.matches(target)) return target
        NAME_COMMIT_REGEX.find(name)?.groupValues?.getOrNull(1)?.let { return it.lowercase(Locale.ROOT) }
        return ""
    }

    fun isNewerCommit(installedCommit: String, remoteCommit: String): Boolean {
        val remote = remoteCommit.trim().lowercase(Locale.ROOT)
        if (!HEX_COMMIT_REGEX.matches(remote)) return false
        val installed = installedCommit.trim().lowercase(Locale.ROOT)
        if (installed.length < 7 || !HEX_COMMIT_REGEX.matches(installed)) return true
        val prefix = minOf(installed.length, remote.length)
        return !remote.startsWith(installed.take(prefix))
    }

    fun formatInstalledBuildLabel(version: String, commit: String): String {
        val short = commit.trim().lowercase(Locale.ROOT).take(7)
        return if (short.length == 7 && HEX_COMMIT_REGEX.matches(short)) "$version ($short)" else version
    }

    fun versionNumbers(text: String): List<Int>? {
        val digits = StringBuilder()
        for (c in text) {
            if (c.isDigit() || c == '.') digits.append(c) else if (digits.isNotEmpty()) break
        }
        val parts = digits.toString().split('.').filter { it.isNotEmpty() }
        if (parts.size < 2 || parts.size > 4) return null
        val numbers = parts.mapNotNull { it.toIntOrNull() }
        if (numbers.size != parts.size) return null
        return numbers
    }

    fun isNewer(installed: String, found: String): Boolean {
        val here = versionNumbers(installed) ?: return false
        val there = versionNumbers(found) ?: return false
        for (i in 0 until maxOf(here.size, there.size)) {
            val h = here.getOrElse(i) { 0 }
            val t = there.getOrElse(i) { 0 }
            if (t != h) return t > h
        }
        return false
    }

    fun parseSha256Digest(rawDigest: String): String? {
        val clean = rawDigest.trim().removePrefix("sha256:").removePrefix("SHA256:").lowercase(Locale.ROOT)
        return if (clean.length == 64 && clean.all { it in '0'..'9' || it in 'a'..'f' }) clean else null
    }

    fun pickApkAsset(assets: List<UpdateAsset>, commitSha: String = ""): UpdateAsset? {
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (apks.isEmpty()) return null
        val shortSha = commitSha.trim().lowercase(Locale.ROOT).take(7)
        if (shortSha.length == 7 && HEX_COMMIT_REGEX.matches(shortSha)) {
            apks.firstOrNull { it.name.lowercase(Locale.ROOT).contains(shortSha) }?.let { return it }
        }
        val ordered = apks.sortedByDescending { it.updatedAt }
        return ordered.firstOrNull { it.name.contains("kagami", ignoreCase = true) } ?: ordered.firstOrNull()
    }

    fun apkFileName(tag: String, url: String): String {
        val plain = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        val safe = plain.filter { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' }
        if (safe.length > 4 && !safe.startsWith(".") && safe.endsWith(".apk", ignoreCase = true)) {
            return safe
        }
        val fromTag = tag
            .filter { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' }
            .trim('.', '-', '_')
        return if (fromTag.none { it.isLetterOrDigit() }) "kagami-update.apk" else "kagami-$fromTag.apk"
    }

    fun megabytes(bytes: Long): String {
        if (bytes <= 0L) return "?"
        val tenths = (bytes * 10 + 524_288) / 1_048_576
        return "${tenths / 10}.${tenths % 10} МБ"
    }

    fun tidyNotes(body: String, maxChars: Int = 800): String {
        val out = StringBuilder()
        for (raw in body.lineSequence()) {
            val line = raw.trim().trimStart('#', '>', ' ')
                .replace("**", "")
                .replace("`", "")
            if (line.isEmpty() || line.startsWith("commit:", ignoreCase = true)) continue
            out.append(line).append('\n')
            if (out.length >= maxChars) break
        }
        val text = out.toString().trim()
        return if (text.length <= maxChars) text else text.take(maxChars).trimEnd() + "…"
    }
}
