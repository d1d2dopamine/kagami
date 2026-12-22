package dev.kagami.telemetry.collector

import java.util.Locale

/**
 * Filters out messenger voice notes, video circles, and calls that Android apps expose through
 * MediaSession so they are never recorded or displayed as music.
 *
 * Applied both at capture time ([KagamiNotificationListenerService]) and at read time
 * ([dev.kagami.telemetry.data.music.listeningLibrary] / [dev.kagami.telemetry.data.export.MediaTrackExporter]),
 * keeping historical Room v1 data untouched while immediately hiding previously captured voice notes.
 */
object MediaNoiseFilter {

    private val MESSENGER_PACKAGES: Set<String> = setOf(
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.telegram.plus",
        "org.thunderdog.challegram",
        "tw.nekomimi.nekogram",
        "nekox.messenger",
        "com.radolyn.ayugram",
        "com.exteragram.messenger",
        "it.owlgram.android",
        "xyz.nextalone.nagram",
        "com.whatsapp",
        "com.whatsapp.w4b",
        "com.viber.voip",
        "com.discord",
        "org.thoughtcrime.securesms",
        "com.facebook.orca",
        "com.facebook.mlite",
        "com.tencent.mm",
        "ru.oneme.app",
        "jp.naver.line.android",
        "com.snapchat.android",
        "com.skype.raider",
        "us.zoom.videomeetings",
        "com.google.android.apps.tachyon"
    )

    private val MESSENGER_SUBSTRINGS = listOf(
        "telegram",
        "ayugram",
        "nekogram",
        "exteragram",
        "whatsapp",
        "viber",
        "signal"
    )

    private val VOICE_KEYWORDS = listOf(
        "голосовое сообщение",
        "голосовое",
        "голосов.",
        "видеосообщение",
        "аудиосообщение",
        "кружочек",
        "голосовая заметка",
        "voice message",
        "voice note",
        "video message",
        "audio message",
        "round video",
        "incoming call",
        "outgoing call",
        "входящий звонок",
        "исходящий звонок",
        "звонок"
    )

    // Telegram & WhatsApp often populate artist/subtitle of voice notes with a timestamp
    // like "Сегодня в 12:30", "Вчера в 21:05", "18 дек. в 14:20", "Today at 12:30", "Yesterday at 9:15".
    private val TIMESTAMP_SUBTITLE_REGEX = Regex(
        """(?i)(сегодня\s+в\s+\d{1,2}:\d{2}|вчера\s+в\s+\d{1,2}:\d{2}|today\s+at\s+\d{1,2}:\d{2}|yesterday\s+at\s+\d{1,2}:\d{2}|\d{1,2}\s+[а-яёa-z.]{2,6}\s+(в|at)\s+\d{1,2}:\d{2}|\d{1,2}\.\d{1,2}\.\d{2,4}\s+\d{1,2}:\d{2}|^\d{1,2}:\d{2}$)"""
    )

    fun isMessengerPackage(pkgName: String?): Boolean {
        val pkg = pkgName?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (pkg.isEmpty() || BrowserCatalog.matches(pkg)) return false
        if (pkg in MESSENGER_PACKAGES) return true
        return MESSENGER_SUBSTRINGS.any { pkg.contains(it) }
    }

    /**
     * Returns true when a MediaSession entry is a messenger voice note / video circle / call
     * rather than a real music or media track.
     */
    fun isNonMusicVoiceOrCall(
        pkgName: String?,
        artist: String?,
        title: String?,
        album: String? = null
    ): Boolean {
        val cleanTitle = title?.trim().orEmpty()
        val cleanArtist = artist?.trim().orEmpty()
        val cleanAlbum = album?.trim().orEmpty()
        val lowerTitle = cleanTitle.lowercase(Locale.ROOT)
        val lowerArtist = cleanArtist.lowercase(Locale.ROOT)

        // Browser media titles can contain a film name such as "Звонок".
        if (BrowserCatalog.matches(pkgName)) return false
        if (VOICE_KEYWORDS.any { lowerTitle.contains(it) || lowerArtist.contains(it) }) {
            return true
        }

        if (!isMessengerPackage(pkgName)) return false

        // Timestamp in artist/subtitle (classic Telegram voice note metadata)
        if (lowerArtist.isNotEmpty() && TIMESTAMP_SUBTITLE_REGEX.containsMatchIn(lowerArtist)) {
            return true
        }
        if (lowerTitle.isNotEmpty() && TIMESTAMP_SUBTITLE_REGEX.containsMatchIn(lowerTitle)) {
            return true
        }

        // In messengers, real shared MP3/FLAC music files carry artist + title (often album too).
        // Voice notes & video circles have missing artist/title or empty album + empty artist.
        if (cleanTitle.isEmpty() || cleanArtist.isEmpty()) {
            return true
        }

        // Messengers sometimes send contact name as title and chat/group name as artist with no album,
        // or "Audio" / "Аудио" generic labels.
        if (cleanAlbum.isEmpty() && (lowerTitle == "audio" || lowerTitle == "аудио" || lowerTitle == "voice")) {
            return true
        }

        return false
    }
}
