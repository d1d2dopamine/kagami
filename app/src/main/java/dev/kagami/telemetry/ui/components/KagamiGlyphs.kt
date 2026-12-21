package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesomeMosaic
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Unified 100%-rounded 24x24 optical vector icon set.
 * Uses Material Rounded vectors (zero sharp Outlined 90° corners) plus optically rounded
 * hollow outline vectors for inactive bottom-bar icons so hollow -> solid white transitions
 * stay completely smooth and consistent with Kagami's rounded UI language.
 */
enum class KagamiGlyph {
    MIRROR,
    RHYTHM,
    SLIDERS,
    CHECK,
    CHEVRON_LEFT,
    CHEVRON_RIGHT,
    CHEVRON_DOWN,
    MORE_VERT,
    COPY,
    PLUS,
    MOON,
    BATTERY,
    CHARGING,
    WIFI,
    CELLULAR,
    OFFLINE,
    HEADPHONES,
    SPEAKER,
    VOLUME,
    VIBRATE,
    SILENT,
    HOME,
    OUTSIDE,
    BELL,
    VINYL,
    MEDIA,
    PERSON,
    HEART_FILLED,
    HEART_OUTLINE,
    REPEAT,
    ARROW_RIGHT,
    CLOSE,
    SEARCH,
    PALETTE,
    EYE_OFF,
    DATABASE,
    SYNC_LAN,
    MODULES,
    SHIELD_KEY,
    DOWNLOAD,
    INFO,
    FOOTSTEPS,
    SPARK,
    PLAY,
    GAMEPAD,
    GLOBE,
    CHAT_BUBBLE,
    LOCATION,
    MY_LOCATION,
    MAP,
    ROUTE,
    DELETE
}

private val RoundedHomeOutline: ImageVector by lazy {
    ImageVector.Builder(
        name = "RoundedHomeOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2.0f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(4.2f, 10.6f)
            lineTo(10.7f, 5.2f)
            quadTo(12.0f, 4.1f, 13.3f, 5.2f)
            lineTo(19.8f, 10.6f)
            moveTo(6.2f, 9.6f)
            lineTo(6.2f, 17.8f)
            quadTo(6.2f, 19.6f, 8.0f, 19.6f)
            lineTo(16.0f, 19.6f)
            quadTo(17.8f, 19.6f, 17.8f, 17.8f)
            lineTo(17.8f, 9.6f)
        }
    }.build()
}

private val RoundedMusicOutline: ImageVector by lazy {
    ImageVector.Builder(
        name = "RoundedMusicOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        // Smooth rounded square frame (rx=4)
        path(
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(7.5f, 3.8f)
            lineTo(16.5f, 3.8f)
            quadTo(20.2f, 3.8f, 20.2f, 7.5f)
            lineTo(20.2f, 16.5f)
            quadTo(20.2f, 20.2f, 16.5f, 20.2f)
            lineTo(7.5f, 20.2f)
            quadTo(3.8f, 20.2f, 3.8f, 16.5f)
            lineTo(3.8f, 7.5f)
            quadTo(3.8f, 3.8f, 7.5f, 3.8f)
            close()
        }
        // Rounded musical note stem & flag inside
        path(
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(12.2f, 14.6f)
            lineTo(12.2f, 8.4f)
            lineTo(15.6f, 8.4f)
        }
        // Soft round note head
        path(
            fill = SolidColor(Color.White)
        ) {
            moveTo(10.5f, 13.0f)
            arcToRelative(2.1f, 2.1f, 0f, true, false, 0.01f, 0f)
            close()
        }
    }.build()
}

private val RoundedPlayCircleOutline: ImageVector by lazy {
    ImageVector.Builder(
        name = "RoundedPlayCircleOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        // Outer smooth circle
        path(
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2.0f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(12.0f, 3.4f)
            arcToRelative(8.6f, 8.6f, 0f, true, true, -0.01f, 0f)
            close()
        }
        // Soft rounded play triangle inside
        path(
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(10.0f, 8.8f)
            lineTo(15.6f, 12.0f)
            lineTo(10.0f, 15.2f)
            close()
        }
    }.build()
}

private val RoundedPersonOutline: ImageVector by lazy {
    ImageVector.Builder(
        name = "RoundedPersonOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        // Head circle
        path(
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2.0f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(12.0f, 4.4f)
            arcToRelative(3.6f, 3.6f, 0f, true, true, -0.01f, 0f)
            close()
        }
        // Smooth rounded shoulders capsule
        path(
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2.0f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(5.2f, 19.2f)
            curveTo(5.2f, 15.8f, 8.2f, 14.1f, 12.0f, 14.1f)
            curveTo(15.8f, 14.1f, 18.8f, 15.8f, 18.8f, 19.2f)
            quadTo(18.8f, 19.8f, 17.8f, 19.8f)
            lineTo(6.2f, 19.8f)
            quadTo(5.2f, 19.8f, 5.2f, 19.2f)
            close()
        }
    }.build()
}

@Suppress("DEPRECATION")
private fun KagamiGlyph.resolveVector(filled: Boolean): ImageVector = when (this) {
    KagamiGlyph.MIRROR -> Icons.Rounded.AutoAwesomeMosaic
    KagamiGlyph.RHYTHM, KagamiGlyph.HOME -> if (filled) Icons.Rounded.Home else RoundedHomeOutline
    KagamiGlyph.SLIDERS -> Icons.Rounded.Menu
    KagamiGlyph.CHECK -> Icons.Rounded.Check
    KagamiGlyph.CHEVRON_LEFT -> Icons.Rounded.ChevronLeft
    KagamiGlyph.CHEVRON_RIGHT -> Icons.Rounded.ChevronRight
    KagamiGlyph.CHEVRON_DOWN -> Icons.Rounded.KeyboardArrowDown
    KagamiGlyph.MORE_VERT -> Icons.Rounded.MoreVert
    KagamiGlyph.COPY -> Icons.Rounded.ContentCopy
    KagamiGlyph.PLUS -> Icons.Rounded.Add
    KagamiGlyph.MOON -> Icons.Rounded.DarkMode
    KagamiGlyph.BATTERY -> Icons.Rounded.BatteryStd
    KagamiGlyph.CHARGING -> Icons.Rounded.BatteryChargingFull
    KagamiGlyph.WIFI -> Icons.Rounded.Wifi
    KagamiGlyph.CELLULAR -> Icons.Rounded.SignalCellularAlt
    KagamiGlyph.OFFLINE -> Icons.Rounded.WifiOff
    KagamiGlyph.HEADPHONES -> Icons.Rounded.Headphones
    KagamiGlyph.SPEAKER -> Icons.Rounded.Speaker
    KagamiGlyph.VOLUME -> Icons.Rounded.VolumeUp
    KagamiGlyph.VIBRATE -> Icons.Rounded.Vibration
    KagamiGlyph.SILENT -> Icons.Rounded.VolumeOff
    KagamiGlyph.OUTSIDE -> Icons.Rounded.Explore
    KagamiGlyph.BELL -> if (filled) Icons.Rounded.Notifications else Icons.Rounded.NotificationsNone
    KagamiGlyph.VINYL -> if (filled) Icons.Rounded.LibraryMusic else RoundedMusicOutline
    KagamiGlyph.MEDIA -> if (filled) Icons.Rounded.PlayCircle else RoundedPlayCircleOutline
    KagamiGlyph.PERSON -> if (filled) Icons.Rounded.Person else RoundedPersonOutline
    KagamiGlyph.HEART_FILLED -> Icons.Rounded.Favorite
    KagamiGlyph.HEART_OUTLINE -> Icons.Rounded.FavoriteBorder
    KagamiGlyph.REPEAT -> Icons.Rounded.Repeat
    KagamiGlyph.ARROW_RIGHT -> Icons.Rounded.ArrowForward
    KagamiGlyph.CLOSE -> Icons.Rounded.Close
    KagamiGlyph.SEARCH -> Icons.Rounded.Search
    KagamiGlyph.PALETTE -> Icons.Rounded.Palette
    KagamiGlyph.EYE_OFF -> Icons.Rounded.VisibilityOff
    KagamiGlyph.DATABASE -> Icons.Rounded.Storage
    KagamiGlyph.SYNC_LAN -> Icons.Rounded.Sync
    KagamiGlyph.MODULES -> Icons.Rounded.Tune
    KagamiGlyph.SHIELD_KEY -> Icons.Rounded.VerifiedUser
    KagamiGlyph.DOWNLOAD -> Icons.Rounded.SystemUpdate
    KagamiGlyph.INFO -> Icons.Rounded.Info
    KagamiGlyph.FOOTSTEPS -> Icons.Rounded.DirectionsWalk
    KagamiGlyph.SPARK -> Icons.Rounded.Bolt
    KagamiGlyph.PLAY -> Icons.Rounded.PlayArrow
    KagamiGlyph.GAMEPAD -> Icons.Rounded.SportsEsports
    KagamiGlyph.GLOBE -> Icons.Rounded.Language
    KagamiGlyph.CHAT_BUBBLE -> if (filled) Icons.Rounded.ChatBubble else Icons.Rounded.ChatBubbleOutline
    KagamiGlyph.LOCATION -> Icons.Rounded.LocationOn
    KagamiGlyph.MY_LOCATION -> Icons.Rounded.MyLocation
    KagamiGlyph.MAP -> Icons.Rounded.Map
    KagamiGlyph.ROUTE -> Icons.Rounded.Route
    KagamiGlyph.DELETE -> Icons.Rounded.DeleteOutline
}

@Composable
fun KagamiGlyphIcon(
    glyph: KagamiGlyph,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
    @Suppress("UNUSED_PARAMETER") accentColor: Color = color,
    filled: Boolean = false,
    @Suppress("UNUSED_PARAMETER") strokeScale: Float = 1f,
    contentDescription: String? = null
) {
    Icon(
        imageVector = glyph.resolveVector(filled),
        contentDescription = contentDescription,
        tint = color,
        modifier = modifier.size(size)
    )
}
