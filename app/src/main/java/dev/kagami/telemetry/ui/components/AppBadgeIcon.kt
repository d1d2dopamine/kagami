package dev.kagami.telemetry.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.kagami.telemetry.ui.theme.LocalKagamiColors
import dev.kagami.telemetry.ui.theme.LocalKagamiRounded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private object AppIconCache {
    private val cache = LruCache<String, ImageBitmap>(64)

    fun get(pkg: String): ImageBitmap? = cache.get(pkg)

    fun put(pkg: String, bitmap: ImageBitmap) {
        cache.put(pkg, bitmap)
    }
}

/**
 * Compact app icon badge sized to match the optical height of a single lowercase letter (~15dp).
 * Clipped to a soft rounded square (or crisp square in Angular mode) placed before the lowercase app name.
 */
@Composable
fun AppBadgeIcon(
    pkgName: String,
    fallbackChar: String,
    modifier: Modifier = Modifier,
    size: Dp = 15.dp
) {
    val context = LocalContext.current
    val colors = LocalKagamiColors.current
    val rounded = LocalKagamiRounded.current
    val shape = if (rounded) RoundedCornerShape(3.5.dp) else RoundedCornerShape(0.dp)

    var iconBitmap by remember(pkgName) { mutableStateOf(AppIconCache.get(pkgName)) }

    LaunchedEffect(pkgName) {
        if (iconBitmap == null) {
            val loaded = withContext(Dispatchers.IO) {
                loadAppIconBitmap(context, pkgName)
            }
            if (loaded != null) {
                AppIconCache.put(pkgName, loaded)
                iconBitmap = loaded
            }
        }
    }

    val bmp = iconBitmap
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(shape)
        )
    } else {
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(colors.panelRaised),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = fallbackChar.lowercase().take(1),
                style = MaterialTheme.typography.labelSmall,
                color = colors.muted
            )
        }
    }
}

private fun loadAppIconBitmap(context: Context, pkgName: String): ImageBitmap? {
    return runCatching {
        val drawable = context.packageManager.getApplicationIcon(pkgName)
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap.asImageBitmap()
        }
        val px = 48
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, px, px)
        drawable.draw(canvas)
        bmp.asImageBitmap()
    }.getOrNull()
}
