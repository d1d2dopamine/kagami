package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.KagamiApplication
import dev.kagami.telemetry.collector.MediaContentClassifier
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded

/** Artwork provided by the local player. A missing video thumbnail takes no space. */
@Composable
fun TrackCoverArt(
    artist: String?,
    title: String?,
    packageName: String?,
    size: Dp = 36.dp,
    observeLiveUpdates: Boolean = false,
    modifier: Modifier = Modifier,
    video: Boolean? = null,
) {
    val context = LocalContext.current
    val artCache =
        remember(context) { (context.applicationContext as? KagamiApplication)?.mediaArtCache }
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    val shape =
        remember(rounded) {
            if (rounded) RoundedCornerShape(percent = 22) else RoundedCornerShape(0.dp)
        }

    var bitmap by
        remember(artist, title, packageName) {
            mutableStateOf<ImageBitmap?>(artCache?.peekMemory(artist, title, packageName))
        }

    LaunchedEffect(artist, title, packageName, observeLiveUpdates) {
        if (artCache == null) return@LaunchedEffect
        if (bitmap == null) {
            bitmap = artCache.load(artist, title, packageName)
        }
        if (observeLiveUpdates && bitmap == null) {
            artCache.revision.collect {
                val loaded = artCache.load(artist, title, packageName)
                if (loaded != null) {
                    bitmap = loaded
                }
            }
        }
    }

    val loaded = bitmap
    if (loaded == null && (video ?: MediaContentClassifier.isVideo(packageName, artist, title)))
        return
    Box(
        modifier = modifier.size(size).clip(shape).background(colors.panelRaised),
        contentAlignment = Alignment.Center,
    ) {
        if (loaded != null) {
            Image(loaded, null, Modifier.size(size), contentScale = ContentScale.Crop)
        } else {
            val initial = (artist.orEmpty() + title.orEmpty()).firstOrNull { it.isLetterOrDigit() }
            Text(
                text = initial?.uppercase() ?: "–",
                style = MaterialTheme.typography.titleMedium,
                color = colors.muted,
            )
        }
    }
}
