package dev.kagami.telemetry.ui.music

import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.KagamiApplication
import dev.kagami.telemetry.collector.ActiveMediaSessionInfo
import dev.kagami.telemetry.ui.components.*
import dev.kagami.telemetry.ui.theme.*
import kotlinx.coroutines.delay

@Composable
internal fun MusicArtwork(
    playing: ActiveMediaSessionInfo?,
    lastArtist: String?,
    lastTitle: String?,
    lastPkg: String?,
    active: Boolean,
    large: Boolean,
    open: () -> Unit,
    favorite: (() -> Unit)?,
    liked: Boolean = false,
    header: (@Composable () -> Unit)? = null,
) {
    val artist = playing?.artist ?: lastArtist?.takeIf { playing == null }
    val title = playing?.title ?: lastTitle?.takeIf { playing == null }
    val pkg = playing?.packageName ?: lastPkg
    val cache = (LocalContext.current.applicationContext as KagamiApplication).mediaArtCache
    val art by
        key(artist, title, pkg) {
            produceState<ImageBitmap?>(null, artist, title, pkg) {
                cache.revision.collect {
                    value = cache.playerCover(artist, title, pkg) ?: cache.load(artist, title, pkg)
                }
            }
        }
    val c = LocalKagamiColors.current
    header?.invoke()
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = open),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val bitmap = art
            if (bitmap != null) {
                val edge = if (large) 112.dp else 90.dp
                Image(
                    bitmap,
                    null,
                    Modifier.size(if (bitmap.width <= 160) 72.dp else edge)
                        .clip(kagamiControlShape()),
                    contentScale = ContentScale.Fit,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    when {
                        playing != null -> "Сейчас играет"
                        title != null -> "Последний трек"
                        else -> "Музыка"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (playing != null) c.accent else c.muted,
                )
                Text(
                    title ?: artist ?: "Открыть медиа",
                    color = c.ink,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!artist.isNullOrBlank() && title != null)
                    Text(
                        artist,
                        color = c.muted,
                        maxLines = 2,
                        style = MaterialTheme.typography.bodyMedium,
                        overflow = TextOverflow.Ellipsis,
                    )
            }
            if (favorite != null)
                IconButton(onClick = favorite) {
                    KagamiGlyphIcon(
                        if (liked) KagamiGlyph.HEART_FILLED else KagamiGlyph.HEART_OUTLINE,
                        if (liked) c.accent else c.muted,
                        size = 21.dp,
                        contentDescription = if (liked) "Убрать из избранного" else "В избранное",
                    )
                }
        }
        if (playing?.positionMs != null && (playing.trackDurationMs ?: 0L) > 0) {
            Spacer(Modifier.height(10.dp))
            PlaybackProgress(playing, active)
        }
    }
}

@Composable
private fun PlaybackProgress(session: ActiveMediaSessionInfo, active: Boolean) {
    val duration = session.trackDurationMs ?: return
    var tick by remember(session) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(session, active) {
        if (active)
            while (true) {
                tick = SystemClock.elapsedRealtime()
                delay(1000L)
            }
    }
    val position =
        ((session.positionMs ?: 0L) + ((tick - session.measuredAtMs) * session.speed).toLong())
            .coerceIn(0L, duration)
    val color = LocalKagamiColors.current.accent
    Spacer(Modifier.height(4.dp))
    Box(Modifier.fillMaxWidth().height(3.dp).background(LocalKagamiColors.current.line)) {
        Box(Modifier.fillMaxWidth(position.toFloat() / duration).height(3.dp).background(color))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf(position, duration).forEach {
            Text(
                "%d:%02d".format(it / 60000, it / 1000 % 60),
                color = LocalKagamiColors.current.muted,
                fontFamily = PlexMonoFamily,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}
