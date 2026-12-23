package dev.kagami.telemetry.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Original 24-unit paths shared with the home prototypes. Parse each variant only on first use. */
enum class KagamiGlyph(private val data: String, private val canFill: Boolean = false) {
    AWARD("M18.5 9a6.5 6.5 0 1 1-13 0 6.5 6.5 0 1 1 13 0M8 14l-2 7 6-2 6 2-2-7"),
    MIRROR("M4 2h16v20H4zM8 16l8-8M8 11l3-3"),
    RHYTHM("M2 13h4l3-9 5 16 3-10 2 3h3"),
    SLIDERS("M3 7h3m5.5 0H21M3 17h9.5m5.5 0h3M11.5 7a2.75 2.75 0 1 1-5.5 0 2.75 2.75 0 1 1 5.5 0M18 17a2.75 2.75 0 1 1-5.5 0 2.75 2.75 0 1 1 5.5 0", true),
    CHECK("M4 12l5 5L20 6"),
    CHEVRON_LEFT("M15 5l-7 7 7 7"),
    CHEVRON_RIGHT("M9 5l7 7-7 7"),
    CHEVRON_UP("M6 15l6-6 6 6"),
    CHEVRON_DOWN("M6 9l6 6 6-6"),
    MORE_VERT("M12 5v.3M12 12v.3M12 19v.3"),
    COPY("M9 8h12v13H9zM5 16H3V3h12v2"),
    PLUS("M5 12h14M12 5v14"),
    MOON("M20 15A9 9 0 1 1 9 3a9 9 0 0 0 11 12Z"),
    BATTERY("M2 6h17v12H2zM22 10v4"),
    CHARGING("M13 2L5 14h6l-1 8 9-13h-7z"),
    WIFI("M2 8q10-9 20 0M5.5 12q6.5-6 13 0M9 16q3-3 6 0M12 20v.1"),
    CELLULAR("M4 19v-3M9 19v-7M14 19V8M19 19V4"),
    OFFLINE("M2 8l2-1M9 5q7-2 13 3M5 12l3-2M14 9q3 0 5 3M9 16q3-3 6 0M12 20v.1M3 3l18 18"),
    HEADPHONES("M3 16v-4a9 9 0 0 1 18 0v4M3 13h4v7H5q-2 0-2-2zM21 13h-4v7h2q2 0 2-2z"),
    SPEAKER("M5 2h14v20H5zM12 6v.2M16 14a4 4 0 1 1-8 0 4 4 0 1 1 8 0"),
    VOLUME("M3 9h4l5-5v16l-5-5H3zM16 9q3 3 0 6M19 6q6 6 0 12"),
    VIBRATE("M8 4h8v16H8zM4 8v8M20 8v8M1 10v4M23 10v4"),
    SILENT("M3 9h4l5-5v16l-5-5H3zM16 10l5 5m0-5-5 5"),
    HOME("M3.3 10.1Q3.3 8.7 4.5 7.8L10.3 3.4Q12 2.1 13.7 3.4L19.5 7.8Q20.7 8.7 20.7 10.1V18Q20.7 21 17.7 21H15V16Q15 14 13 14H11Q9 14 9 16V21H6.3Q3.3 21 3.3 18Z", true),
    OUTSIDE("M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M16 8l-2 6-6 2 2-6z"),
    BELL("M4 17q2-3 2-8a6 6 0 0 1 12 0q0 5 2 8zM10 20q2 2 4 0", true),
    VINYL("M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M15 12a3 3 0 1 1-6 0 3 3 0 1 1 6 0M6 12q0-5 5-6"),
    MEDIA("M9 17V6Q9 4.7 10.4 4.5L19 3Q20.5 2.8 20.5 4.4V15M9 17a3.2 2.9 0 1 1-6.4 0 3.2 2.9 0 1 1 6.4 0M20.5 15a3.2 2.9 0 1 1-6.4 0 3.2 2.9 0 1 1 6.4 0", true),
    PERSON("M16 7.2a4 4 0 1 1-8 0 4 4 0 1 1 8 0M4.6 18.8C5.4 12.5 18.6 12.5 19.4 18.8Q19.6 21 17 21H7Q4.4 21 4.6 18.8Z", true),
    HEART_FILLED("M12 20.7C10.8 19.8 2.6 14.4 2.6 8.9C2.6 3.3 9 1.8 12 6.4C15 1.8 21.4 3.3 21.4 8.9C21.4 14.4 13.2 19.8 12 20.7Z"),
    HEART_OUTLINE("M12 20.7C10.8 19.8 2.6 14.4 2.6 8.9C2.6 3.3 9 1.8 12 6.4C15 1.8 21.4 3.3 21.4 8.9C21.4 14.4 13.2 19.8 12 20.7Z"),
    REPEAT("M3 11V8q0-2 2-2h15l-3-3M20 6l-3 3M21 13v3q0 2-2 2H4l3-3M4 18l3 3"),
    ARROW_RIGHT("M3 12h18l-7-7M21 12l-7 7"),
    CLOSE("M6 6l12 12M6 18L18 6"),
    SEARCH("M17 10a7 7 0 1 1-14 0 7 7 0 1 1 14 0M15 15l6 6"),
    PALETTE("M12 2a10 10 0 0 0 0 20q4 0 2-4t4-4q4 0 4-4Q20 2 12 2ZM7 10v.2M11 6v.2M16 8v.2M7 15v.2"),
    EYE_OFF("M3 3l18 18M3 9l-2 3q6 9 15 6M8 6q9-3 15 6l-3 3M9 9q-2 7 6 6"),
    DATABASE("M3 6a9 4 0 1 0 18 0 9 4 0 1 0-18 0M3 6v12a9 4 0 0 0 18 0V6M3 12a9 4 0 0 0 18 0"),
    SYNC_LAN("M4 9a9 9 0 0 1 16-2l1 2h-5m5 0V4M20 15a9 9 0 0 1-16 2l-1-2h5m-5 0v5"),
    MODULES("M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z"),
    SHIELD_KEY("M12 2l8 3v6q0 6-8 11-8-5-8-11V5zM8 11l3 3 5-5"),
    DOWNLOAD("M12 3v12l-5-5M12 15l5-5M4 16v5h16v-5"),
    INFO("M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M12 11v6M12 7v.2"),
    FOOTSTEPS("M4 13C2 8 4 4 6 4S10 8 9 13Z M4.5 16H9V18A2.25 2.25 0 1 1 4.5 18Z M15 10C14 5 16 1.5 18 1.5S22 5 20 10Z M15 13H19.5V15A2.25 2.25 0 1 1 15 15Z"),
    SPARK("M14 2L4 14h7l-1 8L20 9h-7z"),
    PLAY("M6 3l15 9-15 9z", true),
    GAMEPAD("M8 6h8q4 0 5 6l1 5q0 5-6-1H8q-6 6-6 1l1-5q1-6 5-6ZM6 11h4m-2-2v4M15 12v.2M18 10v.2"),
    GLOBE("M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M2 12h20M12 2q-9 10 0 20 9-10 0-20"),
    CHAT_BUBBLE("M6 4h12q3 0 3 3v8q0 3-3 3H9l-6 4V7q0-3 3-3Z", true),
    LOCATION("M12 22Q4 14 4 10a8 8 0 1 1 16 0q0 4-8 12ZM15 10a3 3 0 1 1-6 0 3 3 0 1 1 6 0"),
    MY_LOCATION("M20 12a8 8 0 1 1-16 0 8 8 0 1 1 16 0M12 2v3M2 12h3M12 19v3M19 12h3M12 12v.2"),
    MAP("M2 6l7-3 6 3 7-3v15l-7 3-6-3-7 3zM9 3v15M15 6v15"),
    ROUTE("M7 5a2 2 0 1 1-4 0 2 2 0 1 1 4 0M7 5h10a3.5 3.5 0 0 1 0 7H7a3.5 3.5 0 0 0 0 7h10M21 19a2 2 0 1 1-4 0 2 2 0 1 1 4 0"),
    DELETE("M3 6h18M9 6V3h6v3M5 6l1 15h12l1-15M10 10v7M14 10v7"),
    ARROW_LEFT("M10 5l-7 7 7 7M3 12h18"),
    CALENDAR("M7 3v4M17 3v4M3 10h18M5 5h14q2 0 2 2v12q0 2-2 2H5q-2 0-2-2V7q0-2 2-2"),
    TREND_DOWN("M3 5l7 7 4-4 7 8M14 16h7V9"),
    TREND_UP("M3 17l7-7 4 4 7-8M14 6h7v7"),
    UNLOCK("M6 10H18Q20 10 20 12V19Q20 21 18 21H6Q4 21 4 19V12Q4 10 6 10ZM7 10V7a5 5 0 0 1 9.5-2M12 14v3");

    private val outline by lazy { buildVector(this == HEART_FILLED) }
    private val solid by lazy { buildVector(true) }

    fun resolveVector(filled: Boolean): ImageVector = if (filled && canFill) solid else outline

    private fun buildVector(solidShape: Boolean): ImageVector {
        val ink = SolidColor(Color.White)
        return ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .addPath(
                pathData = PathParser().parsePathString(data).toNodes(),
                fill = if (solidShape) ink else null,
                stroke = ink,
                strokeLineWidth = if (this == MORE_VERT) 3f else 1.75f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ).build()
    }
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
