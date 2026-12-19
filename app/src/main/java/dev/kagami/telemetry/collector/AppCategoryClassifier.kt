package dev.kagami.telemetry.collector

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import java.util.Locale

enum class AppCategory(val id: String, val labelRu: String, val shortRu: String) {
    GAMES("games", "игры", "игры"),
    VIDEO("video", "видео", "видео"),
    MUSIC("music", "музыка", "музыка"),
    MESSENGER("messenger", "общение", "общение"),
    BROWSER("browser", "браузер", "браузер"),
    SOCIAL("social", "соцсети", "соцсети"),
    SHOPPING("shopping", "витрины", "витрины"),
    TOOLS("tools", "инструменты", "инструм."),
    OTHER("other", "прочее", "прочее")
}

data class CategoryBreakdownRow(
    val category: AppCategory,
    val totalMs: Long,
    val appCount: Int,
    val sharePct: Int
)

/**
 * Deterministic on-device app categorizer combining Android's native `ApplicationInfo.category`
 * (API 26+) with curated package-name heuristics so games, browsers, messengers, video/music players,
 * shops, and tools are recognized accurately offline with zero network calls and zero DB changes.
 */
object AppCategoryClassifier {

    private val BROWSER_PACKAGES = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.chrome.canary",
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "org.mozilla.fenix",
        "com.brave.browser",
        "com.opera.browser",
        "com.opera.gx",
        "com.opera.mini.native",
        "com.microsoft.emmx",
        "com.yandex.browser",
        "com.vivaldi.browser",
        "com.kiwibrowser.browser",
        "org.cromite.cromite",
        "com.duckduckgo.mobile.android",
        "com.sec.android.app.sbrowser",
        "mark.via.gp",
        "com.heytap.browser",
        "com.coloros.browser",
        "com.mi.globalbrowser",
        "com.UCMobile.intl",
        "org.torproject.torbrowser"
    )

    private val MESSENGER_PACKAGES = setOf(
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thunderdog.challegram",
        "com.radolyn.ayugram",
        "nekox.messenger",
        "tw.nekomimi.nekogram",
        "org.telegram.plus",
        "com.whatsapp",
        "com.whatsapp.w4b",
        "com.discord",
        "com.viber.voip",
        "org.thoughtcrime.securesms",
        "com.vk.im",
        "ru.oneme.app",
        "com.Slack",
        "im.vector.app",
        "com.skype.raider",
        "com.facebook.orca"
    )

    private val VIDEO_PACKAGES = setOf(
        "com.google.android.youtube",
        "app.revanced.android.youtube",
        "app.rvx.android.youtube",
        "org.schabi.newpipe",
        "com.vanced.android.youtube",
        "tv.twitch.android.app",
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
        "ru.kinopoisk",
        "com.netflix.mediaclient",
        "ru.rutube.app",
        "com.vk.vkvideo",
        "org.videolan.vlc",
        "com.mxtech.videoplayer.ad",
        "com.mxtech.videoplayer.pro",
        "com.bilibili.app.in",
        "tv.danmaku.bili",
        "com.plexapp.android",
        "com.disney.disneyplus"
    )

    private val MUSIC_PACKAGES = setOf(
        "com.skiy.lane",
        "com.spotify.music",
        "ru.yandex.music",
        "com.soundcloud.android",
        "com.apple.android.music",
        "com.google.android.apps.youtube.music",
        "app.revanced.android.apps.youtube.music",
        "com.maxmpz.audioplayer",
        "com.aimp.player",
        "in.krosbits.musicolet",
        "com.piyush.music",
        "app.symfonik.music.player",
        "com.vk.music",
        "com.deezer.android.app",
        "com.aspiro.tidal",
        "com.shazam.android"
    )

    private val SHOPPING_PACKAGES = setOf(
        "ru.ozon.app.android",
        "com.wildberries.ru",
        "com.avito.android",
        "ru.beru.android",
        "com.alibaba.aliexpresshd",
        "ru.aliexpress.buyer",
        "com.lamoda.lite",
        "ru.sbermegamarket.app",
        "com.amazon.mShop.android.shopping",
        "com.ebay.mobile",
        "ru.dns_shop.android"
    )

    private val SOCIAL_PACKAGES = setOf(
        "com.instagram.android",
        "com.instagram.barcelona",
        "com.twitter.android",
        "com.reddit.frontpage",
        "com.pinterest",
        "com.vkontakte.android",
        "com.vtosters.lite",
        "com.facebook.katana",
        "ru.pikabu.android",
        "com.snapchat.android",
        "com.tumblr",
        "com.linkedin.android"
    )

    private val GAME_TOKENS = listOf(
        "game", "games", "supercell", "mihoyo", "hoyoverse", "riotgames", "mojang",
        "roblox", "pubg", "brawlstars", "clash", "genshin", "honkai", "zenless",
        "minecraft", "mobile.legends", "standoff", "axlebolt", "ea.gp", "gameloft",
        "rovio", "activision", "tencent.ig", "garena", "epicgames", "blizzard",
        "chess", "lichess", "osu", "cytus", "arcaea", "phigros", "geometryjump",
        "balatro", "terraria", "stardew", "slaythespire", "vampiresurvivors"
    )

    private val TOOL_TOKENS = listOf(
        "termux", "obsidian", "notion", "calculator", "calendar", "notes", "keep",
        "clock", "alarm", "files", "filemanager", "zarchiver", "mt2", "shizuku",
        "github", "gitlab", "vscode", "editor", "terminal", "ssh", "vpn", "wireguard",
        "clash", "v2ray", "nekobox", "singbox", "amnezia", "camera", "gallery",
        "photos", "maps", "navi", "2gis", "taxi", "bank", "tinkoff", "sberbank",
        "alfa", "vtb", "gosuslugi", "mail", "gmail", "outlook", "docs", "sheets",
        "drive", "translate", "dict", "anki", "ikna", "vespian", "kagami", "settings"
    )

    fun isYouTubePackage(pkgName: String?): Boolean {
        val p = pkgName?.lowercase(Locale.ROOT)?.trim().orEmpty()
        if (p.isEmpty()) return false
        return p == "com.google.android.youtube" ||
            p.contains("youtube") && !p.contains("music") ||
            p == "org.schabi.newpipe" ||
            p.contains("smarttube")
    }

    fun classify(
        pkgName: String,
        label: String? = null,
        androidCategory: Int? = null,
        isFlaggedGame: Boolean = false
    ): AppCategory {
        val p = pkgName.lowercase(Locale.ROOT).trim()
        val l = label?.lowercase(Locale.ROOT)?.trim().orEmpty()

        // 1. Exact curated matches win first (highest accuracy)
        if (p in BROWSER_PACKAGES) return AppCategory.BROWSER
        if (p in MESSENGER_PACKAGES) return AppCategory.MESSENGER
        if (p in MUSIC_PACKAGES) return AppCategory.MUSIC
        if (p in VIDEO_PACKAGES) return AppCategory.VIDEO
        if (p in SHOPPING_PACKAGES) return AppCategory.SHOPPING
        if (p in SOCIAL_PACKAGES) return AppCategory.SOCIAL

        // 2. Android OS native ApplicationInfo category (API 26+)
        if (isFlaggedGame || androidCategory == ApplicationInfo.CATEGORY_GAME) {
            return AppCategory.GAMES
        }
        when (androidCategory) {
            ApplicationInfo.CATEGORY_AUDIO -> return AppCategory.MUSIC
            ApplicationInfo.CATEGORY_VIDEO -> return AppCategory.VIDEO
            ApplicationInfo.CATEGORY_SOCIAL -> return AppCategory.SOCIAL
            ApplicationInfo.CATEGORY_PRODUCTIVITY,
            ApplicationInfo.CATEGORY_MAPS,
            ApplicationInfo.CATEGORY_IMAGE -> return AppCategory.TOOLS
        }

        // 3. Package & label heuristics
        if (p.contains("browser") || l.contains("browser") || l.contains("браузер")) {
            return AppCategory.BROWSER
        }
        if (p.contains("telegram") || p.contains("messenger") || p.contains("whatsapp") || p.contains("chat")) {
            return AppCategory.MESSENGER
        }
        if (p.contains("music") || p.contains("audio") || p.contains("player") && !p.contains("video")) {
            return AppCategory.MUSIC
        }
        if (p.contains("youtube") || p.contains("video") || p.contains("cinema") || p.contains("twitch")) {
            return AppCategory.VIDEO
        }
        if (GAME_TOKENS.any { it in p }) {
            // Avoid classifying Clash VPN clients as games
            if ("clash" in p && ("meta" in p || "mihomo" in p || "proxy" in p || "vpn" in p || "foss" in p)) {
                return AppCategory.TOOLS
            }
            return AppCategory.GAMES
        }
        if (TOOL_TOKENS.any { it in p || it in l }) {
            return AppCategory.TOOLS
        }
        return AppCategory.OTHER
    }

    fun resolveForInstalledPackage(context: Context, pkgName: String, label: String? = null): AppCategory {
        val appInfo = runCatching {
            context.packageManager.getApplicationInfo(pkgName, 0)
        }.getOrNull()
        val osCat = if (appInfo != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appInfo.category.takeIf { it != ApplicationInfo.CATEGORY_UNDEFINED }
        } else null
        @Suppress("DEPRECATION")
        val flaggedGame = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0
        return classify(
            pkgName = pkgName,
            label = label,
            androidCategory = osCat,
            isFlaggedGame = flaggedGame
        )
    }

    fun summarizeDurations(
        items: List<Pair<AppCategory, Long>>
    ): List<CategoryBreakdownRow> {
        if (items.isEmpty()) return emptyList()
        val total = items.sumOf { it.second.coerceAtLeast(0L) }
        if (total <= 0L) return emptyList()
        val grouped = items.groupBy { it.first }
        return grouped.map { (cat, list) ->
            val sum = list.sumOf { it.second.coerceAtLeast(0L) }
            val pct = ((sum * 100.0) / total.toDouble()).toInt().coerceIn(1, 100)
            CategoryBreakdownRow(
                category = cat,
                totalMs = sum,
                appCount = list.size,
                sharePct = pct
            )
        }.sortedByDescending { it.totalMs }
    }
}
