package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.KagamiApplication
import dev.kagami.telemetry.collector.AppCategoryClassifier
import dev.kagami.telemetry.collector.MediaContentClassifier
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded

private val YouTubePlateBg = Color(0xFF231314)
private val YouTubeRed = Color(0xFFD93025)

/**
 * Local album-art thumbnail with 22% corner radius (or 0% in angular mode).
 * Reads strictly from [dev.kagami.telemetry.data.music.MediaArtCache].
 * When no artwork is cached:
 * - YouTube / ReVanced / NewPipe videos display a crisp YouTube logo placeholder.
 * - Other video players display a clean cinema Play placeholder.
 * - Music players display Kagami's slanted beamed-note emblem.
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

    val isYouTube = remember(packageName) { AppCategoryClassifier.isYouTubePackage(packageName) }
    val isVideo = remember(packageName, artist, title) {
        MediaContentClassifier.isVideo(packageName, artist, title)
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(if (bitmap == null && isYouTube) YouTubePlateBg else colors.panelRaised)
            .border(
                width = 0.75.dp,
                color = if (bitmap == null && isYouTube) YouTubeRed.copy(alpha = 0.35f) else colors.line.copy(alpha = 0.45f),
                shape = shape
            ),
        contentAlignment = Alignment.Center
    ) {
        val loaded = bitmap
        when {
            loaded != null -> {
                Image(
                    bitmap = loaded,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(size)
                )
            }
            isYouTube -> {
                YouTubeLogoMark(size = size * 0.64f)
            }
            isVideo -> {
                KagamiGlyphIcon(
                    glyph = KagamiGlyph.PLAY,
                    color = colors.muted,
                    accentColor = colors.accent,
                    size = size * 0.44f
                )
            }
            else -> {
                KagamiGlyphIcon(
                    glyph = KagamiGlyph.VINYL,
                    color = colors.muted,
                    accentColor = colors.accent,
                    size = size * 0.48f
                )
            }
        }
    }
}

@Composable
private fun YouTubeLogoMark(size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val plateH = h * 0.70f
        val top = (h - plateH) * 0.5f
        drawRoundRect(
            color = YouTubeRed,
            topLeft = Offset(0f, top),
            size = Size(w, plateH),
            cornerRadius = CornerRadius(plateH * 0.28f, plateH * 0.28f)
        )
        val tri = Path().apply {
            moveTo(w * 0.41f, top + plateH * 0.26f)
            lineTo(w * 0.66f, top + plateH * 0.50f)
            lineTo(w * 0.41f, top + plateH * 0.74f)
            close()
        }
        drawPath(tri, Color.White)
    }
}
