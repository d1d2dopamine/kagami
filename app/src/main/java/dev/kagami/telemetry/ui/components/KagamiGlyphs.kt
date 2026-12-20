package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesomeMosaic
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Speaker
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesomeMosaic
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Unified 24x24 optical vector icon set backed by official Material Outlined & Rounded icons.
 * Every icon renders strictly monochrome (zero theme-colored blobs) and supports hollow-outline
 * to solid-white active transitions matching Lane's visual language.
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
    CHAT_BUBBLE
}

@Suppress("DEPRECATION")
private fun KagamiGlyph.resolveVector(filled: Boolean): ImageVector = when (this) {
    KagamiGlyph.MIRROR -> if (filled) Icons.Rounded.AutoAwesomeMosaic else Icons.Outlined.AutoAwesomeMosaic
    KagamiGlyph.RHYTHM, KagamiGlyph.HOME -> if (filled) Icons.Rounded.Home else Icons.Outlined.Home
    KagamiGlyph.SLIDERS -> Icons.Rounded.Menu
    KagamiGlyph.CHECK -> Icons.Rounded.Check
    KagamiGlyph.CHEVRON_LEFT -> Icons.Rounded.ChevronLeft
    KagamiGlyph.CHEVRON_RIGHT -> Icons.Rounded.ChevronRight
    KagamiGlyph.CHEVRON_DOWN -> Icons.Rounded.KeyboardArrowDown
    KagamiGlyph.MORE_VERT -> Icons.Rounded.MoreVert
    KagamiGlyph.COPY -> Icons.Outlined.ContentCopy
    KagamiGlyph.PLUS -> Icons.Rounded.Add
    KagamiGlyph.MOON -> if (filled) Icons.Rounded.DarkMode else Icons.Outlined.DarkMode
    KagamiGlyph.BATTERY -> Icons.Outlined.BatteryStd
    KagamiGlyph.CHARGING -> Icons.Rounded.BatteryChargingFull
    KagamiGlyph.WIFI -> Icons.Rounded.Wifi
    KagamiGlyph.CELLULAR -> Icons.Rounded.SignalCellularAlt
    KagamiGlyph.OFFLINE -> Icons.Rounded.WifiOff
    KagamiGlyph.HEADPHONES -> if (filled) Icons.Rounded.Headphones else Icons.Outlined.Headphones
    KagamiGlyph.SPEAKER -> if (filled) Icons.Rounded.Speaker else Icons.Outlined.Speaker
    KagamiGlyph.VOLUME -> Icons.Outlined.VolumeUp
    KagamiGlyph.VIBRATE -> Icons.Outlined.Vibration
    KagamiGlyph.SILENT -> Icons.Outlined.VolumeOff
    KagamiGlyph.OUTSIDE -> if (filled) Icons.Rounded.Explore else Icons.Outlined.Explore
    KagamiGlyph.BELL -> if (filled) Icons.Rounded.Notifications else Icons.Outlined.Notifications
    KagamiGlyph.VINYL -> if (filled) Icons.Rounded.LibraryMusic else Icons.Outlined.LibraryMusic
    KagamiGlyph.PERSON -> if (filled) Icons.Rounded.Person else Icons.Outlined.Person
    KagamiGlyph.HEART_FILLED -> Icons.Rounded.Favorite
    KagamiGlyph.HEART_OUTLINE -> Icons.Outlined.FavoriteBorder
    KagamiGlyph.REPEAT -> Icons.Rounded.Repeat
    KagamiGlyph.ARROW_RIGHT -> Icons.Rounded.ArrowForward
    KagamiGlyph.CLOSE -> Icons.Rounded.Close
    KagamiGlyph.SEARCH -> Icons.Rounded.Search
    KagamiGlyph.PALETTE -> if (filled) Icons.Rounded.Palette else Icons.Outlined.Palette
    KagamiGlyph.EYE_OFF -> if (filled) Icons.Rounded.VisibilityOff else Icons.Outlined.VisibilityOff
    KagamiGlyph.DATABASE -> if (filled) Icons.Rounded.Storage else Icons.Outlined.Storage
    KagamiGlyph.SYNC_LAN -> Icons.Rounded.Sync
    KagamiGlyph.MODULES -> Icons.Outlined.Tune
    KagamiGlyph.SHIELD_KEY -> if (filled) Icons.Rounded.VerifiedUser else Icons.Outlined.VerifiedUser
    KagamiGlyph.DOWNLOAD -> if (filled) Icons.Rounded.SystemUpdate else Icons.Outlined.SystemUpdate
    KagamiGlyph.INFO -> if (filled) Icons.Rounded.Info else Icons.Outlined.Info
    KagamiGlyph.FOOTSTEPS -> Icons.Rounded.DirectionsWalk
    KagamiGlyph.SPARK -> if (filled) Icons.Rounded.Bolt else Icons.Outlined.Bolt
    KagamiGlyph.PLAY -> Icons.Rounded.PlayArrow
    KagamiGlyph.GAMEPAD -> if (filled) Icons.Rounded.SportsEsports else Icons.Outlined.SportsEsports
    KagamiGlyph.GLOBE -> Icons.Outlined.Language
    KagamiGlyph.CHAT_BUBBLE -> if (filled) Icons.Rounded.ChatBubble else Icons.Outlined.ChatBubbleOutline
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
