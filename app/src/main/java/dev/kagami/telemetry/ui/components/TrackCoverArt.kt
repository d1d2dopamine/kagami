package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded

/**
 * Local album-art thumbnail with 22% corner radius (matching the owner's editorial site aesthetic,
 * or 0% in angular mode). Reads strictly from [dev.kagami.telemetry.data.music.MediaArtCache]
 * without subscribing every list row to global cache updates so scrolling stays smooth.
 */
@Composable
fun TrackCoverArt(
    artist: String?,
    title: String?,
    packageName: String?,
    size: Dp = 36.dp,
    observeLiveUpdates: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val artCache = remember(context) {
        (context.applicationContext as? KagamiApplication)?.mediaArtCache
    }
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    val shape = remember(rounded) {
        if (rounded) RoundedCornerShape(percent = 22) else RoundedCornerShape(0.dp)
    }

    var bitmap by remember(artist, title, packageName) {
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

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(colors.panelRaised)
            .border(0.75.dp, colors.line.copy(alpha = 0.5f), shape),
        contentAlignment = Alignment.Center
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size)
            )
        } else {
            KagamiGlyphIcon(
                glyph = KagamiGlyph.VINYL,
                color = colors.faint,
                accentColor = colors.muted,
                size = size * 0.46f
            )
        }
    }
}
