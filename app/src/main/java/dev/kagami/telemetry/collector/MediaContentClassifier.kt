package dev.kagami.telemetry.collector

import java.util.Locale

enum class MediaContentKind(val id: String) {
    MUSIC("music"),
    VIDEO("video");

    companion object {
        fun fromId(raw: String?): MediaContentKind? = when (raw?.trim()?.lowercase(Locale.ROOT)) {
            "music" -> MUSIC
            "video" -> VIDEO
            else -> null
        }
    }
}

/**
 * Deterministic, offline classifier that separates real music listening (audio players,
 * streaming music apps, web-music tabs) from video & movie watching (YouTube, browsers,
 * streaming cinemas, local video players, short-video feeds, gallery videos).
 *
 * Applied both at capture time ([KagamiNotificationListenerService]) and at read/export time
 * ([dev.kagami.telemetry.data.music.listeningLibrary], [dev.kagami.telemetry.data.repo.TelemetryRepository],
 * [dev.kagami.telemetry.data.export.MediaTrackExporter]), so historical Room v1 events are
 * immediately separated with zero schema migrations.
 */
object MediaContentClassifier {

    private val DEDICATED_MUSIC_PACKAGES: Set<String> = setOf(
        "com.skiy.lane",
        "com.spotify.music",
        "com.spotify.lite",
        "ru.yandex.music",
        "com.soundcloud.android",
        "com.apple.android.music",
        "com.google.android.apps.youtube.music",
        "app.revanced.android.apps.youtube.music",
        "app.rvx.android.apps.youtube.music",
        "com.maxmpz.audioplayer",
        "com.aimp.player",
        "in.krosbits.musicolet",
        "com.piyush.music",
        "app.symfonik.music.player",
        "com.vk.music",
        "com.uma.musicvk",
        "com.deezer.android.app",
        "com.aspiro.tidal",
        "com.shazam.android",
        "com.bandcamp.android",
        "com.qobuz.music",
        "com.amazon.mp3",
        "com.hiby.music",
        "com.neutroncode.mp",
        "com.foobar2000.foobar2000",
        "com.oppo.music",
        "com.heytap.music",
        "com.coloros.music",
        "com.miui.player",
        "com.sec.android.app.music",
        "com.netease.cloudmusic",
        "com.tencent.qqmusic",
        "com.kugou.android",
        "com.audiomack",
        "com.boom.music",
        "code.name.monkey.retromusic",
        "org.oxycblt.auxio",
        "com.zionhuang.music",
        "it.fast4x.rimusic",
        "com.dd3boh.outertune",
        "com.mostafa.metrolist",
        "com.bambuna.podcastaddict",
        "de.danoeh.antennapod",
        "au.com.shiftyjelly.pocketcasts",
        "com.audible.application",
        "ru.litres.android",
        "com.storytel.app"
    )

    private val BROWSER_PACKAGES: Set<String> = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.chrome.canary",
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "org.mozilla.fenix",
        "org.mozilla.focus",
        "com.brave.browser",
        "com.opera.browser",
        "com.opera.gx",
        "com.opera.mini.native",
        "com.opera.touch",
        "com.microsoft.emmx",
        "com.yandex.browser",
        "com.yandex.browser.beta",
        "com.yandex.browser.alpha",
        "com.vivaldi.browser",
        "com.kiwibrowser.browser",
        "org.cromite.cromite",
        "com.duckduckgo.mobile.android",
        "com.sec.android.app.sbrowser",
        "mark.via.gp",
        "mark.via",
        "com.heytap.browser",
        "com.coloros.browser",
        "com.oplus.browser",
        "com.mi.globalbrowser",
        "com.android.browser",
        "com.UCMobile.intl",
        "org.torproject.torbrowser",
        "com.aloha.browser",
        "com.mycompany.app.soulbrowser",
        "com.ecosia.android",
        "com.arc.android"
    )

    private val DEDICATED_VIDEO_PACKAGES: Set<String> = setOf(
        // YouTube clients
        "com.google.android.youtube",
        "app.revanced.android.youtube",
        "app.rvx.android.youtube",
        "com.vanced.android.youtube",
        "com.google.android.apps.youtube.kids",
        "org.schabi.newpipe",
        "com.github.libretube",
        "app.libre.tube",
        "com.teamsmart.videomanager.tv",
        // Streaming, cinema, anime, live
        "tv.twitch.android.app",
        "com.kick.mobile",
        "ru.kinopoisk",
        "com.netflix.mediaclient",
        "ru.rutube.app",
        "com.vk.vkvideo",
        "ru.ivi.client",
        "ru.okko.android",
        "ru.okko.androidtv",
        "ru.more.play",
        "ru.wink.android",
        "ru.start.androidmobile",
        "ru.mts.kion",
        "ru.premier.one",
        "com.disney.disneyplus",
        "com.amazon.avod.thirdpartyclient",
        "com.hbo.hbonow",
        "com.wbd.stream",
        "com.crunchyroll.crunchyroid",
        "com.bilibili.app.in",
        "tv.danmaku.bili",
        "com.plexapp.android",
        "org.jellyfin.mobile",
        "com.stremio.one",
        "com.soft.anixart",
        "com.lazycatsoft.lampa",
        // Local video players & galleries
        "org.videolan.vlc",
        "com.mxtech.videoplayer.ad",
        "com.mxtech.videoplayer.pro",
        "is.xyz.mpv",
        "com.brouken.player",
        "org.courville.nova",
        "com.nova.videoplayer",
        "org.xbmc.kodi",
        "com.google.android.videos",
        "com.google.android.apps.photos",
        "com.coloros.video",
        "com.oplus.videoplayer",
        "com.coloros.gallery3d",
        "com.oneplus.gallery",
        "com.miui.videoplayer",
        "com.sec.android.app.ve",
        "com.huawei.himovie",
        // Short-video & social feeds
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
        "com.instagram.android",
        "com.twitter.android",
        "com.reddit.frontpage",
        "com.facebook.katana"
    )

    private val WEB_MUSIC_HOST_HINTS = listOf(
        "music.yandex",
        "open.spotify",
        "spotify.com",
        "soundcloud.com",
        "music.youtube",
        "music.apple",
        "bandcamp.com",
        "deezer.com",
        "tidal.com",
        "last.fm",
        "vk.com/audio",
        "zvuk.com"
    )

    private val VIDEO_PKG_TOKENS = listOf(
        "youtube",
        "video",
        "cinema",
        "movie",
        "film",
        "twitch",
        "rutube",
        "kinopoisk",
        "netflix",
        "rezka",
        "anilibria",
        "anixart",
        "anime",
        "kodi",
        "plex",
        "jellyfin",
        "stremio",
        "lampa",
        "gallery",
        "tiktok",
        "bilibili",
        "smarttube",
        "newpipe",
        "libretube"
    )

    private val BROWSER_PKG_TOKENS = listOf(
        "browser",
        "chrome",
        "firefox",
        "fenix",
        "opera",
        "vivaldi",
        "brave",
        "cromite",
        "duckduckgo",
        "torbrowser",
        "webview"
    )

    private val VIDEO_FILE_EXT_REGEX = Regex(
        """(?i)\.(mp4|mkv|avi|mov|webm|m4v|wmv|flv|ts|3gp)\s*$"""
    )

    private val VIDEO_TITLE_HINT_REGEX = Regex(
        """(?iu)(\bS\d{1,2}E\d{1,2}\b|\b\d+\s*(сезон|серия|серии|эпизод)\b|смотреть\s+онлайн|\b(2160p|1080p|720p|480p|bdrip|hdrip|web-dl|webrip|bluray|blu-ray)\b)"""
    )

    private val HOSTNAME_LIKE_REGEX = Regex(
        """(?i)^(?:https?://)?(?:www\.)?[a-z0-9-]+(?:\.[a-z0-9-]+)+(?:/.*)?$"""
    )

    private val UNREAD_PREFIX_REGEX = Regex("""^\(\d+\+?\)\s*""")

    private val VIDEO_SEO_TAIL_REGEX = Regex(
        """(?iu)(?:\s*[-–—|·•:/]\s*|\s+)(?:смотреть\s+(?:фильм|сериал|аниме|мультфильм|видео)?\s*онлайн.*|онлайн\s+бесплатно.*|в\s+хорошем\s+качестве.*|в\s+качестве\s+hd.*|бесплатно\s+в\s+(?:hd|full\s*hd|720|1080).*)$"""
    )

    private val VIDEO_SITE_SUFFIX_REGEX = Regex(
        """(?iu)\s*[-–—|·•]\s*(?:youtube|brave|google\s+chrome|chrome|firefox|yandex\s+browser|яндекс\s+браузер|opera|edge|lordfilm\S*|hdrezka\S*|rezka\S*|kinogo\S*|filmix\S*|lostfilm\S*|zetflix\S*|kinopoisk\S*|кинопоиск\S*|anilibria\S*|jut\.su|kodik\S*|vk\s*видео|vk\s*video|rutube|twitch)\s*$"""
    )

    private val VIDEO_GENERIC_ONLY_REGEX = Regex(
        """(?iu)^(?:смотреть\s+онлайн|video|видео|player|плеер|embed|iframe|untitled|about:blank)$"""
    )

    /**
     * Cleans noisy SEO suffixes from browser video/series titles (e.g. Brave on streaming sites)
     * while preserving movie/series name and season/episode markers (e.g. "2 сезон 5 серия", "S02E05").
     */
    fun cleanVideoTitle(rawTitle: String?, rawArtist: String? = null): String? {
        val original = rawTitle?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        var s = UNREAD_PREFIX_REGEX.replace(original, "").trim()
        // Strip repeated site/browser suffixes and SEO tails (up to 3 passes)
        repeat(3) {
            val prev = s
            s = VIDEO_SEO_TAIL_REGEX.replace(s, "").trim()
            s = VIDEO_SITE_SUFFIX_REGEX.replace(s, "").trim()
            s = s.trimEnd('-', '–', '—', '|', '·', '•', ':', ' ')
            if (s == prev) return@repeat
        }
        if (s.isBlank() || VIDEO_GENERIC_ONLY_REGEX.matches(s)) {
            val fallbackHost = cleanVideoSource(rawArtist)
            return fallbackHost ?: original
        }
        return s.take(140)
    }

    /**
     * Normalizes a browser video source/host (e.g. "https://www.hdrezka.ag/series/..." -> "hdrezka.ag").
     */
    fun cleanVideoSource(rawArtist: String?): String? {
        val raw = rawArtist?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (!HOSTNAME_LIKE_REGEX.matches(raw)) return raw
        val noScheme = raw.replace(Regex("""(?i)^https?://"""), "")
        val host = noScheme.substringBefore('/').substringBefore('?').substringBefore('#')
            .removePrefix("www.").removePrefix("WWW.").trim()
        return host.takeIf { it.isNotEmpty() } ?: raw
    }

    fun isBrowserPackage(pkgName: String?, appLabel: String? = null): Boolean {
        val p = pkgName?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (p.isEmpty()) return false
        if (p in BROWSER_PACKAGES) return true
        if (BROWSER_PKG_TOKENS.any { p.contains(it) }) return true
        val l = appLabel?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return l.contains("browser") || l.contains("браузер")
    }

    fun isDedicatedMusicPackage(pkgName: String?): Boolean {
        val p = pkgName?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (p.isEmpty()) return false
        if (p in DEDICATED_MUSIC_PACKAGES) return true
        return p.contains("youtube.music") || p.contains("yandex.music")
    }

    fun isDedicatedVideoPackage(pkgName: String?): Boolean {
        val p = pkgName?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (p.isEmpty()) return false
        if (isDedicatedMusicPackage(p)) return false
        if (p in DEDICATED_VIDEO_PACKAGES) return true
        if (ScrollBehaviorAnalyzer.isVideoMediaPackage(p)) return true
        return VIDEO_PKG_TOKENS.any { p.contains(it) }
    }

    /**
     * Quick package-only check used to skip music queue harvesting for browsers and video players.
     */
    fun isVideoOrBrowserPackage(pkgName: String?, appLabel: String? = null): Boolean {
        if (isDedicatedMusicPackage(pkgName)) return false
        return isBrowserPackage(pkgName, appLabel) || isDedicatedVideoPackage(pkgName)
    }

    /**
     * Classifies a MediaSession event into [MediaContentKind.MUSIC] or [MediaContentKind.VIDEO].
     *
     * Rules (in priority order):
     * 1. Dedicated music players (Lane, Spotify, Yandex Music, YouTube Music, Poweramp, etc.) -> MUSIC.
     * 2. Dedicated video/movie/streaming/short-video apps -> VIDEO.
     * 3. Browsers (Chrome, Firefox, Yandex Browser, Brave, Opera, Edge, ColorOS Browser, etc.) ->
     *    VIDEO by default (watching movies/anime/YouTube/streams), unless metadata explicitly
     *    points to a dedicated web-music service (e.g. `music.yandex`, `open.spotify`).
     * 4. Messengers -> VIDEO when title/duration looks like a movie/video clip, otherwise MUSIC
     *    (note: voice notes & video circles are already filtered out by [MediaNoiseFilter]).
     * 5. Fallback metadata & package heuristics -> VIDEO for video file extensions, episode/movie
     *    tags (`S01E02`, `1080p`, `смотреть онлайн`), or website hostnames in artist field.
     */
    fun classify(
        pkgName: String?,
        artist: String? = null,
        title: String? = null,
        album: String? = null,
        trackDurMs: Long? = null,
        appLabel: String? = null
    ): MediaContentKind {
        val p = pkgName?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val cleanArtist = artist?.trim().orEmpty()
        val cleanTitle = title?.trim().orEmpty()
        val cleanAlbum = album?.trim().orEmpty()

        // 1. Dedicated music apps are always MUSIC
        if (isDedicatedMusicPackage(p)) {
            return MediaContentKind.MUSIC
        }

        // 2. Dedicated video / movie / streaming / short-video / gallery apps are always VIDEO
        if (isDedicatedVideoPackage(p)) {
            return MediaContentKind.VIDEO
        }

        // 3. Browsers: VIDEO by default (films, anime, YouTube, streams), MUSIC only for explicit web-music sites
        if (isBrowserPackage(p, appLabel)) {
            val combined = "$cleanArtist $cleanTitle $cleanAlbum".lowercase(Locale.ROOT)
            return if (WEB_MUSIC_HOST_HINTS.any { combined.contains(it) }) {
                MediaContentKind.MUSIC
            } else {
                MediaContentKind.VIDEO
            }
        }

        // 4. Messengers (shared media files after MediaNoiseFilter removes voice notes)
        if (MediaNoiseFilter.isMessengerPackage(p)) {
            if (VIDEO_FILE_EXT_REGEX.containsMatchIn(cleanTitle) ||
                VIDEO_TITLE_HINT_REGEX.containsMatchIn(cleanTitle) ||
                (cleanAlbum.isEmpty() && (trackDurMs ?: 0L) >= 20L * 60_000L)
            ) {
                return MediaContentKind.VIDEO
            }
            return MediaContentKind.MUSIC
        }

        // 5. General app category fallback
        if (p.isNotEmpty()) {
            when (AppCategoryClassifier.classify(p, appLabel)) {
                AppCategory.MUSIC -> return MediaContentKind.MUSIC
                AppCategory.VIDEO, AppCategory.BROWSER, AppCategory.SOCIAL -> return MediaContentKind.VIDEO
                else -> Unit
            }
        }

        // 6. Metadata heuristics for unknown packages (e.g., third-party cinema/anime/browser forks)
        if (cleanTitle.isNotEmpty() &&
            (VIDEO_FILE_EXT_REGEX.containsMatchIn(cleanTitle) || VIDEO_TITLE_HINT_REGEX.containsMatchIn(cleanTitle))
        ) {
            return MediaContentKind.VIDEO
        }
        if (cleanArtist.isNotEmpty() && HOSTNAME_LIKE_REGEX.matches(cleanArtist)) {
            val lowerArtist = cleanArtist.lowercase(Locale.ROOT)
            if (WEB_MUSIC_HOST_HINTS.none { lowerArtist.contains(it) }) {
                return MediaContentKind.VIDEO
            }
        }

        return MediaContentKind.MUSIC
    }

    fun isVideo(
        pkgName: String?,
        artist: String? = null,
        title: String? = null,
        album: String? = null,
        trackDurMs: Long? = null,
        appLabel: String? = null
    ): Boolean = classify(pkgName, artist, title, album, trackDurMs, appLabel) == MediaContentKind.VIDEO

    fun isMusic(
        pkgName: String?,
        artist: String? = null,
        title: String? = null,
        album: String? = null,
        trackDurMs: Long? = null,
        appLabel: String? = null
    ): Boolean = classify(pkgName, artist, title, album, trackDurMs, appLabel) == MediaContentKind.MUSIC
}
