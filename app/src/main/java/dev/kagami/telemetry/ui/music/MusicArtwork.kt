package dev.kagami.telemetry.ui.music

import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.KagamiApplication
import dev.kagami.telemetry.R
import dev.kagami.telemetry.collector.ActiveMediaSessionInfo
import dev.kagami.telemetry.ui.components.*
import dev.kagami.telemetry.ui.home.artworkWidth
import dev.kagami.telemetry.ui.theme.*
import kotlin.math.*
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
                value = cache.peekMemory(artist, title, pkg)
                cache.revision.collect { value = cache.load(artist, title, pkg) }
            }
        }
    val c = LocalKagamiColors.current
    Box(Modifier.artworkWidth().fillMaxWidth().heightIn(min = if (large) 322.dp else 202.dp)) {
        val bitmap = art
        if (bitmap != null)
            Image(bitmap, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        else
            Image(
                painterResource(R.drawable.kagami_vinyl),
                null,
                Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        Box(
            Modifier.matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(.64f),
                        .32f to Color.Transparent,
                        .66f to Color.Black.copy(.63f),
                        1f to c.background,
                    )
                )
        )
        Column(
            Modifier.fillMaxWidth()
                .align(Alignment.BottomCenter)
                .clickable(onClick = open)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                KagamiGlyphIcon(KagamiGlyph.RHYTHM, Color(0xffffbca6))
                Text(
                    when {
                        playing != null -> "Сейчас играет"
                        title != null -> "Последний трек"
                        else -> "Музыка"
                    },
                    color = Color(0xffffc5ae),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        title ?: artist ?: if (large) "История прослушиваний" else "Открыть медиа",
                        color = Color.White,
                        style =
                            if (large) MaterialTheme.typography.headlineMedium
                            else MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!artist.isNullOrBlank() && title != null)
                        Text(
                            artist,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                }
                if (favorite != null)
                    IconButton(onClick = favorite) {
                        KagamiGlyphIcon(
                            if (liked) KagamiGlyph.HEART_FILLED else KagamiGlyph.HEART_OUTLINE,
                            if (liked) c.accent else Color.White,
                            contentDescription =
                                if (liked) "Убрать из избранного" else "В избранное",
                        )
                    }
            }
            if (
                playing != null &&
                    playing.positionMs != null &&
                    playing.trackDurationMs != null &&
                    playing.trackDurationMs > 0
            ) {
                PlaybackProgress(playing, active)
            }
        }
        header?.invoke()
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
    Box(Modifier.fillMaxWidth().height(3.dp).background(Color.White.copy(.35f))) {
        Box(Modifier.fillMaxWidth(position.toFloat() / duration).height(3.dp).background(color))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf(position, duration).forEach {
            Text(
                "%d:%02d".format(it / 60000, it / 1000 % 60),
                color = Color.White,
                fontFamily = PlexMonoFamily,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}
